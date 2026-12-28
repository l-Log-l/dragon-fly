//! Нить там, где ответ известен из геометрии, и на случайных движениях туда и обратно.

use super::*;
use crate::math::turn_by;
use kernel::check::Random;
use kernel::rot::{Pose, Quat};
use kernel::section::{Block, Packed, Section, CELLS};
use kernel::shape::Shape;
use std::collections::BTreeMap;

const STONE: u32 = 1;
const SLAB: u32 = 2;
/// Насколько ближе своей толщины нить может оказаться к блоку.
const LEAST: f32 = 3.0 * GRAZE;

fn blocks() -> Blocks {
    let mut blocks = Blocks::new();
    let slab = blocks.add_shape(Shape::from_boxes(&[[0, 0, 0, 256, 128, 256]]).unwrap());
    blocks.set_state(STONE, Block { shape: CUBE, solid: true, ..Block::default() });
    blocks.set_state(SLAB, Block { shape: slab, solid: true, ..Block::default() });
    blocks
}

fn volume(cells: impl IntoIterator<Item = [i32; 3]>, blocks: &Blocks) -> Volume {
    let mut parts: BTreeMap<[i32; 3], Vec<u64>> = BTreeMap::new();
    for at in cells {
        let words = parts.entry(at.map(|c| c >> 4)).or_insert_with(|| vec![0; CELLS.div_ceil(12)]);
        let i = cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize);
        words[i / 12] |= (STONE as u64) << (i % 12 * 5);
    }
    let mut out = Volume::new();
    for (at, words) in parts {
        out.put(at, Section::new(Packed::new(5, (0..32).collect(), words).unwrap(), Vec::new(), blocks), blocks);
    }
    out
}

/// Брус вдоль оси, такой длинный, что с концов его не обойти.
fn beam(axis: usize, at: [i32; 2]) -> impl Iterator<Item = [i32; 3]> {
    (-60..60).map(move |i| {
        let (u, v) = others(axis);
        let mut cell = [0; 3];
        cell[axis] = i;
        cell[u] = at[0];
        cell[v] = at[1];
        cell
    })
}

struct Moving {
    id: Id,
    volume: Volume,
    was: Frame,
    now: Frame,
}

struct Scene {
    blocks: Blocks,
    world: Volume,
    bodies: Vec<Moving>,
    path: Path,
    loom: Loom,
    ends: [V3; 2],
    hooks: Vec<Hook>,
    /// Менялись ли блоки у нити.
    changed: bool,
    /// Сколько раз клубок не удалось распутать.
    lost: u32,
}

fn place(at: V3) -> Point {
    at.map(fine)
}

impl Scene {
    fn new(world: Vec<[i32; 3]>, ends: [V3; 2]) -> Scene {
        let blocks = blocks();
        let world = volume(world, &blocks);
        let mut scene = Scene { blocks, world, bodies: Vec::new(), path: Path::default(), loom: Loom::default(), ends, hooks: Vec::new(), changed: false, lost: 0 };
        scene.pull(ends);
        scene
    }

    /// Концы переходят сюда за один раз.
    fn pull(&mut self, ends: [V3; 2]) {
        self.ends = ends;
        let world = Space { body: None, volume: &self.world, was: Frame::WORLD, now: Frame::WORLD };
        let spaces: Vec<Space> = std::iter::once(world).chain(self.bodies.iter().map(|b| Space { body: Some(b.id), volume: &b.volume, was: b.was, now: b.now })).collect();
        self.lost += !self.path.follow(&mut self.loom, ends.map(place), &spaces, &self.blocks, &self.hooks, std::mem::take(&mut self.changed)) as u32;
        self.bodies.iter_mut().for_each(|b| b.was = b.now);
    }

    fn knots(&self) -> Vec<V3> {
        self.path.was.iter().map(|&p| blocks3(p)).collect()
    }

    fn length(&self) -> f32 {
        self.knots().windows(2).map(|w| length(&sub3(&w[1], &w[0]))).sum()
    }

    /// Насколько нить стала бы короче, сдвинься один из изгибов на блок вдоль своего ребра. У кратчайшей — ни насколько.
    fn slack(&self) -> f32 {
        let knots = self.knots();
        (0..self.path.bends.len()).map(|i| {
            let bend = &self.path.bends[i];
            let axes = self.bodies.iter().find(|b| Some(b.id) == bend.body).map_or(WORLD, |b| columns(&b.now.axes));
            let way = axes[bend.rib.axis as usize];
            let [a, b] = [i, i + 1].map(|j| sub3(&knots[j + 1], &knots[j])).map(|v| scaled(&v, 1.0 / length(&v).max(1e-3)));
            dot3(&way, &sub3(&a, &b)).abs()
        }).fold(0.0, f32::max)
    }

    /// Нить не входит в сами блоки.
    fn check(&self, what: &str) {
        let knots = self.knots();
        let mut volumes = vec![(&self.world, Frame::WORLD)];
        volumes.extend(self.bodies.iter().map(|b| (&b.volume, b.now)));
        for (volume, frame) in volumes {
            for pair in self.path.was.windows(2) {
                let [a, b] = [0, 1].map(|i| blocks3(frame.local(pair[i])));
                let (low, high) = ([0, 1, 2].map(|k| a[k].min(b[k]).floor() as i32 - 1), [0, 1, 2].map(|k| a[k].max(b[k]).floor() as i32 + 1));
                for x in low[0]..=high[0] {
                    for y in low[1]..=high[1] {
                        for z in low[2]..=high[2] {
                            if volume.shape([x, y, z], &self.blocks) != EMPTY {
                                let sides = [[x as f32, y as f32, z as f32], [x as f32 + 1.0, y as f32 + 1.0, z as f32 + 1.0]];
                                let beside = room_beside(&a, &b, &sides).0;
                                assert!(beside > ROUND - LEAST, "{what}: нить вошла в блок {:?} до {beside}: {knots:?}", [x, y, z]);
                            }
                        }
                    }
                }
            }
        }
    }
}

fn near(a: f32, b: f32, by: f32, what: &str) {
    assert!((a - b).abs() <= by, "{what}: {a}, а должно быть {b}");
}

#[test]
fn a_free_thread_is_straight() {
    let mut scene = Scene::new(vec![], [[0.0; 3], [5.0, 1.0, 2.0]]);
    scene.pull([[1.0, 1.0, 1.0], [-7.0, 3.0, 30.0]]);
    assert!(scene.path.bends.is_empty());
    assert_eq!(scene.path.was.len(), 2);
}

/// Нить переброшена через блок: ложится на два его верхних ребра.
#[test]
fn a_thread_lies_over_a_block() {
    let mut scene = Scene::new(vec![[0, 0, 0]], [[-3.0, 0.2, 0.5], [0.5, 4.0, 0.5]]);
    assert!(scene.path.bends.is_empty());
    for i in 0..=20 {
        let turn = i as f32 / 20.0 * PI / 2.0;
        scene.pull([[-3.0, 0.2, 0.5], [0.5 + 4.0 * turn.sin(), 0.2 + 3.8 * turn.cos(), 0.5]]);
        scene.check("через блок");
    }
    assert_eq!(scene.path.bends.len(), 2, "{:?}", scene.knots());
    let top = 1.0 + ROUND;
    let up = |x: f32| length(&[x, top - 0.2, 0.0]);
    near(scene.length(), up(3.0 - ROUND) + 1.0 + 2.0 * ROUND + up(4.5 - top), 1e-3, "длина");
    // и обратно
    for i in (0..=20).rev() {
        let turn = i as f32 / 20.0 * PI / 2.0;
        scene.pull([[-3.0, 0.2, 0.5], [0.5 + 4.0 * turn.sin(), 0.2 + 3.8 * turn.cos(), 0.5]]);
    }
    assert!(scene.path.bends.is_empty(), "{:?}", scene.knots());
}

use crate::math::PI;

/// Столб: сколько раз обошли, столько раз нить на нём и намотана, а пошли назад — вся и размоталась.
#[test]
fn a_thread_winds_around_a_post() {
    let mut scene = Scene::new(beam(1, [0, 0]).collect(), [[-6.0, 0.3, 0.5], [-3.0, 0.3, 0.5]]);
    let at = |i: i32| {
        let turn = i as f32 / 24.0 * 2.0 * PI;
        [0.5 - 3.5 * turn.cos(), 0.3, 0.5 + 3.5 * turn.sin()]
    };
    for i in 0..=24 * 5 {
        scene.pull([[-6.0, 0.3, 0.5], at(i)]);
        scene.check("вокруг столба");
    }
    let bends = scene.path.bends.len();
    assert!((18..=21).contains(&bends), "пять оборотов, а изгибов {bends}");
    let once = 4.0 * (1.0 + 2.0 * ROUND);
    let length = scene.length();
    assert!(length > 4.0 * once + 8.0 && length < 5.0 * once + 11.0, "длина {length}, оборот {once}");
    for i in (0..=24 * 5).rev() {
        scene.pull([[-6.0, 0.3, 0.5], at(i)]);
    }
    assert!(scene.path.bends.is_empty(), "не размоталась: {:?}", scene.knots());
}

/// На ребре нить лежит там, где путь короче всего: развернул грани в плоскость — и он прямой.
#[test]
fn a_thread_slides_along_the_edge() {
    let mut scene = Scene::new(beam(2, [0, 0]).collect(), [[-2.0, 0.5, 1.0], [-1.0, 3.0, 5.0]]);
    let ends = [[-2.0, 0.5, 1.0], [0.9, 1.0 + ROUND, 9.0]];
    for i in 0..=10 {
        let part = i as f32 / 10.0;
        scene.pull([ends[0], [-1.0 + 1.9 * part, 3.0 - (2.0 - ROUND) * part, 5.0 + 4.0 * part]]);
    }
    assert_eq!(scene.path.bends.len(), 1);
    let (ra, rb) = (length(&[2.0 - ROUND, 0.5 + ROUND, 0.0]), 0.9 + ROUND);
    near(scene.length(), length(&[ra + rb, 8.0, 0.0]), 1e-3, "длина");
    near(scene.knots()[1][2], 1.0 + 8.0 * ra / (ra + rb), 1e-2, "место на ребре");
    // с конца короткого бруса она соскальзывает
    let mut scene = Scene::new((-4..4).map(|z| [0, 0, z]).collect(), [[-2.0, 0.5, 1.0], [-1.0, 3.0, 2.0]]);
    scene.pull([[-2.0, 0.5, 1.0], [2.0, 0.5, 2.0]]);
    scene.pull([[-2.0, 0.5, 1.0], [2.5, 0.0, 2.0]]);
    scene.pull([[-2.0, 0.5, 1.0], [3.0, 0.5, 2.0]]);
    for i in 0..60 {
        scene.pull([[-2.0, 0.5, 1.0 + i as f32 * 0.2], [3.0, 0.5, 2.0 + i as f32 * 0.2]]);
        scene.check("вдоль бруса");
    }
    assert!(scene.path.bends.is_empty(), "не соскользнула: {:?}", scene.knots());
}

/// В лесу из длинных брусьев концы ходят как попало, а потом тем же путём назад. Обойти брус с конца нельзя, поэтому прошла бы нить хоть раз
/// сквозь него — она бы на нём и осталась.
#[test]
fn a_thread_never_slips_through() {
    let mut random = Random::new(77);
    let (mut most, mut lost) = (0, 0);
    let (mut spent, mut pulls, mut looked) = (0.0, 0, 0u64);
    let (mut worst, mut loose) = (0.0f32, 0);
    for round in 0..60 {
        let forest: Vec<(usize, [i32; 2])> = vec![(1, [0, 0]), (1, [4, -3]), (1, [-5, 2]), (0, [6, 5]), (0, [-5, -6]), (2, [7, -6]), (2, [-8, 7])];
        let cells: Vec<[i32; 3]> = forest.iter().flat_map(|&(axis, at)| beam(axis, at)).collect();
        // сами концы сквозь брусья не ходят
        let clear = |from: &V3, to: &V3| forest.iter().all(|&(axis, at)| {
            let (u, v) = others(axis);
            let mut sides = [[-1e3; 3], [1e3; 3]];
            for (k, c) in [(u, at[0]), (v, at[1])] {
                (sides[0][k], sides[1][k]) = (c as f32, c as f32 + 1.0);
            }
            room_beside(from, to, &sides).0 > 0.4
        });
        // места, куда они идут: шаг бывает и мелкий, и в десятки блоков
        let size = [0.3f32, 1.5, 6.0, 25.0][round % 4];
        let mut steps: Vec<[V3; 2]> = vec![[[2.0, 2.0, 2.0], [2.5, 2.0, 2.5]]];
        while steps.len() < 60 {
            let mut next = *steps.last().unwrap();
            for end in &mut next {
                for c in end.iter_mut() {
                    *c = (*c + random.range(-1000, 1000) as f32 / 1000.0 * size).clamp(-12.0, 12.0);
                }
            }
            let last = steps.last().unwrap();
            if (0..2).all(|i| clear(&last[i], &next[i])) {
                steps.push(next);
            }
        }
        let mut scene = Scene::new(cells, steps[0]);
        assert!(scene.path.bends.is_empty());
        for (i, ends) in steps.iter().chain(steps.iter().rev()).enumerate() {
            let start = std::time::Instant::now();
            scene.pull(*ends);
            spent += start.elapsed().as_secs_f64() * 1e6; pulls += 1; looked += scene.loom.cells as u64;
            if scene.lost > 0 {
                break;
            }
            scene.check(&format!("заход {round}, шаг {i}"));
            most = most.max(scene.path.bends.len());
            let slack = scene.slack();
            worst = worst.max(slack);
            loose += (slack > 0.02) as u32;
        }
        lost += scene.lost;
        assert!(scene.lost > 0 || scene.path.bends.is_empty(), "заход {round}: вернулась не той: {:?}", scene.knots());
    }
    println!("неточных {loose} из {pulls}, худшая {worst}; {:.1} мкс на шаг, клеток {:.0}", spent / pulls as f64, looked as f64 / pulls as f64);
    assert!(most >= 6 && lost <= 12, "изгибов {most}, потеряна в {lost} заходах");
}

/// Стрела крана проходит через натянутую нить и уносит её с собой, а вернулась — отпустила.
#[test]
fn a_moving_body_catches_the_thread() {
    let blocks = blocks();
    let boom = volume(beam(0, [0, 0]).filter(|c| (0..12).contains(&c[0])), &blocks);
    let pose = |y: f32, turn: f32| Pose { at: place([-6.0, y, 0.0]), rot: turn_by(&[0.0, turn, 0.0]) }.frame();
    let mut scene = Scene::new(vec![], [[0.0, 0.0, -6.0], [0.0, 0.0, 6.0]]);
    scene.bodies.push(Moving { id: 5, volume: boom, was: pose(-4.0, 0.0), now: pose(-4.0, 0.0) });
    for i in 0..=30 {
        scene.bodies[0].now = pose(-4.0 + 0.3 * i as f32, 0.01 * i as f32);
        scene.pull(scene.ends);
        scene.check("стрела");
    }
    assert!((1..=2).contains(&scene.path.bends.len()) && scene.path.bends.iter().all(|b| b.body == Some(5)), "{:?}", scene.path.bends);
    // верх стрелы на высоте 6, нить поднялась вместе с ней
    assert!(scene.knots()[1][1] > 5.9, "{:?}", scene.knots());
    for i in (0..=30).rev() {
        scene.bodies[0].now = pose(-4.0 + 0.3 * i as f32, 0.01 * i as f32);
        scene.pull(scene.ends);
    }
    assert!(scene.path.bends.is_empty(), "{:?}", scene.knots());
}

/// Сломали блок, на котором она лежала, — нить распрямилась. Поставили новый прямо на неё — вышла к его краю.
#[test]
fn a_thread_feels_the_blocks_change() {
    let mut scene = Scene::new(vec![[0, 0, 0]], [[-3.0, 0.2, 0.5], [0.5, 4.0, 0.5]]);
    scene.pull([[-3.0, 0.2, 0.5], [4.0, 4.0, 0.5]]);
    scene.pull([[-3.0, 0.2, 0.5], [4.0, 0.2, 0.5]]);
    assert_eq!(scene.path.bends.len(), 2);
    scene.world = Volume::new();
    scene.pull(scene.ends);
    assert!(scene.path.bends.is_empty());

    // блок поставлен вплотную под нить: она ложится на него
    let mut scene = Scene::new(vec![], [[-5.0, 1.03, 0.5], [5.0, 1.03, 0.5]]);
    scene.world = volume([[0, 0, 0]], &scene.blocks);
    scene.changed = true;
    scene.pull(scene.ends);
    scene.check("блок под нитью");
    assert_eq!(scene.path.bends.len(), 2, "{:?}", scene.knots());
    // а поставленный прямо на неё её замуровал: сквозь него она и идёт
    scene.world = volume([[0, 0, 0], [0, 1, 0]], &scene.blocks);
    scene.pull(scene.ends);
    let held = scene.path.bends.len();
    scene.pull([[-5.0, 1.03, 0.5], [5.0, 1.5, 0.5]]);
    assert!(held <= 2 && scene.path.bends.len() <= 2 && scene.lost == 0, "{:?}", scene.knots());
}

/// Вал вертится, а нить закреплена на его грани: за оборот на него уходит один обхват.
#[test]
fn a_turning_shaft_winds_the_thread() {
    let mut scene = Scene::new(vec![], [[0.5, 1.0, 4.0], [9.0, 0.5, 4.2]]);
    let shaft = volume(beam(2, [0, 0]).filter(|c| (0..8).contains(&c[2])), &scene.blocks);
    // ось вала — через середину блока
    let pose = |step: i32| {
        let rot = (0..step).fold(Quat::IDENTITY, |rot, _| turn_by(&[0.0, 0.0, -PI / 18.0]).after(rot));
        let axes = Pose { at: [0; 3], rot }.frame();
        let back = axes.point(place([-0.5, -0.5, 0.0]));
        Frame { at: add(place([0.5, 0.5, 0.0]), back), ..axes }
    };
    let hook = place([0.5, 1.0 + ROUND, 4.0]);
    scene.bodies.push(Moving { id: 3, volume: shaft, was: pose(0), now: pose(0) });
    let mut lengths = Vec::new();
    for i in 0..=36 * 3 {
        scene.bodies[0].now = pose(i);
        let end = scene.bodies[0].now.point(hook);
        scene.pull([blocks3(end), [9.0, 0.5, 4.2]]);
        assert_eq!(scene.lost, 0);
        lengths.push(scene.length());
    }
    let turn = 4.0 * (1.0 + 2.0 * ROUND);
    near(lengths[72] - lengths[36], turn, 0.05, "за второй оборот");
    near(lengths[108] - lengths[72], turn, 0.05, "за третий оборот");
    assert_eq!(scene.path.bends.len(), 11, "{:?}", scene.knots());
    // до первого шага: в самом начале нить положена прямой, чуть сквозь угол вала
    for i in (1..=36 * 3).rev() {
        scene.bodies[0].now = pose(i);
        let end = scene.bodies[0].now.point(hook);
        scene.pull([blocks3(end), [9.0, 0.5, 4.2]]);
    }
    near(scene.length(), lengths[1], 1e-3, "размотался");
}
