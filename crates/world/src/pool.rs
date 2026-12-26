//! Потоки: группы тел считаются одновременно.
//!
//! Группы за тик не встречаются, а их тела на это время переданы им целиком. Поэтому делить нечего: поток берёт группу,
//! считает и кладёт обратно. Рельеф на время тика тоже отдаётся заданию, и все читают его вместе. Ответ не зависит ни от
//! числа потоков, ни от того, кому какая группа досталась.
//!
//! Одна куча из сотен тел — одна группа, и остальным потокам нечего делать. Тогда они помогают ей искать касания: пары делятся на
//! доли, а найденное складывается в прежнем порядке ([`Team::hunt`]).

use crate::group::{Desk, Game, Ground, Group, Part, Tools};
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
    /// Сколько групп ещё не досчитано.
    left: AtomicUsize,
}

/// Поиск касаний одной группы, поделённый на доли.
struct Hunt {
    batch: Arc<Batch>,
    /// На что смотреть. Пустое место — поиск уже закончен.
    game: RwLock<Option<Game>>,
    parts: Vec<Mutex<Part>>,
    next: AtomicUsize,
}

#[derive(Default)]
struct Board {
    batch: Option<Arc<Batch>>,
    /// Скольким потокам ещё взяться за это задание.
    calls: usize,
    /// Группы, которым нужна помощь, и сколько ещё помощников им нужно.
    hunts: Vec<(Arc<Hunt>, usize)>,
    closed: bool,
}

#[derive(Default)]
struct Shared {
    board: Mutex<Board>,
    bell: Condvar,
    /// Сколько потоков, кроме того, кто зовёт.
    hands: usize,
}

pub(crate) struct Pool {
    shared: Arc<Shared>,
    hands: Vec<JoinHandle<()>>,
}

/// Остальные потоки — глазами того, кто считает группу.
#[derive(Clone)]
pub(crate) struct Team {
    shared: Arc<Shared>,
    batch: Arc<Batch>,
}

/// Паника под замком ничего не портит: группа с паникой помечается, остальное меняется одним присваиванием.
fn lock<T>(of: &Mutex<T>) -> MutexGuard<'_, T> {
    of.lock().unwrap_or_else(PoisonError::into_inner)
}

impl Shared {
    /// Зовёт стольких помощников.
    fn call(&self, count: usize) {
        (0..count).for_each(|_| self.bell.notify_one());
    }
}

impl Batch {
    /// Берёт группы, пока они есть.
    fn work(self: &Arc<Batch>, shared: &Arc<Shared>, desk: &mut Desk) {
        // пока держим рельеф, задание не закончится
        let ground = self.ground.read().unwrap_or_else(PoisonError::into_inner);
        let Some(ground) = ground.as_ref() else { return };
        while let Some(&i) = self.order.get(self.next.fetch_add(1, Ordering::Relaxed)) {
            let mut group = lock(&self.groups[i]);
            let group = &mut *group;
            desk.team = (shared.hands > 0).then(|| Team { shared: shared.clone(), batch: self.clone() });
            // ошибка в расчёте одной кучи не должна останавливать игру
            if catch_unwind(AssertUnwindSafe(|| group.run(ground, desk))).is_err() {
                group.failed = true;
                *desk = Desk::default();
            }
            if self.left.fetch_sub(1, Ordering::AcqRel) == 1 {
                // тот, кто ждёт конца, проверяет счёт под этим замком: мимо него звонок не пройдёт
                drop(lock(&shared.board));
                shared.bell.notify_all();
            }
        }
        desk.team = None;
    }
}

impl Hunt {
    /// Разбирает доли, пока они есть.
    fn work(&self, ground: &Ground, tools: &mut Tools) {
        let game = self.game.read().unwrap_or_else(PoisonError::into_inner);
        let Some(game) = game.as_ref() else { return };
        while let Some(part) = self.parts.get(self.next.fetch_add(1, Ordering::Relaxed)) {
            game.search(&mut lock(part), ground, tools);
        }
    }

    /// То же со стороны.
    fn help(&self, tools: &mut Tools) {
        // пока поиск не закончен, не закончена и группа, а с ней и всё задание: рельеф на месте и ждать его некому
        if self.next.load(Ordering::Relaxed) < self.parts.len() && self.game.read().is_ok_and(|game| game.is_some()) {
            let ground = self.batch.ground.read().unwrap_or_else(PoisonError::into_inner);
            let Some(ground) = ground.as_ref() else { return };
            // о брошенной доле узнает сама группа
            if catch_unwind(AssertUnwindSafe(|| self.work(ground, tools))).is_err() {
                *tools = Tools::default();
            }
        }
    }
}

impl Team {
    /// Ищет касания вместе с теми, кто свободен. Возвращает всё, что ей дали: доли в прежнем порядке, а недосчитанная так и
    /// останется недосчитанной.
    pub fn hunt(&self, game: Game, parts: Vec<Part>, ground: &Ground, tools: &mut Tools) -> (Game, Vec<Part>) {
        let hunt = Arc::new(Hunt { batch: self.batch.clone(), game: RwLock::new(Some(game)), parts: parts.into_iter().map(Mutex::new).collect(), next: AtomicUsize::new(0) });
        let calls = self.shared.hands.min(hunt.parts.len() - 1);
        lock(&self.shared.board).hunts.push((hunt.clone(), calls));
        self.shared.call(calls);
        // даже если поиск оборвётся, тела надо вернуть
        if catch_unwind(AssertUnwindSafe(|| hunt.work(ground, tools))).is_err() {
            *tools = Tools::default();
        }
        lock(&self.shared.board).hunts.retain(|(other, _)| !Arc::ptr_eq(other, &hunt));
        // долей больше нет; кто досчитывает последние, ещё смотрит на тела — здесь его и ждём
        let game = hunt.game.write().unwrap_or_else(PoisonError::into_inner).take();
        let parts = hunt.parts.iter().map(|part| std::mem::take(&mut *lock(part))).collect();
        (game.expect("тела забирает только этот вызов"), parts)
    }
}

impl Board {
    /// Кому помочь.
    fn hunt(&mut self) -> Option<Arc<Hunt>> {
        let (hunt, calls) = self.hunts.iter_mut().find(|(_, calls)| *calls > 0)?;
        *calls -= 1;
        Some(hunt.clone())
    }
}

impl Pool {
    /// `threads` — вместе с тем, кто зовёт [`Pool::run`].
    pub fn new(threads: usize) -> Pool {
        let shared = Arc::new(Shared { hands: threads.saturating_sub(1), ..Shared::default() });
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
            left: AtomicUsize::new(groups.len()),
            groups: groups.into_iter().map(Mutex::new).collect(),
            order,
            next: AtomicUsize::new(0),
        });
        if calls > 0 {
            let mut board = lock(&self.shared.board);
            board.batch = Some(batch.clone());
            board.calls = calls;
            drop(board);
            self.shared.call(calls);
        }
        batch.work(&self.shared, desk);
        // групп больше нет, но кто-то ещё считает последние: поможем
        let mut board = lock(&self.shared.board);
        while batch.left.load(Ordering::Acquire) > 0 {
            if let Some(hunt) = board.hunt() {
                drop(board);
                hunt.help(&mut desk.tools);
                board = lock(&self.shared.board);
            } else {
                board = self.shared.bell.wait(board).unwrap_or_else(PoisonError::into_inner);
            }
        }
        board.batch = None;
        drop(board);
        let ground = batch.ground.write().unwrap_or_else(PoisonError::into_inner).take();
        let groups = batch.groups.iter().map(|g| std::mem::take(&mut *lock(g))).collect();
        (ground.expect("рельеф забирает только этот вызов"), groups)
    }
}

fn serve(shared: &Arc<Shared>) {
    let mut desk = Desk::default();
    let mut board = lock(&shared.board);
    loop {
        if board.closed {
            return;
        }
        if let (Some(batch), 1..) = (&board.batch, board.calls) {
            let batch = batch.clone();
            board.calls -= 1;
            drop(board);
            batch.work(shared, &mut desk);
        } else if let Some(hunt) = board.hunt() {
            drop(board);
            hunt.help(&mut desk.tools);
        } else {
            board = shared.bell.wait(board).unwrap_or_else(PoisonError::into_inner);
            continue;
        }
        board = lock(&shared.board);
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

    /// Поиск сорвался у помощника или у самой группы: всё, что она отдала, вернётся, а о брошенной доле скажет она сама.
    #[test]
    fn a_broken_hunt_gives_everything_back() {
        let pool = Pool::new(4);
        std::panic::set_hook(Box::new(|_| ()));
        for round in 0..200 {
            let batch = Batch { ground: RwLock::new(Some(Ground::default())), groups: Vec::new(), order: Vec::new(), next: AtomicUsize::new(0), left: AtomicUsize::new(1) };
            let team = Team { shared: pool.shared.clone(), batch: Arc::new(batch) };
            let (mut game, mut parts) = (Game::default(), Vec::new());
            game.spaces = vec![None; 5];
            parts.resize_with(40, Part::default);
            // пары с таким номером нет
            parts[round % 40].list = vec![round];
            parts[round % 40].memories = vec![Default::default()];
            let (game, parts) = team.hunt(game, parts, &Ground::default(), &mut Tools::default());
            assert_eq!((game.spaces.len(), parts.len()), (5, 40));
            // дальше сорвавшейся могли и не дойти: группа всё равно не досчитана
            assert!(parts[..round % 40].iter().all(|part| part.done) && !parts[round % 40].done, "раунд {round}");
        }
        drop(std::panic::take_hook());
    }
}
