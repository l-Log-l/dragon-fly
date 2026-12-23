//! Раскол: сломали середину — половины живут отдельно. Движок находит куски, а блоки переносит игра; здесь она — `part`.

mod common;
use common::*;
use kernel::check::{in_parallel, Random};
use kernel::pieces::Piece;
use kernel::rot::Quat;
use kernel::section::{cell, CELLS};
use world::body::Kind;
use world::slots::Id;
use world::World;

/// Пустота без тяжести: движение меняют только удары.
fn void() -> World {
    let mut w = new_world();
    floor(&mut w, [0, 0], 6, AIR);
    w.set_gravity(0.0);
    w
}

/// Меняет один блок тела, как игрок.
fn set(w: &mut World, id: Id, at: [i32; 3], state: u32) {
    let place = at.map(|c| c >> 4);
    let mut states: Vec<u32> = (0..CELLS).map(|i| w.body(id).unwrap().volume().get(place).map_or(AIR, |s| s.state(i))).collect();
    states[cell((at[0] & 15) as usize, (at[1] & 15) as usize, (at[2] & 15) as usize)] = state;
    let s = section(w, &states);
    assert!(w.put_section(id, place, s, &[]));
}

/// Все блоки тела: клетка и состояние.
fn cells(w: &World, id: Id) -> Vec<([i32; 3], u32)> {
    let mut out = Vec::new();
    for entry in w.body(id).unwrap().volume().entries() {
        for i in 0..CELLS {
            if entry.section.state(i) != AIR {
                out.push(([(i & 15) as i32, (i >> 8) as i32, (i >> 4 & 15) as i32].map(|c| c), entry.section.state(i), entry.at));
            }
        }
    }
    out.into_iter().map(|(c, state, at)| ([0, 1, 2].map(|k| at[k] * 16 + c[k]), state)).collect()
}

/// Делает то, что должна сделать игра: заводит куску тело на том же месте и отдаёт ему его блоки и движение.
fn part(w: &mut World, from: Id, piece: &Piece) -> Id {
    let held: Vec<[i32; 3]> = piece
        .cells
        .iter()
        .flat_map(|(at, rows)| rows.iter().enumerate().flat_map(move |(row, bits)| (0..16).filter(move |x| bits >> x & 1 == 1).map(move |x| [at[0] * 16 + x, at[1] * 16 + (row as i32 >> 4), at[2] * 16 + (row as i32 & 15)])))
        .collect();
    let all = cells(w, from);
    let mine: Vec<_> = all.iter().filter(|(c, _)| held.contains(c)).copied().collect();
    assert_eq!(mine.len(), piece.count as usize);
    let pose = w.body(from).unwrap().pose();
    let id = body(w, &mine, pose.at, pose.rot);
    assert!(w.inherit(id, from));
    mine.iter().for_each(|(c, _)| set(w, from, *c, AIR));
    id
}

/// Скорость середины каждого блока тела, в осях мира.
fn field(w: &World, id: Id) -> Vec<([i32; 3], [f32; 3])> {
    let b = w.body(id).unwrap();
    cells(w, id).into_iter().map(|(c, _)| (c, b.velocity_at(b.frame().point(c.map(|v| ((v as i64) << 32) + (1 << 31)))))).collect()
}

#[test]
fn halves_of_a_stick_fly_on_as_they_flew() {
    in_parallel(24, |round| {
        let mut r = Random::new(round as u64 + 1);
        let mut w = void();
        let half = 1 + round as i32 % 7;
        let stick: Vec<_> = (-half..=half).map(|x| ([x, 0, 0], if x % 2 == 0 { STONE } else { WOOL })).collect();
        let one = |r: &mut Random| r.signed() as f32;
        let turn = turned([one(&mut r), one(&mut r), one(&mut r) + 0.01], 170.0 * one(&mut r));
        let id = body(&mut w, &stick, at(0.0, 60.0, 0.0), turn);
        let b = w.body_mut(id).unwrap();
        b.velocity = [one(&mut r) * 9.0, one(&mut r) * 9.0, one(&mut r) * 9.0];
        b.spin = [one(&mut r) * 6.0, one(&mut r) * 6.0, one(&mut r) * 6.0];
        run(&mut w, 3);
        assert!(w.loose().is_empty());

        set(&mut w, id, [0, 0, 0], AIR);
        run(&mut w, 1);
        let [(from, pieces)] = w.loose() else { panic!("{:?}", w.loose()) };
        assert_eq!((*from, pieces.len(), pieces[0].count), (id, 1, half as u32));
        let piece = pieces[0].clone();
        let before = field(&w, id);
        let (momentum, energy) = (w.momentum(), w.energy());
        let other = part(&mut w, id, &piece);
        // ни один блок своей скорости не сменил, а значит, целы и импульс, и энергия
        let mut after = field(&w, id);
        after.extend(field(&w, other));
        after.sort_by_key(|f| f.0);
        assert_eq!(before.len(), after.len());
        for ((a, u), (b, v)) in before.iter().zip(&after) {
            assert_eq!(a, b);
            assert!((0..3).all(|i| (u[i] - v[i]).abs() < 2e-4), "блок {a:?} летел {u:?}, а стал {v:?}");
        }
        assert!((w.energy() / energy - 1.0).abs() < 1e-4);
        assert!((0..3).all(|i| (w.momentum()[i] - momentum[i]).abs() < 0.5));
        run(&mut w, 40);
        assert!(w.loose().is_empty(), "оба куска целые");
        // вращались вокруг общего центра — разлетелись в стороны
        assert!(w.body(id).unwrap().is_free() && w.body(other).unwrap().is_free());
    });
}

#[test]
fn a_hit_breaks_the_neck_and_both_ends_live_on() {
    // две каменные половины на стеклянной шейке, в неё врезается гиря
    let mut w = void();
    let mut cells = brick([3, 3, 3], STONE);
    cells.push(([3, 1, 1], GLASS));
    cells.extend(brick([4, 3, 3], STONE).into_iter().map(|(c, s)| ([c[0] + 4, c[1], c[2]], s)));
    let ship = body(&mut w, &cells, at(0.0, 60.0, 0.0), Quat::IDENTITY);
    let shot = body(&mut w, &brick([1, 1, 1], IRON), at(3.0, 61.0, -6.0), Quat::IDENTITY);
    w.body_mut(shot).unwrap().velocity = [0.0, 0.0, 30.0];
    let mut broken = Vec::new();
    for _ in 0..20 {
        run(&mut w, 1);
        broken.extend(w.smashed().iter().map(|s| (s.body, s.block)));
        if let [(from, pieces)] = w.loose() {
            // распалась в тот же тик, когда сломалась шейка
            assert_eq!(broken, [(Some(ship), [3, 1, 1])]);
            assert_eq!((*from, pieces.len(), pieces[0].count), (ship, 1, 27), "остаётся большая половина");
            let piece = pieces[0].clone();
            let small = part(&mut w, ship, &piece);
            run(&mut w, 40);
            assert!(center(&w, shot)[2] > 6.0, "гиря прошла между ними: {:?}", center(&w, shot));
            assert!(w.body(small).unwrap().mass() == 27_000.0 && w.body(ship).unwrap().mass() == 36_000.0);
            return;
        }
    }
    panic!("шейка цела: {broken:?}");
}

#[test]
fn only_what_really_fell_off_is_told() {
    let mut w = void();
    // кольцо: одна дыра его не разрывает, две — разрывают
    let ring: Vec<_> = (0..20).flat_map(|x| (0..20).map(move |y| [x, y, 0])).filter(|c| c[0] % 19 == 0 || c[1] % 19 == 0).map(|c| (c, STONE)).collect();
    let id = body(&mut w, &ring, at(0.0, 40.0, 0.0), Quat::IDENTITY);
    run(&mut w, 1);
    set(&mut w, id, [10, 0, 0], AIR);
    run(&mut w, 1);
    assert!(w.loose().is_empty(), "разомкнутое кольцо — ещё одно целое");
    set(&mut w, id, [10, 19, 0], AIR);
    run(&mut w, 1);
    assert_eq!(w.loose().iter().map(|(b, p)| (*b, p.len(), p[0].count)).collect::<Vec<_>>(), [(id, 1, 36)]);
    // об одном и том же дважды не говорят, пока не спросят
    run(&mut w, 1);
    assert!(w.loose().is_empty());
    assert!(w.doubt(id));
    run(&mut w, 1);
    assert_eq!(w.loose().len(), 1);
    // замена блока блоком и новые блоки ничего не отрывают
    set(&mut w, id, [0, 5, 0], WOOL);
    set(&mut w, id, [0, 5, 1], WOOL);
    run(&mut w, 1);
    assert!(w.loose().is_empty());
}

#[test]
fn a_body_of_many_sections_falls_into_all_its_pieces() {
    // плита 48×48 разрезана крестом: четыре куска, в отчёте — три
    let mut w = void();
    let whole: Vec<_> = (-24..25).flat_map(|x| (-24..25).map(move |z| ([x, 0, z], WOOL))).collect();
    let id = body(&mut w, &whole, at(0.0, 60.0, 0.0), Quat::IDENTITY);
    run(&mut w, 1);
    w.remove_body(id);
    let id = w.add_body(Kind::Free, kernel::rot::Pose { at: at(0.0, 60.0, 0.0), rot: Quat::IDENTITY });
    for x in -2..2 {
        for z in -2..2 {
            let states = |cut: bool| -> Vec<u32> {
                (0..CELLS)
                    .map(|i| {
                        let c = [x * 16 + (i & 15) as i32, (i >> 8) as i32, z * 16 + (i >> 4 & 15) as i32];
                        let inside = c[1] == 0 && c[0] <= 24 && c[2] <= 24 && c[0] >= -24 && c[2] >= -24;
                        if inside && !(cut && (c[0] == 0 || c[2] == 1)) { WOOL } else { AIR }
                    })
                    .collect()
            };
            let (first, second) = (section(&w, &states(false)), section(&w, &states(true)));
            assert!(w.put_section(id, [x, 0, z], first, &[]));
            assert!(w.put_section(id, [x, 0, z], second, &[]));
        }
    }
    run(&mut w, 1);
    let [(_, pieces)] = w.loose() else { panic!("{:?}", w.loose()) };
    // клетки по z: ниже разреза 25, выше 23
    assert_eq!(pieces.iter().map(|p| p.count).collect::<Vec<_>>(), [24 * 25, 24 * 23, 24 * 23]);
}
