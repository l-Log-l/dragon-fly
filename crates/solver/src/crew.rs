//! Одна куча на несколько потоков.
//!
//! Тела делятся на доли по месту: кто стоит рядом, тот в одной доле. Связи внутри доли другим не мешают, и доли считаются одновременно.
//! Связи между двумя долями — шов: он ждёт, пока обе доли закончат своё. Швы каждой доли идут в заранее выбранном порядке, поэтому
//! ответ один и тот же, сколько бы ни было потоков и кто бы из них ни успел раньше.
//!
//! Доли зависят только от самой кучи: сколько в ней тел и где они. Число потоков на деление не влияет, иначе от него зависел бы и ответ.
//!
//! Проход по куче длится десятки микросекунд, и разбудить поток стоит столько же. Поэтому, пока куча считается, потоки ждут друг друга, не
//! засыпая, а участки берут сами: кто освободился, тот и взял. Не пришёл никто — всё посчитает тот, кто звал.

use crate::problem::Problem;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::Ordering::{AcqRel, Acquire, Relaxed, Release};
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64};
use std::sync::Arc;

/// Больше долей не бывает.
pub const PARTS: usize = 16;
/// Участков не больше: сами доли, шов каждой пары и общий.
pub const JOBS: usize = PARTS + PARTS * (PARTS - 1) / 2 + 1;
const WORDS: usize = JOBS.div_ceil(64);
/// Тел в доле не меньше: иначе потоки больше ждали бы друг друга, чем считали.
const FEW: usize = 32;
/// Участка нет.
const NONE: u8 = u8::MAX;
/// Столько раз поток заглядывает за работой, прежде чем уступить место другим программам.
const PATIENCE: u32 = 512;

/// Работа, в которой можно помочь.
pub trait Work: Send + Sync {
    /// Помогает, пока есть чем. Вызывать можно когда угодно, и опоздать не страшно.
    fn help(&self);
}

/// Остальные потоки.
pub trait Crew {
    /// Сколько их.
    fn hands(&self) -> usize;
    /// Зовёт на помощь не больше `hands` из них.
    fn call(&self, work: Arc<dyn Work>, hands: usize);
    /// Помощь больше не нужна. Кто уже пришёл, уйдёт сам.
    fn dismiss(&self, work: &Arc<dyn Work>);
}

/// Каждому — своя строка памяти процессора: соседи по списку не мешают друг другу.
#[derive(Default)]
#[repr(align(64))]
pub struct Apart<T>(pub T);

/// Участок: чьих тел он касается и кто ждёт его конца.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Job {
    /// У доли — она сама и никого, у шва — две, у общего участка — никого: он касается всех.
    pub parts: [u8; 2],
    /// Следующий участок каждой из них.
    then: [u8; 2],
    /// Сколько участков должны закончиться раньше.
    after: u8,
}

impl Job {
    /// Чьи это тела, если участок общий, — всех.
    pub fn is_common(&self) -> bool {
        self.parts[0] == NONE
    }

    /// Доли, которых после этого участка никто уже не тронет.
    pub fn closes(&self) -> impl Iterator<Item = usize> + '_ {
        self.parts.iter().zip(&self.then).filter(|(part, then)| **part != NONE && **then == NONE).map(|(part, _)| *part as usize)
    }
}

/// Как куча поделена.
#[derive(Default)]
pub struct Layout {
    pub parts: usize,
    /// Сначала доли, потом швы, последним — общий участок, если он есть.
    pub jobs: Vec<Job>,
    /// Доля каждого тела — в старших восьми битах — и место в ней.
    pub home: Vec<u32>,
    /// Тела по долям: `bodies[body_ends[p]..body_ends[p + 1]]`.
    bodies: Vec<u32>,
    body_ends: Vec<u32>,
    /// Связи по участкам, в прежнем порядке.
    groups: Vec<u32>,
    group_ends: Vec<u32>,
    /// Какому участку досталась связь.
    owners: Vec<u8>,
}

/// Доля и место в ней.
#[inline]
pub fn seat(home: u32) -> (usize, usize) {
    ((home >> 24) as usize, (home & 0xFF_FFFF) as usize)
}

impl Layout {
    /// Делит кучу. `places` — где стоят тела: единица любая, лишь бы одна.
    pub fn lay(&mut self, problem: &Problem, places: &[[i32; 3]]) {
        let count = problem.free.len();
        assert!(places.len() == count && count < 1 << 24);
        self.parts = (count / FEW).clamp(1, PARTS);
        // степень двойки: делить удобно пополам
        self.parts = 1 << self.parts.ilog2();
        self.home.clear();
        self.home.resize(count, 0);
        self.bodies.clear();
        self.bodies.extend(0..count as u32);
        halve(&mut self.bodies, places, self.parts, 0, &mut self.home);
        // внутри доли тела идут в порядке задачи
        self.body_ends.clear();
        self.body_ends.resize(self.parts + 1, 0);
        self.home.iter().for_each(|part| self.body_ends[*part as usize + 1] += 1);
        (0..self.parts).for_each(|p| self.body_ends[p + 1] += self.body_ends[p]);
        let mut next: [u32; PARTS] = std::array::from_fn(|p| self.body_ends.get(p).copied().unwrap_or(0));
        for (body, home) in self.home.iter_mut().enumerate() {
            let part = *home as usize;
            self.bodies[next[part] as usize] = body as u32;
            *home = (part as u32) << 24 | (next[part] - self.body_ends[part]);
            next[part] += 1;
        }
        self.share(problem);
    }

    /// Раздаёт связи участкам и ставит швы в очередь.
    fn share(&mut self, problem: &Problem) {
        // связь касается одной доли, двух или больше
        let pair = |a: usize, b: usize| a * PARTS + b;
        let mut weights = [0u32; PARTS * PARTS];
        let mut common = false;
        for group in &problem.groups {
            let (low, high) = self.ends(&group.bodies[..group.count as usize]);
            match high {
                Some(high) => weights[pair(low, high)] += 1,
                None => common = true,
            }
        }
        // Швы красятся: у швов одного цвета все доли разные, и считать их можно разом. Тяжёлые выбирают цвет первыми.
        let mut seams: Vec<(u8, u8, u32)> = Vec::new();
        for a in 0..self.parts {
            for b in a + 1..self.parts {
                if weights[pair(a, b)] > 0 {
                    seams.push((a as u8, b as u8, weights[pair(a, b)]));
                }
            }
        }
        seams.sort_unstable_by_key(|&(a, b, weight)| (std::cmp::Reverse(weight), a, b));
        let mut taken = [0u32; PARTS];
        let mut order: Vec<(u32, (u8, u8, u32))> = seams
            .into_iter()
            .map(|seam| {
                let (a, b) = (seam.0 as usize, seam.1 as usize);
                let color = (!(taken[a] | taken[b])).trailing_zeros();
                taken[a] |= 1 << color;
                taken[b] |= 1 << color;
                (color, seam)
            })
            .collect();
        order.sort_by_key(|&(color, _)| color);

        self.jobs.clear();
        self.jobs.extend((0..self.parts as u8).map(|p| Job { parts: [p, NONE], then: [NONE; 2], after: 0 }));
        let mut numbers = [NONE; PARTS * PARTS];
        (0..self.parts).for_each(|p| numbers[pair(p, p)] = p as u8);
        // последний участок каждой доли
        let mut ends: [usize; PARTS] = std::array::from_fn(|p| p);
        let follow = |jobs: &mut Vec<Job>, ends: &mut [usize; PARTS], part: u8, next: usize| {
            let last = &mut jobs[ends[part as usize]];
            let side = (last.parts[0] != part) as usize;
            last.then[side] = next as u8;
            ends[part as usize] = next;
        };
        for (_, (a, b, _)) in order {
            let me = self.jobs.len();
            follow(&mut self.jobs, &mut ends, a, me);
            follow(&mut self.jobs, &mut ends, b, me);
            self.jobs.push(Job { parts: [a, b], then: [NONE; 2], after: 2 });
            numbers[pair(a as usize, b as usize)] = me as u8;
        }
        if common {
            let me = self.jobs.len();
            (0..self.parts as u8).for_each(|p| follow(&mut self.jobs, &mut ends, p, me));
            self.jobs.push(Job { parts: [NONE; 2], then: [NONE; 2], after: self.parts as u8 });
        }

        let last = self.jobs.len() as u8 - 1;
        self.owners.clear();
        for group in &problem.groups {
            let (low, high) = self.ends(&group.bodies[..group.count as usize]);
            self.owners.push(high.map_or(last, |high| numbers[pair(low, high)]));
        }
        self.group_ends.clear();
        self.group_ends.resize(self.jobs.len() + 1, 0);
        self.owners.iter().for_each(|job| self.group_ends[*job as usize + 1] += 1);
        (0..self.jobs.len()).for_each(|j| self.group_ends[j + 1] += self.group_ends[j]);
        let mut next = self.group_ends.clone();
        self.groups.clear();
        self.groups.resize(problem.groups.len(), 0);
        for (g, job) in self.owners.iter().enumerate() {
            self.groups[next[*job as usize] as usize] = g as u32;
            next[*job as usize] += 1;
        }
    }

    /// Самая малая и самая большая доля этих тел; второй нет, если долей больше двух.
    fn ends(&self, bodies: &[u32]) -> (usize, Option<usize>) {
        let part = |b: &u32| seat(self.home[*b as usize]).0;
        let low = bodies.iter().map(part).min().unwrap_or(0);
        let high = bodies.iter().map(part).max().unwrap_or(0);
        (low, bodies.iter().map(part).all(|p| p == low || p == high).then_some(high))
    }

    /// Тела этой доли.
    pub fn bodies(&self, part: usize) -> &[u32] {
        &self.bodies[self.body_ends[part] as usize..self.body_ends[part + 1] as usize]
    }

    /// Связи этого участка.
    pub fn groups(&self, job: usize) -> &[u32] {
        &self.groups[self.group_ends[job] as usize..self.group_ends[job + 1] as usize]
    }

    /// Каким по счёту из тел участка стоит тело: доля среди долей этого участка — в старших битах, как и в `home`.
    #[inline]
    pub fn seat_in(&self, job: &Job, body: u32) -> u32 {
        let home = self.home[body as usize];
        if job.is_common() {
            return home;
        }
        ((home >> 24) as u8 != job.parts[0]) as u32 * (1 << 24) | home & 0xFF_FFFF
    }
}

/// Делит тела пополам поперёк самой длинной стороны, а половины — снова, пока не выйдет `parts` долей. Номера долей — в `home`.
fn halve(bodies: &mut [u32], places: &[[i32; 3]], parts: usize, first: usize, home: &mut [u32]) {
    if parts == 1 {
        bodies.iter().for_each(|&b| home[b as usize] = first as u32);
        return;
    }
    let (mut low, mut high) = ([i32::MAX; 3], [i32::MIN; 3]);
    for &b in bodies.iter() {
        for i in 0..3 {
            low[i] = low[i].min(places[b as usize][i]);
            high[i] = high[i].max(places[b as usize][i]);
        }
    }
    let long = |i: usize| high[i] as i64 - low[i] as i64;
    let axis = (0..3).fold(0, |best, i| if long(i) > long(best) { i } else { best });
    let half = bodies.len() / 2;
    // номер тела решает спор, и половины не зависят от порядка в списке
    bodies.select_nth_unstable_by_key(half, |&b| (places[b as usize][axis], b));
    let (left, right) = bodies.split_at_mut(half);
    halve(left, places, parts / 2, first, home);
    halve(right, places, parts / 2, first + parts / 2, home);
}

/// Что делать на участках.
pub trait Round {
    /// Считает участок. Соседи по очереди свои дела с его телами уже закончили.
    fn work(&self, job: usize);
    /// Круг закончен, никто ничего не считает. `true` — начать следующий.
    fn turn(&self) -> bool;
}

/// Очередь участков: круг за кругом.
///
/// Всё в ней — атомарное: помощник может заглянуть и посреди работы, и после неё.
pub struct Relay {
    /// Участки, за которые можно браться, по биту на каждый. Доли — в первом слове.
    ready: [Apart<AtomicU64>; WORDS],
    /// Скольких ещё ждёт участок.
    left: [AtomicU32; JOBS],
    /// Сколько участков не закончено в этом круге.
    undone: Apart<AtomicU32>,
    /// Идёт ли работа.
    open: Apart<AtomicBool>,
    /// Кто-то сорвался посреди участка: дальше считать нечего.
    broken: AtomicBool,
    /// Кто ждёт участка (два младших байта) и скольких ждёт он сам. За работу не меняется, как и числа ниже.
    plan: [AtomicU32; JOBS],
    jobs: AtomicU32,
    parts: AtomicU32,
}

impl Default for Relay {
    fn default() -> Self {
        Relay {
            ready: Default::default(),
            left: std::array::from_fn(|_| AtomicU32::new(0)),
            undone: Default::default(),
            open: Default::default(),
            broken: AtomicBool::new(false),
            plan: std::array::from_fn(|_| AtomicU32::new(0)),
            jobs: AtomicU32::new(0),
            parts: AtomicU32::new(1),
        }
    }
}

impl Relay {
    /// Готовит очередь. Прежняя работа закончена.
    pub fn prepare(&self, layout: &Layout) {
        for (plan, job) in self.plan.iter().zip(&layout.jobs) {
            plan.store(u32::from_le_bytes([job.then[0], job.then[1], job.after, 0]), Relaxed);
        }
        self.jobs.store(layout.jobs.len() as u32, Relaxed);
        self.parts.store(layout.parts as u32, Relaxed);
    }

    /// Сколько в работе долей.
    pub fn parts(&self) -> usize {
        self.parts.load(Relaxed) as usize
    }

    /// Начинает круг: сначала берутся доли.
    fn start(&self) {
        let jobs = self.jobs.load(Relaxed);
        for (left, plan) in self.left.iter().zip(&self.plan).take(jobs as usize) {
            left.store(plan.load(Relaxed) >> 16, Relaxed);
        }
        self.undone.0.store(jobs, Relaxed);
        // все доли — в первом слове, остальные к началу круга пусты
        self.ready[0].0.store((1 << self.parts()) - 1, Release);
    }

    /// Берёт участок; сначала — ту же долю, что и в прошлый раз: её тела у потока под рукой.
    fn take(&self, own: usize) -> Option<usize> {
        let mine = 1 << own;
        if self.ready[0].0.load(Relaxed) & mine != 0 && self.ready[0].0.fetch_and(!mine, Acquire) & mine != 0 {
            return Some(own);
        }
        for (w, word) in self.ready.iter().enumerate() {
            let mut bits = word.0.load(Relaxed);
            while bits != 0 {
                let bit = bits & bits.wrapping_neg();
                let was = word.0.fetch_and(!bit, Acquire);
                if was & bit != 0 {
                    return Some(w * 64 + bit.trailing_zeros() as usize);
                }
                bits = was;
            }
        }
        None
    }

    /// Участок закончен. Отвечает, за какой взяться сразу: его тела только что были в руках.
    fn done(&self, job: usize, round: &impl Round) -> Option<usize> {
        let mut next = None;
        for then in self.plan[job].load(Relaxed).to_le_bytes().into_iter().take(2) {
            if then != NONE && self.left[then as usize].fetch_sub(1, AcqRel) == 1 {
                match next {
                    None => next = Some(then as usize),
                    Some(_) => _ = self.ready[then as usize / 64].0.fetch_or(1 << (then % 64), Release),
                }
            }
        }
        if self.undone.0.fetch_sub(1, AcqRel) == 1 {
            if round.turn() {
                self.start();
            } else {
                self.open.0.store(false, Release);
            }
        }
        next
    }

    /// Берёт участки, пока идёт работа.
    fn go(&self, round: &impl Round, mut own: usize) {
        let mut idle = 0;
        loop {
            let Some(mut job) = self.take(own) else {
                if !self.open.0.load(Acquire) || self.broken.load(Relaxed) {
                    return;
                }
                idle += 1;
                if idle < PATIENCE {
                    std::hint::spin_loop();
                } else {
                    std::thread::yield_now();
                }
                continue;
            };
            idle = 0;
            loop {
                if job < PARTS {
                    own = job;
                }
                round.work(job);
                match self.done(job, round) {
                    Some(next) => job = next,
                    None => break,
                }
            }
        }
    }

    /// Считает круг за кругом, пока [`Round::turn`] не скажет «хватит». `call` зовёт помощников: раньше, чем есть чем помочь, звать их
    /// нельзя — придут и уйдут.
    pub fn run(&self, round: &impl Round, call: impl FnOnce()) {
        // сорвётся здесь — остальные об этом узнают
        let fuse = Fuse(&self.broken);
        self.open.0.store(true, Relaxed);
        self.start();
        call();
        self.go(round, 0);
        assert!(!self.broken.load(Relaxed), "проходы оборвались у помощника");
        std::mem::forget(fuse);
    }

    /// Помогает тому, кто считает. `own` — за какую долю браться первой.
    pub fn help(&self, round: &impl Round, own: usize) {
        if catch_unwind(AssertUnwindSafe(|| self.go(round, own % PARTS))).is_err() {
            self.broken.store(true, Relaxed);
        }
    }
}

/// Помечает работу сорванной, если до конца не дошли.
struct Fuse<'a>(&'a AtomicBool);

impl Drop for Fuse<'_> {
    fn drop(&mut self) {
        self.0.store(true, Relaxed);
    }
}
