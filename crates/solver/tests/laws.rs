//! Законы для случайных задач и для самых тяжёлых случаев. Ответ проверяет отдельный код, а не решатель.

use solver::crew::{Crew, Work};
use solver::laws::{judge, outside};
use solver::newton::{Report, Settings, Solver, FIRMNESS, GIVE, PROMISE};
use solver::problem::{Allowed, Inertia, Problem, Row};
use solver::small::{cross, dot3, V3, V6};
use std::sync::{Arc, Mutex};
use std::thread::{sleep, spawn, JoinHandle};
use std::time::Duration;

struct Random(u64);

impl Random {
    fn next(&mut self) -> u64 {
        self.0 = self.0.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = self.0;
        z = (z ^ z >> 30).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ z >> 27).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^ z >> 31
    }

    fn unit(&mut self) -> f32 {
        (self.next() >> 40) as f32 / (1u64 << 24) as f32
    }

    fn signed(&mut self) -> f32 {
        self.unit() * 2.0 - 1.0
    }

    fn below(&mut self, n: usize) -> usize {
        (self.next() % n as u64) as usize
    }

    fn vector(&mut self, size: f32) -> V3 {
        [self.signed() * size, self.signed() * size, self.signed() * size]
    }

    fn direction(&mut self) -> V3 {
        loop {
            let v = self.vector(1.0);
            let l = dot3(&v, &v).sqrt();
            if l > 0.1 && l < 1.0 {
                return v.map(|c| c / l);
            }
        }
    }
}

const AXES: [V3; 3] = [[1.0, 0.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0]];
const TICK: f32 = 0.0125;
const DOWN: f32 = -10.0 * TICK;

/// Кирпич массой `kg` и сторонами `size`.
fn brick(kg: f32, size: V3) -> Inertia {
    let part = |a: usize, b: usize| 1.0 / (kg / 12.0 * (size[a] * size[a] + size[b] * size[b])).sqrt();
    Inertia { mass: 1.0 / kg.sqrt(), spin: [part(1, 2), part(2, 0), part(0, 1)], axes: AXES, medium: None }
}

fn across(n: &V3) -> (V3, V3) {
    let side = if n[0].abs() < 0.7 { [1.0, 0.0, 0.0] } else { [0.0, 1.0, 0.0] };
    let t = cross(n, &side);
    let l = dot3(&t, &t).sqrt();
    let t = t.map(|c| c / l);
    (t, cross(n, &t))
}

fn row(target: f32, stiffness: f32) -> Row {
    Row::rigid(target, stiffness, 0.0, f32::NEG_INFINITY, f32::INFINITY)
}

struct Scene {
    bodies: Vec<Inertia>,
    problem: Problem,
    links: Vec<(u32, u32)>,
}

impl Scene {
    fn new() -> Scene {
        Scene { bodies: Vec::new(), problem: Problem::default(), links: Vec::new() }
    }

    fn body(&mut self, inertia: Inertia, linear: V3, angular: V3) -> u32 {
        self.problem.free.push(inertia.pack(&linear, &angular));
        self.bodies.push(inertia);
        self.bodies.len() as u32 - 1
    }

    fn rows(&self, on: &[(u32, V3)], directions: &[V3]) -> Vec<V6> {
        let mut arms = Vec::new();
        for d in directions {
            for (k, (body, arm)) in on.iter().enumerate() {
                let r = self.bodies[*body as usize].point(d, arm);
                arms.push(if k == 0 { r } else { r.map(|c| -c) });
            }
        }
        arms
    }

    /// Опора: нормаль — к первому телу. Плечи — от центров масс.
    fn contact(&mut self, on: &[(u32, V3)], normal: V3, target: f32, grip: f32) {
        let (t, s) = across(&normal);
        let arms = self.rows(on, &[normal, t, s]);
        let n = on.len();
        let normal = Problem::felt_mass(&arms[..n]) * FIRMNESS;
        let side = Problem::felt_mass(&arms[n..2 * n]).min(Problem::felt_mass(&arms[2 * n..])) * FIRMNESS;
        let bodies: Vec<u32> = on.iter().map(|p| p.0).collect();
        let press = Row { low: 0.0, ..row(target, normal) };
        self.problem.add(Allowed::contact(grip), &bodies, &[press, row(0.0, side), row(0.0, side)], &arms);
        self.link(&bodies);
    }

    /// Последняя опора становится липкой: держит тело с импульсом до `hold`.
    fn glue(&mut self, hold: f32) {
        let first = self.problem.rows.len() - 3;
        self.problem.rows[first].low = -hold;
    }

    /// Шаровой шарнир.
    fn ball(&mut self, on: &[(u32, V3)]) {
        let arms = self.rows(on, &AXES);
        let n = on.len();
        let rows: Vec<Row> = (0..3).map(|i| row(0.0, Problem::felt_mass(&arms[i * n..][..n]) * FIRMNESS)).collect();
        let bodies: Vec<u32> = on.iter().map(|p| p.0).collect();
        self.problem.add(Allowed::Ranges, &bodies, &rows, &arms);
        self.link(&bodies);
    }

    fn link(&mut self, bodies: &[u32]) {
        for (i, &a) in bodies.iter().enumerate() {
            for &b in &bodies[..i] {
                self.links.push((a.min(b), a.max(b)));
            }
        }
        self.links.sort_unstable();
        self.links.dedup();
    }

    /// Где стоят тела, пока делят кучу: в кубе, как в [`crowd`]. Остальным кучам всё равно: они малы.
    fn places(&self) -> Vec<[i32; 3]> {
        let side = (1..).find(|n| n * n * n >= self.bodies.len()).unwrap_or(1);
        (0..self.bodies.len()).map(|i| [i % side, i / (side * side), i / side % side].map(|c| c as i32)).collect()
    }

    fn solve(&mut self) -> (Vec<V6>, Report) {
        self.solve_with(&Settings::default())
    }

    fn solve_with(&mut self, settings: &Settings) -> (Vec<V6>, Report) {
        self.solve_together(settings, None)
    }

    fn solve_together(&mut self, settings: &Settings, crew: Option<&dyn Crew>) -> (Vec<V6>, Report) {
        self.solve_by(&mut Solver::default(), settings, crew)
    }

    fn solve_by(&mut self, solver: &mut Solver, settings: &Settings, crew: Option<&dyn Crew>) -> (Vec<V6>, Report) {
        let masses: Vec<f32> = self.bodies.iter().map(|b| b.mass).collect();
        let mut y = Vec::new();
        solver.begin(&self.problem, &self.links, &self.places());
        let report = solver.solve(&mut self.problem, &masses, &mut y, settings, crew);
        (y, report)
    }

    fn speed(&self, body: u32, y: &[V6]) -> (V3, V3) {
        self.bodies[body as usize].unpack(&y[body as usize])
    }

    /// Проверка законов: свидетельство точности, разрешённые импульсы, энергия.
    fn check(&self, y: &[V6], limit: f64) {
        let masses: Vec<f32> = self.bodies.iter().map(|b| b.mass).collect();
        let verdict = judge(&self.problem, &masses, y);
        assert!(verdict.error() < limit + 4.0 * verdict.grain, "ошибка скорости {verdict:?}");
        assert!(outside(&self.problem) < 1e-6, "запрещённый импульс");
        let kilos: f64 = self.bodies.iter().map(|b| 1.0 / (b.mass * b.mass) as f64).sum();
        let slack = 1e-5 * verdict.energy_before + (verdict.error() * kilos.sqrt()) * verdict.energy_after.sqrt() * 2.0 + 1e-6;
        assert!(verdict.energy_after <= verdict.energy_before + verdict.allowance + slack, "энергия из ничего: {verdict:?}");
    }
}

#[test]
fn random_heaps_obey_the_laws() {
    let mut r = Random(1);
    let (mut guesses, mut sweeps, mut factorings, mut rounds, mut strained, mut most) = (0, 0, 0, 0, 0, 0);
    for round in 0..400 {
        let mut s = Scene::new();
        let count = 1 + r.below(12);
        for _ in 0..count {
            let kg = 10f32.powf(1.0 + r.unit() * 4.0);
            let size = [0.5 + r.unit() * 3.0, 0.5 + r.unit() * 3.0, 0.5 + r.unit() * 3.0];
            let (v, w) = (r.vector(6.0), r.vector(3.0));
            s.body(brick(kg, size), v, w);
        }
        for _ in 0..count * 3 {
            let a = r.below(count) as u32;
            let b = r.below(count) as u32;
            let mut on = vec![(a, r.vector(1.5))];
            if b != a {
                on.push((b, r.vector(1.5)));
            }
            if r.unit() < 0.7 {
                let kg = 1.0 / (s.bodies[a as usize].mass * s.bodies[a as usize].mass);
                let (n, target, grip) = (r.direction(), r.signed() * 2.0, r.unit() * kg * 3.0);
                s.contact(&on, n, target, grip);
                if r.unit() < 0.3 {
                    s.glue(r.unit() * kg * 2.0);
                }
            } else {
                s.ball(&on);
            }
        }
        let (y, report) = s.solve();
        assert!(report.solved, "раунд {round}: {report:?}");
        s.check(&y, 5e-4);
        guesses += report.guesses;
        sweeps += report.sweeps;
        rounds += report.rounds;
        strained += report.strained;
        factorings += report.factorings;
        most = most.max(report.factorings);
    }
    let mean = |n: u32| n as f32 / 400.0;
    println!(
        "в среднем догадок {:.1}, проходов {:.1}, разложений {:.1} (больше всего {most}), раундов {:.1}, спорящих связей {:.1}",
        mean(guesses),
        mean(sweeps),
        mean(factorings),
        mean(rounds),
        mean(strained)
    );
}

#[test]
fn force_between_bodies_is_mutual() {
    let mut r = Random(2);
    for _ in 0..100 {
        let mut s = Scene::new();
        let count = 2 + r.below(6);
        for _ in 0..count {
            let kg = 10f32.powf(1.0 + r.unit() * 3.0);
            let (v, w) = (r.vector(5.0), r.vector(2.0));
            s.body(brick(kg, [1.0, 2.0, 1.0]), v, w);
        }
        for b in 1..count as u32 {
            let a = r.below(b as usize) as u32;
            let (p, q) = (r.vector(1.0), r.vector(1.0));
            if r.unit() < 0.5 {
                s.ball(&[(a, p), (b, q)]);
            } else {
                let n = r.direction();
                s.contact(&[(a, p), (b, q)], n, r.unit(), 50.0);
            }
        }
        let bodies = s.bodies.clone();
        let total = |list: &[V6]| {
            let mut sum = [0.0f64; 3];
            for (b, y) in bodies.iter().zip(list) {
                for i in 0..3 {
                    sum[i] += y[i] as f64 / b.mass as f64;
                }
            }
            sum
        };
        let before = total(&s.problem.free);
        let size: f64 = bodies.iter().map(|b| 5.0 / (b.mass * b.mass) as f64).sum();
        let (y, _) = s.solve();
        let after = total(&y);
        for i in 0..3 {
            assert!((after[i] - before[i]).abs() < size * 2e-5, "импульс из ничего: {before:?} → {after:?}");
        }
    }
}

/// Четыре угла днища.
fn corners(half: f32) -> [(f32, f32); 4] {
    [(-half, -half), (half, -half), (half, half), (-half, half)]
}

#[test]
fn heavy_ship_rests_on_a_light_part() {
    // корабль в 10 000 тонн стоит на детали в 10 кг, деталь — на земле
    for heavy in [1e3, 1e5, 1e7f32] {
        for grip in [0.0, 1.0] {
            let mut s = Scene::new();
            let part = s.body(brick(10.0, [1.0; 3]), [0.0, DOWN, 0.0], [0.0; 3]);
            let ship = s.body(brick(heavy, [9.0; 3]), [0.0, DOWN, 0.0], [0.0; 3]);
            for (x, z) in corners(0.5) {
                s.contact(&[(part, [x, -0.5, z])], [0.0, 1.0, 0.0], 0.0, grip * heavy * 0.05);
                s.contact(&[(ship, [x, -4.5, z]), (part, [x, 0.5, z])], [0.0, 1.0, 0.0], 0.0, grip * heavy * 0.05);
            }
            let (y, report) = s.solve();
            let (ship_speed, part_speed) = (s.speed(ship, &y).0[1], s.speed(part, &y).0[1]);
            println!("масса {heavy:e}, трение {grip}: корабль {ship_speed:.5}, деталь {part_speed:.5}, {report:?}");
            s.check(&y, 5e-4);
            assert!(ship_speed.abs() < 0.08 && part_speed.abs() < 0.08, "проседает");
            let load: f32 = s.problem.groups.iter().filter(|g| g.count == 1).map(|g| s.problem.rows[g.first_row as usize].push).sum();
            let weight = (heavy + 10.0) * -DOWN;
            assert!((load / weight - 1.0).abs() < 0.6, "земля держит {load}, нужно {weight}");
        }
    }
}

#[test]
fn long_chain_holds_a_heavy_load() {
    // сто звеньев по 20 кг, на конце 50 тонн: груз виден креплению за один шаг
    let mut s = Scene::new();
    let links = 100;
    let mut last = None;
    for i in 0..links {
        let kg = if i == links - 1 { 50_000.0 } else { 20.0 };
        let b = s.body(brick(kg, [0.3, 1.0, 0.3]), [0.0, DOWN, 0.0], [0.0; 3]);
        match last {
            None => s.ball(&[(b, [0.0, 0.5, 0.0])]),
            Some(up) => s.ball(&[(b, [0.0, 0.5, 0.0]), (up, [0.0, -0.5, 0.0])]),
        }
        last = Some(b);
    }
    let (y, report) = s.solve();
    s.check(&y, 5e-4);
    let speed = s.speed(links - 1, &y).0[1];
    let load = s.problem.rows[s.problem.groups[0].first_row as usize + 1].push;
    println!("груз {speed:.5}, крепление держит {load:.0} из {:.0}, {report:?}", (50_000.0 + 99.0 * 20.0) * -DOWN);
    assert!(speed.abs() < 0.08);
    assert!((load / ((50_000.0 + 99.0 * 20.0) * -DOWN) - 1.0).abs() < 0.6);
}

/// Пружины одна под другой, между ними тела: точный ответ известен из прогонки в двойной точности. Как бы туга ни была пружина и как бы
/// ни было легко тело на ней, её сила — ровно та, что велит жёсткость.
#[test]
fn stiff_springs_give_exactly_what_they_should() {
    for (light, heavy, firm) in [(10.0, 1e3, 1e2), (10.0, 1e5, 1e4), (10.0, 5e6, 1e5), (1.0, 1e6, 1e6), (300.0, 300.0, 1e7), (2.0, 1e7, 3e5)] {
        let mut s = Scene::new();
        let kilos = [light, light, heavy];
        // на столько каждая уже растянута: с такой скоростью она хочет сойтись
        let wishes = [0.02f32, -0.01, 0.03];
        let bodies: Vec<u32> = kilos.iter().map(|&kg| s.body(brick(kg, [1.0; 3]), [0.0, DOWN, 0.0], [0.0; 3])).collect();
        for (i, wish) in wishes.into_iter().enumerate() {
            let on: Vec<(u32, V3)> = if i == 0 { vec![(bodies[0], [0.0; 3])] } else { vec![(bodies[i], [0.0; 3]), (bodies[i - 1], [0.0; 3])] };
            let arms = s.rows(&on, &AXES[1..2]);
            let row = Row::spring(wish, firm, Problem::felt_mass(&arms) * FIRMNESS, 0.0, f32::NEG_INFINITY, f32::INFINITY);
            let on: Vec<u32> = on.iter().map(|p| p.0).collect();
            s.problem.add(Allowed::Ranges, &on, &[row], &arms);
            s.link(&on);
        }
        let (y, report) = s.solve();
        s.check(&y, 5e-4);
        // m·(v − v₀) = p[i] − p[i + 1], p[i] = K·(b − (v[i] − v[i − 1]))
        let (k, m) = (firm as f64, kilos.map(|kg| kg as f64));
        let mut a = [[0.0f64; 4]; 3];
        for i in 0..3 {
            a[i][i] += m[i] + k;
            a[i][3] += m[i] * DOWN as f64 + k * wishes[i] as f64;
            if i > 0 {
                a[i][i - 1] -= k;
                a[i - 1][i] -= k;
                a[i - 1][i - 1] += k;
                a[i - 1][3] -= k * wishes[i] as f64;
            }
        }
        for i in 0..3 {
            for j in i + 1..3 {
                let part = a[j][i] / a[i][i];
                (0..4).for_each(|c| a[j][c] -= part * a[i][c]);
            }
        }
        let mut v = [0.0f64; 3];
        for i in (0..3).rev() {
            v[i] = (a[i][3] - (i + 1..3).map(|c| a[i][c] * v[c]).sum::<f64>()) / a[i][i];
        }
        let speeds = bodies.iter().map(|&b| s.speed(b, &y).0[1] as f64).collect::<Vec<_>>();
        let pulls = (0..3).map(|i| k * (wishes[i] as f64 - v[i] + if i > 0 { v[i - 1] } else { 0.0 })).collect::<Vec<_>>();
        println!("{light}·{light}·{heavy} кг, пружина {firm:.0e}: скорости {speeds:.5?}, точно {v:.5?}; {report:?}");
        for i in 0..3 {
            assert!((speeds[i] - v[i]).abs() < 2e-3, "тело {i}: {} вместо {}", speeds[i], v[i]);
            let push = s.problem.rows[i].push as f64;
            assert!((push - pulls[i]).abs() < 0.01 * pulls[2].abs() + 2e-3 * light as f64 * FIRMNESS as f64, "пружина {i}: {push:.0} вместо {:.0}", pulls[i]);
        }
    }
}

#[test]
fn glue_holds_up_to_its_strength() {
    // блок прилип к потолку четырьмя углами; каждый держит `share` четверти веса
    for (share, falls) in [(4.0, false), (1.05, false), (0.9, true), (0.0, true)] {
        let mut s = Scene::new();
        let kg = 2600.0;
        let b = s.body(brick(kg, [1.0; 3]), [0.0, DOWN, 0.0], [0.0; 3]);
        let weight = kg * -DOWN;
        for (x, z) in corners(0.5) {
            s.contact(&[(b, [x, 0.5, z])], [0.0, -1.0, 0.0], 0.0, 0.0);
            s.glue(share * weight / 4.0);
        }
        let (y, _) = s.solve();
        s.check(&y, 5e-4);
        let want = if falls { DOWN * (1.0 - share) } else { 0.0 };
        assert!((s.speed(b, &y).0[1] - want).abs() < 6e-3, "держит {share} веса: скорость {} вместо {want}", s.speed(b, &y).0[1]);
    }
}

#[test]
fn block_on_a_slope_obeys_coulomb() {
    // сила прижатия известна из прошлого шага, поэтому предел трения точный
    for degrees in [5.0, 20.0, 30.0, 34.0, 38.0, 60.0f32] {
        let (sin, cos) = degrees.to_radians().sin_cos();
        let friction = 0.7; // держит до 35°
        let mut s = Scene::new();
        let kg = 800.0;
        let normal = [-sin, cos, 0.0];
        let b = s.body(brick(kg, [1.0; 3]), [0.0, DOWN, 0.0], [0.0; 3]);
        let press = kg * -DOWN * cos;
        for (x, z) in corners(0.5) {
            let along = [cos, sin, 0.0];
            let arm = [0, 1, 2].map(|i| along[i] * x + [0.0, 0.0, z][i] - normal[i] * 0.5);
            s.contact(&[(b, arm)], normal, 0.0, friction * press / 4.0);
        }
        // углы нагружены по-разному, поэтому считаем до установления: прижатие каждого угла берём из прошлого решения
        let mut y = Vec::new();
        for turn in 0..40 {
            if turn > 0 {
                s.problem.accept(GIVE);
                for g in 0..s.problem.groups.len() {
                    let press = s.problem.rows[s.problem.groups[g].first_row as usize].push;
                    s.problem.groups[g].allowed = Allowed::contact(friction * press);
                }
            }
            y = s.solve().0;
        }
        s.check(&y, 5e-4);
        let v = s.speed(b, &y).0;
        let slide = -(v[0] * cos + v[1] * sin);
        let want = (-DOWN * (sin - friction * cos)).max(0.0);
        println!("{degrees}°: скользит {slide:.5}, должно {want:.5}");
        assert!((slide - want).abs() < 2e-3);
    }
}

/// Куб из ящиков 5×5×5: каждый стоит на нижнем четырьмя углами и касается соседей боками. `kilos` — сколько весит ящик на этом этаже.
fn crowd(r: &mut Random, side: usize, kilos: impl Fn(usize, &mut Random) -> f32, rush: f32) -> Scene {
    let mut s = Scene::new();
    let (floor, count) = (side * side, side * side * side);
    let place = |x: usize, y: usize, z: usize| (y * floor + z * side + x) as u32;
    for i in 0..count {
        let (v, w) = (r.vector(rush), r.vector(rush * 0.5));
        s.body(brick(kilos(i / floor, r), [1.0; 3]), [v[0], v[1] + DOWN, v[2]], w);
    }
    for (x, y, z) in (0..count).map(|i| (i % side, i / floor, i / side % side)) {
        let me = place(x, y, z);
        for (a, b) in corners(0.5) {
            let mut on = vec![(me, [a, -0.5, b])];
            if y > 0 {
                on.push((place(x, y - 1, z), [a, 0.5, b]));
            }
            s.contact(&on, [0.0, 1.0, 0.0], 0.0, 0.0);
        }
        for half in [-0.5, 0.5] {
            if x > 0 {
                s.contact(&[(me, [-0.5, half, 0.0]), (place(x - 1, y, z), [0.5, half, 0.0])], [1.0, 0.0, 0.0], 0.0, 0.0);
            }
            if z > 0 {
                s.contact(&[(me, [0.0, half, -0.5]), (place(x, y, z - 1), [0.0, half, 0.5])], [0.0, 0.0, 1.0], 0.0, 0.0);
            }
        }
    }
    // трение — за прижатием, каким бы оно ни вышло
    for group in &mut s.problem.groups {
        group.allowed = Allowed::Contact { hold: 0.0, rub: 0.6, press: 0.0 };
    }
    s
}

/// Сколько держит земля.
fn load(s: &Scene) -> f32 {
    s.problem.groups.iter().filter(|g| g.count == 1).map(|g| s.problem.rows[g.first_row as usize].push).sum()
}

/// Большую кучу решают приближённо, но честно: скорости отвечают импульсам, импульсы разрешены, а худшая связь нарушена не сильнее
/// обещанного.
#[test]
fn a_crowd_is_solved_roughly_but_honestly() {
    let mut r = Random(5);
    let mut worst = 0.0f64;
    for round in 0..40 {
        let rush = [0.0, 0.05, 1.0, 10.0][round % 4];
        // во второй половине тяжёлое вперемешку с лёгким
        let mut s = crowd(&mut r, 5, |_, r| if round < 20 { 1000.0 + 2000.0 * r.unit() } else { 10f32.powf(1.0 + 3.5 * r.unit()) }, rush);
        let (y, report) = s.solve();
        assert!(report.solved && report.loose, "{report:?}");
        assert_eq!(report.guesses > 0, round >= 20, "раунд {round}: {report:?}");
        let masses: Vec<f32> = s.bodies.iter().map(|b| b.mass).collect();
        let verdict = judge(&s.problem, &masses, &y);
        assert!(outside(&s.problem) < 1e-6 && verdict.imbalance < 8.0 * verdict.grain, "раунд {round}: {verdict:?}");
        assert!(verdict.miss < PROMISE * report.error as f64 + 8.0 * verdict.grain, "раунд {round}: {verdict:?}, {report:?}");
        assert!(verdict.energy_after <= verdict.energy_before * (1.0 + 1e-5) + 1e-3, "раунд {round}: {verdict:?}");
        worst = worst.max(verdict.miss / (report.error as f64).max(1e-6));
    }
    println!("нарушено не больше {worst:.2} от обещанного");
}

/// Мимо опор, которые ничего не держат, проходы не считая идут дальше. Липкая и та, чей предел трения задан заранее, держат и без прижатия,
/// хотя тело от них уходит: груда без земли падает, а её верхний этаж висит — одни ящики на клею, другие на трении.
#[test]
fn a_touch_that_pulls_is_not_passed_by() {
    let mut s = crowd(&mut Random(8), 5, |_, _| 1000.0, 0.0);
    for group in s.problem.groups.iter().filter(|group| group.count == 1) {
        s.problem.rows[group.first_row as usize].target = -1e6;
    }
    let weight = 1000.0 * -DOWN;
    let sticky = |body: u32| body % 2 == 0;
    for body in 100..125 {
        for (x, z) in corners(0.5) {
            if sticky(body) {
                s.contact(&[(body, [x, 0.5, z])], [0.0, -1.0, 0.0], 0.0, 0.0);
                s.glue(weight);
            } else {
                // стенки по бокам ящика не касаются, но трутся
                s.contact(&[(body, [x, 0.0, z])], [-2.0 * x, 0.0, 0.0], -1e6, weight);
            }
        }
    }
    let (y, report) = s.solve_with(&Settings { loose: 1e-4, passes: 200, ..Settings::default() });
    assert!(report.loose, "{report:?}");
    for body in 0..125 {
        let (speed, want) = (s.speed(body, &y).0[1], if body < 100 { DOWN } else { 0.0 });
        assert!((speed - want).abs() < 2e-3, "ящик {body}, липкий {}: скорость {speed} вместо {want}", sticky(body));
    }
}

/// Дать проходам время — и ответ точный.
#[test]
fn patient_passes_reach_the_exact_answer() {
    let mut r = Random(6);
    for rush in [0.0, 0.3, 5.0] {
        let mut s = crowd(&mut r, 5, |_, r| 1000.0 + 2000.0 * r.unit(), rush);
        let (y, report) = s.solve_with(&Settings { loose: 1e-4, passes: 20_000, ..Settings::default() });
        println!("скорости до {rush}: {report:?}");
        assert!(report.loose && report.sweeps < 20_000);
        // за тысячи проходов копится и округление
        s.check(&y, 1e-3);
        if rush == 0.0 {
            let weight: f32 = s.bodies.iter().map(|b| -DOWN / (b.mass * b.mass)).sum();
            assert!((load(&s) / weight - 1.0).abs() < 0.01, "земля держит {}, нужно {weight}", load(&s));
        }
    }
}

/// Тяжёлый верх на лёгком низе, и поначалу ничто его не держит. Одни проходы не донесли бы нагрузку до земли и за сотню подшагов, с
/// точными шагами хватает нескольких.
#[test]
fn a_heavy_top_on_a_light_crowd_is_held() {
    let weight = 25.0 * (30_000.0 + 400.0) * -DOWN;
    let held = |lifts: u32| {
        let mut s = crowd(&mut Random(7), 5, |floor, _| if floor == 4 { 30_000.0 } else { 100.0 }, 0.0);
        let mut steps = Vec::new();
        for _ in 0..8 {
            let (y, _) = s.solve_with(&Settings { lifts, loose: 0.003, passes: 16, ..Settings::default() });
            steps.push((load(&s) / weight, s.speed(112, &y).0[1]));
            s.problem.accept(GIVE);
            for ((free, now), body) in s.problem.free.iter_mut().zip(&y).zip(&s.bodies) {
                let falls = body.pack(&[0.0, DOWN, 0.0], &[0.0; 3]);
                *free = [0, 1, 2, 3, 4, 5].map(|i| now[i] + falls[i]);
            }
        }
        println!("точных шагов {lifts}: доля веса и скорость верха по подшагам {steps:.3?}");
        steps
    };
    let (without, with) = (held(0), held(Settings::default().lifts));
    assert!(without[7].0 < 0.7 && without[7].1 < -0.5, "{without:?}");
    assert!(with[4..].iter().all(|(held, speed)| (held - 1.0).abs() < 0.15 && speed.abs() < 0.02), "{with:?}");
}

/// Помощники: каждый — свой поток, и приходят они когда попало, а то и к самому концу.
struct Helpers {
    hands: usize,
    came: Mutex<Vec<JoinHandle<()>>>,
}

impl Crew for Helpers {
    fn hands(&self) -> usize {
        self.hands
    }

    fn call(&self, work: Arc<dyn Work>, hands: usize) {
        for n in 0..hands {
            let work = work.clone();
            self.came.lock().unwrap().push(spawn(move || {
                sleep(Duration::from_micros(n as u64 % 4 * 100));
                work.help();
            }));
        }
    }

    fn dismiss(&self, _: &Arc<dyn Work>) {}
}

/// Сколько бы ни было помощников и когда бы они ни пришли, ответ один и тот же до бита. В том числе когда есть связь сразу между многими
/// долями и когда проходов мало и кучу доводят точные шаги.
#[test]
fn helpers_do_not_change_a_bit() {
    for (side, roped, heavy) in [(5, false, false), (8, false, false), (8, true, false), (8, true, true)] {
        let solved = |hands: usize| {
            let mut s = crowd(&mut Random(11), side, |floor, r| if heavy && floor + 1 == side { 40_000.0 } else { 500.0 + 2000.0 * r.unit() }, 1.0);
            if roped {
                // верёвка через четыре дальних угла
                let far = [0, side - 1, side * side * side - side, side * side * side - 1].map(|body| (body as u32, [0.0, 0.5, 0.0]));
                s.ball(&far);
            }
            let helpers = Helpers { hands, came: Mutex::default() };
            let mut bits = Vec::new();
            // второе решение начинает с того, на чём остановилось первое
            for _ in 0..2 {
                let (y, report) = s.solve_together(&Settings::default(), Some(&helpers));
                assert!(report.solved && report.loose && (report.guesses > 0) == heavy, "{report:?}");
                bits.extend(y.iter().flatten().map(|c| c.to_bits()));
                bits.extend(s.problem.rows.iter().map(|row| row.push.to_bits()));
                s.problem.accept(GIVE);
            }
            helpers.came.into_inner().unwrap().into_iter().for_each(|helper| helper.join().unwrap());
            bits
        };
        let alone = solved(0);
        for hands in [1, 3, 7, 15] {
            for _ in 0..3 {
                assert!(solved(hands) == alone, "сторона {side}, верёвка {roped}, тяжёлый верх {heavy}, помощников {hands}");
            }
        }
    }
}

/// Решатель помнит списки, а не прошлую кучу: после любой другой он отвечает так же, как новый.
#[test]
fn a_used_solver_answers_like_a_new_one() {
    let scene = |n: usize| match n {
        0 => crowd(&mut Random(21), 8, |_, r| 500.0 + 2000.0 * r.unit(), 5.0),
        1 => crowd(&mut Random(22), 5, |_, r| 500.0 + 2000.0 * r.unit(), 0.3),
        2 => crowd(&mut Random(23), 6, |floor, _| if floor == 5 { 30_000.0 } else { 100.0 }, 0.0),
        _ => crowd(&mut Random(24), 3, |_, r| 500.0 + 2000.0 * r.unit(), 1.0),
    };
    let mut used = Solver::default();
    for n in [0, 1, 0, 2, 1, 3, 2, 3, 0, 3, 1] {
        let (mut one, mut two) = (scene(n), scene(n));
        let (new, old) = (one.solve_by(&mut Solver::default(), &Settings::default(), None), two.solve_by(&mut used, &Settings::default(), None));
        let bits = |s: &Scene, y: &[V6]| y.iter().flatten().copied().chain(s.problem.rows.iter().map(|row| row.push)).map(f32::to_bits).collect::<Vec<_>>();
        assert!(bits(&one, &new.0) == bits(&two, &old.0) && new.1 == old.1, "куча {n}: {:?} и {:?}", new.1, old.1);
    }
}
