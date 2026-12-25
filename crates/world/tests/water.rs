//! Вода: ответы выведены из законов, а не взяты у самого движка.

mod common;
use common::*;
use kernel::fixed::BLOCK;
use kernel::rot::{Pose, Quat};
use world::joint::{End, Joint};
use world::medium::{Air, Liquid};
use world::{Settings, World};

/// Озеро без волн по краям: `half` секций от нуля, `deep` секций глубины.
fn sea(half: i32, deep: i32) -> World {
    let mut w = scene_world(Settings { heights: [-deep - 1, 8], ..Settings { laws: true, ..Settings::default() } });
    lake(&mut w, [0, 0], half, deep);
    w
}

/// Вода, которая ничего не тормозит: закон сохранения тогда виден без примесей.
fn ideal(w: &mut World) {
    w.set_liquid(1, Liquid { drag: 0.0, ..Liquid::default() });
}

fn kinetic(w: &World, id: u64) -> f64 {
    let b = w.body(id).unwrap();
    let (p, l) = b.wake();
    let dot = |a: [f32; 3], b: [f32; 3]| (0..3).map(|i| a[i] as f64 * b[i] as f64).sum::<f64>();
    b.energy() + (dot(p, b.velocity) + dot(l, b.spin)) / 2.0
}

fn size(v: [f32; 3]) -> f32 {
    (v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).sqrt()
}

/// Архимед: погружена такая доля тела, какова его плотность. Лёгкое, тяжёлое и наклонённое — одинаково.
#[test]
fn floats_at_the_draft_of_archimedes() {
    for (state, density) in [(PINE, 0.5), (WOOL, 0.01), (STONE, 1.0)] {
        let mut w = sea(2, 1);
        let id = body(&mut w, &brick([6, 2, 4], state), at(-3.0, -0.8, -2.0), turned([0.3, 0.2, 0.9], if state == STONE { 0.0 } else { 12.0 }));
        run(&mut w, 1200);
        let bottom = height(&w, id) - 1.0;
        if density < 1.0 {
            assert!((LEVEL - bottom - 2.0 * density).abs() < 0.01, "плотность {density}: осадка {}", LEVEL - bottom);
            assert!(speed(&w, id) < 0.01, "{}", speed(&w, id));
        } else {
            // весит ровно столько же, сколько вода: где отпустили, там и висит, но наружу не торчит
            assert!(LEVEL - bottom > 1.99, "осадка {}", LEVEL - bottom);
        }
    }
}

/// Тонущий камень разгоняется, пока сопротивление не сравняется с весом: `½ρCAv²`, C = 1,1 и трение о шесть граней.
#[test]
fn a_sinking_block_reaches_its_terminal_speed() {
    let mut w = sea(1, 4);
    let id = body(&mut w, &brick([1, 1, 1], IRON), at(-0.5, -4.0, -0.5), Quat::IDENTITY);
    run(&mut w, 100);
    let want = (2000.0f32 * 10.0 / (500.0 * (1.1 + 6.0 * 0.012))).sqrt();
    assert!((speed(&w, id) - want).abs() < 0.02 * want, "{} вместо {want}", speed(&w, id));
}

/// Воду вокруг тоже надо разогнать: куб весит в ней на 0,64 вытесненной воды больше.
#[test]
fn a_blow_moves_the_water_too() {
    let mut w = sea(1, 2);
    w.set_gravity(0.0);
    ideal(&mut w);
    let id = body(&mut w, &brick([2, 2, 2], STONE), at(-1.0, -16.0, -1.0), Quat::IDENTITY);
    w.step(TICK);
    let middle = w.body(id).unwrap().center_in_world();
    w.body_mut(id).unwrap().strike([80_000.0, 0.0, 0.0], middle);
    run(&mut w, 20);
    let v = w.body(id).unwrap().velocity[0];
    let want = 80_000.0 / (8000.0 + 8000.0 * 2.0 / std::f32::consts::PI);
    assert!((v - want).abs() < 0.01 * want, "{v} вместо {want}");
    // а скорость, заданную игрой, вода не отбирает
    w.body_mut(id).unwrap().velocity = [0.0, 0.0, 3.0];
    run(&mut w, 20);
    let v = w.body(id).unwrap().velocity;
    assert!(v[0].abs() < 0.01 && (v[2] - 3.0).abs() < 0.01, "{v:?}");
}

/// Доска, брошенная вкось в идеальной воде: импульс и энергия тела вместе с водой не меняются, как бы оно ни кувыркалось.
#[test]
fn ideal_water_keeps_momentum_and_energy() {
    let mut w = sea(2, 4);
    w.set_gravity(0.0);
    ideal(&mut w);
    let id = body(&mut w, &brick([6, 1, 3], PINE), at(-3.0, -32.0, -1.5), turned([0.2, 0.9, 0.3], 40.0));
    w.body_mut(id).unwrap().velocity = [1.0, 0.4, 0.3];
    w.body_mut(id).unwrap().spin = [0.3, 0.5, 0.2];
    run(&mut w, 1);
    let whole = |w: &World| {
        let b = w.body(id).unwrap();
        let (p, _) = b.wake();
        [0, 1, 2].map(|i| p[i] + b.mass() * b.velocity[i])
    };
    let (energy, push) = (kinetic(&w, id), whole(&w));
    let mut worst = 0.0f64;
    let mut turned_over = 0.0f32;
    for _ in 0..300 {
        run(&mut w, 1);
        worst = worst.max((kinetic(&w, id) / energy - 1.0).abs());
        turned_over += size(w.body(id).unwrap().spin) * TICK;
    }
    let now = whole(&w);
    let off = size([0, 1, 2].map(|i| now[i] - push[i])) / size(push);
    println!("энергия уходит на {:.3} %, импульс — на {:.4} %, повернулась на {turned_over:.1} рад", worst * 100.0, off * 100.0);
    assert!(off < 1e-3, "импульс ушёл на {off}");
    assert!(worst < 0.02, "энергия ушла на {worst}");
}

/// Длинное тело, плывущее почти вдоль себя, вода разворачивает поперёк (Мунк).
#[test]
fn a_log_turns_across_its_way() {
    let mut w = sea(2, 3);
    w.set_gravity(0.0);
    ideal(&mut w);
    let id = body(&mut w, &brick([10, 2, 2], STONE), at(-20.0, -24.0, -1.0), Quat::IDENTITY);
    w.body_mut(id).unwrap().velocity = [4.0, 0.0, 0.1];
    run(&mut w, 1);
    let first = w.body(id).unwrap().spin[1];
    run(&mut w, 60);
    let b = w.body(id).unwrap();
    // скорость уходит к +z от оси тела — нос идёт в другую сторону, угол между ними растёт
    let axis = b.frame().axes.m;
    let nose = [axis[0][0] as f32, axis[2][0] as f32];
    let sine = |a: [f32; 2], v: [f32; 3]| (a[0] * v[2] - a[1] * v[0]) / ((a[0] * a[0] + a[1] * a[1]) * (v[0] * v[0] + v[2] * v[2])).sqrt();
    assert!(first > 0.0 && sine(nose, b.velocity) > 0.05, "вращение {first}, снос {}", sine(nose, b.velocity));
}

/// Течение уносит тело со своей скоростью и не быстрее.
#[test]
fn a_current_carries_a_body_with_it() {
    let mut w = scene_world(Settings { laws: true, heights: [-1, 2], ..Settings::default() });
    // жёлоб вдоль x: уровень падает от 8 до 1, под ним — ещё пять рядов такой же воды
    let mut cells = Vec::new();
    for y in 0..8 {
        for z in -4..4 {
            for x in -8..12 {
                let state = if y == 0 || z == -4 || z == 3 || x < 0 && y > 6 { STONE } else if y < 7 { if x <= 0 { WATER } else if x < 8 { STREAM + 8 - x as u32 } else { AIR } } else { AIR };
                cells.push(([x, y, z], state));
            }
        }
    }
    for x in -2..2 {
        for y in -1..2 {
            for z in -2..2 {
                build(&mut w, [([x * 16, y * 16, z * 16], AIR)]);
            }
        }
    }
    build(&mut w, cells);
    w.set_gravity(0.0);
    w.set_liquid(1, Liquid { flow: 0.4, ..Liquid::default() });
    let id = body(&mut w, &brick([1, 1, 1], STONE), at(1.5, 3.0, -1.0), Quat::IDENTITY);
    let mut last = 0.0;
    for _ in 0..160 {
        run(&mut w, 1);
        last = w.body(id).unwrap().velocity[0];
        assert!(last < 0.4 * 1.01, "быстрее потока: {last}");
        if center(&w, id)[0] > 5.5 {
            break;
        }
    }
    println!("унесло со скоростью {last} до {:?}", center(&w, id));
    assert!(last > 0.4 * 0.6, "{last}");
}

/// Коробка плотности ½ стоит на воде ровно, только если она шире своей высоты в √1,5 раза.
#[test]
fn a_box_stands_upright_only_if_it_is_wide() {
    for (wide, tall, stands) in [(5, 4, true), (6, 5, false)] {
        let mut w = sea(2, 1);
        let id = body(&mut w, &brick([wide, tall, 14], PINE), at(-wide as f64 / 2.0, LEVEL - tall as f64 / 2.0, -7.0), turned([0.0, 0.0, 1.0], 2.0));
        run(&mut w, 1600);
        let up = w.body(id).unwrap().frame().axes.m[1][1] as f32 / (1u32 << 30) as f32;
        let lean = up.clamp(-1.0, 1.0).acos().to_degrees();
        println!("{wide}×{tall}: наклон {lean:.2}°");
        assert!(if stands { lean < 0.5 } else { lean > 8.0 }, "{wide}×{tall}: {lean}");
    }
}

/// Кузов без верха: стены и дно в один блок.
fn boat(size: [i32; 3], state: u32) -> Vec<([i32; 3], u32)> {
    brick(size, state).into_iter().filter(|([x, y, z], _)| *y == 0 || *x == 0 || *z == 0 || *x == size[0] - 1 || *z == size[2] - 1).collect()
}

/// Каменная лодка плывёт, потому что внутри сухо: осадка — по весу камня и площади дна.
#[test]
fn a_stone_boat_floats_because_it_is_hollow() {
    let mut w = sea(2, 1);
    let cells = boat([8, 6, 12], STONE);
    let id = body(&mut w, &cells, at(-4.0, -4.0, -6.0), Quat::IDENTITY);
    run(&mut w, 900);
    let draft = cells.len() as f64 / 96.0;
    let bottom = w.body(id).unwrap().pose().at[1] as f64 / (1u64 << 32) as f64;
    assert!((LEVEL - bottom - draft).abs() < 0.01, "осадка {} вместо {draft}", LEVEL - bottom);
    let rooms = w.rooms(id);
    assert_eq!((rooms.len(), rooms[0].volume, rooms[0].water), (1, 6.0 * 5.0 * 10.0, 0.0));
}

/// Качка гаснет, но не сразу: за период волны уносят около половины размаха, как у настоящих барж.
#[test]
fn heave_fades_like_a_barge() {
    let mut w = sea(2, 2);
    let cells = boat([8, 6, 12], STONE);
    let id = body(&mut w, &cells, at(-4.0, LEVEL - 2.875 - 0.5, -6.0), Quat::IDENTITY);
    let mut peaks = Vec::new();
    let mut last = [0.0f64; 2];
    for tick in 0..400 {
        let now = w.body(id).unwrap().pose().at[1] as f64 / (1u64 << 32) as f64 - LEVEL + 2.875;
        if tick > 1 && (last[1] - last[0]) * (now - last[1]) < 0.0 {
            peaks.push((tick, last[1].abs()));
        }
        last = [last[1], now];
        run(&mut w, 1);
    }
    let ratio = (peaks[2].1 / peaks[0].1).ln() / -(2.0 * std::f64::consts::PI);
    println!("период {:.2} с, затухание {ratio:.3} критического", (peaks[2].0 - peaks[0].0) as f32 * TICK);
    assert!((0.12..0.25).contains(&ratio), "{peaks:?}");
}

/// Пробоина в дне: вода прибывает по Торричелли, и лодка идёт ко дну.
#[test]
fn a_hole_in_the_bottom_sinks_the_boat() {
    let mut w = sea(2, 1);
    // дно из железа: иначе затопленный камень весит ровно столько же, сколько вода, и тонуть незачем
    let cells: Vec<_> = boat([8, 6, 12], STONE).into_iter().map(|(at, s)| (at, if at[1] == 0 { IRON } else { s })).collect();
    let draft = (96.0 * 3.0 + 180.0) / 96.0;
    let id = body(&mut w, &cells, at(-4.0, LEVEL - draft, -6.0), Quat::IDENTITY);
    run(&mut w, 40);
    let mut holed: Vec<_> = cells.iter().copied().filter(|(at, _)| *at != [4, 0, 6]).collect();
    holed.sort_unstable();
    let s = {
        let mut states = vec![AIR; kernel::section::CELLS];
        for ([x, y, z], state) in &holed {
            states[kernel::section::cell(*x as usize, *y as usize, *z as usize)] = *state;
        }
        section(&w, &states)
    };
    assert!(w.put_section(id, [0, 0, 0], s, &[]));
    // приток в первую секунду: дыра 1 м², напор — разность уровней
    let mut water = 0.0f64;
    for tick in 0..20 {
        let bottom = w.body(id).unwrap().pose().at[1] as f64 / (1u64 << 32) as f64;
        // первый блок воды — в самой дыре, дальше она разливается по трюму
        let inside = if water < 1.0 { water } else { 1.0 + (water - 1.0) / 60.0 };
        water += 0.6 * (20.0 * (LEVEL - bottom - inside).max(0.0)).sqrt() * TICK as f64;
        run(&mut w, 1);
        let got = w.rooms(id)[0].water as f64;
        assert!((got - water).abs() < 0.03 * water + 0.05, "тик {tick}: {got} вместо {water}");
    }
    let mut sunk = 0;
    for tick in 0..1200 {
        run(&mut w, 1);
        if height(&w, id) < -12.0 {
            sunk = tick;
            break;
        }
    }
    println!("утонула за {:.1} с", sunk as f32 * TICK);
    assert!(sunk > 40, "не утонула или слишком быстро: {sunk}, высота {}", height(&w, id));
}

/// Секция тела из клеток, лежащих в первых шестнадцати.
fn put(w: &mut World, id: u64, cells: &[([i32; 3], u32)]) {
    let mut states = vec![AIR; kernel::section::CELLS];
    for ([x, y, z], state) in cells {
        states[kernel::section::cell(*x as usize, *y as usize, *z as usize)] = *state;
    }
    let s = section(w, &states);
    assert!(w.put_section(id, [0, 0, 0], s, &[]));
}

/// Приваривает тело к миру там, где оно есть.
fn hold(w: &mut World, id: u64) -> u64 {
    let pose = w.body(id).unwrap().pose();
    let weld = Joint::weld(End { body: None, point: pose.at, turn: pose.rot }, End { body: Some(id), point: [0; 3], turn: Quat::IDENTITY });
    w.add_joint(weld).unwrap()
}

/// Вода в трюме переливается к опущенному борту и отнимает остойчивость: крен от того же момента вдвое больше.
#[test]
fn water_in_the_hold_makes_a_ship_lean_more() {
    let lean = |water: f64| {
        let mut w = sea(2, 1);
        let id = body(&mut w, &boat([8, 6, 12], STONE), at(-4.0, LEVEL - (276.0 + water) / 96.0, -6.0), Quat::IDENTITY);
        assert!(w.fill_room(id, 0, 1, water as f32) || water == 0.0);
        for _ in 0..1600 {
            w.body_mut(id).unwrap().twist([0.0, 0.0, 26_530.0]);
            run(&mut w, 1);
        }
        assert!((w.rooms(id)[0].water as f64 - water).abs() < 1e-3);
        (w.body(id).unwrap().frame().axes.m[1][0] as f64 / (1u64 << 30) as f64).asin()
    };
    // метацентрическая высота: центр объёма + момент ватерлинии − центр масс − момент поверхности в трюме
    let height = |water: f64| {
        let whole = 276.0 + water;
        whole / 96.0 / 2.0 + 512.0 / whole - (678.0 + water * (1.0 + water / 120.0)) / whole - if water > 0.0 { 180.0 / whole } else { 0.0 }
    };
    for water in [0.0, 60.0] {
        let want = 26_530.0 / (10.0 * (276.0 + water) * 1000.0 * height(water));
        let got = lean(water);
        println!("воды {water}: крен {:.3}° вместо {:.3}°", got.to_degrees(), want.to_degrees());
        assert!((got - want).abs() < 0.03 * want, "воды {water}: {got} вместо {want}");
    }
}

/// Дырявый трюм, где вода дошла до уровня моря, остаётся трюмом. Вычерпали — море наливает снова, по Торричелли; заделали дыру — больше
/// не прибывает.
#[test]
fn a_leaking_hold_is_bailed_out() {
    let mut w = sea(2, 1);
    let cells = boat([8, 6, 12], STONE);
    let holed: Vec<_> = cells.iter().copied().filter(|(at, _)| *at != [4, 0, 6]).collect();
    let id = body(&mut w, &cells, at(-4.0, LEVEL - 4.0, -6.0), Quat::IDENTITY);
    hold(&mut w, id);
    run(&mut w, 2);
    put(&mut w, id, &holed);
    let water = |w: &mut World| w.rooms(id)[0].water as f64;
    // пол 6×10 на три блока ниже моря, дыра в один: 77 секунд
    let full = |w: &mut World| {
        let room = w.rooms(id)[0];
        assert!(room.leaky && (room.water - 180.0).abs() < 1e-2 && (room.surface.unwrap() as f64 / BLOCK as f64 - LEVEL).abs() < 1e-3, "{room:?}");
    };
    run(&mut w, 1400);
    let almost = water(&mut w);
    assert!((170.0..179.9).contains(&almost), "{almost}");
    run(&mut w, 200);
    full(&mut w);
    let number = w.body(id).unwrap().hull_version();
    for _ in 0..2 {
        assert!(w.pour(id, [3, 1, 3], 1, -64.0));
        run(&mut w, 100);
        // корень из напора убывает равномерно
        let left = (64.0f64 / 60.0).sqrt() - 0.6 / 60.0 * 20.0f64.sqrt() / 2.0 * 5.0;
        let want = 180.0 - 60.0 * left * left;
        let got = water(&mut w);
        assert!((got - want).abs() < 0.2, "{got} вместо {want}");
        run(&mut w, 900);
        full(&mut w);
    }
    assert_eq!(w.body(id).unwrap().hull_version(), number, "корпус всё тот же");
    put(&mut w, id, &cells);
    assert!(w.pour(id, [3, 1, 3], 1, -64.0));
    run(&mut w, 100);
    let room = w.rooms(id)[0];
    assert!(!room.leaky && (room.water - 116.0).abs() < 0.01, "{room:?}");
}

/// Корабль с дырой в днище подняли из воды: трюм пустеет не разом, а как бочка с дырой.
#[test]
fn a_leaking_hold_drains_in_the_air() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 1, STONE);
    let holed: Vec<_> = boat([5, 6, 5], STONE).into_iter().filter(|(at, _)| *at != [2, 0, 2]).collect();
    let id = w.add_body(world::body::Kind::Free, Pose { at: at(0.0, 20.0, 0.0), rot: Quat::IDENTITY });
    put(&mut w, id, &holed);
    let mut rows = [0u16; kernel::section::ROWS];
    (1..6).for_each(|y| (1..4).for_each(|z| rows[y << 4 | z] = 0b1110));
    assert!(w.keep_dry(id, [0; 3], &rows) && w.pour(id, [2, 1, 2], 1, 27.0));
    hold(&mut w, id);
    run(&mut w, 100);
    let left = 3.0f64.sqrt() - 0.6 / 9.0 * 20.0f64.sqrt() / 2.0 * 5.0;
    let (got, want) = (w.rooms(id)[0].water as f64, 9.0 * left * left);
    assert!((got - want).abs() < 0.02 * want, "{got} вместо {want}");
    run(&mut w, 200);
    let last = w.rooms(id)[0].water;
    assert!(last < 0.01, "осталось {last}");
}

/// Деревянная лодка с дырой плавает полузатопленной, успокаивается и засыпает: вода внутри вровень с морем и никуда не течёт.
#[test]
fn a_waterlogged_boat_falls_asleep() {
    let mut w = sea(2, 1);
    let holed: Vec<_> = boat([8, 6, 12], PINE).into_iter().filter(|(at, _)| *at != [4, 0, 6]).collect();
    let whole = boat([8, 6, 12], PINE);
    let id = body(&mut w, &whole, at(-4.0, LEVEL - 2.0, -6.0), Quat::IDENTITY);
    run(&mut w, 20);
    put(&mut w, id, &holed);
    let asleep = (0..4000).find(|_| {
        run(&mut w, 1);
        w.body(id).unwrap().asleep()
    });
    let room = w.rooms(id)[0];
    println!("уснула за {asleep:?} тиков, {room:?}");
    assert!(asleep.is_some() && room.leaky && (room.surface.unwrap() as f64 / BLOCK as f64 - LEVEL).abs() < 0.01, "{room:?}");
}

/// Колокол, открытый снизу, держит воздух на любой глубине, а с дырой наверху заполняется весь.
#[test]
fn a_diving_bell_keeps_its_air_until_the_top_is_open() {
    let mut w = sea(1, 2);
    let bell: Vec<_> = brick([5, 6, 5], IRON).into_iter().filter(|([x, y, z], _)| *y > 0 && (*y == 5 || *x == 0 || *z == 0 || *x == 4 || *z == 4) || *y == 0 && (*x + *z) % 4 == 0 && x % 4 == 0).collect();
    let id = body(&mut w, &bell, at(-2.5, -20.0, -2.5), Quat::IDENTITY);
    hold(&mut w, id);
    run(&mut w, 100);
    let rooms = w.rooms(id);
    assert_eq!((rooms.len(), rooms[0].volume, rooms[0].water, rooms[0].leaky), (1, 36.0, 0.0, false));
    let holed: Vec<_> = bell.iter().copied().filter(|(at, _)| *at != [2, 5, 2]).collect();
    put(&mut w, id, &holed);
    run(&mut w, 5);
    let room = w.rooms(id)[0];
    assert!(room.leaky && room.water > 1.0 && room.water < 30.0, "{room:?}");
    run(&mut w, 200);
    assert!(w.rooms(id).is_empty(), "внутри та же вода, что и снаружи: {:?}", w.rooms(id));
}

/// Полный трюм наклонённого корабля сливает лишнее через борт и остаётся полон по его край.
#[test]
fn a_tilted_hold_spills_over_its_side() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 1, STONE);
    let turn = turned([0.0, 0.0, 1.0], 30.0);
    let id = body(&mut w, &boat([8, 6, 12], STONE), at(0.0, 20.0, 0.0), turn);
    hold(&mut w, id);
    assert!(w.fill_room(id, 0, 1, 300.0));
    run(&mut w, 1200);
    // под наклоном 30° в сечении 6×5 остаётся всё, что ниже кромки опущенного борта
    let (sine, cosine) = (30f64.to_radians().sin(), 30f64.to_radians().cos());
    let mut want = 0.0;
    for i in 0..600 {
        for k in 0..500 {
            let (x, y) = (1.0 + (i as f64 + 0.5) / 100.0, 1.0 + (k as f64 + 0.5) / 100.0);
            let rim = (1.0 * sine + 6.0 * cosine).min(7.0 * sine + 6.0 * cosine);
            want += (x * sine + y * cosine < rim) as u32 as f64 * 1e-4 * 10.0;
        }
    }
    let got = w.rooms(id)[0].water as f64;
    println!("осталось {got:.1} из 300, по расчёту {want:.1}");
    assert!((got - want).abs() < 0.03 * want, "{got} вместо {want}");
}

/// Блок, поставленный в залитый трюм, воду не уничтожает: она поднимается выше. Перегородка делит её пополам.
#[test]
fn building_in_a_flooded_hold_keeps_the_water() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 1, STONE);
    let cells = boat([8, 6, 12], STONE);
    let id = body(&mut w, &cells, at(0.0, 20.0, 0.0), Quat::IDENTITY);
    hold(&mut w, id);
    assert!(w.fill_room(id, 0, 1, 120.0));
    run(&mut w, 2);
    let surface = |w: &mut World| w.rooms(id)[0].surface.unwrap() as f64 / BLOCK as f64;
    assert!((surface(&mut w) - 23.0).abs() < 0.01, "{}", surface(&mut w));
    let mut more = cells.clone();
    more.extend((1..7).map(|x| ([x, 1, 3], STONE)));
    put(&mut w, id, &more);
    run(&mut w, 2);
    assert!((w.rooms(id)[0].water - 120.0).abs() < 1e-3 && (surface(&mut w) - 23.1).abs() < 0.01, "{:?}", w.rooms(id));
    // до верха борта: два отсека, 4 и 5 рядов в длину
    more.extend((1..7).flat_map(|x| (1..6).map(move |y| ([x, y, 6], STONE))));
    put(&mut w, id, &more);
    run(&mut w, 2);
    let rooms = w.rooms(id);
    assert_eq!(rooms.len(), 2);
    assert!((rooms[0].water + rooms[1].water - 120.0).abs() < 1e-2, "{rooms:?}");
}

/// Номер корпуса меняется только вместе с отсеками: надстройку на палубе внутри никто не заметит, а перегородку — сразу.
#[test]
fn a_hull_keeps_its_number_while_its_rooms_are_the_same() {
    let mut w = sea(2, 1);
    let mut cells = boat([8, 6, 12], PINE);
    let id = body(&mut w, &cells, at(-4.0, LEVEL - 3.0, -6.0), Quat::IDENTITY);
    run(&mut w, 2);
    let number = |w: &World| w.body(id).unwrap().hull_version();
    let first = number(&w);
    assert!(first != 0);
    run(&mut w, 5);
    assert_eq!(number(&w), first);
    // тот же корпус, но с камнем вместо сосны
    cells[0].1 = STONE;
    put(&mut w, id, &cells);
    run(&mut w, 2);
    assert_eq!(number(&w), first);
    cells.push(([3, 1, 3], PINE));
    put(&mut w, id, &cells);
    run(&mut w, 2);
    assert!(number(&w) != first);
}

/// Дом разбился. Дыра в стене комнату не отменяет: вода войдёт в неё не разом. А когда от дома остались столб и две балки, комнаты
/// больше нет, хотя вода и рядом: иначе внутри неё не было бы видно моря.
#[test]
fn a_wreck_forgets_its_room() {
    for deep in [0.5, -8.0] {
        let mut w = sea(2, 1);
        let house: Vec<_> = brick([7, 6, 7], STONE).into_iter().filter(|(at, _)| at.iter().zip([6, 5, 6]).any(|(&c, last)| c == 0 || c == last)).collect();
        let id = body(&mut w, &house, at(-3.5, LEVEL - deep, -3.5), Quat::IDENTITY);
        hold(&mut w, id);
        run(&mut w, 2);
        let (number, soaked) = (|w: &World| w.body(id).unwrap().hull_version(), |w: &World| w.body(id).unwrap().soaked());
        assert_eq!((w.rooms(id).len(), w.rooms(id)[0].volume, soaked(&w)), (1, 100.0, deep > 0.0));
        let whole = number(&w);
        put(&mut w, id, &house.iter().copied().filter(|(at, _)| *at != [0, 3, 3]).collect::<Vec<_>>());
        run(&mut w, 2);
        if deep > 0.0 {
            let room = w.rooms(id)[0];
            assert!(room.leaky && room.volume == 100.0 && room.water == 0.0, "{room:?}");
        }
        put(&mut w, id, &house.iter().copied().filter(|([x, y, z], _)| *x == 0 && *z == 0 || *y == 5 && (*z == 0 || *x == 6)).collect::<Vec<_>>());
        run(&mut w, 2);
        assert!(w.rooms(id).is_empty(), "{:?}", w.rooms(id));
        assert!(number(&w) != whole && soaked(&w) == (deep > 0.0), "корпус другой, и сказать об этом надо и на сухом месте");
    }
}

/// Бак на мачте сломали у основания: вода улетает вместе с ним, а не остаётся висеть над палубой.
#[test]
fn a_tank_that_falls_off_keeps_its_water() {
    let mut w = new_world();
    let tank = |at: [i32; 3]| at[1] >= 8;
    let mut cells: Vec<([i32; 3], u32)> = boat([8, 4, 8], STONE);
    cells.extend(boat([5, 5, 5], STONE).into_iter().map(|([x, y, z], s)| ([x, y + 8, z], s)));
    let id = body(&mut w, &cells, at(0.0, 60.0, 0.0), turned([1.0, 0.0, 0.3], 8.0));
    w.body_mut(id).unwrap().spin = [0.0, 0.7, 0.0];
    let holds = w.rooms(id);
    assert_eq!(holds.iter().map(|r| r.volume).collect::<Vec<_>>(), [6.0 * 3.0 * 6.0, 3.0 * 4.0 * 3.0]);
    assert!(w.pour(id, [3, 2, 3], 1, 20.0) && w.pour(id, [2, 10, 2], 1, 9.0) && !w.pour(id, [0, 0, 0], 1, 1.0));
    // кусок лежит в тех же клетках, что и лежал
    let piece = w.add_body(world::body::Kind::Free, w.body(id).unwrap().pose());
    let (off, rest): (Vec<_>, Vec<_>) = cells.into_iter().partition(|c| tank(c.0));
    put(&mut w, piece, &off);
    assert!(w.inherit(piece, id));
    put(&mut w, id, &rest);
    let (whole, piece) = (w.rooms(id), w.rooms(piece));
    assert!(whole.len() == 1 && (whole[0].water - 20.0).abs() < 1e-3, "{whole:?}");
    assert!(piece.len() == 1 && (piece[0].water - 9.0).abs() < 1e-3, "{piece:?}");
}

/// Мир сохранили, пока корабль тонул. Поднятый заново, он тонет дальше с того же места: без памяти о сухих клетках пробитый трюм
/// оказался бы полон сразу.
#[test]
fn a_sinking_ship_goes_on_sinking_after_a_reload() {
    let holed: Vec<_> = boat([8, 6, 12], STONE).into_iter().filter(|(at, _)| *at != [4, 0, 6]).collect();
    let place = at(-4.0, LEVEL - 3.5, -6.0);
    let launch = |w: &mut World, memory: bool| {
        let id = w.add_body(world::body::Kind::Free, Pose { at: place, rot: Quat::IDENTITY });
        put(w, id, &holed);
        if memory {
            let mut rows = [0u16; kernel::section::ROWS];
            (1..6).for_each(|y| (1..11).for_each(|z| rows[y << 4 | z] = 0b0111_1110));
            assert!(w.keep_dry(id, [0; 3], &rows) && w.pour(id, [3, 2, 3], 1, 30.0));
        }
        run(w, 1);
        id
    };
    let mut w = sea(2, 1);
    let id = launch(&mut w, true);
    let room = w.rooms(id)[0];
    assert!(room.leaky && room.volume == 300.0 && room.water > 30.0 && room.water < 32.0, "{room:?}");
    let mut w = sea(2, 1);
    let id = launch(&mut w, false);
    assert!(w.rooms(id).is_empty());
}

/// Закрыли люк над залитым трюмом: ни вода, ни её вес никуда не делись, хотя проёмов больше нет.
#[test]
fn a_closed_tank_keeps_the_weight_of_its_water() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 1, STONE);
    let mut cells = boat([8, 6, 12], STONE);
    let id = body(&mut w, &cells, at(0.0, 20.0, 0.0), Quat::IDENTITY);
    let weld = hold(&mut w, id);
    assert!(w.fill_room(id, 0, 1, 120.0));
    run(&mut w, 2);
    cells.extend((1..7).flat_map(|x| (1..11).map(move |z| ([x, 5, z], STONE))));
    put(&mut w, id, &cells);
    run(&mut w, 2);
    let room = w.rooms(id)[0];
    assert!(room.volume == 240.0 && (room.water - 120.0).abs() < 1e-3 && (room.surface.unwrap() as f64 / BLOCK as f64 - 23.0).abs() < 0.01, "{room:?}");
    // весы: сварка держит и блоки, и воду
    let want = (w.body(id).unwrap().mass() + 120_000.0) * 10.0;
    let got = size(w.joint(weld).unwrap().force);
    assert!((got - want).abs() < 0.01 * want, "{got} вместо {want}");
}

/// Затонувшее и вращающееся тело только теряет энергию: вода её не добавляет.
#[test]
fn water_never_adds_energy() {
    for (n, turn) in [[1.0, 0.2, 0.4], [0.1, 0.8, 0.9], [0.7, 0.7, 0.1]].into_iter().enumerate() {
        let mut w = sea(2, 4);
        let id = body(&mut w, &brick([5, 1, 2], IRON), at(0.0, -6.0, 0.0), turned(turn, 70.0));
        w.body_mut(id).unwrap().velocity = [6.0, 3.0, -4.0];
        w.body_mut(id).unwrap().spin = [2.0, -3.0, 4.0];
        run(&mut w, 1);
        let whole = |w: &World| kinetic(w, id) + 20_000.0 * 10.0 * height(w, id);
        let mut last = whole(&w);
        for tick in 0..100 {
            run(&mut w, 1);
            let now = whole(&w);
            assert!(now < last + 1e-3 * kinetic(&w, id).max(1000.0), "случай {n}, тик {tick}: {last} → {now}");
            last = now;
            if height(&w, id) < -56.0 {
                break;
            }
        }
    }
}

/// Озеро с пузырём считается по клеткам, ровное — одним числом. Лодка разницы не замечает.
#[test]
fn a_lake_with_a_bubble_is_the_same_lake() {
    let float = |bubble: bool| {
        let mut w = sea(2, 1);
        w.set_liquid(1, Liquid { flow: 0.0, ..Liquid::default() });
        if bubble {
            let mut states = vec![WATER; kernel::section::CELLS];
            states[kernel::section::cell(4, 12, 0)] = AIR;
            let s = section(&w, &states);
            w.put_terrain([0, -1, 0], s);
        }
        let id = body(&mut w, &boat([6, 5, 8], PINE), at(-3.0, -2.6, -4.0), turned([0.3, 0.0, 1.0], 9.0));
        run(&mut w, 60);
        (center(&w, id), w.body(id).unwrap().frame().axes.m[1][1])
    };
    let (even, uneven) = (float(false), float(true));
    let off = (0..3).map(|i| (even.0[i] - uneven.0[i]).abs()).fold(0.0, f64::max);
    let lean = (even.1 - uneven.1).abs() as f64 / (1u64 << 30) as f64;
    println!("расхождение {off:.5} блока, наклона {lean:.5}");
    assert!(off < 5e-3 && lean < 5e-3, "{even:?} и {uneven:?}");
}

/// Те же биты у края мира.
#[test]
fn water_far_from_zero_gives_the_same_bits() {
    let float = |far_: i32| {
        let mut w = sea(2, 1);
        if far_ != 0 {
            lake(&mut w, [far_, -far_], 2, 1);
        }
        let place = far(at(-3.0, -2.0, -4.0), [far_ * 16, 0, -far_ * 16]);
        let id = body(&mut w, &boat([6, 5, 8], PINE), place, turned([0.3, 0.5, 1.0], 20.0));
        w.body_mut(id).unwrap().velocity = [3.0, 0.0, -1.0];
        run(&mut w, 60);
        let b = w.body(id).unwrap();
        (b.velocity.map(f32::to_bits), b.spin.map(f32::to_bits), b.pose().at[1])
    };
    assert_eq!(float(0), float(1_874_000));
}

/// Плавающее тело засыпает, а когда вода ушла, просыпается и падает.
#[test]
fn a_floating_body_sleeps_until_the_water_goes() {
    let mut w = sea(1, 1);
    let id = body(&mut w, &brick([4, 1, 4], PINE), at(-2.0, LEVEL - 0.5, -2.0), Quat::IDENTITY);
    run(&mut w, 60);
    assert!(w.body(id).unwrap().asleep());
    let before = height(&w, id);
    for x in -1..1 {
        for z in -1..1 {
            let s = section(&w, &vec![AIR; kernel::section::CELLS]);
            w.put_terrain([x, -1, z], s);
        }
    }
    run(&mut w, 100);
    assert!(height(&w, id) < before - 14.0, "{} → {}", before, height(&w, id));
}

/// Плот под грузом садится глубже, а груз ушёл — всплывает, хотя и спал: оба раза на вытесненную воду по Архимеду.
#[test]
fn a_raft_rises_when_its_load_leaves() {
    let mut w = sea(1, 1);
    let id = body(&mut w, &brick([4, 1, 4], PINE), at(-2.0, LEVEL - 0.5, -2.0), Quat::IDENTITY);
    let mut lie = |load: f32| {
        for _ in 0..200 {
            w.push(id, [0.0, -10.0 * load, 0.0], at(0.0, LEVEL, 0.0));
            run(&mut w, 1);
        }
        assert!(w.body(id).unwrap().asleep());
        height(&w, id)
    };
    let (light, laden, again) = (lie(0.0), lie(3200.0), lie(0.0));
    println!("без груза {light:.4}, с грузом {laden:.4}, снова без него {again:.4}");
    // 3200 кг на 16 м²
    assert!((light - laden - 0.2).abs() < 5e-3 && (light - again).abs() < 5e-3);
}

/// Мир без рельефа, но с воздухом.
fn sky(air: Air) -> World {
    let mut w = scene_world(Settings { heights: [0, 0], laws: true, ..Settings::default() });
    w.set_air(air);
    w
}

/// Падение с сопротивлением: `v = v∞·th(g·t/v∞)`.
#[test]
fn a_stone_falls_through_the_air_by_the_book() {
    let mut w = sky(Air { density: 1.2, ..Air::default() });
    let id = body(&mut w, &brick([1, 1, 1], STONE), at(0.0, 1500.0, 0.0), Quat::IDENTITY);
    run(&mut w, 200);
    let most = (1000.0f64 * 10.0 / (0.6 * (1.1 + 6.0 * 0.012))).sqrt();
    let want = most * (10.0 * 10.0 / most).tanh();
    let got = speed(&w, id) as f64;
    println!("за 10 с — {got:.2} блока/с вместо {want:.2}; предел {most:.1}");
    assert!((got - want).abs() < 0.01 * want, "{got} вместо {want}");
}

/// Крыло под малым углом держит по формуле Хелмбольда.
#[test]
fn a_wing_lifts() {
    let mut w = sky(Air { density: 1.2, ..Air::default() });
    let angle = 6f32.to_radians();
    let id = body(&mut w, &brick([2, 1, 12], WOOL), at(0.0, 500.0, 0.0), turned([0.0, 0.0, 1.0], 6.0));
    let mass = w.body(id).unwrap().mass();
    w.body_mut(id).unwrap().velocity = [50.0, 0.0, 0.0];
    w.set_gravity(0.0);
    let mut push = [0.0; 2];
    for p in &mut push {
        w.step(0.002);
        let b = w.body(id).unwrap();
        // увлечённый воздух тоже разгоняется
        *p = mass * b.velocity[1] + b.wake().0[1];
    }
    let lift = (push[1] - push[0]) / 0.002;
    let slope = 2.0 * std::f32::consts::PI * 6.0 / (2.0 + 40f32.sqrt());
    let normal = angle.sin() / (1.0 / slope + (1.0 / 1.1 - 1.0 / slope) * angle.sin());
    // носок толщиной в блок тянет назад вдоль крыла, то есть и вниз
    let want = 1500.0 * (24.0 * normal * angle.cos() - 12.0 * 1.1 * angle.cos() * angle.sin());
    println!("подъёмная сила {lift:.0} Н вместо {want:.0}");
    assert!((lift - want).abs() < 0.06 * want, "{lift} вместо {want}");
}

/// Лёгкий ящик на ветру набирает его скорость.
#[test]
fn wind_carries_a_light_box() {
    let mut w = sky(Air { density: 1.2, wind: [12.0, 0.0, 5.0], ..Air::default() });
    w.set_gravity(0.0);
    let id = w.add_body(world::body::Kind::Free, Pose { at: at(0.0, 100.0, 0.0), rot: Quat::IDENTITY });
    put(&mut w, id, &[([0, 0, 0], WOOL)]);
    run(&mut w, 400);
    let v = w.body(id).unwrap().velocity;
    assert!((v[0] - 12.0).abs() < 0.8 && (v[2] - 5.0).abs() < 0.8 && v[1].abs() < 0.01, "{v:?}");
}

/// Воду ищут только там, куда корабль достаёт. В пустых углах его прямой коробки рельефа может и не быть, и плыть он должен бит в
/// бит так же.
#[test]
fn a_ship_askew_floats_the_same_without_the_far_corners() {
    let launch = |w: &mut World| body(w, &brick([80, 3, 4], PINE), at(-28.0, -1.0, 30.0), turned([0.02, 1.0, 0.0], 45.0));
    let mut whole = sea(4, 1);
    let ship = launch(&mut whole);
    let mut asked = scene_world(Settings { heights: [-2, 8], laws: true, ..Settings::default() });
    launch(&mut asked);
    asked.step(TICK);
    let wanted: Vec<[i32; 3]> = asked.wanted().collect();
    let mut bare = scene_world(Settings { heights: [-2, 8], laws: true, ..Settings::default() });
    launch(&mut bare);
    for &at in &wanted {
        bare.put_terrain(at, whole.terrain().get(at).unwrap().clone());
    }
    run(&mut whole, 100);
    run(&mut bare, 100);
    assert!(bare.stats().waiting == 0 && wanted.len() < 60, "{} секций, ждёт {}", wanted.len(), bare.stats().waiting);
    let state = |w: &World| w.body(ship).map(|b| (b.frame(), b.velocity, b.spin)).unwrap();
    assert_eq!(state(&whole), state(&bare));
    assert!((height(&whole, ship) - LEVEL).abs() < 0.3, "{}", height(&whole, ship));
}
