use std::sync::{Arc, Mutex};

use mekha_core::model;
use mekha_core::pin::{PinCheck, check_pin, hash_pin};
use mekha_core::pricing::Vat;
use mekha_core::store::Store;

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

fn pin_key(role: Role) -> String {
    format!("pin.{}", model::Role::from(role).as_str())
}

#[derive(uniffi::Record)]
pub struct ShopSettings {
    pub shop_name: String,
    pub vat_bp: u32,
    pub vat_included: bool,
    pub service_charge_bp: u32,
    pub tables_enabled: bool,
}

/// Which PINs exist. With no owner PIN the app asks for one before anything else.
#[derive(uniffi::Record)]
pub struct PinSetup {
    pub owner: bool,
    pub cashier: bool,
}

/// The shop's data on this device: one SQLite file, plus secrets kept by the platform.
#[derive(uniffi::Object)]
pub struct Shop {
    pub(crate) store: Mutex<Store>,
    secrets: Arc<dyn SecretStore>,
}

#[uniffi::export]
impl Shop {
    /// Opens (creating and migrating as needed) the database at `path`.
    #[uniffi::constructor]
    pub fn open(path: String, secrets: Arc<dyn SecretStore>) -> Result<Arc<Shop>, MekhaError> {
        Ok(Arc::new(Shop { store: Mutex::new(Store::open(path)?), secrets }))
    }

    pub fn settings(&self) -> Result<ShopSettings, MekhaError> {
        let s = self.store.lock().unwrap().settings()?;
        let (vat_bp, vat_included) = match s.pricing.vat {
            Vat::Included(r) => (r.0, true),
            Vat::Excluded(r) => (r.0, false),
        };
        Ok(ShopSettings {
            shop_name: s.shop_name,
            vat_bp,
            vat_included,
            service_charge_bp: s.pricing.service_charge.0,
            tables_enabled: s.tables_enabled,
        })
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
