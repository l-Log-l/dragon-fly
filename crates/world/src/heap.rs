//! Куча: тела, связанные касаниями, шарнирами и верёвками, — от найденных связей до сил.
//!
//! Кучи одной группы друг от друга не зависят, поэтому их разбирают все потоки, какие свободны: большие — по одной, мелкие — горстями.
//! Пока их решают, ни тела, ни касания не меняются: найденное копится в ответах ([`Lot`]), а раздаётся потом, всегда в одном порядке.
//! Большой куче помогают ещё и внутри ([`solver::crew`]).

use crate::body::{Being, Swift};
use crate::cord::{Strung, Tug};
use crate::group::{price, wanted, Contact, Desk, Ground, Group, Link, Member, Memory, Tally, Tools, HARD, MEND, MEND_SPEED, NEAR};
use crate::helm::Rig;
use crate::joint::{Axis, Drive, Joint, Stance};
use crate::math::{blocks3, fading, sine, PI};
use crate::pool::Chore;
use crate::world::REST;
use kernel::fixed::{sub, Point, FRAC};
use kernel::rot::{Frame, Quat};
use kernel::support::{Spot, Support, DEPTH, FAR, PLACE};
use solver::crew::Crew;
use solver::laws::{judge, outside};
use solver::newton::{Report, Settings, Solver, FIRMNESS, GIVE, PROMISE};
use solver::problem::{Allowed, Problem, Row};
use solver::small::{add3, cross, dot3, length, scaled, V3, V6};
use std::mem::{swap, take};
use std::panic::{catch_unwind, AssertUnwindSafe};

/// Точность связей при сдвиге, блоков в секунду. За подшаг это меньше 1/1000 блока, и следующий подшаг это исправит: место
/// тела меряется заново, а нагрузку связь уже помнит.
const SLACK: f32 = 0.05;
/// Столько касаний с одной нормалью решаются все: искать среди них лишние дороже.
const FEW: usize = 4;
/// Столько раз уточняется, какой силой прижато трение.
const PRESSES: u32 = 2;
/// Доля импульса, которую связь помнит дальше, когда группе пора ослабить связи: раз в [`crate::world::FADES`] тиков.
///
/// Шарнир и опора могут давить друг на друга сколь угодно сильно: пара сил равна нулю, тело стоит, и сама она не пройдёт.
/// Остаётся такая пара от удара. Нужный импульс решение тут же вернёт, а лишний уйдёт за секунду.
const FADE: f32 = 0.25;
/// Большую кучу не решают точнее, чем до стольких блоков в секунду, а когда в среднем она медленнее [`SLOW`] — ложится, — проходов
/// дают вдвое больше.
const LOOSE: f32 = 0.003;
const SLOW: f32 = 0.03;
/// Точных шагов на такую кучу при сдвиге: ошибку в положении всё равно исправит следующий подшаг, см. [`SLACK`].
const SHIFTS: u32 = 2;
/// Столько тел и касаний в горсти мелких куч: с меньшей потоки больше ходили бы за работой, чем решали.
const HANDFUL: usize = 16;
/// Столько их должно быть помимо самой большой кучи, чтобы звать на помощь: разбудить поток стоит десятки микросекунд.
const WORTH: usize = 48;

/// Привод, который идёт к месту, у самой цели проходит за секунду столько оставшихся путей: подъезжает мягко, но не ползёт.
const EAGER: f32 = 20.0;
/// Такой частью силы он тормозит. При обычной силе в четыре веса это половина g: груз на подъёмнике не подпрыгнет, а привод сладит и с ним.
const BRAKE: f32 = 0.125;
/// Быстрее пружина не качается, раз за подшаг: дальше шаг уже не различает качаний.
const QUICKEST: f32 = 0.25;
/// И сильнее этого не вязнет: она и так ползёт к месту минутами.
const THICKEST: f32 = 1e3;
/// На столько туже держит пружина, которая за подшаг проходит радиан своего качания; у медленной эта прибавка исчезает. С ней сколько угодно
/// тугих пружин на одном теле его не раскачают, а просадка под грузом отходит от формулы на треть процента при трёх качаниях в секунду.
const SOBER: f32 = 0.5;
/// Обычное тяготение: в нём считается, что привод «сильнее веса вчетверо».
const WEIGHT: f32 = 9.81;

/// Строка шарнира в задаче.
#[derive(Clone, Copy)]
pub(crate) struct Strut {
    pub link: usize,
    /// Замок, нижний предел, верхний предел, привод; ось.
    pub kind: usize,
    pub axis: usize,
    row: usize,
    /// Насколько ось не на месте или сколько осталось до предела.
    error: f32,
}

impl Strut {
    fn wanted(&self, time: f32) -> f32 {
        match self.kind {
            0 => (-self.error * MEND / time).clamp(-MEND_SPEED, MEND_SPEED),
            1 | 2 => wanted(self.error, time),
            _ => 0.0,
        }
    }
}

/// Касание, которое решается: остальные из той же пары следуют за такими.
#[derive(Clone, Copy, Default)]
struct Grip {
    at: u32,
    touches: bool,
    grinds: bool,
    /// Сила прижатия, по которой взят предел трения.
    press: f32,
    /// Найденное: импульс, с которого начнёт следующий подшаг, переданный вдоль нормали и трение.
    push: V3,
    load: f32,
    drag: V3,
}

/// Что в какой куче: корень кучи — её первое тело — и номер: тела, шарниры, верёвки, а у касаний — отрезок касаний одной пары.
#[derive(Default)]
pub(crate) struct Heaps {
    bodies: Vec<(u32, u32)>,
    links: Vec<(u32, u32)>,
    cords: Vec<(u32, u32)>,
    /// Тела, чьи устройства решаются вместе с остальным.
    rigs: Vec<(u32, u32)>,
    contacts: Vec<(u32, (u32, u32))>,
    /// Сколько в куче тел и касаний и чья она.
    sizes: Vec<(usize, u32)>,
}

/// Часть списка, собранного по кучам, которая досталась этой.
fn of_heap<T>(list: &[(u32, T)], heap: u32) -> &[(u32, T)] {
    let list = &list[list.partition_point(|(root, _)| *root < heap)..];
    &list[..list.partition_point(|(root, _)| *root == heap)]
}

/// Несколько куч и то, что для них нашлось.
#[derive(Default)]
pub(crate) struct Lot {
    heaps: Vec<u32>,
    /// Тела и их скорости: для сдвига и насовсем.
    speeds: Vec<(u32, [(V3, V3); 2])>,
    grips: Vec<Grip>,
    held: Vec<(Strut, f32, f32)>,
    tugged: Vec<(Tug, f32)>,
    willed: Vec<(usize, V3)>,
    strained: Vec<(u32, u32, f32)>,
    effort: u64,
    tally: Tally,
    /// Решены все.
    done: bool,
}

impl Lot {
    /// Забывает всё, но место под списки оставляет.
    fn clear(&mut self) {
        self.heaps.clear();
        self.speeds.clear();
        self.grips.clear();
        self.held.clear();
        self.tugged.clear();
        self.willed.clear();
        self.strained.clear();
        (self.effort, self.tally, self.done) = (0, Tally::default(), false);
    }
}

/// Рабочее место для одной кучи: списки между кучами не освобождаются.
#[derive(Default)]
pub(crate) struct Bench {
    /// Место каждого тела группы в нынешней задаче; [`u32::MAX`] — его в ней нет. Между кучами там пусто.
    pub seat: Vec<u32>,
    pub problem: Problem,
    /// Пары связанных тел.
    pub ties: Vec<(u32, u32)>,
    /// Строки верёвок.
    pub tugs: Vec<Tug>,
    struts: Vec<Strut>,
    /// Моторы существ: кто и первая из трёх строк.
    wills: Vec<(usize, usize)>,
    /// Устройства.
    pub rig: Rig,
    masses: Vec<f32>,
    /// Где стоят тела, относительно первого из них.
    places: Vec<[i32; 3]>,
    mine: Vec<usize>,
    order: Vec<usize>,
    support: Support,
    spots: Vec<Spot>,
    chosen: Vec<u32>,
    arms: Vec<V6>,
    rows: Vec<Row>,
    speeds: Vec<f32>,
    /// Точки отсчёта до первого решения.
    before: Vec<f32>,
    y: Vec<V6>,
    solver: Solver,
}

/// Когда это решается.
#[derive(Clone, Copy, Default)]
struct Now {
    /// Сколько длятся подшаг и тик.
    time: f32,
    tick: f32,
    /// Первый ли это подшаг тика.
    first: bool,
    /// Как [`Group::fades`].
    fades: bool,
}

/// Всё, что нужно, чтобы решить любую кучу группы. Пока их решают, ничего из этого не меняется.
#[derive(Default)]
pub(crate) struct Stage {
    pub members: Vec<Member>,
    links: Vec<Link>,
    pub cords: Vec<Strung>,
    contacts: Vec<Contact>,
    olds: Vec<Memory>,
    pub swift: Vec<Swift>,
    /// Скорости до решения: с ними тела сдвинулись бы и с ними остались бы.
    moves: Vec<(V3, V3)>,
    settled: Vec<(V3, V3)>,
    heaps: Heaps,
    /// Где сейчас концы каждого шарнира; у сломанных и у тех, чьи тела не движутся, пусто.
    stances: Vec<Option<Stance>>,
    now: Now,
}

impl Heaps {
    /// Раздаёт кучи: большие — по одной и первыми, мелкие — горстями. Кучу, где никто ни с кем не связан, решать незачем. Отвечает, на
    /// сколько долей и сколько тел и касаний вышло помимо первой.
    fn deal(&mut self, lots: &mut Vec<Lot>) -> (usize, usize) {
        /// Что в списке причитается этой куче; и он, и кучи идут по возрастанию.
        fn next<T>(list: &mut &[(u32, T)], root: u32, size: impl Fn(&T) -> usize) -> usize {
            let count = list.iter().take_while(|(of, _)| *of == root).count();
            let (own, rest) = list.split_at(count);
            *list = rest;
            own.iter().map(|(_, thing)| size(thing)).sum()
        }
        let (mut contacts, mut links, mut cords, mut rigs) = (&self.contacts[..], &self.links[..], &self.cords[..], &self.rigs[..]);
        self.sizes.clear();
        for heap in self.bodies.chunk_by(|a, b| a.0 == b.0) {
            let root = heap[0].0;
            let bound = next(&mut contacts, root, |(from, to)| (to - from) as usize) + next(&mut links, root, |_| 1) + next(&mut cords, root, |_| 1);
            let ties = bound + next(&mut rigs, root, |_| 1);
            if ties > 0 {
                self.sizes.push((heap.len() + ties, root));
            }
        }
        self.sizes.sort_unstable_by_key(|&(size, root)| (std::cmp::Reverse(size), root));
        let (mut used, mut room, mut rest) = (0, 0, 0);
        for &(size, root) in &self.sizes {
            if room == 0 {
                used += 1;
                room = HANDFUL;
                lots.resize_with(lots.len().max(used), Lot::default);
                lots[used - 1].clear();
            }
            lots[used - 1].heaps.push(root);
            room = room.saturating_sub(size);
            rest += if used > 1 { size } else { 0 };
        }
        (used, rest)
    }
}

impl Group {
    /// Собирает тела, связанные касаниями и шарнирами, в кучи. Корень кучи — её первое тело.
    pub(crate) fn islands(&mut self, desk: &mut Desk) {
        fn root(of: &mut [u32], mut i: u32) -> u32 {
            while of[i as usize] != i {
                of[i as usize] = of[of[i as usize] as usize];
                i = of[i as usize];
            }
            i
        }
        desk.root.clear();
        desk.root.extend((0..self.members.len()).map(|i| if self.members[i].moves() { i as u32 } else { u32::MAX }));
        let ties = desk.contacts.iter().map(|c| (Some(c.a), c.b)).chain(self.links.iter().filter(|l| !l.broken).map(|l| (l.a, l.b)));
        for tie in ties {
            if let (Some(a), Some(b)) = tie {
                if self.members[a].moves() && self.members[b].moves() {
                    let (a, b) = (root(&mut desk.root, a as u32), root(&mut desk.root, b as u32));
                    desk.root[a.max(b) as usize] = a.min(b);
                }
            }
        }
        for strung in &self.cords {
            let mut first = None;
            for i in strung.ties().filter(|&i| self.members[i].moves()) {
                let (a, b) = (root(&mut desk.root, *first.get_or_insert(i) as u32), root(&mut desk.root, i as u32));
                desk.root[a.max(b) as usize] = a.min(b);
            }
        }
        for i in 0..self.members.len() {
            if desk.root[i] != u32::MAX {
                desk.root[i] = root(&mut desk.root, i as u32);
            }
            self.members[i].island = desk.root[i];
        }

        // куч в группе бывают сотни, и каждая должна сразу знать своё
        let Desk { root, heaps, contacts, .. } = desk;
        let whose = |ends: &mut dyn Iterator<Item = usize>| ends.map(|i| root[i]).find(|r| *r != u32::MAX);
        heaps.bodies.clear();
        heaps.bodies.extend(root.iter().enumerate().filter(|(_, r)| **r != u32::MAX).map(|(i, r)| (*r, i as u32)));
        heaps.links.clear();
        let links = self.links.iter().enumerate().filter(|(_, l)| !l.broken);
        heaps.links.extend(links.filter_map(|(i, l)| Some((whose(&mut [l.a, l.b].into_iter().flatten())?, i as u32))));
        heaps.cords.clear();
        heaps.cords.extend(self.cords.iter().enumerate().filter_map(|(i, s)| Some((whose(&mut s.ties())?, i as u32))));
        heaps.rigs.clear();
        heaps.rigs.extend(self.members.iter().enumerate().filter(|(i, m)| root[*i] != u32::MAX && !m.sea.strains.is_empty()).map(|(i, _)| (root[i], i as u32)));
        heaps.contacts.clear();
        let mut from = 0;
        for same in contacts.chunk_by(|a, b| a.pair == b.pair) {
            let to = from + same.len();
            if let Some(root) = whose(&mut std::iter::once(same[0].a).chain(same[0].b)) {
                heaps.contacts.push((root, (from as u32, to as u32)));
            }
            from = to;
        }
        heaps.bodies.sort_unstable();
        heaps.links.sort_unstable();
        heaps.cords.sort_unstable();
        heaps.rigs.sort_unstable();
        heaps.contacts.sort_unstable();
    }

    /// Решает все кучи: скорости, с которыми тела сдвинутся и с которыми останутся, и силы в связях.
    pub(crate) fn resolve(&mut self, ground: &Ground, desk: &mut Desk, time: f32) {
        for &(_, (from, to)) in &desk.heaps.contacts {
            for c in &mut desk.contacts[from as usize..to as usize] {
                (c.push, c.load, c.drag, c.touches, c.grinds) = ([0.0; 3], 0.0, [0.0; 3], false, false);
            }
        }
        // петля помнит и полные обороты, поэтому угол меняет её саму: это до того, как кучи раздадут
        let mut stances: Vec<_> = self.links.iter().map(|_| None).collect();
        for &(_, i) in &desk.heaps.links {
            let link = &mut self.links[i as usize];
            let side = |end: Option<usize>| end.map_or((&Frame::WORLD, &Quat::IDENTITY), |i| (&desk.frames[i], &self.members[i].body.rot));
            stances[i as usize] = Some(link.joint.stance(side(link.a), side(link.b)));
            link.tight = true;
        }
        let mut lots = take(&mut desk.lots);
        let (used, rest) = desk.heaps.deal(&mut lots);
        let spare = lots.split_off(used);
        let mut stage = Stage { stances, now: Now { time, tick: self.time, first: desk.first, fades: self.fades }, ..Stage::default() };
        stage.trade(self, desk);
        if let Some(team) = desk.team.as_ref().filter(|_| rest >= WORTH) {
            (stage, lots) = team.share(stage, lots, ground, &mut desk.tools);
        } else {
            let crew = desk.team.as_ref().map(|team| team as &dyn Crew);
            // даже если решение оборвётся, тела надо вернуть
            if catch_unwind(AssertUnwindSafe(|| lots.iter_mut().for_each(|lot| stage.act(lot, ground, &mut desk.tools, crew)))).is_err() {
                desk.tools = Tools::default();
            }
        }
        stage.trade(self, desk);
        assert!(lots.iter().all(|lot| lot.done), "решение оборвалось");
        for lot in &mut lots {
            for &(i, [moves, settled]) in &lot.speeds {
                (desk.moves[i as usize], desk.settled[i as usize]) = (moves, settled);
            }
            for grip in &lot.grips {
                let c = &mut desk.contacts[grip.at as usize];
                (c.push, c.load, c.drag, c.touches, c.grinds) = (grip.push, grip.load, grip.drag, grip.touches, grip.grinds);
            }
            desk.held.append(&mut lot.held);
            desk.tugged.append(&mut lot.tugged);
            desk.willed.append(&mut lot.willed);
            desk.strained.append(&mut lot.strained);
            self.effort += lot.effort;
            self.tally.add(&lot.tally);
        }
        lots.extend(spare);
        desk.lots = lots;
    }
}

impl Chore for Stage {
    type Part = Lot;

    fn act(&self, lot: &mut Lot, ground: &Ground, tools: &mut Tools, crew: Option<&dyn Crew>) {
        let bench = &mut tools.bench;
        if bench.seat.len() < self.members.len() {
            bench.seat.resize(self.members.len(), u32::MAX);
        }
        for at in 0..lot.heaps.len() {
            let root = lot.heaps[at];
            let bodies = of_heap(&self.heaps.bodies, root);
            for (place, &(_, i)) in bodies.iter().enumerate() {
                bench.seat[i as usize] = place as u32;
            }
            self.solve(ground, root, bodies, bench, lot, crew);
            bodies.iter().for_each(|&(_, i)| bench.seat[i as usize] = u32::MAX);
        }
        lot.done = true;
    }
}

impl Stage {
    /// Меняется содержимым с группой: первый раз забирает его, второй — возвращает.
    fn trade(&mut self, group: &mut Group, desk: &mut Desk) {
        swap(&mut self.members, &mut group.members);
        swap(&mut self.links, &mut group.links);
        swap(&mut self.cords, &mut group.cords);
        swap(&mut self.contacts, &mut desk.contacts);
        swap(&mut self.olds, &mut desk.olds);
        swap(&mut self.swift, &mut desk.swift);
        swap(&mut self.moves, &mut desk.moves);
        swap(&mut self.settled, &mut desk.settled);
        swap(&mut self.heaps, &mut desk.heaps);
    }

    fn solve(&self, ground: &Ground, root: u32, bodies: &[(u32, u32)], bench: &mut Bench, lot: &mut Lot, crew: Option<&dyn Crew>) {
        let Now { time, tick, first, fades } = self.now;
        bench.problem.clear();
        bench.masses.clear();
        bench.ties.clear();
        bench.struts.clear();
        bench.tugs.clear();
        bench.wills.clear();
        bench.rig.clear();
        for &(_, i) in bodies {
            let ((velocity, spin), inertia) = (&self.moves[i as usize], &self.swift[i as usize].inertia);
            bench.problem.free.push(inertia.pack(velocity, spin));
            bench.masses.push(inertia.mass);
        }
        bench.mine.clear();
        for &(_, (from, to)) in of_heap(&self.heaps.contacts, root) {
            lot.effort += self.choose(bench, from as usize..to as usize);
        }
        let from = lot.grips.len();
        lot.grips.extend(bench.mine.iter().map(|&i| Grip { at: i as u32, ..Grip::default() }));
        let grips = &mut lot.grips[from..];
        for grip in grips.iter_mut() {
            lot.tally.deepest = lot.tally.deepest.max(-self.contacts[grip.at as usize].gap);
            self.contact_rows(bench, grip);
        }
        for &(_, i) in of_heap(&self.heaps.links, root) {
            self.link_rows(bench, i as usize);
        }
        for &(_, i) in of_heap(&self.heaps.cords, root) {
            self.cord_rows(bench, i as usize, time);
        }
        let rigs = of_heap(&self.heaps.rigs, root);
        let from = bench.problem.rows.len();
        rigs.iter().for_each(|&(_, i)| self.brake_rows(bench, i as usize));
        let ruled = bench.problem.rows.len();
        rigs.iter().for_each(|&(_, i)| self.helm_rows(bench, i as usize, time));
        let to = bench.problem.rows.len();
        (bench.rig.own, bench.rig.ruled) = (from..to, ruled..to);
        if bench.problem.rows.is_empty() {
            self.coast(bodies, bench, lot);
            return;
        }
        bench.rig.plan(&mut bench.problem);
        self.strain(bench);
        for &(_, i) in bodies {
            self.will_rows(bench, i as usize);
        }
        bench.ties.sort_unstable();
        bench.ties.dedup();
        let start = self.members[root as usize].body.at;
        bench.places.clear();
        // шестнадцатые блока: чтобы поделить кучу между потоками, точнее не нужно
        bench.places.extend(bodies.iter().map(|&(_, i)| sub(self.members[i as usize].body.at, start).map(|c| (c >> (FRAC - 4)) as i32)));
        bench.solver.begin(&bench.problem, &bench.ties, &bench.places);
        // в этот тик куча уснёт: силы, с которыми она пролежит, ищутся заново и точнее обычного
        let quiet = bodies.iter().map(|&(_, i)| self.members[i as usize].body.quiet).fold(f32::INFINITY, f32::min);
        let rests = quiet + tick >= REST;
        let plain = if bench.solver.thick() { self.haste(bodies) } else { Settings::default() };
        let settings = match rests && first {
            true => Settings { give: GIVE * 0.02, most_rounds: 32, loose: LOOSE * 0.3, passes: 100, ..plain },
            false => plain,
        };
        let fade = match first {
            // Одни касания лишней силы не накопят, а без памяти зажатое тело соскользнёт, и куча вздрагивала бы каждый раз, как соберётся
            // уснуть. Большая же забытого за несколько проходов не вернёт.
            true if bench.struts.is_empty() && bench.tugs.is_empty() || bench.solver.thick() => 1.0,
            true if rests => 0.0,
            // замершую не трогаем: она вздрагивала бы раз в несколько тиков и никогда бы не уснула
            true if fades && quiet <= 0.0 => FADE,
            _ => 1.0,
        };
        bench.before.clear();
        for (r, row) in bench.problem.rows.iter_mut().enumerate() {
            // касания идут первыми, по три строки. Спящий помнит, как на него давили, и чужая забывчивость его бы разбудила
            let leans = |grip: &Grip| {
                let c = &self.contacts[grip.at as usize];
                [Some(c.a), c.b].into_iter().flatten().any(|i| self.members[i].body.asleep())
            };
            row.impulse *= if fade == 1.0 || bench.rig.own.contains(&r) || grips.get(r / 3).is_some_and(leans) { 1.0 } else { fade };
            bench.before.push(row.impulse);
        }

        lot.effort += bench.problem.rows.len() as u64 * price::ROW;
        bench.answer(ground, &Settings { give: SLACK, lifts: SHIFTS, ..plain }, crew, &mut lot.effort, &mut lot.tally);
        let moves = |bench: &Bench, k: usize, i: u32| self.swift[i as usize].inertia.unpack(&bench.y[k]);
        let place = lot.speeds.len();
        lot.speeds.extend(bodies.iter().enumerate().map(|(k, &(_, i))| (i, [moves(bench, k, i); 2])));

        // после сдвига видно, кто коснулся: им держать, остальным не мешать
        bench.problem.speeds(&bench.y, &mut bench.speeds);
        // Исправление положения — не сила, дальше его импульсы не идут. Шарнир может тянуть тела туда, куда не пускает касание,
        // и пара «шарнир — опора» накручивала бы силу с каждым подшагом.
        for (row, before) in bench.problem.rows.iter_mut().zip(&bench.before) {
            row.impulse = *before;
        }
        self.release(bodies, bench);
        bench.rig.plan(&mut bench.problem);
        self.strain(bench);
        for (k, grip) in grips.iter_mut().enumerate() {
            let c = &self.contacts[grip.at as usize];
            let row = bench.problem.groups[k].first_row as usize;
            // у заданных скоростей своя доля уже в желаемой скорости строки
            let shift = bench.problem.rows[row].target - c.wanted(time);
            // прилипшее касается, пока не оторвётся: отпускает его только предел силы
            grip.touches = c.stuck || c.gap + (bench.speeds[row] - shift) * time <= NEAR;
            let bounce = if c.approach > HARD { c.bounce * c.approach } else { 0.0 };
            bench.problem.rows[row].target = if grip.touches { bounce + shift } else { -1e6 };
            if !c.known {
                grip.press = bench.problem.rows[row].push;
            }
        }
        for strut in &bench.struts {
            let row = &mut bench.problem.rows[strut.row];
            let shift = row.target - strut.wanted(time);
            match strut.kind {
                0 => row.target = shift,
                1 | 2 => row.target = if strut.error + (bench.speeds[strut.row] - shift) * time <= NEAR { shift } else { -1e6 },
                _ => {}
            }
        }
        for _ in 0..PRESSES {
            for (k, grip) in grips.iter().enumerate() {
                let rubs = if grip.touches { self.contacts[grip.at as usize].rubs(grip.press, time) } else { Allowed::contact(0.0) };
                bench.problem.groups[k].allowed = rubs;
            }
            let loose = bench.answer(ground, &settings, crew, &mut lot.effort, &mut lot.tally);
            // предел трения взят по силе прижатия; если она вышла другой — ещё раз
            let mut off = 0.0f32;
            for (k, grip) in grips.iter_mut().enumerate() {
                let group = &bench.problem.groups[k];
                let press = bench.problem.rows[group.first_row as usize].push;
                let arms = &bench.problem.arms[group.first_arm as usize..][..group.count as usize];
                off = off.max(self.contacts[grip.at as usize].friction * (press - grip.press).abs() / Problem::felt_mass(arms));
                grip.press = press;
            }
            // точка отсчёта — и для следующего подшага
            bench.problem.accept(GIVE);
            if off < 5e-3 || loose {
                break;
            }
        }
        for (k, (i, [_, settled])) in lot.speeds[place..].iter_mut().enumerate() {
            *settled = moves(bench, k, *i);
        }
        bench.rig.take(&bench.problem.rows);
        lot.strained.extend(bench.rig.found());

        let rows = &bench.problem.rows;
        for (k, grip) in grips.iter_mut().enumerate() {
            let c = &self.contacts[grip.at as usize];
            let rows = &rows[bench.problem.groups[k].first_row as usize..][..3];
            grip.push = add3(&scaled(&c.normal, rows[0].impulse), &add3(&scaled(&c.side[0], rows[1].impulse), &scaled(&c.side[1], rows[2].impulse)));
            grip.load = rows[0].push;
            grip.drag = add3(&scaled(&c.side[0], rows[1].push), &scaled(&c.side[1], rows[2].push));
            grip.grinds = grip.touches && c.overbears(grip.load, time);
        }
        // мотор и пружина помнят саму силу, остальные — точку отсчёта
        lot.held.extend(bench.struts.iter().map(|s| (*s, if s.kind == 3 { rows[s.row].push } else { rows[s.row].impulse }, rows[s.row].push)));
        lot.tugged.extend(bench.tugs.iter().map(|t| (*t, rows[t.row].push)));
        lot.willed.extend(bench.wills.iter().map(|&(i, row)| (i, [0, 1, 2].map(|k| rows[row + k].push))));
    }

    /// Свободные скорости, с которыми тела останутся, — в задачу.
    fn release(&self, bodies: &[(u32, u32)], bench: &mut Bench) {
        for (free, &(_, i)) in bench.problem.free.iter_mut().zip(bodies) {
            let (velocity, spin) = &self.settled[i as usize];
            *free = self.swift[i as usize].inertia.pack(velocity, spin);
        }
    }

    /// Решать нечего, но устройство, которое не умеет тянуть слабее чем вполсилы, тянет и тогда, когда помочь ничем не может.
    fn coast(&self, bodies: &[(u32, u32)], bench: &mut Bench, lot: &mut Lot) {
        if bench.rig.is_empty() {
            return;
        }
        let speed = |bench: &Bench, k: usize, i: u32| self.swift[i as usize].inertia.unpack(&bench.problem.free[k]);
        self.strain(bench);
        let place = lot.speeds.len();
        lot.speeds.extend(bodies.iter().enumerate().map(|(k, &(_, i))| (i, [speed(bench, k, i); 2])));
        self.release(bodies, bench);
        self.strain(bench);
        for (k, (i, [_, settled])) in lot.speeds[place..].iter_mut().enumerate() {
            *settled = speed(bench, k, *i);
        }
        lot.strained.extend(bench.rig.found());
    }

    /// Насколько точно решать большую кучу: чем медленнее она движется, тем заметнее ошибка.
    fn haste(&self, bodies: &[(u32, u32)]) -> Settings {
        // улетающие по одному о куче ничего не говорят
        let pace = bodies.iter().map(|&(_, i)| &self.members[i as usize].body).map(|body| body.pace(&body.velocity, &body.spin).min(1.0));
        let pace = pace.sum::<f32>() / bodies.len() as f32;
        let usual = Settings::default();
        Settings { loose: (pace * 0.1).clamp(LOOSE, usual.loose), passes: if pace < SLOW { usual.passes * 2 } else { usual.passes }, ..usual }
    }

    /// Записывает в `bench.mine`, какие из касаний одной пары решать: остальные из них следуют, см. [`kernel::support`]. Отвечает, сколько
    /// это стоило.
    fn choose(&self, bench: &mut Bench, of: std::ops::Range<usize>) -> u64 {
        if of.len() <= FEW {
            bench.mine.extend(of);
            return 0;
        }
        let (from, contacts, time) = (bench.mine.len(), &self.contacts, self.now.time);
        let effort = of.len() as u64 * price::CHOOSE;
        let Bench { mine, order, spots, support, chosen, .. } = bench;
        order.clear();
        order.extend(of);
        order.sort_unstable_by_key(|&i| (contacts[i].way, i));
        for same in order.chunk_by(|&a, &b| contacts[a].way == contacts[b].way) {
            let first = &contacts[same[0]];
            // липкое ещё и держит, поэтому оно всегда нужно
            if same.len() <= FEW || first.glue > 0.0 {
                mine.extend(same);
                continue;
            }
            spots.clear();
            spots.extend(same.iter().map(|&i| {
                let c = &contacts[i];
                let r = blocks3(sub(c.point, first.point));
                // вместо зазора — путь, на который строка пускает: из углубления тело выходит постепенно
                let gap = -c.wanted(time) * time;
                Spot { at: first.side.map(|side| (dot3(&r, &side) * PLACE).clamp(-FAR, FAR) as i32), gap: (gap * DEPTH) as i32 }
            }));
            support.find(spots, chosen);
            mine.extend(chosen.iter().map(|&n| same[n as usize]));
        }
        mine[from..].sort_unstable();
        effort
    }

    /// Мотор существа: держит его скорость, пока хватает сил.
    fn will_rows(&self, bench: &mut Bench, i: usize) {
        let body = &self.members[i].body;
        if !body.is_being() {
            return;
        }
        let time = self.now.time;
        let Being { might, way, turn, pull, .. } = body.being;
        // скорость центра масс, а не нуля
        let way = add3(&way, &cross(&turn, &blocks3(body.rot.matrix().apply(body.center()))));
        let arms = [0, 1, 2].map(|k| self.swift[i].inertia.row(&[0, 1, 2].map(|n| (n == k) as u8 as f32), &[0.0; 3]));
        let rows = [0, 1, 2].map(|k| {
            let [low, high] = [might[0][k] * time, might[1][k] * time];
            Row::rigid(way[k], body.mass() * FIRMNESS, (pull[k] * time).clamp(low, high), low, high)
        });
        bench.wills.push((i, bench.problem.rows.len()));
        bench.problem.add(Allowed::Ranges, &[bench.seat[i]], &rows, &arms);
    }

    /// Чего привод хочет от оси в этом подшаге: скорость, насколько туго её держать — импульс на единицу ошибки, 0 — жёстко — и наибольшая
    /// сила.
    fn driven(&self, drive: Drive, joint: &Joint, ends: [Option<usize>; 2], stance: &Stance, axis: usize) -> (f32, f32, f32) {
        let (time, place) = (self.now.time, stance.place[axis]);
        let (mass, weight) = self.burden(joint, ends, stance, axis);
        let able = |most: f32| if most < 0.0 { -most * weight } else { most };
        match drive {
            Drive::Speed { speed, most } => (speed, 0.0, able(most)),
            Drive::Spring { to, stiffness, damping, most } => {
                // неявная пружина: сила берётся там, где тело окажется, поэтому она устойчива при любой жёсткости
                let firm = (time * time * stiffness + time * damping).max(f32::MIN_POSITIVE);
                (time * stiffness * (to - place) / firm, firm, able(most))
            }
            Drive::Reach { to, speed, most } => {
                // дальше предела оси не пройти: привод встанет у него, а не будет давить вечно
                let to = if let Axis::Range { low, high } = joint.axes[axis] { to.max(low).min(high) } else { to };
                let (way, most) = (to - place, able(most));
                // Скорость, с которой он успеет встать: вдали — корень из пути, у цели — вместе с путём, и нигде не тормозит сильнее `slow`.
                let (left, slow, eager) = (way.abs(), BRAKE * most / mass, EAGER.min(0.5 / time));
                let near = slow / (eager * eager);
                let pace = if left <= near { left * eager } else { (2.0 * slow * (left - 0.5 * near)).sqrt() };
                (speed.min(pace).copysign(way), 0.0, most)
            }
            Drive::Swing { to, hertz, damping, most } => {
                // Неявная пружина добавила бы затухания от себя. Здесь шаг подобран так, что тело проходит ровно столько, сколько по формуле:
                // новая скорость — это прежняя без доли `lost` плюс `pull` на блок до цели.
                let turn = 2.0 * PI * (hertz * time).min(QUICKEST);
                let damping = damping.min(THICKEST);
                let fade = damping * turn;
                let lost = fading(2.0 * fade);
                let pull = if damping < 1.0 {
                    let (gone, wave) = (fading(fade), sine(0.5 * turn * (1.0 - damping * damping).sqrt()));
                    gone * gone + 4.0 * (1.0 - gone) * wave * wave
                } else {
                    let spread = damping + (damping * damping - 1.0).sqrt();
                    fading(turn / spread) * fading(turn * spread)
                };
                // Прежнюю скорость и путь можно возвращать хоть сразу, хоть уступая грузу. Здесь пружина уступает столько, чтобы и под ним
                // проседать, как по формуле: на g/ω².
                let square = turn * turn;
                let firm = (square / pull.max(f32::MIN_POSITIVE) - 1.0).max(1e-6) + SOBER * square * square;
                let keeps = 1.0 - lost - lost / firm;
                let speed = keeps * self.rate(ends, stance, axis) + pull * (1.0 + firm) / (time * firm) * (to - place);
                (speed, mass * firm, able(most))
            }
        }
    }

    /// Как быстро второй конец шарнира движется по этой оси относительно первого к началу подшага.
    fn rate(&self, ends: [Option<usize>; 2], stance: &Stance, axis: usize) -> f32 {
        let up = stance.axes[axis % 3];
        let speed = |end: Option<usize>| {
            let Some(i) = end else { return 0.0 };
            let (velocity, spin) = self.members[i].own_speed();
            let arm = blocks3(sub(stance.point, self.members[i].body.at));
            dot3(&up, &if axis < 3 { add3(&velocity, &cross(&spin, &arm)) } else { spin })
        };
        speed(ends[1]) - speed(ends[0])
    }

    /// Сколько весит то, что двигает привод этой оси: масса (у поворота — момент инерции) и собственный вес (у поворота — его момент на
    /// наибольшем плече). Двигается то, что легче. Вес считается по обычному тяготению: в невесомости моторы не слабеют.
    fn burden(&self, joint: &Joint, ends: [Option<usize>; 2], stance: &Stance, axis: usize) -> (f32, f32) {
        let (up, turns) = (stance.axes[axis % 3], axis >= 3);
        // сдвигу мешает масса, а если детали дают повернуться — то лишь та её часть, что попадёт на эту точку; повороту — плечо от оси
        let part = |range: std::ops::Range<usize>| joint.axes[range].iter().all(|a| *a == Axis::Locked);
        let (rigid, pinned) = (part(3..6), part(0..3));
        let (mut back, mut least) = (0.0, f32::INFINITY);
        for i in ends.into_iter().flatten().filter(|&i| self.members[i].moves()) {
            let (body, inertia) = (&self.members[i].body, &self.swift[i].inertia);
            let (mass, arm) = (body.mass(), blocks3(sub(stance.point, body.at)));
            let own = |linear: &V3, angular: &V3| {
                let row = inertia.row(linear, angular);
                1.0 / Problem::felt_mass(&[row])
            };
            let still = [0.0; 3];
            if turns {
                let spin = 1.0 / own(&still, &up);
                let lever = length(&cross(&up, &arm));
                back += 1.0 / if pinned { spin + mass * lever * lever } else { spin };
                least = least.min(mass * (lever + (spin / mass).sqrt()));
            } else {
                back += if rigid { 1.0 / mass } else { own(&up, &cross(&arm, &up)) };
                least = least.min(mass);
            }
        }
        if back == 0.0 { (f32::INFINITY, 0.0) } else { (1.0 / back, least * WEIGHT) }
    }

    /// Строки «вдоль `linear` в точке плюс вокруг `angular`» для второго конца минус первый — в `bench.arms`. Тела, которые движет игра,
    /// входят своей скоростью: она возвращается отдельно, от каждой строки её надо отнять.
    fn arms(&self, bench: &mut Bench, ends: [Option<usize>; 2], signs: [f32; 2], point: Point, lines: &[(V3, V3)]) -> ([u32; 2], usize, [f32; 6]) {
        let mut seats = [u32::MAX; 2];
        let mut count = 0;
        let mut own = [0.0; 6];
        let mut parts = [(0usize, 0.0f32, [0.0f32; 3]); 2];
        for (end, sign) in ends.into_iter().zip(signs) {
            let Some(i) = end else { continue };
            let arm = blocks3(sub(point, self.members[i].body.at));
            if bench.seat[i] != u32::MAX {
                seats[count] = bench.seat[i];
                parts[count] = (i, sign, arm);
                count += 1;
            } else {
                let (velocity, spin) = self.members[i].own_speed();
                for (k, (linear, angular)) in lines.iter().enumerate() {
                    own[k] += sign * (dot3(linear, &add3(&velocity, &cross(&spin, &arm))) + dot3(angular, &spin));
                }
            }
        }
        bench.arms.clear();
        for (linear, angular) in lines {
            for (i, sign, arm) in &parts[..count] {
                let row = self.swift[*i].inertia.row(linear, &add3(&cross(arm, linear), angular));
                bench.arms.push(row.map(|c| c * sign));
            }
        }
        if count == 2 {
            bench.ties.push((seats[0].min(seats[1]), seats[0].max(seats[1])));
        }
        (seats, count, own)
    }

    fn contact_rows(&self, bench: &mut Bench, grip: &mut Grip) {
        let (c, time, still) = (&self.contacts[grip.at as usize], self.now.time, [0.0; 3]);
        let lines = [(c.normal, still), (c.side[0], still), (c.side[1], still)];
        let (seats, count, own) = self.arms(bench, [Some(c.a), c.b], [1.0, -1.0], c.point, &lines);
        let memory = &self.olds[c.pair];
        // импульс прошлого подшага — на длину нынешнего
        let scale = if memory.time > 0.0 { time / memory.time } else { 0.0 };
        let push = c.weight.unwrap_or(scaled(&c.start, scale));
        let felt = |k: usize| Problem::felt_mass(&bench.arms[k * count..][..count]) * FIRMNESS;
        let side = felt(1).min(felt(2));
        let row = |target: f32, stiffness: f32, impulse: f32, own: f32, low: f32| Row::rigid(target - own, stiffness, impulse, low, f32::INFINITY);
        let least = -c.grip() * time;
        grip.press = dot3(&push, &c.normal).max(least);
        let free = f32::NEG_INFINITY;
        let rows = [
            row(c.wanted(time), felt(0), grip.press, own[0], least),
            row(dot3(&c.side[0], &c.belt), side, dot3(&push, &c.side[0]), own[1], free),
            row(dot3(&c.side[1], &c.belt), side, dot3(&push, &c.side[1]), own[2], free),
        ];
        // сдвиг исправляет углубления, и эта сила трения не прибавляет: иначе зажатое между двух углов само себя бы и держало
        bench.problem.add(Allowed::contact(c.rubs(grip.press, time).grip()), &seats[..count], &rows, &bench.arms);
    }

    fn link_rows(&self, bench: &mut Bench, index: usize) {
        let time = self.now.time;
        let Link { joint, a, b, .. } = &self.links[index];
        let Some(stance) = &self.stances[index] else { return };
        let scale = if joint.time > 0.0 { time / joint.time } else { 0.0 };
        let mut lines = Vec::new();
        let mut wishes = Vec::new();
        for axis in 0..6 {
            let up = stance.axes[axis % 3];
            let line = |sign: f32| if axis < 3 { (scaled(&up, sign), [0.0; 3]) } else { ([0.0; 3], scaled(&up, sign)) };
            let place = stance.place[axis];
            let strut = |kind: usize, error: f32| Strut { link: index, kind, axis, row: 0, error };
            let (free, most) = (f32::NEG_INFINITY..f32::INFINITY, f32::INFINITY);
            match joint.axes[axis] {
                Axis::Locked => {
                    lines.push(line(1.0));
                    wishes.push((strut(0, place), free.clone(), None));
                }
                Axis::Range { low, high } => {
                    // предел только толкает: у нижнего — вверх, у верхнего — вниз
                    lines.push(line(1.0));
                    wishes.push((strut(1, place - low), 0.0..most, None));
                    lines.push(line(-1.0));
                    wishes.push((strut(2, high - place), 0.0..most, None));
                }
                Axis::Free => {}
            }
            if let (Some(drive), false) = (joint.drives[axis], joint.axes[axis] == Axis::Locked) {
                let (speed, firm, most) = self.driven(drive, joint, [*a, *b], stance, axis);
                lines.push(line(1.0));
                wishes.push((strut(3, 0.0), -most * time..most * time, Some((speed, firm))));
            }
        }
        for (lines, wishes) in lines.chunks(6).zip(wishes.chunks(6)) {
            let (seats, count, own) = self.arms(bench, [*a, *b], [-1.0, 1.0], stance.point, lines);
            bench.rows.clear();
            for (k, (strut, range, drive)) in wishes.iter().enumerate() {
                let felt = Problem::felt_mass(&bench.arms[k * count..][..count]) * FIRMNESS;
                let last = joint.pushes[strut.kind][strut.axis] * scale;
                let (low, high) = (range.start, range.end);
                bench.rows.push(match drive {
                    Some((speed, firm)) if *firm > 0.0 => Row::spring(speed - own[k], *firm, felt, last, low, high),
                    Some((speed, _)) => Row::rigid(speed - own[k], felt, last, low, high),
                    None => Row::rigid(strut.wanted(time) - own[k], felt, last, low, high),
                });
                bench.struts.push(Strut { row: bench.problem.rows.len() + k, ..*strut });
            }
            bench.problem.add(Allowed::Ranges, &seats[..count], &bench.rows, &bench.arms);
        }
    }
}

impl Bench {
    /// Решает задачу и проверяет ответ. `true` — ответ приближённый, зато предел трения в нём уже отвечает найденной силе прижатия.
    fn answer(&mut self, ground: &Ground, settings: &Settings, crew: Option<&dyn Crew>, effort: &mut u64, tally: &mut Tally) -> bool {
        let report: Report = self.solver.solve(&mut self.problem, &self.masses, &mut self.y, settings, crew);
        tally.solves += 1;
        tally.factorings += report.factorings;
        tally.guesses += report.guesses;
        tally.sweeps += report.sweeps;
        *effort += report.effort(self.problem.rows.len(), self.masses.len());
        let finite = self.y.iter().flatten().all(|c| c.is_finite());
        tally.unsolved += !(report.solved && finite) as u32;
        if !finite {
            // числа не поместились в `f32`: тела замирают на подшаг, толчки забываются
            self.y.iter_mut().for_each(|y| *y = [0.0; 6]);
            for row in &mut self.problem.rows {
                (row.push, row.impulse) = (0.0, 0.0);
            }
        }
        if ground.laws {
            let verdict = judge(&self.problem, &self.masses, &self.y);
            // большую кучу решают приближённо, но не хуже обещанного
            let promised = if report.loose { PROMISE * report.error as f64 } else { 0.0 };
            let error = verdict.imbalance.max(verdict.miss - promised) - 8.0 * verdict.grain;
            tally.worst = tally.worst.max(error);
            tally.broken += (error > 1e-3 || outside(&self.problem) > 1e-6) as u32;
        }
        report.loose
    }
}
