//! Тело глазами воды и воздуха: столбики клеток, грани и суммы по ним.
//!
//! Всё здесь — в осях тела, от центра масс, в блоках. Силы от скорости не считаются по граням каждый подшаг: пока тело
//! не сдвинулось заметно, суммы те же, а сила — это сумма, умноженная на скорость ([`crate::medium`]).

use crate::math::{blocks, fine, turned};
use crate::flood::Cabin;
use crate::group::Ground;
use crate::medium::{Liquid, Media};
use kernel::fixed::{from_block, Point, BLOCK, FRAC, UNITS};
use kernel::fluid::{Bath, Probe};
use kernel::hull::{Hull, HullSection, SIDES, TILT};
use kernel::section::{Blocks, ROWS};
use kernel::volume::Volume;
use solver::small::{cross, dot3, push6, push_outer, M6, V3, V6};
use std::ops::Range;

/// Тело меньше стольких столбиков считается тоньше: каждый столбик делится на четыре. Тогда подводный объём, его середина и
/// остойчивость точны при любом наклоне, пока поверхность не дошла до торца столбика. У большого тела доля одного столбика
/// и так ничтожна.
pub(crate) const FEW: usize = 1000;
/// Где стоят четверти: точки Гаусса на отрезке длиной 1.
const GAUSS: f32 = 0.288_675_13;

/// Столбик клеток вдоль оси корпуса.
#[derive(Clone, Copy, Debug)]
pub(crate) struct Post {
    /// Где он поперёк: вдоль первой и второй осей после оси корпуса.
    pub across: [f32; 2],
    pub from: f32,
    pub to: f32,
    pub area: f32,
}

/// Открытая грань.
#[derive(Clone, Copy, Debug)]
pub(crate) struct Face {
    pub at: V3,
    /// Наружу, с учётом наклона ступеней; длина — корень из площади склона.
    pub normal: V3,
    /// Ось, вдоль которой смотрит сама грань клетки.
    pub axis: usize,
    /// Грань — квадрат, а не точка: её второй момент вдоль каждой из сторон.
    pub own: f32,
}

/// Суммы по граням одной секции, мокрым или сухим.
#[derive(Clone, Debug)]
pub(crate) struct Patch {
    /// Σ ρA·g·gᵀ, где `g = (n, r × n)`: с какой скоростью грань идёт вдоль своей нормали. Отдельно по осям, куда грани
    /// смотрят.
    pub drag: [M6; 3],
    /// Σ ρA, Σ ρA·r и Σ ρA·r².
    pub mass: f32,
    pub first: V3,
    pub second: f32,
    /// Площадь граней, которые смотрят вдоль каждой оси.
    pub size: V3,
    /// Кривизна: выпуклые рёбра минус вогнутые.
    pub edges: f32,
    /// Σ ρA·(скорость, ниже которой жидкость вязкая) и Σ ρA·(во сколько раз она тормозит сильнее обычной).
    pub calm: f32,
    pub thick: f32,
    /// Σ ρA·w и Σ ρA·g·(n·w): течение `w` у каждой грани своё.
    pub flow: V3,
    pub push: [V6; 3],
    pub wet: bool,
}

impl Patch {
    fn new(wet: bool) -> Patch {
        Patch { drag: [[0.0; 36]; 3], mass: 0.0, first: [0.0; 3], second: 0.0, size: [0.0; 3], edges: 0.0, calm: 0.0, thick: 0.0, flow: [0.0; 3], push: [[0.0; 6]; 3], wet }
    }

    /// Добавляет долю `share` грани; `density` — чего её касается, `liquid` — что это за жидкость и куда она здесь течёт.
    fn add(&mut self, face: &Face, share: f32, density: f32, liquid: Option<(&Liquid, &V3)>) {
        let n = &face.normal;
        let twist = cross(&face.at, n);
        let g: V6 = [n[0], n[1], n[2], twist[0], twist[1], twist[2]];
        let k = leading(n);
        let weight = share * density;
        push_outer(&mut self.drag[k], &g.map(|c| c * weight), &g);
        for i in [(face.axis + 1) % 3, (face.axis + 2) % 3] {
            self.drag[k][(3 + i) * 7] += weight * face.own;
        }
        let area = dot3(n, n);
        self.size[k] += share * area;
        let mass = weight * area;
        self.mass += mass;
        for i in 0..3 {
            self.first[i] += mass * face.at[i];
        }
        self.second += mass * dot3(&face.at, &face.at);
        if let Some((liquid, w)) = liquid {
            self.calm += mass * liquid.calm;
            self.thick += mass * liquid.drag;
            push6(&mut self.push[k], &g, weight * dot3(n, w));
            for i in 0..3 {
                self.flow[i] += mass * w[i];
            }
        }
    }

    /// `self += other · by`; площадь и рёбра — без плотности.
    fn mix(&mut self, other: &Patch, by: f32, density: f32) {
        for k in 0..3 {
            for i in 0..36 {
                self.drag[k][i] += other.drag[k][i] * (by * density);
            }
            self.size[k] += other.size[k] * by;
            self.first[k] += other.first[k] * (by * density);
        }
        self.mass += other.mass * (by * density);
        self.second += other.second * (by * density);
        self.edges += other.edges * by;
    }

    /// Вся жидкость у этих граней одна и стоит.
    fn dip(&mut self, liquid: &Liquid) {
        self.calm = self.mass * liquid.calm;
        self.thick = self.mass * liquid.drag;
    }

    fn area(&self) -> f32 {
        self.size[0] + self.size[1] + self.size[2]
    }
}

/// Ось, вдоль которой вектор длиннее всего.
pub(crate) fn leading(v: &V3) -> usize {
    let mut best = 0;
    for i in 1..3 {
        if v[i].abs() > v[best].abs() {
            best = i;
        }
    }
    best
}

/// Секция тела: её столбики, грани и суммы по ней всей, будто плотность — единица.
struct Cluster {
    posts: Range<usize>,
    faces: Range<usize>,
    low: V3,
    high: V3,
    volume: f32,
    first: V3,
    whole: Patch,
}

/// Лопасть: площадь граней, которые смотрят вдоль одной оси, и размах вдоль двух других.
#[derive(Clone, Copy, Default, Debug)]
pub(crate) struct Wing {
    area: f32,
    spans: [f32; 2],
}

impl Wing {
    /// Удлинение лопасти, если поток идёт по ней со скоростью `along` вдоль первой и второй осей после её оси.
    pub fn aspect(&self, along: [f32; 2]) -> f32 {
        let (p, q) = (along[0] * along[0], along[1] * along[1]);
        if p + q <= f32::MIN_POSITIVE || self.area <= 0.0 {
            return 0.0;
        }
        // размах — поперёк потока; граней у лопасти две, а площадь одна
        let span = (self.spans[1] * self.spans[1] * p + self.spans[0] * self.spans[0] * q) / (p + q);
        2.0 * span / self.area
    }
}

/// Что под водой и что над ней.
#[derive(Default)]
pub(crate) struct Soak {
    /// Вытесненная вода: Σ ρV и Σ ρV·r.
    pub mass: f32,
    pub first: V3,
    /// Срез тела поверхностью воды: Σ ρA, Σ ρA·r, Σ ρA·r·rᵀ (`xx, yy, zz, yz, zx, xy`).
    pub plane: f32,
    pub plane_first: V3,
    pub plane_second: V6,
    pub patches: Vec<Patch>,
    /// Лопасти: сухие и мокрые, по осям.
    pub wings: [[Wing; 3]; 2],
    /// На сколько блоков вглубь тело увлекает за собой среду: сухая и мокрая поверхности.
    pub depth: [f32; 2],
}

pub(crate) struct Skin {
    pub hull: Hull,
    /// Центр масс, от которого всё отсчитано.
    pub center: Point,
    posts: Vec<Post>,
    faces: Vec<Face>,
    clusters: Vec<Cluster>,
    pub cabins: Vec<Cabin>,
    /// Глубина увлечения для коробки размером с тело: больше неё не бывает.
    deepest: f32,
    pub volume: f32,
}

impl Skin {
    pub fn new(hull: Hull, blocks: &Blocks, center: Point) -> Skin {
        let mut skin = Skin { hull, center, posts: Vec::new(), faces: Vec::new(), clusters: Vec::new(), cabins: Vec::new(), deepest: 0.0, volume: 0.0 };
        let corner = skin.corner([0; 3]);
        skin.cabins = skin.hull.rooms.iter().map(|r| Cabin::new(r, &corner, skin.hull.axis)).collect();
        let sections = std::mem::take(&mut skin.hull.sections);
        let (mut low, mut high) = ([f32::MAX; 3], [f32::MIN; 3]);
        for section in &sections {
            skin.cluster(section, blocks);
        }
        skin.hull.sections = sections;
        if skin.posts.len() <= FEW {
            skin.quarter();
        }
        for n in 0..skin.clusters.len() {
            skin.measure(n);
            let cluster = &skin.clusters[n];
            skin.volume += cluster.volume;
            for i in 0..3 {
                low[i] = low[i].min(cluster.low[i]);
                high[i] = high[i].max(cluster.high[i]);
            }
        }
        if low[0] < high[0] {
            let [a, b, c] = [0, 1, 2].map(|i| high[i] - low[i]);
            skin.deepest = (a * b + b * c + c * a) / (std::f32::consts::PI * (a + b + c));
        }
        skin
    }

    /// Сколько у тела граней: столько и стоит счёт.
    pub fn size(&self) -> usize {
        self.faces.len()
    }

    /// Угол секции от центра масс.
    pub fn corner(&self, at: [i32; 3]) -> V3 {
        [0, 1, 2].map(|i| blocks(from_block(at[i] * 16) - self.center[i]))
    }

    fn cluster(&mut self, section: &HullSection, table: &Blocks) {
        let (first_post, first_face) = (self.posts.len(), self.faces.len());
        let base = self.corner(section.at);
        let (a, u, v) = axes(self.hull.axis);
        let mut place = [0usize; 3];
        for i in 0..16 {
            for k in 0..16 {
                (place[u], place[v]) = (i, k);
                let mut start = None;
                for n in 0..=16 {
                    place[a] = n;
                    let solid = n < 16 && section.bulk[place[1] << 4 | place[2]] >> place[0] & 1 == 1;
                    match (solid, start) {
                        (true, None) => start = Some(n),
                        (false, Some(from)) => {
                            let across = [base[u] + i as f32 + 0.5, base[v] + k as f32 + 0.5];
                            self.posts.push(Post { across, from: base[a] + from as f32, to: base[a] + n as f32, area: 1.0 });
                            start = None;
                        }
                        _ => {}
                    }
                }
            }
        }
        let normal = |cell: usize, side: usize, area: f32| {
            let axis = side % 3;
            let mut n = [0.0; 3];
            n[axis] = if side >= 3 { 1.0 } else { -1.0 };
            if let Ok(i) = section.slopes.binary_search_by_key(&(cell as u16, side as u8), |s| (s.cell, s.side)) {
                for k in 0..2 {
                    n[(axis + 1 + k) % 3] = section.slopes[i].tilt[k] as f32 / TILT as f32;
                }
            }
            // у склона под углом площадь больше его тени, но у ступени две грани: каждой достаётся доля
            let length = dot3(&n, &n).sqrt();
            n.map(|c| c * (area / (length * length * length)).sqrt())
        };
        for side in 0..SIDES {
            for row in 0..ROWS {
                let mut bits = section.faces[side][row];
                while bits != 0 {
                    let x = bits.trailing_zeros() as usize;
                    bits &= bits - 1;
                    let mut at = [base[0] + x as f32 + 0.5, base[1] + (row >> 4) as f32 + 0.5, base[2] + (row & 15) as f32 + 0.5];
                    at[side % 3] += if side >= 3 { 0.5 } else { -0.5 };
                    let normal = normal(row << 4 | x, side, 1.0);
                    self.faces.push(Face { at, normal, axis: side % 3, own: dot3(&normal, &normal) / 12.0 });
                }
            }
        }
        let mut edges = section.edges;
        for part in &section.parts {
            let shape = table.shape(part.shape);
            let unit = 1.0 / UNITS as f32;
            let cell = part.cell as usize;
            let corner = [base[0] + (cell & 15) as f32, base[1] + (cell >> 8) as f32, base[2] + (cell >> 4 & 15) as f32];
            let middle = [0, 1, 2].map(|i| corner[i] + shape.middle[i] as f32 * unit);
            let shadow = shape.shadow.map(|s| s as f32 * unit * unit);
            let half = shape.volume as f32 * unit * unit * unit / shadow[a] / 2.0;
            self.posts.push(Post { across: [middle[u], middle[v]], from: middle[a] - half, to: middle[a] + half, area: shadow[a] });
            for side in (0..SIDES).filter(|&s| part.open >> s & 1 == 1) {
                let area = shadow[side % 3];
                let normal = normal(cell, side, area);
                self.faces.push(Face { at: middle, normal, axis: side % 3, own: dot3(&normal, &normal) * area / 12.0 });
                // у одинокого куба двенадцать рёбер на шесть сторон
                edges += 2;
            }
        }
        let mut whole = Patch::new(false);
        whole.edges = edges as f32;
        self.clusters.push(Cluster {
            posts: first_post..self.posts.len(),
            faces: first_face..self.faces.len(),
            low: [f32::MAX; 3],
            high: [f32::MIN; 3],
            volume: 0.0,
            first: [0.0; 3],
            whole,
        });
    }

    /// Делит каждый столбик на четыре.
    fn quarter(&mut self) {
        let old = std::mem::take(&mut self.posts);
        for cluster in &mut self.clusters {
            let first = self.posts.len();
            self.posts.extend(old[cluster.posts.clone()].iter().flat_map(quartered));
            cluster.posts = first..self.posts.len();
        }
    }

    /// Суммы секции целиком и её коробка.
    fn measure(&mut self, n: usize) {
        let (a, u, v) = axes(self.hull.axis);
        let cluster = &mut self.clusters[n];
        for post in &self.posts[cluster.posts.clone()] {
            let volume = post.area * (post.to - post.from);
            let half = post.area.sqrt() * 0.5;
            cluster.volume += volume;
            cluster.first[a] += volume * (post.from + post.to) * 0.5;
            for (axis, at) in [(u, post.across[0]), (v, post.across[1])] {
                cluster.first[axis] += volume * at;
                cluster.low[axis] = cluster.low[axis].min(at - half);
                cluster.high[axis] = cluster.high[axis].max(at + half);
            }
            cluster.low[a] = cluster.low[a].min(post.from);
            cluster.high[a] = cluster.high[a].max(post.to);
        }
        for face in &self.faces[cluster.faces.clone()] {
            cluster.whole.add(face, 1.0, 1.0, None);
        }
    }

    /// Что под водой, если поверхность ровная и стоит на `level` выше центра масс. `up` — верх мира в осях тела.
    pub fn soak_even(&self, up: &V3, level: f32, liquid: &Liquid, air: f32, soak: &mut Soak) {
        soak.clear();
        for cluster in &self.clusters {
            let height = |k: usize| (cluster.low[k] + cluster.high[k]) * 0.5 * up[k];
            let half = |k: usize| (cluster.high[k] - cluster.low[k]) * 0.5 * up[k].abs();
            let (middle, half) = (height(0) + height(1) + height(2), half(0) + half(1) + half(2));
            let mut wet = Patch::new(true);
            if middle + half <= level {
                soak.mass += cluster.volume * liquid.density;
                for i in 0..3 {
                    soak.first[i] += cluster.first[i] * liquid.density;
                }
                wet.mix(&cluster.whole, 1.0, liquid.density);
                wet.dip(liquid);
                soak.patches.push(wet);
                continue;
            }
            let mut dry = Patch::new(false);
            dry.mix(&cluster.whole, 1.0, air);
            if middle - half < level {
                for post in &self.posts[cluster.posts.clone()] {
                    soak.cut(self.hull.axis, post, up, level, liquid.density);
                }
                let mut part = Patch::new(true);
                for face in &self.faces[cluster.faces.clone()] {
                    let share = submerged(face, up, level);
                    if share > 0.0 {
                        part.add(face, share, 1.0, None);
                    }
                }
                part.edges = cluster.whole.edges * part.area() / cluster.whole.area().max(f32::MIN_POSITIVE);
                wet.mix(&part, 1.0, liquid.density);
                wet.dip(liquid);
                dry.mix(&part, -1.0, air);
                soak.patches.push(wet);
            }
            soak.patches.push(dry);
        }
        soak.finish(self.deepest);
    }

    /// То же для реки, водопада и берега: поверхность и течение у каждой клетки свои. `turn` — оси тела в мире, `at` — центр
    /// масс.
    pub fn soak_uneven(&self, turn: &[V3; 3], at: Point, bath: &mut Bath, terrain: &Volume, table: &Blocks, media: &Media, air: f32, soak: &mut Soak) {
        soak.clear();
        let up = [turn[0][1], turn[1][1], turn[2][1]];
        let world = |r: &V3| {
            let r = turned(turn, r);
            [at[0] + fine(r[0]), at[1] + fine(r[1]), at[2] + fine(r[2])]
        };
        let (a, u, v) = axes(self.hull.axis);
        let highest = blocks(bath.top - at[1]);
        for cluster in &self.clusters {
            let height = |k: usize| (cluster.low[k] * up[k]).min(cluster.high[k] * up[k]);
            let mut dry = Patch::new(false);
            if height(0) + height(1) + height(2) >= highest {
                dry.mix(&cluster.whole, 1.0, air);
                soak.patches.push(dry);
                continue;
            }
            for post in &self.posts[cluster.posts.clone()] {
                let mut from = post.from;
                while from < post.to - 1e-3 {
                    let piece = Post { from, to: (from + 1.0).min(post.to), ..*post };
                    from += 1.0;
                    let mut middle = [0.0; 3];
                    middle[a] = (piece.from + piece.to) * 0.5;
                    middle[u] = post.across[0];
                    middle[v] = post.across[1];
                    for column in columns_around(bath, terrain, table, world(&middle)).into_iter().flatten() {
                        let liquid = media.liquid(column.kind);
                        soak.cut(self.hull.axis, &piece, &up, blocks(column.top - at[1]), liquid.density * column.share);
                    }
                }
            }
            let mut wet = Patch::new(true);
            for face in &self.faces[cluster.faces.clone()] {
                // вода — по ту сторону грани
                let mut out = face.at;
                out[face.axis] += if face.normal[face.axis] > 0.0 { 0.25 } else { -0.25 };
                let mut whole = 0.0;
                for column in columns_around(bath, terrain, table, world(&out)).into_iter().flatten() {
                    let share = submerged(face, &up, blocks(column.top - at[1])) * column.share;
                    if share > 0.0 {
                        whole += share;
                        let liquid = media.liquid(column.kind);
                        let flow = liquid.current(bath.flow(terrain, table, column.cell));
                        let flow = [dot3(&turn[0], &flow), dot3(&turn[1], &flow), dot3(&turn[2], &flow)];
                        wet.add(face, share, liquid.density, Some((&liquid, &flow)));
                    }
                }
                if whole < 1.0 {
                    dry.add(face, 1.0 - whole, air, None);
                }
            }
            let part = wet.area() / cluster.whole.area().max(f32::MIN_POSITIVE);
            (wet.edges, dry.edges) = (cluster.whole.edges * part, cluster.whole.edges * (1.0 - part));
            for patch in [wet, dry] {
                if patch.mass > 0.0 {
                    soak.patches.push(patch);
                }
            }
        }
        soak.finish(self.deepest);
    }

    /// Высота поверхности над точкой у центра масс `at`: `None` — там сухо.
    pub fn surface(bath: &mut Bath, ground: &Ground, at: Point, point: Point) -> Option<(u8, f32)> {
        nearest(bath, ground, point).map(|column| (column.kind, blocks(column.top - at[1])))
    }

    /// То же вместе с течением, блоков/с.
    pub fn stream(bath: &mut Bath, ground: &Ground, at: Point, point: Point) -> Option<(u8, f32, V3)> {
        let column = nearest(bath, ground, point)?;
        let flow = ground.media.liquid(column.kind).current(bath.flow(&ground.terrain, &ground.blocks, column.cell));
        Some((column.kind, blocks(column.top - at[1]), flow))
    }
}

/// Столбик, разделённый на четыре.
pub(crate) fn quartered(post: &Post) -> [Post; 4] {
    let step = GAUSS * post.area.sqrt();
    [(-step, -step), (-step, step), (step, -step), (step, step)]
        .map(|(i, k)| Post { across: [post.across[0] + i, post.across[1] + k], area: post.area / 4.0, ..*post })
}

/// Оси тела: вдоль корпуса и две поперёк.
#[inline]
pub(crate) fn axes(axis: usize) -> (usize, usize, usize) {
    (axis, (axis + 1) % 3, (axis + 2) % 3)
}

/// Доля грани под водой.
#[inline]
fn submerged(face: &Face, up: &V3, level: f32) -> f32 {
    let tall = (up[(face.axis + 1) % 3].abs() + up[(face.axis + 2) % 3].abs()).max(0.1);
    ((level - dot3(&face.at, up)) / tall + 0.5).clamp(0.0, 1.0)
}

/// Часть отрезка столбика под водой; `None` — весь сухой. Третье число — где его пересекает поверхность, если пересекает.
#[inline]
pub(crate) fn wet_part(axis: usize, post: &Post, up: &V3, level: f32) -> Option<(f32, f32, Option<f32>)> {
    let (a, u, v) = axes(axis);
    let left = level - post.across[0] * up[u] - post.across[1] * up[v];
    // ось корпуса — самая вертикальная, но при смене осей запас всё же бывает
    let slope = if up[a].abs() < 0.05 { if up[a] < 0.0 { -0.05 } else { 0.05 } } else { up[a] };
    let cut = left / slope;
    let (from, to) = if slope > 0.0 { (post.from, post.to.min(cut)) } else { (post.from.max(cut), post.to) };
    (to > from).then_some((from, to, (cut > post.from && cut < post.to).then_some(cut)))
}

impl Soak {
    fn clear(&mut self) {
        self.mass = 0.0;
        self.first = [0.0; 3];
        self.plane = 0.0;
        self.plane_first = [0.0; 3];
        self.plane_second = [0.0; 6];
        self.patches.clear();
    }

    /// Добавляет подводную часть столбика.
    fn cut(&mut self, axis: usize, post: &Post, up: &V3, level: f32, density: f32) {
        let Some((from, to, cut)) = wet_part(axis, post, up, level) else { return };
        let (a, u, v) = axes(axis);
        let mass = density * post.area * (to - from);
        self.mass += mass;
        self.first[a] += mass * (from + to) * 0.5;
        self.first[u] += mass * post.across[0];
        self.first[v] += mass * post.across[1];
        if let Some(cut) = cut {
            let plane = density * post.area / up[a].abs().max(0.05);
            let mut r = [0.0; 3];
            (r[a], r[u], r[v]) = (cut, post.across[0], post.across[1]);
            self.plane += plane;
            for i in 0..3 {
                self.plane_first[i] += plane * r[i];
                self.plane_second[i] += plane * r[i] * r[i];
                self.plane_second[i + 3] += plane * r[(i + 1) % 3] * r[(i + 2) % 3];
            }
        }
    }

    /// Лопасти и глубина увлечения — по всей поверхности сразу.
    fn finish(&mut self, deepest: f32) {
        for wet in [false, true] {
            let mut sums = [(0.0f32, 0.0f32, [0.0f32; 4]); 3];
            let (mut area, mut edges) = (0.0, 0.0);
            for patch in self.patches.iter().filter(|p| p.wet == wet) {
                area += patch.area();
                edges += patch.edges;
                for k in 0..3 {
                    let (p, q) = ((k + 1) % 3, (k + 2) % 3);
                    let d = &patch.drag[k];
                    sums[k].0 += patch.size[k];
                    sums[k].1 += d[k * 7];
                    // у грани, которая смотрит вдоль k, g[3 + p] = r_q и g[3 + q] = −r_p
                    for (slot, v) in [d[k * 6 + 3 + p], d[(3 + p) * 7], d[k * 6 + 3 + q], d[(3 + q) * 7]].into_iter().enumerate() {
                        sums[k].2[slot] += v;
                    }
                }
            }
            for k in 0..3 {
                let (size, mass, s) = sums[k];
                let span = |first: f32, second: f32| (12.0 * (second / mass - first / mass * (first / mass)).max(0.0)).sqrt();
                self.wings[wet as usize][k] = if mass > 0.0 { Wing { area: size, spans: [span(s[2], s[3]), span(s[0], s[1])] } } else { Wing::default() };
            }
            // обратная средняя кривизна: у шара и цилиндра так выходит точная присоединённая масса
            let curved = if edges > 0.0 { 2.0 * area / (std::f32::consts::PI * edges) } else { f32::INFINITY };
            self.depth[wet as usize] = curved.min(deepest);
        }
    }
}

/// Столбец воды рядом с точкой: его доля, вид жидкости, поверхность и клетка, где он найден.
#[derive(Clone, Copy)]
struct Column {
    share: f32,
    kind: u8,
    top: i64,
    cell: [i32; 3],
}

/// Ближайший к точке столбец воды.
fn nearest(bath: &mut Bath, ground: &Ground, point: Point) -> Option<Column> {
    let mut best: Option<Column> = None;
    for column in columns_around(bath, &ground.terrain, &ground.blocks, point).into_iter().flatten() {
        if best.map_or(true, |b| column.share > b.share) {
            best = Some(column);
        }
    }
    best
}

/// Четыре столбца мира вокруг точки. Доли плавно меняются с её сдвигом: иначе на каждой границе клеток сила прыгала бы.
/// Столбцы, где стоит целый блок, не в счёт.
fn columns_around(bath: &mut Bath, terrain: &Volume, table: &Blocks, point: Point) -> [Option<Column>; 4] {
    let half = BLOCK / 2;
    let (x, z) = (point[0] - half, point[2] - half);
    let y = (point[1] >> FRAC) as i32;
    let part = |v: i64| blocks(v & (BLOCK - 1));
    let (px, pz) = (part(x), part(z));
    let mut out = [None; 4];
    let mut whole = 0.0;
    for (n, column) in out.iter_mut().enumerate() {
        let (i, k) = (n & 1, n >> 1);
        let share = (if i == 0 { 1.0 - px } else { px }) * (if k == 0 { 1.0 - pz } else { pz });
        let cell = [(x >> FRAC) as i32 + i as i32, y, (z >> FRAC) as i32 + k as i32];
        let mut probe = (bath.at(terrain, table, cell), cell);
        if probe.0 == Probe::Dry {
            // точка над водой, а сам кусок тела в ней может быть
            let below = [cell[0], y - 1, cell[2]];
            probe = match bath.at(terrain, table, below) {
                Probe::Wet(kind, top) => (Probe::Wet(kind, top), below),
                _ => probe,
            };
        }
        match probe {
            (Probe::Solid, _) => {}
            (Probe::Dry, _) => whole += share,
            (Probe::Wet(kind, top), cell) => {
                whole += share;
                *column = Some(Column { share, kind, top, cell });
            }
        }
    }
    if whole > 0.0 {
        out.iter_mut().flatten().for_each(|c| c.share /= whole);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use kernel::check::{in_parallel, Random};
    use kernel::rot::Quat;
    use kernel::section::{cell, Block, Packed, Section, CELLS};
    use kernel::shape::{Shape, CUBE};
    use solver::small::{add3, dot6};

    const STONE: u32 = 1;
    const SLAB: u32 = 2;
    /// Точек вдоль ребра блока в прямом счёте.
    const FINE: usize = 20;

    fn table() -> Blocks {
        let mut b = Blocks::new();
        let slab = b.add_shape(Shape::from_boxes(&[[0, 0, 0, 256, 128, 256]]).unwrap());
        b.set_state(STONE, Block { shape: CUBE, solid: true, ..Block::default() });
        b.set_state(SLAB, Block { shape: slab, solid: true, ..Block::default() });
        b
    }

    fn volume(b: &Blocks, cells: &[([i32; 3], u32)]) -> Volume {
        let mut parts: std::collections::BTreeMap<[i32; 3], Vec<u32>> = Default::default();
        for (at, state) in cells {
            parts.entry(at.map(|c| c >> 4)).or_insert_with(|| vec![0; CELLS])[cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize)] = *state;
        }
        let mut v = Volume::new();
        for (at, states) in parts {
            let mut words = vec![0u64; CELLS / 16];
            for (i, s) in states.iter().enumerate() {
                words[i / 16] |= (*s as u64) << (i % 16 * 4);
            }
            v.put(at, Section::new(Packed::new(4, (0..16).collect(), words).unwrap(), Vec::new(), b), b);
        }
        v
    }

    /// Середины долей отрезка 0..1.
    fn steps() -> impl Iterator<Item = f32> + Clone {
        (0..FINE).map(|i| (i as f32 + 0.5) / FINE as f32)
    }

    /// Случайное тело у стыка секций, случайный наклон и уровень воды — против прямого счёта по точкам.
    #[test]
    fn soaking_matches_a_fine_count() {
        let b = table();
        in_parallel(64, |round| {
            let mut r = Random::new(9000 + round as u64);
            let size = [r.range(1, 5), r.range(1, 5), r.range(1, 5)].map(|s| s as i32);
            let mut cells = vec![([14, 15, -2], STONE)];
            for x in 0..size[0] {
                for y in 0..size[1] {
                    for z in 0..size[2] {
                        let at = [14 + x, 15 + y, z - 2];
                        match r.range(0, 7) {
                            0 | 1 => {}
                            2 => cells.push((at, SLAB)),
                            _ => cells.push((at, STONE)),
                        }
                    }
                }
            }
            let q = Quat::normalized([0; 4].map(|_: i64| r.range(-(1 << 30), 1 << 30)));
            let turn = crate::math::columns(&q.matrix());
            let up = [turn[0][1], turn[1][1], turn[2][1]];
            let center = [15 * BLOCK + BLOCK / 4, 16 * BLOCK, 0];
            let skin = Skin::new(Hull::find(&volume(&b, &cells), &b, leading(&up), None), &b, center);
            let level = r.range(-200, 200) as f32 / 100.0;
            let mut soak = Soak::default();
            skin.soak_even(&up, level, &Liquid { density: 2.0, ..Liquid::default() }, 0.5, &mut soak);

            // объём: блоки, полублоки и отсеки
            let mut boxes: Vec<(V3, f32)> = Vec::new();
            for section in &skin.hull.sections {
                let corner = skin.corner(section.at);
                let place = |i: usize| [corner[0] + (i & 15) as f32, corner[1] + (i >> 8) as f32, corner[2] + (i >> 4 & 15) as f32];
                boxes.extend((0..CELLS).filter(|&i| section.bulk[i >> 4] >> (i & 15) & 1 == 1).map(|i| (place(i), 1.0)));
                boxes.extend(section.parts.iter().map(|p| (place(p.cell as usize), 0.5)));
            }
            let (mut mass, mut first) = (0.0f64, [0.0f64; 3]);
            for (corner, tall) in &boxes {
                for (x, y, z) in steps().flat_map(|x| steps().flat_map(move |y| steps().map(move |z| (x, y, z)))) {
                    let at = add3(corner, &[x, y * tall, z]);
                    if dot3(&at, &up) < level {
                        let part = 2.0 * *tall as f64 / (FINE * FINE * FINE) as f64;
                        mass += part;
                        (0..3).for_each(|k| first[k] += part * at[k] as f64);
                    }
                }
            }
            let count = boxes.len() as f64;
            // срезанный угол столбика — ошибка до двух сотых блока
            assert!((soak.mass as f64 - mass).abs() < 0.02 * count + 0.04, "раунд {round}: {} вместо {mass}", soak.mass);
            for k in 0..3 {
                assert!((soak.first[k] as f64 - first[k]).abs() < 0.04 * count + 0.08, "раунд {round}: {:?} вместо {first:?}", soak.first);
            }

            // мокрая и сухая площадь
            let area: f32 = skin.faces.iter().map(|f| dot3(&f.normal, &f.normal)).sum();
            let mut wet = 0.0;
            for face in &skin.faces {
                let (p, q) = ((face.axis + 1) % 3, (face.axis + 2) % 3);
                let under = steps().flat_map(|a| steps().map(move |b| (a, b))).filter(|&(a, b)| {
                    let mut at = face.at;
                    at[p] += a - 0.5;
                    at[q] += b - 0.5;
                    dot3(&at, &up) < level
                });
                wet += dot3(&face.normal, &face.normal) * under.count() as f32 / (FINE * FINE) as f32;
            }
            let of = |wet: bool, density: f32| soak.patches.iter().filter(|p| p.wet == wet).map(|p| p.mass / density).sum::<f32>();
            assert!((of(true, 2.0) - wet).abs() < 0.03 * area, "раунд {round}: мокро {} вместо {wet}", of(true, 2.0));
            assert!((of(true, 2.0) + of(false, 0.5) - area).abs() < 1e-3 * area, "раунд {round}: площадь потерялась");

            // с какой скоростью грани идут вдоль своих нормалей
            skin.soak_even(&up, 100.0, &Liquid { density: 2.0, ..Liquid::default() }, 0.0, &mut soak);
            let u: V6 = [0.0; 6].map(|_: f32| r.signed() as f32);
            let got: f32 = soak.patches.iter().flat_map(|p| &p.drag).map(|s| (0..6).map(|i| u[i] * dot6(&[0, 1, 2, 3, 4, 5].map(|k| s[i * 6 + k]), &u)).sum::<f32>()).sum();
            let mut want = 0.0;
            for face in skin.faces.iter().filter(|f| f.own > 0.0) {
                let half = (face.own * 12.0 / dot3(&face.normal, &face.normal)).sqrt();
                let (p, q) = ((face.axis + 1) % 3, (face.axis + 2) % 3);
                for (a, b) in steps().flat_map(|a| steps().map(move |b| (a, b))) {
                    let mut at = face.at;
                    at[p] += (a - 0.5) * half;
                    at[q] += (b - 0.5) * half;
                    let speed = dot3(&face.normal, &add3(&[u[0], u[1], u[2]], &cross(&[u[3], u[4], u[5]], &at)));
                    want += 2.0 * speed * speed / (FINE * FINE) as f32;
                }
            }
            assert!((got - want).abs() < 0.03 * want + 0.05, "раунд {round}: {got} вместо {want}");
        });
    }
}
