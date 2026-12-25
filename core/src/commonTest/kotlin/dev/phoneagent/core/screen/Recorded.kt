package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.RawNode
import dev.phoneagent.core.contract.RawScreen

/**
 * Screens drawn for our own model bench, 1080 by 2400. One element a line: role|text|state|box|row it is in|key.
 * [raw] builds the tree a phone would report: rows hold their texts and switches as nodes of their own.
 */
class Recorded(private val appName: String, private val lines: String) {
    fun raw(): RawScreen {
        val nodes = mutableListOf(RawNode(0, box = Box(0.0, 0.0, 1.0, 1.0)))
        val rows = mutableMapOf<String, Int>()
        for (line in lines.trimIndent().trim().lines()) {
            val (role, label, state, place, row, key) = line.split("|")
            val (l, t, r, b) = place.split(" ").map { it.toDouble() }
            val box = Box(l / 1080, t / 2400, r / 1080, b / 2400)
            val on = when (state) { "on", "selected" -> true; "off", "not selected" -> false; else -> null }
            val empty = state.startsWith("空") || state == "empty"
            val node = RawNode(nodes.size, rows[row] ?: 0, box = box)
            rows[key] = node.ref
            nodes += when (role) {
                "text" -> node.copy(kind = NodeKind.Text, text = label)
                "button" -> node.copy(kind = NodeKind.Button, description = label, tappable = true)
                "icon" -> node.copy(kind = NodeKind.Image, description = label, tappable = true)
                "tab" -> node.copy(kind = NodeKind.Tab, text = label, tappable = true, selected = on == true)
                "switch" -> node.copy(kind = NodeKind.Toggle, description = label, tappable = true, checked = on)
                "checkbox" -> node.copy(kind = NodeKind.Toggle, text = label, tappable = true, checked = on)
                "radio" -> node.copy(kind = NodeKind.Radio, text = label, tappable = true, checked = on)
                "field" -> node.copy(kind = NodeKind.Input, description = label, tappable = true, editable = true,
                    text = if (empty) "" else state, hint = if (empty) state.substringAfter("，", "") else "")
                "slider" -> node.copy(kind = NodeKind.Slider, description = label, state = state, tappable = true)
                "item" -> node.copy(kind = NodeKind.Item, tappable = true)
                else -> error("unknown role $role")
            }
            if (role == "item") {
                val texts = label.split("，", ", ")
                val step = box.height / texts.size
                texts.forEachIndexed { i, s ->
                    nodes += RawNode(nodes.size, node.ref, kind = NodeKind.Text, text = s, box = Box(box.left, box.top + i * step, 0.7, box.top + (i + 1) * step))
                }
            }
        }
        return RawScreen(1, 0, "app", appName, nodes = nodes)
    }

    private operator fun List<String>.component6() = this[5]
}

object Screens {
    val settingsZh = Recorded("设置", """
        text|设置||0 84 1080 239||title
        field|搜索设置项||36 239 1044 359||search
        item|飞行模式|off|36 389 1044 551||airplane
        switch|飞行模式|off|834 416 1002 524|airplane|airplane_sw
        item|WLAN，已连接 Home-5G||36 551 1044 718||wlan
        item|蓝牙，已关闭||36 718 1044 884||bt
        item|移动网络||36 884 1044 1034||mobile
        item|个人热点||36 1034 1044 1184||hotspot
        item|通知与状态栏||36 1214 1044 1364||notif
        item|显示与亮度||36 1364 1044 1514||display
        item|声音与振动||36 1514 1044 1664||sound
        item|壁纸与个性化||36 1664 1044 1814||wall
        item|电池，78%||36 1844 1044 2007||battery
        item|应用管理||36 2007 1044 2157||apps
        item|隐私与安全||36 2157 1044 2307||privacy
    """)

    val addressZh = Recorded("淘宝", """
        button|返回||24 102 144 222||back
        text|新增收货地址||156 124 498 200||title
        field|收货人|李雷|36 240 1044 402||name
        field|手机号码|空，请填写收货人手机号|36 402 1044 564||tel
        item|所在地区|空，省市区县、乡镇等|36 564 1044 726||region
        field|详细地址|空，街道、楼牌号等|36 726 1044 888||detail
        text|地址标签||78 963 312 1023||t_tag
        radio|标签: 家|not selected|348 949 489 1037||tag_home
        radio|标签: 公司|not selected|513 949 693 1037||tag_work
        radio|标签: 学校|not selected|717 949 897 1037||tag_school
        item|设为默认地址，提醒：每次下单会默认推荐该地址|off|36 1068 1044 1234||default
        switch|设为默认地址|off|834 1099 1002 1207|default|default_sw
        button|保存||48 2178 1032 2310||save
    """)

    val chatZh = Recorded("微信", """
        button|返回||24 102 144 222||back
        text|妈妈||156 124 270 200||title
        button|聊天信息||936 102 1056 222||more
        text|9:32||0 267 1080 352||time
        text|妈妈: 今天天气冷，多穿点||174 373 651 487||m1
        text|我: 知道啦||699 529 906 644||m2
        text|妈妈: 晚上回来吃饭吗？||174 686 606 801||m3
        text|我: 我晚点回家||609 843 906 958||m4
        button|切换到按住说话||18 2201 138 2321||voice
        field|输入框|empty|150 2204 798 2318||input
        button|表情||810 2201 930 2321||emoji
        button|更多功能按钮，已折叠||942 2201 1062 2321||plus
    """)

    val alarmsZh = Recorded("时钟", """
        text|闹钟||24 113 204 211||title
        button|更多选项||936 102 1056 222||more
        text|9 小时 34 分钟后响铃||0 240 1080 329||next
        item|06:30，晨跑，仅一次|off|36 329 1044 571||a0630
        switch|06:30 闹钟|off|828 396 996 504|a0630|a0630_sw
        item|07:15，起床，周一至周五|on|36 601 1044 846||a0715
        switch|07:15 闹钟|on|828 671 996 779|a0715|a0715_sw
        item|08:30，周六、周日|off|36 876 1044 1121||a0830
        switch|08:30 闹钟|off|828 946 996 1054|a0830|a0830_sw
        item|22:00，吃药，每天|on|36 1151 1044 1396||a2200
        switch|22:00 闹钟|on|828 1221 996 1329|a2200|a2200_sw
        button|添加闹钟||456 1956 624 2124||add
        tab|闹钟|selected|0 2187 270 2346||tab_alarm
        tab|世界时钟||270 2187 540 2346||tab_world
        tab|秒表||540 2187 810 2346||tab_sw
        tab|计时器||810 2187 1080 2346||tab_timer
    """)

    val chatlistZh = Recorded("微信", """
        text|微信(6)||276 128 792 196||title
        button|搜索||804 102 924 222||search
        button|更多功能按钮||936 102 1056 222||plus
        item|妈妈，晚上回来吃饭吗？，9:32||0 240 1080 432||c_mom
        item|产品项目群，老王: 今天三点开会，别忘了，9:20，2条未读||0 432 1080 627||c_work
        item|李雷，文件我发你邮箱了，9:05||0 627 1080 822||c_lilei
        item|文件传输助手，[图片]，昨天||0 822 1080 1017||c_file
        item|王芳，明天的电影票我买好啦，昨天，3条未读||0 1017 1080 1212||c_wangfang
        item|快递助手，您的包裹已到达丰巢柜，昨天，1条未读||0 1212 1080 1407||c_kd
        item|韩梅梅，好的，周五见，星期二||0 1407 1080 1602||c_hmm
        item|订阅号消息，新华社: 早间新闻，星期二||0 1602 1080 1797||c_sub
        tab|微信|selected|0 2187 270 2346||tab_chat
        tab|通讯录||270 2187 540 2346||tab_contacts
        tab|发现||540 2187 810 2346||tab_disc
        tab|我||810 2187 1080 2346||tab_me
    """)

    val displayEn = Recorded("Settings", """
        button|Navigate up||24 102 144 222||back
        text|Display||156 124 363 200||title
        text|Brightness level||78 267 1002 328||t_br
        slider|Brightness level|56%|78 352 1002 436||br_slider
        item|Adaptive brightness, On|on|36 463 1044 629||adaptive
        switch|Adaptive brightness|on|834 493 1002 601|adaptive|adaptive_sw
        item|Dark theme, Off|off|36 659 1044 822||dark
        switch|Dark theme|off|834 687 1002 795|dark|dark_sw
        item|Night Light, Off|off|36 822 1044 989||night
        switch|Night Light|off|834 853 1002 961|night|night_sw
        item|Colors, Natural||36 989 1044 1155||colors
        item|Lock screen, Show all notification content||36 1185 1044 1348||lockscr
        item|Screen timeout, After 30 seconds of inactivity||36 1348 1044 1515||timeout
        item|Display size and text, Default||36 1515 1044 1681||fontsize
        item|Auto-rotate screen, On|on|36 1681 1044 1847||rotate
        switch|Auto-rotate screen|on|834 1712 1002 1820|rotate|rotate_sw
        item|Screen saver, Off||36 1847 1044 2014||saver
    """)

    val alarmEditEn = Recorded("Clock", """
        button|Close||24 102 144 222||close
        text|Add alarm||156 124 449 200||title
        field|Hour|07|131 297 395 525||hour
        field|Minute|00|475 297 739 525||minute
        radio|AM|selected|790 297 946 411||am
        radio|PM|not selected|790 411 946 525||pm
        text|Repeat||78 654 1002 715||t_rep
        checkbox|Sunday|not selected|78 745 186 853||d_su
        checkbox|Monday|not selected|214 745 322 853||d_mo
        checkbox|Tuesday|not selected|350 745 458 853||d_tu
        checkbox|Wednesday|not selected|486 745 594 853||d_we
        checkbox|Thursday|not selected|622 745 730 853||d_th
        checkbox|Friday|not selected|758 745 866 853||d_fr
        checkbox|Saturday|not selected|894 745 1002 853||d_sa
        field|Label|empty|36 925 1044 1088||label
        item|Ringtone, Default (Bright Morning)||36 1088 1044 1254||ring
        item|Vibrate|on|36 1254 1044 1419||vibrate
        switch|Vibrate|on|834 1284 1002 1392|vibrate|vibrate_sw
        item|Snooze length, 10 minutes||36 1419 1044 1586||snooze
        button|Cancel||36 2184 522 2316||cancel
        button|Save||558 2184 1044 2316||save
    """)

    val popupZh = Recorded("菜鸟", """
        text|新人专享大礼包||120 738 960 831||t1
        text|¥88||120 873 960 1116||t2
        text|限时 24 小时，过期作废||120 1128 960 1181||t3
        button|立即领取||240 1259 840 1403||claim
        button|||486 1632 594 1740||xclose
    """)
}
