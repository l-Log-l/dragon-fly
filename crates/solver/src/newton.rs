//! Метод Ньютона: ищет скорости всех тел группы сразу.
//!
//! Пока ни одна связь не переключилась (опора не отошла, трение не сорвалось), задача линейная, и один шаг попадает в
//! решение точно. Поэтому вся трудность — найти режимы связей. Делается это двумя способами.
//!
//! **Догадка** ([`Solver::settle`]) ведёт скорости и импульсы парой. Режим связи решает сила: опора держит, пока её импульс
//! больше нуля; трение держит, если в своём пределе может остановить скольжение. Обычно хватает одного-трёх шагов, а в
//! покое — ни одного. Импульс хранится сам, а не выводится из крошечной разности скоростей, поэтому связи могут быть в сто
//! тысяч раз жёстче, чем нужно самому лёгкому телу, и `f32` хватает.
//!
//! **Проходы** ([`Solver::sweep`]) — на случай, если догадки пошли по кругу. Связи по очереди подбирают свой импульс, ошибка
//! от этого только падает. До точного ответа так далеко, зато режимы скоро становятся верными, и догадка попадает.
//!
//! **Жёсткость.** Сначала каждая связь жёстче своего самого лёгкого тела в сто раз: режимы находятся легко, а сила в споре
//! связей (тело зажато, петля шарниров не сходится) остаётся умеренной. Потом нагрузку добирают раунды ([`Solver::load`]):
//! найденный импульс становится точкой отсчёта, и связь держит уже точно. Если под связью лёгкая деталь, а на ней корабль,
//! остаток убывает медленно, и связи становятся жёстче. Спорящие связи возвращаются к прежней мягкости.
//! Со следующего шага импульсы уже известны, и раунды не нужны.

use crate::plan::Plan;
use crate::problem::{permitted, Allowed, Problem, Row, MOST_ROWS};
use crate::small::{dot6, push6, push_outer, M6, V6};

#[derive(Clone, Copy, Debug)]
pub struct Settings {
    /// Допустимая ошибка, блоков в секунду: и у скорости тела, и у скорости, которую держит связь.
    pub speed_error: f32,
    /// Столько догадок подряд, прежде чем перейти к проходам.
    pub most_guesses: u32,
    /// Проходов по связям, если догадки не сошлись; в следующий раз — вдвое больше.
    pub sweeps: u32,
    /// Больше проходов за одно решение не делать.
    pub most_sweeps: u32,
    /// Раунды прекращаются, когда остаток сдвинет скорости меньше чем на столько, блоков в секунду.
    pub give: f32,
    pub most_rounds: u32,
}

impl Default for Settings {
    fn default() -> Self {
        Settings { speed_error: 2e-4, most_guesses: 6, sweeps: 8, most_sweeps: 248, give: GIVE, most_rounds: 8 }
    }
}

#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Report {
    /// Догадок, проходов по связям, разложений матрицы и раундов.
    pub guesses: u32,
    pub steps: u32,
    pub factorings: u32,
    pub rounds: u32,
    /// Ошибка худшего тела или связи, блоков в секунду.
    pub error: f32,
    pub solved: bool,
    /// Связей, которым не договориться: они держат мягко.
    pub strained: u32,
}

/// Связь, которая и после всех раундов уступает больше стольких блоков в секунду, спорит с другими.
pub const GIVE: f32 = 5e-3;
/// Во столько раз связь жёстче, чем нужно её самому лёгкому телу.
pub const FIRMNESS: f32 = 100.0;
/// Предел жёсткости в тех же долях: дальше `f32` перестаёт замечать само тело.
const HARDEST: f32 = 1e5;
/// Во столько раз опора жёстче шарнира, который с ней спорит.
const PRIORITY: f32 = 100.0;
/// Относительная ошибка одного действия с `f32`, с запасом на длину сумм.
const GRAIN: f32 = 2.5e-7;

/// Что связь делает при нынешних скоростях.
#[derive(Clone, Copy, PartialEq, Debug, Default)]
enum Mode {
    /// Держит: импульс меняется вместе со скоростью.
    Holds,
    /// Упёрлась в нижний предел; опора — не касается.
    #[default]
    Low,
    /// Упёрлась в верхний предел.
    High,
    /// Трение скользит: величина постоянна, направление следует за скоростью.
    Slides,
}

/// Режимы строк; у опоры: нормаль, трение.
type Modes = [Mode; MOST_ROWS];
/// Как импульс отзывается на малое изменение скорости; у опоры: нормаль, затем трение 11, 12, 22.
type Bend = [f32; MOST_ROWS];

/// Насколько пара «скорости и импульсы» отличается от решения, блоков в секунду.
#[derive(Clone, Copy, Default, Debug)]
struct Fit {
    /// Только то, что больше округления: у лёгкой детали под кораблём оно заметное, но прощать из-за него ошибку корабля
    /// нельзя.
    clear: f32,
    /// Вместе с округлением.
    whole: f32,
}

/// Найденное решение вместе с условиями, для которых оно найдено.
#[derive(Clone)]
struct Kept {
    pair: Vec<V6>,
    push: Vec<f32>,
    /// Точка отсчёта и жёсткость каждой строки.
    rows: Vec<(f32, f32)>,
    error: f32,
    solved: bool,
}

/// Память решателя: между шагами не освобождается.
#[derive(Default)]
pub struct Solver {
    speeds: Vec<f32>,
    line: Vec<f32>,
    /// Масса, которую чувствует строка: переводит недостачу импульса в скорость.
    felt: Vec<f32>,
    /// То же для прохода по связям: у касательных — общая.
    eases: Vec<f32>,
    push: Vec<f32>,
    /// Импульсы, с которых начинались догадки.
    start: Vec<f32>,
    change: Vec<f32>,
    /// Насколько импульс строки должен измениться сам по себе, при тех же скоростях.
    lack: Vec<f32>,
    modes: Vec<Modes>,
    bends: Vec<Bend>,
    /// `y − y свободное − Jᵀγ`: чего не хватает до равновесия.
    slope: Vec<V6>,
    /// Сумма величин, из которых сложена `slope`: по ней видно, что уже округление.
    sizes: Vec<f32>,
    step: Vec<V6>,
    pair: Vec<V6>,
    /// Сколько уступила каждая строка в прошлом раунде, блоков в секунду.
    gave: Vec<f32>,
    matrix: Vec<M6>,
    /// Отклик связей, по которому построена матрица.
    built: Vec<Bend>,
    cells: Vec<(u32, bool)>,
    /// Матрица разложена для нынешних плеч и `built`.
    ready: bool,
}

impl Solver {
    /// Плечи или состав связей сменились: прошлое разложение не годится.
    pub fn begin(&mut self, problem: &Problem, plan: &Plan) {
        self.ready = false;
        self.cells.clear();
        self.felt.clear();
        self.eases.clear();
        for group in &problem.groups {
            let count = group.count as usize;
            for p in 1..count {
                for q in 0..p {
                    self.cells.push(plan.cell(group.bodies[p], group.bodies[q]));
                }
            }
            for i in 0..group.rows as usize {
                self.felt.push(Problem::felt_mass(&problem.arms[group.first_arm as usize + i * count..][..count]));
            }
            self.eases.extend_from_slice(&self.felt[self.eases.len()..]);
            if let Allowed::Contact { .. } = group.allowed {
                // обе касательные делят один предел, и меряются они одной массой
                let n = self.felt.len();
                let both = self.felt[n - 2].min(self.felt[n - 1]);
                self.felt[n - 2] = both;
                self.felt[n - 1] = both;
                // касательные связаны через вращение тел: вместе они подвижнее, чем каждая сама по себе
                let arms = &problem.arms[group.first_arm as usize + count..][..2 * count];
                let (a, c) = (1.0 / self.eases[n - 2], 1.0 / self.eases[n - 1]);
                let b: f32 = (0..count).map(|k| dot6(&arms[k], &arms[count + k])).sum();
                let ease = 1.0 / ((a + c) * 0.5 + ((a - c) * (a - c) * 0.25 + b * b).sqrt());
                self.eases[n - 2] = ease;
                self.eases[n - 1] = ease;
            }
        }
    }

    /// Находит скорости `y` и импульсы строк. `masses` — `1/√m` каждого тела.
    ///
    /// Контракт: ответ — точное решение задачи, в которой желаемые скорости строк и свободные скорости тел отличаются от
    /// заданных не больше чем на `report.error`; импульсы строго в разрешённых пределах.
    pub fn solve(&mut self, problem: &mut Problem, plan: &Plan, masses: &[f32], y: &mut Vec<V6>, settings: &Settings) -> Report {
        let mut report = Report::default();
        self.push.clear();
        for group in &problem.groups {
            let rows = &problem.rows[group.first_row as usize..][..group.rows as usize];
            let mut wish = [0.0; MOST_ROWS];
            for i in 0..rows.len() {
                wish[i] = rows[i].impulse;
            }
            self.push.extend_from_slice(&permitted(group.allowed, rows, &wish)[..rows.len()]);
        }
        self.pair.clear();
        self.pair.extend_from_slice(&problem.free);
        self.carry(problem);
        self.start.clear();
        self.start.extend_from_slice(&self.push);
        let mut sweeps = settings.sweeps;
        let mut guesses = settings.most_guesses;
        while !self.settle(problem, plan, masses, settings, report.guesses + guesses, &mut report) {
            // догадки ходят по кругу: подойти к решению ближе и гадать оттуда
            self.push.clone_from(&self.start);
            self.sweep(problem, sweeps);
            report.steps += sweeps;
            self.start.clone_from(&self.push);
            if report.steps >= settings.most_sweeps {
                // не нашли точного — остаётся приближённое: импульсы в нём разрешены, а тела движутся ровно так, как они велят
                let fit = self.judge(problem, masses);
                report.error = fit.whole;
                report.solved = fit.clear <= settings.speed_error;
                self.push.clone_from(&self.start);
                break;
            }
            sweeps *= 2;
            // если массы очень разные, проходы помогают мало, а догадкам просто нужен разбег подлиннее
            guesses = 3 * settings.most_guesses;
        }
        if report.solved {
            self.load(problem, plan, masses, settings, &mut report);
        }
        y.clear();
        y.extend_from_slice(&self.pair);
        for (row, push) in problem.rows.iter_mut().zip(&self.push) {
            row.push = *push;
        }
        report
    }

    /// Добирает нагрузку раундами, пока связи не перестанут уступать.
    fn load(&mut self, problem: &mut Problem, plan: &Plan, masses: &[f32], settings: &Settings, report: &mut Report) {
        self.gave.clear();
        self.gave.resize(problem.rows.len(), 0.0);
        let mut moved = f32::INFINITY;
        let mut start = None;
        // раунд начинается у самого решения, по кругу здесь не ходят
        let last_guess = report.guesses + 2 * settings.most_guesses;
        while report.rounds < settings.most_rounds {
            let Some((part, most)) = self.gives(problem, settings.speed_error) else { break };
            let left = part / (1.0 - part);
            // тяжёлый груз на лёгкой цепи за раунд почти не сдвигается, хотя звенья ещё далеко не держат: смотрим и на них
            if moved * left <= settings.give && most <= settings.give {
                break;
            }
            let safe = self.keep(problem, report);
            // первый раунд почти даром: матрица та же. Не помог — нагрузка тяжелее, чем связь рассчитана
            let jumps = report.rounds > 0;
            if report.rounds == 1 && self.harden(problem, masses) {
                self.lean(problem, 0.0);
            } else {
                self.lean(problem, left);
            }
            start.get_or_insert_with(|| safe.clone());
            report.rounds += 1;
            if !self.settle(problem, plan, masses, settings, last_guess, report) {
                self.restore(problem, &safe, report);
                break;
            }
            // после прыжка доля убывания уже другая: её надо увидеть заново
            moved = if jumps && part > 0.0 {
                self.gave.fill(0.0);
                f32::INFINITY
            } else {
                let mut most = 0.0f32;
                for i in 0..self.pair.len() {
                    let mut by = self.pair[i];
                    push6(&mut by, &safe.pair[i], -1.0);
                    most = most.max(dot6(&by, &by).sqrt() * masses[i]);
                }
                most
            };
        }
        if let Some(start) = start {
            self.relent(problem, plan, masses, settings, report, &start);
        }
    }

    /// Связи, которые и после всех раундов уступают, спорят с другими: ни с какой силой они не удержат. Им возвращается
    /// прежняя мягкость и прежний импульс, иначе сила росла бы от шага к шагу без конца. Если с опорой спорит шарнир,
    /// уступает он один: пройти тело сквозь тело не должно.
    fn relent(&mut self, problem: &mut Problem, plan: &Plan, masses: &[f32], settings: &Settings, report: &mut Report, start: &Kept) {
        let last = self.keep(problem, report);
        let yields = |push: f32, row: &Row| row.firm && ((push - row.impulse) / row.stiffness).abs() > settings.give;
        let joints_yield = problem.groups.iter().any(|g| {
            let own = g.first_row as usize..g.first_row as usize + g.rows as usize;
            matches!(g.allowed, Allowed::Ranges) && own.into_iter().any(|i| yields(self.push[i], &problem.rows[i]))
        });
        for group in &problem.groups {
            let first = group.first_row as usize;
            let mut strained = [false; MOST_ROWS];
            for i in 0..group.rows as usize {
                strained[i] = yields(self.push[first + i], &problem.rows[first + i]);
            }
            if let Allowed::Contact { .. } = group.allowed {
                if joints_yield {
                    for i in first..first + group.rows as usize {
                        let (impulse, stiffness) = start.rows[i];
                        problem.rows[i].impulse = impulse;
                        problem.rows[i].stiffness = (stiffness * PRIORITY).min(self.felt[i] * HARDEST);
                    }
                    continue;
                }
                strained[1] |= strained[2];
                strained[2] = strained[1];
            }
            for i in 0..group.rows as usize {
                if strained[i] {
                    problem.rows[first + i].impulse = start.rows[first + i].0;
                    problem.rows[first + i].stiffness = start.rows[first + i].1;
                    report.strained += 1;
                }
            }
        }
        let last_guess = report.guesses + settings.most_guesses;
        if report.strained > 0 && !self.settle(problem, plan, masses, settings, last_guess, report) {
            self.restore(problem, if last.solved { &last } else { start }, report);
        }
    }

    fn keep(&self, problem: &Problem, report: &Report) -> Kept {
        Kept {
            pair: self.pair.clone(),
            push: self.push.clone(),
            rows: problem.rows.iter().map(|r| (r.impulse, r.stiffness)).collect(),
            error: report.error,
            solved: report.solved,
        }
    }

    fn restore(&mut self, problem: &mut Problem, kept: &Kept, report: &mut Report) {
        self.pair.clone_from(&kept.pair);
        self.push.clone_from(&kept.push);
        for (row, (impulse, stiffness)) in problem.rows.iter_mut().zip(&kept.rows) {
            row.impulse = *impulse;
            row.stiffness = *stiffness;
        }
        report.error = kept.error;
        report.solved = kept.solved;
    }

    /// Делает жёсткие строки жёстче: теперь по массе всей группы — больше ни одной связи не понадобится. `false` — уже.
    fn harden(&self, problem: &mut Problem, masses: &[f32]) -> bool {
        let whole: f32 = masses.iter().map(|m| 1.0 / (m * m)).sum();
        let mut any = false;
        for (row, felt) in problem.rows.iter_mut().zip(&self.felt) {
            let enough = (whole * FIRMNESS).min(felt * HARDEST);
            if row.firm && row.stiffness < enough {
                row.stiffness = enough;
                any = true;
            }
        }
        any
    }

    /// Прошлые импульсы уже действуют: с них догадка и начинается.
    fn carry(&mut self, problem: &Problem) {
        for group in &problem.groups {
            let count = group.count as usize;
            for i in 0..group.rows as usize {
                let push = self.push[group.first_row as usize + i];
                if push != 0.0 {
                    for k in 0..count {
                        push6(&mut self.pair[group.bodies[k] as usize], &problem.arms[group.first_arm as usize + i * count + k], push);
                    }
                }
            }
        }
    }

    /// Проходит по связям по очереди: каждая подбирает свой импульс так, будто остальные верны.
    ///
    /// Каждый такой шаг уменьшает ошибку задачи, поэтому проходы никогда не уводят от решения — но подходят к нему медленно.
    fn sweep(&mut self, problem: &Problem, times: u32) {
        self.pair.clear();
        self.pair.extend_from_slice(&problem.free);
        self.carry(problem);
        for time in 0..times {
            // туда и обратно: иначе нагрузка по стопке идёт только в одну сторону
            for n in 0..problem.groups.len() {
                let g = if time % 2 == 0 { n } else { problem.groups.len() - 1 - n };
                let group = &problem.groups[g];
                let (first, count) = (group.first_row as usize, group.count as usize);
                let rows = &problem.rows[first..][..group.rows as usize];
                let arms = &problem.arms[group.first_arm as usize..][..rows.len() * count];
                let mut change = |own: std::ops::Range<usize>| {
                    let mut wish = [0.0; MOST_ROWS];
                    wish[..rows.len()].copy_from_slice(&self.push[first..][..rows.len()]);
                    for i in own.clone() {
                        let mut speed = 0.0;
                        for k in 0..count {
                            speed += dot6(&arms[i * count + k], &self.pair[group.bodies[k] as usize]);
                        }
                        let push = self.push[first + i];
                        let short = rows[i].target - speed - (push - rows[i].impulse) / rows[i].stiffness;
                        wish[i] = push + short / (1.0 / self.eases[first + i] + 1.0 / rows[i].stiffness);
                    }
                    let push = permitted(group.allowed, rows, &wish);
                    for i in own {
                        let by = push[i] - self.push[first + i];
                        if by != 0.0 {
                            self.push[first + i] = push[i];
                            for k in 0..count {
                                push6(&mut self.pair[group.bodies[k] as usize], &arms[i * count + k], by);
                            }
                        }
                    }
                };
                match group.allowed {
                    Allowed::Contact { .. } => {
                        change(0..1);
                        change(1..3);
                    }
                    Allowed::Ranges => (0..rows.len()).for_each(|i| change(i..i + 1)),
                }
            }
        }
    }

    /// Ищет решение парой «скорости `pair` и импульсы `push`». `false` — не нашлось, а догадок уже `last_guess`.
    fn settle(&mut self, problem: &Problem, plan: &Plan, masses: &[f32], settings: &Settings, last_guess: u32, report: &mut Report) -> bool {
        loop {
            let fit = self.judge(problem, masses);
            report.error = fit.whole;
            report.solved = fit.clear <= settings.speed_error;
            if report.solved || report.guesses >= last_guess {
                break;
            }
            report.guesses += 1;
            self.aim(problem, plan, report);
            for i in 0..self.pair.len() {
                push6(&mut self.pair[i], &self.step[i], 1.0);
            }
            for (push, change) in self.push.iter_mut().zip(&self.change) {
                *push += change;
            }
        }
        report.solved
    }

    /// Решает по скоростям `pair` и импульсам `push`, что делает каждая связь, и меряет, насколько пара далека от решения.
    ///
    /// Импульсы, вышедшие за разрешённое, возвращаются на предел: решение всегда из разрешённых.
    fn judge(&mut self, problem: &Problem, masses: &[f32]) -> Fit {
        problem.speeds(&self.pair, &mut self.speeds);
        self.modes.clear();
        self.bends.clear();
        self.lack.clear();
        let mut worst = 0.0f32;
        for group in &problem.groups {
            let first = group.first_row as usize;
            let rows = &problem.rows[first..][..group.rows as usize];
            let push = &mut self.push[first..][..rows.len()];
            let speeds = &self.speeds[first..][..rows.len()];
            let felt = &self.felt[first..][..rows.len()];
            let mut modes = [Mode::Low; MOST_ROWS];
            let mut bend = [0.0; MOST_ROWS];
            // чего не хватает скорости строки при нынешнем импульсе; у держащей связи в решении — ноль
            let miss = |i: usize, push: f32| rows[i].target - speeds[i] - (push - rows[i].impulse) / rows[i].stiffness;
            // сам импульс записан с округлением: под кораблём это больше, чем нужно всей лёгкой детали
            let grain = |i: usize, push: f32| (rows[i].impulse.abs() + push.abs()) * f32::EPSILON / rows[i].stiffness;
            let mut plain = |i: usize, low: f32, high: f32| {
                let short = miss(i, push[i]);
                let wish = push[i] + felt[i] * short;
                if wish > low && wish < high {
                    modes[i] = Mode::Holds;
                    bend[i] = rows[i].stiffness;
                    // импульс мог выйти за предел на округление или пока связь переключалась
                    let kept = push[i].max(low).min(high);
                    worst = worst.max(short.abs() - grain(i, push[i])).max((push[i] - kept).abs() / felt[i]);
                    self.lack.push(rows[i].stiffness * miss(i, kept));
                    push[i] = kept;
                } else {
                    let limit = if wish <= low { low } else { high };
                    if wish > low {
                        modes[i] = Mode::High;
                    }
                    worst = worst.max((push[i] - limit).abs() / felt[i]);
                    self.lack.push(0.0);
                    push[i] = limit;
                }
            };
            match group.allowed {
                Allowed::Contact { grip } => {
                    plain(0, rows[0].low, rows[0].high);
                    let (a, b) = (miss(1, push[1]), miss(2, push[2]));
                    let (c, d) = (felt[1], rows[1].stiffness);
                    let (x, y) = (push[1] + c * a, push[2] + c * b);
                    let size = (x * x + y * y).sqrt();
                    if grip <= 0.0 {
                        worst = worst.max((push[1] * push[1] + push[2] * push[2]).sqrt() / c);
                        push[1] = 0.0;
                        push[2] = 0.0;
                        self.lack.push(0.0);
                        self.lack.push(0.0);
                    } else if size <= grip {
                        // трение в своём пределе может остановить это движение — значит, держит
                        modes[1] = Mode::Holds;
                        bend[1] = d;
                        bend[3] = d;
                        worst = worst.max((a * a + b * b).sqrt() - grain(1, push[1]).max(grain(2, push[2])));
                        let was = (push[1] * push[1] + push[2] * push[2]).sqrt();
                        if was > grip {
                            worst = worst.max((was - grip) / c);
                            push[1] *= grip / was;
                            push[2] *= grip / was;
                        }
                        self.lack.push(d * miss(1, push[1]));
                        self.lack.push(d * miss(2, push[2]));
                    } else {
                        modes[1] = Mode::Slides;
                        let (x, y) = (x / size, y / size);
                        // скользящий контакт держит ровно свой предел; шаг шёл по касательной к окружности и сошёл с неё
                        let was = (push[1] * push[1] + push[2] * push[2]).sqrt();
                        if was > grip * 0.1 {
                            push[1] *= grip / was;
                            push[2] *= grip / was;
                        } else {
                            push[1] = grip * x;
                            push[2] = grip * y;
                        }
                        // при малом повороте скорости на угол импульс поворачивается на тот же угол
                        let loose = size - grip + c / d * grip;
                        let part = c * grip / loose;
                        bend[1] = part * y * y;
                        bend[2] = -part * x * y;
                        bend[3] = part * x * x;
                        // насколько импульс не вдоль скольжения: вдоль — исправить сразу, поперёк — с учётом отклика
                        let (u, v) = (grip * x - push[1], grip * y - push[2]);
                        let along = u * x + v * y;
                        let across = (v * x - u * y) * size / loose;
                        self.lack.push(along * x - across * y);
                        self.lack.push(along * y + across * x);
                        worst = worst.max((u * u + v * v).sqrt() / c);
                    }
                }
                Allowed::Ranges => {
                    for i in 0..rows.len() {
                        plain(i, rows[i].low, rows[i].high);
                    }
                }
            }
            self.modes.push(modes);
            self.bends.push(bend);
        }
        weigh(problem, &self.pair, &self.push, &mut self.slope, &mut self.sizes);
        let mut fit = self.balance(masses);
        fit.clear = fit.clear.max(worst);
        fit.whole = fit.whole.max(worst);
        fit
    }

    /// Насколько тела не в равновесии с импульсами.
    fn balance(&self, masses: &[f32]) -> Fit {
        let mut fit = Fit::default();
        for i in 0..masses.len() {
            let error = dot6(&self.slope[i], &self.slope[i]).sqrt() * masses[i];
            fit.whole = fit.whole.max(error);
            fit.clear = fit.clear.max(error - self.sizes[i] * masses[i] * GRAIN);
        }
        fit
    }

    /// Находит шаг скоростей и импульсов, который убирает невязку `slope` и недостачу `lack`.
    fn aim(&mut self, problem: &Problem, plan: &Plan, report: &mut Report) {
        if !self.ready || self.built != self.bends {
            self.built.clear();
            self.built.extend_from_slice(&self.bends);
            self.assemble(problem, plan);
            plan.factor(&mut self.matrix);
            self.ready = true;
            report.factorings += 1;
        }
        self.step.clear();
        for slope in &self.slope {
            self.step.push(slope.map(|c| -c));
        }
        for group in &problem.groups {
            let count = group.count as usize;
            for i in 0..group.rows as usize {
                let lack = self.lack[group.first_row as usize + i];
                if lack != 0.0 {
                    for k in 0..count {
                        push6(&mut self.step[group.bodies[k] as usize], &problem.arms[group.first_arm as usize + i * count + k], lack);
                    }
                }
            }
        }
        plan.solve(&self.matrix, &mut self.step);
        problem.speeds(&self.step, &mut self.line);
        self.change.clear();
        for (group, bend) in problem.groups.iter().zip(&self.built) {
            let first = group.first_row as usize;
            let line = &self.line[first..][..group.rows as usize];
            let lack = &self.lack[first..][..line.len()];
            match group.allowed {
                Allowed::Contact { .. } => {
                    self.change.push(lack[0] - bend[0] * line[0]);
                    self.change.push(lack[1] - bend[1] * line[1] - bend[2] * line[2]);
                    self.change.push(lack[2] - bend[2] * line[1] - bend[3] * line[2]);
                }
                Allowed::Ranges => {
                    for i in 0..line.len() {
                        self.change.push(lack[i] - bend[i] * line[i]);
                    }
                }
            }
        }
    }

    fn assemble(&mut self, problem: &Problem, plan: &Plan) {
        plan.identity(&mut self.matrix);
        let mut next = 0;
        for (group, bend) in problem.groups.iter().zip(&self.built) {
            let count = group.count as usize;
            let cells = next;
            next += count * (count - 1) / 2;
            if *bend == [0.0; MOST_ROWS] {
                continue;
            }
            let arms = &problem.arms[group.first_arm as usize..][..group.rows as usize * count];
            for i in 0..group.rows as usize {
                // строка матрицы отклика: у опоры касательные связаны между собой
                let (own, other, with) = match group.allowed {
                    Allowed::Contact { .. } => match i {
                        0 => (bend[0], 0.0, 0),
                        1 => (bend[1], bend[2], 2),
                        _ => (bend[3], bend[2], 1),
                    },
                    Allowed::Ranges => (bend[i], 0.0, 0),
                };
                if own == 0.0 && other == 0.0 {
                    continue;
                }
                let mut cell = cells;
                for p in 0..count {
                    let mut pushed = [0.0; 6];
                    push6(&mut pushed, &arms[i * count + p], own);
                    if other != 0.0 {
                        push6(&mut pushed, &arms[with * count + p], other);
                    }
                    let place = plan.cell(group.bodies[p], group.bodies[p]).0 as usize;
                    push_outer(&mut self.matrix[place], &pushed, &arms[i * count + p]);
                    for q in 0..p {
                        let (at, turned) = self.cells[cell];
                        cell += 1;
                        let arm = &arms[i * count + q];
                        if turned {
                            push_outer(&mut self.matrix[at as usize], arm, &pushed);
                        } else {
                            push_outer(&mut self.matrix[at as usize], &pushed, arm);
                        }
                    }
                }
            }
        }
    }

    /// Какая доля уступки остаётся от раунда к раунду и сколько уступает самая слабая строка. `None` — все держат и так.
    fn gives(&mut self, problem: &Problem, least: f32) -> Option<(f32, f32)> {
        let mut most = 0.0f32;
        let (mut both, mut last) = (0.0f64, 0.0f64);
        for (i, row) in problem.rows.iter().enumerate() {
            // столько строка уступила: в решении импульс вырос ровно на жёсткость, умноженную на это
            let gave = if row.firm { (self.push[i] - row.impulse) / row.stiffness } else { 0.0 };
            most = most.max(gave.abs());
            let before = self.gave[i];
            both += gave as f64 * before as f64 * row.stiffness as f64;
            last += before as f64 * before as f64 * row.stiffness as f64;
            self.gave[i] = gave;
        }
        (most > least * 0.05).then_some((if last > 0.0 { (both / last).clamp(0.0, 0.99) as f32 } else { 0.0 }, most))
    }

    /// Найденные импульсы жёстких строк становятся точкой отсчёта, сразу с остатком, который к ним ещё добавился бы:
    /// `left` — во сколько раз он больше последнего раунда.
    ///
    /// Ошибиться здесь не страшно: от точки отсчёта зависит только то, сколько связь уступит, и следующий раунд это покажет.
    fn lean(&self, problem: &mut Problem, left: f32) {
        for group in &problem.groups {
            let first = group.first_row as usize;
            let rows = &mut problem.rows[first..][..group.rows as usize];
            let mut wish = [0.0; MOST_ROWS];
            for i in 0..rows.len() {
                wish[i] = self.push[first + i] + left * rows[i].stiffness * self.gave[first + i];
            }
            let from = permitted(group.allowed, rows, &wish);
            for i in 0..rows.len() {
                if rows[i].firm {
                    rows[i].impulse = from[i];
                }
            }
        }
    }
}

/// Невязка тел: `y − y свободное − Jᵀγ`, и сумма величин, из которых она сложена.
fn weigh(problem: &Problem, y: &[V6], push: &[f32], slope: &mut Vec<V6>, sizes: &mut Vec<f32>) {
    slope.clear();
    sizes.clear();
    for (now, free) in y.iter().zip(&problem.free) {
        let mut away = *now;
        push6(&mut away, free, -1.0);
        slope.push(away);
        sizes.push(dot6(now, now).sqrt() + dot6(free, free).sqrt());
    }
    for group in &problem.groups {
        let count = group.count as usize;
        for i in 0..group.rows as usize {
            let push = push[group.first_row as usize + i];
            if push != 0.0 {
                for k in 0..count {
                    let body = group.bodies[k] as usize;
                    let arm = &problem.arms[group.first_arm as usize + i * count + k];
                    push6(&mut slope[body], arm, -push);
                    sizes[body] += push.abs() * dot6(arm, arm).sqrt();
                }
            }
        }
    }
}
