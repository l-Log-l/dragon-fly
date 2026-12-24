//! Номера состояний секции: содержимое `PalettedContainer` Minecraft, бит в бит.
//!
//! Записи лежат в словах по 64 бита одна за другой, из слова в слово запись не переходит (`SimpleBitStorage`). Присланное
//! проверяется один раз, целиком: дальше ни одно чтение не промахнётся ни мимо слов, ни мимо палитры — это доказано.

//@ ghost { from native.List use get_elem?, get_or };

/// Клеток в секции 16³.
pub const CELLS: usize = 4096;

#[derive(Clone, Debug, PartialEq, Eq)]
//@ #[derive(Drop)]
pub struct Packed {
    /// Бит на запись; 0 — вся секция из одного состояния.
    bits: u32,
    /// Палитра; пустая — в словах сразу номера состояний.
    palette: Vec<u32>,
    words: Vec<u64>,
//@  ghost valid: { specs.IsPacked bits palette words },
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
    pub fn new(bits: u32, palette: Vec<u32>, words: Vec<u64>) -> Result<Packed, SectionError>
//@     ensures kept { (it : _) → result ≡ Ok it → (it.bits ≡ bits) × (it.palette ≡ palette) × (0 < bits → it.words ≡ words) }
//@     ensures fair { (why : _) → result ≡ Err why → ¬ specs.IsPacked bits palette words }
    {
        if bits == 0 {
            if palette.len() != 1 {
                return Err(SectionError::Palette);
            }
            return Ok(Packed { bits, palette, words: Vec::new() });
        }
        if bits > 32 {
            return Err(SectionError::Bits);
        }
        if words.len() != words_for(bits) {
            return Err(SectionError::Words);
        }
        if palette.len() > 0 {
            let entries = unpacked(bits, &words);
            let mut most = 0;
            let mut i = 0;
            while i < CELLS {
                most = if entries[i] > most { entries[i] } else { most };
                i += 1;
            }
            if most as usize >= palette.len() {
                return Err(SectionError::Palette);
            }
        }
        Ok(Packed { bits, palette, words })
    }

    /// Секция из одного состояния.
    pub fn single(state: u32) -> Packed
//@     ensures { (i : ℕ) → specs.state result.bits result.palette result.words i ≡ state }
    {
        let mut palette = Vec::new();
        palette.push(state);
        Packed { bits: 0, palette, words: Vec::new() }
    }

    /// То же, но в клетках `cells` — состояние `state`.
    pub fn with(&self, cells: &[u16], state: u32) -> Packed
//@     requires cells { (n k : ℕ) → get_elem? cells.now n ≡ Some k → k < 4096 }
//@     requires room { length self.now.palette < 2 ^ 31 }
//@     ensures { specs.Painted cells.now state (specs.state self.now.bits self.now.palette self.now.words) (specs.state result.bits result.palette result.words) }
    {
        // без палитры в словах сами состояния, иначе — место состояния в палитре
        let mut palette = self.palette.clone();
        let new = if palette.len() == 0 { state } else { place_of(&mut palette, state) };
        // новой записи может не хватить бит: тогда все записи станут шире
        let bits = bits_for(self.bits, new);
        let mut words = repacked(self.bits, &self.words, bits);
        let mut n = 0;
        while n < cells.len() {
            put(bits, &mut words, cells[n] as usize, new);
            n += 1;
        }
        Packed { bits, palette, words }
    }

    /// То, из чего её можно собрать снова: биты на запись, палитра, слова.
    pub fn parts(&self) -> (u32, &[u32], &[u64]) {
        (self.bits, &self.palette, &self.words)
    }

    /// Вся ли секция из одного состояния.
    #[inline]
    pub fn is_single(&self) -> bool
//@     ensures { result ≡ eqb self.now.bits 0 }
    {
        self.bits == 0
    }

    /// Палитра; пустая — записи сами и есть состояния.
    pub fn palette(&self) -> &[u32]
//@     ensures { result.now ≡ self.now.palette }
    {
        &self.palette
    }

    /// Записи всех клеток подряд. Когда нужны все, так впятеро быстрее, чем спрашивать по одной.
    pub fn entries(&self) -> [u32; CELLS]
//@     ensures is { (k : ℕ) → k < 4096 → get_or result k 0 ≡ specs.entry_or_zero self.now.bits self.now.words k }
//@     ensures within { 0 < length self.now.palette → (k : ℕ) → k < 4096 → get_or result k 0 < length self.now.palette }
    {
        if self.bits == 0 {
            return [0; CELLS];
        }
        unpacked(self.bits, &self.words)
    }

    /// Какие в секции есть состояния и которое из них в каждой клетке. Без палитры своё — у каждой клетки.
    pub fn kinds(&self) -> (Vec<u32>, [u32; CELLS])
//@     ensures within { (k : ℕ) → k < 4096 → get_or result.1 k 0 < length result.0 }
//@     ensures states { (k : ℕ) → k < 4096 → get_or result.0 (get_or result.1 k 0) 0 ≡ specs.state self.now.bits self.now.palette self.now.words k }
    {
        let entries = self.entries();
        if self.palette.len() > 0 {
            return (self.palette.clone(), entries);
        }
        (entries.to_vec(), numbered())
    }

    /// Запись клетки: место её состояния в палитре. Мимо палитры не указывает.
    #[inline]
    pub fn entry(&self, i: usize) -> u32
//@     requires { i < 4096 }
//@     ensures is { result ≡ specs.entry_or_zero self.now.bits self.now.words i }
//@     ensures within { 0 < length self.now.palette → result < length self.now.palette }
    {
        if self.bits == 0 {
            return 0;
        }
        entry(self.bits, &self.words, i)
    }

    /// Номер состояния в клетке.
    #[inline]
    pub fn get(&self, i: usize) -> u32
//@     requires { i < 4096 }
//@     ensures { result ≡ specs.state self.now.bits self.now.palette self.now.words i }
    {
        if self.bits == 0 {
            return self.palette[0];
        }
        let entry = entry(self.bits, &self.words, i);
        if self.palette.len() == 0 {
            return entry;
        }
        self.palette[entry as usize]
    }
}

/// Слов на всю секцию.
#[inline]
fn words_for(bits: u32) -> usize
//@     requires { 1 ≤ bits × bits ≤ 32 }
//@     ensures { result ≡ specs.words_for bits }
{
    let per_word = 64 / bits as usize;
    (CELLS + per_word - 1) / per_word
}

/// Запись номер `i`.
#[inline]
fn entry(bits: u32, words: &[u64], i: usize) -> u32
//@     requires { 1 ≤ bits × bits ≤ 32 × i < 4096 × length words.now ≡ specs.words_for bits }
//@     ensures { result ≡ specs.entry bits words.now i }
{
    let per_word = 64 / bits;
    let i = i as u32;
    let shift = i % per_word * bits;
    (words[(i / per_word) as usize] >> shift & ((1u64 << bits) - 1)) as u32
}

/// Каждой клетке — её номер.
fn numbered() -> [u32; CELLS]
//@     ensures { (k : ℕ) → k < 4096 → get_or result k 0 ≡ k }
{
    let mut all = [0; CELLS];
    let mut i = 0;
    while i < CELLS {
        all[i] = i as u32;
        i += 1;
    }
    all
}

/// Все записи подряд. Слово читается один раз, поэтому так впятеро быстрее, чем по одной.
#[allow(unused_labels)]
fn unpacked(bits: u32, words: &[u64]) -> [u32; CELLS]
//@     requires { 1 ≤ bits × bits ≤ 32 × length words.now ≡ specs.words_for bits }
//@     ensures { (k : ℕ) → k < 4096 → get_or result k 0 ≡ specs.entry bits words.now k }
{
    let per_word = 64 / bits as usize;
    let mask = (1u64 << bits) - 1;
    let mut all = [0; CELLS];
    let mut at = 0;
    let mut i = 0;
    'words: while i < CELLS {
        let mut word = words[at];
        let end = if i + per_word < CELLS { i + per_word } else { CELLS };
        'entries: while i < end {
            all[i] = (word & mask) as u32;
            word >>= bits;
            i += 1;
        }
        at += 1;
    }
    all
}

/// Кладёт запись номер `i`; остальные не меняются.
#[inline]
fn put(bits: u32, words: &mut [u64], i: usize, entry: u32)
//@     requires { 1 ≤ bits × bits ≤ 32 × i < 4096 × length words.old ≡ specs.words_for bits × entry < 2 ^ bits }
//@     ensures size { length words.new ≡ length words.old }
//@     ensures here { specs.entry bits words.new i ≡ entry }
//@     ensures others { (k : ℕ) → k ≢ i → specs.entry bits words.new k ≡ specs.entry bits words.old k }
{
    let per_word = 64 / bits;
    let i = i as u32;
    let at = (i / per_word) as usize;
    let shift = i % per_word * bits;
    let mask = ((1u64 << bits) - 1) << shift;
    words[at] = words[at] & !mask | (entry as u64) << shift;
}

/// Место состояния в палитре; если его там нет — в конце.
fn place_of(palette: &mut Vec<u32>, state: u32) -> u32
//@     requires { length palette.old < 2 ^ 31 }
//@     ensures found { get_elem? palette.new result ≡ Some state }
//@     ensures kept { palette.new ≡ palette.old ⊎ palette.new ≡ palette.old ++ [ state ] }
{
    let mut place = 0;
    while place < palette.len() {
        if palette[place] == state {
            return place as u32;
        }
        place += 1;
    }
    palette.push(state);
    place as u32
}

/// Сколько бит нужно записи `new`, но не меньше `least`.
fn bits_for(least: u32, new: u32) -> u32
//@     requires { least ≤ 32 }
//@     ensures { least ≤ result × 1 ≤ result × result ≤ 32 × new < 2 ^ result }
{
    let mut bits = if least == 0 { 1 } else { least };
    while new as u64 >> bits != 0 {
        bits += 1;
    }
    bits
}

/// Те же записи, но по `to` бит. `from` = 0 — слов не было, и все записи — нули.
fn repacked(from: u32, words: &[u64], to: u32) -> Vec<u64>
//@     requires { from ≤ to × 1 ≤ to × to ≤ 32 × (0 < from → length words.now ≡ specs.words_for from) }
//@     ensures size { length result ≡ specs.words_for to }
//@     ensures same { (k : ℕ) → k < 4096 → specs.entry to result k ≡ specs.entry_or_zero from words.now k }
{
    if from == to {
        return words.to_vec();
    }
    let mut wider = vec![0; words_for(to)];
    if from != 0 {
        let mut i = 0;
        while i < CELLS {
            let old = entry(from, words, i);
            put(to, &mut wider, i, old);
            i += 1;
        }
    }
    wider
}
