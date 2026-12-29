//! Тело: секции блоков, масса и движение.

use crate::device::Fitted;
use crate::flood::Hold;
use crate::math::{blocks, blocks3, columns, fine, principal, tamed, turn_by, turned};
use crate::medium::{into, Around, Wake};
use crate::footing::{Footing, Push, STILL};
use crate::save::{pass_volume, Tape};
use crate::skin::Skin;
use crate::slots::Id;
use crate::spin::{midway, steady};
use kernel::fixed::{add, from_block, from_units, inside_world, sub, Point, FAR, UNITS};
use kernel::hull::Hull;
use kernel::mass::{section_offset, Sums, PER_KILOGRAM};
use kernel::pieces::Holes;
use kernel::rot::{Frame, Pose, Quat};
use kernel::section::{Blocks, Section, ROWS};
use kernel::volume::Volume;
use solver::problem::Inertia;
use solver::small::{add3, cross, dot3, length, scaled, sub3, V3};
use std::mem::take;

/// Быстрее этого, блоков/с, не движется ни одна точка тела. За тик это 40 блоков: столько пути мир и проверяет.
pub const FASTEST: f32 = 800.0;

/// Секций от нуля тела, не дальше.
pub const FARTHEST: u32 = 1 << 12;
/// Дальше центр масс не уходит: дальше кончаются сами координаты. Запас — на самое большое тело: и ноль его, и любой блок
/// остаются внутри мира ядра. До границы Minecraft отсюда ещё три миллиона блоков.
pub const EDGE: i64 = from_block(FAR - (1 << 19));

/// Кто двигает тело.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Kind {
    /// Силы и связи.
    Free,
    /// Игра: скорость задана, ничто её не меняет.
    Driven,
    /// Игра, но сила у неё не бесконечная, см. [`Being`].
    Being,
}

/// Существо или его часть: тело, которое ведёт игра. Держит его мотор: пока сил хватает, оно стоит как скала, а пересиленное уступает.
///
/// Поэтому ящик лежит у коровы на спине, а корабль её продавит. Мир для существа не препятствие: по земле и палубам его водит сама игра.
/// Поворот задаёт только она: что бы на него ни упало, оно не закрутится.
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Being {
    /// С какими силами оно может держаться, Н, по осям мира: наименьшие и наибольшие. Корова на лугу держит вверх сотню своих весов, вбок —
    /// только трением копыт, а вниз её тянет один вес.
    pub might: [V3; 2],
    /// На чём едет. Эта конструкция его не замечает: вес и шаги ей передаёт [`crate::World::tread`].
    pub rides: Option<Id>,
    /// Где оно в начале тика, с какой скоростью идёт его ноль и как оно поворачивается.
    pub(crate) from: Pose,
    pub(crate) way: V3,
    pub(crate) turn: V3,
    /// Сила мотора в последнем подшаге, Н.
    pub(crate) pull: V3,
    /// С какой силой на него давит мир: средняя за последний тик, Н.
    pub load: V3,
    /// На сколько его за этот тик сбили с пути, блоков.
    pub strayed: V3,
    /// Сколько энергии за этот тик приняло на себя его тело, Дж: удар и то, как его мяло, но не разгон.
    pub bruise: f32,
    /// Кто вложил больше всех.
    pub by: Option<Id>,
}

impl Default for Being {
    fn default() -> Self {
        let still = [0.0; 3];
        Being { might: [still; 2], rides: None, from: Pose { at: [0; 3], rot: Quat::IDENTITY }, way: still, turn: still, pull: still, load: still, strayed: still, bruise: 0.0, by: None }
    }
}

/// Сбили не дальше этого, блоков, — значит, мотор справился.
const HELD: f32 = 1.0 / 512.0;
/// Клетка существа. Таблица блоков о таком состоянии не знает: форма у него всегда своя.
pub(crate) const FLESH: u32 = u32::MAX;
/// Момент инерции существа.
const UPRIGHT: f32 = 1e12;

pub struct Body {
    pub kind: Kind,
    pub(crate) volume: Volume,
    /// Масса каждой секции от нуля тела.
    weights: Vec<([i32; 3], Sums)>,
    /// Масса, кг. Ноль — тело без веса, двигать его может только игра.
    mass: f32,
    /// Главные оси в осях тела и моменты вокруг них.
    pub(crate) principal: [V3; 3],
    pub(crate) moments: V3,
    /// Центр масс в координатах тела.
    pub(crate) center: Point,
    /// Коробка всех форм, в единицах формы от нуля тела.
    pub(crate) bounds: Option<[i32; 6]>,
    /// Дальше этого от центра масс у тела ничего нет, блоков.
    pub(crate) reach: f32,
    /// Блоки, вынутые с тех пор, как проверялось, одно ли это целое.
    pub(crate) holes: Holes,

    /// Центр масс в мире.
    pub(crate) at: Point,
    pub(crate) rot: Quat,
    pub velocity: V3,
    pub spin: V3,
    /// Поза при прошлом поиске касаний.
    pub(crate) before: Frame,
    /// Поза в начале последнего тика: от неё до нынешней едут те, кто стоит на теле.
    pub(crate) tick: Frame,
    /// Где тогда был центр масс.
    pub(crate) tick_center: Point,

    /// Сила и момент на весь ближайший тик.
    pub(crate) force: V3,
    pub(crate) torque: V3,
    /// Множитель тяготения.
    pub gravity: f32,
    /// Ветер там, где тело сейчас, сверх общего ветра мира, блоков/с, и ускорение, с которым его тянет поле, блоков/с²; всё — в осях мира.
    pub(crate) wind: V3,
    pub(crate) pull: V3,
    /// Стоит, где стоит, а скорость помнит: мир вокруг него сейчас никто не считает.
    pub held: bool,
    /// Удары не ломают ни его, ни то, во что оно упёрлось: его несут в руках.
    pub gentle: bool,
    pub being: Being,
    /// Чем движут его блоки: по порядку клеток и номеров.
    pub(crate) devices: Vec<Fitted>,

    /// Сколько ещё подшагов помнить, что при нём ломались блоки, см. [`crate::plow`].
    pub(crate) wrecks: u8,

    /// Вода и воздух вокруг.
    pub(crate) around: Around,

    /// Сила и момент, с которыми оно прожило последний тик. Уснувшее лежит под ними и дальше, см. [`Body::stirred`].
    pub(crate) load: Push,
    /// Сколько секунд тело почти не движется.
    pub(crate) quiet: f32,
    /// Его разбудил только толчок соседей, и с места оно ещё не сошло.
    pub(crate) startled: bool,
    /// Его разбудила сверка всей кучи: силы вокруг оно только уточняет, а не меняет.
    pub(crate) sworn: bool,
    /// 0 — не спит, а у спящих одинаков у тех, кто проснётся только вместе. Всё, что ниже, — о спящем, см. [`crate::rest`].
    pub(crate) bed: u32,
    /// На чём оно лежит.
    pub(crate) footing: Footing,
    /// Уснуло ли оно лёжа на твёрдом и само по себе, а не на плаву, на весу или вместе с теми, с кем связано.
    pub(crate) lies: bool,
    /// Импульс, который приняла за него опора.
    pub(crate) stir: Push,
    /// Насколько давление соседей, которые уснули позже или ушли, не то, с каким засыпало оно.
    pub(crate) skew: Push,
    /// То же о тех, кто рядом не спит: в среднем за последний тик.
    pub(crate) heft: Push,
    /// Сколько секунд оно терпит то, о чём не знают те, на ком оно лежит. 0 — такого нет.
    pub(crate) owes: f32,
    /// Игра сменила ему блоки или переставила его: кто на нём спит, тем пора проверить опору.
    pub(crate) touched: bool,
}

/// Тело в `f32` на время подшага: всё от его центра масс.
#[derive(Clone, Copy)]
pub(crate) struct Swift {
    /// То, с чем работает решатель: к моментам может быть добавлен отклик нагруженных шарниров.
    pub inertia: Inertia,
    /// Главные оси самого тела.
    pub axes: [V3; 3],
}

impl Body {
    /// `pose` — где в мире ноль тела.
    pub fn new(kind: Kind, pose: Pose) -> Body {
        Body {
            kind,
            volume: Volume::new(),
            weights: Vec::new(),
            mass: 0.0,
            principal: [[1.0, 0.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0]],
            moments: [0.0; 3],
            center: [0; 3],
            bounds: None,
            reach: 0.0,
            holes: Holes::default(),
            at: pose.at,
            rot: pose.rot,
            velocity: [0.0; 3],
            spin: [0.0; 3],
            before: pose.frame(),
            tick: pose.frame(),
            tick_center: pose.at,
            force: [0.0; 3],
            torque: [0.0; 3],
            // существо падает и взлетает само, его и удары ни одной стороны не ломают
            gravity: if kind == Kind::Being { 0.0 } else { 1.0 },
            wind: [0.0; 3],
            pull: [0.0; 3],
            held: false,
            gentle: kind == Kind::Being,
            being: Being { from: pose, ..Being::default() },
            devices: Vec::new(),
            wrecks: 0,
            around: Around::default(),
            load: STILL,
            quiet: 0.0,
            startled: false,
            bed: 0,
            footing: Footing::default(),
            lies: false,
            stir: STILL,
            skew: STILL,
            heft: STILL,
            owes: 0.0,
            sworn: false,
            touched: false,
        }
    }

    pub fn mass(&self) -> f32 {
        self.mass
    }

    pub fn center(&self) -> Point {
        self.center
    }

    /// Центр масс в мире.
    pub fn center_in_world(&self) -> Point {
        self.at
    }

    pub fn volume(&self) -> &Volume {
        &self.volume
    }

    pub fn asleep(&self) -> bool {
        self.bed != 0
    }

    /// Двигают ли тело силы: хотя бы пересилив мотор.
    pub fn is_free(&self) -> bool {
        self.kind != Kind::Driven && self.mass > 0.0
    }

    pub fn is_being(&self) -> bool {
        self.kind == Kind::Being
    }

    /// Не свободно, но едет: его ведёт игра.
    pub(crate) fn is_driven_on(&self) -> bool {
        !self.is_free() && (self.velocity != [0.0; 3] || self.spin != [0.0; 3])
    }

    /// Может ли оно сдвинуться в этом тике, если его никто не разбудит.
    pub(crate) fn goes(&self) -> bool {
        !self.asleep() && !self.held && (self.is_free() || self.is_driven_on())
    }

    /// Где в мире ноль тела.
    pub fn pose(&self) -> Pose {
        Pose { at: self.frame().at, rot: self.rot }
    }

    pub fn frame(&self) -> Frame {
        let axes = self.rot.matrix();
        Frame { at: sub(self.at, axes.apply(self.center)), axes }
    }

    /// С какой скоростью существо под конец тика сносит с его пути, блоков/с: этого толчка оно не удержало.
    pub fn flung(&self) -> V3 {
        if !self.is_being() {
            return [0.0; 3];
        }
        let arm = blocks3(sub(self.at, self.frame().at));
        sub3(&self.velocity, &add3(&self.being.way, &cross(&self.being.turn, &arm)))
    }

    /// Сдвигает тело из прежнего места в новое: всё, что на нём стоит, едет с ним. Так двигают копию конструкции у игрока.
    pub fn drive(&mut self, pose: Pose) {
        let from = (self.frame(), self.at);
        self.place(pose);
        (self.tick, self.tick_center) = from;
    }

    /// На сколько за последний тик сдвинулась точка тела, блоков.
    pub(crate) fn shift(&self, local: Point) -> V3 {
        blocks3(sub(self.frame().point(local), self.tick.point(local)))
    }

    pub(crate) fn begin_tick(&mut self) {
        if self.is_being() && !self.asleep() {
            let Being { from, way, turn, strayed, .. } = self.being;
            let arm = from.rot.matrix().apply(self.center);
            (self.rot, self.at, self.spin) = (from.rot, add(from.at, arm), turn);
            // упёрлось — разбег надо набирать заново, даром его не дают
            if length(&strayed) < HELD {
                self.velocity = add3(&way, &cross(&turn, &blocks3(arm)));
            }
        }
        (self.tick, self.tick_center) = (self.frame(), self.at);
        // скорости могли задать снаружи
        (self.velocity, self.spin) = self.tame(&self.velocity, &self.spin);
        for i in 0..3 {
            if self.at[i].abs() >= EDGE && (self.at[i] > 0) == (self.velocity[i] > 0.0) {
                self.velocity[i] = 0.0;
            }
        }
        let wake = &self.around.wake;
        let (velocity, spin) = self.tame(&wake.velocity, &wake.spin);
        (self.around.wake.velocity, self.around.wake.spin) = (velocity, spin);
        if self.held {
            // иначе силы копились бы, пока оно стоит
            self.force = [0.0; 3];
            self.torque = [0.0; 3];
            self.devices.iter_mut().for_each(Fitted::hush);
        }
    }

    /// Скорости, с которыми мир справится.
    pub(crate) fn tame(&self, velocity: &V3, spin: &V3) -> (V3, V3) {
        (tamed(velocity, FASTEST), tamed(spin, FASTEST / self.reach.max(1.0)))
    }

    /// Насколько точка тела поддаётся толчку вдоль `along`: скорость на единицу импульса.
    pub(crate) fn yields(&self, point: Point, along: &V3) -> f32 {
        let twist = cross(&blocks3(sub(point, self.at)), along);
        1.0 / self.mass + dot3(&twist, &self.spin_from(&self.principal_in_world(), &twist))
    }

    /// Ставит тело в другое место. Это не движение: пути между местами нет.
    pub fn place(&mut self, pose: Pose) {
        self.rot = pose.rot;
        self.at = add(pose.at, pose.rot.matrix().apply(self.center));
        self.before = self.frame();
        self.begin_tick();
        self.around.wake.known = false;
        self.touched = true;
    }

    /// Скорость точки мира, закреплённой на теле.
    pub fn velocity_at(&self, point: Point) -> V3 {
        add3(&self.velocity, &cross(&self.spin, &blocks3(sub(point, self.at))))
    }

    /// Какие скорости даёт телу импульс в точке мира.
    pub(crate) fn kick(&self, impulse: &V3, point: Point) -> (V3, V3) {
        self.answer(&[*impulse, cross(&blocks3(sub(point, self.at)), impulse)])
    }

    /// Какие скорости даёт телу импульс с таким моментом вокруг центра масс, а сила — какие ускорения.
    pub(crate) fn answer(&self, push: &Push) -> (V3, V3) {
        (scaled(&push[0], 1.0 / self.mass), self.spin_from(&self.principal_in_world(), &push[1]))
    }

    /// Быстрее чего ни одна точка тела с такими скоростями не движется.
    pub(crate) fn pace(&self, velocity: &V3, spin: &V3) -> f32 {
        length(velocity) + length(spin) * self.reach
    }

    /// Силы отработали своё: на следующий тик их зададут заново. Спящее помнит те, с которыми уснуло.
    pub(crate) fn relax(&mut self) {
        let load = [take(&mut self.force), take(&mut self.torque)];
        if !self.asleep() {
            self.load = load;
        }
    }

    /// Удар: импульс (кг·блок/с) в точке мира.
    pub fn strike(&mut self, impulse: V3, point: Point) {
        if self.is_free() {
            self.shove(&[impulse, cross(&blocks3(sub(point, self.at)), &impulse)]);
        }
    }

    /// То же, когда известен момент импульса вокруг центра масс.
    pub(crate) fn shove(&mut self, push: &Push) {
        let (velocity, spin) = self.answer(push);
        self.velocity = add3(&self.velocity, &velocity);
        self.spin = add3(&self.spin, &spin);
        // удар достался телу, а не воде: она примет свою долю в ближайшем подшаге
        let wake = &mut self.around.wake;
        wake.velocity = add3(&wake.velocity, &velocity);
        wake.spin = add3(&wake.spin, &spin);
    }

    /// Сила (Н) в точке мира на весь ближайший тик.
    pub fn push(&mut self, force: V3, point: Point) {
        self.force = add3(&self.force, &force);
        self.torque = add3(&self.torque, &cross(&blocks3(sub(point, self.at)), &force));
    }

    pub fn twist(&mut self, torque: V3) {
        self.torque = add3(&self.torque, &torque);
    }

    pub fn energy(&self) -> f64 {
        let axes = self.principal_in_world();
        let mut sum = 0.0;
        for k in 0..3 {
            let w = dot3(&axes[k], &self.spin) as f64;
            sum += self.moments[k] as f64 * w * w + self.mass as f64 * self.velocity[k] as f64 * self.velocity[k] as f64;
        }
        sum / 2.0
    }

    /// Импульс воды и воздуха, которые тело тащит за собой, и его момент вокруг центра масс.
    pub fn wake(&self) -> (V3, V3) {
        (self.around.wake.push, self.around.wake.twist)
    }

    /// Собственный момент импульса вокруг центра масс.
    pub fn angular_momentum(&self) -> V3 {
        let axes = self.principal_in_world();
        self.momentum_from(&axes, &self.spin)
    }

    /// Сменилась масса секции. `None` — секции больше нет.
    pub(crate) fn weigh(&mut self, at: [i32; 3], sums: Option<Sums>) {
        let moved = sums.map(|s| s.moved(section_offset(at)));
        match (self.weights.binary_search_by_key(&at, |w| w.0), moved) {
            (Ok(i), Some(sums)) => self.weights[i].1 = sums,
            (Ok(i), None) => drop(self.weights.remove(i)),
            (Err(i), Some(sums)) => self.weights.insert(i, (at, sums)),
            (Err(_), None) => {}
        }
    }

    /// Столько ли весит секция и сейчас.
    pub(crate) fn weighs(&self, at: [i32; 3], sums: Option<Sums>) -> bool {
        let was = self.weights.binary_search_by_key(&at, |w| w.0).ok().map(|i| self.weights[i].1);
        was == sums.map(|s| s.moved(section_offset(at)))
    }

    /// В секции `at` сменились блоки: запоминает, каких не стало.
    pub(crate) fn dig(&mut self, at: [i32; 3], now: Option<&Section>) {
        if let Some(old) = self.volume.get(at) {
            self.holes.add(old.lost(now).map(|c| [0, 1, 2].map(|i| at[i] * 16 + c[i])));
        }
    }

    /// Пересчитывает массу, центр и размеры после смены блоков. Блоки, которых не трогали, не сдвигаются и скорости не
    /// меняют: сдвигается только центр масс.
    pub(crate) fn settle(&mut self) {
        // вместе с блоком уходит и груз, который он держал
        self.strip();
        let frame = self.frame();
        let center = self.balance();
        let at = add(frame.at, frame.axes.apply(center));
        self.velocity = self.velocity_at(at);
        let moved = blocks3(sub(at, self.at));
        let wake = &mut self.around.wake;
        wake.twist = sub3(&wake.twist, &cross(&moved, &wake.push));
        wake.velocity = add3(&wake.velocity, &cross(&wake.spin, &moved));
        self.around.stale = true;
        self.tick_center = add(self.tick_center, sub(at, self.at));
        self.at = at;
        self.center = center;
        self.outline();
    }

    /// Масса, главные оси и моменты по суммам секций. Возвращает центр масс.
    fn balance(&mut self) -> Point {
        let mut sums = Sums::default();
        for (_, part) in &self.weights {
            sums.add(part);
        }
        for part in self.burden() {
            sums.add(&part);
        }
        match sums.body() {
            Some(body) => {
                self.mass = body.mass as f32 / PER_KILOGRAM as f32;
                let scale = 1.0 / (PER_KILOGRAM as f32 * (UNITS * UNITS) as f32);
                let (axes, moments) = principal(body.inertia.map(|c| c as f32 * scale));
                self.principal = axes;
                self.moments = if self.is_being() { [UPRIGHT; 3] } else { moments.map(|m| m.max(1e-6 * self.mass)) };
                body.center
            }
            None => {
                self.mass = 0.0;
                self.center
            }
        }
    }

    /// Коробка всех форм и расстояние до самой дальней.
    pub(crate) fn outline(&mut self) {
        let center = self.center;
        let mut bounds: Option<[i32; 6]> = None;
        for entry in self.volume.entries() {
            if let Some(part) = entry.bounds {
                let all = bounds.get_or_insert([i32::MAX, i32::MAX, i32::MAX, i32::MIN, i32::MIN, i32::MIN]);
                for i in 0..3 {
                    all[i] = all[i].min(entry.at[i] * 16 * UNITS + part[i]);
                    all[i + 3] = all[i + 3].max(entry.at[i] * 16 * UNITS + part[i + 3]);
                }
            }
        }
        self.bounds = bounds;
        self.reach = 0.0;
        if let Some(b) = bounds {
            let far = [0, 1, 2].map(|i| blocks((from_units(b[i]) - center[i]).abs().max((from_units(b[i + 3]) - center[i]).abs())));
            self.reach = dot3(&far, &far).sqrt();
        }
    }

    /// Тело на ленте снимка. То, что следует из блоков, не пишется, а считается заново.
    pub(crate) fn pass(&mut self, tape: &mut Tape, table: &Blocks) {
        const KINDS: [Kind; 3] = [Kind::Free, Kind::Driven, Kind::Being];
        let mut kind = KINDS.iter().position(|kind| *kind == self.kind).unwrap_or(0) as u8;
        tape.pass(&mut kind);
        self.kind = KINDS.get(kind as usize).copied().unwrap_or_else(|| {
            tape.tear();
            Kind::Driven
        });
        tape.pass(&mut self.being);
        tape.pass(&mut self.devices);
        pass_volume(&mut self.volume, tape, table);
        tape.list(&mut self.weights, || ([0; 3], Sums::default()), |part, tape| tape.pass(part));
        for point in [&mut self.center, &mut self.at, &mut self.tick_center] {
            tape.pass(point);
        }
        tape.pass(&mut self.rot);
        tape.pass(&mut self.before);
        tape.pass(&mut self.tick);
        for vector in [&mut self.velocity, &mut self.spin, &mut self.force, &mut self.torque] {
            tape.pass(vector);
        }
        for push in [&mut self.load, &mut self.stir, &mut self.skew, &mut self.heft] {
            tape.pass(push);
        }
        for number in [&mut self.gravity, &mut self.quiet, &mut self.owes] {
            tape.pass(number);
        }
        tape.pass(&mut self.wind);
        tape.pass(&mut self.pull);
        tape.pass(&mut self.footing);
        tape.pass(&mut self.lies);
        tape.pass(&mut self.bed);
        tape.pass(&mut self.startled);
        tape.pass(&mut self.sworn);
        tape.pass(&mut self.touched);
        tape.pass(&mut self.held);
        tape.pass(&mut self.gentle);
        tape.pass(&mut self.wrecks);
        tape.pass(&mut self.holes);
        if tape.reads() {
            if self.weights_sound() {
                self.center = self.balance();
            }
            self.outline();
        }

        let around = &mut self.around;
        let Wake { known, push, twist, size, velocity, spin } = &mut around.wake;
        tape.pass(known);
        for vector in [push, twist, velocity, spin] {
            tape.pass(vector);
        }
        tape.pass(size);
        tape.pass(&mut around.stale);
        tape.pass(&mut around.version);
        tape.pass(&mut around.wet);
        tape.list(&mut around.memory, || ([0; 3], [0; ROWS]), |(at, rows), tape| {
            tape.pass(at);
            tape.pass(rows);
        });
        // корпус помнит пробитые отсеки, поэтому из одних блоков его не вывести
        let mut hull: Option<(Hull, Point)> = around.skin.as_ref().map(|s| (s.hull.clone(), s.center));
        tape.pass(&mut hull);
        let blank = Hold::default;
        tape.list(&mut around.cargo.holds, blank, |hold, tape| {
            tape.pass(&mut hold.kind);
            tape.pass(&mut hold.water);
            tape.pass(&mut hold.level);
        });
        tape.pass(&mut around.cargo.pouring);
        if tape.reads() {
            around.skin = hull.map(|(hull, center)| {
                let mut skin = Skin::new(hull, table, center);
                if around.cargo.holds.iter().any(|h| h.water > 0.0) {
                    skin.fill();
                }
                Box::new(skin)
            });
        }
        // посчитанное для прежней позы не хранится: и этот мир, и поднятый посчитают его заново
        around.forget();
    }

    /// Может ли такое тело быть. Для прочитанных со снимка.
    pub(crate) fn sound(&self) -> bool {
        let Being { might, from, way, turn, pull, load, strayed, .. } = &self.being;
        let numbers = [&self.velocity, &self.spin, &self.force, &self.torque, &self.wind, &self.pull, &self.around.wake.push, &self.around.wake.twist, way, turn, pull, load, strayed];
        let cabins = self.around.skin.as_ref().map_or(0, |s| s.cabins.len());
        numbers.into_iter().chain([&self.load, &self.stir, &self.skew, &self.heft].into_iter().flatten()).all(|v| v.iter().all(|c| c.is_finite()))
            && self.footing.sound()
            && self.devices.windows(2).all(|pair| (pair[0].cell, pair[0].slot) < (pair[1].cell, pair[1].slot))
            && self.owes >= 0.0
            && (0..3).all(|k| might[0][k].is_finite() && might[1][k].is_finite() && might[0][k] <= 0.0 && might[1][k] >= 0.0)
            && inside_world(from.at)
            && from.rot.is_turn()
            && self.rot.is_turn()
            && self.being.bruise.is_finite()
            && [self.before, self.tick].iter().all(|f| inside_world(f.at) && f.axes.is_frame())
            && [self.at, self.tick_center].into_iter().all(inside_world)
            && self.weights_sound()
            && self.around.cargo.holds.iter().all(|h| h.water.is_finite())
            && self.around.memory.iter().all(|(at, _)| at.iter().all(|c| c.unsigned_abs() <= FARTHEST))
            && (self.around.cargo.holds.len() == cabins || self.around.skin.is_none())
    }

    /// Могли ли такие массы секций получиться из блоков, и бывают ли такие устройства: груз среди них — тоже масса.
    fn weights_sound(&self) -> bool {
        // секция — 2¹² единиц формы, и форма крайнего блока выходит за неё не больше чем на столько же
        self.weights.iter().all(|(at, sums)| at.iter().all(|c| c.unsigned_abs() <= FARTHEST) && sums.in_reach(1 << 13)) && self.devices.iter().all(Fitted::sound)
    }

    /// Коробка тела в мире. `None` — касаться нечем.
    pub(crate) fn space(&self) -> Option<[Point; 2]> {
        self.space_in(&self.frame())
    }

    /// Та же коробка, если бы тело стояло в позе `frame`.
    pub(crate) fn space_in(&self, frame: &Frame) -> Option<[Point; 2]> {
        let b = self.bounds?;
        let (mut low, mut high) = (frame.at, frame.at);
        for k in 0..3 {
            let mut edge = [[0i32; 3]; 2];
            edge[0][k] = b[k];
            edge[1][k] = b[k + 3];
            let ends = [frame.axes.apply_units(edge[0]), frame.axes.apply_units(edge[1])];
            for i in 0..3 {
                low[i] += ends[0][i].min(ends[1][i]);
                high[i] += ends[0][i].max(ends[1][i]);
            }
        }
        Some([low, high])
    }

    fn principal_in_world(&self) -> [V3; 3] {
        let axes = columns(&self.rot.matrix());
        [0, 1, 2].map(|k| turned(&axes, &self.principal[k]))
    }

    pub(crate) fn momentum_of(&self, spin: &V3) -> V3 {
        self.momentum_from(&self.principal_in_world(), spin)
    }

    fn momentum_from(&self, axes: &[V3; 3], spin: &V3) -> V3 {
        turned(axes, &[0, 1, 2].map(|k| dot3(&axes[k], spin) * self.moments[k]))
    }

    pub(crate) fn spin_from(&self, axes: &[V3; 3], momentum: &V3) -> V3 {
        turned(axes, &[0, 1, 2].map(|k| dot3(&axes[k], momentum) / self.moments[k]))
    }

    pub(crate) fn swift(&self) -> Swift {
        let axes = self.principal_in_world();
        let inertia = Inertia {
            mass: 1.0 / self.mass.max(f32::MIN_POSITIVE).sqrt(),
            spin: self.moments.map(|m| 1.0 / m.max(f32::MIN_POSITIVE).sqrt()),
            axes,
            medium: None,
        };
        Swift { inertia, axes }
    }

    /// Добавляет к моментам инерции отклик шарниров `bend`, кг·блок² (`xx, yy, zz, yz, zx, xy`).
    ///
    /// Шарнир тянет за точку тела. Тело повернулось — точка сместилась, и та же сила даёт уже другой момент. Звено натянутой
    /// цепи из-за этого колеблется как струна, и чем тяжелее груз, тем чаще. Если подшаг длиннее такого колебания, цепь
    /// раскачивается сама и рвётся. С добавкой `bend = K·t²` (K — жёсткость этого отклика) она устойчива при любом грузе. Для
    /// малых колебаний хватило бы и четверти, но на изломах цепи она уже на грани (`tests/joints.rs`). Медленные движения
    /// добавка почти не трогает: её доля — квадрат угла, на который колебание уходит за подшаг.
    pub(crate) fn stiffen(&self, swift: &mut Swift, bend: &[f32; 6]) {
        // отклик, который тело опрокидывает, а не возвращает, не нужен: он убавил бы инерцию
        let (axes, bend) = principal(*bend);
        let bend = bend.map(|b| b.max(0.0));
        let least = self.moments[0].min(self.moments[1]).min(self.moments[2]);
        if bend[0].max(bend[1]).max(bend[2]) < 1e-3 * least {
            return;
        }
        let mut whole = [0.0; 6];
        for k in 0..3 {
            for (m, u) in [(self.moments[k], &swift.axes[k]), (bend[k], &axes[k])] {
                for (i, (p, q)) in [(0, 0), (1, 1), (2, 2), (1, 2), (2, 0), (0, 1)].into_iter().enumerate() {
                    whole[i] += m * u[p] * u[q];
                }
            }
        }
        let (axes, moments) = principal(whole);
        swift.inertia.axes = axes;
        swift.inertia.spin = moments.map(|m| 1.0 / m.max(least).sqrt());
    }

    /// Скорости, какими они станут за `time` от одних сил.
    pub(crate) fn pushed(&self, gravity: f32, time: f32) -> (V3, V3) {
        let mut velocity = add3(&self.velocity, &scaled(&self.force, time / self.mass));
        velocity[1] -= gravity * self.gravity * time;
        velocity = add3(&velocity, &scaled(&self.pull, time));
        let axes = self.principal_in_world();
        self.tame(&velocity, &add3(&self.spin, &self.spin_from(&axes, &scaled(&self.torque, time))))
    }

    /// Насколько вращение само изменится к середине `time`: момент импульса стоит на месте, а тело под ним поворачивается ([`spin`](crate::spin)).
    pub(crate) fn drift(&self, spin: &V3, time: f32) -> V3 {
        let axes = self.principal_in_world();
        let own = into(&axes, spin);
        turned(&axes, &sub3(&steady(&self.moments, &own, time), &own))
    }

    /// Чем [`Body::drift`] точнее оценки по начальной скорости: поправка тому, кто считает её вместе с увлечённой водой.
    pub(crate) fn finer(&self, spin: &V3, time: f32) -> V3 {
        let axes = self.principal_in_world();
        let own = into(&axes, spin);
        turned(&axes, &sub3(&steady(&self.moments, &own, time), &midway(&self.moments, &own, time)))
    }

    /// Сдвигает тело за `time` со скоростями `velocity` и `spin`.
    pub(crate) fn travel(&mut self, velocity: &V3, spin: &V3, time: f32) {
        (self.at, self.rot) = self.moved(velocity, spin, time);
    }

    fn moved(&self, velocity: &V3, spin: &V3, time: f32) -> (Point, Quat) {
        let at = std::array::from_fn(|i| (self.at[i] + fine(velocity[i] * time)).clamp(-EDGE, EDGE));
        (at, if *spin == [0.0; 3] { self.rot } else { turn_by(&scaled(spin, time)).after(self.rot) })
    }

    /// Поза, в которую [`Body::travel`] его приведёт.
    pub(crate) fn ahead(&self, velocity: &V3, spin: &V3, time: f32) -> Frame {
        let (velocity, spin) = self.tame(velocity, spin);
        let (at, rot) = self.moved(&velocity, &spin, time);
        let axes = rot.matrix();
        Frame { at: sub(at, axes.apply(self.center)), axes }
    }

    /// Скорость вращения `spin`, найденная при повороте `old`, — для нынешнего поворота. Момент импульса при повороте
    /// сохраняется: отсюда и гироскоп, и кувыркание.
    pub(crate) fn carried(&self, old: &Swift, spin: &V3) -> V3 {
        let momentum = self.momentum_from(&old.axes, spin);
        self.spin_from(&self.principal_in_world(), &momentum)
    }
}
