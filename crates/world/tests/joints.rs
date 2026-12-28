//! Шарниры, приводы, тяжёлое на лёгком, сон и загрузка мира.

mod common;
use common::*;
use kernel::rot::{Pose, Quat};
use world::body::Kind;
use world::joint::{Axis, Drive, End, Joint};
use world::math::PI;
use world::World;

fn world_end(x: f64, y: f64, z: f64) -> End {
    End { body: None, point: at(x, y, z), turn: Quat::IDENTITY }
}

fn end(body: u64, x: f64, y: f64, z: f64) -> End {
    End { body: Some(body), point: at(x, y, z), turn: Quat::IDENTITY }
}

/// Насколько запертые оси шарнира не на месте.
fn slack(w: &world::World, id: u64) -> f32 {
    let (place, joint) = (w.joint_place(id).unwrap(), w.joint(id).unwrap());
    (0..6).filter(|&i| joint.axes[i] == Axis::Locked).map(|i| place[i].abs()).fold(0.0, f32::max)
}

#[test]
fn pendulum_keeps_its_period_and_length() {
    let mut w = new_world();
    // груз 1×1×1 на плече 4: ось вращения — x, начальное отклонение 0,1 рад
    let angle = 0.1f64;
    let rot = turned([1.0, 0.0, 0.0], 0.1f32.to_degrees());
    let b = body(&mut w, &brick([1, 1, 1], STONE), at(0.0, 400.0, 0.0), rot);
    let j = {
        let hook = end(b, 0.5, 4.5, 0.5);
        let top = w.body(b).unwrap().frame().point(hook.point);
        w.add_joint(Joint::hinge(End { body: None, point: top, turn: Quat::IDENTITY }, hook)).unwrap()
    };
    let mut crossings = Vec::new();
    let mut last = angle;
    let mut worst = 0.0f32;
    let mut most = 0.0f64;
    for tick in 0..1200 {
        run(&mut w, 1);
        let now = w.joint_place(j).unwrap()[3] as f64;
        if last < 0.0 && now >= 0.0 {
            crossings.push(tick as f64 + last / (last - now));
        }
        last = now;
        worst = worst.max(slack(&w, j));
        if tick > 1000 {
            most = most.max(now.abs());
        }
    }
    let period = (crossings[crossings.len() - 1] - crossings[0]) / (crossings.len() - 1) as f64 * 0.05;
    // физический маятник: T = 2π·√((l² + 1/6) / (g·l))
    let want = 2.0 * std::f64::consts::PI * ((16.0f64 + 1.0 / 6.0) / 40.0).sqrt() * (1.0 + angle * angle / 16.0);
    println!("период {period:.4}, по формуле {want:.4}; размах через минуту {most:.4} из {angle}; шарнир разошёлся на {worst:.1e}");
    assert!((period / want - 1.0).abs() < 0.01 && worst < 1e-3 && most > 0.07 && most < 0.105);
}

/// Груз на 30 лёгких звеньях качается полминуты. Возвращает наибольшее расхождение шарниров и среднюю силу крепления.
fn chain(edge: i32, speed: f32) -> (f32, f64) {
    let mut w = new_world();
    let mut last = world_end(0.5, 401.0, 0.5);
    let mut joints = Vec::new();
    for i in 0..30 {
        let b = body(&mut w, &brick([1, 1, 1], WOOL), at(0.0, 400.0 - i as f64, 0.0), Quat::IDENTITY);
        joints.push(w.add_joint(Joint::ball(last, end(b, 0.5, 1.0, 0.5))).unwrap());
        last = end(b, 0.5, 0.0, 0.5);
    }
    let half = edge as f64 / 2.0;
    let load = body(&mut w, &brick([edge; 3], STONE), at(0.5 - half, 371.0 - 2.0 * half, 0.5 - half), Quat::IDENTITY);
    joints.push(w.add_joint(Joint::ball(last, end(load, half, 2.0 * half, half))).unwrap());
    w.body_mut(load).unwrap().velocity = [speed, 0.0, 0.0];
    let (mut worst, mut force) = (0.0f32, 0.0f64);
    for _ in 0..600 {
        run(&mut w, 1);
        worst = worst.max(joints.iter().map(|&j| slack(&w, j)).fold(0.0, f32::max));
        force += w.joint(joints[0]).unwrap().force[1] as f64 / 600.0;
    }
    (worst, force)
}

#[test]
fn chain_of_bodies_holds_a_heavy_load() {
    for (edge, speed) in [(4, 0.0), (4, 0.05), (4, 3.0), (16, 0.5), (16, 3.0)] {
        let weight = (edge * edge * edge) as f64 * 1e4 + 30.0 * 100.0;
        let (worst, force) = chain(edge, speed);
        println!("{:.0} т на 30 звеньях по 10 кг, толчок {speed}: разошлись на {worst:.1e}, крепление держит {:.4} веса", weight / 1e4, force / weight);
        assert!(worst < 5e-3 && (force / weight - 1.0).abs() < 0.02);
    }
}

#[test]
fn motor_turns_with_its_strength() {
    let mut w = new_world();
    w.set_gravity(0.0);
    let b = body(&mut w, &brick([5, 1, 1], STONE), at(0.0, 400.0, 0.0), Quat::IDENTITY);
    let turn = turned([0.0, 1.0, 0.0], 90.0);
    let mut hinge = Joint::hinge(End { body: None, point: at(2.5, 400.5, 0.5), turn }, End { body: Some(b), point: at(2.5, 0.5, 0.5), turn });
    // момент инерции поперёк: 5000/12·(25 + 1)
    hinge.drives[3] = Some(Drive::Speed { speed: 4.0, most: 5000.0 });
    let j = w.add_joint(hinge).unwrap();
    run(&mut w, 20);
    let inertia = 5000.0 / 12.0 * 26.0;
    let spin = w.body(b).unwrap().spin;
    let size = (spin[0] * spin[0] + spin[1] * spin[1] + spin[2] * spin[2]).sqrt();
    assert!((size - 5000.0 / inertia).abs() < 2e-3, "за секунду разогнался до {size}, должен до {}", 5000.0 / inertia);
    w.joint_mut(j).unwrap().drives[3] = Some(Drive::Speed { speed: 4.0, most: 1e7 });
    run(&mut w, 100);
    let place = w.joint_place(j).unwrap();
    assert!((place[3] - (20.0 + 0.23)).abs() < 0.3, "пять секунд по 4 рад/с без сброса угла: {place:?}");
    assert!(slack(&w, j) < 1e-3, "{place:?}");
}

#[test]
fn spring_oscillates_and_a_limit_stops() {
    let mut w = new_world();
    let b = body(&mut w, &brick([1, 1, 1], STONE), at(0.0, 400.0, 0.0), Quat::IDENTITY);
    let mut slider = Joint::slider(End { body: None, point: at(0.5, 400.5, 0.5), turn: turned([0.0, 0.0, 1.0], 90.0) }, End { body: Some(b), point: at(0.5, 0.5, 0.5), turn: turned([0.0, 0.0, 1.0], 90.0) });
    slider.axes[0] = Axis::Range { low: -1.0, high: 1.0 };
    let j = w.add_joint(slider).unwrap();
    run(&mut w, 60);
    let place = w.joint_place(j).unwrap();
    assert!((place[0] + 1.0).abs() < 2e-3, "упал до предела: {place:?}");
    assert!((w.joint(j).unwrap().force[1] - 10_000.0).abs() < 20.0, "предел держит вес: {:?}", w.joint(j).unwrap().force);
    w.joint_mut(j).unwrap().drives[0] = Some(Drive::Spring { to: 0.0, stiffness: 40_000.0, damping: 8_000.0, most: 1e9 });
    run(&mut w, 200);
    let place = w.joint_place(j).unwrap();
    assert!((place[0] + 0.25).abs() < 2e-3, "пружина просела на вес/жёсткость: {place:?}");
}

#[test]
fn overloaded_joint_breaks_and_lets_go() {
    let mut w = new_world();
    let b = body(&mut w, &brick([2, 1, 1], STONE), at(0.0, 400.0, 0.0), Quat::IDENTITY);
    let mut weld = Joint::weld(world_end(0.0, 400.5, 0.5), end(b, 0.0, 0.5, 0.5));
    weld.strength = [1e9, 21_000.0]; // вес 20 кН на плече 1: момент 20 кН·м
    let j = w.add_joint(weld).unwrap();
    run(&mut w, 40);
    assert!(w.joint(j).is_some() && slack(&w, j) < 1e-3, "держит");
    w.body_mut(b).unwrap().push([0.0, -3000.0, 0.0], at(1.0, 400.5, 0.5));
    w.step(TICK);
    assert_eq!(w.broken().iter().map(|b| b.0).collect::<Vec<_>>(), vec![j]);
    assert!(w.joint(j).is_none());
    run(&mut w, 20);
    assert!(height(&w, b) < 397.0, "дальше падает");
}

#[test]
fn heavy_ship_stands_on_a_light_block() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, STONE);
    let part = body(&mut w, &brick([1, 1, 1], WOOL), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    // 12 000 т на 10 кг
    let ship = body(&mut w, &brick([24, 21, 24], STONE), at(-11.5, 1.2, -11.5), Quat::IDENTITY);
    let mut low = f64::MAX;
    for _ in 0..60 {
        w.step(TICK);
        assert_eq!(w.stats().tally.broken, 0, "{:?}", w.stats().tally);
        low = low.min(height(&w, ship) - 10.5);
    }
    println!("корабль на {:.4} над полом (низшая точка {low:.4}), деталь {:.4}", height(&w, ship) - 10.5, height(&w, part));
    assert!(low > 0.9);
}

#[test]
fn tower_stands_and_wakes_when_the_ground_goes() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 1, STONE);
    let tower: Vec<_> = (0..12).map(|i| body(&mut w, &brick([1, 1, 1], STONE), at(0.02 * (i % 3) as f64, i as f64 * 1.01, 0.0), Quat::IDENTITY)).collect();
    run(&mut w, 120);
    for (i, &b) in tower.iter().enumerate() {
        assert!((height(&w, b) - i as f64 - 0.5).abs() < 5e-3, "этаж {i}: {}", height(&w, b));
        assert!(w.body(b).unwrap().asleep());
    }
    // убрали пол: проснулись и полетели все
    let hole = kernel::section::Section::new(kernel::section::Packed::single(AIR), Vec::new(), w.blocks());
    w.put_terrain([0, -1, 0], hole);
    let slab = kernel::section::Section::new(kernel::section::Packed::single(AIR), Vec::new(), w.blocks());
    for x in -1..1 {
        for z in -1..1 {
            w.put_terrain([x, -1, z], slab.clone());
        }
    }
    run(&mut w, 20);
    for (i, &b) in tower.iter().enumerate() {
        assert!((height(&w, b) - i as f64 - 0.5 + 5.1).abs() < 0.2, "этаж {i}: {}", height(&w, b));
    }
}

#[test]
fn body_waits_at_the_edge_of_the_loaded_world() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 1, STONE); // загружено от -16 до 16
    let b = body(&mut w, &brick([1, 1, 1], STONE), at(8.0, 0.0, 0.0), Quat::IDENTITY);
    w.body_mut(b).unwrap().velocity = [30.0, 6.0, 0.0];
    run(&mut w, 20);
    let x = center(&w, b)[0];
    assert!(x < 15.5 && x > 9.0 && w.stats().waiting == 1, "{x}");
    assert!(w.wanted().any(|s| s == [1, 0, 0]));
    let v = w.body(b).unwrap().velocity;
    floor(&mut w, [2, 0], 1, STONE);
    run(&mut w, 1);
    assert!(center(&w, b)[0] > x + 1.0 && v[0] > 25.0, "мир подгрузился — летит дальше с той же скоростью {v:?}");
}

/// Корабль, который видят издалека: мир вокруг него не считается.
#[test]
fn held_body_stays_and_remembers_its_speed() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, STONE);
    let b = body(&mut w, &brick([2, 2, 2], STONE), at(0.0, 9.0, 0.0), Quat::IDENTITY);
    w.body_mut(b).unwrap().velocity = [3.0, 1.0, 0.0];
    run(&mut w, 5);
    let (place, v) = (center(&w, b), w.body(b).unwrap().velocity);
    w.body_mut(b).unwrap().held = true;
    let hit = body(&mut w, &brick([1, 1, 1], STONE), at(place[0] + 4.0, place[1] - 0.5, -0.5), Quat::IDENTITY);
    w.body_mut(hit).unwrap().velocity = [-20.0, 2.0, 0.0];
    for _ in 0..20 {
        // ни вес стоящих на палубе не копится, ни удары
        w.body_mut(b).unwrap().push([0.0, -1e5, 0.0], at(place[0], place[1], place[2]));
        w.strike(b, [1e5, 0.0, 0.0], at(place[0], place[1], place[2]));
        w.step(TICK);
    }
    assert!(center(&w, b) == place && w.body(b).unwrap().velocity == v, "сдвинулось: {:?}", center(&w, b));
    assert!(center(&w, hit)[0] > place[0] + 1.0, "брошенный ящик отскочил, а не прошёл насквозь: {:?}", center(&w, hit));
    w.remove_body(hit);
    let copy = World::load(&w.save(), 1).expect("снимок цел");
    assert!(copy.body(b).is_some_and(|b| b.held), "снимок помнит, что оно стоит");
    w.body_mut(b).unwrap().held = false;
    w.step(TICK);
    let now = w.body(b).unwrap().velocity;
    assert!((now[0] - v[0]).abs() < 0.01 && (now[1] - (v[1] - 0.49)).abs() < 0.03, "полетело дальше: было {v:?}, стало {now:?}");
}

#[test]
fn driven_platform_carries_a_body() {
    let mut w = new_world();
    let lift = w.add_body(Kind::Driven, Pose { at: at(0.0, 400.0, 0.0), rot: Quat::IDENTITY });
    let s = section(&w, &vec![STONE; 4096]);
    w.put_section(lift, [0, 0, 0], s, &[]);
    let b = body(&mut w, &brick([1, 1, 1], STONE), at(7.0, 416.0, 7.0), Quat::IDENTITY);
    w.body_mut(lift).unwrap().velocity = [2.0, 1.0, 0.0];
    run(&mut w, 100);
    let (place, base) = (center(&w, b), w.body(lift).unwrap().pose().at.map(|c| c as f64 / kernel::fixed::BLOCK as f64));
    println!("платформа {base:?}, груз {place:?}");
    assert!((base[0] - 10.0).abs() < 1e-3 && (base[1] - 405.0).abs() < 1e-3);
    assert!((place[1] - base[1] - 16.5).abs() < 2e-3 && place[0] > 17.0);
}

/// Подъёмник: тонна на вертикальных направляющих, внизу упор, а на ней столько же тонн груза.
fn lift(loads: usize, drive: Drive) -> (World, u64, u64, Vec<u64>) {
    let mut w = new_world();
    let up = turned([0.0, 0.0, 1.0], 90.0);
    let deck = body(&mut w, &brick([1, 1, 1], STONE), at(0.0, 400.0, 0.0), Quat::IDENTITY);
    let mut rail = Joint::slider(End { body: None, point: at(0.5, 400.5, 0.5), turn: up }, End { body: Some(deck), point: at(0.5, 0.5, 0.5), turn: up });
    rail.axes[0] = Axis::Range { low: 0.0, high: 20.0 };
    rail.drives[0] = Some(drive);
    let j = w.add_joint(rail).unwrap();
    let loads = (0..loads).map(|i| body(&mut w, &brick([1, 1, 1], STONE), at(0.0, 401.0 + i as f64, 0.0), Quat::IDENTITY)).collect();
    (w, j, deck, loads)
}

#[test]
fn drive_goes_to_its_place_and_stays_there() {
    let (mut w, j, deck, _) = lift(0, Drive::Reach { to: 5.0, speed: 2.0, most: -4.0 });
    let (mut last, mut top, mut fastest, mut brake, mut came) = (0.0f32, 0.0f32, 0.0f32, 0.0f32, 0);
    for tick in 1..=90 {
        w.step(TICK);
        let (place, pace) = (w.joint_place(j).unwrap()[0], w.body(deck).unwrap().velocity[1]);
        (top, fastest, brake) = (top.max(place), fastest.max(pace), brake.max((last - pace) / TICK));
        last = pace;
        if came == 0 && place > 4.99 {
            came = tick;
        }
    }
    let place = w.joint_place(j).unwrap()[0];
    println!("пришёл за {came} тиков, выше всего {top:.4}, быстрее всего {fastest:.3}, тормозил {brake:.2}, стоит на {place:.5}");
    assert!((50..=60).contains(&came) && top < 5.0005 && fastest < 2.001 && brake < 5.3);
    assert!((place - 5.0).abs() < 5e-4 && w.body(deck).unwrap().asleep(), "под своим весом не просел и уснул");
    // цель сменили — проснулся; ниже упора не просится и тоже засыпает
    w.joint_mut(j).unwrap().drives[0] = Some(Drive::Reach { to: -3.0, speed: 4.0, most: -4.0 });
    let mut low = 5.0f32;
    for _ in 0..70 {
        w.step(TICK);
        low = low.min(w.joint_place(j).unwrap()[0]);
    }
    assert!(low > -1e-3 && w.joint_place(j).unwrap()[0] < 1e-3 && w.body(deck).unwrap().asleep(), "встал у упора: {low}");
}

#[test]
fn drive_is_as_strong_as_told() {
    // четыре собственных веса: себя и двоих таких же поднимет, а себя и четверых — нет
    for (loads, lifts) in [(2, true), (4, false)] {
        let rises = |most: f32, ticks: usize| {
            let (mut w, j, deck, pile) = lift(loads, Drive::Reach { to: 5.0, speed: 2.0, most });
            let mut hop = 0.0f64;
            for _ in 0..ticks {
                w.step(TICK);
                hop = hop.max(height(&w, pile[0]) - height(&w, deck) - 1.0);
            }
            let place = w.joint_place(j).unwrap()[0];
            println!("груза {loads} т, сила {most}: стоит на {place:.4}, груз отрывался на {hop:.4}");
            assert!(hop < 2e-3, "груз подпрыгнул на {hop}");
            assert!(place.abs() < 2e-3 || (place - 5.0).abs() < 1e-3, "застрял на {place}");
            assert!(w.body(deck).unwrap().asleep(), "ни поднять, ни уснуть");
            place > 4.0
        };
        assert_eq!(rises(-4.0, 100), lifts, "груза {loads} т");
        // сила числом: вес всего, что едет, с недостачей и с запасом
        let weight = (loads + 1) as f32 * 1e4;
        assert!(!rises(weight * 0.98, 60) && rises(weight * 1.1, 160), "груза {loads} т");
    }
}

/// Медленный привод не засыпает на ходу, а упёршийся — засыпает: он может стоять так годами.
#[test]
fn slow_drive_does_not_fall_asleep() {
    let along = |drive: Drive, ticks: usize| {
        let (mut w, j, deck, _) = lift(0, drive);
        run(&mut w, ticks);
        (w.joint_place(j).unwrap()[0], w.body(deck).unwrap().asleep())
    };
    let (place, asleep) = along(Drive::Speed { speed: 0.01, most: -4.0 }, 400);
    assert!((place - 0.2).abs() < 2e-3 && !asleep, "за двадцать секунд — пятая часть блока: {place}");
    let (place, asleep) = along(Drive::Speed { speed: -2.0, most: -4.0 }, 40);
    assert!(place.abs() < 1e-3 && asleep, "давит в упор и спит: {place}");
    // часовая стрелка: оборот за двенадцать часов
    let mut w = new_world();
    let hand = body(&mut w, &brick([1, 5, 1], WOOL), at(0.0, 400.0, 0.0), Quat::IDENTITY);
    let mut hinge = Joint::hinge(world_end(0.0, 400.5, 0.5), end(hand, 0.0, 0.5, 0.5));
    let hour = 2.0 * PI / 43_200.0;
    hinge.drives[3] = Some(Drive::Speed { speed: hour, most: -4.0 });
    let j = w.add_joint(hinge).unwrap();
    run(&mut w, 1200);
    let place = w.joint_place(j).unwrap()[3];
    assert!((place / (60.0 * hour) - 1.0).abs() < 0.01 && !w.body(hand).unwrap().asleep(), "за минуту прошла {place}, а должна {}", 60.0 * hour);
    // вялая пружина у самого края размаха почти стоит, но дойдёт до середины
    let mut w = new_world();
    w.set_gravity(0.0);
    let b = body(&mut w, &brick([1, 1, 1], STONE), at(0.0, 400.0, 0.0), Quat::IDENTITY);
    let mut rail = Joint::slider(world_end(0.5, 400.5, 0.5), end(b, 0.5, 0.5, 0.5));
    rail.drives[0] = Some(Drive::Swing { to: 0.1, hertz: 0.02, damping: 1.0, most: 1e9 });
    let j = w.add_joint(rail).unwrap();
    run(&mut w, 1600);
    let place = w.joint_place(j).unwrap()[0];
    assert!((place - 0.1).abs() < 6e-3, "за восемьдесят секунд дошла до {place}");
}

/// Ворота упёрлись в стену, а мотор давит дальше.
#[test]
fn drive_pressed_against_a_wall_sleeps() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 1, STONE);
    build(&mut w, (0..5).flat_map(|y| (-3..9).map(move |x| ([x, y, -1], STONE))));
    let up = turned([0.0, 0.0, 1.0], 90.0);
    let gate = body(&mut w, &brick([5, 4, 1], PINE), at(1.0, 0.05, -5.0), Quat::IDENTITY);
    let mut hinge = Joint::hinge(End { body: None, point: at(1.0, 0.05, -4.5), turn: up }, End { body: Some(gate), point: at(0.0, 0.0, 0.5), turn: up });
    hinge.collide = true;
    for (n, drive) in [Drive::Speed { speed: -1.0, most: -4.0 }, Drive::Reach { to: -3.0, speed: 2.0, most: 1e6 }, Drive::Swing { to: -3.0, hertz: 1.0, damping: 0.5, most: -4.0 }].into_iter().enumerate() {
        hinge.drives[3] = Some(drive);
        let j = w.add_joint(hinge).unwrap();
        run(&mut w, 100);
        let angle = w.joint_place(j).unwrap()[3].to_degrees();
        println!("привод {n}: ворота упёрлись на {angle:.1}°, спят: {}", w.body(gate).unwrap().asleep());
        assert!(angle < -30.0 && angle > -45.0 && w.body(gate).unwrap().asleep(), "привод {n}: {angle}");
        w.joint_mut(j).unwrap().drives[3] = Some(Drive::Reach { to: 0.0, speed: 3.0, most: 1e6 });
        run(&mut w, 60);
        let angle = w.joint_place(j).unwrap()[3];
        assert!(angle.abs() < 1e-3, "привод {n}: вернулись на {angle}, спят: {}", w.body(gate).unwrap().asleep());
        w.remove_joint(j);
    }
}

#[test]
fn door_opens_by_the_right_hand() {
    let mut w = new_world();
    let up = turned([0.0, 0.0, 1.0], 90.0);
    let door = body(&mut w, &brick([3, 4, 1], PINE), at(0.0, 400.0, 0.0), Quat::IDENTITY);
    let mut hinge = Joint::hinge(End { body: None, point: at(0.0, 400.0, 0.5), turn: up }, End { body: Some(door), point: at(0.0, 0.0, 0.5), turn: up });
    hinge.drives[3] = Some(Drive::Reach { to: PI / 2.0, speed: PI, most: -4.0 });
    let j = w.add_joint(hinge).unwrap();
    let mut most = 0.0f32;
    for _ in 0..45 {
        w.step(TICK);
        most = most.max(w.joint_place(j).unwrap()[3]);
    }
    let (angle, middle) = (w.joint_place(j).unwrap()[3], center(&w, door));
    println!("дверь открыта на {:.3}°, дальше всего {:.3}°", angle.to_degrees(), most.to_degrees());
    assert!((angle - PI / 2.0).abs() < 1e-3 && most < PI / 2.0 + 2e-3 && w.body(door).unwrap().asleep());
    // вокруг «вверх» — против часовой, если смотреть сверху: с востока на север
    assert!(middle[0].abs() < 2e-3 && (middle[2] + 1.0).abs() < 2e-3, "{middle:?}");
}

/// Дверь толщиной в блок висит в проёме на середине своего крайнего блока. Косяк, у которого петля, ей не помеха. Проём по её ширине — дальний
/// угол упрётся в другой косяк, если не велено с миром не сталкиваться. Ящик на пути она отодвинет и тогда, а снятая с петли встанет на пол,
/// как всякая.
#[test]
fn a_door_passes_the_jamb_it_hangs_on() {
    for (wide, collide) in [(2, true), (3, true), (2, false)] {
        let mut w = new_world();
        floor(&mut w, [0, 0], 1, STONE);
        let hole = |x: i32, y: i32| (0..wide).contains(&x) && y < 3;
        build(&mut w, (0..5).flat_map(|y| (-3..6).filter(move |&x| !hole(x, y)).map(move |x| ([x, y, 0], STONE))));
        let up = turned([0.0, 0.0, 1.0], 90.0);
        let door = body(&mut w, &brick([2, 3, 1], PINE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
        let boxed = body(&mut w, &brick([1, 1, 1], PINE), at(1.0, 0.0, -1.1), Quat::IDENTITY);
        let mut hinge = Joint::hinge(End { body: None, point: at(0.5, 0.0, 0.5), turn: up }, End { body: Some(door), point: at(0.5, 0.0, 0.5), turn: up });
        hinge.collide = collide;
        hinge.drives[3] = Some(Drive::Reach { to: PI / 2.0, speed: 2.0, most: -4.0 });
        let j = w.add_joint(hinge).unwrap();
        run(&mut w, 80);
        let (angle, there) = (w.joint_place(j).unwrap()[3].to_degrees(), center(&w, boxed));
        println!("проём {wide}, сталкивается с миром: {collide}; дверь открылась на {angle:.2}°, ящик в {there:.2?}");
        if wide == 2 && collide {
            assert!(angle < 5.0, "сквозь дальний косяк: {angle}");
            continue;
        }
        assert!((angle - 90.0).abs() < 0.1, "застряла на {angle}");
        assert!(there[0] < 1.1 || there[2] < -1.0, "дверь прошла сквозь ящик: {there:?}");
        w.joint_mut(j).unwrap().drives[3] = Some(Drive::Reach { to: 0.0, speed: 2.0, most: -4.0 });
        run(&mut w, 60);
        assert!(w.joint_place(j).unwrap()[3].abs() < 2e-3);
        w.remove_joint(j);
        run(&mut w, 40);
        let middle = center(&w, door);
        assert!((middle[1] - 1.5).abs() < 0.01 && w.body(door).unwrap().asleep(), "без петли дверь в {middle:?}");
    }
}

/// Мост висит за середину торца, и поднятый он на полблока утоплен в стену. В полёте это ничего: корабль и его мост друг друга не замечают. А
/// сел корабль, стена стала рельефом — мост в ней и остаётся. Опускаясь, на землю он ложится, как всякий. О чужую стену он упрётся дальним
/// концом.
#[test]
fn a_bridge_keeps_its_place_in_the_ship_that_landed() {
    for landed in [true, false] {
        let mut w = new_world();
        floor(&mut w, [0, 0], 1, STONE);
        build(&mut w, (0..8).flat_map(|y| (-1..4).map(move |x| ([x, y, -1], STONE))));
        let bridge = body(&mut w, &brick([3, 1, 4], PINE), at(0.0, 2.0, 0.0), Quat::IDENTITY);
        let mut hinge = Joint::hinge(world_end(1.5, 2.5, 0.0), end(bridge, 1.5, 0.5, 0.0));
        hinge.collide = true;
        hinge.clear = landed.then(|| [at(-1.1, -0.1, -1.1), at(4.1, 8.1, 0.1)]);
        hinge.drives[3] = Some(Drive::Reach { to: -PI / 2.0, speed: 2.0, most: -4.0 });
        let j = w.add_joint(hinge).unwrap();
        run(&mut w, 100);
        let up = w.joint_place(j).unwrap()[3].to_degrees();
        println!("севший корабль: {landed}; мост поднялся на {up:.2}°, спит: {}", w.body(bridge).unwrap().asleep());
        if !landed {
            // дальний угол у самой стены: tg = 0,5 / 4
            assert!((up + 82.9).abs() < 0.2, "в чужой стене мост на {up}");
            continue;
        }
        assert!((up + 90.0).abs() < 0.1 && w.body(bridge).unwrap().asleep());
        w.joint_mut(j).unwrap().drives[3] = Some(Drive::Reach { to: PI / 2.0, speed: 2.0, most: -4.0 });
        run(&mut w, 100);
        // 4·sin a + 0,5·cos a = 2,5
        let down = w.joint_place(j).unwrap()[3].to_degrees();
        assert!((down - 31.2).abs() < 0.3 && w.body(bridge).unwrap().asleep(), "на земле мост лежит на {down}");
    }
}

/// Рука ведёт груз моторами и ни на какую ось его не сажает: все шесть у неё свободны. Поэтому и столбик в один блок для него — стена, даже если
/// упёрся в него самой серединой грани: снизу, боком или в ребро.
#[test]
fn what_the_hand_carries_meets_the_wall() {
    let side = 0.5f32.sqrt();
    // куда ведут, на сколько повернули, где столбик и сколько до него от середины груза, если они коснулись
    for (way, angle, pillar, wall) in [
        ([1.0, 0.0, 0.0], 0.0, [6, 2], 6.0 - 3.0),
        ([0.0, 1.0, 0.0], 45.0, [3, 2], 7.0 - 5.0),
        ([0.0, 1.0, 0.0], 20.0, [3, 2], 7.0 - 5.0),
        ([side, 0.0, side], 45.0, [5, 5], 8f64.sqrt()),
        ([side, 0.0, side], 30.0, [5, 5], 8f64.sqrt()),
    ] {
        let mut w = new_world();
        floor(&mut w, [0, 0], 1, STONE);
        let high = if way[1] > 0.0 { 7 } else { 0 };
        build(&mut w, (high..12).map(|y| ([pillar[0], y, pillar[1]], WOOL)));
        let rot = turned([0.0, 1.0, 0.0], angle);
        let block = body(&mut w, &brick([1, 1, 1], IRON), at(0.0, 0.0, 0.0), rot);
        let (off, from) = (center(&w, block), if pillar[0] == 5 { [3.0, 5.0, 3.0] } else { [3.0 + 0.5 * way[1] as f64, 5.0, 2.5] });
        w.body_mut(block).unwrap().place(Pose { at: at(from[0] - off[0], from[1] - off[1], from[2] - off[2]), rot });
        w.body_mut(block).unwrap().gentle = true;
        let mut hand = Joint::weld(world_end(from[0], from[1], from[2]), end(block, 0.5, 0.5, 0.5));
        hand.axes = [Axis::Free; 6];
        hand.collide = true;
        hand.drives = [0, 1, 2, 3, 4, 5].map(|i| Some(Drive::Speed { speed: if i < 3 { 5.0 * way[i] } else { 0.0 }, most: if i < 3 { 1.2e5 } else { 2e4 } }));
        w.add_joint(hand).unwrap();
        run(&mut w, 60);
        let now = center(&w, block);
        let gone: f64 = (0..3).map(|i| (now[i] - from[i]) * way[i] as f64).sum();
        // повёрнутым не вровень кубом столбик упирается не в середину грани, поэтому «сколько до него» — с запасом
        let gap = wall - 0.5 - gone;
        println!("ведут по {way:?}, повёрнут на {angle}°: до столбика {gap:.4}");
        assert!(gap > -0.01 && gap < 0.1, "прошёл сквозь столбик: {gap}");
    }
}

/// Корабль, который держат, не спит, а груз под ним уснул. Держать его шарнир от этого не перестал.
#[test]
fn a_sleeping_load_still_hangs_by_its_joint() {
    let mut w = new_world();
    let beam = body(&mut w, &brick([3, 1, 1], STONE), at(0.0, 400.0, 0.0), Quat::IDENTITY);
    w.body_mut(beam).unwrap().held = true;
    let load = body(&mut w, &brick([1, 1, 1], IRON), at(1.0, 399.0, 0.0), Quat::IDENTITY);
    let j = w.add_joint(Joint::weld(end(beam, 1.5, 0.0, 0.5), end(load, 0.5, 1.0, 0.5))).unwrap();
    run(&mut w, 60);
    let (force, load) = (w.joint(j).unwrap().force, w.body(load).unwrap());
    assert!(load.asleep() && !w.body(beam).unwrap().asleep());
    assert!((force[1] / (load.mass() * 10.0) - 1.0).abs() < 0.01, "держит {force:?}, а весит груз {}", load.mass() * 10.0);
}

/// Груз на отвесной пружине, которая тянет его на блок вверх: где он на каждом тике.
fn swinging(edge: i32, hertz: f32, damping: f32, gravity: f32, ticks: usize) -> Vec<f32> {
    let mut w = new_world();
    w.set_gravity(gravity);
    let half = edge as f64 / 2.0;
    let b = body(&mut w, &brick([edge; 3], if edge == 1 { WOOL } else { STONE }), at(0.0, 400.0, 0.0), Quat::IDENTITY);
    let up = turned([0.0, 0.0, 1.0], 90.0);
    let mut rail = Joint::slider(End { turn: up, ..world_end(half, 400.0 + half, half) }, End { turn: up, ..end(b, half, half, half) });
    rail.drives[0] = Some(Drive::Swing { to: 1.0, hertz, damping, most: 1e12 });
    let j = w.add_joint(rail).unwrap();
    (0..ticks)
        .map(|_| {
            w.step(TICK);
            w.joint_place(j).unwrap()[0]
        })
        .collect()
}

/// Пружина обещает частоту и затухание, а не «примерно так»: сверяем с решением уравнения колебаний на каждом тике. Под весом груз качается
/// так же, только вокруг места на g/ω² ниже.
#[test]
fn spring_swings_as_often_as_told() {
    let step = TICK as f64 / 4.0;
    let cases = [(1.0f32, 0.1f32), (0.25, 0.02), (3.0, 0.3), (0.5, 0.7), (1.0, 1.0), (2.0, 1.6)];
    for ((hertz, damping), gravity) in cases.into_iter().flat_map(|case| [(case, 0.0), (case, 10.0)]) {
        let (light, heavy) = (swinging(1, hertz, damping, gravity, 200), swinging(5, hertz, damping, gravity, 200));
        // y(t) = e^(−ζωt)·(−cos ωₐt − B·sin ωₐt); тело стояло и подшагом раньше, отсюда B
        let (w, z) = (2.0 * std::f64::consts::PI * hertz as f64, damping as f64);
        let (slow, fast) = (z * w, w * (z * z - 1.0).abs().sqrt());
        let part = |t: f64| if z < 1.0 { ((fast * t).cos(), (fast * t).sin()) } else if z == 1.0 { (1.0, t) } else { ((fast * t).cosh(), (fast * t).sinh()) };
        let (c, s) = part(step);
        let b = (c - (-slow * step).exp()) / s;
        let rest = 1.0 - gravity as f64 / (w * w);
        let mut worst = 0.0f64;
        for (tick, (&one, &two)) in light.iter().zip(&heavy).enumerate() {
            let t = (tick + 1) as f64 * TICK as f64;
            let (c, s) = part(t);
            let want = rest * (1.0 - (-slow * t).exp() * (c + b * s));
            worst = worst.max((one as f64 - want).abs()).max((two as f64 - want).abs());
        }
        println!("{hertz} раз в секунду, затухание {damping}, тяготение {gravity}: от формулы отошли на {worst:.1e}, а место {rest:.3}");
        assert!(worst < 1e-4 * rest.abs().max(1.0), "{hertz} Гц, затухание {damping}, тяготение {gravity}: ошибка {worst}");
    }
}

/// Сколько угодно самых тугих пружин не раскачают то, что на них стоит, даже без всякого затухания.
#[test]
fn many_stiff_springs_do_not_blow_up() {
    for (hertz, damping, each) in [(20.0, 0.0, 1), (20.0, 0.3, 4), (12.0, 0.0, 4), (3.0, 0.3, 1), (1000.0, 0.05, 2)] {
        let mut w = new_world();
        let floor = body(&mut w, &brick([5, 1, 5], STONE), at(0.0, 400.0, 0.0), Quat::IDENTITY);
        let mut joints = Vec::new();
        for (x, z) in [(0.5, 0.5), (4.5, 0.5), (0.5, 4.5), (4.5, 4.5)] {
            for _ in 0..each {
                let mut leg = Joint::new(world_end(x, 400.5, z), end(floor, x, 0.5, z), [Axis::Free; 6]);
                leg.drives[1] = Some(Drive::Swing { to: 0.0, hertz, damping, most: 1e12 });
                joints.push(w.add_joint(leg).unwrap());
            }
        }
        let mass = w.body(floor).unwrap().mass();
        // боком: тогда качаются и ход, и наклон
        w.strike(floor, [mass * 0.2, -mass, 0.0], at(4.5, 400.5, 2.5));
        let mut worst = 0.0f32;
        for tick in 0..200 {
            w.step(TICK);
            let far = joints.iter().map(|&j| w.joint_place(j).unwrap()[1].abs()).fold(0.0, f32::max);
            assert!(far < 0.6, "{hertz} Гц, затухание {damping}, на углу по {each}: на {tick}-м тике угол ушёл на {far}");
            worst = worst.max(far);
        }
        println!("{hertz} Гц, затухание {damping}, на углу по {each}: дальше всего ушли на {worst:.4}");
    }
}

/// Шарнир подняли с диска или перенесли вместе с кораблём: сколько оборотов накрутил, столько и помнит.
#[test]
fn turns_survive_a_new_joint() {
    let mut w = new_world();
    w.set_gravity(0.0);
    let b = body(&mut w, &brick([2, 2, 2], STONE), at(0.0, 400.0, 0.0), Quat::IDENTITY);
    let mut hinge = Joint::hinge(world_end(1.0, 401.0, 1.0), end(b, 1.0, 1.0, 1.0));
    hinge.drives[3] = Some(Drive::Reach { to: 21.0, speed: 12.0, most: 1e9 });
    let j = w.add_joint(hinge).unwrap();
    run(&mut w, 80);
    let old = w.joint_place(j).unwrap()[3];
    assert!((old - 21.0).abs() < 2e-3, "{old}");
    w.remove_joint(j);
    hinge.wound(old);
    hinge.drives[3] = Some(Drive::Reach { to: 0.0, speed: 12.0, most: 1e9 });
    let j = w.add_joint(hinge).unwrap();
    assert!((w.joint_place(j).unwrap()[3] - old).abs() < 1e-5);
    run(&mut w, 1);
    assert!(w.body(b).unwrap().spin[0] < -5.0, "раскручивается обратно все три оборота, а не кратчайшим путём: {:?}", w.body(b).unwrap().spin);
    run(&mut w, 80);
    assert!(w.joint_place(j).unwrap()[3].abs() < 2e-3);
}

/// Дверь открыта ровно назад: 180° и −180° — одно и то же место. Поставленная заново, она помнит, с какой стороны туда пришла: иначе
/// пределы погнали бы её на полный круг.
#[test]
fn a_half_turn_keeps_its_side() {
    for by in [179.999, 180.0, 180.001] {
        for last in [PI, -PI, 3.0 * PI] {
            let mut w = new_world();
            let b = body(&mut w, &brick([2, 2, 2], STONE), at(0.0, 400.0, 0.0), turned([1.0, 0.0, 0.0], by));
            let mut hinge = Joint::hinge(world_end(0.0, 400.0, 0.0), end(b, 0.0, 0.0, 0.0));
            hinge.wound(last);
            let j = w.add_joint(hinge).unwrap();
            let now = w.joint_place(j).unwrap()[3];
            assert!((now - last).abs() < 1e-3, "повёрнута на {by}°: помнили {last}, стало {now}");
        }
    }
}
