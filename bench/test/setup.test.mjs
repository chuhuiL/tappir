import test from 'node:test';
import assert from 'node:assert/strict';
import { nodes } from '../lib/ui.mjs';

test('reads words and places from a screen dump', () => {
  const xml = '<hierarchy><node text="" content-desc="A &amp; &quot;B&quot;" bounds="[10,20][30,60]" /><node text="不登录账号" bounds="[0,0][100,50]"></node></hierarchy>';
  assert.deepEqual(nodes(xml), [{ label: 'A & "B"', x: 20, y: 40 }, { label: '不登录账号', x: 50, y: 25 }]);
  assert.deepEqual(nodes(''), []);
});
