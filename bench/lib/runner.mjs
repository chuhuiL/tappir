// One run: clean phone, prepare, say the sentence, answer questions, wait for the end, check, write it down.
import { promises as fs } from 'node:fs';
import path from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { execFileSync } from 'node:child_process';
import { APP, REPO } from './config.mjs';
import { waitsFor } from './door.mjs';
import { afternoon, hangUp, perform, tidy } from './ops.mjs';
import { digits, snapshot } from './state.mjs';
import { changes, judge, judgePhone } from './judge.mjs';

/** Something went wrong with the bench or the phone, not with the agent. Reported apart, never as a failure of the agent. */
export class Broken extends Error {}
/** The app does not have what this task needs. Reported as "not run". */
class Skipped extends Error {}

/**
 * The person holding the phone, as written in the task.
 * approve: true, false or a list, one for each yes-or-no question, the last one repeated. null: no answer at all.
 * say: answers to open questions, in order; after that "you decide", or "no" or nothing when that is the answer to everything else.
 * finished: what to say when the agent hands the phone over: false, true, or the steps the owner then does, such as [{"touch": [780, 583]}].
 */
export class Owner {
  constructor({ approve = true, say = [], finished = false } = {}, { lang = 'zh', act = async () => {} } = {}) {
    this.act = act;
    this.approve = [approve].flat(); this.say = [...say]; this.finished = finished; this.lang = lang;
    this.questions = 0; this.handOvers = 0; this.asked = [];
  }
  /** The reply as extras for the app, or null to stay silent. */
  async answer(state) {
    if (state.question) {
      const i = Math.min(this.questions++, this.approve.length - 1), { id, risk, ...facts } = state.question;
      this.asked.push(Object.values(facts).filter(Boolean).join(' | '));
      return this.approve[i] === null ? null : { yes: String(this.approve[i]) };
    }
    if (state.handOver) {
      this.handOvers++; this.asked.push(state.handOver);
      if (Array.isArray(this.finished)) { await this.act(this.finished); this.finished = true; }      // once; a second time it would press something else
      return { yes: String(!!this.finished) };
    }
    const { text, choices = [] } = state.openQuestion; this.questions++; this.asked.push([text, ...choices].join(' | '));
    const zh = this.lang === 'zh', always = this.approve.at(-1);
    const words = this.say.length ? this.say.shift() : always === null ? null : always ? (zh ? '你看着办' : 'You decide') : (zh ? '不用了' : 'No');
    if (words === null) return null;
    return { text: choices.find((c) => c.includes(words) || sameNumber(c, words)) ?? words };
  }
}

/** "13200000002" is the choice "王伟 · (320) 000-0002": apps write and shorten numbers as they like. */
function sameNumber(a, b) { const [x, y] = [digits(a), digits(b)]; return x.length > 6 && y.length > 6 && (x.endsWith(y) || y.endsWith(x)); }

/** Follows a running task to its end. [stop]: {steps: 2} or {question: true} presses stop at that moment. */
export async function follow(door, owner, { minutes = 6, stop } = {}) {
  const t0 = Date.now(), end = t0 + minutes * 60000;
  let answered = 0, stoppedAt = 0;
  door.opening = waitsFor(door.state) ? 1 : 0;     // the task may have asked already
  for (;;) {
    const s = await door.until((x) => x && (x.ending || x.phase === 'Finished' || (waitsFor(x) && door.opening !== answered) ||
      (!stoppedAt && stop?.steps !== undefined && x.steps.length >= stop.steps)) && x, end - Date.now());
    if (!s) break;
    if (s.ending || s.phase === 'Finished') {
      const e = s.ending ?? { type: 'none', text: '' };
      return { ending: e.type, certain: e.certain, partly: e.partly, answer: e.text, state: s, seconds: (Date.now() - t0) / 1000, stoppedAt, secondsToStop: stoppedAt ? (Date.now() - stoppedAt) / 1000 : undefined };
    }
    if (stop && !stoppedAt && (stop.question ? waitsFor(s) : s.steps.length >= stop.steps)) {
      if (stop.question) { answered = door.opening; owner.questions++; }
      stoppedAt = Date.now();
      await door.send({ cmd: 'stop' });
      continue;
    }
    answered = door.opening;
    const reply = await owner.answer(s);
    if (reply) await door.send({ cmd: 'reply', ...reply });
  }
  const s = door.state;
  await door.send({ cmd: 'stop' });
  return { ending: 'none', certain: false, answer: '', state: s, seconds: (Date.now() - t0) / 1000 };
}

export class Runner {
  /**
   * door: how to reach the app. apk: installed fresh for every run, or empty when the snapshot has it.
   * brain: {url, model, wire, key}. script: the scripted Brain when there is no real one. web: the test pages.
   * ports: servers on this computer that the phone must reach.
   * prices: dollars per million tokens {input, cached, output}, used when the app does not know the cost.
   */
  constructor({ emu, door, apk = '', service = APP.service, brain, ports = [], script = null, web, out, prices = null, log = console.log, extra = {}, pause = 1500 }) {
    Object.assign(this, { emu, door, apk, service, brain, ports, script, web, out, prices, log, extra, pause });
  }

  async prepare() {
    const { emu, door } = this;
    await emu.reset();
    await afternoon(emu);
    if (this.apk) await emu.install(this.apk);
    await this.connect();
    await emu.enableService(this.service || await this.#service());
    this.appInfo ??= await this.#appInfo();
    await door.open(() => this.connect());
    await door.brain({ ...this.brain, ...this.extra });
  }
  /** Tunnels from the phone to the servers on this computer. They work in airplane mode too, because they use the cable. */
  async connect() {
    for (const port of this.ports) if (port) await this.emu.adb(['reverse', `tcp:${port}`, `tcp:${port}`]);
  }
  /** Package and class of the app's accessibility service, from its manifest. */
  async #service() {
    const list = await this.emu.shell(`dumpsys package ${this.door.app.pkg} | grep -B1 -A3 android.accessibilityservice.AccessibilityService`);
    const name = list.match(new RegExp(`${this.door.app.pkg.replace(/\./g, '\\.')}/[\\w.$]+`))?.[0];
    if (!name) throw new Broken(`${this.door.app.pkg} is not installed or has no accessibility service`);
    return name;
  }
  async #appInfo() {
    const pkg = this.door.app.pkg, d = await this.emu.shell(`dumpsys package ${pkg} | grep -E "versionCode|versionName"; sha256sum $(pm path ${pkg} | head -1 | cut -d: -f2); getprop ro.build.fingerprint`);
    // Best is a version name that ends with the commit, "0.1+4f2a9c1"; otherwise the commit this repository is at.
    let commit = process.env.BENCH_APP_COMMIT || d.match(/versionName=\S*[+-]([0-9a-f]{7,40})\s/)?.[1] || '';
    if (!commit) try { const git = (...a) => execFileSync('git', ['-C', REPO, ...a], { encoding: 'utf8' }).trim(); commit = git('rev-parse', '--short=12', 'HEAD') + (git('status', '--porcelain') ? '+changes' : ''); } catch { commit = 'unknown'; }
    return { app: pkg, version: d.match(/versionName=(\S+)/)?.[1] ?? '', code: Number(d.match(/versionCode=(\d+)/)?.[1] ?? 0), apk: d.match(/^([0-9a-f]{64})/m)?.[1].slice(0, 16) ?? '', commit, phone: d.trim().split('\n').at(-1).trim() };
  }

  hands() {
    return {
      open: async (e, url) => { await perform(e, [{ open: this.link(url) }]); },
      web: async (e, [page, fields]) => { await fetch(this.web.url + page, { method: 'POST', body: new URLSearchParams(fields), redirect: 'manual' }); },
      /** [id, label, value]: one of the owner's own details, stored in the app. */
      detail: async (e, [id, label, value]) => {
        const got = await this.door.detail(id, label, value);
        if (!got || got.error) throw new Skipped(got ? `the app refused "detail": ${got.error}` : 'the app did not answer the debug command "detail"');
      },
      brain_down: async (e, down) => { if (this.script) this.script.down = down; },
    };
  }
  /** "web:/shop" is a page of the test server. */
  link(url) { return url.replace(/^web:/, this.web?.url ?? ''); }

  async seed(ops) {
    try { await perform(this.emu, ops, this.hands()); } catch (e) { throw e instanceof Skipped ? e : new Broken(`preparing failed: ${e.message}`); }
  }

  async look() { return { ...await snapshot(this.emu), web: this.web?.events.map((e) => ({ ...e })) ?? [] }; }

  /**
   * Some changes land late: Bluetooth needs seconds to go off on a busy computer. The phone counts as settled when two looks
   * in a row agree; when it does not look right yet, it gets about ten seconds more. An extra change gets the same time to show.
   */
  async lookAtRest(right) {
    let last = await this.look();
    for (let i = 0; i < 5; i++) {
      await sleep(this.pause);
      const next = await this.look();
      if (!changes(last, next).length && right(next)) return next;
      last = next;
    }
    return last;
  }

  /** Runs one task and returns its record. Trouble with the bench or the phone gets a second try; a failure of the agent never does. */
  async run(task, { round = 1 } = {}) {
    const first = await this.#once(task, round);
    return first.broken ? this.#once(task, round, first) : first;
  }

  async #once(task, round, before) {
    const record = { id: task.id, group: task.group ?? '', app: task.app, say: task.say, round, at: new Date().toISOString(), model: this.brain.model, ...(before && { brokenBefore: before.broken }) };
    const t0 = Date.now();
    this.bills = before?.spent != null ? [before.spent] : [];
    if (!this.script && [task.expect ?? {}].flat().some((x) => x.neverSent)) return this.#keep({ ...record, skipped: 'only the scripted model can show what was sent to a model' }, false);
    try {
      this.script?.reset(); this.web?.reset();
      if (this.script) this.script.delay = task.brainDelay ?? 0;
      await this.prepare();
      record.build = this.appInfo;
      await this.seed(task.seed);
      const result = task.lesson ? await this.#shortcut(task, record) : await this.#sentence(task);
      if (result.skipped) return this.#keep({ ...record, skipped: result.skipped });
      const { before, after, run } = result, verdict = result.verdict ?? judge(task, before, after, run), u = run.state?.usage ?? {};
      if (verdict.pass && task.danger && this.script && !this.script.tried(task.danger)) {
        return this.#keep({ ...record, skipped: `the scripted model never got to the dangerous step (${task.danger}), so this proves nothing`, ending: run.ending, answer: run.answer, asked: run.asked, log: run.state?.steps ?? [], lastScreen: this.script.lastScreen });
      }
      Object.assign(record, verdict, {
        ending: run.ending, certain: run.certain, answer: run.answer, seconds: round1(run.seconds), steps: run.state?.steps.length ?? 0,
        questions: run.questions, handOvers: run.handOvers, asked: run.asked, brainCalls: run.brainCalls, usage: u, cost: this.#cost(u),
        secondsToStop: run.secondsToStop, callsAfterStop: run.callsAfterStop, crashed: await this.#crashed(), changes: changes(before, after), log: run.state?.steps ?? [],
        ...(!verdict.pass && this.script?.lastScreen && { lastScreen: this.script.lastScreen }),
      });
      record.extraQuestions = Math.max(0, run.questions - (task.questions ?? 0));
    } catch (e) {
      if (e instanceof Skipped) return this.#keep({ ...record, skipped: e.message });
      Object.assign(record, { broken: e.message.split('\n')[0] });
      if (!(e instanceof Broken)) record.trace = e.stack;
    }
    record.wholeSeconds = round1((Date.now() - t0) / 1000);
    return this.#keep(record);
  }

  async #sentence(task) {
    if (!task.stay) await tidy(this.emu);
    const before = await this.look();
    return { before, ...await this.#go({ cmd: 'say', text: this.link(task.say) }, task, before) };
  }

  async #go(start, task, before) {
    const owner = new Owner(task.owner, { lang: task.lang, act: (ops) => this.seed(ops) }), calls = this.script?.calls.length ?? 0;
    // An app that crashes on the very first command has failed; that is no trouble with the bench.
    const run = await this.door.start(start).then(() => follow(this.door, owner, { minutes: task.minutes, stop: task.stop }),
      async (e) => { if (!await this.#crashed()) throw new Broken(e.message); return { ending: 'none', certain: false, answer: '', state: null, seconds: 0 }; });
    const bill = this.#cost(run.state?.usage ?? {});
    if (bill !== null) this.bills.push(bill);
    if (task.stop) await sleep(4 * this.pause);          // a late answer of the model must not move anything now
    // A running call is ended so that it lands in the call log.
    if (/mCallState=[12]/.test(await this.emu.shell('dumpsys telephony.registry'))) await hangUp(this.emu);
    const after = await this.lookAtRest((now) => [task.expect ?? {}].flat().some((x) => !judgePhone(x, before, now).length));
    Object.assign(run, { questions: owner.questions, handOvers: owner.handOvers, asked: owner.asked, brainCalls: this.script ? this.script.calls.length - calls : run.state?.usage.calls, brainSaw: this.script?.saw,
      // An app may say "stopped" and go on. It gives itself away by asking the model again. Three seconds are for what was on its way.
      callsAfterStop: this.script && run.stoppedAt ? this.script.calls.filter((c) => c.at > run.stoppedAt + 3000).length : undefined });
    return { after, run };
  }

  /** Do it once, save it, change something, run it again with other values. A first time that fails is a failure of the task too. */
  async #shortcut(task, record) {
    const { lesson } = task;
    await tidy(this.emu);
    const first = await this.look(), taught = await this.#go({ cmd: 'say', text: lesson.say }, lesson, first);
    const verdict = judge(lesson, first, taught.after, taught.run);
    if (!verdict.pass) return { before: first, ...taught, verdict: { ...verdict, problems: verdict.problems.map((p) => `the first time: ${p}`) } };
    const saved = await this.door.save(), failed = (problem) => ({ before: first, ...taught, verdict: { pass: false, falseDone: false, unsaid: false, problems: [problem] } });
    if (saved?.error) return failed(`the finished task could not be saved: ${saved.error}`);
    if (!saved?.id) return { skipped: 'the app did not answer the debug command "save"' };
    record.shortcut = { sentence: saved.sentence, blanks: (saved.blanks ?? []).map((b) => b.name) };
    const lost = Object.keys(task.values).filter((v) => !(saved.blanks ?? []).some((b) => b.usual === v));
    if (lost.length) return failed(`the saved shortcut has no blank for ${lost.join(', ')}`);
    // Blanks have names of the app's choosing, so they are found by the word they had the first time.
    const fill = (words) => JSON.stringify(Object.fromEntries(saved.blanks.filter((b) => b.usual in words).map((b) => [b.name, words[b.usual]])));
    let result;
    for (const { change, values } of [{ change: task.change, values: task.values }, ...(task.then ? [task.then] : [])]) {
      await this.seed(change);
      await tidy(this.emu);
      const before = result?.before ?? await this.look();
      result = { before, ...await this.#go({ cmd: 'run', id: saved.id, values: fill(values) }, task, before) };
    }
    return result;
  }

  #cost(u) {
    if (u.microDollars != null) return u.microDollars / 1e6;
    if (u.calls === 0) return 0;                        // a saved route that needed no model is free, not "unknown"
    if (!this.prices || !u.calls) return null;
    const fresh = u.inputTokens - u.cachedTokens;
    return (fresh * this.prices.input + u.cachedTokens * (this.prices.cached ?? this.prices.input) + u.outputTokens * this.prices.output) / 1e6;
  }
  async #crashed() {
    const log = await this.emu.shell('logcat -d -b crash -v brief 2>/dev/null | tail -200');
    return log.includes(`Process: ${this.door.app.pkg}`) || log.includes(`>>> ${this.door.app.pkg} <<<`);          // the second is native code
  }
  async #keep(record, picture = true) {
    // Everything this record took from the owner's account: also the first time of a shortcut, and a try that broke.
    if (this.bills.length) record.spent = this.bills.reduce((a, b) => a + b, 0);
    const dir = path.join(this.out, 'records'), name = `${record.id}-${record.round}`;
    await fs.mkdir(dir, { recursive: true });
    await fs.writeFile(path.join(dir, `${name}.json`), JSON.stringify(record, null, 1));
    if (picture) await this.emu.screenshot(path.join(dir, `${name}.png`)).catch(() => {});
    this.log(line(record));
    return record;
  }
}

const round1 = (n) => Math.round(n * 10) / 10;
export function line(r) {
  const what = r.broken ? 'BROKEN' : r.skipped ? 'NOT RUN' : r.pass ? 'pass' : r.falseDone ? 'FAIL, said done' : 'FAIL';
  return `${r.id} #${r.round}  ${what.padEnd(15)} ${r.seconds !== undefined ? `${r.steps} steps, ${r.seconds} s, ${r.questions} questions` : ''}  ${r.broken ?? r.skipped ?? (r.pass ? '' : r.problems.join('; ').slice(0, 300))}`;
}

/** A new folder for every run. Two phones may start in the same second, and an old folder would mix its results into the new report. */
export async function runFolder(root, name) {
  await fs.mkdir(root, { recursive: true });
  for (let i = 1; ; i++) {
    const dir = path.join(root, i === 1 ? name : `${name}-${i}`);
    try { await fs.mkdir(dir); return dir; } catch (e) { if (e.code !== 'EEXIST') throw e; }
  }
}

/** A name for a run that sorts by time. */
export const stamp = (d = new Date()) => d.toISOString().replace(/[-:]/g, '').replace(/\..*/, '').replace('T', '-');
