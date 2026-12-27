//! Существа: их ведёт игра, но с предельной силой. Ящик лежит на голове, а корабль продавит.

mod common;

use common::*;
use kernel::fixed::BLOCK;
use kernel::mass::PER_KILOGRAM;
use kernel::rot::{Pose, Quat};
use kernel::shape::Shape;
use world::body::Kind;
use world::cord::{Cord, Hook};
use world::slots::Id;
use world::World;

/// Существо массой 70 кг: коробка `size`, клетка за клеткой. Нуль — её нижний угол.
fn being(w: &mut World, size: [f64; 3], place: [f64; 3]) -> Id {
    creature(w, 70.0, size, place)
}

fn creature(w: &mut World, kilos: f64, size: [f64; 3], place: [f64; 3]) -> Id {
    let id = w.add_body(Kind::Being, Pose { at: at(place[0], place[1], place[2]), rot: Quat::IDENTITY });
    let whole = size.map(|c| c.ceil() as i32);
    let mut cells = Vec::new();
    for at in brick(whole, STONE).into_iter().map(|(at, _)| at) {
        let part = [0, 1, 2].map(|i| ((size[i] - at[i] as f64).min(1.0) * 256.0).round() as i16);
        let shape = w.blocks_mut().add_shape(Shape::from_boxes(&[[0, 0, 0, part[0], part[1], part[2]]]).unwrap());
        let share = part.iter().map(|c| *c as f64 / 256.0).product::<f64>() / size.iter().product::<f64>();
        cells.push((at, shape, (kilos * share * PER_KILOGRAM as f64) as i64));
    }
    assert!(w.embody(id, &cells));
    id
}

/// Игрок: 0,6 на 1,8, середина подошвы — в `feet`.
fn player(w: &mut World, feet: [f64; 3]) -> Id {
    being(w, [0.6, 1.8, 0.6], corner(feet))
}

fn corner(feet: [f64; 3]) -> [f64; 3] {
    [feet[0] - 0.3, feet[1], feet[2] - 0.3]
}

/// Ведёт игрока: стоит в `feet`, идёт со скоростью `way`.
fn lead(w: &mut World, id: Id, feet: [f64; 3], way: [f32; 3], might: f32) {
    let [x, y, z] = corner(feet);
    assert!(w.lead(id, Pose { at: at(x, y, z), rot: Quat::IDENTITY }, [way, [0.0; 3]], strong(might), None));
}

/// Одинаково силён во все стороны.
fn strong(might: f32) -> [[f32; 3]; 2] {
    [[-might; 3], [might; 3]]
}

/// Дальше от пути за тик существо не сбивают, если сил у него хватает.
const FIRM: f32 = 0.002;

fn strayed(w: &World, id: Id) -> f32 {
    w.body(id).unwrap().being.strayed.iter().map(|c| c.abs()).fold(0.0, f32::max)
}

#[test]
fn a_box_lies_on_a_head() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, STONE);
    let crate_ = body(&mut w, &brick([1, 1, 1], PINE), at(-0.5, 3.0, -0.5), Quat::IDENTITY);
    let steve = player(&mut w, [0.0; 3]);
    lead(&mut w, steve, [0.0; 3], [0.0; 3], 20_000.0);
    run(&mut w, 60);
    assert!((height(&w, crate_) - 2.3).abs() < 0.01, "ящик на высоте {}", height(&w, crate_));
    assert!(w.body(crate_).unwrap().asleep() && w.body(steve).unwrap().asleep());
    let being = w.body(steve).unwrap().being;
    assert!((being.load[1] + 5000.0).abs() < 25.0 && strayed(&w, steve) < FIRM, "{being:?}");

    // игра повторяет то же самое — никто не просыпается; ушёл — ящик падает
    lead(&mut w, steve, [0.0; 3], [0.0; 3], 20_000.0);
    run(&mut w, 1);
    assert!(w.body(crate_).unwrap().asleep());
    lead(&mut w, steve, [3.0, 0.0, 0.0], [0.0; 3], 20_000.0);
    run(&mut w, 60);
    assert!((height(&w, crate_) - 0.5).abs() < 0.01, "ящик на высоте {}", height(&w, crate_));
}

/// Сколько энергии существо приняло на себя за столько тиков и от кого.
fn bruised(w: &mut World, id: Id, ticks: u32) -> (f32, Option<Id>) {
    let (mut energy, mut by) = (0.0, None);
    for _ in 0..ticks {
        run(w, 1);
        let being = w.body(id).unwrap().being;
        energy += being.bruise;
        by = by.or(being.by);
    }
    (energy, by)
}

/// Упавшее на голову отдаёт ей всё, что набрало в полёте, — а легло, и больше не вредит.
#[test]
fn a_falling_box_spends_its_energy_on_the_head() {
    for (drop, state, kilos) in [(0.5, PINE, 500.0), (2.0, PINE, 500.0), (2.0, WOOL, 10.0)] {
        let mut w = new_world();
        floor(&mut w, [0, 0], 2, STONE);
        let crate_ = body(&mut w, &brick([1, 1, 1], state), at(-0.5, 1.8 + drop, -0.5), Quat::IDENTITY);
        let steve = player(&mut w, [0.0; 3]);
        lead(&mut w, steve, [0.0; 3], [0.0; 3], 70_000.0);
        let (energy, by) = bruised(&mut w, steve, 40);
        let want = kilos * 10.0 * drop as f32;
        assert!((energy / want - 1.0).abs() < 0.15 && by == Some(crate_), "с {drop}: {energy} Дж вместо {want}, от {by:?}");
        let (later, _) = bruised(&mut w, steve, 40);
        assert!(later < 0.01 * want, "лежачий ящик давит на {later} Дж");
    }
}

/// Непосильное продавливает и отдаёт столько, сколько существо успело упереться: сила на путь сквозь него.
#[test]
fn what_cannot_be_held_crushes() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, STONE);
    body(&mut w, &brick([3, 3, 3], STONE), at(-1.5, 3.8, -1.5), Quat::IDENTITY);
    let steve = player(&mut w, [0.0; 3]);
    lead(&mut w, steve, [0.0; 3], [0.0; 3], 70_000.0);
    let (energy, _) = bruised(&mut w, steve, 60);
    let want = 70_000.0 * 1.8;
    assert!((energy / want - 1.0).abs() < 0.2, "{energy} Дж вместо {want}");
}

/// Кого корабль сбил на ходу, тот улетает с его скоростью, а ранит его ровно так, как падение с ней: это видно и по энергии.
#[test]
fn a_ship_hurts_as_much_as_a_fall_does() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, AIR);
    w.set_gravity(0.0);
    let ship = body(&mut w, &brick([4, 4, 4], STONE), at(-5.0, 0.0, -2.0), Quat::IDENTITY);
    w.body_mut(ship).unwrap().velocity = [20.0, 0.0, 0.0];
    let steve = player(&mut w, [0.0, 1.0, 0.0]);
    lead(&mut w, steve, [0.0, 1.0, 0.0], [0.0; 3], 400.0);
    let (energy, by) = bruised(&mut w, steve, 2);
    assert!((energy / 14_000.0 - 1.0).abs() < 0.05 && by == Some(ship), "{energy} Дж вместо 14 000, от {by:?}");
}

/// Самому идти в стену не больно, как и ехать на том, что идёт вровень.
#[test]
fn walking_into_a_wall_does_not_hurt() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 3, STONE);
    body(&mut w, &brick([4, 4, 4], STONE), at(0.35, 0.0, -2.0), Quat::IDENTITY);
    let steve = player(&mut w, [0.0; 3]);
    let mut energy = 0.0;
    for _ in 0..40 {
        lead(&mut w, steve, [0.0; 3], [4.3, 0.0, 0.0], 1000.0);
        energy += bruised(&mut w, steve, 1).0;
    }
    assert!(energy < 1.0, "{energy} Дж");
}

#[test]
fn a_box_put_off_the_middle_slides_down() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, STONE);
    // середина ящика мимо головы: он опрокидывается и съезжает по боку
    let crate_ = body(&mut w, &brick([1, 1, 1], PINE), at(-0.1, 2.0, -0.5), Quat::IDENTITY);
    let steve = player(&mut w, [0.0; 3]);
    lead(&mut w, steve, [0.0; 3], [0.0; 3], 20_000.0);
    let mut fastest = 0.0f32;
    for _ in 0..80 {
        run(&mut w, 1);
        fastest = fastest.max(speed(&w, crate_));
        // удар 2 блока/с, запас силы 15 кН на 500 кг: голова подаётся на 6,7 см за два тика
        assert!(strayed(&w, steve) < 0.067, "{:?}", w.body(steve).unwrap().being);
    }
    let [x, y, _] = center(&w, crate_);
    assert!((y - 0.5).abs() < 0.01 && x > 0.75 && x < 2.5, "ящик в {x}, {y}");
    // быстрее, чем с такой высоты можно упасть, он не летел
    assert!(fastest < 7.0, "{fastest}");
}

#[test]
fn too_heavy_a_load_overpowers() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, STONE);
    // 27 т против 2 т: не удержать, но и не отбросить
    let block = body(&mut w, &brick([3, 3, 3], STONE), at(-1.5, 2.0, -1.5), Quat::IDENTITY);
    let steve = player(&mut w, [0.0; 3]);
    lead(&mut w, steve, [0.0; 3], [0.0; 3], 20_000.0);
    let mut worst = 0.0f32;
    let mut last = height(&w, block);
    for _ in 0..60 {
        run(&mut w, 1);
        worst = worst.max(speed(&w, block));
        assert!(height(&w, block) <= last + 1e-3, "груз подбросило");
        last = height(&w, block);
        let load = w.body(steve).unwrap().being.load;
        assert!(load.iter().all(|c| c.abs() <= 20_010.0), "{load:?}");
    }
    assert!((last - 1.5).abs() < 0.02 && worst < 6.5, "груз на высоте {last}, скорость до {worst}");
}

/// Вверх корова держит сотню весов, а вбок — только трением копыт: лодку она на спине удержит, но не остановит.
#[test]
fn a_cow_is_strong_upwards_and_not_sideways() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 4, STONE);
    let cow = being(&mut w, [0.9, 1.4, 0.9], [4.0, 0.0, -0.45]);
    let might = [[-860.0, -1230.0, -860.0], [860.0, 123_000.0, 860.0]];
    assert!(w.lead(cow, Pose { at: at(4.0, 0.0, -0.45), rot: Quat::IDENTITY }, [[0.0; 3]; 2], might, None));
    // 9 т скользят по земле: за тик корову сносит вместе с ними, а сами они почти не теряют хода
    let raft = body(&mut w, &brick([3, 1, 3], STONE), at(0.5, 0.01, -1.5), Quat::IDENTITY);
    w.body_mut(raft).unwrap().velocity = [5.0, 0.0, 0.0];
    let mut free = new_world();
    floor(&mut free, [0, 0], 4, STONE);
    let same = body(&mut free, &brick([3, 1, 3], STONE), at(0.5, 0.01, -1.5), Quat::IDENTITY);
    free.body_mut(same).unwrap().velocity = [5.0, 0.0, 0.0];
    run(&mut w, 4);
    run(&mut free, 4);
    let lost = speed(&free, same) - speed(&w, raft);
    assert!(lost > 0.01 && lost < 0.2, "потеряно {lost}");
    assert!(strayed(&w, cow) > 0.1, "{:?}", w.body(cow).unwrap().being);
    let flung = w.body(cow).unwrap().flung();
    assert!((flung[0] - speed(&w, raft)).abs() < 0.3 && flung[1].abs() < 0.3, "{flung:?}");
}

#[test]
fn a_walker_carries_what_lies_on_it() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 3, STONE);
    // спина коровы: 0,9 на 1,4
    let cow = being(&mut w, [0.9, 1.4, 0.9], [-0.45, 0.0, -0.45]);
    let crate_ = body(&mut w, &brick([1, 1, 1], WOOL), at(-0.5, 1.4, -0.5), Quat::IDENTITY);
    let mut x = -0.45;
    let mut lead = |w: &mut World, way: f32| {
        assert!(w.lead(cow, Pose { at: at(x, 0.0, -0.45), rot: Quat::IDENTITY }, [[way, 0.0, 0.0], [0.0; 3]], strong(37_000.0), None));
        x += way as f64 * 0.05;
        run(w, 1);
    };
    for _ in 0..20 {
        lead(&mut w, 0.0);
    }
    for tick in 0..100 {
        lead(&mut w, (tick as f32 * 0.1).min(2.0));
    }
    let gone = center(&w, crate_)[0] - w.body(cow).unwrap().center_in_world()[0] as f64 / BLOCK as f64;
    assert!(gone.abs() < 0.1 && (height(&w, crate_) - 1.9).abs() < 0.01, "ящик отстал на {gone}, высота {}", height(&w, crate_));
}

#[test]
fn a_being_pushes_no_harder_than_it_can() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 3, ICE);
    let load = body(&mut w, &brick([2, 2, 2], STONE), at(0.31, 0.0, -1.0), Quat::IDENTITY);
    let steve = player(&mut w, [0.0; 3]);
    // 8 т на льду: трение 2,8 кН, толкает 20 кН; быстрее четырёх блоков в секунду игрок не идёт
    let mut feet = 0.0;
    for tick in 0..40 {
        lead(&mut w, steve, [feet, 0.0, 0.0], [4.0, 0.0, 0.0], 20_000.0);
        run(&mut w, 1);
        // игра спросила, куда он дошёл: дальше ящика не уйти
        feet = (feet + 0.2).min(center(&w, load)[0] - 1.3);
        // и сам он не невесомый: 70 кг, разбег у них с ящиком общий
        let want = (20_000.0 - 2800.0) / 8070.0 * (tick + 1) as f32 * 0.05 + 280.0 / 8070.0;
        if want < 3.0 {
            assert!((speed(&w, load) - want).abs() < 0.05 * want + 0.03, "тик {tick}: {} вместо {want}", speed(&w, load));
        }
    }
    assert!(speed(&w, load) < 4.05, "{}", speed(&w, load));
}

#[test]
fn a_ship_brushes_a_cow_aside() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, AIR);
    w.set_gravity(0.0);
    let ship = body(&mut w, &brick([4, 4, 4], STONE), at(-5.0, 0.0, -2.0), Quat::IDENTITY);
    w.body_mut(ship).unwrap().velocity = [20.0, 0.0, 0.0];
    let cow = being(&mut w, [0.9, 1.4, 0.9], [0.0, 1.0, -0.45]);
    let mut at_x = 0.0;
    for _ in 0..20 {
        w.lead(cow, Pose { at: at(at_x, 1.0, -0.45), rot: Quat::IDENTITY }, [[0.0; 3]; 2], strong(37_000.0), None);
        run(&mut w, 1);
        // игра уносит корову со стеной
        at_x = f64::max(at_x, center(&w, ship)[0] + 2.0);
    }
    // 37 кН на 64 т: меньше 0,6 блока/с за секунду, и ещё немного на разгон коровы
    let now = w.body(ship).unwrap().velocity;
    assert!(now[0] > 19.0 && now[1].abs() + now[2].abs() < 0.3, "{now:?}");
}

#[test]
fn a_deck_does_not_feel_its_rider() {
    let scene = |rider: bool| {
        let mut w = new_world();
        floor(&mut w, [0, 0], 2, STONE);
        let deck = body(&mut w, &brick([5, 1, 5], WOOL), at(-2.5, 4.0, -2.5), turned([0.0, 0.0, 1.0], 5.0));
        w.body_mut(deck).unwrap().spin = [0.3, 0.2, 0.1];
        let steve = rider.then(|| player(&mut w, [0.0, 5.0, 0.0]));
        for _ in 0..60 {
            if let Some(steve) = steve {
                let [x, y, z] = center(&w, deck);
                // подошва на четверть блока в палубе: так бывает, когда игрок отстал
                let feet = corner([x, y + 0.25, z]);
                assert!(w.lead(steve, Pose { at: at(feet[0], feet[1], feet[2]), rot: Quat::IDENTITY }, [[0.0; 3]; 2], strong(20_000.0), Some(deck)));
            }
            run(&mut w, 1);
        }
        w.body(deck).unwrap().pose()
    };
    assert_eq!(scene(true), scene(false));
}

#[test]
fn beings_do_not_meet_each_other_or_the_ground() {
    let mut w = new_world();
    // земли нет вовсе, а существам всё равно; ящик ждал бы
    let crowd: Vec<Id> = (0..50).map(|i| player(&mut w, [i as f64 * 0.1, 300.0, 0.0])).collect();
    for (i, &id) in crowd.iter().enumerate() {
        lead(&mut w, id, [i as f64 * 0.1, 300.0, 0.0], [1.0, 0.0, 0.0], 20_000.0);
    }
    run(&mut w, 1);
    assert_eq!((w.stats().waiting, w.stats().groups, w.wanted().count()), (0, 50, 0));
    assert!(crowd.iter().all(|&id| strayed(&w, id) < 1e-4));
    assert!(w.bodies_in(&[at(-10.0, 290.0, -10.0), at(10.0, 310.0, 10.0)]).is_empty());
}

#[test]
fn a_rope_pulls_until_the_hand_gives_way() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, AIR);
    let hook = |body: Id, x: f64, y: f64, z: f64| Hook { body: Some(body), point: at(x, y, z), cell: None };
    let ghast = being(&mut w, [2.0, 2.0, 2.0], [-1.0, 30.0, -1.0]);
    let load = body(&mut w, &brick([1, 1, 1], STONE), at(-0.5, 24.0, -0.5), Quat::IDENTITY);
    w.add_cord(Cord::new([hook(ghast, 1.0, 0.0, 1.0), hook(load, 0.5, 1.0, 0.5)], 5.0)).unwrap();
    let hold = |w: &mut World, y: f64, might: f32| assert!(w.lead(ghast, Pose { at: at(-1.0, y, -1.0), rot: Quat::IDENTITY }, [[0.0; 3]; 2], strong(might), None));
    hold(&mut w, 30.0, 12_000.0);
    run(&mut w, 100);
    let being = w.body(ghast).unwrap().being;
    assert!((being.load[1] + 10_000.0).abs() < 300.0 && strayed(&w, ghast) < FIRM, "{being:?}");
    assert!((height(&w, load) - 24.5).abs() < 0.01, "{}", height(&w, load));
    // 10 кН груза против 6 кН: гаст уступает, и игра видит, куда его тянут
    hold(&mut w, 30.0, 6000.0);
    run(&mut w, 4);
    let being = w.body(ghast).unwrap().being;
    assert!(being.strayed[1] < -0.005 && (being.load[1] + 6000.0).abs() < 60.0, "{being:?}");
}

#[test]
fn a_turning_part_carries_along() {
    let mut w = new_world();
    floor(&mut w, [0, 0], 2, AIR);
    // голова поворачивается: лежащая на ней шерсть поворачивается с ней
    let head = being(&mut w, [1.0, 1.0, 1.0], [-0.5, 1.0, -0.5]);
    let wool = body(&mut w, &brick([1, 1, 1], WOOL), at(-0.5, 2.0, -0.5), Quat::IDENTITY);
    let mut angle = 0.0f64;
    for tick in 0..60 {
        let turn = if tick < 20 { 0.0 } else { 1.0 };
        let rot = turned([0.0, 1.0, 0.0], angle.to_degrees() as f32);
        let corner = [-(angle.cos() + angle.sin()) * 0.5, 1.0, (angle.sin() - angle.cos()) * 0.5];
        let way = [corner[2] as f32 * turn, 0.0, -corner[0] as f32 * turn];
        assert!(w.lead(head, Pose { at: at(corner[0], corner[1], corner[2]), rot }, [way, [0.0, turn, 0.0]], strong(20_000.0), None));
        run(&mut w, 1);
        angle += turn as f64 * 0.05;
    }
    let spin = w.body(wool).unwrap().spin;
    assert!((spin[1] - 1.0).abs() < 0.05 && (height(&w, wool) - 2.5).abs() < 0.01, "{spin:?}, высота {}", height(&w, wool));
    let [x, _, z] = center(&w, wool);
    assert!(x.abs() + z.abs() < 0.05, "шерсть уехала в {x}, {z}");
}

#[test]
fn beings_go_on_from_a_snapshot() {
    let build = || {
        let mut w = new_world();
        floor(&mut w, [0, 0], 2, STONE);
        body(&mut w, &brick([1, 1, 1], PINE), at(-0.2, 2.5, -0.4), turned([0.3, 1.0, 0.2], 20.0));
        let steve = player(&mut w, [0.0; 3]);
        lead(&mut w, steve, [0.0; 3], [0.3, 0.0, 0.1], 20_000.0);
        w
    };
    let mut one = build();
    run(&mut one, 14);
    let mut two = World::load(&one.save(), 2).unwrap();
    run(&mut one, 40);
    run(&mut two, 40);
    let poses = |w: &World| w.bodies().map(|(id, b)| (id, b.pose(), b.velocity.map(f32::to_bits))).collect::<Vec<_>>();
    assert_eq!(poses(&one), poses(&two));
}

/// Тяжёлый блок падает на голову в тысячу раз легче, которую держат намертво. Он ложится или соскальзывает, но не подпрыгивает: сила,
/// накопленная в споре мотора с опорой, никуда его не бросает.
#[test]
fn a_strong_little_head_does_not_toss_a_block() {
    let (mut highest, mut kicks) = (0.0f32, 0);
    for i in 0..48 {
        let mut w = new_world();
        floor(&mut w, [0, 0], 2, STONE);
        let limbs = [(8.0, [0.5, 0.7, 0.3], [-0.25, 0.7, -0.15]), (3.0, [0.5, 0.5, 0.5], [-0.25, 1.4, -0.25]), (1.0, [0.2, 0.7, 0.2], [-0.46, 0.7, -0.1]), (1.0, [0.2, 0.7, 0.2], [0.26, 0.7, -0.1])];
        for (kilos, size, place) in limbs {
            let id = creature(&mut w, kilos, size, place);
            assert!(w.lead(id, Pose { at: at(place[0], place[1], place[2]), rot: Quat::IDENTITY }, [[0.0; 3]; 2], strong(5e6), None));
        }
        let (x, z) = ((i % 7) as f64 * 0.13 - 0.9, (i % 5) as f64 * 0.17 - 0.8);
        let block = body(&mut w, &brick([1; 3], IRON), at(x, 3.0 + 0.11 * (i % 4) as f64, z), turned([0.1 * (i % 3) as f32, 1.0, 0.07 * (i % 5) as f32], 0.19 * i as f32 % 2.0));
        w.body_mut(block).unwrap().velocity = [0.0, -8.0, 0.0];
        let (mut hit, mut before) = (false, [0.0f32, -8.0, 0.0]);
        for _ in 0..40 {
            w.step(TICK);
            let now = w.body(block).unwrap().velocity;
            hit |= now[1] > before[1];
            if hit {
                highest = highest.max(now[1]);
                kicks += (now[1] > 1.5) as u32;
            }
            before = now;
        }
    }
    println!("после удара вверх не быстрее {highest:.2}");
    assert!(kicks == 0, "подброшен: {highest}, тиков {kicks}");
}
