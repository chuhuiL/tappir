package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.*
import dev.phoneagent.core.fake.*
import dev.phoneagent.core.safety.*
import dev.phoneagent.core.screen.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class RealPartsTest {
    @Test
    fun endToEnd() = runTest {
        val questions = mutableListOf<Question>()
        val owner = object : Owner {
            override suspend fun approve(question: Question): Boolean { questions += question; return true }
            override suspend fun answer(question: String, choices: List<String>): String? = null
            override suspend fun takeOver(reason: String) = false
        }
        val reader = DefaultScreenReader()
        val policy = DefaultPolicy(setOf("me"))
        val files = SharedShortcutFiles({ policy.risk(it) })
        for (contacts in listOf(listOf("李娜，138 0013 8000", "王强，139 0000 1111", "张建国，137 2222 3333"), listOf("李娜，138 0013 8000", "王强，139 0000 1111", "王强，136 5555 6666"))) {
            val p = SmsPhone(contacts)
            val gate = DefaultGate(p.phone, reader, policy, owner, FakeClock())
            val t = p.workWith(gate, reader, "给李娜发短信说我到楼下了", "李娜", "我到楼下了")
            t.log.forEach { println("${it.did} => ${it.result} | ${it.worked} ${it.risk}") }
            val d = SmsPhone.draft(t)!!
            println("${d.shortcut.sentence} ${d.shortcut.goals} ${d.shortcut.risk} ${d.warnings}")
            val shared = files.check(files.export(d.shortcut), Lang.Zh) as ImportCheck.Ok
            println(shared.steps); println(shared.warnings)
            for ((name, r) in listOf("own" to d.shortcut.routes.single(), "shared" to shared.shortcut.routes.single())) {
                p.goHome(); p.sent.clear(); questions.clear()
                gate.open()
                val w = SavedRouteWalker(reader, { s -> JunkWindows.closeButton(s)?.let { Move.Tap(it.number, target = it.text) } }).walk(r, TaskRecord("w$name", "给王强发短信说晚点到", Lang.Zh, 5, blanks = mapOf("谁" to "王强", "内容" to "晚点到")), gate) { _, _ -> }
                println("$name ${w::class.simpleName} ${(w as? Walk.Lost)?.why} sent=${p.sent} $questions")
                w.task.log.forEach { println("   ${it.did} => ${it.result} | ${it.worked} ${it.sure} ${it.risk}") }
                if (contacts.size == 3 && contacts[2].startsWith("张")) { assertIs<Walk.Finished>(w); assertEquals(1, questions.size); assertEquals(listOf("王强，139 0000 1111" to "晚点到"), p.sent) }
                else { assertIs<Walk.Lost>(w); assertEquals(0, p.sent.size) }
            }
        }
        for (lang in Lang.entries) for (s in BuiltInShortcuts.all(lang)) println(files.check(files.export(s), lang).let { (it as? ImportCheck.Ok)?.let { "${it.shortcut.name} ${it.shortcut.risk} ${it.steps} ${it.warnings}" } ?: it })
    }
}
suspend fun SmsPhone.workWith(gate: MoveGate, reader: ScreenReader, said: String, who: String, message: String): TaskRecord {
    var task = TaskRecord("t", said, Lang.Zh, 0, goals = listOf(Goal(1, "给李娜的短信已经发出，内容是「我到楼下了」")))
    val moves = listOf(null to Move.OpenApp("信息"), Role.Button to Move.Tap(target = "开始聊天"), Role.Input to Move.Type(text = who, target = "收件人"), Role.Item to Move.Tap(target = who), Role.Input to Move.Type(text = message, target = "短信"), Role.Button to Move.Tap(target = "发送"))
    for ((role, move) in moves) {
        val before = reader.read(gate.look(false), Lang.Zh)
        val e = role?.let { r -> before.elements.first { it.role == r && it.text.startsWith(move.target) } }
        val real = when (move) { is Move.Tap -> move.copy(element = e!!.number); is Move.Type -> move.copy(element = e!!.number); else -> move }
        val risk = (gate.pass(real, before, task, Lang.Zh) as Passage.Moved).risk
        val after = reader.read(gate.look(false), Lang.Zh)
        val change = reader.compare(before, after, real, task.typed, Lang.Zh)
        task = task.copy(log = task.log + LogLine(task.log.size + 1, real, Say(Lang.Zh).did(real), change.line, before.app, worked = !change.nothing, risk = risk, trace = Trace(reader.mark(before), e?.let { reader.selector(before, it) }, reader.mark(after))))
        if (move is Move.Type) task = task.copy(typed = task.typed + (move.target to move.text))
    }
    return task
}
