// Runs the Expo app's own dashboard queries (mekha/src/db/repositories/transactionRepo.ts:
// getFilteredRevenue, getPaymentMethodBreakdown, getTopMenuItems, getFilteredRevenueByDate) on the
// schema-v6 fixture, for the ranges the dashboard offers, with "today" fixed at 2026-11-29.
// The dashboard computed a range of N days as BETWEEN today-N AND today (dashboard/index.tsx:54).
// Usage: node tools/golden/legacy-reports.mjs <legacy-v6.db> > mekha-core/tests/fixtures/legacy-v6-reports.json
import { DatabaseSync } from 'node:sqlite';
import { argv } from 'node:process';

const db = new DatabaseSync(argv[2], { readOnly: true });
const d = (c) => `date(${c}, '+7 hours')`;
const shift = (date, days) => new Date(Date.parse(`${date}T00:00:00Z`) - days * 86_400_000).toISOString().slice(0, 10);
const TODAY = '2026-11-29';
const out = [];
for (const days of [0, 7, 30, 90]) {
  const start = days === 0 ? TODAY : shift(TODAY, days);
  for (const method of [null, 'cash', 'promptpay', 'lightning']) {
    let q = `SELECT COALESCE(SUM(amount_thb), 0) as total, COUNT(*) as count FROM transactions WHERE status = 'completed' AND ${d('created_at')} BETWEEN ? AND ?`;
    const p = [start, TODAY];
    if (method) { q += ' AND payment_method = ?'; p.push(method); }
    const filtered = db.prepare(q).get(...p);

    let t = `SELECT oi.menu_name, SUM(oi.quantity) as quantity, SUM(oi.item_total) as revenue
      FROM order_items oi JOIN orders o ON oi.order_id = o.id WHERE o.status = 'paid'
      AND o.id IN (SELECT order_id FROM transactions WHERE status = 'completed' AND ${d('created_at')} >= ? AND ${d('created_at')} <= ?`;
    const tp = [start, TODAY];
    if (method) { t += ' AND payment_method = ?'; tp.push(method); }
    t += ') GROUP BY oi.menu_name ORDER BY quantity DESC LIMIT ?';
    tp.push(100);
    const top = db.prepare(t).all(...tp);

    const breakdown = method ? null : db.prepare(`SELECT payment_method as method, SUM(amount_thb) as total, COUNT(*) as count
      FROM transactions WHERE status = 'completed' AND ${d('created_at')} >= ? AND ${d('created_at')} <= ? GROUP BY payment_method ORDER BY payment_method`).all(start, TODAY);
    out.push({ days, start, end: TODAY, method, filtered, breakdown, top });
  }
}
process.stdout.write(JSON.stringify(out, null, 1) + '\n');
