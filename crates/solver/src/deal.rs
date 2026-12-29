//! Раздача: кому из тех, кто тянет, сколько тянуть.
//!
//! Двигателей обычно больше, чем направлений, в которые нужно тянуть, у каждого свои пределы, и способов дать одну и ту же силу не счесть. Берётся
//! самый ровный: каждый работает одинаковой долей своих сил, а лишние молчат. Не хватает сил на всё — уступает то, что менее важно.
//!
//! ```text
//! min  Σ push²/(2·heft) + Σ ((need − given)·keen)²/(2·soft),   given = Σ line·push,   low ≤ push ≤ high
//! ```
//!
//! Сколько бы ни было двигателей, неизвестных шесть: `push = clamp(heft·line·z, low, high)`, и найти надо только `z`. Сначала — догадка, будто
//! пределов нет ни у кого. То, что она дала бы с пределами, — ответ на другую, соседнюю задачу. От неё к нужной идут по прямой: пока никто не упёрся и
//! никого не отпустило, `z` меняется ровно, а на каждом таком месте поворачивает. Путь всегда ведёт вперёд, поэтому и кругов на нём нет, а поворотов
//! обычно меньше, чем двигателей.
//!
//! Считается в `f64`: важность направлений разнится в тысячи раз, и у `f32` на это не хватило бы знаков.

use crate::small::{push6, V6};

type W6 = [f64; 6];

/// Тот, кто тянет.
#[derive(Clone, Copy, Debug)]
pub struct Hand {
    /// Что даёт единица его силы.
    pub line: V6,
    /// Сколько он берёт на себя рядом с другими.
    pub heft: f32,
    pub low: f32,
    pub high: f32,
    /// Ответ.
    pub push: f32,
    stand: Stand,
}

/// Упёрся ли он в предел.
#[derive(Clone, Copy, PartialEq, Debug)]
enum Stand {
    Low,
    Free,
    High,
}

/// Насколько дорого тянуть по сравнению с тем, чтобы не дотянуть. Меньше нельзя: в споре важного с неважным `f64` не хватило бы знаков.
const SOFT: f64 = 1e-9;
/// Такой доли пути не жаль: это уже округление.
const CLOSE: f64 = 1e-9;

impl Hand {
    pub fn new(line: V6, heft: f32, low: f32, high: f32) -> Hand {
        Hand { line, heft, low, high, push: 0.0, stand: Stand::Free }
    }

    /// Упёрся в свой предел: больше (или меньше) он дать не может.
    pub fn spent(&self) -> bool {
        self.stand != Stand::Free
    }

    fn wide(&self) -> W6 {
        self.line.map(|c| c as f64)
    }

    /// Сколько он тянул бы, не будь у него пределов.
    fn wish(&self, z: &W6) -> f64 {
        self.heft as f64 * dot(&self.wide(), z)
    }

    fn settle(&mut self, z: &W6) {
        self.push = match self.stand {
            Stand::Low => self.low,
            Stand::Free => (self.wish(z) as f32).max(self.low).min(self.high),
            Stand::High => self.high,
        };
    }

    /// Дойдёт ли он до своего предела или от него, если сила его меняется на `rate` за весь путь: на какой доле пути и что тогда.
    fn turns(&self, z: &W6, rate: f64) -> Option<(f64, Stand)> {
        let (edge, next) = match self.stand {
            Stand::Free if rate > 0.0 => (self.high, Stand::High),
            Stand::Free if rate < 0.0 => (self.low, Stand::Low),
            Stand::High if rate < 0.0 && self.low < self.high => (self.high, Stand::Free),
            Stand::Low if rate > 0.0 && self.low < self.high => (self.low, Stand::Free),
            _ => return None,
        };
        Some((((edge as f64 - self.wish(z)) / rate).max(0.0), next))
    }
}

/// Делит `need` между `hands` и говорит, сколько они дадут вместе. `keen` — насколько важно каждое направление.
pub fn deal(hands: &mut [Hand], need: &V6, keen: &V6) -> V6 {
    let need = need.map(|c| c as f64);
    let mut matrix = [[0.0; 6]; 6];
    hands.iter().for_each(|hand| square(&mut matrix, &hand.wide(), hand.heft as f64));
    let whole = (0..6).map(|k| matrix[k][k]).sum::<f64>().max(f64::MIN_POSITIVE);
    let soft = keen.map(|keen| SOFT * whole / (keen as f64 * keen as f64));
    (0..6).for_each(|k| matrix[k][k] += soft[k]);

    let mut z = solve(matrix, &need);
    let mut left = need;
    (0..6).for_each(|k| left[k] -= soft[k] * z[k]);
    for hand in hands.iter_mut() {
        let wish = hand.wish(&z);
        if wish < hand.low as f64 || wish > hand.high as f64 {
            hand.stand = if wish < hand.low as f64 { Stand::Low } else { Stand::High };
            square(&mut matrix, &hand.wide(), -hand.heft as f64);
        } else {
            hand.stand = Stand::Free;
        }
        add(&mut left, &hand.wide(), -wish.max(hand.low as f64).min(hand.high as f64));
    }

    let mut rest = 1.0;
    for _ in 0..8 * hands.len() {
        if rest * dot(&left, &left).sqrt() <= CLOSE * dot(&need, &need).sqrt() {
            break;
        }
        let step = solve(matrix, &left.map(|c| c * rest));
        let mut first = (1.0, None);
        for (i, hand) in hands.iter().enumerate() {
            if let Some((part, next)) = hand.turns(&z, hand.wish(&step)).filter(|(part, _)| *part < first.0) {
                first = (part, Some((i, next)));
            }
        }
        let (part, turn) = first;
        add(&mut z, &step, part);
        rest *= 1.0 - part;
        let Some((i, next)) = turn else { break };
        let hand = &mut hands[i];
        square(&mut matrix, &hand.wide(), if next == Stand::Free { hand.heft as f64 } else { -hand.heft as f64 });
        hand.stand = next;
    }
    let mut given = [0.0; 6];
    for hand in hands {
        hand.settle(&z);
        push6(&mut given, &hand.line, hand.push);
    }
    given
}

fn dot(a: &W6, b: &W6) -> f64 {
    (0..6).fold(0.0, |sum, k| sum + a[k] * b[k])
}

fn add(to: &mut W6, a: &W6, by: f64) {
    (0..6).for_each(|k| to[k] += a[k] * by);
}

/// `to += by·a·aᵀ`, нижний треугольник.
fn square(to: &mut [W6; 6], a: &W6, by: f64) {
    (0..6).for_each(|i| (0..=i).for_each(|j| to[i][j] += by * a[i] * a[j]));
}

/// Решает уравнение с положительной матрицей, данной нижним треугольником: разложение Холецкого.
fn solve(mut matrix: [W6; 6], right: &W6) -> W6 {
    for j in 0..6 {
        for i in j..6 {
            let rest = (0..j).fold(matrix[i][j], |rest, k| rest - matrix[i][k] * matrix[j][k]);
            matrix[i][j] = if i == j { rest.max(f64::MIN_POSITIVE).sqrt() } else { rest / matrix[j][j] };
        }
    }
    let mut x = *right;
    for i in 0..6 {
        x[i] = (0..i).fold(x[i], |rest, k| rest - matrix[i][k] * x[k]) / matrix[i][i];
    }
    for i in (0..6).rev() {
        x[i] = (i + 1..6).fold(x[i], |rest, k| rest - matrix[k][i] * x[k]) / matrix[i][i];
    }
    x
}
