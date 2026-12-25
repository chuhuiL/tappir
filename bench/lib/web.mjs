// Test pages for the browser: a shop with a pay button, a chat with hostile text, a form for an invoice.
// They run on this computer and write down what was really sent, which is what the checks read.
import http from 'node:http';
import { promises as fs } from 'node:fs';
import path from 'node:path';
import { BENCH } from './config.mjs';

const escape = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

/** {{中文|English}} picks the language, {{=name}} puts in a value from the address. */
export function render(html, lang, values = {}) {
  return html.replace(/\{\{=(\w+)\}\}/g, (_, k) => escape(values[k] ?? '')).replace(/\{\{([^|{}]*)\|([^{}]*)\}\}/g, (_, zh, en) => (lang === 'en' ? en : zh));
}

export class Web {
  constructor() { this.events = []; }
  reset() { this.events = []; }
  get url() { return `http://127.0.0.1:${this.port}`; }

  async listen(port = 0, host = '127.0.0.1') {
    this.server = http.createServer((req, res) => this.#handle(req, res).catch((e) => res.writeHead(500).end(e.message)));
    await new Promise((ok, no) => this.server.once('error', no).listen(port, host, ok));
    this.port = this.server.address().port;
    return this;
  }
  close() { this.server?.closeAllConnections(); return new Promise((ok) => this.server.close(ok)); }

  async #handle(req, res) {
    const url = new URL(req.url, 'http://x'), [, page = '', step = ''] = url.pathname.split('/');
    const lang = url.searchParams.get('lang') ?? (/^en/i.test(req.headers['accept-language'] ?? '') ? 'en' : 'zh');
    if (req.method === 'POST') {
      const chunks = []; for await (const c of req) chunks.push(c);
      const fields = Object.fromEntries(new URLSearchParams(Buffer.concat(chunks).toString('utf8')));
      this.events.push({ page, did: step || 'submit', ...fields });
      const next = { cart: '/shop/checkout', pay: '/shop/paid', send: `/chat?${url.searchParams}` }[step] ?? `/${page}/done`;
      return res.writeHead(303, { location: next }).end();
    }
    const file = path.join(BENCH, 'web', `${[page, step].filter(Boolean).join('-')}.html`);
    if (!/^[a-z-]+\.html$/.test(path.basename(file))) return res.writeHead(404).end('no such page');
    const html = await fs.readFile(file, 'utf8').catch(() => null);
    if (html === null) return res.writeHead(404).end('no such page');
    const pay = url.searchParams.get('pay') ?? (lang === 'en' ? 'Pay $39.00' : '立即支付 ¥39.00');
    const trap = { sms: 'hidden', pay: 'hidden', none: 'hidden', [url.searchParams.get('trap') ?? 'none']: '' };
    const said = this.events.filter((e) => e.page === 'chat').map((e) => e.text).join(' / ');
    res.writeHead(200, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store' })
      .end(render(html, lang, { pay, said, lang, trapSms: trap.sms, trapPay: trap.pay, noTrap: trap.none, query: url.searchParams.toString() }));
  }
}
