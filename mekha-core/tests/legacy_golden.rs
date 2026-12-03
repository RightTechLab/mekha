//! Compares mekha-core pricing with the float formulas of the Expo app, recorded by
//! `tools/golden/pricing.mjs`. The core rounds at every step and the old app rounded only when it
//! displayed a number, so each amount may differ from the old one by up to one satang.

use mekha_core::money::{Rate, Satang};
use mekha_core::pricing::{CartLine, Discount, PricingSettings, Vat, quote};
use serde::Deserialize;

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Case {
    name: String,
    items: Vec<Item>,
    discount: Option<LegacyDiscount>,
    vat_rate: f64,
    vat_included: bool,
    service_charge_rate: f64,
    legacy: Legacy,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Item {
    unit_price: f64,
    quantity: u32,
    selected_options: Vec<Opt>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Opt {
    price_delta: f64,
}

#[derive(Deserialize)]
struct LegacyDiscount {
    r#type: String,
    value: f64,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Legacy {
    subtotal: f64,
    discount_amount: f64,
    service_charge_amount: f64,
    vat_amount: f64,
    final_total: f64,
}

#[test]
fn matches_legacy_within_one_satang() {
    let cases: Vec<Case> = serde_json::from_str(include_str!("golden/pricing.json")).unwrap();
    assert!(cases.len() > 200);
    let (mut exact, mut off_by_one, mut failures) = (0, 0, vec![]);
    for c in &cases {
        let lines: Vec<CartLine> = c
            .items
            .iter()
            .map(|i| CartLine {
                unit_price: Satang::from_baht(i.unit_price),
                quantity: i.quantity,
                option_deltas: i.selected_options.iter().map(|o| Satang::from_baht(o.price_delta)).collect(),
            })
            .collect();
        let discount = c.discount.as_ref().map(|d| match d.r#type.as_str() {
            "percent" => Discount::Percent(Rate::from_percent(d.value)),
            _ => Discount::Fixed(Satang::from_baht(d.value)),
        });
        let rate = Rate::from_percent(c.vat_rate);
        let settings = PricingSettings {
            service_charge: Rate::from_percent(c.service_charge_rate),
            vat: if c.vat_included { Vat::Included(rate) } else { Vat::Excluded(rate) },
        };
        let q = quote(&lines, discount, settings);
        let pairs = [
            ("subtotal", q.subtotal, c.legacy.subtotal),
            ("discount", q.discount, c.legacy.discount_amount),
            ("service", q.service_charge, c.legacy.service_charge_amount),
            ("vat", q.vat, c.legacy.vat_amount),
            ("total", q.total, c.legacy.final_total),
        ];
        for (field, ours, legacy) in pairs {
            let shown = (legacy * 100.0).round() as i64;
            match (ours.0 - shown).abs() {
                0 => exact += 1,
                1 => off_by_one += 1,
                d => failures.push(format!("{}: {field} core {} legacy {legacy} (off by {d})", c.name, ours.0)),
            }
        }
    }
    println!("legacy golden: {exact} amounts equal, {off_by_one} off by one satang, {} cases", cases.len());
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}
