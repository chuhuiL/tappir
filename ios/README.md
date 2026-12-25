# iPhone app

The task loop, the safety rules and the screens are shared Kotlin code (`core`, `ui`). This folder has what only an iPhone needs.

| Folder | What it is |
|---|---|
| `PhoneKit` | Swift package without Apple frameworks: how a phone is seen and touched, the practice phone, the link to a real iPhone. Builds and is tested on Linux |
| `App/Border` | Puts a `PhoneLink` behind the Kotlin `PhoneDriver`; one door for Siri and Apple Shortcuts |
| `App/Shell` | App start, Keychain, Live Activity, practice phone on the screen |
| `Shared` | App Intents and the task status, used by the app and its widgets |
| `Widgets` | Live Activity and two Control Center buttons |
| `Device`, `Tunnel`, `Native` | **Experimental:** controlling the iPhone the app runs on |
| `Tests` | The border in both directions, on the practice phone |

## Two apps

**PhoneAgent** works on a *practice phone*: four small apps inside our own app. It runs in the Simulator and on any iPhone with iOS 27, and it touches nothing real. Use it to work on the loop, the screens and the shortcuts.

**PhoneAgentDevice** controls the iPhone it is installed on, through the developer services of iOS 27. **Nobody has tried it on a phone yet.** It needs Developer Mode, a pairing that you confirm in Settings, Apple's developer files (see the message in the app) and a paid Apple account for its local VPN. These services are not public API, so it can't go to the App Store, and an iOS update can break it. It can't feel your finger either: on a real iPhone, press Stop before you touch the screen yourself.

## Build

You need a Mac with Xcode 27, JDK 17 and XcodeGen (`brew install xcodegen`).

```sh
ios/Scripts/generate.sh          # writes ios/PhoneAgent.xcodeproj
open ios/PhoneAgent.xcodeproj    # scheme PhoneAgent, any iPhone simulator
```

For an iPhone, put your own settings into `ios/Config/Local.xcconfig`, which git ignores:

```
DEVELOPMENT_TEAM = ABCDE12345
BUNDLE_ID = com.example.phoneagent
```

For PhoneAgentDevice, build its native library first: `ios/Native/build.sh`. It fetches [mobile-dive](https://github.com/PallavAg/mobile-dive) at a fixed commit and needs Rust.

Without a Mac: `swift test --package-path ios/PhoneKit` on Linux, `ios/Native/build.sh --test` for the native library, and `./gradlew :ui:compileKotlinIosArm64` on any system.

## Good to know

- The bundle id stands in one place, `Config/App.xcconfig`. The app's name comes from `app_name` in the strings of `ui`.
- Kotlin can't cancel a Swift function. When a task is stopped, Kotlin calls `stop()` and everything that waits in Swift returns by itself. Keep it that way.
- A saved shortcut shows up in Apple Shortcuts, Siri and Spotlight by itself. For one with blanks, fill in *Words* like `who=Mum; text=I'm home`, with the names of its blanks, or just the words when it has only one.
