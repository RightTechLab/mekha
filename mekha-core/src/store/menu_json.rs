//! The menu as a JSON file, in the shape the Expo app wrote (settings, "ส่งออกเมนู"), so files move
//! both ways between the two apps. Importing runs in one transaction and only adds what is new.

use rusqlite::{OptionalExtension, params};
use serde::{Deserialize, Serialize};

use super::{Result, Store, StoreError};
use crate::money::Satang;

#[derive(Serialize, Deserialize)]
struct MenuFile {
    menus: Vec<MenuRow>,
    #[serde(default)]
    categories: Vec<CategoryRow>,
    #[serde(default)]
    option_groups: Vec<GroupRow>,
    #[serde(default)]
    option_items: Vec<ItemRow>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    tables: Option<Vec<TableRow>>,
    #[serde(default)]
    exported_at: String,
}

#[derive(Serialize, Deserialize)]
struct MenuRow {
    id: String,
    name: String,
    /// Baht, as the old app wrote it.
    price: f64,
    #[serde(default)]
    category: Option<String>,
    #[serde(default)]
    image_path: Option<String>,
    #[serde(default = "one")]
    is_active: i64,
    #[serde(default)]
    sort_order: i64,
}

#[derive(Serialize, Deserialize)]
struct CategoryRow {
    #[serde(default)]
    id: Option<String>,
    name: String,
    #[serde(default)]
    color: Option<String>,
    #[serde(default)]
    sort_order: i64,
}

#[derive(Serialize, Deserialize)]
struct GroupRow {
    id: String,
    menu_id: String,
    name: String,
    #[serde(default)]
    required: i64,
    #[serde(default)]
    multiple: i64,
}

#[derive(Serialize, Deserialize)]
struct ItemRow {
    id: String,
    option_group_id: String,
    name: String,
    #[serde(default)]
    price_delta: f64,
}

#[derive(Serialize, Deserialize)]
struct TableRow {
    id: String,
    name: String,
    #[serde(default)]
    sort_order: i64,
}

fn one() -> i64 {
    1
}

/// What an import added. Menus whose id already exists are skipped, with their options.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct ImportReport {
    pub menus: u32,
    pub skipped_menus: u32,
    pub categories: u32,
    pub option_groups: u32,
    pub option_items: u32,
    pub tables: u32,
}

fn baht(value: f64, what: &str) -> Result<Satang> {
    if value.is_finite() && value >= 0.0 {
        Ok(Satang::from_baht(value))
    } else {
        Err(StoreError::Invalid(format!("{what}: price {value} is not a valid amount")))
    }
}

fn baht_signed(value: f64, what: &str) -> Result<Satang> {
    if value.is_finite() {
        Ok(Satang::from_baht(value))
    } else {
        Err(StoreError::Invalid(format!("{what}: price {value} is not a valid amount")))
    }
}

impl Store {
    /// Every menu not deleted, with categories and options; with the tables too if asked.
    pub fn export_menu_json(&self, with_tables: bool, exported_at: &str) -> Result<String> {
        let menus = self.menus()?;
        let mut groups = vec![];
        let mut items = vec![];
        for m in &menus {
            for g in self.menu_options(&m.id)? {
                items.extend(g.items.iter().map(|i| ItemRow {
                    id: i.id.clone(),
                    option_group_id: g.id.clone(),
                    name: i.name.clone(),
                    price_delta: i.price_delta.0 as f64 / 100.0,
                }));
                groups.push(GroupRow { id: g.id, menu_id: m.id.clone(), name: g.name, required: g.required as i64, multiple: g.multiple as i64 });
            }
        }
        let file = MenuFile {
            menus: menus
                .into_iter()
                .map(|m| MenuRow {
                    id: m.id,
                    name: m.name,
                    price: m.price.0 as f64 / 100.0,
                    category: m.category,
                    image_path: m.image_path,
                    is_active: m.available as i64,
                    sort_order: m.sort_order,
                })
                .collect(),
            categories: self
                .categories()?
                .into_iter()
                .map(|c| CategoryRow { id: Some(c.id), name: c.name, color: c.color, sort_order: c.sort_order })
                .collect(),
            option_groups: groups,
            option_items: items,
            tables: if with_tables {
                Some(self.active_tables()?.into_iter().map(|t| TableRow { id: t.id, name: t.name, sort_order: t.sort_order }).collect())
            } else {
                None
            },
            exported_at: exported_at.to_string(),
        };
        Ok(serde_json::to_string_pretty(&file).expect("serializes"))
    }

    /// Adds what the file has and this shop does not, all or nothing.
    pub fn import_menu_json(&mut self, json: &str) -> Result<ImportReport> {
        let file: MenuFile = serde_json::from_str(json).map_err(|e| StoreError::Invalid(format!("not a Mekha menu file: {e}")))?;
        let mut report = ImportReport::default();
        let tx = self.conn.transaction()?;
        for c in &file.categories {
            let name = c.name.trim();
            if name.is_empty() {
                continue;
            }
            let id = c.id.clone().unwrap_or_else(|| format!("imported-{}", name));
            let exists: Option<i64> = tx
                .query_row("SELECT 1 FROM categories WHERE id = ?1 OR lower(name) = lower(?2)", params![id, name], |r| r.get(0))
                .optional()?;
            if exists.is_none() {
                tx.execute(
                    "INSERT INTO categories (id, name, color, sort_order) VALUES (?1, ?2, ?3, ?4)",
                    params![id, name, c.color, c.sort_order],
                )?;
                report.categories += 1;
            }
        }
        let mut added = std::collections::HashSet::new();
        for m in &file.menus {
            if m.name.trim().is_empty() {
                return Err(StoreError::Invalid(format!("menu {}: no name", m.id)));
            }
            let price = baht(m.price, &format!("menu {}", m.name))?;
            let exists: Option<i64> = tx.query_row("SELECT 1 FROM menus WHERE id = ?1", [&m.id], |r| r.get(0)).optional()?;
            if exists.is_some() {
                report.skipped_menus += 1;
                continue;
            }
            let category = m.category.as_deref().map(str::trim).filter(|c| !c.is_empty());
            tx.execute(
                "INSERT INTO menus (id, name, price_satang, category, image_path, is_active, sort_order) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
                params![m.id, m.name.trim(), price.0, category, m.image_path.as_deref().filter(|p| super::catalog::is_photo(p)), m.is_active != 0, m.sort_order],
            )?;
            if let Some(name) = category {
                tx.execute(
                    "INSERT INTO categories (id, name, color, sort_order)
                     SELECT lower(hex(randomblob(16))), ?1, NULL, (SELECT COALESCE(MAX(sort_order), -1) + 1 FROM categories)
                     WHERE NOT EXISTS (SELECT 1 FROM categories WHERE lower(name) = lower(?1))",
                    [name],
                )?;
            }
            added.insert(m.id.as_str());
            report.menus += 1;
        }
        let mut group_id_map: std::collections::HashMap<String, String> = std::collections::HashMap::new();
        for g in file.option_groups.iter().filter(|g| added.contains(g.menu_id.as_str())) {
            let taken: Option<i64> = tx.query_row("SELECT 1 FROM option_groups WHERE id = ?1", [&g.id], |r| r.get(0)).optional()?;
            let gid = if taken.is_some() {
                tx.query_row("SELECT lower(hex(randomblob(16)))", [], |r| r.get(0))?
            } else {
                g.id.clone()
            };
            tx.execute(
                "INSERT INTO option_groups (id, menu_id, name, required, multiple) VALUES (?1, ?2, ?3, ?4, ?5)",
                params![gid, g.menu_id, g.name, g.required != 0, g.multiple != 0],
            )?;
            group_id_map.insert(g.id.clone(), gid);
            report.option_groups += 1;
        }
        for i in &file.option_items {
            let Some(gid) = group_id_map.get(&i.option_group_id) else {
                continue;
            };
            let delta = baht_signed(i.price_delta, &format!("option {}", i.name))?;
            let taken: Option<i64> = tx.query_row("SELECT 1 FROM option_items WHERE id = ?1", [&i.id], |r| r.get(0)).optional()?;
            let iid = if taken.is_some() {
                tx.query_row("SELECT lower(hex(randomblob(16)))", [], |r| r.get(0))?
            } else {
                i.id.clone()
            };
            tx.execute(
                "INSERT INTO option_items (id, option_group_id, name, price_delta_satang) VALUES (?1, ?2, ?3, ?4)",
                params![iid, gid, i.name, delta.0],
            )?;
            report.option_items += 1;
        }
        for t in file.tables.iter().flatten() {
            tx.execute(
                "INSERT INTO tables (id, name, sort_order) VALUES (?1, ?2, ?3)
                 ON CONFLICT(id) DO UPDATE SET name = ?2, sort_order = ?3, is_active = 1",
                params![t.id, t.name, t.sort_order],
            )?;
            report.tables += 1;
        }
        tx.commit()?;
        Ok(report)
    }
}
