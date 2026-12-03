//! Mekha's business rules and its SQLite store. No FFI types: `mekha-ffi` wraps this crate.
//! `money`, `pricing` and `split` are pure; `store` owns every SQL statement.

pub mod model;
pub mod money;
pub mod pricing;
pub mod split;
pub mod store;
