//! Кучи: много тел сразу, законы при этом те же. И потоки: ответ от них не зависит.

mod common;
use common::*;
use kernel::rot::Quat;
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
