//! Mekha's business rules and its SQLite store. No FFI types: `mekha-ffi` wraps this crate.
//! `money`, `pricing`, `split` and `checkout` are pure; `store` owns every SQL statement.

pub mod checkout;
pub mod model;
pub mod money;
pub mod pricing;
pub mod split;
pub mod store;
