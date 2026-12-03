//! Charges a real Lightning Address through mekha-core and watches for the payment by every
//! route the service offers (LUD-21 verify URL, NIP-57 zap receipts on relays). Pays nothing itself.
//! Usage: cargo run -p mekha-core --example lightning_live -- name@domain [satang] [seconds]

use std::io::Read;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use mekha_core::lightning::Verified;
use mekha_core::money::Satang;
use mekha_core::net::{LightningAddress, LnurlClient, RateSource, ZapSetup};
use mekha_core::nostr::NostrKeys;
use mekha_core::watch::PaymentWatch;

const RELAYS: [&str; 3] = ["wss://relay.damus.io", "wss://nos.lol", "wss://relay.primal.net"];

fn main() {
    let mut args = std::env::args().skip(1);
    let address = LightningAddress::parse(&args.next().expect("name@domain")).unwrap();
    let amount = Satang(args.next().map(|a| a.parse().unwrap()).unwrap_or(1_000));
    let wait = Duration::from_secs(args.next().map(|a| a.parse().unwrap()).unwrap_or(0));
    let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64;

    let mut secret = [0u8; 32];
    std::fs::File::open("/dev/urandom").unwrap().read_exact(&mut secret).unwrap();
    let zap = ZapSetup { keys: NostrKeys::from_secret(secret).unwrap(), relays: RELAYS.map(String::from).to_vec() };

    let rate = RateSource::default().btc_thb().unwrap();
    let charge = match LnurlClient::new(&address).charge(amount, rate, now, Some(&zap)) {
        Ok(c) => c,
        Err(e) => return println!("charge failed: {e}"),
    };
    println!("amount    {amount} = {} sats at {rate} THB/BTC", charge.amount_sat);
    println!("invoice   {}", charge.invoice.bolt11);
    println!("verify    {}", charge.verify_url.as_deref().unwrap_or("none (no LUD-21)"));
    match &charge.zap {
        Some(z) => println!("zap       receipts signed by {} on {} relays, addressed to {}", z.service_pubkey, z.request.relays.len(), z.request.recipient),
        None => println!("zap       none (service takes no zaps)"),
    }
    let watch = PaymentWatch::start(&charge);
    println!("automatic {}", watch.is_automatic());
    let deadline = Instant::now() + wait;
    loop {
        match watch.check(Duration::from_secs(3)) {
            Ok(Verified::Settled { preimage }) => return println!("PAID      preimage {preimage:?}"),
            Ok(Verified::Pending) => {}
            Err(e) => println!("check     {e}"),
        }
        if Instant::now() >= deadline {
            return println!("pending   after {}s", wait.as_secs());
        }
        if charge.zap.is_none() {
            std::thread::sleep(Duration::from_secs(3));
        }
    }
}
