//! A bill from cart to paid, kept only in SQLite: a cart is an order in `draft`, checkout freezes its
//! quote and opens it, and every payment is written the moment it happens. Each command runs in one
//! SQLite transaction and either applies whole or is refused with a `Rejection`.

use std::num::NonZeroU32;

use rusqlite::{Connection, OptionalExtension, params};

use super::{Result, Store, StoreError, parse_enum};
use crate::checkout::{Bill, PayTarget, Rejection, Reservation, ReservationState, SplitPlan};
use crate::model::{OrderStatus, Role, SelectedOption, TransactionStatus};
use crate::money::{Rate, Satang, div_round_half_up};
use crate::pricing::{CartLine, Discount, PricingSettings, Quote, Vat, quote};

/// A line to put in a cart. `menu_id` is `None` for an amount typed on the keypad.
#[derive(Clone, Debug, PartialEq)]
pub struct NewLine {
    pub menu_id: Option<String>,
    pub name: String,
    pub unit_price: Satang,
    pub options: Vec<SelectedOption>,
    pub quantity: u32,
    pub note: Option<String>,
}

/// How a payment is taken. Cash completes at once; the QR methods wait until confirmed.
#[derive(Clone, Debug, PartialEq)]
pub enum PaymentDetails {
    Cash,
    PromptPay { payload: String, serial: i64 },
    Lightning {
        invoice: String,
        verify_url: Option<String>,
        amount_sat: i64,
        btc_rate_thb: f64,
        /// Unix seconds; after it the payment can be expired.
        expires_at: Option<i64>,
        serial: i64,
    },
}

#[derive(Clone, Debug, PartialEq)]
pub struct AuditEntry {
    pub action: String,
    pub by: Option<Role>,
    pub reason: Option<String>,
    /// UTC, as SQLite writes it.
    pub created_at: String,
}

/// An order as checkout sees it.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct BillState {
    pub order_id: String,
    pub status: OrderStatus,
    pub table_id: Option<String>,
    pub discount: Option<Discount>,
    /// Frozen when checkout starts; `None` while the order is a cart.
    pub quote: Option<Quote>,
    /// `None` while the order is a cart.
    pub bill: Option<Bill>,
    /// Whether the frozen VAT is inside the prices. `None` while the order is a cart.
    pub vat_included: Option<bool>,
}

impl Store {
    /// The cart of a table, or of the counter when `table_id` is `None`. Made on first use.
    pub fn draft_for(&mut self, table_id: Option<&str>) -> Result<String> {
        let tx = self.conn.transaction()?;
        let found: Option<String> = tx
            .query_row(
                "SELECT id FROM orders WHERE status = 'draft' AND COALESCE(table_id, '') = COALESCE(?1, '')",
                [table_id],
                |r| r.get(0),
            )
            .optional()?;
        let id = match found {
            Some(id) => id,
            None => {
                let id = new_id(&tx)?;
                tx.execute("INSERT INTO orders (id, status, table_id) VALUES (?1, 'draft', ?2)", params![id, table_id])?;
                id
            }
        };
        tx.commit()?;
        Ok(id)
    }

    /// Adds a line, or adds to the quantity of an identical line (same item, options and note).
    /// Returns the line's id.
    pub fn add_line(&mut self, order_id: &str, line: &NewLine) -> Result<String> {
        if line.quantity == 0 {
            return Err(StoreError::Invalid("quantity must be at least 1".into()));
        }
        if line.unit_price < Satang::ZERO {
            return Err(StoreError::Invalid("unit price cannot be negative".into()));
        }
        let tx = self.conn.transaction()?;
        require(&tx, order_id, OrderStatus::Draft, Rejection::NotDraft)?;
        let options = serde_json::to_string(&line.options).expect("options serialize");
        let unit_total = (line.unit_price + line.options.iter().map(|o| Satang::from_baht(o.price_delta)).sum()).max(Satang::ZERO);
        let same: Option<(String, u32)> = tx
            .query_row(
                "SELECT id, quantity FROM order_items
                 WHERE order_id = ?1 AND menu_id IS ?2 AND menu_name = ?3 AND unit_price_satang = ?4
                   AND selected_options = ?5 AND note IS ?6",
                params![order_id, line.menu_id, line.name, line.unit_price.0, options, line.note],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .optional()?;
        let id = match same {
            Some((id, quantity)) => {
                let q = quantity + line.quantity;
                tx.execute(
                    "UPDATE order_items SET quantity = ?2, item_total_satang = ?3 WHERE id = ?1",
                    params![id, q, unit_total.0 * q as i64],
                )?;
                id
            }
            None => {
                let id = new_id(&tx)?;
                tx.execute(
                    "INSERT INTO order_items (id, order_id, menu_id, menu_name, unit_price_satang, quantity,
                                              selected_options, item_total_satang, note)
                     VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
                    params![
                        id,
                        order_id,
                        line.menu_id,
                        line.name,
                        line.unit_price.0,
                        line.quantity,
                        options,
                        unit_total.0 * line.quantity as i64,
                        line.note
                    ],
                )?;
                id
            }
        };
        touch(&tx, order_id)?;
        tx.commit()?;
        Ok(id)
    }

    /// Adds `quantity` of a menu with the chosen options. Names and prices come from the menu as it
    /// is now, never from the caller; the choices must follow the menu's option rules.
    pub fn add_menu_line(&mut self, order_id: &str, menu_id: &str, option_ids: &[String], quantity: u32, note: Option<&str>) -> Result<String> {
        let menu = self.menu(menu_id)?.filter(|m| m.available).ok_or(Rejection::NotOnSale)?;
        let groups = self.menu_options(menu_id)?;
        let known: std::collections::HashSet<&str> = groups.iter().flat_map(|g| g.items.iter().map(|i| i.id.as_str())).collect();
        if option_ids.iter().any(|id| !known.contains(id.as_str())) {
            return Err(Rejection::UnknownOption.into());
        }
        let mut options = vec![];
        for g in &groups {
            let chosen: Vec<_> = g.items.iter().filter(|i| option_ids.contains(&i.id)).collect();
            if g.required && chosen.is_empty() {
                return Err(Rejection::MissingChoice(g.name.clone()).into());
            }
            if !g.multiple && chosen.len() > 1 {
                return Err(Rejection::TooManyChoices(g.name.clone()).into());
            }
            options.extend(chosen.into_iter().map(|i| SelectedOption {
                group_id: g.id.clone(),
                group_name: g.name.clone(),
                item_id: i.id.clone(),
                item_name: i.name.clone(),
                price_delta: i.price_delta.0 as f64 / 100.0,
            }));
        }
        let note = note.map(str::trim).filter(|n| !n.is_empty()).map(str::to_string);
        self.add_line(order_id, &NewLine { menu_id: Some(menu.id), name: menu.name, unit_price: menu.price, options, quantity, note })
    }

    /// Adds an amount typed on the keypad, as "ยอดกรอกเอง" with the note under it (design T02).
    pub fn add_custom_line(&mut self, order_id: &str, amount: Satang, note: Option<&str>) -> Result<String> {
        if amount.0 <= 0 {
            return Err(StoreError::Invalid("the amount must be more than zero".into()));
        }
        let note = note.map(str::trim).filter(|n| !n.is_empty()).map(str::to_string);
        self.add_line(order_id, &NewLine { menu_id: None, name: "ยอดกรอกเอง".into(), unit_price: amount, options: vec![], quantity: 1, note })
    }

    /// Sets one line's quantity. Zero removes the line. Other lines of the same menu are untouched.
    pub fn set_quantity(&mut self, order_id: &str, line_id: &str, quantity: u32) -> Result<()> {
        let tx = self.conn.transaction()?;
        require(&tx, order_id, OrderStatus::Draft, Rejection::NotDraft)?;
        let changed = if quantity == 0 {
            tx.execute("DELETE FROM order_items WHERE id = ?1 AND order_id = ?2", params![line_id, order_id])?
        } else {
            tx.execute(
                "UPDATE order_items SET quantity = ?3, item_total_satang = (item_total_satang / quantity) * ?3
                 WHERE id = ?1 AND order_id = ?2",
                params![line_id, order_id, quantity],
            )?
        };
        if changed == 0 {
            return Err(Rejection::UnknownLine.into());
        }
        touch(&tx, order_id)?;
        tx.commit()?;
        Ok(())
    }

    pub fn set_discount(&mut self, order_id: &str, discount: Option<Discount>) -> Result<()> {
        let tx = self.conn.transaction()?;
        require(&tx, order_id, OrderStatus::Draft, Rejection::NotDraft)?;
        let (kind, value) = match discount {
            None => (None, None),
            Some(Discount::Percent(r)) => (Some("percent"), Some(r.0 as i64)),
            Some(Discount::Fixed(s)) => (Some("fixed"), Some(s.0)),
        };
        tx.execute(
            "UPDATE orders SET discount_kind = ?2, discount_value = ?3 WHERE id = ?1",
            params![order_id, kind, value],
        )?;
        touch(&tx, order_id)?;
        tx.commit()?;
        Ok(())
    }

    /// Freezes the cart's quote with today's settings and opens the bill for payment, paid in one
    /// go (`SplitPlan::Whole`). A bill that comes to zero is paid at once.
    pub fn start_checkout(&mut self, order_id: &str, settings: PricingSettings) -> Result<Quote> {
        let tx = self.conn.transaction()?;
        let head = require(&tx, order_id, OrderStatus::Draft, Rejection::NotDraft)?;
        let lines = cart_lines(&tx, order_id)?;
        if lines.is_empty() {
            return Err(Rejection::EmptyCart.into());
        }
        if let Some(table) = &head.table_id {
            let busy: Option<String> = tx
                .query_row(
                    "SELECT o.id FROM tables t JOIN orders o ON o.id = t.current_order_id
                     WHERE t.id = ?1 AND o.status = 'open' AND o.id != ?2",
                    params![table, order_id],
                    |r| r.get(0),
                )
                .optional()?;
            if busy.is_some() {
                return Err(Rejection::TableBusy.into());
            }
        }
        let q = quote(&lines, head.discount, settings);
        tx.execute(
            "UPDATE orders SET status = 'open', subtotal_satang = ?2, discount_satang = ?3, service_charge_satang = ?4,
                    vat_satang = ?5, total_satang = ?6, vat_included = ?7, split_people = NULL, split_by_units = 0,
                    updated_at = datetime('now')
             WHERE id = ?1",
            params![
                order_id,
                q.subtotal.0,
                q.discount.0,
                q.service_charge.0,
                q.vat.0,
                q.total.0,
                matches!(settings.vat, Vat::Included(_))
            ],
        )?;
        if let Some(table) = &head.table_id {
            tx.execute(
                "UPDATE tables SET status = 'occupied', current_order_id = ?2 WHERE id = ?1",
                params![table, order_id],
            )?;
        }
        settle(&tx, order_id)?;
        tx.commit()?;
        Ok(q)
    }

    /// Reopens the cart for editing. Refused once any payment is pending or completed.
    pub fn back_to_cart(&mut self, order_id: &str) -> Result<()> {
        let tx = self.conn.transaction()?;
        let head = require(&tx, order_id, OrderStatus::Open, Rejection::NotOpen)?;
        if !load_bill(&tx, order_id, &head)?.reservations.is_empty() {
            return Err(Rejection::PaymentsActive.into());
        }
        let existing_draft: Option<String> = tx
            .query_row(
                "SELECT id FROM orders WHERE status = 'draft' AND COALESCE(table_id, '') = COALESCE(?1, '') AND id != ?2",
                params![head.table_id, order_id],
                |r| r.get(0),
            )
            .optional()?;
        if let Some(draft_id) = existing_draft {
            let items: i64 = tx.query_row("SELECT COUNT(*) FROM order_items WHERE order_id = ?1", [&draft_id], |r| r.get(0))?;
            if items > 0 {
                return Err(Rejection::DraftExists.into());
            }
            tx.execute("DELETE FROM orders WHERE id = ?1", [&draft_id])?;
        }
        tx.execute(
            "UPDATE orders SET status = 'draft', subtotal_satang = NULL, discount_satang = NULL,
                    service_charge_satang = NULL, vat_satang = NULL, total_satang = NULL, vat_included = NULL,
                    split_people = NULL, split_by_units = 0, updated_at = datetime('now')
             WHERE id = ?1",
            [order_id],
        )?;
        free_table(&tx, order_id)?;
        tx.commit()?;
        Ok(())
    }

    /// Changes how the bill is split. Refused once any payment is pending or completed.
    pub fn set_plan(&mut self, order_id: &str, plan: SplitPlan) -> Result<()> {
        let tx = self.conn.transaction()?;
        let head = require(&tx, order_id, OrderStatus::Open, Rejection::NotOpen)?;
        if !load_bill(&tx, order_id, &head)?.reservations.is_empty() {
            return Err(Rejection::PaymentsActive.into());
        }
        let (people, by_units) = match plan {
            SplitPlan::Whole => (None, false),
            SplitPlan::Equal { people } => (Some(people.get()), false),
            SplitPlan::ByUnits => (None, true),
        };
        tx.execute(
            "UPDATE orders SET split_people = ?2, split_by_units = ?3, updated_at = datetime('now') WHERE id = ?1",
            params![order_id, people, by_units],
        )?;
        tx.commit()?;
        Ok(())
    }

    /// Updates discount and recomputes quote on an open bill with no active payments, preserving split plan.
    pub fn set_open_discount(&mut self, order_id: &str, discount: Option<Discount>, settings: PricingSettings) -> Result<Quote> {
        let tx = self.conn.transaction()?;
        let head = require(&tx, order_id, OrderStatus::Open, Rejection::NotOpen)?;
        if !load_bill(&tx, order_id, &head)?.reservations.is_empty() {
            return Err(Rejection::PaymentsActive.into());
        }
        let lines = cart_lines(&tx, order_id)?;
        if lines.is_empty() {
            return Err(Rejection::EmptyCart.into());
        }
        let (kind, value) = match discount {
            None => (None, None),
            Some(Discount::Percent(r)) => (Some("percent"), Some(r.0 as i64)),
            Some(Discount::Fixed(s)) => (Some("fixed"), Some(s.0)),
        };
        let q = quote(&lines, discount, settings);
        tx.execute(
            "UPDATE orders SET discount_kind = ?2, discount_value = ?3, subtotal_satang = ?4, discount_satang = ?5,
                    service_charge_satang = ?6, vat_satang = ?7, total_satang = ?8, vat_included = ?9,
                    updated_at = datetime('now')
             WHERE id = ?1",
            params![
                order_id,
                kind,
                value,
                q.subtotal.0,
                q.discount.0,
                q.service_charge.0,
                q.vat.0,
                q.total.0,
                matches!(settings.vat, Vat::Included(_))
            ],
        )?;
        settle(&tx, order_id)?;
        tx.commit()?;
        Ok(q)
    }

    /// Takes a payment for `target`. Its amount comes from the bill, never from the caller.
    /// Returns the payment's id.
    pub fn pay(&mut self, order_id: &str, target: &PayTarget, details: &PaymentDetails, cashier: Option<Role>) -> Result<String> {
        self.pay_expecting(order_id, target, None, details, cashier)
    }

    /// Like `pay`, but refuses with `Rejection::AmountChanged` if `expected` does not match the
    /// current target amount, and allocates a QR serial inside the transaction when `serial == 0`.
    pub fn pay_expecting(
        &mut self,
        order_id: &str,
        target: &PayTarget,
        expected: Option<Satang>,
        details: &PaymentDetails,
        cashier: Option<Role>,
    ) -> Result<String> {
        let tx = self.conn.transaction()?;
        let head = require(&tx, order_id, OrderStatus::Open, Rejection::NotOpen)?;
        let bill = load_bill(&tx, order_id, &head)?;
        let amount = bill.amount_for(target)?;
        if expected.is_some_and(|want| want != amount) {
            return Err(Rejection::AmountChanged.into());
        }
        let mut details = details.clone();
        match &mut details {
            PaymentDetails::PromptPay { serial, .. } | PaymentDetails::Lightning { serial, .. } if *serial == 0 => {
                *serial = super::settings::next_serial_in(&tx)?;
            }
            _ => {}
        }
        let quote = head.quote.expect("an open order has a quote");
        let share = |part: Satang| Satang(if bill.total.0 == 0 { 0 } else { div_round_half_up(part.0 as i128 * amount.0 as i128, bill.total.0 as i128) });
        let (person, units) = match target {
            PayTarget::Remaining => (None, None),
            PayTarget::Person(i) => (Some(*i), None),
            PayTarget::Units(us) => (None, Some(serde_json::to_string(us).expect("units serialize"))),
        };
        let status = match details {
            PaymentDetails::Cash => TransactionStatus::Completed,
            _ => TransactionStatus::Pending,
        };
        let id = new_id(&tx)?;
        tx.execute(
            "INSERT INTO transactions (id, order_id, payment_method, amount_satang, discount_satang, service_charge_satang,
                                       vat_satang, vat_included, status, cashier_id, split_person, split_units)
             VALUES (?1, ?2, 'cash', ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)",
            params![
                id,
                order_id,
                amount.0,
                share(quote.discount).0,
                share(quote.service_charge).0,
                share(quote.vat).0,
                head.vat_included,
                status.as_str(),
                cashier.map(Role::as_str),
                person,
                units
            ],
        )?;
        write_method(&tx, &id, &details)?;
        settle(&tx, order_id)?;
        tx.commit()?;
        Ok(id)
    }

    /// Marks a pending payment as received. Confirming a completed payment again changes nothing,
    /// so a manual check and an automatic one can both fire. Returns the order's status after.
    pub fn confirm(&mut self, payment_id: &str, preimage: Option<&str>) -> Result<OrderStatus> {
        let tx = self.conn.transaction()?;
        let (order_id, status) = payment(&tx, payment_id)?;
        match status {
            TransactionStatus::Completed => {}
            TransactionStatus::Pending => {
                tx.execute(
                    "UPDATE transactions SET status = 'completed', lightning_preimage = COALESCE(?2, lightning_preimage)
                     WHERE id = ?1",
                    params![payment_id, preimage],
                )?;
                settle(&tx, &order_id)?;
            }
            _ => return Err(Rejection::NotPending.into()),
        }
        let status = order_head(&tx, &order_id)?.status;
        tx.commit()?;
        Ok(status)
    }

    /// Gives up on a pending payment. Its person or units can be paid again.
    pub fn cancel(&mut self, payment_id: &str, reason: &str) -> Result<()> {
        let tx = self.conn.transaction()?;
        if payment(&tx, payment_id)?.1 != TransactionStatus::Pending {
            return Err(Rejection::NotPending.into());
        }
        tx.execute(
            "UPDATE transactions SET status = 'cancelled', void_reason = ?2 WHERE id = ?1",
            params![payment_id, reason],
        )?;
        tx.commit()?;
        Ok(())
    }

    /// Takes a bill out of the sales after money changed hands. Completed payments become voided and
    /// pending ones cancelled, so a slip shown later cannot revive it. The rows stay for the history;
    /// the reason and who did it go to the audit log.
    pub fn void_bill(&mut self, order_id: &str, reason: &str, by: Role) -> Result<()> {
        let reason = reason.trim();
        if reason.is_empty() {
            return Err(Rejection::ReasonRequired.into());
        }
        let tx = self.conn.transaction()?;
        if !matches!(order_head(&tx, order_id)?.status, OrderStatus::Open | OrderStatus::Paid) {
            return Err(Rejection::NotVoidable.into());
        }
        tx.execute(
            "UPDATE transactions SET status = CASE status WHEN 'completed' THEN 'voided' ELSE 'cancelled' END, void_reason = ?2
             WHERE order_id = ?1 AND status IN ('pending', 'completed')",
            params![order_id, reason],
        )?;
        tx.execute("UPDATE orders SET status = 'voided', updated_at = datetime('now') WHERE id = ?1", [order_id])?;
        free_table(&tx, order_id)?;
        let id = new_id(&tx)?;
        tx.execute(
            "INSERT INTO audit_logs (id, entity_type, entity_id, action, performed_by, reason) VALUES (?1, 'order', ?2, 'void', ?3, ?4)",
            params![id, order_id, by.as_str(), reason],
        )?;
        tx.commit()?;
        Ok(())
    }

    /// What was done to a bill after the fact, oldest first.
    pub fn audit_of(&self, entity_id: &str) -> Result<Vec<AuditEntry>> {
        let mut st = self.conn.prepare(
            "SELECT action, performed_by, reason, created_at FROM audit_logs WHERE entity_id = ?1 ORDER BY created_at, rowid",
        )?;
        let rows = st.query_map([entity_id], |r| {
            Ok(AuditEntry {
                action: r.get(0)?,
                by: r.get::<_, Option<String>>(1)?.as_deref().and_then(Role::parse),
                reason: r.get(2)?,
                created_at: r.get(3)?,
            })
        })?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// Expires every pending payment whose deadline is at or before `now` (Unix seconds).
    /// Returns their ids.
    pub fn expire_overdue(&mut self, now: i64) -> Result<Vec<String>> {
        let mut st = self.conn.prepare(
            "UPDATE transactions SET status = 'expired'
             WHERE status = 'pending' AND expires_at IS NOT NULL AND expires_at <= ?1 RETURNING id",
        )?;
        Ok(st.query_map([now], |r| r.get(0))?.collect::<rusqlite::Result<_>>()?)
    }

    pub fn bill_state(&self, order_id: &str) -> Result<BillState> {
        let head = order_head(&self.conn, order_id)?;
        let bill = match head.status {
            OrderStatus::Open | OrderStatus::Paid if head.quote.is_some() => Some(load_bill(&self.conn, order_id, &head)?),
            _ => None,
        };
        Ok(BillState {
            order_id: order_id.to_string(),
            status: head.status,
            table_id: head.table_id,
            discount: head.discount,
            quote: head.quote,
            bill,
            vat_included: head.vat_included,
        })
    }

    /// Which person or units a payment covers, and when it expires (Unix seconds).
    pub fn payment_target(&self, payment_id: &str) -> Result<(Option<u32>, Vec<u32>, Option<i64>)> {
        let row: Option<(Option<u32>, Option<String>, Option<i64>)> = self
            .conn
            .query_row("SELECT split_person, split_units, expires_at FROM transactions WHERE id = ?1", [payment_id], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))
            .optional()?;
        let Some((person, units, expires)) = row else { return Err(Rejection::UnknownPayment.into()) };
        let units = units.and_then(|u| serde_json::from_str(&u).ok()).unwrap_or_default();
        Ok((person, units, expires))
    }

    /// Bills that are open for payment, oldest first, so none is forgotten after a restart.
    pub fn open_bills(&self) -> Result<Vec<String>> {
        let mut st = self.conn.prepare("SELECT id FROM orders WHERE status = 'open' ORDER BY created_at, rowid")?;
        Ok(st.query_map([], |r| r.get(0))?.collect::<rusqlite::Result<_>>()?)
    }
}

impl From<Rejection> for StoreError {
    fn from(r: Rejection) -> Self {
        StoreError::Rejected(r)
    }
}

struct Head {
    status: OrderStatus,
    table_id: Option<String>,
    discount: Option<Discount>,
    quote: Option<Quote>,
    vat_included: Option<bool>,
    plan: SplitPlan,
}

fn order_head(conn: &Connection, order_id: &str) -> Result<Head> {
    type Row = (
        String,
        Option<String>,
        Option<String>,
        Option<i64>,
        [Option<i64>; 5],
        Option<bool>,
        Option<u32>,
        bool,
    );
    let row: Option<Row> = conn
        .query_row(
            "SELECT status, table_id, discount_kind, discount_value, subtotal_satang, discount_satang,
                    service_charge_satang, vat_satang, total_satang, vat_included, split_people, split_by_units
             FROM orders WHERE id = ?1",
            [order_id],
            |r| {
                Ok((
                    r.get(0)?,
                    r.get(1)?,
                    r.get(2)?,
                    r.get(3)?,
                    [r.get(4)?, r.get(5)?, r.get(6)?, r.get(7)?, r.get(8)?],
                    r.get(9)?,
                    r.get(10)?,
                    r.get(11)?,
                ))
            },
        )
        .optional()?;
    let Some((status, table_id, kind, value, q, vat_included, people, by_units)) = row else {
        return Err(StoreError::Invalid(format!("no order {order_id}")));
    };
    let discount = match (kind.as_deref(), value) {
        (Some("percent"), Some(v)) => Some(Discount::Percent(Rate(v as u32))),
        (Some("fixed"), Some(v)) => Some(Discount::Fixed(Satang(v))),
        _ => None,
    };
    let quote = match q {
        [Some(subtotal), Some(discount), Some(service_charge), Some(vat), Some(total)] => Some(Quote {
            subtotal: Satang(subtotal),
            discount: Satang(discount),
            service_charge: Satang(service_charge),
            vat: Satang(vat),
            total: Satang(total),
        }),
        _ => None,
    };
    let plan = match (people.and_then(NonZeroU32::new), by_units) {
        (_, true) => SplitPlan::ByUnits,
        (Some(people), false) => SplitPlan::Equal { people },
        (None, false) => SplitPlan::Whole,
    };
    Ok(Head {
        status: parse_enum("orders", "status", status, OrderStatus::parse)?,
        table_id,
        discount,
        quote,
        vat_included,
        plan,
    })
}

fn require(conn: &Connection, order_id: &str, status: OrderStatus, otherwise: Rejection) -> Result<Head> {
    let head = order_head(conn, order_id)?;
    if head.status != status {
        return Err(otherwise.into());
    }
    Ok(head)
}

fn cart_lines(conn: &Connection, order_id: &str) -> Result<Vec<CartLine>> {
    let mut st = conn.prepare(
        "SELECT unit_price_satang, quantity, selected_options FROM order_items WHERE order_id = ?1 ORDER BY rowid",
    )?;
    let rows = st
        .query_map([order_id], |r| Ok((r.get::<_, i64>(0)?, r.get::<_, u32>(1)?, r.get::<_, Option<String>>(2)?)))?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    rows.into_iter()
        .map(|(unit, quantity, options)| {
            let options: Vec<SelectedOption> = match options.as_deref() {
                None | Some("") => vec![],
                Some(json) => serde_json::from_str(json)
                    .map_err(|e| StoreError::Invalid(format!("order_items.selected_options: {e}")))?,
            };
            Ok(CartLine {
                unit_price: Satang(unit),
                quantity,
                option_deltas: options.iter().map(|o| Satang::from_baht(o.price_delta)).collect(),
            })
        })
        .collect()
}

fn load_bill(conn: &Connection, order_id: &str, head: &Head) -> Result<Bill> {
    let total = head.quote.map(|q| q.total).unwrap_or_default();
    let mut st = conn.prepare(
        "SELECT id, status, amount_satang, split_person, split_units FROM transactions
         WHERE order_id = ?1 AND status IN ('pending', 'completed') ORDER BY created_at, rowid",
    )?;
    let rows = st
        .query_map([order_id], |r| {
            Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?, r.get::<_, i64>(2)?, r.get::<_, Option<u32>>(3)?, r.get::<_, Option<String>>(4)?))
        })?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    let reservations = rows
        .into_iter()
        .map(|(payment_id, status, amount, person, units)| {
            let target = match (person, units) {
                (Some(i), _) => PayTarget::Person(i),
                (None, Some(json)) => PayTarget::Units(
                    serde_json::from_str(&json).map_err(|e| StoreError::Invalid(format!("transactions.split_units: {e}")))?,
                ),
                (None, None) => PayTarget::Remaining,
            };
            Ok(Reservation {
                payment_id,
                state: if status == "completed" { ReservationState::Completed } else { ReservationState::Pending },
                amount: Satang(amount),
                target,
            })
        })
        .collect::<Result<_>>()?;
    Ok(Bill::new(total, &cart_lines(conn, order_id)?, head.plan, reservations))
}

fn payment(conn: &Connection, payment_id: &str) -> Result<(String, TransactionStatus)> {
    let row: Option<(Option<String>, String)> = conn
        .query_row("SELECT order_id, status FROM transactions WHERE id = ?1", [payment_id], |r| Ok((r.get(0)?, r.get(1)?)))
        .optional()?;
    let Some((Some(order_id), status)) = row else { return Err(Rejection::UnknownPayment.into()) };
    Ok((order_id, parse_enum("transactions", "status", status, TransactionStatus::parse)?))
}

/// The method-specific columns of a payment. Switching method rewrites all of them.
#[derive(Default)]
struct MethodColumns<'a> {
    amount_sat: Option<i64>,
    btc_rate_thb: Option<f64>,
    invoice: Option<&'a str>,
    verify_url: Option<&'a str>,
    promptpay_ref: Option<&'a str>,
    serial: Option<i64>,
    expires_at: Option<i64>,
}

fn write_method(conn: &Connection, payment_id: &str, details: &PaymentDetails) -> Result<()> {
    let (method, c) = match details {
        PaymentDetails::Cash => ("cash", MethodColumns::default()),
        PaymentDetails::PromptPay { payload, serial } => {
            ("promptpay", MethodColumns { promptpay_ref: Some(payload), serial: Some(*serial), ..Default::default() })
        }
        PaymentDetails::Lightning { invoice, verify_url, amount_sat, btc_rate_thb, expires_at, serial } => (
            "lightning",
            MethodColumns {
                amount_sat: Some(*amount_sat),
                btc_rate_thb: Some(*btc_rate_thb),
                invoice: Some(invoice),
                verify_url: verify_url.as_deref(),
                serial: Some(*serial),
                expires_at: *expires_at,
                ..Default::default()
            },
        ),
    };
    conn.execute(
        "UPDATE transactions SET payment_method = ?2, amount_sat = ?3, btc_rate_thb = ?4, lightning_invoice = ?5,
                lightning_verify_url = ?6, promptpay_ref = ?7, serial_number = ?8, expires_at = ?9
         WHERE id = ?1",
        params![payment_id, method, c.amount_sat, c.btc_rate_thb, c.invoice, c.verify_url, c.promptpay_ref, c.serial, c.expires_at],
    )?;
    Ok(())
}

/// Marks the order paid and frees its table when completed payments cover the bill exactly.
fn settle(conn: &Connection, order_id: &str) -> Result<()> {
    let head = order_head(conn, order_id)?;
    if head.status == OrderStatus::Open && load_bill(conn, order_id, &head)?.is_settled() {
        conn.execute("UPDATE orders SET status = 'paid', updated_at = datetime('now') WHERE id = ?1", [order_id])?;
        free_table(conn, order_id)?;
    }
    Ok(())
}

fn free_table(conn: &Connection, order_id: &str) -> Result<()> {
    conn.execute(
        "UPDATE tables SET status = 'available', current_order_id = NULL WHERE current_order_id = ?1",
        [order_id],
    )?;
    Ok(())
}

fn touch(conn: &Connection, order_id: &str) -> Result<()> {
    conn.execute("UPDATE orders SET updated_at = datetime('now') WHERE id = ?1", [order_id])?;
    Ok(())
}

fn new_id(conn: &Connection) -> Result<String> {
    Ok(conn.query_row(
        "SELECT lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' ||
                substr('89ab', 1 + abs(random()) % 4, 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))",
        [],
        |r| r.get(0),
    )?)
}
