//! What the POS checks about a Lightning invoice before showing it, and about a "paid" answer
//! before believing it. The Expo app checked neither (W11 in docs/checkout-states.md): it showed
//! whatever invoice the LNURL server returned and trusted `settled: true` from the same server.

use std::str::FromStr;

use bitcoin::hashes::{Hash, sha256};
use lightning_invoice::{Bolt11Invoice, Bolt11InvoiceDescriptionRef, Currency};

use crate::money::Satang;

/// An invoice that passed `check_invoice`: signed, on mainnet, for the amount asked, not expired.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct IssuedInvoice {
    pub bolt11: String,
    pub amount_msat: u64,
    /// Hex.
    pub payment_hash: String,
    /// Unix seconds.
    pub expires_at: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, thiserror::Error)]
pub enum InvoiceProblem {
    #[error("not a valid signed BOLT11 invoice: {0}")]
    Unreadable(String),
    #[error("the invoice is for {0:?}, not Bitcoin mainnet")]
    WrongNetwork(String),
    #[error("the invoice has no amount")]
    NoAmount,
    #[error("the invoice asks for {got} msat, but {asked} msat was requested")]
    WrongAmount { asked: u64, got: u64 },
    #[error("the invoice's description hash is not the hash of the LNURL metadata")]
    WrongDescription,
    #[error("the invoice had already expired when it arrived")]
    Expired,
    #[error("the server said paid, but its preimage does not match the invoice")]
    PreimageMismatch,
    #[error("the server answered about a different invoice")]
    ForeignInvoice,
}

/// Whole satoshis for a baht amount at `btc_rate_thb` baht per bitcoin, rounded to nearest.
pub fn sats_for(amount: Satang, btc_rate_thb: f64) -> i64 {
    (amount.0 as f64 * 1_000_000.0 / btc_rate_thb).round() as i64
}

/// Checks the invoice an LNURL server returned for `asked_msat`. `metadata` is the LNURL
/// `metadata` string: when the invoice commits to a description hash, it must be its SHA-256.
pub fn check_invoice(bolt11: &str, asked_msat: u64, metadata: &str, now: i64) -> Result<IssuedInvoice, InvoiceProblem> {
    check_invoice_inner(bolt11, asked_msat, metadata, false, now)
}

/// Like `check_invoice`, and also requires a `description_hash` matching `committed` (needed for NIP-57 zaps).
pub fn check_zap_invoice(bolt11: &str, asked_msat: u64, committed: &str, now: i64) -> Result<IssuedInvoice, InvoiceProblem> {
    check_invoice_inner(bolt11, asked_msat, committed, true, now)
}

fn check_invoice_inner(bolt11: &str, asked_msat: u64, expected: &str, require_hash: bool, now: i64) -> Result<IssuedInvoice, InvoiceProblem> {
    let invoice = Bolt11Invoice::from_str(bolt11.trim()).map_err(|e| InvoiceProblem::Unreadable(e.to_string()))?;
    if invoice.currency() != Currency::Bitcoin {
        return Err(InvoiceProblem::WrongNetwork(format!("{:?}", invoice.currency())));
    }
    let got = invoice.amount_milli_satoshis().ok_or(InvoiceProblem::NoAmount)?;
    if got != asked_msat {
        return Err(InvoiceProblem::WrongAmount { asked: asked_msat, got });
    }
    match invoice.description() {
        Bolt11InvoiceDescriptionRef::Hash(h) if h.0 == sha256::Hash::hash(expected.as_bytes()) => {}
        Bolt11InvoiceDescriptionRef::Hash(_) => return Err(InvoiceProblem::WrongDescription),
        Bolt11InvoiceDescriptionRef::Direct(_) if require_hash => return Err(InvoiceProblem::WrongDescription),
        Bolt11InvoiceDescriptionRef::Direct(_) => {}
    }
    let expires_at = invoice
        .expires_at()
        .map(|d| d.as_secs() as i64)
        .unwrap_or(i64::MAX);
    if expires_at <= now {
        return Err(InvoiceProblem::Expired);
    }
    Ok(IssuedInvoice {
        bolt11: bolt11.trim().to_string(),
        amount_msat: got,
        payment_hash: invoice.payment_hash().to_string(),
        expires_at,
    })
}

/// What a LUD-21 verify URL says about an invoice.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Verified {
    Pending,
    /// Paid. The preimage is proof of payment when the server sent one; it was checked against
    /// the invoice's payment hash.
    Settled { preimage: Option<String> },
}

/// Reads a verify response: `{"status":"OK","settled":true,"preimage":"..","pr":".."}`. A preimage
/// that does not hash to the payment hash, or an answer about another invoice, is an error rather
/// than a payment.
pub fn read_verify(body: &serde_json::Value, invoice: &IssuedInvoice) -> Result<Verified, InvoiceProblem> {
    if let Some(pr) = body.get("pr").and_then(|v| v.as_str())
        && !pr.trim().eq_ignore_ascii_case(&invoice.bolt11) {
            return Err(InvoiceProblem::ForeignInvoice);
        }
    let settled = body.get("settled").and_then(|v| v.as_bool()).unwrap_or(false)
        || body.get("paid").and_then(|v| v.as_bool()).unwrap_or(false);
    if !settled {
        return Ok(Verified::Pending);
    }
    let preimage = body.get("preimage").and_then(|v| v.as_str()).filter(|p| !p.is_empty());
    if let Some(p) = preimage {
        let bytes = hex_bytes(p).ok_or(InvoiceProblem::PreimageMismatch)?;
        if sha256::Hash::hash(&bytes).to_string() != invoice.payment_hash {
            return Err(InvoiceProblem::PreimageMismatch);
        }
    }
    Ok(Verified::Settled { preimage: preimage.map(str::to_string) })
}

fn hex_bytes(s: &str) -> Option<Vec<u8>> {
    if !s.len().is_multiple_of(2) {
        return None;
    }
    (0..s.len()).step_by(2).map(|i| u8::from_str_radix(s.get(i..i + 2)?, 16).ok()).collect()
}

#[cfg(test)]
pub(crate) mod fixtures {
    use std::time::Duration;

    use bitcoin::hashes::{Hash, sha256};
    use bitcoin::secp256k1::{Secp256k1, SecretKey};
    use lightning_invoice::{Currency, InvoiceBuilder, PaymentSecret};

    pub const PREIMAGE: [u8; 32] = [7; 32];

    /// A real signed invoice, as an LNURL server would issue it.
    pub fn invoice(currency: Currency, msat: u64, metadata: &str, issued_at: u64, expiry: u64) -> String {
        let key = SecretKey::from_slice(&[0x42; 32]).unwrap();
        InvoiceBuilder::new(currency)
            .description_hash(sha256::Hash::hash(metadata.as_bytes()))
            .payment_hash(sha256::Hash::hash(&PREIMAGE))
            .payment_secret(PaymentSecret([9; 32]))
            .amount_milli_satoshis(msat)
            .duration_since_epoch(Duration::from_secs(issued_at))
            .expiry_time(Duration::from_secs(expiry))
            .min_final_cltv_expiry_delta(144)
            .build_signed(|hash| Secp256k1::new().sign_ecdsa_recoverable(hash, &key))
            .unwrap()
            .to_string()
    }
}

#[cfg(test)]
mod tests {
    use super::fixtures::{PREIMAGE, invoice};
    use super::*;
    use serde_json::json;

    const META: &str = r#"[["text/plain","Pay to mekha"]]"#;
    const NOW: i64 = 1_800_000_000;

    fn good() -> String {
        invoice(Currency::Bitcoin, 2_857_000, META, NOW as u64 - 5, 600)
    }

    #[test]
    fn accepts_the_invoice_it_asked_for() {
        let i = check_invoice(&good(), 2_857_000, META, NOW).unwrap();
        assert_eq!((i.amount_msat, i.expires_at), (2_857_000, NOW - 5 + 600));
    }

    #[test]
    fn refuses_invoices_that_do_not_match_the_request() {
        assert_eq!(check_invoice(&good(), 2_857_001, META, NOW), Err(InvoiceProblem::WrongAmount { asked: 2_857_001, got: 2_857_000 }));
        assert_eq!(check_invoice(&good(), 2_857_000, "other", NOW), Err(InvoiceProblem::WrongDescription));
        assert_eq!(check_invoice(&good(), 2_857_000, META, NOW + 600), Err(InvoiceProblem::Expired));
        let testnet = invoice(Currency::BitcoinTestnet, 2_857_000, META, NOW as u64, 600);
        assert!(matches!(check_invoice(&testnet, 2_857_000, META, NOW), Err(InvoiceProblem::WrongNetwork(_))));
        let mut tampered = good();
        tampered.replace_range(20..21, if &tampered[20..21] == "q" { "p" } else { "q" });
        assert!(matches!(check_invoice(&tampered, 2_857_000, META, NOW), Err(InvoiceProblem::Unreadable(_))));
    }

    #[test]
    fn a_settled_answer_needs_the_right_preimage() {
        let i = check_invoice(&good(), 2_857_000, META, NOW).unwrap();
        let right: String = PREIMAGE.iter().map(|b| format!("{b:02x}")).collect();
        let wrong = "08".repeat(32);
        assert_eq!(read_verify(&json!({"status": "OK", "settled": false}), &i), Ok(Verified::Pending));
        assert_eq!(
            read_verify(&json!({"status": "OK", "settled": true, "preimage": right, "pr": i.bolt11}), &i),
            Ok(Verified::Settled { preimage: Some(right.clone()) })
        );
        assert_eq!(read_verify(&json!({"settled": true, "preimage": wrong}), &i), Err(InvoiceProblem::PreimageMismatch));
        assert_eq!(read_verify(&json!({"settled": true, "pr": "lnbc1other"}), &i), Err(InvoiceProblem::ForeignInvoice));
        assert_eq!(read_verify(&json!({"paid": true}), &i), Ok(Verified::Settled { preimage: None }));
    }

    #[test]
    fn sats_at_a_rate() {
        assert_eq!(sats_for(Satang(9_712), 3_400_000.0), 2_856);
        assert_eq!(sats_for(Satang(38_850), 3_400_000.0), 11_426);
    }
}
