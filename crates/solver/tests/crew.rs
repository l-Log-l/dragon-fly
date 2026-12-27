//! Деление кучи на доли и очередь участков — сами по себе, без счёта сил.

use solver::crew::{seat, Layout, Relay, Round, PARTS};
use solver::problem::{Allowed, Problem, Row};
use std::collections::HashSet;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicU32, AtomicUsize, Ordering::SeqCst};
use std::sync::Mutex;
use std::thread::{scope, yield_now};

/// Числа, которые выглядят случайными, но всегда одни и те же.
fn random(seed: u64) -> impl FnMut(u64) -> u64 {
    let mut state = seed;
    move |below| {
        state = state.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407);
        (state >> 33) % below
    }
}

/// Куча из `count` тел, где каждое связано с соседями, а изредка — с кем попало, и по трое, и по четверо.
fn tangle(count: usize, far: u64, seed: u64) -> (Problem, Vec<[i32; 3]>) {
    let mut random = random(seed);
    let mut problem = Problem::default();
    problem.free = vec![[0.0; 6]; count];
    let places = (0..count).map(|_| [0; 3].map(|_| random(200) as i32)).collect();
    let row = Row::rigid(0.0, 1.0, 0.0, f32::NEG_INFINITY, f32::INFINITY);
    for body in 0..count as u64 {
        for _ in 0..4 {
            let size = if random(100) < far { 1 + random(4) } else { 1 + random(2) };
            let mut bodies = vec![body as u32];
            for _ in 1..size {
                let other = if random(100) < far { random(count as u64) } else { (body + 1 + random(8)).min(count as u64 - 1) } as u32;
                if !bodies.contains(&other) {
                    bodies.push(other);
                }
            }
            problem.add(Allowed::Ranges, &bodies, &[row], &vec![[0.0; 6]; bodies.len()]);
        }
    }
    (problem, places)
}

/// Каждое тело — ровно в одной доле, каждая связь — ровно в одном участке, и касается он только своих долей.
#[test]
fn everything_is_dealt_once() {
    for (count, far, seed) in [(1, 0, 1), (31, 10, 2), (64, 0, 3), (200, 5, 4), (511, 0, 5), (512, 3, 6), (3000, 1, 7)] {
        let (problem, places) = tangle(count, far, seed);
        let mut layout = Layout::default();
        layout.lay(&problem, &places);
        assert!(layout.parts.is_power_of_two() && layout.parts <= PARTS && layout.parts <= count.max(1));
        let mut bodies = vec![0; count];
        for part in 0..layout.parts {
            for (place, &body) in layout.bodies(part).iter().enumerate() {
                bodies[body as usize] += 1;
                assert_eq!(seat(layout.home[body as usize]), (part, place));
            }
        }
        assert!(bodies.iter().all(|times| *times == 1), "тел {count}");
        // доли равны: одна вторую не ждёт
        let sizes: Vec<usize> = (0..layout.parts).map(|part| layout.bodies(part).len()).collect();
        assert!(sizes.iter().max().unwrap() - sizes.iter().min().unwrap() <= 1, "{sizes:?}");

        let mut groups = vec![0; problem.groups.len()];
        for (number, job) in layout.jobs.iter().enumerate() {
            for &g in layout.groups(number) {
                groups[g as usize] += 1;
                let group = &problem.groups[g as usize];
                let parts: HashSet<usize> = group.bodies[..group.count as usize].iter().map(|b| seat(layout.home[*b as usize]).0).collect();
                assert_eq!(job.is_common(), parts.len() > 2);
                assert!(job.is_common() || parts.iter().all(|part| job.parts.contains(&(*part as u8))));
            }
        }
        assert!(groups.iter().all(|times| *times == 1), "тел {count}");
    }
}

/// Проверяет очередь: участки одной доли никогда не идут одновременно и всегда идут в одном порядке, а в каждом круге все — по разу.
struct Watch<'a> {
    layout: &'a Layout,
    busy: Vec<AtomicU32>,
    /// Какие участки прошли через каждую долю в этом круге.
    order: Vec<Mutex<Vec<usize>>>,
    first: Mutex<Vec<Vec<usize>>>,
    done: AtomicUsize,
    rounds: AtomicU32,
    /// На каком по счёту участке сорваться, если считает не хозяин.
    trap: Option<(std::thread::ThreadId, AtomicU32)>,
}

impl Round for Watch<'_> {
    fn work(&self, number: usize) {
        if let Some((owner, left)) = &self.trap {
            if std::thread::current().id() != *owner && left.fetch_sub(1, SeqCst) == 1 {
                panic!("нарочно");
            }
            yield_now();
        }
        let job = &self.layout.jobs[number];
        let parts: Vec<usize> = (0..self.layout.parts).filter(|&part| job.is_common() || job.parts.contains(&(part as u8))).collect();
        for &part in &parts {
            assert_eq!(self.busy[part].fetch_add(1, SeqCst), 0, "долю {part} считают двое");
        }
        for &part in &parts {
            self.order[part].lock().unwrap().push(number);
        }
        self.done.fetch_add(1, SeqCst);
        parts.iter().for_each(|&part| _ = self.busy[part].fetch_sub(1, SeqCst));
    }

    fn turn(&self) -> bool {
        assert_eq!(self.done.swap(0, SeqCst), self.layout.jobs.len());
        let order: Vec<Vec<usize>> = self.order.iter().map(|part| std::mem::take(&mut *part.lock().unwrap())).collect();
        let mut first = self.first.lock().unwrap();
        if first.is_empty() {
            *first = order;
        } else {
            assert_eq!(*first, order);
        }
        self.rounds.fetch_sub(1, SeqCst) > 1
    }
}

impl Watch<'_> {
    fn new(layout: &Layout, rounds: u32) -> Watch<'_> {
        let parts = || 0..layout.parts;
        Watch {
            layout,
            busy: parts().map(|_| AtomicU32::new(0)).collect(),
            order: parts().map(|_| Mutex::default()).collect(),
            first: Mutex::default(),
            done: AtomicUsize::new(0),
            rounds: AtomicU32::new(rounds),
            trap: None,
        }
    }
}

#[test]
fn jobs_of_one_part_never_meet() {
    let relay = Relay::default();
    for (count, far, seed) in [(64, 0, 1), (300, 0, 2), (600, 2, 3), (600, 0, 4)] {
        let (problem, places) = tangle(count, far, seed);
        let mut layout = Layout::default();
        layout.lay(&problem, &places);
        relay.prepare(&layout);
        let mut order = Vec::new();
        for hands in [0, 1, 7] {
            let watch = Watch::new(&layout, 300);
            scope(|s| relay.run(&watch, || (0..hands).for_each(|n| _ = s.spawn({ let (relay, watch) = (&relay, &watch); move || relay.help(watch, n) }))));
            assert_eq!(watch.rounds.load(SeqCst), 0);
            order.push(watch.first.into_inner().unwrap());
        }
        assert!(order.iter().all(|same| *same == order[0]));
    }
}

/// Помощник сорвался посреди участка: хозяин узнаёт об этом, а не ждёт вечно.
#[test]
fn a_broken_helper_does_not_hang_the_heap() {
    std::panic::set_hook(Box::new(|_| ()));
    for round in 0..50 {
        let (problem, places) = tangle(600, 2, round);
        let mut layout = Layout::default();
        layout.lay(&problem, &places);
        let relay = Relay::default();
        relay.prepare(&layout);
        let watch = Watch { trap: Some((std::thread::current().id(), AtomicU32::new(1 + round as u32 % 20))), ..Watch::new(&layout, u32::MAX) };
        let run = || scope(|s| relay.run(&watch, || (0..3).for_each(|n| _ = s.spawn({ let (relay, watch) = (&relay, &watch); move || relay.help(watch, n) }))));
        assert!(catch_unwind(AssertUnwindSafe(run)).is_err());
    }
    drop(std::panic::take_hook());
}
