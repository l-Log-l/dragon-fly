//! Законы раздачи: кому из двигателей сколько тянуть.

use solver::deal::{deal, Hand};
use solver::small::{push6, V6};

struct Random(u64);

impl Random {
    fn unit(&mut self) -> f32 {
        self.0 = self.0.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = self.0;
        z = (z ^ z >> 30).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ z >> 27).wrapping_mul(0x94D0_49BB_1331_11EB);
        ((z ^ z >> 31) >> 40) as f32 / (1u64 << 24) as f32
    }

    fn between(&mut self, low: f32, high: f32) -> f32 {
        low + (high - low) * self.unit()
    }
}

/// Двигатель в точке `(x, z)`, который тянет вверх: в направлениях «вверх, наклон вокруг x, наклон вокруг z».
fn lift(x: f32, z: f32, high: f32) -> Hand {
    Hand::new([1.0, -z, x, 0.0, 0.0, 0.0], high, 0.0, high)
}

fn given(hands: &[Hand]) -> V6 {
    let mut sum = [0.0; 6];
    hands.iter().for_each(|hand| push6(&mut sum, &hand.line, hand.push));
    sum
}

fn price(hands: &[Hand]) -> f64 {
    hands.iter().map(|hand| (hand.push as f64).powi(2) / hand.heft as f64).sum()
}

fn far(a: &V6, b: &V6) -> f32 {
    (0..6).map(|k| (a[k] - b[k]).abs()).fold(0.0, f32::max)
}

const EVEN: V6 = [1.0; 6];

/// Кто тянет в одну сторону, тянет одинаковой долей сил, а встречный молчит.
#[test]
fn everyone_pulls_an_equal_share() {
    let mut hands = [5.0, 0.5, 1.5, 3.0].map(|high| Hand::new([2.0, 0.0, 0.0, 0.0, 0.0, 0.0], high / 2.0, 0.0, high));
    hands[3].line[0] = -2.0;
    let sum = deal(&mut hands, &[7.0, 0.0, 0.0, 0.0, 0.0, 0.0], &EVEN);
    assert!((sum[0] - 7.0).abs() < 1e-4, "{sum:?}");
    for hand in &hands[..3] {
        assert!((hand.push / hand.high - 0.5).abs() < 1e-5, "{hands:?}");
    }
    assert_eq!(hands[3].push, 0.0);
}

/// Что по силам, то и выйдет — и дешевле, чем любой другой способ дать то же самое. Пределы целы всегда.
#[test]
fn what_can_be_given_is_given_the_cheapest_way() {
    let mut random = Random(7);
    let mut worst = 0.0f32;
    for case in 0..4000 {
        let count = 1 + case % 24;
        let mut hands: Vec<Hand> = (0..count)
            .map(|_| {
                let size = 10f32.powf(random.between(-3.0, 3.0));
                let (a, b) = (random.between(-1.0, 1.0) * size, random.between(0.0, 1.0) * size);
                let mut line = [0.0; 6].map(|_: f32| random.between(-1.0, 1.0));
                // бывает и так, что все смотрят в одну сторону
                if case % 3 == 0 {
                    (1..6).for_each(|k| line[k] = if case % 2 == 0 { 0.0 } else { line[0] * k as f32 });
                }
                let mut hand = Hand::new(line, size, a.min(b), a.max(b));
                hand.push = random.between(hand.low, hand.high);
                hand
            })
            .collect();
        // каждый десятый — на пределе, как бывает у корабля на полном ходу
        for hand in hands.iter_mut().step_by(10) {
            hand.push = hand.high;
        }
        let (need, before) = (given(&hands), price(&hands));
        let size = need.iter().fold(0.0f32, |most, c| most.max(c.abs())).max(hands.iter().map(|h| h.push.abs()).fold(0.0, f32::max) * 1e-2);
        let sum = deal(&mut hands, &need, &EVEN);
        worst = worst.max(far(&sum, &need) / size);
        assert!(far(&sum, &need) <= 2e-5 * size, "{case}: {sum:?} вместо {need:?}, двигателей {count}");
        assert!(price(&hands) <= before * 1.0001 + 1e-9, "{case}: вышло {} против {before}", price(&hands));
        assert!(hands.iter().all(|hand| hand.low <= hand.push && hand.push <= hand.high));
    }
    println!("худшая ошибка {worst:.1e}");
}

/// Не хватает на всё — палуба остаётся ровной, а подъём отдаёт сколько может. Груз на краю этому не мешает.
#[test]
fn the_important_comes_first() {
    let corners = || [lift(-3.0, -3.0, 12.0), lift(3.0, -3.0, 12.0), lift(-3.0, 3.0, 12.0), lift(3.0, 3.0, 12.0)];
    let need = [61.0, -20.0, 20.0, 0.0, 0.0, 0.0];
    let mut hands = corners();
    let sum = deal(&mut hands, &need, &[1.0, 64.0, 64.0, 1.0, 1.0, 1.0]);
    // два угла держат груз на краю, тяжёлый угол работает на полную
    assert!((sum[1] + 20.0).abs() < 0.02 && (sum[2] - 20.0).abs() < 0.02, "{sum:?}");
    let best = 48.0 - 20.0 / 3.0;
    assert!((sum[0] - best).abs() < 0.05, "поднимают {}, а могли бы {best}", sum[0]);
    // без важности вышла бы середина: и криво, и низко
    let mut hands = corners();
    let sum = deal(&mut hands, &need, &EVEN);
    assert!((sum[1] + 20.0).abs() > 1.0, "{sum:?}");
}

/// Предел любого по отдельности не мешает остальным: слабый упёрся, а сильный добирает, хоть он и в тысячу раз ленивее.
#[test]
fn the_strong_help_the_weak() {
    let hand = |heft, high| Hand::new([1.0, 0.0, 0.0, 0.0, 0.0, 0.0], heft, 0.0, high);
    let mut hands = [hand(1.0, 1.0), hand(1e-3, 100.0)];
    let sum = deal(&mut hands, &[10.0, 0.0, 0.0, 0.0, 0.0, 0.0], &EVEN);
    assert!((sum[0] - 10.0).abs() < 1e-4 && hands[0].push == 1.0, "{hands:?}");
    // кто не умеет тянуть слабее чем вполсилы, того гасит встречный
    let line = hands[0].line;
    let mut hands = [Hand::new(line, 1.0, 5.0, 10.0), Hand::new(line, 1.0, -8.0, 0.0)];
    let sum = deal(&mut hands, &[0.0; 6], &EVEN);
    assert!(sum[0].abs() < 1e-5 && (hands[1].push + 5.0).abs() < 1e-5, "{hands:?}");
}

/// Одинаковые и упираются разом: и на половине сил, и ровно на всех, и когда просят больше.
#[test]
fn equals_stop_together() {
    for count in [2, 4, 8, 64] {
        for part in [0.5, 1.0, 1.5] {
            let mut hands = vec![Hand::new([3.0, 1.0, 0.0, 0.0, 0.0, 0.0], 7.0, 0.0, 7.0); count];
            let most = 7.0 * count as f32;
            let sum = deal(&mut hands, &[3.0 * part * most, part * most, 0.0, 0.0, 0.0, 0.0], &EVEN);
            let want = part.min(1.0);
            assert!((sum[0] / (3.0 * most) - want).abs() < 1e-5, "{count} на {part}: {sum:?}");
            assert!(hands.iter().all(|hand| (hand.push / 7.0 - want).abs() < 1e-5 && hand.push == hands[0].push), "{count} на {part}: {hands:?}");
        }
    }
}

/// Просят больше, чем есть, — тянут все, кто может помочь, и числа остаются числами.
#[test]
fn asked_for_the_moon_all_do_their_best() {
    let mut random = Random(3);
    for case in 0..500 {
        let mut hands: Vec<Hand> = (0..1 + case % 9)
            .map(|_| Hand::new([0.0; 6].map(|_: f32| random.between(-1.0, 1.0)), random.between(0.1, 9.0), 0.0, random.between(0.1, 9.0)))
            .collect();
        let way = [0.0; 6].map(|_: f32| random.between(-1.0, 1.0));
        let along = |line: &V6| (0..6).map(|k| line[k] * way[k]).sum::<f32>();
        let sum = deal(&mut hands, &way.map(|c| c * 1e6), &EVEN);
        assert!(sum.iter().all(|c| c.is_finite()));
        for hand in &hands {
            let want = if along(&hand.line) > 0.0 { hand.high } else { hand.low };
            assert!(along(&hand.line).abs() < 1e-3 || (hand.push - want).abs() < 1e-3 * hand.high, "{case}: {hand:?}");
        }
    }
    assert_eq!(deal(&mut [], &[1.0; 6], &EVEN), [0.0; 6]);
}
