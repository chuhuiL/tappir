# Third-party code

This project stands on the work below. Thank you. Every file taken from another project starts with a line that names the project, the file, the revision and the licence. Texts of the MIT licences are in [licenses](licenses); the Apache License 2.0 is our own [LICENSE](../LICENSE).

## In the Android app and the shared core

| Our file | Origin | Revision | Licence |
|---|---|---|---|
| `androidApp/…/control/PhoneControlService.kt`, `Area.kt`, `Seen.kt`, `RestWatch.kt`, `TreeReader.kt`, `Shots.kt` | [OpenPhoneUse](https://github.com/joungminsung/OpenPhoneUse), `service/` | c178889af0 | MIT, © 2026 joungminsung |
| `core/…/safety/Aim.kt` (ideas, written anew) | OpenPhoneUse, `agent/ToolExecutor.kt` | c178889af0 | MIT |
| `core/…/safety/Words.kt` | [Mika](https://github.com/wangzan101/Mika), `IrreversibleDetector.kt`, `UiWords.kt` | 35e2c485a9 | Apache-2.0, © 2026 wangzan101 |
| `androidApp/…/shell/KeepAlive.kt` | [DSH-Android](https://github.com/jackwener/DSH-Android), `RomKeepAlive.kt` | f826020a4c | Apache-2.0 |
| `androidApp/…/control/AppNameTable.kt` | [Open-AutoGLM](https://github.com/zai-org/Open-AutoGLM), `phone_agent/config/apps.py` | 86f5538298 | Apache-2.0 |
| same file | Mika | 35e2c485a9 | Apache-2.0 |
| same file | [MobileUse](https://github.com/MadeAgents/mobile-use), `app_mapping.py` | f3e6cd29cb | MIT, © 2025 MadeAgents |
| same file | [GELab-Zero](https://github.com/stepfun-ai/gelab-zero), `package_name_map` | read on 2026-12-24 | MIT, © 2025 stepfun-ai |
| same file | [Mobile-Agent](https://github.com/X-PLUG/MobileAgent), package names of v3.5 | read on 2026-12-24 | MIT |

All of them were changed.

## In the iPhone app

| Our file | Origin | Revision | Licence |
|---|---|---|---|
| `ios/Device/Vendored/*`, `ios/Tunnel/*`, `ios/Device/FlightParts.swift` | [Mobile Dive](https://github.com/PallavAg/mobile-dive), `iOS/App`, `iOS/Route` | 761c0b7 | Apache-2.0, © 2026 PallavAg |
| `ios/PhoneKit/Sources/CPhoneLink/include/phonelink.h` | Mobile Dive, `iOS/Native`, and [RoamRun](https://github.com/mh-mobile/RoamRun), `roamrun_device.h` | 761c0b7, v0.15.0 | Apache-2.0 and MIT |
| `ios/PhoneKit/Sources/PhoneKit/AppNames.swift` (table of names) | [iphone-control](https://github.com/Derrors/iphone-control), `apps.rs` | v0.5.5 | MIT |

`FlightOpening.swift` and `RecoveryRoute.swift` are unchanged, the others were changed.

The build of `PhoneAgentDevice` also fetches these; they are not in this repository:

| Project | Revision | Licence |
|---|---|---|
| Mobile Dive, `iOS/Native` and `iOS/Vendor` | 761c0b750521b134b60283cdeb2059842e9780c5 | Apache-2.0 |
| RoamRun, `RoamRunDevice` (inside Mobile Dive) | 4be01ce | MIT |
| iphone-control (inside Mobile Dive) | d4c7221 | MIT |
| [idevice](https://github.com/jkcoxson/idevice) | 89cdb2409643deabab99999286b4c4d091c7c068 | MIT, © Jackson Coxson |

## Read for ideas, nothing copied

mobilerun, Open-AutoGLM's prompts, mobile-use by minitap, Artemis, AndroidWorld, and the papers named in the code comments.
