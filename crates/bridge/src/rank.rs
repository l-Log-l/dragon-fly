//! Важность потоков.
//!
//! Игра ставит потоку сервера важность выше обычной, а рождение мира и моды работают с обычной. В конце тика сервер ждёт физику, а она —
//! каждого своего помощника: сними система одного из них посреди работы ради чужого дела, встанут все. Поэтому важность у наших потоков та
//! же, что у того, кто открыл мир, — не выше его и не ниже. В Linux новый поток наследует её сам.

use world::Greeting;

/// Новым потокам — важность того, кто зовёт.
pub fn like_mine() -> Greeting {
    Greeting { act: take, with: mine() }
}

#[cfg(windows)]
#[allow(unsafe_code)]
mod system {
    #[link(name = "kernel32")]
    unsafe extern "system" {
        // номер своего потока — постоянное число, закрывать его не надо
        pub safe fn GetCurrentThread() -> isize;
        pub safe fn GetThreadPriority(thread: isize) -> i32;
        pub safe fn SetThreadPriority(thread: isize, priority: i32) -> i32;
    }
}

/// Важность этого потока: 0 — обычная, 1 — у потока сервера.
#[cfg(windows)]
pub fn mine() -> i32 {
    // не ответила система — пусть будет обычная
    Some(system::GetThreadPriority(system::GetCurrentThread())).filter(|rank| *rank != i32::MAX).unwrap_or(0)
}

/// Просит для этого потока такую важность. Откажет система — он поработает и с прежней.
#[cfg(windows)]
pub fn take(rank: i32) {
    system::SetThreadPriority(system::GetCurrentThread(), rank);
}

#[cfg(not(windows))]
pub fn mine() -> i32 {
    0
}

#[cfg(not(windows))]
pub fn take(_: i32) {}

#[cfg(all(test, windows))]
mod tests {
    use super::*;
    use std::thread::spawn;

    /// Кого зовёт поток сервера, тот важен, как он сам, а остальные — как обычно.
    #[test]
    fn hands_are_as_important_as_the_caller() {
        let hands = spawn(|| {
            take(1);
            let greeting = like_mine();
            let greeted = spawn(move || {
                greeting.greet();
                mine()
            });
            (mine(), greeted.join().unwrap(), spawn(mine).join().unwrap())
        });
        assert_eq!(hands.join().unwrap(), (1, 1, 0));
    }
}
