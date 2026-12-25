package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.Ending
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Origin
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.contract.TaskRecord
import dev.phoneagent.core.contract.Trigger
import dev.phoneagent.core.contract.Walk
import dev.phoneagent.core.fake.FakeFiles
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoreAndRepairTest {
    private fun s(id: String, name: String = id) = Shortcut(id = id, name = name, sentence = "打开$id", triggers = listOf(Trigger.Tile))
    private val builtIn = listOf(s("builtin-a").copy(origin = Origin.BuiltIn), s("builtin-b").copy(origin = Origin.BuiltIn))

    @Test
    fun newestFirstAndTheOrderSurvivesARestartAndAnEdit() = runTest {
        val files = FakeFiles()
        val store = FileShortcutStore(files, { builtIn }).also { it.load() }
        for (id in listOf("one", "two", "three")) store.save(s(id))
        store.save(s("one", "renamed"))
        val expected = listOf("three", "two", "one", "builtin-a", "builtin-b")
        assertEquals(expected, store.all.value.map { it.id })
        val again = FileShortcutStore(files, { builtIn }).also { it.load() }
        assertEquals(expected, again.all.value.map { it.id })
        assertEquals("renamed", again.get("one")!!.name)
        again.delete("two")
        assertEquals(expected - "two", FileShortcutStore(files, { builtIn }).also { it.load() }.all.value.map { it.id })
    }

    @Test
    fun aDamagedFileHurtsOnlyItself() = runTest {
        val files = FakeFiles()
        FileShortcutStore(files).also { it.load() }.run { save(s("good")); save(s("cut")); save(s("moved")) }
        files.files["shortcuts/cut.json"] = files.files.getValue("shortcuts/cut.json").dropLast(20)
        files.files["shortcuts/other.json"] = files.files.getValue("shortcuts/moved.json")
        val store = FileShortcutStore(files).also { it.load() }
        assertEquals(setOf("good", "moved"), store.all.value.map { it.id }.toSet())
        assertEquals(setOf("cut.json", "other.json"), store.damaged.toSet())
        assertTrue("shortcuts/cut.json" in files.files)
    }

    @Test
    fun aBuiltInCanBeChangedDeletedAndBroughtBack() = runTest {
        val files = FakeFiles()
        val store = FileShortcutStore(files, { builtIn }).also { it.load() }
        store.save(builtIn[0].copy(name = "睡觉啦"))
        assertEquals(listOf("睡觉啦", "builtin-b"), store.all.value.map { it.name })
        store.delete("builtin-a")
        assertNull(FileShortcutStore(files, { builtIn }).also { it.load() }.get("builtin-a"))
        store.restoreBuiltIns()
        assertEquals("builtin-a", store.get("builtin-a")!!.name)
    }

    /** A run writes the route back. That alone must not freeze the shortcut in Chinese. */
    @Test
    fun aUsedBuiltInFollowsTheLanguage() = runTest {
        var lang = Lang.Zh
        val store = FileShortcutStore(FakeFiles(), { BuiltInShortcuts.all(lang) })
        store.load()
        val daily = listOf(Trigger.AtTime(22, 30))
        val bedtime = store.get("builtin-bedtime")!!
        store.save(bedtime.copy(routes = bedtime.routes.map { it.copy(misses = 1) }, triggers = daily, blanks = bedtime.blanks.map { it.copy(usual = "6:15") }))
        store.save(store.get("builtin-timer")!!.copy(name = "煮蛋"))
        lang = Lang.En
        store.load()
        val now = store.get("builtin-bedtime")!!
        assertEquals("Bedtime", now.name)
        assertEquals(Lang.En, now.lang)
        assertEquals(daily, now.triggers)
        assertEquals("6:15", now.blanks.single().usual)
        assertEquals("time", now.blanks.single().name)
        // What the owner wrote stays as it is.
        assertEquals("煮蛋", store.get("builtin-timer")!!.name)
        assertEquals(8, store.all.value.size)
    }

    @Test
    fun anIdCannotLeaveTheFolder() = runTest {
        val files = FakeFiles()
        val store = FileShortcutStore(files)
        for (id in listOf("../settings", "a/b", "", "a.json", "x".repeat(65))) assertFailsWith<IllegalArgumentException> { store.save(s(id)) }
        store.delete("../settings")
        assertTrue(files.files.isEmpty())
        assertEquals(20, (1..20).map { RecordedShortcutMaker.freshId() }.toSet().size)
        store.save(s(RecordedShortcutMaker.freshId()))
    }

    /** The loop does the same: walk, let the model finish, make a route of the whole log. */
    @Test
    fun theAppChangedAndTheShortcutRepairsItself() = runTest {
        val p = SmsPhone()
        val old = SmsPhone.draft(p.sendAsAModelWould("给李娜发短信说我到楼下了", "李娜", "我到楼下了"))!!.shortcut
        p.goHome(); p.sent.clear()
        p.sendLabel = "Send"
        val given = mapOf("谁" to "王强", "内容" to "晚点到")
        val task = TaskRecord("t2", Blanks.fill(old.sentence, given)!!, Lang.Zh, 0, shortcutId = old.id, blanks = given)
        val lost = p.walker.walk(old.routes.single(), task, p.gate) { _, _ -> }
        assertIs<Walk.Lost>(lost)
        // The model finds the new button; its step is added to the same log.
        val rest = p.work(task.said, Role.Button to Move.Tap(target = "Send"))
        assertEquals(listOf("王强，139 0000 1111" to "晚点到"), p.sent)
        val whole = lost.task.copy(log = lost.task.log + rest.log.map { it.copy(step = 6) })
        val new = SmsPhone.maker.draft(whole, Ending.Done("发好了"), Platform.Android, "2.0")!!.shortcut
        assertEquals(old.sentence, new.sentence)
        assertEquals(old.blanks.map { it.name }, new.blanks.map { it.name })
        assertFalse("王强" in new.routes.toString() || "晚点到" in new.routes.toString())

        // From now on it needs no model, for anybody.
        p.goHome(); p.sent.clear()
        assertIs<Walk.Finished>(p.walk(new.routes.single(), mapOf("谁" to "张建国", "内容" to "好的")))
        assertEquals(listOf("张建国，137 2222 3333" to "好的"), p.sent)
    }

    @Test
    fun aNewRouteKeepsTheBlanksOfItsShortcut() {
        val home = page("launcher", "桌面")
        fun route(said: String, blanks: Map<String, String>, vararg values: Pair<String, String>) = SmsPhone.maker.draft(
            taskOf(said, did(Move.OpenPage("时钟/新建闹钟", mapOf(*values)), home, page("clock", "闹钟"))).copy(shortcutId = "x", blanks = blanks),
            Ending.Done("好"), Platform.Android, "1",
        )!!.shortcut.routes.map { r -> r.steps.map { (it.move as? Move.OpenPage)?.values } }
        assertEquals(listOf(listOf(mapOf("时" to "{几点:h}", "分" to "{几点:mm}"))), route("八点叫我", mapOf("几点" to "八点"), "时" to "8", "分" to "00"))
        assertEquals(listOf(listOf(mapOf("分钟" to "{多久:min}"))), route("倒计时半小时", mapOf("多久" to "半小时"), "分钟" to "30"))
        // One value stands inside the other.
        val nested = SmsPhone.maker.draft(
            taskOf("给李娜发短信说李娜你好", did(Move.OpenPage("信息/写短信", mapOf("text" to "李娜你好")), home, page("sms", "李娜"))).copy(shortcutId = "x", blanks = mapOf("谁" to "李娜", "内容" to "李娜你好")),
            Ending.Done("好"), Platform.Android, "1",
        )!!.shortcut
        assertEquals("给{谁}发短信说{内容}", nested.sentence)
        assertEquals("{谁}", nested.routes.single().steps.single().then!!.title)
        // The model used a time that nobody said. That is not a way to repeat.
        assertEquals(emptyList(), route("早点叫我", mapOf("谁" to "李娜"), "时" to "6"))
    }

    @Test
    fun builtInsAreCompleteInBothLanguages() {
        val zh = BuiltInShortcuts.all(Lang.Zh)
        val en = BuiltInShortcuts.all(Lang.En)
        assertEquals(zh.map { it.id }, en.map { it.id })
        assertEquals(8, zh.map { it.id }.toSet().size)
        for (s in zh + en) {
            assertEquals(Origin.BuiltIn, s.origin)
            assertEquals(emptyList(), s.triggers)
            assertEquals(s.blanks.map { it.name }.toSet(), (listOf(s.sentence) + s.goals).flatMap { Blanks.names(it) }.toSet(), s.name)
            assertTrue(s.name.isNotBlank() && s.about.isNotBlank() && s.goals.isNotEmpty())
            for (r in s.routes) for (t in r.steps.flatMap { it.templates() }) assertNotNull(Blanks.fill(t, Blanks.values(s.blanks)), "$t in ${s.name}")
            assertTrue(s.risk >= Risk.Edit)
        }
    }
}
