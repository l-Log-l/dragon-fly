//! Замена движка на ходу: так же, как это делает Java, только без Java.

use dragonfly_engine::engine::function;
use dragonfly_engine::protocol::{stamp, Order, Settings};
use dragonfly_engine::wire::{Boxes, Cells, Wire};
use dragonfly_loader::*;
use kernel::rot::{Pose, Quat};
use kernel::section::{Packed, CELLS};
use std::path::{Path, PathBuf};
use std::ptr::null;

/// Собранная библиотека движка лежит рядом с тестом.
fn built() -> PathBuf {
    let own = std::env::current_exe().unwrap();
    let mut found: Vec<PathBuf> = std::fs::read_dir(own.parent().unwrap()).unwrap().map(|f| f.unwrap().path()).collect();
    found.retain(|p| {
        let name = p.file_name().unwrap().to_string_lossy().into_owned();
        name.contains("dragonfly_engine") && Path::new(&name).extension().is_some_and(|e| e == std::env::consts::DLL_EXTENSION)
    });
    found.sort_by_key(|p| p.metadata().unwrap().modified().unwrap());
    found.pop().expect("библиотека движка не собрана")
}

fn copy(name: &str) -> PathBuf {
    let to = Path::new(env!("CARGO_TARGET_TMPDIR")).join(format!("{name}.{}", std::env::consts::DLL_EXTENSION));
    std::fs::copy(built(), &to).unwrap();
    to
}

fn open(path: &Path, protocol: u64) -> Result<i64, String> {
    let path = path.to_string_lossy().into_owned();
    let mut why = vec![0u8; 1000];
    let answer = unsafe { Java_dev_dragonfly_engine_Native_open(null(), null(), path.as_ptr() as i64, path.len() as i32, protocol as i64, why.as_mut_ptr() as i64, why.len() as i32) };
    if answer < 0 {
        why.truncate((-1 - answer) as usize);
        return Err(String::from_utf8(why).unwrap());
    }
    Ok(answer)
}

fn close(engine: i64) {
    unsafe { Java_dev_dragonfly_engine_Native_close(null(), null(), engine) }
}

fn call(engine: i64, function: u32, world: u64, input: &[u8]) -> Result<Vec<u8>, i64> {
    let mut output = vec![0u8; 1 << 20];
    let answer = unsafe { Java_dev_dragonfly_engine_Native_call(null(), null(), engine, function as i32, world as i64, input.as_ptr() as i64, input.len() as i32, output.as_mut_ptr() as i64, output.len() as i32) };
    if answer < 0 {
        return Err(answer);
    }
    output.truncate(answer as usize);
    Ok(output)
}

fn number(engine: i64, function: u32, input: &[u8]) -> u64 {
    let answer = unsafe { Java_dev_dragonfly_engine_Native_call(null(), null(), engine, function as i32, 0, input.as_ptr() as i64, input.len() as i32, 0, 0) };
    assert!(answer >= 0);
    answer as u64
}

/// Тик мира: отчёт о нём — всё, что видит игра.
fn tick(engine: i64, world: u64) -> Vec<u8> {
    call(engine, function::START, world, &[0.05f32, 0.0].map(f32::to_le_bytes).concat()).unwrap();
    let mut report = call(engine, function::FINISH, world, &[]).unwrap();
    // время расчёта каждый раз своё, да и потоков у движков не поровну
    report.drain(8..16);
    report
}

/// Пол и падающий на него кубик.
fn scene() -> Vec<u8> {
    let mut out = Vec::new();
    let whole = Boxes(vec![[0, 0, 0, 256, 256, 256]]);
    Order::State { state: 1, boxes: whole, friction: 0.7, bounce: 0.0, stick: 0.0, strength: 1000.0, mass: 1000.0, fluid: 0, amount: 0, falling: false, solid: true, tight: false, binds: false }.write(&mut out);
    for x in -2..2 {
        for z in -2..2 {
            for y in -4..4 {
                Order::Terrain { at: [x, y, z], states: Packed::single((y == -1) as u32), placed: Cells::default() }.write(&mut out);
            }
        }
    }
    let mut words = vec![0u64; CELLS / 16];
    words[0] = 1;
    let palette = (0..16).map(|i| (i == 1) as u32).collect();
    let at = [0.3, 2.7, 0.1].map(|c: f64| (c * 4294967296.0) as i64);
    Order::Body { body: 1 << 32, free: true, pose: Pose { at, rot: Quat { x: 1 << 29, ..Quat::IDENTITY } } }.write(&mut out);
    Order::Section { body: 1 << 32, at: [0; 3], states: Packed::new(4, palette, words).unwrap(), placed: Cells::default(), masses: Cells::default() }.write(&mut out);
    out
}

/// Мир уходит из одной библиотеки в другую посреди падения и дальше живёт так, будто его не трогали. Старую библиотеку после
/// закрытия можно стереть с диска: значит, система её и правда выгрузила.
#[test]
fn a_world_survives_the_swap_of_the_engine() {
    let (old, new) = (copy("engine-old"), copy("engine-new"));
    let first = open(&old, stamp()).unwrap();
    let mut settings = Vec::new();
    Settings { gravity: 10.0, bottom: -4, top: 4, laws: true, breaks: true, threads: 2 }.write(&mut settings);
    let (moved, stayed) = (number(first, function::OPEN, &settings), number(first, function::OPEN, &settings));
    for world in [moved, stayed] {
        call(first, function::ORDERS, world, &scene()).unwrap();
        (0..15).for_each(|_| _ = tick(first, world));
    }

    let second = open(&new, stamp()).unwrap();
    assert_ne!(first, second);
    let snapshot = call(first, function::SAVE, moved, &[]).unwrap();
    call(first, function::SAVE, stayed, &[]).unwrap();
    let arrived = number(second, function::LOAD, &[&1u32.to_le_bytes()[..], &snapshot].concat());
    let after: Vec<_> = (0..40).map(|_| tick(second, arrived)).collect();
    let want: Vec<_> = (0..40).map(|_| tick(first, stayed)).collect();
    assert!(after == want, "после переезда мир пошёл иначе");

    close(first);
    assert_eq!(call(first, function::ABOUT, 0, &[]), Err(-1));
    #[cfg(windows)]
    std::fs::remove_file(&old).expect("библиотека ещё занята");
    // место закрытого движка свободно, а соседний работает дальше
    let third = open(&new, stamp()).unwrap();
    assert_eq!(third, first);
    tick(second, arrived);
    close(second);
    close(third);
    close(third);
    close(77);
}

/// Не тот файл или не та сборка — понятный отказ, а не падение.
#[test]
fn a_wrong_library_is_refused() {
    let engine = copy("engine-other");
    let why = open(&engine, stamp() ^ 1).unwrap_err();
    assert!(why.contains("другой протокол") && why.contains(&format!("{:016x}", stamp())), "{why}");

    let why = open(Path::new("нет такого файла"), stamp()).unwrap_err();
    assert!(why.starts_with("нет такого файла: "), "{why}");

    let text = Path::new(env!("CARGO_TARGET_TMPDIR")).join("text.dll");
    std::fs::write(&text, "это не библиотека").unwrap();
    assert!(open(&text, stamp()).is_err());

    #[cfg(windows)]
    {
        let why = open(Path::new("kernel32.dll"), stamp()).unwrap_err();
        assert!(why.contains("не движок"), "{why}");
        // отказ не оставил библиотеку открытой
        std::fs::remove_file(&engine).expect("библиотека ещё занята");
    }
}
