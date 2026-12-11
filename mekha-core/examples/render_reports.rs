//! Writes the Lightning report and a split-bill receipt as HTML, for a look in a browser or a PDF
//! made with a headless browser (the app uses the platform's web view instead).
//! Usage: cargo run -p mekha-core --example render_reports -- <legacy-v6.db> <out dir>

use std::num::NonZeroU32;

use mekha_core::checkout::{PayTarget, SplitPlan};
use mekha_core::date::{DateRange, Day};
use mekha_core::export::{lightning_report_html, receipt_html};
use mekha_core::model::{Menu, PaymentMethod, SelectedOption};
use mekha_core::money::{Rate, Satang};
use mekha_core::pricing::{Discount, PricingSettings, Vat};
use mekha_core::store::{NewLine, PaymentDetails, Store, TransactionFilter};

fn main() {
    let mut args = std::env::args().skip(1);
    let (fixture, out) = (args.next().expect("legacy-v6.db"), std::path::PathBuf::from(args.next().expect("out dir")));
    std::fs::create_dir_all(&out).unwrap();

    let copy = out.join("legacy.db");
    std::fs::copy(&fixture, &copy).unwrap();
    let store = Store::open(&copy).unwrap();
    let range = DateRange::parse("2026-11-01", "2026-11-29").unwrap();
    let txns = store.transactions(&TransactionFilter { range: Some(range), method: Some(PaymentMethod::Lightning), ..Default::default() }).unwrap();
    let html = lightning_report_html(&store.settings().unwrap().shop_name, range, &txns, Day::parse("2026-11-29").unwrap());
    std::fs::write(out.join("lightning-report.html"), html).unwrap();

    let mut shop = Store::open_in_memory().unwrap();
    let mut s = shop.settings().unwrap();
    s.shop_name = "บ้านเมฆ คาเฟ่".into();
    shop.save_settings(&s).unwrap();
    shop.save_menu(&Menu { id: "latte".into(), name: "ลาเต้เย็น".into(), price: Satang(8_500), category: None, image_path: None, available: true, sort_order: 0, created_at: String::new() }).unwrap();
    let order = shop.draft_for(Some("โต๊ะ 5")).ok().unwrap_or_else(|| shop.draft_for(None).unwrap());
    let oat = SelectedOption { group_id: "g".into(), group_name: "นม".into(), item_id: "o".into(), item_name: "นมโอ๊ต".into(), price_delta: 0.0 };
    let line = |name: &str, price: i64, quantity: u32| NewLine { menu_id: None, name: name.into(), unit_price: Satang(price), options: vec![], quantity, note: None };
    shop.add_line(&order, &NewLine { menu_id: Some("latte".into()), options: vec![oat], ..line("ลาเต้เย็น", 8_500, 2) }).unwrap();
    shop.add_line(&order, &line("ครัวซองต์เนยสด", 7_500, 1)).unwrap();
    shop.add_line(&order, &NewLine { note: Some("ไม่เผ็ด".into()), ..line("ข้าวกะเพราไก่", 9_000, 1) }).unwrap();
    shop.add_line(&order, &line("ชาไทยเย็น", 5_500, 1)).unwrap();
    let pricing = PricingSettings { service_charge: Rate(500), vat: Vat::Included(Rate(700)) };
    shop.start_checkout(&order, pricing).unwrap();
    shop.set_open_discount(&order, Some(Discount::Fixed(Satang(2_000))), pricing).unwrap();
    shop.set_plan(&order, SplitPlan::Equal { people: NonZeroU32::new(4).unwrap() }).unwrap();
    shop.pay(&order, &PayTarget::Person(0), &PaymentDetails::Cash, None).unwrap();
    let ln = shop
        .pay(&order, &PayTarget::Person(1), &PaymentDetails::Lightning { invoice: "lnbc...".into(), verify_url: None, amount_sat: 2_857, btc_rate_thb: 3_400_000.0, expires_at: None, serial: 193 }, None)
        .unwrap();
    shop.confirm(&ln, Some("f5359e7bd5759f837cc0327fd4c97bb7ddf7d10169d6e798fc909ee8c7d32fa6")).unwrap();
    shop.pay(&order, &PayTarget::Person(2), &PaymentDetails::PromptPay { payload: "0002".into(), serial: 194 }, None).unwrap();
    std::fs::write(out.join("receipt.html"), receipt_html(&shop.receipt(&ln).unwrap())).unwrap();
    println!("{}", out.display());
}
