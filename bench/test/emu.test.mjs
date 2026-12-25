import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { promises as fs } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { alive, Emu } from '../lib/emu.mjs';

/** A process that has nothing to do with the bench, and a note that says "I started this one" with the given time. */
async function noted(startedAt, fn, answers = 'absent') {
  const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'bench-')), p = spawn(process.execPath, ['-e', 'setTimeout(() => {}, 60000)'], { stdio: 'ignore' });
  await new Promise((ok) => p.once('spawn', ok));
  const e = new Emu(5680), said = [];
  e.pidFile = path.join(dir, 'note.json');
  e.state = async () => answers;
  e.console = async (...x) => { said.push(x.join(' ')); };
  await fs.writeFile(e.pidFile, JSON.stringify({ pid: p.pid, port: 5680, startedAt: startedAt(), options: {} }));
  try { return await fn(e, p.pid, said); } finally { p.kill(); await fs.rm(dir, { recursive: true, force: true }); }
}

test('the number of a phone that ended long ago may belong to a stranger now: hands off', () => noted(() => Date.now() - 86400000, async (e, pid) => {
  const r = await e.stop({ timeout: 500 });
  assert.equal(alive(pid), true); assert.equal(r.forced, false);
  assert.equal(e.record(), null, 'the old note is gone');
}));

test('a phone of ours that hangs is ended', () => noted(() => Date.now(), async (e, pid) => {
  const r = await e.stop({ timeout: 500 });
  assert.equal(r.forced, true); assert.equal(alive(pid), false);
}));

test('ours has ended and somebody else has the port: their phone stays on', () => noted(() => Date.now() - 86400000, async (e, pid, said) => {
  await assert.rejects(e.stop({ timeout: 500, patience: 300 }), /leaving it alone/);
  assert.deepEqual(said, []); assert.equal(alive(pid), true);
}, 'device'));
