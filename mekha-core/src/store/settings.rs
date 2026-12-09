use rusqlite::{OptionalExtension, params};

use super::{Result, Store, StoreError};
use crate::money::Rate;
use crate::pricing::{PricingSettings, Vat};

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Theme {
    #[default]
    Dark,
    Light,
    System,
}

impl Theme {
    pub fn as_str(&self) -> &'static str {
        match self {
            Theme::Dark => "dark",
            Theme::Light => "light",
            Theme::System => "system",
        }
    }

    pub fn parse(v: Option<&str>) -> Self {
        match v {
            Some("light") => Theme::Light,
            Some("system") => Theme::System,
            Some("dark") => Theme::Dark,
            _ => Theme::Dark,
        }
    }
}

/// The shop's settings, typed. They live as text in the `settings` key/value table.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Settings {
    pub shop_name: String,
    pub pricing: PricingSettings,
    pub tables_enabled: bool,
    pub pin_enabled: bool,
    pub last_backup_at: Option<String>,
    /// Printed on receipts when set.
    pub tax_id: Option<String>,
    /// As `PromptPayId::parse` accepts it. Not secret: it is in every QR code the shop shows.
    pub promptpay_id: Option<String>,
    /// `name@domain`. Not secret either.
    pub lightning_address: Option<String>,
    pub theme: Theme,
}

impl Store {
    pub fn settings(&self) -> Result<Settings> {
        let vat = rate(self.setting("vat_rate")?.as_deref().unwrap_or("7"), "vat_rate")?;
        Ok(Settings {
            shop_name: self.setting("shop_name")?.unwrap_or_else(|| "Mekha".into()),
            pricing: PricingSettings {
                service_charge: rate(self.setting("service_charge_rate")?.as_deref().unwrap_or("0"), "service_charge_rate")?,
                vat: match self.setting("vat_mode")?.as_deref() {
                    Some("excluded") => Vat::Excluded(vat),
                    _ => Vat::Included(vat),
                },
            },
            tables_enabled: self.setting("tables_enabled")?.as_deref() == Some("1"),
            pin_enabled: self.setting("pin_enabled")?.as_deref() == Some("1"),
            last_backup_at: self.setting("last_backup_at")?,
            tax_id: self.setting("tax_id")?,
            promptpay_id: self.setting("promptpay_id")?,
            lightning_address: self.setting("ln_address")?,
            theme: self.theme()?,
        })
    }

    pub fn theme(&self) -> Result<Theme> {
        Ok(Theme::parse(self.setting("color_scheme")?.as_deref()))
    }

    pub fn set_theme(&self, theme: Theme) -> Result<()> {
        self.set_setting("color_scheme", theme.as_str())
    }

    pub fn save_settings(&self, s: &Settings) -> Result<()> {
        save_settings_in(&self.conn, s)
    }

    /// The next number printed under a QR code. Counts up across restarts.
    pub fn next_serial(&self) -> Result<i64> {
        next_serial_in(&self.conn)
    }

    fn setting(&self, key: &str) -> Result<Option<String>> {
        Ok(self
            .conn
            .query_row("SELECT value FROM settings WHERE key = ?1", [key], |r| r.get(0))
            .optional()?)
    }

    fn set_setting(&self, key: &str, value: &str) -> Result<()> {
        set_setting_in(&self.conn, key, value)
    }
}

pub(crate) fn save_settings_in(conn: &rusqlite::Connection, s: &Settings) -> Result<()> {
    let (mode, vat) = match s.pricing.vat {
        Vat::Included(r) => ("included", r),
        Vat::Excluded(r) => ("excluded", r),
    };
    set_setting_in(conn, "shop_name", s.shop_name.trim())?;
    set_setting_in(conn, "vat_rate", &percent(vat))?;
    set_setting_in(conn, "vat_mode", mode)?;
    set_setting_in(conn, "service_charge_rate", &percent(s.pricing.service_charge))?;
    set_setting_in(conn, "tables_enabled", if s.tables_enabled { "1" } else { "0" })?;
    set_setting_in(conn, "pin_enabled", if s.pin_enabled { "1" } else { "0" })?;
    set_setting_in(conn, "color_scheme", s.theme.as_str())?;
    if let Some(at) = &s.last_backup_at {
        set_setting_in(conn, "last_backup_at", at)?;
    }
    for (key, value) in [("tax_id", &s.tax_id), ("promptpay_id", &s.promptpay_id), ("ln_address", &s.lightning_address)] {
        match value.as_deref().map(str::trim).filter(|v| !v.is_empty()) {
            Some(v) => set_setting_in(conn, key, v)?,
            None => {
                conn.execute("DELETE FROM settings WHERE key = ?1", [key])?;
            }
        }
    }
    Ok(())
}

pub(crate) fn next_serial_in(conn: &rusqlite::Connection) -> Result<i64> {
    let cur: Option<String> = conn
        .query_row("SELECT value FROM settings WHERE key = 'qr_serial_counter'", [], |r| r.get(0))
        .optional()?;
    let next = cur.and_then(|v| v.parse::<i64>().ok()).unwrap_or(0) + 1;
    set_setting_in(conn, "qr_serial_counter", &next.to_string())?;
    Ok(next)
}

fn set_setting_in(conn: &rusqlite::Connection, key: &str, value: &str) -> Result<()> {
    conn.execute("INSERT OR REPLACE INTO settings (key, value) VALUES (?1, ?2)", params![key, value])?;
    Ok(())
}

fn rate(text: &str, key: &str) -> Result<Rate> {
    text.trim()
        .parse::<f64>()
        .ok()
        .filter(|p| p.is_finite() && *p >= 0.0)
        .map(Rate::from_percent)
        .ok_or_else(|| StoreError::Invalid(format!("settings.{key} is {text:?}, not a percentage")))
}

fn percent(rate: Rate) -> String {
    let (whole, frac) = (rate.0 / 100, rate.0 % 100);
    if frac == 0 { whole.to_string() } else { format!("{whole}.{frac:02}").trim_end_matches('0').to_string() }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fresh_store_has_the_old_defaults() {
        let store = Store::open_in_memory().unwrap();
        let s = store.settings().unwrap();
        assert_eq!(s.shop_name, "Mekha");
        assert_eq!(s.pricing, PricingSettings { service_charge: Rate(0), vat: Vat::Included(Rate(700)) });
        assert_eq!(s.theme, Theme::Dark);
        assert_eq!(store.theme().unwrap(), Theme::Dark);
    }

    #[test]
    fn settings_round_trip() {
        let store = Store::open_in_memory().unwrap();
        let s = Settings {
            shop_name: "บ้านเมฆ".into(),
            pricing: PricingSettings { service_charge: Rate(750), vat: Vat::Excluded(Rate(1000)) },
            tables_enabled: true,
            pin_enabled: false,
            last_backup_at: Some("2026-12-03T05:00:00Z".into()),
            tax_id: Some("0105561234567".into()),
            promptpay_id: Some("0812345678".into()),
            lightning_address: Some("kritta@walletofsatoshi.com".into()),
            theme: Theme::Light,
        };
        store.save_settings(&s).unwrap();
        assert_eq!(store.settings().unwrap(), s);
        assert_eq!(store.setting("service_charge_rate").unwrap().as_deref(), Some("7.5"));
        assert_eq!(store.setting("color_scheme").unwrap().as_deref(), Some("light"));

        store.set_theme(Theme::System).unwrap();
        assert_eq!(store.theme().unwrap(), Theme::System);
        assert_eq!(store.settings().unwrap().theme, Theme::System);
        assert_eq!(store.setting("color_scheme").unwrap().as_deref(), Some("system"));
    }

    #[test]
    fn serial_counts_up() {
        let store = Store::open_in_memory().unwrap();
        assert_eq!((store.next_serial().unwrap(), store.next_serial().unwrap()), (1, 2));
    }
}
