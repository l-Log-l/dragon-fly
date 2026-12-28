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
//! **Нагрузка.** Каждая связь жёстче своего самого лёгкого тела в сто раз. Режимы при этом находятся легко, `f32` хватает, а
//! сила в споре связей (тело зажато, петля шарниров не сходится) остаётся умеренной. Зато под большой нагрузкой такая связь
//! уступает. Жёстче её не делают: лёгкому телу это портит точность, а соседям сбивает режимы. Вместо этого раунд за раундом
//! ищется импульс, с которым она уступать перестанет ([`Solver::bear`]): пока режимы те же, это линейная задача, разложенная
//! матрица — почти её обращение, и хватает нескольких сопряжённых шагов. Между раундами решение ищут грубо, точно — один раз,
//! в конце.
//!
//! **Большая куча** решается иначе: проходами ([`crate::sweep`]). Матрица у неё густая, раскладывать её пришлось бы после каждой
//! догадки. Если тяжёлое в ней лежит на лёгком, проходы до низа не достают, и ответ доводят точные шаги ([`Solver::lift`]): какие
//! связи держат, проходы уже нашли, и матрицу раскладывают считаные разы. Ответ приближённый, и насколько — говорит сам
//! ([`Report::loose`]).

use crate::burden::Tree;
use crate::crew::Crew;
use crate::plan::Plan;
use crate::problem::{permitted, Allowed, Problem, Row, MOST_ROWS};
use crate::small::{dot6, push6, push_outer, M6, V6};
use crate::sweep::Sweeps;

#[derive(Clone, Copy, Debug)]
pub struct Settings {
    /// Допустимая ошибка, блоков в секунду: и у скорости тела, и у скорости, которую держит связь.
    pub speed_error: f32,
    /// Столько догадок подряд, не ставших вдвое ближе к ответу, — и пора к проходам.
    pub patience: u32,
    /// Проходов по связям, если догадки не сошлись; в следующий раз — вдвое больше.
    pub sweeps: u32,
    /// Больше проходов за одно решение не делать.
    pub most_sweeps: u32,
    /// Нагрузку добирают, пока связи уступают больше, блоков в секунду.
    pub give: f32,
    pub most_rounds: u32,
    /// Большую кучу решают проходами, пока худшая связь нарушена больше, — и не больше стольких.
    pub loose: f32,
    pub passes: u32,
    /// Точных шагов на кучу, которая проходам не далась.
    pub lifts: u32,
}

impl Default for Settings {
    fn default() -> Self {
        Settings { speed_error: 2e-4, patience: 6, sweeps: 8, most_sweeps: 248, give: GIVE, most_rounds: 16, loose: 0.02, passes: 8, lifts: 6 }
    }
}

#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Report {
    /// Догадок, проходов по связям, разложений матрицы.
    pub guesses: u32,
    pub sweeps: u32,
    pub factorings: u32,
    /// Умножений во всех этих разложениях, см. [`Plan::cost`].
    pub multiplied: u64,
    /// Раундов, в которых добиралась нагрузка, и сопряжённых шагов в них.
    pub rounds: u32,
    pub steps: u32,
    /// Ошибка худшего тела или связи, блоков в секунду.
    pub error: f32,
    pub solved: bool,
    /// Строк, которым не договориться: они уступают с прежней силой.
    pub strained: u32,
    /// Так решают большую кучу. Точности [`Settings::speed_error`] такой ответ не обещает; `error` — насколько худшую связь поправил
    /// последний проход, а нарушена она после него не больше чем в [`PROMISE`] раз сильнее.
    pub loose: bool,
}

/// Во сколько раз худшая связь приближённого ответа может быть нарушена сильнее, чем он обещает. Это граница с запасом: из 17 тысяч решений
/// груд, где массы разнятся в сто раз, за единицу вышли 7 %, за полтора — 21, а самое большое — 2,1.
pub const PROMISE: f64 = 3.0;

impl Report {
    /// Во что обошлось решение, наносекунды быстрого ядра: по счёту операций, поэтому на любой машине одинаково. Числа подобраны по
    /// замерам куч, кораблей и ударов.
    pub fn effort(&self, rows: usize, bodies: usize) -> u64 {
        let [guesses, sweeps, factorings, steps, rounds] = [self.guesses, self.sweeps, self.factorings, self.steps, self.rounds].map(u64::from);
        let rows = rows as u64 * (19 + 17 * guesses + 14 * sweeps + 15 * steps + 18 * rounds);
        380 + rows + bodies as u64 * 310 * factorings + self.multiplied / 9
    }
}

/// Связь, которая и после всех раундов уступает больше стольких блоков в секунду, спорит с другими.
pub const GIVE: f32 = 5e-3;
/// Во столько раз связь жёстче, чем нужно её самому лёгкому телу.
pub const FIRMNESS: f32 = 100.0;
/// Во столько раз мягче становится шарнир, который спорит с опорой.
const PRIORITY: f32 = 100.0;
/// Пока нагрузка не добрана, решение ищут не точнее, чем уступают связи: ошибка может быть во столько раз больше.
const ROUGH: f32 = 2.0;
/// Сопряжённые шаги прекращаются, когда мера уступки убыла до такой доли, а самих шагов — не больше стольких. Режимы от новых
/// импульсов всё равно сменятся, а остаток доберёт следующий раунд.
const CLOSE: f32 = 0.1;
const STEPS: u32 = 64;
/// Один раунд делает столько же, сколько сделали бы простые «принять нынешнюю силу за точку отсчёта», — числом в столько раз
/// больше тяжести нагрузки. Без предела метод накачивал бы напряжение там, где связи спорят.
const TRUST: f32 = 3.0;
/// Столько раз ищут, кто ещё спорит.
const QUARRELS: u32 = 3;
/// Столько раундов подряд без толку — спор.
const LULL: u32 = 3;
/// Меньшая доля уступки, которую убавит простой раунд, — уже округление: остался спор, и сила тут не поможет.
const VAIN: f32 = 3e-6;
/// Раунд проходит весь найденный путь или его долю: каждая следующая во столько раз короче, а короче последней — простой раунд.
const SHORTER: f32 = 0.25;
const SHORTEST: f32 = 1e-3;
/// Доля пути годится, если дала хотя бы столько от обещанного наклоном; без препятствий выходит половина.
const WORTH: f32 = 0.1;
/// Проходами решается куча, где тел больше стольких, а связанных пар больше, чем тел. В меньшей точное решение не дороже, а в цепочке, как
/// бы длинна она ни была, матрица раскладывается почти даром.
const CROWD: usize = 80;
/// Проходы тянут цепочку долго, даже когда на ней что-то лежит, поэтому каждый шарнир прибавляет к этому порогу ещё столько пар.
const CHAINED: f32 = 0.5;
/// Не для проходов — тело, которое во столько раз тяжелее того, на чём держится, и башня, где нагрузка копится сильнее: чтобы донести её
/// до низа, проходов понадобились бы сотни.
const OVERLOAD: f32 = 10.0;
const TOWERING: f32 = 20.0;
/// Поднимая нагрузку такой кучи, связи берут во столько раз жёстче обычного (степень двойки: возвращаются без округления), а после точных
/// шагов делают ещё столько проходов.
const FIRMER: f32 = 4.0;
const SMOOTH: u32 = 4;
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
    /// Сколько уступает худшая из держащих связей.
    gave: f32,
}

/// Память решателя: между шагами не освобождается.
#[derive(Default)]
pub struct Solver {
    /// Пары связанных тел и порядок их исключения.
    links: Vec<(u32, u32)>,
    plan: Plan,
    /// Связей так много, что начинать дешевле с проходов.
    thick: bool,
    sweeps: Sweeps,
    /// Всё ли готово к точному решению.
    exact: bool,
    speeds: Vec<f32>,
    line: Vec<f32>,
    /// Масса, которую чувствует строка: переводит недостачу импульса в скорость.
    felt: Vec<f32>,
    /// Длины плеч.
    reach: Vec<f32>,
    /// То же для прохода по связям: у касательных — общая.
    eases: Vec<f32>,
    push: Vec<f32>,
    /// Импульсы лучшей из догадок: с них начинают проходы.
    best: Vec<f32>,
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
    /// Какими были точки отсчёта, пока нагрузку не добирали.
    start: Vec<f32>,
    /// Строки, которые спорят с другими.
    loose: Vec<u32>,
    /// Какой жёсткости были шарниры, уступившие в прошлом решении.
    eased: Vec<(u32, f32)>,
    /// Сопряжённые шаги: чего просят связи и что это даст; куда идём и что это даёт — связям и телам.
    asks: Vec<f32>,
    gains: Vec<f32>,
    way: Vec<f32>,
    way_gains: Vec<f32>,
    way_step: Vec<V6>,
    /// Весь путь: импульсы связей и скорости тел.
    sum: Vec<f32>,
    sum_step: Vec<V6>,
    /// Куда он ведёт импульсы и что из этого разрешено.
    wish: Vec<f32>,
    offer: Vec<f32>,
    matrix: Vec<M6>,
    /// Отклик связей, по которому построена матрица.
    built: Vec<Bend>,
    cells: Vec<(u32, bool)>,
    tree: Tree,
    /// Матрица разложена для нынешних плеч и `built`.
    ready: bool,
}

impl Solver {
    /// Плечи или состав связей сменились: прошлое разложение не годится. `links` — пары связанных тел (меньшее, большее), по
    /// возрастанию и без повторов; `places` — где стоят тела: большую кучу по ним делят между потоками, единица любая.
    pub fn begin(&mut self, problem: &Problem, links: &[(u32, u32)], places: &[[i32; 3]]) {
        self.links.clear();
        self.links.extend_from_slice(links);
        self.eased.clear();
        let chains = problem.groups.iter().filter(|group| group.count > 1 && group.allowed == Allowed::Ranges).count();
        self.thick = problem.free.len() > CROWD && links.len() as f32 > problem.free.len() as f32 + chains as f32 * CHAINED;
        self.exact = false;
        if self.thick {
            self.sweeps.begin(problem, places);
        }
    }

    /// Большая ли это куча: её решают проходами, а не точно.
    pub fn thick(&self) -> bool {
        self.thick
    }

    /// Готовится решать точно.
    fn sharpen(&mut self, problem: &Problem) {
        self.exact = true;
        self.plan.prepare(problem.free.len(), &self.links);
        self.ready = false;
        self.cells.clear();
        self.felt.clear();
        self.eases.clear();
        self.reach.clear();
        self.reach.extend(problem.arms.iter().map(|arm| dot6(arm, arm).sqrt()));
        for group in &problem.groups {
            let count = group.count as usize;
            for p in 1..count {
                for q in 0..p {
                    self.cells.push(self.plan.cell(group.bodies[p], group.bodies[q]));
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
    ///
    /// `crew` — кто поможет с большой кучей. Ответ от этого не меняется.
    pub fn solve(&mut self, problem: &mut Problem, masses: &[f32], y: &mut Vec<V6>, settings: &Settings, crew: Option<&dyn Crew>) -> Report {
        let mut report = Report::default();
        if self.thick && self.roll(problem, masses, y, settings, crew, &mut report) {
            return report;
        }
        if !self.exact {
            self.sharpen(problem);
        }
        let plan = std::mem::take(&mut self.plan);
        self.hit(problem, &plan, masses, settings, &mut report);
        self.plan = plan;
        y.clear();
        y.extend_from_slice(&self.pair);
        for (row, push) in problem.rows.iter_mut().zip(&self.push) {
            row.push = *push;
        }
        report
    }

    /// Ищет ответ проходами. `false` — нагрузка не по ним: тяжёлое лежит на лёгком, и такую кучу надо решать точно.
    fn roll(&mut self, problem: &mut Problem, masses: &[f32], y: &mut Vec<V6>, settings: &Settings, crew: Option<&dyn Crew>, report: &mut Report) -> bool {
        let (sweeps, error) = self.sweeps.run(problem, settings.loose, settings.passes, crew);
        report.sweeps = sweeps;
        let pushes = &self.sweeps.pushes;
        let burden = self.tree.burden(problem, masses, |_, group| {
            let first = group.first_row as usize;
            (first..first + group.rows as usize).fold(0.0f32, |most, i| if pushes[i] != 0.0 { most.max(problem.rows[i].stiffness) } else { most })
        });
        let hard = self.tree.overload(masses) > OVERLOAD || burden > TOWERING;
        let mut error = error;
        if hard {
            error = self.lift(problem, masses, settings, crew, report);
        }
        (report.solved, report.loose, report.error) = (true, true, error);
        y.clone_from(&self.sweeps.speeds);
        for (row, push) in problem.rows.iter_mut().zip(&self.sweeps.pushes) {
            row.push = *push;
            if row.firm {
                row.impulse = push * row.share();
            }
        }
        for group in &mut problem.groups {
            if let Allowed::Contact { press, .. } = &mut group.allowed {
                *press = self.sweeps.pushes[group.first_row as usize];
            }
        }
        true
    }

    /// Решает кучу, которая не далась проходам: тяжёлое лежит на лёгком, и до низа нагрузка так доходит слишком долго.
    ///
    /// Зато проходы почти верно нашли, какие связи держат. Оттуда идут точные шаги: каждый разносит нагрузку по всей куче разом, а
    /// найденный импульс сразу становится точкой отсчёта следующего. Ошибка с каждым шагом убывает на четверть-треть. Напоследок ещё
    /// несколько проходов сглаживают то, что шаги оставили у лёгких тел. (По мотивам Silcowitz, Niebe, Erleben, 2010.)
    fn lift(&mut self, problem: &mut Problem, masses: &[f32], settings: &Settings, crew: Option<&dyn Crew>, report: &mut Report) -> f32 {
        // чужие точки отсчёта и жёсткость потом вернутся на место
        self.start.clear();
        self.start.extend(problem.rows.iter().map(|row| row.impulse));
        let firmer = |row: &Row| row.firm && row.soft == 0.0;
        problem.rows.iter_mut().filter(|row| firmer(row)).for_each(|row| row.stiffness *= FIRMER);
        if !self.exact {
            self.sharpen(problem);
        }
        self.ready = false;
        let plan = std::mem::take(&mut self.plan);
        self.push.clone_from(&self.sweeps.pushes);
        self.pair.clone_from(&self.sweeps.speeds);
        for _ in 0..settings.lifts {
            for (row, push) in problem.rows.iter_mut().zip(&self.push).filter(|(row, _)| row.firm) {
                row.impulse = push.max(row.low).min(row.high) * row.share();
            }
            let fit = self.judge(problem, masses);
            if fit.clear <= settings.loose {
                break;
            }
            report.guesses += 1;
            self.aim(problem, &plan, report);
            for i in 0..self.pair.len() {
                push6(&mut self.pair[i], &self.step[i], 1.0);
            }
            for (push, change) in self.push.iter_mut().zip(&self.change) {
                *push += change;
            }
        }
        self.plan = plan;
        self.ready = false;
        for (row, impulse) in problem.rows.iter_mut().zip(&self.start) {
            row.impulse = *impulse;
            if firmer(row) {
                row.stiffness /= FIRMER;
            }
        }
        let (sweeps, error) = self.sweeps.lean(problem, &self.push, SMOOTH, crew);
        report.sweeps += sweeps;
        error
    }

    fn hit(&mut self, problem: &mut Problem, plan: &Plan, masses: &[f32], settings: &Settings, report: &mut Report) {
        // спор прошлого решения мог кончиться вместе с ним
        for (i, stiffness) in self.eased.drain(..) {
            problem.rows[i as usize].stiffness = stiffness;
            self.ready = false;
        }
        self.recall(problem);
        if self.find(problem, plan, masses, settings, ROUGH, report) {
            self.load(problem, plan, masses, settings, report);
            if !report.solved {
                self.find(problem, plan, masses, settings, 0.0, report);
            }
        }
    }

    /// Ищет решение догадками, а если они пошли по кругу — подходит ближе проходами и гадает оттуда.
    ///
    /// `rough` — ошибка, которую можно оставить, в долях худшей уступки: пока нагрузка не добрана, точнее незачем.
    fn find(&mut self, problem: &Problem, plan: &Plan, masses: &[f32], settings: &Settings, rough: f32, report: &mut Report) -> bool {
        let mut sweeps = settings.sweeps;
        while !self.settle(problem, plan, masses, settings, rough, report) {
            self.push.clone_from(&self.best);
            self.sweep(problem, sweeps);
            report.sweeps += sweeps;
            if report.sweeps >= settings.most_sweeps {
                // не нашли точного — остаётся приближённое: импульсы в нём разрешены, а тела движутся ровно так, как они велят
                self.best.clone_from(&self.push);
                let fit = self.judge(problem, masses);
                report.error = fit.whole;
                report.solved = fit.clear <= settings.speed_error;
                self.push.clone_from(&self.best);
                return false;
            }
            sweeps *= 2;
        }
        true
    }

    /// Добирает нагрузку. Связи, которым не договориться, в этом не участвуют: они уступают с прежней силой. Если точки отсчёта
    /// сменились, решение надо найти заново — об этом скажет `report.solved`.
    fn load(&mut self, problem: &mut Problem, plan: &Plan, masses: &[f32], settings: &Settings, report: &mut Report) {
        self.start.clear();
        self.start.extend(problem.rows.iter().map(|r| r.impulse));
        self.loose.clear();
        for _ in 0..QUARRELS {
            if self.raise(problem, plan, masses, settings, report) || !self.relent(problem, settings, report) {
                break;
            }
            if !self.find(problem, plan, masses, settings, ROUGH, report) {
                break;
            }
        }
        report.strained = self.loose.len() as u32;
        for &i in &self.loose {
            problem.rows[i as usize].firm = true;
        }
    }

    /// Прибавляет держащим связям импульс раунд за раундом, пока они не перестанут уступать. `false` — кто-то с кем-то спорит.
    fn raise(&mut self, problem: &mut Problem, plan: &Plan, masses: &[f32], settings: &Settings, report: &mut Report) -> bool {
        let all: f32 = masses.iter().map(|m| 1.0 / (m * m)).sum();
        let (mut least, mut idle, mut guesses) = (f32::INFINITY, 0, 0);
        for _ in 0..settings.most_rounds {
            let (mut whole, mut most, late) = self.ask(problem);
            if late > settings.give && most <= settings.give {
                // Остальные уже держат, а эта связь снова прижалась только что: матрица помнит её отпущенной, и прибавить ей нечего.
                // Но её точка отсчёта — от прошлого удара: забыть о ней значит оттолкнуть тело от места, где оно уже стоит.
                self.ready = false;
                (whole, most, _) = self.ask(problem);
            }
            if most <= settings.speed_error * 0.05 {
                return true;
            }
            // Раунд, от которого мера не убыла и вдвое, ничего не дал. Если режимы при этом стояли, остался один спор; если
            // менялись, стоит попробовать ещё.
            idle = match whole > least * 0.5 {
                true if report.guesses == guesses => LULL,
                true => idle + 1,
                false => 0,
            };
            if idle >= LULL {
                return false;
            }
            least = least.min(whole);
            guesses = report.guesses;
            if !self.ready {
                self.build(problem, plan, report);
            }
            // Чем тяжелее груз, тем незаметнее, что он падает: в цепи из ста звеньев каждое уступает чуть-чуть, а груз на конце
            // разгоняется свободно. Поэтому, сколько ещё можно уступать, решает не сама уступка, а тяжесть.
            let modes = &self.modes;
            let burden = 1.0 + self.tree.burden(problem, masses, |g, group| {
                let rows = &problem.rows[group.first_row as usize..][..group.rows as usize];
                rows.iter().zip(&modes[g]).fold(0.0, |most, (row, mode)| if row.firm && *mode == Mode::Holds { most.max(row.stiffness) } else { most })
            });
            if most <= settings.give && whole * burden <= settings.give * settings.give * all {
                return true;
            }
            if !self.bear(problem, plan, whole, 1.0 / (TRUST * burden), report) {
                return false;
            }
            report.rounds += 1;
            if !self.find(problem, plan, masses, settings, ROUGH, report) {
                return false;
            }
        }
        false
    }

    /// Записывает, сколько импульса не хватает держащим связям, чтобы не уступать. Отвечает мерой — `Σ D·уступка²`, худшей уступкой,
    /// блоков в секунду, и худшей из тех, о которых разложенная матрица ещё не знает.
    fn ask(&mut self, problem: &Problem) -> (f32, f32, f32) {
        self.asks.clear();
        let (mut whole, mut most, mut late) = (0.0f32, 0.0f32, 0.0f32);
        for (g, (group, modes)) in problem.groups.iter().zip(&self.modes).enumerate() {
            for i in 0..group.rows as usize {
                let row = &problem.rows[self.asks.len()];
                // режим только что сменился, а матрица ещё прежняя: такую связь она не поднимет
                let known = !self.ready || match group.allowed {
                    Allowed::Contact { .. } if i > 0 => self.built[g][1] != 0.0 && self.built[g][2] == 0.0,
                    _ => self.built[g][i] != 0.0,
                };
                // в решении импульс вырос ровно на жёсткость, умноженную на уступку; у упругой часть её законная
                let mut ask = if row.firm && modes[i] == Mode::Holds { row.lacks(self.push[self.asks.len()]) / row.share() } else { 0.0 };
                if !known {
                    late = late.max(ask.abs() / row.stiffness);
                    ask = 0.0;
                }
                self.asks.push(ask);
                whole += ask * ask / row.stiffness;
                most = most.max(ask.abs() / row.stiffness);
            }
        }
        (whole, most, late)
    }

    /// Прибавляет держащим связям импульс, с которым они почти перестали бы уступать, если режимы не сменятся.
    ///
    /// Прибавка `δ` к точке отсчёта убавит уступку на `J·A⁻¹·Jᵀ·δ`, где `A` — уже разложенная матрица. Это метод сопряжённых
    /// невязок для системы `(J·A⁻¹·Jᵀ + soft·D⁻¹ + c)·δ = уступка`; `D` — предобуславливатель, `c` — положенная связи уступка. Добавка
    /// `soft` не даёт связям, которые спорят, накачать друг друга: импульс вырастет не больше чем в `1/soft` раз против простого
    /// раунда. `first` — нынешняя мера.
    ///
    /// `false` — остался один спор, и прибавлять нечего.
    fn bear(&mut self, problem: &mut Problem, plan: &Plan, first: f32, soft: f32, report: &mut Report) -> bool {
        self.sum.clear();
        self.sum.resize(problem.rows.len(), 0.0);
        self.sum_step.clear();
        self.sum_step.resize(problem.free.len(), [0.0; 6]);
        let mut last = 0.0f32;
        for step in 0..STEPS {
            self.gain(problem, plan);
            let (mut now, mut pure) = (0.0f32, 0.0f32);
            for ((row, ask), gain) in problem.rows.iter().zip(&self.asks).zip(&mut self.gains) {
                pure += ask * *gain;
                *gain += (soft / row.stiffness + row.soft / row.share()) * ask;
                now += ask * *gain;
            }
            if step == 0 {
                if !(pure > first * VAIN) {
                    return false;
                }
                self.way.clone_from(&self.asks);
                self.way_gains.clone_from(&self.gains);
                self.way_step.clone_from(&self.step);
            } else {
                let more = now / last;
                blend(&mut self.way, &self.asks, more);
                blend(&mut self.way_gains, &self.gains, more);
                for (way, step) in self.way_step.iter_mut().zip(&self.step) {
                    for k in 0..6 {
                        way[k] = step[k] + more * way[k];
                    }
                }
            }
            last = now;
            let size: f32 = problem.rows.iter().zip(&self.way_gains).map(|(r, g)| r.stiffness * g * g).sum();
            let by = now / size;
            let mut whole = 0.0;
            for (i, row) in problem.rows.iter().enumerate() {
                self.sum[i] += by * self.way[i];
                if self.asks[i] != 0.0 {
                    self.asks[i] -= by * row.stiffness * self.way_gains[i];
                    whole += self.asks[i] * self.asks[i] / row.stiffness;
                }
            }
            for (sum, step) in self.sum_step.iter_mut().zip(&self.way_step) {
                push6(sum, step, by);
            }
            report.steps += 1;
            if whole <= first * CLOSE {
                break;
            }
        }
        problem.speeds(&self.sum_step, &mut self.line);
        self.change.clear();
        self.wish.clear();
        for (group, bend) in problem.groups.iter().zip(&self.built) {
            let (first, count) = (group.first_row as usize, group.rows as usize);
            let bent = bent(group.allowed, bend, &self.line[first..][..count]);
            for (i, bent) in (first..first + count).zip(bent) {
                let (row, sum) = (&problem.rows[i], self.sum[i]);
                self.change.push(sum - bent);
                self.wish.push(if sum != 0.0 { (row.impulse + sum) / row.share() - self.push[i] } else { sum - bent });
            }
        }
        let part = self.reach_for(problem);
        for (pair, step) in self.pair.iter_mut().zip(&self.sum_step) {
            push6(pair, step, part);
        }
        for ((row, offer), (push, change)) in problem.rows.iter_mut().zip(&self.offer).zip(self.push.iter_mut().zip(&self.change)) {
            *push += part * change;
            if row.firm {
                row.impulse = offer * row.share();
            }
        }
        true
    }

    /// Какую долю пути `wish` пройти; куда он приведёт — в `offer`, и это всегда разрешённые импульсы.
    ///
    /// Путь найден для нынешних режимов, и на полпути мотор может упереться в предел, а опора отпустить. Поэтому сверяемся с мерой,
    /// по которой решение — самое лучшее из всех разрешённых импульсов: `b·γ − ½·|y свободное + Jᵀγ|²`, без уступок. Она вогнута, и,
    /// если предложенное не хуже нынешнего, следующее решение тоже будет не хуже. Нулевая доля годится всегда: это простой раунд,
    /// где точкой отсчёта становится нынешняя сила.
    fn reach_for(&mut self, problem: &Problem) -> f32 {
        // наклон меры: чего не хватает скорости каждой строки под нынешними импульсами
        problem.speeds(&self.slope, &mut self.line);
        self.gains.clear();
        for (i, row) in problem.rows.iter().enumerate() {
            let gives = if row.firm { row.soft * self.push[i] } else { (self.push[i] - row.impulse) / row.stiffness };
            self.gains.push(row.target - self.speeds[i] + self.line[i] - gives);
        }
        let rise: f32 = self.wish.iter().zip(&self.gains).map(|(w, g)| w * g).sum();
        let mut part = 1.0;
        while rise > 0.0 && part >= SHORTEST {
            if self.offer(problem, part) >= part * rise * WORTH {
                return part;
            }
            part *= SHORTER;
        }
        self.offer(problem, 0.0);
        0.0
    }

    /// Пишет в `offer` импульсы на доле `part` пути и отвечает, насколько они лучше нынешних.
    fn offer(&mut self, problem: &Problem, part: f32) -> f32 {
        self.offer.clear();
        self.step.clear();
        self.step.resize(problem.free.len(), [0.0; 6]);
        let mut better = 0.0f32;
        for group in &problem.groups {
            let (first, count) = (group.first_row as usize, group.count as usize);
            let rows = &problem.rows[first..][..group.rows as usize];
            let mut wish = [0.0; MOST_ROWS];
            for i in 0..rows.len() {
                wish[i] = self.push[first + i] + part * self.wish[first + i];
            }
            let wish = permitted(group.allowed, rows, &wish);
            for (i, row) in rows.iter().enumerate() {
                let by = wish[i] - self.push[first + i];
                self.offer.push(wish[i]);
                if by != 0.0 {
                    better += by * (self.gains[first + i] - 0.5 * by * if row.firm { row.soft } else { 1.0 / row.stiffness });
                    for k in 0..count {
                        push6(&mut self.step[group.bodies[k] as usize], &problem.arms[group.first_arm as usize + i * count + k], by);
                    }
                }
            }
        }
        better - 0.5 * self.step.iter().map(|step| dot6(step, step)).sum::<f32>()
    }

    /// Насколько убудет уступка строк, если дать связям `asks`; скорости тел от этого — в `step`.
    fn gain(&mut self, problem: &Problem, plan: &Plan) {
        self.step.clear();
        self.step.resize(problem.free.len(), [0.0; 6]);
        for group in &problem.groups {
            let count = group.count as usize;
            for i in 0..group.rows as usize {
                let ask = self.asks[group.first_row as usize + i];
                if ask != 0.0 {
                    for k in 0..count {
                        push6(&mut self.step[group.bodies[k] as usize], &problem.arms[group.first_arm as usize + i * count + k], ask);
                    }
                }
            }
        }
        plan.solve(&self.matrix, &mut self.step);
        problem.speeds(&self.step, &mut self.gains);
        for (gain, ask) in self.gains.iter_mut().zip(&self.asks) {
            if *ask == 0.0 {
                *gain = 0.0;
            }
        }
    }

    /// Находит связи, которые спорят с другими: ни с какой силой они не удержат, а сила росла бы без конца — и у них, и у тех,
    /// кто им противостоит. Поэтому точка отсчёта возвращается всем, а спорящие больше не считаются жёсткими. Если с опорой
    /// спорит шарнир, уступает он один: пройти тело сквозь тело не должно.
    ///
    /// `false` — спорить некому.
    fn relent(&mut self, problem: &mut Problem, settings: &Settings, report: &mut Report) -> bool {
        let before = self.loose.len();
        for group in &problem.groups {
            for i in group.first_row as usize..group.first_row as usize + group.rows as usize {
                let row = &mut problem.rows[i];
                if row.strains(self.push[i], settings.give) {
                    row.firm = false;
                    self.loose.push(i as u32);
                    if let Allowed::Ranges = group.allowed {
                        self.eased.push((i as u32, row.stiffness));
                        row.stiffness /= PRIORITY;
                        self.ready = false;
                    }
                }
            }
        }
        if self.loose.len() == before {
            return false;
        }
        for (row, start) in problem.rows.iter_mut().zip(&self.start) {
            row.impulse = *start;
        }
        self.recall(problem);
        report.solved = false;
        true
    }

    /// Начинает с точек отсчёта: будто их импульсы уже действуют.
    fn recall(&mut self, problem: &Problem) {
        self.push.clear();
        for group in &problem.groups {
            let rows = &problem.rows[group.first_row as usize..][..group.rows as usize];
            let mut wish = [0.0; MOST_ROWS];
            for i in 0..rows.len() {
                wish[i] = rows[i].impulse;
            }
            self.push.extend_from_slice(&permitted(group.allowed, rows, &wish)[..rows.len()]);
        }
        self.carry(problem);
    }

    /// Скорости, которые телам дадут нынешние импульсы.
    fn carry(&mut self, problem: &Problem) {
        self.pair.clear();
        self.pair.extend_from_slice(&problem.free);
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

    /// Ищет решение парой «скорости `pair` и импульсы `push`». `false` — догадки перестали к нему приближаться.
    fn settle(&mut self, problem: &Problem, plan: &Plan, masses: &[f32], settings: &Settings, rough: f32, report: &mut Report) -> bool {
        let (mut least, mut idle) = (f32::INFINITY, 0);
        loop {
            let fit = self.judge(problem, masses);
            report.error = fit.whole;
            report.solved = fit.clear <= settings.speed_error;
            if report.solved || fit.clear <= rough * fit.gave {
                return true;
            }
            if fit.clear < least * 0.5 {
                (least, idle) = (fit.clear, 0);
                self.best.clone_from(&self.push);
            } else {
                idle += 1;
                if idle > settings.patience {
                    return false;
                }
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
    }

    /// Решает по скоростям `pair` и импульсам `push`, что делает каждая связь, и меряет, насколько пара далека от решения.
    ///
    /// Импульсы, вышедшие за разрешённое, возвращаются на предел: решение всегда из разрешённых.
    fn judge(&mut self, problem: &Problem, masses: &[f32]) -> Fit {
        problem.speeds(&self.pair, &mut self.speeds);
        self.modes.clear();
        self.bends.clear();
        self.lack.clear();
        let (mut worst, mut gave) = (0.0f32, 0.0f32);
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
            let mut yields = |i: usize, push: f32| {
                if rows[i].firm {
                    gave = gave.max(rows[i].lacks(push).abs() / rows[i].stiffness);
                }
            };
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
                    yields(i, kept);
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
                Allowed::Contact { .. } => {
                    let grip = group.allowed.grip();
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
                        (modes[1], modes[2]) = (Mode::Holds, Mode::Holds);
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
                        yields(1, push[1]);
                        yields(2, push[2]);
                    } else {
                        (modes[1], modes[2]) = (Mode::Slides, Mode::Slides);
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
        weigh(problem, &self.reach, &self.pair, &self.push, &mut self.slope, &mut self.sizes);
        let mut fit = self.balance(masses);
        fit.clear = fit.clear.max(worst);
        fit.whole = fit.whole.max(worst);
        fit.gave = gave;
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

    /// Собирает и раскладывает матрицу для нынешних режимов.
    fn build(&mut self, problem: &Problem, plan: &Plan, report: &mut Report) {
        self.built.clear();
        self.built.extend_from_slice(&self.bends);
        self.assemble(problem, plan);
        plan.factor(&mut self.matrix);
        self.ready = true;
        report.factorings += 1;
        report.multiplied += plan.cost() as u64;
    }

    /// Находит шаг скоростей и импульсов, который убирает невязку `slope` и недостачу `lack`.
    fn aim(&mut self, problem: &Problem, plan: &Plan, report: &mut Report) {
        if !self.ready || self.built != self.bends {
            self.build(problem, plan, report);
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
            let bent = bent(group.allowed, bend, line);
            self.change.extend((0..line.len()).map(|i| lack[i] - bent[i]));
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
}

/// `to = add + to·by`.
fn blend(to: &mut [f32], add: &[f32], by: f32) {
    for (to, add) in to.iter_mut().zip(add) {
        *to = add + *to * by;
    }
}

/// Как импульсы связи отзываются на такое изменение скорости её строк.
#[inline]
fn bent(allowed: Allowed, bend: &Bend, by: &[f32]) -> [f32; MOST_ROWS] {
    let mut out = [0.0; MOST_ROWS];
    match allowed {
        Allowed::Contact { .. } => {
            out[0] = bend[0] * by[0];
            out[1] = bend[1] * by[1] + bend[2] * by[2];
            out[2] = bend[2] * by[1] + bend[3] * by[2];
        }
        Allowed::Ranges => {
            for i in 0..by.len() {
                out[i] = bend[i] * by[i];
            }
        }
    }
    out
}

/// Невязка тел: `y − y свободное − Jᵀγ`, и сумма величин, из которых она сложена.
fn weigh(problem: &Problem, reach: &[f32], y: &[V6], push: &[f32], slope: &mut Vec<V6>, sizes: &mut Vec<f32>) {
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
                    let arm = group.first_arm as usize + i * count + k;
                    push6(&mut slope[body], &problem.arms[arm], -push);
                    sizes[body] += push.abs() * reach[arm];
                }
            }
        }
    }
}
