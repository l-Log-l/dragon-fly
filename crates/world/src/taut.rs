//! Натянутая нить: кратчайший путь между двумя концами в обход блоков.
//!
//! Нить лежит на рёбрах блоков, раздутых на половину её толщины. Всё, что с ней бывает, сводится к одному действию: точку `p` нити
//! `a – p – b` отпустили, и нить стягивается к отрезку `a – b`. По дороге она заметает треугольник, и держат её только блоки внутри него:
//! нить ложится на их выпуклую оболочку. Так же описывается и движение: конец `p` ушёл в `b`, а `a` — на месте. Поэтому проскочить
//! сквозь блок нить не может, с какой бы скоростью ни двигались концы, корабли и люди, которые её несут.
//!
//! Плоскость треугольника у всех тел общая, а разрезает она каждое в его собственных осях. Числа — `f32` от блока рядом с нитью.

use crate::math::{self, blocks3, columns, fine};
use crate::slots::Id;
use kernel::fixed::{add, inside_world, sub, Point, BLOCK, FRAC, UNITS, UNIT_SHIFT};
use kernel::rot::Frame;
use kernel::section::{cell, Blocks};
use kernel::shape::{others, Box6, CUBE, EMPTY};
use kernel::volume::{Entry, Volume};
use solver::small::{add3, cross, dot3, length, scaled, sub3, V3};

/// Половина толщины нити, в единицах формы и в блоках.
const THICK: i64 = UNITS as i64 / 16;
pub(crate) const ROUND: f32 = THICK as f32 / UNITS as f32;
/// На столько вглубь раздутого блока нить заходит незамеченной.
const GRAZE: f32 = 1.0 / 256.0;
/// На столько в сам блок нить заходит, когда её прижали к нему другим телом: между ними меньше места, чем её толщина. Такой блок держит её
/// по-прежнему, а тот, в который она вошла глубже, для неё с дырой: она в нём, пока не вытянут.
const SQUEEZE: f32 = 3.0 / 16.0;
/// Треугольник ниже этого — уже не плоскость: нить просто сдвинулась, и если во что-то вошла, то мелко.
const THIN: f32 = 1.0 / 512.0;
/// Изгиб мельче этого — прямая.
const FLAT: f32 = 1e-4;
/// Дальше этого за один раз не ходят даже самые быстрые: конец переставили.
pub(crate) const MOST_LEAP: i64 = 64 * BLOCK;
/// Больше стольких клеток за раз не просматривается, больше стольких изгибов не бывает: такую нить проще протянуть заново.
const MOST_CELLS: u32 = 20_000;
pub(crate) const MOST_BENDS: usize = 64;
/// За столько кругов нить находит кратчайший путь, обычно за два-три. Не успела — доделает в следующий раз.
const ROUNDS: usize = 12;
/// Одно тело прижимает нить к другому, то отвечает, и так по кругу: зажатой между ними хватает стольких кругов.
const PRESSES: usize = 4;
/// Сдвиг вдоль ребра меньше этого — изгиб на месте.
const NEAR: i64 = BLOCK >> 14;
/// На столько нить сдвигается, прежде чем вокруг неё снова ищут препятствия: это половина её толщины.
const LAG: i64 = BLOCK >> 5;

/// Ребро, на котором лежит изгиб.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default)]
pub struct Rib {
    /// Блок в осях своего тела и коробка его формы.
    pub block: [i32; 3],
    pub shape: Box6,
    /// Вдоль какой оси ребро и с какой стороны коробки оно по двум [другим](others): −1 или 1.
    pub axis: u8,
    pub out: [i8; 2],
}

impl Rib {
    /// Точка нити на этом ребре: `along` — координата вдоль него.
    fn point(&self, along: i64) -> Point {
        let k = self.axis as usize;
        let (u, v) = others(k);
        let mut at = [0; 3];
        at[k] = along;
        for (axis, out) in [(u, self.out[0]), (v, self.out[1])] {
            let side = self.shape[if out > 0 { axis + 3 } else { axis }] as i64;
            at[axis] = (((self.block[axis] as i64) << (FRAC - UNIT_SHIFT)) + side + out as i64 * THICK) << UNIT_SHIFT;
        }
        at
    }

    /// Концы самого блока вдоль ребра.
    fn ends(&self) -> [i64; 2] {
        let k = self.axis as usize;
        [k, k + 3].map(|i| (((self.block[k] as i64) << (FRAC - UNIT_SHIFT)) + self.shape[i] as i64) << UNIT_SHIFT)
    }

    /// Продолжается ли ребро в ту сторону у соседней коробки.
    fn onward(&self, volume: &Volume, blocks: &Blocks, up: bool) -> Option<Rib> {
        let k = self.axis as usize;
        let (u, v) = others(k);
        let step = UNITS as i16;
        let end = self.shape[if up { k + 3 } else { k }];
        // та же клетка или следующая: форма бывает и из нескольких коробок
        for shift in if up { [0, 1] } else { [0, -1] } {
            let mut block = self.block;
            block[k] += shift;
            let number = volume.shape(block, blocks);
            let mut found = None;
            each_part(blocks, number, |shape| {
                let near = shape[if up { k } else { k + 3 }] + shift as i16 * step;
                let same = |axis: usize, out: i8| {
                    let i = if out > 0 { axis + 3 } else { axis };
                    shape[i] == self.shape[i]
                };
                if near == end && same(u, self.out[0]) && same(v, self.out[1]) {
                    found = Some(Rib { block, shape, ..*self });
                }
            });
            if found.is_some() {
                return found;
            }
        }
        None
    }

    /// Цел ли блок под нитью.
    pub(crate) fn stands(&self, volume: &Volume, blocks: &Blocks) -> bool {
        let mut stands = false;
        each_part(blocks, volume.shape(self.block, blocks), |shape| stands |= shape == self.shape);
        stands
    }
}

/// Коробки формы номер `number`, какими их видит верёвка: не дальше своей клетки. Забор в полтора блока высотой — только для тех, кто через него
/// прыгает, а верёвка лежит на том заборе, который видно.
fn each_part(blocks: &Blocks, number: u16, mut visit: impl FnMut(Box6)) {
    const SIDE: i16 = UNITS as i16;
    match number {
        EMPTY => {}
        CUBE => visit([0, 0, 0, SIDE, SIDE, SIDE]),
        _ => blocks.shape(number).for_each_box(|low, high| {
            let (low, high) = (low.map(|c| c.clamp(0, SIDE)), high.map(|c| c.clamp(0, SIDE)));
            if (0..3).all(|k| low[k] < high[k]) {
                visit([low[0], low[1], low[2], high[0], high[1], high[2]]);
            }
        }),
    }
}

/// Изгиб: на чьём он ребре и где.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default)]
pub struct Bend {
    /// `None` — блок мира.
    pub body: Option<Id>,
    pub rib: Rib,
    pub along: i64,
}

impl Bend {
    /// Место в осях своего тела.
    pub fn point(&self) -> Point {
        self.rib.point(self.along)
    }

    /// Бывает ли такой изгиб: снимок мог быть испорчен.
    pub(crate) fn sound(&self) -> bool {
        let rib = &self.rib;
        rib.axis < 3 && rib.out.iter().all(|out| out.abs() == 1) && rib.block.iter().all(|c| c.abs() < 1 << 30) && inside_world(self.point())
    }
}

/// Тело или мир вокруг нити: где он был, когда нить смотрели в прошлый раз, и где теперь.
#[derive(Clone, Copy)]
pub(crate) struct Space<'a> {
    pub body: Option<Id>,
    pub volume: &'a Volume,
    pub was: Frame,
    pub now: Frame,
}

/// Блок, которого нить не касается: на нём она закреплена.
pub(crate) type Hook = (Option<Id>, [i32; 3]);

/// Нить в осях одного объёма.
struct Sheet<'a> {
    body: Option<Id>,
    volume: &'a Volume,
    /// Блок, от которого отсчитаны числа.
    base: [i32; 3],
    /// Оси объёма в общих осях.
    axes: [V3; 3],
    /// Начало, отпущенная точка и конец.
    at: [V3; 3],
}

/// Вершина разреза коробки: место в общей плоскости, на каком ребре и где вдоль него, блоков от `base`.
#[derive(Clone, Copy)]
struct Corner {
    x: f32,
    y: f32,
    sheet: usize,
    rib: Rib,
    along: f32,
}

/// Коробка блока на пути нити.
struct Block6 {
    sheet: usize,
    block: [i32; 3],
    shape: Box6,
    /// Углы коробки, блоков от `base`.
    sides: [V3; 2],
    /// Насколько раздутой она уже не мешает нити там, где та есть. Меньше нуля — насколько сжатой.
    room: f32,
    /// Углы коробки, на которой нить держится.
    wide: [V3; 2],
}

/// Коробка, раздутая на `room`.
fn grown(sides: &[V3; 2], room: f32) -> [V3; 2] {
    [sides[0].map(|c| c - room), sides[1].map(|c| c + room)]
}

/// Чего нить не касается: блоки, за которые привязана, и те, сквозь которые идёт, как сквозь дыру.
struct Gaps<'a> {
    hooks: &'a [Hook],
    /// Чей это блок в счёте `sheets` и который.
    holes: &'a [(usize, [i32; 3])],
}

/// Рабочее место.
#[derive(Default)]
pub(crate) struct Loom {
    boxes: Vec<Block6>,
    /// Блоки, сквозь которые нить идёт, как сквозь дыру: чей и который.
    holes: Vec<(usize, [i32; 3])>,
    corners: Vec<Corner>,
    chain: Vec<Bend>,
    line: Vec<Link>,
    /// Сколько клеток просмотрено с начала правки.
    pub cells: u32,
}

impl<'a> Sheet<'a> {
    /// `points` — в осях самого объёма.
    fn new(space: &Space<'a>, axes: [V3; 3], points: [Point; 3]) -> Sheet<'a> {
        let base = points[0].map(|c| (c >> FRAC) as i32);
        let zero = base.map(|c| (c as i64) << FRAC);
        Sheet { body: space.body, volume: space.volume, base, axes, at: points.map(|p| blocks3(sub(p, zero))) }
    }

    /// Вектор общих осей в осях объёма.
    fn turned_in(&self, v: &V3) -> V3 {
        [0, 1, 2].map(|k| dot3(&self.axes[k], v))
    }

    fn turned_out(&self, v: &V3) -> V3 {
        [0, 1, 2].map(|i| self.axes[0][i] * v[0] + self.axes[1][i] * v[1] + self.axes[2][i] * v[2])
    }

    /// Все коробки блоков, до которых от треугольника не больше [`ROUND`]. `false` — их слишком много.
    fn boxes(&self, sheet: usize, blocks: &Blocks, hooks: &[Hook], cells: &mut u32, out: &mut Vec<Block6>) -> bool {
        const SIDE: f32 = 16.0;
        let whole = Flat::new(&self.at);
        let ranges = [0, 1, 2].map(|k| {
            let (low, high) = whole.range(k).unwrap_or_default();
            [low - ROUND, high + ROUND].map(|c| (self.base[k] + c.floor() as i32) >> 4)
        });
        // над голой землёй и в воздухе нить висит чаще всего, поэтому пустые секции отсеиваются целиком, а у остальных — всё, кроме блоков
        let mut look = |entry: &Entry| {
            let Some(bounds) = entry.bounds else { return true };
            let corner = [0, 1, 2].map(|k| ((entry.at[k] << 4) - self.base[k]) as f32);
            let mut part = whole;
            for k in 0..3 {
                let [low, high] = [bounds[k], bounds[k + 3]].map(|c| corner[k] + c as f32 / UNITS as f32);
                part = part.cut(k, low - ROUND, false).cut(k, high + ROUND, true);
                if part.count == 0 {
                    return true;
                }
            }
            // полосы идут поперёк самой длинной оси, столбики — поперёк второй
            let size = [0, 1, 2].map(|k| part.range(k).map_or(0.0, |(low, high)| high - low));
            let mut order = [0, 1, 2];
            order.sort_by(|&a, &b| size[b].total_cmp(&size[a]));
            let [k, u, v] = order;
            let span = |flat: &Flat, axis: usize| {
                flat.range(axis).map_or(1..=0, |(low, high)| {
                    let [low, high] = [low - ROUND, high + ROUND].map(|c| (c - corner[axis]).floor().clamp(-1.0, SIDE) as i32);
                    low.max(0)..=high.min(15)
                })
            };
            let strip = |flat: &Flat, axis: usize, at: i32| {
                let at = corner[axis] + at as f32;
                flat.cut(axis, at - ROUND, false).cut(axis, at + 1.0 + ROUND, true)
            };
            for x in span(&part, k) {
                let slice = strip(&part, k, x);
                for y in span(&slice, u) {
                    let bar = strip(&slice, u, y);
                    for z in span(&bar, v) {
                        *cells += 1;
                        if *cells > MOST_CELLS {
                            return false;
                        }
                        let mut own = [0i32; 3];
                        (own[k], own[u], own[v]) = (x, y, z);
                        let number = entry.section.shape(cell(own[0] as usize, own[1] as usize, own[2] as usize), blocks);
                        let at = [0, 1, 2].map(|i| (entry.at[i] << 4) + own[i]);
                        if number == EMPTY || hooks.contains(&(self.body, at)) {
                            continue;
                        }
                        let corner = [0, 1, 2].map(|i| corner[i] + own[i] as f32);
                        each_part(blocks, number, |shape| {
                            let side = |from: usize| [0, 1, 2].map(|i| corner[i] + shape[from + i] as f32 / UNITS as f32);
                            let sides = [side(0), side(3)];
                            out.push(Block6 { sheet, block: at, shape, sides, room: ROUND, wide: grown(&sides, ROUND) });
                        });
                    }
                }
            }
            true
        };
        let entries = self.volume.entries();
        let count: i64 = ranges.iter().map(|[low, high]| (high - low + 1) as i64).product();
        if entries.len() as i64 <= count {
            // порядок секций в объёме зависит от того, как они пришли, а ответ не должен
            let mut near: Vec<&Entry> = entries.iter().filter(|e| (0..3).all(|k| (ranges[k][0]..=ranges[k][1]).contains(&e.at[k]))).collect();
            near.sort_unstable_by_key(|e| e.at);
            return near.into_iter().all(look);
        }
        let [xs, ys, zs] = ranges.map(|[low, high]| low..=high);
        for x in xs {
            for y in ys.clone() {
                for z in zs.clone() {
                    if self.volume.find([x, y, z]).is_some_and(|index| !look(&entries[index])) {
                        return false;
                    }
                }
            }
        }
        true
    }
}

/// Сторона блока в половинах единицы формы: нечётное место лежит внутри коробки, а не на её грани.
const SIDE: i64 = 2 * UNITS as i64;

impl Sheet<'_> {
    /// Какой блок стоит в этом месте, в половинах единицы формы.
    fn stone(&self, at: [i64; 3], blocks: &Blocks, hooks: &[Hook]) -> Option<[i32; 3]> {
        let block = at.map(|c| c.div_euclid(SIDE) as i32);
        let own = at.map(|c| c.rem_euclid(SIDE) as i32);
        let mut inside = false;
        each_part(blocks, self.volume.shape(block, blocks), |shape| {
            inside |= (0..3).all(|i| (2 * shape[i] as i32..=2 * shape[i + 3] as i32).contains(&own[i]));
        });
        (inside && !hooks.contains(&(self.body, block))).then_some(block)
    }

    /// Торчит ли ребро наружу: только на таких и держится кратчайшая нить. На ровном месте и во внутреннем углу она лежать не станет, туда её
    /// можно лишь вдавить. А за край дыры, сквозь которую идёт, цепляется.
    fn juts(&self, sheet: usize, rib: &Rib, along: i64, blocks: &Blocks, gaps: &Gaps) -> bool {
        let k = rib.axis as usize;
        let (u, v) = others(k);
        // что стоит у самого ребра с той его стороны
        let beside = |ways: [i8; 2]| {
            let mut at = rib.block.map(|c| SIDE * c as i64);
            at[k] = ((along >> (UNIT_SHIFT - 1)) | 1).clamp(at[k] + 2 * rib.shape[k] as i64 + 1, at[k] + 2 * rib.shape[k + 3] as i64 - 1);
            for (axis, out, way) in [(u, rib.out[0], ways[0]), (v, rib.out[1], ways[1])] {
                at[axis] += 2 * rib.shape[if out > 0 { axis + 3 } else { axis }] as i64 + way as i64;
            }
            self.stone(at, blocks, gaps.hooks)
        };
        let [a, b] = rib.out;
        match [beside([a, b]), beside([a, -b]), beside([-a, b])] {
            [None, None, None] => true,
            [None, Some(next), None] | [None, None, Some(next)] => gaps.holes.contains(&(sheet, next)),
            _ => false,
        }
    }

    /// Нить вдавили в коробку, и между ней и соседними блоками щелей нет: выйти можно только сквозь грани, за которыми пусто. Возвращает,
    /// насколько она внутри и какие грани закрыты; `None` — она там не с краю, а идёт насквозь.
    fn pressed(&self, b: &Block6, lines: &[[&V3; 2]], blocks: &Blocks, gaps: &Gaps) -> Option<(f32, [bool; 6])> {
        let mut shut = [false; 6];
        // за закрытой гранью блок как будто продолжается
        let mut sides = b.sides;
        let close = |face: usize, sides: &mut [V3; 2], shut: &mut [bool; 6]| {
            if !std::mem::replace(&mut shut[face], true) {
                sides[face / 3][face % 3] += if face < 3 { -1.0 } else { 1.0 };
            }
        };
        let mut room = ROUND;
        for [from, to] in lines {
            loop {
                let (beside, faces, part) = room_beside(from, to, &sides);
                let place = [0, 1, 2].map(|i| from[i] + (to[i] - from[i]) * part);
                let covered = |face: usize| {
                    let at = [0, 1, 2].map(|i| {
                        let zero = SIDE * b.block[i] as i64;
                        let [low, high] = [zero + 2 * b.shape[i] as i64, zero + 2 * b.shape[i + 3] as i64];
                        if i != face % 3 {
                            (SIDE * self.base[i] as i64 + (place[i] * SIDE as f32) as i64 | 1).clamp(low + 1, high - 1)
                        } else if face < 3 {
                            low - 1
                        } else {
                            high + 1
                        }
                    });
                    self.stone(at, blocks, gaps.hooks).is_some_and(|next| !gaps.holes.contains(&(b.sheet, next)))
                };
                if let Some(face) = faces.into_iter().find(|&face| beside <= 0.0 && !shut[face] && covered(face)) {
                    close(face, &mut sides, &mut shut);
                    continue;
                }
                if beside <= 0.0 {
                    if !shallow(from, to, &sides) {
                        return None;
                    }
                    (0..6).filter(|&face| covered(face)).for_each(|face| close(face, &mut sides, &mut shut));
                }
                room = room.min(beside);
                break;
            }
        }
        Some((room, shut))
    }
}

/// Кусок плоскости: выпуклый многоугольник. Треугольник режут не больше десяти раз, и каждый раз углов прибавляется не больше одного.
#[derive(Clone, Copy)]
struct Flat {
    count: usize,
    at: [V3; 13],
}

impl Flat {
    fn new(corners: &[V3; 3]) -> Flat {
        let mut at = [[0.0; 3]; 13];
        at[..3].copy_from_slice(corners);
        Flat { count: 3, at }
    }

    /// Оставляет ту часть, где координата не больше `edge` (`below`) или не меньше.
    fn cut(&self, axis: usize, edge: f32, below: bool) -> Flat {
        let over = |p: &V3| if below { p[axis] - edge } else { edge - p[axis] };
        let mut out = Flat { count: 0, at: [[0.0; 3]; 13] };
        for i in 0..self.count {
            let (p, q) = (&self.at[i], &self.at[(i + 1) % self.count]);
            let (a, b) = (over(p), over(q));
            if a <= 0.0 {
                out.push(*p);
            }
            if (a > 0.0) != (b > 0.0) {
                let part = a / (a - b);
                out.push([0, 1, 2].map(|k| p[k] + (q[k] - p[k]) * part));
            }
        }
        out
    }

    fn push(&mut self, p: V3) {
        if self.count < self.at.len() {
            self.at[self.count] = p;
            self.count += 1;
        }
    }

    fn range(&self, axis: usize) -> Option<(f32, f32)> {
        self.at[..self.count].iter().map(|p| p[axis]).fold(None, |all, c| Some(all.map_or((c, c), |(low, high): (f32, f32)| (low.min(c), high.max(c)))))
    }

    /// Задевает ли он коробку, раздутую на `room`.
    fn meets(&self, sides: &[V3; 2], room: f32) -> bool {
        let mut left = *self;
        for k in 0..3 {
            left = left.cut(k, sides[0][k] - room, false).cut(k, sides[1][k] + room, true);
            if left.count == 0 {
                return false;
            }
        }
        true
    }
}

/// Насколько нужно раздуть коробку, чтобы она дотянулась до отрезка. Меньше нуля — отрезок проходит сквозь неё саму. И где это случится: между
/// какими гранями, сначала три нижние, и на какой доле отрезка.
fn room_beside(from: &V3, to: &V3, sides: &[V3; 2]) -> (f32, [usize; 2], f32) {
    // расстояние до каждой из шести граней меняется вдоль отрезка линейно, а нужно наименьшее из наибольших
    let mut lines = [(0.0f32, 0.0f32); 6];
    for k in 0..3 {
        let way = to[k] - from[k];
        lines[k] = (sides[0][k] - from[k], -way);
        lines[k + 3] = (from[k] - sides[1][k], way);
    }
    let (mut top, mut last) = (0, 0);
    for i in 1..6 {
        let (line, best) = (lines[i], lines[top]);
        if line.0 > best.0 || line.0 == best.0 && line.1 > best.1 {
            top = i;
        }
    }
    let mut part = 0.0f32;
    // идём по верхней огибающей, пока она спускается
    for _ in 0..6 {
        let here = lines[top];
        if here.1 >= 0.0 {
            break;
        }
        last = top;
        let mut next = (1.0f32, top);
        for (i, line) in lines.iter().enumerate().filter(|(_, l)| l.1 > here.1) {
            let meet = ((here.0 - line.0) / (line.1 - here.1)).max(part);
            if meet < next.0 || meet == next.0 && line.1 > lines[next.1].1 {
                next = (meet, i);
            }
        }
        part = next.0;
        if part >= 1.0 {
            break;
        }
        top = next.1;
    }
    (lines[top].0 + lines[top].1 * part, [last, top], part)
}

/// Мелко ли отрезок вошёл в коробку: немного вбок — и он снаружи. Иначе он идёт её насквозь, пусть это и тонкая доска.
fn shallow(from: &V3, to: &V3, sides: &[V3; 2]) -> bool {
    let way = sub3(to, from);
    let aside = |k: usize| {
        let mut axis = [0.0; 3];
        axis[k] = 1.0;
        let side = cross(&way, &axis);
        let size = length(&side);
        size > 1e-3 * length(&way) && [SQUEEZE, -SQUEEZE].iter().any(|shift| {
            let by = scaled(&side, shift / size);
            room_beside(&add3(from, &by), &add3(to, &by), sides).0 > 0.0
        })
    };
    if (0..3).any(aside) {
        return true;
    }
    // или один его конец внутри, у самой грани
    let inside = |p: &V3| (0..3).all(|k| p[k] > sides[0][k] && p[k] < sides[1][k]);
    let by_face = |p: &V3, k: usize| [p[k] - sides[0][k], sides[1][k] - p[k]].map(|deep| deep < SQUEEZE);
    let one = |end: &V3, other: &V3| inside(end) && (0..3).any(|k| {
        let (near, far) = (by_face(end, k), if inside(other) { by_face(other, k) } else { [other[k] < end[k], other[k] > end[k]] });
        near[0] && far[0] || near[1] && far[1]
    });
    one(from, to) || one(to, from)
}

/// Плоскость нити: `x` — от начала к концу, `y` — туда, где нить была.
struct Plane {
    x: V3,
    y: V3,
    size: f32,
}

impl Loom {
    /// Отпущенная точка: нить, натянутая между началом и концом, стягивается, и в `self.chain` — изгибы, на которых она повиснет.
    /// Треугольник у всех `sheets` один и тот же, каждый в своих осях. `false` — слишком много работы.
    fn release(&mut self, sheets: &[Sheet], blocks: &Blocks, hooks: &[Hook]) -> bool {
        self.chain.clear();
        let Some(first) = sheets.first() else { return true };
        let [a, p, b] = first.at;
        let way = sub3(&b, &a);
        let size = length(&way);
        let arm = sub3(&p, &a);
        let x = if size > FLAT { scaled(&way, 1.0 / size) } else { [0.0; 3] };
        let up = sub3(&arm, &scaled(&x, dot3(&arm, &x)));
        let high = length(&up);
        if size <= FLAT {
            // концы сошлись: петля стягивается в точку
            return true;
        }
        if high < THIN {
            return self.settle(sheets, blocks, hooks, 0);
        }
        self.boxes.clear();
        for (i, sheet) in sheets.iter().enumerate() {
            if !sheet.boxes(i, blocks, hooks, &mut self.cells, &mut self.boxes) {
                return false;
            }
        }
        let Loom { boxes, holes, .. } = self;
        holes.clear();
        boxes.retain_mut(|b| {
            let [from, over, to] = &sheets[b.sheet].at;
            for (from, to) in [(from, over), (over, to)] {
                let (beside, ..) = room_beside(from, to, &b.sides);
                if beside <= 0.0 && !shallow(from, to, &b.sides) {
                    // сквозь что нить уже шла, то её не держит: так её протянули
                    holes.push((b.sheet, b.block));
                    return false;
                }
                b.room = b.room.min(beside);
            }
            true
        });
        boxes.retain_mut(|b| {
            let sheet = &sheets[b.sheet];
            let [from, over, to] = &sheet.at;
            b.wide = grown(&b.sides, b.room);
            if b.room <= 0.0 {
                let Some((room, shut)) = sheet.pressed(b, &[[from, over], [over, to]], blocks, &Gaps { hooks, holes }) else {
                    holes.push((b.sheet, b.block));
                    return false;
                };
                // закрытая грань — как у всех, иначе между блоками была бы щель
                let (own, full) = (grown(&b.sides, room), grown(&b.sides, ROUND));
                b.wide = [0, 1].map(|up| [0, 1, 2].map(|k| if shut[3 * up + k] { full[up][k] } else { own[up][k] }));
            }
            Flat::new(&sheet.at).meets(&b.wide, -GRAZE)
        });
        let plane = Plane { x: first.turned_out(&x), y: first.turned_out(&scaled(&up, 1.0 / high)), size };
        self.cut(sheets, &plane);
        self.wrap(sheets, &plane, blocks, hooks);
        true
    }

    /// Прямая нить могла чуть войти в блоки: из каждого она выходит ближайшим путём и ложится на его ребро.
    fn settle(&mut self, sheets: &[Sheet], blocks: &Blocks, hooks: &[Hook], deep: u32) -> bool {
        self.chain.clear();
        self.boxes.clear();
        for (i, sheet) in sheets.iter().enumerate() {
            let line = Sheet { at: [sheet.at[0], sheet.at[2], sheet.at[2]], ..*sheet };
            if !line.boxes(i, blocks, hooks, &mut self.cells, &mut self.boxes) {
                return false;
            }
        }
        // самый глубокий из задетых: насколько нить вошла в него и куда ей ближе выйти, в общих осях
        let mut worst: Option<(f32, V3)> = None;
        let Loom { boxes, holes, .. } = self;
        holes.clear();
        boxes.retain(|b| {
            let sheet = &sheets[b.sheet];
            let [from, _, to] = &sheet.at;
            let (beside, ..) = room_beside(from, to, &b.sides);
            if beside >= ROUND - GRAZE {
                return false;
            }
            let mut sides = b.sides;
            if beside <= 0.0 {
                let Some((_, shut)) = sheet.pressed(b, &[[from, to]], blocks, &Gaps { hooks, holes }) else {
                    holes.push((b.sheet, b.block));
                    return false;
                };
                (0..3).for_each(|k| (sides[0][k], sides[1][k]) = (sides[0][k] - shut[k] as i32 as f32, sides[1][k] + shut[k + 3] as i32 as f32));
            }
            let way = sub3(to, from);
            let mut best: Option<(f32, V3)> = None;
            for k in 0..3 {
                let mut axis = [0.0; 3];
                axis[k] = 1.0;
                let side = cross(&way, &axis);
                let size = length(&side);
                if size < 1e-3 * length(&way) {
                    continue;
                }
                for sign in [1.0, -1.0] {
                    let n = scaled(&side, sign / size);
                    let depth = depth(from, &n, &sides, ROUND);
                    if best.is_none_or(|(least, _)| depth < least) {
                        best = Some((depth, n));
                    }
                }
            }
            // узел в блоке, а нить из него — прямо наружу: вбок ей идти незачем
            let Some((depth, n)) = best.filter(|(depth, _)| *depth < ROUND + SQUEEZE) else { return false };
            if worst.is_none_or(|(most, _)| depth > most) {
                worst = Some((depth, sheet.turned_out(&n)));
            }
            true
        });
        let Some((most, y)) = worst else { return true };
        // в ту же сторону выходит из всех, где это тоже мелко; остальное — следующий заход
        self.boxes.retain(|b| {
            let sheet = &sheets[b.sheet];
            depth(&sheet.at[0], &sheet.turned_in(&y), &b.sides, ROUND) <= most + FLAT
        });
        let first = &sheets[0];
        let way = sub3(&first.at[2], &first.at[0]);
        let size = length(&way);
        let plane = Plane { x: first.turned_out(&scaled(&way, 1.0 / size)), y, size };
        self.cut(sheets, &plane);
        // конец нити сам может быть у стены вплотную
        self.corners.retain(|c| c.x > FLAT && c.x < size - FLAT);
        self.wrap(sheets, &plane, blocks, hooks);
        if deep >= 3 || self.chain.is_empty() {
            return true;
        }
        // новые отрезки могли войти во что-то ещё
        let chain = std::mem::take(&mut self.chain);
        let mut whole = Vec::with_capacity(chain.len());
        for i in 0..=chain.len() {
            let parts: Vec<Sheet> = sheets
                .iter()
                .map(|sheet| {
                    let place = |bend: Option<&Bend>, end: V3| bend.map_or(end, |bend| place_in(sheets, sheet, bend));
                    let (from, to) = (place(i.checked_sub(1).map(|i| &chain[i]), sheet.at[0]), place(chain.get(i), sheet.at[2]));
                    Sheet { at: [from, from, to], ..*sheet }
                })
                .collect();
            if !self.settle(&parts, blocks, hooks, deep + 1) {
                return false;
            }
            whole.append(&mut self.chain);
            whole.extend(chain.get(i));
        }
        self.chain = whole;
        true
    }

    fn cut(&mut self, sheets: &[Sheet], plane: &Plane) {
        self.corners.clear();
        for b in &self.boxes {
            corners(b, &sheets[b.sheet], plane, &mut self.corners);
        }
    }

    /// Нить над прямой ложится на вершины разрезанных коробок: от начала к концу, каждый раз на ту, над которой нет остальных.
    fn wrap(&mut self, sheets: &[Sheet], plane: &Plane, blocks: &Blocks, hooks: &[Hook]) {
        let mut at = (0.0f32, 0.0f32);
        loop {
            let mut best: Option<usize> = None;
            let mut to = (plane.size - at.0, -at.1);
            for (i, c) in self.corners.iter().enumerate() {
                let way = (c.x - at.0, c.y - at.1);
                let turn = to.0 * way.1 - to.1 * way.0;
                let (far, near) = ((way.0 * way.0 + way.1 * way.1).sqrt(), (to.0 * to.0 + to.1 * to.1).sqrt());
                let straight = turn.abs() <= FLAT * near.min(far) && to.0 * way.0 + to.1 * way.1 > 0.0;
                if far > FLAT && (turn > FLAT * near || best.is_some() && straight && far > near) {
                    best = Some(i);
                    to = way;
                }
            }
            let Some(i) = best else { break };
            let c = self.corners.swap_remove(i);
            let sheet = &sheets[c.sheet];
            let along = ((sheet.base[c.rib.axis as usize] as i64) << FRAC) + fine(c.along);
            if !sheet.juts(c.sheet, &c.rib, along, blocks, &Gaps { hooks, holes: &self.holes }) {
                continue;
            }
            self.chain.push(Bend { body: sheet.body, rib: c.rib, along });
            at = (c.x, c.y);
            if self.chain.len() > MOST_BENDS {
                break;
            }
        }
    }
}

/// На сколько надо сдвинуть прямую через `from` вдоль `n`, чтобы она вышла из коробки, раздутой на `room`.
fn depth(from: &V3, n: &V3, sides: &[V3; 2], room: f32) -> f32 {
    (0..3).map(|i| n[i] * ((sides[0][i] + sides[1][i]) * 0.5 - from[i]) + n[i].abs() * ((sides[1][i] - sides[0][i]) * 0.5 + room)).sum()
}

/// Место изгиба в осях `sheet`, хотя лежит он на блоке другого тела.
fn place_in(sheets: &[Sheet], sheet: &Sheet, bend: &Bend) -> V3 {
    let own = sheets.iter().find(|s| s.body == bend.body).unwrap_or(sheet);
    let at = blocks3(sub(bend.point(), own.base.map(|c| (c as i64) << FRAC)));
    if std::ptr::eq(own, sheet) {
        return at;
    }
    // начало нити у них одно
    add3(&sheet.at[0], &sheet.turned_in(&own.turned_out(&sub3(&at, &own.at[0]))))
}

/// Вершины разреза коробки плоскостью, которые выше прямой.
fn corners(b: &Block6, sheet: &Sheet, plane: &Plane, out: &mut Vec<Corner>) {
    let (x, y) = (sheet.turned_in(&plane.x), sheet.turned_in(&plane.y));
    let normal = cross(&x, &y);
    let from = &sheet.at[0];
    let sides = &b.wide;
    for axis in 0..3usize {
        let (u, v) = others(axis);
        for corner in 0..4usize {
            let (su, sv) = (corner & 1, corner >> 1);
            let mut low = [0.0; 3];
            low[axis] = sides[0][axis];
            low[u] = sides[su][u];
            low[v] = sides[sv][v];
            let mut high = low;
            high[axis] = sides[1][axis];
            let (a, c) = (dot3(&normal, &sub3(&low, from)), dot3(&normal, &sub3(&high, from)));
            if (a > 0.0) == (c > 0.0) || a == c {
                continue;
            }
            let along = low[axis] + (high[axis] - low[axis]) * a / (a - c);
            let mut at = low;
            at[axis] = along;
            let way = sub3(&at, from);
            let place = dot3(&way, &y);
            if place > FLAT {
                let rib = Rib { block: b.block, shape: b.shape, axis: axis as u8, out: [2 * su as i8 - 1, 2 * sv as i8 - 1] };
                out.push(Corner { x: dot3(&way, &x), y: place, sheet: b.sheet, rib, along });
            }
        }
    }
}

/// Узел нити: конец или изгиб.
#[derive(Clone, Copy)]
struct Knot {
    bend: Option<Bend>,
    /// Где он в мире и где был, когда нить смотрели в прошлый раз.
    now: Point,
    was: Point,
    /// В какую сторону вдоль ребра его не пустил другой блок.
    stuck: i8,
    /// Этот изгиб только что оттеснил нить с прямой: которым по счёту взглядом его нашли и где на той прямой он был.
    came: Option<(usize, Point)>,
}

/// Путь нити.
#[derive(Clone, Default, Debug, PartialEq)]
pub(crate) struct Path {
    pub bends: Vec<Bend>,
    /// Места всех узлов в мире, вместе с концами, и позы тел, когда нить смотрели в последний раз.
    pub was: Vec<Point>,
    pub seen: Vec<(Id, Frame)>,
}

const WORLD: [V3; 3] = [[1.0, 0.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0]];

impl Path {
    /// Ведёт нить за концами и телами: `ends` — где концы теперь. `spaces` — мир и тела рядом с ней, поза `was` у них — из [`Path::seen`].
    /// `settles` — блоки вокруг менялись, и нить могла оказаться внутри нового. `false` — клубок не распутать: нить протянута заново.
    pub fn follow(&mut self, loom: &mut Loom, ends: [Point; 2], spaces: &[Space], blocks: &Blocks, hooks: &[Hook], settles: bool) -> bool {
        loom.cells = 0;
        let space = |body: Option<Id>| spaces.iter().find(|s| s.body == body);
        let mut knots = Vec::with_capacity(self.bends.len() + 2);
        knots.push(Knot { bend: None, now: ends[0], was: self.was.first().copied().unwrap_or(ends[0]), stuck: 0, came: None });
        for (i, bend) in self.bends.iter().enumerate() {
            // тела больше нет рядом — нет и изгиба на нём
            if let Some(space) = space(bend.body) {
                let local = bend.point();
                let was = self.was.get(i + 1).copied().unwrap_or_else(|| space.was.point(local));
                knots.push(Knot { bend: Some(*bend), now: space.now.point(local), was, stuck: 0, came: None });
            }
        }
        knots.push(Knot { bend: None, now: ends[1], was: self.was.last().copied().unwrap_or(ends[1]), stuck: 0, came: None });

        let mut fine = knots.len() <= MOST_BENDS + 2;
        for (look, space) in spaces.iter().enumerate() {
            fine = fine && sweep(loom, &mut knots, space, look, blocks, hooks);
        }
        // новый изгиб на одном теле мог прижать нить к другому, которое смотрели раньше него: для того она только что была прямой
        for look in spaces.len()..PRESSES * spaces.len() {
            let late = |knot: &Knot| knot.came.filter(|(found, _)| look - found < spaces.len()).map(|(_, place)| place);
            if knots.iter().all(|knot| late(knot).is_none()) {
                continue;
            }
            for knot in &mut knots {
                knot.was = late(knot).unwrap_or(knot.now);
            }
            let space = &spaces[look % spaces.len()];
            fine = fine && sweep(loom, &mut knots, &Space { was: space.now, ..*space }, look, blocks, hooks);
        }
        if settles {
            fine = fine && press_out(loom, &mut knots, spaces, blocks, hooks);
        }
        fine = fine && relax(loom, &mut knots, spaces, blocks, hooks);
        if !fine {
            knots.retain(|knot| knot.bend.is_none());
        }
        self.bends.clear();
        self.bends.extend(knots.iter().filter_map(|knot| knot.bend));
        self.was.clear();
        self.was.extend(knots.iter().map(|knot| knot.now));
        self.seen.clear();
        self.seen.extend(spaces.iter().filter_map(|space| space.body.map(|body| (body, space.now))));
        fine
    }

    pub fn sound(&self) -> bool {
        self.bends.len() <= MOST_BENDS + 1 && self.bends.iter().all(Bend::sound) && self.was.iter().all(|&at| inside_world(at))
    }

    /// Узлы пути в мире и тела под ними, вместе с концами.
    pub fn knots<'a>(&'a self, ends: [Point; 2], frame: impl Fn(Id) -> Option<Frame> + 'a) -> impl Iterator<Item = (Option<Id>, Point)> + 'a {
        let bends = self.bends.iter().filter_map(move |bend| Some((bend.body, bend.body.map_or(Some(Frame::WORLD), &frame)?.point(bend.point()))));
        std::iter::once((None, ends[0])).chain(bends).chain(std::iter::once((None, ends[1])))
    }

    /// Сдвигает изгибы вслед за телами, не ища ничего вокруг: пока нить прошла меньше [`LAG`], задеть она ничего нового не успела.
    /// `false` — пора вести её как следует.
    pub fn glide(&mut self, loom: &mut Loom, ends: [Point; 2], spaces: &[Space], blocks: &Blocks) -> bool {
        if self.was.len() != self.bends.len() + 2 {
            return false;
        }
        // кого раньше рядом не было, того надо запомнить
        if spaces.iter().any(|s| s.body.is_some_and(|body| !self.seen.iter().any(|(seen, _)| *seen == body))) {
            return false;
        }
        let mut knots = Vec::with_capacity(self.bends.len() + 2);
        let knot = |bend: Option<Bend>, now: Point, was: Point| Knot { bend, now, was, stuck: 0, came: None };
        knots.push(knot(None, ends[0], self.was[0]));
        for (bend, was) in self.bends.iter().zip(&self.was[1..]) {
            let Some(space) = spaces.iter().find(|s| s.body == bend.body) else { return false };
            knots.push(knot(Some(*bend), space.now.point(bend.point()), *was));
        }
        knots.push(knot(None, ends[1], self.was[self.was.len() - 1]));
        let goals = goals(loom, &knots, spaces, blocks);
        for (i, goal) in goals.iter().enumerate() {
            let (Some(goal), Some(bend)) = (goal, &mut knots[i + 1].bend) else { continue };
            if goal.off {
                return false;
            }
            (bend.rib, bend.along) = (goal.rib, goal.along);
            let Some(space) = spaces.iter().find(|s| s.body == bend.body) else { return false };
            knots[i + 1].now = space.now.point(goal.rib.point(goal.along));
        }
        // насколько она сдвинулась мимо каждого тела: они и сами не стоят на месте
        let strays = |space: &Space, knot: &Knot| {
            let (was, now) = (space.was.local(knot.was), space.now.local(knot.now));
            (0..3).any(|k| (now[k] - was[k]).abs() > LAG)
        };
        let near = |space: &&Space| !space.volume.is_empty();
        if spaces.iter().filter(near).any(|space| knots.iter().any(|knot| strays(space, knot))) || (1..knots.len() - 1).any(|i| !holds(&knots, i, spaces, blocks)) {
            return false;
        }
        for (bend, knot) in self.bends.iter_mut().zip(&knots[1..]) {
            *bend = knot.bend.unwrap_or(*bend);
        }
        true
    }
}

fn knot_at(spaces: &[Space], bend: &Bend, was: Point) -> Knot {
    let now = spaces.iter().find(|s| s.body == bend.body).map_or(was, |s| s.now.point(bend.point()));
    Knot { bend: Some(*bend), now, was, stuck: 0, came: None }
}

/// Нить двигалась относительно этого тела: каждый отрезок заметает два треугольника, и на его блоках появляются изгибы. `look` — который это по
/// счёту взгляд.
fn sweep(loom: &mut Loom, knots: &mut Vec<Knot>, space: &Space, look: usize, blocks: &Blocks, hooks: &[Hook]) -> bool {
    if space.volume.is_empty() {
        return true;
    }
    let one = std::slice::from_ref(space);
    let mut i = 0;
    while i + 1 < knots.len() {
        let (from, to) = (knots[i], knots[i + 1]);
        let (old_from, old_to) = (space.was.local(from.was), space.was.local(to.was));
        let (new_from, new_to) = (space.now.local(from.now), space.now.local(to.now));
        i += 1;
        let still = |a: Point, b: Point| (0..3).all(|k| (a[k] - b[k]).abs() < BLOCK >> 20);
        if still(old_from, new_from) && still(old_to, new_to) {
            continue;
        }
        // сперва уходит дальний конец, потом ближний
        if !loom.release(&[Sheet::new(space, WORLD, [old_from, old_to, new_to])], blocks, hooks) {
            return false;
        }
        let far = std::mem::take(&mut loom.chain);
        let next = far.first().map_or(new_to, Bend::point);
        if !loom.release(&[Sheet::new(space, WORLD, [next, old_from, new_from])], blocks, hooks) {
            return false;
        }
        let found: Vec<Bend> = loom.chain.iter().rev().copied().chain(far.iter().copied()).collect();
        loom.chain = far;
        if found.is_empty() {
            continue;
        }
        // раньше нить была здесь прямой, и для остальных тел новый изгиб пришёл с этой прямой
        let places: Vec<Point> = found.iter().map(|bend| space.now.point(bend.point())).collect();
        let whole = length(&blocks3(sub(to.now, from.now))).max(FLAT);
        let new = found.iter().zip(&places).map(|(bend, at)| {
            let part = (length(&blocks3(sub(*at, from.now))) / whole).min(1.0);
            let on = |from: Point, to: Point| add(from, scaled(&blocks3(sub(to, from)), part).map(fine));
            Knot { was: on(from.was, to.was), came: Some((look, on(from.now, to.now))), ..knot_at(one, bend, *at) }
        });
        let new: Vec<Knot> = new.collect();
        i += new.len();
        let at = i - new.len();
        knots.splice(at..at, new);
        if knots.len() > MOST_BENDS + 2 {
            return false;
        }
    }
    true
}

/// Отрезок нити в осях каждого тела.
fn sheets<'a>(spaces: &[Space<'a>], points: [Point; 3]) -> Vec<Sheet<'a>> {
    spaces.iter().map(|space| Sheet::new(space, columns(&space.now.axes), points.map(|p| space.now.local(p)))).collect()
}

/// Вокруг нити сменились блоки: из тех, что задели её краем, она выходит.
fn press_out(loom: &mut Loom, knots: &mut Vec<Knot>, spaces: &[Space], blocks: &Blocks, hooks: &[Hook]) -> bool {
    let mut i = 0;
    while i + 1 < knots.len() {
        let (from, to) = (knots[i].now, knots[i + 1].now);
        if !loom.settle(&sheets(spaces, [from, from, to]), blocks, hooks, 0) {
            return false;
        }
        i += 1 + insert(loom, knots, i + 1..i + 1, spaces);
        if knots.len() > MOST_BENDS + 2 {
            return false;
        }
    }
    true
}

/// Ставит найденные изгибы вместо узлов `at` и говорит, сколько их.
fn insert(loom: &Loom, knots: &mut Vec<Knot>, at: std::ops::Range<usize>, spaces: &[Space]) -> usize {
    let new: Vec<Knot> = loom.chain.iter().map(|bend| {
        let knot = knot_at(spaces, bend, [0; 3]);
        Knot { was: knot.now, ..knot }
    }).collect();
    let count = new.len();
    knots.splice(at, new);
    count
}

/// Нить сама находит кратчайший путь: сходит с рёбер, которые её не держат, и скользит вдоль остальных.
fn relax(loom: &mut Loom, knots: &mut Vec<Knot>, spaces: &[Space], blocks: &Blocks, hooks: &[Hook]) -> bool {
    for _ in 0..ROUNDS {
        let mut calm = true;
        let mut spare = 4 * knots.len() + 16;
        let mut i = 1;
        while i + 1 < knots.len() && spare > 0 {
            spare -= 1;
            if holds(knots, i, spaces, blocks) {
                i += 1;
                continue;
            }
            let bend = knots[i].bend;
            if !loom.release(&sheets(spaces, [knots[i - 1].now, knots[i].now, knots[i + 1].now]), blocks, hooks) {
                return false;
            }
            // тот же изгиб мог найтись снова: нить лежит на нём почти прямо
            let same = loom.chain.len() == 1 && bend.is_some_and(|bend| loom.chain[0].body == bend.body && loom.chain[0].rib == bend.rib);
            insert(loom, knots, i..i + 1, spaces);
            calm &= same;
            // без него мог освободиться и предыдущий
            i = if same { i + 1 } else { (i - 1).max(1) };
        }
        let goals = goals(loom, knots, spaces, blocks);
        let mut i = 1;
        for goal in goals {
            let Some(goal) = goal else {
                i += 1;
                continue;
            };
            let Some(count) = slide(loom, knots, i, goal, spaces, blocks, hooks) else { return false };
            i += count;
            calm = false;
        }
        if calm {
            return true;
        }
        if knots.len() > MOST_BENDS + 2 {
            return false;
        }
    }
    true
}

/// Держит ли ребро нить: блок должен быть внутри угла, который она на нём образует.
fn holds(knots: &[Knot], i: usize, spaces: &[Space], blocks: &Blocks) -> bool {
    let Some(bend) = knots[i].bend else { return true };
    let Some(space) = spaces.iter().find(|s| s.body == bend.body) else { return false };
    if !bend.rib.stands(space.volume, blocks) {
        return false;
    }
    let (u, v) = others(bend.rib.axis as usize);
    let here = bend.point();
    // соседний узел, а если он в той же точке — следующий за ним
    let look = |step: isize| {
        let mut at = i as isize + step;
        loop {
            let way = blocks3(sub(space.now.local(knots[at as usize].now), here));
            let last = at == 0 || at as usize == knots.len() - 1;
            if last || (way[u] * way[u] + way[v] * way[v]).sqrt() > 1e-3 {
                return [way[u], way[v]];
            }
            at += step;
        }
    };
    let (a, b) = (look(-1), look(1));
    let solid = [-(bend.rib.out[0] as f32), -(bend.rib.out[1] as f32)];
    let turn = |p: [f32; 2], q: [f32; 2]| p[0] * q[1] - p[1] * q[0];
    let far = |p: [f32; 2]| (p[0] * p[0] + p[1] * p[1]).sqrt();
    let whole = turn(a, b);
    let side = whole.signum();
    whole.abs() > FLAT * far(a).max(far(b)) * 0.5 && turn(a, solid) * side > 0.0 && turn(solid, b) * side > 0.0
}

/// Место, куда изгибу скользить. На конце ребра (`off`) нить с него сойдёт.
#[derive(Clone, Copy)]
struct Goal {
    rib: Rib,
    along: i64,
    off: bool,
}

/// Куда изгибам сдвинуться, чтобы вся нить стала короче всего. `None` — изгиб уже на месте или дальше его не пускают.
fn goals(loom: &mut Loom, knots: &[Knot], spaces: &[Space], blocks: &Blocks) -> Vec<Option<Goal>> {
    let count = knots.len();
    let mut out = vec![None; count.saturating_sub(2)];
    if out.is_empty() {
        return out;
    }
    let zero = knots[0].now;
    let line = &mut loom.line;
    line.clear();
    line.extend(knots.iter().map(|knot| {
        let way = knot.bend.and_then(|bend| Some((bend, spaces.iter().find(|s| s.body == bend.body)?))).map(|(bend, space)| columns(&space.now.axes)[bend.rib.axis as usize]);
        Link { at: blocks3(sub(knot.now, zero)), way: way.unwrap_or_default(), fixed: way.is_none(), shift: 0.0 }
    }));
    for _ in 0..count {
        shortest(line);
        // дальше конца ребра не уйти: самый дальний из ушедших остаётся на конце, а остальные решаются заново
        let mut worst: Option<(f32, usize, Goal)> = None;
        for i in 1..count - 1 {
            let (Some(bend), false) = (knots[i].bend, line[i].fixed) else { continue };
            let Some(space) = spaces.iter().find(|s| s.body == bend.body) else { continue };
            let shift = line[i].shift;
            if shift * knots[i].stuck as f32 > 0.0 {
                worst = Some((f32::INFINITY, i, Goal { rib: bend.rib, along: bend.along, off: false }));
                break;
            }
            let goal = bend.along + fine(shift);
            let rib = along_rib(&bend.rib, space.volume, blocks, goal);
            let [low, high] = rib.ends();
            let edge = THICK << UNIT_SHIFT;
            let along = goal.clamp(low - edge, high + edge);
            let over = math::blocks((goal - along).abs());
            let goal = Goal { rib, along, off: goal != along };
            if goal.off && worst.as_ref().is_none_or(|w| over > w.0) {
                worst = Some((over, i, goal));
            }
            out[i - 1] = Some(goal);
        }
        let Some((_, i, goal)) = worst else { break };
        out[i - 1] = Some(goal);
        let shift = math::blocks(goal.along - knots[i].bend.map_or(goal.along, |bend| bend.along));
        line[i].at = add3(&line[i].at, &scaled(&line[i].way, shift));
        line[i].fixed = true;
        line.iter_mut().for_each(|link| link.shift = 0.0);
    }
    for (goal, knot) in out.iter_mut().zip(&knots[1..]) {
        let from = knot.bend.map_or(0, |bend| bend.along);
        *goal = goal.filter(|goal| (goal.along - from).abs() >= NEAR || goal.off);
    }
    out
}

/// Узел ломаной, которой ищут наименьшую длину: где он, вдоль чего ходит и насколько сдвинулся.
#[derive(Clone, Copy)]
struct Link {
    at: V3,
    way: V3,
    fixed: bool,
    shift: f32,
}

/// Сдвигает узлы вдоль их рёбер так, чтобы ломаная стала короче всего. Сумма длин выпукла, а связаны только соседи, поэтому хватает нескольких
/// шагов Ньютона, и каждый стоит одного прохода по нити.
fn shortest(line: &mut [Link]) {
    // отрезок нулевой длины — излом, где у длины нет производной: чуть сглажен
    const SMOOTH: f32 = 1e-3;
    let size = |way: &V3| (dot3(way, way) + SMOOTH * SMOOTH).sqrt();
    let place = |link: &Link, shift: f32| add3(&link.at, &scaled(&link.way, shift));
    let count = line.len();
    let mut rows = [Row3::default(); MOST_BENDS + 2];
    if count > rows.len() {
        return;
    }
    let mut whole: f32 = line.windows(2).map(|w| size(&sub3(&place(&w[1], w[1].shift), &place(&w[0], w[0].shift)))).sum();
    for _ in 0..24 {
        rows[..count].fill(Row3::default());
        for i in 0..count - 1 {
            let (a, b) = (&line[i], &line[i + 1]);
            let way = sub3(&place(b, b.shift), &place(a, a.shift));
            let far = size(&way);
            let way = scaled(&way, 1.0 / far);
            let (p, q) = (dot3(&a.way, &way), dot3(&b.way, &way));
            rows[i].left += p;
            rows[i + 1].left -= q;
            rows[i].own += (dot3(&a.way, &a.way) - p * p) / far;
            rows[i + 1].own += (dot3(&b.way, &b.way) - q * q) / far;
            rows[i].next = -(dot3(&a.way, &b.way) - p * q) / far;
        }
        // прогонка; стоящие на месте — строки из единицы
        for i in 0..count {
            if line[i].fixed {
                (rows[i].own, rows[i].left, rows[i].next) = (1.0, 0.0, 0.0);
                if i > 0 {
                    rows[i - 1].next = 0.0;
                }
            }
            rows[i].own += 1e-6;
            if i > 0 {
                let part = rows[i - 1].next / rows[i - 1].own;
                rows[i].own = (rows[i].own - part * rows[i - 1].next).max(1e-6);
                rows[i].left -= part * rows[i - 1].left;
            }
        }
        let (mut far, mut gain) = (0.0f32, 0.0f32);
        for i in (0..count).rev() {
            let after = if i + 1 < count { rows[i].next * rows[i + 1].step } else { 0.0 };
            rows[i].step = (rows[i].left - after) / rows[i].own;
            far = far.max(rows[i].step.abs());
            gain += rows[i].step * rows[i].step * rows[i].own;
        }
        if far < 1e-5 {
            break;
        }
        let mut part = 1.0;
        let mut shorter = false;
        for _ in 0..12 {
            let new: f32 = (1..count).map(|i| size(&sub3(&place(&line[i], line[i].shift + rows[i].step * part), &place(&line[i - 1], line[i - 1].shift + rows[i - 1].step * part)))).sum();
            if new < whole || part * gain < 1e-6 * whole {
                shorter = new < whole;
                whole = new;
                break;
            }
            part /= 2.0;
        }
        for (link, row) in line.iter_mut().zip(&rows) {
            link.shift += row.step * part;
        }
        if !shorter {
            break;
        }
    }
}

/// Строка прогонки: сам узел, следующий за ним и сдвиг.
#[derive(Clone, Copy, Default)]
struct Row3 {
    own: f32,
    next: f32,
    left: f32,
    step: f32,
}

/// Изгиб `i` скользит к цели, пока ничто не мешает, и тянет за собой нить. Возвращает, на сколько узлов теперь вместо него больше или меньше
/// с учётом его самого. `None` — слишком много работы.
fn slide(loom: &mut Loom, knots: &mut Vec<Knot>, i: usize, goal: Goal, spaces: &[Space], blocks: &Blocks, hooks: &[Hook]) -> Option<usize> {
    let Some(bend) = knots[i].bend else { return Some(1) };
    let Some(space) = spaces.iter().find(|s| s.body == bend.body) else { return Some(1) };
    let from = knots[i].now;
    let far = space.now.point(goal.rib.point(goal.along));
    let part = clear(loom, spaces, from, far, blocks, hooks);
    let mut here = Bend { rib: goal.rib, along: goal.along, ..bend };
    let mut stuck = 0;
    if part < 1.0 {
        stuck = (goal.along - bend.along).signum() as i8;
        here.along = bend.along + ((goal.along - bend.along) as f64 * part as f64) as i64;
        here.rib = along_rib(&bend.rib, space.volume, blocks, here.along);
        if (here.along - bend.along).abs() < NEAR {
            knots[i].stuck = stuck;
            return Some(1);
        }
    }
    let at = space.now.point(here.point());
    if !loom.release(&sheets(spaces, [knots[i - 1].now, from, at]), blocks, hooks) {
        return None;
    }
    let mut new: Vec<Knot> = loom.chain.iter().map(|bend| knot_at(spaces, bend, at)).collect();
    let middle = i + new.len();
    if !loom.release(&sheets(spaces, [at, from, knots[i + 1].now]), blocks, hooks) {
        return None;
    }
    new.push(Knot { bend: Some(here), now: at, was: at, stuck, came: None });
    new.extend(loom.chain.iter().map(|bend| knot_at(spaces, bend, at)));
    new.iter_mut().for_each(|knot| knot.was = knot.now);
    let mut count = new.len();
    knots.splice(i..i + 1, new);
    if goal.off && stuck == 0 {
        if !loom.release(&sheets(spaces, [knots[middle - 1].now, at, knots[middle + 1].now]), blocks, hooks) {
            return None;
        }
        count = count - 1 + insert(loom, knots, middle..middle + 1, spaces);
    }
    Some(count)
}

/// Ребро той коробки, над которой оказалась точка `place`, если идти от `rib`.
fn along_rib(rib: &Rib, volume: &Volume, blocks: &Blocks, place: i64) -> Rib {
    let mut rib = *rib;
    for _ in 0..128 {
        let [low, high] = rib.ends();
        let next = if place > high { rib.onward(volume, blocks, true) } else if place < low { rib.onward(volume, blocks, false) } else { None };
        match next {
            Some(next) => rib = next,
            None => break,
        }
    }
    rib
}

/// Какую долю пути от `from` до `to` точка пройдёт, не войдя в блоки. В какие вошла раньше, те не мешают.
fn clear(loom: &mut Loom, spaces: &[Space], from: Point, to: Point, blocks: &Blocks, hooks: &[Hook]) -> f32 {
    let mut part = 1.0f32;
    for (i, sheet) in sheets(spaces, [from, to, to]).iter().enumerate() {
        loom.boxes.clear();
        if !sheet.boxes(i, blocks, hooks, &mut loom.cells, &mut loom.boxes) {
            return 0.0;
        }
        let [start, end, _] = &sheet.at;
        let size = length(&sub3(end, start)).max(FLAT);
        for b in &loom.boxes {
            let (mut enters, mut leaves) = (0.0f32, 1.0f32);
            let mut inside = true;
            for k in 0..3 {
                let (low, high) = (b.sides[0][k] - ROUND + GRAZE, b.sides[1][k] + ROUND - GRAZE);
                inside &= start[k] > low && start[k] < high;
                let way = end[k] - start[k];
                if way.abs() < 1e-9 {
                    if start[k] <= low || start[k] >= high {
                        leaves = -1.0;
                    }
                    continue;
                }
                let (a, c) = ((low - start[k]) / way, (high - start[k]) / way);
                enters = enters.max(a.min(c));
                leaves = leaves.min(a.max(c));
            }
            if !inside && enters < leaves {
                part = part.min((enters - GRAZE / size).max(0.0));
            }
        }
    }
    part
}

#[cfg(test)]
#[path = "taut/tests.rs"]
mod tests;
