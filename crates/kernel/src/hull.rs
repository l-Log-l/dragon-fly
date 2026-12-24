//! Корпус тела для воды и воздуха: что вытесняет воду, какие грани она омывает и где внутри сухо.
//!
//! **Отсек** — клетки, куда вода снаружи не попадёт, пока не поднимется выше них: трюм открытой лодки, каюта подлодки.
//! Такая клетка вытесняет воду, как целый блок. Воздух под перевёрнутой лодкой заперт так же, только снизу: уйти он может
//! лишь вниз. Поэтому заливка идёт дважды, с уровнем снизу вверх и сверху вниз, и отсек — всё, до чего хоть одна не дошла
//! вовремя.
//!
//! Проходит ли вода из клетки в клетку, решает правило самого Minecraft: закрывают ли формы блоков грань между ними.
//! Дверь, даже открытая, воду не пускает, забор пускает — как в игре.
//!
//! Клетки лежат битами по 64 вдоль X, и вода растекается сразу по всей строке.

use crate::fixed::UNITS;
use crate::section::{Blocks, Rows, ROWS};
use crate::shape::seals;
use crate::volume::Volume;

/// Стороны клетки: −x, −y, −z, +x, +y, +z.
pub const SIDES: usize = 6;

/// Неполный блок, который вода обтекает со всех сторон.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Part {
    pub cell: u16,
    pub shape: u16,
    /// Стороны, с которых его не закрывает сосед.
    pub open: u8,
}

/// Наклон поверхности у грани. Борт из блоков — лесенка, но вода обтекает её как склон: у острого носа сопротивление
/// меньше, чем у тупого.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Slope {
    pub cell: u16,
    pub side: u8,
    /// Тангенсы наклона нормали вдоль двух следующих за стороной осей, в долях 1/[`TILT`].
    pub tilt: [i8; 2],
}

pub const TILT: i32 = 12;

/// Клетки отсека в одной строке секции.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct DryRow {
    pub row: u8,
    pub bits: u16,
    pub room: u32,
}

#[derive(Clone)]
pub struct HullSection {
    pub at: [i32; 3],
    /// Клетки, куда вода не заходит: целые блоки, двери и отсеки.
    pub bulk: Rows,
    /// Грани этих клеток, которые вода омывает.
    pub faces: [Rows; SIDES],
    pub parts: Vec<Part>,
    /// Наклонные грани, по возрастанию клетки и стороны; остальные смотрят прямо.
    pub slopes: Vec<Slope>,
    /// Выпуклых рёбер у клеток `bulk` минус вогнутых. Это средняя кривизна поверхности, она и решает, сколько воды тело
    /// увлекает за собой. У лесенки те и другие взаимно уничтожаются: она кривится не больше склона.
    pub edges: i32,
    /// Клетки отсеков, по возрастанию строки.
    pub dry: Vec<DryRow>,
}

/// Грань, через которую отсек сообщается с внешним миром: клетка отсека и её сторона.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Opening {
    pub cell: [i32; 3],
    pub side: u8,
}

#[derive(Clone)]
pub struct Room {
    pub count: u32,
    pub openings: Vec<Opening>,
    /// Держится только памятью: вода сюда уже может попасть, но ещё не дошла.
    pub leaky: bool,
}

#[derive(Clone)]
pub struct Hull {
    /// Ось тела, вдоль которой меряется высота. Лёг корабль на бок — отсеки у него другие.
    pub axis: usize,
    pub sections: Vec<HullSection>,
    pub rooms: Vec<Room>,
    /// Клеток в сетке: по нему видно, сколько стоил поиск.
    pub size: usize,
}

/// Полклетки, в кубических единицах формы: такой блок для наклона борта — ступень.
const HALF: u32 = (UNITS * UNITS * UNITS / 2) as u32;
/// Больше клеток отсеки не ищем: тело считается без пустот внутри.
pub const MOST_CELLS: usize = 1 << 28;
/// Дальше стольких клеток край ступени не ищем: это уже не склон, а просто стена.
const FAR: usize = 12;

/// Клетки тела с каймой снаружи, битами вдоль X. Слово номер `(y · size[2] + z) · size[0] / 64 + x / 64`.
struct Grid {
    /// `low[0]` кратно 16: строка секции лежит в слове целиком.
    low: [i32; 3],
    size: [usize; 3],
    /// Первая и последняя клетки, где стоят блоки.
    filled: [[i32; 3]; 2],
    /// На сколько слов сосед вдоль Y и Z; вдоль X — следующее слово.
    step: [usize; 3],
    /// Вода может быть в клетке.
    pass: Vec<u64>,
    /// Вода пройдёт к соседу в сторону роста оси.
    links: [Vec<u64>; 3],
    /// Сухо.
    shut: Vec<u64>,
    /// Держится только памятью.
    kept: Vec<u64>,
    /// Неполные блоки от полклетки.
    thick: Vec<u64>,
    /// Неполные блоки, через клетку которых вода проходит, по возрастанию места.
    mixed: Vec<(usize, u16)>,
}

impl Hull {
    /// `kept` — прежний корпус и его отсеки, где должно остаться сухо, хотя стена уже пробита: вода туда ещё не дошла.
    pub fn find(volume: &Volume, blocks: &Blocks, axis: usize, kept: Option<(&Hull, &[bool])>) -> Hull {
        let mut hull = Hull { axis, sections: Vec::new(), rooms: Vec::new(), size: 0 };
        let Some(filled) = extent(volume) else { return hull };
        let size = framed(filled).1;
        hull.size = size[0] * size[1] * size[2];
        if hull.size > MOST_CELLS {
            hull.sections = coarse(volume);
            return hull;
        }
        let mut grid = Grid::new(volume, blocks, filled);
        if axis == 0 {
            let mut turned = grid.turned();
            turned.shut(2);
            grid.shut = swapped(&turned.shut, turned.size, size[2]);
        } else {
            grid.shut(axis);
        }
        if let Some((old, rooms)) = kept {
            grid.keep(old, rooms);
        }
        let dry = grid.rooms(&mut hull.rooms);
        hull.sections = grid.sections(&dry);
        hull
    }

    /// Клетки, которые помнятся сухими: одним отсеком, без блоков вокруг. Годятся только как прежний корпус для [`Hull::find`].
    pub fn remembered(cells: &[([i32; 3], Rows)]) -> Hull {
        let mut hull = Hull { axis: 1, sections: Vec::new(), rooms: vec![Room { count: 0, openings: Vec::new(), leaky: true }], size: 0 };
        for (at, rows) in cells {
            let mut section = HullSection::empty(*at);
            section.dry = (0..ROWS).filter(|&row| rows[row] != 0).map(|row| DryRow { row: row as u8, bits: rows[row], room: 0 }).collect();
            hull.sections.push(section);
        }
        hull.sections.sort_unstable_by_key(|s| s.at);
        hull
    }

    /// Те же ли у этих корпусов клетки, куда вода не заходит, и те же ли отсеки.
    pub fn same(&self, other: &Hull) -> bool {
        fn shut(hull: &Hull) -> impl Iterator<Item = (&[i32; 3], &Rows, &Vec<DryRow>)> {
            hull.sections.iter().filter(|s| s.bulk != [0; ROWS]).map(|s| (&s.at, &s.bulk, &s.dry))
        }
        shut(self).eq(shut(other)) && self.rooms.iter().map(|r| r.leaky).eq(other.rooms.iter().map(|r| r.leaky))
    }

    pub fn section(&self, at: [i32; 3]) -> Option<&HullSection> {
        self.sections.binary_search_by_key(&at, |s| s.at).ok().map(|i| &self.sections[i])
    }
}

impl HullSection {
    fn empty(at: [i32; 3]) -> HullSection {
        HullSection { at, bulk: [0; ROWS], faces: [[0; ROWS]; SIDES], parts: Vec::new(), slopes: Vec::new(), edges: 0, dry: Vec::new() }
    }

    /// В каком отсеке клетка.
    pub fn room(&self, cell: usize) -> Option<u32> {
        let row = (cell >> 4) as u8;
        let first = self.dry.partition_point(|d| d.row < row);
        self.dry[first..].iter().take_while(|d| d.row == row).find(|d| d.bits >> (cell & 15) & 1 == 1).map(|d| d.room)
    }
}

/// Первая и последняя клетки, где стоят блоки.
fn extent(volume: &Volume) -> Option<[[i32; 3]; 2]> {
    let mut low = [i32::MAX; 3];
    let mut high = [i32::MIN; 3];
    for entry in volume.entries() {
        for row in 0..ROWS {
            let bits = entry.section.full[row] | entry.section.partial[row];
            if bits != 0 {
                let y = entry.at[1] * 16 + (row >> 4) as i32;
                let z = entry.at[2] * 16 + (row & 15) as i32;
                let x = entry.at[0] * 16;
                low = [low[0].min(x + bits.trailing_zeros() as i32), low[1].min(y), low[2].min(z)];
                high = [high[0].max(x + 15 - bits.leading_zeros() as i32), high[1].max(y), high[2].max(z)];
            }
        }
    }
    (low[0] <= high[0]).then_some([low, high])
}

/// Сетка для такой коробки, с каймой: угол и размеры в клетках.
fn framed([low, high]: [[i32; 3]; 2]) -> ([i32; 3], [usize; 3]) {
    let low = [low[0] - 1 & !15, low[1] - 1, low[2] - 1];
    let mut size = [0, 1, 2].map(|i| (high[i] - low[i] + 2) as usize);
    size[0] = size[0].next_multiple_of(64);
    (low, size)
}

/// Вода из `seed` растекается по строке: бит `i` в `up` связывает клетки `i` и `i + 1`, `down` — те же связи задом наперёд.
///
/// Сложение само проносит перенос через все связанные клетки подряд: это и есть заливка.
#[inline]
fn spread(seed: u64, up: u64, down: u64) -> u64 {
    let right = (up.wrapping_add(seed & up) ^ up) | seed;
    let seed = seed.reverse_bits();
    let left = (down.wrapping_add(seed & down) ^ down) | seed;
    right | left.reverse_bits()
}

/// Те же связи, если смотреть из соседа: бит `i` связывает `i` и `i − 1`, порядок битов обратный.
#[inline]
fn backward(up: u64) -> u64 {
    (up << 1).reverse_bits()
}

/// Меняет местами X и Z; `deep` — глубина того, что получится: у строк с хвостом до 64 клеток она меньше их длины.
fn swapped(from: &[u64], size: [usize; 3], deep: usize) -> Vec<u64> {
    let wide = size[0] / 64;
    let to_wide = size[2].next_multiple_of(64) / 64;
    let mut out = vec![0u64; to_wide * size[1] * deep];
    for y in 0..size[1] {
        for z in 0..size[2] {
            for w in 0..wide {
                let mut bits = from[(y * size[2] + z) * wide + w];
                while bits != 0 {
                    let x = w * 64 + bits.trailing_zeros() as usize;
                    bits &= bits - 1;
                    if x < deep {
                        out[(y * deep + x) * to_wide + z / 64] |= 1 << (z & 63);
                    }
                }
            }
        }
    }
    out
}

impl Grid {
    fn new(volume: &Volume, blocks: &Blocks, filled: [[i32; 3]; 2]) -> Grid {
        let (low, size) = framed(filled);
        let wide = size[0] / 64;
        let count = wide * size[1] * size[2];
        let none = vec![0u64; count];
        let mut grid = Grid {
            low,
            size,
            filled,
            step: [1, size[2] * wide, wide],
            pass: vec![u64::MAX; count],
            links: [none.clone(), none.clone(), none.clone()],
            shut: none.clone(),
            kept: none.clone(),
            thick: none,
            mixed: Vec::new(),
        };
        for entry in volume.entries() {
            let section = &entry.section;
            for row in 0..ROWS {
                let bits = section.full[row] | section.partial[row];
                if bits == 0 {
                    continue;
                }
                let Some((word, shift)) = grid.row(entry.at, row) else { continue };
                grid.pass[word] &= !((section.full[row] as u64) << shift);
                let mut partial = section.partial[row];
                while partial != 0 {
                    let x = partial.trailing_zeros() as usize;
                    partial &= partial - 1;
                    grid.mixed.push((word * 64 + shift + x, section.shape(row << 4 | x, blocks)));
                }
            }
            for &cell in &section.tight {
                if let Some((word, shift)) = grid.row(entry.at, cell as usize >> 4) {
                    grid.pass[word] &= !(1 << (shift + (cell as usize & 15)));
                }
            }
        }
        grid.mixed.sort_unstable();
        let pass = std::mem::take(&mut grid.pass);
        grid.mixed.retain(|&(place, _)| pass[place / 64] >> (place & 63) & 1 == 1);
        for i in 0..count {
            // за последним словом строки стоит кайма следующей: пройти туда можно, но идти там некуда
            let next = if (i + 1) % wide == 0 { 0 } else { pass[i + 1] };
            grid.links[0][i] = pass[i] & (pass[i] >> 1 | next << 63);
            for axis in [1, 2] {
                grid.links[axis][i] = pass[i] & pass.get(i + grid.step[axis]).copied().unwrap_or(0);
            }
        }
        // вдоль Z у последнего ряда соседа нет: дальше уже следующий слой
        for y in 0..size[1] {
            for w in 0..wide {
                grid.links[2][(y * size[2] + size[2] - 1) * wide + w] = 0;
            }
        }
        grid.pass = pass;
        for n in 0..grid.mixed.len() {
            let (place, shape) = grid.mixed[n];
            if blocks.shape(shape).volume >= HALF {
                grid.thick[place / 64] |= 1 << (place & 63);
            }
            for axis in 0..3 {
                // пара «сам и следующий» и пара «предыдущий и сам»; кайма пустая, соседи есть всегда
                let step = if axis == 0 { 1 } else { grid.step[axis] * 64 };
                let own = blocks.shape(shape);
                if own.covers >> (axis + 3) & 1 == 1 {
                    let next = grid.mixed.binary_search_by_key(&(place + step), |m| m.0).ok().map(|i| grid.mixed[i].1);
                    if own.shuts >> (axis + 3) & 1 == 1 || next.is_some_and(|next| seals(own, blocks.shape(next), axis)) {
                        grid.links[axis][place / 64] &= !(1 << (place & 63));
                    }
                }
                if own.shuts >> axis & 1 == 1 {
                    grid.links[axis][(place - step) / 64] &= !(1 << ((place - step) & 63));
                }
            }
        }
        grid
    }

    /// Слово и сдвиг, где лежит строка секции.
    #[inline]
    fn row(&self, at: [i32; 3], row: usize) -> Option<(usize, usize)> {
        let x = at[0] * 16 - self.low[0];
        let y = at[1] * 16 + (row >> 4) as i32 - self.low[1];
        let z = at[2] * 16 + (row & 15) as i32 - self.low[2];
        if x < 0 || y < 0 || z < 0 || x as usize >= self.size[0] || y as usize >= self.size[1] || z as usize >= self.size[2] {
            return None;
        }
        let word = (y as usize * self.size[2] + z as usize) * self.step[2] + x as usize / 64;
        Some((word, x as usize & 63))
    }

    /// Клетка тела по месту бита.
    fn cell(&self, place: usize) -> [i32; 3] {
        let row = place / self.size[0];
        [self.low[0] + (place % self.size[0]) as i32, self.low[1] + (row / self.size[2]) as i32, self.low[2] + (row % self.size[2]) as i32]
    }

    /// Та же сетка с переставленными X и Z.
    fn turned(&self) -> Grid {
        let turn = |from: &[u64]| swapped(from, self.size, self.size[0]);
        let size = [self.size[2].next_multiple_of(64), self.size[1], self.size[0]];
        let wide = size[0] / 64;
        let count = wide * size[1] * size[2];
        Grid {
            low: self.low,
            size,
            filled: self.filled,
            step: [1, size[2] * wide, wide],
            pass: turn(&self.pass),
            links: [turn(&self.links[2]), turn(&self.links[1]), turn(&self.links[0])],
            shut: vec![0; count],
            kept: Vec::new(),
            thick: Vec::new(),
            mixed: Vec::new(),
        }
    }

    /// Соседнее слово и биты, до которых дойдёт вода из `bits`. Сторона — как в [`SIDES`]; вдоль X соседа внутри слова уже
    /// залила [`spread`].
    #[inline]
    fn beyond(&self, word: usize, bits: u64, side: usize) -> (usize, u64) {
        let axis = side % 3;
        if side >= 3 {
            let out = bits & self.links[axis][word];
            (word + self.step[axis], if axis == 0 { out >> 63 } else { out })
        } else if word < self.step[axis] {
            (word, 0)
        } else {
            let to = word - self.step[axis];
            (to, if axis == 0 { bits << 63 & self.links[0][to] } else { bits & self.links[axis][to] })
        }
    }

    /// Поднимает уровень снаружи слой за слоем вдоль `axis` (Y или Z), снизу вверх и сверху вниз, и отмечает клетки, до
    /// которых вода не добралась, когда уровень дошёл до них.
    fn shut(&mut self, axis: usize) {
        let layers = self.size[axis];
        let wide = self.step[2];
        let layer_of = |word: usize| if axis == 1 { word / self.step[1] } else { word / wide % self.size[2] };
        let back: Vec<u64> = self.links[0].iter().map(|&l| backward(l)).collect();
        let mut shut = vec![0u64; self.pass.len()];
        for rising in [true, false] {
            let mut seen = vec![0u64; self.pass.len()];
            let mut fresh = vec![0u64; self.pass.len()];
            let mut now: Vec<usize> = Vec::new();
            let mut later: Vec<usize> = Vec::new();
            // крайний слой — кайма: вода стоит в нём целиком
            let first = if rising { 0 } else { layers - 1 };
            later.push(if axis == 1 { first * self.step[1] } else { first * wide });
            fresh[later[0]] = 1;
            let onward = if rising { axis + 3 } else { axis };
            for number in 0..layers {
                let layer = if rising { number } else { layers - 1 - number };
                std::mem::swap(&mut now, &mut later);
                while let Some(word) = now.pop() {
                    let seed = std::mem::take(&mut fresh[word]) & !seen[word];
                    if seed == 0 {
                        continue;
                    }
                    let bits = spread(seed, self.links[0][word], back[word]) & !seen[word];
                    seen[word] |= bits;
                    for side in 0..SIDES {
                        let (to, bits) = self.beyond(word, bits, side);
                        if bits == 0 || bits & !(seen[to] | fresh[to]) == 0 {
                            continue;
                        }
                        // выше нынешнего уровня вода пойдёт, когда он поднимется
                        if fresh[to] == 0 {
                            if side == onward && layer_of(word) == layer {
                                later.push(to);
                            } else {
                                now.push(to);
                            }
                        }
                        fresh[to] |= bits;
                    }
                }
                let (from, count, stride) = if axis == 1 { (layer * self.step[1], self.step[1], 1) } else { (layer * wide, self.size[1], self.step[1]) };
                for n in 0..count {
                    for w in 0..if axis == 1 { 1 } else { wide } {
                        let word = from + n * stride + w;
                        shut[word] |= self.pass[word] & !seen[word];
                    }
                }
            }
        }
        self.shut = shut;
    }

    /// Оставляет сухим то, что было отсеком. За пределами оставшихся блоков воздух держать нечему, и там отсек кончается.
    fn keep(&mut self, old: &Hull, rooms: &[bool]) {
        let [low, high] = self.filled;
        for section in &old.sections {
            let [x, y, z] = section.at.map(|c| c * 16);
            let across = (0..16).filter(|i| (low[0]..=high[0]).contains(&(x + i))).fold(0u16, |bits, i| bits | 1 << i);
            for dry in section.dry.iter().filter(|d| rooms[d.room as usize]) {
                let (y, z) = (y + (dry.row >> 4) as i32, z + (dry.row & 15) as i32);
                if !(low[1]..=high[1]).contains(&y) || !(low[2]..=high[2]).contains(&z) {
                    continue;
                }
                if let Some((word, shift)) = self.row(section.at, dry.row as usize) {
                    let new = ((dry.bits & across) as u64) << shift & self.pass[word] & !self.shut[word];
                    self.shut[word] |= new;
                    self.kept[word] |= new;
                }
            }
        }
    }

    /// Собирает запертые клетки в отсеки: что сообщается между собой, то один отсек. Отдаёт слова: место, биты и отсек.
    fn rooms(&mut self, rooms: &mut Vec<Room>) -> Vec<(usize, u64, u32)> {
        let mut found = Vec::new();
        let mut left = self.shut.clone();
        let mut fresh = vec![0u64; left.len()];
        let mut now: Vec<usize> = Vec::new();
        for start in 0..left.len() {
            while left[start] != 0 {
                let number = rooms.len() as u32;
                let mut room = Room { count: 0, openings: Vec::new(), leaky: false };
                fresh[start] = left[start] & left[start].wrapping_neg();
                now.push(start);
                while let Some(word) = now.pop() {
                    let seed = std::mem::take(&mut fresh[word]) & left[word];
                    if seed == 0 {
                        continue;
                    }
                    let shut = self.shut[word];
                    let links = self.links[0][word];
                    let up = links & shut & shut >> 1;
                    let bits = spread(seed, up, backward(up)) & left[word];
                    left[word] &= !bits;
                    room.count += bits.count_ones();
                    room.leaky |= self.kept[word] & bits != 0;
                    found.push((word, bits, number));
                    for side in 0..SIDES {
                        let (to, over) = self.beyond(word, bits, side);
                        let mut out = 0;
                        if over != 0 {
                            let more = over & left[to];
                            if more & !fresh[to] != 0 {
                                if fresh[to] == 0 {
                                    now.push(to);
                                }
                                fresh[to] |= more;
                            }
                            out = over & !self.shut[to];
                        }
                        // выходы наружу, снова в клетках самого отсека
                        out = match side {
                            0 => out >> 63 | bits & links << 1 & !(shut << 1) & !1,
                            3 => out << 63 | bits & links & !(shut >> 1) & u64::MAX >> 1,
                            _ => out,
                        };
                        while out != 0 {
                            let place = word * 64 + out.trailing_zeros() as usize;
                            out &= out - 1;
                            room.openings.push(Opening { cell: self.cell(place), side: side as u8 });
                        }
                    }
                }
                room.openings.sort_unstable_by_key(|o| (o.side, o.cell));
                rooms.push(room);
            }
        }
        found
    }

    /// Наклоны поверхности, если считать твёрдым `solid`: место, сторона, номер оси (первая или вторая после стороны) и
    /// тангенс.
    ///
    /// Грань — часть ступени, если ровная полоса, на которой она лежит, с одного конца обрывается вниз, а с другого
    /// упирается в следующую ступень. Склон тогда поднимается на высоту ступени за длину полосы. У ребра простой коробки
    /// второй ступени нет, и грань остаётся прямой.
    fn slopes(&self, solid: &[u64]) -> Vec<(usize, u8, u8, i8)> {
        let mut out = Vec::new();
        let filled = |place: usize| solid[place / 64] >> (place & 63) & 1 == 1;
        let size = self.size;
        let steps = [1, size[0] * size[2], size[0]];
        let along_of = |place: usize, axis: usize| place / steps[axis] % size[axis];
        for side in 0..SIDES {
            let (axis, far) = (side % 3, side >= 3);
            // ровная поверхность, смотрящая в эту сторону
            let flat: Vec<u64> = (0..solid.len()).map(|w| solid[w] & !self.beside(solid, w, side)).collect();
            let is_flat = |place: usize| flat[place / 64] >> (place & 63) & 1 == 1;
            // сдвиг наружу: занято ли там; за краем сетки пусто
            let deep = |place: usize, by: isize| {
                let to = along_of(place, axis) as isize + if far { by } else { -by };
                to >= 0 && to < size[axis] as isize && filled((place as isize + (to - along_of(place, axis) as isize) * steps[axis] as isize) as usize)
            };
            for which in 0..2 {
                let along = (axis + 1 + which) % 3;
                let step = steps[along];
                for w in 0..flat.len() {
                    // начала полос: предыдущая клетка уже не на этой поверхности
                    let mut starts = flat[w] & !self.beside(&flat, w, along);
                    while starts != 0 {
                        let first = w * 64 + starts.trailing_zeros() as usize;
                        starts &= starts - 1;
                        let mut count = 1;
                        while is_flat(first + count * step) {
                            count += 1;
                        }
                        let (before, after) = (first - step, first + count * step);
                        if filled(before) == filled(after) {
                            continue; // бугор или яма, а не склон
                        }
                        // перепад на краю: вниз — до следующей ступени, вверх — до её верха
                        let jump = |end: usize| {
                            if filled(end) {
                                (2..=FAR + 1).find(|&j| !deep(end, j as isize)).map(|j| 1 - j as i32)
                            } else {
                                (1..=FAR).find(|&j| deep(end, -(j as isize))).map(|j| j as i32)
                            }
                        };
                        let (Some(low), Some(high)) = (jump(before), jump(after)) else { continue };
                        let steep = ((high.abs() + low.abs()) * TILT / 2 / count as i32).min(i8::MAX as i32) * high.signum();
                        if steep != 0 {
                            for n in 0..count {
                                out.push((first + n * step, side as u8, which as u8, steep as i8));
                            }
                        }
                    }
                }
            }
        }
        out.sort_unstable();
        out
    }

    /// Биты соседних клеток, подставленные на место самих клеток.
    #[inline]
    fn beside(&self, of: &[u64], word: usize, side: usize) -> u64 {
        let axis = side % 3;
        let get = |word: Option<usize>| word.and_then(|w| of.get(w)).copied().unwrap_or(0);
        match (axis, side >= 3) {
            // последние клетки строки — кайма, поэтому соседняя строка не помешает
            (0, true) => of[word] >> 1 | get(Some(word + 1)) << 63,
            (0, false) => of[word] << 1 | get(word.checked_sub(1)) >> 63,
            (_, true) => get(Some(word + self.step[axis])),
            (_, false) => get(word.checked_sub(self.step[axis])),
        }
    }

    /// Выпуклые рёбра минус вогнутые у шестнадцати клеток строки секции.
    ///
    /// Ребро выпукло, если обе клетки у него и та, что наискось, пусты; вогнуто — если пуста только та, что наискось.
    fn edges(&self, bulk: &[u64], word: usize, shift: usize) -> i32 {
        let own = (bulk[word] >> shift) as u16;
        if own == 0 {
            return 0;
        }
        let row = |word: Option<usize>, by: isize| {
            // шестнадцать клеток соседней строки; вдоль X — со сдвигом на одну
            let get = |w: Option<usize>| w.and_then(|w| bulk.get(w)).copied().unwrap_or(0);
            let Some(w) = word else { return 0 };
            (match by {
                0 => get(Some(w)) >> shift,
                1 => get(Some(w)) >> shift >> 1 | if shift == 48 { get(Some(w + 1)) << 15 } else { 0 },
                _ => get(Some(w)) >> shift << 1 | if shift == 0 { get(w.checked_sub(1)) >> 63 } else { get(Some(w)) >> (shift - 1) & 1 },
            }) as u16
        };
        let across = [word.checked_sub(self.step[1]), Some(word + self.step[1])];
        let aside = [word.checked_sub(self.step[2]), Some(word + self.step[2])];
        let mut sum = 0;
        let mut count = |a: u16, b: u16, both: u16| sum += (own & !(a | b | both)).count_ones() as i32 - (own & a & b & !both).count_ones() as i32;
        for y in 0..2 {
            for z in 0..2 {
                let both = across[y].and_then(|w| if z == 0 { w.checked_sub(self.step[2]) } else { Some(w + self.step[2]) });
                count(row(across[y], 0), row(aside[z], 0), row(both, 0));
            }
            for x in [-1, 1] {
                count(row(across[y], 0), row(Some(word), x), row(across[y], x));
                count(row(aside[y], 0), row(Some(word), x), row(aside[y], x));
            }
        }
        sum
    }

    fn sections(&self, dry: &[(usize, u64, u32)]) -> Vec<HullSection> {
        let count = self.pass.len();
        let bulk: Vec<u64> = (0..count).map(|w| !self.pass[w] | self.shut[w]).collect();
        let solid: Vec<u64> = (0..count).map(|w| bulk[w] | self.thick[w]).collect();
        // омываемые грани; проём отсека — не грань
        let faces: [Vec<u64>; SIDES] = [0, 1, 2, 3, 4, 5].map(|side| {
            (0..count)
                .map(|w| {
                    let open = if side >= 3 { self.links[side % 3][w] } else { self.beside(&self.links[side], w, side) };
                    bulk[w] & !self.beside(&bulk, w, side) & !open
                })
                .collect()
        });
        let from = [0, 1, 2].map(|i| self.low[i] >> 4);
        let to = [0, 1, 2].map(|i| self.low[i] + self.size[i] as i32 - 1 >> 4);
        let spread = [0, 1, 2].map(|i| (to[i] - from[i] + 1) as usize);
        let number = |at: [i32; 3]| ((at[0] - from[0]) as usize * spread[1] + (at[1] - from[1]) as usize) * spread[2] + (at[2] - from[2]) as usize;
        let mut index = vec![u32::MAX; spread[0] * spread[1] * spread[2]];
        let mut out: Vec<HullSection> = Vec::new();
        for sx in from[0]..=to[0] {
            for sy in from[1]..=to[1] {
                for sz in from[2]..=to[2] {
                    let at = [sx, sy, sz];
                    let mut own = HullSection::empty(at);
                    let mut any = 0;
                    for row in 0..ROWS {
                        let Some((word, shift)) = self.row(at, row) else { continue };
                        any |= (solid[word] >> shift) as u16;
                        own.bulk[row] = (bulk[word] >> shift) as u16;
                        own.edges += self.edges(&bulk, word, shift);
                        for side in 0..SIDES {
                            own.faces[side][row] = (faces[side][word] >> shift) as u16;
                        }
                    }
                    if any != 0 {
                        index[number(at)] = out.len() as u32;
                        out.push(own);
                    }
                }
            }
        }
        let place_of = |place: usize| {
            let at = self.cell(place);
            (at.map(|c| c >> 4), ((at[1] & 15) << 8 | (at[2] & 15) << 4 | at[0] & 15) as u16)
        };
        // секции, где только тонкие блоки, вроде заборов, в списке ещё не стоят
        for &(place, _) in &self.mixed {
            let at = place_of(place).0;
            if index[number(at)] == u32::MAX {
                index[number(at)] = out.len() as u32;
                out.push(HullSection::empty(at));
            }
        }
        for &(place, shape) in &self.mixed {
            let (word, bit) = (place / 64, place & 63);
            if bulk[word] >> bit & 1 == 0 {
                let open = (0..SIDES).fold(0, |m, side| m | (!(self.beside(&bulk, word, side) >> bit) as u8 & 1) << side);
                let (at, cell) = place_of(place);
                out[index[number(at)] as usize].parts.push(Part { cell, shape, open });
            }
        }
        for (place, side, which, tilt) in self.slopes(&solid) {
            let (at, cell) = place_of(place);
            let slopes = &mut out[index[number(at)] as usize].slopes;
            match slopes.last_mut() {
                Some(last) if (last.cell, last.side) == (cell, side) => last.tilt[which as usize] = tilt,
                _ => {
                    let mut slope = Slope { cell, side, tilt: [0; 2] };
                    slope.tilt[which as usize] = tilt;
                    slopes.push(slope);
                }
            }
        }
        for &(word, bits, room) in dry {
            for part in 0..4 {
                let bits = (bits >> (part * 16)) as u16;
                if bits != 0 {
                    let (at, cell) = place_of(word * 64 + part * 16);
                    out[index[number(at)] as usize].dry.push(DryRow { row: (cell >> 4) as u8, bits, room });
                }
            }
        }
        for section in &mut out {
            section.parts.sort_unstable_by_key(|p| p.cell);
            section.slopes.sort_unstable_by_key(|s| (s.cell, s.side));
            section.dry.sort_unstable_by_key(|d| (d.row, d.room, d.bits));
        }
        out.sort_unstable_by_key(|s| s.at);
        out
    }
}

/// Огромное тело: только целые блоки, без отсеков; закрыты лишь грани между блоками одной секции.
fn coarse(volume: &Volume) -> Vec<HullSection> {
    let mut out: Vec<HullSection> = volume
        .entries()
        .iter()
        .map(|entry| {
            let bulk = entry.section.full;
            let mut faces = [bulk; SIDES];
            for row in 0..ROWS {
                faces[0][row] &= !(bulk[row] << 1);
                faces[3][row] &= !(bulk[row] >> 1);
                if row & 15 > 0 {
                    faces[2][row] &= !bulk[row - 1];
                    faces[5][row - 1] &= !bulk[row];
                }
                if row >= 16 {
                    faces[1][row] &= !bulk[row - 16];
                    faces[4][row - 16] &= !bulk[row];
                }
            }
            HullSection { bulk, faces, ..HullSection::empty(entry.at) }
        })
        .collect();
    out.sort_unstable_by_key(|s| s.at);
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::check::{in_parallel, Random};
    use crate::section::tests::{blocks, AIR, DOOR, FENCE, SLAB, STAIRS, STONE};
    use crate::volume::tests::body;
    use std::collections::HashMap;

    /// Коробка без верха: борта и дно в один блок.
    fn boat(size: [i32; 3], lid: bool) -> HashMap<[i32; 3], u32> {
        let mut out = HashMap::new();
        for y in 0..size[1] {
            for z in 0..size[2] {
                for x in 0..size[0] {
                    let wall = x == 0 || z == 0 || x == size[0] - 1 || z == size[2] - 1 || y == 0 || lid && y == size[1] - 1;
                    if wall {
                        out.insert([x, y, z], STONE);
                    }
                }
            }
        }
        out
    }

    fn hull(cells: &HashMap<[i32; 3], u32>, axis: usize, kept: Option<(&Hull, &[bool])>) -> Hull {
        let b = blocks();
        let list: Vec<_> = cells.iter().map(|(a, s)| (*a, *s)).collect();
        Hull::find(&body(&list, &b), &b, axis, kept)
    }

    fn cell_of(at: [i32; 3]) -> usize {
        ((at[1] & 15) << 8 | (at[2] & 15) << 4 | at[0] & 15) as usize
    }

    fn slope(h: &Hull, at: [i32; 3], side: usize) -> [i8; 2] {
        let own = h.section(at.map(|c| c >> 4));
        own.and_then(|s| s.slopes.iter().find(|s| (s.cell as usize, s.side as usize) == (cell_of(at), side))).map_or([0, 0], |s| s.tilt)
    }

    #[test]
    fn a_boat_is_dry_up_to_its_rim() {
        let cells = boat([7, 4, 20], false);
        let h = hull(&cells, 1, None);
        assert_eq!(h.rooms.len(), 1);
        let room = &h.rooms[0];
        assert_eq!(room.count, 5 * 3 * 18, "весь трюм до верха бортов");
        assert!(room.openings.len() == 5 * 18 && room.openings.iter().all(|o| o.side == 4 && o.cell[1] == 3), "открыт только сверху");
        // вытесняет вместе с воздухом внутри; изнутри вода борта не омывает
        let bulk: u32 = h.sections.iter().flat_map(|s| s.bulk).map(|r| r.count_ones()).sum();
        assert_eq!(bulk, 7 * 4 * 20);
        assert_eq!(h.sections.iter().map(|s| s.edges).sum::<i32>(), 4 * (7 + 4 + 20), "у коробки двенадцать рёбер, и все выпуклые");
        let faces: Vec<u32> = (0..6).map(|k| h.sections.iter().flat_map(|s| s.faces[k]).map(|r| r.count_ones()).sum()).collect();
        assert_eq!(faces, vec![4 * 20, 7 * 20, 7 * 4, 4 * 20, 7 * 20 - 5 * 18, 7 * 4]);
        // та же лодка на боку: трюм открыт вбок, сухого места нет
        assert!(hull(&cells, 0, None).rooms.is_empty());
    }

    #[test]
    fn a_hole_drains_only_what_is_above_it() {
        let mut cells = boat([7, 5, 9], false);
        cells.remove(&[0, 2, 4]);
        let h = hull(&cells, 1, None);
        assert_eq!((h.rooms.len(), h.rooms[0].count), (1, 5 * 7), "сухо только ниже пробоины");
        // вода ещё не дошла: трюм помнит, каким был, и сообщается с морем через пробоину и верх
        let whole = hull(&boat([7, 5, 9], false), 1, None);
        let h = hull(&cells, 1, Some((&whole, &[true])));
        assert_eq!((h.rooms.len(), h.rooms[0].count, h.rooms[0].leaky, whole.rooms[0].leaky), (1, 5 * 4 * 7, true, false));
        let side: Vec<_> = h.rooms[0].openings.iter().filter(|o| o.side != 4).collect();
        assert_eq!(side, vec![&Opening { cell: [1, 2, 4], side: 0 }]);
    }

    #[test]
    fn a_closed_hull_a_bell_and_a_door() {
        let closed = boat([6, 6, 6], true);
        for axis in 0..3 {
            let h = hull(&closed, axis, None);
            assert_eq!((h.rooms.len(), h.rooms[0].count, h.rooms[0].openings.len()), (1, 64, 0), "подлодка сухая в любом положении");
        }
        // колокол: дна нет, воздуху деваться некуда
        let mut bell = closed.clone();
        bell.retain(|at, _| at[1] > 0);
        let h = hull(&bell, 1, None);
        assert_eq!((h.rooms.len(), h.rooms[0].count), (1, 64));
        assert!(h.rooms[0].openings.iter().all(|o| o.side == 1));
        // дверь в борту воду держит, забор — нет
        let mut door = closed.clone();
        door.insert([0, 2, 2], DOOR);
        assert_eq!(hull(&door, 1, None).rooms[0].count, 64);
        door.insert([0, 2, 2], FENCE);
        let h = hull(&door, 1, None);
        // вода пройдёт сквозь забор; воздух останется выше него, вода не поднимется сама — ниже него
        assert_eq!(h.rooms.iter().map(|r| r.count).sum::<u32>(), 16 * 3);
        // переборка со ступенями: полная грань ступеней держит, неполная — нет
        let mut wall = closed.clone();
        wall.insert([0, 2, 2], STAIRS);
        let dry = hull(&wall, 1, None).rooms.iter().map(|r| r.count).sum::<u32>();
        assert_eq!(dry, 64, "высокая грань ступеней смотрит внутрь и закрывает проём");
    }

    #[test]
    fn a_staircase_is_a_slope() {
        // нос лодки в плане: через каждые `long` клеток длины борт уже на `deep`; воды касаются торцы (+x) и борта (+z)
        for (long, deep) in [(1, 1), (3, 1), (1, 2), (4, 2)] {
            let mut cells = HashMap::new();
            for step in 0..6 {
                for x in step * long..(step + 1) * long {
                    for y in 0..3 {
                        for z in -20..(6 - step) * deep {
                            cells.insert([x, y, z], STONE);
                        }
                    }
                }
            }
            let (x, z) = (3 * long - 1, 4 * deep - 1);
            // у торца оси по кругу y, z; у борта — x, y
            let h = hull(&cells, 1, None);
            assert_eq!(slope(&h, [x, 1, z], 3), [0, (TILT * long / deep) as i8], "торец {long}:{deep}");
            assert_eq!(slope(&h, [x, 1, z], 5), [(TILT * deep / long) as i8, 0], "борт {long}:{deep}");
            // дно и дальний борт прямые
            assert_eq!((slope(&h, [x, 0, 0], 1), slope(&h, [0, 1, -20], 2)), ([0, 0], [0, 0]));
        }
        // у коробки, у желоба и у гребня склонов нет
        let mut cells = boat([5, 5, 5], true);
        assert!(hull(&cells, 1, None).sections.iter().all(|s| s.slopes.is_empty()));
        cells.insert([2, 5, 2], STONE);
        assert!(hull(&cells, 1, None).sections.iter().all(|s| s.slopes.is_empty()));
    }

    /// Наклон грани, если идти от неё самой.
    fn tilt(solid: &impl Fn([i32; 3]) -> bool, at: [i32; 3], side: usize, along: usize) -> i8 {
        let moved = |from: [i32; 3], axis: usize, by: i32| {
            let mut to = from;
            to[axis] += by;
            to
        };
        let out = if side >= 3 { 1 } else { -1 };
        let filled = |at: [i32; 3], by: i32| solid(moved(at, side % 3, by * out));
        let end = |up: i32| {
            for n in 1.. {
                let to = moved(at, along, up * n);
                if !solid(to) {
                    return (1..=FAR as i32).find(|&j| filled(to, -j)).map(|j| (n, j));
                }
                if filled(to, 1) {
                    return (2..=FAR as i32 + 1).find(|&j| !filled(to, j)).map(|j| (n, 1 - j));
                }
            }
            None
        };
        let (Some((ahead, high)), Some((behind, low))) = (end(1), end(-1)) else { return 0 };
        if (high > 0) == (low > 0) {
            return 0;
        }
        (((high.abs() + low.abs()) * TILT / 2 / (ahead + behind - 1)).min(127) * high.signum()) as i8
    }

    /// Закрывают ли формы грань: по точкам, прямо по определению.
    fn closed(b: &Blocks, first: u32, second: u32, axis: usize) -> bool {
        let covers = |state: u32, far: bool, u: i64, v: i64| {
            let mut column = [0u64; 4];
            let shape = b.shape(b.state(state).shape);
            if shape.is_empty() || if far { *shape.planes(axis).last().unwrap() != 256 } else { shape.planes(axis)[0] != 0 } {
                return false;
            }
            shape.fill(axis, u, v, 0, &mut column);
            if far { column[3] >> 63 == 1 } else { column[0] & 1 == 1 }
        };
        let half = 1i64 << 23;
        (0..8).all(|j| (0..8).all(|k| {
            let (u, v) = ((j * 32 + 16) * 2 * half + half, (k * 32 + 16) * 2 * half + half);
            covers(first, true, u, v) || covers(second, false, u, v)
        }))
    }

    #[test]
    fn rooms_match_the_definition() {
        let b = blocks();
        // закрыта ли грань между каждой парой блоков
        let kinds = [AIR, STONE, SLAB, STAIRS, FENCE, DOOR];
        let mut sealed = HashMap::new();
        for a in kinds {
            for c in kinds {
                for axis in 0..3 {
                    sealed.insert((a, c, axis), closed(&b, a, c, axis));
                }
            }
        }
        in_parallel(60, |round| {
            let mut r = Random::new(900 + round as u64);
            let size = 7i32;
            let mut cells: HashMap<[i32; 3], u32> = HashMap::new();
            let off = [r.range(-20, 20) as i32, r.range(-20, 20) as i32, r.range(-20, 20) as i32];
            for y in 0..size {
                for z in 0..size {
                    for x in 0..size {
                        let state = match r.range(0, 20) {
                            0..=10 => STONE,
                            11 => SLAB,
                            12 => STAIRS,
                            13 => FENCE,
                            14 => DOOR,
                            _ => AIR,
                        };
                        if state != AIR {
                            cells.insert([x + off[0], y + off[1], z + off[2]], state);
                        }
                    }
                }
            }
            let axis = round % 3;
            let every = [true; 512];
            let examine = |cells: &HashMap<[i32; 3], u32>, old: Option<(&Hull, &HashMap<[i32; 3], bool>)>| {
                let state = |at: [i32; 3]| cells.get(&at).copied().unwrap_or(AIR);
                let holds_water = |s: u32| s != STONE && s != DOOR;
                // проход между соседями — по определению, без списков и сеток
                let pass = |a: [i32; 3], axis: usize| {
                    let mut c = a;
                    c[axis] += 1;
                    holds_water(state(a)) && holds_water(state(c)) && !sealed[&(state(a), state(c), axis)]
                };
                let all: Vec<[i32; 3]> = (-1..=size).flat_map(|y| (-1..=size).flat_map(move |z| (-1..=size).map(move |x| [x, y, z]))).map(|c| [0, 1, 2].map(|i| c[i] + off[i])).collect();
                let edge = |at: [i32; 3]| (0..3).any(|i| at[i] == off[i] - 1 || at[i] == off[i] + size);
                let paths: Vec<([i32; 3], usize, [i32; 3])> = all
                    .iter()
                    .flat_map(|&at| (0..3).map(move |k| (at, k)))
                    .filter(|&(at, k)| at[k] < off[k] + size && pass(at, k))
                    .map(|(at, k)| {
                        let mut to = at;
                        to[k] += 1;
                        (at, k, to)
                    })
                    .collect();
                let h = hull(cells, axis, old.map(|(h, _)| (h, &every[..h.rooms.len()])));
                let mut dry: HashMap<[i32; 3], bool> = HashMap::new();
                for up in [1i32, -1] {
                    // уровень, с которого вода попадает в клетку: наименьший по всем путям наивысший слой пути
                    let mut spill: HashMap<[i32; 3], i32> = all.iter().map(|&at| (at, if edge(at) { up * at[axis] } else { i32::MAX })).collect();
                    loop {
                        let mut changed = false;
                        for &(at, _, to) in &paths {
                            let (a, c) = (spill[&at], spill[&to]);
                            let (via_c, via_a) = (c.max(up * at[axis]), a.max(up * to[axis]));
                            if via_c < a {
                                spill.insert(at, via_c);
                                changed = true;
                            }
                            if via_a < c {
                                spill.insert(to, via_a);
                                changed = true;
                            }
                        }
                        if !changed {
                            break;
                        }
                    }
                    for &at in &all {
                        *dry.entry(at).or_insert(false) |= holds_water(state(at)) && spill[&at] > up * at[axis];
                    }
                }
                if let Some((_, old)) = old {
                    // что было сухим, пока сухо, но только между оставшимися блоками
                    let ends = [0, 1, 2].map(|i| (cells.keys().map(|at| at[i]).min().unwrap(), cells.keys().map(|at| at[i]).max().unwrap()));
                    for &at in &all {
                        let among = (0..3).all(|i| (ends[i].0..=ends[i].1).contains(&at[i]));
                        *dry.get_mut(&at).unwrap() |= old[&at] && among && holds_water(state(at));
                    }
                }
                for &at in &all {
                    let own = h.section(at.map(|c| c >> 4));
                    assert_eq!(own.and_then(|s| s.room(cell_of(at))).is_some(), dry[&at], "раунд {round}, клетка {at:?}");
                    let bulk = dry[&at] || !holds_water(state(at));
                    let row = ((at[1] & 15) << 4 | at[2] & 15) as usize;
                    assert_eq!(own.is_some_and(|s| s.bulk[row] >> (at[0] & 15) & 1 == 1), bulk);
                    for side in 0..SIDES {
                        let mut to = at;
                        to[side % 3] += if side >= 3 { 1 } else { -1 };
                        let near_bulk = dry.get(&to).copied().unwrap_or(false) || !holds_water(state(to));
                        let leads = pass(if side >= 3 { at } else { to }, side % 3);
                        let shown = own.is_some_and(|s| s.faces[side][row] >> (at[0] & 15) & 1 == 1);
                        assert_eq!(shown, bulk && !near_bulk && !leads, "раунд {round}, {at:?}, сторона {side}");
                        let opening = h.rooms.iter().any(|r| r.openings.contains(&Opening { cell: at, side: side as u8 }));
                        assert_eq!(opening, dry[&at] && leads && !near_bulk);
                        // наклон — по прямому обходу от каждой грани
                        let solid = |at: [i32; 3]| dry.get(&at).copied().unwrap_or(false) || !matches!(state(at), AIR | FENCE);
                        let tilt = if solid(at) && !solid(to) { [1, 2].map(|k| tilt(&solid, at, side, (side + k) % 3)) } else { [0, 0] };
                        assert_eq!(slope(&h, at, side), tilt, "раунд {round}, {at:?}, сторона {side}");
                    }
                }
                // рёбра: по четыре клетки вокруг каждого
                let mut edges = 0;
                let bulk = |at: [i32; 3]| dry.get(&at).copied().unwrap_or(false) || !holds_water(state(at));
                for &at in &all {
                    for axis in 0..3 {
                        let around: Vec<bool> = (0..4).map(|k| {
                            let mut c = at;
                            c[(axis + 1) % 3] += k & 1;
                            c[(axis + 2) % 3] += k >> 1;
                            bulk(c)
                        }).collect();
                        edges += match around.iter().filter(|b| **b).count() {
                            1 => 1,
                            3 => -1,
                            _ => 0,
                        };
                    }
                }
                assert_eq!(h.sections.iter().map(|s| s.edges).sum::<i32>(), edges, "раунд {round}");
                // что сообщается, то один отсек; клеток в отсеках столько, сколько сухих
                assert_eq!(h.rooms.iter().map(|r| r.count).sum::<u32>() as usize, dry.values().filter(|d| **d).count());
                let room = |at: [i32; 3]| h.section(at.map(|c| c >> 4)).and_then(|s| s.room(cell_of(at)));
                let mut joined: Vec<u32> = (0..h.rooms.len() as u32).collect();
                for &(at, _, to) in &paths {
                    assert!(!(dry[&at] && dry[&to]) || room(at) == room(to));
                }
                let mut seen: std::collections::HashSet<[i32; 3]> = Default::default();
                for &at in all.iter().filter(|at| dry[*at]) {
                    if !seen.insert(at) {
                        continue;
                    }
                    // от каждой новой клетки обходится весь её отсек; второй раз тот же номер встретиться не может
                    let number = room(at).unwrap();
                    let place = joined.iter().position(|&n| n == number).expect("два разных отсека с одним номером");
                    joined.swap_remove(place);
                    let mut now = vec![at];
                    while let Some(at) = now.pop() {
                        for &(a, _, c) in &paths {
                            for to in [(a, c), (c, a)].into_iter().filter(|p| p.0 == at && dry[&p.1]).map(|p| p.1) {
                                if seen.insert(to) {
                                    now.push(to);
                                }
                            }
                        }
                    }
                }
                assert!(joined.is_empty());
                (h, dry)
            };
            let (whole, dry) = examine(&cells, None);
            // отломился целый край или россыпь блоков
            let (side, cut) = (r.range(0, 3) as usize, r.range(1, 4) as i32);
            let mut broken = cells.clone();
            broken.retain(|at, _| if round % 2 == 0 { at[side] - off[side] >= cut } else { r.range(0, 4) > 0 });
            examine(&broken, Some((&whole, &dry)));
        });
    }

    #[test]
    fn volumes_and_shadows_of_shapes() {
        let b = blocks();
        let of = |s: u32| b.shape(b.state(s).shape);
        let whole = 256u32 * 256 * 256;
        assert_eq!((of(STONE).volume, of(STONE).middle, of(STONE).shadow), (whole, [128; 3], [65536; 3]));
        assert_eq!((of(SLAB).volume, of(SLAB).middle, of(SLAB).shadow), (whole / 2, [128, 64, 128], [32768, 65536, 32768]));
        // нижняя половина и четверть сверху справа
        assert_eq!((of(STAIRS).volume, of(STAIRS).middle), (whole / 4 * 3, [149, 107, 128]));
        assert_eq!(of(STAIRS).shadow, [65536, 65536, 65536 / 4 * 3]);
    }
}
