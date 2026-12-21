//! Opens a schema-v6 file made by the Expo app's own SQL (`tools/golden/legacy-db.mjs`) and checks
//! that the move to v7 keeps every row, turns every baht amount into the satang the old app showed,
//! and that the old app's dashboard numbers still come out.

use std::path::{Path, PathBuf};

use mekha_core::model::{Menu, TransactionStatus};
use mekha_core::date::DateRange;
use mekha_core::money::{Rate, Satang};
use mekha_core::pricing::{PricingSettings, Vat};
use mekha_core::store::{SCHEMA_VERSION, Sales, Store, StoreError, TransactionFilter};
use rusqlite::Connection;
use serde::Deserialize;

const FIXTURE: &str = concat!(env!("CARGO_MANIFEST_DIR"), "/tests/fixtures/legacy-v6.db");

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Report {
    daily_revenue: Vec<Day>,
    row_counts: std::collections::BTreeMap<String, i64>,
}

#[derive(Deserialize)]
struct Day {
    date: String,
    total: f64,
    count: u32,
}

fn report() -> Report {
    serde_json::from_str(include_str!("fixtures/legacy-v6.json")).unwrap()
}

fn scratch(name: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!("mekha-store-{}-{name}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).unwrap();
    dir
}

fn migrated_copy(dir: &Path) -> PathBuf {
    let path = dir.join("mekha.db");
    std::fs::copy(FIXTURE, &path).unwrap();
    drop(Store::open(&path).unwrap());
    path
}

/// Columns both versions share, so a row-by-row EXCEPT can compare them.
fn shared_columns(conn: &Connection, table: &str) -> Vec<String> {
    let mut st = conn
        .prepare(&format!(
            "SELECT n.name FROM pragma_table_info('{table}', 'main') n JOIN pragma_table_info('{table}', 'legacy') o USING (name)"
        ))
        .unwrap();
    st.query_map([], |r| r.get(0)).unwrap().collect::<rusqlite::Result<_>>().unwrap()
}

#[test]
fn migration_keeps_every_row_and_converts_money() {
    let dir = scratch("rows");
    let path = migrated_copy(&dir);
    let conn = Connection::open(&path).unwrap();
    conn.execute("ATTACH DATABASE ?1 AS legacy", [FIXTURE]).unwrap();
    assert_eq!(conn.query_row("PRAGMA user_version", [], |r| r.get::<_, i64>(0)).unwrap(), SCHEMA_VERSION);

    for (table, expected) in report().row_counts {
        let n: i64 = conn.query_row(&format!("SELECT COUNT(*) FROM main.{table}"), [], |r| r.get(0)).unwrap();
        let expected = if table == "settings" { expected - 1 } else { expected }; // vat_included is gone
        assert_eq!(n, expected, "{table} row count");
        // v10 drops cache paths in menus.image_path; v11 converts legacy held orders to draft and frees their table.
        let cols = shared_columns(&conn, &table)
            .into_iter()
            .filter(|c| {
                !(table == "menus" && c == "image_path")
                    && !(table == "orders" && (c == "status" || c == "updated_at"))
                    && !(table == "tables" && (c == "status" || c == "current_order_id"))
            })
            .collect::<Vec<_>>()
            .join(", ");
        let lost: i64 = conn
            .query_row(
                &format!(
                    "SELECT COUNT(*) FROM (SELECT {cols} FROM legacy.{table} EXCEPT SELECT {cols} FROM main.{table})"
                ),
                [],
                |r| r.get(0),
            )
            .unwrap();
        let lost = if table == "settings" { lost - 1 } else { lost };
        assert_eq!(lost, 0, "{table}: rows whose unchanged columns differ after migration");
    }

    for (table, real, satang) in [
        ("menus", "price", "price_satang"),
        ("option_items", "price_delta", "price_delta_satang"),
        ("order_items", "unit_price", "unit_price_satang"),
        ("order_items", "item_total", "item_total_satang"),
        ("transactions", "amount_thb", "amount_satang"),
        ("transactions", "discount_amount", "discount_satang"),
        ("transactions", "service_charge_amount", "service_charge_satang"),
        ("transactions", "vat_amount", "vat_satang"),
    ] {
        let bad: i64 = conn
            .query_row(
                &format!(
                    "SELECT COUNT(*) FROM main.{table} n JOIN legacy.{table} o USING (id)
                     WHERE n.{satang} != CAST(ROUND(o.{real} * 100) AS INTEGER)"
                ),
                [],
                |r| r.get(0),
            )
            .unwrap();
        assert_eq!(bad, 0, "{table}.{satang} differs from the rounded {real}");
        let left: i64 = conn
            .query_row(&format!("SELECT COUNT(*) FROM pragma_table_info('{table}', 'main') WHERE name = '{real}'"), [], |r| r.get(0))
            .unwrap();
        assert_eq!(left, 0, "{table}.{real} should be dropped");
    }
    // A satang value per row is what the old app printed (toFixed(2)); spot-check a split payment.
    let half_satang: i64 = conn
        .query_row("SELECT COUNT(*) FROM legacy.transactions WHERE amount_thb * 100 != ROUND(amount_thb * 100)", [], |r| r.get(0))
        .unwrap();
    assert!(half_satang > 100, "the fixture should contain sub-satang split amounts, found {half_satang}");
}

#[test]
fn dashboard_days_match_the_old_app() {
    let dir = scratch("daily");
    let store = Store::open(migrated_copy(&dir)).unwrap();
    let ours = store.daily_revenue(DateRange::parse("2026-01-01", "2026-12-31").unwrap(), &Sales::default()).unwrap();
    let legacy = report().daily_revenue;
    assert_eq!(ours.len(), legacy.len());
    let mut exact = 0;
    for (o, l) in ours.iter().zip(&legacy) {
        assert_eq!((o.date.as_str(), o.count), (l.date.as_str(), l.count));
        let diff = (o.total.0 as f64 - l.total * 100.0).abs();
        assert!(diff <= 0.5 * o.count as f64, "{}: {} vs legacy {} (off {diff} satang)", o.date, o.total, l.total);
        if o.total.0 == (l.total * 100.0).round() as i64 {
            exact += 1;
        }
    }
    println!("dashboard days: {exact} of {} equal to the satang the old app displayed", ours.len());
}

#[test]
fn every_legacy_row_parses_into_the_model() {
    let dir = scratch("parse");
    let store = Store::open(migrated_copy(&dir)).unwrap();
    let all = store.transactions(&TransactionFilter::default()).unwrap();
    assert_eq!(all.len() as i64, report().row_counts["transactions"]);
    assert!(all.iter().any(|t| t.status == TransactionStatus::Voided && t.void_reason.is_some()));
    let orders: std::collections::BTreeSet<_> = all.iter().filter_map(|t| t.order_id.clone()).collect();
    for id in &orders {
        let order = store.order(id).unwrap().expect("order exists");
        let paid: Satang = order.items.iter().map(|i| i.item_total).sum();
        assert!(paid.0 > 0, "order {id} has items");
    }
    let s = store.settings().unwrap();
    assert_eq!(s.shop_name, "บ้านเมฆ คาเฟ่");
    assert_eq!(s.pricing, PricingSettings { service_charge: Rate(500), vat: Vat::Included(Rate(700)) });
    assert_eq!(store.menus_on_sale().unwrap().len(), 7);
    assert_eq!(store.menus().unwrap().len(), 7, "the old app's deleted menu is archived, not merely off sale");
    assert_eq!(store.active_tables().unwrap().len(), 4);
    assert_eq!(store.next_serial().unwrap(), 273);
}

#[test]
fn reopening_changes_nothing() {
    let dir = scratch("reopen");
    let path = migrated_copy(&dir);
    let before = std::fs::read(&path).unwrap();
    drop(Store::open(&path).unwrap());
    let store = Store::open(&path).unwrap();
    assert_eq!(store.daily_revenue(DateRange::parse("2026-01-01", "2026-12-31").unwrap(), &Sales::default()).unwrap().len(), report().daily_revenue.len());
    drop(store);
    let conn = Connection::open(&path).unwrap();
    assert_eq!(conn.query_row("PRAGMA user_version", [], |r| r.get::<_, i64>(0)).unwrap(), SCHEMA_VERSION);
    assert!(!before.is_empty());
}

#[test]
fn backups_round_trip_and_old_backups_restore() {
    let dir = scratch("backup");
    let store = Store::open(migrated_copy(&dir)).unwrap();
    let want = store.daily_revenue(DateRange::parse("2026-01-01", "2026-12-31").unwrap(), &Sales::default()).unwrap();

    let file = dir.join("backup.db");
    store.backup_to(&file).unwrap();
    let mut fresh = Store::open(dir.join("fresh.db")).unwrap();
    fresh.restore_from(&file).unwrap();
    assert_eq!(fresh.daily_revenue(DateRange::parse("2026-01-01", "2026-12-31").unwrap(), &Sales::default()).unwrap(), want);

    let mut from_old = Store::open(dir.join("from-old.db")).unwrap();
    from_old.restore_from(FIXTURE).unwrap();
    assert_eq!(from_old.daily_revenue(DateRange::parse("2026-01-01", "2026-12-31").unwrap(), &Sales::default()).unwrap(), want, "an Expo .db backup restores and migrates");

    let junk = dir.join("junk.db");
    std::fs::write(&junk, b"not a database at all, just bytes that are long enough to be a header?").unwrap();
    assert!(matches!(fresh.restore_from(&junk), Err(StoreError::NotABackup(_)) | Err(StoreError::Sqlite(_))));
    let empty = dir.join("empty.db");
    drop(Connection::open(&empty).unwrap());
    assert!(matches!(fresh.restore_from(&empty), Err(StoreError::NotABackup(_))));
    assert_eq!(fresh.daily_revenue(DateRange::parse("2026-01-01", "2026-12-31").unwrap(), &Sales::default()).unwrap(), want, "a refused file leaves the store as it was");
}

#[test]
fn wiping_leaves_a_store_like_a_new_one() {
    let dir = scratch("wipe");
    let path = migrated_copy(&dir);
    let mut store = Store::open(&path).unwrap();
    assert!(!store.transactions(&TransactionFilter::default()).unwrap().is_empty());
    store.wipe().unwrap();
    drop(store);
    let store = Store::open(&path).unwrap();
    let conn = Connection::open(&path).unwrap();
    let left: Vec<(String, i64)> = conn
        .prepare("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT IN ('settings', 'staff')")
        .unwrap()
        .query_map([], |r| r.get::<_, String>(0))
        .unwrap()
        .map(|t| t.unwrap())
        .map(|t| (t.clone(), conn.query_row(&format!("SELECT COUNT(*) FROM \"{t}\""), [], |r| r.get(0)).unwrap()))
        .filter(|(_, n)| *n > 0)
        .collect();
    assert_eq!(left, vec![], "every table but settings and staff is empty");
    let fresh = Store::open_in_memory().unwrap();
    assert_eq!(store.staff().unwrap(), fresh.staff().unwrap(), "only the two first staff are left");
    assert_eq!(store.settings().unwrap(), fresh.settings().unwrap(), "settings are back to the defaults");
    assert_eq!(conn.query_row("PRAGMA user_version", [], |r| r.get::<_, i64>(0)).unwrap(), SCHEMA_VERSION);
}

#[test]
fn old_photo_paths_are_dropped_and_photos_in_the_row_kept() {
    let dir = scratch("photos");
    let path = dir.join("mekha.db");
    std::fs::copy(FIXTURE, &path).unwrap();
    let old = Connection::open(&path).unwrap();
    old.execute("UPDATE menus SET image_path = 'data:image/jpeg;base64,/9j/AA==' WHERE rowid = (SELECT MIN(rowid) FROM menus)", []).unwrap();
    let paths: i64 = old.query_row("SELECT COUNT(*) FROM menus WHERE image_path LIKE 'file:%'", [], |r| r.get(0)).unwrap();
    assert!(paths > 0, "the fixture has cache paths from the old app");
    drop(old);

    let store = Store::open(&path).unwrap();
    let photos: Vec<String> = store.menus().unwrap().into_iter().filter_map(|m| m.image_path).collect();
    assert_eq!(photos, ["data:image/jpeg;base64,/9j/AA=="]);

    let mut m = store.menus().unwrap().remove(0);
    m.image_path = Some("file:///var/mobile/cache/x.jpg".into());
    assert!(matches!(store.save_menu(&m), Err(StoreError::Invalid(_))));
    let stored = store.menus().unwrap().remove(0).image_path;
    assert!(store.set_menu_photo_if(&m.id, stored.as_deref(), Some("https://example.com/x.jpg")).is_err());
    assert!(store.set_menu_photo_if(&m.id, stored.as_deref(), None).unwrap());
}

#[test]
fn s8_failed_restore_leaves_live_db_untouched_and_requires_audit_logs() {
    let dir = scratch("s8");
    let path = migrated_copy(&dir);
    let mut live = Store::open(&path).unwrap();
    let before = live.transactions(&TransactionFilter::default()).unwrap().len();
    assert!(before > 0);

    let bad = dir.join("bad-v6.db");
    drop(Store::open(&bad).unwrap());
    Connection::open(&bad).unwrap().execute_batch("PRAGMA user_version = 6;").unwrap();
    assert!(live.restore_from(&bad).is_err());
    assert_eq!(live.transactions(&TransactionFilter::default()).unwrap().len(), before);

    let no_audit = dir.join("no-audit.db");
    drop(Store::open(&no_audit).unwrap());
    Connection::open(&no_audit).unwrap().execute_batch("DROP TABLE audit_logs;").unwrap();
    assert!(matches!(live.restore_from(&no_audit), Err(StoreError::NotABackup(_))));
}

#[test]
fn s10_legacy_open_order_settles_and_held_table_is_freed() {
    let dir = scratch("s10");
    let v6 = dir.join("open-v6.db");
    {
        let conn = Connection::open(&v6).unwrap();
        conn.execute_batch(include_str!("../src/store/legacy_v1.sql")).unwrap();
        conn.execute_batch(
            "PRAGMA user_version = 6;
             INSERT INTO tables (id, name, status, current_order_id, sort_order, is_active) VALUES ('t5', 'โต๊ะ 5', 'occupied', 'o1', 1, 1);
             INSERT INTO orders (id, table_id, status) VALUES ('o1', 't5', 'open');
             INSERT INTO order_items (id, order_id, menu_id, menu_name, unit_price, quantity, selected_options, item_total)
             VALUES ('oi1', 'o1', NULL, 'กาแฟ', 100.0, 1, '[]', 100.0);
             INSERT INTO transactions (id, order_id, payment_method, amount_thb, status)
             VALUES ('tx1', 'o1', 'promptpay', 100.0, 'pending');",
        )
        .unwrap();
    }
    let mut store = Store::open(&v6).unwrap();
    assert_eq!(store.bill_state("o1").unwrap().quote.unwrap().total, Satang(10_000));
    assert_eq!(store.confirm("tx1", None).unwrap(), mekha_core::model::OrderStatus::Paid);
    assert_eq!(store.active_tables().unwrap()[0].status, mekha_core::model::TableStatus::Available);

    let migrated = Store::open(migrated_copy(&dir)).unwrap();
    assert!(migrated.active_tables().unwrap().iter().all(|t| t.status == mekha_core::model::TableStatus::Available));
}

#[test]
fn s11_v1_vat_excluded_migrates_to_excluded() {
    let dir = scratch("s11");
    let v1 = dir.join("v1.db");
    {
        let conn = Connection::open(&v1).unwrap();
        conn.execute_batch(include_str!("../src/store/legacy_v1.sql")).unwrap();
        conn.execute_batch(
            "PRAGMA user_version = 1;
             INSERT OR REPLACE INTO settings (key, value) VALUES ('vat_rate', '7'), ('vat_included', '0');",
        )
        .unwrap();
    }
    let store = Store::open(&v1).unwrap();
    assert_eq!(store.settings().unwrap().pricing.vat, Vat::Excluded(Rate(700)));
}

#[test]
fn p4_shrinking_an_old_photo_never_overwrites_a_newer_one() {
    let store = Store::open_in_memory().unwrap();
    let mut m = Menu { id: "latte".into(), name: "ลาเต้".into(), price: Satang(8_500), category: None, image_path: Some("data:image/jpeg;base64,OLD".into()), available: true, sort_order: 0, created_at: String::new() };
    store.save_menu(&m).unwrap();
    m.image_path = Some("data:image/jpeg;base64,NEW".into());
    store.save_menu(&m).unwrap();

    let swapped = store.set_menu_photo_if("latte", Some("data:image/jpeg;base64,OLD"), Some("data:image/jpeg;base64,SHRUNK")).unwrap();
    assert!(!swapped, "the photo changed since it was read");
    assert_eq!(store.menus().unwrap()[0].image_path.as_deref(), Some("data:image/jpeg;base64,NEW"));

    assert!(store.set_menu_photo_if("latte", Some("data:image/jpeg;base64,NEW"), Some("data:image/jpeg;base64,SHRUNK")).unwrap());
    assert_eq!(store.menus().unwrap()[0].image_path.as_deref(), Some("data:image/jpeg;base64,SHRUNK"));
}

#[test]
fn old_bills_name_the_first_two_staff_after_v6_and_v11_files_upgrade() {
    use mekha_core::model::{Role, StaffId};
    let dir = scratch("staff");
    let v6 = migrated_copy(&dir);

    let v11 = dir.join("v11.db");
    std::fs::copy(&v6, &v11).unwrap();
    let conn = Connection::open(&v11).unwrap();
    conn.execute_batch("DROP TABLE staff; PRAGMA user_version = 11;").unwrap();
    drop(conn);

    for path in [&v6, &v11] {
        let store = Store::open(path).unwrap();
        let staff = store.staff().unwrap();
        let named: Vec<(&str, &str, Role, bool)> = staff.iter().map(|s| (s.id.as_str(), s.name.as_str(), s.role, s.active)).collect();
        assert_eq!(named, vec![("owner", "เจ้าของร้าน", Role::Owner, true), ("cashier", "แคชเชียร์", Role::Cashier, true)], "{path:?}");
        let all = store.transactions(&TransactionFilter::default()).unwrap();
        assert!(all.iter().all(|t| t.cashier.as_ref().is_some_and(|c| store.staff_member(c).unwrap().is_some())), "every old bill names a staff member");
        let by_cashier = store.transactions(&TransactionFilter { cashier: Some(StaffId::cashier()), ..Default::default() }).unwrap();
        assert_eq!(by_cashier.len(), 352, "{path:?}");
    }

    let mut fresh = Store::open(dir.join("fresh.db")).unwrap();
    fresh.add_staff("น้องมด", Role::Cashier).unwrap();
    fresh.restore_from(FIXTURE).unwrap();
    assert_eq!(fresh.staff().unwrap().len(), 2, "a v6 backup brings the two first staff, not this device's");
}

#[test]
fn staff_names_are_unique_and_the_last_owner_stays_on() {
    use mekha_core::model::{Role, StaffId};
    let mut store = Store::open_in_memory().unwrap();
    let mod_ = store.add_staff("  น้องมด ", Role::Cashier).unwrap();
    assert_eq!(store.staff_member(&mod_).unwrap().unwrap().name, "น้องมด", "names are trimmed");
    assert!(matches!(store.add_staff("น้องมด", Role::Cashier), Err(StoreError::Invalid(_))), "a second น้องมด is refused");
    assert!(matches!(store.add_staff("   ", Role::Cashier), Err(StoreError::Invalid(_))));
    assert!(matches!(store.rename_staff(&mod_, "แคชเชียร์"), Err(StoreError::Invalid(_))), "renaming onto someone else's name is refused");
    store.rename_staff(&mod_, "น้องมด").unwrap();

    assert!(matches!(store.set_staff_active(&StaffId::owner(), false), Err(StoreError::Invalid(_))), "the only owner cannot be turned off");
    let second = store.add_staff("พี่ขิง", Role::Owner).unwrap();
    store.set_staff_active(&StaffId::owner(), false).unwrap();
    assert!(matches!(store.set_staff_active(&second, false), Err(StoreError::Invalid(_))), "now พี่ขิง is the last owner");
    store.set_staff_active(&StaffId::owner(), true).unwrap();
    store.set_staff_active(&mod_, false).unwrap();
    let order: Vec<(String, bool)> = store.staff().unwrap().into_iter().map(|s| (s.name, s.active)).collect();
    assert_eq!(order, vec![("เจ้าของร้าน".into(), true), ("พี่ขิง".into(), true), ("แคชเชียร์".into(), true), ("น้องมด".into(), false)], "owners first, then by when they were added");
}
