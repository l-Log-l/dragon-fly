//! Существа на конструкциях: стоять, идти, ехать, не проваливаться.

mod common;
use common::*;
use kernel::check::{in_parallel, Random};
use kernel::fixed::{add, sub, Point, BLOCK};
use kernel::rot::{Pose, Quat, ROT_ONE};
use std::sync::atomic::{AtomicUsize, Ordering::Relaxed};
use world::body::Kind;
use world::walk::{Around, Spine, Walk, Walker};
use world::{Settings, World};

const GRAVITY: f32 = -0.0784;

fn player(feet: Point) -> Walker {
    Walker { feet, width: 0.6, height: 1.8, step: 0.6, footing: None, spine: None }
}

/// Мир без рельефа: только конструкции.
fn empty() -> World {
    scene_world(Settings { heights: [0, 0], gravity: 0.0, ..Settings::default() })
}

fn driven(w: &mut World, cells: &[([i32; 3], u32)], place: Point, rot: Quat) -> u64 {
    let id = body(w, cells, place, rot);
    w.body_mut(id).unwrap().kind = Kind::Driven;
    id
}

fn deck(half: i32) -> Vec<([i32; 3], u32)> {
    (-half..half).flat_map(|x| (-half..half).map(move |z| ([x, 0, z], STONE))).collect()
}

fn blocks(p: Point) -> [f64; 3] {
    p.map(|c| c as f64 / BLOCK as f64)
}

fn turn(yaw: f32, pitch: f32, roll: f32) -> Quat {
    turned([0.0, 1.0, 0.0], yaw).after(turned([1.0, 0.0, 0.0], pitch)).after(turned([0.0, 0.0, 1.0], roll))
}

fn moved(who: &mut Walker, walk: Walk) -> Walk {
    (who.feet, who.footing, who.spine) = (walk.feet, walk.footing, walk.spine);
    walk
}

fn go(w: &World, who: &mut Walker, motion: [f32; 3]) -> Walk {
    let walk = w.walk(who, motion, &Around::default());
    moved(who, walk)
}

/// Тело поехало, а с ним и существо, которое потом стоит под своим весом.
fn ride(w: &mut World, id: u64, who: &mut Walker, pose: Pose) -> (Walk, Walk) {
    w.body_mut(id).unwrap().drive(pose);
    let carried = w.carry(who, [0.0; 3], &Around::default());
    let carried = moved(who, carried);
    (carried, go(w, who, [0.0, GRAVITY, 0.0]))
}

/// Ось тела, самая близкая к вертикали, и в какую сторону она смотрит.
fn upright(w: &World, id: u64) -> (usize, f64) {
    let m = w.body(id).unwrap().frame().axes.m[1];
    let axis = (0..3).max_by_key(|&i| (m[i].abs(), i == 1)).unwrap();
    (axis, m[axis].signum() as f64)
}

/// Коробка существа в осях тела, от его нуля. Внизу у неё куб с серединой прямо над ногами, а остальное вытянуто вдоль оси тела.
fn figure(w: &World, id: u64, who: &Walker) -> [[f64; 3]; 2] {
    let (axis, sign) = who.spine.filter(|s| s.body == id).map_or_else(|| upright(w, id), |s| (s.side as usize % 3, if s.side < 3 { -1.0 } else { 1.0 }));
    let (width, height) = (who.width as f64, who.height as f64);
    let core = width.min(height) / 2.0;
    let pivot = blocks(w.body(id).unwrap().frame().local(add(who.feet, at(0.0, core, 0.0))));
    let (mut low, mut high) = (pivot.map(|c| c - width / 2.0), pivot.map(|c| c + width / 2.0));
    (low[axis], high[axis]) = if sign > 0.0 { (pivot[axis] - core, pivot[axis] + height - core) } else { (pivot[axis] - height + core, pivot[axis] + core) };
    [low, high]
}

/// Ставит существо серединой нижнего куба в точку тела.
fn put(w: &World, id: u64, who: Walker, local: Point) -> Walker {
    let pivot = w.body(id).unwrap().frame().point(local);
    Walker { feet: sub(pivot, at(0.0, who.width.min(who.height) as f64 / 2.0, 0.0)), ..who }
}

/// Глубина коробки существа в блоках тела, прямым счётом по мелким точкам самой коробки.
fn sunk(w: &World, id: u64, who: &Walker) -> f64 {
    let b = w.body(id).unwrap();
    let solid = |p: Point| {
        let cell = p.map(|c| (c >> 32) as i32);
        let Some(s) = b.volume().get(cell.map(|c| c >> 4)) else { return false };
        let i = kernel::section::cell((cell[0] & 15) as usize, (cell[1] & 15) as usize, (cell[2] & 15) as usize);
        s.full[i >> 4] >> (i & 15) & 1 == 1 || s.partial[i >> 4] >> (i & 15) & 1 == 1 && (p[1] & (BLOCK - 1)) < BLOCK / 2
    };
    let [low, high] = figure(w, id, who);
    let mut worst = 0.0f64;
    // точка, ушедшая внутрь: насколько надо сжать коробку к середине, чтобы она вышла
    let n = 18;
    for i in (0..(n + 1) * (n + 1) * (n + 1)).map(|i| [i % (n + 1), i / (n + 1) % (n + 1), i / (n + 1) / (n + 1)]).filter(|i| i.iter().any(|&c| c == 0 || c == n)) {
        for shrink in [0.0, 0.01, 0.03, 0.1] {
            let p = [0, 1, 2].map(|a| low[a] + shrink + (high[a] - low[a] - 2.0 * shrink) * i[a] as f64 / n as f64);
            if solid(at(p[0], p[1], p[2])) {
                worst = worst.max(shrink + 0.004);
            }
        }
    }
    worst
}

/// Корпус вокруг прохода: шириной и высотой `size`, длиной `length` вдоль z. Внутри он от нуля.
fn passage(size: [i32; 2], length: i32) -> Vec<([i32; 3], u32)> {
    let inside = |c: [i32; 3]| (0..size[0]).contains(&c[0]) && (0..size[1]).contains(&c[1]) && (0..length).contains(&c[2]);
    let all = (-1..=size[0]).flat_map(move |x| (-1..=size[1]).flat_map(move |y| (-1..=length).map(move |z| [x, y, z])));
    all.filter(|&c| !inside(c)).map(|c| (c, STONE)).collect()
}

/// Проход в блок шириной впору всем, кому и на земле, а дверь — игроку, как бы корабль ни стоял. Идут по нему не задевая стен.
#[test]
fn any_passage_fits_at_any_turn() {
    in_parallel(200, |round| {
        let mut r = Random::new(5100 + round as u64);
        let (width, height) = [(0.6, 1.8), (0.6, 1.95), (0.9, 1.4), (0.9, 0.9)][round % 4];
        let mut cells = passage([1, 2], 12);
        if width < 0.8 {
            cells.extend([([0, 0, 6], LEAF), ([0, 1, 6], LEAF)]);
        }
        let mut w = empty();
        let id = driven(&mut w, &cells, [0; 3], turn(r.signed() as f32 * 180.0, r.signed() as f32 * 30.0, r.signed() as f32 * 30.0));
        let mut who = put(&w, id, Walker { width, height, ..player([0; 3]) }, at(0.5, width as f64 / 2.0 + 0.02, 0.6));
        // вдоль прохода, насколько это видно по компасу
        let m = w.body(id).unwrap().frame().axes.m;
        let ahead = [m[0][2] as f32, m[2][2] as f32];
        let size = (ahead[0] * ahead[0] + ahead[1] * ahead[1]).sqrt();
        for n in 0..48 {
            let walk = go(&w, &mut who, [ahead[0] / size * 0.2, GRAVITY, ahead[1] / size * 0.2]);
            assert!(walk.bumps.is_empty() && walk.footing.is_some(), "раунд {round}, шаг {n}: {:?}, в проходе {:?}", walk.bumps, figure(&w, id, &who));
        }
        let [low, high] = figure(&w, id, &who);
        assert!(low[2] > 9.0 && low[0] > 0.0 && high[0] < 1.0 && low[1] < 0.002 && high[1] < 2.0, "раунд {round}: дошло до {low:?}…{high:?}");
    });
}

/// Под потолок ровно по росту существо проходит, как и на земле: пригнувшийся игрок — под полублок.
#[test]
fn a_passage_of_ones_own_height_is_high_enough() {
    in_parallel(100, |round| {
        let mut r = Random::new(5300 + round as u64);
        let (height, roof) = [(1.5, EAVE), (1.0, STONE)][round % 2];
        let mut cells = passage([3, 4], 12);
        cells.extend((0..3).flat_map(|x| (4..8).map(move |z| ([x, 1, z], roof))));
        let mut w = empty();
        let id = driven(&mut w, &cells, [0; 3], turn(r.signed() as f32 * 180.0, r.signed() as f32 * 30.0, r.signed() as f32 * 30.0));
        let mut who = put(&w, id, Walker { height, ..player([0; 3]) }, at(1.5, 0.3 + 0.02, 1.0));
        let m = w.body(id).unwrap().frame().axes.m;
        let ahead = [m[0][2] as f32, m[2][2] as f32];
        let size = (ahead[0] * ahead[0] + ahead[1] * ahead[1]).sqrt();
        for n in 0..38 {
            let walk = go(&w, &mut who, [ahead[0] / size * 0.2, GRAVITY, ahead[1] / size * 0.2]);
            assert!(walk.bumps.is_empty() && walk.footing.is_some(), "раунд {round}, шаг {n}: {:?} у {:?}", walk.bumps, figure(&w, id, &who));
        }
        assert!(figure(&w, id, &who)[0][2] > 8.0, "раунд {round}: дошло до {:?}", figure(&w, id, &who));
    });
}

/// Корабль качается и крутится, а тот, кто стоит в тесном проходе, стоит где стоял: стены поворачиваются вместе с ним.
#[test]
fn a_turning_ship_squeezes_nobody() {
    for (width, height) in [(0.6, 1.8), (0.9, 1.4), (0.98, 1.98)] {
        let mut w = empty();
        let id = driven(&mut w, &passage([1, 2], 4), [0; 3], Quat::IDENTITY);
        let mut who = put(&w, id, Walker { width, height, ..player([0; 3]) }, at(0.5, width as f64 / 2.0 + 0.001, 2.0));
        go(&w, &mut who, [0.0, GRAVITY, 0.0]);
        let from = figure(&w, id, &who);
        for n in 1..600 {
            let t = n as f32 * 0.05;
            let pose = Pose { at: at((t * 7.0) as f64, (t * 0.9).sin() as f64 * 3.0, 0.0), rot: turn(t * 90.0, (t * 2.3).sin() * 28.0, (t * 1.7).sin() * 28.0) };
            let (carried, stands) = ride(&mut w, id, &mut who, pose);
            assert!(carried.bumps.is_empty() && stands.bumps.is_empty() && stands.footing.is_some(), "ширина {width}, тик {n}: {:?} {:?}", carried.bumps, stands.bumps);
            let now = figure(&w, id, &who);
            assert!((0..3).all(|i| (now[0][i] - from[0][i]).abs() < 1e-3), "ширина {width}, тик {n}: {from:?} → {now:?}");
        }
    }
}

/// Корабль переворачивается. В просторном трюме существо каждый раз встаёт на то, что стало полом, а в тесном проходе лежит, пока тот не
/// станет снова ему по росту. Наружу сквозь стены никто не выпадает.
#[test]
fn a_capsized_ship_keeps_its_crew() {
    for (size, width, height, lies) in [([4, 4], 0.6, 1.8, false), ([5, 5], 0.6, 2.9, false), ([1, 2], 0.6, 1.8, true), ([1, 2], 0.9, 1.4, true), ([2, 2], 0.25, 0.25, false)] {
        for sign in [1.0, -1.0] {
            let mut w = empty();
            let id = driven(&mut w, &passage(size, 5), [0; 3], Quat::IDENTITY);
            let mut who = put(&w, id, Walker { width, height, ..player([0; 3]) }, at(size[0] as f64 / 2.0, width as f64 / 2.0 + 0.001, 2.5));
            go(&w, &mut who, [0.0, GRAVITY, 0.0]);
            for n in 1..=440 {
                // четверть оборота за две секунды, потом столько же стоит на боку
                let angle = (sign * ((n / 80) as f32 * 90.0 + ((n % 80) as f32 * 2.25).min(90.0)) + 180.0).rem_euclid(360.0) - 180.0;
                ride(&mut w, id, &mut who, Pose { at: [0; 3], rot: turn(20.0, 0.0, angle) });
                let depth = sunk(&w, id, &who);
                assert!(depth < 0.02, "проход {size:?}, рост {height}, тик {n}, крен {angle}: ушло в стену на {depth}, {:?}", figure(&w, id, &who));
                if n % 80 == 79 {
                    let (up, spine) = (upright(&w, id), who.spine.unwrap());
                    let stands = (spine.side as usize % 3, if spine.side < 3 { -1.0 } else { 1.0 }) == up;
                    // на боку проход в блок высотой: выпрямиться негде
                    let room = !lies || up.0 == 1;
                    assert_eq!(stands, room, "проход {size:?}, рост {height}, тик {n}, крен {angle}: {spine:?}");
                    assert!(who.footing.is_some_and(|f| f.normal[1] > 0.999), "проход {size:?}, тик {n}: не стоит");
                }
            }
        }
    }
}

/// Палуба качается у самого предела, где бок вот-вот станет полом: стоящий на ней не дёргается с боку на бок.
#[test]
fn a_deck_near_the_limit_does_not_shake_its_rider() {
    let mut w = empty();
    let id = driven(&mut w, &passage([4, 4], 5), [0; 3], turn(0.0, 0.0, 40.0));
    let mut who = put(&w, id, player([0; 3]), at(2.0, 0.301, 2.5));
    go(&w, &mut who, [0.0, GRAVITY, 0.0]);
    let from = figure(&w, id, &who);
    for n in 0..200 {
        ride(&mut w, id, &mut who, Pose { at: [0; 3], rot: turn(0.0, 0.0, 45.5 + (n % 2) as f32 * 2.0) });
        let now = figure(&w, id, &who);
        assert!(who.spine == Some(Spine { body: id, side: 4 }) && (0..3).all(|i| (now[0][i] - from[0][i]).abs() < 2e-3), "тик {n}: {from:?} → {now:?}");
    }
}

/// На палубе, наклонённой до 45°, существо стоит и не ползёт; с крутого склона съезжает.
#[test]
fn stands_on_a_tilted_deck_and_slides_off_a_steep_one() {
    for (lean, stays) in [(0.0, true), (17.0, true), (45.0, true), (60.0, false)] {
        let mut w = empty();
        driven(&mut w, &deck(8), [0; 3], turn(33.0, 0.0, lean));
        let mut who = player(at(0.2, 3.0, 0.1));
        for _ in 0..60 {
            go(&w, &mut who, [0.0, GRAVITY, 0.0]);
        }
        let first = blocks(who.feet);
        for _ in 0..400 {
            go(&w, &mut who, [0.0, GRAVITY, 0.0]);
        }
        let now = blocks(who.feet);
        let far = (0..3).map(|i| (now[i] - first[i]).powi(2)).sum::<f64>().sqrt();
        assert_eq!(far < 1e-6, stays, "наклон {lean}: сдвиг {far}");
        assert_eq!(who.footing.is_some(), stays);
    }
}

/// По ровной палубе из множества блоков, как бы она ни стояла, существо идёт без запинки: швов для него нет.
#[test]
fn walks_across_seams_without_a_stumble() {
    in_parallel(64, |round| {
        let mut r = Random::new(700 + round as u64);
        let mut w = empty();
        let lean = r.signed() as f32 * 40.0;
        driven(&mut w, &deck(14), [0; 3], turn(r.signed() as f32 * 180.0, lean, r.signed() as f32 * 20.0));
        let mut who = player(at(0.0, 4.0, 0.0));
        for _ in 0..60 {
            go(&w, &mut who, [0.0, GRAVITY, 0.0]);
        }
        assert!(who.footing.is_some());
        let way = r.signed() * std::f64::consts::PI;
        let stride = [way.cos() as f32 * 0.2, GRAVITY, way.sin() as f32 * 0.2];
        for n in 0..40 {
            let from = blocks(who.feet);
            let walk = go(&w, &mut who, stride);
            let to = blocks(who.feet);
            assert!(((to[0] - from[0]) - stride[0] as f64).abs() < 1e-4 && ((to[2] - from[2]) - stride[2] as f64).abs() < 1e-4, "раунд {round}, шаг {n}: {from:?} → {to:?}, {:?}", walk.bumps);
            assert!(who.footing.is_some() && walk.bumps.is_empty(), "раунд {round}, шаг {n}");
        }
    });
}

/// Случайная постройка, случайные шаги: в блоки не входит и сквозь стены не проходит.
#[test]
fn never_ends_up_inside_blocks() {
    in_parallel(48, |round| {
        let mut r = Random::new(4400 + round as u64);
        let mut cells = Vec::new();
        for x in -6..6 {
            for y in -4..5 {
                for z in -6..6 {
                    let shell = x == -6 || x == 5 || y == -4 || y == 4 || z == -6 || z == 5;
                    if shell || r.chance(12) {
                        cells.push(([x, y, z], if !shell && r.chance(40) { SLAB } else { STONE }));
                    }
                }
            }
        }
        // в середине свободно
        cells.retain(|(c, _)| !((-2..2).contains(&c[0]) && (-2..3).contains(&c[1]) && (-2..2).contains(&c[2])));
        let mut w = empty();
        let id = driven(&mut w, &cells, [0; 3], turn(r.signed() as f32 * 180.0, r.signed() as f32 * 35.0, r.signed() as f32 * 35.0));
        let mut who = player(at(0.0, -0.9, 0.0));
        let mut fall = 0.0f32;
        for n in 0..150 {
            let speed = if r.chance(10) { 3.0 } else { 0.3 };
            let motion = [r.signed() as f32 * speed, if r.chance(20) { 0.42 } else { fall }, r.signed() as f32 * speed];
            let from = who;
            let walk = go(&w, &mut who, motion);
            fall = if walk.footing.is_some() { GRAVITY } else { (fall - 0.08) * 0.98 };
            let depth = sunk(&w, id, &who);
            assert!(depth < 0.02, "раунд {round}, шаг {n}: ушёл в блок на {depth} из {from:?} шагом {motion:?} в {:?}", blocks(who.feet));
        }
    });
}

/// Вдоль повёрнутой стены существо скользит, а не застревает и не ускоряется.
#[test]
fn slides_along_a_turned_wall() {
    for yaw in [0.0f32, 20.0, 45.0, 70.0] {
        let mut w = empty();
        let mut cells = deck(12);
        cells.extend((-12..12).flat_map(|x| (1..4).map(move |y| ([x, y, 3], STONE))));
        driven(&mut w, &cells, [0; 3], turn(yaw, 0.0, 0.0));
        let mut who = player(at(0.0, 1.01, 0.0));
        // идёт в стену под 45° к ней
        let way = -yaw.to_radians() + std::f32::consts::FRAC_PI_4;
        let stride = [way.cos() * 0.2, GRAVITY, way.sin() * 0.2];
        let mut last = who.feet;
        for n in 0..70 {
            last = who.feet;
            let walk = go(&w, &mut who, stride);
            assert!(walk.footing.is_some());
            if n > 40 {
                assert_eq!(walk.bumps.len(), 1, "поворот {yaw}: {:?}", walk.bumps);
            }
        }
        let (from, to) = (blocks(last), blocks(who.feet));
        let far = ((to[0] - from[0]).powi(2) + (to[2] - from[2]).powi(2)).sqrt();
        assert!((far - 0.2 * std::f64::consts::FRAC_1_SQRT_2).abs() < 1e-3, "поворот {yaw}: шаг вдоль стены {far}");
        // почти вдоль стены: чуть задевая её, существо не тормозит
        let way = -yaw.to_radians() + 2f32.to_radians();
        let walk = go(&w, &mut who, [way.cos() * 0.2, GRAVITY, way.sin() * 0.2]);
        let after = blocks(walk.feet);
        let far = ((after[0] - to[0]).powi(2) + (after[2] - to[2]).powi(2)).sqrt();
        assert!(!walk.bumps.is_empty() && (far - 0.2).abs() < 2e-3, "поворот {yaw}: вскользь прошёл {far}");
    }
}

/// И на накренённой палубе тоже: там стена стоит косо, а пол уходит вниз. Идёт существо вдоль линии, где они сходятся, — и у самой стены,
/// и мимо её торца.
#[test]
fn slides_along_a_wall_on_any_deck() {
    in_parallel(200, |round| {
        let mut r = Random::new(5500 + round as u64);
        let mut w = empty();
        let mut cells = deck(12);
        cells.extend((-12..12).flat_map(|x| (1..4).map(move |y| ([x, y, 3], STONE))));
        let id = driven(&mut w, &cells, [0; 3], turn(r.signed() as f32 * 180.0, r.signed() as f32 * 30.0, r.signed() as f32 * 30.0));
        let size = [(0.6, 1.8), (0.9, 0.9), (0.9, 1.4)][round % 3];
        let mut who = put(&w, id, Walker { width: size.0, height: size.1, ..player([0; 3]) }, at(0.0, 1.0 + size.0 as f64 / 2.0 + 0.01, 3.0 - size.0 as f64 / 2.0 - 0.1));
        // вдоль стены и в неё, под любым углом до 80°
        let m = w.body(id).unwrap().frame().axes.m.map(|row| row.map(|c| c as f64 / ROT_ONE as f64));
        let angle = (r.signed() * 80.0).to_radians();
        let ahead = [0, 1, 2].map(|i| m[i][0] * angle.cos() + m[i][2] * angle.sin().abs());
        let stride = [ahead[0] as f32 * 0.2, GRAVITY, ahead[2] as f32 * 0.2];
        // линия, где палуба сходится со стеной, — ось X корпуса; по горизонтали шаг меряется вдоль неё
        let line = [m[0][0], m[2][0]];
        let expected = (stride[0] as f64 * line[0] + stride[2] as f64 * line[1]) / (line[0] * line[0] + line[1] * line[1]);
        let mut touched = false;
        for n in 0..20 {
            let from = figure(&w, id, &who);
            let walk = go(&w, &mut who, stride);
            let to = figure(&w, id, &who);
            assert!(walk.footing.is_some(), "раунд {round}, шаг {n}: оторвалось от палубы");
            assert!(to[1][2] < 3.0 + 1e-4 && (to[0][1] - 1.0).abs() < 0.003, "раунд {round}, шаг {n}: вошло в стену или в палубу {to:?}");
            if touched {
                assert!((to[0][0] - from[0][0] - expected).abs() < 1e-3, "раунд {round}, шаг {n}: вдоль стены прошло {:.4}, а должно {expected:.4}", to[0][0] - from[0][0]);
            }
            touched = !walk.bumps.is_empty();
        }
        assert!(touched || angle.abs() < 0.3, "раунд {round}: до стены не дошло");
    });
}

/// На полублок поднимается само и на наклонной палубе, на целый блок — нет.
#[test]
fn climbs_a_slab_but_not_a_block() {
    for (state, height) in [(SLAB, 0.5), (STONE, 0.0)] {
        for yaw in [0.0, 30.0] {
            let mut w = empty();
            let mut cells = deck(10);
            cells.extend((-10..10).flat_map(|z| (3..6).map(move |x| ([x, 1, z], state))));
            driven(&mut w, &cells, [0; 3], turn(yaw, 0.0, 0.0));
            let mut who = player(at(0.0, 1.01, 0.0));
            let way = -(yaw as f32).to_radians();
            for _ in 0..22 {
                go(&w, &mut who, [way.cos() * 0.2, GRAVITY, way.sin() * 0.2]);
            }
            let feet = blocks(who.feet);
            assert!((feet[1] - 1.0 - height).abs() < 0.01, "поворот {yaw}: ноги на {}", feet[1]);
        }
    }
}

/// Палуба едет, крутится и качается — тот, кто на ней стоит, остаётся на своём месте.
#[test]
fn rides_the_deck() {
    let mut w = empty();
    let id = driven(&mut w, &deck(8), [0; 3], Quat::IDENTITY);
    let mut who = player(at(5.3, 1.2, -2.2));
    for _ in 0..20 {
        go(&w, &mut who, [0.0, GRAVITY, 0.0]);
    }
    let spot = blocks(who.footing.unwrap().local);
    for n in 1..400 {
        let t = n as f32 * 0.05;
        let pose = Pose { at: at((t * 12.0) as f64, (t * 0.9).sin() as f64 * 3.0, 0.0), rot: turn(t * 60.0, (t * 1.3).sin() * 20.0, (t * 0.7).sin() * 15.0) };
        ride(&mut w, id, &mut who, pose);
        let now = who.footing.map(|f| blocks(f.local));
        assert!(now.is_some_and(|l| (0..3).all(|i| (l[i] - spot[i]).abs() < 0.01)), "тик {n}: было {spot:?}, стало {now:?}");
    }
}

/// Стена, едущая на существо, толкает его, пол лифта поднимает, и быстрая тонкая стена не проскакивает сквозь него.
#[test]
fn a_moving_wall_pushes() {
    for speed in [2.0f32, 40.0, 100.0] {
        let mut w = empty();
        let wall: Vec<_> = (0..6).flat_map(|y| (-4..4).map(move |z| ([0, y, z], PANE))).collect();
        let id = driven(&mut w, &wall, at(-6.0, 0.0, 0.0), turn(12.0, 0.0, 0.0));
        let mut who = player(at(0.0, 1.0, 0.0));
        let mut place = -6.0;
        while place < 4.0 {
            place += speed as f64 * 0.05;
            w.body_mut(id).unwrap().drive(Pose { at: at(place, 0.0, 0.0), rot: turn(12.0, 0.0, 0.0) });
            let ride = w.carry(&who, [0.0; 3], &Around::default());
            moved(&mut who, ride);
        }
        assert!(blocks(who.feet)[0] > place + 0.3, "скорость {speed}: стена на {place}, существо на {:?}", blocks(who.feet));
        assert!(blocks(who.feet)[0] < place + 2.5, "скорость {speed}: отброшено слишком далеко");
    }
    let mut w = empty();
    let id = driven(&mut w, &deck(3), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    let mut who = player(at(0.0, 1.5, 0.0));
    for n in 1..100 {
        ride(&mut w, id, &mut who, Pose { at: at(0.0, n as f64 * 0.4, 0.0), rot: Quat::IDENTITY });
    }
    assert!((blocks(who.feet)[1] - 99.0 * 0.4 - 1.0).abs() < 0.01, "{:?}", blocks(who.feet));
}

/// Тик того, кто сам держит, куда его несёт: перенос, потом свой шаг.
fn tick(w: &World, who: &mut Walker, drift: &mut [f32; 3], motion: [f32; 3]) -> Walk {
    let ride = w.carry(who, *drift, &Around::default());
    *drift = moved(who, ride).drift;
    go(w, who, motion)
}

/// Подпрыгнув на едущей палубе, приземляются туда же. С крутящейся улетают по прямой: туда, куда шла палуба под ногами.
#[test]
fn a_jump_keeps_the_speed_of_the_deck() {
    let mut w = empty();
    let id = driven(&mut w, &deck(12), [0; 3], Quat::IDENTITY);
    let mut who = player(at(3.0, 1.01, 2.0));
    go(&w, &mut who, [0.0, GRAVITY, 0.0]);
    let mut drift = [0.0; 3];
    let pose = |n: i32| Pose { at: at(n as f64 * 1.3, n as f64 * 0.2, 0.0), rot: Quat::IDENTITY };
    let mut jump = 0.0;
    for n in 1..60 {
        w.body_mut(id).unwrap().drive(pose(n));
        if n == 20 {
            jump = 0.42;
        }
        tick(&w, &mut who, &mut drift, [0.0, if jump == 0.0 { GRAVITY } else { jump }, 0.0]);
        jump = if who.footing.is_some() { 0.0 } else { (jump - 0.08) * 0.98 };
        let off = blocks(sub(who.feet, pose(n).at));
        assert!((off[0] - 3.0).abs() < 1e-3 && (off[2] - 2.0).abs() < 1e-3, "тик {n}: относительно палубы {off:?}");
        assert_eq!(who.footing.is_none(), (20..31).contains(&n), "тик {n}");
    }

    let mut w = empty();
    let id = driven(&mut w, &deck(12), [0; 3], Quat::IDENTITY);
    let mut who = player(at(6.0, 1.01, 0.0));
    go(&w, &mut who, [0.0, GRAVITY, 0.0]);
    let mut drift = [0.0; 3];
    for n in 1..20 {
        w.body_mut(id).unwrap().drive(Pose { at: [0; 3], rot: turn(n as f32 * 4.0, 0.0, 0.0) });
        tick(&w, &mut who, &mut drift, [0.0, GRAVITY, 0.0]);
    }
    // скорость места под ногами: 4° за тик на шести блоках от оси
    let speed = 6.0 * 4.0f32.to_radians();
    let feet = blocks(who.feet);
    let away = [feet[0], feet[2]].map(|c| c / (feet[0] * feet[0] + feet[2] * feet[2]).sqrt());
    let flat = (drift[0] * drift[0] + drift[2] * drift[2]).sqrt();
    assert!((flat - speed).abs() < speed * 1e-3, "несёт на {flat}, а палуба под ногами едет на {speed}");
    // шаг по дуге короче касательной и чуть повёрнут внутрь — на половину угла за тик
    assert!((drift[0] as f64 * away[0] + drift[2] as f64 * away[1]).abs() < speed as f64 * 0.04, "несёт не по касательной: {drift:?}");
}

/// Кого палуба везёт мимо чужой стоящей конструкции, тот в неё не войдёт, а останется перед ней.
#[test]
fn a_rider_stops_at_a_parked_construct() {
    let mut w = empty();
    let id = driven(&mut w, &deck(12), [0; 3], Quat::IDENTITY);
    let wall: Vec<_> = (0..4).flat_map(|y| (-9..9).map(move |z| ([0, y, z], STONE))).collect();
    let parked = driven(&mut w, &wall, at(8.0, 1.02, 0.0), turn(20.0, 0.0, 0.0));
    let mut who = player(at(0.0, 1.01, 0.0));
    go(&w, &mut who, [0.0, GRAVITY, 0.0]);
    let mut drift = [0.0; 3];
    for n in 1..60 {
        w.body_mut(id).unwrap().drive(Pose { at: at(n as f64 * 0.3, 0.0, 0.0), rot: Quat::IDENTITY });
        tick(&w, &mut who, &mut drift, [0.0, GRAVITY, 0.0]);
        assert!(sunk(&w, parked, &who) < 0.02, "тик {n}: вошёл на {}", sunk(&w, parked, &who));
        assert!(who.footing.is_some_and(|f| f.body == Some(id)), "тик {n}: сошёл с палубы");
    }
    // стоит к ней боком, а вдоль неё его сносит
    let (sin, cos) = 20.0f64.to_radians().sin_cos();
    let feet = blocks(who.feet);
    let expected = 8.0 + feet[2] * sin / cos - 0.3 / cos;
    assert!((feet[0] - expected).abs() < 0.01, "{feet:?}, а стена на {expected}");
}

/// Стена, налетевшая на того, кто в воздухе, отдаёт ему свою скорость, но не больше.
#[test]
fn a_wall_carries_who_it_hit() {
    let mut w = empty();
    let wall: Vec<_> = (0..6).flat_map(|y| (-4..4).map(move |z| ([0, y, z], STONE))).collect();
    let id = driven(&mut w, &wall, at(-3.0, 0.0, 0.0), Quat::IDENTITY);
    let mut who = player(at(0.0, 2.0, 0.0));
    let mut drift = [0.0, 0.0, 0.25];
    for n in 1..20 {
        w.body_mut(id).unwrap().drive(Pose { at: at(-3.0 + n as f64 * 0.5, 0.0, 0.0), rot: Quat::IDENTITY });
        tick(&w, &mut who, &mut drift, [0.0; 3]);
    }
    assert!((drift[0] - 0.5).abs() < 1e-3 && (drift[2] - 0.25).abs() < 1e-6, "{drift:?}");
    // стена встала, а он летит дальше
    let from = blocks(who.feet)[0];
    for _ in 0..4 {
        let pose = w.body(id).unwrap().pose();
        w.body_mut(id).unwrap().drive(pose);
        tick(&w, &mut who, &mut drift, [0.0; 3]);
    }
    assert!((blocks(who.feet)[0] - from - 2.0).abs() < 0.01, "улетел на {}", blocks(who.feet)[0] - from);
}

/// О стене, налетевшей на существо, известно всё, чтобы посчитать удар: как быстро она шла вдоль нормали и насколько поддаётся.
#[test]
fn a_wall_tells_how_hard_it_hits() {
    for (yaw, spin) in [(0.0f32, 0.0f32), (30.0, 0.0), (0.0, 1.5)] {
        let mut w = empty();
        // стена 2×2×2 из шерсти: 720 кг
        let id = body(&mut w, &brick([2, 2, 2], WOOL), [0; 3], Quat::IDENTITY);
        let mass = w.body(id).unwrap().mass();
        let from = at(-1.0, -1.0, -1.0);
        // середина стены едет вдоль её же нормали 0,3 блока за тик и поворачивается вокруг высоты
        let pose = |n: f64| {
            let rot = turn(yaw + (spin as f64 * 0.05 * n).to_degrees() as f32, 0.0, 0.0);
            let (sin, cos) = (yaw as f64).to_radians().sin_cos();
            let middle = [0.3 * n * cos, 0.0, -0.3 * n * sin];
            Pose { at: add(at(middle[0], middle[1], middle[2]), rot.matrix().apply(from)), rot }
        };
        w.body_mut(id).unwrap().place(pose(0.0));
        w.body_mut(id).unwrap().kind = Kind::Driven;
        w.body_mut(id).unwrap().drive(pose(1.0));
        // существо стоит перед стеной, на четверть блока в стороне от её середины, и она уже вошла в него на сотую
        let frame = w.body(id).unwrap().frame();
        let mut middle = blocks(frame.point(at(2.0 + 0.29, 1.0, 1.25)));
        middle[1] -= 0.9;
        let walk = w.carry(&player(at(middle[0], middle[1], middle[2])), [0.0; 3], &Around::default());
        let bump = walk.bumps.iter().find(|b| b.body == Some(id)).expect("стена не задела");
        // скорость там, где существо: путь середины и ω × r, где вдоль стены r — четверть блока
        let speed = 0.3 + spin * 0.05 * 0.25;
        assert!((bump.speed - speed).abs() < 0.01, "поворот {yaw}, вращение {spin}: {} вместо {speed}", bump.speed);
        // импульс вдоль нормали с плечом 1/4: 1/m + r²/I, где у куба I = m·a²/6
        let yields = (1.0 + 0.25 * 0.25 * 6.0 / 4.0) / mass;
        assert!((bump.yields / yields - 1.0).abs() < 0.1, "поворот {yaw}, вращение {spin}: {} вместо {yields}", bump.yields);
    }
}

/// Какой рельеф нужен, перенос говорит сам: остальной ничего в ответе не меняет, сколько бы блоков за тик ни пролетел корабль.
#[test]
fn carry_names_the_terrain_it_needs() {
    let (hits, fast) = (AtomicUsize::new(0), AtomicUsize::new(0));
    in_parallel(400, |round| {
        let mut r = Random::new(8200 + round as u64);
        let mut w = empty();
        // палуба со стеной на корме: на одной едут, другая толкает
        let mut cells = deck(5);
        cells.extend((1..4).flat_map(|y| (-5..5).map(move |z| ([-5, y, z], STONE))));
        let id = driven(&mut w, &cells, [0; 3], turn(r.signed() as f32 * 180.0, r.signed() as f32 * 20.0, r.signed() as f32 * 20.0));
        let place = [r.signed() * 4.5, 1.31, r.signed() * 4.5];
        let mut who = put(&w, id, player([0; 3]), at(place[0], place[1], place[2]));
        go(&w, &mut who, [0.0, GRAVITY, 0.0]);
        let far = [0.3, 3.0, 45.0][round % 3];
        let way = [r.signed(), r.signed() * 0.5, r.signed()].map(|c| c * far);
        // глыбы на пути, но не там, где существо уже стоит
        let from = blocks(who.feet);
        let mut rocks: Vec<[[f32; 3]; 2]> = Vec::new();
        while rocks.len() < 300 {
            let part = r.signed().abs() * 1.2;
            let low = [0, 1, 2].map(|i| (from[i] + way[i] * part + r.signed() * (2.0 + far * 0.2)).floor() as f32);
            let clear = (0..3).any(|i| low[i] as f64 > from[i] + [0.4, 1.9, 0.4][i] || (low[i] as f64) < from[i] - [1.4, 1.1, 1.4][i]);
            if clear {
                rocks.push([low, low.map(|c| c + 1.0)]);
            }
        }
        let body = w.body_mut(id).unwrap();
        let pose = body.pose();
        body.drive(Pose { at: add(pose.at, at(way[0], way[1], way[2])), rot: turn(r.signed() as f32 * 9.0, 0.0, 0.0).after(pose.rot) });
        let all = w.carry(&who, [0.0; 3], &Around { boxes: &rocks, ..Around::default() });
        let [low, high] = all.need.map(blocks);
        let near: Vec<_> = rocks.iter().filter(|b| (0..3).all(|i| (b[0][i] as f64) < high[i] && b[1][i] as f64 > low[i])).copied().collect();
        let own = w.carry(&who, [0.0; 3], &Around { boxes: &near, ..Around::default() });
        assert_eq!((all.feet, all.footing, &all.bumps, all.drift, all.need), (own.feet, own.footing, &own.bumps, own.drift, own.need), "раунд {round}");
        let feet = blocks(own.feet);
        assert!((0..3).all(|i| low[i] <= feet[i] && feet[i] <= high[i]), "раунд {round}: {feet:?} вне {low:?}..{high:?}");
        // нужная коробка — вдоль пути, а не вокруг него
        assert!((0..3).all(|i| high[i] - low[i] <= way[i].abs() + 5.0 + far * 0.2), "раунд {round}: {low:?}..{high:?} на пути {way:?}");
        hits.fetch_add(own.bumps.iter().any(|b| b.body.is_none()) as usize, Relaxed);
        fast.fetch_add((far > 40.0 && own.footing.is_some()) as usize, Relaxed);
    });
    let (hits, fast) = (hits.into_inner(), fast.into_inner());
    assert!(hits > 100 && fast > 40, "о рельеф задели {hits} раз, на быстрой палубе устояли {fast}");
}

/// Корабль, который переставили, а не пролетел сам, никого на своём пути не сбивает и рельефа за сотни блоков не просит.
#[test]
fn a_ship_that_was_put_elsewhere_hits_nobody() {
    for (far, hits) in [(30.0, true), (300.0, false)] {
        let mut w = empty();
        let wall: Vec<_> = (0..4).flat_map(|y| (-3..3).map(move |z| ([-1, y, z], STONE))).collect();
        let id = driven(&mut w, &wall, [0; 3], Quat::IDENTITY);
        let who = player(at(5.0, 0.5, 0.0));
        w.body_mut(id).unwrap().drive(Pose { at: at(far, 0.0, 0.0), rot: Quat::IDENTITY });
        let walk = w.carry(&who, [0.0; 3], &Around::default());
        assert_eq!((!walk.bumps.is_empty(), walk.feet != who.feet), (hits, hits), "корабль сдвинулся на {far}: {walk:?}");
        let [low, high] = walk.need.map(blocks);
        assert!((0..3).all(|i| high[i] - low[i] < 40.0), "корабль сдвинулся на {far}: рельеф {low:?}..{high:?}");
    }
}

/// Сдвинули мимо движка чуть-чуть — едет дальше с нового места; переставили далеко — палуба за ним не тянется.
#[test]
fn who_was_moved_aside_rides_from_the_new_place() {
    for (by, rides) in [(0.4, true), (5.0, false)] {
        let mut w = empty();
        let id = driven(&mut w, &deck(12), [0; 3], Quat::IDENTITY);
        let mut who = player(at(0.0, 1.01, 0.0));
        tick(&w, &mut who, &mut [0.0; 3], [0.0, GRAVITY, 0.0]);
        who.feet = add(who.feet, at(0.0, 0.0, by));
        w.body_mut(id).unwrap().drive(Pose { at: at(0.7, 0.0, 0.0), rot: Quat::IDENTITY });
        let ride = w.carry(&who, [0.0; 3], &Around::default());
        let feet = blocks(ride.feet);
        assert!((feet[2] - by).abs() < 1e-4 && (feet[0] - if rides { 0.7 } else { 0.0 }).abs() < 1e-3, "сдвиг {by}: {feet:?}");
        assert_eq!(ride.footing.is_some(), rides);
    }
}

/// Подпрыгнуть можно и вплотную к нависшей стене: она лишь отводит в сторону. А пологий потолок останавливает.
#[test]
fn jumps_along_a_leaning_wall() {
    for lean in [0.0f32, 2.0, 15.0, 35.0] {
        let mut w = empty();
        driven(&mut w, &deck(16), [0; 3], Quat::IDENTITY);
        let wall: Vec<_> = (-3..8).flat_map(|y| (-4..4).map(move |z| ([-1, y, z], STONE))).collect();
        // стена кренится на существо вокруг своего низа
        driven(&mut w, &wall, at(1.0, 1.0, 0.0), turn(0.0, 0.0, -lean));
        let mut who = player(at(3.0 + 6.0 * (lean / 30.0) as f64, 1.01, 0.0));
        assert!(!go(&w, &mut who, [-9.0, GRAVITY, 0.0]).bumps.is_empty(), "крен {lean}: до стены не дошёл");
        let from = blocks(who.feet);
        let walk = go(&w, &mut who, [0.0, 0.4, 0.0]);
        let gone = [0, 1].map(|i| blocks(who.feet)[i] - from[i]);
        // путь вверх, спроецированный на стену
        let (sin, cos) = (lean as f64).to_radians().sin_cos();
        assert!((gone[0] - 0.4 * sin * cos).abs() < 2e-3 && (gone[1] - 0.4 * cos * cos).abs() < 2e-3, "крен {lean}: {gone:?}, {:?}", walk.bumps);
    }
    let mut w = empty();
    driven(&mut w, &deck(6), at(0.0, 2.0, 0.0), turn(0.0, 0.0, 30.0));
    let mut who = player(at(0.0, -1.0, 0.0));
    go(&w, &mut who, [0.0, 3.0, 0.0]);
    assert!(blocks(who.feet)[0].abs() < 1e-6 && blocks(who.feet)[1] < 0.2, "потолок не остановил: {:?}", blocks(who.feet));
}

/// Чужая конструкция, которую игрок видел в другом месте, его шагу не мешает, но толчок плечом получает. Палуба под ним держит.
#[test]
fn a_step_made_elsewhere_goes_through() {
    let mut w = empty();
    let mut floor = deck(4);
    floor.push(([3, 1, 0], STONE));
    let ship = driven(&mut w, &floor, [0; 3], Quat::IDENTITY);
    let wall = driven(&mut w, &brick([1, 3, 3], STONE), at(1.0, 1.0, -1.5), Quat::IDENTITY);
    let mut who = player(at(0.0, 1.01, 0.0));
    go(&w, &mut who, [0.0, GRAVITY, 0.0]);
    let blocked = w.walk(&who, [2.0, GRAVITY, 0.0], &Around::default());
    assert!((blocks(blocked.feet)[0] - 0.7).abs() < 0.01, "{:?}", blocks(blocked.feet));
    let through = w.walk(&who, [2.0, GRAVITY, 0.0], &Around { through: &[wall], ..Around::default() });
    let feet = blocks(through.feet);
    assert!((feet[0] - 2.0).abs() < 1e-3 && (feet[1] - 1.0).abs() < 2e-3, "{feet:?}");
    assert!(through.footing.is_some_and(|f| f.body == Some(ship)));
    assert!(through.bumps.iter().any(|b| b.body == Some(wall) && b.normal[0] < -0.99), "{:?}", through.bumps);
    // а своя надстройка по-прежнему останавливает
    let own = w.walk(&who, [4.0, GRAVITY, 0.0], &Around { through: &[wall], ..Around::default() });
    assert!((blocks(own.feet)[0] - 2.7).abs() < 0.01, "{:?}", blocks(own.feet));
}

/// Рельеф из коробок игры сильнее конструкции: ни палуба, ни шаг не вдавят в скалу.
#[test]
fn terrain_does_not_give_way() {
    let mut w = empty();
    let id = driven(&mut w, &deck(4), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    let rock = [[[2.0, -2.0, -8.0], [6.0, 8.0, 8.0]]];
    let around = Around { base: [0; 3], boxes: &rock, ..Around::default() };
    let mut who = player(at(0.0, 1.01, 0.0));
    for n in 1..80 {
        w.body_mut(id).unwrap().drive(Pose { at: at(n as f64 * 0.1, 0.0, 0.0), rot: Quat::IDENTITY });
        let ride = w.carry(&who, [0.0; 3], &around);
        moved(&mut who, ride);
        let walk = w.walk(&who, [0.1, GRAVITY, 0.05], &around);
        moved(&mut who, walk);
        assert!(blocks(who.feet)[0] <= 1.7 + 1e-6, "{:?}", blocks(who.feet));
    }
    assert!(blocks(who.feet)[0] > 1.69 && blocks(who.feet)[2] > 3.0, "{:?}", blocks(who.feet));
}

/// У края мира существо идёт бит в бит так же, как у нуля.
/// Стена с любым наклоном толкает стоящего и прижимает его к полу, а в пол не вдавливает: игра прощает только 1e-5 блока.
#[test]
fn a_leaning_wall_does_not_press_into_the_floor() {
    let pressed = AtomicUsize::new(0);
    in_parallel(400, |round| {
        let mut r = Random::new(8800 + round as u64);
        let mut w = empty();
        let wall: Vec<_> = (-1..4).flat_map(|y| (-3..3).map(move |z| ([0, y, z], STONE))).collect();
        let (lean, speed) = (r.signed() as f32 * 35.0, 0.1 + 0.95 * r.signed().abs() as f32);
        let pose = |far: f64| Pose { at: at(far, -0.4 * r_part(round), 0.0), rot: turned([0.0, 0.0, 1.0], lean) };
        let id = driven(&mut w, &wall, pose(-3.0).at, pose(-3.0).rot);
        let floor = [[[-40.0f32, -1.0, -20.0], [80.0, 0.0, 20.0]]];
        let around = Around { base: [0; 3], boxes: &floor, through: &[] };
        let mut who = player(at(0.4, 0.0, 0.0));
        let mut drift = [0.0; 3];
        for n in 0..60 {
            w.body_mut(id).unwrap().drive(pose(-3.0 + speed as f64 * n as f64));
            let walk = w.carry(&who, drift, &around);
            drift = walk.drift;
            pressed.fetch_add(walk.bumps.iter().any(|b| b.body.is_some() && b.normal[1] < -0.1) as usize, Relaxed);
            let walk = moved(&mut who, walk);
            let low = blocks(who.feet)[1];
            assert!(low >= -5e-7, "раунд {round}, тик {n}: стена под {lean:.0}° вдавила на {:.7}, {:?}", -low, walk.bumps);
            let walk = w.walk(&who, [0.0, GRAVITY, 0.0], &around);
            moved(&mut who, walk);
            let low = blocks(who.feet)[1];
            assert!(low >= -5e-7, "раунд {round}, тик {n}: шаг увёл в пол на {:.7}", -low);
        }
    });
    assert!(pressed.load(Relaxed) > 1000, "стены почти не прижимали: {}", pressed.load(Relaxed));
}

/// Доля 0..1, своя у каждого раунда.
fn r_part(round: usize) -> f64 {
    (round * 37 % 100) as f64 / 100.0
}

#[test]
fn walking_far_from_zero_gives_the_same_bits() {
    let path = |by: [i32; 3]| {
        let mut w = empty();
        let mut cells = deck(8);
        cells.extend((-8..8).flat_map(|x| (1..3).map(move |y| ([x, y, 4], if y == 1 { SLAB } else { STONE }))));
        driven(&mut w, &cells, far([0; 3], by), turn(25.0, 12.0, -7.0));
        let mut who = player(far(at(0.0, 3.0, 0.0), by));
        for n in 0..120 {
            let way = n as f32 * 0.07;
            go(&w, &mut who, [way.cos() * 0.25, GRAVITY * (1.0 + n as f32 % 9.0), way.sin() * 0.25]);
        }
        let from = far([0; 3], by);
        ([0, 1, 2].map(|i| who.feet[i] - from[i]), who.footing.map(|f| f.local))
    };
    assert_eq!(path([0; 3]), path([29_900_000, 0, -29_900_000]));
}

/// Приземление качает плот: импульс существа не пропадает.
#[test]
fn landing_pushes_the_raft() {
    let mut w = empty();
    let id = body(&mut w, &brick([3, 1, 3], WOOL), at(-1.5, 0.0, -1.5), Quat::IDENTITY);
    let push = w.tread(id, at(0.0, 1.0, 0.0), [0.0, 1.0, 0.0], [0.0, -8.0, 0.0], 70.0);
    let v = w.body(id).unwrap().velocity[1];
    // после удара без отскока оба идут вместе
    assert!((push - 90.0 * v.abs()).abs() < 0.01 && (70.0 * 8.0 - push - 70.0 * v.abs()).abs() < 0.01, "импульс {push}, скорость {v}");
}

/// Место свободно ровно тогда, когда ни одна точка коробки не лежит в блоке. Сверка с перебором точек на повёрнутых решётках.
#[test]
fn a_place_is_free_only_when_no_block_is_in_it() {
    let (free, taken) = (AtomicUsize::new(0), AtomicUsize::new(0));
    in_parallel(120, |round| {
        let mut random = Random::new(900 + round as u64);
        let mut w = empty();
        let cells: Vec<([i32; 3], u32)> = (0..30).map(|_| ([0; 3].map(|_| random.range(-2, 3) as i32), STONE)).collect();
        let rot = turn(random.signed() as f32 * 3.0, random.signed() as f32 * 3.0, random.signed() as f32 * 3.0);
        let id = driven(&mut w, &cells, [0; 3], rot);
        let frame = w.body(id).unwrap().frame();
        for _ in 0..20 {
            let low = [0; 3].map(|_| random.signed() * 4.0);
            let size = [0; 3].map(|_| 0.7 + random.signed() * 0.5);
            // есть ли блок в коробке, сжатой со всех сторон на `shrink`
            let taken_by_points = |shrink: f64| {
                let n = 12;
                (0..(n + 1) * (n + 1) * (n + 1)).any(|at| {
                    let step = [at % (n + 1), at / (n + 1) % (n + 1), at / (n + 1) / (n + 1)];
                    let point = [0, 1, 2].map(|i| ((low[i] + shrink + (size[i] - 2.0 * shrink) * step[i] as f64 / n as f64) * BLOCK as f64) as i64);
                    let cell = frame.local(point).map(|c| (c >> 32) as i32);
                    cells.iter().any(|(c, _)| *c == cell)
                })
            };
            let corner = |part: f64| [0, 1, 2].map(|i| ((low[i] + size[i] * part) * BLOCK as f64) as i64);
            if w.fits(corner(0.0), corner(1.0)) {
                free.fetch_add(1, Relaxed);
                assert!(!taken_by_points(0.01), "сцена {round}: движок сказал «свободно», а в коробке блок");
            } else {
                taken.fetch_add(1, Relaxed);
                // угол блока может пройти между точками, раздутая коробка его поймает
                assert!(taken_by_points(-0.06), "сцена {round}: движок сказал «занято», а рядом с коробкой пусто");
            }
        }
    });
    let (free, taken) = (free.into_inner(), taken.into_inner());
    assert!(free > 300 && taken > 300, "сцены однобокие: свободно {free}, занято {taken}");
}
