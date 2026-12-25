package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.Selector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SelectorsTest {
    private fun alarms(vararg rows: Pair<String, String>) = screen { rows.forEach { (time, name) -> row(time, name, id = "row") { switch(true, id = "switch") } } }

    @Test
    fun everyElementOfEveryRecordedScreenIsFoundAgain() {
        for (r in listOf(Screens.settingsZh, Screens.addressZh, Screens.chatZh, Screens.alarmsZh, Screens.chatlistZh, Screens.displayEn, Screens.alarmEditEn, Screens.popupZh)) {
            val s = reader.read(r.raw(), Lang.Zh)
            for (e in s.elements.filter { it.number > 0 }) assertEquals(e, reader.find(s, reader.selector(s, e)), "${s.title}: ${e.text}")
        }
    }

    @Test
    fun twoThatFitEquallyWellAreNoAnswer() {
        val s = screen { button("删除"); button("删除") }
        assertNull(reader.find(s, Selector(Role.Button, "删除")))
        assertEquals(s.element(2), reader.find(s, Selector(Role.Button, "删除", nth = 1)))
        assertNull(reader.find(s, Selector(Role.Button, "删除", nth = 2)))
        assertNull(reader.find(s, Selector(Role.Button, "保存")))
    }

    @Test
    fun theRowSettlesWhichSwitchIsMeant() {
        val s = alarms("07:00" to "起床", "07:00" to "吃药")
        assertEquals(s.element(4), reader.find(s, Selector(Role.Toggle, "07:00", near = "吃药")))
        assertNull(reader.find(s, Selector(Role.Toggle, "07:00")))
        assertNull(reader.find(s, Selector(Role.Toggle, "07:00", near = "跑步")))
        // The other alarm moved up. The place would be wrong now, the row is right.
        val saved = reader.selector(s, s.element(4)!!)
        val later = alarms("07:00" to "吃药", "07:00" to "起床")
        assertEquals(later.element(2), reader.find(later, saved))
    }

    @Test
    fun theHeadingSettlesIt() {
        val s = screen { title("工作日"); at(0.1); button("编辑"); node(NodeKind.Title, "周末"); button("编辑") }
        assertEquals(s.element(2), reader.find(s, Selector(Role.Button, "编辑", near = "周末")))
        assertEquals(s.element(1), reader.find(s, Selector(Role.Button, "编辑", near = "工作日")))
        for (e in listOf(s.element(1)!!, s.element(2)!!)) assertEquals(e, reader.find(s, reader.selector(s, e)))
    }

    @Test
    fun equalsWithoutAnythingAroundThemAreFoundByTheirPlace() {
        val s = screen { button("删除"); button("删除"); button("删除") }
        for (e in s.elements) assertEquals(e, reader.find(s, reader.selector(s, e)))
    }

    @Test
    fun detailsOfARowMayChange() {
        val s = screen { row("WLAN", "已连接 Home-5G"); row("蓝牙", "已关闭") }
        val saved = reader.selector(s, s.element(1)!!)
        assertEquals("WLAN", saved.text)
        val away = screen { row("飞行模式"); row("WLAN", "未连接"); row("蓝牙", "已关闭") }
        assertEquals(away.element(2), reader.find(away, saved))
    }

    @Test
    fun theSameIdWithOtherWordsIsAnotherButton() {
        val s = screen { button("保存", id = "button1") }
        val saved = reader.selector(s, s.element(1)!!)
        assertNull(reader.find(screen { button("删除", id = "button1") }, saved))
        assertNotNull(reader.find(screen { button("保存", id = "new_id") }, saved))
    }

    @Test
    fun aFieldIsFoundByItsIdWhenItsHintTookTurns() {
        val s = screen { field(hint = "羽绒服", id = "search") }
        assertNotNull(reader.find(screen { field("手套", hint = "暖手宝", id = "search") }, reader.selector(s, s.element(1)!!)))
    }

    @Test
    fun whatCannotBeUsedNowIsNotFound() {
        val s = screen { node(NodeKind.Button, "发送", edit = { copy(tappable = true, enabled = false) }) }
        assertNull(reader.find(s, Selector(Role.Button, "发送")))
    }

    @Test
    fun aNamelessIconNeedsMoreThanItsPlace() {
        fun page(id: String): Screen = screen { row("李强") { node(NodeKind.Image, height = 40, left = 0.8, right = 0.9, edit = { copy(tappable = true, viewId = id) }) } }
        val icon = page("").elements.single { it.role == Role.Icon }
        assertNull(reader.find(page(""), Selector(Role.Icon, at = icon.box.center)))
        val saved = reader.selector(page(""), icon)
        assertEquals("李强", saved.near)
        assertEquals(icon, reader.find(page(""), saved))
        assertEquals(icon.copy(viewId = "call"), reader.find(page("call"), Selector(Role.Icon, viewId = "call")))
    }

    @Test
    fun aButtonOnOnePhoneMayBeAnIconOnAnother() {
        val icon = screen { node(NodeKind.Image, edit = { copy(tappable = true, description = "搜索") }); title("搜索") }
        val found: Element? = reader.find(icon, Selector(Role.Button, "搜索"))
        assertEquals(Role.Icon, found?.role)
    }

    private fun people(vararg rows: Pair<String, String>) = screen {
        for ((name, message) in rows) row(name, message) { node(NodeKind.Button, "删除", 30, 0.8, 0.9, edit = { copy(tappable = true) }) }
    }

    @Test
    fun theButtonOfAnotherRowIsNotFound() {
        val two = people("李强" to "你好", "王伟" to "在吗")
        val saved = reader.selector(two, two.elements[1])
        assertNull(reader.find(people("王伟" to "在吗"), saved), "李强 is gone, this is the button of 王伟")
        assertNull(reader.find(people("李强强" to "你好"), saved), "李强强 is somebody else")
        // Also when there was only one row on the day it was saved.
        val one = people("李强" to "你好")
        assertNull(reader.find(people("王伟" to "你好"), reader.selector(one, one.elements[1])))
        // The person is still there, but without a button of his own.
        val without = screen { row("李强", "你好"); row("王伟") { node(NodeKind.Button, "删除", 30, 0.8, 0.9, edit = { copy(tappable = true) }) } }
        assertNull(reader.find(without, saved))
        val alarms = alarms("07:00" to "起床", "07:00" to "吃药")
        assertNull(reader.find(alarms("07:00" to "起床"), reader.selector(alarms, alarms.element(4)!!)))
    }

    @Test
    fun aRowIsKnownByItsNameAndNotByItsLastMessage() {
        val monday = people("李强" to "你好", "王伟" to "在吗")
        val later = people("王伟" to "哈哈", "李强" to "再见")
        assertEquals(later.elements[3], reader.find(later, reader.selector(monday, monday.elements[1])))
    }

    @Test
    fun theHeadingOfAnotherPartDoesNotCount() {
        val s = screen { title("工作日"); at(0.1); button("编辑"); node(NodeKind.Title, "周末"); button("编辑") }
        val saved = reader.selector(s, s.element(1)!!)
        assertNull(reader.find(screen { title("工作日"); at(0.1); node(NodeKind.Title, "周末"); button("编辑") }, saved))
    }

    @Test
    fun theSameIdWithAnotherNameIsAnotherSliderOrField() {
        fun sliders(vararg names: String) = screen {
            for (n in names) node(NodeKind.Other) { text(n); node(NodeKind.Slider, height = 30, edit = { copy(viewId = "seekbar", state = "50%") }) }
        }
        val volumes = sliders("媒体音量", "通话音量")
        val saved = reader.selector(volumes, volumes.element(2)!!)
        assertEquals("通话音量", saved.text)
        assertNull(reader.find(sliders("媒体音量"), saved))

        fun fields(vararg names: String) = screen { names.forEach { field(description = it, id = "edit") } }
        val form = fields("姓名", "电话")
        assertNull(reader.find(fields("姓名"), reader.selector(form, form.element(2)!!)))
    }
}
