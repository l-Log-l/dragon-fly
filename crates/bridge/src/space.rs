//! Мир за протоколом: исполняет приказы, отвечает на вопросы, пишет отчёт о тике.
//!
//! Неверный приказ мира не портит: он пропускается, а в отчёт попадает, что с ним не так.

use crate::rank;
use crate::record::Recorder;
use crate::protocol::{Bend, BodyView, Bump, Cracked, Filled, Footing, Head, JointView, Loose, Moved, Order, Pressed, Question, RoomView, Smashed, Snapped, Spine, Struck, Strung, Tie, Torn as Parted, Tread, Walker, Worked};
use crate::wire::{write_text, Boxes, Broken, Cells, Reader, Wire};
use kernel::contact::Fence;
use kernel::fluid::Fluid;
use kernel::mass::{MAX_BLOCK, PER_KILOGRAM};
use kernel::fixed::{BLOCK, UNITS};
use kernel::rot::{Pose, Quat};
use kernel::section::{Block, Blocks, Packed, Section};
use kernel::shape::{Box6, Shape, ShapeError, CUBE, REACH};
use std::collections::{BTreeMap, HashMap};
use std::time::Instant;
use solver::small::V3;
use world::body::{Being, Body, Kind, EDGE, FARTHEST};
use world::cord::{Cord, Hook, Reel};
use world::device::{Ballast, Belt, Curve, Device, Medium, Thrust, Wing};
use world::group::Material;
use world::helm::{Gyro, Helm};
use world::joint::{Axis, Drive, End, Joint};
use world::medium::{Air, Liquid};
use world::save::Torn;
use world::slots::Id;
use world::walk;
use world::{Limit, Rib, Settings, World};

/// Рельеф, который не был нужен столько тиков, забывается.
const STALE: u32 = 600;
/// Больше клеток у существа не бывает: дракон — 16×8×16.
const LARGEST: usize = 4096;
/// Больше неполадок за тик не описываем: одна причина часто даёт их сотнями.
const TROUBLES: usize = 32;

/// Что о теле уже рассказано.
#[derive(Clone, PartialEq, Default)]
struct Told {
    body: Id,
    pose: Option<Pose>,
    mass: f32,
    asleep: bool,
    hull: u32,
    soaked: bool,
    /// Отпечаток количества воды в отсеках.
    water: u64,
}

/// Что рассказано о верёвке: изгибы, длина, выдано, натяжение.
#[derive(Clone, PartialEq)]
struct Path {
    bends: Vec<world::Bend>,
    numbers: [f32; 3],
}

impl Path {
    fn of(cord: &Cord) -> Path {
        Path { bends: cord.bends().to_vec(), numbers: [cord.length, cord.rest, cord.tension] }
    }

    /// Отличие, которого не увидеть: доля пикселя и доли процента силы.
    fn like(&self, other: &Path) -> bool {
        let [length, rest, tension] = [0, 1, 2].map(|i| (self.numbers[i] - other.numbers[i]).abs());
        let near = |(a, b): (&world::Bend, &world::Bend)| a.body == b.body && a.rib == b.rib && (a.along - b.along).abs() < BLOCK / 512;
        length < 1.0 / 512.0 && rest < 1.0 / 512.0 && tension <= 0.005 * self.numbers[2].max(other.numbers[2]) && self.bends.len() == other.bends.len() && self.bends.iter().zip(&other.bends).all(near)
    }
}

/// Клетка и номер устройства, а с ними — какую его силу назвали последней.
type Work = (([i32; 3], u8), f32);

/// Какую силу устройства назвать, если раньше называли `told`, а самая большая у него — `most`. Дрожь никому не нужна: ни огню, ни винту её не
/// показать, а рассказывать пришлось бы каждый тик.
fn worked(told: f32, now: f32, most: f32) -> f32 {
    let quiet = if told == 0.0 { most / 32.0 } else { most / 64.0 };
    let now = if now.abs() < quiet { 0.0 } else { now };
    if now == 0.0 || told == 0.0 || (now - told).abs() >= most / 16.0 { now } else { told }
}

/// Какие формы и поверхности уже есть в таблицах.
#[derive(Default)]
struct Catalog {
    boxes: HashMap<Vec<Box6>, u16>,
    lattices: HashMap<([Vec<i16>; 3], Vec<u16>), u16>,
    materials: HashMap<[u32; 4], u16>,
}

fn bits(material: &Material) -> [u32; 4] {
    [material.friction, material.bounce, material.stick, material.strength].map(f32::to_bits)
}

fn lattice(shape: &Shape) -> ([Vec<i16>; 3], Vec<u16>) {
    ([0, 1, 2].map(|axis| shape.planes(axis).to_vec()), shape.rows().to_vec())
}

impl Catalog {
    /// Таблицы уже полны: их принёс снимок.
    fn of(world: &World) -> Catalog {
        let mut catalog = Catalog::default();
        for (number, shape) in world.blocks().shapes().iter().enumerate().skip(2) {
            catalog.lattices.entry(lattice(shape)).or_insert(number as u16);
        }
        for (number, material) in world.materials().iter().enumerate() {
            catalog.materials.entry(bits(material)).or_insert(number as u16);
        }
        catalog
    }

    /// Номер формы. Второе — что пришлось упростить.
    fn shape(&mut self, boxes: &Boxes, table: &mut Blocks) -> (u16, Option<&'static str>) {
        if let Some(&number) = self.boxes.get(&boxes.0) {
            return (number, None);
        }
        let (shape, trouble) = fitted(&boxes.0);
        let number = if shape.is_empty() || shape.is_cube() {
            table.add_shape(shape)
        } else {
            let key = lattice(&shape);
            match self.lattices.get(&key) {
                Some(&number) => number,
                None if table.shapes().len() > u16::MAX as usize => return (CUBE, Some("формы кончились, взят целый блок")),
                None => {
                    let number = table.add_shape(shape);
                    self.lattices.insert(key, number);
                    number
                }
            }
        };
        self.boxes.insert(boxes.0.clone(), number);
        (number, trouble)
    }

    fn material(&mut self, material: Material, world: &mut World) -> u16 {
        let next = world.materials().len();
        *self.materials.entry(bits(&material)).or_insert_with(|| {
            // мест не хватит только при 65 тысячах разных материалов
            let number = next.min(u16::MAX as usize) as u16;
            world.set_material(number, material);
            number
        })
    }
}

/// Форма, а если она слишком велика или подробна — ближайшая возможная.
fn fitted(boxes: &[Box6]) -> (Shape, Option<&'static str>) {
    match Shape::from_boxes(boxes) {
        Ok(shape) => (shape, None),
        Err(error) => {
            let (low, high) = (-REACH, REACH * 2);
            let near: Vec<Box6> = boxes.iter().map(|b| b.map(|c| c.clamp(low, high))).collect();
            if let Ok(shape) = Shape::from_boxes(&near) {
                return (shape, Some("форма обрезана: она выходила дальше блока от своей клетки"));
            }
            // границы — на ближайшие шестнадцатые, а не вышло — одной коробкой
            let rough: Vec<Box6> = near.iter().map(|b| [0, 1, 2, 3, 4, 5].map(|i| if i < 3 { b[i].div_euclid(16) * 16 } else { -(-b[i]).div_euclid(16) * 16 })).collect();
            let whole = |a: Box6, b: &Box6| [0, 1, 2, 3, 4, 5].map(|i| if i < 3 { a[i].min(b[i]) } else { a[i].max(b[i]) });
            let one = near.iter().fold([high, high, high, low, low, low], whole);
            let shape = Shape::from_boxes(&rough).or_else(|_: ShapeError| Shape::from_boxes(&[one])).unwrap_or_else(|_| Shape::cube());
            (shape, Some(if error == ShapeError::TooDetailed { "форма упрощена: в ней больше 16 разных границ по одной оси" } else { "форма упрощена" }))
        }
    }
}

pub struct Space {
    world: World,
    catalog: Catalog,
    tick: u64,
    micros: u32,
    /// Что Java уже знает о теле на этом месте.
    told: Vec<Told>,
    /// Верёвки, о которых она знает, и существа, на которых, как она думает, что-то давит.
    strung: BTreeMap<Id, Path>,
    pressed: BTreeMap<Id, ()>,
    /// И как работают устройства тел, у которых они есть.
    working: BTreeMap<Id, Vec<Work>>,
    forgotten: Vec<[i32; 3]>,
    troubles: Vec<String>,
    /// Сколько неполадок не поместилось.
    more: usize,
    recorder: Option<Recorder>,
    /// Шаг сделан, а отчёт о нём ещё не забран.
    fresh: bool,
    /// Проверка: следующий шаг оборвётся.
    #[cfg(test)]
    pub(crate) bomb: bool,
}

fn kilograms(mass: f32) -> i64 {
    ((mass.max(0.0) as f64 * PER_KILOGRAM as f64).round() as i64).min(MAX_BLOCK)
}

/// Нашлось ли тело, которому велено.
fn found(done: bool) -> Result<(), &'static str> {
    done.then_some(()).ok_or("такого тела нет")
}

/// Нашлась ли верёвка.
fn held(done: bool) -> Result<(), &'static str> {
    done.then_some(()).ok_or("такой верёвки или тела нет")
}

fn hook(tie: &Tie) -> Hook {
    Hook { body: (tie.body != 0).then_some(tie.body), point: tie.point, cell: tie.fast.then_some(tie.block) }
}

fn shown(bend: &world::Bend) -> Bend {
    let Rib { block, shape, axis, out } = bend.rib;
    Bend {
        body: bend.body.unwrap_or(0),
        block,
        low: [0, 1, 2].map(|i| shape[i] as i32),
        high: [3, 4, 5].map(|i| shape[i] as i32),
        axis,
        side: (out[0] > 0) as u8 | ((out[1] > 0) as u8) << 1,
        along: bend.along,
        point: bend.point(),
    }
}

fn bent(bend: &Bend) -> Option<world::Bend> {
    let side = |bit: u8| if bend.side & bit != 0 { 1 } else { -1 };
    let [mut low, mut high] = [[0i16; 3]; 2];
    for i in 0..3 {
        (low[i], high[i]) = (bend.low[i].try_into().ok()?, bend.high[i].try_into().ok()?);
    }
    let shape = [low[0], low[1], low[2], high[0], high[1], high[2]];
    (bend.axis < 3).then_some(world::Bend { body: (bend.body != 0).then_some(bend.body), rib: Rib { block: bend.block, shape, axis: bend.axis, out: [side(1), side(2)] }, along: bend.along })
}

/// У самого края координат должно остаться место и для блоков тела.
fn placed(pose: Pose) -> Result<Pose, &'static str> {
    if pose.at.iter().all(|c| (-EDGE..=EDGE).contains(c)) { Ok(pose) } else { Err("поза за краем мира") }
}

/// То в настройках, что зависит от машины, а не от мира.
fn machine(threads: usize) -> Settings {
    Settings { threads, greeting: rank::like_mine(), ..Settings::default() }
}

impl Space {
    pub fn new(settings: &crate::protocol::Settings) -> Space {
        // у самой игры высоты — до ±128 секций
        let heights = [settings.bottom, settings.top].map(|y| y.clamp(-1024, 1024));
        let world = World::new(Settings { gravity: settings.gravity, heights, laws: settings.laws, breaks: settings.breaks, ..machine(settings.threads as usize) });
        Space::of(world)
    }

    fn of(world: World) -> Space {
        Space {
            catalog: Catalog::of(&world),
            world,
            tick: 0,
            micros: 0,
            told: Vec::new(),
            strung: BTreeMap::new(),
            pressed: BTreeMap::new(),
            working: BTreeMap::new(),
            forgotten: Vec::new(),
            troubles: Vec::new(),
            more: 0,
            recorder: None,
            fresh: false,
            #[cfg(test)]
            bomb: false,
        }
    }

    pub fn world(&self) -> &World {
        &self.world
    }

    /// Есть ли шаг, о котором игра ещё не знает.
    pub fn fresh(&self) -> bool {
        self.fresh
    }

    pub fn save(&mut self) -> Vec<u8> {
        if let Some(recorder) = &mut self.recorder {
            recorder.saved();
        }
        self.snapshot()
    }

    fn snapshot(&mut self) -> Vec<u8> {
        let mut out = self.tick.to_le_bytes().to_vec();
        out.extend(self.world.save());
        out
    }

    pub fn load(data: &[u8], threads: usize) -> Result<Space, Torn> {
        let (tick, data) = data.split_at_checked(8).ok_or(Torn::Foreign)?;
        let mut space = Space::of(World::load_with(data, machine(threads))?);
        space.tick = u64::from_le_bytes(tick.try_into().map_err(|_| Torn::Foreign)?);
        Ok(space)
    }

    /// Вести запись кусками по `every` тиков; 0 — перестать.
    pub fn record(&mut self, every: u32) {
        self.recorder = (every > 0).then(|| Recorder::new(every, &self.snapshot()));
    }

    /// Запись последних секунд.
    pub fn recording(&self) -> Option<Vec<u8>> {
        self.recorder.as_ref().map(Recorder::file)
    }

    pub fn trouble(&mut self, text: String) {
        if self.troubles.len() < TROUBLES {
            self.troubles.push(text);
        } else {
            self.more += 1;
        }
    }

    /// Исполняет приказы по порядку. Приказ, который не читается, пропускается; если врёт его длина, пропадает и остаток. Ответ —
    /// сколько пропущено: мир теперь не тот, о каком рассказывала игра. Почему, скажет отчёт о шаге или [`Question::Troubles`].
    pub fn obey(&mut self, orders: &[u8]) -> usize {
        if let Some(recorder) = &mut self.recorder {
            recorder.orders(orders);
        }
        let mut from = Reader::new(orders);
        let mut refused = 0;
        while !from.is_empty() {
            let Ok((code, body)) = from.message() else {
                self.trouble("приказ обрывается, остаток буфера пропущен".into());
                return refused + 1;
            };
            let done = Order::read(code, body).map_err(|Broken| "не читается: в нём бесконечность, не число или лишние байты").and_then(|order| self.execute(order));
            if let Err(why) = done {
                self.trouble(format!("{}: {why}", Order::name_of(code)));
                refused += 1;
            }
        }
        refused
    }

    /// Рассказывает о неполадках и забывает их.
    fn tell_troubles(&mut self, out: &mut Vec<u8>) {
        if self.more > 0 {
            self.troubles.push(format!("и ещё неполадок: {}", self.more));
            self.more = 0;
        }
        (self.troubles.len() as u32).write(out);
        self.troubles.drain(..).for_each(|text| write_text(&text, out));
    }

    fn placed(&mut self, placed: &Cells<Boxes>) -> Vec<(u16, u16)> {
        let mut out = Vec::with_capacity(placed.0.len());
        for (cell, boxes) in &placed.0 {
            let (number, trouble) = self.catalog.shape(boxes, self.world.blocks_mut());
            if let Some(trouble) = trouble {
                self.trouble(format!("блок в клетке {cell}: {trouble}"));
            }
            out.push((*cell, number));
        }
        out
    }

    fn section(&mut self, states: Packed, placed: &Cells<Boxes>) -> Section {
        let placed = self.placed(placed);
        Section::new(states, placed, self.world.blocks())
    }

    fn body(&mut self, id: Id) -> Result<&mut Body, &'static str> {
        self.world.body_mut(id).ok_or("такого тела нет")
    }

    fn axis(&mut self, joint: Id, axis: u8, change: impl FnOnce(&mut Joint, usize)) -> Result<(), &'static str> {
        if axis >= 6 {
            return Err("у шарнира шесть осей");
        }
        let joint = self.world.joint_mut(joint).ok_or("такого шарнира нет")?;
        change(joint, axis as usize);
        Ok(())
    }

    fn drive(&mut self, joint: Id, axis: u8, drive: Drive) -> Result<(), &'static str> {
        self.axis(joint, axis, |j, i| j.drives[i] = Some(drive))
    }

    fn fit(&mut self, body: Id, cell: [i32; 3], slot: u8, device: impl Into<Device>) -> Result<(), &'static str> {
        self.world.fit(body, cell, slot, Some(device.into())).then_some(()).ok_or("такого устройства не бывает или блока для него нет")
    }

    fn execute(&mut self, order: Order) -> Result<(), &'static str> {
        match order {
            Order::State { state, boxes, friction, bounce, stick, strength, mass, fluid, amount, falling, solid, tight, binds } => {
                // состояний у самых больших сборок — единицы миллионов
                if state >= 1 << 26 {
                    return Err("номер состояния слишком велик");
                }
                let (shape, trouble) = self.catalog.shape(&boxes, self.world.blocks_mut());
                let material = Material { friction: friction.max(0.0), bounce: bounce.clamp(0.0, 1.0), stick: stick.max(-1.0), strength: strength.max(0.0) };
                let sticky = material.stick > 0.0;
                let material = self.catalog.material(material, &mut self.world);
                let fluid = if fluid == 0 { Fluid::default() } else { Fluid { kind: fluid, amount: amount.clamp(1, 8), falling } };
                self.world.blocks_mut().set_state(state, Block { shape, material, fluid, solid, tight, sticky, binds });
                let form = self.world.blocks().shape(shape).clone();
                self.world.weights_mut().set(state, kilograms(mass), &form);
                if let Some(trouble) = trouble {
                    self.trouble(format!("состояние {state}: {trouble}"));
                }
            }
            Order::Liquid { kind, density, drag, flow, calm } => {
                if kind == 0 {
                    return Err("вид 0 — это «жидкости нет»");
                }
                self.world.set_liquid(kind, Liquid { density: density.max(0.0), drag: drag.max(0.0), flow, calm: calm.max(0.0) });
            }
            Order::Air { density, drag, sea, thinning, wind } => {
                self.world.set_air(Air { density: density.max(0.0), drag: drag.max(0.0), sea, thinning: thinning.max(0.0), wind });
            }
            Order::Gravity { value } => self.world.set_gravity(value),
            Order::Refresh {} => self.world.refresh(|_, _| Vec::new()),
            Order::Breaks { on } => self.world.set_breaks(on),
            Order::Threads { count } => self.world.set_threads(count as usize),
            Order::Spare { body, at, cells } => {
                found(self.world.spare((body != 0).then_some(body), at, cells.rows()))?;
            }
            Order::Border { number, low, high } => {
                if number > 1 {
                    return Err("у мира две стены: 0 и 1");
                }
                if (0..3).any(|i| low[i] >= high[i]) {
                    return Err("стена навыворот");
                }
                self.world.set_fence(number as usize, Fence { low, high });
            }

            Order::Terrain { at, states, placed } => {
                let section = self.section(states, &placed);
                self.world.put_terrain(at, section);
            }
            Order::Forget { at } => self.world.remove_terrain(at),

            Order::Body { body, free, pose } => {
                let pose = placed(pose)?;
                if !self.world.add_body_as(body, if free { Kind::Free } else { Kind::Driven }, pose) {
                    return Err("номер занят или уже прошёл");
                }
            }
            Order::Remove { body } => {
                found(self.world.remove_body(body))?;
                // вернётся под тем же номером — о нём расскажут заново
                if let Some(told) = self.told.get_mut(body as u32 as usize) {
                    *told = Told::default();
                }
            }
            Order::Section { body, at, states, placed, masses } => {
                if at.iter().any(|c| c.unsigned_abs() > FARTHEST) {
                    return Err("секция слишком далеко от нуля тела");
                }
                let section = self.section(states, &placed);
                let own: Vec<(u16, i64)> = masses.0.iter().map(|&(cell, mass)| (cell, kilograms(mass))).collect();
                found(self.world.put_section(body, at, section, &own))?;
            }
            Order::Place { body, pose } => self.body(body)?.place(placed(pose)?),
            Order::Move { body, pose } => self.body(body)?.drive(placed(pose)?),
            Order::Motion { body, velocity, spin } => {
                let body = self.body(body)?;
                (body.velocity, body.spin) = (velocity, spin);
            }
            Order::Free { body, free } => self.body(body)?.kind = if free { Kind::Free } else { Kind::Driven },
            Order::Strike { body, impulse, point } => found(self.world.strike(body, impulse, point))?,
            Order::Push { body, force, point } => found(self.world.push(body, force, point))?,
            Order::Twist { body, torque } => found(self.world.twist(body, torque))?,
            Order::Weight { body, gravity } => self.body(body)?.gravity = gravity,
            Order::Hold { body, held } => self.body(body)?.held = held,
            Order::Gentle { body, on } => self.body(body)?.gentle = on,
            Order::Inherit { body, from } => found(self.world.inherit(body, from))?,
            Order::Doubt { body } => found(self.world.doubt(body))?,
            Order::Pour { body, cell, kind, water } => {
                if !self.world.pour(body, cell, kind, water) {
                    return Err("такого отсека нет или в нём другая жидкость");
                }
            }
            Order::Dry { body, at, cells } => {
                if at.iter().any(|c| c.unsigned_abs() > FARTHEST) {
                    return Err("секция слишком далеко от нуля тела");
                }
                found(self.world.keep_dry(body, at, cells.rows()))?;
            }
            Order::Tread { body, point, normal, velocity, mass } => {
                self.world.tread(body, point, normal, velocity, mass);
            }

            Order::Being { body, boxes, mass } => {
                if self.world.body(body).is_none() && !self.world.add_body_as(body, Kind::Being, Pose { at: [0; 3], rot: Quat::IDENTITY }) {
                    return Err("номер занят или уже прошёл");
                }
                let cells = self.cells(&boxes, mass)?;
                if !self.world.embody(body, &cells) {
                    return Err("это не существо");
                }
            }
            Order::Lead { body, pose, way, turn, low, high, rides } => {
                if !self.world.lead(body, placed(pose)?, [way, turn], [low, high], (rides != 0).then_some(rides)) {
                    return Err("такого существа нет");
                }
            }

            Order::Joint { joint, a, a_point, a_turn, b, b_point, b_turn, loose, collide, swing } => {
                let end = |body: u64, point, turn| End { body: (body != 0).then_some(body), point, turn };
                let axes = [0, 1, 2, 3, 4, 5].map(|i| if loose >> i & 1 == 1 { Axis::Free } else { Axis::Locked });
                let mut made = Joint::new(end(a, a_point, a_turn), end(b, b_point, b_turn), axes);
                made.collide = collide;
                made.wound(swing);
                if !self.world.add_joint_as(joint, made) {
                    return Err("номер занят, тела нет или оба конца на одном теле");
                }
            }
            Order::Limit { joint, axis, low, high } => {
                if low > high {
                    return Err("нижний предел выше верхнего");
                }
                self.axis(joint, axis, |j, i| j.axes[i] = Axis::Range { low, high })?;
            }
            Order::Loose { joint, axis, free } => self.axis(joint, axis, |j, i| j.axes[i] = if free { Axis::Free } else { Axis::Locked })?,
            Order::Motor { joint, axis, speed, most } => self.drive(joint, axis, Drive::Speed { speed, most })?,
            Order::Spring { joint, axis, to, stiffness, damping, most } => {
                self.drive(joint, axis, Drive::Spring { to, stiffness: stiffness.max(0.0), damping: damping.max(0.0), most })?;
            }
            Order::Reach { joint, axis, to, speed, most } => self.drive(joint, axis, Drive::Reach { to, speed: speed.max(0.0), most })?,
            Order::Swing { joint, axis, to, hertz, damping, most } => {
                self.drive(joint, axis, Drive::Swing { to, hertz: hertz.max(0.0), damping: damping.max(0.0), most })?;
            }
            Order::Idle { joint, axis } => self.axis(joint, axis, |j, i| j.drives[i] = None)?,
            Order::Strength { joint, force, torque } => {
                self.world.joint_mut(joint).ok_or("такого шарнира нет")?.strength = [force.max(0.0), torque.max(0.0)];
            }
            Order::Clear { joint, low, high } => {
                self.world.joint_mut(joint).ok_or("такого шарнира нет")?.clear = Some([low, high]);
            }
            Order::Detach { joint } => {
                if !self.world.remove_joint(joint) {
                    return Err("такого шарнира нет");
                }
            }

            Order::Cord { cord, a, b, rest, firmness, strength } => {
                let mut made = Cord::new([hook(&a), hook(&b)], rest);
                (made.firmness, made.strength) = (firmness, strength);
                if !self.world.add_cord_as(cord, made) {
                    return Err("номер занят, тела нет или таких верёвок не бывает");
                }
            }
            Order::Hitch { cord, end, to } => held(self.world.hook(cord, end as usize, hook(&to)))?,
            Order::Reel { cord, speed, most, least, greatest } => held(self.world.reel(cord, Reel { speed, most, range: [least, greatest] }))?,
            Order::Pay { cord, rest } => held(self.world.pay(cord, rest))?,
            Order::Lay { cord, bends } => {
                let bends = bends.iter().map(bent).collect::<Option<Vec<_>>>().ok_or("таких изгибов не бывает")?;
                held(self.world.lay(cord, bends))?;
            }
            Order::Untie { cord } => held(self.world.remove_cord(cord))?,

            Order::Thrust { body, cell, slot, at, way, twist, world, medium, curve, power, obeys, least, most } => {
                let medium = *[Medium::Any, Medium::Air, Medium::Water].get(medium as usize).ok_or("такой среды нет")?;
                let curve = Curve::new(&curve).ok_or("такой кривой не бывает")?;
                self.fit(body, cell, slot, Thrust { at, way, twist, world, medium, curve, power, obeys: obeys.then_some([least, most]) })?;
            }
            Order::Wing { body, cell, slot, at, normal, area, aspect, tilt } => self.fit(body, cell, slot, Wing { at, normal, area, aspect, tilt })?,
            Order::Gyro { body, cell, slot, most, level, still } => self.fit(body, cell, slot, Gyro { most, level, still })?,
            Order::Helm { body, cell, slot, given, way, turn, up, pace } => {
                let given = |bit: usize| given >> bit & 1 == 1;
                let three = |from: usize, of: V3| [0, 1, 2].map(|i| given(from + i).then_some(of[i]));
                self.fit(body, cell, slot, Helm { way: three(0, way), turn: three(3, turn), up: given(6).then_some(up), pace })?;
            }
            Order::Climate { body, wind, pull } => self.world.climate(body, wind, pull).then_some(()).ok_or("такой погоды не бывает или тела нет")?,
            Order::Unfit { body: 0, cell, .. } => _ = self.world.belt(cell, None),
            Order::Unfit { body, cell, slot } => _ = self.world.fit(body, cell, slot, None),
            Order::Belt { body: 0, cell, slide, turn, friction, .. } => self.world.belt(cell, Some(Belt { slide, turn, friction })).then_some(()).ok_or("такой ленты не бывает")?,
            Order::Belt { body, cell, slot, slide, turn, friction } => self.fit(body, cell, slot, Belt { slide, turn, friction })?,
            Order::Ballast { body, cell, slot, at, sides, mass } => self.fit(body, cell, slot, Ballast::new(at, sides, mass).ok_or("такого груза не бывает")?)?,
        }
        Ok(())
    }

    /// Клетки, на которые делятся эти коробки, и сколько каждая весит: масса — по объёму.
    fn cells(&mut self, boxes: &Boxes, mass: f32) -> Result<Vec<([i32; 3], u16, i64)>, &'static str> {
        const SIDE: i32 = UNITS;
        let mut parts: BTreeMap<[i32; 3], Vec<Box6>> = BTreeMap::new();
        for b in boxes.0.iter().filter(|b| (0..3).all(|i| b[i] < b[i + 3])) {
            let (low, high) = ([0, 1, 2].map(|i| (b[i] as i32).div_euclid(SIDE)), [3, 4, 5].map(|i| (b[i] as i32 - 1).div_euclid(SIDE)));
            for x in low[0]..=high[0] {
                for y in low[1]..=high[1] {
                    for z in low[2]..=high[2] {
                        let at = [x, y, z];
                        let clip = |i: usize| (b[i] as i32 - at[i % 3] * SIDE).clamp(0, SIDE) as i16;
                        parts.entry(at).or_default().push([0, 1, 2, 3, 4, 5].map(clip));
                    }
                }
                if parts.len() > LARGEST {
                    return Err("существо слишком велико");
                }
            }
        }
        let size = |b: &Box6| (0..3).map(|i| (b[i + 3] - b[i]) as f64).product::<f64>();
        let whole: f64 = parts.values().flatten().map(size).sum();
        let mut out = Vec::with_capacity(parts.len());
        for (at, inside) in parts {
            let share = inside.iter().map(size).sum::<f64>() / whole;
            let (shape, trouble) = self.catalog.shape(&Boxes(inside), self.world.blocks_mut());
            if let Some(trouble) = trouble {
                self.trouble(format!("существо: {trouble}"));
            }
            out.push((at, shape, kilograms((mass as f64 * share) as f32)));
        }
        Ok(out)
    }

    pub fn step(&mut self, time: f32, limit: Limit) {
        #[cfg(test)]
        assert!(!std::mem::take(&mut self.bomb), "проверка: шаг оборвался");
        let start = Instant::now();
        self.fresh = true;
        // где кого остановили по часам, на другой машине не повторится: это надо записать
        let clocked = matches!(limit, Limit::Clock(_));
        self.world.step_within(time, limit);
        self.tick += 1;
        if self.tick % 100 == 0 {
            self.forgotten.extend(self.world.forget_terrain(STALE));
        }
        self.micros = start.elapsed().as_micros().min(u32::MAX as u128) as u32;
        let print = self.recorder.is_some().then(|| self.print());
        if let (Some(recorder), Some(print)) = (&mut self.recorder, print) {
            if recorder.step(time, print, clocked.then(|| self.world.cuts())) {
                let snapshot = self.snapshot();
                if let Some(recorder) = &mut self.recorder {
                    recorder.turn(&snapshot);
                }
            }
        }
    }

    /// Что было в тике. Тело, с которым ничего не случилось, в отчёт не попадает.
    pub fn report(&mut self, out: &mut Vec<u8>) {
        self.fresh = false;
        let stats = self.world.stats();
        Head {
            tick: self.tick,
            micros: self.micros,
            threads: self.world.threads() as u32,
            awake: stats.awake,
            asleep: stats.asleep,
            groups: stats.groups,
            waiting: stats.waiting,
            failed: stats.failed,
            slowed: stats.slowed,
            lived: stats.lived,
            unsolved: stats.tally.unsolved,
            contacts: stats.tally.contacts,
        }
        .write(out);

        let start = out.len();
        out.extend_from_slice(&[0; 4]);
        let mut count = 0u32;
        let mut filled = Vec::new();
        for (id, body) in self.world.bodies().filter(|(_, body)| !body.is_being()) {
            let place = id as u32 as usize;
            if self.told.len() <= place {
                self.told.resize(place + 1, Told::default());
            }
            let (hull, soaked) = (body.hull_version(), body.soaked());
            let water = if soaked { body.water_mark() } else { 0 };
            let now = Told { body: id, pose: Some(body.pose()), mass: body.mass(), asleep: body.asleep(), hull, soaked, water };
            if self.told[place] != now {
                self.told[place] = now;
                Moved { body: id, pose: body.pose(), velocity: body.velocity, spin: body.spin, mass: body.mass(), center: body.center(), asleep: body.asleep(), hull, soaked }.write(out);
                count += 1;
                if soaked {
                    for (room, view) in body.rooms().enumerate() {
                        if let Some(surface) = view.surface {
                            filled.push(Filled { body: id, room: room as u32, kind: view.kind, water: view.water, surface });
                        }
                    }
                }
            }
        }
        out[start..start + 4].copy_from_slice(&count.to_le_bytes());
        (filled.len() as u32).write(out);
        filled.iter().for_each(|f| f.write(out));

        (self.world.hits().len() as u32).write(out);
        for hit in self.world.hits() {
            Struck {
                a: hit.a,
                b: hit.b.unwrap_or(0),
                block_a: hit.block_a,
                block_b: hit.block_b,
                point: hit.point,
                normal: hit.normal,
                impulse: hit.impulse,
                speed: hit.speed,
                energy: hit.energy,
            }
            .write(out);
        }
        (self.world.smashed().len() as u32).write(out);
        for s in self.world.smashed() {
            Smashed { body: s.body.unwrap_or(0), block: s.block, by: s.by.unwrap_or(0), speed: s.speed }.write(out);
        }
        (self.world.cracked().len() as u32).write(out);
        for c in self.world.cracked() {
            Cracked { body: c.body.unwrap_or(0), block: c.block, part: c.part }.write(out);
        }
        (self.world.loose().iter().map(|(_, pieces)| pieces.len() as u32).sum::<u32>()).write(out);
        for (id, pieces) in self.world.loose() {
            for piece in pieces {
                Loose { body: *id, count: piece.count, parts: piece.cells.len() as u32 }.write(out);
                for (at, rows) in &piece.cells {
                    at.write(out);
                    rows.iter().for_each(|bits| bits.write(out));
                }
            }
        }
        (self.world.broken().len() as u32).write(out);
        for (id, joint) in self.world.broken() {
            Snapped { joint: *id, force: joint.force, torque: joint.torque }.write(out);
        }
        let beings: Vec<(Id, &Body)> = self.world.bodies().filter(|(_, body)| body.is_being() && !body.asleep()).collect();
        let feels = |body: &Body| body.being.load.iter().any(|c| c.abs() >= 1.0) || body.being.bruise >= 1.0;
        let pressed: Vec<_> = beings.iter().filter(|(id, body)| feels(body) || self.pressed.contains_key(id)).collect();
        (pressed.len() as u32).write(out);
        for (id, body) in pressed {
            let Being { load, strayed, bruise, by, .. } = body.being;
            Pressed { body: *id, load, strayed, flung: body.flung(), bruise, by: by.unwrap_or(0) }.write(out);
            if feels(body) {
                self.pressed.insert(*id, ());
            } else {
                self.pressed.remove(id);
            }
        }
        let world = &self.world;
        self.pressed.retain(|id, _| world.body(*id).is_some());

        self.strung.retain(|id, _| world.cord(*id).is_some());
        let mut news = Vec::new();
        for &id in world.strung() {
            let Some(cord) = world.cord(id) else { continue };
            let now = Path::of(cord);
            if !self.strung.get(&id).is_some_and(|told| told.like(&now)) {
                self.strung.insert(id, now);
                news.push((id, cord));
            }
        }
        (news.len() as u32).write(out);
        for (id, cord) in news {
            Strung { cord: id, length: cord.length, rest: cord.rest, tension: cord.tension, strain: cord.strain, bends: cord.bends().len() as u32 }.write(out);
            cord.bends().iter().for_each(|bend| shown(bend).write(out));
        }
        (self.world.snapped().len() as u32).write(out);
        self.world.snapped().iter().for_each(|(id, cord)| Parted { cord: *id, strain: cord.strain }.write(out));

        self.tell_work(out);

        (self.world.wanted().count() as u32).write(out);
        self.world.wanted().for_each(|at| at.write(out));
        (self.forgotten.len() as u32).write(out);
        self.forgotten.drain(..).for_each(|at| at.write(out));
        self.tell_troubles(out);
    }

    /// Какие устройства стали работать иначе. У спящего тела всё идёт, как шло.
    fn tell_work(&mut self, out: &mut Vec<u8>) {
        let world = &self.world;
        self.working.retain(|id, _| world.devices(*id).next().is_some());
        let mut news = Vec::new();
        for (id, body) in world.bodies() {
            if world.devices(id).next().is_none() || body.asleep() && self.working.contains_key(&id) {
                continue;
            }
            let told = self.working.entry(id).or_default();
            let mut before = std::mem::take(told).into_iter().peekable();
            for fitted in world.devices(id) {
                let place = (fitted.cell, fitted.slot);
                while before.next_if(|(at, _)| *at < place).is_some() {}
                let was = before.next_if(|(at, _)| *at == place).map_or(0.0, |(_, force)| force);
                let now = worked(was, fitted.mean, fitted.most());
                told.push((place, now));
                if now != was {
                    news.push(Worked { body: id, cell: fitted.cell, slot: fitted.slot, force: now });
                }
            }
        }
        (news.len() as u32).write(out);
        news.iter().for_each(|one| one.write(out));
    }

    /// Отпечаток поз и скоростей: по нему запись сверяется с повтором.
    pub fn print(&self) -> u64 {
        let mut hash = 0xCBF2_9CE4_8422_2325u64;
        let mut eat = |value: u64| hash = (hash ^ value).wrapping_mul(0x100_0000_01B3).rotate_left(29);
        for (id, body) in self.world.bodies() {
            let pose = body.pose();
            eat(id);
            pose.at.iter().for_each(|c| eat(*c as u64));
            [pose.rot.x, pose.rot.y, pose.rot.z, pose.rot.w].iter().for_each(|c| eat(*c as u64));
            body.velocity.iter().chain(&body.spin).for_each(|c| eat(c.to_bits() as u64));
        }
        hash
    }

    pub fn ask(&mut self, question: &[u8], out: &mut Vec<u8>) -> Result<(), Broken> {
        let mut from = Reader::new(question);
        let (code, body) = from.message()?;
        let asked = Question::read(code, body)?;
        if !from.is_empty() {
            return Err(Broken);
        }
        match asked {
            Question::Walk { who, motion, base, boxes, through } => {
                let walk = self.world.walk(&walker(&who), motion, &walk::Around { base, boxes: &boxes, through: &through });
                tell_walk(&walk, out);
            }
            Question::Carry { who, drift, base, boxes } => {
                let walk = self.world.carry(&walker(&who), drift, &walk::Around { base, boxes: &boxes, through: &[] });
                tell_walk(&walk, out);
            }
            Question::Near { low, high } => {
                let found = self.world.bodies_in(&[low, high]);
                (found.len() as u32).write(out);
                found.iter().for_each(|id| id.write(out));
            }
            Question::Body { body } => {
                let found = self.world.body(body);
                found.is_some().write(out);
                if let Some(b) = found {
                    BodyView {
                        pose: b.pose(),
                        velocity: b.velocity,
                        spin: b.spin,
                        mass: b.mass(),
                        center: b.center(),
                        free: b.is_free(),
                        asleep: b.asleep(),
                    }
                    .write(out);
                }
            }
            Question::Rooms { body, cells } => {
                if let Some(recorder) = &mut self.recorder {
                    recorder.asked(question);
                }
                let rooms = self.world.rooms(body);
                (rooms.len() as u32).write(out);
                for room in rooms {
                    RoomView { volume: room.volume, kind: room.kind, water: room.water, surface: room.surface.unwrap_or(0), leaky: room.leaky }.write(out);
                }
                if cells {
                    let hull = self.world.body(body).and_then(|b| b.hull());
                    let start = out.len();
                    let mut count = 0u32;
                    count.write(out);
                    for section in hull.iter().flat_map(|h| &h.sections) {
                        let mut walls = section.bulk;
                        section.dry.iter().for_each(|d| walls[d.row as usize] &= !d.bits);
                        let rows = section.dry.len() + walls.iter().filter(|&&bits| bits != 0).count();
                        if rows == 0 {
                            continue;
                        }
                        count += 1;
                        section.at.write(out);
                        (rows as u32).write(out);
                        for dry in &section.dry {
                            dry.row.write(out);
                            dry.bits.write(out);
                            dry.room.write(out);
                        }
                        for (row, bits) in walls.iter().enumerate().filter(|(_, bits)| **bits != 0) {
                            (row as u8).write(out);
                            bits.write(out);
                            u32::MAX.write(out);
                        }
                    }
                    out[start..start + 4].copy_from_slice(&count.to_le_bytes());
                }
            }
            Question::Fits { low, high } => self.world.fits(low, high).write(out),
            Question::Yields { body, at, along } => self.world.yields(body, at, along).write(out),
            Question::Troubles {} => self.tell_troubles(out),
            Question::Joint { joint } => {
                let place = self.world.joint_place(joint);
                let found = place.zip(self.world.joint(joint));
                found.is_some().write(out);
                if let Some((p, j)) = found {
                    JointView { shift: [p[0], p[1], p[2]], swing: [p[3], p[4], p[5]], force: j.force, torque: j.torque }.write(out);
                }
            }
        }
        Ok(())
    }
}

fn walker(who: &Walker) -> walk::Walker {
    let f = &who.footing;
    let footing = (f.on != 0).then_some(walk::Footing { body: (f.on == 2).then_some(f.body), block: f.block, normal: f.normal, local: f.local });
    let spine = (who.spine.body != 0).then_some(walk::Spine { body: who.spine.body, side: who.spine.side % 6 });
    walk::Walker { feet: who.feet, width: who.width.clamp(0.0, 64.0), height: who.height.clamp(0.0, 64.0), step: who.step.clamp(0.0, 64.0), footing, spine }
}

fn tell_walk(walk: &walk::Walk, out: &mut Vec<u8>) {
    let footing = match walk.footing {
        None => Footing { on: 0, body: 0, block: [0; 3], normal: [0.0; 3], local: [0; 3] },
        Some(f) => Footing { on: if f.body.is_some() { 2 } else { 1 }, body: f.body.unwrap_or(0), block: f.block, normal: f.normal, local: f.local },
    };
    let spine = walk.spine.map_or(Spine { body: 0, side: 0 }, |s| Spine { body: s.body, side: s.side });
    Tread { feet: walk.feet, footing, spine, drift: walk.drift, low: walk.need[0], high: walk.need[1] }.write(out);
    (walk.bumps.len() as u32).write(out);
    for bump in &walk.bumps {
        Bump { body: bump.body.unwrap_or(0), block: bump.block, normal: bump.normal, speed: bump.speed, yields: bump.yields }.write(out);
    }
}
