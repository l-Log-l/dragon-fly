//! Что тело снесло на ходу.
//!
//! Удар ломает блоки по касаниям ([`crate::smash`]), а касания есть только у углов и рёбер: следующий ряд блоков найдётся, лишь когда
//! сломан ближний. Кораблю это незаметно, но наклонная грань в тридцать блоков за один подшаг встречает больше рядов, чем есть времени
//! искать. Недоломанное оказалось бы внутри тела, где касаний уже нет, и тело прошло бы сквозь него даром.
//!
//! Поэтому, пока крушение идёт ([`WRECKS`]), в конце подшага просматривается всё, чья середина окажется в чужом блоке. Из двух блоков
//! остаётся крепкий, а тела платят за сломанное, как при ударе: сначала прочность вместе с толщей, потом разгон обломков. Каждый блок
//! сопротивляется против хода в своём месте, поэтому холм, задевший скалу краем, разворачивает.
//!
//! Блок, на который энергии уже не хватило, остаётся цел. У него открылись новые углы, и дальше тело держат они: пока крушение идёт, поиск
//! признаёт и те, что уже внутри ([`kernel::contact::Limits::fresh`]).

use crate::group::{price, Desk, Ground, Group, Hit, HARD};
use crate::math::{blocks3, columns};
use crate::smash::{Smashed, LAND};
use kernel::fixed::{add, block, from_block, from_units, sub, Point, UNITS};
use kernel::mass::PER_KILOGRAM;
use kernel::rot::Frame;
use kernel::section::{cell, Blocks};
use kernel::shape::Shape;
use kernel::volume::Volume;
use solver::small::{add3, cross, dot3, length, scaled, sub3, V3, V6};

/// Столько подшагов тело помнит, что при нём ломались блоки, считая и тот, в котором сломались.
pub(crate) const WRECKS: u8 = 2;

/// Блок, который сломается, если хватит энергии.
struct Fall {
    /// Чей он: первого тела пары или второго — и блок другого тела на том же месте.
    side: usize,
    block: [i32; 3],
    other: [i32; 3],
    point: Point,
    /// Как быстро и куда первое тело входит здесь во второе и какая это доля скорости каждого из них.
    speed: f32,
    line: V3,
    rows: [V6; 2],
    /// Сколько работы он выдержит, Дж, и масса обломков, кг.
    need: f32,
    debris: f32,
}

/// Импульсы на оба тела и работа, которую они совершили бы, если бы тела от них не тормозили.
#[derive(Clone, Copy, Default)]
struct Toll {
    push: [V6; 2],
    work: f32,
}

impl Toll {
    fn with(mut self, fall: &Fall, push: f32, speed: f32) -> Toll {
        for (sum, row) in self.push.iter_mut().flatten().zip(fall.rows.iter().flatten()) {
            *sum += push * row;
        }
        self.work += push * speed;
        self
    }

    /// Насколько тела тормозят: удар силой `s` совершит работу `work·(s − s²·slack/2)`, и больше `work/(2·slack)` из них не взять.
    fn slack(&self) -> f32 {
        self.push.iter().flatten().map(|c| c * c).sum::<f32>() / self.work.max(f32::MIN_POSITIVE)
    }

    /// Меняет скорости ударом такой силы и возвращает его работу.
    fn slow(&self, change: &mut [V6; 2], strength: f32) -> f32 {
        for (change, push) in change.iter_mut().flatten().zip(self.push.iter().flatten()) {
            *change -= strength * push;
        }
        self.work * strength * (1.0 - strength * self.slack() / 2.0)
    }
}

impl Group {
    /// Ломает всё, во что тела войдут за этот подшаг, и отнимает у них скорость.
    pub(crate) fn plow(&mut self, ground: &Ground, desk: &mut Desk, time: f32) {
        if self.members.iter().all(|m| m.body.wrecks == 0) {
            return;
        }
        let ends: Vec<Frame> = self.members.iter().zip(&desk.moves).map(|(m, (velocity, spin))| m.body.ahead(velocity, spin, time)).collect();
        for pair in 0..self.pairs.len() {
            let (a, b) = (self.pairs[pair].a, self.pairs[pair].b);
            let both = [Some(a), b];
            let any = |test: &dyn Fn(usize) -> bool| both.into_iter().flatten().any(test);
            if !any(&|i| self.members[i].body.wrecks > 0) || !any(&|i| self.members[i].moves()) || any(&|i| self.members[i].body.gentle) {
                continue;
            }
            let end = [ends[a], b.map_or(Frame::WORLD, |b| ends[b])];
            let mut met = self.met(ground, both, &end);
            if met.is_empty() {
                continue;
            }
            met.sort_unstable();
            met.dedup();
            self.effort += met.len() as u64 * price::SPOT;

            let mut toll = Toll::default();
            let mut falls = self.falls(ground, desk, both, &end, &met);
            falls.retain(|fall| {
                let next = toll.with(fall, fall.need / fall.speed, fall.speed);
                let enough = next.slack() <= 0.5;
                if enough {
                    toll = next;
                }
                enough
            });
            let Some(hardest) = falls.iter().max_by(|a, b| a.need.total_cmp(&b.need)) else {
                continue;
            };
            let slack = toll.slack();
            let mut change = [[0.0; 6]; 2];
            let mut energy = toll.slow(&mut change, if slack < 1e-3 { 1.0 + slack / 2.0 } else { (1.0 - (1.0 - 2.0 * slack).max(0.0).sqrt()) / slack });
            let shards = falls.iter().fold(Toll::default(), |shards, fall| {
                let less: f32 = fall.rows.iter().flatten().zip(change.iter().flatten()).map(|(row, change)| row * change).sum();
                let speed = (fall.speed + less).max(0.0);
                shards.with(fall, fall.debris * speed, speed)
            });
            energy += shards.slow(&mut change, 1.0 / (1.0 + shards.slack()));

            let mut push = 0.0f32;
            for (side, i) in both.into_iter().enumerate() {
                let Some(i) = i.filter(|&i| self.members[i].moves()) else { continue };
                let (velocity, spin) = desk.swift[i].inertia.unpack(&change[side]);
                push = push.max(length(&velocity) * self.members[i].body.mass());
                for speed in [&mut desk.settled[i], &mut desk.moves[i]] {
                    *speed = (add3(&speed.0, &velocity), add3(&speed.1, &spin));
                }
            }
            let id = |i: Option<usize>| i.map(|i| self.members[i].id);
            let whose = [id(both[0]), id(both[1])];
            let at = if hardest.side == 0 { [hardest.block, hardest.other] } else { [hardest.other, hardest.block] };
            let hit = Hit {
                a: self.members[a].id,
                b: whose[1],
                block_a: at[0],
                block_b: at[1],
                point: hardest.point,
                normal: scaled(&hardest.line, -1.0),
                speed: hardest.speed,
                impulse: push,
                energy,
            };
            self.note(pair, false, hit);
            let mut holes = Vec::with_capacity(falls.len());
            for fall in &falls {
                self.dents.remove(&(whose[fall.side].unwrap_or(0), fall.block));
                self.smashed.push(Smashed { body: whose[fall.side], block: fall.block, by: whose[1 - fall.side], speed: fall.speed });
                holes.push((both[fall.side].map_or(LAND, |i| i as u32), fall.block));
            }
            both.into_iter().flatten().for_each(|i| self.members[i].body.wrecks = WRECKS);
            self.pierce(ground, holes);
        }
    }

    /// Скорость первого тела относительно второго в точке мира, после решения.
    fn rush(&self, desk: &Desk, both: [Option<usize>; 2], point: Point) -> V3 {
        let speed = |i: Option<usize>| {
            i.map_or([0.0; 3], |i| add3(&desk.settled[i].0, &cross(&desk.settled[i].1, &blocks3(sub(point, self.members[i].body.at)))))
        };
        sub3(&speed(both[0]), &speed(both[1]))
    }

    /// Блоки двух тел, оказавшиеся в позах `end` на одном месте.
    pub(crate) fn met(&mut self, ground: &Ground, both: [Option<usize>; 2], end: &[Frame; 2]) -> Vec<[[i32; 3]; 2]> {
        let mut out = Vec::new();
        let volume = |side: usize| both[side].map_or(self.land(ground), |i| &self.members[i].body.volume);
        // просматривается то тело, что меньше, а рельеф — всегда: у него видно только место вокруг тела
        let of = if both[1].is_some() && volume(0).len() < volume(1).len() { 0 } else { 1 };
        let into = 1 - of;
        let bounds = |side: usize| both[side].and_then(|i| self.members[i].body.bounds);
        let space = both[into].and_then(|i| self.members[i].body.space_in(&end[into].seen_from(&end[of])));
        let mut effort = 0;
        if let (Some(space), Some(bounds)) = (space, bounds(into)) {
            let seen = end[of].seen_from(&end[into]);
            effort += covered(volume(of), volume(into), &seen, &space, &bounds, &ground.blocks, |here, there| {
                out.push(if of == 0 { [here, there] } else { [there, here] });
            });
        }
        // забор или панель середину чужого блока могут и миновать, но тогда их собственная середина внутри него
        let seen = end[into].seen_from(&end[of]);
        for entry in volume(into).entries() {
            for (row, bits) in entry.section.partial.iter().enumerate().filter(|(_, bits)| **bits != 0) {
                for x in (0..16).filter(|x| bits >> x & 1 == 1) {
                    let here = [entry.at[0] * 16 + x, entry.at[1] * 16 + (row as i32 >> 4), entry.at[2] * 16 + (row as i32 & 15)];
                    let shape = ground.blocks.shape(entry.section.shape(cell(x as usize, row >> 4, row & 15), &ground.blocks));
                    let middle = middle(shape).map(from_units);
                    let point = seen.point([0, 1, 2].map(|i| from_block(here[i]) + middle[i]));
                    effort += price::POINT;
                    if let Some(there) = volume(of).block_at(&point, &ground.blocks) {
                        out.push(if into == 0 { [here, there] } else { [there, here] });
                    }
                }
            }
        }
        self.effort += effort;
        out
    }

    /// Кто из встретившихся уступит, в том порядке, в каком они встретились.
    fn falls(&self, ground: &Ground, desk: &Desk, both: [Option<usize>; 2], end: &[Frame; 2], met: &[[[i32; 3]; 2]]) -> Vec<Fall> {
        let volume = |side: usize| both[side].map_or(self.land(ground), |i| &self.members[i].body.volume);
        let moving = both.map(|i| i.filter(|&i| self.members[i].moves()));
        let axes = end.map(|frame| columns(&frame.axes));
        // обломки одного тела расталкивает другое, см. `press`
        let pushes = self.pushes(both);
        let mut out: Vec<Fall> = Vec::with_capacity(met.len());
        let mut way = [0.0f32; 3];
        for blocks in met {
            let left: [(f32, f32, u32); 2] = std::array::from_fn(|side| self.endurance(ground, both[side], volume(side), blocks[side]));
            let [a, b] = left.map(|l| l.0);
            if a.is_infinite() && b.is_infinite() {
                continue; // такие держит касание
            }
            let middle = blocks[1].map(|c| from_block(c) + from_units(UNITS / 2));
            let point = end[1].point(middle);
            let rush = self.rush(desk, both, point);
            let speed = length(&rush);
            if speed <= HARD {
                continue;
            }
            way = add3(&way, &rush);
            let line = scaled(&rush, 1.0 / speed);
            let rows: [V6; 2] = std::array::from_fn(|side| {
                moving[side].map_or([0.0; 6], |i| {
                    let row = desk.swift[i].inertia.point(&line, &blocks3(sub(point, self.members[i].body.at)));
                    if side == 0 { row } else { row.map(|c| -c) }
                })
            });
            let equal = a == b || (a - b).abs() <= 0.01 * a.min(b);
            for side in 0..2 {
                let (own, strength, state) = left[side];
                if !equal && own > left[1 - side].0 {
                    continue;
                }
                let along: [f32; 3] = std::array::from_fn(|i| dot3(&axes[side][i], &line) * if side == 0 { -1.0 } else { 1.0 });
                let most = (0..3).fold(0, |best, i| if along[i].abs() > along[best].abs() { i } else { best });
                let push = std::array::from_fn(|i| if i == most { along[i].signum() as i32 } else { 0 });
                out.push(Fall {
                    side,
                    block: blocks[side],
                    other: blocks[1 - side],
                    point,
                    speed,
                    line,
                    rows,
                    need: own * self.hold(ground, both[side], blocks[side], push, strength),
                    debris: ground.weights.get(state).mass as f32 / PER_KILOGRAM as f32 * pushes[1 - side],
                });
            }
        }
        // один блок мог встретить двоих, а ломается он один раз
        out.sort_by(|a, b| (a.side, a.block, a.other).cmp(&(b.side, b.block, b.other)));
        out.dedup_by(|next, kept| (next.side, next.block) == (kept.side, kept.block));
        if let Some(first) = out.first().map(|f| f.point) {
            let along = |f: &Fall| dot3(&blocks3(sub(f.point, first)), &way);
            out.sort_by(|a, b| along(a).total_cmp(&along(b)));
        }
        out
    }
}

/// Середина формы, в единицах формы от угла клетки.
pub(crate) fn middle(shape: &Shape) -> [i32; 3] {
    [0, 1, 2].map(|axis| {
        let planes = shape.planes(axis);
        (planes[0] as i32 + planes[planes.len() - 1] as i32) / 2
    })
}

/// Называет клетки тела `of`, чья середина лежит в блоке тела `into`, и этот блок. Возвращает, сколько это стоило.
///
/// `seen` — первое тело, увиденное из второго, `space` — коробка второго в осях первого, `bounds` — она же в его собственных.
fn covered(of: &Volume, into: &Volume, seen: &Frame, space: &[Point; 2], bounds: &[i32; 6], blocks: &Blocks, mut each: impl FnMut([i32; 3], [i32; 3])) -> u64 {
    let (low, high) = (space[0].map(block), space[1].map(block));
    let zero = seen.point(low.map(from_block));
    let bounds = bounds.map(from_units);
    let mut effort = 0;
    for y in low[1] >> 4..=high[1] >> 4 {
        for z in low[2] >> 4..=high[2] >> 4 {
            for x in low[0] >> 4..=high[0] >> 4 {
                let Some(entry) = of.find([x, y, z]).map(|i| &of.entries()[i]).filter(|e| e.bounds.is_some()) else { continue };
                let section = &entry.section;
                effort += price::SHEET;
                let from = [x, y, z].map(|c| c * 16);
                let part = |i: usize| ((low[i] - from[i]).max(0), (high[i] - from[i]).min(15));
                let ((x0, x1), (y0, y1), (z0, z1)) = (part(0), part(1), part(2));
                let mask = ((1u32 << (x1 + 1)) - (1u32 << x0)) as u16;
                for y in y0..=y1 {
                    for z in z0..=z1 {
                        let row = (y << 4 | z) as usize;
                        let mut bits = section.solid(row) & mask;
                        effort += bits.count_ones() as u64 * price::POINT;
                        while bits != 0 {
                            let x = bits.trailing_zeros() as i32;
                            bits &= bits - 1;
                            let middle = if section.full[row] >> x & 1 == 1 {
                                [UNITS / 2; 3]
                            } else {
                                middle(blocks.shape(section.shape(row << 4 | x as usize, blocks)))
                            };
                            let here = [from[0] + x, from[1] + y, from[2] + z];
                            let point = add(zero, seen.axes.apply_units([0, 1, 2].map(|i| (here[i] - low[i]) * UNITS + middle[i])));
                            if (0..3).all(|i| bounds[i] <= point[i] && point[i] < bounds[i + 3]) {
                                if let Some(there) = into.block_at(&point, blocks) {
                                    each(here, there);
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    effort
}
