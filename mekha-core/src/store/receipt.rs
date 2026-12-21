//! What a receipt says. The app draws and prints it; this decides the numbers.

use rusqlite::OptionalExtension;

use super::{Result, Store, StoreError};
use crate::checkout::Rejection;
use crate::date::bangkok;
use crate::model::{OrderItem, Transaction, TransactionStatus};
use crate::money::Satang;
use crate::pricing::Quote;

/// A receipt for one payment. For a split bill it shows the whole bill, this payment, and the
/// bill's other payments, so the lines and the totals agree.
#[derive(Clone, Debug, PartialEq)]
pub struct Receipt {
    pub shop_name: String,
    pub payment: Transaction,
    /// Bangkok `(YYYY-MM-DD, HH:MM:SS)` of the payment.
    pub paid_at: (String, String),
    pub items: Vec<OrderItem>,
    pub bill: Quote,
    pub vat_included: bool,
    /// The bill's other pending or completed payments, oldest first.
    pub other_payments: Vec<Transaction>,
    /// Who took this payment, by the name they have now.
    pub cashier_name: Option<String>,
}

impl Store {
    pub fn receipt(&self, payment_id: &str) -> Result<Receipt> {
        let payment = self.transaction(payment_id)?.ok_or(StoreError::Rejected(Rejection::UnknownPayment))?;
        let order_id = payment.order_id.clone().ok_or(StoreError::Rejected(Rejection::UnknownPayment))?;
        let order = self.order(&order_id)?.ok_or_else(|| StoreError::Invalid(format!("no order {order_id}")))?;
        let all = self.transactions_of_order(&order_id)?;
        let active: Vec<&Transaction> =
            all.iter().filter(|t| matches!(t.status, TransactionStatus::Pending | TransactionStatus::Completed)).collect();
        let legs: Vec<&Transaction> = if payment.status == TransactionStatus::Voided {
            all.iter().filter(|t| t.status == TransactionStatus::Voided).collect()
        } else {
            active.clone()
        };
        let frozen: Option<[i64; 5]> = self
            .conn
            .query_row(
                "SELECT subtotal_satang, discount_satang, service_charge_satang, vat_satang, total_satang FROM orders
                 WHERE id = ?1 AND total_satang IS NOT NULL",
                [&order_id],
                |r| Ok([r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?]),
            )
            .optional()?;
        // Bills from the old app kept no quote; rebuild it from the items and the payments' shares.
        let sum = |f: fn(&Transaction) -> Satang| legs.iter().map(|t| f(t)).sum::<Satang>();
        let bill = match frozen {
            Some([subtotal, discount, service_charge, vat, total]) => Quote {
                subtotal: Satang(subtotal),
                discount: Satang(discount),
                service_charge: Satang(service_charge),
                vat: Satang(vat),
                total: Satang(total),
            },
            None => Quote {
                subtotal: order.items.iter().map(|i| i.item_total).sum(),
                discount: sum(|t| t.discount),
                service_charge: sum(|t| t.service_charge),
                vat: sum(|t| t.vat),
                total: sum(|t| t.amount),
            },
        };
        let cashier_name = match &payment.cashier {
            Some(id) => self.staff_member(id)?.map(|s| s.name),
            None => None,
        };
        Ok(Receipt {
            cashier_name,
            shop_name: self.settings()?.shop_name,
            paid_at: bangkok(&payment.created_at).unwrap_or_default(),
            vat_included: payment.vat_included,
            items: order.items,
            bill,
            other_payments: legs.into_iter().filter(|t| t.id != payment.id).cloned().collect(),
            payment,
        })
    }
}
