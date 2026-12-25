// Small helpers for test setup: find an element by text and tap it. Only the harness uses these, never the product.
import { setTimeout as sleep } from 'node:timers/promises';
export function nodes(xml) {
  return [...xml.matchAll(/<node ([^>]*?)\/?>/g)].map((m) => {
    const a = Object.fromEntries([...m[1].matchAll(/([\w-]+)="([^"]*)"/g)].map((x) => [x[1], x[2].replace(/&quot;/g, '"').replace(/&#10;/g, '\n').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&amp;/g, '&')]));
    const [l, t, r, b] = (a.bounds || '').match(/\d+/g)?.map(Number) ?? [0, 0, 0, 0];
    return { ...a, label: a.text || a['content-desc'] || '', x: (l + r) >> 1, y: (t + b) >> 1 };
  });
}
export async function labels(e) { return nodes(await e.uiDump()).filter((n) => n.label).map((n) => n.label); }
export async function tapText(e, re, { tries = 5, optional = false } = {}) {
  for (let i = 0; i < tries; i++) {
    const hit = nodes(await e.uiDump().catch(() => '')).find((n) => re.test(n.label) || re.test(n['resource-id'] || ''));
    if (hit) { await e.shell(`input tap ${hit.x} ${hit.y}`); return hit.label || hit['resource-id']; }
    await sleep(700);
  }
  if (optional) return null;
  throw new Error(`no element matches ${re}; screen has: ${(await labels(e).catch(() => [])).slice(0, 30).join(' | ')}`);
}
