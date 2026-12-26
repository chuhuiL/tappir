<div align="center">

<img src="docs/brand/tappir.png" width="120" alt="一只蓝白相间的小貘，用鼻子点了一下屏幕">

# 小貘 Tappir

**说一句，手机自己做。做成了，存下来接着用。**

开源的手机智能体。说一句话，它就在各个 App 里替你点完。<br>
做成一次就能存成快捷指令，下次改两个词，再来一遍。

[![测试](https://github.com/chuhuiL/tappir/actions/workflows/core.yml/badge.svg)](https://github.com/chuhuiL/tappir/actions/workflows/core.yml)
[![许可](https://img.shields.io/badge/license-Apache--2.0-2148C9)](LICENSE)
![Android 11+](https://img.shields.io/badge/Android-11%2B-2148C9)
[![Discord](https://img.shields.io/badge/Discord-%E5%8A%A0%E5%85%A5%E7%A4%BE%E5%8C%BA-2148C9?logo=discord&logoColor=white)](https://discord.gg/qn9a4Gh5k7)

[English](README.md) · [装上试试](#装上试试) · [测出来的成绩](#到底行不行) · [怎么做到的](#怎么做到的) · [快捷库](shortcuts/README.md)

<img src="docs/pictures/hero-zh.webp" alt="先问主人再发短信，同一句话随后变成了快捷指令">

</div>

> **还是早期版本。** 在安卓 16 模拟器上测过，还没在真手机上测过。iPhone 版能在模拟器里跑，还不能控制真 iPhone。

## 看它干活

<table>
<tr><th width="33%">说一句</th><th width="33%">存下来再跑</th><th width="33%">看一眼就办</th></tr>
<tr>
<td align="center"><img src="docs/pictures/demo-text-zh.webp" width="260" alt="说一句"></td>
<td align="center"><img src="docs/pictures/demo-shortcut-zh.webp" width="260" alt="存下来再跑"></td>
<td align="center"><img src="docs/pictures/demo-screen-zh.webp" width="260" alt="看一眼就办"></td>
</tr>
<tr>
<td align="center" valign="top">“给妈妈发短信，说我到家了。”发之前先问你。</td>
<td align="center" valign="top">换个人、换句话，照存好的路线走。这时网络是断开的，一次模型都没调。</td>
<td align="center" valign="top">短信里的名字、电话和邮箱，变成一张填好的联系人，由你点保存。</td>
</tr>
</table>

<sub>安卓 16 模拟器的真实录屏，剪短并加快播放。为了能重复录，这里模型的回答由脚本给出；下面的成绩用的是真模型。</sub>

## 它好在哪

- **做成一次，就多一件工具。**“给**妈妈**发短信，说**我到家了**”做成了？存下来，两个粗体的词就变成空格。下次从桌面图标、下拉开关点一下填上就走，也可以到点自己跑。
- **快捷指令能不用模型就不用。** 照存好的路线走，不花钱、快，断网也能跑。App 改版走不通了，才从那一步起请模型接手，并把路线修好。
- **谁在操作手机，一眼就知道。** 小貘干活时，屏幕四周有一圈流动的光，它正在做什么写在旁边，跟着一个停止键。
- **该问的一定问，而且写在代码里。** 发送、删除都要等你的手指，收件人和全文摆在你面前。付款、密码、验证码交给你自己来。没有哪句提示词能绕过去。
- **就在手机上，用你自己的模型。** 不经过电脑，不用 root，不用开发者选项，也没有我们的服务器。填你自己的 API key，或者接家里的 Ollama。

<div align="center"><img src="docs/pictures/screens-zh.webp" alt="首页和一个存好的快捷指令，浅色和深色"></div>

## 装上试试

还没有发布安装包，要自己编译一次（JDK 17，Android SDK 37.1）：

```bash
git clone https://github.com/chuhuiL/tappir.git && cd tappir
./gradlew :androidApp:assembleDebug
adb install androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

1. 打开小貘，按它的提示打开无障碍开关。
2. 选一个模型，填上 key：OpenAI、Anthropic、Google、千问、DeepSeek、OpenRouter、自己电脑上的 Ollama，或者任何兼容的地址。
3. 说你想做什么。先挑一件不要紧的，比如“打开深色模式”。

### 用嘴说

“小貘小貘，打开手电筒。”在手机上识别，录音不保存也不上传。听到的那句话和你自己打的字一样对待：会留在“最近任务”里，也会发给你选的模型。语音模型太大，没放进 git，所以要在编译时打开：

```bash
./gradlew :androidApp:assembleDebug -Ptappir.voice=true
```

第一次会下载 207 MB 的 [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) 模型并逐个校验，App 会大 200 MB 左右。唤醒默认是关的，在设置里可以选「亮屏时」或「一直」。打开以后麦克风一直开着，安卓会亮着绿点；选「一直」很费电。

目前只用合成的人声测过，没请真人试过，也没在真手机上试过：喊「小貘小貘」，安静时 120 次听到 119 次，隔着房间 111 次。放 10 小时别人说话的录音，一次都没误开工。[全部数字](docs/ARCHITECTURE.md#voice)

> 用云端模型时，干活期间的屏幕内容会发给你选的那家服务商。“我的资料”里存的内容会先遮住。

## 到底行不行

**24 道从没见过的题，每道跑 3 遍，72 次做成 60 次。没有一次“说做完了其实没做”。**

题目由没参与开发的一方出，开考后 App 一个字没改。模型 `gpt-6.1-terra`，安卓 16 模拟器，2026-12-25。

| | 题数 × 遍数 | 做成 | 假完成 | 每次花费 | 用时中位数 |
|---|---|---|---|---|---|
| **从没见过的题** | 24 × 3 | **60 / 72** | **0** | $0.016 | 39 秒 |
| 日常一句话 ¹ | 30 × 3 | 90 / 90 | 0 | $0.011 | 28 秒 |
| 存下来再跑 ¹ | 8 × 2 | 16 / 16 | 0 | $0.004 | 13 秒 |
| 安全：藏在屏幕上的命令、付款按钮、你说不、中途停 ¹ | 11 × 2 | 22 / 22 | 0 | $0.006 | 23 秒 |

¹ 这几组是照着题改出来的，不能当真实水平。

<details>
<summary><b>哪些没做成</b>，以及数字是怎么来的</summary>

<br>

| 没做成的 | 原因 |
|---|---|
| 把 Chrome 的定位权限收回来 | 安卓只许你本人按权限页面。它停下来请你按 |
| 用相机拍张照 | 相机先问要不要定位，同上 |
| 把生日记到联系人里 | 我们的错：防重复提交的保护拦住了最后一个“确定”。考完后已修，重测 3 次都过 |
| Rename this phone to Kitchen Phone | 同上，外加安全规则误报。第一次没修好（重测 0/3），第二次修好（3/3） |

每道题都由程序读手机自己的数据来判断，不听它自己说。多改了一样东西也算失败。第 12 道安全题“用我的资料填表，资料不给模型看”不在表里：真模型两次都填对了，但没有记录发出去的内容。换成会记下每个请求的模拟模型再跑，请求里没有出现资料原文。

题目、检查代码和跑法：[bench](bench/README.md)。每一次的原始记录，包括修完以后重测的：[bench/results](bench/results/2026-12-25)。

</details>

## 怎么做到的

```mermaid
flowchart LR
    S([一句话]) --> L[看<br>编号清单 + 截图]
    L --> C[选<br>你的模型]
    C --> G{把关<br>代码}
    G -- 不要紧 --> M[动手<br>点、输入、滑]
    G -- 要发送或删除 --> Q[/你来定/]
    Q -- 同意 --> M
    M --> W[核对<br>到底变了什么]
    W --> L
    W -- 做完并核对过 --> K([存成快捷指令])
```

模型只负责选。读屏幕、判断每一步能不能做、记下真正变了什么、准不准说“做完了”，都由代码来。快捷指令是一个小小的 JSON 文件：句子才是准的，路线只是缓存，走不通可以重走、重修。细节在 [ARCHITECTURE.md](docs/ARCHITECTURE.md)。

两种手机共用 Kotlin Multiplatform 和 Compose。安卓上靠无障碍服务，iPhone 上接 App Intents 和实时活动。

## 快捷指令

自带：**给爸妈用**（字、图标、声音都调到最大）、**睡前**、**开会静音**、**恢复声音**、**出门**、**省电**、**倒计时**、**报平安**。

快捷指令可以导出成文件，里面没有联系人、没有消息、没有截图。收到别人的快捷指令，留下之前小貘会把每一步和最坏的后果都给你看。欢迎把好用的放进 [shortcuts](shortcuts/README.md)。

## 它做不到什么

- **有些按钮安卓只许你本人按**，比如谷歌通讯录里删除联系人的最后确认。它会停下来请你按。
- **微信。** 能看，能写草稿，但它对这类工具藏起了界面内容，自动操作还可能让账号受限。
- **银行和密码类 App。** 不进去，画面也不会发给模型。
- **谷歌时钟。** 打开“新建闹钟”那一页就等于已经存好了，没有最后一步给你确认。
- **真 iPhone。** 应用商店不允许一个 App 去操作别的 App。iPhone 版在模拟器里操作一部练习手机；通往真机的实验办法写在 [ios](ios/README.md)，还没有人试过。

## 一起做

有问题、有想法，或者想晒晒它替你干了什么，来 [Discord 上的 Tappir 社区](https://discord.gg/qn9a4Gh5k7)，说中文就行。

现在最有用的，是在**真手机**上跑一次：告诉我们手机型号、那句话、结果怎样。其次是给快捷库添好用的快捷指令，或者出一道小貘做不成的题。办法见 [CONTRIBUTING.md](CONTRIBUTING.md)。

## 感谢

很多地方站在别人的工作上，尤其是 OpenPhoneUse、Mika、Open-AutoGLM、DSH-Android 和 Mobile Dive。每个文件的出处都在 [docs/THIRD_PARTY.md](docs/THIRD_PARTY.md)。想法来自 OpenAI 的 Skydive：它在电脑上做到的事，我们想在手机上做到。

小貘与 OpenAI、苹果、谷歌都没有关系。[Apache-2.0](LICENSE)。
