package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.RouteStep

/** Every sentence this package shows to the owner or writes into the log, in both languages. */
internal class Say(private val lang: Lang) {
    private fun t(zh: String, en: String) = if (lang == Lang.Zh) zh else en
    fun quote(s: String) = t("「$s」", "“$s”")

    /** "点「保存」". [name] is what the element says. */
    fun did(move: Move, name: String = move.target): String {
        val it = if (name.isBlank()) "" else quote(short(name))
        return when (move) {
            is Move.Tap -> if (it.isEmpty()) t("点了一下", "Tapped") else t("点$it", "Tapped $it")
            is Move.Hold -> t("长按$it", "Held $it")
            is Move.Type -> if (it.isEmpty()) t("输入${quote(short(move.text))}", "Typed ${quote(short(move.text))}")
            else t("在${it}里输入${quote(short(move.text))}", "Typed ${quote(short(move.text))} into $it")
            is Move.Scroll -> t("翻页", "Scrolled")
            is Move.Drag -> t("拖动$it", "Dragged $it")
            is Move.OpenApp -> t("打开${quote(move.name)}", "Opened ${quote(move.name)}")
            is Move.OpenPage -> {
                val with = move.values.values.filter { v -> v.isNotBlank() }.joinToString(t("、", ", "))
                t("直接打开${quote(move.name)}", "Went straight to ${quote(move.name)}") + if (with.isEmpty()) "" else t("：$with", ": $with")
            }
            Move.Back -> t("返回", "Went back")
            Move.Home -> t("回到桌面", "Went to the home screen")
            Move.Enter -> t("按键盘上的确认键", "Pressed the keyboard's action key")
            is Move.Wait -> t("等一下", "Waited")
            Move.ReadList -> t("看这一页的内容", "Read this page")
            is Move.Ask, is Move.HandOver, is Move.Done, is Move.GiveUp -> move.toString()
        }
    }

    /** A saved step for the list that the owner reads before saving a shared shortcut: "Tap “Send” (asks you every time)". */
    fun step(saved: RouteStep, risk: Risk): String {
        val step = saved.mapTemplates { t -> rebuild(pieces(t).map { if (it is Piece.Hole) Piece.Hole(it.name) else it }) }
        val s = step.selector
        val name = s?.text?.ifBlank { null } ?: s?.let { t(it.role.zh, it.role.en) }.orEmpty()
        val near = s?.near.orEmpty()
        val state = (step.move as? Move.Tap)?.target
        val what = when {
            step.move == Move.ReadList -> t("从这里起由模型接着做", "From here on, the model takes over")
            step.move is Move.Drag -> t("把${quote(short(name))}调到 ${step.move.target}", "Set ${quote(short(name))} to ${step.move.target}")
            state == ON -> t("把${quote(short(name))}打开", "Turn on ${quote(short(name))}")
            state == OFF -> t("把${quote(short(name))}关掉", "Turn off ${quote(short(name))}")
            else -> did(step.move, name).let { if (lang == Lang.Zh) it else changeVerb(it, order) }
        }
        return what + (if (near.isBlank()) "" else t("（在${quote(short(near))}旁边）", " (next to ${quote(short(near))})")) + when (risk) {
            Risk.Look, Risk.Edit -> ""
            Risk.ReachOut, Risk.Serious -> t("，每次都会先问你", " (asks you every time)")
            Risk.OwnerOnly, Risk.Never -> t("，这一步要你自己来", " (you do this one yourself)")
        }
    }

    /** The same words while it is still going on: "正在点「保存」", "Tapping “Save”". */
    fun doing(did: String): String {
        if (lang == Lang.Zh) return "正在$did"
        return changeVerb(did, ing)
    }

    private fun changeVerb(did: String, to: Map<String, String>): String {
        val verb = did.substringBefore(' ')
        return (to[verb] ?: return did) + did.removePrefix(verb)
    }
    fun nowOn(title: String) = t("现在是 $title", "Now on $title")
    fun holds(text: String) = t("输入框里现在是${quote(short(text))}，和要写的不一样", "The field now says ${quote(short(text))}, which is not what should be there")
    fun noChange() = t("页面没有变化", "Nothing changed on the screen")
    fun checked(name: String) = t("看了${quote(name)}", "Checked ${quote(name)}")
    fun saidNo() = t("你没有同意", "You said no")
    fun alreadySo(name: String, on: Boolean) = if (on) t("${quote(name)}已经是开的", "${quote(name)} was already on") else t("${quote(name)}已经是关的", "${quote(name)} was already off")
    fun set(name: String, percent: Int) = t("把${quote(name)}调到 $percent%", "Set ${quote(name)} to $percent%")
    fun moved(name: String, from: Int, to: Int) = if (from == to) t("${quote(name)}已经是 $to%", "${quote(name)} was already at $to%") else "$name: $from% → $to%"
    fun noValue(name: String) = t("看不到${quote(name)}现在是多少", "${quote(name)} doesn't show its value")
    fun stuckAt(name: String, percent: Int) = t("${quote(name)}停在 $percent%，调不到要的位置", "${quote(name)} stays at $percent% and won't go where it should")
    fun ownerDidIt() = t("你自己完成了这一步", "You did this step yourself")
    fun lookedFor(name: String) = t("往下翻，找${quote(name)}", "Scrolled down to find ${quote(name)}")
    fun lookedForTwins(name: String) = t("往下看有没有另一个${quote(name)}", "Looked further down for another ${quote(name)}")
    fun noTwins() = t("没有", "None")
    fun leftPage(app: String, title: String) = t("${quote(app)}停在${quote(title)}，先退回去", "${quote(app)} was still on ${quote(title)}, so it went back first")
    fun closedPopUp() = t("关掉弹窗", "Closed a pop-up")

    // Why the walk stopped.
    fun begun() = t("这件事已经做了一部分，不会从头再走一遍", "Part of this is already done, so the saved steps are not started again")
    fun missing(name: String) = t("还不知道「$name」是什么", "“$name” has no value yet")
    fun locked() = t("手机锁着", "The phone is locked")
    fun otherPage(expected: String, seen: String) = if (expected.isBlank()) t("现在的页面（$seen）和上次不一样", "This page ($seen) is not the one from last time")
    else t("应该是${quote(expected)}，现在是${quote(seen)}", "Expected ${quote(expected)}, but this is ${quote(seen)}")
    fun gone(name: String) = t("页面上没有${quote(name)}", "${quote(name)} is not on this page")
    fun several(name: String, n: Int) = t("有 $n 个${quote(name)}，分不清是哪一个", "There are $n things called ${quote(name)}, and it is not clear which one is meant")
    fun unknownState(name: String) = t("不知道${quote(name)}该开还是该关", "It is not clear whether ${quote(name)} should be on or off")
    fun readFirst() = t("接下来要先看懂页面内容", "The next step needs someone to read the page")
    fun whichHalf() = t("这个时钟分上午和下午，不确定选对了没有", "This clock has AM and PM, and it is not certain that the right one is chosen")
    fun missed(name: String) = t("${name}没有点到", "$name did not reach its target")
    fun refused(did: String) = t("手机没有接受：$did", "The phone did not accept this: $did")
    fun unsure(did: String) = t("${did}，但不确定有没有成。不会再做第二次", "$did, but it is not certain that it worked. It is not repeated")
    fun endLooksDifferent() = t("步骤都做完了，但最后的页面和上次不一样", "All steps are done, but the last page is not the one from last time")
    fun endUnknown() = t("步骤都做完了，但没有可以核对的结果", "All steps are done, but there is nothing to check the result against")

    // How the walk ended.
    fun declined(did: String) = t("你没有同意，所以停在了「$did」之前", "You said no, so it stopped before this: $did")
    fun stopped() = t("已停下", "Stopped")
    fun yours(why: String) = why.ifBlank { t("这一步要你自己来", "This step is for you to do") }

    // Notes on a draft.
    fun asksEachTime() = t("里面有发送、删除这类步骤，每次都会先问你", "It sends or deletes something, so it asks you every time")
    fun yoursInside() = t("里面有一步要你自己来，比如付款或登录", "One step is for you to do, such as paying or logging in")
    fun modelFrom(step: Int, why: String) = t("第 $step 步起要用模型：$why", "From step $step on it uses the model: $why")
    fun modelAlways(why: String) = t("这次的步骤没法照着重复，每次都要用模型：$why", "The steps can't be repeated as they were, so it always uses the model: $why")
    fun whyNoTrace() = t("那一步没有可以认出来的按钮", "nothing on that step can be found again")
    fun whyFresh(text: String) = t("${quote(short(text))}是当时看页面得来的，下次会不一样", "${quote(short(text))} came from the screen that day and will be different next time")
    fun whyReads() = t("要看了页面才能回答你", "it has to read the page to answer you")
    fun whyYours() = t("那一步是你自己做的", "you did that step yourself")
    fun whySwitch() = t("不知道那个开关该开还是该关", "it is not clear whether that switch should be on or off")
    fun whyUncertain() = t("上次没能确认真的做好了", "last time it could not be confirmed that it really worked")

    // Names for blanks and shortcuts.
    val who = t("谁", "who")
    val time = t("几点", "time")
    val howLong = t("多久", "how long")
    val number = t("多少", "how many")
    val digits = t("号码", "number")
    val words = t("内容", "text")
    val thing = t("什么", "what")
    val email = t("邮箱", "email")
    val link = t("网址", "link")
    fun withText(sentence: String, hole: String) = sentence.trimEnd('。', '.', ' ', '！', '!') + t("，写「{$hole}」", ", with the text “{$hole}”")
    val fallbackName = t("我的捷径", "My shortcut")

    // Reading a shared file.
    fun tooBig() = t("文件太大，不像是捷径", "This file is too big to be a shortcut")
    fun notAShortcut() = t("这不是捷径文件，或者文件坏了", "This is not a shortcut file, or it is damaged")
    fun newer() = t("这个捷径来自更新的版本，先更新应用再导入", "This shortcut comes from a newer version. Update the app first")
    fun unknownMove(name: String) = t("里面有不认识的步骤「$name」，没有导入", "It contains an unknown step, “$name”, so it was not imported")
    fun unknownField(name: String) = t("里面有不认识的内容「$name」，没有导入", "It contains something unknown, “$name”, so it was not imported")
    fun hidden() = t("文件里藏着看不见的字符，没有导入", "The file contains hidden characters, so it was not imported")
    fun badPart(where: String) = t("文件有问题（$where），没有导入", "Something is wrong with this file ($where), so it was not imported")
    fun riskTooLow(step: String, declared: Risk, needed: Risk) = t(
        "文件说它最多只会「${risk(declared)}」，但里面有这一步：$step（${risk(needed)}）。没有导入",
        "The file says the most it does is “${risk(declared)}”, but it contains this step: $step (${risk(needed)}). It was not imported",
    )
    fun forbidden(step: String) = t("里面有不能做的步骤：$step。没有导入", "It contains a step that is never allowed: $step. It was not imported")
    fun goal(text: String) = t("目标：$text", "Goal: $text")
    fun noRoute() = t("没有带步骤，第一次由模型来做，之后就会记住", "It comes without steps. The model does it the first time and the way is remembered")
    fun triggersOff() = t("它带的定时已经关掉，要用的话自己打开", "It came with a schedule. That is switched off; turn it on yourself if you want it")
    fun usualRemoved() = t("它带的预设内容已经去掉，第一次用时你自己填", "Values that came with it were removed. You fill them in the first time")
    fun hasLink() = t("里面有网址，保存前看一眼是不是你要的", "It contains a web address. Check it before you save")
    fun riskIs(risk: Risk) = t("最高会做到：${risk(risk)}", "The most it does: ${risk(risk)}")
    fun firstRun() = t("第一次运行会先请你确认", "The first run asks you to confirm")

    fun risk(r: Risk) = when (r) {
        Risk.Look -> t("只看不改", "look")
        Risk.Edit -> t("改设置或写草稿", "change settings or write drafts")
        Risk.ReachOut -> t("发送、打电话或删除，会先问你", "send, call or delete, and asks first")
        Risk.Serious -> t("难以撤回的操作，会先问你", "things that are hard to undo, and asks first")
        Risk.OwnerOnly -> t("付款、登录这类要你自己来的事", "payments and logins, which you do yourself")
        Risk.Never -> t("不允许的操作", "things that are never allowed")
    }

    companion object {
        /** In a saved step, `target` of a tap on a switch holds the state the switch must end in. */
        const val ON = "on"
        const val OFF = "off"

        private val ing = mapOf(
            "Tapped" to "Tapping", "Held" to "Holding", "Typed" to "Typing", "Scrolled" to "Scrolling", "Dragged" to "Dragging",
            "Opened" to "Opening", "Went" to "Going", "Pressed" to "Pressing", "Waited" to "Waiting", "Read" to "Reading",
            "Checked" to "Checking", "Set" to "Setting", "Closed" to "Closing", "Looked" to "Looking",
        )

        private val order = mapOf(
            "Tapped" to "Tap", "Held" to "Hold", "Typed" to "Type", "Scrolled" to "Scroll", "Opened" to "Open", "Went" to "Go",
            "Pressed" to "Press", "Waited" to "Wait",
        )

        fun short(s: String) = s.replace('\n', ' ').let { if (it.length > 40) it.take(39) + "…" else it }
        fun role(role: Role, lang: Lang) = if (lang == Lang.Zh) role.zh else role.en
    }
}
