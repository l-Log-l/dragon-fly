//! Целочисленное ядро физики Dragon Fly.
//!
//! Здесь всё, что должно быть точным: где какой блок, где чей угол, что чего касается. Дробных чисел в ядре нет,
//! поэтому результат одинаков на любом процессоре и в любой точке мира. Силы и скорости (`f32`) живут в решателе.
//!
//! Файлы держатся подмножества языка, которое понимает Rattle: циклы, массивы, целые числа. Без `unsafe`, макросов
//! и команд процессора. Строки `//@` — контракты: файлы, где они есть, доказаны для любых входов (`docs/contracts.md`).

pub mod contact;
pub mod features;
pub mod fixed;
pub mod fluid;
mod guess;
pub mod hull;
pub mod masks;
pub mod mass;
pub mod packed;
pub mod pieces;
pub mod rot;
pub mod section;
pub mod shape;
pub mod sums;
pub mod support;
pub mod tally;
pub mod volume;

#[doc(hidden)]
pub mod check;
