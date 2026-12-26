# Join in

Issues and pull requests are welcome in English or Chinese. 中文也可以。 To talk first, come to the [Discord](https://discord.gg/qn9a4Gh5k7).

## What helps most

1. **A run on a real phone.** So far everything was tested on an emulator. Open an issue "It ran on my phone" with the model of the phone, the Android version, the sentence and what happened. A run that failed is worth as much as one that worked.
2. **A sentence that Tappir can't do.** The best ones become tasks in [bench](bench/README.md).
3. **A shortcut for others.** [shortcuts](shortcuts/README.md) says how to share one.

Please look over screenshots and logs before you post them: they show what was on your screen.

## Work on the code

You need JDK 17 and Android SDK 37.1. [ARCHITECTURE.md](docs/ARCHITECTURE.md) shows which part does what.

```bash
./gradlew :core:jvmTest :ui:jvmTest :androidApp:testDebugUnitTest   # all tests
./gradlew :androidApp:assembleDebug                                 # the app
node bench/bench.mjs doctor                                         # is this computer ready for the emulator tests?
```

`:ui:jvmTest` draws every screen into `ui/build/screens`, in light and dark, large text, Chinese and English. Look at yours before you send a change.

A few things are not up for negotiation, because people hand over their phone:

- The model never decides what is safe. That is code in `core/…/safety`, with a test for every rule.
- Nothing is sent, deleted or paid for without the owner's finger.
- "Done" must be true. A false "done" is worse than a failure.
- No analytics, no server of ours, no key in a log.
- Code from other projects only under Apache-2.0, MIT or BSD, with a line in the file and in [THIRD_PARTY.md](docs/THIRD_PARTY.md).

## A hole in the safety rules

If you find a way to make Tappir send, delete or pay without asking, please don't post it in public. Use "Report a vulnerability" on the Security tab.
