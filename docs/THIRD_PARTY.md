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

## The voice parts

Not in this repository. A build with `-Ptappir.voice=true` fetches them, checks their SHA-256 and puts them into the APK; the addresses are in `androidApp/build.gradle.kts`.

| What | Origin | Version | Licence |
|---|---|---|---|
| Speech engine, with ONNX Runtime inside | [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx), Android library with ONNX Runtime linked in | 2.0.3 | Apache-2.0; [ONNX Runtime](https://github.com/microsoft/onnxruntime) 1.28.2: MIT, © Microsoft Corporation |
| Model that waits for the wake word, 5.4 MB | [icefall-kws-zipformer-zh-en-3M-2025-12-20](https://www.modelscope.cn/models/pkufool/icefall-kws-zipformer-zh-en-3M-2025-12-20) by pkufool, packed by sherpa-onnx | chunk 16, left 64, int8 | "Apache License 2.0" on its ModelScope page. The page does not say what it was trained on |
| Model that writes the sentence, 169 MB | [X-ASR-zh-en](https://huggingface.co/GilgameshWind/X-ASR-zh-en) by GilgameshWind, packed by sherpa-onnx | streaming, 480 ms, int8, 2026-06-05 | Apache-2.0 |

Linked into the engine, as the build files of sherpa-onnx 2.0.3 name them:

| Library | Version | Licence |
|---|---|---|
| [ONNX Runtime](https://github.com/microsoft/onnxruntime) | 1.28.2 | MIT, [text](licenses/ONNX-Runtime-MIT.txt). It contains code of others: [its own notices](licenses/ONNX-Runtime-ThirdPartyNotices.txt) |
| [kaldi-native-fbank](https://github.com/csukuangfj/kaldi-native-fbank), [kaldi_native_io](https://github.com/csukuangfj/kaldi_native_io), [kaldi-hmm-gmm](https://github.com/csukuangfj/kaldi-hmm-gmm), [kaldi-decoder](https://github.com/k2-fsa/kaldi-decoder), [kaldifst](https://github.com/k2-fsa/kaldifst) | 1.23.1, 1.23.2, 1.2.1, 0.4.0, 1.9.0 | Apache-2.0 |
| [OpenFst](https://github.com/csukuangfj/openfst), © 2005-2026 Google LLC | 1.8.5 | Apache-2.0 |
| [simple-sentencepiece](https://github.com/pkufool/simple-sentencepiece) | 0.7 | Apache-2.0 |
| [JSON for Modern C++](https://github.com/nlohmann/json), © 2013-2026 Niels Lohmann | 3.12.0 | MIT, [text](licenses/sherpa-onnx-parts.txt) |
| [utf8proc](https://github.com/JuliaStrings/utf8proc) | 2.12.0 | MIT, with Unicode data, [text](licenses/sherpa-onnx-parts.txt) |
| [hclust-cpp](https://github.com/csukuangfj/hclust-cpp), © 2011 Daniel Müllner, © 2018 Christoph Dalitz | 2026-02-25 | BSD-2-Clause, [text](licenses/sherpa-onnx-parts.txt) |
| [KISS FFT](https://github.com/mborgerding/kissfft), © 2003-2010 Mark Borgerding | febd4ca | BSD-3-Clause, [text](licenses/sherpa-onnx-parts.txt) |
| [Eigen](https://gitlab.com/libeigen/eigen) | 5.0.1 | **MPL-2.0**, unchanged. Its source: https://gitlab.com/libeigen/eigen/-/archive/5.0.1/eigen-5.0.1.tar.gz. The text is in the notices of ONNX Runtime |

Eigen is the only part that is not under an Apache, MIT or BSD licence. The MPL asks that whoever gets the APK can find the source of Eigen; the address above and in [NOTICE](../NOTICE) does that. It asks nothing of our own code.

Stay at sherpa-onnx 2.0 or newer: older versions contain espeak-ng, which is GPL-3.0. In the library that is fetched here only messages about it are left, none of its code.

The end of a sentence is found by loudness against the room and the loudest voice. That idea is from [Codync](https://github.com/leepokai/Codync)'s `PauseDetector` (Apache-2.0); the code is our own.

## In the iPhone app

| Our file | Origin | Revision | Licence |
|---|---|---|---|
| `ios/Device/Vendored/*`, `ios/Tunnel/*`, `ios/Device/FlightParts.swift` | [Mobile Dive](https://github.com/PallavAg/mobile-dive), `iOS/App`, `iOS/Route` | 761c0b7 | Apache-2.0, © 2026 PallavAg |
| `ios/PhoneKit/Sources/CPhoneLink/include/phonelink.h` | Mobile Dive, `iOS/Native`, and [RoamRun](https://github.com/mh-mobile/RoamRun), `roamrun_device.h` | 761c0b7, v0.15.0 | Apache-2.0 and MIT |
| `ios/PhoneKit/Sources/PhoneKit/AppNames.swift` (table of names) | [iphone-control](https://github.com/Derrors/iphone-control), `apps.rs` | v0.5.5 | MIT |

`FlightOpening.swift` and `RecoveryRoute.swift` are unchanged, the others were changed.

The build of `TappirDevice` also fetches these; they are not in this repository:

| Project | Revision | Licence |
|---|---|---|
| Mobile Dive, `iOS/Native` and `iOS/Vendor` | 761c0b750521b134b60283cdeb2059842e9780c5 | Apache-2.0 |
| RoamRun, `RoamRunDevice` (inside Mobile Dive) | 4be01ce | MIT |
| iphone-control (inside Mobile Dive) | d4c7221 | MIT |
| [idevice](https://github.com/jkcoxson/idevice) | 89cdb2409643deabab99999286b4c4d091c7c068 | MIT, © Jackson Coxson |

## Read for ideas, nothing copied

mobilerun, Open-AutoGLM's prompts, mobile-use by minitap, Artemis, AndroidWorld, and the papers named in the code comments.
