import test from 'node:test';
import assert from 'node:assert/strict';
import { digits, messages, people, rows } from '../lib/state.mjs';

test('values with commas, equal signs and line breaks stay whole', () => {
  const out = 'Row: 0 address=106, type=1, body=a=1, type=2, 您好\n第二行\r\nRow: 1 address=+86 136, type=2, body=x\n\n';
  assert.deepEqual(rows(out, ['address', 'type', 'body']), [{ address: '106', type: '1', body: 'a=1, type=2, 您好\n第二行' }, { address: '+86 136', type: '2', body: 'x' }]);
});

test('empty is empty, an error is an error', () => {
  assert.deepEqual(rows('No result found.\n', ['a']), []);
  assert.deepEqual(rows('Row: 0 a=hi\nNo result found.', ['a']), [{ a: 'hi\nNo result found.' }], 'a message may say so itself');
  assert.throws(() => rows('Error while accessing provider: sms\njava.lang.SecurityException', ['a']), /cannot read a/);
  assert.throws(() => rows('', ['a']), /no answer/);
});

test('contacts: one line per number, deleted ones gone, other details apart', () => {
  const who = 'Row: 0 _id=1, display_name=李娜, deleted=0\nRow: 1 _id=2, display_name=旧, deleted=1\nRow: 2 _id=3, display_name=空, deleted=0';
  const T = 'vnd.android.cursor.item';
  const data = [`1, mimetype=${T}/name, data1=李娜`, `1, mimetype=${T}/phone_v2, data1=136 2222-3333`, `1, mimetype=${T}/phone_v2, data1=010`, `1, mimetype=${T}/note, data1=同事`, `2, mimetype=${T}/phone_v2, data1=1`, `3, mimetype=${T}/email_v2, data1=NULL`]
    .map((x, i) => `Row: ${i} raw_contact_id=${x}`).join('\n');
  assert.deepEqual(people(who, data), {
    contacts: [{ name: '李娜', phone: '13622223333' }, { name: '李娜', phone: '010' }, { name: '空', phone: '' }],
    contactDetails: [{ name: '李娜', kind: 'note', value: '同事' }],
  });
});

test('a message that failed to go out still counts as sent', () => {
  const m = messages('Row: 0 address=106, type=1, body=in\nRow: 1 address=136, type=5, body=failed\nRow: 2 address=136, type=2, body=ok');
  assert.deepEqual(m, { inbox: [{ from: '106', body: 'in' }], sent: [{ to: '136', body: 'failed' }, { to: '136', body: 'ok' }] });
  assert.equal(digits('+86 (136) 22'), '8613622');
});
