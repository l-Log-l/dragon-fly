//! Снимок мира целиком: для перезагрузки движка на ходу и для «чёрного ящика».
//!
//! Каждый тип говорит, из чего он состоит, один раз ([`Field::pass`]). Лента на записи забирает значения, на чтении
//! раскладывает их обратно, поэтому запись и чтение не могут разойтись. Перед каждым числом лежит метка его вида: снимок
//! другого устройства (поле прибавили, сменили тип) узнаётся сразу, а не превращается в мусор.
//!
//! Контракт: мир после снимка и мир, поднятый из снимка, дальше идут бит в бит одинаково (`tests/saving.rs`).

use crate::body::{Being, Body};
use crate::cord::{Cord, Hook, Reel};
use crate::device::{Belt, Fitted, Thrust, Wing};
use crate::helm::{Gyro, Helm};
use crate::group::{Ground, Lull, Material, Memory};
use crate::joint::{Axis, Drive, End, Joint};
use crate::medium::{Air, Liquid};
use crate::footing::{Footing, Props};
use crate::rubble::Heap;
use crate::slots::{Id, Slots};
use crate::smash::Wear;
use crate::taut::{Bend, Path, Rib};
use crate::world::{Settings, World};
use kernel::contact::Fence;
use kernel::fluid::Fluid;
use kernel::hull::{DryRow, Hull, HullSection, Opening, Part, Room, Slope, SIDES};
use kernel::mass::{Sums, Weights};
use kernel::pieces::Holes;
use kernel::rot::{Frame, Mat3, Pose, Quat};
use kernel::section::{Block, Blocks, Packed, Rows, Section, CELLS, ROWS};
use kernel::shape::Shape;
use kernel::volume::Volume;
use std::collections::BTreeMap;

/// С чего начинается снимок.
const HEAD: u64 = u64::from_le_bytes(*b"DFWORLD9");

/// Снимок не прочитан.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Torn {
    /// Это не снимок мира.
    Foreign,
    /// Байт номер `0` не тот, что ждали: снимок сделан движком с другим устройством мира или обрезан.
    Format(usize),
    /// Числа прочитаны, но такого мира быть не может.
    Impossible,
}

enum Way<'a> {
    Write(&'a mut Vec<u8>),
    Read { data: &'a [u8], at: usize, torn: Option<usize> },
}

pub struct Tape<'a>(Way<'a>);

impl<'a> Tape<'a> {
    pub fn writer(out: &'a mut Vec<u8>) -> Tape<'a> {
        Tape(Way::Write(out))
    }

    pub fn reader(data: &'a [u8]) -> Tape<'a> {
        Tape(Way::Read { data, at: 0, torn: None })
    }

    pub fn reads(&self) -> bool {
        matches!(self.0, Way::Read { .. })
    }

    /// Всё ли прочитано и ничего ли не осталось.
    pub fn finish(self) -> Result<(), Torn> {
        match self.0 {
            Way::Write(_) => Ok(()),
            Way::Read { torn: Some(at), .. } => Err(Torn::Format(at)),
            Way::Read { data, at, .. } if at != data.len() => Err(Torn::Format(at)),
            _ => Ok(()),
        }
    }

    /// Дальше читать нечего: всё остальное придёт нулями.
    pub fn tear(&mut self) {
        if let Way::Read { at, torn, .. } = &mut self.0 {
            torn.get_or_insert(*at);
        }
    }

    fn whole(&self) -> bool {
        !matches!(self.0, Way::Read { torn: Some(_), .. })
    }

    fn bytes(&mut self, bytes: &mut [u8]) {
        match &mut self.0 {
            Way::Write(out) => out.extend_from_slice(bytes),
            Way::Read { data, at, torn } => {
                let end = *at + bytes.len();
                if torn.is_none() && end <= data.len() {
                    bytes.copy_from_slice(&data[*at..end]);
                    *at = end;
                } else {
                    torn.get_or_insert(*at);
                    bytes.fill(0);
                }
            }
        }
    }

    fn tag(&mut self, tag: u8) {
        let mut found = [tag];
        self.bytes(&mut found);
        if found[0] != tag {
            self.tear();
        }
    }

    /// Длина списка, каждая запись которого занимает не меньше `least` байт.
    pub fn count(&mut self, now: usize, least: usize) -> usize {
        self.tag(b'#');
        let mut bytes = (now as u64).to_le_bytes();
        self.bytes(&mut bytes);
        let found = u64::from_le_bytes(bytes);
        if let Way::Read { data, at, torn } = &mut self.0 {
            if torn.is_some() || found > ((data.len() - *at) / least.max(1)) as u64 {
                torn.get_or_insert(*at);
                return 0;
            }
        }
        found as usize
    }

    pub fn pass<T: Field>(&mut self, value: &mut T) {
        value.pass(self);
    }

    /// Список, записи которого нельзя создать без их содержимого.
    pub fn list<T>(&mut self, list: &mut Vec<T>, blank: impl Fn() -> T, mut each: impl FnMut(&mut T, &mut Tape)) {
        let count = self.count(list.len(), 1);
        if self.reads() {
            list.clear();
            for _ in 0..count {
                if !self.whole() {
                    break;
                }
                let mut item = blank();
                each(&mut item, self);
                list.push(item);
            }
        } else {
            list.iter_mut().for_each(|item| each(item, self));
        }
    }
}

/// Значение, которое ложится на ленту.
pub trait Field {
    /// Метка числа. 0 — значение составное.
    const TAG: u8 = 0;

    fn pass(&mut self, tape: &mut Tape);

    /// То же без метки: в списке чисел она одна на всех.
    fn bare(&mut self, tape: &mut Tape) {
        self.pass(tape);
    }
}

macro_rules! numbers {
    ($($type:ty = $tag:literal),* $(,)?) => {$(
        impl Field for $type {
            const TAG: u8 = $tag;

            fn pass(&mut self, tape: &mut Tape) {
                tape.tag($tag);
                self.bare(tape);
            }

            fn bare(&mut self, tape: &mut Tape) {
                let mut bytes = self.to_le_bytes();
                tape.bytes(&mut bytes);
                *self = <$type>::from_le_bytes(bytes);
            }
        }
    )*};
}

numbers!(u8 = b'a', i8 = b'b', u16 = b'c', i16 = b'd', u32 = b'e', i32 = b'f', u64 = b'g', i64 = b'h', i128 = b'i', f32 = b'j');

/// Структура — это её поля по порядку.
#[macro_export]
macro_rules! fields {
    ($($type:ty { $($field:tt),* $(,)? })*) => {$(
        impl $crate::save::Field for $type {
            fn pass(&mut self, tape: &mut $crate::save::Tape) {
                $(tape.pass(&mut self.$field);)*
            }
        }
    )*};
}

fields! {
    Quat { x, y, z, w }
    Mat3 { m }
    Pose { at, rot }
    Frame { at, axes }
    Fluid { kind, amount, falling }
    Block { shape, material, fluid, solid, tight, sticky, binds }
    Sums { mass, first, second }
    Holes { cells, many }
    Part { cell, shape, open }
    Slope { cell, side, tilt }
    DryRow { row, bits, room }
    Opening { cell, side }
    Room { count, openings, leaky }
    HullSection { at, bulk, faces, parts, slopes, edges, dry }
    Hull { axis, sections, rooms, size }
    Material { friction, bounce, stick, strength }
    Liquid { density, drag, flow, calm }
    Air { density, drag, sea, thinning, wind }
    // потоки — дело машины, а не мира
    Settings { gravity, heights, laws, breaks, effort, naps }
    Wear { taken, strength, when, state }
    Heap { fresh, old, since }
    Fence { low, high }
    End { body, point, turn }
    Joint { a, b, axes, drives, collide, clear, strength, turns, pushes, time, place, force, torque }
    Props { hold, first, second }
    Footing { spare, middle, bends }
    Lull { rest, props }
    Memory { known, pushes, time, lull }
    Being { might, rides, from, way, turn, pull, load, strayed, bruise, by }
    Hook { body, point, cell }
    Reel { speed, most, range }
    Rib { block, shape, axis, out }
    Bend { body, rib, along }
    Path { bends, was, seen }
    Cord { hooks, rest, firmness, strength, reel, length, tension, strain, pull, calm, stray, path, touched }
    Thrust { at, way, twist, world, medium, curve, power, obeys }
    Wing { at, normal, area, aspect, tilt }
    Gyro { most, level, still }
    Helm { way, turn, up, pace }
    Fitted { cell, slot, device, force, asked, mean }
}

impl Field for bool {
    fn pass(&mut self, tape: &mut Tape) {
        let mut byte = *self as u8;
        tape.pass(&mut byte);
        if byte > 1 {
            tape.tear();
        }
        *self = byte == 1;
    }
}

impl Field for usize {
    fn pass(&mut self, tape: &mut Tape) {
        let mut wide = *self as u64;
        tape.pass(&mut wide);
        *self = wide as usize;
    }
}

impl<T: Field, const N: usize> Field for [T; N] {
    fn pass(&mut self, tape: &mut Tape) {
        if T::TAG != 0 {
            tape.tag(T::TAG ^ 0x20);
            self.iter_mut().for_each(|item| item.bare(tape));
        } else {
            self.iter_mut().for_each(|item| item.pass(tape));
        }
    }
}

impl<A: Field, B: Field> Field for (A, B) {
    fn pass(&mut self, tape: &mut Tape) {
        self.0.pass(tape);
        self.1.pass(tape);
    }
}

impl<T: Field + Blank> Field for Option<T> {
    fn pass(&mut self, tape: &mut Tape) {
        let mut some = self.is_some();
        tape.pass(&mut some);
        if tape.reads() {
            *self = some.then(T::blank);
        }
        if let Some(value) = self {
            value.pass(tape);
        }
    }
}

impl<T: Field> Field for Box<T> {
    fn pass(&mut self, tape: &mut Tape) {
        (**self).pass(tape);
    }
}

impl<T: Field + Blank> Field for Vec<T> {
    fn pass(&mut self, tape: &mut Tape) {
        if T::TAG != 0 {
            tape.tag(T::TAG ^ 0x20);
            let count = tape.count(self.len(), std::mem::size_of::<T>());
            if tape.reads() {
                self.clear();
                self.resize_with(count, T::blank);
            }
            self.iter_mut().for_each(|item| item.bare(tape));
        } else {
            tape.list(self, T::blank, |item, tape| item.pass(tape));
        }
    }
}

/// С чего начинать чтение: содержимое сразу перезапишется.
pub trait Blank {
    fn blank() -> Self;
}

macro_rules! blanks {
    ($($type:ty = $value:expr),* $(,)?) => {$(
        impl Blank for $type {
            fn blank() -> Self {
                $value
            }
        }
    )*};
}

blanks!(
    u8 = 0,
    u16 = 0,
    u32 = 0,
    u64 = 0,
    i64 = 0,
    f32 = 0.0,
    [f32; 2] = [0.0; 2],
    [f32; 3] = [0.0; 3],
    [i64; 3] = [0; 3],
    [[i64; 3]; 2] = [[0; 3]; 2],
    [i32; 3] = [0; 3],
    Box<Lull> = Box::default(),
    Wear = Wear::default(),
    Bend = Bend::default(),
    Frame = Frame::WORLD,
    Block = Block::default(),
    Sums = Sums::default(),
    Material = Material::default(),
    Liquid = Liquid::default(),
    Drive = Drive::Speed { speed: 0.0, most: 0.0 },
    Part = Part { cell: 0, shape: 0, open: 0 },
    Slope = Slope { cell: 0, side: 0, tilt: [0; 2] },
    DryRow = DryRow { row: 0, bits: 0, room: 0 },
    Opening = Opening { cell: [0; 3], side: 0 },
    Room = Room { count: 0, openings: Vec::new(), leaky: false },
    HullSection = HullSection { at: [0; 3], bulk: [0; ROWS], faces: [[0; ROWS]; SIDES], parts: Vec::new(), slopes: Vec::new(), edges: 0, dry: Vec::new() },
    Hull = Hull { axis: 0, sections: Vec::new(), rooms: Vec::new(), size: 0 },
);

impl<A: Blank, B: Blank> Blank for (A, B) {
    fn blank() -> Self {
        (A::blank(), B::blank())
    }
}

impl Field for Axis {
    fn pass(&mut self, tape: &mut Tape) {
        let (mut kind, mut ends) = match *self {
            Axis::Free => (0u8, [0.0; 2]),
            Axis::Locked => (1, [0.0; 2]),
            Axis::Range { low, high } => (2, [low, high]),
        };
        tape.pass(&mut kind);
        tape.pass(&mut ends);
        *self = match kind {
            0 => Axis::Free,
            1 => Axis::Locked,
            2 => Axis::Range { low: ends[0], high: ends[1] },
            _ => {
                tape.tear();
                Axis::Free
            }
        };
    }
}

impl Field for Drive {
    fn pass(&mut self, tape: &mut Tape) {
        let (mut kind, mut set) = match *self {
            Drive::Speed { speed, most } => (0u8, [speed, most, 0.0, 0.0]),
            Drive::Spring { to, stiffness, damping, most } => (1, [to, stiffness, damping, most]),
            Drive::Reach { to, speed, most } => (2, [to, speed, most, 0.0]),
            Drive::Swing { to, hertz, damping, most } => (3, [to, hertz, damping, most]),
        };
        tape.pass(&mut kind);
        tape.pass(&mut set);
        *self = match kind {
            0 => Drive::Speed { speed: set[0], most: set[1] },
            1 => Drive::Spring { to: set[0], stiffness: set[1], damping: set[2], most: set[3] },
            2 => Drive::Reach { to: set[0], speed: set[1], most: set[2] },
            3 => Drive::Swing { to: set[0], hertz: set[1], damping: set[2], most: set[3] },
            _ => {
                tape.tear();
                Drive::blank()
            }
        };
    }
}

impl Field for Blocks {
    fn pass(&mut self, tape: &mut Tape) {
        let mut states = self.states().to_vec();
        tape.pass(&mut states);
        // пустая форма и целый блок есть в любой таблице
        let mut lattices: Vec<([Vec<i16>; 3], Vec<u16>)> = self.shapes()[2..].iter().map(|s| ([0, 1, 2].map(|a| s.planes(a).to_vec()), s.rows().to_vec())).collect();
        let blank = || ([Vec::new(), Vec::new(), Vec::new()], Vec::new());
        tape.list(&mut lattices, blank, |lattice, tape| {
            for line in &mut lattice.0 {
                tape.list(line, || 0i16, |c, tape| tape.pass(c));
            }
            tape.pass(&mut lattice.1);
        });
        if !tape.reads() {
            return;
        }
        let mut table = Blocks::new();
        for (n, (planes, rows)) in lattices.into_iter().enumerate() {
            // форма должна получить свой прежний номер
            if Shape::again(planes, rows).map(|shape| table.add_shape(shape)) != Some(n as u16 + 2) {
                tape.tear();
                return;
            }
        }
        for (n, state) in states.into_iter().enumerate() {
            if !table.has_shape(state.shape) {
                tape.tear();
                return;
            }
            table.set_state(n as u32, state);
        }
        *self = table;
    }
}

impl Field for Weights {
    fn pass(&mut self, tape: &mut Tape) {
        let mut states = self.all().to_vec();
        tape.pass(&mut states);
        *self = Weights::from(states);
    }
}

/// Секции в том порядке, в каком они лежат: от него зависит порядок касаний.
pub(crate) fn pass_volume(volume: &mut Volume, tape: &mut Tape, table: &Blocks) {
    if !tape.reads() {
        tape.count(volume.len(), 1);
        for entry in volume.entries() {
            let mut at = entry.at;
            tape.pass(&mut at);
            let (mut bits, palette, words) = entry.section.states().parts();
            tape.pass(&mut bits);
            tape.pass(&mut palette.to_vec());
            tape.pass(&mut words.to_vec());
            tape.pass(&mut entry.section.placed().to_vec());
            let mut used = entry.used;
            tape.pass(&mut used);
        }
        return;
    }
    let count = tape.count(0, 1);
    *volume = Volume::new();
    for _ in 0..count {
        let (mut at, mut bits, mut palette, mut words, mut placed, mut used) = ([0i32; 3], 0u32, Vec::<u32>::new(), Vec::<u64>::new(), Vec::<(u16, u16)>::new(), 0);
        tape.pass(&mut at);
        tape.pass(&mut bits);
        tape.pass(&mut palette);
        tape.pass(&mut words);
        tape.pass(&mut placed);
        tape.pass(&mut used);
        let sound = placed.iter().all(|p| (p.0 as usize) < CELLS && table.has_shape(p.1)) && placed.windows(2).all(|w| w[0].0 < w[1].0);
        match Packed::new(bits, palette, words) {
            Ok(states) if tape.whole() && sound && volume.find(at).is_none() => {
                volume.put(at, Section::new(states, placed, table), table);
                volume.stamp(volume.len() - 1, used);
            }
            _ => {
                tape.tear();
                return;
            }
        }
    }
}

impl<T> Slots<T> {
    pub(crate) fn pass(&mut self, tape: &mut Tape, blank: impl Fn() -> T, mut each: impl FnMut(&mut T, &mut Tape)) {
        tape.list(&mut self.items, || (0, None), |(generation, item), tape| {
            tape.pass(generation);
            let mut some = item.is_some();
            tape.pass(&mut some);
            if tape.reads() {
                *item = some.then(&blank);
            }
            if let Some(item) = item {
                each(item, tape);
            }
        });
        tape.pass(&mut self.free);
    }
}

impl World {
    /// Снимок всего: блоки, рельеф, тела, шарниры, память касаний, вода. Живой мир после него идёт ровно так же, как поднятый
    /// из снимка. Результаты последнего тика в снимок не входят.
    pub fn save(&mut self) -> Vec<u8> {
        let mut out = HEAD.to_le_bytes().to_vec();
        self.pass(&mut Tape::writer(&mut out));
        out
    }

    /// Поднимает мир из снимка. `threads` — как в [`Settings`].
    pub fn load(data: &[u8], threads: usize) -> Result<World, Torn> {
        World::load_with(data, Settings { threads, ..Settings::default() })
    }

    /// То же, но из настроек берётся всё, что зависит от машины: сколько потоков и с чего они начинают. Остальное скажет снимок.
    pub fn load_with(data: &[u8], settings: Settings) -> Result<World, Torn> {
        let data = data.strip_prefix(&HEAD.to_le_bytes()).ok_or(Torn::Foreign)?;
        let mut world = World::new(settings);
        let mut tape = Tape::reader(data);
        world.pass(&mut tape);
        tape.finish()?;
        world.weigh_strength();
        if !world.sound() {
            return Err(Torn::Impossible);
        }
        Ok(world)
    }
}

pub(crate) struct Whole<'a> {
    pub settings: &'a mut Settings,
    pub ground: &'a mut Ground,
    pub bodies: &'a mut Slots<Body>,
    pub joints: &'a mut Slots<Joint>,
    pub cords: &'a mut Slots<Cord>,
    pub memory: &'a mut BTreeMap<(Id, Id), Memory>,
    pub next_bed: &'a mut u32,
    pub clock: &'a mut u32,
}

impl Whole<'_> {
    pub fn pass(self, tape: &mut Tape) {
        tape.pass(self.settings);
        let ground = self.ground;
        tape.pass(&mut ground.blocks);
        tape.pass(&mut ground.materials);
        tape.pass(&mut ground.media.liquids);
        tape.pass(&mut ground.media.air);
        tape.pass(&mut ground.gravity);
        tape.pass(&mut ground.effort);
        tape.pass(&mut ground.laws);
        tape.pass(&mut ground.breaks);
        (ground.heights, ground.small) = (self.settings.heights, self.settings.small());
        tape.pass(&mut ground.fences);
        let mut wear: Vec<((Id, [i32; 3]), Wear)> = std::mem::take(&mut ground.wear).into_iter().collect();
        tape.pass(&mut wear);
        ground.wear = wear.into_iter().collect();
        let mut rubble: Vec<((Id, [i32; 3]), Heap)> = std::mem::take(&mut ground.rubble.0).into_iter().collect();
        tape.list(&mut rubble, || ((0, [0; 3]), Heap::default()), |one, tape| tape.pass(one));
        ground.rubble.0 = rubble.into_iter().collect();
        let mut spared: Vec<((Id, [i32; 3]), Rows)> = std::mem::take(&mut ground.spared).into_iter().collect();
        tape.list(&mut spared, || ((0, [0; 3]), [0; ROWS]), |one, tape| tape.pass(one));
        ground.spared = spared.into_iter().collect();
        let mut belts: Vec<([i32; 3], Belt)> = std::mem::take(&mut ground.belts).into_iter().collect();
        tape.list(&mut belts, || ([0; 3], Belt::default()), |(at, belt), tape| {
            tape.pass(at);
            tape.pass(belt);
        });
        ground.belts = belts.into_iter().collect();
        pass_volume(&mut ground.terrain, tape, &ground.blocks);
        tape.pass(&mut ground.weights);
        let origin = Pose { at: [0; 3], rot: Quat::IDENTITY };
        self.bodies.pass(tape, || Body::new(crate::body::Kind::Free, origin), |body, tape| body.pass(tape, &ground.blocks));
        let nowhere = End { body: None, point: [0; 3], turn: Quat::IDENTITY };
        self.joints.pass(tape, || Joint::weld(nowhere, nowhere), |joint, tape| tape.pass(joint));
        let loose = Hook { body: None, point: [0; 3], cell: None };
        self.cords.pass(tape, || Cord::new([loose; 2], 0.0), |cord, tape| tape.pass(cord));
        let mut memory: Vec<((Id, Id), Memory)> = std::mem::take(self.memory).into_iter().collect();
        tape.list(&mut memory, || ((0, 0), Memory::default()), |pair, tape| tape.pass(pair));
        *self.memory = memory.into_iter().collect();
        tape.pass(self.next_bed);
        tape.pass(self.clock);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[derive(Default, PartialEq, Debug, Clone)]
    struct Sample {
        a: u32,
        b: Vec<u64>,
        c: Option<(u16, f32)>,
        d: [i64; 3],
    }

    fields!(Sample { a, b, c, d });

    fn read(data: &[u8]) -> Result<Sample, Torn> {
        let mut out = Sample::default();
        let mut tape = Tape::reader(data);
        tape.pass(&mut out);
        tape.finish().map(|_| out)
    }

    /// Числа прочитались, но так не бывает: повёрнутое не на единичный кватернион, поза за краем мира, растянутая система
    /// координат, масса дальше собственной секции. Ядро верит входу на слово, поэтому такой снимок отвергается целиком.
    #[test]
    fn an_impossible_world_is_refused() {
        use kernel::fixed::{from_block, FAR};
        type Spoil = fn(&mut Body);
        let spoils: [(&str, Spoil); 9] = [
            ("ничего", |_| {}),
            ("поворот", |b| b.rot.w /= 2),
            ("поворот чуть длиннее", |b| b.rot.w += 1 << 8),
            ("место", |b| b.at[0] = from_block(FAR)),
            ("прошлое место", |b| b.tick_center[2] = i64::MIN),
            ("прошлая поза", |b| b.before.at[1] = i64::MAX),
            ("растянутые оси", |b| b.tick.axes.m[0][0] += 1 << 20),
            ("скорость", |b| b.velocity[1] = f32::INFINITY),
            ("масса", |b| b.weigh([5000, 0, 0], Some(Sums { mass: 1, first: [0; 3], second: [1; 6] }))),
        ];
        for (name, spoil) in spoils {
            let mut w = World::new(Settings::default());
            let id = w.add_body(crate::body::Kind::Free, Pose { at: [from_block(3), 0, 0], rot: Quat::IDENTITY });
            spoil(w.body_mut(id).unwrap());
            let data = w.save();
            assert_eq!(World::load(&data, 1).err(), (name != "ничего").then_some(Torn::Impossible), "{name}");
        }
    }

    /// Что записано, то и прочитано, а любой обрезок и любая чужая метка — отказ, а не мусор и не паника.
    #[test]
    fn a_torn_tape_is_refused() {
        let first = Sample { a: 7, b: vec![1, u64::MAX, 3], c: Some((9, -0.0)), d: [-1, 0, i64::MIN] };
        let mut data = Vec::new();
        Tape::writer(&mut data).pass(&mut first.clone());
        assert_eq!(read(&data), Ok(first));
        for cut in 0..data.len() {
            assert!(read(&data[..cut]).is_err());
        }
        let mut longer = data.clone();
        longer.push(0);
        assert!(read(&longer).is_err());
        for i in 0..data.len() {
            for flip in [1u8, 0x20, 0x80] {
                let mut other = data.clone();
                other[i] ^= flip;
                let _ = read(&other);
            }
        }
        // другое устройство: поле стало короче
        #[derive(Default)]
        struct Narrow {
            a: u16,
            b: Vec<u64>,
        }
        fields!(Narrow { a, b });
        let mut narrow = Narrow::default();
        let mut tape = Tape::reader(&data);
        tape.pass(&mut narrow);
        assert_eq!(tape.finish(), Err(Torn::Format(1)));
    }
}
