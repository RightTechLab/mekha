//! P0 spike: proves a sync call, an async HTTP call, a foreign callback and a bundled SQLite file
//! all cross UniFFI into Kotlin Multiplatform on Android and iOS.

uniffi::setup_scaffolding!();

use std::sync::Arc;

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum MekhaError {
    #[error("network: {reason}")]
    Network { reason: String },
    #[error("database: {reason}")]
    Database { reason: String },
}

impl From<rusqlite::Error> for MekhaError {
    fn from(e: rusqlite::Error) -> Self {
        MekhaError::Database { reason: e.to_string() }
    }
}

#[uniffi::export]
pub fn add_satang(a: i64, b: i64) -> i64 {
    a + b
}

/// Implemented on the platform side with the Keystore or the Keychain.
#[uniffi::export(with_foreign)]
pub trait SecretStore: Send + Sync {
    fn put(&self, key: String, value: String);
    fn get(&self, key: String) -> Option<String>;
}

#[uniffi::export]
pub fn secret_roundtrip(store: Arc<dyn SecretStore>, key: String, value: String) -> Option<String> {
    store.put(key.clone(), value);
    store.get(key)
}

#[uniffi::export(async_runtime = "tokio")]
pub async fn fetch_btc_thb() -> Result<f64, MekhaError> {
    tokio::task::spawn_blocking(|| {
        let body: serde_json::Value =
            ureq::get("https://api.coingecko.com/api/v3/simple/price?ids=bitcoin&vs_currencies=thb")
                .call()
                .map_err(|e| MekhaError::Network { reason: e.to_string() })?
                .into_json()
                .map_err(|e| MekhaError::Network { reason: e.to_string() })?;
        body["bitcoin"]["thb"]
            .as_f64()
            .ok_or(MekhaError::Network { reason: format!("unexpected body: {body}") })
    })
    .await
    .map_err(|e| MekhaError::Network { reason: e.to_string() })?
}

/// Opens (or creates) a SQLite file, appends one row, and returns the row count.
#[uniffi::export]
pub fn db_append_and_count(path: String, note: String) -> Result<i64, MekhaError> {
    let conn = rusqlite::Connection::open(path)?;
    conn.execute_batch(
        "PRAGMA journal_mode = WAL;
         CREATE TABLE IF NOT EXISTS spike (id INTEGER PRIMARY KEY, note TEXT NOT NULL);",
    )?;
    conn.execute("INSERT INTO spike (note) VALUES (?1)", [note])?;
    Ok(conn.query_row("SELECT COUNT(*) FROM spike", [], |r| r.get(0))?)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn db_file_persists_rows() {
        let dir = std::env::temp_dir().join(format!("mekha-spike-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("t.db").to_string_lossy().into_owned();
        assert_eq!(db_append_and_count(path.clone(), "a".into()).unwrap(), 1);
        assert_eq!(db_append_and_count(path, "b".into()).unwrap(), 2);
        std::fs::remove_dir_all(dir).unwrap();
    }
}
