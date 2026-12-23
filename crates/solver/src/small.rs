//! Малые векторы и матрицы. Порядок сложений задан явно: на любой платформе и с любым набором команд выходят одни биты.

pub type V3 = [f32; 3];
pub type V6 = [f32; 6];
/// Матрица 6×6 по строкам.
pub type M6 = [f32; 36];

#[inline]
pub fn dot3(a: &V3, b: &V3) -> f32 {
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}

#[inline]
pub fn cross(a: &V3, b: &V3) -> V3 {
    [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
}

#[inline]
pub fn add3(a: &V3, b: &V3) -> V3 {
    [a[0] + b[0], a[1] + b[1], a[2] + b[2]]
}

#[inline]
pub fn sub3(a: &V3, b: &V3) -> V3 {
    [a[0] - b[0], a[1] - b[1], a[2] - b[2]]
}

#[inline]
pub fn scaled(a: &V3, by: f32) -> V3 {
    [a[0] * by, a[1] * by, a[2] * by]
}

#[inline]
pub fn length(a: &V3) -> f32 {
    dot3(a, a).sqrt()
}

#[inline]
pub fn dot6(a: &V6, b: &V6) -> f32 {
    (a[0] * b[0] + a[1] * b[1]) + (a[2] * b[2] + a[3] * b[3]) + (a[4] * b[4] + a[5] * b[5])
}

/// `to += a * by`.
#[inline]
pub fn push6(to: &mut V6, a: &V6, by: f32) {
    for i in 0..6 {
        to[i] += a[i] * by;
    }
}

/// `to += a·bᵀ`.
#[inline]
pub fn push_outer(to: &mut M6, a: &V6, b: &V6) {
    for i in 0..6 {
        for j in 0..6 {
            to[i * 6 + j] += a[i] * b[j];
        }
    }
}

/// Наименьшая доля диагонали, до которой округление может съесть ведущий элемент.
const FLOOR: f32 = 1e-6;

/// Разложение Холецкого на месте: нижний треугольник, на диагонали — обратные величины. Верхний не трогается.
#[inline]
pub fn factor(a: &mut M6) {
    for j in 0..6 {
        let whole = a[j * 6 + j];
        let mut pivot = whole;
        for k in 0..j {
            pivot -= a[j * 6 + k] * a[j * 6 + k];
        }
        // в точных числах ведущий элемент всегда больше нуля; здесь его мог съесть остаток округления
        let inverse = 1.0 / pivot.max(whole * FLOOR).max(f32::MIN_POSITIVE).sqrt();
        a[j * 6 + j] = inverse;
        for i in j + 1..6 {
            let mut v = a[i * 6 + j];
            for k in 0..j {
                v -= a[i * 6 + k] * a[j * 6 + k];
            }
            a[i * 6 + j] = v * inverse;
        }
    }
}

#[inline]
pub fn transposed(a: &M6) -> M6 {
    let mut out = [0.0; 36];
    for i in 0..6 {
        for j in 0..6 {
            out[j * 6 + i] = a[i * 6 + j];
        }
    }
    out
}

/// `(b · L⁻ᵀ)ᵀ` по `bᵀ`, на месте. Все действия — со строками целиком: процессор считает по четыре числа сразу.
#[inline]
pub fn divide(b: &mut M6, l: &M6) {
    for j in 0..6 {
        let mut row: V6 = [0.0; 6];
        row.copy_from_slice(&b[j * 6..j * 6 + 6]);
        for k in 0..j {
            let by = l[j * 6 + k];
            for i in 0..6 {
                row[i] -= b[k * 6 + i] * by;
            }
        }
        for i in 0..6 {
            b[j * 6 + i] = row[i] * l[j * 6 + j];
        }
    }
}

/// `to -= a · bᵀ`; `turned` — это `bᵀ`.
#[inline]
pub fn reduce(to: &mut M6, a: &M6, turned: &M6) {
    for i in 0..6 {
        let mut row: V6 = [0.0; 6];
        row.copy_from_slice(&to[i * 6..i * 6 + 6]);
        for k in 0..6 {
            let by = a[i * 6 + k];
            for j in 0..6 {
                row[j] -= by * turned[k * 6 + j];
            }
        }
        to[i * 6..i * 6 + 6].copy_from_slice(&row);
    }
}

/// `L · x = v` на месте.
#[inline]
pub fn forward(l: &M6, v: &mut V6) {
    for i in 0..6 {
        let mut x = v[i];
        for k in 0..i {
            x -= l[i * 6 + k] * v[k];
        }
        v[i] = x * l[i * 6 + i];
    }
}

/// `Lᵀ · x = v` на месте.
#[inline]
pub fn backward(l: &M6, v: &mut V6) {
    for i in (0..6).rev() {
        let mut x = v[i];
        for k in i + 1..6 {
            x -= l[k * 6 + i] * v[k];
        }
        v[i] = x * l[i * 6 + i];
    }
}

/// `v -= b · x`.
#[inline]
pub fn subtract(v: &mut V6, b: &M6, x: &V6) {
    for i in 0..6 {
        let mut sum = 0.0;
        for k in 0..6 {
            sum += b[i * 6 + k] * x[k];
        }
        v[i] -= sum;
    }
}

/// `v -= bᵀ · x`.
#[inline]
pub fn subtract_transposed(v: &mut V6, b: &M6, x: &V6) {
    for k in 0..6 {
        for i in 0..6 {
            v[i] -= b[k * 6 + i] * x[k];
        }
    }
}
