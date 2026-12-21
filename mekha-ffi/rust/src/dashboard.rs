//! The overview screen (design T12). Every card follows the period and the method filter.

use mekha_core::date::{DateRange, Day};
use mekha_core::model::PaymentMethod;

use crate::history::{MethodShare, Period, range, today};
use crate::{MekhaError, Shop};

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct Bar {
    /// `YYYY-MM-DD` for a day, `HH` for an hour.
    pub key: String,
    pub satang: i64,
    /// Today's bar, or this hour's.
    pub current: bool,
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct BestSeller {
    pub name: String,
    pub quantity: u32,
    pub revenue_satang: i64,
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct Totals {
    pub net_satang: i64,
    pub bill_count: u32,
    /// Net per bill, rounded down. Zero without bills.
    pub average_satang: i64,
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct Dashboard {
    /// Bangkok `YYYY-MM-DD`, both ends included.
    pub from: String,
    pub to: String,
    pub now: Totals,
    /// The same number of days just before. `None` for today alone, since a day still under way
    /// against a whole day says nothing.
    pub before: Option<Totals>,
    pub by_method: Vec<MethodShare>,
    /// One bar per hour for a single day, else one per day, quiet ones included.
    pub hourly: bool,
    pub bars: Vec<Bar>,
    pub top: Vec<BestSeller>,
}

fn methods(names: &[String]) -> Result<Vec<PaymentMethod>, MekhaError> {
    names.iter().map(|n| PaymentMethod::parse(n).ok_or_else(|| MekhaError::Invalid { reason: format!("ไม่รู้จักวิธีชำระ {n}") })).collect()
}

fn hour_now() -> u8 {
    let secs = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs() as i64).unwrap_or(0);
    ((secs + 7 * 3600).rem_euclid(86_400) / 3600) as u8
}

impl Shop {
    pub(crate) fn dashboard_on(&self, period: Period, method_names: Vec<String>, cashier: Option<String>, today: Day, hour: u8) -> Result<Dashboard, MekhaError> {
        let ms = mekha_core::store::Sales { methods: methods(&method_names)?, cashier: cashier.map(mekha_core::model::StaffId) };
        let r = range(&period, today);
        let store = self.store.lock().unwrap();
        let totals = |r: DateRange| -> Result<Totals, MekhaError> {
            let s = store.sales_summary(r, &ms)?;
            Ok(Totals { net_satang: s.total.0, bill_count: s.bills, average_satang: if s.bills == 0 { 0 } else { s.total.0 / s.bills as i64 } })
        };
        let days = r.to.0 - r.from.0 + 1;
        let before = (days > 1).then(|| totals(DateRange { from: r.from.minus(days), to: r.to.minus(days) })).transpose()?;
        let hourly = days == 1;
        let bars = if hourly {
            let sold = store.hourly_revenue(r.from, &ms)?;
            (0..24u8)
                .map(|h| Bar {
                    key: format!("{h:02}"),
                    satang: sold.iter().find(|s| s.hour == h).map_or(0, |s| s.total.0),
                    current: r.from == today && h == hour,
                })
                .collect()
        } else {
            let sold = store.daily_revenue(r, &ms)?;
            (r.from.0..=r.to.0)
                .map(|d| {
                    let key = Day(d).to_string();
                    let satang = sold.iter().find(|s| s.date == key).map_or(0, |s| s.total.0);
                    Bar { key, satang, current: Day(d) == today }
                })
                .collect()
        };
        Ok(Dashboard {
            from: r.from.to_string(),
            to: r.to.to_string(),
            now: totals(r)?,
            before,
            by_method: store
                .method_breakdown(r, &ms)?
                .into_iter()
                .filter(|m| ms.methods.is_empty() || ms.methods.contains(&m.method))
                .map(|m| MethodShare { method: m.method.as_str().into(), satang: m.total.0 })
                .collect(),
            hourly,
            bars,
            top: store
                .top_items(r, &ms, 5)?
                .into_iter()
                .map(|t| BestSeller { name: t.name, quantity: t.quantity, revenue_satang: t.revenue.0 })
                .collect(),
        })
    }
}

#[uniffi::export]
impl Shop {
    /// `methods` empty means every method, and `cashier` none means everyone's sales.
    pub fn dashboard(&self, period: Period, methods: Vec<String>, cashier: Option<String>) -> Result<Dashboard, MekhaError> {
        self.dashboard_on(period, methods, cashier, today(), hour_now())
    }
}

#[cfg(test)]
mod tests {
    use std::collections::HashMap;
    use std::sync::{Arc, Mutex};

    use super::*;
    use crate::{MenuItem, Plan, SecretStore, Target};

    #[derive(Default)]
    struct Secrets(Mutex<HashMap<String, String>>);

    impl SecretStore for Secrets {
        fn put(&self, key: String, value: String) {
            self.0.lock().unwrap().insert(key, value);
        }
        fn get(&self, key: String) -> Option<String> {
            self.0.lock().unwrap().get(&key).cloned()
        }
        fn remove(&self, key: String) {
            self.0.lock().unwrap().remove(&key);
        }
    }

    #[test]
    fn every_card_follows_the_filter_and_a_split_bill_is_one_bill() {
        let path = std::env::temp_dir().join(format!("mekha-ffi-dashboard-{}.db", std::process::id()));
        let _ = std::fs::remove_file(&path);
        let shop = Shop::open(path.to_string_lossy().into(), Arc::new(Secrets::default())).unwrap();
        shop.save_settings(crate::shop::ShopSettings { promptpay_id: Some("0812345678".into()), ..shop.settings().unwrap() }).unwrap();
        shop.save_menu(MenuItem { id: "latte".into(), name: "ลาเต้".into(), price_satang: 8_000, category: None, image_path: None, available: true, sort_order: 0 }, vec![]).unwrap();
        let cart = shop.cart(None).unwrap().order_id;
        shop.add_menu_to_cart(cart.clone(), "latte".into(), vec![], 2, None).unwrap();
        shop.start_checkout(cart.clone()).unwrap();
        shop.set_split(cart.clone(), Plan::Equal { people: 2 }).unwrap();
        shop.pay_cash(cart.clone(), Target::Person { index: 0 }, "cashier".into()).unwrap();
        let qr = shop.open_promptpay(cart.clone(), Target::Person { index: 1 }, "cashier".into()).unwrap().payments.last().unwrap().id.clone();
        shop.confirm_payment(qr).unwrap();

        let (today, hour) = (crate::history::today(), 13);
        let all = shop.dashboard_on(Period::Today, vec![], None, today, hour).unwrap();
        assert_eq!(all.now, Totals { net_satang: 16_000, bill_count: 1, average_satang: 16_000 }, "a split bill is one bill");
        assert_eq!((all.before, all.hourly, all.bars.len()), (None, true, 24));
        assert_eq!(all.bars.iter().map(|b| b.satang).sum::<i64>(), 16_000);
        assert_eq!(all.bars.iter().filter(|b| b.current).map(|b| b.key.as_str()).collect::<Vec<_>>(), ["13"]);
        assert_eq!(all.top, [BestSeller { name: "ลาเต้".into(), quantity: 2, revenue_satang: 16_000 }]);

        let cash = shop.dashboard_on(Period::Today, vec!["cash".into()], None, today, hour).unwrap();
        assert_eq!(cash.now, Totals { net_satang: 8_000, bill_count: 1, average_satang: 8_000 });
        assert_eq!(cash.by_method, [MethodShare { method: "cash".into(), satang: 8_000 }]);
        assert_eq!(cash.top, [BestSeller { name: "ลาเต้".into(), quantity: 1, revenue_satang: 8_000 }], "half the bill, half the units");

        let week = shop.dashboard_on(Period::LastDays { days: 7 }, vec![], None, today, hour).unwrap();
        assert_eq!((week.hourly, week.bars.len(), week.before.as_ref().map(|b| b.net_satang)), (false, 7, Some(0)));
        assert_eq!(week.bars.last().map(|b| (b.current, b.satang)), Some((true, 16_000)));
        assert_eq!(week.bars[0].key, today.minus(6).to_string());
        assert!(shop.dashboard(Period::Today, vec!["bitcoin".into()], None).is_err());
    }
}
