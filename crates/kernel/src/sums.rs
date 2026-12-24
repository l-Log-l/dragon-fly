//! Суммы масс — целые и точные.
//!
//! Поставил блок и снял — сумма вернулась к прежней до последнего бита: дробные суммы так не умеют, и у давно живущих
//! построек центр масс уползает. Центр масс и момент инерции выводятся из сумм одним делением, поэтому ошибка в них не
//! копится: она не больше половины последнего знака у центра и единицы у инерции, сколько бы блоков ни сменилось.

use crate::fixed::{Point, UNIT_SHIFT};

/// Мировых долей блока в единице формы.
const GRAIN: i128 = 1 << UNIT_SHIFT;

/// Суммы относительно угла (клетки, секции или тела), длины — в единицах формы.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default)]
pub struct Sums {
    pub mass: i64,
    /// Σ m·x, Σ m·y, Σ m·z.
    pub first: [i128; 3],
    /// Σ m·x², y², z², затем yz, zx, xy: у оси `a` смешанный момент — двух других осей.
    pub second: [i128; 6],
}

/// Масса, центр масс и момент инерции тела.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Body {
    /// В 1/4096 кг.
    pub mass: i64,
    /// Центр масс в координатах тела.
    pub center: Point,
    /// Тензор вокруг центра масс: xx, yy, zz, yz, zx, xy; 1/4096 кг × (1/256 блока)².
    pub inertia: [i128; 6],
}

#[inline]
fn among(value: i128, most: i128) -> bool
//@     requires { pos 0 ≤ℤ most × most ≤ℤ pos (2 ^ 124) }
//@     ensures { result ≡ true ↔ specs.Among (specs.size most) value }
{
    -most <= value && value <= most
}

fn among3(v: [i128; 3], most: i128) -> bool
//@     requires { pos 0 ≤ℤ most × most ≤ℤ pos (2 ^ 124) }
//@     ensures { result ≡ true → specs.AllAmong (specs.size most) v }
{
    if !among(v[0], most) || !among(v[1], most) || !among(v[2], most) {
        return false;
    }
    true
}

impl Sums {
    /// Могли ли такие суммы получиться из масс не дальше `reach` от начала. Спрашивать у того, что пришло снаружи:
    /// остальной счёт верит суммам на слово.
    pub fn in_reach(&self, reach: i64) -> bool
//@     requires { pos 0 ≤ℤ reach × reach ≤ℤ pos (2 ^ 31) }
//@     ensures { result ≡ true → specs.InReach (specs.size reach) self.now.mass self.now.first self.now.second }
    {
        if self.mass < 0 || self.mass >= 1 << 62 {
            return false;
        }
        let near = self.mass as i128 * reach as i128;
        let far = near * reach as i128;
        let [xx, yy, zz, yz, zx, xy] = self.second;
        if !among3(self.first, near) || !among3([xx, yy, zz], far) || !among3([yz, zx, xy], far) {
            return false;
        }
        true
    }

    /// Те же массы, но расстояния считаются от точки, лежащей на `by` раньше.
    pub fn moved(&self, by: [i64; 3]) -> Sums
//@     requires { specs.InReach (2 ^ 31) self.now.mass self.now.first self.now.second × specs.AllAmong (2 ^ 31) by }
//@     ensures mass { result.mass ≡ self.now.mass }
//@     ensures first { result.first ≡ specs.first_moved self.now.mass self.now.first by }
//@     ensures second { result.second ≡ specs.second_moved self.now.mass self.now.first self.now.second by }
    {
        let m = self.mass as i128;
        let by = [by[0] as i128, by[1] as i128, by[2] as i128];
        Sums { mass: self.mass, first: first_moved(m, self.first, by), second: second_moved(m, self.first, self.second, by) }
    }

    pub fn add(&mut self, other: &Sums)
//@     requires { specs.InReach (2 ^ 31) self.old.mass self.old.first self.old.second × specs.InReach (2 ^ 31) other.now.mass other.now.first other.now.second }
//@     ensures mass { self.new.mass ≡ self.old.mass +ℤ other.now.mass }
//@     ensures first { self.new.first ≡ specs.plus self.old.first other.now.first }
//@     ensures second { self.new.second ≡ specs.plus self.old.second other.now.second }
    {
        self.mass += other.mass;
        self.first = plus3(self.first, other.first);
        self.second = plus6(self.second, other.second);
    }

    /// Масса, центр и инерция. `None`, если массы нет.
    pub fn body(&self) -> Option<Body>
//@     requires { specs.InReach (2 ^ 30) self.now.mass self.now.first self.now.second }
//@     ensures none { result ≡ None ↔ self.now.mass ≡ pos 0 }
//@     ensures center { (it : _) → result ≡ Some it → specs.IsCenter self.now.mass self.now.first it.center }
//@     ensures inertia { (it : _) → result ≡ Some it → specs.IsInertia self.now.mass self.now.first self.now.second it.inertia }
    {
        if self.mass <= 0 {
            return None;
        }
        let m = self.mass as i128;
        let ([x, y, z], [xx, yy, zz, yz, zx, xy]) = (self.first, self.second);
        let (xx, yy, zz) = (spread(m, x, x, xx), spread(m, y, y, yy), spread(m, z, z, zz));
        Some(Body {
            mass: self.mass,
            center: [center(m, x), center(m, y), center(m, z)],
            inertia: [yy + zz, zz + xx, xx + yy, -spread(m, y, z, yz), -spread(m, z, x, zx), -spread(m, x, y, xy)],
        })
    }
}

/// Частное с округлением к ближайшему; половина — всегда вверх. Поэтому сдвиг начала координат на целое число единиц
/// сдвигает и ответ ровно на столько же.
#[inline]
fn round(a: i128, b: i128) -> i128
//@     requires { pos 0 <ℤ b × b <ℤ pos (2 ^ 62) × specs.Among (2 ^ 126) a }
//@     ensures { specs.IsNearest a b result }
{
    (a + b / 2).div_euclid(b)
}

/// Центр масс по одной оси, в мировых долях блока: Σ m·x / Σ m.
fn center(m: i128, first: i128) -> i64
//@     requires { pos 0 <ℤ m × m <ℤ pos (2 ^ 62) × specs.Among (specs.size m * 2 ^ 30) first }
//@     ensures { specs.IsNearest (first *ℤ pos (2 ^ 24)) m result }
{
    // сначала ближайший узел сетки форм, потом доля между узлами: так произведения помещаются в 128 бит
    let near = round(first, m);
    let left = first - m * near;
    (near * GRAIN + round(left * GRAIN, m)) as i64
}

/// Σ m·b·c вокруг центра масс — по суммам вокруг начала координат (теорема Гюйгенса — Штейнера).
fn spread(m: i128, b: i128, c: i128, bc: i128) -> i128
//@     requires { pos 0 <ℤ m × m <ℤ pos (2 ^ 62) × specs.Among (specs.size m * 2 ^ 30) b × specs.Among (specs.size m * 2 ^ 30) c × specs.Among (specs.size m * 2 ^ 60) bc }
//@     ensures nearest { specs.IsNearest (specs.spread m b c bc) m result }
//@     ensures small { specs.Among (2 ^ 125) result }
{
    // считать от ближайшего к центру узла сетки: тогда квадраты остаются малыми и точными
    let (at_b, at_c) = (round(b, m), round(c, m));
    let (left_b, left_c) = (b - m * at_b, c - m * at_c);
    product(m, b, c, bc, -at_b, -at_c) - round(left_b * left_c, m)
}

#[inline]
fn plus3(a: [i128; 3], b: [i128; 3]) -> [i128; 3]
//@     requires { specs.AllAmong (2 ^ 125) a × specs.AllAmong (2 ^ 125) b }
//@     ensures { result ≡ specs.plus a b }
{
    [a[0] + b[0], a[1] + b[1], a[2] + b[2]]
}

#[inline]
fn plus6(a: [i128; 6], b: [i128; 6]) -> [i128; 6]
//@     requires { specs.AllAmong (2 ^ 125) a × specs.AllAmong (2 ^ 125) b }
//@     ensures { result ≡ specs.plus a b }
{
    [a[0] + b[0], a[1] + b[1], a[2] + b[2], a[3] + b[3], a[4] + b[4], a[5] + b[5]]
}

#[inline]
fn first_moved(m: i128, first: [i128; 3], by: [i128; 3]) -> [i128; 3]
//@     requires { specs.Among (2 ^ 62) m × specs.AllAmong (2 ^ 93) first × specs.AllAmong (2 ^ 31) by }
//@     ensures { result ≡ specs.first_moved m first by }
{
    [first[0] + m * by[0], first[1] + m * by[1], first[2] + m * by[2]]
}

#[inline]
fn second_moved(m: i128, first: [i128; 3], second: [i128; 6], by: [i128; 3]) -> [i128; 6]
//@     requires { specs.Among (2 ^ 62) m × specs.AllAmong (2 ^ 93) first × specs.AllAmong (2 ^ 124) second × specs.AllAmong (2 ^ 31) by }
//@     ensures { result ≡ specs.second_moved m first second by }
{
    let ([x, y, z], [fx, fy, fz]) = (by, first);
    [
        product(m, fx, fx, second[0], x, x),
        product(m, fy, fy, second[1], y, y),
        product(m, fz, fz, second[2], z, z),
        product(m, fy, fz, second[3], y, z),
        product(m, fz, fx, second[4], z, x),
        product(m, fx, fy, second[5], x, y),
    ]
}

/// Σ m·(b + db)·(c + dc) по Σ m·b, Σ m·c и Σ m·b·c.
#[inline]
fn product(m: i128, b: i128, c: i128, bc: i128, db: i128, dc: i128) -> i128
//@     requires { specs.Among (2 ^ 62) m × specs.Among (2 ^ 93) b × specs.Among (2 ^ 93) c × specs.Among (2 ^ 124) bc × specs.Among (2 ^ 31) db × specs.Among (2 ^ 31) dc }
//@     ensures { result ≡ specs.product_moved m b c bc db dc }
{
    bc + db * c + dc * b + m * db * dc
}

/// Объём формы и его моменты, набранные коробками. Без деления, поэтому ∫x удвоен, ∫x² утроен, а ∫y·z учетверён.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default)]
pub struct Solid {
    volume: i128,
    first: [i128; 3],
    second: [i128; 6],
}

impl Solid {
    /// Прибавляет коробку от `low` до `high`, в единицах формы.
    pub fn grow(&mut self, low: [i16; 3], high: [i16; 3])
//@     requires { specs.IsBox low high × specs.IsSolid self.old.volume self.old.first self.old.second }
//@     ensures volume { self.new.volume ≡ self.old.volume +ℤ specs.volume low high }
//@     ensures first { self.new.first ≡ specs.plus self.old.first (specs.twice_first low high) }
//@     ensures second { self.new.second ≡ specs.plus self.old.second (specs.scaled_second low high) }
    {
        let (x, y, z) = (side(low[0], high[0]), side(low[1], high[1]), side(low[2], high[2]));
        self.volume += integral(x.0, y.0, z.0);
        self.first = plus3(self.first, [integral(x.1, y.0, z.0), integral(x.0, y.1, z.0), integral(x.0, y.0, z.1)]);
        self.second = plus6(self.second, [
            integral(x.2, y.0, z.0),
            integral(x.0, y.2, z.0),
            integral(x.0, y.0, z.2),
            integral(x.0, y.1, z.1),
            integral(x.1, y.0, z.1),
            integral(x.1, y.1, z.0),
        ]);
    }

    pub fn is_empty(&self) -> bool
//@     ensures { result ≡ true ↔ self.now.volume ≡ pos 0 }
    {
        self.volume == 0
    }

    /// Масса, разложенная по форме поровну. Дробь округляется здесь один раз: дальше одно и то же число и прибавляется, и
    /// вычитается.
    pub fn share(&self, mass: i64) -> Sums
//@     requires { pos 0 <ℤ self.now.volume × self.now.volume <ℤ pos (2 ^ 59) × pos 0 ≤ℤ mass × mass ≤ℤ pos (2 ^ 33) }
//@     requires { specs.AllAmong (2 ^ 92) self.now.first × specs.AllAmong (2 ^ 92) self.now.second }
//@     ensures mass { result.mass ≡ mass }
//@     ensures shares { specs.IsShared mass self.now.volume self.now.first self.now.second result.first result.second }
    {
        let m = mass as i128;
        let ([x, y, z], [xx, yy, zz, yz, zx, xy]) = (self.first, self.second);
        let (twice, thrice, fourfold) = (2 * self.volume, 3 * self.volume, 4 * self.volume);
        Sums {
            mass,
            first: [part(m, x, twice), part(m, y, twice), part(m, z, twice)],
            second: [
                part(m, xx, thrice),
                part(m, yy, thrice),
                part(m, zz, thrice),
                part(m, yz, fourfold),
                part(m, zx, fourfold),
                part(m, xy, fourfold),
            ],
        }
    }
}

/// Доля массы: m · moment / volume.
#[inline]
fn part(m: i128, moment: i128, volume: i128) -> i128
//@     requires { specs.Among (2 ^ 33) m × specs.Among (2 ^ 92) moment × pos 0 <ℤ volume × volume <ℤ pos (2 ^ 62) }
//@     ensures { specs.IsNearest (m *ℤ moment) volume result }
{
    round(m * moment, volume)
}

/// ∫1, 2∫x и 3∫x² от `p` до `q`.
#[inline]
fn side(p: i16, q: i16) -> (i128, i128, i128)
//@     requires { specs.Among (2 ^ 10) p × specs.Among (2 ^ 10) q }
//@     ensures is { (result.0 ≡ specs.line p q) × (result.1 ≡ specs.squares p q) × (result.2 ≡ specs.cubes p q) }
//@     ensures small { specs.Among (2 ^ 31) result.0 × specs.Among (2 ^ 31) result.1 × specs.Among (2 ^ 31) result.2 }
{
    let (p, q) = (p as i128, q as i128);
    (q - p, q * q - p * p, q * q * q - p * p * p)
}

/// Интеграл по коробке: произведение трёх, по одному на ось.
#[inline]
fn integral(x: i128, y: i128, z: i128) -> i128
//@     requires { specs.Among (2 ^ 31) x × specs.Among (2 ^ 31) y × specs.Among (2 ^ 31) z }
//@     ensures is { result ≡ x *ℤ y *ℤ z }
//@     ensures small { specs.Among (2 ^ 93) result }
{
    x * y * z
}
