//! Свободное вращение: тело, которого никто не держит, кувыркается само, а момент импульса и энергия остаются прежними.
//!
//! Даже без сил скорость вращения всё время меняется: момент импульса стоит на месте, а тело под ним поворачивается. [`steady`] ищет
//! постоянную скорость, с которой тело за то же время придёт туда же. Ряд до куба времени попадает почти в цель, а остаток убирает
//! маленький поворот, который возвращает телу его энергию.
//!
//! Без этого длинный брус разгонялся сам: на 82% за двадцать секунд. Поправка энергией не дешёвый приём, а лучший из известных: у Бусса
//! (Journal of Computational Physics, 2000) третий порядок с ней обошёл четвёртый без неё. У него она стоит решения матричного
//! уравнения, здесь — одного деления: поворот берётся кратчайший, вдоль той оси, вокруг которой энергия меняется быстрее всего.

use solver::small::{add3, cross, dot3, scaled, sub3, V3};

/// Поворот за шаг, радиан, меньше которого хватает и простой оценки: её ошибка — его куб.
const SLIGHT: f32 = 1e-3;
/// Поправка на угол `d` оставляет от ошибки энергии долю не больше `d²`, умноженного на отношение моментов инерции. Когда и она меньше
/// этого, следующей поправлять уже нечего.
const CLOSE: f32 = 1e-7;
/// Больше поправок не делаем; обычно хватает одной.
const ROUNDS: u32 = 5;

/// Скорость вращения к середине `time`. Моменты инерции и `spin` — в главных осях тела, какими они были в начале.
pub(crate) fn midway(moments: &V3, spin: &V3, time: f32) -> V3 {
    let momentum = [0, 1, 2].map(|k| spin[k] * moments[k]);
    let pull = cross(&momentum, spin);
    add3(spin, &[0, 1, 2].map(|k| pull[k] / moments[k] * time * 0.5))
}

/// Постоянная скорость вращения, которая за `time` приведёт тело туда же, куда свободное кувыркание со `spin`. Оси — как у [`midway`].
pub(crate) fn steady(moments: &V3, spin: &V3, time: f32) -> V3 {
    let swing = dot3(spin, spin) * time * time;
    if swing < SLIGHT * SLIGHT {
        return midway(moments, spin, time);
    }
    // от массы тела путь не зависит, а числа без неё не вырастают
    let most = moments[0].max(moments[1]).max(moments[2]);
    let moments = moments.map(|m| m / most);
    let least = moments[0].min(moments[1]).min(moments[2]);
    let own = |v: V3| [v[0] / moments[0], v[1] / moments[1], v[2] / moments[2]];

    // за единицу времени — весь шаг: скорости становятся углами
    let w = scaled(spin, time);
    let momentum = [0, 1, 2].map(|k| w[k] * moments[k]);
    let pull = cross(&momentum, &w);
    let first = own(pull);
    let second = add3(&cross(&w, &first), &own(sub3(&cross(&momentum, &first), &cross(&w, &pull))));
    // повороты не складываются: последнее слагаемое — плата за их порядок (ряд Магнуса)
    let own_way = add3(&scaled(&first, 0.5), &add3(&scaled(&second, 1.0 / 6.0), &scaled(&cross(&first, &w), 1.0 / 12.0)));
    let mut angle = add3(&w, &own_way);

    let reach = dot3(&own_way, &own_way);
    for _ in 0..ROUNDS {
        // тот же момент импульса в осях повернувшегося тела и насколько от этого выросла удвоенная энергия; разность квадратов берётся
        // произведением: вычитать две почти равные энергии `f32` не хватает точности
        let shift = turned_back(&angle, &momentum);
        let there = add3(&momentum, &shift);
        let gain = dot3(&shift, &own(add3(&momentum, &there)));
        let slope = cross(&own(there), &there);
        let steep = dot3(&slope, &slope);
        // у вращения вокруг главной оси энергия на краю: поворотом её не вернуть, да и терять там нечего
        if !(gain * gain < 4.0 * steep * reach) {
            break;
        }
        // поправлять надо и самую малость: у ошибки шага один и тот же знак, и за минуту она накопилась бы
        let fix = scaled(&slope, -0.5 * gain / steep);
        angle = add3(&angle, &add3(&fix, &scaled(&cross(&angle, &fix), 0.5)));
        if dot3(&fix, &fix) < CLOSE * least {
            break;
        }
    }
    scaled(&angle, 1.0 / time)
}

/// Насколько изменятся координаты вектора в осях тела, когда оно повернётся на `angle`.
fn turned_back(angle: &V3, v: &V3) -> V3 {
    let s = dot3(angle, angle);
    let sine = 1.0 - s * (1.0 / 6.0 - s * (1.0 / 120.0 - s * (1.0 / 5040.0 - s / 362_880.0)));
    let bend = 0.5 - s * (1.0 / 24.0 - s * (1.0 / 720.0 - s * (1.0 / 40_320.0 - s / 3_628_800.0)));
    let once = cross(v, angle);
    add3(&scaled(&once, sine), &scaled(&cross(&once, angle), bend))
}

#[cfg(test)]
mod tests {
    use super::*;
    use kernel::check::Random;

    type W = [f64; 3];

    fn cross64(a: &W, b: &W) -> W {
        [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
    }

    /// Куда свободное тело повернётся на самом деле: столбцы — его оси. Уравнения Эйлера мелкими шагами в `f64`.
    fn truth(moments: &W, spin: &W, time: f64) -> [W; 3] {
        // состояние: скорость в осях тела и сами оси
        type State = [W; 4];
        let rate = |s: &State| -> State {
            let w = s[0];
            let l = [0, 1, 2].map(|k| moments[k] * w[k]);
            let pull = cross64(&l, &w);
            let world = [0, 1, 2].map(|i| s[1][i] * w[0] + s[2][i] * w[1] + s[3][i] * w[2]);
            [[0, 1, 2].map(|k| pull[k] / moments[k]), cross64(&world, &s[1]), cross64(&world, &s[2]), cross64(&world, &s[3])]
        };
        let along = |s: &State, by: &State, h: f64| -> State { [0, 1, 2, 3].map(|n| [0, 1, 2].map(|i| s[n][i] + by[n][i] * h)) };
        let mut s: State = [*spin, [1.0, 0.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0]];
        let count = 200;
        let h = time / count as f64;
        for _ in 0..count {
            let a = rate(&s);
            let b = rate(&along(&s, &a, h / 2.0));
            let c = rate(&along(&s, &b, h / 2.0));
            let d = rate(&along(&s, &c, h));
            s = [0, 1, 2, 3].map(|n| [0, 1, 2].map(|i| s[n][i] + h / 6.0 * (a[n][i] + 2.0 * b[n][i] + 2.0 * c[n][i] + d[n][i])));
        }
        [s[1], s[2], s[3]]
    }

    fn turned(angle: &V3, v: &V3) -> V3 {
        add3(v, &turned_back(&scaled(angle, -1.0), v))
    }

    /// Случайное тело: брус со сторонами от 1 до 100.
    fn beam(r: &mut Random) -> (V3, V3) {
        let side = [0; 3].map(|_| 10f64.powf(r.signed() + 1.0) as f32);
        let [a, b, c] = side.map(|s| s * s);
        let spin = [r.signed(), r.signed(), r.signed()].map(|c| c as f32);
        ([(b + c) * 700.0, (a + c) * 700.0, (a + b) * 700.0], spin)
    }

    #[test]
    fn a_step_ends_where_the_body_really_turns() {
        let mut r = Random::new(17);
        let mut worst = [0.0f64; 4];
        for case in 0..4000 {
            let (moments, way) = beam(&mut r);
            for (n, swing) in [0.02f32, 0.1, 0.25, 0.5].into_iter().enumerate() {
                let time = 0.0125;
                let spin = scaled(&way, swing / time / dot3(&way, &way).sqrt());
                let real = truth(&moments.map(f64::from), &spin.map(f64::from), time as f64);
                let angle = scaled(&steady(&moments, &spin, time), time);
                for k in 0..3 {
                    let mut axis = [0.0; 3];
                    axis[k] = 1.0;
                    let found = turned(&angle, &axis);
                    let off = (0..3).map(|i| (found[i] as f64 - real[k][i]).powi(2)).sum::<f64>().sqrt();
                    worst[n] = worst[n].max(off);
                }
                // энергия та же, сколько бы тело ни повернулось
                let momentum = [0, 1, 2].map(|k| moments[k] * spin[k]);
                let there = add3(&momentum, &turned_back(&angle, &momentum));
                let energy = |l: &V3| (0..3).map(|k| l[k] as f64 * l[k] as f64 / moments[k] as f64).sum::<f64>();
                let gain = energy(&there) / energy(&momentum) - 1.0;
                assert!(gain.abs() < 2e-5, "случай {case}, {swing} рад: энергия изменилась на {gain:.2e}, моменты {moments:?}, скорость {spin:?}");
            }
        }
        eprintln!("ошибка поворота, рад, при 0,02 / 0,1 / 0,25 / 0,5 рад за шаг: {worst:?}");
        assert!(worst[0] < 1e-6 && worst[1] < 5e-5 && worst[2] < 1e-3 && worst[3] < 1.5e-2);
    }

    #[test]
    fn a_steady_spin_stays_as_it_is() {
        let moments = [100.0, 40.0, 70.0];
        for k in 0..3 {
            let mut spin = [0.0; 3];
            spin[k] = 9.0;
            assert_eq!(steady(&moments, &spin, 0.0125), spin);
        }
        // и у шара, как его ни крути
        let spin = [3.0, -5.0, 2.0];
        let found = steady(&[50.0; 3], &spin, 0.0125);
        assert!((0..3).all(|i| (found[i] - spin[i]).abs() < 1e-5), "{found:?}");
        assert_eq!(steady(&moments, &[0.0; 3], 0.0125), [0.0; 3]);
    }
}
