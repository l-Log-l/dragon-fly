//! Шарниры: что одно тело может делать относительно другого.
//!
//! У каждого конца — точка и поворот на своём теле (или в мире). Движение второго конца меряется в осях первого: три сдвига и
//! три поворота. Каждое из шести либо свободно, либо заперто, либо ходит в пределах, и на любое свободное можно поставить
//! привод. Подшипник, поршень, петля, сварка, пружина — разные наборы одних и тех же настроек.

use crate::math::{atan2, blocks3, columns, conjugate, PI};
use crate::slots::Id;
use kernel::fixed::{sub, Point};
use kernel::rot::{Frame, Quat, ROT_ONE};
use solver::small::{cross, dot3, scaled, V3};

/// Конец шарнира. Без тела точка и поворот — мировые.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct End {
    pub body: Option<Id>,
    pub point: Point,
    pub turn: Quat,
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Axis {
    Free,
    Locked,
    /// Блоки для сдвига, радианы для поворота.
    Range { low: f32, high: f32 },
}

/// Привод оси. `most` — больше этой силы он не приложит, Н или Н·м. Меньше нуля — в собственных весах того, что он двигает: `-4` поднимет
/// деталь, на которую навалили ещё три таких же.
#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Drive {
    /// Держать скорость.
    Speed { speed: f32, most: f32 },
    /// Пружина к положению `to`: `stiffness` — Н/блок, `damping` — Н·с/блок (для поворота — на радиан).
    Spring { to: f32, stiffness: f32, damping: f32, most: f32 },
    /// Дойти до положения `to` не быстрее `speed` и стоять там. Разгоняется в полную силу, а тормозит восьмой её частью: груз не подпрыгнет.
    Reach { to: f32, speed: f32, most: f32 },
    /// Пружина, заданная тем, как она качается: столько раз в секунду (`hertz`) и настолько вяло (`damping`: 1 — без единого качания). Тяжёлую
    /// деталь и лёгкую она качает одинаково.
    Swing { to: f32, hertz: f32, damping: f32, most: f32 },
}

/// Ближе к цели, блоков или радиан, привод уже пришёл.
const THERE: f32 = 1.0 / 1024.0;
/// Медленнее, блоков или радиан в секунду, пружина стоит: точнее и решатель скоростей не знает.
const NOISE: f32 = 5e-4;

impl Drive {
    /// Медленнее этого он не едет, а стоит: дошёл или упёрся.
    pub(crate) fn least(&self, place: f32) -> f32 {
        match *self {
            Drive::Speed { speed: 0.0, .. } => f32::INFINITY,
            Drive::Reach { to, .. } if (to - place).abs() < THERE => f32::INFINITY,
            Drive::Speed { speed, .. } | Drive::Reach { speed, .. } => 0.5 * speed.abs(),
            Drive::Spring { .. } | Drive::Swing { .. } => NOISE,
        }
    }
}

/// Ближе этого к оси, на которой одно вертится на другом, соединённые друг друга не задевают, блоков. Там их держит сам шарнир, а углы блоков
/// только заклинили бы его: у вещи толщиной в блок угол проходит в 0,71 от середины.
pub const RIM: f32 = 0.75;

#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Joint {
    pub a: End,
    pub b: End,
    /// Сдвиги по осям x, y, z первого конца, затем повороты вокруг них.
    pub axes: [Axis; 6],
    pub drives: [Option<Drive>; 6],
    /// Сталкиваются ли соединённые друг с другом: всюду, кроме места [у самой оси](RIM). Второй — мир? Тогда — сталкивается ли тело с
    /// рельефом: дверь в проёме вплотную иначе не повернуть. С другими телами она встречается всегда.
    pub collide: bool,
    /// Коробка мира, внутри которой соединённые друг друга не задевают, хотя вокруг — сталкиваются. Здесь сел корабль, и его блоки, сквозь
    /// которые деталь ходила в полёте, стали рельефом.
    pub clear: Option<[Point; 2]>,
    /// Шарнир ломается от большей силы (Н) и большего момента (Н·м).
    pub strength: [f32; 2],
    /// Полные обороты единственной вращающейся оси.
    pub turns: i32,
    /// Импульсы прошлого подшага: замки, нижние пределы, верхние пределы, приводы; и его длина.
    pub(crate) pushes: [[f32; 6]; 4],
    pub(crate) time: f32,
    /// Где второй конец относительно первого и с какой силой шарнир держит второе тело, в осях мира.
    pub place: [f32; 6],
    pub force: V3,
    pub torque: V3,
}

impl Joint {
    pub fn new(a: End, b: End, axes: [Axis; 6]) -> Joint {
        Joint {
            a,
            b,
            axes,
            drives: [None; 6],
            collide: false,
            clear: None,
            strength: [f32::INFINITY; 2],
            turns: 0,
            pushes: [[0.0; 6]; 4],
            time: 0.0,
            place: [0.0; 6],
            force: [0.0; 3],
            torque: [0.0; 3],
        }
    }

    /// Намертво.
    pub fn weld(a: End, b: End) -> Joint {
        Joint::new(a, b, [Axis::Locked; 6])
    }

    /// Вращение вокруг оси x первого конца.
    pub fn hinge(a: End, b: End) -> Joint {
        let mut axes = [Axis::Locked; 6];
        axes[3] = Axis::Free;
        Joint::new(a, b, axes)
    }

    /// Сдвиг вдоль оси x первого конца.
    pub fn slider(a: End, b: End) -> Joint {
        let mut axes = [Axis::Locked; 6];
        axes[0] = Axis::Free;
        Joint::new(a, b, axes)
    }

    pub fn ball(a: End, b: End) -> Joint {
        let mut axes = [Axis::Free; 6];
        axes[..3].fill(Axis::Locked);
        Joint::new(a, b, axes)
    }
}

/// Шарнир при нынешних позах.
pub(crate) struct Stance {
    /// Оси первого конца в мире.
    pub axes: [V3; 3],
    /// Точка второго конца в мире.
    pub point: Point,
    /// Где второй конец, а для запертых осей — насколько он не на месте.
    pub place: [f32; 6],
}

impl Joint {
    /// Шарнир не новый, его лишь ставят заново: вот на сколько, вместе с полными оборотами, была повёрнута его единственная вращающаяся ось.
    /// Из всех углов, при которых тела стоят одинаково, дальше берётся ближайший к этому.
    pub fn wound(&mut self, angle: f32) {
        self.turns = (angle / (2.0 * PI)).round() as i32;
        self.place[3..].fill(angle);
    }

    /// Вокруг чего второй конец вертится на первом: точка и ось в мире. Без оси — во все стороны. Ничего — не вертится вовсе или ни на что не
    /// посажен: по самой оси он ходить волен, а поперёк неё его должны держать. Рука, что ведёт груз моторами, осью ему не служит.
    pub(crate) fn pivot(&self, turn: &Quat, b: &Frame) -> Option<(Point, Option<V3>)> {
        let mut loose = (0..3).filter(|&i| self.axes[i + 3] != Axis::Locked);
        let first = loose.next()?;
        let single = loose.next().is_none();
        let held = |i: usize| match self.axes[i] {
            Axis::Locked => true,
            Axis::Range { low, high } => low >= -RIM && high <= RIM,
            Axis::Free => false,
        };
        if !(0..3).all(|i| held(i) || single && i == first) {
            return None;
        }
        Some((b.point(self.b.point), single.then(|| columns(&turn.after(self.a.turn).matrix())[first])))
    }

    /// `a` и `b` — позы тел и их повороты; у конца без тела — сам мир.
    pub(crate) fn stance(&mut self, a: (&Frame, &Quat), b: (&Frame, &Quat)) -> Stance {
        let (turn_a, turn_b) = (a.1.after(self.a.turn), b.1.after(self.b.turn));
        let (from, point) = (a.0.point(self.a.point), b.0.point(self.b.point));
        let axes = columns(&turn_a.matrix());
        let away = blocks3(sub(point, from));
        let mut place = [0.0; 6];
        for i in 0..3 {
            place[i] = dot3(&axes[i], &away);
        }
        let q = conjugate(&turn_a).after(turn_b);
        let sign = if q.w < 0 { -1.0 } else { 1.0 };
        let v = [q.x, q.y, q.z].map(|c| sign * c as f32 / ROT_ONE as f32);
        let w = sign * q.w as f32 / ROT_ONE as f32;
        let loose = |i: usize| self.axes[i + 3] != Axis::Locked;
        match (0..3).filter(|&i| loose(i)).count() {
            0 => place[3..].copy_from_slice(&scaled(&v, 2.0)),
            1 => {
                let k = (0..3).find(|&i| loose(i)).unwrap_or(0);
                // остальные оси: насколько ось второго конца ушла от оси первого
                let lean = cross(&axes[k], &columns(&turn_b.matrix())[k]);
                for i in 0..3 {
                    place[i + 3] = dot3(&lean, &axes[i]);
                }
                // угол непрерывен: полный оборот не возвращает его к нулю
                let angle = 2.0 * atan2(v[k], w);
                let last = self.place[k + 3] - self.turns as f32 * 2.0 * PI;
                if angle - last > PI {
                    self.turns -= 1;
                } else if angle - last < -PI {
                    self.turns += 1;
                }
                place[k + 3] = angle + self.turns as f32 * 2.0 * PI;
            }
            _ => {
                let size = dot3(&v, &v).sqrt();
                let scale = if size > 1e-6 { 2.0 * atan2(size, w) / size } else { 2.0 };
                place[3..].copy_from_slice(&scaled(&v, scale));
            }
        }
        self.place = place;
        Stance { axes, point, place }
    }
}
