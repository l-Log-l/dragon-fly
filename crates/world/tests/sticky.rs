//! Липкие блоки: хватают то, чего на вид коснулись, и держат, пока сила меньше «липкость × площадь».

mod common;
use common::*;
use kernel::rot::Quat;
use world::slots::Id;
use world::group::Material;
use world::World;

/// Мир, где над землёй висит один блок мёда.
fn honey_in_the_air() -> World {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, STONE);
    build(&mut w, [([0, 40, 0], HONEY)]);
    w
}

/// На сколько тело ушло со своего места за десять секунд.
fn moved(w: &mut World, id: Id) -> f64 {
    let from = center(w, id);
    run(w, 200);
    let to = center(w, id);
    (0..3).map(|i| (to[i] - from[i]).abs()).fold(0.0, f64::max)
}

#[test]
fn honey_on_a_ceiling_holds_what_it_can() {
    // держит 30,6 кН: три тонны ещё висят, шесть падают
    for (count, state, holds) in [(1, PINE, true), (1, STONE, true), (1, IRON, true), (2, IRON, false)] {
        let mut w = honey_in_the_air();
        let b = body(&mut w, &brick([1, count, 1], state), at(0.0, 40.0 - count as f64, 0.0), Quat::IDENTITY);
        let away = moved(&mut w, b);
        assert_eq!(away < 1e-3, holds, "{count} блока вида {state}: ушли на {away}");
        assert_eq!(w.body(b).unwrap().asleep(), true);
    }
}

#[test]
fn honey_on_a_wall_holds_by_friction() {
    // на стене груз держит трение о прижатую мёдом грань: 0,7 от силы мёда, 21 кН
    for (state, holds) in [(PINE, true), (STONE, true), (IRON, false)] {
        let mut w = honey_in_the_air();
        let b = body(&mut w, &brick([1, 1, 1], state), at(0.9375, 40.0, 0.0), Quat::IDENTITY);
        let away = moved(&mut w, b);
        assert_eq!(away < 1e-3, holds, "вид {state}: ушёл на {away}");
    }
}

#[test]
fn a_long_beam_peels_off_from_its_end() {
    // 2,5 тонны: за середину мёд балку держит, за конец она отдирается, как лента
    for (from, holds) in [(-2.0, true), (0.0, false)] {
        let mut w = honey_in_the_air();
        let b = body(&mut w, &brick([5, 1, 1], PINE), at(from, 39.0, 0.0), Quat::IDENTITY);
        let away = moved(&mut w, b);
        assert_eq!(away < 1e-3, holds, "от {from}: ушла на {away}");
    }
}

#[test]
fn tearing_off_takes_the_weight_and_the_glue() {
    for (part, leaves) in [(0.97, false), (1.03, true)] {
        let mut w = new_world();
        floor(&mut w, [0, 0], 1, HONEY);
        let b = body(&mut w, &brick([1, 1, 1], STONE), at(0.0, -0.0625, 0.0), Quat::IDENTITY);
        run(&mut w, 5);
        let from = height(&w, b);
        for _ in 0..40 {
            let body = w.body_mut(b).unwrap();
            let middle = body.center_in_world();
            body.push([0.0, part * (HOLD + 10_000.0), 0.0], middle);
            run(&mut w, 1);
        }
        assert_eq!(height(&w, b) - from > 0.5, leaves, "тянем с силой {part} нужной: поднялось на {}", height(&w, b) - from);
    }
}

/// Мёд у́же своей клетки на 1/16, а виден до её края: камень в соседней клетке он держит, стоящий чуть дальше подтягивает, а сквозь воздух
/// не тянется.
#[test]
fn honey_takes_what_it_is_seen_to_touch() {
    for (gap, takes) in [(0.0, true), (0.05, true), (0.07, false)] {
        let mut w = honey_in_the_air();
        let b = body(&mut w, &brick([1, 1, 1], STONE), at(1.0 + gap, 40.0, 0.0), Quat::IDENTITY);
        run(&mut w, 100);
        let [x, y, _] = center(&w, b);
        assert!(w.body(b).unwrap().asleep());
        assert_eq!((y - 40.5).abs() < 0.01, takes, "зазор {gap}: камень на высоте {y}");
        assert!(!takes || (x - 1.5).abs() < 2e-3, "зазор {gap}: камень в {x}");
    }
}

/// Быстрое мёд на лету не ловит: сперва оно ударится, уйдёт в мёд до самой его формы — и там останется.
#[test]
fn what_flies_fast_hits_the_honey_first() {
    let mut w = honey_in_the_air();
    let b = body(&mut w, &brick([1, 1, 1], STONE), at(1.6, 40.0, 0.0), Quat::IDENTITY);
    w.body_mut(b).unwrap().velocity = [-10.0, 0.5, 0.0];
    let mut hit = 0.0f32;
    for _ in 0..100 {
        run(&mut w, 1);
        hit = w.hits().iter().map(|h| h.speed).fold(hit, f32::max);
    }
    let [x, y, _] = center(&w, b);
    assert!((hit - 10.0).abs() < 0.1, "удар на {hit}");
    assert!((x - 1.4375).abs() < 5e-3 && (y - 40.5).abs() < 0.1, "камень в {x}, {y}");
}

/// Мёд, как в игре: сторона держит дюжину железных блоков.
fn strong(w: &mut World) {
    w.set_material(3, Material { friction: 0.9, stick: 1200.0, ..Material::default() });
}

/// Как ни повернись, липкое цепляется: брошенный в стену мёд на ней и остаётся, хотя бы долетел до неё углом.
#[test]
fn honey_thrown_at_a_wall_stays_there() {
    let turns = [([0.0, 1.0, 0.0], 0.0), ([0.0, 1.0, 0.0], 40.0), ([0.4, 0.8, 0.3], 35.0), ([0.0, 0.3, 1.0], 44.0), ([1.0, 1.0, 1.0], 60.0), ([1.0, 0.1, 0.4], 70.0)];
    for (axis, by) in turns {
        for speed in [2.0, 8.0, 20.0] {
            let mut w = new_world();
            strong(&mut w);
            floor(&mut w, [0, 0], 1, STONE);
            build(&mut w, brick([1, 12, 12], STONE).into_iter().map(|(at, s)| ([at[0] + 6, at[1] + 30, at[2] - 6], s)));
            let b = body(&mut w, &brick([1, 1, 1], HONEY), at(3.0, 36.0, 0.0), turned(axis, by));
            w.body_mut(b).unwrap().velocity = [speed, 3.0, 0.0];
            run(&mut w, 200);
            let [x, y, _] = center(&w, b);
            assert!(x > 5.0 && y > 31.0 && y < 41.0, "поворот на {by}, {speed} блоков/с: мёд в {x}, {y}");
            assert!(w.body(b).unwrap().asleep(), "поворот на {by}, {speed} блоков/с: не успокоился");
        }
    }
}

/// К чему ничего не липнет, к тому не липнет и мёд. А что несут в руках, не липнет, пока не отпустят.
#[test]
fn slick_and_carried_things_come_off() {
    let mut w = honey_in_the_air();
    strong(&mut w);
    w.set_material(2, Material { stick: -1.0, ..Material::default() });
    let slime = body(&mut w, &brick([1, 1, 1], SLIME), at(0.0, 39.0, 0.0), Quat::IDENTITY);
    let crate_ = body(&mut w, &brick([1, 1, 1], PINE), at(1.0, 40.0, 0.0), Quat::IDENTITY);
    run(&mut w, 60);
    assert!(height(&w, slime) < 1.0, "слизь висит на мёде");
    assert!((height(&w, crate_) - 40.5).abs() < 0.01);
    w.body_mut(crate_).unwrap().gentle = true;
    w.wake(crate_);
    run(&mut w, 10);
    assert!(height(&w, crate_) < 40.0, "взятое в руки не отстаёт от мёда");
}

#[test]
fn glued_ships_fly_as_one() {
    // два корабля в пустоте, между ними мёд: толкнули один — летят оба, и общий импульс ровно тот, что дали
    let mut w = new_world();
    w.set_gravity(0.0);
    let mut hull = brick([4, 2, 4], PINE);
    hull.extend([([1, -1, 1], HONEY), ([2, -1, 1], HONEY), ([1, -1, 2], HONEY), ([2, -1, 2], HONEY)]);
    let up = body(&mut w, &hull, at(0.0, 401.0, 0.0), Quat::IDENTITY);
    let down = body(&mut w, &brick([4, 1, 4], PINE), at(0.0, 399.0, 0.0), Quat::IDENTITY);
    run(&mut w, 2);
    for _ in 0..40 {
        let body = w.body_mut(up).unwrap();
        let middle = body.center_in_world();
        body.push([0.0, 60_000.0, 0.0], middle);
        run(&mut w, 1);
    }
    let (a, b) = (w.body(up).unwrap(), w.body(down).unwrap());
    let (kg_a, kg_b) = (20_000.0f32, 8_000.0);
    let total = kg_a * a.velocity[1] + kg_b * b.velocity[1];
    println!("скорости {:.3} и {:.3}, импульс {total} из 120000", a.velocity[1], b.velocity[1]);
    assert!((a.velocity[1] - b.velocity[1]).abs() < 1e-3, "корабли разошлись");
    assert!((total / 120_000.0 - 1.0).abs() < 1e-3);
}

#[test]
fn removed_honey_drops_the_sleeper() {
    let mut w = honey_in_the_air();
    let b = body(&mut w, &brick([1, 1, 1], STONE), at(0.0, 39.0, 0.0), Quat::IDENTITY);
    run(&mut w, 100);
    assert!(w.body(b).unwrap().asleep());
    build(&mut w, [([0, 40, 0], AIR)]);
    run(&mut w, 100);
    assert!(height(&w, b) < 1.0, "мёд сломали, а груз висит на {}", height(&w, b));
}

#[test]
fn a_ship_dragged_over_honey_feels_it() {
    // по камню тело тормозит только трение веса, по мёду — ещё и сила мёда
    let slide = |state: u32| {
        let mut w = new_world();
        floor(&mut w, [0, 0], 3, state);
        let top = if state == HONEY { -0.0625 } else { 0.0 };
        let b = body(&mut w, &brick([2, 1, 2], STONE), at(0.0, top, 0.0), Quat::IDENTITY);
        run(&mut w, 2);
        w.body_mut(b).unwrap().velocity = [10.0, 0.0, 0.0];
        let from = center(&w, b)[0];
        run(&mut w, 100);
        center(&w, b)[0] - from
    };
    let (stone, honey) = (slide(STONE), slide(HONEY));
    // v²/2μg и v²/2μ(g + F/m); мёд держит всеми четырьмя блоками
    let want = 100.0 / (2.0 * 0.7 * (10.0 + 4.0 * HOLD as f64 / 4000.0));
    println!("по камню {stone:.2}, по мёду {honey:.2} из {want:.2}");
    assert!((stone - 100.0 / 14.0).abs() < 0.2 && (honey - want).abs() < 0.25);
}
