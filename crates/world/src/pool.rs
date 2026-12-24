//! Потоки: группы тел считаются одновременно.
//!
//! Группы за тик не встречаются, а их тела на это время переданы им целиком. Поэтому делить нечего: поток берёт группу,
//! считает и кладёт обратно. Рельеф на время тика тоже отдаётся заданию, и все читают его вместе. Ответ не зависит ни от
//! числа потоков, ни от того, кому какая группа досталась.

use crate::group::{Desk, Ground, Group};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Condvar, Mutex, MutexGuard, PoisonError, RwLock};
use std::thread::{Builder, JoinHandle};

/// Работы меньше этой другому потоку не отдают: разбудить его дольше, чем посчитать самому. Единица — тело за подшаг.
const WORTH: usize = 40;

struct Batch {
    /// Рельеф. Пустое место — задание уже закончено.
    ground: RwLock<Option<Ground>>,
    groups: Vec<Mutex<Group>>,
    /// Порядок, в котором группы разбирают: от тяжёлых к лёгким.
    order: Vec<usize>,
    next: AtomicUsize,
}

#[derive(Default)]
struct Board {
    batch: Option<Arc<Batch>>,
    /// Скольким потокам ещё взяться за это задание.
    calls: usize,
    closed: bool,
}

#[derive(Default)]
struct Shared {
    board: Mutex<Board>,
    bell: Condvar,
}

pub(crate) struct Pool {
    shared: Arc<Shared>,
    hands: Vec<JoinHandle<()>>,
}

/// Паника под замком ничего не портит: группа с паникой помечается, остальное меняется одним присваиванием.
fn lock<T>(of: &Mutex<T>) -> MutexGuard<'_, T> {
    of.lock().unwrap_or_else(PoisonError::into_inner)
}

impl Batch {
    /// Берёт группы, пока они есть.
    fn work(&self, desk: &mut Desk) {
        // пока держим рельеф, задание не закончится
        let ground = self.ground.read().unwrap_or_else(PoisonError::into_inner);
        let Some(ground) = ground.as_ref() else { return };
        while let Some(&i) = self.order.get(self.next.fetch_add(1, Ordering::Relaxed)) {
            let mut group = lock(&self.groups[i]);
            let group = &mut *group;
            // ошибка в расчёте одной кучи не должна останавливать игру
            if catch_unwind(AssertUnwindSafe(|| group.run(ground, desk))).is_err() {
                group.failed = true;
                *desk = Desk::default();
            }
        }
    }
}

impl Pool {
    /// `threads` — вместе с тем, кто зовёт [`Pool::run`].
    pub fn new(threads: usize) -> Pool {
        let shared = Arc::new(Shared::default());
        let hands = (1..threads).filter_map(|n| {
            let shared = shared.clone();
            // не дали поток — считаем теми, что есть
            Builder::new().name(format!("dragonfly-{n}")).spawn(move || serve(&shared)).ok()
        });
        let hands = hands.collect();
        Pool { shared, hands }
    }

    pub fn threads(&self) -> usize {
        self.hands.len() + 1
    }

    /// Считает все группы и возвращает их в том же порядке вместе с рельефом.
    pub fn run(&self, ground: Ground, groups: Vec<Group>, desk: &mut Desk) -> (Ground, Vec<Group>) {
        let costs: Vec<usize> = groups.iter().map(|g| g.substeps as usize * (g.members.len() + 1)).collect();
        let mut order: Vec<usize> = (0..groups.len()).collect();
        order.sort_by_key(|&i| (std::cmp::Reverse(costs[i]), i));
        // тяжёлой группе помощник не нужен: её считает один поток, остальным хватит того, что рядом
        let rest = costs.iter().sum::<usize>() - order.first().map_or(0, |&i| costs[i]);
        let calls = self.hands.len().min(rest.div_ceil(WORTH)).min(groups.len().saturating_sub(1));
        let batch = Arc::new(Batch {
            ground: RwLock::new(Some(ground)),
            groups: groups.into_iter().map(Mutex::new).collect(),
            order,
            next: AtomicUsize::new(0),
        });
        if calls > 0 {
            let mut board = lock(&self.shared.board);
            board.batch = Some(batch.clone());
            board.calls = calls;
            drop(board);
            if calls == self.hands.len() {
                self.shared.bell.notify_all();
            } else {
                (0..calls).for_each(|_| self.shared.bell.notify_one());
            }
        }
        batch.work(desk);
        // групп больше нет; кто считает последние, ещё держит рельеф — здесь его и ждём
        let ground = batch.ground.write().unwrap_or_else(PoisonError::into_inner).take();
        lock(&self.shared.board).batch = None;
        let groups = batch.groups.iter().map(|g| std::mem::take(&mut *lock(g))).collect();
        (ground.expect("рельеф забирает только этот вызов"), groups)
    }
}

fn serve(shared: &Shared) {
    let mut desk = Desk::default();
    let mut board = lock(&shared.board);
    loop {
        if board.closed {
            return;
        }
        match (&board.batch, board.calls) {
            (Some(batch), 1..) => {
                let batch = batch.clone();
                board.calls -= 1;
                drop(board);
                batch.work(&mut desk);
                drop(batch);
                board = lock(&shared.board);
            }
            _ => board = shared.bell.wait(board).unwrap_or_else(PoisonError::into_inner),
        }
    }
}

impl Drop for Pool {
    fn drop(&mut self) {
        lock(&self.shared.board).closed = true;
        self.shared.bell.notify_all();
        for hand in self.hands.drain(..) {
            let _ = hand.join();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::group::Pair;

    /// Ошибка в одной группе не трогает остальные, и рельеф возвращается.
    #[test]
    fn a_broken_group_does_not_stop_the_others() {
        let pool = Pool::new(4);
        // ошибки здесь нарочные: в вывод теста им незачем
        std::panic::set_hook(Box::new(|_| ()));
        for round in 0..200 {
            let groups = (0..40)
                .map(|i| {
                    let mut group = Group { substeps: i as u32 + 1, time: 0.05, ..Group::default() };
                    if i % 13 == 5 {
                        // такого тела в группе нет
                        group.pairs.push(Pair { a: 7, b: None, memory: Default::default(), hits: [None; 2] });
                    }
                    group
                })
                .collect();
            let ground = Ground { gravity: round as f32, effort: 1.0, ..Ground::default() };
            let (ground, groups) = pool.run(ground, groups, &mut Desk::default());
            assert_eq!(ground.gravity, round as f32);
            for (i, group) in groups.iter().enumerate() {
                assert_eq!((group.substeps, group.failed), (i as u32 + 1, i % 13 == 5));
                assert_eq!(group.tally.substeps, if group.failed { 0 } else { group.substeps });
            }
        }
        drop(std::panic::take_hook());
    }
}
