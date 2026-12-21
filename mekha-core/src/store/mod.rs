//! The app's SQLite file. Opening it migrates it to the current schema, so every other method can
//! assume version `migrate::CURRENT`.

mod backup;
mod bills;
mod catalog;
mod menu_json;
mod migrate;
mod receipt;
mod reports;
mod sales;
mod settings;
mod staff;

use std::path::Path;

use rusqlite::Connection;

pub use bills::{AuditEntry, BillState, NewLine, PaymentDetails};
pub use menu_json::ImportReport;
pub use migrate::CURRENT as SCHEMA_VERSION;
pub use receipt::Receipt;
pub use reports::{DailyRevenue, HourlyRevenue, MethodTotal, Sales, Summary, TopItem};
pub use sales::TransactionFilter;
pub use settings::{Settings, Theme};

#[derive(Debug, thiserror::Error)]
pub enum StoreError {
    #[error("sqlite: {0}")]
    Sqlite(#[from] rusqlite::Error),
    #[error("{table}.{column} holds {value:?}, which this version does not know")]
    UnknownValue { table: &'static str, column: &'static str, value: String },
    #[error("{0}")]
    Invalid(String),
    #[error("refused: {0}")]
    Rejected(crate::checkout::Rejection),
    #[error("the file is schema version {0}, newer than this app ({SCHEMA_VERSION})")]
    TooNew(i64),
    #[error("not a Mekha backup: {0}")]
    NotABackup(String),
}

pub type Result<T> = std::result::Result<T, StoreError>;

pub struct Store {
    conn: Connection,
}

impl Store {
    pub fn open(path: impl AsRef<Path>) -> Result<Store> {
        Store::from_connection(Connection::open(path)?)
    }

    pub fn open_in_memory() -> Result<Store> {
        Store::from_connection(Connection::open_in_memory()?)
    }

    fn from_connection(mut conn: Connection) -> Result<Store> {
        conn.execute_batch("PRAGMA journal_mode = WAL; PRAGMA foreign_keys = ON;")?;
        migrate::run(&mut conn)?;
        Ok(Store { conn })
    }
}

/// Reads a text column into one of the model's enums.
fn parse_enum<T>(
    table: &'static str,
    column: &'static str,
    value: String,
    parse: fn(&str) -> Option<T>,
) -> Result<T> {
    parse(&value).ok_or(StoreError::UnknownValue { table, column, value })
}
