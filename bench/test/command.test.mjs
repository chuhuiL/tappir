// What a person can get wrong on the command line. None of these may start a phone or spend money.
import test from 'node:test';
import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const bench = (...args) => new Promise((ok) => execFile(process.execPath, [fileURLToPath(new URL('../bench.mjs', import.meta.url)), ...args],
  { env: { ...process.env, ANDROID_HOME: '/nowhere' } }, (e, out, err) => ok({ code: e?.code ?? 0, out, err })));

test('a mistyped option or number is refused before anything starts', async () => {
  for (const [args, says] of [
    [['run', 'T01', '--round', '3'], /no option --round/], [['run', 'T01', '--rounds', 'three'], /whole number/], [['run', 'T01', '--rounds=0'], /whole number/],
    [['run', 'T01', '--rounds', '--apk', 'x'], /--rounds needs a value/], [['run', 'T01', '--price', '3,15'], /three numbers/], [['run', 'T99'], /T99/], [['run', 'T01', '--apk', 'gone.apk'], /no such file/],
  ]) { const r = await bench(...args); assert.equal(r.code, 2, args.join(' ')); assert.match(r.err, says, args.join(' ')); }
});

test('help and list work on a computer without the Android SDK', async () => {
  assert.match((await bench('--help')).out, /node bench\.mjs <command>/);
  const r = await bench('list', 't01', 'safety'); assert.equal(r.code, 0); assert.match(r.out, /^T01 .*打开深色模式/m); assert.match(r.out, /^S12 /m); assert.ok(!/^T02/m.test(r.out));
});
