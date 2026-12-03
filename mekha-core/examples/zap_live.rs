//! Prototype: confirm a Lightning payment through Nostr zap receipts (NIP-57) instead of a LUD-21
//! verify URL. Signs a zap request with a throwaway key, asks the Lightning Address for an invoice
//! bound to it, then listens on relays for the receipt the service publishes once the invoice is paid.
//! Usage: cargo run -p mekha-core --example zap_live -- name@domain <recipient pubkey hex> [satang] [seconds]

use std::io::Read;
use std::sync::mpsc;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use bitcoin::hashes::{Hash, sha256};
use bitcoin::secp256k1::{Keypair, Message, Secp256k1, XOnlyPublicKey, schnorr};
use lightning_invoice::{Bolt11Invoice, Bolt11InvoiceDescriptionRef};
use mekha_core::lightning::sats_for;
use mekha_core::money::Satang;
use mekha_core::net::{LightningAddress, RateSource};
use serde_json::{Value, json};

const RELAYS: [&str; 3] = ["wss://relay.damus.io", "wss://nos.lol", "wss://relay.primal.net"];

fn hex(b: &[u8]) -> String {
    b.iter().map(|x| format!("{x:02x}")).collect()
}

fn unhex(s: &str) -> Vec<u8> {
    (0..s.len()).step_by(2).map(|i| u8::from_str_radix(&s[i..i + 2], 16).unwrap()).collect()
}

fn pct(s: &str) -> String {
    s.bytes()
        .map(|b| if b.is_ascii_alphanumeric() || b"-_.~".contains(&b) { (b as char).to_string() } else { format!("%{b:02X}") })
        .collect()
}

/// NIP-01 event id: sha256 of `[0, pubkey, created_at, kind, tags, content]`.
fn event_id(pubkey: &str, created_at: i64, kind: u32, tags: &Value, content: &str) -> [u8; 32] {
    let ser = serde_json::to_string(&json!([0, pubkey, created_at, kind, tags, content])).unwrap();
    sha256::Hash::hash(ser.as_bytes()).to_byte_array()
}

fn get(url: &str) -> Value {
    ureq::get(url).timeout(Duration::from_secs(10)).call().unwrap().into_json().unwrap()
}

fn main() {
    let mut args = std::env::args().skip(1);
    let address = LightningAddress::parse(&args.next().expect("name@domain")).unwrap();
    let recipient = args.next().expect("recipient pubkey hex");
    let amount = Satang(args.next().map(|a| a.parse().unwrap()).unwrap_or(1_000));
    let wait = Duration::from_secs(args.next().map(|a| a.parse().unwrap()).unwrap_or(60));
    let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64;

    let params = get(&address.lnurlp_url());
    let server_key = params["nostrPubkey"].as_str().expect("this address does not support zaps (no nostrPubkey)").to_string();
    println!("allowsNostr {}  nostrPubkey {server_key}", params["allowsNostr"]);

    let rate = RateSource::default().btc_thb().unwrap();
    let msat = sats_for(amount, rate) as u64 * 1_000;

    let secp = Secp256k1::new();
    let mut seed = [0u8; 32];
    std::fs::File::open("/dev/urandom").unwrap().read_exact(&mut seed).unwrap();
    let keys = Keypair::from_seckey_slice(&secp, &seed).unwrap();
    let pos_pubkey = hex(&keys.x_only_public_key().0.serialize());
    let mut relays = vec![json!("relays")];
    relays.extend(RELAYS.iter().map(|r| json!(r)));
    let tags = json!([relays, ["amount", msat.to_string()], ["p", recipient]]);
    let content = "Mekha POS";
    let id = event_id(&pos_pubkey, now, 9734, &tags, content);
    let sig = secp.sign_schnorr_no_aux_rand(&Message::from_digest(id), &keys);
    let zap_request = json!({"id": hex(&id), "pubkey": pos_pubkey, "created_at": now, "kind": 9734, "tags": tags, "content": content, "sig": hex(sig.as_ref())});
    let zap_json = serde_json::to_string(&zap_request).unwrap();

    let callback = params["callback"].as_str().unwrap();
    let sep = if callback.contains('?') { '&' } else { '?' };
    let answer = get(&format!("{callback}{sep}amount={msat}&nostr={}", pct(&zap_json)));
    let pr = answer["pr"].as_str().unwrap_or_else(|| panic!("no invoice: {answer}")).to_string();
    let invoice: Bolt11Invoice = pr.parse().unwrap();
    let bound = matches!(invoice.description(), Bolt11InvoiceDescriptionRef::Hash(h) if h.0 == sha256::Hash::hash(zap_json.as_bytes()));
    println!("amount      {amount} = {} sats", msat / 1_000);
    println!("invoice     {pr}");
    println!("bound       description hash = sha256(zap request): {bound}");

    let (tx, rx) = mpsc::channel::<(String, Value)>();
    for relay in RELAYS {
        let tx = tx.clone();
        let filter = json!({"kinds": [9735], "#p": [recipient], "since": now - 5});
        std::thread::spawn(move || {
            let (mut ws, _) = match tungstenite::connect(relay) {
                Ok(c) => c,
                Err(e) => return println!("relay       {relay}: cannot connect ({e})"),
            };
            ws.send(tungstenite::Message::text(json!(["REQ", "mekha", filter]).to_string())).unwrap();
            while let Ok(msg) = ws.read() {
                if let Ok(v) = serde_json::from_str::<Value>(msg.to_text().unwrap_or("")) {
                    match v[0].as_str() {
                        Some("EOSE") => println!("relay       {relay}: subscribed"),
                        Some("EVENT") => tx.send((relay.to_string(), v[2].clone())).unwrap(),
                        _ => {}
                    }
                }
            }
        });
    }

    println!("waiting     {}s for a zap receipt; pay the invoice above to see it", wait.as_secs());
    let deadline = Instant::now() + wait;
    while let Some(left) = deadline.checked_duration_since(Instant::now()) {
        let Ok((relay, e)) = rx.recv_timeout(left) else { break };
        let tag = |name: &str| e["tags"].as_array().unwrap().iter().find(|t| t[0] == name).and_then(|t| t[1].as_str()).map(str::to_string);
        if tag("bolt11").as_deref().map(str::to_lowercase) != Some(pr.to_lowercase()) {
            continue;
        }
        let pk = e["pubkey"].as_str().unwrap();
        let id = event_id(pk, e["created_at"].as_i64().unwrap(), 9735, &e["tags"], e["content"].as_str().unwrap());
        let signed = hex(&id) == e["id"].as_str().unwrap()
            && secp
                .verify_schnorr(
                    &schnorr::Signature::from_slice(&unhex(e["sig"].as_str().unwrap())).unwrap(),
                    &Message::from_digest(id),
                    &XOnlyPublicKey::from_slice(&unhex(pk)).unwrap(),
                )
                .is_ok();
        println!("RECEIPT     from {relay}: signer is the service {}, signature valid {signed}, description is ours {}, preimage {:?}",
            pk == server_key, tag("description").as_deref() == Some(zap_json.as_str()), tag("preimage"));
        return;
    }
    println!("no receipt  within {}s", wait.as_secs());
}
