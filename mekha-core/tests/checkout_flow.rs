//! Each test replays one weakness of the Expo app's checkout
//! against the new store. A "restart" drops the Store and opens the same file again, which is what
//! the app sees after it is killed.

use std::num::NonZeroU32;
use std::path::PathBuf;

use mekha_core::checkout::{PayTarget, Rejection, ReservationState, SplitPlan};
use mekha_core::model::{Menu, OptionGroup, OptionItem, OrderStatus, SelectedOption, StaffId, Table, TableStatus, TransactionStatus};
use mekha_core::date::DateRange;
use mekha_core::money::{Rate, Satang};
use mekha_core::pricing::{Discount, PricingSettings, Vat};
use mekha_core::store::{NewLine, PaymentDetails, Sales, Store, StoreError, TransactionFilter};

const SETTINGS: PricingSettings = PricingSettings { service_charge: Rate(500), vat: Vat::Included(Rate(700)) };

struct Shop {
    path: PathBuf,
    store: Option<Store>,
}

impl Shop {
    fn new(name: &str) -> Shop {
        let dir = std::env::temp_dir().join(format!("mekha-checkout-{}-{name}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("mekha.db");
        let store = Store::open(&path).unwrap();
        store
            .save_table(&Table { id: "t5".into(), name: "โต๊ะ 5".into(), sort_order: 5, status: TableStatus::Available, current_order_id: None })
            .unwrap();
        for (i, name) in ["ลาเต้เย็น", "ครัวซองต์เนยสด", "ข้าวกะเพราไก่", "ชาไทยเย็น", "น้ำ", "น้ำเปล่า", "ชิมฟรี"].iter().enumerate() {
            store
                .save_menu(&Menu {
                    id: format!("menu-{name}"),
                    name: name.to_string(),
                    price: Satang(1_000),
                    category: None,
                    image_path: None,
                    available: true,
                    sort_order: i as i64,
                    created_at: String::new(),
                })
                .unwrap();
        }
        Shop { path, store: Some(store) }
    }

    fn s(&mut self) -> &mut Store {
        self.store.as_mut().unwrap()
    }

    fn restart(&mut self) {
        drop(self.store.take());
        self.store = Some(Store::open(&self.path).unwrap());
    }

    /// The bill of design T07: 2 lattes, a croissant, kaprao, Thai tea; minus 20 baht; 5% service;
    /// VAT 7% included. Comes to 388.50.
    fn t07_bill(&mut self, table: Option<&str>) -> String {
        let order = self.s().draft_for(table).unwrap();
        for (name, price, qty) in [("ลาเต้เย็น", 8_500, 2), ("ครัวซองต์เนยสด", 7_500, 1), ("ข้าวกะเพราไก่", 9_000, 1), ("ชาไทยเย็น", 5_500, 1)] {
            self.s().add_line(&order, &line(name, price, qty)).unwrap();
        }
        self.s().start_checkout(&order, SETTINGS).unwrap();
        let q = self.s().set_open_discount(&order, Some(Discount::Fixed(Satang(2_000))), SETTINGS).unwrap();
        assert_eq!(q.total, Satang(38_850));
        order
    }

    fn table_status(&mut self) -> TableStatus {
        self.s().active_tables().unwrap().into_iter().find(|t| t.id == "t5").unwrap().status
    }

    fn payments(&mut self, order: &str) -> Vec<(TransactionStatus, Satang)> {
        self.s().transactions_of_order(order).unwrap().into_iter().map(|t| (t.status, t.amount)).collect()
    }
}

fn line(name: &str, price: i64, quantity: u32) -> NewLine {
    NewLine { menu_id: Some(format!("menu-{name}")), name: name.into(), unit_price: Satang(price), options: vec![], quantity, note: None }
}

fn lightning(expires_at: Option<i64>) -> PaymentDetails {
    PaymentDetails::Lightning {
        invoice: "lnbc97130n1fixture".into(),
        verify_url: Some("https://getalby.com/lnurlp/mekha/verify/1".into()),
        amount_sat: 2_857,
        btc_rate_thb: 3_400_000.0,
        expires_at,
        serial: 7,
    }
}

fn four() -> SplitPlan {
    SplitPlan::Equal { people: NonZeroU32::new(4).unwrap() }
}

fn rejected(r: Result<impl std::fmt::Debug, StoreError>) -> Rejection {
    match r {
        Err(StoreError::Rejected(why)) => why,
        other => panic!("expected a rejection, got {other:?}"),
    }
}

#[test]
fn w1_a_cash_split_is_on_disk_before_the_bill_closes() {
    let mut shop = Shop::new("w1");
    let order = shop.t07_bill(None);
    shop.s().set_plan(&order, four()).unwrap();
    shop.s().pay(&order, &PayTarget::Person(0), &PaymentDetails::Cash, Some(&StaffId::cashier())).unwrap();
    shop.restart();
    assert_eq!(shop.payments(&order), [(TransactionStatus::Completed, Satang(9_713))]);
    let state = shop.s().bill_state(&order).unwrap();
    let bill = state.bill.unwrap();
    assert_eq!((state.status, bill.remaining(), bill.plan), (OrderStatus::Open, Satang(29_137), four()));
    assert_eq!(shop.s().open_bills().unwrap(), [order]);
}

#[test]
fn w2_w3_the_split_and_the_cart_lock_once_someone_pays() {
    let mut shop = Shop::new("w2");
    let order = shop.t07_bill(None);
    shop.s().set_plan(&order, four()).unwrap();
    shop.s().pay(&order, &PayTarget::Person(1), &PaymentDetails::Cash, None).unwrap();
    assert_eq!(rejected(shop.s().set_plan(&order, SplitPlan::Equal { people: NonZeroU32::new(2).unwrap() })), Rejection::PaymentsActive);
    assert_eq!(rejected(shop.s().set_plan(&order, SplitPlan::Whole)), Rejection::PaymentsActive);
    assert_eq!(rejected(shop.s().back_to_cart(&order)), Rejection::PaymentsActive);
    assert_eq!(rejected(shop.s().add_line(&order, &line("น้ำ", 1_500, 1))), Rejection::NotDraft);
    assert_eq!(shop.payments(&order).len(), 1, "the paid split is still there");
}

#[test]
fn w4_confirming_one_invoice_twice_records_one_payment() {
    let mut shop = Shop::new("w4");
    let order = shop.t07_bill(Some("t5"));
    let p = shop.s().pay(&order, &PayTarget::Remaining, &lightning(None), Some(&StaffId::owner())).unwrap();
    assert_eq!(shop.s().confirm(&p, Some("preimage-hex")).unwrap(), OrderStatus::Paid);
    assert_eq!(shop.s().confirm(&p, None).unwrap(), OrderStatus::Paid, "the second confirm is a no-op");
    let txns = shop.s().transactions_of_order(&order).unwrap();
    assert_eq!(txns.len(), 1);
    assert_eq!(txns[0].lightning_preimage.as_deref(), Some("preimage-hex"));
    assert_eq!((txns[0].amount, txns[0].vat, txns[0].amount_sat), (Satang(38_850), Satang(2_542), Some(2_857)));
    assert_eq!(rejected(shop.s().pay(&order, &PayTarget::Remaining, &PaymentDetails::Cash, None)), Rejection::NotOpen);
}

#[test]
fn w5_lines_are_edited_by_their_own_id() {
    let mut shop = Shop::new("w5");
    let order = shop.s().draft_for(None).unwrap();
    let oat = SelectedOption { group_id: "g".into(), group_name: "นม".into(), item_id: "oat".into(), item_name: "นมโอ๊ต".into(), price_delta: 15.0 };
    let plain = shop.s().add_line(&order, &line("ลาเต้เย็น", 7_000, 1)).unwrap();
    let with_oat = shop.s().add_line(&order, &NewLine { options: vec![oat], ..line("ลาเต้เย็น", 7_000, 2) }).unwrap();
    assert_eq!(shop.s().add_line(&order, &line("ลาเต้เย็น", 7_000, 1)).unwrap(), plain, "same latte merges");
    shop.s().set_quantity(&order, &with_oat, 3).unwrap();
    let qty: Vec<u32> = shop.s().order(&order).unwrap().unwrap().items.iter().map(|i| i.quantity).collect();
    assert_eq!(qty, [2, 3], "only the oat-milk line changed");
    shop.s().set_quantity(&order, &plain, 0).unwrap();
    let items = shop.s().order(&order).unwrap().unwrap().items;
    assert_eq!(items.len(), 1);
    assert_eq!((items[0].id.as_str(), items[0].quantity, items[0].item_total), (with_oat.as_str(), 3, Satang(25_500)));
    assert_eq!(rejected(shop.s().set_quantity(&order, &plain, 3)), Rejection::UnknownLine);
}

#[test]
fn w6_w7_a_bill_with_a_pending_payment_stays_open_and_can_be_finished() {
    let mut shop = Shop::new("w6");
    let order = shop.t07_bill(Some("t5"));
    shop.s().set_plan(&order, SplitPlan::Equal { people: NonZeroU32::new(2).unwrap() }).unwrap();
    shop.s().pay(&order, &PayTarget::Person(0), &PaymentDetails::Cash, None).unwrap();
    let pending = shop.s().pay(&order, &PayTarget::Person(1), &lightning(None), None).unwrap();
    let bill = shop.s().bill_state(&order).unwrap().bill.unwrap();
    assert_eq!((bill.remaining(), bill.is_settled()), (Satang::ZERO, false));
    assert_eq!(shop.table_status(), TableStatus::Occupied, "the table is not freed while money is outstanding");

    shop.s().cancel(&pending, "ลูกค้าเปลี่ยนใจ").unwrap();
    assert_eq!(shop.s().bill_state(&order).unwrap().bill.unwrap().remaining(), Satang(19_425));
    shop.s().pay(&order, &PayTarget::Person(1), &PaymentDetails::Cash, None).unwrap();
    assert_eq!(shop.s().bill_state(&order).unwrap().status, OrderStatus::Paid);
    assert_eq!(shop.table_status(), TableStatus::Available);
    assert_eq!(
        shop.payments(&order),
        [(TransactionStatus::Completed, Satang(19_425)), (TransactionStatus::Cancelled, Satang(19_425)), (TransactionStatus::Completed, Satang(19_425))]
    );
}

#[test]
fn w8_overdue_lightning_expires_and_frees_its_part() {
    let mut shop = Shop::new("w8");
    let order = shop.t07_bill(None);
    shop.s().set_plan(&order, four()).unwrap();
    let p = shop.s().pay(&order, &PayTarget::Person(2), &lightning(Some(1_000)), None).unwrap();
    assert!(shop.s().expire_overdue(999).unwrap().is_empty());
    assert_eq!(shop.s().expire_overdue(1_000).unwrap(), std::slice::from_ref(&p));
    assert_eq!(rejected(shop.s().confirm(&p, None)), Rejection::NotPending, "an expired invoice cannot be confirmed");
    shop.s().pay(&order, &PayTarget::Person(2), &PaymentDetails::Cash, None).unwrap();
}

#[test]
fn w9_the_quote_is_frozen_when_checkout_starts() {
    let mut shop = Shop::new("w9");
    let order = shop.t07_bill(None);
    let before = shop.s().bill_state(&order).unwrap().quote;
    let mut settings = shop.s().settings().unwrap();
    settings.pricing = PricingSettings { service_charge: Rate(1_000), vat: Vat::Excluded(Rate(700)) };
    shop.s().save_settings(&settings).unwrap();
    shop.restart();
    assert_eq!(shop.s().bill_state(&order).unwrap().quote, before);
}

#[test]
fn w10_four_way_split_adds_up_to_the_bill_exactly() {
    let mut shop = Shop::new("w10");
    let order = shop.t07_bill(None);
    shop.s().set_plan(&order, four()).unwrap();
    let methods = [PaymentDetails::Cash, PaymentDetails::PromptPay { payload: "000201...".into(), serial: 3 }, lightning(None), PaymentDetails::Cash];
    for (i, m) in methods.iter().enumerate() {
        let p = shop.s().pay(&order, &PayTarget::Person(i as u32), m, None).unwrap();
        if !matches!(m, PaymentDetails::Cash) {
            shop.s().confirm(&p, None).unwrap();
        }
    }
    let amounts: Vec<i64> = shop.payments(&order).into_iter().map(|(_, a)| a.0).collect();
    assert_eq!(amounts, [9_713, 9_713, 9_712, 9_712]);
    assert_eq!(shop.s().bill_state(&order).unwrap().status, OrderStatus::Paid);
    let vat: i64 = shop.s().transactions_of_order(&order).unwrap().iter().map(|t| t.vat.0).sum();
    assert!((vat - 2_542).abs() <= 2, "VAT shares add up to the bill's VAT within rounding: {vat}");
}

#[test]
fn w13_w14_the_cart_and_its_notes_survive_a_restart() {
    let mut shop = Shop::new("w14");
    let order = shop.s().draft_for(Some("t5")).unwrap();
    shop.s().add_line(&order, &NewLine { note: Some("ไม่เผ็ด".into()), ..line("ข้าวกะเพราไก่", 9_000, 1) }).unwrap();
    let counter = shop.s().draft_for(None).unwrap();
    assert_ne!(order, counter, "each table and the counter have their own cart");
    shop.restart();
    assert_eq!(shop.s().draft_for(Some("t5")).unwrap(), order);
    let items = shop.s().order(&order).unwrap().unwrap().items;
    assert_eq!(items[0].note.as_deref(), Some("ไม่เผ็ด"));
}

#[test]
fn split_by_units_pays_each_item_once() {
    let mut shop = Shop::new("units");
    let order = shop.t07_bill(None);
    shop.s().set_plan(&order, SplitPlan::ByUnits).unwrap();
    shop.s().pay(&order, &PayTarget::Units(vec![0, 1]), &PaymentDetails::Cash, None).unwrap();
    assert_eq!(rejected(shop.s().pay(&order, &PayTarget::Units(vec![1, 2]), &PaymentDetails::Cash, None)), Rejection::AlreadyReserved);
    assert_eq!(rejected(shop.s().pay(&order, &PayTarget::Person(0), &PaymentDetails::Cash, None)), Rejection::WrongTarget);
    let p = shop.s().pay(&order, &PayTarget::Units(vec![2, 3, 4]), &PaymentDetails::PromptPay { payload: "0002".into(), serial: 9 }, None).unwrap();
    shop.restart();
    let bill = shop.s().bill_state(&order).unwrap().bill.unwrap();
    assert_eq!(bill.reservations.iter().map(|r| r.state).collect::<Vec<_>>(), [ReservationState::Completed, ReservationState::Pending]);
    assert_eq!(shop.s().confirm(&p, None).unwrap(), OrderStatus::Paid);
    assert_eq!(shop.payments(&order).iter().map(|(_, a)| a.0).sum::<i64>(), 38_850);
}

#[test]
fn w17_changing_method_keeps_the_old_invoice_on_record() {
    let mut shop = Shop::new("switch");
    let order = shop.t07_bill(None);
    shop.s().set_plan(&order, four()).unwrap();
    let ln = shop.s().pay(&order, &PayTarget::Person(2), &lightning(Some(5_000)), None).unwrap();
    shop.s().cancel(&ln, "เปลี่ยนวิธีจ่าย").unwrap();
    let cash = shop.s().pay(&order, &PayTarget::Person(2), &PaymentDetails::Cash, None).unwrap();
    assert_ne!(ln, cash, "the new method is a new payment row");
    let rows = shop.s().transactions_of_order(&order).unwrap();
    let old = rows.iter().find(|t| t.id == ln).unwrap();
    assert_eq!((old.status, old.lightning_invoice.is_some()), (TransactionStatus::Cancelled, true), "the invoice the customer saw stays on record");
    assert_eq!(rejected(shop.s().confirm(&ln, None)), Rejection::NotPending);
    assert_eq!(rejected(shop.s().cancel(&cash, "late")), Rejection::NotPending);
}

#[test]
fn w18_a_table_holds_one_unpaid_bill_at_a_time() {
    let mut shop = Shop::new("table-busy");
    let first = shop.t07_bill(Some("t5"));
    shop.s().pay(&first, &PayTarget::Remaining, &PaymentDetails::PromptPay { payload: "0002".into(), serial: 1 }, None).unwrap();
    let second = shop.s().draft_for(Some("t5")).unwrap();
    assert_ne!(first, second);
    shop.s().add_line(&second, &line("น้ำ", 1_000, 1)).unwrap();
    assert_eq!(rejected(shop.s().start_checkout(&second, SETTINGS)), Rejection::TableBusy);
    let t5 = shop.s().active_tables().unwrap().into_iter().find(|t| t.id == "t5").unwrap();
    assert_eq!(t5.current_order_id.as_deref(), Some(first.as_str()), "the table still points at the unpaid bill");
}

#[test]
fn back_to_cart_reopens_editing_and_frees_the_table() {
    let mut shop = Shop::new("back");
    let order = shop.t07_bill(Some("t5"));
    assert_eq!(shop.table_status(), TableStatus::Occupied);
    shop.s().back_to_cart(&order).unwrap();
    assert_eq!(shop.table_status(), TableStatus::Available);
    shop.s().add_line(&order, &line("น้ำเปล่า", 1_500, 1)).unwrap();
    assert_eq!(shop.s().start_checkout(&order, SETTINGS).unwrap().subtotal, Satang(40_500));
}

#[test]
fn a_free_bill_is_paid_at_checkout() {
    let mut shop = Shop::new("free");
    let order = shop.s().draft_for(None).unwrap();
    shop.s().add_line(&order, &line("ชิมฟรี", 0, 1)).unwrap();
    assert_eq!(shop.s().start_checkout(&order, SETTINGS).unwrap().total, Satang::ZERO);
    assert_eq!(shop.s().bill_state(&order).unwrap().status, OrderStatus::Paid);
}

#[test]
fn an_empty_cart_cannot_check_out() {
    let mut shop = Shop::new("empty");
    let order = shop.s().draft_for(None).unwrap();
    assert_eq!(rejected(shop.s().start_checkout(&order, SETTINGS)), Rejection::EmptyCart);
}

#[test]
fn paid_bills_show_in_the_dashboard() {
    let mut shop = Shop::new("dash");
    let order = shop.t07_bill(None);
    shop.s().pay(&order, &PayTarget::Remaining, &PaymentDetails::Cash, Some(&StaffId::cashier())).unwrap();
    let all = shop.s().transactions(&TransactionFilter::default()).unwrap();
    let day = &all[0].created_at[..10];
    let days = shop.s().daily_revenue(DateRange::parse("2000-01-01", "2999-12-31").unwrap(), &Sales::default()).unwrap();
    assert_eq!(days.len(), 1);
    assert_eq!(days[0].total, Satang(38_850));
    assert!(day.len() == 10);
}

#[test]
fn r8_a_split_receipt_shows_the_whole_bill_and_this_share() {
    let mut shop = Shop::new("receipt");
    let order = shop.t07_bill(None);
    shop.s().set_plan(&order, four()).unwrap();
    let mine = shop.s().pay(&order, &PayTarget::Person(1), &PaymentDetails::Cash, None).unwrap();
    shop.s().pay(&order, &PayTarget::Person(0), &lightning(None), None).unwrap();
    let r = shop.s().receipt(&mine).unwrap();
    assert_eq!((r.bill.total, r.bill.discount, r.bill.service_charge, r.bill.vat), (Satang(38_850), Satang(2_000), Satang(1_850), Satang(2_542)));
    assert_eq!(r.payment.amount, Satang(9_713));
    assert_eq!(r.other_payments.iter().map(|t| (t.status, t.amount)).collect::<Vec<_>>(), [(TransactionStatus::Pending, Satang(9_713))]);
    assert_eq!(r.items.len(), 4);
    assert!(r.vat_included);
}

#[test]
fn r3_a_renamed_menu_stays_one_best_seller() {
    let mut shop = Shop::new("rename");
    for name in ["ลาเต้เย็น", "ลาเต้เย็นสูตรใหม่"] {
        let order = shop.s().draft_for(None).unwrap();
        shop.s().add_line(&order, &NewLine { menu_id: Some("menu-ลาเต้เย็น".into()), ..line(name, 7_000, 1) }).unwrap();
        shop.s().start_checkout(&order, SETTINGS).unwrap();
        shop.s().pay(&order, &PayTarget::Remaining, &PaymentDetails::Cash, None).unwrap();
        let mut menu = shop.s().menu("menu-ลาเต้เย็น").unwrap().unwrap();
        menu.name = "ลาเต้เย็นสูตรใหม่".into();
        shop.s().save_menu(&menu).unwrap();
    }
    let top = shop.s().top_items(DateRange::parse("2000-01-01", "2999-12-31").unwrap(), &Sales::default(), 10).unwrap();
    assert_eq!(top.len(), 1);
    assert_eq!((top[0].name.as_str(), top[0].quantity), ("ลาเต้เย็นสูตรใหม่", 2));
}

#[test]
fn the_receipt_html_shows_the_bill_and_this_share() {
    let mut shop = Shop::new("receipt-html");
    let order = shop.t07_bill(None);
    shop.s().set_plan(&order, four()).unwrap();
    let mine = shop.s().pay(&order, &PayTarget::Person(0), &PaymentDetails::Cash, None).unwrap();
    let html = mekha_core::export::receipt_html(&shop.s().receipt(&mine).unwrap());
    for expected in ["ลาเต้เย็น", "−20.00", "ค่าบริการ", "25.42", "฿388.50", "ส่วนนี้ · เงินสด", "฿97.13", "ยังไม่ได้ชำระ</td><td class=r>291.37"] {
        assert!(html.contains(expected), "receipt lacks {expected}");
    }
}

#[test]
fn p1_p2_menu_lines_follow_the_menu_not_the_caller() {
    let mut shop = Shop::new("menu-lines");
    let groups = vec![
        OptionGroup {
            id: "size".into(),
            menu_id: "menu-ลาเต้เย็น".into(),
            name: "ขนาด".into(),
            required: true,
            multiple: false,
            items: vec![
                OptionItem { id: "s16".into(), group_id: "size".into(), name: "16 ออนซ์".into(), price_delta: Satang(0) },
                OptionItem { id: "s22".into(), group_id: "size".into(), name: "22 ออนซ์".into(), price_delta: Satang(1_500) },
            ],
        },
        OptionGroup {
            id: "extra".into(),
            menu_id: "menu-ลาเต้เย็น".into(),
            name: "เพิ่มเติม".into(),
            required: false,
            multiple: true,
            items: vec![
                OptionItem { id: "shot".into(), group_id: "extra".into(), name: "เพิ่มช็อต".into(), price_delta: Satang(2_000) },
                OptionItem { id: "less".into(), group_id: "extra".into(), name: "หวานน้อย".into(), price_delta: Satang(0) },
            ],
        },
    ];
    shop.s().set_menu_options("menu-ลาเต้เย็น", &groups).unwrap();
    let order = shop.s().draft_for(None).unwrap();
    let ids = |v: &[&str]| v.iter().map(|s| s.to_string()).collect::<Vec<_>>();
    let latte = "menu-ลาเต้เย็น";
    assert_eq!(rejected(shop.s().add_menu_line(&order, latte, &ids(&["shot"]), 1, None)), Rejection::MissingChoice("ขนาด".into()));
    assert_eq!(rejected(shop.s().add_menu_line(&order, latte, &ids(&["s16", "s22"]), 1, None)), Rejection::TooManyChoices("ขนาด".into()));
    assert_eq!(rejected(shop.s().add_menu_line(&order, latte, &ids(&["s22", "fake"]), 1, None)), Rejection::UnknownOption);
    shop.s().add_menu_line(&order, latte, &ids(&["s22", "shot", "less"]), 2, Some(" แยกน้ำแข็ง ")).unwrap();
    let line = &shop.s().order(&order).unwrap().unwrap().items[0];
    assert_eq!((line.unit_price, line.item_total, line.note.as_deref()), (Satang(1_000), Satang(9_000), Some("แยกน้ำแข็ง")), "price from the menu: (10 + 15 + 20) × 2");
    assert_eq!(line.selected_options.iter().map(|o| o.item_name.as_str()).collect::<Vec<_>>(), ["22 ออนซ์", "เพิ่มช็อต", "หวานน้อย"]);
    shop.s().set_available(latte, false).unwrap();
    assert_eq!(rejected(shop.s().add_menu_line(&order, latte, &ids(&["s16"]), 1, None)), Rejection::NotOnSale);
    shop.s().add_custom_line(&order, Satang(4_000), Some("ค่าส่ง Grab")).unwrap();
    let custom = &shop.s().order(&order).unwrap().unwrap().items[1];
    assert_eq!((custom.menu_name.as_str(), custom.menu_id.as_deref(), custom.note.as_deref()), ("ยอดกรอกเอง", None, Some("ค่าส่ง Grab")));
}

fn all_days() -> DateRange {
    DateRange::parse("2000-01-01", "2999-12-31").unwrap()
}

#[test]
fn v1_r2_a_voided_split_bill_leaves_every_report_but_stays_in_history() {
    let mut shop = Shop::new("void-paid");
    let order = shop.t07_bill(Some("t5"));
    shop.s().set_plan(&order, four()).unwrap();
    for i in 0..4 {
        shop.s().pay(&order, &PayTarget::Person(i), &PaymentDetails::Cash, Some(&StaffId::cashier())).unwrap();
    }
    let other = shop.s().draft_for(None).unwrap();
    shop.s().add_line(&other, &line("น้ำ", 1_000, 1)).unwrap();
    shop.s().start_checkout(&other, SETTINGS).unwrap();
    shop.s().pay(&other, &PayTarget::Remaining, &PaymentDetails::Cash, None).unwrap();
    let before = shop.s().sales_summary(all_days(), &Sales::default()).unwrap();

    shop.s().void_bill(&order, "ลูกค้ายกเลิก · คืนเงินสดครบ", &StaffId::owner()).unwrap();
    shop.restart();

    assert_eq!(shop.s().order(&order).unwrap().unwrap().status, OrderStatus::Voided);
    assert!(shop.payments(&order).iter().all(|(s, _)| *s == TransactionStatus::Voided), "every share is voided, not just one");
    assert_eq!(shop.s().transactions_of_order(&order).unwrap()[0].void_reason.as_deref(), Some("ลูกค้ายกเลิก · คืนเงินสดครบ"));
    let after = shop.s().sales_summary(all_days(), &Sales::default()).unwrap();
    assert_eq!((after.total, after.count), (before.total - Satang(38_850), before.count - 4));
    assert_eq!(shop.s().method_breakdown(all_days(), &Sales::default()).unwrap().iter().map(|m| m.total).sum::<Satang>(), after.total);
    let top = shop.s().top_items(all_days(), &Sales::default(), 10).unwrap();
    assert_eq!(top.iter().map(|t| t.quantity).sum::<u32>(), 1, "R2: the voided bill's items no longer count as sold");
    assert_eq!(shop.s().transactions(&TransactionFilter { status: Some(TransactionStatus::Voided), ..Default::default() }).unwrap().len(), 4);
    let audit = shop.s().audit_of(&order).unwrap();
    assert_eq!((audit.len(), audit[0].action.as_str(), audit[0].by.clone()), (1, "void", Some(StaffId::owner())));
    assert_eq!(shop.table_status(), TableStatus::Available);
}

#[test]
fn v2_a_parked_bill_can_be_voided_and_its_qr_dies_with_it() {
    let mut shop = Shop::new("void-open");
    let order = shop.t07_bill(Some("t5"));
    shop.s().set_plan(&order, four()).unwrap();
    shop.s().pay(&order, &PayTarget::Person(0), &PaymentDetails::Cash, None).unwrap();
    let qr = shop.s().pay(&order, &PayTarget::Person(1), &PaymentDetails::PromptPay { payload: "0002".into(), serial: 1 }, None).unwrap();
    shop.s().void_bill(&order, "ลูกค้าเดินออก", &StaffId::owner()).unwrap();
    assert_eq!(shop.payments(&order).iter().map(|(s, _)| *s).collect::<Vec<_>>(), [TransactionStatus::Voided, TransactionStatus::Cancelled]);
    assert_eq!(rejected(shop.s().confirm(&qr, None)), Rejection::NotPending, "a slip shown after the void cannot revive the bill");
    assert!(shop.s().open_bills().unwrap().is_empty());
    assert_eq!(shop.table_status(), TableStatus::Available);
}

#[test]
fn v3_a_void_needs_a_reason_and_happens_once() {
    let mut shop = Shop::new("void-rules");
    let order = shop.t07_bill(None);
    shop.s().pay(&order, &PayTarget::Remaining, &PaymentDetails::Cash, None).unwrap();
    assert_eq!(rejected(shop.s().void_bill(&order, "  ", &StaffId::owner())), Rejection::ReasonRequired);
    shop.s().void_bill(&order, "กดผิดรายการ", &StaffId::owner()).unwrap();
    assert_eq!(rejected(shop.s().void_bill(&order, "อีกครั้ง", &StaffId::owner())), Rejection::NotVoidable);
    assert_eq!(shop.s().audit_of(&order).unwrap().len(), 1);
    let cart = shop.s().draft_for(None).unwrap();
    shop.s().add_line(&cart, &line("น้ำ", 1_000, 1)).unwrap();
    assert_eq!(rejected(shop.s().void_bill(&cart, "ตะกร้า", &StaffId::owner())), Rejection::NotVoidable, "a cart is emptied, not voided");
}

#[test]
fn s6_back_to_cart_replaces_empty_draft_and_refuses_non_empty_draft() {
    let mut shop = Shop::new("s6");
    let o1 = shop.t07_bill(None);
    let empty_draft = shop.s().draft_for(None).unwrap();
    assert_ne!(o1, empty_draft);
    shop.s().back_to_cart(&o1).unwrap();
    assert_eq!(shop.s().bill_state(&o1).unwrap().status, OrderStatus::Draft);

    shop.s().start_checkout(&o1, SETTINGS).unwrap();
    let busy_draft = shop.s().draft_for(None).unwrap();
    shop.s().add_line(&busy_draft, &line("น้ำ", 1_000, 1)).unwrap();
    assert_eq!(rejected(shop.s().back_to_cart(&o1)), Rejection::DraftExists);
}

#[test]
fn s1_a_refused_qr_does_not_burn_a_serial() {
    let mut shop = Shop::new("s1-serial");
    let order = shop.t07_bill(None);
    shop.s().set_plan(&order, four()).unwrap();
    let qr = |serial| PaymentDetails::Lightning {
        invoice: "lnbc97130n1fixture".into(),
        verify_url: None,
        amount_sat: 2_857,
        btc_rate_thb: 3_400_000.0,
        expires_at: None,
        serial,
    };
    let serial_of = |shop: &mut Shop, id: &str| shop.s().transaction(id).unwrap().unwrap().serial_number;

    let stale = Some(Satang(38_850));
    assert_eq!(rejected(shop.s().pay_expecting(&order, &PayTarget::Person(0), stale, &qr(0), None)), Rejection::AmountChanged);
    let first = shop.s().pay_expecting(&order, &PayTarget::Person(0), Some(Satang(9_713)), &qr(0), None).unwrap();
    assert_eq!(serial_of(&mut shop, &first), Some(1), "the refused QR took no serial");
    let second = shop.s().pay_expecting(&order, &PayTarget::Person(1), Some(Satang(9_713)), &qr(0), None).unwrap();
    assert_eq!(serial_of(&mut shop, &second), Some(2));
}
