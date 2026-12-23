//! Повороты и позы в целых числах.
//!
//! Кватернион и столбцы матрицы — доли 2⁻³⁰. Поза тела хранит мировую точку его локального нуля, а не центра масс:
//! поставленный или снятый блок сдвигает центр масс, но не сдвигает ни одного другого блока.

use crate::fixed::{add, isqrt, round_div, round_shift, round_shift_wide, sub, Point, FRAC, UNIT_BITS};

/// Двоичных знаков поворота.
pub const ROT: u32 = 30;
/// Единица поворота.
pub const ROT_ONE: i32 = 1 << ROT;

/// Поворот: единичный кватернион.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Quat {
    pub x: i32,
    pub y: i32,
    pub z: i32,
    pub w: i32,
}

/// Матрица поворота: `m[строка][столбец]`, столбцы — оси тела в осях мира.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Mat3 {
    pub m: [[i32; 3]; 3],
}

/// Поза: где стоит локальный ноль тела и как тело повёрнуто.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Pose {
    pub at: Point,
    pub rot: Quat,
}

/// Поза с готовой матрицей. Одна система координат относительно другой.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Frame {
    pub at: Point,
    pub axes: Mat3,
}

#[inline]
fn mul(a: i32, b: i32) -> i64 {
    a as i64 * b as i64
}

impl Quat {
    pub const IDENTITY: Quat = Quat { x: 0, y: 0, z: 0, w: ROT_ONE };

    /// Делает длину единичной. Длина на входе — меньше двух единиц поворота, хотя бы одна составляющая не ноль.
    pub fn normalized(v: [i64; 4]) -> Quat {
        let mut square = 0u64;
        for c in v {
            square += (c * c) as u64;
        }
        let length = isqrt(square).max(1) as i64;
        let scaled = [
            round_div(v[0] << ROT, length),
            round_div(v[1] << ROT, length),
            round_div(v[2] << ROT, length),
            round_div(v[3] << ROT, length),
        ];
        Quat { x: scaled[0] as i32, y: scaled[1] as i32, z: scaled[2] as i32, w: scaled[3] as i32 }
    }

    /// Сначала поворот `other`, затем этот.
    pub fn after(self, other: Quat) -> Quat {
        let (a, b) = (self, other);
        let x = mul(a.w, b.x) + mul(a.x, b.w) + mul(a.y, b.z) - mul(a.z, b.y);
        let y = mul(a.w, b.y) - mul(a.x, b.z) + mul(a.y, b.w) + mul(a.z, b.x);
        let z = mul(a.w, b.z) + mul(a.x, b.y) - mul(a.y, b.x) + mul(a.z, b.w);
        let w = mul(a.w, b.w) - mul(a.x, b.x) - mul(a.y, b.y) - mul(a.z, b.z);
        Quat::normalized([round_shift(x, ROT), round_shift(y, ROT), round_shift(z, ROT), round_shift(w, ROT)])
    }

    /// Поворот на малый угол. `half` — ось, умноженная на половину угла в радианах; длина `half` не больше 1.
    ///
    /// Синус и косинус — свои ряды: системные отличаются в последнем бите на разных платформах.
    pub fn turn(half: [i32; 3]) -> Quat {
        let square = round_shift(mul(half[0], half[0]) + mul(half[1], half[1]) + mul(half[2], half[2]), ROT);
        let one = ROT_ONE as i64;
        // cos h = 1 - h²/2 (1 - h²/12 (1 - h²/30 ..)); sin h / h = 1 - h²/6 (1 - h²/20 (1 - h²/42 ..))
        let mut cosine = one;
        for divisor in [182, 132, 90, 56, 30, 12, 2] {
            cosine = one - round_div(round_shift(square * cosine, ROT), divisor);
        }
        let mut ratio = one;
        for divisor in [210, 156, 110, 72, 42, 20, 6] {
            ratio = one - round_div(round_shift(square * ratio, ROT), divisor);
        }
        Quat::normalized([
            round_shift(half[0] as i64 * ratio, ROT),
            round_shift(half[1] as i64 * ratio, ROT),
            round_shift(half[2] as i64 * ratio, ROT),
            cosine,
        ])
    }

    pub fn matrix(self) -> Mat3 {
        let Quat { x, y, z, w } = self;
        // Длина кватерниона известна только до округления. Множитель 2 - |q|² (это 1/|q|² с точностью до квадрата
        // остатка) возвращает столбцам единичную длину: ошибка остаётся лишь от округления самих чисел матрицы.
        let one = 1i64 << (2 * ROT);
        let scale = 2 * one - (mul(x, x) + mul(y, y) + mul(z, z) + mul(w, w));
        let twice = |v: i64| round_shift_wide(v as i128 * scale as i128, 3 * ROT - 1) as i32;
        // при повороте на 180° вычитается ровно 2, а это уже не помещается в `i32`
        let rest = |v: i64| (ROT_ONE as i64 - round_shift_wide(v as i128 * scale as i128, 3 * ROT - 1) as i64) as i32;
        Mat3 {
            m: [
                [rest(mul(y, y) + mul(z, z)), twice(mul(x, y) - mul(w, z)), twice(mul(x, z) + mul(w, y))],
                [twice(mul(x, y) + mul(w, z)), rest(mul(x, x) + mul(z, z)), twice(mul(y, z) - mul(w, x))],
                [twice(mul(x, z) - mul(w, y)), twice(mul(y, z) + mul(w, x)), rest(mul(x, x) + mul(y, y))],
            ],
        }
    }
}

impl Mat3 {
    pub const IDENTITY: Mat3 = Mat3 { m: [[ROT_ONE, 0, 0], [0, ROT_ONE, 0], [0, 0, ROT_ONE]] };

    pub fn transposed(&self) -> Mat3 {
        let m = &self.m;
        Mat3 { m: [[m[0][0], m[1][0], m[2][0]], [m[0][1], m[1][1], m[2][1]], [m[0][2], m[1][2], m[2][2]]] }
    }

    /// Произведение: сначала `other`, затем эта матрица.
    pub fn after(&self, other: &Mat3) -> Mat3 {
        let mut out = [[0i32; 3]; 3];
        for i in 0..3 {
            for j in 0..3 {
                let mut sum = 0i64;
                for k in 0..3 {
                    sum += mul(self.m[i][k], other.m[k][j]);
                }
                out[i][j] = round_shift(sum, ROT) as i32;
            }
        }
        Mat3 { m: out }
    }

    /// Вектор длиной до 2³¹ блоков.
    pub fn apply(&self, v: Point) -> Point {
        let mut out = [0i64; 3];
        for i in 0..3 {
            let mut sum = 0i128;
            for k in 0..3 {
                sum += self.m[i][k] as i128 * v[k] as i128;
            }
            out[i] = round_shift_wide(sum, ROT);
        }
        out
    }

    /// Вектор в единицах формы, до 2²⁰ единиц (4096 блоков), в мировые координаты.
    #[inline]
    pub fn apply_units(&self, v: [i32; 3]) -> Point {
        let row = |i: usize| {
            round_shift(mul(self.m[i][0], v[0]) + mul(self.m[i][1], v[1]) + mul(self.m[i][2], v[2]), ROT + UNIT_BITS - FRAC)
        };
        [row(0), row(1), row(2)]
    }
}

impl Pose {
    pub fn frame(&self) -> Frame {
        Frame { at: self.at, axes: self.rot.matrix() }
    }
}

impl Frame {
    /// Сам мир: рельеф — тело с этой позой.
    pub const WORLD: Frame = Frame { at: [0; 3], axes: Mat3::IDENTITY };

    /// Точка тела → точка мира.
    pub fn point(&self, local: Point) -> Point {
        add(self.at, self.axes.apply(local))
    }

    /// Точка тела в единицах формы → точка мира.
    #[inline]
    pub fn point_units(&self, local: [i32; 3]) -> Point {
        add(self.at, self.axes.apply_units(local))
    }

    /// Точка мира → точка тела.
    pub fn local(&self, world: Point) -> Point {
        self.axes.transposed().apply(sub(world, self.at))
    }

    /// Эта система, увиденная из `base`.
    pub fn seen_from(&self, base: &Frame) -> Frame {
        let back = base.axes.transposed();
        Frame { at: back.apply(sub(self.at, base.at)), axes: back.after(&self.axes) }
    }
}

#[cfg(test)]
pub mod tests {
    use super::*;
    use crate::check::Random;
    use crate::fixed::{from_block, BLOCK};

    fn float(v: i32) -> f64 {
        v as f64 / ROT_ONE as f64
    }

    pub fn random_rotation(r: &mut Random) -> Quat {
        loop {
            let v = [r.signed(), r.signed(), r.signed(), r.signed()];
            let n = v.iter().map(|c| c * c).sum::<f64>();
            if n > 0.01 && n < 1.0 {
                return Quat::normalized(v.map(|c| (c * ROT_ONE as f64) as i64));
            }
        }
    }

    #[test]
    fn half_turns_fit() {
        for (x, y, z) in [(1.0, 0.0, 0.0), (0.0, 1.0, 0.0), (0.0, 0.0, 1.0), (0.6, 0.8, 0.0), (0.0, 0.6, -0.8)] {
            for off in -3..=3 {
                let q = Quat::normalized([x, y, z, 0.0].map(|c: f64| (c * ROT_ONE as f64) as i64 + off));
                let m = q.matrix().m;
                let trace: f64 = (0..3).map(|i| float(m[i][i])).sum();
                assert!((trace + 1.0).abs() < 1e-8, "{q:?} → {m:?}");
            }
        }
    }

    #[test]
    fn matrix_stays_orthonormal() {
        let mut r = Random::new(3);
        for _ in 0..20_000 {
            let m = random_rotation(&mut r).matrix();
            for i in 0..3 {
                for j in 0..3 {
                    let dot: f64 = (0..3).map(|k| float(m.m[k][i]) * float(m.m[k][j])).sum();
                    let want = if i == j { 1.0 } else { 0.0 };
                    // каждое число округлено на половину единицы 2⁻³⁰, сумма модулей столбца не больше √3
                    assert!((dot - want).abs() < 1.7e-9, "столбцы {i} и {j}: {dot}");
                }
            }
        }
    }

    #[test]
    fn small_turn_has_the_exact_angle() {
        let mut r = Random::new(4);
        for _ in 0..20_000 {
            let axis = [r.signed(), r.signed(), r.signed()];
            let length = axis.iter().map(|c| c * c).sum::<f64>().sqrt();
            let half = (r.signed().abs() * 0.999).max(1e-3);
            if length < 0.05 {
                continue;
            }
            let q = Quat::turn(axis.map(|c| (c / length * half * ROT_ONE as f64) as i32));
            let got = (float(q.x).powi(2) + float(q.y).powi(2) + float(q.z).powi(2)).sqrt().atan2(float(q.w));
            assert!((got - half).abs() < 1e-8, "нужно {half}, вышло {got}");
        }
        assert_eq!(Quat::turn([0; 3]), Quat::IDENTITY, "без вращения поза не меняется ни на бит");
    }

    #[test]
    fn a_million_turns_do_not_drift() {
        // тысяча секунд вращения шагами по 1/1000 оборота: после целого числа оборотов тело стоит, как стояло
        let step = Quat::turn([0, (std::f64::consts::PI / 1000.0 * ROT_ONE as f64).round() as i32, 0]);
        let mut q = Quat::IDENTITY;
        for _ in 0..1_000_000 {
            q = step.after(q);
        }
        let away = (float(q.x).powi(2) + float(q.y).powi(2) + float(q.z).powi(2)).sqrt();
        assert!(away < 2e-3, "увело на {away} рад за тысячу оборотов");
        let length = (float(q.x).powi(2) + float(q.y).powi(2) + float(q.z).powi(2) + float(q.w).powi(2)).sqrt();
        assert!((length - 1.0).abs() < 4e-9);
    }

    #[test]
    fn point_returns_home() {
        let mut r = Random::new(5);
        for _ in 0..20_000 {
            let at = [0; 3].map(|_| r.range(-29_000_000, 29_000_000) * BLOCK + r.range(0, BLOCK));
            let frame = Pose { at, rot: random_rotation(&mut r) }.frame();
            let local = [0; 3].map(|_| r.range(-64 * BLOCK, 64 * BLOCK));
            let back = frame.local(frame.point(local));
            for i in 0..3 {
                // 192 блока (сумма модулей) × 1,7e-9 плюс два округления
                assert!((back[i] - local[i]).abs() < 1410, "ошибка {} из 2^32 блока", back[i] - local[i]);
            }
        }
    }

    #[test]
    fn far_from_origin_nothing_changes() {
        let mut r = Random::new(6);
        let far = [from_block(29_999_000), from_block(-60), from_block(-29_999_000)];
        for _ in 0..10_000 {
            let rot = random_rotation(&mut r);
            let near = Pose { at: [123, 456, 789], rot }.frame();
            let away = Pose { at: add(far, near.at), rot }.frame();
            let local = [0; 3].map(|_| r.range(-(1 << 19), 1 << 19) as i32);
            assert_eq!(sub(away.point_units(local), far), near.point_units(local), "биты те же, что у нуля");
        }
    }

    #[test]
    fn seen_from_agrees_with_the_long_way() {
        let mut r = Random::new(7);
        for _ in 0..10_000 {
            let place = |r: &mut Random| [0; 3].map(|_| r.range(-100 * BLOCK, 100 * BLOCK));
            let a = Pose { at: place(&mut r), rot: random_rotation(&mut r) }.frame();
            let b = Pose { at: place(&mut r), rot: random_rotation(&mut r) }.frame();
            let local = [0; 3].map(|_| r.range(-4096, 4096) as i32);
            let direct = a.seen_from(&b).point_units(local);
            let long = b.local(a.point_units(local));
            for i in 0..3 {
                assert!((direct[i] - long[i]).abs() < 3000, "{} из 2^32 блока", direct[i] - long[i]);
            }
        }
        let f = Pose { at: [5 * BLOCK, 0, 0], rot: random_rotation(&mut r) }.frame();
        assert_eq!(f.seen_from(&Frame::WORLD), f, "из мира тело видно ровно так, как оно стоит");
    }
}
