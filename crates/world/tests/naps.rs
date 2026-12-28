//! Сон по частям: в груде спят все, кому не мешают, и ни один закон от этого не страдает.

mod common;
use common::*;
use kernel::fixed::{Point, BLOCK};
use kernel::rot::{Pose, Quat};
use std::sync::OnceLock;
use world::body::Kind;
use world::joint::{End, Joint};
use world::slots::Id;
use world::{Settings, World};

fn asleep(w: &World, id: Id) -> bool {
    w.body(id).unwrap().asleep()
}

fn awake(w: &World, ids: &[Id]) -> usize {
    ids.iter().filter(|&&id| !asleep(w, id)).count()
}

/// Шагает, пока все не уснут. Отвечает, сколько тиков прошло.
fn settle(w: &mut World, ids: &[Id], most: usize) -> usize {
    for tick in 0..most {
        if awake(w, ids) == 0 {
            return tick;
        }
        run(w, 1);
    }
    panic!("за {most} тиков не уснули: {} из {}", awake(w, ids), ids.len());
}

fn middle(w: &World, id: Id) -> Point {
    w.body(id).unwrap().center_in_world()
}

fn moved(w: &World, id: Id, from: [f64; 3]) -> f64 {
    let to = center(w, id);
    (0..3).map(|k| (to[k] - from[k]).powi(2)).sum::<f64>().sqrt()
}

/// Ящики друг на друге, по три блока.
fn stack(w: &mut World, count: i32, state: u32) -> Vec<Id> {
    (0..count).map(|i| body(w, &brick([3; 3], state), at(0.0, 3.0 * i as f64, 0.0), Quat::IDENTITY)).collect()
}

/// Уснувшая груда из двухсот ящиков: считается один раз на все проверки. Кто выпал за стену, того убрали.
fn pile() -> (World, Vec<Id>) {
    static KNOWN: OnceLock<(Vec<u8>, Vec<Id>)> = OnceLock::new();
    let (data, ids) = KNOWN.get_or_init(|| {
        let (mut w, mut ids) = pen(Settings { laws: true, effort: f32::INFINITY, ..Settings::default() }, 200, &[STONE], 7);
        for _ in 0..40 {
            run(&mut w, 10);
            ids.retain(|&id| penned(&w, id) || !w.remove_body(id));
            if awake(&w, &ids) == 0 {
                break;
            }
        }
        assert!(ids.len() > 180 && awake(&w, &ids) == 0, "груда не улеглась");
        (w.save(), ids)
    });
    (World::load(data, 4).unwrap(), ids.clone())
}

fn top_of(w: &World, ids: &[Id]) -> Id {
    *ids.iter().max_by(|&&a, &&b| height(w, a).total_cmp(&height(w, b))).unwrap()
}

/// Ящики заклинены: чуть сдвинь верхний, и силы меняются во всей груде. Просыпаются многие, но никто не едет, и скоро все снова спят.
#[test]
fn a_nudge_does_not_upset_the_pile() {
    let (mut w, ids) = pile();
    let top = top_of(&w, &ids);
    let before: Vec<_> = ids.iter().map(|&id| center(&w, id)).collect();
    let mass = w.body(top).unwrap().mass();
    assert!(w.strike(top, [0.3 * mass, 0.0, 0.0], middle(&w, top)));
    run(&mut w, 1);
    let ticks = settle(&mut w, &ids, 80);
    let gone = ids.iter().zip(&before).filter(|(&id, _)| id != top).map(|(&id, &from)| moved(&w, id, from)).fold(0.0, f64::max);
    println!("уснули через {ticks} тиков, дальше всех ушёл на {gone:.4} блока");
    assert!(gone < 0.02, "ушёл на {gone}");
}

/// Ради этого всё и затеяно: по груде ходят, раз в четверть секунды толчок достаётся одному из верхних ящиков, а она при этом не вся на
/// ногах.
#[test]
fn a_pile_sleeps_under_a_walker() {
    let (mut w, ids) = pile();
    let mut tops = ids.clone();
    tops.sort_by(|&a, &b| height(&w, b).total_cmp(&height(&w, a)));
    tops.truncate(20);
    let mut up = 0;
    for step in 0..40 {
        let id = tops[step * 17 % tops.len()];
        let mass = w.body(id).unwrap().mass();
        w.strike(id, [0.0, -0.5 * mass, 0.2 * mass], middle(&w, id));
        for _ in 0..5 {
            run(&mut w, 1);
            up += awake(&w, &ids);
        }
    }
    let part = up as f64 / (200 * ids.len()) as f64;
    println!("бодрых в среднем {:.0} %", part * 100.0);
    assert!((0.01..0.75).contains(&part), "бодрых {part}");
}

/// Груду трясли, из неё вынимали ящики, и она снова уснула. Никто при этом не должен остаться висеть на том, чего уже нет: разбуди всех
/// разом — и никто не поедет.
#[test]
fn nobody_leans_on_air() {
    let (mut w, mut ids) = pile();
    for k in 0..12 {
        let id = ids[k * 37 % ids.len()];
        if k % 3 == 2 {
            ids.retain(|&other| other != id);
            assert!(w.remove_body(id));
        } else {
            let mass = w.body(id).unwrap().mass();
            w.strike(id, [0.4 * mass, -0.8 * mass, 0.3 * mass], middle(&w, id));
        }
        run(&mut w, 15);
    }
    settle(&mut w, &ids, 600);
    let before: Vec<_> = ids.iter().map(|&id| center(&w, id)).collect();
    ids.iter().for_each(|&id| w.wake(id));
    let mut fastest = 0.0f32;
    for _ in 0..30 {
        run(&mut w, 1);
        fastest = ids.iter().map(|&id| speed(&w, id)).fold(fastest, f32::max);
    }
    let gone = ids.iter().zip(&before).map(|(&id, &from)| moved(&w, id, from)).fold(0.0, f64::max);
    println!("разбудили всех: дальше всех ушёл на {gone:.4} блока, быстрее всех ехал {fastest:.3} блока/с");
    assert!(gone < 0.05 && fastest < 0.3, "ушёл на {gone}, скорость {fastest}");
}

/// Полуспящую груду считают разные потоки, а посреди счёта её сохраняют и поднимают: ответ тот же до бита.
#[test]
fn a_half_sleeping_pile_is_the_same_for_all() {
    let (mut w, ids) = pile();
    for k in 0..6 {
        let id = ids[k * 31 % ids.len()];
        let mass = w.body(id).unwrap().mass();
        w.strike(id, [0.0, -0.6 * mass, 0.5 * mass], middle(&w, id));
    }
    run(&mut w, 3);
    // от таких ударов просыпаются почти все, а засыпают снова уже не разом
    let mut wait = 0;
    while !(4..ids.len() / 2).contains(&awake(&w, &ids)) {
        run(&mut w, 1);
        wait += 1;
        assert!(wait < 200, "полуспящей не вышло: бодрых {}", awake(&w, &ids));
    }
    println!("полуспит через {} тиков: бодрых {}", 3 + wait, awake(&w, &ids));
    let data = w.save();
    let mut ends = [1, 3, 8].map(|threads| {
        let mut w = World::load(&data, threads).unwrap();
        run(&mut w, 25);
        w.save()
    });
    // и без остановки
    run(&mut w, 25);
    let whole = w.save();
    // число потоков записано в снимке: у этого мира их четыре
    let same = |a: &[u8]| World::load(a, 4).unwrap().save();
    assert!(ends.iter_mut().all(|end| same(end) == same(&whole)), "разошлись");
}

/// Выбили нижний ящик — падают все сразу, а не гармошкой.
#[test]
fn without_a_support_all_fall_at_once() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, STONE);
    let ids = stack(&mut w, 8, STONE);
    settle(&mut w, &ids, 60);
    assert!(w.remove_body(ids[0]));
    run(&mut w, 4);
    for (i, &id) in ids.iter().enumerate().skip(1) {
        let v = w.body(id).unwrap().velocity[1];
        assert!((v + 2.0).abs() < 0.2, "этаж {i} за 0,2 с разогнался до {v}");
    }
    settle(&mut w, &ids[1..], 100);
    for (i, &id) in ids.iter().enumerate().skip(1) {
        assert!((height(&w, id) - 3.0 * i as f64 + 1.5).abs() < 0.02, "этаж {i}: {}", height(&w, id));
    }
}

/// Сняли верхний — остальным легче, и только: подпрыгнуть стопке не с чего.
#[test]
fn a_lifted_box_does_not_toss_the_rest() {
    for state in [STONE, WOOL] {
        let mut w = new_world();
        floor(&mut w, [0, 0], 2, STONE);
        let mut ids = stack(&mut w, 6, state);
        // самый тяжёлый — сверху
        ids.push(body(&mut w, &brick([3; 3], IRON), at(0.0, 18.0, 0.0), Quat::IDENTITY));
        settle(&mut w, &ids, 200);
        let top = ids.pop().unwrap();
        let before: Vec<_> = ids.iter().map(|&id| center(&w, id)).collect();
        assert!(w.remove_body(top));
        let mut fastest = 0.0f32;
        for _ in 0..40 {
            run(&mut w, 1);
            fastest = ids.iter().map(|&id| speed(&w, id)).fold(fastest, f32::max);
        }
        let gone = ids.iter().zip(&before).map(|(&id, &from)| moved(&w, id, from)).fold(0.0, f64::max);
        assert!(fastest < 0.03 && gone < 0.01 && awake(&w, &ids) == 0, "блок {state}: скорость {fastest}, сдвиг {gone}, бодрых {}", awake(&w, &ids));
    }
}

/// Стол на четырёх ножках, на нём ящики. Ножки вынимают по одной.
#[test]
fn a_table_loses_its_legs() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, STONE);
    let mut legs: Vec<Id> = [(0.0, 0.0), (8.0, 0.0), (0.0, 8.0), (8.0, 8.0)].map(|(x, z)| body(&mut w, &brick([1, 4, 1], STONE), at(x, 0.0, z), Quat::IDENTITY)).to_vec();
    let table = body(&mut w, &brick([9, 1, 9], STONE), at(0.0, 4.0, 0.0), Quat::IDENTITY);
    let boxes: Vec<Id> = (0..3).map(|i| body(&mut w, &brick([3; 3], STONE), at(3.0, 5.0 + 3.0 * i as f64, 3.0), Quat::IDENTITY)).collect();
    let mut all = legs.clone();
    all.push(table);
    all.extend(&boxes);
    settle(&mut w, &all, 100);
    // стоит на трёх: середина стола — на самом краю опоры, и куда он качнётся, не наше дело. А без двух ножек упадёт
    for _ in 0..2 {
        let leg = legs.pop().unwrap();
        all.retain(|&id| id != leg);
        assert!(w.remove_body(leg));
        run(&mut w, 10);
    }
    assert!(!asleep(&w, table) && speed(&w, boxes[2]) > 0.5, "повис в воздухе: скорость {}", speed(&w, boxes[2]));
    settle(&mut w, &all, 600);
    assert!(height(&w, table) < 3.5, "стол на высоте {}", height(&w, table));
}

/// В невесомости опереться не на что, и терпеть удар спящему нечем: импульс не пропадает, будь толчок хоть еле заметным. (Кто полсекунды
/// едет медленнее 0,02 блока/с, тот встанет сам — поэтому меряем сразу после удара.)
#[test]
fn the_void_keeps_the_momentum() {
    for speed in [0.03f32, 0.3, 6.0] {
        let mut w = scene_world(Settings { laws: true, gravity: 0.0, ..Settings::default() });
        floor(&mut w, [0, 0], 2, AIR);
        let row: Vec<Id> = (0..4).map(|i| body(&mut w, &brick([3; 3], STONE), at(3.0 * i as f64, 20.0, 0.0), Quat::IDENTITY)).collect();
        settle(&mut w, &row, 30);
        let shot = body(&mut w, &brick([2; 3], STONE), at(-2.0 - speed as f64 * 0.3, 20.5, 0.5), Quat::IDENTITY);
        let mass = w.body(shot).unwrap().mass();
        w.body_mut(shot).unwrap().velocity = [speed, 0.0, 0.0];
        run(&mut w, 14);
        assert!(speed < 0.1 || row.iter().all(|&id| self::speed(&w, id) > 0.0), "удар дошёл не до всех");
        // спящий копит принятое, пока не проснётся: сперва разбудим всех
        row.iter().chain([&shot]).for_each(|&id| w.wake(id));
        let left = w.momentum()[0] / (mass * speed);
        assert!((left - 1.0).abs() < 0.02, "скорость {speed}: импульса осталось {left}");
    }
}

/// Ряд ящиков бьют с торца. Спал он или нет, сдвинется одинаково.
#[test]
fn a_row_slides_as_if_awake() {
    for speed in [3.0f32, 12.0] {
        let slide = |slept: bool| {
            let mut w = new_world();
            floor(&mut w, [0, 0], 4, STONE);
            let row: Vec<Id> = (0..5).map(|i| body(&mut w, &brick([3; 3], STONE), at(3.0 * i as f64, 0.0, 0.0), Quat::IDENTITY)).collect();
            settle(&mut w, &row, 40);
            let shot = body(&mut w, &brick([3; 3], STONE), at(-3.6, 0.0, 0.0), Quat::IDENTITY);
            w.body_mut(shot).unwrap().velocity = [speed, 0.0, 0.0];
            if !slept {
                row.iter().for_each(|&id| w.wake(id));
            }
            run(&mut w, 120);
            row.iter().map(|&id| center(&w, id)[0]).collect::<Vec<_>>()
        };
        let (slept, woken) = (slide(true), slide(false));
        for (i, (a, b)) in slept.iter().zip(&woken).enumerate() {
            let way = b - (3.0 * i as f64 + 1.5);
            assert!((a - b).abs() < 0.02 + way.abs() * 0.1, "скорость {speed}, ящик {i}: спавший уехал в {a}, бодрый — в {b}");
        }
    }
}

/// Тело, которое ведёт игра, спящему не уступит: тот просыпается и едет перед ним. И тот, кого оно держит за шарнир, — тоже.
#[test]
fn what_the_game_leads_wakes_a_sleeper() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 3, STONE);
    let load = body(&mut w, &brick([2; 3], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    settle(&mut w, &[load], 40);
    let ram = w.add_body(Kind::Driven, Pose { at: at(-5.0, 0.1, 0.0), rot: Quat::IDENTITY });
    let s = section(&w, &(0..4096).map(|i| if i & 15 < 2 && i >> 4 & 15 < 2 && i >> 8 < 2 { STONE } else { AIR }).collect::<Vec<_>>());
    assert!(w.put_section(ram, [0; 3], s, &[]));
    w.body_mut(ram).unwrap().velocity = [4.0, 0.0, 0.0];
    run(&mut w, 40);
    let ahead = center(&w, load)[0] - center(&w, ram)[0];
    assert!((1.95..2.3).contains(&ahead) && center(&w, load)[0] > 4.5, "ящик впереди на {ahead}");

    // прицеп стоит, пока стоит тягач
    let mut w = new_world();
    floor(&mut w, [0, 0], 3, STONE);
    let cart = body(&mut w, &brick([2; 3], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    let truck = w.add_body(Kind::Driven, Pose { at: at(4.0, 0.0, 0.0), rot: Quat::IDENTITY });
    let hook = End { body: Some(truck), point: at(-2.0, 1.0, 1.0), turn: Quat::IDENTITY };
    let ring = End { body: Some(cart), point: at(2.0, 1.0, 1.0), turn: Quat::IDENTITY };
    assert!(w.add_joint(Joint::ball(ring, hook)).is_some());
    settle(&mut w, &[cart], 60);
    w.body_mut(truck).unwrap().velocity = [3.0, 0.0, 0.0];
    run(&mut w, 20);
    assert!(center(&w, cart)[0] > 3.0, "прицеп остался в {:?}", center(&w, cart));
}

/// На закреплённом корабле спит ящик. Блок из-под него вынули, корабль переставили или убрали — ящик падает.
#[test]
fn an_anchored_deck_lets_go() {
    for how in 0..3 {
        let mut w = new_world();
        floor(&mut w, [0, 0], 2, STONE);
        let ship = body(&mut w, &brick([5, 1, 5], STONE), at(0.0, 10.0, 0.0), Quat::IDENTITY);
        w.body_mut(ship).unwrap().held = true;
        let ids: Vec<Id> = (0..2).map(|i| body(&mut w, &brick([1; 3], STONE), at(2.0, 11.0 + i as f64, 2.0), Quat::IDENTITY)).collect();
        settle(&mut w, &ids, 60);
        run(&mut w, 5);
        assert!(awake(&w, &ids) == 0 && w.stats().groups == 0, "спящим на закреплённом ничего не мешает");
        match how {
            0 => {
                let hole: Vec<u32> = (0..4096).map(|i| if i & 15 < 5 && i >> 4 & 15 < 5 && i >> 8 < 1 && i != 2 + 2 * 16 { STONE } else { AIR }).collect();
                let s = section(&w, &hole);
                assert!(w.put_section(ship, [0; 3], s, &[]));
            }
            1 => w.body_mut(ship).unwrap().place(Pose { at: at(0.0, 16.0, 0.0), rot: Quat::IDENTITY }),
            _ => assert!(w.remove_body(ship)),
        }
        run(&mut w, 60);
        for (i, &id) in ids.iter().enumerate() {
            assert!((height(&w, id) - 0.5 - i as f64).abs() < 0.02, "способ {how}, ящик {i} завис на {}", height(&w, id));
        }
    }
}

/// На край уравновешенной доски кладут по камешку и ждут, пока все уснут. Каждый камешек мал, но доска помнит их все и опрокидывается
/// тогда же, когда опрокинулась бы, не спи она вовсе.
#[test]
fn small_loads_add_up() {
    let fall = |sleeps: bool| {
        let mut w = new_world();
        floor(&mut w, [0, 0], 2, STONE);
        let post = body(&mut w, &brick([1, 3, 1], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
        // стержень из камня, шерсть почти ничего не весит: по краям — места для камешков
        let plank: Vec<_> = (-7..8).map(|x| ([x, 0, 0], if x == 0 { STONE } else { WOOL })).collect();
        let plank = body(&mut w, &plank, at(0.0, 3.0, 0.0), Quat::IDENTITY);
        let mut ids = vec![post, plank];
        for n in 0..12 {
            // шерстяной камешек весит 10 кг, доска — 1140
            ids.push(body(&mut w, &brick([1; 3], WOOL), at(7.0, 4.0 + n as f64, 0.0), Quat::IDENTITY));
            for _ in 0..40 {
                if !sleeps {
                    ids.iter().for_each(|&id| w.wake(id));
                }
                run(&mut w, 1);
            }
            // опрокинулась — камешек съехал вниз вместе с краем доски
            if height(&w, ids[2]) < 4.0 {
                return n;
            }
        }
        99
    };
    let (slept, woken) = (fall(true), fall(false));
    println!("доска опрокинулась на камешке {slept}, не спавшая — на {woken}");
    assert!(woken < 12 && (slept as i32 - woken as i32).abs() <= 1, "спавшая — на {slept}, бодрая — на {woken}");
}

/// Одна и та же слабая тяга: на камне спящий её не заметит, на льду — поедет.
#[test]
fn ice_gives_way_and_stone_does_not() {
    for (state, slides) in [(STONE, false), (ICE, true)] {
        let mut w = new_world();
        floor(&mut w, [0, 0], 2, state);
        let id = body(&mut w, &brick([3; 3], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
        settle(&mut w, &[id], 60);
        let force = w.body(id).unwrap().mass() * 10.0 * 0.06;
        for _ in 0..40 {
            assert!(w.push(id, [force, 0.0, 0.0], middle(&w, id)));
            run(&mut w, 1);
        }
        let gone = center(&w, id)[0] - 1.5;
        assert!(if slides { gone > 0.3 } else { gone.abs() < 1e-3 && asleep(&w, id) }, "{state}: уехал на {gone}");
    }
}

/// Проживает столько тиков. Без сна — всех будят каждый тик: так видно, чем бы дело кончилось на самом деле.
fn live(w: &mut World, ids: &[Id], ticks: usize, sleeps: bool) {
    for _ in 0..ticks {
        if !sleeps {
            ids.iter().for_each(|&id| w.wake(id));
        }
        run(w, 1);
    }
}

/// Весы: доска на опоре шириной в блок, по краям — тяжёлые ящики. Доска и два ящика, левый и правый.
fn scales(w: &mut World) -> Vec<Id> {
    floor(w, [0, 0], 3, STONE);
    build(w, (0..3).map(|z| ([0, 0, z], STONE)));
    let plank: Vec<_> = (-15..16).flat_map(|x| (0..3).map(move |z| ([x, 0, z], WOOL))).collect();
    let plank = body(w, &plank, at(0.0, 1.0, 0.0), Quat::IDENTITY);
    let pans = [-14.0, 12.0].map(|x| body(w, &brick([3; 3], PINE), at(x, 2.0, 0.0), Quat::IDENTITY));
    vec![plank, pans[0], pans[1]]
}

/// Ящику в 13,5 т полторы тонны сверху — мелочь, а весы под ним они опрокинут. Полтонны — нет.
#[test]
fn the_scales_feel_what_lies_on_the_pan() {
    let fall = |extra: i32, floors: i32, sleeps: bool| {
        let mut w = new_world();
        let mut ids = scales(&mut w);
        // этажей на чаше может быть и больше
        for i in 1..floors {
            ids.extend([-14.0, 12.0].map(|x| body(&mut w, &brick([3; 3], PINE), at(x, 2.0 + 3.0 * i as f64, 0.0), Quat::IDENTITY)));
        }
        live(&mut w, &ids, 60, sleeps);
        assert!(!sleeps || awake(&w, &ids) == 0, "весы не успокоились");
        ids.push(body(&mut w, &brick([extra, 1, 1], PINE), at(12.0, 2.0 + 3.0 * floors as f64, 1.0), Quat::IDENTITY));
        live(&mut w, &ids, 80, sleeps);
        height(&w, ids[2])
    };
    for (extra, floors, tips) in [(3, 1, true), (1, 1, false), (6, 2, true)] {
        let (slept, woken) = (fall(extra, floors, true), fall(extra, floors, false));
        println!("на чашу в {floors} этажа положили {extra} полутонных: чаша со сном — на {slept:.2}, без сна — на {woken:.2}");
        assert!((woken < 3.0) == tips && (slept < 3.0) == tips, "груз {extra}: со сном {slept}, без сна {woken}");
    }
}

/// Длинные весы с тяжёлыми чашами: опрокинет их и груз в двадцатую долю веса чаши, а она сама такого почти не замечает. Доска и две чаши.
fn long_scales(w: &mut World) -> Vec<Id> {
    floor(w, [0, 0], 3, STONE);
    build(w, (0..3).map(|z| ([0, 0, z], STONE)));
    let plank: Vec<_> = (-40..41).flat_map(|x| (0..3).map(move |z| ([x, 0, z], WOOL))).collect();
    let plank = body(w, &plank, at(0.0, 1.0, 0.0), Quat::IDENTITY);
    let pans = [-40.0, 38.0].map(|x| body(w, &brick([3; 3], IRON), at(x, 2.0, 0.0), Quat::IDENTITY));
    vec![plank, pans[0], pans[1]]
}

/// Насколько за столько тиков опустится чаша, если на неё положить такой груз.
fn sinks(crowd: bool, size: [i32; 3], ticks: usize, sleeps: bool) -> f64 {
    let mut w = new_world();
    let mut ids = long_scales(&mut w);
    if crowd {
        // стёкла по всей доске: теперь это большая куча. Совсем пылинки доска бы и не заметила, и куча осталась бы малой
        ids.extend((0..74).map(|i| body(&mut w, &brick([1; 3], PANE), at((i / 2 * 2 - 36) as f64, 2.0, (i % 2 * 2) as f64), Quat::IDENTITY)));
    }
    live(&mut w, &ids, 60, sleeps);
    assert!(!sleeps || awake(&w, &ids) == 0, "весы не успокоились");
    let was = height(&w, ids[2]);
    ids.push(body(&mut w, &brick(size, PINE), at(38.0, 5.0, 1.0), Quat::IDENTITY));
    live(&mut w, &ids, ticks, sleeps);
    was - height(&w, ids[2])
}

/// Малая куча спит только целиком: чаше такой груз — пустяк, а весы опрокидываются сразу, как и без сна.
#[test]
fn small_scales_answer_at_once() {
    let (slept, woken) = (sinks(false, [3, 2, 1], 50, true), sinks(false, [3, 2, 1], 50, false));
    println!("за две с половиной секунды чаша опустилась: со сном на {slept:.3}, без сна на {woken:.3}");
    assert!(woken > 0.05 && slept > 0.7 * woken, "со сном {slept}, без сна {woken}");
}

/// А в большой чаша груз стерпит — но ненадолго: долг она помнит, и сверка его находит.
#[test]
fn a_debt_is_always_paid() {
    let (slept, woken) = (sinks(true, [3, 2, 1], 160, true), sinks(true, [3, 2, 1], 160, false));
    let light = sinks(true, [3, 1, 1], 160, true);
    println!("за восемь секунд чаша опустилась: со сном на {slept:.2}, без сна на {woken:.2}, под лёгким грузом на {light:.3}");
    assert!(woken > 0.5 && slept > 0.3 * woken, "со сном {slept}, без сна {woken}");
    // зазоры под опорой на таком плече заметны, но это ещё не падение
    assert!(light < 0.1, "весы опрокинул и лёгкий груз: {light}");
}

/// Сняли противовес — весы опрокинулись.
#[test]
fn the_scales_lose_a_counterweight() {
    let fall = |sleeps: bool| {
        let mut w = new_world();
        let mut ids = scales(&mut w);
        ids.extend([-14.0, 12.0].map(|x| body(&mut w, &brick([3, 1, 1], PINE), at(x, 5.0, 1.0), Quat::IDENTITY)));
        live(&mut w, &ids, 60, sleeps);
        let left = ids.remove(3);
        assert!(w.remove_body(left));
        live(&mut w, &ids, 80, sleeps);
        height(&w, ids[2])
    };
    let (slept, woken) = (fall(true), fall(false));
    println!("без противовеса чаша со сном — на {slept:.2}, без сна — на {woken:.2}");
    assert!(woken < 3.0 && slept < 3.0, "со сном {slept}, без сна {woken}");
}

/// Ящик лежит на санях, сани — на льду. Тянут за ящик: он сам удержался бы, а сани под ним — нет.
#[test]
fn a_sledge_on_ice_goes_with_its_load() {
    let slide = |sleeps: bool| {
        let mut w = new_world();
        floor(&mut w, [0, 0], 3, ICE);
        let sledge = body(&mut w, &brick([8, 1, 8], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
        let load = body(&mut w, &brick([8, 1, 8], STONE), at(0.0, 1.0, 0.0), Quat::IDENTITY);
        let ids = [sledge, load];
        live(&mut w, &ids, 40, sleeps);
        let force = 2.0 * w.body(load).unwrap().mass() * 10.0 * 0.06;
        for _ in 0..40 {
            assert!(w.push(load, [force, 0.0, 0.0], middle(&w, load)));
            live(&mut w, &ids, 1, sleeps);
        }
        center(&w, sledge)[0] - 4.0
    };
    let (slept, woken) = (slide(true), slide(false));
    println!("сани со сном уехали на {slept:.2}, без сна — на {woken:.2}");
    assert!(woken > 0.3 && (slept - woken).abs() < 0.2 * woken, "со сном {slept}, без сна {woken}");
}

/// Плиту с ящиком плавно поднимают снизу. Спящий ящик не прибит: едва сила стала больше веса, всё едет вверх.
#[test]
fn a_jack_lifts_a_sleeper() {
    let lift = |sleeps: bool| {
        let mut w = new_world();
        floor(&mut w, [0, 0], 2, STONE);
        let plate = body(&mut w, &brick([5, 1, 5], WOOL), at(0.0, 0.0, 0.0), Quat::IDENTITY);
        let load = body(&mut w, &brick([3; 3], PINE), at(1.0, 1.0, 1.0), Quat::IDENTITY);
        let ids = [plate, load];
        live(&mut w, &ids, 40, sleeps);
        let weight = 10.0 * (w.body(plate).unwrap().mass() + w.body(load).unwrap().mass());
        for i in 0..100 {
            let force = weight * 1.1 * (i as f32 / 60.0).min(1.0);
            assert!(w.push(plate, [0.0, force, 0.0], middle(&w, plate)));
            live(&mut w, &ids, 1, sleeps);
        }
        height(&w, load) - 2.5
    };
    let (slept, woken) = (lift(true), lift(false));
    println!("домкрат поднял со сном на {slept:.2}, без сна — на {woken:.2}");
    assert!(woken > 1.0 && (slept - woken).abs() < 0.2 * woken, "со сном {slept}, без сна {woken}");
}

/// Широкая доска на двух узких столбах: вдоль она стоит крепко, а поперёк её опрокинет и малый груз.
#[test]
fn two_posts_do_not_hold_a_wide_plank() {
    let fall = |sleeps: bool| {
        let mut w = new_world();
        floor(&mut w, [0, 0], 3, STONE);
        build(&mut w, [-18, 18].into_iter().flat_map(|z| (0..3).map(move |y| ([0, y, z], STONE))));
        let plank: Vec<_> = (-10..11).flat_map(|x| (-20..21).map(move |z| ([x, 0, z], WOOL))).collect();
        let mut ids = vec![body(&mut w, &plank, at(0.0, 3.0, 0.0), Quat::IDENTITY)];
        live(&mut w, &ids, 40, sleeps);
        ids.push(body(&mut w, &brick([1; 3], STONE), at(9.0, 4.0, 7.0), Quat::IDENTITY));
        live(&mut w, &ids, 80, sleeps);
        height(&w, ids[1])
    };
    let (slept, woken) = (fall(true), fall(false));
    println!("груз на широкой доске со сном — на {slept:.2}, без сна — на {woken:.2}");
    assert!(woken < 3.5 && slept < 3.5, "со сном {slept}, без сна {woken}");
}

/// Дальняя ножка почти ничего не несла, но без неё доска опрокинется.
#[test]
fn a_far_leg_matters() {
    let fall = |sleeps: bool| {
        let mut w = new_world();
        floor(&mut w, [2, 0], 4, STONE);
        build(&mut w, (0..3).flat_map(|z| (0..3).map(move |y| ([29, y, z], STONE))));
        let plank = body(&mut w, &brick([61, 1, 3], WOOL), at(0.0, 3.0, 0.0), Quat::IDENTITY);
        let leg = body(&mut w, &brick([1, 3, 3], STONE), at(60.0, 0.0, 0.0), Quat::IDENTITY);
        live(&mut w, &[plank, leg], 40, sleeps);
        assert!(w.remove_body(leg));
        live(&mut w, &[plank], 120, sleeps);
        // высота дальнего края
        w.body(plank).unwrap().frame().point(at(61.0, 0.0, 0.0))[1] as f64 / BLOCK as f64
    };
    let (slept, woken) = (fall(true), fall(false));
    println!("край доски без дальней ножки со сном — на {slept:.2}, без сна — на {woken:.2}");
    assert!(woken < 2.0 && slept < 2.0, "со сном {slept}, без сна {woken}");
}
