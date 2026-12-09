//! Menu files move between the Expo app and this one (docs/menu.md, M2 to M4).

use mekha_core::model::Menu;
use mekha_core::money::Satang;
use mekha_core::store::{ImportReport, Store};

/// The sample file in the workspace root, written for the Expo app.
const EXAMPLE: &str = include_str!("../../../mekha-restaurant-menu-example.json");

#[test]
fn the_old_apps_sample_file_imports() {
    let mut store = Store::open_in_memory().unwrap();
    let report = store.import_menu_json(EXAMPLE).unwrap();
    let menus = store.menus().unwrap();
    assert_eq!(report.menus as usize, menus.len());
    assert!(report.menus > 0);
    let fried_rice = menus.iter().find(|m| m.id == "rice_001").unwrap();
    assert_eq!((fried_rice.name.as_str(), fried_rice.price, fried_rice.category.as_deref()), ("ข้าวผัดไข่", Satang(4_500), Some("ข้าว")));
    assert!(store.categories().unwrap().iter().any(|c| c.name == "ข้าว"), "categories come with the menus");
    assert_eq!(store.import_menu_json(EXAMPLE).unwrap(), ImportReport { skipped_menus: report.menus, ..Default::default() }, "a second import adds nothing");
}

#[test]
fn export_then_import_keeps_hidden_menus_and_options() {
    let mut from = Store::open_in_memory().unwrap();
    from.import_menu_json(EXAMPLE).unwrap();
    let id = from.menus().unwrap()[0].id.clone();
    from.set_available(&id, false).unwrap();
    let json = from.export_menu_json(false, "2026-12-03T00:00:00Z").unwrap();

    let mut to = Store::open_in_memory().unwrap();
    to.import_menu_json(&json).unwrap();
    let a: Vec<(String, Satang, bool)> = from.menus().unwrap().into_iter().map(|m| (m.id, m.price, m.available)).collect();
    let b: Vec<(String, Satang, bool)> = to.menus().unwrap().into_iter().map(|m| (m.id, m.price, m.available)).collect();
    assert_eq!(a, b, "M1: a menu off sale survives the round trip");
}

#[test]
fn options_of_a_skipped_menu_are_not_imported() {
    let mut store = Store::open_in_memory().unwrap();
    store
        .save_menu(&Menu { id: "latte".into(), name: "ลาเต้ของร้าน".into(), price: Satang(6_000), category: None, image_path: None, available: true, sort_order: 0, created_at: String::new() })
        .unwrap();
    let file = r#"{"menus":[{"id":"latte","name":"ลาเต้","price":70},{"id":"mocha","name":"มอคค่า","price":80}],
        "option_groups":[{"id":"g1","menu_id":"latte","name":"นม","required":1},{"id":"g2","menu_id":"mocha","name":"ความหวาน"}],
        "option_items":[{"id":"i1","option_group_id":"g1","name":"นมโอ๊ต","price_delta":15},{"id":"i2","option_group_id":"g2","name":"หวานน้อย"}]}"#;
    let report = store.import_menu_json(file).unwrap();
    assert_eq!((report.menus, report.skipped_menus, report.option_groups, report.option_items), (1, 1, 1, 1));
    assert!(store.menu_options("latte").unwrap().is_empty(), "M3: the shop's own latte gets no options from the file");
    assert_eq!(store.menu_options("mocha").unwrap()[0].items[0].name, "หวานน้อย");
}

#[test]
fn a_bad_row_imports_nothing() {
    let mut store = Store::open_in_memory().unwrap();
    let file = r#"{"menus":[{"id":"a","name":"ชาเย็น","price":45},{"id":"b","name":"ฟรี?","price":-5}]}"#;
    assert!(store.import_menu_json(file).is_err(), "M4: a negative price is refused");
    assert!(store.menus().unwrap().is_empty(), "M2: and the good row before it is not kept");
    assert!(store.import_menu_json("not json").is_err());
}

#[test]
fn s7_s23_negative_option_delta_round_trips_and_colliding_option_ids_remap() {
    use mekha_core::model::{OptionGroup, OptionItem};
    let mut store = Store::open_in_memory().unwrap();
    store
        .save_menu(&Menu { id: "m1".into(), name: "ลาเต้".into(), price: Satang(7_000), category: Some("กาแฟ".into()), image_path: None, available: true, sort_order: 0, created_at: String::new() })
        .unwrap();
    store
        .set_menu_options(
            "m1",
            &[OptionGroup {
                id: "size".into(),
                menu_id: "m1".into(),
                name: "แก้ว".into(),
                required: false,
                multiple: false,
                items: vec![OptionItem { id: "own".into(), group_id: "size".into(), name: "นำแก้วมาเอง".into(), price_delta: Satang(-500) }],
            }],
        )
        .unwrap();
    let exported = store.export_menu_json(false, "2026-12-09T00:00:00Z").unwrap();
    let mut fresh = Store::open_in_memory().unwrap();
    fresh.import_menu_json(&exported).unwrap();
    assert_eq!(fresh.menu_options("m1").unwrap()[0].items[0].price_delta, Satang(-500));

    let colliding = r#"{"menus":[{"id":"m2","name":"มอคค่า","price":80,"category":"กาแฟ"}],
        "option_groups":[{"id":"size","menu_id":"m2","name":"ขนาด"}],
        "option_items":[{"id":"own","option_group_id":"size","name":"ใหญ่","price_delta":10}]}"#;
    let r = store.import_menu_json(colliding).unwrap();
    assert_eq!((r.menus, r.option_groups, r.option_items), (1, 1, 1));
    assert_eq!(store.menu_options("m2").unwrap()[0].items[0].name, "ใหญ่");
}
