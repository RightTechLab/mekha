//! Asks each live BTC/THB feed for its rate, then shows the fallback with CoinGecko unreachable.
//! `cargo run -p mekha-core --example rates_live`

use mekha_core::net::{RateFeed, RateSource};

fn main() {
    for feed in RateFeed::ALL {
        match RateSource::with_feeds([(feed, feed.url().to_string())]).btc_thb() {
            Ok(rate) => println!("{feed:?}: {rate} THB/BTC"),
            Err(e) => println!("{feed:?}: failed: {e}"),
        }
    }
    let dead = "http://127.0.0.1:9/coingecko".to_string();
    let feeds = [(RateFeed::CoinGecko, dead.clone())]
        .into_iter()
        .chain(RateFeed::ALL[1..].iter().map(|f| (*f, f.url().to_string())));
    match RateSource::with_feeds(feeds).btc_thb() {
        Ok(rate) => println!("CoinGecko at {dead} is down; the fallback gave {rate} THB/BTC"),
        Err(e) => println!("CoinGecko at {dead} is down and so is every fallback: {e}"),
    }
}
