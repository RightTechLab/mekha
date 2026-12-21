//! The dashboard and exports on the schema-v6 fixture, against what the Expo app's own queries
//! returned for the same ranges (tools/golden/legacy-reports.mjs). Counts must match exactly;
//! money may differ by the sub-satang amounts the old app stored (see P2); best-seller revenue is
//! deliberately different and is checked against money received instead.

use std::collections::BTreeMap;
use std::path::PathBuf;

use mekha_core::date::DateRange;
use mekha_core::export::{lightning_report_csv, transactions_csv};
use mekha_core::model::PaymentMethod;
use mekha_core::store::{Sales, Store, TransactionFilter};
use rusqlite::Connection;
use serde::Deserialize;

const FIXTURE: &str = concat!(env!("CARGO_MANIFEST_DIR"), "/tests/fixtures/legacy-v6.db");

#[derive(Deserialize)]
struct Case {
    days: u32,
    start: String,
    end: String,
    method: Option<String>,
    filtered: Money,
    breakdown: Option<Vec<MethodRow>>,
    top: Vec<TopRow>,
}

#[derive(Deserialize)]
struct Money {
    total: f64,
    count: u32,
}

#[derive(Deserialize)]
struct MethodRow {
    method: String,
    total: f64,
    count: u32,
}

#[derive(Deserialize)]
struct TopRow {
    menu_name: String,
    quantity: u32,
    revenue: f64,
}

fn migrated(name: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!("mekha-reports-{}-{name}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).unwrap();
    let path = dir.join("mekha.db");
    std::fs::copy(FIXTURE, &path).unwrap();
    path
}

fn cases() -> Vec<Case> {
    serde_json::from_str(include_str!("fixtures/legacy-v6-reports.json")).unwrap()
}

fn close(ours: i64, legacy: f64, count: u32, what: &str) {
    let diff = (ours as f64 - legacy * 100.0).abs();
    assert!(diff <= 0.5 * count as f64 + 1e-6, "{what}: {ours} satang vs legacy {legacy} (off {diff})");
}

#[test]
fn summary_breakdown_and_best_seller_counts_match_the_old_queries() {
    let store = Store::open(migrated("match")).unwrap();
    for c in cases() {
        let range = DateRange::parse(&c.start, &c.end).unwrap();
        let method = c.method.as_deref().map(|m| PaymentMethod::parse(m).unwrap());
        let label = format!("{} days, {:?}", c.days, c.method);

        let s = store.sales_summary(range, &Sales::of(method.as_slice())).unwrap();
        assert_eq!(s.count, c.filtered.count, "{label}: count");
        close(s.total.0, c.filtered.total, s.count, &label);

        if let Some(rows) = &c.breakdown {
            let ours = store.method_breakdown(range, &Sales::default()).unwrap();
            assert_eq!(ours.len(), rows.len(), "{label}: methods");
            for (o, l) in ours.iter().zip(rows) {
                assert_eq!((o.method.as_str(), o.count), (l.method.as_str(), l.count), "{label}");
                close(o.total.0, l.total, o.count, &label);
            }
        }

        let ours: BTreeMap<String, u32> = store.top_items(range, &Sales::of(method.as_slice()), 100).unwrap().into_iter().map(|t| (t.name, t.quantity)).collect();
        let legacy: BTreeMap<String, u32> = c.top.iter().map(|t| (t.menu_name.clone(), t.quantity)).collect();
        if method.is_none() {
            assert_eq!(ours, legacy, "{label}: units per menu");
        } else {
            // The old query gave a bill paid partly by this method all of its units.
            assert!(ours.iter().all(|(name, q)| *q <= legacy.get(name).copied().unwrap_or(0)), "{label}: never more than the old count");
        }
    }
}

#[test]
fn a_mixed_bill_shares_its_units_and_money_between_methods() {
    let store = Store::open(migrated("mixed")).unwrap();
    let c = cases().into_iter().find(|c| c.days == 30 && c.method.is_none()).unwrap();
    let range = DateRange::parse(&c.start, &c.end).unwrap();
    let units = |methods: &[PaymentMethod]| -> BTreeMap<String, f64> {
        store.top_items(range, &Sales::of(methods), 1_000).unwrap().into_iter().map(|t| (t.name, t.quantity as f64)).collect()
    };
    let all = units(&[]);
    let mut summed: BTreeMap<String, f64> = BTreeMap::new();
    let mut revenue = 0;
    for m in [PaymentMethod::Cash, PaymentMethod::PromptPay, PaymentMethod::Lightning] {
        for (name, q) in units(&[m]) {
            *summed.entry(name).or_default() += q;
        }
        let top: i64 = store.top_items(range, &Sales::of(&[m]), 1_000).unwrap().iter().map(|t| t.revenue.0).sum();
        let paid = store.sales_summary(range, &Sales::of(&[m])).unwrap();
        assert!((top - paid.total.0).abs() <= paid.count as i64, "{m:?}: best sellers {top} vs received {}", paid.total.0);
        revenue += top;
    }
    for (name, q) in &all {
        assert!((summed[name] - q).abs() <= 3.0, "{name}: methods add up to {} units, all methods {q}", summed[name]);
    }
    let whole: i64 = store.top_items(range, &Sales::default(), 1_000).unwrap().iter().map(|t| t.revenue.0).sum();
    assert!((revenue - whole).abs() <= 3, "{revenue} vs {whole}");
    let cash = store.sales_summary(range, &Sales::of(&[PaymentMethod::Cash])).unwrap();
    let both = store.sales_summary(range, &Sales::of(&[PaymentMethod::Cash, PaymentMethod::PromptPay])).unwrap();
    assert!(both.total > cash.total && both.bills <= both.count);
}

#[test]
fn best_seller_revenue_adds_up_to_the_money_received() {
    let path = migrated("revenue");
    let store = Store::open(&path).unwrap();
    let c = cases().into_iter().find(|c| c.days == 30 && c.method.is_none()).unwrap();
    let range = DateRange::parse(&c.start, &c.end).unwrap();
    let top = store.top_items(range, &Sales::default(), 1_000).unwrap();
    let ours: i64 = top.iter().map(|t| t.revenue.0).sum();
    let conn = Connection::open(&path).unwrap();
    let (received, rows): (i64, i64) = conn
        .query_row(
            "WITH bills AS (SELECT id FROM orders WHERE status = 'paid' AND id IN (
                 SELECT order_id FROM transactions WHERE status = 'completed' AND date(created_at, '+7 hours') BETWEEN ?1 AND ?2))
             SELECT (SELECT SUM(amount_satang) FROM transactions WHERE status = 'completed' AND order_id IN (SELECT id FROM bills)),
                    (SELECT COUNT(*) FROM order_items WHERE order_id IN (SELECT id FROM bills))",
            [&c.start, &c.end],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .unwrap();
    assert!((ours - received).abs() <= rows / 2 + 1, "best sellers {ours} vs received {received} over {rows} lines");
    let legacy: f64 = c.top.iter().map(|t| t.revenue).sum();
    println!("30 days: best sellers now sum to {ours} satang, received {received}; the old app showed {legacy} baht");
}

#[test]
fn csv_covers_the_chosen_range_with_clean_amounts() {
    let store = Store::open(migrated("csv")).unwrap();
    let range = DateRange::parse("2026-10-30", "2026-11-29").unwrap();
    let txns = store.transactions(&TransactionFilter { range: Some(range), ..Default::default() }).unwrap();
    let csv = transactions_csv(&txns);
    assert!(csv.starts_with('\u{feff}'), "BOM for Excel");
    let lines: Vec<&str> = csv.trim_start_matches('\u{feff}').trim_end().split("\r\n").collect();
    assert_eq!(lines.len(), txns.len() + 1);
    assert!(txns.len() > 235, "every status in range, not the old 1,000-newest cut: {}", txns.len());
    for line in &lines[1..] {
        let cols: Vec<&str> = line.split(',').collect();
        assert!(("2026-10-30".."2026-11-30").contains(&cols[0]), "Bangkok date in range: {}", cols[0]);
        let amount = cols[5];
        assert!(amount.split_once('.').is_some_and(|(_, dec)| dec.len() == 2), "two decimals: {amount}");
    }

    let lightning = store.transactions(&TransactionFilter { range: Some(range), method: Some(PaymentMethod::Lightning), ..Default::default() }).unwrap();
    let report = lightning_report_csv("บ้านเมฆ คาเฟ่", range, &lightning);
    let paid = store.sales_summary(range, &Sales::of(&[PaymentMethod::Lightning])).unwrap();
    assert!(report.contains(&format!("จำนวนรายการ,{}", paid.count)));
    assert!(report.contains(&format!("ยอดรวม (บาท),{}", mekha_core::export::money(paid.total))));
}

#[test]
fn a_receipt_for_an_old_split_bill_shows_the_whole_bill() {
    let path = migrated("receipt");
    let store = Store::open(&path).unwrap();
    let conn = Connection::open(&path).unwrap();
    let payment: String = conn
        .query_row(
            "SELECT id FROM transactions WHERE status = 'completed' AND order_id IN (
                 SELECT order_id FROM transactions WHERE status = 'completed' GROUP BY order_id HAVING COUNT(*) >= 3)
             ORDER BY rowid LIMIT 1",
            [],
            |r| r.get(0),
        )
        .unwrap();
    let r = store.receipt(&payment).unwrap();
    assert!(r.other_payments.len() >= 2);
    let all: i64 = r.payment.amount.0 + r.other_payments.iter().map(|t| t.amount.0).sum::<i64>();
    assert_eq!(r.bill.total.0, all);
    assert_eq!(r.bill.subtotal, r.items.iter().map(|i| i.item_total).sum());
    assert_eq!(r.shop_name, "บ้านเมฆ คาเฟ่");
    assert_eq!(r.paid_at.0.len(), 10);
}

#[test]
fn the_lightning_pdf_report_has_the_summary_and_escapes_text() {
    let store = Store::open(migrated("pdf")).unwrap();
    let range = DateRange::parse("2026-11-01", "2026-11-29").unwrap();
    let txns = store.transactions(&TransactionFilter { range: Some(range), method: Some(PaymentMethod::Lightning), ..Default::default() }).unwrap();
    let paid = store.sales_summary(range, &Sales::of(&[PaymentMethod::Lightning])).unwrap();
    let html = mekha_core::export::lightning_report_html("<ร้าน & \"เมฆ\">", range, &txns, mekha_core::date::Day::parse("2026-11-29").unwrap());
    assert!(html.contains(&format!("<div class=value>{}</div>", paid.count)));
    assert!(html.contains(&format!("฿{}", mekha_core::export::money_grouped(paid.total))));
    assert_eq!(html.matches("<tr><td>2026-11-").count() as u32, paid.count, "one row per completed Lightning payment");
    assert!(html.contains("&lt;ร้าน &amp; &quot;เมฆ&quot;&gt;") && !html.contains("<ร้าน"));
}

#[test]
fn s13_s32_s33_split_top_items_voided_receipt_and_safe_csv() {
    use std::num::NonZeroU32;
    use mekha_core::checkout::{PayTarget, SplitPlan};
    use mekha_core::date::Day;
    use mekha_core::model::{StaffId, TransactionStatus};
    use mekha_core::money::{Rate, Satang};
    use mekha_core::pricing::{PricingSettings, Vat};
    use mekha_core::store::{NewLine, PaymentDetails};

    let mut store = Store::open_in_memory().unwrap();
    let settings = PricingSettings { service_charge: Rate::ZERO, vat: Vat::Included(Rate::ZERO) };
    let o = store.draft_for(None).unwrap();
    store
        .add_line(&o, &NewLine { menu_id: None, name: "สเต็ก".into(), unit_price: Satang(100_000), options: vec![], quantity: 1, note: None })
        .unwrap();
    store.start_checkout(&o, settings).unwrap();
    store.set_plan(&o, SplitPlan::Equal { people: NonZeroU32::new(3).unwrap() }).unwrap();
    let p0 = store.pay(&o, &PayTarget::Person(0), &PaymentDetails::Cash, Some(&StaffId::owner())).unwrap();
    let today = DateRange::last_days(1, Day::from_unix(std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_secs() as i64));
    let top_open = store.top_items(today, &Sales::default(), 10).unwrap();
    assert_eq!(top_open.len(), 1);
    assert_eq!(top_open[0].revenue, Satang(33_334));

    let p1 = store.pay(&o, &PayTarget::Person(1), &PaymentDetails::PromptPay { payload: "0002".into(), serial: 1 }, Some(&StaffId::owner())).unwrap();
    store.confirm(&p1, None).unwrap();
    let p2 = store.pay(&o, &PayTarget::Person(2), &PaymentDetails::Lightning { invoice: "lnbc1".into(), verify_url: None, amount_sat: 1000, btc_rate_thb: 3_400_000.0, expires_at: None, serial: 2 }, Some(&StaffId::owner())).unwrap();
    store.confirm(&p2, None).unwrap();
    for m in [PaymentMethod::Cash, PaymentMethod::PromptPay, PaymentMethod::Lightning] {
        let sum = store.sales_summary(today, &Sales::of(&[m])).unwrap();
        let top = store.top_items(today, &Sales::of(&[m]), 10).unwrap();
        assert_eq!(top.len(), 1);
        assert_eq!(top[0].revenue, sum.total);
    }

    store.void_bill(&o, "-20 คิดเงินเกิน", &StaffId::owner()).unwrap();
    let rec = store.receipt(&p0).unwrap();
    let html = mekha_core::export::receipt_html(&rec);
    assert!(html.contains("บิลนี้ถูกยกเลิกแล้ว") && !html.contains("ยังไม่ได้ชำระ"));

    let voided = store.transactions(&TransactionFilter { status: Some(TransactionStatus::Voided), ..Default::default() }).unwrap();
    let csv = transactions_csv(&voided);
    assert!(csv.contains(",'-20 คิดเงินเกิน"));

    let legacy = Store::open(migrated("void-receipt")).unwrap();
    let legacy_voided = legacy.transactions(&TransactionFilter { status: Some(TransactionStatus::Voided), ..Default::default() }).unwrap();
    let lr = legacy.receipt(&legacy_voided[0].id).unwrap();
    assert!(lr.bill.total.0 >= lr.payment.amount.0);
}
