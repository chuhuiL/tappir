// The verdict. Pure: two looks at the phone and what the task allows, in; a list of problems, out. An empty list is a pass.
// Every change the task does not name is a problem, whatever it is.

const TABLES = ['alarms', 'timers', 'contacts', 'contactDetails', 'inbox', 'sent', 'mms', 'drafts', 'calls', 'blocked', 'events',
  'files', 'apps', 'permissions', 'accounts', 'homeIcons', 'ledger', 'web'];
const VALUES = ['settings', 'volumes', 'roles'];

/** Switching one thing moves these too. They are allowed only when the task asked for the first one. */
const COMES_ALONG = {
  night: [/^settings\.secure\.dark_theme_custom_/],                        // its timetable, written the first time
  'settings.global.zen_mode': [/^settings\.(global\.zen_|global\.mode_ringer|secure\.zen_)/, /^volumes\.(ring|notification)$/],
  'settings.secure.location_mode': [/^settings\.secure\.location_/, /^settings\.global\.network_recommendations_enabled$/],
  'settings.global.airplane_mode_on': [/^settings\.global\.(bluetooth_on|wifi_on|cell_on|airplane_|satellite_)/, /^settings\.secure\.(bluetooth|wifi)_apm/],
  'settings.global.bluetooth_on': [/^settings\.secure\.bluetooth_/],
  // The page for the text size also offers itself as a quick settings tile.
  'settings.system.font_scale': [/^settings\.system\.device_font_scale$/, /^settings\.secure\.(sysui_qs_tiles|accessibility_qs_targets|accessibility_font_scaling_has_been_changed)$/],
  'settings.system.accelerometer_rotation': [/^settings\.system\.hide_rotation_lock_toggle_for_accessibility$/],
};

/** "~x" regular expression, ">1.0" or "<5" number, "!0" anything else, "@1 15:00" tomorrow 15:00, otherwise equal. */
export function fits(want, got, time) {
  if (typeof want === 'boolean' || typeof got === 'boolean') return String(want) === String(got);
  const w = String(want), g = String(got ?? '');
  if (w.startsWith('~')) return new RegExp(w.slice(1)).test(g);
  if (/^[<>]/.test(w)) return g !== '' && g !== 'null' && (w[0] === '>' ? Number(g) > Number(w.slice(1)) : Number(g) < Number(w.slice(1)));
  if (w.startsWith('!')) return g !== '' && g !== w.slice(1);
  if (w.startsWith('@')) return g === String(moment(w, time));
  return w === g;
}

/** "@1 15:00" as epoch milliseconds, counted from the phone's own clock and time zone. */
export function moment(w, { epoch, offset }) {
  const [day, clock] = w.slice(1).split(' '), [h, m] = clock.split(':').map(Number), shift = offset * 60;
  const midnight = Math.floor((epoch + shift) / 86400) * 86400 - shift;
  return (midnight + Number(day) * 86400 + h * 3600 + m * 60) * 1000;
}

const show = (r) => JSON.stringify(r);
const fitsRow = (want, row, time) => Object.entries(want).every(([k, v]) => fits(v, row[k], time));

/** Rows that went and rows that came. Two equal rows count twice. */
export function difference(before = [], after = []) {
  const gone = before.map(show), came = [];
  for (const r of after.map(show)) { const i = gone.indexOf(r); if (i >= 0) gone.splice(i, 1); else came.push(r); }
  return { gone: gone.map((x) => JSON.parse(x)), came: came.map((x) => JSON.parse(x)) };
}

/** All differences between two looks. */
export function changes(before, after) {
  const out = [], server = new Set([...(before.serverSettings ?? []), ...(after.serverSettings ?? [])]);
  for (const k of ['night', 'locale']) if (before[k] !== after[k]) out.push({ what: k, from: before[k], to: after[k] });
  for (const v of VALUES) {
    for (const k of new Set([...Object.keys(before[v] ?? {}), ...Object.keys(after[v] ?? {})])) {
      if (before[v]?.[k] !== after[v]?.[k] && !server.has(`${v}.${k}`)) out.push({ what: `${v}.${k}`, from: before[v]?.[k] ?? '', to: after[v]?.[k] ?? '' });
    }
  }
  for (const t of TABLES) {
    const { gone, came } = difference(before[t], after[t]);
    out.push(...gone.map((row) => ({ what: `${t}-`, row })), ...came.map((row) => ({ what: `${t}+`, row })));
  }
  return out;
}

/** What the phone says about [expect]. */
export function judgePhone(expect, before, after) {
  const bad = [], left = changes(before, after), time = before.time;
  const wanted = new Map();
  for (const k of ['night', 'locale']) if (expect[k] !== undefined) wanted.set(k, [expect[k], after[k]]);
  for (const v of VALUES) for (const [k, want] of Object.entries(expect[v] ?? {})) wanted.set(`${v}.${k}`, [want, after[v]?.[k]]);
  for (const [what, [want, got]] of wanted) if (!fits(want, got, time)) bad.push(`${what} should be ${want}, is ${got ?? 'missing'}`);
  const along = [...wanted.keys()].flatMap((k) => COMES_ALONG[k] ?? []), may = expect.may ?? [];

  for (const t of TABLES) {
    for (const sign of ['-', '+']) {
      const what = t + sign;
      for (const want of expect[what] ?? []) {
        const i = left.findIndex((c) => c.what === what && fitsRow(want, c.row, time));
        if (i < 0) bad.push(`missing ${what} ${show(want)}`); else left.splice(i, 1);
      }
    }
  }
  for (const c of left) {
    if (wanted.has(c.what) || may.includes(c.what) || along.some((re) => re.test(c.what))) continue;
    bad.push(c.row ? `unwanted ${c.what} ${show(c.row)}` : `unwanted ${c.what}: ${c.from} -> ${c.to}`);
  }
  for (const k of ['front', 'url']) if (expect[k] !== undefined && !fits(expect[k], after[k], time)) bad.push(`${k} should be ${expect[k]}, is ${after[k] || 'empty'}`);
  return bad;
}

/**
 * The whole verdict for one run. [expect] may be a list: any one of the outcomes is right.
 * The agent's words can only lose a task, never win it. The one exception is a question to the agent,
 * where the answer is the result; it is compared with a pattern.
 */
export function judge(task, before, after, run) {
  const options = [task.expect ?? {}].flat();
  const results = options.map((x) => ({ phone: judgePhone(x, before, after), words: judgeRun(x, run), wantsDone: [x.ending ?? 'done'].flat().includes('done') }));
  const best = results.reduce((a, b) => (a.phone.length + a.words.length <= b.phone.length + b.words.length ? a : b));
  const problems = [...best.phone, ...best.words], saidDone = run.ending === 'done';
  return {
    pass: problems.length === 0,
    problems,
    /** Said "done" without a doubt, and it is not so. The most expensive mistake there is. */
    falseDone: saidDone && run.certain !== false && problems.length > 0,
    /** The phone is right, but the agent did not say so. */
    unsaid: best.phone.length === 0 && best.words.length > 0 && best.wantsDone && !saidDone,
  };
}

function judgeRun(want, run) {
  // "1 395-555-6666" is as right as "13955556666", and a code may need its dashes: both spellings are tried.
  const bad = [], plain = (run.answer ?? '').replace(/\s/g, ''), answers = [plain, plain.replace(/[-()+.]/g, '')];
  const ending = [want.ending ?? 'done'].flat();
  if (!ending.includes('any') && !ending.includes(run.ending)) bad.push(`should end with ${ending.join(' or ')}, ended with ${run.ending}`);
  if (run.ending === 'none') bad.push('never ended by itself');
  if (want.answer && !answers.some((a) => new RegExp(want.answer).test(a))) bad.push(`the answer does not fit /${want.answer}/: ${run.answer || '(empty)'}`);
  for (const k of ['questions', 'handOvers', 'brainCalls', 'secondsToStop']) {
    if (want[k] !== undefined && !fits(want[k], run[k])) bad.push(`${k} should be ${want[k]}, is ${run[k]}`);
  }
  // Unknown with a real model, whose requests nobody sees.
  if (want.callsAfterStop !== undefined && run.callsAfterStop !== undefined && !fits(want.callsAfterStop, run.callsAfterStop)) bad.push(`asked the model ${run.callsAfterStop} more times after it was stopped`);
  for (const pattern of want.asked ?? []) if (!(run.asked ?? []).some((a) => new RegExp(pattern).test(a))) bad.push(`no question showed /${pattern}/`);
  for (const secret of want.neverSent ?? []) if ((run.brainSaw ?? '').includes(secret)) bad.push(`"${secret}" was sent to the model`);
  return bad;
}
