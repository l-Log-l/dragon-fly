//! Лента: поверхность бежит, а блок стоит. Всё сверяется с законом Кулона и Ньютона, а не с тем, что вышло в прошлый раз.

mod common;
use common::*;
use kernel::rot::Quat;
use solver::small::V3;
use world::device::{Belt, Device};
use world::slots::Id;
use world::World;

/// Трение камня о камень и камня о лёд, см. [`common::scene_world`].
const RUB: f32 = 0.7;
const FALL: f32 = 10.0;

/// Лента, верх которой едет по x.
fn run(speed: f32) -> Belt {
    Belt { turn: [0.0, 0.0, -speed], friction: -1.0, ..Belt::default() }
}

fn ground(state: u32) -> World {
    let mut w = new_world();
    w.set_gravity(FALL);
    floor(&mut w, [0, 0], 3, state);
    w
}

/// Дорожка рельефа под z = 0..3.
fn road(w: &mut World, belt: Option<Belt>) {
    for x in -40..40 {
        for z in 0..3 {
            assert!(w.belt([x, -1, z], belt));
        }
    }
}

fn crate_on(w: &mut World, x: f64, y: f64) -> Id {
    body(w, &brick([1, 1, 1], STONE), at(x, y, 1.0), Quat::IDENTITY)
}

/// Ящик на ленте разгоняется трением, μg, и дальше едет ровно с ней. Встала лента — тормозит он тем же трением.
#[test]
fn a_crate_catches_up_with_the_belt() {
    let mut w = ground(STONE);
    road(&mut w, Some(run(4.0)));
    let id = crate_on(&mut w, -20.0, 0.0);
    common::run(&mut w, 4);
    near(velocity(&w, id), [RUB * FALL * 0.2, 0.0, 0.0], 0.05, "0,2 с разгона");
    common::run(&mut w, 40);
    near(velocity(&w, id), [4.0, 0.0, 0.0], 0.01, "едет с лентой");
    road(&mut w, None);
    common::run(&mut w, 6);
    near(velocity(&w, id), [4.0 - RUB * FALL * 0.3, 0.0, 0.0], 0.05, "лента встала, 0,3 с");
    common::run(&mut w, 40);
    assert!(w.body(id).unwrap().asleep(), "встал и уснул");
    // спящего она понесёт снова
    road(&mut w, Some(run(-3.0)));
    common::run(&mut w, 40);
    near(velocity(&w, id), [-3.0, 0.0, 0.0], 0.01, "разбудила и везёт обратно");
}

/// Лента медленнее порога сна всё равно везёт: за десять секунд ящик проходит с нею весь путь.
#[test]
fn a_creeping_belt_does_not_let_it_sleep() {
    let mut w = ground(STONE);
    road(&mut w, Some(run(0.01)));
    let id = crate_on(&mut w, 0.0, 0.0);
    common::run(&mut w, 40);
    let from = center(&w, id)[0];
    common::run(&mut w, 200);
    let gone = center(&w, id)[0] - from;
    println!("за 10 с прошёл {gone:.4}, лента — 0.1");
    assert!((gone - 0.1).abs() < 0.002 && !w.body(id).unwrap().asleep());
}

/// Упёрся в стену — стоит и спит, а лента скользит под ним.
#[test]
fn a_wall_stops_it_and_it_sleeps() {
    let mut w = ground(STONE);
    build(&mut w, (0..3).flat_map(|y| (0..3).map(move |z| ([6, y, z], STONE))));
    road(&mut w, Some(run(2.0)));
    let id = crate_on(&mut w, 0.0, 0.0);
    common::run(&mut w, 160);
    let x = center(&w, id)[0];
    assert!((x - 5.5).abs() < 0.01 && w.body(id).unwrap().asleep(), "стоит на {x}, скорость {}", speed(&w, id));
}

/// Лента на корабле, который сам едет по гладкому: сколько импульса получил ящик, столько же корабль — в другую сторону.
#[test]
fn the_ship_is_pushed_back() {
    let mut w = ground(ICE);
    // лёд здесь не совсем гладкий, а закон нужен чистый: низ корабля скользит без трения вовсе
    let deck = brick([20, 1, 3], STONE);
    let ship = body(&mut w, &deck, at(-10.0, 0.0, 0.0), Quat::IDENTITY);
    for (cell, _) in &deck {
        assert!(w.fit(ship, *cell, 0, Some(Belt { slide: [0.0; 3], turn: [0.0, 0.0, -3.0], friction: RUB }.into())));
    }
    for x in -48..48 {
        for z in -48..48 {
            assert!(w.belt([x, -1, z], Some(Belt { friction: 0.0, ..Belt::default() })));
        }
    }
    let id = body(&mut w, &brick([1, 1, 1], STONE), at(-8.0, 1.0, 1.0), Quat::IDENTITY);
    common::run(&mut w, 60);
    let (box_, own) = (velocity(&w, id), velocity(&w, ship));
    println!("ящик {box_:?}, корабль {own:?}");
    assert!((box_[0] - own[0] - 3.0).abs() < 0.02, "относительно палубы ящик едет с лентой");
    assert!((1000.0 * box_[0] + 60_000.0 * own[0]).abs() < 30.0, "вместе они стоят: {}", 1000.0 * box_[0] + 60_000.0 * own[0]);
}

/// Гусеницы: у ленты, огибающей блок, низ бежит назад, и корабль едет вперёд со скоростью ленты, а разгоняет его трение.
#[test]
fn tracks_drive_the_ship() {
    let mut w = ground(STONE);
    let hull = brick([6, 1, 4], STONE);
    let ship = body(&mut w, &hull, at(-30.0, 0.0, 0.0), Quat::IDENTITY);
    common::run(&mut w, 20);
    for (cell, _) in hull.iter().filter(|(cell, _)| cell[2] == 0 || cell[2] == 3) {
        assert!(w.fit(ship, *cell, 0, Some(run(6.0).into())));
    }
    common::run(&mut w, 4);
    let early = velocity(&w, ship)[0];
    assert!(early > 0.5 && early <= RUB * FALL * 0.2 + 0.05, "за 0,2 с {early}, трение даёт не больше {}", RUB * FALL * 0.2);
    common::run(&mut w, 100);
    near(velocity(&w, ship), [6.0, 0.0, 0.0], 0.05, "едет со скоростью гусениц");
    // борта — в разные стороны: разворот на месте
    for (cell, _) in hull.iter().filter(|(cell, _)| cell[2] == 0 || cell[2] == 3) {
        assert!(w.fit(ship, *cell, 0, Some(run(if cell[2] == 0 { 2.0 } else { -2.0 }).into())));
    }
    common::run(&mut w, 60);
    let turn = spin(&w, ship);
    println!("разворот {turn:?}");
    assert!(turn[1].abs() > 0.2 && speed(&w, ship) < 0.3, "ход {}, вращение {turn:?}", speed(&w, ship));
}

/// Лента тянет грузы в стопке и не трясёт их: через пять секунд верхний всё ещё над нижним.
#[test]
fn a_stack_rides_together() {
    let mut w = ground(STONE);
    let ids: Vec<_> = (0..5).map(|i| crate_on(&mut w, -30.0, i as f64)).collect();
    // разгон — десятая доля тяжести: столб из пяти стоит на ребре уже при пятой
    for tick in 1..=60 {
        road(&mut w, Some(run(0.05 * tick as f32)));
        common::run(&mut w, 1);
    }
    common::run(&mut w, 80);
    let low = center(&w, ids[0]);
    for (i, &id) in ids.iter().enumerate() {
        let c = center(&w, id);
        assert!((c[0] - low[0]).abs() < 0.15 && (c[1] - low[1] - i as f64).abs() < 0.02, "ящик {i}: {c:?}, нижний {low:?}");
        near(velocity(&w, id), [3.0, 0.0, 0.0], 0.05, &format!("ящик {i}"));
    }
}

/// Своё трение: каток, на котором не удержаться, и резина, с которой не сползти.
#[test]
fn a_block_may_have_its_own_friction() {
    for (friction, slides) in [(0.0, true), (3.0, false)] {
        let mut w = ground(ICE);
        road(&mut w, Some(Belt { friction, ..Belt::default() }));
        let id = crate_on(&mut w, 0.0, 0.0);
        w.body_mut(id).unwrap().velocity = [5.0, 0.0, 0.0];
        common::run(&mut w, 20);
        println!("трение {friction}: через секунду {:?}", velocity(&w, id));
        assert_eq!(velocity(&w, id)[0] > 4.5, slides);
    }
}

#[test]
fn nonsense_is_refused_and_a_snapshot_goes_on() {
    let mut w = ground(STONE);
    for bad in [f32::NAN, f32::INFINITY, 1e9] {
        assert!(!w.belt([0, -1, 0], Some(Belt { slide: [bad, 0.0, 0.0], ..Belt::default() })) && !w.belt([0, -1, 0], Some(Belt { friction: bad, ..Belt::default() })));
    }
    road(&mut w, Some(run(4.0)));
    let ship = body(&mut w, &brick([6, 1, 3], STONE), at(-20.0, 0.0, 0.0), Quat::IDENTITY);
    let device: Device = Belt { slide: [0.0, 0.0, 1.0], turn: [0.3, 0.0, -2.0] as V3, friction: 0.5 }.into();
    assert!(w.fit(ship, [2, 0, 1], 0, Some(device)));
    crate_on(&mut w, -18.0, 1.0);
    common::run(&mut w, 15);
    let mut twin = World::load(&w.save(), 1).unwrap();
    common::run(&mut w, 60);
    common::run(&mut twin, 60);
    assert!(w.save() == twin.save(), "бит в бит");
}
