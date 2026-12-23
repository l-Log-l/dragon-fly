//! Масса тела — точными целыми суммами.
//!
//! Поставил блок и снял — сумма вернулась к прежней до последнего бита: дробные суммы так не умеют, и у давно живущих
//! построек центр масс уползает. Вес распределён по настоящей форме блока: у полублока центр ниже середины клетки.

use crate::fixed::{Point, UNITS, UNIT_BITS, UNIT_SHIFT};
use crate::section::{Blocks, Section, CELLS};
use crate::shape::{others, Shape};

/// Долей килограмма в единице массы.
pub const PER_KILOGRAM: i64 = 4096;
/// Блок тяжелее миллиона килограммов суммы не держат.
pub const MAX_BLOCK: i64 = 1_000_000 * PER_KILOGRAM;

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

impl Sums {
    /// Вклад блока массой `mass` с формой `shape`, от угла клетки. Блок без формы (факел, провод) — как целый.
    ///
    /// Дробь округляется здесь один раз: дальше одно и то же число и прибавляется, и вычитается.
    pub fn of_block(mass: i64, shape: &Shape) -> Sums {
        let mut volume = 0i128;
        let mut first = [0i128; 3];
        let mut second = [0i128; 6];
        shape.for_each_box(|low, high| {
            let size = [(high[0] - low[0]) as i128, (high[1] - low[1]) as i128, (high[2] - low[2]) as i128];
            let v = size[0] * size[1] * size[2];
            volume += v;
            for a in 0..3 {
                let (p, q) = (low[a] as i128, high[a] as i128);
                first[a] += v * (p + q); // удвоено
                second[a] += v * (p * p + p * q + q * q); // утроено
                let (b, c) = others(a);
                second[a + 3] += v * (low[b] + high[b]) as i128 * (low[c] + high[c]) as i128; // учетверено
            }
        });
        if volume == 0 {
            return Sums::of_block(mass, &Shape::cube());
        }
        let m = mass as i128;
        let share = |sum: i128, times: i128| (sum * m + volume * times / 2).div_euclid(volume * times);
        Sums {
            mass,
            first: [share(first[0], 2), share(first[1], 2), share(first[2], 2)],
            second: [
                share(second[0], 3),
                share(second[1], 3),
                share(second[2], 3),
                share(second[3], 4),
                share(second[4], 4),
                share(second[5], 4),
            ],
        }
    }

    /// Те же массы, но расстояния считаются от точки, лежащей на `by` раньше.
    pub fn moved(&self, by: [i64; 3]) -> Sums {
        let m = self.mass as i128;
        let d = [by[0] as i128, by[1] as i128, by[2] as i128];
        let mut out = *self;
        for a in 0..3 {
            let (b, c) = others(a);
            out.first[a] = self.first[a] + m * d[a];
            out.second[a] = self.second[a] + 2 * d[a] * self.first[a] + m * d[a] * d[a];
            out.second[a + 3] = self.second[a + 3] + d[b] * self.first[c] + d[c] * self.first[b] + m * d[b] * d[c];
        }
        out
    }

    pub fn add(&mut self, other: &Sums) {
        self.mass += other.mass;
        for a in 0..3 {
            self.first[a] += other.first[a];
        }
        for a in 0..6 {
            self.second[a] += other.second[a];
        }
    }

    /// Масса, центр и инерция. `None`, если массы нет.
    pub fn body(&self) -> Option<Body> {
        if self.mass <= 0 {
            return None;
        }
        let m = self.mass as i128;
        // сначала к ближайшему к центру узлу сетки: так квадраты остаются малыми и точными
        let near = [round(self.first[0], m), round(self.first[1], m), round(self.first[2], m)];
        let s = self.moved([-(near[0] as i64), -(near[1] as i64), -(near[2] as i64)]);
        let mut center = [0i64; 3];
        let mut spread = [0i128; 6];
        for a in 0..3 {
            let (b, c) = others(a);
            center[a] = ((near[a] << UNIT_SHIFT) + round(s.first[a] << UNIT_SHIFT, m)) as i64;
            spread[a] = s.second[a] - round(s.first[a] * s.first[a], m);
            spread[a + 3] = s.second[a + 3] - round(s.first[b] * s.first[c], m);
        }
        Some(Body {
            mass: self.mass,
            center,
            inertia: [
                spread[1] + spread[2],
                spread[2] + spread[0],
                spread[0] + spread[1],
                -spread[3],
                -spread[4],
                -spread[5],
            ],
        })
    }
}

fn round(a: i128, b: i128) -> i128 {
    (a + b / 2).div_euclid(b)
}

/// Вклады состояний блоков: по номеру состояния.
pub struct Weights {
    states: Vec<Sums>,
}

impl From<Vec<Sums>> for Weights {
    fn from(states: Vec<Sums>) -> Weights {
        Weights { states }
    }
}

impl Weights {
    pub fn new() -> Weights {
        Weights { states: Vec::new() }
    }

    pub fn set(&mut self, state: u32, mass: i64, shape: &Shape) {
        while self.states.len() <= state as usize {
            self.states.push(Sums::default());
        }
        self.states[state as usize] = if mass > 0 { Sums::of_block(mass.min(MAX_BLOCK), shape) } else { Sums::default() };
    }

    /// Вклады всех состояний по номерам; [`Weights::from`] собирает таблицу из них же.
    pub fn all(&self) -> &[Sums] {
        &self.states
    }

    #[inline]
    pub fn get(&self, state: u32) -> Sums {
        if (state as usize) < self.states.len() {
            self.states[state as usize]
        } else {
            Sums::default()
        }
    }

    /// Суммы секции от её угла. `own` — блоки, чья масса зависит от содержимого (бак, копикат): клетка и масса.
    pub fn section(&self, section: &Section, own: &[(u16, i64)], blocks: &Blocks) -> Sums {
        let mut total = Sums::default();
        let mut next = 0;
        for i in 0..CELLS {
            let mut block = self.get(section.state(i));
            if next < own.len() && own[next].0 as usize == i {
                block = Sums::of_block(own[next].1.min(MAX_BLOCK), blocks.shape(section.shape(i, blocks)));
                next += 1;
            }
            if block.mass != 0 {
                let place = [(i & 15) as i64, (i >> 8) as i64, (i >> 4 & 15) as i64];
                total.add(&block.moved([place[0] << UNIT_BITS, place[1] << UNIT_BITS, place[2] << UNIT_BITS]));
            }
        }
        total
    }
}

impl Default for Weights {
    fn default() -> Self {
        Weights::new()
    }
}

/// Сдвиг секции относительно нуля тела, в единицах формы.
pub fn section_offset(at: [i32; 3]) -> [i64; 3] {
    [at[0] as i64 * 16 * UNITS as i64, at[1] as i64 * 16 * UNITS as i64, at[2] as i64 * 16 * UNITS as i64]
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::check::Random;
    use crate::fixed::BLOCK;
    use crate::section::tests::{blocks, section_of, AIR, FENCE, SLAB, STAIRS, STONE};
    use crate::shape::tests::{slab, stairs};

    const KG: i64 = PER_KILOGRAM;

    fn weights(b: &Blocks) -> Weights {
        let mut w = Weights::new();
        for (state, kg) in [(STONE, 1000), (SLAB, 500), (STAIRS, 750), (FENCE, 250)] {
            w.set(state, kg * KG, b.shape(b.state(state).shape));
        }
        w
    }

    #[test]
    fn cube_balances_in_its_middle() {
        let body = Sums::of_block(1200 * KG, &Shape::cube()).body().unwrap();
        assert_eq!(body.center, [BLOCK / 2; 3]);
        // куб со стороной 1: I = m/6
        let want = 1200 * KG as i128 * 65536 / 6;
        for a in 0..3 {
            assert!((body.inertia[a] - want).abs() <= 2 && body.inertia[a + 3].abs() <= 2, "{:?}, нужно {want}", body.inertia);
        }
    }

    #[test]
    fn weight_follows_the_shape() {
        assert_eq!(Sums::of_block(500 * KG, &slab()).body().unwrap().center, [BLOCK / 2, BLOCK / 4, BLOCK / 2]);
        let s = Sums::of_block(750 * KG, &stairs()).body().unwrap();
        assert!(s.center[0] > BLOCK / 2 && s.center[1] < BLOCK / 2, "ступень тяжелее со стороны высокой половины");
        assert_eq!(Sums::of_block(KG, &Shape::empty()), Sums::of_block(KG, &Shape::cube()));
    }

    #[test]
    fn placing_and_breaking_returns_the_same_bits() {
        let b = blocks();
        let w = weights(&b);
        let mut r = Random::new(13);
        let mut states: Vec<u32> = (0..CELLS).map(|_| r.range(0, 5) as u32).collect();
        let before = w.section(&section_of(&states, &b), &[], &b);
        let saved = states.clone();
        for _ in 0..500 {
            states[r.range(0, CELLS as i64) as usize] = r.range(0, 5) as u32;
        }
        assert_ne!(w.section(&section_of(&states, &b), &[], &b), before);
        assert_eq!(w.section(&section_of(&saved, &b), &[], &b), before);
    }

    #[test]
    fn far_part_of_a_body_weighs_the_same() {
        let b = blocks();
        let w = weights(&b);
        let mut states = vec![AIR; CELLS];
        states[0] = STONE;
        states[4095] = SLAB;
        let sums = w.section(&section_of(&states, &b), &[], &b);
        let here = sums.body().unwrap();
        let there = sums.moved(section_offset([125, -4, 119])).body().unwrap();
        assert_eq!(here.inertia, there.inertia, "инерция не зависит от того, где в боксе стоит постройка");
        for a in 0..3 {
            assert_eq!(there.center[a] - here.center[a], [125, -4, 119][a] * 16 * BLOCK);
        }
    }

    #[test]
    fn inertia_matches_the_formula() {
        // брус 4×2×1: I по осям — m/12·(b²+c²)
        let b = blocks();
        let w = weights(&b);
        let mut states = vec![AIR; CELLS];
        for x in 0..4 {
            for y in 0..2 {
                states[crate::section::cell(3 + x, 5 + y, 7)] = STONE;
            }
        }
        let body = w.section(&section_of(&states, &b), &[], &b).body().unwrap();
        let mass = 8000.0;
        let want = [mass / 12.0 * 5.0, mass / 12.0 * 17.0, mass / 12.0 * 20.0];
        for a in 0..3 {
            let got = body.inertia[a] as f64 / (KG as f64 * 65536.0);
            assert!((got - want[a]).abs() < 1e-3, "ось {a}: {got}, нужно {}", want[a]);
        }
        assert_eq!(body.center, [5 * BLOCK, 6 * BLOCK, 7 * BLOCK + BLOCK / 2]);
    }

    #[test]
    fn block_with_contents_uses_its_own_mass() {
        let b = blocks();
        let w = weights(&b);
        let mut states = vec![AIR; CELLS];
        states[7] = STONE;
        states[9] = STONE;
        let s = section_of(&states, &b);
        assert_eq!(w.section(&s, &[], &b).mass, 2000 * KG);
        assert_eq!(w.section(&s, &[(9, 3500 * KG)], &b).mass, 4500 * KG);
    }
}
