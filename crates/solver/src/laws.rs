//! Законы, которым обязан подчиняться любой ответ решателя. Считаются отдельно, дробными двойной точности, прямо по
//! условию задачи: ошибка в решателе не может спрятаться в проверке.
//!
//! * **Свидетельство.** Любая пара «скорости и импульсы» — точное решение какой-то задачи. Проверка находит ближайшую такую
//!   задачу к заданной и говорит, насколько они различаются: свободные скорости тел — на `imbalance`, желаемые скорости
//!   связей — на `miss`, обе в блоках в секунду. Ноль — решение точное.
//! * **Разрешённые импульсы.** Опора не тянет, а липкая тянет не сильнее своего предела; трение не больше предела, мотор не
//!   сильнее своей силы.
//! * **Действие равно противодействию.** Связь между телами не меняет их общего импульса.
//! * **Энергия.** Связи без желаемой скорости не разгоняют.

use crate::problem::{Allowed, Problem};
use crate::small::V6;

/// Что показала проверка. Энергии — в джоулях, скорости — в блоках в секунду.
#[derive(Clone, Copy, Debug, Default)]
pub struct Verdict {
    /// Насколько худшее тело движется не так, как велят импульсы.
    pub imbalance: f64,
    /// Насколько скорость худшей связи не та, что отвечает её импульсу.
    pub miss: f64,
    /// Ошибка, неизбежная при записи этих же чисел в `f32`.
    pub grain: f64,
    /// Энергия до связей, после связей и работа, которую вправе совершить сами связи.
    pub energy_before: f64,
    pub energy_after: f64,
    pub allowance: f64,
}

impl Verdict {
    pub fn error(&self) -> f64 {
        self.imbalance.max(self.miss)
    }
}

fn dot(a: &V6, b: &V6) -> f64 {
    (0..6).map(|i| a[i] as f64 * b[i] as f64).sum()
}

/// Проверяет скорости `y` и импульсы `push` строк. `masses` — `1/√m` тел.
pub fn judge(problem: &Problem, masses: &[f32], y: &[V6]) -> Verdict {
    let mut verdict = Verdict::default();
    let mut slope: Vec<[f64; 6]> = Vec::with_capacity(y.len());
    let mut sizes = Vec::with_capacity(y.len());
    for (now, free) in y.iter().zip(&problem.free) {
        slope.push([0, 1, 2, 3, 4, 5].map(|i| now[i] as f64 - free[i] as f64));
        sizes.push(dot(now, now).sqrt() + dot(free, free).sqrt());
        verdict.energy_before += dot(free, free) / 2.0;
        verdict.energy_after += dot(now, now) / 2.0;
    }
    for group in &problem.groups {
        let count = group.count as usize;
        let rows = &problem.rows[group.first_row as usize..][..group.rows as usize];
        let arms = &problem.arms[group.first_arm as usize..][..rows.len() * count];
        // чего не хватает скорости каждой строки, чтобы её импульс был именно таким
        let mut short = [0.0f64; 6];
        for (i, row) in rows.iter().enumerate() {
            let push = row.push as f64;
            let mut speed = 0.0;
            for k in 0..count {
                let body = group.bodies[k] as usize;
                let arm = &arms[i * count + k];
                speed += dot(arm, &y[body]);
                sizes[body] += push.abs() * dot(arm, arm).sqrt();
                for c in 0..6 {
                    slope[body][c] -= push * arm[c] as f64;
                }
            }
            short[i] = row.target as f64 - speed - (push - row.impulse as f64) / row.stiffness as f64;
            // импульс записан с округлением, а жёсткость переводит его в скорость
            verdict.grain = verdict.grain.max((push.abs() + row.impulse.abs() as f64) / row.stiffness as f64 * f32::EPSILON as f64);
            // работа связи = импульс × скорость строки; скорость строки = b + (λ − γ)/D
            let from_memory = row.impulse as f64 * row.impulse as f64 / (4.0 * row.stiffness as f64);
            verdict.allowance += from_memory + (push * row.target as f64).max(0.0);
        }
        let bounded = |i: usize, low: f64, high: f64| {
            let push = rows[i].push as f64;
            // у нижнего предела связь вправе быть быстрее, чем хочет, у верхнего — медленнее
            if push <= low {
                short[i].max(0.0)
            } else if push >= high {
                (-short[i]).max(0.0)
            } else {
                short[i].abs()
            }
        };
        match group.allowed {
            Allowed::Contact { .. } => {
                let grip = group.allowed.grip();
                verdict.miss = verdict.miss.max(bounded(0, rows[0].low as f64, rows[0].high as f64));
                let (x, z) = (rows[1].push as f64, rows[2].push as f64);
                let size = x.hypot(z);
                let mut away = short[1].hypot(short[2]);
                if grip == 0.0 {
                    away = 0.0;
                } else if size >= grip as f64 * (1.0 - 1e-6) {
                    // на пределе разрешено проскальзывать, но только против импульса
                    let along = ((short[1] * x + short[2] * z) / size).max(0.0);
                    let across = (short[1] - along * x / size).hypot(short[2] - along * z / size);
                    // то же расхождение можно убрать и с другой стороны: повернуть импульс по скольжению
                    let slide = short[1].hypot(short[2]).max(f64::MIN_POSITIVE);
                    let turned = (x - size * short[1] / slide).hypot(z - size * short[2] / slide);
                    let mobility: f64 = arms[count..].iter().map(|a| dot(a, a)).sum::<f64>() / 2.0;
                    away = across.min(turned * mobility);
                }
                verdict.miss = verdict.miss.max(away);
            }
            Allowed::Ranges => {
                for (i, row) in rows.iter().enumerate() {
                    verdict.miss = verdict.miss.max(bounded(i, row.low as f64, row.high as f64));
                }
            }
        }
    }
    for i in 0..y.len() {
        let size: f64 = slope[i].iter().map(|c| c * c).sum();
        verdict.imbalance = verdict.imbalance.max(size.sqrt() * masses[i] as f64);
        verdict.grain = verdict.grain.max(sizes[i] * masses[i] as f64 * f32::EPSILON as f64);
    }
    verdict
}

/// Насколько найденные импульсы выходят за разрешённое (в долях наибольшего импульса связи).
pub fn outside(problem: &Problem) -> f64 {
    let mut worst = 0.0f64;
    for group in &problem.groups {
        let rows = &problem.rows[group.first_row as usize..][..group.rows as usize];
        let size = rows.iter().map(|r| (r.push as f64).abs()).fold(1e-30, f64::max);
        match group.allowed {
            Allowed::Contact { .. } => {
                let grip = group.allowed.grip();
                worst = worst.max((rows[0].low as f64 - rows[0].push as f64) / size).max((rows[0].push as f64 - rows[0].high as f64) / size);
                worst = worst.max(((rows[1].push as f64).hypot(rows[2].push as f64) - grip as f64) / size);
            }
            Allowed::Ranges => {
                for row in rows {
                    worst = worst.max((row.low as f64 - row.push as f64) / size).max((row.push as f64 - row.high as f64) / size);
                }
            }
        }
    }
    worst
}
