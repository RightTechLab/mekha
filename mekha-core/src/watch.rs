//! Watching a Lightning charge until it is paid, by every route the service offers: its LUD-21
//! verify URL, and Nostr relays for a NIP-57 zap receipt. Whichever reports first wins. A charge
//! with neither route can only be confirmed by hand, and `is_automatic` says so.

use std::io::ErrorKind;
use std::net::{TcpStream, ToSocketAddrs};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::{self, Receiver, Sender};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use serde_json::{Value, json};
use tungstenite::stream::MaybeTlsStream;
use tungstenite::{Message, WebSocket};

use crate::lightning::{IssuedInvoice, Verified, read_verify};
use crate::net::{Http, LightningCharge, NetError, ZapCharge, is_loopback_url, refused, require_https};
use crate::nostr::check_receipt;

const CONNECT_TIMEOUT: Duration = Duration::from_secs(5);
const HANDSHAKE_TIMEOUT: Duration = Duration::from_secs(10);
/// How often a relay thread wakes up to see whether the watch was dropped.
const POLL: Duration = Duration::from_millis(500);
const RECONNECT_AFTER: Duration = Duration::from_secs(3);

pub struct PaymentWatch {
    invoice: IssuedInvoice,
    verify_url: Option<String>,
    http: Http,
    relays: Option<Receiver<Verified>>,
    stop: Arc<AtomicBool>,
    settled: Mutex<Option<Verified>>,
    last_verify: Mutex<Option<Instant>>,
}

impl PaymentWatch {
    /// Starts listening on the charge's relays at once, so a receipt published before the first
    /// `check` is not missed.
    pub fn start(charge: &LightningCharge) -> PaymentWatch {
        let stop = Arc::new(AtomicBool::new(false));
        let relays = charge.zap.as_ref().filter(|z| !z.request.relays.is_empty()).map(|zap| {
            let (tx, rx) = mpsc::channel();
            for relay in &zap.request.relays {
                let (relay, zap, invoice, tx, stop) = (relay.clone(), zap.clone(), charge.invoice.clone(), tx.clone(), stop.clone());
                std::thread::spawn(move || listen(&relay, &zap, &invoice, &tx, &stop));
            }
            rx
        });
        PaymentWatch {
            invoice: charge.invoice.clone(),
            verify_url: charge.verify_url.clone(),
            http: Http::new(),
            relays,
            stop,
            settled: Mutex::new(None),
            last_verify: Mutex::new(None),
        }
    }

    /// False when nothing can report the payment and the cashier must confirm it by hand.
    pub fn is_automatic(&self) -> bool {
        self.verify_url.is_some() || self.relays.is_some()
    }

    /// Waits up to `wait` for a zap receipt, then asks the verify URL once. Returns at once when
    /// the charge has no relays. Once settled, every later call answers settled.
    pub fn check(&self, wait: Duration) -> Result<Verified, NetError> {
        if let Some(done) = self.settled.lock().unwrap().clone() {
            return Ok(done);
        }
        if let Some(rx) = &self.relays
            && let Ok(v) = rx.recv_timeout(wait) {
                return Ok(self.settle(v));
            }
        if let Some(url) = &self.verify_url {
            if self.relays.is_none() && !wait.is_zero() {
                let sleep_for = self.last_verify.lock().unwrap().and_then(|at| wait.checked_sub(at.elapsed()));
                if let Some(d) = sleep_for {
                    std::thread::sleep(d);
                    if self.stop.load(Ordering::Relaxed) {
                        return Ok(self.settled.lock().unwrap().clone().unwrap_or(Verified::Pending));
                    }
                }
            }
            *self.last_verify.lock().unwrap() = Some(Instant::now());
            let asked = require_https(url).and_then(|_| self.http.get_json(url)).and_then(|body| {
                refused(&body)?;
                Ok(read_verify(&body, &self.invoice)?)
            });
            match asked {
                Ok(Verified::Settled { preimage }) => return Ok(self.settle(Verified::Settled { preimage })),
                Ok(Verified::Pending) => {}
                Err(e) if self.relays.is_none() => return Err(e),
                Err(_) => {}
            }
        }
        Ok(Verified::Pending)
    }

    fn settle(&self, v: Verified) -> Verified {
        *self.settled.lock().unwrap() = Some(v.clone());
        self.stop.store(true, Ordering::Relaxed);
        v
    }
}

impl Drop for PaymentWatch {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
    }
}

/// One relay: subscribe to zap receipts addressed to the shop, pass on the first valid one for
/// this invoice, reconnect when the connection drops, and end when the watch stops.
fn listen(relay: &str, zap: &ZapCharge, invoice: &IssuedInvoice, found: &Sender<Verified>, stop: &AtomicBool) {
    let filter = json!({"kinds": [9735], "#p": [zap.request.recipient], "since": zap.request.created_at - 60});
    let req = json!(["REQ", "mekha", filter]).to_string();
    while !stop.load(Ordering::Relaxed) {
        if let Ok(mut ws) = connect(relay)
            && ws.send(Message::text(req.clone())).is_ok() {
                loop {
                    if stop.load(Ordering::Relaxed) {
                        let _ = ws.close(None);
                        return;
                    }
                    match ws.read() {
                        Ok(Message::Text(text)) => {
                            let Ok(msg) = serde_json::from_str::<Value>(&text) else { continue };
                            if msg[0] == "EVENT"
                                && let Ok(v) = check_receipt(&msg[2], &zap.service_pubkey, invoice, &zap.request) {
                                    let _ = found.send(v);
                                    return;
                                }
                        }
                        Ok(_) => {}
                        Err(tungstenite::Error::Io(e)) if matches!(e.kind(), ErrorKind::WouldBlock | ErrorKind::TimedOut) => {}
                        Err(_) => break,
                    }
                }
            }
        let mut slept = Duration::ZERO;
        while slept < RECONNECT_AFTER && !stop.load(Ordering::Relaxed) {
            std::thread::sleep(POLL);
            slept += POLL;
        }
    }
}

fn connect(relay: &str) -> Result<WebSocket<MaybeTlsStream<TcpStream>>, String> {
    let local = is_loopback_url(relay, "ws");
    if !relay.starts_with("wss://") && !local {
        return Err(format!("{relay}: relays must use wss://"));
    }
    let uri: tungstenite::http::Uri = relay.parse().map_err(|e| format!("{relay}: {e}"))?;
    let host = uri.host().ok_or("no host")?;
    let port = uri.port_u16().unwrap_or(if local { 80 } else { 443 });
    let addr = (host, port).to_socket_addrs().map_err(|e| e.to_string())?.next().ok_or("no address")?;
    let tcp = TcpStream::connect_timeout(&addr, CONNECT_TIMEOUT).map_err(|e| e.to_string())?;
    tcp.set_read_timeout(Some(HANDSHAKE_TIMEOUT)).map_err(|e| e.to_string())?;
    let (ws, _) = tungstenite::client_tls_with_config(relay, tcp, None, None).map_err(|e| e.to_string())?;
    let sock = match ws.get_ref() {
        MaybeTlsStream::Plain(s) => s,
        MaybeTlsStream::Rustls(s) => &s.sock,
        _ => return Err("unexpected stream".into()),
    };
    sock.set_read_timeout(Some(POLL)).map_err(|e| e.to_string())?;
    Ok(ws)
}

#[cfg(test)]
mod tests {
    use super::connect;

    #[test]
    fn s26_relays_need_wss_unless_the_host_is_this_machine() {
        for evil in ["ws://localhost.evil.example/", "ws://127.0.0.1.evil.example/", "ws://evil.example/"] {
            assert!(connect(evil).unwrap_err().contains("wss://"), "{evil}");
        }
    }
}
