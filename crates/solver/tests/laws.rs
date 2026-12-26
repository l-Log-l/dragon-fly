//! Законы для случайных задач и для самых тяжёлых случаев. Ответ проверяет отдельный код, а не решатель.

use solver::laws::{judge, outside};
use solver::newton::{Report, Settings, Solver, FIRMNESS, GIVE};
use solver::problem::{Allowed, Inertia, Problem, Row};
use solver::small::{cross, dot3, V3, V6};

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

    fn solve(&mut self) -> (Vec<V6>, Report) {
        self.solve_with(&Settings::default())
    }

    fn solve_with(&mut self, settings: &Settings) -> (Vec<V6>, Report) {
        let masses: Vec<f32> = self.bodies.iter().map(|b| b.mass).collect();
        let mut y = Vec::new();
        let mut solver = Solver::default();
        solver.begin(&self.problem, &self.links);
        let report = solver.solve(&mut self.problem, &masses, &mut y, settings);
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
fn crowd(r: &mut Random, kilos: impl Fn(usize, &mut Random) -> f32, rush: f32) -> Scene {
    let mut s = Scene::new();
    let place = |x: usize, y: usize, z: usize| (y * 25 + z * 5 + x) as u32;
    for i in 0..125 {
        let (v, w) = (r.vector(rush), r.vector(rush * 0.5));
        s.body(brick(kilos(i / 25, r), [1.0; 3]), [v[0], v[1] + DOWN, v[2]], w);
    }
    for (x, y, z) in (0..125).map(|i| (i % 5, i / 25, i / 5 % 5)) {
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

/// Большую кучу решают приближённо, но честно: скорости отвечают импульсам, импульсы разрешены, а нарушена худшая связь не больше чем
/// вдвое против обещанного.
#[test]
fn a_crowd_is_solved_roughly_but_honestly() {
    let mut r = Random(5);
    let mut worst = 0.0f64;
    for round in 0..40 {
        let rush = [0.0, 0.05, 1.0, 10.0][round % 4];
        // во второй половине тяжёлое вперемешку с лёгким
        let mut s = crowd(&mut r, |_, r| if round < 20 { 1000.0 + 2000.0 * r.unit() } else { 10f32.powf(1.0 + 3.5 * r.unit()) }, rush);
        let (y, report) = s.solve();
        assert!(report.solved && report.loose, "{report:?}");
        assert_eq!(report.guesses > 0, round >= 20, "раунд {round}: {report:?}");
        let masses: Vec<f32> = s.bodies.iter().map(|b| b.mass).collect();
        let verdict = judge(&s.problem, &masses, &y);
        assert!(outside(&s.problem) < 1e-6 && verdict.imbalance < 8.0 * verdict.grain, "раунд {round}: {verdict:?}");
        assert!(verdict.miss < 2.0 * report.error as f64 + 8.0 * verdict.grain, "раунд {round}: {verdict:?}, {report:?}");
        assert!(verdict.energy_after <= verdict.energy_before * (1.0 + 1e-5) + 1e-3, "раунд {round}: {verdict:?}");
        worst = worst.max(verdict.miss / (report.error as f64).max(1e-6));
    }
    println!("нарушено не больше {worst:.2} от обещанного");
}

/// Дать проходам время — и ответ точный.
#[test]
fn patient_passes_reach_the_exact_answer() {
    let mut r = Random(6);
    for rush in [0.0, 0.3, 5.0] {
        let mut s = crowd(&mut r, |_, r| 1000.0 + 2000.0 * r.unit(), rush);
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
        let mut s = crowd(&mut Random(7), |floor, _| if floor == 4 { 30_000.0 } else { 100.0 }, 0.0);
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
