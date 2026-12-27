//! Мир целиком: кто с кем может встретиться за тик, кто спит, чего не хватает.

use crate::body::{Being, Body, Kind, FLESH};
use crate::cord::{Cord, Hook as Tie, Reel, Strung, MOST_LENGTH};
use crate::group::{Cut, Desk, Ground, Group, Hit, Limit, Link, Material, Member, Memory, Pair, Tally, STRIDE, SWING};
use crate::joint::{Joint, Stance};
use crate::girth::Girth;
use crate::math::{blocks, blocks3, fine};
use crate::flood::RoomView;
use crate::medium::{Air, Liquid, Media, Sea, Wake};
use crate::pool::Pool;
use crate::route::Route;
use crate::rubble::Rubble;
use crate::save::{Tape, Whole};
use crate::slots::{Id, Slots};
use crate::taut::{Bend, MOST_LEAP};
use crate::smash::{Cracked, Smashed, Wear, HEAL};
use kernel::contact::Fence;
use kernel::fixed::{inside_world, Point, BLOCK, FRAC, sub};
use kernel::mass::{Sums, Weights, MAX_BLOCK};
use kernel::pieces::{loose_pieces, Piece};
use kernel::rot::{Frame, Pose, Quat};
use kernel::section::{cell, Blocks, Packed, Rows, Section, ROWS};
use kernel::volume::Volume;
use crate::walk::meet;
use solver::small::{dot3, length, V3};
use std::collections::{BTreeMap, BTreeSet};

#[derive(Clone, Copy, Debug)]
pub struct Settings {
    /// Ускорение тяготения, блоков/с².
    pub gravity: f32,
    /// Высоты мира в секциях, `от..до`: выше и ниже пусто, ждать там нечего.
    pub heights: [i32; 2],
    /// Проверять законы физики после каждого решения: для тестов и отладки.
    pub laws: bool,
    /// Ломаются ли блоки от ударов.
    pub breaks: bool,
    /// Сколько секунд быстрого ядра вправе занять секунда жизни одной группы тел, если шагу не задано время, см. [`Limit`].
    pub effort: f32,
    /// Сколько потоков считают, вместе с вызывающим; 0 — половина ядер, но не больше восьми: рядом работает сама игра.
    pub threads: usize,
}

impl Default for Settings {
    fn default() -> Self {
        Settings { gravity: 10.0, heights: [-4, 20], laws: false, breaks: true, effort: 0.6, threads: 0 }
    }
}

/// Сколько это потоков, см. [`Settings::threads`].
fn crowd(threads: usize) -> usize {
    match threads {
        0 => std::thread::available_parallelism().map_or(1, |n| n.get() / 2).clamp(1, 8),
        n => n.min(64),
    }
}

/// Что было в последнем тике.
#[derive(Clone, Copy, Default, Debug, PartialEq)]
pub struct Stats {
    pub awake: u32,
    pub asleep: u32,
    pub groups: u32,
    /// Тел, которые ждут загрузки мира.
    pub waiting: u32,
    /// Групп, расчёт которых оборвался на ошибке: их тела усыплены.
    pub failed: u32,
    /// Групп, прошедших не весь тик, см. [`Limit`].
    pub slowed: u32,
    /// Какую часть тика прожила та из них, что отстала сильнее всех; 1 — таких нет.
    pub lived: f32,
    /// Работа самой тяжёлой группы, наносекунды быстрого ядра.
    pub effort: u64,
    pub tally: Tally,
}

/// Не меньше стольких подшагов за тик, если рядом есть чего касаться.
const LEAST: u32 = 4;
/// Больше подшагов не делаем: тело быстрее 800 блоков/с просто не пройдёт за тик весь свой путь.
const MOST: u32 = 160;
/// Самый долгий шаг, секунд.
pub const LONGEST: f32 = 1.0;
/// Раз в столько тиков связи группы ослабляют запомненные импульсы.
pub(crate) const FADES: usize = 8;
/// Секунд покоя до сна.
pub(crate) const REST: f32 = 0.5;
/// Медленнее стольких блоков/с — покой.
pub(crate) const CALM: f32 = 0.02;
/// Запас сверх пути тела: на столько его может отбросить за тот же тик.
const SPARE: f32 = 1.0;
/// Сильнее существ не бывает, Н.
const MIGHTIEST: f32 = 1e12;
/// Касания ищутся заранее, пока между телами ещё есть столько блоков.
pub(crate) const SKIRT: f32 = 0.25;
/// Все клетки секции.
const WHOLE: Rows = [u16::MAX; ROWS];

pub struct World {
    settings: Settings,
    /// Всегда на месте, кроме самого расчёта: на это время его берёт [`Pool`].
    ground: Ground,
    bodies: Slots<Body>,
    joints: Slots<Joint>,
    cords: Slots<Cord>,
    memory: BTreeMap<(Id, Id), Memory>,
    hits: Vec<Hit>,
    smashed: Vec<Smashed>,
    cracked: Vec<Cracked>,
    loose: Vec<(Id, Vec<Piece>)>,
    broken: Vec<(Id, Joint)>,
    strung: Vec<Id>,
    snapped: Vec<(Id, Cord)>,
    wanted: BTreeSet<[i32; 3]>,
    next_bed: u32,
    /// Который тик идёт.
    clock: u32,
    stats: Stats,
    cuts: Vec<Cut>,
    desk: Desk,
    pool: Pool,
}

impl World {
    pub fn new(settings: Settings) -> World {
        World {
            settings,
            ground: Ground {
                terrain: Volume::new(),
                fences: [Fence::NONE; 2],
                blocks: Blocks::new(),
                weights: Weights::new(),
                materials: vec![Material::default()],
                media: Media::default(),
                gravity: settings.gravity,
                effort: settings.effort,
                limit: Limit::Count,
                laws: settings.laws,
                breaks: settings.breaks,
                heights: settings.heights,
                weakest: f32::INFINITY,
                wear: BTreeMap::new(),
                rubble: Rubble::default(),
                spared: BTreeMap::new(),
            },
            bodies: Slots::default(),
            joints: Slots::default(),
            cords: Slots::default(),
            memory: BTreeMap::new(),
            hits: Vec::new(),
            smashed: Vec::new(),
            cracked: Vec::new(),
            loose: Vec::new(),
            broken: Vec::new(),
            strung: Vec::new(),
            snapped: Vec::new(),
            wanted: BTreeSet::new(),
            next_bed: 1,
            clock: 0,
            stats: Stats::default(),
            cuts: Vec::new(),
            desk: Desk::default(),
            pool: Pool::new(crowd(settings.threads)),
        }
    }

    /// Таблица блоков: заполняется до первой секции.
    pub fn blocks_mut(&mut self) -> &mut Blocks {
        &mut self.ground.blocks
    }

    pub fn blocks(&self) -> &Blocks {
        &self.ground.blocks
    }

    pub fn weights_mut(&mut self) -> &mut Weights {
        &mut self.ground.weights
    }

    /// Поверхность номер `number`; номер — тот, что в `Block::material`.
    pub fn set_material(&mut self, number: u16, material: Material) {
        while self.ground.materials.len() <= number as usize {
            self.ground.materials.push(Material::default());
        }
        self.ground.materials[number as usize] = material;
        self.weigh_strength();
    }

    /// Прочность самого слабого материала: удар слабее неё не разбирается по блокам.
    pub(crate) fn weigh_strength(&mut self) {
        self.ground.weakest = self.ground.materials.iter().map(|m| m.strength * 1000.0).fold(f32::INFINITY, f32::min);
    }

    /// Ломаются ли блоки от ударов.
    pub fn set_breaks(&mut self, breaks: bool) {
        self.ground.breaks = breaks;
    }

    pub fn materials(&self) -> &[Material] {
        &self.ground.materials
    }

    /// Таблица блоков сменилась посреди игры (`/reload`): формы, вес и жидкости всех секций считаются заново.
    pub fn refresh(&mut self, own: impl Fn(Id, [i32; 3]) -> Vec<(u16, i64)>) {
        let (blocks, weights) = (&self.ground.blocks, &self.ground.weights);
        let again = |volume: &mut Volume| {
            let parts: Vec<_> = volume.entries().iter().map(|e| (e.at, e.used, e.section.states().clone(), e.section.placed().to_vec())).collect();
            *volume = Volume::new();
            for (at, used, states, placed) in parts {
                volume.put(at, Section::new(states, placed, blocks), blocks);
                volume.stamp(volume.len() - 1, used);
            }
        };
        again(&mut self.ground.terrain);
        for (id, body) in self.bodies.iter_mut() {
            again(&mut body.volume);
            let sums: Vec<_> = body.volume.entries().iter().map(|e| (e.at, weights.section(&e.section, &own(id, e.at), blocks))).collect();
            for (at, sums) in sums {
                body.weigh(at, (sums != Sums::default()).then_some(sums));
            }
            body.settle();
        }
        self.cords.iter_mut().for_each(|(_, cord)| cord.touched = true);
        self.memory.clear();
        self.wake_all();
    }

    /// Жидкость вида `kind`; номер — тот, что в `Block::fluid`.
    pub fn set_liquid(&mut self, kind: u8, liquid: Liquid) {
        self.ground.media.set(kind, liquid);
        self.wake_all();
    }

    /// Воздух измерения. Пока его не задали, тела летят как в пустоте.
    pub fn set_air(&mut self, air: Air) {
        self.ground.media.air = air;
        self.wake_all();
    }

    pub fn set_gravity(&mut self, gravity: f32) {
        self.ground.gravity = gravity;
        self.wake_all();
    }

    /// Граница мира: 0 — та, что поставлена в игре, 1 — последний край. Свободное тело за неё не выйдет, а вернуться сможет. Стена
    /// никого не толкает: кого она обошла, тот свободен. Спящие у прежней стены и у новой просыпаются.
    pub fn set_fence(&mut self, number: usize, fence: Fence) {
        let Some(old) = self.ground.fences.get_mut(number).map(|old| std::mem::replace(old, fence)).filter(|old| *old != fence) else { return };
        self.wake_those(|body| body.space().map(|space| wider(space, BLOCK)).is_some_and(|[low, high]| [old, fence].iter().any(|f| f.crosses(&low, &high))));
    }

    /// Сколько потоков считают.
    pub fn threads(&self) -> usize {
        self.pool.threads()
    }

    /// Сменить их число, см. [`Settings::threads`]. Ответ от него не зависит, только скорость.
    pub fn set_threads(&mut self, threads: usize) {
        if crowd(threads) != self.threads() {
            self.pool = Pool::new(crowd(threads));
        }
    }

    pub fn stats(&self) -> Stats {
        self.stats
    }

    /// Кого в последнем тике остановили и где. С ними шаг повторится до бита: [`Limit::Replay`].
    pub fn cuts(&self) -> &[Cut] {
        &self.cuts
    }

    /// Удары последнего тика.
    pub fn hits(&self) -> &[Hit] {
        &self.hits
    }

    /// Блоки, сломанные ударами в последнем тике. У движка их уже нет, у игры — ещё есть. Не согласна ломать — пришлёт
    /// секцию заново, и блок вернётся.
    pub fn smashed(&self) -> &[Smashed] {
        &self.smashed
    }

    /// Блоки, которые удары последнего тика повредили.
    pub fn cracked(&self) -> &[Cracked] {
        &self.cracked
    }

    /// Тела, которые за последний тик распались, и все их куски, кроме самого большого. Для движка каждое пока одно целое:
    /// блоками распоряжается игра. Она заводит куску своё тело и отдаёт ему движение прежнего ([`World::inherit`]).
    pub fn loose(&self) -> &[(Id, Vec<Piece>)] {
        &self.loose
    }

    /// Шарниры, сломавшиеся в последнем тике: их уже нет.
    pub fn broken(&self) -> &[(Id, Joint)] {
        &self.broken
    }

    /// Верёвки, которые в последнем тике вели: у них могли смениться изгибы, длина и натяжение.
    pub fn strung(&self) -> &[Id] {
        &self.strung
    }

    /// Верёвки, порвавшиеся в последнем тике: их уже нет.
    pub fn snapped(&self) -> &[(Id, Cord)] {
        &self.snapped
    }

    /// Секции рельефа, без которых тела стоят и ждут, и те, что понадобятся им через тик.
    pub fn wanted(&self) -> impl Iterator<Item = [i32; 3]> + '_ {
        self.wanted.iter().copied()
    }

    // рельеф

    pub fn put_terrain(&mut self, at: [i32; 3], section: Section) {
        self.mend(0, at, Some(&section));
        let stirred = self.ground.terrain.get(at).map_or(WHOLE, |was| section.stirred(was, &self.ground.blocks));
        self.ground.terrain.put(at, section, &self.ground.blocks);
        if let Some(index) = self.ground.terrain.find(at) {
            self.ground.terrain.stamp(index, self.clock);
        }
        self.wake_near(at, &stirred);
    }

    pub fn remove_terrain(&mut self, at: [i32; 3]) {
        if self.ground.terrain.remove(at) {
            self.mend(0, at, None);
            self.ground.spared.remove(&(0, at));
            self.wake_near(at, &WHOLE);
        }
    }

    /// Какие блоки секции удар не ломает; `of` — чья она, `None` — рельефа. Прежний ответ забывается, а вместе с секцией рельефа
    /// или с телом — и этот.
    pub fn spare(&mut self, of: Option<Id>, at: [i32; 3], cells: &Rows) -> bool {
        if of.is_some_and(|id| self.bodies.get(id).is_none()) {
            return false;
        }
        let key = (of.unwrap_or(0), at);
        if cells.iter().all(|row| *row == 0) {
            self.ground.spared.remove(&key);
        } else {
            self.ground.spared.insert(key, *cells);
        }
        true
    }

    /// Секция сменилась: у заменённых блоков трещин нет.
    fn mend(&mut self, id: Id, at: [i32; 3], now: Option<&Section>) {
        if !self.ground.wear.is_empty() {
            let here = |block: &[i32; 3]| block.map(|c| c >> 4) == at;
            let state = |block: &[i32; 3]| now.map(|s| s.state(cell((block[0] & 15) as usize, (block[1] & 15) as usize, (block[2] & 15) as usize)));
            self.ground.wear.retain(|(owner, block), wear| *owner != id || !here(block) || state(block) == Some(wear.state));
        }
    }

    pub fn terrain(&self) -> &Volume {
        &self.ground.terrain
    }

    /// Забывает рельеф, который не был нужен `age` тиков, и говорит, что забыл. Понадобится снова — попадёт в
    /// [`World::wanted`]. Под спящими рельеф остаётся: если из-под них вынут блок, они должны это заметить.
    pub fn forget_terrain(&mut self, age: u32) -> Vec<[i32; 3]> {
        let clock = self.clock;
        for (_, body) in self.bodies.iter().filter(|(_, b)| b.asleep() && !b.is_being()) {
            let (Some(space), Some(girth)) = (body.space(), Girth::new(body, SPARE + SKIRT)) else { continue };
            let [low, high] = around(&wider(space, fine(SPARE + SKIRT)));
            for y in low[1]..=high[1] {
                for z in low[2]..=high[2] {
                    for x in low[0]..=high[0] {
                        if let Some(index) = self.ground.terrain.find([x, y, z]).filter(|_| girth.needs([x, y, z])) {
                            self.ground.terrain.stamp(index, clock);
                        }
                    }
                }
            }
        }
        // и под верёвками: на его рёбрах они и лежат
        let paths: Vec<_> = self.cords.iter().flat_map(|(_, cord)| self.corridor(cord, SKIRT).0).collect();
        for (space, girth) in paths {
            sections(&space, &girth, self.settings.heights).for_each(|at| {
                if let Some(index) = self.ground.terrain.find(at) {
                    self.ground.terrain.stamp(index, clock);
                }
            });
        }
        let old: Vec<_> = self.ground.terrain.entries().iter().filter(|e| clock.wrapping_sub(e.used) > age).map(|e| e.at).collect();
        old.iter().for_each(|&at| self.remove_terrain(at));
        old
    }

    // тела

    pub fn add_body(&mut self, kind: Kind, pose: Pose) -> Id {
        self.bodies.insert(Body::new(kind, pose))
    }

    /// То же под готовым номером: его выдаёт тот, кто не хочет ждать ответа. `false` — номер занят или прошёл.
    pub fn add_body_as(&mut self, id: Id, kind: Kind, pose: Pose) -> bool {
        self.bodies.insert_as(id, Body::new(kind, pose))
    }

    /// Секция тела, `at` — её номер от нуля тела. `own` — блоки, чья масса зависит от содержимого: клетка и масса в 1/4096 кг.
    pub fn put_section(&mut self, id: Id, at: [i32; 3], section: Section, own: &[(u16, i64)]) -> bool {
        self.mend(id, at, Some(&section));
        let sums = self.ground.weights.section(&section, own, &self.ground.blocks);
        let sums = (sums != Sums::default()).then_some(sums);
        if let Some(body) = self.bodies.get_mut(id) {
            let same = |was: &Section| section.stirred(was, &self.ground.blocks) == [0; ROWS];
            if body.volume.get(at).is_some_and(same) && body.weighs(at, sums) {
                // сменился только вид: спящему просыпаться незачем
                body.volume.put(at, section, &self.ground.blocks);
                return true;
            }
        }
        self.edit(id, |body, _, blocks| {
            body.weigh(at, sums);
            body.dig(at, Some(&section));
            if section.is_empty() {
                body.volume.remove(at);
            } else {
                body.volume.put(at, section, blocks);
            }
        })
    }

    pub fn remove_section(&mut self, id: Id, at: [i32; 3]) -> bool {
        self.mend(id, at, None);
        self.edit(id, |body, _, _| {
            body.weigh(at, None);
            body.dig(at, None);
            body.volume.remove(at);
        })
    }

    fn edit(&mut self, id: Id, change: impl FnOnce(&mut Body, &Weights, &Blocks)) -> bool {
        self.wake(id);
        let Some(body) = self.bodies.get_mut(id) else { return false };
        change(body, &self.ground.weights, &self.ground.blocks);
        body.settle();
        for (_, cord) in self.cords.iter_mut() {
            cord.touched |= cord.path.seen.iter().any(|(seen, _)| *seen == id);
        }
        true
    }

    /// Проверить в этом тике, не распалось ли тело, даже если блоков никто не вынимал.
    pub fn doubt(&mut self, id: Id) -> bool {
        self.bodies.get_mut(id).map(|body| body.holes.doubt()).is_some()
    }

    /// Кусок отвалился от `from` и летит дальше сам: каждый его блок сохраняет скорость, которую имел.
    pub fn inherit(&mut self, id: Id, from: Id) -> bool {
        let (Some(piece), Some(whole)) = (self.bodies.get(id), self.bodies.get(from)) else { return false };
        let (velocity, spin) = (whole.velocity_at(piece.at), whole.spin);
        self.wake(id);
        self.wake(from);
        let Some((piece, whole)) = self.bodies.pair_mut(id, from) else { return false };
        (piece.velocity, piece.spin) = (velocity, spin);
        whole.share(piece, &self.ground);
        true
    }

    /// Эти клетки секции `at` — сухие отсеки, хотя стена уже пробита: такими их запомнили, когда сохраняли мир.
    pub fn keep_dry(&mut self, id: Id, at: [i32; 3], cells: &Rows) -> bool {
        self.bodies.get_mut(id).map(|body| body.around.memory.push((at, *cells))).is_some()
    }

    pub fn remove_body(&mut self, id: Id) -> bool {
        self.wake(id);
        if self.bodies.remove(id).is_none() {
            return false;
        }
        let gone: Vec<Id> = self.joints.iter().filter(|(_, j)| j.a.body == Some(id) || j.b.body == Some(id)).map(|(i, _)| i).collect();
        for joint in gone {
            self.remove_joint(joint);
        }
        let gone: Vec<Id> = self.cords.iter().filter(|(_, c)| c.hooks.iter().any(|hook| hook.body == Some(id))).map(|(i, _)| i).collect();
        for cord in gone {
            self.remove_cord(cord);
        }
        for (_, cord) in self.cords.iter_mut() {
            cord.touched |= cord.path.seen.iter().any(|(seen, _)| *seen == id);
        }
        self.memory.retain(|(a, b), _| *a != id && *b != id);
        self.ground.wear.retain(|(owner, _), _| *owner != id);
        self.ground.rubble.forget(id);
        self.ground.spared.retain(|(owner, _), _| *owner != id);
        true
    }

    pub fn body(&self, id: Id) -> Option<&Body> {
        self.bodies.get(id)
    }

    /// Тело для правки: место, скорость, силы. Спящее просыпается.
    pub fn body_mut(&mut self, id: Id) -> Option<&mut Body> {
        self.wake(id);
        self.bodies.get_mut(id)
    }

    pub(crate) fn blocks_of(&self) -> &Blocks {
        &self.ground.blocks
    }

    /// Форма существа: его клетки, номер формы в каждой и её масса в 1/4096 кг. Прежняя забывается.
    pub fn embody(&mut self, id: Id, cells: &[([i32; 3], u16, i64)]) -> bool {
        let Some(body) = self.bodies.get(id).filter(|body| body.is_being()) else { return false };
        let old: Vec<[i32; 3]> = body.volume.entries().iter().map(|e| e.at).collect();
        let mut sections: BTreeMap<[i32; 3], BTreeMap<u16, (u16, i64)>> = BTreeMap::new();
        for &(at, shape, mass) in cells {
            let place = cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize) as u16;
            sections.entry(at.map(|c| c >> 4)).or_default().insert(place, (shape, mass));
        }
        old.into_iter().filter(|at| !sections.contains_key(at)).for_each(|at| _ = self.remove_section(id, at));
        for (at, cells) in sections {
            let places: Vec<u16> = cells.keys().copied().collect();
            let shapes = cells.iter().map(|(place, (shape, _))| (*place, *shape)).collect();
            let masses: Vec<(u16, i64)> = cells.iter().map(|(place, (_, mass))| (*place, *mass)).collect();
            let section = Section::new(Packed::single(0).with(&places, FLESH), shapes, &self.ground.blocks);
            self.put_section(id, at, section, &masses);
        }
        true
    }

    /// Ведёт существо: его ноль сейчас в позе `from`, идёт со скоростью `way` и поворачивается со скоростью `turn`. Так оно и живёт каждый
    /// тик, пока не поведут иначе. `might` — с какими силами оно держится, см. [`Being`], `rides` — на чём едет. `false` — это не существо.
    pub fn lead(&mut self, id: Id, from: Pose, [way, turn]: [V3; 2], might: [V3; 2], rides: Option<Id>) -> bool {
        let Some(body) = self.bodies.get(id).filter(|body| body.is_being()) else { return false };
        let (way, turn) = body.tame(&way, &turn);
        let bound = |c: f32| if c.is_nan() { 0.0 } else { c.clamp(-MIGHTIEST, MIGHTIEST) };
        let might = [might[0].map(|c| bound(c).min(0.0)), might[1].map(|c| bound(c).max(0.0))];
        let next = Being { might, rides, from, way, turn, ..body.being };
        // кто стоит, где стоял, тот никого не будит
        if next != body.being {
            self.wake(id);
            if let Some(body) = self.bodies.get_mut(id) {
                body.being = next;
            }
        }
        true
    }

    /// Тела, которые есть или были за последний тик в этом месте, кроме существ.
    pub(crate) fn near<'a>(&'a self, space: &'a [Point; 2]) -> impl Iterator<Item = (Id, &'a Body)> + 'a {
        self.bodies.iter().filter(move |(_, b)| {
            // дальше радиуса тела искать нечего, а коробку считать дороже
            let wide = fine(b.reach);
            !b.is_being()
                && (0..3).all(|i| b.at[i].max(b.tick_center[i]) + wide >= space[0][i] && b.at[i].min(b.tick_center[i]) - wide <= space[1][i])
                && match (b.space(), b.space_in(&b.tick)) {
                    (Some(now), Some(old)) => meet(&[[0, 1, 2].map(|i| now[0][i].min(old[0][i])), [0, 1, 2].map(|i| now[1][i].max(old[1][i]))], space),
                    _ => false,
                }
        })
    }

    /// Тела, которые есть или были за последний тик в этой коробке мира.
    pub fn bodies_in(&self, space: &[Point; 2]) -> Vec<Id> {
        self.near(space).map(|(id, _)| id).collect()
    }

    /// Отсеки тела.
    pub fn rooms(&mut self, id: Id) -> Vec<RoomView> {
        let ground = &self.ground;
        self.bodies.get_mut(id).map_or(Vec::new(), |body| {
            body.enclose(ground);
            body.rooms().collect()
        })
    }

    /// Наливает в отсек или откачивает из него: `water` — сколько блоков жидкости там станет.
    pub fn fill_room(&mut self, id: Id, room: usize, kind: u8, water: f32) -> bool {
        self.enclosed(id).is_some_and(|body| body.fill_room(room, kind, water))
    }

    /// Прибавляет `water` блоков жидкости в тот отсек, где лежит клетка тела; меньше нуля — убавляет. `false` — там не отсек или в
    /// нём другая жидкость.
    pub fn pour(&mut self, id: Id, at: [i32; 3], kind: u8, water: f32) -> bool {
        self.enclosed(id).is_some_and(|body| body.pour(at, kind, water))
    }

    fn enclosed(&mut self, id: Id) -> Option<&mut Body> {
        self.wake(id);
        let body = self.bodies.get_mut(id)?;
        body.enclose(&self.ground);
        Some(body)
    }

    pub fn bodies(&self) -> impl Iterator<Item = (Id, &Body)> {
        self.bodies.iter()
    }

    // шарниры

    /// `None`, если одного из тел нет или оба конца — на одном теле.
    pub fn add_joint(&mut self, joint: Joint) -> Option<Id> {
        let ends = [joint.a.body, joint.b.body];
        if ends[0] == ends[1] || ends.iter().flatten().any(|&id| self.bodies.get(id).is_none()) {
            return None;
        }
        ends.into_iter().flatten().for_each(|id| self.wake(id));
        Some(self.joints.insert(joint))
    }

    /// То же под готовым номером.
    pub fn add_joint_as(&mut self, id: Id, joint: Joint) -> bool {
        let ends = [joint.a.body, joint.b.body];
        if ends[0] == ends[1] || ends.iter().flatten().any(|&id| self.bodies.get(id).is_none()) || !self.joints.insert_as(id, joint) {
            return false;
        }
        ends.into_iter().flatten().for_each(|id| self.wake(id));
        true
    }

    pub fn joint(&self, id: Id) -> Option<&Joint> {
        self.joints.get(id)
    }

    /// Шарнир для правки. Тела просыпаются.
    pub fn joint_mut(&mut self, id: Id) -> Option<&mut Joint> {
        let joint = *self.joints.get(id)?;
        [joint.a.body, joint.b.body].into_iter().flatten().for_each(|id| self.wake(id));
        self.joints.get_mut(id)
    }

    pub fn remove_joint(&mut self, id: Id) -> bool {
        self.joint_mut(id);
        self.joints.remove(id).is_some()
    }

    /// Где второй конец шарнира относительно первого прямо сейчас: сдвиги и углы.
    pub fn joint_place(&self, id: Id) -> Option<[f32; 6]> {
        let mut joint = *self.joints.get(id)?;
        let pose = |end: Option<Id>| end.and_then(|id| self.bodies.get(id)).map_or((Frame::WORLD, Quat::IDENTITY), |b| (b.frame(), b.rot));
        let (a, b) = (pose(joint.a.body), pose(joint.b.body));
        let Stance { place, .. } = joint.stance((&a.0, &a.1), (&b.0, &b.1));
        Some(place)
    }

    // верёвки

    /// `None`, если тела, за которое её цепляют, нет.
    pub fn add_cord(&mut self, cord: Cord) -> Option<Id> {
        let cord = cord.tamed()?;
        self.fastens(&cord.hooks).then(|| self.cords.insert(cord))
    }

    /// То же под готовым номером.
    pub fn add_cord_as(&mut self, id: Id, cord: Cord) -> bool {
        cord.tamed().is_some_and(|cord| self.fastens(&cord.hooks) && self.cords.insert_as(id, cord))
    }

    /// Узлы верёвки в мире и её длина.
    fn knots(&self, cord: &Cord) -> (Vec<Point>, f32) {
        let frame = |id: Id| self.bodies.get(id).map(|body| body.frame());
        let hooks = cord.hooks.map(|hook| hook.body.and_then(frame).unwrap_or(Frame::WORLD).point(hook.point));
        let knots: Vec<Point> = cord.path.knots(hooks, frame).map(|(_, at)| at).collect();
        let long = knots.windows(2).map(|pair| length(&blocks3(sub(pair[1], pair[0])))).sum();
        (knots, long)
    }

    /// Рвёт верёвки, протянутые дальше всякой меры.
    fn snap_long(&mut self) {
        let long: Vec<Id> = self.cords.iter().filter(|(_, cord)| !(self.knots(cord).1 <= 2.0 * MOST_LENGTH)).map(|(id, _)| id).collect();
        for id in long {
            self.cord_mut(id);
            self.snapped.extend(self.cords.remove(id).map(|cord| (id, cord)));
        }
    }

    /// Есть ли за что цеплять. Кто на ней будет, просыпается.
    fn fastens(&mut self, hooks: &[Tie; 2]) -> bool {
        let known = hooks.iter().filter_map(|hook| hook.body).all(|id| self.bodies.get(id).is_some());
        if known {
            hooks.iter().filter_map(|hook| hook.body).for_each(|id| self.wake(id));
        }
        known
    }

    pub fn cord(&self, id: Id) -> Option<&Cord> {
        self.cords.get(id)
    }

    pub fn cords(&self) -> impl Iterator<Item = (Id, &Cord)> {
        self.cords.iter()
    }

    /// Верёвка для правки. Тела на ней просыпаются.
    fn cord_mut(&mut self, id: Id) -> Option<&mut Cord> {
        let hooks = self.cords.get(id)?.hooks;
        self.fastens(&hooks);
        let cord = self.cords.get_mut(id)?;
        cord.stray = -1.0;
        Some(cord)
    }

    /// Ведёт конец верёвки: `false` — нет её или тела, за которое цепляют.
    pub fn hook(&mut self, id: Id, end: usize, hook: Tie) -> bool {
        if end > 1 || !inside_world(hook.point) || !self.fastens(&[hook; 2]) {
            return false;
        }
        self.cord_mut(id).map(|cord| cord.hooks[end] = hook).is_some()
    }

    /// Крутит лебёдку.
    pub fn reel(&mut self, id: Id, reel: Reel) -> bool {
        let reel = reel.tamed();
        // та же, что и была, спящих не будит
        self.cords.get(id).is_some_and(|cord| cord.reel == reel) || self.cord_mut(id).map(|cord| cord.reel = reel).is_some()
    }

    /// Выдаёт столько верёвки, блоков.
    pub fn pay(&mut self, id: Id, rest: f32) -> bool {
        rest.is_finite() && self.cord_mut(id).map(|cord| cord.rest = rest.clamp(0.0, MOST_LENGTH)).is_some()
    }

    /// Прокладывает верёвку по этим изгибам: так она шла, когда мир сохраняли. `false` — таких блоков или тел нет.
    pub fn lay(&mut self, id: Id, bends: Vec<Bend>) -> bool {
        let known = |bend: &Bend| {
            let volume = match bend.body {
                Some(body) => self.bodies.get(body).map(|body| &body.volume),
                None => Some(&self.ground.terrain),
            };
            volume.is_some_and(|volume| bend.rib.stands(volume, &self.ground.blocks))
        };
        if !bends.iter().all(known) {
            return false;
        }
        self.cord_mut(id).map(|cord| cord.lay(bends)).is_some()
    }

    pub fn remove_cord(&mut self, id: Id) -> bool {
        self.cord_mut(id);
        self.cords.remove(id).is_some()
    }

    /// Где верёвка может оказаться: отрезки её пути, вокруг которых запас на `reach` и на путь, уже пройденный с тех пор, как её вели.
    /// Второе — этот путь, блоков.
    fn corridor(&self, cord: &Cord, reach: f32) -> (Vec<([Point; 2], Girth)>, f32) {
        let (knots, long) = self.knots(cord);
        if !(long <= 2.0 * MOST_LENGTH) {
            // в ближайшем шаге порвётся
            return (Vec::new(), 0.0);
        }
        let was = &cord.path.was;
        let gone = if was.len() == knots.len() {
            knots.iter().zip(was).flat_map(|(a, b)| (0..3).map(|k| (a[k] - b[k]).abs()).collect::<Vec<_>>()).max().unwrap_or(0).min(MOST_LEAP)
        } else {
            0
        };
        let wide = reach + 2.0 * blocks(gone);
        let parts = knots.windows(2).map(|pair| {
            let space = [[0, 1, 2].map(|k| pair[0][k].min(pair[1][k])), [0, 1, 2].map(|k| pair[0][k].max(pair[1][k]))];
            (wider(space, fine(wide)), Girth::line(pair[0], pair[1], wide))
        });
        (parts.collect(), blocks(gone))
    }

    // сон

    /// Сила (Н) в точке мира на ближайший тик. Спящее просыпается, только если вся его нагрузка заметно переменилась.
    pub fn push(&mut self, id: Id, force: V3, point: Point) -> bool {
        self.bodies.get_mut(id).map(|body| body.push(force, point)).is_some()
    }

    /// Момент силы (Н·блок) на ближайший тик, см. [`World::push`].
    pub fn twist(&mut self, id: Id, torque: V3) -> bool {
        self.bodies.get_mut(id).map(|body| body.twist(torque)).is_some()
    }

    /// Удар: импульс (кг·блок/с) в точке мира. Спящее, которого он почти не сдвинет, не просыпается: такой удар гасит опора.
    pub fn strike(&mut self, id: Id, impulse: V3, point: Point) -> bool {
        let Some(body) = self.bodies.get(id) else { return false };
        let (velocity, spin) = body.kick(&impulse, point);
        if body.asleep() {
            if body.pace(&velocity, &spin) < CALM {
                return true;
            }
            self.wake(id);
        }
        self.bodies.get_mut(id).map(|body| body.strike(impulse, point)).is_some()
    }

    pub fn wake(&mut self, id: Id) {
        let Some(body) = self.bodies.get_mut(id) else { return };
        body.quiet = 0.0;
        let bed = std::mem::take(&mut body.bed);
        if bed != 0 {
            self.wake_bed(bed);
        }
    }

    fn wake_bed(&mut self, bed: u32) {
        for (_, body) in self.bodies.iter_mut().filter(|(_, b)| b.bed == bed) {
            body.bed = 0;
            body.quiet = 0.0;
        }
    }

    fn wake_all(&mut self) {
        for (_, body) in self.bodies.iter_mut() {
            body.bed = 0;
            body.quiet = 0.0;
        }
    }

    /// В этих клетках секции рельефа что-то сменилось. Просыпаются те, кто рядом с ними: форма бывает и выше своей клетки, а вода видна
    /// из соседней.
    fn wake_near(&mut self, at: [i32; 3], cells: &Rows) {
        if *cells == [0; ROWS] {
            return;
        }
        let low = at.map(|c| ((c as i64) << (FRAC + 4)) - BLOCK);
        let high = low.map(|c| c + 18 * BLOCK);
        let beside = |space: &[Point; 2]| {
            // лёгшее вплотную к границе клеток заходит за неё на волос: это не в счёт
            const HAIR: i64 = BLOCK >> 4;
            let from = [0, 1, 2].map(|k| ((space[0][k] + HAIR - low[k]) >> FRAC).clamp(2, 17) as usize - 2);
            let to = [0, 1, 2].map(|k| ((space[1][k] - HAIR - low[k]) >> FRAC).clamp(0, 15) as usize);
            let columns = (u16::MAX << from[0]) & (u16::MAX >> (15 - to[0]));
            (from[1]..=to[1]).any(|y| (from[2]..=to[2]).any(|z| cells[y << 4 | z] & columns != 0))
        };
        self.wake_those(|b| b.space().is_some_and(|s| meet(&s, &[low, high]) && beside(&s)) && Girth::new(b, 0.0).is_some_and(|g| g.needs(at)));
        for (_, cord) in self.cords.iter_mut() {
            let crosses = |pair: &[Point]| (0..3).all(|k| pair[0][k].min(pair[1][k]) <= high[k] && pair[0][k].max(pair[1][k]) >= low[k]) && Girth::line(pair[0], pair[1], SKIRT).needs(at);
            cord.touched |= cord.path.was.windows(2).any(crosses);
        }
    }

    /// Будит спящих, о ком сказано `true`, вместе со всей их кучей.
    fn wake_those(&mut self, which: impl Fn(&Body) -> bool) {
        let beds: BTreeSet<u32> = self.bodies.iter().filter(|(_, b)| b.bed != 0 && which(b)).map(|(_, b)| b.bed).collect();
        beds.into_iter().for_each(|bed| self.wake_bed(bed));
    }

    // шаг

    /// Проходит `time` секунд: в Minecraft это тик, 0,05. За один шаг не больше [`LONGEST`].
    pub fn step(&mut self, time: f32) {
        self.step_within(time, Limit::Count);
    }

    /// Шаг, у которого есть предел.
    pub fn step_within(&mut self, time: f32, limit: Limit) {
        let time = time.min(LONGEST);
        self.ground.limit = limit;
        self.cuts.clear();
        self.hits.clear();
        self.smashed.clear();
        self.cracked.clear();
        self.loose.clear();
        self.broken.clear();
        self.strung.clear();
        self.snapped.clear();
        self.wanted.clear();
        self.stats = Stats { lived: 1.0, ..Stats::default() };
        if !(time > 0.0) {
            return;
        }
        self.clock = self.clock.wrapping_add(1);
        let clock = self.clock;
        self.ground.wear.retain(|_, wear| clock.wrapping_sub(wear.when) < HEAL);
        self.ground.rubble.sweep(clock);
        self.bodies.iter_mut().for_each(|(_, body)| body.begin_tick());
        self.wake_those(Body::stirred);
        self.snap_long();
        let groups = self.gather(time);
        // остались те, кого в этом тике не считают
        self.bodies.iter_mut().for_each(|(_, body)| body.relax());
        self.stats.groups = groups.len() as u32;
        let (ground, groups) = self.pool.run(std::mem::take(&mut self.ground), groups, &mut self.desk);
        self.ground = ground;
        let mut dents = Vec::new();
        for mut group in groups {
            dents.extend(std::mem::take(&mut group.dents));
            self.scatter(group);
        }
        self.wound(dents);
        for (id, body) in self.bodies.iter_mut().filter(|(_, b)| !b.holes.is_empty()) {
            let holes = std::mem::take(&mut body.holes);
            let pieces = if holes.may_split(&body.volume) { loose_pieces(&body.volume) } else { Vec::new() };
            if !pieces.is_empty() {
                self.loose.push((id, pieces));
            }
        }
        self.foresee(time);
    }

    /// Просит рельеф, который понадобится телам через тик: его как раз успеют прислать, и на границе секций никто не встанет.
    fn foresee(&mut self, time: f32) {
        let [bottom, top] = self.settings.heights;
        // кто роет, тому нужна и следующая секция: от неё зависит, как крепко держит порода, см. `Group::hold`
        let digs: BTreeSet<Id> = self.smashed.iter().filter(|s| s.body.is_none()).filter_map(|s| s.by).collect();
        for (id, body) in self.bodies.iter().filter(|(_, b)| b.is_free() && !b.is_being() && !b.held && !b.asleep()) {
            let route = Route::new(body, self.ground.gravity, time).spared(SPARE);
            let (Some(space), Some(girth)) = (route.space(body), route.girth(body)) else { continue };
            let (space, girth) = (wider(space, fine(SKIRT)), girth.wider(SKIRT));
            let [low, high] = around(&space);
            let along = (0..3).fold(0, |best, i| if body.velocity[i].abs() > body.velocity[best].abs() { i } else { best });
            let next = digs.contains(&id).then(|| [0, 1, 2].map(|i| if i == along { body.velocity[i].signum() as i32 } else { 0 }));
            for y in low[1].max(bottom)..=high[1].min(top - 1) {
                for z in low[2]..=high[2] {
                    for x in low[0]..=high[0] {
                        if !girth.needs([x, y, z]) {
                            continue;
                        }
                        for [dx, dy, dz] in std::iter::once([0; 3]).chain(next) {
                            let at = [x + dx, y + dy, z + dz];
                            if (bottom..top).contains(&at[1]) && self.ground.terrain.find(at).is_none() {
                                self.wanted.insert(at);
                            }
                        }
                    }
                }
            }
        }
    }

    /// Переносит поломки и трещины последнего тика в мир.
    fn wound(&mut self, dents: Vec<((Id, [i32; 3]), Wear)>) {
        // один блок рельефа могли сломать две группы сразу
        self.smashed.sort_by_key(|s| (s.body, s.block));
        self.smashed.dedup_by_key(|s| (s.body, s.block));
        for (key, dent) in dents.into_iter().filter(|(_, d)| d.is_seen()) {
            let wear = self.ground.wear.entry(key).or_insert(Wear { taken: 0.0, ..dent });
            let old = if wear.state == dent.state { wear.taken } else { 0.0 };
            *wear = Wear { taken: old + dent.taken, when: self.clock, ..dent };
            let part = (wear.taken / wear.strength).min(1.0);
            self.cracked.push(Cracked { body: (key.0 != 0).then_some(key.0), block: key.1, part });
        }
        for smashed in &self.smashed {
            let of = smashed.body.unwrap_or(0);
            self.ground.wear.remove(&(of, smashed.block));
            self.ground.rubble.add(of, smashed.block, self.clock);
        }
        let holes: Vec<[i32; 3]> = self.smashed.iter().filter(|s| s.body.is_none()).map(|s| s.block).collect();
        if !holes.is_empty() {
            self.ground.terrain.pierce(&holes, &self.ground.blocks, &mut Vec::new());
            let mut places: BTreeMap<[i32; 3], Rows> = BTreeMap::new();
            for hole in &holes {
                let i = cell((hole[0] & 15) as usize, (hole[1] & 15) as usize, (hole[2] & 15) as usize);
                places.entry(hole.map(|c| c >> 4)).or_insert([0; ROWS])[i >> 4] |= 1 << (i & 15);
            }
            places.iter().for_each(|(at, cells)| self.wake_near(*at, cells));
        }
    }

    /// Собирает тела, которые за тик могут встретиться.
    fn gather(&mut self, time: f32) -> Vec<Group> {
        let gravity = self.ground.gravity;
        // места, где тела побывают за тик
        let ids: Vec<Id> = self.bodies.iter().map(|(id, _)| id).collect();
        let mut spaces = Vec::with_capacity(ids.len());
        let mut girths = Vec::with_capacity(ids.len());
        let mut routes = Vec::with_capacity(ids.len());
        for (_, body) in self.bodies.iter() {
            let route = Route::new(body, gravity, time);
            let reach = if body.asleep() { route } else { route.spared(SPARE) };
            spaces.push(reach.space(body).map(|space| wider(space, fine(SKIRT))));
            girths.push(reach.girth(body).map(|girth| girth.wider(SKIRT)));
            routes.push(route);
        }
        let place = |id: Id| ids.binary_search_by_key(&(id as u32), |i| *i as u32).unwrap_or(usize::MAX);
        let active: Vec<bool> = self.bodies.iter().map(|(_, b)| !b.asleep() && !b.held && (b.is_free() || b.velocity != [0.0; 3] || b.spin != [0.0; 3])).collect();

        let kinds: Vec<(Kind, Option<Id>)> = self.bodies.iter().map(|(_, b)| (b.kind, b.being.rides)).collect();
        // тем, кого ведёт игра, друг друга не сдвинуть, а существу — то, на чём оно едет
        let strangers = |i: usize, k: usize| {
            let (a, b) = (kinds[i], kinds[k]);
            a.0 != Kind::Free && b.0 != Kind::Free || a.0 == Kind::Being && a.1 == Some(ids[k]) || b.0 == Kind::Being && b.1 == Some(ids[i])
        };
        // верёвки — тоже узлы: за телами
        let mut root: Vec<usize> = (0..ids.len() + self.cords.len()).collect();
        // спящая группа просыпается только вся
        let mut beds: BTreeMap<u32, usize> = BTreeMap::new();
        for (i, (_, body)) in self.bodies.iter().enumerate() {
            if body.bed != 0 {
                let first = *beds.entry(body.bed).or_insert(i);
                join(&mut root, first, i);
            }
        }
        let mut apart: BTreeSet<(usize, usize)> = BTreeSet::new();
        for (_, joint) in self.joints.iter() {
            if let (Some(a), Some(b)) = (joint.a.body, joint.b.body) {
                let (a, b) = (place(a), place(b));
                join(&mut root, a, b);
                if !joint.collide {
                    apart.insert((a.min(b), a.max(b)));
                }
            }
        }
        // встречи: проход по оси x
        let mut order: Vec<usize> = (0..ids.len()).filter(|&i| spaces[i].is_some()).collect();
        order.sort_by_key(|&i| (spaces[i].map(|s| s[0][0]), i));
        let mut meetings = Vec::new();
        for (n, &i) in order.iter().enumerate() {
            let Some(mine) = &spaces[i] else { continue };
            for &k in &order[n + 1..] {
                let Some(other) = &spaces[k] else { continue };
                if other[0][0] > mine[1][0] {
                    break;
                }
                let close = || girths[i].zip(girths[k]).is_some_and(|(a, b)| a.meets(&b));
                if (active[i] || active[k]) && meet(mine, other) && !strangers(i, k) && close() && !apart.contains(&(i.min(k), i.max(k))) {
                    // тело, которое движет игра, никого не связывает: оно одинаково для всех
                    meetings.push((i.min(k), i.max(k)));
                    join(&mut root, i, k);
                }
            }
        }
        // верёвка связывает тех, за кого закреплена, и тех, мимо кого идёт
        let mut lines = Vec::with_capacity(self.cords.len());
        let mut strays = Vec::with_capacity(self.cords.len());
        for (c, (id, cord)) in self.cords.iter().enumerate() {
            let mut near: Vec<usize> = cord.bodies().map(place).filter(|i| *i != usize::MAX).collect();
            let reach = near.iter().map(|&i| if active[i] { routes[i].spared(SPARE).edge() } else { 0.0 }).fold(0.0, f32::max);
            let (parts, gone) = self.corridor(cord, reach + SKIRT);
            near.extend((0..ids.len()).filter(|&i| {
                let (Some(space), Some(girth)) = (&spaces[i], &girths[i]) else { return false };
                kinds[i].0 != Kind::Being && parts.iter().any(|(own, line)| meet(own, space) && line.meets(girth))
            }));
            near.sort_unstable();
            near.dedup();
            near.iter().for_each(|&i| join(&mut root, ids.len() + c, i));
            let restless = cord.touched || gone != cord.stray || cord.winds(time) || near.iter().any(|&i| active[i]);
            lines.push((id, near, parts, restless));
            strays.push(gone);
        }
        self.cords.iter_mut().zip(strays).for_each(|((_, cord), gone)| cord.stray = gone);
        // Спящую кучу могут разбудить посреди тика. Тогда её телам сразу понадобятся соседи — и те, что тоже спали.
        let live: BTreeSet<usize> = (0..active.len()).filter(|&i| active[i]).chain((0..lines.len()).filter(|&c| lines[c].3).map(|c| ids.len() + c)).map(|i| find(&mut root, i)).collect();
        let light: Vec<bool> = self.bodies.iter().enumerate().map(|(i, (_, b))| b.asleep() && live.contains(&find(&mut root, i))).collect();
        if light.contains(&true) {
            // дальше, чем на этот запас, каждое из двух за тик не уйдёт
            let both = 2.0 * SPARE;
            for (n, &i) in order.iter().enumerate() {
                let Some(mine) = spaces[i].map(|space| wider(space, fine(both))) else { continue };
                for &k in &order[n + 1..] {
                    let Some(other) = &spaces[k] else { continue };
                    if other[0][0] > mine[1][0] {
                        break;
                    }
                    let close = || girths[i].zip(girths[k]).is_some_and(|(a, b)| a.wider(both).meets(&b));
                    if (light[i] || light[k]) && !active[i] && !active[k] && meet(&mine, other) && !strangers(i, k) && close() && !apart.contains(&(i.min(k), i.max(k))) {
                        meetings.push((i.min(k), i.max(k)));
                        join(&mut root, i, k);
                    }
                }
            }
        }
        meetings.sort_unstable();

        let mut groups: Vec<Group> = Vec::new();
        let mut group_of: BTreeMap<usize, usize> = BTreeMap::new();
        for i in 0..ids.len() + lines.len() {
            if active.get(i).copied().unwrap_or_else(|| lines[i - ids.len()].3) {
                let r = find(&mut root, i);
                group_of.entry(r).or_insert_with(|| {
                    // не всем в один тик: после этого группе надо досчитывать
                    let fades = (self.clock as usize + i) % FADES == 0;
                    groups.push(Group { time, fades, ..Group::default() });
                    groups.len() - 1
                });
            }
        }
        let mut seat = vec![(usize::MAX, 0); ids.len()];
        for i in 0..ids.len() {
            let Some(&g) = group_of.get(&find(&mut root, i)) else { continue };
            let (id, group) = (ids[i], &mut groups[g]);
            let Some(slot) = self.bodies.get_mut(id) else { continue };
            // тело уходит в группу целиком; на его месте — пустышка до конца тика
            let mut body = std::mem::replace(slot, Body::new(Kind::Driven, Pose { at: [0; 3], rot: Quat::IDENTITY }));
            for k in 0..body.volume.len() {
                body.volume.prepare(k, &self.ground.blocks);
            }
            seat[i] = (g, group.members.len());
            let (mut waits, mut solid, mut wet) = (body.held, false, false);
            if let (true, Some(space), Some(girth)) = (body.is_free() && !body.held && !body.is_being(), spaces[i], girths[i]) {
                // спящего могут разбудить посреди тика: рельеф под ним нужен сразу
                let more = if body.asleep() { SPARE } else { 0.0 };
                let space = wider(space, fine(more));
                (solid, waits, wet) = self.survey(&space, &girth.wider(more));
                // стена границы держит так же, как рельеф
                solid |= self.ground.walled(&space);
            }
            if solid {
                let memory = self.memory.remove(&(id, 0)).unwrap_or_default();
                group.pairs.push(Pair { a: group.members.len(), b: None, memory, hits: [None; 2] });
            }
            let group = &mut groups[g];
            // подшаг не длиннее, чем позволяет самое быстрое тело группы; тот, кто ждёт мира, стоит, с какой бы скоростью ни летел
            let spin = dot3(&body.spin, &body.spin).sqrt() * time;
            let count = if waits { 0.0 } else { (spin / SWING).ceil().max(if solid { routes[i].strides(STRIDE) } else { 0.0 }) };
            let count = count.min(MOST as f32) as u32;
            group.substeps = group.substeps.max(count).max(if solid { LEAST } else { 2 });
            group.members.push(Member { id, body, waits, route: routes[i].spared(SPARE), meets: solid, wet, sea: Sea::default(), island: u32::MAX });
        }
        for (i, k) in meetings {
            let (g, a) = seat[i];
            let (_, b) = seat[k];
            let group = &mut groups[g];
            // первым — тело, где меньше секций: по ним идёт перебор
            let (len_a, len_b) = (group.members[a].body.volume.len(), group.members[b].body.volume.len());
            let (a, b) = if len_b < len_a { (b, a) } else { (a, b) };
            let memory = self.memory.remove(&(group.members[a].id, group.members[b].id)).unwrap_or_default();
            group.pairs.push(Pair { a, b: Some(b), memory, hits: [None; 2] });
            let count = [(i, seat[i].1), (k, seat[k].1)].map(|(i, seat)| if group.members[seat].waits { 0.0 } else { routes[i].strides(STRIDE) });
            group.substeps = group.substeps.max(count[0].max(count[1]).min(MOST as f32) as u32).max(LEAST);
            group.members[a].meets = true;
            group.members[b].meets = true;
        }
        for (id, joint) in self.joints.iter() {
            let ends = [joint.a.body, joint.b.body].map(|e| e.map(place));
            let Some(&first) = ends.iter().flatten().next() else { continue };
            let (g, _) = seat[first];
            if g != usize::MAX {
                let ends = ends.map(|e| e.map(|i| seat[i].1));
                groups[g].links.push(Link { id, joint: *joint, a: ends[0], b: ends[1], load: [[0.0; 3]; 2], broken: false });
                groups[g].substeps = groups[g].substeps.max(LEAST);
            }
        }
        for (c, (id, near, parts, _)) in lines.into_iter().enumerate() {
            let Some(&g) = group_of.get(&find(&mut root, ids.len() + c)) else { continue };
            let waits = parts.iter().fold(false, |waits, (space, girth)| waits | self.survey(space, girth).1);
            let Some(slot) = self.cords.get_mut(id) else { continue };
            let loose = Tie { body: None, point: [0; 3], cell: None };
            let cord = std::mem::replace(slot, Cord::new([loose; 2], 0.0));
            let ends = cord.hooks.map(|hook| hook.body.map(|body| seat[place(body)].1));
            groups[g].cords.push(Strung::new(id, cord, ends, near.iter().map(|&i| seat[i].1).collect(), waits));
            groups[g].substeps = groups[g].substeps.max(LEAST);
        }
        // память пар, которые разошлись; у спящих остаётся до пробуждения
        let bodies = &self.bodies;
        self.memory.retain(|(a, b), _| {
            let sleeps = |id: Id| id == 0 || bodies.get(id).is_some_and(|b| b.asleep());
            sleeps(*a) && sleeps(*b)
        });
        groups
    }

    /// Есть ли рядом рельеф, не упирается ли место в незагруженный край и есть ли там жидкость.
    fn survey(&mut self, space: &[Point; 2], girth: &Girth) -> (bool, bool, bool) {
        let [low, high] = around(space);
        let [bottom, top] = self.settings.heights;
        let (mut solid, mut waits, mut wet) = (false, false, false);
        for y in low[1].max(bottom)..=high[1].min(top - 1) {
            for z in low[2]..=high[2] {
                for x in low[0]..=high[0] {
                    if !girth.needs([x, y, z]) {
                        continue;
                    }
                    match self.ground.terrain.find([x, y, z]) {
                        Some(index) => {
                            self.ground.terrain.stamp(index, self.clock);
                            wet |= self.ground.terrain.entries()[index].section.any_wet;
                            if self.ground.terrain.entries()[index].bounds.is_some() {
                                self.ground.terrain.prepare(index, &self.ground.blocks);
                                solid = true;
                            }
                        }
                        None => {
                            self.wanted.insert([x, y, z]);
                            waits = true;
                        }
                    }
                }
            }
        }
        (solid, waits, wet)
    }

    /// Возвращает тела из группы и укладывает спать замершие кучи.
    fn scatter(&mut self, mut group: Group) {
        if group.failed {
            // повторять расчёт с теми же данными бесполезно: пусть лежат, пока их не тронут
            self.stats.failed += 1;
            for member in group.members.iter_mut().filter(|m| m.body.is_free()) {
                member.island = 0;
                member.body.quiet = REST;
            }
        }
        let mut quiet: BTreeMap<u32, bool> = BTreeMap::new();
        for member in &group.members {
            if member.island != u32::MAX {
                *quiet.entry(member.island).or_insert(true) &= member.body.quiet >= REST;
            }
        }
        let mut beds: BTreeMap<u32, u32> = BTreeMap::new();
        for (island, quiet) in quiet {
            if quiet {
                beds.insert(island, self.next_bed);
                self.next_bed = self.next_bed.checked_add(1).unwrap_or(1);
            }
        }
        let ids: Vec<Id> = group.members.iter().map(|m| m.id).collect();
        let slept: Vec<bool> = group.members.iter().map(|m| beds.contains_key(&m.island)).collect();
        for mut strung in std::mem::take(&mut group.cords) {
            if strung.held().any(|i| slept[i]) {
                strung.cord.calm = strung.stretch().max(0.0);
            }
            if strung.snapped {
                self.cords.remove(strung.id);
                self.snapped.push((strung.id, strung.cord));
            } else if let Some(slot) = self.cords.get_mut(strung.id) {
                *slot = strung.cord;
                self.strung.push(strung.id);
            }
        }
        for mut member in group.members {
            if let Some(&bed) = beds.get(&member.island) {
                member.body.bed = bed;
                member.body.velocity = [0.0; 3];
                member.body.spin = [0.0; 3];
                member.body.around.wake = Wake::still();
            }
            self.stats.waiting += member.waits as u32;
            if member.body.asleep() {
                self.stats.asleep += 1;
            } else {
                self.stats.awake += 1;
            }
            if let Some(slot) = self.bodies.get_mut(member.id) {
                *slot = member.body;
            }
        }
        for pair in group.pairs.into_iter().filter(|pair| !pair.memory.known.is_empty()) {
            self.memory.insert((ids[pair.a], pair.b.map_or(0, |b| ids[b])), pair.memory);
        }
        for link in group.links {
            if link.broken {
                self.joints.remove(link.id);
                self.broken.push((link.id, link.joint));
            } else if let Some(slot) = self.joints.get_mut(link.id) {
                *slot = link.joint;
            }
        }
        self.hits.extend(group.hits);
        self.smashed.extend(group.smashed);
        self.stats.tally.add(&group.tally);
        if !group.failed && group.tally.substeps < group.substeps {
            self.stats.slowed += 1;
            self.stats.lived = self.stats.lived.min(group.tally.substeps as f32 / group.substeps as f32);
        }
        self.cuts.extend(group.cut.zip(ids.first()).map(|((substeps, round), &group)| Cut { group, substeps, round }));
        self.stats.effort = self.stats.effort.max(group.effort);
    }

    /// Всё, что помнит мир, на ленте снимка.
    pub(crate) fn pass(&mut self, tape: &mut Tape) {
        Whole {
            settings: &mut self.settings,
            ground: &mut self.ground,
            bodies: &mut self.bodies,
            joints: &mut self.joints,
            cords: &mut self.cords,
            memory: &mut self.memory,
            next_bed: &mut self.next_bed,
            clock: &mut self.clock,
        }
        .pass(tape);
    }

    /// Не ссылается ли прочитанное на то, чего нет.
    pub(crate) fn sound(&self) -> bool {
        let known = |id: Id| self.bodies.get(id).is_some();
        self.joints.iter().all(|(_, j)| [j.a.body, j.b.body].into_iter().flatten().all(known) && j.a.body != j.b.body)
            && self.memory.iter().all(|(&(a, b), m)| known(a) && (b == 0 || known(b)) && m.known.len() == m.pushes.len())
            && self.joints.iter().all(|(_, j)| [&j.a, &j.b].into_iter().all(|end| end.turn.is_turn() && inside_world(end.point)))
            && self.bodies.iter().all(|(_, b)| b.sound())
            && self.cords.iter().all(|(_, c)| c.sound() && c.bodies().all(known))
            && self.ground.weights.all().iter().all(|sums| sums.mass <= MAX_BLOCK && sums.in_reach(1 << 10))
            && !self.ground.materials.is_empty()
            && self.settings.heights[0] <= self.settings.heights[1]
    }

    /// Полная энергия движения: для проверок.
    pub fn energy(&self) -> f64 {
        self.bodies.iter().filter(|(_, b)| b.is_free()).map(|(_, b)| b.energy()).sum()
    }

    /// Общий импульс свободных тел.
    pub fn momentum(&self) -> V3 {
        let mut sum = [0.0f64; 3];
        for (_, body) in self.bodies.iter().filter(|(_, b)| b.is_free()) {
            for i in 0..3 {
                sum[i] += body.mass() as f64 * body.velocity[i] as f64;
            }
        }
        sum.map(|c| c as f32)
    }
}

pub(crate) fn wider([low, high]: [Point; 2], by: i64) -> [Point; 2] {
    [low.map(|c| c - by), high.map(|c| c + by)]
}

/// Секции места и блок вокруг него.
pub(crate) fn around(space: &[Point; 2]) -> [[i32; 3]; 2] {
    [space[0].map(|c| ((c - BLOCK) >> (FRAC + 4)) as i32), space[1].map(|c| ((c + BLOCK) >> (FRAC + 4)) as i32)]
}

/// Секции, которые нужны тому, чей это обхват и чья коробка.
fn sections<'a>(space: &[Point; 2], girth: &'a Girth, [bottom, top]: [i32; 2]) -> impl Iterator<Item = [i32; 3]> + 'a {
    let [low, high] = around(space);
    let columns = (low[2]..=high[2]).flat_map(move |z| (low[0]..=high[0]).map(move |x| [x, z]));
    columns.flat_map(move |[x, z]| (low[1].max(bottom)..=high[1].min(top - 1)).map(move |y| [x, y, z])).filter(|at| girth.needs(*at))
}

fn find(root: &mut [usize], mut i: usize) -> usize {
    while root[i] != i {
        root[i] = root[root[i]];
        i = root[i];
    }
    i
}

fn join(root: &mut [usize], a: usize, b: usize) {
    let (a, b) = (find(root, a), find(root, b));
    root[a.max(b)] = a.min(b);
}
