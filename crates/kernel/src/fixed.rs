//! Мировые координаты: одно число `i64`. Старшие 32 бита — номер блока, младшие — доля блока.
//!
//! `p >> 32` — тот же `int`, что в `BlockPos`, `p >> 36` — номер секции. Шаг сетки 2⁻³² блока одинаков у нуля и у
//! границы мира: физика в любой точке мира даёт одни и те же биты.
//!
//! Углы форм лежат на сетке в 1/256 блока («единица формы»). Шестнадцатые Minecraft попадают на неё точно.

use crate::guess::root_guess;

/// Двоичных знаков доли блока.
pub const FRAC: u32 = 32;
/// Один блок.
pub const BLOCK: i64 = 1 << FRAC;
/// Двоичных знаков единицы формы: 256 единиц в блоке.
pub const UNIT_BITS: u32 = 8;
/// Единиц формы в блоке.
pub const UNITS: i32 = 1 << UNIT_BITS;
/// Сдвиг из единиц формы в мировую координату.
pub const UNIT_SHIFT: u32 = FRAC - UNIT_BITS;
/// Дальше этого номера блока координат не бывает: граница мира Minecraft — 29 999 984.
pub const FAR: i32 = 1 << 25;

/// Точка или вектор в мировых координатах.
pub type Point = [i64; 3];

/// Номер блока, в котором лежит координата.
#[inline]
pub fn block(p: i64) -> i32
//@     ensures { result ≡ specs.floor p (2 ^ 32) }
{
    (p >> FRAC) as i32
}

/// Доля блока, 0..2³².
#[inline]
pub fn fraction(p: i64) -> u32
//@     ensures { pos result ≡ specs.rest p (2 ^ 32) }
{
    (p - from_block(block(p))) as u32
}

/// Номер секции 16³.
#[inline]
pub fn section(p: i64) -> i32
//@     ensures { result ≡ specs.floor p (2 ^ 36) }
{
    (p >> (FRAC + 4)) as i32
}

/// Координата начала блока.
#[inline]
pub const fn from_block(b: i32) -> i64
//@     ensures { result ≡ b *ℤ pos (2 ^ 32) }
{
    (b as i64) << FRAC
}

/// Единицы формы → координата.
#[inline]
pub fn from_units(u: i32) -> i64
//@     ensures { result ≡ u *ℤ pos (2 ^ 24) }
{
    (u as i64) << UNIT_SHIFT
}

/// Лежит ли точка внутри мира. За его пределами ядро ничего не обещает.
pub fn inside_world(p: Point) -> bool
//@     ensures { result ≡ true ↔ specs.Within (2 ^ 57) p }
{
    let limit = from_block(FAR);
    -limit < p[0] && p[0] < limit && -limit < p[1] && p[1] < limit && -limit < p[2] && p[2] < limit
}

/// Деление на 2ⁿ с округлением к ближайшему.
#[inline]
pub fn round_shift(v: i64, bits: u32) -> i64
//@     requires bits { 1 ≤ bits × bits ≤ 62 }
//@     requires fits { v +ℤ pos (2 ^ (bits - 1)) <ℤ pos (2 ^ 63) }
//@     ensures { result ≡ specs.floor (v +ℤ pos (2 ^ (bits - 1))) (2 ^ bits) }
{
    (v + (1 << (bits - 1))) >> bits
}

/// То же для 128-битного произведения.
#[inline]
pub fn round_shift_wide(v: i128, bits: u32) -> i64
//@     requires bits { 1 ≤ bits × bits ≤ 126 }
//@     requires fits { pos 0 -ℤ pos (2 ^ (62 + bits)) ≤ℤ v × v <ℤ pos (2 ^ (62 + bits)) }
//@     requires room { v +ℤ pos (2 ^ (bits - 1)) <ℤ pos (2 ^ 127) }
//@     ensures { result ≡ specs.floor (v +ℤ pos (2 ^ (bits - 1))) (2 ^ bits) }
{
    ((v + (1 << (bits - 1))) >> bits) as i64
}

/// Частное с округлением к ближайшему.
#[inline]
pub fn round_div(a: i64, b: i64) -> i64
//@     requires { pos 0 <ℤ b × b <ℤ pos (2 ^ 62) × pos 0 -ℤ pos (2 ^ 62) ≤ℤ a × a ≤ℤ pos (2 ^ 62) }
//@     ensures { specs.IsNearest a b result }
{
    if a >= 0 {
        (a + b / 2) / b
    } else {
        (a - b / 2) / b
    }
}

/// Целая часть квадратного корня.
///
/// Догадка дробная и потому быстрая, но на ответ она не влияет: поправка приводит к точному корню от любой.
pub fn isqrt(v: u64) -> u64
//@     ensures { result * result ≤ v × v < (result + 1) * (result + 1) }
{
    let mut root = root_guess(v);
    if root > 0xFFFF_FFFF {
        root = 0xFFFF_FFFF;
    }
    while root * root > v {
        root -= 1;
    }
    while v - root * root > 2 * root {
        root += 1;
    }
    root
}

#[inline]
pub fn sub(a: Point, b: Point) -> Point
//@     requires { specs.Within (2 ^ 62) a × specs.Within (2 ^ 62) b }
//@     ensures { result ≡ specs.minus a b }
{
    [a[0] - b[0], a[1] - b[1], a[2] - b[2]]
}

#[inline]
pub fn add(a: Point, b: Point) -> Point
//@     requires { specs.Within (2 ^ 62) a × specs.Within (2 ^ 62) b }
//@     ensures { result ≡ specs.plus a b }
{
    [a[0] + b[0], a[1] + b[1], a[2] + b[2]]
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::check::Random;

    #[test]
    fn block_number_is_floor() {
        assert_eq!(block(0), 0);
        assert_eq!(block(-1), -1, "чуть левее нуля — блок -1, как у BlockPos.containing");
        assert_eq!(block(from_block(-5)), -5);
        assert_eq!(block(from_block(-5) - 1), -6);
        assert_eq!(section(from_block(-1)), -1);
        assert_eq!(section(from_block(16)), 1);
        assert_eq!(section(from_block(15) + BLOCK - 1), 0);
    }

    #[test]
    fn block_and_fraction_restore_the_coordinate() {
        let mut r = Random::new(1);
        for _ in 0..100_000 {
            let b = r.range(-(FAR as i64), FAR as i64) as i32;
            let f = r.next() as u32;
            let p = from_block(b) + f as i64;
            assert_eq!((block(p), fraction(p)), (b, f));
        }
    }

    #[test]
    fn units_are_exact_at_the_world_border() {
        for u in 0..=UNITS {
            let p = from_block(29_999_984) + from_units(u);
            assert_eq!(p - from_block(29_999_984), from_units(u));
        }
        assert_eq!(from_units(UNITS), BLOCK);
        assert_eq!(from_units(16), BLOCK / 16, "шестнадцатая Minecraft — ровно 16 единиц");
    }

    #[test]
    fn square_root_is_the_floor() {
        let mut r = Random::new(2);
        for i in 0..100_000u64 {
            let v = if i < 1000 { i } else { r.next() >> (i % 60) };
            let s = isqrt(v);
            assert!(s * s <= v && (s as u128 + 1) * (s as u128 + 1) > v as u128, "корень из {v}");
        }
        assert_eq!(isqrt(u64::MAX), u32::MAX as u64);
    }

    #[test]
    fn rounding_goes_to_the_nearest() {
        assert_eq!((round_shift(5, 1), round_shift(4, 1), round_shift(-5, 1), round_shift(-6, 2)), (3, 2, -2, -1));
        assert_eq!((round_div(7, 2), round_div(-7, 2), round_div(6, 4), round_div(-1, 3)), (4, -4, 2, 0));
        assert_eq!(round_shift_wide(-(1i128 << 90) + 1, 60), -(1 << 30));
    }
}
