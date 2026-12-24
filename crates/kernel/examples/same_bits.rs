//! Ядро обязано отвечать одинаково, кто бы его ни собрал: `rustc` для игры или Rattle вместе с доказательством.
//!
//! Печатает по строке на каждую часть ядра: сколько получено ответов и их общий отпечаток. `tools/rattle/same-bits.sh`
//! собирает этот файл обеими сборками и сравнивает строки. Входы — из тех, что разрешены контрактами, и чаще у пределов.

use kernel::fixed::{add, block, fraction, from_block, from_units, inside_world, isqrt, round_div, round_shift, section, sub};
use kernel::masks::gather;
use kernel::packed::{Packed, CELLS};
use kernel::rot::{Frame, Pose, Quat};
use kernel::sums::{Solid, Sums};
use kernel::tally::weigh;

/// Отпечаток ответов: любой другой бит в любом из них его меняет.
struct Print {
    count: u64,
    mark: u64,
}

impl Print {
    fn new() -> Print {
        Print { count: 0, mark: 0xCBF2_9CE4_8422_2325 }
    }

    fn put(&mut self, answer: i128) {
        for part in [answer as u64, (answer >> 64) as u64] {
            self.mark = (self.mark ^ part).wrapping_mul(0x0000_0100_0000_01B3).rotate_left(23);
        }
        self.count += 1;
    }

    fn point(&mut self, p: [i64; 3]) {
        p.iter().for_each(|&c| self.put(c as i128));
    }

    fn frame(&mut self, f: &Frame) {
        self.point(f.at);
        f.axes.m.iter().for_each(|row| row.iter().for_each(|&c| self.put(c as i128)));
    }

    fn sums(&mut self, s: &Sums) {
        self.put(s.mass as i128);
        s.first.iter().for_each(|&c| self.put(c));
        s.second.iter().for_each(|&c| self.put(c));
    }

    fn tell(&self, name: &str) {
        println!("{name}: {} {:016x}", self.count, self.mark);
    }
}

struct Dice(u64);

impl Dice {
    fn next(&mut self) -> u64 {
        self.0 = self.0.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = self.0;
        z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^ (z >> 31)
    }

    /// От `-most` до `most`; каждый четвёртый раз — у самого предела.
    fn within(&mut self, most: i64) -> i64 {
        let pick = self.next();
        let far = (pick % 3) as i64;
        match pick >> 60 {
            0 | 1 => most - far,
            2 | 3 => far - most,
            4 => far - 1,
            _ => (self.next() % (2 * most as u64 + 1)) as i64 - most,
        }
    }

    fn point(&mut self, most: i64) -> [i64; 3] {
        [self.within(most), self.within(most), self.within(most)]
    }
}

fn coordinates() {
    let (mut dice, mut print) = (Dice(1), Print::new());
    for _ in 0..200_000 {
        let p = dice.within(i64::MAX / 2);
        print.put(block(p) as i128);
        print.put(fraction(p) as i128);
        print.put(section(p) as i128);
        print.put(from_block(block(p)) as i128);
        print.put(from_units(dice.next() as i32) as i128);
        print.put(inside_world([dice.within(1 << 57), dice.within(1 << 57), 0]) as i128);
        let bits = 1 + (dice.next() % 62) as u32;
        print.put(round_shift(dice.within((1 << 62) - 1), bits) as i128);
        let by = 1 + dice.next() as i64 % (1 << 40);
        print.put(round_div(dice.within(1 << 62), if by > 0 { by } else { 1 - by }) as i128);
        // у полных квадратов дробная догадка ошибается чаще всего
        let root = dice.next() >> (32 + dice.next() % 20);
        print.put(isqrt(root * root) as i128);
        print.put(isqrt((root * root).wrapping_sub(1)) as i128);
        print.put(isqrt(dice.next()) as i128);
    }
    print.tell("координаты");
}

fn turns() {
    let (mut dice, mut print) = (Dice(2), Print::new());
    let mut turn = Quat::IDENTITY;
    let mut last = Pose { at: [0; 3], rot: turn }.frame();
    for _ in 0..60_000 {
        // за раз — до двух радиан
        let half = [dice.within(1 << 29) as i32, dice.within(1 << 29) as i32, dice.within(1 << 29) as i32];
        turn = Quat::turn(half).after(turn);
        [turn.x, turn.y, turn.z, turn.w].iter().for_each(|&c| print.put(c as i128));
        print.put(turn.is_turn() as i128);
        let frame = Pose { at: dice.point((1 << 57) - 1), rot: turn }.frame();
        print.frame(&frame);
        print.put(frame.axes.is_frame() as i128);
        print.point(frame.point(dice.point(1 << 58)));
        print.point(frame.local(dice.point((1 << 57) - 1)));
        let units = dice.point(1 << 25);
        print.point(frame.point_units([units[0] as i32, units[1] as i32, units[2] as i32]));
        print.frame(&frame.seen_from(&last));
        print.point(sub(add(frame.at, last.at), last.at));
        last = frame;
    }
    print.tell("повороты");
}

/// Масса блока из одной или двух коробок.
fn kind(dice: &mut Dice) -> Sums {
    let mut solid = Solid::default();
    for _ in 0..1 + dice.next() % 2 {
        let (mut low, mut high) = ([0i16; 3], [0i16; 3]);
        for i in 0..3 {
            low[i] = (dice.next() % 384) as i16 - 128;
            high[i] = low[i] + 1 + (dice.next() % 256) as i16;
        }
        solid.grow(low, high);
    }
    solid.share((dice.next() % (1 << 33)) as i64)
}

fn masses() {
    let (mut dice, mut print) = (Dice(3), Print::new());
    for _ in 0..20_000 {
        let mut all = Sums { mass: 0, first: [0; 3], second: [0; 6] };
        for _ in 0..6 {
            let one = kind(&mut dice);
            print.sums(&one);
            all.add(&one.moved(dice.point(1 << 24)));
        }
        print.sums(&all);
        print.put(all.in_reach(1 << 25) as i128);
        if let Some(body) = all.body() {
            print.put(body.mass as i128);
            print.point(body.center);
            body.inertia.iter().for_each(|&c| print.put(c));
        }
    }
    print.tell("массы");
}

fn sections() {
    let (mut dice, mut print) = (Dice(4), Print::new());
    for _ in 0..120 {
        let bits = 4 + (dice.next() % 5) as u32;
        let count = 1 + dice.next() as usize % (1 << bits);
        let palette: Vec<u32> = (0..count).map(|_| dice.next() as u32 >> 8).collect();
        let each = 64 / bits as usize;
        let mut words = vec![0u64; (CELLS + each - 1) / each];
        for i in 0..CELLS {
            words[i / each] |= (dice.next() % count as u64) << (i % each * bits as usize);
        }
        let Ok(packed) = Packed::new(bits, palette, words) else { panic!("секция не принята") };
        let cells = [dice.next() as u16 % 4096, dice.next() as u16 % 4096];
        let packed = packed.with(&cells, dice.next() as u32 >> 8);
        let (kinds, entries) = packed.kinds();
        for i in 0..CELLS {
            print.put(packed.get(i) as i128);
            print.put(entries[i] as i128);
        }
        let marks: Vec<u64> = kinds.iter().map(|_| dice.next() & 0x0001_0001_0001_0001).collect();
        gather(&entries, &marks).iter().for_each(|&row| print.put(row as i128));
        let blocks: Vec<Sums> = kinds.iter().map(|_| kind(&mut dice)).collect();
        print.sums(&weigh(&entries, &blocks));
    }
    print.tell("секции");
}

fn main() {
    coordinates();
    turns();
    masses();
    sections();
}
