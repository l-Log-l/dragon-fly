//! Поломка от удара. Всё сверяется с законами сохранения: энергия уходит на прочность блоков, а импульс — на их обломки.

mod common;
use common::*;
use kernel::rot::Quat;
use kernel::shape::Shape;
use world::slots::Id;
use world::{Settings, World};

/// Пустота без тяжести: движение меняют только удары. Стена — плоскость `x = 20`.
fn range(wall: impl IntoIterator<Item = ([i32; 3], u32)>) -> World {
    let mut w = new_world();
    floor(&mut w, [0, 0], 6, AIR);
    w.set_gravity(0.0);
    build(&mut w, wall);
    w
}

/// Плита `size` на `size` из блоков `state`, у которой посередине квадрат `inner` из `core`.
fn plate(x: i32, size: i32, state: u32, inner: i32, core: u32) -> Vec<([i32; 3], u32)> {
    let low = (size - inner) / 2;
    let middle = |c: i32| (low..low + inner).contains(&c);
    (0..size).flat_map(|y| (0..size).map(move |z| ([x, y + 64, z], if middle(y) && middle(z) { core } else { state }))).collect()
}

fn shot(w: &mut World, cells: &[([i32; 3], u32)], x: f64, speed: f32) -> Id {
    let b = body(w, cells, at(x, 64.0, 0.0), Quat::IDENTITY);
    w.body_mut(b).unwrap().velocity = [speed, 0.0, 0.0];
    b
}

/// Летит, пока что-нибудь не сломается, но не дольше `ticks`. Возвращает всё сломанное за это время.
fn fly(w: &mut World, ticks: usize) -> Vec<(Option<Id>, [i32; 3])> {
    let mut out = Vec::new();
    for _ in 0..ticks {
        run(w, 1);
        out.extend(w.smashed().iter().map(|s| (s.body, s.block)));
    }
    out
}

/// Скорость тела массой `mass` тонн после блока в тонну: сначала прочность, потом разгон обломков.
fn after(speed: f64, mass: f64, strength: f64) -> f64 {
    (speed * speed - 2.0 * strength / mass).sqrt() * mass / (mass + 1.0)
}

#[test]
fn glass_takes_its_energy_and_its_shards_a_share_of_the_momentum() {
    for (speed, from, long) in [(20.0f32, 10.0, 1), (20.0, 10.37, 1), (7.0, 12.2, 1), (150.0, 3.3, 1), (400.0, 1.0, 1), (30.0, 5.0, 9)] {
        let mut w = range([([20, 64, 0], GLASS)]);
        let b = shot(&mut w, &brick([long, 1, 1], STONE), from, speed);
        let broken = fly(&mut w, 60);
        assert_eq!(broken, [(None, [20, 64, 0])], "{speed} блоков/с");
        let v = w.body(b).unwrap().velocity;
        let want = after(speed as f64, long as f64, 12.0) as f32;
        assert!((v[0] - want).abs() < 2e-3 * want && v[1].abs() + v[2].abs() < 1e-3, "летит {v:?}, а должно {want}");
        assert!(center(&w, b)[0] > 21.0, "сквозь дыру пролетел");
    }
    // невесомая преграда берёт только своё: тонна на 20 блоках/с несёт 200 кДж, стекло забирает 12
    let mut w = range([([20, 64, 0], GLASS)]);
    w.weights_mut().set(GLASS, 0, &Shape::from_boxes(&[[0, 0, 0, 256, 256, 256]]).unwrap());
    let b = shot(&mut w, &brick([1, 1, 1], STONE), 10.0, 20.0);
    let before = w.energy();
    fly(&mut w, 60);
    let lost = before - w.energy();
    assert!((lost / 12_000.0 - 1.0).abs() < 2e-3, "ушло {lost} Дж вместо 12000");
    assert!((w.body(b).unwrap().velocity[0] - (400.0f32 - 24.0).sqrt()).abs() < 0.02);
}

#[test]
fn only_a_strong_enough_hit_breaks() {
    // порог: m·v²/2 = 12 кДж, v = 4,899
    for (speed, breaks) in [(4.8f32, false), (5.0, true)] {
        let mut w = range([([20, 64, 0], GLASS)]);
        let b = shot(&mut w, &brick([1, 1, 1], STONE), 18.0, speed);
        assert_eq!(fly(&mut w, 40).len(), breaks as usize, "{speed}");
        assert_eq!(center(&w, b)[0] > 19.6, breaks);
    }
}

#[test]
fn the_weaker_one_breaks_and_equals_share() {
    // кирпич о стекло: ломается стекло, где бы оно ни было
    for glass_flies in [true, false] {
        let (ship, wall) = if glass_flies { (GLASS, BRICK) } else { (BRICK, GLASS) };
        let mut w = range([([20, 64, 0], wall)]);
        // за стеклянным носом — ещё девять тонн
        let mut cells = brick([10, 1, 1], STONE);
        cells[9].1 = ship;
        let b = shot(&mut w, &cells, 5.0, 3.0);
        let broken = fly(&mut w, 60);
        let want = if glass_flies { (Some(b), [9, 0, 0]) } else { (None, [20, 64, 0]) };
        assert_eq!(broken, [want]);
    }
    // два одинаковых блока делят работу: оба выдерживают 180 кДж и оба ломаются от 220
    for (energy, count) in [(180_000.0f32, 0), (220_000.0, 2)] {
        let mut w = range([([20, 64, 0], BRICK)]);
        shot(&mut w, &brick([1, 1, 1], BRICK), 15.0, (2.0 * energy / 1000.0).sqrt());
        assert_eq!(fly(&mut w, 20).len(), count, "{energy} Дж");
    }
}

#[test]
fn a_flat_side_presses_with_all_its_blocks() {
    // плита 7×7 бьёт плашмя: касаний четыре, а давят все 49 блоков, и каждому достаётся поровну
    for (part, count) in [(0.96f32, 0), (1.04, 49)] {
        let mut w = range(plate(20, 7, GLASS, 0, GLASS));
        let energy = part * 49.0 * 12_000.0;
        shot(&mut w, &plate(0, 7, STONE, 0, STONE).into_iter().map(|(c, s)| ([c[0], c[1] - 64, c[2]], s)).collect::<Vec<_>>(), 17.0, (2.0 * energy / 49_000.0).sqrt());
        assert_eq!(fly(&mut w, 40).len(), count, "вложено {part} нужного");
    }
}

#[test]
fn a_window_goes_before_the_wall() {
    // окно 3×3 в кирпичной стене 7×7, удар плашмя: стекло вылетает, кирпич держит
    let mut w = range(plate(20, 7, BRICK, 3, GLASS));
    let ram: Vec<_> = plate(0, 7, STONE, 0, STONE).into_iter().map(|(c, s)| ([c[0], c[1] - 64, c[2]], s)).collect();
    // по 30 кДж на блок
    let b = shot(&mut w, &ram, 17.0, (2.0 * 30.0f32).sqrt());
    let broken = fly(&mut w, 40);
    assert_eq!(broken.len(), 9);
    assert!(broken.iter().all(|(_, c)| (66..69).contains(&c[1]) && (2..5).contains(&c[2])), "{broken:?}");
    assert!(center(&w, b)[0] < 20.0, "стена устояла");
}

#[test]
fn layers_are_pierced_while_there_is_energy() {
    // каждый слой забирает 12 кДж и долю скорости на осколки: десять тонн на 14 м/с проходят девять слоёв из двадцати
    for speed in [14.0f32, 100.0, 1.5] {
        let mut left = speed as f64;
        let layers = (0..20).take_while(|_| {
            let breaks = left * left * 10.0 / 2.0 > 12.0;
            if breaks {
                left = after(left, 10.0, 12.0);
            }
            breaks
        });
        let layers = layers.count();
        let mut w = range((0..20).map(|x| ([20 + x, 64, 0], GLASS)));
        let b = shot(&mut w, &brick([10, 1, 1], STONE), 9.5, speed);
        let broken = fly(&mut w, 300);
        assert_eq!(broken.len(), layers, "{speed} блоков/с");
        assert!((0..layers).all(|x| broken.contains(&(None, [20 + x as i32, 64, 0]))), "по порядку, без пропусков");
        if layers == 20 {
            let v = w.body(b).unwrap().velocity[0] as f64;
            assert!((v / left - 1.0).abs() < 2e-3, "на выходе {v}, а должно {left}");
        }
    }
}

#[test]
fn ships_break_each_other_and_keep_the_momentum() {
    // 9 тонн с кирпичным носом против 6 тонн с кирпичным бортом, навстречу, в пустоте
    let mut w = range([]);
    let mut ram = brick([9, 1, 1], STONE);
    ram[8].1 = BRICK;
    let mut side = brick([1, 6, 1], STONE);
    side[2].1 = BRICK;
    let a = shot(&mut w, &ram, 0.0, 20.0);
    let b = body(&mut w, &side, at(16.0, 62.0, 0.0), Quat::IDENTITY);
    w.body_mut(b).unwrap().velocity = [-10.0, 0.0, 0.0];
    let (push, energy) = (w.momentum(), w.energy());
    let mut broken = Vec::new();
    for _ in 0..20 {
        run(&mut w, 1);
        broken.extend(w.smashed().iter().map(|s| (s.body, s.block)));
        if !broken.is_empty() {
            break;
        }
    }
    broken.sort();
    let mut want = [(Some(a), [8, 0, 0]), (Some(b), [0, 2, 0])];
    want.sort();
    assert_eq!(broken, want);
    let after = w.momentum();
    assert!((0..3).all(|i| (after[i] - push[i]).abs() < 1.0), "импульс {push:?} стал {after:?}");
    // Сближались на 30 с приведённой массой 3,6 т. Прочность двух блоков — 200 кДж; обломки каждого, по тонне, толкает другой корабль.
    // Обмен импульсом тот же, что у приведённой массы с одной тонной.
    let speed = (30.0f64 * 30.0 - 2.0 * 200.0 / 3.6).sqrt() * 3.6 / 4.6;
    let (lost, want) = (energy - w.energy(), 1800.0 * (900.0 - speed * speed));
    assert!((lost / want - 1.0).abs() < 1e-2, "ушло {lost} Дж, а должно {want}");
}

/// Игре по этой энергии греметь и трясти землю. Ничего, кроме ударов, её здесь не отнимает: ни тяжести, ни шарниров.
#[test]
fn a_hit_tells_all_the_energy_it_took() {
    let cube = || brick([5, 5, 5], STONE);
    let wall = |state: u32, deep: i32| (0..deep).flat_map(move |x| plate(20 + x, 15, state, 0, state));
    let cases: [(&str, World, f32); 6] = [
        ("отскочил", range(wall(STONE, 2)), 2.0),
        ("разбил стекло и полетел дальше", range(plate(20, 7, GLASS, 0, GLASS)), 60.0),
        ("застрял в толще", range(wall(BRICK, 12)), 30.0),
        ("прошил толщу", range(wall(GLASS, 8)), 120.0),
        ("вмялся в камень", range(wall(STONE, 12)), 90.0),
        ("на пределе скорости", range(wall(BRICK, 12)), 500.0),
    ];
    for (name, mut w, speed) in cases {
        let b = body(&mut w, &cube(), at(4.0, 69.0, 5.0), Quat::IDENTITY);
        w.body_mut(b).unwrap().velocity = [speed, 0.0, 0.0];
        let before = w.energy();
        let (mut told, mut most) = (0.0f64, 0);
        for _ in 0..200 {
            run(&mut w, 1);
            told += w.hits().iter().map(|h| h.energy as f64).sum::<f64>();
            most = most.max(w.hits().len());
        }
        let lost = before - w.energy();
        println!("{name}: ушло {:.0} кДж из {:.0}, рассказано {:.0}, слов за тик {most}", lost / 1e3, before / 1e3, told / 1e3);
        assert!(lost > 0.0 && most == 1 && (told / lost - 1.0).abs() < 0.01, "{name}: ушло {lost:.0} Дж, а рассказано {told:.0}, за тик слов {most}");
    }
}

#[test]
fn cracks_add_up_and_heal() {
    // удар в 0,6 прочности оставляет трещины, второй такой же добивает. Через 20 секунд трещин уже нет
    for (pause, breaks) in [(10, true), (420, false)] {
        let mut w = range([([20, 64, 0], GLASS)]);
        let speed = (2.0f32 * 0.6 * 12.0).sqrt();
        let first = shot(&mut w, &brick([1, 1, 1], STONE), 18.9, speed);
        let mut cracked = Vec::new();
        for _ in 0..20 {
            run(&mut w, 1);
            cracked.extend(w.cracked().iter().copied());
        }
        assert_eq!(cracked.len(), 1, "{cracked:?}");
        assert!((cracked[0].part - 0.6).abs() < 0.01 && cracked[0].block == [20, 64, 0], "{cracked:?}");
        w.remove_body(first);
        run(&mut w, pause);
        shot(&mut w, &brick([1, 1, 1], STONE), 18.9, speed);
        assert_eq!(fly(&mut w, 20).len(), breaks as usize, "через {pause} тиков");
    }
}

#[test]
fn a_replaced_block_has_no_cracks() {
    let mut w = range([([20, 64, 0], GLASS)]);
    let speed = (2.0f32 * 0.6 * 12.0).sqrt();
    let first = shot(&mut w, &brick([1, 1, 1], STONE), 18.9, speed);
    fly(&mut w, 20);
    w.remove_body(first);
    build(&mut w, [([20, 64, 0], AIR)]);
    build(&mut w, [([20, 64, 0], GLASS)]);
    shot(&mut w, &brick([1, 1, 1], STONE), 18.9, speed);
    assert_eq!(fly(&mut w, 20).len(), 0, "новый блок цел");
}

#[test]
fn weight_never_breaks() {
    // тысяча тонн стоит на девяти стёклах: работы нет — и поломки нет
    let mut w = new_world();
    floor(&mut w, [0, 0], 3, STONE);
    build(&mut w, plate(0, 3, GLASS, 0, GLASS).into_iter().map(|(c, s)| ([c[1] - 64, 0, c[2]], s)));
    let b = body(&mut w, &brick([10, 34, 3], IRON), at(-3.0, 1.0, 0.0), Quat::IDENTITY);
    for tick in 0..200 {
        run(&mut w, 1);
        assert!(w.smashed().is_empty() && w.cracked().is_empty(), "тик {tick}: {:?} {:?}", w.smashed(), w.cracked());
    }
    assert!(w.body(b).unwrap().asleep());
}

#[test]
fn a_ship_breaks_through_the_floor_and_rests_in_the_hole() {
    // куб 3×3×3 падает на стеклянную крышу над каменным полом: пробивает её и ложится на пол
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, STONE);
    build(&mut w, (-6..6).flat_map(|x| (-6..6).map(move |z| ([x, 8, z], GLASS))));
    let b = body(&mut w, &brick([3, 3, 3], STONE), at(0.4, 25.0, -0.3), Quat::IDENTITY);
    let broken = fly(&mut w, 200);
    // под днищем 3×3, сдвинутым на доли блока, 4×4 клетки
    assert_eq!(broken.len(), 16, "{broken:?}");
    assert!((height(&w, b) - 1.5).abs() < 0.02, "лежит на {}", height(&w, b));
}

#[test]
fn turned_and_far_away_nothing_changes() {
    // стена под 30° к осям мира и удар вдоль её нормали; потом то же самое у края мира
    let mut results = Vec::new();
    for middle in [[0, 0], [1_800_000, -1_800_000]] {
        let mut w = new_world();
        floor(&mut w, middle, 6, AIR);
        w.set_gravity(0.0);
        let shift = [middle[0] * 16, 0, middle[1] * 16];
        let turn = turned([0.0, 1.0, 0.0], 30.0);
        let wall: Vec<_> = plate(0, 5, GLASS, 0, GLASS).into_iter().map(|(c, s)| ([c[0], c[1] - 64, c[2]], s)).collect();
        // стена — тело вдесятеро тяжелее, стоит на месте: её движет игра
        let id = w.add_body(world::body::Kind::Driven, kernel::rot::Pose { at: far(at(20.0, 64.0, 0.0), shift), rot: turn });
        let mut states = vec![AIR; kernel::section::CELLS];
        for (c, s) in &wall {
            states[kernel::section::cell(c[0] as usize, c[1] as usize, c[2] as usize)] = *s;
        }
        let s = section(&w, &states);
        w.put_section(id, [0, 0, 0], s, &[]);
        let axis = world::math::columns(&turn.matrix());
        let from = [0, 1, 2].map(|i| (axis[0][i] * -6.0 + axis[1][i] * 1.0 + axis[2][i] * 1.0) as f64);
        let b = body(&mut w, &brick([3, 3, 3], STONE), far(at(20.0 + from[0], 64.0 + from[1], from[2]), shift), turn);
        w.body_mut(b).unwrap().velocity = axis[0].map(|c| c * 10.0);
        let before = w.energy();
        let broken = fly(&mut w, 30);
        assert_eq!(broken.len(), 9);
        // 27 тонн на 10 блоках/с против девяти стёкол по тонне
        let speed = (100.0f64 - 2.0 * 108.0 / 27.0).sqrt() * 27.0 / 36.0;
        let (lost, want) = (before - w.energy(), 13_500.0 * (100.0 - speed * speed));
        assert!((lost / want - 1.0).abs() < 1e-2, "ушло {lost}, а должно {want}");
        let pose = w.body(b).unwrap().pose();
        results.push((far(pose.at, shift.map(|c| -c)), pose.rot));
    }
    assert_eq!(results[0], results[1], "у края мира те же биты");
}

#[test]
fn a_sleeper_takes_the_hit_not_the_rock() {
    // спящий на льду корабль получает импульс снаряда, на каком бы подшаге тот ни долетел
    for part in 0..16 {
        let mut w = new_world();
        floor(&mut w, [0, 0], 4, ICE);
        let target = body(&mut w, &brick([4, 1, 1], ICE), at(10.0, 0.0, 0.0), Quat::IDENTITY);
        run(&mut w, 40);
        assert!(w.body(target).unwrap().asleep());
        w.set_gravity(0.0);
        run(&mut w, 40);
        let ball = body(&mut w, &brick([1, 1, 1], ICE), at(3.0 + part as f64 / 16.0, 0.01, 0.0), Quat::IDENTITY);
        w.body_mut(ball).unwrap().velocity = [20.0, 0.0, 0.0];
        run(&mut w, 12);
        let push = w.momentum()[0];
        assert!((push / 20_000.0 - 1.0).abs() < 1e-3, "сдвиг {part}: из 20000 осталось {push}");
    }
}

#[test]
fn a_spared_block_outlives_everything() {
    // стекло под защитой: каменный куб отскакивать не умеет и останавливается, стеклянный разбивается сам
    let place = [20 >> 4, 64 >> 4, 0];
    let mut rows = [0; 256];
    rows[(64 & 15) << 4] = 1 << (20 & 15);
    for (cube, dead) in [(STONE, false), (GLASS, true)] {
        let mut w = range([([20, 64, 0], GLASS)]);
        assert!(w.spare(None, place, &rows));
        let b = shot(&mut w, &brick([1, 1, 1], cube), 15.0, 30.0);
        let broken = fly(&mut w, 40);
        assert_eq!(broken, if dead { vec![(Some(b), [0; 3])] } else { vec![] });
        if !dead {
            assert!(center(&w, b)[0] < 19.51, "защищённое не пройти: {:?}", center(&w, b));
            // защиту сняли — стекло обычное
            assert!(w.spare(None, place, &[0; 256]));
            w.body_mut(b).unwrap().velocity = [20.0, 0.0, 0.0];
            assert_eq!(fly(&mut w, 40), [(None, [20, 64, 0])]);
        }
    }
    // у тела — свои блоки
    let mut w = range([([20, 64, 0], STONE)]);
    let b = shot(&mut w, &brick([1, 1, 1], GLASS), 15.0, 30.0);
    assert!(w.spare(Some(b), [0; 3], &[u16::MAX; 256]) && !w.spare(Some(b + 1), [0; 3], &rows));
    assert_eq!(fly(&mut w, 40), []);
}

/// Предел работы на тик меняет только то, сколько тиков идёт крушение. Здесь он нулевой: за тик — один круг расчёта.
#[test]
fn a_limit_on_work_changes_nothing_but_the_pace() {
    let fall = |effort: f32, tilt: f32| {
        let mut w = scene_world(Settings { laws: true, effort, ..Settings::default() });
        floor(&mut w, [0, 0], 6, AIR);
        w.set_gravity(0.0);
        build(&mut w, (0..8).flat_map(|x| plate(20 + x, 9, if x % 3 == 2 { BRICK } else { GLASS }, 0, GLASS)));
        let b = body(&mut w, &brick([12, 3, 3], STONE), at(2.0, 67.0, 3.0), turned([0.3, 1.0, 0.2], tilt));
        w.body_mut(b).unwrap().velocity = [90.0, 0.0, 0.0];
        let (mut broken, mut slowed, mut ticks) = (Vec::new(), 0, 0);
        while center(&w, b)[0] < 45.0 && ticks < 1500 {
            broken.extend(fly(&mut w, 1));
            slowed += w.stats().slowed;
            ticks += 1;
        }
        let v = w.body(b).unwrap().velocity;
        broken.sort_unstable();
        println!("наклон {tilt}°, предел {effort}: тиков {ticks}, из них неполных {slowed}; сломано {}, на выходе {v:?}", broken.len());
        (broken, v, slowed)
    };
    for tilt in [0.0, 9.0] {
        let (quick, slow) = (fall(f32::INFINITY, tilt), fall(0.0, tilt));
        assert!(quick.2 == 0 && slow.2 > 40, "неполных тиков {} и {}", quick.2, slow.2);
        if tilt == 0.0 {
            assert!(quick.0 == slow.0 && quick.1 == slow.1, "плашмя — те же блоки и та же скорость до бита: {:?} и {:?}", quick.1, slow.1);
        } else {
            // наискось после трёх кругов быстрый расчёт новых касаний уже не ищет, а медленный начинает тик с поиска
            let (a, b) = (quick.0.len() as f32, slow.0.len() as f32);
            assert!((a - b).abs() < 0.12 * a, "сломано {a} и {b}");
            assert!((0..3).all(|i| (quick.1[i] - slow.1[i]).abs() < 0.03 * 90.0), "{:?} и {:?}", quick.1, slow.1);
        }
    }
}

/// Тяжёлое крушение: каменный холм проламывает кирпич до скалы. Тик не берёт работы больше отпущенного, если не считать последнего
/// круга. Энергия убывает; доли процента возвращаются, когда стены ямы выталкивают из себя вошедший в них край.
#[test]
fn a_huge_crash_is_shown_in_slow_motion() {
    let effort = 0.02;
    let mut w = scene_world(Settings { effort, ..Settings::default() });
    floor(&mut w, [0, 0], 4, AIR);
    build(&mut w, (-24..24).flat_map(|x| (-24..24).flat_map(move |z| (-16..0).map(move |y| ([x, y, z], if y < -12 { STONE } else { BRICK })))));
    let hill = body(&mut w, &brick([14, 14, 14], STONE), at(-7.0, 1.0, -7.0), turned([1.0, 0.2, 0.3], 4.0));
    w.body_mut(hill).unwrap().velocity = [0.0, -45.0, 0.0];
    let limit = (effort * TICK * 1e9) as u64;
    let whole = |w: &World| w.body(hill).map_or(0.0, |b| b.mass() as f64 * 10.0 * (height(w, hill) + 16.0)) + w.energy();
    let (mut slowed, mut broken, mut most, mut before) = (0, 0, 0, whole(&w));
    let first = before;
    for tick in 0..400 {
        run(&mut w, 1);
        let now = whole(&w);
        assert!(now <= before + 5e-3 * first && now <= first, "тик {tick}: энергия выросла с {before:.0} до {now:.0} Дж");
        before = now;
        slowed += w.stats().slowed;
        broken += w.smashed().len();
        most = most.max(w.stats().effort);
        if w.body(hill).unwrap().asleep() {
            println!("уснул на тике {tick}: неполных {slowed}, сломано {broken}, больше всего работы {:.1} мс при пределе {:.1}", most as f64 / 1e6, limit as f64 / 1e6);
            assert!(slowed > 40 && broken > 2000 && most < 2 * limit);
            return;
        }
    }
    panic!("холм так и не лёг: {:?}, {:?}", w.stats(), w.body(hill).unwrap().velocity);
}

/// То, что несут в руках, ничего не ломает и само цело. Но толкнуть им другое — уже обычный удар.
#[test]
fn what_is_carried_with_care_breaks_nothing() {
    let cells: Vec<_> = brick([4, 3, 3], STONE).into_iter().chain((0..9).map(|i| ([4, i / 3, i % 3], GLASS))).collect();
    for speed in [6.0f32, 40.0, 300.0] {
        for care in [true, false] {
            let mut w = range(plate(20, 3, GLASS, 0, GLASS));
            let b = shot(&mut w, &cells, 10.0, speed);
            w.body_mut(b).unwrap().gentle = care;
            let data = w.save();
            assert_eq!(World::load(&data, 1).unwrap().body(b).unwrap().gentle, care, "снимок помнит");
            let broken = fly(&mut w, 60);
            assert_eq!(broken.is_empty(), care, "{speed} блоков/с: сломано {}", broken.len());
            assert!(!care || center(&w, b)[0] < 17.501, "прошёл насквозь");
        }
    }
    // бережный толкает обычного, а тот — уже в стекло
    let mut w = range(plate(30, 3, GLASS, 0, GLASS));
    let first = shot(&mut w, &brick([4, 3, 3], STONE), 5.0, 30.0);
    let second = shot(&mut w, &brick([4, 3, 3], BRICK), 15.0, 0.0);
    w.body_mut(first).unwrap().gentle = true;
    let broken = fly(&mut w, 60);
    assert!(!broken.is_empty() && broken.iter().all(|(whose, _)| *whose != Some(first)), "{broken:?}");
    assert!(center(&w, second)[0] > 20.0);
}

#[test]
fn switched_off_nothing_breaks() {
    let mut w = range([([20, 64, 0], GLASS)]);
    w.set_breaks(false);
    let b = shot(&mut w, &brick([1, 1, 1], STONE), 10.0, 50.0);
    assert_eq!(fly(&mut w, 40).len(), 0);
    assert!(center(&w, b)[0] < 20.0);
}
