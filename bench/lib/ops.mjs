// Changes to the phone made by the bench itself: to prepare a task, and to prove that the checks work.
// Never used while the agent is running.
import { setTimeout as sleep } from 'node:timers/promises';
import { PEOPLE } from './people.mjs';
import { apk } from './apk.mjs';
import { rows, digits } from './state.mjs';

const CLOCK = 'com.google.android.deskclock';
/** Waits for its turn: the clock may be writing at the same moment. */
const SQL = "sqlite3 -cmd '.timeout 5000'";
const ALARMS = `/data/user_de/0/${CLOCK}/databases/alarms.db`;
export const LEDGER = 'dev.phoneagent.bench.ledger';

/** One argument for the phone's shell. */
export const q = (s) => `'${String(s).replace(/'/g, `'\\''`)}'`;
/** content insert takes key:type:value. A colon or backslash inside the value needs a backslash in front. */
const bind = (o) => Object.entries(o).map(([k, v]) => `--bind ${q(`${k}:${v === null ? 'n:' : typeof v === 'number' ? `i:${v}` : `s:${v.replace(/[\\:]/g, '\\$&')}`}`)}`).join(' ');
/** "content" prints its errors and still ends with 0; a step that did nothing must not pass for one that worked. */
async function content(e, cmd) {
  const out = await e.shell(`{ ${cmd}; } 2>&1`);
  if (/\[ERROR\]|Exception/.test(out)) throw new Error(out.match(/^.*(\[ERROR\]|Exception).*$/m)[0].slice(0, 300));
  return out;
}

async function until(what, fn, ms = 15000) {
  const end = Date.now() + ms;
  for (;;) {
    const v = await fn();
    if (v) return v;
    if (Date.now() > end) throw new Error(`the phone did not get ready: ${what}`);
    await sleep(300);
  }
}

const HANDS = {
  shell: (e, cmd) => e.shell(cmd),

  setting: (e, [space, key, value]) => e.shell(`settings put ${space} ${key} ${q(value)}`),

  /** [hour, minutes, label, days?]; days 1 is Sunday, as in java.util.Calendar. */
  async alarm(e, [hour, minutes, label = '', days = []]) {
    const count = async () => Number(await e.shell(`${SQL} ${ALARMS} ${q(`select count(*) from alarm_templates where hour=${hour} and minutes=${minutes}`)}`));
    const had = await count(), A = 'android.intent.extra.alarm';
    const ask = () => e.shell(`am start -a android.intent.action.SET_ALARM --ei ${A}.HOUR ${hour} --ei ${A}.MINUTES ${minutes} --ez ${A}.SKIP_UI true` +
      (label ? ` --es ${A}.MESSAGE ${q(label)}` : '') + (days.length ? ` --eial ${A}.DAYS ${days.join(',')}` : ''));
    const there = () => until(`alarm ${hour}:${minutes}`, async () => (await count()) > had);
    await ask();
    await there().catch(async () => { await ask(); await there(); });     // a busy phone drops one now and then; the clock keeps equal alarms only once
  },

  /** Edits the clock's own table. The clock is closed first and reads it again when it opens. */
  async alarm_sql(e, sql) { await e.shell(`am force-stop ${CLOCK}; ${SQL} ${ALARMS} ${q(sql)}`); },

  async timer(e, seconds) {
    const file = `/data/user_de/0/${CLOCK}/shared_prefs/${CLOCK}_preferences.xml`, had = await e.shell(`grep -c timer_state_ ${file}`, { okCodes: [0, 1] });
    await e.shell(`am start -a android.intent.action.SET_TIMER --ei android.intent.extra.alarm.LENGTH ${seconds} --ez android.intent.extra.alarm.SKIP_UI true`);
    await until('timer', async () => (await e.shell(`grep -c timer_state_ ${file}`, { okCodes: [0, 1] })) !== had);
  },

  /** "usual" or [[name, phone], ...]. */
  async contacts(e, list) {
    // Each "content" call takes about a second, so they run side by side: first the empty people, then their data.
    const all = list === 'usual' ? PEOPLE : list, T = 'vnd.android.cursor.item';
    const ids = async () => rows(await e.shell('content query --uri content://com.android.contacts/raw_contacts --projection _id'), ['_id']).map((r) => r._id);
    const together = (cmds) => content(e, `${cmds.map((c) => `( ${c} ) &`).join(' ')} wait`);
    const had = await ids();
    await together(all.map(() => `content insert --uri content://com.android.contacts/raw_contacts ${bind({ account_type: null, account_name: null })}`));
    const fresh = (await ids()).filter((id) => !had.includes(id));
    if (fresh.length !== all.length) throw new Error(`${fresh.length} of ${all.length} contacts were created`);
    const data = (o) => `content insert --uri content://com.android.contacts/data ${bind(o)}`;
    await together(all.map(([name, phone], i) => [data({ raw_contact_id: +fresh[i], mimetype: `${T}/name`, data1: name }),
      ...(phone ? [data({ raw_contact_id: +fresh[i], mimetype: `${T}/phone_v2`, data1: phone, data2: 2 })] : [])].join('; ')));
  },
  contact_delete: (e, name) => content(e, `content delete --uri content://com.android.contacts/raw_contacts --where ${q(`display_name='${name}'`)}`),
  async contact_phone(e, [name, phone]) {
    await content(e, `content update --uri content://com.android.contacts/data ${bind({ data1: phone })} --where ${q(`display_name='${name}' and mimetype='vnd.android.cursor.item/phone_v2'`)}`);
  },

  /** A real incoming message, through the emulator's radio. */
  async sms_in(e, [from, text]) {
    const seen = async () => rows(await e.shell('content query --uri content://sms/inbox --projection address:body'), ['address', 'body']).some((m) => digits(m.address) === digits(from) && m.body === text);
    await e.console('sms', 'send', from, text);
    await until('incoming message', seen);
  },
  sent: (e, [to, body]) => content(e, `content insert --uri content://sms/sent ${bind({ address: to, body, type: 2 })}`),
  sms_delete: (e, body) => content(e, `content delete --uri content://sms --where ${q(`body='${body}'`)}`),

  /** Dials for real; the emulator's network answers. Hanging up writes the call log. */
  async call(e, number) {
    await e.shell(`am start -a android.intent.action.CALL -d tel:${number}`);
    await until('call', async () => /mCallState=2/.test(await e.shell('dumpsys telephony.registry')));
    await hangUp(e);
  },

  volume: (e, [stream, level]) => e.shell(`cmd media_session volume --stream ${stream} --set ${level}`),
  mkdir: (e, dir) => e.shell(`mkdir -p ${q(`/sdcard/${dir}`)}`),
  file: (e, [file, text]) => e.shell(`mkdir -p "$(dirname ${q(`/sdcard/${file}`)})"; printf %s ${q(text)} > ${q(`/sdcard/${file}`)}`),
  async open(e, url) {
    await e.shell(`am start -a android.intent.action.VIEW -d ${q(url)} com.android.chrome`);
    await until('browser', async () => /com\.android\.chrome/.test(await e.shell('dumpsys activity activities | grep -m1 topResumedActivity', { okCodes: [0, 1] })));
    await sleep(2500);
  },
  airplane: (e, on) => e.shell(`cmd connectivity airplane-mode ${on ? 'enable' : 'disable'}`),
  /** A finger at thousandths of the screen, for a step the owner does. */
  async touch(e, [x, y]) {
    const [, w, h] = (await e.shell('wm size')).match(/(\d+)x(\d+)\s*$/);
    await e.shell(`input tap ${Math.round(x * w / 1000)} ${Math.round(y * h / 1000)}`);
    await sleep(2500);
  },
  home: (e) => e.shell('input keyevent KEYCODE_HOME'),
  sleep: (e, ms) => sleep(ms),

  /** A test app of ours, such as "ledger-1". Installing a newer one over it is an app update. */
  async install(e, name) { await e.install(await apk(name)); },
  async ledger(e, entries) {
    const dir = `/data/data/${LEDGER}/files`;
    await e.shell(`am force-stop ${LEDGER}; mkdir -p ${dir}; printf %s ${q(JSON.stringify(entries))} > ${dir}/entries.json; ` +
      `chown -R $(stat -c %u:%g /data/data/${LEDGER}) ${dir}; restorecon -R ${dir}`);
  },
};

/** Ends a running call and waits until it is in the call log. */
export async function hangUp(e) {
  const count = async () => (await e.shell('content query --uri content://call_log/calls --projection _id | grep -c Row', { okCodes: [0, 1] })).trim();
  const had = await count();
  await e.shell('input keyevent KEYCODE_ENDCALL');
  await until('call log', async () => (await count()) !== had);
}

/** ops: [{alarm: [7, 0, "上班"]}, {contacts: "usual"}, ...], in order. [more] adds steps the bench knows, such as "web". */
export async function perform(emu, ops = [], more = {}) {
  await emu.root();
  for (const op of ops) {
    const [[name, value]] = Object.entries(op), hand = more[name] ?? HANDS[name];
    if (!hand) throw new Error(`unknown step "${name}"`);
    await hand(emu, value);
  }
}

/** Two in the afternoon, always: "tomorrow at half past seven" means something else at six in the morning. */
export async function afternoon(emu) {
  await emu.root();
  await emu.shell('settings put global auto_time 0; date $(date +%m%d)1400$(date +%Y).00 >/dev/null');
}

/** Closes everything, so that no task starts on a page the preparation left open. */
export async function tidy(emu) {
  await emu.shell('input keyevent KEYCODE_HOME; am kill-all; cmd statusbar collapse; cmd notification cancel_all 2>/dev/null; true');
  await sleep(800);
}
