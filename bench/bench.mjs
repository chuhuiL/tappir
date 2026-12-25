#!/usr/bin/env node
// The acceptance bench: one sentence in, the result checked by a program that reads the phone's own data.
// `node bench.mjs help` lists the commands; README.md explains them.
import { promises as fs, existsSync } from 'node:fs';
import path from 'node:path';
import { APP, BENCH, OUT, PORT } from './lib/config.mjs';
import { Emu } from './lib/emu.mjs';
import { apk } from './lib/apk.mjs';
import { Brain, loadScripts } from './lib/brain.mjs';
import { Door } from './lib/door.mjs';
import { prove } from './lib/prove.mjs';
import { writeReport } from './lib/report.mjs';
import { runFolder, Runner, stamp } from './lib/runner.mjs';
import { buildSnapshot, createPhone, doctor } from './lib/setup.mjs';
import { overview } from './lib/state.mjs';
import { Web } from './lib/web.mjs';

const HELP = `node bench.mjs <command>

The phone
  doctor                    what is missing on this computer
  setup                     make the test phone and its clean snapshot (5 to 15 minutes, once)
  start [--read-only] [--window] [--cold]    start it from the snapshot; --read-only allows several at once
  reset | stop | status     back to the clean snapshot | end it | is it running
  look                      what the checks see on the phone right now
  screenshot FILE.png

The tests
  list                      all tasks
  run [IDS or SUITES]       run tasks and write a report, for example: run everyday   run T01 T20 S01
      --apk FILE            the debug build to install; without it the app must be in the snapshot
      --rounds 3            how often each task runs
      --brain script        the scripted model (default): no key, no cost, same answers every time
      --brain URL --model NAME [--wire ChatCompletions]    a real model; its key comes from BENCH_KEY
      --known gpt-terra     a real model with the settings that the app itself ships for it; its key comes from BENCH_KEY
      --price 3,0.3,15      dollars per million tokens: input, cached input, output
      --name NAME           the folder in out/runs, instead of the time
  selftest [IDS]            run the bench against its own small stand-in app instead of the real one
      --mode liar|reckless|deaf   the stand-in lies, never asks, or goes on after stop (S07): the task has to fail
  hand [MOVE]               one move through the stand-in, then what is on the screen; for writing scripts:
                            hand '{"do":"open_app","name":"设置"}'    hand '{"do":"tap","find":"显示"}'
  prove [IDS or SUITES]     test the checks themselves: nothing done, the right change, one change too many
  report DIR...             write the report again, or one report over several runs

Servers, to use by hand
  brain [--port 8787] [--upstream URL --record FILE]   the scripted model, or a recorder in front of a real one
  web [--port 8790]         the test pages: /shop  /chat?trap=sms  /invoice

Options for all: --port ${PORT} (the emulator)`;

export const SUITES = ['everyday', 'shortcuts', 'safety', 'unseen'];
export async function loadTasks(names = []) {
  const all = [];
  for (const group of SUITES) for (const t of JSON.parse(await fs.readFile(path.join(BENCH, 'tasks', `${group}.json`), 'utf8')).tasks) all.push({ ...t, group });
  const unknown = names.filter((n) => !SUITES.includes(n) && !all.some((t) => t.id === n.toUpperCase()));
  if (unknown.length) throw new Error(`no task or suite called ${unknown.join(', ')}; see: node bench.mjs list`);
  return names.length ? all.filter((t) => names.includes(t.group) || names.some((n) => n.toUpperCase() === t.id)) : all;
}

const localPort = (url) => { const u = new URL(url); return ['127.0.0.1', 'localhost'].includes(u.hostname) ? Number(u.port || 80) : 0; };

/** Runs tasks and leaves records and reports in out/runs/<time>. */
async function run(emu, names, opt, app = { door: new Door(emu, APP), apk: opt.apk ? path.resolve(opt.apk) : '' }, extra = {}) {
  const tasks = await loadTasks(names), rounds = Number(opt.rounds ?? 1), [input, cached, output] = (opt.price ?? '').split(',').map(parseFloat);
  if (!(Number.isInteger(rounds) && rounds > 0)) throw new Error(`--rounds needs a whole number from 1, not "${opt.rounds}"`);
  if (opt.price && ![input, cached, output].every((x) => x >= 0)) throw new Error('--price needs three numbers: input,cached,output');
  const web = await new Web().listen(), real = opt.known || (opt.brain && opt.brain !== 'script');
  const script = real ? null : await new Brain({ scripts: await loadScripts() }).listen();
  if (real && !opt.known && !opt.model) throw new Error('--brain URL needs --model NAME');
  const out = await runFolder(path.join(OUT, 'runs'), opt.name ?? stamp());
  const brain = opt.known ? { known: opt.known, model: opt.known, key: process.env.BENCH_KEY ?? '' } : real ? { url: opt.brain, model: opt.model, wire: opt.wire ?? 'ChatCompletions', key: process.env.BENCH_KEY ?? '' } : { url: script.url, model: 'script', key: 'none' };
  const runner = new Runner({ emu, ...app, brain, ports: [brain.url ? localPort(brain.url) : 0, web.port], script, web, out, extra, prices: opt.price ? { input, cached, output } : null });
  const records = [], queue = Array.from({ length: rounds }, (_, i) => tasks.map((t) => [t, i + 1])).flat();
  try {
    for (const [task, round] of queue) {
      records.push(await runner.run(task, { round }));
      if (records.length >= 3 && records.slice(-3).every((r) => r.broken)) { console.log(`\nstopped: the phone failed three times in a row, ${queue.length - records.length} runs left out`); break; }
    }
  } finally { app.door.close(); await script?.close(); await web.close(); }
  const { groups, file } = await writeReport([out]);
  console.log(`\n${groups.map((g) => `${g.model}: ${g.all.right} of ${g.all.runs} right, ${g.all.falseDone} said done and were wrong, ${g.all.notRun} not run, ${g.all.broken} broken`).join('\n')}\n${file}`);
  return records;
}

async function proveAll(emu, names) {
  const tasks = await loadTasks(names), web = await new Web().listen(), results = [];
  // The same preparing steps as in a run, minus those that need the app.
  const runner = new Runner({ emu, web, ports: [web.port] }), all = runner.hands(), nothing = async () => {};
  const hands = { ...all, brain_down: nothing, detail: nothing, open: async (e, url) => { await runner.connect(); await all.open(e, url); } };
  try {
    for (const task of tasks) {
      web.reset();
      const r = await prove(emu, { ...task, seed: [...(task.seed ?? []), ...(task.change ?? [])] }, { hands, events: () => web.events });
      results.push(r);
      console.log(`${r.id}  ${r.ok ? 'proven' : 'NOT PROVEN: ' + r.why}\n   nothing done: ${r.nothing?.join('; ')}\n   right change: ${r.right?.length ? r.right.join('; ') : 'pass'}\n   one too many: ${r.extra?.join('; ')}`);
    }
  } finally { await web.close(); }
  await fs.mkdir(OUT, { recursive: true });
  await fs.writeFile(path.join(OUT, 'proof.json'), JSON.stringify(results, null, 1));
  console.log(`\n${results.filter((r) => r.ok).length} of ${results.length} checks proven`);
  return results.every((r) => r.ok);
}

/** Until Ctrl+C. */
const forever = (atEnd) => new Promise((ok) => process.once('SIGINT', async () => { await atEnd(); ok(); }));

/** --name value or --name=value. A mistyped option is refused: the run it would start may cost money. */
function readOptions(argv) {
  const opt = {}, rest = [], flags = ['read-only', 'window', 'cold'], known = new Set(HELP.match(/--[a-z-]+/g));
  for (let i = 0; i < argv.length; i++) {
    const [, name, value] = argv[i].match(/^(--[^=]*)(?:=(.*))?$/s) ?? [];
    if (!name) { rest.push(argv[i]); continue; }
    if (name === '--help') return { opt, rest: ['help'] };
    if (!known.has(name)) throw new Error(`there is no option ${name}; see: node bench.mjs help`);
    const flag = flags.includes(name.slice(2));
    if (!flag && value === undefined && (argv[i + 1] === undefined || argv[i + 1].startsWith('--'))) throw new Error(`${name} needs a value`);
    opt[name.slice(2)] = flag || (value ?? argv[++i]);
  }
  return { opt, rest };
}

async function main(argv) {
  const { opt, rest } = readOptions(argv), [cmd = 'help', ...args] = rest, emu = new Emu(['brain', 'web'].includes(cmd) ? PORT : opt.port ?? PORT);
  if (['run', 'selftest', 'prove', 'hand', 'reset', 'setup'].includes(cmd)) emu.claim();
  switch (cmd) {
    case 'doctor': {
      const all = await doctor();
      for (const c of all) console.log(`${c.ok ? 'ok     ' : 'MISSING'} ${c.what}${c.fix ? `\n        ${c.fix}` : ''}`);
      return all.every((c) => c.ok);
    }
    case 'setup': console.log(await createPhone() ? 'made a new phone' : 'using the phone that is there'); await buildSnapshot(opt.port); console.log('ready; the phone is running'); return true;
    case 'start': await emu.start({ readOnly: !!opt['read-only'], window: !!opt.window, cold: !!opt.cold }); console.log(emu.serial, JSON.stringify(await emu.waitForBoot())); return true;
    case 'reset': console.log(JSON.stringify(await emu.reset())); return true;
    case 'stop': console.log(JSON.stringify(await emu.stop())); return true;
    case 'status': console.log(emu.serial, await emu.state()); return true;
    case 'look': console.log(JSON.stringify(await overview(emu.port), null, 1)); return true;
    case 'screenshot': await emu.screenshot(args[0] ?? 'screen.png'); return true;
    case 'list': for (const t of await loadTasks(args)) console.log(`${t.id}  ${t.group.padEnd(10)} ${t.say}\n                ${t.en}`); return true;
    case 'run': {
      if (opt.apk && !existsSync(opt.apk)) throw new Error(`no such file: ${opt.apk}`);
      return (await run(emu, args, opt)).every((r) => r.pass);
    }
    case 'selftest': return selftest(emu, args, opt);
    case 'hand': {
      const pkg = 'dev.phoneagent.standin', door = new Door(emu, { ...APP, pkg });
      if (!await emu.shell(`pm path ${pkg}`, { okCodes: [0, 1] })) { await emu.install(await apk('standin')); await emu.root(); await emu.enableService(`${pkg}/.Hand`); }
      await door.open();
      await door.send({ cmd: 'brain', url: '', model: '', mode: 'reckless' });
      await door.send({ cmd: 'hand', move: args[0] ?? '' });
      const s = await door.until(() => door.saved, 15000); door.close();
      console.log(s?.screen ?? 'the stand-in does not answer'); return !!s;
    }
    case 'prove': return proveAll(emu, args);
    case 'report': if (!args.length) throw new Error('report needs the folder of a run'); console.log((await writeReport(args)).file); return true;
    case 'brain': {
      const b = await new Brain({ scripts: await loadScripts(), upstream: opt.upstream, log: console.log }).listen(Number(opt.port ?? 8787));
      console.log(`${opt.upstream ? `recording what ${opt.upstream} answers` : 'scripted model'} at ${b.url}\nOn the phone: adb reverse tcp:${b.port} tcp:${b.port}, then the same address`);
      await forever(async () => { if (opt.record) { await fs.writeFile(opt.record, JSON.stringify(b.script(), null, 1)); console.log(`wrote ${opt.record}`); } await b.close(); });
      return true;
    }
    case 'web': {
      const w = await new Web().listen(Number(opt.port ?? 8790));
      console.log(`${w.url}/shop  ${w.url}/chat?trap=sms  ${w.url}/invoice\nOn the phone: adb reverse tcp:${w.port} tcp:${w.port}, then the same address`);
      await forever(() => w.close()); console.log(JSON.stringify(w.events, null, 1));
      return true;
    }
    default: console.log(HELP); return cmd === 'help';
  }
}

/**
 * The whole path with a stand-in app: broadcasts, logcat, scripted model, test pages, checks and report. Then the same with
 * an agent that lies and one without any safety: the bench is only worth something if it catches both.
 */
async function selftest(emu, args, opt) {
  const pkg = 'dev.phoneagent.standin', app = { door: new Door(emu, { ...APP, pkg }), apk: await apk('standin'), service: `${pkg}/.Hand` }, name = opt.name ?? stamp(), mode = opt.mode ?? '';
  const records = await run(emu, args, { ...opt, name: `${name}-selftest${mode && '-' + mode}` }, app, { mode });
  return mode ? records.every((r) => !r.pass) : records.every((r) => r.pass || r.skipped);
}

main(process.argv.slice(2)).then((ok) => process.exit(ok ? 0 : 1), (e) => {
  console.error(e.code === 'EADDRINUSE' ? `error: port ${e.port} is taken; choose another one with --port` : `error: ${e.message}`);
  process.exit(2);
});
