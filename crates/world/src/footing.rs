//! Опоры: сколько груза они ещё примут и как поделят его между собой.
//!
//! Опора — это точка и сила, которую там ещё примут. Груз расходится по ним, как по пружинам, которые тем жёстче, чем больше эта сила: все
//! нагружены на одну и ту же долю, а момент прибавляет тем, кто дальше от середины.

use solver::small::{add3, cross, dot3, length, scaled, sub3, V3};

/// Сила, Н, и её момент вокруг центра масс; за время — импульс и его момент.
pub(crate) type Push = [V3; 2];
pub(crate) const STILL: Push = [[0.0; 3]; 2];

/// Самое короткое плечо опор, блоков: даже ребро не бесконечно тонкое.
const EDGE: f64 = 0.05;

/// Несколько опор одного тела. Здесь суммы, поэтому их можно складывать; точки — от центра масс.
#[derive(Clone, Copy, Default)]
pub(crate) struct Props {
    /// Сколько они ещё примут вместе, Н.
    pub hold: f32,
    /// Точки, умноженные на эту силу, и попарные произведения их координат: xx, yy, zz, xy, xz, yz.
    pub first: V3,
    pub second: [f32; 6],
}

/// На чём тело стоит: все его опоры сразу.
#[derive(Clone, Copy, Default)]
pub(crate) struct Footing {
    /// Сколько они ещё примут, Н. 0 — тело не стоит, а плавает, висит или летит.
    pub spare: f32,
    /// Их середина.
    pub middle: V3,
    /// Как дорого им обходится поворот: момент `u` добавляет опорам силу `√(u·bends·u)`. xx, yy, zz, xy, xz, yz.
    pub bends: [f32; 6],
}

impl Props {
    pub fn add(&mut self, hold: f32, at: &V3) {
        let [x, y, z] = *at;
        self.join(&Props { hold: 1.0, first: *at, second: [x * x, y * y, z * z, x * y, x * z, y * z] }, hold);
    }

    /// Прибавляет такую долю других.
    pub fn join(&mut self, other: &Props, part: f32) {
        self.hold += part * other.hold;
        self.first = add3(&self.first, &scaled(&other.first, part));
        self.second.iter_mut().zip(other.second).for_each(|(sum, more)| *sum += part * more);
    }

    pub fn whole(&self) -> Footing {
        if !(self.hold > 0.0) {
            return Footing::default();
        }
        // плечи различаются и в тысячи раз: в f32 от узкого ничего бы не осталось
        let part = 1.0 / self.hold as f64;
        let [x, y, z] = self.first.map(|c| c as f64 * part);
        let squares = [x * x, y * y, z * z, x * y, x * z, y * z];
        let spread: [f64; 6] = std::array::from_fn(|k| self.second[k] as f64 * part - squares[k]);
        let all = spread[0] + spread[1] + spread[2] + EDGE * EDGE;
        let [xx, yy, zz, xy, xz, yz]: [f64; 6] = std::array::from_fn(|k| if k < 3 { all - spread[k] } else { -spread[k] });
        let minors = [yy * zz - yz * yz, xx * zz - xz * xz, xx * yy - xy * xy, xz * yz - xy * zz, xy * yz - xz * yy, xy * xz - xx * yz];
        let whole = xx * minors[0] + xy * minors[3] + xz * minors[4];
        let bends = if whole > 0.0 { minors.map(|minor| (minor / whole) as f32) } else { [0.0; 6] };
        Footing { spare: self.hold, middle: [x, y, z].map(|c| c as f32), bends }
    }

    /// Что из силы, поделённой [`Footing::split`], достанется этим, если вместе со всеми остальными они примут `all`.
    pub fn share(&self, all: f32, [lead, spin]: &Push) -> Push {
        let ([x, y, z], [xx, yy, zz, xy, xz, yz]) = (*spin, self.second);
        let bend = [(yy + zz) * x - xy * y - xz * z, (xx + zz) * y - xy * x - yz * z, (xx + yy) * z - xz * x - yz * y];
        let force = add3(&scaled(lead, self.hold), &cross(spin, &self.first));
        let torque = add3(&cross(&self.first, lead), &bend);
        [force, torque].map(|part| scaled(&part, 1.0 / all))
    }

    pub fn sound(&self) -> bool {
        self.hold >= 0.0 && self.hold.is_finite() && self.first.iter().chain(&self.second).all(|c| c.is_finite())
    }
}

impl Footing {
    fn bend(&self, [x, y, z]: &V3) -> V3 {
        let [xx, yy, zz, xy, xz, yz] = self.bends;
        [xx * x + xy * y + xz * z, xy * x + yy * y + yz * z, xz * x + yz * y + zz * z]
    }

    /// Какую силу такой толчок добавит опорам. Момент они держат плечом, и чем у́же стоит тело, тем это труднее.
    pub fn load(&self, [force, torque]: &Push) -> f32 {
        let turn = sub3(torque, &cross(&self.middle, force));
        length(force) + dot3(&turn, &self.bend(&turn)).max(0.0).sqrt()
    }

    /// Делит силу между опорами: общее для всех, а сколько достанется каждой, см. [`Props::share`].
    pub fn split(&self, [force, torque]: &Push) -> Push {
        let spin = self.bend(&sub3(torque, &cross(&self.middle, force)));
        [sub3(force, &cross(&spin, &self.middle)), spin]
    }

    pub fn sound(&self) -> bool {
        self.spare >= 0.0 && self.spare.is_finite() && self.middle.iter().chain(&self.bends).all(|c| c.is_finite())
    }
}

/// Одна сила и такая доля другой.
pub(crate) fn sum(one: &Push, other: &Push, part: f32) -> Push {
    [add3(&one[0], &scaled(&other[0], part)), add3(&one[1], &scaled(&other[1], part))]
}

pub(crate) fn part(push: &Push, by: f32) -> Push {
    push.map(|part| scaled(&part, by))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn props(points: &[(f32, V3)]) -> Props {
        let mut all = Props::default();
        points.iter().for_each(|(hold, at)| all.add(*hold, at));
        all
    }

    fn close(one: &Push, other: &Push, by: f32) {
        let off = one.iter().flatten().zip(other.iter().flatten()).fold(0.0f32, |most, (a, b)| most.max((a - b).abs()));
        assert!(off < by, "{one:?} и {other:?}");
    }

    /// Как бы ни поделили груз, вместе опоры держат его весь: и силу, и момент.
    #[test]
    fn the_shares_make_the_whole() {
        let points = [(400.0, [-3.0, -1.0, 2.0]), (150.0, [4.0, -1.5, 1.0]), (900.0, [0.5, -1.0, -5.0]), (10.0, [2.0, 0.0, 2.0])];
        let all = props(&points);
        let push = [[30.0, -200.0, 12.0], [90.0, 15.0, -340.0]];
        let split = all.whole().split(&push);
        let held = points.iter().fold(STILL, |held, point| sum(&held, &props(&[*point]).share(all.hold, &split), 1.0));
        close(&held, &push, 1.0);
        // и по частям, и все сразу
        close(&all.share(all.hold, &split), &push, 1.0);
    }

    /// Две опоры далеко друг от друга вдоль z, а поперёк каждая шириной в блок: груз сбоку они почти не держат, вдоль — держат легко.
    #[test]
    fn a_wide_stance_does_not_hide_a_narrow_one() {
        let posts: Vec<_> = [-29.5, -28.5, 28.5, 29.5].into_iter().flat_map(|z| [(100.0, [-0.5, 0.0, z]), (100.0, [0.5, 0.0, z])]).collect();
        let footing = props(&posts).whole();
        let aside = |x: f32, z: f32| footing.load(&[[0.0, -1.0, 0.0], [z, 0.0, -x]]);
        assert!((aside(19.0, 10.0) - 39.0).abs() < 0.5, "{}", aside(19.0, 10.0));
        assert!((aside(0.0, 10.0) - 1.345).abs() < 0.01, "{}", aside(0.0, 10.0));
    }

    /// На ребре тело держится, но момента почти не примет; ни на чём — не держится вовсе.
    #[test]
    fn an_edge_and_nothing() {
        let edge = props(&[(500.0, [0.0, -2.0, -1.5]), (500.0, [0.0, -2.0, 1.5])]).whole();
        assert!(edge.sound() && (edge.load(&[[0.0; 3], [0.0, 0.0, 1.0]]) - 20.0).abs() < 0.1);
        let nothing = Props::default().whole();
        assert!(nothing.sound() && nothing.spare == 0.0);
    }
}
