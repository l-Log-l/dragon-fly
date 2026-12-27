//! «Чёрный ящик»: снимок мира и всё, что ему велели после. Повтор обязан сойтись бит в бит.
//!
//! Запись идёт кусками, каждый начинается со снимка. Хранятся два последних куска, поэтому последние секунды есть всегда, а
//! память не растёт.

use crate::protocol::{Order, stamp};
use crate::space::Space;
use crate::wire::{Broken, Reader, Wire};
use std::mem::take;
use std::time::{Duration, Instant};
use world::{Cut, Limit};

const HEAD: &[u8; 8] = b"DFREC\0\0\x02";
const SNAPSHOT: u8 = 1;
const ORDERS: u8 = 2;
/// Шаг: сколько секунд и отпечаток мира после него; если шёл по часам — ещё и где кого остановили.
const STEP: u8 = 3;
/// Снимок по просьбе игры: он чуть меняет мир, поэтому повтор должен сделать его там же.
const SAVED: u8 = 4;
/// Вопрос, на который мир отвечает, что-то в себе пересчитав.
const ASKED: u8 = 5;

pub struct Recorder {
    /// Через сколько тиков начинать новый кусок.
    every: u32,
    steps: u32,
    before: Vec<u8>,
    now: Vec<u8>,
}

fn part(to: &mut Vec<u8>, kind: u8, data: &[&[u8]]) {
    to.push(kind);
    let size: usize = data.iter().map(|d| d.len()).sum();
    to.extend_from_slice(&(size as u32).to_le_bytes());
    data.iter().for_each(|d| to.extend_from_slice(d));
}

impl Recorder {
    pub fn new(every: u32, snapshot: &[u8]) -> Recorder {
        let mut recorder = Recorder { every: every.max(1), steps: 0, before: Vec::new(), now: Vec::new() };
        part(&mut recorder.now, SNAPSHOT, &[snapshot]);
        recorder
    }

    pub fn orders(&mut self, orders: &[u8]) {
        if !orders.is_empty() {
            part(&mut self.now, ORDERS, &[orders]);
        }
    }

    pub fn saved(&mut self) {
        part(&mut self.now, SAVED, &[]);
    }

    pub fn asked(&mut self, question: &[u8]) {
        part(&mut self.now, ASKED, &[question]);
    }

    /// Записывает шаг; `cuts` — если он шёл по часам. `true` — пора начинать новый кусок: см. [`Recorder::turn`].
    pub fn step(&mut self, time: f32, print: u64, cuts: Option<&[Cut]>) -> bool {
        let mut data = Vec::new();
        time.write(&mut data);
        print.write(&mut data);
        cuts.is_some().write(&mut data);
        for cut in cuts.unwrap_or_default() {
            cut.group.write(&mut data);
            cut.substeps.write(&mut data);
            cut.round.write(&mut data);
        }
        part(&mut self.now, STEP, &[&data]);
        self.steps += 1;
        self.steps >= self.every
    }

    pub fn turn(&mut self, snapshot: &[u8]) {
        self.steps = 0;
        self.before = take(&mut self.now);
        part(&mut self.now, SNAPSHOT, &[snapshot]);
    }

    /// Готовый файл.
    pub fn file(&self) -> Vec<u8> {
        [&HEAD[..], &stamp().to_le_bytes(), &self.before, &self.now].concat()
    }
}

/// Чем кончился повтор.
#[derive(Debug, PartialEq, Eq, Default)]
pub struct Played {
    pub steps: u32,
    /// Шаг, после которого мир разошёлся с записью.
    pub parted: Option<u32>,
}

/// Сколько времени ушло на шаг при повторе.
#[derive(Clone, Copy, Debug, Default)]
pub struct Spent {
    /// На приказы и вопросы перед ним.
    pub orders: Duration,
    pub step: Duration,
}

/// Куски записи по порядку: что это и содержимое.
struct Pieces<'a>(&'a [u8]);

impl<'a> Pieces<'a> {
    fn new(file: &'a [u8]) -> Result<Pieces<'a>, String> {
        let rest = file.strip_prefix(HEAD).ok_or("это не запись движка")?;
        let (print, tail) = rest.split_at_checked(8).ok_or("запись обрывается в самом начале")?;
        if print != stamp().to_le_bytes() {
            return Err("запись сделана движком с другим протоколом".into());
        }
        Ok(Pieces(tail))
    }

    fn next(&mut self) -> Result<Option<(u8, &'a [u8])>, String> {
        if self.0.is_empty() {
            return Ok(None);
        }
        let (head, tail) = self.0.split_at_checked(5).ok_or("запись обрывается посреди заголовка")?;
        let size = u32::from_le_bytes([head[1], head[2], head[3], head[4]]) as usize;
        let (data, tail) = tail.split_at_checked(size).ok_or("запись обрывается посреди куска")?;
        self.0 = tail;
        Ok(Some((head[0], data)))
    }
}

/// Записанный шаг: секунды, отпечаток мира после него и предел, с которым он повторится.
fn step(data: &[u8]) -> Result<(f32, u64, Limit), Broken> {
    let mut from = Reader::new(data);
    let (time, print, clocked) = (f32::read(&mut from)?, u64::read(&mut from)?, bool::read(&mut from)?);
    let mut cuts = Vec::new();
    while !from.is_empty() {
        cuts.push(Cut { group: u64::read(&mut from)?, substeps: u32::read(&mut from)?, round: u32::read(&mut from)? });
    }
    Ok((time, print, if clocked { Limit::Replay(cuts) } else { Limit::Count }))
}

/// Приказы записи: перед каким шагом и какой. Что не читается, пропускается.
pub fn orders(file: &[u8], mut each: impl FnMut(u32, Order)) -> Result<(), String> {
    let (mut pieces, mut step) = (Pieces::new(file)?, 1);
    while let Some((kind, data)) = pieces.next()? {
        match kind {
            STEP => step += 1,
            ORDERS => {
                let mut from = Reader::new(data);
                while let Ok((code, body)) = from.message() {
                    if let Ok(order) = Order::read(code, body) {
                        each(step, order);
                    }
                }
            }
            _ => {}
        }
    }
    Ok(())
}

/// Повторяет запись. `watch` видит мир после каждого шага: номер шага и сколько он шёл.
pub fn play(file: &[u8], threads: usize, mut watch: impl FnMut(&mut Space, u32, Spent)) -> Result<Played, String> {
    let mut pieces = Pieces::new(file)?;
    let mut space: Option<Space> = None;
    let mut played = Played::default();
    let mut spent = Spent::default();
    while let Some((kind, data)) = pieces.next()? {
        let start = Instant::now();
        match (kind, &mut space) {
            (SNAPSHOT, None) => space = Some(Space::load(data, threads).map_err(|e| format!("снимок в начале записи не читается: {e:?}"))?),
            // следующий снимок должен совпасть с тем, до чего дошёл повтор
            (SNAPSHOT, Some(space)) => {
                if space.save() != data {
                    played.parted.get_or_insert(played.steps);
                }
            }
            (ORDERS, Some(space)) => {
                space.obey(data);
            }
            (SAVED, Some(space)) => drop(space.save()),
            (ASKED, Some(space)) => space.ask(data, &mut Vec::new()).map_err(|_| "вопрос в записи не читается")?,
            (STEP, Some(space)) => {
                let (time, print, limit) = step(data).map_err(|_| "шаг в записи не читается")?;
                space.step(time, limit);
                spent.step = start.elapsed();
                played.steps += 1;
                if space.print() != print {
                    played.parted.get_or_insert(played.steps);
                }
                watch(space, played.steps, take(&mut spent));
            }
            _ => return Err("в записи неизвестный кусок".into()),
        }
        if matches!(kind, ORDERS | ASKED) {
            spent.orders += start.elapsed();
        }
    }
    Ok(played)
}
