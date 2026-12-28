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
//! * **Мимо холостых.** Семь опор из десяти в падающей груде ничего не держат: тела рядом, но расходятся. Чтобы увидеть это, хватает одной
//!   скорости вдоль нормали, остального у такой опоры не считают.
//! * **Вместе.** Куча поделена на доли, и проход по ним идёт в несколько потоков ([`crate::crew`]). Ответ от их числа не зависит.
//!
//! Тяжёлое на лёгком проходам не даётся: до низа такая нагрузка доходит слишком долго. Такую кучу [`crate::newton`] доводит
//! точными шагами.

use crate::crew::{self, Apart, Crew, Job, Layout, Relay, Round, Work, JOBS, PARTS};
use crate::problem::{permitted, Allowed, Problem, Row, MOST_BODIES, MOST_ROWS};
use crate::small::{dot6, V6};
use std::sync::atomic::{AtomicU32, Ordering::Relaxed};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError, RwLock};

/// Шесть чисел и два пустых места: восемь процессор складывает парой действий.
type V8 = [f32; 8];

/// Опора, готовая к счёту. Впереди — то, чего хватает холостой.
#[derive(Clone, Copy, Default, Debug)]
#[repr(C)]
struct Touch {
    /// Плечи нормали: у первого тела и у второго.
    norm: [V8; 2],
    /// Скорость вдоль нормали, с которой опора без импульса остаётся без него. У липкой и у той, что тянет, такой нет: бесконечность.
    idle: f32,
    /// Места тел среди тел участка. Если тело одно, на втором месте — ничьё, с нулевыми плечами.
    bodies: [u32; 2],
    /// Номер связи и первой её строки в задаче.
    group: u32,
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
    /// Плечи двух касательных.
    side: [[V8; 2]; 2],
}

/// Связь, которая не опора: её строки считаются по одной.
#[derive(Clone, Copy)]
struct Tie {
    bodies: [u32; MOST_BODIES],
    count: u8,
    rows: u8,
    /// Первая строка в задаче и здесь, первое плечо — здесь.
    first_row: u32,
    own_row: u32,
    own_arm: u32,
}

/// То, что ищут проходы: какое оно сейчас, каким было до прохода и куда ведут прошлые.
#[derive(Default)]
struct Track<const N: usize> {
    now: Vec<[f32; N]>,
    last: Vec<[f32; N]>,
    way: Vec<[f32; N]>,
}

impl<const N: usize> Track<N> {
    /// Перед первым проходом: разгоняться ещё не с чего.
    fn rest(&mut self) {
        self.last.clone_from(&self.now);
        self.way.clear();
        self.way.resize(self.now.len(), [0.0; N]);
    }

    /// Перед следующим: сдвигает ответ ещё и туда, куда вели прошлые, — на `more` прежнего пути.
    fn hurry(&mut self, more: f32) {
        for ((now, last), way) in self.now.iter_mut().zip(&mut self.last).zip(&mut self.way) {
            for k in 0..N {
                let step = now[k] - last[k];
                let old = more * way[k];
                now[k] += old;
                way[k] = old + step;
                last[k] = now[k];
            }
        }
    }

    /// Квадрат пути за последний проход.
    fn size(&self) -> f32 {
        let mut sum = [0.0f32; N];
        for (now, last) in self.now.iter().zip(&self.last) {
            for k in 0..N {
                sum[k] += (now[k] - last[k]) * (now[k] - last[k]);
            }
        }
        sum.iter().sum()
    }
}

/// Связи одного участка.
#[derive(Default)]
struct Line {
    job: Option<Job>,
    /// Опоры в том порядке, в каком их обходят, и их импульсы.
    touches: Vec<Touch>,
    presses: Track<3>,
    /// Остальные связи: строки, плечи, подвижность каждой строки, импульсы.
    ties: Vec<Tie>,
    rows: Vec<Row>,
    arms: Vec<V6>,
    eases: Vec<f32>,
    pulls: Track<1>,
    /// Сколько опор уже обойдено у каждого тела, пока порядок строится; сколько опор в каждом слое; место каждой в этом порядке.
    depths: Vec<u32>,
    layers: Vec<u32>,
    places: Vec<u32>,
}

/// Скорости тел участка, по долям.
struct Held<'a, const N: usize>([&'a mut [V8]; N]);

impl<const N: usize> Held<'_, N> {
    #[inline(always)]
    fn at(&mut self, seat: u32) -> &mut V8 {
        let (part, place) = crew::seat(seat);
        // у доли тела только свои
        if N == 1 { &mut self.0[0][place] } else { &mut self.0[part][place] }
    }
}

/// Помощников у груды не больше: пятый и дальше дольше ждут своей очереди у швов, чем считают, и быстрее с ними не выходит.
const HANDS: usize = 4;
/// Меньшая доля подвижности — уже округление: направление ничего не двигает.
const FLOOR: f32 = 1e-6;

/// Скорость тела. Нуля с минусом в ней нет, и нулевой импульс не меняет в ней ни бита.
#[inline]
fn wide(v: &V6) -> V8 {
    [v[0] + 0.0, v[1] + 0.0, v[2] + 0.0, v[3] + 0.0, v[4] + 0.0, v[5] + 0.0, 0.0, 0.0]
}

/// Скорость одной строки. Порядок сложений задан явно: биты одни на любой машине.
#[inline]
fn speed(arms: [&V8; 2], a: &V8, b: &V8) -> f32 {
    let mut sum = [0.0f32; 8];
    for k in 0..8 {
        sum[k] = arms[0][k] * a[k] + arms[1][k] * b[k];
    }
    (sum[0] + sum[4]) + (sum[1] + sum[5]) + (sum[2] + sum[3])
}

impl Touch {
    /// Толкает тела этим импульсом.
    #[inline]
    fn push(&self, a: &mut V8, b: &mut V8, by: &[f32; 3]) {
        for (v, (norm, side)) in [a, b].into_iter().zip(self.norm.iter().zip(&self.side)) {
            for k in 0..8 {
                v[k] += (norm[k] * by[0] + side[0][k] * by[1]) + side[1][k] * by[2];
            }
        }
    }
}

/// Подбирает импульс одной опоры. Отвечает, насколько она была нарушена, блоков в секунду. `along` — скорость вдоль нормали.
#[inline]
fn fix(touch: &Touch, along: f32, a: &mut V8, b: &mut V8, push: &mut [f32; 3]) -> f32 {
    let speed = [along, speed([&touch.side[0][0], &touch.side[1][0]], a, b), speed([&touch.side[0][1], &touch.side[1][1]], a, b)];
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
    if grip == 0.0 {
        // не прижатая не трёт вовсе
        (x, y) = (0.0, 0.0);
    } else if x * x + y * y > grip * grip {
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
    touch.push(a, b, &by);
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

impl Line {
    /// Готовит связи участка к счёту.
    fn prepare(&mut self, number: usize, facts: &Facts) {
        let Facts { layout, problem, .. } = facts;
        let job = layout.jobs[number];
        self.job = Some(job);
        self.sort(&job, number, facts);
        self.touches.clear();
        self.touches.resize(self.places.len(), Touch::default());
        self.ties.clear();
        self.rows.clear();
        self.arms.clear();
        self.eases.clear();
        let mut places = self.places.iter();
        // за последним телом доли — пустое место
        let nobody = if job.is_common() { 0 } else { layout.bodies(job.parts[0] as usize).len() as u32 };
        for &g in layout.groups(number) {
            let group = &problem.groups[g as usize];
            let count = group.count as usize;
            let arms = &problem.arms[group.first_arm as usize..][..group.rows as usize * count];
            let alike = |i: usize, k: usize| (0..count).map(|n| dot6(&arms[i * count + n], &arms[k * count + n])).sum::<f32>();
            let mut bodies = [nobody; MOST_BODIES];
            for (seat, body) in bodies.iter_mut().zip(&group.bodies).take(count) {
                *seat = layout.seat_in(&job, *body);
            }
            if !matches!(group.allowed, Allowed::Contact { .. }) {
                self.ties.push(Tie { bodies, count: group.count, rows: group.rows, first_row: group.first_row, own_row: self.rows.len() as u32, own_arm: self.arms.len() as u32 });
                self.rows.extend_from_slice(&problem.rows[group.first_row as usize..][..group.rows as usize]);
                self.arms.extend_from_slice(arms);
                self.eases.extend((0..group.rows as usize).map(|i| 1.0 / alike(i, i).max(f32::MIN_POSITIVE)));
                continue;
            }
            // у того, кого нет, плечи нулевые
            let wides = [0, 1, 2].map(|i| [0, 1].map(|n| if n < count { wide(&arms[i * count + n]) } else { [0.0; 8] }));
            let (a, b, c) = (alike(1, 1), alike(1, 2), alike(2, 2));
            // касательные связаны через вращение тел; вдоль одной тело может быть куда подвижнее, чем вдоль другой
            let most = ((a + c) * 0.5 + ((a - c) * (a - c) * 0.25 + b * b).sqrt()).max(f32::MIN_POSITIVE);
            let whole = (a * c - b * b).max(most * most * FLOOR);
            self.touches[*places.next().expect("опоры сосчитаны") as usize] = Touch {
                norm: wides[0],
                side: [0, 1].map(|n| [wides[1][n], wides[2][n]]),
                bodies: [bodies[0], bodies[1]],
                group: g,
                first_row: group.first_row,
                aside: [alike(0, 1), alike(0, 2)],
                ease: 1.0 / alike(0, 0).max(f32::MIN_POSITIVE),
                hold: [c / whole, -b / whole, a / whole],
                slip: 1.0 / most,
                ..Touch::default()
            };
        }
    }

    /// Раскладывает опоры по слоям: в одном слое все тела разные. Соседние в обходе опоры друг от друга не зависят, и процессор считает
    /// их внахлёст, а не ждёт, пока сохранится каждая.
    fn sort(&mut self, job: &Job, number: usize, facts: &Facts) {
        let Facts { layout, problem, .. } = facts;
        self.places.clear();
        self.layers.clear();
        self.depths.clear();
        // тела второй доли — за телами первой
        let first = if job.is_common() { 0 } else { layout.bodies(job.parts[0] as usize).len() };
        let place = |body: u32| {
            let (part, place) = crew::seat(layout.seat_in(job, body));
            part * first + place
        };
        for &g in layout.groups(number) {
            let group = &problem.groups[g as usize];
            if !matches!(group.allowed, Allowed::Contact { .. }) {
                continue;
            }
            let bodies = &group.bodies[..group.count as usize];
            let mut layer = 0;
            for &b in bodies {
                let place = place(b);
                if self.depths.len() <= place {
                    self.depths.resize(place + 1, 0);
                }
                layer = layer.max(self.depths[place]);
            }
            bodies.iter().for_each(|&b| self.depths[place(b)] = layer + 1);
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

    /// Начинает с точек отсчёта: будто их импульсы уже действуют.
    fn start<const N: usize>(&mut self, facts: &Facts, held: &mut Held<N>) {
        let Facts { problem, from, .. } = facts;
        let wish = |first: usize, rows: usize| {
            let mut wish = [0.0; MOST_ROWS];
            wish[..rows].copy_from_slice(&from[first..first + rows]);
            wish
        };
        self.pulls.now.clear();
        for tie in &self.ties {
            let (first, count) = (tie.first_row as usize, tie.count as usize);
            let own = &mut self.rows[tie.own_row as usize..][..tie.rows as usize];
            own.copy_from_slice(&problem.rows[first..][..tie.rows as usize]);
            let pushes = permitted(Allowed::Ranges, own, &wish(first, own.len()));
            for i in 0..own.len() {
                self.pulls.now.push([pushes[i]]);
                for k in 0..count {
                    let (arm, speeds) = (&self.arms[tie.own_arm as usize + i * count + k], held.at(tie.bodies[k]));
                    for n in 0..6 {
                        speeds[n] += arm[n] * pushes[i];
                    }
                }
            }
        }
        self.presses.now.clear();
        for touch in &mut self.touches {
            let (allowed, first) = (problem.groups[touch.group as usize].allowed, touch.first_row as usize);
            let rows = &problem.rows[first..][..3];
            touch.target = [0, 1, 2].map(|i| rows[i].target);
            (touch.soft, touch.low, touch.high) = (rows[0].soft, rows[0].low, rows[0].high);
            if let Allowed::Contact { hold, rub, .. } = allowed {
                (touch.cling, touch.rub) = (hold, rub);
            }
            touch.idle = if touch.cling == 0.0 && touch.low == 0.0 { touch.target[0] } else { f32::INFINITY };
            let push = permitted(allowed, rows, &wish(first, 3));
            let push = [push[0], push[1], push[2]];
            self.presses.now.push(push);
            if push != [0.0; 3] {
                let [a, b] = touch.bodies;
                let (mut one, mut two) = (*held.at(a), *held.at(b));
                touch.push(&mut one, &mut two, &push);
                *held.at(a) = one;
                *held.at(b) = two;
            }
        }
    }

    /// Проходит по связям участка. Отвечает, насколько была нарушена худшая из них, блоков в секунду.
    fn pass<const N: usize>(&mut self, held: &mut Held<N>) -> f32 {
        let mut worst = self.pull(held);
        for (touch, push) in self.touches.iter().zip(&mut self.presses.now) {
            let [a, b] = touch.bodies;
            let (mut one, mut two) = (*held.at(a), *held.at(b));
            let along = speed([&touch.norm[0], &touch.norm[1]], &one, &two);
            if *push == [0.0; 3] && along >= touch.idle {
                *push = [0.0; 3];
                continue;
            }
            worst = worst.max(fix(touch, along, &mut one, &mut two, push));
            *held.at(a) = one;
            *held.at(b) = two;
        }
        worst
    }

    /// То же для связей, которые не опоры: строка за строкой.
    fn pull<const N: usize>(&mut self, held: &mut Held<N>) -> f32 {
        let mut worst = 0.0f32;
        for tie in &self.ties {
            let count = tie.count as usize;
            for i in 0..tie.rows as usize {
                let own = tie.own_row as usize + i;
                let arms = &self.arms[tie.own_arm as usize + i * count..][..count];
                let mut speed = 0.0;
                for k in 0..count {
                    let v = held.at(tie.bodies[k]);
                    speed += dot6(&arms[k], &[v[0], v[1], v[2], v[3], v[4], v[5]]);
                }
                let (row, push) = (&self.rows[own], self.pulls.now[own][0]);
                let (soft, gives) = yields(row, push);
                let ease = self.eases[own] / (1.0 + self.eases[own] * soft);
                let want = (push + ease * (row.target - speed - gives)).max(row.low).min(row.high);
                let by = want - push;
                worst = worst.max(by.abs() / ease);
                self.pulls.now[own] = [want];
                for k in 0..count {
                    let v = held.at(tie.bodies[k]);
                    for n in 0..6 {
                        v[n] += arms[k][n] * by;
                    }
                }
            }
        }
        worst
    }
}

/// То, что за счёт не меняется.
#[derive(Default)]
struct Facts {
    layout: Layout,
    problem: Problem,
    /// С каких импульсов начинать.
    from: Vec<f32>,
}

/// Когда остановиться.
#[derive(Default)]
struct Goal {
    error: f32,
    most: u32,
    time: u32,
    /// Насколько в последнем проходе была нарушена худшая связь.
    worst: f32,
    /// Квадрат пути прошлого прохода.
    size: f32,
}

/// Что делается в этом круге: готовятся связи, прикладываются начальные импульсы, идёт первый проход, идёт следующий.
const PREPARE: u32 = 0;
const START: u32 = 1;
const FIRST: u32 = 2;
const PASS: u32 = 3;

/// Куча, поделённая на участки: её считают все, кто свободен.
struct Heap {
    relay: Relay,
    kind: AtomicU32,
    /// Скорости тел каждой доли; последнее место — ничьё.
    parts: Vec<Apart<Mutex<Track<8>>>>,
    lines: Vec<Apart<Mutex<Line>>>,
    facts: RwLock<Facts>,
    goal: Mutex<Goal>,
    /// Худшее нарушение в этом проходе, путь каждой доли за проход и какую часть прошлого пути прибавить к следующему — биты `f32`.
    worst: AtomicU32,
    sizes: [AtomicU32; PARTS],
    more: AtomicU32,
    /// Кто пришёл помогать: каждый следующий начинает со следующей доли.
    guests: AtomicU32,
}

impl Default for Heap {
    fn default() -> Self {
        Heap {
            relay: Relay::default(),
            kind: AtomicU32::new(PREPARE),
            parts: (0..PARTS).map(|_| Apart::default()).collect(),
            lines: (0..JOBS).map(|_| Apart::default()).collect(),
            facts: RwLock::default(),
            goal: Mutex::default(),
            worst: AtomicU32::new(0),
            sizes: Default::default(),
            more: AtomicU32::new(0),
            guests: AtomicU32::new(0),
        }
    }
}

/// Паника под замком ничего не портит: сорванную работу выбрасывают целиком.
fn lock<T>(of: &Mutex<T>) -> MutexGuard<'_, T> {
    of.lock().unwrap_or_else(PoisonError::into_inner)
}

impl Heap {
    fn act<const N: usize>(&self, line: &mut Line, kind: u32, facts: Option<&Facts>, mut held: Held<N>) {
        if let Some(facts) = facts {
            return line.start(facts, &mut held);
        }
        if kind == FIRST {
            line.presses.rest();
            line.pulls.rest();
        } else {
            let more = f32::from_bits(self.more.load(Relaxed));
            line.presses.hurry(more);
            line.pulls.hurry(more);
        }
        // у неотрицательных чисел больше то, у которого больше биты
        self.worst.fetch_max(line.pass(&mut held).to_bits(), Relaxed);
    }

    /// Доля в этом проходе закончена: сколько она прошла.
    fn close(&self, part: usize, speeds: &Track<8>) {
        self.sizes[part].store(speeds.size().to_bits(), Relaxed);
    }
}

impl Round for Heap {
    fn work(&self, number: usize) {
        let mut line = lock(&self.lines[number].0);
        let line = &mut *line;
        let kind = self.kind.load(Relaxed);
        // рядом с задачей больше никого: она занята, только пока её читают
        let facts = (kind <= START).then(|| self.facts.read().unwrap_or_else(PoisonError::into_inner));
        if kind == PREPARE {
            return line.prepare(number, facts.as_ref().expect("задача на месте"));
        }
        let facts = facts.as_deref();
        let job = line.job.expect("участок готов");
        if job.is_common() {
            let mut all: Vec<_> = self.parts.iter().map(|part| lock(&part.0)).collect();
            let mut held = all.iter_mut();
            self.act(line, kind, facts, Held::<PARTS>(std::array::from_fn(|_| held.next().map_or(&mut [][..], |part| &mut part.now[..]))));
            all.iter().enumerate().take(self.relay.parts()).for_each(|(p, part)| self.close(p, part));
            return;
        }
        let [a, b] = job.parts.map(|p| p as usize);
        let mut one = lock(&self.parts[a].0);
        if b < PARTS {
            let mut two = lock(&self.parts[b].0);
            self.act(line, kind, facts, Held([&mut one.now, &mut two.now]));
            job.closes().for_each(|p| self.close(p, if p == a { &one } else { &two }));
            return;
        }
        match (facts, kind) {
            (Some(facts), _) => {
                one.now.clear();
                one.now.extend(facts.layout.bodies(a).iter().map(|&b| wide(&facts.problem.free[b as usize])));
                one.now.push([0.0; 8]);
            }
            (None, FIRST) => one.rest(),
            _ => one.hurry(f32::from_bits(self.more.load(Relaxed))),
        }
        self.act(line, kind, facts, Held([&mut one.now]));
        job.closes().for_each(|p| self.close(p, &one));
    }

    fn turn(&self) -> bool {
        let kind = self.kind.load(Relaxed);
        if kind < FIRST {
            self.worst.store(0, Relaxed);
            self.kind.store(kind + 1, Relaxed);
            return true;
        }
        let mut goal = lock(&self.goal);
        goal.time += 1;
        goal.worst = f32::from_bits(self.worst.swap(0, Relaxed));
        // после разгона импульсы могут выйти за разрешённое, поэтому последним всегда идёт проход
        if goal.worst <= goal.error || goal.time >= goal.most {
            return false;
        }
        // у долей, которых в этой куче нет, лежат числа от прошлой
        let now: f32 = self.sizes.iter().take(self.relay.parts()).map(|size| f32::from_bits(size.load(Relaxed))).sum();
        // проход вышел длиннее прошлого — разгон завёл не туда, начинаем его заново
        let more = if now < goal.size { now / goal.size } else { 0.0 };
        goal.size = now;
        self.more.store(more.to_bits(), Relaxed);
        self.kind.store(PASS, Relaxed);
        true
    }
}

impl Work for Heap {
    fn help(&self) {
        self.relay.help(self, 1 + self.guests.fetch_add(1, Relaxed) as usize);
    }
}

#[derive(Default)]
pub struct Sweeps {
    heap: Arc<Heap>,
    /// Готовы ли связи: плечи у них с прошлого раза те же.
    ready: bool,
    parts: usize,
    jobs: usize,
    /// Ответ: импульсы строк и скорости тел.
    pub pushes: Vec<f32>,
    pub speeds: Vec<V6>,
    from: Vec<f32>,
    old: Vec<f32>,
    old_speeds: Vec<V6>,
}

impl Sweeps {
    /// Делит кучу. `places` — где её тела: единица любая.
    pub fn begin(&mut self, problem: &Problem, places: &[[i32; 3]]) {
        let mut facts = self.heap.facts.write().unwrap_or_else(PoisonError::into_inner);
        facts.layout.lay(problem, places);
        self.heap.relay.prepare(&facts.layout);
        (self.parts, self.jobs) = (facts.layout.parts, facts.layout.jobs.len());
        self.ready = false;
    }

    /// Ищет импульсы, с которыми ни одна связь не нарушена больше чем на `error` блоков в секунду, но проходов делает не больше `most`.
    /// Начинает с точек отсчёта строк; ответ — в `pushes` и `speeds`. Возвращает, сколько сделал проходов и насколько в последнем из них
    /// была нарушена худшая связь.
    pub fn run(&mut self, problem: &mut Problem, error: f32, most: u32, crew: Option<&dyn Crew>) -> (u32, f32) {
        self.from.clear();
        self.from.extend(problem.rows.iter().map(|row| row.impulse));
        self.run_from(problem, error, most, crew)
    }

    /// Пробует начать с импульсов `to`: делает от них `most` проходов и сдвигает прежний ответ к новому — ровно настолько, насколько от
    /// этого убывает ошибка.
    pub fn lean(&mut self, problem: &mut Problem, to: &[f32], most: u32, crew: Option<&dyn Crew>) -> (u32, f32) {
        std::mem::swap(&mut self.old, &mut self.pushes);
        std::mem::swap(&mut self.old_speeds, &mut self.speeds);
        self.from.clear();
        self.from.extend_from_slice(to);
        self.run_from(problem, 0.0, most, crew);
        // Ошибка вдоль прямой — парабола: наклон в начале и кривизна. Разрешённые импульсы выпуклы, поэтому и всё между двумя ответами
        // разрешено.
        let (mut slope, mut bend) = (0.0f32, 0.0f32);
        for (now, was) in self.speeds.iter().zip(&self.old_speeds) {
            for k in 0..6 {
                let by = now[k] - was[k];
                slope += was[k] * by;
                bend += by * by;
            }
        }
        for ((row, now), was) in problem.rows.iter().zip(&self.pushes).zip(&self.old) {
            let by = now - was;
            let (soft, gives) = yields(row, *was);
            slope += (gives - row.target) * by;
            bend += soft * by * by;
        }
        let part = if bend > 0.0 { (-slope / bend).clamp(0.0, 1.0) } else { 1.0 };
        self.from.clear();
        self.from.extend(self.pushes.iter().zip(&self.old).map(|(now, was)| if part < 1.0 { was + (now - was) * part } else { *now }));
        let (_, worst) = self.run_from(problem, 0.0, 1, crew);
        (most + 1, worst)
    }

    fn run_from(&mut self, problem: &mut Problem, error: f32, most: u32, crew: Option<&dyn Crew>) -> (u32, f32) {
        let heap = &self.heap;
        let give = |problem: &mut Problem, from: &mut Vec<f32>| {
            let mut facts = heap.facts.write().unwrap_or_else(PoisonError::into_inner);
            std::mem::swap(&mut facts.problem, problem);
            std::mem::swap(&mut facts.from, from);
        };
        give(problem, &mut self.from);
        *lock(&heap.goal) = Goal { error, most, time: 0, worst: 0.0, size: f32::INFINITY };
        heap.kind.store(if self.ready { START } else { PREPARE }, Relaxed);
        self.ready = true;
        heap.guests.store(0, Relaxed);
        let crew = crew.filter(|_| self.parts > 1);
        let work: Arc<dyn Work> = heap.clone();
        heap.relay.run(&**heap, || {
            if let Some(crew) = crew {
                crew.call(work.clone(), crew.hands().min(self.parts - 1).min(HANDS));
            }
        });
        if let Some(crew) = crew {
            crew.dismiss(&work);
        }
        give(problem, &mut self.from);

        self.pushes.clear();
        self.pushes.resize(problem.rows.len(), 0.0);
        for line in &heap.lines[..self.jobs] {
            let line = lock(&line.0);
            for (touch, push) in line.touches.iter().zip(&line.presses.now) {
                self.pushes[touch.first_row as usize..][..3].copy_from_slice(push);
            }
            for tie in &line.ties {
                for i in 0..tie.rows {
                    self.pushes[(tie.first_row + i as u32) as usize] = line.pulls.now[(tie.own_row + i as u32) as usize][0];
                }
            }
        }
        self.speeds.clear();
        self.speeds.resize(problem.free.len(), [0.0; 6]);
        let facts = heap.facts.read().unwrap_or_else(PoisonError::into_inner);
        for part in 0..self.parts {
            for (&body, v) in facts.layout.bodies(part).iter().zip(&lock(&heap.parts[part].0).now) {
                self.speeds[body as usize] = [v[0], v[1], v[2], v[3], v[4], v[5]];
            }
        }
        let goal = lock(&heap.goal);
        (goal.time, goal.worst)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Мимо холостых опор проходят, не считая их до конца. Это верно, только если и весь счёт не сменил бы у них ни бита.
    #[test]
    fn an_idle_touch_changes_nothing() {
        let mut seed = 5u32;
        let mut any = |size: f32| {
            seed = seed.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
            ((seed >> 8) as f32 / (1 << 23) as f32 - 1.0) * size
        };
        let (mut idle, mut busy) = (0, 0);
        for round in 0..20_000 {
            // тела от килограмма до сотен тонн, стоящие и летящие; у каждой четвёртой опоры второе тело — рельеф
            let scale = [1.0, 0.01, 1e-4][round % 3];
            let mut arm = |real: bool| wide(&[0; 6].map(|_| if real { any(scale) } else { 0.0 }));
            let there = round % 4 != 0;
            let touch = Touch {
                norm: [arm(true), arm(there)],
                side: [[arm(true), arm(true)], [arm(there), arm(there)]],
                aside: [any(scale), any(scale)],
                ease: 1.0 + any(0.9),
                hold: [2.0, any(0.5), 2.0],
                slip: 0.5,
                target: [any(1.0), any(1.0), any(1.0)],
                rub: any(1.0).abs(),
                soft: any(0.01).abs(),
                high: f32::INFINITY,
                ..Touch::default()
            };
            let fast = [0.0, 1e-30, 1.0, 1e4][round % 4];
            let mut free = |real: bool| wide(&[0; 6].map(|_| if real { any(fast) } else { -0.0 }));
            let was = [free(true), free(there)];
            let along = speed([&touch.norm[0], &touch.norm[1]], &was[0], &was[1]);
            let (mut now, mut push) = (was, [0.0; 3]);
            let [one, two] = &mut now;
            let error = fix(&touch, along, one, two, &mut push);
            if along < touch.target[0] {
                busy += 1;
                continue;
            }
            idle += 1;
            let bits = |v: &[V8; 2]| v.map(|v| v.map(f32::to_bits));
            assert_eq!((bits(&now), push.map(f32::to_bits), error), (bits(&was), [0; 3], 0.0), "{along} {touch:?}");
        }
        assert!(idle > 5000 && busy > 5000, "{idle} {busy}");
    }
}
