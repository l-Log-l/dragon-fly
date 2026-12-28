//! Касания сверяются с точной проверкой пересечения коробок (15 разделяющих осей), написанной отдельно и дробными числами.

use super::*;
use crate::check::{in_parallel, Random};
use crate::fixed::add;
use crate::rot::{tests::random_rotation, Pose, Quat};
use crate::section::tests::{blocks, FENCE, HONEY, RESIN, SLAB, STAIRS, STONE};
use crate::volume::tests::body;

pub(super) type Cells = Vec<([i32; 3], u32)>;

pub(super) fn brick(from: [i32; 3], to: [i32; 3], state: u32) -> Cells {
    let mut cells = Vec::new();
    for x in from[0]..to[0] {
        for y in from[1]..to[1] {
            for z in from[2]..to[2] {
                cells.push(([x, y, z], state));
            }
        }
    }
    cells
}

pub(super) fn ready(cells: &Cells, b: &Blocks) -> Volume {
    let mut v = body(cells, b);
    for i in 0..v.len() {
        v.prepare(i, b);
    }
    v
}

pub(super) fn at(x: f64, y: f64, z: f64) -> Point {
    [x, y, z].map(|c| (c * BLOCK as f64).round() as i64)
}

pub(super) fn pose(p: Point, rot: Quat) -> Frame {
    Pose { at: p, rot }.frame()
}

fn yaw(angle: f64) -> Quat {
    turned([0.0, angle, 0.0])
}

pub(super) fn turned(angle: [f64; 3]) -> Quat {
    Quat::turn(angle.map(|c| (c / 2.0 * ROT_ONE as f64) as i32))
}

fn touches(a: &Volume, b: &Volume, place: &Relative, blocks: &Blocks, known: &[Known]) -> Vec<Touch> {
    let mut out = Vec::new();
    find(a, b, place, blocks, &Limits::default(), known, &mut Scratch::default(), &mut out);
    out
}

pub(super) fn remembered(list: &[Touch]) -> Vec<Known> {
    let mut known: Vec<Known> = list.iter().map(|t| (t.name, t.plane)).collect();
    known.sort();
    known
}

fn float(v: i64) -> f64 {
    v as f64 / BLOCK as f64
}

/// Держат ли тело две стенки, стоящие друг против друга.
fn squeezed(list: &[Touch]) -> bool {
    let near = || list.iter().filter(|t| t.gap < SKIN);
    near().any(|a| near().any(|b| a.along(b) < -FACING))
}

fn is_up(t: &Touch) -> bool {
    t.normal[1] > ROT_ONE - 2000
}

// ---- точная проверка ----

struct Solid {
    center: [f64; 3],
    half: [f64; 3],
    axes: [[f64; 3]; 3],
}

fn solids(cells: &Cells, b: &Blocks, frame: &Frame) -> Vec<Solid> {
    let m = frame.axes.m.map(|row| row.map(|c| c as f64 / ROT_ONE as f64));
    let axes = [0, 1, 2].map(|k| [m[0][k], m[1][k], m[2][k]]);
    let mut out = Vec::new();
    for (place, state) in cells {
        b.shape(b.state(*state).shape).for_each_box(|low, high| {
            let mut center = frame.at.map(float);
            let mut half = [0.0; 3];
            for k in 0..3 {
                half[k] = (high[k] - low[k]) as f64 / 512.0;
                let middle = place[k] as f64 + (high[k] + low[k]) as f64 / 512.0;
                for i in 0..3 {
                    center[i] += axes[k][i] * middle;
                }
            }
            out.push(Solid { center, half, axes });
        });
    }
    out
}

fn dot(a: [f64; 3], b: [f64; 3]) -> f64 {
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}

fn cross(a: [f64; 3], b: [f64; 3]) -> [f64; 3] {
    [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
}

/// Расстояние вдоль лучшей разделяющей оси; меньше нуля — глубина проникновения.
fn apart(a: &Solid, b: &Solid) -> f64 {
    let d = [a.center[0] - b.center[0], a.center[1] - b.center[1], a.center[2] - b.center[2]];
    if dot(d, d) > 12.0 {
        return 1.0;
    }
    let mut best = f64::MIN;
    let mut check = |axis: [f64; 3]| {
        let length = dot(axis, axis).sqrt();
        if length > 1e-6 {
            let mut gap = dot(d, axis).abs();
            for k in 0..3 {
                gap -= a.half[k] * dot(a.axes[k], axis).abs() + b.half[k] * dot(b.axes[k], axis).abs();
            }
            best = best.max(gap / length);
        }
    };
    for i in 0..3 {
        check(a.axes[i]);
        check(b.axes[i]);
        for j in 0..3 {
            check(cross(a.axes[i], b.axes[j]));
        }
    }
    best
}

/// Наибольшая глубина среди всех пар коробок (больше нуля — тела пересеклись).
fn depth(a: &[Solid], b: &[Solid]) -> f64 {
    let mut deepest = f64::MIN;
    for x in a {
        for y in b {
            deepest = deepest.max(-apart(x, y));
        }
    }
    deepest
}

// ---- покой ----

#[test]
fn cube_on_the_ground_stands_on_four_corners() {
    let b = blocks();
    let ground = ready(&brick([-8, -1, -8], [8, 0, 8], STONE), &b);
    let cube = ready(&brick([0, 0, 0], [1, 1, 1], STONE), &b);
    for angle in [0.0, 0.3, 0.785, 1.2] {
        for height in [0.0, 0.2, -0.005] {
            let found = touches(&cube, &ground, &Relative::still(&pose(at(0.3, height, 0.4), yaw(angle)), &Frame::WORLD), &b, &[]);
            assert_eq!(found.len(), 4, "угол {angle}, высота {height}: {found:?}");
            for t in &found {
                assert!(is_up(t) && (float(t.gap) - height).abs() < 1e-8);
                assert_eq!((t.block_a, t.block_b[1]), ([0, 0, 0], -1));
            }
        }
    }
}

#[test]
fn nine_hundred_blocks_stand_on_four_corners_too() {
    let b = blocks();
    let ground = ready(&brick([-30, -1, -30], [30, 0, 30], STONE), &b);
    let plate = ready(&brick([-15, 0, -15], [15, 1, 15], STONE), &b);
    for angle in [0.0, 0.1, 0.785] {
        let found = touches(&plate, &ground, &Relative::still(&pose(at(0.21, 0.0, 0.37), yaw(angle)), &Frame::WORLD), &b, &[]);
        assert_eq!(found.len(), 4, "внутренних швов нет");
        assert!(found.iter().all(is_up));
    }
}

#[test]
fn crossed_beams_hold_on_their_edges() {
    let b = blocks();
    let low = ready(&brick([-3, 0, 0], [4, 1, 1], STONE), &b);
    let high = ready(&brick([0, 0, -3], [1, 1, 4], STONE), &b);
    let found = touches(&high, &low, &Relative::still(&pose(at(0.0, 1.0, 0.0), Quat::IDENTITY), &Frame::WORLD), &b, &[]);
    assert_eq!(found.len(), 4, "углов в пятне нет, держат четыре скрещения рёбер: {found:?}");
    assert!(found.iter().all(is_up));
}

#[test]
fn long_beams_at_a_small_angle_do_not_fall_through() {
    let b = blocks();
    let beam = brick([-20, 0, 0], [20, 1, 1], STONE);
    let (low, high) = (ready(&beam, &b), ready(&beam, &b));
    for degrees in [30.0, 6.0, 4.0, 2.0, 0.5, 0.05, 0.004, 0.0f64] {
        let angle = degrees.to_radians();
        // вокруг середины балки
        let turn = yaw(angle);
        let shift = turn.matrix().apply(at(0.0, 0.0, 0.5));
        let place = add(at(0.0, 1.0, 0.5), [-shift[0], 0, -shift[2]]);
        let found = touches(&high, &low, &Relative::still(&pose(place, turn), &Frame::WORLD), &b, &[]);
        let up: Vec<_> = found.iter().filter(|t| is_up(t)).collect();
        // опора должна охватывать центр балки со всех сторон, иначе она опрокинется
        let anchor = Relative::still(&pose(place, turn), &Frame::WORLD).anchor;
        for direction in 0..16 {
            let (s, c) = (direction as f64 * std::f64::consts::PI / 8.0).sin_cos();
            let reach = up
                .iter()
                .map(|t| (float(t.point[0]) + anchor[0] as f64) * c + (float(t.point[2]) + anchor[2] as f64 - 0.5) * s)
                .fold(f64::MIN, f64::max);
            assert!(reach > 0.1, "{degrees}°: в сторону {direction} опоры нет, касаний {}", up.len());
        }
        assert!(found.iter().all(|t| is_up(t)), "{degrees}°: плоские тела держит только вертикаль");
    }
}

#[test]
fn body_as_wide_as_the_hole_goes_through() {
    let b = blocks();
    let mut cells = brick([-3, 0, -3], [4, 4, 4], STONE);
    cells.retain(|(p, _)| !(p[0] == 0 && p[2] == 0));
    let (wall, cube) = (ready(&cells, &b), ready(&brick([0, 0, 0], [1, 1, 1], STONE), &b));
    for step in 0..=60 {
        let height = 4.2 - step as f64 * 0.07;
        let found = touches(&cube, &wall, &Relative::still(&pose(at(0.0, height, 0.0), Quat::IDENTITY), &Frame::WORLD), &b, &[]);
        assert!(found.iter().all(|t| t.normal[1] == 0 && t.gap == 0), "на высоте {height} мешает край: {found:?}");
        assert_eq!(found.is_empty(), height > 4.0 - 0.0078, "стенки шахты держат с боков, высота {height}");
    }
    // чуть повёрнутый куб в проём уже не войдёт
    let found = touches(&cube, &wall, &Relative::still(&pose(at(-0.05, 4.0, 0.05), yaw(0.1)), &Frame::WORLD), &b, &[]);
    assert!(found.iter().filter(|t| is_up(t)).count() >= 4, "{found:?}");
}

#[test]
fn stacked_flush_blocks_hold_without_side_pushes() {
    let b = blocks();
    let one = brick([0, 0, 0], [3, 1, 2], STONE);
    let (low, high) = (ready(&one, &b), ready(&one, &b));
    let found = touches(&high, &low, &Relative::still(&pose(at(0.0, 1.0, 0.0), Quat::IDENTITY), &Frame::WORLD), &b, &[]);
    assert!(found.len() >= 4 && found.iter().all(|t| is_up(t) && t.gap == 0), "{found:?}");
    // рядом вровень: только в бок
    let found = touches(&high, &low, &Relative::still(&pose(at(3.0, 0.0, 0.0), Quat::IDENTITY), &Frame::WORLD), &b, &[]);
    assert!(found.len() >= 4 && found.iter().all(|t| t.normal == [ROT_ONE, 0, 0] && t.gap == 0), "{found:?}");
}

#[test]
fn fence_top_is_felt_across_an_empty_section() {
    let b = blocks();
    // забор под самой границей секции, над ним секции нет вовсе
    let fence = ready(&vec![([5, 15, 5], FENCE)], &b);
    let cube = ready(&brick([0, 0, 0], [1, 1, 1], STONE), &b);
    let found = touches(&cube, &fence, &Relative::still(&pose(at(5.1, 16.5, 4.9), Quat::IDENTITY), &Frame::WORLD), &b, &[]);
    assert!(found.len() >= 4 && found.iter().all(|t| is_up(t) && t.gap == 0), "{found:?}");
    assert!(found.iter().all(|t| t.block_b == [5, 15, 5]));
    // угол плиты на заборе: здесь спрашивают столбец пустой секции
    let plate = ready(&brick([0, 0, 0], [1, 1, 1], STONE), &b);
    let found = touches(&plate, &fence, &Relative::still(&pose(at(5.5, 16.5, 5.5), Quat::IDENTITY), &Frame::WORLD), &b, &[]);
    assert!(found.iter().any(|t| is_up(t) && t.block_b == [5, 15, 5]), "{found:?}");
    // сбоку от столба, выше его клетки
    let found = touches(&cube, &fence, &Relative::still(&pose(at(5.625, 16.1, 5.0), Quat::IDENTITY), &Frame::WORLD), &b, &[]);
    assert!(found.iter().any(|t| t.normal == [ROT_ONE, 0, 0] && t.gap == 0), "{found:?}");
    assert!(!found.iter().any(is_up), "{found:?}");
}

// ---- движение ----

#[test]
fn sliding_body_never_trips_over_seams() {
    let b = blocks();
    let ground = ready(&brick([-4, -2, -4], [36, 0, 12], STONE), &b);
    in_parallel(200, |round| {
        let mut r = Random::new(300 + round as u64);
        let mut cells = brick([0, 0, 0], [r.range(1, 5) as i32, 1, r.range(1, 5) as i32], STONE);
        cells.extend(brick([0, 1, 0], [1, 2, 1], STAIRS));
        let sled = ready(&cells, &b);
        // тяжёлое тело вдавлено глубже кожи и скользит, поворачиваясь: опора не должна теряться ни на одном шве
        let sink = [0.004, 0.03, 0.12][round % 3];
        let mut spot = [2.0 + r.signed(), 0.05, 3.0 + r.signed()];
        let mut angle = if r.chance(30) { 0.0 } else { r.signed() * 3.0 };
        let spin = if r.chance(30) { 0.0 } else { r.signed() * 0.02 };
        let mut before = pose(at(spot[0], spot[1], spot[2]), yaw(angle));
        let mut known = Vec::new();
        for step in 0..120 {
            spot[1] = (spot[1] - 0.02).max(-sink);
            spot[0] += 0.17;
            spot[2] += 0.01;
            angle += spin;
            let now = pose(at(spot[0], spot[1], spot[2]), yaw(angle));
            let found = touches(&sled, &ground, &Relative::new(&now, &Frame::WORLD, &before, &Frame::WORLD), &b, &known);
            assert!(found.iter().all(is_up), "раунд {round}, шаг {step}: споткнулось о шов: {found:?}");
            let held = found.iter().filter(|t| (float(t.gap) - spot[1]).abs() < 1e-6).count();
            assert!(held >= 4, "раунд {round}, шаг {step}: углов на полу {held}");
            known = remembered(&found);
            before = now;
        }
    });
}

#[test]
fn a_real_step_is_felt() {
    let b = blocks();
    let mut cells = brick([-4, -1, -4], [12, 0, 12], STONE);
    cells.extend(brick([4, 0, -4], [12, 1, 12], SLAB));
    let ground = ready(&cells, &b);
    let cube = ready(&brick([0, 0, 0], [2, 1, 2], STONE), &b);
    let mut known = Vec::new();
    let mut before = pose(at(1.0, 0.0, 1.0), Quat::IDENTITY);
    for step in 1..=7 {
        let now = pose(at(1.0 + step as f64 * 0.2, 0.0, 1.0), Quat::IDENTITY);
        let found = touches(&cube, &ground, &Relative::new(&now, &Frame::WORLD, &before, &Frame::WORLD), &b, &known);
        let gap = 1.0 - step as f64 * 0.2;
        let side: Vec<_> = found.iter().filter(|t| t.normal == [-ROT_ONE, 0, 0]).collect();
        assert_eq!(side.is_empty(), gap > 0.25, "ступень видна заранее, зазор {gap}");
        assert!(side.iter().all(|t| (float(t.gap) - gap).abs() < 1e-8), "шаг {step}, нужно {gap}: {side:?}");
        assert!(found.iter().all(|t| is_up(t) || t.normal == [-ROT_ONE, 0, 0]), "{found:?}");
        assert!(found.iter().filter(|t| is_up(t)).all(|t| t.gap == 0), "пол под телом прежний: {found:?}");
        known = remembered(&found);
        before = now;
    }
}

#[test]
fn far_from_origin_the_bits_are_the_same() {
    let b = blocks();
    in_parallel(60, |round| {
        let mut r = Random::new(500 + round as u64);
        let mut cells = Vec::new();
        for x in -4..5 {
            for z in -4..5 {
                for y in -3..r.range(-1, 2) as i32 {
                    cells.push(([x, y, z], [STONE, STONE, SLAB, STAIRS, FENCE][r.range(0, 5) as usize]));
                }
            }
        }
        let far = [29_998_987, -61, -29_998_991];
        let moved: Cells = cells.iter().map(|(p, s)| ([p[0] + far[0], p[1] + far[1], p[2] + far[2]], *s)).collect();
        let (here, there) = (ready(&cells, &b), ready(&moved, &b));
        let ship = ready(&random_body(&mut r, 4), &b);
        let start = at(r.signed() * 2.0 - 1.0, r.signed() + 1.0, r.signed() * 2.0 - 1.0);
        let rot = random_rotation(&mut r);
        let list = |ground: &Volume, base: [i32; 3]| {
            let place = pose(add(start, base.map(from_block)), rot);
            // и порядок касаний тот же, хотя секции разрезали землю иначе
            touches(&ship, ground, &Relative::still(&place, &Frame::WORLD), &b, &[]).iter().map(|t| (t.point, t.normal, t.gap)).collect::<Vec<_>>()
        };
        let near = list(&here, [0; 3]);
        assert_eq!(near, list(&there, far), "раунд {round}");
    });
}

// ---- ничего не пропущено и ничего лишнего ----

pub(super) fn random_body(r: &mut Random, size: i64) -> Cells {
    loop {
        let side = [0; 3].map(|_| r.range(1, size + 1) as i32);
        let density = r.range(35, 101);
        let plain = r.chance(40);
        let mut cells = Vec::new();
        for (p, _) in brick([0, 0, 0], side, STONE) {
            if r.chance(density as u64) {
                cells.push((p, if plain { STONE } else { [STONE, SLAB, STAIRS, FENCE][r.range(0, 4) as usize] }));
            }
        }
        if !cells.is_empty() {
            return cells;
        }
    }
}

pub(super) struct Meeting {
    pub a: Cells,
    pub b: Cells,
    pub apart: Frame,
    pub rot: Quat,
    pub spot: Point,
    pub toward: [f64; 3],
}

/// Два случайных тела, подведённых друг к другу почти вплотную.
pub(super) fn meeting(r: &mut Random, blocks: &Blocks) -> Meeting {
    loop {
        let (a, b) = (random_body(r, 3), random_body(r, 4));
        let rot = match r.range(0, 4) {
            0 => Quat::IDENTITY,
            1 => yaw(r.signed() * 3.0),
            2 => turned([r.signed() * 0.05, r.signed() * 0.05, r.signed() * 0.05]),
            _ => random_rotation(r),
        };
        let toward = [r.signed(), r.signed(), r.signed()];
        let length = dot(toward, toward).sqrt();
        if length < 0.1 {
            continue;
        }
        let toward = toward.map(|c| c / length);
        let theirs = solids(&b, blocks, &Frame::WORLD);
        let spot = |t: f64| {
            let middle = [1.5 + r_offset(&toward, 0), 1.5 + r_offset(&toward, 1), 1.5 + r_offset(&toward, 2)];
            at(middle[0] - toward[0] * t, middle[1] - toward[1] * t, middle[2] - toward[2] * t)
        };
        let deep = |t: f64| depth(&solids(&a, blocks, &pose(spot(t), rot)), &theirs);
        let (mut far, mut near) = (12.0, 12.0);
        while near > -6.0 && deep(near) < 0.0 {
            far = near;
            near -= 0.4;
        }
        if deep(near) < 0.0 {
            continue; // прошли мимо
        }
        for _ in 0..24 {
            let middle = (far + near) / 2.0;
            if deep(middle) < 0.0 {
                far = middle;
            } else {
                near = middle;
            }
        }
        let back = far + if r.chance(30) { 0.0 } else { r.signed().abs() * 0.12 };
        if deep(back) >= 0.0 {
            continue;
        }
        let place = spot(back);
        return Meeting { a, b, apart: pose(place, rot), rot, spot: place, toward };
    }
}

fn r_offset(toward: &[f64; 3], i: usize) -> f64 {
    // прицел не точно в середину, но от направления зависит однозначно
    (toward[(i + 1) % 3] * 7.0).sin() * 0.8
}

#[test]
fn no_collision_is_missed() {
    let b = blocks();
    let count = || std::sync::atomic::AtomicUsize::new(0);
    let one_more = |c: &std::sync::atomic::AtomicUsize| c.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    let (missed, total, ahead) = (count(), count(), count());
    in_parallel(64, |round| {
        let mut r = Random::new(9000 + round as u64);
        for case in 0..60 {
            let m = meeting(&mut r, &b);
            let (a, v) = (ready(&m.a, &b), ready(&m.b, &b));
            let start = Relative::still(&m.apart, &Frame::WORLD);
            let first = touches(&a, &v, &start, &b, &[]);
            // шаг: сдвиг не больше 0,2 и малый поворот
            let step = [0, 1, 2].map(|i| m.toward[i] * 0.12 + r.signed() * 0.08);
            let spin = turned([r.signed() * 0.02, r.signed() * 0.02, r.signed() * 0.02]);
            let now = pose(add(m.spot, at(step[0], step[1], step[2])), spin.after(m.rot));
            let deep = depth(&solids(&m.a, &b, &now), &solids(&m.b, &b, &Frame::WORLD));
            if deep < 0.02 {
                continue;
            }
            one_more(&total);
            let found = touches(&a, &v, &Relative::new(&now, &Frame::WORLD, &m.apart, &Frame::WORLD), &b, &remembered(&first));
            let worst = found.iter().map(|t| t.gap).min().unwrap_or(0);
            // видно ли столкновение заранее, до шага: тогда решатель его не допустит
            let seen = first.iter().any(|t| {
                let world = add(t.point, start.anchor.map(from_block));
                let after = now.point(m.apart.local(world));
                let n = t.normal.map(|c| c as f64 / ROT_ONE as f64);
                float(t.gap) + dot([0, 1, 2].map(|i| float(after[i] - world[i])), n) < 0.0
            });
            if seen {
                one_more(&ahead);
            }
            // после шага углубление найдено всегда, а если заранее его видно не было — хотя бы на половину глубины; в щели держат обе стены
            if (worst >= -SKIN || !seen && float(worst) > -deep * 0.5) && !squeezed(&found) {
                one_more(&missed);
                eprintln!("пропуск: раунд {round}, случай {case}: глубина {deep:.4}, найдено {:.4}, касаний {}", float(worst), found.len());
            }
        }
    });
    let (missed, total, ahead) = (missed.into_inner(), total.into_inner(), ahead.into_inner());
    eprintln!("столкновений {total}, пропущено после шага {missed}, видно заранее {ahead}");
    assert!(total > 1500 && ahead * 100 > total * 98);
    assert_eq!(missed, 0);
}

/// Тело входит в другое понемногу. Там, где углубление становится глубже кожи, касание не пропадает ни на миг.
#[test]
fn a_touch_does_not_vanish_on_the_way_in() {
    let b = blocks();
    let count = || std::sync::atomic::AtomicUsize::new(0);
    let one_more = |c: &std::sync::atomic::AtomicUsize| c.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    let (lost, total) = (count(), count());
    in_parallel(64, |round| {
        let mut r = Random::new(40_000 + round as u64);
        for case in 0..25 {
            let m = meeting(&mut r, &b);
            let (a, v) = (ready(&m.a, &b), ready(&m.b, &b));
            let theirs = solids(&m.b, &b, &Frame::WORLD);
            let step = 0.0008 + r.signed().abs() * 0.004;
            let mut before = m.apart;
            let mut known = Vec::new();
            for n in 0..200 {
                let spot = add(m.spot, at(m.toward[0] * step * n as f64, m.toward[1] * step * n as f64, m.toward[2] * step * n as f64));
                let now = pose(spot, m.rot);
                let deep = depth(&solids(&m.a, &b, &now), &theirs);
                if deep > 0.02 {
                    break;
                }
                let found = touches(&a, &v, &Relative::new(&now, &Frame::WORLD, &before, &Frame::WORLD), &b, &known);
                // тоньше кожи тело вправе и не цепляться: на столько у́же проём, в который оно ещё проходит
                if deep > float(SKIN) {
                    one_more(&total);
                    let worst = found.iter().map(|t| t.gap).min().unwrap_or(BLOCK);
                    if worst > -SKIN / 4 && !squeezed(&found) {
                        one_more(&lost);
                        eprintln!("пропало: раунд {round}, случай {case}, шаг {n} по {step:.4}: глубина {deep:.4}, найдено {:.4}, касаний {}", float(worst), found.len());
                    }
                }
                before = now;
                known = remembered(&found);
            }
        }
    });
    let (lost, total) = (lost.into_inner(), total.into_inner());
    eprintln!("шагов внутри {total}, касание пропало {lost}");
    assert!(total > 5000);
    assert_eq!(lost, 0);
}

#[test]
fn a_stuck_body_finds_the_way_out() {
    // тело оказалось внутри другого без всякой истории: рядом поставили блок, загрузили мир, выключили столкновения
    let b = blocks();
    let count = || std::sync::atomic::AtomicUsize::new(0);
    let one_more = |c: &std::sync::atomic::AtomicUsize| c.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    let (jammed, total) = (count(), count());
    in_parallel(64, |round| {
        let mut r = Random::new(70_000 + round as u64);
        for case in 0..40 {
            let m = meeting(&mut r, &b);
            let (a, v) = (ready(&m.a, &b), ready(&m.b, &b));
            let theirs = solids(&m.b, &b, &Frame::WORLD);
            let far = 0.1 + r.signed().abs() * 0.25;
            let mut spot = add(m.spot, at(m.toward[0] * far, m.toward[1] * far, m.toward[2] * far));
            let deep = |spot: Point| depth(&solids(&m.a, &b, &pose(spot, m.rot)), &theirs);
            if deep(spot) < 0.03 {
                continue;
            }
            one_more(&total);
            let mut known = Vec::new();
            let mut before = pose(spot, m.rot);
            let mut held = Vec::new();
            for _ in 0..60 {
                let place = pose(spot, m.rot);
                let found = touches(&a, &v, &Relative::new(&place, &Frame::WORLD, &before, &Frame::WORLD), &b, &known);
                before = place;
                held.clone_from(&found);
                let Some(worst) = found.iter().filter(|t| t.gap < -BLOCK / 10_000).min_by_key(|t| t.gap) else {
                    break;
                };
                known = remembered(&found);
                let n = worst.normal.map(|c| c as f64 / ROT_ONE as f64);
                let push = -float(worst.gap);
                spot = add(spot, at(n[0] * push, n[1] * push, n[2] * push));
            }
            if deep(spot) > 0.02 {
                // единственная причина не выйти — щель у́же тела
                assert!(squeezed(&held), "раунд {round}, случай {case}: застряло не в щели");
                one_more(&jammed);
            }
        }
    });
    let (jammed, total) = (jammed.into_inner(), total.into_inner());
    eprintln!("застрявших {total}, зажато в щели {jammed}");
    assert!(total > 1500 && jammed * 300 < total);
}

/// В щели у́же тела каждая стена толкает не дальше, чем есть места у другой: иначе они перебрасывали бы тело друг другу.
#[test]
fn a_slot_pushes_no_farther_than_there_is_room() {
    let b = blocks();
    let walls: Cells = brick([-3, -3, -3], [0, 3, 3], STONE).into_iter().chain(brick([3, -3, -3], [6, 3, 3], STONE)).collect();
    let walls = ready(&walls, &b);
    // брус шириной 3 поворачивают, и поперёк щели он занимает всё больше: лишнего по `extra` с каждой стороны
    let beam = ready(&brick([0, 0, 0], [3, 1, 1], STONE), &b);
    let across = |angle: f64| 3.0 * angle.cos() + angle.sin();
    let place = |angle: f64, shift: f64| pose(at((3.0 - across(angle)) / 2.0 + shift, 0.2, angle.sin() * 3.0), yaw(angle));
    let wide = across(0.02);
    for shift in [-0.02, -0.01, 0.0, 0.01, 0.02] {
        let before = place(0.001, 0.0);
        let known = remembered(&touches(&beam, &walls, &Relative::still(&before, &Frame::WORLD), &b, &[]));
        let found = touches(&beam, &walls, &Relative::new(&place(0.02, shift), &Frame::WORLD, &before, &Frame::WORLD), &b, &known);
        let side = |sign: i32| found.iter().filter(|t| t.normal[0] * sign > ROT_ONE / 2).map(|t| float(t.gap)).fold(f64::INFINITY, f64::min);
        let extra = (wide - 3.0) / 2.0;
        let (left, right) = (shift - extra, -shift - extra);
        for (got, own, other) in [(side(1), left, right), (side(-1), right, left)] {
            let room = other.max(0.0);
            let want = if own < -float(SKIN) { own.max(-room) } else { own };
            assert!((got - want).abs() < 1e-3, "сдвиг {shift}: стена толкает на {got:.4}, а должна на {want:.4}");
        }
    }
}

/// Сосед сломан, и у блока открылись углы, которые уже внутри чужого тела. Пока идёт крушение, держит каждый; в спокойное время это
/// чужой блок, поставленный внутрь корабля, и на него хватает одного касания.
#[test]
fn corners_opened_by_a_break_hold_while_things_break() {
    let b = blocks();
    let plate = ready(&brick([-4, 0, -4], [5, 2, 5], STONE), &b);
    let left = ready(&brick([0, 0, 0], [3, 1, 1], STONE), &b);
    let place = Relative::still(&pose(at(0.1, 0.7, 0.2), yaw(0.3)), &Frame::WORLD);
    let deep = |fresh: bool| {
        let mut out = Vec::new();
        find(&plate, &left, &place, &b, &Limits { fresh, ..Limits::default() }, &[], &mut Scratch::default(), &mut out);
        out.retain(|t| t.gap < -SKIN);
        assert!(out.iter().all(|t| is_up(t) && (float(t.gap) + 0.3).abs() < 1e-3), "{out:?}");
        out.len()
    };
    assert_eq!((deep(false), deep(true)), (1, 4));
}

/// Нижний угол закопан глубже, чем бывают касания, а выше него опереться не на что: наклонённое тело касается земли только им.
#[test]
fn a_buried_body_does_not_sink_through_the_ground() {
    let b = blocks();
    let ground = ready(&brick([-8, -12, -8], [8, 0, 8], STONE), &b);
    let cube = ready(&brick([0, 0, 0], [3, 3, 3], STONE), &b);
    let rot = turned([0.4, 0.2, 0.5]);
    let low = pose([0; 3], rot).axes;
    let lowest = (0..8).map(|i| low.apply_units([0, 1, 2].map(|k| (i >> k & 1) * 3 * UNITS))[1]).min().unwrap();
    for deep in [0.3, 0.6, 1.4, 3.0, 5.5] {
        let place = Relative::still(&pose([at(0.3, 0.0, 0.0)[0], -lowest - at(deep, 0.0, 0.0)[0], 0], rot), &Frame::WORLD);
        let found = touches(&cube, &ground, &place, &b, &[]);
        let worst = found.iter().min_by_key(|t| t.gap).unwrap_or_else(|| panic!("на глубине {deep} ничто не держит"));
        assert!(is_up(worst) && (float(worst.gap) + deep).abs() < 0.01, "глубина {deep}: {worst:?}");
    }
    // рядом с землёй, но снаружи — ничего лишнего
    let place = Relative::still(&pose([0, -lowest + at(0.3, 0.0, 0.0)[0], 0], rot), &Frame::WORLD);
    assert!(touches(&cube, &ground, &place, &b, &[]).is_empty());
}

#[test]
fn no_contact_is_invented() {
    let b = blocks();
    let (wrong, total) = (std::sync::atomic::AtomicUsize::new(0), std::sync::atomic::AtomicUsize::new(0));
    in_parallel(64, |round| {
        let mut r = Random::new(20_000 + round as u64);
        for case in 0..40 {
            let m = meeting(&mut r, &b);
            let (a, v) = (ready(&m.a, &b), ready(&m.b, &b));
            let theirs = solids(&m.b, &b, &Frame::WORLD);
            for t in touches(&a, &v, &Relative::still(&m.apart, &Frame::WORLD), &b, &[]) {
                total.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                assert!(t.gap >= -SKIN, "тела раздельны, а касание глубокое");
                // если сдвинуть тело вдоль нормали на зазор и ещё чуть-чуть, блоки обязаны пересечься
                let push = float(t.gap) + 0.02;
                let n = t.normal.map(|c| c as f64 / ROT_ONE as f64);
                let moved = pose(add(m.spot, at(-n[0] * push, -n[1] * push, -n[2] * push)), m.rot);
                if depth(&solids(&m.a, &b, &moved), &theirs) < 0.0 {
                    wrong.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                    if wrong.load(std::sync::atomic::Ordering::Relaxed) < 12 {
                        eprintln!("лишнее: раунд {round}, случай {case}: {t:?}");
                    }
                }
            }
        }
    });
    let (wrong, total) = (wrong.into_inner(), total.into_inner());
    eprintln!("касаний {total}, лишних {wrong}");
    assert!(total > 5000);
    assert_eq!(wrong, 0);
}

#[test]
fn both_bodies_see_the_same_contacts() {
    let b = blocks();
    in_parallel(64, |round| {
        let mut r = Random::new(40_000 + round as u64);
        for case in 0..40 {
            let m = meeting(&mut r, &b);
            let (a, v) = (ready(&m.a, &b), ready(&m.b, &b));
            let gaps = |list: Vec<Touch>| {
                let mut g: Vec<i64> = list.iter().map(|t| t.gap).collect();
                g.sort();
                g
            };
            let one = gaps(touches(&a, &v, &Relative::still(&m.apart, &Frame::WORLD), &b, &[]));
            let two = gaps(touches(&v, &a, &Relative::still(&Frame::WORLD, &m.apart), &b, &[]));
            assert_eq!(one.len(), two.len(), "раунд {round}, случай {case}");
            for (x, y) in one.iter().zip(&two) {
                assert!((x - y).abs() < 1 << 14, "зазоры {x} и {y}");
            }
        }
    });
}

#[test]
fn names_do_not_repeat() {
    let b = blocks();
    in_parallel(16, |round| {
        let mut r = Random::new(60_000 + round as u64);
        for _ in 0..40 {
            let m = meeting(&mut r, &b);
            let (a, v) = (ready(&m.a, &b), ready(&m.b, &b));
            let found = touches(&a, &v, &Relative::still(&m.apart, &Frame::WORLD), &b, &[]);
            let known = remembered(&found);
            for pair in known.windows(2) {
                assert_ne!(pair[0].0, pair[1].0, "{:?}", found.iter().filter(|t| t.name == pair[0].0).collect::<Vec<_>>());
            }
        }
    });
}

// ---- липкие грани ----

/// Липкая площадь касания, блоков².
fn stuck(list: &[Touch]) -> f64 {
    list.iter().map(|t| t.area as f64 / 65536.0).sum()
}

#[test]
fn honey_holds_as_much_as_it_covers() {
    let b = blocks();
    let honey = ready(&vec![([0, 0, 0], HONEY)], &b);
    let roof = ready(&brick([0, 0, 0], [3, 1, 3], STONE), &b);
    let mut r = Random::new(31);
    let mut worst = 0.0f64;
    for _ in 0..2000 {
        // крыша лежит на мёде как попало: край её проходит где угодно
        let (x, z) = (r.range(-3200, 1200) as f64 / 1000.0, r.range(-3200, 1200) as f64 / 1000.0);
        let list = touches(&roof, &honey, &Relative::still(&pose(at(x, 0.9375, z), Quat::IDENTITY), &Frame::WORLD), &b, &[]);
        let covered = |from: f64| ((from + 3.0).min(0.9375) - from.max(0.0625)).max(0.0);
        worst = worst.max((stuck(&list) - covered(x) * covered(z)).abs());
        assert!(list.iter().all(|t| t.area == 0 || is_up(t) && t.block_b == [0, 0, 0]));
    }
    assert!(worst < 0.2, "площадь меряется с шагом в четверть блока, ошибка {worst}");
}

#[test]
fn a_thin_post_sticks_wherever_it_stands() {
    let b = blocks();
    let floor = ready(&brick([0, 0, 0], [2, 1, 2], RESIN), &b);
    let post = ready(&vec![([0, 0, 0], FENCE)], &b);
    let mut r = Random::new(32);
    for _ in 0..500 {
        let place = pose(at(0.4 + r.range(0, 1000) as f64 / 2000.0, 1.0, 0.4 + r.range(0, 1000) as f64 / 2000.0), Quat::IDENTITY);
        assert!(stuck(&touches(&post, &floor, &Relative::still(&place, &Frame::WORLD), &b, &[])) >= 1.0 / 16.0);
    }
}

#[test]
fn glue_neither_reaches_out_nor_counts_twice() {
    let b = blocks();
    let floor = ready(&brick([0, 0, 0], [3, 1, 3], RESIN), &b);
    for state in [RESIN, STONE] {
        let cube = ready(&vec![([0, 0, 0], state)], &b);
        let lifted = |up: i64, known: &[Known]| {
            let place = pose([at(1.0, 0.0, 0.0)[0], BLOCK + up, at(0.0, 0.0, 1.0)[2]], Quat::IDENTITY);
            touches(&cube, &floor, &Relative::still(&place, &Frame::WORLD), &b, known)
        };
        let flat = lifted(0, &[]);
        assert_eq!(stuck(&flat), 1.0, "липнет вся грань, и один раз");
        // хватает то, что подошло близко, держит и чуть дальше, а сквозь воздух не тянется
        assert_eq!(stuck(&lifted(GRASP, &[])), 1.0);
        assert_eq!(stuck(&lifted(GRASP + 1, &[])), 0.0);
        assert_eq!(stuck(&lifted(TEAR, &remembered(&flat))), 1.0);
        assert_eq!(stuck(&lifted(TEAR + 1, &remembered(&flat))), 0.0);
        // накренившись, грань держит ближним краем, а дальше двадцати градусов она уже не грань, а угол
        let tilted = |by: f64| stuck(&touches(&cube, &floor, &Relative::still(&pose(at(1.0, 1.0, 1.0), turned([0.0, 0.0, by])), &Frame::WORLD), &b, &[]));
        assert!(tilted(0.2) > 0.1 && tilted(0.2) < 0.6, "накренилась: {}", tilted(0.2));
        assert_eq!(tilted(0.4), 0.0);
    }
}

#[test]
fn honey_reaches_as_far_as_it_is_seen() {
    // мёд у́же и ниже своей клетки на 1/16, а нарисован до её края: соседнюю клетку он держит с любой стороны
    let b = blocks();
    let honey = ready(&vec![([0, 0, 0], HONEY)], &b);
    let stone = ready(&vec![([0, 0, 0], STONE)], &b);
    for face in 0..6 {
        let mut place = [0; 3];
        place[face >> 1] = if face & 1 == 1 { BLOCK } else { -BLOCK };
        let list = touches(&stone, &honey, &Relative::still(&pose(place, Quat::IDENTITY), &Frame::WORLD), &b, &[]);
        let film = if face == 2 { 0 } else { BLOCK >> 4 };
        assert!(stuck(&list) > 0.7, "сторона {face}: площадь {}", stuck(&list));
        assert!(list.iter().filter(|t| t.area > 0).all(|t| t.film == film && t.gap == film), "сторона {face}: {list:?}");
    }
}

#[test]
fn glue_works_on_every_side_and_anywhere() {
    let b = blocks();
    let honey = ready(&vec![([0, 0, 0], RESIN)], &b);
    let stone = ready(&vec![([0, 0, 0], STONE)], &b);
    let mut r = Random::new(33);
    for round in 0..300 {
        let rot = random_rotation(&mut r);
        let far = [r.range(-1 << 40, 1 << 40), r.range(-1 << 38, 1 << 38), r.range(-1 << 40, 1 << 40)];
        let base = pose(far, rot);
        // второй кубик приставлен к любой из шести сторон первого, повёрнутого как угодно
        let (axis, up) = (round % 3, round % 2 == 0);
        let mut side = [0; 3];
        side[axis] = if up { BLOCK } else { -BLOCK };
        let next = Frame { at: base.point(side), axes: base.axes };
        for (one, other) in [(&honey, &stone), (&stone, &honey)] {
            let list = touches(one, other, &Relative::still(&base, &next), &b, &[]);
            let area = stuck(&list);
            assert!((area - 1.0).abs() < 1e-9, "раунд {round}: площадь {area}");
            let toward = if up { -ROT_ONE } else { ROT_ONE };
            assert!(list.iter().filter(|t| t.area > 0).all(|t| (t.normal[axis] - toward).abs() < 16 && t.gap.abs() < 64), "раунд {round}");
        }
    }
}

// ---- ограда ----

fn held(fences: &[Fence], body: &Volume, place: &Relative, known: &[Known]) -> Vec<Touch> {
    let mut out = Vec::new();
    hold(fences, body, place, &Limits::default(), known, &mut out);
    out
}

/// Где в мире углы всех коробок тела.
fn corners_of(parts: &[Solid]) -> Vec<[f64; 3]> {
    let side = |bits: usize, k: usize| if bits >> k & 1 == 1 { 1.0 } else { -1.0 };
    parts.iter().flat_map(|s| (0..8).map(move |bits| [0, 1, 2].map(|i| s.center[i] + (0..3).map(|k| side(bits, k) * s.half[k] * s.axes[k][i]).sum::<f64>()))).collect()
}

fn any_turn(r: &mut Random) -> Quat {
    match r.range(0, 4) {
        0 => Quat::IDENTITY,
        1 => yaw(r.signed() * 3.0),
        2 => turned([r.signed() * 0.05, r.signed() * 0.05, r.signed() * 0.05]),
        _ => random_rotation(r),
    }
}

#[test]
fn a_fence_feels_the_farthest_corner_and_nothing_else() {
    let b = blocks();
    let fence = Fence { low: [-30, -17, -40], high: [25, 22, 31] };
    in_parallel(64, |round| {
        let mut r = Random::new(4100 + round as u64);
        for case in 0..60 {
            let cells = random_body(&mut r, 5);
            let (ship, rot, face) = (ready(&cells, &b), any_turn(&mut r), r.range(0, 6) as usize);
            let (axis, up) = (face >> 1, face & 1 == 1);
            let inside = |p: &[f64; 3]| if up { p[axis] - fence.low[axis] as f64 } else { fence.high[axis] as f64 - p[axis] };
            let farthest = |at: Point| corners_of(&solids(&cells, &b, &pose(at, rot))).iter().map(inside).fold(f64::MAX, f64::min);
            // подвинуть так, чтобы самый дальний угол оказался на заданном расстоянии от стены
            let mut spot = at(r.signed() * 4.0, r.signed() * 4.0, r.signed() * 4.0);
            let want = r.signed() * 0.6;
            let shift = at(want - farthest(spot), 0.0, 0.0)[0];
            spot[axis] += if up { shift } else { -shift };
            let now = pose(spot, rot);
            let gap = farthest(spot);
            let mut back = [0; 3];
            back[axis] = if up { BLOCK } else { -BLOCK };
            let place = Relative::new(&now, &Frame::WORLD, &pose(add(spot, back), rot), &Frame::WORLD);
            let list = held(&[Fence::NONE, fence], &ship, &place, &[]);
            let what = format!("раунд {round}, случай {case}: до стены {gap:.4}, касаний {}", list.len());

            let deepest = list.iter().map(|t| float(t.gap)).fold(f64::MAX, f64::min);
            if gap > -0.499 && gap < 0.249 {
                assert!((deepest - gap).abs() < 1e-5, "{what}, найдено {deepest}");
            } else if gap > 0.251 {
                assert!(list.is_empty(), "{what}");
            }
            let real = corners_of(&solids(&cells, &b, &now));
            for t in &list {
                let mut p = [0, 1, 2].map(|i| float(t.point[i] + from_block(place.anchor[i])));
                p[axis] += float(t.gap) / if up { 2.0 } else { -2.0 };
                assert!(real.iter().any(|c| (0..3).all(|i| (c[i] - p[i]).abs() < 1e-5)), "{what}: угла нет");
                assert!(t.is_wall() && t.normal[axis] == if up { ROT_ONE } else { -ROT_ONE });
                assert!(cells.iter().any(|(c, _)| *c == t.block_a), "{what}: чужой блок");
                assert_eq!(t.block_b[axis], if up { fence.low[axis] - 1 } else { fence.high[axis] });
            }
            // коробка с запасом в глубину касания стену видит
            let bounds = [0, 1, 2].map(|i| real.iter().fold((f64::MAX, f64::MIN), |(l, h), c| (l.min(c[i]), h.max(c[i]))));
            let (low, high) = (bounds.map(|b| ((b.0 - 0.5) * BLOCK as f64) as i64), bounds.map(|b| ((b.1 + 0.5) * BLOCK as f64) as i64));
            assert!(list.is_empty() || fence.crosses(&low, &high), "{what}: стена не замечена");

            // кто и раньше был снаружи, тот свободен; кого держали — держат
            let still = Relative::still(&now, &Frame::WORLD);
            assert!(held(&[fence], &ship, &still, &[]).iter().all(|t| t.gap >= -SKIN), "{what}: вытолкнут");
            assert_eq!(held(&[fence], &ship, &still, &remembered(&list)), list, "{what}: отпущен");
            // стена двух оград — одна стена
            assert_eq!(held(&[fence, fence], &ship, &place, &[]), list, "{what}: вдвое");
        }
    });
}

#[test]
fn a_fence_ends_at_its_corners() {
    let b = blocks();
    let ship = ready(&brick([0; 3], [2, 2, 2], STONE), &b);
    let fence = Fence { low: [0; 3], high: [8; 3] };
    let place = |x: f64, z: f64| pose(at(x, 3.0, z), Quat::IDENTITY);
    let list = |x: f64, z: f64| held(&[fence], &ship, &Relative::still(&place(x, z), &Frame::WORLD), &[]).len();
    assert_eq!(list(3.0, 5.95), 4, "вплотную к стене");
    assert_eq!(list(3.0, 3.0), 0, "посередине");
    assert_eq!(list(5.95, 5.95), 8, "в углу");
    assert_eq!(list(6.0, 6.0), 8, "в углу вплотную");
    assert_eq!(list(3.0, 8.05), 0, "снаружи вплотную");
    for z in [5.95, 6.0, 7.95, 8.0, 8.05] {
        assert_eq!(list(9.0, z), 0, "снаружи, у продолжения стены, z = {z}");
        assert_eq!(list(8.0, z), 0, "снаружи, вплотную к продолжению другой, z = {z}");
    }
    for x in [-2.0, 0.0, 5.9, 6.0, 8.0] {
        assert_eq!(list(x, 8.0), 0, "снаружи вдоль стены, x = {x}");
    }

    // вдавленный в угол ограды остаётся внутри обеих стен
    let deep = Relative::new(&place(6.1, 6.2), &Frame::WORLD, &place(5.9, 6.0), &Frame::WORLD);
    let first = held(&[fence], &ship, &deep, &[]);
    assert_eq!(first.len(), 8);
    let still = Relative::still(&place(6.1, 6.2), &Frame::WORLD);
    assert_eq!(held(&[fence], &ship, &still, &remembered(&first)), first);
    // вышедший за одну стену через другую не держится
    assert_eq!(held(&[fence], &ship, &still, &[]), []);
}

#[test]
fn blocks_flush_behind_a_fence_do_not_matter() {
    let b = blocks();
    let ship = ready(&brick([0; 3], [3, 3, 3], STONE), &b);
    // пол внутри и снаружи, за стеной — ещё и скала
    let mut cells = brick([-4, -1, -4], [14, 0, 14], STONE);
    cells.extend(brick([8, 0, -4], [12, 6, 14], STONE));
    let land = ready(&cells, &b);
    let fence = Fence { low: [i32::MIN; 3], high: [8, i32::MAX, i32::MAX] };
    let all = |x: f64, fences: &[Fence]| {
        let place = Relative::still(&pose(at(x, 0.0, 2.0), Quat::IDENTITY), &Frame::WORLD);
        let mut out = touches(&ship, &land, &place, &b, &[]);
        hold(fences, &ship, &place, &Limits::default(), &[], &mut out);
        out
    };
    let toward = |list: &[Touch]| list.iter().filter(|t| t.normal[0] < 0).map(|t| t.is_wall()).collect::<Vec<_>>();
    assert_eq!(toward(&all(4.99, &[])), [false; 4], "без ограды держит скала");
    let list = all(4.99, &[fence]);
    assert_eq!(toward(&list), [true; 4], "с оградой — только она");
    assert_eq!(list.iter().filter(|t| is_up(t)).count(), 4, "пол остаётся полом");
    assert!(list.windows(2).all(|w| !w[0].is_wall() || w[1].is_wall()), "сперва рельеф, потом стена");
}

#[test]
fn a_fence_at_the_edge_of_the_world_gives_the_same_bits() {
    let b = blocks();
    in_parallel(40, |round| {
        let mut r = Random::new(8800 + round as u64);
        let (ship, rot) = (ready(&random_body(&mut r, 6), &b), random_rotation(&mut r));
        let (start, back) = (at(r.signed() * 5.0, r.signed() * 5.0, r.signed() * 5.0), at(r.signed() * 0.3, r.signed() * 0.3, r.signed() * 0.3));
        let list = |shift: [i32; 3]| {
            let fence = Fence { low: shift.map(|c| c - 4), high: shift.map(|c| c + 5) };
            let spot = add(start, shift.map(from_block));
            let place = Relative::new(&pose(spot, rot), &Frame::WORLD, &pose(add(spot, back), rot), &Frame::WORLD);
            held(&[fence], &ship, &place, &[]).iter().map(|t| (t.point, t.normal, t.gap, t.name, t.block_a)).collect::<Vec<_>>()
        };
        assert_eq!(list([0; 3]), list([29_999_979, -61, -29_999_980]), "раунд {round}");
    });
}
