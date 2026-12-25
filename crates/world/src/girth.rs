//! Обхват тела: его коробка в собственных осях и запас вокруг неё.
//!
//! Прямая коробка мира отсеивает далёких быстро, но у длинного тела, повёрнутого наискосок, она почти вся пуста: корабль
//! 100×10×10 под углом 45° занимает в ней шестую часть. Кто попал в её пустой угол, тот телу не сосед.
//!
//! Между двумя телами просвет ищется со стороны граней: шесть направлений из пятнадцати. Просвет, который виден только между двумя
//! рёбрами, останется незамеченным, и это стоит лишнего поиска касаний, а настоящего соседа проверка не отбросит никогда.

use crate::body::Body;
use crate::math::{blocks, blocks3, columns};
use kernel::fixed::{from_units, sub, Point, BLOCK, FRAC};
use solver::small::{cross, dot3, length, scaled, V3};

#[derive(Clone, Copy, Debug)]
pub(crate) struct Girth {
    middle: Point,
    half: V3,
    axes: [V3; 3],
    /// Насколько дальше коробки, в любую сторону.
    wide: f32,
}

impl Girth {
    /// `None` — касаться нечем.
    pub fn new(body: &Body, wide: f32) -> Option<Girth> {
        let b = body.bounds?;
        let frame = body.frame();
        let middle = frame.point([0, 1, 2].map(|i| (from_units(b[i]) + from_units(b[i + 3])) / 2));
        Some(Girth { middle, half: [0, 1, 2].map(|i| blocks(from_units(b[i + 3]) - from_units(b[i])) * 0.5), axes: columns(&frame.axes), wide })
    }

    /// Обхват отрезка.
    pub fn line(from: Point, to: Point, wide: f32) -> Girth {
        let way = blocks3(sub(to, from));
        let size = length(&way);
        let along = if size > 1e-6 { scaled(&way, 1.0 / size) } else { [1.0, 0.0, 0.0] };
        let one = if along[1].abs() < 0.7 { [0.0, 1.0, 0.0] } else { [1.0, 0.0, 0.0] };
        let side = cross(&along, &one);
        let side = scaled(&side, 1.0 / length(&side));
        Girth { middle: [0, 1, 2].map(|i| from[i] + (to[i] - from[i]) / 2), half: [size * 0.5, 0.0, 0.0], axes: [along, side, cross(&along, &side)], wide }
    }

    pub fn wider(&self, by: f32) -> Girth {
        Girth { wide: self.wide + by, ..*self }
    }

    /// Нужна ли телу эта секция мира. Блоки соседней секции могут высовываться из своих клеток, поэтому к ней прибавлен блок вокруг.
    /// Стороны самой секции не проверяются: по ним её и выбирала прямая коробка.
    pub fn needs(&self, section: [i32; 3]) -> bool {
        const HALF: f32 = 9.0;
        let way = blocks3(sub(section.map(|c| ((c as i64) << (FRAC + 4)) + 8 * BLOCK), self.middle));
        let apart = |k: usize| {
            let axis = &self.axes[k];
            dot3(&way, axis).abs() > self.half[k] + self.wide + HALF * (axis[0].abs() + axis[1].abs() + axis[2].abs())
        };
        !(0..3).any(apart)
    }

    /// Могут ли тела встретиться. Сравнивать только те, чьи прямые коробки уже пересеклись: разность далёких мест не поместится в число.
    pub fn meets(&self, other: &Girth) -> bool {
        let way = blocks3(sub(other.middle, self.middle));
        !(0..3).any(|k| self.apart(other, &way, k) || other.apart(self, &way, k))
    }

    /// Есть ли просвет со стороны граней `k`.
    fn apart(&self, other: &Girth, way: &V3, k: usize) -> bool {
        let axis = &self.axes[k];
        let far: f32 = (0..3).map(|i| other.half[i] * dot3(&other.axes[i], axis).abs()).sum();
        dot3(way, axis).abs() > self.half[k] + self.wide + other.wide + far
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::math::{fine, turned};
    use kernel::check::Random;
    use kernel::fixed::add;
    use kernel::rot::{Quat, ROT_ONE};
    use solver::small::scaled;

    fn part(r: &mut Random) -> f32 {
        r.signed() as f32
    }

    fn askew(r: &mut Random) -> [V3; 3] {
        let turn = [0; 4].map(|_: i32| r.range(-(ROT_ONE as i64), ROT_ONE as i64));
        columns(&Quat::normalized(if turn == [0; 4] { [0, 0, 0, 1] } else { turn }).matrix())
    }

    fn girth(r: &mut Random, middle: Point) -> Girth {
        Girth { middle, half: [0; 3].map(|_: i32| 0.5 + 30.0 * part(r).abs().powi(3)), axes: askew(r), wide: 0.0 }
    }

    /// Точка внутри.
    fn inside(r: &mut Random, g: &Girth) -> Point {
        // чаще у краёв: там и ошибаются
        let local = g.half.map(|h| h * if r.range(0, 2) == 0 { part(r) } else { part(r).signum() * 0.999 });
        add(g.middle, turned(&g.axes, &local).map(fine))
    }

    fn holds(g: &Girth, at: Point) -> bool {
        let way = blocks3(sub(at, g.middle));
        (0..3).all(|k| dot3(&way, &g.axes[k]).abs() <= g.half[k])
    }

    #[test]
    fn a_real_neighbour_is_never_rejected() {
        let mut r = Random::new(7);
        let (mut met, mut apart) = (0, 0);
        for _ in 0..20_000 {
            let middle = [0; 3].map(|_: i32| r.range(-30_000_000, 30_000_000) * BLOCK);
            let a = girth(&mut r, middle);
            let far = scaled(&[part(&mut r), part(&mut r), part(&mut r)], 25.0).map(fine);
            let b = girth(&mut r, add(middle, far));
            let common = (0..60).any(|_| holds(&b, inside(&mut r, &a)) || holds(&a, inside(&mut r, &b)));
            let meets = a.meets(&b);
            assert!(meets == b.meets(&a) && (meets || !common), "{a:?} {b:?}");
            met += common as u32;
            apart += !meets as u32;

            let at = inside(&mut r, &a);
            let section = at.map(|c| (c >> (FRAC + 4)) as i32);
            assert!(a.needs(section), "{a:?} {section:?}");
        }
        assert!(met > 2000 && apart > 2000, "проверка пуста: {met} {apart}");
    }

    #[test]
    fn an_empty_corner_of_the_straight_box_is_not_near() {
        let slant = std::f32::consts::FRAC_1_SQRT_2;
        let ship = Girth { middle: [0; 3], half: [50.0, 5.0, 5.0], axes: [[slant, 0.0, slant], [0.0, 1.0, 0.0], [-slant, 0.0, slant]], wide: 1.0 };
        // прямая коробка корабля достаёт до 38,9 блока по x и по z
        let near = |x: f32, z: f32| ship.meets(&Girth { middle: [fine(x), 0, fine(z)], half: [2.0; 3], axes: [[1.0, 0.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0]], wide: 0.0 });
        assert!(near(30.0, 30.0) && near(-30.0, -30.0) && !near(30.0, -30.0) && !near(-30.0, 30.0) && !near(12.0, -12.0));
        assert!(ship.needs([1, 0, 1]) && ship.needs([-2, 0, -2]) && !ship.needs([1, 0, -2]) && !ship.needs([-3, 0, 2]));
    }
}
