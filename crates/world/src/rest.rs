//! Покой: кто в груде спит, а кто нет.
//!
//! Спящее стоит как скала и почти ничего не стоит, но помнит, с какой силой на него давил каждый сосед. Пока спит и сосед, сила прежняя.
//! Проснулся — решатель ищет её заново в каждом подшаге, и перемена видна.
//!
//! **Малая куча** ([`SMALL`]) засыпает и просыпается только целиком, и будит её любая заметная перемена. Весы, качели и мост из ящиков
//! поэтому ведут себя так, будто не спят вовсе.
//!
//! **В большой** так нельзя: один ящик, который никак не уляжется, не давал бы спать тысяче. Там каждое тело засыпает само, едва полсекунды
//! простоит, а разбудить его может лишь перемена, заметная рядом с тем, что ещё примут его опоры ([`Footing`]):
//!
//! - малую они принимают: тело спит дальше;
//! - набралось заметно — к следующему подшагу проснётся;
//! - резкая — ударили или выбили опору — разбудит сразу, и не только его, а всех, до кого от него можно дойти по спящим. Подшаг решится
//!   заново, уже с ними. Будить их шаг за шагом пробовали: подшаг решался по пять раз и больше, а кончалось тем же.
//!
//! Пока в груде кто-то едет, по частям она не засыпает: уснувшего тут же разбудят. Так что дороже, чем без сна, она не обходится.
//!
//! Цена покою — долг: что тело стерпело, о том не знают те, на ком оно лежит. С долгами груда живёт недолго: скоро её будит сверка
//! ([`World::reckon`]), всю разом, и решатель делит силы по-настоящему. Раздавать долги опорам по расчёту пробовали: тела в груде зажаты со
//! всех сторон, сложить такие силы по одной нельзя, и она не засыпала вовсе.
//!
//! Проснувшийся чувствует весь свой груз, даже если тот спит: силы между ними решатель начинает искать с той, с какой груз на нём лежит
//! ([`Group::burden`]). Поэтому посреди груды может проснуться кто-то один, найти новые силы и уснуть, не тревожа остальных. А не удержит —
//! груз почувствует, что опоры под ним убыло.
//!
//! Плавающему и висящему опереться не на что. Терпят они не больше, чем тело в покое, а что приняли во сне, то при побудке получают
//! скоростью: импульс не теряется. Засыпают они только вместе со всей своей кучей.
//!
//! Связанные шарниром или верёвкой — одно целое: так же засыпают и просыпаются вместе. Силы в шарнирах перед сном ищутся заново, и сосед на
//! ходу их бы испортил.

use crate::body::Body;
use crate::footing::{part, sum, Footing, Props, Push, STILL};
use crate::gather::{find, join, Touching};
use crate::group::{Contact, Desk, Ground, Group, Member, Pair};
use crate::math::blocks3;
use crate::slots::Id;
use crate::watch::{clock, mark, say, Phase};
use crate::world::{Settings, World, CALM, REST};
use kernel::fixed::sub;
use solver::small::{add3, cross, length, scaled};
use std::collections::BTreeMap;
use std::mem::take;

/// Столько тел ещё дёшево разбудить всех сразу.
const SMALL: usize = 64;
/// Какую долю того, что ещё могут принять опоры, спящее в большой груде терпит до сверки. И вдесятеро большая почти ничего не ускоряет.
const FIRM: f32 = 0.05;
/// Больше какой доли перемена застанет врасплох: ждать следующего подшага нельзя.
const SUDDEN: f32 = 0.8;
/// Сколько секунд большая груда живёт с долгом до сверки: надо дать всему улечься. И не меньше стольких на каждое тело: чем груда больше, тем
/// сверка дороже.
const WAIT: f32 = 1.0;
const EACH: f32 = 1.0 / 250.0;
/// Кто во столько раз тяжелее лежащего на нём, тот для него — земля.
const DUST: f32 = 100.0;
/// Трение, при котором опора может принять столько же, сколько уже держит. На льду или на склоне, где трение почти всё занято, принимать
/// нечем.
const GRIPS: f32 = 0.5;
/// Меньшего ускорения, блоков/с², спящее не замечает: за время засыпания оно до заметной скорости не разгонит.
const LOOSE: f32 = CALM / REST;
/// Меньших перемен скорости, блоков/с, и меньших ускорений, блоков/с², посреди подшага не замечает никто. Ускорение чуть слабее тяготения:
/// вынутую опору замечают сразу все, кто на ней стоял.
const JOLT: f32 = 0.1;
const SHARP: f32 = 8.0;
/// Кого разбудил только толчок соседей, тот уже полежал. Не сдвинулся за столько секунд — спит дальше.
const NAP: f32 = 0.1;
/// Рядом с тем, кто движется быстрее, не засыпают: он вот-вот разбудит.
const RESTLESS: f32 = 0.2;
/// По частям груда засыпает, только когда медленнее едет каждый, кто в ней ещё бодр.
const HUSH: f32 = 0.5;
/// Лежит на соседе тот, кого он держит хотя бы под таким углом к отвесу (это косинус), — и пока щель между ними не больше стольких блоков.
const STEEP: f32 = 0.3;
const HANGS: f32 = 1.0 / 128.0;

impl Body {
    /// Лежит ли спящее на том, что само стоит, а не плавает и не висит.
    fn firm(&self) -> bool {
        self.lies && self.stands(&self.footing)
    }

    /// Держат ли его такие опоры хоть сколько-нибудь заметно.
    fn stands(&self, footing: &Footing) -> bool {
        footing.spare * FIRM > LOOSE * self.mass()
    }

    /// На сколько импульс изменит скорость самой быстрой его точки; у силы это ускорение.
    fn jolt(&self, push: &Push) -> f32 {
        let (velocity, spin) = self.answer(push);
        self.pace(&velocity, &spin)
    }

    /// Заметна ли такая перемена силы: поехало бы от неё тело, не держи его ничто?
    fn feels(&self, push: &Push) -> bool {
        *push != STILL && self.jolt(push) > LOOSE
    }

    /// Стерпит ли её тело, если опоры отдадут на неё такую долю того, что ещё могут. Плавающему и висящему отдавать нечего.
    fn bears(&self, push: &Push, part: f32) -> bool {
        if self.firm() { self.footing.load(push) <= part * self.footing.spare } else { !self.feels(push) }
    }

    /// Всё, чем на спящее давят не так, как давили, когда оно засыпало.
    fn debt(&self) -> Push {
        let here = sum(&[self.force, self.torque], &self.load, -1.0);
        sum(&sum(&self.skew, &self.heft, 1.0), &here, 1.0)
    }

    /// Разбудит ли его такая перемена силы.
    pub(crate) fn rouses(&self, change: &Push) -> bool {
        self.is_free() && !self.held && self.feels(change)
    }

    /// Соседа, который давил на спящее с такой силой, больше нет.
    pub(crate) fn lose(&mut self, rest: &Push) {
        self.skew = sum(&self.skew, rest, -1.0);
    }

    /// Прожито `lived` секунд. Стоит ли тело: у потревоженного срок короче, и разогнаться за него оно успело бы меньше.
    pub(crate) fn linger(&mut self, sways: bool, lived: f32) {
        let calm = if self.startled { CALM * NAP / REST } else { CALM };
        let pace = self.pace(&self.velocity, &self.spin);
        self.sworn &= !sways && pace < CALM;
        if !sways && pace < calm {
            self.quiet += lived;
        } else {
            (self.quiet, self.startled) = (0.0, false);
        }
    }

    /// Просыпается.
    pub(crate) fn rise(&mut self) {
        let lies = take(&mut self.lies);
        (self.bed, self.quiet, self.startled, self.sworn, self.owes) = (0, 0.0, false, false, 0.0);
        (self.skew, self.heft) = (STILL, STILL);
        let stir = take(&mut self.stir);
        // лежащему ничего не причитается: сними с него груз, и опора просто нажмёт слабее, а не подбросит его
        if stir != STILL && !lies {
            self.shove(&stir);
        }
    }

    /// Просыпается от того, что рядом что-то переменилось. Кто лежал и ничего не сломал, тот, может быть, и не сдвинется: ему долго стоять
    /// не надо, считая с того, что будет через `left` секунд.
    pub(crate) fn startle(&mut self, left: f32) {
        let lies = self.lies && self.wrecks == 0;
        self.rise();
        if lies {
            (self.quiet, self.startled) = (REST - NAP - left, true);
        }
    }
}

impl Member {
    /// Надо ли помнить, кто и как на него давит: оно спит или может уснуть в конце тика, который длится `tick`.
    fn heeds(&self, tick: f32) -> bool {
        self.body.asleep() || self.moves() && self.body.quiet + tick >= REST
    }

    /// Можно ли на нём уснуть: он лежит сам или стоит в воздухе по воле игры. Бодрый ещё ищет, как лечь, а плавучий качается.
    fn solid(&self) -> bool {
        let sleeps = self.body.asleep() || self.nap.is_some();
        if sleeps { self.body.lies } else { !self.moves() }
    }

    /// Не даст ли этот подшаг спать прямо сейчас.
    fn struck(&self, change: &Push, time: f32, tick: f32) -> bool {
        let force = |time: f32| part(change, 1.0 / time);
        let body = &self.body;
        let hard = || if body.firm() { body.jolt(change) > JOLT.min(SHARP * time) && !body.bears(&force(time), SUDDEN) } else { !body.bears(&force(tick), FIRM) };
        body.asleep() && *change != STILL && hard()
    }

    /// Пора ли спящему проснуться после подшага.
    fn tired(&self, tick: f32) -> bool {
        let body = &self.body;
        let pressed = || {
            // что давило не так в прошлый тик, то за нынешний наберётся заново
            let change = sum(&sum(&body.debt(), &body.heft, -1.0), &body.stir, 1.0 / tick);
            if self.pile.is_some() { body.feels(&change) } else { !body.bears(&change, FIRM) }
        };
        body.asleep() && (body.wrecks > 0 || body.stir != STILL && pressed())
    }
}

impl Settings {
    /// Сколько тел ещё считается малой кучей.
    pub(crate) fn small(&self) -> usize {
        if self.naps { SMALL } else { usize::MAX }
    }
}

impl World {
    /// Начало тика. Спящие, которым давят не так, как давили, помнят, сколько уже терпят. Малая куча просыпается сразу и вся, большая — как
    /// подойдёт срок сверки, а кому уже невмоготу — тот и раньше срока, сам. `place` — место тела по его номеру.
    pub(crate) fn reckon(&mut self, time: f32, place: &impl Fn(Id) -> usize) {
        let (mut beds, mut due) = (Vec::new(), false);
        for (_, body) in self.bodies.iter_mut().filter(|(_, b)| b.asleep() && b.is_free() && !b.held) {
            let debt = body.debt();
            if !body.feels(&debt) {
                body.owes = 0.0;
                continue;
            }
            if !body.bears(&debt, FIRM) {
                beds.push(body.bed);
            }
            let was = body.owes;
            body.owes += time;
            due |= was == 0.0 || (was / WAIT).floor() < (body.owes / WAIT).floor();
        }
        if due {
            let mut root = self.piles(place);
            let roots: Vec<usize> = (0..root.len()).map(|i| find(&mut root, i)).collect();
            // сколько в куче тел и сколько секунд самому старому долгу
            let mut piles = vec![(0, 0.0f32); roots.len()];
            for ((_, body), &root) in self.bodies.iter().zip(&roots) {
                let (size, owes) = piles[root];
                piles[root] = (size + 1, owes.max(body.owes));
            }
            let small = self.settings.small();
            for ((_, body), &root) in self.bodies.iter_mut().zip(&roots).filter(|((_, b), _)| b.asleep()) {
                let (size, owes) = piles[root];
                if owes > 0.0 && (size <= small || owes >= WAIT.max(size as f32 * EACH)) {
                    body.startle(0.0);
                    body.sworn = true;
                    mark("разбудила сверка", 1);
                }
            }
        }
        beds.sort_unstable();
        if !beds.is_empty() {
            mark("невмоготу", beds.len());
            self.wake_beds(&beds, |body| body.startle(0.0));
        }
    }

    /// Кучи: у тел, которые касаются друг друга или связаны, корень общий, см. [`find`]. Кто во столько раз тяжелее лежащего на нём, что его и
    /// не заметит, тот для него — земля, и куч не соединяет.
    pub(crate) fn piles(&self, place: &impl Fn(Id) -> usize) -> Vec<usize> {
        let mut root: Vec<usize> = (0..self.bodies.iter().count()).collect();
        let mass = |id: Id| self.bodies.get(id).filter(|b| b.is_free() && !b.held && !b.is_being()).map(|b| b.mass());
        let mut unite = |a: Id, b: Id| join(&mut root, place(a), place(b));
        for (&(a, b), memory) in self.memory.iter().filter(|(_, memory)| !memory.known.is_empty()) {
            let (Some(one), Some(two)) = (mass(a), mass(b)) else { continue };
            let [on_b, on_a] = memory.lull().props.map(|props| props.hold > 0.0);
            if !(on_b && !on_a && two > DUST * one || on_a && !on_b && one > DUST * two) {
                unite(a, b);
            }
        }
        let joints = self.joints.iter().filter_map(|(_, joint)| Some([joint.a.body?, joint.b.body?]));
        let cords = self.cords.iter().flat_map(|(_, cord)| {
            let bodies: Vec<Id> = cord.bodies().collect();
            bodies.windows(2).map(|pair| [pair[0], pair[1]]).collect::<Vec<_>>()
        });
        for [a, b] in joints.chain(cords).filter(|ends| ends.iter().all(|&id| mass(id).is_some())) {
            unite(a, b);
        }
        root
    }
}

impl Group {
    /// Начало тика: с тем, что переменилось за прошлый, опора справилась. Только висящее и плавающее копит до побудки.
    pub(crate) fn lie(&mut self) {
        for body in self.members.iter_mut().map(|m| &mut m.body).filter(|body| body.firm()) {
            body.stir = STILL;
        }
        self.pairs.iter_mut().filter_map(|pair| pair.lull.as_mut()).for_each(|lull| lull.flow = [STILL; 2]);
        self.forget_rest();
    }

    /// Кто на ходу, тому помнить, что на него давило, незачем.
    fn forget_rest(&mut self) {
        let heeds = |i: Option<usize>| i.is_some_and(|i| self.members[i].heeds(self.time));
        for pair in &mut self.pairs {
            let Some(lull) = &mut pair.lull else { continue };
            match [pair.a.into(), pair.b].map(heeds) {
                [false, false] => pair.lull = None,
                kept => lull.rest.iter_mut().zip(kept).filter(|(_, kept)| !kept).for_each(|(rest, _)| *rest = STILL),
            }
        }
    }

    /// Скорости подшага — вместе с теми, кого он разбудил. `false` — чьих-то соседей в группе нет, и прожить его нельзя.
    pub(crate) fn respond(&mut self, ground: &Ground, desk: &mut Desk, time: f32) -> bool {
        loop {
            self.collide(ground, desk, time);
            let feeling = clock(Phase::Feel);
            self.feel(desk, time);
            let struck: Vec<usize> = (0..desk.changes.len()).filter(|&i| self.members[i].struck(&desk.changes[i], time, self.time)).collect();
            drop(feeling);
            if struck.is_empty() {
                return true;
            }
            say(|| format!("толкнуло {}: {}", struck.len(), self.tell(&struck, |i| part(&desk.changes[i], 1.0 / time))));
            mark("толкнуло", struck.len());
            self.lift(&self.along(&struck, true), self.time);
            if self.halted {
                say(|| "дошло до края: подшаг брошен".to_owned());
                return false;
            }
            self.touch(ground, desk, time, false);
        }
    }

    /// Кто из двух спит на другом, а тот — нет: первый (0) или второй (1).
    fn rides(&self, pair: &Pair) -> Option<usize> {
        let ends = [(pair.a, pair.b?), (pair.b?, pair.a)];
        ends.into_iter().zip(&pair.lull.as_ref()?.rest).position(|((i, on), [force, _])| {
            let on = &self.members[on];
            self.members[i].body.asleep() && on.moves() && !on.body.is_being() && force[1] > STEEP * length(force)
        })
    }

    /// Груз тех, кто спит на бодрых: каждому касанию — его доля, и с неё решатель начнёт. Как она делилась между ними в прошлый раз, помнят
    /// касания, а чего недостаёт до нынешнего груза, делится по плечам. Иначе бодрый не узнал бы, что на него легло ещё: силе между двумя
    /// неподвижными взяться неоткуда.
    pub(crate) fn burden(&self, desk: &mut Desk, time: f32) {
        let Desk { contacts, olds, .. } = desk;
        for same in contacts.chunk_by_mut(|x, y| x.pair == y.pair) {
            same.iter_mut().for_each(|c| c.weight = None);
            let pair = &self.pairs[same[0].pair];
            let Some(side) = self.rides(pair) else { continue };
            let (at, old) = (self.members[if side == 0 { same[0].a } else { same[0].b.unwrap_or(same[0].a) }].body.at, olds[same[0].pair].time);
            let scale = if old > 0.0 { time / old } else { 0.0 } * [1.0, -1.0][side];
            let known = |c: &Contact| if c.gap > HANGS { [0.0; 3] } else { scaled(&c.start, scale) };
            let (mut all, mut left) = (Props::default(), part(&pair.lull().rest[side], time));
            for c in same.iter() {
                let (push, arm) = (known(c), blocks3(sub(c.point, at)));
                left = sum(&left, &[push, cross(&arm, &push)], -1.0);
                all.add(push[1].max(0.0), &arm);
            }
            // не на чем: касания новые или между ними уже щель. Такой проснётся сам
            if !(all.hold > 0.0) {
                continue;
            }
            let split = all.whole().split(&left);
            for c in same {
                let push = known(c);
                let mut one = Props::default();
                one.add(push[1].max(0.0), &blocks3(sub(c.point, at)));
                c.weight = Some(scaled(&add3(&push, &one.share(all.hold, &split)[0]), [1.0, -1.0][side]));
            }
        }
    }

    /// Как за подшаг переменилось давление на каждого спящего и с какой силой давят друг на друга те, кому надо это помнить.
    fn feel(&self, desk: &mut Desk, time: f32) {
        let Desk { changes, presses, contacts, .. } = desk;
        presses.clear();
        changes.clear();
        let heeds = |m: &Member| m.heeds(self.time);
        if !self.members.iter().any(heeds) {
            return;
        }
        for same in contacts.chunk_by(|x, y| x.pair == y.pair) {
            let (a, Some(b)) = (same[0].a, same[0].b) else { continue };
            let ends = [&self.members[a], &self.members[b]];
            if !ends.iter().any(|m| m.moves()) || !ends.iter().any(|m| heeds(m)) {
                continue;
            }
            let mut press = [STILL; 2];
            for c in same.iter().filter(|c| c.touches) {
                let push = add3(&scaled(&c.normal, c.load), &c.drag);
                for ((press, end), sign) in press.iter_mut().zip(ends).zip([1.0, -1.0]) {
                    let push = scaled(&push, sign);
                    *press = sum(press, &[push, cross(&blocks3(sub(c.point, end.body.at)), &push)], 1.0);
                }
            }
            presses.push((same[0].pair, press));
        }
        changes.resize(self.members.len(), STILL);
        let mut found = presses.iter().peekable();
        for (p, pair) in self.pairs.iter().enumerate() {
            let press = found.next_if(|(pair, _)| *pair == p).map_or([STILL; 2], |(_, press)| *press);
            let Some(b) = pair.b else { continue };
            for (side, i, other) in [(0, pair.a, b), (1, b, pair.a)] {
                if self.members[i].body.asleep() && self.members[other].moves() {
                    changes[i] = sum(&changes[i], &sum(&press[side], &pair.lull().rest[side], -time), 1.0);
                }
            }
        }
    }

    /// Эти спящие и те, кого будят с ними заодно: малую кучу — всегда целиком, а от резкого толчка просыпаются и все, до кого от толкнутого
    /// можно дойти по спящим. За бодрых и за край он сам не идёт: дойдёт туда сила — её там почувствуют.
    fn along(&self, struck: &[usize], hard: bool) -> Vec<usize> {
        let mut near: Vec<usize> = (0..self.members.len()).collect();
        let sleeps = |i: usize| self.members[i].body.asleep() && !self.members[i].edge;
        for pair in self.pairs.iter().filter(|pair| hard && !pair.memory.known.is_empty()) {
            if let Some(b) = pair.b.filter(|&b| sleeps(pair.a) && sleeps(b)) {
                join(&mut near, pair.a, b);
            }
        }
        let mut firsts = BTreeMap::new();
        for (i, member) in self.members.iter().enumerate().filter(|(_, m)| m.body.asleep()) {
            if let Some(pile) = member.pile {
                join(&mut near, *firsts.entry(pile).or_insert(i), i);
            }
        }
        let mut called = vec![false; near.len()];
        struck.iter().for_each(|&i| called[find(&mut near, i)] = true);
        (0..near.len()).filter(|&i| self.members[i].body.asleep() && called[find(&mut near, i)]).collect()
    }

    /// Подшаг прожит. К следующему проснётся тот, кому давят не так, как во сне, дольше, чем он терпит, и тот, у кого что-то сломалось.
    pub(crate) fn tire(&mut self, desk: &Desk) {
        let _clock = clock(Phase::Feel);
        for (pair, press) in &desk.presses {
            for (flow, press) in self.pairs[*pair].lull.get_or_insert_default().flow.iter_mut().zip(press) {
                *flow = sum(flow, press, 1.0);
            }
        }
        for (member, change) in self.members.iter_mut().zip(&desk.changes).filter(|(m, _)| m.body.asleep()) {
            member.body.stir = sum(&member.body.stir, change, 1.0);
        }
        let woken: Vec<usize> = (0..self.members.len()).filter(|&i| self.members[i].tired(self.time)).collect();
        if !woken.is_empty() {
            mark("давит не так", woken.len());
            say(|| format!("давит не так {}: {}", woken.len(), self.tell(&woken, |i| part(&self.members[i].body.stir, 1.0 / self.time))));
            self.lift(&self.along(&woken, false), self.time);
        }
    }

    /// Для наблюдателя: на кого, насколько не так давит и сколько ещё приняли бы опоры, блоков/с².
    fn tell(&self, who: &[usize], change: impl Fn(usize) -> Push) -> String {
        let one = |&i: &usize| {
            let Member { id, body, edge, .. } = &self.members[i];
            let load = if body.firm() { body.footing.load(&change(i)) / body.mass() } else { body.jolt(&change(i)) };
            format!("{} {load:.2} из {:.2}{}", *id as u32, body.footing.spare / body.mass(), if *edge { " (край)" } else { "" })
        };
        who.iter().take(8).map(one).collect::<Vec<_>>().join(", ")
    }

    /// Будит этих и всех, с кем они связаны намертво. До конца тика — `left` секунд.
    fn lift(&mut self, who: &[usize], left: f32) {
        self.rouse(who.iter().map(|&i| self.members[i].body.bed).collect(), |body| body.startle(left));
    }

    /// Будит всех, чьи это номера.
    pub(crate) fn lift_beds(&mut self, beds: Vec<u32>) {
        self.rouse(beds, Body::rise);
    }

    fn rouse(&mut self, mut beds: Vec<u32>, up: impl Fn(&mut Body)) {
        if beds.is_empty() {
            return;
        }
        beds.sort_unstable();
        for member in self.members.iter_mut().filter(|m| m.body.asleep() && beds.binary_search(&m.body.bed).is_ok()) {
            up(&mut member.body);
            // ни соседей его, ни земли под ним здесь нет: дальше — только в следующем тике, вместе с ними
            self.halted |= member.edge;
        }
        self.forget_rest();
    }

    /// Решает, кто уснёт. У кого [`Member::nap`] одинаков, те и проснутся только вместе. Прожито `done` подшагов по `time` секунд.
    pub(crate) fn doze(&mut self, ground: &Ground, desk: &Desk, time: f32, done: u32) {
        let _clock = clock(Phase::Doze);
        let ready = |m: &Member| m.moves() && m.body.quiet >= REST;
        if !self.members.iter().any(ready) {
            return;
        }
        let count = self.members.len();
        // номер кучи — её первое тело; разбуженный в самом конце ни в какую ещё не попал
        let island: Vec<usize> = self.members.iter().enumerate().map(|(i, m)| if m.island == u32::MAX { i } else { m.island as usize }).collect();
        let (mut unit, tied) = self.ties();
        let near = self.lean(desk, time);
        // куча, где стоят все, засыпает целиком, даже если она плавает или висит
        let (mut calm, mut crowd, mut fastest) = (vec![true; count], vec![0; count], vec![0.0f32; count]);
        for (i, member) in self.members.iter().enumerate().filter(|(_, m)| m.moves()) {
            calm[island[i]] &= ready(member);
            crowd[island[i]] += 1;
            fastest[island[i]] = fastest[island[i]].max(member.body.pace(&member.body.velocity, &member.body.spin));
        }
        let mut fits = vec![true; count];
        for (i, member) in self.members.iter().enumerate().filter(|(_, m)| m.moves()) {
            fits[find(&mut unit, i)] &= ready(member) && !near[i] && calm[island[i]];
        }
        let mut alone: Vec<usize> = (0..count).filter(|&i| ready(&self.members[i]) && !near[i] && !tied[i] && !self.members[i].wet).collect();
        for i in 0..count {
            let unit = find(&mut unit, i);
            if self.members[i].moves() && fits[unit] {
                self.members[i].nap = Some(unit as u32);
            }
        }
        // остальные засыпают по одному, снизу вверх: каждому нужно на чём лежать
        alone.sort_by_key(|&i| (self.members[i].body.at[1], i));
        let touching = Touching::new(count, self.pairs.iter().map(|pair| [Some(pair.a), pair.b]));
        let props = |members: &[Member], i: usize, solid: bool| {
            let mut all = Props::default();
            for pair in touching.of(i).iter().map(|&p| &self.pairs[p]) {
                let (props, on) = if pair.a == i { (&pair.lull().props[0], pair.b) } else { (&pair.lull().props[1], Some(pair.a)) };
                if !solid || on.is_none_or(|on| members[on].solid()) {
                    all.join(props, 1.0);
                }
            }
            all.whole()
        };
        // а малая куча по частям не спит: в ней важно только, кто из уснувших лежит
        alone.retain(|&i| self.members[i].nap.is_some() || crowd[island[i]] > ground.small && fastest[island[i]] < HUSH);
        while !alone.is_empty() {
            let last = alone.len();
            alone.retain(|&i| {
                let lies = self.members[i].body.stands(&props(&self.members, i, true));
                if lies {
                    let member = &mut self.members[i];
                    member.body.lies = true;
                    member.nap.get_or_insert(i as u32);
                }
                !lies
            });
            if alone.len() == last {
                break;
            }
        }
        for i in 0..count {
            let member = &self.members[i];
            if !member.edge && (member.body.asleep() || member.nap.is_some()) {
                self.members[i].body.footing = props(&self.members, i, false);
            }
        }
        for pair in &mut self.pairs {
            let (Some(b), Some(lull)) = (pair.b, &mut pair.lull) else { continue };
            for ((i, other), (rest, flow)) in [(pair.a, b), (b, pair.a)].into_iter().zip(lull.rest.iter_mut().zip(&lull.flow)) {
                if self.members[i].nap.is_none() && self.members[other].nap.is_none() {
                    continue;
                }
                let press = part(flow, 1.0 / (time * done as f32));
                // кто спал и раньше, тот помнит, что засыпал под этим соседом не с такой силой
                let sworn = self.members[other].body.sworn;
                let body = &mut self.members[i].body;
                if body.asleep() && !sworn {
                    body.skew = sum(&sum(&body.skew, &press, 1.0), rest, -1.0);
                }
                *rest = press;
            }
        }
        mark("уснуло", self.members.iter().filter(|m| m.nap.is_some()).count());
        say(|| format!("уснули {}", self.members.iter().filter(|m| m.nap.is_some()).count()));
    }

    /// Сколько прибавили спящим те, кто рядом не спит: в среднем за прожитое, `lived` секунд.
    pub(crate) fn weigh(&mut self, lived: f32) {
        self.members.iter_mut().for_each(|m| m.body.heft = STILL);
        for pair in &self.pairs {
            let (Some(b), Some(lull)) = (pair.b, &pair.lull) else { continue };
            for (side, i, other) in [(0, pair.a, b), (1, b, pair.a)] {
                let by = &self.members[other];
                if self.members[i].body.asleep() && by.moves() && by.nap.is_none() && !by.body.sworn {
                    let body = &mut self.members[i].body;
                    body.heft = sum(&sum(&body.heft, &lull.flow[side], 1.0 / lived), &lull.rest[side], -1.0);
                }
            }
        }
    }

    /// Кто с кем уснёт и проснётся только вместе — лес с корнями, см. [`find`], — и кто вообще с кем-то связан.
    fn ties(&self) -> (Vec<usize>, Vec<bool>) {
        let count = self.members.len();
        let mut unit: Vec<usize> = (0..count).collect();
        let mut tied = vec![false; count];
        let links = self.links.iter().filter(|link| !link.broken).map(|link| [link.a, link.b].into_iter().flatten().collect::<Vec<_>>());
        for ends in links.chain(self.cords.iter().filter(|s| !s.snapped).map(|strung| strung.ties().collect())) {
            ends.iter().for_each(|&i| tied[i] = true);
            let mut free = ends.iter().copied().filter(|&i| self.members[i].moves());
            let Some(first) = free.next() else { continue };
            for i in free {
                join(&mut unit, first, i);
            }
        }
        (unit, tied)
    }

    /// Запоминает, на чём держится каждое из двух в парах, которые сейчас решались. Отвечает, у кого из бодрых сосед ещё на ходу.
    fn lean(&mut self, desk: &Desk, time: f32) -> Vec<bool> {
        let mut near = vec![false; self.members.len()];
        for pair in &mut self.pairs {
            if let Some(lull) = pair.lull.as_mut().filter(|_| [Some(pair.a), pair.b].into_iter().flatten().any(|i| self.members[i].moves())) {
                lull.props = Default::default();
            }
        }
        let heeds: Vec<bool> = self.members.iter().map(|m| m.heeds(self.time)).collect();
        for same in desk.contacts.chunk_by(|x, y| x.pair == y.pair) {
            let ends = [Some(same[0].a), same[0].b];
            if !ends.into_iter().flatten().any(|i| self.members[i].moves()) || !same.iter().any(|c| c.touches) {
                continue;
            }
            let lull = &mut self.pairs[same[0].pair].lull;
            for c in same.iter().filter(|c| c.touches && c.load > 0.0) {
                // опора — тот, кто снизу: кто лежит сверху, груза не примет
                let up = c.normal[1] * c.load + c.drag[1];
                let side = (up < 0.0) as usize;
                if let Some(i) = ends[side].filter(|&i| up != 0.0 && heeds[i]) {
                    // не больше, чем он держит, и только тем трением, которое пока не занято
                    let hold = c.load.min((c.friction * c.load - length(&c.drag)) / GRIPS).max(0.0) / time;
                    lull.get_or_insert_default().props[side].add(hold, &blocks3(sub(c.point, self.members[i].body.at)));
                }
            }
            if let [Some(a), Some(b)] = ends {
                for (i, other) in [(a, b), (b, a)] {
                    let (velocity, spin) = self.members[other].own_speed();
                    near[i] |= self.members[i].moves() && self.members[other].body.pace(&velocity, &spin) > RESTLESS;
                }
            }
        }
        near
    }
}
