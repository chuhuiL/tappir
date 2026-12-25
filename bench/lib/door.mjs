// The way into the app under test: debug-only broadcasts in, its state as JSON in logcat out.
// The commands and the shape of the answers are written down in bench/README.md.
import { spawn } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';
import { ADB, APP } from './config.mjs';
import { q } from './ops.mjs';

/** Log entries are cut at about 4,000 bytes, so a long state arrives in pieces. */
export class Joiner {
  #part = '';
  /** One log line in; the finished object or null out. */
  push(line) {
    const whole = parse(this.#part + line);
    if (whole) { this.#part = ''; return whole; }
    const alone = this.#part && line.startsWith('{') ? parse(line) : null;
    if (alone && ('phase' in alone || 'saved' in alone)) { this.#part = ''; return alone; }   // the rest of the older one was lost
    if (this.#part || line.startsWith('{')) this.#part += line;
    if (this.#part.length > 4e6) this.#part = '';
    return null;
  }
}
function parse(s) { if (!s.endsWith('}')) return null; try { return JSON.parse(s); } catch { return null; } }

const last = (s) => String(s ?? '').split(/[.$]/).at(-1);

/** The parts of AgentState the bench uses, whatever JSON writer the app chose. */
export function tidyState(o) {
  const e = o.ending, u = o.usage ?? {}, type = last(e?.type ?? e?.kind ?? (typeof e === 'string' ? e : '')).toLowerCase();
  return {
    phase: last(o.phase), taskId: o.taskId ?? null, said: o.said ?? '', now: o.now ?? '',
    steps: Array.isArray(o.steps) ? o.steps : [],
    question: o.question ?? null, openQuestion: o.openQuestion ?? null, handOver: o.handOver ?? null,
    ending: e ? { type: type === 'notdone' ? 'notdone' : type === 'stopped' ? 'stopped' : type === 'done' ? 'done' : type, text: e.text ?? '', certain: e.certain !== false, partly: !!e.partly } : null,
    usage: { calls: u.calls ?? 0, inputTokens: u.inputTokens ?? 0, cachedTokens: u.cachedTokens ?? 0, outputTokens: u.outputTokens ?? 0, microDollars: u.microDollars ?? null },
    replaying: !!o.replaying, canSave: !!o.canSave,
  };
}

/** What the app waits for, or an empty text. */
export const waitsFor = (s) => (s?.question ? `question ${s.question.id ?? s.question.action}` : s?.openQuestion ? `open ${s.openQuestion.text}` : s?.handOver ? `hand over ${s.handOver}` : '');

export class Door {
  constructor(emu, app = APP) {
    this.emu = emu; this.app = app; this.state = null; this.heard = 0; this.saved = null; this.opening = 0; this.waiting = new Set();
  }

  /** Starts listening. Call it again after the phone was reset. [again] is called when the line broke and is back. */
  async open(again = async () => {}) {
    this.close();
    this.state = null; this.saved = null; this.again = again;
    this.#listen();
    process.once('exit', this.#end);
    await sleep(300);
  }
  #listen() {
    const joiner = new Joiner(), args = ['-s', this.emu.serial, 'logcat', '-T', '1', '-v', 'raw', '-s', `${this.app.tag}:V`];
    const p = this.log = spawn(ADB, args, { windowsHide: true, stdio: ['ignore', 'pipe', 'ignore'] });
    let rest = '';
    p.stdout.setEncoding('utf8');
    p.stdout.on('data', (d) => {
      const all = (rest + d).split('\n'); rest = all.pop();
      for (const line of all) {
        const o = joiner.push(line.replace(/\r$/, ''));
        if (o) this.hear(o);
      }
    });
    // Ends by itself when some other program restarts the adb server.
    p.once('exit', async () => {
      await sleep(1000);
      if (this.log !== p) return;
      await this.again().catch(() => {});
      if (this.log === p) this.#listen();
    });
  }
  #end = () => this.log?.kill();
  close() { this.#end(); process.off('exit', this.#end); this.log = null; }

  /** One answer of the app. [opening] counts questions and hand-overs, so that the same words asked twice are two questions. */
  hear(o) {
    this.heard = Date.now();
    if (o.saved) this.saved = o.saved;
    else if ('phase' in o) {
      const state = tidyState(o), now = waitsFor(state);
      if (now && now !== waitsFor(this.state)) this.opening++;
      this.state = state;
    }
    for (const wake of this.waiting) wake();
  }

  /** Every extra is a string: {cmd: "say", text: "…"}. */
  async send(extras) {
    const x = Object.entries(extras).map(([k, v]) => `--es ${k} ${q(v)}`).join(' ');
    const line = `am broadcast -f 32 -a ${this.app.action} -p ${this.app.pkg} ${x}`;          // 32: also when the app was never opened
    // Through standard input, because the arguments of a program can be read by every other program, and one of them is the key.
    const out = await this.emu.adb(['shell'], { input: `${line}; exit\n` }).then((r) => r.stdout, () => '');
    if (!/Broadcast completed/.test(out)) throw new Error(`the broadcast "${extras.cmd}" did not reach the phone`);
  }

  /** The value of [look] as soon as it is there, or null after [ms]. Asks for the state when the app is silent. */
  async until(look, ms) {
    const end = Date.now() + ms;
    for (;;) {
      const v = look(this.state);
      if (v) return v;
      const left = end - Date.now();
      if (left <= 0) return null;
      let wake; const news = new Promise((ok) => { wake = ok; this.waiting.add(wake); });
      const heard = this.heard;
      await Promise.race([news, sleep(Math.min(left, 4000), null, { ref: false })]);
      this.waiting.delete(wake);
      if (this.heard === heard && Date.now() < end) await this.send({ cmd: 'state' }).catch(() => {});
    }
  }

  brain({ url, model, wire = 'ChatCompletions', key = '', ...more }) { return this.send({ cmd: 'brain', url, model, wire, key, ...more }); }

  /** Starts a sentence or a shortcut and waits until the app shows the new task. */
  async start(extras) {
    const old = this.state?.taskId ?? null;
    await this.send(extras);
    const s = await this.until((x) => x && x.taskId && x.taskId !== old && x, 15000);
    if (!s) throw new Error(this.state ? `the app did not start the task (phase ${this.state.phase})` : 'the app does not answer; is it a debug build, and is its accessibility service on?');
    return s;
  }

  /** The finished task as a shortcut. Null when the app does not know the command. */
  save() { return this.#saves({ cmd: 'save' }); }
  detail(id, label, value) { return this.#saves({ cmd: 'detail', id, label, value }); }
  async #saves(extras) {
    this.saved = null;
    await this.send(extras);
    return this.until(() => this.saved, 8000);
  }
}
