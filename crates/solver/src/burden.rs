//! Насколько тяжела нагрузка группы — до того, как её решать.
//!
//! Тела держатся на опоре через цепочки связей, и каждая чуть уступает под весом всего, что за ней. Это та же задача, что
//! задержка сигнала в дереве проводников: уступчивость связи — сопротивление, масса — ёмкость. Оценка Элмора складывает на пути
//! от опоры произведения «сопротивление × вся ёмкость за ним», и медленнее худшей такой суммы сеть не бывает.
//!
//! Для решателя это число раундов, за которые связи удержали бы самый тяжёлый груз, просто принимая нынешнюю силу за точку
//! отсчёта. У ящика на полу — сотая доля раунда, у корабля в 4096 тонн на цепи из звеньев по 10 кг — сотни тысяч.

use crate::problem::{Group, Problem};

/// Тело, до которого от опоры ещё не дошли; вместо второго тела — его нет.
const LOST: u32 = u32::MAX;
/// Тело стоит на рельефе или само служит опорой остальным.
const ROOT: u32 = u32::MAX - 1;

/// Дерево опор. Память между вызовами не освобождается.
#[derive(Default, Clone)]
pub struct Tree {
    /// Кто с кем связан и насколько жёстко. Связей, которые ничего не держат, тут нет: в куче их большинство.
    ties: Vec<(u32, u32, f32)>,
    /// Связи по телам: соседи тела `b` — `near[ends[b]..ends[b + 1]]`.
    ends: Vec<u32>,
    near: Vec<u32>,
    /// Тела в том порядке, в каком до них дошли от опоры.
    order: Vec<u32>,
    parent: Vec<u32>,
    /// Жёсткость связей с тем, на чём тело держится.
    hold: Vec<f32>,
    /// Масса тела и всего, что держится на нём.
    load: Vec<f32>,
    /// Насколько запаздывает опора под телом, раундов.
    late: Vec<f32>,
    /// Тела, до которых опора не дошла: сначала тяжёлые, из равных — с меньшим номером.
    heavy: Vec<u32>,
}

impl Tree {
    /// Число раундов для самого тяжёлого груза. `firm` — жёсткость связи номер такой-то, ноль — не держит; `masses` — `1/√m`.
    pub fn burden(&mut self, problem: &Problem, masses: &[f32], firm: impl Fn(usize, &Group) -> f32) -> f32 {
        let count = masses.len();
        self.ties.clear();
        for (g, group) in problem.groups.iter().enumerate() {
            let firm = firm(g, group);
            if firm > 0.0 {
                let bodies = &group.bodies[..group.count as usize];
                match bodies {
                    [body] => self.ties.push((*body, LOST, firm)),
                    [first, others @ ..] => self.ties.extend(others.iter().map(|other| (*first, *other, firm))),
                    [] => {}
                }
            }
        }
        self.near.clear();
        self.ends.clear();
        self.ends.resize(count + 1, 0);
        for &(a, b, _) in self.ties.iter().filter(|tie| tie.1 != LOST) {
            self.ends[a as usize] += 1;
            self.ends[b as usize] += 1;
        }
        let mut sum = 0;
        for end in &mut self.ends {
            sum += *end;
            *end = sum;
        }
        self.near.resize(sum as usize, 0);
        for &(a, b, _) in self.ties.iter().filter(|tie| tie.1 != LOST) {
            for (from, to) in [(a, b), (b, a)] {
                self.ends[from as usize] -= 1;
                self.near[self.ends[from as usize] as usize] = to;
            }
        }

        self.parent.clear();
        self.parent.resize(count, LOST);
        self.hold.clear();
        self.hold.resize(count, 0.0);
        self.order.clear();
        for &(body, _, firm) in self.ties.iter().filter(|tie| tie.1 == LOST) {
            self.hold[body as usize] += firm;
            if self.parent[body as usize] == LOST {
                self.parent[body as usize] = ROOT;
                self.order.push(body);
            }
        }
        let mut next = 0;
        // место в списке тяжёлых; пока оно ноль, списка ещё нет
        let mut place = 0;
        while self.order.len() < count {
            if next == self.order.len() {
                // в воздухе всё держится на самом тяжёлом из тех, до кого ещё не дошли
                if place == 0 {
                    self.heavy.clear();
                    self.heavy.extend((0..count as u32).filter(|&body| self.parent[body as usize] == LOST));
                    self.heavy.sort_by(|&a, &b| masses[a as usize].total_cmp(&masses[b as usize]));
                }
                while self.parent[self.heavy[place] as usize] != LOST {
                    place += 1;
                }
                let body = self.heavy[place];
                place += 1;
                self.parent[body as usize] = ROOT;
                self.hold[body as usize] = f32::INFINITY;
                self.order.push(body);
            }
            let body = self.order[next];
            next += 1;
            for &other in &self.near[self.ends[body as usize] as usize..self.ends[body as usize + 1] as usize] {
                if self.parent[other as usize] == LOST {
                    self.parent[other as usize] = body;
                    self.order.push(other);
                }
            }
        }
        for &(a, b, firm) in self.ties.iter().filter(|tie| tie.1 != LOST) {
            if self.parent[a as usize] == b {
                self.hold[a as usize] += firm;
            } else if self.parent[b as usize] == a {
                self.hold[b as usize] += firm;
            }
        }

        self.load.clear();
        self.load.extend(masses.iter().map(|m| 1.0 / (m * m)));
        for &body in self.order.iter().rev() {
            let parent = self.parent[body as usize];
            if parent != ROOT {
                self.load[parent as usize] += self.load[body as usize];
            }
        }
        self.late.clear();
        self.late.resize(count, 0.0);
        let mut worst = 0.0f32;
        for &body in &self.order {
            let (body, parent) = (body as usize, self.parent[body as usize]);
            let before = if parent == ROOT { 0.0 } else { self.late[parent as usize] };
            self.late[body] = before + self.load[body] / self.hold[body];
            worst = worst.max(self.late[body]);
        }
        worst
    }

    /// Во сколько раз тело тяжелее того, на чём держится, — худшее из всех. Дерево — от последнего вызова [`Tree::burden`].
    pub fn overload(&self, masses: &[f32]) -> f32 {
        self.order.iter().map(|&body| (body as usize, self.parent[body as usize])).filter(|&(_, parent)| parent != ROOT).fold(0.0, |worst, (body, parent)| {
            let ratio = masses[parent as usize] / masses[body];
            worst.max(ratio * ratio)
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::problem::{Allowed, Row};

    fn tie(problem: &mut Problem, bodies: &[u32], stiffness: f32) {
        let row = Row::rigid(0.0, stiffness, 0.0, f32::NEG_INFINITY, f32::INFINITY);
        problem.add(Allowed::Ranges, bodies, &[row], &vec![[0.0; 6]; bodies.len()]);
    }

    fn burden(problem: &Problem, kg: &[f32]) -> f32 {
        let masses: Vec<_> = kg.iter().map(|m| 1.0 / m.sqrt()).collect();
        Tree::default().burden(problem, &masses, |_, g| problem.rows[g.first_row as usize].stiffness)
    }

    /// Каждая связь цепи несёт всё, что ниже: запаздывания складываются.
    #[test]
    fn a_chain_adds_up() {
        let mut p = Problem::default();
        tie(&mut p, &[0], 100.0);
        tie(&mut p, &[1, 0], 200.0);
        tie(&mut p, &[1, 2], 50.0);
        let late = burden(&p, &[1.0, 2.0, 1000.0]);
        assert!((late - (1003.0 / 100.0 + 1002.0 / 200.0 + 1000.0 / 50.0)).abs() < 1e-3, "{late}");
    }

    /// Несколько касаний одной пары держат вместе, а соседняя стопка ни при чём.
    #[test]
    fn supports_share_and_stacks_do_not_mix() {
        let mut p = Problem::default();
        for body in [0, 1] {
            (0..4).for_each(|_| tie(&mut p, &[body], 25.0));
        }
        assert!((burden(&p, &[50.0, 200.0]) - 2.0).abs() < 1e-4);
    }

    /// Летящая группа держится на самом тяжёлом теле, а связанные только пружиной — сами по себе.
    #[test]
    fn the_heaviest_holds_the_rest_in_the_air() {
        let mut p = Problem::default();
        tie(&mut p, &[0, 1], 10.0);
        tie(&mut p, &[1, 2], 0.0);
        assert!((burden(&p, &[30.0, 5000.0, 1e6]) - 3.0).abs() < 1e-4);
    }
}
