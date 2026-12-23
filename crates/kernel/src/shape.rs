//! Форма блока: объединение коробок на сетке 1/256 блока.
//!
//! Внутри это решётка неравных ячеек, как у `VoxelShape` в Minecraft: границы по каждой оси и биты «ячейка занята».
//! Из неё один раз находятся углы и рёбра, которыми форма способна чего-то коснуться:
//!
//! * **острый угол** — точка, вокруг которой занята ровно одна восьмушка пространства;
//! * **острое ребро** — отрезок, вокруг которого занята ровно одна четверть.
//!
//! Если занято больше, через точку проходит прямая, целиком лежащая в теле, и первой коснуться чужой плоскости она не
//! может: раньше неё или вместе с ней коснётся другая. Поэтому остальные точки можно не проверять никогда.

use crate::fixed::UNITS;

/// Ячеек решётки по одной оси, не больше: шестнадцатые доли блока помещаются все.
pub const MAX_CELLS: usize = 16;
/// Форма может выходить за клетку на один блок, как в ванильном поиске столкновений (забор высотой 1,5).
pub const REACH: i16 = UNITS as i16;

/// Номер пустой формы и номер целого блока в таблице.
pub const EMPTY: u16 = 0;
pub const CUBE: u16 = 1;

/// Коробка: наименьшие x, y, z, затем наибольшие, в единицах формы от угла клетки.
pub type Box6 = [i16; 6];

/// Занятые места прямой внутри одной клетки: бит на единицу формы.
pub type Column = [u64; UNITS as usize / 64];

/// Острый угол. Бит оси в `solid` — тело лежит от угла в сторону роста этой координаты.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Corner {
    pub at: [i16; 3],
    pub solid: u8,
}

/// Острое ребро вдоль оси `axis`, от `at` длиной `length`. Биты `solid`: 0 — тело в сторону роста оси `axis + 1`,
/// 1 — в сторону роста оси `axis + 2` (оси по кругу).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Edge {
    pub axis: u8,
    pub solid: u8,
    pub at: [i16; 3],
    pub length: i16,
}

#[derive(Clone, Debug)]
pub struct Shape {
    planes: [Vec<i16>; 3],
    /// Строки ячеек вдоль X; строка `y * ячеек по Z + z`.
    rows: Vec<u16>,
    pub corners: Vec<Corner>,
    pub edges: Vec<Edge>,
    /// Выходит за свою клетку.
    pub large: bool,
    /// Объём в кубических единицах формы и его середина, от угла клетки.
    pub volume: u32,
    pub middle: [i16; 3],
    /// Площадь тени вдоль каждой оси, в квадратных единицах формы.
    pub shadow: [u32; 3],
    /// Стороны клетки, которые форма закрывает от воды: целиком и хотя бы частью. Бит `ось + 3 × (сторона роста)`.
    pub shuts: u8,
    pub covers: u8,
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum ShapeError {
    /// Коробка дальше блока от своей клетки.
    TooFar,
    /// Больше 16 разных ячеек по одной оси.
    TooDetailed,
}

/// Следующие две оси по кругу.
#[inline]
pub fn others(axis: usize) -> (usize, usize) {
    ((axis + 1) % 3, (axis + 2) % 3)
}

impl Shape {
    pub fn empty() -> Shape {
        Shape {
            planes: [Vec::new(), Vec::new(), Vec::new()],
            rows: Vec::new(),
            corners: Vec::new(),
            edges: Vec::new(),
            large: false,
            volume: 0,
            middle: [0; 3],
            shadow: [0; 3],
            shuts: 0,
            covers: 0,
        }
    }

    pub fn cube() -> Shape {
        let side = UNITS as i16;
        match Shape::from_boxes(&[[0, 0, 0, side, side, side]]) {
            Ok(shape) => shape,
            Err(_) => Shape::empty(),
        }
    }

    pub fn from_boxes(boxes: &[Box6]) -> Result<Shape, ShapeError> {
        let mut planes = [Vec::new(), Vec::new(), Vec::new()];
        let mut large = false;
        for b in boxes {
            if b[0] >= b[3] || b[1] >= b[4] || b[2] >= b[5] {
                continue; // коробка без объёма ничего не задерживает
            }
            for axis in 0..3 {
                let (low, high) = (b[axis], b[axis + 3]);
                if low < -REACH || high > UNITS as i16 + REACH {
                    return Err(ShapeError::TooFar);
                }
                large |= low < 0 || high > UNITS as i16;
                insert_sorted(&mut planes[axis], low);
                insert_sorted(&mut planes[axis], high);
            }
        }
        if planes[0].is_empty() {
            return Ok(Shape::empty());
        }
        for axis in 0..3 {
            if planes[axis].len() - 1 > MAX_CELLS {
                return Err(ShapeError::TooDetailed);
            }
        }
        let depth = planes[2].len() - 1;
        let mut rows = vec![0u16; (planes[1].len() - 1) * depth];
        for b in boxes {
            if b[0] >= b[3] || b[1] >= b[4] || b[2] >= b[5] {
                continue;
            }
            let from = [index_of(&planes[0], b[0]), index_of(&planes[1], b[1]), index_of(&planes[2], b[2])];
            let to = [index_of(&planes[0], b[3]), index_of(&planes[1], b[4]), index_of(&planes[2], b[5])];
            let bits = (((1u32 << (to[0] - from[0])) - 1) << from[0]) as u16;
            for y in from[1]..to[1] {
                for z in from[2]..to[2] {
                    rows[y * depth + z] |= bits;
                }
            }
        }
        Ok(Shape::from_lattice(planes, rows, large))
    }

    fn from_lattice(planes: [Vec<i16>; 3], rows: Vec<u16>, large: bool) -> Shape {
        let mut shape = Shape { planes, rows, large, ..Shape::empty() };
        shape.measure();
        for side in 0..6 {
            let (all, any) = shape.cover(side % 3, side >= 3);
            shape.shuts |= (all as u8) << side;
            shape.covers |= (any as u8) << side;
        }
        shape.find_corners();
        for axis in 0..3 {
            shape.find_edges(axis);
        }
        shape
    }

    /// Собирает форму снова из [`Shape::planes`] и [`Shape::rows`]: выходит ровно та же. `None` — это не решётка.
    pub fn again(planes: [Vec<i16>; 3], rows: Vec<u16>) -> Option<Shape> {
        if rows.is_empty() {
            return Some(Shape::empty());
        }
        for line in &planes {
            let fits = line.len() >= 2 && line.len() - 1 <= MAX_CELLS && line[0] >= -REACH && line[line.len() - 1] <= UNITS as i16 + REACH;
            if !fits || line.windows(2).any(|w| w[0] >= w[1]) {
                return None;
            }
        }
        if rows.len() != (planes[1].len() - 1) * (planes[2].len() - 1) || rows.iter().any(|r| *r as u32 >> (planes[0].len() - 1) != 0) {
            return None;
        }
        let large = planes.iter().any(|line| line[0] < 0 || line[line.len() - 1] > UNITS as i16);
        Some(Shape::from_lattice(planes, rows, large))
    }

    /// Строки ячеек решётки вдоль X.
    pub fn rows(&self) -> &[u16] {
        &self.rows
    }

    pub fn is_empty(&self) -> bool {
        self.rows.is_empty()
    }

    /// Ровно ли это целый блок.
    pub fn is_cube(&self) -> bool {
        let side = [0, UNITS as i16];
        self.rows.len() == 1 && self.rows[0] == 1 && self.planes[0] == side && self.planes[1] == side && self.planes[2] == side
    }

    /// Границы ячеек вдоль оси.
    pub fn planes(&self, axis: usize) -> &[i16] {
        &self.planes[axis]
    }

    /// Занята ли ячейка решётки; за её пределами пусто.
    #[inline]
    fn cell(&self, at: [i32; 3]) -> bool {
        let depth = self.planes[2].len() as i32 - 1;
        if at[0] < 0 || at[1] < 0 || at[2] < 0 || at[2] >= depth || at[0] >= MAX_CELLS as i32 {
            return false;
        }
        let row = (at[1] * depth + at[2]) as usize;
        row < self.rows.len() && self.rows[row] >> at[0] & 1 == 1
    }

    /// Какие из восьми восьмушек вокруг точки заняты. Точка — в половинах единицы формы от угла клетки: так
    /// выражается и середина промежутка. Бит `dx | dy << 1 | dz << 2`, где 1 — в сторону роста координаты.
    pub fn octants(&self, half: [i32; 3]) -> u8 {
        if self.is_empty() {
            return 0;
        }
        let x = sides(&self.planes[0], half[0]);
        let y = sides(&self.planes[1], half[1]);
        let z = sides(&self.planes[2], half[2]);
        let mut found = 0;
        for octant in 0..8usize {
            if self.cell([x[octant & 1], y[octant >> 1 & 1], z[octant >> 2]]) {
                found |= 1 << octant;
            }
        }
        found
    }

    /// Занята ли единица формы номер `at`, считая от угла клетки.
    #[inline]
    pub fn holds(&self, at: [i32; 3]) -> bool {
        self.octants(at.map(|c| 2 * c + 1)) != 0
    }

    /// Отмечает занятые места прямой вдоль `axis`. `u` и `v` — её координаты по двум другим осям, доли 2⁻³² блока от угла
    /// клетки этой формы. `offset` — где эта клетка относительно отмечаемой, в единицах формы.
    pub fn fill(&self, axis: usize, u: i64, v: i64, offset: i32, out: &mut Column) {
        if self.is_empty() {
            return;
        }
        let (au, av) = others(axis);
        let (iu, iv) = (slot(&self.planes[au], u), slot(&self.planes[av], v));
        if iu < 0 || iv < 0 {
            return;
        }
        let along = &self.planes[axis];
        for i in 0..along.len() - 1 {
            let mut at = [0; 3];
            at[axis] = i as i32;
            at[au] = iu;
            at[av] = iv;
            if self.cell(at) {
                mark(out, along[i] as i32 + offset, along[i + 1] as i32 + offset);
            }
        }
    }

    /// Занятые ячейки решётки: вместе они и есть форма, без наложений.
    pub fn for_each_box(&self, mut visit: impl FnMut([i16; 3], [i16; 3])) {
        if self.is_empty() {
            return;
        }
        for y in 0..self.planes[1].len() - 1 {
            for z in 0..self.planes[2].len() - 1 {
                for x in 0..self.planes[0].len() - 1 {
                    if self.cell([x as i32, y as i32, z as i32]) {
                        visit(
                            [self.planes[0][x], self.planes[1][y], self.planes[2][z]],
                            [self.planes[0][x + 1], self.planes[1][y + 1], self.planes[2][z + 1]],
                        );
                    }
                }
            }
        }
    }

    /// Объём, его середина и тени.
    fn measure(&mut self) {
        let mut whole = 0i64;
        let mut first = [0i64; 3];
        self.for_each_box(|low, high| {
            let size = [0, 1, 2].map(|i| (high[i] - low[i]) as i64);
            let part = size[0] * size[1] * size[2];
            whole += part;
            for i in 0..3 {
                first[i] += part * (low[i] + high[i]) as i64;
            }
        });
        self.volume = whole as u32;
        if whole > 0 {
            self.middle = first.map(|f| crate::fixed::round_div(f, 2 * whole) as i16);
        }
        for axis in 0..3 {
            let (u, v) = others(axis);
            for j in 0..self.planes[u].len() - 1 {
                for k in 0..self.planes[v].len() - 1 {
                    for i in 0..self.planes[axis].len() - 1 {
                        let mut at = [0; 3];
                        at[axis] = i as i32;
                        at[u] = j as i32;
                        at[v] = k as i32;
                        if self.cell(at) {
                            let (wide, high) = (self.planes[u][j + 1] - self.planes[u][j], self.planes[v][k + 1] - self.planes[v][k]);
                            self.shadow[axis] += wide as u32 * high as u32;
                            break;
                        }
                    }
                }
            }
        }
    }

    /// Закрывает ли форма грань клетки целиком и закрывает ли хоть что-то.
    fn cover(&self, axis: usize, far: bool) -> (bool, bool) {
        let nothing = Shape::empty();
        let (mut all, mut any) = (true, false);
        let (across, up) = cuts(self, &nothing, axis);
        for i in 1..across.len() {
            for k in 1..up.len() {
                let shut = self.closes(axis, far, [across[i - 1] as i32 + across[i] as i32, up[k - 1] as i32 + up[k] as i32]);
                all &= shut;
                any |= shut;
            }
        }
        (all, any)
    }

    /// Закрыта ли у грани клетки точка (в половинах единицы, по двум другим осям). `far` — грань со стороны роста оси.
    fn closes(&self, axis: usize, far: bool, half: [i32; 2]) -> bool {
        if self.is_empty() {
            return false;
        }
        let along = &self.planes[axis];
        // форма, что не доходит до грани или выходит за неё, для жидкости не закрывает ничего
        if if far { along[along.len() - 1] != UNITS as i16 } else { along[0] != 0 } {
            return false;
        }
        let (u, v) = others(axis);
        let mut at = [0; 3];
        at[axis] = if far { along.len() as i32 - 2 } else { 0 };
        at[u] = sides(&self.planes[u], half[0])[1];
        at[v] = sides(&self.planes[v], half[1])[1];
        self.cell(at)
    }

    fn find_corners(&mut self) {
        for i in 0..self.planes[0].len() {
            for j in 0..self.planes[1].len() {
                for k in 0..self.planes[2].len() {
                    let at = [self.planes[0][i], self.planes[1][j], self.planes[2][k]];
                    let around = self.octants([at[0] as i32 * 2, at[1] as i32 * 2, at[2] as i32 * 2]);
                    if around.count_ones() == 1 {
                        self.corners.push(Corner { at, solid: around.trailing_zeros() as u8 });
                    }
                }
            }
        }
    }

    fn find_edges(&mut self, axis: usize) {
        let (u, v) = others(axis);
        for j in 0..self.planes[u].len() {
            for k in 0..self.planes[v].len() {
                let mut last: Option<usize> = None;
                for i in 0..self.planes[axis].len() - 1 {
                    let (from, to) = (self.planes[axis][i], self.planes[axis][i + 1]);
                    let mut middle = [0i32; 3];
                    middle[axis] = from as i32 + to as i32;
                    middle[u] = self.planes[u][j] as i32 * 2;
                    middle[v] = self.planes[v][k] as i32 * 2;
                    let around = quarters(self.octants(middle), axis);
                    if around.count_ones() != 1 {
                        last = None;
                        continue;
                    }
                    let solid = around.trailing_zeros() as u8;
                    match last {
                        Some(index) if self.edges[index].solid == solid => self.edges[index].length += to - from,
                        _ => {
                            let mut at = [0i16; 3];
                            at[axis] = from;
                            at[u] = self.planes[u][j];
                            at[v] = self.planes[v][k];
                            last = Some(self.edges.len());
                            self.edges.push(Edge { axis: axis as u8, solid, at, length: to - from });
                        }
                    }
                }
            }
        }
    }
}

/// Закрывают ли две формы вместе всю грань между своими клетками; `second` стоит со стороны роста оси.
///
/// Правило самого Minecraft (`Shapes.mergedFaceOccludes`): по нему вода решает, пройдёт ли она из клетки в клетку.
pub fn seals(first: &Shape, second: &Shape, axis: usize) -> bool {
    if first.shuts >> (axis + 3) & 1 == 1 || second.shuts >> axis & 1 == 1 {
        return true;
    }
    if first.covers >> (axis + 3) & 1 == 0 || second.covers >> axis & 1 == 0 {
        return false;
    }
    let (across, up) = cuts(first, second, axis);
    for i in 1..across.len() {
        for k in 1..up.len() {
            let middle = [across[i - 1] as i32 + across[i] as i32, up[k - 1] as i32 + up[k] as i32];
            if !first.closes(axis, true, middle) && !second.closes(axis, false, middle) {
                return false;
            }
        }
    }
    true
}

/// Границы ячеек обеих форм внутри клетки, по двум другим осям.
fn cuts(first: &Shape, second: &Shape, axis: usize) -> (Vec<i16>, Vec<i16>) {
    let along = |axis: usize| {
        let mut all = vec![0, UNITS as i16];
        for shape in [first, second] {
            for &plane in &shape.planes[axis] {
                if plane > 0 && plane < UNITS as i16 {
                    insert_sorted(&mut all, plane);
                }
            }
        }
        all
    };
    let (u, v) = others(axis);
    (along(u), along(v))
}

/// Восьмушки вокруг внутренней точки ребра → четверти вокруг него. Бит 0 четверти — ось `axis + 1`, бит 1 — `axis + 2`.
#[inline]
pub fn quarters(octants: u8, axis: usize) -> u8 {
    let (u, v) = others(axis);
    let mut found = 0;
    for quarter in 0..4usize {
        // вдоль самой оси обе половины одинаковы: берём сторону роста
        let octant = 1 << axis | (quarter & 1) << u | (quarter >> 1) << v;
        found |= (octants >> octant & 1) << quarter;
    }
    found
}

/// Ячейки слева и справа от точки (в половинах единицы); -1 — точка снаружи с этой стороны.
fn sides(planes: &[i16], half: i32) -> [i32; 2] {
    let mut found = [-1; 2];
    for i in 0..planes.len() - 1 {
        let (from, to) = (planes[i] as i32 * 2, planes[i + 1] as i32 * 2);
        if from < half && half <= to {
            found[0] = i as i32;
        }
        if from <= half && half < to {
            found[1] = i as i32;
        }
    }
    found
}

/// Ячейка, в которой лежит координата (доли 2⁻³² блока); границы относятся к правой ячейке. -1 — снаружи.
fn slot(planes: &[i16], p: i64) -> i32 {
    for i in 1..planes.len() {
        if p < crate::fixed::from_units(planes[i] as i32) {
            return if p >= crate::fixed::from_units(planes[i - 1] as i32) { i as i32 - 1 } else { -1 };
        }
    }
    -1
}

/// Отмечает места `from..to`, что попали в клетку.
fn mark(out: &mut Column, from: i32, to: i32) {
    for word in 0..out.len() {
        let start = word as i32 * 64;
        let (low, high) = ((from - start).max(0), (to - start).min(64));
        if low < high {
            out[word] |= u64::MAX >> (64 - (high - low)) << low;
        }
    }
}

fn insert_sorted(list: &mut Vec<i16>, value: i16) {
    let mut at = 0;
    while at < list.len() && list[at] < value {
        at += 1;
    }
    if at == list.len() || list[at] != value {
        list.insert(at, value);
    }
}

fn index_of(list: &[i16], value: i16) -> usize {
    let mut at = 0;
    while at < list.len() && list[at] != value {
        at += 1;
    }
    at
}

#[cfg(test)]
pub mod tests {
    use super::*;
    use crate::check::Random;

    fn shape(boxes: &[Box6]) -> Shape {
        Shape::from_boxes(boxes).unwrap()
    }

    /// Коробки в шестнадцатых, как их пишут в Minecraft.
    pub fn sixteenths(b: [i16; 6]) -> Box6 {
        b.map(|v| v * 16)
    }

    pub fn slab() -> Shape {
        shape(&[sixteenths([0, 0, 0, 16, 8, 16])])
    }

    pub fn stairs() -> Shape {
        shape(&[sixteenths([0, 0, 0, 16, 8, 16]), sixteenths([8, 8, 0, 16, 16, 16])])
    }

    pub fn fence() -> Shape {
        shape(&[sixteenths([6, 0, 6, 10, 24, 10]), sixteenths([7, 0, 0, 9, 24, 6])])
    }

    #[test]
    fn cube_has_eight_corners_and_twelve_edges() {
        let cube = Shape::cube();
        assert!(cube.is_cube() && !cube.large);
        assert_eq!((cube.corners.len(), cube.edges.len()), (8, 12));
        for c in &cube.corners {
            for axis in 0..3 {
                assert_eq!(c.at[axis] == 0, c.solid >> axis & 1 == 1, "тело лежит внутрь от угла: {c:?}");
            }
        }
        assert!(cube.edges.iter().all(|e| e.length == 256));
    }

    #[test]
    fn stairs_have_no_corners_inside() {
        let s = stairs();
        // у ступеньки 12 вершин, но две у внутреннего излома вогнутые
        assert_eq!(s.corners.len(), 10);
        assert!(!s.corners.iter().any(|c| c.at[0] == 128 && c.at[1] == 128), "внутренний угол ничего не касается");
        assert!(s.edges.iter().all(|e| e.length > 0));
    }

    #[test]
    fn two_boxes_side_by_side_are_one_body() {
        let whole = slab();
        let halves = shape(&[sixteenths([0, 0, 0, 8, 8, 16]), sixteenths([8, 0, 0, 16, 8, 16])]);
        assert_eq!(whole.corners, halves.corners, "шов между коробками не даёт углов");
        let mut a = whole.edges.clone();
        let mut b = halves.edges.clone();
        let key = |e: &Edge| (e.axis, e.solid, e.at, e.length);
        a.sort_by_key(key);
        b.sort_by_key(key);
        assert_eq!(a, b, "ребро поперёк шва — одно");
    }

    #[test]
    fn fence_reaches_above_its_cell() {
        let f = fence();
        assert!(f.large && f.corners.iter().any(|c| c.at[1] == 384));
        assert_eq!(Shape::from_boxes(&[[0, 0, 0, 256, 600, 256]]).unwrap_err(), ShapeError::TooFar);
    }

    #[test]
    fn line_through_a_shape_marks_its_solid_part() {
        let at = |sixteenth: i32| crate::fixed::from_units(sixteenth * 16);
        // вертикаль: axis = 1, u — ось Z, v — ось X
        let line = |s: &Shape, z: i64, x: i64, offset: i32| {
            let mut column = [0; 4];
            s.fill(1, z, x, offset, &mut column);
            let mut pieces = Vec::new();
            for i in 0..256usize {
                let bit = |i: usize| column[i >> 6] >> (i & 63) & 1 == 1;
                if bit(i) && (i == 0 || !bit(i - 1)) {
                    pieces.push((i, i + (i..256).take_while(|&j| bit(j)).count()));
                }
            }
            pieces
        };
        let s = stairs();
        assert_eq!(line(&s, at(3), at(4), 0), [(0, 128)]);
        assert_eq!(line(&s, at(3), at(12), 0), [(0, 256)], "две коробки друг на друге — один отрезок");
        assert_eq!(line(&s, at(3), at(8), 0), [(0, 256)], "граница относится к ячейке справа");
        assert_eq!(line(&s, at(3), at(16), 0), [], "правый край клетки — уже соседняя");
        assert_eq!(line(&s, at(3), -1, 0), []);
        let gap = shape(&[sixteenths([0, 0, 0, 16, 2, 16]), sixteenths([0, 10, 0, 16, 12, 16])]);
        assert_eq!(line(&gap, at(1), at(1), 0), [(0, 32), (160, 192)]);
        assert_eq!(line(&fence(), at(8), at(8), 0), [(0, 256)]);
        assert_eq!(line(&fence(), at(8), at(8), -256), [(0, 128)], "верх забора занимает полблока клетки над ним");
        assert_eq!(line(&fence(), at(8), at(8), 256), []);
    }

    /// Случайная форма из коробок в шестнадцатых.
    pub fn random_shape(r: &mut Random, large: bool) -> Shape {
        let count = r.range(1, 5);
        let mut boxes = Vec::new();
        for _ in 0..count {
            let mut b = [0i16; 6];
            for axis in 0..3 {
                let low = r.range(0, 4);
                let high = r.range(low + 1, 5);
                b[axis] = low as i16 * 64;
                b[axis + 3] = high as i16 * 64;
            }
            if large && r.chance(50) {
                b[4] = r.range(5, 9) as i16 * 64;
            }
            boxes.push(b);
        }
        shape(&boxes)
    }

    #[test]
    fn corners_and_edges_match_the_definition() {
        // определение напрямую: точка внутри формы, если она внутри хотя бы одной коробки
        let mut r = Random::new(8);
        for _ in 0..3000 {
            let count = r.range(1, 5);
            let mut boxes = Vec::new();
            for _ in 0..count {
                let mut b = [0i16; 6];
                for axis in 0..3 {
                    let low = r.range(-1, 4);
                    b[axis] = low as i16 * 64;
                    b[axis + 3] = r.range(low + 1, 6) as i16 * 64;
                }
                boxes.push(b);
            }
            let s = shape(&boxes);
            let inside = |p: [f64; 3]| boxes.iter().any(|b| (0..3).all(|a| p[a] > b[a] as f64 && p[a] < b[a + 3] as f64));
            let mut want = 0;
            for i in -1..=5i32 {
                for j in -1..=5i32 {
                    for k in -1..=5i32 {
                        let p = [i * 64, j * 64, k * 64];
                        let solid = (0..8usize)
                            .filter(|o| inside([0, 1, 2].map(|a| p[a] as f64 + if o >> a & 1 == 1 { 1.0 } else { -1.0 })))
                            .fold(0u8, |m, o| m | 1 << o);
                        assert_eq!(s.octants(p.map(|c| c * 2)), solid, "{boxes:?} в {p:?}");
                        if solid.count_ones() == 1 {
                            want += 1;
                            let c = Corner { at: p.map(|c| c as i16), solid: solid.trailing_zeros() as u8 };
                            assert!(s.corners.contains(&c), "нет угла {c:?}");
                        }
                    }
                }
            }
            assert_eq!(s.corners.len(), want, "лишних углов нет");
            // каждое ребро острое на всей длине и не продолжается дальше
            for e in &s.edges {
                let (axis, (u, v)) = (e.axis as usize, others(e.axis as usize));
                let sharp = |t: f64| {
                    let mut found = 0u8;
                    for q in 0..4usize {
                        let mut p = [0.0; 3];
                        p[axis] = t;
                        p[u] = e.at[u] as f64 + if q & 1 == 1 { 1.0 } else { -1.0 };
                        p[v] = e.at[v] as f64 + if q >> 1 == 1 { 1.0 } else { -1.0 };
                        found |= (inside(p) as u8) << q;
                    }
                    found == 1 << e.solid
                };
                let (from, to) = (e.at[axis] as f64, (e.at[axis] + e.length) as f64);
                let mut t = from + 1.0;
                while t < to {
                    assert!(sharp(t), "{e:?} не острое в {t}");
                    t += 16.0;
                }
                assert!(!sharp(from - 1.0) && !sharp(to + 1.0), "{e:?} оборвано раньше конца");
            }
        }
    }
}
