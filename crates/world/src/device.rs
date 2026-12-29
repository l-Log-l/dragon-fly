//! Устройства: то, чем блок движет корабль, на котором стоит. Винт, шар, маховик, крыло. И груз, который он ему прибавляет: вода в баке.
//!
//! Игра говорит, что за вещь стоит в клетке, а тянет за неё движок, каждый подшаг и сам. Сила устройства лежит на линии `g = (d, r × d + k)`: доля
//! хода и доля вращения. Зависит она от скорости вдоль той же линии, `s = g·u`, и на отрезке своей кривой прямая: `F(s) = f − c·s`. Такая сила
//! входит в уравнение подшага ([`crate::medium`]) для скорости, которая из него и выйдет, а не для прошлой:
//!
//! ```text
//! (M + h·c·g·gᵀ)·u = M·u₀ + h·f·g
//! ```
//!
//! Поэтому сколь угодно крутая кривая корабль не раскачает. Отрезок берётся тот, на который попадёт найденная скорость.
//!
//! Но чем круче отрезок, тем тяжелее тело вдоль линии: для чужого толчка тормоз на сто килоньютонов стал бы скалой. Поэтому там, где добавка уже
//! заметна, устройство решается вместе с касаниями — строкой, которая держит скорость не сильнее, чем оно может. Такими же строками становится всё,
//! что слушается штурвала: см. [`crate::helm`].
//!
//! Живёт устройство, пока стоит его блок: сломался посреди тика — тут же и замолчало.
//!
//! [Груз](Ballast) не тянет и в уравнение подшага не входит: он складывается с блоками, когда считается масса тела.

use crate::body::Body;
use crate::group::{state_at, Ground};
use crate::helm::{Aim, Gyro, Helm, Strain};
use crate::math::{blocks, blocks3, columns, fine, turn_by, turned};
use crate::medium::{both, into, pressure, Media, Place, Sea};
use crate::save::{Blank, Field, Tape};
use crate::skin::Skin;
use kernel::fixed::{add, inside_world, sub, Point, UNITS, UNIT_SHIFT};
use kernel::mass::{Sums, PER_KILOGRAM};
use solver::small::{add3, cross, dot3, dot6, length, push6, push_outer, scaled, sub3, M6, V3, V6};

/// Точек в кривой, не больше.
pub const POINTS: usize = 16;
/// Ближе, чем на столько блоков/с, точки кривой друг к другу не стоят.
const CLOSE: f32 = 1e-3;
/// Сильнее этого, Н, устройств не бывает.
const STRONGEST: f32 = 1e12;
/// Дальше этого от своего блока, блоков, сила не прикладывается: и плечо, и сама точка.
const LONGEST: f32 = 4096.0;
/// Быстрее лента не бежит, блоков/с.
const FASTEST: f32 = 1000.0;
/// Тяжелее груза, кг, не бывает.
const HEAVIEST: f32 = 1e9;
/// Во столько раз крыло вправе утяжелить тело вдоль своей нормали: дальше точности `f32` на остальные стороны не хватило бы.
const STEEP: f32 = 1e3;
/// Кривые, которые вместе утяжеляют тело за подшаг больше чем на такую долю, решаются с касаниями. Положе — дешевле и так.
const SHARP: f32 = 0.25;
/// Сколько раз искать отрезки кривых: делением пополам и для шестнадцати точек хватает пяти.
const ROUNDS: usize = 8;
/// Дальше, радиан, руль не поворачивается: поток с него уже сорвался бы.
const MOST_TILT: f32 = 0.6;
/// От такого давления, Н на блок², парус уже надут.
const FILLED: f32 = 10.0;
/// В таком воздухе, кг в блоке, винт и шар тянут в полную силу: это воздух Верхнего мира у моря.
pub const NORMAL: f32 = 1.225;

/// Сила от скорости: ломаная через точки «скорость, сила», а за краями — как на краю.
#[derive(Clone, PartialEq, Debug)]
pub struct Curve(Vec<[f32; 2]>);

/// За что устройство держится.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default)]
pub enum Medium {
    /// Ни за что: ракета. Скорость — относительно мира.
    #[default]
    Any,
    /// За воздух: чем он реже, тем сила меньше, а скорость считается относительно ветра.
    Air,
    /// За жидкость: тянет та доля, что под поверхностью, а скорость считается относительно течения.
    Water,
}

/// Сила вдоль своей оси: двигатель, винт, шар. Или момент вокруг неё: маховик.
#[derive(Clone, PartialEq, Debug)]
pub struct Thrust {
    /// Где приложена, от нуля тела.
    pub at: Point,
    /// Куда толкает: единичный вектор, а ноль — только вращает.
    pub way: V3,
    /// Момент на единицу силы, блоков.
    pub twist: V3,
    /// Оси мира, а не тела: шар тянет вверх, как бы корабль ни накренился.
    pub world: bool,
    pub medium: Medium,
    /// Сила, Н, от скорости вдоль `way`, блоков/с. У маховика — момент от вращения.
    pub curve: Curve,
    /// Какую долю её взять. Меньше нуля — обратный ход: всё то же самое в другую сторону.
    pub power: f32,
    /// Слушается [штурвала](Helm): от какой доли до какой тот вправе просить. `power` тогда — на случай, если штурвала нет.
    pub obeys: Option<[f32; 2]>,
}

/// Пластина, на которую давит поток: крыло, парус, парашют, подводное крыло. Закон тот же, что у обшивки корабля.
#[derive(Clone, PartialEq, Debug)]
pub struct Wing {
    pub at: Point,
    /// Поперёк пластины, единичный. Какой стороной — всё равно.
    pub normal: V3,
    /// Блоков².
    pub area: f32,
    /// Удлинение: квадрат размаха на площадь. Чем крыло длиннее, тем больше держит под малым углом.
    pub aspect: f32,
    /// Руль: на столько радиан [штурвал](Helm) вправе повернуть её к потоку в ту и в другую сторону.
    pub tilt: f32,
}

/// Груз сверх веса самих блоков: вода в баке, лопасти на подшипнике. Это коробка, набитая ровно, со сторонами вдоль осей тела.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default)]
pub struct Ballast {
    /// Середина, в единицах формы от нуля тела: дальше эти числа только складываются, и сняли груз — масса та же до бита.
    at: [i32; 3],
    /// Стороны, в единицах формы. Чем они длиннее, тем труднее груз повернуть; ноль — вся масса в одной точке.
    size: [i32; 3],
    /// В 1/4096 кг.
    mass: i64,
}

/// Бегущая поверхность: лента, гусеница, каток. Блок стоит, а грань его едет, и всё, что к ней прижато, трение тянет за ней — а блок, значит, в
/// другую сторону. Она есть и у рельефа: см. [`crate::World::belt`].
#[derive(Clone, Copy, PartialEq, Debug, Default)]
pub struct Belt {
    /// Скорость всех граней разом, блоков/с, в осях тела.
    pub slide: V3,
    /// Лента, которая огибает блок: у грани, что смотрит вдоль `n`, скорость `turn × n`. Верх едет вперёд, а низ — назад.
    pub turn: V3,
    /// Трение вместо того, что у материала; меньше нуля — как у материала.
    pub friction: f32,
}

#[derive(Clone, PartialEq, Debug)]
pub enum Device {
    Thrust(Thrust),
    Wing(Wing),
    Gyro(Gyro),
    Helm(Helm),
    Ballast(Ballast),
    Belt(Belt),
}

/// Устройство на своём месте.
#[derive(Clone, PartialEq, Debug)]
pub struct Fitted {
    pub cell: [i32; 3],
    /// Которое это устройство у своего блока.
    pub slot: u8,
    pub device: Device,
    /// Сила в последнем подшаге, Н: у тяги вдоль `way`, у крыла вдоль нормали.
    pub(crate) force: f32,
    /// Та её часть, с которой решатель начнёт в следующий раз: у тормозов.
    pub(crate) asked: f32,
    /// Сила в среднем за последний тик, Н. У гироскопа — его доля момента, Н·м.
    pub mean: f32,
}

impl Curve {
    pub fn flat(force: f32) -> Curve {
        Curve(vec![[0.0, force]])
    }

    /// Скорости обязаны расти. `None` — такой кривой не бывает.
    pub fn new(points: &[[f32; 2]]) -> Option<Curve> {
        let curve = Curve(points.to_vec());
        curve.sound().then_some(curve)
    }

    pub fn points(&self) -> &[[f32; 2]] {
        &self.0
    }

    fn sound(&self) -> bool {
        // сравнение с «не числом» всегда ложно
        (1..=POINTS).contains(&self.0.len())
            && self.0.iter().all(|p| p[0].abs() <= 1e6 && p[1].abs() <= STRONGEST)
            && self.0.windows(2).all(|pair| pair[1][0] - pair[0][0] >= CLOSE)
    }

    /// Самая большая сила, куда бы она ни была направлена.
    fn most(&self) -> f32 {
        self.0.iter().fold(0.0, |most, p| most.max(p[1].abs()))
    }

    /// Насколько быстро сила убывает на самом крутом отрезке, кг/с.
    fn steepest(&self) -> f32 {
        self.falls().fold(0.0, |most, [from, to]| most.max((from[1] - to[1]) / (to[0] - from[0])))
    }

    /// Отрезки, на которых сила убывает.
    fn falls(&self) -> impl DoubleEndedIterator<Item = [[f32; 2]; 2]> + '_ {
        self.0.windows(2).map(|pair| [pair[0], pair[1]]).filter(|[from, to]| to[1] < from[1])
    }

    /// Сила в конце подшага, если в его начале скорость — `now`, а каждый ньютон прибавит к ней `gain`.
    fn reach(&self, now: f32, gain: f32) -> f32 {
        let from = |p: &[f32; 2]| p[0] - gain * p[1];
        let place = self.0.partition_point(|p| from(p) <= now);
        if place == 0 || place == self.0.len() {
            return self.0[place.saturating_sub(1)][1];
        }
        let (one, two) = (&self.0[place - 1], &self.0[place]);
        one[1] + (two[1] - one[1]) * (now - from(one)) / (from(two) - from(one))
    }

    /// Отрезок, на который попадает скорость: нулевой — до первой точки, последний — после всех.
    fn piece(&self, speed: f32) -> usize {
        self.0.partition_point(|p| p[0] <= speed)
    }

    /// Прямая этого отрезка: сила при нулевой скорости и насколько она убывает с каждым блоком/с.
    ///
    /// Растущая сила раскачивала бы сама себя, будь она посчитана для конца подшага, поэтому берётся для начала: там скорость `now`.
    fn line(&self, piece: usize, now: f32) -> [f32; 2] {
        let points = &self.0;
        if piece == 0 || piece == points.len() {
            return [points[piece.saturating_sub(1)][1], 0.0];
        }
        let ([from, first], [to, last]) = (points[piece - 1], points[piece]);
        let fall = (first - last) / (to - from);
        if fall <= 0.0 {
            return [first - fall * (now.clamp(from, to) - from), 0.0];
        }
        [first + fall * from, fall]
    }
}

impl Default for Thrust {
    fn default() -> Self {
        Thrust { at: [0; 3], way: [0.0; 3], twist: [0.0; 3], world: false, medium: Medium::Any, curve: Curve::flat(0.0), power: 1.0, obeys: None }
    }
}

impl Default for Wing {
    fn default() -> Self {
        Wing { at: [0; 3], normal: [0.0, 1.0, 0.0], area: 1.0, aspect: 1.0, tilt: 0.0 }
    }
}

impl From<Thrust> for Device {
    fn from(thrust: Thrust) -> Self {
        Device::Thrust(thrust)
    }
}

impl From<Wing> for Device {
    fn from(wing: Wing) -> Self {
        Device::Wing(wing)
    }
}

impl From<Gyro> for Device {
    fn from(gyro: Gyro) -> Self {
        Device::Gyro(gyro)
    }
}

impl From<Helm> for Device {
    fn from(helm: Helm) -> Self {
        Device::Helm(helm)
    }
}

impl From<Ballast> for Device {
    fn from(ballast: Ballast) -> Self {
        Device::Ballast(ballast)
    }
}

impl From<Belt> for Device {
    fn from(belt: Belt) -> Self {
        Device::Belt(belt)
    }
}

impl Belt {
    pub(crate) fn sound(&self) -> bool {
        [&self.slide, &self.turn].iter().all(|way| length(way) <= FASTEST) && (-1.0..=100.0).contains(&self.friction)
    }

    /// Скорость грани, которая смотрит вдоль `normal`; всё — в одних осях. Вдоль самой нормали грань не едет.
    pub(crate) fn at(&self, normal: &V3) -> V3 {
        let speed = add3(&self.slide, &cross(&self.turn, normal));
        sub3(&speed, &scaled(normal, dot3(normal, &speed)))
    }
}

impl Ballast {
    /// `at` — середина от нуля тела, `size` — стороны, блоков. `None` — такого груза не бывает.
    pub fn new(at: Point, size: V3, kilograms: f32) -> Option<Ballast> {
        // сравнение с «не числом» всегда ложно
        if !inside_world(at) || !size.iter().all(|side| (0.0..=LONGEST).contains(side)) || !(0.0..=HEAVIEST).contains(&kilograms) {
            return None;
        }
        Some(Ballast {
            at: at.map(|c| ((c + (1 << (UNIT_SHIFT - 1))) >> UNIT_SHIFT) as i32),
            size: size.map(|side| (side * UNITS as f32).round() as i32),
            mass: (kilograms as f64 * PER_KILOGRAM as f64).round() as i64,
        })
    }

    fn sound(&self, cell: [i32; 3]) -> bool {
        const FAR: i32 = LONGEST as i32;
        let near = (0..3).all(|i| ((cell[i].saturating_sub(FAR)) as i64 * UNITS as i64..=cell[i].saturating_add(FAR) as i64 * UNITS as i64).contains(&(self.at[i] as i64)));
        near && self.size.iter().all(|side| (0..=FAR * UNITS).contains(side)) && (0..=HEAVIEST as i64 * PER_KILOGRAM).contains(&self.mass)
    }

    /// Его суммы от нуля тела: Σ m·x² коробки со стороной `a` и серединой `x` — это m·(x² + a²/12).
    fn sums(&self) -> Sums {
        let (m, at) = (self.mass as i128, self.at.map(|c| c as i128));
        let along = |k: usize| m * at[k] * at[k] + (m * self.size[k] as i128 * self.size[k] as i128 + 6) / 12;
        Sums { mass: self.mass, first: at.map(|c| m * c), second: [along(0), along(1), along(2), m * at[1] * at[2], m * at[2] * at[0], m * at[0] * at[1]] }
    }
}

impl Device {
    /// Может ли такое стоять в клетке `cell`: числа конечны, направления — единичные.
    pub(crate) fn sound(&self, cell: [i32; 3]) -> bool {
        let unit = |v: &V3| (length(v) - 1.0).abs() < 1e-3;
        let near = |at: Point| inside_world(at) && (0..3).all(|i| (blocks(at[i]) - cell[i] as f32).abs() <= LONGEST);
        match self {
            Device::Thrust(t) => {
                let span = t.obeys.unwrap_or([0.0; 2]);
                let way = unit(&t.way) || t.way == [0.0; 3];
                near(t.at) && way && length(&t.twist) <= LONGEST && t.curve.sound() && t.power.abs() <= 1.0 && -1.0 <= span[0] && span[0] <= span[1] && span[1] <= 1.0
            }
            Device::Wing(w) => {
                near(w.at) && unit(&w.normal) && (0.0..=1e6).contains(&w.area) && (1e-3..=1e3).contains(&w.aspect) && (0.0..=MOST_TILT).contains(&w.tilt)
            }
            Device::Gyro(gyro) => (0.0..=STRONGEST).contains(&gyro.most),
            Device::Helm(helm) => helm.sound(),
            Device::Ballast(ballast) => ballast.sound(cell),
            Device::Belt(belt) => belt.sound(),
        }
    }
}

impl Fitted {
    pub(crate) fn new(cell: [i32; 3], slot: u8, device: Device) -> Fitted {
        Fitted { cell, slot, device, force: 0.0, asked: 0.0, mean: 0.0 }
    }

    /// Сейчас от него ничего не зависит: тело удерживают.
    pub(crate) fn hush(&mut self) {
        (self.force, self.asked, self.mean) = (0.0, 0.0, 0.0);
    }

    /// Сильнее этого, Н или Н·м, оно не бывает. У крыла предела нет, и это — его сила сейчас, но не меньше той, при которой парус уже надут.
    pub fn most(&self) -> f32 {
        match &self.device {
            Device::Thrust(thrust) => {
                let [low, high] = thrust.obeys.unwrap_or([thrust.power; 2]);
                thrust.curve.most() * low.abs().max(high.abs())
            }
            Device::Wing(wing) => self.mean.abs().max(FILLED * wing.area),
            Device::Gyro(gyro) => gyro.most,
            Device::Helm(_) | Device::Ballast(_) | Device::Belt(_) => 0.0,
        }
    }

    pub(crate) fn sound(&self) -> bool {
        self.device.sound(self.cell) && [self.force, self.asked, self.mean].iter().all(|c| c.is_finite())
    }
}

/// Сила, которой ещё искать скорость. Живёт один подшаг.
pub(crate) struct Pull {
    /// Которое это устройство тела.
    index: usize,
    /// Линия силы в осях тела.
    line: V6,
    /// В какую сторону вдоль неё он тянет.
    side: f32,
    /// Скорость среды вдоль неё.
    past: f32,
    /// Какую долю своей силы он сейчас даёт.
    part: f32,
    /// Скорость в начале подшага — та, от которой зависит сила.
    now: f32,
    /// Какую скорость вдоль линии даёт единичный импульс.
    ease: f32,
    /// От какой доли до какой вправе просить штурвал.
    obeys: Option<[f32; 2]>,
    /// Отрезок кривой и границы, в которых ему ещё быть.
    piece: usize,
    low: usize,
    high: usize,
}

impl Body {
    /// Прибавляет к уравнению подшага устройства тела: `whole` — к инерции, `push` — к импульсу. Чья сила зависит от скорости по кривой, тех
    /// откладывает в `sea.pulls` ([`Body::pull`]), а кого решать вместе с касаниями — в `sea.strains`. `turn` — оси тела в мире.
    pub(crate) fn engage(&self, ground: &Ground, sea: &mut Sea, turn: &[V3; 3], time: f32, whole: &mut M6, push: &mut V6) {
        sea.pulls.clear();
        sea.strains.clear();
        sea.forces.clear();
        sea.forces.resize(self.devices.len(), 0.0);
        let (at, center) = (self.at, self.center);
        let (v, w) = (into(turn, &self.velocity), into(turn, &self.spin));
        let own = both(&v, &w);
        // за подшаг тело повернётся, а с ним и то, что на нём стоит: оно нужно таким, каким будет посередине
        let middle = columns(&turn_by(&scaled(&w, 0.5 * time)).matrix());
        let air = &ground.media.air;
        let (density, wind) = (air.at(blocks(at[1])), into(turn, &add3(&air.wind, &self.wind)));
        let (mass, axes, moments) = (self.mass(), self.principal, self.moments);
        let ease = |line: &V6| {
            let (way, twist) = ([line[0], line[1], line[2]], [line[3], line[4], line[5]]);
            (0..3).fold(dot3(&way, &way) / mass, |sum, k| {
                let part = dot3(&axes[k], &twist);
                sum + part * part / moments[k]
            })
        };
        let steered = self.helm().is_some();
        for (index, fitted) in self.devices.iter().enumerate() {
            match &fitted.device {
                Device::Thrust(thrust) => {
                    let arm = blocks3(sub(thrust.at, center));
                    let (part, flow) = match thrust.medium {
                        Medium::Any => (1.0, [0.0; 3]),
                        Medium::Air => (density / NORMAL, wind),
                        Medium::Water => dipped(ground, sea, turn, at, &arm).map_or((0.0, [0.0; 3]), |dip| (dip.part, dip.flow)),
                    };
                    let obeys = thrust.obeys.filter(|_| steered);
                    let power = if obeys.is_some() { 1.0 } else { thrust.power };
                    let part = part * power.abs();
                    if part <= 0.0 {
                        continue;
                    }
                    let side = if power < 0.0 { -1.0 } else { 1.0 };
                    let line = if thrust.world {
                        let way = into(turn, &thrust.way);
                        both(&way, &add3(&cross(&arm, &way), &into(turn, &thrust.twist)))
                    } else {
                        both(&turned(&middle, &thrust.way), &turned(&middle, &add3(&cross(&arm, &thrust.way), &thrust.twist)))
                    };
                    if let ([[_, force]], None) = (&thrust.curve.0[..], obeys) {
                        sea.forces[index] = side * part * force;
                        push6(push, &line, time * side * part * force);
                        continue;
                    }
                    let past = line[0] * flow[0] + line[1] * flow[1] + line[2] * flow[2];
                    let now = side * (dot6(&line, &own) - past);
                    let ease = ease(&line);
                    let (piece, high) = (thrust.curve.piece(now), thrust.curve.0.len());
                    sea.pulls.push(Pull { index, line, side, past, part, now, ease, obeys, piece, low: 0, high });
                }
                Device::Wing(wing) => {
                    let dip = dipped(ground, sea, turn, at, &blocks3(sub(wing.at, center)));
                    let (normal, arm) = (turned(&middle, &wing.normal), turned(&middle, &blocks3(sub(wing.at, center))));
                    let line = both(&normal, &cross(&arm, &normal));
                    let here = add3(&v, &cross(&w, &arm));
                    let most = STEEP / (ease(&line) * time).max(f32::MIN_POSITIVE);
                    let (mut force, mut helped) = (0.0, 0.0);
                    let tilt = if steered { wing.tilt } else { 0.0 };
                    let mut press = |part: f32, thick: f32, calm: f32, flow: &V3| {
                        let past = sub3(&here, flow);
                        let square = dot3(&past, &past) + calm * calm;
                        if part * thick * square <= 0.0 {
                            return;
                        }
                        let across = dot3(&normal, &past);
                        let sine = (across * across / square).min(1.0).sqrt();
                        let by = (0.5 * thick * square.sqrt() * pressure(wing.aspect, sine) * wing.area * part).min(most);
                        push_outer(whole, &line.map(|c| c * by * time), &line);
                        push6(push, &line, time * by * dot3(&normal, flow));
                        force -= by * across;
                        // повёрнутая на малый угол пластина держит поперёк себя, пока поток идёт вдоль неё
                        helped += 0.5 * thick * (square - across * across).max(0.0) * pressure(wing.aspect, 0.0) * wing.area * part * tilt;
                    };
                    let wet = dip.as_ref().map_or(0.0, |dip| dip.part);
                    if let Some(dip) = &dip {
                        press(dip.part, dip.thick, dip.calm, &dip.flow);
                    }
                    press(1.0 - wet, density * air.drag, 0.0, &wind);
                    sea.forces[index] = force;
                    if helped > 0.0 {
                        let line = [turned(turn, &[line[0], line[1], line[2]]), turned(turn, &[line[3], line[4], line[5]])];
                        let most = helped.min(STRONGEST) * time;
                        sea.strains.push(Strain { index: Some(index), side: 1.0, line, aim: Aim::Wish, low: -most, high: most });
                    }
                }
                Device::Gyro(_) | Device::Helm(_) | Device::Ballast(_) | Device::Belt(_) => {}
            }
        }
        self.sort(sea, turn, time, push);
        self.strive(sea, turn, time);
    }

    /// Кого из отложенных решать вместе с касаниями: всех, кто слушается штурвала, и кривые, которые вместе круче [`SHARP`].
    fn sort(&self, sea: &mut Sea, turn: &[V3; 3], time: f32, push: &mut V6) {
        let Sea { pulls, strains, forces, .. } = sea;
        let curve = |pull: &Pull| curve(&self.devices[pull.index]);
        let (mut sharp, mut crowd) = (0.0, 0.0);
        for pull in pulls.iter() {
            if pull.obeys.is_some() {
                crowd += curve(pull).most() * pull.part * pull.ease.sqrt();
            } else {
                sharp += curve(pull).steepest() * pull.part * pull.ease * time;
            }
        }
        pulls.retain(|pull| {
            let (curve, part, asked) = (curve(pull), pull.part, self.devices[pull.index].asked);
            let line = |side: f32| [0, 3].map(|k| turned(turn, &[pull.line[k], pull.line[k + 1], pull.line[k + 2]].map(|c| c * side)));
            if let Some([low, high]) = pull.obeys {
                // все послушные вместе разгонят корабль не больше чем на столько: от этого зависит, с какой силой они закончат подшаг
                let gain = time * pull.ease.sqrt() * crowd / curve.most().max(f32::MIN_POSITIVE);
                let force = |power: f32| part * power * if power < 0.0 { curve.reach(-pull.now, gain) } else { curve.reach(pull.now, gain) };
                let ends = [force(low), force(high), force(0f32.clamp(low, high))].map(|force| force * time);
                let (low, high) = (ends[0].min(ends[1]).min(ends[2]), ends[0].max(ends[1]).max(ends[2]));
                strains.push(Strain { index: Some(pull.index), side: 1.0, line: line(1.0), aim: Aim::Wish, low, high });
                return false;
            }
            if sharp <= SHARP {
                return true;
            }
            // где кривая не убывает, там сила — та, что в начале подшага; а каждый её спуск держит свою скорость, пока хватает сил
            let mut calm = curve.reach(pull.now, 0.0);
            let mut left = (pull.side * asked).max(0.0);
            for [from, to] in curve.falls().rev() {
                let drop = from[1] - to[1];
                let fall = drop / (to[0] - from[0]);
                calm -= (fall * (to[0] - pull.now)).clamp(0.0, drop);
                let last = left.min(drop * part);
                left -= last;
                let aim = Aim::Speed { to: to[0] + pull.side * pull.past, firm: fall * part * time, last: last * time };
                strains.push(Strain { index: Some(pull.index), side: pull.side, line: line(pull.side), aim, low: 0.0, high: drop * part * time });
            }
            forces[pull.index] = pull.side * part * calm;
            push6(push, &pull.line, time * forces[pull.index]);
            false
        });
    }

    /// Силы по кривым — в уравнение подшага. `solve` решает его и говорит скорости в осях тела; повторяется, пока каждая не попадёт на тот отрезок
    /// своей кривой, для которого посчитана.
    pub(crate) fn pull(&self, sea: &mut Sea, time: f32, whole: &M6, push: &V6, mut solve: impl FnMut(&M6, &V6) -> V6) {
        let Sea { pulls, forces, .. } = sea;
        for round in 1.. {
            let (mut whole, mut push) = (*whole, *push);
            for pull in &*pulls {
                let [force, fall] = pull.line(&self.devices);
                if fall > 0.0 {
                    push_outer(&mut whole, &pull.line.map(|c| c * fall * time), &pull.line);
                }
                push6(&mut push, &pull.line, time * (force + fall * pull.past));
            }
            let speed = solve(&whole, &push);
            let mut moved = false;
            for pull in &mut *pulls {
                let [force, fall] = pull.line(&self.devices);
                let along = dot6(&pull.line, &speed) - pull.past;
                forces[pull.index] = force - fall * along;
                moved |= pull.follow(&self.devices[pull.index], along);
            }
            if !moved || round == ROUNDS {
                break;
            }
        }
    }

    /// Подшаг прожит: какие силы дали устройства. Что нашёл решатель, прибавит [`Body::strained`].
    pub(crate) fn drew(&mut self, forces: &[f32], time: f32) {
        for (fitted, force) in self.devices.iter_mut().zip(forces) {
            (fitted.force, fitted.asked) = (*force, 0.0);
            fitted.mean += force * time;
        }
    }

    /// Решатель нашёл импульс `push` на линии `strain`. `gyro` — весь импульс гироскопов за тик.
    pub(crate) fn strained(&mut self, strain: &Strain, push: f32, time: f32, gyro: &mut V3) {
        let Some(index) = strain.index else {
            *gyro = add3(gyro, &scaled(&strain.line[1], push));
            return;
        };
        let (fitted, push) = (&mut self.devices[index], strain.side * push);
        fitted.force += push / time;
        fitted.mean += push;
        if let Aim::Speed { .. } = strain.aim {
            fitted.asked += push / time;
        }
    }

    /// Прожито `lived` секунд тика: сколько каждое устройство тянуло в среднем.
    pub(crate) fn reckon(&mut self, lived: f32, gyro: &V3) {
        let (torque, all) = (length(gyro) / lived, self.gyros());
        for fitted in &mut self.devices {
            fitted.mean = match &fitted.device {
                Device::Gyro(gyro) => torque * gyro.most / all.max(f32::MIN_POSITIVE),
                _ => fitted.mean / lived,
            };
        }
    }

    /// Снимает устройства тех блоков, которых больше нет.
    pub(crate) fn strip(&mut self) {
        if !self.devices.is_empty() {
            let volume = &self.volume;
            self.devices.retain(|fitted| state_at(volume, fitted.cell) != 0);
        }
    }

    /// Бегущая поверхность этого блока.
    pub(crate) fn belt(&self, cell: [i32; 3]) -> Option<&Belt> {
        let from = self.devices.partition_point(|fitted| fitted.cell < cell);
        self.devices[from..].iter().take_while(|fitted| fitted.cell == cell).find_map(|fitted| if let Device::Belt(belt) = &fitted.device { Some(belt) } else { None })
    }

    /// Сколько прибавляют к массе блоков грузы.
    pub(crate) fn burden(&self) -> impl Iterator<Item = Sums> + '_ {
        self.devices.iter().filter_map(|fitted| if let Device::Ballast(ballast) = &fitted.device { Some(ballast.sums()) } else { None })
    }

    /// Какие ускорения, хода и вращения, устройства дадут телу, самое большее: путь на тик проверяется заранее.
    pub(crate) fn haste(&self, media: &Media) -> [f32; 2] {
        let (mut force, mut torque) = (0.0, 0.0);
        for fitted in &self.devices {
            if let Device::Thrust(thrust) = &fitted.device {
                let part = if thrust.medium == Medium::Air { media.air.at(blocks(self.at[1])) / NORMAL } else { 1.0 };
                let power = thrust.obeys.map_or(0.0, |[low, high]| high.max(-low)).max(thrust.power.abs());
                let most = thrust.curve.most() * power * part;
                force += most * length(&thrust.way);
                torque += most * (length(&thrust.way) * length(&blocks3(sub(thrust.at, self.center))) + length(&thrust.twist));
            }
        }
        torque += self.gyros();
        if force + torque == 0.0 || !self.is_free() {
            return [0.0; 2];
        }
        [force / self.mass(), torque / self.moments[0].min(self.moments[1]).min(self.moments[2])]
    }

    /// Силы, что держатся осей мира, и их плечи: тело поворачивается, а они нет, поэтому их момент меняется.
    pub(crate) fn hoists(&self) -> impl Iterator<Item = (V3, V3)> + '_ {
        let turn = columns(&self.rot.matrix());
        self.devices.iter().filter_map(move |fitted| match &fitted.device {
            Device::Thrust(t) if t.world => Some((turned(&turn, &blocks3(sub(t.at, self.center))), scaled(&t.way, fitted.force))),
            _ => None,
        })
    }
}

impl Pull {
    /// Сила вдоль линии при нулевой скорости и насколько она убывает с каждым блоком/с.
    fn line(&self, devices: &[Fitted]) -> [f32; 2] {
        let [force, fall] = curve(&devices[self.index]).line(self.piece, self.now);
        [force * self.side * self.part, fall * self.part]
    }

    /// Переходит на отрезок, куда попала найденная скорость `along`. Сменился ли он? Скорость правее отрезка — правее и ответ: сила с ней только
    /// убывает.
    fn follow(&mut self, fitted: &Fitted, along: f32) -> bool {
        let curve = curve(fitted);
        let found = curve.piece(self.side * along);
        if found > self.piece {
            self.low = self.low.max(self.piece + 1);
        } else if found < self.piece {
            self.high = self.high.min(self.piece - 1);
        } else {
            return false;
        }
        if self.low > self.high {
            // ответ — на самом изломе: и слева, и справа от него сила одна и та же
            (self.low, self.high) = (0, curve.0.len());
            return false;
        }
        self.piece = if (self.low..=self.high).contains(&found) { found } else { (self.low + self.high) / 2 };
        true
    }
}

fn curve(fitted: &Fitted) -> &Curve {
    match &fitted.device {
        Device::Thrust(thrust) => &thrust.curve,
        _ => unreachable!("кривая есть только у тяги"),
    }
}

/// Какая доля устройства под поверхностью и что там за жидкость.
struct Dip {
    part: f32,
    /// Плотность с поправкой на то, насколько жидкость тормозит.
    thick: f32,
    calm: f32,
    /// Течение в осях тела.
    flow: V3,
}

/// Устройство — размером с блок: наполовину ушедшее в воду и работает наполовину. `arm` — от центра масс, в осях тела.
fn dipped(ground: &Ground, sea: &mut Sea, turn: &[V3; 3], at: Point, arm: &V3) -> Option<Dip> {
    let arm = turned(turn, arm);
    let (kind, surface, flow) = match sea.place {
        Place::Dry => return None,
        Place::Even(kind, level) => (kind, blocks(level - at[1]), [0.0; 3]),
        Place::Uneven => Skin::stream(&mut sea.bath, ground, at, add(at, arm.map(fine)))?,
    };
    let part = (surface - arm[1] + 0.5).clamp(0.0, 1.0);
    let liquid = ground.media.liquid(kind);
    (part > 0.0).then(|| Dip { part, thick: liquid.density * liquid.drag, calm: liquid.calm, flow: into(turn, &flow) })
}

impl Field for Medium {
    fn pass(&mut self, tape: &mut Tape) {
        const ALL: [Medium; 3] = [Medium::Any, Medium::Air, Medium::Water];
        let mut kind = *self as u8;
        tape.pass(&mut kind);
        *self = ALL.get(kind as usize).copied().unwrap_or_else(|| {
            tape.tear();
            Medium::Any
        });
    }
}

impl Field for Curve {
    fn pass(&mut self, tape: &mut Tape) {
        tape.list(&mut self.0, || [0.0; 2], |point, tape| tape.pass(point));
    }
}

impl Field for Device {
    fn pass(&mut self, tape: &mut Tape) {
        let mut kind = match self {
            Device::Thrust(_) => 0u8,
            Device::Wing(_) => 1,
            Device::Gyro(_) => 2,
            Device::Helm(_) => 3,
            Device::Ballast(_) => 4,
            Device::Belt(_) => 5,
        };
        tape.pass(&mut kind);
        if tape.reads() {
            *self = match kind {
                0 => Thrust::default().into(),
                1 => Wing::default().into(),
                2 => Gyro::default().into(),
                3 => Helm::default().into(),
                4 => Ballast::default().into(),
                5 => Belt::default().into(),
                _ => {
                    tape.tear();
                    Thrust::default().into()
                }
            };
        }
        match self {
            Device::Thrust(thrust) => tape.pass(thrust),
            Device::Wing(wing) => tape.pass(wing),
            Device::Gyro(gyro) => tape.pass(gyro),
            Device::Helm(helm) => tape.pass(helm),
            Device::Ballast(ballast) => tape.pass(ballast),
            Device::Belt(belt) => tape.pass(belt),
        }
    }
}

crate::fields! {
    Ballast { at, size, mass }
    Belt { slide, turn, friction }
}

impl Blank for Fitted {
    fn blank() -> Self {
        Fitted::new([0; 3], 0, Thrust::default().into())
    }
}
