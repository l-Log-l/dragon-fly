//! Куда тело может попасть за тик.

use crate::body::{Body, FASTEST};
use crate::girth::Girth;
use crate::group::Ground;
use crate::math::fine;
use kernel::fixed::Point;
use solver::small::length;

/// Сколько тело вправе пройти за тик, блоков. Дальше ему нельзя: то место не проверено.
#[derive(Clone, Copy, Default)]
pub(crate) struct Route {
    /// Путь центра масс.
    center: f32,
    /// Путь самой быстрой точки: она и летит, и кружит.
    edge: f32,
}

impl Route {
    pub fn new(body: &Body, ground: &Ground, time: f32) -> Route {
        if body.asleep() {
            return Route::default();
        }
        let (gravity, ahead) = if body.is_free() { (ground.gravity, time) } else { (0.0, 0.0) };
        let (velocity, spin) = body.pushed(gravity, ahead);
        let (mut run, mut swing) = (length(&velocity), length(&spin));
        let haste = body.haste(&ground.media);
        if haste != [0.0; 2] {
            (run, swing) = ((run + haste[0] * ahead).min(FASTEST), (swing + haste[1] * ahead).min(FASTEST / body.reach.max(1.0)));
        }
        let center = run.max(length(&body.velocity)) * time;
        Route { center, edge: center + swing.max(length(&body.spin)) * body.reach * time }
    }

    /// Дальше этого ни одна точка тела за тик не уйдёт.
    pub fn edge(&self) -> f32 {
        self.edge
    }

    /// Тот же путь с запасом: посреди тика тело могут толкнуть.
    pub fn spared(&self, by: f32) -> Route {
        Route { center: self.center + by, edge: self.edge + by }
    }

    /// Место, которое тело может задеть. Любая его точка не дальше `edge` от нынешней коробки, а от центра масс — не дальше
    /// радиуса тела: вращение никуда тело не уносит.
    pub fn space(&self, body: &Body) -> Option<[Point; 2]> {
        let (edge, round) = (fine(self.edge), fine(self.center + body.reach));
        let [low, high] = body.space()?;
        Some([[0, 1, 2].map(|i| (low[i] - edge).max(body.at[i] - round)), [0, 1, 2].map(|i| (high[i] + edge).min(body.at[i] + round))])
    }

    /// То же место в осях самого тела.
    pub fn girth(&self, body: &Body) -> Option<Girth> {
        Girth::new(body, self.edge)
    }

    /// Подшагов, чтобы самая быстрая точка за каждый проходила не больше `stride`.
    pub fn strides(&self, stride: f32) -> f32 {
        (self.edge / stride).ceil()
    }

    /// Тратит путь: центр хочет пройти `center`, быстрая точка — `edge`. Возвращает, какую долю этого можно.
    pub fn spend(&mut self, center: f32, edge: f32, most: f32) -> f32 {
        let part = (self.edge / edge.max(1e-9)).min(self.center / center.max(1e-9)).min(most / edge.max(1e-9)).min(1.0);
        self.center -= center * part;
        self.edge -= edge * part;
        part
    }
}
