//! Поломка блоков от удара.
//!
//! Пока тела сближаются, удар сжимает два блока и совершает работу: сила на путь. Работы больше, чем выдерживает слабый из
//! двух, — он ломается посреди удара. Тело к этому мигу теряет ровно ту энергию, что ушла в блоки, а подшаг считается заново
//! уже с дырой. Поэтому корабль, пробивший стекло, летит дальше, а не отскакивает от места, где стекла больше нет.
//!
//! - **Пятно.** Касания есть только у углов и рёбер, но плоский борт давит всей плоскостью. Сила раскладывается по всем
//!   прижатым друг к другу блокам так, чтобы сохранились и она сама, и её момент.
//! - **Кто ломается.** Всю работу принимает слабый из двух блоков; равные делят её пополам. Блок под защитой прочнее любого:
//!   ломается то, что в него врезалось.
//! - **Трещины.** Недобитый блок помнит, сколько в него уже вложено ([`Wear`]), и следующий удар его добивает.
//! - **Трение.** Работа скольжения уходит в тепло и блоков не портит, пока сила на блок меньше той, что его раздавит. Больше —
//!   поверхность крошится, и вся эта работа достаётся ей. Без этого вырванный из земли холм намертво клинило бы в собственной яме:
//!   трение перекашивает его, стенки давят сильнее, растёт и трение — а выдержать такое не может ни одна стена.
//! - **Вес не ломает**: работы он не совершает.

use crate::group::{price, state_at, Contact, Desk, Ground, Group};
use crate::math::{blocks, blocks3, columns, fine};
use crate::slots::{Id, WALL};
use crate::world::{around, wider, SKIRT};
use kernel::fixed::{add, block, sub, Point, BLOCK};
use kernel::rot::Frame;
use kernel::volume::Volume;
use solver::small::{add3, cross, dot3, length, scaled, sub3, V3};

/// Столько раз за подшаг удар может пробить что-то ещё.
pub(crate) const ROUNDS: u32 = 16;
/// Удар слабее этой доли прочности следа не оставляет.
const SCRATCH: f32 = 0.1;
/// Столько тиков блок помнит трещины: столько же их показывает сама игра.
pub(crate) const HEAL: u32 = 400;
/// Насколько блок успевает сжаться до поломки, блоков: места, где осталось меньше, уже давят.
const CRUSH: f32 = 1.0 / 16.0;
/// Сила, которая раздавит блок, на джоуль его прочности: работа — это сила на путь. У камня выходит 16 МН, у земли 2,4.
pub(crate) const CRUMBLE: f32 = 1.0 / CRUSH;
/// Какая доля работы скольжения достаётся раздавленному блоку. Стереть камень в крошку куда дороже, чем расколоть ударом: на кубометр
/// уходит 10–25 МДж, а не один.
const GRIND: f32 = 0.1;
/// Вместо места тела в группе: рельеф и стена границы мира.
const LAND: u32 = u32::MAX;
const BORDER: u32 = u32::MAX - 1;

/// Блок, сломанный ударом.
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Smashed {
    /// Чей он; `None` — рельефа.
    pub body: Option<Id>,
    pub block: [i32; 3],
    /// Обо что; `None` — о рельеф, [`WALL`] — о границу мира.
    pub by: Option<Id>,
    /// Скорость сближения, блоков/с.
    pub speed: f32,
}

/// Блок, который удар повредил, но не сломал.
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Cracked {
    pub body: Option<Id>,
    pub block: [i32; 3],
    /// Какая доля прочности уже потрачена.
    pub part: f32,
}

/// Трещины блока.
#[derive(Clone, Copy, PartialEq, Debug, Default)]
pub(crate) struct Wear {
    /// Сколько работы в него вложено, Дж.
    pub taken: f32,
    pub strength: f32,
    /// Тик последнего удара.
    pub when: u32,
    /// Состояние блока: сменилось — и трещин нет.
    pub state: u32,
}

/// Точка пятна: место на плоскости касания и два прижатых блока.
struct Spot {
    at: [f32; 2],
    blocks: [[i32; 3]; 2],
    push: f32,
}

/// Работа удара над одним блоком. Удар прошёл долю `s` — совершено `first·s − second·s²/2`.
#[derive(Clone, Copy)]
struct Strain {
    island: u32,
    /// Место тела в группе или [`LAND`].
    whose: u32,
    block: [i32; 3],
    /// То же или [`BORDER`].
    by: u32,
    first: f32,
    second: f32,
    /// То же для трения: пойдёт в счёт, только если блок и так раздавлен.
    rub: [f32; 2],
    /// Для средней скорости сближения.
    push: f32,
    /// Импульс, прижавший блок: его целиком чувствуют оба, как бы ни делилась работа.
    press: f32,
    /// Сколько работы блок ещё выдержит, Дж.
    left: f32,
    strength: f32,
    state: u32,
}

impl Strain {
    fn work(&self, s: f32) -> f32 {
        self.first * s - self.second * s * s / 2.0
    }

    /// Наибольшее сжатие за удар: дальше тела уже расходятся.
    fn peak(&self) -> f32 {
        let s = if self.second > self.first { self.first / self.second } else { 1.0 };
        self.work(s)
    }

    fn breaks(&self) -> bool {
        self.peak() > self.left
    }
}

/// Рабочее место: списки не освобождаются между ударами.
#[derive(Default)]
pub(crate) struct Scene {
    flat: Vec<usize>,
    taken: Vec<bool>,
    spots: Vec<Spot>,
    strains: Vec<Strain>,
    rim: Vec<[f32; 2]>,
}

/// Плоскость касания: точка, нормаль от второго тела к первому и две оси вдоль граней.
struct Plane {
    zero: Point,
    normal: V3,
    axes: [V3; 2],
    /// Где внутри своего блока лежит `zero`.
    inside: [f32; 2],
    /// Половина зазора между поверхностями.
    half: f32,
}

impl Plane {
    fn flat(&self, point: Point) -> [f32; 2] {
        let r = blocks3(sub(point, self.zero));
        self.axes.map(|axis| dot3(&r, &axis))
    }

    /// Точка мира над местом `at` на высоте `up` от середины зазора.
    fn point(&self, at: [f32; 2], up: f32) -> Point {
        let r = add3(&add3(&scaled(&self.axes[0], at[0]), &scaled(&self.axes[1], at[1])), &scaled(&self.normal, up));
        add(self.zero, r.map(fine))
    }
}

impl Group {
    /// Ломает то, что не выдержало удара. `true` — что-то сломано: скорости уже другие, подшаг надо считать заново.
    pub(crate) fn smash(&mut self, ground: &Ground, desk: &mut Desk, time: f32) -> bool {
        // за удар совершается не больше этой работы: слабые касания дальше не идут
        let work: f32 = desk.contacts.iter().filter(|c| c.wounds()).map(|c| c.load * c.approach.max(0.0) + length(&c.drag) * c.slip).sum();
        if work <= ground.weakest * SCRATCH {
            return false;
        }
        let mut scene = std::mem::take(&mut desk.scene);
        scene.strains.clear();
        let (mut start, mut spots) = (0, 0);
        for near in desk.contacts.chunk_by(|a, b| a.pair == b.pair) {
            if near.iter().any(Contact::wounds) {
                spots += self.strain(ground, desk, start, near, &mut scene);
            }
            start += near.len();
        }
        self.effort += spots as u64 * price::SPOT;
        let broken = self.yield_to(ground, desk, &mut scene.strains, time);
        desk.scene = scene;
        broken
    }

    fn volume<'a>(&'a self, ground: &'a Ground, of: Option<usize>) -> &'a Volume {
        match of {
            Some(i) => &self.members[i].body.volume,
            None => self.land(ground),
        }
    }

    /// Рельеф группы: общий, пока она его не ломала.
    pub(crate) fn land<'a>(&'a self, ground: &'a Ground) -> &'a Volume {
        self.terrain.as_ref().unwrap_or(&ground.terrain)
    }

    /// Раскладывает удары одной пары тел по блокам. `start` — место первого из её касаний в общем списке. Возвращает, сколько точек
    /// пришлось просмотреть.
    fn strain(&self, ground: &Ground, desk: &Desk, start: usize, near: &[Contact], scene: &mut Scene) -> usize {
        let mut spots = 0;
        scene.taken.clear();
        scene.taken.resize(near.len(), false);
        for i in 0..near.len() {
            let first = &near[i];
            if scene.taken[i] || !first.wounds() {
                continue;
            }
            // касания одной плоскости — один удар
            scene.flat.clear();
            for (k, c) in near.iter().enumerate() {
                let level = dot3(&blocks3(sub(c.point, first.point)), &first.normal);
                if !scene.taken[k] && c.wall == first.wall && (c.touches || c.rest <= CRUSH) && dot3(&c.normal, &first.normal) > 0.99 && level.abs() <= 2.0 * CRUSH {
                    scene.taken[k] = true;
                    scene.flat.push(start + k);
                }
            }
            let plane = self.patch(ground, desk, scene);
            self.press(ground, desk, &plane, scene);
            spots += scene.spots.len();
        }
        spots
    }

    /// Пятно касания: где под плоскостью `scene.flat` блоки обоих тел прижаты друг к другу.
    fn patch(&self, ground: &Ground, desk: &Desk, scene: &mut Scene) -> Plane {
        let Scene { flat, spots, rim, .. } = scene;
        spots.clear();
        let of = |i: &usize| &desk.contacts[*i];
        let first = of(&flat[0]);
        let frames = [desk.frames[first.a], first.b.map_or(Frame::WORLD, |b| desk.frames[b])];
        let volumes = [&self.members[first.a].body.volume, self.volume(ground, first.b)];
        // точки берутся по клеткам того тела, чья грань лежит в плоскости
        let mut best = (0.0, 0, 0);
        let turns = frames.map(|f| columns(&f.axes));
        for (side, turn) in turns.iter().enumerate() {
            for (k, axis) in turn.iter().enumerate() {
                let along = dot3(axis, &first.normal).abs();
                if along >= best.0 {
                    best = (along, side, k);
                }
            }
        }
        let (_, side, k) = best;
        let (u, v) = ((k + 1) % 3, (k + 2) % 3);
        let local = frames[side].local(first.point);
        let plane = Plane {
            zero: first.point,
            normal: first.normal,
            axes: [turns[side][u], turns[side][v]],
            inside: [u, v].map(|i| blocks(local[i] & (BLOCK - 1))),
            half: flat.iter().map(|i| of(i).gap).sum::<f32>() / flat.len() as f32 / 2.0,
        };
        // чьи блоки у поверхностей над этим местом; `nudge` — в глубь каждого тела от самого края
        let pressed = |at: [f32; 2], nudge: [[f32; 2]; 2]| -> Option<[[i32; 3]; 2]> {
            let mut out = [[0; 3]; 2];
            for side in 0..2 {
                let sign = if side == 0 { 1.0 } else { -1.0 };
                let tries = [(1.0 / 32.0, 0.0), (1.0 / 32.0, CRUSH), (0.125, 0.0), (0.125, CRUSH)];
                out[side] = tries.iter().find_map(|&(deep, aside)| {
                    let at = [at[0] + nudge[side][0] * aside, at[1] + nudge[side][1] * aside];
                    let point = frames[side].local(plane.point(at, sign * (plane.half.max(0.0) + deep)));
                    // за границей мира блоков нет, а давит она всей плоскостью
                    if side == 1 && first.wall { Some(point.map(block)) } else { volumes[side].block_at(&point, &ground.blocks) }
                })?;
            }
            Some(out)
        };

        rim.clear();
        rim.extend(flat.iter().map(|i| plane.flat(of(i).point)));
        let mut low = rim[0];
        let mut high = rim[0];
        for p in rim.iter() {
            low = [low[0].min(p[0]), low[1].min(p[1])];
            high = [high[0].max(p[0]), high[1].max(p[1])];
        }
        let hull = outline(rim);
        let area: f32 = (0..hull.len()).map(|i| twice(&hull[0], &hull[i], &hull[(i + 1) % hull.len()])).sum::<f32>() / 2.0;
        let step = if area <= 256.0 { 0.5 } else { 1.0 };
        if area > 1e-3 {
            let range = [0, 1].map(|i| {
                let place = |c: f32| (c + plane.inside[i]) / step - 0.5;
                (place(low[i]).ceil() as i32, place(high[i]).floor() as i32)
            });
            for y in range[1].0..=range[1].1 {
                for x in range[0].0..=range[0].1 {
                    let at = [(x as f32 + 0.5) * step - plane.inside[0], (y as f32 + 0.5) * step - plane.inside[1]];
                    let inside = (0..hull.len()).all(|i| twice(&hull[i], &hull[(i + 1) % hull.len()], &at) >= -1e-3);
                    if let Some(blocks) = inside.then(|| pressed(at, [[0.0; 2]; 2])).flatten() {
                        spots.push(Spot { at, blocks, push: 0.0 });
                    }
                }
            }
        }
        if spots.is_empty() {
            // касание ребром или углом: точки вдоль самого длинного отрезка между касаниями
            let size = |a: &[f32; 2], b: &[f32; 2]| (a[0] - b[0]).hypot(a[1] - b[1]);
            let mut ends = (0.0, hull[0], hull[0]);
            for (i, a) in hull.iter().enumerate() {
                for b in &hull[i + 1..] {
                    if size(a, b) > ends.0 {
                        ends = (size(a, b), *a, *b);
                    }
                }
            }
            // от края — к серединам блоков, которых коснулись
            let nudge = [0, 1].map(|side| {
                let mut sum = [0.0f32; 2];
                for c in flat.iter().map(of) {
                    let middle = frames[side].point(c.blocks[side].map(|b| ((b as i64) << 32) + BLOCK / 2));
                    let (to, from) = (plane.flat(middle), plane.flat(c.point));
                    sum = [sum[0] + to[0] - from[0], sum[1] + to[1] - from[1]];
                }
                let size = sum[0].hypot(sum[1]).max(1e-6);
                sum.map(|c| c / size)
            });
            let count = (ends.0 / step).ceil().max(1.0) as usize;
            for i in 0..count {
                let part = (i as f32 + 0.5) / count as f32;
                let at = [0, 1].map(|k| ends.1[k] + (ends.2[k] - ends.1[k]) * part);
                if let Some(blocks) = pressed(at, nudge) {
                    spots.push(Spot { at, blocks, push: 0.0 });
                }
            }
        }
        if spots.is_empty() {
            spots.extend(flat.iter().map(of).map(|c| Spot { at: plane.flat(c.point), blocks: c.blocks, push: 0.0 }));
        }
        plane
    }

    /// Делит удар между точками пятна и записывает, какую работу принял каждый блок.
    fn press(&self, ground: &Ground, desk: &Desk, plane: &Plane, scene: &mut Scene) {
        let Scene { flat, spots, strains, .. } = scene;
        let first = &desk.contacts[flat[0]];
        let ends = [Some(first.a), first.b];
        spread(flat.iter().map(|&i| (plane.flat(desk.contacts[i].point), desk.contacts[i].load)), spots);
        // скорость вдоль `line` по плоскости меняется линейно: в начале и вдоль двух осей
        let field = |line: &V3, of: &dyn Fn(usize) -> (V3, V3)| {
            let mut out = [0.0f32; 3];
            for (end, sign) in ends.into_iter().zip([1.0, -1.0]) {
                let Some(i) = end else { continue };
                let (velocity, spin) = of(i);
                let arm = blocks3(sub(plane.zero, self.members[i].body.center_in_world()));
                out[0] += sign * dot3(line, &add3(&velocity, &cross(&spin, &arm)));
                for k in 0..2 {
                    out[k + 1] += sign * dot3(line, &cross(&spin, &plane.axes[k]));
                }
            }
            out
        };
        let own = |i: usize| self.members[i].own_speed();
        let gained = |i: usize| (sub3(&desk.settled[i].0, &desk.loose[i].0), sub3(&desk.settled[i].1, &desk.loose[i].1));
        let (before, change) = (field(&plane.normal, &own), field(&plane.normal, &gained));
        // трение делится между точками так же, как прижатие: столько его на единицу силы и вот куда оно тянет
        let (load, drag) = flat.iter().map(|&i| &desk.contacts[i]).fold((0.0, [0.0; 3]), |(load, drag), c| (load + c.load, add3(&drag, &c.drag)));
        let drag = scaled(&drag, 1.0 / load);
        let grinds = flat.iter().any(|&i| desk.contacts[i].grinds);
        let slide = if grinds { [field(&drag, &own), field(&drag, &gained)] } else { [[0.0; 3]; 2] };
        let island = ends.into_iter().flatten().map(|i| desk.root[i]).find(|&r| r != u32::MAX).unwrap_or(u32::MAX);
        let seats = [first.a as u32, if first.wall { BORDER } else { first.b.map_or(LAND, |i| i as u32) }];
        let volumes = [&self.members[first.a].body.volume, self.volume(ground, first.b)];
        let mut last: Option<([[i32; 3]; 2], [(f32, f32, u32); 2])> = None;
        for spot in spots.iter().filter(|s| s.push > 0.0) {
            let along = |f: &[f32; 3]| f[0] + f[1] * spot.at[0] + f[2] * spot.at[1];
            let approach = (-along(&before)).max(0.0);
            let rubs = -along(&slide[0]);
            if approach + rubs <= 0.0 {
                continue;
            }
            // соседние точки обычно на тех же блоках
            let known = match last {
                Some((blocks, known)) if blocks == spot.blocks => known,
                _ => [0, 1].map(|side| {
                    if seats[side] == BORDER {
                        (f32::INFINITY, f32::INFINITY, 0)
                    } else {
                        self.endurance(ground, ends[side], volumes[side], spot.blocks[side])
                    }
                }),
            };
            last = Some((spot.blocks, known));
            let (a, b) = (known[0].0, known[1].0);
            let shares = if a == b || (a - b).abs() <= 0.01 * a.min(b) {
                [0.5, 0.5]
            } else if a < b {
                [1.0, 0.0]
            } else {
                [0.0, 1.0]
            };
            for side in 0..2 {
                let (left, strength, state) = known[side];
                if shares[side] > 0.0 && left.is_finite() {
                    let push = spot.push * shares[side];
                    strains.push(Strain {
                        island,
                        whose: seats[side],
                        block: spot.blocks[side],
                        by: seats[1 - side],
                        first: push * approach,
                        second: if approach > 0.0 { push * along(&change) } else { 0.0 },
                        rub: if rubs > 0.0 { [push * rubs * GRIND, push * along(&slide[1]) * GRIND] } else { [0.0; 2] },
                        push,
                        press: spot.push,
                        left,
                        strength,
                        state,
                    });
                }
            }
        }
    }

    /// Сколько работы блок ещё выдержит, сколько выдерживал целый, Дж, и его состояние.
    fn endurance(&self, ground: &Ground, of: Option<usize>, volume: &Volume, at: [i32; 3]) -> (f32, f32, u32) {
        let state = state_at(volume, at);
        let strength = ground.materials.get(ground.blocks.state(state).material as usize).map_or(f32::INFINITY, |m| m.strength * 1000.0);
        let key = (of.map_or(0, |i| self.members[i].id), at);
        if ground.spares(key.0, at) {
            return (f32::INFINITY, f32::INFINITY, state);
        }
        let taken = |wear: Option<&Wear>| wear.filter(|w| w.state == state).map_or(0.0, |w| w.taken);
        ((strength - taken(ground.wear.get(&key)) - taken(self.dents.get(&key))).max(0.0), strength, state)
    }

    /// Ломает блоки, над которыми совершено слишком много работы, и тормозит тела ровно на эту работу.
    fn yield_to(&mut self, ground: &Ground, desk: &Desk, strains: &mut Vec<Strain>, time: f32) -> bool {
        strains.sort_unstable_by_key(|s| (s.island, s.whose, s.block, s.by));
        strains.dedup_by(|next, kept| {
            let same = (next.island, next.whose, next.block) == (kept.island, kept.whose, kept.block);
            if same {
                kept.first += next.first;
                kept.second += next.second;
                kept.rub = [kept.rub[0] + next.rub[0], kept.rub[1] + next.rub[1]];
                kept.push += next.push;
                kept.press += next.press;
            }
            same
        });
        for s in strains.iter_mut().filter(|s| s.press > s.strength * CRUMBLE * time) {
            s.first += s.rub[0];
            s.second += s.rub[1];
        }
        strains.retain(|s| s.first > 0.0);
        let any = strains.iter().any(|s| s.breaks());
        let mut holes: Vec<(u32, [i32; 3])> = Vec::new();
        for hit in strains.chunk_by(|a, b| a.island == b.island) {
            let (mut first, mut second, mut need, mut count) = (0.0f32, 0.0f32, 0.0f32, 0);
            for s in hit.iter().filter(|s| s.breaks()) {
                first += s.first;
                second += s.second;
                need += s.left;
                count += 1;
            }
            if any && count == 0 {
                continue; // этот удар посчитается ещё раз
            }
            // доля удара, к которой в сломанные блоки вложено ровно столько, сколько они выдерживали
            let part = if count == 0 { 1.0 } else { (2.0 * need / (first + (first * first - 2.0 * second * need).max(0.0).sqrt())).clamp(0.0, 1.0) };
            if count > 0 {
                for i in 0..self.members.len() {
                    if desk.root[i] == hit[0].island {
                        let body = &mut self.members[i].body;
                        body.velocity = add3(&body.velocity, &scaled(&sub3(&desk.settled[i].0, &desk.loose[i].0), part));
                        body.spin = add3(&body.spin, &scaled(&sub3(&desk.settled[i].1, &desk.loose[i].1), part));
                    }
                }
            }
            for s in hit {
                let id = |seat: u32| match seat {
                    LAND => None,
                    BORDER => Some(WALL),
                    _ => Some(self.members[seat as usize].id),
                };
                let key = (id(s.whose).unwrap_or(0), s.block);
                if s.breaks() {
                    self.dents.remove(&key);
                    self.smashed.push(Smashed { body: id(s.whose), block: s.block, by: id(s.by), speed: s.first / s.push });
                    holes.push((s.whose, s.block));
                } else {
                    let work = s.work(part);
                    if work > 0.0 {
                        let dent = self.dents.entry(key).or_insert(Wear { strength: s.strength, state: s.state, ..Wear::default() });
                        dent.taken += work;
                    }
                }
            }
        }
        holes.sort_unstable();
        let mut lost = Vec::new();
        for part in holes.chunk_by(|a, b| a.0 == b.0) {
            let cells: Vec<[i32; 3]> = part.iter().map(|h| h.1).collect();
            if part[0].0 == LAND {
                if self.terrain.is_none() {
                    self.terrain = Some(self.own_land(ground));
                }
                if let Some(land) = &mut self.terrain {
                    land.pierce(&cells, &ground.blocks, &mut lost);
                }
            } else {
                let body = &mut self.members[part[0].0 as usize].body;
                body.volume.pierce(&cells, &ground.blocks, &mut lost);
                body.outline();
                body.holes.add(cells);
            }
            self.torn.extend(lost.drain(..).map(|at| (part[0].0, at)));
        }
        any
    }

    /// Находит новые углы и рёбра там, где что-то сломалось: они нужны только новому поиску касаний.
    pub(crate) fn patch_up(&mut self, ground: &Ground) {
        self.torn.sort_unstable();
        self.torn.dedup();
        self.effort += self.torn.len() as u64 * price::TORN;
        for (whose, at) in self.torn.drain(..) {
            let volume = if whose == LAND { self.terrain.as_mut() } else { Some(&mut self.members[whose as usize].body.volume) };
            if let Some((volume, index)) = volume.and_then(|v| v.find(at).map(|index| (v, index))) {
                volume.prepare(index, &ground.blocks);
            }
        }
    }

    /// Своя копия рельефа вокруг группы: общий читают и другие.
    fn own_land(&self, ground: &Ground) -> Volume {
        let mut spaces = Vec::new();
        for pair in self.pairs.iter().filter(|p| p.b.is_none()) {
            let member = &self.members[pair.a];
            if let Some(space) = member.route.space(&member.body) {
                let [low, high] = around(&wider(space, fine(SKIRT)));
                // соседи нужны, чтобы пересчитать углы у края
                spaces.push([low.map(|c| c - 1), high.map(|c| c + 1)]);
            }
        }
        ground.terrain.part(|at| spaces.iter().any(|[low, high]| (0..3).all(|i| low[i] <= at[i] && at[i] <= high[i])))
    }
}

impl Wear {
    /// Стоит ли помнить такой след.
    pub fn is_seen(&self) -> bool {
        self.taken >= SCRATCH * self.strength
    }
}

/// Давление в точках пятна: меняется по нему линейно, а сумма и момент — те же, что у сил `loads`. Так давит жёсткая плита.
fn spread(loads: impl Iterator<Item = ([f32; 2], f32)>, spots: &mut [Spot]) {
    let count = spots.len() as f32;
    let mut middle = [0.0f32; 2];
    for spot in spots.iter() {
        middle = [middle[0] + spot.at[0] / count, middle[1] + spot.at[1] / count];
    }
    // ширина пятна в пару сантиметров: у точек на одной прямой разброса поперёк неё нет
    let mut spread = [1e-3 * count, 1e-3 * count, 0.0];
    for spot in spots.iter() {
        let (x, y) = (spot.at[0] - middle[0], spot.at[1] - middle[1]);
        spread = [spread[0] + x * x, spread[1] + y * y, spread[2] + x * y];
    }
    let (mut push, mut twist) = (0.0f32, [0.0f32; 2]);
    for (at, load) in loads {
        push += load;
        twist = [twist[0] + load * (at[0] - middle[0]), twist[1] + load * (at[1] - middle[1])];
    }
    let size = spread[0] * spread[1] - spread[2] * spread[2];
    let slope = [(twist[0] * spread[1] - twist[1] * spread[2]) / size, (twist[1] * spread[0] - twist[0] * spread[2]) / size];
    let mut sum = 0.0;
    for spot in spots.iter_mut() {
        // где плиту приподняло, она не тянет
        spot.push = (push / count + slope[0] * (spot.at[0] - middle[0]) + slope[1] * (spot.at[1] - middle[1])).max(0.0);
        sum += spot.push;
    }
    let scale = if sum > 0.0 { push / sum } else { 0.0 };
    spots.iter_mut().for_each(|s| s.push *= scale);
}

/// Удвоенная площадь треугольника; больше нуля — обход против часовой стрелки.
fn twice(a: &[f32; 2], b: &[f32; 2], c: &[f32; 2]) -> f32 {
    (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
}

/// Выпуклая оболочка точек против часовой стрелки. Точки остаются упорядоченными.
fn outline(points: &mut Vec<[f32; 2]>) -> Vec<[f32; 2]> {
    points.sort_unstable_by(|a, b| a[0].total_cmp(&b[0]).then(a[1].total_cmp(&b[1])));
    points.dedup();
    if points.len() < 3 {
        return points.clone();
    }
    let mut hull: Vec<[f32; 2]> = Vec::with_capacity(points.len() + 1);
    for down in [false, true] {
        // верхняя половина продолжает нижнюю от её последней точки
        let floor = hull.len().max(1);
        let mut each = |p: &[f32; 2]| {
            while hull.len() > floor && twice(&hull[hull.len() - 2], &hull[hull.len() - 1], p) <= 0.0 {
                hull.pop();
            }
            hull.push(*p);
        };
        if down {
            points.iter().rev().skip(1).for_each(&mut each);
        } else {
            points.iter().for_each(&mut each);
        }
    }
    hull.pop();
    hull
}

#[cfg(test)]
mod tests {
    use super::*;
    use kernel::check::Random;

    #[test]
    fn outline_holds_every_point() {
        let mut r = Random::new(3);
        for _ in 0..2000 {
            let count = r.range(1, 30) as usize;
            let mut points: Vec<[f32; 2]> = (0..count).map(|_| [r.range(-6, 7) as f32 / 2.0, r.range(-6, 7) as f32 / 2.0]).collect();
            let all = points.clone();
            let hull = outline(&mut points);
            assert!(hull.iter().all(|p| all.contains(p)));
            if hull.len() >= 3 {
                for i in 0..hull.len() {
                    let (a, b) = (hull[i], hull[(i + 1) % hull.len()]);
                    assert!(twice(&a, &b, &hull[(i + 2) % hull.len()]) > 0.0, "оболочка выпуклая: {hull:?}");
                    assert!(all.iter().all(|p| twice(&a, &b, p) >= 0.0));
                }
            } else if hull.len() == 2 {
                assert!(all.iter().all(|p| twice(&hull[0], &hull[1], p) == 0.0), "все точки на прямой: {all:?} {hull:?}");
            }
        }
    }

    /// Сила и момент пятна — те же, что у касаний, если плиту нигде не приподняло.
    #[test]
    fn spread_keeps_the_force_and_the_moment() {
        let mut r = Random::new(8);
        for _ in 0..500 {
            let size = [r.range(2, 20) as f32, r.range(2, 20) as f32];
            let mut spots = Vec::new();
            for x in 0..size[0] as i32 * 2 {
                for y in 0..size[1] as i32 * 2 {
                    spots.push(Spot { at: [x as f32 / 2.0 + 0.25, y as f32 / 2.0 + 0.25], blocks: [[0; 3]; 2], push: 0.0 });
                }
            }
            let loads: Vec<([f32; 2], f32)> = [[0.0, 0.0], [size[0], 0.0], [0.0, size[1]], size].iter().map(|at| (*at, 90.0 + r.range(0, 20) as f32)).collect();
            spread(loads.iter().copied(), &mut spots);
            let total = |of: &dyn Fn(&[f32; 2]) -> f32| {
                let a: f32 = loads.iter().map(|(at, push)| of(at) * push).sum();
                let b: f32 = spots.iter().map(|s| of(&s.at) * s.push).sum();
                (a, b)
            };
            for (a, b) in [total(&|_| 1.0), total(&|at| at[0]), total(&|at| at[1])] {
                assert!((a - b).abs() <= 2e-2 * a.abs(), "{a} против {b}");
            }
        }
    }
}
