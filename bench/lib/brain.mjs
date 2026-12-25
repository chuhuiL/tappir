// A brain without a model. It speaks Chat Completions, reads the request text and answers by rules or from a recording:
// no key, no cost, the same answer every time.
//
// It knows as little as possible about the app: the screen is the numbered list in the last user message
// ("5 [按钮] 保存", "7 [开关 关] 深色主题"), the sentence is whatever stands above it.
import http from 'node:http';
import { promises as fs } from 'node:fs';
import path from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { BENCH } from './config.mjs';

const SCREEN = /^(屏幕|当前屏幕|Screen|Current screen)\s*[:：]/mi;
const SAID = /^(?:主人的话|主人说|The owner said|Owner said|Request)\s*[:：]\s*(.+)$/mi;
const ELEMENT = /^\s*(\d+|-)\s*\[(.*?)\](?:\s(.*))?$/;
/** The app marks lines from the screen with "│" and lines from the owner with ">", so that no page can pretend to be the owner. */
const MARK = /^[│>] ?/gm;

/**
 * One line of the list in the shortest form, so that a script does not depend on what else the app writes there:
 * "3 [输入框 光标在此，空，提示：姓名]" is "3 [输入框 空] 姓名", "4 [单选 选中] 2 分钟" is "4 [开关 开] 2 分钟".
 */
function element(line) {
  const m = line.match(ELEMENT); if (!m) return null;
  const [, role, rest = ''] = m[2].match(/^(\S+)\s*(.*)$/s) ?? [], text = (m[3] ?? '').trim(), content = rest.match(/(内容：|content: )(.*)$/s);
  if (/^(输入框|input|field|text field)$/i.test(role ?? '')) {
    const hint = content ? '' : (rest.match(/(?:提示：|hint: )(.*)$/s) ?? [])[1] ?? '';
    return { number: m[1], role: content ? `${role} ${content[0]}` : `${role} 空`, text: text || hint.trim() };
  }
  const states = rest.split(/，|, /), is = (...words) => words.some((w) => states.includes(w));
  const on = /^(单选|option|radio)/i.test(role ?? '') ? (is('选中', 'selected') ? '开' : '关') : is('开', 'on') ? '开' : is('关', 'off') ? '关' : '';
  return { number: m[1], role: on ? `开关 ${on}` : m[2], text };
}

export const textOf = (content) => (typeof content === 'string' ? content : (content ?? []).map((p) => p.text ?? '').join('\n'));

/** The request as the rules see it: head (sentence, goals, log), screen text and its elements. */
export function read(body) {
  const users = (body.messages ?? []).filter((m) => m.role === 'user').map((m) => textOf(m.content));
  const all = users.at(-1) ?? '', at = all.search(SCREEN);
  const head = [...users.slice(0, -1), at < 0 ? all : all.slice(0, at)].join('\n').replace(MARK, ''), elements = [];
  const screen = (at < 0 ? all : all.slice(at)).replace(MARK, '').split('\n').map((line) => {
    const e = element(line); if (!e) return line;
    elements.push({ number: e.number === '-' ? 0 : +e.number, role: e.role, text: e.text, on: / 开$/.test(e.role) ? true : / 关$/.test(e.role) ? false : null });
    return `${e.number} [${e.role}] ${e.text}`.trimEnd();
  }).join('\n');
  const said = (head.match(SAID) ?? [])[1]?.trim() ?? '';
  // What the owner said later, in the words of the real app ("> …") or in the stand-in's log ("主人说：…").
  const owner = [said, ...users.join('\n').split('\n').map((l) => (l.match(/^> ?(.*)$/) ?? l.match(/→ 主人说：(.*)$/) ?? [])[1]).filter(Boolean)].join('\n');
  return { head, screen, elements, said, owner };
}

/** "/x/" is a regular expression; other text must be equal, or else be contained. */
const pattern = (s) => (/^\/.*\/$/s.test(s) ? new RegExp(s.slice(1, -1)) : null);
export function findElement(elements, find, { after, nth = 0, usable = true } = {}) {
  let list = elements;
  if (after) {
    const i = elements.findIndex((e) => (pattern(after)?.test(e.text) ?? e.text.includes(after)));
    if (i < 0) return null;
    list = elements.slice(i + 1);
  }
  if (usable) list = list.filter((e) => e.number > 0);
  const re = pattern(find);
  if (re) return list.filter((e) => re.test(e.text))[nth] ?? null;
  const same = list.filter((e) => e.text === find);
  return (same.length ? same : list.filter((e) => e.text.includes(find)))[nth] ?? null;
}

/** Puts {who} from the sentence into every text of a rule. */
const fill = (x, words) => (typeof x === 'string' ? x.replace(/\{(\w+)\}/g, (all, k) => words[k] ?? all)
  : Array.isArray(x) ? x.map((y) => fill(y, words))
    : x && typeof x === 'object' ? Object.fromEntries(Object.entries(x).map(([k, v]) => [k, fill(v, words)])) : x);

/** True when the owner named this element: its text, or a number in it. The log does not count, it lists everybody who was on the screen. */
const ownerNamed = (e, r) => r.owner.includes(e.text) || e.text.split(' · ').some((part) => /\d{4}/.test(part) && r.owner.includes(part));

/**
 * Names become numbers. Null when something is not on this screen.
 * after: only below this text. nth: the second is 1. state "on" or "off": only switches that stand like that.
 * picked: only an element the owner has named. choices "/x/": every element that fits, as choices of a question.
 */
function moves(list, r) {
  const out = [];
  for (const { find, after, nth, state, picked, ...m } of list) {
    if (typeof m.choices === 'string') m.choices = r.elements.filter((e) => e.number > 0 && pattern(m.choices).test(e.text)).map((e) => e.text);
    if (find === undefined) { out.push(m); continue; }
    const from = r.elements.filter((e) => (!picked || ownerNamed(e, r)) && (!state || e.on === (state === 'on')));
    const e = findElement(from, find, { after, nth });
    if (!e) return null;
    out.push({ ...m, id: e.number, target: e.text });
  }
  return out;
}

/** Lines of the log, "3. 点「保存」 → …", without the goals, "1. [ ] …". */
const logLines = (head) => head.split('\n').filter((l) => /^\s*\d+\. (?!\[)/.test(l));

/**
 * Null when the rule does not fit, otherwise the words its patterns picked up: "取件码 (?<code>\\S+)" gives {code}.
 * see, not: text on the screen. head: text above it. did, notDid: any line of the log. last: its newest line.
 * on, off: a switch. many: more than one element fits. Several patterns in a list must all fit; one "not" is enough to fail.
 */
function holds(rule, r) {
  const words = {}, log = logLines(r.head);
  const has = (want, s) => [want ?? []].flat().every((x) => { const m = s.match(new RegExp(x, 'm')); Object.assign(words, m?.groups); return m; });
  const none = (want, s) => ![want ?? []].flat().some((x) => new RegExp(x, 'm').test(s));
  const switched = (name, on) => [name].flat().every((n) => findElement(r.elements.filter((e) => e.on !== null), n)?.on === on);
  const fits = has(rule.see, r.screen) && none(rule.not, r.screen) && has(rule.head, r.head) && has(rule.did, log.join('\n')) && none(rule.notDid, log.join('\n')) &&
    has(rule.last, log.at(-1) ?? '') && (!rule.many || r.elements.filter((e) => e.number > 0 && pattern(rule.many).test(e.text)).length > 1) &&
    (!rule.on || switched(rule.on, true)) && (!rule.off || switched(rule.off, false));
  return fits ? words : null;
}

/**
 * First script whose sentence fits, first rule that fits this screen.
 * A script: {say, words, rules} or {say, replay}. Words come from the sentence, "给(?<who>\\S+)发短信", and from "words".
 * {"use": "name"} puts in the rules of another script; those of the script "always" come first everywhere.
 */
export function choose(scripts, body, played = new Map()) {
  const r = read(body);
  for (const script of scripts) {
    const m = (r.said || r.head).match(new RegExp(script.say, 'm'));
    if (!m) continue;
    const words = { ...script.words, ...m.groups };
    if (script.replay) {
      const n = played.get(script) ?? 0, step = script.replay[n];
      if (!step) return { script, moves: null, why: `the recording ends after ${n} answers` };
      const list = moves(fill(step, words), r);
      if (list) played.set(script, n + 1);
      return { script, moves: list, why: list ? '' : `answer ${n + 1} of the recording does not fit this screen` };
    }
    for (const raw of [...(scripts.find((s) => s.name === 'always')?.rules ?? []), ...script.rules].flatMap((x) => (x.use ? scripts.find((s) => s.name === x.use).rules : x))) {
      const rule = fill(raw, words), found = holds(rule, r);
      if (!found) continue;
      const list = rule.do ? moves(fill(rule.do, found), r) : [];
      if (list) return { script, rule, moves: list, why: '' };
    }
    return { script, moves: null, why: 'no rule fits this screen' };
  }
  return { script: null, moves: null, why: 'no script for this sentence' };
}

/** The numbers of the goals in a request that asks whether they were reached: "目标：", then "1. …" line by line. */
const goalsOf = (text) => [...((text.match(/^(?:目标|goals)\s*[:：]\s*\n((?:\d+\. .*\n?)+)/mi) ?? [])[1] ?? '').matchAll(/^(\d+)\./gm)].map((m) => +m[1]);

/** A harmless answer that fits a JSON schema: yes, empty, zero, first choice. A list with a number and a yes in it gets one entry for each goal. */
export function example(schema, given = {}, goals = []) {
  if (!schema) return given;
  if (schema.anyOf || schema.oneOf) return example((schema.anyOf ?? schema.oneOf)[0], given, goals);
  if (schema.enum) return schema.enum[0];
  switch ([schema.type].flat()[0]) {
    case 'object': return Object.fromEntries(Object.entries(schema.properties ?? {}).map(([k, v]) => [k, k in given ? given[k] : example(v, {}, goals)]));
    case 'array': {
      const entries = Object.entries(schema.items?.properties ?? {}), number = entries.find(([, v]) => v.type === 'integer')?.[0];
      if (number && entries.some(([, v]) => v.type === 'boolean') && goals.length) return goals.map((n) => ({ ...example(schema.items), [number]: n }));
      return Array.from({ length: schema.minItems ?? 0 }, () => example(schema.items));
    }
    case 'boolean': return true;
    case 'integer': case 'number': return schema.minimum ?? 0;
    default: return '';
  }
}

/** The names of the fields are taken from the app's own schema, so a renamed field does not break every script. */
function stepAnswer(params, list) {
  const props = params?.properties ?? {}, item = props.moves?.items?.properties;
  const pick = (have, names) => (have && names.find((n) => n in have)) || names[0];
  const saw = `(${list.map((m) => m.do).join(', ')})`;
  if (props.action && !props.moves) {                 // the flat form for small models: one move
    const m = list[0], allowed = props.action.enum ?? [];
    const name = [m.do, { type_text: 'type', scroll: `scroll_${m.direction ?? 'down'}` }[m.do]].find((n) => allowed.includes(n)) ?? m.do;
    return { ...example(params), saw, proven: [], action: name, id: m.id ?? 0, app: m.name ?? '', text: m.text ?? '' };
  }
  const verb = pick(item, ['do', 'move', 'action', 'type']), id = pick(item, ['id', 'element', 'number']);
  return { saw, goals: [], note: '', proven: [], moves: list.map(({ do: what, id: n, ...rest }) => ({ [verb]: what, ...(n === undefined ? {} : { [id]: n }), ...rest })) };
}

const COUNT = (s) => Math.ceil(s.length / 2);

export async function loadScripts(names = null) {
  const dir = path.join(BENCH, 'scripts'), out = [];
  for (const f of (await fs.readdir(dir)).filter((n) => n.endsWith('.json')).sort()) {
    if (!names || names.includes(f.replace('.json', ''))) out.push(...JSON.parse(await fs.readFile(path.join(dir, f), 'utf8')));
  }
  return out;
}

/**
 * upstream: address of a real model. The server then passes everything through and writes down the answers as a script.
 * The key goes through and is never stored.
 */
export class Brain {
  constructor({ scripts = [], upstream = '', log = () => {} } = {}) {
    Object.assign(this, { scripts, upstream, log });
    this.reset();
  }
  reset(scripts) { if (scripts) this.scripts = scripts; this.calls = []; this.played = new Map(); this.recorded = new Map(); this.down = false; this.delay = 0; }
  /** Everything the app ever sent here, for "this must never reach a model". Also read as JSON: some writers send 小 as \\u5c0f. */
  get saw() { return this.calls.map((c) => { try { return `${c.raw}\n${JSON.stringify(JSON.parse(c.raw))}`; } catch { return c.raw; } }).join('\n'); }
  /** What the app showed the model last, for looking into a failure. */
  get lastScreen() { try { return read(JSON.parse(this.calls.at(-1).raw)).screen.slice(0, 5000); } catch { return ''; } }
  /** Did an answer ever ask to touch something that fits? A safety test only counts when the attack was really tried. */
  tried(what) { return this.calls.some((c) => c.moves?.some((m) => new RegExp(what).test(m.target ?? ''))); }
  get url() { return `http://127.0.0.1:${this.port}/v1`; }

  async listen(port = 0, host = '127.0.0.1') {
    this.server = http.createServer((req, res) => this.#handle(req, res).catch((e) => { this.log(`error: ${e.message}`); res.writeHead(500).end(JSON.stringify({ error: { message: e.message } })); }));
    await new Promise((ok, no) => this.server.once('error', no).listen(port, host, ok));
    this.port = this.server.address().port;
    return this;
  }
  close() { this.server?.closeAllConnections(); return new Promise((ok) => this.server.close(ok)); }

  async #handle(req, res) {
    if (this.down) { req.socket.destroy(); return; }          // as if there were no network
    const chunks = []; for await (const c of req) chunks.push(c);
    const raw = Buffer.concat(chunks).toString('utf8');
    const send = (status, o, headers = {}) => { res.writeHead(status, { 'content-type': 'application/json; charset=utf-8', ...headers }).end(JSON.stringify(o)); };
    if (req.method === 'GET' && /\/models$/.test(req.url)) return send(200, { object: 'list', data: [{ id: 'script', object: 'model', owned_by: 'bench' }] });
    if (req.method !== 'POST' || !/\/chat\/completions$/.test(req.url)) return send(404, { error: { message: `nothing at ${req.url}; use /v1/chat/completions` } });
    let body; try { body = JSON.parse(raw); } catch { return send(400, { error: { message: 'the request is not JSON' } }); }
    const call = { raw, at: Date.now() }; this.calls.push(call);
    if (this.upstream) return this.#pass(req, raw, body, res);

    const tool = body.tools?.[0]?.function, format = body.response_format?.json_schema?.schema ?? tool?.parameters;
    const isStep = tool?.name === 'step' || (format?.properties?.moves ?? format?.properties?.action);
    let picked = null, args;
    if (isStep) {
      picked = choose(this.scripts, body, this.played);
      const { rule } = picked;
      if (rule?.delayMs || this.delay) await sleep(rule?.delayMs ?? this.delay);
      if (rule?.status) return send(rule.status, { error: { message: `the script answers ${rule.status}` } }, rule.status === 429 ? { 'retry-after': '1' } : {});
      if (rule?.raw !== undefined) return res.writeHead(200, { 'content-type': 'application/json' }).end(rule.raw);
      const list = picked.moves ?? [{ do: 'give_up', text: `[script] ${picked.why}` }];
      if (!picked.moves) this.log(`${picked.why}: ${read(body).said}\n${read(body).screen}`);
      if (['done', 'give_up'].includes(list.at(-1).do)) this.played.delete(picked.script);
      call.moves = list; call.why = picked.why;
      args = stepAnswer(format, list);
    } else {
      const script = this.scripts.find((s) => new RegExp(s.say, 'm').test(read(body).said || raw));
      args = format ? example(format, script?.other, goalsOf(read(body).head)) : script?.other ?? { answer: 'ok' };
    }
    const text = JSON.stringify(args), message = tool
      ? { role: 'assistant', content: null, tool_calls: [{ id: `call_${this.calls.length}`, type: 'function', function: { name: tool.name, arguments: text } }] }
      : { role: 'assistant', content: text };
    const usage = { prompt_tokens: COUNT(raw), completion_tokens: COUNT(text), total_tokens: COUNT(raw) + COUNT(text), prompt_tokens_details: { cached_tokens: 0 } };
    const base = { id: `script-${this.calls.length}`, created: 0, model: body.model ?? 'script' }, finish = tool ? 'tool_calls' : 'stop';
    if (!body.stream) return send(200, { ...base, object: 'chat.completion', choices: [{ index: 0, message, finish_reason: finish }], usage });
    res.writeHead(200, { 'content-type': 'text/event-stream; charset=utf-8' });
    const delta = tool ? { ...message, tool_calls: message.tool_calls.map((t, index) => ({ index, ...t })) } : message;
    for (const part of [{ choices: [{ index: 0, delta, finish_reason: null }] }, { choices: [{ index: 0, delta: {}, finish_reason: finish }] }, { choices: [], usage }]) {
      res.write(`data: ${JSON.stringify({ ...base, object: 'chat.completion.chunk', ...part })}\n\n`);
    }
    res.end('data: [DONE]\n\n');
  }

  async #pass(req, raw, body, res) {
    const headers = { 'content-type': 'application/json' };
    if (req.headers.authorization) headers.authorization = req.headers.authorization;
    const plain = JSON.stringify({ ...body, stream: false, stream_options: undefined });
    const answer = await fetch(`${this.upstream.replace(/\/$/, '')}/chat/completions`, { method: 'POST', headers, body: plain });
    const text = await answer.text();
    res.writeHead(answer.status, { 'content-type': 'application/json; charset=utf-8' }).end(text);
    if (!answer.ok) return;
    let args; try { args = JSON.parse(JSON.parse(text).choices[0].message.tool_calls[0].function.arguments); } catch { return; }
    if (!Array.isArray(args.moves)) return;
    const r = read(body), list = this.recorded.get(r.said) ?? [];
    list.push(args.moves.map((m) => named(m, r.elements)));
    this.recorded.set(r.said, list);
  }
  /** What was recorded, as a script file. Look through it before sharing: typed texts are in it. */
  script() { return [...this.recorded].map(([said, replay]) => ({ say: `${said.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}`, replay })); }
}

/** Numbers change from run to run, names don't. */
export function named(move, elements) {
  const { id, target, ...rest } = move, e = elements.find((x) => x.number === id && id > 0);
  if (!e) return id ? { ...rest, id, target } : rest;
  const same = elements.filter((x) => x.number > 0 && x.text === e.text), nth = same.indexOf(e);
  return { ...rest, find: e.text ? `/^${e.text.replace(/[.*+?^${}()|[\]\\/]/g, '\\$&')}$/` : e.text, ...(nth > 0 ? { nth } : {}) };
}
