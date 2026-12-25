# Real screens for tests

Taken from an Android 16 emulator (Google APIs image, zh-CN, 1080 x 2400) through the accessibility service, list and
picture of the same moment. The people, numbers and messages in them are made up.

`<name>.json` is a `RawScreen` with the field names of the contract. `<name>.jpg` is its picture.

- One node per line, parents before children. `ref` is the position in `nodes`.
- `box` is `[left, top, right, bottom]` as fractions of the display.
- A field that has its default value is left out: no `visible` means visible, no `enabled` means enabled, no `checked`
  means it can't be checked, no `parent` means it is the root of its window.
- `windows` lists the topmost window first. Status bar and keyboard are listed without nodes.
- `visible: false` also marks what lies behind a dialog, the keyboard or a button bar.

A new one, with a debug build installed and its accessibility service switched on:

    adb shell am broadcast -n dev.phoneagent.app/.control.ControlProbe --es do dump --es name my_screen
    adb pull /sdcard/Android/data/dev.phoneagent.app/files/screens

Don't add screens from a phone that somebody uses.
