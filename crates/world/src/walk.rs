//! Ход существ среди конструкций.
//!
//! Существо — прямая коробка, как в самой игре. Конструкция под ним повёрнута как угодно и движется сама, поэтому касание
//! ищется в её осях: там она — обычная решётка блоков, а коробка существа стоит в ней наискось. Время касания двух коробок
//! точно известно по разделяющим осям: пока хоть вдоль одной из них есть просвет, коробки врозь.
//!
//! Швов между блоками существо не чувствует: грань и ребро, прикрытые соседним блоком, препятствием не бывают.
//!
//! - [`World::carry`] — раз в тик: конструкции сдвинулись, а существо едет с палубой или его толкает стена;
//! - [`World::walk`] — собственный шаг существа среди стоящих конструкций.

use crate::body::{Body, FASTEST};
use crate::math::{blocks3, columns, fine, tamed, turned};
use crate::medium::{into, row};
use crate::slots::Id;
use crate::world::World;
use kernel::fixed::{add, from_block, sub, Point, FRAC, UNITS};
use kernel::rot::Frame;
use kernel::section::{Blocks, Section};
use kernel::volume::Volume;
use solver::small::{add3, cross, dot3, length, scaled, sub3, V3};

/// На склоне круче этого не устоять: косинус 50°.
pub const STEEP: f32 = 0.642_787_6;
/// Просвет, который остаётся между существом и блоком.
const GAP: f32 = 1.0 / 1024.0;
/// Во сколько раз путь по склону длиннее шага по ровному: столько же, сколько у самого крутого, где ещё стоят.
const SPREAD: f32 = 1.6;
/// Дальше этого за один шаг существо не идёт, блоков: лишнее отбрасывается.
pub const LEAP: f32 = 64.0;
/// Существо сдвинули мимо движка дальше этого — место под ногами у него уже другое.
const SHIFTED: f32 = 1.0 / 256.0;
/// А если дальше этого — оно там больше не стоит.
const LOST: f32 = 1.0;
/// Вошедшее в блок не глубже этого выталкивается, глубже — уже внутри него и может свободно выйти, как в игре.
const DEEP: f32 = 0.3;

/// Существо.
#[derive(Clone, Copy, Debug)]
pub struct Walker {
    /// Середина подошвы.
    pub feet: Point,
    pub width: f32,
    pub height: f32,
    /// На ступень не выше этой существо поднимается само.
    pub step: f32,
    /// На чём оно стояло.
    pub footing: Option<Footing>,
}

/// Опора под ногами.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Footing {
    /// `None` — рельеф.
    pub body: Option<Id>,
    pub block: [i32; 3],
    pub normal: V3,
    /// Место на опоре прямо под серединой подошвы, в координатах конструкции: она уедет — уедут и ноги.
    pub local: Point,
}

/// Чего существо коснулось сбоку или головой.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Bump {
    pub body: Option<Id>,
    pub block: [i32; 3],
    /// От блока к существу.
    pub normal: V3,
    /// На сколько за последний тик сдвинулась к существу эта стена, блоков.
    pub speed: f32,
    /// Насколько она поддаётся толчку существа, 1/кг. Рельеф не поддаётся.
    pub yields: f32,
}

#[derive(Clone, Debug, Default)]
pub struct Walk {
    pub feet: Point,
    pub footing: Option<Footing>,
    pub bumps: Vec<Bump>,
    /// На сколько за последний тик сдвинулось место, где существо стоит. Того, кто в воздухе, — куда несёт дальше.
    pub drift: V3,
}

/// Коробки рельефа рядом с существом: их собирает сама игра, потому что форма части блоков зависит от того, кто идёт.
#[derive(Clone, Copy, Default)]
pub struct Around<'a> {
    pub base: Point,
    /// Нижний и верхний углы от `base`, блоков.
    pub boxes: &'a [[V3; 2]],
    /// Сквозь эти конструкции существо проходит, только толкая их плечом: игрок сделал этот шаг у себя, где они стояли иначе.
    pub through: &'a [Id],
}

/// Коробка существа в осях решётки.
struct Prism {
    /// Половины проекций на оси решётки.
    reach: V3,
    /// Остальные разделяющие оси: направление, половина проекции существа и ось решётки, вдоль которой лежит ребро блока.
    axes: [(V3, f32, usize); 12],
    count: usize,
}

/// Коробка препятствия.
struct Slab {
    low: V3,
    high: V3,
    cell: [i32; 3],
    /// Стороны, прикрытые целым соседом: −x, −y, −z, +x, +y, +z.
    closed: u8,
}

/// Препятствие: решётка со своими осями.
struct Solid {
    body: Option<Id>,
    /// Оси решётки в осях мира.
    turn: [V3; 3],
    prism: Prism,
    /// Середина существа в осях решётки, пока оно никуда не шло.
    start: V3,
    slabs: Vec<Slab>,
}

/// Первое касание на пути.
#[derive(Clone, Copy)]
struct Hit {
    /// Доля пути.
    at: f32,
    normal: V3,
    body: Option<Id>,
    block: [i32; 3],
}

impl Prism {
    /// `axes` — оси мира в осях решётки.
    fn new(half: &V3, axes: &[V3; 3]) -> Prism {
        let mut prism = Prism { reach: [0.0; 3], axes: [([0.0; 3], 0.0, 3); 12], count: 0 };
        for i in 0..3 {
            prism.reach[i] = (0..3).map(|k| axes[k][i].abs() * half[k]).sum();
        }
        let along = |v: &V3| (0..3).map(|k| dot3(&axes[k], v).abs() * half[k]).sum::<f32>();
        let mut push = |v: V3, edge: usize| {
            let size = length(&v);
            // ось, почти совпавшая с одной из уже взятых, ничего не добавит
            if size > 1e-3 && v.iter().filter(|c| c.abs() > 1e-4 * size).count() > 1 {
                let v = scaled(&v, 1.0 / size);
                prism.axes[prism.count] = (v, along(&v), edge);
                prism.count += 1;
            }
        };
        for axis in axes {
            push(*axis, 3);
        }
        for k in 0..3 {
            for (i, unit) in [[1.0, 0.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0]].iter().enumerate() {
                push(cross(&axes[k], unit), i);
            }
        }
        prism
    }

    /// Когда коробка с серединой `at`, идущая по `way`, коснётся препятствия: доля пути и нормаль. Позже `best` — неважно.
    fn against(&self, at: &V3, way: &V3, slab: &Slab, best: f32) -> Option<(f32, V3)> {
        let half = [0, 1, 2].map(|i| (slab.high[i] - slab.low[i]) * 0.5);
        let from = [0, 1, 2].map(|i| at[i] - (slab.high[i] + slab.low[i]) * 0.5);
        let (mut enter, mut leave) = (-1.0f32, best);
        let mut normal = [0.0f32; 3];
        let mut edge = 0;
        // самое мелкое перекрытие: если коробки уже друг в друге, наружу ведёт оно
        let (mut shallow, mut out, mut out_edge) = (f32::MAX, [0.0f32; 3], 0);
        let mut apart = false;
        for n in 0..3 + self.count {
            let (axis, own, along) = if n < 3 {
                let mut unit = [0.0; 3];
                unit[n] = 1.0;
                (unit, self.reach[n], 3)
            } else {
                self.axes[n - 3]
            };
            let place = dot3(&axis, &from);
            let speed = dot3(&axis, way);
            let wide = own + axis[0].abs() * half[0] + axis[1].abs() * half[1] + axis[2].abs() * half[2];
            let sign = if place < 0.0 { -1.0 } else { 1.0 };
            let gap = place.abs() - wide;
            let toward = -speed * sign;
            if gap >= 0.0 {
                if toward <= 1e-9 {
                    return None;
                }
                apart = true;
                let when = gap / toward;
                if when > enter + 1e-5 {
                    (enter, normal, edge) = (when, scaled(&axis, sign), along);
                }
                leave = leave.min((place.abs() + wide) / toward);
            } else {
                // рёбра учитываются с запасом: при равной глубине лучше грань
                let depth = -gap * if n < 3 { 1.0 } else { 1.01 };
                if depth < shallow && !slab.hides(&scaled(&axis, sign), along) {
                    (shallow, out, out_edge) = (depth, scaled(&axis, sign), along);
                }
                if speed != 0.0 {
                    leave = leave.min((wide - place * speed.signum()) / speed.abs());
                }
            }
            if enter > leave {
                return None;
            }
        }
        if !apart {
            let deeper = dot3(&out, way) < 0.0;
            return (shallow <= DEEP && deeper && !slab.hides(&out, out_edge)).then_some((0.0, out));
        }
        (!slab.hides(&normal, edge)).then_some((enter, normal))
    }

    /// Заходит ли коробка в препятствие глубже, чем на `depth`.
    fn overlaps(&self, at: &V3, slab: &Slab, depth: f32) -> bool {
        let half = [0, 1, 2].map(|i| (slab.high[i] - slab.low[i]) * 0.5);
        let from = [0, 1, 2].map(|i| at[i] - (slab.high[i] + slab.low[i]) * 0.5);
        (0..3).all(|i| self.reach[i] + half[i] - from[i].abs() > depth)
            && self.axes[..self.count].iter().all(|(axis, own, _)| own + (0..3).map(|i| axis[i].abs() * half[i]).sum::<f32>() - dot3(axis, &from).abs() > depth)
    }

    /// Насколько и куда вытолкнуть коробку из препятствия.
    fn inside(&self, at: &V3, slab: &Slab) -> Option<(f32, V3)> {
        let half = [0, 1, 2].map(|i| (slab.high[i] - slab.low[i]) * 0.5);
        let from = [0, 1, 2].map(|i| at[i] - (slab.high[i] + slab.low[i]) * 0.5);
        let mut best: Option<(f32, V3)> = None;
        for n in 0..3 + self.count {
            let (axis, own, along) = if n < 3 {
                let mut unit = [0.0; 3];
                unit[n] = 1.0;
                (unit, self.reach[n], 3)
            } else {
                self.axes[n - 3]
            };
            let place = dot3(&axis, &from);
            let depth = own + axis[0].abs() * half[0] + axis[1].abs() * half[1] + axis[2].abs() * half[2] - place.abs();
            if depth <= 0.0 {
                return None;
            }
            let out = scaled(&axis, if place < 0.0 { -1.0 } else { 1.0 });
            let cost = depth * if n < 3 { 1.0 } else { 1.01 };
            if best.map_or(true, |b| cost < b.0) && !slab.hides(&out, along) {
                best = Some((cost, out));
            }
        }
        best
    }
}

impl Slab {
    /// Прикрыта ли соседом поверхность с такой нормалью: грань, ребро вдоль `edge` или угол.
    fn hides(&self, normal: &V3, edge: usize) -> bool {
        if self.closed == 0 {
            return false;
        }
        let side = |i: usize| self.closed >> if normal[i] > 0.0 { i + 3 } else { i } & 1 == 1;
        if edge < 3 {
            // ребро выступает, только если открыты обе его грани
            let (p, q) = ((edge + 1) % 3, (edge + 2) % 3);
            return side(p) || side(q);
        }
        // нормаль грани решётки — только эта грань; нормаль грани существа упирается в угол, и выступать должен он весь
        (0..3).any(|i| normal[i].abs() > 1e-4 && side(i))
    }
}

impl Solid {
    /// Первое касание, если существо уже ушло на `gone` и идёт по `way` (оси мира).
    fn first(&self, gone: &V3, way: &V3, best: &mut Option<Hit>) {
        let at = add3(&self.start, &into(&self.turn, gone));
        self.first_from(&at, &into(&self.turn, way), best);
    }

    /// То же в осях решётки.
    fn first_from(&self, at: &V3, way: &V3, best: &mut Option<Hit>) {
        for slab in &self.slabs {
            let until = best.as_ref().map_or(1.0, |b| b.at);
            if let Some((when, normal)) = self.prism.against(at, way, slab, until) {
                if best.as_ref().map_or(true, |b| when < b.at) {
                    *best = Some(Hit { at: when, normal: turned(&self.turn, &normal), body: self.body, block: slab.cell });
                }
            }
        }
    }

    /// Самое глубокое из мелких погружений: глубина и направление наружу, в осях мира.
    fn deepest(&self, gone: &V3) -> Option<(f32, V3)> {
        let at = add3(&self.start, &into(&self.turn, gone));
        let mut worst: Option<(f32, V3)> = None;
        for slab in &self.slabs {
            if let Some((depth, out)) = self.prism.inside(&at, slab) {
                if depth <= DEEP && worst.map_or(true, |w| depth > w.0) {
                    worst = Some((depth, turned(&self.turn, &out)));
                }
            }
        }
        worst
    }
}

/// Секции вокруг места, по которому идёт перебор: соседние строки обычно лежат в одной.
struct Finder<'a> {
    volume: &'a Volume,
    last: Option<([i32; 3], Option<&'a Section>)>,
}

impl<'a> Finder<'a> {
    fn section(&mut self, at: [i32; 3]) -> Option<&'a Section> {
        match self.last {
            Some((key, section)) if key == at => section,
            _ => {
                let section = self.volume.get(at);
                self.last = Some((at, section));
                section
            }
        }
    }

    /// Целые блоки шестнадцати клеток вдоль X.
    fn full(&mut self, sx: i32, y: i32, z: i32) -> u16 {
        self.section([sx, y >> 4, z >> 4]).map_or(0, |s| s.full[((y & 15) << 4 | z & 15) as usize])
    }
}

/// Блоки тела в коробке `low..=high` его клеток; координаты — от клетки `origin`.
fn collect(volume: &Volume, table: &Blocks, origin: [i32; 3], low: [i32; 3], high: [i32; 3], out: &mut Vec<Slab>) {
    // формы бывают шире своей клетки на блок
    let wide = volume.has_large() as i32;
    let (low, high) = (low.map(|c| c - wide), high.map(|c| c + wide));
    let mut here = Finder { volume, last: None };
    let mut beside = Finder { volume, last: None };
    for y in low[1]..=high[1] {
        for z in low[2]..=high[2] {
            for sx in low[0] >> 4..=high[0] >> 4 {
                let Some(section) = here.section([sx, y >> 4, z >> 4]) else { continue };
                let row = ((y & 15) << 4 | z & 15) as usize;
                let (from, to) = ((low[0] - sx * 16).max(0), (high[0] - sx * 16).min(15));
                let mask = ((1u32 << (to + 1)) - (1u32 << from)) as u16;
                let full = section.full[row];
                let mut bits = (full | section.partial[row]) & mask;
                if bits == 0 {
                    continue;
                }
                // прикрыт ли блок целым соседом, по всей строке сразу
                let mut before = full << 1;
                let mut after = full >> 1;
                if bits & 1 != 0 {
                    before |= beside.full(sx - 1, y, z) >> 15;
                }
                if bits >> 15 != 0 {
                    after |= beside.full(sx + 1, y, z) << 15;
                }
                let closed = [before, beside.full(sx, y - 1, z), beside.full(sx, y, z - 1), after, beside.full(sx, y + 1, z), beside.full(sx, y, z + 1)];
                // целые блоки, закрытые со всех сторон, никто не тронет
                bits &= !(full & closed.iter().fold(u16::MAX, |all, c| all & c));
                while bits != 0 {
                    let x = bits.trailing_zeros() as i32;
                    bits &= bits - 1;
                    let at = [sx * 16 + x, y, z];
                    let corner = [0, 1, 2].map(|i| (at[i] - origin[i]) as f32);
                    let hidden = (0..6).fold(0, |m, side| m | ((closed[side] >> x & 1) as u8) << side);
                    if full >> x & 1 == 1 {
                        out.push(Slab { low: corner, high: corner.map(|c| c + 1.0), cell: at, closed: hidden });
                        continue;
                    }
                    table.shape(section.shape(row << 4 | x as usize, table)).for_each_box(|a, b| {
                        // сторону прикрывает сосед, только если форма до неё достаёт
                        let own = (0..3).fold(0, |m, i| m | ((a[i] <= 0) as u8) << i | ((b[i] as i32 >= UNITS) as u8) << (i + 3));
                        let unit = 1.0 / UNITS as f32;
                        out.push(Slab { low: [0, 1, 2].map(|i| corner[i] + a[i] as f32 * unit), high: [0, 1, 2].map(|i| corner[i] + b[i] as f32 * unit), cell: at, closed: hidden & own });
                    });
                }
            }
        }
    }
}

impl Walker {
    fn half(&self) -> V3 {
        [self.width * 0.5, self.height * 0.5, self.width * 0.5]
    }

    /// На сколько середина подошвы выше опоры с такой нормалью: на склоне прямая коробка стоит на углу или ребре.
    fn lift(&self, normal: &V3) -> f32 {
        self.width * 0.5 * (normal[0].abs() + normal[2].abs()) / normal[1].max(STEEP) + GAP
    }

    fn middle(&self) -> Point {
        [self.feet[0], self.feet[1] + fine(self.height * 0.5), self.feet[2]]
    }

    /// Место, где существо может побывать, пройдя `far`: вдоль стены или склона оно уходит и в сторону от прямого пути.
    fn space(&self, far: f32) -> [Point; 2] {
        let (half, middle) = (self.half(), self.middle());
        let wide = [0, 1, 2].map(|i| fine(half[i] + if i == 1 { self.step } else { 0.0 } + far * SPREAD + 0.1));
        [[0, 1, 2].map(|i| middle[i] - wide[i]), [0, 1, 2].map(|i| middle[i] + wide[i])]
    }

    /// Конструкция глазами существа, которое пройдёт `far`. `frame` — её поза.
    fn solid(&self, id: Id, body: &Body, table: &Blocks, frame: &Frame, far: f32) -> Solid {
        let turn = columns(&frame.axes);
        let half = self.half();
        let prism = Prism::new(&half, &[row(&turn, 0), row(&turn, 1), row(&turn, 2)]);
        let local = frame.local(self.middle());
        let origin = local.map(|c| (c >> FRAC) as i32);
        let start = blocks3(sub(local, origin.map(from_block)));
        let up = row(&turn, 1);
        let wide = [0, 1, 2].map(|i| prism.reach[i] + up[i].abs() * self.step + far * SPREAD + 0.1);
        let low = [0, 1, 2].map(|i| origin[i] + (start[i] - wide[i]).floor() as i32);
        let high = [0, 1, 2].map(|i| origin[i] + (start[i] + wide[i]).floor() as i32);
        let mut slabs = Vec::new();
        collect(body.volume(), table, origin, low, high, &mut slabs);
        Solid { body: Some(id), turn, prism, start, slabs }
    }

    fn terrain(&self, around: &Around) -> Option<Solid> {
        if around.boxes.is_empty() {
            return None;
        }
        let turn = [[1.0, 0.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0]];
        let slabs = around.boxes.iter().map(|b| Slab { low: b[0], high: b[1], cell: [0, 1, 2].map(|i| ((around.base[i] + fine((b[0][i] + b[1][i]) * 0.5)) >> FRAC) as i32), closed: 0 }).collect();
        Some(Solid { body: None, turn, prism: Prism::new(&self.half(), &turn), start: blocks3(sub(self.middle(), around.base)), slabs })
    }
}

/// Ход среди стоящих препятствий.
struct Course {
    solids: Vec<Solid>,
    /// Сколько уже пройдено.
    gone: V3,
}

impl Course {
    fn hit(&self, way: &V3) -> Option<Hit> {
        let mut best = None;
        self.solids.iter().for_each(|s| s.first(&self.gone, way, &mut best));
        best
    }

    /// Идёт по `way` до касания и останавливается за просвет до него. В ответе — какую долю пути прошло на самом деле.
    fn go(&mut self, way: &V3) -> Option<Hit> {
        let mut hit = self.hit(way);
        if let Some(hit) = &mut hit {
            hit.at = (hit.at + GAP / dot3(way, &hit.normal).min(-1e-6)).max(0.0);
        }
        self.gone = add3(&self.gone, &scaled(way, hit.as_ref().map_or(1.0, |h| h.at)));
        hit
    }

    /// Выталкивает существо из блоков, в которые оно вошло неглубоко.
    fn free(&mut self) {
        for _ in 0..8 {
            let Some((depth, out)) = self.solids.iter().filter_map(|s| s.deepest(&self.gone)).max_by(|a, b| a.0.total_cmp(&b.0)) else { return };
            self.gone = add3(&self.gone, &scaled(&out, depth + GAP));
        }
    }

    /// Поднимается на ступень, идя по `way`: `None` — так дальше не уйти.
    fn step(&mut self, way: &V3, step: f32, beyond: f32) -> Option<Hit> {
        let from = self.gone;
        self.go(&[0.0, step, 0.0]);
        let lift = self.gone[1] - from[1];
        if lift > GAP {
            self.go(way);
            let far = sub3(&self.gone, &from);
            let landed = self.go(&[0.0, -lift, 0.0]).filter(|h| h.normal[1] >= STEEP);
            if far[0] * far[0] + far[2] * far[2] > beyond * beyond && landed.is_some() && self.gone[1] > from[1] + GAP {
                return landed;
            }
        }
        self.gone = from;
        None
    }
}

/// Куда несёт того, кого задело: поверхность с нормалью `normal` сдвинулась на `by`, и отставать от неё нельзя.
fn shoved(drift: &V3, normal: &V3, by: &V3) -> V3 {
    sub3(drift, &scaled(normal, dot3(&sub3(drift, by), normal).min(0.0)))
}

/// Часть вектора, которая не ведёт в стену.
fn along(way: &V3, normal: &V3) -> V3 {
    sub3(way, &scaled(normal, dot3(way, normal).min(0.0)))
}

impl World {
    /// Шаг существа на `motion`, блоков. Конструкции стоят там, где они сейчас.
    pub fn walk(&self, walker: &Walker, motion: V3, around: &Around) -> Walk {
        let mut walk = self.walk_among(walker, motion, around, |id| !around.through.contains(&id));
        if !around.through.is_empty() {
            let pushed = self.walk_among(walker, motion, &Around::default(), |id| around.through.contains(&id));
            walk.bumps.extend(pushed.bumps);
        }
        walk
    }

    /// Шаг, которому мешают только эти конструкции и рельеф.
    fn walk_among(&self, walker: &Walker, motion: V3, around: &Around, stops: impl Fn(Id) -> bool) -> Walk {
        let motion = tamed(&motion, LEAP);
        let far = length(&motion);
        let space = walker.space(far);
        let table = self.blocks_of();
        let mut solids: Vec<Solid> = self.near(&space).filter(|(id, _)| stops(*id)).map(|(id, body)| walker.solid(id, body, table, &body.frame(), far)).collect();
        solids.extend(walker.terrain(around));
        let mut course = Course { solids, gone: [0.0; 3] };
        course.free();
        let mut bumps = Vec::new();
        let mut ground: Option<Hit> = None;
        let bump = |h: &Hit| self.bump(h.body, h.block, h.normal, walker.middle());

        // вертикаль: стоять можно на пологом, с крутого соскальзывает; так же и вверх — потолок держит, а вдоль нависшей стены летит дальше
        let mut way = [0.0, motion[1], 0.0];
        let mut last: Option<V3> = None;
        for _ in 0..4 {
            if way == [0.0; 3] {
                break;
            }
            let Some(hit) = course.go(&way) else { break };
            if hit.normal[1] >= STEEP {
                ground = Some(hit);
                break;
            }
            bumps.push(bump(&hit));
            if hit.normal[1] <= -STEEP {
                break;
            }
            let left = scaled(&way, 1.0 - hit.at);
            way = along(&left, &hit.normal);
            if let Some(last) = last.filter(|l| dot3(&way, l) < 0.0) {
                // жёлоб между двумя склонами
                let line = cross(&last, &hit.normal);
                way = scaled(&line, dot3(&left, &line) / dot3(&line, &line).max(1e-6));
            }
            last = Some(hit.normal);
        }

        // вдоль опоры: по палубе, а не в неё и не над ней
        let standing = ground.is_some() || walker.footing.is_some() && motion[1] <= 0.0;
        let mut up = ground.map(|h| h.normal).or(walker.footing.filter(|_| standing).map(|f| f.normal));
        let mut left = [motion[0], 0.0, motion[2]];
        let mut walls: Vec<V3> = Vec::new();
        for _ in 0..6 {
            if left[0] * left[0] + left[2] * left[2] < 1e-14 {
                break;
            }
            let mut way = left;
            if let Some(n) = up {
                way[1] = -(left[0] * n[0] + left[2] * n[2]) / n[1];
            }
            let Some(hit) = course.go(&way) else { break };
            left = scaled(&left, 1.0 - hit.at);
            if hit.normal[1] >= STEEP {
                // палуба пошла в гору
                up = Some(hit.normal);
                ground = Some(hit);
                continue;
            }
            let flat = [hit.normal[0], 0.0, hit.normal[2]];
            let size = length(&flat);
            if size < 1e-3 {
                bumps.push(bump(&hit)); // потолок сошёлся с полом
                break;
            }
            let flat = scaled(&flat, 1.0 / size);
            let mut slide = along(&left, &flat);
            if walls.iter().any(|w| dot3(&slide, w) < -1e-6) {
                slide = [0.0; 3];
            }
            if standing && walker.step > 0.0 {
                if let Some(landed) = course.step(&left, walker.step, length(&slide)) {
                    ground = Some(landed);
                    break;
                }
            }
            bumps.push(bump(&hit));
            walls.push(flat);
            left = slide;
        }

        // палуба пошла под гору: ноги идут за ней, а не отрываются
        if standing && motion[1] <= 0.0 {
            let far = (motion[0] * motion[0] + motion[2] * motion[2]).sqrt();
            let from = course.gone;
            match course.go(&[0.0, -(far * 1.2 + 4.0 * GAP), 0.0]) {
                Some(hit) if hit.normal[1] >= STEEP => ground = Some(hit),
                _ => course.gone = from,
            }
        }
        let feet = add(walker.feet, course.gone.map(fine));
        let footing = ground.map(|h| self.footing(walker, h.body, h.block, h.normal, feet));
        Walk { feet, footing, bumps, drift: footing.and_then(|f| self.shift(&f)).unwrap_or_default() }
    }

    /// Нет ли в этой коробке мира блоков конструкций. Касание блоком не считается.
    pub fn fits(&self, low: Point, high: Point) -> bool {
        let size = blocks3(sub(high, low));
        let half = [0, 1, 2].map(|i| size[i].clamp(0.0, 64.0) * 0.5);
        let middle = [0, 1, 2].map(|i| low[i] + fine(half[i]));
        let table = self.blocks_of();
        let free = self.near(&[low, high]).all(|(_, body)| {
            let frame = body.frame();
            let turn = columns(&frame.axes);
            let prism = Prism::new(&half, &[row(&turn, 0), row(&turn, 1), row(&turn, 2)]);
            let local = frame.local(middle);
            let origin = local.map(|c| (c >> FRAC) as i32);
            let start = blocks3(sub(local, origin.map(from_block)));
            let low = [0, 1, 2].map(|i| origin[i] + (start[i] - prism.reach[i]).floor() as i32);
            let high = [0, 1, 2].map(|i| origin[i] + (start[i] + prism.reach[i]).floor() as i32);
            let mut slabs = Vec::new();
            collect(body.volume(), table, origin, low, high, &mut slabs);
            !slabs.iter().any(|slab| prism.overlaps(&start, slab, GAP))
        });
        free
    }

    /// Конструкции за тик сдвинулись: палуба увозит того, кто на ней стоит, а стена толкает того, кто на пути. `drift` — куда
    /// несло того, кто в воздухе: спрыгнув с корабля, он летит дальше вместе с ним.
    pub fn carry(&self, walker: &Walker, drift: V3, around: &Around) -> Walk {
        let middle = walker.middle();
        let mut drift = tamed(&drift, LEAP);
        let mut gone = drift;
        let mut footing = walker.footing.filter(|f| f.body.is_none());
        if let Some((held, body)) = self.held(walker) {
            // куда уехало место под ногами; нормаль повернулась вместе с палубой
            let normal = turned(&columns(&body.frame().axes), &into(&columns(&body.tick.axes), &held.normal));
            gone = blocks3(sub(body.frame().point(held.local), walker.feet));
            gone[1] += walker.lift(&normal);
            footing = Some(Footing { normal, ..held });
        }
        let ride = gone;
        let mut same = true;
        let mut bumps = Vec::new();
        let table = self.blocks_of();
        let space = walker.space(length(&gone));
        let near: Vec<(Id, &Body)> = self.near(&space).collect();
        for _ in 0..3 {
            let mut pushed = false;
            for &(id, body) in &near {
                // весь путь — в осях самой конструкции: от прежнего места в прежней позе до нового в новой
                let frame = body.frame();
                let old = body.tick.local(middle);
                let new = frame.local(add(middle, gone.map(fine)));
                let mut way = blocks3(sub(new, old));
                if way.iter().all(|c| c.abs() < 1e-6) {
                    continue;
                }
                let from = Walker { feet: add(walker.feet, sub(frame.point(old), middle)), ..*walker };
                let solid = from.solid(id, body, table, &frame, length(&way));
                let mut at = solid.start;
                let mut touched = None;
                for _ in 0..4 {
                    let mut hit = None;
                    solid.first_from(&at, &way, &mut hit);
                    let Some(hit) = hit else {
                        at = add3(&at, &way);
                        break;
                    };
                    let normal = into(&solid.turn, &hit.normal);
                    let part = (hit.at + GAP / dot3(&way, &normal).min(-1e-6)).max(0.0);
                    at = add3(&at, &scaled(&way, part));
                    way = along(&scaled(&way, 1.0 - part), &normal);
                    touched = Some(hit);
                }
                if let Some(hit) = touched {
                    let moved = turned(&solid.turn, &sub3(&at, &solid.start));
                    gone = add3(&blocks3(sub(frame.point(old), middle)), &moved);
                    drift = shoved(&drift, &hit.normal, &body.shift(new));
                    (pushed, same) = (true, false);
                    if hit.normal[1] >= STEEP {
                        footing = Some(Footing { body: Some(id), block: hit.block, normal: hit.normal, local: [0; 3] });
                    } else {
                        bumps.push(self.bump(Some(id), hit.block, hit.normal, frame.point(new)));
                    }
                }
            }
            if !pushed {
                break;
            }
        }
        // рельеф не уступает никому
        let mut course = Course { solids: walker.terrain(around).into_iter().collect(), gone: [0.0; 3] };
        for _ in 0..3 {
            let Some(hit) = course.go(&gone) else { break };
            bumps.push(self.bump(None, hit.block, hit.normal, walker.middle()));
            drift = shoved(&drift, &hit.normal, &[0.0; 3]);
            gone = along(&scaled(&gone, 1.0 - hit.at), &hit.normal);
        }
        let at = Walker { feet: add(walker.feet, course.gone.map(fine)), ..*walker };
        same &= course.gone == ride;
        let mut course = Course { solids: near.iter().map(|(id, body)| at.solid(*id, body, table, &body.frame(), DEEP)).collect(), gone: [0.0; 3] };
        course.solids.extend(at.terrain(around));
        course.free();
        let feet = add(at.feet, course.gone.map(fine));
        // кого ничто не сдвинуло, тот стоит точно там же: ошибки округления не копятся
        same &= course.gone == [0.0; 3];
        let footing = footing.map(|f| if same { f } else { self.footing(walker, f.body, f.block, f.normal, feet) });
        Walk { feet, footing, bumps, drift: footing.and_then(|f| self.shift(&f)).unwrap_or(drift) }
    }

    /// Конструкция, на которой существо стоит, и место под его ногами: сдвинутое чем-то ещё, оно стоит уже на другом, а
    /// переставленное далеко — ни на чём.
    fn held(&self, walker: &Walker) -> Option<(Footing, &Body)> {
        let mut footing = walker.footing?;
        let body = self.body(footing.body?)?;
        let sole = [walker.feet[0], walker.feet[1] - fine(walker.lift(&footing.normal)), walker.feet[2]];
        let off = length(&blocks3(sub(body.tick.point(footing.local), sole)));
        if off > SHIFTED {
            footing.local = body.tick.local(sole);
        }
        (off <= LOST).then_some((footing, body))
    }

    /// На сколько за последний тик сдвинулось место под ногами. У рельефа — `None`.
    fn shift(&self, footing: &Footing) -> Option<V3> {
        Some(self.body(footing.body?)?.shift(footing.local))
    }

    /// Стена в точке мира `at` — там, где середина существа.
    fn bump(&self, body: Option<Id>, block: [i32; 3], normal: V3, at: Point) -> Bump {
        let (speed, yields) = body.and_then(|id| self.body(id)).map_or((0.0, 0.0), |b| (dot3(&b.shift(b.frame().local(at)), &normal), b.yields(at, &normal)));
        Bump { body, block, normal, speed, yields }
    }

    fn footing(&self, walker: &Walker, body: Option<Id>, block: [i32; 3], normal: V3, feet: Point) -> Footing {
        let under = [feet[0], feet[1] - fine(walker.lift(&normal)), feet[2]];
        let local = body.and_then(|id| self.body(id)).map_or(under, |b| b.frame().local(under));
        Footing { body, block, normal, local }
    }

    /// Насколько тело поддаётся толчку в точке `at` вдоль `along`, 1/кг.
    pub fn yields(&self, id: Id, at: Point, along: V3) -> f32 {
        self.body(id).map_or(0.0, |body| body.yields(at, &tamed(&along, 1.0)))
    }

    /// Существо массой `mass` кг наступило, ударилось или толкнуло: оно двигалось со скоростью `velocity` и остановилось о
    /// блок. Возвращает импульс, доставшийся конструкции.
    pub fn tread(&mut self, id: Id, point: Point, normal: V3, velocity: V3, mass: f32) -> f32 {
        let Some(body) = self.body(id).filter(|b| b.is_free()) else { return 0.0 };
        let (normal, velocity) = (tamed(&normal, 1.0), tamed(&velocity, FASTEST));
        let closing = -dot3(&normal, &sub3(&velocity, &body.velocity_at(point)));
        if closing <= 0.0 || mass <= 0.0 {
            return 0.0;
        }
        // удар без отскока двух тел: лёгкий плот под существом просядет, а не улетит
        let push = closing / (1.0 / mass + body.yields(point, &normal));
        if let Some(body) = self.body_mut(id) {
            body.strike(scaled(&normal, -push), point);
        }
        push
    }
}

/// Пересекаются ли коробки.
pub(crate) fn meet(a: &[Point; 2], b: &[Point; 2]) -> bool {
    (0..3).all(|i| a[0][i] <= b[1][i] && b[0][i] <= a[1][i])
}
