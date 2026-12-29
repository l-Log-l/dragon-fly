//! Сколько стоит тик. `cargo run --release -p world --example speed`
//!
//! Ни одно тело не спит: измеряется худший случай, а не средний.

#[path = "../tests/common/mod.rs"]
mod common;
use common::*;
use kernel::rot::Quat;
use kernel::section::{Packed, Section, CELLS};
use std::time::{Duration, Instant};
use world::device::{Curve, Medium, Thrust, Wing};
use world::helm::{Gyro, Helm};
use world::joint::{Drive, End, Joint};
use world::slots::Id;
use world::{Limit, Settings, World};

/// Меряется сама работа, поэтому предела на тик здесь нет.
fn world(threads: usize) -> World {
    scene_world(Settings { threads, effort: f32::INFINITY, ..Settings::default() })
}

/// Отдельные корабли на полу: много независимых групп.
fn ships(threads: usize) -> World {
    let mut w = world(threads);
    floor(&mut w, [0, 0], 8, STONE);
    for i in 0..64 {
        body(&mut w, &brick([12, 4, 8], STONE), at((i % 8) as f64 * 16.0 - 62.0, 0.0, (i / 8) as f64 * 16.0 - 60.0), Quat::IDENTITY);
    }
    w
}

/// Те же корабли, но в воздухе: сколько стоит он сам.
fn windy(threads: usize) -> World {
    let mut w = ships(threads);
    w.set_air(world::medium::Air { density: 1.2, wind: [3.0, 0.0, 0.0], ..Default::default() });
    w
}

/// Одна куча: 200 ящиков, все касаются друг друга.
fn heap(threads: usize) -> World {
    pile(threads, &[STONE])
}

/// Такая же, но камень, лёд, шерсть и плиты вперемешку: тяжёлое лежит на лёгком, а скользкое — на липком.
fn jumble(threads: usize) -> World {
    pile(threads, &[STONE, ICE, WOOL, SLAB])
}

/// Одно число на весь мир: сойдётся оно — сошлось и всё остальное.
fn stamp(w: &World) -> u64 {
    let mut sum = 0xCBF2_9CE4_8422_2325u64;
    for (_, b) in w.bodies() {
        for word in b.center_in_world().map(|c| c as u64).into_iter().chain(b.velocity.into_iter().chain(b.spin).map(|c| c.to_bits() as u64)) {
            sum = (sum ^ word).wrapping_mul(0x100_0000_01B3).rotate_left(23);
        }
    }
    sum
}

/// Загон от падения до покоя: сколько стоит каждая секунда. Отпечаток не должен зависеть от числа потоков. `часы=40` — предел не по счёту
/// операций, а по часам, миллисекунд: столько и есть у шага, пока игра ждёт следующего тика. `весь` — без предела, `разом` — груда спит только
/// целиком, `зерно=5` — другие начальные скорости: одной груде верить нельзя, каждая ложится по-своему, `секунд=30` — сколько смотреть.
fn pens(threads: usize) {
    let said = |name: &str| std::env::args().find_map(|a| a.strip_prefix(name).map(str::to_owned));
    let clock: Option<f64> = said("часы=").and_then(|ms| ms.parse().ok());
    let seed = said("зерно=").and_then(|seed| seed.parse().ok()).unwrap_or(7);
    let seconds: usize = said("секунд=").and_then(|s| s.parse().ok()).unwrap_or(15);
    let effort = if said("весь").is_some() { f32::INFINITY } else { Settings::default().effort };
    let settings = Settings { threads, effort, naps: said("разом").is_none(), sieve: said("заново").is_none(), ..Settings::default() };
    for count in [100, 200, 400, 1000].into_iter().filter(|c| std::env::args().skip(2).filter_map(|a| a.parse::<i32>().ok()).last().is_none_or(|only| only == *c)) {
        let (mut w, ids) = pen(settings, count, &[STONE], seed);
        let (mut line, mut all, mut worst, mut slowed) = (String::new(), 0.0, 0.0f64, 0);
        let (mut pace, mut late, mut slept) = (String::new(), Vec::new(), None);
        for second in 0..seconds {
            let (mut sum, mut lived) = (0.0, 0.0);
            for tick in 0..20 {
                let start = Instant::now();
                match clock {
                    Some(ms) => w.step_within(TICK, Limit::Clock(start + Duration::from_secs_f64(ms / 1e3))),
                    None => w.step(TICK),
                }
                let time = start.elapsed().as_secs_f64() * 1e3;
                (sum, worst, slowed) = (sum + time, worst.max(time), slowed + w.stats().slowed.min(1));
                lived += w.stats().lived / 20.0;
                late.extend(clock.filter(|ms| time > *ms).map(|ms| time - ms));
                // кто выпал за стену, может катиться долго
                if slept.is_none() && !ids.iter().any(|&id| !w.body(id).unwrap().asleep() && penned(&w, id)) {
                    slept = Some(second * 20 + tick);
                }
            }
            all += sum;
            line += &format!(" {:.1}", sum / 20.0);
            pace += &format!(" {:.0}", lived * 100.0);
            if second + 1 == seconds {
                let s = w.stats();
                println!("загон {count}, потоков {threads}: в среднем {:.2} мс, худший тик {worst:.1}, замедлено тиков {slowed}, касаний {}, спят {}, уснули на тике {slept:?}, отпечаток {:016x}\n  по секундам:{line}\n  прожито тика, %:{pace}", all / (seconds * 20) as f64, s.tally.contacts, w.bodies().filter(|(_, b)| b.asleep()).count(), stamp(&w));
            }
        }
        // а что потом: по улёгшейся груде ходят или один ящик наверху никак не успокоится
        if slept.is_some() {
            let height_of = |w: &World, id: Id| if penned(w, id) { height(w, id) } else { f64::MIN };
            let mut tops = ids.clone();
            tops.sort_by(|&a, &b| height_of(&w, b).total_cmp(&height_of(&w, a)));
            tops.truncate(40);
            let speeds = |step: usize| [(tops[step * 17 % tops.len()], [0.0, -0.5, 0.2]), (tops[0], [0.0, 0.2, 0.0])];
            for (kind, name) in ["по ней ходят", "один прыгает"].into_iter().enumerate() {
                for _ in 0..400 {
                    w.step(TICK);
                }
                let (mut up, mut time) = (0, 0.0);
                for tick in 0..400 {
                    if tick % 5 == 0 {
                        let (id, speed) = speeds(tick / 5)[kind];
                        let mass = w.body(id).unwrap().mass();
                        w.strike(id, speed.map(|v| v * mass), w.body(id).unwrap().center_in_world());
                    }
                    let start = Instant::now();
                    w.step(TICK);
                    (up, time) = (up + w.stats().awake, time + start.elapsed().as_secs_f64() * 1e3);
                }
                println!("  {name}: бодрых {:.0}, {:.2} мс на тик", up as f64 / 400.0, time / 400.0);
            }
        }
        late.sort_by(f64::total_cmp);
        if let Some(most) = late.last() {
            println!("  за срок вышли {} тиков: обычно на {:.1} мс, хуже всего на {most:.1}", late.len(), late[late.len() / 2]);
        }
    }
}

fn pile(threads: usize, states: &[u32]) -> World {
    let mut w = world(threads);
    floor(&mut w, [0, 0], 2, STONE);
    for i in 0..200 {
        let (x, z, y) = (i % 5, i / 5 % 5, i / 25);
        let turn = turned([0.3, 1.0, 0.2], (i * 37 % 50) as f32);
        body(&mut w, &brick([2, 2, 2], states[i as usize * 7 % states.len()]), at(x as f64 * 2.9 - 7.0, y as f64 * 3.2 + 1.0, z as f64 * 2.9 - 7.0), turn);
    }
    w
}

/// Машины: корпус и четыре колеса на моторах.
fn cars(threads: usize) -> World {
    let mut w = world(threads);
    floor(&mut w, [0, 0], 8, STONE);
    for i in 0..20 {
        let base = [(i % 5) as f64 * 24.0 - 55.0, 0.0, (i / 5) as f64 * 24.0 - 45.0];
        let hull = body(&mut w, &brick([10, 2, 5], STONE), at(base[0], 1.5, base[2]), Quat::IDENTITY);
        let across = turned([0.0, 1.0, 0.0], 90.0);
        for (x, z) in [(1.5, -1.6), (8.5, -1.6), (1.5, 5.6), (8.5, 5.6)] {
            let wheel = body(&mut w, &brick([3, 3, 1], WOOL), at(base[0] + x - 1.5, 0.0, base[2] + z), Quat::IDENTITY);
            let point = at(x, 0.0, z + 0.5);
            let mut hinge = Joint::hinge(End { body: Some(hull), point, turn: across }, End { body: Some(wheel), point: at(1.5, 1.5, 0.5), turn: across });
            hinge.drives[3] = Some(Drive::Speed { speed: 2.0, most: 4e4 });
            w.add_joint(hinge).unwrap();
        }
    }
    w
}

/// Кузов без верха с палубами-перегородками.
fn vessel(size: [i32; 3], step: i32) -> Vec<([i32; 3], u32)> {
    let wall = |c: i32, n: i32| c == 0 || c == n - 1;
    brick(size, PINE).into_iter().filter(|([x, y, z], _)| *y == 0 || wall(*x, size[0]) || wall(*z, size[2]) || *z % step == 0).collect()
}

/// Лодки качаются в озере: 240 блоков каждая.
fn boats(threads: usize) -> World {
    let mut w = world(threads);
    lake(&mut w, [0, 0], 6, 1);
    for i in 0..64 {
        let place = at((i % 8) as f64 * 20.0 - 76.0, -2.5, (i / 8) as f64 * 20.0 - 76.0);
        body(&mut w, &vessel([7, 5, 12], 20), place, turned([0.2, 0.0, 1.0], 10.0));
    }
    w
}

/// Один большой корабль с переборками идёт по морю.
fn liner(threads: usize) -> World {
    let mut w = world(threads);
    lake(&mut w, [0, 0], 8, 2);
    let id = body(&mut w, &vessel([24, 16, 120], 12), at(-12.0, -6.0, -100.0), turned([0.0, 0.0, 1.0], 6.0));
    w.body_mut(id).unwrap().velocity = [0.0, 0.0, 8.0];
    w
}

/// Обломки в реке: у каждой клетки свой уровень и течение.
fn river(threads: usize) -> World {
    let mut w = world(threads);
    for x in -4..5 {
        for z in -2..3 {
            let states: Vec<u32> = (0..kernel::section::CELLS).map(|i| if i >> 8 == 0 { STONE } else if i >> 8 < 7 { WATER } else if i >> 8 == 7 { STREAM + 7 - (i & 15) as u32 % 7 } else { AIR }).collect();
            for y in -4..4 {
                let own = if y == 0 { states.clone() } else { vec![if y < 0 { STONE } else { AIR }; states.len()] };
                let s = section(&w, &own);
                w.put_terrain([x, y, z], s);
            }
        }
    }
    for i in 0..64 {
        body(&mut w, &brick([3, 1, 2], PINE), at((i % 8) as f64 * 7.0 - 30.0, 7.0, (i / 8) as f64 * 7.0 - 26.0), Quat::IDENTITY);
    }
    w
}

/// Корабли висят в воздухе на двигателях: сами по себе — у каждого своя кривая и по четыре крыла на корабль — или по команде штурвала.
fn fliers(threads: usize, ships: usize, engines: usize, steered: bool) -> World {
    let mut w = world(threads);
    w.set_air(world::medium::Air { density: 1.2, wind: [3.0, 0.0, 0.0], ..Default::default() });
    for at in (-6..7).flat_map(|x| (0..8).flat_map(move |y| (-6..7).map(move |z| [x, y, z]))) {
        w.put_terrain(at, Section::new(Packed::single(AIR), Vec::new(), w.blocks()));
    }
    for i in 0..ships {
        let id = body(&mut w, &brick([12, 4, 8], PINE), at((i % 5) as f64 * 30.0 - 65.0, 60.0, (i / 5) as f64 * 30.0 - 50.0), Quat::IDENTITY);
        let weight = 500.0 * 12.0 * 4.0 * 8.0 * 10.0;
        for k in 0..engines {
            // парами, напротив друг друга
            let half = [(k / 2 % 12) as f64 + 0.5, (k / 24) as f64 + 0.5];
            let place = if k % 2 == 0 { [half[0], 4.0, half[1]] } else { [12.0 - half[0], 4.0, 8.0 - half[1]] };
            // сам по себе корабль висит, а штурвалу дан запас вдвое
            let own = weight / engines as f32 * if steered { 2.0 } else { 1.0 };
            let curve = Curve::new(&[[-10.0, 1.5 * own], [0.0, own], [40.0, 0.0]]).unwrap();
            fit(&mut w, id, k as u8, Thrust { medium: Medium::Air, curve, obeys: steered.then_some([0.0, 1.0]), ..engine(place, [0.0, 1.0, 0.0], 0.0) });
        }
        if steered {
            fit(&mut w, id, 200, Gyro { most: 1e6, level: true, still: false });
            fit(&mut w, id, 201, Helm { way: [None, Some(0.5), None], turn: [None, Some(0.1), None], up: Some([0.0, 1.0, 0.0]), pace: 5.0 });
        } else {
            for k in 0..4 {
                fit(&mut w, id, 200 + k, Wing { at: at(k as f64 * 3.0 + 1.5, 2.0, 4.0), normal: [0.0, 1.0, 0.0], area: 6.0, aspect: 6.0, ..Wing::default() });
            }
        }
    }
    w
}

/// Сколько стоит шаг существа по наклонной палубе большого корабля.
fn strolls() {
    let mut w = world(1);
    let id = body(&mut w, &vessel([24, 16, 120], 12), at(0.0, 0.0, 0.0), turned([0.3, 1.0, 0.2], 40.0));
    w.body_mut(id).unwrap().kind = world::body::Kind::Driven;
    for (name, motion) in [("стоит", [0.0, -0.0784, 0.0]), ("идёт", [0.15, -0.0784, 0.1]), ("падает быстро", [0.5, -3.9, 0.5])] {
        let middle = w.body(id).unwrap().center_in_world();
        let mut who = world::walk::Walker { feet: middle, width: 0.6, height: 1.8, step: 0.6, footing: None, spine: None };
        for _ in 0..200 {
            let walk = w.walk(&who, [0.0, -0.1, 0.0], &Default::default());
            (who.feet, who.footing, who.spine) = (walk.feet, walk.footing, walk.spine);
        }
        let start = Instant::now();
        let mut bumps = 0;
        for _ in 0..20_000 {
            bumps += w.walk(&who, motion, &Default::default()).bumps.len();
        }
        println!("существо {name}: {:.2} мкс на шаг, задето стен {bumps}, под ногами {}", start.elapsed().as_secs_f64() * 1e6 / 20_000.0, who.footing.is_some());
    }
}

/// Кусок холма вырвали из земли, подбросили, и он падает обратно в свою яму: что стоит самый тяжёлый удар. Здесь предел на тик работает.
fn crash(size: i32, speed: f32, tilt: f32, threads: usize) {
    let mut w = scene_world(Settings { threads, heights: [-8, 12], ..Settings::default() });
    rocks(&mut w);
    // земля волнами, а сверху пятнами трава и деревья
    let half = size / 2;
    let top = |x: i32, z: i32| ((x as f32 * 0.13).sin() * 5.0 + (z as f32 * 0.11 + 1.0).cos() * 6.0 + (x as f32 * 0.31 + z as f32 * 0.23).sin() * 2.0) as i32 + size / 4;
    let state = |x: i32, y: i32, z: i32| {
        let deep = top(x, z) - y;
        match deep {
            _ if y < -124 => BEDROCK,
            ..=-1 => if x.rem_euclid(7) == 3 && z.rem_euclid(6) == 2 && deep >= -5 { LOG } else if deep >= -7 && deep < -3 && x.rem_euclid(7).abs_diff(3) <= 2 && z.rem_euclid(6).abs_diff(2) <= 2 { GLASS } else { AIR },
            0..=3 => DIRT,
            _ => ROCK,
        }
    };
    let inside = |x: i32, y: i32, z: i32| -half <= x && x < half && -half <= z && z < half && y >= -half;
    let wide = size / 32 + 3;
    for x in -wide..wide {
        for z in -wide..wide {
            for y in -8..12 {
                let states: Vec<u32> = (0..CELLS as i32).map(|i| (x * 16 + (i & 15), y * 16 + (i >> 8), z * 16 + (i >> 4 & 15))).map(|(x, y, z)| if inside(x, y, z) { AIR } else { state(x, y, z) }).collect();
                let s = section(&w, &states);
                w.put_terrain([x, y, z], s);
            }
        }
    }
    let mut cells = Vec::new();
    for x in -half..half {
        for z in -half..half {
            for y in -half..top(x, z) + 8 {
                cells.push(([x, y, z], state(x, y, z)));
            }
        }
    }
    cells.retain(|c| c.1 != AIR);
    let rise = speed < 0.0;
    let id = body(&mut w, &cells, at(0.0, if rise { 0.0 } else { size as f64 }, 0.0), turned([0.3, 0.2, 1.0], if rise { 0.0 } else { tilt }));
    w.body_mut(id).unwrap().velocity = [0.0, -speed, 0.0];
    if rise {
        w.body_mut(id).unwrap().spin = [0.03 * tilt, 0.0, 0.05 * tilt];
    }
    plunge(&mut w, id, &format!("холм из {} блоков на {speed} блоках/с, наклон {tilt}°", cells.len()));
}

/// Незеритовый куб падает на нетронутую землю и роет яму до бедрока.
fn dive(size: i32, speed: f32, tilt: f32, threads: usize) {
    let mut w = scene_world(Settings { threads, heights: [-8, 8], ..Settings::default() });
    rocks(&mut w);
    crust(&mut w, 5);
    let half = size as f64 / 2.0;
    let id = body(&mut w, &brick([size; 3], NETHERITE), at(-half, half + 2.0, -half), turned([1.0, 0.2, 0.3], tilt));
    w.body_mut(id).unwrap().velocity = [0.0, -speed, 0.0];
    plunge(&mut w, id, &format!("куб из {} блоков на {speed} блоках/с, наклон {tilt}°", size * size * size));
}

/// Проживает удар, пока тело не ляжет или не сотрётся в крошку. С доводом «подробно» печатает каждый тяжёлый тик.
fn plunge(w: &mut World, id: Id, name: &str) {
    let detailed = std::env::args().any(|a| a == "подробно");
    let (mut all, mut worst, mut broken, mut most, mut slowed, mut ticks) = (0.0f64, 0.0f64, 0, 0, 0, 0);
    let whole = |w: &World| w.body(id).is_some_and(|b| b.volume().entries().iter().any(|e| e.bounds.is_some()));
    while ticks < 400 && whole(w) && !w.body(id).is_none_or(|b| b.asleep()) {
        let start = Instant::now();
        w.step(TICK);
        let time = start.elapsed().as_secs_f64() * 1e3;
        let (smashed, stats) = (w.smashed().len(), w.stats());
        let t = stats.tally;
        if detailed && time > 5.0 {
            println!(
                "  тик {ticks}: {time:.0} мс, сломано {smashed}, отвалилось {}, подшагов {}, касаний {}, работы {:.0}, скорость {:.1}",
                w.loose().len(), t.substeps, t.contacts, stats.effort as f64 / 1e6, w.body(id).map_or(0.0, |b| b.velocity[1])
            );
        }
        (all, worst, broken, most, slowed, ticks) = (all + time, worst.max(time), broken + smashed, most.max(smashed), slowed + stats.slowed, ticks + 1);
    }
    let end = if whole(w) { "лёг" } else { "стёрся" };
    println!("{name}: {end} за {ticks} тиков, всего {all:.0} мс, худший тик {worst:.0}, замедлено тиков {slowed}; сломано {broken}, за тик до {most}, середина на {:.0}", center(w, id)[1]);
}

fn main() {
    let most = std::thread::available_parallelism().map_or(1, |n| n.get());
    let scenes: [(&str, fn(usize) -> World); 11] = [("64 корабля", ships), ("те же в воздухе", windy), ("куча из 200", heap), ("куча из разных", jumble), ("20 машин", cars), ("64 лодки", boats), ("лайнер", liner), ("река", river),
        ("полёт: 20 кораблей по 16 двигателей", |t| fliers(t, 20, 16, false)),
        ("полёт: они же со штурвалом", |t| fliers(t, 20, 16, true)),
        ("полёт: один на сотне винтов со штурвалом", |t| fliers(t, 1, 96, true)),
    ];
    let only: Vec<String> = std::env::args().skip(1).collect();
    if only.is_empty() || only.iter().any(|o| o == "существо") {
        strolls();
    }
    if only.iter().any(|o| o == "загон") {
        let mut threads: Vec<usize> = std::env::args().filter_map(|a| a.strip_prefix("потоков=").and_then(|n| n.parse().ok())).collect();
        if threads.is_empty() {
            threads.push(8);
        }
        threads.into_iter().for_each(pens);
        return;
    }
    if only.iter().any(|o| o == "удар") {
        for (size, speed, tilt) in [(16, 30.0, 5.0), (32, 40.0, 3.0), (40, 100.0, 5.0), (32, 300.0, 3.0), (32, 800.0, 3.0), (32, -60.0, 1.0)] {
            crash(size, speed, tilt, 8);
        }
        for (size, speed, tilt) in [(31, 28.0, 2.0), (31, 60.0, 33.0)] {
            dive(size, speed, tilt, 8);
        }
    }
    for (name, scene) in scenes.into_iter().filter(|(name, _)| only.is_empty() || only.iter().any(|o| name.contains(o.as_str()))) {
        for threads in [1, 2, 4, 8].into_iter().filter(|&t| t <= most) {
            let mut w = scene(threads);
            let ids: Vec<_> = w.bodies().map(|(id, _)| id).collect();
            let mut times = Vec::new();
            for tick in 0..120 {
                ids.iter().for_each(|&id| w.wake(id));
                let start = Instant::now();
                w.step(TICK);
                if tick >= 40 {
                    times.push(start.elapsed().as_secs_f64() * 1e3);
                }
            }
            times.sort_by(f64::total_cmp);
            let s = w.stats();
            assert_eq!(s.waiting, 0, "сцена ушла за край загруженного мира");
            println!(
                "{name}, потоков {threads}: тик {:.3} мс (худший {:.3}); групп {}, касаний {}, решений {}, разложений {}, догадок {}, не сошлось {}",
                times[times.len() / 2], times[times.len() - 1], s.groups, s.tally.contacts, s.tally.solves, s.tally.factorings, s.tally.guesses, s.tally.unsolved
            );
        }
    }
}
