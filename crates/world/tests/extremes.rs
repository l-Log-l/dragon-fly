//! Числа, которых не бывает: чужой мод может прислать любые. Мир обязан выдержать их и дальше считать верно.

mod common;
use common::*;
use kernel::check::{in_parallel, Random};
use kernel::fixed::inside_world;
use kernel::rot::{Pose, Quat, ROT};
use kernel::shape::Shape;
use world::body::{Kind, EDGE, FASTEST};
use world::cord::{Cord, Hook, Reel};
use world::joint::{Axis, Drive, End, Joint};
use world::math::tamed;
use world::medium::{Air, Liquid};
use world::World;

/// Число любой величины: от обычных до самых больших, какие есть.
fn wild(r: &mut Random) -> f32 {
    match r.next() % 6 {
        0 => 0.0,
        1 => r.signed() as f32,
        2 => r.signed() as f32 * 1e4,
        3 => r.signed() as f32 * 1e19,
        4 => [f32::MAX, f32::MIN, f32::MIN_POSITIVE, -f32::MIN_POSITIVE][(r.next() % 4) as usize],
        _ => 10f32.powf(r.signed() as f32 * 38.0),
    }
}

fn wild3(r: &mut Random) -> [f32; 3] {
    [wild(r), wild(r), wild(r)]
}

/// Что должно быть верно всегда, какие бы числа ни пришли.
fn sane(w: &World, what: &str) {
    for (id, body) in w.bodies() {
        let numbers = body.velocity.iter().chain(&body.spin);
        assert!(numbers.clone().all(|c| c.is_finite()), "{what}: у тела {id:x} скорость {:?}, вращение {:?}", body.velocity, body.spin);
        let speed = body.velocity.iter().map(|c| c * c).sum::<f32>().sqrt();
        assert!(speed <= FASTEST * 1.001, "{what}: скорость {speed}");
        let q = body.pose().rot;
        let square: f64 = [q.x, q.y, q.z, q.w].iter().map(|&c| (c as f64 / (1u64 << ROT) as f64).powi(2)).sum();
        assert!((square - 1.0).abs() < 1e-6, "{what}: поворот длины {square}");
        assert!(body.pose().at.iter().all(|c| c.unsigned_abs() < 1 << 50), "{what}: тело унесло в {:?}", body.pose().at);
    }
}

/// Любые скорости, силы, моторы, пружины и поверхности не ломают мир, а после них он снова считает как обычно.
#[test]
fn absurd_numbers_do_not_break_the_world() {
    in_parallel(48, |round| {
        let mut r = Random::new(4000 + round as u64);
        let mut w = new_world();
        if round % 3 == 0 {
            lake(&mut w, [0, 0], 3, 1);
        } else {
            floor(&mut w, [0, 0], 3, STONE);
        }
        let ids: Vec<_> = (0..6)
            .map(|i| {
                let size = [1 + (r.next() % 3) as i32, 1 + (r.next() % 2) as i32, 1 + (r.next() % 3) as i32];
                let state = [STONE, WOOL, SLAB, SLIME, ICE][(r.next() % 5) as usize];
                body(&mut w, &brick(size, state), at(i as f64 * 3.5 - 9.0, 1.5, r.signed() * 4.0), Quat::IDENTITY)
            })
            .collect();
        let joints: Vec<_> = (0..3)
            .filter_map(|i| {
                let end = |body, x: f64| End { body: Some(body), point: at(x, 0.5, 0.5), turn: Quat::IDENTITY };
                let axes = [0; 6].map(|_| [Axis::Locked, Axis::Free, Axis::Range { low: wild(&mut r).min(0.0), high: wild(&mut r).max(0.0) }][(r.next() % 3) as usize]);
                w.add_joint(Joint::new(end(ids[i * 2], 2.0), end(ids[i * 2 + 1], -1.5), axes))
            })
            .collect();
        for tick in 0..24 {
            let id = ids[(r.next() % 6) as usize];
            let point = at(r.signed() * 9.0, r.signed() * 3.0, r.signed() * 9.0);
            match r.next() % 9 {
                0 => w.body_mut(id).unwrap().velocity = wild3(&mut r),
                1 => w.body_mut(id).unwrap().spin = wild3(&mut r),
                2 => w.body_mut(id).unwrap().strike(wild3(&mut r), point),
                3 => w.body_mut(id).unwrap().push(wild3(&mut r), point),
                4 => w.body_mut(id).unwrap().twist(wild3(&mut r)),
                5 => w.body_mut(id).unwrap().gravity = wild(&mut r),
                6 => _ = w.tread(id, point, wild3(&mut r), wild3(&mut r), wild(&mut r).abs()),
                7 => w.set_gravity(wild(&mut r)),
                _ => {
                    let (stiffness, damping, most) = (wild(&mut r).abs(), wild(&mut r).abs(), wild(&mut r).abs());
                    if let Some(joint) = w.joint_mut(joints[(r.next() % 3) as usize]) {
                        let axis = (r.next() % 6) as usize;
                        let (to, speed, weights) = (wild(&mut r), wild(&mut r), -most);
                        joint.drives[axis] = Some(match r.next() % 6 {
                            0 => Drive::Speed { speed, most },
                            1 => Drive::Speed { speed, most: weights },
                            2 => Drive::Spring { to, stiffness, damping, most },
                            3 => Drive::Reach { to, speed: speed.abs(), most },
                            4 => Drive::Reach { to, speed: speed.abs(), most: weights },
                            _ => Drive::Swing { to, hertz: stiffness, damping, most: weights },
                        });
                    }
                }
            }
            w.step(TICK);
            sane(&w, &format!("раунд {round}, тик {tick}"));
            for joint in joints.iter().filter_map(|&id| w.joint(id)) {
                assert!(joint.force.iter().chain(&joint.torque).all(|c| c.is_finite()), "раунд {round}, тик {tick}: сила шарнира {:?}", joint.force);
            }
        }

        // безумие кончилось: те же тела снова живут по обычным законам, ящики ложатся как всегда
        w.set_gravity(9.81);
        for &joint in &joints {
            w.remove_joint(joint);
        }
        for &id in &ids {
            let body = w.body_mut(id).unwrap();
            (body.velocity, body.spin, body.gravity) = ([0.0; 3], [0.0; 3], 1.0);
        }
        // касания, при которых всё случилось, ещё помнятся: и они не должны тянуть за собой прошлое
        for _ in 0..20 {
            w.step(TICK);
            sane(&w, &format!("раунд {round}, сразу после"));
        }
        assert_eq!((w.stats().tally.broken, w.stats().tally.unsolved), (0, 0), "раунд {round}, сразу после");
        for (i, &id) in ids.iter().enumerate() {
            let body = w.body_mut(id).unwrap();
            (body.velocity, body.spin) = ([0.0; 3], [0.0; 3]);
            let pose = body.pose();
            body.place(kernel::rot::Pose { at: at(i as f64 * 6.0 - 15.0, 4.5, 20.0), rot: if round % 2 == 0 { Quat::IDENTITY } else { pose.rot } });
        }
        if round % 3 != 0 {
            for _ in 0..160 {
                w.step(TICK);
                sane(&w, &format!("раунд {round}, потом"));
            }
            assert_eq!((w.stats().tally.broken, w.stats().tally.unsolved), (0, 0), "раунд {round}");
            for &id in &ids {
                let body = w.body(id).unwrap();
                let (y, speed) = (body.center_in_world()[1] as f64 / 4294967296.0, body.velocity.iter().map(|c| c * c).sum::<f32>().sqrt());
                // лёд за это время мог и не остановиться
                assert!((0.1..3.0).contains(&y) && speed < 2.0, "раунд {round}: тело на высоте {y}, скорость {speed}");
            }
        }
    });
}

/// Верёвки с любыми длинами, лебёдками и концами, которые прыгают через полмира.
#[test]
fn absurd_cords_do_not_break_the_world() {
    in_parallel(48, |round| {
        let mut r = Random::new(8000 + round as u64);
        let mut w = new_world();
        floor(&mut w, [0, 0], 3, STONE);
        build(&mut w, (0..10).map(|y| ([4, y, 0], STONE)));
        let ids: Vec<_> = (0..4)
            .map(|i| body(&mut w, &brick([1 + (r.next() % 3) as i32, 1, 2], [STONE, WOOL, PINE][(r.next() % 3) as usize]), at(i as f64 * 4.0 - 8.0, 2.0, r.signed() * 4.0), Quat::IDENTITY))
            .collect();
        let hook = |r: &mut Random| {
            let far = [6.0, 30.0, 1e4, 2e7][(r.next() % 4) as usize];
            let body = (r.next() % 3 > 0).then(|| ids[(r.next() % 4) as usize]);
            let place = if body.is_some() { at(r.signed() * 2.0, r.signed() * 2.0, r.signed() * 2.0) } else { at(r.signed() * far, r.signed() * 12.0, r.signed() * far) };
            Hook { body, point: place, cell: (r.next() % 2 == 0).then_some([0; 3]) }
        };
        let mut cords = Vec::new();
        for _ in 0..5 {
            let mut cord = Cord::new([hook(&mut r), hook(&mut r)], wild(&mut r).abs());
            (cord.firmness, cord.strength) = (wild(&mut r).abs(), if r.next() % 2 == 0 { f32::INFINITY } else { wild(&mut r).abs() });
            cord.reel = Reel { speed: wild(&mut r), most: wild(&mut r).abs(), range: [wild(&mut r).abs(), wild(&mut r).abs()] };
            // невозможную мир не берёт
            cords.extend(w.add_cord(cord));
        }
        for tick in 0..40 {
            if let Some(&id) = cords.get((r.next() % 5) as usize) {
                match r.next() % 3 {
                    0 => _ = w.hook(id, (r.next() % 2) as usize, hook(&mut r)),
                    1 => _ = w.reel(id, Reel { speed: wild(&mut r), most: wild(&mut r).abs(), range: [wild(&mut r).abs(), wild(&mut r).abs()] }),
                    _ => _ = w.pay(id, wild(&mut r).abs()),
                }
            }
            w.step(TICK);
            sane(&w, &format!("раунд {round}, тик {tick}"));
            for (_, cord) in w.cords() {
                assert!([cord.rest, cord.length, cord.tension, cord.strain].iter().all(|c| c.is_finite()), "раунд {round}, тик {tick}: {cord:?}");
            }
        }
        cords.iter().for_each(|&id| _ = w.remove_cord(id));
        for &id in &ids {
            let body = w.body_mut(id).unwrap();
            (body.velocity, body.spin) = ([0.0; 3], [0.0; 3]);
        }
        for _ in 0..20 {
            w.step(TICK);
            sane(&w, &format!("раунд {round}, без верёвок"));
        }
        assert_eq!((w.stats().tally.broken, w.stats().tally.unsolved), (0, 0), "раунд {round}, без верёвок");
    });
}

/// Существ с любой скоростью, силой и массой, где угодно, мир терпит, а без них снова считает как обычно.
#[test]
fn absurd_beings_do_not_break_the_world() {
    in_parallel(48, |round| {
        let mut r = Random::new(9000 + round as u64);
        let mut w = new_world();
        floor(&mut w, [0, 0], 3, STONE);
        let ids: Vec<_> = (0..4)
            .map(|i| body(&mut w, &brick([1 + (r.next() % 3) as i32, 1, 2], [STONE, WOOL, PINE][(r.next() % 3) as usize]), at(i as f64 * 4.0 - 8.0, 2.0, r.signed() * 4.0), Quat::IDENTITY))
            .collect();
        let slim = w.blocks_mut().add_shape(Shape::from_boxes(&[[60, 0, 60, 196, 256, 196]]).unwrap());
        let beings: Vec<_> = (0..4).map(|_| w.add_body(Kind::Being, Pose { at: at(r.signed() * 6.0, 0.0, r.signed() * 6.0), rot: Quat::IDENTITY })).collect();
        for tick in 0..40 {
            let id = beings[(r.next() % 4) as usize];
            if r.next() % 3 == 0 {
                // бывает и без веса, и тяжелее горы, и пустое
                let tall = (r.next() % 4) as i32;
                let cells: Vec<_> = (0..tall).map(|y| ([0, y, 0], slim, (r.next() >> (r.next() % 64)) as i64)).collect();
                assert!(w.embody(id, &cells));
            }
            let far = [6.0, 30.0, 1e4, 2e5][(r.next() % 4) as usize];
            let from = Pose { at: at(r.signed() * far, r.signed() * 4.0, r.signed() * far), rot: turned([r.signed() as f32, 1.0, r.signed() as f32], r.signed() as f32 * 180.0) };
            let rides = [None, Some(ids[(r.next() % 4) as usize]), Some(u64::MAX / 2)][(r.next() % 3) as usize];
            assert!(w.lead(id, from, [wild3(&mut r), wild3(&mut r)], [wild3(&mut r), wild3(&mut r)], rides));
            w.step(TICK);
            sane(&w, &format!("раунд {round}, тик {tick}"));
            for id in &beings {
                let being = &w.body(*id).unwrap().being;
                assert!(being.load.iter().chain(&being.strayed).all(|c| c.is_finite()), "раунд {round}, тик {tick}: {being:?}");
            }
        }
        beings.iter().for_each(|&id| _ = w.remove_body(id));
        for &id in &ids {
            let body = w.body_mut(id).unwrap();
            (body.velocity, body.spin) = ([0.0; 3], [0.0; 3]);
        }
        for _ in 0..20 {
            w.step(TICK);
            sane(&w, &format!("раунд {round}, без существ"));
        }
        assert_eq!((w.stats().tally.broken, w.stats().tally.unsolved), (0, 0), "раунд {round}, без существ");
    });
}

/// Среда с любыми числами: плотности, вязкость, ветер.
#[test]
fn absurd_media_do_not_break_the_world() {
    in_parallel(24, |round| {
        let mut r = Random::new(8000 + round as u64);
        let mut w = new_world();
        lake(&mut w, [0, 0], 2, 1);
        let boat = brick([3, 1, 5], PINE).into_iter().chain((0..5).map(|z| ([0, 1, z], PINE)));
        let id = body(&mut w, &boat.collect::<Vec<_>>(), at(-1.5, -0.5, -2.5), Quat::IDENTITY);
        for tick in 0..20 {
            w.set_liquid(1, Liquid { density: wild(&mut r).abs(), drag: wild(&mut r).abs(), flow: wild(&mut r), calm: wild(&mut r).abs() });
            w.set_air(Air { density: wild(&mut r).abs(), drag: wild(&mut r).abs(), sea: wild(&mut r), thinning: wild(&mut r).abs(), wind: wild3(&mut r) });
            w.wake(id);
            w.step(TICK);
            sane(&w, &format!("раунд {round}, тик {tick}"));
        }
    });
}

/// Тело, которое ведёт игра, может получить любую скорость; стоящее рядом это переживает.
#[test]
fn a_driven_body_may_be_absurdly_fast() {
    let mut r = Random::new(5);
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, STONE);
    let press = body(&mut w, &brick([3, 1, 3], STONE), at(0.0, 3.0, 0.0), Quat::IDENTITY);
    w.body_mut(press).unwrap().kind = Kind::Driven;
    body(&mut w, &brick([1, 1, 1], WOOL), at(1.0, 1.5, 1.0), Quat::IDENTITY);
    for tick in 0..40 {
        let press = w.body_mut(press).unwrap();
        (press.velocity, press.spin) = (wild3(&mut r), wild3(&mut r));
        w.step(TICK);
        sane(&w, &format!("тик {tick}"));
    }
}

/// Координаты не бесконечны: у их края тело упирается, а не выходит туда, где счёт уже ничего не значит. Назад оно уходит
/// свободно, и снимок такого мира читается.
#[test]
fn a_body_stops_at_the_edge_of_coordinates() {
    let edge = EDGE as f64 / 4294967296.0;
    for axis in 0..3 {
        for side in [-1.0, 1.0] {
            let mut w = new_world();
            w.set_gravity(0.0);
            // выше рельефа: здесь тело никто не ждёт
            let mut from = [100.0, 1000.0, 100.0];
            from[axis] = side * (edge - 60.0);
            let mut speed = [0.0f32; 3];
            speed[axis] = side as f32 * FASTEST;
            let id = body(&mut w, &brick([9, 2, 5], STONE), at(from[0], from[1], from[2]), turned([0.3, 0.5, 0.1], 40.0));
            let body = w.body_mut(id).unwrap();
            (body.velocity, body.spin) = (speed, [0.0, 2.0, 0.0]);
            for tick in 0..12 {
                w.step(TICK);
                let body = w.body(id).unwrap();
                assert!(inside_world(body.pose().at) && body.center_in_world()[axis].abs() <= EDGE, "ось {axis}, тик {tick}: {:?}", body.pose());
            }
            let body = w.body(id).unwrap();
            assert_eq!((body.center_in_world()[axis].abs(), body.velocity[axis]), (EDGE, 0.0), "ось {axis}, сторона {side}");
            let data = w.save();
            let mut copy = World::load(&data, 1).unwrap();
            copy.body_mut(id).unwrap().velocity[axis] = -side as f32 * 100.0;
            copy.step(TICK);
            let back = EDGE - copy.body(id).unwrap().center_in_world()[axis].abs();
            assert!((back as f64 / 4294967296.0 - 5.0).abs() < 0.1, "ось {axis}, сторона {side}: отошло на {back}");
        }
    }
}

/// Предел длины: короткий вектор не меняется вовсе, длинный сохраняет направление.
#[test]
fn a_tamed_vector_keeps_its_direction() {
    let mut r = Random::new(6);
    for _ in 0..20000 {
        let v = wild3(&mut r);
        let out = tamed(&v, 800.0);
        let size = |v: &[f32; 3]| v.iter().map(|&c| c as f64 * c as f64).sum::<f64>().sqrt();
        assert!(size(&out) <= 800.0 * 1.000001, "{v:?}");
        if size(&v) <= 799.99 {
            assert_eq!(v, out);
        } else if size(&v) < 1e18 && size(&v) > 800.01 {
            for i in 0..3 {
                assert!((v[i] as f64 / size(&v) - out[i] as f64 / size(&out)).abs() < 1e-6, "{v:?} → {out:?}");
            }
        }
    }
    let out = tamed(&[f32::NAN, 3.0, f32::INFINITY], 800.0);
    assert!(out[0] == 0.0 && out[1].abs() < 1e-9 && (out[2] - 800.0).abs() < 1e-3, "{out:?}");
}
