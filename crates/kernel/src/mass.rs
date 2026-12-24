//! Масса блоков и секций.
//!
//! Вес распределён по настоящей форме блока: у полублока центр ниже середины клетки. Сама арифметика — в [`crate::sums`].

use crate::fixed::UNITS;
use crate::section::{Blocks, Section};
use crate::shape::Shape;
pub use crate::sums::{Body, Solid, Sums};
use crate::tally::{corner, weigh};

/// Долей килограмма в единице массы.
pub const PER_KILOGRAM: i64 = 4096;
/// Блок тяжелее миллиона килограммов суммы не держат.
pub const MAX_BLOCK: i64 = 1_000_000 * PER_KILOGRAM;

impl Sums {
    /// Вклад блока массой `mass` с формой `shape`, от угла клетки. Блок без формы (факел, провод) — как целый.
    pub fn of_block(mass: i64, shape: &Shape) -> Sums {
        let mut solid = Solid::default();
        shape.for_each_box(|low, high| solid.grow(low, high));
        if solid.is_empty() {
            solid.grow([0; 3], [UNITS as i16; 3]);
        }
        solid.share(mass.clamp(0, MAX_BLOCK))
    }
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
        self.states[state as usize] = if mass > 0 { Sums::of_block(mass, shape) } else { Sums::default() };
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
        let (states, mut entries) = section.states().kinds();
        let mut kinds: Vec<Sums> = states.iter().map(|&state| self.get(state)).collect();
        // блоки со своей массой взвешиваются отдельно, а на их месте пока ничего
        let nothing = kinds.len() as u32;
        kinds.push(Sums::default());
        for &(cell, _) in own {
            entries[cell as usize] = nothing;
        }
        let mut total = weigh(&entries, &kinds);
        for &(cell, mass) in own {
            let i = cell as usize;
            total.add(&Sums::of_block(mass, blocks.shape(section.shape(i, blocks))).moved(corner(i)));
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
    use crate::section::tests::{blocks, pack, section_of, AIR, FENCE, SLAB, STAIRS, STONE};
    use crate::section::{Packed, CELLS};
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
    fn section_weighs_as_its_blocks_one_by_one() {
        let b = blocks();
        let w = weights(&b);
        let mut r = Random::new(71);
        for round in 0..60 {
            let states: Vec<u32> = match round % 6 {
                0 => vec![STAIRS; CELLS],
                _ => (0..CELLS).map(|_| if r.chance(40) { AIR } else { r.range(1, 6) as u32 }).collect(),
            };
            let packed = if round % 6 == 0 { Packed::single(STAIRS) } else { pack(&states, 3 + round as u32 % 9, r.chance(30)) };
            let section = Section::new(packed, Vec::new(), &b);
            let mut own: Vec<(u16, i64)> = (0..r.range(0, 9)).map(|_| (r.range(0, CELLS as i64) as u16, r.range(0, 9000 * KG))).collect();
            own.sort_unstable();
            own.dedup_by_key(|o| o.0);
            let mut want = Sums::default();
            for i in 0..CELLS {
                let block = match own.iter().find(|o| o.0 as usize == i) {
                    Some(&(_, mass)) => Sums::of_block(mass, b.shape(section.shape(i, &b))),
                    None => w.get(states[i]),
                };
                let at = [i as i64 & 15, i as i64 >> 8, i as i64 >> 4 & 15];
                want.add(&block.moved(at.map(|c| c * UNITS as i64)));
            }
            assert_eq!(w.section(&section, &own, &b), want, "круг {round}");
        }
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
