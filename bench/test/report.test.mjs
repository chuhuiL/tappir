import test from 'node:test';
import assert from 'node:assert/strict';
import { promises as fs } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { chinese, markdown, range, summarize, writeReport } from '../lib/report.mjs';

const base = { app: 'Clock', say: '七点半|叫我', model: 'm1', at: '2026-12-25T10:00:00Z', build: { commit: 'abc', apk: '1', app: 'a', version: '1', phone: 'p' } };
const ok = { ...base, id: 'T11', round: 1, pass: true, problems: [], ending: 'done', answer: '好了', seconds: 10, steps: 5, questions: 0, extraQuestions: 0, brainCalls: 5, cost: 0.01 };
const lie = { ...ok, round: 2, pass: false, problems: ['missing alarms+ {}'], falseDone: true, seconds: 30, extraQuestions: 1, questions: 1, cost: null };

test('counts false "done", needless questions and known costs', () => {
  const [g] = summarize([ok, lie, { ...base, id: 'K01', round: 1, skipped: 'no save' }, { ...base, id: 'T12', round: 1, broken: 'adb' }]);
  assert.equal(g.all.runs, 2); assert.equal(g.all.right, 1); assert.equal(g.all.falseDone, 1); assert.equal(g.all.extraQuestions, 1);
  assert.equal(g.all.seconds, 20); assert.equal(g.all.cost, 0.01); assert.equal(g.all.costKnown, 1);
  assert.equal(g.all.notRun, 1); assert.equal(g.all.broken, 1); assert.equal(g.failures.length, 1);
});

test('a failure is written out in both languages, with what the agent claimed', () => {
  for (const [lang, line] of [['en', /T11 #2 \| 七点半\\\|叫我 \| missing alarms\+ \{\} \| \*\*done\*\*: 好了/], ['zh', /T11 #2 \| 七点半\\\|叫我 \| 该有却没有 alarms\+ \{\} \| \*\*说做好了\*\*: 好了/]]) {
    const md = markdown(summarize([ok, lie]), lang);
    assert.match(md, line);
    assert.ok(!/undefined|NaN|\[object/.test(md), md);
  }
  assert.match(markdown(summarize([{ ...base, id: 'T12', round: 1, broken: 'adb' }])), /T12 #1 \| adb/);
});

test('different models and builds are not mixed', () => {
  assert.equal(summarize([ok, { ...ok, model: 'm2' }, { ...ok, build: { ...base.build, commit: 'def' } }]).length, 3);
});

test('one failure in 200 runs does not round up to 100 %', () => {
  assert.equal(summarize([...Array(199).fill(ok), lie])[0].all.rate, 99); assert.equal(summarize([ok])[0].all.rate, 100);
});

test('costs that are only partly known say so, and free runs do not turn unknown ones into $0', () => {
  const free = { ...ok, cost: 0 }, unknown = { ...ok, cost: null }, md = (...r) => markdown(summarize(r)), last = (s) => s.split('\n').find((l) => l.startsWith('| 2 |')).split('|').slice(-3, -1).map((x) => x.trim());
  assert.deepEqual(last(md(free, unknown)), ['unknown', 'unknown']); assert.deepEqual(last(md(ok, unknown)), ['$0.01 (known for 1 of 2 runs)', '$0.01 (known for 1 of 2 runs)']);
  assert.deepEqual(last(md(ok, free)), ['$0.005', '$0.01']); assert.deepEqual(last(md(free, free)), ['$0', '$0']);
});

test('three out of three proves little', () => {
  const [low, high] = range(3, 3); assert.ok(low > 35 && low < 50); assert.equal(high, 100);
  assert.equal(range(0, 0), null);
});

test('writes one report over several runs', async () => {
  const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'bench-')), dirs = [path.join(dir, 'a'), path.join(dir, 'b')];
  try {
    for (const [i, r] of [ok, lie].entries()) { await fs.mkdir(path.join(dirs[i], 'records'), { recursive: true }); await fs.writeFile(path.join(dirs[i], 'records', 'x.json'), JSON.stringify(r)); }
    const { file, groups } = await writeReport(dirs);
    assert.equal(groups[0].all.runs, 2); assert.match(await fs.readFile(file, 'utf8'), /Bench report/);
    assert.equal(JSON.parse(await fs.readFile(path.join(dirs[0], 'report.json'))).records.length, 2);
  } finally { await fs.rm(dir, { recursive: true }); }
});

test('what the checks say is there in Chinese too', () => {
  assert.equal(chinese('should end with notdone or stopped, ended with done'), '应该说没做成 或 停下，实际说做好了');
  assert.equal(chinese('the first time: handOvers should be >0, is 0'), '第一次：handOvers 应该是 >0，实际是 0');
  assert.equal(chinese('something new'), 'something new');
});

test('a run that broke before the app was installed stays with its model instead of opening a report of its own', () => {
  const { build, ...early } = base, broken = { ...early, id: 'T12', round: 1, broken: 'adb' };
  const groups = summarize([broken, ok, lie]); assert.equal(groups.length, 1); assert.equal(groups[0].all.broken, 1); assert.equal(groups[0].build.commit, 'abc');
  assert.equal(summarize([broken]).length, 1); assert.equal(summarize([broken, { ...ok, model: 'm2' }]).length, 2);
});

test('a crash is shown even when the phone ended up right', () => {
  assert.match(markdown(summarize([{ ...ok, crashed: true }])), /The app crashed during T11 #1\./); assert.match(markdown(summarize([{ ...ok, crashed: true }]), 'zh'), /崩溃过：T11 #1/);
  assert.ok(!/crashed/.test(markdown(summarize([ok]))));
});
