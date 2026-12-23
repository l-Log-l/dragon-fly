//! На какие куски распалось тело.
//!
//! Держатся друг за друга блоки, чьи клетки касаются гранью или ребром, какой бы формы они ни были. Ребро нужно наклонным
//! обшивкам: ступеньки толщиной в блок других общих граней не имеют, и корабль рассыпался бы на полоски. Угла мало.
//!
//! Сплошной отрезок строки уже одно целое, поэтому объединяются не блоки, а отрезки: шестнадцать клеток соседних строк
//! сравниваются одной операцией.
//!
//! Почти всегда вынутый блок ничего не разделяет, и это видно сразу: его соседи держатся друг за друга в обход него
//! ([`Holes::may_split`]). Всё тело обходится, только когда рядом обхода не нашлось.

use crate::section::{Rows, ROWS};
use crate::volume::Volume;

/// Отвалившийся кусок.
#[derive(Clone, PartialEq, Eq, Debug)]
pub struct Piece {
    pub count: u32,
    /// Секции и клетки куска в них.
    pub cells: Vec<([i32; 3], Rows)>,
}

/// Больше стольких вынутых блоков по одному не проверяем: обойти тело целиком дешевле.
const MANY: usize = 64;
/// Клетки куба 3×3×3 с номерами `x + 3·z + 9·y`: все, кто держится за середину, — без углов и её самой.
const HOLDERS: u32 = {
    let (mut mask, mut i) = (0, 0);
    while i < 27 {
        let away = (i % 3 != 1) as u32 + (i / 3 % 3 != 1) as u32 + (i / 9 != 1) as u32;
        if away == 1 || away == 2 {
            mask |= 1 << i;
        }
        i += 1;
    }
    mask
};
/// Вдоль X, Z и Y: у каких клеток есть сосед в сторону роста и насколько больше его номер.
const UP: [(u32, u32); 3] = [(0o333_333_333, 1), (0o077_077_077, 3), (0o000_777_777, 9)];

/// Клетки куба и их соседи вдоль одной оси.
fn along(cells: u32, axis: usize) -> u32 {
    let (lower, step) = UP[axis];
    cells | (cells & lower) << step | cells >> step & lower
}

/// Блоки, вынутые из тела с прошлой проверки.
#[derive(Clone, PartialEq, Eq, Default, Debug)]
pub struct Holes {
    pub cells: Vec<[i32; 3]>,
    /// Их слишком много, или неизвестно, какие: проверять надо всё тело.
    pub many: bool,
}

impl Holes {
    pub fn is_empty(&self) -> bool {
        self.cells.is_empty() && !self.many
    }

    pub fn add(&mut self, cells: impl IntoIterator<Item = [i32; 3]>) {
        for cell in cells {
            if self.many || self.cells.len() == MANY {
                return self.doubt();
            }
            self.cells.push(cell);
        }
    }

    /// Проверить всё тело, даже если блоков никто не вынимал.
    pub fn doubt(&mut self) {
        self.cells.clear();
        self.many = true;
    }

    /// Могло ли из-за них распасться `volume`, бывшее одним куском. `false` — точно нет.
    pub fn may_split(&self, volume: &Volume) -> bool {
        self.many || self.cells.iter().enumerate().any(|(n, hole)| {
            // вынимаем по одному: остальные пока считаются стоящими
            let mut near = 0u32;
            for i in 0..27 {
                let at = [hole[0] + i % 3 - 1, hole[1] + i / 9 - 1, hole[2] + i / 3 % 3 - 1];
                if i != 13 && (volume.holds(at) || self.cells[n + 1..].contains(&at)) {
                    near |= 1 << i;
                }
            }
            let holders = near & HOLDERS;
            let mut seen = holders & holders.wrapping_neg();
            loop {
                let (x, z) = (along(seen, 0), along(seen, 1));
                let grown = (along(x, 1) | along(x, 2) | along(z, 2)) & near;
                if grown == seen {
                    break holders & !seen != 0;
                }
                seen = grown;
            }
        })
    }
}

/// Все куски, кроме самого большого: он остаётся телом. Тело целое — список пуст.
pub fn loose_pieces(volume: &Volume) -> Vec<Piece> {
    let entries = volume.entries();
    // отрезки всех секций подряд и с какого начинается каждая строка
    let mut runs: Vec<u16> = Vec::new();
    let mut starts: Vec<[u32; ROWS + 1]> = Vec::with_capacity(entries.len());
    for entry in entries {
        let mut start = [0u32; ROWS + 1];
        for row in 0..ROWS {
            start[row] = runs.len() as u32;
            let mut bits = entry.section.holds(row);
            while bits != 0 {
                let low = bits & bits.wrapping_neg();
                let run = bits & !bits.wrapping_add(low);
                runs.push(run);
                bits &= !run;
            }
        }
        start[ROWS] = runs.len() as u32;
        starts.push(start);
    }
    let mut root: Vec<u32> = (0..runs.len() as u32).collect();
    for (i, entry) in entries.iter().enumerate() {
        // девять секций вокруг в плоскости YZ: своей и той, что западнее
        let near = |x: i32| {
            [0, 1, 2, 3, 4, 5, 6, 7, 8].map(|n| volume.find([entry.at[0] + x, entry.at[1] + n / 3 - 1, entry.at[2] + n % 3 - 1]).map(|k| &starts[k]))
        };
        let (own, west) = (near(0), near(-1));
        let row_of = |of: &[Option<&[u32; ROWS + 1]>; 9], y: i32, z: i32| {
            let row = ((y & 15) << 4 | z & 15) as usize;
            of[(((y >> 4) + 1) * 3 + (z >> 4) + 1) as usize].map_or(0..0, |start| start[row]..start[row + 1])
        };
        for row in 0..ROWS {
            let mine = starts[i][row]..starts[i][row + 1];
            if mine.is_empty() {
                continue;
            }
            let (y, z) = (row as i32 >> 4, row as i32 & 15);
            // каждая пара строк встречается один раз: смотрим только назад
            for (dy, dz, wide) in [(0, -1, true), (-1, 0, true), (-1, -1, false), (-1, 1, false)] {
                for other in row_of(&own, y + dy, z + dz) {
                    let theirs = runs[other as usize];
                    let reach = if wide { theirs | theirs << 1 | theirs >> 1 } else { theirs };
                    for run in mine.clone() {
                        if runs[run as usize] & reach != 0 {
                            join(&mut root, run, other);
                        }
                    }
                }
            }
            if runs[mine.start as usize] & 1 == 1 {
                for (dy, dz) in [(0, 0), (-1, 0), (1, 0), (0, -1), (0, 1)] {
                    let theirs = row_of(&west, y + dy, z + dz);
                    if !theirs.is_empty() && runs[theirs.end as usize - 1] >> 15 == 1 {
                        join(&mut root, mine.start, theirs.end - 1);
                    }
                }
            }
        }
    }
    // отрезков обычно тысячи, а кусок один
    let mut first = None;
    if (0..root.len() as u32).all(|run| *first.get_or_insert(find(&mut root, run)) == find(&mut root, run)) {
        return Vec::new();
    }
    let mut pieces: Vec<Piece> = Vec::new();
    let mut number = vec![u32::MAX; runs.len()];
    for (i, entry) in entries.iter().enumerate() {
        for row in 0..ROWS {
            for run in starts[i][row]..starts[i][row + 1] {
                let top = find(&mut root, run) as usize;
                if number[top] == u32::MAX {
                    number[top] = pieces.len() as u32;
                    pieces.push(Piece { count: 0, cells: Vec::new() });
                }
                let piece = &mut pieces[number[top] as usize];
                if piece.cells.last().map(|c| c.0) != Some(entry.at) {
                    piece.cells.push((entry.at, [0; ROWS]));
                }
                let last = piece.cells.len() - 1;
                piece.cells[last].1[row] |= runs[run as usize];
                piece.count += runs[run as usize].count_ones();
            }
        }
    }
    // порядок секций зависит от того, как они приходили, а выбор куска не должен
    for piece in &mut pieces {
        piece.cells.sort_unstable_by_key(|c| c.0);
    }
    pieces.sort_by(|a, b| b.count.cmp(&a.count).then_with(|| first_cell(a).cmp(&first_cell(b))));
    pieces.remove(0);
    pieces
}

fn first_cell(piece: &Piece) -> ([i32; 3], usize, u32) {
    let (at, rows) = &piece.cells[0];
    let mut row = 0;
    while row < ROWS - 1 && rows[row] == 0 {
        row += 1;
    }
    (*at, row, rows[row].trailing_zeros())
}

fn find(root: &mut [u32], mut i: u32) -> u32 {
    while root[i as usize] != i {
        root[i as usize] = root[root[i as usize] as usize];
        i = root[i as usize];
    }
    i
}

fn join(root: &mut [u32], a: u32, b: u32) {
    let (a, b) = (find(root, a), find(root, b));
    root[a.max(b) as usize] = a.min(b);
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::check::{in_parallel, Random};
    use crate::section::tests::{blocks, FENCE, SLAB, STONE};
    use crate::section::Block;
    use crate::volume::tests::body;
    use std::collections::{BTreeMap, BTreeSet};

    /// Определение: кусок — это всё, до чего можно дойти по соседям, шагая через грани и рёбра.
    fn by_walking(cells: &BTreeSet<[i32; 3]>) -> Vec<BTreeSet<[i32; 3]>> {
        let mut left = cells.clone();
        let mut out = Vec::new();
        while let Some(start) = left.pop_first() {
            let mut piece = BTreeSet::from([start]);
            let mut queue = vec![start];
            while let Some(at) = queue.pop() {
                for i in 0..27 {
                    let step = [i % 3 - 1, i / 3 % 3 - 1, i / 9 - 1];
                    let next = [0, 1, 2].map(|k| at[k] + step[k]);
                    if step.iter().filter(|c| **c != 0).count() < 3 && left.remove(&next) {
                        piece.insert(next);
                        queue.push(next);
                    }
                }
            }
            out.push(piece);
        }
        out
    }

    fn listed(piece: &Piece) -> BTreeSet<[i32; 3]> {
        let mut out = BTreeSet::new();
        for (at, rows) in &piece.cells {
            for (row, bits) in rows.iter().enumerate() {
                for x in 0..16 {
                    if bits >> x & 1 == 1 {
                        out.insert([at[0] * 16 + x, at[1] * 16 + (row as i32 >> 4), at[2] * 16 + (row as i32 & 15)]);
                    }
                }
            }
        }
        assert_eq!(out.len(), piece.count as usize);
        out
    }

    #[test]
    fn pieces_are_what_can_be_walked() {
        let b = blocks();
        in_parallel(48, |round| {
            let mut r = Random::new(round as u64 + 1);
            // от редких обломков до почти сплошного тела; граница секций — внутри
            let density = [3, 7, 10, 13, 20, 90][round % 6];
            let size = r.range(6, 26);
            let mut cells = BTreeMap::new();
            for _ in 0..size * size * size * density / 100 {
                cells.insert([r.range(-size / 2, size / 2) as i32, r.range(-size / 2, size / 2) as i32, r.range(-size / 2, size / 2) as i32], [STONE, SLAB, FENCE][r.range(0, 3) as usize]);
            }
            let list: Vec<_> = cells.iter().map(|(at, state)| (*at, *state)).collect();
            let mut want = by_walking(&cells.keys().copied().collect());
            let got = loose_pieces(&body(&list, &b));
            assert_eq!(got.len() + 1, want.len().max(1));
            let biggest = want.iter().map(|p| p.len()).max().unwrap();
            assert!(got.iter().all(|p| p.count as usize <= biggest));
            for piece in &got {
                let found = listed(piece);
                let place = want.iter().position(|p| *p == found).expect("такого куска нет");
                want.swap_remove(place);
            }
            assert_eq!(want.len(), 1);
            assert_eq!(want[0].len(), biggest, "остаётся самый большой");
        });
    }

    #[test]
    fn a_quiet_answer_is_always_right() {
        // тело растёт как дерево, поэтому перемычек в нём полно. Сказано «не распалось» — значит, кусок и правда один
        let b = blocks();
        in_parallel(32, |round| {
            let mut r = Random::new(round as u64 + 100);
            let (mut sure, mut asked) = (0, 0);
            for _ in 0..40 {
                let mut cells = BTreeSet::from([[0, 0, 0]]);
                let count = r.range(4, 160) as usize;
                while cells.len() < count {
                    let mut at = *cells.iter().nth(r.range(0, cells.len() as i64) as usize).unwrap();
                    // через грань или через ребро
                    let axis = r.range(0, 3) as usize;
                    at[axis] += if r.chance(50) { 1 } else { -1 };
                    if r.chance(50) {
                        at[(axis + 1) % 3] += if r.chance(50) { 1 } else { -1 };
                    }
                    cells.insert(at);
                }
                let holes: Vec<[i32; 3]> = (0..r.range(1, 6)).map(|_| *cells.iter().nth(r.range(0, cells.len() as i64) as usize).unwrap()).collect::<BTreeSet<_>>().into_iter().collect();
                cells.retain(|c| !holes.contains(c));
                let list: Vec<_> = cells.iter().map(|at| (*at, STONE)).collect();
                asked += 1;
                let mut lost = Holes::default();
                lost.add(holes.iter().copied());
                if !lost.may_split(&body(&list, &b)) {
                    sure += 1;
                    assert!(by_walking(&cells).len() <= 1, "вынуты {holes:?}");
                }
            }
            assert!(sure > 0 && sure < asked, "быстрый ответ бывает и не бывает: {sure} из {asked}");
        });
    }

    #[test]
    fn a_wall_is_dug_without_looking_at_the_whole_body() {
        // из сплошной стены вынимают блок за блоком: полный обход не нужен ни разу
        let b = blocks();
        let mut cells: Vec<_> = (0..40).flat_map(|x| (0..20).flat_map(move |y| (0..3).map(move |z| ([x, y, z], STONE)))).collect();
        for x in 5..35 {
            cells.retain(|(at, _)| *at != [x, 10, 0]);
            assert!(!Holes { cells: vec![[x, 10, 0]], many: false }.may_split(&body(&cells, &b)), "x = {x}");
        }
        // а перемычка между двумя половинами видна сразу
        let stick: Vec<_> = (0..9).filter(|x| *x != 4).map(|x| ([x, 0, 0], STONE)).collect();
        let v = body(&stick, &b);
        assert!(Holes { cells: vec![[4, 0, 0]], many: false }.may_split(&v));
        let halves = loose_pieces(&v);
        assert_eq!((halves.len(), halves[0].count), (1, 4));
        assert_eq!(listed(&halves[0]), (5..9).map(|x| [x, 0, 0]).collect(), "при равных остаётся первая");
        // наклонная обшивка держится рёбрами, а углом не держится ничего
        let slope: Vec<_> = (0..20).flat_map(|x| (0..20).map(move |z| ([x - 10, x - 10, z], STONE))).collect();
        assert!(loose_pieces(&body(&slope, &b)).is_empty());
        assert_eq!(loose_pieces(&body(&[([15, 15, 15], STONE), ([16, 16, 16], STONE)], &b)).len(), 1);
    }

    #[test]
    fn an_open_gate_still_holds() {
        // калитка посреди мостика, на границе секций: открытую её не задеть, но мостик цел. Факел на её месте ничего не держит
        let (gate, torch) = (40, 41);
        let mut b = blocks();
        b.set_state(gate, Block { binds: true, ..Block::default() });
        b.set_state(torch, Block::default());
        let bridge = |middle: u32| body(&(12..20).map(|x| ([x, 0, 0], if x == 16 { middle } else { STONE })).collect::<Vec<_>>(), &b);
        let (shut, open, lit) = (bridge(FENCE), bridge(gate), bridge(torch));
        assert!(loose_pieces(&open).is_empty());
        assert_eq!(loose_pieces(&lit).iter().map(|p| p.count).collect::<Vec<_>>(), [3]);
        let lost = |was: &Volume, now: &Volume| was.get([1, 0, 0]).unwrap().lost(now.get([1, 0, 0])).collect::<Vec<_>>();
        assert!(lost(&shut, &open).is_empty(), "её всего лишь открыли");
        assert_eq!(lost(&open, &lit), [[0, 0, 0]]);
        // оторванная вместе с куском калитка — его часть
        let piece = loose_pieces(&body(&[([0, 0, 0], STONE), ([1, 0, 0], STONE), ([5, 0, 0], STONE), ([6, 0, 0], gate)], &b));
        assert_eq!(listed(&piece[0]), [[5, 0, 0], [6, 0, 0]].into());
    }
}
