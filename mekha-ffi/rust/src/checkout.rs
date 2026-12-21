//! Checkout calls (designs T05 to T09). Every call returns the whole bill as it now stands in the
//! database, so the screen never keeps a copy of its own (the old app's root weakness, W1-W10).

use std::num::NonZeroU32;
use std::time::{SystemTime, UNIX_EPOCH};

use mekha_core::checkout::{PayTarget, SplitPlan};
use mekha_core::model::{self, OrderStatus};
use mekha_core::money::{Rate, Satang};
use mekha_core::pricing::Discount;
use mekha_core::promptpay::{PromptPayId, payload};
use mekha_core::store::{PaymentDetails, Store};

use crate::cart::CartLineView;
use crate::{MekhaError, Shop};

#[derive(uniffi::Enum, Clone, Debug, PartialEq)]
pub enum Plan {
    Whole,
    Equal { people: u32 },
    ByUnits,
}

#[derive(uniffi::Enum, Clone, Debug, PartialEq)]
pub enum Target {
    Remaining,
    Person { index: u32 },
    Units { indices: Vec<u32> },
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct DiscountInput {
    /// True: `value` is basis points. False: `value` is satang.
    pub percent: bool,
    pub value: i64,
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct PaymentView {
    pub id: String,
    /// "cash", "promptpay" or "lightning".
    pub method: String,
    /// "pending", "completed", "expired", "cancelled" or "voided".
    pub status: String,
    pub amount_satang: i64,
    pub person: Option<u32>,
    pub units: Vec<u32>,
    pub serial: Option<i64>,
    pub promptpay_payload: Option<String>,
    pub lightning_invoice: Option<String>,
    pub amount_sat: Option<i64>,
    pub btc_rate_thb: Option<f64>,
    /// Unix seconds.
    pub expires_at: Option<i64>,
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct BillView {
    pub order_id: String,
    /// "draft", "open" or "paid".
    pub status: String,
    pub table_name: Option<String>,
    pub lines: Vec<CartLineView>,
    pub discount: Option<DiscountInput>,
    pub subtotal_satang: i64,
    pub discount_satang: i64,
    pub service_charge_satang: i64,
    pub vat_satang: i64,
    pub total_satang: i64,
    pub vat_included: bool,
    pub plan: Plan,
    /// One amount per person under an equal split.
    pub person_amounts: Vec<i64>,
    /// One price per unit, in cart order, for a split by items.
    pub unit_prices: Vec<i64>,
    /// Every payment of the bill, oldest first, including cancelled and expired ones.
    pub payments: Vec<PaymentView>,
    pub completed_satang: i64,
    /// What is not yet held by a pending or completed payment.
    pub remaining_satang: i64,
}

#[derive(uniffi::Record)]
pub struct QrCode {
    pub size: u32,
    /// Row by row, true for a dark module.
    pub modules: Vec<bool>,
}

/// The modules of a QR code for `text`, medium error correction, without the quiet zone.
#[uniffi::export]
pub fn qr_code(text: String) -> Result<QrCode, MekhaError> {
    let code = qrcode::QrCode::with_error_correction_level(text.as_bytes(), qrcode::EcLevel::M)
        .map_err(|e| MekhaError::Invalid { reason: e.to_string() })?;
    Ok(QrCode { size: code.width() as u32, modules: code.to_colors().into_iter().map(|c| c == qrcode::Color::Dark).collect() })
}

fn now() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs() as i64).unwrap_or(0)
}

fn plan(p: &Plan) -> Result<SplitPlan, MekhaError> {
    Ok(match p {
        Plan::Whole => SplitPlan::Whole,
        Plan::Equal { people } => SplitPlan::Equal {
            people: NonZeroU32::new(*people).ok_or(MekhaError::Invalid { reason: "จำนวนคนต้องมากกว่า 0".into() })?,
        },
        Plan::ByUnits => SplitPlan::ByUnits,
    })
}

pub(crate) fn to_core_target(t: &Target) -> PayTarget {
    match t {
        Target::Remaining => PayTarget::Remaining,
        Target::Person { index } => PayTarget::Person(*index),
        Target::Units { indices } => PayTarget::Units(indices.clone()),
    }
}

pub(crate) fn bill_view(store: &mut Store, order_id: &str) -> Result<BillView, MekhaError> {
    store.expire_overdue(now())?;
    let state = store.bill_state(order_id)?;
    let order = store.order(order_id)?.ok_or_else(|| MekhaError::Invalid { reason: "ไม่พบบิล".into() })?;
    let cart = crate::cart::view(store, order_id)?;
    let table_name = match &order.table_id {
        Some(id) => store.all_table_names()?.remove(id),
        None => None,
    };
    let payments = store
        .transactions_of_order(order_id)?
        .into_iter()
        .map(|t| {
            let raw = store.payment_target(&t.id).unwrap_or_default();
            PaymentView {
                id: t.id,
                method: t.method.as_str().into(),
                status: t.status.as_str().into(),
                amount_satang: t.amount.0,
                person: raw.0,
                units: raw.1,
                serial: t.serial_number,
                promptpay_payload: t.promptpay_ref,
                lightning_invoice: t.lightning_invoice,
                amount_sat: t.amount_sat,
                btc_rate_thb: t.btc_rate_thb,
                expires_at: raw.2,
            }
        })
        .collect();
    let q = state.quote.unwrap_or(mekha_core::pricing::Quote {
        subtotal: Satang(cart.subtotal_satang),
        discount: Satang::ZERO,
        service_charge: Satang::ZERO,
        vat: Satang::ZERO,
        total: Satang(cart.subtotal_satang),
    });
    let (plan, person_amounts, unit_prices, completed, remaining) = match &state.bill {
        Some(b) => (
            match b.plan {
                SplitPlan::Whole => Plan::Whole,
                SplitPlan::Equal { people } => Plan::Equal { people: people.get() },
                SplitPlan::ByUnits => Plan::ByUnits,
            },
            b.person_amounts().into_iter().map(|s| s.0).collect(),
            b.unit_prices.iter().map(|s| s.0).collect(),
            b.completed().0,
            b.remaining().0,
        ),
        None => (Plan::Whole, vec![], vec![], 0, if state.status == OrderStatus::Voided { 0 } else { q.total.0 }),
    };
    Ok(BillView {
        order_id: order_id.into(),
        status: match state.status {
            OrderStatus::Draft => "draft",
            OrderStatus::Open => "open",
            OrderStatus::Paid => "paid",
            OrderStatus::Voided => "voided",
            OrderStatus::Held => "held",
        }
        .into(),
        table_name,
        lines: cart.lines,
        discount: state.discount.map(|d| match d {
            Discount::Percent(r) => DiscountInput { percent: true, value: r.0 as i64 },
            Discount::Fixed(s) => DiscountInput { percent: false, value: s.0 },
        }),
        subtotal_satang: q.subtotal.0,
        discount_satang: q.discount.0,
        service_charge_satang: q.service_charge.0,
        vat_satang: q.vat.0,
        total_satang: q.total.0,
        vat_included: state.vat_included.unwrap_or(true),
        plan,
        person_amounts,
        unit_prices,
        payments,
        completed_satang: completed,
        remaining_satang: remaining,
    })
}

fn order_of(store: &Store, payment_id: &str) -> Result<String, MekhaError> {
    store
        .transaction(payment_id)?
        .and_then(|t| t.order_id)
        .ok_or_else(|| MekhaError::Invalid { reason: "ไม่พบรายการจ่ายนี้".into() })
}

#[uniffi::export]
impl Shop {
    /// Freezes the cart's prices with today's settings and opens it for payment.
    pub fn start_checkout(&self, order_id: String) -> Result<BillView, MekhaError> {
        let mut store = self.store.lock().unwrap();
        let pricing = store.settings()?.pricing;
        store.start_checkout(&order_id, pricing)?;
        bill_view(&mut store, &order_id)
    }

    /// Bills started at the till and not yet paid in full, oldest first.
    pub fn open_bills(&self) -> Result<Vec<BillView>, MekhaError> {
        let mut store = self.store.lock().unwrap();
        store.open_bills()?.iter().map(|id| bill_view(&mut store, id)).collect()
    }

    pub fn bill(&self, order_id: String) -> Result<BillView, MekhaError> {
        bill_view(&mut self.store.lock().unwrap(), &order_id)
    }

    /// Changes the discount of an open bill that has no payments yet, and prices it again.
    pub fn set_bill_discount(&self, order_id: String, discount: Option<DiscountInput>) -> Result<BillView, MekhaError> {
        let mut store = self.store.lock().unwrap();
        let pricing = store.settings()?.pricing;
        let disc = discount.map(|d| {
            if d.percent {
                Discount::Percent(Rate(d.value.clamp(0, 10_000) as u32))
            } else {
                Discount::Fixed(Satang(d.value.max(0)))
            }
        });
        store.set_open_discount(&order_id, disc, pricing)?;
        bill_view(&mut store, &order_id)
    }

    /// Back to editing the cart. Refused once a payment is pending or completed.
    pub fn back_to_cart(&self, order_id: String) -> Result<(), MekhaError> {
        Ok(self.store.lock().unwrap().back_to_cart(&order_id)?)
    }

    pub fn set_split(&self, order_id: String, split: Plan) -> Result<BillView, MekhaError> {
        let mut store = self.store.lock().unwrap();
        store.set_plan(&order_id, plan(&split)?)?;
        bill_view(&mut store, &order_id)
    }

    /// Cash in hand: recorded as received at once.
    pub fn pay_cash(&self, order_id: String, target: Target, cashier: String) -> Result<BillView, MekhaError> {
        let mut store = self.store.lock().unwrap();
        store.pay(&order_id, &to_core_target(&target), &PaymentDetails::Cash, Some(&model::StaffId(cashier)))?;
        bill_view(&mut store, &order_id)
    }

    /// A pending PromptPay payment with its QR payload, for the cashier to confirm after reading
    /// the customer's slip.
    pub fn open_promptpay(&self, order_id: String, target: Target, cashier: String) -> Result<BillView, MekhaError> {
        let mut store = self.store.lock().unwrap();
        let id_text = store.settings()?.promptpay_id.ok_or(MekhaError::Invalid { reason: "ยังไม่ได้ตั้ง PromptPay ID ในหน้าตั้งค่า".into() })?;
        let id = PromptPayId::parse(&id_text).map_err(|e| MekhaError::Invalid { reason: e.to_string() })?;
        let preview = bill_view(&mut store, &order_id)?;
        let amount = match &target {
            Target::Remaining => preview.remaining_satang,
            Target::Person { index } => *preview.person_amounts.get(*index as usize).unwrap_or(&0),
            Target::Units { indices } => indices.iter().filter_map(|i| preview.unit_prices.get(*i as usize)).sum(),
        };
        let details = PaymentDetails::PromptPay { payload: payload(&id, Some(Satang(amount))), serial: 0 };
        store.pay_expecting(&order_id, &to_core_target(&target), Some(Satang(amount)), &details, Some(&model::StaffId(cashier)))?;
        bill_view(&mut store, &order_id)
    }

    /// The cashier saw the money arrive. Confirming twice changes nothing.
    pub fn confirm_payment(&self, payment_id: String) -> Result<BillView, MekhaError> {
        let mut store = self.store.lock().unwrap();
        store.confirm(&payment_id, None)?;
        self.drop_watch(&payment_id);
        let order = order_of(&store, &payment_id)?;
        bill_view(&mut store, &order)
    }

    pub fn cancel_payment(&self, payment_id: String) -> Result<BillView, MekhaError> {
        let mut store = self.store.lock().unwrap();
        store.cancel(&payment_id, "ยกเลิกที่หน้าชำระเงิน")?;
        self.drop_watch(&payment_id);
        let order = order_of(&store, &payment_id)?;
        bill_view(&mut store, &order)
    }
}

#[cfg(test)]
mod tests {
    use std::collections::HashMap;
    use std::sync::{Arc, Mutex};

    use super::*;
    use crate::{MenuItem, SecretStore, ShopSettings};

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

    fn shop(name: &str) -> Arc<Shop> {
        let path = std::env::temp_dir().join(format!("mekha-ffi-checkout-{}-{name}.db", std::process::id()));
        let _ = std::fs::remove_file(&path);
        let shop = Shop::open(path.to_string_lossy().into(), Arc::new(Secrets::default())).unwrap();
        let mut s = shop.settings().unwrap();
        s.promptpay_id = Some("0812345678".into());
        s.service_charge_bp = 500;
        shop.save_settings(ShopSettings { ..s }).unwrap();
        shop.save_menu(MenuItem { id: "latte".into(), name: "ลาเต้".into(), price_satang: 8_500, category: None, image_path: None, available: true, sort_order: 0 }, vec![]).unwrap();
        shop
    }

    #[test]
    fn a_promptpay_bill_from_cart_to_paid() {
        let shop = shop("promptpay");
        let cart = shop.cart(None).unwrap();
        shop.add_menu_to_cart(cart.order_id.clone(), "latte".into(), vec![], 2, None).unwrap();
        let bill = shop.set_bill_discount(cart.order_id.clone(), Some(DiscountInput { percent: false, value: 1_000 })).unwrap_err();
        assert!(matches!(bill, MekhaError::Invalid { .. }), "a cart is not open yet");
        let bill = shop.start_checkout(cart.order_id.clone()).unwrap();
        assert_eq!((bill.subtotal_satang, bill.service_charge_satang, bill.total_satang), (17_000, 850, 17_850));
        let bill = shop.set_bill_discount(cart.order_id.clone(), Some(DiscountInput { percent: false, value: 1_000 })).unwrap();
        assert_eq!(bill.total_satang, 16_800);
        let bill = shop.open_promptpay(cart.order_id.clone(), Target::Remaining, "cashier".into()).unwrap();
        let p = &bill.payments[0];
        assert_eq!((p.status.as_str(), p.amount_satang, p.serial), ("pending", 16_800, Some(1)));
        assert!(p.promptpay_payload.as_deref().unwrap().contains("5406168.00"), "the QR carries the amount");
        assert!(shop.set_bill_discount(cart.order_id.clone(), None).is_err(), "locked once a payment is pending");
        let bill = shop.confirm_payment(p.id.clone()).unwrap();
        assert_eq!((bill.status.as_str(), bill.remaining_satang, bill.completed_satang), ("paid", 0, 16_800));
        assert!(qr_code(p.promptpay_payload.clone().unwrap()).unwrap().size >= 21);
    }

    #[test]
    fn a_split_bill_left_half_paid_is_found_again() {
        let shop = shop("resume");
        let mut s = shop.settings().unwrap();
        s.tables_enabled = true;
        s.table_count = 2;
        shop.save_settings(s).unwrap();
        let table = shop.tables().unwrap().remove(0);
        let cart = shop.cart(Some(table.id.clone())).unwrap();
        shop.add_menu_to_cart(cart.order_id.clone(), "latte".into(), vec![], 3, None).unwrap();
        shop.start_checkout(cart.order_id.clone()).unwrap();
        let bill = shop.set_split(cart.order_id.clone(), Plan::Equal { people: 3 }).unwrap();
        assert_eq!(bill.person_amounts, [8_925, 8_925, 8_925]);
        shop.pay_cash(cart.order_id.clone(), Target::Person { index: 1 }, "cashier".into()).unwrap();
        assert_eq!(shop.tables().unwrap()[0].open_order_id.as_deref(), Some(cart.order_id.as_str()), "the table leads back to its bill");
        let open = shop.open_bills().unwrap();
        assert_eq!(open.len(), 1);
        assert_eq!((open[0].completed_satang, open[0].remaining_satang, open[0].table_name.as_deref()), (8_925, 17_850, Some(table.name.as_str())));
        assert_eq!(open[0].payments[0].person, Some(1));
        let other = shop.cart(Some(table.id.clone())).unwrap();
        shop.add_menu_to_cart(other.order_id.clone(), "latte".into(), vec![], 1, None).unwrap();
        assert!(shop.start_checkout(other.order_id.clone()).is_err(), "a second bill cannot take the table");
        shop.pay_cash(cart.order_id.clone(), Target::Person { index: 0 }, "cashier".into()).unwrap();
        let bill = shop.pay_cash(cart.order_id.clone(), Target::Person { index: 2 }, "cashier".into()).unwrap();
        assert_eq!(bill.status, "paid");
        assert!(shop.open_bills().unwrap().is_empty());
        assert_eq!(shop.tables().unwrap()[0].open_order_id, None);
    }

    #[test]
    fn s2_s21_discount_preserves_split_plan_and_voided_bill_reports_voided() {
        let shop = shop("s2-s21");
        shop.set_first_owner_pin("123456".into()).unwrap();
        let order = shop.cart(None).unwrap().order_id;
        shop.add_menu_to_cart(order.clone(), "latte".into(), vec![], 2, None).unwrap();
        shop.start_checkout(order.clone()).unwrap();
        shop.set_split(order.clone(), Plan::Equal { people: 2 }).unwrap();
        let after = shop.set_bill_discount(order.clone(), Some(DiscountInput { percent: true, value: 1_000 })).unwrap();
        assert_eq!(after.plan, Plan::Equal { people: 2 });
        assert_eq!(after.person_amounts.iter().sum::<i64>(), after.total_satang);

        shop.pay_cash(order.clone(), Target::Person { index: 0 }, "owner".into()).unwrap();
        shop.pay_cash(order.clone(), Target::Person { index: 1 }, "owner".into()).unwrap();
        shop.void_bill(order.clone(), "ลูกค้ายกเลิก".into(), "owner".into(), None).unwrap();
        let bv = shop.bill(order).unwrap();
        assert_eq!((bv.status.as_str(), bv.remaining_satang), ("voided", 0));
    }
}
