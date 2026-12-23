//! Мировые координаты: одно число `i64`. Старшие 32 бита — номер блока, младшие — доля блока.
//!
//! `p >> 32` — тот же `int`, что в `BlockPos`, `p >> 36` — номер секции. Шаг сетки 2⁻³² блока одинаков у нуля и у
//! границы мира: физика в любой точке мира даёт одни и те же биты.
//!
//! Углы форм лежат на сетке в 1/256 блока («единица формы»). Шестнадцатые Minecraft попадают на неё точно.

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
pub fn block(p: i64) -> i32 {
    (p >> FRAC) as i32
}

/// Доля блока, 0..2³².
#[inline]
pub fn fraction(p: i64) -> u32 {
    p as u32
}

/// Номер секции 16³.
#[inline]
pub fn section(p: i64) -> i32 {
    (p >> (FRAC + 4)) as i32
}

/// Координата начала блока.
#[inline]
pub fn from_block(b: i32) -> i64 {
    (b as i64) << FRAC
}

/// Единицы формы → координата.
#[inline]
pub fn from_units(u: i32) -> i64 {
    (u as i64) << UNIT_SHIFT
}

/// Лежит ли точка внутри мира. За его пределами ядро ничего не обещает.
pub fn inside_world(p: Point) -> bool {
    let limit = from_block(FAR);
    p[0].abs() < limit && p[1].abs() < limit && p[2].abs() < limit
}

/// Деление на 2ⁿ с округлением к ближайшему.
#[inline]
pub fn round_shift(v: i64, bits: u32) -> i64 {
    (v + (1 << (bits - 1))) >> bits
}

/// То же для 128-битного произведения.
#[inline]
pub fn round_shift_wide(v: i128, bits: u32) -> i64 {
    ((v + (1 << (bits - 1))) >> bits) as i64
}

/// Частное с округлением к ближайшему; делитель больше нуля.
#[inline]
pub fn round_div(a: i64, b: i64) -> i64 {
    if a >= 0 {
        (a + b / 2) / b
    } else {
        (a - b / 2) / b
    }
}

/// Целая часть квадратного корня.
pub fn isqrt(v: u64) -> u64 {
    let mut rest = v;
    let mut root = 0u64;
    let mut bit = 1u64 << 62;
    while bit > rest {
        bit >>= 2;
    }
    while bit != 0 {
        if rest >= root + bit {
            rest -= root + bit;
            root = (root >> 1) + bit;
        } else {
            root >>= 1;
        }
        bit >>= 2;
    }
    root
}

#[inline]
pub fn sub(a: Point, b: Point) -> Point {
    [a[0] - b[0], a[1] - b[1], a[2] - b[2]]
}

#[inline]
pub fn add(a: Point, b: Point) -> Point {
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
