//! The transactions screen (designs T10, T11): every payment of a period, what it adds up to, and
//! voiding a bill with a reason.

use std::collections::{BTreeSet, HashMap};
use std::time::{SystemTime, UNIX_EPOCH};

use mekha_core::date::{DateRange, Day, bangkok};
use mekha_core::model::StaffId;
use mekha_core::model::{self, TransactionStatus};
use mekha_core::store::TransactionFilter;

use crate::staff::{name_of, staff_names};
use crate::{MekhaError, Shop};

#[derive(uniffi::Enum, Clone, Debug, PartialEq)]
pub enum Period {
    Today,
    Yesterday,
    /// `days` days ending today.
    LastDays { days: u32 },
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct HistoryRow {
    pub id: String,
    pub order_id: Option<String>,
    /// Bangkok `YYYY-MM-DD`.
    pub date: String,
    /// Bangkok `HH:MM`.
    pub time: String,
    pub serial: Option<i64>,
    /// The bill's items on one line, such as "ลาเต้ ×2, ครัวซองต์".
    pub items: String,
    pub table_name: Option<String>,
    /// "cash", "promptpay" or "lightning".
    pub method: String,
    /// "pending", "completed", "expired", "cancelled" or "voided".
    pub status: String,
    pub amount_satang: i64,
    /// Under an equal split, which person paid.
    pub person: Option<u32>,
    pub amount_sat: Option<i64>,
    /// The name of who took the payment.
    pub cashier: Option<String>,
    pub void_reason: Option<String>,
    pub promptpay_payload: Option<String>,
    pub lightning_invoice: Option<String>,
    pub lightning_preimage: Option<String>,
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct MethodShare {
    pub method: String,
    pub satang: i64,
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct History {
    /// Newest first.
    pub rows: Vec<HistoryRow>,
    /// Money received in the period and methods shown, voids excluded.
    pub net_satang: i64,
    /// Bills with at least one payment received.
    pub bill_count: u32,
    pub void_count: u32,
    pub void_satang: i64,
    /// Received money per method over the whole period, whatever the method filter.
    pub by_method: Vec<MethodShare>,
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct AuditView {
    pub action: String,
    /// The name of who did it.
    pub by: Option<String>,
    pub reason: Option<String>,
    /// Bangkok `YYYY-MM-DD HH:MM`.
    pub at: String,
}

pub(crate) fn today() -> Day {
    Day::from_unix(SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs() as i64).unwrap_or(0))
}

pub(crate) fn range(p: &Period, today: Day) -> DateRange {
    match p {
        Period::Today => DateRange::last_days(1, today),
        Period::Yesterday => DateRange { from: today.minus(1), to: today.minus(1) },
        Period::LastDays { days } => DateRange::last_days(*days, today),
    }
}

fn local(created_at: &str) -> (String, String) {
    bangkok(created_at).map(|(d, t)| (d, t[..5].to_string())).unwrap_or_else(|| (created_at.to_string(), String::new()))
}

#[uniffi::export]
impl Shop {
    /// Payments of a period, newest first. `methods` empty means every method, and `cashier` none
    /// means everyone's. Voided and cancelled payments are left out unless `include_voided`.
    pub fn history(&self, period: Period, methods: Vec<String>, cashier: Option<String>, include_voided: bool) -> Result<History, MekhaError> {
        let mut store = self.store.lock().unwrap();
        let now_secs = SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs() as i64).unwrap_or(0);
        store.expire_overdue(now_secs)?;
        let all = store.transactions(&TransactionFilter { range: Some(range(&period, today())), cashier: cashier.map(StaffId), ..Default::default() })?;
        let names = staff_names(&store)?;
        let tables: HashMap<String, String> = store.all_table_names()?;
        let mut orders: HashMap<String, (String, Option<String>)> = HashMap::new();
        let mut by_method: Vec<MethodShare> = vec![];
        let (mut net, mut bills, mut voids, mut void_satang) = (0, BTreeSet::new(), BTreeSet::new(), 0);
        let mut rows = vec![];
        for t in all {
            let method = t.method.as_str().to_string();
            if t.status == TransactionStatus::Completed {
                match by_method.iter_mut().find(|m| m.method == method) {
                    Some(m) => m.satang += t.amount.0,
                    None => by_method.push(MethodShare { method: method.clone(), satang: t.amount.0 }),
                }
            }
            if !methods.is_empty() && !methods.contains(&method) {
                continue;
            }
            match t.status {
                TransactionStatus::Completed => {
                    net += t.amount.0;
                    bills.insert(t.order_id.clone().unwrap_or_else(|| t.id.clone()));
                }
                TransactionStatus::Voided => {
                    void_satang += t.amount.0;
                    voids.insert(t.order_id.clone().unwrap_or_else(|| t.id.clone()));
                }
                _ => {}
            }
            if !include_voided && matches!(t.status, TransactionStatus::Voided | TransactionStatus::Cancelled) {
                continue;
            }
            let (items, table_name) = match &t.order_id {
                Some(id) => orders
                    .entry(id.clone())
                    .or_insert_with(|| match store.order(id).ok().flatten() {
                        Some(o) => (
                            o.items.iter().map(|i| if i.quantity > 1 { format!("{} ×{}", i.menu_name, i.quantity) } else { i.menu_name.clone() }).collect::<Vec<_>>().join(", "),
                            o.table_id.and_then(|tid| tables.get(&tid).cloned()),
                        ),
                        None => (String::new(), None),
                    })
                    .clone(),
                None => (String::new(), None),
            };
            let (date, time) = local(&t.created_at);
            let (person, _, _) = store.payment_target(&t.id).unwrap_or_default();
            rows.push(HistoryRow {
                id: t.id,
                order_id: t.order_id,
                date,
                time,
                serial: t.serial_number,
                items,
                table_name,
                method,
                status: t.status.as_str().into(),
                amount_satang: t.amount.0,
                person,
                amount_sat: t.amount_sat,
                cashier: t.cashier.as_ref().map(|c| name_of(&names, c)),
                void_reason: t.void_reason,
                promptpay_payload: t.promptpay_ref,
                lightning_invoice: t.lightning_invoice,
                lightning_preimage: t.lightning_preimage,
            });
        }
        Ok(History { rows, net_satang: net, bill_count: bills.len() as u32, void_count: voids.len() as u32, void_satang, by_method })
    }

    /// Voids a whole bill as `by`. A cashier needs an owner's PIN; an owner does not.
    pub fn void_bill(&self, order_id: String, reason: String, by: String, owner_pin: Option<String>) -> Result<(), MekhaError> {
        let by = StaffId(by);
        let is_owner = self.store.lock().unwrap().staff_member(&by)?.is_some_and(|s| s.role == model::Role::Owner);
        if !is_owner && !match owner_pin { Some(pin) => self.any_owner_pin(&pin)?, None => false } {
            return Err(MekhaError::Invalid { reason: "PIN เจ้าของร้านไม่ถูกต้อง".into() });
        }
        let mut store = self.store.lock().unwrap();
        store.void_bill(&order_id, &reason, &by)?;
        self.drop_watches_for_order(&order_id, &store);
        Ok(())
    }

    pub fn audit(&self, order_id: String) -> Result<Vec<AuditView>, MekhaError> {
        let store = self.store.lock().unwrap();
        let names = staff_names(&store)?;
        Ok(store
            .audit_of(&order_id)?
            .into_iter()
            .map(|a| {
                let (d, t) = local(&a.created_at);
                AuditView { action: a.action, by: a.by.as_ref().map(|b| name_of(&names, b)), reason: a.reason, at: format!("{d} {t}") }
            })
            .collect())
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
    fn the_day_adds_up_and_a_cashier_voids_only_with_the_owner_pin() {
        let path = std::env::temp_dir().join(format!("mekha-ffi-history-{}.db", std::process::id()));
        let _ = std::fs::remove_file(&path);
        let shop = Shop::open(path.to_string_lossy().into(), Arc::new(Secrets::default())).unwrap();
        shop.set_first_owner_pin("123456".into()).unwrap();
        shop.save_menu(MenuItem { id: "latte".into(), name: "ลาเต้".into(), price_satang: 8_500, category: None, image_path: None, available: true, sort_order: 0 }, vec![]).unwrap();
        let sell = |qty: u32, split: bool| {
            let cart = shop.cart(None).unwrap();
            shop.add_menu_to_cart(cart.order_id.clone(), "latte".into(), vec![], qty, None).unwrap();
            shop.start_checkout(cart.order_id.clone()).unwrap();
            if split {
                shop.set_split(cart.order_id.clone(), Plan::Equal { people: 2 }).unwrap();
                shop.pay_cash(cart.order_id.clone(), Target::Person { index: 0 }, "cashier".into()).unwrap();
                shop.pay_cash(cart.order_id.clone(), Target::Person { index: 1 }, "cashier".into()).unwrap();
            } else {
                shop.pay_cash(cart.order_id.clone(), Target::Remaining, "cashier".into()).unwrap();
            }
            cart.order_id
        };
        let first = sell(2, true);
        sell(1, false);

        let day = shop.history(Period::Today, vec![], None, false).unwrap();
        assert_eq!((day.rows.len(), day.net_satang, day.bill_count), (3, 25_500, 2), "a split bill is one bill with two rows");
        assert_eq!(day.rows.iter().find(|r| r.person == Some(1)).unwrap().items, "ลาเต้ ×2");
        assert!(shop.history(Period::Today, vec!["promptpay".into()], None, false).unwrap().rows.is_empty());
        assert!(shop.history(Period::Yesterday, vec![], None, false).unwrap().rows.is_empty());

        assert!(shop.void_bill(first.clone(), "ลูกค้ายกเลิก".into(), "cashier".into(), None).is_err());
        assert!(shop.void_bill(first.clone(), "ลูกค้ายกเลิก".into(), "cashier".into(), Some("000000".into())).is_err());
        shop.void_bill(first.clone(), "ลูกค้ายกเลิก".into(), "cashier".into(), Some("123456".into())).unwrap();

        let day = shop.history(Period::Today, vec![], None, false).unwrap();
        assert_eq!((day.rows.len(), day.net_satang, day.bill_count, day.void_count, day.void_satang), (1, 8_500, 1, 1, 17_000));
        assert_eq!(day.by_method, [MethodShare { method: "cash".into(), satang: 8_500 }]);
        let shown = shop.history(Period::Today, vec![], None, true).unwrap();
        assert_eq!(shown.rows.iter().filter(|r| r.status == "voided").count(), 2);
        assert!(shown.rows.iter().filter(|r| r.status == "voided").all(|r| r.void_reason.as_deref() == Some("ลูกค้ายกเลิก")));
        let audit = shop.audit(first).unwrap();
        assert_eq!((audit.len(), audit[0].by.as_deref(), audit[0].reason.as_deref()), (1, Some("แคชเชียร์"), Some("ลูกค้ายกเลิก")));

        // S34: retired table keeps its table_name in history
        let mut s = shop.settings().unwrap();
        s.tables_enabled = true;
        s.table_count = 2;
        shop.save_settings(s.clone()).unwrap();
        let o2 = shop.cart(Some("table-2".into())).unwrap().order_id;
        shop.add_menu_to_cart(o2.clone(), "latte".into(), vec![], 1, None).unwrap();
        shop.start_checkout(o2.clone()).unwrap();
        shop.pay_cash(o2, Target::Remaining, "owner".into()).unwrap();
        s.table_count = 1;
        shop.save_settings(s).unwrap();
        assert_eq!(shop.history(Period::Today, vec![], None, false).unwrap().rows[0].table_name.as_deref(), Some("โต๊ะ 2"));
    }
}
