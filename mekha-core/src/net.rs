//! The only code that talks to the network: LNURL-pay (LUD-06, LUD-16, LUD-21) and the BTC/THB
//! rate from CoinGecko, Bitkub or Binance TH. Every request has a deadline, so a server that hangs
//! ends in an error the cashier sees instead of a spinner that never stops (W12). Calls block; the
//! FFI layer runs them off the UI thread.

use std::sync::Mutex;
use std::time::{Duration, Instant};

use serde_json::Value;

use crate::lightning::{InvoiceProblem, IssuedInvoice, Verified, check_invoice, read_verify, sats_for};
use crate::money::Satang;
use crate::nostr::{NostrKeys, ZapRequest, zap_request};

const CONNECT_TIMEOUT: Duration = Duration::from_secs(5);
const REQUEST_TIMEOUT: Duration = Duration::from_secs(10);
/// How long the LNURL pay parameters are reused, as in the Expo app.
const PARAMS_TTL: Duration = Duration::from_secs(60 * 60);
const RATE_TTL: Duration = Duration::from_secs(30);
/// Per feed, so three dead feeds hold the QR screen for about 12 seconds, not 30.
const RATE_TIMEOUT: Duration = Duration::from_secs(4);

#[derive(Clone, Debug, PartialEq, Eq, thiserror::Error)]
pub enum NetError {
    #[error("{0:?} is not a Lightning Address (name@domain)")]
    BadAddress(String),
    #[error("no answer from {0} in time")]
    Timeout(String),
    #[error("cannot reach {url}: {reason}")]
    Unreachable { url: String, reason: String },
    #[error("{url} answered HTTP {status}")]
    Status { url: String, status: u16 },
    #[error("unexpected answer from {url}: {reason}")]
    BadResponse { url: String, reason: String },
    #[error("the Lightning service refused: {0}")]
    Refused(String),
    #[error("{asked} sats is outside what this address accepts ({min}-{max} sats)")]
    OutOfRange { asked: i64, min: i64, max: i64 },
    #[error(transparent)]
    Invoice(#[from] InvoiceProblem),
}

pub type Result<T> = std::result::Result<T, NetError>;

pub(crate) struct Http {
    agent: ureq::Agent,
}

impl Http {
    pub(crate) fn new() -> Http {
        Http::with_timeouts(CONNECT_TIMEOUT, REQUEST_TIMEOUT)
    }

    pub(crate) fn with_timeouts(connect: Duration, total: Duration) -> Http {
        Http { agent: ureq::AgentBuilder::new().timeout_connect(connect).timeout(total).build() }
    }

    pub(crate) fn get_json(&self, url: &str) -> Result<Value> {
        let response = self.agent.get(url).set("Accept", "application/json").call().map_err(|e| match e {
            ureq::Error::Status(status, _) => NetError::Status { url: url.to_string(), status },
            ureq::Error::Transport(t) if t.to_string().contains("timed out") => NetError::Timeout(url.to_string()),
            ureq::Error::Transport(t) => NetError::Unreachable { url: url.to_string(), reason: t.to_string() },
        })?;
        response.into_json().map_err(|e| NetError::BadResponse { url: url.to_string(), reason: e.to_string() })
    }
}

/// `name@domain`, as typed in settings.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct LightningAddress {
    pub name: String,
    pub domain: String,
}

impl LightningAddress {
    pub fn parse(text: &str) -> Result<LightningAddress> {
        let text = text.trim().to_lowercase();
        let bad = || NetError::BadAddress(text.clone());
        let (name, domain) = text.split_once('@').ok_or_else(bad)?;
        let name_ok = !name.is_empty() && name.chars().all(|c| c.is_ascii_alphanumeric() || "-_.+".contains(c));
        let domain_ok = domain.contains('.')
            && domain.split('.').all(|p| !p.is_empty() && p.chars().all(|c| c.is_ascii_alphanumeric() || c == '-'));
        if !name_ok || !domain_ok {
            return Err(bad());
        }
        Ok(LightningAddress { name: name.to_string(), domain: domain.to_string() })
    }

    pub fn lnurlp_url(&self) -> String {
        format!("https://{}/.well-known/lnurlp/{}", self.domain, self.name)
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
struct PayParams {
    callback: String,
    min_msat: u64,
    max_msat: u64,
    metadata: String,
    /// The service's Nostr key when it publishes zap receipts (NIP-57).
    nostr_pubkey: Option<String>,
}

/// What the shop needs to ask for zaps: its Nostr key and the relays receipts should go to.
pub struct ZapSetup {
    pub keys: NostrKeys,
    pub relays: Vec<String>,
}

/// A charge made as a zap: the request the invoice is bound to, and who will sign the receipt.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ZapCharge {
    pub request: ZapRequest,
    pub service_pubkey: String,
}

/// What a Lightning Address accepts. `zaps`: its payments can be seen on Nostr relays.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct AddressCheck {
    pub min_sats: u64,
    pub max_sats: u64,
    pub zaps: bool,
}

/// An invoice ready to show, with what is needed to record and later verify the payment.
#[derive(Clone, Debug, PartialEq)]
pub struct LightningCharge {
    pub invoice: IssuedInvoice,
    /// LUD-21: a URL to ask whether the invoice is paid.
    pub verify_url: Option<String>,
    /// NIP-57: the zap whose receipt will appear on relays once the invoice is paid.
    pub zap: Option<ZapCharge>,
    pub amount_sat: i64,
    pub btc_rate_thb: f64,
}

/// Asks one Lightning Address for invoices. Keeps its pay parameters for an hour, so an invoice
/// costs one request instead of two.
pub struct LnurlClient {
    http: Http,
    url: String,
    params: Mutex<Option<(PayParams, Instant)>>,
}

impl LnurlClient {
    pub fn new(address: &LightningAddress) -> LnurlClient {
        LnurlClient::for_url(address.lnurlp_url())
    }

    /// For a server whose pay endpoint is `url` directly.
    pub fn for_url(url: impl Into<String>) -> LnurlClient {
        LnurlClient { http: Http::new(), url: url.into(), params: Mutex::new(None) }
    }

    /// What the address accepts, fetched fresh: for the settings screen's live check.
    pub fn check(&self) -> Result<AddressCheck> {
        let p = self.params(true)?;
        Ok(AddressCheck { min_sats: p.min_msat.div_ceil(1_000), max_sats: p.max_msat / 1_000, zaps: p.nostr_pubkey.is_some() })
    }

    /// Fetches the pay parameters ahead of the first payment.
    pub fn prefetch(&self) -> Result<()> {
        self.params(true).map(|_| ())
    }

    /// An invoice for `amount` at `btc_rate_thb`, checked before it is returned (`check_invoice`).
    /// With `zap`, and a service that takes zaps, the invoice is requested as a zap so its payment
    /// can also be seen on Nostr relays.
    pub fn charge(&self, amount: Satang, btc_rate_thb: f64, now: i64, zap: Option<&ZapSetup>) -> Result<LightningCharge> {
        let amount_sat = sats_for(amount, btc_rate_thb);
        let msat = amount_sat as u64 * 1_000;
        let fetched_now = self.params.lock().unwrap().as_ref().is_none_or(|(_, at)| at.elapsed() >= PARAMS_TTL);
        let params = self.params(false)?;
        let (invoice, verify_url, zap) = match self.invoice(&params, msat, now, zap) {
            Err(e) if !fetched_now && !matches!(e, NetError::OutOfRange { .. } | NetError::Invoice(_)) => {
                // The kept callback may be stale: fetch the parameters again and retry once.
                let fresh = self.params(true)?;
                self.invoice(&fresh, msat, now, zap)?
            }
            other => other?,
        };
        Ok(LightningCharge { invoice, verify_url, zap, amount_sat, btc_rate_thb })
    }

    /// Asks a LUD-21 verify URL whether `invoice` is paid.
    pub fn verify(&self, verify_url: &str, invoice: &IssuedInvoice) -> Result<Verified> {
        require_https(verify_url)?;
        let body = self.http.get_json(verify_url)?;
        refused(&body)?;
        Ok(read_verify(&body, invoice)?)
    }

    fn params(&self, fresh: bool) -> Result<PayParams> {
        if !fresh
            && let Some((p, at)) = self.params.lock().unwrap().as_ref()
                && at.elapsed() < PARAMS_TTL {
                    return Ok(p.clone());
                }
        let body = self.http.get_json(&self.url)?;
        refused(&body)?;
        let bad = |reason: &str| NetError::BadResponse { url: self.url.clone(), reason: reason.to_string() };
        if body.get("tag").and_then(Value::as_str) != Some("payRequest") {
            return Err(bad("not a payRequest"));
        }
        let p = PayParams {
            callback: body.get("callback").and_then(Value::as_str).ok_or_else(|| bad("no callback"))?.to_string(),
            min_msat: body.get("minSendable").and_then(Value::as_u64).ok_or_else(|| bad("no minSendable"))?,
            max_msat: body.get("maxSendable").and_then(Value::as_u64).ok_or_else(|| bad("no maxSendable"))?,
            metadata: body.get("metadata").and_then(Value::as_str).ok_or_else(|| bad("no metadata"))?.to_string(),
            nostr_pubkey: match (body.get("allowsNostr").and_then(Value::as_bool), body.get("nostrPubkey").and_then(Value::as_str)) {
                (Some(true), Some(k)) if k.len() == 64 && k.chars().all(|c| c.is_ascii_hexdigit()) => Some(k.to_lowercase()),
                _ => None,
            },
        };
        require_https(&p.callback)?;
        *self.params.lock().unwrap() = Some((p.clone(), Instant::now()));
        Ok(p)
    }

    fn invoice(&self, p: &PayParams, msat: u64, now: i64, zap: Option<&ZapSetup>) -> Result<(IssuedInvoice, Option<String>, Option<ZapCharge>)> {
        if msat < p.min_msat || msat > p.max_msat {
            return Err(NetError::OutOfRange {
                asked: (msat / 1_000) as i64,
                min: p.min_msat.div_ceil(1_000) as i64,
                max: (p.max_msat / 1_000) as i64,
            });
        }
        let sep = if p.callback.contains('?') { '&' } else { '?' };
        let zap = match (zap, &p.nostr_pubkey) {
            (Some(setup), Some(service)) => Some(ZapCharge {
                request: zap_request(&setup.keys, msat, &setup.relays, now),
                service_pubkey: service.clone(),
            }),
            _ => None,
        };
        let url = match &zap {
            Some(z) => format!("{}{sep}amount={msat}&nostr={}", p.callback, percent_encode(&z.request.json)),
            None => format!("{}{sep}amount={msat}", p.callback),
        };
        let body = self.http.get_json(&url)?;
        refused(&body)?;
        let pr = body
            .get("pr")
            .and_then(Value::as_str)
            .ok_or_else(|| NetError::BadResponse { url: url.clone(), reason: "no pr".into() })?;
        // A zap invoice commits to the zap request; a plain one to the LNURL metadata. A service that
        // ignored the zap request still gets paid, but no receipt will come, so the zap is dropped.
        let (invoice, zap) = match &zap {
            Some(z) => match crate::lightning::check_zap_invoice(pr, msat, &z.request.json, now) {
                Ok(inv) => (inv, zap),
                Err(InvoiceProblem::WrongDescription) => (check_invoice(pr, msat, &p.metadata, now)?, None),
                Err(e) => return Err(e.into()),
            },
            None => (check_invoice(pr, msat, &p.metadata, now)?, None),
        };
        let verify = body.get("verify").and_then(Value::as_str).map(str::to_string);
        if let Some(v) = &verify {
            require_https(v)?;
        }
        Ok((invoice, verify, zap))
    }
}

/// A public BTC/THB price feed. None needs an API key.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum RateFeed {
    CoinGecko,
    Bitkub,
    BinanceTh,
}

impl RateFeed {
    /// In the order they are tried.
    pub const ALL: [RateFeed; 3] = [RateFeed::CoinGecko, RateFeed::Bitkub, RateFeed::BinanceTh];

    pub fn url(self) -> &'static str {
        match self {
            RateFeed::CoinGecko => "https://api.coingecko.com/api/v3/simple/price?ids=bitcoin&vs_currencies=thb",
            RateFeed::Bitkub => "https://api.bitkub.com/api/v3/market/ticker?sym=btc_thb",
            RateFeed::BinanceTh => "https://api.binance.th/api/v1/ticker/price?symbol=BTCTHB",
        }
    }

    fn read(self, body: &Value) -> Option<f64> {
        let field = match self {
            RateFeed::CoinGecko => body.pointer("/bitcoin/thb"),
            RateFeed::Bitkub => body.pointer("/0/last"),
            RateFeed::BinanceTh => body.get("price"),
        }?;
        field.as_f64().or_else(|| field.as_str()?.parse().ok())
    }
}

/// The BTC/THB rate from the first feed that answers, CoinGecko then Bitkub then Binance TH,
/// reused for 30 seconds. An older rate is never used: when every feed fails, so does this.
pub struct RateSource {
    http: Http,
    feeds: Vec<(RateFeed, String)>,
    last: Mutex<Option<(f64, Instant)>>,
}

impl Default for RateSource {
    fn default() -> RateSource {
        RateSource::with_feeds(RateFeed::ALL.map(|f| (f, f.url().to_string())))
    }
}

impl RateSource {
    pub fn with_feeds(feeds: impl IntoIterator<Item = (RateFeed, String)>) -> RateSource {
        let feeds: Vec<_> = feeds.into_iter().collect();
        assert!(!feeds.is_empty(), "a RateSource needs at least one feed");
        RateSource { http: Http::with_timeouts(RATE_TIMEOUT, RATE_TIMEOUT), feeds, last: Mutex::new(None) }
    }

    /// Baht per bitcoin. When every feed fails, the error is the first feed's.
    pub fn btc_thb(&self) -> Result<f64> {
        if let Some((rate, at)) = *self.last.lock().unwrap()
            && at.elapsed() < RATE_TTL {
                return Ok(rate);
            }
        let mut first_error = None;
        for (feed, url) in &self.feeds {
            match self.fetch(*feed, url) {
                Ok(rate) => {
                    *self.last.lock().unwrap() = Some((rate, Instant::now()));
                    return Ok(rate);
                }
                Err(e) => {
                    first_error.get_or_insert(e);
                }
            }
        }
        Err(first_error.expect("at least one feed"))
    }

    fn fetch(&self, feed: RateFeed, url: &str) -> Result<f64> {
        let body = self.http.get_json(url)?;
        feed.read(&body)
            .filter(|r| r.is_finite() && *r > 0.0)
            .ok_or_else(|| NetError::BadResponse { url: url.to_string(), reason: format!("no BTC/THB rate in {body}") })
    }
}

/// LNURL services answer `{"status":"ERROR","reason":"..."}` with HTTP 200.
pub(crate) fn refused(body: &Value) -> Result<()> {
    if body.get("status").and_then(Value::as_str).is_some_and(|s| s.eq_ignore_ascii_case("ERROR")) {
        let reason = body.get("reason").and_then(Value::as_str).unwrap_or("no reason given");
        return Err(NetError::Refused(reason.to_string()));
    }
    Ok(())
}

fn percent_encode(s: &str) -> String {
    s.bytes()
        .map(|b| if b.is_ascii_alphanumeric() || b"-_.~".contains(&b) { (b as char).to_string() } else { format!("%{b:02X}") })
        .collect()
}

pub(crate) fn is_loopback_url(url: &str, scheme: &str) -> bool {
    let Some(rest) = url.strip_prefix(scheme).and_then(|s| s.strip_prefix("://")) else {
        return false;
    };
    let authority = rest.split(['/', '?', '#']).next().unwrap_or("");
    let host = if let Some(inner) = authority.strip_prefix('[') {
        inner.split(']').next().unwrap_or("")
    } else {
        authority.split(':').next().unwrap_or("")
    };
    matches!(host, "localhost" | "127.0.0.1" | "::1")
}

/// LUD-06 callbacks must be HTTPS. Plain HTTP is allowed only to this machine, for tests.
pub(crate) fn require_https(url: &str) -> Result<()> {
    if url.starts_with("https://") || is_loopback_url(url, "http") {
        Ok(())
    } else {
        Err(NetError::BadResponse { url: url.to_string(), reason: "not https".into() })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_addresses() {
        let a = LightningAddress::parse(" Mekha@GetAlby.com ").unwrap();
        assert_eq!(a.lnurlp_url(), "https://getalby.com/.well-known/lnurlp/mekha");
        for bad in ["mekha", "@getalby.com", "mekha@", "mekha@localhost", "me kha@getalby.com", "a@b..com"] {
            assert!(LightningAddress::parse(bad).is_err(), "{bad}");
        }
    }
}
