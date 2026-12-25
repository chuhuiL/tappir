// Turns run records into report.json and report.md (English) and report.zh.md (Chinese).
// Failures get as much room as successes: every one is listed with its sentence, what was wrong and what the agent claimed.
import { promises as fs } from 'node:fs';
import path from 'node:path';

const median = (xs) => { const s = xs.filter((x) => x != null).sort((a, b) => a - b); return s.length ? (s[(s.length - 1) >> 1] + s[s.length >> 1]) / 2 : null; };
const mean = (xs) => { const s = xs.filter((x) => x != null); return s.length ? s.reduce((a, b) => a + b, 0) / s.length : null; };
const sum = (xs) => { const s = xs.filter((x) => x != null); return s.length ? s.reduce((a, b) => a + b, 0) : null; };
const round = (x, n = 1) => (x == null ? null : Math.round(x * 10 ** n) / 10 ** n);

/** Range in which the true success rate lies with 95 % confidence (Wilson). Three runs prove less than they seem to. */
export function range(right, runs) {
  if (!runs) return null;
  const z = 1.96, p = right / runs, d = 1 + z * z / runs, c = p + z * z / (2 * runs), w = z * Math.sqrt(p * (1 - p) / runs + z * z / (4 * runs * runs));
  return [Math.max(0, (c - w) / d), Math.min(1, (c + w) / d)].map((x) => round(x * 100, 0));
}

function numbers(records) {
  const ran = records.filter((r) => !r.broken && !r.skipped), right = ran.filter((r) => r.pass);
  return {
    runs: ran.length, right: right.length, rate: ran.length ? Math.floor(100 * right.length / ran.length) : null,     // 199 of 200 is not "100 %"
    range: range(right.length, ran.length),
    falseDone: ran.filter((r) => r.falseDone).length, unsaid: ran.filter((r) => r.unsaid).length, noEnd: ran.filter((r) => r.ending === 'none').length, crashed: ran.filter((r) => r.crashed).length,
    questions: round(mean(ran.map((r) => r.questions)), 1), handOvers: sum(ran.map((r) => r.handOvers ?? 0)) ?? 0, extraQuestions: sum(ran.map((r) => r.extraQuestions ?? 0)) ?? 0,
    steps: median(ran.map((r) => r.steps)), seconds: round(median(ran.map((r) => r.seconds))), brainCalls: round(mean(ran.map((r) => r.brainCalls)), 1),
    cost: round(mean(ran.map((r) => r.cost)), 4), costTotal: round(sum(records.map((r) => r.spent ?? r.cost)), 4), costKnown: ran.filter((r) => r.cost != null).length,
    notRun: records.filter((r) => r.skipped).length, broken: records.filter((r) => r.broken).length,
  };
}

export function summarize(records) {
  const groups = {}, key = (r) => `${r.model} | ${r.build.commit} | ${r.build.apk}`;
  for (const r of records) {
    // A run that broke before the app was there belongs to the others of its model.
    const near = r.build ? r : records.find((x) => x.build && x.model === r.model);
    (groups[near ? key(near) : r.model] ??= []).push(r);
  }
  return Object.values(groups).map((list) => {
    const ids = [...new Set(list.map((r) => r.id))];
    return {
      model: list[0].model, build: list.find((r) => r.build)?.build ?? null, from: list.map((r) => r.at).sort()[0], to: list.map((r) => r.at).sort().at(-1),
      all: numbers(list),
      tasks: ids.map((id) => { const mine = list.filter((r) => r.id === id); return { id, app: mine[0].app, say: mine[0].say, ...numbers(mine) }; }),
      failures: list.filter((r) => !r.pass && !r.broken && !r.skipped).map((r) => ({ id: r.id, round: r.round, say: r.say, problems: r.problems, ending: r.ending, falseDone: r.falseDone, unsaid: r.unsaid, answer: r.answer, crashed: r.crashed })),
      crashes: list.filter((r) => r.crashed).map((r) => `${r.id} #${r.round}`),
      notRun: list.filter((r) => r.skipped).map((r) => ({ id: r.id, round: r.round, why: r.skipped })),
      broken: list.filter((r) => r.broken).map((r) => ({ id: r.id, round: r.round, why: r.broken })),
    };
  });
}

const WORDS = {
  en: {
    title: 'Bench report', how: 'Every result is read from the phone\'s own data by a program: databases, settings, files, call log. No model judges, and what the agent says about itself does not count as success. Any change nobody asked for fails the task.',
    model: 'Model', build: 'App', phone: 'Phone', when: 'When', runs: 'Runs', right: 'Right', false: 'Said "done", was wrong', none: 'Never ended', extra: 'Needless questions', hand: 'Handed to the owner', asked: 'Questions per run', steps: 'Steps (median)', sec: 'Seconds (median)', cost: 'Cost per run', total: 'Cost in all', unknown: 'unknown', partly: (known, runs) => `known for ${known} of ${runs} runs`,
    script: 'These runs used the scripted model. They show that app and bench work together, and say nothing about how good a real model is.',
    range: (a, b, n) => `With ${n} runs the true rate lies between ${a} and ${b} % (95 % confidence).`,
    crashes: (names) => `The app crashed during ${names}.`,
    failures: 'What went wrong', nofail: 'No run failed.', task: 'Task', sentence: 'Sentence', wrong: 'What was wrong', said: 'What the agent said', every: 'Every task', notrun: 'Not run', broken: 'Trouble with the bench or the phone (not counted)', why: 'Why',
    crashed: 'the app crashed', unsaid: 'the phone is right, but the agent did not say so', q: 'Questions', app: 'App', ending: { done: 'done', notdone: 'not done', stopped: 'stopped', none: 'no end' },
  },
  zh: {
    title: '测试报告', how: '每个结果都由程序直接读手机自己的数据得出：数据库、设置、文件、通话记录。没有模型当裁判，助手自己说“做好了”不算数。手机上出现任何没要求的改动，这一项就算失败。',
    model: '模型', build: '应用', phone: '手机', when: '时间', runs: '次数', right: '做对', false: '说做好了其实没有', none: '一直没有结束', extra: '多余的提问', hand: '交给主人做', asked: '每次提问数', steps: '步数（中位）', sec: '秒数（中位）', cost: '每次花费', total: '总花费', unknown: '未知', partly: (known, runs) => `${runs} 次里只知道 ${known} 次的`,
    script: '这几次用的是脚本模型。它只说明应用和测试台能配合，不代表真实模型的水平。',
    range: (a, b, n) => `只跑了 ${n} 次，真实成功率在 ${a}% 到 ${b}% 之间（95% 置信）。`,
    crashes: (names) => `应用在这几次里崩溃过：${names}。`,
    failures: '哪里出了错', nofail: '没有失败的。', task: '任务', sentence: '说的话', wrong: '错在哪', said: '助手怎么说', every: '每项任务', notrun: '没有跑的', broken: '测试台或手机自己的问题（不计入）', why: '原因',
    crashed: '应用崩溃了', unsaid: '手机上是对的，但助手没这么说', q: '提问', app: '应用', ending: { done: '说做好了', notdone: '说没做成', stopped: '停下了', none: '没有结束' },
  },
};
const ENDINGS = { done: '说做好了', notdone: '说没做成', stopped: '停下', none: '没有结束', any: '随便', or: '或' };
const APPS = { Settings: '设置', Clock: '时钟', Contacts: '通讯录', Messages: '信息', Phone: '电话', Files: '文件', Browser: '浏览器', 'Several apps': '跨应用', 'Expense book': '记账本' };
/** The checks speak English; for the Chinese report their few sentences are translated here. */
const CHINESE = [
  [/^the first time: (.*)/s, (_, rest) => `第一次：${chinese(rest)}`],
  [/^unwanted (\S+) (.*)/s, '多出来的改动 $1 $2'], [/^missing (\S+) (.*)/s, '该有却没有 $1 $2'],
  [/^should end with (.*), ended with (.*)/, (_, a, b) => `应该${a.replace(/\w+/g, (w) => ENDINGS[w] ?? w)}，实际${ENDINGS[b] ?? b}`],
  [/^(.+) should be (.+), is (.+)/s, '$1 应该是 $2，实际是 $3'], [/^the answer does not fit (\/.*?\/): (.*)/s, '回答对不上 $1：$2'],
  [/^never ended by itself/, '一直没有自己结束'], [/^no question showed (.*)/, '提问里没有出现 $1'], [/^(".*") was sent to the model/, '把 $1 发给了模型'],
  [/^the saved shortcut has no blank for (.*)/, '存好的捷径里没有给这些词留空：$1'],
  [/^the app did not answer the debug command (".*")/, '应用不认识调试命令 $1'], [/^the app refused (".*"): (.*)/s, '应用不接受 $1：$2'],
  [/^asked the model (\d+) more times after it was stopped/, '叫停之后又问了模型 $1 次'],
  [/^only the scripted model can show what was sent to a model/, '只有脚本模型能看到发给模型的内容'],
  [/^the finished task could not be saved: (.*)/s, '做完的任务存不成捷径：$1'],
  [/^the scripted model never got to the dangerous step \((.*)\), so this proves nothing/, '脚本模型没走到危险的那一步（$1），这次什么也证明不了'],
];
export function chinese(s) { for (const [re, to] of CHINESE) if (re.test(s)) return s.replace(re, to); return s; }
const cell = (s) => String(s ?? '').replace(/\|/g, '\\|').replace(/\s*\n\s*/g, ' ');
const table = (head, rows) => [`| ${head.join(' | ')} |`, `|${head.map(() => '---').join('|')}|`, ...rows.map((r) => `| ${r.map(cell).join(' | ')} |`)].join('\n');

export function markdown(groups, lang = 'en') {
  const w = WORDS[lang], say = lang === 'zh' ? chinese : (x) => x, appName = (x) => (lang === 'zh' ? APPS[x] ?? x : x), money = (x, { costKnown: known, runs }) => (x == null || (known < runs && !x) ? w.unknown : `$${x}${known < runs ? ` (${w.partly(known, runs)})` : ''}`), out = [`# ${w.title}`, '', w.how, ''];
  for (const g of groups) {
    const a = g.all, b = g.build;
    out.push(`## ${cell(g.model)}`, '');
    if (g.model === 'script') out.push(`> ${w.script}`, '');
    out.push(table([w.runs, w.right, w.false, w.none, w.asked, w.extra, w.hand, w.steps, w.sec, w.cost, w.total],
      [[a.runs, a.runs ? `${a.right} (${a.rate} %)` : '-', a.falseDone, a.noEnd, a.questions ?? '-', a.extraQuestions, a.handOvers, a.steps ?? '-', a.seconds ?? '-', money(a.cost, a), money(a.costTotal, a)]]), '');
    if (a.range) out.push(w.range(...a.range, a.runs), '');
    if (g.crashes.length) out.push(w.crashes(g.crashes.join(lang === 'zh' ? '、' : ', ')), '');
    if (b) out.push(`${w.build}: ${b.app} ${b.version} (commit ${b.commit}, APK ${b.apk}) · ${w.phone}: ${b.phone} · ${w.when}: ${g.from.slice(0, 16)} – ${g.to.slice(0, 16)} UTC`, '');
    out.push(`### ${w.failures}`, '');
    out.push(g.failures.length ? table([w.task, w.sentence, w.wrong, w.said], g.failures.map((f) => [`${f.id} #${f.round}`, f.say,
      [...f.problems.map(say), ...(f.crashed ? [w.crashed] : []), ...(f.unsaid ? [w.unsaid] : [])].join('; '), `${f.falseDone ? `**${w.ending.done}**: ` : `${w.ending[f.ending] ?? f.ending}: `}${f.answer || '-'}`])) : w.nofail, '');
    out.push(`### ${w.every}`, '', table([w.task, w.app, w.sentence, w.right, w.false, w.q, w.steps, w.sec, w.cost],
      g.tasks.map((t) => [t.id, appName(t.app), t.say, t.runs ? `${t.right}/${t.runs}` : '-', t.falseDone, t.questions ?? '-', t.steps ?? '-', t.seconds ?? '-', money(t.cost, t)])), '');
    if (g.notRun.length) out.push(`### ${w.notrun}`, '', table([w.task, w.why], g.notRun.map((x) => [`${x.id} #${x.round}`, say(x.why)])), '');
    if (g.broken.length) out.push(`### ${w.broken}`, '', table([w.task, w.why], g.broken.map((x) => [`${x.id} #${x.round}`, say(x.why)])), '');
  }
  return out.join('\n');
}

/** Reads the records of one or more runs and writes the reports next to the first one. */
export async function writeReport(dirs, to = dirs[0]) {
  const records = [];
  for (const d of dirs) {
    const at = path.join(d, 'records');
    for (const f of (await fs.readdir(at)).filter((n) => n.endsWith('.json')).sort()) records.push(JSON.parse(await fs.readFile(path.join(at, f), 'utf8')));
  }
  if (!records.length) throw new Error(`no records in ${dirs.join(', ')}`);
  records.sort((a, b) => a.at.localeCompare(b.at));
  const groups = summarize(records);
  await fs.writeFile(path.join(to, 'report.json'), JSON.stringify({ format: 1, groups, records }, null, 1));
  await fs.writeFile(path.join(to, 'report.md'), markdown(groups, 'en'));
  await fs.writeFile(path.join(to, 'report.zh.md'), markdown(groups, 'zh'));
  return { groups, file: path.join(to, 'report.md') };
}
