//! Plan 8.2 and 8.3: on its first launch the new app takes over what the Expo app left on the
//! device. The platform finds the pieces (the SQLite file and the expo-secure-store values); this
//! decides what to take. The old app's files are only read, never moved or deleted.

use mekha_core::net::LightningAddress;
use mekha_core::promptpay::PromptPayId;

use crate::shop::pin_key;
use crate::{MekhaError, Shop};

/// Marks a finished takeover, so it never runs again, not even after the owner wipes the shop.
const DONE: &str = "adopted.expo";

/// What the Expo app left on this device, as the platform found it. Any piece may be missing.
#[derive(uniffi::Record, Clone, Debug, Default)]
pub struct OldApp {
    /// The old app's database, `<documents>/SQLite/mekha.db`, when that file exists.
    pub database: Option<String>,
    /// `sha256(pin + "mekha_salt")` in hex, as the old app stored it.
    pub owner_pin_hash: Option<String>,
    pub cashier_pin_hash: Option<String>,
    pub promptpay_id: Option<String>,
    pub lightning_address: Option<String>,
}

/// Which pieces came over. What did not has to be entered again.
#[derive(uniffi::Record, Clone, Debug, PartialEq, Default)]
pub struct Adopted {
    pub database: bool,
    pub owner_pin: bool,
    pub cashier_pin: bool,
    pub promptpay_id: bool,
    pub lightning_address: bool,
}

#[uniffi::export]
impl Shop {
    /// Takes over the old app's data, once, on a shop that has no owner PIN yet. Returns `None` when
    /// there was nothing to do. If it stops part way, the next launch runs it again from the start.
    pub fn adopt_old_app(&self, old: OldApp) -> Result<Option<Adopted>, MekhaError> {
        if self.secrets.get(DONE.into()).is_some() || self.secrets.get(pin_key("owner")).is_some() {
            return Ok(None);
        }
        let mut got = Adopted::default();
        if let Some(path) = &old.database {
            self.store.lock().unwrap().restore_from(path)?;
            got.database = true;
        }
        let text = |v: &Option<String>| v.as_deref().map(str::trim).filter(|t| !t.is_empty()).map(str::to_string);
        let promptpay = text(&old.promptpay_id).filter(|t| PromptPayId::parse(t).is_ok());
        let lightning = text(&old.lightning_address).and_then(|t| LightningAddress::parse(&t).ok()).map(|a| format!("{}@{}", a.name, a.domain));
        got.promptpay_id = promptpay.is_some();
        got.lightning_address = lightning.is_some();
        if promptpay.is_some() || lightning.is_some() {
            let store = self.store.lock().unwrap();
            let mut settings = store.settings()?;
            if promptpay.is_some() {
                settings.promptpay_id = promptpay;
            }
            if lightning.is_some() {
                settings.lightning_address = lightning;
            }
            store.save_settings(&settings)?;
        }
        // The owner's PIN goes last: once it is there, this never runs again.
        let pin = |staff_id: &str, hash: &Option<String>| match hash.as_deref().map(str::trim) {
            Some(h) if h.len() == 64 && h.bytes().all(|b| b.is_ascii_hexdigit()) => {
                self.secrets.put(pin_key(staff_id), h.to_ascii_lowercase());
                true
            }
            _ => false,
        };
        got.cashier_pin = pin("cashier", &old.cashier_pin_hash);
        got.owner_pin = pin("owner", &old.owner_pin_hash);

        if got == Adopted::default() {
            return Ok(None);
        }
        self.secrets.put(DONE.into(), "1".into());
        Ok(Some(got))
    }
}

#[cfg(test)]
mod tests {
    use std::collections::HashMap;
    use std::path::{Path, PathBuf};
    use std::sync::{Arc, Mutex};

    use bitcoin::hashes::{Hash, sha256};

    use super::*;
    use crate::SecretStore;

    const FIXTURE: &str = concat!(env!("CARGO_MANIFEST_DIR"), "/../../mekha-core/tests/fixtures/legacy-v6.db");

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

    fn old_hash(pin: &str) -> String {
        sha256::Hash::hash(format!("{pin}mekha_salt").as_bytes()).to_string()
    }

    /// A fresh shop, and a copy of the Expo app's v6 database where the old app keeps it.
    fn first_launch(name: &str) -> (Arc<Shop>, PathBuf) {
        let dir = std::env::temp_dir().join(format!("mekha-ffi-old-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(dir.join("SQLite")).unwrap();
        let old_db = dir.join("SQLite/mekha.db");
        std::fs::copy(FIXTURE, &old_db).unwrap();
        let shop = Shop::open(dir.join("mekha.db").to_string_lossy().into(), Arc::new(Secrets::default())).unwrap();
        (shop, old_db)
    }

    fn everything(db: &Path) -> OldApp {
        OldApp {
            database: Some(db.to_string_lossy().into()),
            owner_pin_hash: Some(old_hash("246810")),
            cashier_pin_hash: Some(old_hash("135791")),
            promptpay_id: Some("0812345678".into()),
            lightning_address: Some(" Kritta@WalletOfSatoshi.com ".into()),
        }
    }

    #[test]
    fn the_first_launch_takes_the_old_shop_and_leaves_its_file_alone() {
        let (shop, old_db) = first_launch("all");
        let before = std::fs::read(&old_db).unwrap();
        let got = shop.adopt_old_app(everything(&old_db)).unwrap();
        assert_eq!(got, Some(Adopted { database: true, owner_pin: true, cashier_pin: true, promptpay_id: true, lightning_address: true }));

        assert!(!shop.menus().unwrap().is_empty(), "the old menus came over");
        assert!(shop.unlock("owner".into(), "246810".into()), "the owner's old PIN opens the till");
        assert!(shop.unlock("cashier".into(), "135791".into()), "and the cashier's");
        assert!(!shop.unlock("owner".into(), "135791".into()));
        let s = shop.settings().unwrap();
        assert_eq!((s.promptpay_id.as_deref(), s.lightning_address.as_deref()), (Some("0812345678"), Some("kritta@walletofsatoshi.com")));
        assert_eq!(std::fs::read(&old_db).unwrap(), before, "the old app's file is untouched");
    }

    #[test]
    fn it_runs_once() {
        let (shop, old_db) = first_launch("once");
        shop.adopt_old_app(everything(&old_db)).unwrap();
        let menus = shop.menus().unwrap().len();
        shop.archive_menu(shop.menus().unwrap()[0].id.clone()).unwrap();
        assert_eq!(shop.adopt_old_app(everything(&old_db)).unwrap(), None);
        assert_eq!(shop.menus().unwrap().len(), menus - 1, "a second launch does not bring the old menus back");
    }

    #[test]
    fn a_shop_set_up_in_the_new_app_is_never_overwritten() {
        let (shop, old_db) = first_launch("setup");
        shop.set_first_owner_pin("999999".into()).unwrap();
        assert_eq!(shop.adopt_old_app(everything(&old_db)).unwrap(), None);
        assert!(shop.menus().unwrap().is_empty());
        assert!(shop.unlock("owner".into(), "999999".into()));
    }

    #[test]
    fn what_cannot_be_read_is_left_to_enter_again() {
        let (shop, _) = first_launch("partial");
        let got = shop.adopt_old_app(OldApp { promptpay_id: Some("12345".into()), cashier_pin_hash: Some("not a hash".into()), lightning_address: Some("kritta@walletofsatoshi.com".into()), ..Default::default() }).unwrap();
        assert_eq!(got, Some(Adopted { lightning_address: true, ..Default::default() }));
        assert!(!!shop.needs_first_owner().unwrap(), "with no owner PIN the app asks for a new one");
        assert_eq!(shop.settings().unwrap().promptpay_id, None, "a PromptPay ID that does not parse is not kept");
    }

    #[test]
    fn nothing_left_behind_means_nothing_happens() {
        let (shop, _) = first_launch("none");
        assert_eq!(shop.adopt_old_app(OldApp::default()).unwrap(), None);
        assert_eq!(shop.secrets.get(DONE.into()), None, "a later launch may still find the old app's data");
    }
}
