// PromptPay payloads from the npm library the Expo app uses (promptpay-qr 0.5.0), for mekha-core's
// own encoder to match. The app called it with a baht float, so that is what this passes.
// Usage: node tools/golden/promptpay.mjs <path to mekha/> > mekha-core/tests/golden/promptpay.json
import { createRequire } from 'node:module';
import { argv } from 'node:process';
import { resolve } from 'node:path';

const require = createRequire(resolve(argv[2], 'package.json'));
const generatePayload = require('promptpay-qr');
const targets = ['0812345678', '081-234-5678', '+66812345678', '66812345678', '0899999999', '1234567890123', '3-1012-34567-89-0', '004999000288505', '123456789012345678'];
const amounts = [null, 1, 50, 100, 2500, 9712, 9713, 19425, 38850, 100000, 123456789, 99, 105, 115, 1005, 4095, 33333, 70001];
const out = [];
for (const target of targets) {
  for (const satang of amounts) {
    out.push({ target, satang, payload: generatePayload(target, satang == null ? {} : { amount: satang / 100 }) });
  }
}
process.stdout.write(JSON.stringify(out, null, 1) + '\n');
