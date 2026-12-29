//! Вода и воздух вокруг тела.
//!
//! Чтобы сдвинуться, телу надо сдвинуть и воду: в ней оно тяжелее, чем на суше, и по-разному в разные стороны. Поэтому среда
//! входит не силой со стороны, а в саму инерцию тела. За подшаг `h`, для шести скоростей `u`:
//!
//! ```text
//! (M + A + h·R + h·(h + β)·K)·u = M·u₀ + P + h·F
//! ```
//!
//! - `A` — вода, которую тело увлекает за собой, `P` — её импульс;
//! - `R` — сопротивление и подъёмная сила: давление на каждую грань вдоль её нормали плюс трение;
//! - `K` — на сколько сила Архимеда меняется, если тело сдвинуть, `β` — затухание качки от разбегающихся волн;
//! - `F` — сила Архимеда.
//!
//! Туда же встают силы устройств, которые зависят от скорости: см. [`crate::device`].
//!
//! Касания и шарниры видят тело уже с этой инерцией. Импульс `P` живёт в осях мира, как и положено импульсу. Отсюда сами
//! выходят удар о воду (воды увлечено больше, импульс тот же — скорость падает) и момент, который ставит длинное тело поперёк
//! потока.
//!
//! Все матрицы здесь — в осях тела.

use crate::body::{Body, Swift};
use crate::device::Pull;
use crate::flood::Cargo;
use crate::group::Ground;
use crate::helm::{Strain, Want};
use crate::math::{blocks, blocks3, columns, turned};
use crate::route::Route;
use crate::skin::{leading, Skin, Soak};
use kernel::fixed::{sub, Point, FRAC};
use kernel::fluid::{Bath, Flow};
use kernel::section::Rows;
use solver::problem::Inertia;
use solver::small::{add3, cross, dot3, dot6, factor, length, push6, scaled, sub3, M6, V3, V6};

/// Жидкость. Номер вида — тот, что у блока: `kernel::fluid::Fluid::kind`.
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Liquid {
    /// кг в блоке.
    pub density: f32,
    /// Во сколько раз она тормозит сильнее обычной жидкости той же плотности.
    pub drag: f32,
    /// Скорость течения, блоков/с. Направление у каждой клетки своё, его даёт сама жидкость.
    pub flow: f32,
    /// Медленнее этого жидкость тормозит как вязкая: пропорционально скорости, а не её квадрату.
    pub calm: f32,
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Air {
    /// кг в блоке на высоте `sea`. Ноль — воздуха нет.
    pub density: f32,
    pub drag: f32,
    pub sea: f32,
    /// Доля плотности, которую воздух теряет на блок высоты.
    pub thinning: f32,
    /// Блоков в секунду.
    pub wind: V3,
}

/// Все среды мира.
pub(crate) struct Media {
    pub liquids: Vec<Liquid>,
    pub air: Air,
}

/// Сопротивление плоской пластины поперёк потока. У куба — почти столько же.
const BLUNT: f32 = 1.1;
/// Трение о поверхность: доля давления потока.
const RUB: f32 = 0.012;
/// Качка на поверхности гаснет, потому что волны уносят её энергию. Соотношение Хаскинда выводит, какую долю критического
/// затухания это даёт: у кубов, барж и судов — от 0,1 до 0,2.
const WAVES: f32 = 0.15;
/// Тело сдвинулось меньше чем на столько блоков — сколько его под водой, заново не считаем: поправка к силе и так точна.
const SHIFT: f32 = 0.1;
/// Ось корпуса меняется, когда она дальше от вертикали, чем косинус этого угла: с запасом, чтобы не прыгать туда-сюда.
const LEAN: f32 = 0.6;

impl Default for Liquid {
    /// Вода. Течение — то, до которого Minecraft разгоняет существ.
    fn default() -> Self {
        Liquid { density: 1000.0, drag: 1.0, flow: 1.4, calm: 0.3 }
    }
}

impl Default for Air {
    fn default() -> Self {
        Air { density: 0.0, drag: 1.0, sea: 63.0, thinning: 0.0, wind: [0.0; 3] }
    }
}

impl Default for Media {
    fn default() -> Self {
        Media { liquids: vec![Liquid::default(); 2], air: Air::default() }
    }
}

impl Liquid {
    /// Скорость жидкости по её течению.
    pub(crate) fn current(&self, flow: Flow) -> V3 {
        let side = [flow.x as f32, 0.0, flow.z as f32];
        let far = length(&side);
        let mut way = if far > 0.0 { scaled(&side, 1.0 / far) } else { [0.0; 3] };
        if flow.down {
            // `FlowingFluid.getFlow`: вдоль стены струя почти отвесна
            way[1] = -6.0;
            way = scaled(&way, 1.0 / length(&way));
        }
        scaled(&way, self.flow)
    }
}

impl Air {
    /// Плотность на высоте `y`.
    pub(crate) fn at(&self, y: f32) -> f32 {
        if self.density <= 0.0 || self.thinning == 0.0 {
            return self.density.max(0.0);
        }
        // e^−t; своими действиями: системная экспонента на разных платформах разная
        let mut part = 1.0 - ((y - self.sea) * self.thinning).clamp(-16.0, 32.0) / 32.0;
        for _ in 0..5 {
            part *= part;
        }
        self.density * part
    }
}

impl Media {
    pub fn liquid(&self, kind: u8) -> Liquid {
        self.liquids.get(kind as usize).copied().unwrap_or_default()
    }

    pub fn set(&mut self, kind: u8, liquid: Liquid) {
        if self.liquids.len() <= kind as usize {
            self.liquids.resize(kind as usize + 1, Liquid::default());
        }
        self.liquids[kind as usize] = liquid;
    }
}

/// Где тело находится на этом тике.
#[derive(Clone, Copy, PartialEq, Debug, Default)]
pub(crate) enum Place {
    #[default]
    Dry,
    /// Вода ровная: вид и высота поверхности.
    Even(u8, i64),
    /// Река, водопад, берег: у каждой клетки своё.
    Uneven,
}

/// Жидкость вокруг тела на один тик.
#[derive(Default)]
pub(crate) struct Sea {
    pub ready: bool,
    pub place: Place,
    pub bath: Bath,
    /// Устройства тела в этом подшаге: чья сила зависит от скорости по кривой, кого решать вместе с касаниями, чего они добиваются — и сила каждого.
    pub pulls: Vec<Pull>,
    pub strains: Vec<Strain>,
    pub wants: Vec<Want>,
    pub forces: Vec<f32>,
    /// Какой импульс гироскопы дали кораблю с начала тика, Н·м·с, в осях мира.
    pub gyro: V3,
}

/// Поза, для которой посчитано, что под водой.
#[derive(Clone, Copy)]
struct Seen {
    place: Place,
    turn: [V3; 3],
    up: V3,
    at: Point,
    /// Поверхность над центром масс.
    level: f32,
    air: f32,
}

/// Вода, увлечённая телом.
#[derive(Clone, Copy, Default, Debug)]
pub(crate) struct Wake {
    /// Ложь: тело появилось или его переставили. Вода вокруг тогда уже движется с ним.
    pub known: bool,
    /// Импульс и его момент вокруг центра масс, в осях мира.
    pub push: V3,
    pub twist: V3,
    /// Сколько воды увлечено вдоль каждой оси тела и вокруг неё.
    pub size: V6,
    /// Скорости тела, к которым всё это относится.
    pub velocity: V3,
    pub spin: V3,
}

/// Среда вокруг тела: всё, что надо помнить между подшагами.
#[derive(Default)]
pub(crate) struct Around {
    pub skin: Option<Box<Skin>>,
    /// Блоки сменились: корпус искать заново.
    pub stale: bool,
    /// Который это корпус по счёту: по номеру игра узнаёт, что отсеки у тела теперь другие.
    pub version: u32,
    /// На последнем тике рядом была жидкость.
    pub wet: bool,
    /// Клетки пробитых отсеков, которые были ещё сухими, когда мир сохранили: по одним блокам этого не узнать.
    pub memory: Vec<([i32; 3], Rows)>,
    pub soak: Soak,
    seen: Option<Seen>,
    pub wake: Wake,
    pub cargo: Cargo,
}

impl Wake {
    /// Тело стоит, вода вокруг тоже.
    pub fn still() -> Wake {
        Wake { known: true, ..Wake::default() }
    }
}

/// Чем среда меняет уравнение подшага: `whole` прибавляется к инерции, `push` — к импульсу. Остальное — увлечённая вода.
struct Medley {
    turn: [V3; 3],
    whole: M6,
    push: V6,
    mass: M6,
    drift: V6,
}

/// Среда на один подшаг.
#[derive(Clone, Copy)]
pub(crate) struct Wade {
    turn: [V3; 3],
    /// Увлечённая масса и её же импульс при скорости течения.
    mass: M6,
    drift: V6,
    /// Правая часть, в неизвестных тела без среды.
    push: V6,
}

impl Around {
    /// Посчитать всё заново при следующем подшаге.
    pub fn forget(&mut self) {
        self.seen = None;
    }
}

impl Body {
    /// Раз в тик: каков корпус, где вокруг вода и сколько её натекло внутрь.
    /// `near` — где тело побывает за тик, если рядом есть жидкость. Возвращает, сколько клеток корпуса пришлось пересмотреть.
    pub(crate) fn look(&mut self, ground: &Ground, near: Option<Route>, time: f32, sea: &mut Sea) -> usize {
        sea.ready = true;
        sea.place = Place::Dry;
        self.around.wet = false;
        if near.is_none() && ground.media.air.density <= 0.0 && self.around.cargo.is_empty() {
            self.around.skin = None;
            self.around.seen = None;
            return 0;
        }
        let turn = columns(&self.rot.matrix());
        let up = row(&turn, 1);
        if let Some(([low, high], girth)) = near.and_then(|route| route.space(self).zip(route.girth(self))) {
            let (low, high) = (low.map(|c| (c >> FRAC) as i32 - 1), high.map(|c| (c >> FRAC) as i32 + 1));
            if sea.bath.look(&ground.terrain, &ground.blocks, low, high, |section| girth.needs(section)) {
                sea.place = match sea.bath.level {
                    Some((kind, level)) => Place::Even(kind, level),
                    None => Place::Uneven,
                };
            }
        }
        self.around.wet = sea.place != Place::Dry;
        let old = self.around.skin.as_ref().map(|s| s.hull.axis);
        let axis = match old {
            Some(axis) if up[axis].abs() >= LEAN => axis,
            _ => leading(&up),
        };
        let mut cells = 0;
        if self.around.stale || old != Some(axis) {
            self.rebuild(ground, axis, sea, &[]);
            cells = self.around.skin.as_ref().map_or(0, |skin| skin.hull.size);
        }
        if self.flood(ground, &up, time, sea) {
            self.around.seen = None;
        }
        if sea.place == Place::Uneven {
            self.around.seen = None;
        }
        cells
    }

    /// Вводит в инерцию тела среду и его устройства. `None` — нет ни того, ни другого.
    pub(crate) fn wade(&mut self, ground: &Ground, sea: &mut Sea, swift: &mut Swift, time: f32) -> Option<Wade> {
        let medley = self.surround(ground, sea, time);
        if medley.is_none() && self.devices.is_empty() {
            return None;
        }
        let nothing = || Medley { turn: columns(&self.rot.matrix()), whole: [0.0; 36], push: [0.0; 6], mass: [0.0; 36], drift: [0.0; 6] };
        let Medley { turn, whole, push, mass, drift } = medley.unwrap_or_else(nothing);
        let push = if self.devices.is_empty() { absorb(&whole, &push, &turn, &mut swift.inertia) } else { self.powered(ground, sea, swift, time, &turn, whole, push) };
        Some(Wade { turn, mass, drift, push })
    }

    /// Импульс среды и устройств тела. Отдельная функция — нарочно: встроенная в [`Body::wade`], она так его раздувала, что лодки в реке считались
    /// на четверть дольше.
    #[inline(never)]
    fn powered(&self, ground: &Ground, sea: &mut Sea, swift: &mut Swift, time: f32, turn: &[V3; 3], mut whole: M6, mut push: V6) -> V6 {
        self.engage(ground, sea, turn, time, &mut whole, &mut push);
        let (velocity, spin) = self.pushed(ground.gravity, time);
        let mut found = [0.0; 6];
        self.pull(sea, time, &whole, &push, |whole, push| {
            found = absorb(whole, push, turn, &mut swift.inertia);
            let mut y = swift.inertia.bare(&velocity, &spin);
            add6(&mut y, &found);
            let (velocity, spin) = swift.inertia.moved_by(y);
            both(&into(turn, &velocity), &into(turn, &spin))
        });
        found
    }

    /// Вода и воздух вокруг тела. `None` — их нет.
    fn surround(&mut self, ground: &Ground, sea: &mut Sea, time: f32) -> Option<Medley> {
        let air = ground.media.air.at(blocks(self.at[1]));
        let own_mass = self.mass();
        let around = &mut self.around;
        let Some(skin) = around.skin.as_deref().filter(|_| air > 0.0 || sea.place != Place::Dry || !around.cargo.is_empty()) else {
            around.wake = Wake { velocity: self.velocity, spin: self.spin, ..Wake::still() };
            return None;
        };
        let turn = columns(&self.rot.matrix());
        let up = row(&turn, 1);
        let level = match sea.place {
            Place::Even(_, level) => blocks(level - self.at[1]),
            _ => 0.0,
        };
        let far = around.seen.as_ref().is_some_and(|s| {
            let moved = blocks3(sub(self.at, s.at));
            let rise = match sea.place {
                Place::Dry => 0.0,
                Place::Even(..) => (level - s.level).abs() + length(&sub3(&up, &s.up)) * self.reach,
                Place::Uneven => length(&moved) + (0..3).map(|k| length(&sub3(&turn[k], &s.turn[k]))).sum::<f32>() * self.reach,
            };
            let same = match (s.place, sea.place) {
                (Place::Even(a, _), Place::Even(b, _)) => a == b,
                (a, b) => a == b,
            };
            same && rise <= SHIFT.min(skin.size() as f32 * 1e-4) && (air - s.air).abs() <= 0.01 * air
        });
        if !far {
            match sea.place {
                Place::Dry => skin.soak_even(&up, f32::NEG_INFINITY, &Liquid::default(), air, &mut around.soak),
                Place::Even(kind, _) => skin.soak_even(&up, level, &ground.media.liquid(kind), air, &mut around.soak),
                Place::Uneven => skin.soak_uneven(&turn, self.at, &mut sea.bath, &ground.terrain, &ground.blocks, &ground.media, air, &mut around.soak),
            }
            skin.stow(&up, &ground.media, &mut around.cargo);
            around.seen = Some(Seen { place: sea.place, turn, up, at: self.at, level, air });
        }
        let seen = around.seen.as_ref()?;
        let soak = &around.soak;

        let own = both(&into(&turn, &self.velocity), &into(&turn, &self.spin));
        let grip = Grip::new(soak, &own, &into(&turn, &add3(&ground.media.air.wind, &self.wind)), ground.media.air.drag);

        // импульс воды; покинувшая тело уносит свою долю с собой
        let wake = &around.wake;
        let mut momentum = both(&into(&turn, &wake.push), &into(&turn, &wake.twist));
        if wake.known {
            for i in 0..6 {
                let now = grip.mass[i * 7];
                if now < wake.size[i] {
                    momentum[i] *= now / wake.size[i];
                }
            }
            // скорость тела сменила игра: вода меняет её вместе с ним
            let (dv, dw) = (sub3(&self.velocity, &wake.velocity), sub3(&self.spin, &wake.spin));
            if dv != [0.0; 3] || dw != [0.0; 3] {
                add6(&mut momentum, &times(&grip.mass, &both(&into(&turn, &dv), &into(&turn, &dw))));
            }
        } else {
            momentum = times(&grip.mass, &own);
            push6(&mut momentum, &grip.mass_flow, -1.0);
        }

        // сила Архимеда: посчитанная для прежней позы и поправленная на сдвиг с тех пор
        let rise = match sea.place {
            Place::Even(..) => level - seen.level,
            _ => blocks(seen.at[1] - self.at[1]),
        };
        let lean = sub3(&up, &seen.up);
        let lift = (soak.mass + soak.plane * rise - dot3(&soak.plane_first, &lean)).max(0.0);
        let mut first = [0.0; 3];
        let turned_plane = symmetric(&soak.plane_second, &lean);
        let turned_cargo = symmetric(&around.cargo.sway, &lean);
        for i in 0..3 {
            first[i] = soak.first[i] + soak.plane_first[i] * rise - turned_plane[i] - (around.cargo.first[i] - turned_cargo[i]);
        }
        let force = both(&scaled(&up, (lift - around.cargo.mass) * ground.gravity), &cross(&scaled(&first, ground.gravity), &up));

        let mut whole = grip.mass;
        mix(&mut whole, &grip.drag, time);
        if soak.plane > 0.0 && ground.gravity > 0.0 {
            // период качки: масса тела и увлечённой воды на пружине ватерлинии
            let heavy = own_mass + quadratic(&grip.mass, &up);
            let fade = 2.0 * WAVES * (heavy / (soak.plane * ground.gravity)).sqrt();
            stiffness(&mut whole, soak, &up, time * (time + fade) * ground.gravity);
        }
        let mut push = momentum;
        add6(&mut push, &grip.mass_flow);
        push6(&mut push, &grip.drag_flow, time);
        push6(&mut push, &force, time);
        if !around.cargo.is_empty() {
            let mut cargo = [0.0; 36];
            lump(&mut cargo, around.cargo.mass, &around.cargo.first, &around.cargo.second);
            mix(&mut whole, &cargo, 1.0);
            add6(&mut push, &times(&cargo, &own));
        }

        Some(Medley { turn, whole, push, mass: grip.mass, drift: grip.mass_flow })
    }

    /// Скорости, какими они станут за `time` без касаний и шарниров, и насколько они изменятся сами к середине подшага, пока
    /// тело поворачивается, а импульс стоит на месте.
    pub(crate) fn unbound(&self, gravity: f32, time: f32, swift: &Swift, wade: Option<&Wade>) -> ((V3, V3), (V3, V3)) {
        let speed = self.pushed(gravity, time);
        let Some(wade) = wade else {
            return (speed, ([0.0; 3], self.drift(&speed.1, time)));
        };
        let mut y = swift.inertia.bare(&speed.0, &speed.1);
        add6(&mut y, &wade.push);
        let (v, w) = swift.inertia.moved_by(y);
        let (push, twist) = wade.momentum(&v, &w);
        let push = add3(&push, &scaled(&v, self.mass()));
        let twist = add3(&twist, &self.momentum_of(&w));
        let turn = swift.inertia.unpack(&swift.inertia.row(&cross(&push, &w), &add3(&cross(&twist, &w), &cross(&push, &v))));
        let half = time * 0.5;
        // в воздухе почти всё вращение — собственное, а оно считается точно
        ((v, w), (scaled(&add3(&turn.0, &cross(&w, &v)), half), add3(&scaled(&turn.1, half), &self.finer(&w, time))))
    }

    /// После сдвига: импульс воды — для скоростей `speed`, с которыми подшаг закончился, вокруг нынешнего центра масс.
    pub(crate) fn remember(&mut self, wade: Option<&Wade>, speed: &(V3, V3), from: Point) {
        let wake = &mut self.around.wake;
        if let Some(wade) = wade {
            let (push, twist) = wade.momentum(&speed.0, &speed.1);
            wake.twist = sub3(&twist, &cross(&blocks3(sub(self.at, from)), &push));
            wake.push = push;
            wake.size = [0, 1, 2, 3, 4, 5].map(|i| wade.mass[i * 7]);
            wake.known = true;
        }
        wake.velocity = self.velocity;
        wake.spin = self.spin;
    }
}

impl Wade {
    /// Импульс увлечённой воды и его момент при таких скоростях тела, в осях мира.
    fn momentum(&self, v: &V3, w: &V3) -> (V3, V3) {
        let mut p = times(&self.mass, &both(&into(&self.turn, v), &into(&self.turn, w)));
        push6(&mut p, &self.drift, -1.0);
        (turned(&self.turn, &[p[0], p[1], p[2]]), turned(&self.turn, &[p[3], p[4], p[5]]))
    }
}

/// Хватка среды: сопротивление на единицу скорости, увлечённая масса и то же самое, умноженное на скорость самой среды.
struct Grip {
    drag: M6,
    drag_flow: V6,
    mass: M6,
    mass_flow: V6,
}

impl Grip {
    /// `own` — скорости тела.
    fn new(soak: &Soak, own: &V6, wind: &V3, air_drag: f32) -> Grip {
        let mut grip = Grip { drag: [0.0; 36], drag_flow: [0.0; 6], mass: [0.0; 36], mass_flow: [0.0; 6] };
        let (v, w) = ([own[0], own[1], own[2]], [own[3], own[4], own[5]]);
        for patch in soak.patches.iter().filter(|p| p.mass > 0.0) {
            let mean = scaled(&patch.first, 1.0 / patch.mass);
            let flow = if patch.wet { scaled(&patch.flow, 1.0 / patch.mass) } else { *wind };
            let past = sub3(&v, &flow);
            let here = add3(&past, &cross(&w, &mean));
            let spread = (patch.second / patch.mass - dot3(&mean, &mean)).max(0.0);
            let calm = patch.calm / patch.mass;
            let thick = if patch.wet { patch.thick / patch.mass } else { air_drag };
            // средний квадрат скорости по граням: у вращения своя доля в каждой
            let square = dot3(&here, &here) + dot3(&w, &w) * spread * (2.0 / 3.0) + calm * calm;
            let speed = square.sqrt();
            let relative = both(&past, &w);
            for k in 0..3 {
                let sum = &patch.drag[k];
                let mass = sum[0] + sum[7] + sum[14];
                if mass <= 0.0 {
                    continue;
                }
                let flow = if patch.wet { patch.push[k] } else { times(sum, &both(wind, &[0.0; 3])) };
                mix(&mut grip.mass, sum, soak.depth[patch.wet as usize]);
                push6(&mut grip.mass_flow, &flow, soak.depth[patch.wet as usize]);
                if speed <= 0.0 {
                    continue;
                }
                // синус угла между потоком и гранью
                let sine = (dot6(&times(sum, &relative), &relative) / (mass * square)).clamp(0.0, 1.0).sqrt();
                let wing = &soak.wings[patch.wet as usize][k];
                let aspect = wing.aspect([here[(k + 1) % 3], here[(k + 2) % 3]]);
                // половина давления потока; ещё пополам — потому что у пластины две стороны
                let by = 0.25 * speed * pressure(aspect, sine) * thick;
                mix(&mut grip.drag, sum, by);
                push6(&mut grip.drag_flow, &flow, by);
            }
            let by = 0.5 * speed * RUB * thick;
            let mass = patch.mass * by;
            let mut second = [mass * spread / 3.0, mass * spread / 3.0, mass * spread / 3.0, 0.0, 0.0, 0.0];
            for i in 0..3 {
                second[i] += mass * mean[i] * mean[i];
                second[i + 3] += mass * mean[(i + 1) % 3] * mean[(i + 2) % 3];
            }
            lump(&mut grip.drag, mass, &scaled(&mean, mass), &second);
            push6(&mut grip.drag_flow, &both(&flow, &cross(&mean, &flow)), mass);
        }
        grip
    }
}

/// С какой силой поток давит на пластину поперёк неё, в долях своего давления и синуса угла между ними.
///
/// Под малым углом она растёт с ним тем быстрее, чем пластина длиннее (Хелмбольд); поперёк потока у всех одна.
#[inline]
pub(crate) fn pressure(aspect: f32, sine: f32) -> f32 {
    let slope = (2.0 * std::f32::consts::PI * aspect / (2.0 + (aspect * aspect + 4.0).sqrt())).max(BLUNT);
    1.0 / (1.0 / slope + (1.0 / BLUNT - 1.0 / slope) * sine)
}

/// Строка номер `i` матрицы, заданной столбцами: ось мира в осях тела.
#[inline]
pub(crate) fn row(turn: &[V3; 3], i: usize) -> V3 {
    [turn[0][i], turn[1][i], turn[2][i]]
}

/// Вектор мира → вектор тела.
#[inline]
pub(crate) fn into(turn: &[V3; 3], v: &V3) -> V3 {
    [dot3(&turn[0], v), dot3(&turn[1], v), dot3(&turn[2], v)]
}

#[inline]
pub(crate) fn both(a: &V3, b: &V3) -> V6 {
    [a[0], a[1], a[2], b[0], b[1], b[2]]
}

#[inline]
fn add6(to: &mut V6, a: &V6) {
    push6(to, a, 1.0);
}

/// `to += a · by`.
#[inline]
fn mix(to: &mut M6, a: &M6, by: f32) {
    for i in 0..36 {
        to[i] += a[i] * by;
    }
}

#[inline]
fn times(a: &M6, v: &V6) -> V6 {
    let mut out = [0.0; 6];
    for i in 0..6 {
        for k in 0..6 {
            out[i] += a[i * 6 + k] * v[k];
        }
    }
    out
}

/// `v·a·v` для сдвига вдоль `v`.
#[inline]
fn quadratic(a: &M6, v: &V3) -> f32 {
    (0..3).map(|i| v[i] * (a[i * 6] * v[0] + a[i * 6 + 1] * v[1] + a[i * 6 + 2] * v[2])).sum()
}

/// Симметричная матрица `xx, yy, zz, yz, zx, xy` на вектор.
#[inline]
pub(crate) fn symmetric(s: &V6, v: &V3) -> V3 {
    [s[0] * v[0] + s[5] * v[1] + s[4] * v[2], s[5] * v[0] + s[1] * v[1] + s[3] * v[2], s[4] * v[0] + s[3] * v[1] + s[2] * v[2]]
}

/// Инерция груза, который движется с телом: масса, Σ m·r и Σ m·r·rᵀ.
fn lump(to: &mut M6, mass: f32, first: &V3, second: &V6) {
    let trace = second[0] + second[1] + second[2];
    for i in 0..3 {
        let (p, q) = ((i + 1) % 3, (i + 2) % 3);
        to[i * 7] += mass;
        // сила m·ω×r и момент r×m·v
        to[i * 6 + 3 + p] += first[q];
        to[i * 6 + 3 + q] -= first[p];
        to[(3 + i) * 6 + p] -= first[q];
        to[(3 + i) * 6 + q] += first[p];
        to[(3 + i) * 7] += trace - second[i];
        to[(3 + p) * 6 + 3 + q] -= second[i + 3];
        to[(3 + q) * 6 + 3 + p] -= second[i + 3];
    }
}

/// Жёсткость ватерлинии: Σ dA·g·gᵀ, где `g = (n, r × n)` — насколько глубже уйдёт точка среза, если сдвинуть и повернуть тело.
fn stiffness(to: &mut M6, soak: &Soak, up: &V3, by: f32) {
    let twist = cross(&soak.plane_first, up);
    // r × n = N·r
    let n = [[0.0, up[2], -up[1]], [-up[2], 0.0, up[0]], [up[1], -up[0], 0.0]];
    for i in 0..3 {
        let half = symmetric(&soak.plane_second, &n[i]);
        for k in 0..3 {
            to[i * 6 + k] += by * soak.plane * up[i] * up[k];
            to[i * 6 + 3 + k] += by * up[i] * twist[k];
            to[(3 + i) * 6 + k] += by * twist[i] * up[k];
            to[(3 + i) * 6 + 3 + k] += by * dot3(&half, &n[k]);
        }
    }
}

/// Делает среду частью инерции тела и говорит её импульс в неизвестных решателя.
fn absorb(whole: &M6, push: &V6, turn: &[V3; 3], inertia: &mut Inertia) -> V6 {
    let (mut medium, push) = into_unknowns(whole, push, turn, inertia);
    for i in 0..6 {
        medium[i * 7] += 1.0;
    }
    factor(&mut medium);
    inertia.medium = Some(medium);
    push
}

/// Матрица и вектор среды из осей тела — в неизвестные решателя, `T·a·Tᵀ` и `T·v`.
fn into_unknowns(a: &M6, v: &V6, turn: &[V3; 3], inertia: &Inertia) -> (M6, V6) {
    let mut t = [[[0.0f32; 3]; 3]; 2];
    for i in 0..3 {
        for k in 0..3 {
            t[0][i][k] = turn[k][i] * inertia.mass;
            t[1][i][k] = dot3(&inertia.axes[i], &turn[k]) * inertia.spin[i];
        }
    }
    let mut out = [0.0; 36];
    let mut push = [0.0; 6];
    for b in 0..2 {
        for i in 0..3 {
            let left = &t[b][i];
            push[b * 3 + i] = left[0] * v[b * 3] + left[1] * v[b * 3 + 1] + left[2] * v[b * 3 + 2];
            for c in 0..2 {
                let mut half = [0.0f32; 3];
                for (q, half) in half.iter_mut().enumerate() {
                    for p in 0..3 {
                        *half += left[p] * a[(b * 3 + p) * 6 + c * 3 + q];
                    }
                }
                for k in 0..3 {
                    out[(b * 3 + i) * 6 + c * 3 + k] = dot3(&half, &t[c][k]);
                }
            }
        }
    }
    (out, push)
}
