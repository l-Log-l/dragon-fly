//! Верёвки: натяжение, маятник, перекинутая через балку, лебёдка, обрыв, импульс и сон.

mod common;
use common::*;
use kernel::fixed::{Point, BLOCK};
use kernel::rot::{Pose, Quat};
use kernel::section::Block;
use kernel::shape::Shape;
use world::body::Kind;
use world::cord::{Cord, Hook, Reel};
use world::slots::Id;
use world::{Settings, World};

/// Вес тонны, Н.
const TON: f32 = 1e4;

/// За точку мира.
fn sky(x: f64, y: f64, z: f64) -> Hook {
    Hook { body: None, point: at(x, y, z), cell: None }
}

/// За точку тела.
fn on(body: Id, x: f64, y: f64, z: f64) -> Hook {
    Hook { body: Some(body), point: at(x, y, z), cell: Some([x, y, z].map(|c| (c - 1e-3).floor().max(0.0) as i32)) }
}

fn dot(a: [f64; 3], b: [f64; 3]) -> f64 {
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}

/// Момент импульса всех тел вокруг нуля мира.
fn turning(w: &World) -> [f64; 3] {
    let mut sum = [0.0f64; 3];
    for (id, body) in w.bodies().filter(|(_, b)| b.is_free()) {
        let (at, own) = (center(w, id), body.angular_momentum());
        let p = body.velocity.map(|c| c as f64 * body.mass() as f64);
        for i in 0..3 {
            let (j, k) = ((i + 1) % 3, (i + 2) % 3);
            sum[i] += own[i] as f64 + at[j] * p[k] - at[k] * p[j];
        }
    }
    sum
}

fn near(got: f32, want: f32, share: f32, what: &str) {
    assert!((got - want).abs() <= share * want.abs(), "{what}: {got}, а должно быть {want}");
}

/// Груз висит: натяжение равно весу, растяжение — закону Гука, а сам он засыпает.
#[test]
fn a_load_hangs_on_its_cord() {
    for (edge, state, firmness) in [(1, STONE, 4e8), (1, STONE, 1e6), (1, WOOL, 4e8), (6, IRON, 4e8), (16, IRON, 4e9)] {
        let mut w = new_world();
        let half = edge as f64 / 2.0;
        let load = body(&mut w, &brick([edge; 3], state), at(-half, 400.0 - edge as f64, -half), Quat::IDENTITY);
        let mut cord = Cord::new([sky(0.0, 408.0, 0.0), on(load, half, edge as f64, half)], 8.0);
        cord.firmness = firmness;
        let id = w.add_cord(cord).unwrap();
        run(&mut w, 200);
        let (cord, weight) = (w.cord(id).unwrap(), w.body(load).unwrap().mass() * 10.0);
        println!("{:.1} т: натяжение {:.4} веса, вытянулась на {:.5}", weight / TON, cord.tension / weight, cord.length - 8.0);
        // засыпает груз не раньше, чем почти замер: мягкая верёвка к этому времени могла чуть недотянуть
        let pace = (firmness / 8.0 / (weight / 10.0)).sqrt();
        let sways = 2e-3 + if pace < 50.0 { 0.02 * pace / 10.0 } else { 0.0 };
        near(cord.tension, weight, sways, "натяжение");
        let stretch = 8.0 * weight / firmness;
        assert!((cord.length - 8.0 - stretch).abs() < 1e-5 + sways * stretch, "растяжение {}, а должно быть {stretch}", cord.length - 8.0);
        assert!(w.body(load).unwrap().asleep(), "груз {edge} не уснул: скорость {}", speed(&w, load));
    }
}

/// Нить закреплена в середине груза, поэтому он — точка: период известен точно.
#[test]
fn a_pendulum_keeps_its_period() {
    let mut w = new_world();
    let (long, angle) = (6.0f64, 0.15f64);
    let place = [long * angle.sin(), 400.0 - long * angle.cos(), 0.0];
    let load = body(&mut w, &brick([1; 3], STONE), at(place[0] - 0.5, place[1] - 0.5, -0.5), Quat::IDENTITY);
    let id = w.add_cord(Cord::new([sky(0.0, 400.0, 0.0), on(load, 0.5, 0.5, 0.5)], long as f32)).unwrap();
    let (mut crossings, mut last, mut most, mut worst) = (Vec::new(), place[0], 0.0f64, 0.0f32);
    for tick in 0..1200 {
        run(&mut w, 1);
        let now = center(&w, load)[0];
        if last < 0.0 && now >= 0.0 {
            crossings.push(tick as f64 + last / (last - now));
        }
        last = now;
        worst = worst.max((w.cord(id).unwrap().length - long as f32).abs());
        if tick > 1000 {
            most = most.max(now.abs());
        }
    }
    let period = (crossings[crossings.len() - 1] - crossings[0]) / (crossings.len() - 1) as f64 * 0.05;
    let want = 2.0 * std::f64::consts::PI * (long / 10.0).sqrt() * (1.0 + angle * angle / 16.0);
    println!("период {period:.4}, по формуле {want:.4}; размах через минуту {most:.4} из {:.4}; длина гуляет на {worst:.1e}", place[0]);
    assert!((period / want - 1.0).abs() < 0.01 && worst < 1e-3);
    assert!(most > 0.7 * place[0] && most < 1.02 * place[0]);
}

/// Машина Атвуда: два груза на верёвке через балку. Трения нет, поэтому ускорение — разность весов на сумму масс.
#[test]
fn two_loads_over_a_beam_fall_as_atwood_said() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, AIR);
    // балка в три блока: грузы висят отвесно под её рёбрами и друг другу не мешают
    build(&mut w, (-3..3).flat_map(|z| (-1..2).map(move |x| ([x, 20, z], STONE))));
    let sides = [-1.0 - 1.0 / 16.0, 2.0 + 1.0 / 16.0];
    let [light, heavy] = [(sides[0], PINE), (sides[1], STONE)].map(|(x, state)| body(&mut w, &brick([1; 3], state), at(x - 0.5, 4.0, -0.5), Quat::IDENTITY));
    // сначала верёвку перекидывают: концы — над балкой, потом опускаются
    let id = w.add_cord(Cord::new([sky(sides[0], 24.0, 0.0), sky(sides[1], 24.0, 0.0)], 100.0)).unwrap();
    for step in 0..=19 {
        w.hook(id, 0, sky(sides[0], 24.0 - step as f64, 0.0));
        w.hook(id, 1, sky(sides[1], 24.0 - step as f64, 0.0));
        run(&mut w, 1);
    }
    assert_eq!(w.cord(id).unwrap().bends().len(), 2, "верёвка лежит на балке: {:?}", w.cord(id).unwrap().bends());
    for (i, (load, x)) in [(light, sides[0] - 0.5), (heavy, sides[1] - 0.5)].into_iter().enumerate() {
        let body = w.body_mut(load).unwrap();
        body.place(Pose { at: at(x, 4.0, -0.5), rot: Quat::IDENTITY });
        (body.velocity, body.spin) = ([0.0; 3], [0.0; 3]);
        w.hook(id, i, on(load, 0.5, 1.0, 0.5));
    }
    let long = {
        run(&mut w, 1);
        w.cord(id).unwrap().length
    };
    w.pay(id, long);
    run(&mut w, 8); // первый толчок успокоился
    let start = [light, heavy].map(|b| w.body(b).unwrap().velocity[1]);
    run(&mut w, 10);
    let end = [light, heavy].map(|b| w.body(b).unwrap().velocity[1]);
    let pull = w.cord(id).unwrap().tension;
    let gains = [0, 1].map(|i| (end[i] - start[i]) / 0.5);
    println!("ускорения {gains:?}, натяжение {pull:.0}, изгибы {}", w.cord(id).unwrap().bends().len());
    // 500 и 1000 кг: a = g/3, T = 2·m·M/(m + M)·g
    near(gains[0], 10.0 / 3.0, 3e-3, "лёгкий поднимается");
    near(-gains[1], 10.0 / 3.0, 3e-3, "тяжёлый опускается");
    near(pull, 2.0 * 500.0 * 1000.0 / 1500.0 * 10.0, 3e-3, "натяжение");
}

/// Лебёдка поднимает груз с заданной скоростью. Непосильный держит тормоз, а отпущенная выдаёт верёвку, пока та есть.
#[test]
fn a_winch_lifts_what_it_can() {
    let mut w = new_world();
    let load = body(&mut w, &brick([2; 3], STONE), at(-1.0, 380.0, -1.0), Quat::IDENTITY);
    let mut cord = Cord::new([sky(0.0, 400.0, 0.0), on(load, 1.0, 2.0, 1.0)], 18.0);
    cord.reel = Reel { speed: 1.5, most: 12.0 * TON, range: [4.0, 24.0] };
    let id = w.add_cord(cord).unwrap();
    run(&mut w, 20);
    let start = height(&w, load);
    run(&mut w, 60);
    let up = height(&w, load) - start;
    println!("за три секунды поднялся на {up:.4}, натяжение {:.4} веса", w.cord(id).unwrap().tension / (8.0 * TON));
    assert!((up - 4.5).abs() < 0.01, "поднимается со скоростью лебёдки: {up}");
    near(w.cord(id).unwrap().tension, 8.0 * TON, 0.01, "натяжение");
    // сил меньше веса: не поднимает, но и не роняет
    w.reel(id, Reel { speed: 1.5, most: 7.0 * TON, range: [4.0, 24.0] });
    run(&mut w, 40);
    let start = height(&w, load);
    run(&mut w, 60);
    assert!((height(&w, load) - start).abs() < 2e-3, "тормоз держит: ушёл на {}", height(&w, load) - start);
    near(w.cord(id).unwrap().tension, 8.0 * TON, 0.01, "тормоз держит весь вес");
    // отпускает до самого конца
    w.reel(id, Reel { speed: -3.0, most: 0.0, range: [4.0, 24.0] });
    run(&mut w, 200);
    assert!((height(&w, load) - (400.0 - 24.0 - 1.0)).abs() < 5e-3, "отпущен на всю длину: {}", height(&w, load));
    assert!(w.body(load).unwrap().asleep(), "и уснул");
    // и назад до упора: короче, чем можно, не станет
    w.reel(id, Reel { speed: 8.0, most: 20.0 * TON, range: [4.0, 24.0] });
    run(&mut w, 120);
    assert!((height(&w, load) - (400.0 - 4.0 - 1.0)).abs() < 0.02, "поднят до упора: {}", height(&w, load));
}

/// Рвётся от силы больше своей прочности, и об этом говорят.
#[test]
fn an_overloaded_cord_snaps() {
    let mut w = new_world();
    let load = body(&mut w, &brick([1; 3], STONE), at(-0.5, 394.0, -0.5), Quat::IDENTITY);
    let mut cord = Cord::new([sky(0.0, 400.0, 0.0), on(load, 0.5, 1.0, 0.5)], 5.0);
    cord.strength = 1.5 * TON;
    let id = w.add_cord(cord).unwrap();
    run(&mut w, 40);
    for _ in 0..20 {
        w.body_mut(load).unwrap().push([0.0, -0.4 * TON, 0.0], at(0.0, 394.5, 0.0));
        run(&mut w, 1);
    }
    assert!(w.cord(id).is_some(), "1,4 веса держит");
    near(w.cord(id).unwrap().tension, 1.4 * TON, 0.01, "натяжение под грузом");
    let mut gone = Vec::new();
    for _ in 0..20 {
        w.body_mut(load).unwrap().push([0.0, -0.6 * TON, 0.0], at(0.0, 394.5, 0.0));
        run(&mut w, 1);
        gone.extend(w.snapped().iter().map(|(id, _)| *id));
    }
    assert!(w.cord(id).is_none() && gone == [id], "1,6 веса рвёт, и один раз: {gone:?}");
    let top = height(&w, load);
    run(&mut w, 20);
    assert!(height(&w, load) < top - 4.0, "дальше падает");
}

/// Два тела в пустоте разлетаются, верёвка дёргает их назад: общий импульс и момент импульса те же, быстрее никто не стал.
#[test]
fn a_jerk_keeps_momentum() {
    let mut w = new_world();
    w.set_gravity(0.0);
    let a = body(&mut w, &brick([2, 1, 1], IRON), at(0.0, 400.0, 0.0), Quat::IDENTITY);
    let b = body(&mut w, &brick([1, 3, 1], PINE), at(6.0, 401.0, 2.0), turned([1.0, 2.0, 0.5], 40.0));
    let id = w.add_cord(Cord::new([on(a, 2.0, 1.0, 1.0), on(b, 0.0, 3.0, 0.0)], 9.0)).unwrap();
    w.body_mut(a).unwrap().velocity = [-3.0, 0.5, 0.0];
    let body = w.body_mut(b).unwrap();
    (body.velocity, body.spin) = ([6.0, 1.0, -2.0], [0.3, -0.5, 0.8]);
    let (p, l, e) = (w.momentum(), turning(&w), w.energy());
    let (mut most, mut least) = (0.0f32, f64::MAX);
    for _ in 0..200 {
        run(&mut w, 1);
        most = most.max(w.cord(id).unwrap().strain);
        least = least.min(w.energy());
        assert!(w.energy() < e * 1.001, "энергия выросла: {e} → {}", w.energy());
    }
    let (q, m) = (w.momentum(), turning(&w));
    let size = dot(l, l).sqrt();
    let off = dot([0, 1, 2].map(|i| m[i] - l[i]), [0, 1, 2].map(|i| m[i] - l[i])).sqrt();
    println!("рывок {most:.0} Н; импульс {p:?} → {q:?}; момент ушёл на {:.1e} своего; энергия {e:.0} → {:.0}", off / size, w.energy());
    assert!(most > 1e4, "верёвка дёрнула");
    assert!((0..3).all(|i| (p[i] - q[i]).abs() < 2.0), "импульс {p:?} → {q:?}");
    assert!(off < 2e-3 * size, "момент импульса {l:?} → {m:?}");
    assert!(least < 0.98 * e);
}

/// Верёвка лежит на свободном блоке, а тянут за неё два других: на блок она давит ровно так, чтобы импульс никуда не делся.
#[test]
fn a_floating_block_feels_the_cord_over_it() {
    let mut w = new_world();
    w.set_gravity(0.0);
    let block = body(&mut w, &brick([1, 1, 4], STONE), at(0.0, 400.0, -2.0), Quat::IDENTITY);
    let id = w.add_cord(Cord::new([sky(-4.0, 402.0, 0.0), sky(5.0, 402.0, 0.0)], 100.0)).unwrap();
    run(&mut w, 1);
    for step in 1..=5 {
        w.hook(id, 0, sky(-4.0, 402.0 - step as f64, 0.0));
        w.hook(id, 1, sky(5.0, 402.0 - step as f64, 0.0));
        run(&mut w, 1);
    }
    let ends = [-4.5, 4.5].map(|x| body(&mut w, &brick([1; 3], PINE), at(x, 396.0, -0.5), Quat::IDENTITY));
    for (i, b) in ends.into_iter().enumerate() {
        w.hook(id, i, on(b, 0.5, 1.0, 0.5));
        w.body_mut(b).unwrap().velocity = [0.0, -4.0, 0.0];
    }
    run(&mut w, 1);
    assert_eq!(w.cord(id).unwrap().bends().iter().filter(|b| b.body == Some(block)).count(), 2);
    let long = w.cord(id).unwrap().length;
    w.pay(id, long + 0.5);
    let (p, l) = (w.momentum(), turning(&w));
    run(&mut w, 60);
    let (q, m) = (w.momentum(), turning(&w));
    println!("импульс {p:?} → {q:?}; блок летит {:?}", w.body(block).unwrap().velocity);
    assert!(w.body(block).unwrap().velocity[1] < -0.5, "верёвка потащила блок за собой");
    assert!((0..3).all(|i| (p[i] - q[i]).abs() < 4.0), "импульс {p:?} → {q:?}");
    assert!((0..3).all(|i| (l[i] - m[i]).abs() < 2e-3 * dot(l, l).sqrt() + 40.0), "момент импульса {l:?} → {m:?}");
}

/// Провисшей верёвки будто нет: тело летит бит в бит, как без неё.
#[test]
fn a_slack_cord_changes_nothing() {
    let flight = |tied: bool| {
        let mut w = new_world();
        floor(&mut w, [0, 0], 1, STONE);
        let b = body(&mut w, &brick([2, 1, 3], STONE), at(0.0, 3.0, 0.0), turned([1.0, 0.3, 0.2], 25.0));
        w.body_mut(b).unwrap().velocity = [2.0, 1.0, 0.5];
        if tied {
            w.add_cord(Cord::new([sky(0.0, 12.0, 0.0), on(b, 1.0, 1.0, 1.0)], 40.0)).unwrap();
        }
        run(&mut w, 60);
        (w.body(b).unwrap().pose(), w.body(b).unwrap().velocity)
    };
    assert_eq!(flight(false), flight(true));
}

/// Десять килограммов между точкой в мире и тысячами тонн: лёгкое звено на натянутом канате стоит, а не дрожит.
#[test]
fn a_light_block_on_a_tight_cord_does_not_shake() {
    let mut w = new_world();
    let light = body(&mut w, &brick([1; 3], WOOL), at(-0.5, 396.0, -0.5), Quat::IDENTITY);
    let heavy = body(&mut w, &brick([12; 3], IRON), at(-6.0, 378.0, -6.0), Quat::IDENTITY);
    let mut upper = Cord::new([sky(0.0, 402.0, 0.0), on(light, 0.5, 1.0, 0.5)], 5.0);
    let mut lower = Cord::new([on(light, 0.5, 0.0, 0.5), on(heavy, 6.0, 12.0, 6.0)], 6.0);
    (upper.firmness, lower.firmness) = (4e9, 4e9);
    let ids = [upper, lower].map(|cord| w.add_cord(cord).unwrap());
    // толчок вбок
    w.body_mut(light).unwrap().velocity = [2.0, 0.0, 1.0];
    let mut fastest = 0.0f32;
    for tick in 0..400 {
        run(&mut w, 1);
        if tick > 150 {
            fastest = fastest.max(speed(&w, light));
        }
    }
    let weight = w.body(heavy).unwrap().mass() * 10.0;
    println!("лёгкое ходит со скоростью до {fastest:.4}; верх держит {:.4} веса, низ {:.4}", w.cord(ids[0]).unwrap().tension / weight, w.cord(ids[1]).unwrap().tension / weight);
    assert!(fastest < 0.03, "дрожит: {fastest}");
    ids.iter().for_each(|&id| near(w.cord(id).unwrap().tension, weight, 0.01, "натяжение"));
    assert!(w.body(light).unwrap().asleep());
}

/// Верёвка между столбами ловит корабль, как бы быстро он ни летел: он ложится на неё и отлетает не быстрее, чем пришёл.
#[test]
fn a_cord_between_posts_catches_a_ship() {
    for fast in [5.0f32, 30.0, 120.0] {
        let mut w = new_world();
        w.set_gravity(0.0);
        let ship = body(&mut w, &brick([4, 3, 2], STONE), at(-2.0, 398.5, -8.0), Quat::IDENTITY);
        let id = w.add_cord(Cord::new([sky(-6.0, 400.0, 0.0), sky(6.0, 400.0, 0.0)], 12.5)).unwrap();
        run(&mut w, 1);
        w.body_mut(ship).unwrap().velocity = [0.0, 0.0, fast];
        let (mut far, mut most) = (f64::MIN, 0.0f32);
        for _ in 0..(200.0 / fast) as usize + 40 {
            run(&mut w, 1);
            far = far.max(center(&w, ship)[2]);
            most = most.max(w.cord(id).unwrap().strain);
        }
        let after = speed(&w, ship);
        println!("{fast} блоков/с: дошёл до {far:.2}, назад {after:.2}, верёвка держала {:.0} кН", most / 1e3);
        assert!(far < 3.0 && most > 0.0, "прошёл сквозь верёвку: {far}");
        assert!(after < 1.02 * fast);
    }
}

/// Спящего на полу будит только новая сила: пока верёвка провисает, он спит, натянулась — поехал.
#[test]
fn a_sleeper_wakes_when_the_cord_pulls() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 3, STONE);
    let box_ = body(&mut w, &brick([1; 3], WOOL), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    let tug = body(&mut w, &brick([2; 3], STONE), at(3.0, 0.0, -0.5), Quat::IDENTITY);
    let id = w.add_cord(Cord::new([on(box_, 1.0, 0.5, 0.5), on(tug, 0.0, 0.5, 1.0)], 6.0)).unwrap();
    run(&mut w, 60);
    assert!([box_, tug].iter().all(|&b| w.body(b).unwrap().asleep()), "провисшая верёвка спать не мешает");
    let mut moved = None;
    for tick in 0..160 {
        w.body_mut(tug).unwrap().velocity = [2.0, 0.0, 0.0];
        run(&mut w, 1);
        if moved.is_none() && !w.body(box_).unwrap().asleep() {
            moved = Some((tick, w.cord(id).unwrap().length));
        }
    }
    let (tick, long) = moved.expect("потащила");
    println!("проснулся на тике {tick}, верёвка тогда {long:.3}");
    assert!((long - 6.0).abs() < 0.25, "раньше времени не будит: {long}");
    assert!(center(&w, box_)[0] > 8.0, "едет следом: {:?}", center(&w, box_));
    // груз висит и спит; кто-то ещё ложится на верёвку — просыпается, а груз на месте
    let mut w = new_world();
    let load = body(&mut w, &brick([2; 3], IRON), at(-1.0, 380.0, -1.0), Quat::IDENTITY);
    let id = w.add_cord(Cord::new([sky(0.0, 390.0, 0.0), on(load, 1.0, 2.0, 1.0)], 8.0)).unwrap();
    run(&mut w, 100);
    assert!(w.body(load).unwrap().asleep());
    let pull = w.cord(id).unwrap().tension;
    run(&mut w, 100);
    assert!(w.body(load).unwrap().asleep() && w.cord(id).unwrap().tension == pull && w.stats().groups == 0, "спящая верёвка ничего не стоит");
    w.pay(id, 9.0);
    run(&mut w, 100);
    assert!((height(&w, load) - 380.0).abs() < 0.01, "отпустили на блок — опустился: {}", height(&w, load));
}

/// Блок, на котором верёвка лежит, сломали — она выпрямляется, и груз падает на новую длину. Поставили рядом — не мешает.
#[test]
fn a_cord_notices_the_blocks_it_lies_on() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, AIR);
    build(&mut w, [([0, 20, 0], STONE), ([8, 20, 0], STONE)]);
    let id = w.add_cord(Cord::new([sky(-3.0, 22.0, 0.5), sky(4.0, 22.0, 0.5)], 100.0)).unwrap();
    for step in 0..=8 {
        w.hook(id, 0, sky(-3.0, 22.0 - step as f64, 0.5));
        w.hook(id, 1, sky(4.0, 22.0 - step as f64, 0.5));
        run(&mut w, 1);
    }
    assert_eq!(w.cord(id).unwrap().bends().len(), 2);
    let load = body(&mut w, &brick([1; 3], STONE), at(1.0 + 1.0 / 16.0 - 0.5, 13.0, 0.0), Quat::IDENTITY);
    w.hook(id, 1, on(load, 0.5, 1.0, 0.5));
    run(&mut w, 1);
    let long = w.cord(id).unwrap().length;
    w.pay(id, long);
    run(&mut w, 200);
    assert!((w.cord(id).unwrap().length - long).abs() < 0.01 && w.body(load).unwrap().asleep());
    let before = height(&w, load);
    build(&mut w, [([8, 20, 0], STONE)]);
    run(&mut w, 100);
    assert!(w.cord(id).unwrap().bends().is_empty(), "лежать больше не на чем: {:?}", w.cord(id).unwrap().bends());
    assert!(height(&w, load) < before - 4.0, "груз опустился: {} → {}", before, height(&w, load));
}

/// Лебёдка на краю загруженного мира: верёвка ждёт его и сквозь землю не проваливается.
#[test]
fn a_cord_waits_for_the_world() {
    let mut w = new_world();
    let b = body(&mut w, &brick([1; 3], STONE), at(0.0, 60.0, 0.0), Quat::IDENTITY);
    let id = w.add_cord(Cord::new([sky(60.0, 80.0, 0.5), on(b, 0.5, 1.0, 0.5)], 70.0)).unwrap();
    w.body_mut(b).unwrap().held = true;
    run(&mut w, 2);
    let wanted: Vec<_> = w.wanted().collect();
    assert!(wanted.len() > 4 && wanted.iter().any(|s| s[0] == 3), "просит землю под собой: {wanted:?}");
    for at in wanted {
        let states = if at[1] == 4 { vec![STONE; 4096] } else { vec![AIR; 4096] };
        let s = section(&w, &states);
        w.put_terrain(at, s);
    }
    run(&mut w, 2);
    assert!(w.cord(id).is_some());
}

/// Далеко от нуля и на любом числе потоков — бит в бит.
#[test]
fn cords_do_not_depend_on_place_or_threads() {
    let swing = |shift: [i32; 3], threads: usize| {
        let mut w = scene_world(Settings { threads, ..Settings::default() });
        w.set_gravity(10.0);
        let moved = |p: Point| far(p, shift);
        let mut loads = Vec::new();
        for i in 0..6 {
            let z = i as f64 * 9.0;
            let a = body(&mut w, &brick([2, 1, 1], PINE), moved(at(0.0, 60.0, z)), Quat::IDENTITY);
            let b = body(&mut w, &brick([1, 1, 3], IRON), moved(at(4.0 + i as f64 * 0.3, 55.0, z)), turned([0.0, 1.0, 0.2], 30.0 * i as f32));
            let mut cord = Cord::new([Hook { point: moved(at(1.0, 70.0, z)), ..sky(0.0, 0.0, 0.0) }, on(a, 1.0, 1.0, 0.5)], 9.0);
            cord.reel = Reel { speed: 0.4, most: 1e6, range: [2.0, 20.0] };
            w.add_cord(cord).unwrap();
            w.add_cord(Cord::new([on(a, 0.0, 0.0, 0.0), on(b, 0.5, 1.0, 1.5)], 6.0)).unwrap();
            loads.extend([a, b]);
        }
        for _ in 0..80 {
            w.step(TICK);
        }
        let zero = shift.map(|c| c as i64 * BLOCK);
        loads.iter().map(|&b| {
            let body = w.body(b).unwrap();
            let p = body.pose();
            ([0, 1, 2].map(|k| p.at[k] - zero[k]), p.rot, body.velocity, body.spin)
        }).collect::<Vec<_>>()
    };
    let one = swing([0; 3], 1);
    assert_eq!(one, swing([20_000_000, 0, -17_000_000], 1), "далеко от нуля");
    assert_eq!(one, swing([0; 3], 4), "в четыре потока");
}

/// Балка на двух верёвках, движимая игрой платформа и лебёдка на ней: сила та же, что у веса.
#[test]
fn a_crane_carries_its_load() {
    let mut w = new_world();
    let crane = w.add_body(Kind::Driven, Pose { at: at(0.0, 400.0, 0.0), rot: Quat::IDENTITY });
    let s = section(&w, &(0..4096).map(|i| if i < 256 { STONE } else { AIR }).collect::<Vec<_>>());
    w.put_section(crane, [0, 0, 0], s, &[]);
    let beam = body(&mut w, &brick([9, 1, 1], STONE), at(3.0, 390.0, 7.0), Quat::IDENTITY);
    let ids = [1.0, 8.0].map(|x| w.add_cord(Cord::new([on(crane, 3.0 + x, 0.0, 7.5), on(beam, x, 1.0, 0.5)], 9.0)).unwrap());
    let mut sum = 0.0;
    for tick in 0..400 {
        // разгоняется плавно, иначе балка раскачается
        let part = (tick as f32 / 100.0).min(1.0);
        w.body_mut(crane).unwrap().velocity = [3.0 * part, 0.5 * part, 0.0];
        run(&mut w, 1);
        if tick >= 200 {
            sum += ids.iter().map(|&id| w.cord(id).unwrap().tension).sum::<f32>() / 200.0;
        }
    }
    println!("две верёвки держат {:.4} веса", sum / (9.0 * TON));
    near(sum, 9.0 * TON, 0.02, "на двух верёвках");
    let (a, b) = (center(&w, beam), w.body(crane).unwrap().pose().at.map(|c| c as f64 / BLOCK as f64));
    assert!((a[0] - b[0] - 7.5).abs() < 0.5 && (a[1] - b[1] + 9.5).abs() < 0.05 && b[0] > 50.0, "балка {a:?} под краном {b:?}");
}

/// Конец несут в руке: пока верёвка провисает, спящему на другом конце до этого нет дела, а натянулась — просыпается.
#[test]
fn a_hand_carries_the_end_and_wakes_nobody() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 3, STONE);
    let ship = body(&mut w, &brick([3, 2, 3], PINE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    let id = w.add_cord(Cord::new([on(ship, 3.0, 1.0, 1.5), sky(4.0, 1.5, 1.5)], 20.0)).unwrap();
    run(&mut w, 60);
    assert!(w.body(ship).unwrap().asleep(), "провисшая верёвка спать не мешает");
    let mut woken = None;
    for tick in 0..100 {
        let x = 4.0 + 0.2 * tick as f64;
        w.hook(id, 1, sky(x, 1.5, 1.5));
        run(&mut w, 1);
        let long = w.cord(id).unwrap().length as f64;
        assert!((long - ((x - 3.0).powi(2) + 0.25).sqrt()).abs() < 0.02 || woken.is_some(), "верёвка идёт за рукой: {long} при {x}");
        if woken.is_none() && !w.body(ship).unwrap().asleep() {
            woken = Some(long);
        }
    }
    let long = woken.expect("натянулась — разбудила");
    println!("проснулся, когда до руки было {long:.2}");
    assert!((19.5..21.0).contains(&long), "раньше времени не будит: {long}");
}

/// Узел на грани блока: за угол верёвка уходит в обход и своего блока, а не сквозь него.
#[test]
fn a_cord_goes_round_the_block_it_is_tied_to() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, AIR);
    build(&mut w, [([0, 20, 0], STONE)]);
    // узел чуть над западной гранью, а рука обходит блок с юга и уходит на восток
    let knot = Hook { body: None, point: at(-5.0 / 64.0, 20.5, 0.5), cell: None };
    let id = w.add_cord(Cord::new([knot, sky(-3.0, 20.5, 0.5)], 60.0)).unwrap();
    run(&mut w, 2);
    assert!(w.cord(id).unwrap().bends().is_empty(), "прямо от грани — без изгибов: {:?}", w.cord(id).unwrap().bends());
    for step in 0..=60 {
        // полкруга радиусом три вокруг блока
        let angle = std::f64::consts::PI * (1.0 + step as f64 / 60.0);
        w.hook(id, 1, sky(0.5 + 3.5 * angle.cos(), 20.5, 0.5 - 3.5 * angle.sin()));
        run(&mut w, 1);
    }
    let cord = w.cord(id).unwrap();
    // от узла вдоль грани до южного ребра, мимо него до восточного и оттуда к руке
    let round = 1.0 / 16.0;
    let (own, face) = (((0.5 + round as f64).powi(2) + (round as f64 - 5.0 / 64.0).powi(2)).sqrt(), 1.0 + 2.0 * round);
    let rest = ((3.0f64 - round).powi(2) + (0.5 + round).powi(2)).sqrt();
    println!("изгибов {}, длина {:.4}, по расчёту {:.4}", cord.bends().len(), cord.length, own + face + rest);
    assert_eq!(cord.bends().len(), 2, "{:?}", cord.bends());
    assert!((cord.length as f64 - own - face - rest).abs() < 0.01);
}

/// Мир загружают: верёвку проложили раньше, чем пришла земля, на которой она лежит. Земля та же — лежит, как лежала, а сменилась — ложится
/// заново, и просить об этом никого не нужно.
#[test]
fn a_cord_is_laid_before_the_world_arrives() {
    let ends = |step: f64| [sky(-3.0, 22.0 - step, 0.5), sky(4.0, 22.0 - step, 0.5)];
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, AIR);
    build(&mut w, [([0, 20, 0], STONE)]);
    let id = w.add_cord(Cord::new(ends(0.0), 100.0)).unwrap();
    for step in 0..=8 {
        let [a, b] = ends(step as f64);
        w.hook(id, 0, a);
        w.hook(id, 1, b);
        run(&mut w, 1);
    }
    let (bends, long) = (w.cord(id).unwrap().bends().to_vec(), w.cord(id).unwrap().length);
    assert_eq!(bends.len(), 2);
    for stands in [true, false] {
        let mut w = new_world();
        let id = w.add_cord(Cord::new(ends(8.0), 100.0)).unwrap();
        assert!(w.lay(id, bends.clone()), "земли ещё нет, и верёвке верят на слово");
        for _ in 0..4 {
            w.step(TICK);
            assert_eq!(w.cord(id).unwrap().bends(), bends, "ждёт земли на прежнем месте");
            for at in w.wanted().collect::<Vec<_>>() {
                let block = |i: usize| stands && at == [0, 1, 0] && i == (4 << 8);
                let s = section(&w, &(0..4096).map(|i| if block(i) { STONE } else { AIR }).collect::<Vec<_>>());
                // земля приходит не вся сразу
                if at[0] >= 0 {
                    w.put_terrain(at, s);
                }
            }
        }
        for _ in 0..4 {
            for at in w.wanted().collect::<Vec<_>>() {
                let s = section(&w, &vec![AIR; 4096]);
                w.put_terrain(at, s);
            }
            w.step(TICK);
        }
        let cord = w.cord(id).unwrap();
        assert_eq!(cord.bends().len(), if stands { 2 } else { 0 }, "{:?}", cord.bends());
        assert!(!stands || (cord.length - long).abs() < 1e-3);
    }
    // а знакомый блок, которого уже нет, изгиба не держит
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, AIR);
    let id = w.add_cord(Cord::new(ends(8.0), 100.0)).unwrap();
    assert!(w.lay(id, bends) && w.cord(id).unwrap().bends().is_empty(), "лежать не на чем");
}

/// Столб забора. Номера состояний в этих проверках — до 31.
const POST: u32 = 30;

/// Для столкновений он в полтора блока высотой, а видно его на один.
fn posts(w: &mut World) {
    let post = w.blocks_mut().add_shape(Shape::from_boxes(&[[96, 0, 96, 160, 384, 160]]).unwrap());
    w.blocks_mut().set_state(POST, Block { shape: post, solid: true, ..Block::default() });
    w.weights_mut().set(POST, 100 * 1000, &Shape::from_boxes(&[[0, 0, 0, 256, 256, 256]]).unwrap());
}

/// Верёвка лежит на заборе, который видно, а не на том, через который не перепрыгнуть. И узлу на верхнем блоке столба нижний не мешает.
#[test]
fn a_cord_lies_on_the_fence_one_sees() {
    let mut w = new_world();
    posts(&mut w);
    floor(&mut w, [0, 0], 2, AIR);
    build(&mut w, [([0, 20, 0], POST), ([0, 21, 0], POST), ([5, 20, 0], POST)]);
    let mut knot = sky(0.5, 21.5, 0.5);
    knot.cell = Some([0, 21, 0]);
    let id = w.add_cord(Cord::new([knot, sky(10.5, 21.5, 0.5)], 40.0)).unwrap();
    run(&mut w, 3);
    assert!(w.cord(id).unwrap().bends().is_empty(), "{:?}", w.cord(id).unwrap().bends());
    for step in 1..=20 {
        w.hook(id, 1, sky(10.5, 21.5 - step as f64 * 0.2, 0.5));
        run(&mut w, 1);
    }
    let bends = w.cord(id).unwrap().bends().iter().map(|bend| bend.point().map(|c| c as f64 / BLOCK as f64)).collect::<Vec<_>>();
    println!("через забор: {bends:?}");
    // узел выше забора всего на полблока, и ложится она на дальнее его ребро
    assert_eq!(bends.len(), 1);
    assert!((bends[0][1] - 21.0625).abs() < 1e-6 && (bends[0][0] - 5.6875).abs() < 1e-6, "{bends:?}");
}

/// На сколько надо сдвинуть верёвку вбок, чтобы она вышла из этих коробок: `[нижний угол, верхний]` в осях тела или мира.
fn stuck(w: &World, cord: Id, owner: Option<Id>, boxes: &[[[f64; 3]; 2]]) -> f64 {
    let c = w.cord(cord).unwrap();
    let ends = c.hooks.map(|hook| (hook.body, hook.point));
    let path = std::iter::once(ends[0]).chain(c.bends().iter().map(|bend| (bend.body, bend.point()))).chain([ends[1]]);
    let path: Vec<[f64; 3]> = path.map(|(body, p)| {
        let there = body.map_or(p, |b| w.body(b).unwrap().frame().point(p));
        owner.map_or(there, |b| w.body(b).unwrap().frame().local(there)).map(|c| c as f64 / BLOCK as f64)
    }).collect();
    let mut most = 0.0f64;
    for (pair, [low, high]) in path.windows(2).flat_map(|pair| boxes.iter().map(move |b| (pair, b))) {
        // какая часть отрезка внутри
        let (mut from, mut to) = (0.0f64, 1.0f64);
        for k in 0..3 {
            let way = pair[1][k] - pair[0][k];
            let [a, b] = [low[k], high[k]].map(|side| (side - pair[0][k]) / if way.abs() > 1e-12 { way } else { 1e-12 });
            (from, to) = (from.max(a.min(b)), to.min(a.max(b)));
        }
        if from < to {
            let inner = [from, to].map(|t| [0, 1, 2].map(|k| pair[0][k] + (pair[1][k] - pair[0][k]) * t));
            let out = |k: usize| f64::min(f64::max(inner[0][k], inner[1][k]) - low[k], high[k] - f64::min(inner[0][k], inner[1][k]));
            most = most.max((0..3).map(out).fold(f64::INFINITY, f64::min));
        }
    }
    most
}

/// Ящик падает на балку, плиту, стенку из дверей или ряд столбов, кувыркается через них и повисает, а верёвка вьётся под ним и вокруг него.
/// Сквозь блоки она не проходит никогда, даже когда ящик прижал её своим углом, — и в мире, и на корабле, который сам качается.
#[test]
fn a_tumbling_load_never_pulls_its_cord_through() {
    let (mut worst, mut bends, mut over) = ((0.0f64, 0, 0), 0, 0);
    for seed in 0..140u32 {
        let mut dice = seed.wrapping_mul(2654435761) ^ 0x9e37;
        let mut roll = |low: f64, high: f64| {
            dice = dice.wrapping_mul(1664525).wrapping_add(1013904223);
            low + (high - low) * ((dice >> 8) as f64 / (1u32 << 24) as f64)
        };
        let mut w = new_world();
        posts(&mut w);
        floor(&mut w, [0, 0], 4, STONE);
        // из чего преграда, её клетки, и сплошные куски из них
        let (state, ranges): (u32, Vec<[[i32; 3]; 2]>) = match seed % 7 {
            0 => (PINE, vec![[[9, 8, 2], [20, 9, 3]]]),
            1 => (PINE, vec![[[9, 8, 2], [14, 9, 3]], [[15, 8, 2], [20, 9, 3]], [[9, 5, 0], [20, 6, 1]]]),
            2 => (SLAB, vec![[[9, 8, 2], [20, 9, 3]]]),
            3 => (EAVE, vec![[[12, 8, 0], [17, 9, 5]]]),
            4 => (LEAF, vec![[[14, 3, -1], [15, 9, 6]]]),
            5 => (POST, (10..19).map(|x| [[x, 8, 2], [x + 1, 9, 3]]).collect()),
            _ => (PINE, vec![[[12, 7, 1], [17, 9, 4]]]),
        };
        let shape = match state {
            SLAB => [[0.0; 3], [1.0, 0.5, 1.0]],
            EAVE => [[0.0, 0.5, 0.0], [1.0; 3]],
            LEAF => [[0.0; 3], [0.1875, 1.0, 1.0]],
            POST => [[0.375, 0.0, 0.375], [0.625, 1.0, 0.625]],
            _ => [[0.0; 3], [1.0; 3]],
        };
        let aboard = seed % 2 == 1;
        // корабль стоит в (16, 8, 2), и клетки у него свои
        let middle = if aboard { [16, 8, 2] } else { [0; 3] };
        let boxes: Vec<_> = ranges.iter().map(|[low, high]| {
            [[0, 1, 2].map(|k| (low[k] - middle[k]) as f64 + shape[0][k]), [0, 1, 2].map(|k| (high[k] - 1 - middle[k]) as f64 + shape[1][k])]
        }).collect();
        let cells: Vec<_> = ranges.iter().flat_map(|[low, high]| {
            brick([0, 1, 2].map(|k| high[k] - low[k]), state).into_iter().map(move |(at, state)| ([0, 1, 2].map(|k| at[k] + low[k] - middle[k]), state))
        }).collect();
        let sway = [1, 1, 1].map(|_| roll(-0.35, 0.35) as f32);
        let ship = if aboard {
            let ship = body(&mut w, &cells, at(16.0, 8.0, 2.0), Quat::IDENTITY);
            w.body_mut(ship).unwrap().kind = Kind::Driven;
            Some(ship)
        } else {
            build(&mut w, cells);
            None
        };
        let size = [1, 1, 1].map(|_| roll(1.0, 4.0) as i32);
        let turn = turned([roll(-1.0, 1.0) as f32, roll(-1.0, 1.0) as f32, roll(-1.0, 1.0) as f32], roll(0.0, 180.0) as f32);
        let load = body(&mut w, &brick(size, if seed % 3 == 0 { IRON } else { PINE }), at(13.0 + roll(0.0, 2.0), roll(14.0, 17.0), roll(-1.5, 2.0)), turn);
        let hook = Hook { body: Some(load), point: at(size[0] as f64 / 2.0, size[1] as f64 + 0.08, size[2] as f64 / 2.0), cell: Some([size[0] / 2, size[1] - 1, size[2] / 2]) };
        let id = w.add_cord(Cord::new([sky(14.5, 1.5, 10.5), hook], roll(14.0, 20.0) as f32)).unwrap();
        for tick in 0..260 {
            if let Some(ship) = ship {
                w.body_mut(ship).unwrap().spin = sway.map(|c| c * (tick as f32 * 0.04).cos());
            }
            run(&mut w, 1);
            let deep = stuck(&w, id, ship, &boxes);
            if tick == 0 && deep > 0.0 {
                // прямая с самого начала шла сквозь них
                break;
            }
            bends = bends.max(w.cord(id).unwrap().bends().len());
            if deep > worst.0 {
                worst = (deep, seed, tick);
            }
        }
        over += w.cord(id).unwrap().bends().iter().any(|bend| bend.body == ship && bend.rib.block[1] >= 5 - middle[1]) as u32;
    }
    println!("глубже всего верёвка зашла в блоки на {:.4} (ящик {}, тик {}); изгибов до {bends}, повисли {over}", worst.0, worst.1, worst.2);
    // узел торчит из ящика на 0,08 блока, и ящик, лёжа на нём, вдавливает его в блоки
    assert!(worst.0 < 0.16, "верёвка прошла сквозь блоки на {:.3}: ящик {}, тик {}", worst.0, worst.1, worst.2);
    assert!(over > 20, "повисло всего {over}");
}
