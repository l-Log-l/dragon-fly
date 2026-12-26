//! Споры связей: шарнир тянет туда, куда не пускает касание. Сила такого спора не должна ни расти, ни оставаться навсегда.

mod common;
use common::*;
use kernel::check::{in_parallel, Random};
use kernel::rot::Quat;
use std::sync::Mutex;
use world::joint::{Axis, Drive, End, Joint};
use world::World;

const G: f64 = 10.0;

fn end(body: u64, x: f64, y: f64, z: f64) -> End {
    End { body: Some(body), point: at(x, y, z), turn: Quat::IDENTITY }
}

fn size(v: &[f32; 3]) -> f64 {
    v.iter().map(|&c| c as f64 * c as f64).sum::<f64>().sqrt()
}

/// Вес тел на концах шарнира, Н.
fn load(w: &World, joint: u64) -> f64 {
    let joint = w.joint(joint).unwrap();
    [joint.a.body, joint.b.body].iter().flatten().map(|&id| w.body(id).unwrap().mass() as f64 * G).sum()
}

/// Крепление требует вдвинуть один ящик в другой на полблока. Касание этого не позволит, а сила от минуты спора не вырастет.
#[test]
fn a_joint_that_cannot_win_does_not_wind_up() {
    for depth in [0.05, 0.5, 1.0] {
        let mut w = new_world();
        floor(&mut w, [0, 0], 2, STONE);
        let a = body(&mut w, &brick([2, 1, 2], STONE), at(-2.0, 0.0, -1.0), Quat::IDENTITY);
        let b = body(&mut w, &brick([2, 1, 2], STONE), at(0.0, 0.0, -1.0), Quat::IDENTITY);
        let mut joint = Joint::new(end(a, 2.0, 0.5, 1.0), end(b, depth, 0.5, 1.0), [Axis::Locked; 6]);
        joint.collide = true;
        let joint = w.add_joint(joint).unwrap();
        let mut most = 0.0f64;
        for _ in 0..1200 {
            run(&mut w, 1);
            most = most.max(size(&w.joint(joint).unwrap().force));
        }
        let apart = center(&w, b)[0] - center(&w, a)[0];
        println!("спор на {depth}: сила до {:.2} веса, между серединами {apart:.4}", most / load(&w, joint));
        assert!(apart > 1.99 && apart < 2.05, "ящики разошлись или вошли друг в друга: {apart}");
        assert!(most < 2.0 * load(&w, joint), "сила {most:.2e} Н при весе {:.2e} Н", load(&w, joint));
    }
}

/// Ящики на шарнире с мотором, их бьют и толкают без разбора. Решатель справляется, а когда ящики уснули, в шарнире остаётся
/// сила одного порядка с весом, а не след самого сильного удара.
///
/// `ROUNDS` — сколько сцен проверить.
#[test]
fn a_brawl_leaves_no_strain_behind() {
    let rounds = std::env::var("ROUNDS").ok().and_then(|n| n.parse().ok()).unwrap_or(32);
    let total = Mutex::new((0u64, 0u64, 0u64, 0f64, 0f64));
    in_parallel(rounds, |round| {
        let mut r = Random::new(70 + round as u64);
        let mut w = new_world();
        floor(&mut w, [0, 0], 4, STONE);
        let ids: Vec<_> = (0..8)
            .map(|i| {
                let size = [1 + (r.next() % 3) as i32, 1 + (r.next() % 2) as i32, 1 + (r.next() % 3) as i32];
                let state = [STONE, PINE][(r.next() % 2) as usize];
                body(&mut w, &brick(size, state), at(r.signed() * 8.0, 1.0 + i as f64 * 2.0, r.signed() * 8.0), Quat::IDENTITY)
            })
            .collect();
        let axes = [Axis::Locked, Axis::Locked, Axis::Locked, Axis::Free, Axis::Free, Axis::Free];
        let mut joint = Joint::new(end(ids[0], 1.0, 1.0, 1.0), end(ids[1], 0.0, 0.0, 0.0), axes);
        joint.collide = round % 4 != 0;
        joint.drives[4] = Some(Drive::Speed { speed: 3.0, most: 5000.0 });
        let joint = w.add_joint(joint).unwrap();
        let (mut solves, mut unsolved, mut worst) = (0, 0, 0.0f64);
        for tick in 0..300 {
            if tick < 100 {
                let hit = [0; 3].map(|_| r.signed() as f32 * 20000.0);
                let point = at(r.signed() * 8.0, 1.0, r.signed() * 8.0);
                let body = w.body_mut(ids[(r.next() % 8) as usize]).unwrap();
                match r.next() % 5 {
                    0 => body.strike(hit, point),
                    1 => body.push(hit, point),
                    _ => {}
                }
            } else if tick == 100 {
                w.joint_mut(joint).unwrap().drives[4] = None;
            }
            w.step(TICK);
            let tally = w.stats().tally;
            solves += tally.solves as u64;
            if tally.unsolved + tally.broken > 0 {
                println!("сцена {round}, тик {tick}: не сошлось {}, нарушено {}, ошибка {:.1e}, решений {}", tally.unsolved, tally.broken, tally.worst, tally.solves);
            }
            unsolved += tally.unsolved.max(tally.broken) as u64;
            worst = worst.max(tally.worst);
        }
        let asleep = ids[..2].iter().all(|&id| w.body(id).unwrap().asleep());
        let left = if asleep { size(&w.joint(joint).unwrap().force) / load(&w, joint) } else { 0.0 };
        println!("сцена {round}: {}", if asleep { format!("уснули, в шарнире {left:.2} веса") } else { "ещё не спят".into() });
        let mut total = total.lock().unwrap();
        *total = (total.0 + solves, total.1 + unsolved, total.2 + asleep as u64, total.3.max(left), total.4.max(worst));
    });
    let (solves, unsolved, asleep, left, worst) = *total.lock().unwrap();
    println!("решений {solves}, не сошлось {unsolved}, ошибка не больше {worst:.1e}; уснули в {asleep} сценах, в шарнире осталось не больше {left:.2} веса");
    // скольжение на самой границе трения изредка находится лишь приближённо
    assert!(unsolved * 30_000 <= solves && worst < 0.5, "не сошлось {unsolved} решений из {solves}, ошибка {worst:.1e} блока/с");
    assert!(asleep * 2 > rounds as u64, "уснули только {asleep} пар из {rounds}");
    assert!(left < 3.0, "в покое шарнир держит {left:.1} веса своих тел");
}

/// Ящики с разгона влетают в щели и колодцы ровно по своей ширине, как попало повёрнутые. Кто застрял — застрял, но сквозь пол и стены не
/// проходит никто, и никто не трясётся.
#[test]
fn boxes_rammed_into_a_slot_stay_in_it() {
    let bad = Mutex::new(Vec::new());
    in_parallel(16, |round| {
        let mut r = Random::new(500 + round as u64);
        for case in 0..25 {
            let mut w = new_world();
            floor(&mut w, [0, 0], 2, STONE);
            let (size, well) = (1 + (case % 3) as i32, r.chance(40));
            let hole = |x: i32, z: i32| (0..size).contains(&x) && (!well || (0..size).contains(&z));
            let walls = (0..5).flat_map(|y| (-4..5 + size).flat_map(move |x| (-6..7 + size).map(move |z| [x, y, z]))).filter(|[x, _, z]| !hole(*x, *z)).map(|at| (at, STONE));
            build(&mut w, walls);
            let turn = turned([r.signed() as f32, r.signed() as f32 * 3.0, r.signed() as f32], r.signed() as f32 * 0.4);
            let id = body(&mut w, &brick([size; 3], STONE), at(r.signed() * 0.2, 6.5, r.signed() * 0.2), turn);
            let fall = 5.0 + 35.0 * r.signed().abs() as f32;
            w.body_mut(id).unwrap().velocity = [r.signed() as f32 * 3.0, -fall, r.signed() as f32 * 3.0];
            let mut deepest = 0.0f32;
            for _ in 0..100 {
                w.step(TICK);
                deepest = deepest.max(w.stats().tally.deepest);
            }
            let ([_, y, _], fast) = (center(&w, id), speed(&w, id));
            if y < size as f64 * 0.5 - 0.05 || fast > 0.1 {
                bad.lock().unwrap().push(format!("раунд {round}, случай {case}: ящик {size}, колодец {well}, падал на {fall:.0}: середина на {y:.3}, скорость {fast:.2}, входил на {deepest:.3}"));
            }
        }
    });
    let bad = bad.into_inner().unwrap();
    assert!(bad.is_empty(), "{} из 400:\n{}", bad.len(), bad.join("\n"));
}
