//! Сито ничего не меняет. Мир, который помнит, чем тела способны коснуться друг друга, и мир, который всякий раз ищет заново, одинаковы
//! до бита: и пока всё едет, и когда под телом сменили блоки, и когда оно сломалось, и у края мира.

mod common;
use common::*;
use kernel::check::{in_parallel, Random};
use kernel::contact::Fence;
use kernel::rot::Quat;
use world::{Settings, World};

/// Ведёт одинаковые миры, с ситом и без него, и сравнивает их целиком: и как в игре, и с проверкой законов — там каждый ответ сита ещё и
/// сверяется с полным поиском. `change` правит каждый мир перед тиком. Отвечает, сколько раз касались и сколько блоков сломалось.
fn the_same(name: &str, ticks: usize, build: impl Fn(Settings) -> World, change: impl Fn(&mut World, usize)) -> [usize; 2] {
    let mut seen = [0; 2];
    for laws in [false, true] {
        let mut worlds = [true, false].map(|sieve| build(Settings { sieve, laws, threads: 1, ..Settings::default() }));
        for tick in 0..ticks {
            for w in &mut worlds {
                change(w, tick);
                w.step(TICK);
            }
            let [with, without] = &mut worlds;
            assert_eq!(with.stats().tally.broken, 0, "{name}, тик {tick}: сито ответило не то, что полный поиск");
            assert_eq!(with.stats(), without.stats(), "{name}, тик {tick}, законы: {laws}");
            assert!(tick % 4 < 3 && tick + 1 < ticks || with.save() == without.save(), "{name}: к тику {tick} миры разошлись, законы: {laws}");
            seen[0] += with.stats().tally.contacts as usize;
            seen[1] += with.smashed().len();
        }
    }
    seen
}

fn below(r: &mut Random, n: usize) -> usize {
    (r.next() % n as u64) as usize
}

/// Неровная земля `size` на `size` блоков: плиты, бугры и ямы.
fn rough(w: &mut World, size: i32, seed: u64) {
    let mut r = Random::new(seed);
    let mut cells = Vec::new();
    for (x, z) in (-size..size).flat_map(|x| (-size..size).map(move |z| (x, z))) {
        let kind = below(&mut r, 12);
        cells.extend((-3..if kind == 0 { -1 } else { 0 }).map(|y| ([x, y, z], [STONE, ICE, SLIME, HONEY][(kind == 5) as usize + 2 * (kind == 6) as usize + 3 * (kind == 7) as usize])));
        match kind {
            1 => cells.push(([x, 0, z], SLAB)),
            2 => cells.push(([x, 0, z], PANE)),
            3 => cells.push(([x, 0, z], STONE)),
            _ => {}
        }
    }
    build(w, cells);
}

/// Груда на неровной земле: удары, качения, липкое, упругое, сон.
#[test]
fn a_pile_does_not_notice_the_sieve() {
    in_parallel(6, |round| {
        let scene = |settings: Settings| {
            let mut w = scene_world(settings);
            floor(&mut w, [0, 0], 2, STONE);
            rough(&mut w, 9, 300 + round as u64);
            let mut r = Random::new(80 + round as u64);
            for i in 0..18 {
                let size = [0; 3].map(|_| 1 + below(&mut r, 3) as i32);
                let state = [STONE, WOOL, SLAB, SLIME, ICE, HONEY][below(&mut r, 6)];
                let rot = turned([r.signed() as f32, r.signed() as f32, r.signed() as f32 + 0.1], r.signed() as f32 * 90.0);
                let id = body(&mut w, &brick(size, state), at(r.signed() * 4.0, 2.0 + i as f64 * 1.2, r.signed() * 4.0), rot);
                w.body_mut(id).unwrap().velocity = [r.signed() as f32 * 6.0, 0.0, r.signed() as f32 * 6.0];
            }
            w
        };
        assert!(the_same(&format!("груда {round}"), 120, scene, |_, _| {})[0] > 1000);
    });
}

/// Медленный путь: за тик тела проходят куда меньше запаса, а вместе за много тиков — куда больше. Тяготения нет, поэтому скорость не
/// меняется, а углы и рёбра дороги всё время то приходят, то уходят.
#[test]
fn a_slow_way_does_not_wear_the_sieve_out() {
    in_parallel(6, |round| {
        let pace = [0.3, 0.7, 1.2, 2.0, 3.0, 4.5][round];
        let scene = |settings: Settings| {
            let mut w = scene_world(Settings { gravity: 0.0, ..settings });
            floor(&mut w, [0, 0], 4, STONE);
            build(&mut w, (-60..60).flat_map(|x| (-14..14).map(move |z| ([x, 0, z], [STONE, SLAB, PANE, AIR, AIR][((x * 7 + z * 5) as usize) % 5]))));
            for i in 0..5 {
                // над самыми буграми: прямо, наискось и медленно вращаясь; второй ряд — над первым и навстречу
                for (y, way) in [(1.04, 1.0), (2.09, -1.0)] {
                    let turn = turned([0.0, 1.0, 0.0], [0.0, 0.0, 17.0, 45.0, 3.0][i]);
                    let id = body(&mut w, &brick([3, 1, 2], [ICE, STONE, PINE][i % 3]), at(-22.0 * way as f64 + 3.0 * i as f64, y, -12.0 + 5.0 * i as f64), turn);
                    let b = w.body_mut(id).unwrap();
                    b.velocity = [pace * way, 0.0, 0.02 * i as f32];
                    b.spin = [0.0, [0.0, 0.0, 0.0, 0.15, 0.4][i], 0.0];
                }
            }
            w
        };
        assert!(the_same(&format!("{pace} блока/с"), 200, scene, |_, _| {})[0] > 2000);
    });
}

/// Тела сходятся прямо, не вращаясь: путь каждого весь уходит на сближение, и ошибка в счёте пути открылась бы сразу.
#[test]
fn nobody_comes_closer_unnoticed() {
    in_parallel(6, |round| {
        let scene = |settings: Settings| {
            let mut w = scene_world(settings);
            floor(&mut w, [0, 0], 3, STONE);
            for i in 0..6 {
                let (z, pace) = (-30.0 + 6.0 * i as f64, [1.5, 4.0, 9.0, 15.0, 22.0, 35.0][round] + i as f32 * 0.7);
                // навстречу друг другу высоко над землёй и вниз, плашмя на пол
                for (side, state) in [(-1.0, PINE), (1.0, STONE)] {
                    let id = body(&mut w, &brick([2, 2, 2], state), at(side * (1.6 + 0.37 * i as f64) - 1.0, 60.0, z), Quat::IDENTITY);
                    w.body_mut(id).unwrap().velocity = [-side as f32 * pace, 0.0, 0.0];
                }
                let id = body(&mut w, &brick([3, 1, 3], WOOL), at(20.0, 1.3 + 0.31 * i as f64, z), Quat::IDENTITY);
                w.body_mut(id).unwrap().velocity = [0.0, -pace * 0.5, 0.0];
            }
            w
        };
        assert!(the_same(&format!("навстречу {round}"), 40, scene, |_, _| {})[0] > 100);
    });
}

/// Тяжёлое медленно продавливает стекло: блоки ломаются, пока никто никуда не спешит и всё запомненное ещё в силе.
#[test]
fn slow_crushing_does_not_notice_the_sieve() {
    in_parallel(4, |round| {
        let scene = |settings: Settings| {
            let mut w = scene_world(settings);
            floor(&mut w, [0, 0], 3, STONE);
            // под каждым грузом стекло: снизу — два слоя земли, на них — тело
            build(&mut w, (0..3).flat_map(|i| brick([3, 2, 3], GLASS).into_iter().map(move |(c, s)| ([c[0] - 9 + 7 * i, c[1], c[2]], s))));
            for i in 0..3 {
                let x = -9.0 + 7.0 * i as f64;
                body(&mut w, &brick([3, 1, 3], GLASS), at(x, 2.0, 0.0), Quat::IDENTITY);
                let load = body(&mut w, &brick([3, 7 + i, 3], IRON), at(x, 3.0 + [0.0, 0.01, 0.05, 0.2][round], 0.0), Quat::IDENTITY);
                w.body_mut(load).unwrap().velocity = [0.0, -0.9 * round as f32, 0.0];
                body(&mut w, &brick([1, 1, 1], WOOL), at(x + 1.0, 10.05 + i as f64 + 0.2, 1.0), Quat::IDENTITY);
                body(&mut w, &brick([1, 5, 1], PINE), at(x + 3.6, 0.0, 1.0), turned([0.0, 0.0, 1.0], 6.0));
            }
            w
        };
        let seen = the_same(&format!("груз {round}"), 100, scene, |_, _| {});
        assert!(seen[0] > 200 && seen[1] > 10, "{seen:?}");
    });
}

/// Блоки меняют прямо под телами и у самих тел: то, что запомнено, должно забыться сразу.
#[test]
fn new_blocks_are_noticed_at_once() {
    in_parallel(4, |round| {
        let scene = |settings: Settings| {
            let mut w = scene_world(settings);
            floor(&mut w, [0, 0], 2, STONE);
            for i in 0..5 {
                body(&mut w, &brick([3, 1, 3], [PINE, WOOL, STONE, ICE, SLIME][i]), at(-9.0 + 4.0 * i as f64, 0.02 + 1.5 * (i % 2) as f64, 0.0), Quat::IDENTITY);
            }
            w
        };
        let edit = |w: &mut World, tick: usize| {
            let mut r = Random::new((round * 1000 + tick) as u64);
            if tick % 3 == 0 {
                // земля вся или с дырами, а на ней — новые бугры
                let at = [below(&mut r, 20) as i32 - 10, below(&mut r, 4) as i32 - 1];
                build(w, (-12..12).flat_map(|x| (-3..6).map(move |z| ([x, -1, z], if [x, z] == at { AIR } else { STONE }))).chain([([at[0] + 2, 0, at[1]], SLAB)]));
            }
            if tick % 7 == 5 {
                let ids: Vec<_> = w.bodies().map(|(id, _)| id).collect();
                let id = ids[below(&mut r, ids.len())];
                let hole = below(&mut r, 9);
                let mut states = vec![AIR; kernel::section::CELLS];
                brick([3, 1, 3], BRICK).iter().enumerate().filter(|(i, _)| *i != hole).for_each(|(_, (c, s))| states[kernel::section::cell(c[0] as usize, c[1] as usize, c[2] as usize)] = *s);
                let cut = section(w, &states);
                w.put_section(id, [0; 3], cut, &[]);
            }
        };
        assert!(the_same(&format!("правка {round}"), 100, scene, edit)[0] > 200);
    });
}

/// Корабли влетают в стену: блоки трескаются и вылетают посреди тика, корабли раскалываются.
#[test]
fn a_wreck_does_not_notice_the_sieve() {
    in_parallel(6, |round| {
        let scene = |settings: Settings| {
            let mut w = scene_world(Settings { effort: [0.6, 1e-3][round % 2], ..settings });
            floor(&mut w, [0, 0], 3, STONE);
            build(&mut w, (0..12).flat_map(|z| (0..8).map(move |y| ([10, y, z], if (y + z) % 3 == 0 { BRICK } else { GLASS }))));
            let ship: Vec<_> = brick([7, 2, 3], BRICK).into_iter().map(|(c, s)| (c, if c[0] == 3 { GLASS } else { s })).collect();
            for i in 0..3 {
                let id = body(&mut w, &ship, at(-8.0 - 9.0 * i as f64, 1.5 + i as f64, 1.0 + 3.0 * i as f64), turned([0.0, 1.0, 0.2], 11.0 * round as f32));
                w.body_mut(id).unwrap().velocity = [16.0 + 4.0 * round as f32, 2.0, 0.0];
            }
            w
        };
        assert!(the_same(&format!("крушение {round}"), 140, scene, |_, _| {})[1] > 10);
    });
}

/// У края мира касаться нечего, кроме самого края: помнить, что рельеф далеко, здесь мало.
#[test]
fn the_edge_of_the_world_is_noticed_in_time() {
    in_parallel(4, |round| {
        let scene = |settings: Settings| {
            let mut w = scene_world(settings);
            floor(&mut w, [0, 0], 3, STONE);
            w.set_fence(0, Fence { low: [-40, i32::MIN, -40], high: [30, i32::MAX, 40] });
            for i in 0..4 {
                let rot = turned([0.0, 1.0, 0.3], 13.0 * i as f32);
                let id = body(&mut w, &brick([2, 2, 2], [WOOL, SLIME, PINE, ICE][i]), at(24.0 - 2.0 * round as f64, 8.0 + 4.0 * i as f64, -12.0 + 6.0 * i as f64), rot);
                w.body_mut(id).unwrap().velocity = [2.0 + 3.0 * round as f32 + i as f32, 6.0, 0.0];
            }
            w
        };
        assert!(the_same(&format!("край {round}"), 80, scene, |_, _| {})[0] > 20);
    });
}
