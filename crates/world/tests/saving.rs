//! Снимок мира: мир после него и мир, поднятый из него, дальше неотличимы.

mod common;
use common::*;
use kernel::check::{in_parallel, Random};
use kernel::rot::{Pose, Quat};
use kernel::section::{cell, CELLS};
use world::body::Kind;
use world::cord::{Cord, Hook, Reel};
use world::device::{Ballast, Curve, Device, Fitted, Medium, Thrust, Wing};
use world::helm::{Gyro, Helm};
use world::joint::{Axis, Drive, End, Joint};
use world::medium::Air;
use world::save::Torn;
use world::{Settings, World};

fn below(r: &mut Random, n: usize) -> usize {
    (r.next() % n as u64) as usize
}

/// Поднимает мир из снимка и ведёт оба дальше, сравнивая их целиком после каждого тика.
fn stays_the_same(mut w: World, ticks: usize, name: &str) {
    let first = w.save();
    let mut copy = World::load(&first, 3).unwrap_or_else(|e| panic!("{name}: {e:?}"));
    assert!(copy.save() == first, "{name}: поднятый мир не тот, что записан");
    for tick in 0..ticks {
        w.step(TICK);
        copy.step(TICK);
        assert_eq!(w.stats(), copy.stats(), "{name}, тик {tick}");
        assert_eq!(w.hits(), copy.hits(), "{name}, тик {tick}");
        assert_eq!((w.smashed(), w.cracked(), w.loose()), (copy.smashed(), copy.cracked(), copy.loose()), "{name}, тик {tick}");
        if tick % 5 == 0 || tick + 1 == ticks {
            assert!(w.save() == copy.save(), "{name}: миры разошлись к тику {tick}");
        }
    }
}

/// Куча падающих ящиков на разных стадиях: в полёте, при ударе, на пути ко сну и уснувшая.
#[test]
fn a_pile_goes_on_from_a_snapshot() {
    in_parallel(6, |round| {
        let mut w = new_world();
        floor(&mut w, [0, 0], 2, STONE);
        let mut r = Random::new(60 + round as u64);
        for i in 0..24 {
            let size = [1 + below(&mut r, 3) as i32, 1 + below(&mut r, 2) as i32, 1 + below(&mut r, 3) as i32];
            let state = [STONE, WOOL, SLAB, SLIME, ICE][below(&mut r, 5)];
            let rot = turned([r.signed() as f32, r.signed() as f32, r.signed() as f32 + 0.1], r.signed() as f32 * 90.0);
            body(&mut w, &brick(size, state), at(r.signed() * 3.0, 1.0 + i as f64 * 1.5, r.signed() * 3.0), rot);
        }
        for _ in 0..[2, 15, 40, 80, 160, 400][round] {
            w.step(TICK);
        }
        stays_the_same(w, 60, &format!("куча {round}"));
    });
}

/// Верёвки: провисшая, с грузом, с лебёдкой, вокруг столба и между двумя кораблями. Путь, натяжение и сон — часть мира.
#[test]
fn cords_go_on_from_a_snapshot() {
    in_parallel(4, |round| {
        let mut w = new_world();
        floor(&mut w, [0, 0], 2, STONE);
        build(&mut w, (0..14).map(|y| ([2, y, 2], STONE)).chain((3..9).map(|x| ([x, 13, 2], STONE))));
        let sky = |x: f64, y: f64, z: f64| Hook { body: None, point: at(x, y, z), cell: None };
        let on = |body, x: f64, y: f64, z: f64| Hook { body: Some(body), point: at(x, y, z), cell: Some([x, y - 0.5, z].map(|c| c as i32)) };
        let a = body(&mut w, &brick([3, 1, 2], PINE), at(7.0, 6.0, 1.0), turned([0.0, 1.0, 0.0], 20.0));
        let b = body(&mut w, &brick([1, 1, 1], WOOL), at(5.0, 3.0, 6.0), Quat::IDENTITY);
        let mut winch = Cord::new([sky(8.5, 13.0, 2.5), on(a, 1.5, 1.0, 1.0)], 7.0);
        winch.reel = Reel { speed: 0.6, most: 9e4, range: [2.0, 20.0] };
        w.add_cord(winch).unwrap();
        w.add_cord(Cord::new([on(a, 0.5, 1.0, 0.5), on(b, 0.5, 1.0, 0.5)], 5.0)).unwrap();
        // этот конец ходит вокруг столба
        let round_ = w.add_cord(Cord::new([sky(6.0, 8.0, 7.0), sky(-3.0, 6.5, 6.0)], 60.0)).unwrap();
        for tick in 0..[4, 30, 75, 300][round] {
            let turn = tick as f64 * 0.1;
            w.hook(round_, 1, sky(2.5 + 5.0 * turn.cos(), 6.5, 2.5 + 5.0 * turn.sin()));
            w.step(TICK);
        }
        if round == 2 {
            assert!(w.cord(round_).unwrap().bends().len() >= 3, "обвилась: {:?}", w.cord(round_).unwrap().bends());
        }
        stays_the_same(w, 60, &format!("верёвки {round}"));
    });
}

/// Шарниры с моторами, пружинами и пределами: сила прошлого шага и счёт оборотов тоже часть мира.
#[test]
fn joints_go_on_from_a_snapshot() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, STONE);
    let mut last = None;
    for i in 0..8 {
        let id = body(&mut w, &brick([1, 1, 1], if i == 7 { IRON } else { WOOL }), at(i as f64, 12.0, 0.0), Quat::IDENTITY);
        let end = |body, x: f64| End { body, point: at(x, 0.5, 0.5), turn: Quat::IDENTITY };
        let hold = last.map_or(End { body: None, point: at(0.0, 12.5, 0.5), turn: Quat::IDENTITY }, |b| end(Some(b), 1.0));
        w.add_joint(Joint::ball(hold, end(Some(id), 0.0)));
        last = Some(id);
    }
    let base = body(&mut w, &brick([6, 1, 4], STONE), at(8.0, 1.0, 8.0), Quat::IDENTITY);
    for (n, drive) in [
        Drive::Speed { speed: 9.0, most: 4000.0 },
        Drive::Spring { to: 2.0, stiffness: 900.0, damping: 60.0, most: 1e5 },
        Drive::Reach { to: 7.0, speed: 3.0, most: -5.0 },
        Drive::Swing { to: 1.5, hertz: 1.3, damping: 0.2, most: 1e6 },
    ]
    .into_iter().enumerate() {
        let arm = body(&mut w, &brick([1, 3, 1], PINE), at(9.0 + n as f64, 2.0, 9.0), Quat::IDENTITY);
        let mut joint = Joint::hinge(
            End { body: Some(base), point: at(1.5 + n as f64, 1.0, 1.5), turn: turned([0.0, 0.0, 1.0], 90.0) },
            End { body: Some(arm), point: at(0.5, 0.0, 0.5), turn: turned([0.0, 0.0, 1.0], 90.0) },
        );
        joint.drives[3] = Some(drive);
        if n == 1 {
            joint.axes[3] = Axis::Range { low: -1.0, high: 1.5 };
            joint.strength = [1e6, 1e6];
            joint.clear = Some([at(-1.0, 0.0, 0.0), at(2.0, 3.0, 4.0)]);
        }
        w.add_joint(joint).unwrap();
    }
    for _ in 0..70 {
        w.step(TICK);
    }
    stays_the_same(w, 80, "шарниры");
}

/// Устройства всех родов: винт в воде, пропеллер и крыло на ветру, шар, маховик и двигатель на стекле, которое вот-вот разобьётся.
#[test]
fn devices_go_on_from_a_snapshot() {
    let mut w = new_world();
    lake(&mut w, [0, 0], 3, 2);
    w.set_air(Air { density: 1.2, thinning: 1e-3, wind: [6.0, 1.0, 2.0], ..Air::default() });
    let fading = |most: f32| Curve::new(&[[-10.0, most], [5.0, 0.8 * most], [25.0, -0.1 * most]]).unwrap();
    let boat = body(&mut w, &brick([5, 2, 9], PINE), at(-20.0, -1.0, 0.0), turned([0.0, 1.0, 0.3], 20.0));
    let screw = Thrust { at: at(2.5, 0.5, 0.0), way: [0.0, 0.0, 1.0], twist: [0.0, 0.0, 0.3], medium: Medium::Water, curve: fading(9e4), ..Thrust::default() };
    assert!(w.fit(boat, [2, 0, 0], 1, Some(screw.into())));
    let plane = body(&mut w, &brick([6, 1, 6], PINE), at(10.0, 14.0, 0.0), turned([1.0, 0.0, 0.2], 8.0));
    w.body_mut(plane).unwrap().velocity = [25.0, 0.0, 3.0];
    let wing = Wing { at: at(3.0, 0.5, 3.0), normal: [0.0, 1.0, 0.0], area: 90.0, aspect: 5.0, tilt: 0.0 };
    let propeller = Thrust { at: at(6.0, 0.5, 3.0), way: [1.0, 0.0, 0.0], medium: Medium::Air, curve: fading(6e4), power: 0.7, ..Thrust::default() };
    assert!(w.fit(plane, [3, 0, 3], 0, Some(wing.into())) && w.fit(plane, [5, 0, 3], 0, Some(propeller.into())));
    let ship = body(&mut w, &brick([4, 1, 4], STONE), at(0.0, 9.0, 20.0), turned([1.0, 0.0, 0.0], 15.0));
    let lift = Thrust { at: at(2.0, 6.0, 2.0), way: [0.0, 1.0, 0.0], world: true, medium: Medium::Air, curve: Curve::flat(1.65e5), ..Thrust::default() };
    let wheel = Thrust { twist: [0.0, 1.0, 0.0], curve: fading(3e3), ..Thrust::default() };
    assert!(w.fit(ship, [1, 0, 1], 0, Some(lift.into())) && w.fit(ship, [1, 0, 1], 9, Some(wheel.into())));
    let mut cells = brick([3, 1, 1], STONE);
    cells.push(([3, 0, 0], GLASS));
    let rocket = body(&mut w, &cells, at(-10.0, 7.0, 20.0), turned([0.0, 0.0, 1.0], -80.0));
    assert!(w.fit(rocket, [3, 0, 0], 4, Some(engine([1.5, 0.5, 0.5], [1.0, 0.0, 0.0], 1.2e5).into())));
    body(&mut w, &brick([3, 1, 3], IRON), at(-10.0, 1.5, 19.0), Quat::IDENTITY);
    // а эта слушается штурвала, и на палубе у неё груз
    let barge = body(&mut w, &brick([6, 1, 8], STONE), at(30.0, 20.0, 0.0), turned([1.0, 0.0, 0.4], 12.0));
    body(&mut w, &brick([1, 1, 1], IRON), at(31.0, 23.0, 2.0), Quat::IDENTITY);
    for (slot, x, z) in [(0, 0.5, 0.5), (1, 5.5, 0.5), (2, 0.5, 7.5), (3, 5.5, 7.5)] {
        fit(&mut w, barge, slot, Thrust { obeys: Some([0.0, 1.0]), curve: fading(3e5), ..engine([x, 1.0, z], [0.0, 1.0, 0.0], 0.0) });
    }
    fit(&mut w, barge, 4, Wing { at: at(3.0, 1.0, 0.0), normal: [1.0, 0.0, 0.0], area: 30.0, aspect: 2.0, tilt: 0.4 });
    fit(&mut w, barge, 5, Gyro { most: 3e4, level: true, still: true });
    fit(&mut w, barge, 6, Thrust { curve: Curve::new(&[[-0.01, 4e4], [0.01, -4e4]]).unwrap(), ..engine([3.0, 0.5, 4.0], [1.0, 0.0, 0.0], 0.0) });
    fit(&mut w, barge, 7, Helm { way: [None, Some(0.5), Some(4.0)], turn: [None, Some(0.2), None], up: Some([0.0, 1.0, 0.0]), pace: 3.0 });
    fit(&mut w, barge, 8, Ballast::new(at(1.0, 2.0, 6.0), [2.0, 1.5, 0.5], 1234.5).unwrap());
    for _ in 0..7 {
        w.step(TICK);
    }
    let works = |f: &Fitted| f.mean != 0.0 || matches!(f.device, Device::Helm(_) | Device::Ballast(_));
    for id in [boat, plane, ship, rocket, barge] {
        let idle: Vec<_> = w.devices(id).filter(|f| !works(f)).collect();
        assert!(idle.is_empty(), "каждому есть за что взяться: {idle:?}");
    }
    stays_the_same(w, 80, "устройства");
}

/// Лодки с пробоиной и водой в трюме, река, ветер: увлечённая вода и корпус переживают снимок.
#[test]
fn water_goes_on_from_a_snapshot() {
    let boat = |hole: bool| {
        let mut cells = Vec::new();
        for (at, state) in brick([5, 4, 9], PINE) {
            let inside = (1..4).contains(&at[0]) && at[1] > 0 && (1..8).contains(&at[2]);
            if !inside && !(hole && at == [0, 1, 4]) {
                cells.push((at, state));
            }
        }
        cells
    };
    for (round, ticks) in [1usize, 25, 200].into_iter().enumerate() {
        let mut w = new_world();
        lake(&mut w, [0, 0], 3, 2);
        w.set_air(Air { density: 1.2, wind: [6.0, 0.0, 2.0], ..Air::default() });
        body(&mut w, &boat(false), at(-20.0, -1.0, 0.0), turned([0.0, 1.0, 0.3], 20.0));
        let leaky = body(&mut w, &boat(false), at(6.0, -1.5, -8.0), turned([0.1, 1.0, 0.0], 70.0));
        let full = body(&mut w, &boat(false), at(20.0, 0.5, 12.0), Quat::IDENTITY);
        assert!(w.fill_room(full, 0, 1, 20.0));
        body(&mut w, &brick([2, 2, 2], PINE), at(0.0, 6.0, 20.0), Quat::IDENTITY);
        for _ in 0..30 {
            w.step(TICK);
        }
        // борт пробит уже на плаву: отсек держится только памятью корпуса
        let mut states = vec![AIR; CELLS];
        boat(true).into_iter().for_each(|(at, state)| states[cell(at[0] as usize, at[1] as usize, at[2] as usize)] = state);
        let holed = section(&w, &states);
        assert!(w.put_section(leaky, [0; 3], holed, &[]));
        for _ in 0..ticks {
            w.step(TICK);
        }
        let rooms = w.rooms(leaky);
        println!("вода {round}: {rooms:?}");
        assert!(round == 2 || rooms.iter().any(|r| r.leaky && r.water > 0.0), "{round}: {rooms:?}");
        stays_the_same(w, 60, &format!("вода {round}"));
    }
}

/// Снимок посреди крушения: трещины ещё не зажили, а о вынутых блоках ещё не спросили, не распалось ли тело.
#[test]
fn breaking_goes_on_from_a_snapshot() {
    in_parallel(6, |round| {
        // у нечётных работы на тик отпущено так мало, что снимок застаёт недосчитанный тик
        let mut w = scene_world(Settings { laws: true, effort: [0.6, 1e-3][round % 2], ..Settings::default() });
        floor(&mut w, [0, 0], 3, STONE);
        build(&mut w, (0..12).flat_map(|z| (0..8).map(move |y| ([10, y, z], if (y + z) % 3 == 0 { BRICK } else { GLASS }))));
        let ship: Vec<_> = brick([7, 2, 3], BRICK).into_iter().map(|(c, s)| (c, if c[0] == 3 { GLASS } else { s })).collect();
        let ids: Vec<_> = (0..3).map(|i| body(&mut w, &ship, at(-8.0 - 9.0 * i as f64, 1.5 + i as f64, 1.0 + 3.0 * i as f64), turned([0.0, 1.0, 0.2], 11.0 * round as f32))).collect();
        ids.iter().for_each(|&id| w.body_mut(id).unwrap().velocity = [16.0, 2.0, 0.0]);
        let (mut cracked, mut smashed) = (0, 0);
        for _ in 0..[14, 60, 22, 90, 34, 140][round] {
            w.step(TICK);
            cracked += w.cracked().len();
            smashed += w.smashed().len();
        }
        println!("крушение {round}: треснуло {cracked}, сломано {smashed}");
        // игрок вынул блок, и тут же снимок
        let mut states = vec![AIR; CELLS];
        ship.iter().filter(|(c, _)| c[0] != 3).for_each(|(c, s)| states[cell(c[0] as usize, c[1] as usize, c[2] as usize)] = *s);
        let cut = section(&w, &states);
        w.put_section(ids[2], [0; 3], cut, &[]);
        stays_the_same(w, 60, &format!("крушение {round}"));
    });
}

/// Приказы после снимка тоже дают одно и то же: номера тел, правка блоков, удары.
#[test]
fn orders_after_a_snapshot_agree() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 1, STONE);
    let ids: Vec<_> = (0..6).map(|i| body(&mut w, &brick([1, 1, 1], STONE), at(i as f64 * 2.0 - 6.0, 0.0, 0.0), Quat::IDENTITY)).collect();
    w.remove_body(ids[2]);
    w.remove_body(ids[4]);
    let data = w.save();
    let mut copy = World::load(&data, 1).unwrap();
    let orders = |w: &mut World| {
        let a = body(w, &brick([2, 1, 1], WOOL), at(0.0, 4.0, 0.0), Quat::IDENTITY);
        let b = body(w, &brick([1, 2, 1], PINE), at(3.0, 5.0, 0.0), Quat::IDENTITY);
        w.body_mut(ids[0]).unwrap().strike([300.0, 900.0, 50.0], at(-6.0, 0.5, 0.0));
        assert!(w.body(ids[2]).is_none());
        w.body_mut(ids[1]).unwrap().kind = Kind::Driven;
        w.body_mut(ids[1]).unwrap().drive(Pose { at: at(-4.0, 2.0, 1.0), rot: turned([0.0, 1.0, 0.0], 30.0) });
        for _ in 0..50 {
            w.step(TICK);
        }
        (a, b, w.save())
    };
    let (first, second) = (orders(&mut w), orders(&mut copy));
    assert_eq!((first.0, first.1), (second.0, second.1));
    assert!(first.2 == second.2);
}

/// Обрезанный, чужой и испорченный снимок — отказ без паники и без гигабайтов памяти.
#[test]
fn a_damaged_snapshot_is_refused() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 1, STONE);
    let a = body(&mut w, &brick([2, 1, 2], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    let b = body(&mut w, &brick([1, 1, 1], WOOL), at(0.0, 1.0, 0.0), Quat::IDENTITY);
    let end = |body| End { body: Some(body), point: at(0.5, 0.5, 0.5), turn: Quat::IDENTITY };
    w.add_joint(Joint::weld(end(a), end(b))).unwrap();
    let thrust = Thrust { way: [1.0, 0.0, 0.0], curve: Curve::new(&[[0.0, 90.0], [4.0, 0.0]]).unwrap(), ..Thrust::default() };
    assert!(w.fit(a, [0, 0, 0], 0, Some(thrust.clone().into())) && w.fit(a, [1, 0, 0], 0, Some(Wing::default().into())));
    fit(&mut w, a, 1, Thrust { obeys: Some([0.0, 1.0]), ..thrust });
    fit(&mut w, a, 2, Gyro { most: 1e4, level: true, still: false });
    fit(&mut w, a, 3, Helm { way: [Some(1.0), None, None], up: Some([0.0, 1.0, 0.0]), ..Helm::default() });
    fit(&mut w, a, 4, Ballast::new([0; 3], [1.0; 3], 10.0).unwrap());
    for _ in 0..5 {
        w.step(TICK);
    }
    let data = w.save();
    assert_eq!(World::load(&[], 1).err(), Some(Torn::Foreign));
    assert_eq!(World::load(b"something else entirely", 1).err(), Some(Torn::Foreign));
    in_parallel(16, |round| {
        let mut r = Random::new(round as u64);
        for _ in 0..12 {
            let cut = below(&mut r, data.len());
            assert!(World::load(&data[..cut], 1).is_err());
            let mut other = data.clone();
            for _ in 0..=below(&mut r, 3) {
                let i = below(&mut r, data.len());
                other[i] = below(&mut r, 256) as u8;
            }
            // испорченное может случайно оказаться верным миром: тогда он просто обязан жить дальше
            if let Ok(mut world) = World::load(&other, 1) {
                world.step(TICK);
            }
        }
    });
}
