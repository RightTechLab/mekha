//! LNURL-pay against a local mock server: the request sequence, the checks on what comes back,
//! and the deadline on a server that never answers.

use std::net::TcpListener;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use bitcoin::hashes::{Hash, sha256};
use bitcoin::secp256k1::{Secp256k1, SecretKey};
use lightning_invoice::{Currency, InvoiceBuilder, PaymentSecret};
use mekha_core::lightning::{InvoiceProblem, Verified};
use mekha_core::money::Satang;
use mekha_core::net::{LnurlClient, NetError, RateFeed, RateSource};
use mockito::{Matcher, Server};
use serde_json::json;

const META: &str = r#"[["text/plain","Pay to mekha@example.com"]]"#;
const RATE: f64 = 3_400_000.0;
const PREIMAGE: [u8; 32] = [7; 32];

fn now() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64
}

fn invoice(msat: u64) -> String {
    let key = SecretKey::from_slice(&[0x42; 32]).unwrap();
    InvoiceBuilder::new(Currency::Bitcoin)
        .description_hash(sha256::Hash::hash(META.as_bytes()))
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

fn pay_request(server: &Server) -> serde_json::Value {
    json!({"tag": "payRequest", "callback": format!("{}/cb", server.url()), "minSendable": 1_000, "maxSendable": 100_000_000, "metadata": META})
}

#[test]
fn charges_then_verifies_with_one_params_request() {
    let mut server = Server::new();
    let well_known = server.mock("GET", "/.well-known/lnurlp/mekha").with_body(pay_request(&server).to_string()).expect(1).create();
    // ฿388.50 at 3,400,000 THB/BTC is 11,426 sats.
    let pr = invoice(11_426_000);
    let cb = server
        .mock("GET", "/cb")
        .match_query(Matcher::UrlEncoded("amount".into(), "11426000".into()))
        .with_body(json!({"pr": pr, "verify": format!("{}/verify/1", server.url()), "routes": []}).to_string())
        .expect(2)
        .create();
    let client = LnurlClient::for_url(format!("{}/.well-known/lnurlp/mekha", server.url()));
    let charge = client.charge(Satang(38_850), RATE, now(), None).unwrap();
    client.charge(Satang(38_850), RATE, now(), None).unwrap();
    well_known.assert();
    cb.assert();
    assert_eq!((charge.amount_sat, charge.invoice.amount_msat), (11_426, 11_426_000));

    let verify_url = charge.verify_url.clone().unwrap();
    let pending = server.mock("GET", "/verify/1").with_body(json!({"status": "OK", "settled": false, "pr": pr}).to_string()).create();
    assert_eq!(client.verify(&verify_url, &charge.invoice).unwrap(), Verified::Pending);
    pending.remove();
    let hex: String = PREIMAGE.iter().map(|b| format!("{b:02x}")).collect();
    server.mock("GET", "/verify/1").with_body(json!({"status": "OK", "settled": true, "preimage": hex, "pr": pr}).to_string()).create();
    assert_eq!(client.verify(&verify_url, &charge.invoice).unwrap(), Verified::Settled { preimage: Some(hex) });
}

#[test]
fn a_moved_callback_is_refetched_once() {
    let mut server = Server::new();
    let mut moved = pay_request(&server);
    moved["callback"] = json!(format!("{}/old-cb", server.url()));
    let first = server.mock("GET", "/p").with_body(moved.to_string()).expect(1).create();
    let client = LnurlClient::for_url(format!("{}/p", server.url()));
    client.prefetch().unwrap();
    first.assert();
    first.remove();
    // The service moved its callback while the client still held the old one.
    let again = server.mock("GET", "/p").with_body(pay_request(&server).to_string()).expect(1).create();
    let old = server.mock("GET", "/old-cb").match_query(Matcher::Any).with_status(404).expect(1).create();
    let new = server.mock("GET", "/cb").match_query(Matcher::Any).with_body(json!({"pr": invoice(11_426_000)}).to_string()).expect(1).create();
    client.charge(Satang(38_850), RATE, now(), None).unwrap();
    old.assert();
    again.assert();
    new.assert();
}

#[test]
fn refuses_an_invoice_for_another_amount() {
    let mut server = Server::new();
    server.mock("GET", "/p").with_body(pay_request(&server).to_string()).create();
    server.mock("GET", "/cb").match_query(Matcher::Any).with_body(json!({"pr": invoice(99_000_000)}).to_string()).create();
    let err = LnurlClient::for_url(format!("{}/p", server.url())).charge(Satang(38_850), RATE, now(), None).unwrap_err();
    assert_eq!(err, NetError::Invoice(InvoiceProblem::WrongAmount { asked: 11_426_000, got: 99_000_000 }));
}

#[test]
fn passes_on_service_errors_and_limits() {
    let mut server = Server::new();
    server.mock("GET", "/down").with_body(r#"{"status":"ERROR","reason":"wallet offline"}"#).create();
    let err = LnurlClient::for_url(format!("{}/down", server.url())).prefetch().unwrap_err();
    assert_eq!(err, NetError::Refused("wallet offline".into()));

    let mut tight = pay_request(&server);
    tight["maxSendable"] = json!(5_000_000);
    server.mock("GET", "/small").with_body(tight.to_string()).create();
    let err = LnurlClient::for_url(format!("{}/small", server.url())).charge(Satang(38_850), RATE, now(), None).unwrap_err();
    assert_eq!(err, NetError::OutOfRange { asked: 11_426, min: 1, max: 5_000 });

    let mut plain = pay_request(&server);
    plain["callback"] = json!("http://evil.example/cb");
    server.mock("GET", "/plain").with_body(plain.to_string()).create();
    assert!(matches!(LnurlClient::for_url(format!("{}/plain", server.url())).prefetch(), Err(NetError::BadResponse { .. })));
}

#[test]
fn a_server_that_never_answers_times_out() {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("http://{}/hang", listener.local_addr().unwrap());
    std::thread::spawn(move || {
        let _held: Vec<_> = listener.incoming().take(1).collect();
        std::thread::sleep(Duration::from_secs(60));
    });
    let started = Instant::now();
    let err = LnurlClient::for_url(url.clone()).prefetch().unwrap_err();
    assert_eq!(err, NetError::Timeout(url));
    assert!(started.elapsed() < Duration::from_secs(15), "gave up after {:?}", started.elapsed());
}

const COINGECKO_BODY: &str = r#"{"bitcoin":{"thb":1524839}}"#;
const BITKUB_BODY: &str = r#"[{"symbol":"BTC_THB","id":1,"last":"1525028.24","lowest_ask":"1525028.24","highest_bid":"1523670.69","percent_change":"-0.71","base_volume":"95.31","quote_volume":"145412233.14","is_frozen":0,"high_24hr":"1544000","low_24hr":"1510000"}]"#;
const BINANCE_BODY: &str = r#"{"symbol":"BTCTHB","price":"1526896.00000000"}"#;

fn feeds(server: &Server) -> Vec<(RateFeed, String)> {
    RateFeed::ALL.into_iter().zip(["/coingecko", "/bitkub", "/binance"]).map(|(f, path)| (f, format!("{}{path}", server.url()))).collect()
}

#[test]
fn the_rate_is_reused_for_thirty_seconds() {
    let mut server = Server::new();
    let m = server.mock("GET", "/price").with_body(r#"{"bitcoin":{"thb":3400000}}"#).expect(1).create();
    let rates = RateSource::with_feeds([(RateFeed::CoinGecko, format!("{}/price", server.url()))]);
    assert_eq!((rates.btc_thb().unwrap(), rates.btc_thb().unwrap()), (RATE, RATE));
    m.assert();
    server.mock("GET", "/broken").with_body(r#"{"bitcoin":{}}"#).create();
    let broken = RateSource::with_feeds([(RateFeed::CoinGecko, format!("{}/broken", server.url()))]);
    assert!(matches!(broken.btc_thb(), Err(NetError::BadResponse { .. })));
}

#[test]
fn each_feed_reads_its_own_answer() {
    let mut server = Server::new();
    for (feed, path, body, rate) in [
        (RateFeed::CoinGecko, "/coingecko", COINGECKO_BODY, 1_524_839.0),
        (RateFeed::Bitkub, "/bitkub", BITKUB_BODY, 1_525_028.24),
        (RateFeed::BinanceTh, "/binance", BINANCE_BODY, 1_526_896.0),
    ] {
        server.mock("GET", path).with_body(body).create();
        assert_eq!(RateSource::with_feeds([(feed, format!("{}{path}", server.url()))]).btc_thb().unwrap(), rate, "{feed:?}");
    }
}

#[test]
fn the_first_feed_that_answers_wins() {
    let mut server = Server::new();
    let coingecko = server.mock("GET", "/coingecko").with_body(COINGECKO_BODY).expect(1).create();
    let others = [server.mock("GET", "/bitkub").expect(0).create(), server.mock("GET", "/binance").expect(0).create()];
    assert_eq!(RateSource::with_feeds(feeds(&server)).btc_thb().unwrap(), 1_524_839.0);
    coingecko.assert();
    others.iter().for_each(|m| m.assert());
}

#[test]
fn a_failing_feed_falls_through_to_the_next() {
    let mut server = Server::new();
    server.mock("GET", "/bitkub").with_body(BITKUB_BODY).create();
    let binance = server.mock("GET", "/binance").expect(0).create();
    for (why, status, body) in [
        ("HTTP 500", 500, "oops"),
        ("rate limited", 429, r#"{"status":{"error_code":429}}"#),
        ("zero", 200, r#"{"bitcoin":{"thb":0}}"#),
        ("negative", 200, r#"{"bitcoin":{"thb":-1524839}}"#),
        ("not JSON", 200, "<html>busy</html>"),
        ("missing field", 200, r#"{"bitcoin":{"usd":45000}}"#),
        ("not a number", 200, r#"{"bitcoin":{"thb":"NaN"}}"#),
    ] {
        let coingecko = server.mock("GET", "/coingecko").with_status(status).with_body(body).create();
        assert_eq!(RateSource::with_feeds(feeds(&server)).btc_thb().unwrap(), 1_525_028.24, "{why}");
        coingecko.remove();
    }
    binance.assert();
}

#[test]
fn an_unreachable_feed_falls_through_to_the_next() {
    let closed = TcpListener::bind("127.0.0.1:0").unwrap();
    let dead = format!("http://{}/price", closed.local_addr().unwrap());
    drop(closed);
    let mut server = Server::new();
    server.mock("GET", "/binance").with_body(BINANCE_BODY).create();
    let rates = RateSource::with_feeds([(RateFeed::CoinGecko, dead), (RateFeed::BinanceTh, format!("{}/binance", server.url()))]);
    assert_eq!(rates.btc_thb().unwrap(), 1_526_896.0);
}

#[test]
fn a_feed_that_hangs_is_given_up_on_quickly() {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let hung = format!("http://{}/price", listener.local_addr().unwrap());
    std::thread::spawn(move || {
        let _held: Vec<_> = listener.incoming().take(1).collect();
        std::thread::sleep(Duration::from_secs(60));
    });
    let mut server = Server::new();
    server.mock("GET", "/bitkub").with_body(BITKUB_BODY).create();
    let started = Instant::now();
    let rates = RateSource::with_feeds([(RateFeed::CoinGecko, hung), (RateFeed::Bitkub, format!("{}/bitkub", server.url()))]);
    assert_eq!(rates.btc_thb().unwrap(), 1_525_028.24);
    assert!(started.elapsed() < Duration::from_secs(6), "fell back after {:?}", started.elapsed());
}

#[test]
fn when_every_feed_fails_the_error_is_coingeckos() {
    let mut server = Server::new();
    server.mock("GET", "/coingecko").with_status(429).create();
    server.mock("GET", "/bitkub").with_body(r#"{"error":11}"#).create();
    server.mock("GET", "/binance").with_status(503).create();
    let err = RateSource::with_feeds(feeds(&server)).btc_thb().unwrap_err();
    assert_eq!(err, NetError::Status { url: format!("{}/coingecko", server.url()), status: 429 });
}
