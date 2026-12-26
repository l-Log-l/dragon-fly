//! Проходы по связям: ответ для большой кучи.
//!
//! В куче каждое тело касается многих. Разложить её матрицу стоит как квадрат числа тел, а режимы связей в ней меняются с каждой
//! догадкой, и раскладывать приходится снова и снова. Проход стоит как число связей: каждая по очереди подбирает импульс так, будто
//! остальные верны, и ошибка задачи от этого только падает (проекционный метод Гаусса — Зейделя).
//!
//! * **Жёстко.** Здесь связь не уступает вовсе: искать точку отсчёта, с которой она уступать перестанет, не нужно.
//! * **С разгоном.** Между проходами ответ сдвигается ещё и туда, куда вели прошлые (негладкие сопряжённые градиенты, Silcowitz,
//!   Niebe, Erleben, 2010): нагрузка доходит до низа кучи за несколько проходов, а не за десятки.
//! * **С памятью.** Начинают с импульсов прошлого подшага, и недоделанное доделывает следующий.
//! * **Трение идёт за прижатием.** Его предел берётся по силе, найденной в этом же проходе: заранее её в падающей куче не угадать.
//!
//! Тяжёлое на лёгком проходам не даётся: до низа такая нагрузка доходит слишком долго. Такую кучу [`crate::newton`] доводит
//! точными шагами.

use crate::problem::{permitted, Allowed, Problem, Row, MOST_ROWS};
use crate::small::{dot6, V6};

/// Шесть чисел и два пустых места: восемь процессор складывает парой действий.
type V8 = [f32; 8];

/// Опора, готовая к счёту.
#[derive(Clone, Copy, Default)]
struct Touch {
    /// Плечи строк: нормаль и две касательные, у первого тела и у второго.
    arms: [[V8; 3]; 2],
    /// Если тело одно, на втором месте — лишнее, с нулевыми плечами.
    bodies: [u32; 2],
    first_row: u32,
    /// Как импульс вдоль нормали меняет скорости поперёк.
    aside: [f32; 2],
    /// Импульс, который меняет скорость вдоль нормали на единицу.
    ease: f32,
    /// То же поперёк: обратная матрица 2×2 (11, 12, 22) и наименьший импульс из всех направлений.
    hold: [f32; 3],
    slip: f32,
    /// Чего связь хочет в этот раз: скорости строк; предел трения сам по себе и на единицу прижатия; у нормали — положенная уступка и
    /// пределы импульса.
    target: [f32; 3],
    cling: f32,
    rub: f32,
    soft: f32,
    low: f32,
    high: f32,
}

#[derive(Default)]
pub struct Sweeps {
    /// Опоры в том порядке, в каком их обходят, и место каждой в этом порядке.
    touches: Vec<Touch>,
    places: Vec<u32>,
    /// Сколько опор уже обойдено у каждого тела, пока порядок строится; сколько опор в каждом слое.
    depths: Vec<u32>,
    layers: Vec<u32>,
    /// Остальные связи и то же самое для каждой их строки.
    others: Vec<u32>,
    eases: Vec<f32>,
    /// Скорости тел; последнее место — ничьё.
    speeds: Vec<V8>,
    pub pushes: Vec<f32>,
    /// Что было до прохода и куда ведут прошлые.
    last: Vec<f32>,
    last_speeds: Vec<V8>,
    old: Vec<f32>,
    old_speeds: Vec<V8>,
    way: Vec<f32>,
    way_speeds: Vec<V8>,
}

/// Меньшая доля подвижности — уже округление: направление ничего не двигает.
const FLOOR: f32 = 1e-6;

#[inline]
fn wide(v: &V6) -> V8 {
    [v[0], v[1], v[2], v[3], v[4], v[5], 0.0, 0.0]
}

/// Скорости трёх строк. Порядок сложений задан явно: биты одни на любой машине.
#[inline]
fn speeds(arms: &[[V8; 3]; 2], a: &V8, b: &V8) -> [f32; 3] {
    [0, 1, 2].map(|i| {
        let mut sum = [0.0f32; 8];
        for k in 0..8 {
            sum[k] = arms[0][i][k] * a[k] + arms[1][i][k] * b[k];
        }
        (sum[0] + sum[4]) + (sum[1] + sum[5]) + (sum[2] + sum[3])
    })
}

#[inline]
fn pushed(arms: &[V8; 3], v: &mut V8, by: &[f32; 3]) {
    for k in 0..8 {
        v[k] += (arms[0][k] * by[0] + arms[1][k] * by[1]) + arms[2][k] * by[2];
    }
}

/// Подбирает импульс одной опоры. Отвечает, насколько она была нарушена, блоков в секунду.
#[inline]
fn fix(touch: &Touch, all: &mut [V8], pushes: &mut [f32]) -> f32 {
    let [a, b] = touch.bodies.map(|b| b as usize);
    let push: &mut [f32; 3] = (&mut pushes[touch.first_row as usize..][..3]).try_into().expect("у опоры три строки");
    let speed = speeds(&touch.arms, &all[a], &all[b]);
    // нормаль
    let short = touch.target[0] - speed[0] - touch.soft * push[0];
    let ease = touch.ease / (1.0 + touch.ease * touch.soft);
    let want = (push[0] + ease * short).max(touch.low).min(touch.high);
    let along = want - push[0];
    // трение: сначала останавливает, а если сил не хватает — тормозит в полную силу
    let grip = (touch.cling + touch.rub * want).max(0.0);
    let short = [0, 1].map(|i| touch.target[i + 1] - speed[i + 1] - touch.aside[i] * along);
    let [p, q, r] = touch.hold;
    let mut x = push[1] + (p * short[0] + q * short[1]);
    let mut y = push[2] + (q * short[0] + r * short[1]);
    if x * x + y * y > grip * grip {
        x = push[1] + touch.slip * short[0];
        y = push[2] + touch.slip * short[1];
        let size = (x * x + y * y).sqrt();
        if size > grip {
            x *= grip / size;
            y *= grip / size;
        }
    }
    let by = [along, x - push[1], y - push[2]];
    *push = [want, x, y];
    pushed(&touch.arms[0], &mut all[a], &by);
    pushed(&touch.arms[1], &mut all[b], &by);
    (along.abs() / ease).max((by[1] * by[1] + by[2] * by[2]).sqrt() / touch.slip)
}

/// Уступка строки: на единицу импульса и нынешняя.
#[inline]
fn yields(row: &Row, push: f32) -> (f32, f32) {
    if row.firm {
        (row.soft, row.soft * push)
    } else {
        (1.0 / row.stiffness, (push - row.impulse) / row.stiffness)
    }
}

impl Sweeps {
    /// Готовит связи к счёту. Плечи с прошлого раза сменились.
    pub fn begin(&mut self, problem: &Problem) {
        self.others.clear();
        self.eases.clear();
        self.sort(problem);
        self.touches.clear();
        self.touches.resize(self.places.len(), Touch::default());
        let mut places = self.places.iter();
        let nobody = problem.free.len() as u32;
        for (g, group) in problem.groups.iter().enumerate() {
            let count = group.count as usize;
            let arms = &problem.arms[group.first_arm as usize..][..group.rows as usize * count];
            let alike = |i: usize, k: usize| (0..count).map(|n| dot6(&arms[i * count + n], &arms[k * count + n])).sum::<f32>();
            if !matches!(group.allowed, Allowed::Contact { .. }) {
                self.others.push(g as u32);
                self.eases.extend((0..group.rows as usize).map(|i| 1.0 / alike(i, i).max(f32::MIN_POSITIVE)));
                continue;
            }
            let mut wides = [[[0.0; 8]; 3]; 2];
            for n in 0..count {
                for i in 0..3 {
                    wides[n][i] = wide(&arms[i * count + n]);
                }
            }
            let (a, b, c) = (alike(1, 1), alike(1, 2), alike(2, 2));
            // касательные связаны через вращение тел; вдоль одной тело может быть куда подвижнее, чем вдоль другой
            let most = ((a + c) * 0.5 + ((a - c) * (a - c) * 0.25 + b * b).sqrt()).max(f32::MIN_POSITIVE);
            let whole = (a * c - b * b).max(most * most * FLOOR);
            self.touches[*places.next().expect("опоры сосчитаны") as usize] = Touch {
                arms: wides,
                bodies: [group.bodies[0], if count == 2 { group.bodies[1] } else { nobody }],
                first_row: group.first_row,
                aside: [alike(0, 1), alike(0, 2)],
                ease: 1.0 / alike(0, 0).max(f32::MIN_POSITIVE),
                hold: [c / whole, -b / whole, a / whole],
                slip: 1.0 / most,
                target: [0.0; 3],
                cling: 0.0,
                rub: 0.0,
                soft: 0.0,
                low: 0.0,
                high: 0.0,
            };
        }
    }

    /// Раскладывает опоры по слоям: в одном слое все тела разные. Соседние в обходе опоры друг от друга не зависят, и процессор считает
    /// их внахлёст, а не ждёт, пока сохранится каждая.
    fn sort(&mut self, problem: &Problem) {
        self.depths.clear();
        self.depths.resize(problem.free.len(), 0);
        self.places.clear();
        self.layers.clear();
        for group in problem.groups.iter().filter(|g| matches!(g.allowed, Allowed::Contact { .. })) {
            let bodies = &group.bodies[..group.count as usize];
            let layer = bodies.iter().map(|&b| self.depths[b as usize]).max().unwrap_or(0);
            bodies.iter().for_each(|&b| self.depths[b as usize] = layer + 1);
            if self.layers.len() <= layer as usize {
                self.layers.push(0);
            }
            self.layers[layer as usize] += 1;
            self.places.push(layer);
        }
        let mut first = 0;
        for count in &mut self.layers {
            first += std::mem::replace(count, first);
        }
        for place in &mut self.places {
            let next = &mut self.layers[*place as usize];
            *place = *next;
            *next += 1;
        }
    }

    /// Ищет импульсы, с которыми ни одна связь не нарушена больше чем на `error` блоков в секунду, но проходов делает не больше `most`.
    /// Начинает с точек отсчёта строк; ответ — в `pushes`. Возвращает, сколько сделал проходов и насколько в последнем из них была
    /// нарушена худшая связь.
    pub fn run(&mut self, problem: &Problem, error: f32, most: u32) -> (u32, f32) {
        let mut from = std::mem::take(&mut self.last);
        from.clear();
        from.extend(problem.rows.iter().map(|row| row.impulse));
        let got = self.run_from(problem, &from, error, most);
        self.last = from;
        got
    }

    /// Пробует начать с импульсов `to`: делает от них `most` проходов и сдвигает прежний ответ к новому — ровно настолько, насколько от
    /// этого убывает ошибка.
    pub fn lean(&mut self, problem: &Problem, to: &[f32], most: u32) -> (u32, f32) {
        let mut old = std::mem::take(&mut self.old);
        let mut old_speeds = std::mem::take(&mut self.old_speeds);
        std::mem::swap(&mut old, &mut self.pushes);
        std::mem::swap(&mut old_speeds, &mut self.speeds);
        self.start(problem, to);
        self.passes(problem, 0.0, most);
        // Ошибка вдоль прямой — парабола: наклон в начале и кривизна. Разрешённые импульсы выпуклы, поэтому и всё между двумя ответами
        // разрешено.
        let (mut slope, mut bend) = (0.0f32, 0.0f32);
        for (now, was) in self.speeds.iter().zip(&old_speeds) {
            for k in 0..6 {
                let by = now[k] - was[k];
                slope += was[k] * by;
                bend += by * by;
            }
        }
        for ((row, now), was) in problem.rows.iter().zip(&self.pushes).zip(&old) {
            let by = now - was;
            let (soft, gives) = yields(row, *was);
            slope += (gives - row.target) * by;
            bend += soft * by * by;
        }
        let part = if bend > 0.0 { (-slope / bend).clamp(0.0, 1.0) } else { 1.0 };
        if part < 1.0 {
            for (now, was) in self.pushes.iter_mut().zip(&old) {
                *now = was + (*now - was) * part;
            }
            for (now, was) in self.speeds.iter_mut().zip(&old_speeds) {
                for k in 0..8 {
                    now[k] = was[k] + (now[k] - was[k]) * part;
                }
            }
        }
        (self.old, self.old_speeds) = (old, old_speeds);
        (most + 1, self.pass(problem))
    }

    fn run_from(&mut self, problem: &Problem, from: &[f32], error: f32, most: u32) -> (u32, f32) {
        self.start(problem, from);
        self.passes(problem, error, most)
    }

    fn passes(&mut self, problem: &Problem, error: f32, most: u32) -> (u32, f32) {
        self.way.clear();
        self.way.resize(self.pushes.len(), 0.0);
        self.way_speeds.clear();
        self.way_speeds.resize(self.speeds.len(), [0.0; 8]);
        let mut size = f32::INFINITY;
        let mut time = 0;
        loop {
            self.last.clone_from(&self.pushes);
            self.last_speeds.clone_from(&self.speeds);
            let worst = self.pass(problem);
            time += 1;
            // после разгона импульсы могут выйти за разрешённое, поэтому последним всегда идёт проход
            if worst <= error || time >= most {
                return (time, worst);
            }
            self.hurry(&mut size);
        }
    }

    /// Сдвигает ответ ещё и туда, куда вели прошлые проходы. `size` — длина прошлого из них, в энергии.
    fn hurry(&mut self, size: &mut f32) {
        let mut now = 0.0f32;
        for (speeds, last) in self.speeds.iter().zip(&self.last_speeds) {
            for k in 0..6 {
                now += (speeds[k] - last[k]) * (speeds[k] - last[k]);
            }
        }
        // проход вышел длиннее прошлого — разгон завёл не туда, начинаем его заново
        let more = if now < *size { now / *size } else { 0.0 };
        *size = now;
        for ((push, last), way) in self.pushes.iter_mut().zip(&self.last).zip(&mut self.way) {
            let step = *push - last;
            let old = more * *way;
            *push += old;
            *way = old + step;
        }
        for ((speeds, last), way) in self.speeds.iter_mut().zip(&self.last_speeds).zip(&mut self.way_speeds) {
            for k in 0..8 {
                let step = speeds[k] - last[k];
                let old = more * way[k];
                speeds[k] += old;
                way[k] = old + step;
            }
        }
    }

    /// Начинает с точек отсчёта: будто их импульсы уже действуют.
    fn start(&mut self, problem: &Problem, from: &[f32]) {
        self.pushes.clear();
        self.speeds.clear();
        self.speeds.extend(problem.free.iter().map(wide));
        self.speeds.push([0.0; 8]);
        let mut places = self.places.iter();
        for group in &problem.groups {
            let (first, count) = (group.first_row as usize, group.count as usize);
            let rows = &problem.rows[first..][..group.rows as usize];
            if let Allowed::Contact { hold, rub, .. } = group.allowed {
                let touch = &mut self.touches[*places.next().expect("связи те же, что в начале") as usize];
                touch.target = [0, 1, 2].map(|i| rows[i].target);
                (touch.cling, touch.rub, touch.soft, touch.low, touch.high) = (hold, rub, rows[0].soft, rows[0].low, rows[0].high);
            }
            let mut wish = [0.0; MOST_ROWS];
            for i in 0..rows.len() {
                wish[i] = from[first + i];
            }
            let pushes = permitted(group.allowed, rows, &wish);
            for i in 0..rows.len() {
                self.pushes.push(pushes[i]);
                if pushes[i] != 0.0 {
                    for k in 0..count {
                        let arm = &problem.arms[group.first_arm as usize + i * count + k];
                        let speeds = &mut self.speeds[group.bodies[k] as usize];
                        for n in 0..6 {
                            speeds[n] += arm[n] * pushes[i];
                        }
                    }
                }
            }
        }
    }

    /// Один проход. Отвечает, насколько была нарушена худшая из связей, блоков в секунду.
    fn pass(&mut self, problem: &Problem) -> f32 {
        let mut worst = self.pass_others(problem);
        let Sweeps { touches, speeds: all, pushes, .. } = self;
        for touch in touches.iter() {
            worst = worst.max(fix(touch, all, pushes));
        }
        worst
    }

    /// То же для связей, которые не опоры: строка за строкой.
    fn pass_others(&mut self, problem: &Problem) -> f32 {
        let (mut worst, mut next) = (0.0f32, 0);
        for &g in &self.others {
            let group = &problem.groups[g as usize];
            let (first, count) = (group.first_row as usize, group.count as usize);
            let rows = &problem.rows[first..][..group.rows as usize];
            for (i, row) in rows.iter().enumerate() {
                let arms = &problem.arms[group.first_arm as usize + i * count..][..count];
                let mut speed = 0.0;
                for k in 0..count {
                    let v = &self.speeds[group.bodies[k] as usize];
                    speed += dot6(&arms[k], &[v[0], v[1], v[2], v[3], v[4], v[5]]);
                }
                let push = self.pushes[first + i];
                let (soft, gives) = yields(row, push);
                let ease = self.eases[next] / (1.0 + self.eases[next] * soft);
                next += 1;
                let want = (push + ease * (row.target - speed - gives)).max(row.low).min(row.high);
                let by = want - push;
                worst = worst.max(by.abs() / ease);
                self.pushes[first + i] = want;
                for k in 0..count {
                    let v = &mut self.speeds[group.bodies[k] as usize];
                    for n in 0..6 {
                        v[n] += arms[k][n] * by;
                    }
                }
            }
        }
        worst
    }

    pub fn speed(&self, body: usize) -> V6 {
        let v = &self.speeds[body];
        [v[0], v[1], v[2], v[3], v[4], v[5]]
    }
}
