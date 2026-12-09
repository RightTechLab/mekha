use std::fmt;
use std::iter::Sum;
use std::ops::{Add, Sub};

/// An amount of Thai baht in satang (1 baht = 100 satang). Never negative inside the core.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct Satang(pub i64);

impl Satang {
    pub const ZERO: Satang = Satang(0);

    /// Parses a baht amount stored as a float (the legacy `REAL` columns). Rounds half away from zero.
    pub fn from_baht(baht: f64) -> Satang {
        Satang((baht * 100.0).round() as i64)
    }

    /// `self × rate`, rounded half up to the satang.
    pub fn times(self, rate: Rate) -> Satang {
        Satang(div_round_half_up(self.0 as i128 * rate.0 as i128, Rate::ONE as i128))
    }

    /// The share of `self` that is the base before a tax of `rate` was added on top:
    /// `self / (1 + rate)`, rounded half up.
    pub fn net_of(self, rate: Rate) -> Satang {
        Satang(div_round_half_up(
            self.0 as i128 * Rate::ONE as i128,
            Rate::ONE as i128 + rate.0 as i128,
        ))
    }

    pub fn saturating_sub(self, other: Satang) -> Satang {
        Satang((self.0 - other.0).max(0))
    }
}

/// A percentage in basis points: 7% is `Rate(700)`, 12.5% is `Rate(1250)`.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct Rate(pub u32);

impl Rate {
    pub const ZERO: Rate = Rate(0);
    const ONE: u32 = 10_000;

    /// Parses a percentage as the settings table stores it ("7", "12.5").
    pub fn from_percent(percent: f64) -> Rate {
        Rate((percent * 100.0).round().max(0.0) as u32)
    }
}

/// `n / d` for `n >= 0`, `d > 0`, with exact halves rounded up.
pub(crate) fn div_round_half_up(n: i128, d: i128) -> i64 {
    debug_assert!(n >= 0 && d > 0);
    ((2 * n + d) / (2 * d)) as i64
}

impl Add for Satang {
    type Output = Satang;
    fn add(self, rhs: Satang) -> Satang {
        Satang(self.0 + rhs.0)
    }
}

impl Sub for Satang {
    type Output = Satang;
    fn sub(self, rhs: Satang) -> Satang {
        Satang(self.0 - rhs.0)
    }
}

impl Sum for Satang {
    fn sum<I: Iterator<Item = Satang>>(iter: I) -> Satang {
        iter.fold(Satang::ZERO, Add::add)
    }
}

impl fmt::Display for Satang {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        let sign = if self.0 < 0 { "-" } else { "" };
        let abs = self.0.unsigned_abs();
        write!(f, "{sign}฿{}.{:02}", abs / 100, abs % 100)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn halves_round_up() {
        assert_eq!(Satang(5).times(Rate(1000)), Satang(1));
        assert_eq!(Satang(4).times(Rate(1000)), Satang(0));
    }

    #[test]
    fn vat_included_matches_design_t07() {
        let gross = Satang(38_850);
        assert_eq!(gross - gross.net_of(Rate(700)), Satang(2_542));
    }

    #[test]
    fn parses_legacy_values() {
        assert_eq!(Satang::from_baht(69.5), Satang(6_950));
        assert_eq!(Satang::from_baht(0.1 + 0.2), Satang(30));
        assert_eq!(Rate::from_percent(12.5), Rate(1_250));
        assert_eq!(Satang(38_850).to_string(), "฿388.50");
        assert_eq!(Satang(-150).to_string(), "-฿1.50");
        assert_eq!(Satang(-50).to_string(), "-฿0.50");
    }
}
