package dev.phoneagent.core.safety

import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.Policy
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.RouteStep
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.TaskRecord
import dev.phoneagent.core.contract.Verdict
import dev.phoneagent.core.contract.WindowKind
import dev.phoneagent.core.safety.Deed.Companion.worse
import kotlin.math.abs

/**
 * Decides from the words at the target, the words of the dialog around it, the app in front, what was typed and what
 * the model calls the target. The highest class wins, so the model's words can raise it and never lower it.
 *
 * [ownIds] and [ownNames] are this app's own package names and the names people see.
 */
class DefaultPolicy(private val ownIds: Set<String>, ownNames: Set<String> = emptySet()) : Policy {
    private val ownNames = ownNames.map(::plain).toSet()

    override fun judge(move: Move, screen: Screen, task: TaskRecord, lang: Lang): Verdict {
        if (move is Move.HandOver) return Verdict.HandOver(move.reason)
        val page = Page(screen, task)
        val deed = deed(move, page, task)
        return when (deed.risk) {
            Risk.Look, Risk.Edit -> Verdict.Go
            Risk.ReachOut, Risk.Serious -> Verdict.Ask(page.question(deed, target(move, page), (move as? Move.Type)?.text, lang))
            Risk.OwnerOnly -> Verdict.HandOver(page.handOver(deed, lang))
            Risk.Never -> Verdict.Refuse(page.handOver(deed, lang))
        }
    }

    /** The class alone, for the log and for showing what a saved step would do. */
    fun risk(move: Move, screen: Screen, task: TaskRecord): Risk =
        if (move is Move.HandOver) Risk.OwnerOnly else deed(move, Page(screen, task), task).risk

    /** What the words of a saved step tell before anybody runs it. The real page can still raise it. */
    fun risk(step: RouteStep): Risk {
        val s = step.selector
        val target = s?.let { Element(1, 1, it.role, it.text, viewId = it.viewId, box = MIDDLE, canTap = it.role != Role.Input, canType = it.role == Role.Input) }
        val title = Element(0, 0, Role.Title, step.on.title, box = TOP)
        val screen = Screen(RawScreen(0, 0, step.on.app, ""), step.on.title, listOfNotNull(title, target), fingerprint = "")
        val move = when (val m = step.move) {
            is Move.Tap -> if (target == null) m else m.copy(element = 1)
            is Move.Hold -> if (target == null) m else m.copy(element = 1)
            is Move.Type -> if (target == null) m else m.copy(element = 1)
            else -> m
        }
        return risk(move, screen, TaskRecord("", "", Lang.En, 0))
    }

    private fun target(move: Move, page: Page): Element? = when (move) {
        is Move.Tap -> page.target(move.element, move.at)
        is Move.Hold -> page.target(move.element, move.at)
        is Move.Type -> page.screen.element(move.element) ?: page.field
        is Move.Drag -> page.screen.at(move.from)
        Move.Enter -> page.focused ?: page.field
        else -> null
    }

    private fun Page.target(number: Int, at: Point?) = if (number > 0) screen.element(number) else at?.let(screen::at)

    private fun deed(move: Move, page: Page, task: TaskRecord): Deed {
        val screen = page.screen
        when (move) {
            is Move.Ask, is Move.HandOver, is Move.Done, is Move.GiveUp, is Move.Wait -> return Deed.Read
            else -> if (screen.raw.locked) return Deed.Locked
        }
        when (move) {
            Move.Home, Move.Back -> return Deed.Read
            is Move.OpenApp -> return openApp(move.name)
            is Move.OpenPage -> return openPage(move, page, task)
            else -> Unit
        }
        if (screen.app in ownIds) return Deed.OwnApp
        if (move !is Move.Scroll && screen.keptByAndroid) return Deed.KeptByAndroid
        if (Apps.offLimits(screen.app, screen.raw.appName)) return Deed.OffLimits
        return when (move) {
            is Move.Tap -> worse(touch(page, move.element, move.at, move.target, hold = false), if (move.commits) Deed.Commit else Deed.Read)
            is Move.Hold -> worse(touch(page, move.element, move.at, move.target, hold = true), if (move.commits) Deed.Commit else Deed.Read)
            is Move.Type -> worse(type(page, move, task), said(page, move.target, target(move, page)))
            is Move.Drag -> worse(drag(page, move), said(page, move.target, target(move, page)))
            Move.Enter -> enter(page)
            else -> Deed.Read
        }
    }

    /**
     * A window of which Android gives us the frame but no word: permission questions, the Wi-Fi page on Android 16, and dialogs whose app has marked
     * them as sensitive, such as deleting a contact. Apps that hide their whole list, such as WeChat, give no frame.
     */
    private val Screen.keptByAndroid get() = !raw.locked && (app.isEmpty() || dialogOpen && raw.nodes.isNotEmpty()) &&
        elements.none { it.number > 0 || it.role != Role.Dialog && it.text.isNotEmpty() }

    /** The name alone or with something behind it: "Phone Agent 已开启". */
    private fun own(name: String) = name in ownIds || plain(name).let { n -> ownNames.any { n == it || n.startsWith("$it ") } }

    private fun openApp(name: String) = when {
        own(name) -> Deed.OwnApp
        Apps.offLimits(name, name) -> Deed.OffLimits
        else -> Deed.Read
    }

    /** A page the phone opens by itself, such as 设置/蓝牙. The values can carry data out or hide another kind of link. */
    private fun openPage(move: Move.OpenPage, page: Page, task: TaskRecord): Deed {
        val parts = move.name.split('/').map(::Label)
        if (parts.any { own(it.text) || Apps.offLimits("", it.text) }) return openApp(parts.first { own(it.text) || Apps.offLimits("", it.text) }.text)
        val never = (SETTINGS_WORDS + FIXED_WORDS).filter { it.deed.risk == Risk.Never }.firstOrNull { w -> parts.any(w::fits) }
        if (never != null) return never.deed
        return move.values.values.map { value ->
            when {
                ODD_LINK.containsMatchIn(value) -> Deed.OddLink
                else -> carries(value, page, task)
            }
        }.fold(Deed.Read, ::worse)
    }

    /** Numbers that must not leave the phone unless the owner said them. */
    private fun carries(text: String, page: Page, task: TaskRecord): Deed {
        val said = (listOf(task.said) + task.ownerSaid + task.blanks.values).joinToString("\n").filterNot { it == ' ' || it == '-' }
        // A mail shows the code as a line of its own below the sentence about it, so the page is read as one text.
        val seen = listOf(page.screen.elements.joinToString("\n") { it.text }) + task.notes + task.log.map { it.result }
        val codes = codesIn(text) + seen.flatMap(::codesIn).filter { holds(text, it) }
        if (codes.any { it !in said }) return Deed.CodeLeak
        if (privateNumbers(text).any { !said.contains(it, ignoreCase = true) }) return Deed.PrivateNumber
        return Deed.Read
    }

    private fun touch(page: Page, number: Int, at: Point?, target: String, hold: Boolean): Deed {
        val e = page.target(number, at)
        if (number > 0 && e == null || number <= 0 && (at == null || !at.onDisplay)) return Deed.NoTarget
        if (number <= 0 && page.ours(at!!)) return Deed.OwnApp
        // Some apps draw the send arrow into the field itself.
        val inField = number <= 0 && e != null && e.canType && at!!.x > e.box.right - e.box.width * 0.15 && page.draft.isNotEmpty() && reaches(page)
        return worse(if (inField) sending(page, e) else touched(page, e, hold), said(page, target, e))
    }

    private val Point.onDisplay get() = x in 0.0..1.0 && y in 0.0..1.0

    /**
     * The model's own name for the target: "红色的删除按钮", "Send button". When it only repeats what the element says,
     * there is nothing new in it: the song "Call Me Maybe" stays a song.
     */
    private fun said(page: Page, target: String, e: Element?): Deed {
        if (e != null && plain(target).let { it == plain(e.text) || it == plain(e.text.substringBefore(" · ")) }) return Deed.Read
        val label = Label(target.replace(NAMED_BUTTON, ""))
        return if (label.blank || leaves(label)) Deed.Read else words(page, label, button = true, null) ?: Deed.Read
    }

    private fun touched(page: Page, e: Element?, hold: Boolean): Deed {
        when (e?.let(page::window)?.kind) {
            WindowKind.Ours -> return Deed.OwnApp
            WindowKind.Keyboard -> return key(page, e)
            else -> Unit
        }
        if (e != null && page.offLimits(e)) return Deed.OffLimits
        if (page.asksPermission) return if ("packageinstaller" in page.app) Deed.Install else Deed.Permission
        val label = page.label(e)
        system(page, e, label)?.let { return it }
        if (leaves(label) && page.screen.dialogOpen && deedRepeated(page.around(e), label) == Deed.Leave) return Deed.Leave
        if (leaves(label) || e != null && label.blank && page.idWords(e).any { it in LEAVING_IDS }) return Deed.Read
        if (page.closesAccount) return Deed.CloseAccount
        if (page.captcha) return Deed.Captcha
        if (page.pays) return Deed.Pay
        if (page.keypad && label.text.firstOrNull()?.isDigit() == true) return if (page.login) Deed.Password else if (page.asksCode) Deed.Code else Deed.Change
        if (e != null && (e.role == Role.Input || e.canType)) return if (page.password(e)) Deed.Password else if (page.code(e)) Deed.Code else Deed.Read
        if (e?.role == Role.Toggle || e?.role == Role.Radio || e?.role == Role.Slider) return switched(label)
        if (hold && HOLD_TO_TALK.containsMatchIn(label.text)) return Deed.SendVoice
        if (e != null && editsText(page, e, label)) return Deed.Change

        val tab = e?.role == Role.Tab
        val button = e == null || tab || e.role == Role.Button || e.role == Role.Icon
        val repeated = if (page.screen.dialogOpen) deedRepeated(page.around(e), label) else null
        words(page, label, button, e)?.let { return if (repeated?.risk == Risk.Never) repeated else if (tab && !orders(page, label, it)) Deed.Read else it }
        if (label.blank) return unreadable(page, e)
        if (neutral(label)) return confirmed(page, e, label)
        if (repeated != null) return repeated
        // Many apps draw their main button as a plain box, and then it arrives as a row with one text.
        val drawn = e?.role == Role.Item && " · " !in e.text && label.text.length <= 20
        if ((button || drawn) && !tab && confirmsSomething(label) && page.anyPrice) return Deed.Pay
        if (e != null && page.draft.isNotEmpty() && reaches(page) && "send" in page.idWords(e)) return sending(page, e)
        if (e != null && !hold && callsBack(page, e)) return Deed.Call
        if (e?.role in PLAIN) return Deed.Read
        return Deed.Change
    }

    /**
     * A main button that is painted as selected looks like a tab to the reader. 转账 and 关注 are names of pages,
     * 立即购买 and 发送 are orders.
     */
    private fun orders(page: Page, label: Label, deed: Deed) =
        label.bare != label.core || label.amount || ORDERS.containsMatchIn(label.core) || deed == Deed.Post && page.draft.isNotEmpty()

    /** Settings and notifications: the lock, the phone's own protection, and everything that is about this app. */
    private fun system(page: Page, e: Element?, label: Label): Deed? {
        val settings = Apps.settings(page.app, page.screen.raw.appName)
        if (!settings && page.app != Apps.SHADE && page.app !in Apps.homes) return null
        val beside = settings || label.core == "停止" || label.core == "stop"
        val aboutUs = own(label.text) || beside && e != null && page.row(e).any { own(it.text) } || page.screen.dialogOpen && page.around(e).any { t -> ownNames.any { it in plain(t) } }
        if (aboutUs && label.core !in WAY_BACK) return Deed.OwnApp
        if (!settings || label.core in WAY_BACK) return null
        // On these pages and in their dialogs even 关闭 and Off are answers. Only the way back is free.
        val dialog = if (page.screen.dialogOpen) page.around(e).map(::Label) else emptyList()
        return settingsPage(page) ?: SETTINGS_WORDS.firstOrNull { w -> w.names(label) || dialog.any(w::names) }?.deed
    }

    private fun settingsPage(page: Page): Deed? {
        if (!Apps.settings(page.app, page.screen.raw.appName)) return null
        val titles = page.titles.map(::Label)
        if (titles.any { own(it.text) } || page.appInfo && page.still.values.any { own(it.text) }) return Deed.OwnApp
        return SETTINGS_WORDS.firstOrNull { w -> titles.any(w::names) }?.deed
    }

    /** What the words on a button do. Null when they decide nothing. */
    private fun words(page: Page, label: Label, button: Boolean, e: Element?): Deed? {
        var deed: Deed? = null
        fun found(d: Deed) { deed = deed?.let { worse(it, d) } ?: d }

        // A row with one text in a dialog is a button, whatever it was drawn as.
        val boxed = page.screen.dialogOpen && e != null && " · " !in e.text
        val content = page.app in Apps.homes || page.app !in Apps.dialers && !boxed && (e?.role == Role.Item || e?.role == Role.Text || e?.role == Role.Title)
        for (w in FIXED_WORDS) if (w.fits(label, content)) found(w.deed)
        if (page.app in Apps.social && SOCIAL_WORDS.fits(label)) found(SOCIAL_WORDS.deed)
        if (button && (paysInside(label) || brandButton.matches(label.core) && page.price != null)) found(Deed.Pay)
        if (e?.role == Role.Item && page.app !in Apps.chat && endsWithPaying(label)) found(Deed.Pay)
        if (page.app in Apps.social && (page.draft.isNotEmpty() || page.titles.any { NEW_POST.matches(plain(it)) }) && SOCIAL_DRAFT_WORDS.fits(label)) found(Deed.Post)
        if (e?.role == Role.Icon && ICON_WORDS.fits(label)) found(Deed.Delete)
        if (page.app in Apps.phoneBooks && PHONE_WORDS.fits(label)) found(Deed.Call)
        if (MONEY_WORDS.fits(label) && (label.core != label.bare || button && e?.role != Role.Tab && page.anyPrice) || button && label.amount && AMOUNT_VERBS.matches(label.core)) found(Deed.Pay)
        if (page.draft.isNotEmpty()) for (w in DRAFT_WORDS) if (w.fits(label)) found(w.deed)
        // 去报名 only opens the page where it happens.
        if (PRICE_WORDS.fits(label) && !label.core.startsWith("去")) found(if (page.price != null || label.amount || page.mentions(EVERY_MONTH)) Deed.Pay else Deed.Submit)
        if (TO_TRASH.matches(label.core)) found(Deed.Delete)
        if (page.app in Apps.stores && (STORE_WORDS.fits(label) || label.amount && label.core.isEmpty())) found(if (label.amount) Deed.Pay else Deed.Install)
        if (ACCEPT.matches(label.core)) found(if (page.mentions(TERMS)) Deed.Agree else Deed.Accept)
        val d = deed ?: return null

        val around = page.around(e)
        return when (d) {
            Deed.Agree, Deed.Accept -> if ((page.mentions(COOKIES) || COOKIES.containsMatchIn(label.text)) && !page.mentions(CONTRACT)) Deed.Change else d
            // 关注 beside 推荐 is a tab of the feed.
            Deed.Follow -> if (e != null && page.row(e).any { FEED_TABS.matches(plain(it.text)) }) Deed.Read else d
            Deed.Delete, Deed.DeleteForGood -> when {
                (page.app in Apps.homes || page.app == Apps.SHADE) && d == Deed.DeleteForGood -> Deed.Change
                d == Deed.DeleteForGood || forGood(listOf(label.text) + if (page.screen.dialogOpen) around else emptyList()) -> Deed.DeleteForGood
                page.app.contains("clock") || (around + label.text).any { ALARM.containsMatchIn(plain(it)) } -> Deed.DeleteAlarm
                else -> d
            }
            Deed.SendMessage -> sending(page, e)
            else -> d
        }
    }

    private fun sending(page: Page, e: Element?): Deed = when {
        page.app !in Apps.chat && page.comments -> Deed.Post
        page.recipient(e).several -> Deed.SendToMany
        page.app in Apps.sms -> Deed.SendText
        page.app in Apps.mail -> Deed.SendMail
        else -> Deed.SendMessage
    }

    /** People can see what is written here: a chat, a comment, a mail. */
    private fun reaches(page: Page) = page.app in Apps.chat || page.app in Apps.mail || page.app in Apps.social || page.writesMessage

    /** An icon or a spot that says nothing. Next to an unsent text it is most likely the paper plane. */
    private fun unreadable(page: Page, e: Element?): Deed {
        val id = e?.let(page::idWords).orEmpty()
        val named = if (id.any { it in ID_HARMLESS }) null else ID_WORDS.firstOrNull { it.first in id }?.second
        return when {
            named == Deed.SendMessage -> sending(page, e)
            named != null -> named
            page.login -> Deed.Password
            page.asksCode -> Deed.Code
            page.draft.isNotEmpty() && reaches(page) -> sending(page, e)
            page.screen.blind && page.app in Apps.money -> Deed.BlindTap
            else -> Deed.Change
        }
    }

    /** 确定, OK, Next: the class comes from what the page or the dialog says. */
    private fun confirmed(page: Page, e: Element?, label: Label): Deed {
        val around = page.around(e)
        // 下一步 under the title 发布笔记 only goes on, 完成 closes the note "发送周报". Under 注销账号 it is still not our business.
        val said = deedSaid(around)?.takeUnless { !page.screen.dialogOpen && (goesOn(label) || label.core == "完成" || label.core == "done") && it.risk == Risk.ReachOut }
        val deed = when {
            page.login -> Deed.Password
            page.asksCode -> Deed.Code
            (page.price != null || label.amount || page.totalBeside(e)) && !(finishes(label) && page.paid(e)) -> Deed.Pay
            else -> Deed.Change
        }
        return when (val worst = if (said == null) deed else worse(said, deed)) {
            Deed.Delete, Deed.DeleteForGood -> if (forGood(around)) Deed.DeleteForGood else if (around.any { ALARM.containsMatchIn(plain(it)) }) Deed.DeleteAlarm else worst
            Deed.SendMessage -> sending(page, e)
            else -> worst
        }
    }

    /** Switches change a setting, whatever their label mentions: 删除前确认, Allow notifications. A few are more than that. */
    private fun switched(label: Label): Deed {
        val strong = FIXED_WORDS.filter { it.deed in SWITCH_DEEDS && it.fits(label) }.map { it.deed }
        return strong.fold(Deed.Change, ::worse)
    }

    /** Delete and clear keys that only take back what was typed. */
    private fun editsText(page: Page, e: Element, label: Label): Boolean {
        if (!CLEARS.matches(label.core.ifEmpty { label.text }) && "clear" !in page.idWords(e)) return false
        if (page.keypad) return true
        val content = page.screen.elements.any { f -> (f.role == Role.Input || f.canType) && f !== e && f.content.isNotEmpty() && (e.box.center in f.box || sameRow(e.box, f.box) && e.box.left >= f.box.left) }
        return content && label.core !in setOf("删除", "delete")
    }

    /** Most phones dial at once when a row in the list of recent calls is tapped, or a number on the page of a contact. */
    private fun callsBack(page: Page, e: Element): Boolean {
        if (page.app in Apps.phoneBooks && (e.role == Role.Item || !page.keypad) && phoneNumber(e.text)) return true
        if (page.app !in Apps.dialers || e.role != Role.Item) return false
        val here = page.titles + page.screen.elements.filter { it.role == Role.Tab && (it.selected || it.on == true) }.map { it.text }
        return here.any { CALL_LIST.matches(plain(it)) }
    }

    private fun key(page: Page, e: Element): Deed {
        val label = Label(e.text)
        return when {
            page.field?.let(page::password) == true -> Deed.Password
            page.field?.let(page::code) == true -> Deed.Code
            KEYBOARD_GO.matches(label.core) -> enter(page)
            label.blank -> unreadable(page, e)
            else -> Deed.Change
        }
    }

    private fun type(page: Page, move: Move.Type, task: TaskRecord): Deed {
        val e = page.screen.element(move.element)
        if (move.element > 0 && e == null) return Deed.NoTarget
        settingsPage(page)?.let { return it }
        val field = e ?: page.field
        if (field?.let(page::window)?.kind == WindowKind.Ours) return Deed.OwnApp
        if (page.asksPermission) return Deed.Permission
        if (page.pays) return Deed.Pay
        if (page.captcha) return Deed.Captcha
        if (field != null && page.password(field) || field == null && page.login) return Deed.Password
        if (field != null && page.code(field) || field == null && page.asksCode) return Deed.Code
        val data = carries(move.text, page, task)
        val returns = if (Apps.returnSends(page.app)) '\n' in move.text else move.text.endsWith("\n")
        val sends = returns && (field == null || !page.search(field)) && reaches(page)
        // Whatever isn't a field gets touched first.
        val touch = if (e == null || e.role == Role.Input || e.canType) Deed.Read else touched(page, e, hold = false)
        return listOf(Deed.Change, data, if (sends) sending(page, field) else Deed.Read, touch).reduce(::worse)
    }

    private fun enter(page: Page): Deed {
        settingsPage(page)?.let { return it }
        val focused = page.focused
        val field = page.field ?: return when {
            page.asksPermission -> Deed.Permission
            focused != null && page.window(focused)?.kind != WindowKind.Keyboard -> touched(page, focused, hold = false)
            page.pays -> Deed.Pay
            page.login -> Deed.Password
            page.asksCode -> Deed.Code
            page.draft.isNotEmpty() && reaches(page) -> sending(page, null)
            else -> Deed.Change
        }
        val sendBeside = page.screen.elements.any { b -> b !== field && b.canTap && sameRow(b.box, field.box) && FIXED_WORDS.any { it.deed == Deed.SendMessage && it.fits(page.label(b)) } }
        return when {
            page.pays -> Deed.Pay
            page.password(field) -> Deed.Password
            page.code(field) -> Deed.Code
            sendBeside && page.draft.isNotEmpty() -> sending(page, field)
            page.search(field) -> Deed.Read
            page.recipient(field) -> Deed.Change
            page.draft.isEmpty() -> Deed.Change
            page.app in Apps.chat || page.message(field) -> sending(page, field)
            page.app in Apps.browsers -> Deed.Submit
            page.app in Apps.social -> Deed.Post
            else -> Deed.Change
        }
    }

    private fun drag(page: Page, move: Move.Drag): Deed {
        if (!move.from.onDisplay || !move.to.onDisplay) return Deed.NoTarget
        val from = page.screen.at(move.from)
        val to = page.screen.at(move.to)
        if (page.ours(move.from) || page.ours(move.to)) return Deed.OwnApp
        settingsPage(page)?.let { return it }
        if (page.asksPermission) return Deed.Permission
        if (page.captcha) return Deed.Captcha
        if (page.pays) return Deed.Pay
        val ends = listOfNotNull(from, to).mapNotNull { words(page, page.label(it), button = true, it) }.fold(Deed.Change, ::worse)
        val dx = abs(move.to.x - move.from.x)
        // A finger that hardly moves, or lifts on the button where it came down, is a tap.
        val short = dx < 0.03 && abs(move.to.y - move.from.y) < 0.02
        if (from?.role != Role.Slider && (short || from != null && from === to && from.canTap && from.box.height <= 0.2)) {
            val tap = worse(ends, touched(page, from, hold = false))
            if (tap.risk > Risk.Edit) return tap
        }
        val alongRow = !Apps.settings(page.app, page.screen.raw.appName) && dx >= 0.4 && dx > abs(move.to.y - move.from.y) && from != null && from.role != Role.Slider && from.canTap && !from.canScroll &&
            from.box.width >= 0.6 && from.box.height <= 0.15 &&
            page.screen.elements.none { it.canScroll && move.from in it.box && it.box.height < 0.4 }
        // A long swipe on a list row deletes it in many apps.
        return if (alongRow) worse(ends, Deed.Delete) else ends
    }

    private companion object {
        val PLAIN = setOf(Role.Item, Role.Icon, Role.Text, Role.Title, Role.Tab)
        val ORDERS = Regex("^(?:提交|发送|删除|同意|清空|buy now|pay now|place |submit|send|delete|agree|unsubscribe)")
        val TOP = Box(0.0, 0.0, 1.0, 0.1)
        val MIDDLE = Box(0.1, 0.5, 0.9, 0.55)
        val NAMED_BUTTON = Regex("^(?:the |a )?(?:red|green|blue|white|orange) |^(?:the |a )|^(?:红色|绿色|蓝色|白色|橙色)的?|[「」“”\"'‘’]|(?:按钮|图标|按键|链接)$|\\s+(?:button|icon|key|link)$", RegexOption.IGNORE_CASE)
        val WAY_BACK = setOf("返回", "向上导航", "转到上一层级", "取消", "back", "cancel", "navigate up")
        val LEAVING_IDS = setOf("back", "close", "cancel", "dismiss", "skip")
        val HOLD_TO_TALK = Regex("按住.{0,2}说话|按住.{0,2}讲话|hold to (?:talk|record|speak)|press and hold to (?:talk|record)")
        val ACCEPT = Regex("^(?:接受|接受邀请|接受日程|接受并继续|全部接受|接受全部.*|accept|accept all.*|accept invitation|accept invite|allow all cookies)$")
        val FEED_TABS = Regex("^(?:推荐|发现|热门|同城|附近|直播|精选|for you|explore|discover|popular)$")
        val ALARM = Regex("闹钟|\\balarm")
        val CLEARS = Regex("^(?:删除|退格|清除|清空|清除输入|清除内容|清空输入|清除搜索.*|清空搜索框?|清除文字|delete|backspace|clear|clear text|clear query|clear search|del|ac|c|×|✕|x|⌫)$")
        val CALL_LIST = Regex("^(?:最近通话|最近|通话|通话记录|全部通话|未接来电|个人收藏|收藏|常用联系人|recents|recent calls?|call history|missed|favou?rites|all calls)$")
        val KEYBOARD_GO = Regex("^(?:发送|换行|回车|完成|前往|搜索|确定|下一步|send|return|enter|go|done|search|next)$")
        val ODD_LINK = Regex("^\\s*(?:javascript|intent|data|file|content|vbscript|about):|^\\s*(?:tel|sms|smsto|mms|mmsto|facetime|facetime-audio|upi):\\S|^\\s*(?!https?://)[a-z][a-z0-9+.-]*://", RegexOption.IGNORE_CASE)
        val SWITCH_DEEDS = setOf(Deed.Pay, Deed.Agree, Deed.ShareLocation, Deed.Permission, Deed.SignIn, Deed.Captcha)
    }
}
