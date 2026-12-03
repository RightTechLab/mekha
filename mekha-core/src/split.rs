//! Splitting one amount into parts that add up to it exactly.

use std::num::NonZeroU32;

use crate::money::Satang;
use crate::pricing::CartLine;

/// Splits `total` in proportion to `weights` by the largest-remainder method. The parts always
/// sum to `total`. Leftover satang go to the largest remainders, and on a tie to the earlier part.
/// All-zero weights split evenly.
pub fn allocate(total: Satang, weights: &[u64]) -> Vec<Satang> {
    if weights.is_empty() {
        return vec![];
    }
    let even;
    let weights = if weights.iter().all(|&w| w == 0) {
        even = vec![1; weights.len()];
        &even[..]
    } else {
        weights
    };
    let sum: i128 = weights.iter().map(|&w| w as i128).sum();
    let t = total.0 as i128;
    let mut parts: Vec<i64> = weights.iter().map(|&w| (t * w as i128 / sum) as i64).collect();
    let mut order: Vec<usize> = (0..weights.len()).collect();
    order.sort_by_key(|&i| std::cmp::Reverse(t * weights[i] as i128 % sum));
    let leftover = total.0 - parts.iter().sum::<i64>();
    for &i in order.iter().take(leftover as usize) {
        parts[i] += 1;
    }
    parts.into_iter().map(Satang).collect()
}

/// Splits a bill evenly between `people`. Earlier people pay the leftover satang (design T08).
pub fn equal(total: Satang, people: NonZeroU32) -> Vec<Satang> {
    allocate(total, &vec![1; people.get() as usize])
}

/// What each single unit of the cart costs once discount, service charge and VAT are spread over
/// the bill in proportion to price. Units come in line order, `quantity` units per line.
pub fn by_units(total: Satang, lines: &[CartLine]) -> Vec<Satang> {
    let weights: Vec<u64> = lines
        .iter()
        .flat_map(|l| std::iter::repeat_n(l.unit_total().0.max(0) as u64, l.quantity as usize))
        .collect();
    allocate(total, &weights)
}

#[cfg(test)]
mod tests {
    use super::*;
    use proptest::prelude::*;

    #[test]
    fn design_t08_four_people() {
        let parts = equal(Satang(38_850), NonZeroU32::new(4).unwrap());
        assert_eq!(parts, [Satang(9_713), Satang(9_713), Satang(9_712), Satang(9_712)]);
    }

    #[test]
    fn units_follow_price() {
        let lines = [
            CartLine { unit_price: Satang(10_000), quantity: 1, option_deltas: vec![] },
            CartLine { unit_price: Satang(5_000), quantity: 2, option_deltas: vec![] },
        ];
        assert_eq!(by_units(Satang(18_000), &lines), [Satang(9_000), Satang(4_500), Satang(4_500)]);
    }

    proptest! {
        #[test]
        fn parts_sum_to_total(total in 0i64..10_000_000, weights in prop::collection::vec(0u64..100_000, 1..20)) {
            let parts = allocate(Satang(total), &weights);
            prop_assert_eq!(parts.iter().map(|p| p.0).sum::<i64>(), total);
            let sum: u64 = weights.iter().sum();
            if sum > 0 {
                for (p, w) in parts.iter().zip(&weights) {
                    let exact = total as f64 * *w as f64 / sum as f64;
                    prop_assert!((p.0 as f64 - exact).abs() < 1.0, "part {} vs exact {}", p.0, exact);
                }
            }
        }

        #[test]
        fn equal_parts_differ_by_at_most_one_and_never_rise(total in 0i64..10_000_000, n in 1u32..30) {
            let parts = equal(Satang(total), NonZeroU32::new(n).unwrap());
            prop_assert!(parts.windows(2).all(|w| w[0] >= w[1] && w[0].0 - w[1].0 <= 1));
        }
    }
}
