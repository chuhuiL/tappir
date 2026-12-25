package dev.phoneagent.core.screen

import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.RawNode
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.RawWindow
import dev.phoneagent.core.contract.WindowKind

/**
 * Drawn after what our driver reported on an Android emulator: same kinds, ids, texts and nesting where it matters.
 * Empty wrappers are left out, and some boxes and names are made up.
 */
object RealTrees {
    private fun app(id: String, name: String, page: String, nodes: List<RawNode>) =
        RawScreen(1, 0, id, name, page, listOf(RawWindow(9, WindowKind.System, "com.android.systemui"), RawWindow(1, WindowKind.App, id, page)), nodes.map { it.copy(window = 1) })

    /**
     * Google Messages. The window is only called "信息", and the name at the top can be tapped. Each button is a
     * tappable box with its description in one child and its role in another.
     */
    fun chat(who: String, vararg messages: String): RawScreen {
        val nodes = mutableListOf(RawNode(0, box = Box(0.0, 0.0, 1.0, 1.0)))
        fun add(node: RawNode) = node.copy(ref = nodes.size).also { nodes += it }.ref
        fun button(name: String, l: Double, t: Double, r: Double, b: Double, id: String = "") {
            val outer = add(RawNode(0, 0, kind = NodeKind.Item, viewId = id, box = Box(l, t, r, b), tappable = true))
            add(RawNode(0, outer, kind = NodeKind.Text, description = name, box = Box(l + 0.03, t + 0.015, r - 0.03, b - 0.015)))
            add(RawNode(0, outer, kind = NodeKind.Button, box = Box(l + 0.01, t + 0.005, r - 0.01, b - 0.005)))
        }
        val list = add(RawNode(0, 0, viewId = "message_list", box = Box(0.0, 0.0567, 1.0, 1.0)))
        messages.forEachIndexed { i, s -> add(RawNode(0, list, kind = NodeKind.Text, text = s, description = "您说  $s 14:53 。", viewId = "message_text", box = Box(0.36, 0.7 + i * 0.05, 0.94, 0.73 + i * 0.05))) }
        button("显示“附加内容”屏幕", 0.0194, 0.9038, 0.1361, 0.965, "ComposeRowIcon:Shortcuts")
        add(RawNode(0, 0, kind = NodeKind.Input, hint = "短信", viewId = "com.google.android.apps.messaging:id/compose_message_text", box = Box(0.1361, 0.9038, 0.5917, 0.965), tappable = true, holdable = true, editable = true))
        button("显示“录制语音消息”屏幕", 0.8444, 0.9038, 0.9806, 0.965, "Compose:Draft:Send")
        button("返回", 0.012, 0.0658, 0.1287, 0.1183)
        val name = add(RawNode(0, 0, kind = NodeKind.Item, box = Box(0.1472, 0.0654, 0.3944, 0.1179), tappable = true))
        add(RawNode(0, name, kind = NodeKind.Text, text = who, box = Box(0.2741, 0.0788, 0.3944, 0.105)))
        button("呼叫", 0.7574, 0.0658, 0.8741, 0.1183)
        button("更多", 0.8741, 0.0658, 0.9907, 0.1183)
        return app("com.google.android.apps.messaging", "信息", "信息", nodes)
    }

    /** A page in Chrome. The window is always called "Chrome"; the title of the page is the text of the web node. */
    fun web(title: String, name: String = "", vararg more: String): RawScreen {
        val form = if (name.isEmpty()) emptyList() else listOf(
            RawNode(20, 10, kind = NodeKind.Text, text = title, box = Box(0.0583, 0.1704, 0.9426, 0.2283)),
            RawNode(21, 10, box = Box(0.0583, 0.2533, 0.9426, 0.7071)),
            RawNode(22, 21, box = Box(0.0583, 0.2533, 0.9426, 0.3367)),
            RawNode(23, 22, kind = NodeKind.Text, text = "姓名", box = Box(0.0583, 0.2533, 0.1481, 0.2829)),
            RawNode(24, 22, kind = NodeKind.Input, text = name, hint = "姓名 请输入姓名", viewId = "name1", box = Box(0.0583, 0.2904, 0.9037, 0.3367), tappable = true, editable = true),
            RawNode(25, 21, kind = NodeKind.Button, text = "提交", box = Box(0.0583, 0.6558, 0.8556, 0.7071), tappable = true),
            RawNode(26, 10, kind = NodeKind.Text, text = "• ", box = Box(0.1139, 0.8471, 0.1333, 0.8767)),
            RawNode(27, 10, kind = NodeKind.Text, text = "第 1 行", box = Box(0.1556, 0.8471, 0.2889, 0.8767)),
        )
        val bar = listOf("打开主页" to "home_button", "您与此网站之间建立的连接不安全" to "location_bar_status", "打开新的标签页" to "optional_toolbar_button", "查看 7 个标签页" to "tab_switcher_button")
        return app("com.android.chrome", "Chrome", "Chrome", listOf(
            RawNode(0, box = Box(0.0, 0.0, 1.0, 1.0)),
            RawNode(10, 0, kind = NodeKind.Web, text = title, box = Box(0.0, 0.1179, 1.0, 0.9738), scrollable = true),
        ) + form + more.mapIndexed { i, s -> RawNode(40 + i, 10, kind = NodeKind.Text, text = s, box = Box(0.0583, 0.7346 + i * 0.03, 0.9426, 0.7642 + i * 0.03)) } +
            bar.mapIndexed { i, (s, id) -> RawNode(60 + i, 0, kind = if (i == 1) NodeKind.Item else NodeKind.Button, description = s, viewId = "com.android.chrome:id/$id", box = Box(0.01 + i * 0.2, 0.06, 0.12 + i * 0.2, 0.11), tappable = true) } +
            RawNode(70, 0, kind = NodeKind.Input, text = "10.0.2.2/form", hint = "搜索或输入网址", viewId = "com.android.chrome:id/url_bar", box = Box(0.33, 0.06, 0.4, 0.11), tappable = true, editable = true))
    }

    /** The first page of the settings. The search bar stands above the list, and the title is only the name of the app. */
    fun settings(vararg rows: String): RawScreen = app("com.android.settings", "设置", "设置", listOf(
        RawNode(0, box = Box(0.0, 0.0, 1.0, 1.0)),
        RawNode(1, 0, kind = NodeKind.Item, viewId = "com.android.settings:id/search_action_bar", box = Box(0.0389, 0.0654, 0.9611, 0.1442), tappable = true),
        RawNode(2, 1, kind = NodeKind.Text, text = "搜索设置", viewId = "com.android.settings:id/search_bar_title", box = Box(0.175, 0.0883, 0.3907, 0.1208)),
        RawNode(3, 0, kind = NodeKind.List, viewId = "com.android.settings:id/recycler_view", box = Box(0.0, 0.1529, 1.0, 0.9738), scrollable = true),
    ) + rows.flatMapIndexed { i, s ->
        listOf(
            RawNode(10 + 2 * i, 3, kind = NodeKind.Item, box = Box(0.0389, 0.16 + i * 0.08, 0.9611, 0.24 + i * 0.08), tappable = true),
            RawNode(11 + 2 * i, 10 + 2 * i, kind = NodeKind.Text, text = s, viewId = "android:id/title", box = Box(0.2, 0.17 + i * 0.08, 0.6, 0.2 + i * 0.08)),
        )
    })

    /** The sound page of the settings. The name stands above its slider and outside its frame, and the slider is only the thumb. */
    fun volumes(vararg volumes: Pair<String, String>): RawScreen {
        val nodes = mutableListOf(RawNode(0, box = Box(0.0, 0.0, 1.0, 1.0)), RawNode(1, 0, kind = NodeKind.List, box = Box(0.0, 0.1179, 1.0, 0.9738), scrollable = true))
        volumes.forEachIndexed { i, (name, value) ->
            val t = 0.219 + i * 0.115
            val n = nodes.size
            nodes += RawNode(n, 1, kind = NodeKind.Text, description = name, box = Box(0.0, t, 1.0, t + 0.113))
            nodes += RawNode(n + 1, n, box = Box(0.078, t, 0.806, t + 0.113))
            nodes += RawNode(n + 2, n + 1, kind = NodeKind.Text, text = name, viewId = "android:id/title", box = Box(0.078, t + 0.017, 0.233, t + 0.043))
            nodes += RawNode(n + 3, n + 1, viewId = "com.android.settings:id/slider_frame", box = Box(0.078, t + 0.043, 0.806, t + 0.096))
            nodes += RawNode(n + 4, n + 3, box = Box(0.078, t + 0.043, 0.806, t + 0.096))
            nodes += RawNode(n + 5, n + 4, kind = NodeKind.Slider, state = value, box = Box(0.28, t + 0.043, 0.396, t + 0.096))
        }
        return app("com.android.settings", "设置", "提示音和振动", nodes)
    }

    /** Google Contacts while editing. The name of a field is a text inside it, and so is the button for the country. */
    fun contact(company: String, phone: String): RawScreen = app("com.google.android.contacts", "通讯录", "通讯录", listOf(
        RawNode(0, box = Box(0.0, 0.0, 1.0, 1.0)),
        RawNode(1, 0, kind = NodeKind.Text, text = "修改联系人", box = Box(0.137, 0.078, 0.4, 0.107)),
        RawNode(2, 0, box = Box(0.117, 0.692, 1.0, 0.762)),
        RawNode(3, 2, kind = NodeKind.Input, text = company, box = Box(0.117, 0.692, 0.883, 0.762), tappable = true, holdable = true, editable = true),
        RawNode(4, 3, kind = NodeKind.Text, text = "公司", box = Box(0.156, 0.718, 0.233, 0.744)),
        RawNode(5, 0, box = Box(0.0, 0.779, 1.0, 0.849)),
        RawNode(6, 5, kind = NodeKind.Input, text = phone, box = Box(0.117, 0.779, 0.883, 0.849), tappable = true, holdable = true, editable = true),
        RawNode(7, 6, kind = NodeKind.Item, box = Box(0.136, 0.793, 0.253, 0.845), tappable = true),
        RawNode(8, 7, kind = NodeKind.Text, text = "🇺🇸", box = Box(0.141, 0.806, 0.19, 0.832)),
        RawNode(9, 6, kind = NodeKind.Text, text = "电话（手机）", box = Box(0.156, 0.779, 0.331, 0.797)),
    ))

    /** A contact card. The window has no title, and the name can only be held. */
    fun card(who: String): RawScreen = app("com.google.android.contacts", "通讯录", "", listOf(
        RawNode(0, viewId = "com.google.android.contacts:id/quickcontact_fragment_root", box = Box(0.0, 0.0, 1.0, 1.0), scrollable = true),
    ) + listOf("转到上一层级", "修改联系人", "添加到个人收藏", "联系人设置").mapIndexed { i, s ->
        RawNode(1 + i, 0, kind = NodeKind.Button, description = s, viewId = "com.google.android.contacts:id/action_button", box = Box(0.01 + i * 0.25, 0.065, 0.12 + i * 0.25, 0.118), tappable = true)
    } + listOf(
        RawNode(10, 0, viewId = "com.google.android.contacts:id/large_title_container", box = Box(0.049, 0.365, 0.951, 0.424), holdable = true),
        RawNode(11, 10, kind = NodeKind.Text, text = who, viewId = "com.google.android.contacts:id/large_titleM2", box = Box(0.049, 0.365, 0.951, 0.424)),
        RawNode(12, 0, kind = NodeKind.List, viewId = "com.google.android.contacts:id/verbs_container", box = Box(0.001, 0.437, 0.999, 0.545)),
        RawNode(13, 12, kind = NodeKind.Item, description = "拨打电话", box = Box(0.02, 0.437, 0.26, 0.545), tappable = true, holdable = true),
    ))

    /** Android tells nobody what is in the window that asks for a permission, not even whose it is. Only its title is known. */
    fun permission(question: String) = RawScreen(1, 0, "", "", question, listOf(RawWindow(9, WindowKind.System, "com.android.systemui"), RawWindow(2, WindowKind.Dialog, "", question)))

    /** Chrome lays a tip over the page, in a window of its own that comes first and has nothing to tap. */
    fun tipOver(page: RawScreen, tip: String) = RawScreen(page.look, page.takenAtMs, page.app, page.appName, page.page,
        listOf(RawWindow(2, WindowKind.Dialog, page.app, "弹出式窗口")) + page.windows,
        listOf(RawNode(900, window = 2, box = Box(0.05, 0.1229, 0.709, 0.1829)), RawNode(901, 900, 2, NodeKind.Text, tip, box = Box(0.0889, 0.1446, 0.67, 0.1642))) + page.nodes)
}
