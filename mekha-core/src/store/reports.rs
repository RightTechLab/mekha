//! The dashboard's numbers. Every figure counts completed payments on Bangkok days, so the
//! summary, the method breakdown, the daily bars and the best sellers all add up to the same money.

use rusqlite::ToSql;

use super::sales::BANGKOK_DATE;
use super::{Result, Store, parse_enum};
use crate::date::DateRange;
use crate::model::PaymentMethod;
use crate::money::Satang;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Summary {
    pub total: Satang,
    pub count: u32,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct MethodTotal {
    pub method: PaymentMethod,
    pub total: Satang,
    pub count: u32,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct DailyRevenue {
    /// A Bangkok day, `YYYY-MM-DD`.
    pub date: String,
    pub total: Satang,
    pub count: u32,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TopItem {
    /// `None` for amounts typed on the keypad, grouped by their name.
    pub menu_id: Option<String>,
    /// The menu's current name.
    pub name: String,
    pub quantity: u32,
    /// The item's share of the money actually received for its bills, split by list price.
    pub revenue: Satang,
}

/// `status = 'completed'` in the range, and of one method if given. Parameters ?1 ?2 [?3].
fn completed_in(range: DateRange, method: Option<PaymentMethod>) -> (String, Vec<Box<dyn ToSql>>) {
    let mut sql = format!("status = 'completed' AND {BANGKOK_DATE} BETWEEN ?1 AND ?2");
    let mut args: Vec<Box<dyn ToSql>> = vec![Box::new(range.from.to_string()), Box::new(range.to.to_string())];
    if let Some(m) = method {
        sql += " AND payment_method = ?3";
        args.push(Box::new(m.as_str()));
    }
    (sql, args)
}

fn refs(args: &[Box<dyn ToSql>]) -> Vec<&dyn ToSql> {
    args.iter().map(|a| a.as_ref()).collect()
}

impl Store {
    pub fn sales_summary(&self, range: DateRange, method: Option<PaymentMethod>) -> Result<Summary> {
        let (cond, args) = completed_in(range, method);
        Ok(self.conn.query_row(
            &format!("SELECT COALESCE(SUM(amount_satang), 0), COUNT(*) FROM transactions WHERE {cond}"),
            refs(&args).as_slice(),
            |r| Ok(Summary { total: Satang(r.get(0)?), count: r.get(1)? }),
        )?)
    }

    pub fn method_breakdown(&self, range: DateRange) -> Result<Vec<MethodTotal>> {
        let (cond, args) = completed_in(range, None);
        let mut st = self.conn.prepare(&format!(
            "SELECT payment_method, SUM(amount_satang), COUNT(*) FROM transactions WHERE {cond}
             GROUP BY payment_method ORDER BY payment_method"
        ))?;
        let rows = st
            .query_map(refs(&args).as_slice(), |r| Ok((r.get::<_, String>(0)?, r.get(1)?, r.get(2)?)))?
            .collect::<rusqlite::Result<Vec<(String, i64, u32)>>>()?;
        rows.into_iter()
            .map(|(m, total, count)| {
                Ok(MethodTotal { method: parse_enum("transactions", "payment_method", m, PaymentMethod::parse)?, total: Satang(total), count })
            })
            .collect()
    }

    pub fn daily_revenue(&self, range: DateRange, method: Option<PaymentMethod>) -> Result<Vec<DailyRevenue>> {
        let (cond, args) = completed_in(range, method);
        let mut st = self.conn.prepare(&format!(
            "SELECT {BANGKOK_DATE}, SUM(amount_satang), COUNT(*) FROM transactions WHERE {cond}
             GROUP BY {BANGKOK_DATE} ORDER BY {BANGKOK_DATE}"
        ))?;
        Ok(st
            .query_map(refs(&args).as_slice(), |r| Ok(DailyRevenue { date: r.get(0)?, total: Satang(r.get(1)?), count: r.get(2)? }))?
            .collect::<rusqlite::Result<_>>()?)
    }

    /// Best sellers among paid bills with a completed payment in the range (of `method`, if given),
    /// most units first.
    pub fn top_items(&self, range: DateRange, method: Option<PaymentMethod>, limit: u32) -> Result<Vec<TopItem>> {
        let (cond, args) = completed_in(range, method);
        let mut st = self.conn.prepare(&format!(
            "WITH bills AS (
                 SELECT id FROM orders WHERE status = 'paid'
                   AND id IN (SELECT order_id FROM transactions WHERE {cond})
             ), received AS (
                 SELECT order_id, SUM(amount_satang) AS got FROM transactions
                 WHERE status = 'completed' AND order_id IN (SELECT id FROM bills) GROUP BY order_id
             ), listed AS (
                 SELECT order_id, SUM(item_total_satang) AS listed FROM order_items
                 WHERE order_id IN (SELECT id FROM bills) GROUP BY order_id
             )
             SELECT oi.menu_id, COALESCE(MAX(m.name), MAX(oi.menu_name)), SUM(oi.quantity),
                    COALESCE(SUM(CAST(ROUND(oi.item_total_satang * 1.0 * r.got / l.listed) AS INTEGER)), 0)
             FROM order_items oi
             JOIN received r ON r.order_id = oi.order_id
             JOIN listed l ON l.order_id = oi.order_id
             LEFT JOIN menus m ON m.id = oi.menu_id
             GROUP BY COALESCE(oi.menu_id, 'name:' || oi.menu_name)
             ORDER BY 3 DESC, 2
             LIMIT {limit}"
        ))?;
        Ok(st
            .query_map(refs(&args).as_slice(), |r| {
                Ok(TopItem { menu_id: r.get(0)?, name: r.get(1)?, quantity: r.get(2)?, revenue: Satang(r.get(3)?) })
            })?
            .collect::<rusqlite::Result<_>>()?)
    }
}
