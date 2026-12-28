//! Кого считать вместе: сбор групп перед расчётом и возврат тел после него.
//!
//! В группе — все, кто за тик может встретиться, и всё, что с ними связано. Спящие тоже нужны: бодрому — чтобы о них опереться, а им самим —
//! на случай, если толчок дойдёт и до них. Поэтому у спящего, которого могут разбудить, в группе лежат и его соседи. Вокруг медленных это
//! [`STEPS`] шагов: дальше толчок делится на слишком многих. Рядом с быстрым берётся вся груда. А если и этого не хватило, группа
//! останавливается раньше конца тика и в следующем берёт больше, см. [`crate::rest`].

use crate::body::{Body, Kind};
use crate::cord::{Cord, Hook as Tie, Strung};
use crate::girth::Girth;
use crate::group::{Cut, Group, Link, Lull, Member, Pair, STRIDE, SWING};
use crate::math::fine;
use crate::medium::{Sea, Wake};
use crate::footing::STILL;
use crate::route::Route;
use crate::slots::Id;
use crate::walk::meet;
use crate::watch::{clock, Phase};
use crate::world::{around, wider, World, FADES, LEAST, MOST, SKIRT, SPARE};
use kernel::fixed::Point;
use kernel::rot::{Pose, Quat};
use solver::small::dot3;
use std::cell::OnceCell;
use std::collections::{BTreeMap, BTreeSet};

/// Столько шагов по спящим соседям берётся вокруг медленных.
const STEPS: u32 = 3;
/// Кто быстрее, блоков/с, тот уже не толкает, а бьёт: такой толчок может дойти куда угодно.
const LIVELY: f32 = 0.5;

/// Кто с кем связан: номера связей каждого лежат подряд.
pub(crate) struct Touching {
    from: Vec<usize>,
    ties: Vec<usize>,
}

impl Touching {
    /// `ties` — кто на концах каждой связи; второго может и не быть.
    pub fn new(count: usize, ties: impl Iterator<Item = [Option<usize>; 2]> + Clone) -> Touching {
        let ends = ties.enumerate().flat_map(|(tie, ends)| ends.into_iter().flatten().map(move |i| (i, tie)));
        let mut from = vec![0; count + 1];
        ends.clone().for_each(|(i, _)| from[i + 1] += 1);
        (0..count).for_each(|i| from[i + 1] += from[i]);
        let (mut list, mut next) = (vec![0; from[count]], from.clone());
        for (i, tie) in ends {
            list[next[i]] = tie;
            next[i] += 1;
        }
        Touching { from, ties: list }
    }

    pub fn of(&self, i: usize) -> &[usize] {
        &self.ties[self.from[i]..self.from[i + 1]]
    }
}

/// Сравнивает каждого из `first` с каждым, чья коробка с запасом `spare` пересеклась с его, а остальных между собой — нет. `order` — все, кто
/// участвует, от меньших x к большим.
fn sweep(order: impl Iterator<Item = usize>, spaces: &[Option<[Point; 2]>], first: &[bool], spare: i64, mut each: impl FnMut(usize, usize)) {
    let (mut main, mut rest): (Vec<usize>, Vec<usize>) = Default::default();
    for i in order {
        let Some(mine) = spaces[i].map(|space| wider(space, spare)) else { continue };
        let open = |k: &usize| spaces[*k].is_some_and(|space| space[1][0] >= mine[0][0]);
        main.retain(open);
        if first[i] {
            rest.retain(open);
        }
        for &k in main.iter().chain(if first[i] { &rest[..] } else { &[] }) {
            if spaces[k].is_some_and(|other| meet(&mine, &other)) {
                each(i.min(k), i.max(k));
            }
        }
        if first[i] { main.push(i) } else { rest.push(i) }
    }
}

impl World {
    /// Собирает тела, которые за тик могут встретиться.
    pub(crate) fn gather(&mut self, time: f32) -> Vec<Group> {
        let _clock = clock(Phase::Gather);
        self.jog();
        let ids: Vec<Id> = self.bodies.iter().map(|(id, _)| id).collect();
        let mut seats = vec![usize::MAX; ids.last().map_or(0, |id| *id as u32 as usize + 1)];
        ids.iter().enumerate().for_each(|(i, id)| seats[*id as u32 as usize] = i);
        let place = |id: Id| seats.get(id as u32 as usize).copied().unwrap_or(usize::MAX);
        self.reckon(time, &place);
        let active: Vec<bool> = self.bodies.iter().map(|(_, body)| body.goes()).collect();
        if !active.contains(&true) && self.cords.iter().next().is_none() {
            return Vec::new();
        }

        // места, где тела побывают за тик
        let bodies: Vec<&Body> = self.bodies.iter().map(|(_, body)| body).collect();
        let routes: Vec<Route> = bodies.iter().map(|body| Route::new(body, self.ground.gravity, time)).collect();
        let reach = |i: usize| if bodies[i].asleep() { routes[i] } else { routes[i].spared(SPARE) };
        let spaces: Vec<Option<[Point; 2]>> = (0..ids.len()).map(|i| reach(i).space(bodies[i]).map(|space| wider(space, fine(SKIRT)))).collect();
        let girths: Vec<OnceCell<Option<Girth>>> = vec![OnceCell::new(); ids.len()];
        let girth = |i: usize| *girths[i].get_or_init(|| reach(i).girth(bodies[i]).map(|girth| girth.wider(SKIRT)));

        // тем, кого ведёт игра, друг друга не сдвинуть, а существу — то, на чём оно едет
        let strangers = |i: usize, k: usize| {
            let rides = |one: usize, on: usize| bodies[one].is_being() && bodies[one].being.rides == Some(ids[on]);
            bodies[i].kind != Kind::Free && bodies[k].kind != Kind::Free || rides(i, k) || rides(k, i)
        };
        // верёвки — тоже узлы: за телами
        let mut root: Vec<usize> = (0..ids.len() + self.cords.len()).collect();
        let mut apart: BTreeSet<(usize, usize)> = BTreeSet::new();
        // связанные намертво и просыпаются вместе
        let mut bonds = Vec::new();
        // соединённые с миром, которым велено с ним не сталкиваться
        let mut through: BTreeSet<usize> = BTreeSet::new();
        for (_, joint) in self.joints.iter() {
            match (joint.a.body.map(place), joint.b.body.map(place)) {
                (Some(a), Some(b)) => {
                    join(&mut root, a, b);
                    bonds.push((a, b));
                    if !joint.collide {
                        apart.insert((a.min(b), a.max(b)));
                    }
                }
                (Some(one), None) | (None, Some(one)) if !joint.collide => _ = through.insert(one),
                _ => {}
            }
        }
        let close = |i: usize, k: usize, spare: f32| {
            !strangers(i, k) && girth(i).zip(girth(k)).is_some_and(|(a, b)| a.wider(spare).meets(&b)) && !apart.contains(&(i, k))
        };
        let mut order: Vec<usize> = (0..ids.len()).filter(|&i| spaces[i].is_some()).collect();
        order.sort_by_key(|&i| (spaces[i].map(|s| s[0][0]), i));
        let mut meetings = Vec::new();
        sweep(order.iter().copied(), &spaces, &active, 0, |i, k| {
            if close(i, k, 0.0) {
                meetings.push((i, k));
            }
        });
        meetings.iter().for_each(|&(i, k)| join(&mut root, i, k));

        // верёвка связывает тех, за кого закреплена, и тех, мимо кого идёт
        let mut lines = Vec::with_capacity(self.cords.len());
        let mut strays = Vec::with_capacity(self.cords.len());
        for (c, (id, cord)) in self.cords.iter().enumerate() {
            let mut near: Vec<usize> = cord.bodies().map(place).filter(|i| *i != usize::MAX).collect();
            bonds.extend(near.windows(2).map(|pair| (pair[0], pair[1])));
            let reach = near.iter().map(|&i| if active[i] { routes[i].spared(SPARE).edge() } else { 0.0 }).fold(0.0, f32::max);
            let (parts, gone) = self.corridor(cord, reach + SKIRT);
            near.extend((0..ids.len()).filter(|&i| {
                let Some(space) = &spaces[i] else { return false };
                !bodies[i].is_being() && parts.iter().any(|(own, line)| meet(own, space) && girth(i).is_some_and(|girth| line.meets(&girth)))
            }));
            near.sort_unstable();
            near.dedup();
            near.iter().for_each(|&i| join(&mut root, ids.len() + c, i));
            let restless = cord.touched || gone != cord.stray || cord.winds(time) || near.iter().any(|&i| active[i]);
            lines.push((id, near, parts, restless));
            strays.push(gone);
        }

        let (light, piles) = self.light(&bodies, &active, &meetings, &lines.iter().filter(|line| line.3).flat_map(|line| line.1.iter().copied()).collect::<Vec<_>>(), &bonds, place);
        if light.contains(&true) {
            // дальше, чем на этот запас, каждое из двух за тик не уйдёт
            let both = 2.0 * SPARE;
            sweep(order.iter().copied().filter(|&i| !active[i]), &spaces, &light, fine(both), |i, k| {
                if close(i, k, both) {
                    meetings.push((i, k));
                    join(&mut root, i, k);
                }
            });
        }
        meetings.sort_unstable();
        let girths: Vec<Option<Girth>> = (0..ids.len()).map(|i| if active[i] || light[i] { girth(i) } else { None }).collect();
        self.cords.iter_mut().zip(strays).for_each(|((_, cord), gone)| cord.stray = gone);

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
            let edge = body.asleep() && !light[i];
            let (mut waits, mut solid, mut wet) = (body.held, false, false);
            if let (true, Some(space), Some(girth)) = (body.is_free() && !body.held && !body.is_being() && !edge, spaces[i], girths[i]) {
                // спящего могут разбудить посреди тика: рельеф под ним нужен сразу
                let more = if body.asleep() { SPARE } else { 0.0 };
                let space = wider(space, fine(more));
                (solid, waits, wet) = self.survey(&space, &girth.wider(more));
                solid &= !through.contains(&i);
                // стена границы держит так же, как рельеф, и всякого
                solid |= self.ground.walled(&space);
            }
            if solid {
                let memory = self.memory.remove(&(id, 0)).unwrap_or_default();
                group.pairs.push(Pair::new(group.members.len(), None, memory));
            }
            let group = &mut groups[g];
            // подшаг не длиннее, чем позволяет самое быстрое тело группы; тот, кто ждёт мира, стоит, с какой бы скоростью ни летел
            let spin = dot3(&body.spin, &body.spin).sqrt() * time;
            let count = if waits { 0.0 } else { (spin / SWING).ceil().max(if solid { routes[i].strides(STRIDE) } else { 0.0 }) };
            let count = count.min(MOST as f32) as u32;
            group.substeps = group.substeps.max(count).max(if solid { LEAST } else { 2 });
            group.members.push(Member { id, body, waits, route: routes[i].spared(SPARE), meets: solid, wet, sea: Sea::default(), island: u32::MAX, edge, pile: piles.get(i).copied().flatten(), nap: None });
        }
        for (i, k) in meetings {
            let (g, a) = seat[i];
            let (_, b) = seat[k];
            let group = &mut groups[g];
            // первым — тело, где меньше секций: по ним идёт перебор
            let (len_a, len_b) = (group.members[a].body.volume.len(), group.members[b].body.volume.len());
            let (a, b) = if len_b < len_a { (b, a) } else { (a, b) };
            let memory = self.memory.remove(&(group.members[a].id, group.members[b].id)).unwrap_or_default();
            group.pairs.push(Pair::new(a, Some(b), memory));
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
                groups[g].links.push(Link { id, joint: *joint, a: ends[0], b: ends[1], load: [[0.0; 3]; 2], tight: false, broken: false });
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
        // Осталась память тех, кого в группах рядом не оказалось. Кто не двигался, тому она ещё пригодится. А если один из двух ушёл — его
        // перенесли или он отъехал, а спящий и не заметил, — то больше он на него не давит.
        let deserted = &mut self.deserted;
        self.memory.retain(|&(a, b), memory| {
            let stays = |id: Id| id == 0 || !active[place(id)];
            let both = stays(a) && stays(b);
            let Lull { rest, props, .. } = memory.lull();
            deserted.extend([0, 1].map(|side| ([a, b][side], rest[side], props[side].hold > 0.0)).into_iter().filter(|_| !both));
            both
        });
        groups
    }

    /// Будит тех, кого игра тронула через других: держит их за шарнир тот, кто поехал, или спят они на том, что не движется само, но
    /// переставлено или лишилось блоков. Кого касается движущийся, тот заметит это и так.
    fn jog(&mut self) {
        let touched: Vec<Id> = self.bodies.iter_mut().filter_map(|(id, body)| (std::mem::take(&mut body.touched) && !body.goes()).then_some(id)).collect();
        let goes = |id: Id| self.bodies.get(id).is_some_and(|body| body.goes()) || touched.contains(&id);
        let pairs = self.joints.iter().filter_map(|(_, joint)| Some((joint.a.body?, joint.b.body?)));
        let mut jogged: Vec<Id> = pairs.flat_map(|(a, b)| [(a, b), (b, a)]).filter(|&(by, _)| goes(by)).map(|(_, id)| id).collect();
        if !touched.is_empty() {
            let leans = self.memory.iter().flat_map(|(&(a, b), memory)| [(b, a, memory.lull().rest[0]), (a, b, memory.lull().rest[1])]);
            jogged.extend(leans.filter(|(on, _, rest)| *rest != STILL && touched.contains(on)).map(|(_, id, _)| id));
        }
        jogged.retain(|&id| self.bodies.get(id).is_some_and(|body| body.asleep()));
        jogged.into_iter().for_each(|id| self.wake(id));
    }

    /// Кого из спящих за этот тик могут разбудить: тех, рядом с кем кто-то движется, и соседей вокруг них. `pulled` — кого может потянуть
    /// верёвка, `bonds` — кто с кем связан намертво. Второй ответ — кто в какой из малых куч: их будят только целиком.
    fn light(&self, bodies: &[&Body], active: &[bool], meetings: &[(usize, usize)], pulled: &[usize], bonds: &[(usize, usize)], place: impl Fn(Id) -> usize) -> (Vec<bool>, Vec<Option<u32>>) {
        // удар передаётся и через бодрых: кто связан с быстрым, тот и сам быстрый
        let mut warm: Vec<usize> = (0..bodies.len()).collect();
        meetings.iter().chain(bonds).filter(|&&(i, k)| active[i] && active[k]).for_each(|&(i, k)| join(&mut warm, i, k));
        let mut lively = vec![false; bodies.len()];
        for (i, body) in bodies.iter().enumerate().filter(|(i, _)| active[*i]) {
            // Кто стоит как вкопанный, того только что разбудили или поставили: что с ним будет, ещё неизвестно, и разбудить оно может всех.
            let fresh = body.quiet == 0.0 && body.velocity == [0.0; 3] && body.spin == [0.0; 3] && !body.is_being();
            if fresh || body.pace(&body.velocity, &body.spin) > LIVELY {
                lively[find(&mut warm, i)] = true;
            }
        }
        // сколько шагов ещё осталось тому, до кого дошли
        let mut left = vec![0u32; bodies.len()];
        let mut found: Vec<usize> = Vec::new();
        let reach = |left: &mut Vec<u32>, found: &mut Vec<usize>, i: usize, steps: u32| {
            if bodies[i].asleep() && left[i] < steps {
                left[i] = steps;
                found.push(i);
            }
        };
        for (one, other) in meetings.iter().flat_map(|&(i, k)| [(i, k), (k, i)]).filter(|&(one, _)| active[one]) {
            let steps = if lively[find(&mut warm, one)] { u32::MAX } else { STEPS };
            reach(&mut left, &mut found, other, steps);
        }
        pulled.iter().for_each(|&i| reach(&mut left, &mut found, i, STEPS));
        if found.is_empty() {
            return (vec![false; bodies.len()], Vec::new());
        }
        let mut root = self.piles(&place);
        let mut size = vec![0; bodies.len()];
        (0..bodies.len()).for_each(|i| size[find(&mut root, i)] += 1);
        let piles: Vec<Option<u32>> = (0..bodies.len()).map(|i| find(&mut root, i)).map(|root| (size[root] <= self.settings.small()).then_some(root as u32)).collect();
        let mut called = vec![false; bodies.len()];
        found.iter().filter_map(|&i| piles[i]).for_each(|pile| called[pile as usize] = true);
        (0..bodies.len()).filter(|&i| piles[i].is_some_and(|pile| called[pile as usize])).for_each(|i| reach(&mut left, &mut found, i, STEPS));
        let sleeps = |i: usize| i != usize::MAX && bodies[i].asleep();
        let ties: Vec<(usize, usize)> = self.memory.iter().filter(|((_, b), memory)| *b != 0 && !memory.known.is_empty()).map(|((a, b), _)| (place(*a), place(*b))).filter(|&(a, b)| sleeps(a) && sleeps(b)).collect();
        let touching = Touching::new(bodies.len(), ties.iter().map(|&(a, b)| [Some(a), Some(b)]));
        let bonds: Vec<(usize, usize)> = bonds.iter().copied().filter(|&(a, b)| sleeps(a) && sleeps(b)).collect();
        let bound = Touching::new(bodies.len(), bonds.iter().map(|&(a, b)| [Some(a), Some(b)]));
        while let Some(i) = found.pop() {
            let steps = left[i];
            for (list, ends, steps) in [(&bound, &bonds, steps), (&touching, &ties, if steps == u32::MAX { steps } else { steps - 1 })] {
                for &tie in list.of(i).iter().filter(|_| steps > 0) {
                    let k = ends[tie].0 + ends[tie].1 - i;
                    if left[k] < steps {
                        left[k] = steps;
                        found.push(k);
                    }
                }
            }
        }
        (left.into_iter().map(|left| left > 0).collect(), piles)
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

    /// Возвращает тела из группы и укладывает спать тех, кто замер.
    pub(crate) fn scatter(&mut self, mut group: Group) {
        let _clock = clock(Phase::Scatter);
        if group.failed {
            // повторять расчёт с теми же данными бесполезно: пусть лежат, пока их не тронут
            self.stats.failed += 1;
            for member in group.members.iter_mut().filter(|m| m.body.is_free()) {
                member.nap = Some(0);
            }
        }
        let mut beds: BTreeMap<u32, u32> = BTreeMap::new();
        for unit in group.members.iter().filter_map(|member| member.nap) {
            beds.entry(unit).or_insert_with(|| {
                let bed = self.next_bed;
                self.next_bed = bed.checked_add(1).unwrap_or(1);
                bed
            });
        }
        let ids: Vec<Id> = group.members.iter().map(|m| m.id).collect();
        for mut strung in std::mem::take(&mut group.cords) {
            if strung.held().any(|i| group.members[i].nap.is_some()) {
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
            if let Some(unit) = member.nap {
                member.body.bed = beds[&unit];
                member.body.velocity = [0.0; 3];
                member.body.spin = [0.0; 3];
                member.body.around.wake = Wake::still();
            }
            self.stats.waiting += member.waits as u32;
            self.stats.awake += !member.body.asleep() as u32;
            if let Some(slot) = self.bodies.get_mut(member.id) {
                *slot = member.body;
            }
        }
        for mut pair in group.pairs {
            if !pair.memory.known.is_empty() || pair.lull().rest != [STILL; 2] {
                (pair.memory.lull, pair.memory.sift) = (pair.lull, pair.sift);
                self.memory.insert((ids[pair.a], pair.b.map_or(0, |b| ids[b])), pair.memory);
            }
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
        if let (Some((substeps, round)), Some(&first)) = (group.cut, ids.first()) {
            self.cuts.push(Cut { group: first, substeps, round });
            if !group.failed {
                self.stats.slowed += 1;
                self.stats.lived = self.stats.lived.min(substeps as f32 / group.substeps as f32);
            }
        }
        self.stats.effort = self.stats.effort.max(group.effort);
    }
}

/// Корень дерева, в котором лежит `i`.
pub(crate) fn find(root: &mut [usize], mut i: usize) -> usize {
    while root[i] != i {
        root[i] = root[root[i]];
        i = root[i];
    }
    i
}

pub(crate) fn join(root: &mut [usize], a: usize, b: usize) {
    let (a, b) = (find(root, a), find(root, b));
    root[a.max(b)] = a.min(b);
}
