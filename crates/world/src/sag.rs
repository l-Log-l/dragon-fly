//! Просадка: опора, которой вес не по силам.
//!
//! Удар ломает работой ([`crate::smash`]), а улёгшееся тело её не совершает, пока опора держит. Но держит она не что угодно. Перед
//! поломкой блок сжимается на [`CRUSH`] и сопротивляется не сильнее, чем нужно, чтобы на этом пути принять работу в свою прочность: у
//! земли это 2,4 МПа, у камня 16. Примерно столько держат и настоящие.
//!
//! - **Опора — не точки касания.** Жёсткое тело на неровном касается земли в трёх точках, и под тяжёлым они крошились бы без конца. А в
//!   яме по размеру решатель находит ещё и силы, которые распирают её стенки и друг друга гасят. Настоящая земля вминается, пока опоры не
//!   хватит, поэтому тело ставится на все блоки вокруг: каждый — пружина с пределом, и держать она начинает, когда тело до неё осядет.
//! - **Держит ли.** Держит, если равновесие нашлось раньше, чем тело осело на блок ([`settle`]). Не нашлось — раздавлены те, в кого оно
//!   вдавилось: останется отпечаток, а в нём опор больше.
//! - **Когда смотреть.** Едва тело улеглось и перед самым сном, когда силы найдены точнее всего. При посадке опора держит не вес, а удар,
//!   и его работа посчитана без нас.
//!
//! За раздавленное тело не платит: это не больше 1/16 того, что оно наберёт, опустившись на блок.

use crate::group::{price, Contact, Desk, Ground, Group, Hit, HARD};
use crate::math::{blocks3, columns, fine};
use crate::plow::{middle, WRECKS};
use crate::slots::Id;
use crate::smash::{Smashed, CRUMBLE, CRUSH, LAND};
use crate::watch::{clock, Phase};
use crate::world::REST;
use kernel::fixed::{add, from_block, from_units, sub, Point, UNITS};
use kernel::rot::Frame;
use kernel::shape::Shape;
use kernel::volume::Volume;
use solver::small::{add3, backward, cross, dot3, dot6, factor, forward, length, push6, push_outer, scaled, sub3, M6, V3, V6};

/// Через столько секунд покоя видно, что тело держит опора, а не последний отскок.
const SETTLED: f32 = 0.1;
/// Столько шагов хватает, чтобы осесть на блок или встать. Обычно их меньше десяти.
const STEPS: usize = 48;
/// За шаг тело сдвигается не больше чем на столько блоков.
const STEP: f32 = 0.125;
/// Какой доли груза не жаль: равновесие с такой точностью уже нашлось.
const CLOSE: f32 = 0.02;
/// Насколько дальше в сторону искать блоки, задетые краем раздавившего их тела.
const RIM: f32 = 0.49;

/// Пара блоков, которая может держать груз. Ломается слабый из них, а равные — вместе.
struct Prop {
    /// Сила вдоль нормали и её момент.
    row: V6,
    /// На сколько блоков телу надо осесть, чтобы на неё опереться.
    gap: f32,
    /// Предел в долях всего груза.
    limit: f32,
    own: f32,
    /// Номер нормали.
    way: usize,
    /// Чей блок ломается, он сам и блок другого тела против него.
    side: usize,
    blocks: [[i32; 3]; 2],
    equal: bool,
}

/// Место, где два тела держатся друг на друге.
struct Seat<'a> {
    ground: &'a Ground,
    both: [Option<usize>; 2],
    frames: [Frame; 2],
    /// Откуда считаются моменты и на какую длину они поделены.
    zero: Point,
    wide: f32,
    /// Весь груз: импульс за подшаг.
    load: f32,
    time: f32,
}

impl Seat<'_> {
    fn row(&self, normal: &V3, at: Point) -> V6 {
        let twist = scaled(&cross(&blocks3(sub(at, self.zero)), normal), 1.0 / self.wide);
        [normal[0], normal[1], normal[2], twist[0], twist[1], twist[2]]
    }
}

impl Group {
    /// Проверяет опору у тех, кто замер, и ломает раздавленное: в следующем тике тело просядет. `time` — длина последнего подшага.
    pub(crate) fn sag(&mut self, ground: &Ground, desk: &Desk, time: f32) {
        let _clock = clock(Phase::Sag);
        let mut holes = Vec::new();
        for near in desk.contacts.chunk_by(|a, b| a.pair == b.pair) {
            let both = [Some(near[0].a), near[0].b];
            let quiet = both.into_iter().flatten().filter(|&i| self.members[i].moves()).map(|i| self.members[i].body.quiet).fold(f32::INFINITY, f32::min);
            if ![SETTLED, REST].iter().any(|mark| (*mark..*mark + self.time).contains(&quiet)) {
                continue;
            }
            let loaded: Vec<&Contact> = near.iter().filter(|c| c.rests() && !c.wall).collect();
            if self.easy(ground, both, &loaded, time) {
                continue;
            }
            let Some((hit, crushed)) = self.sinks(ground, both, near, &loaded, time) else { continue };
            self.note(near[0].pair, false, hit);
            let whose: [Option<Id>; 2] = both.map(|i| i.map(|i| self.members[i].id));
            for (side, block) in crushed {
                self.dents.remove(&(whose[side].unwrap_or(0), block));
                self.smashed.push(Smashed { body: whose[side], block, by: whose[1 - side], speed: hit.speed });
                holes.push((both[side].map_or(LAND, |i| i as u32), block));
            }
            for i in both.into_iter().flatten() {
                (self.members[i].body.quiet, self.members[i].body.wrecks) = (0.0, WRECKS);
            }
        }
        // на одном блоке могли стоять двое
        holes.sort_unstable();
        holes.dedup();
        self.pierce(ground, holes);
    }

    /// Не тяжело ли никому уже при тех силах, что нашёл решатель: тогда и искать нечего. Почти всегда это так.
    fn easy(&self, ground: &Ground, both: [Option<usize>; 2], loaded: &[&Contact], time: f32) -> bool {
        loaded.iter().all(|c| {
            // на одном блоке могут стоять несколько углов
            let load: f32 = loaded.iter().filter(|other| (0..2).any(|side| other.blocks[side] == c.blocks[side])).map(|other| other.load).sum();
            (0..2).all(|side| load <= self.endurance(ground, both[side], self.volume(ground, both[side]), c.blocks[side]).0 * CRUMBLE * time)
        })
    }

    /// Чьи и какие блоки раздавит груз на касаниях `loaded`. `None` — опора держит. `near` — все касания этих тел, и ненагруженные тоже.
    fn sinks(&mut self, ground: &Ground, both: [Option<usize>; 2], near: &[Contact], loaded: &[&Contact], time: f32) -> Option<(Hit, Vec<(usize, [i32; 3])>)> {
        let first = loaded.first()?;
        let mean = loaded.iter().fold([0.0; 3], |sum, c| add3(&sum, &scaled(&blocks3(sub(c.point, first.point)), 1.0 / loaded.len() as f32)));
        let zero = add(first.point, mean.map(fine));
        let seat = Seat {
            ground,
            both,
            frames: both.map(|i| i.map_or(Frame::WORLD, |i| self.members[i].body.frame())),
            zero,
            wide: loaded.iter().map(|c| length(&blocks3(sub(c.point, zero)))).fold(1.0, f32::max),
            load: loaded.iter().map(|c| c.load).sum(),
            time,
        };
        let mut ways: Vec<V3> = Vec::new();
        for c in near.iter().filter(|c| !c.wall) {
            if ways.iter().all(|way| dot3(way, &c.normal) < 0.99) {
                ways.push(c.normal);
            }
        }
        let mut props: Vec<Prop> = Vec::new();
        for (way, normal) in ways.iter().enumerate() {
            for blocks in self.under(&seat, scaled(normal, -1.0)) {
                let gap = self.gap(&seat, normal, &[0.0; 3], blocks);
                props.push(self.prop(&seat, way, normal, blocks, None, gap));
            }
        }
        let mut wrench = [0.0; 6];
        for c in loaded {
            let way = ways.iter().position(|way| dot3(way, &c.normal) >= 0.99)?;
            props.push(self.prop(&seat, way, &c.normal, c.blocks, Some(c.point), 0.0));
            push6(&mut wrench, &seat.row(&c.normal, c.point), c.load / seat.load);
        }
        // против одного блока могут оказаться два, а держит он один раз
        props.sort_by(|a, b| (a.way, a.side, a.blocks[a.side]).cmp(&(b.way, b.side, b.blocks[b.side])).then(a.gap.total_cmp(&b.gap)));
        props.dedup_by_key(|p| (p.way, p.side, p.blocks[p.side]));
        self.effort += props.len() as u64 * price::SPOT;
        let moved = settle(&props, &wrench)?;

        let falls = |p: &&Prop| p.own.is_finite() && dot6(&p.row, &moved) - p.gap >= CRUSH;
        let mut fallen: Vec<&Prop> = props.iter().filter(falls).collect();
        let mut crushed: Vec<(usize, [i32; 3])> = Vec::new();
        let take = |crushed: &mut Vec<(usize, [i32; 3])>, p: &Prop| crushed.extend((0..2).filter(|side| *side == p.side || p.equal).map(|side| (side, p.blocks[side])));
        fallen.iter().for_each(|p| take(&mut crushed, p));
        // край тела задел и тех, чья середина мимо: останься они, тело повисло бы на них боком
        for (way, normal) in ways.iter().enumerate().filter(|(way, _)| fallen.iter().any(|p| p.way == *way)) {
            let one = if normal[1].abs() < 0.7 { [0.0, 1.0, 0.0] } else { [1.0, 0.0, 0.0] };
            let across = cross(normal, &one);
            let across = scaled(&across, RIM / length(&across));
            let along = cross(normal, &across);
            for (a, b) in [(-1.0, -1.0), (1.0, -1.0), (-1.0, 1.0), (1.0, 1.0)] {
                let aside = add3(&scaled(&across, a), &scaled(&along, b));
                for blocks in self.under(&seat, sub3(&aside, normal)) {
                    let gap = self.gap(&seat, normal, &aside, blocks);
                    let p = self.prop(&seat, way, normal, blocks, None, gap);
                    if falls(&&p) {
                        take(&mut crushed, &p);
                    }
                }
            }
        }
        crushed.sort_unstable();
        crushed.dedup();

        // греметь — посреди раздавленного и так, как ударил бы тот, кто упал с высоты этого сжатия
        fallen.sort_by(|a, b| a.own.total_cmp(&b.own));
        let last = fallen.last()?;
        let energy = fallen.iter().map(|p| p.own * if p.equal { 2.0 } else { 1.0 }).sum::<f32>();
        let heart = fallen.iter().fold([0.0; 3], |sum, p| add3(&sum, &scaled(&blocks3(sub(self.heart(&seat, p.side, p.blocks[p.side]), zero)), 1.0 / fallen.len() as f32)));
        let speed = (2.0 * ground.gravity.max(0.0) * CRUSH).sqrt().max(HARD);
        let hit = Hit {
            a: self.members[first.a].id,
            b: first.b.map(|b| self.members[b].id),
            block_a: last.blocks[0],
            block_b: last.blocks[1],
            point: add(zero, heart.map(fine)),
            normal: ways[last.way],
            impulse: 2.0 * energy / speed,
            speed,
            energy,
        };
        Some((hit, crushed))
    }

    /// Блоки, которые встретит первое тело, сдвинувшись на `shift` блоков.
    fn under(&mut self, seat: &Seat, shift: V3) -> Vec<[[i32; 3]; 2]> {
        let moved = Frame { at: add(seat.frames[0].at, shift.map(fine)), ..seat.frames[0] };
        let mut met = self.met(seat.ground, seat.both, &[moved, seat.frames[1]]);
        met.sort_unstable();
        met.dedup();
        met
    }

    fn prop(&self, seat: &Seat, way: usize, normal: &V3, blocks: [[i32; 3]; 2], at: Option<Point>, gap: f32) -> Prop {
        let own: [f32; 2] = std::array::from_fn(|side| self.endurance(seat.ground, seat.both[side], self.volume(seat.ground, seat.both[side]), blocks[side]).0);
        let [a, b] = own;
        let side = (a >= b) as usize;
        let at = at.unwrap_or_else(|| self.heart(seat, side, blocks[side]));
        Prop {
            row: seat.row(normal, at),
            gap,
            // вечная опора крепче любого груза
            limit: (own[side] * CRUMBLE * seat.time / seat.load).min(4.0),
            own: own[side],
            way,
            side,
            blocks,
            equal: a == b || (a - b).abs() <= 0.01 * a.min(b),
        }
    }

    fn shape<'a>(&'a self, seat: &Seat<'a>, side: usize, block: [i32; 3]) -> &'a Shape {
        let blocks = &seat.ground.blocks;
        blocks.shape(self.volume(seat.ground, seat.both[side]).shape(block, blocks))
    }

    /// Середина блока в мире.
    fn heart(&self, seat: &Seat, side: usize, block: [i32; 3]) -> Point {
        let middle = middle(self.shape(seat, side, block)).map(from_units);
        seat.frames[side].point([0, 1, 2].map(|i| from_block(block[i]) + middle[i]))
    }

    /// На сколько блоков первому телу, стой оно на `aside` в стороне, надо сдвинуться против нормали, чтобы упереться в этот блок.
    fn gap(&self, seat: &Seat, normal: &V3, aside: &V3, blocks: [[i32; 3]; 2]) -> f32 {
        let volumes: [&Volume; 2] = std::array::from_fn(|side| self.volume(seat.ground, seat.both[side]));
        let hearts: [Point; 2] = std::array::from_fn(|side| self.heart(seat, side, blocks[side]));
        // середина второго блока окажется в первом теле или середина первого — во втором
        let inside = |side: usize, far: f32| {
            let shift = sub3(&scaled(normal, far), aside);
            let point = add(hearts[side], scaled(&shift, if side == 1 { 1.0 } else { -1.0 }).map(fine));
            volumes[1 - side].block_at(&seat.frames[1 - side].local(point), &seat.ground.blocks).is_some()
        };
        let side = inside(1, 1.0) as usize;
        let (mut out, mut far) = (0.0, 1.0);
        for _ in 0..5 {
            let half = (out + far) / 2.0;
            if inside(side, half) { far = half } else { out = half }
        }
        // от середины блока до его края в эту сторону
        let shape = self.shape(seat, side, blocks[side]);
        let axes = columns(&seat.frames[side].axes);
        let reach: f32 = (0..3).map(|i| {
            let planes = shape.planes(i);
            (planes[planes.len() - 1] - planes[0]) as f32 / (2 * UNITS) as f32 * dot3(&axes[i], normal).abs()
        }).sum();
        (far - reach).max(0.0)
    }
}

/// На сколько тело сдвинется и повернётся, пока груз `wrench` не уравновесят опоры. `None` — они его держат: равновесие нашлось раньше, чем
/// хоть где-то набрался блок.
///
/// Опора — пружина: до [`CRUSH`] сжимается упруго, а дальше тянет одинаково, сколько её ни мни. Энергия таких пружин выпукла, и Ньютон с
/// проверкой шага сходится всегда. Не держат — тело уходит всё дальше.
fn settle(props: &[Prop], wrench: &V6) -> Option<V6> {
    // энергия опор без работы груза, остаток сил и жёсткость
    let look = |moved: &V6, stiff: Option<&mut M6>| {
        let (mut energy, mut left) = (-dot6(wrench, moved), *wrench);
        let mut stiff = stiff;
        for p in props {
            let into = dot6(&p.row, moved) - p.gap;
            if into < 0.0 {
                continue;
            }
            let firm = p.limit / CRUSH;
            let push = if into < CRUSH { firm * into } else { p.limit };
            energy += if into < CRUSH { push * into / 2.0 } else { p.limit * (into - CRUSH / 2.0) };
            push6(&mut left, &p.row, -push);
            if let (true, Some(stiff)) = (into < CRUSH, stiff.as_deref_mut()) {
                push_outer(stiff, &p.row.map(|c| c * firm), &p.row);
            }
        }
        (energy, left)
    };
    // не удержали бы и все вместе: тело уйдёт прямо, без перекоса
    let force = length(&[wrench[0], wrench[1], wrench[2]]).max(f32::MIN_POSITIVE);
    let straight = std::array::from_fn(|i| if i < 3 { wrench[i] / force } else { 0.0 });
    if dot6(&look(&straight, None).1, &straight) > CLOSE {
        return Some(straight);
    }
    let mut moved = [0.0f32; 6];
    for _ in 0..STEPS {
        let mut stiff: M6 = [0.0; 36];
        // где опор нет, тело сдвинется, но не бесконечно далеко
        (0..6).for_each(|i| stiff[i * 7] = 1e-3);
        let (energy, left) = look(&moved, Some(&mut stiff));
        if dot6(&left, &left) <= CLOSE * CLOSE {
            return None;
        }
        if props.iter().any(|p| dot6(&p.row, &moved) >= 1.0) {
            return Some(moved);
        }
        let mut step = left;
        factor(&mut stiff);
        forward(&stiff, &mut step);
        backward(&stiff, &mut step);
        let far = props.iter().map(|p| dot6(&p.row, &step).abs()).fold(0.0, f32::max);
        let mut part = (STEP / far.max(1e-9)).min(1.0);
        for _ in 0..6 {
            let mut next = moved;
            push6(&mut next, &step, part);
            if look(&next, None).0 < energy || part * far < 1e-4 {
                break;
            }
            part /= 2.0;
        }
        push6(&mut moved, &step, part);
    }
    None
}
