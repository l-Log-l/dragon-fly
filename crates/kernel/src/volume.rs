//! Секции одного тела. Рельеф мира и конструкция устроены одинаково: разница только в позе.

use crate::features::Features;
use crate::fixed::{block, fraction, Point, UNITS, UNIT_SHIFT};
use crate::section::{cell, Blocks, Rows, Section, ROWS};
use crate::shape::EMPTY;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Arc;

/// Следующее издание. Ни у двух разных секций, ни у двух разных тел оно не совпадёт, а само число ничего не значит.
fn edition() -> u64 {
    static LAST: AtomicU64 = AtomicU64::new(0);
    LAST.fetch_add(1, Ordering::Relaxed) + 1
}

/// Секция и всё, что про неё посчитано. Блоки и углы на месте не меняются, а только заменяются: копия тела держит те же самые.
#[derive(Clone)]
pub struct Entry {
    pub at: [i32; 3],
    pub section: Arc<Section>,
    /// Углы и рёбра. Считаются при первой надобности, забываются при изменении секции или её соседа.
    pub features: Option<Arc<Features>>,
    /// Наименьшая коробка со всеми формами секции, в единицах формы от её угла. `None` — секция пуста.
    pub bounds: Option<[i32; 6]>,
    /// Сколько секций здесь и вокруг (3×3×3) держат формы, выходящие за клетку.
    pub large_near: u8,
    /// Когда секция была нужна в последний раз; счёт ведёт владелец.
    pub used: u32,
    /// Другое, как только сменилось что-нибудь из этого: блоки, углы и рёбра, формы по соседству. См. [`Volume::edition`].
    pub edition: u64,
}

/// Секции по номеру `SectionPos`: открытая адресация, без выделений при поиске.
pub struct Volume {
    /// Место в `entries` + 1; 0 — свободно.
    table: Vec<u32>,
    entries: Vec<Entry>,
    /// Секций с формами, выходящими за клетку.
    large: usize,
    edition: u64,
}

/// Номер секции одним числом, как `SectionPos.asLong`.
#[inline]
pub fn key(at: [i32; 3]) -> u64 {
    (at[0] as u64 & 0x3F_FFFF) << 42 | (at[2] as u64 & 0x3F_FFFF) << 20 | (at[1] as u64 & 0xF_FFFF)
}

#[inline]
fn hash(at: [i32; 3]) -> usize {
    (key(at).wrapping_mul(0x9E37_79B9_7F4A_7C15) >> 32) as usize
}

/// Сосед номер 0..27; 13 — сама секция.
#[inline]
fn around(at: [i32; 3], i: i32) -> [i32; 3] {
    [at[0] + i % 3 - 1, at[1] + i / 9 - 1, at[2] + i / 3 % 3 - 1]
}

impl Volume {
    pub fn new() -> Volume {
        Volume { table: vec![0; 16], entries: Vec::new(), large: 0, edition: edition() }
    }

    /// Издание: пока оно то же, в теле не сменилось ничего. По нему узнают, верно ли ещё посчитанное раньше.
    #[inline]
    pub fn edition(&self) -> u64 {
        self.edition
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }

    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    pub fn entries(&self) -> &[Entry] {
        &self.entries
    }

    /// Есть ли в теле формы, выходящие за клетку.
    #[inline]
    pub fn has_large(&self) -> bool {
        self.large > 0
    }

    /// Место секции в `entries`.
    #[inline]
    pub fn find(&self, at: [i32; 3]) -> Option<usize> {
        let mask = self.table.len() - 1;
        let mut slot = hash(at) & mask;
        while self.table[slot] != 0 {
            let index = self.table[slot] as usize - 1;
            if self.entries[index].at == at {
                return Some(index);
            }
            slot = (slot + 1) & mask;
        }
        None
    }

    #[inline]
    pub fn get(&self, at: [i32; 3]) -> Option<&Section> {
        match self.find(at) {
            Some(index) => Some(&self.entries[index].section),
            None => None,
        }
    }

    /// Кладёт новую копию секции на место прежней. Если формы блоков те же, готовые углы и рёбра остаются.
    pub fn put(&mut self, at: [i32; 3], section: Section, blocks: &Blocks) {
        let section = Arc::new(section);
        let bounds = section.bounds();
        let large = !section.large.is_empty();
        let mut changed = [u16::MAX; ROWS];
        let was_large = match self.find(at) {
            Some(index) => {
                let entry = &mut self.entries[index];
                changed = section.changed(&entry.section, blocks);
                let was = !entry.section.large.is_empty();
                entry.section = section;
                entry.bounds = bounds;
                was
            }
            None => {
                let large_near = self.large_around(at);
                self.entries.push(Entry { at, section, features: None, bounds, large_near, used: 0, edition: 0 });
                if self.entries.len() * 2 > self.table.len() {
                    self.rebuild(self.table.len() * 2);
                } else {
                    self.link(self.entries.len() - 1);
                }
                false
            }
        };
        self.changed(at, &changed, was_large, large);
    }

    /// Отмечает, когда секция нужна.
    pub fn stamp(&mut self, index: usize, when: u32) {
        self.entries[index].used = when;
    }

    pub fn remove(&mut self, at: [i32; 3]) -> bool {
        let Some(index) = self.find(at) else {
            return false;
        };
        let was_large = !self.entries[index].section.large.is_empty();
        self.unlink(index);
        let last = self.entries.len() - 1;
        if index != last {
            let slot = self.slot_of(last);
            self.table[slot] = index as u32 + 1;
        }
        self.entries.swap_remove(index);
        self.changed(at, &[u16::MAX; ROWS], was_large, false);
        true
    }

    /// Место таблицы, где записана секция.
    fn slot_of(&self, index: usize) -> usize {
        let mask = self.table.len() - 1;
        let mut slot = hash(self.entries[index].at) & mask;
        while self.table[slot] as usize != index + 1 {
            slot = (slot + 1) & mask;
        }
        slot
    }

    /// Освобождает место в таблице и подвигает тех, кто встал дальше из-за него: пустых меток не остаётся.
    fn unlink(&mut self, index: usize) {
        let mask = self.table.len() - 1;
        let mut hole = self.slot_of(index);
        self.table[hole] = 0;
        let mut slot = (hole + 1) & mask;
        while self.table[slot] != 0 {
            let home = hash(self.entries[self.table[slot] as usize - 1].at) & mask;
            if slot.wrapping_sub(home) & mask >= slot.wrapping_sub(hole) & mask {
                self.table[hole] = self.table[slot];
                self.table[slot] = 0;
                hole = slot;
            }
            slot = (slot + 1) & mask;
        }
    }

    fn link(&mut self, index: usize) {
        let mask = self.table.len() - 1;
        let mut slot = hash(self.entries[index].at) & mask;
        while self.table[slot] != 0 {
            slot = (slot + 1) & mask;
        }
        self.table[slot] = index as u32 + 1;
    }

    fn rebuild(&mut self, size: usize) {
        self.table = vec![0; size];
        for index in 0..self.entries.len() {
            self.link(index);
        }
    }

    fn large_around(&self, at: [i32; 3]) -> u8 {
        let mut count = 0;
        if self.large > 0 {
            for i in 0..27 {
                if let Some(section) = self.get(around(at, i)) {
                    count += !section.large.is_empty() as u8;
                }
            }
        }
        count
    }

    /// Секция сменилась. Углы соседней секции зависят от клеток у общего края: пересчитать надо только тех, до кого
    /// перемены достают.
    fn changed(&mut self, at: [i32; 3], cells: &Rows, was_large: bool, large: bool) {
        self.large = self.large + large as usize - was_large as usize;
        self.edition = edition();
        let reach = if large || was_large { 2 } else { 1 };
        for i in 0..27 {
            if let Some(index) = self.find(around(at, i)) {
                let entry = &mut self.entries[index];
                entry.large_near = entry.large_near + large as u8 - was_large as u8;
                let stale = entry.features.is_some() && touches_side(cells, [i % 3 - 1, i / 9 - 1, i / 3 % 3 - 1], reach);
                if stale {
                    entry.features = None;
                }
                if stale || large != was_large || i == 13 {
                    entry.edition = self.edition;
                }
            }
        }
    }

    /// Секция с её 26 соседями.
    pub fn hood(&self, at: [i32; 3]) -> Hood<'_> {
        let mut near = [None; 27];
        for i in 0..27i32 {
            near[i as usize] = self.get(around(at, i));
        }
        Hood { near }
    }

    /// Считает углы и рёбра секции, если их ещё нет.
    pub fn prepare(&mut self, index: usize, blocks: &Blocks) {
        if self.entries[index].features.is_none() {
            let found = Features::find(&self.hood(self.entries[index].at), blocks);
            self.edition = edition();
            self.entries[index].features = Some(Arc::new(found));
            self.entries[index].edition = self.edition;
        }
    }

    /// Вынимает блоки из клеток `cells`. В `lost` записывает секции, чьи углы и рёбра были готовы, а теперь устарели.
    pub fn pierce(&mut self, cells: &[[i32; 3]], blocks: &Blocks, lost: &mut Vec<[i32; 3]>) {
        let mut cells = cells.to_vec();
        cells.sort_unstable_by_key(|at| at.map(|c| c >> 4));
        for part in cells.chunk_by(|a, b| a.map(|c| c >> 4) == b.map(|c| c >> 4)) {
            let at = part[0].map(|c| c >> 4);
            let Some(section) = self.get(at) else {
                continue;
            };
            let holes: Vec<u16> = part.iter().map(|at| cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize) as u16).collect();
            let section = section.without(&holes, blocks);
            let ready: [Option<usize>; 27] = std::array::from_fn(|i| self.find(around(at, i as i32)).filter(|&n| self.entries[n].features.is_some()));
            self.put(at, section, blocks);
            // секция только заменилась, поэтому номера прежние
            lost.extend(ready.into_iter().flatten().filter(|&n| self.entries[n].features.is_none()).map(|n| self.entries[n].at));
        }
    }

    /// Копия той части тела, чьи секции подходят. У крайних из них углы посчитаны по настоящим соседям, но пересчитать их
    /// заново можно, только если соседи тоже взяты.
    pub fn part(&self, wanted: impl Fn([i32; 3]) -> bool) -> Volume {
        let mut out = Volume::new();
        out.entries = self.entries.iter().filter(|e| wanted(e.at)).cloned().collect();
        out.large = out.entries.iter().filter(|e| !e.section.large.is_empty()).count();
        out.rebuild((out.entries.len() * 2).next_power_of_two().max(16));
        out
    }

    /// Держатся ли за клетку тела соседние блоки.
    #[inline]
    pub fn holds(&self, at: [i32; 3]) -> bool {
        self.get(at.map(|c| c >> 4)).is_some_and(|s| s.holds(((at[1] & 15) << 4 | at[2] & 15) as usize) >> (at[0] & 15) & 1 == 1)
    }

    /// Чей блок занимает точку тела.
    pub fn block_at(&self, point: &Point, blocks: &Blocks) -> Option<[i32; 3]> {
        let at = point.map(block);
        let units = point.map(|c| (fraction(c) >> UNIT_SHIFT) as i32);
        let holds = |step: [i32; 3]| {
            let at = [0, 1, 2].map(|i| at[i] + step[i]);
            let shape = self.shape(at, blocks);
            (shape != EMPTY && blocks.shape(shape).holds([0, 1, 2].map(|i| units[i] - step[i] * UNITS))).then_some(at)
        };
        // забор выше своей клетки: точка над ним — тоже его
        holds([0; 3]).or_else(|| if self.has_large() { (0..27).find_map(|i| holds([i % 3 - 1, i / 9 - 1, i / 3 % 3 - 1])) } else { None })
    }

    /// Липкий ли блок в клетке тела.
    pub fn is_sticky(&self, at: [i32; 3]) -> bool {
        self.get(at.map(|c| c >> 4)).is_some_and(|s| s.is_sticky(cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize)))
    }

    /// Форма блока в клетке тела.
    #[inline]
    pub fn shape(&self, at: [i32; 3], blocks: &Blocks) -> u16 {
        match self.get([at[0] >> 4, at[1] >> 4, at[2] >> 4]) {
            Some(section) => section.shape(cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize), blocks),
            None => EMPTY,
        }
    }
}

/// Есть ли отмеченные клетки не дальше `reach` от соседа, стоящего по смещению `step`.
fn touches_side(cells: &Rows, step: [i32; 3], reach: i32) -> bool {
    let range = |s: i32| match s {
        0 => (0, 15),
        1 => (16 - reach, 15),
        _ => (0, reach - 1),
    };
    let (x, y, z) = (range(step[0]), range(step[1]), range(step[2]));
    let mask = (((1u32 << (x.1 - x.0 + 1)) - 1) << x.0) as u16;
    for row_y in y.0..=y.1 {
        for row_z in z.0..=z.1 {
            if cells[(row_y << 4 | row_z) as usize] & mask != 0 {
                return true;
            }
        }
    }
    false
}

impl Default for Volume {
    fn default() -> Self {
        Volume::new()
    }
}

/// Секция и соседи. Клетки считаются от угла средней секции: от -16 до 31 по каждой оси.
pub struct Hood<'a> {
    near: [Option<&'a Section>; 27],
}

impl<'a> Hood<'a> {
    /// Сосед по смещению -1..=1.
    #[inline]
    pub fn section(&self, x: i32, y: i32, z: i32) -> Option<&'a Section> {
        self.near[(x + 1 + (z + 1) * 3 + (y + 1) * 9) as usize]
    }

    #[inline]
    pub fn shape(&self, at: [i32; 3], blocks: &Blocks) -> u16 {
        match self.section(at[0] >> 4, at[1] >> 4, at[2] >> 4) {
            Some(s) => s.shape(cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize), blocks),
            None => EMPTY,
        }
    }

    pub fn any_large(&self) -> bool {
        for s in self.near {
            if let Some(s) = s {
                if !s.large.is_empty() {
                    return true;
                }
            }
        }
        false
    }
}

#[cfg(test)]
pub mod tests {
    use super::*;
    use crate::check::Random;
    use crate::section::tests::{blocks, section_of, AIR, FENCE, SLAB, STONE};
    use crate::section::{Packed, CELLS};
    use std::collections::HashMap;

    /// Тело из отдельных блоков: клетка → состояние.
    pub fn body(cells: &[([i32; 3], u32)], blocks: &Blocks) -> Volume {
        let mut by_section: HashMap<[i32; 3], Vec<u32>> = HashMap::new();
        for (at, state) in cells {
            let states = by_section.entry(at.map(|c| c >> 4)).or_insert_with(|| vec![AIR; CELLS]);
            states[cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize)] = *state;
        }
        let mut volume = Volume::new();
        let mut order: Vec<_> = by_section.into_iter().collect();
        order.sort_by_key(|(at, _)| *at);
        for (at, states) in order {
            volume.put(at, section_of(&states, blocks), blocks);
        }
        volume
    }

    #[test]
    fn behaves_like_a_map() {
        let b = blocks();
        let mut r = Random::new(10);
        let mut volume = Volume::new();
        let mut want: HashMap<[i32; 3], u32> = HashMap::new();
        for _ in 0..20_000 {
            let at = [r.range(-6, 6) as i32 * 300_000, r.range(-4, 20) as i32, r.range(-6, 6) as i32];
            if r.chance(60) {
                let state = r.range(0, 5) as u32;
                volume.put(at, Section::new(Packed::single(state), Vec::new(), &b), &b);
                want.insert(at, state);
            } else {
                assert_eq!(volume.remove(at), want.remove(&at).is_some());
            }
            assert_eq!(volume.len(), want.len());
        }
        for (at, state) in &want {
            assert_eq!(volume.get(*at).unwrap().state(77), *state);
            let fences = (0..27).filter(|&i| want.get(&around(*at, i)) == Some(&FENCE)).count();
            assert_eq!(volume.entries()[volume.find(*at).unwrap()].large_near as usize, fences);
        }
        assert_eq!(volume.has_large(), want.values().any(|&s| s == FENCE));
    }

    #[test]
    fn pierced_body_equals_a_body_built_without_these_blocks() {
        let b = blocks();
        crate::check::in_parallel(8, |round| {
            let mut r = Random::new(300 + round as u64);
            let mut cells: HashMap<[i32; 3], u32> = HashMap::new();
            for _ in 0..3000 {
                cells.insert([r.range(-20, 20) as i32, r.range(-20, 20) as i32, r.range(-20, 20) as i32], [STONE, STONE, SLAB, FENCE][r.range(0, 4) as usize]);
            }
            let list = |cells: &HashMap<[i32; 3], u32>| {
                let mut all: Vec<_> = cells.iter().map(|(at, state)| (*at, *state)).collect();
                all.sort();
                all
            };
            let mut v = body(&list(&cells), &b);
            (0..v.len()).for_each(|i| v.prepare(i, &b));
            for _ in 0..12 {
                let all = list(&cells);
                let holes: Vec<[i32; 3]> = (0..r.range(1, 60)).map(|_| all[r.range(0, all.len() as i64) as usize].0).collect();
                cells.retain(|at, _| !holes.contains(at));
                let mut lost = Vec::new();
                v.pierce(&holes, &b, &mut lost);
                assert!(lost.iter().all(|&at| v.entries[v.find(at).unwrap()].features.is_none()));
                for at in lost {
                    let index = v.find(at).unwrap();
                    v.prepare(index, &b);
                }
                let mut want = body(&list(&cells), &b);
                (0..want.len()).for_each(|i| want.prepare(i, &b));
                assert_eq!(v.has_large(), want.has_large());
                for entry in v.entries() {
                    let found = entry.features.as_ref().expect("готовое осталось готовым");
                    let Some(other) = want.find(entry.at) else {
                        assert!(entry.bounds.is_none() && found.corners.iter().all(|c| c.is_empty()), "{:?} {:?}", entry.bounds, found.corners);
                        continue;
                    };
                    let other = &want.entries()[other];
                    let sound = other.features.as_ref().unwrap();
                    assert!(entry.bounds == other.bounds && entry.large_near == other.large_near);
                    assert!(found.corners == sound.corners && found.edges == sound.edges && found.edge_cells == sound.edge_cells);
                }
            }
        });
    }

    #[test]
    fn part_of_a_body_is_the_same_there() {
        let b = blocks();
        let mut r = Random::new(17);
        let cells: Vec<_> = (0..4000).map(|_| ([r.range(-40, 40) as i32, r.range(-40, 40) as i32, r.range(-40, 40) as i32], [STONE, FENCE][r.range(0, 2) as usize])).collect();
        let mut v = body(&cells, &b);
        (0..v.len()).for_each(|i| v.prepare(i, &b));
        let part = v.part(|at| at[0] >= 0 && at[1] < 1);
        assert_eq!(part.len(), v.entries().iter().filter(|e| e.at[0] >= 0 && e.at[1] < 1).count());
        for entry in v.entries() {
            assert_eq!(part.find(entry.at).is_some(), entry.at[0] >= 0 && entry.at[1] < 1);
            if let Some(i) = part.find(entry.at) {
                let copy = &part.entries()[i];
                assert!(copy.features.as_ref().unwrap().corners == entry.features.as_ref().unwrap().corners);
                assert_eq!((copy.section.states(), copy.bounds), (entry.section.states(), entry.bounds));
            }
        }
    }

    #[test]
    fn point_belongs_to_the_block_it_is_in() {
        use crate::fixed::{from_block, from_units};
        let b = blocks();
        let v = body(&[([0, 0, 0], STONE), ([-1, 0, 0], SLAB), ([3, 0, 3], FENCE)], &b);
        let mut r = Random::new(5);
        for _ in 0..20_000 {
            let at = [r.range(-512, 1280) as i32, r.range(-256, 768) as i32, r.range(-256, 1280) as i32];
            let inside = |b: [i32; 6]| (0..3).all(|i| b[i] <= at[i] && at[i] < b[i + 3]);
            let want = if inside([0, 0, 0, 256, 256, 256]) {
                Some([0, 0, 0])
            } else if inside([-256, 0, 0, 0, 128, 256]) {
                Some([-1, 0, 0])
            } else if inside([768 + 96, 0, 768 + 96, 768 + 160, 384, 768 + 160]) || inside([768 + 112, 0, 768, 768 + 144, 384, 768 + 96]) {
                Some([3, 0, 3])
            } else {
                None
            };
            let point = at.map(|c| from_units(c) + r.range(0, 1 << UNIT_SHIFT));
            assert_eq!(v.block_at(&point, &b), want, "{at:?}");
        }
        assert_eq!(v.block_at(&[from_block(100), 0, 0], &b), None);
    }

    #[test]
    fn neighbours_are_told_about_a_change() {
        let b = blocks();
        let mut v = body(&[([15, 0, 0], STONE), ([16, 0, 0], STONE), ([80, 0, 0], STONE)], &b);
        for i in 0..v.len() {
            v.prepare(i, &b);
        }
        let near = v.find([0, 0, 0]).unwrap();
        let far = v.find([5, 0, 0]).unwrap();
        v.put([1, 0, 0], Section::new(Packed::single(AIR), Vec::new(), &b), &b);
        assert!(v.entries()[near].features.is_none(), "сосед изменился — углы у шва пересчитать");
        assert!(v.entries()[far].features.is_some(), "дальняя секция ни при чём");
    }

    #[test]
    fn features_stay_right_after_any_change() {
        // после каждой правки готовые углы обязаны совпасть с посчитанными заново
        let b = blocks();
        crate::check::in_parallel(8, |round| {
            let mut r = Random::new(80 + round as u64);
            let mut states = vec![vec![AIR; CELLS]; 8];
            let place = |i: usize| [i as i32 & 1, i as i32 >> 1 & 1, i as i32 >> 2];
            let mut v = Volume::new();
            for i in 0..8 {
                for state in states[i].iter_mut() {
                    *state = if r.chance(30) { STONE } else { AIR };
                }
                v.put(place(i), section_of(&states[i], &b), &b);
            }
            let mut kept = 0;
            for _ in 0..60 {
                for i in 0..8 {
                    v.prepare(i, &b);
                }
                let i = r.range(0, 8) as usize;
                states[i][r.range(0, CELLS as i64) as usize] = [AIR, STONE, SLAB, FENCE][r.range(0, 4) as usize];
                v.put(place(i), section_of(&states[i], &b), &b);
                for entry in v.entries() {
                    if let Some(old) = &entry.features {
                        kept += 1;
                        let new = Features::find(&v.hood(entry.at), &b);
                        assert!(old.corners == new.corners && old.edges == new.edges && old.edge_cells == new.edge_cells);
                    }
                }
            }
            assert!(kept > 200, "лишнего не пересчитываем: сохранилось {kept}");
        });
    }
}
