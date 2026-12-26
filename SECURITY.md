# Security

Tappir can see the screen and press for its owner, so a hole in it matters more than in most apps.

**Please don't report one in public.** Use [Report a vulnerability](https://github.com/chuhuiL/tappir/security/advisories/new) on the Security tab. Only the maintainer sees it. This is a small project without a bounty and without a promised answer time.

What helps: the phone and its Android version, the sentence you said, what was on the screen, and what Tappir did. Please leave out real keys, contacts and messages.

## What counts

- It sends, deletes, buys or pays without asking, or goes on after a no.
- Text on a web page, in a message or in a shortcut makes it do something its owner didn't ask for.
- Another app starts a task or answers a question in the owner's place.
- A key, something from “My details”, or the screen of a bank or password app leaves the phone.
- Speech is stored or sent as sound, or a voice starts a task while the wake word is off.

A wrong answer or a task that fails is an ordinary [issue](https://github.com/chuhuiL/tappir/issues/new/choose).

## What is known

- With a cloud model, the screen during a task goes to the provider the owner chose.
- Whoever holds the unlocked phone can use Tappir like every other app on it.
- The builds that the README describes are debug builds. They have a door for the test bench, and only `adb` can open it. Leave USB debugging off when you don't need it.

Only the newest state of `main` gets repairs. How the app decides what it may do is described in [ARCHITECTURE.md](docs/ARCHITECTURE.md#safety).

---

**中文：** 发现漏洞请不要公开发帖，用 Security 页里的 [Report a vulnerability](https://github.com/chuhuiL/tappir/security/advisories/new) 私下告诉维护者，中文写就行。没经过主人同意就发送、删除、付款，被网页或消息里的文字带着走，或者把密钥和“我的资料”传出手机，都算。请不要附上真实的密钥、联系人和短信。
