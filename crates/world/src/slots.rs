//! Номера с поколением: номер снятого тела никогда не укажет на чужое.

/// Поколение в старших 32 битах, место — в младших. Ноль не выдаётся никогда.
pub type Id = u64;

/// Вместо номера тела: стена на границе мира. Телу такой номер не достанется.
pub const WALL: Id = Id::MAX;

/// На сколько мест вперёд можно занять сразу: номера раздают заранее, а рождаются под ними в любом порядке.
const AHEAD: usize = 1 << 16;

pub struct Slots<T> {
    /// Кто живёт на месте и его поколение, а у пустого — поколение следующего.
    pub(crate) items: Vec<(u32, Option<T>)>,
    /// Пустые места, а среди них и занятые мимо этого списка, см. [`Slots::insert_as`].
    pub(crate) free: Vec<u32>,
}

impl<T> Default for Slots<T> {
    fn default() -> Self {
        Slots { items: Vec::new(), free: Vec::new() }
    }
}

impl<T> Slots<T> {
    pub fn insert(&mut self, item: T) -> Id {
        let mut place = self.free.pop().unwrap_or(self.items.len() as u32);
        // место могли занять через `insert_as`
        while self.items.get(place as usize).is_some_and(|s| s.1.is_some()) {
            place = self.free.pop().unwrap_or(self.items.len() as u32);
        }
        if place as usize == self.items.len() {
            self.items.push((1, None));
        }
        let slot = &mut self.items[place as usize];
        slot.1 = Some(item);
        (slot.0 as u64) << 32 | place as u64
    }

    /// Кладёт под номером, который выбрал вызывающий: он ведёт такой же счёт сам и не ждёт ответа. Кто жил здесь последним, может и
    /// вернуться под тем же номером: у игрока корабль уходит из виду и приходит снова. `false` — место занято, поколение старше
    /// последнего или место так далеко, что номер явно испорчен.
    pub fn insert_as(&mut self, id: Id, item: T) -> bool {
        let (place, generation) = (id as u32 as usize, (id >> 32) as u32);
        if generation == 0 || place > self.items.len() + AHEAD {
            return false;
        }
        while place > self.items.len() {
            self.free.push(self.items.len() as u32);
            self.items.push((1, None));
        }
        if place == self.items.len() {
            self.items.push((1, None));
        }
        let slot = &mut self.items[place];
        if slot.1.is_some() || slot.0 > generation.saturating_add(1) {
            return false;
        }
        *slot = (generation, Some(item));
        true
    }

    pub fn remove(&mut self, id: Id) -> Option<T> {
        let slot = self.items.get_mut(id as u32 as usize)?;
        if slot.0 as u64 != id >> 32 {
            return None;
        }
        let item = slot.1.take()?;
        // место с исчерпанными поколениями больше не выдаётся: иначе старый номер ожил бы
        if slot.0 < u32::MAX {
            slot.0 += 1;
            self.free.push(id as u32);
            self.tidy();
        }
        Some(item)
    }

    /// Кто выбирает номера сам, тот списка пустых мест не читает, а снятые всё копятся: без уборки он рос бы вечно.
    fn tidy(&mut self) {
        if self.free.len() > 2 * self.items.len() + 64 {
            self.free.clear();
            self.free.extend((0..).zip(&self.items).filter(|(_, s)| s.1.is_none() && s.0 < u32::MAX).map(|(place, _)| place));
        }
    }

    pub fn get(&self, id: Id) -> Option<&T> {
        self.items.get(id as u32 as usize).filter(|s| s.0 as u64 == id >> 32)?.1.as_ref()
    }

    pub fn get_mut(&mut self, id: Id) -> Option<&mut T> {
        self.items.get_mut(id as u32 as usize).filter(|s| s.0 as u64 == id >> 32)?.1.as_mut()
    }

    /// Двое сразу. `None` — кого-то из них нет или это один и тот же.
    pub fn pair_mut(&mut self, a: Id, b: Id) -> Option<(&mut T, &mut T)> {
        let (first, second) = (a as u32 as usize, b as u32 as usize);
        if first == second || self.get(a).is_none() || self.get(b).is_none() {
            return None;
        }
        let (low, high) = self.items.split_at_mut(first.max(second));
        let (low, high) = (low[first.min(second)].1.as_mut()?, high[0].1.as_mut()?);
        Some(if first < second { (low, high) } else { (high, low) })
    }

    /// По возрастанию места: порядок один и тот же на любой машине.
    pub fn iter(&self) -> impl Iterator<Item = (Id, &T)> {
        self.items.iter().enumerate().filter_map(|(i, s)| s.1.as_ref().map(|t| ((s.0 as u64) << 32 | i as u64, t)))
    }

    pub fn iter_mut(&mut self) -> impl Iterator<Item = (Id, &mut T)> {
        self.items.iter_mut().enumerate().filter_map(|(i, s)| {
            let id = (s.0 as u64) << 32 | i as u64;
            s.1.as_mut().map(|t| (id, t))
        })
    }

    /// Всё содержимое по возрастанию места.
    pub fn items_owned(self) -> impl Iterator<Item = (Id, T)> {
        self.items.into_iter().enumerate().filter_map(|(i, s)| s.1.map(|t| ((s.0 as u64) << 32 | i as u64, t)))
    }

    pub fn len(&self) -> usize {
        self.items.iter().filter(|s| s.1.is_some()).count()
    }

    pub fn is_empty(&self) -> bool {
        self.len() == 0
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stale_number_never_finds_a_new_item() {
        let mut slots = Slots::default();
        let mut dead = vec![0, 7, u64::MAX];
        let mut alive = Vec::new();
        for i in 0..5000u64 {
            let id = slots.insert(i);
            alive.push((id, i));
            if i % 3 != 0 {
                let (id, value) = alive.swap_remove((i * 7919 % alive.len() as u64) as usize);
                assert_eq!(slots.remove(id), Some(value));
                assert_eq!(slots.remove(id), None);
                dead.push(id);
            }
        }
        assert!(dead.iter().all(|&id| slots.get(id).is_none()));
        assert!(alive.iter().all(|&(id, value)| slots.get(id) == Some(&value)));
        assert_eq!(slots.len(), alive.len());
    }

    /// Номера снаружи: такой же счёт на другой стороне даёт те же номера, а чужой или прошедший не принимается.
    #[test]
    fn numbers_from_outside_agree_with_own_ones() {
        let (mut ours, mut theirs) = (Slots::default(), Slots::default());
        let mut alive = Vec::new();
        for i in 0..3000u64 {
            let id = theirs.insert(());
            assert!(ours.insert_as(id, i), "{id:x}");
            assert!(!ours.insert_as(id, i));
            assert!(id >> 32 == 1 || !ours.insert_as(id - (1 << 32), i), "прошедший номер");
            alive.push(id);
            if i % 5 != 0 {
                let id = alive.swap_remove((i * 7919 % alive.len() as u64) as usize);
                assert!(theirs.remove(id).is_some() && ours.remove(id).is_some());
                assert!(id >> 32 == 1 || !ours.insert_as(id - (1 << 32), i), "прошедший номер");
            }
        }
        assert!(!ours.insert_as(1 << 32 | 1_000_000, 0) && !ours.insert_as(3, 0) && !ours.insert_as(u64::MAX, 0));
        // своя выдача рядом с чужой не занимает занятое
        let places: std::collections::BTreeSet<Id> = (0..50).map(|_| ours.insert(0)).collect();
        assert!(places.len() == 50 && alive.iter().all(|id| !places.contains(id)));
    }

    /// Ушедший возвращается под своим номером, пока его место не досталось другому. Список пустых мест от этого не растёт, и своя
    /// выдача занятого не отдаёт.
    #[test]
    fn who_left_may_come_back() {
        let mut slots = Slots::default();
        let id = |place: u64, generation: u64| generation << 32 | place;
        for place in 0..100u64 {
            assert!(slots.insert_as(id(place, 7), place));
        }
        for visit in 0..1000u64 {
            let one = id(visit * 37 % 100, 7);
            assert_eq!(slots.remove(one), Some(visit * 37 % 100));
            assert_eq!(slots.get(one), None);
            assert!(!slots.insert_as(one - (1 << 32), 0), "тот, кто был до него");
            assert!(slots.insert_as(one, visit * 37 % 100));
        }
        assert!(slots.len() == 100 && slots.free.len() <= 2 * slots.items.len() + 64);
        assert!(slots.remove(id(5, 7)).is_some() && slots.insert_as(id(5, 9), 50));
        assert!(!slots.insert_as(id(5, 7), 5) && slots.remove(id(5, 9)) == Some(50));
        assert!(!slots.insert_as(id(5, 7), 5), "место побывало у другого");
        let own: Vec<Id> = (0..50).map(|i| slots.insert(1000 + i)).collect();
        assert!((0..50).all(|i| slots.get(own[i]) == Some(&(1000 + i as u64))) && slots.len() == 149);
        assert!((0..100).filter(|&place| place != 5).all(|place| slots.get(id(place, 7)) == Some(&place)));
    }

    /// Номера розданы по порядку, а рождаются вразнобой: чьи чанки загрузились раньше.
    #[test]
    fn numbers_are_taken_in_any_order() {
        let mut slots = Slots::default();
        let id = |i: u64| (i + 1) << 32 | i;
        for i in 0..1000u64 {
            let i = i * 387 % 1000;
            assert!(slots.insert_as(id(i), i), "{i}");
        }
        assert!((0..1000).all(|i| slots.get(id(i)) == Some(&i)) && slots.len() == 1000);
        // пропущенные места достаются своей выдаче, и занятых среди них нет
        assert!(slots.insert_as(1 << 40 | 1500, 7));
        let own: Vec<Id> = (0..600).map(|_| slots.insert(1)).collect();
        assert!(own.iter().all(|&id| slots.get(id) == Some(&1)) && slots.get(1 << 40 | 1500) == Some(&7) && slots.len() == 1601);
    }
}
