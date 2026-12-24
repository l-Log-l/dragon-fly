//! Маски секции: по биту на клетку.
//!
//! Признаков у клетки несколько — целый блок, неполный блок, жидкость, — и все собираются за один проход: у каждого своя
//! шестнадцатая часть слова, поэтому клетка добавляется одним сдвигом.

use crate::packed::CELLS;

//@ ghost { from native.Bits use test_bit };
//@ ghost { from native.List use get_or };

/// Строк в секции.
pub const ROWS: usize = CELLS / 16;

/// Клетки строками вдоль X: бит `x` строки `y * 16 + z`.
pub type Rows = [u16; ROWS];

/// По слову на строку: признак номер `lane` клетки `x` — бит `lane * 16 + x`. В `marks` — признаки записей палитры: у каждой
/// биты 0, 16, 32 и 48.
pub fn gather(entries: &[u32; CELLS], marks: &[u64]) -> [u64; ROWS]
//@     requires { (k : ℕ) → k < 4096 → get_or entries.now k 0 < length marks.now }
//@     requires { (k : ℕ) → specs.IsMark (get_or marks.now k 0) }
//@     ensures { (lane i : ℕ) → lane < 4 → i < 4096 → test_bit (get_or result (i / 16) 0) (lane * 16 + i % 16) ≡ test_bit (get_or marks.now (get_or entries.now i 0) 0) (lane * 16) }
{
    let mut all = [0; ROWS];
    let mut row = 0;
    while row < ROWS {
        let mut bits = 0;
        let mut x = 0;
        while x < 16 {
            bits |= marks[entries[row * 16 + x] as usize] << x;
            x += 1;
        }
        all[row] = bits;
        row += 1;
    }
    all
}
