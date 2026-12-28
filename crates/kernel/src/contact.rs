//! Касания двух тел из блоков. Всё в целых числах, в осях второго тела.
//!
//! Два тела касаются тремя способами: угол первого — о грань второго, угол второго — о грань первого, ребро — о ребро.
//! Поворот у всех блоков тела общий, поэтому каждой грани подходит один вид углов из восьми, а каждой паре осей — один вид
//! рёбер из четырёх. Остальные отбрасываются целиком, не глядя на отдельные блоки.
//!
//! **Кожа.** Угол считается стоящим над гранью, только если над ней есть хотя бы [`SKIN`] его тела. Поэтому тело
//! шириной ровно в проём проходит, а блок, стоящий ровно на блоке, не проваливается. Само расстояние меряется
//! по настоящей форме: ничего не утоплено.
//!
//! **Память.** Углубление больше кожи засчитывается, только если при прошлом поиске этот угол был снаружи этой грани или уже
//! упирался в неё. Иначе углубление на миллиметр в пол у края площадки приняли бы за удар о торец. И «ещё касается», и «был снаружи»
//! решает одна и та же точка, сдвинутая от угла внутрь тела на кожу, а у рёбер — одна и та же глубина ([`hidden`]): между двумя разными
//! мерами остался бы просвет, где угол не держит ничто. Рёбра, скрестившиеся самым кончиком, задели друг друга вскользь: это не вход.
//!
//! Если тела пересеклись, а память не признаёт ни одного касания (угол за шаг успел войти в одну грань и выйти в другую),
//! берётся самое мелкое из отвергнутых, которое не толкает в уже найденную преграду.
//!
//! **Крушение.** Сломанный блок открывает углы соседей, и открыться они могут уже внутри чужого тела: память о них молчит. Поэтому, пока
//! что-то ломается ([`Limits::fresh`]), непонятный угол выходит через ближайшую из граней, на которые смотрит.
//!
//! **Закопанные.** Угол глубже [`Limits::depth`] касанием не считается. Но если тело ничто не держит, а угол его закопан (корабль залили
//! камнем, мир изменили без нас), выход ищется до [`BURIED`] и берётся самый короткий: иначе тело провалилось бы сквозь землю.
//!
//! **Имена.** У угла в каждую сторону бывает одна грань, а две прямые скрещиваются в одной точке. Поэтому имя касания —
//! это угол и сторона либо две прямые, без номеров блоков: сползая с блока на блок, тело опирается на то же касание.
//!
//! **Липкие грани** касаются ещё и площадью ([`crate::features::PadAt`]). Липкое хватает то, что подошло к нему ближе [`GRASP`], а
//! схваченное отпускает, растянувшись на [`TEAR`]. Счёт — от того места, где блок виден: мёд виден дальше своей формы ([`Touch::film`]).
//!
//! **Ограда** ([`Fence`]) — стены без блоков: из коробки тело не выпустят, а внутрь впустят. Плоскость трогают только углы, рёбра ей
//! не нужны. Кто где был, решает та же память: угол, который и раньше был снаружи, стена не замечает.

use crate::features::{EdgeAt, FILM};
use crate::fixed::{block, fraction, from_block, from_units, isqrt, round_div, round_shift, round_shift_wide, Point, BLOCK, FRAC, UNITS, UNIT_BITS, UNIT_SHIFT};
use crate::rot::{Frame, ROT, ROT_ONE};
use crate::section::{cell, Blocks};
use crate::shape::{others, Column, CUBE, EMPTY};
use crate::volume::Volume;

mod sieve;
pub use sieve::{Bin, Sieve, MOST_SPARE};

/// Кожа: 2 единицы формы, 1/128 блока.
pub const SKIN_UNITS: i32 = 2;
pub const SKIN: i64 = (SKIN_UNITS as i64) << UNIT_SHIFT;
/// Насколько угол или ребро могут отвернуться от поверхности и всё ещё проверяться (синус, около 10°). Так плоско
/// лежащее тело держат все углы днища, а не один самый нижний.
const TURNED: i64 = ROT_ONE as i64 * 17 / 100;
/// Ближе этого к липкому — уже прилипло.
pub const GRASP: i64 = BLOCK >> 4;
/// Растянувшись сильнее, прилипшее отрывается.
pub const TEAR: i64 = GRASP * 2;
/// Синус наклона, дальше которого грань не ложится на чужую, а касается её углом: 20°. Легла — ближний край тянет за собой остальные.
const SLANT: i64 = ROT_ONE as i64 * 342 / 1000;
/// Косинус угла, при котором две стены ещё стоят друг против друга и вместе составляют щель.
const FACING: i64 = ROT_ONE as i64 * 9 / 10;
/// Глубже этого из чужого тела уже не выбраться.
const BURIED: i64 = 16 * BLOCK;
/// Рёбра ближе к параллельным не проверяются: на длине в 128 блоков они расходятся на одну кожу, и касание держат концы.
const PARALLEL: i64 = ROT_ONE as i64 >> 14;

/// Одно касание.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Touch {
    /// Середина между поверхностями: в осях второго тела, от угла блока [`Relative::anchor`].
    pub point: Point,
    /// Наружу от второго тела, к первому. Доли 2⁻³⁰.
    pub normal: [i32; 3],
    /// Зазор вдоль нормали; меньше нуля — углубление.
    pub gap: i64,
    /// Одно и то же, пока касаются те же угол и сторона или те же две прямые.
    pub name: u64,
    /// Где грань, в единицах формы; у рёбер 0.
    pub plane: i64,
    /// Вид: какой угол о какую сторону, какие рёбра или какая липкая грань о какую сторону.
    pub kind: u16,
    /// Липкая площадь в квадратных единицах формы; 0 — касаются угол или ребро.
    pub area: u32,
    /// Сколько от липкой грани до места, где блок виден. Не больше [`FILM`].
    pub film: i64,
    pub block_a: [i32; 3],
    pub block_b: [i32; 3],
}

/// Вид касания о стену ограды — в старших битах [`Touch::kind`]. 0 — угол, 1 — рёбра, 2 — липкая грань.
const WALL: u16 = 3 << 12;

impl Touch {
    /// Косинус угла между нормалями, доли 2⁻³⁰.
    fn along(&self, other: &Touch) -> i64 {
        (0..3).map(|i| round_shift(self.normal[i] as i64 * other.normal[i] as i64, ROT)).sum()
    }

    /// Стена ли это ограды: блока за ней нет.
    #[inline]
    pub fn is_wall(&self) -> bool {
        self.kind & WALL == WALL
    }

    /// Касание, найденное в осях первого тела, где второе — гость, → в осях второго. `now` — первое в осях второго.
    #[inline]
    fn turn_over(&mut self, now: &Frame) {
        self.point = now.point(self.point);
        let n = now.axes.apply(self.normal.map(|c| c as i64));
        self.normal = [-n[0] as i32, -n[1] as i32, -n[2] as i32];
        std::mem::swap(&mut self.block_a, &mut self.block_b);
    }
}

/// Ограда: коробка, из которой тело не выпустят, а внутрь впустят.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Fence {
    /// Границы блоков. [`i32::MIN`] снизу и [`i32::MAX`] сверху — стены с этой стороны нет.
    pub low: [i32; 3],
    pub high: [i32; 3],
}

impl Default for Fence {
    fn default() -> Self {
        Fence::NONE
    }
}

impl Fence {
    pub const NONE: Fence = Fence { low: [i32::MIN; 3], high: [i32::MAX; 3] };

    /// Задевает ли коробка мира хоть одну из стен.
    pub fn crosses(&self, low: &Point, high: &Point) -> bool {
        let [from, to] = [self.low, self.high].map(|c| c.map(from_block));
        let across = |i: usize, wall: i64| {
            let (u, v) = others(i);
            low[i] <= wall && wall <= high[i] && low[u] <= to[u] && from[u] <= high[u] && low[v] <= to[v] && from[v] <= high[v]
        };
        (0..3).any(|i| self.low[i] != i32::MIN && across(i, from[i]) || self.high[i] != i32::MAX && across(i, to[i]))
    }
}

/// Касание прошлого поиска: имя и грань.
pub type Known = (u64, i64);

/// Как далеко искать.
#[derive(Clone, Copy, Debug)]
pub struct Limits {
    /// Наибольший зазор. Не меньше пути, который тела пройдут до следующего поиска.
    pub margin: i64,
    /// Наибольшее углубление, которое ещё считается касанием. Не меньше двух таких путей.
    pub depth: i64,
    /// Только что ломались блоки: у уцелевших открылись углы, которых раньше не было, и память о них ничего не знает.
    pub fresh: bool,
}

impl Default for Limits {
    fn default() -> Self {
        Limits { margin: BLOCK / 4, depth: BLOCK / 2, fresh: false }
    }
}

/// Где первое тело относительно второго: сейчас и при прошлом поиске.
#[derive(Clone, Copy, Debug)]
pub struct Relative {
    /// Блок второго тела, от угла которого ведётся счёт. Числа остаются малыми в любой точке мира, и столкновение
    /// у границы мира даёт те же биты, что у нуля.
    pub anchor: [i32; 3],
    pub now: Frame,
    pub before: Frame,
}

impl Relative {
    pub fn new(a: &Frame, b: &Frame, a_before: &Frame, b_before: &Frame) -> Relative {
        let now = a.seen_from(b);
        Relative::from(now.at.map(block), &now, &a_before.seen_from(b_before))
    }

    /// То же со счётом от данного блока. `now` и `before` — первое тело в осях второго.
    pub fn from(anchor: [i32; 3], now: &Frame, before: &Frame) -> Relative {
        let near = |frame: &Frame| Frame { at: [0, 1, 2].map(|i| frame.at[i] - from_block(anchor[i])), axes: frame.axes };
        Relative { anchor, now: near(now), before: near(before) }
    }

    pub fn still(a: &Frame, b: &Frame) -> Relative {
        Relative::new(a, b, a, b)
    }
}

/// Место для промежуточных списков: между шагами не освобождается.
#[derive(Default)]
pub struct Scratch {
    /// Секции первого тела и второго, рядом с которыми есть чужое.
    firsts: Vec<Near>,
    seconds: Vec<Near>,
    /// Сколько пар секций сошлось.
    pairs: u64,
    refused: Vec<Touch>,
    looked: u64,
    buried: bool,
}

/// Секция и коробка в осях её тела, за которой ничего чужого уже нет.
#[derive(Clone, Copy)]
struct Near {
    section: u32,
    reach: Space,
}

impl Scratch {
    /// Во что обошёлся последний поиск: углов, которые пришлось приложить к чужим граням. Прочая работа переведена в них же.
    pub fn effort(&self) -> u64 {
        self.looked + self.pairs * 16
    }
}

/// Поискать рёбра вокруг одного ребра — как приложить столько углов.
const EDGE: u64 = 3;
/// Если рёбер каждого вида в секции не больше стольких, они просматриваются подряд.
const SHORT: usize = 8;
/// Касание ищется по точкам, сдвинутым на кожу, и у пары рёбер сдвинуты обе. Настолько дальше от чужого, чем кажется, может быть угол или
/// ребро.
const BESIDE: i64 = 6 * SKIN;

/// Тело и блок, от угла которого считаются его координаты.
#[derive(Clone, Copy)]
struct Side<'a> {
    volume: &'a Volume,
    zero: [i32; 3],
}

impl Side<'_> {
    /// Угол секции в единицах формы.
    #[inline]
    fn units(&self, section: [i32; 3]) -> [i32; 3] {
        [0, 1, 2].map(|i| (section[i] * 16 - self.zero[i]) * UNITS)
    }
}

/// Коробка в координатах тела.
#[derive(Clone, Copy)]
struct Space {
    low: Point,
    high: Point,
}

impl Space {
    const NOTHING: Space = Space { low: [i64::MAX; 3], high: [i64::MIN; 3] };

    fn include(&mut self, other: &Space) {
        for i in 0..3 {
            self.low[i] = self.low[i].min(other.low[i]);
            self.high[i] = self.high[i].max(other.high[i]);
        }
    }

    fn wider(&self, by: i64) -> Space {
        Space { low: self.low.map(|c| c - by), high: self.high.map(|c| c + by) }
    }

    /// Та же коробка в единицах формы от точки `origin`, с округлением наружу.
    fn units_from(&self, origin: [i32; 3]) -> [[i32; 3]; 2] {
        // дальше тысячи блоков от угла секции всё равно ничего её нет
        const FAR: i64 = 1024 * UNITS as i64;
        let near = |c: i64, i: usize| ((c >> UNIT_SHIFT) - origin[i] as i64).clamp(-FAR, FAR) as i32;
        [[0, 1, 2].map(|i| near(self.low[i], i)), [0, 1, 2].map(|i| near(self.high[i], i) + 1)]
    }

    #[inline]
    fn meets(&self, low: &Point, high: &Point) -> bool {
        self.low[0] <= high[0] && low[0] <= self.high[0] && self.low[1] <= high[1] && low[1] <= self.high[1] && self.low[2] <= high[2] && low[2] <= self.high[2]
    }
}

/// Собранные касания и отвергнутые памятью.
struct Found<'a> {
    out: &'a mut Vec<Touch>,
    refused: &'a mut Vec<Touch>,
    looked: &'a mut u64,
    buried: &'a mut bool,
}

impl Found<'_> {
    /// Если ни одно касание не объясняет пересечения — самое мелкое из отвергнутых, лучше такое, которому ничто не мешает с другой
    /// стороны.
    fn way_out(&mut self) {
        if self.refused.is_empty() || self.out.iter().any(|t| t.gap <= SKIN / 8 - SKIN) {
            return;
        }
        self.refused.sort_unstable_by_key(|t| (-t.gap, t.point, t.normal));
        let free = self.refused.iter().find(|touch| !self.out.iter().any(|t| t.gap < SKIN && t.along(touch) < -(ROT_ONE as i64) / 2));
        self.out.push(*free.unwrap_or(&self.refused[0]));
    }
}

/// В щели у́же тела держат обе стены, но толкать можно не дальше, чем есть место: иначе они перебрасывали бы тело друг другу и оно вечно
/// дрожало бы.
fn squeeze(out: &mut [Touch]) {
    let deep = out.iter().filter(|t| t.gap < -SKIN);
    let rooms: Vec<(u64, i64)> = deep.filter_map(|d| out.iter().filter(|t| t.along(d) < -FACING).map(|t| t.gap.max(0)).min().map(|room| (d.name, room))).collect();
    for (name, room) in rooms {
        for touch in out.iter_mut().filter(|t| t.name == name) {
            touch.gap = touch.gap.max(-room);
        }
    }
}

/// Все касания тел. Порядок зависит только от того, где и чем тела касаются: ни от разбиения на секции, ни от порядка их
/// загрузки. У секций обоих тел, которые могут встретиться, должны быть готовы углы и рёбра
/// ([`Volume::prepare`]). `known` — касания прошлого поиска по возрастанию имени.
pub fn find(a: &Volume, b: &Volume, place: &Relative, blocks: &Blocks, limits: &Limits, known: &[Known], scratch: &mut Scratch, out: &mut Vec<Touch>) {
    scratch.looked = 0;
    scratch.buried = false;
    search(a, b, place, blocks, limits, known, scratch, out);
    if scratch.buried && !out.iter().any(|t| t.gap < SKIN) {
        search(a, b, place, blocks, &Limits { depth: BURIED, fresh: true, ..*limits }, known, scratch, out);
        // выход у тела один: каждый угол предлагает свой, а верен самый короткий
        let way = out.iter().filter(|t| t.gap < -SKIN).max_by_key(|t| t.gap).map(|t| t.normal);
        out.retain(|t| t.gap >= -SKIN || Some(t.normal) == way);
    }
    squeeze(out);
}

#[allow(clippy::too_many_arguments)]
fn search(a: &Volume, b: &Volume, place: &Relative, blocks: &Blocks, limits: &Limits, known: &[Known], scratch: &mut Scratch, out: &mut Vec<Touch>) {
    out.clear();
    let (first, second) = (Side { volume: a, zero: [0; 3] }, Side { volume: b, zero: place.anchor });
    let now = Frame::WORLD.seen_from(&place.now);
    let Scratch { firsts, seconds, pairs, refused, looked, buried } = scratch;
    *pairs = 0;
    let Some((space_a, space_b)) = near_sections(&first, &second, &place.now, &now, limits.margin + BESIDE, firsts, seconds, pairs) else {
        return;
    };
    let search = Search { blocks, limits, known };
    refused.clear();
    let mut found = Found { out, refused, looked, buried };

    // углы второго тела — в осях первого, потом перевести в общие
    search.corners(&second, &first, &now, &|| Frame::WORLD.seen_from(&place.before), &space_a, seconds, true, &mut found);
    search.pads(&second, &first, &now, &space_a, seconds, true, &mut found);
    found.out.iter_mut().chain(found.refused.iter_mut()).for_each(|touch| touch.turn_over(&place.now));

    search.corners(&first, &second, &place.now, &|| place.before, &space_b, firsts, false, &mut found);
    search.pads(&first, &second, &place.now, &space_b, firsts, false, &mut found);
    search.edges(&first, &second, place, &now, &space_b, firsts, &mut found);

    found.way_out();
    arrange(out);
}

/// Расставляет касания в порядке, который зависит только от них самих. Столбы двух заборов друг на друге перекрываются, и одно ребро
/// находится дважды: остаётся одно.
fn arrange(out: &mut Vec<Touch>) {
    out.sort_unstable_by(|x, y| (x.point, x.normal, x.kind, x.name).cmp(&(y.point, y.normal, y.kind, y.name)).then_with(|| (x.block_a, x.block_b).cmp(&(y.block_a, y.block_b))));
    out.dedup_by_key(|t| t.name);
}

/// Касания тела о стены оград: прибавляются к касаниям с рельефом, которые уже есть в `out`. `place` — где тело в мире, счёт ведётся
/// от того же блока, что и у [`find`].
///
/// Стена не толкает: угол глубже кожи она держит, только если застала его внутри. Поэтому, если ограда сжалась и тело оказалось за ней,
/// оно свободно и может вернуться.
pub fn hold(fences: &[Fence], body: &Volume, place: &Relative, limits: &Limits, known: &[Known], out: &mut Vec<Touch>) {
    let mut land = out.len();
    let side = Side { volume: body, zero: [0; 3] };
    let facing = Facing::new(&place.now);
    for fence in fences {
        let (walls, all) = (Walls::new(fence, &place.anchor), out.len());
        for entry in body.entries() {
            let (Some(bounds), Some(features)) = (entry.bounds, &entry.features) else {
                continue;
            };
            let origin = side.units(entry.at);
            let seen = seen_space(&place.now, origin, bounds);
            let near = [0, 1, 2, 3, 4, 5].map(|face| {
                let (one, two) = (walls.gap(face, &seen.low), walls.gap(face, &seen.high));
                one.min(two) <= limits.margin && one.max(two) >= -limits.depth
            });
            for solid in 0..8 {
                let faces = &facing.faces[solid][..facing.count[solid]];
                if !faces.iter().any(|&face| near[face as usize]) {
                    continue;
                }
                let inward = place.now.axes.apply_units(inset(solid));
                for corner in &features.corners[solid] {
                    let local = [0, 1, 2].map(|i| origin[i] + corner.at[i] as i32);
                    let p = place.now.point_units(local);
                    let kind = |face: usize| WALL | (solid as u16) << 4 | (face as u16) << 1;
                    let name = |face: usize| name_of(kind(face), line_of(&side, local, [0, 1, 2]), 0);
                    // угол внутри, или его там застали
                    let holds = |face: usize| {
                        let gap = walls.gap(face, &p);
                        let was = || walls.gap(face, &place.before.point_units(local));
                        gap >= -SKIN || gap >= -limits.depth && (was() >= -SKIN || knows(known, name(face), walls.plane(face)))
                    };
                    // за углом ограды стены уже нет: там снаружи всё тело
                    let inside = |axis: usize| {
                        let own = p[axis] + inward[axis];
                        let beyond = if own < walls.at[axis * 2 + 1] {
                            axis * 2 + 1
                        } else if own > walls.at[axis * 2] {
                            axis * 2
                        } else {
                            return true;
                        };
                        faces.contains(&(beyond as u8)) && holds(beyond)
                    };
                    for face in faces.iter().map(|&face| face as usize) {
                        let (axis, up) = (face >> 1, face & 1 == 1);
                        let (u, v) = others(axis);
                        let gap = walls.gap(face, &p);
                        if gap > limits.margin || !holds(face) || !inside(u) || !inside(v) {
                            continue;
                        }
                        let mut normal = [0; 3];
                        normal[axis] = if up { ROT_ONE } else { -ROT_ONE };
                        let mut point = p;
                        point[axis] = (p[axis] + walls.at[face]) >> 1;
                        let mut block_b = [0, 1, 2].map(|i| block(p[i]) + place.anchor[i]);
                        block_b[axis] = walls.beyond(face);
                        let block_a = block_of(entry.at, corner.cell);
                        out.push(Touch { point, normal, gap, name: name(face), plane: walls.plane(face), kind: kind(face), area: 0, film: 0, block_a, block_b });
                    }
                }
            }
        }
        if out.len() > all {
            // блок, чья грань лежит в самой стене, стоит уже за ней: держит стена, а не он
            let (before, mut n) = (out.len(), 0);
            out.retain(|touch| {
                n += 1;
                n > land || !walls.hides(touch)
            });
            land -= before - out.len();
        }
    }
    out[land..].sort_unstable_by_key(|t| (t.point, t.normal, t.kind));
    // стены двух оград могли совпасть
    let mut last = None;
    let mut n = 0;
    out.retain(|touch| {
        n += 1;
        n <= land || last.replace(touch.name) != Some(touch.name)
    });
}

/// Стены ограды от блока, от которого ведётся счёт касаний. Номер стены — ось * 2, плюс 1, если внутрь от неё — в сторону роста.
struct Walls {
    at: [i64; 6],
    blocks: [i32; 6],
}

impl Walls {
    fn new(fence: &Fence, anchor: &[i32; 3]) -> Walls {
        let blocks = [0, 1, 2, 3, 4, 5].map(|face| if face & 1 == 1 { fence.low[face >> 1] } else { fence.high[face >> 1] });
        // дальше миллиарда блоков от тела стены всё равно что нет
        let at = [0, 1, 2, 3, 4, 5].map(|face| (blocks[face] as i64 - anchor[face >> 1] as i64).clamp(-1 << 30, 1 << 30) << FRAC);
        Walls { at, blocks }
    }

    /// Сколько от точки до стены; меньше нуля — точка снаружи.
    #[inline]
    fn gap(&self, face: usize, p: &Point) -> i64 {
        let c = p[face >> 1];
        if face & 1 == 1 { c - self.at[face] } else { self.at[face] - c }
    }

    fn plane(&self, face: usize) -> i64 {
        self.blocks[face] as i64 * UNITS as i64
    }

    /// Первый ряд блоков за стеной.
    fn beyond(&self, face: usize) -> i32 {
        self.blocks[face].wrapping_sub((face & 1) as i32)
    }

    /// Касание ли это с блоком за стеной, чья грань лежит в ней самой.
    fn hides(&self, touch: &Touch) -> bool {
        (0..6).any(|face| {
            let axis = face >> 1;
            let along = if face & 1 == 1 { touch.normal[axis] } else { -touch.normal[axis] };
            let surface = touch.point[axis] - round_shift(touch.normal[axis] as i64 * touch.gap, ROT + 1);
            along > ROT_ONE - ROT_ONE / 64 && touch.block_b[axis] == self.beyond(face) && (surface - self.at[face]).abs() <= SKIN
        })
    }
}

/// Секции обоих тел, которые могут коснуться, и коробки, где они лежат: в осях первого тела и в осях второго. `pairs` — сколько пар
/// сошлось.
#[allow(clippy::too_many_arguments)]
fn near_sections(a: &Side, b: &Side, now: &Frame, back: &Frame, margin: i64, firsts: &mut Vec<Near>, seconds: &mut Vec<Near>, pairs: &mut u64) -> Option<(Space, Space)> {
    firsts.clear();
    seconds.clear();
    let (mut space_a, mut space_b) = (Space::NOTHING, Space::NOTHING);
    for (index, entry) in a.volume.entries().iter().enumerate() {
        let Some(bounds) = entry.bounds else {
            continue;
        };
        let own = solid_part(a, entry.at, bounds);
        let seen = seen_space(now, a.units(entry.at), bounds).wider(margin);
        let mut mine = Space::NOTHING;
        let mut from = [0i32; 3];
        let mut to = [0i32; 3];
        for i in 0..3 {
            // соседняя секция может доставать сюда высокой формой: ещё блок запаса
            from[i] = (block(seen.low[i] - BLOCK) + b.zero[i]) >> 4;
            to[i] = (block(seen.high[i] + BLOCK) + b.zero[i]) >> 4;
        }
        for y in from[1]..=to[1] {
            for z in from[2]..=to[2] {
                for x in from[0]..=to[0] {
                    let Some(other) = b.volume.find([x, y, z]) else {
                        continue;
                    };
                    let near = &b.volume.entries()[other];
                    let Some(solid) = near.bounds else {
                        continue;
                    };
                    let part = solid_part(b, near.at, solid);
                    // повёрнутую коробку отсекает и взгляд с другой стороны: без него проверялись бы пары, стоящие углом друг к другу
                    if !seen.meets(&part.low, &part.high) {
                        continue;
                    }
                    let theirs = seen_space(back, b.units(near.at), solid).wider(margin);
                    if theirs.meets(&own.low, &own.high) {
                        *pairs += 1;
                        mine.include(&theirs);
                        seconds.push(Near { section: other as u32, reach: seen });
                        space_a.include(&own);
                        space_b.include(&part);
                    }
                }
            }
        }
        if mine.low[0] <= mine.high[0] {
            firsts.push(Near { section: index as u32, reach: mine });
        }
    }
    if firsts.is_empty() {
        return None;
    }
    if seconds.len() > 1 {
        seconds.sort_unstable_by_key(|near| near.section);
        seconds.dedup_by(|next, last| {
            let same = next.section == last.section;
            if same {
                last.reach.include(&next.reach);
            }
            same
        });
    }
    Some((space_a, space_b))
}

fn solid_part(side: &Side, section: [i32; 3], bounds: [i32; 6]) -> Space {
    let origin = side.units(section);
    Space { low: [0, 1, 2].map(|i| from_units(origin[i] + bounds[i])), high: [0, 1, 2].map(|i| from_units(origin[i] + bounds[i + 3])) }
}

/// Коробка, увиденная из другой системы.
fn seen_space(frame: &Frame, origin: [i32; 3], bounds: [i32; 6]) -> Space {
    let mut seen = Space { low: frame.at, high: frame.at };
    for i in 0..3 {
        for k in 0..3 {
            let turned = frame.axes.m[i][k] as i64;
            let one = round_shift(turned * (origin[k] + bounds[k]) as i64, ROT + UNIT_BITS - FRAC);
            let two = round_shift(turned * (origin[k] + bounds[k + 3]) as i64, ROT + UNIT_BITS - FRAC);
            seen.low[i] += one.min(two);
            seen.high[i] += one.max(two);
        }
    }
    seen
}

struct Search<'a> {
    blocks: &'a Blocks,
    limits: &'a Limits,
    known: &'a [Known],
}

/// Поверхность на прямой: её место в единицах формы и блок, которому она принадлежит.
#[derive(Clone, Copy)]
struct Surface {
    at: i32,
    owner: [i32; 3],
}

impl Surface {
    /// Касание угла `p` о неё. Грань и вид угла — в `kind`, `corner` — сам угол одним числом, см. [`line_of`].
    #[inline]
    fn touch(&self, p: &Point, kind: u16, corner: u64, onto: &Side, block_a: [i32; 3]) -> Touch {
        let (axis, up) = (kind as usize >> 2 & 3, kind >> 1 & 1 == 1);
        let at = from_units(self.at);
        let mut normal = [0; 3];
        normal[axis] = if up { ROT_ONE } else { -ROT_ONE };
        let mut point = *p;
        point[axis] = (p[axis] + at) >> 1;
        Touch {
            point,
            normal,
            gap: if up { p[axis] - at } else { at - p[axis] },
            name: name_of(kind, corner, 0),
            plane: self.at as i64 + onto.zero[axis] as i64 * UNITS as i64,
            kind,
            area: 0,
            film: 0,
            block_a,
            block_b: self.owner,
        }
    }
}

/// Что нашлось на прямой: поверхность, ничего поблизости или одна толща.
enum Way {
    Out(Surface),
    Far,
    Deep,
}

/// Прямая вдоль оси тела: клетка, через которую она идёт, и место внутри неё по двум другим осям.
struct Line {
    axis: usize,
    place: [i32; 3],
    u: i64,
    v: i64,
}

/// Нашлось ли это касание и в прошлый раз.
fn knows(known: &[Known], name: u64, plane: i64) -> bool {
    let from = known.partition_point(|k| k.0 < name);
    known[from..].iter().take_while(|k| k.0 == name).any(|k| k.1 == plane)
}

impl Search<'_> {
    #[inline]
    fn is_known(&self, name: u64, plane: i64) -> bool {
        knows(self.known, name, plane)
    }

    /// Углы одного тела о грани другого. `now` и `before` — первое в осях второго.
    #[allow(clippy::too_many_arguments)]
    fn corners(&self, from: &Side, onto: &Side, now: &Frame, before: &dyn Fn() -> Frame, space: &Space, sections: &[Near], swapped: bool, found: &mut Found) {
        let facing = Facing::new(now);
        let space = space.wider(self.limits.margin);
        for near in sections {
            let entry = &from.volume.entries()[near.section as usize];
            let Some(features) = &entry.features else {
                continue;
            };
            let origin = from.units(entry.at);
            // угол, который и в осях своего тела далеко от чужого, поворачивать незачем
            let [low, high] = near.reach.units_from(origin);
            for solid in 0..8 {
                let faces = &facing.faces[solid][..facing.count[solid]];
                if faces.is_empty() {
                    continue;
                }
                for corner in &features.corners[solid] {
                    let at = corner.at.map(i32::from);
                    if (0..3).any(|i| at[i] < low[i] || at[i] > high[i]) {
                        continue;
                    }
                    let local = [origin[0] + at[0], origin[1] + at[1], origin[2] + at[2]];
                    let p = now.point_units(local);
                    if !space.meets(&p, &p) {
                        continue;
                    }
                    *found.looked += faces.len() as u64;
                    let inward = now.axes.apply_units(inset(solid));
                    let own = [p[0] + inward[0], p[1] + inward[1], p[2] + inward[2]];
                    // из глубоких касаний угла верно одно: то, чью грань он пересёк последней
                    let mut deepest: Option<(i64, i64, Touch)> = None;
                    let (refused, known, mut deep) = (found.refused.len(), found.out.len(), false);
                    for &face in faces {
                        let (axis, up) = (face as usize >> 1, face & 1 == 1);
                        let surface = match self.surface(onto, own, axis, up, p[axis]) {
                            Way::Out(surface) => surface,
                            far => {
                                deep |= matches!(far, Way::Deep);
                                continue;
                            }
                        };
                        let at = from_units(surface.at);
                        let kind = (solid as u16) << 4 | (face as u16) << 1 | swapped as u16;
                        let touch = surface.touch(&p, kind, line_of(from, local, [0, 1, 2]), onto, block_of(entry.at, corner.cell));
                        let Touch { gap, name, plane, .. } = touch;
                        // внутри ли угол, решает точка, сдвинутая внутрь тела; был ли он снаружи — она же
                        if gap >= -SKIN || if up { own[axis] >= at } else { own[axis] <= at } {
                            found.out.push(touch);
                            continue;
                        }
                        let before = before();
                        let was = before.point_units(local)[axis];
                        let gap_before = if up { was - at } else { at - was };
                        if !self.inside(onto, own) {
                            continue; // угол глубже грани, но самого тела там нет
                        }
                        let skin = before.axes.apply_units(inset(solid))[axis];
                        let out_before = gap_before + if up { skin } else { -skin };
                        // доля шага, прошедшая до пересечения грани; давно вдавленные — раньше всех
                        let (part, whole) = if gap_before >= -SKIN || out_before >= 0 {
                            ((gap_before + SKIN).max(0), (gap_before - gap).max(1))
                        } else if self.is_known(name, plane) {
                            (-1, 1)
                        } else {
                            found.refused.push(touch);
                            continue;
                        };
                        let later = match &deepest {
                            Some((p, w, best)) => {
                                let (new, old) = (part as i128 * *w as i128, *p as i128 * whole as i128);
                                new > old || new == old && gap > best.gap
                            }
                            None => true,
                        };
                        if later {
                            deepest = Some((part, whole, touch));
                        }
                    }
                    if deepest.is_none() && found.out.len() == known {
                        if self.limits.fresh {
                            deepest = found.refused[refused..].iter().max_by_key(|t| t.gap).map(|t| (0, 1, *t));
                        }
                        *found.buried |= deep && found.refused.len() == refused;
                    }
                    if let Some((_, _, touch)) = deepest {
                        found.out.push(touch);
                        found.refused.truncate(refused); // этот угол объяснён
                    }
                }
            }
        }
    }

    /// Липкие грани одного тела, прижатые к граням другого. Каждая заплата даёт одно касание в середине того, чем прижата.
    ///
    /// Если липкие оба, площадь считается один раз: вторым проходом, где липкие грани — у первого тела.
    #[allow(clippy::too_many_arguments)]
    fn pads(&self, from: &Side, onto: &Side, now: &Frame, space: &Space, sections: &[Near], swapped: bool, found: &mut Found) {
        if sections.iter().all(|near| from.volume.entries()[near.section as usize].features.as_ref().is_none_or(|f| f.pads.is_empty())) {
            return;
        }
        let space = space.wider(FILM + TEAR);
        let meets = [0, 1, 2, 3, 4, 5].map(|face| met_by(now, face));
        for near in sections {
            let entry = &from.volume.entries()[near.section as usize];
            let Some(features) = &entry.features else {
                continue;
            };
            let origin = from.units(entry.at);
            for patch in features.pads.chunk_by(|a, b| (a.face, a.patch) == (b.face, b.patch)) {
                let Some((axis, up)) = meets[patch[0].face as usize] else {
                    continue;
                };
                let kind = 2 << 12 | (patch[0].face as u16) << 4 | (axis as u16) << 2 | (up as u16) << 1 | swapped as u16;
                let place = entry.at.map(|c| c as i64 as u64);
                let name = name_of(kind, mix(mix(mix(place[0]) ^ place[1]) ^ place[2]), patch[0].patch as u64);
                let reach = if self.is_known(name, 0) { TEAR } else { GRASP };
                // середина и зазор — средние по площади; счёт ведётся от первой прижатой точки
                let mut first: Option<(Point, [i32; 3], [i32; 3])> = None;
                let (mut area, mut sum, mut gaps, mut films) = (0i64, [0i64; 3], 0i64, 0i64);
                for pad in patch {
                    let p = now.point_units([0, 1, 2].map(|i| origin[i] + pad.at[i] as i32));
                    if !space.meets(&p, &p) {
                        continue;
                    }
                    let Way::Out(surface) = self.surface(onto, p, axis, up, p[axis]) else {
                        continue;
                    };
                    let at = from_units(surface.at);
                    let gap = if up { p[axis] - at } else { at - p[axis] };
                    let film = pad.film();
                    if gap > film + reach || gap < -SKIN || swapped && onto.volume.is_sticky(surface.owner) {
                        continue;
                    }
                    let (start, _, _) = *first.get_or_insert((p, block_of(entry.at, pad.cell), surface.owner));
                    area += pad.area as i64;
                    gaps += gap * pad.area as i64;
                    films += film * pad.area as i64;
                    for i in 0..3 {
                        sum[i] += (p[i] - start[i]) * pad.area as i64;
                    }
                }
                let Some((start, block_a, block_b)) = first else {
                    continue;
                };
                let gap = round_div(gaps, area);
                let mut normal = [0; 3];
                normal[axis] = if up { ROT_ONE } else { -ROT_ONE };
                let mut point = [0, 1, 2].map(|i| start[i] + round_div(sum[i], area));
                point[axis] -= if up { gap >> 1 } else { -(gap >> 1) };
                found.out.push(Touch { point, normal, gap, name, plane: 0, kind, area: area as u32, film: round_div(films, area), block_a, block_b });
            }
        }
    }

    /// Ближайшая к точке поверхность тела на прямой вдоль `axis`, смотрящая в сторону роста (`up`) или убывания этой оси.
    /// `over` задаёт прямую, `at` — место точки на ней. Изнутри тела ищется выход, снаружи — вход; блоки вплотную — одно тело.
    fn surface(&self, onto: &Side, over: Point, axis: usize, up: bool, at: i64) -> Way {
        let line = Line::new(onto, over, axis);
        let spot = (at >> UNIT_SHIFT) as i32;
        let mut cell = spot >> UNIT_BITS;
        let mut column = self.column(onto, &line, cell);
        let mut from = spot & (UNITS - 1);
        let inside = taken(&column, from);
        let limit = (if inside { self.limits.depth } else { self.limits.margin } >> UNIT_SHIFT) as i32;
        let climb = up == inside;
        let found = loop {
            if inside {
                column = [!column[0], !column[1], !column[2], !column[3]];
            }
            let hit = if climb { first_from(&column, from) } else { last_until(&column, from) };
            if hit >= 0 {
                break cell * UNITS + hit;
            }
            let (next, start) = if climb { (cell + 1, 0) } else { (cell - 1, UNITS - 1) };
            if (next * UNITS + start - spot).abs() > limit + 1 {
                return if inside { Way::Deep } else { Way::Far };
            }
            cell = next;
            from = start;
            column = self.column(onto, &line, cell);
        };
        let edge = if climb { found } else { found + 1 };
        let gap = if up { at - from_units(edge) } else { from_units(edge) - at };
        if gap > self.limits.margin {
            return Way::Far;
        }
        if gap < -self.limits.depth {
            return Way::Deep;
        }
        Way::Out(Surface { at: edge, owner: self.owner(onto, &line, if up { edge - 1 } else { edge }) })
    }

    /// Занятые места прямой внутри одной её клетки.
    fn column(&self, onto: &Side, line: &Line, cell: i32) -> Column {
        let at = line.at(onto, cell);
        let (shape, large) = shape_at(onto.volume, at, self.blocks);
        if shape == CUBE {
            return [u64::MAX; 4];
        }
        let mut column = [0; 4];
        if shape != EMPTY {
            self.blocks.shape(shape).fill(line.axis, line.u, line.v, 0, &mut column);
        }
        if large {
            for i in 0..27 {
                if let Some(part) = self.large_part(onto, line, at, i) {
                    for w in 0..4 {
                        column[w] |= part.1[w];
                    }
                }
            }
        }
        column
    }

    /// Часть прямой в клетке `at`, занятая высокой формой соседа `i` (0..27).
    fn large_part(&self, onto: &Side, line: &Line, at: [i32; 3], i: i32) -> Option<([i32; 3], Column)> {
        let step = [i % 3 - 1, i / 9 - 1, i / 3 % 3 - 1];
        if step == [0; 3] {
            return None;
        }
        let near = [at[0] + step[0], at[1] + step[1], at[2] + step[2]];
        let shape = self.blocks.shape(shape_at(onto.volume, near, self.blocks).0);
        if !shape.large {
            return None;
        }
        let (u, v) = others(line.axis);
        let mut column = [0; 4];
        shape.fill(line.axis, line.u - from_block(step[u]), line.v - from_block(step[v]), step[line.axis] * UNITS, &mut column);
        Some((near, column))
    }

    /// Блок, которому принадлежит место `spot` на прямой.
    fn owner(&self, onto: &Side, line: &Line, spot: i32) -> [i32; 3] {
        let at = line.at(onto, spot >> UNIT_BITS);
        let inner = spot & (UNITS - 1);
        let (shape, large) = shape_at(onto.volume, at, self.blocks);
        if large && shape != CUBE {
            let mut column = [0; 4];
            self.blocks.shape(shape).fill(line.axis, line.u, line.v, 0, &mut column);
            if !taken(&column, inner) {
                for i in 0..27 {
                    if let Some((near, part)) = self.large_part(onto, line, at, i) {
                        if taken(&part, inner) {
                            return near;
                        }
                    }
                }
            }
        }
        at
    }

    /// Рёбра первого тела о рёбра второго.
    #[allow(clippy::too_many_arguments)]
    fn edges(&self, a: &Side, b: &Side, place: &Relative, back: &Frame, space: &Space, sections: &[Near], found: &mut Found) {
        let bodies = Bodies { a, b, place, back };
        let mut partners = Partners::default();
        let space = space.wider(self.limits.margin + BESIDE);
        for near in sections {
            let entry = &a.volume.entries()[near.section as usize];
            let Some(features) = &entry.features else {
                continue;
            };
            let origin = a.units(entry.at);
            // и ребро, которое в осях своего тела далеко от чужого, поворачивать незачем; `reach` уже шире чужого на зазор
            let [low, high] = near.reach.wider((self.limits.depth - self.limits.margin).max(0)).units_from(origin);
            for kind in 0..12 {
                let axis = kind >> 2;
                let along = [place.now.axes.m[0][axis] as i64, place.now.axes.m[1][axis] as i64, place.now.axes.m[2][axis] as i64];
                for edge in &features.edges[kind] {
                    let at = edge.at.map(i32::from);
                    let mut end = at;
                    end[axis] += edge.length as i32;
                    if (0..3).any(|i| end[i] < low[i] || at[i] > high[i]) {
                        continue;
                    }
                    let local = [origin[0] + at[0], origin[1] + at[1], origin[2] + at[2]];
                    let start = place.now.point_units(local);
                    let mut low = [0i64; 3];
                    let mut high = [0i64; 3];
                    for i in 0..3 {
                        let reach = round_shift(along[i] * edge.length as i64, ROT + UNIT_BITS - FRAC);
                        low[i] = start[i] + reach.min(0);
                        high[i] = start[i] + reach.max(0);
                    }
                    if !space.meets(&low, &high) {
                        continue;
                    }
                    partners.meet(&place.now, axis);
                    if partners.count[kind] == 0 {
                        break;
                    }
                    let inward = partners.inward[kind];
                    let mine = Mine {
                        kind,
                        local,
                        start,
                        own: [start[0] + inward[0], start[1] + inward[1], start[2] + inward[2]],
                        along,
                        length: from_units(edge.length as i32),
                        block: block_of(entry.at, edge.cell),
                    };
                    let near = Space { low, high }.wider(self.limits.margin + BESIDE);
                    *found.looked += EDGE;
                    self.edges_near(&bodies, &partners, &mine, &near, found);
                }
            }
        }
    }

    /// Рёбра второго тела вокруг одного ребра первого.
    fn edges_near(&self, bodies: &Bodies, partners: &Partners, mine: &Mine, near: &Space, found: &mut Found) {
        let b = bodies.b;
        // ребро лежит на границе своей клетки, поэтому клетка перед целой координатой — тоже своя
        let wider = b.volume.has_large() as i32; // высокие формы держат рёбра вне своей клетки
        let from = [0, 1, 2].map(|i| block(near.low[i] - 1) + b.zero[i] - wider);
        let to = [0, 1, 2].map(|i| block(near.high[i]) + b.zero[i] + wider);
        for sy in from[1] >> 4..=to[1] >> 4 {
            for sz in from[2] >> 4..=to[2] >> 4 {
                for sx in from[0] >> 4..=to[0] >> 4 {
                    let Some(index) = b.volume.find([sx, sy, sz]) else {
                        continue;
                    };
                    let entry = &b.volume.entries()[index];
                    let Some(features) = &entry.features else {
                        continue;
                    };
                    let origin = b.units(entry.at);
                    let spare = if entry.section.large.is_empty() { wider } else { 0 };
                    let [x, y, z] = [sx, sy, sz].map(|c| c * 16);
                    let [x, y, z] = [(0, x), (1, y), (2, z)].map(|(i, c)| ((from[i] + spare - c).max(0), (to[i] - spare - c).min(15)));
                    if x.0 > x.1 {
                        continue;
                    }
                    if features.longest <= SHORT {
                        // рёбер мало: просмотреть их все быстрее, чем искать по клеткам
                        for i in 0..partners.count[mine.kind] {
                            let partner = &partners.list[partners.of[mine.kind][i] as usize];
                            for kind in (0..4).filter(|kind| partner.kinds >> kind & 1 == 1).map(|kind| partner.axis * 4 + kind) {
                                for edge in &features.edges[kind] {
                                    let [cx, cy, cz] = [edge.cell & 15, edge.cell >> 8, edge.cell >> 4 & 15].map(i32::from);
                                    if cx >= x.0 && cx <= x.1 && cy >= y.0 && cy <= y.1 && cz >= z.0 && cz <= z.1 {
                                        self.edge_pair(bodies, partner, mine, &Theirs::new(entry.at, origin, kind, edge), found);
                                    }
                                }
                            }
                        }
                        continue;
                    }
                    let mask = (((1u32 << (x.1 - x.0 + 1)) - 1) << x.0) as u16;
                    for row_y in y.0..=y.1 {
                        for row_z in z.0..=z.1 {
                            let row = (row_y << 4 | row_z) as usize;
                            if features.edge_any[row] & mask == 0 {
                                continue;
                            }
                            for i in 0..partners.count[mine.kind] {
                                let partner = &partners.list[partners.of[mine.kind][i] as usize];
                                for kind_b in 0..4 {
                                    let kind = partner.axis * 4 + kind_b;
                                    let mut bits = if partner.kinds >> kind_b & 1 == 1 { features.edge_cells[kind][row] & mask } else { 0 };
                                    while bits != 0 {
                                        let number = (row << 4) as u16 | bits.trailing_zeros() as u16;
                                        bits &= bits - 1;
                                        let list = &features.edges[kind];
                                        for edge in list[first_of(list, number)..].iter().take_while(|e| e.cell == number) {
                                            self.edge_pair(bodies, partner, mine, &Theirs::new(entry.at, origin, kind, edge), found);
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    fn edge_pair(&self, bodies: &Bodies, partner: &Partner, mine: &Mine, theirs: &Theirs, found: &mut Found) {
        let (u, v) = others(partner.axis);
        let other = [from_units(theirs.local[0]), from_units(theirs.local[1]), from_units(theirs.local[2])];
        let Some(crossing) = self.limits.crossing(partner, mine, &other, theirs.kind & 3, theirs.length) else {
            return;
        };
        let axis = mine.kind >> 2;
        let lines = [line_of(bodies.a, mine.local, [(axis + 1) % 3, (axis + 2) % 3, 3]), line_of(bodies.b, theirs.local, [u, v, 3])];
        let touch = crossing.touch(partner, mine, theirs.kind, lines, theirs.block);
        let (Crossing { gap, s, t, shift, skin }, name) = (crossing, touch.name);
        if gap >= -SKIN || gap >= -hidden(partner, mine, skin) {
            found.out.push(touch);
            return;
        }
        // Пересечение доказывает точка, которая заведомо внутри одного тела и нашлась внутри другого. Если такой нет, рёбра
        // разошлись по разные стороны тонкой детали.
        let in_a = [mine.own[0] + shift[0], mine.own[1] + shift[1], mine.own[2] + shift[2]];
        let mut in_b = other;
        in_b[u] += skin[0];
        in_b[v] += skin[1];
        in_b[partner.axis] += t;
        if self.inside(bodies.b, in_a) || self.inside(bodies.a, bodies.back.point(in_b)) {
            if self.is_known(name, 0) || self.was_apart(bodies.place, partner, mine, &other, s, t, hidden(partner, mine, skin)) {
                found.out.push(touch);
                return;
            }
            // Скрестились самым кончиком, ближе кожи, а дальше ребра и нет: тела задели друг друга вскользь, и выталкивать их некуда.
            let past = |s: i64| bodies.back.point([0, 1, 2].map(|i| mine.own[i] + round_shift(s * mine.along[i], ROT)));
            let beyond = |t: i64| [0, 1, 2].map(|i| if i == partner.axis { other[i] + t } else { in_b[i] });
            let ends = [(s, bodies.a, past(-SKIN)), (mine.length - s, bodies.a, past(mine.length + SKIN)), (t, bodies.b, beyond(-SKIN)), (theirs.length - t, bodies.b, beyond(theirs.length + SKIN))];
            if !ends.iter().any(|(left, body, beyond)| *left < SKIN && !self.inside(body, *beyond)) {
                found.refused.push(touch);
            }
        }
    }

    /// Расходились ли рёбра при прошлом поиске: были ли они не глубже, чем `hidden`. Смотрим двумя способами, хватит любого: по
    /// расстоянию между прошлыми прямыми и по тем же точкам вдоль нынешней нормали (прошлые прямые могли быть параллельны).
    #[allow(clippy::too_many_arguments)]
    fn was_apart(&self, place: &Relative, partner: &Partner, mine: &Mine, other: &Point, s: i64, t: i64, hidden: i64) -> bool {
        let (u, v) = others(partner.axis);
        let axes = &place.before.axes.m;
        let start = place.before.point_units(mine.local);
        let axis = mine.kind >> 2;
        let along = [axes[0][axis] as i64, axes[1][axis] as i64, axes[2][axis] as i64];
        let mut gap = 0i128;
        for i in 0..3 {
            let on_b = other[i] + if i == partner.axis { t } else { 0 };
            let on_a = start[i] + round_shift(s * along[i], ROT);
            gap += partner.normal[i] as i128 * (on_a - on_b) as i128;
        }
        if round_shift_wide(gap, ROT) >= -hidden {
            return true;
        }
        match Flat::new(along[u], along[v]) {
            Some(flat) => {
                let normal = flat.normal(partner.sign);
                let same = normal[0] * partner.normal[u] as i64 + normal[1] * partner.normal[v] as i64 > 0;
                same && gap_along(normal, start[u] - other[u], start[v] - other[v]) >= -hidden
            }
            None => false,
        }
    }

    /// Внутри ли точка тела.
    fn inside(&self, b: &Side, p: Point) -> bool {
        let line = Line::new(b, p, 1);
        let spot = (p[1] >> UNIT_SHIFT) as i32;
        taken(&self.column(b, &line, spot >> UNIT_BITS), spot & (UNITS - 1))
    }
}

/// Место, где скрещиваются два ребра.
#[derive(Clone, Copy)]
struct Crossing {
    gap: i64,
    /// Сколько до него от начала первого ребра и от начала второго.
    s: i64,
    t: i64,
    /// От начала первого ребра, в осях второго тела.
    shift: Point,
    /// Насколько второе ребро сдвинуто внутрь по двум другим осям.
    skin: [i64; 2],
}

impl Limits {
    /// Где скрещиваются рёбра. `None` — мимо или слишком далеко друг от друга. `other` — начало второго, `kind` — на какие стороны от него
    /// лежит тело.
    #[inline]
    fn crossing(&self, partner: &Partner, mine: &Mine, other: &Point, kind: usize, length: i64) -> Option<Crossing> {
        let (u, v) = others(partner.axis);
        // зазор — по настоящим рёбрам
        let gap = partner.gap(mine.start[u] - other[u], mine.start[v] - other[v]);
        if gap > self.margin || gap < -self.depth {
            return None;
        }
        // скрещиваются ли они — по рёбрам, сдвинутым внутрь на кожу
        let skin = [if kind & 1 == 1 { SKIN } else { -SKIN }, if kind >> 1 == 1 { SKIN } else { -SKIN }];
        let s = partner.flat.foot(mine.own[u] - other[u] - skin[0], mine.own[v] - other[v] - skin[1]);
        if s < 0 || s >= mine.length {
            return None;
        }
        let shift = [0, 1, 2].map(|i| round_shift(s * mine.along[i], ROT));
        let t = mine.own[partner.axis] + shift[partner.axis] - other[partner.axis];
        (t >= 0 && t < length).then_some(Crossing { gap, s, t, shift, skin })
    }
}

impl Crossing {
    /// `lines` — обе прямые, каждая одним числом, см. [`line_of`]; `theirs` — вид второго ребра.
    #[inline]
    fn touch(&self, partner: &Partner, mine: &Mine, theirs: usize, lines: [u64; 2], block_b: [i32; 3]) -> Touch {
        let kind = 1 << 12 | (mine.kind as u16) << 8 | (theirs as u16) << 1 | partner.sign as u16;
        let half = self.gap >> 1;
        let point = [0, 1, 2].map(|i| mine.start[i] + self.shift[i] - round_shift(half * partner.normal[i] as i64, ROT));
        Touch { point, normal: partner.normal, gap: self.gap, name: name_of(kind, lines[0], lines[1]), plane: 0, kind, area: 0, film: 0, block_a: mine.block, block_b }
    }
}

/// До какой глубины скрещённые рёбра ещё не считаются вошедшими друг в друга: точка одного, сдвинутая внутрь на кожу, до тела другого
/// не достаёт. Ровно скрещённым хватает самой кожи, повёрнутым наискось нужно до полутора. `skin` — сдвиг второго ребра.
fn hidden(partner: &Partner, mine: &Mine, skin: [i64; 2]) -> i64 {
    let (u, v) = others(partner.axis);
    let n = partner.normal.map(|c| c as i64);
    let own: i64 = (0..3).map(|i| round_shift((mine.own[i] - mine.start[i]) * n[i], ROT)).sum();
    let theirs = -round_shift(skin[0] * n[u], ROT) - round_shift(skin[1] * n[v], ROT);
    // у каждого из двух клиньев своя, более крутая грань; считается тот, что положе
    let steep = |sum: i64| (sum + isqrt((2 * SKIN * SKIN - sum * sum).max(0) as u64) as i64) / 2;
    let least = steep(own).min(steep(theirs)).max(SKIN / 2);
    (own + theirs - SKIN * SKIN / least).max(SKIN)
}

impl Line {
    fn new(onto: &Side, over: Point, axis: usize) -> Line {
        let (u, v) = others(axis);
        let mut place = [0i32; 3];
        place[u] = block(over[u]) + onto.zero[u];
        place[v] = block(over[v]) + onto.zero[v];
        Line { axis, place, u: fraction(over[u]) as i64, v: fraction(over[v]) as i64 }
    }

    #[inline]
    fn at(&self, onto: &Side, cell: i32) -> [i32; 3] {
        let mut at = self.place;
        at[self.axis] = cell + onto.zero[self.axis];
        at
    }
}

/// Форма в клетке и есть ли рядом формы, выходящие за свою клетку.
#[inline]
fn shape_at(volume: &Volume, at: [i32; 3], blocks: &Blocks) -> (u16, bool) {
    match volume.find([at[0] >> 4, at[1] >> 4, at[2] >> 4]) {
        Some(index) => {
            let entry = &volume.entries()[index];
            (entry.section.shape(cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize), blocks), entry.large_near > 0)
        }
        None => (EMPTY, volume.has_large()),
    }
}

#[inline]
fn taken(column: &Column, at: i32) -> bool {
    column[at as usize >> 6] >> (at & 63) & 1 == 1
}

/// Первое отмеченное место не раньше `from`; -1, если нет.
fn first_from(column: &Column, from: i32) -> i32 {
    let mut word = from as usize >> 6;
    let mut bits = column[word] >> (from & 63) << (from & 63);
    loop {
        if bits != 0 {
            return (word as i32) << 6 | bits.trailing_zeros() as i32;
        }
        word += 1;
        if word == 4 {
            return -1;
        }
        bits = column[word];
    }
}

/// Последнее отмеченное место не позже `until`; -1, если нет.
fn last_until(column: &Column, until: i32) -> i32 {
    let mut word = until as usize >> 6;
    let mut bits = column[word] << (63 - (until & 63)) >> (63 - (until & 63));
    loop {
        if bits != 0 {
            return (word as i32) << 6 | (63 - bits.leading_zeros() as i32);
        }
        if word == 0 {
            return -1;
        }
        word -= 1;
        bits = column[word];
    }
}

/// Какой гранью второе тело встречает грань первого, если та легла на неё плашмя: ось и «смотрит в сторону роста».
fn met_by(now: &Frame, face: usize) -> Option<(usize, bool)> {
    let outward = [0, 1, 2].map(|i| if face & 1 == 1 { now.axes.m[i][face >> 1] } else { -now.axes.m[i][face >> 1] } as i64);
    let axis = (0..3).max_by_key(|&i| outward[i].abs())?;
    let (u, v) = others(axis);
    let flat = outward[u] * outward[u] + outward[v] * outward[v] <= SLANT * SLANT;
    flat.then_some((axis, outward[axis] < 0))
}

/// Какие грани способен встретить угол каждого вида.
struct Facing {
    /// Ось * 2, плюс 1, если грань смотрит в сторону роста.
    faces: [[u8; 6]; 8],
    count: [usize; 8],
}

/// Виды углов, от которых тело лежит в сторону роста оси: по биту на вид.
const TOWARD: [u8; 3] = [0b1010_1010, 0b1100_1100, 0b1111_0000];

impl Facing {
    fn new(now: &Frame) -> Facing {
        Facing::within(now, TURNED)
    }

    /// `turned` — насколько угол вправе отвернуться от грани, синус.
    fn within(now: &Frame, turned: i64) -> Facing {
        let mut facing = Facing { faces: [[0; 6]; 8], count: [0; 8] };
        for (face, mut kinds) in solids(now, turned).into_iter().enumerate() {
            while kinds != 0 {
                let solid = kinds.trailing_zeros() as usize;
                kinds &= kinds - 1;
                facing.faces[solid][facing.count[solid]] = face as u8;
                facing.count[solid] += 1;
            }
        }
        facing
    }
}

/// То же с другой стороны: углы каких видов способна встретить каждая грань.
#[inline]
fn solids(now: &Frame, turned: i64) -> [u8; 6] {
    [0, 1, 2, 3, 4, 5].map(|face| {
        let (axis, up) = (face >> 1, face & 1 == 1);
        let mut kinds = u8::MAX;
        for i in 0..3 {
            // внутрь грани, вдоль оси `i` тела с углом
            let into = if up { -now.axes.m[axis][i] } else { now.axes.m[axis][i] } as i64;
            let (toward, away) = (-into >= -turned, into >= -turned);
            kinds &= if toward { TOWARD[i] } else { 0 } | if away { !TOWARD[i] } else { 0 };
        }
        kinds
    })
}

/// Внутрь тела от угла вида `solid`, на толщину кожи.
#[inline]
fn inset(solid: usize) -> [i32; 3] {
    [0, 1, 2].map(|i| if solid >> i & 1 == 1 { SKIN_UNITS } else { -SKIN_UNITS })
}

/// То же от ребра: `kind` — ось и на какие стороны от него лежит тело.
#[inline]
fn inward(kind: usize) -> [i32; 3] {
    let (u, v) = others(kind >> 2);
    let mut skin = [0i32; 3];
    skin[u] = if kind & 1 == 1 { SKIN_UNITS } else { -SKIN_UNITS };
    skin[v] = if kind >> 1 & 1 == 1 { SKIN_UNITS } else { -SKIN_UNITS };
    skin
}

/// Направление ребра `a` в плоскости поперёк ребра `b`: единичный вектор (доли 2⁻³⁰) и величина, обратная его исходной длине
/// — синусу угла между рёбрами.
#[derive(Clone, Copy, Default)]
struct Flat {
    u: i64,
    v: i64,
    inverse: i64,
}

impl Flat {
    fn new(u: i64, v: i64) -> Option<Flat> {
        let square = (u * u + v * v) as u64;
        if square < (PARALLEL * PARALLEL) as u64 {
            return None;
        }
        // корень берём от числа, растянутого на все 64 бита: у почти параллельных рёбер направление так же точно
        let stretch = square.leading_zeros() / 2;
        let length = isqrt(square << (2 * stretch)) as i64;
        Some(Flat { u: round_div(u << (ROT + stretch), length), v: round_div(v << (ROT + stretch), length), inverse: ((1i64 << 62) / length) << stretch >> 2 })
    }

    #[inline]
    fn normal(&self, sign: bool) -> [i64; 2] {
        if sign {
            [-self.v, self.u]
        } else {
            [self.v, -self.u]
        }
    }

    /// Где на ребре `a` ближайшее к точке место, считая от его начала. `du`, `dv` — от точки до начала ребра.
    #[inline]
    fn foot(&self, du: i64, dv: i64) -> i64 {
        let flat = round_shift_wide(self.u as i128 * du as i128 + self.v as i128 * dv as i128, ROT);
        (-flat as i128 * self.inverse as i128 >> ROT) as i64
    }
}

#[inline]
fn gap_along(normal: [i64; 2], du: i64, dv: i64) -> i64 {
    round_shift_wide(normal[0] as i128 * du as i128 + normal[1] as i128 * dv as i128, ROT)
}

/// Направление ребра первого тела вместе с осью второго: одна общая нормаль.
#[derive(Clone, Copy, Default)]
struct Partner {
    axis: usize,
    /// Какие виды рёбер второго тела смотрят на неё.
    kinds: u8,
    sign: bool,
    flat: Flat,
    normal: [i32; 3],
}

impl Partner {
    #[inline]
    fn gap(&self, du: i64, dv: i64) -> i64 {
        gap_along(self.flat.normal(self.sign), du, dv)
    }

    /// Куда смотрит ребро первого тела вдоль его оси `mine`, если глядеть вдоль оси `axis` второго.
    #[inline]
    fn flat(now: &Frame, mine: usize, axis: usize) -> Option<Flat> {
        let (u, v) = others(axis);
        Flat::new(now.axes.m[u][mine] as i64, now.axes.m[v][mine] as i64)
    }

    /// Вместе с видами рёбер первого тела, которые смотрят на вторые. `None` — таких нет.
    #[inline]
    fn new(now: &Frame, mine: usize, axis: usize, sign: bool, flat: Flat) -> Option<(Partner, u8)> {
        let m = &now.axes.m;
        let ((u, v), (ua, va)) = (others(axis), others(mine));
        let n = flat.normal(sign);
        let mut normal = [0i32; 3];
        normal[u] = n[0] as i32;
        normal[v] = n[1] as i32;
        // внутрь второго тела, в осях первого
        let into = |i: usize| -round_shift(m[u][i] as i64 * n[0] + m[v][i] as i64 * n[1], ROT);
        let (theirs, mine) = (wedge(n[0], n[1], TURNED), wedge(into(ua), into(va), TURNED));
        (theirs != 0 && mine != 0).then_some((Partner { axis, kinds: theirs, sign, flat, normal }, mine))
    }
}

/// С чем способно скреститься ребро каждого из 12 видов. Считается по осям и только для тех, чьё ребро оказалось рядом.
#[derive(Default)]
struct Partners {
    list: [Partner; 18],
    of: [[u8; 6]; 12],
    count: [usize; 12],
    inward: [Point; 12],
    ready: [bool; 3],
    next: usize,
}

impl Partners {
    /// Готовит рёбра первого тела вдоль его оси `axis_a`.
    #[inline]
    fn meet(&mut self, now: &Frame, axis_a: usize) {
        if !self.ready[axis_a] {
            self.prepare(now, axis_a);
        }
    }

    fn prepare(&mut self, now: &Frame, axis_a: usize) {
        self.ready[axis_a] = true;
        for kind in axis_a * 4..axis_a * 4 + 4 {
            self.inward[kind] = now.axes.apply_units(inward(kind));
        }
        for axis in 0..3 {
            let Some(flat) = Partner::flat(now, axis_a, axis) else {
                continue;
            };
            for sign in [false, true] {
                let Some((partner, mine)) = Partner::new(now, axis_a, axis, sign, flat) else {
                    continue;
                };
                self.list[self.next] = partner;
                for kind in 0..4 {
                    if mine >> kind & 1 == 1 {
                        let index = axis_a * 4 + kind;
                        self.of[index][self.count[index]] = self.next as u8;
                        self.count[index] += 1;
                    }
                }
                self.next += 1;
            }
        }
    }
}

/// Оба тела: второе — в осях первого через `back`.
struct Bodies<'a> {
    a: &'a Side<'a>,
    b: &'a Side<'a>,
    place: &'a Relative,
    back: &'a Frame,
}

/// Ребро первого тела в осях второго.
struct Mine {
    kind: usize,
    local: [i32; 3],
    start: Point,
    /// Начало, сдвинутое внутрь на кожу.
    own: Point,
    along: Point,
    length: i64,
    block: [i32; 3],
}

/// Ребро второго тела.
struct Theirs {
    kind: usize,
    local: [i32; 3],
    length: i64,
    block: [i32; 3],
}

impl Theirs {
    /// `origin` — угол секции `section` в единицах формы.
    #[inline]
    fn new(section: [i32; 3], origin: [i32; 3], kind: usize, edge: &EdgeAt) -> Theirs {
        Theirs { kind, local: [0, 1, 2].map(|i| origin[i] + edge.at[i] as i32), length: from_units(edge.length as i32), block: block_of(section, edge.cell) }
    }
}

/// Какие виды рёбер смотрят в сторону `(u, v)`: направление не отвёрнуто ни от одной из двух граней ребра больше чем на `turned`.
#[inline]
fn wedge(u: i64, v: i64, turned: i64) -> u8 {
    let mut kinds = 0;
    for kind in 0..4 {
        let out_u = if kind & 1 == 1 { -u } else { u };
        let out_v = if kind >> 1 == 1 { -v } else { v };
        if out_u >= -turned && out_v >= -turned {
            kinds |= 1 << kind;
        }
    }
    kinds
}

#[inline]
fn block_of(section: [i32; 3], number: u16) -> [i32; 3] {
    [section[0] * 16 + (number & 15) as i32, section[1] * 16 + (number >> 8) as i32, section[2] * 16 + (number >> 4 & 15) as i32]
}

/// Первое место клетки в списке рёбер.
fn first_of(list: &[EdgeAt], number: u16) -> usize {
    let (mut low, mut high) = (0, list.len());
    while low < high {
        let middle = (low + high) / 2;
        if list[middle].cell < number {
            low = middle + 1;
        } else {
            high = middle;
        }
    }
    low
}

/// Угол или прямая тела одним числом: координаты по названным осям (3 — не участвует), от нуля самого тела.
fn line_of(side: &Side, local: [i32; 3], axes: [usize; 3]) -> u64 {
    let mut h = 0u64;
    for axis in axes {
        if axis < 3 {
            h = mix(h ^ (local[axis] as i64 + side.zero[axis] as i64 * UNITS as i64) as u64);
        }
    }
    h
}

/// Имя касания: 64 бита. Совпадение имён разных касаний лишь на шаг спутает их силы.
fn name_of(kind: u16, a: u64, b: u64) -> u64 {
    mix(mix((kind as u64).wrapping_add(0x9E37_79B9_7F4A_7C15) ^ a).wrapping_add(b))
}

#[inline]
fn mix(mut h: u64) -> u64 {
    h ^= h >> 32;
    h = h.wrapping_add(0x9E37_79B9_7F4A_7C15).wrapping_mul(0xD6E8_FEB8_6659_FD93);
    h ^ h >> 32
}

#[cfg(test)]
mod tests;
