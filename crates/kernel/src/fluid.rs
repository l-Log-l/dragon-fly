//! Жидкость мира вокруг тела: где она, до какой высоты стоит и куда течёт. Правила — самого Minecraft (`FlowingFluid`).

use crate::fixed::{from_block, from_units, UNITS};
use crate::section::{cell, Blocks, Section, CELLS};
use crate::shape::{seals, Shape, CUBE};
use crate::volume::Volume;

/// Жидкость в клетке.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default)]
pub struct Fluid {
    /// Вид: вода, лава, жидкости модов. 0 — жидкости нет.
    pub kind: u8,
    /// `FluidState.getAmount`, 1..=8: у источника и падающей струи — 8.
    pub amount: u8,
    /// `FlowingFluid.FALLING`
    pub falling: bool,
}

/// Куда течёт жидкость: перепад уровней вдоль x и z в девятых долях блока и падает ли она вдоль стены.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default)]
pub struct Flow {
    pub x: i16,
    pub z: i16,
    pub down: bool,
    known: bool,
}

impl Fluid {
    pub const fn source(kind: u8) -> Fluid {
        Fluid { kind, amount: 8, falling: false }
    }

    #[inline]
    pub fn is_still(self) -> bool {
        self.amount == 8 && !self.falling
    }

    /// Своя высота, в единицах формы: `amount / 9` блока.
    #[inline]
    pub fn height(self) -> i32 {
        (self.amount as i32 * UNITS * 2 + 9) / 18
    }
}

impl Flow {
    pub fn is_none(self) -> bool {
        self.x == 0 && self.z == 0 && !self.down
    }
}

/// Жидкость в коробке клеток мира.
///
/// В озере и в море поверхность всюду одна: тогда хватает одного числа. У рек, водопадов и берегов с перепадами
/// поверхность своя у каждой клетки, и считается она только в тех секциях, о которых спросили: коробка у быстрого тела огромная, а
/// касается оно немногого.
#[derive(Default)]
pub struct Bath {
    low: [i32; 3],
    high: [i32; 3],
    /// Поверхность одна на всю коробку: вид жидкости и высота.
    pub level: Option<(u8, i64)>,
    /// Выше этого жидкости в коробке нет.
    pub top: i64,
    /// Секции коробки по порядку y, z, x: место в `pools` + 1; 0 — ещё не спрашивали.
    seats: Vec<u32>,
    pools: Vec<Pool>,
}

/// Жидкость одной секции.
struct Pool {
    /// Поверхность столбца каждой мокрой клетки, единицы формы от низа коробки.
    tops: Vec<i32>,
    flows: Vec<Flow>,
}

/// Что в клетке мира, если смотреть на неё из воды.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Probe {
    /// Целый блок или место за краем коробки: сюда ничего не попадёт.
    Solid,
    Dry,
    /// Вид жидкости и высота поверхности её столбца.
    Wet(u8, i64),
}

/// Выше этого поверхность не ищем.
const TALL: i32 = 512;

impl Bath {
    /// Осматривает клетки `low..=high` в тех секциях, которые нужны: остальные ничего о воде не говорят, их могло и не быть.
    /// `false` — жидкости там нет.
    pub fn look(&mut self, terrain: &Volume, blocks: &Blocks, low: [i32; 3], high: [i32; 3], needs: impl Fn([i32; 3]) -> bool) -> bool {
        self.level = None;
        self.low = low;
        self.high = high;
        self.seats.clear();
        self.pools.clear();
        let (from, to) = (low.map(|c| c >> 4), high.map(|c| c >> 4));
        let sections = || (from[1]..=to[1]).flat_map(move |y| (from[2]..=to[2]).flat_map(move |z| (from[0]..=to[0]).map(move |x| [x, y, z])));
        if !sections().any(|at| terrain.get(at).is_some_and(|s| s.any_wet) && needs(at)) {
            return false;
        }
        // по слоям: есть ли жидкость и есть ли место, где её нет
        let mut layers = vec![(false, false); (high[1] - low[1] + 1).max(0) as usize];
        let (mut kind, mut even, mut any) = (0u8, true, false);
        for at @ [sx, sy, sz] in sections().filter(|&at| needs(at)) {
            let section = terrain.get(at);
            let mask = part_of_row(low[0], high[0], sx);
            let mut wet_here = false;
            for y in low[1].max(sy * 16)..=high[1].min(sy * 16 + 15) {
                let layer = &mut layers[(y - low[1]) as usize];
                for z in low[2].max(sz * 16)..=high[2].min(sz * 16 + 15) {
                    let row = ((y & 15) << 4 | z & 15) as usize;
                    let (wet, filled) = section.map_or((0, 0), |s| (s.wet[row], s.full[row] | s.partial[row]));
                    wet_here |= wet & mask != 0;
                    layer.0 |= wet & mask != 0;
                    layer.1 |= !(wet | filled) & mask != 0;
                }
            }
            if let (true, Some(s)) = (wet_here, section) {
                any = true;
                even &= s.still != 0 && (kind == 0 || kind == s.still);
                kind = s.still;
            }
        }
        if !any {
            return false;
        }
        let surface = layers.iter().rposition(|l| l.0).unwrap_or(0);
        let mut top = low[1] + surface as i32;
        let drowned = surface + 1 == layers.len();
        if even && layers[..=surface].iter().all(|l| !l.1) {
            if drowned {
                top = self.climb(terrain, blocks, kind, top);
            }
            self.top = from_block(top) + from_units(Fluid::source(kind).height());
            self.level = Some((kind, self.top));
            return true;
        }
        // вода и над коробкой: выше неё в коробке ничего нет
        let above = if drowned { TALL } else { 0 };
        self.top = from_block(top + above) + from_units(Fluid::source(kind).height());
        self.seats.resize((0..3).map(|i| (to[i] - from[i] + 1) as usize).product(), 0);
        true
    }

    /// Коробка целиком под водой: где поверхность над ней.
    fn climb(&self, terrain: &Volume, blocks: &Blocks, kind: u8, top: i32) -> i32 {
        for z in self.low[2]..=self.high[2] {
            for x in self.low[0]..=self.high[0] {
                let at = [x, top, z];
                if fluid(terrain, blocks, at).kind == kind {
                    return surface(terrain, blocks, at).0;
                }
            }
        }
        top
    }

    /// Поверхности столбцов в мокрой секции коробки: место в `pools`.
    fn pool(&mut self, terrain: &Volume, blocks: &Blocks, section: &Section, at: [i32; 3]) -> usize {
        let (from, to) = (self.low.map(|c| c >> 4), self.high.map(|c| c >> 4));
        let wide = [0, 1, 2].map(|i| (to[i] - from[i] + 1) as usize);
        let place = [0, 1, 2].map(|i| (at[i] - from[i]) as usize);
        let seat = (place[1] * wide[2] + place[2]) * wide[0] + place[0];
        if self.seats[seat] != 0 {
            return self.seats[seat] as usize - 1;
        }
        // столбец продолжается в секции над этой
        let over = [at[0], at[1] + 1, at[2]];
        let above = terrain.get(over).filter(|s| at[1] < to[1] && s.wet[..16].iter().any(|&row| row != 0)).map(|s| self.pool(terrain, blocks, s, over));
        let mut tops = vec![i32::MIN; CELLS];
        let mask = part_of_row(self.low[0], self.high[0], at[0]);
        for y in (self.low[1].max(at[1] * 16)..=self.high[1].min(at[1] * 16 + 15)).rev() {
            for z in self.low[2].max(at[2] * 16)..=self.high[2].min(at[2] * 16 + 15) {
                let row = ((y & 15) << 4 | z & 15) as usize;
                let mut wet = section.wet[row] & mask;
                while wet != 0 {
                    let i = row << 4 | wet.trailing_zeros() as usize;
                    wet &= wet - 1;
                    let own = section.fluid(i, blocks);
                    let cell = [at[0] * 16 + (i & 15) as i32, y, z];
                    tops[i] = if y == self.high[1] {
                        let (top, own) = surface(terrain, blocks, cell);
                        (top - self.low[1]) * UNITS + own.height()
                    } else if fluid(terrain, blocks, [cell[0], y + 1, z]).kind != own.kind {
                        (y - self.low[1]) * UNITS + own.height()
                    } else if y & 15 < 15 {
                        tops[i + 256]
                    } else {
                        above.map_or(i32::MIN, |n| self.pools[n].tops[i & 255])
                    };
                }
            }
        }
        self.pools.push(Pool { tops, flows: Vec::new() });
        self.seats[seat] = self.pools.len() as u32;
        self.pools.len() - 1
    }

    fn holds(&self, at: [i32; 3]) -> bool {
        (0..3).all(|i| self.low[i] <= at[i] && at[i] <= self.high[i])
    }

    /// Что в клетке мира. Для ровной воды спрашивать незачем: есть `level`. Мир — тот же, что при осмотре.
    pub fn at(&mut self, terrain: &Volume, blocks: &Blocks, at: [i32; 3]) -> Probe {
        if self.seats.is_empty() || !self.holds(at) {
            return Probe::Solid;
        }
        let (place, i) = (at.map(|c| c >> 4), cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize));
        let Some(section) = terrain.get(place) else { return Probe::Dry };
        let kind = section.fluid(i, blocks).kind;
        if kind == 0 {
            return if section.shape(i, blocks) == CUBE { Probe::Solid } else { Probe::Dry };
        }
        let pool = self.pool(terrain, blocks, section, place);
        Probe::Wet(kind, from_block(self.low[1]) + from_units(self.pools[pool].tops[i]))
    }

    /// Течение в клетке мира.
    pub fn flow(&mut self, terrain: &Volume, blocks: &Blocks, at: [i32; 3]) -> Flow {
        let (place, i) = (at.map(|c| c >> 4), cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize));
        let Some(section) = terrain.get(place).filter(|s| !self.seats.is_empty() && self.holds(at) && s.fluid(i, blocks).kind != 0) else {
            return Flow::default();
        };
        let pool = self.pool(terrain, blocks, section, place);
        let flows = &mut self.pools[pool].flows;
        flows.resize(CELLS, Flow::default());
        if !flows[i].known {
            flows[i] = flow(terrain, blocks, at);
        }
        flows[i]
    }
}

/// Клетки строки секции `section`, попавшие в отрезок `low..=high`.
fn part_of_row(low: i32, high: i32, section: i32) -> u16 {
    let (from, to) = ((low - section * 16).max(0), (high - section * 16).min(15));
    if from > to { 0 } else { ((1u32 << (to + 1)) - (1u32 << from)) as u16 }
}

/// Жидкость в клетке мира.
#[inline]
pub fn fluid(terrain: &Volume, blocks: &Blocks, at: [i32; 3]) -> Fluid {
    match terrain.get(at.map(|c| c >> 4)) {
        Some(section) => section.fluid(cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize), blocks),
        None => Fluid::default(),
    }
}

/// Верхняя клетка столбца той же жидкости и что в ней.
fn surface(terrain: &Volume, blocks: &Blocks, from: [i32; 3]) -> (i32, Fluid) {
    let mut at = from;
    let mut own = fluid(terrain, blocks, at);
    while at[1] - from[1] < TALL {
        let above = fluid(terrain, blocks, [at[0], at[1] + 1, at[2]]);
        if above.kind != own.kind {
            break;
        }
        own = above;
        at[1] += 1;
    }
    (at[1], own)
}

/// `FlowingFluid.getFlow` в целых числах. Отличие одно: лёд для падающей струи — такая же стена, как и остальные блоки.
fn flow(terrain: &Volume, blocks: &Blocks, at: [i32; 3]) -> Flow {
    let own = fluid(terrain, blocks, at);
    let mut out = Flow { known: true, ..Flow::default() };
    let sides = [(0, -1i32), (0, 1), (2, -1), (2, 1)];
    for (axis, step) in sides {
        let mut beside = at;
        beside[axis] += step;
        let near = fluid(terrain, blocks, beside);
        let fall = if near.kind == own.kind {
            own.amount as i16 - near.amount as i16
        } else if near.kind != 0 || block_at(terrain, blocks, beside).1 {
            0
        } else {
            // рядом пусто: течёт туда, если этажом ниже та же жидкость
            let below = fluid(terrain, blocks, [beside[0], beside[1] - 1, beside[2]]);
            if below.kind == own.kind {
                own.amount as i16 - (below.amount as i16 - 8)
            } else {
                0
            }
        };
        if axis == 0 {
            out.x += step as i16 * fall;
        } else {
            out.z += step as i16 * fall;
        }
    }
    if own.falling {
        for (axis, step) in sides {
            let mut beside = at;
            beside[axis] += step;
            let above = [beside[0], beside[1] + 1, beside[2]];
            out.down |= is_wall(terrain, blocks, own, beside, axis, step > 0) || is_wall(terrain, blocks, own, above, axis, step > 0);
        }
    }
    out
}

/// Форма в клетке и держит ли блок течение.
fn block_at(terrain: &Volume, blocks: &Blocks, at: [i32; 3]) -> (u16, bool) {
    match terrain.get(at.map(|c| c >> 4)) {
        Some(section) => {
            let i = cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize);
            (section.shape(i, blocks), blocks.state(section.state(i)).solid)
        }
        None => (0, false),
    }
}

/// `FlowingFluid.isSolidFace`: ванильный код смотрит на дальнюю от струи грань соседа.
fn is_wall(terrain: &Volume, blocks: &Blocks, own: Fluid, at: [i32; 3], axis: usize, far: bool) -> bool {
    if fluid(terrain, blocks, at).kind == own.kind {
        return false;
    }
    let shape = blocks.shape(block_at(terrain, blocks, at).0);
    let nothing = Shape::empty();
    if far {
        seals(shape, &nothing, axis)
    } else {
        seals(&nothing, shape, axis)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::check::{in_parallel, Random};
    use crate::fixed::BLOCK;
    use crate::section::tests::{blocks, AIR, FALL, FENCE, LAVA, SLAB, STONE, STREAM, WATER, WET_SLAB};
    use crate::volume::tests::body;

    fn lake(depth: i32, hole: impl Fn(i32, i32, i32) -> u32) -> Vec<([i32; 3], u32)> {
        let mut cells = Vec::new();
        for y in 0..12 {
            for z in 0..40 {
                for x in 0..40 {
                    let own = hole(x, y, z);
                    cells.push(([x, y, z], if own != AIR { own } else if y == 0 { STONE } else if y < depth { WATER } else { AIR }));
                }
            }
        }
        cells
    }

    #[test]
    fn still_water_is_one_number() {
        let b = blocks();
        let top = |y: i64| y * BLOCK + from_units(228);
        // остров, затопленная плита и берег поверхности не портят
        let t = body(&lake(6, |x, y, z| if x < 5 && y < 9 || (x, y, z) == (20, 3, 20) { STONE } else if (x, y, z) == (21, 5, 20) { WET_SLAB } else { AIR }), &b);
        let mut bath = Bath::default();
        assert!(bath.look(&t, &b, [2, 2, 2], [30, 8, 30], |_| true));
        assert_eq!(bath.level, Some((1, top(5))));
        // коробка целиком под водой: поверхность найдена выше неё
        assert!(bath.look(&t, &b, [10, 1, 10], [30, 3, 30], |_| true));
        assert_eq!(bath.level, Some((1, top(5))));
        // выше воды и в камне жидкости нет
        assert!(!bath.look(&t, &b, [10, 6, 10], [30, 9, 30], |_| true));
        assert!(!bath.look(&t, &b, [0, 1, 0], [4, 8, 30], |_| true));
        // за краем загруженного — пусто, это уже не ровная вода
        assert!(bath.look(&t, &b, [30, 2, 30], [60, 4, 38], |_| true));
        assert_eq!(bath.level, None);
        assert_eq!(bath.at(&t, &b, [31, 2, 31]), Probe::Wet(1, top(5)));
        assert_eq!((bath.at(&t, &b, [50, 2, 31]), bath.at(&t, &b, [50, 2, 100])), (Probe::Dry, Probe::Solid));
        // пузырь под водой
        let t = body(&lake(6, |x, y, z| if (x, y, z) == (20, 3, 20) { FENCE } else { AIR }), &b);
        assert!(bath.look(&t, &b, [10, 2, 10], [30, 8, 30], |_| true) && bath.level.is_some(), "забор стоит в воде, а не в пузыре");
        let mut cells = lake(6, |_, _, _| AIR);
        cells.iter_mut().filter(|c| c.0 == [20, 3, 20]).for_each(|c| c.1 = AIR);
        let t = body(&cells, &b);
        assert!(bath.look(&t, &b, [10, 2, 10], [30, 8, 30], |_| true) && bath.level.is_none());
        assert_eq!((bath.at(&t, &b, [20, 3, 20]), bath.at(&t, &b, [20, 2, 20]), bath.at(&t, &b, [20, 4, 20])), (Probe::Dry, Probe::Wet(1, 2 * BLOCK + from_units(228)), Probe::Wet(1, top(5))));
    }

    /// `FlowingFluid.getFlow` и `getHeight`, записанные заново дробными, как в игре.
    fn vanilla(cells: &std::collections::HashMap<[i32; 3], u32>, b: &Blocks, at: [i32; 3]) -> ([f64; 3], f64) {
        let state = |at: [i32; 3]| cells.get(&at).copied().unwrap_or(AIR);
        let fluid = |at| b.state(state(at)).fluid;
        let own_height = |f: Fluid| f.amount as f64 / 9.0;
        let own = fluid(at);
        let affects = |f: Fluid| f.kind == 0 || f.kind == own.kind;
        let mut flow = [0.0f64; 3];
        for (dx, dz) in [(0, -1), (1, 0), (0, 1), (-1, 0)] {
            let near = [at[0] + dx, at[1], at[2] + dz];
            if !affects(fluid(near)) {
                continue;
            }
            let mut height = own_height(fluid(near));
            let mut distance = 0.0;
            if height == 0.0 {
                if !b.state(state(near)).solid {
                    let below = fluid([near[0], near[1] - 1, near[2]]);
                    if affects(below) {
                        height = own_height(below);
                        if height > 0.0 {
                            distance = own_height(own) - (height - 8.0 / 9.0);
                        }
                    }
                }
            } else {
                distance = own_height(own) - height;
            }
            flow[0] += dx as f64 * distance;
            flow[2] += dz as f64 * distance;
        }
        let normalize = |v: [f64; 3]| {
            let n = v.iter().map(|c| c * c).sum::<f64>().sqrt();
            if n < 1e-5 { [0.0; 3] } else { v.map(|c| c / n) }
        };
        if own.falling {
            let wall = |at: [i32; 3]| fluid(at).kind != own.kind && b.state(state(at)).shape == crate::shape::CUBE;
            if [(0, -1), (1, 0), (0, 1), (-1, 0)].iter().any(|(dx, dz)| wall([at[0] + dx, at[1], at[2] + dz]) || wall([at[0] + dx, at[1] + 1, at[2] + dz])) {
                flow = normalize(flow);
                flow[1] -= 6.0;
            }
        }
        let above = fluid([at[0], at[1] + 1, at[2]]);
        (normalize(flow), if above.kind == own.kind { 1.0 } else { own_height(own) })
    }

    #[test]
    fn rivers_flow_as_in_the_game() {
        let b = blocks();
        in_parallel(24, |round| {
            let mut r = Random::new(500 + round as u64);
            let mut cells = std::collections::HashMap::new();
            for y in 0..10 {
                for z in 0..10 {
                    for x in 0..10 {
                        let state = match r.range(0, 14) {
                            0..=2 => WATER,
                            3..=6 => STREAM + r.range(1, 8) as u32,
                            7 => FALL,
                            8 => LAVA,
                            9 => STONE,
                            10 => SLAB,
                            _ => AIR,
                        };
                        cells.insert([x, y, z], state);
                    }
                }
            }
            // куда бы ни пришлись границы секций
            let from = [0, 1, 2].map(|_| r.range(-20, 20) as i32);
            let far = |at: [i32; 3]| [0, 1, 2].map(|i| at[i] + from[i]);
            let list: Vec<_> = cells.iter().map(|(a, s)| (far(*a), *s)).collect();
            let t = body(&list, &b);
            let mut bath = Bath::default();
            assert!(bath.look(&t, &b, far([1, 1, 1]), far([8, 8, 8]), |_| true));
            assert!(bath.level.is_none());
            for y in 1..9 {
                for z in 1..9 {
                    for x in 1..9 {
                        let at = [x, y, z];
                        let own = b.state(cells[&at]).fluid;
                        let found = bath.at(&t, &b, far(at));
                        let Probe::Wet(kind, surface) = found else {
                            assert_eq!((own.kind, found == Probe::Solid), (0, cells[&at] == STONE));
                            continue;
                        };
                        assert_eq!(kind, own.kind);
                        // поверхность: вверх по столбцу, пока жидкость та же
                        let mut top = y;
                        while cells.get(&[x, top + 1, z]).is_some_and(|&s| b.state(s).fluid.kind == own.kind) {
                            top += 1;
                        }
                        let want = top as f64 + vanilla(&cells, &b, [x, top, z]).1;
                        assert!((surface as f64 / BLOCK as f64 - from[1] as f64 - want).abs() < 0.003);
                        assert!(surface <= bath.top);
                        let (want, _) = vanilla(&cells, &b, at);
                        let flow = bath.flow(&t, &b, far(at));
                        let side = ((flow.x as f64).powi(2) + (flow.z as f64).powi(2)).sqrt();
                        let mut got = if side > 0.0 { [flow.x as f64 / side, 0.0, flow.z as f64 / side] } else { [0.0; 3] };
                        if flow.down {
                            got[1] = -6.0;
                            let n = got.iter().map(|c| c * c).sum::<f64>().sqrt();
                            got = got.map(|c| c / n);
                        }
                        assert!((0..3).all(|i| (got[i] - want[i]).abs() < 1e-9), "раунд {round}, {at:?}: {got:?} вместо {want:?}");
                    }
                }
            }
        });
    }
}
