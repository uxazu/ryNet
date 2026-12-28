use std::f64::consts::TAU;
use std::fmt::Write;

const POINTS: usize = 96;

/// The outline of a figure by its state: a circle, a turning cookie, a clover, a soft hexagon, a jagged badge.
fn radius(kind: i32, angle: f64, turn: f64) -> f64 {
    let (lobes, depth, shift) = match kind {
        1 => (12.0, 0.05, turn * TAU),
        2 => (4.0, 0.16, TAU / 8.0),
        3 => (6.0, 0.07, TAU / 12.0),
        4 => (9.0, 0.09, 0.0),
        _ => (1.0, 0.0, 0.0),
    };
    1.0 - depth + depth * ((angle - shift) * lobes).cos()
}

/// One figure on its way to another, in a square of 1000. `ready` may run past 1 a little: that is the spring.
pub fn blob(from: i32, to: i32, ready: f64, turn: f64, size: f64) -> String {
    let at = |i: usize| {
        let a = (i % POINTS) as f64 * TAU / POINTS as f64;
        let (old, new) = (radius(from, a, turn), radius(to, a, turn));
        let r = (old + (new - old) * ready).clamp(0.0, 1.06) * size * 470.0;
        (500.0 + r * a.cos(), 500.0 + r * a.sin())
    };
    let mut out = String::with_capacity(POINTS * 42);
    let _ = write!(out, "M{:.1} {:.1}", at(0).0, at(0).1);
    for i in 0..POINTS {
        let (before, p, q, next) = (at(i + POINTS - 1), at(i), at(i + 1), at(i + 2));
        let pull = |x: (f64, f64), a: (f64, f64), b: (f64, f64)| (x.0 + (b.0 - a.0) / 6.0, x.1 + (b.1 - a.1) / 6.0);
        let (c, d) = (pull(p, before, q), pull(q, next, p));
        let _ = write!(out, "C{:.1} {:.1} {:.1} {:.1} {:.1} {:.1}", c.0, c.1, d.0, d.1, q.0, q.1);
    }
    out.push('Z');
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_figure_is_closed_and_stays_inside() {
        for kind in 0..5 {
            let path = blob(0, kind, 1.05, 0.3, 1.02);
            assert!(path.starts_with('M') && path.ends_with('Z'));
            assert_eq!(path.matches('C').count(), POINTS);
            let numbers = path.split(|c: char| c.is_ascii_uppercase() || c == ' ').filter_map(|x| x.parse::<f64>().ok());
            assert!(numbers.into_iter().all(|x| (0.0..=1000.0).contains(&x)));
        }
        assert_eq!(blob(1, 0, 1.0, 0.0, 1.0), blob(2, 0, 1.0, 0.7, 1.0));
        assert_ne!(blob(1, 1, 1.0, 0.0, 1.0), blob(1, 1, 1.0, 0.04, 1.0));
    }
}
