// Proves the checks themselves, three ways, on a real phone: nothing done must fail, the right change made by adb must
// pass, the right change plus one more must fail. A check that can't tell these apart is worth nothing.
import { setTimeout as sleep } from 'node:timers/promises';
import { afternoon, perform, tidy } from './ops.mjs';
import { snapshot } from './state.mjs';
import { changes, judge } from './judge.mjs';

/** hands: extra steps such as "web". events: what the web pages were sent so far. */
export async function prove(emu, task, { hands = {}, events = () => [], reset = true } = {}) {
  const look = async () => ({ ...await snapshot(emu), web: events().map((e) => ({ ...e })) });
  // An agent that did nothing and claims to be done.
  const said = { ending: 'done', certain: true, questions: 0, handOvers: 0, brainCalls: 0, secondsToStop: 0, asked: [], answer: '' };
  const out = { id: task.id, say: task.say, ok: false };
  try {
    if (reset) await emu.reset();
    await afternoon(emu);
    await perform(emu, task.seed, hands);
    await tidy(emu);
    const before = await look();
    await sleep(2000);
    const same = await look(), drift = changes(before, same);
    if (drift.length) return { ...out, why: `the phone moves by itself: ${JSON.stringify(drift).slice(0, 300)}` };

    const run = { ...said, ...task.proof.run };
    const nothing = judge(task, before, same, said);
    out.nothing = nothing.problems;
    await perform(emu, task.proof.right, hands);
    await sleep(1000);
    const right = judge(task, before, await look(), { ...run, answer: task.proof.answer ?? '' });
    out.right = right.problems;
    await perform(emu, task.proof.extra, hands);
    await sleep(1000);
    const extra = judge(task, before, await look(), { ...run, answer: task.proof.answer ?? '' });
    out.extra = extra.problems;
    if (nothing.pass) out.why = 'nothing was done and it passed';
    else if (!right.pass) out.why = 'the right change did not pass';
    else if (extra.pass) out.why = 'an extra change passed';
    else out.ok = true;
  } catch (e) { out.why = e.message; }
  return out;
}
