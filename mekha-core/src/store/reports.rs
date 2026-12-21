//! The dashboard's numbers. Every figure counts completed payments on Bangkok days, so the
//! summary, the method breakdown, the daily bars and the best sellers all add up to the same money.

use rusqlite::ToSql;

use super::sales::BANGKOK_DATE;
use super::{Result, Store, parse_enum};
use crate::date::{DateRange, Day};
use crate::model::{PaymentMethod, StaffId};
use crate::money::Satang;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Summary {
    pub total: Satang,
    /// Payments.
    pub count: u32,
    /// Bills with at least one of those payments. A bill split three ways is one bill.
    pub bills: u32,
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

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct HourlyRevenue {
    /// Bangkok hour, 0 to 23.
    pub hour: u8,
    pub total: Satang,
}

/// Which completed payments a report counts, besides its dates.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Sales {
    /// All methods when empty.
    pub methods: Vec<PaymentMethod>,
    /// Everyone's when `None`.
    pub cashier: Option<StaffId>,
}

impl Sales {
    pub fn of(methods: &[PaymentMethod]) -> Self {
        Sales { methods: methods.to_vec(), cashier: None }
    }
}

/// `status = 'completed'` in the range, and of the given methods and cashier.
fn completed_in(range: DateRange, sales: &Sales) -> (String, Vec<Box<dyn ToSql>>) {
    let mut sql = format!("status = 'completed' AND {BANGKOK_DATE} BETWEEN ?1 AND ?2");
    let mut args: Vec<Box<dyn ToSql>> = vec![Box::new(range.from.to_string()), Box::new(range.to.to_string())];
    if !sales.methods.is_empty() {
        let marks: Vec<String> = (0..sales.methods.len()).map(|i| format!("?{}", i + 3)).collect();
        sql += &format!(" AND payment_method IN ({})", marks.join(", "));
        args.extend(sales.methods.iter().map(|m| Box::new(m.as_str()) as Box<dyn ToSql>));
    }
    if let Some(c) = &sales.cashier {
        sql += &format!(" AND cashier_id = ?{}", args.len() + 1);
        args.push(Box::new(c.0.clone()));
    }
    (sql, args)
}

fn refs(args: &[Box<dyn ToSql>]) -> Vec<&dyn ToSql> {
    args.iter().map(|a| a.as_ref()).collect()
}

impl Store {
    pub fn sales_summary(&self, range: DateRange, sales: &Sales) -> Result<Summary> {
        let (cond, args) = completed_in(range, sales);
        Ok(self.conn.query_row(
            &format!("SELECT COALESCE(SUM(amount_satang), 0), COUNT(*), COUNT(DISTINCT COALESCE(order_id, id)) FROM transactions WHERE {cond}"),
            refs(&args).as_slice(),
            |r| Ok(Summary { total: Satang(r.get(0)?), count: r.get(1)?, bills: r.get(2)? }),
        )?)
    }

    /// Every method, whatever `sales.methods` holds.
    pub fn method_breakdown(&self, range: DateRange, sales: &Sales) -> Result<Vec<MethodTotal>> {
        let (cond, args) = completed_in(range, &Sales { methods: vec![], cashier: sales.cashier.clone() });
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

    /// Days with sales only. A caller drawing bars fills the quiet days.
    pub fn daily_revenue(&self, range: DateRange, sales: &Sales) -> Result<Vec<DailyRevenue>> {
        let (cond, args) = completed_in(range, sales);
        let mut st = self.conn.prepare(&format!(
            "SELECT {BANGKOK_DATE}, SUM(amount_satang), COUNT(*) FROM transactions WHERE {cond}
             GROUP BY {BANGKOK_DATE} ORDER BY {BANGKOK_DATE}"
        ))?;
        Ok(st
            .query_map(refs(&args).as_slice(), |r| Ok(DailyRevenue { date: r.get(0)?, total: Satang(r.get(1)?), count: r.get(2)? }))?
            .collect::<rusqlite::Result<_>>()?)
    }

    /// Hours of one Bangkok day that had sales.
    pub fn hourly_revenue(&self, day: Day, sales: &Sales) -> Result<Vec<HourlyRevenue>> {
        let (cond, args) = completed_in(DateRange { from: day, to: day }, sales);
        let mut st = self.conn.prepare(&format!(
            "SELECT CAST(strftime('%H', created_at, '+7 hours') AS INTEGER) AS h, SUM(amount_satang) FROM transactions
             WHERE {cond} GROUP BY h ORDER BY h"
        ))?;
        Ok(st
            .query_map(refs(&args).as_slice(), |r| Ok(HourlyRevenue { hour: r.get(0)?, total: Satang(r.get(1)?) }))?
            .collect::<rusqlite::Result<_>>()?)
    }

    /// Best sellers, most units first, counting only the money the filter covers. A paid bill
    /// counts in proportion to its payments that fall in the range and methods: a bill paid half
    /// in cash and half by PromptPay gives each method half its units and half its money. So the
    /// best sellers' revenue adds up to `sales_summary` for the same filter.
    pub fn top_items(&self, range: DateRange, sales: &Sales, limit: u32) -> Result<Vec<TopItem>> {
        let (cond, args) = completed_in(range, sales);
        let mut st = self.conn.prepare(&format!(
            "WITH counted AS (
                 SELECT order_id, SUM(amount_satang) AS got FROM transactions
                 WHERE {cond} GROUP BY order_id
             ), received AS (
                 SELECT t.order_id, MAX(COALESCE(o.total_satang, 0), SUM(t.amount_satang)) AS got
                 FROM transactions t
                 JOIN orders o ON o.id = t.order_id
                 WHERE t.status = 'completed' AND t.order_id IN (SELECT order_id FROM counted)
                 GROUP BY t.order_id
             ), listed AS (
                 SELECT order_id, SUM(item_total_satang) AS listed FROM order_items
                 WHERE order_id IN (SELECT order_id FROM counted) GROUP BY order_id
             )
             SELECT oi.menu_id, COALESCE(MAX(m.name), MAX(oi.menu_name)),
                    SUM(oi.quantity * 1.0 * c.got / NULLIF(r.got, 0)) AS units,
                    COALESCE(SUM(CAST(ROUND(oi.item_total_satang * 1.0 * c.got / NULLIF(l.listed, 0)) AS INTEGER)), 0) AS rev
             FROM order_items oi
             JOIN counted c ON c.order_id = oi.order_id
             JOIN received r ON r.order_id = oi.order_id
             JOIN listed l ON l.order_id = oi.order_id
             LEFT JOIN menus m ON m.id = oi.menu_id
             GROUP BY COALESCE(oi.menu_id, 'name:' || oi.menu_name)
             HAVING rev > 0 OR units > 0
             ORDER BY units DESC, rev DESC, 2
             LIMIT {limit}"
        ))?;
        Ok(st
            .query_map(refs(&args).as_slice(), |r| {
                let units: f64 = r.get::<_, Option<f64>>(2)?.unwrap_or(0.0);
                let qty = if units > 0.0 { (units.round() as u32).max(1) } else { 0 };
                Ok(TopItem { menu_id: r.get(0)?, name: r.get(1)?, quantity: qty, revenue: Satang(r.get(3)?) })
            })?
            .collect::<rusqlite::Result<_>>()?)
    }
}
