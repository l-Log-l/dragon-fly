//! Потоки: группы тел считаются одновременно.
//!
//! Группы за тик не встречаются, а их тела на это время переданы им целиком. Поэтому делить нечего: поток берёт группу,
//! считает и кладёт обратно. Рельеф на время тика тоже отдаётся заданию, и все читают его вместе. Ответ не зависит ни от
//! числа потоков, ни от того, кому какая группа досталась.
//!
//! Сотни тел рядом — одна группа, и остальным потокам нечего делать. Тогда они помогают ей. Поиск касаний делится по парам, решение — по
//! кучам, а найденное раздаётся в прежнем порядке ([`Team::share`]). Большой куче помогают ещё и внутри ([`solver::crew`]).

use crate::group::{Desk, Ground, Group, Tools};
use solver::crew::{Crew, Work};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicU32, AtomicUsize, Ordering};
use std::sync::{Arc, Condvar, Mutex, MutexGuard, PoisonError, RwLock, TryLockError};
use std::thread::{yield_now, Builder, JoinHandle};
use std::time::{Duration, Instant};

/// Работы меньше этой другому потоку не отдают: разбудить его дольше, чем посчитать самому. Единица — тело за подшаг.
const WORTH: usize = 40;
/// Столько помощник ещё поглядывает на доску, прежде чем уснуть. За одной работой большой кучи сразу идёт следующая, а разбудить поток
/// стоит десятки микросекунд — как раз столько она и длится.
const LINGER: Duration = Duration::from_micros(100);

struct Batch {
    /// Рельеф. Пустое место — задание уже закончено.
    ground: RwLock<Option<Ground>>,
    groups: Vec<Mutex<Group>>,
    /// Порядок, в котором группы разбирают, и какая доля оставшегося времени положена каждой.
    order: Vec<(usize, f32)>,
    next: AtomicUsize,
    /// Сколько групп ещё не досчитано.
    left: AtomicUsize,
}

/// Дело одной группы, которое делится на доли. За работу само оно не меняется, всё найденное — в долях.
pub(crate) trait Chore: Send + Sync + 'static {
    type Part: Send + Default + 'static;
    /// Считает долю. `crew` — кого позвать, если и она велика.
    fn act(&self, part: &mut Self::Part, ground: &Ground, tools: &mut Tools, crew: Option<&dyn Crew>);
}

/// Дело, пока его делают.
struct Errand<C: Chore> {
    team: Team,
    /// Пустое место — уже сделано.
    chore: RwLock<Option<C>>,
    parts: Vec<Mutex<C::Part>>,
    next: AtomicUsize,
}

/// Дело глазами помощника.
trait Aided: Send + Sync {
    fn help(&self, tools: &mut Tools);
}

/// Чем помочь большой группе.
#[derive(Clone)]
enum Aid {
    Chore(Arc<dyn Aided>),
    Heap(Arc<dyn Work>),
}

#[derive(Default)]
struct Board {
    batch: Option<Arc<Batch>>,
    /// Скольким потокам ещё взяться за это задание.
    calls: usize,
    /// Группы, которым нужна помощь, и сколько ещё помощников им нужно.
    aids: Vec<(Aid, usize)>,
    /// Сколько потоков ждёт звонка.
    asleep: usize,
    closed: bool,
}

#[derive(Default)]
struct Shared {
    board: Mutex<Board>,
    bell: Condvar,
    /// Сколько потоков, кроме того, кто зовёт.
    hands: usize,
    /// Сколько раз на доску что-то вешали. Меняется под её замком.
    news: AtomicU32,
    /// Сколько потоков поглядывает на доску не засыпая.
    awake: AtomicUsize,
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
    /// Вешает работу на доску и зовёт стольких помощников. Кто не спит, увидит её сам, звонят только остальным.
    fn call(&self, count: usize, put: impl FnOnce(&mut Board)) {
        let mut board = lock(&self.board);
        put(&mut board);
        self.news.fetch_add(1, Ordering::Release);
        let rings = count.saturating_sub(self.awake.load(Ordering::Relaxed)).min(board.asleep);
        drop(board);
        (0..rings).for_each(|_| self.bell.notify_one());
    }

    /// Зовёт стольких помочь большой группе.
    fn invite(&self, aid: Aid, count: usize) {
        self.call(count, |board| board.aids.push((aid, count)));
    }

    /// Ждёт звонка.
    fn sleep<'a>(&self, mut board: MutexGuard<'a, Board>) -> MutexGuard<'a, Board> {
        board.asleep += 1;
        board = self.bell.wait(board).unwrap_or_else(PoisonError::into_inner);
        board.asleep -= 1;
        board
    }

    /// Ждёт работы: сначала поглядывает на доску, потом засыпает.
    fn rest<'a>(&'a self, board: MutexGuard<'a, Board>) -> MutexGuard<'a, Board> {
        let seen = self.news.load(Ordering::Relaxed);
        drop(board);
        self.awake.fetch_add(1, Ordering::Relaxed);
        let start = Instant::now();
        while self.news.load(Ordering::Acquire) == seen && start.elapsed() < LINGER {
            // своё место уступает всякому, кому оно нужно
            yield_now();
        }
        self.awake.fetch_sub(1, Ordering::Relaxed);
        let board = lock(&self.board);
        // работу вешают под замком: если новостей нет и теперь, звонок мимо не пройдёт
        if self.news.load(Ordering::Relaxed) == seen && !board.closed { self.sleep(board) } else { board }
    }
}

impl Aid {
    fn help(&self, tools: &mut Tools) {
        match self {
            Aid::Chore(chore) => chore.help(tools),
            Aid::Heap(heap) => heap.help(),
        }
    }
}

impl Batch {
    /// Берёт группы, пока они есть.
    fn work(self: &Arc<Batch>, shared: &Arc<Shared>, desk: &mut Desk) {
        // пока держим рельеф, задание не закончится
        let ground = self.ground.read().unwrap_or_else(PoisonError::into_inner);
        let Some(ground) = ground.as_ref() else { return };
        while let Some(&(i, share)) = self.order.get(self.next.fetch_add(1, Ordering::Relaxed)) {
            let mut group = lock(&self.groups[i]);
            let group = &mut *group;
            group.clock = ground.limit.clock(share);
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

impl<C: Chore> Errand<C> {
    /// Разбирает доли, пока они есть.
    fn work(&self, ground: &Ground, tools: &mut Tools) {
        let chore = self.chore.read().unwrap_or_else(PoisonError::into_inner);
        let Some(chore) = chore.as_ref() else { return };
        while let Some(part) = self.parts.get(self.next.fetch_add(1, Ordering::Relaxed)) {
            chore.act(&mut lock(part), ground, tools, Some(&self.team));
        }
    }
}

impl<C: Chore> Aided for Errand<C> {
    fn help(&self, tools: &mut Tools) {
        // пока дело не закончено, не закончена и группа, а с ней и всё задание: рельеф на месте и ждать его некому
        if self.next.load(Ordering::Relaxed) < self.parts.len() && self.chore.read().is_ok_and(|chore| chore.is_some()) {
            let ground = self.team.batch.ground.read().unwrap_or_else(PoisonError::into_inner);
            let Some(ground) = ground.as_ref() else { return };
            // о брошенной доле узнает сама группа
            if catch_unwind(AssertUnwindSafe(|| self.work(ground, tools))).is_err() {
                *tools = Tools::default();
            }
        }
    }
}

impl Team {
    /// Делает дело вместе с теми, кто свободен. Возвращает всё, что ей дали: доли в прежнем порядке, а недосчитанная так и останется
    /// недосчитанной.
    pub fn share<C: Chore>(&self, chore: C, parts: Vec<C::Part>, ground: &Ground, tools: &mut Tools) -> (C, Vec<C::Part>) {
        let errand = Arc::new(Errand { team: self.clone(), chore: RwLock::new(Some(chore)), parts: parts.into_iter().map(Mutex::new).collect(), next: AtomicUsize::new(0) });
        let aided: Arc<dyn Aided> = errand.clone();
        self.shared.invite(Aid::Chore(aided.clone()), self.shared.hands.min(errand.parts.len() - 1));
        // даже если работа оборвётся, тела надо вернуть
        if catch_unwind(AssertUnwindSafe(|| errand.work(ground, tools))).is_err() {
            *tools = Tools::default();
        }
        lock(&self.shared.board).aids.retain(|(aid, _)| !matches!(aid, Aid::Chore(other) if Arc::ptr_eq(other, &aided)));
        // Долей больше нет, но кто-то ещё досчитывает последние и смотрит на тела. Ждём, а если помощь нужна ему самому — помогаем.
        let chore = loop {
            match errand.chore.try_write() {
                Ok(mut chore) => break chore.take(),
                Err(TryLockError::Poisoned(chore)) => break chore.into_inner().take(),
                Err(TryLockError::WouldBlock) => {}
            }
            let aid = lock(&self.shared.board).aid();
            match aid {
                Some(aid) => aid.help(tools),
                None => yield_now(),
            }
        };
        let parts = errand.parts.iter().map(|part| std::mem::take(&mut *lock(part))).collect();
        (chore.expect("тела забирает только этот вызов"), parts)
    }
}

impl Crew for Team {
    fn hands(&self) -> usize {
        self.shared.hands
    }

    fn call(&self, work: Arc<dyn Work>, hands: usize) {
        self.shared.invite(Aid::Heap(work), hands);
    }

    fn dismiss(&self, work: &Arc<dyn Work>) {
        lock(&self.shared.board).aids.retain(|(aid, _)| !matches!(aid, Aid::Heap(other) if Arc::ptr_eq(other, work)));
    }
}

impl Board {
    /// Кому помочь.
    fn aid(&mut self) -> Option<Aid> {
        let (aid, calls) = self.aids.iter_mut().find(|(_, calls)| *calls > 0)?;
        *calls -= 1;
        Some(aid.clone())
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
        let order = queue(&costs, self.threads());
        // тяжёлой группе помощник не нужен: её считает один поток, остальным хватит того, что рядом
        let rest = costs.iter().sum::<usize>() - order.first().map_or(0, |&(i, _)| costs[i]);
        let calls = self.hands.len().min(rest.div_ceil(WORTH)).min(groups.len().saturating_sub(1));
        let batch = Arc::new(Batch {
            ground: RwLock::new(Some(ground)),
            left: AtomicUsize::new(groups.len()),
            groups: groups.into_iter().map(Mutex::new).collect(),
            order,
            next: AtomicUsize::new(0),
        });
        if calls > 0 {
            self.shared.call(calls, |board| (board.batch, board.calls) = (Some(batch.clone()), calls));
        }
        batch.work(&self.shared, desk);
        // групп больше нет, но кто-то ещё считает последние: поможем
        let mut board = lock(&self.shared.board);
        while batch.left.load(Ordering::Acquire) > 0 {
            if let Some(aid) = board.aid() {
                drop(board);
                aid.help(&mut desk.tools);
                board = lock(&self.shared.board);
            } else {
                board = self.shared.sleep(board);
            }
        }
        board.batch = None;
        drop(board);
        let ground = batch.ground.write().unwrap_or_else(PoisonError::into_inner).take();
        let groups = batch.groups.iter().map(|g| std::mem::take(&mut *lock(g))).collect();
        (ground.expect("рельеф забирает только этот вызов"), groups)
    }
}

/// От тяжёлых к лёгким. Тяжёлых бывает больше, чем потоков, и если первые возьмут всё время до конца, последним его не достанется. Поэтому
/// остаток времени делится на столько частей, за сколько кругов потоки обойдут эту группу и всех, кто за ней.
fn queue(costs: &[usize], threads: usize) -> Vec<(usize, f32)> {
    let mut order: Vec<_> = (0..costs.len()).collect();
    order.sort_by_key(|&i| (std::cmp::Reverse(costs[i]), i));
    let mut rest = costs.iter().sum::<usize>();
    let share = |i: usize| {
        let rounds = rest.div_ceil((threads * costs[i]).max(1)).max(1);
        rest -= costs[i];
        (i, 1.0 / rounds as f32)
    };
    order.into_iter().map(share).collect()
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
        } else if let Some(aid) = board.aid() {
            drop(board);
            aid.help(&mut desk.tools);
        } else {
            board = shared.rest(board);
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
    use crate::group::{Game, Pair, Part};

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

    /// Сколько времени получила бы каждая группа, если ему конец через 1, а нужно каждой больше.
    fn dealt(costs: &[usize], needs: &[f32], threads: usize) -> Vec<f32> {
        let (mut free, mut got) = (vec![0.0f32; threads], vec![0.0; costs.len()]);
        for (i, share) in queue(costs, threads) {
            let thread = (0..threads).min_by(|&a, &b| free[a].total_cmp(&free[b])).unwrap();
            got[i] = needs[i].min((1.0 - free[thread]).max(0.0) * share);
            free[thread] += got[i];
        }
        got
    }

    /// Тяжёлым группам времени достаётся примерно поровну, сколько бы их ни было, а одна среди лёгких получает его целиком.
    #[test]
    fn nobody_is_left_without_time() {
        for (count, threads) in [(8, 8), (9, 8), (12, 8), (20, 8), (100, 8), (3, 2), (50, 1)] {
            let got = dealt(&vec![500; count], &vec![9.0; count], threads);
            let fair = (threads as f32 / count as f32).min(1.0);
            assert!(got.iter().all(|got| *got > fair * 0.55), "{count} групп, потоков {threads}: {got:?}");
        }
        let (mut costs, mut needs) = (vec![4; 200], vec![0.001; 200]);
        (costs[77], needs[77]) = (30_000, 9.0);
        assert_eq!(dealt(&costs, &needs, 8)[77], 1.0);
        assert!(queue(&[], 8).is_empty());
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
            let (game, parts) = team.share(game, parts, &Ground::default(), &mut Tools::default());
            assert_eq!((game.spaces.len(), parts.len()), (5, 40));
            // дальше сорвавшейся могли и не дойти: группа всё равно не досчитана
            assert!(parts[..round % 40].iter().all(|part| part.done) && !parts[round % 40].done, "раунд {round}");
        }
        drop(std::panic::take_hook());
    }
}
