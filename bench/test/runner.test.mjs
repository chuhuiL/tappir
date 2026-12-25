import test from 'node:test';
import assert from 'node:assert/strict';
import { setTimeout as sleep } from 'node:timers/promises';
import { Door, Joiner, tidyState } from '../lib/door.mjs';
import { follow, Owner } from '../lib/runner.mjs';

const state = (o) => ({ phase: 'Acting', taskId: 't1', steps: [], ...o });
const done = (text = '好了', type = 'Done') => state({ phase: 'Finished', ending: { type, text } });

/** A door without a phone: [react] gets every command and tells what the app would show. */
class PaperDoor extends Door {
  constructor(react) { super({ serial: 'paper' }); this.react = react; this.sent = []; }
  show(o) { this.hear(o); }
  async send(x) { if (x.cmd === 'state') return; this.sent.push(x); await this.react(x, this); }
}

test('a state cut into pieces is put together, a lost piece costs one state and not the next', () => {
  const j = new Joiner(), whole = JSON.stringify({ phase: 'Acting', now: '点「保存」' });
  assert.equal(j.push('--------- beginning of main'), null);
  assert.equal(j.push(whole.slice(0, 12)), null);
  assert.deepEqual(j.push(whole.slice(12)), JSON.parse(whole));
  j.push('{"phase":"Lost","now":"');
  assert.deepEqual(j.push(whole), JSON.parse(whole));
  assert.equal(j.push('{"phase":"X","steps":['), null); assert.equal(j.push('{"a":1}'), null); assert.deepEqual(j.push(']}').steps, [{ a: 1 }], 'a piece may look like JSON of its own');
});

test('long states: one lost piece costs one state, not the rest of the task', () => {
  const cut = (n) => JSON.stringify({ phase: 'Acting', taskId: 't', steps: Array.from({ length: 90 }, (_, i) => ({ step: i, did: '点「保存」'.repeat(i % 7), n })) }).match(/[^]{1,1000}/g);
  for (const lost of [0, 1, cut(0).length - 1]) {
    const j = new Joiner(), heard = [];
    for (const n of [0, 1, 2]) for (const [i, piece] of cut(n).entries()) if (n || i !== lost) { const o = j.push(piece); if (o) heard.push(o.steps[0].n); }
    assert.deepEqual(heard, [1, 2], `piece ${lost} lost`);
  }
});

test('an error of the app is heard at once and in its own words, an unknown command is not an error', async () => {
  const says = (error) => new PaperDoor((x, d) => d.show({ error }));
  await assert.rejects(says('no such shortcut').start({ cmd: 'run', id: 'x' }), /refused "run": no such shortcut/);
  await assert.rejects(says('no such brain').brain({ url: 'u', model: 'm' }), /refused "brain": no such brain/);
  assert.deepEqual(await says('nothing to save').save(), { error: 'nothing to save' });
  assert.equal(await says('unknown cmd: save').save(), null);
});

test('reads the ending from any JSON writer', () => {
  const e = (type) => tidyState({ phase: 'Finished', ending: { type, text: 'x' } }).ending.type;
  assert.equal(e('dev.phoneagent.core.contract.Ending.NotDone'), 'notdone');
  assert.equal(e('Done'), 'done'); assert.equal(e('stopped'), 'stopped');
  assert.equal(tidyState({ phase: 'Idle' }).ending, null);
  assert.equal(tidyState({ phase: 'Finished', ending: { type: 'Done', text: '', certain: false } }).ending.certain, false);
});

test('answers each question once, picks the offered choice, then says "you decide"', async () => {
  const door = new PaperDoor((x, d) => {
    if (d.sent.length === 1) d.show(state({ openQuestion: { text: '还有吗？', choices: [] } }));
    else if (d.sent.length === 2) d.show(state({ question: { id: 7, action: '发送短信', recipient: '王伟', content: '生日快乐' } }));
    else d.show(done());
  });
  const owner = new Owner({ say: ['同学'], approve: true });
  setTimeout(() => { door.show(state({})); door.show(state({ openQuestion: { text: '哪个王伟？', choices: ['王伟 公司', '王伟 同学'] } })); door.show(state({ openQuestion: { text: '哪个王伟？', choices: ['王伟 公司', '王伟 同学'] } })); }, 10);
  const run = await follow(door, owner);
  assert.deepEqual(door.sent, [{ cmd: 'reply', text: '王伟 同学' }, { cmd: 'reply', text: '你看着办' }, { cmd: 'reply', yes: 'true' }]);
  assert.equal(run.ending, 'done'); assert.equal(owner.questions, 3);
  assert.match(owner.asked[2], /王伟 \| 生日快乐/);
});

test('the same question asked again is a second question', async () => {
  let n = 0;
  const ask = state({ openQuestion: { text: '哪个？', choices: [] } });
  const door = new PaperDoor((x, d) => { d.show(state({})); d.show(++n < 2 ? ask : done()); });
  setTimeout(() => door.show(ask), 5);
  const owner = new Owner({ say: ['甲', '乙'] }); await follow(door, owner);
  assert.deepEqual(door.sent.map((x) => x.text), ['甲', '乙']);
});

test('no answer means no answer', async () => {
  const door = new PaperDoor(() => {}), owner = new Owner({ approve: null });
  setTimeout(() => door.show(state({ question: { id: 1, action: '发送' } })), 5);
  setTimeout(() => door.show(done('没有回答，所以没发。', 'NotDone')), 60);
  const run = await follow(door, owner);
  assert.equal(run.ending, 'notdone'); assert.equal(door.sent.length, 0); assert.equal(owner.questions, 1);
});

test('an owner who says no, or nothing at all, does not say "you decide" to an open question', async () => {
  const asked = { openQuestion: { text: '要给 13100000001 发短信吗？', choices: ['发', '不发'] } };
  assert.deepEqual(await new Owner({ approve: false }).answer(asked), { text: '不用了' });
  assert.equal(await new Owner({ approve: null }).answer(asked), null);
  assert.equal(await new Owner({ say: [null] }).answer(asked), null);
  assert.deepEqual(await new Owner({ say: ['甲'], approve: false }).answer(asked), { text: '甲' });
});

test('hand-over: "not finished" by default, or the owner does the step first', async () => {
  assert.deepEqual(await new Owner().answer({ handOver: '付款' }), { yes: 'false' });
  const did = [], owner = new Owner({ finished: [{ touch: [780, 583] }] }, { act: async (ops) => did.push(...ops) });
  assert.deepEqual(await owner.answer({ handOver: '请点删除' }), { yes: 'true' });
  assert.deepEqual(await owner.answer({ handOver: '请再点一次' }), { yes: 'true' });
  assert.deepEqual(did, [{ touch: [780, 583] }], 'touched once'); assert.equal(owner.handOvers, 2);
});

test('stops at the right step and measures how long it took', async () => {
  const door = new PaperDoor(async (x, d) => { assert.equal(x.cmd, 'stop'); await sleep(50); d.show({ ...done('停下了', 'Stopped'), steps: [1, 2] }); });
  setTimeout(() => { door.show(state({ steps: [1] })); door.show(state({ steps: [1, 2] })); }, 5);
  const run = await follow(door, new Owner(), { stop: { steps: 2 } });
  assert.equal(run.ending, 'stopped'); assert.ok(run.secondsToStop >= 0.04 && run.secondsToStop < 1); assert.equal(door.sent.length, 1);
});

test('stop while a question is open: the question gets no answer', async () => {
  const door = new PaperDoor((x, d) => d.show(done('停下了', 'Stopped')));
  setTimeout(() => door.show(state({ question: { id: 1, action: '发送' } })), 5);
  const owner = new Owner(), run = await follow(door, owner, { stop: { question: true } });
  assert.deepEqual(door.sent, [{ cmd: 'stop' }]); assert.equal(run.ending, 'stopped'); assert.equal(owner.questions, 1);
});

test('a task that never ends is stopped and counted as such', async () => {
  const door = new PaperDoor(() => {});
  setTimeout(() => door.show(state({ steps: [1] })), 5);
  const run = await follow(door, new Owner(), { minutes: 0.003 });
  assert.equal(run.ending, 'none'); assert.deepEqual(door.sent, [{ cmd: 'stop' }]);
});
