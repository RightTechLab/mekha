use std::sync::{Arc, Mutex};

use mekha_core::model;
use mekha_core::pin::{PinCheck, check_pin, hash_pin};
use mekha_core::money::Rate;
use mekha_core::net::{LightningAddress, LnurlClient};
use mekha_core::pricing::{PricingSettings, Vat};
use mekha_core::promptpay::PromptPayId;
use mekha_core::store::{Store, Theme};

use crate::{MekhaError, SecretStore};

#[derive(uniffi::Enum, Clone, Copy, Debug, PartialEq, Eq)]
pub enum Role {
    Owner,
    Cashier,
}

impl From<Role> for model::Role {
    fn from(r: Role) -> Self {
        match r {
            Role::Owner => model::Role::Owner,
            Role::Cashier => model::Role::Cashier,
        }
    }
}

pub(crate) fn pin_key(role: Role) -> String {
    format!("pin.{}", model::Role::from(role).as_str())
}

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct ShopSettings {
    pub shop_name: String,
    pub tax_id: Option<String>,
    /// Zero turns VAT off.
    pub vat_bp: u32,
    pub vat_included: bool,
    /// Zero turns the service charge off.
    pub service_charge_bp: u32,
    pub tables_enabled: bool,
    pub table_count: u32,
    pub promptpay_id: Option<String>,
    pub lightning_address: Option<String>,
}

/// What a Lightning Address accepts, from the live check on the settings screen.
#[derive(uniffi::Record)]
pub struct LightningCheck {
    pub min_sats: u64,
    pub max_sats: u64,
    /// Payments can be confirmed from Nostr relays (NIP-57).
    pub zaps: bool,
}

/// Fetches what `address` accepts. Blocks on the network for up to about 15 seconds; call it off
/// the main thread.
#[uniffi::export]
pub fn check_lightning_address(address: String) -> Result<LightningCheck, MekhaError> {
    let parsed = LightningAddress::parse(&address).map_err(|e| MekhaError::Invalid { reason: e.to_string() })?;
    let c = LnurlClient::new(&parsed).check().map_err(|e| MekhaError::Invalid { reason: e.to_string() })?;
    Ok(LightningCheck { min_sats: c.min_sats, max_sats: c.max_sats, zaps: c.zaps })
}

/// Which PINs exist. With no owner PIN the app asks for one before anything else.
#[derive(uniffi::Record)]
pub struct PinSetup {
    pub owner: bool,
    pub cashier: bool,
}

#[derive(uniffi::Enum, Clone, Copy, Debug, PartialEq, Eq)]
pub enum ThemeMode {
    Dark,
    Light,
    System,
}

impl From<ThemeMode> for Theme {
    fn from(t: ThemeMode) -> Self {
        match t {
            ThemeMode::Dark => Theme::Dark,
            ThemeMode::Light => Theme::Light,
            ThemeMode::System => Theme::System,
        }
    }
}

impl From<Theme> for ThemeMode {
    fn from(t: Theme) -> Self {
        match t {
            Theme::Dark => ThemeMode::Dark,
            Theme::Light => ThemeMode::Light,
            Theme::System => ThemeMode::System,
        }
    }
}

/// The shop's data on this device: one SQLite file, plus secrets kept by the platform.
#[derive(uniffi::Object)]
pub struct Shop {
    pub(crate) store: Mutex<Store>,
    pub(crate) secrets: Arc<dyn SecretStore>,
    pub(crate) lightning: crate::lightning::LightningState,
}

#[uniffi::export]
impl Shop {
    /// Opens (creating and migrating as needed) the database at `path`.
    #[uniffi::constructor]
    pub fn open(path: String, secrets: Arc<dyn SecretStore>) -> Result<Arc<Shop>, MekhaError> {
        Ok(Arc::new(Shop { store: Mutex::new(Store::open(path)?), secrets, lightning: Default::default() }))
    }

    pub fn settings(&self) -> Result<ShopSettings, MekhaError> {
        let store = self.store.lock().unwrap();
        let s = store.settings()?;
        let table_count = store.active_tables()?.len() as u32;
        let (vat_bp, vat_included) = match s.pricing.vat {
            Vat::Included(r) => (r.0, true),
            Vat::Excluded(r) => (r.0, false),
        };
        Ok(ShopSettings {
            shop_name: s.shop_name,
            tax_id: s.tax_id,
            vat_bp,
            vat_included,
            service_charge_bp: s.pricing.service_charge.0,
            tables_enabled: s.tables_enabled,
            table_count,
            promptpay_id: s.promptpay_id,
            lightning_address: s.lightning_address,
        })
    }

    /// Saves every setting at once, after checking the PromptPay ID and Lightning Address.
    pub fn save_settings(&self, s: ShopSettings) -> Result<(), MekhaError> {
        let invalid = |reason: String| MekhaError::Invalid { reason };
        let blank = |v: &Option<String>| v.as_deref().map(str::trim).filter(|t| !t.is_empty()).map(str::to_string);
        if s.shop_name.trim().is_empty() {
            return Err(invalid("ใส่ชื่อร้าน".into()));
        }
        let promptpay_id = match blank(&s.promptpay_id) {
            Some(text) => Some(PromptPayId::parse(&text).map(|_| text).map_err(|_| invalid("PromptPay ID ต้องเป็นเบอร์มือถือ เลข 13 หลัก หรือ e-wallet 15 หลัก".into()))?),
            None => None,
        };
        let lightning_address = match blank(&s.lightning_address) {
            Some(text) => Some(LightningAddress::parse(&text).map(|a| format!("{}@{}", a.name, a.domain)).map_err(|_| invalid("Lightning Address ต้องเป็นรูปแบบ name@domain".into()))?),
            None => None,
        };
        let mut store = self.store.lock().unwrap();
        let mut current = store.settings()?;
        current.shop_name = s.shop_name.trim().to_string();
        current.tax_id = blank(&s.tax_id);
        current.pricing = PricingSettings {
            service_charge: Rate(s.service_charge_bp),
            vat: if s.vat_included { Vat::Included(Rate(s.vat_bp)) } else { Vat::Excluded(Rate(s.vat_bp)) },
        };
        current.tables_enabled = s.tables_enabled;
        current.promptpay_id = promptpay_id;
        current.lightning_address = lightning_address;
        store.save_settings_and_tables(&current, s.table_count)?;
        Ok(())
    }

    pub fn theme(&self) -> Result<ThemeMode, MekhaError> {
        let store = self.store.lock().unwrap();
        Ok(store.theme()?.into())
    }

    pub fn set_theme(&self, theme: ThemeMode) -> Result<(), MekhaError> {
        let store = self.store.lock().unwrap();
        store.set_theme(theme.into())?;
        Ok(())
    }

    /// Removes a role's PIN. The owner's PIN cannot be removed, only changed.
    pub fn remove_pin(&self, role: Role) -> Result<(), MekhaError> {
        if role == Role::Owner {
            return Err(MekhaError::Invalid { reason: "PIN เจ้าของร้านลบไม่ได้ เปลี่ยนได้อย่างเดียว".into() });
        }
        self.secrets.remove(pin_key(role));
        Ok(())
    }

    pub fn pin_setup(&self) -> PinSetup {
        PinSetup { owner: self.secrets.get(pin_key(Role::Owner)).is_some(), cashier: self.secrets.get(pin_key(Role::Cashier)).is_some() }
    }

    /// Sets a role's PIN. Exactly six digits.
    pub fn set_pin(&self, role: Role, pin: String) -> Result<(), MekhaError> {
        let hash = hash_pin(&pin).map_err(|e| MekhaError::Invalid { reason: e.to_string() })?;
        self.secrets.put(pin_key(role), hash);
        Ok(())
    }

    /// True when `pin` is the role's PIN. A PIN carried over from the old app is upgraded to
    /// Argon2 on its first use.
    pub fn unlock(&self, role: Role, pin: String) -> bool {
        let Some(stored) = self.secrets.get(pin_key(role)) else { return false };
        match check_pin(&pin, &stored) {
            PinCheck::Wrong => false,
            PinCheck::Right { rehash } => {
                if let Some(h) = rehash {
                    self.secrets.put(pin_key(role), h);
                }
                true
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use std::collections::HashMap;
    use std::sync::{Arc, Mutex};

    use super::*;

    #[derive(Default)]
    struct Secrets(Mutex<HashMap<String, String>>);

    impl SecretStore for Secrets {
        fn put(&self, key: String, value: String) {
            self.0.lock().unwrap().insert(key, value);
        }
        fn get(&self, key: String) -> Option<String> {
            self.0.lock().unwrap().get(&key).cloned()
        }
        fn remove(&self, key: String) {
            self.0.lock().unwrap().remove(&key);
        }
    }

    #[test]
    fn theme_defaults_to_dark_and_persists() {
        let path = std::env::temp_dir().join(format!("mekha-ffi-theme-{}.db", std::process::id()));
        let _ = std::fs::remove_file(&path);
        let secrets = Arc::new(Secrets::default());
        let shop = Shop::open(path.to_string_lossy().into(), secrets.clone()).unwrap();
        assert_eq!(shop.theme().unwrap(), ThemeMode::Dark);

        shop.set_theme(ThemeMode::Light).unwrap();
        assert_eq!(shop.theme().unwrap(), ThemeMode::Light);

        // save_settings must preserve the chosen theme.
        let s = shop.settings().unwrap();
        shop.save_settings(s).unwrap();
        assert_eq!(shop.theme().unwrap(), ThemeMode::Light);

        shop.set_theme(ThemeMode::System).unwrap();
        assert_eq!(shop.theme().unwrap(), ThemeMode::System);
        drop(shop);

        let reopened = Shop::open(path.to_string_lossy().into(), secrets).unwrap();
        assert_eq!(reopened.theme().unwrap(), ThemeMode::System);
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn s20_save_settings_is_atomic_when_table_count_fails() {
        let path = std::env::temp_dir().join(format!("mekha-ffi-s20-{}.db", std::process::id()));
        let _ = std::fs::remove_file(&path);
        let shop = Shop::open(path.to_string_lossy().into(), Arc::new(Secrets::default())).unwrap();
        let mut s = shop.settings().unwrap();
        s.tables_enabled = true;
        s.table_count = 2;
        shop.save_settings(s.clone()).unwrap();
        shop.save_menu(crate::MenuItem { id: "latte".into(), name: "ลาเต้".into(), price_satang: 5_000, category: None, image_path: None, available: true, sort_order: 0 }, vec![]).unwrap();
        let o = shop.cart(Some("table-2".into())).unwrap().order_id;
        shop.add_menu_to_cart(o.clone(), "latte".into(), vec![], 1, None).unwrap();
        shop.start_checkout(o).unwrap();

        s.shop_name = "ShouldRollback".into();
        s.table_count = 1;
        assert!(shop.save_settings(s).is_err());
        assert_eq!(shop.settings().unwrap().shop_name, "Mekha");
        let _ = std::fs::remove_file(&path);
    }
}
