//! Удар по одному пятну: какие из прижатых блоков не выдержат.
//!
//! Тело давит на пятно, как жёсткая плита: давление по нему меняется линейно ([`spread`]). Сломался блок — его груз сразу ложится на
//! соседей, и те могут сломаться следом. Весь этот каскад считается здесь, шаг за шагом ([`collapse`]): решать ради каждого шага заново
//! всю группу в сотни раз дороже, а повторов на это всё равно не хватило бы, и тело упёрлось бы в блоки, которым его не удержать.

/// Больше шагов у каскада не бывает.
const STEPS: usize = 24;
/// Какая доля удара достанется уцелевшим наверняка. С первого шага раскладка точная, а дальше тело опирается уже не так: плоская плита,
/// которую держат за угол, давит на него седьмой частью своей массы. Кто не сломался бы и от такой доли, ждёт нового решения.
const SURE: f32 = 0.125;

/// Точка пятна: место поперёк нормали, высота вдоль неё и два прижатых блока.
#[derive(Clone, Copy, Default)]
pub(crate) struct Spot {
    pub at: [f32; 2],
    pub up: f32,
    pub blocks: [[i32; 3]; 2],
    /// Импульс, прижавший здесь блоки.
    pub push: f32,
    /// Скорость сближения и насколько её меняет весь удар.
    pub rush: [f32; 2],
    /// То же для трения, на единицу прижатия: эта работа достаётся только раздавленному.
    pub rub: [f32; 2],
    /// Места блоков в списке пятна и доли работы, которые они принимают.
    pub cells: [u32; 2],
    pub shares: [f32; 2],
}

/// Что легло на блок. Удар прошёл долю `s` — совершено `first·s − second·s²/2`.
#[derive(Clone, Copy, Default)]
pub(crate) struct Load {
    pub first: f32,
    pub second: f32,
    /// Работа, пока удар не начал слабеть, и импульс: из них средняя скорость сближения.
    pub rush: f32,
    pub push: f32,
    rub: [f32; 2],
    /// Импульс, прижавший блок: его целиком чувствуют оба, как бы ни делилась работа.
    press: f32,
}

impl Load {
    fn add(&mut self, spot: &Spot, share: f32) {
        let push = spot.push * share;
        self.first += push * spot.rush[0];
        self.second += push * spot.rush[1];
        self.rub = [self.rub[0] + push * spot.rub[0], self.rub[1] + push * spot.rub[1]];
        self.push += push;
        self.press += spot.push;
    }

    pub fn work(&self, s: f32) -> f32 {
        self.first * s - self.second * s * s / 2.0
    }

    /// Какую работу удар совершит за остаток, если доля `from` уже прошла. После наибольшего сжатия тела расходятся.
    pub fn rest(&self, from: f32) -> f32 {
        let end = if self.second > self.first { self.first / self.second } else { 1.0 };
        if end > from { self.work(end) - self.work(from) } else { 0.0 }
    }
}

/// Блок под пятном.
#[derive(Clone, Copy)]
pub(crate) struct Cell {
    /// Чей он: первого тела или второго.
    pub side: usize,
    pub block: [i32; 3],
    pub state: u32,
    pub strength: f32,
    /// Сколько работы он выдержал бы сам по себе, Дж.
    pub own: f32,
    /// Во сколько раз он крепче оттого, что обломкам некуда деться, см. [`crate::smash`]. Спрашивать это дорого, а нужно редко: ноль —
    /// ещё не спрашивали.
    pub hold: f32,
    /// Сколько в него уже вложил этот удар.
    pub done: f32,
    pub load: Load,
    pub broken: bool,
    yields: bool,
}

impl Cell {
    pub fn new(side: usize, block: [i32; 3], state: u32, strength: f32, own: f32) -> Cell {
        Cell { side, block, state, strength, own, hold: 0.0, done: 0.0, load: Load::default(), broken: false, yields: false }
    }

    /// Сколько работы он выдержит. Пока о толще не спрашивали — не меньше этого.
    pub fn whole(&self) -> f32 {
        self.own * self.hold.max(1.0)
    }

    /// Узнаёт толщу: `hold` её считает.
    pub fn ask(&mut self, hold: impl Fn(&Cell) -> f32) {
        if self.hold == 0.0 {
            self.hold = hold(self);
        }
    }
}

/// Какая доля удара уйдёт на работу `need`, если `passed` уже прошло. `None` — на неё не хватит и всего остатка.
pub(crate) fn time_for(need: f32, load: &Load, passed: f32) -> Option<f32> {
    let pace = load.first - load.second * passed;
    let spare = pace * pace - 2.0 * load.second * need;
    if need <= 0.0 {
        return Some(0.0);
    }
    if spare < 0.0 || pace <= 0.0 {
        return None;
    }
    let took = 2.0 * need / (pace + spare.sqrt());
    (passed + took <= 1.0).then_some(took)
}

/// Ломает блоки пятна, пока есть что ломать: `loads` — силы в крайних точках, `crumble` — импульс на джоуль прочности, от которого блок
/// крошится, `hold` считает толщу. У сломанных `broken`, у остальных `done` — сколько в них вложено, а `load` — что на них легло в конце.
///
/// Возвращает, какая доля удара прошла, пока всё это ломалось, и что легло на всё пятно, пока удар не начал слабеть.
pub(crate) fn collapse(loads: &[([f32; 2], f32)], spots: &mut Vec<Spot>, cells: &mut [Cell], crumble: f32, hold: impl Fn(&Cell) -> f32) -> (f32, Load) {
    let (mut passed, mut whole) = (0.0f32, Load::default());
    for step in 0.. {
        spread(loads.iter().copied(), spots);
        cells.iter_mut().filter(|c| !c.broken).for_each(|c| c.load = Load::default());
        for spot in spots.iter().filter(|s| s.push > 0.0) {
            for side in 0..2 {
                if spot.shares[side] > 0.0 {
                    cells[spot.cells[side] as usize].load.add(spot, spot.shares[side]);
                }
            }
        }
        if step == 0 {
            spots.iter().for_each(|s| whole.add(s, 1.0));
            whole.rush = whole.first;
        }
        let sure = if step == 0 { 1.0 } else { SURE };
        let (mut all, mut need, mut any) = (Load::default(), 0.0f32, false);
        for c in cells.iter_mut().filter(|c| !c.broken) {
            c.load.rush = c.load.first;
            if c.load.press > c.strength * crumble {
                // трётся поверхность, и толща ей не помощь
                c.ask(&hold);
                (c.load.first, c.load.second) = (c.load.first + c.load.rub[0] * c.hold, c.load.second + c.load.rub[1] * c.hold);
            }
            // кто выдержит и без толщи, тому она не нужна
            let work = c.done + c.load.rest(passed) * sure;
            c.yields = c.load.first > 0.0 && work > c.whole();
            if c.yields && c.hold == 0.0 {
                c.ask(&hold);
                c.yields = work > c.whole();
            }
            if c.yields {
                (all.first, all.second, need, any) = (all.first + c.load.first, all.second + c.load.second, need + (c.whole() - c.done).max(0.0), true);
            }
        }
        if !any || step == STEPS {
            break;
        }
        let took = match time_for(need, &all, passed) {
            Some(took) => took,
            // первый шаг решён точно: кто не выдержал, тот сломан
            None if step == 0 => 1.0 - passed,
            None => break,
        };
        let until = passed + took;
        for c in cells.iter_mut().filter(|c| !c.broken) {
            if c.yields {
                c.broken = true;
            } else {
                c.done += (c.load.work(until) - c.load.work(passed)).max(0.0);
            }
        }
        passed = until;
        spots.retain(|s| s.cells.iter().all(|&c| !cells[c as usize].broken));
    }
    (passed, whole)
}

/// Давление в точках пятна: меняется по нему линейно, а сумма и момент — те же, что у сил `loads`. Так давит жёсткая плита.
pub(crate) fn spread(loads: impl Iterator<Item = ([f32; 2], f32)>, spots: &mut [Spot]) {
    let count = spots.len() as f32;
    let mut middle = [0.0f32; 2];
    for spot in spots.iter() {
        middle = [middle[0] + spot.at[0] / count, middle[1] + spot.at[1] / count];
    }
    // ширина пятна в пару сантиметров: у точек на одной прямой разброса поперёк неё нет
    let mut spread = [1e-3 * count, 1e-3 * count, 0.0];
    for spot in spots.iter() {
        let (x, y) = (spot.at[0] - middle[0], spot.at[1] - middle[1]);
        spread = [spread[0] + x * x, spread[1] + y * y, spread[2] + x * y];
    }
    let (mut push, mut twist) = (0.0f32, [0.0f32; 2]);
    for (at, load) in loads {
        push += load;
        twist = [twist[0] + load * (at[0] - middle[0]), twist[1] + load * (at[1] - middle[1])];
    }
    let size = spread[0] * spread[1] - spread[2] * spread[2];
    let slope = [(twist[0] * spread[1] - twist[1] * spread[2]) / size, (twist[1] * spread[0] - twist[0] * spread[2]) / size];
    let mut sum = 0.0;
    for spot in spots.iter_mut() {
        // где плиту приподняло, она не тянет
        spot.push = (push / count + slope[0] * (spot.at[0] - middle[0]) + slope[1] * (spot.at[1] - middle[1])).max(0.0);
        sum += spot.push;
    }
    let scale = if sum > 0.0 { push / sum } else { 0.0 };
    spots.iter_mut().for_each(|s| s.push *= scale);
}

/// Удвоенная площадь треугольника; больше нуля — обход против часовой стрелки.
pub(crate) fn twice(a: &[f32; 2], b: &[f32; 2], c: &[f32; 2]) -> f32 {
    (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
}

/// Выпуклая оболочка точек против часовой стрелки. Точки остаются упорядоченными.
pub(crate) fn outline(points: &mut Vec<[f32; 2]>) -> Vec<[f32; 2]> {
    points.sort_unstable_by(|a, b| a[0].total_cmp(&b[0]).then(a[1].total_cmp(&b[1])));
    points.dedup();
    if points.len() < 3 {
        return points.clone();
    }
    let mut hull: Vec<[f32; 2]> = Vec::with_capacity(points.len() + 1);
    for down in [false, true] {
        // верхняя половина продолжает нижнюю от её последней точки
        let floor = hull.len().max(1);
        let mut each = |p: &[f32; 2]| {
            while hull.len() > floor && twice(&hull[hull.len() - 2], &hull[hull.len() - 1], p) <= 0.0 {
                hull.pop();
            }
            hull.push(*p);
        };
        if down {
            points.iter().rev().skip(1).for_each(&mut each);
        } else {
            points.iter().for_each(&mut each);
        }
    }
    hull.pop();
    hull
}

#[cfg(test)]
mod tests {
    use super::*;
    use kernel::check::Random;

    #[test]
    fn outline_holds_every_point() {
        let mut r = Random::new(3);
        for _ in 0..2000 {
            let count = r.range(1, 30) as usize;
            let mut points: Vec<[f32; 2]> = (0..count).map(|_| [r.range(-6, 7) as f32 / 2.0, r.range(-6, 7) as f32 / 2.0]).collect();
            let all = points.clone();
            let hull = outline(&mut points);
            assert!(hull.iter().all(|p| all.contains(p)));
            if hull.len() >= 3 {
                for i in 0..hull.len() {
                    let (a, b) = (hull[i], hull[(i + 1) % hull.len()]);
                    assert!(twice(&a, &b, &hull[(i + 2) % hull.len()]) > 0.0, "оболочка выпуклая: {hull:?}");
                    assert!(all.iter().all(|p| twice(&a, &b, p) >= 0.0));
                }
            } else if hull.len() == 2 {
                assert!(all.iter().all(|p| twice(&hull[0], &hull[1], p) == 0.0), "все точки на прямой: {all:?} {hull:?}");
            }
        }
    }

    /// Точки по полблока на прямоугольнике `size`.
    fn sheet(size: [i32; 2]) -> Vec<Spot> {
        (0..size[0] * 2).flat_map(|x| (0..size[1] * 2).map(move |y| Spot { at: [x as f32 / 2.0 + 0.25, y as f32 / 2.0 + 0.25], ..Spot::default() })).collect()
    }

    /// Сила и момент пятна — те же, что у касаний, если плиту нигде не приподняло.
    #[test]
    fn spread_keeps_the_force_and_the_moment() {
        let mut r = Random::new(8);
        for _ in 0..500 {
            let size = [r.range(2, 20) as f32, r.range(2, 20) as f32];
            let mut spots = sheet(size.map(|c| c as i32));
            let loads: Vec<([f32; 2], f32)> = [[0.0, 0.0], [size[0], 0.0], [0.0, size[1]], size].iter().map(|at| (*at, 90.0 + r.range(0, 20) as f32)).collect();
            spread(loads.iter().copied(), &mut spots);
            let total = |of: &dyn Fn(&[f32; 2]) -> f32| {
                let a: f32 = loads.iter().map(|(at, push)| of(at) * push).sum();
                let b: f32 = spots.iter().map(|s| of(&s.at) * s.push).sum();
                (a, b)
            };
            for (a, b) in [total(&|_| 1.0), total(&|at| at[0]), total(&|at| at[1])] {
                assert!((a - b).abs() <= 2e-2 * a.abs(), "{a} против {b}");
            }
        }
    }

    /// Плита массой `mass` на скорости `speed` ложится плашмя на блоки `size`, прочность которых задаёт `strength`.
    fn strike(size: [i32; 2], mass: f32, speed: f32, strength: impl Fn(i32, i32) -> f32) -> (f32, f32, Vec<Cell>) {
        let mut spots = sheet(size);
        let mut cells = vec![Cell::new(0, [0; 3], 0, f32::INFINITY, f32::INFINITY)];
        for x in 0..size[0] {
            for z in 0..size[1] {
                cells.push(Cell::new(1, [x, 0, z], 1, strength(x, z), strength(x, z)));
            }
        }
        for s in &mut spots {
            let at = s.at.map(|c| c as i32);
            // плита останавливается вся: сближение падает до нуля
            (s.rush, s.shares, s.cells) = ([speed, speed], [0.0, 1.0], [0, (1 + at[0] * size[1] + at[1]) as u32]);
        }
        let (w, h) = (size[0] as f32, size[1] as f32);
        let loads = [[0.0, 0.0], [w, 0.0], [0.0, h], [w, h]].map(|at| (at, mass * speed / 4.0));
        let (passed, whole) = collapse(&loads, &mut spots, &mut cells, f32::INFINITY, |_| 1.0);
        (passed, whole.first, cells)
    }

    /// Сломанное за каскад забрало ровно столько энергии, сколько выдерживало, а уцелевшее — не больше.
    #[test]
    fn a_collapse_spends_what_the_blocks_could_bear() {
        let mut r = Random::new(21);
        let mut deep = 0;
        for round in 0..300 {
            let size = [r.range(1, 12) as i32, r.range(1, 12) as i32];
            let table: Vec<f32> = (0..size[0] * size[1]).map(|_| [3.0e3, 1.2e4, 1.5e5, 1.0e6][r.range(0, 4) as usize]).collect();
            let speed = [4.0, 15.0, 60.0, 300.0][round % 4];
            let mass = 1000.0 * r.range(1, 4000) as f32;
            let (passed, rate, cells) = strike(size, mass, speed, |x, z| table[(x * size[1] + z) as usize]);
            let energy = mass * speed * speed;
            assert!((rate / energy - 1.0).abs() < 1e-3 && (0.0..=1.0).contains(&passed));
            let spent: f64 = cells[1..].iter().map(|c| if c.broken { c.whole() } else { c.done } as f64).sum();
            let work = energy as f64 * (passed - passed * passed / 2.0) as f64;
            // на первом шаге доля одна на всех, поэтому сошлось с точностью до неё
            assert!(spent <= work * 1.02 + 1.0, "раунд {round}: вложено {spent}, а работы {work}");
            assert!(cells[1..].iter().all(|c| c.done >= 0.0));
            let broken = cells[1..].iter().filter(|c| c.broken).count();
            deep += (broken == table.len()) as usize;
            // энергии впрок на всех: не устоял никто
            if energy > 60.0 * table.iter().sum::<f32>() {
                assert_eq!(broken, table.len(), "раунд {round}: {size:?}, {mass} кг на {speed}");
            }
        }
        assert!(deep > 60, "до конца доходило {deep}");
    }

    /// Ровный удар по одинаковым блокам: или все, или никто, и порог — их общая прочность.
    #[test]
    fn equal_blocks_fall_together() {
        for (part, broken) in [(0.97f32, 0), (1.03, 49)] {
            let speed = (2.0 * part * 49.0 * 12_000.0 / 5000.0f32).sqrt();
            let (_, _, cells) = strike([7, 7], 5000.0, speed, |_, _| 12_000.0);
            assert_eq!(cells.iter().filter(|c| c.broken).count(), broken, "вложено {part} нужного");
        }
    }
}
