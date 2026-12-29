//! Протокол: описание, чтение на Rust и любые байты.
//!
//! Сообщения здесь пишутся по описанию (`ORDERS`, `QUESTIONS`, `RECORDS`), как это делают классы Java, а не функцией `write`.

#![allow(unsafe_code)]

use dragonfly_engine::java;
use dragonfly_engine::protocol::*;
use dragonfly_engine::wire::{Reader, Wire};
use kernel::check::{in_parallel, Random};
use kernel::rot::Quat;
use std::alloc::{GlobalAlloc, Layout, System};
use std::cell::Cell;
use std::collections::BTreeSet;

/// Считает, сколько памяти просит этот поток.
struct Counting;

thread_local! {
    static ASKED: Cell<usize> = const { Cell::new(0) };
}

unsafe impl GlobalAlloc for Counting {
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        let _ = ASKED.try_with(|a| a.set(a.get() + layout.size()));
        System.alloc(layout)
    }

    unsafe fn dealloc(&self, at: *mut u8, layout: Layout) {
        System.dealloc(at, layout)
    }
}

#[global_allocator]
static COUNTING: Counting = Counting;

fn below(r: &mut Random, n: usize) -> usize {
    (r.next() % n as u64) as usize
}

/// Правильное значение вида `kind`.
fn fill(r: &mut Random, kind: &str, out: &mut Vec<u8>) {
    let list = |r: &mut Random, out: &mut Vec<u8>, count: usize, each: &mut dyn FnMut(&mut Random, &mut Vec<u8>)| {
        out.extend((count as u32).to_le_bytes());
        (0..count).for_each(|_| each(r, out));
    };
    let cells = |r: &mut Random| (0..below(r, 5)).map(|_| below(r, 4096) as u16).collect::<BTreeSet<u16>>();
    match kind {
        "byte" => out.push(r.next() as u8),
        "boolean" => out.push(r.next() as u8 & 1),
        "short" => out.extend((r.next() as i16).to_le_bytes()),
        "int" => out.extend((r.next() as i32).to_le_bytes()),
        "long" => out.extend((r.next() as i64).to_le_bytes()),
        "float" => out.extend((r.signed() as f32 * 1000.0).to_le_bytes()),
        "cell" => (0..3).for_each(|_| fill(r, "int", out)),
        "vector" => (0..3).for_each(|_| fill(r, "float", out)),
        // внутри мира: дальше точек не бывает
        "point" => (0..3).for_each(|_| out.extend((r.next() as i64 >> 7).to_le_bytes())),
        "turn" => {
            let mut part = || r.next() as i32 as i64 >> 3;
            let q = Quat::normalized([part(), part(), part(), 1 << 29]);
            [q.x, q.y, q.z, q.w].iter().for_each(|c| out.extend(c.to_le_bytes()));
        }
        "pose" => {
            fill(r, "point", out);
            fill(r, "turn", out);
        }
        "states" => {
            // 4 бита на запись, палитра, 256 слов — или секция из одного состояния
            if r.next() % 2 == 0 {
                out.push(0);
                list(r, out, 1, &mut |r, out| fill(r, "int", out));
                list(r, out, 0, &mut |_, _| ());
            } else {
                out.push(4);
                list(r, out, 16, &mut |r, out| fill(r, "int", out));
                list(r, out, 256, &mut |r, out| fill(r, "long", out));
            }
        }
        "boxes" => {
            let count = below(r, 4);
            list(r, out, count, &mut |r, out| (0..6).for_each(|_| fill(r, "short", out)));
        }
        "shapes" | "masses" => {
            let cells = cells(r);
            out.extend((cells.len() as u32).to_le_bytes());
            for cell in cells {
                out.extend(cell.to_le_bytes());
                fill(r, if kind == "shapes" { "boxes" } else { "float" }, out);
            }
        }
        "mask" => {
            let kind = below(r, 3) as u8;
            out.push(kind);
            (0..if kind == 2 { 256 } else { 0 }).for_each(|_| fill(r, "short", out));
        }
        "solids" => {
            let count = below(r, 5);
            list(r, out, count, &mut |r, out| (0..6).for_each(|_| fill(r, "float", out)));
        }
        "ids" => {
            let count = below(r, 5);
            list(r, out, count, &mut |r, out| fill(r, "long", out));
        }
        "curve" => {
            let count = below(r, 5);
            list(r, out, count, &mut |r, out| (0..2).for_each(|_| fill(r, "float", out)));
        }
        "bends" => {
            let count = below(r, 5);
            list(r, out, count, &mut |r, out| fill(r, "Bend", out));
        }
        record => {
            let note = RECORDS.iter().find(|n| n.name == record).unwrap_or_else(|| panic!("вид {record} никто не описал"));
            note.fields.iter().for_each(|(_, kind, _)| fill(r, kind, out));
        }
    }
}

fn message(r: &mut Random, note: &Note) -> Vec<u8> {
    let mut body = Vec::new();
    note.fields.iter().for_each(|(_, kind, _)| fill(r, kind, &mut body));
    let mut out = ((body.len() as u32) << 8 | note.code as u32).to_le_bytes().to_vec();
    out.extend(body);
    out
}

/// Каждое сообщение, написанное по описанию, читается и записывается обратно теми же байтами.
#[test]
fn every_message_survives_the_trip() {
    let mut r = Random::new(1);
    for _ in 0..200 {
        for note in ORDERS {
            let bytes = message(&mut r, note);
            let (code, body) = Reader::new(&bytes).message().unwrap();
            let order = Order::read(code, body).unwrap_or_else(|_| panic!("приказ {} не прочитан", note.name));
            let mut back = Vec::new();
            order.write(&mut back);
            assert!(back == bytes, "{}", note.name);
            assert_eq!(Order::name_of(code), note.name);
        }
        for note in QUESTIONS {
            let bytes = message(&mut r, note);
            let (code, body) = Reader::new(&bytes).message().unwrap();
            let question = Question::read(code, body).unwrap_or_else(|_| panic!("вопрос {} не прочитан", note.name));
            let mut back = Vec::new();
            question.write(&mut back);
            assert!(back == bytes, "{}", note.name);
        }
    }
}

macro_rules! trip {
    ($r:expr, $($name:ident)*) => {$({
        let mut bytes = Vec::new();
        fill($r, stringify!($name), &mut bytes);
        let mut from = Reader::new(&bytes);
        let record = $name::read(&mut from).unwrap();
        assert!(from.is_empty());
        let mut back = Vec::new();
        record.write(&mut back);
        assert!(back == bytes, stringify!($name));
    })*};
}

#[test]
fn every_record_survives_the_trip() {
    let mut r = Random::new(2);
    for _ in 0..500 {
        trip!(&mut r, Walker Spine Footing Tread Bump BodyView RoomView JointView Head Moved Filled Struck Smashed Cracked Loose Snapped Settings Tie Bend Pressed Strung Torn Worked);
    }
    assert_eq!(RECORDS.len(), 23, "новая запись — допиши её выше");
}

/// Любые байты дают либо сообщение, либо отказ: без паники и без памяти сверх присланного.
#[test]
fn any_bytes_are_safe_to_read() {
    in_parallel(16, |round| {
        let mut r = Random::new(100 + round as u64);
        for _ in 0..1500 {
            let notes = if r.next() % 4 == 0 { QUESTIONS } else { ORDERS };
            let note = &notes[below(&mut r, notes.len())];
            let mut bytes = message(&mut r, note);
            // испорченное сообщение страшнее случайного: оно почти правильное
            for _ in 0..below(&mut r, 5) {
                let at = below(&mut r, bytes.len());
                bytes[at] = [r.next() as u8, 0, 255, 127][below(&mut r, 4)];
            }
            if r.next() % 3 == 0 {
                bytes.truncate(below(&mut r, bytes.len()));
            }
            if r.next() % 5 == 0 {
                bytes = (0..below(&mut r, 300)).map(|_| r.next() as u8).collect();
            }
            let before = ASKED.with(Cell::get);
            let mut from = Reader::new(&bytes);
            while let Ok((code, body)) = from.message() {
                let _ = (Order::read(code, clone(&body)), Question::read(code, body));
            }
            let asked = ASKED.with(Cell::get) - before;
            assert!(asked <= 16 * bytes.len() + 64, "на {} байт входа попросили {asked} байт памяти", bytes.len());
        }
    });
}

fn clone<'a>(reader: &Reader<'a>) -> Reader<'a> {
    Reader::new(reader.rest())
}

/// Номера не повторяются, а каждый вид поля известен генератору Java.
#[test]
fn the_description_is_consistent() {
    for notes in [ORDERS, QUESTIONS] {
        assert_eq!(notes.iter().map(|n| n.code).collect::<BTreeSet<_>>().len(), notes.len());
        assert_eq!(notes.iter().map(|n| n.name).collect::<BTreeSet<_>>().len(), notes.len());
    }
    // в Java поля становятся именами параметров рядом с буфером `bytes`
    let taken = ["bytes", "begin", "size", "float", "int", "long", "short", "byte", "boolean", "double", "final", "static", "class", "new", "this"];
    for note in [ORDERS, QUESTIONS, RECORDS].into_iter().flatten() {
        let names: BTreeSet<_> = note.fields.iter().map(|f| f.0).collect();
        assert_eq!(names.len(), note.fields.len(), "{}: поля повторяются", note.name);
        assert!(!taken.iter().any(|t| names.contains(t)), "{}: имя поля занято в Java", note.name);
    }
    let files = java::files();
    assert_eq!(files.len(), RECORDS.len() + 3);
    for (name, text) in &files {
        assert_eq!(text.matches('{').count(), text.matches('}').count(), "{name}: скобки");
        assert!(text.contains(java::PACKAGE), "{name}");
    }
}

/// Классы в моде — те, что получаются из нынешнего описания.
#[test]
fn java_is_up_to_date() {
    let folder = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../mod/src/main/java").join(java::PACKAGE.replace('.', "/"));
    if !folder.exists() {
        return;
    }
    for (name, text) in java::files() {
        let there = std::fs::read_to_string(folder.join(&name)).unwrap_or_default();
        assert!(there == text, "{name} устарел: cargo run -p bridge --bin java");
    }
}
