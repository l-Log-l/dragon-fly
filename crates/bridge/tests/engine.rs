//! Движок целиком через единственный вход: так его видит Java.

use dragonfly_engine::engine::{function, Engine, FAILED, SHORT};
use dragonfly_engine::protocol::*;
use dragonfly_engine::record::{play, Played};
use dragonfly_engine::wire::{Boxes, Cells, Reader, Wire};
use kernel::check::{in_parallel, Random};
use kernel::fixed::Point;
use kernel::rot::{Pose, Quat};
use kernel::section::{cell, Packed, CELLS};
use std::sync::Mutex;

const STONE: u32 = 1;
const WOOD: u32 = 2;
const WATER: u32 = 3;
/// Ломается от 5 кДж.
const GLASS: u32 = 4;
/// Тонкая, но воду не пускает.
const DOOR: u32 = 5;
const TICK: f32 = 0.05;

fn at(x: f64, y: f64, z: f64) -> Point {
    [x, y, z].map(|c| (c * 4294967296.0) as i64)
}

fn pose(x: f64, y: f64, z: f64) -> Pose {
    Pose { at: at(x, y, z), rot: Quat::IDENTITY }
}

fn body_id(place: u64) -> u64 {
    1 << 32 | place
}

#[derive(Debug, Default, Clone, PartialEq)]
struct Report {
    tick: u64,
    awake: u32,
    asleep: u32,
    waiting: u32,
    slowed: u32,
    moved: Vec<Moved>,
    filled: Vec<Filled>,
    struck: Vec<Struck>,
    smashed: Vec<Smashed>,
    cracked: Vec<Cracked>,
    loose: Vec<(Loose, Vec<[i32; 3]>)>,
    snapped: Vec<Snapped>,
    pressed: Vec<Pressed>,
    strung: Vec<(Strung, Vec<Bend>)>,
    torn: Vec<Torn>,
    worked: Vec<Worked>,
    wanted: Vec<[i32; 3]>,
    forgotten: Vec<[i32; 3]>,
    troubles: Vec<String>,
}

/// Игра: копит приказы и читает отчёты.
struct Game<'a> {
    engine: &'a Engine,
    world: u64,
    orders: Vec<u8>,
}

impl<'a> Game<'a> {
    fn new(engine: &'a Engine) -> Game<'a> {
        let mut input = Vec::new();
        Settings { gravity: 10.0, bottom: -4, top: 20, laws: true, breaks: true, threads: 2 }.write(&mut input);
        let world = engine.call(function::OPEN, 0, &input, &mut []);
        assert!(world > 0, "{}", fault(engine));
        let mut game = Game { engine, world: world as u64, orders: Vec::new() };
        let whole = Boxes(vec![[0, 0, 0, 256, 256, 256]]);
        let block = |state, mass, strength| Order::State { state, boxes: whole.clone(), friction: 0.7, bounce: 0.0, stick: 0.0, strength, mass, fluid: 0, amount: 0, falling: false, solid: true, tight: false, binds: false };
        game.order(block(STONE, 2000.0, 1e6));
        game.order(block(WOOD, 500.0, 1e6));
        game.order(block(GLASS, 1000.0, 5.0));
        game.order(Order::State { state: WATER, boxes: Boxes::default(), friction: 0.0, bounce: 0.0, stick: 0.0, strength: 1000.0, mass: 0.0, fluid: 1, amount: 8, falling: false, solid: false, tight: false, binds: false });
        game.order(Order::State { state: DOOR, boxes: Boxes(vec![[0, 0, 0, 48, 256, 256]]), friction: 0.7, bounce: 0.0, stick: 0.0, strength: 1e6, mass: 50.0, fluid: 0, amount: 0, falling: false, solid: true, tight: true, binds: false });
        game.order(Order::Liquid { kind: 1, density: 1000.0, drag: 1.0, flow: 1.0, calm: 0.05 });
        game
    }

    fn order(&mut self, order: Order) {
        order.write(&mut self.orders);
    }

    /// Вызов с любым ответом: не поместился — забирается вторым вызовом.
    fn call(&self, function: u32, input: &[u8]) -> Result<Vec<u8>, String> {
        let mut out = vec![0; 256];
        let mut size = self.engine.call(function, self.world, input, &mut out);
        if size <= SHORT {
            out = vec![0; (SHORT - size) as usize];
            size = self.engine.call(function::REST, self.world, &[], &mut out);
        }
        if size == FAILED {
            return Err(fault(self.engine));
        }
        out.truncate(size as usize);
        Ok(out)
    }

    fn tick(&mut self) -> Report {
        self.tick_within(0.0)
    }

    /// Шаг, который вправе идти столько настоящих секунд; 0 — предела по часам нет.
    fn tick_within(&mut self, span: f32) -> Report {
        let orders = std::mem::take(&mut self.orders);
        self.call(function::ORDERS, &orders).unwrap();
        self.call(function::START, &step(span)).unwrap();
        read_report(&self.call(function::FINISH, &[]).unwrap())
    }

    fn ask(&self, question: Question) -> Vec<u8> {
        let mut input = Vec::new();
        question.write(&mut input);
        self.call(function::ASK, &input).unwrap()
    }

    /// Пол из камня, верх на высоте 0, вокруг воздух.
    fn floor(&mut self, half: i32) {
        for x in -half..half {
            for z in -half..half {
                for y in -4..6 {
                    self.order(Order::Terrain { at: [x, y, z], states: Packed::single(if y == -1 { STONE } else { 0 }), placed: Cells::default() });
                }
            }
        }
    }

    /// Брусок `size` из `state`.
    fn brick(&mut self, id: u64, size: [usize; 3], state: u32, pose: Pose) {
        let mut words = vec![0u64; CELLS.div_ceil(16)];
        for y in 0..size[1] {
            for z in 0..size[2] {
                for x in 0..size[0] {
                    let i = cell(x, y, z);
                    words[i / 16] |= 1 << (i % 16 * 4);
                }
            }
        }
        let mut palette = vec![0; 16];
        palette[1] = state;
        self.order(Order::Body { body: id, free: true, pose });
        self.order(Order::Section { body: id, at: [0; 3], states: Packed::new(4, palette, words).unwrap(), placed: Cells::default(), masses: Cells::default() });
    }
}

fn step(span: f32) -> Vec<u8> {
    [TICK.to_le_bytes(), span.to_le_bytes()].concat()
}

fn fault(engine: &Engine) -> String {
    let mut out = vec![0; 4096];
    let size = engine.call(function::FAULT, 0, &[], &mut out);
    String::from_utf8(out[..size as usize].to_vec()).unwrap()
}

fn list<T>(from: &mut Reader, mut one: impl FnMut(&mut Reader) -> T) -> Vec<T> {
    (0..u32::read(from).unwrap()).map(|_| one(from)).collect()
}

fn texts(from: &mut Reader) -> Vec<String> {
    list(from, |f| {
        let size = u32::read(f).unwrap();
        String::from_utf8(f.slice(size as usize).unwrap().to_vec()).unwrap()
    })
}

fn read_report(bytes: &[u8]) -> Report {
    let from = &mut Reader::new(bytes);
    let head = Head::read(from).unwrap();
    let report = Report {
        tick: head.tick,
        awake: head.awake,
        asleep: head.asleep,
        waiting: head.waiting,
        slowed: head.slowed,
        moved: list(from, |f| Moved::read(f).unwrap()),
        filled: list(from, |f| Filled::read(f).unwrap()),
        struck: list(from, |f| Struck::read(f).unwrap()),
        smashed: list(from, |f| Smashed::read(f).unwrap()),
        cracked: list(from, |f| Cracked::read(f).unwrap()),
        loose: list(from, |f| {
            let head = Loose::read(f).unwrap();
            let mut cells = Vec::new();
            for _ in 0..head.parts {
                let at: [i32; 3] = Wire::read(f).unwrap();
                for row in 0..256 {
                    let bits = u16::read(f).unwrap();
                    cells.extend((0..16).filter(|x| bits >> x & 1 == 1).map(|x| [at[0] * 16 + x, at[1] * 16 + (row >> 4), at[2] * 16 + (row & 15)]));
                }
            }
            (head, cells)
        }),
        snapped: list(from, |f| Snapped::read(f).unwrap()),
        pressed: list(from, |f| Pressed::read(f).unwrap()),
        strung: list(from, |f| {
            let head = Strung::read(f).unwrap();
            (head, (0..head.bends).map(|_| Bend::read(f).unwrap()).collect())
        }),
        torn: list(from, |f| Torn::read(f).unwrap()),
        worked: list(from, |f| Worked::read(f).unwrap()),
        wanted: list(from, |f| Wire::read(f).unwrap()),
        forgotten: list(from, |f| Wire::read(f).unwrap()),
        troubles: texts(from),
    };
    assert!(from.is_empty(), "лишние байты в отчёте");
    assert_eq!(head.failed, 0);
    report
}

/// Ящик падает, ударяется, засыпает — и после этого игра больше ничего о нём не слышит.
#[test]
fn a_box_falls_hits_and_goes_quiet() {
    let engine = Engine::new();
    let mut game = Game::new(&engine);
    game.floor(2);
    let id = body_id(0);
    game.brick(id, [2, 1, 1], WOOD, pose(1.0, 2.0, 3.0));
    let mut hits = Vec::new();
    let mut last = None;
    let mut quiet = 0;
    for tick in 1..=80 {
        let report = game.tick();
        assert_eq!((report.tick, report.troubles, report.waiting), (tick, vec![], 0));
        hits.extend(report.struck);
        quiet = if report.moved.is_empty() { quiet + 1 } else { 0 };
        last = report.moved.into_iter().last().or(last);
    }
    let last = last.unwrap();
    assert!(last.asleep && last.body == id && last.velocity == [0.0; 3]);
    assert!((last.pose.at[1] as f64 / 4294967296.0).abs() < 1e-3 && quiet > 20, "{last:?}, тишина {quiet}");
    // удар о пол: скорость падения с двух блоков, импульс — вся масса; блоки названы настоящие
    let speed: f32 = hits.iter().map(|h| h.speed).fold(0.0, f32::max);
    let push: f32 = hits.iter().map(|h| h.impulse).sum();
    assert!((speed - 40f32.sqrt()).abs() < 0.3, "{speed}");
    // к удару добавляется опора за один подшаг
    assert!((push - 1000.0 * speed).abs() < 130.0, "{push}");
    assert!(hits.iter().all(|h| h.a == id && h.b == 0 && h.block_b[1] == -1 && (0..2).contains(&h.block_a[0]) && h.normal[1] > 0.99), "{hits:?}");
}

/// Граница мира останавливает тело, и об ударе о неё сказано особо.
#[test]
fn the_border_stops_a_body_and_is_told() {
    let engine = Engine::new();
    let mut game = Game::new(&engine);
    game.floor(2);
    game.order(Order::Gravity { value: 0.0 });
    game.order(Order::Border { number: 0, low: [-20, i32::MIN, -20], high: [10, i32::MAX, 20] });
    let id = body_id(0);
    game.brick(id, [2, 1, 1], WOOD, pose(1.0, 20.0, 3.0));
    game.order(Order::Motion { body: id, velocity: [20.0, 0.0, 0.0], spin: [0.0; 3] });
    let mut hits = Vec::new();
    let mut last = None;
    for _ in 0..30 {
        let report = game.tick();
        assert_eq!(report.troubles, Vec::<String>::new());
        hits.extend(report.struck);
        last = report.moved.into_iter().last().or(last);
    }
    let edge = last.unwrap().pose.at[0] as f64 / 4294967296.0 + 2.0;
    assert!((edge - 10.0).abs() < 0.002, "остановилось у {edge}");
    assert!(!hits.is_empty() && hits.iter().all(|h| h.a == id && h.b == u64::MAX && h.normal[0] < -0.99), "{hits:?}");
}

/// Ящик ложится на голову: игра узнаёт, с какой силой он давит, а о самом существе в списке тел не слышит.
#[test]
fn a_being_feels_what_lies_on_it() {
    let engine = Engine::new();
    let mut game = Game::new(&engine);
    game.floor(2);
    let (crate_, cow) = (body_id(0), body_id(1));
    game.brick(crate_, [1, 1, 1], WOOD, pose(-0.5, 2.0, -0.5));
    // четыре ноги и спина; середина подошвы — в нуле
    let legs = [[-115, -115], [35, -115], [-115, 35], [35, 35]].map(|[x, z]| [x, 0, z, x + 80, 180, z + 80]);
    let boxes = Boxes(legs.into_iter().chain([[-115, 180, -115, 115, 358, 115]]).collect());
    game.order(Order::Being { body: cow, boxes: boxes.clone(), mass: 120.0 });
    let lead = |x: f64, might: f32| Order::Lead { body: cow, pose: pose(x, 0.0, 0.0), way: [0.0; 3], turn: [0.0; 3], low: [-might; 3], high: [might; 3], rides: 0 };
    game.order(lead(0.0, 37_000.0));
    let mut last = None;
    for _ in 0..60 {
        let report = game.tick();
        assert_eq!(report.troubles, Vec::<String>::new());
        assert!(report.moved.iter().all(|m| m.body == crate_) && report.struck.iter().all(|s| s.b == 0), "{report:?}");
        assert!(report.pressed.len() <= 1);
        last = report.pressed.into_iter().last().or(last);
    }
    let last = last.unwrap();
    assert!(last.body == cow && (last.load[1] + 5000.0).abs() < 25.0 && last.strayed[1].abs() < 1e-3, "{last:?}");
    assert!(last.flung.iter().all(|c| c.abs() < 0.02), "{last:?}");
    let place = |game: &Game| BodyView::read(&mut Reader::new(&game.ask(Question::Body { body: crate_ })[1..])).unwrap().pose.at[1] as f64 / 4294967296.0;
    assert!((place(&game) - 358.0 / 256.0).abs() < 1e-3, "{}", place(&game));

    // корова ушла: ей говорят, что груза больше нет, — и один раз
    game.order(lead(5.0, 37_000.0));
    let told: Vec<_> = (0..40).flat_map(|_| game.tick().pressed).collect();
    assert!(told.len() == 1 && told[0].load == [0.0; 3], "{told:?}");
    assert!(place(&game).abs() < 1e-3);

    // другая форма для той же коровы; чужое тело существом не станет
    game.order(Order::Being { body: cow, boxes, mass: 60.0 });
    game.order(Order::Being { body: crate_, boxes: Boxes(vec![[0, 0, 0, 256, 256, 256]]), mass: 60.0 });
    game.order(Order::Lead { body: crate_, pose: pose(0.0, 0.0, 0.0), way: [0.0; 3], turn: [0.0; 3], low: [0.0; 3], high: [1.0; 3], rides: 0 });
    assert_eq!(game.tick().troubles, ["Being: это не существо", "Lead: такого существа нет"]);
}

/// Верёвка через балку: игра видит её изгиб, натяжение и обрыв, а после загрузки мира кладёт её на то же ребро.
#[test]
fn a_rope_is_told_and_laid_again() {
    let engine = Engine::new();
    let scene = |load_at: Pose, bends: Option<Vec<Bend>>| {
        let mut game = Game::new(&engine);
        game.floor(2);
        // балка: ряд блоков вдоль z на высоте 10
        let mut words = vec![0u64; CELLS.div_ceil(16)];
        for z in 0..16 {
            let i = cell(0, 10, z);
            words[i / 16] |= 1 << (i % 16 * 4);
        }
        let mut palette = vec![0; 16];
        palette[1] = STONE;
        game.order(Order::Terrain { at: [0, 0, 0], states: Packed::new(4, palette, words).unwrap(), placed: Cells::default() });
        let load = body_id(0);
        game.brick(load, [1, 1, 1], STONE, load_at);
        let hand = Tie { body: 0, point: at(-4.0, 12.0, 4.5), fast: false, block: [0; 3] };
        let hook = Tie { body: load, point: at(0.5, 1.0, 0.5), fast: true, block: [0; 3] };
        game.order(Order::Cord { cord: body_id(7), a: hand, b: hook, rest: 8.0, firmness: 1e7, strength: 500_000.0 });
        if let Some(bends) = bends {
            game.order(Order::Lay { cord: body_id(7), bends });
        }
        game
    };
    let mut game = scene(pose(1.2, 11.5, 4.0), None);
    let mut last = None;
    let mut hangs = None;
    for _ in 0..200 {
        let report = game.tick();
        assert_eq!((report.troubles, report.torn), (vec![], vec![]));
        last = report.strung.into_iter().last().or(last);
        hangs = report.moved.into_iter().last().or(hangs);
    }
    let (rope, bends) = last.unwrap();
    assert!(rope.cord == body_id(7) && rope.rest == 8.0 && !bends.is_empty(), "{rope:?} {bends:?}");
    // груз ещё качается
    assert!((rope.tension - 20_000.0).abs() < 3000.0, "{rope:?}");
    // изгибы — на верхних рёбрах балки, чуть над ней
    assert!(bends.iter().all(|b| b.body == 0 && b.block[1] == 10 && b.axis == 2 && b.point[1] as f64 / 4294967296.0 > 11.0), "{bends:?}");

    let mut again = scene(hangs.unwrap().pose, Some(bends.clone()));
    let report = again.tick();
    assert_eq!(report.troubles, Vec::<String>::new());
    assert_eq!(report.strung[0].1.iter().map(|b| (b.block, b.axis, b.side)).collect::<Vec<_>>(), bends.iter().map(|b| (b.block, b.axis, b.side)).collect::<Vec<_>>());

    // лебёдка поднимает, а сильнее своей прочности верёвка не держит
    game.order(Order::Reel { cord: body_id(7), speed: 1.0, most: 40_000.0, least: 0.0, greatest: 40.0 });
    let up = (0..20).flat_map(|_| game.tick().strung).last().unwrap().0;
    // точность лебёдки проверяет `cords.rs`, а здесь груз ещё качается и задевает балку
    assert!((8.0 - up.rest - 1.0).abs() < 0.15, "{up:?}");
    let pull = Order::Push { body: body_id(0), force: [0.0, -900_000.0, 0.0], point: at(1.2, 5.0, 4.5) };
    game.order(pull);
    let report = game.tick();
    assert!(report.torn.len() == 1 && report.torn[0].cord == body_id(7) && report.torn[0].strain > 500_000.0, "{report:?}");
    game.order(Order::Untie { cord: body_id(7) });
    assert_eq!(game.tick().troubles, ["Untie: такой верёвки или тела нет"]);
}

/// Поломка, трещины и раскол видны игре, а не согласная с ними игра всё возвращает.
#[test]
fn broken_blocks_and_loose_pieces_are_told() {
    let engine = Engine::new();
    let mut game = Game::new(&engine);
    game.floor(2);
    game.order(Order::Gravity { value: 0.0 });
    // камень, стекло, камень в ряд; в стекло летит дерево
    let (ship, shot) = (body_id(0), body_id(1));
    let row = |middle: u32| {
        let mut palette = vec![0; 16];
        (palette[1], palette[2]) = (STONE, middle);
        let mut words = vec![0u64; CELLS / 16];
        words[0] = 0x1121;
        Order::Section { body: ship, at: [0; 3], states: Packed::new(4, palette, words).unwrap(), placed: Cells::default(), masses: Cells::default() }
    };
    game.order(Order::Body { body: ship, free: true, pose: pose(0.0, 4.0, 0.0) });
    game.order(row(GLASS));
    game.brick(shot, [1, 1, 1], WOOD, pose(1.0, 4.0, -3.0));
    // слабый удар: 500 кг на 3 блоках/с — два с четвертью килоджоуля на двоих
    game.order(Order::Motion { body: shot, velocity: [0.0, 0.0, 3.0], spin: [0.0; 3] });
    let mut seen = Report::default();
    let mut fly = |game: &mut Game, ticks: usize| {
        for _ in 0..ticks {
            let report = game.tick();
            assert_eq!(report.troubles, Vec::<String>::new());
            seen.smashed.extend(report.smashed);
            seen.cracked.extend(report.cracked);
            seen.loose.extend(report.loose);
        }
        std::mem::take(&mut seen)
    };
    let weak = fly(&mut game, 30);
    assert!(weak.smashed.is_empty() && weak.loose.is_empty());
    assert!(weak.cracked.iter().all(|c| (c.body, c.block) == (ship, [1, 0, 0]) && c.part > 0.1 && c.part < 1.0) && !weak.cracked.is_empty(), "{:?}", weak.cracked);

    let hit = |game: &mut Game| {
        game.order(Order::Place { body: ship, pose: pose(0.0, 4.0, 0.0) });
        game.order(Order::Motion { body: ship, velocity: [0.0; 3], spin: [0.0; 3] });
        game.order(Order::Place { body: shot, pose: pose(1.0, 4.0, -3.0) });
        game.order(Order::Motion { body: shot, velocity: [0.0, 0.0, 12.0], spin: [0.0; 3] });
    };
    hit(&mut game);
    let strong = fly(&mut game, 30);
    assert_eq!(strong.smashed.iter().map(|s| (s.body, s.block, s.by)).collect::<Vec<_>>(), [(ship, [1, 0, 0], shot)]);
    assert!((strong.smashed[0].speed - 12.0).abs() < 0.1, "{:?}", strong.smashed);
    // камень слева и два справа: отвалился тот, что один
    assert_eq!(strong.loose, [(Loose { body: ship, count: 1, parts: 1 }, vec![[0, 0, 0]])]);

    // игра не согласна: блок на месте, и корабль снова целый
    game.order(row(GLASS));
    game.order(Order::Doubt { body: ship });
    assert!(fly(&mut game, 1).loose.is_empty());
    // а с выключенной поломкой цел остаётся и сам
    game.order(Order::Breaks { on: false });
    hit(&mut game);
    let off = fly(&mut game, 30);
    assert!(off.smashed.is_empty() && off.cracked.is_empty());

    // кусок летит, как летел: вращался вместе с телом — получил скорость своего места
    game.order(Order::Motion { body: ship, velocity: [1.0, 0.0, 0.0], spin: [0.0, 0.0, 2.0] });
    game.order(Order::Place { body: ship, pose: pose(0.0, 10.0, 0.0) });
    let piece = body_id(2);
    game.brick(piece, [1, 1, 1], STONE, pose(0.0, 10.0, 0.0));
    game.order(Order::Inherit { body: piece, from: ship });
    let answer = game.ask(Question::Body { body: ship });
    let ship_center = BodyView::read(&mut Reader::new(&answer[1..])).unwrap().center[0] as f64 / 4294967296.0;
    let orders = std::mem::take(&mut game.orders);
    game.call(function::ORDERS, &orders).unwrap();
    let answer = game.ask(Question::Body { body: piece });
    let view = BodyView::read(&mut Reader::new(&answer[1..])).unwrap();
    assert_eq!((view.spin, view.velocity[0]), ([0.0, 0.0, 2.0], 1.0));
    assert!((view.velocity[1] as f64 - 2.0 * (0.5 - ship_center)).abs() < 1e-3, "{:?}, центр корабля {ship_center}", view.velocity);
}

/// Вопросы: где тело, кто рядом, шаг существа по палубе.
#[test]
fn questions_are_answered() {
    let engine = Engine::new();
    let mut game = Game::new(&engine);
    game.floor(2);
    let (id, other) = (body_id(0), body_id(1));
    game.brick(id, [4, 1, 4], STONE, pose(0.0, 0.0, 0.0));
    game.brick(other, [1, 1, 1], STONE, pose(-20.0, 0.0, 0.0));
    game.tick();

    let answer = game.ask(Question::Body { body: id });
    let mut from = Reader::new(&answer);
    assert!(bool::read(&mut from).unwrap());
    let view = BodyView::read(&mut from).unwrap();
    assert!(from.is_empty() && view.mass == 32000.0 && view.center == at(2.0, 0.5, 2.0) && view.free);
    assert_eq!(game.ask(Question::Body { body: 7 }), [0]);
    // толчок в середину двигает плиту целиком, толчок в край её ещё и крутит
    let yields = |body, x| f32::from_le_bytes(game.ask(Question::Yields { body, at: at(x, 0.5, 2.0), along: [0.0, 1.0, 0.0] }).try_into().unwrap());
    let spin = 32000.0 * (4.0f32 * 4.0 + 1.0) / 12.0;
    assert!((yields(id, 2.0) * 32000.0 - 1.0).abs() < 1e-4 && (yields(id, 4.0) / (1.0 / 32000.0 + 4.0 / spin) - 1.0).abs() < 1e-3);
    assert_eq!(yields(7, 0.0), 0.0);

    let near = game.ask(Question::Near { low: at(3.0, 0.0, 3.0), high: at(5.0, 1.0, 5.0) });
    assert_eq!(near, [&1u32.to_le_bytes()[..], &id.to_le_bytes()].concat());

    let nothing = Footing { on: 0, body: 0, block: [0; 3], normal: [0.0; 3], local: [0; 3] };
    let who = Walker { feet: at(2.0, 1.5, 2.0), width: 0.6, height: 1.8, step: 0.6, footing: nothing, spine: Spine { body: 0, side: 0 } };
    let answer = game.ask(Question::Walk { who, motion: [0.0, -1.0, 0.0], base: [0; 3], boxes: vec![], through: vec![other] });
    let mut from = Reader::new(&answer);
    let tread = Tread::read(&mut from).unwrap();
    assert!((tread.footing.on, tread.footing.body, tread.footing.block[1]) == (2, id, 0), "{tread:?}");
    assert_eq!((tread.spine.body, tread.spine.side), (id, 4));
    assert!((tread.feet[1] as f64 / 4294967296.0 - 1.0).abs() < 2e-3);
}

/// Корабль ушёл из виду и вернулся: у клиента он снимает тело и заводит его снова под тем же номером. Стоять на нём можно и теперь.
#[test]
fn a_body_that_left_comes_back() {
    let engine = Engine::new();
    let mut game = Game::new(&engine);
    let id = 7 << 32 | 3;
    let nothing = Footing { on: 0, body: 0, block: [0; 3], normal: [0.0; 3], local: [0; 3] };
    let who = Walker { feet: at(2.0, 1.5, 2.0), width: 0.6, height: 1.8, step: 0.6, footing: nothing, spine: Spine { body: 0, side: 0 } };
    for visit in 0..3 {
        game.brick(id, [4, 1, 4], STONE, pose(0.0, 0.0, 0.0));
        let orders = std::mem::take(&mut game.orders);
        game.call(function::ORDERS, &orders).unwrap();
        let answer = game.ask(Question::Walk { who: who.clone(), motion: [0.0, -1.0, 0.0], base: [0; 3], boxes: vec![], through: vec![] });
        let tread = Tread::read(&mut Reader::new(&answer)).unwrap();
        assert!((tread.footing.on, tread.footing.body) == (2, id), "приход {visit}: {tread:?}");
        game.order(Order::Remove { body: id });
    }

    // и отчёт говорит о вернувшемся заново, хотя стоит он там же
    game.floor(1);
    game.brick(id, [4, 1, 4], STONE, pose(0.0, 0.0, 0.0));
    let still = |report: &Report| report.moved.iter().filter(|m| m.body == id).count();
    let mut last = 0;
    for _ in 0..40 {
        last = still(&game.tick());
    }
    assert_eq!(last, 0, "улёгся");
    game.order(Order::Remove { body: id });
    game.brick(id, [4, 1, 4], STONE, pose(0.0, 0.0, 0.0));
    assert_eq!(still(&game.tick()), 1);
}

/// Мир игрока шагов не делает и отчётов не пишет: сколько приказов пропущено, говорит сам вызов, а почему — ответ на вопрос.
#[test]
fn a_world_without_steps_names_its_troubles() {
    let engine = Engine::new();
    let mut game = Game::new(&engine);
    let send = |game: &mut Game| engine.call(function::ORDERS, game.world, &std::mem::take(&mut game.orders), &mut []);
    game.brick(body_id(0), [1, 1, 1], STONE, pose(0.0, 0.0, 0.0));
    assert_eq!(send(&mut game), 0);
    (5..45).for_each(|body| game.order(Order::Remove { body }));
    game.order(Order::Remove { body: body_id(0) });
    assert_eq!(send(&mut game), 40);
    let told = |game: &Game| texts(&mut Reader::new(&game.ask(Question::Troubles {})));
    let first = told(&game);
    assert!(first.len() == 33 && first[0] == "Remove: такого тела нет" && first[32] == "и ещё неполадок: 8", "{first:?}");
    assert!(told(&game).is_empty());
}

/// Неверный приказ называется в отчёте и не мешает остальным.
/// Клетки отсека открытой лодки 5×3×6 — ровно её трюм 3×2×4, и все они его.
#[test]
fn dry_cells_are_told() {
    let engine = Engine::new();
    let mut game = Game::new(&engine);
    let mut words = vec![0u64; CELLS.div_ceil(16)];
    let hold = |x: usize, y: usize, z: usize| (1..4).contains(&x) && (1..3).contains(&y) && (1..5).contains(&z);
    for (x, y, z) in (0..5).flat_map(|x| (0..3).flat_map(move |y| (0..6).map(move |z| (x, y, z)))) {
        if !hold(x, y, z) {
            let i = cell(x, y, z);
            words[i / 16] |= if (x, y, z) == (0, 1, 2) { 2 } else { 1 } << (i % 16 * 4);
        }
    }
    let mut palette = vec![0; 16];
    palette[1] = WOOD;
    palette[2] = DOOR;
    game.order(Order::Body { body: body_id(1), free: true, pose: pose(0.0, 50.0, 0.0) });
    game.order(Order::Section { body: body_id(1), at: [0; 3], states: Packed::new(4, palette, words).unwrap(), placed: Cells::default(), masses: Cells::default() });
    game.tick();
    let answer = game.ask(Question::Rooms { body: body_id(1), cells: true });
    let mut from = Reader::new(&answer);
    let rooms: Vec<RoomView> = list(&mut from, |r| Wire::read(r).unwrap());
    assert_eq!((rooms.len(), rooms[0].volume, rooms[0].water), (1, 24.0, 0.0));
    let sections = list(&mut from, |r| {
        let at: [i32; 3] = Wire::read(r).unwrap();
        (at, list(r, |r| (u8::read(r).unwrap() as usize, u16::read(r).unwrap(), u32::read(r).unwrap())))
    });
    assert!(from.is_empty() && sections.len() == 1 && sections[0].0 == [0; 3]);
    let mut found = 0;
    // остальные клетки лодки, и дверь в борту тоже, — стены: воду они не пускают, но и места в них нет
    for (row, bits, room) in &sections[0].1 {
        for x in (0..16).filter(|x| bits >> x & 1 == 1) {
            assert_eq!(*room, if hold(x, row >> 4, row & 15) { 0 } else { u32::MAX }, "{x} {} {}", row >> 4, row & 15);
            found += 1;
        }
    }
    assert_eq!(found, 5 * 3 * 6);
    // без просьбы клеток нет
    let brief = game.ask(Question::Rooms { body: body_id(1), cells: false });
    assert!(brief.len() < answer.len());
}

/// Пока воды рядом нет, об отсеках ни слова. Налили — отчёт говорит, сколько и докуда, а когда откачали, замолкает.
#[test]
fn water_inside_is_told() {
    let engine = Engine::new();
    let mut game = Game::new(&engine);
    let mut words = vec![0u64; CELLS.div_ceil(16)];
    for (x, y, z) in (0..5).flat_map(|x| (0..3).flat_map(move |y| (0..6).map(move |z| (x, y, z)))) {
        if !((1..4).contains(&x) && y > 0 && (1..5).contains(&z)) {
            let i = cell(x, y, z);
            words[i / 16] |= 1 << (i % 16 * 4);
        }
    }
    let mut palette = vec![0; 16];
    palette[1] = WOOD;
    game.floor(1);
    game.order(Order::Body { body: body_id(1), free: true, pose: pose(-2.0, 0.0, -3.0) });
    game.order(Order::Section { body: body_id(1), at: [0; 3], states: Packed::new(4, palette, words).unwrap(), placed: Cells::default(), masses: Cells::default() });
    let report = game.tick();
    assert!(report.moved[0].hull == 0 && report.filled.is_empty());
    game.order(Order::Pour { body: body_id(1), cell: [2, 1, 3], kind: 1, water: 6.0 });
    let report = game.tick();
    let hull = report.moved[0].hull;
    let told = report.filled[0];
    assert!(hull != 0 && report.filled.len() == 1 && (told.body, told.room, told.kind, told.water) == (body_id(1), 0, 1, 6.0), "{told:?}");
    let surface = told.surface as f64 / (1u64 << 32) as f64;
    assert!((surface - 1.5).abs() < 0.02, "{surface}");
    // вода меняется — корпус тот же
    game.order(Order::Pour { body: body_id(1), cell: [1, 2, 1], kind: 1, water: 6.0 });
    let report = game.tick();
    assert!(report.moved[0].hull == hull && report.filled[0].water == 12.0);
    // в стену не нальёшь, и чужая жидкость с водой не смешается
    game.order(Order::Pour { body: body_id(1), cell: [0, 1, 1], kind: 1, water: 1.0 });
    game.order(Order::Pour { body: body_id(1), cell: [1, 2, 1], kind: 2, water: 1.0 });
    let report = game.tick();
    assert!(report.troubles.len() == 2 && report.troubles.iter().all(|t| t.starts_with("Pour")), "{:?}", report.troubles);
    for _ in 0..100 {
        game.tick();
    }
    assert!(game.tick().moved.is_empty(), "стоящий корабль всё ещё что-то рассказывает");
    game.order(Order::Pour { body: body_id(1), cell: [2, 1, 3], kind: 0, water: -1000.0 });
    let report = game.tick();
    assert!(report.moved[0].hull == 0 && report.filled.is_empty());
    // в озере отсеки нужны и сухому кораблю
    for x in -1..1 {
        for z in -1..1 {
            game.order(Order::Terrain { at: [x, 0, z], states: Packed::single(WATER), placed: Cells::default() });
        }
    }
    assert!(game.tick().moved[0].hull != 0);
}

#[test]
fn bad_orders_are_named_and_skipped() {
    let engine = Engine::new();
    let mut game = Game::new(&engine);
    game.floor(1);
    game.order(Order::Motion { body: 99, velocity: [1.0; 3], spin: [0.0; 3] });
    game.order(Order::Limit { joint: 5, axis: 9, low: 0.0, high: 1.0 });
    game.order(Order::Border { number: 0, low: [0; 3], high: [5, 5, 0] });
    // бесконечность в скорости: этот приказ не читается, следующий исполняется
    game.order(Order::Motion { body: 1, velocity: [f32::INFINITY, 0.0, 0.0], spin: [0.0; 3] });
    game.brick(body_id(0), [1, 1, 1], STONE, pose(0.0, 0.0, 0.0));
    // коробок, у которых слишком много разных границ: форма упрощается, об этом говорится
    let comb = (0..20).map(|i| [i * 12, 0, 0, i * 12 + 5, 256, 256]).collect();
    game.order(Order::State { state: 50, boxes: Boxes(comb), friction: 0.7, bounce: 0.0, stick: 0.0, strength: 1000.0, mass: 1.0, fluid: 0, amount: 0, falling: false, solid: true, tight: false, binds: false });
    let report = game.tick();
    assert_eq!(report.moved.len(), 1);
    let expected = ["Motion: такого тела нет", "Limit: у шарнира шесть осей", "Border: стена навыворот", "Motion: не читается", "состояние 50: форма упрощена"];
    assert_eq!(report.troubles.len(), expected.len(), "{:?}", report.troubles);
    for (got, start) in report.troubles.iter().zip(expected) {
        assert!(got.starts_with(start), "{got}");
    }
    assert!(game.tick().troubles.is_empty());

    // у края координат тело не поставить, а за ним и точек не бывает
    let far = pose(3.32e7, 0.0, 0.0);
    game.order(Order::Body { body: body_id(1), free: true, pose: far });
    game.order(Order::Place { body: body_id(0), pose: far });
    game.order(Order::Move { body: body_id(0), pose: pose(0.0, -3.32e7, 0.0) });
    let still = Quat::IDENTITY;
    game.order(Order::Joint { joint: body_id(0), a: body_id(0), a_point: [0; 3], a_turn: still, b: 0, b_point: at(0.0, -3.4e7, 0.0), b_turn: still, loose: 0, collide: false, swing: 0.0 });
    let report = game.tick();
    assert_eq!((report.moved.len(), report.troubles.len()), (1, 4), "{:?}", report.troubles);
    assert!(report.troubles[..3].iter().all(|t| t.ends_with("поза за краем мира")), "{:?}", report.troubles);
    assert!(report.troubles[3].starts_with("Joint: не читается"), "{:?}", report.troubles);

    // приказ с враньём в длине: дальше читать нечего
    game.orders.extend([20, 255, 255, 255, 1, 2, 3]);
    assert!(game.tick().troubles[0].contains("обрывается"));
}

/// Дверь на петле: помнит прежние обороты, встаёт куда велено, качается на пружине, а сорванная попадает в отчёт.
#[test]
fn a_joint_is_driven_and_its_break_is_told() {
    let engine = Engine::new();
    let mut game = Game::new(&engine);
    game.floor(1);
    let (door, hinge) = (body_id(0), body_id(5));
    game.brick(door, [3, 4, 1], WOOD, pose(0.0, 5.0, 0.0));
    // четверть оборота вокруг z: ось x рамки смотрит вверх
    let half = (0.5f64.sqrt() * (1u64 << 30) as f64) as i32;
    let up = Quat { x: 0, y: 0, z: half, w: half };
    game.order(Order::Joint { joint: hinge, a: 0, a_point: at(0.0, 5.0, 0.5), a_turn: up, b: door, b_point: at(0.0, 0.0, 0.5), b_turn: up, loose: 1 << 3, collide: false, swing: 12.0 });
    let angle = |game: &mut Game| {
        let answer = game.ask(Question::Joint { joint: hinge });
        let mut from = Reader::new(&answer);
        bool::read(&mut from).unwrap().then(|| JointView::read(&mut from).unwrap().swing[0])
    };
    let whole = 4.0 * std::f32::consts::PI;
    game.order(Order::Reach { joint: hinge, axis: 3, to: whole + 1.5, speed: 4.0, most: -4.0 });
    for _ in 0..40 {
        let report = game.tick();
        assert!(report.troubles.is_empty() && report.snapped.is_empty(), "{:?}", report.troubles);
    }
    assert!((angle(&mut game).unwrap() - whole - 1.5).abs() < 2e-3, "{:?}", angle(&mut game));
    game.order(Order::Swing { joint: hinge, axis: 3, to: whole, hertz: 1.0, damping: 1.0, most: 1e9 });
    for _ in 0..60 {
        game.tick();
    }
    assert!((angle(&mut game).unwrap() - whole).abs() < 5e-3, "{:?}", angle(&mut game));
    // дверь весит шесть тонн, а петля столько не выдержит
    game.order(Order::Strength { joint: hinge, force: 30_000.0, torque: 1e9 });
    let snapped: Vec<Snapped> = (0..3).flat_map(|_| game.tick().snapped).collect();
    assert!(snapped.len() == 1 && snapped[0].joint == hinge && angle(&mut game).is_none(), "{snapped:?}");
}

/// Двигатель, который тянет вверх с силой `newtons` в клетке 0 бруска.
fn lift(body: u64, newtons: f32, power: f32) -> Order {
    let curve = vec![[0.0, newtons]];
    Order::Thrust { body, cell: [0; 3], slot: 0, at: at(0.5, 0.5, 0.5), way: [0.0, 1.0, 0.0], twist: [0.0; 3], world: false, medium: 0, curve, power, obeys: false, least: 0.0, most: 0.0 }
}

/// Устройства: приказ доходит до движка, а о силе говорится, только когда она заметно сменилась.
#[test]
fn devices_work_and_are_told() {
    let engine = Engine::new();
    let mut game = Game::new(&engine);
    let id = body_id(0);
    game.floor(2);
    game.brick(id, [1, 1, 1], WOOD, pose(0.0, 4.0, 0.0));
    // пять килоньютонов держат на весу полтонны, вдвое большая тяга поднимает
    game.order(lift(id, 10_000.0, 1.0));
    let told = |report: &Report| report.worked.iter().map(|w| (w.body, w.cell, w.slot, w.force)).collect::<Vec<_>>();
    let mut speed = 0.0;
    let mut first = Vec::new();
    for _ in 0..20 {
        let report = game.tick();
        assert_eq!(report.troubles, Vec::<String>::new());
        first.extend(told(&report));
        speed = report.moved.last().map_or(speed, |m| m.velocity[1]);
    }
    assert_eq!(first, [(id, [0; 3], 0, 10_000.0)]);
    assert!((speed - 10.0).abs() < 0.6, "{speed}");
    // ход убавили — сказано ещё раз; убавили чуть — нет
    game.order(lift(id, 10_000.0, 0.5));
    assert_eq!(told(&game.tick()), [(id, [0; 3], 0, 5000.0)]);
    game.order(lift(id, 10_000.0, 0.49));
    assert_eq!(told(&game.tick()), []);
    // сняли: корабль падает, а снять ещё раз — не ошибка
    game.order(Order::Unfit { body: id, cell: [0; 3], slot: 0 });
    game.order(Order::Unfit { body: id, cell: [0; 3], slot: 0 });
    let before = game.tick().moved[0].velocity[1];
    let report = game.tick();
    assert!(report.troubles.is_empty() && report.worked.is_empty() && (before - report.moved[0].velocity[1] - 0.5).abs() < 0.01, "{report:?}");

    // штурвал: стой на месте, палубу ровно. Двигатель вдвое сильнее веса даёт половину, а гироскоп и крыло приказы понимают
    let curve = vec![[0.0, 10_000.0]];
    let way = [0.0, 1.0, 0.0];
    game.order(Order::Thrust { body: id, cell: [0; 3], slot: 0, at: at(0.5, 0.5, 0.5), way, twist: [0.0; 3], world: false, medium: 0, curve, power: 0.0, obeys: true, least: 0.0, most: 1.0 });
    game.order(Order::Gyro { body: id, cell: [0; 3], slot: 1, most: 1e4, level: true, still: true });
    game.order(Order::Wing { body: id, cell: [0; 3], slot: 2, at: at(0.5, 0.5, 0.5), normal: [1.0, 0.0, 0.0], area: 1.0, aspect: 1.0, tilt: 0.0 });
    game.order(Order::Helm { body: id, cell: [0; 3], slot: 3, given: 0b100_0010, way: [9.0, 0.0, 9.0], turn: [9.0; 3], up: way, pace: 20.0 });
    let mut holds = 0.0;
    for _ in 0..80 {
        let report = game.tick();
        assert_eq!(report.troubles, Vec::<String>::new());
        holds = told(&report).iter().find(|w| w.2 == 0).map_or(holds, |w| w.3);
        speed = report.moved.last().map_or(speed, |m| m.velocity[1]);
    }
    assert!(speed.abs() < 0.01 && (holds - 5000.0).abs() <= 625.0, "скорость {speed}, тяга {holds}");
}

/// Каких устройств не бывает, те названы и пропущены, а остальные работают.
#[test]
fn impossible_devices_are_named() {
    let engine = Engine::new();
    let mut game = Game::new(&engine);
    let id = body_id(0);
    game.floor(1);
    game.brick(id, [2, 1, 1], WOOD, pose(0.0, 4.0, 0.0));
    let thrust = |cell, medium, curve, way| Order::Thrust { body: id, cell, slot: 0, at: at(0.5, 0.5, 0.5), way, twist: [0.0; 3], world: false, medium, curve, power: 1.0, obeys: false, least: 0.0, most: 0.0 };
    let (up, flat) = ([0.0, 1.0, 0.0], vec![[0.0, 100.0]]);
    // среда, пустая кривая, скорости вразнобой, пустая клетка, не единичный вектор, чужое тело
    game.order(thrust([0; 3], 3, flat.clone(), up));
    game.order(thrust([0; 3], 0, vec![], up));
    game.order(thrust([0; 3], 0, vec![[1.0, 5.0], [0.0, 1.0]], up));
    game.order(thrust([0, 3, 0], 0, flat.clone(), up));
    game.order(thrust([0; 3], 0, flat.clone(), [0.0, 2.0, 0.0]));
    game.order(lift(body_id(7), 100.0, 1.0));
    game.order(thrust([1, 0, 0], 0, flat, up));
    let report = game.tick();
    let (medium, curve, other) = ("такой среды нет", "такой кривой не бывает", "такого устройства не бывает");
    let expected = [medium, curve, curve, other, other, other];
    assert_eq!(report.troubles.len(), expected.len(), "{:?}", report.troubles);
    for (got, end) in report.troubles.iter().zip(expected) {
        assert!(got.starts_with("Thrust: ") && got.contains(end), "{got}");
    }
    assert!(report.worked.len() == 1 && report.worked[0].cell == [1, 0, 0], "{:?}", report.worked);
}

/// Порядок вызовов: отчёт нельзя ни потерять, ни забрать дважды.
#[test]
fn a_report_is_taken_exactly_once() {
    let engine = Engine::new();
    let mut game = Game::new(&engine);
    assert!(game.call(function::FINISH, &[]).unwrap_err().contains("нового шага не было"));
    game.tick();
    game.call(function::START, &step(0.0)).unwrap();
    assert!(game.call(function::START, &step(0.0)).unwrap_err().contains("отчёт"));
    assert!(game.call(function::SAVE, &[]).unwrap_err().contains("отчёт"));
    game.call(function::FINISH, &[]).unwrap();
    assert!(game.call(function::SAVE, &[]).is_ok());
    assert_eq!(engine.call(function::CLOSE, game.world, &[], &mut []), 0);
    assert!(game.call(function::START, &step(0.0)).unwrap_err().contains("нет"));
    assert_eq!(engine.call(function::CLOSE, game.world, &[], &mut []), FAILED);
    assert_eq!(engine.call(99, 0, &[], &mut []), FAILED);
}

/// Ответ больше буфера приходит вторым вызовом, целый.
#[test]
fn a_long_answer_is_not_lost() {
    let engine = Engine::new();
    let mut game = Game::new(&engine);
    game.floor(2);
    game.tick();
    let mut small = [0; 16];
    let size = engine.call(function::SAVE, game.world, &[], &mut small);
    assert!(size < SHORT);
    let need = (SHORT - size) as usize;
    // и во второй раз мало: ответ всё ещё ждёт
    assert_eq!(engine.call(function::REST, game.world, &[], &mut small), size);
    let mut out = vec![0; need];
    assert_eq!(engine.call(function::REST, game.world, &[], &mut out), need as i64);
    assert!(out == game.call(function::SAVE, &[]).unwrap());
    assert_eq!(engine.call(function::REST, game.world, &[], &mut out), 0);
}

/// Случайная жизнь мира: ящики, шарнир, толчки, правка блоков и вопросы.
fn life(game: &mut Game, r: &mut Random, tick: u64) {
    if tick == 0 {
        game.floor(2);
        for i in 0..8 {
            let size = [1 + (r.next() % 3) as usize, 1 + (r.next() % 2) as usize, 1 + (r.next() % 3) as usize];
            game.brick(body_id(i), size, [STONE, WOOD][(r.next() % 2) as usize], pose(r.signed() * 8.0, 1.0 + i as f64 * 2.0, r.signed() * 8.0));
        }
        let joint = Order::Joint {
            joint: body_id(0),
            a: body_id(0),
            a_point: at(1.0, 1.0, 1.0),
            a_turn: Quat::IDENTITY,
            b: body_id(1),
            b_point: at(0.0, 0.0, 0.0),
            b_turn: Quat::IDENTITY,
            loose: 0b111000,
            collide: true,
            swing: 0.0,
        };
        game.order(joint);
        game.order(Order::Motor { joint: body_id(0), axis: 4, speed: 3.0, most: 5000.0 });
        game.order(Order::Reach { joint: body_id(0), axis: 3, to: 2.0, speed: 1.0, most: -4.0 });
        game.order(Order::Swing { joint: body_id(0), axis: 5, to: -0.5, hertz: 0.7, damping: 0.1, most: -4.0 });
        game.order(Order::Clear { joint: body_id(0), low: at(-1.0, 0.0, 0.0), high: at(3.0, 2.0, 1.0) });
        // у двух тел — двигатель, который слушается штурвала, и сам штурвал: пусть парит на месте
        for body in [body_id(2), body_id(3)] {
            let (at, curve) = (at(0.5, 0.5, 0.5), vec![[0.0, 200_000.0], [30.0, 0.0]]);
            game.order(Order::Thrust { body, cell: [0; 3], slot: 0, at, way: [0.0, 1.0, 0.0], twist: [0.0; 3], world: false, medium: 0, curve, power: 0.0, obeys: true, least: 0.0, most: 1.0 });
            game.order(Order::Helm { body, cell: [0; 3], slot: 1, given: 0b111_0010, way: [0.0, 0.5, 0.0], turn: [0.0; 3], up: [0.0, 1.0, 0.0], pace: 5.0 });
            game.order(Order::Gyro { body, cell: [0; 3], slot: 2, most: 50_000.0, level: false, still: false });
        }
    }
    let id = body_id(r.next() % 8);
    let push = [0; 3].map(|_| r.signed() as f32 * 20000.0);
    match r.next() % 5 {
        0 => game.order(Order::Strike { body: id, impulse: push, point: at(r.signed() * 8.0, 1.0, r.signed() * 8.0) }),
        1 => game.order(Order::Push { body: id, force: push, point: at(r.signed() * 8.0, 1.0, r.signed() * 8.0) }),
        2 => {
            // блок рельефа появился или исчез под телами
            let mut words = vec![0u64; CELLS / 16];
            words[(r.next() % 16) as usize] = 1 << (r.next() % 16 * 4);
            let mut palette = vec![0; 16];
            palette[1] = STONE;
            game.order(Order::Terrain { at: [(r.next() % 2) as i32 - 1, 0, 0], states: Packed::new(4, palette, words).unwrap(), placed: Cells::default() });
        }
        3 => _ = game.ask(Question::Rooms { body: id, cells: r.next() % 2 == 0 }),
        _ => {}
    }
}

/// Мир переходит во второй движок и идёт там так же: на этом стоит `/dragonengine reloadbuild`.
#[test]
fn a_world_moves_to_another_engine() {
    let (old, new) = (Engine::new(), Engine::new());
    let mut r = Random::new(31);
    let mut first = Game::new(&old);
    for tick in 0..45 {
        life(&mut first, &mut r, tick);
        first.tick();
    }
    let snapshot = first.call(function::SAVE, &[]).unwrap();
    let world = new.call(function::LOAD, 0, &[&3u32.to_le_bytes()[..], &snapshot].concat(), &mut []);
    assert!(world > 0, "{}", fault(&new));
    let mut second = Game { engine: &new, world: world as u64, orders: Vec::new() };

    let mut again = Random::new(32);
    let mut r = Random::new(32);
    for tick in 45..90 {
        life(&mut first, &mut r, tick);
        life(&mut second, &mut again, tick);
        let (mut one, two) = (first.tick(), second.tick());
        if tick == 45 {
            // новый движок сначала рассказывает обо всех телах
            assert_eq!(two.moved.len(), 8);
            one.moved.clone_from(&two.moved);
            // и о том, как работают устройства: обо всех, что не молчат
            assert!(!two.worked.is_empty());
            one.worked.clone_from(&two.worked);
        }
        assert_eq!(one, two, "тик {tick}");
    }
    // чужие байты и снимок другого устройства — отказ, а не паника
    assert_eq!(new.call(function::LOAD, 0, &[1, 0, 0, 0, 5, 6, 7], &mut []), FAILED);
    assert!(fault(&new).contains("снимок не подходит"));
    let mut broken = [&3u32.to_le_bytes()[..], &snapshot].concat();
    let middle = broken.len() / 2;
    broken.truncate(middle);
    assert_eq!(new.call(function::LOAD, 0, &broken, &mut []), FAILED);
}

/// «Чёрный ящик»: запись последних секунд повторяется бит в бит — на другом числе потоков, с правкой мира, вопросами и
/// сохранением посреди записи.
#[test]
fn a_recording_plays_back_exactly() {
    in_parallel(6, |round| {
        let engine = Engine::new();
        let mut r = Random::new(70 + round as u64);
        let mut game = Game::new(&engine);
        for tick in 0..30 {
            life(&mut game, &mut r, tick);
            game.tick();
        }
        game.call(function::RECORD, &25u32.to_le_bytes()).unwrap();
        for tick in 30..100 {
            life(&mut game, &mut r, tick);
            game.tick();
            if r.next() % 9 == 0 {
                game.call(function::SAVE, &[]).unwrap();
            }
        }
        let file = game.call(function::RECORDING, &[]).unwrap();
        for threads in [1, 3] {
            let played = play(&file, threads, |_, _, _| ()).unwrap();
            // 70 тиков кусками по 25: прошлый кусок целиком и 20 тиков нового
            assert_eq!((played.steps, played.parted), (45, None), "раунд {round}, потоков {threads}");
        }
        // чужая или оборванная запись — отказ
        assert!(play(&file[..file.len() - 3], 1, |_, _, _| ()).is_err() && play(b"DFREC", 1, |_, _, _| ()).is_err());
        // а запись, где изменили один приказ, расходится: значит, сверка что-то сверяет
        let mut other = file.clone();
        let push = file.windows(4).position(|w| w == [27, 32, 0, 0]);
        if let Some(at) = push {
            other[at + 4 + 8 + 3] ^= 0x04;
            let played = play(&other, 1, |_, _, _| ()).unwrap();
            assert!(played.parted.is_some(), "раунд {round}: подмена импульса не замечена");
        }
    });
}

/// Шаг, у которого кончилось время, на другой машине прервался бы не там. Поэтому запись помнит, где кого остановили.
#[test]
fn a_recording_remembers_where_time_ran_out() {
    let engine = Engine::new();
    let mut game = Game::new(&engine);
    // каменный куб пробивает толщу стекла: работы тут на много миллисекунд
    game.floor(2);
    for i in 0..48 {
        game.order(Order::Terrain { at: [i % 4 - 2, i / 16 - 3, i / 4 % 4 - 2], states: Packed::single(GLASS), placed: Cells::default() });
    }
    let id = body_id(0);
    game.brick(id, [16; 3], STONE, pose(-8.0, 1.0, -8.0));
    game.order(Order::Motion { body: id, velocity: [3.0, -80.0, 5.0], spin: [0.3, 0.1, 0.2] });
    game.tick();
    game.call(function::RECORD, &1000u32.to_le_bytes()).unwrap();
    let mut slowed = 0;
    for tick in 0..40 {
        // через раз часов нет вовсе: такие шаги повторяются сами
        slowed += game.tick_within([0.0, 1e-6, 0.002][tick % 3]).slowed;
    }
    assert!(slowed > 5, "остановок {slowed}");
    let file = game.call(function::RECORDING, &[]).unwrap();
    for threads in [1, 4] {
        assert_eq!(play(&file, threads, |_, _, _| ()).unwrap(), Played { steps: 40, parted: None }, "потоков {threads}");
    }
    assert!(game.call(function::START, &step(-1.0)).unwrap_err().contains("не меньше нуля"));
}

/// Движок зовут сразу из нескольких потоков: каждый мир остаётся сам собой.
#[test]
fn many_threads_may_call_at_once() {
    let engine = Engine::new();
    let alone: Vec<Report> = {
        let mut game = Game::new(&engine);
        let mut r = Random::new(9);
        (0..40).map(|tick| { life(&mut game, &mut r, tick); game.tick() }).collect()
    };
    let same = Mutex::new(0);
    std::thread::scope(|scope| {
        for _ in 0..4 {
            scope.spawn(|| {
                let mut game = Game::new(&engine);
                let mut r = Random::new(9);
                for (tick, expected) in alone.iter().enumerate() {
                    life(&mut game, &mut r, tick as u64);
                    assert_eq!(&game.tick(), expected, "тик {tick}");
                }
                *same.lock().unwrap() += 1;
            });
        }
    });
    assert_eq!(*same.lock().unwrap(), 4);
}

/// Любые байты в любой вход: движок отвечает отказом, но живёт.
#[test]
fn any_call_is_survivable() {
    let engine = Engine::new();
    in_parallel(8, |round| {
        let mut r = Random::new(500 + round as u64);
        let mut game = Game::new(&engine);
        game.floor(1);
        game.brick(body_id(0), [2, 2, 2], WOOD, pose(0.0, 1.0, 0.0));
        game.tick();
        for _ in 0..400 {
            let function = (r.next() % 16) as u32;
            // закрыть чужой мир случайным номером нельзя, а свой ещё нужен
            if function == function::CLOSE {
                continue;
            }
            let input: Vec<u8> = (0..r.next() % 80).map(|_| [r.next() as u8, 0, 1][(r.next() % 3) as usize]).collect();
            let mut out = vec![0; (r.next() % 300) as usize];
            let answer = engine.call(function, game.world, &input, &mut out);
            assert!(answer >= SHORT - (1 << 24), "{answer}");
            if answer == FAILED {
                let why = fault(&engine);
                assert!(!why.contains(".rs:"), "вызов {function} с {input:?}: {why}");
            } else if function == function::OPEN {
                assert_eq!(engine.call(function::CLOSE, answer as u64, &[], &mut []), 0);
            }
        }
    });
}
