//! Поломка блоков от удара.
//!
//! Пока тела сближаются, удар сжимает два блока и совершает работу: сила на путь. Работы больше, чем выдерживает слабый из
//! двух, — он ломается посреди удара. Тело к этому мигу теряет ровно ту энергию, что ушла в блоки, а подшаг считается заново
//! уже с дырой. Поэтому корабль, пробивший стекло, летит дальше, а не отскакивает от места, где стекла больше нет.
//!
//! - **Пятно.** Касания есть только у углов и рёбер, но плоский борт давит всей плоскостью. Сила раскладывается по всем
//!   прижатым друг к другу блокам так, чтобы сохранились и она сама, и её момент. Груз сломанного тут же ложится на соседей, см.
//!   [`crate::crush`].
//! - **Кто ломается.** Всю работу принимает слабый из двух блоков; равные делят её пополам. Блок под защитой прочнее любого:
//!   ломается то, что в него врезалось.
//! - **Толща.** Из тонкой стены блок вылетает целиком, а в глубине его обломкам некуда деться, и давить приходится всю дорогу. Поэтому
//!   к прочности прибавляется по одной на каждый блок позади ([`Group::hold`]): стену выбивает пробкой, и энергия на это растёт как
//!   квадрат толщины (Рехт, Ипсон), а в скалу вдавливаются вплоть до [`THICK`] раз труднее (у Форрестола — от 7 до 20). Место только что
//!   раздавленного соседа свободным не считается: там щебень ([`crate::rubble`]).
//! - **Трещины.** Недобитый блок помнит, сколько в него уже вложено ([`Wear`]), и следующий удар его добивает.
//! - **Трение.** Работа скольжения уходит в тепло и блоков не портит, пока сила на блок меньше той, что его раздавит. Больше —
//!   поверхность крошится, и вся эта работа достаётся ей. Без этого вырванный из земли холм намертво клинило бы в собственной яме:
//!   трение перекашивает его, стенки давят сильнее, растёт и трение — а выдержать такое не может ни одна стена.
//! - **Обломки.** Сломанное ещё надо сдвинуть с дороги: тело делится с ним скоростью, `v' = v·M / (M + m)`. Вместе с прочностью это закон
//!   Понселе, `F = A·(S + ρ·v²)`: быстрее 30 блоков/с камень держит уже не прочностью, а массой.
//! - **Вес** улёгшегося тела работы не совершает, пока опора держит. А держит ли она, смотрит [`crate::sag`].

use crate::crush::{collapse, outline, time_for, twice, Cell, Load, Spot};
use crate::group::{closing, price, state_at, Contact, Desk, Ground, Group, FOREVER};
use crate::math::{blocks, blocks3, columns, fine};
use crate::plow::WRECKS;
use crate::slots::{Id, WALL};
use crate::watch::{clock, Phase};
use crate::world::{around, wider, SKIRT};
use kernel::fixed::{add, block, sub, Point, BLOCK};
use kernel::mass::PER_KILOGRAM;
use kernel::rot::Frame;
use kernel::section::{cell, Section};
use kernel::volume::Volume;
use solver::small::{add3, cross, dot3, length, scaled, sub3, V3};

/// Столько раз за подшаг удар может пробить что-то ещё. Кто не успел, тех снесёт [`Group::plow`]: от 16 повторов яма та же, а считать их
/// в полтора раза дольше.
pub(crate) const ROUNDS: u32 = 4;
/// Удар слабее этой доли прочности следа не оставляет.
const SCRATCH: f32 = 0.1;
/// Столько тиков блок помнит трещины: столько же их показывает сама игра.
pub(crate) const HEAL: u32 = 400;
/// Насколько блок успевает сжаться до поломки, блоков: места, где осталось меньше, уже давят.
pub(crate) const CRUSH: f32 = 1.0 / 16.0;
/// Сила, которая раздавит блок, на джоуль его прочности: работа — это сила на путь. У камня выходит 16 МН, у земли 2,4.
pub(crate) const CRUMBLE: f32 = 1.0 / CRUSH;
/// Крепче этого толща блок не делает: сила, которая его раздавила, проходит блок насквозь.
const THICK: i32 = CRUMBLE as i32;
/// Какая доля работы скольжения достаётся раздавленному блоку. Стереть камень в крошку куда дороже, чем расколоть ударом: на кубометр
/// уходит 10–25 МДж, а не один.
const GRIND: f32 = 0.1;
/// Вместо места тела в группе: рельеф и стена границы мира.
pub(crate) const LAND: u32 = u32::MAX;
const BORDER: u32 = u32::MAX - 1;
/// Как глубоко под поверхностью искать прижатый блок: сначала у самой, потом под ковром и прочей мелочью.
const DEPTHS: [f32; 2] = [1.0 / 32.0, 0.125];

/// Блок, сломанный ударом.
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Smashed {
    /// Чей он; `None` — рельефа.
    pub body: Option<Id>,
    pub block: [i32; 3],
    /// Обо что; `None` — о рельеф, [`WALL`] — о границу мира.
    pub by: Option<Id>,
    /// Скорость сближения, блоков/с.
    pub speed: f32,
}

/// Блок, который удар повредил, но не сломал.
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Cracked {
    pub body: Option<Id>,
    pub block: [i32; 3],
    /// Какая доля прочности уже потрачена.
    pub part: f32,
}

/// Трещины блока.
#[derive(Clone, Copy, PartialEq, Debug, Default)]
pub(crate) struct Wear {
    /// Сколько работы в него вложено, Дж: как если бы он стоял один.
    pub taken: f32,
    pub strength: f32,
    /// Тик последнего удара.
    pub when: u32,
    /// Состояние блока: сменилось — и трещин нет.
    pub state: u32,
}

/// Работа удара над одним блоком. Удар прошёл долю `s` — совершено `first·s − second·s²/2`.
#[derive(Clone, Copy)]
struct Strain {
    island: u32,
    /// Место тела в группе или [`LAND`].
    whose: u32,
    block: [i32; 3],
    /// То же или [`BORDER`].
    by: u32,
    load: Load,
    /// До этой доли удара силы лежали иначе, и вот какая работа к ней совершена.
    from: f32,
    done: f32,
    /// Сломался ещё в каскаде.
    broken: bool,
    /// Сколько работы блок выдержит, Дж, и во сколько раз это больше его собственной прочности.
    left: f32,
    hold: f32,
    strength: f32,
    state: u32,
    /// Сколько работы уйдёт на его обломки: масса на квадрат скорости. Ноль — расталкивать их некому.
    debris: f32,
}

impl Strain {
    /// Работа к доле `s`.
    fn work(&self, s: f32) -> f32 {
        if s < self.from {
            return self.done * s / self.from;
        }
        self.done + self.load.work(s) - self.load.work(self.from)
    }
}

/// Рабочее место: списки не освобождаются между ударами.
#[derive(Default)]
pub(crate) struct Scene {
    /// Прижатые касания одного удара: высота вдоль нормали и номер в общем списке.
    flat: Vec<(f32, usize)>,
    taken: Vec<bool>,
    spots: Vec<Spot>,
    /// Чей блок, какой и под какой точкой.
    seats: Vec<(usize, [i32; 3], u32)>,
    cells: Vec<Cell>,
    loads: Vec<([f32; 2], f32)>,
    strains: Vec<Strain>,
    /// Удары: чей он, что легло на всё его пятно и место одного из его касаний в общем списке.
    blows: Vec<(u32, Load, usize)>,
    /// Кучи, где в последний раз что-то сломалось.
    holed: Vec<u32>,
    rim: Vec<[f32; 2]>,
}

/// Направление удара: точка отсчёта, нормаль от второго тела к первому и две оси вдоль граней.
struct Plane {
    zero: Point,
    normal: V3,
    axes: [V3; 2],
    /// Где внутри своего блока лежит `zero`.
    inside: [f32; 2],
}

impl Plane {
    fn flat(&self, point: Point) -> [f32; 2] {
        let r = blocks3(sub(point, self.zero));
        self.axes.map(|axis| dot3(&r, &axis))
    }

    /// Точка мира над местом `at` на высоте `up`.
    fn point(&self, at: [f32; 2], up: f32) -> Point {
        let r = add3(&add3(&scaled(&self.axes[0], at[0]), &scaled(&self.axes[1], at[1])), &scaled(&self.normal, up));
        add(self.zero, r.map(fine))
    }
}

impl Group {
    /// Ломает то, что не выдержало удара. `true` — что-то сломано: скорости уже другие, подшаг надо считать заново.
    pub(crate) fn smash(&mut self, ground: &Ground, desk: &mut Desk, time: f32) -> bool {
        let _clock = clock(Phase::Smash);
        // за удар совершается не больше этой работы: слабые касания дальше не идут
        let work: f32 = desk.contacts.iter().filter(|c| c.wounds()).map(|c| c.load * c.approach.max(0.0) + length(&c.drag) * c.slip).sum();
        if work <= ground.weakest * SCRATCH {
            return false;
        }
        let mut scene = std::mem::take(&mut desk.scene);
        scene.strains.clear();
        scene.blows.clear();
        let mut start = 0;
        for near in desk.contacts.chunk_by(|a, b| a.pair == b.pair) {
            if near.iter().any(Contact::wounds) {
                self.effort += self.strain(ground, desk, start, near, &mut scene, time);
            }
            start += near.len();
        }
        let broken = self.yield_to(ground, desk, &mut scene);
        desk.scene = scene;
        broken
    }

    pub(crate) fn volume<'a>(&'a self, ground: &'a Ground, of: Option<usize>) -> &'a Volume {
        match of {
            Some(i) => &self.members[i].body.volume,
            None => self.land(ground),
        }
    }

    /// Рельеф группы: общий, пока она его не ломала.
    pub(crate) fn land<'a>(&'a self, ground: &'a Ground) -> &'a Volume {
        self.terrain.as_ref().unwrap_or(&ground.terrain)
    }

    /// Раскладывает удары одной пары тел по блокам. `start` — место первого из её касаний в общем списке. Возвращает, сколько это
    /// стоило.
    ///
    /// Всё, что прижато с одной стороны, — один удар, сколько бы в этой поверхности ни было ступеней: решённая сила лежит только на
    /// крайних касаниях, а давит жёсткое тело всем, чем упёрлось.
    fn strain(&self, ground: &Ground, desk: &Desk, start: usize, near: &[Contact], scene: &mut Scene, time: f32) -> u64 {
        let mut effort = 0;
        scene.taken.clear();
        scene.taken.resize(near.len(), false);
        for i in 0..near.len() {
            let first = &near[i];
            if scene.taken[i] || !first.wounds() {
                continue;
            }
            scene.flat.clear();
            for (k, c) in near.iter().enumerate() {
                if !scene.taken[k] && c.wall == first.wall && dot3(&c.normal, &first.normal) > 0.99 {
                    scene.taken[k] = true;
                    if c.touches || c.gap - closing(&self.members, |i| desk.moves[i], c).0 * time <= CRUSH {
                        scene.flat.push((dot3(&blocks3(sub(c.point, first.point)), &first.normal), start + k));
                    }
                }
            }
            scene.flat.sort_unstable_by(|a, b| a.0.total_cmp(&b.0).then(a.1.cmp(&b.1)));
            let plane = self.plane(desk, first);
            scene.spots.clear();
            let mut from = 0;
            while from < scene.flat.len() {
                let level = scene.flat[from].0;
                let to = from + scene.flat[from..].iter().take_while(|f| f.0 <= level + 2.0 * CRUSH).count();
                effort += self.patch(ground, desk, &plane, from..to, scene) as u64 * price::SCAN;
                from = to;
            }
            effort += scene.spots.len() as u64 * price::SPOT;
            self.press(ground, desk, &plane, scene, time);
        }
        effort
    }

    /// Плоскость удара: оси берутся по граням того тела, которому они ближе.
    fn plane(&self, desk: &Desk, first: &Contact) -> Plane {
        let frames = self.frames(desk, first);
        let turns = frames.map(|f| columns(&f.axes));
        let mut best = (0.0, 0, 0);
        for (side, turn) in turns.iter().enumerate() {
            for (k, axis) in turn.iter().enumerate() {
                let along = dot3(axis, &first.normal).abs();
                if along >= best.0 {
                    best = (along, side, k);
                }
            }
        }
        let (_, side, k) = best;
        let (u, v) = ((k + 1) % 3, (k + 2) % 3);
        let local = frames[side].local(first.point);
        Plane { zero: first.point, normal: first.normal, axes: [turns[side][u], turns[side][v]], inside: [u, v].map(|i| blocks(local[i] & (BLOCK - 1))) }
    }

    fn frames(&self, desk: &Desk, c: &Contact) -> [Frame; 2] {
        [desk.frames[c.a], c.b.map_or(Frame::WORLD, |b| desk.frames[b])]
    }

    /// Пятно касания на одной высоте: где под касаниями `scene.flat[of]` блоки обоих тел прижаты друг к другу. Возвращает, сколько точек
    /// просмотрено.
    fn patch(&self, ground: &Ground, desk: &Desk, plane: &Plane, of: std::ops::Range<usize>, scene: &mut Scene) -> usize {
        let Scene { flat, spots, rim, .. } = scene;
        let (flat, known) = (&flat[of], spots.len());
        let of = |f: &(f32, usize)| &desk.contacts[f.1];
        let first = of(&flat[0]);
        let frames = self.frames(desk, first);
        let volumes = [&self.members[first.a].body.volume, self.volume(ground, first.b)];
        let share = 1.0 / flat.len() as f32;
        // середина между поверхностями и половина зазора между ними
        let up = flat.iter().map(|f| f.0).sum::<f32>() * share;
        let half = flat.iter().map(|f| of(f).gap).sum::<f32>() * share / 2.0;
        // начало и оси плоскости в осях каждого тела: точек много, и поворачивать каждую незачем
        let zeros = [1.0, -1.0].map(|sign| DEPTHS.map(|deep| plane.point([0.0; 2], up + sign * (half.max(0.0) + deep))));
        let zeros: [[Point; 2]; 2] = std::array::from_fn(|side| zeros[side].map(|point| frames[side].local(point)));
        let axes = frames.map(|frame| {
            let own = columns(&frame.axes);
            plane.axes.map(|axis| own.map(|c| dot3(&c, &axis)))
        });
        // чьи блоки у поверхностей над этим местом; `nudge` — в глубь каждого тела от самого края
        let pressed = |at: [f32; 2], nudge: Option<[[f32; 2]; 2]>| -> Option<[[i32; 3]; 2]> {
            let mut out = [[0; 3]; 2];
            for side in 0..2 {
                let under = |zero: &Point, at: [f32; 2]| {
                    let point = add(*zero, add3(&scaled(&axes[side][0], at[0]), &scaled(&axes[side][1], at[1])).map(fine));
                    // за границей мира блоков нет, а давит она всей плоскостью
                    if side == 1 && first.wall { Some(point.map(block)) } else { volumes[side].block_at(&point, &ground.blocks) }
                };
                let aside = nudge.map(|n| [0, 1].map(|k| at[k] + n[side][k] * CRUSH));
                out[side] = zeros[side].iter().find_map(|zero| under(zero, at).or_else(|| aside.and_then(|at| under(zero, at))))?;
            }
            Some(out)
        };
        let mut scanned = 0;

        rim.clear();
        rim.extend(flat.iter().map(|f| plane.flat(of(f).point)));
        let mut low = rim[0];
        let mut high = rim[0];
        for p in rim.iter() {
            low = [low[0].min(p[0]), low[1].min(p[1])];
            high = [high[0].max(p[0]), high[1].max(p[1])];
        }
        let hull = outline(rim);
        let area: f32 = (0..hull.len()).map(|i| twice(&hull[0], &hull[i], &hull[(i + 1) % hull.len()])).sum::<f32>() / 2.0;
        let step = if area <= 256.0 { 0.5 } else { 1.0 };
        if area > 1e-3 {
            let range = [0, 1].map(|i| {
                let place = |c: f32| (c + plane.inside[i]) / step - 0.5;
                (place(low[i]).ceil() as i32, place(high[i]).floor() as i32)
            });
            for y in range[1].0..=range[1].1 {
                for x in range[0].0..=range[0].1 {
                    let at = [(x as f32 + 0.5) * step - plane.inside[0], (y as f32 + 0.5) * step - plane.inside[1]];
                    if (0..hull.len()).all(|i| twice(&hull[i], &hull[(i + 1) % hull.len()], &at) >= -1e-3) {
                        scanned += 1;
                        spots.extend(pressed(at, None).map(|blocks| Spot { at, up, blocks, ..Spot::default() }));
                    }
                }
            }
        }
        if spots.len() == known {
            // касание ребром или углом: точки вдоль самого длинного отрезка между касаниями
            let size = |a: &[f32; 2], b: &[f32; 2]| (a[0] - b[0]).hypot(a[1] - b[1]);
            let mut ends = (0.0, hull[0], hull[0]);
            for (i, a) in hull.iter().enumerate() {
                for b in &hull[i + 1..] {
                    if size(a, b) > ends.0 {
                        ends = (size(a, b), *a, *b);
                    }
                }
            }
            // от края — к серединам блоков, которых коснулись
            let nudge = [0, 1].map(|side| {
                let mut sum = [0.0f32; 2];
                for c in flat.iter().map(of) {
                    let middle = frames[side].point(c.blocks[side].map(|b| ((b as i64) << 32) + BLOCK / 2));
                    let (to, from) = (plane.flat(middle), plane.flat(c.point));
                    sum = [sum[0] + to[0] - from[0], sum[1] + to[1] - from[1]];
                }
                let size = sum[0].hypot(sum[1]).max(1e-6);
                sum.map(|c| c / size)
            });
            let count = (ends.0 / step).ceil().max(1.0) as usize;
            scanned += count;
            for i in 0..count {
                let part = (i as f32 + 0.5) / count as f32;
                let at = [0, 1].map(|k| ends.1[k] + (ends.2[k] - ends.1[k]) * part);
                spots.extend(pressed(at, Some(nudge)).map(|blocks| Spot { at, up, blocks, ..Spot::default() }));
            }
        }
        if spots.len() == known {
            spots.extend(flat.iter().map(|f| Spot { at: plane.flat(of(f).point), up: f.0, blocks: of(f).blocks, ..Spot::default() }));
        }
        scanned
    }

    /// Делит удар между блоками пятна и записывает, какую работу принял каждый и кто сломался.
    fn press(&self, ground: &Ground, desk: &Desk, plane: &Plane, scene: &mut Scene, time: f32) {
        let Scene { flat, spots, seats, cells, loads, strains, blows, .. } = scene;
        let of = |f: &(f32, usize)| &desk.contacts[f.1];
        let first = of(&flat[0]);
        let ends = [Some(first.a), first.b];
        // скорость вдоль `line` меняется линейно: в точке отсчёта, вдоль двух осей и вдоль нормали
        let field = |line: &V3, speed: &dyn Fn(usize) -> (V3, V3)| {
            let mut out = [0.0f32; 4];
            for (end, sign) in ends.into_iter().zip([1.0, -1.0]) {
                let Some(i) = end else { continue };
                let (velocity, spin) = speed(i);
                let arm = blocks3(sub(plane.zero, self.members[i].body.center_in_world()));
                out[0] += sign * dot3(line, &add3(&velocity, &cross(&spin, &arm)));
                for (out, axis) in out[1..].iter_mut().zip([&plane.axes[0], &plane.axes[1], &plane.normal]) {
                    *out += sign * dot3(line, &cross(&spin, axis));
                }
            }
            out
        };
        let own = |i: usize| self.members[i].own_speed();
        let gained = |i: usize| (sub3(&desk.settled[i].0, &desk.loose[i].0), sub3(&desk.settled[i].1, &desk.loose[i].1));
        let (before, change) = (field(&plane.normal, &own), field(&plane.normal, &gained));
        // трение делится между точками так же, как прижатие: столько его на единицу силы и вот куда оно тянет
        let (load, drag) = flat.iter().map(of).fold((0.0, [0.0; 3]), |(load, drag), c| (load + c.load, add3(&drag, &c.drag)));
        let drag = scaled(&drag, 1.0 / load);
        let slide = flat.iter().any(|f| of(f).grinds).then(|| [field(&drag, &own), field(&drag, &gained)]);
        let owners = [first.a as u32, if first.wall { BORDER } else { first.b.map_or(LAND, |i| i as u32) }];
        let volumes = [&self.members[first.a].body.volume, self.volume(ground, first.b)];

        seats.clear();
        for (n, spot) in spots.iter_mut().enumerate() {
            let along = |f: &[f32; 4]| f[0] + f[1] * spot.at[0] + f[2] * spot.at[1] + f[3] * spot.up;
            let approach = -along(&before);
            spot.rush = if approach > 0.0 { [approach, along(&change)] } else { [0.0; 2] };
            spot.rub = match &slide {
                Some([before, change]) if along(before) < 0.0 => [-along(before) * GRIND, along(change) * GRIND],
                _ => [0.0; 2],
            };
            seats.extend([0, 1].map(|side| (side, spot.blocks[side], n as u32)));
        }
        // куда удар толкает блоки каждого тела, в его осях
        let frames = self.frames(desk, first);
        let ways = [1.0, -1.0].map(|sign| scaled(&plane.normal, sign));
        let ways: [[i32; 3]; 2] = std::array::from_fn(|side| {
            let along = columns(&frames[side].axes).map(|axis| dot3(&axis, &ways[side]));
            let most = (0..3).fold(0, |best, i| if along[i].abs() > along[best].abs() { i } else { best });
            std::array::from_fn(|i| if i == most { along[i].signum() as i32 } else { 0 })
        });
        // соседние точки обычно на одном блоке
        seats.sort_unstable();
        cells.clear();
        for same in seats.chunk_by(|a, b| (a.0, a.1) == (b.0, b.1)) {
            let (side, block, _) = same[0];
            let (left, strength, state) = if owners[side] == BORDER { (f32::INFINITY, f32::INFINITY, 0) } else { self.endurance(ground, ends[side], volumes[side], block) };
            for seat in same {
                spots[seat.2 as usize].cells[side] = cells.len() as u32;
            }
            cells.push(Cell::new(side, block, state, strength, left));
        }
        for spot in spots.iter_mut() {
            // уступает тот, чей материал слабее, какой бы толстой ни была стена
            let [a, b] = spot.cells.map(|c| cells[c as usize].own);
            spot.shares = if a == b || (a - b).abs() <= 0.01 * a.min(b) {
                [0.5, 0.5]
            } else if a < b {
                [1.0, 0.0]
            } else {
                [0.0, 1.0]
            };
        }
        loads.clear();
        loads.extend(flat.iter().map(of).filter(|c| c.load > 0.0).map(|c| (plane.flat(c.point), c.load)));
        let hold = |c: &Cell| self.hold(ground, ends[c.side], c.block, ways[c.side], c.strength);
        let (passed, whole) = collapse(loads, spots, cells, CRUMBLE * time, hold);

        let island = ends.into_iter().flatten().map(|i| desk.root[i]).find(|&r| r != u32::MAX).unwrap_or(u32::MAX);
        blows.push((island, whole, flat[0].1));
        let pushes = self.pushes(ends);
        for c in cells {
            if !c.broken {
                // удар оставит след, только если вложит в блок достаточно
                let most = c.done + c.load.rest(passed);
                if most <= SCRATCH * c.strength {
                    continue;
                }
                c.ask(hold);
                if most <= SCRATCH * c.strength * c.hold {
                    continue;
                }
            }
            let mut load = c.load;
            if c.broken {
                // в каскаде он забрал всё, что выдерживал
                (load.first, load.second) = (c.whole() / passed.max(f32::MIN_POSITIVE), 0.0);
            }
            let speed = c.load.rush / c.load.push.max(f32::MIN_POSITIVE);
            let mass = ground.weights.get(c.state).mass as f32 / PER_KILOGRAM as f32 * pushes[1 - c.side];
            strains.push(Strain {
                island,
                whose: owners[c.side],
                block: c.block,
                by: owners[1 - c.side],
                load,
                from: if c.broken { 0.0 } else { passed },
                done: if c.broken { 0.0 } else { c.done },
                broken: c.broken,
                left: c.whole(),
                hold: c.hold,
                strength: c.strength,
                state: c.state,
                debris: mass * speed * speed,
            });
        }
    }

    /// Обломки одного тела расталкивает другое, а стоящее никого не расталкивает. Импульс у нас общий на обоих, поэтому масса обломков
    /// берётся с весом: сближение замедлится ровно так, как если бы толчок достался только тому, кто их толкает.
    pub(crate) fn pushes(&self, ends: [Option<usize>; 2]) -> [f32; 2] {
        match ends.map(|end| end.filter(|&i| self.members[i].moves()).map(|i| self.members[i].body.mass())) {
            [Some(a), Some(b)] => [b / (a + b), a / (a + b)],
            [a, b] => [a, b].map(|m| if m.is_some() { 1.0 } else { 0.0 }),
        }
    }

    /// Сколько работы блок ещё выдержит, сколько выдерживал целый, Дж, и его состояние.
    pub(crate) fn endurance(&self, ground: &Ground, of: Option<usize>, volume: &Volume, at: [i32; 3]) -> (f32, f32, u32) {
        let state = state_at(volume, at);
        let strength = ground.strength(state);
        let key = (of.map_or(0, |i| self.members[i].id), at);
        if ground.spares(key.0, at) {
            return (f32::INFINITY, f32::INFINITY, state);
        }
        let taken = |wear: Option<&Wear>| wear.filter(|w| w.state == state).map_or(0.0, |w| w.taken);
        ((strength - taken(ground.wear.get(&key)) - taken(self.dents.get(&key))).max(0.0), strength, state)
    }

    /// Ломает блоки, над которыми совершено слишком много работы, и тормозит тела ровно на эту работу и на разгон обломков.
    fn yield_to(&mut self, ground: &Ground, desk: &Desk, scene: &mut Scene) -> bool {
        let Scene { strains, blows, holed, .. } = scene;
        strains.sort_unstable_by_key(|s| (s.island, s.whose, s.block, s.by));
        strains.dedup_by(|next, kept| {
            let same = (next.island, next.whose, next.block) == (kept.island, kept.whose, kept.block);
            if same {
                kept.load.first += next.load.first;
                kept.load.second += next.load.second;
                kept.load.rush += next.load.rush;
                kept.load.push += next.load.push;
                kept.from = kept.from.max(next.from);
                kept.done += next.done;
                kept.broken |= next.broken;
                (kept.left, kept.hold) = if next.left < kept.left { (next.left, next.hold) } else { (kept.left, kept.hold) };
                kept.debris = kept.debris.max(next.debris);
            }
            same
        });
        for s in strains.iter_mut() {
            s.broken |= s.done + s.load.rest(s.from) > s.left;
        }
        holed.clear();
        let any = strains.iter().any(|s| s.broken);
        let mut holes: Vec<(u32, [i32; 3])> = Vec::new();
        for hit in strains.chunk_by(|a, b| a.island == b.island) {
            let island = hit[0].island;
            let (mut all, mut need, mut debris, mut count) = (Load::default(), 0.0f32, 0.0f32, 0);
            for s in hit.iter().filter(|s| s.broken) {
                all.first += s.load.first;
                all.second += s.load.second;
                need += s.left;
                debris += s.debris;
                count += 1;
            }
            if any && count == 0 {
                continue; // этот удар посчитается ещё раз
            }
            let mut part = 1.0;
            if count > 0 {
                // доля удара, к которой в сломанные блоки вложено ровно столько, сколько они выдерживали
                part = time_for(need, &all, 0.0).unwrap_or(1.0);
                // остаток делится между телом и обломками, как при любом неупругом ударе
                let whole: f32 = blows.iter().filter(|b| b.0 == island).map(|b| b.1.first).sum();
                part += (1.0 - part) * debris / (whole + debris).max(f32::MIN_POSITIVE);
                holed.push(island);
                for (_, load, near) in blows.iter().filter(|b| b.0 == island) {
                    self.strike(&desk.contacts[*near], load.rush / load.push.max(f32::MIN_POSITIVE), load.push * part, load.work(part));
                }
                for i in 0..self.members.len() {
                    if desk.root[i] == island {
                        let body = &mut self.members[i].body;
                        body.velocity = add3(&body.velocity, &scaled(&sub3(&desk.settled[i].0, &desk.loose[i].0), part));
                        body.spin = add3(&body.spin, &scaled(&sub3(&desk.settled[i].1, &desk.loose[i].1), part));
                    }
                }
            }
            for s in hit {
                let id = |seat: u32| match seat {
                    LAND => None,
                    BORDER => Some(WALL),
                    _ => Some(self.members[seat as usize].id),
                };
                let key = (id(s.whose).unwrap_or(0), s.block);
                if s.broken {
                    self.dents.remove(&key);
                    self.smashed.push(Smashed { body: id(s.whose), block: s.block, by: id(s.by), speed: s.load.rush / s.load.push.max(f32::MIN_POSITIVE) });
                    holes.push((s.whose, s.block));
                    for seat in [s.whose, s.by].into_iter().filter(|seat| *seat < BORDER) {
                        self.members[seat as usize].body.wrecks = WRECKS;
                    }
                } else {
                    let work = s.work(part);
                    if work > 0.0 {
                        let dent = self.dents.entry(key).or_insert(Wear { strength: s.strength, state: s.state, ..Wear::default() });
                        dent.taken += work / s.hold;
                    }
                }
            }
        }
        self.pierce(ground, holes);
        any
    }

    /// Во сколько раз блок в клетке `at` крепче оттого, что его обломкам некуда деться. Удар толкает его в сторону `way`.
    ///
    /// Каждый блок позади прибавляет одну его прочность, если сам не слабее. С открытого бока обломки уходят, и толща помогает меньше.
    /// Секция рельефа, которой ещё нет, — не пустота: она как этот же блок.
    pub(crate) fn hold(&self, ground: &Ground, of: Option<usize>, at: [i32; 3], way: [i32; 3], strength: f32) -> f32 {
        let (volume, id) = (self.volume(ground, of), of.map_or(0, |i| self.members[i].id));
        // у группы своя копия только того рельефа, что рядом с ней
        let find = |home: [i32; 3]| volume.get(home).or_else(|| if of.is_none() { ground.terrain.get(home) } else { None });
        let hidden = |home: [i32; 3]| of.is_none() && (ground.heights[0]..ground.heights[1]).contains(&home[1]);
        let mut near: Option<([i32; 3], Option<&Section>)> = None;
        let mut helps = |at: [i32; 3]| {
            let home = at.map(|c| c >> 4);
            let section = match near {
                Some((known, section)) if known == home => section,
                _ => near.insert((home, find(home))).1,
            };
            let Some(section) = section else { return if hidden(home) { 1.0 } else { 0.0 } };
            let state = section.state(cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize));
            if state == 0 { 0.0 } else { (ground.strength(state) / strength).min(1.0) }
        };
        let mut sides = 0.0;
        for i in (0..3).filter(|&i| way[i] == 0) {
            for sign in [-1, 1] {
                let mut side = at;
                side[i] += sign;
                let help = helps(side);
                let rubble = help == 0.0 && (self.rubble.fills(id, side) || ground.rubble.fills(id, side));
                sides += if rubble { 1.0 } else { help } / 4.0;
            }
        }
        let mut deep = 0.0;
        for n in 1..THICK {
            let one = if sides > 0.0 { helps([0, 1, 2].map(|i| at[i] + way[i] * n)) } else { 0.0 };
            if one == 0.0 {
                break;
            }
            deep += one;
        }
        1.0 + deep * sides * sides
    }

    /// Вынимает сломанные блоки: чьи они и какие.
    pub(crate) fn pierce(&mut self, ground: &Ground, mut holes: Vec<(u32, [i32; 3])>) {
        self.pairs.iter_mut().for_each(|pair| pair.rouse());
        holes.sort_unstable();
        for &(whose, block) in &holes {
            let id = if whose == LAND { 0 } else { self.members[whose as usize].id };
            self.rubble.add(id, block, 0);
        }
        let mut lost = Vec::new();
        for part in holes.chunk_by(|a, b| a.0 == b.0) {
            let cells: Vec<[i32; 3]> = part.iter().map(|h| h.1).collect();
            if part[0].0 == LAND {
                if self.terrain.is_none() {
                    self.terrain = Some(self.own_land(ground));
                }
                if let Some(land) = &mut self.terrain {
                    land.pierce(&cells, &ground.blocks, &mut lost);
                }
            } else {
                let body = &mut self.members[part[0].0 as usize].body;
                body.volume.pierce(&cells, &ground.blocks, &mut lost);
                body.outline();
                body.strip();
                body.holes.add(cells);
            }
            self.torn.extend(lost.drain(..).map(|at| (part[0].0, at)));
        }
    }

    /// Подшаг ломал, сколько мог, а всё ещё ломается. Дальше в таких кучах держит только вечное: бедрок, граница мира, блоки под защитой.
    /// Остальное тело встретит в следующем подшаге, а упор в него отнял бы у тела энергию, которую этим блокам не поглотить.
    pub(crate) fn burst(&self, ground: &Ground, desk: &mut Desk) {
        self.thin(ground, desk);
        let Desk { contacts, root, scene, .. } = desk;
        contacts.retain(|c| {
            let ends = [Some(c.a), c.b];
            let holed = ends.into_iter().flatten().any(|i| scene.holed.contains(&root[i]));
            !holed || c.wall || (0..2).all(|side| self.endurance(ground, ends[side], self.volume(ground, ends[side]), c.blocks[side]).0.is_infinite())
        });
    }

    /// Находит новые углы и рёбра там, где что-то сломалось: они нужны только новому поиску касаний.
    pub(crate) fn patch_up(&mut self, ground: &Ground) {
        self.torn.sort_unstable();
        self.torn.dedup();
        self.effort += self.torn.len() as u64 * price::TORN;
        for (whose, at) in self.torn.drain(..) {
            let volume = if whose == LAND { self.terrain.as_mut() } else { Some(&mut self.members[whose as usize].body.volume) };
            if let Some((volume, index)) = volume.and_then(|v| v.find(at).map(|index| (v, index))) {
                volume.prepare(index, &ground.blocks);
            }
        }
    }

    /// Своя копия рельефа вокруг группы: общий читают и другие.
    fn own_land(&self, ground: &Ground) -> Volume {
        let mut spaces = Vec::new();
        for pair in self.pairs.iter().filter(|p| p.b.is_none()) {
            let member = &self.members[pair.a];
            if let Some(space) = member.route.space(&member.body) {
                let [low, high] = around(&wider(space, fine(SKIRT)));
                // соседи нужны, чтобы пересчитать углы у края
                spaces.push([low.map(|c| c - 1), high.map(|c| c + 1)]);
            }
        }
        ground.terrain.part(|at| spaces.iter().any(|[low, high]| (0..3).all(|i| low[i] <= at[i] && at[i] <= high[i])))
    }
}

impl Ground {
    /// Прочность блока в этом состоянии, Дж. У вечного — бесконечная: большим числом его не заменить, найдётся и холм потяжелее.
    fn strength(&self, state: u32) -> f32 {
        let material = self.materials.get(self.blocks.state(state).material as usize);
        material.filter(|m| m.strength < FOREVER).map_or(f32::INFINITY, |m| m.strength * 1000.0)
    }
}

impl Wear {
    /// Стоит ли помнить такой след.
    pub fn is_seen(&self) -> bool {
        self.taken >= SCRATCH * self.strength
    }
}
