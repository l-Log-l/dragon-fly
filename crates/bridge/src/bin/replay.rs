//! Повторяет запись «чёрного ящика».
//!
//! `cargo run --release -p bridge --bin replay -- файл.dfr [номер тела]` — сходится ли повтор и где он разошёлся; с номером
//! тела печатает его путь по тикам.

use dragonfly_engine::record::play;

fn main() {
    let mut args = std::env::args().skip(1);
    let Some(path) = args.next() else {
        eprintln!("укажите файл записи");
        std::process::exit(2);
    };
    let follow = args.next().and_then(|id| id.parse::<u64>().ok());
    let file = std::fs::read(&path).unwrap_or_else(|e| {
        eprintln!("{path}: {e}");
        std::process::exit(2);
    });
    let mut troubles = 0;
    let played = play(&file, 0, |space, step| {
        let stats = space.world().stats();
        if stats.failed + stats.tally.unsolved > 0 {
            troubles += 1;
            println!("шаг {step}: групп с ошибкой {}, неточных решений {}", stats.failed, stats.tally.unsolved);
        }
        if let Some(body) = follow.and_then(|id| space.world().body(id)) {
            let at = body.center_in_world().map(|c| c as f64 / 4294967296.0);
            println!("шаг {step}: центр {at:.4?}, скорость {:.4?}, вращение {:.4?}{}", body.velocity, body.spin, if body.asleep() { ", спит" } else { "" });
        }
    });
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
