//! Штурвал, гироскоп и тормоз: устройства, которые решаются вместе с касаниями, шарнирами и верёвками.

mod common;
use common::*;
use kernel::check::{in_parallel, Random};
use kernel::rot::Quat;
use solver::small::{add3, cross, dot3, length, scaled, sub3, V3};
use world::cord::{Cord, Hook};
use world::device::{Curve, Device, Medium, Thrust, Wing};
use world::helm::{Gyro, Helm};
use world::slots::Id;
use world::World;

const Y: V3 = [0.0, 1.0, 0.0];

fn below(r: &mut Random, n: usize) -> usize {
    (r.next() % n as u64) as usize
}

/// Ось `k` тела в мире.
fn axis(w: &World, id: Id, k: usize) -> V3 {
    let mut unit = [0i64; 3];
    unit[k] = 1 << 32;
    w.body(id).unwrap().frame().axes.apply(unit).map(|c| (c as f64 / (1u64 << 32) as f64) as f32)
}

/// Наклон палубы, радиан.
fn lean(w: &World, id: Id) -> f32 {
    let up = axis(w, id, 1);
    length(&cross(&up, &Y)).atan2(up[1])
}

fn worked(w: &World, id: Id, slot: u8) -> f32 {
    w.devices(id).find(|f| f.slot == slot).unwrap().mean
}

/// Палуба возвращается к горизонту без единого качания: `θ = θ₀·(1 + ωt)·e^(−ωt)`, `ω` — 3 рад/с. А курс гироскоп не трогает.
#[test]
fn a_gyro_levels_the_deck_without_a_swing() {
    let mut w = void();
    let id = body(&mut w, &brick([4, 4, 4], STONE), at(0.0, 0.0, 0.0), turned([1.0, 0.0, 0.5], 40.0));
    fit(&mut w, id, 0, Gyro { most: 1e8, level: true, still: false });
    w.body_mut(id).unwrap().spin = [0.0, 0.3, 0.0];
    let from = lean(&w, id);
    for tick in 1..=80 {
        run(&mut w, 1);
        let t = tick as f32 * TICK;
        let want = from * (1.0 + 3.0 * t) * (-3.0 * t).exp();
        assert!((lean(&w, id) - want).abs() < 0.02, "{t:.2} с: наклон {} вместо {want}", lean(&w, id));
    }
    println!("через 4 с наклон {:.5}", lean(&w, id));
    near(spin(&w, id), [0.0, 0.3, 0.0], 0.01, "курс крутится, как крутился");
}

/// Слабый гироскоп на тяжёлом корабле начинает тормозить заранее, а не проскакивает горизонт раз за разом.
#[test]
fn a_weak_gyro_stops_in_time() {
    let mut w = void();
    let id = body(&mut w, &brick([6, 2, 6], STONE), at(0.0, 0.0, 0.0), turned([1.0, 0.0, 0.0], 60.0));
    let inertia = 72_000.0 * (36.0 + 4.0) / 12.0;
    // разгоняет на десятую рад/с²
    fit(&mut w, id, 0, Gyro { most: 0.1 * inertia, level: true, still: false });
    let (mut over, mut level) = (0.0f32, None);
    for tick in 0..600 {
        run(&mut w, 1);
        // нос был задран: сколько его теперь ниже горизонта
        over = over.max(axis(&w, id, 2)[1]);
        if lean(&w, id) < 0.01 {
            level.get_or_insert(tick);
        }
    }
    println!("выровнялся за {:?} тиков, за горизонт ушёл на {over:.4}, в конце {:.5}", level, lean(&w, id));
    assert!(level.is_some_and(|t| t < 300) && lean(&w, id) < 2e-3 && over < 0.02);
}

/// Что сильнее гироскопа, то и повернёт корабль — ровно на разницу. А что слабее, того он не заметит.
#[test]
fn a_gyro_is_as_strong_as_it_is() {
    for (part, want) in [(0.9, 0.0), (1.5, 0.5)] {
        let mut w = void();
        let id = body(&mut w, &brick([2, 2, 2], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
        let (inertia, most) = (8000.0 * 4.0 / 6.0, 2000.0);
        fit(&mut w, id, 0, Gyro { most, level: false, still: true });
        fit(&mut w, id, 1, Thrust { twist: Y, curve: Curve::flat(part * most), ..Thrust::default() });
        run(&mut w, 20);
        near(spin(&w, id), [0.0, want * most / inertia, 0.0], 1e-3, &format!("момент в {part} от гироскопа, за секунду"));
        assert!((worked(&w, id, 0) / most - part.min(1.0)).abs() < 1e-3, "работал на {}", worked(&w, id, 0));
    }
}

/// Тормоз — крутая кривая: держит на месте, но не сильнее себя, даже когда толкает другой корабль.
#[test]
fn a_brake_is_as_strong_as_it_is() {
    for push in [0.8f32, 1.5, 4.0] {
        let mut w = void();
        let most = 4e4;
        let braked = body(&mut w, &brick([2, 2, 2], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
        let pusher = body(&mut w, &brick([2, 2, 2], STONE), at(-2.0, 0.0, 0.0), Quat::IDENTITY);
        fit(&mut w, braked, 0, Thrust { curve: Curve::new(&[[-0.005, most], [0.005, -most]]).unwrap(), ..engine([1.0; 3], [1.0, 0.0, 0.0], 0.0) });
        fit(&mut w, pusher, 0, engine([1.0; 3], [1.0, 0.0, 0.0], push * most));
        run(&mut w, 40);
        let want = ((push - 1.0) * most / 16_000.0 * 2.0).max(0.0);
        near(velocity(&w, braked), [want, 0.0, 0.0], 0.02 + 0.01 * want, &format!("толкают с силой в {push} тормоза, 2 с"));
        near(velocity(&w, pusher), velocity(&w, braked), 0.01, "и толкающий идёт с ним вместе");
        assert!((worked(&w, braked, 0) + most * push.min(1.0)).abs() < 0.01 * most, "держал с силой {}", worked(&w, braked, 0));
    }
}

/// Летающая платформа: четыре винта держат, один толкает, один тянет назад, два — вбок.
fn platform(w: &mut World, place: [f64; 3], tip: Quat) -> Id {
    let id = body(w, &brick([6, 1, 8], STONE), at(place[0], place[1], place[2]), tip);
    // 48 т, в тяготении 10 — 480 кН; каждому винту с запасом вдвое
    for (slot, (x, z)) in [(0.5, 0.5), (5.5, 0.5), (0.5, 7.5), (5.5, 7.5)].into_iter().enumerate() {
        fit(w, id, slot as u8, Thrust { obeys: Some([0.0, 1.0]), ..engine([x, 1.0, z], Y, 2.4e5) });
    }
    fit(w, id, 4, Thrust { obeys: Some([-0.5, 1.0]), ..engine([3.0, 0.5, 0.0], [0.0, 0.0, 1.0], 4e5) });
    for (slot, z) in [(5, 0.5), (6, 7.5)] {
        fit(w, id, slot, Thrust { obeys: Some([-1.0, 1.0]), ..engine([3.0, 0.5, z], [1.0, 0.0, 0.0], 1e5) });
    }
    id
}

/// Чего хотят, то и выходит: ход вперёд, высота, курс и ровная палуба, откуда бы корабль ни начал. И разгон не резче, чем велено.
#[test]
fn a_helm_flies_a_ship() {
    let mut w = void();
    w.set_gravity(10.0);
    let id = platform(&mut w, [0.0, 100.0, 0.0], turned([1.0, 0.0, 1.0], 25.0));
    w.body_mut(id).unwrap().velocity = [2.0, -3.0, 0.0];
    let helm = Helm { way: [Some(0.0), Some(0.0), Some(10.0)], turn: [None, Some(0.0), None], up: Some(Y), pace: 4.0 };
    fit(&mut w, id, 20, helm);
    let mut last = velocity(&w, id);
    for tick in 0..200 {
        run(&mut w, 1);
        let now = velocity(&w, id);
        assert!(length(&sub3(&now, &last)) < 4.0 * TICK * 1.05 + 0.01, "тик {tick}: рывок {:?}", sub3(&now, &last));
        last = now;
    }
    let (ahead, height) = (axis(&w, id, 2), center(&w, id)[1]);
    near(velocity(&w, id), scaled(&ahead, 10.0), 0.01, "10 блоков/с вперёд");
    assert!(lean(&w, id) < 1e-3 && length(&spin(&w, id)) < 1e-3, "палуба ровная: {}", lean(&w, id));
    run(&mut w, 200);
    assert!((center(&w, id)[1] - height).abs() < 0.01, "за 10 с высота ушла на {}", center(&w, id)[1] - height);
    // разворот на ходу: бортовым винтам это три блока/с² из четырёх возможных
    fit(&mut w, id, 20, Helm { turn: [None, Some(0.3), None], ..helm });
    run(&mut w, 100);
    near(spin(&w, id), [0.0, 0.3, 0.0], 0.01, "поворот на треть радиана в секунду");
    near(velocity(&w, id), scaled(&axis(&w, id, 2), 10.0), 0.05, "и ход вместе с носом");
}

/// Кто тянет в одну сторону, тянет одинаковой долей своих сил; а два встречных винта друг с другом не спорят.
#[test]
fn engines_share_the_load() {
    let mut w = void();
    w.set_gravity(10.0);
    let id = body(&mut w, &brick([4, 1, 4], STONE), at(0.0, 100.0, 0.0), Quat::IDENTITY);
    // парами напротив друг друга, чтобы не крутили
    let sizes = [2e5, 2e4, 6e4];
    for (k, most) in sizes.into_iter().enumerate() {
        let x = 0.5 + k as f64 * 0.5;
        fit(&mut w, id, 2 * k as u8, Thrust { obeys: Some([0.0, 1.0]), ..engine([x, 0.5, 2.0], Y, most) });
        fit(&mut w, id, 2 * k as u8 + 1, Thrust { obeys: Some([0.0, 1.0]), ..engine([4.0 - x, 0.5, 2.0], Y, most) });
    }
    fit(&mut w, id, 10, Thrust { obeys: Some([0.0, 1.0]), ..engine([2.0, 0.5, 2.0], [0.0, -1.0, 0.0], 1e5) });
    fit(&mut w, id, 20, Helm { way: [None, Some(2.0), None], ..Helm::default() });
    run(&mut w, 100);
    near(velocity(&w, id), [0.0, 2.0, 0.0], 1e-3, "подъём");
    let shares = [0, 1, 2, 3, 4, 5].map(|slot| worked(&w, id, slot) / sizes[slot as usize / 2]);
    println!("доли тяги {shares:.3?}, встречный винт {:.1} Н", worked(&w, id, 10));
    let want = 1.6e5 / 5.6e5;
    assert!(shares.iter().all(|share| (share - want).abs() < 0.01) && worked(&w, id, 10).abs() < 100.0);
}

/// Буксир и баржа вдесятеро тяжелее на верёвке: скорость растёт ровно и цели не проскакивает.
#[test]
fn a_helm_brings_a_tow() {
    let mut w = void();
    let tug = body(&mut w, &brick([2, 2, 2], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    let barge = body(&mut w, &brick([4, 4, 5], STONE), at(-1.0, -1.0, -11.0), Quat::IDENTITY);
    let hook = |body, x, y, z| Hook { body: Some(body), point: at(x, y, z), cell: None };
    w.add_cord(Cord::new([hook(tug, 1.0, 1.0, 0.0), hook(barge, 2.0, 2.0, 5.0)], 6.0)).unwrap();
    fit(&mut w, tug, 0, Thrust { obeys: Some([-1.0, 1.0]), ..engine([1.0; 3], [0.0, 0.0, 1.0], 1e6) });
    fit(&mut w, tug, 1, Gyro { most: 1e6, level: false, still: true });
    fit(&mut w, tug, 20, Helm { way: [None, None, Some(5.0)], ..Helm::default() });
    let (mut most, mut reached) = (0.0f32, None);
    for tick in 0..300 {
        run(&mut w, 1);
        let now = velocity(&w, barge)[2];
        most = most.max(now);
        if now > 4.9 {
            reached.get_or_insert(tick);
        }
    }
    println!("баржа набрала 4,9 за {reached:?} тиков, быстрее всего шла {most:.4}");
    near(velocity(&w, barge), [0.0, 0.0, 5.0], 0.02, "баржа");
    near(velocity(&w, tug), [0.0, 0.0, 5.0], 0.02, "буксир");
    assert!(most < 5.02 && reached.is_some_and(|t| t < 120));
}

/// Винт под днищем и толкает, и задирает нос. Держать нос не велено — значит, на ход это не влияет.
#[test]
fn what_is_not_steered_is_free() {
    let mut w = sky();
    w.set_gravity(10.0);
    let id = body(&mut w, &brick([2, 2, 4], STONE), at(0.0, 100.0, 0.0), Quat::IDENTITY);
    fit(&mut w, id, 0, lift([1.0, 4.0, 2.0], 1.6e5));
    fit(&mut w, id, 1, Thrust { obeys: Some([-1.0, 1.0]), ..engine([1.0, -2.0, 0.0], [0.0, 0.0, 1.0], 2e5) });
    fit(&mut w, id, 20, Helm { way: [None, None, Some(8.0)], ..Helm::default() });
    run(&mut w, 400);
    let ahead = dot3(&velocity(&w, id), &axis(&w, id, 2));
    println!("ход {ahead:.4} из 8, наклон {:.3}, винт тянет {:.0} Н", lean(&w, id), worked(&w, id, 1));
    assert!((ahead - 8.0).abs() < 0.01);
    // встречный ветер держит винт в работе, а нос — приподнятым
    assert!(worked(&w, id, 1) > 100.0);
}

/// Руль поворачивает, только пока корабль идёт: на воде без хода он бесполезен.
#[test]
fn a_rudder_needs_a_stream() {
    let turn = |speed: f32| {
        let mut w = sky();
        let id = body(&mut w, &brick([1, 1, 8], PINE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
        w.body_mut(id).unwrap().velocity = [0.0, 0.0, speed];
        // хвост: пластина поперёк x
        fit(&mut w, id, 0, Wing { at: at(0.5, 0.5, 0.0), normal: [1.0, 0.0, 0.0], area: 4.0, aspect: 3.0, tilt: 0.3 });
        fit(&mut w, id, 20, Helm { turn: [None, Some(0.2), None], ..Helm::default() });
        run(&mut w, 40);
        spin(&w, id)[1]
    };
    let (still, slow, fast) = (turn(0.0), turn(5.0), turn(60.0));
    println!("за 2 с: стоя {still:.4}, на 5 блоках/с {slow:.4}, на 60 {fast:.4}");
    assert!(still.abs() < 1e-6 && slow > 0.0 && slow < 0.1 && (fast - 0.2).abs() < 0.01);
}

/// Не стало штурвала — послушные замолкают, а корабль летит, как летел.
#[test]
fn without_a_helm_the_obedient_are_silent() {
    let mut w = void();
    let id = body(&mut w, &brick([2, 2, 2], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    fit(&mut w, id, 0, Thrust { power: 0.0, obeys: Some([0.0, 1.0]), ..engine([1.0; 3], [1.0, 0.0, 0.0], 8e4) });
    run(&mut w, 20);
    near(velocity(&w, id), [0.0; 3], 0.0, "без штурвала");
    fit(&mut w, id, 20, Helm { way: [Some(6.0), None, None], pace: 100.0, ..Helm::default() });
    run(&mut w, 100);
    near(velocity(&w, id), [6.0, 0.0, 0.0], 0.01, "со штурвалом");
    assert!(w.fit(id, [0, 0, 0], 20, None));
    run(&mut w, 20);
    near(velocity(&w, id), [6.0, 0.0, 0.0], 0.01, "и снова без него");
    assert_eq!(worked(&w, id, 0), 0.0);
}

/// Устройство, которое не умеет тянуть слабее чем вполсилы, тянет и тогда, когда помочь не может.
#[test]
fn an_engine_that_cannot_idle_pulls_anyway() {
    let mut w = void();
    let id = body(&mut w, &brick([2, 2, 2], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    fit(&mut w, id, 0, Thrust { obeys: Some([0.5, 1.0]), ..engine([1.0; 3], [1.0, 0.0, 0.0], 8e4) });
    fit(&mut w, id, 20, Helm { way: [None, None, Some(3.0)], ..Helm::default() });
    run(&mut w, 20);
    near(velocity(&w, id), [5.0, 0.0, 0.0], 0.01, "половина от 10 блоков/с² за секунду");
}

/// Корабль, который держат на месте винты, засыпает, не сходя с него, и просыпается от нового приказа.
#[test]
fn a_hovering_ship_sleeps() {
    let mut w = void();
    w.set_gravity(10.0);
    let id = platform(&mut w, [0.0, 100.0, 0.0], turned([1.0, 0.0, 0.0], 5.0));
    let hold = Helm { way: [Some(0.0); 3], turn: [None, Some(0.0), None], up: Some(Y), pace: 4.0 };
    fit(&mut w, id, 20, hold);
    run(&mut w, 200);
    let from = center(&w, id);
    assert!(w.body(id).unwrap().asleep(), "за 10 с уснул");
    run(&mut w, 200);
    assert_eq!(center(&w, id), from);
    fit(&mut w, id, 20, Helm { way: [Some(0.0), Some(0.01), Some(0.0)], ..hold });
    run(&mut w, 100);
    assert!(!w.body(id).unwrap().asleep(), "ползёт вверх на сантиметр в секунду — не спит");
    assert!((center(&w, id)[1] - from[1] - 0.045).abs() < 0.01, "поднялся на {}", center(&w, id)[1] - from[1]);
}

/// Тяги меньше веса, а груз стоит на краю: корабль падает, но палубу держит.
#[test]
fn a_ship_short_of_thrust_falls_level() {
    let mut w = void();
    w.set_gravity(10.0);
    let mut cells = brick([7, 1, 7], STONE);
    cells.extend(brick([2, 1, 2], IRON).into_iter().map(|([x, y, z], s)| ([x + 5, y + 1, z + 5], s)));
    let id = body(&mut w, &cells, at(0.0, 1000.0, 0.0), Quat::IDENTITY);
    // 61 т, а тяги на 48
    for (slot, (x, z)) in [(0.5, 0.5), (6.5, 0.5), (0.5, 6.5), (6.5, 6.5)].into_iter().enumerate() {
        fit(&mut w, id, slot as u8, Thrust { obeys: Some([0.0, 1.0]), ..engine([x, 1.0, z], Y, 1.2e5) });
    }
    fit(&mut w, id, 20, Helm { way: [None, Some(0.0), None], up: Some(Y), ..Helm::default() });
    run(&mut w, 100);
    println!("за 5 с наклон {:.4}, падает со скоростью {:.2}", lean(&w, id), velocity(&w, id)[1]);
    assert!(lean(&w, id) < 0.05 && velocity(&w, id)[1] < -5.0);
}

/// Упёрся в стену — давит, сколько может. А велено назад — отходит сразу: прошлое усилие его не держит.
#[test]
fn a_wall_leaves_nothing_behind() {
    let mut w = new_world();
    w.set_gravity(0.0);
    floor(&mut w, [0, 0], 2, STONE);
    build(&mut w, (0..8).flat_map(|y| (0..8).map(move |z| ([8, y, z], IRON))));
    let id = body(&mut w, &brick([2, 2, 2], STONE), at(3.0, 3.0, 3.0), Quat::IDENTITY);
    fit(&mut w, id, 0, Thrust { obeys: Some([-1.0, 1.0]), ..engine([1.0; 3], [1.0, 0.0, 0.0], 4e4) });
    fit(&mut w, id, 1, Gyro { most: 1e6, level: true, still: true });
    let sail = |speed: f32| Helm { way: [Some(speed), Some(0.0), Some(0.0)], ..Helm::default() };
    fit(&mut w, id, 20, sail(4.0));
    run(&mut w, 200);
    println!("у стены: {:?}, жмёт с силой {:.0} Н", center(&w, id), worked(&w, id, 0));
    assert!((center(&w, id)[0] - 7.0).abs() < 0.01 && worked(&w, id, 0) > 3.99e4);
    fit(&mut w, id, 20, sail(-4.0));
    run(&mut w, 3);
    // разгон от нуля в полную силу: 5 блоков/с²
    assert!(velocity(&w, id)[0] < -0.5, "отходит со скоростью {}", velocity(&w, id)[0]);
}

/// Корабль садится сам: касается земли, выключает винты и засыпает. Пока его жмут вниз, он не взлетает и не дрожит.
#[test]
fn a_ship_lands_and_sleeps() {
    let mut w = new_world();
    w.set_gravity(10.0);
    floor(&mut w, [0, 0], 2, STONE);
    let id = platform(&mut w, [0.0, 4.0, 0.0], Quat::IDENTITY);
    let sink = |speed: f32| Helm { way: [Some(0.0), Some(speed), Some(0.0)], turn: [None, Some(0.0), None], up: Some(Y), pace: 4.0 };
    fit(&mut w, id, 20, sink(-1.0));
    run(&mut w, 140);
    let landed = center(&w, id);
    let work: f32 = (0..4).map(|slot| worked(&w, id, slot)).sum();
    println!("сел на {:.4}, винты держат {work:.1} Н", landed[1]);
    assert!((landed[1] - 0.5).abs() < 0.01 && work < 100.0, "весь вес — на земле");
    fit(&mut w, id, 20, sink(0.0));
    run(&mut w, 60);
    assert!(w.body(id).unwrap().asleep() && (center(&w, id)[1] - landed[1]).abs() < 1e-3, "отпустили — уснул на месте");
    // и взлетает с палубой, ровной с первого же тика
    fit(&mut w, id, 20, sink(1.0));
    for _ in 0..40 {
        run(&mut w, 1);
        assert!(lean(&w, id) < 1e-3, "наклон {}", lean(&w, id));
    }
    assert!(center(&w, id)[1] > landed[1] + 0.8);
}

/// На край палубы упал ящик: корабль качнулся, выровнялся и повёз его.
#[test]
fn a_box_falls_on_the_deck() {
    let mut w = void();
    w.set_gravity(10.0);
    let id = platform(&mut w, [0.0, 100.0, 0.0], Quat::IDENTITY);
    fit(&mut w, id, 20, Helm { way: [Some(0.0); 3], turn: [None, Some(0.0), None], up: Some(Y), pace: 4.0 });
    run(&mut w, 20);
    let load = body(&mut w, &brick([1, 1, 1], IRON), at(4.5, 103.0, 6.0), Quat::IDENTITY);
    let mut worst = 0.0f32;
    for _ in 0..120 {
        run(&mut w, 1);
        worst = worst.max(lean(&w, id));
    }
    let work: f32 = (0..4).map(|slot| worked(&w, id, slot)).sum();
    println!("ящик качнул на {worst:.4}, теперь наклон {:.5}, винты держат {work:.0} Н", lean(&w, id));
    assert!(worst < 0.05 && lean(&w, id) < 1e-3 && length(&velocity(&w, id)) < 1e-2);
    assert!((work - 5.1e5).abs() < 500.0 && (center(&w, load)[1] - center(&w, id)[1] - 1.0).abs() < 0.01);
}

/// Вверх дном — тоже наклон: из него возвращаются, хотя все стороны одинаково далеки.
#[test]
fn a_ship_turns_back_from_upside_down() {
    for (axis, degrees) in [([1.0, 0.0, 0.0], 180.0), ([0.0, 0.0, 1.0], 180.0), ([0.6, 0.0, 0.8], 179.0)] {
        let mut w = void();
        let id = body(&mut w, &brick([4, 2, 6], STONE), at(0.0, 0.0, 0.0), turned(axis, degrees));
        fit(&mut w, id, 0, Gyro { most: 2e6, level: true, still: true });
        run(&mut w, 120);
        println!("из {degrees}° за 6 с осталось {:.5}", lean(&w, id));
        assert!(lean(&w, id) < 2e-3 && length(&spin(&w, id)) < 2e-3);
    }
}

/// Отвалился угловой винт: остальные подхватили в тот же миг, палуба ровная, высота прежняя.
#[test]
fn a_ship_flies_on_without_an_engine() {
    let mut w = void();
    w.set_gravity(10.0);
    let id = platform(&mut w, [0.0, 100.0, 0.0], Quat::IDENTITY);
    // ещё два посередине бортов: без них трём оставшимся углам вес не удержать ровно
    for (slot, x) in [(8, 0.5), (9, 5.5)] {
        fit(&mut w, id, slot, Thrust { obeys: Some([0.0, 1.0]), ..engine([x, 1.0, 4.0], Y, 2.4e5) });
    }
    fit(&mut w, id, 20, Helm { way: [Some(0.0), Some(0.0), Some(6.0)], turn: [None, Some(0.0), None], up: Some(Y), pace: 4.0 });
    run(&mut w, 60);
    assert!((worked(&w, id, 0) - 8e4).abs() < 300.0, "вес поровну на шестерых: {}", worked(&w, id, 0));
    let height = center(&w, id)[1];
    assert!(w.fit(id, [0, 0, 0], 0, None));
    let mut worst = 0.0f32;
    for _ in 0..60 {
        run(&mut w, 1);
        worst = worst.max(lean(&w, id));
    }
    println!("без винта: наклон не больше {worst:.5}, высота ушла на {:.5}", center(&w, id)[1] - height);
    assert!(worst < 1e-3 && (center(&w, id)[1] - height).abs() < 1e-3);
    near(velocity(&w, id), [0.0, 0.0, 6.0], 0.01, "идёт, как шёл");
}

/// Двое тянут верёвку в разные стороны: идут туда, куда тянет сильный, и слабый этому помочь не может.
#[test]
fn the_stronger_ship_tows_the_weaker() {
    let mut w = void();
    let ship = |w: &mut World, x: f64, most: f32, speed: f32| {
        let id = body(w, &brick([2, 2, 2], STONE), at(x, 0.0, 0.0), Quat::IDENTITY);
        fit(w, id, 0, Thrust { obeys: Some([-1.0, 1.0]), ..engine([1.0; 3], [1.0, 0.0, 0.0], most) });
        fit(w, id, 1, Gyro { most: 1e6, level: true, still: true });
        fit(w, id, 20, Helm { way: [Some(speed), None, None], ..Helm::default() });
        id
    };
    let (strong, weak) = (ship(&mut w, 0.0, 6e4, -3.0), ship(&mut w, 10.0, 2e4, 3.0));
    let hook = |body, x| Hook { body: Some(body), point: at(x, 1.0, 1.0), cell: None };
    w.add_cord(Cord::new([hook(strong, 2.0), hook(weak, 0.0)], 9.0)).unwrap();
    run(&mut w, 200);
    println!("сильный идёт {:.4}, слабый {:.4}, тянут {:.0} и {:.0} Н", velocity(&w, strong)[0], velocity(&w, weak)[0], worked(&w, strong, 0), worked(&w, weak, 0));
    near(velocity(&w, strong), [-3.0, 0.0, 0.0], 0.01, "сильный");
    near(velocity(&w, weak), [-3.0, 0.0, 0.0], 0.01, "слабый");
    assert!((worked(&w, strong, 0) + 2e4).abs() < 100.0 && (worked(&w, weak, 0) - 2e4).abs() < 1.0);
}

/// Винты как попало, штурвал просит что угодно, в воздухе и в воде, с тяжестью и без неё: числа остаются числами, законы целы, сильнее своих винтов
/// корабль не разгонится.
#[test]
fn any_ship_can_be_steered() {
    in_parallel(48, |round| {
        let mut r = Random::new(round as u64 + 11);
        let mut pick = |low: f32, high: f32| low + (high - low) * (below(&mut r, 1 << 20) as f32 / (1 << 20) as f32);
        let wet = round % 3 == 0;
        let mut w = if wet { new_world() } else { sky() };
        if wet {
            lake(&mut w, [0, 0], 3, 2);
        }
        w.set_gravity(if round % 2 == 0 { 10.0 } else { 0.0 });
        let size = [pick(1.0, 6.0) as i32, pick(1.0, 4.0) as i32, pick(1.0, 8.0) as i32];
        let tip = turned([pick(-1.0, 1.0), pick(-1.0, 1.0), 0.5], pick(0.0, 60.0));
        let id = body(&mut w, &brick(size, PINE), at(0.0, if wet { 0.0 } else { 90.0 }, 0.0), tip);
        let mass = 500.0 * size.iter().product::<i32>() as f32;
        for slot in 0..pick(1.0, 12.0) as u8 {
            let point = size.map(|c| pick(0.0, c as f32) as f64);
            let way = [pick(-1.0, 1.0), pick(-1.0, 1.0), pick(-1.0, 1.0)];
            let obeys = [[0.0, 1.0], [-1.0, 1.0], [0.3, 1.0], [-0.5, 0.0]][slot as usize % 4];
            let most = mass * 10f32.powf(pick(-1.0, 1.5));
            fit(&mut w, id, slot, Thrust { obeys: Some(obeys), ..engine(point, scaled(&way, 1.0 / length(&way).max(1e-3)), most) });
        }
        if round % 4 == 1 {
            fit(&mut w, id, 30, Gyro { most: 1e4 * pick(0.1, 10.0), level: round % 8 == 1, still: false });
        }
        for order in 0..4 {
            let mut some = |most: f32| (pick(0.0, 1.0) > 0.3).then(|| pick(-most, most));
            let helm = Helm { way: [some(20.0), some(20.0), some(20.0)], turn: [some(1.0), some(1.0), some(1.0)], up: (order % 2 == 0).then_some(Y), pace: 8.0 };
            fit(&mut w, id, 40, helm);
            for _ in 0..40 {
                run(&mut w, 1);
                // улетел за край загруженного мира: стоит и ждёт, пока тот придёт
                if w.stats().waiting > 0 {
                    return;
                }
                let b = w.body(id).unwrap();
                assert!(length(&b.velocity) < 801.0 && b.velocity.iter().chain(&b.spin).all(|c| c.is_finite()), "{round}: {:?}", b.velocity);
                for fitted in w.devices(id) {
                    if let Device::Thrust(thrust) = &fitted.device {
                        let most = thrust.curve.points()[0][1];
                        let [low, high] = thrust.obeys.unwrap();
                        let slack = 1e-3 * most;
                        assert!(low * most - slack <= fitted.mean && fitted.mean <= high * most + slack, "{round}: {} из {most}", fitted.mean);
                    }
                }
            }
        }
    });
}

/// Нагруженный винтами корабль на верёвке, с гироскопом и крутой кривой — всё вместе: сумма сил равна тому, что изменило скорость.
#[test]
fn forces_told_are_forces_felt() {
    let mut w = void();
    w.set_gravity(10.0);
    let id = platform(&mut w, [0.0, 100.0, 0.0], turned([0.3, 1.0, 0.2], 30.0));
    fit(&mut w, id, 7, Thrust { medium: Medium::Any, curve: Curve::new(&[[-0.01, 5e4], [0.01, -5e4]]).unwrap(), ..engine([3.0, 0.5, 4.0], [1.0, 0.0, 0.0], 0.0) });
    fit(&mut w, id, 20, Helm { way: [Some(3.0), Some(1.0), Some(8.0)], turn: [None, Some(0.3), None], up: Some(Y), pace: 6.0 });
    run(&mut w, 5);
    for _ in 0..100 {
        let before = velocity(&w, id);
        run(&mut w, 1);
        let change = scaled(&sub3(&velocity(&w, id), &before), 48_000.0 / TICK);
        let mut force = [0.0, -4.8e5, 0.0];
        for fitted in w.devices(id) {
            if let Device::Thrust(thrust) = &fitted.device {
                let way = (0..3).fold([0.0; 3], |sum, k| add3(&sum, &scaled(&axis(&w, id, k), thrust.way[k])));
                force = add3(&force, &scaled(&way, fitted.mean));
            }
        }
        // направления взяты в конце тика, а силы — в среднем за него
        assert!(length(&sub3(&force, &change)) < 0.03 * 4.8e5, "{force:?} и {change:?}");
    }
}
