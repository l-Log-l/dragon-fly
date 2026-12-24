//! Какие из касаний на самом деле держат.
//!
//! Тела жёсткие, поэтому у касаний с одной нормалью скорость сближения меняется по плоскости линейно: не вошли тела друг в друга в крайних
//! точках — не войдут и между ними. Нужны только касания, которые лежат на нижней выпуклой оболочке точек «место поперёк нормали,
//! зазор», остальные из них следуют. Это не приближение: ответ для оставшихся — ответ и для всех, с нулевой силой у лишних. У холма,
//! вырванного из земли, из двух тысяч касаний остаётся полторы сотни.
//!
//! Оболочка растёт от одного огромного треугольника. Сначала в неё входят крайние точки восьми сторон, потом по очереди та, что ушла
//! под поверхность глубже других, пока глубже [`SLACK`] не останется ни одной. Место, где точка видна снизу, вырезается и заново
//! накрывается треугольниками вокруг неё. Числа целые, поэтому «ниже» и «выше» не путаются никогда, даже когда сто точек лежат ровно
//! в одной плоскости — а у блоков это обычное дело.

/// Долей в блоке: у места и у зазора.
pub const PLACE: f32 = 4096.0;
pub const DEPTH: f32 = 65536.0;
/// Настолько лишнее касание может войти глубже, чем следует из оставшихся, в долях зазора: 1/1024 блока.
const SLACK: i128 = 64;
/// Дальше этого от начала отсчёта места не бывает, в долях: 8192 блока. Конструкция из угла в угол короче.
pub const FAR: f32 = 33554432.0;

/// Касание: место поперёк нормали и зазор.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Spot {
    pub at: [i32; 2],
    pub gap: i32,
}

const NONE: u32 = u32::MAX;
/// Стороны, с крайних точек которых начинается поверхность, и насколько круто в них смотреть.
const SIDES: [[i64; 2]; 8] = [[1, 0], [1, 1], [0, 1], [-1, 1], [-1, 0], [-1, -1], [0, -1], [1, -1]];
const STEEP: i64 = 4 * (DEPTH / PLACE) as i64;

/// Треугольник поверхности: вершины против часовой стрелки, сосед за каждым ребром и самая глубокая точка под ним.
struct Face {
    ends: [u32; 3],
    near: [u32; 3],
    plane: [i64; 3],
    /// Первая из точек, которые лежат под ним глубже допуска; остальные — по цепочке.
    first: u32,
    deepest: (i128, u32),
    alive: bool,
}

#[derive(Default)]
pub struct Support {
    /// Места и зазоры, в конце — три далёкие вершины.
    spots: Vec<[i64; 3]>,
    next: Vec<u32>,
    /// В чьей очереди точка.
    home: Vec<u32>,
    faces: Vec<Face>,
    work: Vec<u32>,
    dead: Vec<u32>,
    /// Край выреза: откуда и куда идёт ребро, кто за ним и новый треугольник, что на нём стоит.
    rim: Vec<[u32; 3]>,
    /// Новый треугольник по вершине, откуда начинается его ребро.
    from: Vec<u32>,
}

impl Support {
    /// Записывает в `out` номера касаний, которые держат, по возрастанию.
    pub fn find(&mut self, spots: &[Spot], out: &mut Vec<u32>) {
        out.clear();
        if spots.len() < 2 {
            out.extend(0..spots.len() as u32);
            return;
        }
        self.start(spots);
        for [x, y] in SIDES {
            // из равных — дальняя вбок, потом дальняя вперёд: только она заведомо вершина
            let key = |s: &[i64; 3]| {
                let along = s[0] * x + s[1] * y;
                (along * STEEP - s[2], s[1] * x - s[0] * y, along)
            };
            let (first, rest) = self.spots[..spots.len()].split_first().expect("точки есть");
            let (_, last) = rest.iter().enumerate().fold((key(first), 0), |best, (i, s)| if key(s) > best.0 { (key(s), i + 1) } else { best });
            if self.home[last] != NONE {
                self.lower(self.home[last], last as u32);
            }
        }
        while let Some(face) = self.work.pop() {
            let own = &self.faces[face as usize];
            if own.alive && own.first != NONE {
                self.lower(face, own.deepest.1);
            }
        }
        let count = spots.len() as u32;
        out.extend(self.faces.iter().filter(|f| f.alive).flat_map(|f| f.ends).filter(|&i| i < count));
        out.sort_unstable();
        out.dedup();
    }

    /// Один треугольник над всеми точками. За край оболочки поверхность круто уходит вверх, к его вершинам: точка за краем нужна, если
    /// не лежит намного выше соседей. Тело за подшаг так круто не наклоняется.
    fn start(&mut self, spots: &[Spot]) {
        self.spots.clear();
        self.faces.clear();
        self.work.clear();
        let range = |i: usize| spots.iter().fold((i32::MAX, i32::MIN), |(low, high), s| (low.min(s.at[i]), high.max(s.at[i])));
        let ends = [range(0), range(1)];
        let middle = ends.map(|(low, high)| (low as i64 + high as i64) >> 1);
        let top = spots.iter().map(|s| s.gap as i64).max().unwrap_or(0);
        self.spots.extend(spots.iter().map(|s| [s.at[0] as i64 - middle[0], s.at[1] as i64 - middle[1], s.gap as i64]));
        let wide = ends.iter().map(|(low, high)| *high as i64 - *low as i64).max().unwrap_or(0) + PLACE as i64;
        let high = top + wide * 8 * (DEPTH / PLACE) as i64;
        let count = spots.len() as u32;
        self.spots.extend([[-2 * wide, -wide, high], [2 * wide, -wide, high], [0, 2 * wide, high]]);
        self.next.clear();
        self.next.resize(spots.len(), NONE);
        self.home.clear();
        self.home.resize(spots.len(), NONE);
        self.from.clear();
        self.from.resize(self.spots.len(), NONE);
        self.add([count, count + 1, count + 2], [NONE; 3]);
        for i in 0..count {
            self.wait(0, i);
        }
        self.work.push(0);
    }

    fn add(&mut self, ends: [u32; 3], near: [u32; 3]) -> u32 {
        let [a, b, c] = ends.map(|i| self.spots[i as usize]);
        let (p, q) = ([b[0] - a[0], b[1] - a[1], b[2] - a[2]], [c[0] - a[0], c[1] - a[1], c[2] - a[2]]);
        let plane = [p[1] * q[2] - p[2] * q[1], p[2] * q[0] - p[0] * q[2], p[0] * q[1] - p[1] * q[0]];
        debug_assert!(plane[2] > 0);
        self.faces.push(Face { ends, near, plane, first: NONE, deepest: (0, NONE), alive: true });
        self.faces.len() as u32 - 1
    }

    /// Насколько точка ниже плоскости треугольника, умноженное на удвоенную площадь: `plane[2]`.
    fn depth(&self, face: u32, spot: u32) -> i128 {
        let face = &self.faces[face as usize];
        let (from, to) = (self.spots[face.ends[0] as usize], self.spots[spot as usize]);
        -(0..3).map(|i| face.plane[i] as i128 * (to[i] - from[i]) as i128).sum::<i128>()
    }

    /// Ставит точку в очередь треугольника, под которым она лежит, если она глубже допуска.
    fn wait(&mut self, face: u32, spot: u32) {
        let depth = self.depth(face, spot);
        let own = &mut self.faces[face as usize];
        if depth > SLACK * own.plane[2] as i128 {
            self.next[spot as usize] = own.first;
            self.home[spot as usize] = face;
            own.first = spot;
            if depth > own.deepest.0 || own.deepest.1 == NONE {
                own.deepest = (depth, spot);
            }
        }
    }

    /// Опускает поверхность до точки, которая ждёт под этим треугольником.
    fn lower(&mut self, face: u32, spot: u32) {
        self.dead.clear();
        self.rim.clear();
        self.dead.push(face);
        self.faces[face as usize].alive = false;
        // все треугольники, под которыми точка лежит, и край между ними и остальными
        let mut n = 0;
        while n < self.dead.len() {
            let own = self.dead[n];
            n += 1;
            for k in 0..3 {
                let near = self.faces[own as usize].near[k];
                if near != NONE {
                    if !self.faces[near as usize].alive {
                        continue;
                    }
                    if self.depth(near, spot) > 0 {
                        self.faces[near as usize].alive = false;
                        self.dead.push(near);
                        continue;
                    }
                }
                let ends = self.faces[own as usize].ends;
                self.rim.push([ends[k], ends[(k + 1) % 3], near]);
            }
        }
        let first = self.faces.len() as u32;
        for i in 0..self.rim.len() {
            let [a, b, near] = self.rim[i];
            let new = self.add([a, b, spot], [near, NONE, NONE]);
            self.from[a as usize] = new;
            if near != NONE {
                let other = &mut self.faces[near as usize];
                let k = (0..3).find(|&k| other.ends[k] == b && other.ends[(k + 1) % 3] == a).expect("у соседей общее ребро");
                other.near[k] = new;
            }
        }
        for i in 0..self.rim.len() {
            let after = self.from[self.rim[i][1] as usize];
            let new = first + i as u32;
            self.faces[new as usize].near[1] = after;
            self.faces[after as usize].near[2] = new;
        }
        // точки вырезанных — тем новым, под которыми они теперь лежат
        for n in 0..self.dead.len() {
            let mut at = std::mem::replace(&mut self.faces[self.dead[n] as usize].first, NONE);
            while at != NONE {
                let after = self.next[at as usize];
                self.home[at as usize] = NONE;
                if at != spot {
                    if let Some(new) = self.under(first, spot, at) {
                        self.wait(new, at);
                    }
                }
                at = after;
            }
        }
        for new in first..self.faces.len() as u32 {
            if self.faces[new as usize].first != NONE {
                self.work.push(new);
            }
        }
    }

    /// Который из треугольников вокруг `middle` накрывает точку. Прямо под серединой — никакой: там она и сама вершина.
    fn under(&self, first: u32, middle: u32, spot: u32) -> Option<u32> {
        let zero = self.spots[middle as usize];
        let way = |i: u32| {
            let to = self.spots[i as usize];
            [to[0] - zero[0], to[1] - zero[1]]
        };
        let left = |a: [i64; 2], b: [i64; 2]| a[0] * b[1] - a[1] * b[0];
        let to = way(spot);
        (to != [0, 0]).then(|| (first..self.faces.len() as u32).find(|&f| {
            let ends = self.faces[f as usize].ends;
            left(way(ends[0]), to) >= 0 && left(to, way(ends[1])) > 0
        }))?
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::check::{in_parallel, Random};

    /// Касания на сетке блоков: ровно, как попало, на склоне, ступенями; иногда все на одной прямой.
    fn heap(r: &mut Random, round: usize) -> Vec<Spot> {
        let size = [256, 4096, 4096 * 20, FAR as i64][r.range(0, 4) as usize];
        let step = [1, 256, 4096][r.range(0, 3) as usize].min(size);
        let tilt = [0, 1].map(|_| r.range(-100, 100));
        (0..r.range(2, 200))
            .map(|_| {
                let mut at = [0, 1].map(|_| r.range(-size, size + 1) / step * step);
                if round % 7 == 0 {
                    at[1] = at[0] / 2;
                }
                let gap = match round % 4 {
                    0 => 0,
                    1 => r.range(-500, 16000),
                    2 => (at[0] * tilt[0] + at[1] * tilt[1]) / 64,
                    _ => r.range(0, 4) * 4096,
                };
                Spot { at: at.map(|c| c as i32), gap: gap as i32 }
            })
            .collect()
    }

    /// Тело как-то наклонилось и опустилось, но в отобранные точки не вошло. Значит, не вошло и в остальные.
    #[test]
    fn the_chosen_hold_the_rest() {
        let left = std::sync::atomic::AtomicUsize::new(0);
        in_parallel(400, |round| {
            let mut r = Random::new(7919 * round as u64 + 3);
            let spots = heap(&mut r, round);
            let mut out = Vec::new();
            Support::default().find(&spots, &mut out);
            assert!(!out.is_empty() && out.windows(2).all(|w| w[0] < w[1]));
            // наклон — в 1/2^20 блока на блок
            let check = |slope: [i64; 2]| {
                let above = |s: &Spot| ((s.gap as i128) << 16) - (0..2).map(|i| s.at[i] as i128 * slope[i] as i128).sum::<i128>();
                let low = out.iter().map(|&i| above(&spots[i as usize])).min().unwrap();
                for s in &spots {
                    assert!(above(s) >= low - ((SLACK + 1) << 16), "раунд {round}, {s:?}, наклон {slope:?}");
                }
            };
            for _ in 0..200 {
                let most = [1 << 10, 1 << 16, 1 << 20][r.range(0, 3) as usize];
                check([0, 1].map(|_| r.range(-most, most + 1)));
            }
            // труднее всего, когда тело легло ровно на три из них
            for _ in 0..400 {
                let [a, b, c] = [0; 3].map(|_| spots[out[r.range(0, out.len() as i64) as usize] as usize]);
                let way = |to: Spot| [(to.at[0] - a.at[0]) as i128, (to.at[1] - a.at[1]) as i128, (to.gap - a.gap) as i128];
                let (p, q) = (way(b), way(c));
                let area = p[0] * q[1] - p[1] * q[0];
                if area != 0 {
                    let slope = [p[2] * q[1] - p[1] * q[2], p[0] * q[2] - p[2] * q[0]].map(|c| (c << 16) / area);
                    if slope.iter().all(|c| c.abs() <= 1 << 20) {
                        check(slope.map(|c| c as i64));
                    }
                }
            }
            left.fetch_add(out.len(), std::sync::atomic::Ordering::Relaxed);
        });
        let left = left.into_inner();
        assert!(left < 400 * 14, "лишнего не остаётся: {left}");
    }

    #[test]
    fn a_plate_stands_on_its_corners() {
        let plate: Vec<Spot> = (0..49).map(|i| Spot { at: [i % 7 * 4096, i / 7 * 4096], gap: 0 }).collect();
        let mut out = Vec::new();
        let mut support = Support::default();
        support.find(&plate, &mut out);
        assert_eq!(out, [0, 6, 42, 48]);
        // бугорок посередине ниже остальных: держит он, а края — чтобы не завалиться
        let mut bump = plate.clone();
        bump[24].gap = -200;
        support.find(&bump, &mut out);
        assert_eq!(out, [0, 6, 24, 42, 48]);
        // одно и то же место: держит нижнее касание
        support.find(&[Spot { at: [5, 5], gap: 90 }, Spot { at: [5, 5], gap: 10 }], &mut out);
        assert_eq!(out, [1]);
        support.find(&plate[..1], &mut out);
        assert_eq!(out, [0]);
    }
}
