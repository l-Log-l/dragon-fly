//! Наблюдатель для разработки: часы по фазам, счётчики, рассказ о решениях движка и пороги, которые можно менять без пересборки.
//!
//! Включается сборкой с `--features watch`. Без неё всё здесь пустое, и компилятор ничего от наблюдателя в движке не оставляет. Пока пороги
//! не тронуты, ответ с ним и без него один и тот же.

/// На что уходит время тика.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Phase {
    Gather,
    Patch,
    Touch,
    Look,
    Solve,
    Feel,
    Smash,
    Move,
    Sag,
    Doze,
    Scatter,
}

impl Phase {
    pub const ALL: [Phase; 11] = [
        Phase::Gather,
        Phase::Patch,
        Phase::Touch,
        Phase::Look,
        Phase::Solve,
        Phase::Feel,
        Phase::Smash,
        Phase::Move,
        Phase::Sag,
        Phase::Doze,
        Phase::Scatter,
    ];

    pub fn name(self) -> &'static str {
        match self {
            Phase::Gather => "сбор групп",
            Phase::Patch => "правка блоков",
            Phase::Touch => "касания",
            Phase::Look => "вода и скорости",
            Phase::Solve => "решатель",
            Phase::Feel => "побудка",
            Phase::Smash => "ломка",
            Phase::Move => "движение",
            Phase::Sag => "просадка",
            Phase::Doze => "сон",
            Phase::Scatter => "разбор групп",
        }
    }
}

/// Порог, который наблюдатель может подменить: `knob!(FIRM)`. Подобран — обёртку убрать.
#[allow(unused_macros)]
macro_rules! knob {
    ($name:ident) => {
        $crate::watch::knob(stringify!($name), $name)
    };
}
#[allow(unused_imports)]
pub(crate) use knob;

pub use kind::*;

#[cfg(feature = "watch")]
mod kind {
    use super::Phase;
    use std::collections::BTreeMap;
    use std::sync::atomic::{AtomicBool, AtomicU64, Ordering::Relaxed};
    use std::sync::Mutex;
    use std::time::Instant;

    /// Наносекунды и сколько раз фаза началась.
    static SPENT: [[AtomicU64; 2]; Phase::ALL.len()] = [const { [const { AtomicU64::new(0) }; 2] }; Phase::ALL.len()];
    static TALKS: AtomicBool = AtomicBool::new(false);
    static KNOBS: Mutex<BTreeMap<String, f32>> = Mutex::new(BTreeMap::new());
    static COUNTS: Mutex<BTreeMap<&str, u64>> = Mutex::new(BTreeMap::new());

    /// Часы одной фазы: идут, пока значение живо.
    pub struct Clock(Phase, Instant);

    impl Drop for Clock {
        fn drop(&mut self) {
            let [time, count] = &SPENT[self.0 as usize];
            time.fetch_add(self.1.elapsed().as_nanos() as u64, Relaxed);
            count.fetch_add(1, Relaxed);
        }
    }

    pub(crate) fn clock(phase: Phase) -> Clock {
        Clock(phase, Instant::now())
    }

    /// Сколько миллисекунд ушло на каждую фазу с прошлого вопроса и сколько раз она начиналась. Группы считаются разом, поэтому в сумме может
    /// выйти больше тика.
    pub fn spent() -> Vec<(Phase, f64, u64)> {
        let of = |phase| SPENT[phase as usize].each_ref().map(|n| n.swap(0, Relaxed));
        Phase::ALL.into_iter().map(|phase| (phase, of(phase))).map(|(phase, [time, count])| (phase, time as f64 / 1e6, count)).collect()
    }

    /// Прибавляет к счётчику с этим именем.
    pub(crate) fn mark(name: &'static str, more: usize) {
        if more > 0 {
            *COUNTS.lock().expect("счётчики целы").entry(name).or_default() += more as u64;
        }
    }

    /// Сколько набралось с прошлого вопроса.
    pub fn counted() -> Vec<(&'static str, u64)> {
        std::mem::take(&mut *COUNTS.lock().expect("счётчики целы")).into_iter().collect()
    }

    /// Рассказывать ли, что и почему движок решил.
    pub fn listen(on: bool) {
        TALKS.store(on, Relaxed);
    }

    pub(crate) fn say(what: impl FnOnce() -> String) {
        if TALKS.load(Relaxed) {
            println!("    {}", what());
        }
    }

    /// Меняет порог с этим именем.
    pub fn turn(name: &str, value: f32) {
        KNOBS.lock().expect("ручки целы").insert(name.to_owned(), value);
    }

    #[allow(dead_code)]
    pub(crate) fn knob(name: &str, usual: f32) -> f32 {
        KNOBS.lock().expect("ручки целы").get(name).copied().unwrap_or(usual)
    }
}

#[cfg(not(feature = "watch"))]
mod kind {
    use super::Phase;

    pub struct Clock;

    #[inline(always)]
    pub(crate) fn clock(_: Phase) -> Clock {
        Clock
    }

    pub fn spent() -> Vec<(Phase, f64, u64)> {
        Vec::new()
    }

    #[inline(always)]
    pub(crate) fn mark(_: &'static str, _: usize) {}

    pub fn counted() -> Vec<(&'static str, u64)> {
        Vec::new()
    }

    pub fn listen(_: bool) {}

    #[inline(always)]
    pub(crate) fn say(_: impl FnOnce() -> String) {}

    pub fn turn(_: &str, _: f32) {}

    #[allow(dead_code)]
    #[inline(always)]
    pub(crate) const fn knob(_: &str, usual: f32) -> f32 {
        usual
    }
}
