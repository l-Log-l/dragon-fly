//! Переход между целыми координатами и `f32` и своя тригонометрия: системная отличается на разных платформах.

use kernel::fixed::Point;
use kernel::rot::{Mat3, Quat, ROT};
use solver::small::{dot3, scaled, V3};

/// 2⁻³²
const FINE: f32 = 1.0 / 4_294_967_296.0;
/// 2³²
const COARSE: f32 = 4_294_967_296.0;
const TURN: f32 = 1.0 / (1u32 << ROT) as f32;

/// Разность координат → блоки. Саму координату так переводить нельзя: у края мира `f32` не различает и блока.
#[inline]
pub fn blocks(v: i64) -> f32 {
    v as f32 * FINE
}

#[inline]
pub fn blocks3(v: Point) -> V3 {
    v.map(blocks)
}

/// Блоки → координата. Дальше 2³¹ блоков не бывает: число упирается в край.
#[inline]
pub fn fine(v: f32) -> i64 {
    (v * COARSE) as i64
}

#[inline]
pub fn unit(v: i32) -> f32 {
    v as f32 * TURN
}

/// Столбцы матрицы: оси тела в осях мира.
pub fn columns(m: &Mat3) -> [V3; 3] {
    [0, 1, 2].map(|k| [unit(m.m[0][k]), unit(m.m[1][k]), unit(m.m[2][k])])
}

/// Вектор тела → вектор мира.
#[inline]
pub fn turned(axes: &[V3; 3], v: &V3) -> V3 {
    [0, 1, 2].map(|i| axes[0][i] * v[0] + axes[1][i] * v[1] + axes[2][i] * v[2])
}

/// Тот же вектор, но не длиннее `most`. «Не число» в нём становится нулём.
pub fn tamed(v: &V3, most: f32) -> V3 {
    if dot3(v, v).sqrt() <= most {
        return *v;
    }
    // квадраты больших чисел не помещаются в `f32`
    let v = v.map(|c| if c.is_nan() { 0.0 } else { c.clamp(-1e18, 1e18) });
    let size = dot3(&v, &v).sqrt();
    if size > most {
        scaled(&v, most / size)
    } else {
        v
    }
}

/// Поворот на вектор `angle` (ось, умноженная на угол). Больше двух радиан за раз не поворачивает: ряд дальше неточен.
pub fn turn_by(angle: &V3) -> Quat {
    let half = tamed(angle, 2.0).map(|c| (c * 0.5 * (1u32 << ROT) as f32) as i32);
    Quat::turn(half)
}

pub fn conjugate(q: &Quat) -> Quat {
    Quat { x: -q.x, y: -q.y, z: -q.z, w: q.w }
}

pub const PI: f32 = std::f32::consts::PI;

/// Угол вектора `(x, y)`, ошибка меньше 1e-6.
pub fn atan2(y: f32, x: f32) -> f32 {
    let (ax, ay) = (x.abs(), y.abs());
    if ax == 0.0 && ay == 0.0 {
        return 0.0;
    }
    let steep = ay > ax;
    let mut t = if steep { ax / ay } else { ay / ax };
    // arctan t = π/6 + arctan((t√3 − 1)/(t + √3)): остаётся |t| ≤ tan 15°, где ряд короткий
    let shifted = t > 0.267_949_2;
    if shifted {
        t = (t * 1.732_050_8 - 1.0) / (t + 1.732_050_8);
    }
    let s = t * t;
    let mut angle = t * (1.0 - s * (1.0 / 3.0 - s * (1.0 / 5.0 - s * (1.0 / 7.0 - s * (1.0 / 9.0 - s / 11.0)))));
    if shifted {
        angle += PI / 6.0;
    }
    if steep {
        angle = PI / 2.0 - angle;
    }
    if x < 0.0 {
        angle = PI - angle;
    }
    if y < 0.0 {
        -angle
    } else {
        angle
    }
}

/// `1 − e⁻ˣ` при `x ≥ 0`, точно и у самого нуля.
pub fn fading(x: f32) -> f32 {
    let (mut x, mut halves) = (x.clamp(0.0, 64.0), 0);
    while x > 0.25 {
        x *= 0.5;
        halves += 1;
    }
    let mut lost = x * (1.0 - x / 2.0 * (1.0 - x / 3.0 * (1.0 - x / 4.0 * (1.0 - x / 5.0 * (1.0 - x / 6.0)))));
    for _ in 0..halves {
        lost *= 2.0 - lost;
    }
    lost
}

/// Синус угла не больше четверти оборота.
pub fn sine(x: f32) -> f32 {
    let s = x * x;
    x * (1.0 - s / 6.0 * (1.0 - s / 20.0 * (1.0 - s / 42.0 * (1.0 - s / 72.0 * (1.0 - s / 110.0)))))
}

/// Главные оси и моменты симметричного тензора `xx, yy, zz, yz, zx, xy`. Оси — правая тройка.
pub fn principal(t: [f32; 6]) -> ([V3; 3], V3) {
    let mut a = [[t[0], t[5], t[4]], [t[5], t[1], t[3]], [t[4], t[3], t[2]]];
    let mut v = [[1.0f32, 0.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0]]; // v[k] — ось k
    for _ in 0..12 {
        let mut done = true;
        for (p, q) in [(0, 1), (0, 2), (1, 2)] {
            if a[p][q].abs() <= 1e-9 * (a[p][p].abs() + a[q][q].abs()) {
                continue;
            }
            done = false;
            // поворот в плоскости p, q, который убирает a[p][q]
            let theta = (a[q][q] - a[p][p]) / (2.0 * a[p][q]);
            let t = (if theta >= 0.0 { 1.0 } else { -1.0 }) / (theta.abs() + (theta * theta + 1.0).sqrt());
            let c = 1.0 / (t * t + 1.0).sqrt();
            let s = t * c;
            for k in 0..3 {
                let (x, y) = (a[k][p], a[k][q]);
                a[k][p] = c * x - s * y;
                a[k][q] = s * x + c * y;
            }
            for k in 0..3 {
                let (x, y) = (a[p][k], a[q][k]);
                a[p][k] = c * x - s * y;
                a[q][k] = s * x + c * y;
            }
            for k in 0..3 {
                let (x, y) = (v[p][k], v[q][k]);
                v[p][k] = c * x - s * y;
                v[q][k] = s * x + c * y;
            }
        }
        if done {
            break;
        }
    }
    (v, [a[0][0], a[1][1], a[2][2]])
}

#[cfg(test)]
mod tests {
    use super::*;
    use solver::small::{cross, dot3};

    #[test]
    fn decay_and_sine_match_the_system_ones() {
        for i in 0..200_000 {
            // от миллионных долей до пятидесяти
            let x = 10f64.powf(i as f64 / 200_000.0 * 7.7 - 6.0) as f32;
            let want = -(-(x as f64)).exp_m1();
            assert!((fading(x) as f64 / want - 1.0).abs() < 1e-6, "{x}: {} и {want}", fading(x));
            let angle = i as f32 / 200_000.0 * PI / 2.0;
            assert!((sine(angle) as f64 - (angle as f64).sin()).abs() < 1e-6, "{angle}: {}", sine(angle));
        }
        assert!(fading(0.0) == 0.0 && fading(f32::INFINITY) == 1.0);
    }

    #[test]
    fn angle_matches_the_system_one() {
        for i in 0..100_000 {
            let a = i as f64 * 0.0001 * std::f64::consts::PI - 3.0;
            let (x, y) = ((a.cos() * 3.0) as f32, (a.sin() * 3.0) as f32);
            let want = (y as f64).atan2(x as f64);
            assert!((atan2(y, x) as f64 - want).abs() < 1e-6, "{x} {y}: {} и {want}", atan2(y, x));
        }
        assert_eq!(atan2(0.0, -1.0), PI);
    }

    #[test]
    fn principal_axes_rebuild_the_tensor() {
        for i in 0..1000 {
            let r = |k: u32| ((i * 7919 + k as usize * 104_729) % 2003) as f32 / 1001.5 - 1.0;
            let t = [5.0 + r(0), 6.0 + r(1), 7.0 + r(2), r(3), r(4), r(5)];
            let (axes, m) = principal(t);
            let full = |a: usize, b: usize| (0..3).map(|k| axes[k][a] * axes[k][b] * m[k]).sum::<f32>();
            let got = [full(0, 0), full(1, 1), full(2, 2), full(1, 2), full(2, 0), full(0, 1)];
            for k in 0..6 {
                assert!((got[k] - t[k]).abs() < 1e-5, "{t:?} → {got:?}");
            }
            assert!(dot3(&cross(&axes[0], &axes[1]), &axes[2]) > 0.999);
        }
    }
}
