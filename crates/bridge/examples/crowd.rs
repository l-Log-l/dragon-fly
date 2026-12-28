//! Физика на занятой машине: сколько времени берёт шаг, когда на тех же ядрах кипит чужая работа, и сколько её при этом успевают сделать.
//! На пустой машине считают почти все замеры, а сервер так не живёт: рядом рождается мир и работают другие моды.
//!
//! `cargo run --release -p bridge --example crowd -- [соседей=0 соседей=15] [потоков=1 потоков=8] [ящиков=1000] [важность=0] [часы=40] [разом=1]`
//!
//! Обычно меряется, за сколько сделана одна и та же работа. С `часы=40` — как в игре: тики каждые 50 мс, и у шага есть срок. Пятнадцать соседей
//! — столько потоков игра держит под рождение мира, когда ядер шестнадцать. Важность 1 — как у потока сервера, 0 — как у соседей. `разом=1` —
//! помощников всегда зовут всех.

#[path = "../../world/tests/common/mod.rs"]
mod common;
use common::*;
use dragonfly_engine::rank;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering::Relaxed};
use std::sync::Arc;
use std::time::{Duration, Instant};
use world::{Limit, Settings};

/// Чужая работа, почти та же, что и рождение мира: шум по таблице.
struct Neighbours {
    done: Arc<AtomicU64>,
    stop: Arc<AtomicBool>,
}

impl Neighbours {
    fn new(count: usize) -> Neighbours {
        let all = Neighbours { done: Arc::default(), stop: Arc::default() };
        for n in 0..count {
            let (done, stop) = (all.done.clone(), all.stop.clone());
            std::thread::spawn(move || {
                #[cfg(not(windows))]
                #[allow(unsafe_code)]
                {
                    unsafe extern "C" { fn setpriority(which: i32, who: u32, value: i32) -> i32; }
                    if let Some(nice) = std::env::var("OTHERS").ok().and_then(|s| s.parse::<i32>().ok()) {
                        assert_eq!(unsafe { setpriority(0, 0, nice) }, 0);
                    }
                }
                let table: Vec<f32> = (0..1 << 16).map(|i| ((i * 7919 + n * 31) as f32).sin()).collect();
                let mut at = n as u32;
                while !stop.load(Relaxed) {
                    let mut sum = 0.0f32;
                    for _ in 0..2000 {
                        at = at.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
                        let (a, b) = (table[(at >> 16) as usize], table[(at >> 8 & 0xFFFF) as usize]);
                        sum += (a + (b - a) * (at & 255) as f32 * (1.0 / 256.0)).sqrt().max(0.0);
                    }
                    std::hint::black_box(sum);
                    done.fetch_add(1, Relaxed);
                }
            });
        }
        all
    }

    /// Сколько сделано за секунду, пока идёт `act`.
    fn pace(&self, act: impl FnOnce()) -> f64 {
        let (was, start) = (self.done.load(Relaxed), Instant::now());
        act();
        (self.done.load(Relaxed) - was) as f64 / start.elapsed().as_secs_f64()
    }
}

impl Drop for Neighbours {
    fn drop(&mut self) {
        self.stop.store(true, Relaxed);
    }
}

/// Сколько миллисекунд процессора ушло на всю программу.
fn burnt() -> f64 {
    #[cfg(windows)]
    {
        #[allow(unsafe_code)]
        mod system {
            #[link(name = "kernel32")]
            unsafe extern "system" {
                pub safe fn GetCurrentProcess() -> isize;
                pub safe fn QueryProcessCycleTime(process: isize, cycles: &mut u64) -> i32;
            }
        }
        /// Тактов счётчика в миллисекунде.
        static PACE: std::sync::OnceLock<f64> = std::sync::OnceLock::new();
        // Само время система ведёт кусками по 16 мс, а такты — точно. Их темп снимается один раз, пока работает один этот поток.
        let cycles = || {
            let mut cycles = 0;
            system::QueryProcessCycleTime(system::GetCurrentProcess(), &mut cycles);
            cycles
        };
        let pace = *PACE.get_or_init(|| {
            let (start, was) = (Instant::now(), cycles());
            while start.elapsed() < Duration::from_millis(100) {
                std::hint::spin_loop();
            }
            (cycles() - was) as f64 / (start.elapsed().as_secs_f64() * 1e3)
        });
        cycles() as f64 / pace
    }
    #[cfg(not(windows))]
    {
        // поля 14 и 15, по сотой доле секунды; имя в скобках бывает и с пробелами
        let line = std::fs::read_to_string("/proc/self/stat").unwrap_or_default();
        line.rsplit(')').next().unwrap_or("").split_whitespace().skip(11).take(2).filter_map(|t| t.parse::<f64>().ok()).sum::<f64>() * 10.0
    }
}

fn main() {
    let said = |name: &str| std::env::args().filter_map(|a| a.strip_prefix(name).and_then(|n| n.parse::<i32>().ok())).collect::<Vec<_>>();
    let several = |name: &str, usual: Vec<i32>| Some(said(name)).filter(|t| !t.is_empty()).unwrap_or(usual);
    let one = |name: &str, usual: i32| said(name).last().copied().unwrap_or(usual);
    let clock = said("часы=").last().copied();
    rank::take(one("важность=", 1));
    burnt();
    for neighbours in several("соседей=", vec![0, 15]) {
        for threads in several("потоков=", vec![1, 2, 4, 8]) {
            let effort = if clock.is_some() { Settings::default().effort } else { f32::INFINITY };
            let settings = Settings { threads: threads as usize, greeting: rank::like_mine(), effort, eager: one("разом=", 0) > 0, ..Settings::default() };
            let (mut w, _) = pen(settings, one("ящиков=", 1000), &[STONE], 7);
            // пока ящики летят, считать нечего
            (0..12).for_each(|_| w.step(TICK));
            let others = Neighbours::new(neighbours as usize);
            std::thread::sleep(Duration::from_millis(300));
            let alone = others.pace(|| std::thread::sleep(Duration::from_secs(1)));
            let ticks = one("тиков=", if clock.is_some() { 290 } else { 80 });
            let (mut times, mut slowed, mut lived, mut hands) = (Vec::new(), 0, 0.0, 0);
            let (begun, spent) = (Instant::now(), burnt());
            let beside = others.pace(|| {
                for tick in 0..ticks {
                    let mut start = Instant::now();
                    if let Some(clock) = clock {
                        // отстал — догоняет, как и сервер
                        std::thread::sleep((begun + Duration::from_millis(50 * tick as u64)).saturating_duration_since(start));
                        start = Instant::now();
                        w.step_within(TICK, Limit::Clock(start + Duration::from_millis(clock as u64)));
                    } else {
                        w.step(TICK);
                    }
                    times.push(start.elapsed().as_secs_f64() * 1e3);
                    (slowed, lived, hands) = (slowed + w.stats().slowed.min(1), lived + w.stats().lived, hands + w.called());
                }
            });
            let count = ticks as f64;
            let (mean, spent) = (times.iter().sum::<f64>() / count, (burnt() - spent) / count);
            times.sort_by(f64::total_cmp);
            print!("соседей {neighbours:2}, потоков {threads}: {mean:5.1} мс на тик, каждый двадцатый дольше {:5.1}, худший {:5.1}", times[times.len() * 95 / 100], times[times.len() - 1]);
            if clock.is_some() {
                print!("; прожито {:.0} %, замедлено {slowed} из {ticks}, работало потоков {:.1}", lived as f64 / count * 100.0, hands as f64 / count);
            }
            match neighbours {
                0 => println!("; процессор {spent:.1} мс на тик"),
                _ => println!("; соседи успели {:.0} % своего", beside / alone * 100.0),
            }
        }
    }
}
