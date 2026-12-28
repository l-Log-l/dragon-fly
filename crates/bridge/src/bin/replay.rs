//! Повторяет запись «чёрного ящика».
//!
//! `cargo run --release -p bridge --bin replay -- файл.dfr [номер тела | приказы | ход] [потоков=N]` — сходится ли повтор, где он разошёлся
//! и какие шаги были самыми долгими. С номером тела печатает его путь по тикам, со словом «приказы» — что движку велели перед каждым шагом,
//! со словом «ход» — каждый шаг, который шёл дольше миллисекунды. Собран с `--features watch` — ещё и на что ушло время.

use dragonfly_engine::record::{orders, play, Spent};
use world::Stats;

/// Шаг одной строкой.
fn line(step: u32, spent: &Spent, stats: &Stats) -> String {
    format!(
        "шаг {step}: приказы {:.1} мс, расчёт {:.1} мс; тел {}, групп {} (замедлено {}, прожито {:.0} %), подшагов {}, решений {}, проходов {}, касаний {}, самая тяжёлая группа {:.1} мс",
        spent.orders.as_secs_f64() * 1e3,
        spent.step.as_secs_f64() * 1e3,
        stats.awake + stats.asleep,
        stats.groups,
        stats.slowed,
        stats.lived * 100.0,
        stats.tally.substeps,
        stats.tally.solves,
        stats.tally.sweeps,
        stats.tally.contacts,
        stats.effort as f64 / 1e6
    )
}

/// На что ушло время с прошлого вопроса; без наблюдателя — ни на что.
fn phases() {
    let spent = world::watch::spent();
    if spent.iter().any(|(_, time, _)| *time > 0.0) {
        let of = |(phase, time, count): &(world::watch::Phase, f64, u64)| format!("{} {time:.0} мс ({count})", phase.name());
        println!("  {}", spent.iter().filter(|(_, time, _)| *time >= 1.0).map(of).collect::<Vec<_>>().join(", "));
    }
}

fn main() {
    let mut args = std::env::args().skip(1);
    let Some(path) = args.next() else {
        eprintln!("укажите файл записи");
        std::process::exit(2);
    };
    let (mut what, mut threads) = (String::new(), 0);
    for arg in args {
        match arg.strip_prefix("потоков=").map(str::parse) {
            Some(Ok(count)) => threads = count,
            _ => what = arg,
        }
    }
    let follow = what.parse::<u64>().ok();
    let file = std::fs::read(&path).unwrap_or_else(|e| {
        eprintln!("{path}: {e}");
        std::process::exit(2);
    });
    if what == "приказы" {
        let heard = orders(&file, |step, order| println!("шаг {step}: {}", format!("{order:?}").chars().take(200).collect::<String>()));
        if let Err(why) = heard {
            eprintln!("{path}: {why}");
        }
        return;
    }
    let mut troubles = 0;
    let mut times = Vec::new();
    let played = play(&file, threads, |space, step, spent| {
        let stats = space.world().stats();
        if what == "ход" && spent.step.as_micros() > 1000 {
            println!("{}", line(step, &spent, &stats));
            phases();
        }
        times.push((spent.orders + spent.step, spent, step, stats));
        if stats.failed + stats.tally.unsolved > 0 {
            troubles += 1;
            println!("шаг {step}: групп с ошибкой {}, неточных решений {}", stats.failed, stats.tally.unsolved);
        }
        if let Some(body) = follow.and_then(|id| space.world().body(id)) {
            let at = body.center_in_world().map(|c| c as f64 / 4294967296.0);
            println!("шаг {step}: центр {at:.4?}, скорость {:.4?}, вращение {:.4?}{}", body.velocity, body.spin, if body.asleep() { ", спит" } else { "" });
        }
    });
    times.sort_by_key(|t| std::cmp::Reverse(t.0));
    for (_, spent, step, stats) in times.iter().take(10) {
        println!("{}", line(*step, spent, stats));
    }
    let of = |part: fn(&Spent) -> f64| times.iter().map(|(_, spent, ..)| part(spent)).sum::<f64>();
    println!("всего: приказы {:.0} мс, расчёт {:.0} мс", of(|s| s.orders.as_secs_f64() * 1e3), of(|s| s.step.as_secs_f64() * 1e3));
    phases();
    match played {
        Ok(played) => match played.parted {
            None => println!("шагов {}, повтор совпал с записью бит в бит, неполадок {troubles}", played.steps),
            Some(step) => {
                println!("шагов {}, повтор разошёлся с записью на шаге {step}", played.steps);
                std::process::exit(1);
            }
        },
        Err(why) => {
            eprintln!("{path}: {why}");
            std::process::exit(2);
        }
    }
}
