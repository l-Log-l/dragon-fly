//! Устройства блоков: тяга, шар, крыло, гребной винт. Всё сверяется с законом: с формулой, а не с тем, что вышло в прошлый раз.

mod common;
use common::*;
use kernel::rot::Quat;
use solver::small::{length, scaled, sub3, V3};
use std::f64::consts::PI;
use world::cord::{Cord, Hook};
use world::device::{Ballast, Curve, Device, Medium, Thrust, Wing, NORMAL};
use world::helm::{Gyro, Helm};
use world::medium::Air;
use world::{Settings, World};

#[test]
fn a_rocket_obeys_newton() {
    let mut w = void();
    let id = body(&mut w, &brick([2, 2, 2], STONE), at(0.0, 0.0, 0.0), turned([0.0, 0.0, 1.0], 30.0));
    let from = center(&w, id);
    // 8 т и 80 кН: 10 блоков/с²
    fit(&mut w, id, 0, engine([1.0, 1.0, 1.0], [1.0, 0.0, 0.0], 8e4));
    run(&mut w, 100);
    let (sin, cos) = 30f32.to_radians().sin_cos();
    near(velocity(&w, id), [50.0 * cos, 50.0 * sin, 0.0], 0.01, "за 5 с");
    let path = center(&w, id)[0] - from[0];
    assert!((path / (125.0 * cos as f64) - 1.0).abs() < 0.01, "путь {path}");
    assert!(length(&spin(&w, id)) < 1e-4, "тяга через центр масс не крутит");
    // половина тяги, а потом — обратный ход
    fit(&mut w, id, 0, Thrust { power: 0.5, ..engine([1.0, 1.0, 1.0], [1.0, 0.0, 0.0], 8e4) });
    run(&mut w, 20);
    near(velocity(&w, id), scaled(&[cos, sin, 0.0], 55.0), 0.01, "в полсилы ещё секунду");
    fit(&mut w, id, 0, Thrust { power: -1.0, ..engine([1.0, 1.0, 1.0], [1.0, 0.0, 0.0], 8e4) });
    run(&mut w, 110);
    near(velocity(&w, id), [0.0; 3], 0.02, "обратный ход погасил всё");
    // снятое устройство не тянет
    assert!(w.fit(id, [0, 0, 0], 0, None));
    run(&mut w, 20);
    near(velocity(&w, id), [0.0; 3], 0.02, "без двигателя");
}

#[test]
fn thrust_equal_to_weight_hangs_and_sleeps() {
    let mut w = void();
    w.set_gravity(10.0);
    let id = body(&mut w, &brick([3, 1, 3], STONE), at(0.0, 100.0, 0.0), Quat::IDENTITY);
    fit(&mut w, id, 0, lift([1.5, 0.5, 1.5], 9e4));
    let from = center(&w, id);
    run(&mut w, 400);
    let off = (0..3).map(|i| (center(&w, id)[i] - from[i]).abs()).fold(0.0, f64::max);
    println!("за 20 с сдвинулось на {off:.2e}");
    assert!(off < 2e-3 && w.body(id).unwrap().asleep(), "висит и спит");
    // то же самое ещё раз — не новость, а чуть больше — уже новость
    fit(&mut w, id, 0, lift([1.5, 0.5, 1.5], 9e4));
    assert!(w.body(id).unwrap().asleep(), "ничего не сменилось");
    fit(&mut w, id, 0, lift([1.5, 0.5, 1.5], 9.9e4));
    run(&mut w, 40);
    near(velocity(&w, id), [0.0, 2.0, 0.0], 0.005, "тяга на десятую больше веса, 2 с");
    // а без тяги падает
    assert!(w.fit(id, [0, 0, 0], 0, None));
    run(&mut w, 20);
    near(velocity(&w, id), [0.0, -8.0, 0.0], 0.005, "и секунду без неё");
}

/// Тяга, что убывает со скоростью: `v = V·(1 − e^(−F·t/(m·V)))`.
#[test]
fn a_fading_thrust_tends_to_its_speed() {
    let mut w = void();
    let id = body(&mut w, &brick([1, 1, 1], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    fit(&mut w, id, 0, Thrust { curve: Curve::new(&[[0.0, 1e4], [20.0, 0.0]]).unwrap(), ..engine([0.5; 3], [0.0, 0.0, 1.0], 0.0) });
    for second in 1..=10 {
        run(&mut w, 20);
        let want = 20.0 * (1.0 - (-0.5 * second as f64).exp());
        near(velocity(&w, id), [0.0, 0.0, want as f32], 0.05, &format!("{second} с"));
    }
}

/// Закреплённый корабль стоит, и двигатели на нём молчат, а отпустили — тянут снова.
#[test]
fn a_held_ship_has_silent_engines() {
    let mut w = void();
    let id = body(&mut w, &brick([1, 1, 1], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    fit(&mut w, id, 0, engine([0.5; 3], [1.0, 0.0, 0.0], 1e4));
    let mean = |w: &World| w.devices(id).next().unwrap().mean;
    run(&mut w, 10);
    assert!((mean(&w) - 1e4).abs() < 1.0);
    w.body_mut(id).unwrap().held = true;
    let from = center(&w, id);
    run(&mut w, 10);
    assert!(mean(&w) == 0.0 && center(&w, id) == from, "держат, а тянет {}", mean(&w));
    w.body_mut(id).unwrap().held = false;
    run(&mut w, 10);
    assert!((mean(&w) - 1e4).abs() < 1.0);
    near(velocity(&w, id), [10.0, 0.0, 0.0], 0.01, "полсекунды до и полсекунды после");
}

/// У крутой кривой излом: полная тяга до 20 блоков/с, а сразу за ними ничего. Скорость на нём замирает, а не прыгает.
#[test]
fn a_steep_curve_does_not_shake() {
    let mut w = void();
    w.set_gravity(10.0);
    let id = body(&mut w, &brick([1, 1, 1], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    fit(&mut w, id, 0, Thrust { curve: Curve::new(&[[0.0, 1e5], [20.0, 1e5], [20.01, 0.0]]).unwrap(), ..engine([0.5; 3], [0.0, 1.0, 0.0], 0.0) });
    run(&mut w, 60);
    let mut last = velocity(&w, id)[1];
    for _ in 0..100 {
        run(&mut w, 1);
        let now = velocity(&w, id)[1];
        // держит десятую полной тяги: столько весит тело
        assert!((now - 20.009).abs() < 1e-3 && (now - last).abs() < 1e-4, "{last} → {now}");
        last = now;
    }
}

#[test]
fn thrust_off_center_turns() {
    let mut w = void();
    let id = body(&mut w, &brick([2, 2, 2], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    // куб: I = m·a²/6; сила вдоль x на блок выше середины
    let inertia = 8000.0 * 4.0 / 6.0;
    fit(&mut w, id, 0, engine([1.0, 2.0, 1.0], [1.0, 0.0, 0.0], 1000.0));
    run(&mut w, 10);
    near(spin(&w, id), [0.0, 0.0, -500.0 / inertia], 1e-5, "вращение за полсекунды");
    // две силы врозь: ход складывается, а вращение нет
    let mut w = void();
    let id = body(&mut w, &brick([2, 2, 2], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    fit(&mut w, id, 0, engine([1.0, 2.0, 1.0], [1.0, 0.0, 0.0], 1000.0));
    fit(&mut w, id, 1, engine([1.0, 0.0, 1.0], [1.0, 0.0, 0.0], 1000.0));
    run(&mut w, 40);
    near(velocity(&w, id), [0.5, 0.0, 0.0], 1e-4, "два двигателя за 2 с");
    near(spin(&w, id), [0.0; 3], 1e-5, "и ни градуса");
}

#[test]
fn a_flywheel_turns_and_does_not_push() {
    let mut w = void();
    let id = body(&mut w, &brick([2, 2, 2], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    let inertia = 8000.0 * 4.0 / 6.0;
    // момент 1000 Н·м, где бы ни стоял
    fit(&mut w, id, 0, Thrust { twist: [0.0, 1.0, 0.0], ..engine([0.0, 0.0, 0.0], [0.0; 3], 1000.0) });
    run(&mut w, 40);
    near(spin(&w, id), [0.0, 2000.0 / inertia, 0.0], 1e-4, "вращение за 2 с");
    near(velocity(&w, id), [0.0; 3], 1e-6, "ход");
}

/// Двигатель крутится вместе с телом: скорость ходит по кругу радиуса `a/ω`.
#[test]
fn a_spinning_rocket_goes_in_circles() {
    let mut w = void();
    let id = body(&mut w, &brick([2, 2, 2], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    w.body_mut(id).unwrap().spin = [0.0, 3.0, 0.0];
    fit(&mut w, id, 0, engine([1.0, 1.0, 1.0], [1.0, 0.0, 0.0], 32_000.0));
    let from = center(&w, id);
    for tick in 1..=80 {
        run(&mut w, 1);
        let (sin, cos) = (3.0 * tick as f64 * 0.05).sin_cos();
        let want = [4.0 / 3.0 * sin, 0.0, 4.0 / 3.0 * (cos - 1.0)];
        let off = length(&sub3(&velocity(&w, id), &want.map(|c| c as f32)));
        assert!(off < 0.003, "тик {tick}: мимо на {off}");
    }
    let turn = 12.0f64;
    let want = [4.0 / 9.0 * (1.0 - turn.cos()), 0.0, 4.0 / 9.0 * (turn.sin() - turn)];
    let got = center(&w, id);
    let off = (0..3).map(|i| (got[i] - from[i] - want[i]).abs()).fold(0.0, f64::max);
    println!("за 4 с и 12 радиан мимо места на {off:.4} блока");
    assert!(off < 0.03);
}

/// Шар поднимается, пока воздух не станет слишком редким, и качается вокруг этой высоты с частотой `√(g·разрежение)`.
#[test]
fn a_balloon_finds_its_height() {
    let thinning = 0.01f64;
    let mut w = void();
    w.set_gravity(10.0);
    w.set_air(Air { density: NORMAL, thinning: thinning as f32, ..Air::default() });
    // подъёмная сила у моря — на пятую больше веса
    let height = 63.0 + 1.2f64.ln() / thinning;
    let mut release = |low: f64| {
        let id = body(&mut w, &brick([2, 2, 2], STONE), at(10.0 * low, height - 1.0 - low, 0.0), Quat::IDENTITY);
        fit(&mut w, id, 0, Thrust { medium: Medium::Air, ..lift([1.0, 1.0, 1.0], 1.2 * 8e4) });
        id
    };
    let (still, low) = (release(0.0), release(3.0));
    let (mut crossed, mut last) = (0.0, -3.0);
    for tick in 1..=200 {
        run(&mut w, 1);
        assert!((common::height(&w, still) - height).abs() < 0.02, "на своей высоте стоит");
        let now = common::height(&w, low) - height;
        if last < 0.0 && now >= 0.0 {
            crossed = tick as f64 - now / (now - last);
        }
        last = now;
    }
    let want = PI / 2.0 / (10.0 * thinning).sqrt();
    println!("прошёл свою высоту через {:.3} с, по закону {want:.3}", crossed * 0.05);
    assert!((crossed * 0.05 / want - 1.0).abs() < 0.03);
}

/// Подъёмная сила в точке над центром масс: корабль под ней — маятник, `T = 2π·√(I/(L·h))`. И размах сам не растёт и не гаснет.
#[test]
fn a_ship_swings_under_its_balloon() {
    for (high, seconds) in [(3.0, 20), (0.3, 60)] {
        let mut w = void();
        w.set_gravity(10.0);
        let id = body(&mut w, &brick([2, 2, 2], STONE), at(0.0, 100.0, 0.0), turned([1.0, 0.0, 0.0], 0.1f32.to_degrees()));
        fit(&mut w, id, 0, lift([1.0, 1.0 + high, 1.0], 8e4));
        let from = center(&w, id);
        let lean = |w: &World| -w.body(id).unwrap().frame().axes.apply([0, 0, 1 << 32])[1] as f64 / (1u64 << 32) as f64;
        let (mut crossings, mut last, mut most) = (Vec::new(), lean(&w), 0.0f64);
        for tick in 0..seconds * 20 {
            run(&mut w, 1);
            let now = lean(&w);
            if last < 0.0 && now >= 0.0 {
                crossings.push(tick as f64 - now / (now - last));
            }
            last = now;
            if tick > seconds * 15 {
                most = most.max(now.abs());
            }
        }
        let period = (crossings[crossings.len() - 1] - crossings[0]) / (crossings.len() - 1) as f64 * 0.05;
        let want = 2.0 * PI * (8000.0 * 4.0 / 6.0 / (8e4 * high)).sqrt() * (1.0 + 0.01 / 16.0);
        println!("шар на {high} выше: период {period:.4}, по закону {want:.4}; размах в конце {most:.4} из 0,1");
        assert!((period / want - 1.0).abs() < 0.01 && (most - 0.1).abs() < 0.004, "{period} вместо {want}, размах {most}");
        let off = (0..3).map(|i| (center(&w, id)[i] - from[i]).abs()).fold(0.0, f64::max);
        assert!(off < 0.02, "сам он с места не сходит: {off}");
    }
}

/// Насколько пластина тянет поперёк себя: та же формула, что у корпуса корабля.
fn pressure(aspect: f64, sine: f64) -> f64 {
    let slope = (2.0 * PI * aspect / (2.0 + (aspect * aspect + 4.0).sqrt())).max(1.1);
    1.0 / (1.0 / slope + (1.0 / 1.1 - 1.0 / slope) * sine)
}

/// Крыло держит по формуле Хелмбольда. Сам корпус тоже держит, поэтому рядом летит такой же без крыла.
#[test]
fn a_wing_lifts_by_the_book() {
    let mut w = sky();
    let angle = 6f32.to_radians();
    let pair = [0.0, 100.0].map(|z| {
        let id = body(&mut w, &brick([4, 4, 4], STONE), at(0.0, 0.0, z), turned([0.0, 0.0, 1.0], 6.0));
        w.body_mut(id).unwrap().velocity = [50.0, 0.0, 0.0];
        id
    });
    fit(&mut w, pair[0], 0, Wing { at: at(2.0, 2.0, 2.0), normal: [0.0, 1.0, 0.0], area: 40.0, aspect: 6.0, ..Wing::default() });
    run(&mut w, 1);
    let got = scaled(&sub3(&velocity(&w, pair[0]), &velocity(&w, pair[1])), 64_000.0 / TICK);
    let force = 0.5 * 1.2 * 2500.0 * 40.0 * pressure(6.0, angle.sin() as f64) * angle.sin() as f64;
    // против нормали: поток набегает на крыло снизу
    let want = [-angle.sin() * force as f32, angle.cos() * force as f32, 0.0];
    near(got, want, 0.01 * force as f32, "сила крыла, Н");
}

/// Парашют: на предельной скорости вес держит давление, `½·ρ·v²·C·A = m·g`.
#[test]
fn a_parachute_falls_at_its_speed() {
    let mut w = sky();
    w.set_gravity(10.0);
    let id = body(&mut w, &brick([1, 1, 1], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    // над центром масс, иначе он перевернётся
    fit(&mut w, id, 0, Wing { at: at(0.5, 5.0, 0.5), normal: [0.0, 1.0, 0.0], area: 150.0, aspect: 1.0, ..Wing::default() });
    run(&mut w, 200);
    // у самого камня — и грань, и трение
    let own = 1.1 + 6.0 * 0.012;
    let want = (1e4f64 / (0.6 * (1.1 * 150.0 + own))).sqrt();
    near(velocity(&w, id), [0.0, -want as f32, 0.0], 0.01 * want as f32, "скорость под куполом");
}

/// Парус: ветер в спину разгоняет до своей скорости, а не быстрее.
#[test]
fn a_sail_goes_with_the_wind() {
    let mut w = void();
    w.set_air(Air { density: 1.2, wind: [10.0, 0.0, 0.0], ..Air::default() });
    let id = body(&mut w, &brick([1, 1, 1], WOOL), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    fit(&mut w, id, 0, Wing { at: at(0.5, 0.5, 0.5), normal: [1.0, 0.0, 0.0], area: 20.0, aspect: 1.0, ..Wing::default() });
    run(&mut w, 2);
    let early = velocity(&w, id)[0];
    run(&mut w, 400);
    let late = velocity(&w, id)[0];
    println!("за 0,1 с — {early:.2}, за 20 с — {late:.3} из 10");
    assert!(early > 5.0 && late > 9.5 && late <= 10.001);
}

/// Гребной винт тянет только в воде, а наполовину вынутый — вполовину. Телом меряем вместе с водой, которую оно увлекло.
#[test]
fn a_screw_needs_water() {
    let push = |high: f64, medium: Medium| {
        let mut w = scene_world(Settings { laws: true, ..Settings::default() });
        w.set_gravity(0.0);
        lake(&mut w, [0, 0], 2, 2);
        let id = body(&mut w, &brick([3, 3, 3], STONE), at(0.0, LEVEL + high, 0.0), Quat::IDENTITY);
        // винт — посередине
        fit(&mut w, id, 0, Thrust { medium, ..engine([1.5, 1.5, 1.5], [1.0, 0.0, 0.0], 1e5) });
        run(&mut w, 2);
        let whole = w.body(id).unwrap();
        (whole.velocity[0] * whole.mass() + whole.wake().0[0]) / (2.0 * TICK)
    };
    // в невесомости из воды тело ничто не выталкивает, поэтому глубина за два тика не меняется
    for (high, want) in [(1.0, 0.0), (-1.5, 0.5), (-1.75, 0.75), (-8.0, 1.0)] {
        let got = push(high, Medium::Water) / 1e5;
        println!("низ на {high} от поверхности: доля тяги {got:.3}, по закону {want}");
        assert!((got - want).abs() < 0.02, "{got} вместо {want}");
    }
    assert!((push(-8.0, Medium::Any) / 1e5 - 1.0).abs() < 0.02, "а ракете всё равно");
    assert_eq!(push(1.0, Medium::Air), 0.0, "воздуха в этом мире нет, и пропеллеру не за что взяться");
}

/// Пропеллеру важна скорость относительно воздуха, а не земли.
#[test]
fn a_propeller_feels_the_wind() {
    let mut w = void();
    w.set_air(Air { density: NORMAL, wind: [0.0, 0.0, -15.0], ..Air::default() });
    let fading = |medium| Thrust { medium, curve: Curve::new(&[[0.0, 1e4], [20.0, 0.0]]).unwrap(), ..engine([0.5; 3], [0.0, 0.0, 1.0], 0.0) };
    let ids = [(0.0, Medium::Air), (50.0, Medium::Any)].map(|(x, medium)| {
        let id = body(&mut w, &brick([1, 1, 1], IRON), at(x, 0.0, 0.0), Quat::IDENTITY);
        fit(&mut w, id, 0, fading(medium));
        id
    });
    run(&mut w, 1);
    // встречный ветер 15 оставляет пропеллеру четверть тяги, ракете — всю; на сам корпус он давит одинаково
    let got = (velocity(&w, ids[1])[2] - velocity(&w, ids[0])[2]) * 3000.0 / TICK;
    println!("разница тяги {got:.0} Н из 7500");
    assert!((got - 7500.0).abs() < 75.0);
}

#[test]
fn a_device_goes_with_its_block() {
    let mut w = void();
    let id = body(&mut w, &brick([3, 1, 1], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    assert!(w.fit(id, [2, 0, 0], 0, Some(engine([1.0, 0.5, 0.5], [1.0, 0.0, 0.0], 3e4).into())));
    assert!(!w.fit(id, [2, 1, 0], 0, Some(engine([1.0, 0.5, 0.5], [1.0, 0.0, 0.0], 3e4).into())), "в пустой клетке ему не на чем стоять");
    assert!(!w.fit(id + 1, [0, 0, 0], 0, Some(engine([0.5; 3], [1.0, 0.0, 0.0], 1.0).into())), "тела нет");
    run(&mut w, 20);
    near(velocity(&w, id), [10.0, 0.0, 0.0], 0.01, "секунда тяги");
    // блок вынули, осталось два
    let s = section(&w, &states(&brick([2, 1, 1], STONE)));
    assert!(w.put_section(id, [0, 0, 0], s, &[]));
    assert_eq!(w.devices(id).count(), 0, "ушло вместе с блоком");
    run(&mut w, 20);
    near(velocity(&w, id), [10.0, 0.0, 0.0], 0.02, "дальше летит сам");
}

/// Двигатель на хрупком блоке: ударились о стену, блок разбился, тяга кончилась в том же тике.
#[test]
fn a_smashed_block_stops_pulling() {
    let mut w = new_world();
    w.set_gravity(0.0);
    floor(&mut w, [0, 0], 2, STONE);
    build(&mut w, (0..8).flat_map(|y| (0..8).map(move |z| ([12, y, z], IRON))));
    let mut cells = brick([4, 2, 2], STONE);
    cells.push(([4, 0, 0], GLASS));
    let id = body(&mut w, &cells, at(0.0, 3.0, 3.0), Quat::IDENTITY);
    w.body_mut(id).unwrap().velocity = [30.0, 0.0, 0.0];
    assert!(w.fit(id, [4, 0, 0], 3, Some(engine([2.0, 1.0, 1.0], [1.0, 0.0, 0.0], 1e5).into())));
    let mut smashed = false;
    for _ in 0..40 {
        run(&mut w, 1);
        smashed |= w.smashed().iter().any(|s| s.body == Some(id) && s.block == [4, 0, 0]);
        assert_eq!(w.devices(id).count(), if smashed { 0 } else { 1 });
    }
    assert!(smashed, "стекло о железо на 30 блоках/с");
}

/// Какой бы силы ни было устройство, мир не ломается: скорость ограничена, числа конечны.
#[test]
fn nonsense_is_refused_and_monsters_are_tamed() {
    let mut w = sky();
    w.set_gravity(10.0);
    let id = body(&mut w, &brick([1, 1, 1], WOOL), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    for bad in [f32::NAN, f32::INFINITY, -f32::INFINITY] {
        assert!(!w.fit(id, [0; 3], 0, Some(engine([0.5; 3], [bad, 0.0, 0.0], 1.0).into())));
        assert!(!w.fit(id, [0; 3], 0, Some(Thrust { power: bad, ..engine([0.5; 3], [1.0, 0.0, 0.0], 1.0) }.into())));
        assert!(!w.fit(id, [0; 3], 0, Some(Wing { area: bad, ..Wing::default() }.into())));
        assert!(Curve::new(&[[0.0, bad]]).is_none() && Curve::new(&[[bad, 1.0]]).is_none());
    }
    assert!(Curve::new(&[]).is_none() && Curve::new(&[[1.0, 1.0], [1.0, 2.0]]).is_none(), "пустая и та, что стоит на месте");
    assert_eq!(w.devices(id).count(), 0);
    // десять килограммов шерсти и тяга ракеты-носителя, да ещё и сбоку
    fit(&mut w, id, 0, engine([0.5, 3.0, 0.5], [1.0, 0.0, 0.0], 1e9));
    fit(&mut w, id, 1, lift([0.5, 5.0, 0.5], 1e9));
    fit(&mut w, id, 2, Thrust { curve: Curve::new(&[[0.0, 1e9], [1.0, -1e9]]).unwrap(), ..engine([0.5; 3], [0.0, 0.0, 1.0], 0.0) });
    fit(&mut w, id, 3, Wing { at: at(0.5, 0.5, 9.0), normal: [0.0, 0.0, 1.0], area: 1e5, aspect: 6.0, ..Wing::default() });
    for _ in 0..200 {
        run(&mut w, 1);
        let b = w.body(id).unwrap();
        assert!(length(&b.velocity) < 801.0 && b.velocity.iter().chain(&b.spin).all(|c| c.is_finite()), "{:?} {:?}", b.velocity, b.spin);
    }
    assert!(World::load(&w.save(), 1).is_ok(), "и снимок с таким телом читается");
}

/// Двигатель жмёт корабль к стене: стена держит ровно столько, сколько он тянет, и никто не дрожит.
#[test]
fn a_ship_rests_against_a_wall() {
    let mut w = new_world();
    w.set_gravity(0.0);
    floor(&mut w, [0, 0], 2, STONE);
    build(&mut w, (0..8).flat_map(|y| (0..8).map(move |z| ([8, y, z], IRON))));
    let id = body(&mut w, &brick([2, 2, 2], STONE), at(5.0, 3.0, 3.0), Quat::IDENTITY);
    fit(&mut w, id, 0, Thrust { curve: Curve::new(&[[0.0, 4e4], [30.0, 0.0]]).unwrap(), ..engine([1.0; 3], [1.0, 0.0, 0.0], 0.0) });
    run(&mut w, 100);
    let from = center(&w, id);
    run(&mut w, 100);
    let off = (0..3).map(|i| (center(&w, id)[i] - from[i]).abs()).fold(0.0, f64::max);
    println!("упёрся в стену на {:.4}, за 5 с сдвинулся на {off:.2e}", from[0]);
    assert!((from[0] - 7.0).abs() < 0.01 && off < 1e-3 && w.body(id).unwrap().asleep());
}

/// Сто двигателей на корабле и десять кораблей, каждый второй — со штурвалом и на верёвке у соседа: ответ один и тот же, сколько бы потоков ни
/// считало и в каком порядке ни ставили.
#[test]
fn threads_and_order_change_nothing() {
    let fly = |threads: usize, backwards: bool| {
        let mut w = scene_world(Settings { heights: [0, 0], laws: true, threads, ..Settings::default() });
        w.set_air(Air { density: 1.2, thinning: 1e-4, wind: [3.0, 0.0, 1.0], ..Air::default() });
        let mut last = None;
        for ship in 0..10 {
            let id = body(&mut w, &brick([10, 1, 10], PINE), at(20.0 * ship as f64, 50.0, 0.0), turned([0.3, 1.0, 0.2], 13.0 * ship as f32));
            let steered = ship % 2 == 1;
            let mut cells: Vec<i32> = (0..100).collect();
            if backwards {
                cells.reverse();
            }
            for i in cells {
                let (x, z) = (i % 10, i / 10);
                let point = [x as f64 + 0.5, 1.0, z as f64 + 0.5];
                let device: Device = match i % 3 {
                    0 => Thrust { medium: Medium::Air, curve: Curve::new(&[[-5.0, 1.8e4], [10.0, 1.5e4], [40.0, 0.0]]).unwrap(), ..engine(point, [0.0, 1.0, 0.0], 0.0) }.into(),
                    1 if steered => Thrust { obeys: Some([-0.2, 1.0]), ..engine(point, [0.0, 1.0, 0.0], 2e3 * i as f32) }.into(),
                    1 => lift(point, 1e3 * i as f32 / 10.0).into(),
                    _ => Wing { at: at(point[0], point[1], point[2]), normal: [0.6, 0.8, 0.0], area: 3.0, aspect: 4.0, ..Wing::default() }.into(),
                };
                assert!(w.fit(id, [x, 0, z], (i % 4) as u8, Some(device)));
            }
            if let Some(tug) = last.filter(|_| steered) {
                fit(&mut w, id, 50, Helm { way: [Some(2.0), Some(0.5), None], turn: [None, Some(0.1), None], up: Some([0.0, 1.0, 0.0]), pace: 5.0 });
                fit(&mut w, id, 51, Gyro { most: 2e5, level: true, still: false });
                let hook = |id, x| Hook { body: Some(id), point: at(x, 1.0, 5.0), cell: None };
                w.add_cord(Cord::new([hook(tug, 9.0), hook(id, 1.0)], 12.0)).unwrap();
            }
            last = Some(id);
        }
        run(&mut w, 60);
        w.save()
    };
    let one = fly(1, false);
    assert!(one == fly(4, false), "четыре потока");
    assert!(one == fly(1, true), "другой порядок");
}

#[test]
fn devices_are_told_in_the_order_of_cells() {
    let mut w = void();
    let id = body(&mut w, &brick([2, 1, 1], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    let device: Device = engine([0.5; 3], [1.0, 0.0, 0.0], 5.0).into();
    assert!(w.fit(id, [1, 0, 0], 2, Some(device.clone())) && w.fit(id, [0, 0, 0], 7, Some(device.clone())));
    let list: Vec<_> = w.devices(id).map(|f| (f.cell, f.slot)).collect();
    assert_eq!(list, [([0, 0, 0], 7), ([1, 0, 0], 2)], "по порядку клеток");
    assert!(w.fit(id, [1, 0, 0], 2, None) && !w.fit(id, [1, 0, 0], 2, None), "снимать нечего");
    assert_eq!(w.devices(id).count(), 1);
}

fn load(middle: [f64; 3], size: V3, kilograms: f32) -> Ballast {
    Ballast::new(at(middle[0], middle[1], middle[2]), size, kilograms).unwrap()
}

/// Груз весит там и столько, где и сколько весили бы такие же блоки: корабль с каменной башней и корабль с грузом на её месте от одного и того же
/// удара летят и кувыркаются одинаково.
#[test]
fn ballast_is_worth_the_same_blocks() {
    let fly = |loaded: bool| {
        let mut w = void();
        let mut cells = brick([6, 1, 4], PINE);
        if !loaded {
            cells.extend(brick([2, 5, 1], STONE).into_iter().map(|([x, y, z], state)| ([x + 3, y + 1, z], state)));
        }
        let id = body(&mut w, &cells, at(5.0, 0.0, -3.0), turned([1.0, 2.0, 0.5], 40.0));
        if loaded {
            fit(&mut w, id, 0, load([4.0, 3.5, 0.5], [2.0, 5.0, 1.0], 10_000.0));
        }
        assert_eq!(w.body(id).unwrap().mass(), 22_000.0);
        w.body_mut(id).unwrap().strike([3e4, -2e4, 1e4], at(7.0, 1.0, -2.0));
        run(&mut w, 60);
        (velocity(&w, id), spin(&w, id), center(&w, id))
    };
    let (blocks, ballast) = (fly(false), fly(true));
    assert!(length(&blocks.1) > 0.3, "крутится {:?}", blocks.1);
    near(ballast.0, blocks.0, 1e-5, "ход");
    near(ballast.1, blocks.1, 1e-4, "вращение");
    near([0, 1, 2].map(|i| (ballast.2[i] - blocks.2[i]) as f32), [0.0; 3], 1e-3, "место через 3 с");
}

/// Перелили воду на ходу: блоки остались, где были, и ни один не дёрнулся. А слили — масса, центр и поворот прежние до бита.
#[test]
fn ballast_moves_the_middle_and_not_the_blocks() {
    let mut w = void();
    let id = body(&mut w, &brick([8, 1, 3], PINE), at(0.0, 0.0, 0.0), turned([0.0, 0.0, 1.0], 25.0));
    let b = w.body_mut(id).unwrap();
    (b.velocity, b.spin) = ([4.0, 0.0, 1.0], [0.3, 0.5, -0.2]);
    run(&mut w, 10);
    let look = |w: &World| {
        let b = w.body(id).unwrap();
        let pose = b.pose();
        (pose.at, b.velocity_at(pose.at), b.mass(), b.center_in_world())
    };
    let empty = look(&w);
    for (kilograms, middle) in [(500.0, 7.5), (12_000.0, 7.5), (12_000.0, 1.0)] {
        fit(&mut w, id, 0, load([middle, 1.0, 1.5], [1.0; 3], kilograms));
        let now = look(&w);
        assert!((0..3).all(|i| (now.0[i] - empty.0[i]).abs() <= 1 << 8), "угол корабля на месте");
        near(now.1, empty.1, 1e-5, "и скорость его прежняя");
        assert_eq!(now.2, 12_000.0 + kilograms);
        let shift = length(&[0, 1, 2].map(|i| (now.3[i] - empty.3[i]) as f32 / kernel::fixed::BLOCK as f32));
        let want = kilograms / (12_000.0 + kilograms) * (middle as f32 - 4.0).hypot(0.5);
        assert!((shift - want).abs() < 1e-3, "середина сместилась на {shift}, по закону {want}");
    }
    assert!(w.fit(id, [0; 3], 0, None));
    let after = look(&w);
    assert_eq!((after.2, after.3), (empty.2, empty.3), "ни крошки не осталось");
}

/// Залили бак — корабль сел глубже ровно на вес воды. Спящего будит только новый вес, а разбили бак — и вес ушёл.
#[test]
fn a_full_tank_sinks_the_ship_deeper() {
    let mut w = scene_world(Settings { laws: true, ..Settings::default() });
    lake(&mut w, [0, 0], 2, 2);
    let mut cells = brick([6, 2, 6], PINE);
    cells.push(([2, 2, 2], WOOL));
    let id = body(&mut w, &cells, at(-3.0, LEVEL - 1.0, -3.0), Quat::IDENTITY);
    run(&mut w, 400);
    let sleeps = |w: &World| w.body(id).unwrap().asleep();
    let (dry, floats) = (w.body(id).unwrap().pose().at[1], sleeps(&w));
    let deeper = |w: &World| (dry - w.body(id).unwrap().pose().at[1]) as f64 / kernel::fixed::BLOCK as f64;
    let full = load([3.0, 2.5, 3.0], [1.0; 3], 9000.0);
    assert!(floats && w.fit(id, [2, 2, 2], 1, Some(full.into())) && !sleeps(&w));
    run(&mut w, 600);
    println!("сел на {:.4}, по закону 0.25", deeper(&w));
    assert!((deeper(&w) - 0.25).abs() < 0.01 && sleeps(&w));
    assert!(w.fit(id, [2, 2, 2], 1, Some(full.into())) && sleeps(&w), "тот же вес — не новость");
    let s = section(&w, &states(&brick([6, 2, 6], PINE)));
    assert!(w.put_section(id, [0, 0, 0], s, &[]));
    assert_eq!((w.devices(id).count(), w.body(id).unwrap().mass()), (0, 36_000.0), "бак вынули вместе с водой");
    run(&mut w, 600);
    println!("всплыл, остаток {:.4}", deeper(&w));
    assert!(deeper(&w).abs() < 0.01);
}

#[test]
fn impossible_ballast_is_refused() {
    let new = |size: V3, kilograms: f32| Ballast::new([0; 3], size, kilograms);
    for bad in [f32::NAN, f32::INFINITY, -1.0, 1e12] {
        assert!(new([1.0; 3], bad).is_none() && new([1.0, bad, 1.0], 1.0).is_none(), "{bad}");
    }
    assert!(Ballast::new([i64::MAX; 3], [1.0; 3], 1.0).is_none());
    let mut w = void();
    let id = body(&mut w, &brick([1, 1, 1], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    assert!(!w.fit(id, [0; 3], 0, Some(load([5000.0, 0.0, 0.0], [1.0; 3], 1.0).into())), "слишком далеко от своего блока");
    // самый тяжёлый и самый длинный: мир не ломается и с таким
    fit(&mut w, id, 0, load([4000.0, 0.0, 0.0], [4096.0; 3], 1e9));
    w.body_mut(id).unwrap().strike([1e9, 0.0, 1e9], at(0.0, 0.0, 0.0));
    run(&mut w, 20);
    assert!(velocity(&w, id).iter().chain(&spin(&w, id)).all(|c| c.is_finite()));
    assert!(World::load(&w.save(), 1).is_ok());
    // пустой бак ничего не меняет
    fit(&mut w, id, 0, load([0.5; 3], [1.0; 3], 0.0));
    assert_eq!(w.body(id).unwrap().mass(), 1000.0);
}

/// Состояния клеток нулевой секции.
fn states(cells: &[([i32; 3], u32)]) -> Vec<u32> {
    let mut out = vec![AIR; kernel::section::CELLS];
    for (at, state) in cells {
        out[kernel::section::cell(at[0] as usize, at[1] as usize, at[2] as usize)] = *state;
    }
    out
}

/// Поле тянет всё тело разом и не вертит его, а ветер места складывается с ветром мира и несёт парус; спящего то же самое поле не будит.
#[test]
fn a_field_pulls_and_a_gust_blows() {
    let mut w = void();
    let id = body(&mut w, &brick([4, 1, 2], STONE), at(0.0, 0.0, 0.0), turned([1.0, 1.0, 0.0], 30.0));
    assert!(w.climate(id, [0.0; 3], [2.0, -1.0, 0.5]));
    run(&mut w, 40);
    near(velocity(&w, id), [4.0, -2.0, 1.0], 1e-3, "2 с поля");
    near(spin(&w, id), [0.0; 3], 1e-5, "и не вертится");
    let mut w = sky();
    let id = body(&mut w, &brick([1, 1, 1], WOOL), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    w.set_air(Air { density: 1.2, wind: [3.0, 0.0, 0.0], ..Air::default() });
    assert!(w.climate(id, [2.0, 0.0, 0.0], [0.0; 3]));
    fit(&mut w, id, 0, Wing { at: at(0.5, 0.5, 0.5), normal: [1.0, 0.0, 0.0], area: 40.0, ..Wing::default() });
    run(&mut w, 1200);
    near(velocity(&w, id), [5.0, 0.0, 0.0], 0.1, "парус летит с ветром");
    // поле, равное весу, держит на весу: уснул — и то же поле ему не новость
    let mut w = void();
    w.set_gravity(10.0);
    let id = body(&mut w, &brick([1, 1, 1], STONE), at(0.0, 0.0, 0.0), Quat::IDENTITY);
    assert!(w.climate(id, [0.0; 3], [0.0, 10.0, 0.0]));
    run(&mut w, 60);
    assert!(w.body(id).unwrap().asleep() && w.climate(id, [0.0; 3], [0.0, 10.0, 0.0]) && w.body(id).unwrap().asleep());
    assert!(w.climate(id, [0.0; 3], [0.0; 3]) && !w.body(id).unwrap().asleep(), "поля нет");
    assert!(!w.climate(id, [f32::NAN, 0.0, 0.0], [0.0; 3]) && !w.climate(id, [0.0; 3], [f32::INFINITY, 0.0, 0.0]));
}
