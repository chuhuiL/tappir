<!-- 名字还没定，暂用 Phone Agent。 -->
# Phone Agent

**说一句话，手机自己做完。做成一次就能存下来，以后点一下再做一次。**

[English](README.md) · [架构](docs/ARCHITECTURE.md) · [测试怎么做的](bench/README.md) · [快捷库](shortcuts/README.md)

![界面](docs/pictures/ui/overview-zh.png)

- **不用电脑，不用 root，不用开发者选项。** 安卓上只要打开一个无障碍开关。
- **用你自己的模型。** 填上自己的 API key，中间没有我们的服务器。家里电脑上的 Ollama 也能接。
- **存下来的快捷不用模型。** 不花钱，断网也能跑。App 改版走不通了，模型接手一次，把路线修好。
- **该问的一定问。** 发送、删除之前先问你，付款、密码、验证码交给你自己来。这些写在代码里，不靠提示词。

> **还是早期版本。** 目前只在安卓 16 模拟器上测过，没有在真手机上测过。iPhone 版能在模拟器里跑，还不能控制真 iPhone。

## 测出来的成绩

@@RESULTS_ZH@@

每道题都由程序读手机自己的数据来判断，不听它自己说。多改了一样东西也算失败。题目、检查代码和跑法都在 [bench](bench/README.md)，你可以自己重跑一遍。

## 快捷怎么用

1. 说“给李娜发短信，说我晚十分钟到”。它做完了，点 **存成快捷**。
2. 它自动变成“给 `谁` 发短信，说 `内容`”。
3. 下次点一下图标，填个名字就走。桌面图标、下拉开关、每天定时都可以。

导出的文件里没有联系人、没有消息、没有截图。欢迎把好用的放进 [shortcuts](shortcuts/README.md)。

自带的几个：给爸妈用（字和图标调大）、睡前、开会静音、出门、省电、倒计时。

## 装上试试

还没有发布安装包。自己编译（需要 JDK 17 和 Android SDK 36.1）：

```
./gradlew :androidApp:assembleDebug
adb install androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

打开 App，按提示打开无障碍开关，选一个模型，填上 key。

## 它做不到什么

- **有些按钮安卓只许你本人按**，比如谷歌通讯录里删除联系人的确认。它会停下来请你按。
- **微信**：能看，能写草稿，但界面信息不可靠，自动操作还可能让微信限制账号。不建议用。
- **银行和密码类 App**：不进去，画面也不会发给模型。
- **谷歌时钟**：打开“新建闹钟”那一页就等于已经存好了，不会再等你确认。
- 用云端模型时，**干活期间的屏幕内容会发给你选的那家服务商**。“我的资料”里存的内容会先遮住。

## 感谢

很多地方站在别人的工作上，尤其是 OpenPhoneUse、Mika、Open-AutoGLM、DSH-Android 和 Mobile Dive。每个文件的出处都在 [docs/THIRD_PARTY.md](docs/THIRD_PARTY.md)。

想法来自 OpenAI 的 Skydive：它在电脑上做到的事，我们想在手机上做到。本项目与 OpenAI、苹果、谷歌都没有关系。

[Apache-2.0](LICENSE)
