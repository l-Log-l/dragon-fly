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
fn mul(a: i32, b: i32) -> i64
//@     ensures { result ≡ a *ℤ b }
{
    a as i64 * b as i64
}

/// Четыре произведения вместе, снова в долях 2⁻³⁰.
#[inline]
fn blend(a: [i32; 4], b: [i32; 4]) -> i64
//@     requires { specs.AllAmong (2 ^ 30 + 2 ^ 4) a × specs.AllAmong (2 ^ 30 + 2 ^ 4) b }
//@     ensures { result ≡ specs.rounded (specs.scalar a b) }
{
    round_shift(mul(a[0], b[0]) + mul(a[1], b[1]) + mul(a[2], b[2]) + mul(a[3], b[3]), ROT)
}

/// Составляющая вектора, делённая на его длину.
#[inline]
fn share(part: i64, length: i64) -> i32
//@     requires { pos (2 ^ 28) ≤ℤ length × length ≤ℤ pos (2 ^ 31) × specs.Among (specs.size length) part }
//@     ensures { specs.IsNearest (part *ℤ pos (2 ^ 30)) length result × specs.Among (2 ^ 30) result }
{
    round_div(part * ROT_ONE as i64, length) as i32
}

/// Ряд 1 - t/d₇ (1 - t/d₆ (1 - …)): так считаются и синус, и косинус.
fn series(square: i64, divisors: [i64; 7]) -> i64
//@     requires { pos 0 ≤ℤ square × square ≤ℤ pos (5 * 2 ^ 28) × specs.AllBetween 2 255 divisors }
//@     ensures { pos (2 ^ 28) ≤ℤ result × result ≤ℤ pos (2 ^ 30) }
{
    let mut sum = ROT_ONE as i64;
    let mut i = 0;
    while i < 7 {
        sum = ROT_ONE as i64 - round_div(round_shift(square * sum, ROT), divisors[i]);
        i += 1;
    }
    sum
}

/// Элемент матрицы поворота вне диагонали: 2(ab + cd), поправленное на длину кватерниона.
#[inline]
fn twice(a: i32, b: i32, c: i32, d: i32, scale: i64) -> i32
//@     requires { pos 0 ≤ℤ scale × specs.scalar [ a, b, c, d ] [ a, b, c, d ] +ℤ scale ≤ℤ pos (2 ^ 61) }
//@     ensures { result ≡ specs.corrected (a *ℤ b +ℤ c *ℤ d) scale × specs.Among (2 ^ 30) result }
{
    round_shift_wide((mul(a, b) + mul(c, d)) as i128 * scale as i128, 3 * ROT - 1) as i32
}

/// Элемент на диагонали: 1 - 2(a² + b²). При повороте на 180° вычитается ровно 2, а это в `i32` не помещается.
#[inline]
fn rest(a: i32, b: i32, scale: i64) -> i32
//@     requires { pos 0 ≤ℤ scale × a *ℤ a +ℤ b *ℤ b +ℤ scale ≤ℤ pos (2 ^ 61) }
//@     ensures { result ≡ pos (2 ^ 30) -ℤ specs.corrected (a *ℤ a +ℤ b *ℤ b) scale × specs.Among (2 ^ 30) result }
{
    (ROT_ONE as i64 - round_shift_wide((mul(a, a) + mul(b, b)) as i128 * scale as i128, 3 * ROT - 1)) as i32
}

impl Quat {
    pub const IDENTITY: Quat = Quat { x: 0, y: 0, z: 0, w: ROT_ONE };

    /// Единичная ли длина. Округление сбивает её не больше чем на 8 единиц последнего знака.
    pub fn is_turn(self) -> bool
    //@     ensures { result ≡ true ↔ specs.IsTurn self }
    {
        let square = mul(self.x, self.x) as i128 + mul(self.y, self.y) as i128 + mul(self.z, self.z) as i128 + mul(self.w, self.w) as i128;
        (1 << 60) - (1 << 34) <= square && square <= (1 << 60) + (1 << 34)
    }

    /// Делает длину единичной. На входе она — от четверти до двух единиц поворота.
    pub fn normalized(v: [i64; 4]) -> Quat
    //@     requires { specs.IsLong (2 ^ 56) (2 ^ 62) v }
    //@     ensures { specs.IsTurn result }
    {
        let length = isqrt((v[0] * v[0] + v[1] * v[1] + v[2] * v[2] + v[3] * v[3]) as u64) as i64;
        Quat { x: share(v[0], length), y: share(v[1], length), z: share(v[2], length), w: share(v[3], length) }
    }

    /// Сначала поворот `other`, затем этот.
    pub fn after(self, other: Quat) -> Quat
    //@     requires { specs.IsTurn self × specs.IsTurn other }
    //@     ensures { specs.IsTurn result }
    {
        let (a, b) = (self, other);
        Quat::normalized([
            blend([a.w, a.x, a.y, -a.z], [b.x, b.w, b.z, b.y]),
            blend([a.w, -a.x, a.y, a.z], [b.y, b.z, b.w, b.x]),
            blend([a.w, a.x, -a.y, a.z], [b.z, b.y, b.x, b.w]),
            blend([a.w, -a.x, -a.y, -a.z], [b.w, b.x, b.y, b.z]),
        ])
    }

    /// Поворот на малый угол. `half` — ось, умноженная на половину угла в радианах; длина `half` не больше 1.
    ///
    /// Синус и косинус — свои ряды: системные отличаются в последнем бите на разных платформах.
    pub fn turn(half: [i32; 3]) -> Quat
    //@     requires { specs.IsLong 0 (5 * 2 ^ 58) half }
    //@     ensures { specs.IsTurn result }
    {
        let square = round_shift(mul(half[0], half[0]) + mul(half[1], half[1]) + mul(half[2], half[2]), ROT);
        // cos h = 1 - h²/2 (1 - h²/12 (1 - h²/30 ..)); sin h / h = 1 - h²/6 (1 - h²/20 (1 - h²/42 ..))
        let cosine = series(square, [182, 132, 90, 56, 30, 12, 2]);
        let ratio = series(square, [210, 156, 110, 72, 42, 20, 6]);
        Quat::normalized([
            round_shift(half[0] as i64 * ratio, ROT),
            round_shift(half[1] as i64 * ratio, ROT),
            round_shift(half[2] as i64 * ratio, ROT),
            cosine,
        ])
    }

    pub fn matrix(self) -> Mat3
    //@     requires { specs.IsTurn self }
    //@     ensures { specs.IsFrame result.m }
    {
        let Quat { x, y, z, w } = self;
        // Длина кватерниона известна только до округления. Множитель 2 - |q|² (это 1/|q|² с точностью до квадрата
        // остатка) возвращает столбцам единичную длину: ошибка остаётся лишь от округления самих чисел матрицы.
        let scale = (1i64 << 61) - (mul(x, x) + mul(y, y) + mul(z, z) + mul(w, w));
        Mat3 {
            m: [
                [rest(y, z, scale), twice(x, y, -w, z, scale), twice(x, z, w, y, scale)],
                [twice(x, y, w, z, scale), rest(x, z, scale), twice(y, z, -w, x, scale)],
                [twice(x, z, -w, y, scale), twice(y, z, w, x, scale), rest(x, y, scale)],
            ],
        }
    }
}

/// Сумма трёх произведений.
#[inline]
fn dot(a: [i32; 3], b: [i32; 3]) -> i64
//@     requires { specs.AllAmong (2 ^ 31) a × specs.AllAmong (2 ^ 30) b }
//@     ensures { result ≡ specs.scalar a b }
{
    mul(a[0], b[0]) + mul(a[1], b[1]) + mul(a[2], b[2])
}

/// Строка матрицы на вектор мира.
#[inline]
fn across(row: [i32; 3], v: Point) -> i64
//@     requires { specs.AllAmong (2 ^ 31) row × specs.AllAmong (2 ^ 58) v }
//@     ensures { result ≡ specs.rounded (specs.scalar row v) × specs.Among (2 ^ 61) result }
{
    round_shift_wide(row[0] as i128 * v[0] as i128 + row[1] as i128 * v[1] as i128 + row[2] as i128 * v[2] as i128, ROT)
}

/// То же для вектора в единицах формы.
#[inline]
fn reached(row: [i32; 3], v: [i32; 3]) -> i64
//@     requires { specs.AllAmong (2 ^ 31) row × specs.AllAmong (2 ^ 25) v }
//@     ensures { result ≡ specs.floor (specs.scalar row v +ℤ pos (2 ^ 5)) (2 ^ 6) × specs.Among (2 ^ 53) result }
{
    round_shift(dot(row, v), ROT + UNIT_BITS - FRAC)
}

/// Строка произведения матриц: `by` — столбцы второй.
#[inline]
fn joined(row: [i32; 3], by: &[[i32; 3]; 3]) -> [i32; 3]
//@     requires { specs.IsUnitRow row × specs.AreUnits by.now }
//@     ensures { result ≡ specs.crossed row by.now }
{
    [
        round_shift(dot(row, by[0]), ROT) as i32,
        round_shift(dot(row, by[1]), ROT) as i32,
        round_shift(dot(row, by[2]), ROT) as i32,
    ]
}

#[inline]
fn is_part(v: i32) -> bool
//@     ensures { result ≡ true ↔ specs.Among (2 ^ 30) v }
{
    -ROT_ONE <= v && v <= ROT_ONE
}

/// Не длиннее ли единицы строка матрицы.
fn is_unit(row: [i32; 3]) -> bool
//@     ensures { result ≡ true → specs.IsUnitRow row }
{
    let [a, b, c] = row;
    if !is_part(a) || !is_part(b) || !is_part(c) {
        return false;
    }
    mul(a, a) as i128 + mul(b, b) as i128 + mul(c, c) as i128 <= (1 << 60) + (1 << 32)
}

impl Mat3 {
    pub const IDENTITY: Mat3 = Mat3 { m: [[ROT_ONE, 0, 0], [0, ROT_ONE, 0], [0, 0, ROT_ONE]] };

    /// Не растягивает ли матрица: ни строка, ни столбец не длиннее единицы. Спрашивать у той, что пришла снаружи.
    pub fn is_frame(&self) -> bool
    //@     ensures { result ≡ true → specs.IsFrame self.now.m }
    {
        let by = self.transposed().m;
        is_unit(self.m[0]) && is_unit(self.m[1]) && is_unit(self.m[2]) && is_unit(by[0]) && is_unit(by[1]) && is_unit(by[2])
    }

    pub fn transposed(&self) -> Mat3
    //@     ensures exact { result.m ≡ specs.flipped self.now.m }
    //@     ensures unit { specs.IsFrame self.now.m → specs.IsFrame result.m }
    {
        let m = &self.m;
        Mat3 { m: [[m[0][0], m[1][0], m[2][0]], [m[0][1], m[1][1], m[2][1]], [m[0][2], m[1][2], m[2][2]]] }
    }

    /// Произведение: сначала `other`, затем эта матрица.
    pub fn after(&self, other: &Mat3) -> Mat3
    //@     requires { specs.IsFrame self.now.m × specs.IsFrame other.now.m }
    //@     ensures { result.m ≡ specs.composed self.now.m other.now.m }
    {
        let by = other.transposed().m;
        Mat3 { m: [joined(self.m[0], &by), joined(self.m[1], &by), joined(self.m[2], &by)] }
    }

    /// Вектор длиной до 2²⁶ блоков: от края мира до края.
    pub fn apply(&self, v: Point) -> Point
    //@     requires { specs.AllAmong (2 ^ 58) v }
    //@     ensures { result ≡ specs.turned self.now.m v × specs.AllAmong (2 ^ 61) result }
    {
        [across(self.m[0], v), across(self.m[1], v), across(self.m[2], v)]
    }

    /// Вектор в единицах формы, до 2²⁵ единиц, в мировые координаты: это вдвое дальше края самого большого тела.
    #[inline]
    pub fn apply_units(&self, v: [i32; 3]) -> Point
    //@     requires { specs.AllAmong (2 ^ 25) v }
    //@     ensures { result ≡ specs.placed self.now.m v × specs.AllAmong (2 ^ 53) result }
    {
        [reached(self.m[0], v), reached(self.m[1], v), reached(self.m[2], v)]
    }
}

impl Pose {
    pub fn frame(&self) -> Frame
    //@     requires { specs.IsTurn self.now.rot }
    //@     ensures { result.at ≡ self.now.at × specs.IsFrame result.axes.m }
    {
        Frame { at: self.at, axes: self.rot.matrix() }
    }
}

impl Frame {
    /// Сам мир: рельеф — тело с этой позой.
    pub const WORLD: Frame = Frame { at: [0; 3], axes: Mat3::IDENTITY };

    /// Точка тела → точка мира.
    pub fn point(&self, local: Point) -> Point
    //@     requires { specs.Within (2 ^ 62) self.now.at × specs.AllAmong (2 ^ 58) local }
    //@     ensures { result ≡ specs.plus self.now.at (specs.turned self.now.axes.m local) }
    {
        add(self.at, self.axes.apply(local))
    }

    /// Точка тела в единицах формы → точка мира.
    #[inline]
    pub fn point_units(&self, local: [i32; 3]) -> Point
    //@     requires { specs.Within (2 ^ 62) self.now.at × specs.AllAmong (2 ^ 25) local }
    //@     ensures { result ≡ specs.plus self.now.at (specs.placed self.now.axes.m local) }
    {
        add(self.at, self.axes.apply_units(local))
    }

    /// Точка мира → точка тела.
    pub fn local(&self, world: Point) -> Point
    //@     requires { specs.Within (2 ^ 57) self.now.at × specs.Within (2 ^ 57) world }
    //@     ensures { result ≡ specs.turned (specs.flipped self.now.axes.m) (specs.minus world self.now.at) }
    {
        self.axes.transposed().apply(sub(world, self.at))
    }

    /// Эта система, увиденная из `base`.
    pub fn seen_from(&self, base: &Frame) -> Frame
    //@     requires near { specs.Within (2 ^ 57) self.now.at × specs.Within (2 ^ 57) base.now.at }
    //@     requires firm { specs.IsFrame self.now.axes.m × specs.IsFrame base.now.axes.m }
    //@     ensures at { result.at ≡ specs.turned (specs.flipped base.now.axes.m) (specs.minus self.now.at base.now.at) }
    //@     ensures axes { result.axes.m ≡ specs.composed (specs.flipped base.now.axes.m) self.now.axes.m }
    {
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
