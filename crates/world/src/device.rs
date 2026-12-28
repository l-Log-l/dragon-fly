//! Устройства: то, чем блок движет корабль, на котором стоит. Винт, шар, маховик, крыло.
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
//! Живёт устройство, пока стоит его блок: сломался посреди тика — тут же и замолчало.

use crate::body::Body;
use crate::group::{state_at, Ground};
use crate::math::{blocks, blocks3, columns, fine, turn_by, turned};
use crate::medium::{both, into, pressure, Media, Place, Sea};
use crate::save::{Blank, Field, Tape};
use crate::skin::Skin;
use kernel::fixed::{add, inside_world, sub, Point};
use solver::small::{add3, cross, dot3, dot6, length, push6, push_outer, scaled, sub3, M6, V3, V6};

/// Точек в кривой, не больше.
pub const POINTS: usize = 16;
/// Ближе, чем на столько блоков/с, точки кривой друг к другу не стоят.
const CLOSE: f32 = 1e-3;
/// Сильнее этого, Н, устройств не бывает.
const STRONGEST: f32 = 1e12;
/// Дальше этого от своего блока, блоков, сила не прикладывается: и плечо, и сама точка.
const LONGEST: f32 = 4096.0;
/// Во столько раз устройство вправе утяжелить тело вдоль своей линии. Кривая ещё круче изменила бы скорость на тысячную долю того, что тяга даёт за
/// подшаг, а точности `f32` на остальные стороны уже не хватило бы.
const STEEP: f32 = 1e3;
/// Сколько раз искать отрезки кривых: делением пополам и для шестнадцати точек хватает пяти.
const ROUNDS: usize = 8;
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
}

#[derive(Clone, PartialEq, Debug)]
pub enum Device {
    Thrust(Thrust),
    Wing(Wing),
}

/// Устройство на своём месте.
#[derive(Clone, PartialEq, Debug)]
pub struct Fitted {
    pub cell: [i32; 3],
    /// Которое это устройство у своего блока.
    pub slot: u8,
    pub device: Device,
    /// Сила в последнем подшаге, Н: у тяги вдоль `way`, у крыла вдоль нормали.
    pub force: f32,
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

    /// Отрезок, на который попадает скорость: нулевой — до первой точки, последний — после всех.
    fn piece(&self, speed: f32) -> usize {
        self.0.partition_point(|p| p[0] <= speed)
    }

    /// Прямая этого отрезка: сила при нулевой скорости и насколько она убывает с каждым блоком/с, но не круче `most`.
    ///
    /// Растущая сила раскачивала бы сама себя, будь она посчитана для конца подшага, поэтому берётся для начала: там скорость `now`.
    fn line(&self, piece: usize, now: f32, most: f32) -> [f32; 2] {
        let points = &self.0;
        if piece == 0 || piece == points.len() {
            return [points[piece.saturating_sub(1)][1], 0.0];
        }
        let ([from, first], [to, last]) = (points[piece - 1], points[piece]);
        let fall = (first - last) / (to - from);
        if fall <= 0.0 {
            return [first - fall * (now.clamp(from, to) - from), 0.0];
        }
        // чересчур крутой отрезок кладём положе, вокруг его середины
        let fall = fall.min(most);
        [(first + last) * 0.5 + fall * (from + to) * 0.5, fall]
    }
}

impl Default for Thrust {
    fn default() -> Self {
        Thrust { at: [0; 3], way: [0.0; 3], twist: [0.0; 3], world: false, medium: Medium::Any, curve: Curve::flat(0.0), power: 1.0 }
    }
}

impl Default for Wing {
    fn default() -> Self {
        Wing { at: [0; 3], normal: [0.0, 1.0, 0.0], area: 1.0, aspect: 1.0 }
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

impl Device {
    /// Может ли такое стоять в клетке `cell`: числа конечны, направления — единичные.
    pub(crate) fn sound(&self, cell: [i32; 3]) -> bool {
        let unit = |v: &V3| (length(v) - 1.0).abs() < 1e-3;
        let near = |at: Point| inside_world(at) && (0..3).all(|i| (blocks(at[i]) - cell[i] as f32).abs() <= LONGEST);
        match self {
            Device::Thrust(t) => near(t.at) && (unit(&t.way) || t.way == [0.0; 3]) && length(&t.twist) <= LONGEST && t.curve.sound() && t.power.abs() <= 1.0,
            Device::Wing(w) => near(w.at) && unit(&w.normal) && (0.0..=1e6).contains(&w.area) && (1e-3..=1e3).contains(&w.aspect),
        }
    }
}

impl Fitted {
    pub(crate) fn sound(&self) -> bool {
        self.device.sound(self.cell) && self.force.is_finite()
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
    /// Круче этого, кг/с, кривой быть незачем.
    most: f32,
    /// Отрезок кривой и границы, в которых ему ещё быть.
    piece: usize,
    low: usize,
    high: usize,
}

impl Body {
    /// Прибавляет к уравнению подшага устройства тела: `whole` — к инерции, `push` — к импульсу. Чья сила зависит от скорости по кривой, тех
    /// откладывает в `sea.pulls`: см. [`Body::pull`]. `turn` — оси тела в мире.
    pub(crate) fn engage(&mut self, ground: &Ground, sea: &mut Sea, turn: &[V3; 3], time: f32, whole: &mut M6, push: &mut V6) {
        sea.pulls.clear();
        let (at, center) = (self.at, self.center);
        let (v, w) = (into(turn, &self.velocity), into(turn, &self.spin));
        let own = both(&v, &w);
        // за подшаг тело повернётся, а с ним и то, что на нём стоит: оно нужно таким, каким будет посередине
        let middle = columns(&turn_by(&scaled(&w, 0.5 * time)).matrix());
        let air = &ground.media.air;
        let (density, wind) = (air.at(blocks(at[1])), into(turn, &air.wind));
        let (mass, axes, moments) = (self.mass(), self.principal, self.moments);
        let most = |line: &V6| {
            let (way, twist) = ([line[0], line[1], line[2]], [line[3], line[4], line[5]]);
            let yields = (0..3).fold(dot3(&way, &way) / mass, |sum, k| {
                let part = dot3(&axes[k], &twist);
                sum + part * part / moments[k]
            });
            STEEP / (yields * time).max(f32::MIN_POSITIVE)
        };
        for (index, fitted) in self.devices.iter_mut().enumerate() {
            fitted.force = 0.0;
            match &fitted.device {
                Device::Thrust(thrust) => {
                    let arm = blocks3(sub(thrust.at, center));
                    let (part, flow) = match thrust.medium {
                        Medium::Any => (1.0, [0.0; 3]),
                        Medium::Air => (density / NORMAL, wind),
                        Medium::Water => dipped(ground, sea, turn, at, &arm).map_or((0.0, [0.0; 3]), |dip| (dip.part, dip.flow)),
                    };
                    let part = part * thrust.power.abs();
                    if part <= 0.0 {
                        continue;
                    }
                    let side = if thrust.power < 0.0 { -1.0 } else { 1.0 };
                    let line = if thrust.world {
                        let way = into(turn, &thrust.way);
                        both(&way, &add3(&cross(&arm, &way), &into(turn, &thrust.twist)))
                    } else {
                        both(&turned(&middle, &thrust.way), &turned(&middle, &add3(&cross(&arm, &thrust.way), &thrust.twist)))
                    };
                    if let [[_, force]] = thrust.curve.0[..] {
                        fitted.force = side * part * force;
                        push6(push, &line, time * fitted.force);
                        continue;
                    }
                    let past = line[0] * flow[0] + line[1] * flow[1] + line[2] * flow[2];
                    let now = side * (dot6(&line, &own) - past);
                    let high = thrust.curve.0.len();
                    sea.pulls.push(Pull { index, line, side, past, part, now, most: most(&line) / part, piece: thrust.curve.piece(now), low: 0, high });
                }
                Device::Wing(wing) => {
                    let dip = dipped(ground, sea, turn, at, &blocks3(sub(wing.at, center)));
                    let (normal, arm) = (turned(&middle, &wing.normal), turned(&middle, &blocks3(sub(wing.at, center))));
                    let line = both(&normal, &cross(&arm, &normal));
                    let here = add3(&v, &cross(&w, &arm));
                    let most = most(&line);
                    let mut force = 0.0;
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
                    };
                    let wet = dip.as_ref().map_or(0.0, |dip| dip.part);
                    if let Some(dip) = &dip {
                        press(dip.part, dip.thick, dip.calm, &dip.flow);
                    }
                    press(1.0 - wet, density * air.drag, 0.0, &wind);
                    fitted.force = force;
                }
            }
        }
    }

    /// Силы по кривым — в уравнение подшага. `solve` решает его и говорит скорости в осях тела; повторяется, пока каждая не попадёт на тот отрезок
    /// своей кривой, для которого посчитана.
    pub(crate) fn pull(&mut self, sea: &mut Sea, time: f32, whole: &M6, push: &V6, mut solve: impl FnMut(&M6, &V6) -> V6) {
        for round in 1.. {
            let (mut whole, mut push) = (*whole, *push);
            for pull in &sea.pulls {
                let [force, fall] = pull.line(&self.devices);
                if fall > 0.0 {
                    push_outer(&mut whole, &pull.line.map(|c| c * fall * time), &pull.line);
                }
                push6(&mut push, &pull.line, time * (force + fall * pull.past));
            }
            let speed = solve(&whole, &push);
            let mut moved = false;
            for pull in &mut sea.pulls {
                let [force, fall] = pull.line(&self.devices);
                let along = dot6(&pull.line, &speed) - pull.past;
                let fitted = &mut self.devices[pull.index];
                fitted.force = force - fall * along;
                moved |= pull.follow(fitted, along);
            }
            if !moved || round == ROUNDS {
                break;
            }
        }
    }

    /// Снимает устройства тех блоков, которых больше нет.
    pub(crate) fn strip(&mut self) {
        if !self.devices.is_empty() {
            let volume = &self.volume;
            self.devices.retain(|fitted| state_at(volume, fitted.cell) != 0);
        }
    }

    /// Какие ускорения, хода и вращения, устройства дадут телу, самое большее: путь на тик проверяется заранее.
    pub(crate) fn haste(&self, media: &Media) -> [f32; 2] {
        let (mut force, mut torque) = (0.0, 0.0);
        for fitted in &self.devices {
            if let Device::Thrust(thrust) = &fitted.device {
                let part = if thrust.medium == Medium::Air { media.air.at(blocks(self.at[1])) / NORMAL } else { 1.0 };
                let most = thrust.curve.most() * thrust.power.abs() * part;
                force += most * length(&thrust.way);
                torque += most * (length(&thrust.way) * length(&blocks3(sub(thrust.at, self.center))) + length(&thrust.twist));
            }
        }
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
        let [force, fall] = curve(&devices[self.index]).line(self.piece, self.now, self.most);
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
        Device::Wing(_) => unreachable!("у крыла кривой нет"),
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
        };
        tape.pass(&mut kind);
        if tape.reads() {
            *self = match kind {
                0 => Thrust::default().into(),
                1 => Wing::default().into(),
                _ => {
                    tape.tear();
                    Thrust::default().into()
                }
            };
        }
        match self {
            Device::Thrust(thrust) => tape.pass(thrust),
            Device::Wing(wing) => tape.pass(wing),
        }
    }
}

impl Blank for Fitted {
    fn blank() -> Self {
        Fitted { cell: [0; 3], slot: 0, device: Thrust::default().into(), force: 0.0 }
    }
}
