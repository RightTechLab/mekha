//! Backup files are whole SQLite databases, as in the old app, so a `.db` the old app exported
//! restores here too and is migrated on the way in.

use std::path::Path;
use std::time::Duration;

use rusqlite::{Connection, OpenFlags, backup::Backup};

use super::{Result, Store, StoreError, migrate};

const TABLES: [&str; 10] = [
    "menus", "option_groups", "option_items", "orders", "order_items", "transactions", "audit_logs", "settings", "tables", "categories",
];

impl Store {
    /// Writes a consistent copy of the whole store to `path`, which must not exist yet.
    pub fn backup_to(&self, path: impl AsRef<Path>) -> Result<()> {
        let path = path.as_ref().to_str().ok_or_else(|| StoreError::Invalid("backup path is not UTF-8".into()))?;
        self.conn.execute("VACUUM INTO ?1", [path])?;
        Ok(())
    }

    /// Replaces everything in the store with the backup at `path`. The backup is checked first;
    /// a file that fails the check leaves the store untouched.
    pub fn restore_from(&mut self, path: impl AsRef<Path>) -> Result<()> {
        let src = Connection::open_with_flags(path, OpenFlags::SQLITE_OPEN_READ_ONLY)?;
        check_backup(&src)?;
        let mut staged = Connection::open_in_memory()?;
        Backup::new(&src, &mut staged)?.run_to_completion(256, Duration::ZERO, None)?;
        migrate::run(&mut staged)?;
        self.copy_from(&staged)
    }

    /// Back to a store as first opened: no menus, bills, tables or settings of its own.
    pub fn wipe(&mut self) -> Result<()> {
        let fresh = Store::open_in_memory()?;
        self.copy_from(&fresh.conn)
    }

    fn copy_from(&mut self, src: &Connection) -> Result<()> {
        Backup::new(src, &mut self.conn)?.run_to_completion(256, Duration::ZERO, None)?;
        Ok(())
    }
}

fn check_backup(src: &Connection) -> Result<()> {
    let ok: String = src
        .query_row("PRAGMA integrity_check", [], |r| r.get(0))
        .map_err(|e| StoreError::NotABackup(e.to_string()))?;
    if ok != "ok" {
        return Err(StoreError::NotABackup(format!("integrity check says {ok}")));
    }
    let version: i64 = src.query_row("PRAGMA user_version", [], |r| r.get(0))?;
    if version > migrate::CURRENT {
        return Err(StoreError::TooNew(version));
    }
    for t in TABLES {
        let found: i64 =
            src.query_row("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = ?1", [t], |r| r.get(0))?;
        if found == 0 {
            return Err(StoreError::NotABackup(format!("it has no {t} table")));
        }
    }
    Ok(())
}
