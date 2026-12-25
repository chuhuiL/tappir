# 捷径 · Shared shortcuts

[中文](#中文) · [English](#english)

## 中文

每个文件是一个捷径：一句话，加上“做成了是什么样”。下载一个 `.json`，在应用里导入，看一眼它会做什么，保存，以后点一下就做。

| 文件 | 做什么 |
|---|---|
| [带伞吗](zh/umbrella.json) | 今天会不会下雨，要不要带伞 |
| [谁最占地方](zh/what-eats-space.json) | 最占空间的三样，只看不删 |
| [午睡](zh/nap.json) | 打开勿扰，倒计时 |
| [夜里看书](zh/read-at-night.json) | 深色、护眼、暗一点 |
| [打给一个人](zh/call-someone.json) | 放一个在爸妈的桌面上 |

这些文件都没有带步骤：第一次由模型来做，做成以后你的手机会记住怎么走，之后自己照着走。要看了页面才能回答的（前两个），最后一步每次还是要用模型。

### 分享你自己的

1. 在应用里点捷径的“分享”，得到一个 `.json`。名字、号码、你写过的内容会自动去掉，变成要填的空。
2. **自己打开文件读一遍。** 自动去除认得出常见的写法，认不出你给朋友起的外号。`sentence`、`name`、`about` 三处最值得看。
3. 放进 `zh/`（英文的放 `en/`），文件名用小写英文和短横线，比如 `call-someone.json`。
4. 运行检查：`./gradlew :core:jvmTest --tests "dev.phoneagent.core.shortcut.GalleryTest"`
5. 提一个 pull request，写上在哪台手机、哪个系统版本上跑通过。

### 文件长什么样

```json
{
  "format": 1,
  "id": "call-someone",
  "name": "打给一个人",
  "icon": "📞",
  "sentence": "打电话给{谁}",
  "blanks": [{ "name": "谁", "kind": "Person" }],
  "goals": ["正在给{谁}打电话"],
  "risk": "ReachOut",
  "about": "拨出之前会先问。"
}
```

- `sentence` 是最重要的，写成你会对人说的话。花括号里是每次可以改的部分。
- `goals` 是怎样才算做成。写看得见的结果，不写步骤。
- `risk` 是它最多会做到哪一步：`Look` 只看（不写就是它），`Edit` 改设置或写草稿，`ReachOut` 发送、打电话、删除，`Serious` 很难撤回，`OwnerOnly` 付款和登录。写低了导入时会被拒绝。
- `kind` 可以是 `Text`、`Person`、`Number`、`Time`、`Choice`（再加 `choices`）。
- 有步骤的话在 `routes` 里，由应用写出来，一般不用手改。

### 不收什么

- 带真人姓名、电话、地址、聊天内容的
- 群发、刷量、自动付款、抢购、绕过验证码的
- 只对你自己的账号有用的

## English

Each file is one shortcut: one sentence, plus what it looks like when it is done. Download a `.json`, import it in the app, read what it will do, save it. From then on it is one tap.

| File | What it does |
|---|---|
| [Umbrella?](en/umbrella.json) | Will it rain today, do I need an umbrella |
| [What eats my storage](en/what-eats-space.json) | The three biggest things on the phone. Looks, deletes nothing |
| [Nap](en/nap.json) | Do Not Disturb and a timer |
| [Reading in bed](en/read-at-night.json) | Dark, warm, dim |
| [Call one person](en/call-someone.json) | One for the home screen of a parent's phone |

These files come without steps. The model does the task the first time, your phone remembers the way and walks it by itself from then on. Where the point is an answer (the first two), the model still reads the last page every time.

### Share your own

1. Tap Share on a shortcut in the app. You get a `.json`. Names, numbers and what you wrote are taken out and turned into blanks.
2. **Open the file and read it yourself.** The clean-up knows the usual patterns. It doesn't know the nickname you gave a friend. Look at `sentence`, `name` and `about` first.
3. Put it into `en/` (Chinese ones into `zh/`). File names are lower case with hyphens, like `call-someone.json`.
4. Run the check: `./gradlew :core:jvmTest --tests "dev.phoneagent.core.shortcut.GalleryTest"`
5. Open a pull request and say which phone and which system version it worked on.

### What a file looks like

```json
{
  "format": 1,
  "id": "call-someone",
  "name": "Call one person",
  "icon": "📞",
  "sentence": "Call {who}",
  "lang": "En",
  "blanks": [{ "name": "who", "kind": "Person" }],
  "goals": ["A call to {who} is being made"],
  "risk": "ReachOut",
  "about": "It asks before it dials."
}
```

- `sentence` matters most. Write it the way you would say it to a person. Braces hold what may change from run to run.
- `goals` say how to tell that it worked. Name results you can see, not steps.
- `risk` is the most it will do: `Look` (the default), `Edit` for settings and drafts, `ReachOut` for sending, calling and deleting, `Serious` for things that are hard to undo, `OwnerOnly` for payments and logins. A file that claims less than its steps do is refused on import.
- `kind` is `Text`, `Person`, `Number`, `Time` or `Choice` (add `choices`).
- Steps, if there are any, are in `routes`. The app writes them; there is rarely a reason to edit them by hand.

### What we don't take

- Real names, numbers, addresses or chats
- Mass messages, fake engagement, automatic payments, sniping sales, getting around captchas
- Things that only work with your own account
