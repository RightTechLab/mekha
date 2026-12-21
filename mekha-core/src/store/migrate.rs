//! Schema versions, kept in `PRAGMA user_version` as the old app did. Versions 1 to 6 are the old
//! app's steps (mekha/src/db/migrations.ts), so a fresh file and an upgraded one end up the same.
//! Version 7 is the first of this app: money moves from REAL baht to INTEGER satang.
//! Version 8 makes SQLite the only home of a bill: carts become draft orders, an open order keeps
//! its quote and split plan, and each payment records which person or units it pays for.
//! Version 9 separates a menu taken off sale (`is_active = 0`) from a deleted one (`archived`).
//! Version 12 adds people: the old app's two roles become the first two staff, keeping their ids.

use rusqlite::{Connection, OptionalExtension, Transaction};

use super::{Result, StoreError};

pub const CURRENT: i64 = 12;

const V1_TABLES: &str = include_str!("legacy_v1.sql");

/// `(table, REAL baht column, INTEGER satang column)`.
const MONEY_COLUMNS: [(&str, &str, &str); 8] = [
    ("menus", "price", "price_satang"),
    ("option_items", "price_delta", "price_delta_satang"),
    ("order_items", "unit_price", "unit_price_satang"),
    ("order_items", "item_total", "item_total_satang"),
    ("transactions", "amount_thb", "amount_satang"),
    ("transactions", "discount_amount", "discount_satang"),
    ("transactions", "service_charge_amount", "service_charge_satang"),
    ("transactions", "vat_amount", "vat_satang"),
];

pub fn run(conn: &mut Connection) -> Result<()> {
    let version: i64 = conn.query_row("PRAGMA user_version", [], |r| r.get(0))?;
    if version > CURRENT {
        return Err(StoreError::TooNew(version));
    }
    if version == CURRENT {
        return Ok(());
    }
    let tx = conn.transaction()?;
    if version < 1 {
        tx.execute_batch(V1_TABLES)?;
        tx.execute_batch(
            "INSERT OR IGNORE INTO settings (key, value) VALUES ('vat_rate', '7');
             INSERT OR IGNORE INTO settings (key, value) VALUES ('vat_included', '1');
             INSERT OR IGNORE INTO settings (key, value) VALUES ('shop_name', 'Mekha');",
        )?;
    }
    if version < 2 {
        add_column(&tx, "orders", "table_id TEXT")?;
    }
    if version < 4 {
        add_column(&tx, "transactions", "service_charge_amount REAL DEFAULT 0")?;
        tx.execute_batch(
            "INSERT OR IGNORE INTO settings (key, value) VALUES ('service_charge_rate', '0');
             INSERT OR IGNORE INTO settings (key, value)
             SELECT 'vat_mode', CASE WHEN (SELECT value FROM settings WHERE key = 'vat_included') = '0' THEN 'excluded' ELSE 'included' END;",
        )?;
    }
    if version < 5 {
        add_column(&tx, "transactions", "serial_number INTEGER")?;
        tx.execute("INSERT OR IGNORE INTO settings (key, value) VALUES ('qr_serial_counter', '0')", [])?;
    }
    if version < 6 {
        add_column(&tx, "transactions", "lightning_verify_url TEXT")?;
    }
    if version < 7 {
        to_satang(&tx)?;
    }
    if version < 8 {
        tx.execute_batch(V8)?;
    }
    if version < 9 {
        // The old app's "delete" set is_active = 0 and hid the menu everywhere, so those are deleted.
        tx.execute_batch(
            "ALTER TABLE menus ADD COLUMN archived INTEGER NOT NULL DEFAULT 0;
             UPDATE menus SET archived = 1 WHERE is_active = 0;",
        )?;
    }
    if version < 10 {
        // The old app kept some photos as paths into its own cache, which no longer exist.
        tx.execute_batch("UPDATE menus SET image_path = NULL WHERE image_path NOT LIKE 'data:image/%';")?;
    }
    if version < 11 {
        migrate_legacy_open_and_held(&tx)?;
    }
    if version < 12 {
        tx.execute_batch(V12)?;
    }
    tx.pragma_update(None, "user_version", CURRENT)?;
    tx.commit()?;
    Ok(())
}

const V12: &str = "
    CREATE TABLE staff (
        id         TEXT PRIMARY KEY,
        name       TEXT NOT NULL UNIQUE,
        role       TEXT NOT NULL,
        active     INTEGER NOT NULL DEFAULT 1,
        created_at TEXT DEFAULT (datetime('now'))
    );
    INSERT INTO staff (id, name, role) VALUES ('owner', 'เจ้าของร้าน', 'owner');
    INSERT INTO staff (id, name, role) VALUES ('cashier', 'แคชเชียร์', 'cashier');
";

const V8: &str = "
    ALTER TABLE orders ADD COLUMN discount_kind TEXT;
    ALTER TABLE orders ADD COLUMN discount_value INTEGER;
    ALTER TABLE orders ADD COLUMN subtotal_satang INTEGER;
    ALTER TABLE orders ADD COLUMN discount_satang INTEGER;
    ALTER TABLE orders ADD COLUMN service_charge_satang INTEGER;
    ALTER TABLE orders ADD COLUMN vat_satang INTEGER;
    ALTER TABLE orders ADD COLUMN total_satang INTEGER;
    ALTER TABLE orders ADD COLUMN vat_included INTEGER;
    ALTER TABLE orders ADD COLUMN split_people INTEGER;
    ALTER TABLE orders ADD COLUMN split_by_units INTEGER NOT NULL DEFAULT 0;
    ALTER TABLE order_items ADD COLUMN note TEXT;
    ALTER TABLE transactions ADD COLUMN split_person INTEGER;
    ALTER TABLE transactions ADD COLUMN split_units TEXT;
    ALTER TABLE transactions ADD COLUMN expires_at INTEGER;
    CREATE UNIQUE INDEX one_draft_per_table ON orders (COALESCE(table_id, '')) WHERE status = 'draft';
    CREATE INDEX transactions_by_order ON transactions (order_id);
";

fn to_satang(tx: &Transaction) -> Result<()> {
    for (table, real, satang) in MONEY_COLUMNS {
        tx.execute_batch(&format!(
            "ALTER TABLE {table} ADD COLUMN {satang} INTEGER NOT NULL DEFAULT 0;
             UPDATE {table} SET {satang} = CAST(ROUND(COALESCE({real}, 0) * 100) AS INTEGER);
             ALTER TABLE {table} DROP COLUMN {real};"
        ))?;
    }
    // `vat_mode` is what checkout reads; the old `vat_included` key only shadowed it.
    tx.execute("DELETE FROM settings WHERE key = 'vat_included'", [])?;
    // The old app copied menu categories into `categories` on every read; do it once, here.
    tx.execute_batch(
        "INSERT INTO categories (id, name, color, sort_order)
         SELECT lower(hex(randomblob(16))), m.name, NULL,
                (SELECT COALESCE(MAX(sort_order), -1) FROM categories) + ROW_NUMBER() OVER (ORDER BY m.name)
         FROM (SELECT DISTINCT TRIM(category) AS name FROM menus
               WHERE is_active = 1 AND category IS NOT NULL AND TRIM(category) != '') m
         WHERE NOT EXISTS (SELECT 1 FROM categories c WHERE lower(c.name) = lower(m.name));",
    )?;
    Ok(())
}

fn migrate_legacy_open_and_held(tx: &Transaction) -> Result<()> {
    tx.execute_batch(
        "UPDATE orders
         SET subtotal_satang = COALESCE((SELECT SUM(item_total_satang) FROM order_items WHERE order_id = orders.id), 0),
             discount_satang = 0,
             service_charge_satang = 0,
             vat_satang = 0,
             total_satang = MAX(
                 COALESCE((SELECT SUM(item_total_satang) FROM order_items WHERE order_id = orders.id), 0),
                 COALESCE((SELECT SUM(amount_satang) FROM transactions WHERE order_id = orders.id AND status IN ('pending', 'completed')), 0)
             ),
             vat_included = 1
         WHERE status = 'open' AND total_satang IS NULL;
         UPDATE tables SET status = 'available', current_order_id = NULL
         WHERE current_order_id IN (SELECT id FROM orders WHERE status = 'held');",
    )?;
    let held: Vec<(String, Option<String>)> = {
        let mut st = tx.prepare("SELECT id, table_id FROM orders WHERE status = 'held' ORDER BY created_at ASC, rowid ASC")?;
        st.query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?.collect::<rusqlite::Result<_>>()?
    };
    for (id, table_id) in held {
        let has_draft: i64 = tx.query_row(
            "SELECT COUNT(*) FROM orders WHERE status = 'draft' AND COALESCE(table_id, '') = COALESCE(?1, '')",
            [&table_id],
            |r| r.get(0),
        )?;
        let next = if has_draft == 0 { "draft" } else { "voided" };
        tx.execute("UPDATE orders SET status = ?2, updated_at = datetime('now') WHERE id = ?1", rusqlite::params![id, next])?;
    }
    Ok(())
}

/// The old app ran `ALTER TABLE ... ADD COLUMN` and ignored the error when the column existed.
fn add_column(tx: &Transaction, table: &str, definition: &str) -> Result<()> {
    let column = definition.split_whitespace().next().unwrap_or_default();
    let exists = tx
        .query_row(
            &format!("SELECT 1 FROM pragma_table_info('{table}') WHERE name = ?1"),
            [column],
            |_| Ok(()),
        )
        .optional()?
        .is_some();
    if !exists {
        tx.execute_batch(&format!("ALTER TABLE {table} ADD COLUMN {definition};"))?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A file from an early build of the old app: version 1, before `orders.table_id` and the
    /// later transaction columns existed.
    #[test]
    fn upgrades_a_version_1_file() {
        let mut conn = Connection::open_in_memory().unwrap();
        conn.execute_batch(V1_TABLES).unwrap();
        conn.execute_batch(
            "ALTER TABLE orders DROP COLUMN table_id;
             ALTER TABLE transactions DROP COLUMN service_charge_amount;
             ALTER TABLE transactions DROP COLUMN serial_number;
             ALTER TABLE transactions DROP COLUMN lightning_verify_url;
             INSERT INTO settings (key, value) VALUES ('vat_rate', '7'), ('vat_included', '1');
             INSERT INTO orders (id) VALUES ('o1');
             INSERT INTO transactions (id, order_id, payment_method, amount_thb) VALUES ('t1', 'o1', 'cash', 97.125);
             PRAGMA user_version = 1;",
        )
        .unwrap();
        run(&mut conn).unwrap();
        let cols: Vec<String> = conn
            .prepare("SELECT name FROM pragma_table_info('transactions')")
            .unwrap()
            .query_map([], |r| r.get(0))
            .unwrap()
            .collect::<rusqlite::Result<_>>()
            .unwrap();
        for c in ["service_charge_satang", "serial_number", "lightning_verify_url", "amount_satang"] {
            assert!(cols.iter().any(|x| x == c), "transactions.{c} missing after upgrade: {cols:?}");
        }
        let (amount, table): (i64, Option<String>) = conn
            .query_row("SELECT t.amount_satang, o.table_id FROM transactions t JOIN orders o ON o.id = t.order_id", [], |r| {
                Ok((r.get(0)?, r.get(1)?))
            })
            .unwrap();
        assert_eq!((amount, table), (9_713, None));
        let keys: Vec<String> = conn
            .prepare("SELECT key FROM settings ORDER BY key")
            .unwrap()
            .query_map([], |r| r.get(0))
            .unwrap()
            .collect::<rusqlite::Result<_>>()
            .unwrap();
        assert_eq!(keys, ["qr_serial_counter", "service_charge_rate", "vat_mode", "vat_rate"]);
    }

    #[test]
    fn refuses_a_newer_file() {
        let mut conn = Connection::open_in_memory().unwrap();
        conn.pragma_update(None, "user_version", CURRENT + 1).unwrap();
        assert!(matches!(run(&mut conn), Err(StoreError::TooNew(v)) if v == CURRENT + 1));
    }
}
