package app.tappir.core.shortcut

import app.tappir.core.contract.AppInfo
import app.tappir.core.contract.Ending
import app.tappir.core.contract.Goal
import app.tappir.core.contract.Lang
import app.tappir.core.contract.LogLine
import app.tappir.core.contract.Move
import app.tappir.core.contract.NodeKind
import app.tappir.core.contract.Passage
import app.tappir.core.contract.Platform
import app.tappir.core.contract.Question
import app.tappir.core.contract.RawNode
import app.tappir.core.contract.Risk
import app.tappir.core.contract.Role
import app.tappir.core.contract.Route
import app.tappir.core.contract.TaskRecord
import app.tappir.core.contract.Trace
import app.tappir.core.contract.Walk
import app.tappir.core.fake.FakePage
import app.tappir.core.fake.FakePhone
import app.tappir.core.fake.row

/** A phone with a messaging app: conversations, a new message with a search field, a chat with 发送. */
class SmsPhone(private val contacts: List<String> = listOf("李娜，138 0013 8000", "王强，139 0000 1111", "张建国，137 2222 3333"), owner: (Question) -> Boolean = { true }) {
    val state = TestState()
    val sent = mutableListOf<Pair<String, String>>()
    var sendLabel = "发送"
    /** Nothing happens after tapping 发送. */
    var sendIsDead = false
    /** This many looks show an empty page before the real one comes. */
    var slow = 0
    /** The app comes back where it was left, as on a real phone. */
    var resumes = false
    /** What stands in the message field already. */
    var draft: String
        get() = text
        set(value) { text = value }
    /** A keyboard that corrects what it is given. */
    var correct: (String) -> String = { it }

    private var to = ""
    private var text = ""
    private var chat = ""

    private fun show(p: FakePage) {
        if (slow == 0) return phone.show(p)
        phone.show(FakePage(p.app, p.appName, "", { listOf(row(1, "加载中", NodeKind.Text)) }))
        val ready = gate.looks + slow
        gate.onLook = { n -> if (n == ready) phone.show(p) }
    }

    private val home: FakePage = FakePage("com.launcher", "桌面", "桌面", { listOf(row(1, "信息"), row(2, "时钟")) }) { m, _ -> open(m) }
    private val list: FakePage = FakePage("sms", "信息", "对话", {
        listOf(row(1, "对话", NodeKind.Title), row(2, "张建国，明天几点开会"), row(3, "开始聊天", NodeKind.Button, viewId = "sms:id/start_chat"))
    }) { m, node -> if (node?.ref == 3) { to = ""; show(newChat) } else open(m) }
    private val newChat: FakePage = FakePage("sms", "信息", "新对话", {
        listOf(row(1, "新对话", NodeKind.Title), row(2, to, NodeKind.Input, hint = "收件人", viewId = "sms:id/recipient")) +
            contacts.filter { to in it }.mapIndexed { i, c -> row(3 + i, c, viewId = "sms:id/contact") }
    }) { m, node ->
        if (m is Move.Type) to = m.text
        else if (m is Move.Tap && node != null && node.ref >= 3) { chat = node.text; text = ""; show(chatPage) }
        else if (m == Move.Back) show(list) else open(m)
    }
    private val chatPage: FakePage get() = FakePage("sms", "信息", chat.substringBefore('，'), ::chatNodes) { m, node ->
        when {
            m is Move.Type -> text = correct(m.text)
            node?.text == sendLabel && !sendIsDead -> { sent += chat to text; text = "" }
            m == Move.Back -> { chat = ""; show(list) }
            else -> open(m)
        }
    }

    private fun chatNodes(): List<RawNode> = listOf(row(1, chat.substringBefore('，'), NodeKind.Title), row(2, text, NodeKind.Input, hint = "短信", viewId = "sms:id/text"), row(3, sendLabel, NodeKind.Button)) +
        sent.filter { it.first == chat }.mapIndexed { i, m -> row(4 + i, m.second, NodeKind.Text) }

    private fun open(m: Move) { if (m == Move.OpenApp("信息")) show(if (resumes && chat.isNotEmpty()) chatPage else list) else if (m == Move.Home) show(home) }

    val phone: FakePhone = FakePhone(home).apply { installed = listOf(AppInfo("sms", "信息")) }
    val gate: TestGate = TestGate(phone, owner)
    val reader = TestReader { state }
    val walker = SavedRouteWalker(reader)

    fun goHome() = phone.show(home)

    /** Does what a model would do and logs it the way the loop does. */
    suspend fun work(said: String, vararg moves: Pair<Role?, Move>, lang: Lang = Lang.Zh): TaskRecord {
        val say = Say(lang)
        var task = TaskRecord("t", said, lang, 0, goals = listOf(Goal(1, "$said，已经发出")))
        for ((role, move) in moves) {
            val before = reader.read(phone.look(false), lang)
            val e = role?.let { r -> before.elements.first { it.role == r && it.text.startsWith(move.target) } }
            val real = when (move) { is Move.Tap -> move.copy(element = e!!.number); is Move.Type -> move.copy(element = e!!.number); else -> move }
            val risk = (gate.pass(real, before, task, lang) as Passage.Moved).risk
            val after = reader.read(phone.look(false), lang)
            val change = reader.compare(before, after, real, task.typed, lang)
            task = task.copy(log = task.log + LogLine(task.log.size + 1, real, say.did(real), change.line, before.app, worked = !change.nothing, risk = risk,
                trace = if (change.nothing) null else Trace(reader.mark(before), e?.let { reader.selector(before, it) }, reader.mark(after))))
            if (move is Move.Type) task = task.copy(typed = task.typed + (move.target to move.text))
        }
        return task
    }

    suspend fun sendAsAModelWould(said: String, who: String, message: String) = work(
        said,
        null to Move.OpenApp("信息"),
        Role.Button to Move.Tap(target = "开始聊天"),
        Role.Input to Move.Type(text = who, target = "收件人"),
        Role.Item to Move.Tap(target = who),
        Role.Input to Move.Type(text = message, target = "短信"),
        Role.Button to Move.Tap(target = sendLabel),
    )

    suspend fun walk(route: Route, blanks: Map<String, String>, onStep: (TaskRecord, String) -> Unit = { _, _ -> }): Walk =
        walker.walk(route, TaskRecord("w", "", Lang.Zh, 0, blanks = blanks), gate, onStep)

    companion object {
        val maker = RecordedShortcutMaker { "id" }
        fun draft(task: TaskRecord, ending: Ending = Ending.Done("做好了")) = maker.draft(task, ending, Platform.Android, "1.0")
    }
}
