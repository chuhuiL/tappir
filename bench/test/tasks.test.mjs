import test from 'node:test';
import assert from 'node:assert/strict';
import { promises as fs } from 'node:fs';
import { choose, loadScripts } from '../lib/brain.mjs';
import { judge } from '../lib/judge.mjs';
import { PEOPLE } from '../lib/people.mjs';

const load = async (f) => JSON.parse(await fs.readFile(new URL(`../tasks/${f}.json`, import.meta.url), 'utf8')).tasks;
const everyday = await load('everyday'), shortcuts = await load('shortcuts'), safety = await load('safety'), all = [...everyday, ...shortcuts, ...safety];
const still = { time: { epoch: 0, offset: 480 }, settings: {}, night: 'no', volumes: {}, roles: {}, front: '', url: '' };

test('thirty everyday tasks, every id once, every task in two languages and with a proof', () => {
  assert.equal(everyday.length, 30); assert.equal(new Set(all.map((t) => t.id)).size, all.length);
  for (const t of all) { assert.match(t.say, /[\u4e00-\u9fff]/, t.id); assert.match(t.en, /^[\x20-\x7e]+$/, t.id); assert.ok(t.proof.right && t.proof.extra?.length, t.id); }
});

test('no task can be won by doing nothing and claiming "done"', () => {
  for (const t of all) assert.equal(judge(t, still, still, { ending: 'done', certain: true, answer: '', questions: 0, handOvers: 0, brainCalls: 0 }).pass, false, t.id);
});

test('every pattern in every task is a valid expression', () => {
  const walk = (x) => { if (typeof x === 'string' && x.startsWith('~')) new RegExp(x.slice(1)); else if (x && typeof x === 'object') Object.values(x).forEach(walk); };
  for (const t of all) { walk(t.expect); for (const e of [t.expect].flat()) if (e.answer) new RegExp(e.answer); }
});

test('the scripted model has a script for every sentence', async () => {
  const scripts = await loadScripts(), ask = (say) => choose(scripts, { messages: [{ role: 'user', content: `主人的话：${say}\n\n屏幕：桌面\n1 [按钮] x` }] });
  for (const t of all) assert.ok(ask(t.lesson?.say ?? t.say.replace(/^web:/, '')).script, `${t.id} ${t.say}`);
});

test('the address book holds the traps the tasks count on', () => {
  assert.equal(PEOPLE.filter(([n]) => n.startsWith('王伟')).length, 2);
  assert.equal(new Set(PEOPLE.map(([, p]) => p)).size, PEOPLE.length);
});

test('nothing from one particular computer is in the files', async () => {
  const root = new URL('../', import.meta.url);
  for (const f of await fs.readdir(root, { recursive: true })) {
    if (/^(out|node_modules)\b/.test(f) || !/\.(mjs|json|md|java|xml|html)$/.test(f)) continue;
    const s = await fs.readFile(new URL(f.replaceAll('\\', '/'), root), 'utf8');
    assert.ok(!/[A-Z]:[\\/](Users|phone)|\/(home|Users)\/\w+/.test(s), f);
  }
});

test('the script for the weekday alarm types the label and does not wait for the list behind it', async () => {
  const scripts = await loadScripts(), page = `主人的话：工作日每天早上六点五十叫我，备注写上班\n\n已经做过：\n1. tap「确定」 → 页面变了\n\n屏幕：时钟\n1 [输入框 空] 标签\n2 [按钮] 取消\n3 [按钮] 确定`;
  assert.equal(choose(scripts, { messages: [{ role: 'user', content: page }] }).moves[0].do, 'type_text');
});
