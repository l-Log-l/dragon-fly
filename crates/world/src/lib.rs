//! Мир одного измерения: тела из блоков, рельеф и всё, что между ними.
//!
//! За тик ([`World::step`]):
//!
//! 1. Тела, которые за тик могут встретиться, собираются в группу. Группа считается сама по себе, в своём числе подшагов:
//!    быстрый снаряд не заставляет дробить шаг стоящему рядом кораблю.
//! 2. В подшаге ([`group`]) ищутся касания, решаются скорости для сдвига (с исправлением углублений и расхождений шарниров),
//!    тела сдвигаются, и скорости решаются ещё раз уже без исправлений: иначе оно разгоняло бы тела.
//! 3. Кто замер, засыпает и не стоит почти ничего, даже если рядом ещё движутся ([`rest`]).
//!
//! Удар может сломать блок посреди подшага ([`smash`]): тогда подшаг считается заново, уже с дырой. А под непосильным весом опора проседает.
//!
//! Мир читает те же секции, что и игра. Секция, которой ещё нет, — не пустота: тело у её края ждёт.

pub mod body;
pub mod cord;
pub mod device;
pub mod helm;
pub mod flood;
pub mod group;
pub mod joint;
pub mod math;
pub mod medium;
pub mod save;
pub mod slots;
pub mod smash;
pub mod walk;
pub mod watch;
mod case;
mod crush;
mod footing;
mod gather;
mod girth;
mod heap;
mod plow;
mod pool;
mod rest;
mod route;
mod rubble;
mod sag;
mod sift;
mod skin;
mod spin;
mod taut;
mod world;

pub use group::{Cut, Limit};
pub use pool::Greeting;
pub use taut::{Bend, Rib};
pub use world::{Settings, Stats, World, LONGEST};
