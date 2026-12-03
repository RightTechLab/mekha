//! Asks a real Lightning Address for an invoice and checks it, without paying anything.
//! Usage: cargo run -p mekha-core --example lnurl_live -- name@domain [satang]

use std::time::{SystemTime, UNIX_EPOCH};

use mekha_core::money::Satang;
use mekha_core::net::{LightningAddress, LnurlClient, RateSource};

fn main() {
    let mut args = std::env::args().skip(1);
    let address = LightningAddress::parse(&args.next().expect("name@domain")).unwrap();
    let amount = Satang(args.next().map(|a| a.parse().unwrap()).unwrap_or(1_000));
    let now = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64;

    let rate = RateSource::default().btc_thb().unwrap();
    println!("rate      {rate} THB/BTC");
    let client = LnurlClient::new(&address);
    match client.charge(amount, rate, now) {
        Ok(c) => {
            println!("amount    {amount} = {} sats", c.amount_sat);
            println!("invoice   {}", c.invoice.bolt11);
            println!("hash      {}", c.invoice.payment_hash);
            println!("expires   in {} s", c.invoice.expires_at - now);
            match &c.verify_url {
                None => println!("verify    none (no LUD-21): payment must be confirmed by hand"),
                Some(url) => {
                    println!("verify    {url}");
                    println!("status    {:?}", client.verify(url, &c.invoice));
                }
            }
        }
        Err(e) => println!("charge failed: {e}"),
    }
}
