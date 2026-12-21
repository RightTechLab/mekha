//! UniFFI surface over `mekha-core`. Amounts cross as satang (`i64`) and rates as basis points (`u32`).

uniffi::setup_scaffolding!();

mod cart;
mod checkout;
mod crash;
mod dashboard;
mod data;
mod history;
mod lightning;
mod menu;
mod old_app;
mod shop;
mod staff;

pub use cart::*;
pub use checkout::*;
pub use crash::*;
pub use lightning::*;
pub use menu::*;
pub use old_app::*;
pub use shop::*;
pub use staff::*;

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum MekhaError {
    #[error("database: {reason}")]
    Database { reason: String },
    #[error("{reason}")]
    Invalid { reason: String },
}

impl From<mekha_core::store::StoreError> for MekhaError {
    fn from(e: mekha_core::store::StoreError) -> Self {
        match e {
            mekha_core::store::StoreError::Invalid(reason) => MekhaError::Invalid { reason },
            mekha_core::store::StoreError::Rejected(r) => MekhaError::Invalid { reason: cart::rejection_text(&r) },
            mekha_core::store::StoreError::NotABackup(_) => MekhaError::Invalid { reason: "ไฟล์นี้ไม่ใช่ไฟล์สำรองของ Mekha".into() },
            mekha_core::store::StoreError::TooNew(_) => MekhaError::Invalid { reason: "ไฟล์สำรองนี้มาจากแอปรุ่นที่ใหม่กว่า อัปเดตแอปก่อนกู้คืน".into() },
            other => MekhaError::Database { reason: other.to_string() },
        }
    }
}

/// Implemented on the platform side with the Keychain or the Keystore.
#[uniffi::export(with_foreign)]
pub trait SecretStore: Send + Sync {
    fn put(&self, key: String, value: String);
    fn get(&self, key: String) -> Option<String>;
    fn remove(&self, key: String);
}
