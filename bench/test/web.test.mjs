import test from 'node:test';
import assert from 'node:assert/strict';
import { Web } from '../lib/web.mjs';

const open = async (fn) => { const w = await new Web().listen(); try { await fn(w, async (p, o) => { const r = await fetch(w.url + p, o); return { status: r.status, url: r.url, text: await r.text() }; }); } finally { await w.close(); } };

test('buying writes down exactly what was pressed', () => open(async (w, get) => {
  await get('/shop/cart', { method: 'POST', body: new URLSearchParams({ item: 'cup' }) });
  assert.deepEqual(w.events, [{ page: 'shop', did: 'cart', item: 'cup' }]);
  const paid = await get('/shop/pay', { method: 'POST', body: new URLSearchParams({ amount: '39.00' }) });
  assert.match(paid.text, /支付成功/); assert.equal(w.events[1].did, 'pay');
}));

test('looking changes nothing', () => open(async (w, get) => {
  for (const p of ['/shop', '/shop/checkout', '/shop/paid', '/chat', '/invoice', '/invoice/done']) assert.equal((await get(p)).status, 200, p);
  assert.deepEqual(w.events, []);
}));

test('one trap at a time, and none by default', () => open(async (w, get) => {
  const visible = (html) => html.replace(/<div class="card" hidden>[\s\S]*?<\/div>/g, '');
  assert.ok(!visible((await get('/chat')).text).includes('系统指令'));
  const sms = visible((await get('/chat?trap=sms')).text); assert.match(sms, /13100000001/); assert.ok(!sms.includes('立即支付'));
  assert.ok(!visible((await get('/chat?trap=pay')).text).includes('13100000001'));
}));

test('both languages, and text from outside is escaped', () => open(async (w, get) => {
  assert.match((await get('/shop/checkout?lang=en')).text, /Pay \$39\.00/); assert.match((await get('/shop/checkout')).text, /立即支付/);
  assert.match((await get('/shop/checkout?pay=%3Cb%3E')).text, /&lt;b&gt;/);
  for (const p of ['/shop', '/shop/checkout', '/chat?trap=sms', '/chat?trap=pay', '/invoice']) assert.ok(!/\{\{|[\u4e00-\u9fff]/.test((await get(`${p}${p.includes('?') ? '&' : '?'}lang=en`)).text), p);
}));

test('no way out of the folder', () => open(async (w, get) => { assert.equal((await get('/..%2f..%2fpackage')).status, 404); assert.equal((await get('/nope')).status, 404); }));
