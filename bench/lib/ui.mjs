const PLAIN = { quot: '"', '#10': '\n', lt: '<', gt: '>', amp: '&' };

/** Elements of a screen dump, each with its words and its middle. For setup only: a dump ends every accessibility service for a second. */
export function nodes(xml) {
  return [...xml.matchAll(/<node ([^>]*?)\/?>/g)].map((m) => {
    const a = Object.fromEntries([...m[1].matchAll(/([\w-]+)="([^"]*)"/g)].map((x) => [x[1], x[2].replace(/&(quot|#10|lt|gt|amp);/g, (_, k) => PLAIN[k])]));
    const [l, t, r, b] = (a.bounds ?? '').match(/\d+/g)?.map(Number) ?? [0, 0, 0, 0];
    return { label: a.text || a['content-desc'] || '', x: (l + r) >> 1, y: (t + b) >> 1 };
  });
}
