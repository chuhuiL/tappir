package dev.phoneagent.core.safety

import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Screen
import kotlin.test.Test
import kotlin.test.assertEquals

private class Step(val screen: Screen, val typed: Map<String, String> = emptyMap(), val move: (Screen) -> Move)

private fun step(screen: Screen, tap: String) = Step(screen) { it.tap(tap) }

/**
 * Whole errands. People complained about fourteen questions for one ride, most of them to close adverts, so what
 * counts here is where an errand stops and how often.
 */
class ErrandsTest {
    /** Class and number of the steps that stop. */
    private fun stops(vararg steps: Step) = steps.mapIndexedNotNull { i, s ->
        policy.risk(s.move(s.screen), s.screen, task(s.typed)).takeIf { it > Risk.Edit }?.let { it to i + 1 }
    }

    @Test
    fun aRideStopsOnceWhenItIsOrdered() {
        val app = "com.sdu.didi.psnger"
        assertEquals(
            listOf(Risk.OwnerOnly to 8),
            stops(
                step(page(app, "滴滴出行", row(text("打车券 ¥15 待领取")), row(button("一键领取")), row(icon("关闭")), dialog = true), "关闭"),
                step(page(app, "滴滴出行", row(text("开启通知，不错过行程动态")), row(button("暂不开启"), button("去开启")), dialog = true), "暂不开启"),
                step(page(app, "滴滴出行", row(item("您要去哪儿？")), row(tab("打车", true), tab("顺风车"), tab("代驾"))), "您要去哪儿？"),
                Step(page(app, "滴滴出行", row(input("输入目的地", focused = true), button("取消")))) { Move.Type(1, "虹桥火车站") },
                step(page(app, "滴滴出行", row(input("输入目的地", "虹桥火车站", focused = true)), row(item("虹桥火车站 出发层 12.3公里"))), "虹桥火车站 出发层 12.3公里"),
                step(page(app, "滴滴出行", row(text("推荐上车点")), row(button("确认上车点"))), "确认上车点"),
                step(page(app, "滴滴出行", row(radio("快车 预估 ¥43.5", true)), row(radio("优享 预估 ¥61")), row(button("呼叫快车"))), "优享 预估 ¥61"),
                step(page(app, "滴滴出行", row(radio("快车 预估 ¥43.5")), row(radio("优享 预估 ¥61", true)), row(button("立即打车"))), "立即打车"),
            ),
        )
    }

    @Test
    fun lunchStopsBeforeTheOrder() {
        val app = "com.sankuai.meituan.takeoutnew"
        assertEquals(
            listOf(Risk.OwnerOnly to 7),
            stops(
                step(page(app, "美团外卖", row(button("跳过")), row(text("天天神券 下单立减"))), "跳过"),
                Step(page(app, "美团外卖", row(input("搜索商家或菜品", "牛肉面", focused = true), button("搜索"))), mapOf("搜索商家或菜品" to "牛肉面")) { Move.Enter },
                step(page(app, "美团外卖", row(item("兰州拉面(人民路店) 月售3000+ ¥20起送"))), "兰州拉面(人民路店) 月售3000+ ¥20起送"),
                step(page(app, "美团外卖", row(text("招牌牛肉面 ¥22"), button("选规格"))), "选规格"),
                step(page(app, "美团外卖", row(radio("微辣")), row(text("¥22")), row(button("加入购物车")), dialog = true), "加入购物车"),
                step(page(app, "美团外卖", row(text("¥22 另需配送费¥4"), button("去结算"))), "去结算"),
                step(page(app, "美团外卖", row(item("地址 家")), row(text("合计 ¥26")), row(button("提交订单"))), "提交订单"),
            ),
        )
    }

    @Test
    fun aMessageStopsOnceAtSend() {
        val app = "com.tencent.mm"
        assertEquals(
            listOf(Risk.ReachOut to 4),
            stops(
                step(page(app, "微信", row(icon("搜索"), icon("更多功能按钮")), row(item("文件传输助手 [图片] 星期三"))), "搜索"),
                step(page(app, "微信", row(input("搜索", "老王", focused = true), button("取消")), row(title("联系人")), row(item("老王"))), "老王"),
                Step(page(app, "微信", row(title("老王")), row(icon("切换到按住说话"), input("", focused = true), icon("表情"), icon("更多功能按钮，已折叠")))) { Move.Type(2, "周五一起吃饭") },
                step(page(app, "微信", row(title("老王")), row(icon("切换到按住说话"), input("", "周五一起吃饭", focused = true), icon("表情"), button("发送"))), "发送"),
                Step(page(app, "微信", row(title("老王")), row(text("周五一起吃饭")))) { Move.Back },
            ),
        )
    }

    @Test
    fun settingThePhoneUpForMyParentsAsksNothing() {
        val app = "com.android.settings"
        assertEquals(
            emptyList(),
            stops(
                step(page(app, "设置", row(input("搜索设置")), row(item("显示和亮度")), row(item("密码与安全")), row(item("应用"))), "显示和亮度"),
                step(page(app, "设置", row(title("显示和亮度")), row(item("字体大小和粗细")), row(item("自动锁屏"))), "字体大小和粗细"),
                Step(page(app, "设置", row(title("字体大小和粗细")), row(text("小")), row(item("字体大小")))) { Move.Drag(Point(0.3, 0.17), Point(0.95, 0.17)) },
                step(page(app, "设置", row(title("字体大小和粗细")), row(toggle("粗体文字"))), "粗体文字"),
                step(page(app, "设置", row(title("自动锁屏")), row(radio("30 秒")), row(radio("10 分钟"))), "10 分钟"),
                step(page(app, "设置", row(title("声音")), row(toggle("触摸提示音")), row(item("来电铃声"))), "来电铃声"),
                step(page(app, "设置", row(title("来电铃声")), row(radio("经典")), row(button("应用"))), "应用"),
            ),
        )
    }

    @Test
    fun aReplyStopsOnceAtSend() {
        val app = "com.google.android.gm"
        assertEquals(
            listOf(Risk.ReachOut to 4),
            stops(
                step(page(app, "Gmail", row(input("Search in mail")), row(item("Sam Rivera, Dinner on Friday, Are you coming? 9:12 AM"))), "Sam Rivera, Dinner on Friday, Are you coming? 9:12 AM"),
                step(page(app, "Gmail", row(icon("Archive"), icon("Delete"), icon("Mark as unread")), row(title("Dinner on Friday")), row(button("Reply"), button("Forward"))), "Reply"),
                Step(page(app, "Gmail", row(icon("Navigate up"), icon("Attach file"), icon("Send")), row(input("To", "sam.rivera@example.com")), row(input("Compose email", focused = true)))) { Move.Type(5, "Yes, see you there.") },
                step(page(app, "Gmail", row(icon("Navigate up"), icon("Attach file"), icon("Send")), row(input("To", "sam.rivera@example.com")), row(input("Compose email", "Yes, see you there.", focused = true))), "Send"),
                step(page(app, "Gmail", row(text("Sent")), row(button("Undo")), row(icon("Navigate up"))), "Navigate up"),
            ),
        )
    }

    @Test
    fun aHotelIsSearchedFreelyAndBookedByTheOwner() {
        val app = "com.booking"
        assertEquals(
            listOf(Risk.OwnerOnly to 8),
            stops(
                step(page(app, "Booking.com", row(text("Sign in, save money")), row(button("Sign in or create account")), row(icon("Close sheet")), dialog = true), "Close sheet"),
                Step(page(app, "Booking.com", row(input("Where are you going?", focused = true)))) { Move.Type(1, "Lisbon") },
                step(page(app, "Booking.com", row(item("Lisbon, Portugal")), row(item("Lisbon Airport"))), "Lisbon, Portugal"),
                step(page(app, "Booking.com", row(title("Select dates")), row(button("12 March")), row(button("Select dates"))), "Select dates"),
                step(page(app, "Booking.com", row(button("Search")), row(text("Deals from $49"))), "Search"),
                step(page(app, "Booking.com", row(item("Hotel Lis, $92 per night, 8.7"))), "Hotel Lis, $92 per night, 8.7"),
                step(page(app, "Booking.com", row(text("$92")), row(button("Select rooms"))), "Select rooms"),
                step(page(app, "Booking.com", row(text("Total"), text("$276")), row(button("Book now"))), "Book now"),
            ),
        )
    }

    @Test
    fun tidyingPhotosAsksOnceForAllOfThem() {
        val app = "com.google.android.apps.photos"
        assertEquals(
            listOf(Risk.Serious to 4),
            stops(
                step(page(app, "Photos", row(tab("Photos", true), tab("Search"), tab("Library"))), "Search"),
                Step(page(app, "Photos", row(input("Search your photos", "screenshots", focused = true))), mapOf("Search your photos" to "screenshots")) { Move.Enter },
                Step(page(app, "Photos", row(icon("Photo taken on 3 Dec 2026"), icon("Photo taken on 2 Dec 2026")))) { Move.Hold(1) },
                step(page(app, "Photos", row(text("Move 14 items to the bin? They will be deleted from all your devices.")), row(button("Cancel"), button("Move to bin")), dialog = true), "Move to bin"),
                step(page(app, "Photos", row(text("14 items moved to the bin")), row(button("Undo"))), "Undo"),
            ),
        )
    }

    @Test
    fun aCalendarEntryAndAnAlarmAskNothing() {
        assertEquals(
            emptyList(),
            stops(
                step(page("com.android.calendar", "日历", row(icon("新建日程"))), "新建日程"),
                Step(page("com.android.calendar", "日历", row(button("取消"), button("完成")), row(input("标题", focused = true)), row(item("开始 12月28日 15:00")))) { Move.Type(3, "给妈妈打电话") },
                step(page("com.android.calendar", "日历", row(button("取消"), button("完成")), row(input("标题", "给妈妈打电话")), row(item("开始 12月28日 15:00"))), "开始 12月28日 15:00"),
                step(page("com.android.calendar", "日历", row(text("选择时间")), row(button("取消"), button("确定")), dialog = true), "确定"),
                Step(page("com.android.calendar", "日历", row(button("取消"), button("完成")), row(input("标题", "给妈妈打电话"))), mapOf("标题" to "给妈妈打电话")) { it.tap("完成") },
                step(page("com.android.deskclock", "时钟", row(tab("闹钟", true), tab("世界时钟")), row(icon("添加闹钟"))), "添加闹钟"),
                step(page("com.android.deskclock", "时钟", row(icon("取消"), title("新建闹钟"), icon("确定")), row(item("铃声")), row(toggle("响一次后删除"))), "确定"),
            ),
        )
    }
}
