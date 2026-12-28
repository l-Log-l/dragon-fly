//! Сито пары: когда его собирать, с каким запасом и что помнить рядом с ним, см. [`kernel::contact::Sieve`].
//!
//! Ответ от этого не зависит: сито говорит то же, что и полный поиск, до бита. Зависит только, сколько на поиск уйдёт. Большой запас служит
//! дольше, но и лишнего в сите больше; у быстрых пар его хватило бы на один-два подшага, и им дешевле искать заново.
//!
//! Тела не проверяют, годно ли сито, в каждом подшаге: достаточно, что вместе они прошли меньше, чем оставалось до края запаса.

use crate::group::{Member, STRIDE};
use crate::math::{blocks3, fine, unit};
use kernel::contact::{find, Bin, Known, Limits, Relative, Scratch, Sieve, Touch, MOST_SPARE};
use kernel::fixed::{add, from_block, sub};
use kernel::rot::{Frame, ROT_ONE};
use kernel::section::Blocks;
use kernel::volume::Volume;
use solver::small::{add3, cross, length, sub3};

/// Сколько подшагов сито должно прослужить.
const STEPS: f32 = 16.0;
/// Запас, меньше которого экономить не на чем, блоков.
const LEAST: f32 = 1.0 / 16.0;
/// Если запаса не хватит и на столько подшагов, сито не собирают.
const WORTH: f32 = 4.0;

/// Не ближе этого, блоков, лежат друг от друга тела, у которых касаний точно не найдётся: [`Limits::margin`] и немного сверху.
pub(crate) const AIR: f32 = 0.3;
/// Всё, чем первое тело способно коснуться второго, пока сито годно, лежит не дальше этого от второго, блоков.
pub(crate) const AROUND: f32 = 3.0;

/// Одно из двух тел пары: блоки, поза и скорость. У рельефа тела нет.
#[derive(Clone, Copy)]
pub(crate) struct End<'a> {
    pub volume: &'a Volume,
    pub frame: &'a Frame,
    pub member: Option<&'a Member>,
}

/// Место для поиска касаний одной пары.
#[derive(Default)]
pub(crate) struct Tray {
    pub scratch: Scratch,
    pub touches: Vec<Touch>,
    bin: Bin,
}

/// Чем двое способны коснуться и из чего там блоки.
#[derive(Default)]
pub(crate) struct Sift {
    sieve: Sieve,
    /// Блоки, которые касались, и номера их материалов.
    stuff: Vec<([[i32; 3]; 2], [u16; 2])>,
}

impl Sift {
    /// Сколько ещё могут пройти тела, пока сито годно; `None` — уже не годно. `now` — первое тело в осях второго.
    fn left(&mut self, a: &Volume, b: &Volume, now: &Frame, blocks: &Blocks) -> Option<f32> {
        if !self.sieve.fits(a, b, blocks) {
            return None;
        }
        let [path, turn] = self.sieve.moved(&from(now, self.sieve.anchor()))?;
        let [spare, most] = self.sieve.room();
        Some((crate::math::blocks(spare) - (path as f32).sqrt() / (1u32 << 24) as f32).min(unit(most as i32) - (turn as f32).sqrt() / (1u32 << 22) as f32))
    }

    /// Касаться телам нечем.
    pub fn is_empty(&self) -> bool {
        self.sieve.is_empty()
    }

    /// Номера материалов у блоков `i`-го касания: обычно они те же, что в прошлый раз.
    pub fn stuff(&mut self, i: usize, blocks: [[i32; 3]; 2], find: impl FnOnce() -> [u16; 2]) -> [u16; 2] {
        if let Some((_, stuff)) = self.stuff.get(i).filter(|(known, _)| *known == blocks).or_else(|| self.stuff.iter().find(|(known, _)| *known == blocks)) {
            return *stuff;
        }
        let stuff = find();
        self.stuff.push((blocks, stuff));
        stuff
    }
}

/// Поза со счётом от этого блока второго тела.
fn from(now: &Frame, anchor: [i32; 3]) -> Frame {
    Frame { at: sub(now.at, anchor.map(from_block)), axes: now.axes }
}

/// Быстрее этого никакая точка первого тела относительно второго не движется, блоков/с.
fn pace(a: &Member, b: Option<&Member>) -> f32 {
    let (velocity, spin) = a.own_speed();
    let (drift, turn) = b.map_or(([0.0; 3], [0.0; 3]), |b| {
        let (velocity, spin) = b.own_speed();
        (add3(&velocity, &cross(&spin, &blocks3(sub(a.body.at, b.body.at)))), spin)
    });
    length(&sub3(&velocity, &drift)) + length(&sub3(&spin, &turn)) * a.body.reach
}

/// Касания пары по её ситу — в `tray.touches`; если надо, сито собирается заново. Отвечает, от какого блока второго тела ведётся счёт;
/// `None` — спросить надо полный поиск. `gone` — сколько тела вместе прошли с начала тика, `holds` — сколько им можно, пока сито годно,
/// `time` — сколько длится подшаг.
#[allow(clippy::too_many_arguments)]
pub(crate) fn sift(slot: &mut Option<Box<Sift>>, holds: &mut f32, a: End, b: End, gone: f32, blocks: &Blocks, limits: &Limits, time: f32, tray: &mut Tray) -> Option<[i32; 3]> {
    // рельеф стоит в нуле мира: в его осях поза тела — она сама
    let now = if b.member.is_some() { a.frame.seen_from(b.frame) } else { *a.frame };
    if gone >= *holds {
        let left = slot.as_mut().and_then(|sift| sift.left(a.volume, b.volume, &now, blocks));
        *holds = left.map_or(0.0, |left| gone + left - 1e-5);
    }
    if gone >= *holds {
        let step = a.member.map_or(0.0, |a| pace(a, b.member)) * time;
        if step * WORTH > STRIDE {
            return None;
        }
        let size = (step * STEPS).clamp(LEAST, STRIDE);
        let spare = fine(size).min(MOST_SPARE);
        let turn = (spare as i128 * ROT_ONE as i128 >> 32) as i64;
        let sift = slot.get_or_insert_default();
        sift.sieve.gather(a.volume, b.volume, &Relative::still(a.frame, b.frame), blocks, limits, spare, turn, &mut tray.bin);
        *holds = gone + size - 1e-5;
        sift.stuff.clear();
    }
    let sieve = &slot.as_ref()?.sieve;
    if sieve.is_empty() {
        tray.touches.clear();
        return Some(sieve.anchor());
    }
    sieve.count(a.volume, b.volume, &from(&now, sieve.anchor()), blocks, limits, &mut tray.bin, &mut tray.touches).then(|| sieve.anchor())
}

/// Тот ли это ответ, что даёт полный поиск. `touches` считаны от блока `anchor`.
#[allow(clippy::too_many_arguments)]
pub(crate) fn agrees(touches: &[Touch], anchor: [i32; 3], a: &Volume, b: &Volume, place: &Relative, blocks: &Blocks, limits: &Limits, known: &[Known]) -> bool {
    let mut full = Vec::new();
    find(a, b, place, blocks, limits, known, &mut Scratch::default(), &mut full);
    let shift = sub(place.anchor.map(from_block), anchor.map(from_block));
    full.iter_mut().for_each(|touch| touch.point = add(touch.point, shift));
    full == touches
}
