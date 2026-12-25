# Results of 2026-12-25

One line for each run. Model `gpt-6.1-terra`, Android 16 emulator. `app` is the commit that was tested.

| File | What it is |
|---|---|
| `unseen.json` | The exam: 24 tasks the app had never seen, 3 runs each. 60 of 72 right. The app was not touched in between |
| `tuned.json` | The tasks the app was developed with |
| `after-repairs.json` | All 45 runs after two mistakes found by the exam were repaired: 42 right |

About the repairs: adding a birthday (U08) went right in 3 of 3 runs after the first repair. Renaming the phone (U19) still failed in 3 of 3 after it, because a safety rule raised a false alarm as well; after the second repair it went right in 3 of 3. These runs are not part of the exam's score.
