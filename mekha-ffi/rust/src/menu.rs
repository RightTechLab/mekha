//! The menu manager's calls (design T13).

use mekha_core::model;
use mekha_core::money::Satang;

use crate::{MekhaError, Shop};

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct MenuItem {
    pub id: String,
    pub name: String,
    pub price_satang: i64,
    pub category: Option<String>,
    pub image_path: Option<String>,
    /// On sale. Off hides it from the till without deleting it.
    pub available: bool,
    pub sort_order: i64,
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct Category {
    pub id: String,
    pub name: String,
    pub color: Option<String>,
    pub sort_order: i64,
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct OptionGroup {
    pub id: String,
    pub name: String,
    pub required: bool,
    pub multiple: bool,
    pub items: Vec<OptionChoice>,
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct OptionChoice {
    pub id: String,
    pub name: String,
    pub price_delta_satang: i64,
}

#[derive(uniffi::Record)]
pub struct ImportReport {
    pub menus: u32,
    pub skipped_menus: u32,
    pub categories: u32,
    pub option_groups: u32,
    pub option_items: u32,
    pub tables: u32,
}

impl From<model::Menu> for MenuItem {
    fn from(m: model::Menu) -> Self {
        MenuItem { id: m.id, name: m.name, price_satang: m.price.0, category: m.category, image_path: m.image_path, available: m.available, sort_order: m.sort_order }
    }
}

/// "70", "69.5", "1,290.00", "฿ 45" as satang. `None` for anything that is not a non-negative amount
/// with at most two decimals.
#[uniffi::export]
pub fn parse_baht(text: String) -> Option<i64> {
    let clean: String = text.chars().filter(|c| !matches!(c, ',' | '฿' | ' ')).collect();
    let (whole, frac) = clean.split_once('.').unwrap_or((&clean, ""));
    if whole.is_empty() && frac.is_empty() || frac.len() > 2 || !whole.chars().chain(frac.chars()).all(|c| c.is_ascii_digit()) {
        return None;
    }
    let whole: i64 = if whole.is_empty() { 0 } else { whole.parse().ok()? };
    let frac: i64 = format!("{frac:0<2}").parse().ok()?;
    whole.checked_mul(100)?.checked_add(frac)
}

#[uniffi::export]
impl Shop {
    /// Every menu not deleted, on sale or not.
    pub fn menus(&self) -> Result<Vec<MenuItem>, MekhaError> {
        Ok(self.store.lock().unwrap().menus()?.into_iter().map(MenuItem::from).collect())
    }

    pub fn categories(&self) -> Result<Vec<Category>, MekhaError> {
        Ok(self
            .store
            .lock()
            .unwrap()
            .categories()?
            .into_iter()
            .map(|c| Category { id: c.id, name: c.name, color: c.color, sort_order: c.sort_order })
            .collect())
    }

    pub fn menu_options(&self, menu_id: String) -> Result<Vec<OptionGroup>, MekhaError> {
        Ok(self
            .store
            .lock()
            .unwrap()
            .menu_options(&menu_id)?
            .into_iter()
            .map(|g| OptionGroup {
                id: g.id,
                name: g.name,
                required: g.required,
                multiple: g.multiple,
                items: g.items.into_iter().map(|i| OptionChoice { id: i.id, name: i.name, price_delta_satang: i.price_delta.0 }).collect(),
            })
            .collect())
    }

    /// Saves a menu and replaces its option groups.
    pub fn save_menu(&self, menu: MenuItem, groups: Vec<OptionGroup>) -> Result<(), MekhaError> {
        if menu.name.trim().is_empty() {
            return Err(MekhaError::Invalid { reason: "ใส่ชื่อเมนู".into() });
        }
        if menu.price_satang < 0 {
            return Err(MekhaError::Invalid { reason: "ราคาติดลบไม่ได้".into() });
        }
        let mut store = self.store.lock().unwrap();
        store.save_menu(&model::Menu {
            id: menu.id.clone(),
            name: menu.name,
            price: Satang(menu.price_satang),
            category: menu.category.filter(|c| !c.trim().is_empty()),
            image_path: menu.image_path,
            available: menu.available,
            sort_order: menu.sort_order,
            created_at: String::new(),
        })?;
        let groups: Vec<model::OptionGroup> = groups
            .into_iter()
            .map(|g| model::OptionGroup {
                id: g.id.clone(),
                menu_id: menu.id.clone(),
                name: g.name,
                required: g.required,
                multiple: g.multiple,
                items: g
                    .items
                    .into_iter()
                    .map(|i| model::OptionItem { id: i.id, group_id: g.id.clone(), name: i.name, price_delta: Satang(i.price_delta_satang) })
                    .collect(),
            })
            .collect();
        store.set_menu_options(&menu.id, &groups)?;
        Ok(())
    }

    /// A `data:image/...` URL, or `None` to remove the photo.
    pub fn set_menu_photo(&self, menu_id: String, photo: Option<String>) -> Result<(), MekhaError> {
        Ok(self.store.lock().unwrap().set_menu_photo(&menu_id, photo.as_deref())?)
    }

    /// Replaces the photo only if the stored value still equals `expected`.
    pub fn set_menu_photo_if(&self, menu_id: String, expected: Option<String>, photo: Option<String>) -> Result<bool, MekhaError> {
        Ok(self.store.lock().unwrap().set_menu_photo_if(&menu_id, expected.as_deref(), photo.as_deref())?)
    }

    pub fn set_available(&self, menu_id: String, available: bool) -> Result<(), MekhaError> {
        Ok(self.store.lock().unwrap().set_available(&menu_id, available)?)
    }

    pub fn archive_menu(&self, menu_id: String) -> Result<(), MekhaError> {
        Ok(self.store.lock().unwrap().archive_menu(&menu_id)?)
    }

    pub fn save_category(&self, category: Category) -> Result<(), MekhaError> {
        Ok(self.store.lock().unwrap().save_category(&model::Category {
            id: category.id,
            name: category.name,
            color: category.color,
            sort_order: category.sort_order,
        })?)
    }

    pub fn delete_category(&self, category_id: String) -> Result<(), MekhaError> {
        Ok(self.store.lock().unwrap().delete_category(&category_id)?)
    }

    pub fn reorder_categories(&self, ids: Vec<String>) -> Result<(), MekhaError> {
        Ok(self.store.lock().unwrap().reorder_categories(&ids)?)
    }

    pub fn export_menu_json(&self, with_tables: bool, exported_at: String) -> Result<String, MekhaError> {
        Ok(self.store.lock().unwrap().export_menu_json(with_tables, &exported_at)?)
    }

    pub fn import_menu_json(&self, json: String) -> Result<ImportReport, MekhaError> {
        let r = self.store.lock().unwrap().import_menu_json(&json)?;
        Ok(ImportReport {
            menus: r.menus,
            skipped_menus: r.skipped_menus,
            categories: r.categories,
            option_groups: r.option_groups,
            option_items: r.option_items,
            tables: r.tables,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::parse_baht;

    #[test]
    fn parses_what_people_type() {
        for (text, satang) in [("70", Some(7_000)), ("69.5", Some(6_950)), ("1,290.00", Some(129_000)), ("฿ 45", Some(4_500)), (".5", Some(50))] {
            assert_eq!(parse_baht(text.into()), satang, "{text}");
        }
        for bad in ["", ".", "-5", "1.234", "abc", "12a"] {
            assert_eq!(parse_baht(bad.into()), None, "{bad}");
        }
    }
}
