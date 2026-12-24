//! Масса секции: одинаковые блоки складываются разом.
//!
//! Вклад клетки — суммы её блока, сдвинутые на место клетки. Складывать 4096 таких вкладов по одному незачем: у блоков
//! одного вида отличаются только места, поэтому довольно знать, сколько их и где они все вместе.

use crate::fixed::UNIT_BITS;
use crate::packed::CELLS;
use crate::sums::Sums;

//@ ghost { from native.List use get_elem? };
//@ ghost { from native.List use get_or };

/// Места блоков одного вида, в единицах формы от угла секции.
#[derive(Clone, Copy)]
struct Places {
    count: i64,
    /// Σx, Σy, Σz.
    first: [i64; 3],
    /// Σx², Σy², Σz², затем Σyz, Σzx, Σxy.
    second: [i64; 6],
}

/// Суммы секции от её угла. `entries` — вид блока в каждой клетке, `kinds` — суммы каждого вида от угла клетки.
pub fn weigh(entries: &[u32; CELLS], kinds: &[Sums]) -> Sums
//@     requires entries { (k : ℕ) → k < 4096 → get_or entries.now k 0 < length kinds.now }
//@     requires kinds { length kinds.now ≤ 2 ^ 16 × ((k : ℕ) (kind : _) → get_elem? kinds.now k ≡ Some kind → specs.IsBlock kind) }
//@     ensures { result ≡ specs.weighed kinds.now entries.now 4096 }
{
    let mut places = vec![Places { count: 0, first: [0; 3], second: [0; 6] }; kinds.len()];
    let mut i = 0;
    while i < CELLS {
        let kind = entries[i] as usize;
        places[kind] = joined(places[kind], corner(i));
        i += 1;
    }
    let mut total = Sums { mass: 0, first: [0; 3], second: [0; 6] };
    let mut k = 0;
    while k < kinds.len() {
        total.add(&repeated(&kinds[k], &places[k]));
        k += 1;
    }
    total
}

/// Угол клетки.
#[inline]
pub fn corner(i: usize) -> [i64; 3]
//@     requires { i < 4096 }
//@     ensures { result ≡ specs.corner i }
{
    [((i % 16) as i64) << UNIT_BITS, ((i / 256) as i64) << UNIT_BITS, ((i / 16 % 16) as i64) << UNIT_BITS]
}

/// Ещё один блок — на месте `at`.
#[inline]
fn joined(places: Places, at: [i64; 3]) -> Places
//@     requires { specs.InReach (2 ^ 12) places.count places.first places.second × places.count <ℤ pos (2 ^ 12) × specs.AllAmong (2 ^ 12) at }
//@     ensures count { result.count ≡ places.count +ℤ pos 1 }
//@     ensures first { result.first ≡ specs.plus places.first at }
//@     ensures second { result.second ≡ specs.plus places.second (specs.products at) }
{
    let ([x, y, z], [sx, sy, sz], [xx, yy, zz, yz, zx, xy]) = (at, places.first, places.second);
    Places {
        count: places.count + 1,
        first: [sx + x, sy + y, sz + z],
        second: [xx + x * x, yy + y * y, zz + z * z, yz + y * z, zx + z * x, xy + x * y],
    }
}

/// Блок `kind`, поставленный на каждое из мест.
fn repeated(kind: &Sums, places: &Places) -> Sums
//@     requires kind { specs.InReach (2 ^ 10) kind.now.mass kind.now.first kind.now.second × kind.now.mass ≤ℤ pos (2 ^ 33) }
//@     requires places { specs.InReach (2 ^ 12) places.now.count places.now.first places.now.second × places.now.count ≤ℤ pos (2 ^ 12) }
//@     ensures mass { result.mass ≡ places.now.count *ℤ kind.now.mass }
//@     ensures first { result.first ≡ specs.first_everywhere places.now.count kind.now.mass kind.now.first places.now.first }
//@     ensures second { result.second ≡ specs.second_everywhere places.now.count kind.now.mass kind.now.first kind.now.second places.now.first places.now.second }
{
    let (n, m) = (places.count as i128, kind.mass as i128);
    let ([x, y, z], [xx, yy, zz, yz, zx, xy]) = (kind.first, kind.second);
    let ([sx, sy, sz], [sxx, syy, szz, syz, szx, sxy]) = (places.first, places.second);
    Sums {
        mass: places.count * kind.mass,
        first: [moment(n, m, x, sx), moment(n, m, y, sy), moment(n, m, z, sz)],
        second: [
            product(n, m, x, x, xx, sx, sx, sxx),
            product(n, m, y, y, yy, sy, sy, syy),
            product(n, m, z, z, zz, sz, sz, szz),
            product(n, m, y, z, yz, sy, sz, syz),
            product(n, m, z, x, zx, sz, sx, szx),
            product(n, m, x, y, xy, sx, sy, sxy),
        ],
    }
}

/// Σ m·(b + db) по местам `db`.
#[inline]
fn moment(n: i128, m: i128, b: i128, sb: i64) -> i128
//@     requires { specs.Among (2 ^ 12) n × specs.Among (2 ^ 33) m × specs.Among (2 ^ 43) b × specs.Among (2 ^ 24) sb }
//@     ensures { result ≡ specs.moment_everywhere n m b sb }
{
    n * b + m * sb as i128
}

/// Σ m·(b + db)·(c + dc) по местам.
#[inline]
fn product(n: i128, m: i128, b: i128, c: i128, bc: i128, sb: i64, sc: i64, sbc: i64) -> i128
//@     requires { specs.Among (2 ^ 12) n × specs.Among (2 ^ 33) m × specs.Among (2 ^ 43) b × specs.Among (2 ^ 43) c × specs.Among (2 ^ 53) bc × specs.Among (2 ^ 24) sb × specs.Among (2 ^ 24) sc × specs.Among (2 ^ 36) sbc }
//@     ensures { result ≡ specs.product_everywhere n m b c bc sb sc sbc }
{
    n * bc + sb as i128 * c + sc as i128 * b + m * sbc as i128
}
