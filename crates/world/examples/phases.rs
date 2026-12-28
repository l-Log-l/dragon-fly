//! На что уходит тик, пока груда ящиков падает, валится, ложится и лежит.
//!
//! `cargo run --release -p world --features watch --example phases -- [ящиков=1000] [потоков=1] [заново] [ИМЯ:ЧИСЛО]…`
//!
//! `заново` — без сита касаний, `ИМЯ:ЧИСЛО` подменяет постоянную, записанную через `knob!`. Рядом с временем — работа по счёту: сколько тик
//! стоил бы, если верить ценам из `group.rs`.
#[path = "../tests/common/mod.rs"]
mod common;
use common::*;
use std::time::Instant;
use world::{watch, Settings};

fn main() {
    let said = |name: &str| std::env::args().skip(1).find_map(|a| a.strip_prefix(name).map(str::to_owned));
    let number = |name: &str, usual: usize| said(name).and_then(|s| s.parse().ok()).unwrap_or(usual);
    for (name, value) in std::env::args().skip(1).filter_map(|a| a.split_once(':').map(|(name, value)| (name.to_owned(), value.parse().expect("число")))) {
        watch::turn(&name, value);
    }
    let settings = Settings { threads: number("потоков=", 1), effort: f32::INFINITY, sieve: said("заново").is_none(), ..Settings::default() };
    let (mut w, _) = pen(settings, number("ящиков=", 1000) as i32, &[STONE], 7);
    for (name, seconds) in [("падают, 0–2 с", 2), ("валятся, 2–5 с", 3), ("ложатся, 5–8 с", 3), ("лежат, 8–15 с", 7)] {
        watch::spent();
        watch::counted();
        let ticks = seconds * 20;
        let mean = |sum: u64| sum as f64 / ticks as f64;
        let (mut effort, mut awake, mut counts) = (0, 0, [0; 4]);
        let start = Instant::now();
        for _ in 0..ticks {
            w.step(TICK);
            let stats = w.stats();
            let t = stats.tally;
            effort += stats.effort;
            awake += stats.awake as u64;
            for (sum, n) in counts.iter_mut().zip([t.substeps, t.contacts, t.solves, t.sweeps]) {
                *sum += n as u64;
            }
        }
        let all = start.elapsed().as_secs_f64() * 1e3 / ticks as f64;
        let [substeps, contacts, solves, sweeps] = counts.map(mean);
        println!("{name}: {all:.1} мс на тик, по счёту {:.1}; бодрых {:.0}, подшагов {substeps:.1}, касаний {contacts:.0}, решений {solves:.0}, проходов {sweeps:.0}", mean(effort) / 1e6, mean(awake));
        for (phase, ms, times) in watch::spent() {
            println!("    {:<16} {:>6.2} мс  {:>3.0} %  {:>6.1} раз", phase.name(), ms / ticks as f64, ms / ticks as f64 / all * 100.0, mean(times as u64));
        }
        for (name, n) in watch::counted() {
            println!("    {name}: {:.1}", n as f64 / ticks as f64);
        }
    }
}
