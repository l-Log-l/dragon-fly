//! Вода внутри тела: пробоины, захлёстнутый трюм, крен от переливающейся воды.
//!
//! Корпус вытесняет воду всеми своими отсеками, а натёкшая внутрь вода просто весит. Уровень в отсеке следует из её объёма, а
//! течёт она через проёмы по закону Торричелли. Уровни сравнялись — отсек с дырой остаётся отсеком: воду из него можно вычерпать, и
//! море нальёт её снова. Отсеком он быть перестаёт, когда проёмов у него столько, что держать воду нечему: под водой — как только
//! уровни сравнялись, а сухой — сразу. Иначе от дома, разбитого до одного блока, осталась бы висеть его комната.

use crate::body::Body;
use crate::group::Ground;
use crate::math::{blocks, columns, fine, turned};
use crate::medium::{row, Media, Place, Sea};
use crate::skin::{axes, leading, quartered, wet_part, Post, Skin, FEW};
use kernel::hull::{Hull, Room};
use solver::small::{dot3, V3, V6};

/// Через дыру с острыми краями проходит столько от того, что дала бы гладкая труба.
const HOLE: f32 = 0.6;
/// Ближе этого уровни считаются равными, блоков.
const EVEN: f32 = 0.02;
/// Проёмов больше такой доли поперечника отсека — и это уже открытое море: разницу уровней оно сгладит за секунду.
const OPEN: f32 = 0.5;

/// Вода в отсеке.
#[derive(Clone, Copy, Default, Debug, PartialEq)]
pub struct Hold {
    /// Вид жидкости; 0 — сухо.
    pub kind: u8,
    /// Блоков воды.
    pub water: f32,
    /// Поверхность над центром масс.
    pub(crate) level: f32,
}

/// Вся вода внутри тела.
#[derive(Default)]
pub(crate) struct Cargo {
    /// По отсекам корпуса.
    pub holds: Vec<Hold>,
    pub mass: f32,
    /// Σ m·r и Σ m·r·rᵀ, от центра масс в осях тела.
    pub first: V3,
    pub second: V6,
    /// На сколько сдвинется Σ m·r, если тело накренится: вода перетечёт на опущенный борт.
    pub sway: V6,
    /// Вода прибывает или уходит.
    pub pouring: bool,
}

/// Отсек корпуса.
pub(crate) struct Cabin {
    pub volume: f32,
    /// Столбики его клеток; пусто, пока в нём сухо.
    posts: Vec<Post>,
    /// Проёмы: середина грани и её ось.
    gaps: Vec<(V3, usize)>,
    /// Коробка всех проёмов.
    low: V3,
    high: V3,
    leaky: bool,
    /// Стен почти не осталось: это уже не отсек, а память о нём.
    wide: bool,
}

impl Cargo {
    pub fn is_empty(&self) -> bool {
        self.holds.iter().all(|h| h.water <= 0.0)
    }
}

impl Cabin {
    /// `corner` — нулевой угол тела от центра масс, `axis` — его ось, вдоль которой меряется высота.
    pub fn new(room: &Room, corner: &V3, axis: usize) -> Cabin {
        let mut cabin = Cabin { volume: room.count as f32, posts: Vec::new(), gaps: Vec::new(), low: [f32::MAX; 3], high: [f32::MIN; 3], leaky: room.leaky, wide: false };
        // открытый трюм и колокол честно открыты с одного конца: дыры — всё остальное
        let mut ends = [0usize; 2];
        for opening in &room.openings {
            if opening.side as usize % 3 == axis {
                ends[opening.side as usize / 3] += 1;
            }
            let axis = opening.side as usize % 3;
            let mut at = [0, 1, 2].map(|i| corner[i] + opening.cell[i] as f32 + 0.5);
            at[axis] += if opening.side >= 3 { 0.5 } else { -0.5 };
            for i in 0..3 {
                let half = if i == axis { 0.0 } else { 0.5 };
                cabin.low[i] = cabin.low[i].min(at[i] - half);
                cabin.high[i] = cabin.high[i].max(at[i] + half);
            }
            cabin.gaps.push((at, axis));
        }
        let holes = (cabin.gaps.len() - ends[0].max(ends[1])) as f32;
        cabin.wide = room.leaky && holes * (cabin.high[axis] - cabin.low[axis]) > OPEN * cabin.volume;
        cabin
    }

    /// Объём ниже `level` и площадь поверхности на этом уровне.
    fn below(&self, axis: usize, up: &V3, level: f32) -> (f32, f32) {
        let (mut volume, mut plane) = (0.0, 0.0);
        for post in &self.posts {
            if let Some((from, to, cut)) = wet_part(axis, post, up, level) {
                volume += post.area * (to - from);
                if cut.is_some() {
                    plane += post.area / up[axis].abs().max(0.05);
                }
            }
        }
        (volume, plane)
    }

    /// Самое низкое и самое высокое его место.
    fn span(&self, axis: usize, up: &V3) -> (f32, f32) {
        let (a, u, v) = axes(axis);
        let (mut low, mut high) = (f32::MAX, f32::MIN);
        for post in &self.posts {
            let side = post.across[0] * up[u] + post.across[1] * up[v];
            let ends = [side + post.from * up[a], side + post.to * up[a]];
            low = low.min(ends[0].min(ends[1]));
            high = high.max(ends[0].max(ends[1]));
        }
        (low, high)
    }

    /// Уровень, при котором в отсеке столько воды.
    fn level(&self, axis: usize, up: &V3, water: f32) -> f32 {
        let (mut low, mut high) = self.span(axis, up);
        if water >= self.volume {
            return high;
        }
        let mut level = (low + high) * 0.5;
        for _ in 0..40 {
            let (volume, plane) = self.below(axis, up, level);
            let off = water - volume;
            if off.abs() <= 1e-5 * self.volume {
                break;
            }
            if off > 0.0 {
                low = level;
            } else {
                high = level;
            }
            // вбок от верного ответа Ньютон не уйдёт: его держат границы
            let next = level + off / plane.max(f32::MIN_POSITIVE);
            level = if next > low && next < high { next } else { (low + high) * 0.5 };
        }
        level
    }
}

impl Skin {
    /// Столбики всех отсеков: до первой воды внутри они не нужны.
    pub fn fill(&mut self) {
        if self.cabins.iter().any(|c| !c.posts.is_empty()) {
            return;
        }
        let (a, u, v) = axes(self.hull.axis);
        let corner = self.corner([0; 3]);
        let mut cells: Vec<(u32, i32, i32, i32)> = Vec::new();
        each_dry(&self.hull, |room, at| cells.push((room, at[u], at[v], at[a])));
        cells.sort_unstable();
        let mut first = 0;
        for i in 1..=cells.len() {
            let whole = cells.get(i).is_some_and(|c| {
                let last = cells[i - 1];
                (c.0, c.1, c.2, c.3) == (last.0, last.1, last.2, last.3 + 1)
            });
            if !whole {
                let (room, p, q, from) = cells[first];
                self.cabins[room as usize].posts.push(Post {
                    across: [corner[u] + p as f32 + 0.5, corner[v] + q as f32 + 0.5],
                    from: corner[a] + from as f32,
                    to: corner[a] + (cells[i - 1].3 + 1) as f32,
                    area: 1.0,
                });
                first = i;
            }
        }
        if self.cabins.iter().map(|c| c.posts.len()).sum::<usize>() <= FEW {
            for cabin in &mut self.cabins {
                cabin.posts = cabin.posts.iter().flat_map(quartered).collect();
            }
        }
    }

    /// Где в этой позе лежит вода внутри. `up` — верх мира в осях тела.
    pub fn stow(&self, up: &V3, media: &Media, cargo: &mut Cargo) {
        cargo.mass = 0.0;
        cargo.first = [0.0; 3];
        cargo.second = [0.0; 6];
        cargo.sway = [0.0; 6];
        let axis = self.hull.axis;
        let (a, u, v) = axes(axis);
        for (cabin, hold) in self.cabins.iter().zip(&mut cargo.holds).filter(|(_, h)| h.water > 0.0) {
            hold.level = cabin.level(axis, up, hold.water);
            let density = media.liquid(hold.kind).density;
            let (mut plane, mut plane_first, mut plane_second) = (0.0, [0.0f32; 3], [0.0f32; 6]);
            for post in &cabin.posts {
                let Some((from, to, cut)) = wet_part(axis, post, up, hold.level) else { continue };
                let mass = density * post.area * (to - from);
                let mut r = [0.0; 3];
                (r[a], r[u], r[v]) = ((from + to) * 0.5, post.across[0], post.across[1]);
                cargo.mass += mass;
                for i in 0..3 {
                    cargo.first[i] += mass * r[i];
                    cargo.second[i] += mass * r[i] * r[i];
                    cargo.second[i + 3] += mass * r[(i + 1) % 3] * r[(i + 2) % 3];
                }
                cargo.second[a] += mass * (to - from) * (to - from) / 12.0;
                cargo.second[u] += mass * post.area / 12.0;
                cargo.second[v] += mass * post.area / 12.0;
                if let Some(cut) = cut {
                    let area = density * post.area / up[a].abs().max(0.05);
                    r[a] = cut;
                    plane += area;
                    for i in 0..3 {
                        plane_first[i] += area * r[i];
                        plane_second[i] += area * r[i] * r[i];
                        plane_second[i + 3] += area * r[(i + 1) % 3] * r[(i + 2) % 3];
                    }
                }
            }
            if plane > 0.0 {
                // объём воды при крене не меняется: поверхность поворачивается вокруг своей середины
                for i in 0..3 {
                    cargo.sway[i] += plane_second[i] - plane_first[i] * plane_first[i] / plane;
                    cargo.sway[i + 3] += plane_second[i + 3] - plane_first[(i + 1) % 3] * plane_first[(i + 2) % 3] / plane;
                }
            }
        }
    }
}

/// Что в клетке тела.
enum Cell {
    Room(u32),
    Block,
    Out,
}

fn place(hull: &Hull, at: [i32; 3]) -> Cell {
    let Some(section) = hull.section(at.map(|c| c >> 4)) else { return Cell::Out };
    let index = ((at[1] & 15) << 8 | (at[2] & 15) << 4 | at[0] & 15) as usize;
    match section.room(index) {
        Some(room) => Cell::Room(room),
        None if section.bulk[index >> 4] >> (index & 15) & 1 == 1 => Cell::Block,
        None => Cell::Out,
    }
}

/// Какая часть клетки лежит ниже уровня. `corner` — нуль тела от центра масс, `up` — верх мира в осях тела.
fn under(corner: &V3, at: [i32; 3], up: &V3, level: f32) -> f32 {
    let middle = [0, 1, 2].map(|i| corner[i] + at[i] as f32 + 0.5);
    ((level - dot3(&middle, up)) / (up[0].abs() + up[1].abs() + up[2].abs()) + 0.5).clamp(0.0, 1.0)
}

/// Кому из отсеков корпуса `hull` досталась вода отсеков `old`: откуда, куда и какая её доля. Она делится по клеткам, где
/// стояла; что оказалось снаружи — вытекло и сюда не входит.
fn shares(old: &Skin, holds: &[Hold], up: &V3, hull: &Hull) -> Vec<(usize, usize, f32)> {
    let levels: Vec<f32> = old.cabins.iter().zip(holds).map(|(c, h)| if h.water > 0.0 { c.level(old.hull.axis, up, h.water) } else { f32::MIN }).collect();
    let corner = old.corner([0; 3]);
    let mut parts: Vec<(usize, usize, f32)> = Vec::new();
    let mut whole = vec![0.0f32; holds.len()];
    each_dry(&old.hull, |from, at| {
        let from = from as usize;
        let share = under(&corner, at, up, levels[from]);
        if share > 0.0 {
            let to = match place(hull, at) {
                Cell::Room(room) => room as usize,
                Cell::Block => return, // вытеснена поставленным блоком
                Cell::Out => usize::MAX,
            };
            whole[from] += share;
            match parts.iter_mut().find(|p| (p.0, p.1) == (from, to)) {
                Some(part) => part.2 += share,
                None => parts.push((from, to, share)),
            }
        }
    });
    parts.retain(|p| p.1 != usize::MAX);
    parts.iter_mut().for_each(|p| p.2 /= whole[p.0]);
    parts
}

/// Клетки всех отсеков, в координатах тела.
fn each_dry(hull: &Hull, mut visit: impl FnMut(u32, [i32; 3])) {
    for section in &hull.sections {
        for dry in &section.dry {
            let mut bits = dry.bits;
            while bits != 0 {
                let x = bits.trailing_zeros() as i32;
                bits &= bits - 1;
                visit(dry.room, [section.at[0] * 16 + x, section.at[1] * 16 + (dry.row >> 4) as i32, section.at[2] * 16 + (dry.row & 15) as i32]);
            }
        }
    }
}

impl Body {
    /// Ищет корпус заново: сменились блоки или тело легло на другой бок. Вода внутри остаётся на своих местах.
    /// `released` — отсеки, о которых пора забыть.
    pub(crate) fn rebuild(&mut self, ground: &Ground, axis: usize, sea: &mut Sea, released: &[usize]) {
        let table = &ground.blocks;
        let old = self.around.skin.take();
        let wet = sea.place != Place::Dry;
        let old_holds = std::mem::take(&mut self.around.cargo.holds);
        // стена пробита, но вода ещё не натекла: пока вокруг вода, отсек остаётся отсеком
        let kept: Vec<bool> = old_holds.iter().enumerate().map(|(i, h)| (wet || h.water > 0.0) && !released.contains(&i)).collect();
        let memory = std::mem::take(&mut self.around.memory);
        let remembered = (!memory.is_empty()).then(|| Hull::remembered(&memory));
        let before = match (&old, &remembered) {
            (Some(old), _) => Some((&old.hull, &kept[..])),
            (None, Some(hull)) => Some((hull, &[true][..])),
            (None, None) => None,
        };
        let hull = Hull::find(&self.volume, table, axis, before);
        let same = old.as_ref().is_some_and(|old| old.hull.same(&hull));
        let mut skin = Skin::new(hull, table, self.center());
        let mut holds = vec![Hold::default(); skin.cabins.len()];
        if let Some(mut old) = old.filter(|_| wet || old_holds.iter().any(|h| h.water > 0.0)) {
            old.fill();
            let turn = columns(&self.rot.matrix());
            let up = row(&turn, 1);
            for (from, to, share) in shares(&old, &old_holds, &up, &skin.hull) {
                let hold = &mut holds[to];
                hold.water += old_holds[from].water * share;
                hold.kind = old_holds[from].kind;
            }
            // а где до сих пор была вода снаружи, там она и осталась
            let corner = skin.corner([0; 3]);
            each_dry(&skin.hull, |room, at| {
                if !matches!(place(&old.hull, at), Cell::Out) {
                    return;
                }
                let sea = match sea.place {
                    Place::Dry => None,
                    Place::Even(kind, level) => Some((kind, blocks(level - self.at[1]))),
                    Place::Uneven => {
                        let r = turned(&turn, &[0, 1, 2].map(|i| corner[i] + at[i] as f32 + 0.5)).map(fine);
                        Skin::surface(&mut sea.bath, ground, self.at, [0, 1, 2].map(|i| self.at[i] + r[i]))
                    }
                };
                if let Some((kind, level)) = sea {
                    let share = under(&corner, at, &up, level);
                    if share > 0.0 {
                        holds[room as usize].water += share;
                        holds[room as usize].kind = kind;
                    }
                }
            });
            for (hold, cabin) in holds.iter_mut().zip(&skin.cabins) {
                hold.water = hold.water.min(cabin.volume);
            }
        }
        if holds.iter().any(|h| h.water > 0.0) {
            skin.fill();
        }
        self.around.skin = Some(Box::new(skin));
        if !same {
            self.around.version = self.around.version.wrapping_add(1).max(1);
        }
        self.around.cargo.holds = holds;
        self.around.stale = false;
        self.around.forget();
    }

    /// Вода течёт через проёмы. `true` — внутри её стало больше или меньше.
    pub(crate) fn flood(&mut self, ground: &Ground, up: &V3, time: f32, sea: &mut Sea) -> bool {
        let turn = columns(&self.rot.matrix());
        let here = self.at;
        let Some(skin) = self.around.skin.as_deref_mut() else { return false };
        let cargo = &mut self.around.cargo;
        cargo.pouring = false;
        let axis = skin.hull.axis;
        // выше этого воды снаружи точно нет
        let highest = match sea.place {
            Place::Dry => f32::MIN,
            Place::Even(_, level) => blocks(level - here[1]),
            Place::Uneven => blocks(sea.bath.top - here[1]),
        };
        let mut released = Vec::new();
        let mut changed = false;
        for n in 0..skin.cabins.len() {
            let cabin = &skin.cabins[n];
            let lowest: f32 = (0..3).map(|i| (cabin.low[i] * up[i]).min(cabin.high[i] * up[i])).sum();
            if cabin.gaps.is_empty() || cargo.holds[n].water <= 0.0 && highest <= lowest {
                if cabin.wide {
                    released.push(n);
                }
                continue;
            }
            skin.fill();
            let cabin = &skin.cabins[n];
            let hold = &mut cargo.holds[n];
            let level = if hold.water > 0.0 { cabin.level(axis, up, hold.water) } else { f32::MIN };
            let (mut inward, mut outward) = (0.0f32, 0.0f32);
            // площадь проёмов, за которыми вода
            let mut open = 0.0f32;
            // до каких уровней вода внутри может подняться и опуститься
            let (mut most, mut top, mut least) = (f32::MIN, f32::MIN, f32::MAX);
            for (at, side) in &cabin.gaps {
                let outside = match sea.place {
                    Place::Dry => None,
                    Place::Even(kind, _) => Some((kind, highest)),
                    Place::Uneven => {
                        let r = turned(&turn, at).map(fine);
                        Skin::surface(&mut sea.bath, ground, here, [0, 1, 2].map(|i| here[i] + r[i]))
                    }
                };
                let (kind, sea) = outside.unwrap_or((0, f32::MIN));
                let half = (up[(side + 1) % 3].abs() + up[(side + 2) % 3].abs()) * 0.5;
                let bottom = dot3(at, up) - half;
                top = top.max(bottom + 2.0 * half);
                most = most.max(sea);
                least = least.min(sea.max(bottom));
                // какая часть проёма ниже этого уровня
                let below = |level: f32| ((level - bottom) / (2.0 * half).max(0.01)).clamp(0.0, 1.0);
                open += below(sea);
                let above = sea.max(level);
                let share = below(above);
                if share <= 0.0 || sea == level {
                    continue;
                }
                // напор — до середины этой части
                let head = above - sea.min(level).max(bottom + share * half);
                let flow = HOLE * share * (2.0 * ground.gravity.max(0.0) * head.max(0.0)).sqrt();
                if sea > level {
                    if hold.kind == 0 || hold.water <= 0.0 {
                        hold.kind = kind;
                    }
                    inward += flow;
                } else {
                    outward += flow;
                }
            }
            // выше верхнего проёма воздуху уйти некуда: там останется пузырь
            let most = most.min(top);
            let before = hold.water;
            let mut water = before + (inward - outward) * time;
            if water > before {
                water = water.min(cabin.below(axis, up, most).0.max(before));
            } else if water < before {
                water = water.max(cabin.below(axis, up, least).0.min(before));
            }
            hold.water = water.clamp(0.0, cabin.volume);
            if hold.water <= 1e-4 {
                *hold = Hold::default();
            }
            if hold.water != before {
                changed = true;
                cargo.pouring |= (hold.water - before).abs() > 1e-4 * time * cabin.volume;
            }
            if cabin.leaky && hold.water > 0.0 && open > 0.0 {
                let (low, high) = cabin.span(axis, up);
                if open * (high - low) > OPEN * cabin.volume && cabin.level(axis, up, hold.water) >= most - EVEN {
                    released.push(n);
                }
            }
        }
        if !released.is_empty() {
            self.rebuild(ground, axis, sea, &released);
            self.around.cargo.pouring = true;
        }
        changed
    }

    /// Находит отсеки, если до сих пор они никому не были нужны. Рядом с водой корпус обновит следующий тик: только он знает,
    /// докуда она поднялась снаружи и что из неё окажется внутри. До тех пор верен прежний.
    pub(crate) fn enclose(&mut self, ground: &Ground) {
        if self.around.skin.is_none() || self.around.stale && !self.around.wet {
            let up = row(&columns(&self.rot.matrix()), 1);
            self.rebuild(ground, leading(&up), &mut Sea::default(), &[]);
        }
    }

    /// Кусок отвалился вместе с целым баком: вода в нём осталась. Позы и клетки у обоих одни и те же.
    pub(crate) fn share(&mut self, piece: &mut Body, ground: &Ground) {
        let around = &mut self.around;
        let Some(skin) = around.skin.as_deref_mut().filter(|_| !around.cargo.is_empty()) else { return };
        skin.fill();
        piece.rebuild(ground, skin.hull.axis, &mut Sea::default(), &[]);
        let Some(own) = piece.around.skin.as_deref_mut() else { return };
        let up = row(&columns(&self.rot.matrix()), 1);
        let holds = &mut around.cargo.holds;
        let mut left = holds.clone();
        for (from, to, share) in shares(skin, holds, &up, &own.hull) {
            let water = holds[from].water * share;
            left[from].water -= water;
            piece.around.cargo.holds[to].water += water;
            piece.around.cargo.holds[to].kind = holds[from].kind;
        }
        own.fill();
        piece.around.forget();
        for hold in left.iter_mut().filter(|h| h.water <= 1e-3) {
            *hold = Hold::default();
        }
        *holds = left;
        around.forget();
    }

    /// Прибавляет жидкость в отсек, где лежит эта клетка тела; меньше нуля — убавляет.
    pub(crate) fn pour(&mut self, at: [i32; 3], kind: u8, water: f32) -> bool {
        let Some(Cell::Room(room)) = self.hull().map(|hull| place(hull, at)) else { return false };
        let hold = self.around.cargo.holds[room as usize];
        let mixes = hold.water > 0.0 && hold.kind != kind || kind == 0;
        if water > 0.0 && mixes {
            return false;
        }
        self.fill_room(room as usize, if hold.water > 0.0 { hold.kind } else { kind }, hold.water + water)
    }

    /// Наполняет отсек. `water` — блоков жидкости всего.
    pub(crate) fn fill_room(&mut self, room: usize, kind: u8, water: f32) -> bool {
        let Some(skin) = self.around.skin.as_deref_mut() else { return false };
        let (Some(cabin), Some(hold)) = (skin.cabins.get(room), self.around.cargo.holds.get_mut(room)) else { return false };
        *hold = Hold { kind, water: water.clamp(0.0, cabin.volume), level: 0.0 };
        if hold.water <= 0.0 {
            *hold = Hold::default();
        }
        skin.fill();
        self.around.forget();
        true
    }

    /// Отсеки: сколько в каждом клеток и воды и на какой высоте мира её поверхность.
    pub fn rooms(&self) -> impl Iterator<Item = RoomView> + '_ {
        let skin = self.around.skin.as_deref();
        let up = row(&columns(&self.rot.matrix()), 1);
        skin.into_iter().flat_map(move |skin| {
            skin.cabins.iter().zip(&self.around.cargo.holds).map(move |(cabin, hold)| RoomView {
                volume: cabin.volume,
                kind: hold.kind,
                water: hold.water,
                surface: (hold.water > 0.0).then(|| self.at[1] + fine(cabin.level(skin.hull.axis, &up, hold.water))),
                leaky: cabin.leaky,
            })
        })
    }

    /// Номер корпуса: у другого корпуса и номер другой. 0 — его ещё не искали.
    pub fn hull_version(&self) -> u32 {
        if self.around.skin.is_some() { self.around.version } else { 0 }
    }

    /// Зависит ли сейчас что-нибудь от отсеков: вокруг жидкость или она уже внутри.
    pub fn soaked(&self) -> bool {
        self.around.skin.is_some() && (self.around.wet || !self.around.cargo.is_empty())
    }

    /// Отпечаток жидкости во всех отсеках: сменилось её количество — сменится и он.
    pub fn water_mark(&self) -> u64 {
        self.around.cargo.holds.iter().fold(0, |mark: u64, hold| {
            (mark.rotate_left(5) ^ (hold.water.to_bits() as u64 | (hold.kind as u64) << 32)).wrapping_mul(0x9e37_79b9_7f4a_7c15)
        })
    }

    /// Корпус: какие клетки внутри тела сухие и к какому отсеку относятся. Есть, пока телу есть дело до воды или воздуха.
    pub fn hull(&self) -> Option<&Hull> {
        self.around.skin.as_deref().map(|s| &s.hull)
    }
}

/// Отсек, каким его видит игра.
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct RoomView {
    /// Блоков места.
    pub volume: f32,
    pub kind: u8,
    /// Блоков воды.
    pub water: f32,
    /// Высота поверхности в мире.
    pub surface: Option<i64>,
    /// Пробит: вода натечёт, как только будет ниже уровня снаружи.
    pub leaky: bool,
}
