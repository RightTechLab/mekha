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

fn safe_text(text: &str) -> String {
    if matches!(text.bytes().next(), Some(b'=' | b'+' | b'-' | b'@' | b'\t' | b'\r')) {
        format!("'{text}")
    } else {
        text.to_string()
    }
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
        ["วันที่", "เวลา", "เลขที่", "วิธีชำระ", "สถานะ", "ยอด (บาท)", "ส่วนลด", "ค่าบริการ", "VAT", "VAT รวมในราคา", "sats", "BTC/THB", "preimage", "บิล", "รายการ", "เหตุผลยกเลิก"]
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
            t.void_reason.as_deref().map(safe_text).unwrap_or_default(),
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
        vec!["ร้าน".into(), safe_text(shop_name)],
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


/// Escapes text for HTML. Everything that goes into a report passes through here.
fn esc(text: &str) -> String {
    text.replace('&', "&amp;").replace('<', "&lt;").replace('>', "&gt;").replace('"', "&quot;").replace('\'', "&#39;")
}

/// `12,345.50`.
pub fn money_grouped(s: Satang) -> String {
    let plain = money(s);
    let (whole, cents) = plain.split_once('.').unwrap_or((&plain, "00"));
    format!("{}.{cents}", group(whole))
}

fn group(digits: &str) -> String {
    let (sign, digits) = digits.strip_prefix('-').map_or(("", digits), |d| ("-", d));
    let mut out = String::new();
    for (i, c) in digits.chars().enumerate() {
        if i > 0 && (digits.len() - i).is_multiple_of(3) {
            out.push(',');
        }
        out.push(c);
    }
    format!("{sign}{out}")
}

const PRINT_CSS: &str = "
  @page { size: A4; margin: 16mm; }
  body { font-family: 'IBM Plex Sans Thai', 'Sukhumvit Set', Thonburi, 'Noto Sans Thai', sans-serif; color: #1D164D; font-size: 13px; line-height: 1.5; }
  h1 { font-size: 22px; margin: 0; }
  h2 { font-size: 14px; font-weight: 500; color: #4E2F6A; margin: 2px 0 0; }
  .muted { color: #6A5A8C; font-size: 12px; }
  .summary { display: flex; gap: 12px; margin: 16px 0; }
  .summary div { flex: 1; background: #F4EFFB; border-radius: 12px; padding: 12px 14px; }
  .label { font-size: 11px; color: #6A5A8C; }
  .value { font-size: 20px; font-weight: 600; font-variant-numeric: tabular-nums; }
  table { width: 100%; border-collapse: collapse; font-variant-numeric: tabular-nums; }
  th { text-align: left; font-size: 11px; color: #6A5A8C; font-weight: 500; padding: 6px 4px; border-bottom: 1.5px solid #DCD0EE; }
  td { padding: 5px 4px; border-bottom: 1px solid #EFE7FA; vertical-align: top; }
  .r { text-align: right; }
  .mono { font-family: 'IBM Plex Mono', Menlo, monospace; font-size: 10px; word-break: break-all; color: #4E2F6A; }
  .footer { margin-top: 20px; font-size: 11px; color: #6A5A8C; text-align: center; }
";

/// The Lightning report the settings screen shares as a PDF: the same content as the old app's
/// `generateLightningReport`, plus the preimage of each payment (proof it was paid). The platform
/// turns the HTML into a PDF so Thai text is shaped by the OS.
pub fn lightning_report_html(shop_name: &str, range: DateRange, txns: &[Transaction], generated_on: crate::date::Day) -> String {
    let paid: Vec<&Transaction> =
        txns.iter().filter(|t| t.method == PaymentMethod::Lightning && t.status == TransactionStatus::Completed).collect();
    let total: Satang = paid.iter().map(|t| t.amount).sum();
    let sats: i64 = paid.iter().filter_map(|t| t.amount_sat).sum();
    let rows: String = paid
        .iter()
        .map(|t| {
            let (date, time) = bangkok(&t.created_at).unwrap_or_default();
            format!(
                "<tr><td>{date}</td><td>{time}</td><td class=r>฿{}</td><td class=r>{}</td><td class=r>{}</td><td class=mono>{}</td></tr>",
                money_grouped(t.amount),
                t.amount_sat.map(|s| group(&s.to_string())).unwrap_or_else(|| "-".into()),
                t.btc_rate_thb.map(|r| group(&format!("{r:.0}"))).unwrap_or_else(|| "-".into()),
                t.lightning_preimage.as_deref().map(esc).unwrap_or_else(|| "-".into()),
            )
        })
        .collect();
    let shop = esc(shop_name);
    format!(
        "<!doctype html><html lang=th><head><meta charset=utf-8><style>{PRINT_CSS}</style></head><body>\
         <h1>{shop}</h1><h2>รายงานยอดชำระ Lightning</h2>\
         <div class=muted>ช่วงเวลา {} ถึง {}</div>\
         <div class=summary><div><div class=label>จำนวนรายการ</div><div class=value>{}</div></div>\
         <div><div class=label>ยอดรวม (บาท)</div><div class=value>฿{}</div></div>\
         <div><div class=label>ยอดรวม (sats)</div><div class=value>{}</div></div></div>\
         <table><thead><tr><th>วันที่</th><th>เวลา</th><th class=r>ยอด (บาท)</th><th class=r>sats</th><th class=r>BTC/THB</th><th>preimage</th></tr></thead>\
         <tbody>{rows}</tbody></table>\
         <div class=footer>สร้างโดย {shop} ด้วย Mekha POS · {generated_on}</div></body></html>",
        range.from,
        range.to,
        paid.len(),
        money_grouped(total),
        group(&sats.to_string()),
    )
}

/// A payment's receipt, 80 mm wide for a slip printer or a phone screen. For a split bill it shows
/// the whole bill, then this payment and the others.
pub fn receipt_html(r: &crate::store::Receipt) -> String {
    let label = |t: &Transaction| match t.method {
        PaymentMethod::Cash => "เงินสด",
        PaymentMethod::PromptPay => "พร้อมเพย์",
        PaymentMethod::Lightning => "Lightning",
    };
    let items: String = r
        .items
        .iter()
        .map(|i| {
            let options: Vec<String> = i.selected_options.iter().map(|o| esc(&o.item_name)).collect();
            let detail = [options.join(" · "), i.note.as_deref().map(esc).unwrap_or_default()]
                .into_iter()
                .filter(|s| !s.is_empty())
                .collect::<Vec<_>>()
                .join(" · ");
            let detail = if detail.is_empty() { String::new() } else { format!("<div class=muted>{detail}</div>") };
            format!("<tr><td>{}×</td><td>{}{detail}</td><td class=r>{}</td></tr>", i.quantity, esc(&i.menu_name), money_grouped(i.item_total))
        })
        .collect();
    let line = |name: &str, value: String| format!("<tr><td colspan=2>{name}</td><td class=r>{value}</td></tr>");
    let mut totals = line("รวม", money_grouped(r.bill.subtotal));
    if r.bill.discount.0 > 0 {
        totals += &line("ส่วนลด", format!("−{}", money_grouped(r.bill.discount)));
    }
    if r.bill.service_charge.0 > 0 {
        totals += &line("ค่าบริการ", money_grouped(r.bill.service_charge));
    }
    if r.bill.vat.0 > 0 {
        totals += &line(if r.vat_included { "VAT (รวมในราคาแล้ว)" } else { "VAT" }, money_grouped(r.bill.vat));
    }
    let split = r.payment.amount != r.bill.total || !r.other_payments.is_empty();
    let mut payments = format!(
        "<tr class=strong><td colspan=2>{} {}</td><td class=r>฿{}</td></tr>",
        if split { "ส่วนนี้ ·" } else { "ชำระด้วย" },
        label(&r.payment),
        money_grouped(r.payment.amount)
    );
    for o in &r.other_payments {
        let state = if o.status == TransactionStatus::Pending { " (รอชำระ)" } else { "" };
        payments += &format!("<tr class=muted><td colspan=2>อีกส่วน · {}{state}</td><td class=r>{}</td></tr>", label(o), money_grouped(o.amount));
    }
    let voided = r.payment.status == TransactionStatus::Voided;
    let covered = r.payment.amount + r.other_payments.iter().map(|o| o.amount).sum::<Satang>();
    if !voided && covered.0 < r.bill.total.0 {
        payments += &format!("<tr class=muted><td colspan=2>ยังไม่ได้ชำระ</td><td class=r>{}</td></tr>", money_grouped(r.bill.total - covered));
    }
    let void_banner = if voided {
        let reason = r.payment.void_reason.as_deref().map(|s| format!(" · {}", esc(s))).unwrap_or_default();
        format!("<div class='center strong'>บิลนี้ถูกยกเลิกแล้ว{reason}</div>")
    } else {
        String::new()
    };
    let number = r.payment.serial_number.map(|n| format!("#{n:04}")).unwrap_or_else(|| r.payment.id.chars().take(8).collect());
    let cashier = r.cashier_name.as_deref().map(|n| format!("<div class='muted center'>พนักงาน {}</div>", esc(n))).unwrap_or_default();
    let proof = match (&r.payment.amount_sat, &r.payment.lightning_preimage) {
        (Some(sats), Some(p)) => format!("<div class=muted>{} sats · preimage</div><div class=mono>{}</div>", group(&sats.to_string()), esc(p)),
        (Some(sats), None) => format!("<div class=muted>{} sats</div>", group(&sats.to_string())),
        _ => String::new(),
    };
    format!(
        "<!doctype html><html lang=th><head><meta charset=utf-8><style>{PRINT_CSS}
           @page {{ size: 80mm auto; margin: 4mm; }}
           body {{ width: 72mm; font-size: 12px; }}
           h1 {{ text-align: center; font-size: 18px; }}
           .center {{ text-align: center; }}
           .total td {{ font-size: 16px; font-weight: 600; border-top: 1.5px solid #1D164D; }}
           .strong td {{ font-weight: 600; }}
           td {{ border-bottom: none; padding: 2px 0; }}
         </style></head><body>\
         <h1>{}</h1><div class='muted center'>{} {} · {number}</div>{cashier}{void_banner}\
         <table>{items}</table><table>{totals}<tr class=total><td colspan=2>ยอดชำระ</td><td class=r>฿{}</td></tr>{payments}</table>\
         {proof}<div class=footer>ขอบคุณที่อุดหนุน</div></body></html>",
        esc(&r.shop_name),
        r.paid_at.0,
        r.paid_at.1,
        money_grouped(r.bill.total),
    )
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
        assert_eq!(money_grouped(Satang(698_446_612)), "6,984,466.12");
        assert_eq!(group("11426"), "11,426");
        assert_eq!(esc("<b>ร้าน & \"บ้าน\"</b>"), "&lt;b&gt;ร้าน &amp; &quot;บ้าน&quot;&lt;/b&gt;");
    }
}
