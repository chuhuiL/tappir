package dev.phoneagent.core.loop

import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.Direction
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.LogLine
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Risk
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.isoDayNumber

/** Every text of this package. First what the owner reads, then what the model reads. */
internal class Words(val lang: Lang) {
    private fun t(zh: String, en: String) = if (lang == Lang.Zh) zh else en

    fun list(items: Collection<String>) = items.joinToString(t("、", ", "))

    fun aside(s: String) = t("（$s）", " ($s)")

    private fun q(s: String) = if (lang == Lang.Zh) "「$s」" else "“$s”"

    // ---- For the owner: what is going on

    val thinking get() = t("在想下一步", "Thinking")
    val checking get() = t("在核对结果", "Checking the result")
    val waitingForScreen get() = t("在等画面出来", "Waiting for the screen")
    val readingList get() = t("在看完整个列表", "Reading the whole list")
    val yourCall get() = t("等你决定", "Your call")
    val overToYou get() = t("这一步请你来", "Over to you")
    val youFirst get() = t("你先来，我等着", "You first. I'll wait.")
    val starting get() = t("在准备", "Getting ready")
    val readingOn get() = t("接下来看页面上写了什么", "Reading what the page says")
    val takingOver get() = t("页面和上次不一样，改成边看边做", "This page looks different. Working it out.")

    fun tryAgainIn(seconds: Long) = t("没连上，$seconds 秒后再试", "Couldn't connect. Trying again in ${seconds}s.")

    fun doing(move: Move, e: Element?): String {
        val x = q(label(move, e))
        return when (move) {
            is Move.Tap -> t("正在点$x", "Tapping $x")
            is Move.Hold -> t("正在长按$x", "Holding $x")
            is Move.Type -> t("正在填$x", "Filling in $x")
            is Move.Scroll -> t("正在翻页", "Scrolling")
            is Move.Drag -> t("正在拖动", "Dragging")
            is Move.OpenApp -> t("正在打开${move.name}", "Opening ${move.name}")
            is Move.OpenPage -> t("正在打开${move.name}", "Opening ${move.name}")
            Move.Back -> t("正在返回", "Going back")
            Move.Home -> t("正在回桌面", "Going home")
            else -> t("正在操作", "Working")
        }
    }

    fun did(move: Move, e: Element?): String {
        val x = q(label(move, e))
        return when (move) {
            is Move.Tap -> t("点$x", "Tapped $x")
            is Move.Hold -> t("长按$x", "Held $x")
            is Move.Type -> if (e?.secret == true) t("在${x}里输入了内容", "Typed into $x")
                else t("在${x}里输入${q(move.text.short(40))}", "Typed ${q(move.text.short(40))} into $x")
            is Move.Scroll -> when (move.direction) {
                Direction.Down -> t("往下翻", "Scrolled down")
                Direction.Up -> t("往上翻", "Scrolled up")
                Direction.Left -> t("往左翻", "Scrolled left")
                Direction.Right -> t("往右翻", "Scrolled right")
            }
            is Move.Drag -> t("拖动$x", "Dragged $x")
            is Move.OpenApp -> t("打开${move.name}", "Opened ${move.name}")
            is Move.OpenPage -> t("打开${move.name}", "Opened ${move.name}") +
                if (move.values.isEmpty()) "" else aside(list(move.values.map { "${it.key}: ${it.value.short(30)}" }))
            Move.Back -> t("返回", "Went back")
            Move.Home -> t("回到桌面", "Went home")
            Move.Enter -> t("按回车", "Pressed enter")
            is Move.Wait -> t("等了一下", "Waited")
            Move.ReadList -> t("看完整个列表", "Read the whole list")
            is Move.Ask -> t("问你：${move.question}", "Asked you: ${move.question}")
            is Move.HandOver -> t("请你来：${move.reason}", "Handed over: ${move.reason}")
            is Move.Done -> t("说做完了", "Said it was done")
            is Move.GiveUp -> t("放弃", "Gave up")
        }
    }

    private fun label(move: Move, e: Element?): String =
        listOf(e?.text, e?.hint, move.target, e?.role?.let { if (lang == Lang.Zh) it.zh else it.en }).firstOrNull { !it.isNullOrBlank() }?.short(24)
            ?: t("这里", "this spot")

    // ---- For the owner: questions

    val goOn get() = t("继续", "Keep going")
    val stopHere get() = t("停在这", "Stop here")
    val resume get() = t("接着做", "Continue")
    val forget get() = t("算了", "Never mind")
    val useIt get() = t("可以用", "Use it")
    val wrong get() = t("不对", "That's wrong")
    val again get() = t("再来一次", "Do it again")
    val better get() = t("先别", "Don't")
    val begin get() = t("开始", "Start")
    val notNow get() = t("不了", "Not now")

    fun stillGoing(steps: Int) = t("做了 $steps 步，最近没什么进展。还要继续吗？", "$steps steps so far, and little progress lately. Keep going?")
    fun taskCost(spent: Long, limit: Long) = t("这件事已经花了约 ${dollars(spent)}，到了你定的 ${dollars(limit)}。还要继续吗？", "This task has cost about ${dollars(spent)}. Your limit is ${dollars(limit)}. Keep going?")
    fun dayCost(spent: Long, limit: Long) = t("今天一共花了约 ${dollars(spent)}，到了你定的 ${dollars(limit)}。还要继续吗？", "You've spent about ${dollars(spent)} today. Your daily limit is ${dollars(limit)}. Keep going?")
    fun namesakes(name: String, n: Int) = t("有 $n 个${q(name)}，选哪一个？", "There are $n entries for ${q(name)}. Which one?")
    fun nth(text: String, n: Int) = t("$text（第 $n 个）", "$text (no. $n)")
    fun unknownNumber(s: String) = t("要填${q(s)}，但你没说过，手机上也没见过。可以用吗？", "I'm about to enter ${q(s)}, but you didn't mention it and I haven't seen it on the phone. Use it?")
    fun sureAgain(did: String) = t("上次${did}，没看出有没有成功。再来一次吗？", "I couldn't tell whether this worked: $did. Do it again?")
    fun unfinished(said: String) = t("上次做到一半：${q(said.short(40))}。接着做吗？", "I didn't finish this: ${q(said.short(60))}. Continue?")
    val youTouched get() = t("你动过屏幕，我先停手了。接着做吗？", "You used the screen, so I paused. Continue?")
    fun blank(name: String) = t("${name}填什么？", "What should $name be?")
    fun firstRun(name: String) = t("${q(name)}是别人分享的，第一次运行。现在开始吗？", "${q(name)} was shared by someone else and has never run here. Start now?")

    // ---- For the owner: endings

    val done get() = t("做好了。", "Done.")
    fun maybeDone(answer: String) = t("好像做好了，你看一眼。", "I think it's done. Please take a look.") + if (answer.isBlank()) "" else (if (lang == Lang.Zh) "" else " ") + answer
    fun alsoDone(answer: String, extra: String) = maybeDone(answer) + t(" 另外：${extra.trimEnd('。')}。", " Also: ${extra.trimEnd('.')}.")
    fun routeDone(name: String) = t("${name}：做好了。", "$name: done.")
    fun stopped(log: List<LogLine>) = t("停了。", "Stopped.") + soFar(log)
    fun locked(log: List<LogLine>) = t("手机锁屏了，我停在这。", "The phone was locked, so I stopped.") + soFar(log)
    fun lostControl(reason: String) = t("我控制不了手机了：$reason", "I lost control of the phone: $reason")
    fun stuck(page: String, log: List<LogLine>) = t("试了几种办法都没走通，停在${q(page)}。", "I tried several ways and got stuck at ${q(page)}.") + soFar(log)
    fun tooLong(steps: Int, small: Boolean, log: List<LogLine>) =
        t("做了 $steps 步还没做完，先停在这。", "Not finished after $steps steps, so I stopped.") + soFar(log) +
            if (small) t("这件事对手机上的小模型太长，换成云端模型再试。", " This is too long for the small model on the phone. Try a cloud model.") else ""
    fun noAnswer() = t("等了一会儿没等到你，先停在这。", "I didn't hear back, so I stopped here.")
    fun ownerStopped(log: List<LogLine>) = t("好，停在这。", "OK, I'll leave it here.") + soFar(log)
    fun declined(action: String) = t("${q(action)}没得到你的同意，我就停在这了。", "You didn't approve ${q(action)}, so I stopped here.")
    fun yours(reason: String) = t("这一步得你自己来：${reason}。", "This step is yours: $reason.")
    val gaveUp get() = t("这件事我没做成。", "I couldn't do this.")
    val cantSee get() = t("这一屏我读不到内容，做不下去了。", "I can't read this screen, so I can't go on.")
    val phoneLocked get() = t("手机锁着，解锁以后再叫我。", "The phone is locked. Unlock it and ask me again.")
    val noBrain get() = t("还没有可用的模型。到设置里选一个，填好密钥就能用。", "No model is set up yet. Pick one in Settings and add its key.")
    fun noBrainToRead(page: String) = t("${q(page)}后面要看页面上的内容，得靠模型接着做，可现在没有可用的模型。", "After ${q(page)} someone has to read the page. That takes a model, but none is set up.")
    fun noBrainForThis(page: String) = t("${q(page)}和上次不一样，得靠模型接着做，可现在没有可用的模型。", "${q(page)} looks different this time. A model has to take over, but none is set up.")
    val broke get() = t("出了点问题，停在这了。再试一次吧。", "Something went wrong, so I stopped. Please try again.")
    val shortcutGone get() = t("找不到这个快捷指令了，可能已经删掉。", "This shortcut is gone. It may have been deleted.")

    fun brainFailed(f: BrainFailure): String = when (f.kind) {
        BrainFailure.Kind.Key -> t("模型的密钥不对或过期了，到设置里换一个。", "The model's key is wrong or has expired. Change it in Settings.")
        BrainFailure.Kind.Credit -> t("模型账户没有余额了，充值以后再试。", "The model account is out of credit. Top it up and try again.")
        BrainFailure.Kind.ModelName -> t("服务商那边没有这个模型，到设置里检查模型名。", "The provider doesn't know this model. Check its name in Settings.")
        BrainFailure.Kind.NoPictures -> t("这个模型看不了图片。换一个模型，或在设置里关掉截图。", "This model can't see pictures. Choose another, or turn pictures off in Settings.")
        BrainFailure.Kind.Network -> t("试了几次都连不上模型。看看网络，再接着做。", "I couldn't reach the model after several tries. Check the connection, then continue.")
        BrainFailure.Kind.Busy -> t("模型那边太忙，试了几次都没轮上。过一会儿再试。", "The model is too busy right now. Try again in a while.")
        BrainFailure.Kind.BadAnswer -> t("模型连着几次答非所问，停在这了。换个模型试试。", "The model kept giving answers I can't use. Try another model.")
        BrainFailure.Kind.Refused -> t("模型不肯做这件事。换个说法，或换个模型。", "The model declined to do this. Rephrase it or choose another model.")
        BrainFailure.Kind.TooLong -> t("这一屏的内容太多，这个模型装不下。换个更大的模型。", "There is too much on this screen for this model. Choose a larger one.")
        // The brain says it in words for the owner. When it broke instead, there is nothing useful to quote.
        BrainFailure.Kind.Other -> f.message?.short(160)?.ifEmpty { null } ?: t("模型出错了，停在这了。再试一次，或换个模型。", "The model failed, so I stopped. Try again, or choose another model.")
    }

    /** What the phone keeps from this task. */
    private fun soFar(log: List<LogLine>): String {
        val kept = log.filter { it.worked && it.risk >= Risk.Edit }.map { it.did }.distinct().takeLast(3)
        return if (kept.isEmpty()) "" else t("已经做了：${list(kept)}。", " Already done: ${kept.joinToString("; ")}.")
    }

    // ---- For the model: result lines

    val notSure get() = t("没看出变化，不确定有没有点到。", "No visible change, so it is not certain that this landed.")
    /** [line] is null when nothing on the screen shows it. */
    fun handedIn(what: String, line: String?) = t("已提交：$what。", "Submitted: $what. ") + (line ?: t("屏幕上看不出变化，不用重做。", "The screen doesn't show it. No need to do it again."))
    fun sentLate(what: String) = t("当时没看出变化，后来看到已经提交：$what。", "It took a while, but this was submitted: $what.")
    val missed get() = t("没有执行，屏幕变了。", "Not done, the screen had changed.")
    val phoneRefused get() = t("手机没有接受这个动作。", "The phone did not accept this move.")
    fun notDone(why: String) = t("没有执行：$why", "Not done: $why")
    fun ownerSays(answer: String) = t("主人说：$answer", "The owner says: $answer")
    fun ownerDid(page: String) = t("主人自己做了这一步。现在是 $page", "The owner did this step. Now at $page")
    fun fieldSays(text: String) = t("输入框里现在是${q(text.short(60))}，和要输入的不一样", "The field now says ${q(text.short(60))}, which is not what was typed")
    fun wholeList(rows: List<String>, complete: Boolean) =
        (if (complete) t("从上到下（全部）：", "All rows from top to bottom: ") else t("从上到下（后面还有，没读完）：", "Rows from top to bottom, more were not read: ")) + rows.joinToString(t("；", "; ")).short(3000)
    fun listBelow() = t("整个列表读完了，只给你看这一次。要用的内容记进 note。", "The whole list was read and is shown only this once. Put what you need in the note.")

    // ---- For the model: warnings, one at a time

    fun noEffect(did: String, n: Int) = t("${did}试了 $n 次都没有效果，换一种办法。", "$did: tried $n times without effect. Try something else.")
    fun banned(did: String) = t("${did}刚才没有效果，先换别的办法。", "$did had no effect just now. Try something else first.")
    fun changedMeanwhile() = t("你判断的时候页面还没加载完，现在不一样了。看清楚现在的屏幕再说。", "The page was still loading when you judged it, and it looks different now. Read the screen again first.")
    fun notAllowed() = t("现在不能用这个动作，换一个。", "This move isn't available now. Choose another.")
    fun backAndForth() = t("你在两个页面之间来回。两边要用的内容记进 note，或换一条路。", "You keep going back and forth between two pages. Put what you need in the note, or take another way.")
    fun seenOften(page: String, rows: List<String>) = t("${page}这一页看过 3 次了，里面有：${rows.joinToString("、") { it.short(20) }}。别再绕回来。", "You have seen $page 3 times. It has: ${rows.joinToString(", ") { it.short(20) }}. Don't come back to it.")
    fun noProgress(goals: List<String>, pages: List<String>) = t(
        "最近 10 步没有进展。还没完成：${goals.joinToString("；")}。看过：${pages.joinToString("、")}。试试搜索，或换一个应用。",
        "No progress in the last 10 steps. Still open: ${goals.joinToString("; ")}. Seen: ${pages.joinToString(", ")}. Try search, or another app.",
    )
    fun stepsLeft(n: Int) = if (n > 4) t("还剩 $n 步，先做没完成的目标。", "$n steps left. Work on the open goals first.") else t("还剩 $n 步。把能保存的保存好，准备结束。", "$n steps left. Save what can be saved and wrap up.")
    fun already(step: Int, content: String) = t("第 $step 步已经提交过${q(content.short(40))}。这件事已经做过，不要再做一次。", "Step $step already submitted ${q(content.short(40))}. That is done. Don't do it again.")
    fun noSource(s: String) = t("${q(s)}没有在主人的话里或手机上出现过，先去找到它。", "${q(s)} was not in the request or on any screen. Find it first.")
    fun ownerSaysWrong(s: String) = t("主人说${q(s)}不对，不要用它。", "The owner says ${q(s)} is wrong. Don't use it.")
    fun ownerSaysDont() = t("主人说先别重做，去看看结果。", "The owner doesn't want it repeated. Look at the result instead.")
    fun wrongTarget(target: String, n: Int, label: String) = t("你说要点${q(target)}，但 $n 号是${q(label)}。核对编号再来。", "You meant ${q(target)}, but number $n is ${q(label)}. Check the number.")
    fun noElement(n: Int) = t("这一屏没有 $n 号。", "There is no number $n on this screen.")
    fun gone(label: String) = t("${q(label)}已经不在这一屏上了。", "${q(label)} is no longer on this screen.")
    fun noPlace() = t("没说点哪里。用列表里的编号。", "It isn't clear where to tap. Use a number from the list.")
    fun notAField(n: Int) = if (n > 0) t("$n 号不是输入框。", "Number $n is not a field.") else t("没说填哪个输入框。用列表里的编号。", "It isn't clear which field. Use a number from the list.")
    fun noSuchApp(name: String) = t("手机上没有叫${q(name)}的应用。从应用列表里选，名字照抄。", "There is no app called ${q(name)}. Pick one from the app list and copy its name.")
    fun noSuchPage(name: String) = t("没有${q(name)}这个直达页面。从页面列表里选，名字照抄。", "There is no direct page ${q(name)}. Pick one from the page list and copy its name.")
    fun enoughQuestions() = t("这次不能再问主人了。用已知的信息选最稳妥的做法，做不到就 give_up。", "You can't ask the owner again now. Take the safest reading, or give_up.")
    fun askedBefore(answer: String) = t("这个问题问过了。$answer", "You already asked this. $answer")
    fun dialogOpen(page: String) = t("还开着弹窗${q(page)}，先处理它，再说完成。", "The dialog ${q(page)} is still open. Deal with it before you finish.")
    fun unsent(what: String) = t("输入的内容还没保存或发送（$what）。保存或发送以后再说完成。如果这个应用会自动保存，就再说一次完成。", "Typed text was neither saved nor sent ($what). Save or send it before you finish. If this app saves by itself, say done again.")
    fun nothingDone() = t("你什么都没做，也没看到它已经是这样。先去做，或去看一眼。", "You haven't done anything, or seen that it is already so. Do it, or go and look.")
    fun checkSays(missing: String) = t("还差一点：$missing", "Not finished yet: $missing").takeIf { missing.isNotBlank() } ?: t("核对没通过。看一眼结果对不对。", "The check did not pass. Look at the result again.")

    fun resumed(minutes: Long, unsureStep: Int?) =
        (if (minutes > 0) t("停了 $minutes 分钟，屏幕可能变了。", "Paused for $minutes minutes. The screen may have changed.") else t("刚才停了一下，屏幕可能变了。", "There was a short pause. The screen may have changed.")) +
            if (unsureStep == null) "" else (if (lang == Lang.Zh) "" else " ") + unsureStep(unsureStep)
    fun unsureStep(n: Int) = t("第 $n 步不确定有没有做成，先看结果，不要直接重做。", "It is not certain that step $n worked. Look at the result first. Don't just repeat it.")
    val routeSoFar get() = t("前面的步骤已经照上次的路线做完，不要重做。从这一页接着做。", "The steps so far followed a saved route and are done. Don't repeat them. Go on from this page.")

    fun now(at: LocalDateTime): String {
        val time = "${at.hour.toString().padStart(2, '0')}:${at.minute.toString().padStart(2, '0')}"
        val day = at.date.dayOfWeek.isoDayNumber - 1
        return if (lang == Lang.Zh) "${at.date.year}年${at.date.month.ordinal + 1}月${at.date.day}日 星期${"一二三四五六日"[day]} $time"
        else "${DAYS[day]}, ${MONTHS[at.date.month.ordinal]} ${at.date.day}, ${at.date.year}, $time"
    }

    private fun dollars(micro: Long): String {
        val cents = (micro + 5_000) / 10_000
        return "$${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
    }

    /** "继续", "好啊", "yes please". Anything else is a no. */
    fun agrees(answer: String?, choice: String): Boolean {
        fun plain(s: String) = s.filter { it.isLetterOrDigit() }.lowercase().removeSuffix("please").trimEnd { it in "吧啊呀哦嘛的" }
        val a = plain(answer ?: return false)
        return a.isNotEmpty() && (a == plain(choice) || a in YES)
    }

    private companion object {
        val DAYS = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
        val YES = setOf("是", "好", "对", "行", "可以", "嗯", "嗯嗯", "继续", "要", "没问题", "yes", "yeah", "yep", "ok", "okay", "sure", "goahead", "goon", "continue")
    }
}
