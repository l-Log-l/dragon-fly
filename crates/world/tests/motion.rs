//! Движение по законам физики: падение, покой, склон, отскок, вращение, удар.

mod common;
use common::*;
use kernel::fixed::FRAC;
use kernel::mass::PER_KILOGRAM;
use kernel::rot::Quat;
use kernel::section::{cell, CELLS};
use solver::small::length;
use std::collections::BTreeSet;
use world::slots::Id;
use world::{Settings, World};

#[test]
fn fall_follows_gravity() {
    let mut w = new_world();
    let b = body(&mut w, &brick([2, 2, 2], STONE), at(0.0, 400.0, 0.0), Quat::IDENTITY);
    run(&mut w, 20);
    // выше мира ничего нет: падаем свободно. h = g·t²/2, шаги добавляют не больше g·t·h/2
    let (fell, v) = (401.0 - height(&w, b), w.body(b).unwrap().velocity[1]);
    assert!((v + 10.0).abs() < 1e-4, "{v}");
    assert!((fell - 5.0).abs() < 0.15, "{fell}");
}

#[test]
fn block_lands_rests_and_sleeps() {
    for tilt in [0.0, 13.0, 40.0] {
        let mut w = new_world();
        floor(&mut w, [0, 0], 1, STONE);
        let b = body(&mut w, &brick([3, 1, 2], STONE), at(0.0, 3.0, 0.0), turned([0.6, 0.0, 0.8], tilt));
        run(&mut w, 100);
        assert!((height(&w, b) - 0.5).abs() < 2e-3, "наклон {tilt}: высота {}", height(&w, b));
        assert!(w.body(b).unwrap().asleep(), "наклон {tilt}: не спит, {}", speed(&w, b));
        assert_eq!(w.stats().tally.solves, 0, "спящие ничего не стоят");
    }
}

/// Кто стоит на теле, давит на него каждый тик. Пока груз прежний, тело спит под ним, а перемену замечает: и прибавку, и уход.
#[test]
fn a_sleeper_minds_only_a_changed_load() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 1, STONE);
    let b = body(&mut w, &brick([4, 1, 4], STONE), at(-2.0, 0.0, -2.0), Quat::IDENTITY);
    let weight = w.body(b).unwrap().mass() * 10.0;
    // тик с грузом у края: спало ли тело, пока его считали
    let bear = |w: &mut World, loads: &[(f32, f64)]| {
        for &(share, x) in loads {
            assert!(w.push(b, [0.0, -weight * share, 0.0], at(x, 1.0, 0.0)));
        }
        run(w, 1);
        w.stats().tally.solves == 0
    };
    let slept = |w: &mut World, loads: &[(f32, f64)]| (0..40).filter(|_| bear(w, loads)).count();
    // секунда на то, чтобы лечь и уснуть, дальше ни одного решения
    slept(&mut w, &[(0.1, 1.5)]);
    assert!(w.body(b).unwrap().asleep(), "стоящий на теле не даёт ему уснуть");
    assert_eq!(slept(&mut w, &[(0.1, 1.5)]), 40, "груз прежний");
    assert_eq!(slept(&mut w, &[(0.1, 1.5), (0.0005, -1.5)]), 40, "курица сдвинула скалу");
    let changed = [vec![(0.2, 1.5)], vec![(0.2, -1.5)], vec![]];
    for loads in changed {
        let still = slept(&mut w, &loads);
        assert!((20..40).contains(&still), "груз стал {loads:?}, а тело спало {still} тиков из 40");
        assert!(w.body(b).unwrap().asleep() && slept(&mut w, &loads) == 40);
    }
    // удар: слабый гасит опора, сильный будит
    let mass = w.body(b).unwrap().mass();
    assert!(w.strike(b, [0.01 * mass, 0.0, 0.0], center_of(&w, b)) && w.body(b).unwrap().asleep());
    assert!(w.strike(b, [3.0 * mass, 0.0, 0.0], center_of(&w, b)) && !w.body(b).unwrap().asleep());
    run(&mut w, 1);
    assert!(speed(&w, b) > 2.0);
}

fn center_of(w: &World, id: Id) -> kernel::fixed::Point {
    w.body(id).unwrap().center_in_world()
}

#[test]
fn resting_body_does_not_creep() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 1, STONE);
    let b = body(&mut w, &brick([4, 3, 4], STONE), at(0.3, 0.0, 0.3), turned([0.0, 1.0, 0.0], 27.0));
    let from = center(&w, b);
    for _ in 0..400 {
        w.body_mut(b); // не даём уснуть
        run(&mut w, 1);
    }
    let to = center(&w, b);
    let away = (0..3).map(|i| (to[i] - from[i]).abs()).fold(0.0, f64::max);
    println!("за 20 с сполз на {away:.2e}");
    assert!(away < 1e-4);
}

#[test]
fn slope_holds_until_friction_gives_up() {
    // сам склон — повёрнутое тяготение ни к чему: доска наклонена, она тяжёлая и стоит на месте по воле игры
    use kernel::rot::Pose;
    use world::body::Kind;
    for (state, degrees, friction) in [(STONE, 30.0f32, 0.7f32), (STONE, 40.0, 0.7), (ICE, 1.0, 0.035), (ICE, 10.0, 0.035)] {
        let mut w = new_world();
        let rot = turned([0.0, 0.0, 1.0], degrees);
        let board = w.add_body(Kind::Driven, Pose { at: at(0.0, 400.0, 0.0), rot });
        for x in -3..3 {
            let s = section(&w, &vec![state; 4096]);
            w.put_section(board, [x, -1, 0], s, &[]);
        }
        let b = body(&mut w, &brick([1, 1, 1], STONE), at(0.0, 400.0, 0.0), rot);
        let push = |x: f64, y: f64| {
            let (s, c) = (degrees.to_radians() as f64).sin_cos();
            at(c * x - s * y, 400.0 + s * x + c * y, 8.0)
        };
        w.body_mut(b).unwrap().place(Pose { at: push(0.0, 0.0), rot });
        run(&mut w, 40);
        let (sin, cos) = degrees.to_radians().sin_cos();
        let want = (10.0 * (sin - friction * cos)).max(0.0) * 2.0;
        println!("склон {degrees}°, трение {friction}: скорость {:.4}, по закону {want:.4}", speed(&w, b));
        assert!((speed(&w, b) - want).abs() < 0.01 + want * 0.01);
    }
}

#[test]
fn slime_returns_its_share() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 1, SLIME);
    let b = body(&mut w, &brick([1, 1, 1], STONE), at(0.0, 5.0, 0.0), Quat::IDENTITY);
    let mut top = 0.0f64;
    let mut hit = false;
    for _ in 0..60 {
        run(&mut w, 1);
        if let (false, Some(h)) = (hit, w.hits().first()) {
            assert!(h.b.is_none() && h.block_b[1] == -1 && h.normal[1] > 0.99 && h.speed > 9.0, "{h:?}");
            hit = true;
        }
        if hit {
            top = top.max(height(&w, b) - 0.5);
        }
    }
    println!("с 5 блоков отскочил на {top:.3}");
    // с пяти блоков — на 5·0,8² = 3,2
    assert!((top - 3.2).abs() < 0.2, "отскок на {top}");
}

/// Брус `size` в пустоте, закрученный на `spin`.
fn tossed(size: [i32; 3], spin: [f32; 3]) -> (World, Id) {
    let mut w = new_world();
    let b = body(&mut w, &brick(size, STONE), at(0.0, 5000.0, 0.0), Quat::IDENTITY);
    w.set_gravity(0.0);
    w.body_mut(b).unwrap().spin = spin;
    (w, b)
}

#[test]
fn free_tumbling_keeps_momentum_and_energy() {
    // вокруг средней оси вращение неустойчиво: брусок кувыркается (эффект Джанибекова). Длинному брусу энергии хватило бы раскрутиться
    // вдоль себя в разы быстрее, и неточный шаг его туда и уводит. Энергия и момент — на месте
    for (size, spin) in [([5, 1, 3], [0.05, 0.02, 6.0]), ([9, 1, 1], [3.0, 7.0, -4.0]), ([1, 40, 1], [2.0, 9.0, 1.0]), ([2, 3, 12], [4.0, 5.0, 9.0]), ([3, 3, 3], [5.0, 6.0, 7.0])] {
        let (mut w, b) = tossed(size, spin);
        let before = (w.body(b).unwrap().energy(), w.body(b).unwrap().angular_momentum());
        let whole = length(&before.1);
        let (mut low, mut high) = (f64::MAX, f64::MIN);
        for _ in 0..1200 {
            run(&mut w, 1);
            let energy = w.body(b).unwrap().energy() / before.0;
            (low, high) = (low.min(energy), high.max(energy));
        }
        let after = w.body(b).unwrap().angular_momentum();
        println!("{size:?}: за минуту энергия {low:.5}..{high:.5}, момент {:?} → {after:?}", before.1);
        assert!(low > 0.999 && high < 1.001, "{size:?}: энергия {low:.5}..{high:.5}");
        assert!((0..3).all(|i| (after[i] - before.1[i]).abs() < 1e-3 * whole), "{size:?}: момент {:?} → {after:?}", before.1);
    }
}

/// Кувыркание идёт по часам Эйлера: полный оборот скорости в осях тела занимает `4K/ω`, где `K` — эллиптический интеграл.
#[test]
fn tumbling_keeps_the_time_of_euler() {
    for (size, spin) in [([5, 1, 3], [1.0f32, 0.5, 5.0]), ([9, 1, 2], [2.0, 0.4, 3.0]), ([7, 2, 4], [0.3, 1.0, 4.0])] {
        let (mut w, b) = tossed(size, spin);
        // оси по возрастанию момента инерции
        let square = size.map(|s| (s * s) as f64);
        let mut axes = [0, 1, 2].map(|k| (square[(k + 1) % 3] + square[(k + 2) % 3], spin[k] as f64, k));
        axes.sort_by(|a, b| a.0.total_cmp(&b.0));
        let [(i1, w1, _), (i2, w2, middle), (i3, w3, _)] = axes;
        let energy = i1 * w1 * w1 + i2 * w2 * w2 + i3 * w3 * w3;
        let moment = (i1 * w1).powi(2) + (i2 * w2).powi(2) + (i3 * w3).powi(2);
        // тело обходит либо ось наибольшего момента инерции, либо наименьшего
        let (one, two) = ((i3 - i2) * (moment - energy * i1), (i2 - i1) * (energy * i3 - moment));
        let rate = (one.max(two) / (i1 * i2 * i3)).sqrt();
        // среднее арифметико-геометрическое сходится за несколько шагов
        let (mut a, mut g) = (1.0f64, (1.0 - one.min(two) / one.max(two)).sqrt());
        for _ in 0..8 {
            (a, g) = ((a + g) / 2.0, (a * g).sqrt());
        }
        let period = 4.0 * std::f64::consts::FRAC_PI_2 / a / rate;

        // скорость вдоль средней оси меняет знак дважды за период
        let along = |w: &World| {
            let body = w.body(b).unwrap();
            let axis = [0, 1, 2].map(|i| body.pose().rot.matrix().m[i][middle] as f64);
            (0..3).map(|i| axis[i] * body.spin[i] as f64).sum::<f64>()
        };
        let (mut old, mut turns) = (along(&w), Vec::new());
        for tick in 0..1200 {
            run(&mut w, 1);
            let now = along(&w);
            if (now > 0.0) != (old > 0.0) {
                turns.push((tick as f64 + old / (old - now)) * TICK as f64);
            }
            old = now;
        }
        let count = (turns.len() - 1) as f64;
        let found = (turns[turns.len() - 1] - turns[0]) / count * 2.0;
        println!("{size:?}: период {found:.4} с, по Эйлеру {period:.4} с, переворотов {}", turns.len());
        assert!(count > 10.0 && (found / period - 1.0).abs() < 2e-3, "{size:?}: период {found} вместо {period}");
    }
}

#[test]
fn collision_keeps_momentum_and_loses_energy() {
    let mut w = new_world();
    w.set_gravity(0.0);
    let a = body(&mut w, &brick([3, 3, 3], STONE), at(0.0, 400.0, 0.0), turned([0.3, 0.5, 0.8], 33.0));
    let b = body(&mut w, &brick([2, 5, 1], STONE), at(9.0, 401.0, 0.7), turned([0.8, 0.0, 0.6], 71.0));
    w.body_mut(a).unwrap().velocity = [12.0, 0.0, 0.5];
    w.body_mut(b).unwrap().velocity = [-9.0, 0.5, 0.0];
    let (p, e) = (w.momentum(), w.energy());
    let mut hits = 0;
    for _ in 0..60 {
        run(&mut w, 1);
        hits += w.hits().len();
    }
    let (q, f) = (w.momentum(), w.energy());
    println!("импульс {p:?} → {q:?}, энергия {e:.0} → {f:.0}");
    assert!(hits > 0 && f < e);
    for i in 0..3 {
        assert!((p[i] - q[i]).abs() < 1e-5 * 27_000.0 * 12.0);
    }
}

#[test]
fn nothing_passes_through_a_thin_wall() {
    // стеклянная панель толщиной 1/8 на 20..400 блоках/с, под разными углами
    for v in [20.0f32, 100.0, 400.0] {
        for turn in [0.0, 21.0, 45.0] {
            let mut w = new_world();
            floor(&mut w, [0, 0], 3, STONE);
            build(&mut w, (0..32).flat_map(|y| (0..48).map(move |z| ([20, y, z - 24], PANE))));
            let b = body(&mut w, &brick([1, 1, 1], STONE), at(2.0, 6.0, 0.3), turned([0.2, 0.9, 0.4], turn));
            w.body_mut(b).unwrap().velocity = [v, 0.0, 0.0];
            let mut most = f64::MIN;
            for _ in 0..30 {
                run(&mut w, 1);
                most = most.max(center(&w, b)[0]);
            }
            assert!(most < 20.45, "{v} блоков/с, {turn}°: дошёл до {most}");
            assert!(most > 19.0, "{v} блоков/с, {turn}°: и не долетел, {most}");
        }
    }
}

#[test]
fn far_from_zero_gives_the_same_bits() {
    let play = |by: [i32; 3]| {
        let mut w = new_world();
        floor(&mut w, [by[0] >> 4, by[2] >> 4], 1, STONE);
        let a = body(&mut w, &brick([3, 1, 2], STONE), far(at(0.0, 3.0, 0.0), by), turned([0.6, 0.0, 0.8], 40.0));
        let b = body(&mut w, &brick([1, 2, 1], STONE), far(at(0.5, 7.0, 0.2), by), turned([0.0, 1.0, 0.0], 10.0));
        run(&mut w, 60);
        [a, b].map(|id| {
            let body = w.body(id).unwrap();
            (far(body.center_in_world(), by.map(|c| -c)), body.pose().rot, body.velocity.map(f32::to_bits), body.spin.map(f32::to_bits))
        })
    };
    let near = play([0; 3]);
    assert_eq!(near, play([29_999_984 - 64, 0, -29_999_936]));
}

/// Одна ножка балки ледяная, другая каменная: тормозит каждая по-своему.
#[test]
fn each_part_of_a_body_has_its_own_friction() {
    let (stone, ice) = (0.7f64, 0.7 * 0.02 / 0.4);
    for (front, back, mu_front, mu_back) in [(STONE, ICE, stone, ice), (ICE, STONE, ice, stone)] {
        let mut w = new_world();
        floor(&mut w, [0, 0], 4, STONE);
        let mut cells: Vec<_> = (0..16).map(|x| ([x, 1, 0], STONE)).collect();
        cells.extend([([0, 0, 0], back), ([15, 0, 0], front)]);
        let b = body(&mut w, &cells, at(-20.0, 0.0, 0.0), Quat::IDENTITY);
        run(&mut w, 2);
        w.body_mut(b).unwrap().velocity = [8.0, 0.0, 0.0];
        run(&mut w, 20);
        let slowed = 8.0 - speed(&w, b) as f64;
        // торможение прижимает переднюю ножку: центр масс на высоте 25/18, до ножек от него по 7,5
        let lean = (25.0 / 18.0) / (2.0 * 7.5);
        let want = 10.0 * (mu_front + mu_back) / 2.0 / (1.0 - (mu_front - mu_back) * lean);
        println!("спереди трение {mu_front:.3}, сзади {mu_back:.3}: за секунду потерял {slowed:.3}, по закону {want:.3}");
        assert!((slowed / want - 1.0).abs() < 0.01);
    }

    // поперёк хода: каменная ножка отстаёт, балку разворачивает вокруг неё
    let mut w = new_world();
    floor(&mut w, [0, 0], 4, STONE);
    let mut cells: Vec<_> = (0..16).map(|x| ([x, 1, 0], STONE)).collect();
    cells.extend([([0, 0, 0], ICE), ([15, 0, 0], STONE)]);
    let b = body(&mut w, &cells, at(-8.0, 0.0, -20.0), Quat::IDENTITY);
    w.body_mut(b).unwrap().velocity = [0.0, 0.0, 8.0];
    run(&mut w, 10);
    assert!(w.body(b).unwrap().spin[1] > 0.1, "{:?}", w.body(b).unwrap().spin);
}

/// Рельеф, который давно никому не нужен, забывается, а под спящим остаётся: вынут из-под него блок — он упадёт.
#[test]
fn unused_terrain_is_forgotten_but_not_under_a_sleeper() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 3, STONE);
    let id = body(&mut w, &brick([1, 1, 1], STONE), at(0.2, 0.0, 0.2), Quat::IDENTITY);
    let before = w.terrain().len();
    for _ in 0..60 {
        w.step(TICK);
    }
    assert!(w.body(id).unwrap().asleep() && w.forget_terrain(100).is_empty());
    let gone = w.forget_terrain(20);
    assert_eq!(gone.len() + w.terrain().len(), before);
    assert!(gone.len() > before / 2 && !gone.contains(&[0, -1, 0]));
    // под телом выкопали яму
    let air = kernel::section::Section::new(kernel::section::Packed::single(AIR), Vec::new(), w.blocks());
    for (x, z) in [(0, 0), (-1, 0), (0, -1), (-1, -1)] {
        let air = air.clone();
        w.put_terrain([x, -1, z], air);
    }
    for _ in 0..10 {
        w.step(TICK);
    }
    assert!(height(&w, id) < 0.0 && w.wanted().count() == 0, "{}", height(&w, id));
}

/// Спящего будит только перемена рядом с ним: ни блок за два шага, ни подросшая пшеница ему не мешают. А сам он не просыпается, когда на нём
/// мигнула лампа.
#[test]
fn a_change_wakes_only_those_beside_it() {
    /// Неизвестное состояние — воздух: ни формы, ни веса.
    const WHEAT: u32 = 31;
    let mut w = new_world();
    floor(&mut w, [0, 0], 1, STONE);
    let id = body(&mut w, &brick([1, 1, 1], STONE), at(4.0, 0.0, 4.0), Quat::IDENTITY);
    run(&mut w, 40);
    let put = |w: &mut World, y: i32, of: u32, change: &[([usize; 3], u32)]| {
        let mut states = vec![of; CELLS];
        change.iter().for_each(|&([x, y, z], state)| states[cell(x, y, z)] = state);
        let new = section(w, &states);
        w.put_terrain([0, y, 0], new);
        w.body(id).unwrap().asleep()
    };
    assert!(put(&mut w, 0, AIR, &[]), "прислали то же самое, а он проснулся");
    assert!(put(&mut w, 0, AIR, &[([6, 0, 4], STONE), ([4, 2, 4], STONE)]), "разбудил блок за шаг от него");
    assert!(put(&mut w, 0, AIR, &[([5, 0, 4], WHEAT), ([6, 0, 4], STONE)]), "разбудила трава");
    assert!(put(&mut w, -1, STONE, &[([6, 15, 4], ICE), ([4, 13, 4], AIR)]), "разбудил лёд поодаль");
    for change in [([5usize, 0usize, 4usize], STONE), ([4, 1, 5], WATER)] {
        assert!(!put(&mut w, 0, AIR, &[change]), "не заметил соседа {change:?}");
        run(&mut w, 40);
    }
    assert!(!put(&mut w, -1, STONE, &[([4, 15, 4], ICE)]), "не заметил льда под собой");
    put(&mut w, 0, AIR, &[]);
    run(&mut w, 40);

    assert!(w.body(id).unwrap().asleep(), "не заснул на льду");
    let mut own = |lamp: u32, weighs: &[(u16, i64)]| {
        let mut states = vec![AIR; CELLS];
        (states[cell(0, 0, 0)], states[cell(1, 0, 0)]) = (STONE, lamp);
        let new = section(&w, &states);
        w.put_section(id, [0; 3], new, weighs);
        w.body(id).unwrap().asleep()
    };
    assert!(own(AIR, &[]), "проснулся от того же самого");
    assert!(own(WHEAT, &[]), "проснулся от своей же лампы");
    assert!(!own(WHEAT, &[(0, 2000 * PER_KILOGRAM)]), "не заметил, что потяжелел");
    assert_eq!(w.body(id).unwrap().mass(), 2000.0);
    run(&mut w, 40);
    assert!(!put(&mut w, -1, STONE, &[([4, 15, 4], AIR)]), "не заметил ямы");
    run(&mut w, 20);
    assert!((height(&w, id) + 0.5).abs() < 0.01, "не упал в яму: {}", height(&w, id));
}

/// Прямая коробка длинного корабля, повёрнутого наискосок, почти вся пуста. Земля в её углах ему не нужна, и ждать её незачем.
#[test]
fn ship_askew_asks_only_for_the_land_along_it() {
    let mut w = scene_world(Settings { gravity: 0.0, laws: true, ..Settings::default() });
    let id = body(&mut w, &brick([96, 2, 2], WOOL), at(0.0, 20.0, 0.0), turned([0.0, 1.0, 0.0], 45.0));
    w.step(TICK);
    assert_eq!(w.stats().waiting, 1);
    let wanted: BTreeSet<[i32; 3]> = w.wanted().collect();
    let frame = w.body(id).unwrap().frame();
    for x in 0..=96 {
        for (y, z) in [(0.0, 0.0), (0.0, 2.0), (2.0, 0.0), (2.0, 2.0)] {
            let here = frame.point(at(x as f64, y, z)).map(|c| (c >> (FRAC + 4)) as i32);
            assert!(wanted.contains(&here), "корабль уже в секции {here:?}");
        }
    }
    let straight: i32 = (0..3).map(|i| wanted.iter().map(|s| s[i]).max().unwrap() - wanted.iter().map(|s| s[i]).min().unwrap() + 1).product();
    assert!(wanted.len() as i32 * 2 < straight, "{} из {straight}", wanted.len());
    for at in wanted {
        let air = kernel::section::Section::new(kernel::section::Packed::single(AIR), Vec::new(), w.blocks());
        w.put_terrain(at, air);
    }
    w.step(TICK);
    assert!(w.stats().waiting == 0 && w.wanted().count() == 0);
}

/// Рельеф просят заранее: если его присылают к следующему тику, корабль летит через секции без единой остановки — и сам по себе, и под
/// тягой, и когда его посреди полёта вдруг толкнут.
#[test]
fn flight_over_new_land_never_stops() {
    // скорость, вращение, тяга в g и толчок, который меняет скорость на столько
    let flights = [
        ([30.0, 0.0, 0.0], [0.0; 3], [0.0; 3], [0.0; 3]),
        ([-12.0, 6.0, 21.0], [0.5, 2.0, -1.0], [0.0; 3], [0.0; 3]),
        ([3.0, -160.0, 70.0], [0.0, 0.0, 3.0], [0.0; 3], [0.0; 3]),
        ([0.0; 3], [0.0; 3], [0.0, 4.0, 0.0], [0.0; 3]),
        ([0.0; 3], [0.0, 1.0, 0.0], [15.0, 1.0, -20.0], [0.0; 3]),
        ([10.0, 0.0, 0.0], [0.0; 3], [0.0, 1.0, 0.0], [0.0, -5.0, 18.0]),
    ];
    for (velocity, spin, thrust, shock) in flights {
        for place in 0..16 {
            let mut w = scene_world(Settings { gravity: 9.81, laws: true, heights: [-1000, 1000], ..Settings::default() });
            let id = body(&mut w, &brick([20, 3, 5], WOOL), at(0.3 + place as f64, 20.0, 0.7 + place as f64 * 0.4), turned([0.0, 1.0, 0.0], 30.0));
            let from = center(&w, id);
            (w.body_mut(id).unwrap().velocity, w.body_mut(id).unwrap().spin) = (velocity, spin);
            let mass = w.body(id).unwrap().mass();
            for tick in 0..60 {
                let middle = w.body(id).unwrap().center_in_world();
                w.push(id, thrust.map(|g| g * 9.81 * mass), middle);
                if tick == 20 + place {
                    w.strike(id, shock.map(|v| v * mass), middle);
                }
                w.step(TICK);
                assert!(tick == 0 || w.stats().waiting == 0, "{velocity:?}, тяга {thrust:?}, толчок {shock:?}, место {place}: на тике {tick} встал");
                for at in w.wanted().collect::<Vec<_>>() {
                    let air = kernel::section::Section::new(kernel::section::Packed::single(AIR), Vec::new(), w.blocks());
                    w.put_terrain(at, air);
                }
            }
            assert!((0..3).any(|i| (center(&w, id)[i] - from[i]).abs() > (velocity[i].abs() as f64 * 2.5).max(20.0)), "{velocity:?}, тяга {thrust:?}: никуда не улетел");
        }
    }
}

/// Корабли летят рядом наискосок: прямые коробки пересеклись, а сами они далеко. Такие считаются порознь.
#[test]
fn ships_side_by_side_askew_are_not_neighbours() {
    for (gap, groups) in [(8.0, 2), (1.0, 1)] {
        let mut w = scene_world(Settings { gravity: 0.0, laws: true, ..Settings::default() });
        floor(&mut w, [2, -2], 6, STONE);
        let turn = turned([0.3, 1.0, 0.0], 45.0);
        let ship = brick([60, 3, 3], WOOL);
        let one = body(&mut w, &ship, at(0.0, 50.0, 0.0), turn);
        let beside = w.body(one).unwrap().frame().point(at(0.0, 0.0, 3.0 + gap));
        body(&mut w, &ship, beside, turn);
        w.step(TICK);
        assert_eq!((w.stats().groups, w.stats().waiting), (groups, 0), "просвет {gap}");
    }
}
