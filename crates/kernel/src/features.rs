//! Острые углы и рёбра секции с учётом соседей.
//!
//! Блоки, стоящие вплотную, — одно тело: внутренних швов нет, и зацепиться за них нельзя. У плоского днища 30×30
//! остаются 4 угла и рёбра по краю, сколько бы блоков в нём ни было.
//!
//! Целые блоки разбираются сдвигами строк по 16 клеток: угол, у которого рядом есть другой целый блок, закрыт. Подробно
//! проверяется только то, что осталось рядом с неполными блоками. Ответ обязан совпасть с определением: это проверяет тест.
//!
//! У липких блоков считаются ещё и точки открытых граней: липнет площадь, а не углы.

use crate::fixed::{from_units, BLOCK, UNITS};
use crate::section::{cell, Blocks, Rows, ROWS};
use crate::shape::{others, quarters, Column, CUBE, EMPTY};
use crate::volume::Hood;

/// Острый угол: место в единицах формы от угла секции и блок, которому он принадлежит.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct CornerAt {
    pub at: [i16; 3],
    pub cell: u16,
}

/// Острое ребро: начало, длина вдоль своей оси и блок.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct EdgeAt {
    pub at: [i16; 3],
    pub length: i16,
    pub cell: u16,
}

/// Точка липкой грани. Держит кусок грани вокруг себя.
#[derive(Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Debug)]
pub struct PadAt {
    /// Куда смотрит грань: `ось * 2`, плюс 1 — в сторону роста.
    pub face: u8,
    /// Заплата: точки одной заплаты дают одно касание. Её место на грани и слой клеток, где она лежит.
    pub patch: u16,
    pub at: [i16; 3],
    pub cell: u16,
    /// Площадь куска в квадратных единицах формы.
    pub area: u32,
}

/// Дальше этого от края клетки липкая грань уже не край блока, а часть его формы, и видно её там, где она есть.
pub const FILM: i64 = BLOCK >> 3;

impl PadAt {
    /// Сколько от точки до края своей клетки. Мёд и грязь у́же и ниже клетки, а видны до самого края.
    pub fn film(&self) -> i64 {
        let inside = self.at[self.face as usize >> 1] as i32 & (UNITS - 1);
        let film = from_units(if self.face & 1 == 1 { -inside & (UNITS - 1) } else { inside });
        if film <= FILM { film } else { 0 }
    }
}

/// Открытых липких граней в одну сторону, при которых каждую ещё стоит смотреть подробно: 4×4 точки и заплаты в полблока.
const FINE: usize = 16;
/// То же для 2×2 точек и заплат в блок. Если граней больше — по точке на блок, заплаты в 2×2 блока.
const PLAIN: usize = 64;

#[derive(Clone)]
pub struct Features {
    /// По стороне, где лежит тело (`Corner::solid`). Клетки по возрастанию.
    pub corners: [Vec<CornerAt>; 8],
    /// По оси и стороне: `ось * 4 + Edge::solid`. Клетки по возрастанию.
    pub edges: [Vec<EdgeAt>; 12],
    /// Клетки, у которых есть ребро этого вида: поиск рёбер рядом с чужим ребром идёт по битам.
    pub edge_cells: [Rows; 12],
    /// Клетки, у которых есть хоть какое-то ребро: таких строк мало, и остальные поиск проходит не глядя.
    pub edge_any: Rows,
    /// Сколько рёбер в самом длинном из списков.
    pub longest: usize,
    /// Точки липких граней; точки одной заплаты стоят рядом.
    pub pads: Vec<PadAt>,
}

/// Строки клеток с каймой в одну клетку вокруг секции: `[y + 1][z + 1]`, бит `x + 1`.
type Padded = [[u32; 18]; 18];

/// Секция с соседями и то, что рядом с каждой её клеткой.
struct Around<'a> {
    hood: &'a Hood<'a>,
    blocks: &'a Blocks,
    full: Padded,
    /// Рядом есть неполный блок: целым блоком дело не решается.
    mixed: Rows,
    /// Досюда может доставать форма, выходящая за свою клетку.
    large: Rows,
}

impl Features {
    fn empty() -> Features {
        Features { corners: Default::default(), edges: Default::default(), edge_cells: [[0; ROWS]; 12], edge_any: [0; ROWS], longest: 0, pads: Vec::new() }
    }

    pub fn find(hood: &Hood, blocks: &Blocks) -> Features {
        let mut found = Features::empty();
        let Some(center) = hood.section(0, 0, 0) else {
            return found;
        };
        let large = if hood.any_large() { near_large(hood) } else { [0; ROWS] };
        let mut mixed = near(&padded(hood, false));
        for i in 0..ROWS {
            mixed[i] |= large[i];
        }
        let around = Around { hood, blocks, full: padded(hood, true), mixed, large };
        let mut cuts = Vec::new();
        found.cube_corners(&around, &center.full);
        for axis in 0..3 {
            found.cube_edges(&around, &center.full, axis, &mut cuts);
        }
        let mut any_partial = false;
        for row in 0..ROWS {
            let mut bits = center.partial[row];
            any_partial |= bits != 0;
            while bits != 0 {
                let x = bits.trailing_zeros() as i32;
                bits &= bits - 1;
                found.partial_block(&around, [x, row as i32 >> 4, row as i32 & 15], &mut cuts);
            }
        }
        if any_partial {
            for list in &mut found.corners {
                list.sort_by_key(|c| c.cell);
            }
            for list in &mut found.edges {
                list.sort_by_key(|e| e.cell);
            }
        }
        for kind in 0..12 {
            found.longest = found.longest.max(found.edges[kind].len());
            for i in 0..found.edges[kind].len() {
                let at = found.edges[kind][i].cell;
                found.edge_cells[kind][at as usize >> 4] |= 1 << (at & 15);
                found.edge_any[at as usize >> 4] |= 1 << (at & 15);
            }
        }
        if !center.sticky.is_empty() {
            for face in 0..6 {
                found.sticky_faces(hood, blocks, &center.sticky, face);
            }
            found.pads.sort_unstable();
        }
        found
    }

    /// Точки открытых граней липких блоков, которые смотрят в сторону `face`.
    fn sticky_faces(&mut self, hood: &Hood, blocks: &Blocks, sticky: &[u16], face: u8) {
        let (axis, up) = (face as usize >> 1, face & 1 == 1);
        let (u, v) = others(axis);
        let place = |cell: u16| [(cell & 15) as i32, (cell >> 8) as i32, (cell >> 4 & 15) as i32];
        let next = |cell: u16| {
            let mut at = place(cell);
            at[axis] += if up { 1 } else { -1 };
            hood.shape(at, blocks)
        };
        let open: Vec<u16> = sticky.iter().copied().filter(|&cell| next(cell) != CUBE).collect();
        // точек на блок вдоль стороны и сторона заплаты в половинах блока
        let (points, patch) = if open.len() <= FINE { (4, 1) } else if open.len() <= PLAIN { (2, 2) } else { (1, 4) };
        for cell in open {
            let at = place(cell);
            let shape = blocks.shape(hood.shape(at, blocks));
            let beside = blocks.shape(next(cell));
            let mut heights = [None; 16];
            for (i, height) in heights.iter_mut().enumerate().take(points * points) {
                let line = |k: usize| from_units((2 * k as i32 + 1) * UNITS / (2 * points as i32));
                let (along_u, along_v) = (line(i % points), line(i / points));
                let mut column: Column = [0; 4];
                shape.fill(axis, along_u, along_v, 0, &mut column);
                *height = outer(&column, up).map(|height| {
                    let mut cover: Column = [0; 4];
                    beside.fill(axis, along_u, along_v, 0, &mut cover);
                    let shut = if up { height == UNITS && cover[0] & 1 == 1 } else { height == 0 && cover[3] >> 63 == 1 };
                    (height, shut)
                });
            }
            let count = heights.iter().flatten().count() as u32;
            for (i, height) in heights.iter().enumerate() {
                let Some((height, false)) = *height else { continue };
                let (iu, iv) = ((i % points) as i32, (i / points) as i32);
                let mut inner = [0; 3];
                inner[axis] = height;
                inner[u] = (2 * iu + 1) * UNITS / (2 * points as i32);
                inner[v] = (2 * iv + 1) * UNITS / (2 * points as i32);
                let half = |cell: i32, i: i32| (cell * 2 + i * 2 / points as i32) / patch * patch;
                self.pads.push(PadAt {
                    face,
                    patch: (at[axis] << 10 | half(at[u], iu) << 5 | half(at[v], iv)) as u16,
                    at: [0, 1, 2].map(|k| (at[k] * UNITS + inner[k]) as i16),
                    cell,
                    area: shape.shadow[axis] / count,
                });
            }
        }
    }

    fn cube_corners(&mut self, around: &Around, cubes: &Rows) {
        for solid in 0..8usize {
            let out = [outward(solid & 1), outward(solid >> 1 & 1), outward(solid >> 2)];
            for row in 0..ROWS {
                if cubes[row] == 0 {
                    continue;
                }
                let (y, z) = (row as i32 >> 4, row as i32 & 15);
                // семь клеток вокруг точки, кроме своей
                let beside = line(&around.full, y, z);
                let above = line(&around.full, y + out[1], z);
                let ahead = line(&around.full, y, z + out[2]);
                let across = line(&around.full, y + out[1], z + out[2]);
                let taken = above | ahead | across | toward(beside | above | ahead | across, out[0]);
                let mut bits = cubes[row] & !((taken >> 1) as u16);
                while bits != 0 {
                    let x = bits.trailing_zeros() as i32;
                    bits &= bits - 1;
                    let at = [low_side(x, solid & 1), low_side(y, solid >> 1 & 1), low_side(z, solid >> 2)];
                    if around.mixed[row] >> x & 1 == 0 || around.corner_is_sharp(at, solid as u8, around.large[row] >> x & 1 == 1) {
                        self.corners[solid].push(CornerAt { at: at.map(|c| c as i16), cell: cell(x as usize, y as usize, z as usize) as u16 });
                    }
                }
            }
        }
    }

    fn cube_edges(&mut self, around: &Around, cubes: &Rows, axis: usize, cuts: &mut Vec<i32>) {
        let (u, v) = others(axis);
        for solid in 0..4usize {
            let mut du = [0i32; 3];
            let mut dv = [0i32; 3];
            du[u] = outward(solid & 1);
            dv[v] = outward(solid >> 1);
            for row in 0..ROWS {
                if cubes[row] == 0 {
                    continue;
                }
                let (y, z) = (row as i32 >> 4, row as i32 & 15);
                let taken = toward(line(&around.full, y + du[1], z + du[2]), du[0])
                    | toward(line(&around.full, y + dv[1], z + dv[2]), dv[0])
                    | toward(line(&around.full, y + du[1] + dv[1], z + du[2] + dv[2]), du[0] + dv[0]);
                let mut bits = cubes[row] & !((taken >> 1) as u16);
                while bits != 0 {
                    let x = bits.trailing_zeros() as i32;
                    bits &= bits - 1;
                    let place = [x, y, z];
                    let mut at = [0i32; 3];
                    at[axis] = place[axis] * UNITS;
                    at[u] = low_side(place[u], solid & 1);
                    at[v] = low_side(place[v], solid >> 1);
                    let number = cell(x as usize, y as usize, z as usize) as u16;
                    if around.mixed[row] >> x & 1 == 0 {
                        self.edges[axis * 4 + solid].push(EdgeAt { at: at.map(|c| c as i16), length: UNITS as i16, cell: number });
                    } else {
                        self.open_edge(around, place, axis, solid as u8, at, UNITS, cuts);
                    }
                }
            }
        }
    }

    /// Углы и рёбра неполного блока, которые не закрыли соседи.
    fn partial_block(&mut self, around: &Around, place: [i32; 3], cuts: &mut Vec<i32>) {
        let shape = around.blocks.shape(around.hood.shape(place, around.blocks));
        let number = cell(place[0] as usize, place[1] as usize, place[2] as usize) as u16;
        let large = around.large[number as usize >> 4] >> (number & 15) & 1 == 1;
        for corner in &shape.corners {
            let at = [0, 1, 2].map(|i| place[i] * UNITS + corner.at[i] as i32);
            if around.corner_is_sharp(at, corner.solid, large) {
                self.corners[corner.solid as usize].push(CornerAt { at: at.map(|c| c as i16), cell: number });
            }
        }
        for edge in &shape.edges {
            let at = [0, 1, 2].map(|i| place[i] * UNITS + edge.at[i] as i32);
            self.open_edge(around, place, edge.axis as usize, edge.solid, at, edge.length as i32, cuts);
        }
    }

    /// Части ребра одного блока, которые не закрыли соседи.
    fn open_edge(&mut self, around: &Around, place: [i32; 3], axis: usize, solid: u8, at: [i32; 3], length: i32, cuts: &mut Vec<i32>) {
        let (u, v) = others(axis);
        let number = cell(place[0] as usize, place[1] as usize, place[2] as usize) as u16;
        let large = around.large[number as usize >> 4] >> (number & 15) & 1 == 1;
        let list = &mut self.edges[axis * 4 + solid as usize];
        if !large {
            match around.beside_edge(place, axis, at) {
                Beside::Hidden => return,
                Beside::Nothing => {
                    list.push(EdgeAt { at: at.map(|c| c as i16), length: length as i16, cell: number });
                    return;
                }
                Beside::Something => {}
            }
        }
        let end = at[axis] + length;
        cuts_along(around.hood, around.blocks, large, axis, at, end, cuts);
        let mut open: Option<i32> = None;
        for i in 0..cuts.len() - 1 {
            let mut middle = [at[0] * 2, at[1] * 2, at[2] * 2];
            middle[axis] = cuts[i] + cuts[i + 1];
            let sharp = quarters(octants(around.hood, around.blocks, large, middle), axis) == 1 << solid;
            if sharp && open.is_none() {
                open = Some(cuts[i]);
            }
            if let Some(from) = open {
                if !sharp || i + 2 == cuts.len() {
                    let to = if sharp { cuts[i + 1] } else { cuts[i] };
                    let mut start = [0i16; 3];
                    start[axis] = from as i16;
                    start[u] = at[u] as i16;
                    start[v] = at[v] as i16;
                    list.push(EdgeAt { at: start, length: (to - from) as i16, cell: number });
                    open = None;
                }
            }
        }
    }
}

/// Где прямая выходит из блока наружу: место от нижней стороны клетки. `None` — блока на ней нет.
fn outer(column: &Column, up: bool) -> Option<i32> {
    if up {
        (0..4).rev().find(|&w| column[w] != 0).map(|w| w as i32 * 64 + 64 - column[w].leading_zeros() as i32)
    } else {
        (0..4).find(|&w| column[w] != 0).map(|w| w as i32 * 64 + column[w].trailing_zeros() as i32)
    }
}

/// Что стоит вплотную к ребру.
enum Beside {
    Nothing,
    /// Целый блок: ребро закрыто по всей длине.
    Hidden,
    /// Неполный блок: смотреть по частям.
    Something,
}

impl Around<'_> {
    fn corner_is_sharp(&self, at: [i32; 3], solid: u8, large: bool) -> bool {
        let half = at.map(|c| c * 2);
        if large {
            return octants(self.hood, self.blocks, true, half) == 1 << solid;
        }
        // каждая восьмушка — в одной клетке; чужая занятая восьмушка сразу решает дело
        for octant in 0..8usize {
            if octant == solid as usize {
                continue;
            }
            let place = [0, 1, 2].map(|i| (at[i] - 1 + (octant as i32 >> i & 1)).div_euclid(UNITS));
            let shape = self.hood.shape(place, self.blocks);
            if shape == CUBE {
                return false;
            }
            if shape != EMPTY {
                let inside = [0, 1, 2].map(|i| half[i] - place[i] * 2 * UNITS);
                if self.blocks.shape(shape).octants(inside) >> octant & 1 == 1 {
                    return false;
                }
            }
        }
        true
    }

    /// Клетки, которых ребро касается сбоку. Ребро лежит в пределах своей клетки.
    fn beside_edge(&self, place: [i32; 3], axis: usize, at: [i32; 3]) -> Beside {
        let (u, v) = others(axis);
        let mut found = Beside::Nothing;
        for side in 0..4 {
            let mut near = place;
            near[u] = (at[u] - 1 + (side & 1)).div_euclid(UNITS);
            near[v] = (at[v] - 1 + (side >> 1)).div_euclid(UNITS);
            if near == place {
                continue;
            }
            match self.hood.shape(near, self.blocks) {
                EMPTY => {}
                CUBE => return Beside::Hidden,
                _ => found = Beside::Something,
            }
        }
        found
    }
}

/// Направление наружу по оси: тело в сторону роста (1) — наружу к началу.
#[inline]
fn outward(solid_bit: usize) -> i32 {
    1 - 2 * solid_bit as i32
}

/// Сторона клетки, на которой лежит точка: тело в сторону роста — точка на нижней стороне.
#[inline]
fn low_side(place: i32, solid_bit: usize) -> i32 {
    (place + 1 - solid_bit as i32) * UNITS
}

#[inline]
fn line(rows: &Padded, y: i32, z: i32) -> u32 {
    rows[(y + 1) as usize][(z + 1) as usize]
}

/// Ставит клетку `x + step` на место клетки `x`.
#[inline]
fn toward(row: u32, step: i32) -> u32 {
    if step > 0 {
        row >> 1
    } else if step < 0 {
        row << 1
    } else {
        row
    }
}

fn padded(hood: &Hood, full: bool) -> Padded {
    let mut out = [[0u32; 18]; 18];
    for y in -1..=16i32 {
        for z in -1..=16i32 {
            let row = ((y & 15) << 4 | (z & 15)) as usize;
            let take = |x: i32| match hood.section(x, y >> 4, z >> 4) {
                Some(s) => (if full { s.full[row] } else { s.partial[row] }) as u32,
                None => 0,
            };
            out[(y + 1) as usize][(z + 1) as usize] = take(0) << 1 | take(-1) >> 15 | (take(1) & 1) << 17;
        }
    }
    out
}

/// Клетки, у которых среди 26 соседей или в них самих есть отмеченная.
fn near(rows: &Padded) -> Rows {
    let mut out = [0u16; ROWS];
    for y in 0..16i32 {
        for z in 0..16i32 {
            let mut near = 0;
            for dy in -1..=1 {
                for dz in -1..=1 {
                    near |= line(rows, y + dy, z + dz);
                }
            }
            out[(y << 4 | z) as usize] = ((near | near << 1 | near >> 1) >> 1) as u16;
        }
    }
    out
}

/// Клетки не дальше двух от формы, выходящей за свою клетку.
fn near_large(hood: &Hood) -> Rows {
    let mut out = [0u16; ROWS];
    for i in 0..27i32 {
        let offset = [i % 3 - 1, i / 9 - 1, i / 3 % 3 - 1];
        let Some(section) = hood.section(offset[0], offset[1], offset[2]) else {
            continue;
        };
        for &at in &section.large {
            let place = [(at & 15) as i32 + offset[0] * 16, (at >> 8) as i32 + offset[1] * 16, (at >> 4 & 15) as i32 + offset[2] * 16];
            for y in (place[1] - 2).max(0)..=(place[1] + 2).min(15) {
                for z in (place[2] - 2).max(0)..=(place[2] + 2).min(15) {
                    for x in (place[0] - 2).max(0)..=(place[0] + 2).min(15) {
                        out[(y << 4 | z) as usize] |= 1 << x;
                    }
                }
            }
        }
    }
    out
}

/// Занятые восьмушки вокруг точки с учётом всех блоков, которые до неё достают. Точка — в половинах единицы формы.
pub fn octants(hood: &Hood, blocks: &Blocks, any_large: bool, half: [i32; 3]) -> u8 {
    let side = 2 * UNITS;
    let reach = any_large as i32;
    let low = half.map(|c| (c - 1).div_euclid(side));
    let high = half.map(|c| c.div_euclid(side));
    let mut found = 0;
    for y in low[1] - reach..=high[1] + reach {
        for z in low[2] - reach..=high[2] + reach {
            for x in low[0] - reach..=high[0] + reach {
                let shape = blocks.shape(hood.shape([x, y, z], blocks));
                let touches = x >= low[0] && x <= high[0] && y >= low[1] && y <= high[1] && z >= low[2] && z <= high[2];
                if touches || shape.large {
                    found |= shape.octants([half[0] - x * side, half[1] - y * side, half[2] - z * side]);
                }
            }
        }
    }
    found
}

/// Точки ребра, где вокруг него может что-то смениться: границы ячеек всех форм рядом. По возрастанию, с концами.
fn cuts_along(hood: &Hood, blocks: &Blocks, any_large: bool, axis: usize, start: [i32; 3], end: i32, cuts: &mut Vec<i32>) {
    let reach = any_large as i32;
    let mut low = [0i32; 3];
    let mut high = [0i32; 3];
    for a in 0..3 {
        low[a] = (start[a] - (a != axis) as i32).div_euclid(UNITS) - reach;
        high[a] = if a == axis { (end - 1).div_euclid(UNITS) } else { start[a].div_euclid(UNITS) } + reach;
    }
    cuts.clear();
    cuts.push(start[axis]);
    cuts.push(end);
    for y in low[1]..=high[1] {
        for z in low[2]..=high[2] {
            for x in low[0]..=high[0] {
                let place = [x, y, z];
                for &plane in blocks.shape(hood.shape(place, blocks)).planes(axis) {
                    let cut = place[axis] * UNITS + plane as i32;
                    if cut > start[axis] && cut < end {
                        cuts.push(cut);
                    }
                }
            }
        }
    }
    cuts.sort();
    cuts.dedup();
}

#[cfg(test)]
pub mod tests {
    use super::*;
    use crate::check::Random;
    use crate::section::tests::{blocks, FENCE, HONEY, RESIN, SLAB, STAIRS, STONE};
    use crate::volume::tests::body;
    use crate::volume::Volume;

    fn found(volume: &mut Volume, blocks: &Blocks) -> (usize, usize) {
        let mut total = (0, 0);
        for i in 0..volume.len() {
            volume.prepare(i, blocks);
            let f = volume.entries()[i].features.as_ref().unwrap();
            total.0 += f.corners.iter().map(Vec::len).sum::<usize>();
            total.1 += f.edges.iter().map(Vec::len).sum::<usize>();
        }
        total
    }

    fn plate(from: [i32; 3], to: [i32; 3], state: u32) -> Vec<([i32; 3], u32)> {
        let mut cells = Vec::new();
        for y in from[1]..to[1] {
            for z in from[2]..to[2] {
                for x in from[0]..to[0] {
                    cells.push(([x, y, z], state));
                }
            }
        }
        cells
    }

    #[test]
    fn plate_of_900_blocks_has_eight_corners() {
        let b = blocks();
        let mut v = body(&plate([-7, 0, 3], [23, 1, 33], STONE), &b);
        assert!(v.len() > 4, "плита лежит на нескольких секциях");
        let (corners, edges) = found(&mut v, &b);
        assert_eq!(corners, 8, "четыре снизу и четыре сверху");
        assert_eq!(edges, 4 * 30 * 2 + 4, "по единице длины на ребро вокруг, внутри — ни одного");
    }

    #[test]
    fn slabs_in_a_row_have_no_seams() {
        let b = blocks();
        let mut v = body(&plate([0, 0, 0], [20, 1, 5], SLAB), &b);
        assert_eq!(found(&mut v, &b).0, 8);
        // полублок вровень с нижней половиной целого блока: снизу шва нет, сверху — ступень
        let mut step = body(&[([0, 0, 0], STONE), ([1, 0, 0], SLAB)], &b);
        assert_eq!(found(&mut step, &b).0, 4 + 4 + 2, "снизу 4, верх блока 4, дальний верх полублока 2");
    }

    #[test]
    fn block_on_a_fence_hides_its_top() {
        let b = blocks();
        let mut alone = body(&[([0, 0, 0], FENCE)], &b);
        let mut covered = body(&[([0, 0, 0], FENCE), ([0, 1, 0], STONE)], &b);
        let has_top = |v: &mut Volume| {
            v.prepare(0, &b);
            let f = v.entries()[0].features.as_ref().unwrap();
            f.corners.iter().flatten().any(|c| c.at[1] == 384 && c.cell == 0)
        };
        assert!(has_top(&mut alone), "верх забора на высоте 1,5");
        assert!(!has_top(&mut covered), "верх забора внутри блока над ним");
    }

    /// Все углы и рёбра секции по определению: вокруг каждого угла и каждого куска ребра каждой формы смотрим все
    /// восьмушки. Быстрых путей здесь нет намеренно.
    fn by_definition(hood: &Hood, blocks: &Blocks) -> Features {
        let mut found = Features::empty();
        let mut cuts = Vec::new();
        for i in 0..4096 {
            let place = [i & 15, i >> 8, i >> 4 & 15];
            let shape = blocks.shape(hood.shape(place, blocks));
            for corner in &shape.corners {
                let at = [0, 1, 2].map(|k| place[k] * UNITS + corner.at[k] as i32);
                if octants(hood, blocks, true, at.map(|c| c * 2)) == 1 << corner.solid {
                    found.corners[corner.solid as usize].push(CornerAt { at: at.map(|c| c as i16), cell: i as u16 });
                }
            }
            for edge in &shape.edges {
                let axis = edge.axis as usize;
                let at = [0, 1, 2].map(|k| place[k] * UNITS + edge.at[k] as i32);
                cuts_along(hood, blocks, true, axis, at, at[axis] + edge.length as i32, &mut cuts);
                let mut pieces: Vec<(i32, i32)> = Vec::new();
                for pair in cuts.windows(2) {
                    let mut middle = at.map(|c| c * 2);
                    middle[axis] = pair[0] + pair[1];
                    if quarters(octants(hood, blocks, true, middle), axis) == 1 << edge.solid {
                        match pieces.last_mut() {
                            Some(last) if last.1 == pair[0] => last.1 = pair[1],
                            _ => pieces.push((pair[0], pair[1])),
                        }
                    }
                }
                for (from, to) in pieces {
                    let mut start = at.map(|c| c as i16);
                    start[axis] = from as i16;
                    found.edges[axis * 4 + edge.solid as usize].push(EdgeAt { at: start, length: (to - from) as i16, cell: i as u16 });
                }
            }
        }
        found
    }

    #[test]
    fn fast_path_equals_the_definition() {
        let b = blocks();
        crate::check::in_parallel(60, |round| {
            let mut r = Random::new(1100 + round as u64);
            let density = [2, 15, 50, 85, 98][round % 5];
            let partial = [0, 0, 3, 30][round % 4];
            let mut cells = Vec::new();
            for x in -4..20 {
                for y in -4..20 {
                    for z in -4..20 {
                        if r.chance(density) {
                            let state = if r.chance(partial) { [SLAB, STAIRS, FENCE][r.range(0, 3) as usize] } else { STONE };
                            cells.push(([x, y, z], state));
                        }
                    }
                }
            }
            let v = body(&cells, &b);
            for entry in v.entries() {
                let hood = v.hood(entry.at);
                let (fast, slow) = (Features::find(&hood, &b), by_definition(&hood, &b));
                for kind in 0..8 {
                    assert_eq!(fast.corners[kind], slow.corners[kind], "углы {kind}, секция {:?}, раунд {round}", entry.at);
                }
                for kind in 0..12 {
                    assert_eq!(fast.edges[kind], slow.edges[kind], "рёбра {kind}, секция {:?}, раунд {round}", entry.at);
                    let bits: u32 = fast.edge_cells[kind].iter().map(|row| row.count_ones()).sum();
                    let mut cells: Vec<u16> = fast.edges[kind].iter().map(|e| e.cell).collect();
                    cells.dedup();
                    assert_eq!(bits as usize, cells.len());
                }
                assert!((0..ROWS).all(|row| fast.edge_any[row] == fast.edge_cells.iter().fold(0, |any, cells| any | cells[row])));
            }
        });
    }

    /// Точки липких граней по определению: грань и то, что её закрывает, ищутся перебором коробок.
    fn pads_by_definition(hood: &Hood, blocks: &Blocks) -> Vec<(u8, [i32; 3], u32)> {
        let inside = |cell: [i32; 3], at: [i32; 3]| {
            // `at` — в половинах единицы формы от угла секции
            let mut found = false;
            blocks.shape(hood.shape(cell, blocks)).for_each_box(|low, high| {
                // граница коробок — у той, что в сторону роста
                found |= (0..3).all(|k| (cell[k] * UNITS + low[k] as i32) * 2 <= at[k] && at[k] < (cell[k] * UNITS + high[k] as i32) * 2);
            });
            found
        };
        let sticky: Vec<[i32; 3]> = (0..4096).filter(|&i| hood.section(0, 0, 0).unwrap().is_sticky(i as usize)).map(|i| [i & 15, i >> 8, i >> 4 & 15]).collect();
        let mut found = Vec::new();
        for face in 0..6u8 {
            let (axis, step) = (face as usize >> 1, if face & 1 == 1 { 1 } else { -1 });
            let (u, v) = others(axis);
            let next = |mut cell: [i32; 3]| {
                cell[axis] += step;
                cell
            };
            let open: Vec<_> = sticky.iter().copied().filter(|&cell| hood.shape(next(cell), blocks) != CUBE).collect();
            let points = if open.len() <= FINE { 4 } else if open.len() <= PLAIN { 2 } else { 1 };
            for cell in open {
                // наружная сторона блока на прямой: первая занятая половинка, если идти снаружи
                let surface = |pu: i32, pv: i32| {
                    let mut at = [0; 3];
                    (at[u], at[v]) = ((cell[u] * UNITS) * 2 + pu, (cell[v] * UNITS) * 2 + pv);
                    let mut depths = 0..UNITS;
                    depths.find_map(|depth| {
                        let from_low = if step > 0 { UNITS - 1 - depth } else { depth };
                        at[axis] = (cell[axis] * UNITS + from_low) * 2 + 1;
                        inside(cell, at).then_some((at, from_low + (step > 0) as i32))
                    })
                };
                let whole = (0..256).filter(|i| surface(i % 16 * 32 + 16, i / 16 * 32 + 16).is_some()).count() as u32 * 256;
                let samples: Vec<_> = (0..points * points).map(|i| ((2 * (i % points) + 1) * UNITS / points, (2 * (i / points) + 1) * UNITS / points)).collect();
                let hit: Vec<_> = samples.iter().filter_map(|&(pu, pv)| surface(pu, pv)).collect();
                for (mut at, height) in hit.iter().copied() {
                    at[axis] = (cell[axis] * UNITS + height) * 2 + step;
                    if !inside(next(cell), at) {
                        at[axis] -= step;
                        found.push((face, at.map(|c| c / 2), whole / hit.len() as u32));
                    }
                }
            }
        }
        found.sort();
        found
    }

    #[test]
    fn sticky_faces_equal_the_definition() {
        let b = blocks();
        crate::check::in_parallel(40, |round| {
            let mut r = Random::new(2100 + round as u64);
            let sticky = [1, 6, 30, 90][round % 4];
            let mut cells = Vec::new();
            for x in -2..18 {
                for y in -2..18 {
                    for z in -2..18 {
                        if r.chance(sticky) {
                            cells.push(([x, y, z], [RESIN, HONEY][r.range(0, 2) as usize]));
                        } else if r.chance(40) {
                            cells.push(([x, y, z], [STONE, SLAB, STAIRS][r.range(0, 3) as usize]));
                        }
                    }
                }
            }
            let v = body(&cells, &b);
            let hood = v.hood([0; 3]);
            let fast = Features::find(&hood, &b).pads;
            let mut found: Vec<_> = fast.iter().map(|p| (p.face, p.at.map(|c| c as i32), p.area)).collect();
            found.sort();
            let want = pads_by_definition(&hood, &b);
            assert_eq!(found.len(), want.len(), "раунд {round}");
            for (found, want) in found.iter().zip(&want) {
                assert_eq!(found, want, "раунд {round}");
            }
            for patch in fast.chunk_by(|a, b| (a.face, a.patch) == (b.face, b.patch)) {
                let spread = |k: usize| patch.iter().map(|p| p.at[k]).max().unwrap() - patch.iter().map(|p| p.at[k]).min().unwrap();
                let axis = patch[0].face as usize >> 1;
                let (u, v) = others(axis);
                assert!(spread(u) <= 256 && spread(v) <= 256 && spread(axis) < 256, "точки одной заплаты рядом: {patch:?}");
            }
        });
    }

    #[test]
    fn a_big_sticky_floor_stays_cheap() {
        let b = blocks();
        for (side, points) in [(1, 16), (4, 16), (8, 4), (16, 1)] {
            let mut v = body(&plate([0, 0, 0], [side, 1, side], RESIN), &b);
            v.prepare(0, &b);
            let pads = &v.entries()[0].features.as_ref().unwrap().pads;
            let top: Vec<_> = pads.iter().filter(|p| p.face == 3).collect();
            let patches = top.chunk_by(|a, b| a.patch == b.patch).count();
            assert_eq!(top.len(), (side * side * points) as usize);
            assert!(patches <= 64, "касаний сверху: {patches}");
            assert_eq!(top.iter().map(|p| p.area as u64).sum::<u64>(), (side * side) as u64 * 65536, "площадь — вся");
        }
    }

    #[test]
    fn stone_turned_into_resin_becomes_sticky() {
        let b = blocks();
        let mut v = body(&[([5, 5, 5], STONE)], &b);
        v.prepare(0, &b);
        let change = |v: &mut Volume, state: u32| {
            let section = crate::section::Section::clone(&body(&[([5, 5, 5], state)], &b).entries()[0].section);
            v.put([0; 3], section, &b);
            v.prepare(0, &b);
            v.entries()[0].features.as_ref().unwrap().pads.len()
        };
        assert_eq!(change(&mut v, RESIN), 6 * 16);
        assert_eq!(change(&mut v, STONE), 0);
    }

    #[test]
    fn the_definition_itself_is_right() {
        // точка и четверть вокруг неё проверяются прямо по клеткам, без решёток форм
        let b = blocks();
        let mut r = Random::new(12);
        for _ in 0..40 {
            let mut cells = Vec::new();
            for x in 0..6 {
                for y in 0..6 {
                    for z in 0..6 {
                        if r.chance(45) {
                            cells.push(([x, y, z], [STONE, SLAB][r.range(0, 2) as usize]));
                        }
                    }
                }
            }
            let mut v = body(&cells, &b);
            // полублок — нижняя половина клетки
            let solid = |p: [i32; 3]| {
                let at = p.map(|c| c.div_euclid(4));
                match cells.iter().find(|(c, _)| *c == at) {
                    Some((_, state)) => *state == STONE || p[1].rem_euclid(4) < 2,
                    None => false,
                }
            };
            let mut want = 0;
            for i in 0..=12i32 {
                for j in 0..=12i32 {
                    for k in 0..=12i32 {
                        let around = (0..8).filter(|o| solid([i * 2 - 1 + (o & 1), j * 2 - 1 + (o >> 1 & 1), k * 2 - 1 + (o >> 2)])).count();
                        want += (around == 1) as usize;
                    }
                }
            }
            assert_eq!(found(&mut v, &b).0, want);
        }
    }
}
