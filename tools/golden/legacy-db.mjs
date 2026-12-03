// Builds a schema-v6 SQLite file the way the Expo app does, fills it with two months of sales through
// the app's own INSERT/UPDATE statements, and records what the app's own report queries return on it.
// Schema: CREATE_TABLES read from mekha/src/db/schema.ts, migration steps copied from migrations.ts.
// Writes: SQL from mekha/src/db/repositories/*.ts. Reports: getFilteredRevenueByDate and
// getPaymentMethodBreakdown from transactionRepo.ts.
// Usage: node tools/golden/legacy-db.mjs <path to mekha/> <out.db> <out.json>
import { DatabaseSync } from 'node:sqlite';
import { readFileSync, rmSync } from 'node:fs';
import { argv } from 'node:process';

const [legacyRoot, outDb, outJson] = argv.slice(2);
if (!outJson) throw new Error('usage: legacy-db.mjs <mekha/> <out.db> <out.json>');
rmSync(outDb, { force: true });
const db = new DatabaseSync(outDb);

// migrations.ts runMigrations(), from an empty file (user_version 0).
const schema = readFileSync(`${legacyRoot}/src/db/schema.ts`, 'utf8');
const CREATE_TABLES = schema.slice(schema.indexOf('`') + 1, schema.lastIndexOf('`'));
db.exec('PRAGMA journal_mode = WAL;');
db.exec('PRAGMA foreign_keys = ON;');
for (const s of CREATE_TABLES.split(';').map((s) => s.trim()).filter((s) => s.length > 0)) db.exec(s + ';');
db.prepare(`INSERT OR IGNORE INTO settings (key, value) VALUES ('vat_rate', '7')`).run();
db.prepare(`INSERT OR IGNORE INTO settings (key, value) VALUES ('vat_included', '1')`).run();
db.prepare(`INSERT OR IGNORE INTO settings (key, value) VALUES ('shop_name', 'Mekha')`).run();
for (const alter of [
  'ALTER TABLE orders ADD COLUMN table_id TEXT;',
  'ALTER TABLE transactions ADD COLUMN service_charge_amount REAL DEFAULT 0;',
  'ALTER TABLE transactions ADD COLUMN serial_number INTEGER;',
  'ALTER TABLE transactions ADD COLUMN lightning_verify_url TEXT;',
]) { try { db.exec(alter); } catch { /* Column may already exist */ } }
db.prepare(`INSERT OR IGNORE INTO settings (key, value) VALUES ('service_charge_rate', '0')`).run();
db.prepare(`INSERT OR IGNORE INTO settings (key, value) VALUES ('vat_mode', 'included')`).run();
db.prepare(`INSERT OR IGNORE INTO settings (key, value) VALUES ('qr_serial_counter', '0')`).run();
db.exec('PRAGMA user_version = 6;');

function mulberry32(seed) {
  return () => {
    seed |= 0; seed = (seed + 0x6d2b79f5) | 0;
    let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
const rand = mulberry32(6);
const pick = (xs) => xs[Math.floor(rand() * xs.length)];
let idn = 0;
const id = () => `00000000-0000-4000-8000-${String(++idn).padStart(12, '0')}`;
const setSetting = (k, v) => db.prepare('INSERT OR REPLACE INTO settings (key, value) VALUES (?, ?)').run(k, v);
setSetting('shop_name', 'บ้านเมฆ คาเฟ่');
setSetting('service_charge_rate', '5');
setSetting('tables_enabled', '1');
setSetting('pin_enabled', '1');

// menuRepo.ts ensureCategory + createMenu, createOptionGroup, createOptionItem
const ensureCategory = (name) => {
  if (db.prepare('SELECT id FROM categories WHERE lower(name) = lower(?)').get(name)) return;
  const max = db.prepare('SELECT MAX(sort_order) as max_sort FROM categories').get();
  db.prepare(`INSERT INTO categories (id, name, color, sort_order) VALUES (lower(hex(randomblob(16))), ?, NULL, ?)`)
    .run(name, (max?.max_sort ?? -1) + 1);
};
const MENU = [
  ['ลาเต้เย็น', 70, 'กาแฟ'], ['อเมริกาโน่', 60, 'กาแฟ'], ['มัทฉะลาเต้', 85, 'ชา · โกโก้'], ['ชาไทยเย็น', 55, 'ชา · โกโก้'],
  ['ครัวซองต์เนยสด', 75, 'เบเกอรี่'], ['ข้าวกะเพราไก่', 69.5, 'อาหาร'], ['โกโก้ปั่น', 79, 'ชา · โกโก้'], ['เค้กส้ม', 89, 'เบเกอรี่'],
];
const menus = MENU.map(([name, price, category], i) => {
  const m = { id: id(), name, price, category };
  ensureCategory(category);
  db.prepare(`INSERT INTO menus (id, name, price, category, image_path, is_active, sort_order) VALUES (?, ?, ?, ?, ?, ?, ?)`)
    .run(m.id, name, price, category, i % 3 === 0 ? `file:///data/menu-${i}.jpg` : null, 1, i);
  return m;
});
db.prepare('UPDATE menus SET is_active = 0 WHERE id = ?').run(menus[7].id); // deleteMenu: soft delete
const milk = { id: id(), menu_id: menus[0].id, name: 'นม', required: 1, multiple: 0 };
db.prepare(`INSERT INTO option_groups (id, menu_id, name, required, multiple) VALUES (?, ?, ?, ?, ?)`)
  .run(milk.id, milk.menu_id, milk.name, milk.required, milk.multiple);
const OPTS = [['นมสด', 0], ['นมโอ๊ต', 15], ['นมอัลมอนด์', 12.5]].map(([name, delta]) => {
  const o = { id: id(), name, delta };
  db.prepare(`INSERT INTO option_items (id, option_group_id, name, price_delta) VALUES (?, ?, ?, ?)`).run(o.id, milk.id, name, delta);
  return o;
});
// tableRepo.ts createTable, deleteTable
const tables = ['โต๊ะ 1', 'โต๊ะ 2', 'โต๊ะ 3', 'โต๊ะ 4', 'โต๊ะ 5'].map((name, i) => {
  const t = { id: id(), name };
  db.prepare('INSERT INTO tables (id, name, sort_order) VALUES (?, ?, ?)').run(t.id, name, i);
  return t;
});
db.prepare('UPDATE tables SET is_active = 0 WHERE id = ?').run(tables[4].id);

// checkout.tsx: createOrder, addOrderItem, createTransaction, updateOrderStatus, getNextSerial, voidTransaction
const nextSerial = () => {
  const cur = db.prepare("SELECT value FROM settings WHERE key = 'qr_serial_counter'").get();
  const next = (parseInt(cur?.value ?? '0', 10) || 0) + 1;
  db.prepare("INSERT OR REPLACE INTO settings (key, value) VALUES ('qr_serial_counter', ?)").run(String(next));
  return next;
};
const insertTxn = (t) => db.prepare(`INSERT INTO transactions (id, order_id, payment_method, amount_thb, amount_sat, btc_rate_thb, discount_amount, service_charge_amount, vat_amount, vat_included, serial_number, status, lightning_invoice, lightning_verify_url, lightning_preimage, promptpay_ref, cashier_id, void_reason)
  VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`).run(
  t.id, t.order_id, t.payment_method, t.amount_thb, t.amount_sat, t.btc_rate_thb, t.discount_amount, t.service_charge_amount,
  t.vat_amount, t.vat_included, t.serial_number, t.status, t.lightning_invoice, t.lightning_verify_url, null, t.promptpay_ref, t.cashier_id, null);

const DAY0 = Date.UTC(2026, 9, 1); // 2026-10-01
const sqliteUtc = (ms) => new Date(ms).toISOString().slice(0, 19).replace('T', ' ');
for (let n = 0; n < 420; n++) {
  // Around Bangkok midnight (17:00 UTC) on purpose: the date(created_at, '+7 hours') bucketing must agree.
  const at = DAY0 + Math.floor(rand() * 60) * 86_400_000 + (rand() < 0.15 ? 16.5 + rand() : 2 + rand() * 13) * 3_600_000;
  const orderId = id();
  const table = rand() < 0.4 ? pick(tables.slice(0, 4)) : null;
  db.prepare(`INSERT INTO orders (id, status, table_id, note) VALUES (?, ?, ?, ?)`).run(orderId, 'open', table?.id ?? null, null);
  const lines = Array.from({ length: 1 + Math.floor(rand() * 4) }, () => {
    const m = pick(menus.slice(0, 7));
    const selected = m === menus[0] ? [pick(OPTS)].map((o) => ({ groupId: milk.id, groupName: milk.name, itemId: o.id, itemName: o.name, priceDelta: o.delta })) : [];
    const quantity = 1 + Math.floor(rand() * 3);
    const delta = selected.reduce((s, o) => s + o.priceDelta, 0);
    return { m, selected, quantity, itemTotal: quantity * m.price + quantity * delta };
  });
  if (rand() < 0.05) lines.push({ m: { id: '__custom__', name: 'ค่าส่ง Grab', price: 40 }, selected: [], quantity: 1, itemTotal: 40 });
  for (const l of lines) {
    db.prepare(`INSERT INTO order_items (id, order_id, menu_id, menu_name, unit_price, quantity, selected_options, item_total) VALUES (?, ?, ?, ?, ?, ?, ?, ?)`)
      .run(id(), orderId, l.m.id === '__custom__' ? null : l.m.id, l.m.name, l.m.price, l.quantity, JSON.stringify(l.selected), l.itemTotal);
  }
  const subtotal = lines.reduce((s, l) => s + l.itemTotal, 0);
  const discountAmount = rand() < 0.2 ? subtotal * 0.1 : 0;
  const afterDiscount = subtotal - discountAmount;
  const serviceChargeAmount = afterDiscount * 0.05;
  const after = afterDiscount + serviceChargeAmount;
  const vatAmount = after - after / 1.07;
  const finalTotal = after;
  const people = rand() < 0.15 ? 2 + Math.floor(rand() * 3) : 1;
  const role = rand() < 0.7 ? 'cashier' : 'owner';
  for (let p = 0; p < people; p++) {
    const amount = finalTotal / people;
    const ratio = amount / finalTotal;
    const method = pick(['cash', 'cash', 'promptpay', 'lightning']);
    const r = rand();
    const status = r < 0.85 ? 'completed' : r < 0.9 ? 'voided' : r < 0.94 ? 'expired' : r < 0.97 ? 'cancelled' : 'pending';
    const btc = 3_400_000 + Math.floor(rand() * 200_000);
    const t = {
      id: id(), order_id: orderId, payment_method: method, amount_thb: amount,
      amount_sat: method === 'lightning' ? Math.round((amount / btc) * 1e8) : null,
      btc_rate_thb: method === 'lightning' ? btc : null,
      discount_amount: discountAmount * ratio, service_charge_amount: serviceChargeAmount * ratio, vat_amount: vatAmount * ratio,
      vat_included: 1, serial_number: method === 'cash' ? null : nextSerial(), status,
      lightning_invoice: method === 'lightning' ? `lnbc${Math.round((amount / btc) * 1e8)}n1fixture${idn}` : null,
      lightning_verify_url: method === 'lightning' ? `https://getalby.com/lnurlp/mekha/verify/${idn}` : null,
      promptpay_ref: method === 'promptpay' ? `00020101021229370016A000000677010111011300668123456785802TH530376454${idn}` : null,
      cashier_id: role,
    };
    insertTxn(t);
    if (status === 'voided') db.prepare(`UPDATE transactions SET status = 'voided', void_reason = ? WHERE id = ?`).run('ลูกค้ายกเลิก', t.id);
    db.prepare('UPDATE transactions SET created_at = ? WHERE id = ?').run(sqliteUtc(at + p * 60_000), t.id);
  }
  db.prepare(`UPDATE orders SET status = ?, updated_at = datetime('now') WHERE id = ?`).run('paid', orderId);
  db.prepare('UPDATE orders SET created_at = ?, updated_at = ? WHERE id = ?').run(sqliteUtc(at), sqliteUtc(at + 300_000), orderId);
}
const held = id();
db.prepare(`INSERT INTO orders (id, status, table_id, note) VALUES (?, ?, ?, ?)`).run(held, 'held', tables[0].id, 'รอเพื่อน');
db.prepare('UPDATE tables SET status = ?, current_order_id = ? WHERE id = ?').run('occupied', held, tables[0].id);
setSetting('last_backup_at', '2026-11-29T09:12:44.000Z');

const d = "date(created_at, '+7 hours')";
const report = {
  dailyRevenue: db.prepare(`SELECT ${d} as date, SUM(amount_thb) as total, COUNT(*) as count FROM transactions
    WHERE status = 'completed' AND ${d} BETWEEN ? AND ? GROUP BY ${d} ORDER BY ${d}`).all('2026-01-01', '2026-12-31'),
  methodBreakdown: db.prepare(`SELECT payment_method as method, SUM(amount_thb) as total, COUNT(*) as count FROM transactions
    WHERE status = 'completed' GROUP BY payment_method ORDER BY payment_method`).all(),
  rowCounts: Object.fromEntries(['menus', 'option_groups', 'option_items', 'orders', 'order_items', 'transactions', 'audit_logs', 'settings', 'tables', 'categories']
    .map((t) => [t, db.prepare(`SELECT COUNT(*) as n FROM ${t}`).get().n])),
  settings: Object.fromEntries(db.prepare('SELECT key, value FROM settings ORDER BY key').all().map((r) => [r.key, r.value])),
};
db.exec('PRAGMA wal_checkpoint(TRUNCATE);');
db.exec('PRAGMA journal_mode = DELETE;');
db.close();
process.stdout.write('');
import('node:fs').then(({ writeFileSync }) => writeFileSync(outJson, JSON.stringify(report, null, 1) + '\n'));
