//! Щебень: где только что были сломанные блоки.
//!
//! Игра убирает сломанный блок сразу, а в жизни обломки остаются на месте, и давить приходится через них. Поэтому блок, соседа которого
//! раздавили мгновение назад, по-прежнему зажат со всех сторон ([`crate::group::Group::hold`]). Без этой памяти наклонённое тело грызло
//! бы скалу рядами от открытого края, вчетверо дешевле, чем вбитое в неё плашмя, и тяжёлое уходило бы так до самого бедрока.

use crate::slots::Id;
use kernel::section::{Rows, ROWS};
use std::collections::BTreeMap;

/// Щебень лежит от одного до двух таких сроков, тиков: за это время даже медленное тело успевает занять место сломанного.
const LIES: u32 = 20;

/// Щебень одной секции.
#[derive(Clone, PartialEq, Debug)]
pub(crate) struct Heap {
    pub fresh: Rows,
    pub old: Rows,
    /// С какого тика копится свежий.
    pub since: u32,
}

impl Default for Heap {
    fn default() -> Heap {
        Heap { fresh: [0; ROWS], old: [0; ROWS], since: 0 }
    }
}

/// Чей блок был здесь (0 — рельефа) и в какой секции.
#[derive(Default)]
pub(crate) struct Rubble(pub BTreeMap<(Id, [i32; 3]), Heap>);

impl Rubble {
    pub fn add(&mut self, of: Id, block: [i32; 3], now: u32) {
        let heap = self.0.entry((of, block.map(|c| c >> 4))).or_insert_with(|| Heap { since: now, ..Heap::default() });
        heap.fresh[row(block)] |= bit(block);
    }

    /// Лежит ли щебень на месте этого блока.
    pub fn fills(&self, of: Id, block: [i32; 3]) -> bool {
        !self.0.is_empty() && self.0.get(&(of, block.map(|c| c >> 4))).is_some_and(|heap| (heap.fresh[row(block)] | heap.old[row(block)]) & bit(block) != 0)
    }

    /// Убирает тот, что отлежал своё.
    pub fn sweep(&mut self, now: u32) {
        self.0.retain(|_, heap| {
            if now.wrapping_sub(heap.since) < LIES {
                return true;
            }
            (heap.old, heap.fresh, heap.since) = (heap.fresh, [0; ROWS], now);
            heap.old != [0; ROWS]
        });
    }

    pub fn forget(&mut self, of: Id) {
        self.0.retain(|(owner, _), _| *owner != of);
    }
}

fn row(block: [i32; 3]) -> usize {
    ((block[1] & 15) << 4 | block[2] & 15) as usize
}

fn bit(block: [i32; 3]) -> u16 {
    1 << (block[0] & 15)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rubble_lies_a_while_and_only_where_it_fell() {
        let mut rubble = Rubble::default();
        rubble.add(0, [-1, 5, 33], 100);
        rubble.add(7, [-1, 5, 34], 100);
        let mut gone = [0; 2];
        for now in 101..200 {
            rubble.sweep(now);
            if now == 115 {
                rubble.add(0, [-2, 5, 33], now);
            }
            assert!(!rubble.fills(0, [-1, 5, 34]) && !rubble.fills(7, [-1, 5, 33]) && !rubble.fills(0, [15, 5, 33]));
            for (gone, block) in gone.iter_mut().zip([[-1, 5, 33], [-2, 5, 33]]) {
                if rubble.fills(0, block) {
                    *gone = now;
                }
            }
        }
        assert!(gone.iter().zip([100, 115]).all(|(gone, fell)| (LIES..=2 * LIES).contains(&(gone + 1 - fell))), "{gone:?}");
        assert!(rubble.0.is_empty());
    }
}
