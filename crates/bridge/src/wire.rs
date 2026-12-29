//! Как числа и структуры лежат в сообщениях: подряд, младшим байтом вперёд, без выравнивания.
//!
//! Читающий не верит ничему. Любые байты дают либо верное значение, либо отказ: ни паники, ни памяти сверх присланного.

use crate::protocol::Bend;
use kernel::fixed::{inside_world, Point};
use kernel::rot::{Pose, Quat, ROT};
use kernel::section::{Packed, Rows, ROWS};
use kernel::shape::Box6;
use solver::small::V3;

/// Присланное не читается.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Broken;

pub struct Reader<'a> {
    data: &'a [u8],
}

impl<'a> Reader<'a> {
    pub fn new(data: &'a [u8]) -> Reader<'a> {
        Reader { data }
    }

    pub fn is_empty(&self) -> bool {
        self.data.is_empty()
    }

    /// Что ещё не прочитано.
    pub fn rest(&self) -> &'a [u8] {
        self.data
    }

    pub fn slice(&mut self, count: usize) -> Result<&'a [u8], Broken> {
        if count > self.data.len() {
            return Err(Broken);
        }
        let (taken, rest) = self.data.split_at(count);
        self.data = rest;
        Ok(taken)
    }

    /// Следующее сообщение: его номер и содержимое. Дальше по буферу можно идти, даже если само оно не читается.
    pub fn message(&mut self) -> Result<(u8, Reader<'a>), Broken> {
        let head = u32::read(self)?;
        Ok((head as u8, Reader::new(self.slice(head as usize >> 8)?)))
    }

    fn take<const N: usize>(&mut self) -> Result<[u8; N], Broken> {
        self.slice(N)?.try_into().map_err(|_| Broken)
    }

    /// Длина списка, где каждая запись не короче `least` байт.
    fn count(&mut self, least: usize) -> Result<usize, Broken> {
        let count = u32::read(self)? as usize;
        if count > self.data.len() / least {
            Err(Broken)
        } else {
            Ok(count)
        }
    }

    fn list<T>(&mut self, least: usize, mut each: impl FnMut(&mut Self) -> Result<T, Broken>) -> Result<Vec<T>, Broken> {
        let count = self.count(least)?;
        (0..count).map(|_| each(self)).collect()
    }
}

pub trait Wire: Sized {
    /// Имя вида в описании протокола: по нему генератор пишет Java, и оно входит в отпечаток.
    const NAME: &'static str;

    fn read(from: &mut Reader) -> Result<Self, Broken>;
    fn write(&self, to: &mut Vec<u8>);
}

macro_rules! numbers {
    ($($type:ty = $name:literal),*) => {$(
        impl Wire for $type {
            const NAME: &'static str = $name;

            fn read(from: &mut Reader) -> Result<Self, Broken> {
                Ok(<$type>::from_le_bytes(from.take()?))
            }

            fn write(&self, to: &mut Vec<u8>) {
                to.extend_from_slice(&self.to_le_bytes());
            }
        }
    )*};
}

numbers!(u8 = "byte", u16 = "short", i16 = "short", u32 = "int", i32 = "int", u64 = "long", i64 = "long");

impl Wire for f32 {
    const NAME: &'static str = "float";

    /// Бесконечность и «не число» в расчёт не пускаем: они расползлись бы по всему миру.
    fn read(from: &mut Reader) -> Result<Self, Broken> {
        let value = f32::from_le_bytes(from.take()?);
        if value.is_finite() {
            Ok(value)
        } else {
            Err(Broken)
        }
    }

    fn write(&self, to: &mut Vec<u8>) {
        to.extend_from_slice(&self.to_le_bytes());
    }
}

impl Wire for bool {
    const NAME: &'static str = "boolean";

    fn read(from: &mut Reader) -> Result<Self, Broken> {
        match u8::read(from)? {
            0 => Ok(false),
            1 => Ok(true),
            _ => Err(Broken),
        }
    }

    fn write(&self, to: &mut Vec<u8>) {
        to.push(*self as u8);
    }
}

macro_rules! triples {
    ($($type:ty = $name:literal),*) => {$(
        impl Wire for $type {
            const NAME: &'static str = $name;

            fn read(from: &mut Reader) -> Result<Self, Broken> {
                Ok([Wire::read(from)?, Wire::read(from)?, Wire::read(from)?])
            }

            fn write(&self, to: &mut Vec<u8>) {
                self.iter().for_each(|c| c.write(to));
            }
        }
    )*};
}

triples!([i32; 3] = "cell", V3 = "vector");

impl Wire for Point {
    const NAME: &'static str = "point";

    fn read(from: &mut Reader) -> Result<Self, Broken> {
        let point = [Wire::read(from)?, Wire::read(from)?, Wire::read(from)?];
        // за краем мира ядро ничего не обещает
        if inside_world(point) { Ok(point) } else { Err(Broken) }
    }

    fn write(&self, to: &mut Vec<u8>) {
        self.iter().for_each(|c| c.write(to));
    }
}

impl Wire for Quat {
    const NAME: &'static str = "turn";

    fn read(from: &mut Reader) -> Result<Self, Broken> {
        let (x, y, z, w): (i32, i32, i32, i32) = (Wire::read(from)?, Wire::read(from)?, Wire::read(from)?, Wire::read(from)?);
        let turn = Quat { x, y, z, w };
        if turn.is_turn() {
            // поворот, который движок сам и отдал, вернётся тем же
            return Ok(turn);
        }
        const ONE: i128 = 1 << (2 * ROT);
        let square: i128 = [x, y, z, w].iter().map(|&c| c as i128 * c as i128).sum();
        if square < ONE / 4 || square > ONE * 3 {
            Err(Broken)
        } else {
            Ok(Quat::normalized([x as i64, y as i64, z as i64, w as i64]))
        }
    }

    fn write(&self, to: &mut Vec<u8>) {
        [self.x, self.y, self.z, self.w].iter().for_each(|c| c.write(to));
    }
}

impl Wire for Pose {
    const NAME: &'static str = "pose";

    fn read(from: &mut Reader) -> Result<Self, Broken> {
        Ok(Pose { at: Wire::read(from)?, rot: Wire::read(from)? })
    }

    fn write(&self, to: &mut Vec<u8>) {
        self.at.write(to);
        self.rot.write(to);
    }
}

/// Содержимое `PalettedContainer`: биты на запись, палитра, слова.
impl Wire for Packed {
    const NAME: &'static str = "states";

    fn read(from: &mut Reader) -> Result<Self, Broken> {
        let bits = u8::read(from)? as u32;
        let palette = from.list(4, u32::read)?;
        let words = from.list(8, u64::read)?;
        Packed::new(bits, palette, words).map_err(|_| Broken)
    }

    fn write(&self, to: &mut Vec<u8>) {
        let (bits, palette, words) = self.parts();
        (bits as u8).write(to);
        (palette.len() as u32).write(to);
        palette.iter().for_each(|c| c.write(to));
        (words.len() as u32).write(to);
        words.iter().for_each(|c| c.write(to));
    }
}

/// Коробки формы, 1/256 блока от угла клетки.
#[derive(Clone, Debug, PartialEq, Eq, Default, Hash)]
pub struct Boxes(pub Vec<Box6>);

impl Wire for Boxes {
    const NAME: &'static str = "boxes";

    fn read(from: &mut Reader) -> Result<Self, Broken> {
        let one = |from: &mut Reader| {
            let mut b = [0i16; 6];
            for c in &mut b {
                *c = Wire::read(from)?;
            }
            Ok(b)
        };
        from.list(12, one).map(Boxes)
    }

    fn write(&self, to: &mut Vec<u8>) {
        (self.0.len() as u32).write(to);
        self.0.iter().flatten().for_each(|c| c.write(to));
    }
}

/// Клетки секции со своим содержимым, по возрастанию клетки.
#[derive(Clone, Debug, PartialEq, Default)]
pub struct Cells<T>(pub Vec<(u16, T)>);

impl<T: Wire> Cells<T> {
    fn read_cells(from: &mut Reader, least: usize) -> Result<Self, Broken> {
        let cells = from.list(2 + least, |from| Ok((u16::read(from)?, T::read(from)?)))?;
        let sorted = cells.windows(2).all(|w| w[0].0 < w[1].0);
        if sorted && cells.last().is_none_or(|c| (c.0 as usize) < kernel::section::CELLS) {
            Ok(Cells(cells))
        } else {
            Err(Broken)
        }
    }

    fn write_cells(&self, to: &mut Vec<u8>) {
        (self.0.len() as u32).write(to);
        for (cell, value) in &self.0 {
            cell.write(to);
            value.write(to);
        }
    }
}

/// Формы, которые зависят от места (`dynamicShape`).
impl Wire for Cells<Boxes> {
    const NAME: &'static str = "shapes";

    fn read(from: &mut Reader) -> Result<Self, Broken> {
        Cells::read_cells(from, 4)
    }

    fn write(&self, to: &mut Vec<u8>) {
        self.write_cells(to);
    }
}

/// Массы, которые зависят от содержимого блока, кг.
impl Wire for Cells<f32> {
    const NAME: &'static str = "masses";

    fn read(from: &mut Reader) -> Result<Self, Broken> {
        Cells::read_cells(from, 4)
    }

    fn write(&self, to: &mut Vec<u8>) {
        self.write_cells(to);
    }
}

/// Часть клеток секции.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Mask {
    None,
    All,
    Some(Box<Rows>),
}

impl Mask {
    pub fn rows(&self) -> &Rows {
        match self {
            Mask::None => &[0; ROWS],
            Mask::All => &[u16::MAX; ROWS],
            Mask::Some(rows) => rows,
        }
    }
}

impl Wire for Mask {
    const NAME: &'static str = "mask";

    fn read(from: &mut Reader) -> Result<Self, Broken> {
        match u8::read(from)? {
            0 => Ok(Mask::None),
            1 => Ok(Mask::All),
            2 => {
                let mut bytes = Reader::new(from.slice(2 * ROWS)?);
                let mut rows = Box::new([0; ROWS]);
                for row in rows.iter_mut() {
                    *row = u16::read(&mut bytes)?;
                }
                Ok(Mask::Some(rows))
            }
            _ => Err(Broken),
        }
    }

    fn write(&self, to: &mut Vec<u8>) {
        match self {
            Mask::None => to.push(0),
            Mask::All => to.push(1),
            Mask::Some(rows) => {
                to.push(2);
                rows.iter().for_each(|row| row.write(to));
            }
        }
    }
}

/// Коробки рельефа вокруг существа: от общей точки, блоков.
impl Wire for Vec<[V3; 2]> {
    const NAME: &'static str = "solids";

    fn read(from: &mut Reader) -> Result<Self, Broken> {
        from.list(24, |from| Ok([Wire::read(from)?, Wire::read(from)?]))
    }

    fn write(&self, to: &mut Vec<u8>) {
        (self.len() as u32).write(to);
        self.iter().flatten().for_each(|v| v.write(to));
    }
}

/// Номера тел.
impl Wire for Vec<u64> {
    const NAME: &'static str = "ids";

    fn read(from: &mut Reader) -> Result<Self, Broken> {
        from.list(8, u64::read)
    }

    fn write(&self, to: &mut Vec<u8>) {
        (self.len() as u32).write(to);
        self.iter().for_each(|id| id.write(to));
    }
}

/// Точки кривой: скорость и сила.
impl Wire for Vec<[f32; 2]> {
    const NAME: &'static str = "curve";

    fn read(from: &mut Reader) -> Result<Self, Broken> {
        from.list(8, |from| Ok([Wire::read(from)?, Wire::read(from)?]))
    }

    fn write(&self, to: &mut Vec<u8>) {
        (self.len() as u32).write(to);
        self.iter().flatten().for_each(|c| c.write(to));
    }
}

/// Изгибы верёвки.
impl Wire for Vec<Bend> {
    const NAME: &'static str = "bends";

    fn read(from: &mut Reader) -> Result<Self, Broken> {
        from.list(8 + 3 * 12 + 2 + 8 + 24, Bend::read)
    }

    fn write(&self, to: &mut Vec<u8>) {
        (self.len() as u32).write(to);
        self.iter().for_each(|bend| bend.write(to));
    }
}

pub fn write_text(text: &str, to: &mut Vec<u8>) {
    (text.len() as u32).write(to);
    to.extend_from_slice(text.as_bytes());
}
