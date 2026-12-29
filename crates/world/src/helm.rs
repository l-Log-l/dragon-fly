//! Штурвал: чего хотят от корабля. Кому из его устройств сколько тянуть, решает движок.
//!
//! Игра говорит, какой быть скорости, вращению и палубе, а не что делать винтам. Каждое устройство, которое слушается, — строка решателя: сила
//! вдоль его линии в пределах того, что оно может. Расставлять винты ровно не нужно: кто чему помогает, видно по их линиям. А корабль, что тянет
//! баржу, упёрся в стену или несёт груз на верёвке, получает ровно ту тягу, которая для этого нужна: касания, шарниры и верёвки решаются вместе с ней.
//!
//! **Чем не рулят, то свободно.** Винт под днищем и толкает лодку, и задирает ей нос. Не велено держать нос — значит, на ход это не влияет. Поэтому
//! линия устройства раскладывается надвое: часть, которая меняет управляемые скорости, решает решатель, а остальное прикладывается как есть.
//!
//! **Раздача** ([`solver::deal`]). Перед решением видно, чего кораблю не хватает до нужных скоростей: силы, что действуют на него сами, уже
//! посчитаны, а соседи давят так же, как подшаг назад. Это и делится между устройствами, поровну: все, кто тянет в одну сторону, тянут одинаковой
//! долей своих сил, а лишние молчат. Решателю остаётся поправить то, что изменили касания. Он решает дважды — для сдвига и насовсем, — и ко второму
//! разу раздача уже знает, как соседи надавили на самом деле.
//!
//! **Сначала важное.** Не хватает сил на всё — корабль держит палубу, потом курс и только потом высоту и ход: накренившийся тянет уже не туда.
//! Чего не дотянуть, того у решателя и не просят, иначе он поделил бы ошибку между всеми.
//!
//! **Гироскоп** — такая же строка, только держит он моментом и ни за что не держится. Без штурвала он сам знает, чего хочет: ровной палубы.

use crate::body::Body;
use crate::device::Device;
use crate::group::Member;
use crate::heap::{Bench, Stage};
use crate::math::{atan2, fading};
use crate::medium::Sea;
use solver::deal::{deal, Hand};
use solver::newton::FIRMNESS;
use solver::problem::{Allowed, Inertia, Problem, Row, MOST_ROWS};
use solver::small::{add3, cross, dot3, dot6, length, push6, push_outer, scaled, V3, V6};
use std::array::from_fn;
use std::ops::Range;

/// Так быстро корабль доходит до заданной скорости, в секунду: за полсекунды проходит две трети пути.
const HASTE: f32 = 2.0;
/// И до заданного вращения. Палуба с ним выравнивается за полторы секунды и не качается: см. [`LEVEL`].
const BRISK: f32 = 6.0;
/// С такой скоростью, рад/с на радиан наклона, палуба возвращается к горизонту. Четверть от [`BRISK`] — ровно столько, чтобы без единого качания.
const LEVEL: f32 = BRISK / 4.0;
/// Такой частью момента рассчитывают остановить поворот к горизонту: остальное может понадобиться на вес и на ход.
const BRAKE: f32 = 0.25;
/// Насколько ровная палуба и курс важнее хода.
const DECK: f32 = 64.0;
const COURSE: f32 = 8.0;
/// Доля общей жёсткости, меньше которой устройству не достаётся: иначе слабый боковой винт рядом с огромными не дождался бы своей очереди.
const LEAST: f32 = 1e-3;
/// Устройство, от линии которого для управляемых скоростей осталась такая доля, помочь не может.
const IDLE: f32 = 1e-3;
/// Такая перемена общей силы — округление.
const SAME: f32 = 1e-6;

/// Чего хотят от корабля. Чего не сказано, то выйдет само.
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Helm {
    /// Скорость вдоль осей корабля, блоков/с. С заданным `up` — по горизонту и от земли, как бы палуба ни накренилась.
    pub way: [Option<f32>; 3],
    /// Вращение вокруг осей корабля, рад/с. С заданным `up` из трёх действует только второе, вокруг вертикали.
    pub turn: [Option<f32>; 3],
    /// Куда в мире смотреть верху корабля, единичный вектор: `[0, 1, 0]` — держать палубу ровно.
    pub up: Option<V3>,
    /// Разгонять и тормозить не резче, блоков/с².
    pub pace: f32,
}

/// Гироскоп: поворачивает корабль, ни на что не опираясь. Слушается штурвала, а без него держит, что велено.
#[derive(Clone, Copy, PartialEq, Debug, Default)]
pub struct Gyro {
    /// Самый большой момент, Н·м.
    pub most: f32,
    /// Возвращать палубу к горизонту. Курс при этом свободен.
    pub level: bool,
    /// Гасить всякое вращение, и курс тоже.
    pub still: bool,
}

impl Default for Helm {
    fn default() -> Self {
        Helm { way: [None; 3], turn: [None; 3], up: None, pace: 5.0 }
    }
}

impl Helm {
    pub(crate) fn sound(&self) -> bool {
        let speeds = self.way.iter().flatten().all(|c| c.abs() <= 1e4) && self.turn.iter().flatten().all(|c| c.abs() <= 1e2);
        speeds && self.up.is_none_or(|up| (length(&up) - 1.0).abs() < 1e-3) && (0.0..=1e6).contains(&self.pace)
    }

    /// Велено ли двигаться.
    pub(crate) fn goes(&self) -> bool {
        self.way.iter().chain(&self.turn).flatten().any(|c| *c != 0.0)
    }
}

/// Какой скорости добивается строка.
pub(crate) enum Aim {
    /// Той, что нужна штурвалу.
    Wish,
    /// Своей: так тормоз держит корабль. `firm` — импульс на единицу ошибки, `last` — каким он был в прошлый раз.
    Speed { to: f32, firm: f32, last: f32 },
}

/// Сила устройства, которую найдёт решатель: он же видит и касания, и шарниры. Живёт один подшаг.
pub(crate) struct Strain {
    /// Чья она; у гироскопов, одних на всё тело, — ничья.
    pub index: Option<usize>,
    /// В какую сторону от линии устройства смотрит эта.
    pub side: f32,
    /// Линия силы в осях мира: доля хода и доля вращения.
    pub line: [V3; 2],
    pub aim: Aim,
    /// Каким может быть её импульс.
    pub low: f32,
    pub high: f32,
}

/// Одна управляемая скорость корабля.
pub(crate) struct Want {
    /// Какая: доля хода и доля вращения, в осях мира.
    line: [V3; 2],
    /// Сколько её сейчас и сколько должно стать к концу подшага.
    now: f32,
    to: f32,
    /// Вращение, которым выравнивают палубу: сколько радиан наклона оно должно убрать. Как быстро, зависит от того, есть ли чем.
    lean: Option<f32>,
    /// Насколько это важно.
    keen: f32,
}

/// Строка задачи, что досталась устройству, и та часть его линии, которой решатель не видит.
pub(crate) struct Strained {
    body: u32,
    strain: u32,
    /// Какой он в раздаче. `None` — тормоз, он сам по себе, или тот, кто помочь ничем не может: этот даёт только то, меньше чего не умеет.
    hand: Option<usize>,
    /// `None` — сила его известна и так.
    row: Option<u32>,
    rest: V6,
    push: f32,
}

/// Все, кто слушается одного штурвала.
struct Crew {
    seat: u32,
    strained: Range<usize>,
    hands: Range<usize>,
    /// Направления, которыми он правит, скорости вдоль них, которых добивается, и насколько каждая важна.
    basis: [V6; 6],
    goal: V6,
    keen: V6,
    /// С какими скоростями корабль остался бы, если бы они молчали.
    drift: V6,
    /// Сколько они дают вместе.
    given: V6,
}

/// Списки одной кучи: см. [`Stage::helm_rows`].
#[derive(Default)]
pub(crate) struct Rig {
    /// Строки задачи, которые достались устройствам.
    pub own: Range<usize>,
    /// Те из них, которыми правят штурвалы.
    pub ruled: Range<usize>,
    strained: Vec<Strained>,
    hands: Vec<Hand>,
    crews: Vec<Crew>,
    /// Чей штурвал у каждого тела задачи.
    whose: Vec<u32>,
    rows: Vec<Row>,
    arms: Vec<V6>,
}

impl Body {
    pub(crate) fn helm(&self) -> Option<&Helm> {
        self.devices.iter().find_map(|fitted| match &fitted.device {
            Device::Helm(helm) => Some(helm),
            _ => None,
        })
    }

    /// Какой момент дадут все гироскопы вместе, Н·м.
    pub(crate) fn gyros(&self) -> f32 {
        self.devices.iter().map(|fitted| if let Device::Gyro(gyro) = &fitted.device { gyro.most } else { 0.0 }).sum()
    }

    /// Чего в этом подшаге добиваются штурвал и гироскопы — в `sea.wants`, а сами гироскопы — в `sea.strains`. `turn` — оси тела в мире.
    pub(crate) fn strive(&self, sea: &mut Sea, turn: &[V3; 3], time: f32) {
        sea.wants.clear();
        let helm = self.helm();
        let (mut most, mut level, mut still) = (0.0, false, false);
        for fitted in &self.devices {
            if let Device::Gyro(gyro) = &fitted.device {
                (most, level, still) = (most + gyro.most, level | gyro.level, still | gyro.still);
            }
        }
        let up = helm.and_then(|helm| helm.up).or(level.then_some([0.0, 1.0, 0.0]));
        let axes = if up.is_some() { upright(turn) } else { *turn };
        let lean = up.map(|up| tilt(&turn[1], &up, &axes[0]));
        // важное — вперёд: см. [`directions`]
        for (k, keen) in [(0, DECK), (2, DECK), (1, COURSE)] {
            let (axis, now) = (axes[k], dot3(&axes[k], &self.spin));
            let goal = helm.and_then(|helm| helm.turn[k]).or(still.then_some(0.0));
            let lean = lean.filter(|_| k != 1).map(|lean| dot3(&lean, &axis));
            if goal.is_some() || lean.is_some() {
                let to = now + (goal.unwrap_or(0.0) - now) * fading(BRISK * time);
                sea.wants.push(Want { line: [[0.0; 3], axis], now, to, lean, keen });
            }
        }
        if most > 0.0 {
            // гироскоп помогает вокруг тех же осей, вокруг которых и рулят
            let most = most * time;
            sea.strains.extend(sea.wants.iter().map(|want| Strain { index: None, side: 1.0, line: want.line, aim: Aim::Wish, low: -most, high: most }));
        }
        if let Some(helm) = helm {
            let own = axes.map(|axis| dot3(&axis, &self.velocity));
            let change = [0, 1, 2].map(|k| helm.way[k].map_or(0.0, |goal| goal - own[k]));
            let part = fading(HASTE * time).min(helm.pace * time / length(&change).max(f32::MIN_POSITIVE));
            // Нос поворачивает — поворачивает и желаемая скорость: иначе ход отставал бы от носа. Но только за тем поворотом, о котором просили:
            // двигатель, который гонится за каждым кивком качающейся лодки, раскачал бы её до оверкиля.
            let steers = (0..3).filter(|&k| helm.turn[k].is_some() && (k == 1 || up.is_none()));
            let turns = steers.fold([0.0; 3], |sum, k| add3(&sum, &scaled(&axes[k], dot3(&axes[k], &self.spin))));
            let carry = scaled(&cross(&turns, &self.velocity), time);
            for k in (0..3).filter(|&k| helm.way[k].is_some()) {
                let to = own[k] + change[k] * part + dot3(&axes[k], &carry);
                sea.wants.push(Want { line: [axes[k], [0.0; 3]], now: own[k], to, lean: None, keen: 1.0 });
            }
        }
    }
}

/// Оси корабля, поставленные прямо: самым коротким поворотом, который возвращает его верх к небу.
fn upright(turn: &[V3; 3]) -> [V3; 3] {
    let lean = tilt(&turn[1], &[0.0, 1.0, 0.0], &turn[0]);
    let angle = length(&lean);
    if angle < 1e-6 {
        return *turn;
    }
    // Родриг: синус и косинус известны и без тригонометрии
    let (axis, cos) = (scaled(&lean, 1.0 / angle), turn[1][1].clamp(-1.0, 1.0));
    let sin = (1.0 - cos * cos).sqrt();
    turn.map(|v| {
        let along = scaled(&axis, dot3(&axis, &v) * (1.0 - cos));
        add3(&add3(&scaled(&v, cos), &scaled(&cross(&axis, &v), sin)), &along)
    })
}

/// Поворот, который приведёт `from` в `to`: ось, умноженная на угол. Если они смотрят в разные стороны, поворачиваться всё равно вокруг чего —
/// вокруг `spare`.
fn tilt(from: &V3, to: &V3, spare: &V3) -> V3 {
    let (across, along) = (cross(from, to), dot3(from, to));
    let sin = length(&across);
    if sin < 1e-4 {
        return if along > 0.0 { across } else { scaled(spare, atan2(0.0, -1.0)) };
    }
    scaled(&across, atan2(sin, along) / sin)
}

/// Управляемые скорости — это несколько направлений в пространстве неизвестных тела. Здесь те же направления, но взаимно перпендикулярные, и из чего
/// складывается каждая скорость. Первая зависит только от первого, вторая от двух, поэтому важные идут вперёд: ошибка в ходе не задевает палубу.
fn directions(wants: &[Want], inertia: &Inertia) -> ([V6; 6], [V6; 6]) {
    let (mut basis, mut mix) = ([[0.0; 6]; 6], [[0.0; 6]; 6]);
    for (k, want) in wants.iter().enumerate() {
        let mut rest = inertia.row(&want.line[0], &want.line[1]);
        let size = dot6(&rest, &rest).sqrt();
        // второй раз — убрать то, что оставило округление
        for _ in 0..2 {
            for j in 0..k {
                let part = dot6(&rest, &basis[j]);
                push6(&mut rest, &basis[j], -part);
                mix[k][j] += part;
            }
        }
        let left = dot6(&rest, &rest).sqrt();
        mix[k][k] = 1.0;
        if left > 1e-3 * size {
            (basis[k], mix[k][k]) = (rest.map(|c| c / left), left);
        }
    }
    (basis, mix)
}

/// Скорости вдоль `basis`, при которых все управляемые станут такими, как надо. `able` — кто для этого есть.
fn goals(wants: &[Want], mix: &[V6; 6], able: &[Hand], time: f32) -> V6 {
    // насколько круто могут повернуть корабль к горизонту — и остановить у него
    let lean = wants.iter().flat_map(|want| want.lean).map(|lean| lean * lean).sum::<f32>().sqrt();
    let mut pace = 0.0;
    if lean > 0.0 {
        let reach = |k: usize| able.iter().map(|hand| 0.5 * (hand.high - hand.low) * dot6(&mix[k], &hand.line).abs()).sum::<f32>();
        let slowest: f32 = wants.iter().enumerate().map(|(k, want)| want.lean.map_or(0.0, |own| own.abs() / lean / reach(k).max(f32::MIN_POSITIVE))).sum();
        let slows = BRAKE / (slowest * time);
        pace = (LEVEL * lean).min((2.0 * slows * lean).sqrt()) / lean;
    }
    let mut goal = [0.0; 6];
    for (k, want) in wants.iter().enumerate() {
        let to = want.lean.map_or(want.to, |own| want.now + (own * pace - want.now) * fading(BRISK * time));
        goal[k] = (to - dot6(&mix[k], &goal)) / mix[k][k];
    }
    goal
}

impl Stage {
    /// Строки тормозов тела: каждый держит свою скорость сам.
    pub(crate) fn brake_rows(&self, bench: &mut Bench, i: usize) {
        let (Member { sea, .. }, inertia, seat) = (&self.members[i], &self.swift[i].inertia, bench.seat[i]);
        let Bench { rig: Rig { strained, rows, arms, .. }, problem, .. } = bench;
        for (at, strain) in sea.strains.iter().enumerate() {
            if let Aim::Speed { to, firm, last } = strain.aim {
                let line = inertia.row(&strain.line[0], &strain.line[1]);
                let row = Some((problem.rows.len() + rows.len()) as u32);
                strained.push(Strained { body: i as u32, strain: at as u32, hand: None, row, rest: [0.0; 6], push: 0.0 });
                let last = last.max(strain.low).min(strain.high);
                rows.push(Row::spring(to, firm, Problem::felt_mass(&[line]) * FIRMNESS, last, strain.low, strain.high));
                arms.push(line);
            }
        }
        lay(problem, seat, rows, arms);
    }

    /// Строки устройств, что слушаются штурвала. Кому из них сколько тянуть, решит [`Rig::plan`].
    pub(crate) fn helm_rows(&self, bench: &mut Bench, i: usize, time: f32) {
        let (Member { sea, .. }, inertia, seat) = (&self.members[i], &self.swift[i].inertia, bench.seat[i]);
        let Bench { rig: Rig { strained, hands, crews, rows, arms, .. }, problem, .. } = bench;
        let (basis, mix) = directions(&sea.wants, inertia);
        let (first, mine) = (strained.len(), hands.len());
        for (at, strain) in sea.strains.iter().enumerate().filter(|(_, strain)| matches!(strain.aim, Aim::Wish)) {
            let mut rest = inertia.row(&strain.line[0], &strain.line[1]);
            let part = basis.map(|axis| dot6(&axis, &rest));
            let size = dot6(&rest, &rest).sqrt();
            let helps = dot6(&part, &part).sqrt() > IDLE * size;
            if helps && strain.low < strain.high {
                basis.iter().zip(&part).for_each(|(axis, part)| push6(&mut rest, axis, -part));
            }
            // Одинаковые берут на себя поровну, где бы ни стояли. А момент гироскопа — это пара сил на таком плече, на каком вращается сам корабль.
            let lever = if strain.line[0] == [0.0; 3] { inertia.mass / size } else { 1.0 };
            let hand = helps.then_some(hands.len());
            hands.extend(hand.map(|_| Hand::new(part, strain.high.max(-strain.low) * lever, strain.low, strain.high)));
            strained.push(Strained { body: i as u32, strain: at as u32, hand, row: None, rest, push: 0f32.max(strain.low).min(strain.high) });
        }
        if hands.len() == mine {
            return;
        }

        let able = &hands[mine..];
        // сколько сил у всех, кто тянет туда же: строка тем туже, чем больше в них её доля
        let mut crowd = [0.0; 36];
        able.iter().for_each(|hand| push_outer(&mut crowd, &hand.line.map(|c| c * hand.heft), &hand.line));
        for one in &mut strained[first..] {
            let Some(hand) = one.hand.map(|hand| &hands[hand]).filter(|hand| hand.low < hand.high) else { continue };
            let size = dot6(&hand.line, &hand.line);
            let all: f32 = (0..36).map(|at| hand.line[at / 6] * crowd[at] * hand.line[at % 6]).sum();
            let share = (hand.heft * size * size / all).max(LEAST).min(1.0);
            let mut arm = [0.0; 6];
            basis.iter().zip(&hand.line).for_each(|(axis, part)| push6(&mut arm, axis, *part));
            one.row = Some((problem.rows.len() + rows.len()) as u32);
            rows.push(Row::rigid(0.0, FIRMNESS * share / size, 0.0, hand.low, hand.high));
            arms.push(arm);
        }
        lay(problem, seat, rows, arms);
        let (goal, keen) = (goals(&sea.wants, &mix, able, time), from_fn(|k| sea.wants.get(k).map_or(1.0, |want| want.keen)));
        crews.push(Crew { seat, strained: first..strained.len(), hands: mine..hands.len(), basis, goal, keen, drift: [0.0; 6], given: [0.0; 6] });
    }

    /// То, чего решатель от устройств не видит, — к свободным скоростям тел.
    pub(crate) fn strain(&self, bench: &mut Bench) {
        let Bench { rig, problem, seat, .. } = bench;
        for one in &rig.strained {
            push6(&mut problem.free[seat[one.body as usize] as usize], &one.rest, one.push);
        }
    }
}

/// Строки одного тела — в задачу.
fn lay(problem: &mut Problem, seat: u32, rows: &mut Vec<Row>, arms: &mut Vec<V6>) {
    for (rows, arms) in rows.chunks(MOST_ROWS).zip(arms.chunks(MOST_ROWS)) {
        problem.add(Allowed::Ranges, &[seat], rows, arms);
    }
    rows.clear();
    arms.clear();
}

impl Rig {
    pub fn clear(&mut self) {
        self.strained.clear();
        self.hands.clear();
        self.crews.clear();
    }

    pub fn is_empty(&self) -> bool {
        self.strained.is_empty()
    }

    /// Делит между устройствами то, чего их кораблям не хватает до желаемых скоростей. Сколько добавят соседи, говорят их строки: до решения —
    /// столько же, сколько подшаг назад, а после него — сколько нашлось.
    pub fn plan(&mut self, problem: &mut Problem) {
        let Rig { ruled, strained, hands, crews, whose, .. } = self;
        if crews.is_empty() {
            return;
        }
        whose.clear();
        whose.resize(problem.free.len(), u32::MAX);
        for (n, crew) in crews.iter_mut().enumerate() {
            whose[crew.seat as usize] = n as u32;
            crew.drift = problem.free[crew.seat as usize];
        }
        for group in problem.groups.iter().filter(|group| !ruled.contains(&(group.first_row as usize))) {
            let (count, first) = (group.count as usize, group.first_arm as usize);
            for (k, body) in group.bodies[..count].iter().enumerate() {
                let Some(crew) = crews.get_mut(whose[*body as usize] as usize) else { continue };
                for (n, row) in problem.rows[group.first_row as usize..][..group.rows as usize].iter().enumerate() {
                    push6(&mut crew.drift, &problem.arms[first + n * count + k], row.push);
                }
            }
        }
        for crew in crews {
            let need: V6 = from_fn(|k| crew.goal[k] - dot6(&crew.basis[k], &crew.drift));
            crew.given = deal(&mut hands[crew.hands.clone()], &need, &crew.keen);
            // чего не дотянуть, того и не просим
            let goal: V6 = from_fn(|k| crew.goal[k] - need[k] + crew.given[k]);
            for one in &mut strained[crew.strained.clone()] {
                let Some(hand) = one.hand.map(|hand| &hands[hand]) else { continue };
                one.push = hand.push;
                let Some(row) = one.row.map(|row| &mut problem.rows[row as usize]) else { continue };
                (row.target, row.impulse) = (dot6(&hand.line, &goal), hand.push);
                // кто упёрся в предел, тот на нём и стоит: просить у него нечего, а от малейшей ошибки в прогнозе он сбавлял бы
                [row.low, row.high] = if hand.spent() { [hand.push; 2] } else { [hand.low, hand.high] };
            }
        }
    }

    /// Запоминает импульсы, найденные решателем.
    pub fn take(&mut self, rows: &[Row]) {
        let found = |row: u32| rows[row as usize].push;
        for one in self.strained.iter_mut().filter(|one| one.hand.is_none()) {
            one.push = one.row.map_or(one.push, found);
        }
        for crew in &mut self.crews {
            let (strained, hands) = (&mut self.strained[crew.strained.clone()], &mut self.hands);
            let mut given = [0.0; 6];
            for one in strained.iter() {
                if let Some(hand) = one.hand {
                    push6(&mut given, &hands[hand].line, one.row.map_or(one.push, found));
                }
            }
            let most = |v: &V6| v.iter().fold(0.0f32, |most, c| most.max(c.abs()));
            if most(&from_fn(|k| given[k] - crew.given[k])) <= SAME * most(&given) {
                continue;
            }
            // решателю всё равно, кто из двух одинаковых сколько тянет, а кораблю нет: сила та же, раздача своя
            crew.given = deal(&mut hands[crew.hands.clone()], &given, &[1.0; 6]);
            strained.iter_mut().for_each(|one| one.push = one.hand.map_or(one.push, |hand| hands[hand].push));
        }
    }

    /// Тело, номер силы у него и её импульс.
    pub fn found(&self) -> impl Iterator<Item = (u32, u32, f32)> + '_ {
        self.strained.iter().map(|one| (one.body, one.strain, one.push))
    }
}
