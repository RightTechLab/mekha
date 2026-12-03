//! Payloads must equal what the Expo app's `promptpay-qr` 0.5.0 produced (tools/golden/promptpay.mjs),
//! so a bank app scans the new QR codes exactly as it scanned the old ones.

use mekha_core::money::Satang;
use mekha_core::promptpay::{PromptPayId, payload};
use serde::Deserialize;

#[derive(Deserialize)]
struct Case {
    target: String,
    satang: Option<i64>,
    payload: String,
}

#[test]
fn payloads_match_the_old_library() {
    let cases: Vec<Case> = serde_json::from_str(include_str!("golden/promptpay.json")).unwrap();
    let (mut compared, mut refused) = (0, 0);
    for c in &cases {
        match PromptPayId::parse(&c.target) {
            Ok(id) => {
                assert_eq!(payload(&id, c.satang.map(Satang)), c.payload, "{} {:?}", c.target, c.satang);
                compared += 1;
            }
            Err(_) => refused += 1,
        }
    }
    println!("promptpay golden: {compared} payloads equal, {refused} refused as invalid IDs");
    assert_eq!(refused, 18, "only the 18-digit ID is refused");
}
