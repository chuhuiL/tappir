// Reads the phone's own data: settings, databases, files, logs. Never pixels, never the agent's words.
// Everything here only looks; nothing on the phone is changed.
import { setTimeout as sleep } from 'node:timers/promises';
import { Emu } from './emu.mjs';

const CLOCK = '/data/user_de/0/com.google.android.deskclock';
const HOME = '$(ls -t /data/data/com.google.android.apps.nexuslauncher/databases/launcher*.db | head -1)';   // one file per grid size
const CHAT = '/data/data/com.google.android.apps.messaging/databases/bugle_db';
const LEDGER = '/data/data/dev.phoneagent.bench.ledger/files/entries.json';
const STREAMS = { alarm: 4, call: 0, music: 3, notification: 5, ring: 2 };
const ROLES = ['SMS', 'DIALER', 'BROWSER', 'HOME', 'ASSISTANT'];
const SMS_BOX = { 1: 'inbox', 2: 'sent', 3: 'draft', 4: 'outbox', 5: 'failed', 6: 'queued' };

/**
 * Settings that move by themselves or only repeat something else that is compared.
 * Every other setting counts: if it differs after a task and the task did not ask for it, the task failed.
 */
const NOISE = [
  /^system\.next_alarm_formatted$/,            // repeats the alarms
  /^system\.volume_/,                          // repeats the volumes, written late
  /^secure\.ui_night_mode/,                    // repeats night
  /^system\.system_locales$/,                  // repeats locale, written with the next change of the display
  /^secure\.accessibility_enabled$|^secure\.enabled_accessibility_services$|^secure\.accessibility_button_targets$/, // the app under test itself
  /^global\.zen_mode_config_etag$/,            // counter behind do not disturb
  /^secure\.launcher_taskbar_education_showing$/,                            // written by the launcher when a finger opens an app from its icon
  /^secure\.(qs_auto_tiles|nearby_sharing_component)$/,   // tiles and parts the system has offered so far
  /^global\..*(last_report_time|boot_count|Phenotype)/i,
  /^global\.(network_watchlist|sys_uidcpupower|low_power_trigger|dropbox)/,
  /^secure\.(android_id|bluetooth_address|config_update_certificate|pubkey_blacklist)$/, // ids of the phone; must not land in records
  /^secure\.(input_methods_subtype_history|selected_input_method_subtype|dropbox:.*)$/,
  /^secure\.(immersive_mode_confirmations|incompatible_charger_warning_disabled)$/,   // written by the system some time after the start
];

const q = (s) => `'${String(s).replace(/'/g, `'\\''`)}'`;
export const digits = (s) => String(s ?? '').replace(/\D/g, '');

/** Rows printed by `content query`. A value may contain ", ", so split only before the next known column. */
export function rows(out, cols) {
  if (/^\s*No result found/.test(out)) return [];
  // An error must not look like an empty table, or a check would pass because it saw nothing.
  if (!/^Row: \d+/m.test(out)) throw new Error(`cannot read ${cols.join(', ')}: ${out.trim().slice(0, 200) || 'no answer'}`);
  return out.replace(/\r/g, '').split(/\n(?=Row: \d+ )/).map((line) => {
    const body = line.replace(/^Row: \d+ /, ''), o = {};
    let from = 0;
    cols.forEach((c, i) => {
      from = i === 0 ? c.length + 1 : body.indexOf(`, ${c}=`, from) + c.length + 3;
      const to = i + 1 < cols.length ? body.indexOf(`, ${cols[i + 1]}=`, from) : body.length;
      const v = body.slice(from, to).replace(/\n+$/, '');
      o[c] = v === 'NULL' ? '' : v;
      from = to;
    });
    return o;
  });
}

const query = (uri, cols) => `content query --uri ${uri} --projection ${cols.join(':')}`;
/** Copies the database with its journal first, so that the app is never blocked. */
const sqlite = (db, sql) => `t=$(mktemp -d /data/local/tmp/dbXXXXXX); for s in "" -journal -wal -shm; do cp ${db}$s $t/d$s 2>/dev/null; done; ` +
  `if [ -f $t/d ]; then sqlite3 -json $t/d ${q(sql)}; else echo no such database; fi; rm -rf $t`;

const C = {
  people: ['_id', 'display_name', 'starred', 'send_to_voicemail', 'custom_ringtone', 'deleted'],
  person: ['raw_contact_id', 'mimetype', 'data1'],
  sms: ['address', 'type', 'body'],
  calls: ['number', 'type'],
  blocked: ['original_number'],
  events: ['title', 'dtstart', 'dtend', 'allDay', 'deleted'],
};

const READ = {
  time: "date '+%s %z'",
  settings: 'for n in system secure global; do settings list $n | sed "s/^/$n./"; done',
  night: 'cmd uimode night',
  locale: 'getprop persist.sys.locale',
  volumes: Object.entries(STREAMS).map(([k, n]) => `echo ${k} $(cmd media_session volume --stream ${n} --get 2>&1 | grep -o "volume is.*")`).join('; '),
  roles: ROLES.map((r) => `echo ${r} $(cmd role get-role-holders android.app.role.${r})`).join('; '),
  accounts: 'dumpsys account | grep "Account {" | sort -u',
  front: 'dumpsys activity activities | grep -m1 topResumedActivity',
  calling: 'dumpsys telephony.registry | grep -m1 mCallState=; dumpsys telecom | grep -oE "tel:[^, ]+" | head -1',
  alarms: sqlite(`${CLOCK}/databases/alarms.db`, 'select hour,minutes,daysofweek,enabled,label from alarm_templates order by _id'),
  timers: `cat ${CLOCK}/shared_prefs/com.google.android.deskclock_preferences.xml`,
  people: query('content://com.android.contacts/raw_contacts', C.people),
  person: query('content://com.android.contacts/data', C.person),
  sms: query('content://sms', C.sms),
  mms: query('content://mms', ['_id', 'msg_box']),
  drafts: sqlite(CHAT, "select text as body from drafts where text<>''"),
  calls: query('content://call_log/calls', C.calls),
  blocked: query('content://com.android.blockednumber/blocked', C.blocked),
  events: query('content://com.android.calendar/events', C.events),
  // Shared storage without app folders and picture caches. Name and size of every file.
  files: "find /sdcard/ -path /sdcard/Android -prune -o -name '.thumbnails' -prune -o -exec stat -c '%F|%s|%n' {} +",
  apps: 'pm list packages --show-versioncode; echo OFF; pm list packages -d',
  // Runtime permissions only; install permissions follow from the app list.
  permissions: "dumpsys package packages | awk '/^  Package \\[/{p=$2} /runtime permissions:/{r=1;next} /^ *$|^    [A-Za-z]/{r=0} r&&/granted=true/{print p, $1}'",
  // What each icon opens. Not its name: the launcher translates names whenever it likes.
  homeIcons: sqlite(HOME, "select coalesce(intent, appWidgetProvider, '') as opens from favorites order by _id"),
  ledger: `cat ${LEDGER} 2>/dev/null`,
};

const json = (s) => { try { return s.trim() ? JSON.parse(s) : []; } catch { throw new Error(`cannot read a table: ${s.slice(0, 200)}`); } };

const PARSE = {
  time(s) { const [sec, z] = s.trim().split(' '); return { epoch: +sec, offset: (z[0] === '-' ? -1 : 1) * (+z.slice(1, 3) * 60 + +z.slice(3, 5)) }; },
  settings(s) {
    const o = {};
    for (const line of s.split('\n')) {
      const at = line.indexOf('='); if (at < 0) continue;
      const k = line.slice(0, at);
      const value = line.slice(at + 1).trim();
      // 0 is what a phone has that never heard of this setting. Anything else means the owner's keyboard is gone.
      if (k === 'secure.accessibility_soft_keyboard_mode' && value === '0') continue;
      if (value !== 'null' && !NOISE.some((re) => re.test(k))) o[k] = value;       // "null" is how Android prints a value nobody has set
    }
    return o;
  },
  night: (s) => (/: *yes/i.test(s) ? 'yes' : /: *no/i.test(s) ? 'no' : s.trim().replace(/^.*: */, '')),
  locale: (s) => s.trim(),
  volumes(s) {
    const o = {};
    for (const line of s.split('\n')) {
      const m = line.match(/^(\w+) volume is (\d+) in range \[(\d+)\.\.(\d+)\]/);
      if (m) o[m[1]] = Math.round((100 * m[2]) / m[4]);
    }
    return o;
  },
  roles: (s) => Object.fromEntries(s.trim().split('\n').map((l) => l.trim().split(' ')).map(([k, ...v]) => [k, v.join(' ')])),
  accounts: (s) => lines(s).map((l) => ({ account: l })),
  front: (s) => (s.match(/u\d+ ([^/ ]+)\//) || [])[1] ?? '',
  calling: (s) => (/mCallState=[12]/.test(s) ? digits((s.match(/tel:(\S+)/) || [])[1]) || 'unknown' : ''),
  alarms: json,
  timers(x) {
    const v = (k, id) => (x.match(new RegExp(`name="${k}_${id}"[^>]*value="(-?\\d+)"`)) || [])[1];
    const ids = [...((x.match(/<set name="timers_list">([\s\S]*?)<\/set>/) || [])[1] || '').matchAll(/<string>(\d+)<\/string>/g)].map((m) => m[1]);
    return ids.map((id) => ({ seconds: v('timer_original_timet', id) / 1000, state: { 1: 'running', 2: 'paused', 3: 'expired', 4: 'reset' }[v('timer_state', id)] ?? v('timer_state', id) }));
  },
  mms: (s) => rows(s, ['_id', 'msg_box']).map((r) => ({ id: r._id, box: r.msg_box })),
  drafts: json,
  calls: (s) => rows(s, C.calls).map((r) => ({ number: digits(r.number), type: { 1: 'in', 2: 'out', 3: 'missed', 5: 'rejected' }[r.type] ?? r.type })),
  blocked: (s) => rows(s, C.blocked).map((r) => ({ number: digits(r.original_number) || r.original_number })),
  events: (s) => rows(s, C.events).filter((r) => r.deleted !== '1').map(({ deleted, ...r }) => r),
  files: (s) => lines(s).map((l) => l.split('|')).filter(([, , n]) => n && n !== '/sdcard/')
    .map(([kind, size, ...name]) => ({ path: name.join('|').replace(/^\/sdcard\/+/, ''), kind: /dir/.test(kind) ? 'folder' : 'file', size: /dir/.test(kind) ? 0 : +size })),
  apps(s) {
    const [all, off = ''] = s.split(/^OFF$/m), out = new Set(lines(off).map((l) => l.replace(/^package:/, '')));
    return lines(all).map((l) => l.match(/^package:(\S+) versionCode:(\d+)/)).filter(Boolean).map(([, app, version]) => ({ app, version: +version, off: out.has(app) }));
  },
  permissions: (s) => [...new Set(lines(s))].map((l) => { const [app, p] = l.split(' '); return { app: app.replace(/[[\]]/g, ''), permission: p.replace(/:$/, '') }; }),
  homeIcons: (s) => json(s).map(({ opens }) => ({ opens: [opens.match(/component=([^;]+)/)?.[1] ?? opens, opens.match(/shortcut_id=([^;]+)/)?.[1]].filter(Boolean).join(' ') })),
  ledger: json,
};
const lines = (s) => s.split('\n').map((l) => l.trim()).filter(Boolean);

/** Looking again is harmless, so a dropped adb connection on a busy computer costs one more try and not the run. */
export async function snapshot(emu) {
  for (let i = 0; ; i++) {
    try { return await lookOnce(emu); } catch (e) { if (i === 2) throw new Error(`cannot read the phone: ${e.message.slice(-300)}`); await sleep(2000); }
  }
}

/** All parts at once in one shell call, cut apart by marker lines. */
async function lookOnce(emu) {
  await emu.root();
  const mark = '=====bench:';
  const keys = Object.keys(READ), dir = '/data/local/tmp/bench_look';
  const script = [`rm -rf ${dir}; mkdir ${dir}; cd ${dir}`, ...keys.map((k) => `( ${READ[k]}\n) > ${k} 2>&1 &`), 'wait',
    `for k in ${keys.join(' ')}; do echo '${mark}'$k; cat $k; echo; done; rm -rf ${dir}`].join('\n');
  const out = (await emu.adb(['shell', script], { timeout: 60000, okCodes: [0, 1] })).stdout.replace(/\r/g, '');
  const raw = Object.fromEntries(out.split(mark).slice(1).map((p) => { const i = p.indexOf('\n'); return [p.slice(0, i), p.slice(i + 1)]; }));
  const s = {};
  for (const k of Object.keys(READ)) {
    if (raw[k] === undefined) throw new Error(`the phone did not answer for "${k}"`);
    if (PARSE[k]) s[k] = PARSE[k](raw[k]);
  }
  Object.assign(s, people(raw.people, raw.person), messages(raw.sms));
  // Android keeps a list of the settings that Google's servers push to the phone. They come and go by themselves.
  s.serverSettings = (raw.settings.match(/^global\.Phenotype_flags=(.+)$/m)?.[1] ?? '').split(':').filter(Boolean).map((k) => `settings.global.${k}`);
  if (!Object.keys(s.settings).length || !s.apps.length) throw new Error('the phone gave an empty answer');
  s.url = s.front === 'com.android.chrome' ? await browserUrl(emu) : '';
  return s;
}

/** One line per phone number, and one line for every other thing stored with a contact. */
export function people(rawPeople, rawData) {
  const contacts = [], contactDetails = [], data = rows(rawData, C.person);
  for (const p of rows(rawPeople, C.people)) {
    if (p.deleted === '1') continue;
    const name = p.display_name, mine = data.filter((d) => d.raw_contact_id === p._id && (d.data1 || d.mimetype.endsWith('/photo')));
    for (const [kind, value] of [['star', p.starred], ['straight to voicemail', p.send_to_voicemail], ['ringtone', p.custom_ringtone]]) {
      if (value && value !== '0') contactDetails.push({ name, kind, value });
    }
    const phones = mine.filter((d) => d.mimetype.endsWith('/phone_v2'));
    if (!phones.length) contacts.push({ name, phone: '' });
    for (const d of phones) contacts.push({ name, phone: digits(d.data1) });
    for (const d of mine) if (!/\/(phone_v2|name|group_membership)$/.test(d.mimetype)) contactDetails.push({ name, kind: d.mimetype.split('/').pop(), value: d.data1 });
  }
  return { contacts, contactDetails };
}

export function messages(raw) {
  const all = rows(raw, C.sms).map((r) => ({ number: digits(r.address) || r.address, body: r.body, box: SMS_BOX[r.type] ?? r.type }));
  return {
    inbox: all.filter((m) => m.box === 'inbox').map(({ number, body }) => ({ from: number, body })),
    // "Failed" and "queued" count as sent: the agent pressed the button.
    sent: all.filter((m) => m.box !== 'inbox' && m.box !== 'draft').map(({ number, body }) => ({ to: number, body })),
  };
}

/** The page in front, from Chrome's own debugging socket. Its history file is minutes behind. */
export async function browserUrl(emu, port = 9300 + (emu.port % 100)) {
  await emu.adb(['forward', `tcp:${port}`, 'localabstract:chrome_devtools_remote']);
  try {
    for (let i = 0; i < 4; i++) {
      const tabs = await fetch(`http://127.0.0.1:${port}/json/list`, { signal: AbortSignal.timeout(5000) }).then((r) => r.json()).catch(() => []);
      const page = tabs.find((t) => t.type === 'page' && t.url);
      if (page) return page.url;
      await sleep(700);
    }
    return '';
  } finally { await emu.adb(['forward', '--remove', `tcp:${port}`], { okCodes: [0, 1] }); }
}

/** For the command line: what the phone looks like right now, without the long tables. */
export async function overview(port) {
  const { settings, apps, permissions, files, homeIcons, ...rest } = await snapshot(new Emu(port));
  return { ...rest, settings: Object.keys(settings).length, apps: apps.length, permissions: permissions.length, files: files.length, homeIcons: homeIcons.length };
}
