//! Lightning at the till (design T07): ask the shop's Lightning Address for an invoice, record it as
//! a pending payment, and watch for the payment by every route the service offers (LUD-21 verify
//! URL, NIP-57 zap receipts). Network calls happen outside the database lock.

use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use mekha_core::lightning::Verified;
use mekha_core::model;
use mekha_core::money::Satang;
use mekha_core::net::{LightningAddress, LnurlClient, RateSource, ZapSetup};
use mekha_core::nostr::NostrKeys;
use mekha_core::store::PaymentDetails;
use mekha_core::watch::PaymentWatch;

use crate::checkout::{BillView, Target, bill_view};
use crate::{MekhaError, Shop};

/// Relays the zap receipts are asked to go to. Several, because one is often down (relay.damus.io
/// answered 503 throughout the 2026-12-03 tests).
const RELAYS: [&str; 3] = ["wss://relay.primal.net", "wss://nos.lol", "wss://relay.damus.io"];
const NOSTR_KEY: &str = "nostr.key";

#[derive(Default)]
pub(crate) struct LightningState {
    clients: Mutex<HashMap<String, Arc<LnurlClient>>>,
    rates: Mutex<Option<Arc<RateSource>>>,
    watches: Mutex<HashMap<String, Arc<Mutex<PaymentWatch>>>>,
    nostr_key_lock: Mutex<()>,
    /// Tests point these at a local server instead of the address's domain and CoinGecko.
    #[cfg(test)]
    pub(crate) urls: Mutex<Option<(String, String)>>,
}

/// How a pending Lightning payment stands.
#[derive(uniffi::Enum, Clone, Debug, PartialEq)]
pub enum LightningStatus {
    /// Still waiting. `automatic`: the app will see the payment by itself.
    Pending { automatic: bool },
    Paid,
    /// Expired, cancelled, or no longer pending for another reason.
    Over,
}

fn now() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs() as i64).unwrap_or(0)
}

fn invalid(reason: impl ToString) -> MekhaError {
    MekhaError::Invalid { reason: reason.to_string() }
}

impl Shop {
    pub(crate) fn drop_watch(&self, payment_id: &str) {
        self.lightning.watches.lock().unwrap().remove(payment_id);
    }

    pub(crate) fn drop_watches_for_order(&self, order_id: &str, store: &mekha_core::store::Store) {
        if let Ok(txns) = store.transactions_of_order(order_id) {
            let mut watches = self.lightning.watches.lock().unwrap();
            for t in txns {
                watches.remove(&t.id);
            }
        }
    }

    pub(crate) fn clear_lightning_state(&self) {
        self.lightning.watches.lock().unwrap().clear();
        self.lightning.clients.lock().unwrap().clear();
        *self.lightning.rates.lock().unwrap() = None;
    }

    fn nostr_keys(&self) -> Result<NostrKeys, MekhaError> {
        let _guard = self.lightning.nostr_key_lock.lock().unwrap();
        if let Some(hex) = self.secrets.get(NOSTR_KEY.into()) {
            let bytes: Vec<u8> = (0..hex.len()).step_by(2).filter_map(|i| u8::from_str_radix(hex.get(i..i + 2)?, 16).ok()).collect();
            if let Some(keys) = bytes.try_into().ok().and_then(NostrKeys::from_secret) {
                return Ok(keys);
            }
        }
        let mut secret = [0u8; 32];
        getrandom::fill(&mut secret).map_err(invalid)?;
        let keys = NostrKeys::from_secret(secret).ok_or_else(|| invalid("could not make a Nostr key"))?;
        self.secrets.put(NOSTR_KEY.into(), secret.iter().map(|b| format!("{b:02x}")).collect());
        Ok(keys)
    }

    fn lnurl(&self, address: &str) -> Result<Arc<LnurlClient>, MekhaError> {
        let mut clients = self.lightning.clients.lock().unwrap();
        if let Some(c) = clients.get(address) {
            return Ok(c.clone());
        }
        #[cfg(test)]
        if let Some((url, _)) = self.lightning.urls.lock().unwrap().clone() {
            return Ok(clients.entry(address.into()).or_insert_with(|| Arc::new(LnurlClient::for_url(url))).clone());
        }
        let parsed = LightningAddress::parse(address).map_err(invalid)?;
        Ok(clients.entry(address.into()).or_insert_with(|| Arc::new(LnurlClient::new(&parsed))).clone())
    }

    fn rates(&self) -> Arc<RateSource> {
        let mut rates = self.lightning.rates.lock().unwrap();
        #[cfg(test)]
        if let Some((_, url)) = self.lightning.urls.lock().unwrap().clone() {
            return rates.get_or_insert_with(|| Arc::new(RateSource::with_feeds([(mekha_core::net::RateFeed::CoinGecko, url)]))).clone();
        }
        rates.get_or_insert_with(|| Arc::new(RateSource::default())).clone()
    }
}

#[uniffi::export]
impl Shop {
    /// Asks the shop's Lightning Address for an invoice for `target` and records it as a pending
    /// payment. Blocks on the network (rate, LNURL) for up to about 30 seconds: call it off the
    /// main thread.
    pub fn open_lightning(&self, order_id: String, target: Target, cashier: String) -> Result<BillView, MekhaError> {
        let (address, amount) = {
            let mut store = self.store.lock().unwrap();
            let address = store.settings()?.lightning_address.ok_or_else(|| invalid("ยังไม่ได้ตั้ง Lightning Address ในหน้าตั้งค่า"))?;
            let bill = bill_view(&mut store, &order_id)?;
            let amount = match &target {
                Target::Remaining => bill.remaining_satang,
                Target::Person { index } => *bill.person_amounts.get(*index as usize).unwrap_or(&0),
                Target::Units { indices } => indices.iter().filter_map(|i| bill.unit_prices.get(*i as usize)).sum(),
            };
            (address, amount)
        };
        if amount <= 0 {
            return Err(invalid("ไม่มียอดเหลือให้จ่าย"));
        }
        let rate = self.rates().btc_thb().map_err(|e| invalid(format!("ดึงเรท BTC ไม่ได้: {e}")))?;
        let zap = ZapSetup { keys: self.nostr_keys()?, relays: RELAYS.map(String::from).to_vec() };
        let charge = self.lnurl(&address)?.charge(Satang(amount), rate, now(), Some(&zap)).map_err(|e| invalid(format!("ขอ invoice ไม่ได้: {e}")))?;
        let mut store = self.store.lock().unwrap();
        let details = PaymentDetails::Lightning {
            invoice: charge.invoice.bolt11.clone(),
            verify_url: charge.verify_url.clone(),
            amount_sat: charge.amount_sat,
            btc_rate_thb: rate,
            expires_at: Some(charge.invoice.expires_at),
            serial: 0,
        };
        let payment_id = store.pay_expecting(&order_id, &crate::checkout::to_core_target(&target), Some(Satang(amount)), &details, Some(&model::StaffId(cashier)))?;
        self.lightning.watches.lock().unwrap().insert(payment_id, Arc::new(Mutex::new(PaymentWatch::start(&charge))));
        bill_view(&mut store, &order_id)
    }

    /// Waits up to `wait_ms` for the payment, then reports. A payment seen by the watch is recorded
    /// as completed with its preimage. After an app restart there is no watch, and the cashier
    /// confirms by hand.
    pub fn watch_lightning(&self, payment_id: String, wait_ms: u32) -> Result<LightningStatus, MekhaError> {
        let status = {
            let mut store = self.store.lock().unwrap();
            store.expire_overdue(now())?;
            store.transaction(&payment_id)?.map(|t| t.status)
        };
        match status {
            Some(model::TransactionStatus::Pending) => {}
            Some(model::TransactionStatus::Completed) => {
                self.drop_watch(&payment_id);
                return Ok(LightningStatus::Paid);
            }
            _ => {
                self.drop_watch(&payment_id);
                return Ok(LightningStatus::Over);
            }
        }
        let watch = self.lightning.watches.lock().unwrap().get(&payment_id).cloned();
        let Some(watch) = watch else { return Ok(LightningStatus::Pending { automatic: false }) };
        let (automatic, seen) = {
            let w = watch.lock().unwrap();
            (w.is_automatic(), w.check(Duration::from_millis(wait_ms as u64)))
        };
        match seen {
            Ok(Verified::Settled { preimage }) => {
                self.drop_watch(&payment_id);
                match self.store.lock().unwrap().confirm(&payment_id, preimage.as_deref()) {
                    Ok(_) => Ok(LightningStatus::Paid),
                    Err(mekha_core::store::StoreError::Rejected(mekha_core::checkout::Rejection::NotPending)) => Ok(LightningStatus::Over),
                    Err(e) => Err(e.into()),
                }
            }
            Ok(Verified::Pending) | Err(_) => {
                let expired = {
                    let mut store = self.store.lock().unwrap();
                    store.expire_overdue(now())?;
                    store.transaction(&payment_id)?.map(|t| t.status)
                };
                match expired {
                    Some(model::TransactionStatus::Completed) => {
                        self.drop_watch(&payment_id);
                        Ok(LightningStatus::Paid)
                    }
                    Some(model::TransactionStatus::Pending) => Ok(LightningStatus::Pending { automatic }),
                    _ => {
                        self.drop_watch(&payment_id);
                        Ok(LightningStatus::Over)
                    }
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use std::collections::HashMap;
    use std::time::{Duration, SystemTime, UNIX_EPOCH};

    use bitcoin::hashes::{Hash, sha256};
    use bitcoin::secp256k1::{Secp256k1, SecretKey};
    use lightning_invoice::{Currency, InvoiceBuilder, PaymentSecret};
    use mockito::{Matcher, Server};
    use serde_json::json;

    use super::*;
    use crate::{MenuItem, SecretStore};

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

    fn invoice(msat: u64, metadata: &str) -> String {
        let key = SecretKey::from_slice(&[0x42; 32]).unwrap();
        InvoiceBuilder::new(Currency::Bitcoin)
            .description_hash(sha256::Hash::hash(metadata.as_bytes()))
            .payment_hash(sha256::Hash::hash(&[7; 32]))
            .payment_secret(PaymentSecret([9; 32]))
            .amount_milli_satoshis(msat)
            .duration_since_epoch(SystemTime::now().duration_since(UNIX_EPOCH).unwrap())
            .expiry_time(Duration::from_secs(900))
            .min_final_cltv_expiry_delta(144)
            .build_signed(|h| Secp256k1::new().sign_ecdsa_recoverable(h, &key))
            .unwrap()
            .to_string()
    }

    #[test]
    fn a_lightning_bill_is_paid_when_the_verify_url_says_so() {
        let mut server = Server::new();
        let meta = r#"[["text/plain","mekha"]]"#;
        server
            .mock("GET", "/p")
            .with_body(json!({"tag": "payRequest", "callback": format!("{}/cb", server.url()), "minSendable": 1000, "maxSendable": 1_000_000_000, "metadata": meta}).to_string())
            .create();
        // ฿85 at 3,400,000 THB/BTC is 2,500 sats.
        server
            .mock("GET", "/cb")
            .match_query(Matcher::Any)
            .with_body(json!({"pr": invoice(2_500_000, meta), "verify": format!("{}/verify", server.url())}).to_string())
            .create();
        server.mock("GET", "/rate").with_body(r#"{"bitcoin":{"thb":3400000}}"#).create();
        let pending = server.mock("GET", "/verify").with_body(r#"{"status":"OK","settled":false}"#).create();

        let path = std::env::temp_dir().join(format!("mekha-ffi-ln-{}.db", std::process::id()));
        let _ = std::fs::remove_file(&path);
        let secrets = Arc::new(Secrets::default());
        let shop = Shop::open(path.to_string_lossy().into(), secrets.clone()).unwrap();
        *shop.lightning.urls.lock().unwrap() = Some((format!("{}/p", server.url()), format!("{}/rate", server.url())));
        let mut s = shop.settings().unwrap();
        s.lightning_address = Some("mekha@example.com".into());
        shop.save_settings(s).unwrap();
        shop.save_menu(MenuItem { id: "latte".into(), name: "ลาเต้".into(), price_satang: 8_500, category: None, image_path: None, available: true, sort_order: 0 }, vec![]).unwrap();
        let order = shop.cart(None).unwrap().order_id;
        shop.add_menu_to_cart(order.clone(), "latte".into(), vec![], 1, None).unwrap();
        shop.start_checkout(order.clone()).unwrap();

        let bill = shop.open_lightning(order.clone(), Target::Remaining, "cashier".into()).unwrap();
        let p = bill.payments.last().unwrap().clone();
        assert_eq!((p.method.as_str(), p.status.as_str(), p.amount_sat), ("lightning", "pending", Some(2_500)));
        assert!(p.expires_at.unwrap() > now());
        assert!(secrets.get(NOSTR_KEY.into()).is_some(), "the shop's Nostr key is made once and kept");

        assert_eq!(shop.watch_lightning(p.id.clone(), 100).unwrap(), LightningStatus::Pending { automatic: true });
        pending.remove();
        server.mock("GET", "/verify").with_body(format!(r#"{{"status":"OK","settled":true,"preimage":"{}"}}"#, "07".repeat(32))).create();
        assert_eq!(shop.watch_lightning(p.id.clone(), 100).unwrap(), LightningStatus::Paid);
        assert!(shop.lightning.watches.lock().unwrap().is_empty(), "a paid answer drops the watch at once");
        let bill = shop.bill(order).unwrap();
        assert_eq!(bill.status, "paid");
        assert_eq!(shop.watch_lightning(p.id, 0).unwrap(), LightningStatus::Paid, "asking again stays paid");
        assert!(shop.lightning.watches.lock().unwrap().is_empty());
    }

    #[test]
    fn s17_confirm_void_restore_and_wipe_drop_the_watch() {
        let mut server = Server::new();
        let meta = r#"[["text/plain","mekha"]]"#;
        server
            .mock("GET", "/p")
            .with_body(json!({"tag": "payRequest", "callback": format!("{}/cb", server.url()), "minSendable": 1000, "maxSendable": 1_000_000_000, "metadata": meta}).to_string())
            .create();
        server
            .mock("GET", "/cb")
            .match_query(Matcher::Any)
            .with_body(json!({"pr": invoice(2_500_000, meta), "verify": format!("{}/verify", server.url())}).to_string())
            .create();
        server.mock("GET", "/rate").with_body(r#"{"bitcoin":{"thb":3400000}}"#).create();
        server.mock("GET", "/verify").with_body(r#"{"status":"OK","settled":false}"#).create();

        let dir = std::env::temp_dir().join(format!("mekha-ffi-ln-s17-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let backups = dir.join("backups");
        std::fs::create_dir_all(&backups).unwrap();
        let backups: String = backups.to_string_lossy().into();
        let shop = Shop::open(dir.join("mekha.db").to_string_lossy().into(), Arc::new(Secrets::default())).unwrap();
        shop.set_first_owner_pin("123456".into()).unwrap();
        *shop.lightning.urls.lock().unwrap() = Some((format!("{}/p", server.url()), format!("{}/rate", server.url())));
        let mut s = shop.settings().unwrap();
        s.lightning_address = Some("mekha@example.com".into());
        shop.save_settings(s).unwrap();
        shop.save_menu(MenuItem { id: "latte".into(), name: "ลาเต้".into(), price_satang: 8_500, category: None, image_path: None, available: true, sort_order: 0 }, vec![]).unwrap();

        let watching = |shop: &Shop| shop.lightning.watches.lock().unwrap().len();
        let open = |shop: &Shop| {
            let order = shop.cart(None).unwrap().order_id;
            shop.add_menu_to_cart(order.clone(), "latte".into(), vec![], 1, None).unwrap();
            shop.start_checkout(order.clone()).unwrap();
            let payment = shop.open_lightning(order.clone(), Target::Remaining, "cashier".into()).unwrap().payments.last().unwrap().id.clone();
            assert_eq!(watching(shop), 1, "an open invoice is watched");
            (order, payment)
        };

        let (_, payment) = open(&shop);
        shop.confirm_payment(payment).unwrap();
        assert_eq!(watching(&shop), 0, "confirm drops the watch");

        let (order, _) = open(&shop);
        shop.void_bill(order, "ลูกค้ายกเลิก".into(), "owner".into(), None).unwrap();
        assert_eq!(watching(&shop), 0, "void drops the watch");

        let snapshot = shop.backup_now(backups.clone()).unwrap();
        open(&shop);
        shop.restore(snapshot, backups.clone()).unwrap();
        assert_eq!(watching(&shop), 0, "restore drops the watch");

        open(&shop);
        shop.wipe_all(crate::OwnerKey { staff_id: "owner".into(), pin: "123456".into() }, backups).unwrap();
        assert_eq!(watching(&shop), 0, "wipe drops the watch");
    }

    #[test]
    fn s18_void_while_verify_answers_paid_returns_over_and_drops_the_watch() {
        use std::sync::Barrier;

        let mut server = Server::new();
        let meta = r#"[["text/plain","mekha"]]"#;
        server
            .mock("GET", "/p")
            .with_body(json!({"tag": "payRequest", "callback": format!("{}/cb", server.url()), "minSendable": 1000, "maxSendable": 1_000_000_000, "metadata": meta}).to_string())
            .create();
        server
            .mock("GET", "/cb")
            .match_query(Matcher::Any)
            .with_body(json!({"pr": invoice(2_500_000, meta), "verify": format!("{}/verify", server.url())}).to_string())
            .create();
        server.mock("GET", "/rate").with_body(r#"{"bitcoin":{"thb":3400000}}"#).create();
        let (asked, answer) = (Arc::new(Barrier::new(2)), Arc::new(Barrier::new(2)));
        let (asked_v, answer_v) = (asked.clone(), answer.clone());
        server
            .mock("GET", "/verify")
            .with_body_from_request(move |_| {
                asked_v.wait();
                answer_v.wait();
                format!(r#"{{"status":"OK","settled":true,"preimage":"{}"}}"#, "07".repeat(32)).into_bytes()
            })
            .create();

        let path = std::env::temp_dir().join(format!("mekha-ffi-ln-s18-{}.db", std::process::id()));
        let _ = std::fs::remove_file(&path);
        let shop = Shop::open(path.to_string_lossy().into(), Arc::new(Secrets::default())).unwrap();
        *shop.lightning.urls.lock().unwrap() = Some((format!("{}/p", server.url()), format!("{}/rate", server.url())));
        let mut s = shop.settings().unwrap();
        s.lightning_address = Some("mekha@example.com".into());
        shop.save_settings(s).unwrap();
        shop.save_menu(MenuItem { id: "latte".into(), name: "ลาเต้".into(), price_satang: 8_500, category: None, image_path: None, available: true, sort_order: 0 }, vec![]).unwrap();
        let order = shop.cart(None).unwrap().order_id;
        shop.add_menu_to_cart(order.clone(), "latte".into(), vec![], 1, None).unwrap();
        shop.start_checkout(order.clone()).unwrap();
        let payment = shop.open_lightning(order.clone(), Target::Remaining, "cashier".into()).unwrap().payments.last().unwrap().id.clone();

        let watcher = {
            let (shop, payment) = (shop.clone(), payment.clone());
            std::thread::spawn(move || shop.watch_lightning(payment, 50))
        };
        asked.wait();
        shop.void_bill(order.clone(), "ลูกค้ายกเลิก".into(), "owner".into(), None).unwrap();
        answer.wait();
        assert_eq!(watcher.join().unwrap().unwrap(), LightningStatus::Over, "a paid answer after the void is not an error");
        assert!(shop.lightning.watches.lock().unwrap().is_empty());
        assert_eq!(shop.bill(order).unwrap().status, "voided");
    }

    #[test]
    fn p2_concurrent_callers_get_one_nostr_key() {
        /// Slow to read, so callers without the lock would all see no key and each make one.
        #[derive(Default)]
        struct SlowSecrets {
            inner: Secrets,
            puts: Mutex<usize>,
        }
        impl SecretStore for SlowSecrets {
            fn put(&self, key: String, value: String) {
                *self.puts.lock().unwrap() += 1;
                self.inner.put(key, value);
            }
            fn get(&self, key: String) -> Option<String> {
                std::thread::sleep(Duration::from_millis(30));
                self.inner.get(key)
            }
            fn remove(&self, key: String) {
                self.inner.remove(key);
            }
        }

        let path = std::env::temp_dir().join(format!("mekha-ffi-ln-p2-{}.db", std::process::id()));
        let _ = std::fs::remove_file(&path);
        let secrets = Arc::new(SlowSecrets::default());
        let shop = Shop::open(path.to_string_lossy().into(), secrets.clone()).unwrap();
        let start = Arc::new(std::sync::Barrier::new(8));
        let keys: Vec<String> = (0..8)
            .map(|_| {
                let (shop, start) = (shop.clone(), start.clone());
                std::thread::spawn(move || {
                    start.wait();
                    shop.nostr_keys().unwrap().public_key()
                })
            })
            .collect::<Vec<_>>()
            .into_iter()
            .map(|h| h.join().unwrap())
            .collect();
        assert!(keys.iter().all(|k| *k == keys[0]), "every caller gets the same key");
        assert_eq!(*secrets.puts.lock().unwrap(), 1, "the key is stored once");
    }

    #[test]
    fn s1_s15_s17_s18_lightning_toctou_expiry_watch_cleanup_and_cancel_race() {
        use std::sync::Barrier;

        let mut server = Server::new();
        let meta = r#"[["text/plain","mekha"]]"#;
        server
            .mock("GET", "/p")
            .with_body(json!({"tag":"payRequest","callback":format!("{}/cb", server.url()),"minSendable":1_000,"maxSendable":1_000_000_000,"metadata":meta}).to_string())
            .create();
        server.mock("GET", "/rate").with_body(r#"{"bitcoin":{"thb":3400000}}"#).create();

        // S1: TOCTOU discount while /cb in flight is refused
        let hit = Arc::new(Barrier::new(2));
        let rel = Arc::new(Barrier::new(2));
        let (h2, r2) = (hit.clone(), rel.clone());
        let pr_long = invoice(2_500_000, meta);
        let cb1 = server
            .mock("GET", "/cb")
            .match_query(Matcher::Any)
            .with_body_from_request(move |_| {
                h2.wait();
                r2.wait();
                json!({"pr": pr_long}).to_string().into_bytes()
            })
            .create();

        let dir = std::env::temp_dir().join(format!("mekha-ffi-ln-s1-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let shop = Shop::open(dir.join("mekha.db").to_string_lossy().into(), Arc::new(Secrets::default())).unwrap();
        shop.set_first_owner_pin("123456".into()).unwrap();
        *shop.lightning.urls.lock().unwrap() = Some((format!("{}/p", server.url()), format!("{}/rate", server.url())));
        let mut s = shop.settings().unwrap();
        s.lightning_address = Some("mekha@example.com".into());
        shop.save_settings(s).unwrap();
        shop.save_menu(MenuItem { id: "latte".into(), name: "ลาเต้".into(), price_satang: 8_500, category: None, image_path: None, available: true, sort_order: 0 }, vec![]).unwrap();
        let o1 = shop.cart(None).unwrap().order_id;
        shop.add_menu_to_cart(o1.clone(), "latte".into(), vec![], 1, None).unwrap();
        shop.start_checkout(o1.clone()).unwrap();

        let shop_t = shop.clone();
        let o1_t = o1.clone();
        let handle = std::thread::spawn(move || shop_t.open_lightning(o1_t, Target::Remaining, "cashier".into()));
        hit.wait();
        shop.set_bill_discount(o1.clone(), Some(crate::DiscountInput { percent: false, value: 5_000 })).unwrap();
        rel.wait();
        assert!(handle.join().unwrap().is_err(), "S1: TOCTOU amount change must be rejected");
        assert!(shop.lightning.watches.lock().unwrap().is_empty());
        cb1.remove();

        // S17 + S18: cancel_payment drops watch; cancel during verify returns Over cleanly
        let hit_v = Arc::new(Barrier::new(2));
        let rel_v = Arc::new(Barrier::new(2));
        let (hv2, rv2) = (hit_v.clone(), rel_v.clone());
        let cb2 = server
            .mock("GET", "/cb")
            .match_query(Matcher::Any)
            .with_body(json!({"pr": invoice(2_500_000, meta), "verify": format!("{}/verify", server.url())}).to_string())
            .create();
        let v_mock = server
            .mock("GET", "/verify")
            .with_body_from_request(move |_| {
                hv2.wait();
                rv2.wait();
                format!(r#"{{"status":"OK","settled":true,"preimage":"{}"}}"#, "07".repeat(32)).into_bytes()
            })
            .create();

        shop.set_bill_discount(o1.clone(), None).unwrap();
        let b2 = shop.open_lightning(o1.clone(), Target::Remaining, "owner".into()).unwrap();
        let p2 = b2.payments.last().unwrap().id.clone();
        let shop_w = shop.clone();
        let p2_w = p2.clone();
        let wh = std::thread::spawn(move || shop_w.watch_lightning(p2_w, 50));
        hit_v.wait();
        shop.cancel_payment(p2.clone()).unwrap();
        rel_v.wait();
        assert_eq!(wh.join().unwrap().unwrap(), LightningStatus::Over);
        assert!(shop.lightning.watches.lock().unwrap().is_empty());
        cb2.remove();
        v_mock.remove();

        // S15: expired invoice transitions to Over in watch_lightning and expired in history
        let key = SecretKey::from_slice(&[0x42; 32]).unwrap();
        let short_pr = InvoiceBuilder::new(Currency::Bitcoin)
            .description_hash(sha256::Hash::hash(meta.as_bytes()))
            .payment_hash(sha256::Hash::hash(&[7; 32]))
            .payment_secret(PaymentSecret([9; 32]))
            .amount_milli_satoshis(2_500_000)
            .duration_since_epoch(SystemTime::now().duration_since(UNIX_EPOCH).unwrap())
            .expiry_time(Duration::from_secs(1))
            .min_final_cltv_expiry_delta(144)
            .build_signed(|h| Secp256k1::new().sign_ecdsa_recoverable(h, &key))
            .unwrap()
            .to_string();
        server
            .mock("GET", "/cb")
            .match_query(Matcher::Any)
            .with_body(json!({"pr": short_pr, "verify": format!("{}/verify", server.url())}).to_string())
            .create();
        server.mock("GET", "/verify").with_body(r#"{"status":"OK","settled":false}"#).create();
        let b3 = shop.open_lightning(o1, Target::Remaining, "owner".into()).unwrap();
        let p3 = b3.payments.last().unwrap().id.clone();
        std::thread::sleep(Duration::from_secs(2));
        assert_eq!(shop.watch_lightning(p3.clone(), 50).unwrap(), LightningStatus::Over);
        let hist = shop.history(crate::history::Period::Today, vec![], None, true).unwrap();
        assert_eq!(hist.rows.iter().find(|r| r.id == p3).unwrap().status, "expired");
        assert!(shop.lightning.watches.lock().unwrap().is_empty());
    }
}
