//! Повторяет запись «чёрного ящика».
//!
//! `cargo run --release -p bridge --bin replay -- файл.dfr [номер тела | приказы]` — сходится ли повтор, где он разошёлся и какие шаги
//! были самыми долгими; с номером тела печатает его путь по тикам, со словом «приказы» — что движку велели перед каждым шагом.

use dragonfly_engine::record::{orders, play};

fn main() {
    let mut args = std::env::args().skip(1);
    let Some(path) = args.next() else {
        eprintln!("укажите файл записи");
        std::process::exit(2);
    };
    let what = args.next().unwrap_or_default();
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
    let played = play(&file, 0, |space, step, spent| {
        let stats = space.world().stats();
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
        println!(
            "шаг {step}: приказы {:.1} мс, расчёт {:.1} мс; тел {}, групп {} (замедлено {}), касаний {}, самая тяжёлая группа {:.1} мс",
            spent.orders.as_secs_f64() * 1e3,
            spent.step.as_secs_f64() * 1e3,
            stats.awake + stats.asleep,
            stats.groups,
            stats.slowed,
            stats.tally.contacts,
            stats.effort as f64 / 1e6
        );
    }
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
