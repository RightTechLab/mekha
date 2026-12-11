//! A Lightning charge is watched by every route its service offers: the LUD-21 verify URL, Nostr
//! relays for a NIP-57 zap receipt, both, or neither. A local LNURL server (mockito) and a local
//! relay (tungstenite) stand in for the real ones.

use std::net::TcpListener;
use std::sync::mpsc;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use bitcoin::hashes::{Hash, sha256};
use bitcoin::secp256k1::{Secp256k1, SecretKey};
use lightning_invoice::{Currency, InvoiceBuilder, PaymentSecret};
use mekha_core::lightning::{InvoiceProblem, Verified};
use mekha_core::money::Satang;
use mekha_core::net::{LightningCharge, LnurlClient, NetError, ZapSetup};
use mekha_core::nostr::{NostrKeys, ZapRequest, sign_receipt};
use mekha_core::watch::PaymentWatch;
use mockito::{Matcher, Server};
use serde_json::{Value, json};
use tungstenite::Message;

const META: &str = r#"[["text/plain","Pay to mekha"]]"#;
const RATE: f64 = 3_400_000.0;
const PREIMAGE: [u8; 32] = [7; 32];

fn now() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64
}

fn hex(b: &[u8]) -> String {
    b.iter().map(|x| format!("{x:02x}")).collect()
}

fn invoice(msat: u64, committed: &str) -> String {
    let key = SecretKey::from_slice(&[0x42; 32]).unwrap();
    InvoiceBuilder::new(Currency::Bitcoin)
        .description_hash(sha256::Hash::hash(committed.as_bytes()))
        .payment_hash(sha256::Hash::hash(&PREIMAGE))
        .payment_secret(PaymentSecret([9; 32]))
        .amount_milli_satoshis(msat)
        .duration_since_epoch(SystemTime::now().duration_since(UNIX_EPOCH).unwrap())
        .expiry_time(Duration::from_secs(600))
        .min_final_cltv_expiry_delta(144)
        .build_signed(|h| Secp256k1::new().sign_ecdsa_recoverable(h, &key))
        .unwrap()
        .to_string()
}

fn query_param(path_and_query: &str, name: &str) -> Option<String> {
    let query = path_and_query.split_once('?')?.1;
    let raw = query.split('&').find_map(|kv| kv.strip_prefix(&format!("{name}=")))?;
    let bytes = raw.as_bytes();
    let mut out = vec![];
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' {
            out.push(u8::from_str_radix(&raw[i + 1..i + 3], 16).unwrap());
            i += 3;
        } else {
            out.push(bytes[i]);
            i += 1;
        }
    }
    Some(String::from_utf8(out).unwrap())
}

/// A relay on 127.0.0.1 that answers one subscription and publishes whatever events are pushed
/// into the returned sender.
fn relay() -> (String, mpsc::Sender<Value>) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("ws://{}", listener.local_addr().unwrap());
    let (tx, rx) = mpsc::channel::<Value>();
    std::thread::spawn(move || {
        let (stream, _) = listener.accept().unwrap();
        let mut ws = tungstenite::accept(stream).unwrap();
        let Ok(Message::Text(req)) = ws.read() else { return };
        let req: Value = serde_json::from_str(&req).unwrap();
        assert_eq!(req[2]["kinds"], json!([9735]));
        ws.send(Message::text(json!(["EOSE", req[1]]).to_string())).unwrap();
        for event in rx {
            if ws.send(Message::text(json!(["EVENT", req[1], event]).to_string())).is_err() {
                return;
            }
        }
    });
    (url, tx)
}

struct Lnurl {
    server: mockito::ServerGuard,
    service: NostrKeys,
    zap_request: Arc<Mutex<Option<String>>>,
}

/// An LNURL service. `zaps`: it advertises a Nostr key and binds invoices to zap requests.
/// `verify`: it hands out a LUD-21 verify URL that answers `settled`.
fn lnurl(zaps: bool, verify: Option<bool>) -> Lnurl {
    let mut server = Server::new();
    let service = NostrKeys::from_secret([2; 32]).unwrap();
    let mut params = json!({"tag": "payRequest", "callback": format!("{}/cb", server.url()), "minSendable": 1_000, "maxSendable": 100_000_000, "metadata": META});
    if zaps {
        params["allowsNostr"] = json!(true);
        params["nostrPubkey"] = json!(service.public_key());
    }
    server.mock("GET", "/p").with_body(params.to_string()).create();
    let zap_request = Arc::new(Mutex::new(None));
    let (seen, verify_url) = (zap_request.clone(), verify.map(|_| format!("{}/verify", server.url())));
    server
        .mock("GET", "/cb")
        .match_query(Matcher::Any)
        .with_body_from_request(move |req| {
            let pq = req.path_and_query();
            let msat: u64 = query_param(pq, "amount").unwrap().parse().unwrap();
            let nostr = query_param(pq, "nostr").filter(|_| zaps);
            *seen.lock().unwrap() = nostr.clone();
            let pr = invoice(msat, nostr.as_deref().unwrap_or(META));
            json!({"pr": pr, "verify": verify_url, "routes": []}).to_string().into_bytes()
        })
        .create();
    if let Some(settled) = verify {
        let preimage = hex(&PREIMAGE);
        server
            .mock("GET", "/verify")
            .with_body_from_request(move |_| json!({"status": "OK", "settled": settled, "preimage": if settled { Some(&preimage) } else { None }}).to_string().into_bytes())
            .create();
    }
    Lnurl { server, service, zap_request }
}

fn charge(service: &Lnurl, relays: Vec<String>) -> LightningCharge {
    let setup = ZapSetup { keys: NostrKeys::from_secret([1; 32]).unwrap(), relays };
    LnurlClient::for_url(format!("{}/p", service.server.url())).charge(Satang(17_680), RATE, now(), Some(&setup)).unwrap()
}

fn receipt(service: &Lnurl, charge: &LightningCharge, signer: &NostrKeys) -> Value {
    let zap = charge.zap.as_ref().unwrap();
    let request = ZapRequest { json: service.zap_request.lock().unwrap().clone().unwrap(), ..zap.request.clone() };
    sign_receipt(signer, &request, &charge.invoice.bolt11, Some(&hex(&PREIMAGE)), now())
}

#[test]
fn relay_only_service_is_watched_on_nostr() {
    let service = lnurl(true, None);
    let (relay, publish) = relay();
    let charge = charge(&service, vec![relay]);
    assert!(charge.verify_url.is_none());
    assert_eq!(charge.zap.as_ref().unwrap().service_pubkey, service.service.public_key());
    let watch = PaymentWatch::start(&charge);
    assert!(watch.is_automatic());
    assert_eq!(watch.check(Duration::from_millis(300)).unwrap(), Verified::Pending);

    let forged = receipt(&service, &charge, &NostrKeys::from_secret([3; 32]).unwrap());
    publish.send(forged).unwrap();
    assert_eq!(watch.check(Duration::from_millis(500)).unwrap(), Verified::Pending, "a receipt from another key is ignored");

    publish.send(receipt(&service, &charge, &service.service)).unwrap();
    let started = Instant::now();
    assert_eq!(watch.check(Duration::from_secs(5)).unwrap(), Verified::Settled { preimage: Some(hex(&PREIMAGE)) });
    assert!(started.elapsed() < Duration::from_secs(2), "the receipt is seen as soon as it arrives");
    assert_eq!(watch.check(Duration::ZERO).unwrap(), Verified::Settled { preimage: Some(hex(&PREIMAGE)) }, "settled stays settled");
}

#[test]
fn verify_only_service_is_watched_by_url() {
    let service = lnurl(false, Some(true));
    let charge = charge(&service, vec!["wss://relay.example".into()]);
    assert!(charge.zap.is_none(), "no zap without allowsNostr");
    let watch = PaymentWatch::start(&charge);
    assert!(watch.is_automatic());
    assert_eq!(watch.check(Duration::from_secs(5)).unwrap(), Verified::Settled { preimage: Some(hex(&PREIMAGE)) });
}

#[test]
fn with_both_routes_the_relay_can_win() {
    let service = lnurl(true, Some(false));
    let (relay, publish) = relay();
    let charge = charge(&service, vec![relay]);
    assert!(charge.verify_url.is_some() && charge.zap.is_some());
    let watch = PaymentWatch::start(&charge);
    assert_eq!(watch.check(Duration::from_millis(300)).unwrap(), Verified::Pending);
    publish.send(receipt(&service, &charge, &service.service)).unwrap();
    assert!(matches!(watch.check(Duration::from_secs(5)).unwrap(), Verified::Settled { .. }));
}

#[test]
fn with_no_route_the_cashier_confirms_by_hand() {
    let service = lnurl(false, None);
    let charge = charge(&service, vec![]);
    let watch = PaymentWatch::start(&charge);
    assert!(!watch.is_automatic());
    let started = Instant::now();
    assert_eq!(watch.check(Duration::from_secs(5)).unwrap(), Verified::Pending);
    assert!(started.elapsed() < Duration::from_secs(1), "nothing to wait for");
}

#[test]
fn a_service_that_ignores_the_zap_still_gets_paid_without_relays() {
    let mut server = Server::new();
    let service = NostrKeys::from_secret([2; 32]).unwrap();
    let params = json!({"tag": "payRequest", "callback": format!("{}/cb", server.url()), "minSendable": 1_000, "maxSendable": 100_000_000, "metadata": META, "allowsNostr": true, "nostrPubkey": service.public_key()});
    server.mock("GET", "/p").with_body(params.to_string()).create();
    server.mock("GET", "/cb").match_query(Matcher::Any).with_body(json!({"pr": invoice(5_200_000, META)}).to_string()).create();
    let setup = ZapSetup { keys: NostrKeys::from_secret([1; 32]).unwrap(), relays: vec!["wss://relay.example".into()] };
    let charge = LnurlClient::for_url(format!("{}/p", server.url())).charge(Satang(17_680), RATE, now(), Some(&setup)).unwrap();
    assert!(charge.zap.is_none());
    assert!(!PaymentWatch::start(&charge).is_automatic());
}

#[test]
fn s16_s24_s25_s26_watch_rate_limit_empty_relays_direct_desc_and_https_host() {
    use std::sync::atomic::{AtomicUsize, Ordering};

    // S24: empty relays with zap-capable service (no verify) is NOT automatic; with bad verify preimage returns Err
    let svc_no_verify = lnurl(true, None);
    let ch = charge(&svc_no_verify, vec![]);
    assert!(!PaymentWatch::start(&ch).is_automatic());

    // S25: Direct BOLT11 description drops zap so watch does not lie about being automatic
    let mut direct_srv = Server::new();
    let svc_key = NostrKeys::from_secret([2; 32]).unwrap();
    direct_srv
        .mock("GET", "/p")
        .with_body(json!({"tag":"payRequest","callback":format!("{}/cb", direct_srv.url()),"minSendable":1_000,"maxSendable":100_000_000,"metadata":META,"allowsNostr":true,"nostrPubkey":svc_key.public_key()}).to_string())
        .create();
    let key = SecretKey::from_slice(&[0x42; 32]).unwrap();
    let direct_pr = InvoiceBuilder::new(Currency::Bitcoin)
        .description("Plain description".into())
        .payment_hash(sha256::Hash::hash(&PREIMAGE))
        .payment_secret(PaymentSecret([9; 32]))
        .amount_milli_satoshis(5_200_000)
        .duration_since_epoch(SystemTime::now().duration_since(UNIX_EPOCH).unwrap())
        .expiry_time(Duration::from_secs(600))
        .min_final_cltv_expiry_delta(144)
        .build_signed(|h| Secp256k1::new().sign_ecdsa_recoverable(h, &key))
        .unwrap()
        .to_string();
    direct_srv.mock("GET", "/cb").match_query(Matcher::Any).with_body(json!({"pr": direct_pr}).to_string()).create();
    let setup = ZapSetup { keys: NostrKeys::from_secret([1; 32]).unwrap(), relays: vec!["wss://relay.example".into()] };
    let direct_charge = LnurlClient::for_url(format!("{}/p", direct_srv.url())).charge(Satang(17_680), RATE, now(), Some(&setup)).unwrap();
    assert!(direct_charge.zap.is_none());
    assert!(!PaymentWatch::start(&direct_charge).is_automatic());

    // S26: plaintext external host starting with http://localhost.evil.example is refused
    let mut evil_srv = Server::new();
    evil_srv
        .mock("GET", "/p")
        .with_body(json!({"tag":"payRequest","callback":"http://localhost.evil.example/cb","minSendable":1_000,"maxSendable":100_000_000,"metadata":META}).to_string())
        .create();
    assert!(LnurlClient::for_url(format!("{}/p", evil_srv.url())).prefetch().is_err());

    // S16: verify-only watch respects wait interval instead of busy-loop flooding
    let mut flood_srv = Server::new();
    flood_srv
        .mock("GET", "/p")
        .with_body(json!({"tag":"payRequest","callback":format!("{}/cb", flood_srv.url()),"minSendable":1_000,"maxSendable":100_000_000,"metadata":META}).to_string())
        .create();
    let vurl = format!("{}/verify", flood_srv.url());
    flood_srv
        .mock("GET", "/cb")
        .match_query(Matcher::Any)
        .with_body(json!({"pr": invoice(5_200_000, META), "verify": vurl}).to_string())
        .create();
    let hits = Arc::new(AtomicUsize::new(0));
    let hits2 = hits.clone();
    flood_srv
        .mock("GET", "/verify")
        .with_body_from_request(move |_| {
            hits2.fetch_add(1, Ordering::SeqCst);
            br#"{"status":"OK","settled":false}"#.to_vec()
        })
        .create();
    let ch2 = LnurlClient::for_url(format!("{}/p", flood_srv.url())).charge(Satang(17_680), RATE, now(), None).unwrap();
    let watch = PaymentWatch::start(&ch2);
    let started = Instant::now();
    while started.elapsed() < Duration::from_millis(250) {
        assert_eq!(watch.check(Duration::from_millis(200)).unwrap(), Verified::Pending);
    }
    assert!(hits.load(Ordering::SeqCst) <= 3, "expected <= 3 verify hits in 250ms, got {}", hits.load(Ordering::SeqCst));
}

#[test]
fn s24_a_forged_verify_preimage_is_an_error_not_pending() {
    let mut server = Server::new();
    server
        .mock("GET", "/p")
        .with_body(json!({"tag": "payRequest", "callback": format!("{}/cb", server.url()), "minSendable": 1_000, "maxSendable": 100_000_000, "metadata": META}).to_string())
        .create();
    let verify_url = format!("{}/verify", server.url());
    server
        .mock("GET", "/cb")
        .match_query(Matcher::Any)
        .with_body_from_request(move |req| {
            let msat: u64 = query_param(req.path_and_query(), "amount").unwrap().parse().unwrap();
            json!({"pr": invoice(msat, META), "verify": verify_url}).to_string().into_bytes()
        })
        .create();
    server.mock("GET", "/verify").with_body(json!({"status": "OK", "settled": true, "preimage": "00".repeat(32)}).to_string()).create();

    let charge = LnurlClient::for_url(format!("{}/p", server.url())).charge(Satang(17_680), RATE, now(), None).unwrap();
    let watch = PaymentWatch::start(&charge);
    assert!(matches!(watch.check(Duration::ZERO), Err(NetError::Invoice(InvoiceProblem::PreimageMismatch))));
}
