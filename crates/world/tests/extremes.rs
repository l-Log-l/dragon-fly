//! Числа, которых не бывает: чужой мод может прислать любые. Мир обязан выдержать их и дальше считать верно.

mod common;
use common::*;
use kernel::check::{in_parallel, Random};
use kernel::rot::{Quat, ROT};
use world::body::{Kind, FASTEST};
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
                        joint.drives[axis] = Some(if r.next() % 2 == 0 {
                            Drive::Speed { speed: wild(&mut r), most }
                        } else {
                            Drive::Spring { to: wild(&mut r), stiffness, damping, most }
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
