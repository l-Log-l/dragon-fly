//! Порядок исключения тел из системы уравнений.
//!
//! Матрица группы состоит из клеток 6×6: на диагонали — тела, вне её — пары, между которыми есть связь. Если исключать первыми
//! тела с наименьшим числом соседей, цепочки и деревья (колёса на корабле, верёвка, поезд) не заполняются вовсе, и работа
//! растёт как число тел, а не как его куб. Порядок зависит только от того, кто с кем связан, поэтому считается один раз.

use crate::small::{backward, divide, factor, forward, reduce, subtract, subtract_transposed, transposed, M6, V6};

/// Клетка вне диагонали в столбце: место тела-строки и номер клетки.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
struct Below {
    place: u32,
    cell: u32,
}

#[derive(Default, Debug)]
pub struct Plan {
    /// Тело, исключаемое на каждом месте.
    order: Vec<u32>,
    /// Место каждого тела.
    place: Vec<u32>,
    /// Где в `below` кончается столбец каждого места.
    ends: Vec<u32>,
    below: Vec<Below>,
    /// Для каждой пары клеток столбца — клетка, которую она уменьшает.
    reduces: Vec<u32>,
    cells: usize,
    /// Пары тел, для которых построен порядок: по ним видно, что он ещё годен.
    links: Vec<(u32, u32)>,
}

/// Умножений-сложений, которых стоит одно разложение, на пару клеток столбца.
const PAIR_COST: usize = 216;

impl Plan {
    /// Строит порядок заново, только если связи сменились. `links` — пары тел (меньшее, большее), по возрастанию и без
    /// повторов.
    pub fn prepare(&mut self, bodies: usize, links: &[(u32, u32)]) {
        if self.order.len() == bodies && self.links == links {
            return;
        }
        self.links.clear();
        self.links.extend_from_slice(links);
        let mut near: Vec<Vec<u32>> = vec![Vec::new(); bodies];
        for &(a, b) in links {
            near[a as usize].push(b);
            near[b as usize].push(a);
        }
        for list in &mut near {
            list.sort_unstable();
        }
        self.order.clear();
        self.place = vec![u32::MAX; bodies];
        let mut columns: Vec<Vec<u32>> = Vec::with_capacity(bodies);
        for place in 0..bodies {
            // меньше всего соседей; при равенстве — меньший номер, чтобы порядок был один на всех машинах
            let mut best = usize::MAX;
            for body in 0..bodies {
                if self.place[body] == u32::MAX && (best == usize::MAX || near[body].len() < near[best].len()) {
                    best = body;
                }
            }
            self.order.push(best as u32);
            self.place[best] = place as u32;
            let list = std::mem::take(&mut near[best]);
            // соседи исключённого тела теперь связаны друг с другом
            for &a in &list {
                let mine = &mut near[a as usize];
                mine.retain(|&x| x != best as u32);
                for &b in &list {
                    if b != a {
                        if let Err(at) = mine.binary_search(&b) {
                            mine.insert(at, b);
                        }
                    }
                }
            }
            columns.push(list);
        }
        self.ends.clear();
        self.below.clear();
        self.cells = bodies;
        for column in &columns {
            let mut places: Vec<u32> = column.iter().map(|&b| self.place[b as usize]).collect();
            places.sort_unstable();
            for place in places {
                self.below.push(Below { place, cell: self.cells as u32 });
                self.cells += 1;
            }
            self.ends.push(self.below.len() as u32);
        }
        self.reduces.clear();
        for place in 0..bodies {
            let (from, to) = self.column(place);
            for i in from..to {
                for k in from..=i {
                    let (row, column) = (self.below[i].place, self.below[k].place);
                    self.reduces.push(if row == column { row } else { self.cell_at(column as usize, row) });
                }
            }
        }
    }

    pub fn bodies(&self) -> usize {
        self.order.len()
    }

    /// Умножений на одно разложение: по нему видно, не пора ли решать тело за телом.
    pub fn cost(&self) -> usize {
        self.reduces.len() * PAIR_COST + self.order.len() * 56
    }

    #[inline]
    fn column(&self, place: usize) -> (usize, usize) {
        (if place == 0 { 0 } else { self.ends[place - 1] as usize }, self.ends[place] as usize)
    }

    fn cell_at(&self, column: usize, row: u32) -> u32 {
        let (from, to) = self.column(column);
        for i in from..to {
            if self.below[i].place == row {
                return self.below[i].cell;
            }
        }
        unreachable!("порядок построен по этим же связям")
    }

    /// Клетка пары тел. `true` — в ней стоит (b, a), а не (a, b).
    pub fn cell(&self, a: u32, b: u32) -> (u32, bool) {
        let (pa, pb) = (self.place[a as usize], self.place[b as usize]);
        if pa == pb {
            (pa, false)
        } else if pa > pb {
            (self.cell_at(pb as usize, pa), false)
        } else {
            (self.cell_at(pa as usize, pb), true)
        }
    }

    /// Единичная матрица: масса всех тел в наших единицах.
    pub fn identity(&self, matrix: &mut Vec<M6>) {
        matrix.clear();
        matrix.resize(self.cells, [0.0; 36]);
        for cell in matrix.iter_mut().take(self.order.len()) {
            for i in 0..6 {
                cell[i * 7] = 1.0;
            }
        }
    }

    /// Разложение на месте.
    pub fn factor(&self, matrix: &mut [M6]) {
        let mut next = 0;
        let mut turned: Vec<M6> = Vec::new();
        for place in 0..self.order.len() {
            factor(&mut matrix[place]);
            let corner = matrix[place];
            let (from, to) = self.column(place);
            turned.clear();
            for below in &self.below[from..to] {
                let mut cell = transposed(&matrix[below.cell as usize]);
                divide(&mut cell, &corner);
                matrix[below.cell as usize] = transposed(&cell);
                turned.push(cell);
            }
            for i in from..to {
                let row = matrix[self.below[i].cell as usize];
                for column in &turned[..=i - from] {
                    reduce(&mut matrix[self.reduces[next] as usize], &row, column);
                    next += 1;
                }
            }
        }
    }

    /// Решает систему с разложенной матрицей; `v` — по телам, на месте.
    pub fn solve(&self, matrix: &[M6], v: &mut [V6]) {
        for place in 0..self.order.len() {
            let body = self.order[place] as usize;
            forward(&matrix[place], &mut v[body]);
            let x = v[body];
            let (from, to) = self.column(place);
            for i in from..to {
                let below = self.below[i];
                subtract(&mut v[self.order[below.place as usize] as usize], &matrix[below.cell as usize], &x);
            }
        }
        for place in (0..self.order.len()).rev() {
            let body = self.order[place] as usize;
            let mut x = v[body];
            let (from, to) = self.column(place);
            for i in from..to {
                let below = self.below[i];
                subtract_transposed(&mut x, &matrix[below.cell as usize], &v[self.order[below.place as usize] as usize]);
            }
            backward(&matrix[place], &mut x);
            v[body] = x;
        }
    }
}
