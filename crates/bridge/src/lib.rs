//! Мост к Java.
//!
//! Наружу библиотека отдаёт одну таблицу ([`table::Table`]) с одной функцией. Её открывает маленький загрузчик (`crates/loader`), а
//! не сама Java: выгрузить библиотеку Java не умеет, а движок меняется на ходу.

pub mod engine;
pub mod java;
pub mod protocol;
pub mod rank;
pub mod record;
pub mod space;
pub mod table;
pub mod wire;

use engine::{Engine, FAILED};
use std::sync::{PoisonError, RwLock};
use table::{Table, ABI, MARK};

static ENGINE: RwLock<Option<Engine>> = RwLock::new(None);

#[allow(unsafe_code)]
unsafe extern "C" fn call(function: u32, world: u64, input: *const u8, input_size: usize, output: *mut u8, output_size: usize) -> i64 {
    // Загрузчик передаёт адреса прямых буферов Java, которые живут весь вызов; пустой буфер может прийти нулём.
    let input = if input_size == 0 || input.is_null() { &[][..] } else { unsafe { std::slice::from_raw_parts(input, input_size) } };
    let output = if output_size == 0 || output.is_null() { &mut [][..] } else { unsafe { std::slice::from_raw_parts_mut(output, output_size) } };
    match &*ENGINE.read().unwrap_or_else(PoisonError::into_inner) {
        Some(engine) => engine.call(function, world, input, output),
        None => FAILED,
    }
}

#[allow(unsafe_code)]
unsafe extern "C" fn close() {
    let engine = ENGINE.write().unwrap_or_else(PoisonError::into_inner).take();
    // ошибка при закрытии не должна уйти в Java
    let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| drop(engine)));
}

/// Открывает движок. Загрузчик ищет эту функцию по имени.
#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "C" fn dragonfly_engine() -> *mut Table {
    let table = std::panic::catch_unwind(|| {
        ENGINE.write().unwrap_or_else(PoisonError::into_inner).get_or_insert_with(Engine::new);
        Box::into_raw(Box::new(Table { mark: MARK, abi: ABI, protocol: protocol::stamp(), call, close }))
    });
    table.unwrap_or(std::ptr::null_mut())
}
