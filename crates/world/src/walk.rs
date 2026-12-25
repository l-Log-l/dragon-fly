//! Ход существ среди конструкций.
//!
//! Коробка существа в игре прямая потому, что прямо стоят блоки вокруг него. Поэтому и в осях конструкции она прямая: там, как и в
//! мире, коробка встречает коробки. Проход корабля впору тем же, кому и на земле, как бы корабль ни стоял, а его поворот никого не
//! зажмёт.
//!
//! Внизу у существа куб, и он на одном месте, как конструкцию ни поверни. Остальное тело вытянуто от него вдоль той её оси, что ближе
//! всех к вертикали. Когда корабль ложится на бок, ближайшей становится другая; выпрямиться вдоль неё существо может, только если там
//! есть место, иначе остаётся лежать.
//!
//! Швов между блоками существо не чувствует: грань, прикрытая соседним блоком, препятствием не бывает.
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
/// Из-за просвета под ногами существо задевает потолок ровно по своему росту. Кто вошёл в блок на такой волос, тот ещё снаружи.
const GRAZE: f32 = 2.5 * GAP;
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

/// Сторона решётки: −x, −y, −z, +x, +y, +z.
pub type Side = u8;

fn unit(side: Side) -> V3 {
    let mut unit = [0.0; 3];
    unit[side as usize % 3] = if side < 3 { -1.0 } else { 1.0 };
    unit
}

/// Сторона, которая смотрит ближе всех туда же, куда `way`.
fn nearest(way: &V3) -> Side {
    let mut best = 1;
    for i in [0, 2] {
        if way[i].abs() > way[best].abs() {
            best = i;
        }
    }
    (if way[best] < 0.0 { best } else { best + 3 }) as Side
}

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
    /// С какой конструкцией оно живёт и как в ней держится.
    pub spine: Option<Spine>,
}

/// Вдоль какой стороны конструкции вытянуто существо. С остальными конструкциями — вдоль ближайшей к вертикали.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Spine {
    pub body: Id,
    pub side: Side,
}

/// Опора под ногами.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Footing {
    /// `None` — рельеф.
    pub body: Option<Id>,
    pub block: [i32; 3],
    pub normal: V3,
    /// Середина подошвы в координатах конструкции: она уедет — уедут и ноги.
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
    pub spine: Option<Spine>,
    pub bumps: Vec<Bump>,
    /// На сколько за последний тик сдвинулось место, где существо стоит. Того, кто в воздухе, — куда несёт дальше.
    pub drift: V3,
    /// Только у переноса: в какой коробке мира ему понадобился рельеф. Куда унесёт существо, заранее неизвестно, а за быстрым
    /// кораблём это десятки блоков. Если дали меньше, ответ неточен: надо спросить ещё раз, дав хотя бы столько.
    pub need: [Point; 2],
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

/// Коробка препятствия.
struct Slab {
    low: V3,
    high: V3,
    cell: [i32; 3],
    /// Стороны, прикрытые целым соседом: −x, −y, −z, +x, +y, +z.
    closed: u8,
}

/// Препятствие: решётка со своими осями. Существо в ней — прямая коробка.
struct Solid {
    body: Option<Id>,
    /// Оси решётки в осях мира.
    turn: [V3; 3],
    /// Половины сторон существа вдоль осей решётки.
    half: V3,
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

impl Slab {
    fn middle(&self) -> V3 {
        [0, 1, 2].map(|i| (self.high[i] + self.low[i]) * 0.5)
    }

    fn half(&self) -> V3 {
        [0, 1, 2].map(|i| (self.high[i] - self.low[i]) * 0.5)
    }

    /// Прикрыта ли эта сторона соседом.
    fn hides(&self, side: Side) -> bool {
        self.closed >> side & 1 == 1
    }
}

/// Когда коробка с половинами сторон `half` и серединой `at`, идущая по `way`, коснётся препятствия: доля пути и сторона
/// препятствия. Позже `best` — неважно. Кто приближается к стене не больше чем на `slack`, идёт вдоль неё.
fn against(half: &V3, at: &V3, way: &V3, slack: f32, slab: &Slab, best: f32) -> Option<(f32, Side)> {
    let (middle, wide) = (slab.middle(), slab.half());
    let (mut enter, mut leave, mut side) = (-1.0f32, best, 0);
    // самое мелкое перекрытие: если коробки уже друг в друге, наружу ведёт оно
    let (mut shallow, mut out) = (f32::MAX, 0);
    let mut apart = false;
    for i in 0..3 {
        let place = at[i] - middle[i];
        let wide = half[i] + wide[i];
        let (sign, own) = if place < 0.0 { (-1.0, i as Side) } else { (1.0, i as Side + 3) };
        let gap = place.abs() - wide;
        let toward = -way[i] * sign;
        if gap >= -GRAZE {
            if toward <= slack {
                return None;
            }
            apart = true;
            let when = gap.max(0.0) / toward;
            if when > enter + 1e-5 {
                (enter, side) = (when, own);
            }
            leave = leave.min((place.abs() + wide) / toward);
        } else {
            if -gap < shallow && !slab.hides(own) {
                (shallow, out) = (-gap, own);
            }
            if toward != 0.0 {
                leave = leave.min((wide + place.abs() * toward.signum()) / toward.abs());
            }
        }
        if enter > leave {
            return None;
        }
    }
    if apart {
        return (!slab.hides(side)).then_some((enter, side));
    }
    (shallow <= DEEP && dot3(&unit(out), way) < 0.0).then_some((0.0, out))
}

/// Заходит ли коробка в препятствие.
fn overlaps(half: &V3, at: &V3, slab: &Slab) -> bool {
    let (middle, wide) = (slab.middle(), slab.half());
    (0..3).all(|i| half[i] + wide[i] - (at[i] - middle[i]).abs() > GRAZE)
}

/// Насколько и куда вытолкнуть коробку из препятствия.
fn inside(half: &V3, at: &V3, slab: &Slab) -> Option<(f32, Side)> {
    let (middle, wide) = (slab.middle(), slab.half());
    let mut best: Option<(f32, Side)> = None;
    for i in 0..3 {
        let place = at[i] - middle[i];
        let depth = half[i] + wide[i] - place.abs();
        if depth <= GRAZE {
            return None;
        }
        let side = if place < 0.0 { i } else { i + 3 } as Side;
        if best.map_or(true, |b| depth < b.0) && !slab.hides(side) {
            best = Some((depth, side));
        }
    }
    best
}

/// Есть ли блок в коробке мира с половинами сторон `half`; `axes` — оси мира в осях решётки. Повёрнутые друг к другу коробки порознь,
/// только если просвет виден вдоль одного из пятнадцати направлений: трёх своих, трёх чужих и девяти их произведений.
fn crosses(half: &V3, axes: &[V3; 3], at: &V3, slab: &Slab) -> bool {
    let (from, block) = (sub3(at, &slab.middle()), slab.half());
    let apart = |axis: &V3| {
        let wide: f32 = (0..3).map(|i| axis[i].abs() * block[i] + dot3(&axes[i], axis).abs() * half[i]).sum();
        dot3(axis, &from).abs() > wide - GAP * length(axis)
    };
    !(3..6).any(|side| apart(&unit(side))) && !axes.iter().any(|axis| apart(axis) || (3..6).any(|side| apart(&cross(axis, &unit(side)))))
}

impl Solid {
    /// Первое касание, если существо уже ушло на `gone` и идёт по `way` (оси мира).
    fn first(&self, gone: &V3, way: &V3, best: &mut Option<Hit>) {
        let at = add3(&self.start, &into(&self.turn, gone));
        self.first_from(&at, &into(&self.turn, way), best);
    }

    /// То же в осях решётки.
    fn first_from(&self, at: &V3, way: &V3, best: &mut Option<Hit>) {
        // путь вдоль палубы после поворота в её оси ведёт в неё на ошибку округления. Рельеф стоит прямо, и там ошибки нет
        let slack = 1e-9 + if self.body.is_some() { 1e-5 * length(way) } else { 0.0 };
        for slab in &self.slabs {
            let until = best.as_ref().map_or(1.0, |b| b.at);
            if let Some((when, side)) = against(&self.half, at, way, slack, slab, until) {
                if best.as_ref().map_or(true, |b| when < b.at) {
                    *best = Some(Hit { at: when, normal: turned(&self.turn, &unit(side)), body: self.body, block: slab.cell });
                }
            }
        }
    }

    /// Самое глубокое из мелких погружений: глубина и направление наружу, в осях мира.
    fn deepest(&self, gone: &V3) -> Option<(f32, V3)> {
        let at = add3(&self.start, &into(&self.turn, gone));
        let mut worst: Option<(f32, V3)> = None;
        for slab in &self.slabs {
            if let Some((depth, side)) = inside(&self.half, &at, slab) {
                if depth <= DEEP && worst.map_or(true, |w| depth > w.0) {
                    worst = Some((depth, turned(&self.turn, &unit(side))));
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
    /// Половина нижнего куба.
    fn core(&self) -> f32 {
        self.width.min(self.height) * 0.5
    }

    /// Точка на `up` блоков выше подошвы.
    fn above(&self, up: f32) -> Point {
        [self.feet[0], self.feet[1] + fine(up), self.feet[2]]
    }

    /// Середина нижнего куба: вокруг неё существо и поворачивается вместе с конструкцией.
    fn pivot(&self) -> Point {
        self.above(self.core())
    }

    fn middle(&self) -> Point {
        self.above(self.height * 0.5)
    }

    /// Вдоль какой стороны этой конструкции оно вытянуто. `up` — вертикаль мира в её осях.
    fn side(&self, id: Id, up: &V3) -> Side {
        self.spine.filter(|s| s.body == id).map_or_else(|| nearest(up), |s| s.side)
    }

    /// Половины сторон вдоль осей решётки и путь от середины нижнего куба до середины тела, вытянутого вдоль `side`.
    fn figure(&self, side: Side) -> (V3, V3) {
        let mut half = [self.width * 0.5; 3];
        half[side as usize % 3] = self.height * 0.5;
        (half, scaled(&unit(side), self.height * 0.5 - self.core()))
    }

    /// Место, где существо может побывать, пройдя `far`: вдоль стены или склона оно уходит и в сторону от прямого пути, а вытянуто
    /// может быть куда угодно.
    fn space(&self, far: f32) -> [Point; 2] {
        let wide = fine(self.height.max(self.width) + self.step + far * SPREAD + 0.1);
        let pivot = self.pivot();
        [pivot.map(|c| c - wide), pivot.map(|c| c + wide)]
    }

    /// Конструкция глазами существа, которое пройдёт по прямой `way` в её осях или `far` неизвестно куда. `frame` — её поза.
    fn solid(&self, id: Id, body: &Body, table: &Blocks, frame: &Frame, way: &V3, far: f32) -> Solid {
        let turn = columns(&frame.axes);
        let up = row(&turn, 1);
        let (half, rise) = self.figure(self.side(id, &up));
        let local = frame.local(self.pivot());
        let origin = local.map(|c| (c >> FRAC) as i32);
        let start = add3(&blocks3(sub(local, origin.map(from_block))), &rise);
        // на ступень поднимаются поперёк опоры, а она бывает и другой конструкцией
        let lift = self.footing.map_or(up, |f| into(&turn, &f.normal));
        let wide = [0, 1, 2].map(|i| half[i] + up[i].abs().max(lift[i].abs()) * self.step + far * SPREAD + 0.1);
        // встретив грань, прямой путь теряет одну из координат, но из своей коробки не выходит: грани здесь стоят вдоль осей
        let low = [0, 1, 2].map(|i| origin[i] + (start[i] + way[i].min(0.0) - wide[i]).floor() as i32);
        let high = [0, 1, 2].map(|i| origin[i] + (start[i] + way[i].max(0.0) + wide[i]).floor() as i32);
        let mut slabs = Vec::new();
        collect(body.volume(), table, origin, low, high, &mut slabs);
        Solid { body: Some(id), turn, half, start, slabs }
    }

    fn terrain(&self, around: &Around) -> Option<Solid> {
        if around.boxes.is_empty() {
            return None;
        }
        let turn = [[1.0, 0.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0]];
        let slabs = around.boxes.iter().map(|b| Slab { low: b[0], high: b[1], cell: [0, 1, 2].map(|i| ((around.base[i] + fine((b[0][i] + b[1][i]) * 0.5)) >> FRAC) as i32), closed: 0 }).collect();
        Some(Solid { body: None, turn, half: self.figure(4).0, start: blocks3(sub(self.middle(), around.base)), slabs })
    }
}

/// Ход среди стоящих препятствий.
struct Course {
    solids: Vec<Solid>,
    /// Сколько уже пройдено.
    gone: V3,
}

impl Course {
    /// Идёт по `way` до касания и останавливается за просвет до него. В ответе — какую долю пути прошло на самом деле.
    fn go(&mut self, way: &V3) -> Option<Hit> {
        self.go_past(way, |_| true)
    }

    /// То же, но мешают только эти препятствия.
    fn go_past(&mut self, way: &V3, stops: impl Fn(&Solid) -> bool) -> Option<Hit> {
        let mut hit = None;
        self.solids.iter().filter(|s| stops(s)).for_each(|s| s.first(&self.gone, way, &mut hit));
        if let Some(hit) = &mut hit {
            hit.at = (hit.at + GAP / dot3(way, &hit.normal).min(-1e-6)).max(0.0);
        }
        self.gone = add3(&self.gone, &scaled(way, hit.as_ref().map_or(1.0, |h| h.at)));
        hit
    }

    /// Выталкивает существо из блоков, в которые оно вошло неглубоко. Рельеф не уступает никому: конструкция в него не вдавит даже на
    /// волос. Игра судит об этом строже движка и вернула бы игрока назад.
    fn free(&mut self) {
        for _ in 0..8 {
            let deepest = self.solids.iter().filter_map(|s| s.deepest(&self.gone).map(|(depth, out)| (depth, out, s.body.is_none())));
            let Some((depth, out, land)) = deepest.max_by(|a, b| a.0.total_cmp(&b.0)) else { return };
            let mut push = scaled(&out, depth + GAP);
            if land {
                self.gone = add3(&self.gone, &push);
                continue;
            }
            let from = self.gone;
            for _ in 0..3 {
                let Some(hit) = self.go_past(&push, |s| s.body.is_none()) else { break };
                push = along(&scaled(&push, 1.0 - hit.at), &hit.normal);
            }
            if length(&sub3(&self.gone, &from)) < GAP {
                return; // зажато: дальше некуда
            }
        }
    }

    /// Поднимается на ступень, идя по `way`; `rise` — насколько и куда поднять ногу. `None` — так дальше не уйти.
    fn step(&mut self, way: &V3, rise: &V3, beyond: f32) -> Option<Hit> {
        let from = self.gone;
        self.go(rise);
        let raised = self.gone;
        let lift = sub3(&raised, &from);
        if length(&lift) > GAP {
            self.go(way);
            let far = sub3(&self.gone, &raised);
            let landed = self.go(&scaled(&lift, -1.0)).filter(|h| h.normal[1] >= STEEP);
            let up = dot3(&sub3(&self.gone, &from), rise);
            if far[0] * far[0] + far[2] * far[2] > beyond * beyond && landed.is_some() && up > GAP * length(rise) {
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
        let mut solids: Vec<Solid> = self.near(&space).filter(|(id, _)| stops(*id)).map(|(id, body)| walker.solid(id, body, table, &body.frame(), &[0.0; 3], far)).collect();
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
        let lift = walker.footing.map_or([0.0, 1.0, 0.0], |f| f.normal);
        let mut left = [motion[0], 0.0, motion[2]];
        let mut walls: Vec<V3> = Vec::new();
        let climb = |flat: &V3, up: &Option<V3>| up.map_or(*flat, |n| [flat[0], -(flat[0] * n[0] + flat[2] * n[2]) / n[1], flat[2]]);
        for _ in 0..6 {
            if left[0] * left[0] + left[2] * left[2] < 1e-14 {
                break;
            }
            let Some(hit) = course.go(&climb(&left, &up)) else { break };
            left = scaled(&left, 1.0 - hit.at);
            if hit.normal[1] >= STEEP {
                // палуба пошла в гору
                up = Some(hit.normal);
                ground = Some(hit);
                continue;
            }
            if hit.normal[0].abs() + hit.normal[2].abs() < 1e-3 {
                bumps.push(bump(&hit)); // потолок сошёлся с полом
                break;
            }
            // дальше — вдоль линии, где стена сходится с полом: на склоне она уходит в сторону от горизонтали
            let line = cross(&up.unwrap_or([0.0, 1.0, 0.0]), &hit.normal);
            let mut slide = [line[0], 0.0, line[2]];
            slide = scaled(&slide, dot3(&left, &slide) / dot3(&slide, &slide).max(1e-6));
            if walls.iter().any(|w| dot3(&climb(&slide, &up), w) < -1e-6) {
                slide = [0.0; 3];
            }
            if standing && walker.step > 0.0 {
                if let Some(landed) = course.step(&left, &scaled(&lift, walker.step), length(&slide)) {
                    ground = Some(landed);
                    break;
                }
            }
            bumps.push(bump(&hit));
            walls.push(hit.normal);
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
        Walk { feet, footing, spine: self.spine(walker, &footing), bumps, drift: footing.and_then(|f| self.shift(&f)).unwrap_or_default(), ..Walk::default() }
    }

    /// Нет ли в коробке мира блоков конструкций. Касание блоком не считается.
    pub fn fits(&self, low: Point, high: Point) -> bool {
        let half = blocks3(sub(high, low)).map(|c| c.clamp(0.0, 64.0) * 0.5);
        let middle = add(low, half.map(fine));
        self.near(&[low, high]).all(|(_, body)| {
            let frame = body.frame();
            let turn = columns(&frame.axes);
            let axes = [row(&turn, 0), row(&turn, 1), row(&turn, 2)];
            let local = frame.local(middle);
            let origin = local.map(|c| (c >> FRAC) as i32);
            let start = blocks3(sub(local, origin.map(from_block)));
            let wide = [0, 1, 2].map(|i| (0..3).map(|k| axes[k][i].abs() * half[k]).sum::<f32>());
            let low = [0, 1, 2].map(|i| origin[i] + (start[i] - wide[i]).floor() as i32);
            let high = [0, 1, 2].map(|i| origin[i] + (start[i] + wide[i]).floor() as i32);
            let mut slabs = Vec::new();
            collect(body.volume(), self.blocks_of(), origin, low, high, &mut slabs);
            !slabs.iter().any(|slab| crosses(&half, &axes, &start, slab))
        })
    }

    /// Конструкции за тик сдвинулись: палуба увозит того, кто на ней стоит, а стена толкает того, кто на пути. `drift` — куда
    /// несло того, кто в воздухе: спрыгнув с корабля, он летит дальше вместе с ним.
    pub fn carry(&self, walker: &Walker, drift: V3, around: &Around) -> Walk {
        let pivot = walker.pivot();
        let mut drift = tamed(&drift, LEAP);
        let mut gone = drift;
        let mut footing = walker.footing.filter(|f| f.body.is_none());
        if let Some((held, side, body)) = self.held(walker) {
            // куда уехало место под ногами; нормаль повернулась вместе с палубой
            let frame = body.frame();
            let ride = blocks3(sub(frame.point(shifted(held.local, side, walker.core())), pivot));
            // палуба, что за тик улетела дальше, просто ушла из-под ног
            if length(&ride) <= LEAP {
                gone = ride;
                footing = Some(Footing { normal: turned(&columns(&frame.axes), &unit(side)), ..held });
            }
        }
        let ride = gone;
        let (spine, over) = self.straighten(walker, &gone);
        let walker = &Walker { feet: add(walker.feet, over.map(fine)), spine, ..*walker };
        let pivot = walker.pivot();
        let mut same = over == [0.0; 3];
        let mut bumps = Vec::new();
        let table = self.blocks_of();
        let space = walker.space(length(&gone));
        let near: Vec<(Id, &Body)> = self.near(&space).collect();
        for _ in 0..3 {
            let mut pushed = false;
            for &(id, body) in &near {
                // весь путь — в осях самой конструкции: от прежнего места в прежней позе до нового в новой
                let frame = body.frame();
                let old = body.tick.local(pivot);
                let new = frame.local(add(pivot, gone.map(fine)));
                let mut way = blocks3(sub(new, old));
                // так далеко за тик не летают: корабль переставили, и по дороге он никого не задел
                if way.iter().all(|c| c.abs() < 1e-6) || length(&way) > 2.0 * LEAP {
                    continue;
                }
                let from = Walker { feet: add(walker.feet, sub(frame.point(old), pivot)), ..*walker };
                let solid = from.solid(id, body, table, &frame, &way, 0.0);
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
                    gone = add3(&blocks3(sub(frame.point(old), pivot)), &moved);
                    drift = shoved(&drift, &hit.normal, &body.shift(new));
                    (pushed, same) = (true, false);
                    if hit.normal[1] >= STEEP {
                        footing = Some(Footing { body: Some(id), block: hit.block, normal: hit.normal, local: [0; 3] });
                    } else {
                        let middle = [0.0, walker.height * 0.5 - walker.core(), 0.0];
                        bumps.push(self.bump(Some(id), hit.block, hit.normal, add(frame.point(new), middle.map(fine))));
                    }
                }
            }
            if !pushed {
                break;
            }
        }
        // рельеф не уступает никому
        let (middle, half) = (walker.middle(), walker.figure(4).0);
        let need = [
            [0, 1, 2].map(|i| middle[i] + fine(gone[i].min(0.0) - half[i] - DEEP)),
            [0, 1, 2].map(|i| middle[i] + fine(gone[i].max(0.0) + half[i] + DEEP)),
        ];
        let mut course = Course { solids: walker.terrain(around).into_iter().collect(), gone: [0.0; 3] };
        for _ in 0..3 {
            let Some(hit) = course.go(&gone) else { break };
            bumps.push(self.bump(None, hit.block, hit.normal, walker.middle()));
            drift = shoved(&drift, &hit.normal, &[0.0; 3]);
            gone = along(&scaled(&gone, 1.0 - hit.at), &hit.normal);
        }
        let at = Walker { feet: add(walker.feet, course.gone.map(fine)), ..*walker };
        same &= course.gone == ride;
        let mut course = Course { solids: near.iter().map(|(id, body)| at.solid(*id, body, table, &body.frame(), &[0.0; 3], DEEP)).collect(), gone: [0.0; 3] };
        course.solids.extend(at.terrain(around));
        course.free();
        let feet = add(at.feet, course.gone.map(fine));
        // кого ничто не сдвинуло, тот стоит точно там же: ошибки округления не копятся
        same &= course.gone == [0.0; 3];
        let footing = footing.map(|f| if same { f } else { self.footing(walker, f.body, f.block, f.normal, feet) });
        Walk { feet, footing, spine: self.spine(walker, &footing), bumps, drift: footing.and_then(|f| self.shift(&f)).unwrap_or(drift), need }
    }

    /// Конструкция повернулась: вдоль чего теперь вытянут тот, кто с ней едет, сдвинувшись на `gone`. Пока он стоит на прежней палубе и
    /// та не круче предела, — вдоль прежнего. Потом полом становится её бок, но выпрямиться над ним можно, только если есть место.
    /// Ноги при этом остаются где были или оказываются там, где была голова: во втором ответе — насколько они сместились.
    fn straighten(&self, walker: &Walker, gone: &V3) -> (Option<Spine>, V3) {
        let still = [0.0; 3];
        let Some((spine, body)) = walker.spine.and_then(|s| Some((s, self.body(s.body)?))) else { return (None, still) };
        let frame = body.frame();
        let turn = columns(&frame.axes);
        let up = row(&turn, 1);
        let next = Spine { side: nearest(&up), ..spine };
        let stands = |f: Footing| f.body == Some(spine.body) && nearest(&into(&columns(&body.tick.axes), &f.normal)) == spine.side;
        if next == spine || dot3(&up, &unit(spine.side)) >= STEEP && walker.footing.is_some_and(stands) {
            return (Some(spine), still);
        }
        let head = turned(&turn, &scaled(&unit(spine.side), walker.height - 2.0 * walker.core()));
        for over in [still, head] {
            let upright = Walker { feet: add(walker.feet, add3(gone, &over).map(fine)), spine: Some(next), ..*walker };
            let solid = upright.solid(spine.body, body, self.blocks_of(), &frame, &[0.0; 3], 0.0);
            if !solid.slabs.iter().any(|slab| overlaps(&solid.half, &solid.start, slab)) {
                return (Some(next), over);
            }
        }
        (Some(spine), still)
    }

    /// С кем существо живёт теперь: на новой опоре оно встаёт прямо, а в воздухе держится как держалось.
    fn spine(&self, walker: &Walker, footing: &Option<Footing>) -> Option<Spine> {
        let Some(footing) = footing else { return walker.spine };
        let id = footing.body?;
        let up = row(&columns(&self.body(id)?.frame().axes), 1);
        Some(Spine { body: id, side: walker.side(id, &up) })
    }

    /// Конструкция, на которой существо стоит, какой стороной она к нему и место под его ногами: сдвинутое чем-то ещё, оно стоит уже на
    /// другом, а переставленное далеко — ни на чём.
    fn held(&self, walker: &Walker) -> Option<(Footing, Side, &Body)> {
        let mut footing = walker.footing?;
        let body = self.body(footing.body?)?;
        let side = nearest(&into(&columns(&body.tick.axes), &footing.normal));
        let (pivot, core) = (walker.pivot(), walker.core());
        let off = length(&blocks3(sub(body.tick.point(shifted(footing.local, side, core)), pivot)));
        if off > SHIFTED {
            footing.local = shifted(body.tick.local(pivot), side, -core);
        }
        (off <= LOST).then_some((footing, side, body))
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
        let local = body.and_then(|id| self.body(id)).map_or(feet, |b| {
            let frame = b.frame();
            let side = nearest(&into(&columns(&frame.axes), &normal));
            shifted(frame.local(Walker { feet, ..*walker }.pivot()), side, -walker.core())
        });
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
        self.strike(id, scaled(&normal, -push), point);
        push
    }
}

/// Точка в `by` блоках от этой, в ту сторону.
fn shifted(point: Point, side: Side, by: f32) -> Point {
    add(point, scaled(&unit(side), by).map(fine))
}

/// Пересекаются ли коробки.
pub(crate) fn meet(a: &[Point; 2], b: &[Point; 2]) -> bool {
    (0..3).all(|i| a[0][i] <= b[1][i] && b[0][i] <= a[1][i])
}
