//! Files that leave or enter the app: exports, receipts, backups, restore and wiping the shop.
//! Content comes back as text; the platform shares it, prints it, or turns HTML into a PDF.

use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use mekha_core::date::Day;
use mekha_core::export;
use mekha_core::model::PaymentMethod;
use mekha_core::store::TransactionFilter;

use crate::history::{Period, range, today};
use crate::{MekhaError, Shop};

#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct BackupFile {
    pub path: String,
    /// Bangkok `YYYY-MM-DD HH:MM`.
    pub at: String,
}

/// Backups kept in the app's own folder; older ones are deleted.
const KEEP: usize = 7;

fn io(e: std::io::Error) -> MekhaError {
    MekhaError::Invalid { reason: format!("อ่านหรือเขียนไฟล์ไม่ได้: {e}") }
}

/// Writes `text` to `path`, replacing what was there, creating the folder if needed.
#[uniffi::export]
pub fn write_text_file(path: String, text: String) -> Result<(), MekhaError> {
    if let Some(dir) = Path::new(&path).parent() {
        std::fs::create_dir_all(dir).map_err(io)?;
    }
    std::fs::write(path, text).map_err(io)
}

#[uniffi::export]
pub fn read_text_file(path: String) -> Result<String, MekhaError> {
    let bytes = std::fs::read(path).map_err(io)?;
    String::from_utf8(bytes).map_err(|_| MekhaError::Invalid { reason: "ไฟล์นี้ไม่ใช่ข้อความ (UTF-8)".into() })
}

/// Bangkok `YYYY-MM-DD-HHMMSS-mmm` for a unix time in milliseconds. Fixed width, so names sort by time.
fn stamp(ms: i64) -> String {
    let secs = ms.div_euclid(1000);
    let rest = (secs + 7 * 3600).rem_euclid(86_400);
    format!("{}-{:02}{:02}{:02}-{:03}", Day::from_unix(secs), rest / 3600, rest % 3600 / 60, rest % 60, ms.rem_euclid(1000))
}

fn now_ms() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0)
}

/// Backups in `dir`, oldest first. Their names sort by time.
fn backups(dir: &Path) -> Vec<PathBuf> {
    let mut found: Vec<PathBuf> = std::fs::read_dir(dir)
        .into_iter()
        .flatten()
        .flatten()
        .map(|e| e.path())
        .filter(|p| p.file_name().and_then(|n| n.to_str()).is_some_and(|n| n.starts_with("mekha-") && n.ends_with(".db")))
        .collect();
    found.sort();
    found
}

/// "2026-12-04 15:30" from "mekha-2026-12-04-153012-345.db".
fn when(p: &Path) -> Option<String> {
    let n = p.file_name()?.to_str()?.strip_prefix("mekha-")?.strip_suffix(".db")?;
    if !n.is_ascii() {
        return None;
    }
    let (day, time) = (n.get(..10)?, n.get(11..15)?);
    if !time.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    Some(format!("{day} {}:{}", &time[..2], &time[2..]))
}

fn prune(dir: &str) {
    let all = backups(Path::new(dir));
    for old in &all[..all.len().saturating_sub(KEEP)] {
        let _ = std::fs::remove_file(old);
    }
}

fn parse_methods(names: &[String]) -> Result<Vec<PaymentMethod>, MekhaError> {
    names.iter().map(|n| PaymentMethod::parse(n).ok_or_else(|| MekhaError::Invalid { reason: format!("ไม่รู้จักวิธีชำระ {n}") })).collect()
}

impl Shop {
    pub(crate) fn backup_at(&self, dir: &str, ms: i64) -> Result<String, MekhaError> {
        let path = self.write_backup(dir, ms)?;
        prune(dir);
        Ok(path)
    }

    fn write_backup(&self, dir: &str, ms: i64) -> Result<String, MekhaError> {
        std::fs::create_dir_all(dir).map_err(io)?;
        let mut ms = ms;
        let path = loop {
            let p = Path::new(dir).join(format!("mekha-{}.db", stamp(ms)));
            if !p.exists() {
                break p;
            }
            ms += 1;
        };
        self.store.lock().unwrap().backup_to(&path)?;
        Ok(path.to_string_lossy().into())
    }

    pub(crate) fn auto_backup_at(&self, dir: &str, ms: i64) -> Result<Option<String>, MekhaError> {
        let today = Day::from_unix(ms.div_euclid(1000)).to_string();
        if backups(Path::new(dir)).last().and_then(|p| when(p)).is_some_and(|w| w.starts_with(&today)) {
            return Ok(None);
        }
        self.backup_at(dir, ms).map(Some)
    }
}

#[uniffi::export]
impl Shop {
    /// Every payment of the period, of the given methods (all when empty) and cashier (everyone's
    /// when none), as CSV for Excel.
    pub fn transactions_csv(&self, period: Period, methods: Vec<String>, cashier: Option<String>) -> Result<String, MekhaError> {
        let ms = parse_methods(&methods)?;
        let filter = TransactionFilter { range: Some(range(&period, today())), cashier: cashier.map(mekha_core::model::StaffId), ..Default::default() };
        let txns = self.store.lock().unwrap().transactions(&filter)?;
        let txns: Vec<_> = txns.into_iter().filter(|t| ms.is_empty() || ms.contains(&t.method)).collect();
        Ok(export::transactions_csv(&txns))
    }

    /// Completed Lightning payments of the period, as CSV.
    pub fn lightning_report_csv(&self, period: Period) -> Result<String, MekhaError> {
        let (name, r, txns) = self.lightning_payments(&period)?;
        Ok(export::lightning_report_csv(&name, r, &txns))
    }

    /// The same report as an HTML page to print or turn into a PDF.
    pub fn lightning_report_html(&self, period: Period) -> Result<String, MekhaError> {
        let (name, r, txns) = self.lightning_payments(&period)?;
        Ok(export::lightning_report_html(&name, r, &txns, today()))
    }

    /// The receipt of one payment, with the whole bill, as an HTML page.
    pub fn receipt_html(&self, payment_id: String) -> Result<String, MekhaError> {
        Ok(export::receipt_html(&self.store.lock().unwrap().receipt(&payment_id)?))
    }

    /// Copies the whole shop into `dir` and returns the file. Keeps the newest seven.
    pub fn backup_now(&self, dir: String) -> Result<String, MekhaError> {
        self.backup_at(&dir, now_ms())
    }

    /// Backs up into `dir` unless it already has a backup from today. Returns the new file, if any.
    pub fn auto_backup(&self, dir: String) -> Result<Option<String>, MekhaError> {
        self.auto_backup_at(&dir, now_ms())
    }

    /// The backups in `dir`, newest first.
    pub fn backups(&self, dir: String) -> Vec<BackupFile> {
        backups(Path::new(&dir))
            .into_iter()
            .rev()
            .filter_map(|p| Some(BackupFile { at: when(&p)?, path: p.to_string_lossy().into() }))
            .collect()
    }

    /// Replaces the shop with the backup at `path`, after backing up what is here now into
    /// `backup_dir`. A file that is not a Mekha backup changes nothing. Old backups are pruned
    /// only afterwards, since `path` may be one of them.
    pub fn restore(&self, path: String, backup_dir: String) -> Result<(), MekhaError> {
        let safety = self.write_backup(&backup_dir, now_ms())?;
        let done = self.store.lock().unwrap().restore_from(path);
        match done {
            Ok(()) => {
                self.clear_lightning_state();
                prune(&backup_dir);
                Ok(())
            }
            Err(e) => {
                let _ = std::fs::remove_file(&safety);
                Err(e.into())
            }
        }
    }

    /// Deletes menus, bills, tables, settings, staff and every PIN, after an owner's PIN and a
    /// backup into `backup_dir`. The app then starts over at creating the owner PIN.
    pub fn wipe_all(&self, owner: crate::OwnerKey, backup_dir: String) -> Result<(), MekhaError> {
        if !self.unlock(owner.staff_id.clone(), owner.pin.clone())
            || !self.staff()?.iter().any(|s| s.id == owner.staff_id && s.role == crate::Role::Owner)
        {
            return Err(MekhaError::Invalid { reason: "PIN เจ้าของร้านไม่ถูกต้อง".into() });
        }
        self.backup_now(backup_dir)?;
        self.forget_pins()?;
        self.store.lock().unwrap().wipe()?;
        self.clear_lightning_state();
        Ok(())
    }
}

impl Shop {
    fn lightning_payments(&self, period: &Period) -> Result<(String, mekha_core::date::DateRange, Vec<mekha_core::model::Transaction>), MekhaError> {
        let r = range(period, today());
        let store = self.store.lock().unwrap();
        let txns = store.transactions(&TransactionFilter { range: Some(r), method: Some(PaymentMethod::Lightning), ..Default::default() })?;
        Ok((store.settings()?.shop_name, r, txns))
    }
}

#[cfg(test)]
mod tests {
    use std::collections::HashMap;
    use std::sync::{Arc, Mutex};

    use super::*;
    use crate::{MenuItem, SecretStore, Target};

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

    fn shop(name: &str) -> (Arc<Shop>, PathBuf) {
        let dir = std::env::temp_dir().join(format!("mekha-ffi-data-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let shop = Shop::open(dir.join("mekha.db").to_string_lossy().into(), Arc::new(Secrets::default())).unwrap();
        shop.set_first_owner_pin("123456".into()).unwrap();
        shop.reset_staff_pin(crate::OwnerKey { staff_id: "owner".into(), pin: "123456".into() }, "cashier".into(), "111111".into()).unwrap();
        shop.save_menu(MenuItem { id: "latte".into(), name: "ลาเต้".into(), price_satang: 8_500, category: None, image_path: None, available: true, sort_order: 0 }, vec![]).unwrap();
        let cart = shop.cart(None).unwrap().order_id;
        shop.add_menu_to_cart(cart.clone(), "latte".into(), vec![], 1, None).unwrap();
        shop.start_checkout(cart.clone()).unwrap();
        shop.pay_cash(cart, Target::Remaining, "cashier".into()).unwrap();
        (shop, dir)
    }

    #[test]
    fn backups_keep_a_week_and_one_a_day_happens_by_itself() {
        let (shop, dir) = shop("backups");
        let bdir = dir.join("backups").to_string_lossy().to_string();
        let day = 1_764_900_000_000; // 2025-12-05 09:00 Bangkok
        assert!(shop.auto_backup_at(&bdir, day).unwrap().is_some());
        assert!(shop.auto_backup_at(&bdir, day + 3_600_000).unwrap().is_none(), "one automatic backup a day");
        let twice = (shop.backup_at(&bdir, day).unwrap(), shop.backup_at(&bdir, day).unwrap());
        assert_ne!(twice.0, twice.1, "a second backup in the same instant is a new file");
        for d in 1..=8 {
            shop.backup_at(&bdir, day + d * 86_400_000).unwrap();
        }
        let kept = backups(Path::new(&bdir));
        assert_eq!(kept.len(), KEEP);
        let listed = shop.backups(bdir.clone());
        assert_eq!((listed.len(), listed[0].at.as_str()), (KEEP, "2025-12-13 09:00"), "newest first");
        assert!(kept[0].to_string_lossy().contains("2025-12-07"), "the oldest went first: {kept:?}");
    }

    #[test]
    fn a_restore_keeps_what_was_there_and_refuses_junk() {
        let (shop, dir) = shop("restore");
        let bdir = dir.join("backups").to_string_lossy().to_string();
        let saved = shop.backup_now(bdir.clone()).unwrap();
        shop.save_menu(MenuItem { id: "tea".into(), name: "ชาไทย".into(), price_satang: 6_000, category: None, image_path: None, available: true, sort_order: 1 }, vec![]).unwrap();

        let junk = dir.join("junk.json").to_string_lossy().to_string();
        write_text_file(junk.clone(), "{}".into()).unwrap();
        let err = shop.restore(junk, bdir.clone()).unwrap_err();
        assert_eq!(err.to_string(), "ไฟล์นี้ไม่ใช่ไฟล์สำรองของ Mekha");
        assert_eq!(shop.menus().unwrap().len(), 2, "junk changes nothing");

        shop.restore(saved, bdir.clone()).unwrap();
        assert_eq!(shop.menus().unwrap().iter().map(|m| m.name.as_str()).collect::<Vec<_>>(), ["ลาเต้"]);
        let safety = backups(Path::new(&bdir)).into_iter().last().unwrap();
        let mut before = mekha_core::store::Store::open_in_memory().unwrap();
        before.restore_from(&safety).unwrap();
        assert_eq!(before.menus().unwrap().len(), 2, "the shop as it was before the restore is kept");

        for _ in 0..KEEP {
            shop.backup_now(bdir.clone()).unwrap();
        }
        let oldest = backups(Path::new(&bdir))[0].to_string_lossy().to_string();
        shop.restore(oldest, bdir.clone()).expect("the oldest backup restores even though the safety copy makes eight");
        assert_eq!(backups(Path::new(&bdir)).len(), KEEP);
    }

    #[test]
    fn wiping_needs_the_owner_pin_and_starts_over() {
        let (shop, dir) = shop("wipe");
        let bdir = dir.join("backups").to_string_lossy().to_string();
        assert!(shop.wipe_all(crate::OwnerKey { staff_id: "owner".into(), pin: "000000".into() }, bdir.clone()).is_err());
        assert_eq!(shop.menus().unwrap().len(), 1);
        shop.wipe_all(crate::OwnerKey { staff_id: "owner".into(), pin: "123456".into() }, bdir.clone()).unwrap();
        assert!(shop.menus().unwrap().is_empty());
        assert!(shop.history(Period::Today, vec![], None, true).unwrap().rows.is_empty());
        assert!(shop.needs_first_owner().unwrap(), "back to creating the owner PIN");
        assert!(shop.staff().unwrap().iter().all(|s| !s.has_pin), "and no one has a PIN");
        assert_eq!(backups(Path::new(&bdir)).len(), 1, "a backup was taken first");
    }

    #[test]
    fn s9_s19_utf8_backup_name_ignored_and_failed_restore_keeps_oldest_backup() {
        let (shop, dir) = shop("s9-s19");
        let bdir = dir.join("backups");
        std::fs::create_dir_all(&bdir).unwrap();
        std::fs::write(bdir.join("mekha-2026-12-04-1ส.db"), b"").unwrap();
        assert!(shop.backups(bdir.to_string_lossy().into()).is_empty());
        let _ = std::fs::remove_file(bdir.join("mekha-2026-12-04-1ส.db"));

        for d in 1..=KEEP {
            shop.backup_at(&bdir.to_string_lossy(), 1_764_900_000_000 + d as i64 * 86_400_000).unwrap();
        }
        let before = backups(&bdir);
        assert_eq!(before.len(), KEEP);
        let oldest = before[0].clone();

        let junk = dir.join("junk.db");
        std::fs::write(&junk, b"junk").unwrap();
        assert!(shop.restore(junk.to_string_lossy().into(), bdir.to_string_lossy().into()).is_err());
        assert!(oldest.exists(), "failed restore must not prune existing backups");
        assert_eq!(backups(&bdir).len(), KEEP);
    }

    #[test]
    fn exports_follow_the_filter() {
        let (shop, _) = shop("exports");
        let csv = shop.transactions_csv(Period::Today, vec![], None).unwrap();
        assert_eq!(csv.trim_end().lines().count(), 2);
        assert!(csv.lines().next().unwrap().ends_with("เหตุผลยกเลิก"));
        assert_eq!(shop.transactions_csv(Period::Today, vec!["lightning".into()], None).unwrap().trim_end().lines().count(), 1);
        assert!(shop.lightning_report_html(Period::LastDays { days: 30 }).unwrap().contains("Mekha"));
        let id = shop.history(Period::Today, vec![], None, false).unwrap().rows[0].id.clone();
        assert!(shop.receipt_html(id).unwrap().contains("ลาเต้"));
    }
}
