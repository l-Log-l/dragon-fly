//! То, что движок показывает загрузчику. Файл общий: его включают обе библиотеки.

/// Смысл полей [`Table`]. Меняется только вместе с загрузчиком.
pub const ABI: u32 = 1;
pub const MARK: [u8; 8] = *b"DFENGINE";

#[repr(C)]
pub struct Table {
    pub mark: [u8; 8],
    pub abi: u32,
    /// Отпечаток протокола: у Java должен быть такой же.
    pub protocol: u64,
    /// Функция, мир, вход и его длина, выход и его вместимость.
    pub call: unsafe extern "C" fn(u32, u64, *const u8, usize, *mut u8, usize) -> i64,
    /// Закрыть все миры и остановить все потоки: после этого библиотеку можно выгружать.
    pub close: unsafe extern "C" fn(),
}
