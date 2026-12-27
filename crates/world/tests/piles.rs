//! Кучи: много тел сразу, законы при этом те же. И потоки: ответ от них не зависит.

mod common;
use common::*;
use kernel::rot::Quat;
use kernel::section::CELLS;
use world::group::Material;
use world::slots::Id;
use world::{Settings, World};

fn drop_boxes(w: &mut World, count: i32, middle: f64) -> Vec<Id> {
    (0..count)
        .map(|i| {
            let (x, z, y) = (i % 4, i / 4 % 4, i / 16);
            let turn = turned([0.3, 1.0, 0.2], (i * 37 % 50) as f32);
            let state = [STONE, ICE, WOOL, SLAB][i as usize * 7 % 4];
            body(w, &brick([2, 2, 2], state), at(middle + x as f64 * 2.9 - 6.0, y as f64 * 3.2 + 1.0, z as f64 * 2.9 - 6.0), turn)
        })
        .collect()
}

/// Высота и движение вместе: сами по себе ящики энергию только теряют.
fn energy(w: &World, ids: &[Id]) -> f64 {
    w.energy() + ids.iter().map(|&i| w.body(i).unwrap().mass() as f64 * 10.0 * height(w, i)).sum::<f64>()
}

#[test]
fn a_pile_only_loses_energy_and_falls_asleep() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, STONE);
    let ids = drop_boxes(&mut w, 80, 0.0);
    let start = energy(&w, &ids);
    let (mut last, mut worst, mut unsolved, mut solves) = (start, 0.0f64, 0, 0);
    let mut slept = None;
    for tick in 0..400 {
        w.step(TICK);
        let t = w.stats().tally;
        worst = worst.max(t.worst);
        unsolved += t.unsolved;
        solves += t.solves;
        let now = energy(&w, &ids);
        assert!(now < last + start * 1e-3, "тик {tick}: энергия {last} → {now}");
        last = last.min(now);
        if w.stats().awake == 0 {
            slept = Some(tick);
            break;
        }
    }
    println!("куча из 80 уснула на тике {slept:?}; решений {solves}, неточных {unsolved}, худшая ошибка {worst:.1e}");
    // неточный ответ допустим, но не больше чем на малую скорость
    assert!(slept.is_some() && worst < 0.1 && unsolved * 200 < solves);
    for &id in &ids {
        let [x, y, z] = center(&w, id);
        assert!(x.abs() > 32.0 || z.abs() > 32.0 || y > 0.4, "провалился: {:?}", [x, y, z]);
    }
}

#[test]
fn threads_do_not_change_a_single_bit() {
    let run = |threads: usize| {
        let mut w = scene_world(Settings { threads, ..Settings::default() });
        assert_eq!(w.threads(), threads);
        floor(&mut w, [0, 0], 8, STONE);
        let ids: Vec<Id> = (0..5).flat_map(|i| drop_boxes(&mut w, 12 + i, i as f64 * 40.0 - 90.0)).collect();
        // за каждой кучей стена, и в неё летит ящик
        for i in 0..5 {
            let x = i * 40 - 80;
            build(&mut w, (0..6).flat_map(|y| (-4..5).map(move |z| ([x, y, z], if (y + z) % 2 == 0 { GLASS } else { BRICK }))));
            let shot = body(&mut w, &brick([2, 2, 2], STONE), at(x as f64 - 5.0, 1.5, 0.3 * i as f64), Quat::IDENTITY);
            w.body_mut(shot).unwrap().velocity = [6.0 + 3.0 * i as f32, 2.0, 0.0];
        }
        let (mut groups, mut hits) = (0, Vec::new());
        for _ in 0..80 {
            w.step(TICK);
            groups = groups.max(w.stats().groups);
            hits.push((w.hits().len(), w.smashed().to_vec(), w.cracked().to_vec()));
        }
        assert!(groups >= 5 && hits.iter().any(|h| !h.1.is_empty()) && hits.iter().any(|h| !h.2.is_empty()));
        (ids.iter().map(|&i| (w.body(i).unwrap().pose(), w.body(i).unwrap().velocity)).collect::<Vec<_>>(), hits)
    };
    let one = run(1);
    for threads in [2, 3, 8] {
        assert_eq!(run(threads), one, "потоков {threads}");
    }
}

/// Ящики 3×3×3 сыплются в загон 31×31 со стенами в 18 блоков, каждый со своей скоростью и вращением.
fn pen(settings: Settings, count: i32, states: &[u32]) -> (World, Vec<Id>) {
    let mut w = scene_world(settings);
    for (x, z) in (-2..3).flat_map(|x| (-2..3).map(move |z| (x, z))) {
        for y in -1..5 {
            let cell = |i: i32| (x * 16 + (i & 15), y * 16 + (i >> 8), z * 16 + (i >> 4 & 15));
            let state = |(x, y, z): (i32, i32, i32)| if y < 0 || x.abs().max(z.abs()) == 16 && y < 18 { STONE } else { AIR };
            let states: Vec<u32> = (0..CELLS as i32).map(|i| state(cell(i))).collect();
            let s = section(&w, &states);
            w.put_terrain([x, y, z], s);
        }
    }
    // свой счёт случайных чисел: на любой машине одни и те же
    let mut seed = 7u32;
    let mut any = |most: f32| {
        seed = seed.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
        ((seed >> 8) as f32 / (1u32 << 24) as f32 * 2.0 - 1.0) * most
    };
    let ids = (0..count).map(|i| {
        let place = at((-14 + i % 6 * 5) as f64, (6 + i / 36 * 4) as f64, (-14 + i / 6 % 6 * 5) as f64);
        let id = body(&mut w, &brick([3; 3], states[i as usize * 7 % states.len()]), place, Quat::IDENTITY);
        let b = w.body_mut(id).unwrap();
        b.velocity = [any(4.0), any(4.0), any(4.0)];
        b.spin = [any(2.0), any(2.0), any(2.0)];
        id
    });
    let ids = ids.collect();
    (w, ids)
}

/// Большую кучу решают приближённо, и всё равно она ложится, ни во что не проваливается и засыпает — даже если камень в ней лежит на шерсти.
#[test]
fn a_big_pile_settles_down_and_falls_asleep() {
    for states in [&[STONE][..], &[STONE, ICE, WOOL, SLAB][..]] {
        let (mut w, ids) = pen(Settings { laws: true, effort: f32::INFINITY, ..Settings::default() }, 200, states);
        let (mut deepest, mut sweeps, mut slept) = (0.0f32, 0, None);
        // обычно хватает 280 тиков, но падение падению рознь
        for tick in 0..600 {
            w.step(TICK);
            let t = w.stats().tally;
            assert_eq!((t.broken, t.unsolved), (0, 0), "тик {tick}: {t:?}");
            sweeps += t.sweeps;
            if tick > 80 {
                deepest = deepest.max(t.deepest);
            }
            if w.stats().awake * 20 < ids.len() as u32 {
                slept = Some(tick);
                break;
            }
        }
        println!("куча из 200, видов ящиков {}: уснула на тике {slept:?}, проходов {sweeps}, улёгшись, ящики входят друг в друга на {deepest:.4}", states.len());
        assert!(slept.is_some() && sweeps > 0 && deepest < 0.06);
        for &id in &ids {
            assert!(height(&w, id) > 1.0, "провалился: {:?}", center(&w, id));
        }
    }
}

/// Касания большой кучи ищут несколько потоков сразу, но складываются они в одном порядке.
#[test]
fn helpers_do_not_change_a_single_bit() {
    let run = |threads: usize| {
        let (mut w, ids) = pen(Settings { threads, ..Settings::default() }, 150, &[STONE, ICE, WOOL, SLAB]);
        let mut most = 0;
        for _ in 0..70 {
            w.step(TICK);
            most = most.max(w.stats().tally.contacts / w.stats().tally.substeps.max(1));
        }
        assert!(most > 500, "куча слишком мала: {most}");
        ids.iter().map(|&i| (w.body(i).unwrap().pose(), w.body(i).unwrap().velocity, w.body(i).unwrap().spin)).collect::<Vec<_>>()
    };
    let one = run(1);
    for threads in [2, 5, 8] {
        assert!(run(threads) == one, "потоков {threads}");
    }
}

/// Спящую стопку бьют посреди тика: её ящики держат друг друга сразу, а не со следующего тика.
#[test]
fn a_sleeping_stack_struck_from_above_holds() {
    for speed in [10.0, 17.0, 40.0] {
        for late in [0.0, 0.13, 0.29, 0.41] {
            let mut w = new_world();
            floor(&mut w, [0, 0], 2, STONE);
            let stack: Vec<Id> = (0..4).map(|i| body(&mut w, &brick([3; 3], STONE), at(0.2 * i as f64, 3.0 * i as f64, -0.1 * i as f64), Quat::IDENTITY)).collect();
            run(&mut w, 40);
            assert_eq!(w.stats().awake, 0);
            let shot = body(&mut w, &brick([3; 3], STONE), at(1.0, 13.0 + late * speed as f64 * 0.1, 0.7), turned([0.3, 1.0, 0.2], 0.4));
            w.body_mut(shot).unwrap().velocity = [0.0, -speed, 0.0];
            let mut deepest = 0.0f32;
            for _ in 0..30 {
                w.step(TICK);
                deepest = deepest.max(w.stats().tally.deepest);
            }
            assert!(w.body(stack[0]).unwrap().center_in_world()[1] > 0 && deepest < 0.03, "скорость {speed}, позже на {late}: вошли на {deepest}");
        }
    }
}

/// Мимо спящей кучи пролетели, не задев. Свои силы она помнит, и просыпается так, будто никого и не было.
#[test]
fn a_sleeping_pile_remembers_its_forces() {
    let run = |passes: bool| {
        let mut w = new_world();
        floor(&mut w, [0, 0], 2, STONE);
        let ids: Vec<Id> = (0..5).map(|i| body(&mut w, &brick([4, 1, 4], if i % 2 == 0 { IRON } else { WOOL }), at(0.3 * i as f64, i as f64, 0.0), Quat::IDENTITY)).collect();
        run(&mut w, 60);
        assert_eq!(w.stats().awake, 0);
        let fly = body(&mut w, &brick([1, 1, 1], WOOL), at(if passes { -9.0 } else { 20.0 }, 5.6, 1.0), Quat::IDENTITY);
        w.body_mut(fly).unwrap().velocity = [30.0, 6.0, 0.0];
        let mut together = false;
        for _ in 0..12 {
            w.step(TICK);
            together |= w.stats().asleep == 5 && w.stats().tally.substeps > 0 && center(&w, fly)[0].abs() < 5.0;
        }
        assert!(together == passes && ids.iter().all(|&id| w.body(id).unwrap().asleep()), "пролетело слишком далеко или задело");
        w.remove_body(fly);
        w.wake(ids[0]);
        (0..4)
            .map(|_| {
                w.step(TICK);
                ids.iter().map(|&id| (w.body(id).unwrap().pose(), w.body(id).unwrap().velocity)).collect::<Vec<_>>()
            })
            .collect::<Vec<_>>()
    };
    assert!(run(true) == run(false));
}

/// Тот, кто ждёт мира, стоит, с какой бы скоростью ни летел, и чужой тик на мелкие шаги не дробит.
#[test]
fn a_waiting_body_does_not_slow_the_others() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 1, STONE);
    // рядом с краем загруженного мира
    let near = body(&mut w, &brick([2, 2, 2], STONE), at(11.0, 0.0, 0.0), Quat::IDENTITY);
    let fast = body(&mut w, &brick([2, 2, 2], STONE), at(17.0, 0.5, 0.0), Quat::IDENTITY);
    w.body_mut(near).unwrap().velocity = [0.5, 0.0, 0.0];
    w.body_mut(fast).unwrap().velocity = [-300.0, 0.0, 0.0];
    w.step(TICK);
    let s = w.stats();
    assert_eq!((s.waiting, s.groups), (1, 1), "{s:?}");
    assert!(s.tally.substeps <= 8, "подшагов {}", s.tally.substeps);
}

/// Трение качения: раскрученный на идеально скользком полу ящик останавливается ровно тогда, когда велит расчёт.
#[test]
fn a_spinning_box_stops_in_time() {
    let mut w = new_world();
    w.set_material(1, Material { friction: 0.0, ..Material::default() });
    floor(&mut w, [0, 0], 2, ICE);
    let id = body(&mut w, &brick([3; 3], STONE), at(-1.5, 0.0, -1.5), Quat::IDENTITY);
    w.body_mut(id).unwrap().spin = [0.0, 1.0, 0.0];
    // момент — сотая доля веса на плечо от угла до середины, у куба это a·√3/2; момент инерции — m·a²/6
    let slows = 0.01 * 10.0 * (3.0f32.sqrt() / 2.0 * 3.0) * 6.0 / 9.0;
    let mut time = 0.0;
    while w.body(id).unwrap().spin[1] > 0.0 && time < 20.0 {
        w.step(TICK);
        time += TICK;
        let spin = w.body(id).unwrap().spin[1];
        assert!((spin - (1.0 - slows * time).max(0.0)).abs() < 0.02, "на {time:.2} с крутится со скоростью {spin}, по расчёту {}", 1.0 - slows * time);
    }
    assert!((time - 1.0 / slows).abs() < 0.2, "остановился за {time}, по расчёту за {}", 1.0 / slows);
}

/// Угол падает на самое ребро стены: ящик соскальзывает в ту или другую сторону, но внутрь стены не проходит.
#[test]
fn a_box_falling_on_the_edge_of_a_wall_stays_outside() {
    let mut deepest = [0.0f32; 2];
    for i in 0..60 {
        let mut w = new_world();
        floor(&mut w, [0, 0], 2, STONE);
        build(&mut w, (0..9).flat_map(|y| (-8..9).map(move |z| ([0, y, z], STONE))));
        let turn = turned([0.3 + (i % 7) as f32 * 0.1, 1.0, 0.2 - (i % 5) as f32 * 0.3], (i * 37 % 50) as f32 * 0.13);
        let id = body(&mut w, &brick([3; 3], STONE), at(-1.0 - 0.043 * i as f64, 13.0, -1.5), turn);
        w.body_mut(id).unwrap().velocity = [0.3 * (i % 11) as f32 - 1.5, -17.0, 0.2];
        for tick in 0..80 {
            w.step(TICK);
            let now = w.stats().tally.deepest;
            deepest[(tick > 40) as usize] = deepest[(tick > 40) as usize].max(now);
            assert!(now < 0.25, "ящик {i}, тик {tick}: вошёл на {now}, {:?}", center(&w, id));
        }
        let [x, y, _] = center(&w, id);
        assert!(y > 1.0 && (y > 9.0 || x.abs() > 1.4), "ящик {i} внутри стены: {x} {y}");
    }
    println!("ящики о ребро стены на 17 блоках/с: входят на {:.3}, потом на {:.4}", deepest[0], deepest[1]);
    assert!(deepest[1] < 0.03);
}
