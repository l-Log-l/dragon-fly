//! Все миры движка за одной функцией [`Engine::call`].
//!
//! Шаг считается в фоне: `START` возвращается сразу, пока игра занята другим. Любой другой вызов к тому же миру ждёт, когда
//! шаг закончится, поэтому никто не увидит мир посреди расчёта.

use crate::protocol::{stamp, Settings};
use crate::rank;
use crate::space::Space;
use crate::wire::{Reader, Wire};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::{Arc, Condvar, Mutex, MutexGuard, PoisonError};
use std::thread::{Builder, JoinHandle};
use std::time::{Duration, Instant};
use world::slots::Slots;
use world::{Limit, LONGEST};

/// Что умеет [`Engine::call`]. Номера те же в `dev.dragonfly.engine.Engine`.
pub mod function {
    /// Ответ: текст о сборке.
    pub const ABOUT: u32 = 1;
    /// Ответ: что пошло не так в последнем неудачном вызове.
    pub const FAULT: u32 = 2;
    /// `Settings` → номер нового мира.
    pub const OPEN: u32 = 3;
    pub const CLOSE: u32 = 4;
    /// Приказы подряд → сколько из них пропущено. Почему — в отчёте о шаге, а где шагов нет — в ответе на `Troubles`.
    pub const ORDERS: u32 = 5;
    /// Начать шаг в фоне: сколько в нём секунд, `f32`, не больше одной, и сколько настоящих секунд он вправе идти, `f32`. Кто не уложится,
    /// проживёт только начало шага. 0 — предела по часам нет, есть только счёт операций: так на любой машине выходит одинаково.
    pub const START: u32 = 6;
    /// Дождаться шага. Ответ: отчёт.
    pub const FINISH: u32 = 7;
    pub const ASK: u32 = 8;
    /// Ответ: снимок мира.
    pub const SAVE: u32 = 9;
    /// Число потоков (`u32`) и снимок → номер мира.
    pub const LOAD: u32 = 10;
    /// Ответ, который не поместился в прошлый раз.
    pub const REST: u32 = 11;
    /// Вести запись, кусками по столько тиков (`u32`); 0 — перестать.
    pub const RECORD: u32 = 12;
    /// Ответ: запись последних секунд.
    pub const RECORDING: u32 = 13;
}

/// Вызов не удался; почему — спросить `FAULT`.
pub const FAILED: i64 = -1;
/// Ответ не поместился: нужно на столько байт больше нуля, чем `-2 - ответ`. Сам он ждёт в `REST`.
pub const SHORT: i64 = -2;

/// Последняя паника: её текст и место.
static PANIC: Mutex<String> = Mutex::new(String::new());

fn lock<T>(of: &Mutex<T>) -> MutexGuard<'_, T> {
    of.lock().unwrap_or_else(PoisonError::into_inner)
}

/// Забирает текст паники.
fn panic_text() -> String {
    let text = std::mem::take(&mut *lock(&PANIC));
    if text.is_empty() {
        "паника без текста".into()
    } else {
        text
    }
}

struct State {
    space: Space,
    /// Шаг заказан, но ещё не посчитан: его секунды и когда ему пора закончиться.
    due: Option<(f32, Limit)>,
    /// Шаг оборвался: в мире могло не остаться тел. Игра должна собрать его заново.
    lost: Option<String>,
    closed: bool,
    rest: Vec<u8>,
}

struct Seat {
    state: Mutex<State>,
    bell: Condvar,
}

impl Seat {
    /// Мир, когда он свободен.
    fn ready(&self) -> MutexGuard<'_, State> {
        let mut state = lock(&self.state);
        while state.due.is_some() {
            state = self.bell.wait(state).unwrap_or_else(PoisonError::into_inner);
        }
        state
    }

    /// Считает шаги, пока мир не закроют.
    fn run(&self) {
        let mut state = lock(&self.state);
        loop {
            if state.closed {
                return;
            }
            let Some((time, limit)) = state.due.clone() else {
                state = self.bell.wait(state).unwrap_or_else(PoisonError::into_inner);
                continue;
            };
            if state.lost.is_none() {
                let space = &mut state.space;
                if catch_unwind(AssertUnwindSafe(|| space.step(time, limit))).is_err() {
                    state.lost = Some(panic_text());
                } else if state.space.world().stats().failed > 0 {
                    let text = format!("расчёт группы тел оборвался, они усыплены: {}", panic_text());
                    state.space.trouble(text);
                }
            }
            state.due = None;
            self.bell.notify_all();
        }
    }
}

type Tenant = (Arc<Seat>, JoinHandle<()>);

pub struct Engine {
    seats: Mutex<Slots<Tenant>>,
    fault: Mutex<String>,
}

impl Default for Engine {
    fn default() -> Self {
        Engine::new()
    }
}

impl Engine {
    pub fn new() -> Engine {
        let before = std::panic::take_hook();
        std::panic::set_hook(Box::new(move |info| {
            let place = info.location().map_or(String::new(), |l| format!(" ({}:{})", l.file(), l.line()));
            let text = info.payload().downcast_ref::<&str>().map(|s| s.to_string()).or_else(|| info.payload().downcast_ref::<String>().cloned());
            *lock(&PANIC) = format!("{}{place}", text.unwrap_or_else(|| "паника".into()));
            before(info);
        }));
        Engine { seats: Mutex::new(Slots::default()), fault: Mutex::new(String::new()) }
    }

    /// Единственный вход. Ноль и больше — успех: сколько байт ответа записано, номер мира или число пропущенных приказов. Меньше нуля — [`FAILED`] или
    /// [`SHORT`].
    pub fn call(&self, function: u32, world: u64, input: &[u8], output: &mut [u8]) -> i64 {
        let result = catch_unwind(AssertUnwindSafe(|| self.serve(function, world, input, output))).unwrap_or_else(|_| Err(panic_text()));
        result.unwrap_or_else(|why| {
            *lock(&self.fault) = why;
            FAILED
        })
    }

    fn seat(&self, world: u64) -> Result<Arc<Seat>, String> {
        lock(&self.seats).get(world).map(|t| t.0.clone()).ok_or_else(|| format!("мира {world:#x} нет"))
    }

    fn admit(&self, space: Space) -> Result<i64, String> {
        let seat = Arc::new(Seat { state: Mutex::new(State { space, due: None, lost: None, closed: false, rest: Vec::new() }), bell: Condvar::new() });
        let own = seat.clone();
        let greeting = rank::like_mine();
        let work = move || {
            greeting.greet();
            own.run();
        };
        let runner = Builder::new().name("dragonfly-step".into()).spawn(work).map_err(|e| format!("система не дала поток: {e}"))?;
        Ok(lock(&self.seats).insert((seat, runner)) as i64)
    }

    fn serve(&self, function: u32, world: u64, input: &[u8], output: &mut [u8]) -> Result<i64, String> {
        let mut from = Reader::new(input);
        let odd = |_| "вход вызова не читается".to_string();
        match function {
            function::ABOUT => return Ok(fit(about().into_bytes(), output, &mut Vec::new())),
            function::FAULT => return Ok(fit(lock(&self.fault).clone().into_bytes(), output, &mut Vec::new())),
            function::OPEN => return self.admit(Space::new(&Settings::read(&mut from).map_err(odd)?)),
            function::LOAD => {
                let threads = u32::read(&mut from).map_err(odd)?;
                return self.admit(Space::load(&input[4..], threads as usize).map_err(|e| format!("снимок не подходит этой сборке: {e:?}"))?);
            }
            function::CLOSE => {
                let (seat, runner) = lock(&self.seats).remove(world).ok_or("такого мира нет")?;
                close(seat, runner);
                return Ok(0);
            }
            _ => {}
        }
        let seat = self.seat(world)?;
        let mut state = seat.ready();
        if function == function::REST {
            let rest = std::mem::take(&mut state.rest);
            return Ok(fit(rest, output, &mut state.rest));
        }
        if let Some(why) = &state.lost {
            return Err(format!("мир потерян, его надо собрать заново: {why}"));
        }
        let mut answer = Vec::new();
        match function {
            function::ORDERS => return Ok(state.space.obey(input) as i64),
            // удары и поломки прошлого шага потерялись бы вместе с его отчётом
            function::START | function::SAVE if state.space.fresh() => return Err("сначала надо забрать отчёт прошлого шага".into()),
            function::FINISH if !state.space.fresh() => return Err("нового шага не было".into()),
            function::START => {
                let (time, span) = (f32::read(&mut from).map_err(odd)?, f32::read(&mut from).map_err(odd)?);
                if !(time > 0.0 && time <= LONGEST) {
                    return Err(format!("шаг длиной {time} с: нужно больше нуля и не больше {LONGEST}"));
                }
                if !(0.0..=LONGEST).contains(&span) {
                    return Err(format!("шагу дали {span} с: нужно не меньше нуля и не больше {LONGEST}"));
                }
                let limit = if span > 0.0 { Limit::Clock(Instant::now() + Duration::from_secs_f32(span)) } else { Limit::Count };
                state.due = Some((time, limit));
                seat.bell.notify_all();
            }
            function::FINISH => state.space.report(&mut answer),
            function::ASK => state.space.ask(input, &mut answer).map_err(odd)?,
            function::SAVE => answer = state.space.save(),
            function::RECORD => state.space.record(u32::read(&mut from).map_err(odd)?),
            function::RECORDING => answer = state.space.recording().ok_or("запись не ведётся")?,
            _ => return Err(format!("функции {function} нет")),
        }
        Ok(fit(answer, output, &mut state.rest))
    }
}

/// Кладёт ответ в буфер Java, а если тот мал — откладывает и говорит, сколько нужно.
fn fit(answer: Vec<u8>, output: &mut [u8], rest: &mut Vec<u8>) -> i64 {
    let size = answer.len();
    if size <= output.len() {
        output[..size].copy_from_slice(&answer);
        size as i64
    } else {
        *rest = answer;
        SHORT - size as i64
    }
}

fn close(seat: Arc<Seat>, runner: JoinHandle<()>) {
    seat.ready().closed = true;
    seat.bell.notify_all();
    let _ = runner.join();
}

impl Drop for Engine {
    fn drop(&mut self) {
        let seats = std::mem::take(&mut *lock(&self.seats));
        for (_, tenant) in seats.items_owned() {
            close(tenant.0, tenant.1);
        }
        // обработчик паники лежит в этой же библиотеке: после выгрузки вызывать его нельзя
        if !std::thread::panicking() {
            drop(std::panic::take_hook());
        }
    }
}

pub fn about() -> String {
    format!("{} {} (протокол {:016x})", env!("CARGO_PKG_VERSION"), if cfg!(debug_assertions) { "отладочный" } else { "быстрый" }, stamp())
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Паника посреди шага губит только свой мир: игра узнаёт причину, остальные миры живут, движок закрывается.
    #[test]
    fn a_panic_in_a_step_costs_one_world() {
        let engine = Engine::new();
        let mut settings = Vec::new();
        Settings { gravity: 10.0, bottom: 0, top: 1, laws: false, breaks: true, threads: 1 }.write(&mut settings);
        let open = || engine.call(function::OPEN, 0, &settings, &mut []) as u64;
        let (doomed, other) = (open(), open());
        engine.seat(doomed).unwrap().ready().space.bomb = true;
        let step = |world| engine.call(function::START, world, &[0.05f32.to_le_bytes(), [0; 4]].concat(), &mut []);
        assert_eq!((step(doomed), step(other)), (0, 0));

        let mut out = [0; 1000];
        assert_eq!(engine.call(function::FINISH, doomed, &[], &mut out), FAILED);
        let size = engine.call(function::FAULT, 0, &[], &mut out) as usize;
        let why = std::str::from_utf8(&out[..size]).unwrap();
        assert!(why.contains("мир потерян") && why.contains("шаг оборвался") && why.contains("space.rs"), "{why}");

        assert_eq!((step(doomed), engine.call(function::SAVE, doomed, &[], &mut out)), (FAILED, FAILED));
        assert!(engine.call(function::FINISH, other, &[], &mut out) > 0 && step(other) == 0);
        assert_eq!((engine.call(function::CLOSE, doomed, &[], &mut []), engine.call(function::CLOSE, doomed, &[], &mut [])), (0, FAILED));
    }
}
