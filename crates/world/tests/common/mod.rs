//! Сцены для тестов мира. Законы проверяются после каждого решения.
#![allow(dead_code)]

use kernel::fixed::{from_block, Point, BLOCK};
use kernel::fluid::Fluid;
use kernel::mass::PER_KILOGRAM;
use kernel::rot::{Pose, Quat};
use kernel::section::{cell, Block, Packed, Section, CELLS};
use kernel::shape::{Shape, CUBE};
use solver::small::{length, sub3, V3};
use std::collections::BTreeMap;
use world::body::Kind;
use world::device::{Curve, Device, Thrust};
use world::group::Material;
use world::math::turn_by;
use world::medium::Air;
use world::slots::Id;
use world::{Settings, World};

pub const AIR: u32 = 0;
/// 1000 кг, трение 0,7.
pub const STONE: u32 = 1;
/// 1000 кг, скользкость 0,98.
pub const ICE: u32 = 2;
/// 1000 кг, возвращает 0,8 скорости.
pub const SLIME: u32 = 3;
/// 10 кг.
pub const WOOL: u32 = 4;
/// Полублок, 500 кг.
pub const SLAB: u32 = 5;
/// Стеклянная панель вдоль z: толщина 1/8.
pub const PANE: u32 = 6;
pub const WATER: u32 = 7;
/// Падающая струя.
pub const FALL: u32 = 9;
/// Текущая вода: `STREAM + уровень`, 1..=7.
pub const STREAM: u32 = 9;
/// 500 кг.
pub const PINE: u32 = 17;
/// 3000 кг.
pub const IRON: u32 = 18;
/// 1000 кг, липнет с силой 40 кПа. Уже и ниже клетки на 1/16, как в игре.
pub const HONEY: u32 = 19;
/// Сколько держит одна грань мёда, Н: сверху и снизу она 14×14 шестнадцатых.
pub const HOLD: f32 = 40_000.0 * 14.0 * 14.0 / 256.0;

/// 1000 кг, ломается от 12 кДж. Остальные блоки, кроме кирпича, не ломаются.
pub const GLASS: u32 = 20;
/// 1000 кг, ломается от 100 кДж.
pub const BRICK: u32 = 21;
/// Открытая дверь у левого края клетки: толщина 3/16, проход рядом с ней — 13/16.
pub const LEAF: u32 = 22;
/// Верхний полублок.
pub const EAVE: u32 = 23;

/// Настоящие порода и незерит, см. [`rocks`].
pub const DIRT: u32 = 24;
pub const ROCK: u32 = 25;
pub const SLATE: u32 = 26;
pub const BEDROCK: u32 = 27;
pub const NETHERITE: u32 = 28;
pub const LOG: u32 = 29;

/// Поверхность воды над низом своей клетки.
pub const SURFACE: f64 = 228.0 / 256.0;

pub const TICK: f32 = 0.05;

pub fn new_world() -> World {
    scene_world(Settings { laws: true, ..Settings::default() })
}

pub fn scene_world(settings: Settings) -> World {
    let mut w = World::new(settings);
    let slab = w.blocks_mut().add_shape(Shape::from_boxes(&[[0, 0, 0, 256, 128, 256]]).unwrap());
    let pane = w.blocks_mut().add_shape(Shape::from_boxes(&[[112, 0, 0, 144, 256, 256]]).unwrap());
    let honey = w.blocks_mut().add_shape(Shape::from_boxes(&[[16, 0, 16, 240, 240, 240]]).unwrap());
    let leaf = w.blocks_mut().add_shape(Shape::from_boxes(&[[0, 0, 0, 48, 256, 256]]).unwrap());
    let eave = w.blocks_mut().add_shape(Shape::from_boxes(&[[0, 128, 0, 256, 256, 256]]).unwrap());
    let table = [
        (STONE, CUBE, 0, 1000.0),
        (ICE, CUBE, 1, 1000.0),
        (SLIME, CUBE, 2, 1000.0),
        (WOOL, CUBE, 0, 10.0),
        (SLAB, slab, 0, 500.0),
        (PANE, pane, 0, 100.0),
        (PINE, CUBE, 0, 500.0),
        (IRON, CUBE, 0, 3000.0),
        (HONEY, honey, 3, 1000.0),
        (GLASS, CUBE, 4, 1000.0),
        (BRICK, CUBE, 5, 1000.0),
        (LEAF, leaf, 0, 100.0),
        (EAVE, eave, 0, 500.0),
    ];
    for (state, shape, material, kg) in table {
        w.blocks_mut().set_state(state, Block { shape, material, solid: true, sticky: state == HONEY, ..Block::default() });
        let form = Shape::from_boxes(&[[0, 0, 0, 256, if shape == slab { 128 } else { 256 }, 256]]).unwrap();
        w.weights_mut().set(state, (kg * PER_KILOGRAM as f64) as i64, &form);
    }
    w.blocks_mut().set_state(WATER, Block { fluid: Fluid::source(1), ..Block::default() });
    w.blocks_mut().set_state(FALL, Block { fluid: Fluid { kind: 1, amount: 8, falling: true }, ..Block::default() });
    for amount in 1..8 {
        w.blocks_mut().set_state(STREAM + amount as u32, Block { fluid: Fluid { kind: 1, amount, falling: false }, ..Block::default() });
    }
    w.set_material(1, Material { friction: 0.7 * 0.02 / 0.4, ..Material::default() });
    w.set_material(2, Material { bounce: 0.8, ..Material::default() });
    w.set_material(3, Material { stick: 40.0, ..Material::default() });
    w.set_material(4, Material { strength: 12.0, ..Material::default() });
    w.set_material(5, Material { strength: 100.0, ..Material::default() });
    w
}

/// Блоки с весом и прочностью, как у настоящих в игре.
pub fn rocks(w: &mut World) {
    let table = [(DIRT, 1500, 150.0), (ROCK, 2600, 1000.0), (SLATE, 2800, 1700.0), (BEDROCK, 3000, 1e9), (NETHERITE, 16_000, 60_000.0), (LOG, 600, 300.0)];
    for (i, (state, kg, strength)) in table.into_iter().enumerate() {
        let material = 10 + i as u16;
        w.blocks_mut().set_state(state, Block { shape: CUBE, material, solid: true, ..Block::default() });
        w.weights_mut().set(state, kg * PER_KILOGRAM, &Shape::from_boxes(&[[0, 0, 0, 256, 256, 256]]).unwrap());
        w.set_material(material, Material { strength, ..Material::default() });
    }
}

/// Земля до самого дна мира: поверхность на высоте 0, бедрок с рваным верхом — под −123, самый низ −128. `half` секций в каждую сторону.
pub fn crust(w: &mut World, half: i32) {
    let ragged = |x: i32, z: i32, y: i32| ((x * 7349 + z * 9151 + y * 31337) as u32).wrapping_mul(2_654_435_761) >> 24;
    for x in -half..half {
        for z in -half..half {
            for y in -8..8 {
                let state = |i: i32| {
                    let (cx, cy, cz) = (x * 16 + (i & 15), y * 16 + (i >> 8), z * 16 + (i >> 4 & 15));
                    match cy {
                        -128 => BEDROCK,
                        ..=-124 if ragged(cx, cz, cy) < 52 * (-123 - cy) as u32 => BEDROCK,
                        ..=-65 => SLATE,
                        ..=-5 => ROCK,
                        ..=-1 => DIRT,
                        _ => AIR,
                    }
                };
                let states: Vec<u32> = (0..CELLS as i32).map(state).collect();
                let s = section(w, &states);
                w.put_terrain([x, y, z], s);
            }
        }
    }
}

pub fn section(w: &World, states: &[u32]) -> Section {
    let mut words = vec![0u64; CELLS.div_ceil(12)];
    for (i, state) in states.iter().enumerate() {
        words[i / 12] |= (*state as u64) << (i % 12 * 5);
    }
    Section::new(Packed::new(5, (0..32).collect(), words).unwrap(), Vec::new(), w.blocks())
}

fn split(cells: impl IntoIterator<Item = ([i32; 3], u32)>) -> BTreeMap<[i32; 3], Vec<u32>> {
    let mut out: BTreeMap<[i32; 3], Vec<u32>> = BTreeMap::new();
    for (at, state) in cells {
        let states = out.entry(at.map(|c| c >> 4)).or_insert_with(|| vec![AIR; CELLS]);
        states[cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize)] = state;
    }
    out
}

/// Пол из `state`, верх — на высоте 0, `half` секций в каждую сторону от `middle`. Остальное — загруженный воздух.
pub fn floor(w: &mut World, middle: [i32; 2], half: i32, state: u32) {
    let solid = vec![state; CELLS];
    for x in -half..half {
        for z in -half..half {
            for y in -4..8 {
                let s = if y == -1 { section(w, &solid) } else { Section::new(Packed::single(AIR), Vec::new(), w.blocks()) };
                w.put_terrain([middle[0] + x, y, middle[1] + z], s);
            }
        }
    }
}

/// Озеро: дно — на высоте `-16·deep`, поверхность — в верхнем ряду клеток под нулём, `half` секций в каждую сторону.
pub fn lake(w: &mut World, middle: [i32; 2], half: i32, deep: i32) {
    for x in -half..half {
        for z in -half..half {
            for y in -deep - 1..8 {
                let states = vec![if y < -deep { STONE } else if y < 0 { WATER } else { AIR }; CELLS];
                let s = section(w, &states);
                w.put_terrain([middle[0] + x, y, middle[1] + z], s);
            }
        }
    }
}

/// Высота поверхности озера.
pub const LEVEL: f64 = SURFACE - 1.0;

/// Рельеф из отдельных блоков поверх уже загруженного воздуха.
pub fn build(w: &mut World, cells: impl IntoIterator<Item = ([i32; 3], u32)>) {
    for (at, states) in split(cells) {
        let s = section(w, &states);
        w.put_terrain(at, s);
    }
}

pub fn brick(size: [i32; 3], state: u32) -> Vec<([i32; 3], u32)> {
    let mut out = Vec::new();
    for y in 0..size[1] {
        for z in 0..size[2] {
            for x in 0..size[0] {
                out.push(([x, y, z], state));
            }
        }
    }
    out
}

/// Свободное тело; `at` — где его нулевой угол.
pub fn body(w: &mut World, cells: &[([i32; 3], u32)], at: Point, rot: Quat) -> Id {
    let id = w.add_body(Kind::Free, Pose { at, rot });
    for (place, states) in split(cells.iter().copied()) {
        let s = section(w, &states);
        assert!(w.put_section(id, place, s, &[]));
    }
    id
}

/// Ящики 3×3×3 сыплются в загон 31×31 со стенами в 18 блоков слоями по 36, каждый со своей скоростью и вращением: та же сцена, что в
/// `bench/`. Числа в `states` берутся по очереди, но вразбивку.
pub fn pen(settings: Settings, count: i32, states: &[u32], seed: u32) -> (World, Vec<Id>) {
    let mut w = scene_world(settings);
    // и над самым верхним слоем: где мира нет, там ящик ждёт его, а не падает
    let top = (6 + (count - 1) / 36 * 4 + 6) / 16 + 1;
    for (x, z) in (-2..3).flat_map(|x| (-2..3).map(move |z| (x, z))) {
        for y in -1..top.max(5) {
            let cell = |i: i32| (x * 16 + (i & 15), y * 16 + (i >> 8), z * 16 + (i >> 4 & 15));
            let state = |(x, y, z): (i32, i32, i32)| if y < 0 || x.abs().max(z.abs()) == 16 && y < 18 { STONE } else { AIR };
            let states: Vec<u32> = (0..CELLS as i32).map(|i| state(cell(i))).collect();
            let s = section(&w, &states);
            w.put_terrain([x, y, z], s);
        }
    }
    // свой счёт случайных чисел: на любой машине одни и те же
    let mut seed = seed;
    let mut any = |most: f32| {
        seed = seed.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
        ((seed >> 8) as f32 / (1u32 << 24) as f32 * 2.0 - 1.0) * most
    };
    let ids = (0..count).map(|i| {
        let place = at((-14 + i % 6 * 5) as f64, (6 + i / 36 * 4) as f64, (-14 + i / 6 % 6 * 5) as f64);
        let id = body(&mut w, &brick([3; 3], states[i as usize * 7 % states.len()]), place, Quat::IDENTITY);
        let b = w.body_mut(id).unwrap();
        b.velocity = [any(4.0), any(4.0), any(4.0)];
        b.spin = [any(2.0), any(2.0), any(2.0)];
        id
    });
    let ids = ids.collect();
    (w, ids)
}

/// Не выпал ли ящик за стену загона.
pub fn penned(w: &World, id: Id) -> bool {
    let [x, _, z] = center(w, id);
    x.abs() < 16.0 && z.abs() < 16.0
}

pub fn at(x: f64, y: f64, z: f64) -> Point {
    [x, y, z].map(|c| (c * BLOCK as f64) as i64)
}

pub fn far(p: Point, by: [i32; 3]) -> Point {
    [0, 1, 2].map(|i| p[i] + from_block(by[i]))
}

pub fn turned(axis: [f32; 3], degrees: f32) -> Quat {
    // за раз движок поворачивает не больше чем на два радиана
    let quarter = turn_by(&axis.map(|c| c * degrees.to_radians() / 4.0));
    let half = quarter.after(quarter);
    half.after(half)
}

pub fn height(w: &World, id: Id) -> f64 {
    w.body(id).unwrap().center_in_world()[1] as f64 / BLOCK as f64
}

pub fn center(w: &World, id: Id) -> [f64; 3] {
    w.body(id).unwrap().center_in_world().map(|c| c as f64 / BLOCK as f64)
}

pub fn speed(w: &World, id: Id) -> f32 {
    let v = w.body(id).unwrap().velocity;
    (v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).sqrt()
}

/// Шаги с проверкой законов.
pub fn run(w: &mut World, ticks: usize) {
    for tick in 0..ticks {
        w.step(TICK);
        let t = w.stats().tally;
        assert_eq!((t.unsolved, t.broken), (0, 0), "тик {tick}: {t:?}");
    }
}

/// Мир без рельефа, воздуха и тяготения.
pub fn void() -> World {
    let mut w = scene_world(Settings { heights: [0, 0], laws: true, ..Settings::default() });
    w.set_gravity(0.0);
    w
}

pub fn sky() -> World {
    let mut w = void();
    w.set_air(Air { density: 1.2, ..Air::default() });
    w
}

/// Постоянная сила вдоль `way` в точке от нуля тела.
pub fn engine(point: [f64; 3], way: V3, newtons: f32) -> Thrust {
    Thrust { at: at(point[0], point[1], point[2]), way, curve: Curve::flat(newtons), ..Thrust::default() }
}

pub fn lift(point: [f64; 3], newtons: f32) -> Thrust {
    Thrust { world: true, ..engine(point, [0.0, 1.0, 0.0], newtons) }
}

pub fn fit(w: &mut World, id: Id, slot: u8, device: impl Into<Device>) {
    assert!(w.fit(id, [0, 0, 0], slot, Some(device.into())), "устройство не встало");
}

pub fn velocity(w: &World, id: Id) -> V3 {
    w.body(id).unwrap().velocity
}

pub fn spin(w: &World, id: Id) -> V3 {
    w.body(id).unwrap().spin
}

pub fn near(got: V3, want: V3, by: f32, what: &str) {
    let off = length(&sub3(&got, &want));
    println!("{what}: {got:?}, по закону {want:?}, расхождение {off:.2e}");
    assert!(off <= by, "{what}: {got:?} вместо {want:?}");
}
