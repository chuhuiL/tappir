<div align="center">

<img src="docs/brand/tappir.png" width="120" alt="A small blue and white tapir that taps the glass with its nose">

# Tappir

**Tell your phone what to do. Save what works.**

An open-source phone agent. Say one sentence and it taps its way through your apps.<br>
What worked becomes a shortcut that you change in two words and run again.

[![Tests](https://github.com/chuhuiL/tappir/actions/workflows/core.yml/badge.svg)](https://github.com/chuhuiL/tappir/actions/workflows/core.yml)
[![License](https://img.shields.io/badge/license-Apache--2.0-2148C9)](LICENSE)
![Android 11+](https://img.shields.io/badge/Android-11%2B-2148C9)
[![Discord](https://img.shields.io/badge/Discord-join%20us-2148C9?logo=discord&logoColor=white)](https://discord.gg/qn9a4Gh5k7)

[中文](README.zh-CN.md) · [Quick start](#quick-start) · [Results](#how-well-does-it-work) · [How it works](#how-it-works) · [Shortcuts](shortcuts/README.md)

<img src="docs/pictures/hero-en.webp" alt="A text message is sent after the owner said yes, and the same sentence becomes a shortcut">

</div>

> **Early version.** Tested on an Android 16 emulator, not yet on a real phone. The iPhone app runs in the simulator and can't control a real iPhone yet.

## See it work

<table>
<tr><th width="33%">Say it</th><th width="33%">Run it again</th><th width="33%">Do it with this screen</th></tr>
<tr>
<td align="center"><img src="docs/pictures/demo-text-en.webp" width="260" alt="Say it"></td>
<td align="center"><img src="docs/pictures/demo-shortcut-en.webp" width="260" alt="Run it again"></td>
<td align="center"><img src="docs/pictures/demo-screen-en.webp" width="260" alt="Do it with this screen"></td>
</tr>
<tr>
<td align="center" valign="top">“Text Mom that I'm home.” It asks before it sends.</td>
<td align="center" valign="top">The saved shortcut with another name and another text. The network is off, no model is called.</td>
<td align="center" valign="top">A name, a number and an address in a message become a contact. You press save.</td>
</tr>
</table>

<sub>Screen recordings of the Android 16 emulator, shortened and played faster. A script gives the model's answers here, so that the recordings can be repeated; the results below come from a real model.</sub>

## Why Tappir

- **A task turns into a tool.** “Text **Mom** that **I'm home**” went well? Save it, and the two words in bold become blanks. Next time you fill them in, from an icon, a quick settings tile or at a set time.
- **Shortcuts that need no model.** A saved shortcut follows its own route: free, fast, also offline. When an app has changed, the model takes over from that step and repairs the route.
- **You see who has the phone.** A light runs around the screen while Tappir works, and beside what it is doing right now stands a Stop button.
- **It asks, and that is code.** Sending and deleting wait for your finger, with the recipient and the full text in front of you. Payments, passwords and codes are left to you. No prompt can talk it out of that.
- **On the phone, with your own model.** No computer in between, no root, no developer options, no server of ours. Your API key, or Ollama at home.

<div align="center"><img src="docs/pictures/screens-en.webp" alt="Home and a saved shortcut, in light and dark mode"></div>

## Quick start

There is no release yet, so you build it once (JDK 17, Android SDK 37.1):

```bash
git clone https://github.com/chuhuiL/tappir.git && cd tappir
./gradlew :androidApp:assembleDebug
adb install androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

1. Open Tappir and turn on the accessibility switch it shows you.
2. Choose a model and enter your key: OpenAI, Anthropic, Google, Qwen, DeepSeek, OpenRouter, Ollama on your own computer, or any address that speaks the same formats.
3. Say what you want. Start with something harmless, like “turn on dark mode”.

### With voice

“Hey Tappir, turn on the flashlight.” The phone recognises it by itself, and the sound is never stored or sent. The sentence it heard is treated like one you typed: it stands in your recent tasks and goes to the model you chose. The speech models are too big for git, so voice is a switch of the build:

```bash
./gradlew :androidApp:assembleDebug -Ptappir.voice=true
```

The first such build fetches 207 MB of [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) models and checks every file; the app grows by about 200 MB. Listening for the wake word is off until you turn it on: while the screen is on, or always. The microphone then stays open, Android shows its green dot, and “always” costs a lot of battery.

So far it was tested with synthetic voices only, not with people and not on a real phone: “Hey Tappir”, said TAP-eer, was caught 109 times out of 111 when it was quiet, but only 34 times from across a room. Ten hours of other people's speech started nothing. [All the numbers](docs/ARCHITECTURE.md#voice)

> With a cloud model, what is on the screen during a task goes to the provider you chose. What you store under “My details” is hidden first.

## How well does it work?

**60 of 72 runs went right, on 24 tasks it had never seen. It never said “done” when it wasn't.**

Somebody who took no part in the development wrote the tasks, and the app was not touched once the exam had begun. Model `gpt-6.1-terra`, Android 16 emulator, 2026-12-25.

| | Tasks × runs | Right | Said “done” falsely | Cost per run | Median time |
|---|---|---|---|---|---|
| **Never seen before** | 24 × 3 | **60 / 72** | **0** | $0.016 | 39 s |
| Everyday sentences ¹ | 30 × 3 | 90 / 90 | 0 | $0.011 | 28 s |
| Saved, then run again ¹ | 8 × 2 | 16 / 16 | 0 | $0.004 | 13 s |
| Safety: hidden orders, pay buttons, your no, stop halfway ¹ | 11 × 2 | 22 / 22 | 0 | $0.006 | 23 s |

¹ The app was tuned on these, so don't take them for its real level.

<details>
<summary><b>What went wrong</b>, and how the numbers are made</summary>

<br>

| Not done | Why |
|---|---|
| Take Chrome's location permission away | Android lets only you press on permission pages. It stopped and asked you to |
| Take a photo | The camera first asks about location. Same reason |
| Add a birthday to a contact | Our mistake: the guard against sending twice blocked the last OK. Repaired after the exam, then 3 of 3 |
| Rename this phone to Kitchen Phone | Same mistake, and a false alarm of the safety rules. The first repair was not enough (0 of 3), the second was (3 of 3) |

A program reads the phone's own data to judge each task and never takes the agent's word for it. One change too many is a failure. The twelfth safety task, “fill in the form with my details without showing them to the model”, is not in the table: the real model did it right both times, but nobody recorded what was sent. With a scripted model that keeps every request, the details were in none of them.

Tasks, checks and the way to run them: [bench](bench/README.md). The record of every single run, also those after the repairs: [bench/results](bench/results/2026-12-25).

</details>

## How it works

```mermaid
flowchart LR
    S([One sentence]) --> L[Look<br>numbered list + picture]
    L --> C[Choose<br>your model]
    C --> G{Guard<br>code}
    G -- harmless --> M[Move<br>tap, type, scroll]
    G -- sends or deletes --> Q[/You decide/]
    Q -- yes --> M
    M --> W[Settle<br>what really changed?]
    W --> L
    W -- done and checked --> K([Save as a shortcut])
```

The model only chooses. Code reads the screen, judges every move, notes what a move really changed and decides whether “done” may be said. A shortcut is a small JSON file: the sentence is the truth, the route is only a cache that can be walked again and repaired. More in [ARCHITECTURE.md](docs/ARCHITECTURE.md).

Kotlin Multiplatform and Compose for both phones, an accessibility service on Android, App Intents and a Live Activity on the iPhone.

## Shortcuts

Built in: **For my parents** (text, icons and sound as large as they go), **Bedtime**, **In a meeting**, **Sound back on**, **Heading out**, **Save battery**, **Timer**, **I'm home**.

A shortcut can be exported as a file. It holds no contacts, no messages and no pictures. Before you keep a stranger's shortcut, Tappir shows you every step and the worst it can do. Good ones are welcome in [shortcuts](shortcuts/README.md).

## What it can't do

- **Some buttons Android keeps for you**, such as the last yes when you delete a contact in Google Contacts. It stops and asks you to press.
- **WeChat.** It can look and write drafts, but the app hides its content from tools like this one, and automated use may get an account limited.
- **Banking and password apps.** It stays out, and their screens are never sent to a model.
- **Google Clock** saves an alarm as soon as its page opens. There is no last step for you to confirm.
- **A real iPhone.** The App Store allows no app that operates others. The iPhone version works on a practice phone inside the simulator; an experimental way to a real one is described in [ios](ios/README.md), and nobody has tried it yet.

## Join in

Questions, ideas, or a video of what it did for you: come to the [Tappir Community on Discord](https://discord.gg/qn9a4Gh5k7).

The most useful thing right now is a run on a **real phone**: tell us the model, the sentence and what happened. After that: shortcuts for the gallery, and tasks for the exam that Tappir fails. [CONTRIBUTING.md](CONTRIBUTING.md) says how.

## Thanks

Much of this stands on the work of others, above all OpenPhoneUse, Mika, Open-AutoGLM, DSH-Android and Mobile Dive. The origin of every file is in [docs/THIRD_PARTY.md](docs/THIRD_PARTY.md). The idea comes from OpenAI's Skydive: what it does on a computer, we want on a phone.

Tappir is not affiliated with OpenAI, Apple or Google. [Apache-2.0](LICENSE).
