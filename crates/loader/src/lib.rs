//! Загрузчик движка — единственная библиотека, которую грузит сама Java (`dev.dragonfly.engine.Native`).
//!
//! Java не умеет выгружать библиотеки, а движок надо менять на ходу. Поэтому открывает и закрывает его этот загрузчик, а сам
//! он почти никогда не меняется. Открытых движков может быть несколько: пока новый не принял мир, старый работает.

#[path = "../../bridge/src/table.rs"]
mod table;

mod library;

use library::Library;
use std::ffi::c_void;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::{PoisonError, RwLock};
use table::{Table, ABI, MARK};

struct Opened {
    table: *const Table,
    /// Выгружается последним: таблица и всё, на что она указывает, живут внутри.
    _library: Library,
}

// Таблица только читается, а функции в ней рассчитаны на вызовы из любых потоков.
unsafe impl Send for Opened {}
unsafe impl Sync for Opened {}

impl Drop for Opened {
    fn drop(&mut self) {
        unsafe { ((*self.table).close)() }
    }
}

/// Движки по номерам. Пока идёт хоть один вызов, закрыть нельзя ни одного.
static ENGINES: RwLock<Vec<Option<Opened>>> = RwLock::new(Vec::new());

fn open(path: &str, protocol: u64) -> Result<i64, String> {
    let library = Library::open(path)?;
    let entry = library.find(b"dragonfly_engine\0").ok_or_else(|| format!("{path}: это не движок Dragon Fly"))?;
    let entry: extern "C" fn() -> *const Table = unsafe { std::mem::transmute(entry) };
    let table = entry();
    // до проверки метки ничего, кроме неё, не читаем
    if table.is_null() || unsafe { (*table).mark } != MARK {
        return Err(format!("{path}: движок не запустился"));
    }
    if unsafe { (*table).abi } != ABI {
        return Err(format!("{path}: движку нужен другой загрузчик (версия {}, а здесь {ABI})", unsafe { (*table).abi }));
    }
    let opened = Opened { table, _library: library };
    let theirs = unsafe { (*table).protocol };
    if theirs != protocol {
        return Err(format!("{path}: у движка другой протокол ({theirs:016x}, а у мода {protocol:016x}); нужны движок и мод одной сборки"));
    }
    let mut engines = ENGINES.write().unwrap_or_else(PoisonError::into_inner);
    let place = engines.iter().position(Option::is_none).unwrap_or(engines.len());
    if place == engines.len() {
        engines.push(None);
    }
    engines[place] = Some(opened);
    Ok(place as i64)
}

// То, что зовёт Java. Буферы — прямые, их адреса Java берёт один раз через `address`.

/// `JNIEnv`: указатель на таблицу функций.
type Env = *const *const *const c_void;
/// Место `GetDirectBufferAddress` в этой таблице; по спецификации JNI оно не меняется.
const GET_DIRECT_BUFFER_ADDRESS: usize = 230;

#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_dev_dragonfly_engine_Native_address(env: Env, _class: *const c_void, buffer: *const c_void) -> i64 {
    unsafe {
        let function: extern "system" fn(Env, *const c_void) -> *const c_void = std::mem::transmute(*(*env).add(GET_DIRECT_BUFFER_ADDRESS));
        function(env, buffer) as i64
    }
}

/// Номер движка, а если меньше нуля — `-1 - длина` текста ошибки, который лежит в `output`.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_dev_dragonfly_engine_Native_open(_env: Env, _class: *const c_void, path: i64, path_size: i32, protocol: i64, output: i64, output_size: i32) -> i64 {
    let path = unsafe { std::slice::from_raw_parts(path as *const u8, path_size.max(0) as usize) };
    let result = catch_unwind(AssertUnwindSafe(|| open(std::str::from_utf8(path).map_err(|e| e.to_string())?, protocol as u64)));
    result.unwrap_or_else(|_| Err("загрузчик не смог открыть движок".into())).unwrap_or_else(|why| {
        let mut size = why.len().min(output_size.max(0) as usize);
        while !why.is_char_boundary(size) {
            size -= 1;
        }
        unsafe { std::ptr::copy_nonoverlapping(why.as_ptr(), output as *mut u8, size) };
        -1 - size as i64
    })
}

#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_dev_dragonfly_engine_Native_call(
    _env: Env,
    _class: *const c_void,
    engine: i64,
    function: i32,
    world: i64,
    input: i64,
    input_size: i32,
    output: i64,
    output_size: i32,
) -> i64 {
    let engines = ENGINES.read().unwrap_or_else(PoisonError::into_inner);
    match engines.get(engine as usize) {
        Some(Some(opened)) => unsafe { ((*opened.table).call)(function as u32, world as u64, input as *const u8, input_size.max(0) as usize, output as *mut u8, output_size.max(0) as usize) },
        _ => -1,
    }
}

#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_dev_dragonfly_engine_Native_close(_env: Env, _class: *const c_void, engine: i64) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        let mut engines = ENGINES.write().unwrap_or_else(PoisonError::into_inner);
        if let Some(place) = engines.get_mut(engine as usize) {
            *place = None;
        }
    }));
}
