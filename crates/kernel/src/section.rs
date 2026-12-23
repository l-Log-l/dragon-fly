//! Секция 16³ — так, как её хранит Minecraft.
//!
//! С игровой стороны приходит копия `PalettedContainer`: палитра и упакованные номера. Блоки никто не перебирает:
//! 2–4 КБ копируются целиком. Маски «целый блок» и «неполный блок» делает уже физический поток.
//!
//! У конструкции и у рельефа секции одинаковы. Своей версии блоков движок не ведёт: изменился блок — приходит новая копия
//! секции, поэтому разойтись с миром она не может.

use crate::fixed::UNITS;
use crate::fluid::Fluid;
use crate::shape::{Shape, CUBE, EMPTY};

pub const SIDE: usize = 16;
pub const CELLS: usize = SIDE * SIDE * SIDE;
pub const ROWS: usize = SIDE * SIDE;

/// Состояние воздуха: в реестре Minecraft оно всегда первое.
pub const AIR: u32 = 0;

/// Клетки строками вдоль X: бит `x` строки `y * 16 + z`.
pub type Rows = [u16; ROWS];

/// Номер клетки. Порядок самого Minecraft.
#[inline]
pub fn cell(x: usize, y: usize, z: usize) -> usize {
    y << 8 | z << 4 | x
}

/// Что движок знает о состоянии блока. По умолчанию — воздух.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default)]
pub struct Block {
    /// Номер формы в таблице.
    pub shape: u16,
    /// Номер материала: трение, упругость, прочность.
    pub material: u16,
    /// Жидкость в клетке: сама вода или затопленный блок.
    pub fluid: Fluid,
    /// Преграда для течения: `BlockState.blocksMotion`.
    pub solid: bool,
    /// Жидкость сюда не заходит, хотя форма пропустила бы: двери, таблички, лестницы (`FlowingFluid.canHoldAnyFluid`).
    pub tight: bool,
    /// Держит то, что его коснулось: мёд, смола, ил.
    pub sticky: bool,
    /// Соседние блоки держатся за него, хотя формы у него сейчас нет: открытая калитка. За блок с формой держатся всегда.
    pub binds: bool,
}

/// Таблица состояний блоков и форм. Номер состояния — тот же, что в `Block.BLOCK_STATE_REGISTRY`.
pub struct Blocks {
    states: Vec<Block>,
    shapes: Vec<Shape>,
}

impl Blocks {
    pub fn new() -> Blocks {
        Blocks { states: Vec::new(), shapes: vec![Shape::empty(), Shape::cube()] }
    }

    /// Добавляет форму. Пустая и целый блок всегда получают свои постоянные номера.
    pub fn add_shape(&mut self, shape: Shape) -> u16 {
        if shape.is_empty() {
            return EMPTY;
        }
        if shape.is_cube() {
            return CUBE;
        }
        self.shapes.push(shape);
        (self.shapes.len() - 1) as u16
    }

    pub fn set_state(&mut self, state: u32, block: Block) {
        while self.states.len() <= state as usize {
            self.states.push(Block::default());
        }
        self.states[state as usize] = block;
    }

    /// Неизвестное состояние — воздух.
    #[inline]
    pub fn state(&self, state: u32) -> Block {
        if (state as usize) < self.states.len() {
            self.states[state as usize]
        } else {
            Block::default()
        }
    }

    #[inline]
    pub fn shape(&self, number: u16) -> &Shape {
        &self.shapes[number as usize]
    }

    pub fn has_shape(&self, number: u16) -> bool {
        (number as usize) < self.shapes.len()
    }

    /// Все состояния по номерам.
    pub fn states(&self) -> &[Block] {
        &self.states
    }

    /// Все формы по номерам; первые две — пустая и целый блок.
    pub fn shapes(&self) -> &[Shape] {
        &self.shapes
    }
}

impl Default for Blocks {
    fn default() -> Self {
        Blocks::new()
    }
}

/// Номера состояний секции: содержимое `PalettedContainer`.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Packed {
    /// Бит на запись; 0 — вся секция из одного состояния.
    bits: u32,
    /// Палитра; пустая — в словах сразу номера состояний.
    palette: Vec<u32>,
    words: Vec<u64>,
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum SectionError {
    /// Число бит на запись не бывает таким.
    Bits,
    /// Слов не столько, сколько нужно на 4096 записей.
    Words,
    /// Запись указывает мимо палитры.
    Palette,
}

impl Packed {
    /// Проверяет присланное целиком: дальше по нему можно читать без оглядки.
    pub fn new(bits: u32, palette: Vec<u32>, words: Vec<u64>) -> Result<Packed, SectionError> {
        if bits == 0 {
            return if palette.len() == 1 { Ok(Packed { bits, palette, words: Vec::new() }) } else { Err(SectionError::Palette) };
        }
        if bits > 32 {
            return Err(SectionError::Bits);
        }
        let per_word = (64 / bits) as usize;
        if words.len() != CELLS.div_ceil(per_word) {
            return Err(SectionError::Words);
        }
        let packed = Packed { bits, palette, words };
        if !packed.palette.is_empty() && packed.palette.len() < 1usize << bits.min(31) {
            for i in 0..CELLS {
                if packed.entry(i) as usize >= packed.palette.len() {
                    return Err(SectionError::Palette);
                }
            }
        }
        Ok(packed)
    }

    /// Секция из одного состояния.
    pub fn single(state: u32) -> Packed {
        Packed { bits: 0, palette: vec![state], words: Vec::new() }
    }

    /// То, из чего её можно собрать снова: биты на запись, палитра, слова.
    pub fn parts(&self) -> (u32, &[u32], &[u64]) {
        (self.bits, &self.palette, &self.words)
    }

    /// То же, но в клетках `cells` — состояние `state`.
    pub fn with(&self, cells: &[u16], state: u32) -> Packed {
        if cells.is_empty() {
            return self.clone();
        }
        let direct = self.bits > 0 && self.palette.is_empty();
        let mut palette = self.palette.clone();
        let entry = if direct {
            state
        } else {
            palette.iter().position(|&s| s == state).unwrap_or_else(|| {
                palette.push(state);
                palette.len() - 1
            }) as u32
        };
        // новой записи может не хватить бит: тогда все записи станут шире
        let bits = self.bits.max(32 - entry.leading_zeros()).max(1);
        let mut out = Packed { bits, palette, words: Vec::new() };
        if bits == self.bits {
            out.words = self.words.clone();
        } else {
            out.words = vec![0; CELLS.div_ceil((64 / bits) as usize)];
            for i in 0..CELLS {
                out.set(i, if self.bits == 0 { 0 } else { self.entry(i) });
            }
        }
        for &i in cells {
            out.set(i as usize, entry);
        }
        out
    }

    fn set(&mut self, i: usize, entry: u32) {
        let per_word = (64 / self.bits) as usize;
        let shift = i % per_word * self.bits as usize;
        let mask = ((1u64 << self.bits) - 1) << shift;
        let word = &mut self.words[i / per_word];
        *word = *word & !mask | (entry as u64) << shift;
    }

    #[inline]
    fn entry(&self, i: usize) -> u32 {
        let per_word = 64 / self.bits;
        let i = i as u32;
        let shift = i % per_word * self.bits;
        (self.words[(i / per_word) as usize] >> shift & ((1u64 << self.bits) - 1)) as u32
    }

    /// Номер состояния в клетке.
    #[inline]
    pub fn get(&self, i: usize) -> u32 {
        if self.bits == 0 {
            return self.palette[0];
        }
        let entry = self.entry(i);
        if self.palette.is_empty() {
            entry
        } else {
            self.palette[entry as usize]
        }
    }
}

#[derive(Clone)]
pub struct Section {
    states: Packed,
    /// Целые блоки.
    pub full: Rows,
    /// Блоки, чья форма не пуста, но и не целый блок.
    pub partial: Rows,
    /// Клетки с формой, выходящей наружу. Обычно таких нет.
    pub large: Vec<u16>,
    /// Клетки без целого блока, куда жидкость всё равно не заходит: двери, таблички. Обычно таких мало.
    pub tight: Vec<u16>,
    /// Клетки с липкими блоками, по возрастанию. Обычно таких нет.
    pub sticky: Vec<u16>,
    /// Клетки без формы, за которые всё равно держатся соседи. Обычно таких нет.
    pub binding: Vec<u16>,
    /// Клетки с жидкостью.
    pub wet: Rows,
    /// Есть ли жидкость вообще.
    pub any_wet: bool,
    /// Вся жидкость секции — одного вида и стоит источниками; 0 — нет жидкости или она разная.
    pub still: u8,
    /// Формы, которые зависят от места (`dynamicShape`): клетка и форма, по возрастанию клетки.
    placed: Vec<(u16, u16)>,
}

impl Section {
    /// `placed` — ответы блоков, спрошенных на своём месте; клетки по возрастанию.
    pub fn new(states: Packed, placed: Vec<(u16, u16)>, blocks: &Blocks) -> Section {
        let mut section = Section {
            states,
            full: [0; ROWS],
            partial: [0; ROWS],
            large: Vec::new(),
            tight: Vec::new(),
            sticky: Vec::new(),
            binding: Vec::new(),
            wet: [0; ROWS],
            any_wet: false,
            still: 0,
            placed,
        };
        section.classify(blocks);
        section.find_fluid(blocks);
        section.tight = section.cells_with(blocks, |b| b.tight);
        section.tight.retain(|&i| section.full[i as usize >> 4] >> (i & 15) & 1 == 0);
        section.sticky = section.cells_with(blocks, |b| b.sticky);
        section.binding = section.cells_with(blocks, |b| b.binds);
        section
    }

    /// Та же секция, но в клетках `cells` — воздух.
    pub fn without(&self, cells: &[u16], blocks: &Blocks) -> Section {
        let placed = self.placed.iter().copied().filter(|p| !cells.contains(&p.0)).collect();
        Section::new(self.states.with(cells, AIR), placed, blocks)
    }

    fn find_fluid(&mut self, blocks: &Blocks) {
        let direct = self.states.palette.is_empty();
        let mut kinds = Vec::with_capacity(self.states.palette.len());
        let mut any = direct;
        for &state in &self.states.palette {
            let fluid = blocks.state(state).fluid;
            any |= fluid.kind != 0;
            kinds.push(fluid);
        }
        if !any {
            return;
        }
        let mut found = 0;
        let mut even = true;
        for i in 0..CELLS {
            let fluid = if self.states.bits == 0 {
                kinds[0]
            } else if direct {
                blocks.state(self.states.entry(i)).fluid
            } else {
                kinds[self.states.entry(i) as usize]
            };
            if fluid.kind != 0 {
                self.wet[i >> 4] |= 1 << (i & 15);
                even &= fluid.is_still() && (found == 0 || found == fluid.kind);
                found = fluid.kind;
            }
        }
        self.any_wet = found != 0;
        self.still = if even { found } else { 0 };
    }

    /// Клетки, чьи блоки таковы, как спрошено. Если таких нет в палитре, клетки не перебираются.
    fn cells_with(&self, blocks: &Blocks, such: impl Fn(&Block) -> bool) -> Vec<u16> {
        let palette = &self.states.palette;
        if !palette.is_empty() && !palette.iter().any(|&state| such(&blocks.state(state))) {
            return Vec::new();
        }
        (0..CELLS as u16).filter(|&i| such(&blocks.state(self.states.get(i as usize)))).collect()
    }

    /// Занятые клетки строки: и целые блоки, и неполные.
    #[inline]
    pub fn solid(&self, row: usize) -> u16 {
        self.full[row] | self.partial[row]
    }

    /// Клетки строки, за которые держатся соседние блоки.
    #[inline]
    pub fn holds(&self, row: usize) -> u16 {
        self.binding.iter().filter(|&&i| i as usize >> 4 == row).fold(self.solid(row), |all, i| all | 1 << (i & 15))
    }

    /// Клетки, которые держали соседей, а в `now` — той же секции после правки — больше не держат; `None` — её больше нет.
    pub fn lost<'a>(&'a self, now: Option<&'a Section>) -> impl Iterator<Item = [i32; 3]> + 'a {
        (0..ROWS).flat_map(move |row| {
            let gone = self.holds(row) & !now.map_or(0, |s| s.holds(row));
            (0..16).filter(move |x| gone >> x & 1 == 1).map(move |x| [x, row as i32 >> 4, row as i32 & 15])
        })
    }

    /// Липкий ли блок в клетке.
    #[inline]
    pub fn is_sticky(&self, i: usize) -> bool {
        !self.sticky.is_empty() && self.sticky.binary_search(&(i as u16)).is_ok()
    }

    /// Жидкость в клетке.
    #[inline]
    pub fn fluid(&self, i: usize, blocks: &Blocks) -> Fluid {
        if self.wet[i >> 4] >> (i & 15) & 1 == 0 {
            Fluid::default()
        } else {
            blocks.state(self.states.get(i)).fluid
        }
    }

    fn classify(&mut self, blocks: &Blocks) {
        // по палитре вид блока узнаётся один раз на запись, а не 4096 раз
        let mut kinds = Vec::with_capacity(self.states.palette.len());
        let mut any_large = false;
        for &state in &self.states.palette {
            let shape = blocks.state(state).shape;
            any_large |= blocks.shape(shape).large;
            kinds.push(kind(shape));
        }
        if self.states.bits == 0 {
            let row = if kinds[0] == FULL { u16::MAX } else { 0 };
            self.full = [row; ROWS];
            self.partial = [if kinds[0] == PARTIAL { u16::MAX } else { 0 }; ROWS];
        } else {
            let direct = self.states.palette.is_empty();
            for i in 0..CELLS {
                let entry = self.states.entry(i);
                let k = if direct { kind(blocks.state(entry).shape) } else { kinds[entry as usize] };
                self.full[i >> 4] |= (k & 1) << (i & 15);
                self.partial[i >> 4] |= (k >> 1) << (i & 15);
            }
            any_large |= direct;
        }
        for i in 0..self.placed.len() {
            let (at, shape) = (self.placed[i].0 as usize, self.placed[i].1);
            let (row, bit) = (at >> 4, 1u16 << (at & 15));
            self.full[row] &= !bit;
            self.partial[row] &= !bit;
            match kind(shape) {
                FULL => self.full[row] |= bit,
                PARTIAL => self.partial[row] |= bit,
                _ => {}
            }
            any_large |= blocks.shape(shape).large;
        }
        if any_large {
            for i in 0..CELLS {
                if self.partial[i >> 4] >> (i & 15) & 1 == 1 && blocks.shape(self.shape(i, blocks)).large {
                    self.large.push(i as u16);
                }
            }
        }
    }

    #[inline]
    pub fn state(&self, i: usize) -> u32 {
        self.states.get(i)
    }

    pub fn states(&self) -> &Packed {
        &self.states
    }

    pub fn placed(&self) -> &[(u16, u16)] {
        &self.placed
    }

    /// Форма в клетке.
    #[inline]
    pub fn shape(&self, i: usize, blocks: &Blocks) -> u16 {
        let (row, bit) = (i >> 4, i & 15);
        if self.full[row] >> bit & 1 == 1 {
            return CUBE;
        }
        if self.partial[row] >> bit & 1 == 0 {
            return EMPTY;
        }
        if !self.placed.is_empty() {
            if let Some(shape) = find(&self.placed, i as u16) {
                return shape;
            }
        }
        blocks.state(self.states.get(i)).shape
    }

    pub fn is_empty(&self) -> bool {
        self.bounds().is_none()
    }

    /// Клетки, где сменилась форма или липкость. Загоревшаяся печь или выросшая пшеница сюда не попадают.
    pub fn changed(&self, before: &Section, blocks: &Blocks) -> Rows {
        let mut out = [0u16; ROWS];
        for row in 0..ROWS {
            let kinds = (self.full[row] ^ before.full[row]) | (self.partial[row] ^ before.partial[row]);
            let mut bits = self.partial[row] & before.partial[row];
            let mut changed = kinds;
            while bits != 0 {
                let x = bits.trailing_zeros() as usize;
                bits &= bits - 1;
                let i = row << 4 | x;
                changed |= ((self.shape(i, blocks) != before.shape(i, blocks)) as u16) << x;
            }
            out[row] = changed;
        }
        for (one, other) in [(&self.sticky, &before.sticky), (&before.sticky, &self.sticky)] {
            for &i in one.iter().filter(|i| other.binary_search(i).is_err()) {
                out[i as usize >> 4] |= 1 << (i & 15);
            }
        }
        out
    }

    /// Коробка со всеми занятыми клетками, в единицах формы: наименьшие x, y, z, затем наибольшие. Если есть формы выше
    /// клетки, коробка шире на блок.
    pub fn bounds(&self) -> Option<[i32; 6]> {
        let mut columns = 0u16;
        let (mut y, mut z) = ((16, -1), (16, -1));
        for i in 0..ROWS {
            let row = self.full[i] | self.partial[i];
            if row != 0 {
                columns |= row;
                let (at_y, at_z) = (i as i32 >> 4, i as i32 & 15);
                y = (y.0.min(at_y), y.1.max(at_y));
                z = (z.0.min(at_z), z.1.max(at_z));
            }
        }
        if columns == 0 {
            return None;
        }
        let x = (columns.trailing_zeros() as i32, 15 - columns.leading_zeros() as i32);
        let wider = !self.large.is_empty() as i32;
        let low = |v: i32| (v - wider) * UNITS;
        let high = |v: i32| (v + 1 + wider) * UNITS;
        Some([low(x.0), low(y.0), low(z.0), high(x.1), high(y.1), high(z.1)])
    }
}

const FULL: u16 = 1;
const PARTIAL: u16 = 2;

#[inline]
fn kind(shape: u16) -> u16 {
    match shape {
        EMPTY => 0,
        CUBE => FULL,
        _ => PARTIAL,
    }
}

/// Двоичный поиск клетки в упорядоченном списке.
fn find(list: &[(u16, u16)], at: u16) -> Option<u16> {
    let (mut low, mut high) = (0, list.len());
    while low < high {
        let middle = (low + high) / 2;
        if list[middle].0 < at {
            low = middle + 1;
        } else {
            high = middle;
        }
    }
    if low < list.len() && list[low].0 == at {
        Some(list[low].1)
    } else {
        None
    }
}

#[cfg(test)]
pub mod tests {
    use super::*;
    use crate::check::Random;
    use crate::shape::tests::{fence, slab, stairs};

    pub use super::AIR;
    pub const STONE: u32 = 1;
    pub const SLAB: u32 = 2;
    pub const STAIRS: u32 = 3;
    pub const FENCE: u32 = 4;
    pub const PLACED: u32 = 5;
    /// Источник.
    pub const WATER: u32 = 6;
    /// Текучая вода: `STREAM + уровень`, уровень 1..=7.
    pub const STREAM: u32 = 6;
    pub const FALL: u32 = 14;
    pub const LAVA: u32 = 15;
    /// Дверь: полотно у грани x = 0, воду не пускает вовсе.
    pub const DOOR: u32 = 16;
    pub const WET_SLAB: u32 = 17;
    /// Липкие: целый блок и блок пониже и поуже клетки.
    pub const RESIN: u32 = 18;
    pub const HONEY: u32 = 19;

    pub fn blocks() -> Blocks {
        let mut b = Blocks::new();
        let numbers = [EMPTY, CUBE, b.add_shape(slab()), b.add_shape(stairs()), b.add_shape(fence()), CUBE];
        for (state, shape) in numbers.iter().enumerate() {
            b.set_state(state as u32, Block { shape: *shape, material: state as u16, solid: state > 0, ..Block::default() });
        }
        b.set_state(WATER, Block { fluid: Fluid::source(1), ..Block::default() });
        for amount in 1..8 {
            b.set_state(STREAM + amount as u32, Block { fluid: Fluid { kind: 1, amount, falling: false }, ..Block::default() });
        }
        b.set_state(FALL, Block { fluid: Fluid { kind: 1, amount: 8, falling: true }, ..Block::default() });
        b.set_state(LAVA, Block { fluid: Fluid::source(2), ..Block::default() });
        let door = b.add_shape(Shape::from_boxes(&[[0, 0, 0, 48, 256, 256]]).unwrap());
        b.set_state(DOOR, Block { shape: door, solid: true, tight: true, ..Block::default() });
        b.set_state(WET_SLAB, Block { shape: numbers[2], solid: true, fluid: Fluid::source(1), ..Block::default() });
        let honey = b.add_shape(Shape::from_boxes(&[[16, 0, 16, 240, 240, 240]]).unwrap());
        for (state, shape) in [(RESIN, CUBE), (HONEY, honey)] {
            b.set_state(state, Block { shape, material: state as u16, solid: true, sticky: true, ..Block::default() });
        }
        b
    }

    /// Упаковка, как её делает `SimpleBitStorage`: запись не переходит из слова в слово.
    pub fn pack(states: &[u32], bits: u32, direct: bool) -> Packed {
        let mut palette = Vec::new();
        let per_word = 64 / bits as usize;
        let mut words = vec![0u64; CELLS.div_ceil(per_word)];
        for (i, &s) in states.iter().enumerate() {
            let entry = if direct {
                s
            } else {
                palette.iter().position(|&p| p == s).unwrap_or_else(|| {
                    palette.push(s);
                    palette.len() - 1
                }) as u32
            };
            words[i / per_word] |= (entry as u64) << (i % per_word * bits as usize);
        }
        Packed::new(bits, palette, words).unwrap()
    }

    pub fn section_of(states: &[u32], blocks: &Blocks) -> Section {
        Section::new(pack(states, 5, false), Vec::new(), blocks)
    }

    #[test]
    fn every_cell_keeps_its_state_in_any_packing() {
        let b = blocks();
        let mut r = Random::new(9);
        for bits in 3..=20 {
            for direct in [false, true] {
                let states: Vec<u32> = (0..CELLS).map(|_| r.range(0, 6) as u32).collect();
                let s = Section::new(pack(&states, bits, direct), Vec::new(), &b);
                for i in 0..CELLS {
                    assert_eq!(s.state(i), states[i], "{bits} бит, клетка {i}");
                    let shape = b.state(states[i]).shape;
                    assert_eq!(s.shape(i, &b), shape);
                    assert_eq!(s.full[i >> 4] >> (i & 15) & 1 == 1, shape == CUBE);
                    assert_eq!(s.partial[i >> 4] >> (i & 15) & 1 == 1, shape > CUBE);
                }
                let fences = states.iter().filter(|&&s| s == FENCE).count();
                assert_eq!(s.large.len(), fences, "заборы известны поимённо");
            }
        }
    }

    #[test]
    fn a_hole_changes_nothing_but_itself() {
        // вынуть блоки — то же самое, что собрать секцию сразу без них, как бы она ни была упакована
        let b = blocks();
        let mut r = Random::new(44);
        for round in 0..60 {
            let kinds = [1, 2, 5, 16][round % 4];
            let mut states: Vec<u32> = (0..CELLS).map(|_| r.range(1, 1 + kinds) as u32).collect();
            let placed: Vec<(u16, u16)> = (0..CELLS as u16).filter(|_| r.chance(1)).map(|i| (i, b.state(SLAB).shape)).collect();
            let packed = match kinds {
                1 => Packed::single(1),
                2 => pack(&states, 1, false),
                5 => pack(&states, if r.chance(50) { 3 } else { 7 }, r.chance(50)),
                _ => pack(&states, 5, r.chance(50)),
            };
            let whole = Section::new(packed, placed.clone(), &b);
            let holes: Vec<u16> = (0..r.range(1, 40)).map(|_| r.range(0, CELLS as i64) as u16).collect();
            holes.iter().for_each(|&i| states[i as usize] = AIR);
            let left = placed.into_iter().filter(|p| !holes.contains(&p.0)).collect();
            let want = Section::new(pack(&states, 5, false), left, &b);
            let got = whole.without(&holes, &b);
            for i in 0..CELLS {
                assert_eq!((got.state(i), got.shape(i, &b)), (want.state(i), want.shape(i, &b)), "вид {kinds}, клетка {i}");
            }
            assert!(got.full == want.full && got.partial == want.partial && got.large == want.large && got.wet == want.wet);
            assert!(got.sticky == want.sticky && got.tight == want.tight && got.placed() == want.placed());
        }
    }

    #[test]
    fn single_state_section_needs_no_words() {
        let b = blocks();
        let stone = Section::new(Packed::single(STONE), Vec::new(), &b);
        assert!(stone.full.iter().all(|&r| r == u16::MAX) && stone.shape(4095, &b) == CUBE);
        assert!(Section::new(Packed::single(AIR), Vec::new(), &b).is_empty());
        assert_eq!(Section::new(Packed::single(FENCE), Vec::new(), &b).large.len(), CELLS);
    }

    #[test]
    fn block_asked_in_place_answers_for_itself() {
        let b = blocks();
        let mut states = vec![AIR; CELLS];
        states[10] = PLACED;
        states[11] = PLACED;
        states[500] = PLACED;
        let slab_shape = b.state(SLAB).shape;
        let s = Section::new(pack(&states, 4, false), vec![(10, slab_shape), (500, EMPTY)], &b);
        assert_eq!((s.shape(10, &b), s.shape(11, &b), s.shape(500, &b)), (slab_shape, CUBE, EMPTY));
    }

    #[test]
    fn broken_input_is_refused() {
        assert_eq!(Packed::new(0, vec![], vec![]).unwrap_err(), SectionError::Palette);
        assert_eq!(Packed::new(33, vec![0], vec![0; 4096]).unwrap_err(), SectionError::Bits);
        assert_eq!(Packed::new(4, vec![0], vec![0; 255]).unwrap_err(), SectionError::Words);
        assert_eq!(Packed::new(4, vec![0], vec![0x1000; 256]).unwrap_err(), SectionError::Palette);
        assert!(Packed::new(4, vec![0, 7], vec![0x1000; 256]).is_ok());
    }
}
