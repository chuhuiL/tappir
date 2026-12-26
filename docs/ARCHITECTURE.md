# Architecture

One sentence in, the phone does the whole task by itself. What worked once can be saved and run again with one tap.

Everything runs on the phone: no computer, no server of ours. The brain is the owner's own API key, or a small model on the phone.

## Parts

| Part | Where | Job |
|---|---|---|
| Contract | `core/…/contract` | Interfaces and data types that all other parts share. Changing it needs an agreement, because every part depends on it |
| Screen | `core/…/screen` | Raw nodes to a short numbered list; recognise a page again; say what a move changed |
| Loop | `core/…/loop` | Look, choose, guard, move, settle. Task record, loop breaking, budget, finish check, resume |
| Safety | `core/…/safety` | `Policy` judges every move. `Gate` owns the driver and is the only place that creates `Approved` |
| Model | `core/…/model` | Three wire formats (Chat Completions, Anthropic Messages, OpenAI Responses), prompts, prices |
| Shortcut | `core/…/shortcut` | Record, name, replay, repair, import, export, schedule |
| Features | `core/…/features` | "Do it with this screen", my details, built-in shortcuts |
| UI | `ui` | Compose screens for both phones |
| Android control | `androidApp/…/control` | `PhoneDriver` over an AccessibilityService |
| Android shell | `androidApp/…/shell` | Foreground service, floating pill, question card, icons, tile, share sheet, schedule, key storage |
| Voice | `androidApp/…/voice` | Wake word, one spoken sentence, a spoken stop. Only in builds with `-Ptappir.voice=true` |
| iPhone app | `ios` | `PhoneDriver` in Swift, App Intents, Live Activity |
| Bench | `bench` | Emulator control, one-sentence tasks, checks by program |

`core` never imports Android or Apple classes in `commonMain`.

## One step

```
LOOK ─► CHOOSE ─► GUARD ─► MOVE ─► SETTLE ─► LOOK …
         model     code     phone    code
```

1. The app owns the memory: request, goals, notes and a log of what the phone really did. Every step sends them fresh. The chat history is not the memory.
2. The model sees the numbered list and the newest picture. It taps by number. Coordinates are only for things that are not in the list.
3. Code writes the result of every move. The model never does.
4. The same content is never submitted twice in one task. A long number must stand in the request or on a screen seen in this task.
5. `done` is a claim. Code refuses it while a dialog is open or typed text was neither saved nor sent. A second look by the model runs only when it is worth it, and never sees the agent's own claim.
6. Loops are broken in three stages: say so, take the dead element away for four steps, stop.
7. 40 steps, then on only with progress, 80 at most.

## What the owner sees

- **The light** (`Glow.kt`): four narrow windows at the edges. They take no touches and are cut out of every picture the model gets. Blue is work, amber waits for the owner, green is done. Animations off or battery saver: it stands still.
- **The pill and the cards** (`PillView.kt`, `Cards.kt`): plain Android views on the accessibility service, so they need no further permission and are there at once. Only presses of a real finger count. The key that sends or deletes sleeps until the end of the facts was on the screen.
- **The app** (`ui`): every page is a `Page` in `Parts.kt`. It runs on behind the controls and the system bars, and knows how much of it they cover. Glass is for controls only, never for what has to be read. The app opens without it, tries it for a few frames and stays plain where those come too slowly (`GlassCare`).
- The picture tests of `ui` draw every screen in light and dark, two languages, large text, a small phone, a lying one, a tablet and a very low window, and fails when a text is cut off or a key is smaller than 48 dp.

## Shortcuts

**One idea: the sentence is the truth, the route is a cache.**

A shortcut is a small JSON file: the sentence with blanks (`给{谁}发短信说{内容}`), the goals, and one route per kind of phone. It is made from a task that ended well, without a model call.

**Saving.** Detours are dropped: moves that changed nothing, pages that were entered and left again, closed pop-ups. A word of the sentence that was typed or tapped becomes a blank; the owner can undo that. Element numbers are replaced by what the element says, its id, its role and the closest title.

**Running.**

| Tier | When | Model | 
|---|---|---|
| Direct page | The step is a page the phone can open by itself | no |
| Route | The page matches the saved mark and exactly one element fits | no |
| Model | Anything looks different, or the end could not be confirmed | yes, from this step on, with the log of what is already done |

After the model has finished, the route is replaced by the new one. That is the repair. With no network and no matching page the shortcut stops and says where it stopped.

**Every replayed step passes the same gate.** A saved "send" still asks, every time. A route can't approve anything.

**Where it starts.** App, home screen icon, quick settings tile, long press on the app icon, a time of day; on the iPhone also Apple Shortcuts, Siri, Action button and Control Center through App Intents.

**Sharing.** The export has no usual values, no typed texts that are not blanks, no contacts, no pictures. An imported file is untrusted: only the closed list of moves is understood, unknown fields and moves are refused, the owner sees every step and the highest risk class before saving, imported files bring no active triggers, and the first run is always confirmed.

## Everyday features in version 1

| Feature | How it stays reliable |
|---|---|
| Save as shortcut | above |
| **Do it with this screen** 看一眼就办: ticket, message or poster to calendar, alarm, contact, map, call | One model call, then one direct page, already filled in. The owner presses save |
| **One tap for a situation**: bedtime, meeting, going out | Built-in shortcuts made of direct pages and switches |
| **For my parents** 给爸妈用: largest text and icons, bold, loud | Built-in shortcut, no account, no private data |
| **My details** 我的资料: invoice title, tax number, address into a form | Stored on the phone, never sent to a model: the model says which field is which, code types the values |
| Every day at a time | Android runs it when the phone is unlocked, otherwise it leaves a notification. The iPhone uses an automation in Apple Shortcuts |

Left out on purpose: reading notifications (one more sensitive permission, and a malware signal for some phones), automatic payment, WeChat as a promise.

## Voice

Android only, and only with the models in the APK. Everything is recognised on the phone.

```
microphone ─► loudness gate ─► keyword model, 5 MB ─► "Hey Tappir" ─► sentence model, 169 MB ─► card for 1.5 s ─► Starter.say
```

1. **A quiet room costs next to nothing.** The keyword model only runs while something is louder than the room.
2. **Nothing after the wake word is lost.** The last two seconds of sound are kept in memory and go to the sentence model first, also when that model is still being loaded. What is said after the end of the sentence never gets in, and after ten seconds without the model the app gives up and says so.
3. **Two witnesses.** The sentence model writes the wake word down as well. If the text has no close spelling of it, a television may have fooled the keyword model, or somebody said 消磨消磨: then the card asks "Was that for me?" and nothing starts without a press.
4. **Speech starts a task or stops one, and that is all.** While a task runs only "stop" counts, and only when it stands alone. Words never answer a question.
5. **It gives way.** During a call, while another app records, while the owner types into the card, and with the control permission off, the microphone is closed. On a locked phone it only says that the phone has to be unlocked.
6. **The sound never leaves the phone and is never stored.** Neither is what was recognised without starting a task. The sentence that starts a task is treated like a typed one: it is in the task record and the recent tasks, in the notification while it runs, and it goes to the chosen model. Debug builds also log what they hear, for the bench.
7. **Nothing old can act.** Every order to the listening thread has a number, and what was heard under an old one is dropped (`Talk`). Before a sentence begins and again before it starts its task, the app checks that no task runs, no question is open, the phone is unlocked and the control permission is on. Turning the wake word off also ends a sentence that it began.

Android 14 and later let a microphone service start from the background only in a few cases. An accessibility service with its binding is one of them; that is why listening comes back by itself after a restart. Where a phone does not allow it, the notification says so and a tap brings it back.

`androidApp/src/voiceTest` runs the same code and models over WAV files on a PC. Measured there on 25 December 2026, with synthetic voices only:

| Wake word caught | Quiet | Music, 10 dB below the voice | Music, 5 dB below | From across a room |
|---|---|---|---|---|
| 小貘小貘 | 119 / 120 | 118 / 120 | 117 / 120 | 111 / 120 |
| “Hey Tappir”, Chinese voices | 117 / 120 | 113 / 120 | 105 / 120 | 87 / 120 |
| “Hey Tappir”, English voices | 109 / 111 | 92 / 111 | 71 / 111 | 34 / 111 |
| “Hey Tapir”, said TAY-per like the animal, all voices | 75 / 90 | 49 / 90 | 37 / 90 | 17 / 90 |
| 停下, while a task runs | 23 / 24 | 22 / 24 | – | 18 / 24 |
| “Hey Tappir stop”, while a task runs | 33 / 43 | 28 / 43 | – | 5 / 43 |
| “Stop”, while a task runs | 24 / 43 | 18 / 43 | – | 1 / 43 |
| “Stop stop”, while a task runs | 18 / 18 | 17 / 18 | – | 7 / 18 |

So in English the Stop button is the sure way to stop, not the voice; say it twice if you have to. Something else that was said stopped a task 3 times in 1,092. 9.93 hours of real speech that was never used for tuning (FLEURS, AliMeeting, LibriSpeech) started no task and brought up "Was that for me?" five times. 小磨小磨 and 小莫小莫 sound the same as the name, so they do start one.

## Safety

Six classes: look, edit, reach out, serious, owner only, never. The class is the highest that any signal gives: words at the target, words on the page, the app in front, what was typed, what the model says. The model can raise it, never lower it. Reach out and serious ask. Owner only is handed over: the agent stops before the pay button. While a question is open the driver refuses every move. No answer is a no.

## Building

JDK 17. `./gradlew :core:jvmTest :ui:jvmTest :androidApp:assembleDebug`. The iPhone framework links on macOS only; on Windows and Linux Gradle marks those tasks SKIPPED and still ends green, so CI checks that the framework file exists.
