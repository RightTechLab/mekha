//! The Nostr pieces of NIP-57 zaps, without I/O: signing the zap request that binds an invoice to
//! this shop, and checking the zap receipt a Lightning service publishes once the invoice is paid.
//! It lets the POS see a payment from services that offer no LUD-21 verify URL.

use bitcoin::hashes::{Hash, sha256};
use bitcoin::secp256k1::{Keypair, Message, Secp256k1, XOnlyPublicKey, schnorr};
use serde_json::{Value, json};

use crate::lightning::{InvoiceProblem, IssuedInvoice, Verified};

/// The shop's Nostr key. It only signs zap requests; it holds no funds.
pub struct NostrKeys {
    keys: Keypair,
}

impl NostrKeys {
    /// From 32 secret bytes (keep them in the platform's secure storage). `None` if the bytes are
    /// not a valid key, which happens for about 1 in 2^128 random values.
    pub fn from_secret(secret: [u8; 32]) -> Option<NostrKeys> {
        Keypair::from_seckey_slice(&Secp256k1::new(), &secret).ok().map(|keys| NostrKeys { keys })
    }

    /// Hex, x-only.
    pub fn public_key(&self) -> String {
        hex(&self.keys.x_only_public_key().0.serialize())
    }

    fn sign(&self, created_at: i64, kind: u32, tags: Value, content: &str) -> Value {
        let pubkey = self.public_key();
        let id = event_id(&pubkey, created_at, kind, &tags, content);
        let sig = Secp256k1::new().sign_schnorr_no_aux_rand(&Message::from_digest(id), &self.keys);
        json!({"id": hex(&id), "pubkey": pubkey, "created_at": created_at, "kind": kind, "tags": tags, "content": content, "sig": hex(sig.as_ref())})
    }
}

/// A zap request (kind 9734) as sent in the LNURL callback's `nostr` parameter. The invoice's
/// description hash must be the SHA-256 of `json`, byte for byte.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ZapRequest {
    pub json: String,
    /// Who the zap is addressed to (the `p` tag): the shop's own key, so receipts can be found by it.
    pub recipient: String,
    pub relays: Vec<String>,
    pub created_at: i64,
}

pub fn zap_request(keys: &NostrKeys, amount_msat: u64, relays: &[String], created_at: i64) -> ZapRequest {
    let recipient = keys.public_key();
    let mut relay_tag = vec![json!("relays")];
    relay_tag.extend(relays.iter().map(|r| json!(r)));
    let tags = json!([relay_tag, ["amount", amount_msat.to_string()], ["p", recipient]]);
    let event = keys.sign(created_at, 9734, tags, "Mekha POS");
    ZapRequest { json: serde_json::to_string(&event).expect("event serializes"), recipient, relays: relays.to_vec(), created_at }
}

#[derive(Clone, Debug, PartialEq, Eq, thiserror::Error)]
pub enum ReceiptProblem {
    #[error("not a zap receipt for this invoice")]
    NotOurs,
    #[error("the receipt is not signed by the Lightning service's Nostr key")]
    WrongSigner,
    #[error("the receipt's signature or id is invalid")]
    BadSignature,
    #[error(transparent)]
    Invoice(#[from] InvoiceProblem),
}

/// Checks a kind 9735 event. `Ok` means the service that issued `invoice` says it was paid; a
/// preimage, when present, has been checked against the payment hash.
pub fn check_receipt(event: &Value, service_pubkey: &str, invoice: &IssuedInvoice, request: &ZapRequest) -> Result<Verified, ReceiptProblem> {
    let tag = |name: &str| {
        event["tags"].as_array()?.iter().find(|t| t[0] == name).and_then(|t| t[1].as_str()).map(str::to_string)
    };
    if event["kind"] != 9735 || !tag("bolt11").is_some_and(|b| b.eq_ignore_ascii_case(&invoice.bolt11)) {
        return Err(ReceiptProblem::NotOurs);
    }
    if tag("description").as_deref() != Some(request.json.as_str()) {
        return Err(ReceiptProblem::NotOurs);
    }
    let pubkey = event["pubkey"].as_str().unwrap_or_default();
    if !pubkey.eq_ignore_ascii_case(service_pubkey) {
        return Err(ReceiptProblem::WrongSigner);
    }
    if !signature_valid(event) {
        return Err(ReceiptProblem::BadSignature);
    }
    let preimage = tag("preimage").filter(|p| !p.is_empty());
    if let Some(p) = &preimage {
        let paid = unhex(p).is_some_and(|b| sha256::Hash::hash(&b).to_string() == invoice.payment_hash);
        if !paid {
            return Err(InvoiceProblem::PreimageMismatch.into());
        }
    }
    Ok(Verified::Settled { preimage })
}

fn signature_valid(event: &Value) -> bool {
    let (Some(pubkey), Some(created_at), Some(kind), Some(content), Some(id), Some(sig)) = (
        event["pubkey"].as_str(),
        event["created_at"].as_i64(),
        event["kind"].as_u64(),
        event["content"].as_str(),
        event["id"].as_str(),
        event["sig"].as_str(),
    ) else {
        return false;
    };
    let digest = event_id(pubkey, created_at, kind as u32, &event["tags"], content);
    if !hex(&digest).eq_ignore_ascii_case(id) {
        return false;
    }
    let (Some(sig), Some(pk)) = (unhex(sig), unhex(pubkey)) else { return false };
    match (schnorr::Signature::from_slice(&sig), XOnlyPublicKey::from_slice(&pk)) {
        (Ok(sig), Ok(pk)) => Secp256k1::verification_only().verify_schnorr(&sig, &Message::from_digest(digest), &pk).is_ok(),
        _ => false,
    }
}

/// NIP-01: the id is the SHA-256 of `[0, pubkey, created_at, kind, tags, content]` as compact JSON.
fn event_id(pubkey: &str, created_at: i64, kind: u32, tags: &Value, content: &str) -> [u8; 32] {
    let ser = serde_json::to_string(&json!([0, pubkey, created_at, kind, tags, content])).expect("serializes");
    sha256::Hash::hash(ser.as_bytes()).to_byte_array()
}

fn hex(b: &[u8]) -> String {
    b.iter().map(|x| format!("{x:02x}")).collect()
}

fn unhex(s: &str) -> Option<Vec<u8>> {
    if !s.len().is_multiple_of(2) {
        return None;
    }
    (0..s.len()).step_by(2).map(|i| u8::from_str_radix(s.get(i..i + 2)?, 16).ok()).collect()
}

/// A Lightning service's side of a zap, for tests: signs the receipt it would publish.
#[doc(hidden)]
pub fn sign_receipt(service: &NostrKeys, request: &ZapRequest, bolt11: &str, preimage: Option<&str>, created_at: i64) -> Value {
    let mut tags = vec![json!(["p", request.recipient]), json!(["bolt11", bolt11]), json!(["description", request.json])];
    if let Some(p) = preimage {
        tags.push(json!(["preimage", p]));
    }
    service.sign(created_at, 9735, Value::Array(tags), "")
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::lightning::{check_invoice, fixtures};
    use lightning_invoice::Currency;

    const NOW: i64 = 1_800_000_000;

    fn setup() -> (NostrKeys, NostrKeys, ZapRequest, IssuedInvoice) {
        let shop = NostrKeys::from_secret([1; 32]).unwrap();
        let service = NostrKeys::from_secret([2; 32]).unwrap();
        let request = zap_request(&shop, 52_000, &["wss://relay.primal.net".into()], NOW);
        let bolt11 = fixtures::invoice(Currency::Bitcoin, 52_000, &request.json, NOW as u64, 600);
        let invoice = check_invoice(&bolt11, 52_000, &request.json, NOW).unwrap();
        (shop, service, request, invoice)
    }

    fn preimage() -> String {
        hex(&fixtures::PREIMAGE)
    }

    #[test]
    fn the_zap_request_is_a_valid_signed_event_addressed_to_the_shop() {
        let (shop, _, request, _) = setup();
        let event: Value = serde_json::from_str(&request.json).unwrap();
        assert!(signature_valid(&event));
        assert_eq!((event["kind"].as_u64(), event["pubkey"].as_str()), (Some(9734), Some(shop.public_key().as_str())));
        assert_eq!(event["tags"][1], json!(["amount", "52000"]));
        assert_eq!(request.recipient, shop.public_key());
    }

    #[test]
    fn a_receipt_from_the_service_settles_the_invoice() {
        let (_, service, request, invoice) = setup();
        let receipt = sign_receipt(&service, &request, &invoice.bolt11, Some(&preimage()), NOW + 30);
        assert_eq!(check_receipt(&receipt, &service.public_key(), &invoice, &request), Ok(Verified::Settled { preimage: Some(preimage()) }));
        let bare = sign_receipt(&service, &request, &invoice.bolt11, None, NOW + 30);
        assert_eq!(check_receipt(&bare, &service.public_key(), &invoice, &request), Ok(Verified::Settled { preimage: None }));
    }

    #[test]
    fn other_receipts_are_refused() {
        let (shop, service, request, invoice) = setup();
        let forged = sign_receipt(&shop, &request, &invoice.bolt11, Some(&preimage()), NOW);
        assert_eq!(check_receipt(&forged, &service.public_key(), &invoice, &request), Err(ReceiptProblem::WrongSigner));
        let other = sign_receipt(&service, &request, "lnbc1other", None, NOW);
        assert_eq!(check_receipt(&other, &service.public_key(), &invoice, &request), Err(ReceiptProblem::NotOurs));
        let wrong_preimage = sign_receipt(&service, &request, &invoice.bolt11, Some(&"00".repeat(32)), NOW);
        assert_eq!(
            check_receipt(&wrong_preimage, &service.public_key(), &invoice, &request),
            Err(ReceiptProblem::Invoice(InvoiceProblem::PreimageMismatch))
        );
        let someone_else = ZapRequest { json: r#"{"kind":9734,"note":"another zap"}"#.into(), ..request.clone() };
        let theirs = sign_receipt(&service, &someone_else, &invoice.bolt11, None, NOW);
        assert_eq!(check_receipt(&theirs, &service.public_key(), &invoice, &request), Err(ReceiptProblem::NotOurs));
        let mut tampered = sign_receipt(&service, &request, &invoice.bolt11, None, NOW);
        tampered["created_at"] = json!(NOW + 1);
        assert_eq!(check_receipt(&tampered, &service.public_key(), &invoice, &request), Err(ReceiptProblem::BadSignature));
    }
}
