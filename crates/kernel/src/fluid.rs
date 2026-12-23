//! Жидкость мира вокруг тела: где она, до какой высоты стоит и куда течёт. Правила — самого Minecraft (`FlowingFluid`).

use crate::fixed::{from_block, from_units, UNITS};
use crate::section::{cell, Blocks};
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
/// поверхность своя у каждой клетки.
#[derive(Default)]
pub struct Bath {
    low: [i32; 3],
    size: [usize; 3],
    /// Поверхность одна на всю коробку: вид жидкости и высота.
    pub level: Option<(u8, i64)>,
    /// Выше этого жидкости в коробке нет.
    pub top: i64,
    /// Клетки по порядку y, z, x: вид жидкости, поверхность её столбца (единицы формы от низа коробки) и течение.
    kinds: Vec<u8>,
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
/// В `Bath::kinds`: целый блок.
const SOLID: u8 = u8::MAX;

impl Bath {
    /// Осматривает клетки `low..=high` в тех секциях, которые нужны: остальные ничего о воде не говорят, их могло и не быть.
    /// `false` — жидкости там нет.
    pub fn look(&mut self, terrain: &Volume, blocks: &Blocks, low: [i32; 3], high: [i32; 3], needs: impl Fn([i32; 3]) -> bool) -> bool {
        self.level = None;
        self.low = low;
        self.size = [0, 1, 2].map(|i| (high[i] - low[i] + 1).max(0) as usize);
        self.kinds.clear();
        self.tops.clear();
        self.flows.clear();
        // по слоям: есть ли жидкость и есть ли место, где её нет
        let mut layers = vec![(false, false); self.size[1]];
        let (mut kind, mut even, mut any) = (0u8, true, false);
        for sy in low[1] >> 4..=high[1] >> 4 {
            for sz in low[2] >> 4..=high[2] >> 4 {
                for sx in low[0] >> 4..=high[0] >> 4 {
                    if !needs([sx, sy, sz]) {
                        continue;
                    }
                    let section = terrain.get([sx, sy, sz]);
                    let (from, to) = ((low[0] - sx * 16).max(0), (high[0] - sx * 16).min(15));
                    let mask = ((1u32 << (to + 1)) - (1u32 << from)) as u16;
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
            }
        }
        if !any {
            return false;
        }
        let surface = layers.iter().rposition(|l| l.0).unwrap_or(0);
        if even && layers[..=surface].iter().all(|l| !l.1) {
            let mut top = low[1] + surface as i32;
            if surface + 1 == layers.len() {
                top = self.climb(terrain, blocks, kind, top);
            }
            self.top = from_block(top) + from_units(Fluid::source(kind).height());
            self.level = Some((kind, self.top));
            return true;
        }
        self.survey(terrain, blocks);
        self.top = from_block(low[1]) + from_units(self.tops.iter().copied().max().unwrap_or(0));
        true
    }

    /// Коробка целиком под водой: где поверхность над ней.
    fn climb(&self, terrain: &Volume, blocks: &Blocks, kind: u8, top: i32) -> i32 {
        for z in 0..self.size[2] as i32 {
            for x in 0..self.size[0] as i32 {
                let at = [self.low[0] + x, top, self.low[2] + z];
                if fluid(terrain, blocks, at).kind == kind {
                    return surface(terrain, blocks, at).0;
                }
            }
        }
        top
    }

    /// Поверхность у каждой клетки своя.
    fn survey(&mut self, terrain: &Volume, blocks: &Blocks) {
        let [wide, high, deep] = self.size;
        self.kinds.resize(wide * high * deep, 0);
        self.tops.resize(wide * high * deep, i32::MIN);
        self.flows.resize(wide * high * deep, Flow::default());
        let layer = wide * deep;
        for y in (0..high).rev() {
            for z in 0..deep {
                for x in 0..wide {
                    let at = [self.low[0] + x as i32, self.low[1] + y as i32, self.low[2] + z as i32];
                    let i = (y * deep + z) * wide + x;
                    let found = fluid(terrain, blocks, at);
                    if found.kind == 0 {
                        self.kinds[i] = if block_at(terrain, blocks, at).0 == CUBE { SOLID } else { 0 };
                        continue;
                    }
                    self.kinds[i] = found.kind;
                    self.tops[i] = if y + 1 < high && self.kinds[i + layer] == found.kind {
                        self.tops[i + layer]
                    } else if y + 1 < high {
                        y as i32 * UNITS + found.height()
                    } else {
                        let (top, own) = surface(terrain, blocks, at);
                        (top - self.low[1]) * UNITS + own.height()
                    };
                }
            }
        }
    }

    fn index(&self, at: [i32; 3]) -> Option<usize> {
        let mut to = [0usize; 3];
        for i in 0..3 {
            let own = at[i].wrapping_sub(self.low[i]);
            if own < 0 || own as usize >= self.size[i] {
                return None;
            }
            to[i] = own as usize;
        }
        Some((to[1] * self.size[2] + to[2]) * self.size[0] + to[0])
    }

    /// Что в клетке мира. Для ровной воды спрашивать незачем: есть `level`.
    #[inline]
    pub fn at(&self, at: [i32; 3]) -> Probe {
        let Some(i) = self.index(at) else { return Probe::Solid };
        match self.kinds.get(i) {
            None | Some(&SOLID) => Probe::Solid,
            Some(0) => Probe::Dry,
            Some(&kind) => Probe::Wet(kind, from_block(self.low[1]) + from_units(self.tops[i])),
        }
    }

    /// Течение в клетке мира.
    pub fn flow(&mut self, terrain: &Volume, blocks: &Blocks, at: [i32; 3]) -> Flow {
        let Some(i) = self.index(at) else { return Flow::default() };
        if self.flows.is_empty() || matches!(self.kinds[i], 0 | SOLID) {
            return Flow::default();
        }
        if !self.flows[i].known {
            self.flows[i] = flow(terrain, blocks, at);
        }
        self.flows[i]
    }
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
        assert_eq!(bath.at([31, 2, 31]), Probe::Wet(1, top(5)));
        assert_eq!((bath.at([50, 2, 31]), bath.at([50, 2, 100])), (Probe::Dry, Probe::Solid));
        // пузырь под водой
        let t = body(&lake(6, |x, y, z| if (x, y, z) == (20, 3, 20) { FENCE } else { AIR }), &b);
        assert!(bath.look(&t, &b, [10, 2, 10], [30, 8, 30], |_| true) && bath.level.is_some(), "забор стоит в воде, а не в пузыре");
        let mut cells = lake(6, |_, _, _| AIR);
        cells.iter_mut().filter(|c| c.0 == [20, 3, 20]).for_each(|c| c.1 = AIR);
        let t = body(&cells, &b);
        assert!(bath.look(&t, &b, [10, 2, 10], [30, 8, 30], |_| true) && bath.level.is_none());
        assert_eq!((bath.at([20, 3, 20]), bath.at([20, 2, 20]), bath.at([20, 4, 20])), (Probe::Dry, Probe::Wet(1, 2 * BLOCK + from_units(228)), Probe::Wet(1, top(5))));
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
            let list: Vec<_> = cells.iter().map(|(a, s)| (*a, *s)).collect();
            let t = body(&list, &b);
            let mut bath = Bath::default();
            assert!(bath.look(&t, &b, [1, 1, 1], [8, 8, 8], |_| true));
            assert!(bath.level.is_none());
            for y in 1..9 {
                for z in 1..9 {
                    for x in 1..9 {
                        let at = [x, y, z];
                        let own = b.state(cells[&at]).fluid;
                        let found = bath.at(at);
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
                        assert!((surface as f64 / BLOCK as f64 - want).abs() < 0.003);
                        let (want, _) = vanilla(&cells, &b, at);
                        let flow = bath.flow(&t, &b, at);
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
