//! Коробка тела в мире и просвет между двумя такими.
//!
//! Пока тела вместе не прошли просвет, коснуться им нечем, и искать незачем. В груде так живёт половина пар: сосед через одного рядом, но не
//! вплотную.

use crate::math::{blocks3, columns};
use kernel::fixed::{add, sub, Point, UNITS};
use kernel::rot::Frame;
use solver::small::{dot3, V3};

/// Коробка всех форм тела, повёрнутая вместе с ним.
#[derive(Clone, Copy)]
pub(crate) struct Case {
    middle: Point,
    axes: [V3; 3],
    /// Половины размеров, блоков.
    half: V3,
}

impl Case {
    /// `bounds` — как в [`crate::body::Body::bounds`].
    pub fn new(bounds: &[i32; 6], frame: &Frame) -> Case {
        let twice = frame.axes.apply_units([0, 1, 2].map(|i| bounds[i] + bounds[i + 3]));
        Case {
            middle: add(frame.at, twice.map(|c| c >> 1)),
            axes: columns(&frame.axes),
            half: [0, 1, 2].map(|i| (bounds[i + 3] - bounds[i]) as f32 / (2 * UNITS) as f32),
        }
    }

    /// Ближе этого, блоков, ни одна точка одной коробки к другой не лежит. Меньше нуля — просвета между ними не видно.
    ///
    /// Коробки разделены, если их тени не встречаются на какой-нибудь из пятнадцати осей: трёх осей одной, трёх другой и девяти поперёк них.
    pub fn apart(&self, other: &Case) -> f32 {
        let way = blocks3(sub(self.middle, other.middle));
        let (one, two) = (&self.half, &other.half);
        // оси первой в осях второй
        let turn = other.axes.map(|b| self.axes.map(|a| dot3(&b, &a)));
        let size = turn.map(|row| row.map(f32::abs));
        let along = other.axes.map(|b| dot3(&way, &b));
        let mut best = f32::NEG_INFINITY;
        for i in 0..3 {
            best = best.max(along[i].abs() - two[i] - dot3(&size[i], one));
            best = best.max(dot3(&way, &self.axes[i]).abs() - one[i] - (size[0][i] * two[0] + size[1][i] * two[1] + size[2][i] * two[2]));
        }
        for i in 0..3 {
            let (p, q) = ((i + 1) % 3, (i + 2) % 3);
            for k in 0..3 {
                let (r, s) = ((k + 1) % 3, (k + 2) % 3);
                let across = 1.0 - turn[i][k] * turn[i][k];
                // почти параллельные рёбра общей поперечной не имеют, да она им и не нужна
                if across > 1e-3 {
                    let gap = (turn[p][k] * along[q] - turn[q][k] * along[p]).abs() - (two[p] * size[q][k] + two[q] * size[p][k] + one[r] * size[i][s] + one[s] * size[i][r]);
                    best = best.max(gap / across.sqrt());
                }
            }
        }
        // у больших тел `f32` ошибается заметнее
        best - 2e-6 * (way[0].abs() + way[1].abs() + way[2].abs() + one[0] + one[1] + one[2] + two[0] + two[1] + two[2])
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::math::turn_by;
    use kernel::fixed::BLOCK;
    use kernel::rot::{Pose, Quat};

    /// Свой счётчик случайного: одинаков везде.
    struct Dice(u64);
    impl Dice {
        fn roll(&mut self) -> f32 {
            self.0 = self.0.wrapping_mul(6_364_136_223_846_793_005).wrapping_add(1_442_695_040_888_963_407);
            (self.0 >> 40) as f32 / (1u64 << 24) as f32
        }
        fn within(&mut self, most: f32) -> f32 {
            (self.roll() * 2.0 - 1.0) * most
        }
    }

    /// Точки поверхности коробки, в блоках от нуля тела.
    fn skin(bounds: &[i32; 6], steps: i32) -> Vec<V3> {
        let mut points = Vec::new();
        for x in 0..=steps {
            for y in 0..=steps {
                for z in 0..=steps {
                    if [x, y, z].iter().any(|c| *c == 0 || *c == steps) {
                        let at = [x, y, z];
                        points.push([0, 1, 2].map(|i| (bounds[i] as f32 + (bounds[i + 3] - bounds[i]) as f32 * at[i] as f32 / steps as f32) / UNITS as f32));
                    }
                }
            }
        }
        points
    }

    fn frame(dice: &mut Dice, far: f32) -> Frame {
        let at = [0; 3].map(|_| (dice.within(far) as f64 * BLOCK as f64) as i64);
        let rot = turn_by(&[0; 3].map(|_| dice.within(1.8))).after(Quat::IDENTITY);
        Pose { at, rot }.frame()
    }

    /// Просвет никогда не больше настоящего расстояния, и почти всегда он ему равен.
    #[test]
    fn the_gap_is_never_wider_than_it_is() {
        let mut dice = Dice(5);
        let (mut seen, mut close) = (0, 0);
        for _ in 0..400 {
            let mut bounds = || -> [i32; 6] {
                let low = [0; 3].map(|_| (dice.within(600.0)) as i32);
                let size = [0; 3].map(|_| 16 + (dice.roll() * 700.0) as i32);
                [low[0], low[1], low[2], low[0] + size[0], low[1] + size[1], low[2] + size[2]]
            };
            let (one, two) = (bounds(), bounds());
            let (a, b) = (frame(&mut dice, 3.0), frame(&mut dice, 3.0));
            let apart = Case::new(&one, &a).apart(&Case::new(&two, &b));
            assert!((apart - Case::new(&two, &b).apart(&Case::new(&one, &a))).abs() < 1e-4, "просвет один и тот же с обеих сторон");
            let world = |frame: &Frame, points: Vec<V3>| -> Vec<V3> {
                let axes = columns(&frame.axes);
                points.iter().map(|p| [0, 1, 2].map(|i| crate::math::blocks(frame.at[i]) + axes[0][i] * p[0] + axes[1][i] * p[1] + axes[2][i] * p[2])).collect()
            };
            let (first, second) = (world(&a, skin(&one, 12)), world(&b, skin(&two, 12)));
            let mut least = f32::INFINITY;
            for p in &first {
                for q in &second {
                    least = least.min([0, 1, 2].map(|i| (p[i] - q[i]) * (p[i] - q[i])).iter().sum());
                }
            }
            let least = least.sqrt();
            assert!(apart <= least + 1e-4, "просвет {apart}, а точки сходятся на {least}");
            if apart > 0.0 {
                seen += 1;
                // точки взяты через двенадцатую долю грани, поэтому «равен» — не точно
                close += (least - apart < 0.35) as u32;
            }
        }
        assert!(seen > 100 && close * 10 > seen * 7, "разделённых {seen}, найдено близко к правде {close}");
    }
}
