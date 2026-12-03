//! CSV files for the owner and the accountant: UTF-8 with a BOM so Excel reads Thai, RFC 4180
//! quoting, amounts with two decimals, Bangkok dates as `YYYY-MM-DD` so they sort.

use crate::date::{DateRange, bangkok};
use crate::model::{PaymentMethod, Transaction, TransactionStatus};
use crate::money::Satang;

const BOM: &str = "\u{feff}";

pub fn money(s: Satang) -> String {
    let sign = if s.0 < 0 { "-" } else { "" };
    format!("{sign}{}.{:02}", s.0.abs() / 100, s.0.abs() % 100)
}

fn field(text: &str) -> String {
    if text.contains([',', '"', '\n', '\r']) { format!("\"{}\"", text.replace('"', "\"\"")) } else { text.to_string() }
}

fn csv(rows: Vec<Vec<String>>) -> String {
    let body: Vec<String> = rows.into_iter().map(|r| r.iter().map(|f| field(f)).collect::<Vec<_>>().join(",")).collect();
    format!("{BOM}{}\r\n", body.join("\r\n"))
}

fn opt<T: ToString>(v: &Option<T>) -> String {
    v.as_ref().map(T::to_string).unwrap_or_default()
}

/// Every payment given, one row each.
pub fn transactions_csv(txns: &[Transaction]) -> String {
    let mut rows = vec![
        ["วันที่", "เวลา", "เลขที่", "วิธีชำระ", "สถานะ", "ยอด (บาท)", "ส่วนลด", "ค่าบริการ", "VAT", "VAT รวมในราคา", "sats", "BTC/THB", "preimage", "บิล", "รายการ"]
            .map(String::from)
            .to_vec(),
    ];
    for t in txns {
        let (date, time) = bangkok(&t.created_at).unwrap_or_else(|| (t.created_at.clone(), String::new()));
        rows.push(vec![
            date,
            time,
            t.serial_number.map(|n| format!("#{n:04}")).unwrap_or_default(),
            t.method.as_str().into(),
            t.status.as_str().into(),
            money(t.amount),
            money(t.discount),
            money(t.service_charge),
            money(t.vat),
            if t.vat_included { "ใช่" } else { "ไม่" }.into(),
            opt(&t.amount_sat),
            opt(&t.btc_rate_thb),
            opt(&t.lightning_preimage),
            opt(&t.order_id),
            t.id.clone(),
        ]);
    }
    csv(rows)
}

/// Completed Lightning payments in a range, with totals first: the shop's evidence of what it was paid.
pub fn lightning_report_csv(shop_name: &str, range: DateRange, txns: &[Transaction]) -> String {
    let paid: Vec<&Transaction> =
        txns.iter().filter(|t| t.method == PaymentMethod::Lightning && t.status == TransactionStatus::Completed).collect();
    let total: Satang = paid.iter().map(|t| t.amount).sum();
    let sats: i64 = paid.iter().filter_map(|t| t.amount_sat).sum();
    let mut rows: Vec<Vec<String>> = vec![
        vec!["รายงานยอดชำระ Lightning".into()],
        vec!["ร้าน".into(), shop_name.into()],
        vec!["ช่วงเวลา".into(), format!("{} ถึง {}", range.from, range.to)],
        vec!["จำนวนรายการ".into(), paid.len().to_string()],
        vec!["ยอดรวม (บาท)".into(), money(total)],
        vec!["ยอดรวม (sats)".into(), sats.to_string()],
        vec![],
        ["วันที่", "เวลา", "ยอด (บาท)", "sats", "BTC/THB", "preimage", "invoice"].map(String::from).to_vec(),
    ];
    for t in paid {
        let (date, time) = bangkok(&t.created_at).unwrap_or_default();
        rows.push(vec![date, time, money(t.amount), opt(&t.amount_sat), opt(&t.btc_rate_thb), opt(&t.lightning_preimage), opt(&t.lightning_invoice)]);
    }
    csv(rows)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn quotes_only_when_needed() {
        assert_eq!(field("ลาเต้"), "ลาเต้");
        assert_eq!(field("a,b"), "\"a,b\"");
        assert_eq!(field("say \"hi\""), "\"say \"\"hi\"\"\"");
        assert_eq!(money(Satang(9_713)), "97.13");
        assert_eq!(money(Satang(5)), "0.05");
    }
}
