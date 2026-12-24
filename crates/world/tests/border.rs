//! Граница мира: наружу не пускает, обратно впускает и сама никого не толкает.

mod common;
use common::*;
use kernel::check::{in_parallel, Random};
use kernel::contact::Fence;
use kernel::fixed::{from_block, BLOCK};
use kernel::rot::Quat;
use world::group::Material;
use world::slots::{Id, WALL};
use world::World;

/// Квадрат на любой высоте, как в игре.
fn fence(low: [i32; 2], high: [i32; 2]) -> Fence {
    Fence { low: [low[0], i32::MIN, low[1]], high: [high[0], i32::MAX, high[1]] }
}

/// Небо без тяжести, огороженное с четырёх сторон.
fn sky(low: [i32; 2], high: [i32; 2]) -> World {
    let mut w = new_world();
    floor(&mut w, [0, 0], 5, AIR);
    w.set_gravity(0.0);
    w.set_fence(0, fence(low, high));
    w
}

fn thrown(w: &mut World, cells: &[([i32; 3], u32)], from: [f64; 3], velocity: [f32; 3]) -> Id {
    let ship = body(w, cells, at(from[0], from[1], from[2]), Quat::IDENTITY);
    w.body_mut(ship).unwrap().velocity = velocity;
    ship
}

/// Крайние точки тела из целых блоков: от самой дальней назад до самой дальней вперёд, по каждой оси.
fn ends(w: &World, ship: Id, cells: &[([i32; 3], u32)]) -> [[f64; 2]; 3] {
    let frame = w.body(ship).unwrap().pose().frame();
    let mut out = [[f64::MAX, f64::MIN]; 3];
    for (cell, _) in cells {
        for corner in 0..8 {
            let p = frame.point([0, 1, 2].map(|i| from_block(cell[i] + (corner >> i & 1))));
            for i in 0..3 {
                let c = p[i] as f64 / BLOCK as f64;
                out[i] = [out[i][0].min(c), out[i][1].max(c)];
            }
        }
    }
    out
}

#[test]
fn a_ship_stops_at_the_border_and_slides_along_it() {
    let cells = brick([5, 2, 3], STONE);
    // выше мира стена та же: у неё нет верха
    for (speed, height) in [(3.0f32, 20.0), (20.0, 20.0), (120.0, 20.0), (700.0, 20.0), (20.0, 900.0), (20.0, -900.0)] {
        let mut w = sky([-40, -40], [30, 40]);
        let ship = thrown(&mut w, &cells, [10.0, height, -20.0], [speed, 0.0, 4.0]);
        for _ in 0..140 {
            run(&mut w, 1);
            assert!(ends(&w, ship, &cells)[0][1] < 30.001, "{speed} блоков/с: вышел на {}", ends(&w, ship, &cells)[0][1] - 30.0);
        }
        let v = w.body(ship).unwrap().velocity;
        assert!(v[0].abs() < 1e-3 && v[1].abs() < 1e-3 && (v[2] - 4.0).abs() < 1e-3, "{speed} блоков/с: летит {v:?}");
        assert!((ends(&w, ship, &cells)[0][1] - 30.0).abs() < 0.002, "{speed} блоков/с: стоит у {}", ends(&w, ship, &cells)[0][1]);
    }
}

/// То, что не пружинит, у стены и остаётся: сила удара не должна тянуться дальше самого удара.
#[test]
fn a_square_hit_does_not_throw_back() {
    for speed in 1..=200 {
        let mut w = sky([-40, -40], [30, 40]);
        let ship = thrown(&mut w, &brick([5, 2, 3], STONE), [22.0, 20.0, -20.0], [speed as f32, 0.0, 0.0]);
        run(&mut w, (3.0 / speed as f32 / TICK) as usize + 5);
        let away = w.body(ship).unwrap().velocity[0];
        assert!(away.abs() < 2e-3, "удар {speed} блоков/с: отходит со скоростью {away}");
    }
}

#[test]
fn nothing_gets_out_however_it_turns() {
    let worst = std::sync::Mutex::new(f64::MIN);
    in_parallel(48, |round| {
        let mut r = Random::new(300 + round as u64);
        let mut w = sky([-20, -14], [16, 22]);
        let cells = brick([[9, 1, 1], [6, 2, 5], [1, 7, 2], [3, 3, 3]][round % 4], [STONE, WOOL, IRON][round % 3]);
        let rot = turned([r.signed() as f32, r.signed() as f32, r.signed() as f32 + 0.1], r.signed() as f32 * 170.0);
        let ship = body(&mut w, &cells, at(-3.0, 30.0, 3.0), rot);
        let mut energy = f64::MAX;
        for tick in 0..300 {
            if tick % 60 == 0 {
                let mut toss = |most: f64| [r.signed(), r.signed(), r.signed()].map(|c| (c * most) as f32);
                let body = w.body_mut(ship).unwrap();
                (body.velocity, body.spin) = (toss(60.0), toss(9.0));
                body.velocity[1] = 0.0;
                energy = w.energy();
            }
            run(&mut w, 1);
            let [x, _, z] = ends(&w, ship, &cells);
            let out = (-20.0 - x[0]).max(x[1] - 16.0).max(-14.0 - z[0]).max(z[1] - 22.0);
            assert!(out < 0.02, "раунд {round}, тик {tick}: вышел на {out}");
            let mut worst = worst.lock().unwrap();
            *worst = worst.max(out);
            drop(worst);
            let now = w.energy();
            // в подшаг удара тело ещё поворачивается по прежнему пути, а момент импульса у него уже новый: отсюда тысячная доля
            assert!(now <= energy * 1.001 + 1.0, "раунд {round}, тик {tick}: энергии прибавилось, {energy} → {now}");
            energy = now;
        }
    });
    eprintln!("дальше всего за стеной: {:.5}", worst.into_inner().unwrap());
}

#[test]
fn whoever_the_border_has_passed_is_free_and_may_return() {
    let cells = brick([3, 3, 3], STONE);
    let mut w = sky([-30, -30], [30, 30]);
    let ship = thrown(&mut w, &cells, [20.0, 20.0, 0.0], [10.0, 0.0, 0.0]);
    run(&mut w, 40);
    let place = center(&w, ship);
    assert!((place[0] - 28.5).abs() < 0.002);

    // граница ушла внутрь корабля: он стоит, где стоял
    w.set_fence(0, fence([-30, -30], [28, 30]));
    run(&mut w, 40);
    assert_eq!(center(&w, ship), place, "граница толкнула корабль");

    // наружу — свободно, обратно — тоже
    let push = |w: &mut World, speed: f32| w.body_mut(ship).unwrap().velocity = [speed, 0.0, 0.0];
    push(&mut w, 4.0);
    run(&mut w, 40);
    assert!((center(&w, ship)[0] - place[0] - 8.0).abs() < 1e-3, "снаружи что-то держит: {:?}", center(&w, ship));
    push(&mut w, -4.0);
    run(&mut w, 80);
    assert!((center(&w, ship)[0] - place[0] + 8.0).abs() < 1e-3, "внутрь не пускает: {:?}", center(&w, ship));

    // а теперь он внутри, и второй раз его не выпустят
    push(&mut w, 4.0);
    run(&mut w, 80);
    assert!((center(&w, ship)[0] - 26.5).abs() < 0.002, "ушёл: {:?}", center(&w, ship));
}

#[test]
fn beyond_the_border_only_the_edge_of_the_world_holds() {
    let cells = brick([2, 2, 2], STONE);
    let mut w = sky([-10, -10], [10, 10]);
    w.set_fence(1, fence([-40, -40], [40, 40]));
    // мимо угла, вдоль продолжения стены: там её уже нет
    let past = thrown(&mut w, &cells, [-30.0, 20.0, 10.0], [20.0, 0.0, 0.0]);
    let along = thrown(&mut w, &cells, [9.0, 40.0, 12.0], [0.0, 0.0, 6.0]);
    run(&mut w, 50);
    assert_eq!(w.body(past).unwrap().velocity, [20.0, 0.0, 0.0]);
    assert_eq!(w.body(along).unwrap().velocity, [0.0, 0.0, 6.0]);
    run(&mut w, 250);
    assert!((ends(&w, past, &cells)[0][1] - 40.0).abs() < 0.002, "край мира не удержал: {:?}", center(&w, past));
    assert!((ends(&w, along, &cells)[2][1] - 40.0).abs() < 0.002, "край мира не удержал: {:?}", center(&w, along));
}

#[test]
fn sleepers_wake_when_the_border_moves() {
    let cells = brick([2, 2, 2], STONE);
    let mut w = new_world();
    floor(&mut w, [0, 0], 5, STONE);
    w.set_fence(0, fence([-40, -40], [30, 40]));
    let near = body(&mut w, &cells, at(28.0, 0.0, 0.0), Quat::IDENTITY);
    let far = body(&mut w, &cells, at(0.0, 0.0, 0.0), Quat::IDENTITY);
    run(&mut w, 30);
    let asleep = |w: &World| [near, far].map(|id| w.body(id).unwrap().asleep());
    assert_eq!(asleep(&w), [true, true]);
    w.set_fence(0, fence([-40, -40], [30, 40]));
    assert_eq!(asleep(&w), [true, true], "граница та же");
    w.set_fence(0, fence([-40, -40], [31, 40]));
    assert_eq!(asleep(&w), [false, true]);
    run(&mut w, 30);
    assert_eq!(asleep(&w), [true, true]);
}

/// Лестница у гладкой стены: пол с трением `μ` держит её, пока `ctg θ ≤ 2μ + h/L`.
#[test]
fn a_ladder_leans_on_the_border_as_the_law_says() {
    let (long, thick, grip) = (8.0f64, 0.5f64, 0.7f64);
    let least = (1.0 / (2.0 * grip + thick / long)).atan().to_degrees();
    for (off, stands) in [(2.0, true), (12.0, true), (-2.0, false)] {
        let mut w = new_world();
        floor(&mut w, [0, 0], 4, STONE);
        w.set_fence(0, fence([-40, -40], [30, 40]));
        let angle = (least + off).to_radians();
        let ladder = body(&mut w, &brick([8, 1, 1], SLAB), at(30.0 - long * angle.cos(), 0.0, 0.0), turned([0.0, 0.0, 1.0], angle.to_degrees() as f32));
        let top = height(&w, ladder);
        run(&mut w, 100);
        assert_eq!((height(&w, ladder) - top).abs() < 0.01, stands, "под углом {:.1}°, предел {least:.1}°: высота {top:.3} → {:.3}", least + off, height(&w, ladder));
    }
}

/// О границу разбиваются так же, как о скалу, а блоки за ней целы.
#[test]
fn the_border_breaks_a_ship_as_a_rock_would() {
    let nose = |state: u32| (0..5).flat_map(move |y| (0..4).map(move |z| ([3, y, z], state)));
    let cells: Vec<_> = brick([3, 5, 4], STONE).into_iter().chain(nose(GLASS)).collect();
    for speed in [4.0f32, 9.0, 40.0] {
        let crash = |rock: bool| {
            let mut w = if rock { sky([-40, -40], [40, 40]) } else { sky([-40, -40], [20, 40]) };
            let wall = (56..80).flat_map(|y| (-8..12).map(move |z| ([20, y, z], if rock { STONE } else { GLASS })));
            build(&mut w, wall);
            let ship = thrown(&mut w, &cells, [5.0, 64.0, 0.0], [speed, 0.0, 0.0]);
            let before = w.energy();
            let (mut smashed, mut hits) = (Vec::new(), 0);
            for _ in 0..100 {
                run(&mut w, 1);
                hits += w.hits().len();
                assert!(w.hits().iter().all(|h| h.a == ship && h.b == if rock { None } else { Some(WALL) }));
                for s in w.smashed() {
                    assert_eq!((s.body, s.by), (Some(ship), if rock { None } else { Some(WALL) }));
                    smashed.push(s.block);
                }
            }
            smashed.sort();
            assert!(hits > 0);
            (smashed, ((before - w.energy()) / 1000.0).round())
        };
        let (at_border, at_rock) = (crash(false), crash(true));
        assert_eq!(at_border, at_rock, "{speed} блоков/с");
        eprintln!("{speed} блоков/с: сломано {} из 20, ушло {} кДж", at_border.0.len(), at_border.1);
    }
}

/// У края мира всё то же самое, бит в бит.
#[test]
fn the_edge_of_the_world_is_as_exact_as_the_middle() {
    let cells = brick([6, 2, 3], STONE);
    let path = |shift: [i32; 3]| {
        let mut w = new_world();
        floor(&mut w, [shift[0] >> 4, shift[2] >> 4], 3, AIR);
        w.set_fence(1, fence([shift[0] - 30, shift[2] - 30], [shift[0] + 9, shift[2] + 30]));
        let ship = body(&mut w, &cells, far(at(0.3, 60.0, 1.0), shift), turned([0.3, 1.0, 0.2], 35.0));
        w.body_mut(ship).unwrap().velocity = [25.0, 0.0, 3.0];
        (0..80)
            .map(|_| {
                run(&mut w, 1);
                let body = w.body(ship).unwrap();
                (far(body.pose().at, shift.map(|c| -c)), body.velocity, body.spin)
            })
            .collect::<Vec<_>>()
    };
    let here = path([0; 3]);
    assert!(here.iter().any(|(_, _, spin)| spin != &[0.0; 3]), "удара не было");
    assert_eq!(here, path([29_999_984 - 16, 0, -29_999_968]));
}

/// Кто давит на границу изо всех сил, тик за тиком, — тот у неё и останется.
#[test]
fn nobody_squeezes_through_by_pushing() {
    let cells = brick([5, 1, 4], IRON);
    for bounce in [0.0f32, 0.1, 0.5] {
        for speed in [1.0f32, 6.0, 30.0, 200.0] {
            for turn in [0.0f32, 0.001, 0.3, 3.0] {
                let mut w = sky([-40, -40], [30, 40]);
                w.set_breaks(false);
                w.set_material(0, Material { bounce, ..Material::default() });
                let ship = body(&mut w, &cells, at(20.0, 20.0, -20.0), turned([0.0, 1.0, 0.0], turn));
                for tick in 0..200 {
                    let body = w.body_mut(ship).unwrap();
                    (body.velocity, body.spin) = ([speed, 0.0, 1.0], [0.0; 3]);
                    run(&mut w, 1);
                    let out = ends(&w, ship, &cells)[0][1] - 30.0;
                    assert!(out < 0.001, "отскок {bounce}, {speed} блоков/с, поворот {turn}°, тик {tick}: вышел на {out}");
                }
            }
        }
    }
}
