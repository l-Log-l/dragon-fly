//! Задача: какие скорости ближе всего к свободным и при этом не нарушают связи.
//!
//! Неизвестное у тела — шесть чисел: `√m·v` и `√I·ω` в главных осях. В таких единицах масса любого тела — единица, а
//! энергия — половина квадрата длины: перо и корабль в 10 000 тонн для матрицы одинаковы.
//!
//! Любая связь — строка `J·y`: относительная скорость вдоль чего-то. Её импульс
//!
//! ```text
//! γ = Π(λ + D·(b − J·y))
//! ```
//!
//! где `λ` — импульс прошлого шага, `b` — желаемая скорость, `D` — жёсткость, `Π` — ближайший разрешённый импульс. Опора только
//! толкает (γ ≥ 0), липкая ещё и держит, но не сильнее своего предела, трение не больше предела, мотор не сильнее своей силы,
//! шарнир держит с любой силой. В покое `λ` уже держит вес, и скорость строки — ровно ноль: ничего не ползёт и не проседает.
//!
//! Это градиент выпуклой функции, поэтому вся задача — найти её наименьшее значение.

use crate::small::{backward, cross, dot6, forward, scaled, M6, V3, V6};

/// Больше тел у одной связи не бывает: шестерня держит два шарнира по два тела.
pub const MOST_BODIES: usize = 4;
/// Больше строк у одной связи не бывает: сварка держит шесть степеней свободы.
pub const MOST_ROWS: usize = 6;

/// Какие импульсы разрешены связи.
#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Allowed {
    /// Опора: строка 0 — нормаль, в пределах `low..high` (обычная только толкает); строки 1 и 2 — трение, вместе не больше
    /// `hold + rub·press`. `press` — импульс вдоль нормали, по которому взят предел: точное решение его не меняет, а проходы ведут
    /// вслед за найденным.
    Contact { hold: f32, rub: f32, press: f32 },
    /// Каждая строка — в своих пределах `low..high`.
    Ranges,
}

impl Allowed {
    /// Опора с заданным пределом трения.
    pub fn contact(grip: f32) -> Allowed {
        Allowed::Contact { hold: grip, rub: 0.0, press: 0.0 }
    }

    /// Предел трения; у остальных связей его нет.
    #[inline]
    pub fn grip(&self) -> f32 {
        match *self {
            // затухающий предел сам до нуля не доходит, а квадрат такого числа в `f32` не помещается
            Allowed::Contact { hold, rub, press } => Some(hold + rub * press).filter(|grip| *grip >= NOTHING).unwrap_or(0.0),
            Allowed::Ranges => 0.0,
        }
    }
}

/// Связь: строки, которые решаются вместе, и тела, которых она касается.
#[derive(Clone, Copy, Debug)]
pub struct Group {
    pub allowed: Allowed,
    pub bodies: [u32; MOST_BODIES],
    pub count: u8,
    pub rows: u8,
    pub first_row: u32,
    /// Первый из `rows × count` столбцов связи: сначала все тела строки 0, затем строки 1 и так далее.
    pub first_arm: u32,
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Row {
    /// Желаемая скорость.
    pub target: f32,
    /// Импульс на единицу ошибки скорости.
    pub stiffness: f32,
    /// `λ`: импульс, от которого считаем, — прошлого шага.
    pub impulse: f32,
    /// `γ`: найденный импульс, а до решения — каким он был в прошлый раз. Самому решателю прошлый не нужен: по нему гадают, как надавят соседи.
    pub push: f32,
    pub low: f32,
    pub high: f32,
    /// Обязана держать точно: если под нагрузкой уступает больше положенного, решатель добирает ей импульс.
    pub firm: bool,
    /// Сколько ей положено уступать на единицу импульса, блоков в секунду: у жёсткой — ноль, у тугой пружины — немного.
    pub soft: f32,
}

impl Row {
    /// Жёсткая связь: держит в пределах `low..high`, сколько бы на неё ни навалилось.
    pub fn rigid(target: f32, stiffness: f32, impulse: f32, low: f32, high: f32) -> Row {
        Row { target, stiffness, impulse, push: impulse, low, high, firm: true, soft: 0.0 }
    }

    /// Пружина, которая за шаг даёт импульс `firm` на единицу ошибки скорости; `most` — самое жёсткое, что выносит точность соседей.
    /// Более тугая решается как жёсткая связь, которой положено уступать: `last` — её импульс в прошлый раз.
    pub fn spring(target: f32, firm: f32, most: f32, last: f32, low: f32, high: f32) -> Row {
        if firm <= 2.0 * most {
            return Row { firm: false, push: last, ..Row::rigid(target, firm, 0.0, low, high) };
        }
        let row = Row { soft: 1.0 / firm, ..Row::rigid(target, most, last, low, high) };
        Row { impulse: last * row.share(), ..row }
    }

    /// Какую долю импульса несёт точка отсчёта, когда строка уступает ровно положенное; остальное — сама уступка.
    pub fn share(&self) -> f32 {
        1.0 - self.stiffness * self.soft
    }

    /// Сколько импульса точке отсчёта не хватает: с ним строка уступала бы ровно положенное.
    pub fn lacks(&self, push: f32) -> f32 {
        push * self.share() - self.impulse
    }

    /// Строка с импульсом `push` держит всё сильнее и всё равно уступает больше `give` блоков в секунду: спорит с другими.
    pub fn strains(&self, push: f32, give: f32) -> bool {
        self.firm && push.abs() * self.share() > self.impulse.abs() && self.lacks(push).abs() > give * self.stiffness
    }
}

/// Масса и повороты тела для решателя.
#[derive(Clone, Copy, Debug)]
pub struct Inertia {
    /// `1/√m`.
    pub mass: f32,
    /// `1/√I` по главным осям.
    pub spin: V3,
    /// Главные оси в осях мира: `axes[k]` — ось k.
    pub axes: [V3; 3],
    /// Тело в воде: сдвинуть его — значит сдвинуть и воду, а она ещё и тормозит. Это добавка к инерции, разная по
    /// направлениям. Здесь — разложение Холецкого матрицы `1 + C`, где `C` — добавка в неизвестных самого тела.
    pub medium: Option<M6>,
}

impl Inertia {
    /// Скорости тела → неизвестные, будто среды нет.
    pub fn bare(&self, linear: &V3, angular: &V3) -> V6 {
        let mut out = [0.0; 6];
        for i in 0..3 {
            out[i] = linear[i] / self.mass;
            out[i + 3] = crate::small::dot3(&self.axes[i], angular) / self.spin[i];
        }
        out
    }

    /// Скорости тела → неизвестные.
    pub fn pack(&self, linear: &V3, angular: &V3) -> V6 {
        let mut y = self.bare(linear, angular);
        if let Some(l) = &self.medium {
            // y := Lᵀ·y; на диагонали `L` лежат обратные величины
            for i in 0..6 {
                let mut sum = y[i] / l[i * 6 + i];
                for k in i + 1..6 {
                    sum += l[k * 6 + i] * y[k];
                }
                y[i] = sum;
            }
        }
        y
    }

    /// Скорости, которые даст телу импульс `push`, заданный в неизвестных без среды.
    pub fn moved_by(&self, mut push: V6) -> (V3, V3) {
        if let Some(l) = &self.medium {
            forward(l, &mut push);
        }
        self.unpack(&push)
    }

    /// Неизвестные → скорости тела.
    pub fn unpack(&self, y: &V6) -> (V3, V3) {
        let mut y = *y;
        if let Some(l) = &self.medium {
            backward(l, &mut y);
        }
        let mut angular = [0.0; 3];
        for k in 0..3 {
            let part = scaled(&self.axes[k], self.spin[k] * y[k + 3]);
            for i in 0..3 {
                angular[i] += part[i];
            }
        }
        ([y[0] * self.mass, y[1] * self.mass, y[2] * self.mass], angular)
    }

    /// Строка «скорость точки тела вдоль `direction`»; `arm` — от центра масс до точки.
    pub fn point(&self, direction: &V3, arm: &V3) -> V6 {
        self.row(direction, &cross(arm, direction))
    }

    /// Строка «вращение вокруг `axis`».
    pub fn turn(&self, axis: &V3) -> V6 {
        self.row(&[0.0; 3], axis)
    }

    /// Строка общего вида: доля поступательной скорости и доля вращения.
    pub fn row(&self, linear: &V3, angular: &V3) -> V6 {
        let mut row = [
            linear[0] * self.mass,
            linear[1] * self.mass,
            linear[2] * self.mass,
            crate::small::dot3(&self.axes[0], angular) * self.spin[0],
            crate::small::dot3(&self.axes[1], angular) * self.spin[1],
            crate::small::dot3(&self.axes[2], angular) * self.spin[2],
        ];
        if let Some(l) = &self.medium {
            forward(l, &mut row);
        }
        row
    }
}

/// Группа связанных тел и все её связи.
#[derive(Default, Clone)]
pub struct Problem {
    /// Скорости, какими они стали бы без связей: прошлые плюс внешние силы.
    pub free: Vec<V6>,
    pub groups: Vec<Group>,
    pub rows: Vec<Row>,
    pub arms: Vec<V6>,
}

impl Problem {
    pub fn clear(&mut self) {
        self.free.clear();
        self.groups.clear();
        self.rows.clear();
        self.arms.clear();
    }

    /// Добавляет связь. `arms` — столбцы по строкам: сначала все тела строки 0, затем строки 1.
    pub fn add(&mut self, allowed: Allowed, bodies: &[u32], rows: &[Row], arms: &[V6]) {
        assert!(!bodies.is_empty() && bodies.len() <= MOST_BODIES && !rows.is_empty() && rows.len() <= MOST_ROWS);
        assert_eq!(arms.len(), bodies.len() * rows.len());
        if let Allowed::Contact { .. } = allowed {
            assert_eq!(rows.len(), 3);
        }
        let mut list = [u32::MAX; MOST_BODIES];
        list[..bodies.len()].copy_from_slice(bodies);
        self.groups.push(Group {
            allowed,
            bodies: list,
            count: bodies.len() as u8,
            rows: rows.len() as u8,
            first_row: self.rows.len() as u32,
            first_arm: self.arms.len() as u32,
        });
        self.rows.extend_from_slice(rows);
        self.arms.extend_from_slice(arms);
    }

    /// Найденные импульсы жёстких строк становятся точкой отсчёта для следующего решения. У пружин она своя.
    ///
    /// Строка, которая уступила больше `give` блоков в секунду, спорит с другими: шарнир тянет тела вместе, а касание их не
    /// пускает. Удержать ей не поможет никакая сила, поэтому её точка отсчёта не растёт. Иначе сила спора прибавлялась бы с
    /// каждым решением, пока не съела бы всю точность.
    pub fn accept(&mut self, give: f32) {
        for row in self.rows.iter_mut().filter(|r| r.firm) {
            if !row.strains(row.push, give) {
                row.impulse = row.push * row.share();
            }
        }
    }

    /// Масса, которую чувствует строка: импульс, меняющий её скорость на единицу.
    pub fn felt_mass(arms: &[V6]) -> f32 {
        let mut sum = 0.0;
        for arm in arms {
            sum += dot6(arm, arm);
        }
        1.0 / sum.max(f32::MIN_POSITIVE)
    }

    /// Скорости всех строк.
    pub fn speeds(&self, y: &[V6], out: &mut Vec<f32>) {
        out.clear();
        for group in &self.groups {
            let count = group.count as usize;
            for row in 0..group.rows as usize {
                let arms = &self.arms[group.first_arm as usize + row * count..][..count];
                let mut speed = 0.0;
                for k in 0..count {
                    speed += dot6(&arms[k], &y[group.bodies[k] as usize]);
                }
                out.push(speed);
            }
        }
    }
}

/// Импульс меньше этого — ничто, кг·блок/с: пылинку в миллиграмм он не сдвинет за всю жизнь мира.
const NOTHING: f32 = 1e-15;

/// Ближайший разрешённый импульс к `wish`.
#[inline]
pub fn permitted(allowed: Allowed, rows: &[Row], wish: &[f32; MOST_ROWS]) -> [f32; MOST_ROWS] {
    let mut out = [0.0; MOST_ROWS];
    match allowed {
        Allowed::Contact { .. } => {
            let grip = allowed.grip();
            // затухающий импульс не доходит до нуля сам, а его квадрат в `f32` уже не помещается
            let wish = [wish[0], wish[1], wish[2]].map(|p| if p.abs() < NOTHING { 0.0 } else { p });
            out[0] = wish[0].max(rows[0].low).min(rows[0].high);
            let slide = (wish[1] * wish[1] + wish[2] * wish[2]).sqrt();
            let part = if slide > grip { grip / slide } else { 1.0 };
            out[1] = wish[1] * part;
            out[2] = wish[2] * part;
        }
        Allowed::Ranges => {
            for i in 0..rows.len() {
                out[i] = wish[i].max(rows[i].low).min(rows[i].high);
            }
        }
    }
    out
}
