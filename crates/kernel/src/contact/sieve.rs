//! Сито: чем два тела вообще способны коснуться, пока не сдвинулись.
//!
//! [`find`] всякий раз перебирает углы и рёбра заново. Но за подшаг тела проходят миллиметры, и почти весь перебор повторяет прошлый.
//! Сито делает его один раз и с запасом: собирает всё, что может стать касанием, пока ни одна точка первого тела не сдвинулась
//! относительно второго дальше [`Sieve::gather`]`::spare`. А потом [`Sieve::count`] считает только собранное.
//!
//! **Закон.** Ответ [`Sieve::count`] — это ответ [`find`] в той же позе, до последнего бита и при любом запасе. Точки, зазоры, нормали и имена
//! считаются заново в каждом подшаге и теми же формулами; у сита их только меньше. Поэтому от того, есть ли сито, давно ли оно собрано и с
//! каким запасом, движение тел не зависит.
//!
//! **Чего сито не знает,** о том оно молчит, и спросить надо [`find`]: угол или ребро вошли глубже кожи (решает память), угол закопан, рядом
//! липкие грани.
//!
//! **Почему ничего не пропадёт.** Касание — это точка одного тела и точка другого, до которых не дальше [`Limits::margin`] снаружи и
//! [`Limits::depth`] внутри. Пока сито годно, каждая из них сдвинулась относительно другой не больше запаса. Значит, в позе, где сито собрано,
//! они были друг от друга не дальше, чем то же расстояние с запасом, а всё такое в него и попало. Нормаль у скрещённых рёбер поворачивается
//! вместе с телом, и чем ближе рёбра к параллельным, тем быстрее; на это — свой запас, а совсем близкие к параллельным берутся все.

use super::*;
use crate::volume::Entry;

/// Больше этого запаса сито не берёт: угол запоминает только соседние клетки.
pub const MOST_SPARE: i64 = BLOCK / 4;

/// Единица формы: запас на то, что точки считаются в целых.
const UNIT: i64 = 1 << UNIT_SHIFT;
/// Настолько грубее сравнивается зазор вчерне.
const ROUGH: u32 = 12;
/// Меньшего поворота за сдвигом и не разглядеть.
const LEAST_TURN: i64 = ROT_ONE as i64 >> 16;

/// Что способно коснуться у одной пары тел.
///
/// В груде сит тысячи, и считать по ним приходится десятки раз за тик: времени больше уходит на память, чем на формулы. Поэтому то, что нужно
/// каждому, сложено плотно, а нужное лишь настоящему касанию ([`Name`]) — отдельно.
#[derive(Clone, Default)]
pub struct Sieve {
    /// Блок второго тела, от угла которого ведётся счёт.
    anchor: [i32; 3],
    /// Рядом то, чего сито не считает.
    blind: bool,
    /// Углы: сперва `guests` углов второго тела, потом углы первого.
    guests: u32,
    corners: Vec<Corner>,
    /// Рёбра первого тела и то, с чем они способны скреститься: подряд — пары с одной общей нормалью.
    edges: Vec<Edge>,
    pairs: Vec<Cross>,
    turns: Vec<Turn>,
    /// Имена и блоки: сперва всех углов, потом рёбер, потом пар.
    names: Vec<Name>,
    base: Base,
}

/// Когда и из чего сито собрано: по этому узнают, годно ли оно ещё.
#[derive(Clone)]
struct Base {
    /// Поза первого тела в осях второго, от того же блока.
    frame: Frame,
    /// Запас; меньше нуля — сито не годно нигде.
    spare: i64,
    /// Насколько вправе повернуться любая из осей: длина разности, доли 2⁻³⁰.
    turn: i64,
    /// Коробка, где лежит всё, что у первого тела может чего-то коснуться: середина и половина размера, в единицах формы.
    middle: [i32; 3],
    half: [i32; 3],
    /// Издания: первого тела, второго и таблицы форм, а ещё — секций второго в коробке `around`, откуда всё и собрано (0 — секции нет).
    /// Поодаль второе вправе меняться: это мир, и в нём всё время что-то растёт.
    editions: [u64; 3],
    around: [[i32; 3]; 2],
    parts: Vec<u64>,
}

/// Угол и грани, которые он способен встретить.
#[derive(Clone, Copy)]
struct Corner {
    local: [i32; 3],
    /// Клетка чужого тела, где он был: от угла того блока, от которого ведётся счёт.
    cell: [i32; 3],
    /// Что вокруг неё, по биту на каждую из 27 клеток: целые блоки и то, на что надо смотреть подробно. Выше — грани и вид угла.
    full: u32,
    odd: u32,
}

/// Ребро первого тела. Длина — в единицах формы.
#[derive(Clone, Copy)]
struct Edge {
    local: [i32; 3],
    length: i16,
    kind: u8,
}

/// Ребро второго тела рядом с ребром первого.
#[derive(Clone, Copy)]
struct Cross {
    /// Начало, в единицах формы от угла того блока, от которого ведётся счёт.
    start: [i32; 3],
    /// Длина — [`LONG`] бит, вид — ещё два, остальное — номер ребра первого тела.
    tag: u32,
}

/// Нормаль, общая для пар подряд: ось первого тела, ось второго и сторона — и где эти пары кончаются.
#[derive(Clone, Copy)]
struct Turn(u32);

/// Прямая или угол одним числом, см. [`line_of`], и чей это блок.
#[derive(Clone, Copy)]
struct Name {
    line: u64,
    block: [i32; 3],
}

/// Место для промежуточных списков сита.
#[derive(Default)]
pub struct Bin {
    firsts: Vec<Near>,
    seconds: Vec<Near>,
    crosses: [Vec<(Cross, Name)>; 18],
    starts: Vec<Point>,
}

/// Клеток вокруг угла.
const CELLS: u32 = 27;
/// Рёбра двух единиц длиннее секции: у высоких форм.
const LONG: u32 = 13;
/// Больше рёбер у первого тела сито не запоминает: такое большое и без него ищется не долго против прочего.
const MOST_EDGES: usize = 1 << (32 - 2 - LONG);
/// То же о парах.
const MOST_PAIRS: usize = 1 << 27;

impl Corner {
    fn new(local: [i32; 3], cell: [i32; 3], [full, odd]: [u32; 2], solid: usize, faces: u8) -> Corner {
        let faces = faces as u32;
        Corner { local, cell, full: full | faces << CELLS, odd: odd | (faces >> 5) << CELLS | (solid as u32) << (CELLS + 1) }
    }

    #[inline]
    fn faces(&self) -> u32 {
        self.full >> CELLS | (self.odd >> CELLS & 1) << 5
    }

    #[inline]
    fn solid(&self) -> usize {
        (self.odd >> (CELLS + 1)) as usize
    }
}

impl Cross {
    #[inline]
    fn length(&self) -> i32 {
        (self.tag & ((1 << LONG) - 1)) as i32
    }

    #[inline]
    fn kind(&self) -> usize {
        (self.tag >> LONG & 3) as usize
    }

    #[inline]
    fn mine(&self) -> usize {
        (self.tag >> (LONG + 2)) as usize
    }
}

impl Turn {
    fn new(mine: usize, axis: usize, sign: bool, to: usize) -> Turn {
        Turn((to << 5 | mine << 3 | axis << 1) as u32 | sign as u32)
    }

    #[inline]
    fn parts(&self) -> (usize, usize, bool, usize) {
        let bits = self.0 as usize;
        (bits >> 3 & 3, bits >> 1 & 3, bits & 1 == 1, bits >> 5)
    }
}

/// Номер клетки в окне 3×3×3 — сумма этих шагов на её место по каждой оси.
const STEP: [u32; 3] = [1, 9, 3];

impl Default for Base {
    fn default() -> Base {
        Base { frame: Frame::WORLD, spare: -1, turn: 0, middle: [0; 3], half: [0; 3], editions: [0; 3], around: [[0; 3], [-1; 3]], parts: Vec::new() }
    }
}

impl Sieve {
    /// Блок второго тела, от угла которого сито ведёт счёт.
    pub fn anchor(&self) -> [i32; 3] {
        self.anchor
    }

    /// С каким запасом оно собрано: путь и поворот, см. [`Sieve::gather`].
    pub fn room(&self) -> [i64; 2] {
        [self.base.spare, self.base.turn]
    }

    /// Во всём нужно спрашивать [`find`].
    pub fn is_blind(&self) -> bool {
        self.blind
    }

    /// Нечему касаться, пока сито годно.
    pub fn is_empty(&self) -> bool {
        self.corners.is_empty() && self.pairs.is_empty() && !self.blind
    }

    /// Сколько всего собрано: углов и пар рёбер.
    pub fn size(&self) -> [usize; 2] {
        [self.corners.len(), self.pairs.len()]
    }

    /// Забывает собранное.
    pub fn forget(&mut self) {
        self.base.spare = -1;
    }

    /// Те ли это тела и целы ли блоки, по которым сито собрано. Нет — забывает его.
    pub fn fits(&mut self, a: &Volume, b: &Volume, blocks: &Blocks) -> bool {
        let base = &mut self.base;
        let same = base.editions[0] == a.edition() && base.editions[2] == blocks.edition();
        if same && base.editions[1] == b.edition() {
            return true;
        }
        if same && base.spare >= 0 && parts(b, &base.around).eq(base.parts.iter().copied()) {
            // перемены его не коснулись
            base.editions[1] = b.edition();
            return true;
        }
        self.forget();
        false
    }

    /// Не ушли ли тела дальше запаса. `now` — первое в осях второго, от блока [`Sieve::anchor`].
    pub fn holds(&self, now: &Frame) -> bool {
        self.moved(now).is_some()
    }

    /// Далеко ли они ушли с тех пор, как сито собрано: квадрат пути самой быстрой точки, в 2⁻²⁴ блока, и квадрат самого большого поворота оси, в
    /// 2⁻²². `None` — дальше запаса, и сито больше не годно.
    pub fn moved(&self, now: &Frame) -> Option<[i64; 2]> {
        let base = &self.base;
        let mut path = 0i64;
        let mut turns = [0i64; 3];
        for i in 0..3 {
            let (mut swing, mut lean) = (0i64, 0i64);
            for k in 0..3 {
                let by = now.axes.m[i][k] as i64 - base.frame.axes.m[i][k] as i64;
                swing += by * base.middle[k] as i64;
                lean += by.abs() * base.half[k] as i64;
                turns[k] += ((by.abs() >> 8) + 1) * ((by.abs() >> 8) + 1);
            }
            // дальше всех сдвинулся один из углов коробки
            let shift = (now.at[i] - base.frame.at[i] + (swing >> (ROT + UNIT_BITS - FRAC))).abs() + (lean >> (ROT + UNIT_BITS - FRAC)) + 4;
            if shift > base.spare {
                return None;
            }
            path += ((shift >> 8) + 1) * ((shift >> 8) + 1);
        }
        let (spare, turn) = (base.spare >> 8, base.turn >> 8);
        let most = turns[0].max(turns[1]).max(turns[2]);
        (path <= spare * spare && most <= turn * turn).then_some([path, most])
    }

    /// Собирает сито заново: оно будет годно, пока ни одна точка первого тела не сдвинется относительно второго дальше `spare`, а ни одна ось
    /// не повернётся больше чем на `turn` (доли 2⁻³⁰). `place` — где первое тело сейчас.
    #[allow(clippy::too_many_arguments)]
    pub fn gather(&mut self, a: &Volume, b: &Volume, place: &Relative, blocks: &Blocks, limits: &Limits, spare: i64, turn: i64, bin: &mut Bin) {
        let spare = spare.clamp(0, MOST_SPARE);
        self.corners.clear();
        self.edges.clear();
        self.pairs.clear();
        self.turns.clear();
        self.names.clear();
        (self.anchor, self.guests, self.blind) = (place.anchor, 0, false);
        let base = &mut self.base;
        (base.frame, base.spare, base.turn) = (place.now, spare, turn.max(LEAST_TURN));
        base.editions = [a.edition(), b.edition(), blocks.edition()];
        base.enclose(a, limits);
        let (first, second) = (Side { volume: a, zero: [0; 3] }, Side { volume: b, zero: place.anchor });
        let back = Frame::WORLD.seen_from(&place.now);
        // вошедшее вглубь ищется дальше, чем то, что снаружи
        let far = limits.margin.max(limits.depth) + spare + BESIDE;
        // угол смотрит и на соседнюю клетку, а в неё достают высокие формы ещё из соседней
        let seen = seen_space(&place.now, [0; 3], [0, 1, 2, 3, 4, 5].map(|i| if i < 3 { base.middle[i] - base.half[i] } else { base.middle[i - 3] + base.half[i - 3] })).wider(spare + 2 * BLOCK);
        base.around = [seen.low, seen.high].map(|end| [0, 1, 2].map(|i| (block(end[i]) + place.anchor[i]) >> 4));
        base.parts.clear();
        base.parts.extend(parts(b, &base.around));
        let Bin { firsts, seconds, crosses, .. } = bin;
        let Some((space_a, space_b)) = near_sections(&first, &second, &place.now, &back, far, firsts, seconds, &mut 0) else {
            return;
        };
        let sticky = |side: &Side, list: &[Near]| list.iter().any(|near| side.volume.entries()[near.section as usize].features.as_ref().is_some_and(|f| !f.pads.is_empty()));
        self.blind = sticky(&first, firsts) || sticky(&second, seconds);
        if self.blind {
            return;
        }
        self.corners(&second, &first, &back, &space_a.wider(limits.margin + spare + BESIDE), seconds, limits);
        self.guests = self.corners.len() as u32;
        self.corners(&first, &second, &place.now, &space_b.wider(limits.margin + spare + BESIDE), firsts, limits);
        self.edges(&first, &second, &place.now, &space_b.wider(far), firsts, limits, crosses);
        if self.edges.len() > MOST_EDGES || self.pairs.len() > MOST_PAIRS {
            // столько сито не помнит
            self.blind = true;
            self.corners.clear();
            self.edges.clear();
            self.pairs.clear();
            self.turns.clear();
        }
    }
}

impl Base {
    /// Коробка первого тела. Чужие точки, до которых ему может быть дело, — не дальше от неё, чем глубина и кожа.
    fn enclose(&mut self, a: &Volume, limits: &Limits) {
        let (mut low, mut high) = ([i32::MAX; 3], [i32::MIN; 3]);
        for entry in a.entries() {
            if let Some(bounds) = entry.bounds {
                for i in 0..3 {
                    low[i] = low[i].min(entry.at[i] * 16 * UNITS + bounds[i]);
                    high[i] = high[i].max(entry.at[i] * 16 * UNITS + bounds[i + 3]);
                }
            }
        }
        if low[0] > high[0] {
            (low, high) = ([0; 3], [0; 3]);
        }
        let more = ((limits.margin.max(limits.depth) + BESIDE) >> UNIT_SHIFT) as i32 + 2;
        for i in 0..3 {
            self.middle[i] = (low[i] + high[i]) >> 1;
            self.half[i] = ((high[i] - low[i]) >> 1) + more;
        }
    }
}

impl Sieve {
    /// Углы одного тела, которым есть о что удариться. `space` — где лежит другое, уже с запасом.
    fn corners(&mut self, from: &Side, onto: &Side, now: &Frame, space: &Space, sections: &[Near], limits: &Limits) {
        let kinds = solids(now, TURNED + self.base.turn);
        // какие грани способен встретить угол каждого вида
        let allowed: [u8; 8] = [0, 1, 2, 3, 4, 5, 6, 7].map(|solid| (0..6).fold(0, |bits, face| bits | (kinds[face] >> solid & 1) << face));
        for near in sections {
            let entry = &from.volume.entries()[near.section as usize];
            let Some(features) = &entry.features else {
                continue;
            };
            let origin = from.units(entry.at);
            let [low, high] = near.reach.units_from(origin);
            for solid in 0..8 {
                if allowed[solid] == 0 {
                    continue;
                }
                for corner in &features.corners[solid] {
                    let at = corner.at.map(i32::from);
                    if (0..3).any(|i| at[i] < low[i] || at[i] > high[i]) {
                        continue;
                    }
                    let local = [origin[0] + at[0], origin[1] + at[1], origin[2] + at[2]];
                    let p = now.point_units(local);
                    if !space.meets(&p, &p) {
                        continue;
                    }
                    let cell = p.map(block);
                    let (full, odd) = around(onto, cell);
                    let taken = full | odd;
                    if taken == 0 {
                        continue;
                    }
                    let mut faces = 0;
                    for face in 0..6 {
                        if allowed[solid] >> face & 1 == 1 && taken & self.window(&p, &cell, face, limits) != 0 {
                            faces |= 1 << face;
                        }
                    }
                    if faces != 0 {
                        self.corners.push(Corner::new(local, cell, [full, odd], solid, faces));
                        self.names.push(Name { line: line_of(from, local, [0, 1, 2]), block: block_of(entry.at, corner.cell) });
                    }
                }
            }
        }
    }

    /// Клетки, где угол `p` может встретить грань `face`, пока сито годно.
    fn window(&self, p: &Point, cell: &[i32; 3], face: usize, limits: &Limits) -> u32 {
        let (axis, up) = (face >> 1, face & 1 == 1);
        let aside = self.base.spare + 4 * UNIT;
        let (mut low, mut high) = ([aside; 3], [aside; 3]);
        (low[axis], high[axis]) = (aside - 2 * UNIT, aside - 2 * UNIT);
        if up { low[axis] += limits.margin } else { high[axis] += limits.margin }
        let mut bits = 1u32;
        for i in 0..3 {
            let (from, to) = (block(p[i] - low[i]) - cell[i], block(p[i] + high[i]) - cell[i]);
            // начинали с угла окна; сдвинуть на одну клетку вдоль оси — сдвинуть биты на её шаг
            let one = bits;
            bits = 0;
            for c in from.max(-1)..=to.min(1) {
                bits |= one << ((c + 1) as u32 * STEP[i]);
            }
        }
        bits
    }

    /// Рёбра первого тела и рядом с каждым — рёбра второго, с которыми оно способно скреститься.
    #[allow(clippy::too_many_arguments)]
    fn edges(&mut self, a: &Side, b: &Side, now: &Frame, space: &Space, sections: &[Near], limits: &Limits, crosses: &mut [Vec<(Cross, Name)>; 18]) {
        crosses.iter_mut().for_each(Vec::clear);
        let mut chances: [Option<[Chance; 6]>; 3] = [None; 3];
        for near in sections {
            let entry = &a.volume.entries()[near.section as usize];
            let Some(features) = &entry.features else {
                continue;
            };
            let origin = a.units(entry.at);
            let [low, high] = near.reach.units_from(origin);
            for kind in 0..12 {
                let axis = kind >> 2;
                let along = [now.axes.m[0][axis] as i64, now.axes.m[1][axis] as i64, now.axes.m[2][axis] as i64];
                for edge in &features.edges[kind] {
                    let at = edge.at.map(i32::from);
                    let mut end = at;
                    end[axis] += edge.length as i32;
                    if (0..3).any(|i| end[i] < low[i] || at[i] > high[i]) {
                        continue;
                    }
                    let local = [origin[0] + at[0], origin[1] + at[1], origin[2] + at[2]];
                    let start = now.point_units(local);
                    let mut mine = Space { low: start, high: start };
                    for i in 0..3 {
                        let reach = round_shift(along[i] * edge.length as i64, ROT + UNIT_BITS - FRAC);
                        mine.low[i] += reach.min(0);
                        mine.high[i] += reach.max(0);
                    }
                    if !space.meets(&mine.low, &mine.high) {
                        continue;
                    }
                    let chances = chances[axis].get_or_insert_with(|| self.chances(now, axis, limits));
                    let number = self.edges.len() as u32;
                    let mut any = false;
                    for (i, chance) in chances.iter().enumerate() {
                        if chance.mine >> (kind & 3) & 1 == 1 && chance.theirs != 0 {
                            any |= chance.meet(b, &start, &mine, number, &mut crosses[axis * 6 + i]);
                        }
                    }
                    if any {
                        self.edges.push(Edge { local, length: edge.length, kind: kind as u8 });
                        self.names.push(Name { line: line_of(a, local, [(axis + 1) % 3, (axis + 2) % 3, 3]), block: block_of(entry.at, edge.cell) });
                    }
                }
            }
        }
        for (i, list) in crosses.iter().enumerate().filter(|(_, list)| !list.is_empty()) {
            self.pairs.extend(list.iter().map(|one| one.0));
            self.names.extend(list.iter().map(|one| one.1));
            self.turns.push(Turn::new(i / 6, i % 6 / 2, i & 1 == 1, self.pairs.len()));
        }
    }

    /// Чего могут коснуться рёбра первого тела вдоль его оси `mine`: по каждой оси второго и каждой из двух сторон.
    fn chances(&self, now: &Frame, mine: usize, limits: &Limits) -> [Chance; 6] {
        let m = &now.axes.m;
        let (ua, va) = others(mine);
        let one = ROT_ONE as i64;
        let depth = limits.margin.max(limits.depth);
        [0, 1, 2, 3, 4, 5].map(|i| {
            let (axis, sign) = (i >> 1, i & 1 == 1);
            let (u, v) = others(axis);
            let around = self.base.spare + BESIDE;
            // на сколько повернётся общая нормаль: угол оси, делённый на синус угла между рёбрами, и немного сверху
            let flat = Flat::new(m[u][mine] as i64, m[v][mine] as i64);
            let lean = flat.map_or(i64::MAX, |flat| ((self.base.turn as i128 * flat.inverse as i128 >> ROT) as i64).saturating_add(4));
            let (Some(flat), true) = (flat, lean < one / 2) else {
                // почти параллельны: нормаль может оказаться любой
                let far = [depth + around; 3];
                return Chance { axis, mine: 0b1111, theirs: 0b1111, low: far.map(|c| -c), high: far, normal: None };
            };
            let lean = lean + (lean >> 3);
            let n = flat.normal(sign);
            let into = |i: usize| -round_shift(m[u][i] as i64 * n[0] + m[v][i] as i64 * n[1], ROT);
            let around = around + round_shift(lean * (depth >> 2), ROT - 2);
            let (mut low, mut high) = ([-around; 3], [around; 3]);
            for (i, n) in [(u, n[0]), (v, n[1])] {
                let (out, inside) = (round_shift(n * (limits.margin >> 2), ROT - 2), round_shift(n * (depth >> 2), ROT - 2));
                low[i] += out.min(-inside);
                high[i] += out.max(-inside);
            }
            Chance {
                axis,
                mine: wedge(into(ua), into(va), TURNED + lean + self.base.turn),
                theirs: wedge(n[0], n[1], TURNED + lean),
                low,
                high,
                normal: Some((n, [-depth - around, limits.margin + around])),
            }
        })
    }

    /// Касания первого тела со вторым в позе `now` — первое в осях второго, от блока [`Sieve::anchor`]. Сито должно быть годно в ней, см.
    /// [`Sieve::holds`]. `false` — сито не знает, спросить надо [`find`].
    #[allow(clippy::too_many_arguments)]
    pub fn count(&self, a: &Volume, b: &Volume, now: &Frame, blocks: &Blocks, limits: &Limits, bin: &mut Bin, out: &mut Vec<Touch>) -> bool {
        out.clear();
        if self.blind {
            return false;
        }
        if self.corners.is_empty() && self.pairs.is_empty() {
            return true;
        }
        let (first, second) = (Side { volume: a, zero: [0; 3] }, Side { volume: b, zero: self.anchor });
        let search = Search { blocks, limits, known: &[] };
        let mut buried = false;
        let (guests, own) = self.corners.split_at(self.guests as usize);
        if !guests.is_empty() {
            let back = Frame::WORLD.seen_from(now);
            if !search.sifted(guests, &self.names, &first, &back, true, &mut buried, out) {
                return false;
            }
            out.iter_mut().for_each(|touch| touch.turn_over(now));
        }
        if !own.is_empty() && !search.sifted(own, &self.names[guests.len()..], &second, now, false, &mut buried, out) || !self.crossed(now, limits, &mut bin.starts, out) {
            return false;
        }
        if buried && !out.iter().any(|t| t.gap < SKIN) {
            return false;
        }
        arrange(out);
        squeeze(out);
        true
    }

    /// Скрестившиеся рёбра. `false` — какие-то вошли друг в друга.
    fn crossed(&self, now: &Frame, limits: &Limits, starts: &mut Vec<Point>, out: &mut Vec<Touch>) -> bool {
        starts.clear();
        starts.extend(self.edges.iter().map(|edge| now.point_units(edge.local)));
        let m = &now.axes.m;
        let names = &self.names[self.corners.len()..];
        // пределы зазора вчерне, в 2⁻²⁰ блока и с запасом на округления
        let (least, most) = (-(limits.depth >> ROUGH) - 16, (limits.margin >> ROUGH) + 16);
        let mut from = 0;
        let mut last: Option<(usize, usize, Option<Flat>)> = None;
        for turn in &self.turns {
            let (mine, axis, sign, to) = turn.parts();
            let pairs = from..to;
            from = to;
            let ((u, v), (ua, va)) = (others(axis), others(mine));
            // Нормаль, не приведённая к единице, короче настоящей. Поэтому тот, кто не проходит с ней, не пройдёт и с настоящей, а обходится она
            // без корня и деления. Настоящая понадобится, только если кто-то пройдёт.
            let way = [m[v][mine] as i64, -(m[u][mine] as i64)].map(|c| if sign { -c } else { c });
            let into = |i: usize| -round_shift(m[u][i] as i64 * way[0] + m[v][i] as i64 * way[1], ROT);
            let (theirs, ours) = (wedge(way[0], way[1], TURNED + 8), wedge(into(ua), into(va), TURNED + 8));
            let mut exact: Option<Option<(Partner, u8)>> = None;
            for n in pairs {
                let pair = &self.pairs[n];
                let (kind, number) = (pair.kind(), pair.mine());
                let edge = &self.edges[number];
                if theirs >> kind & 1 == 0 || ours >> (edge.kind & 3) & 1 == 0 {
                    continue;
                }
                let (start, other) = (&starts[number], pair.start.map(from_units));
                let rough = (way[0] * ((start[u] - other[u]) >> ROUGH) + way[1] * ((start[v] - other[v]) >> ROUGH)) >> ROT;
                if rough > most || rough < least {
                    continue;
                }
                let found = exact.get_or_insert_with(|| {
                    let flat = match last {
                        Some((known, along, flat)) if (known, along) == (mine, axis) => flat,
                        _ => Partner::flat(now, mine, axis),
                    };
                    last = Some((mine, axis, flat));
                    flat.and_then(|flat| Partner::new(now, mine, axis, sign, flat))
                });
                let Some((partner, kinds)) = found else {
                    break;
                };
                if partner.kinds >> kind & 1 == 0 || *kinds >> (edge.kind & 3) & 1 == 0 {
                    continue;
                }
                let inward = now.axes.apply_units(inward(edge.kind as usize));
                let mine = Mine {
                    kind: edge.kind as usize,
                    local: edge.local,
                    start: *start,
                    own: [start[0] + inward[0], start[1] + inward[1], start[2] + inward[2]],
                    along: [m[0][mine] as i64, m[1][mine] as i64, m[2][mine] as i64],
                    length: from_units(edge.length as i32),
                    block: names[number].block,
                };
                let Some(crossing) = limits.crossing(partner, &mine, &other, kind, from_units(pair.length())) else {
                    continue;
                };
                if crossing.gap < -SKIN && crossing.gap < -hidden(partner, &mine, crossing.skin) {
                    return false;
                }
                let name = &names[self.edges.len() + n];
                out.push(crossing.touch(partner, &mine, axis * 4 + kind, [names[number].line, name.line], name.block));
            }
        }
        true
    }
}

impl Search<'_> {
    /// Собранные углы о грани чужого тела. `false` — какой-то вошёл глубже кожи: чьё это касание, решает память.
    #[allow(clippy::too_many_arguments)]
    fn sifted(&self, corners: &[Corner], names: &[Name], onto: &Side, now: &Frame, swapped: bool, buried: &mut bool, out: &mut Vec<Touch>) -> bool {
        let kinds = solids(now, TURNED);
        for (corner, name) in corners.iter().zip(names) {
            let solid = corner.solid();
            let mut faces = corner.faces() & kinds.iter().enumerate().fold(0, |bits, (face, kinds)| bits | (*kinds as u32 >> solid & 1) << face);
            if faces == 0 {
                continue;
            }
            let p = now.point_units(corner.local);
            let inward = now.axes.apply_units(inset(solid));
            let own = [p[0] + inward[0], p[1] + inward[1], p[2] + inward[2]];
            let (known, mut deep) = (out.len(), false);
            while faces != 0 {
                let face = faces.trailing_zeros() as usize;
                faces &= faces - 1;
                let (axis, up) = (face >> 1, face & 1 == 1);
                let way = corner.surface(onto, &own, axis, up, p[axis], self.limits).unwrap_or_else(|| self.surface(onto, own, axis, up, p[axis]));
                let surface = match way {
                    Way::Out(surface) => surface,
                    far => {
                        deep |= matches!(far, Way::Deep);
                        continue;
                    }
                };
                let kind = (solid as u16) << 4 | (face as u16) << 1 | swapped as u16;
                let touch = surface.touch(&p, kind, name.line, onto, name.block);
                let at = from_units(surface.at);
                if touch.gap < -SKIN && if up { own[axis] < at } else { own[axis] > at } {
                    return false;
                }
                out.push(touch);
            }
            *buried |= deep && out.len() == known;
        }
        true
    }
}

impl Corner {
    /// То же, что [`Search::surface`], там, где вокруг лишь целые блоки и пустота. `None` — надо смотреть подробно.
    #[inline]
    fn surface(&self, onto: &Side, own: &Point, axis: usize, up: bool, at: i64, limits: &Limits) -> Option<Way> {
        let (u, v) = others(axis);
        let place = |i: usize, c: i64| (block(c) - self.cell[i] + 1) as u32;
        let (in_u, in_v, here) = (place(u, own[u]), place(v, own[v]), place(axis, at));
        if in_u > 2 || in_v > 2 || here > 2 {
            return None;
        }
        let line = in_u * STEP[u] + in_v * STEP[v];
        let bit = |rows: u32, c: u32| rows >> (line + c * STEP[axis]) & 1 == 1;
        if bit(self.odd, here) {
            return None;
        }
        let inside = bit(self.full, here);
        let nothing = if inside { Way::Deep } else { Way::Far };
        let climb = up == inside;
        let spot = (at >> UNIT_SHIFT) as i32;
        let cell = spot >> UNIT_BITS;
        // в своей клетке поверхности нет: она вся занята или вся пуста
        let (next, start) = if climb { (cell + 1, 0) } else { (cell - 1, UNITS - 1) };
        let limit = (if inside { limits.depth } else { limits.margin } >> UNIT_SHIFT) as i32;
        if (next * UNITS + start - spot).abs() > limit + 1 {
            return Some(nothing);
        }
        let there = if climb { here + 1 } else { here.wrapping_sub(1) };
        if there > 2 || limit >= UNITS || bit(self.odd, there) {
            return None;
        }
        if bit(self.full, there) == inside {
            return Some(nothing);
        }
        let edge = if climb { next } else { next + 1 } * UNITS;
        let gap = if up { at - from_units(edge) } else { from_units(edge) - at };
        if gap > limits.margin {
            return Some(Way::Far);
        }
        if gap < -limits.depth {
            return Some(Way::Deep);
        }
        let mut owner = [0; 3];
        owner[u] = block(own[u]) + onto.zero[u];
        owner[v] = block(own[v]) + onto.zero[v];
        owner[axis] = if inside { cell } else { next } + onto.zero[axis];
        Some(Way::Out(Surface { at: edge, owner }))
    }
}

/// С чем способны скреститься рёбра первого тела вдоль одной его оси: ось второго тела и сторона, с которой на неё смотрят.
#[derive(Clone, Copy)]
struct Chance {
    axis: usize,
    /// Виды рёбер первого тела и второго.
    mine: u8,
    theirs: u8,
    /// Насколько точка первого ребра может отстоять от точки второго.
    low: Point,
    high: Point,
    /// Нормаль и пределы зазора вдоль неё; `None` — нормаль может быть любой.
    normal: Option<([i64; 2], [i64; 2])>,
}

impl Chance {
    /// Собирает рёбра второго тела рядом с ребром `mine`, которое начинается в `start`. Отвечает, нашлось ли хоть одно.
    fn meet(&self, b: &Side, start: &Point, mine: &Space, number: u32, out: &mut Vec<(Cross, Name)>) -> bool {
        let near = Space { low: [0, 1, 2].map(|i| mine.low[i] - self.high[i]), high: [0, 1, 2].map(|i| mine.high[i] - self.low[i]) };
        let known = out.len();
        // ребро лежит на границе своей клетки, а у высокой формы — и за ней
        let wider = b.volume.has_large() as i32;
        let from = [0, 1, 2].map(|i| block(near.low[i] - 1) + b.zero[i] - wider);
        let to = [0, 1, 2].map(|i| block(near.high[i]) + b.zero[i] + wider);
        for sy in from[1] >> 4..=to[1] >> 4 {
            for sz in from[2] >> 4..=to[2] >> 4 {
                for sx in from[0] >> 4..=to[0] >> 4 {
                    let Some(entry) = b.volume.find([sx, sy, sz]).map(|index| &b.volume.entries()[index]) else {
                        continue;
                    };
                    let Some(features) = &entry.features else {
                        continue;
                    };
                    let mut kinds = self.theirs;
                    while kinds != 0 {
                        let kind = kinds.trailing_zeros() as usize;
                        kinds &= kinds - 1;
                        let list = &features.edges[self.axis * 4 + kind];
                        if features.longest <= SHORT {
                            list.iter().for_each(|edge| self.take(b, entry, kind, edge, start, &near, number, out));
                            continue;
                        }
                        let cells = &features.edge_cells[self.axis * 4 + kind];
                        let [x, y, z] = [(0, sx), (1, sy), (2, sz)].map(|(i, s)| ((from[i] - s * 16).max(0), (to[i] - s * 16).min(15)));
                        let mask = (((1u32 << (x.1 - x.0 + 1)) - 1) << x.0) as u16;
                        for row_y in y.0..=y.1 {
                            for row_z in z.0..=z.1 {
                                let row = (row_y << 4 | row_z) as usize;
                                let mut bits = cells[row] & mask;
                                while bits != 0 {
                                    let number_b = (row << 4) as u16 | bits.trailing_zeros() as u16;
                                    bits &= bits - 1;
                                    for edge in list[first_of(list, number_b)..].iter().take_while(|e| e.cell == number_b) {
                                        self.take(b, entry, kind, edge, start, &near, number, out);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        out.len() > known
    }

    #[allow(clippy::too_many_arguments)]
    #[inline]
    fn take(&self, b: &Side, entry: &Entry, kind: usize, edge: &EdgeAt, start: &Point, near: &Space, number: u32, out: &mut Vec<(Cross, Name)>) {
        let origin = b.units(entry.at);
        let local = [0, 1, 2].map(|i| origin[i] + edge.at[i] as i32);
        let other = local.map(from_units);
        let length = from_units(edge.length as i32);
        let mut end = other;
        end[self.axis] += length;
        if !near.meets(&other, &end) {
            return;
        }
        let (u, v) = others(self.axis);
        if let Some((normal, [least, most])) = self.normal {
            let gap = gap_along(normal, start[u] - other[u], start[v] - other[v]);
            if gap < least || gap > most {
                return;
            }
        }
        let cross = Cross { start: local, tag: number << (LONG + 2) | (kind as u32) << LONG | edge.length as u32 };
        out.push((cross, Name { line: line_of(b, local, [u, v, 3]), block: block_of(entry.at, edge.cell) }));
    }
}

/// Издания секций тела в этой коробке; 0 — секции нет.
fn parts<'a>(volume: &'a Volume, [low, high]: &[[i32; 3]; 2]) -> impl Iterator<Item = u64> + 'a {
    let ([x, y, z], [to_x, to_y, to_z]) = (*low, *high);
    let places = (y..=to_y).flat_map(move |y| (z..=to_z).flat_map(move |z| (x..=to_x).map(move |x| [x, y, z])));
    places.map(|at| volume.find(at).map_or(0, |index| volume.entries()[index].edition))
}

/// Клетки 3×3×3 вокруг `cell`: целые блоки и те, на которые надо смотреть подробно.
fn around(onto: &Side, cell: [i32; 3]) -> (u32, u32) {
    let at = [0, 1, 2].map(|i| cell[i] + onto.zero[i]);
    let (low, high) = (at.map(|c| c - 1), at.map(|c| c + 1));
    let (mut full, mut odd) = (0, 0);
    for sy in low[1] >> 4..=high[1] >> 4 {
        for sz in low[2] >> 4..=high[2] >> 4 {
            for sx in low[0] >> 4..=high[0] >> 4 {
                let entry = onto.volume.find([sx, sy, sz]).map(|index| &onto.volume.entries()[index]);
                // высокая форма достаёт сюда и из соседней клетки
                let large = entry.map_or(onto.volume.has_large(), |entry| entry.large_near > 0);
                if entry.is_none() && !large {
                    continue;
                }
                let (from_x, to_x) = (low[0].max(sx * 16), high[0].min(sx * 16 + 15));
                let mask = (1u32 << (to_x - from_x + 1)) - 1;
                for y in low[1].max(sy * 16)..=high[1].min(sy * 16 + 15) {
                    for z in low[2].max(sz * 16)..=high[2].min(sz * 16 + 15) {
                        let row = ((y & 15) << 4 | z & 15) as usize;
                        let (whole, part) = entry.map_or((0, 0), |entry| (entry.section.full[row] as u32 >> (from_x & 15) & mask, entry.section.partial[row] as u32 >> (from_x & 15) & mask));
                        let place = (y - low[1]) as u32 * STEP[1] + (z - low[2]) as u32 * STEP[2] + (from_x - low[0]) as u32;
                        full |= whole << place;
                        odd |= if large { mask & !whole } else { part } << place;
                    }
                }
            }
        }
    }
    (full, odd)
}

#[cfg(test)]
mod tests;
