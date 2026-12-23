//! Скорость ядра: `cargo run --release -p kernel --example speed`. Каждая строка — медиана из 25 прогонов.

use kernel::contact::{find, Limits, Relative, Scratch};
use kernel::features::Features;
use kernel::fixed::{BLOCK, Point};
use kernel::hull::Hull;
use kernel::mass::{Sums, Weights};
use kernel::rot::{Frame, Pose, Quat, ROT_ONE};
use kernel::section::{cell, Block, Blocks, Packed, Section, CELLS};
use kernel::shape::{Shape, CUBE, EMPTY};
use kernel::volume::Volume;
use std::collections::HashMap;
use std::hint::black_box;
use std::time::Instant;

fn measure(name: &str, times: usize, mut work: impl FnMut()) {
    let mut runs: Vec<f64> = (0..25)
        .map(|_| {
            let start = Instant::now();
            for _ in 0..times {
                work();
            }
            start.elapsed().as_secs_f64() / times as f64 * 1e6
        })
        .collect();
    runs.sort_by(f64::total_cmp);
    println!("{name:<62} {:>9.3} мкс", runs[12]);
}

fn noise(seed: &mut u64) -> u64 {
    *seed = seed.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *seed;
    z = (z ^ z >> 30).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ z >> 27).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ z >> 31
}

fn pack(states: &[u32], bits: u32, palette: Vec<u32>) -> Packed {
    let per_word = 64 / bits as usize;
    let mut words = vec![0u64; CELLS.div_ceil(per_word)];
    for (i, &s) in states.iter().enumerate() {
        words[i / per_word] |= (s as u64) << (i % per_word * bits as usize);
    }
    Packed::new(bits, palette, words).unwrap()
}

fn volume(cells: &[([i32; 3], u32)], blocks: &Blocks, prepare: bool) -> Volume {
    let mut parts: HashMap<[i32; 3], Vec<u32>> = HashMap::new();
    for (at, state) in cells {
        parts.entry(at.map(|c| c >> 4)).or_insert_with(|| vec![0; CELLS])[cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize)] = *state;
    }
    let mut parts: Vec<_> = parts.into_iter().collect();
    parts.sort_by_key(|p| p.0);
    let mut v = Volume::new();
    for (at, states) in parts {
        v.put(at, Section::new(pack(&states, 4, vec![0, 1, 2, 3]), Vec::new(), blocks), blocks);
    }
    if prepare {
        for i in 0..v.len() {
            v.prepare(i, blocks);
        }
    }
    v
}

fn main() {
    let mut blocks = Blocks::new();
    let slab = blocks.add_shape(Shape::from_boxes(&[[0, 0, 0, 256, 128, 256]]).unwrap());
    let stairs = blocks.add_shape(Shape::from_boxes(&[[0, 0, 0, 256, 128, 256], [128, 128, 0, 256, 256, 256]]).unwrap());
    for (state, shape) in [EMPTY, CUBE, slab, stairs].into_iter().enumerate() {
        blocks.set_state(state as u32, Block { shape, ..Block::default() });
    }
    let mut weights = Weights::new();
    for state in 1..4 {
        weights.set(state, 4_096_000, blocks.shape(blocks.state(state).shape));
    }
    let mut seed = 1;

    // холмы: высота по сглаженному шуму, сверху местами ступени и плиты
    let height = |x: i32, z: i32| ((x as f64 * 0.11).sin() * 3.0 + (z as f64 * 0.13).cos() * 3.0 + (x as f64 * 0.37 + z as f64 * 0.29).sin() * 1.2).round() as i32;
    let mut hills = Vec::new();
    for x in -48..48 {
        for z in -48..48 {
            for y in -16..=height(x, z) {
                hills.push(([x, y, z], 1));
            }
            if noise(&mut seed) % 9 == 0 {
                hills.push(([x, height(x, z) + 1, z], 2 + (noise(&mut seed) % 2) as u32));
            }
        }
    }
    let land = volume(&hills, &blocks, true);

    let states: Vec<u32> = (0..CELLS).map(|_| (noise(&mut seed) % 4) as u32).collect();
    let packed = pack(&states, 4, vec![0, 1, 2, 3]);
    measure("секция из палитры: маски", 200, || {
        black_box(Section::new(black_box(packed.clone()), Vec::new(), &blocks));
    });
    let ground = land.find([0, 0, 0]).unwrap();
    let at = land.entries()[ground].at;
    measure("углы и рёбра секции холмов", 100, || {
        black_box(Features::find(&land.hood(at), &blocks));
    });
    let solid = volume(&(0..4096).map(|i| ([i & 15, i >> 8, i >> 4 & 15], 1)).collect::<Vec<_>>(), &blocks, false);
    measure("углы и рёбра сплошной секции", 200, || {
        black_box(Features::find(&solid.hood([0; 3]), &blocks));
    });
    measure("масса секции", 50, || {
        let s: Sums = weights.section(&land.entries()[ground].section, &[], &blocks);
        black_box(s);
    });

    // корабль: полый корпус 13×5×7 с надстройкой и ступенями
    let mut ship = Vec::new();
    for x in 0..13i32 {
        for y in 0..5i32 {
            for z in 0..7i32 {
                let shell = x == 0 || x == 12 || y == 0 || z == 0 || z == 6;
                if shell && !(y == 4 && x % 3 == 1) {
                    ship.push(([x, y, z], if y == 4 && noise(&mut seed) % 4 == 0 { 3 } else { 1 }));
                }
            }
        }
    }
    let blocks_in_ship = ship.len();
    let ship = volume(&ship, &blocks, true);
    let flat: Vec<_> = (-32..32).flat_map(|x| (-32..32).map(move |z| ([x, -1, z], 1))).collect();
    let flat = volume(&flat, &blocks, true);
    let turned = |y: f64, half: [f64; 3]| -> Frame {
        let at: Point = [0.37, y, 0.21].map(|c| (c * BLOCK as f64) as i64);
        Pose { at, rot: Quat::turn(half.map(|c| (c * ROT_ONE as f64) as i32)) }.frame()
    };
    let mut scratch = Scratch::default();
    let mut out = Vec::new();
    println!("корабль: {blocks_in_ship} блоков, секций {}", ship.len());
    for (name, on, frame) in [
        ("корабль стоит на ровной земле", &flat, turned(0.0, [0.0, 0.2, 0.0])),
        ("корабль стоит на земле точно по сетке", &flat, turned(0.0, [0.0; 3])),
        ("корабль лежит на холмах", &land, turned(4.4, [0.03, 0.2, 0.05])),
        ("корабль зарылся в холм", &land, turned(2.6, [0.1, 0.3, 0.1])),
        ("корабль летит в 20 блоках над холмами", &land, turned(27.0, [0.1, 0.3, 0.1])),
    ] {
        let place = Relative::still(&frame, &Frame::WORLD);
        find(&ship, on, &place, &blocks, &Limits::default(), &[], &mut scratch, &mut out);
        let count = out.len();
        measure(&format!("{name}: касаний {count}"), 100, || {
            find(&ship, on, black_box(&place), &blocks, &Limits::default(), &[], &mut scratch, &mut out);
        });
    }
    // суда с палубами и переборками: борта сужаются к носу
    for size in [[8i32, 5, 16], [16, 10, 60], [40, 24, 160]] {
        let mut cells = Vec::new();
        for x in 0..size[0] {
            for y in 0..size[1] {
                for z in 0..size[2] {
                    let narrow = ((z - size[2] * 3 / 4).max(0) / 2).min(size[0] / 2 - 1);
                    let inside = |x: i32| x > narrow && x < size[0] - 1 - narrow;
                    if x < narrow || x > size[0] - 1 - narrow {
                        continue;
                    }
                    let wall = !inside(x) || y == 0 || z == 0 || z == size[2] - 1;
                    let inner = y % 5 == 0 && noise(&mut seed) % 30 != 0 || z % 12 == 0 && noise(&mut seed) % 10 != 0;
                    if wall || inner {
                        cells.push(([x, y, z], if noise(&mut seed) % 20 == 0 { 3 } else { 1 }));
                    }
                }
            }
        }
        let boat = volume(&cells, &blocks, false);
        let hull = Hull::find(&boat, &blocks, 1, None);
        let name = format!("корпус {size:?}: блоков {}, клеток {}, отсеков {}", cells.len(), hull.size, hull.rooms.len());
        measure(&name, if size[2] > 100 { 1 } else { 10 }, || {
            black_box(Hull::find(&boat, &blocks, 1, None));
        });
    }

    let other = turned(4.9, [0.02, 0.7, 0.03]);
    let place = Relative::still(&other, &turned(0.0, [0.0, 0.2, 0.0]));
    find(&ship, &ship, &place, &blocks, &Limits::default(), &[], &mut scratch, &mut out);
    let count = out.len();
    measure(&format!("корабль на корабле: касаний {count}"), 100, || {
        find(&ship, &ship, black_box(&place), &blocks, &Limits::default(), &[], &mut scratch, &mut out);
    });
}
