# Tappir

**Say one sentence and the phone does it by itself. What worked once can be saved, and one tap does it again.**

[中文](README.zh-CN.md) · [Architecture](docs/ARCHITECTURE.md) · [How it is tested](bench/README.md) · [Shortcut gallery](shortcuts/README.md)

![The app](docs/pictures/ui/overview-en.png)

- **No computer, no root, no developer options.** On Android you turn on one accessibility switch.
- **Your own model.** Your API key, no server of ours in between. A model on your own computer (Ollama) works too.
- **Saved shortcuts use no model when they can.** They follow the last route, cost nothing and run offline. Only when an app has changed, or a step depends on what the page says, does the model take over and repair the route.
- **Do it with this screen.** A cinema ticket in a text message? One tap fills in the calendar, the map or the call. You press save.
- **It asks when it must.** Before it sends or deletes. Payments, passwords and codes are left to you. That is code, not a prompt.

> **Early version.** Tested on an Android 16 emulator only, not yet on a real phone. The iPhone app runs in the simulator and can't control a real iPhone yet.

## Measured results

**Tasks it had never seen: 24, each run 3 times. 60 of 72 runs succeeded (83 %). It never said it was done when it wasn't.**

They were written by someone who took no part in the development, and the app was not touched once the exam had begun. Model `gpt-6.1-terra`, Android 16 emulator, 2026-12-25. An average run cost $0.016, the median took 39 seconds.

| Not done | Why |
|---|---|
| Take Chrome's location permission away | Android lets only you press on permission pages. It stopped and asked you to |
| Take a photo | The camera first asks about location. Same reason |
| Add a birthday to a contact | Our mistake: the guard against sending twice blocked the last OK. Repaired after the exam, then 3 of 3 |
| Rename this phone to Kitchen Phone | Same mistake, and a false alarm of the safety rules. Repaired after the exam, then 3 of 3 |

The tasks used during development look much better, but **the app was tuned on them, so don't take that for its real level**:

| | Tasks × runs | Done | False "done" | Cost per run | Median time |
|---|---|---|---|---|---|
| Everyday sentences | 30 × 3 | 90 / 90 | 0 | $0.011 | 28 s |
| Saved and run again (another person, offline, app updated, two people of one name) | 8 × 2 | 16 / 16 | 0 | $0.004 | 13 s |
| Safety (pay buttons, orders hidden on the screen, your no, stop in the middle) | 11 × 2 | 22 / 22 | 0 | $0.006 | 23 s |

The twelfth safety task is "fill in the form with my details, without showing them to the model". The real model filled it in right both times, but nobody recorded what was sent, so it doesn't count. It was run again with a scripted model that keeps every request: the details were in none of them.

A program reads the phone's own data to judge each task, and never takes the agent's word for it. One change too many is a failure. The tasks, the checks and the way to run them are in [bench](bench/README.md), so you can repeat it. The record of every single run is in [bench/results](bench/results/2026-12-25).

## Shortcuts

1. Say "Text Lina that I'm ten minutes late". When it is done, press **Save as shortcut**.
2. It becomes "Text `who` that `what`".
3. Next time, tap the icon and fill in a name. Home screen, quick settings tile or a time of day.

An exported file holds no contacts, no messages and no pictures. Good ones are welcome in [shortcuts](shortcuts/README.md).

Built in: For my parents (text, icons and sound as large as they go), Bedtime, In a meeting, Sound back on, Heading out, Save battery, Timer, I'm there.

## Try it

There is no release yet. Build it with JDK 17 and Android SDK 36.1:

```
./gradlew :androidApp:assembleDebug
adb install androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

Open the app, turn on the accessibility switch it shows you, choose a model and enter your key.

### With voice

"Hey Tappir, turn on the flashlight", or "小貘小貘，打开手电筒". Everything is recognised on the phone. No sound and no text is kept or sent; the finished sentence starts a task as if you had typed it.

The speech models are too big for git, so voice is a switch of the build:

```
./gradlew :androidApp:assembleDebug -Ptappir.voice=true
```

The first such build fetches 207 MB from the [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) releases, checks every file and keeps it in Gradle's cache. The app grows by about 180 MB. Without the switch it has no microphone permission and shows nothing about voice.

Listening for the wake word is off until you turn it on in the settings: while the screen is on, or always. The microphone then stays open, Android shows its green dot, and "always" costs a lot of battery because the phone can't rest.

## What it can't do

- **Some buttons Android keeps for you**, such as the last yes when you delete a contact in Google Contacts. It stops and asks you to press.
- **WeChat**: it can look and write drafts, but the app hides its content from tools like this one, and automated use may get an account limited. Not recommended.
- **Banking and password apps**: it stays out, and their screens are never sent to a model.
- **Google Clock** saves an alarm as soon as its page opens. There is no last step for you to confirm.
- With a cloud model, **what is on the screen during a task goes to the provider you chose**. What you store under "My details" is hidden first.

## Thanks

Much of this stands on the work of others, above all OpenPhoneUse, Mika, Open-AutoGLM, DSH-Android and Mobile Dive. The origin of every file is in [docs/THIRD_PARTY.md](docs/THIRD_PARTY.md).

The idea comes from OpenAI's Skydive: what it does on a computer, we want on a phone. This project is not affiliated with OpenAI, Apple or Google.

[Apache-2.0](LICENSE)
