// Golden cases for mekha-core pricing, computed with the float formulas of the Expo app.
// The `legacy*` functions are copied from mekha/app/(tabs)/pos/checkout.tsx:166-182 and
// mekha/src/features/cart/cartStore.ts (itemTotal). Do not "fix" them: they are the reference.
// Usage: node tools/golden/pricing.mjs > mekha-core/tests/golden/pricing.json
import { argv } from 'node:process';

function legacyQuote({ items, discount, vatRate, vatIncluded, serviceChargeRate }) {
  const subtotal = items.reduce(
    (sum, i) => sum + (i.quantity * i.unitPrice + i.quantity * i.selectedOptions.reduce((s, o) => s + o.priceDelta, 0)),
    0,
  );
  const discountAmount = discount
    ? discount.type === 'percent'
      ? subtotal * (discount.value / 100)
      : discount.value
    : 0;
  const afterDiscount = subtotal - discountAmount;
  const serviceChargeAmount = serviceChargeRate > 0 ? afterDiscount * (serviceChargeRate / 100) : 0;
  const afterServiceCharge = afterDiscount + serviceChargeAmount;
  const vatAmount = vatIncluded
    ? afterServiceCharge - afterServiceCharge / (1 + vatRate / 100)
    : afterServiceCharge * (vatRate / 100);
  const finalTotal = vatIncluded ? afterServiceCharge : afterServiceCharge + vatAmount;
  return { subtotal, discountAmount, serviceChargeAmount, vatAmount, finalTotal };
}

function mulberry32(seed) {
  return () => {
    seed |= 0; seed = (seed + 0x6d2b79f5) | 0;
    let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

const rand = mulberry32(20261203);
const pick = (xs) => xs[Math.floor(rand() * xs.length)];
const PRICES = [25, 35, 40, 45, 55, 59, 60, 65, 69.5, 70, 75, 85, 89, 90, 99, 120, 149.5, 159, 250, 450, 1290];
const DELTAS = [0, 0, 0, 5, 10, 15, 20, 12.5];

const cases = [{
  name: 'design T07: 390, minus 20 baht, service 5%, VAT 7% included',
  items: [
    { unitPrice: 85, quantity: 2, selectedOptions: [] },
    { unitPrice: 75, quantity: 1, selectedOptions: [] },
    { unitPrice: 90, quantity: 1, selectedOptions: [] },
    { unitPrice: 55, quantity: 1, selectedOptions: [] },
  ],
  discount: { type: 'fixed', value: 20 }, vatRate: 7, vatIncluded: true, serviceChargeRate: 5,
}];

const count = Number(argv[2] ?? 240);
for (let n = 0; n < count; n++) {
  const items = Array.from({ length: 1 + Math.floor(rand() * 5) }, () => ({
    unitPrice: pick(PRICES),
    quantity: 1 + Math.floor(rand() * 4),
    selectedOptions: rand() < 0.4 ? [{ priceDelta: pick(DELTAS) }, ...(rand() < 0.3 ? [{ priceDelta: pick(DELTAS) }] : [])] : [],
  }));
  const subtotal = legacyQuote({ items, discount: null, vatRate: 0, vatIncluded: true, serviceChargeRate: 0 }).subtotal;
  const d = rand();
  const discount = d < 0.4 ? null
    : d < 0.7 ? { type: 'percent', value: pick([5, 10, 12.5, 15, 20, 33, 50]) }
    : { type: 'fixed', value: Math.min(subtotal, pick([5, 10, 20, 25.5, 50, 100])) };
  cases.push({
    name: `random ${n}`,
    items,
    discount,
    vatRate: pick([7, 7, 7, 0, 10]),
    vatIncluded: rand() < 0.6,
    serviceChargeRate: pick([0, 0, 5, 10, 7.5]),
  });
}

const out = cases.map((c) => ({ ...c, legacy: legacyQuote(c) }));
process.stdout.write(JSON.stringify(out, null, 1) + '\n');
