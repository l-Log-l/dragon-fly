//! Верёвки: тянут и никогда не толкают.
//!
//! Верёвка идёт кратчайшим путём в обход блоков ([`crate::taut`]) и скользит по рёбрам без трения, поэтому натянута она одинаково по всей
//! длине. Пока путь короче выданного, её будто нет. Длиннее — она тянет, как пружина: натяжение — жёсткость, умноженная на долю, на
//! которую её растянули. За узел на теле она тянет сразу в обе стороны, и так же давит на всё, что обогнула.
//!
//! Для решателя вся верёвка — одна строка: скорость, с которой укорачивается её путь. Пружина неявная: сила берётся там, где тела окажутся в
//! конце подшага, поэтому канат может быть сколько угодно жёстким. Поперёк себя натянутый канат тоже упругий, и лёгкому телу на нём это
//! важнее всего: для таких прибавляются строки поперёк ([`Group::cord_rows`]).
//!
//! Лебёдка — та же пружина, у которой конец уходит с её скоростью, пока хватает сил; что сверх них, держит тормоз.
//!
//! Веса у самой верёвки нет, друг друга верёвки не замечают, а провисшая считается прямой.

use crate::body::FASTEST;
use crate::group::{price, Desk, Ground, Group, Member};
use crate::heap::{Bench, Stage};
use crate::math::blocks3;
use crate::slots::Id;
use crate::taut::{Bend, Hook as Skip, Path, Space, MOST_LEAP};
use kernel::fixed::{inside_world, sub, Point};
use kernel::rot::Frame;
use kernel::volume::Volume;
use solver::newton::FIRMNESS;
use solver::problem::{Allowed, Problem, Row, MOST_BODIES, MOST_ROWS};
use solver::small::{add3, cross, dot3, length, scaled, sub3, V3, V6};

/// Короче этого верёвка жёстче не становится, блоков: у нулевой длины не было бы предела.
const SHORT: f32 = 0.25;
/// Больше этого верёвки не выдать, блоков: вдоль неё всей нужна земля. А та, что протянулась вдвое дальше, рвётся сама.
pub(crate) const MOST_LENGTH: f32 = 256.0;
/// Сильнее этого верёвки не тянут, Н.
const STRONGEST: f32 = 1e12;
/// Растянутая верёвка гасит рывок: к натяжению прибавляется то, что дала бы нынешняя скорость растяжения за столько секунд.
const DAMPS: f32 = 0.02;
/// Поперёк себя верёвка упруга так слабо, что тело массой в столько раз больше этого не заметит.
const HEAVY: f32 = 20.0;
/// Натянется ли верёвка за подшаг, судят с таким запасом, блоков.
const SOON: f32 = 0.02;
/// Тело дальше этого от верёвки, не считая пути за тик, на неё ещё не смотрит, блоков.
const BESIDE: f32 = 0.5;
/// Натяжение, которое сменилось меньше чем на такую долю, спящих не будит.
const STEADY: f32 = 0.02;
/// Лебёдка, которая за тик выбрала бы меньше, стоит, блоков.
const STOPPED: f32 = 1e-5;

/// За что верёвка закреплена.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Hook {
    /// `None` — за мир или за руку: точка тогда мировая.
    pub body: Option<Id>,
    pub point: Point,
    /// Блок самого крепления: верёвка проходит сквозь него. В координатах тела или мира.
    pub cell: Option<[i32; 3]>,
}

/// Лебёдка.
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Reel {
    /// Блоков в секунду: больше нуля — выбирает, меньше — отпускает. Ноль — держит тормоз.
    pub speed: f32,
    /// С какой силой выбирает, Н. Тормоз держит любую.
    pub most: f32,
    /// Короче и длиннее этого она верёвку не сделает.
    pub range: [f32; 2],
}

impl Reel {
    /// Лебёдка с числами, какие бывают.
    pub(crate) fn tamed(self) -> Reel {
        let number = |c: f32, most: f32| if c.is_finite() { c.clamp(-most, most) } else { 0.0 };
        let least = number(self.range[0], MOST_LENGTH).max(0.0);
        let greatest = if self.range[1].is_nan() { least } else { self.range[1].clamp(least, MOST_LENGTH) };
        Reel { speed: number(self.speed, FASTEST), most: number(self.most, STRONGEST).max(0.0), range: [least, greatest] }
    }
}

impl Default for Reel {
    fn default() -> Self {
        Reel { speed: 0.0, most: 0.0, range: [0.0, f32::INFINITY] }
    }
}

#[derive(Clone, PartialEq, Debug)]
pub struct Cord {
    pub hooks: [Hook; 2],
    /// Сколько верёвки выдано, блоков.
    pub rest: f32,
    /// Сила, с которой она сопротивлялась бы, растянись вдвое, Н.
    pub firmness: f32,
    /// Рвётся от большей силы, Н.
    pub strength: f32,
    pub reel: Reel,
    /// Длина её пути, блоков.
    pub length: f32,
    /// Натяжение: среднее за последний тик и наибольшее, Н.
    pub tension: f32,
    pub strain: f32,
    /// Натяжение в последнем подшаге.
    pub(crate) pull: f32,
    /// На сколько она была растянута, когда тела на ней уснули.
    pub(crate) calm: f32,
    /// На сколько она ушла от места, где её вели в последний раз: сменилось — значит, движется. Меньше нуля — её поправили.
    pub(crate) stray: f32,
    pub(crate) path: Path,
    /// Менялись ли блоки у неё на пути.
    pub(crate) touched: bool,
}

impl Cord {
    /// Тела, за которые она закреплена и на которых лежит.
    pub(crate) fn bodies(&self) -> impl Iterator<Item = Id> + '_ {
        self.hooks.iter().map(|hook| hook.body).chain(self.path.bends.iter().map(|bend| bend.body)).flatten()
    }

    pub fn new(hooks: [Hook; 2], rest: f32) -> Cord {
        Cord {
            hooks,
            rest,
            firmness: 4e8,
            strength: f32::INFINITY,
            reel: Reel::default(),
            length: 0.0,
            tension: 0.0,
            strain: 0.0,
            pull: 0.0,
            calm: 0.0,
            stray: -1.0,
            path: Path::default(),
            touched: true,
        }
    }

    /// Изгибы от первого конца ко второму.
    pub fn bends(&self) -> &[Bend] {
        &self.path.bends
    }

    /// Прокладывает верёвку по этим изгибам: так она шла, когда мир сохраняли.
    pub fn lay(&mut self, bends: Vec<Bend>) {
        self.path = Path { bends, ..Path::default() };
        self.touched = true;
    }

    /// Верёвка с числами, какие бывают; `None` — такой не бывает вовсе.
    pub(crate) fn tamed(mut self) -> Option<Cord> {
        self.reel = self.reel.tamed();
        self.rest = self.rest.min(MOST_LENGTH);
        self.firmness = self.firmness.clamp(1.0, STRONGEST);
        self.sound().then_some(self)
    }

    /// Бывает ли такая верёвка: снимок мог быть испорчен.
    pub(crate) fn sound(&self) -> bool {
        let numbers = [self.rest, self.firmness, self.length, self.tension, self.strain, self.pull, self.calm, self.stray, self.reel.speed];
        numbers.iter().all(|n| n.is_finite())
            && self.rest >= 0.0
            && self.firmness > 0.0
            && self.reel.most >= 0.0
            && self.hooks.iter().all(|hook| inside_world(hook.point))
            && self.path.sound()
    }

    /// Н на блок растяжения.
    fn stiffness(&self) -> f32 {
        self.firmness / self.rest.max(SHORT)
    }

    /// Сколько выберет лебёдка за `time`, если сил ей хватит; меньше нуля — отпустит.
    fn turn(&self, time: f32) -> f32 {
        let Reel { speed, range: [least, greatest], .. } = self.reel;
        if speed > 0.0 {
            (speed * time).min(self.rest - least).max(0.0)
        } else if speed < 0.0 {
            (speed * time).max(self.rest - greatest).min(0.0)
        } else {
            0.0
        }
    }

    /// Сколько выдано после `time` работы лебёдки, если путь теперь такой длины. Натянуть сильнее своей силы она не может.
    fn reeled(&self, time: f32) -> f32 {
        let turn = self.turn(time);
        if turn > 0.0 {
            (self.length - self.reel.most / self.stiffness()).max(self.rest - turn).min(self.rest)
        } else {
            self.rest - turn
        }
    }

    /// Крутится ли лебёдка, а не стоит на тормозе.
    pub(crate) fn winds(&self, time: f32) -> bool {
        (self.reeled(time) - self.rest).abs() > STOPPED
    }
}

/// Как верёвка тянет за одно тело: сила и момент на единицу натяжения.
#[derive(Clone, Copy)]
struct Pull {
    member: usize,
    force: V3,
    torque: V3,
}

/// Верёвка в группе.
pub(crate) struct Strung {
    pub id: Id,
    pub cord: Cord,
    pub ends: [Option<usize>; 2],
    /// Тела группы, рядом с которыми она идёт: своими блоками они могут её задержать.
    pub near: Vec<usize>,
    /// Мир вдоль неё загружен не весь: пока не загрузится, она остаётся на прежних рёбрах.
    pub waits: bool,
    pub snapped: bool,
    /// Крутилась ли в этом тике лебёдка.
    pub winds: bool,
    /// Переданный за тик импульс.
    load: f32,
    /// Кого и как она тянет в этом подшаге, и узлы её пути: чьи они и где.
    pulls: Vec<Pull>,
    knots: Vec<(Option<usize>, Point)>,
    /// Натянута ли она или вот-вот натянется.
    taut: bool,
}

impl Strung {
    pub fn new(id: Id, mut cord: Cord, ends: [Option<usize>; 2], near: Vec<usize>, waits: bool) -> Strung {
        cord.strain = 0.0;
        Strung { id, cord, ends, near, waits, snapped: false, winds: false, load: 0.0, pulls: Vec::new(), knots: Vec::new(), taut: false }
    }

    /// Кого она держит, натянута или нет.
    pub fn held(&self) -> impl Iterator<Item = usize> + '_ {
        self.pulls.iter().map(|pull| pull.member)
    }

    /// Кого она сейчас связывает.
    pub fn ties(&self) -> impl Iterator<Item = usize> + '_ {
        self.pulls.iter().filter(|_| self.taut && !self.snapped).map(|pull| pull.member)
    }

    /// Растяжение, блоков: меньше нуля — провисла.
    pub fn stretch(&self) -> f32 {
        self.cord.length - self.cord.rest
    }

    /// Ведёт её путь туда, где тела и её концы сейчас, и говорит, сколько работы это стоило.
    fn trail(&mut self, ground: &Ground, terrain: Option<&Volume>, members: &[Member], desk: &mut Desk, tick: f32, again: bool) -> u64 {
        let Strung { cord, ends, near, waits, .. } = self;
        let mut effort = price::TOUCH;
        let hooks = [0, 1].map(|i| ends[i].map_or(Frame::WORLD, |i| desk.frames[i]).point(cord.hooks[i].point));
        let land = terrain.unwrap_or(&ground.terrain);
        let mut spaces = Vec::with_capacity(near.len() + 1);
        // рядом бывает целый флот, а до верёвки дотянутся единицы
        let own = |id: Id| cord.path.bends.iter().any(|bend| bend.body == Some(id));
        let line: Vec<Point> = cord.path.knots(hooks, |id| near.iter().find(|&&i| members[i].id == id).map(|&i| desk.frames[i])).map(|(_, at)| at).collect();
        let strays = if line.len() == cord.path.was.len() {
            line.iter().zip(&cord.path.was).map(|(now, was)| length(&blocks3(sub(*now, *was)))).fold(0.0, f32::max)
        } else {
            f32::INFINITY
        };
        let pace = |i: usize| {
            let (velocity, spin) = members[i].own_speed();
            length(&velocity) + length(&spin) * members[i].body.reach
        };
        let sways = ends.iter().flatten().map(|&i| pace(i)).fold(0.0, f32::max);
        let reaches = |i: usize| {
            let body = &members[i].body;
            // провисшую смотрят раз за тик
            let room = body.reach + strays + 2.0 * (pace(i) + sways) * tick + BESIDE;
            line.windows(2).any(|pair| {
                let (from, to) = (blocks3(sub(pair[0], body.at)), blocks3(sub(pair[1], body.at)));
                let way = sub3(&to, &from);
                let part = (-dot3(&from, &way) / dot3(&way, &way).max(1e-9)).clamp(0.0, 1.0);
                length(&add3(&from, &scaled(&way, part))) < room
            })
        };
        for &i in near.iter().filter(|&&i| !members[i].body.is_being() && (ends.contains(&Some(i)) || own(members[i].id) || reaches(i))) {
            let id = members[i].id;
            let was = cord.path.seen.iter().find(|(seen, _)| *seen == id).map_or(desk.frames[i], |(_, was)| *was);
            spaces.push(Space { body: Some(id), volume: &members[i].body.volume, was, now: desk.frames[i] });
        }
        // последнее слово за миром: корабль может прижать к нему верёвку, а мир с места не сойдёт
        spaces.push(Space { body: None, volume: land, was: Frame::WORLD, now: Frame::WORLD });
        if !*waits {
            let skip: Vec<Skip> = cord.hooks.iter().filter_map(|hook| Some((hook.body, hook.cell?))).collect();
            let still = again && cord.path.bends.iter().all(|bend| spaces.iter().any(|s| s.body == bend.body && bend.rib.stands(s.volume, &ground.blocks)));
            if !still && (cord.touched || again || !cord.path.glide(&mut desk.loom, hooks, &spaces, &ground.blocks)) {
                let leaps = [(hooks[0], cord.path.was.first()), (hooks[1], cord.path.was.last())];
                if leaps.iter().any(|(now, was)| was.is_some_and(|was| (0..3).any(|k| (now[k] - was[k]).abs() > MOST_LEAP))) {
                    // тело переставили: вести верёвку следом через полмира незачем
                    cord.path = Path::default();
                }
                cord.path.follow(&mut desk.loom, hooks, &spaces, &ground.blocks, &skip, cord.touched);
                cord.touched = false;
                effort += desk.loom.cells as u64 * price::CELL;
            }
        }
        effort
    }

    /// Где верёвка теперь идёт, какой она длины и кого тянет. Возвращает, сколько это стоило.
    fn lead(&mut self, ground: &Ground, terrain: Option<&Volume>, members: &[Member], desk: &mut Desk, [time, tick]: [f32; 2], again: bool) -> u64 {
        // провисшей хватает взгляда в начале тика и в конце, а натянутая скользит каждый подшаг
        let effort = if desk.first || self.taut || self.cord.touched { self.trail(ground, terrain, members, desk, tick, again) } else { price::TOUCH };
        let Strung { cord, ends, near, knots, pulls, taut, .. } = self;
        let hooks = [0, 1].map(|i| ends[i].map_or(Frame::WORLD, |i| desk.frames[i]).point(cord.hooks[i].point));
        // узлы и длина; сила у каждого — разность направлений к соседям
        let member = |id: Id| near.iter().copied().find(|&i| members[i].id == id);
        knots.clear();
        knots.extend(cord.path.knots(hooks, |id| member(id).map(|i| desk.frames[i])).map(|(body, at)| (body.and_then(member), at)));
        let last = knots.len() - 1;
        (knots[0].0, knots[last].0) = (ends[0], ends[1]);
        pulls.clear();
        cord.length = 0.0;
        let mut before = [0.0; 3];
        for (i, &(who, at)) in knots.iter().enumerate() {
            let way = knots.get(i + 1).map_or([0.0; 3], |(_, next)| blocks3(sub(*next, at)));
            let far = length(&way);
            cord.length += far;
            let after = if far > 1e-6 { scaled(&way, 1.0 / far) } else { [0.0; 3] };
            if let Some(member) = who {
                let force = sub3(&after, &before);
                let torque = cross(&blocks3(sub(at, members[member].body.at)), &force);
                match pulls.iter_mut().find(|pull| pull.member == member) {
                    Some(pull) => (pull.force, pull.torque) = (add3(&pull.force, &force), add3(&pull.torque, &torque)),
                    None => pulls.push(Pull { member, force, torque }),
                }
            }
            before = after;
        }
        // как быстро она натягивается: удлиняется сама и укорачивается лебёдкой
        let speed: f32 = pulls.iter().map(|pull| {
            let (velocity, spin) = members[pull.member].own_speed();
            -dot3(&pull.force, &velocity) - dot3(&pull.torque, &spin)
        }).sum();
        *taut = cord.length + (1.5 * speed.max(0.0) + 2.0 * ground.gravity.abs() * time) * time + SOON > cord.rest - cord.turn(time).max(0.0);
        effort
    }
}

/// Строка верёвки в задаче.
#[derive(Clone, Copy)]
pub(crate) struct Tug {
    pub cord: usize,
    pub row: usize,
}

impl Stage {
    /// Строка верёвки: импульс, который укорачивает её путь. И по две на отрезок, если поперёк он держит тело сильнее, чем оно само себя.
    pub(crate) fn cord_rows(&self, bench: &mut Bench, index: usize, time: f32) {
        let strung = &self.cords[index];
        let cord = &strung.cord;
        // кого она тянет сильнее всего, те и решаются с ней вместе; остальных на ней больше четырёх не бывает почти никогда
        let mut order: Vec<&Pull> = strung.pulls.iter().filter(|pull| bench.seat[pull.member] != u32::MAX).collect();
        order.sort_by(|a, b| dot3(&b.force, &b.force).total_cmp(&dot3(&a.force, &a.force)).then(a.member.cmp(&b.member)));
        order.truncate(MOST_BODIES);
        let seats: Vec<u32> = order.iter().map(|pull| bench.seat[pull.member]).collect();
        let own = |line: &dyn Fn(&Pull) -> (V3, V3)| -> f32 {
            let moved = strung.pulls.iter().filter(|pull| bench.seat[pull.member] == u32::MAX);
            moved.map(|pull| {
                let ((velocity, spin), (force, torque)) = (self.members[pull.member].own_speed(), line(pull));
                dot3(&force, &velocity) + dot3(&torque, &spin)
            }).sum()
        };
        let row = |line: &dyn Fn(&Pull) -> (V3, V3)| -> Vec<V6> {
            order.iter().map(|pull| {
                let (force, torque) = line(pull);
                self.swift[pull.member].inertia.row(&force, &torque)
            }).collect()
        };
        let pulls = |pull: &Pull| (pull.force, pull.torque);
        let mut arms = row(&pulls);
        let felt = Problem::felt_mass(&arms);
        // оба конца на одном теле: тянуть ей некого
        if felt > 1e12 {
            return;
        }
        let stiffness = cord.stiffness();
        // через столько секунд натяжение станет таким, какого требует нынешнее растяжение
        let ahead = time + if strung.stretch() > 0.0 { DAMPS } else { 0.0 };
        let firm = time * ahead * stiffness;
        let along = own(&pulls);
        let pull = |target: f32, last: f32, high: f32| Row::spring(target - along, firm, felt * FIRMNESS, last, 0.0, high);
        // лебёдка тянет не сильнее своей силы, а больший груз держит тормоз: он начинается там, где она сдалась
        let turn = cord.turn(time);
        let most = if turn > 0.0 { cord.reel.most } else { f32::INFINITY };
        let last = cord.pull * time;
        let mut rows = vec![pull(strung.stretch() / ahead + turn / time, last.min(most * time), most * time)];
        if most < f32::INFINITY {
            arms.extend_from_within(..);
            rows.push(pull((strung.stretch() - most / stiffness) / ahead, (last - most * time).max(0.0), f32::INFINITY));
        }
        let own_rows = rows.len();

        // поперёк: сдвинешь узел вбок — и натяжение вернёт его назад
        if cord.pull > 0.0 {
            let mut sways: Vec<(f32, usize, f32)> = Vec::new();
            for (i, pair) in strung.knots.windows(2).enumerate() {
                let lightest = pair.iter().filter_map(|(who, _)| who.filter(|&w| bench.seat[w] != u32::MAX)).map(|w| 1.0 / self.swift[w].inertia.mass.powi(2)).fold(f32::INFINITY, f32::min);
                let firm = time * time * cord.pull / length(&blocks3(sub(pair[1].1, pair[0].1))).max(1e-3);
                if pair[0].0 != pair[1].0 && firm * HEAVY > lightest {
                    sways.push((firm / lightest, i, firm));
                }
            }
            sways.sort_by(|a, b| b.0.total_cmp(&a.0).then(a.1.cmp(&b.1)));
            for &(_, i, firm) in sways.iter().take((MOST_ROWS - own_rows) / 2) {
                let [(a, from), (b, to)] = [strung.knots[i], strung.knots[i + 1]];
                let way = blocks3(sub(to, from));
                let one = if way[1].abs() < 0.7 * length(&way) { [0.0, 1.0, 0.0] } else { [1.0, 0.0, 0.0] };
                let side = cross(&way, &one);
                let side = scaled(&side, 1.0 / length(&side).max(1e-9));
                let up = cross(&side, &way);
                for line in [side, scaled(&up, 1.0 / length(&up).max(1e-9))] {
                    let across = |pull: &Pull| {
                        let mut sum = ([0.0; 3], [0.0; 3]);
                        for (who, at, sign) in [(a, from, -1.0f32), (b, to, 1.0)] {
                            if who == Some(pull.member) {
                                let force = scaled(&line, sign);
                                let arm = blocks3(sub(at, self.members[pull.member].body.at));
                                sum = (add3(&sum.0, &force), add3(&sum.1, &cross(&arm, &force)));
                            }
                        }
                        sum
                    };
                    let arm = row(&across);
                    rows.push(Row::spring(-own(&across), firm, Problem::felt_mass(&arm) * FIRMNESS, 0.0, f32::NEG_INFINITY, f32::INFINITY));
                    arms.extend(arm);
                }
            }
        }
        for (i, a) in seats.iter().enumerate() {
            bench.ties.extend(seats[i + 1..].iter().map(|b| (*a.min(b), *a.max(b))));
        }
        let first = bench.problem.rows.len();
        bench.tugs.extend((0..own_rows).map(|k| Tug { cord: index, row: first + k }));
        bench.problem.add(Allowed::Ranges, &seats, &rows, &arms);
    }
}

impl Group {
    /// Ведёт верёвки за телами и будит тех, за кого они потянули иначе. `again` — в этом подшаге тела стоят, где и стояли, но что-то
    /// сломалось.
    pub(crate) fn string(&mut self, ground: &Ground, desk: &mut Desk, time: f32, again: bool) {
        let mut woken = Vec::new();
        let Group { cords, members, terrain, effort, time: tick, .. } = self;
        for strung in cords.iter_mut().filter(|s| !s.snapped) {
            *effort += strung.lead(ground, terrain.as_ref(), members, desk, [time, *tick], again);
            // спящих она держит с той же силой, с какой они уснули, иначе будит
            let gone = strung.stretch().max(0.0) - strung.cord.calm;
            let change = if gone.abs() > STEADY * strung.cord.calm { strung.cord.stiffness() * gone } else { 0.0 };
            for pull in strung.pulls.iter().filter(|_| change != 0.0) {
                let body = &members[pull.member].body;
                if body.asleep() && body.rouses(&[scaled(&pull.force, change), scaled(&pull.torque, change)]) {
                    woken.push(body.bed);
                }
            }
        }
        self.lift_beds(woken);
    }

    /// Тик кончился не там, где на верёвки смотрели в последний раз: дальше их видно и помнят уже такими.
    pub(crate) fn settle_cords(&mut self, ground: &Ground, desk: &mut Desk) {
        if self.cords.is_empty() {
            return;
        }
        desk.frames.clear();
        desk.frames.extend(self.members.iter().map(|m| m.body.frame()));
        let Group { cords, members, terrain, effort, time, .. } = self;
        for strung in cords.iter_mut().filter(|s| !s.snapped) {
            *effort += strung.trail(ground, terrain.as_ref(), members, desk, *time, false);
        }
    }

    /// Запоминает натяжение и рвёт перетянутые верёвки.
    pub(crate) fn tension(&mut self, desk: &Desk, time: f32) {
        // между тем, что не движется, её держит само растяжение
        for strung in &mut self.cords {
            strung.cord.pull = strung.cord.stiffness() * strung.stretch().max(0.0);
        }
        desk.tugged.iter().for_each(|(tug, _)| self.cords[tug.cord].cord.pull = 0.0);
        desk.tugged.iter().for_each(|(tug, push)| self.cords[tug.cord].cord.pull += push / time);
        for strung in self.cords.iter_mut().filter(|strung| !strung.snapped) {
            let cord = &mut strung.cord;
            strung.load += cord.pull * time;
            cord.strain = cord.strain.max(cord.pull);
            strung.snapped = cord.pull > cord.strength;
        }
    }

    /// Лебёдки: тела уже сдвинулись, и видно, сколько каждая успела выбрать.
    pub(crate) fn wind(&mut self, time: f32) {
        let Group { cords, members, .. } = self;
        for strung in cords.iter_mut().filter(|strung| strung.cord.reel.speed != 0.0 && !strung.snapped) {
            let frame = |id: Id| strung.near.iter().find(|&&i| members[i].id == id).map(|&i| members[i].body.frame());
            let hooks = [0, 1].map(|i| strung.ends[i].map_or(Frame::WORLD, |i| members[i].body.frame()).point(strung.cord.hooks[i].point));
            let mut last = None;
            let mut length = 0.0;
            for (_, at) in strung.cord.path.knots(hooks, frame) {
                length += last.replace(at).map_or(0.0, |last| solver::small::length(&blocks3(sub(at, last))));
            }
            let cord = &mut strung.cord;
            cord.length = length;
            strung.winds |= cord.winds(time);
            cord.rest = cord.reeled(time);
        }
    }

    /// Итог тика: среднее натяжение за прожитое время.
    pub(crate) fn unstring(&mut self, lived: f32) {
        for strung in &mut self.cords {
            strung.cord.tension = strung.load / lived;
        }
    }

    /// Как силы верёвок меняются от поворота тел за подшаг: момент на единицу поворота, см. [`Group::stiffen`].
    pub(crate) fn cord_forces(&self) -> impl Iterator<Item = (usize, Point, V3)> + '_ {
        self.cords.iter().filter(|s| !s.snapped && s.cord.pull > 0.0).flat_map(|strung| {
            strung.knots.iter().enumerate().filter_map(move |(i, &(who, at))| {
                let toward = |other: Option<&(Option<usize>, Point)>| other.map_or([0.0; 3], |(_, to)| {
                    let way = blocks3(sub(*to, at));
                    scaled(&way, strung.cord.pull / length(&way).max(1e-6))
                });
                let before = i.checked_sub(1).and_then(|i| strung.knots.get(i));
                Some((who?, at, add3(&toward(before), &toward(strung.knots.get(i + 1)))))
            })
        })
    }
}
