//! Mekha's business rules and its SQLite store. No FFI types: `mekha-ffi` wraps this crate.
//! `money`, `pricing`, `split` and `checkout` are pure; `store` owns every SQL statement.

pub mod checkout;
pub mod date;
pub mod export;
pub mod model;
pub mod lightning;
pub mod money;
pub mod net;
pub mod nostr;
pub mod watch;
pub mod pin;
pub mod pricing;
pub mod promptpay;
pub mod split;
pub mod store;
