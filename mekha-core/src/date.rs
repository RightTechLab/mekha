//! Dates on the shop's calendar. The shop is in Bangkok (UTC+7, no daylight saving), and SQLite
//! keeps UTC text `YYYY-MM-DD HH:MM:SS`, so a day is `date(created_at, '+7 hours')`.

use std::fmt;

const BANGKOK_OFFSET: i64 = 7 * 3600;

/// A Bangkok calendar day, as days since 1970-01-01.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct Day(pub i64);

impl Day {
    pub fn from_unix(seconds: i64) -> Day {
        Day((seconds + BANGKOK_OFFSET).div_euclid(86_400))
    }

    /// `YYYY-MM-DD`.
    pub fn parse(text: &str) -> Option<Day> {
        let mut parts = text.splitn(3, '-').map(|p| p.parse::<i64>().ok());
        let (y, m, d) = (parts.next()??, parts.next()??, parts.next()??);
        if !(1..=12).contains(&m) || !(1..=31).contains(&d) {
            return None;
        }
        let day = Day(days_from_civil(y, m, d));
        (day.to_string() == text).then_some(day)
    }

    pub fn minus(self, days: i64) -> Day {
        Day(self.0 - days)
    }
}

impl fmt::Display for Day {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        let (y, m, d) = civil_from_days(self.0);
        write!(f, "{y:04}-{m:02}-{d:02}")
    }
}

/// Both ends included.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct DateRange {
    pub from: Day,
    pub to: Day,
}

impl DateRange {
    /// Two `YYYY-MM-DD` days, in order.
    pub fn parse(from: &str, to: &str) -> Option<DateRange> {
        let (from, to) = (Day::parse(from)?, Day::parse(to)?);
        (from <= to).then_some(DateRange { from, to })
    }

    /// `days` days ending today: `last_days(1, today)` is today alone, `last_days(7, today)` is a week.
    pub fn last_days(days: u32, today: Day) -> DateRange {
        DateRange { from: today.minus(days.max(1) as i64 - 1), to: today }
    }
}

/// A SQLite UTC timestamp as Bangkok `(YYYY-MM-DD, HH:MM:SS)`. `None` if it is not that format.
pub fn bangkok(created_at: &str) -> Option<(String, String)> {
    let (date, time) = created_at.split_once([' ', 'T'])?;
    let day = Day::parse(date)?;
    let mut hms = time.get(..8)?.split(':').map(|p| p.parse::<i64>().ok());
    let (h, m, s) = (hms.next()??, hms.next()??, hms.next()??);
    let seconds = day.0 * 86_400 + h * 3600 + m * 60 + s + BANGKOK_OFFSET;
    let local = Day(seconds.div_euclid(86_400));
    let rest = seconds.rem_euclid(86_400);
    Some((local.to_string(), format!("{:02}:{:02}:{:02}", rest / 3600, rest % 3600 / 60, rest % 60)))
}

// Howard Hinnant's civil calendar algorithms (proleptic Gregorian).
fn days_from_civil(y: i64, m: i64, d: i64) -> i64 {
    let y = if m <= 2 { y - 1 } else { y };
    let era = y.div_euclid(400);
    let yoe = y - era * 400;
    let doy = (153 * (if m > 2 { m - 3 } else { m + 9 }) + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

fn civil_from_days(z: i64) -> (i64, i64, i64) {
    let z = z + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z - era * 146_097;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    (if m <= 2 { yoe + era * 400 + 1 } else { yoe + era * 400 }, m, d)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bangkok_days_start_at_17_utc() {
        // 2026-12-02 16:59:59 UTC is still the 2nd in Bangkok; one second later it is the 3rd.
        assert_eq!(Day::from_unix(1_796_230_799).to_string(), "2026-12-02");
        assert_eq!(Day::from_unix(1_796_230_800).to_string(), "2026-12-03");
        assert_eq!(bangkok("2026-12-02 17:00:00"), Some(("2026-12-03".into(), "00:00:00".into())));
        assert_eq!(bangkok("2026-02-28 20:15:09"), Some(("2026-03-01".into(), "03:15:09".into())));
    }

    #[test]
    fn a_week_is_seven_days() {
        let today = Day::parse("2026-11-29").unwrap();
        let week = DateRange::last_days(7, today);
        assert_eq!((week.from.to_string(), week.to.to_string()), ("2026-11-23".into(), "2026-11-29".into()));
        assert_eq!(DateRange::last_days(1, today).from, today);
    }

    #[test]
    fn parses_only_real_dates() {
        assert_eq!(Day::parse("2028-02-29").map(|d| d.to_string()), Some("2028-02-29".into()));
        for bad in ["2026-02-30", "2026-13-01", "26-1-1", "2026-01-01x", ""] {
            assert!(Day::parse(bad).is_none(), "{bad}");
        }
    }
}
