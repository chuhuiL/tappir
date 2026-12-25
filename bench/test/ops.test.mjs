import test from 'node:test';
import assert from 'node:assert/strict';
import { perform } from '../lib/ops.mjs';

const phone = (answer) => { const said = []; return { said, root: async () => {}, shell: async (c) => { said.push(c); return answer; } }; };

test('a colon in a message reaches the phone, quotes and all', async () => {
  const e = phone('');
  await perform(e, [{ sent: ['136', "8:30 it's \\o/"] }]);
  assert.match(e.said[0], /--bind 'body:s:8\\:30 it'\\''s \\\\o\/'/);
});

test('a step that the phone refused is an error, although the tool ends with 0', async () => {
  await assert.rejects(perform(phone('usage: adb shell content\n[ERROR] Binding not well formed: body:s:8:30'), [{ sent: ['136', 'x'] }]), /Binding not well formed/);
  await assert.rejects(perform(phone(''), [{ fly: 1 }]), /unknown step "fly"/);
});
