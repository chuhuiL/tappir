package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.Approved
import dev.phoneagent.core.contract.Change
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.LogLine
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.MoveGate
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.OnlyTheGate
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.Passage
import dev.phoneagent.core.contract.Question
import dev.phoneagent.core.contract.RawNode
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.ScreenReader
import dev.phoneagent.core.contract.Selector
import dev.phoneagent.core.contract.TaskRecord
import dev.phoneagent.core.contract.Trace
import dev.phoneagent.core.fake.FakePhone

/** Reads the fake phone's rows. As strict as the contract asks for, and no smarter. */
class TestReader(private val phone: () -> TestState) : ScreenReader {
    override fun read(raw: RawScreen, lang: Lang): Screen {
        val state = phone()
        var n = 0
        val elements = raw.nodes.map { node ->
            val role = role(node.kind)
            Element(
                number = if (node.tappable || node.editable) ++n else 0, ref = node.ref, role = role,
                text = if (node.editable) node.hint else node.text.ifEmpty { node.description }, content = if (node.editable) node.text else if (role == Role.Slider) node.state else "",
                on = node.checked, viewId = node.viewId, box = node.box, canTap = node.tappable, canType = node.editable,
            )
        }
        return Screen(raw, raw.page, elements, dialogOpen = state.dialogOpen, moreBelow = state.moreBelow,
            fingerprint = raw.app + raw.page + raw.nodes.joinToString { "${it.text}${it.checked}${it.state}" })
    }

    override fun compare(before: Screen, after: Screen, move: Move, typed: Map<String, String>, lang: Lang): Change {
        val page = before.app != after.app || before.title != after.title
        val flipped = after.elements.firstOrNull { e -> e.on != null && before.elements.any { it.text == e.text && it.on != null && it.on != e.on } }
        val sent = typed.takeIf { it.isNotEmpty() && move is Move.Tap && move.target in setOf("发送", "保存") && before.fingerprint != after.fingerprint }
        return when {
            flipped != null -> Change("${flipped.text}: " + if (flipped.on == true) "关 → 开" else "开 → 关", submitted = sent)
            before.fingerprint == after.fingerprint -> Change("", nothing = true)
            page -> Change("现在是 ${after.title}", pageChanged = true, submitted = sent)
            else -> Change("页面变了", submitted = sent)
        }
    }

    override fun mark(screen: Screen) = PageMark(screen.app, screen.title, screen.elements.filter { it.role != Role.Item && it.text.isNotEmpty() }.map { it.text }.take(4))

    override fun matches(screen: Screen, mark: PageMark) = screen.app == mark.app && (mark.title.isEmpty() || screen.title == mark.title)

    override fun selector(screen: Screen, element: Element) =
        Selector(element.role, element.text, element.viewId, nth = screen.elements.filter { it.role == element.role && it.text == element.text }.indexOf(element))

    /** Takes the first of several equal ones, as a reader may. The walker must not rely on it for people. */
    override fun find(screen: Screen, selector: Selector): Element? = screen.elements.filter {
        it.number > 0 && it.role == selector.role && it.text == selector.text && (selector.viewId.isEmpty() || it.viewId == selector.viewId)
    }.getOrNull(selector.nth)

    private fun role(kind: NodeKind) = when (kind) {
        NodeKind.Button -> Role.Button
        NodeKind.Item -> Role.Item
        NodeKind.Toggle -> Role.Toggle
        NodeKind.Input -> Role.Input
        NodeKind.Title -> Role.Title
        NodeKind.Tab -> Role.Tab
        NodeKind.Radio -> Role.Radio
        NodeKind.Image -> Role.Icon
        NodeKind.Slider -> Role.Slider
        else -> Role.Text
    }
}

class TestState(var dialogOpen: Boolean = false, var moreBelow: Boolean = false)

/** Asks the owner before a send and counts the questions. The only way to the phone. */
class TestGate(private val phone: FakePhone, private val owner: (Question) -> Boolean = { true }) : MoveGate {
    val questions = mutableListOf<Question>()
    val answers = mutableMapOf<String, (Move) -> Passage?>()
    var onLook: (Int) -> Unit = {}
    var looks = 0

    @OptIn(OnlyTheGate::class)
    override suspend fun pass(move: Move, screen: Screen, task: TaskRecord, lang: Lang): Passage {
        answers[move.target]?.invoke(move)?.let { return it }
        val risk = when {
            move.target in setOf("发送", "Send") -> Risk.ReachOut
            move is Move.Type || screen.element((move as? Move.Tap)?.element ?: 0)?.on != null || move.target == "保存" -> Risk.Edit
            else -> Risk.Look
        }
        if (risk >= Risk.ReachOut) {
            val q = Question(questions.size + 1L, risk, move.target, content = task.typed.values.joinToString()).also { questions += it }
            if (!owner(q)) return Passage.Declined(q)
        }
        val number = when (move) { is Move.Tap -> move.element; is Move.Hold -> move.element; is Move.Type -> move.element; else -> 0 }
        return Passage.Moved(phone.act(Approved(move, screen, screen.element(number), null, 1)), risk)
    }

    override suspend fun look(withPicture: Boolean): RawScreen { onLook(++looks); return phone.look(withPicture) }
    override suspend fun awaitRest(quietMs: Long, limitMs: Long) = phone.awaitRest(quietMs, limitMs)
    override fun stop() = phone.stop()
    override fun open() = 1L
}

// Short ways to write a finished task.

fun page(app: String, title: String = "", vararg landmarks: String) = PageMark(app, title, landmarks.toList())

fun item(text: String, near: String = "", viewId: String = "") = Selector(Role.Item, text, viewId, near)
fun button(text: String, viewId: String = "") = Selector(Role.Button, text, viewId)
fun input(text: String, viewId: String = "") = Selector(Role.Input, text, viewId)
fun switch(text: String) = Selector(Role.Toggle, text)

fun did(move: Move, before: PageMark, after: PageMark = before, on: Selector? = null, result: String = "", risk: Risk = Risk.Look, worked: Boolean = true) =
    LogLine(1, move, "", result, before.app, worked = worked, risk = risk, trace = if (worked) Trace(before, on, after) else null)

fun taskOf(said: String, vararg log: LogLine, lang: Lang = Lang.Zh, notes: List<String> = emptyList(), ownerSaid: List<String> = emptyList()) =
    TaskRecord("t", said, lang, 0, log = log.mapIndexed { i, l -> l.copy(step = i + 1) }, notes = notes, ownerSaid = ownerSaid)
