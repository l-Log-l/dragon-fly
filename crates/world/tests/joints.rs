//! Шарниры, приводы, тяжёлое на лёгком, сон и загрузка мира.

mod common;
use common::*;
use kernel::rot::{Pose, Quat};
use world::body::Kind;
use world::joint::{Axis, Drive, End, Joint};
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
        // вес стоящих на палубе не копится
        w.body_mut(b).unwrap().push([0.0, -1e5, 0.0], at(place[0], place[1], place[2]));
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
