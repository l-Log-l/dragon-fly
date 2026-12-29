//! Группа тел, которые за тик могут встретиться, и её подшаги.
//!
//! Скорости в подшаге решаются дважды. Первый ответ двигает тела: связи в нём ещё и исправляют углубления и расхождения
//! шарниров. Второй становится скоростью тел: исправлений в нём нет, поэтому они никого не разгоняют, зато есть отскок.
//! Матрица у обоих решений обычно одна.

use crate::body::{Being, Body, Swift};
use crate::case::Case;
use crate::cord::{Strung, Tug};
use crate::device::Belt;
use crate::helm::Helm;
use crate::joint::{Axis, Joint, RIM};
use crate::math::{blocks, blocks3, columns, turned};
use crate::medium::{into, Media, Place, Sea, Wade};
use crate::heap::{Bench, Heaps, Lot, Strut};
use crate::pool::{Chore, Team};
use crate::footing::{Props, Push, STILL};
use crate::route::Route;
use crate::rubble::Rubble;
use crate::sift::{agrees, sift, End, Sift, Tray, AIR, AROUND};
use crate::slots::{Id, WALL};
use crate::smash::{Scene, Smashed, Wear, CRUMBLE, ROUNDS};
use crate::taut::Loom;
use crate::watch::{clock, Phase};
use crate::world::wider;
use kernel::contact::{find, hold, Fence, Known, Limits, Relative, SKIN};
use kernel::fixed::{add, from_block, sub, Point, BLOCK, UNITS};
use kernel::mass::Weights;
use kernel::rot::{Frame, Quat};
use kernel::section::{cell, Blocks, Rows};
use kernel::volume::Volume;
use solver::crew::Crew;
use solver::problem::Allowed;
use solver::small::{add3, cross, dot3, length, scaled, sub3, V3, V6};
use std::collections::BTreeMap;
use std::time::Instant;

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

/// Когда остановить группу, которой не хватило тика. Она прожила только его начало: крушение идёт медленнее, зато игра вокруг не ждёт.
#[derive(Clone, Debug, Default, PartialEq)]
pub enum Limit {
    /// По счёту операций, см. [`crate::Settings::effort`]: на любой машине одинаково.
    #[default]
    Count,
    /// По часам: к этому мгновению группам пора закончить. Сколько машина успеет, столько и посчитает, а кого где остановили, говорит
    /// [`crate::World::cuts`].
    Clock(Instant),
    /// Там же, где в прошлый раз. Кого в списке нет, тот живёт весь тик.
    Replay(Vec<Cut>),
}

impl Limit {
    /// Часы группы, которой положена такая доля оставшегося времени, см. [`Group::clock`].
    pub(crate) fn clock(&self, share: f32) -> Option<[Instant; 2]> {
        let Limit::Clock(end) = self else { return None };
        let now = Instant::now();
        Some([now, now + end.saturating_duration_since(now).mul_f32(share)])
    }
}

/// Где группу остановили.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Cut {
    /// Её первое тело.
    pub group: Id,
    /// Сколько подшагов она прожила.
    pub substeps: u32,
    /// Сколько раз ломалось в том, который бросили посреди; 0 — остановилась между подшагами.
    pub round: u32,
}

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
    pub limit: Limit,
    /// Проверять законы после каждого решения.
    pub laws: bool,
    /// Как [`crate::Settings::sieve`].
    pub sieve: bool,
    /// Ломаются ли блоки от ударов.
    pub breaks: bool,
    /// Куча из стольких тел спит только целиком, см. [`crate::rest`].
    pub small: usize,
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
    /// Бегущие блоки рельефа.
    pub belts: BTreeMap<[i32; 3], Belt>,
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
pub(crate) const MEND: f32 = 0.25;
pub(crate) const MEND_SPEED: f32 = 4.0;
/// Ближе этого тела касаются.
pub(crate) const NEAR: f32 = 1.0 / 1024.0;
/// Столько раз за подшаг касания ищутся заново, если что-то сломалось. Дальше сломанное только выбывает, а то, что за ним открылось, тело
/// встретит в следующем подшаге. Во что оно за этот подшаг успеет войти наполовину, то сломает [`Group::plow`].
const SEARCHES: u32 = 3;
/// Медленнее этого не отскакивают и об ударе не сообщают, блоков в секунду.
pub(crate) const HARD: f32 = 1.0;
/// Ускорение, при котором плавающее тело ещё не в покое, блоков/с²: в крайней точке качки скорость тоже ноль.
const SWAY: f32 = 0.01;
/// Мёд подтягивает схваченное, пока между ними видна щель: за секунду она становится меньше во столько раз, что её не видно. Доля в секунду.
const DRAW: f32 = 8.0;
/// Коснувшись липкого углом или ребром, а не гранью, вещь держится за пятно такой площади, блоков²: восьмушка на восьмушку.
const SPECK: f32 = 1.0 / 64.0;
/// Липкое видно дальше своей формы, а угол о том не знает: с такого расстояния хватает и он, блоков, — и до такого потом тянется.
const REACH: f32 = 1.0 / 8.0;
const STRETCH: f32 = 3.0 / 16.0;

/// Часы не останавливают группу, пока её работа меньше такой доли [`crate::Settings::effort`]: в том, что тик занят, виновата не она.
const SHARE: f32 = 0.1;

/// На ленте едет тот, кого она разогнала хотя бы до такой доли своей скорости.
const RIDES: f32 = 0.1;

/// Трение качения: момент на единицу силы прижатия, в долях плеча. Столько же у автомобильной шины.
const ROLL: f32 = 0.01;
/// Цена работы, наносекунды быстрого ядра.
///
/// Предел на тик меряется операциями, а не часами: иначе повтор на другой машине разошёлся бы. Цены сняты на падающих холмах, кучах и
/// машинах; настоящее время тяжёлого тика от посчитанного по ним отличается меньше чем на треть.
pub(crate) mod price {
    /// Посмотреть, чем касаются двое, и построить одно касание. Те, кому касаться нечем, не стоят ничего: сколько на них уйдёт, знает только
    /// сито, а счёт от него зависеть не должен.
    pub const PAIR: u64 = 1200;
    pub const TOUCH: u64 = 400;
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
    /// Спит с краю: не всех его соседей взяли в группу, и земли под ним она не знает. Опереться о такого можно, а разбудить — только ценой
    /// остатка тика.
    pub edge: bool,
    /// Его куча мала, и вся она здесь: номер у неё общий. Просыпается такая только целиком.
    pub pile: Option<u32>,
    /// Уснёт в конце тика: номер того, что проснётся только вместе.
    pub nap: Option<u32>,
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

    /// Ведёт ли его игра туда, где спит `other`: такой силе опора не помеха.
    fn shoves(&self, other: &Member) -> bool {
        !self.waits && self.body.is_driven_on() && other.body.asleep()
    }

    /// То же самое коротко: [`MOVES`], [`LED`], [`SLEEPS`].
    fn stirs(&self) -> u8 {
        self.moves() as u8 * MOVES | (!self.waits && self.body.is_driven_on()) as u8 * LED | self.body.asleep() as u8 * SLEEPS
    }
}

const MOVES: u8 = 1;
const LED: u8 = 2;
const SLEEPS: u8 = 4;

/// Что помнится о паре между подшагами: имена касаний и импульсы.
#[derive(Default)]
pub(crate) struct Memory {
    pub known: Vec<Known>,
    pub pushes: Vec<V3>,
    pub time: f32,
    /// То же, что [`Pair::lull`]: здесь, пока группы нет.
    pub lull: Option<Box<Lull>>,
    /// То же, что [`Pair::sift`]: здесь, пока группы нет.
    pub sift: Option<Box<Sift>>,
}

impl Memory {
    /// Забывает касания, но место под списки оставляет.
    fn clear(&mut self) {
        self.known.clear();
        self.pushes.clear();
        self.time = 0.0;
    }

    pub fn lull(&self) -> &Lull {
        self.lull.as_deref().unwrap_or(&AWAKE)
    }

    pub fn sound(&self) -> bool {
        let Lull { rest, props, .. } = self.lull();
        let numbers = rest.iter().flatten().chain(&self.pushes).flatten();
        self.known.len() == self.pushes.len() && numbers.chain([&self.time]).all(|c| c.is_finite()) && props.iter().all(Props::sound)
    }
}

/// Что помнит пара, пока кто-то из двух спит или вот-вот уснёт, см. [`crate::rest`]. У бодрых этого нет: пары перебирают в каждом подшаге, и
/// каждый лишний байт у них заметен.
#[derive(Clone, Copy, Default)]
pub(crate) struct Lull {
    /// Сила, с которой на каждое из двух давило другое, когда оно уснуло.
    pub rest: [Push; 2],
    /// Чем держится каждое из двух за другое.
    pub props: [Props; 2],
    /// Импульс, который каждое получило от другого за нынешний тик.
    pub flow: [Push; 2],
}

/// У бодрых.
static AWAKE: Lull = Lull { rest: [STILL; 2], props: [Props { hold: 0.0, first: [0.0; 3], second: [0.0; 6] }; 2], flow: [STILL; 2] };

#[derive(Default)]
pub(crate) struct Pair {
    pub a: usize,
    pub b: Option<usize>,
    pub memory: Memory,
    /// Удары этой пары за тик: место в [`Group::hits`] и энергия самого сильного касания. Второй — о стену границы мира.
    pub hits: [Option<(u32, f32)>; 2],
    pub lull: Option<Box<Lull>>,
    /// Чем эти двое способны коснуться. На их движение не влияет, поэтому в снимок не пишется.
    pub sift: Option<Box<Sift>>,
    /// Пока вместе они прошли за тик меньше, см. [`Desk::paths`], сито годно.
    holds: f32,
    /// И пока меньше этого — касаться им нечем: по просвету между коробками и по пустому ситу.
    quiet: [f32; 2],
}

impl Pair {
    pub fn new(a: usize, b: Option<usize>, mut memory: Memory) -> Pair {
        Pair { a, b, lull: memory.lull.take(), sift: memory.sift.take(), memory, ..Pair::default() }
    }

    /// Сколько прошли оба с начала тика.
    fn gone(&self, paths: &[[f32; 2]]) -> [f32; 2] {
        let (one, two) = (paths[self.a], self.b.map_or([0.0; 2], |b| paths[b]));
        [one[0] + two[0], one[1] + two[1]]
    }

    /// Блоки сломались: что посчитано по ним раньше, то уже не годится.
    pub fn rouse(&mut self) {
        (self.holds, self.quiet) = (0.0, [0.0; 2]);
    }

    pub fn lull(&self) -> &Lull {
        self.lull.as_deref().unwrap_or(&AWAKE)
    }
}

/// Где двое соединённых друг друга не задевают, хотя вообще сталкиваются.
struct Truce {
    a: usize,
    b: Option<usize>,
    /// У самой оси, на которой одно вертится на другом, см. [`RIM`]: точка и ось. Без оси — вертится во все стороны.
    pivot: Option<(Point, Option<V3>)>,
    /// Внутри [`Joint::clear`].
    clear: Option<[Point; 2]>,
}

impl Truce {
    fn covers(&self, point: Point) -> bool {
        let near = |(at, way): (Point, Option<V3>)| {
            let away = blocks3(sub(point, at));
            let along = way.map_or([0.0; 3], |way| scaled(&way, dot3(&way, &away)));
            length(&sub3(&away, &along)) < RIM
        };
        self.pivot.is_some_and(near) || self.clear.is_some_and(|[low, high]| (0..3).all(|k| (low[k]..=high[k]).contains(&point[k])))
    }
}

pub(crate) struct Link {
    pub id: Id,
    pub joint: Joint,
    pub a: Option<usize>,
    pub b: Option<usize>,
    /// Импульс и момент импульса, переданные за тик, в осях мира.
    pub load: [V3; 2],
    /// Решали ли его в этом тике. У спящих — нет, и сила у них прежняя.
    pub tight: bool,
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
    /// Когда её проверяли в последний раз и к какому мгновению ей закончить, если предел — по часам.
    pub clock: Option<[Instant; 2]>,
    /// Где её остановили: как в [`Cut`].
    pub cut: Option<(u32, u32)>,
    /// Разбудили того, кто [с краю](Member::edge): дальше — в следующем тике, вместе с его соседями.
    pub halted: bool,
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
    pub way: usize,
    pub normal: V3,
    /// Две оси поперёк неё.
    pub side: [V3; 2],
    pub point: Point,
    pub blocks: [[i32; 3]; 2],
    pub gap: f32,
    pub friction: f32,
    /// С какой скоростью `a` поедет по `b`, если трение возьмёт своё: на сколько лента `b` бежит быстрее ленты `a`.
    pub belt: V3,
    pub bounce: f32,
    /// Сила, с которой держит липкое, Н. 0 — обычное касание.
    pub glue: f32,
    /// Липкое схватило. Налетевшее быстро оно не ловит: сперва удар.
    pub stuck: bool,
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
    pub start: V3,
    /// Одно из двух спит на другом, а то — нет: импульс, с которым оно на нём лежит, см. [`Group::burden`].
    pub weight: Option<V3>,
    /// Он же, а после решения — нынешний.
    pub push: V3,
    /// Его доля вдоль нормали.
    pub load: f32,
    /// Импульс трения за этот подшаг.
    pub drag: V3,
    pub known: bool,
    pub touches: bool,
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
    pub olds: Vec<Memory>,
    kept: Vec<bool>,
    /// Коробки тел в осях мира и в своих и у каких пар касания в этом подшаге уже найдены.
    spaces: Vec<Option<[Point; 2]>>,
    cases: Vec<Option<Case>>,
    found: Vec<bool>,
    /// Сколько за тик прошла самая быстрая точка каждого тела, не меньше, блоков: своя и та, что не дальше [`AROUND`] от него.
    paths: Vec<[f32; 2]>,
    truces: Vec<Truce>,
    /// Кто движется, кого ведёт игра и кто спит: по биту.
    stirs: Vec<u8>,
    /// Насколько подшаг давит на каждого спящего не так, как во сне, и какие пары с какой силой давят друг на друга.
    pub changes: Vec<Push>,
    pub presses: Vec<(usize, [Push; 2])>,
    pub loom: Loom,
    /// Найденные импульсы: верёвок, моторов существ и всех строк шарниров — от какого считать дальше и какой передан за подшаг.
    pub tugged: Vec<(Tug, f32)>,
    pub willed: Vec<(usize, V3)>,
    pub held: Vec<(Strut, f32, f32)>,
    /// То же у устройств: тело, которая из его сил и импульс.
    pub strained: Vec<(u32, u32, f32)>,
    /// Импульс, с которым мир за тик надавил на каждое тело, если это существо, и сколько энергии в него вложили налетевшие.
    pressed: Vec<V3>,
    bruises: Vec<Bruise>,
    /// Корень кучи каждого тела; [`u32::MAX`] — тело не движется.
    pub root: Vec<u32>,
    pub heaps: Heaps,
    pub lots: Vec<Lot>,
    /// Первый ли это подшаг тика.
    pub first: bool,
    /// Скорости, с которыми тела проживут подшаг.
    pub moves: Vec<(V3, V3)>,
    pub settled: Vec<(V3, V3)>,
    /// Какими стали бы скорости без касаний и шарниров.
    pub loose: Vec<(V3, V3)>,
    pub scene: Scene,
}

/// Энергия, вложенная за тик в существо: вся и та, что от самого тяжёлого из ударов, — и от кого он.
#[derive(Clone, Copy, Default)]
struct Bruise {
    energy: f32,
    most: f32,
    by: Option<Id>,
}

impl Group {
    /// Проживает тик, а если работы в нём слишком много — сколько успеет, см. [`Limit`].
    pub fn run(&mut self, ground: &Ground, desk: &mut Desk) {
        let time = self.time / self.substeps as f32;
        let first: Vec<_> = self.members.iter().map(|m| (m.body.velocity, m.body.spin)).collect();
        desk.pressed.clear();
        desk.pressed.resize(self.members.len(), [0.0; 3]);
        desk.bruises.clear();
        desk.bruises.resize(self.members.len(), Bruise::default());
        desk.paths.clear();
        desk.paths.resize(self.members.len(), [0.0; 2]);
        self.lie();
        for body in self.members.iter_mut().map(|m| &mut m.body).filter(|body| !body.asleep()) {
            body.devices.iter_mut().for_each(|fitted| fitted.mean = 0.0);
        }
        let mut done = 0;
        while done < self.substeps && !self.halted && (done == 0 || !self.over(ground, done, 0)) {
            desk.first = done == 0;
            // пока долгая группа занимает всех, за общим сроком следит она
            if let Some(team) = &desk.team {
                team.hurry();
            }
            if !self.substep(ground, desk, time, done) {
                break;
            }
            done += 1;
        }
        self.tally.substeps = done;
        let lived = if done < self.substeps { time * done as f32 } else { self.time };
        if done > 0 {
            self.roll(desk, lived / time);
            for link in self.links.iter_mut().filter(|link| link.tight) {
                [link.joint.force, link.joint.torque] = link.load.map(|sum| scaled(&sum, 1.0 / lived));
            }
            self.unstring(lived);
            self.settle_cords(ground, desk);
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
            let gain = body.pace(&sub3(&body.velocity, &first.0), &sub3(&body.spin, &first.1));
            let sways = member.sea.place != Place::Dry && gain > SWAY * lived;
            body.linger(sways || body.around.cargo.pouring, lived);
            body.relax();
            if done > 0 && !body.asleep() && !body.devices.is_empty() {
                body.reckon(lived, &member.sea.gyro);
            }
            // кого ведёт штурвал, тот не спит, как бы медленно ни шёл
            if body.helm().is_some_and(Helm::goes) {
                body.quiet = 0.0;
            }
        }
        // кого тянет лебёдка, тот не спит, как бы медленно она ни шла
        for strung in self.cords.iter().filter(|strung| strung.winds) {
            strung.held().for_each(|i| self.members[i].body.quiet = 0.0);
        }
        // и того, кто едет на ленте. А кого она не везёт, а только трёт — упёрся в стену, — тот пусть спит
        for c in desk.contacts.iter().filter(|c| c.touches && c.load > 0.0 && c.belt != [0.0; 3]) {
            let speed = |i: usize| {
                let (velocity, spin) = self.members[i].own_speed();
                add3(&velocity, &cross(&spin, &blocks3(sub(c.point, self.members[i].body.at))))
            };
            let rides = dot3(&sub3(&speed(c.a), &c.b.map_or([0.0; 3], speed)), &c.belt) > RIDES * dot3(&c.belt, &c.belt);
            if rides {
                [Some(c.a), c.b].into_iter().flatten().for_each(|i| self.members[i].body.quiet = 0.0);
            }
        }
        // и того, кого ведёт привод шарнира
        for link in &self.links {
            if link.joint.drives.iter().any(Option::is_some) && self.creeps(link) {
                [link.a, link.b].into_iter().flatten().for_each(|i| self.members[i].body.quiet = 0.0);
            }
        }
        if ground.breaks && done == self.substeps {
            self.sag(ground, desk, time);
        }
        if done > 0 {
            self.doze(ground, desk, time, done);
            self.weigh(time * done as f32);
        }
    }

    /// Едет ли хоть одна ось так, как велит её привод.
    fn creeps(&self, link: &Link) -> bool {
        let mut joint = link.joint;
        let [a, b] = [link.a, link.b].map(|i| i.map_or((Frame::WORLD, Quat::IDENTITY), |i| (self.members[i].body.frame(), self.members[i].body.rot)));
        let stance = joint.stance((&a.0, &a.1), (&b.0, &b.1));
        let [one, two] = [link.a, link.b].map(|i| {
            i.map_or(([0.0; 3], [0.0; 3]), |i| {
                let ((velocity, spin), arm) = (self.members[i].own_speed(), blocks3(sub(stance.point, self.members[i].body.at)));
                (add3(&velocity, &cross(&spin, &arm)), spin)
            })
        });
        let (slide, turn) = (sub3(&two.0, &one.0), sub3(&two.1, &one.1));
        (0..6).any(|axis| {
            let rate = dot3(&stance.axes[axis % 3], if axis < 3 { &slide } else { &turn });
            joint.axes[axis] != Axis::Locked && joint.drives[axis].is_some_and(|drive| rate.abs() > drive.least(stance.place[axis]))
        })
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

    /// Пора ли остановиться: прожито `done` подшагов, а в нынешнем уже `round` раз ломалось.
    fn over(&mut self, ground: &Ground, done: u32, round: u32) -> bool {
        let beyond = |effort: f32| self.effort >= (effort * self.time * 1e9) as u64;
        let mut late = || {
            let Some([last, end]) = &mut self.clock else { return false };
            let now = Instant::now();
            // дальше уйдёт примерно столько же, сколько с прошлой проверки: если в срок не войдёт и половина, то уже пора
            let half = (now - std::mem::replace(last, now)) / 2;
            now + half >= *end
        };
        let over = match &ground.limit {
            Limit::Count => beyond(ground.effort),
            Limit::Clock(_) => late() && beyond(ground.effort * SHARE),
            Limit::Replay(cuts) => cuts.contains(&Cut { group: self.members.first().map_or(0, |m| m.id), substeps: done, round }),
        };
        if over {
            self.cut = Some((done, round));
        }
        over
    }

    /// Подшаг после `done` прожитых. `false` — его пришлось бросить, и тела остались, где были. Потерь нет: сломанное сломано, работа на
    /// это у скоростей уже отнята, а такой подшаг и так считается заново.
    fn substep(&mut self, ground: &Ground, desk: &mut Desk, time: f32, done: u32) -> bool {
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
                let patching = clock(Phase::Patch);
                self.patch_up(ground);
                drop(patching);
                desk.contacts.clear();
                self.string(ground, desk, time, round > 0);
                self.touch(ground, desk, time, true);
            } else {
                self.thin(ground, desk);
            }
            let mut whole = self.respond(ground, desk, time);
            round += 1;
            if whole && (!ground.breaks || !self.smash(ground, desk, time)) {
                break;
            }
            if whole && round > ROUNDS {
                self.burst(ground, desk);
                whole = self.respond(ground, desk, time);
                if whole {
                    break;
                }
            }
            if !whole || self.over(ground, done, round) {
                // касания пары помнят прежними: новых импульсов ещё нет
                for (p, pair) in self.pairs.iter_mut().enumerate().filter(|(p, _)| desk.kept[*p]) {
                    std::mem::swap(&mut pair.memory, &mut desk.olds[p]);
                }
                return false;
            }
        }
        let _clock = clock(Phase::Move);
        self.plow(ground, desk, time);
        self.commit(desk, time);
        self.travel(desk, time);
        self.wind(time);
        self.tire(desk);
        true
    }

    /// Скорости подшага, когда касания известны. Меняет только рабочее место: до [`Group::commit`] всё можно посчитать заново.
    pub(crate) fn collide(&mut self, ground: &Ground, desk: &mut Desk, time: f32) {
        let looking = clock(Phase::Look);
        desk.held.clear();
        desk.tugged.clear();
        desk.willed.clear();
        desk.strained.clear();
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
        self.burden(desk, time);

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
        drop(looking);
        let _clock = clock(Phase::Solve);
        self.resolve(ground, desk, time);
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
        for Member { body, sea, .. } in self.members.iter_mut().filter(|m| m.moves() && !m.body.devices.is_empty()) {
            body.drew(&sea.forces, time);
        }
        for &(i, strain, push) in &desk.strained {
            let Member { body, sea, .. } = &mut self.members[i as usize];
            body.strained(&sea.strains[strain as usize], push, time, &mut sea.gyro);
        }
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
        for (i, member) in self.members.iter().enumerate().filter(|(_, m)| m.moves() && !m.body.devices.is_empty()) {
            // плечо — на середину подшага, как и у всех устройств: так корабль качается под шаром в своём ритме, а не медленнее
            for (arm, force) in member.body.hoists() {
                lean(&mut desk.bends[i], &arm, &scaled(&force, 0.5 * time * time));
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

    /// Ищет касания пар, где кто-то движется: всех заново (`fresh`) или только тех, кто с прошлого раза проснулся. Спящего, которого задело
    /// тело, ведомое игрой, будит.
    pub(crate) fn touch(&mut self, ground: &Ground, desk: &mut Desk, time: f32, fresh: bool) {
        let _clock = clock(Phase::Touch);
        if fresh {
            desk.spaces.clear();
            desk.spaces.extend(self.members.iter().zip(&desk.frames).map(|(m, frame)| m.body.space_in(frame)));
            desk.cases.clear();
            desk.cases.extend(self.members.iter().zip(&desk.frames).map(|(m, frame)| Some(Case::new(&m.body.bounds?, frame))));
            desk.found.clear();
            desk.found.resize(self.pairs.len(), false);
            desk.truces.clear();
            for Link { joint, a, b, .. } in self.links.iter().filter(|link| link.joint.collide) {
                let turn = a.map_or(Quat::IDENTITY, |a| self.members[a].body.rot);
                let pivot = joint.pivot(&turn, &b.map_or(Frame::WORLD, |b| desk.frames[b]));
                // в паре мир всегда второй
                let (a, b) = a.map_or((*b, None), |a| (Some(a), *b));
                let clear = joint.clear.filter(|_| b.is_none());
                if let (Some(a), true) = (a, pivot.is_some() || clear.is_some()) {
                    desk.truces.push(Truce { a, b, pivot, clear });
                }
            }
        }
        loop {
            desk.stirs.clear();
            desk.stirs.extend(self.members.iter().map(Member::stirs));
            let mut list = std::mem::take(&mut desk.list);
            list.clear();
            for (p, pair) in self.pairs.iter_mut().enumerate() {
                let (one, two) = (desk.stirs[pair.a], pair.b.map_or(0, |b| desk.stirs[b]));
                let shoves = |i: u8, k: u8| i & LED != 0 && k & SLEEPS != 0;
                if desk.found[p] || (one | two) & MOVES == 0 && !shoves(one, two) && !shoves(two, one) {
                    continue;
                }
                desk.found[p] = true;
                let gone = pair.gone(&desk.paths);
                if gone[0] < pair.quiet[0] || gone[1] < pair.quiet[1] {
                    // с тех пор, как искали, коснуться они не могли, а помнить им нечего
                    if ground.laws {
                        list.push(p);
                    }
                    continue;
                }
                // долго ли им ещё не касаться, если они порознь: прошлого раза хватает, чтобы угадать
                let strangers = pair.memory.known.is_empty();
                if !desk.kept[p] {
                    desk.kept[p] = true;
                    std::mem::swap(&mut pair.memory, &mut desk.olds[p]);
                }
                if let Some(b) = pair.b {
                    let gap = match (&desk.spaces[pair.a], &desk.spaces[b]) {
                        (Some([la, ha]), Some([lb, hb])) => [0, 1, 2].map(|i| (la[i] - hb[i]).max(lb[i] - ha[i])).into_iter().fold(i64::MIN, i64::max),
                        _ => i64::MAX,
                    };
                    let mut free = blocks(gap) - AIR;
                    if gap <= BLOCK / 4 && ground.sieve && strangers {
                        if let (Some(one), Some(two)) = (&desk.cases[pair.a], &desk.cases[b]) {
                            free = one.apart(two) - AIR;
                        }
                    }
                    if gap > BLOCK / 4 || free > 0.0 {
                        pair.memory.clear();
                        pair.quiet[0] = if ground.sieve { gone[0] + free } else { 0.0 };
                        continue;
                    }
                }
                list.push(p);
            }
            let woken = self.hunt(ground, desk, &list, time);
            desk.list = list;
            if woken.is_empty() {
                break;
            }
            self.lift_beds(woken);
        }
    }

    /// Ищет касания этих пар; длинный список — вместе со свободными потоками. Отвечает, кого разбудить: их номера, как у [`Body::bed`].
    fn hunt(&mut self, ground: &Ground, desk: &mut Desk, list: &[usize], time: f32) -> Vec<u32> {
        let team = desk.team.clone().filter(|_| list.len() >= 2 * PART);
        let size = if team.is_some() { PART } else { list.len().max(1) };
        let mut parts = std::mem::take(&mut desk.parts);
        parts.resize_with(parts.len().max(list.len().div_ceil(size)), Part::default);
        for (part, list) in parts.iter_mut().zip(list.chunks(size)) {
            part.list.clear();
            part.list.extend_from_slice(list);
            part.pairs.clear();
            part.pairs.extend(list.iter().map(|&p| std::mem::take(&mut self.pairs[p])));
            part.done = false;
        }
        let used = list.len().div_ceil(size);
        if let Some(team) = team {
            let spare = parts.split_off(used);
            let game = Game {
                members: std::mem::take(&mut self.members),
                olds: std::mem::take(&mut desk.olds),
                frames: std::mem::take(&mut desk.frames),
                spaces: std::mem::take(&mut desk.spaces),
                paths: std::mem::take(&mut desk.paths),
                truces: std::mem::take(&mut desk.truces),
                terrain: self.terrain.take(),
                time,
            };
            let (game, found) = team.share(game, parts, ground, &mut desk.tools);
            (self.members, desk.olds, desk.frames, desk.spaces, desk.paths) = (game.members, game.olds, game.frames, game.spaces, game.paths);
            (desk.truces, self.terrain) = (game.truces, game.terrain);
            parts = found;
            parts.extend(spare);
        } else {
            let land = self.land(ground);
            let near = Near { members: &self.members, olds: &desk.olds, frames: &desk.frames, spaces: &desk.spaces, paths: &desk.paths, truces: &desk.truces, land, ground, time };
            parts[..used].iter_mut().for_each(|part| near.search(part, &mut desk.tools));
        }
        let mut woken = Vec::new();
        for part in &mut parts[..used] {
            for ((&p, pair), meets) in part.list.iter().zip(part.pairs.drain(..)).zip(&part.meets) {
                let (a, b) = (pair.a, pair.b);
                self.pairs[p] = pair;
                let Some(b) = b.filter(|_| *meets) else { continue };
                let shoved = [(a, b), (b, a)].into_iter().filter(|&(i, k)| self.members[i].shoves(&self.members[k]));
                woken.extend(shoved.map(|(_, k)| self.members[k].body.bed));
            }
            desk.contacts.append(&mut part.contacts);
            self.effort += part.effort;
            self.tally.broken += part.broken;
        }
        // память пар уже на месте: теперь можно и упасть вместе с тем, кто помогал
        assert!(parts[..used].iter().all(|part| part.done), "поиск касаний оборвался");
        desk.parts = parts;
        woken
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

    fn travel(&mut self, desk: &mut Desk, time: f32) {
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
            // с запасом на округления
            let (run, swing) = (run * part + 1e-5, swing * part);
            desk.paths[i][0] += run + swing * body.reach;
            desk.paths[i][1] += run + swing * (body.reach + AROUND);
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
    let speed = sub3(&sub3(&speed(c.a), &c.b.map_or([0.0; 3], speed)), &c.belt);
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
    pub fn wanted(&self, time: f32) -> f32 {
        if self.stuck && self.gap > 0.0 { -(self.gap - self.film).max(0.0) * DRAW } else { wanted(self.gap, time) }
    }

    /// Предел трения, если прижато с импульсом `press`. Липкое само прижимает тело к себе, поэтому держит и на стене.
    pub fn rubs(&self, press: f32, time: f32) -> Allowed {
        Allowed::Contact { hold: self.friction * self.grip() * time, rub: self.friction, press }
    }

    /// Скользит под грузом `load`, который блоку в этой точке одному не вынести.
    pub fn overbears(&self, load: f32, time: f32) -> bool {
        self.slip > HARD && load > self.bears * CRUMBLE * time
    }

    /// Схватило ли его липкое: пока щель есть, а сходятся быстро, — нет, сперва будет удар.
    fn grab(&mut self) {
        self.stuck = self.glue > 0.0 && (self.gap <= NEAR || self.approach <= HARD);
    }

    /// С какой силой его держит липкое.
    pub fn grip(&self) -> f32 {
        if self.stuck { self.glue } else { 0.0 }
    }
}

pub(crate) fn wanted(gap: f32, time: f32) -> f32 {
    if gap >= 0.0 {
        -gap / time
    } else {
        (-gap * MEND / time).min(MEND_SPEED)
    }
}

/// Пар в одной доле поиска: меньше раздавать незачем — разбудить поток дольше.
const PART: usize = 32;

/// Рабочее место помощника: списки для поиска одной пары и место для одной кучи.
#[derive(Default)]
pub(crate) struct Tools {
    pub bench: Bench,
    tray: Tray,
    order: Vec<usize>,
    /// Какие нормали встретились у пары: нормаль, стена ли это, липкая ли грань, отскок.
    ways: Vec<([i32; 3], [bool; 2], f32)>,
}

/// Доля поиска: какие пары проверить и что нашлось.
#[derive(Default)]
pub(crate) struct Part {
    pub list: Vec<usize>,
    pub pairs: Vec<Pair>,
    /// Касаются ли эти тела или коснутся за подшаг.
    meets: Vec<bool>,
    contacts: Vec<Contact>,
    effort: u64,
    /// Сколько раз сито ответило не то, что полный поиск: так не бывает, но при [`Ground::laws`] это проверяется.
    broken: u32,
    /// Проверены все.
    pub done: bool,
}

/// Всё, что нужно для поиска, пока его ведут несколько потоков. За поиск ничего из этого не меняется.
#[derive(Default)]
pub(crate) struct Game {
    members: Vec<Member>,
    olds: Vec<Memory>,
    frames: Vec<Frame>,
    pub spaces: Vec<Option<[Point; 2]>>,
    paths: Vec<[f32; 2]>,
    truces: Vec<Truce>,
    terrain: Option<Volume>,
    time: f32,
}

impl Chore for Game {
    type Part = Part;

    fn act(&self, part: &mut Part, ground: &Ground, tools: &mut Tools, _: Option<&dyn Crew>) {
        let Game { members, olds, frames, spaces, paths, truces, terrain, time } = self;
        let land = terrain.as_ref().unwrap_or(&ground.terrain);
        Near { members, olds, frames, spaces, paths, truces, land, ground, time: *time }.search(part, tools);
    }
}

/// Поиск касаний: на что смотреть.
struct Near<'a> {
    members: &'a [Member],
    olds: &'a [Memory],
    frames: &'a [Frame],
    spaces: &'a [Option<[Point; 2]>],
    paths: &'a [[f32; 2]],
    truces: &'a [Truce],
    land: &'a Volume,
    ground: &'a Ground,
    time: f32,
}

impl Near<'_> {
    fn search(&self, part: &mut Part, tools: &mut Tools) {
        part.contacts.clear();
        part.meets.clear();
        (part.effort, part.broken) = (0, 0);
        for i in 0..part.list.len() {
            let meets = self.pair(i, part, tools);
            part.meets.push(meets);
        }
        part.done = true;
    }

    /// Касания `i`-й пары в доле. `true` — тела касаются или коснутся за подшаг, а не просто близко.
    fn pair(&self, i: usize, part: &mut Part, tools: &mut Tools) -> bool {
        let Part { list, pairs, contacts, effort, broken, .. } = part;
        let (p, pair) = (list[i], &mut pairs[i]);
        let (ground, time, old) = (self.ground, self.time, &self.olds[p]);
        let (a, b, gone) = (pair.a, pair.b, pair.gone(self.paths));
        let body_a = &self.members[a].body;
        let (frame_a, frame_b) = (&self.frames[a], b.map_or(Frame::WORLD, |b| self.frames[b]));
        let (volume_b, before_b) = match b {
            Some(b) => (&self.members[b].body.volume, &self.members[b].body.before),
            None => (self.land, &Frame::WORLD),
        };
        let fresh = body_a.wrecks > 0 || b.is_some_and(|b| self.members[b].body.wrecks > 0);
        let limits = Limits { fresh, ..Limits::default() };
        let Tools { tray, order, ways, .. } = tools;
        let place = || Relative::new(frame_a, &frame_b, &body_a.before, before_b);
        let ends = [End { volume: &body_a.volume, frame: frame_a, member: Some(&self.members[a]) }, End { volume: volume_b, frame: &frame_b, member: b.map(|b| &self.members[b]) }];
        // стена границы — те же касания, что с рельефом
        let walled = |by: i64| b.is_none() && self.spaces[a].is_some_and(|space| ground.walled(&wider(space, limits.depth + by)));
        if gone[0] < pair.quiet[0] || gone[1] < pair.quiet[1] {
            // сюда такие попадают только при включённых законах: искать здесь нечего, и это надо проверить
            *broken += (walled(0) || !agrees(&[], [0; 3], &body_a.volume, volume_b, &place(), &ground.blocks, &limits, &[])) as u32;
            return false;
        }
        let sifted = if fresh || !ground.sieve { None } else { sift(&mut pair.sift, &mut pair.holds, ends[0], ends[1], gone[1], &ground.blocks, &limits, time, tray) };
        let anchor = sifted.unwrap_or_else(|| {
            let place = place();
            find(&body_a.volume, volume_b, &place, &ground.blocks, &limits, &old.known, &mut tray.scratch, &mut tray.touches);
            place.anchor
        });
        if ground.laws && sifted.is_some() {
            *broken += !agrees(&tray.touches, anchor, &body_a.volume, volume_b, &place(), &ground.blocks, &limits, &old.known) as u32;
        }
        let touches = &mut tray.touches;
        if walled(0) {
            hold(&ground.fences, &body_a.volume, &Relative::from(anchor, frame_a, &body_a.before), &limits, &old.known, touches);
        }
        for truce in self.truces.iter().filter(|truce| (truce.a, truce.b) == (a, b) || b.is_some() && (Some(truce.a), truce.b) == (b, Some(a))) {
            touches.retain(|touch| touch.is_wall() || !truce.covers(frame_b.point(add(anchor.map(from_block), touch.point))));
        }
        let memory = &mut pair.memory;
        memory.clear();
        if touches.is_empty() {
            memory.time = old.time;
            // пока сито годно, тела проходят меньше блока
            let idle = sifted.is_some() && pair.sift.as_ref().is_some_and(|sift| sift.is_empty()) && !walled(BLOCK);
            pair.quiet[1] = if idle { pair.holds } else { 0.0 };
            return false;
        }
        *effort += price::PAIR + touches.len() as u64 * price::TOUCH;
        order.clear();
        order.extend(0..touches.len());
        order.sort_unstable_by_key(|&i| (touches[i].name, touches[i].plane));
        memory.known.extend(order.iter().map(|&i| (touches[i].name, touches[i].plane)));
        memory.pushes.resize(touches.len(), [0.0; 3]);
        memory.time = old.time;

        let axes_b = columns(&frame_b.axes);
        let anchor = anchor.map(from_block);
        let gentle = body_a.gentle || b.is_some_and(|b| self.members[b].body.gentle);
        // легла грань — углы уже ни при чём
        let flat = touches.iter().any(|t| t.area > 0);
        ways.clear();
        let first = contacts.len();
        let mut meets = false;
        for touch in touches.iter() {
            let normal = turned(&axes_b, &touch.normal.map(crate::math::unit));
            let point = frame_b.point(add(anchor, touch.point));
            let wall = touch.is_wall();
            let blocks_here = [touch.block_a, touch.block_b];
            let stuff = || {
                let of = |volume: &Volume, at: [i32; 3]| ground.blocks.state(state_at(volume, at)).material;
                [of(&body_a.volume, touch.block_a), if wall { 0 } else { of(volume_b, touch.block_b) }]
            };
            let stuff = match pair.sift.as_mut().filter(|_| sifted.is_some() && !wall) {
                Some(sift) => sift.stuff(contacts.len() - first, blocks_here, stuff),
                None => stuff(),
            };
            let [ma, mb] = stuff.map(|number| ground.materials.get(number as usize).copied().unwrap_or_default());
            let mb = if wall { SMOOTH } else { mb };
            let mut friction = ma.friction.min(mb.friction);
            let mut belt = [0.0; 3];
            let runs = [self.members[a].body.belt(touch.block_a), if wall { None } else { b.map_or_else(|| ground.belts.get(&touch.block_b), |b| self.members[b].body.belt(touch.block_b)) }];
            if runs != [None; 2] {
                let own = [columns(&frame_a.axes), axes_b];
                let rubs = [0, 1].map(|k| runs[k].map(|belt| belt.friction).filter(|own| *own >= 0.0).unwrap_or([ma, mb][k].friction));
                friction = rubs[0].min(rubs[1]);
                for (k, sign) in [(0, -1.0f32), (1, 1.0)] {
                    if let Some(run) = runs[k] {
                        // наружу из `b` смотрит сама нормаль, наружу из `a` — обратная
                        let out = into(&own[k], &scaled(&normal, sign));
                        belt = add3(&belt, &scaled(&turned(&own[k], &run.at(&out)), sign));
                    }
                }
            }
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
                blocks: blocks_here,
                gap: blocks(touch.gap),
                friction,
                belt,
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
                weight: None,
                push: start,
                load: 0.0,
                drag: [0.0; 3],
                // что в прошлый раз ничего не держало, то прижато заново
                known: start != [0.0; 3],
                touches: false,
            };
            (contact.approach, contact.slip) = closing(self.members, |i| self.members[i].own_speed(), &contact);
            contact.grab();
            meets |= contact.stuck || touch.gap <= SKIN || blocks(touch.gap - SKIN) <= 1.5 * contact.approach * time;
            contacts.push(contact);
        }
        for (slot, &i) in order.iter().enumerate() {
            contacts[first + i].slot = slot;
        }
        meets
    }
}
