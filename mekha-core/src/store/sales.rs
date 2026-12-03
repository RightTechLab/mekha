//! Orders and the payments taken for them. Writes arrive with the checkout state machine (P3).

use rusqlite::{OptionalExtension, ToSql};

use super::{Result, Store, StoreError, parse_enum};
use crate::model::{Order, OrderItem, OrderStatus, PaymentMethod, Role, Transaction, TransactionStatus};
use crate::money::Satang;

/// The shop's day: the old app bucketed UTC timestamps into Bangkok dates with this expression.
const BANGKOK_DATE: &str = "date(created_at, '+7 hours')";

const TXN_COLUMNS: &str = "id, order_id, payment_method, amount_satang, amount_sat, btc_rate_thb, discount_satang, \
     service_charge_satang, vat_satang, vat_included, serial_number, status, lightning_invoice, lightning_verify_url, \
     lightning_preimage, promptpay_ref, cashier_id, void_reason, created_at";

#[derive(Clone, Debug, Default)]
pub struct TransactionFilter {
    /// A Bangkok date, `YYYY-MM-DD`.
    pub date: Option<String>,
    pub method: Option<PaymentMethod>,
    pub status: Option<TransactionStatus>,
    pub limit: Option<u32>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct DailyRevenue {
    /// A Bangkok date, `YYYY-MM-DD`.
    pub date: String,
    pub total: Satang,
    pub count: u32,
}

impl Store {
    /// Newest first.
    pub fn transactions(&self, f: &TransactionFilter) -> Result<Vec<Transaction>> {
        let mut sql = format!("SELECT {TXN_COLUMNS} FROM transactions WHERE 1=1");
        let mut args: Vec<Box<dyn ToSql>> = vec![];
        if let Some(d) = &f.date {
            sql += &format!(" AND {BANGKOK_DATE} = ?");
            args.push(Box::new(d.clone()));
        }
        if let Some(m) = f.method {
            sql += " AND payment_method = ?";
            args.push(Box::new(m.as_str()));
        }
        if let Some(s) = f.status {
            sql += " AND status = ?";
            args.push(Box::new(s.as_str()));
        }
        sql += " ORDER BY created_at DESC, rowid DESC";
        if let Some(l) = f.limit {
            sql += &format!(" LIMIT {l}");
        }
        self.query_transactions(&sql, &args)
    }

    pub fn transactions_of_order(&self, order_id: &str) -> Result<Vec<Transaction>> {
        let sql = format!("SELECT {TXN_COLUMNS} FROM transactions WHERE order_id = ? ORDER BY created_at ASC, rowid ASC");
        self.query_transactions(&sql, &[Box::new(order_id.to_string())])
    }

    pub fn order(&self, id: &str) -> Result<Option<Order>> {
        let head = self
            .conn
            .query_row(
                "SELECT id, status, table_id, note, created_at, updated_at FROM orders WHERE id = ?1",
                [id],
                |r| Ok((r.get(0)?, r.get::<_, String>(1)?, r.get(2)?, r.get(3)?, r.get(4)?, r.get(5)?)),
            )
            .optional()?;
        let Some((id, status, table_id, note, created_at, updated_at)) = head else { return Ok(None) };
        let mut st = self.conn.prepare(
            "SELECT id, menu_id, menu_name, unit_price_satang, quantity, selected_options, item_total_satang, note
             FROM order_items WHERE order_id = ?1 ORDER BY rowid",
        )?;
        let rows = st
            .query_map([&id], |r| {
                Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?, r.get::<_, Option<String>>(5)?, r.get(6)?, r.get(7)?))
            })?
            .collect::<rusqlite::Result<Vec<(String, Option<String>, String, i64, u32, Option<String>, i64, Option<String>)>>>()?;
        let items = rows
            .into_iter()
            .map(|(item_id, menu_id, menu_name, unit, quantity, options, total, note)| {
                let selected_options = match options.as_deref() {
                    None | Some("") => vec![],
                    Some(json) => serde_json::from_str(json).map_err(|e| {
                        StoreError::Invalid(format!("order_items.selected_options of {item_id}: {e}"))
                    })?,
                };
                Ok(OrderItem {
                    id: item_id,
                    menu_id,
                    menu_name,
                    unit_price: Satang(unit),
                    quantity,
                    selected_options,
                    item_total: Satang(total),
                    note,
                })
            })
            .collect::<Result<_>>()?;
        Ok(Some(Order {
            id,
            status: parse_enum("orders", "status", status, OrderStatus::parse)?,
            table_id,
            note,
            created_at,
            updated_at,
            items,
        }))
    }

    /// Completed payments per Bangkok day between two dates, inclusive, as the dashboard shows them.
    pub fn daily_revenue(&self, from: &str, to: &str, method: Option<PaymentMethod>) -> Result<Vec<DailyRevenue>> {
        let mut sql = format!(
            "SELECT {BANGKOK_DATE}, SUM(amount_satang), COUNT(*) FROM transactions
             WHERE status = 'completed' AND {BANGKOK_DATE} BETWEEN ?1 AND ?2"
        );
        if method.is_some() {
            sql += " AND payment_method = ?3";
        }
        sql += &format!(" GROUP BY {BANGKOK_DATE} ORDER BY {BANGKOK_DATE}");
        let mut st = self.conn.prepare(&sql)?;
        let map = |r: &rusqlite::Row| Ok(DailyRevenue { date: r.get(0)?, total: Satang(r.get(1)?), count: r.get(2)? });
        let rows = match method {
            Some(m) => st.query_map(rusqlite::params![from, to, m.as_str()], map)?.collect::<rusqlite::Result<_>>()?,
            None => st.query_map(rusqlite::params![from, to], map)?.collect::<rusqlite::Result<_>>()?,
        };
        Ok(rows)
    }

    fn query_transactions(&self, sql: &str, args: &[Box<dyn ToSql>]) -> Result<Vec<Transaction>> {
        let mut st = self.conn.prepare(sql)?;
        let params: Vec<&dyn ToSql> = args.iter().map(|a| a.as_ref()).collect();
        let raw = st
            .query_map(params.as_slice(), |r| {
                Ok(RawTxn {
                    id: r.get(0)?,
                    order_id: r.get(1)?,
                    method: r.get(2)?,
                    amount: r.get(3)?,
                    amount_sat: r.get(4)?,
                    btc_rate_thb: r.get(5)?,
                    discount: r.get(6)?,
                    service_charge: r.get(7)?,
                    vat: r.get(8)?,
                    vat_included: r.get(9)?,
                    serial_number: r.get(10)?,
                    status: r.get(11)?,
                    lightning_invoice: r.get(12)?,
                    lightning_verify_url: r.get(13)?,
                    lightning_preimage: r.get(14)?,
                    promptpay_ref: r.get(15)?,
                    cashier: r.get(16)?,
                    void_reason: r.get(17)?,
                    created_at: r.get(18)?,
                })
            })?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        raw.into_iter().map(RawTxn::parse).collect()
    }
}

struct RawTxn {
    id: String,
    order_id: Option<String>,
    method: String,
    amount: i64,
    amount_sat: Option<i64>,
    btc_rate_thb: Option<f64>,
    discount: i64,
    service_charge: i64,
    vat: i64,
    vat_included: Option<bool>,
    serial_number: Option<i64>,
    status: String,
    lightning_invoice: Option<String>,
    lightning_verify_url: Option<String>,
    lightning_preimage: Option<String>,
    promptpay_ref: Option<String>,
    cashier: Option<String>,
    void_reason: Option<String>,
    created_at: String,
}

impl RawTxn {
    fn parse(self) -> Result<Transaction> {
        Ok(Transaction {
            id: self.id,
            order_id: self.order_id,
            method: parse_enum("transactions", "payment_method", self.method, PaymentMethod::parse)?,
            amount: Satang(self.amount),
            amount_sat: self.amount_sat,
            btc_rate_thb: self.btc_rate_thb,
            discount: Satang(self.discount),
            service_charge: Satang(self.service_charge),
            vat: Satang(self.vat),
            vat_included: self.vat_included.unwrap_or(true),
            serial_number: self.serial_number,
            status: parse_enum("transactions", "status", self.status, TransactionStatus::parse)?,
            lightning_invoice: self.lightning_invoice,
            lightning_verify_url: self.lightning_verify_url,
            lightning_preimage: self.lightning_preimage,
            promptpay_ref: self.promptpay_ref,
            cashier: self.cashier.map(|c| parse_enum("transactions", "cashier_id", c, Role::parse)).transpose()?,
            void_reason: self.void_reason,
            created_at: self.created_at,
        })
    }
}
