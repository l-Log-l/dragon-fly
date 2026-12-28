//! Сито сверяется с полным поиском: в любой позе, где оно считает себя годным, ответы обязаны совпасть до бита.

use super::*;
use crate::check::{in_parallel, Random};
use crate::contact::tests::{at, brick, meeting, pose, random_body, ready, remembered, turned};
use crate::fixed::{add, sub};
use crate::rot::{tests::random_rotation, Quat};
use crate::section::tests::{blocks, FENCE, HONEY, SLAB, STAIRS, STONE};
use crate::shape::{CUBE, EMPTY};
use std::sync::atomic::{AtomicUsize, Ordering};

/// Сколько раз сито спросили, сколько раз оно было годно, ответило само и нашло хоть что-то.
#[derive(Default)]
struct Score {
    asked: AtomicUsize,
    held: AtomicUsize,
    knew: AtomicUsize,
    touched: AtomicUsize,
    edges: AtomicUsize,
}

fn one_more(count: &AtomicUsize) {
    count.fetch_add(1, Ordering::Relaxed);
}

/// Первое тело в осях второго, от блока сита.
fn seen(sieve: &Sieve, a: &Frame, b: &Frame) -> Frame {
    let now = a.seen_from(b);
    Frame { at: sub(now.at, sieve.anchor().map(from_block)), axes: now.axes }
}

/// Сверяет ответ сита с ответом полного поиска в позах `now` (сейчас) и `before` (прошлый поиск, про который известно `known`).
#[allow(clippy::too_many_arguments)]
fn compare(sieve: &Sieve, a: &Volume, b: &Volume, now: [&Frame; 2], before: [&Frame; 2], known: &[Known], blocks: &Blocks, score: &Score, what: &dyn Fn() -> String) -> Vec<Touch> {
    let limits = Limits::default();
    let place = Relative::new(now[0], now[1], before[0], before[1]);
    let mut full = Vec::new();
    find(a, b, &place, blocks, &limits, known, &mut Scratch::default(), &mut full);
    one_more(&score.asked);
    let seen = seen(sieve, now[0], now[1]);
    if !sieve.holds(&seen) {
        return full;
    }
    one_more(&score.held);
    let mut sifted = Vec::new();
    if sieve.count(a, b, &seen, blocks, &limits, &mut Bin::default(), &mut sifted) {
        one_more(&score.knew);
        // счёт у них от разных блоков
        let shift = [0, 1, 2].map(|i| from_block(sieve.anchor()[i]) - from_block(place.anchor[i]));
        sifted.iter_mut().for_each(|t| t.point = add(t.point, shift));
        if sifted != full {
            let lost: Vec<_> = full.iter().filter(|t| !sifted.contains(t)).collect();
            let extra: Vec<_> = sifted.iter().filter(|t| !full.contains(t)).collect();
            panic!("{}: сито разошлось с полным поиском\nпропало: {lost:#?}\nлишнее: {extra:#?}\nвсего {} и {}", what(), sifted.len(), full.len());
        }
        if !full.is_empty() {
            one_more(&score.touched);
        }
        if full.iter().any(|t| t.kind >> 12 == 1) {
            one_more(&score.edges);
        }
    }
    full
}

/// Случайное движение: сдвиг около `size` блоков и такой же поворот.
fn nudge(r: &mut Random, frame: &Frame, size: f64) -> Frame {
    let step = [0; 3].map(|_| r.signed() * size);
    let spin = turned([0; 3].map(|_| r.signed() * size)).matrix();
    Frame { at: add(frame.at, at(step[0], step[1], step[2])), axes: spin.after(&frame.axes) }
}

fn spare(r: &mut Random) -> (i64, i64) {
    let spare = MOST_SPARE >> r.range(0, 6);
    (spare, spare * (1 + r.range(0, 4)) >> 3)
}

/// Два случайных тела сходятся, скользят и поворачиваются, а сито собирается заново только тогда, когда перестаёт годиться.
#[test]
fn a_sifted_answer_is_the_full_one() {
    let b = blocks();
    let score = Score::default();
    in_parallel(96, |round| {
        let mut r = Random::new(120_000 + round as u64);
        let mut bin = Bin::default();
        for case in 0..60 {
            let m = meeting(&mut r, &b);
            let (first, second) = (ready(&m.a, &b), ready(&m.b, &b));
            // оба где-то в мире и как-то повёрнуты: дело только в том, как они стоят друг к другу
            let base = pose(at(r.signed() * 3e7, r.signed() * 300.0, r.signed() * 3e7), if r.chance(30) { Quat::IDENTITY } else { random_rotation(&mut r) });
            let put = |local: &Frame| Frame { at: base.point(local.at), axes: base.axes.after(&local.axes) };
            let (mut local, mut was) = (m.apart, m.apart);
            let mut sieve = Sieve::default();
            let mut known = Vec::new();
            let mut full = Vec::new();
            let pace = 0.25f64.powi(1 + r.range(0, 4) as i32);
            for step in 0..24 {
                let (now, before) = (put(&local), put(&was));
                if !sieve.holds(&seen(&sieve, &now, &base)) {
                    let (spare, turn) = spare(&mut r);
                    sieve.gather(&first, &second, &Relative::still(&now, &base), &b, &Limits::default(), spare, turn, &mut bin);
                }
                full = compare(&sieve, &first, &second, [&now, &base], [&before, &base], &known, &b, &score, &|| format!("раунд {round}, случай {case}, шаг {step}, запас {:.4}", sieve.base.spare as f64 / BLOCK as f64));
                known = remembered(&full);
                was = local;
                local = nudge(&mut r, &local, pace);
            }
            drop(full);
        }
    });
    let [asked, held, knew, touched, edges] = [score.asked, score.held, score.knew, score.touched, score.edges].map(AtomicUsize::into_inner);
    eprintln!("спрошено {asked}, годно {held}, ответило само {knew}, из них с касаниями {touched}, со скрещёнными рёбрами {edges}");
    assert!(knew * 10 > asked * 6 && touched > 20_000 && edges > 8000);
}

/// Самое дальнее место на этом пути, где сито ещё годно: там и пропало бы то, на что запаса не хватило.
fn farthest(sieve: &Sieve, from: &Frame, step: [f64; 3], spin: [f64; 3], b: &Frame) -> Frame {
    let place = |t: f64| Frame { at: add(from.at, at(step[0] * t, step[1] * t, step[2] * t)), axes: turned(spin.map(|c| c * t)).matrix().after(&from.axes) };
    let (mut low, mut high) = (0.0, 1.0);
    for _ in 0..18 {
        let middle = (low + high) / 2.0;
        if sieve.holds(&seen(sieve, &place(middle), b)) { low = middle } else { high = middle }
    }
    place(low)
}

/// На самом краю запаса, куда бы ни сдвинулось и как бы ни повернулось тело, ничего не пропадает.
#[test]
fn nothing_is_lost_at_the_very_edge_of_the_spare() {
    let b = blocks();
    let score = Score::default();
    in_parallel(96, |round| {
        let mut r = Random::new(150_000 + round as u64);
        let mut bin = Bin::default();
        for case in 0..60 {
            let m = meeting(&mut r, &b);
            let (first, second) = (ready(&m.a, &b), ready(&m.b, &b));
            // собрать сито можно и поодаль: тогда всё, что найдётся, придёт в запас снаружи
            let away = r.signed().abs() * 0.3;
            let start = Frame { at: add(m.apart.at, at(-m.toward[0] * away, -m.toward[1] * away, -m.toward[2] * away)), axes: m.apart.axes };
            let (spare, turn) = spare(&mut r);
            let mut sieve = Sieve::default();
            sieve.gather(&first, &second, &Relative::still(&start, &Frame::WORLD), &b, &Limits::default(), spare, turn, &mut bin);
            for step in 0..24 {
                let toward = m.toward.map(|c| c * r.signed().abs());
                let aside = [0; 3].map(|_| r.signed() * 0.3);
                let shift = [0, 1, 2].map(|i| if r.chance(50) { toward[i] + aside[i] } else { aside[i] });
                let spin = if r.chance(30) { [0.0; 3] } else { [0; 3].map(|_| r.signed()) };
                let shift = if r.chance(20) { shift.map(|c| c * 0.02) } else { shift };
                let now = farthest(&sieve, &start, shift, spin, &Frame::WORLD);
                compare(&sieve, &first, &second, [&now, &Frame::WORLD], [&start, &Frame::WORLD], &[], &b, &score, &|| format!("раунд {round}, случай {case}, шаг {step}, запас {:.4}", spare as f64 / BLOCK as f64));
            }
        }
    });
    let [asked, held, knew, touched, edges] = [score.asked, score.held, score.knew, score.touched, score.edges].map(AtomicUsize::into_inner);
    eprintln!("спрошено {asked}, годно {held}, ответило само {knew}, из них с касаниями {touched}, со скрещёнными рёбрами {edges}");
    assert!(held == asked && knew * 10 > asked * 6 && touched > 30_000 && edges > 15_000);
}

/// Корабль из многих секций ползёт по неровной земле у самой границы мира.
#[test]
fn a_ship_over_rough_ground_is_sifted_right() {
    let b = blocks();
    let score = Score::default();
    in_parallel(48, |round| {
        let mut r = Random::new(170_000 + round as u64);
        let mut bin = Bin::default();
        let far = if round % 2 == 0 { [0; 3] } else { [29_998_987, -61, -29_998_991] };
        let kinds = [STONE, STONE, STONE, SLAB, STAIRS, FENCE];
        let plain = r.chance(50);
        let mut cells = Vec::new();
        for x in -14..34 {
            for z in -14..34 {
                let height = r.range(-1, 2) as i32;
                for y in -2..height {
                    let state = if plain || y < height - 1 { STONE } else { kinds[r.range(0, 6) as usize] };
                    cells.push(([x + far[0], y + far[1], z + far[2]], state));
                }
            }
        }
        let land = ready(&cells, &b);
        let size = [r.range(1, 22) as i32, r.range(1, 4) as i32, r.range(1, 22) as i32];
        let mut hull = brick([0; 3], size, STONE);
        hull.retain(|_| r.chance(90));
        hull.extend(random_body(&mut r, 3));
        let ship = ready(&hull, &b);
        let rot = if r.chance(20) { Quat::IDENTITY } else { turned([r.signed() * 0.06, r.signed() * 3.0, r.signed() * 0.06]) };
        let mut place = pose(add(at(r.signed() * 3.0 + 4.0, 1.0 + r.signed().abs() * 0.8, r.signed() * 3.0 + 4.0), far.map(from_block)), rot);
        let mut sieve = Sieve::default();
        let pace = 0.02 + r.signed().abs() * 0.05;
        for step in 0..150 {
            if !sieve.holds(&seen(&sieve, &place, &Frame::WORLD)) {
                let (spare, turn) = spare(&mut r);
                sieve.gather(&ship, &land, &Relative::still(&place, &Frame::WORLD), &b, &Limits::default(), spare, turn, &mut bin);
            }
            compare(&sieve, &ship, &land, [&place, &Frame::WORLD], [&place, &Frame::WORLD], &[], &b, &score, &|| format!("раунд {round}, шаг {step}, запас {:.4}", sieve.base.spare as f64 / BLOCK as f64));
            let (step, spin) = ([r.signed() * pace + 0.01, r.signed() * pace, r.signed() * pace], turned([0; 3].map(|_| r.signed() * pace / size[0].max(size[2]) as f64)));
            place = Frame { at: add(place.at, at(step[0], step[1], step[2])), axes: spin.matrix().after(&place.axes) };
        }
    });
    let [asked, held, knew, touched, edges] = [score.asked, score.held, score.knew, score.touched, score.edges].map(AtomicUsize::into_inner);
    eprintln!("спрошено {asked}, годно {held}, ответило само {knew}, из них с касаниями {touched}, со скрещёнными рёбрами {edges}");
    assert!(held == asked && knew * 10 > asked * 3 && touched > 1000 && edges > 500);
}

/// Годно сито или нет, решает настоящий сдвиг: пока оно годно, ни одна точка коробки не ушла дальше запаса, а ось не повернулась больше
/// обещанного. И наоборот, без нужды оно не бракуется.
#[test]
fn a_sieve_holds_exactly_while_nothing_moved_too_far() {
    let b = blocks();
    let (held, tight) = (AtomicUsize::new(0), AtomicUsize::new(0));
    in_parallel(200, |round| {
        let mut r = Random::new(190_000 + round as u64);
        let body = ready(&random_body(&mut r, 6), &b);
        let other = ready(&brick([0; 3], [1, 1, 1], STONE), &b);
        let start = pose(at(r.signed() * 5.0, r.signed() * 5.0, r.signed() * 5.0), random_rotation(&mut r));
        let (spare, turn) = spare(&mut r);
        let mut sieve = Sieve::default();
        sieve.gather(&body, &other, &Relative::still(&start, &Frame::WORLD), &b, &Limits::default(), spare, turn.max(spare / 8), &mut Bin::default());
        for _ in 0..50 {
            let (step, spin) = ([0; 3].map(|_| r.signed()), if r.chance(30) { [0.0; 3] } else { [0; 3].map(|_| r.signed()) });
            let now = farthest(&sieve, &start, step, spin, &Frame::WORLD);
            let (one, two) = (seen(&sieve, &start, &Frame::WORLD), seen(&sieve, &now, &Frame::WORLD));
            let mut most = 0.0f64;
            for corner in 0..8 {
                let p = [0, 1, 2].map(|i| sieve.base.middle[i] + if corner >> i & 1 == 1 { sieve.base.half[i] } else { -sieve.base.half[i] });
                let d = sub(two.point_units(p), one.point_units(p)).map(|c| c as f64);
                most = most.max((d[0] * d[0] + d[1] * d[1] + d[2] * d[2]).sqrt());
            }
            assert!(most <= spare as f64, "раунд {round}: ушло на {most} при запасе {spare}");
            for k in 0..3 {
                let by: f64 = (0..3).map(|i| ((two.axes.m[i][k] as f64) - one.axes.m[i][k] as f64).powi(2)).sum();
                assert!(by.sqrt() <= sieve.base.turn as f64, "раунд {round}: ось повернулась на {} при запасе {}", by.sqrt(), sieve.base.turn);
            }
            one_more(&held);
            if most > spare as f64 * 0.6 {
                one_more(&tight);
            }
        }
    });
    let (held, tight) = (held.into_inner(), tight.into_inner());
    eprintln!("проверено {held}, запас израсходован больше чем на 0,6 у {tight}");
    assert!(tight * 2 > held);
}

/// Липкое рядом — сито молчит, и отвечает полный поиск. Забытое не годится нигде.
#[test]
fn a_sieve_keeps_silent_about_what_it_does_not_count() {
    let b = blocks();
    let place = Relative::still(&pose(at(0.2, 1.0, 0.3), Quat::IDENTITY), &Frame::WORLD);
    let (cube, honey) = (ready(&brick([0; 3], [1, 1, 1], STONE), &b), ready(&brick([0; 3], [2, 1, 2], HONEY), &b));
    let mut sieve = Sieve::default();
    assert!(!sieve.holds(&place.now), "пустое сито не годно");
    for (one, other) in [(&cube, &honey), (&honey, &cube)] {
        sieve.gather(one, other, &place, &b, &Limits::default(), MOST_SPARE, 0, &mut Bin::default());
        assert!(sieve.is_blind() && !sieve.is_empty() && !sieve.count(one, other, &place.now, &b, &Limits::default(), &mut Bin::default(), &mut Vec::new()));
    }
    let far = Relative::still(&pose(at(0.2, 3.0, 0.3), Quat::IDENTITY), &Frame::WORLD);
    sieve.gather(&cube, &honey, &far, &b, &Limits::default(), MOST_SPARE, 0, &mut Bin::default());
    assert!(sieve.is_empty() && sieve.holds(&far.now), "до липкого далеко");
    sieve.forget();
    assert!(!sieve.holds(&far.now));
}

/// Окно вокруг угла: каждая клетка на своём месте, даже если оно на стыке восьми секций.
#[test]
fn the_window_around_a_corner_is_right() {
    let b = blocks();
    in_parallel(40, |round| {
        let mut r = Random::new(210_000 + round as u64);
        let tall = round % 2 == 1;
        let kinds = [STONE, STONE, SLAB, if tall { FENCE } else { STAIRS }];
        let mut cells = Vec::new();
        for p in brick([-4; 3], [5; 3], STONE) {
            if r.chance(60) {
                cells.push((p.0, kinds[r.range(0, 4) as usize]));
            }
        }
        let body = ready(&cells, &b);
        let zero = [r.range(-3, 4) as i32, r.range(-3, 4) as i32, r.range(-3, 4) as i32];
        let side = Side { volume: &body, zero };
        for _ in 0..200 {
            let cell = [0; 3].map(|_| r.range(-3, 4) as i32);
            let (full, odd) = around(&side, cell);
            for i in 0..27u32 {
                let step = [i as i32 % 3 - 1, i as i32 / 9 - 1, i as i32 / 3 % 3 - 1];
                let at = [0, 1, 2].map(|k| cell[k] + zero[k] + step[k]);
                let (shape, large) = shape_at(&body, at, &b);
                assert_eq!(full >> i & 1 == 1, shape == CUBE, "{at:?}");
                assert!(odd >> i & 1 == 1 || shape == CUBE || shape == EMPTY && !large, "{at:?}: подробностей не видно");
                assert!(tall || odd >> i & 1 == 0 || shape != EMPTY, "{at:?}: смотреть не на что");
            }
        }
    });
}

/// Блоки рядом меняются: сито либо замечает это, либо перемена его и правда не касается.
#[test]
fn a_sieve_notices_when_the_blocks_change() {
    let b = blocks();
    let (score, kept, lost) = (Score::default(), AtomicUsize::new(0), AtomicUsize::new(0));
    in_parallel(96, |round| {
        let mut r = Random::new(230_000 + round as u64);
        let mut bin = Bin::default();
        let mut cells: std::collections::BTreeMap<[i32; 3], u32> = brick([-20, -2, -20], [20, 0, 20], STONE).into_iter().collect();
        let list = |cells: &std::collections::BTreeMap<[i32; 3], u32>| cells.iter().map(|(p, s)| (*p, *s)).collect::<Vec<_>>();
        let mut land = ready(&list(&cells), &b);
        let ship = ready(&random_body(&mut r, 4), &b);
        let place = pose(at(r.signed() * 14.0, 0.0, r.signed() * 14.0), turned([0.0, r.signed() * 3.0, 0.0]));
        let mut sieve = Sieve::default();
        for _ in 0..40 {
            if !sieve.fits(&ship, &land, &b) {
                sieve.gather(&ship, &land, &Relative::still(&place, &Frame::WORLD), &b, &Limits::default(), MOST_SPARE, MOST_SPARE / 8, &mut bin);
            }
            // меняем блок: чаще рядом, иногда далеко
            let near = if r.chance(70) { place.at.map(block) } else { [0; 3] };
            let spot = [near[0] + r.range(-5, 6) as i32, r.range(-2, 3) as i32, near[2] + r.range(-5, 6) as i32];
            let state = [0, STONE, SLAB, STAIRS, FENCE][r.range(0, 5) as usize];
            if state == 0 { cells.remove(&spot) } else { cells.insert(spot, state) };
            let section = spot.map(|c| c >> 4);
            let part: Vec<_> = list(&cells).into_iter().filter(|(p, _)| p.map(|c| c >> 4) == section).collect();
            if part.is_empty() {
                land.remove(section);
            } else {
                let whole = crate::volume::tests::body(&part, &b);
                land.put(section, crate::section::Section::clone(&whole.entries()[0].section), &b);
            }
            (0..land.len()).for_each(|i| land.prepare(i, &b));
            let fits = sieve.fits(&ship, &land, &b);
            one_more(if fits { &kept } else { &lost });
            if fits {
                let now = nudge(&mut r, &place, 0.02);
                compare(&sieve, &ship, &land, [&now, &Frame::WORLD], [&now, &Frame::WORLD], &[], &b, &score, &|| format!("раунд {round}, блок {spot:?}"));
            }
        }
        // и своё тело
        let other = ready(&random_body(&mut r, 4), &b);
        assert!(!sieve.fits(&other, &land, &b), "другое тело");
    });
    let (kept, lost, knew) = (kept.into_inner(), lost.into_inner(), score.knew.into_inner());
    eprintln!("перемен, которых сито не заметило, {kept}, заметило {lost}, сверено ответов {knew}");
    assert!(kept > 300 && lost > 1000 && knew > 100);
}
