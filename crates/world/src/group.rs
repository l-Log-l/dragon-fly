//! Группа тел, которые за тик могут встретиться, и её подшаги.
//!
//! Скорости в подшаге решаются дважды. Первый ответ двигает тела: связи в нём ещё и исправляют углубления и расхождения
//! шарниров. Второй становится скоростью тел: исправлений в нём нет, поэтому они никого не разгоняют, зато есть отскок.
//! Матрица у обоих решений обычно одна.

use crate::body::{Being, Body, Swift};
use crate::cord::{Strung, Tug};
use crate::joint::{Axis, Drive, Joint};
use crate::math::{blocks, blocks3, columns, turned};
use crate::medium::{Media, Place, Sea, Wade};
use crate::pool::Team;
use crate::route::Route;
use crate::rubble::Rubble;
use crate::slots::{Id, WALL};
use crate::smash::{Scene, Smashed, Wear, CRUMBLE, ROUNDS};
use crate::taut::Loom;
use crate::world::{wider, CALM, REST};
use kernel::contact::{find, hold, Fence, Known, Limits, Relative, Scratch, Touch, SKIN};
use kernel::fixed::{add, from_block, sub, Point, BLOCK, UNITS};
use kernel::mass::Weights;
use kernel::rot::{Frame, Quat};
use kernel::section::{cell, Blocks, Rows};
use kernel::support::{Spot, Support, DEPTH, FAR, PLACE};
use kernel::volume::Volume;
use solver::laws::{judge, outside};
use solver::newton::{Report, Settings, Solver, FIRMNESS, GIVE};
use solver::problem::{Allowed, Problem, Row};
use solver::small::{add3, cross, dot3, length, scaled, sub3, V3, V6};
use std::collections::BTreeMap;

/// Блок такой прочности, кДж, не сломает ничто: бедрок, барьер.
pub const FOREVER: f32 = 1e9;

/// Из чего сделан блок.
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Material {
    /// У пары — меньшее из двух: лёд скользит с чем угодно.
    pub friction: f32,
    /// Доля скорости, возвращаемая при ударе; у пары — большая: слизь пружинит с чем угодно.
    pub bounce: f32,
    /// Сколько держит липкая грань, кПа; у пары — большее. Держит только у состояний с [`kernel::section::Block::sticky`]. Меньше нуля —
    /// к такому не липнет ничего.
    pub stick: f32,
    /// кДж, которые поглощает блок, разрушаясь. От [`FOREVER`] и больше — не ломается никогда.
    pub strength: f32,
}

impl Default for Material {
    fn default() -> Self {
        Material { friction: 0.7, bounce: 0.0, stick: 0.0, strength: f32::MAX }
    }
}

/// Стена границы мира: вдоль неё скользят, как и существа.
const SMOOTH: Material = Material { friction: 0.0, bounce: 0.0, stick: 0.0, strength: f32::INFINITY };

/// Общее для всех групп; за тик не меняется.
#[derive(Default)]
pub(crate) struct Ground {
    pub terrain: Volume,
    /// Граница мира, какой её поставила игра, и край, за который не выйти, даже оказавшись снаружи неё.
    pub fences: [Fence; 2],
    pub blocks: Blocks,
    pub weights: Weights,
    pub materials: Vec<Material>,
    pub media: Media,
    pub gravity: f32,
    /// Как [`crate::Settings::effort`].
    pub effort: f32,
    /// Проверять законы после каждого решения.
    pub laws: bool,
    /// Ломаются ли блоки от ударов.
    pub breaks: bool,
    /// Как [`crate::Settings::heights`].
    pub heights: [i32; 2],
    /// Прочность самого слабого материала, Дж.
    pub weakest: f32,
    /// Трещины: чей блок (0 — рельефа), какой и сколько в него вложено.
    pub wear: BTreeMap<(Id, [i32; 3]), Wear>,
    /// Обломки прошлых тиков.
    pub rubble: Rubble,
    /// Блоки, которые удар не ломает: чья секция (0 — рельефа), какая и какие в ней клетки.
    pub spared: BTreeMap<(Id, [i32; 3]), Rows>,
}

impl Ground {
    /// Есть ли в этой коробке мира стена границы.
    pub fn walled(&self, [low, high]: &[Point; 2]) -> bool {
        self.fences.iter().any(|fence| fence.crosses(low, high))
    }

    /// Под защитой ли этот блок.
    pub fn spares(&self, of: Id, block: [i32; 3]) -> bool {
        !self.spared.is_empty() && self.spared.get(&(of, block.map(|c| c >> 4))).is_some_and(|rows| rows[((block[1] & 15) << 4 | block[2] & 15) as usize] >> (block[0] & 15) & 1 == 1)
    }
}

/// Удар двух тел за тик: они сошлись быстрее, чем [`HARD`]. Место и скорость — у самого сильного из касаний, импульс и энергия — у всех
/// вместе.
#[derive(Clone, Copy, PartialEq, Debug, Default)]
pub struct Hit {
    pub a: Id,
    /// `None` — рельеф, [`WALL`] — граница мира.
    pub b: Option<Id>,
    pub block_a: [i32; 3],
    pub block_b: [i32; 3],
    pub point: Point,
    /// От `b` к `a`.
    pub normal: V3,
    /// кг·блок/с
    pub impulse: f32,
    pub speed: f32,
    /// Сколько энергии удар отнял у тел за тик, Дж: и той, что ушла в сломанные блоки.
    pub energy: f32,
}

/// Путь тела за подшаг, блоков. Не больше запаса поиска касаний: пройти сквозь стену нельзя ни с какой скоростью.
pub(crate) const STRIDE: f32 = 0.25;
/// Поворот за подшаг, радиан.
pub(crate) const SWING: f32 = 0.5;
/// Доля ошибки положения, исправляемая за подшаг, и наибольшая скорость исправления.
const MEND: f32 = 0.25;
const MEND_SPEED: f32 = 4.0;
/// Ближе этого тела касаются.
const NEAR: f32 = 1.0 / 1024.0;
/// Столько раз за подшаг касания ищутся заново, если что-то сломалось. Дальше сломанное только выбывает, а то, что за ним открылось, тело
/// встретит в следующем подшаге. Во что оно за этот подшаг успеет войти наполовину, то сломает [`Group::plow`].
const SEARCHES: u32 = 3;
/// Медленнее этого не отскакивают и об ударе не сообщают, блоков в секунду.
pub(crate) const HARD: f32 = 1.0;
/// Ускорение, при котором плавающее тело ещё не в покое, блоков/с²: в крайней точке качки скорость тоже ноль.
const SWAY: f32 = 0.01;
/// Точность связей при сдвиге, блоков в секунду. За подшаг это меньше 1/1000 блока, и следующий подшаг это исправит: место
/// тела меряется заново, а нагрузку связь уже помнит.
const SLACK: f32 = 0.05;
/// Столько касаний с одной нормалью решаются все: искать среди них лишние дороже.
const FEW: usize = 4;
/// Столько раз уточняется, какой силой прижато трение.
const PRESSES: u32 = 2;
/// Доля импульса, которую связь помнит дальше, когда группе пора ослабить связи: раз в [`crate::world::FADES`] тиков.
///
/// Шарнир и опора могут давить друг на друга сколь угодно сильно: пара сил равна нулю, тело стоит, и сама она не пройдёт.
/// Остаётся такая пара от удара. Нужный импульс решение тут же вернёт, а лишний уйдёт за секунду.
const FADE: f32 = 0.25;

/// Мёд подтягивает схваченное, пока между ними видна щель: за секунду она становится меньше во столько раз, что её не видно. Доля в секунду.
const DRAW: f32 = 8.0;
/// Коснувшись липкого углом или ребром, а не гранью, вещь держится за пятно такой площади, блоков²: восьмушка на восьмушку.
const SPECK: f32 = 1.0 / 64.0;
/// Липкое видно дальше своей формы, а угол о том не знает: с такого расстояния хватает и он, блоков, — и до такого потом тянется.
const REACH: f32 = 1.0 / 8.0;
const STRETCH: f32 = 3.0 / 16.0;

/// Трение качения: момент на единицу силы прижатия, в долях плеча. Столько же у автомобильной шины.
const ROLL: f32 = 0.01;
/// Большую кучу не решают точнее, чем до стольких блоков в секунду, а когда в среднем она медленнее [`SLOW`] — ложится, — проходов
/// дают вдвое больше.
const LOOSE: f32 = 0.003;
const SLOW: f32 = 0.03;
/// Точных шагов на такую кучу при сдвиге: ошибку в положении всё равно исправит следующий подшаг, см. [`SLACK`].
const SHIFTS: u32 = 2;

/// Цена работы, наносекунды быстрого ядра.
///
/// Предел на тик меряется операциями, а не часами: иначе повтор на другой машине разошёлся бы. Цены сняты на падающих холмах, кучах и
/// машинах; настоящее время тяжёлого тика от посчитанного по ним отличается меньше чем на треть.
pub(crate) mod price {
    /// Приложить угол к чужой грани, см. [`kernel::contact::Scratch::effort`].
    pub const LOOK: u64 = 30;
    pub const TOUCH: u64 = 200;
    /// Проверить, нужно ли касание, см. [`kernel::support`].
    pub const CHOOSE: u64 = 150;
    /// Посмотреть, прижаты ли блоки в точке пятна, и разделить удар между прижатыми.
    pub const SCAN: u64 = 80;
    pub const SPOT: u64 = 180;
    /// Просмотреть секцию рядом с чужим телом и проверить, не внутри ли него середина её блока, см. [`crate::plow`].
    pub const SHEET: u64 = 300;
    pub const POINT: u64 = 10;
    /// Найти углы секции заново, когда в ней что-то сломалось.
    pub const TORN: u64 = 25_000;
    /// Клетка корпуса, если отсеки пришлось искать заново.
    pub const CELL: u64 = 25;
    /// Тело в подшаге и строка задачи, пока её строят и читают; сколько стоит само решение, говорит [`solver::newton::Report::effort`].
    pub const BODY: u64 = 400;
    pub const ROW: u64 = 80;
}

pub(crate) struct Member {
    pub id: Id,
    pub body: Body,
    /// Стоит на месте весь тик: вокруг него мир ещё не загружен или его держит игра.
    pub waits: bool,
    pub route: Route,
    /// Есть ли рядом то, чего тело может коснуться.
    pub meets: bool,
    /// Рядом есть жидкость.
    pub wet: bool,
    pub sea: Sea,
    /// Номер связной кучи в последнем подшаге.
    pub island: u32,
}

impl Member {
    pub(crate) fn moves(&self) -> bool {
        self.body.is_free() && !self.waits && !self.body.asleep()
    }

    /// Скорость, с которой тело движется само: у стоящих и спящих — ноль.
    pub(crate) fn own_speed(&self) -> (V3, V3) {
        if self.waits || self.body.asleep() {
            ([0.0; 3], [0.0; 3])
        } else {
            (self.body.velocity, self.body.spin)
        }
    }
}

/// Что помнится о касаниях пары между подшагами: имена и импульсы.
#[derive(Default, Clone)]
pub(crate) struct Memory {
    pub known: Vec<Known>,
    pub pushes: Vec<V3>,
    pub time: f32,
}

impl Memory {
    /// Забывает всё, но место под списки оставляет.
    fn clear(&mut self) {
        self.known.clear();
        self.pushes.clear();
        self.time = 0.0;
    }
}

pub(crate) struct Pair {
    pub a: usize,
    pub b: Option<usize>,
    pub memory: Memory,
    /// Удары этой пары за тик: место в [`Group::hits`] и энергия самого сильного касания. Второй — о стену границы мира.
    pub hits: [Option<(u32, f32)>; 2],
}

pub(crate) struct Link {
    pub id: Id,
    pub joint: Joint,
    pub a: Option<usize>,
    pub b: Option<usize>,
    /// Импульс и момент импульса, переданные за тик, в осях мира.
    pub load: [V3; 2],
    pub broken: bool,
}

#[derive(Clone, Copy, Default, Debug, PartialEq)]
pub struct Tally {
    pub substeps: u32,
    pub contacts: u32,
    pub solves: u32,
    pub factorings: u32,
    pub guesses: u32,
    pub sweeps: u32,
    /// Решений, которые не сошлись.
    pub unsolved: u32,
    /// Наибольшая ошибка ответа сверх неизбежного округления, блоков в секунду. Считается при включённых законах.
    pub worst: f64,
    /// Сколько раз ответ нарушил закон.
    pub broken: u32,
    /// Как глубоко тела вошли друг в друга там, где глубже всего, блоков.
    pub deepest: f32,
}

impl Tally {
    pub fn add(&mut self, other: &Tally) {
        self.substeps += other.substeps;
        self.contacts += other.contacts;
        self.solves += other.solves;
        self.factorings += other.factorings;
        self.guesses += other.guesses;
        self.sweeps += other.sweeps;
        self.unsolved += other.unsolved;
        self.worst = self.worst.max(other.worst);
        self.broken += other.broken;
        self.deepest = self.deepest.max(other.deepest);
    }
}

#[derive(Default)]
pub(crate) struct Group {
    pub members: Vec<Member>,
    pub pairs: Vec<Pair>,
    pub links: Vec<Link>,
    pub cords: Vec<Strung>,
    pub substeps: u32,
    /// Пора ослабить связи: см. [`FADE`].
    pub fades: bool,
    pub time: f32,
    pub hits: Vec<Hit>,
    /// Свой рельеф: появляется, когда группа что-то в нём сломала.
    pub terrain: Option<Volume>,
    /// Секции, где после поломки углы ещё не найдены заново: чья, как в [`crate::smash`], и какая.
    pub torn: Vec<(u32, [i32; 3])>,
    pub smashed: Vec<Smashed>,
    /// Обломки этого тика.
    pub rubble: Rubble,
    /// Работа, вложенная за тик в блоки, которые выдержали.
    pub dents: BTreeMap<(Id, [i32; 3]), Wear>,
    /// Сколько уже посчитано за тик, в ценах [`price`].
    pub effort: u64,
    pub tally: Tally,
    /// Расчёт оборвался на ошибке: тела остались, где были.
    pub failed: bool,
}

pub(crate) struct Contact {
    pub pair: usize,
    /// Место в памяти пары.
    slot: usize,
    pub a: usize,
    pub b: Option<usize>,
    /// Не рельеф, а стена границы мира.
    pub wall: bool,
    /// Номер нормали и отскока у этой пары: из касаний с одним номером держат только крайние. Липкие — со своим номером.
    way: usize,
    pub normal: V3,
    /// Две оси поперёк неё.
    pub side: [V3; 2],
    pub point: Point,
    pub blocks: [[i32; 3]; 2],
    pub gap: f32,
    friction: f32,
    bounce: f32,
    /// Сила, с которой держит липкое, Н. 0 — обычное касание.
    glue: f32,
    /// Липкое схватило. Налетевшее быстро оно не ловит: сперва удар.
    stuck: bool,
    /// Ближе этого липкое к себе уже не тянет: щели не видно.
    film: f32,
    /// Скорость сближения до подшага.
    pub approach: f32,
    /// Скорость, с которой поверхности скользили друг по другу до подшага.
    pub slip: f32,
    /// Сколько работы выдержит слабый из двух блоков, пока цел, Дж.
    bears: f32,
    /// Одно из двух тел [бережёт](crate::body::Body::gentle) и себя, и другое.
    gentle: bool,
    /// Скользит, а сила такая, что блоку под этой точкой её одному не вынести.
    pub grinds: bool,
    /// Импульс прошлого подшага.
    start: V3,
    /// Он же, а после решения — нынешний.
    push: V3,
    /// Его доля вдоль нормали.
    pub load: f32,
    /// Импульс трения за этот подшаг.
    pub drag: V3,
    known: bool,
    /// Сила прижатия, по которой взят предел трения.
    press: f32,
    pub touches: bool,
}

/// Строка шарнира в задаче.
#[derive(Clone, Copy)]
struct Strut {
    link: usize,
    /// Замок, нижний предел, верхний предел, привод; ось.
    kind: usize,
    axis: usize,
    row: usize,
    /// Насколько ось не на месте или сколько осталось до предела.
    error: f32,
}

/// Рабочее место потока: списки не освобождаются между группами.
#[derive(Default)]
pub(crate) struct Desk {
    /// К кому обратиться за помощью с большой группой.
    pub team: Option<Team>,
    pub tools: Tools,
    list: Vec<usize>,
    parts: Vec<Part>,
    pub frames: Vec<Frame>,
    pub swift: Vec<Swift>,
    wades: Vec<Option<Wade>>,
    /// Отклик шарниров на поворот каждого тела.
    bends: Vec<[f32; 6]>,
    pub contacts: Vec<Contact>,
    /// Что пары помнили до подшага и у каких пар это уже сохранено: подшаг, где что-то сломалось, считается заново.
    olds: Vec<Memory>,
    kept: Vec<bool>,
    order: Vec<usize>,
    pub loom: Loom,
    /// Строки верёвок в этой задаче и найденные для всех верёвок импульсы.
    pub tugs: Vec<Tug>,
    pub tugged: Vec<(Tug, f32)>,
    /// Моторы существ в этой задаче — кто и первая из трёх строк — и найденные для всех импульсы.
    wills: Vec<(usize, usize)>,
    willed: Vec<(usize, V3)>,
    /// Импульс, с которым мир за тик надавил на каждое тело, если это существо, и сколько энергии в него вложили налетевшие.
    pressed: Vec<V3>,
    bruises: Vec<Bruise>,
    support: Support,
    spots: Vec<Spot>,
    chosen: Vec<u32>,
    pub root: Vec<u32>,
    heaps: Heaps,
    /// Место тела в нынешней задаче; [`u32::MAX`] — его в ней нет.
    pub seat: Vec<u32>,
    /// Тела нынешней задачи: их места в `heaps.bodies`.
    crew: std::ops::Range<usize>,
    pub ties: Vec<(u32, u32)>,
    struts: Vec<Strut>,
    /// Найденное для строк всех шарниров: импульс, от которого считать дальше, и переданный за подшаг.
    held: Vec<(Strut, f32, f32)>,
    masses: Vec<f32>,
    arms: Vec<V6>,
    rows: Vec<Row>,
    speeds: Vec<f32>,
    /// Точки отсчёта до первого решения.
    before: Vec<f32>,
    /// Первый ли это подшаг тика.
    pub first: bool,
    /// Скорости, с которыми тела проживут подшаг.
    pub moves: Vec<(V3, V3)>,
    pub settled: Vec<(V3, V3)>,
    /// Какими стали бы скорости без касаний и шарниров.
    pub loose: Vec<(V3, V3)>,
    pub scene: Scene,
    y: Vec<V6>,
    pub problem: Problem,
    solver: Solver,
}

/// Энергия, вложенная за тик в существо: вся и та, что от самого тяжёлого из ударов, — и от кого он.
#[derive(Clone, Copy, Default)]
struct Bruise {
    energy: f32,
    most: f32,
    by: Option<Id>,
}

/// Что в какой куче: корень кучи и номер — тела, шарниры, верёвки, а у касаний — отрезок касаний одной пары.
#[derive(Default)]
struct Heaps {
    bodies: Vec<(u32, u32)>,
    links: Vec<(u32, u32)>,
    cords: Vec<(u32, u32)>,
    contacts: Vec<(u32, (u32, u32))>,
}

/// Где в списке, собранном по кучам, лежит эта.
fn of_heap<T>(list: &[(u32, T)], heap: u32) -> std::ops::Range<usize> {
    let from = list.partition_point(|(root, _)| *root < heap);
    from..from + list[from..].partition_point(|(root, _)| *root == heap)
}

impl Group {
    /// Проживает тик. Если работы в нём больше, чем [`Ground::effort`], проживает только его начало: крушение идёт медленнее, зато
    /// игра вокруг не ждёт.
    pub fn run(&mut self, ground: &Ground, desk: &mut Desk) {
        let time = self.time / self.substeps as f32;
        let limit = (ground.effort * self.time * 1e9) as u64;
        let first: Vec<_> = self.members.iter().map(|m| (m.body.velocity, m.body.spin)).collect();
        desk.pressed.clear();
        desk.pressed.resize(self.members.len(), [0.0; 3]);
        desk.bruises.clear();
        desk.bruises.resize(self.members.len(), Bruise::default());
        let mut done = 0;
        while done < self.substeps && (done == 0 || self.effort < limit) {
            desk.first = done == 0;
            if !self.substep(ground, desk, time, limit) {
                break;
            }
            done += 1;
        }
        self.tally.substeps = done;
        let lived = if done < self.substeps { time * done as f32 } else { self.time };
        if done > 0 {
            self.roll(desk, lived / time);
            for link in &mut self.links {
                [link.joint.force, link.joint.torque] = link.load.map(|sum| scaled(&sum, 1.0 / lived));
            }
            self.unstring(lived);
            for (i, member) in self.members.iter_mut().enumerate().filter(|(_, m)| m.body.is_being() && m.moves()) {
                let (at, mass, speed) = (member.body.frame().at, member.body.mass(), member.body.velocity);
                let Being { from, way, load, strayed, bruise, by, .. } = &mut member.body.being;
                *load = scaled(&desk.pressed[i], 1.0 / lived);
                *strayed = sub3(&blocks3(sub(at, from.at)), &scaled(way, lived));
                // что ушло в разгон, то не ранит
                let rush = |speed: &V3| mass / 2.0 * dot3(&sub3(speed, way), &sub3(speed, way));
                *bruise = (desk.bruises[i].energy - (rush(&speed) - rush(&first[i].0)).max(0.0)).max(0.0);
                *by = desk.bruises[i].by.filter(|_| *bruise > 0.0);
            }
        }
        for (member, first) in self.members.iter_mut().zip(first) {
            let body = &mut member.body;
            let speed = body.pace(&body.velocity, &body.spin);
            let gain = body.pace(&sub3(&body.velocity, &first.0), &sub3(&body.spin, &first.1));
            let sways = member.sea.place != Place::Dry && gain > SWAY * lived;
            let quiet = speed < CALM && !sways && !body.around.cargo.pouring;
            body.quiet = if quiet { body.quiet + lived } else { 0.0 };
            body.relax();
        }
        // кого тянет лебёдка, тот не спит, как бы медленно она ни шла
        for strung in self.cords.iter().filter(|strung| strung.winds) {
            strung.held().for_each(|i| self.members[i].body.quiet = 0.0);
        }
        if ground.breaks && done == self.substeps {
            self.sag(ground, desk, time);
        }
    }

    /// Трение качения: пятно касания не точка, и повороту оно немного мешает. Без него тело, уравновешенное на двух углах, качалось бы
    /// вечно. Действует раз в тик, сразу за все `substeps` подшагов, с силами последнего из них.
    fn roll(&mut self, desk: &Desk, substeps: f32) {
        for c in desk.contacts.iter().filter(|c| c.touches && c.load > 0.0) {
            let of = [Some(c.a), c.b].map(|i| i.map(|i| &self.members[i]));
            if of.iter().flatten().any(|m| m.body.is_being()) {
                continue;
            }
            let [one, two] = of.map(|m| m.map_or([0.0; 3], |m| m.own_speed().1));
            let turn = sub3(&one, &two);
            let speed = length(&turn);
            if speed < 1e-6 {
                continue;
            }
            let axis = scaled(&turn, 1.0 / speed);
            // насколько каждое закрутит единичный толчок вокруг этой оси
            let gives = [Some(c.a), c.b].map(|i| i.filter(|&i| self.members[i].moves()).map(|i| (i, self.members[i].body.spin_from(&desk.swift[i].axes, &axis))));
            let ease: f32 = gives.iter().flatten().map(|(_, give)| dot3(&axis, give)).sum();
            let lever = of.iter().flatten().map(|m| length(&blocks3(sub(c.point, m.body.at)))).fold(f32::INFINITY, f32::min);
            let twist = (ROLL * c.load * substeps * lever).min(speed / ease.max(f32::MIN_POSITIVE));
            for (give, twist) in gives.iter().zip([-twist, twist]) {
                if let Some((i, give)) = give {
                    let body = &mut self.members[*i].body;
                    body.spin = add3(&body.spin, &scaled(give, twist));
                }
            }
        }
    }

    /// `false` — работы оказалось больше `limit`, и тела остались, где были. Потерь нет: сломанное сломано, работа на это у скоростей
    /// уже отнята, а такой подшаг и так считается заново.
    fn substep(&mut self, ground: &Ground, desk: &mut Desk, time: f32, limit: u64) -> bool {
        desk.frames.clear();
        desk.frames.extend(self.members.iter().map(|m| m.body.frame()));
        desk.kept.clear();
        desk.kept.resize(self.pairs.len(), false);
        if desk.olds.len() < self.pairs.len() {
            desk.olds.resize_with(self.pairs.len(), Memory::default);
        }
        let mut round = 0;
        loop {
            if round < SEARCHES {
                self.patch_up(ground);
                desk.contacts.clear();
                self.string(ground, desk, time, round > 0);
                self.touch(ground, desk, time);
            } else {
                self.thin(ground, desk);
            }
            self.collide(ground, desk, time);
            round += 1;
            if !ground.breaks || !self.smash(ground, desk, time) {
                break;
            }
            if round > ROUNDS {
                self.burst(ground, desk);
                self.collide(ground, desk, time);
                break;
            }
            if self.effort >= limit {
                // касания пары помнят прежними: новых импульсов ещё нет
                for (p, pair) in self.pairs.iter_mut().enumerate().filter(|(p, _)| desk.kept[*p]) {
                    std::mem::swap(&mut pair.memory, &mut desk.olds[p]);
                }
                return false;
            }
        }
        self.plow(ground, desk, time);
        self.commit(desk, time);
        self.travel(desk, time);
        self.wind(time);
        true
    }

    /// Скорости подшага, когда касания известны. Меняет только рабочее место: до [`Group::commit`] всё можно посчитать заново.
    fn collide(&mut self, ground: &Ground, desk: &mut Desk, time: f32) {
        desk.held.clear();
        desk.tugged.clear();
        desk.willed.clear();
        self.tally.contacts += desk.contacts.len() as u32;
        self.effort += self.members.len() as u64 * price::BODY;
        desk.swift.clear();
        desk.swift.extend(self.members.iter().map(|m| m.body.swift()));
        self.stiffen(desk, time);
        desk.wades.clear();
        for (i, member) in self.members.iter_mut().enumerate() {
            let mut wade = None;
            if member.moves() && !member.body.is_being() {
                if !member.sea.ready {
                    let cells = member.body.look(ground, member.wet.then_some(member.route), self.time, &mut member.sea);
                    self.effort += cells as u64 * price::CELL;
                }
                wade = member.body.wade(ground, &mut member.sea, &mut desk.swift[i], time);
            }
            desk.wades.push(wade);
        }
        self.islands(desk);

        desk.moves.clear();
        desk.settled.clear();
        for (i, member) in self.members.iter().enumerate() {
            // тело летит и поворачивается со скоростью середины подшага
            let (speed, drift) = if member.moves() {
                member.body.unbound(ground.gravity, time, &desk.swift[i], desk.wades[i].as_ref())
            } else {
                (member.own_speed(), ([0.0; 3], [0.0; 3]))
            };
            desk.settled.push(speed);
            desk.moves.push((add3(&speed.0, &drift.0), add3(&speed.1, &drift.1)));
        }
        desk.loose.clone_from(&desk.settled);
        let islands = desk.root.iter().enumerate().filter(|(i, r)| **r == *i as u32).map(|(i, _)| i as u32).collect::<Vec<_>>();
        for island in islands {
            self.solve(ground, desk, island, time);
        }
    }

    /// Запоминает найденное: импульсы касаний, удары, нагрузку шарниров.
    fn commit(&mut self, desk: &mut Desk, time: f32) {
        for c in &desk.contacts {
            let memory = &mut self.pairs[c.pair].memory;
            memory.time = time;
            memory.pushes[c.slot] = c.push;
            let being = [Some(c.a), c.b].into_iter().flatten().any(|i| self.members[i].body.is_being());
            if being && c.touches && c.load > 0.0 {
                if let Some((i, wall, energy)) = self.blow(desk, c) {
                    let bruise = &mut desk.bruises[i];
                    bruise.energy += energy;
                    if energy > bruise.most {
                        (bruise.most, bruise.by) = (energy, Some(self.members[wall].id));
                    }
                }
            } else if c.approach > HARD && c.touches && c.load > 0.0 {
                self.strike(c, c.approach, c.load, c.load * c.approach / 2.0);
            }
        }
        self.load_links(desk, time);
        self.tension(desk, time);
        self.members.iter_mut().for_each(|m| m.body.being.pull = [0.0; 3]);
        for (i, push) in &desk.willed {
            self.members[*i].body.being.pull = scaled(push, 1.0 / time);
            // мотор держит, значит, мир давит в другую сторону
            desk.pressed[*i] = sub3(&desk.pressed[*i], push);
        }
    }

    /// Какое существо, что на него налетело и сколько энергии за подшаг отдало ему в этом касании. Считается от пути самого существа:
    /// идущему в ногу с кораблём борт не вредит. Упёрлось в стоящее само — это не удар.
    fn blow(&self, desk: &Desk, c: &Contact) -> Option<(usize, usize, f32)> {
        let (a, b) = (c.a, c.b?);
        let being = |i: usize| self.members[i].body.is_being();
        let (it, wall, sign) = match (being(a), being(b)) {
            (true, false) => (a, b, 1.0),
            (false, true) => (b, a, -1.0),
            _ => return None,
        };
        let speed = |(velocity, spin): (V3, V3), from: Point| add3(&velocity, &cross(&spin, &blocks3(sub(c.point, from))));
        let at = self.members[wall].body.at;
        let (before, after) = (speed(self.members[wall].own_speed(), at), speed(desk.settled[wall], at));
        if sign * dot3(&before, &c.normal) <= HARD {
            return None;
        }
        let Being { way, turn, from, .. } = self.members[it].body.being;
        let push = scaled(&add3(&scaled(&c.normal, c.load), &c.drag), sign);
        Some((it, wall, dot3(&push, &sub3(&scaled(&add3(&before, &after), 0.5), &speed((way, turn), from.at)))))
    }

    /// Записывает удар в этом касании: тела сошлись с этой скоростью, обменялись импульсом и потеряли столько энергии.
    pub(crate) fn strike(&mut self, c: &Contact, speed: f32, impulse: f32, energy: f32) {
        let hit = Hit {
            a: self.members[c.a].id,
            b: if c.wall { Some(WALL) } else { c.b.map(|b| self.members[b].id) },
            block_a: c.blocks[0],
            block_b: c.blocks[1],
            point: c.point,
            normal: c.normal,
            impulse,
            speed,
            energy,
        };
        self.note(c.pair, c.wall, hit);
    }

    /// Прибавляет удар к остальным ударам этой пары за тик: место и скорость остаются у самого сильного.
    pub(crate) fn note(&mut self, pair: usize, wall: bool, hit: Hit) {
        let slot = &mut self.pairs[pair].hits[wall as usize];
        let (place, most) = slot.unwrap_or((self.hits.len() as u32, f32::NEG_INFINITY));
        if slot.is_none() {
            self.hits.push(Hit::default());
        }
        let known = &mut self.hits[place as usize];
        let sum = [known.impulse + hit.impulse, known.energy + hit.energy];
        if hit.energy > most {
            *known = hit;
        }
        [known.impulse, known.energy] = sum;
        *slot = Some((place, most.max(hit.energy)));
    }

    /// Учитывает, как силы шарниров меняются от поворота тел за подшаг.
    fn stiffen(&self, desk: &mut Desk, time: f32) {
        desk.bends.clear();
        desk.bends.resize(self.members.len(), [0.0; 6]);
        let mut any = false;
        for link in self.links.iter().filter(|l| !l.broken && l.joint.time > 0.0) {
            for (end, place, sign) in [(link.a, &link.joint.a, -1.0f32), (link.b, &link.joint.b, 1.0)] {
                let Some(i) = end.filter(|&i| self.members[i].moves()) else { continue };
                let arm = blocks3(sub(desk.frames[i].point(place.point), self.members[i].body.at));
                lean(&mut desk.bends[i], &arm, &scaled(&link.joint.force, sign * time * time));
                any = true;
            }
        }
        for (i, at, force) in self.cord_forces() {
            if self.members[i].moves() {
                lean(&mut desk.bends[i], &blocks3(sub(at, self.members[i].body.at)), &scaled(&force, time * time));
                any = true;
            }
        }
        if any {
            for (i, bend) in desk.bends.iter().enumerate() {
                if *bend != [0.0; 6] {
                    self.members[i].body.stiffen(&mut desk.swift[i], bend);
                }
            }
        }
    }

    /// Оставляет касания тех блоков, что ещё целы.
    pub(crate) fn thin(&self, ground: &Ground, desk: &mut Desk) {
        let land = self.land(ground);
        desk.contacts.retain_mut(|c| {
            let other = c.b.map_or(land, |b| &self.members[b].body.volume);
            if state_at(&self.members[c.a].body.volume, c.blocks[0]) == 0 || !c.wall && state_at(other, c.blocks[1]) == 0 {
                return false;
            }
            (c.approach, c.slip) = closing(&self.members, |i| self.members[i].own_speed(), c);
            c.grab();
            true
        });
    }

    /// Ищет касания и будит спящих, которых тронули.
    fn touch(&mut self, ground: &Ground, desk: &mut Desk, time: f32) {
        let spaces: Vec<_> = self.members.iter().map(|m| m.body.space()).collect();
        let mut done = vec![false; self.pairs.len()];
        loop {
            let mut list = std::mem::take(&mut desk.list);
            list.clear();
            for p in 0..self.pairs.len() {
                let (a, b) = (self.pairs[p].a, self.pairs[p].b);
                let moves = |i: usize| self.members[i].moves();
                if done[p] || !moves(a) && !b.is_some_and(moves) {
                    continue;
                }
                done[p] = true;
                if !desk.kept[p] {
                    desk.kept[p] = true;
                    std::mem::swap(&mut self.pairs[p].memory, &mut desk.olds[p]);
                }
                if let Some(b) = b {
                    let apart = match (&spaces[a], &spaces[b]) {
                        (Some([la, ha]), Some([lb, hb])) => (0..3).any(|i| la[i] > hb[i] + BLOCK / 4 || lb[i] > ha[i] + BLOCK / 4),
                        _ => true,
                    };
                    if apart {
                        self.pairs[p].memory.clear();
                        continue;
                    }
                }
                list.push(p);
            }
            let woken = self.hunt(ground, desk, &list, &spaces, time);
            desk.list = list;
            if woken.is_empty() {
                return;
            }
            for member in &mut self.members {
                if woken.contains(&member.body.bed) {
                    member.body.bed = 0;
                    member.body.quiet = 0.0;
                }
            }
        }
    }

    /// Ищет касания этих пар; длинный список — вместе со свободными потоками. Отвечает, какие спящие кучи разбудить.
    fn hunt(&mut self, ground: &Ground, desk: &mut Desk, list: &[usize], spaces: &[Option<[Point; 2]>], time: f32) -> Vec<u32> {
        let team = desk.team.clone().filter(|_| list.len() >= 2 * PART);
        let size = if team.is_some() { PART } else { list.len().max(1) };
        let mut parts = std::mem::take(&mut desk.parts);
        parts.resize_with(parts.len().max(list.len().div_ceil(size)), Part::default);
        for (part, list) in parts.iter_mut().zip(list.chunks(size)) {
            part.list.clear();
            part.list.extend_from_slice(list);
            part.memories.clear();
            part.memories.extend(list.iter().map(|&p| std::mem::take(&mut self.pairs[p].memory)));
            part.done = false;
        }
        let used = list.len().div_ceil(size);
        if let Some(team) = team {
            let spare = parts.split_off(used);
            let game = Game {
                members: std::mem::take(&mut self.members),
                pairs: std::mem::take(&mut self.pairs),
                olds: std::mem::take(&mut desk.olds),
                frames: std::mem::take(&mut desk.frames),
                spaces: spaces.to_vec(),
                terrain: self.terrain.take(),
                time,
            };
            let (game, found) = team.hunt(game, parts, ground, &mut desk.tools);
            (self.members, self.pairs, desk.olds, desk.frames, self.terrain) = (game.members, game.pairs, game.olds, game.frames, game.terrain);
            parts = found;
            parts.extend(spare);
        } else {
            let land = self.land(ground);
            let near = Near { members: &self.members, pairs: &self.pairs, olds: &desk.olds, frames: &desk.frames, spaces, land, ground, time };
            parts[..used].iter_mut().for_each(|part| near.search(part, &mut desk.tools));
        }
        let mut woken = Vec::new();
        for part in &mut parts[..used] {
            for ((&p, memory), meets) in part.list.iter().zip(&mut part.memories).zip(&part.meets) {
                self.pairs[p].memory = std::mem::take(memory);
                if !meets {
                    continue;
                }
                let (a, b) = (self.pairs[p].a, self.pairs[p].b);
                for (i, other) in [(Some(a), b), (b, Some(a))] {
                    let Some(body) = i.map(|i| &self.members[i].body).filter(|body| body.asleep() && body.is_free()) else { continue };
                    // спящему кораблю всё равно, что у борта пасётся корова
                    let might = other.map(|i| &self.members[i].body).filter(|other| other.is_being()).map(|other| other.being.strength());
                    if might.is_none_or(|might| body.rouses(&might, &[0.0; 3])) {
                        woken.push(body.bed);
                    }
                }
            }
            desk.contacts.append(&mut part.contacts);
            self.effort += part.effort;
        }
        // память пар уже на месте: теперь можно и упасть вместе с тем, кто помогал
        assert!(parts[..used].iter().all(|part| part.done), "поиск касаний оборвался");
        desk.parts = parts;
        woken
    }

    /// Собирает тела, связанные касаниями и шарнирами, в кучи. Корень кучи — её первое тело.
    fn islands(&mut self, desk: &mut Desk) {
        fn root(of: &mut [u32], mut i: u32) -> u32 {
            while of[i as usize] != i {
                of[i as usize] = of[of[i as usize] as usize];
                i = of[i as usize];
            }
            i
        }
        desk.root.clear();
        desk.root.extend((0..self.members.len()).map(|i| if self.members[i].moves() { i as u32 } else { u32::MAX }));
        let ties = desk.contacts.iter().map(|c| (Some(c.a), c.b)).chain(self.links.iter().filter(|l| !l.broken).map(|l| (l.a, l.b)));
        for tie in ties {
            if let (Some(a), Some(b)) = tie {
                if self.members[a].moves() && self.members[b].moves() {
                    let (a, b) = (root(&mut desk.root, a as u32), root(&mut desk.root, b as u32));
                    desk.root[a.max(b) as usize] = a.min(b);
                }
            }
        }
        for strung in &self.cords {
            let mut first = None;
            for i in strung.ties().filter(|&i| self.members[i].moves()) {
                let (a, b) = (root(&mut desk.root, *first.get_or_insert(i) as u32), root(&mut desk.root, i as u32));
                desk.root[a.max(b) as usize] = a.min(b);
            }
        }
        for i in 0..self.members.len() {
            if desk.root[i] != u32::MAX {
                desk.root[i] = root(&mut desk.root, i as u32);
            }
            self.members[i].island = desk.root[i];
        }

        // куч в группе бывают сотни, и каждая должна сразу знать своё
        let Desk { root, heaps, contacts, .. } = desk;
        let whose = |ends: &mut dyn Iterator<Item = usize>| ends.map(|i| root[i]).find(|r| *r != u32::MAX);
        heaps.bodies.clear();
        heaps.bodies.extend(root.iter().enumerate().filter(|(_, r)| **r != u32::MAX).map(|(i, r)| (*r, i as u32)));
        heaps.links.clear();
        let links = self.links.iter().enumerate().filter(|(_, l)| !l.broken);
        heaps.links.extend(links.filter_map(|(i, l)| Some((whose(&mut [l.a, l.b].into_iter().flatten())?, i as u32))));
        heaps.cords.clear();
        heaps.cords.extend(self.cords.iter().enumerate().filter_map(|(i, s)| Some((whose(&mut s.ties())?, i as u32))));
        heaps.contacts.clear();
        let mut from = 0;
        for same in contacts.chunk_by(|a, b| a.pair == b.pair) {
            let to = from + same.len();
            if let Some(root) = whose(&mut std::iter::once(same[0].a).chain(same[0].b)) {
                heaps.contacts.push((root, (from as u32, to as u32)));
            }
            from = to;
        }
        heaps.bodies.sort_unstable();
        heaps.links.sort_unstable();
        heaps.cords.sort_unstable();
        heaps.contacts.sort_unstable();
        desk.seat.clear();
        desk.seat.resize(self.members.len(), u32::MAX);
        desk.crew = 0..0;
    }

    fn solve(&mut self, ground: &Ground, desk: &mut Desk, island: u32, time: f32) {
        for n in std::mem::replace(&mut desk.crew, of_heap(&desk.heaps.bodies, island)) {
            desk.seat[desk.heaps.bodies[n].1 as usize] = u32::MAX;
        }
        desk.problem.clear();
        desk.masses.clear();
        desk.ties.clear();
        desk.struts.clear();
        desk.tugs.clear();
        desk.wills.clear();
        for n in desk.crew.clone() {
            let i = desk.heaps.bodies[n].1 as usize;
            desk.seat[i] = desk.masses.len() as u32;
            let (velocity, spin) = &desk.moves[i];
            desk.problem.free.push(desk.swift[i].inertia.pack(velocity, spin));
            desk.masses.push(desk.swift[i].inertia.mass);
        }
        let mut mine = Vec::new();
        for n in of_heap(&desk.heaps.contacts, island) {
            let (from, to) = desk.heaps.contacts[n].1;
            self.choose(desk, from as usize..to as usize, time, &mut mine);
        }
        for &i in &mine {
            self.tally.deepest = self.tally.deepest.max(-desk.contacts[i].gap);
            self.contact_rows(desk, i, time);
        }
        for n in of_heap(&desk.heaps.links, island) {
            self.link_rows(desk, desk.heaps.links[n].1 as usize, time);
        }
        for n in of_heap(&desk.heaps.cords, island) {
            self.cord_rows(desk, desk.heaps.cords[n].1 as usize, time);
        }
        if desk.problem.rows.is_empty() {
            return;
        }
        for n in desk.crew.clone() {
            self.will_rows(desk, desk.heaps.bodies[n].1 as usize, time);
        }
        desk.ties.sort_unstable();
        desk.ties.dedup();
        desk.solver.begin(&desk.problem, &desk.ties);
        // в этот тик куча уснёт: силы, с которыми она пролежит, ищутся заново и точнее обычного
        let quiet = desk.heaps.bodies[desk.crew.clone()].iter().map(|&(_, i)| self.members[i as usize].body.quiet).fold(f32::INFINITY, f32::min);
        let rests = quiet + self.time >= REST;
        let plain = if desk.solver.thick() { self.haste(desk) } else { Settings::default() };
        let settings = match rests && desk.first {
            true => Settings { give: GIVE * 0.02, most_rounds: 32, loose: LOOSE * 0.3, passes: 100, ..plain },
            false => plain,
        };
        let fade = match desk.first {
            // Одни касания лишней силы не накопят, а без памяти зажатое тело соскользнёт, и куча вздрагивала бы каждый раз, как соберётся
            // уснуть. Большая же забытого за несколько проходов не вернёт.
            true if desk.struts.is_empty() && desk.tugs.is_empty() || desk.solver.thick() => 1.0,
            true if rests => 0.0,
            // замершую не трогаем: она вздрагивала бы раз в несколько тиков и никогда бы не уснула
            true if self.fades && quiet <= 0.0 => FADE,
            _ => 1.0,
        };
        desk.before.clear();
        for row in &mut desk.problem.rows {
            row.impulse *= fade;
            desk.before.push(row.impulse);
        }

        self.effort += desk.problem.rows.len() as u64 * price::ROW;
        self.answer(ground, desk, &Settings { give: SLACK, lifts: SHIFTS, ..plain });
        self.take(desk, true);

        // после сдвига видно, кто коснулся: им держать, остальным не мешать
        desk.problem.speeds(&desk.y, &mut desk.speeds);
        // Исправление положения — не сила, дальше его импульсы не идут. Шарнир может тянуть тела туда, куда не пускает касание,
        // и пара «шарнир — опора» накручивала бы силу с каждым подшагом.
        for (row, before) in desk.problem.rows.iter_mut().zip(&desk.before) {
            row.impulse = *before;
        }
        for n in desk.crew.clone() {
            let i = desk.heaps.bodies[n].1 as usize;
            desk.problem.free[desk.seat[i] as usize] = desk.swift[i].inertia.pack(&desk.settled[i].0, &desk.settled[i].1);
        }
        for (k, &i) in mine.iter().enumerate() {
            let c = &mut desk.contacts[i];
            let row = desk.problem.groups[k].first_row as usize;
            // у заданных скоростей своя доля уже в желаемой скорости строки
            let shift = desk.problem.rows[row].target - c.wanted(time);
            // прилипшее касается, пока не оторвётся: отпускает его только предел силы
            c.touches = c.stuck || c.gap + (desk.speeds[row] - shift) * time <= NEAR;
            let bounce = if c.approach > HARD { c.bounce * c.approach } else { 0.0 };
            desk.problem.rows[row].target = if c.touches { bounce + shift } else { -1e6 };
            if !c.known {
                c.press = desk.problem.rows[row].push;
            }
        }
        for strut in &desk.struts {
            let row = &mut desk.problem.rows[strut.row];
            let shift = row.target - strut.wanted(time);
            match strut.kind {
                0 => row.target = shift,
                1 | 2 => row.target = if strut.error + (desk.speeds[strut.row] - shift) * time <= NEAR { shift } else { -1e6 },
                _ => {}
            }
        }
        for _ in 0..PRESSES {
            for (k, &i) in mine.iter().enumerate() {
                let c = &desk.contacts[i];
                desk.problem.groups[k].allowed = if c.touches { c.rubs(time) } else { Allowed::contact(0.0) };
            }
            let loose = self.answer(ground, desk, &settings);
            // предел трения взят по силе прижатия; если она вышла другой — ещё раз
            let mut off = 0.0f32;
            for (k, &i) in mine.iter().enumerate() {
                let c = &mut desk.contacts[i];
                let group = &desk.problem.groups[k];
                let press = desk.problem.rows[group.first_row as usize].push;
                let arms = &desk.problem.arms[group.first_arm as usize..][..group.count as usize];
                off = off.max(c.friction * (press - c.press).abs() / Problem::felt_mass(arms));
                c.press = press;
            }
            // точка отсчёта — и для следующего подшага
            desk.problem.accept(GIVE);
            if off < 5e-3 || loose {
                break;
            }
        }
        self.take(desk, false);

        for (k, &i) in mine.iter().enumerate() {
            let c = &mut desk.contacts[i];
            let row = desk.problem.groups[k].first_row as usize;
            let rows = &desk.problem.rows[row..row + 3];
            c.push = add3(&scaled(&c.normal, rows[0].impulse), &add3(&scaled(&c.side[0], rows[1].impulse), &scaled(&c.side[1], rows[2].impulse)));
            c.load = rows[0].push;
            c.drag = add3(&scaled(&c.side[0], rows[1].push), &scaled(&c.side[1], rows[2].push));
            c.grinds = c.touches && c.slip > HARD && c.load > c.bears * CRUMBLE * time;
        }
        let rows = &desk.problem.rows;
        // мотор и пружина помнят саму силу, остальные — точку отсчёта
        desk.held.extend(desk.struts.iter().map(|s| (*s, if s.kind == 3 { rows[s.row].push } else { rows[s.row].impulse }, rows[s.row].push)));
        desk.tugged.extend(desk.tugs.iter().map(|t| (*t, rows[t.row].push)));
        desk.willed.extend(desk.wills.iter().map(|&(i, row)| (i, [0, 1, 2].map(|k| rows[row + k].push))));
    }

    /// Насколько точно решать большую кучу: чем медленнее она движется, тем заметнее ошибка.
    fn haste(&self, desk: &Desk) -> Settings {
        let bodies = desk.heaps.bodies[desk.crew.clone()].iter().map(|&(_, i)| &self.members[i as usize].body);
        // улетающие по одному о куче ничего не говорят
        let pace = bodies.map(|body| body.pace(&body.velocity, &body.spin).min(1.0)).sum::<f32>() / desk.masses.len() as f32;
        let usual = Settings::default();
        Settings { loose: (pace * 0.1).clamp(LOOSE, usual.loose), passes: if pace < SLOW { usual.passes * 2 } else { usual.passes }, ..usual }
    }

    /// Мотор существа: держит его скорость, пока хватает сил.
    fn will_rows(&self, desk: &mut Desk, i: usize, time: f32) {
        let body = &self.members[i].body;
        if !body.is_being() {
            return;
        }
        let Being { might, way, turn, pull, .. } = body.being;
        // скорость центра масс, а не нуля
        let way = add3(&way, &cross(&turn, &blocks3(body.rot.matrix().apply(body.center()))));
        let arms = [0, 1, 2].map(|k| desk.swift[i].inertia.row(&[0, 1, 2].map(|n| (n == k) as u8 as f32), &[0.0; 3]));
        let rows = [0, 1, 2].map(|k| {
            let [low, high] = [might[0][k] * time, might[1][k] * time];
            Row::rigid(way[k], body.mass() * FIRMNESS, (pull[k] * time).clamp(low, high), low, high)
        });
        desk.wills.push((i, desk.problem.rows.len()));
        desk.problem.add(Allowed::Ranges, &[desk.seat[i]], &rows, &arms);
    }

    /// Записывает в `mine`, какие из касаний одной пары решать: остальные из них следуют, см. [`kernel::support`].
    fn choose(&mut self, desk: &mut Desk, of: std::ops::Range<usize>, time: f32, mine: &mut Vec<usize>) {
        for c in &mut desk.contacts[of.clone()] {
            (c.push, c.load, c.drag, c.touches, c.grinds) = ([0.0; 3], 0.0, [0.0; 3], false, false);
        }
        let from = mine.len();
        if of.len() <= FEW {
            mine.extend(of);
        } else {
            self.effort += of.len() as u64 * price::CHOOSE;
            let contacts = &desk.contacts;
            desk.order.clear();
            desk.order.extend(of);
            desk.order.sort_unstable_by_key(|&i| (contacts[i].way, i));
            for same in desk.order.chunk_by(|&a, &b| contacts[a].way == contacts[b].way) {
                let first = &contacts[same[0]];
                // липкое ещё и держит, поэтому оно всегда нужно
                if same.len() <= FEW || first.glue > 0.0 {
                    mine.extend(same);
                    continue;
                }
                desk.spots.clear();
                desk.spots.extend(same.iter().map(|&i| {
                    let c = &contacts[i];
                    let r = blocks3(sub(c.point, first.point));
                    // вместо зазора — путь, на который строка пускает: из углубления тело выходит постепенно
                    let gap = -c.wanted(time) * time;
                    Spot { at: first.side.map(|side| (dot3(&r, &side) * PLACE).clamp(-FAR, FAR) as i32), gap: (gap * DEPTH) as i32 }
                }));
                desk.support.find(&desk.spots, &mut desk.chosen);
                mine.extend(desk.chosen.iter().map(|&n| same[n as usize]));
            }
            mine[from..].sort_unstable();
        }
        for &i in &mine[from..] {
            desk.contacts[i].push = desk.contacts[i].start;
        }
    }

    /// Решает задачу и проверяет ответ. `true` — ответ приближённый, зато предел трения в нём уже отвечает найденной силе прижатия.
    fn answer(&mut self, ground: &Ground, desk: &mut Desk, settings: &Settings) -> bool {
        let report: Report = desk.solver.solve(&mut desk.problem, &desk.masses, &mut desk.y, settings);
        self.tally.solves += 1;
        self.tally.factorings += report.factorings;
        self.tally.guesses += report.guesses;
        self.tally.sweeps += report.sweeps;
        self.effort += report.effort(desk.problem.rows.len(), desk.masses.len());
        let finite = desk.y.iter().flatten().all(|c| c.is_finite());
        self.tally.unsolved += !(report.solved && finite) as u32;
        if !finite {
            // числа не поместились в `f32`: тела замирают на подшаг, толчки забываются
            desk.y.iter_mut().for_each(|y| *y = [0.0; 6]);
            for row in &mut desk.problem.rows {
                (row.push, row.impulse) = (0.0, 0.0);
            }
        }
        if ground.laws {
            let verdict = judge(&desk.problem, &desk.masses, &desk.y);
            // большую кучу решают приближённо, но нарушена она не больше чем вдвое против обещанного
            let promised = if report.loose { 2.0 * report.error as f64 } else { 0.0 };
            let error = verdict.imbalance.max(verdict.miss - promised) - 8.0 * verdict.grain;
            self.tally.worst = self.tally.worst.max(error);
            self.tally.broken += (error > 1e-3 || outside(&desk.problem) > 1e-6) as u32;
        }
        report.loose
    }

    /// Раздаёт телам найденные скорости: для сдвига или насовсем.
    fn take(&self, desk: &mut Desk, moving: bool) {
        for n in desk.crew.clone() {
            let i = desk.heaps.bodies[n].1 as usize;
            let speed = desk.swift[i].inertia.unpack(&desk.y[desk.seat[i] as usize]);
            if moving {
                desk.moves[i] = speed;
            } else {
                desk.settled[i] = speed;
            }
        }
    }

    /// Строки «вдоль `linear` в точке плюс вокруг `angular`» для второго конца минус первый. Тела, которые движет игра, входят
    /// своей скоростью: она возвращается отдельно, от каждой строки её надо отнять.
    fn arms(&self, desk: &mut Desk, ends: [Option<usize>; 2], signs: [f32; 2], point: Point, lines: &[(V3, V3)]) -> ([u32; 2], usize, [f32; 6]) {
        let mut seats = [u32::MAX; 2];
        let mut count = 0;
        let mut own = [0.0; 6];
        let mut parts = [(0usize, 0.0f32); 2];
        for (end, sign) in ends.into_iter().zip(signs) {
            let Some(i) = end else { continue };
            if desk.seat[i] != u32::MAX {
                seats[count] = desk.seat[i];
                parts[count] = (i, sign);
                count += 1;
            } else {
                let (velocity, spin) = self.members[i].own_speed();
                let arm = blocks3(sub(point, self.members[i].body.at));
                for (k, (linear, angular)) in lines.iter().enumerate() {
                    own[k] += sign * (dot3(linear, &add3(&velocity, &cross(&spin, &arm))) + dot3(angular, &spin));
                }
            }
        }
        desk.arms.clear();
        for (linear, angular) in lines {
            for &(i, sign) in &parts[..count] {
                let arm = blocks3(sub(point, self.members[i].body.at));
                let row = desk.swift[i].inertia.row(linear, &add3(&cross(&arm, linear), angular));
                desk.arms.push(row.map(|c| c * sign));
            }
        }
        if count == 2 {
            desk.ties.push((seats[0].min(seats[1]), seats[0].max(seats[1])));
        }
        (seats, count, own)
    }

    fn contact_rows(&self, desk: &mut Desk, index: usize, time: f32) {
        let c = &desk.contacts[index];
        let (ends, point, still) = ([Some(c.a), c.b], c.point, [0.0; 3]);
        let lines = [(c.normal, still), (c.side[0], still), (c.side[1], still)];
        let (seats, count, own) = self.arms(desk, ends, [1.0, -1.0], point, &lines);
        let memory = &desk.olds[desk.contacts[index].pair];
        // импульс прошлого подшага — на длину нынешнего
        let scale = if memory.time > 0.0 { time / memory.time } else { 0.0 };
        let c = &mut desk.contacts[index];
        let push = scaled(&c.push, scale);
        let felt = |k: usize| Problem::felt_mass(&desk.arms[k * count..][..count]) * FIRMNESS;
        let side = felt(1).min(felt(2));
        let row = |target: f32, stiffness: f32, impulse: f32, own: f32, low: f32| Row::rigid(target - own, stiffness, impulse, low, f32::INFINITY);
        let least = -c.grip() * time;
        c.press = dot3(&push, &c.normal).max(least);
        let free = f32::NEG_INFINITY;
        let rows = [
            row(c.wanted(time), felt(0), c.press, own[0], least),
            row(0.0, side, dot3(&push, &c.side[0]), own[1], free),
            row(0.0, side, dot3(&push, &c.side[1]), own[2], free),
        ];
        // сдвиг исправляет углубления, и эта сила трения не прибавляет: иначе зажатое между двух углов само себя бы и держало
        desk.problem.add(Allowed::contact(c.rubs(time).grip()), &seats[..count], &rows, &desk.arms);
    }

    fn link_rows(&mut self, desk: &mut Desk, index: usize, time: f32) {
        const STILL: Quat = Quat::IDENTITY;
        let link = &mut self.links[index];
        let (a, b) = (link.a, link.b);
        let side = |end: Option<usize>| end.map_or((&Frame::WORLD, &STILL), |i| (&desk.frames[i], &self.members[i].body.rot));
        let stance = link.joint.stance(side(a), side(b));
        let joint = link.joint;
        let scale = if joint.time > 0.0 { time / joint.time } else { 0.0 };
        let mut lines = Vec::new();
        let mut wishes = Vec::new();
        for axis in 0..6 {
            let up = stance.axes[axis % 3];
            let line = |sign: f32| if axis < 3 { (scaled(&up, sign), [0.0; 3]) } else { ([0.0; 3], scaled(&up, sign)) };
            let place = stance.place[axis];
            let strut = |kind: usize, error: f32| Strut { link: index, kind, axis, row: 0, error };
            let (free, most) = (f32::NEG_INFINITY..f32::INFINITY, f32::INFINITY);
            match joint.axes[axis] {
                Axis::Locked => {
                    lines.push(line(1.0));
                    wishes.push((strut(0, place), free.clone(), None));
                }
                Axis::Range { low, high } => {
                    // предел только толкает: у нижнего — вверх, у верхнего — вниз
                    lines.push(line(1.0));
                    wishes.push((strut(1, place - low), 0.0..most, None));
                    lines.push(line(-1.0));
                    wishes.push((strut(2, high - place), 0.0..most, None));
                }
                Axis::Free => {}
            }
            if joint.axes[axis] != Axis::Locked {
                match joint.drives[axis] {
                    Some(Drive::Speed { speed, most }) => {
                        lines.push(line(1.0));
                        wishes.push((strut(3, 0.0), -most * time..most * time, Some((speed, 0.0))));
                    }
                    Some(Drive::Spring { to, stiffness, damping, most }) => {
                        // неявная пружина: сила берётся там, где тело окажется, поэтому она устойчива при любой жёсткости
                        let firm = (time * time * stiffness + time * damping).max(f32::MIN_POSITIVE);
                        lines.push(line(1.0));
                        wishes.push((strut(3, 0.0), -most * time..most * time, Some((time * stiffness * (to - place) / firm, firm))));
                    }
                    None => {}
                }
            }
        }
        for (lines, wishes) in lines.chunks(6).zip(wishes.chunks(6)) {
            let (seats, count, own) = self.arms(desk, [a, b], [-1.0, 1.0], stance.point, lines);
            desk.rows.clear();
            for (k, (strut, range, drive)) in wishes.iter().enumerate() {
                let felt = Problem::felt_mass(&desk.arms[k * count..][..count]) * FIRMNESS;
                let last = joint.pushes[strut.kind][strut.axis] * scale;
                let (low, high) = (range.start, range.end);
                desk.rows.push(match drive {
                    Some((speed, firm)) if *firm > 0.0 => Row::spring(speed - own[k], *firm, felt, last, low, high),
                    Some((speed, _)) => Row::rigid(speed - own[k], felt, last, low, high),
                    None => Row::rigid(strut.wanted(time) - own[k], felt, last, low, high),
                });
                desk.struts.push(Strut { row: desk.problem.rows.len() + k, ..*strut });
            }
            desk.problem.add(Allowed::Ranges, &seats[..count], &desk.rows, &desk.arms);
        }
    }

    /// Записывает, чем нагружены шарниры, и ломает перегруженные.
    ///
    /// Прочность сравнивается с импульсом за весь тик: удар в теле не мгновенный, а сила «за один подшаг» зависела бы от
    /// того, на сколько подшагов разбит тик.
    fn load_links(&mut self, desk: &Desk, time: f32) {
        let mut last = usize::MAX;
        // импульс по каждой оси шарнира, в его осях
        let mut totals: Vec<V6> = Vec::new();
        for (strut, impulse, push) in &desk.held {
            let joint = &mut self.links[strut.link].joint;
            if strut.link != last {
                last = strut.link;
                joint.pushes = [[0.0; 6]; 4];
                joint.time = time;
                totals.push([0.0; 6]);
            }
            joint.pushes[strut.kind][strut.axis] = *impulse;
            if let Some(total) = totals.last_mut() {
                total[strut.axis] += if strut.kind == 2 { -push } else { *push };
            }
        }
        let mut totals = totals.iter();
        last = usize::MAX;
        for (strut, ..) in &desk.held {
            if strut.link == last {
                continue;
            }
            last = strut.link;
            let link = &mut self.links[strut.link];
            let turn = link.a.map_or(Quat::IDENTITY, |a| self.members[a].body.rot).after(link.joint.a.turn);
            let axes = columns(&turn.matrix());
            let Some(total) = totals.next() else { break };
            for (k, part) in [[total[0], total[1], total[2]], [total[3], total[4], total[5]]].iter().enumerate() {
                let part = turned(&axes, part);
                let force = scaled(&part, 1.0 / time);
                if k == 0 { link.joint.force = force } else { link.joint.torque = force }
                link.load[k] = add3(&link.load[k], &part);
                link.broken |= length(&link.load[k]) > link.joint.strength[k] * self.time;
            }
        }
    }

    fn travel(&mut self, desk: &Desk, time: f32) {
        for (i, member) in self.members.iter_mut().enumerate() {
            let body = &mut member.body;
            body.before = desk.frames[i];
            body.wrecks = body.wrecks.saturating_sub(1);
            if member.waits || body.asleep() {
                continue;
            }
            let (mut velocity, mut spin) = body.tame(&desk.moves[i].0, &desk.moves[i].1);
            // дальше проверенного места не уходим: отброшенное ударом тело доберёт путь в следующем тике
            let (run, swing) = (length(&velocity) * time, length(&spin) * time);
            let slow = (2.0 * SWING / swing.max(1e-9)).min(1.0);
            let most = if member.meets { 2.0 * STRIDE } else { f32::INFINITY };
            let part = slow * member.route.spend(run * slow, (run + swing * body.reach) * slow, most);
            if part < 1.0 {
                velocity = scaled(&velocity, part);
                spin = scaled(&spin, part);
            }
            let from = body.at;
            body.travel(&velocity, &spin, time);
            if body.is_free() {
                let settled = body.tame(&desk.settled[i].0, &desk.settled[i].1);
                body.velocity = settled.0;
                body.spin = if body.is_being() { body.being.turn } else { body.carried(&desk.swift[i], &settled.1) };
                body.remember(desk.wades[i].as_ref(), &settled, from);
            } else {
                body.around.wake.known = false;
            }
        }
    }
}

/// Прибавляет, как момент силы `force` на плече `arm` меняется с поворотом тела.
fn lean(bend: &mut [f32; 6], arm: &V3, force: &V3) {
    let along = dot3(arm, force);
    for k in 0..3 {
        let (p, q) = ((k + 1) % 3, (k + 2) % 3);
        bend[k] += along - arm[k] * force[k];
        bend[k + 3] -= 0.5 * (arm[p] * force[q] + arm[q] * force[p]);
    }
}

/// Состояние блока; 0 — его нет.
pub(crate) fn state_at(volume: &Volume, at: [i32; 3]) -> u32 {
    volume.get(at.map(|c| c >> 4)).map_or(0, |s| s.state(cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize)))
}

/// Как быстро тела со скоростями `speed` сходятся в точке касания вдоль нормали и как быстро скользят поперёк неё.
pub(crate) fn closing(members: &[Member], speed: impl Fn(usize) -> (V3, V3), c: &Contact) -> (f32, f32) {
    let speed = |i: usize| {
        let (velocity, spin) = speed(i);
        add3(&velocity, &cross(&spin, &blocks3(sub(c.point, members[i].body.at))))
    };
    let speed = sub3(&speed(c.a), &c.b.map_or([0.0; 3], speed));
    let approach = -dot3(&c.normal, &speed);
    (approach, length(&add3(&speed, &scaled(&c.normal, approach))))
}

impl Contact {
    /// Может ли оно что-нибудь сломать: ударом или скольжением под непосильным грузом.
    pub fn wounds(&self) -> bool {
        self.rests() && (self.approach > HARD || self.grinds)
    }

    /// Держит ли оно груз, который вправе что-то раздавить.
    pub fn rests(&self) -> bool {
        !self.gentle && self.touches && self.load > 0.0
    }

    /// Скорость вдоль нормали, медленнее которой строка держит: до касания можно подойти, из углубления надо выйти. Прилипшее же мёд
    /// держит, где схватил, и не спеша подтягивает, пока видно щель.
    fn wanted(&self, time: f32) -> f32 {
        if self.stuck && self.gap > 0.0 { -(self.gap - self.film).max(0.0) * DRAW } else { wanted(self.gap, time) }
    }

    /// Предел трения. Липкое само прижимает тело к себе, поэтому держит и на стене.
    fn rubs(&self, time: f32) -> Allowed {
        Allowed::Contact { hold: self.friction * self.grip() * time, rub: self.friction, press: self.press }
    }

    /// Схватило ли его липкое: пока щель есть, а сходятся быстро, — нет, сперва будет удар.
    fn grab(&mut self) {
        self.stuck = self.glue > 0.0 && (self.gap <= NEAR || self.approach <= HARD);
    }

    /// С какой силой его держит липкое.
    fn grip(&self) -> f32 {
        if self.stuck { self.glue } else { 0.0 }
    }
}

impl Strut {
    fn wanted(&self, time: f32) -> f32 {
        match self.kind {
            0 => (-self.error * MEND / time).clamp(-MEND_SPEED, MEND_SPEED),
            1 | 2 => wanted(self.error, time),
            _ => 0.0,
        }
    }
}

fn wanted(gap: f32, time: f32) -> f32 {
    if gap >= 0.0 {
        -gap / time
    } else {
        (-gap * MEND / time).min(MEND_SPEED)
    }
}

/// Пар в одной доле поиска: меньше раздавать незачем — разбудить поток дольше.
const PART: usize = 32;

/// Списки, которые нужны для поиска одной пары.
#[derive(Default)]
pub(crate) struct Tools {
    scratch: Scratch,
    touches: Vec<Touch>,
    order: Vec<usize>,
    /// Какие нормали встретились у пары: нормаль, стена ли это, липкая ли грань, отскок.
    ways: Vec<([i32; 3], [bool; 2], f32)>,
}

/// Доля поиска: какие пары проверить и что нашлось.
#[derive(Default)]
pub(crate) struct Part {
    pub list: Vec<usize>,
    pub memories: Vec<Memory>,
    /// Касаются ли эти тела или коснутся за подшаг.
    meets: Vec<bool>,
    contacts: Vec<Contact>,
    effort: u64,
    /// Проверены все.
    pub done: bool,
}

/// Всё, что нужно для поиска, пока его ведут несколько потоков. За поиск ничего из этого не меняется.
#[derive(Default)]
pub(crate) struct Game {
    members: Vec<Member>,
    pairs: Vec<Pair>,
    olds: Vec<Memory>,
    frames: Vec<Frame>,
    pub spaces: Vec<Option<[Point; 2]>>,
    terrain: Option<Volume>,
    time: f32,
}

impl Game {
    pub fn search(&self, part: &mut Part, ground: &Ground, tools: &mut Tools) {
        let Game { members, pairs, olds, frames, spaces, terrain, time } = self;
        let land = terrain.as_ref().unwrap_or(&ground.terrain);
        Near { members, pairs, olds, frames, spaces, land, ground, time: *time }.search(part, tools);
    }
}

/// Поиск касаний: на что смотреть.
struct Near<'a> {
    members: &'a [Member],
    pairs: &'a [Pair],
    olds: &'a [Memory],
    frames: &'a [Frame],
    spaces: &'a [Option<[Point; 2]>],
    land: &'a Volume,
    ground: &'a Ground,
    time: f32,
}

impl Near<'_> {
    fn search(&self, part: &mut Part, tools: &mut Tools) {
        part.contacts.clear();
        part.meets.clear();
        part.effort = 0;
        for (&p, memory) in part.list.iter().zip(&mut part.memories) {
            part.meets.push(self.pair(p, memory, &mut part.contacts, &mut part.effort, tools));
        }
        part.done = true;
    }

    /// Касания одной пары. `true` — тела касаются или коснутся за подшаг, а не просто близко.
    fn pair(&self, p: usize, memory: &mut Memory, contacts: &mut Vec<Contact>, effort: &mut u64, tools: &mut Tools) -> bool {
        let (ground, time, old) = (self.ground, self.time, &self.olds[p]);
        let (a, b) = (self.pairs[p].a, self.pairs[p].b);
        let body_a = &self.members[a].body;
        let frame_b = b.map_or(Frame::WORLD, |b| self.frames[b]);
        let (volume_b, before_b) = match b {
            Some(b) => (&self.members[b].body.volume, &self.members[b].body.before),
            None => (self.land, &Frame::WORLD),
        };
        let place = Relative::new(&self.frames[a], &frame_b, &body_a.before, before_b);
        let fresh = body_a.wrecks > 0 || b.is_some_and(|b| self.members[b].body.wrecks > 0);
        let limits = Limits { fresh, ..Limits::default() };
        let Tools { scratch, touches, order, ways } = tools;
        find(&body_a.volume, volume_b, &place, &ground.blocks, &limits, &old.known, scratch, touches);
        // стена границы — те же касания, что с рельефом: их держит одна память
        if b.is_none() && self.spaces[a].is_some_and(|space| ground.walled(&wider(space, limits.depth))) {
            hold(&ground.fences, &body_a.volume, &place, &limits, &old.known, touches);
        }
        *effort += scratch.effort() * price::LOOK + touches.len() as u64 * price::TOUCH;

        memory.clear();
        order.clear();
        order.extend(0..touches.len());
        order.sort_unstable_by_key(|&i| (touches[i].name, touches[i].plane));
        memory.known.extend(order.iter().map(|&i| (touches[i].name, touches[i].plane)));
        memory.pushes.resize(touches.len(), [0.0; 3]);
        memory.time = old.time;

        let axes_b = columns(&frame_b.axes);
        let anchor = place.anchor.map(from_block);
        let gentle = body_a.gentle || b.is_some_and(|b| self.members[b].body.gentle);
        // легла грань — углы уже ни при чём
        let flat = touches.iter().any(|t| t.area > 0);
        ways.clear();
        let first = contacts.len();
        let mut meets = false;
        for touch in touches.iter() {
            let normal = turned(&axes_b, &touch.normal.map(crate::math::unit));
            let point = frame_b.point(add(anchor, touch.point));
            let material = |volume: &Volume, at: [i32; 3]| {
                ground.materials.get(ground.blocks.state(state_at(volume, at)).material as usize).copied().unwrap_or_default()
            };
            let wall = touch.is_wall();
            let (ma, mb) = (material(&body_a.volume, touch.block_a), if wall { SMOOTH } else { material(volume_b, touch.block_b) });
            let known = old.known.partition_point(|k| k.0 < touch.name);
            let known = (known < old.known.len() && old.known[known].0 == touch.name).then_some(known);
            let one = if normal[1].abs() < 0.7 { [0.0, 1.0, 0.0] } else { [1.0, 0.0, 0.0] };
            let side = cross(&normal, &one);
            let side = scaled(&side, 1.0 / dot3(&side, &side).sqrt());
            let start = known.map_or([0.0; 3], |k| old.pushes[k]);
            let bounce = ma.bounce.max(mb.bounce);
            // что несут в руках, то ни к чему не липнет, пока не отпустят
            let stick = if gentle || wall || ma.stick.min(mb.stick) < 0.0 { 0.0 } else { ma.stick.max(mb.stick) * 1000.0 };
            let (spot, film) = match touch.area {
                0 if flat || blocks(touch.gap) > if start == [0.0; 3] { REACH } else { STRETCH } => (0.0, 0.0),
                0 => (SPECK, 0.5 * REACH),
                area => (area as f32 / (UNITS * UNITS) as f32, blocks(touch.film)),
            };
            let glue = stick * spot;
            let way = (touch.normal, [wall, glue > 0.0], bounce);
            let way = ways.iter().position(|w| *w == way).unwrap_or_else(|| {
                ways.push(way);
                ways.len() - 1
            });
            let mut contact = Contact {
                pair: p,
                slot: 0,
                a,
                b,
                wall,
                way,
                normal,
                side: [side, cross(&normal, &side)],
                point,
                blocks: [touch.block_a, touch.block_b],
                gap: blocks(touch.gap),
                friction: ma.friction.min(mb.friction),
                bounce,
                glue,
                stuck: false,
                film,
                approach: 0.0,
                slip: 0.0,
                bears: ma.strength.min(mb.strength) * 1000.0,
                gentle,
                grinds: false,
                start,
                push: start,
                load: 0.0,
                drag: [0.0; 3],
                // что в прошлый раз ничего не держало, то прижато заново
                known: start != [0.0; 3],
                press: 0.0,
                touches: false,
            };
            (contact.approach, contact.slip) = closing(self.members, |i| self.members[i].own_speed(), &contact);
            contact.grab();
            // спящий должен проснуться до удара, а не после: иначе удар достался бы скале
            meets |= contact.stuck || touch.gap <= SKIN || blocks(touch.gap - SKIN) <= 1.5 * contact.approach * time;
            contacts.push(contact);
        }
        for (slot, &i) in order.iter().enumerate() {
            contacts[first + i].slot = slot;
        }
        meets
    }
}
