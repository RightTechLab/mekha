//! Menus, their options, categories and tables: what the shop sells and where.

use rusqlite::{OptionalExtension, Row, params};

use super::{Result, Store, StoreError, parse_enum};
use crate::model::{Category, Menu, OptionGroup, OptionItem, Table, TableStatus};
use crate::money::Satang;

/// A photo is a `data:image/...` URL kept in the row, so backups and menu JSON carry it.
pub fn is_photo(v: &str) -> bool {
    v.starts_with("data:image/")
}

fn check_photo(v: Option<&str>) -> Result<()> {
    match v {
        Some(p) if !is_photo(p) => Err(StoreError::Invalid("รูปเมนูต้องเป็นรูปที่เก็บไว้ในแอป".into())),
        _ => Ok(()),
    }
}

const MENU_COLUMNS: &str = "id, name, price_satang, category, image_path, is_active, sort_order, created_at";

fn menu(r: &Row) -> rusqlite::Result<Menu> {
    Ok(Menu {
        id: r.get(0)?,
        name: r.get(1)?,
        price: Satang(r.get(2)?),
        category: r.get(3)?,
        image_path: r.get(4)?,
        available: r.get(5)?,
        sort_order: r.get(6)?,
        created_at: r.get(7)?,
    })
}

impl Store {
    /// What the till offers: menus on sale, by category, then sort order, then name.
    /// In the owner's category order, then each category's own order. Menus without a category come last.
    pub fn menus_on_sale(&self) -> Result<Vec<Menu>> {
        self.menus_where("is_active = 1 AND archived = 0")
    }

    /// What the menu manager lists: every menu not deleted, on sale or not.
    pub fn menus(&self) -> Result<Vec<Menu>> {
        self.menus_where("archived = 0")
    }

    fn menus_where(&self, condition: &str) -> Result<Vec<Menu>> {
        let mut st = self.conn.prepare(&format!(
            "SELECT {MENU_COLUMNS} FROM menus WHERE {condition}
             ORDER BY (SELECT c.sort_order FROM categories c WHERE lower(c.name) = lower(TRIM(menus.category))) IS NULL,
                      (SELECT c.sort_order FROM categories c WHERE lower(c.name) = lower(TRIM(menus.category))),
                      category, sort_order, name"
        ))?;
        Ok(st.query_map([], menu)?.collect::<rusqlite::Result<_>>()?)
    }

    pub fn menu(&self, id: &str) -> Result<Option<Menu>> {
        Ok(self
            .conn
            .query_row(&format!("SELECT {MENU_COLUMNS} FROM menus WHERE id = ?1"), [id], menu)
            .optional()?)
    }

    /// Inserts or replaces a menu, and creates its category when the name is new.
    pub fn save_menu(&self, m: &Menu) -> Result<()> {
        if m.price < Satang::ZERO {
            return Err(StoreError::Invalid("menu price cannot be negative".into()));
        }
        check_photo(m.image_path.as_deref())?;
        if let Some(name) = &m.category {
            self.ensure_category(name)?;
        }
        self.conn.execute(
            "INSERT INTO menus (id, name, price_satang, category, image_path, is_active, sort_order)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
             ON CONFLICT(id) DO UPDATE SET name = ?2, price_satang = ?3, category = ?4, image_path = ?5,
                                           is_active = ?6, sort_order = ?7",
            params![m.id, m.name.trim(), m.price.0, m.category.as_deref().map(str::trim), m.image_path, m.available, m.sort_order],
        )?;
        Ok(())
    }

    /// Replaces a menu's photo, or removes it with `None`.
    pub fn set_menu_photo(&self, id: &str, photo: Option<&str>) -> Result<()> {
        check_photo(photo)?;
        self.conn.execute("UPDATE menus SET image_path = ?2 WHERE id = ?1", params![id, photo])?;
        Ok(())
    }

    /// Replaces a menu's photo only when the stored photo still equals `expected`.
    pub fn set_menu_photo_if(&self, id: &str, expected: Option<&str>, photo: Option<&str>) -> Result<bool> {
        check_photo(photo)?;
        let changed = self.conn.execute(
            "UPDATE menus SET image_path = ?3 WHERE id = ?1 AND image_path IS ?2",
            params![id, expected, photo],
        )?;
        Ok(changed > 0)
    }

    pub fn tables_with_draft_items(&self) -> Result<std::collections::HashSet<String>> {
        let mut st = self.conn.prepare(
            "SELECT DISTINCT o.table_id FROM orders o
             JOIN order_items oi ON oi.order_id = o.id
             WHERE o.status = 'draft' AND o.table_id IS NOT NULL",
        )?;
        let ids = st.query_map([], |r| r.get::<_, String>(0))?.collect::<rusqlite::Result<Vec<_>>>()?;
        Ok(ids.into_iter().collect())
    }

    /// Puts a menu on sale or takes it off, without deleting it.
    pub fn set_available(&self, id: &str, available: bool) -> Result<()> {
        self.conn.execute("UPDATE menus SET is_active = ?2 WHERE id = ?1", params![id, available])?;
        Ok(())
    }

    /// Deletes a menu from the manager and the till. Past orders keep pointing at it.
    pub fn archive_menu(&self, id: &str) -> Result<()> {
        self.conn.execute("UPDATE menus SET archived = 1, is_active = 0 WHERE id = ?1", [id])?;
        Ok(())
    }

    pub fn menu_options(&self, menu_id: &str) -> Result<Vec<OptionGroup>> {
        let mut groups = self.conn.prepare(
            "SELECT id, menu_id, name, required, multiple FROM option_groups WHERE menu_id = ?1 ORDER BY rowid",
        )?;
        let mut items = self.conn.prepare(
            "SELECT id, option_group_id, name, price_delta_satang FROM option_items
             WHERE option_group_id = ?1 ORDER BY rowid",
        )?;
        let mut out = groups
            .query_map([menu_id], |r| {
                Ok(OptionGroup {
                    id: r.get(0)?,
                    menu_id: r.get(1)?,
                    name: r.get(2)?,
                    required: r.get(3)?,
                    multiple: r.get(4)?,
                    items: vec![],
                })
            })?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        for g in &mut out {
            g.items = items
                .query_map([&g.id], |r| {
                    Ok(OptionItem { id: r.get(0)?, group_id: r.get(1)?, name: r.get(2)?, price_delta: Satang(r.get(3)?) })
                })?
                .collect::<rusqlite::Result<_>>()?;
        }
        Ok(out)
    }

    /// Replaces every option group of a menu with `groups`, items included.
    pub fn set_menu_options(&mut self, menu_id: &str, groups: &[OptionGroup]) -> Result<()> {
        let tx = self.conn.transaction()?;
        tx.execute("DELETE FROM option_groups WHERE menu_id = ?1", [menu_id])?;
        for g in groups {
            tx.execute(
                "INSERT INTO option_groups (id, menu_id, name, required, multiple) VALUES (?1, ?2, ?3, ?4, ?5)",
                params![g.id, menu_id, g.name, g.required, g.multiple],
            )?;
            for i in &g.items {
                tx.execute(
                    "INSERT INTO option_items (id, option_group_id, name, price_delta_satang) VALUES (?1, ?2, ?3, ?4)",
                    params![i.id, g.id, i.name, i.price_delta.0],
                )?;
            }
        }
        tx.commit()?;
        Ok(())
    }

    pub fn categories(&self) -> Result<Vec<Category>> {
        let mut st = self.conn.prepare("SELECT id, name, color, sort_order FROM categories ORDER BY sort_order, name")?;
        Ok(st
            .query_map([], |r| Ok(Category { id: r.get(0)?, name: r.get(1)?, color: r.get(2)?, sort_order: r.get(3)? }))?
            .collect::<rusqlite::Result<_>>()?)
    }

    /// Inserts or updates a category. A second category with the same name, any case, is refused.
    pub fn save_category(&self, c: &Category) -> Result<()> {
        let name = c.name.trim();
        if name.is_empty() {
            return Err(StoreError::Invalid("a category needs a name".into()));
        }
        let clash: Option<String> = self
            .conn
            .query_row("SELECT id FROM categories WHERE lower(name) = lower(?1) AND id != ?2", params![name, c.id], |r| r.get(0))
            .optional()?;
        if clash.is_some() {
            return Err(StoreError::Invalid(format!("a category named {name:?} already exists")));
        }
        let old_name: Option<String> = self
            .conn
            .query_row("SELECT name FROM categories WHERE id = ?1", [&c.id], |r| r.get(0))
            .optional()?;
        self.conn.execute_batch("SAVEPOINT save_category")?;
        let res = (|| -> Result<()> {
            self.conn.execute(
                "INSERT INTO categories (id, name, color, sort_order) VALUES (?1, ?2, ?3, ?4)
                 ON CONFLICT(id) DO UPDATE SET name = ?2, color = ?3, sort_order = ?4",
                params![c.id, name, c.color, c.sort_order],
            )?;
            if let Some(prev) = old_name.as_deref()
                && prev != name
            {
                self.conn.execute(
                    "UPDATE menus SET category = ?1 WHERE lower(TRIM(category)) = lower(?2)",
                    params![name, prev],
                )?;
            }
            Ok(())
        })();
        match res {
            Ok(()) => {
                self.conn.execute_batch("RELEASE SAVEPOINT save_category")?;
                Ok(())
            }
            Err(e) => {
                let _ = self.conn.execute_batch("ROLLBACK TO SAVEPOINT save_category; RELEASE SAVEPOINT save_category;");
                Err(e)
            }
        }
    }

    /// Puts categories in the order given; ids not listed keep their place after them.
    pub fn reorder_categories(&mut self, ids: &[String]) -> Result<()> {
        let tx = self.conn.transaction()?;
        tx.execute("UPDATE categories SET sort_order = sort_order + ?1", [ids.len() as i64])?;
        for (i, id) in ids.iter().enumerate() {
            tx.execute("UPDATE categories SET sort_order = ?2 WHERE id = ?1", params![id, i as i64])?;
        }
        tx.commit()?;
        Ok(())
    }

    /// Deletes a category that no menu (on sale or not) uses.
    pub fn delete_category(&self, id: &str) -> Result<()> {
        let in_use: i64 = self.conn.query_row(
            "SELECT COUNT(*) FROM menus m JOIN categories c ON lower(TRIM(m.category)) = lower(c.name)
             WHERE c.id = ?1 AND m.archived = 0",
            [id],
            |r| r.get(0),
        )?;
        if in_use > 0 {
            return Err(StoreError::Invalid(format!("{in_use} menus still use this category")));
        }
        self.conn.execute("DELETE FROM categories WHERE id = ?1", [id])?;
        Ok(())
    }

    fn ensure_category(&self, name: &str) -> Result<()> {
        let name = name.trim();
        if name.is_empty() {
            return Ok(());
        }
        self.conn.execute(
            "INSERT INTO categories (id, name, color, sort_order)
             SELECT lower(hex(randomblob(16))), ?1, NULL, (SELECT COALESCE(MAX(sort_order), -1) + 1 FROM categories)
             WHERE NOT EXISTS (SELECT 1 FROM categories WHERE lower(name) = lower(?1))",
            [name],
        )?;
        Ok(())
    }

    pub fn all_table_names(&self) -> Result<std::collections::HashMap<String, String>> {
        let mut st = self.conn.prepare("SELECT id, name FROM tables")?;
        let pairs = st
            .query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)))?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        Ok(pairs.into_iter().collect())
    }

    pub fn active_tables(&self) -> Result<Vec<Table>> {
        let mut st = self.conn.prepare(
            "SELECT id, name, sort_order, status, current_order_id FROM tables
             WHERE is_active = 1 ORDER BY sort_order ASC, name ASC",
        )?;
        let rows = st
            .query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get::<_, String>(3)?, r.get(4)?)))?
            .collect::<rusqlite::Result<Vec<(String, String, i64, String, Option<String>)>>>()?;
        rows.into_iter()
            .map(|(id, name, sort_order, status, current_order_id)| {
                Ok(Table {
                    id,
                    name,
                    sort_order,
                    status: parse_enum("tables", "status", status, TableStatus::parse)?,
                    current_order_id,
                })
            })
            .collect()
    }

    pub fn save_table(&self, t: &Table) -> Result<()> {
        self.conn.execute(
            "INSERT INTO tables (id, name, sort_order, status, current_order_id) VALUES (?1, ?2, ?3, ?4, ?5)
             ON CONFLICT(id) DO UPDATE SET name = ?2, sort_order = ?3, status = ?4, current_order_id = ?5",
            params![t.id, t.name, t.sort_order, t.status.as_str(), t.current_order_id],
        )?;
        Ok(())
    }

    /// Makes exactly `count` tables active, named "โต๊ะ 1" up: new ones are added (or brought
    /// back) at the end, and the last ones are retired. Refused while a table to retire has a bill.
    pub fn set_table_count(&mut self, count: u32) -> Result<()> {
        let tx = self.conn.transaction()?;
        set_table_count_in(&tx, count)?;
        tx.commit()?;
        Ok(())
    }

    /// Saves settings and updates active table count atomically in one transaction.
    pub fn save_settings_and_tables(&mut self, s: &super::Settings, table_count: u32) -> Result<()> {
        let tx = self.conn.transaction()?;
        super::settings::save_settings_in(&tx, s)?;
        set_table_count_in(&tx, table_count)?;
        tx.commit()?;
        Ok(())
    }

    pub fn deactivate_table(&self, id: &str) -> Result<()> {
        let status: Option<String> = self
            .conn
            .query_row("SELECT status FROM tables WHERE id = ?1", [id], |r| r.get(0))
            .optional()?;
        if let Some(s) = status.as_deref()
            && s != "available"
        {
            return Err(StoreError::Invalid(format!("a table that would be removed is {s}")));
        }
        self.conn.execute("UPDATE tables SET is_active = 0 WHERE id = ?1", [id])?;
        Ok(())
    }
}

pub(crate) fn set_table_count_in(tx: &rusqlite::Connection, count: u32) -> Result<()> {
    let active: Vec<(String, String)> = {
        let mut st = tx.prepare("SELECT id, status FROM tables WHERE is_active = 1 ORDER BY sort_order, name")?;
        st.query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?.collect::<rusqlite::Result<_>>()?
    };
    let count = count as usize;
    if let Some((_, busy)) = active.iter().skip(count).find(|(_, status)| status != "available") {
        return Err(StoreError::Invalid(format!("a table that would be removed is {busy}")));
    }
    for (id, _) in active.iter().skip(count) {
        tx.execute("UPDATE tables SET is_active = 0 WHERE id = ?1", [id])?;
    }
    if count > active.len() {
        let mut active_ids: std::collections::HashSet<String> = active.iter().map(|(id, _)| id.clone()).collect();
        let inactive: Vec<String> = {
            let mut st = tx.prepare("SELECT id FROM tables WHERE is_active = 0 ORDER BY sort_order, name")?;
            st.query_map([], |r| r.get(0))?.collect::<rusqlite::Result<_>>()?
        };
        let mut need = count - active.len();
        let mut next_sort = active.len() as i64;
        for id in inactive {
            if need == 0 {
                break;
            }
            tx.execute(
                "UPDATE tables SET is_active = 1, status = 'available', current_order_id = NULL, sort_order = ?2 WHERE id = ?1",
                params![id, next_sort],
            )?;
            active_ids.insert(id);
            next_sort += 1;
            need -= 1;
        }
        let mut num = 1usize;
        while need > 0 {
            let id = format!("table-{num}");
            num += 1;
            if active_ids.contains(&id) {
                continue;
            }
            tx.execute(
                "INSERT INTO tables (id, name, sort_order) VALUES (?1, ?2, ?3)",
                params![id, format!("โต๊ะ {}", num - 1), next_sort],
            )?;
            active_ids.insert(id);
            next_sort += 1;
            need -= 1;
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn latte() -> Menu {
        Menu {
            id: "m1".into(),
            name: "ลาเต้เย็น".into(),
            price: Satang(7_000),
            category: Some("กาแฟ".into()),
            image_path: None,
            available: true,
            sort_order: 0,
            created_at: String::new(),
        }
    }

    #[test]
    fn the_till_follows_the_owners_category_order() {
        let mut store = Store::open_in_memory().unwrap();
        for (id, name, cat) in [("m1", "ลาเต้", Some("กาแฟ")), ("m2", "ครัวซองต์", Some("ขนม")), ("m3", "น้ำเปล่า", None), ("m4", "อเมริกาโน่", Some("กาแฟ"))] {
            store.save_menu(&Menu { id: id.into(), name: name.into(), category: cat.map(Into::into), ..latte() }).unwrap();
        }
        let names = |s: &Store| s.menus_on_sale().unwrap().into_iter().map(|m| m.name).collect::<Vec<_>>();
        assert_eq!(names(&store), ["ลาเต้", "อเมริกาโน่", "ครัวซองต์", "น้ำเปล่า"], "กาแฟ was made first; no category goes last");
        let ids: Vec<String> = store.categories().unwrap().into_iter().rev().map(|c| c.id).collect();
        store.reorder_categories(&ids).unwrap();
        assert_eq!(store.categories().unwrap().iter().map(|c| c.name.as_str()).collect::<Vec<_>>(), ["ขนม", "กาแฟ"]);
        assert_eq!(names(&store), ["ครัวซองต์", "ลาเต้", "อเมริกาโน่", "น้ำเปล่า"]);
    }

    #[test]
    fn s12_s22_category_rename_cascades_and_set_table_count_preserves_occupied() {
        let mut store = Store::open_in_memory().unwrap();
        store.save_menu(&latte()).unwrap();
        store.save_menu(&Menu { id: "m2".into(), name: "ขนม".into(), category: Some("ขนม".into()), ..latte() }).unwrap();
        let c1 = store.categories().unwrap().into_iter().find(|c| c.name == "กาแฟ").unwrap();
        store.save_category(&Category { name: "เครื่องดื่ม".into(), ..c1.clone() }).unwrap();
        assert_eq!(store.menu("m1").unwrap().unwrap().category.as_deref(), Some("เครื่องดื่ม"));
        assert!(store.delete_category(&c1.id).is_err());

        store.set_table_count(2).unwrap();
        let o1 = store.draft_for(Some("table-2")).unwrap();
        store.add_line(&o1, &crate::store::NewLine { menu_id: None, name: "ลาเต้".into(), unit_price: Satang(5_000), options: vec![], quantity: 1, note: None }).unwrap();
        store.start_checkout(&o1, crate::pricing::PricingSettings { service_charge: crate::money::Rate::ZERO, vat: crate::pricing::Vat::Included(crate::money::Rate::ZERO) }).unwrap();
        assert!(store.deactivate_table("table-2").is_err());
        store.deactivate_table("table-1").unwrap();
        store.set_table_count(2).unwrap();
        let tables = store.active_tables().unwrap();
        assert_eq!(tables.len(), 2);
        let t2 = tables.iter().find(|t| t.id == "table-2").unwrap();
        assert_eq!(t2.status, TableStatus::Occupied);
        assert_eq!(t2.current_order_id.as_deref(), Some(o1.as_str()));
    }

    #[test]
    fn saving_a_menu_creates_its_category_once() {
        let store = Store::open_in_memory().unwrap();
        store.save_menu(&latte()).unwrap();
        store.save_menu(&Menu { id: "m2".into(), category: Some(" กาแฟ ".into()), ..latte() }).unwrap();
        let cats = store.categories().unwrap();
        assert_eq!(cats.iter().map(|c| c.name.as_str()).collect::<Vec<_>>(), ["กาแฟ"]);
        assert!(store.delete_category(&cats[0].id).is_err(), "two menus still use it");
        store.set_available("m1", false).unwrap();
        assert!(store.delete_category(&cats[0].id).is_err(), "a menu off sale still uses it");
        assert_eq!(store.menus_on_sale().unwrap().len(), 1);
        assert_eq!(store.menus().unwrap().len(), 2, "the manager still lists it");
        store.archive_menu("m1").unwrap();
        store.archive_menu("m2").unwrap();
        assert!(store.menus().unwrap().is_empty());
        store.delete_category(&cats[0].id).unwrap();
    }

    #[test]
    fn options_round_trip_in_order() {
        let mut store = Store::open_in_memory().unwrap();
        store.save_menu(&latte()).unwrap();
        let groups = vec![OptionGroup {
            id: "g1".into(),
            menu_id: "m1".into(),
            name: "นม".into(),
            required: true,
            multiple: false,
            items: vec![
                OptionItem { id: "i1".into(), group_id: "g1".into(), name: "นมสด".into(), price_delta: Satang(0) },
                OptionItem { id: "i2".into(), group_id: "g1".into(), name: "นมโอ๊ต".into(), price_delta: Satang(1_500) },
            ],
        }];
        store.set_menu_options("m1", &groups).unwrap();
        assert_eq!(store.menu_options("m1").unwrap(), groups);
        store.set_menu_options("m1", &[]).unwrap();
        assert!(store.menu_options("m1").unwrap().is_empty());
    }

    #[test]
    fn table_count_grows_and_shrinks_but_not_under_a_bill() {
        let mut store = Store::open_in_memory().unwrap();
        store.set_table_count(3).unwrap();
        let names: Vec<String> = store.active_tables().unwrap().into_iter().map(|t| t.name).collect();
        assert_eq!(names, ["โต๊ะ 1", "โต๊ะ 2", "โต๊ะ 3"]);
        let mut t3 = store.active_tables().unwrap().pop().unwrap();
        t3.status = TableStatus::Occupied;
        store.save_table(&t3).unwrap();
        assert!(store.set_table_count(2).is_err(), "table 3 has a bill");
        t3.status = TableStatus::Available;
        store.save_table(&t3).unwrap();
        store.set_table_count(1).unwrap();
        store.set_table_count(2).unwrap();
        assert_eq!(store.active_tables().unwrap().len(), 2);
    }

    #[test]
    fn duplicate_category_names_are_refused() {
        let store = Store::open_in_memory().unwrap();
        let c = Category { id: "c1".into(), name: "Bakery".into(), color: None, sort_order: 0 };
        store.save_category(&c).unwrap();
        assert!(store.save_category(&Category { id: "c2".into(), name: "bakery".into(), ..c.clone() }).is_err());
        store.save_category(&Category { color: Some("#FF5FA2".into()), ..c }).unwrap();
    }

    #[test]
    fn ascii_case_only_category_rename_cascades_to_menus() {
        let store = Store::open_in_memory().unwrap();
        store.save_menu(&Menu { id: "m1".into(), category: Some("coffee".into()), ..latte() }).unwrap();
        let c = store.categories().unwrap().into_iter().find(|c| c.name == "coffee").unwrap();
        store.save_category(&Category { name: "Coffee".into(), ..c.clone() }).unwrap();
        let cats = store.categories().unwrap();
        assert_eq!(cats.len(), 1);
        assert_eq!(cats[0].id, c.id);
        assert_eq!(cats[0].name, "Coffee");
        assert_eq!(store.menu("m1").unwrap().unwrap().category.as_deref(), Some("Coffee"));
    }
}
