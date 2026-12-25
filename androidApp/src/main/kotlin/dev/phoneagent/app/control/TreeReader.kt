// From OpenPhoneUse, app/src/main/java/com/phoneuse/service/AccessibilityTreeReader.kt, revision c178889af0, MIT. Changed.
package dev.phoneagent.app.control

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.graphics.Region
import android.graphics.RegionIterator
import android.os.Build
import android.os.SystemClock
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import dev.phoneagent.core.contract.Direction
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.RawNode
import dev.phoneagent.core.contract.RawWindow
import dev.phoneagent.core.contract.WindowKind

/** A window as it is right now. */
internal class Pane(val info: AccessibilityWindowInfo, val raw: RawWindow, val area: Area, val touched: List<Area>, val root: AccessibilityNodeInfo?)

/** Everything on the display at one moment, topmost window first. */
internal class Display(val area: Area, val panes: List<Pane>, val front: Pane?) {
    /** What lies over [window] and would get a touch meant for it. Our own windows are listed apart, they can move away. */
    fun above(window: Int): List<Area> {
        val at = panes.indexOfFirst { it.raw.id == window }
        return panes.take(maxOf(at, 0)).filter { it.raw.kind != WindowKind.Ours }.flatMap { it.touched }
    }

    val ours: List<Area> get() = panes.filter { it.raw.kind == WindowKind.Ours && it.info.type == OVERLAY }.flatMap { it.touched }
    val app: String get() = front?.raw?.app.orEmpty()
    val hasWholePage: Boolean get() = panes.any { it.raw.kind == WindowKind.App }

    /**
     * A page that shows nothing to services like this one, not even whose it is. Android's own permission questions are
     * like that, and they ignore our touches as well: only the owner can answer them.
     */
    val closed: Boolean get() = front != null && front.root == null

    companion object {
        const val OVERLAY = AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
    }
}

/** Reads windows and nodes and hands them on as they are, except for passwords, which are never read. */
internal class TreeReader(private val service: AccessibilityService) {

    fun display(): Display {
        val screen = service.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds.area()
        // The one pixel that [Fingers] keeps in the corner is of no interest to anybody.
        val windows = service.windows.filter { it.type != Display.OVERLAY || Rect().also(it::getBoundsInScreen).area().size > 1 }
        val split = windows.any { it.type == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER }
        val panes = windows.sortedByDescending { it.layer }.map { w ->
            val area = Rect().also(w::getBoundsInScreen).area()
            val root = w.root
            val app = root?.packageName?.toString().orEmpty()
            val kind = when (w.type) {
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> WindowKind.Keyboard
                Display.OVERLAY -> if (app.isEmpty() || app == service.packageName) WindowKind.Ours else WindowKind.System
                AccessibilityWindowInfo.TYPE_APPLICATION -> when {
                    app == service.packageName -> WindowKind.Ours
                    w.isInPictureInPictureMode -> WindowKind.System
                    !split && area.size * 10 < screen.size * 9 -> WindowKind.Dialog
                    else -> WindowKind.App
                }
                else -> WindowKind.System
            }
            Pane(w, RawWindow(w.id, kind, app, w.title?.toString().orEmpty()), area, touched(w, area), root)
        }
        fun Pane.isPage() = info.type == AccessibilityWindowInfo.TYPE_APPLICATION && !info.isInPictureInPictureMode
        val front = panes.firstOrNull { it.info.isActive && (it.isPage() || isPanel(it, screen)) }
            ?: panes.firstOrNull { it.isPage() }
        return Display(screen, panes, front)
    }

    /**
     * The notification shade counts as a page, the status bar doesn't. A keyboard only does when it takes over the
     * screen, with a tutorial or a question of its own.
     */
    private fun isPanel(p: Pane, screen: Area) = when (p.raw.kind) {
        WindowKind.System -> p.area.size * 4 >= screen.size
        WindowKind.Keyboard -> p.touched.sumOf { it.size } * 3 >= screen.size * 2
        else -> false
    }

    /** The nodes of all windows worth reading, or only of window [only]. Stops after [limitMs] or [MOST_NODES]. */
    fun tree(display: Display, only: Int? = null, limitMs: Long = 3000): Tree {
        val end = SystemClock.uptimeMillis() + limitMs
        val out = ArrayList<Seen>()
        for (p in display.panes) {
            if (only != null && p.raw.id != only) continue
            val worth = p.raw.kind == WindowKind.App || p.raw.kind == WindowKind.Dialog || isPanel(p, display.area)
            if (worth && p.raw.app !in UNRELIABLE) read(p.root ?: continue, p.raw.id, display.area, end, out)
        }
        return hideCovered(Tree(out), display)
    }

    /** A node whose children are being read. */
    private class Branch(val node: AccessibilityNodeInfo, val ref: Int, val inList: Boolean, val inWeb: Boolean, val secret: Boolean) {
        val children = node.childCount
        var next = 0
        private var hidden = -1

        /**
         * A web page hands over everything down to its end, which can be thousands of lines. They come in reading order,
         * so after a good number of invisible ones behind the visible ones the rest is below the screen. Only the last
         * few are still worth a look: a bar that stays at the bottom, with the button to buy or send, comes at the end.
         */
        fun note(child: Seen) {
            if (child.raw.visible) hidden = 0 else if (hidden >= 0) hidden++
            if (inWeb && hidden > 15) {
                next = maxOf(next, children - 40)
                hidden = -1
            }
        }
    }

    private fun read(root: AccessibilityNodeInfo, window: Int, screen: Area, end: Long, out: MutableList<Seen>) {
        val open = ArrayDeque<Branch>()

        fun add(n: AccessibilityNodeInfo, from: Branch?): Seen {
            val seen = seen(n, out.size, window, screen, from)
            out += seen
            // A page that is laid out beside the visible one: nothing in it can be used.
            if (!seen.raw.visible && !seen.area.isEmpty && !seen.area.touches(screen)) return seen
            open += Branch(
                n, seen.raw.ref,
                inList = from?.inList == true || seen.raw.kind == NodeKind.List || n.collectionInfo != null,
                inWeb = from?.inWeb == true || seen.raw.kind == NodeKind.Web,
                secret = seen.raw.secret,
            )
            return seen
        }
        add(root, null)
        while (open.isNotEmpty() && out.size < MOST_NODES) {
            val branch = open.last()
            val left = end - SystemClock.uptimeMillis()
            // The browser's own buttons come after the page, so the page must not use up everything.
            val full = left < 0 || branch.inWeb && (left < 1000 || out.size > MOST_NODES * 2 / 3)
            if (full || branch.next >= branch.children) {
                open.removeLast()
                continue
            }
            branch.note(add(branch.node.getChild(branch.next++) ?: continue, branch))
        }
    }

    @Suppress("DEPRECATION") // isChecked: its successor needs Android 16.
    private fun seen(n: AccessibilityNodeInfo, ref: Int, window: Int, screen: Area, from: Branch?): Seen {
        val area = Rect().also(n::getBoundsInScreen).area()
        val className = n.className?.toString().orEmpty()
        val roleName = n.extras.getCharSequence("AccessibilityNodeInfo.roleDescription")?.toString().orEmpty()
        val description = n.contentDescription?.toString().orEmpty()
        val viewId = n.viewIdResourceName.orEmpty()
        val shownText = n.text?.toString().orEmpty()
        val hint = n.hintText?.toString() ?: if (n.isShowingHintText) shownText else ""
        val secret = from?.secret == true || isSecret(n.isPassword, n.inputType, n.isEditable, viewId, hint, description)
        val text = if (secret || n.isShowingHintText) "" else shownText
        val rows = n.collectionInfo
        val raw = RawNode(
            ref = ref,
            parent = from?.ref ?: -1,
            window = window,
            kind = nodeKind(
                className, roleName, n.isEditable, n.isCheckable, n.isClickable, n.isHeading,
                isList = n.isScrollable && rows != null, inList = from?.inList == true, hasWords = text.isNotBlank() || description.isNotBlank(),
            ),
            text = text,
            description = description,
            hint = hint,
            state = if (secret) "" else n.stateDescription?.toString().orEmpty(),
            viewId = viewId,
            box = area.box(screen),
            tappable = n.isClickable,
            holdable = n.isLongClickable,
            editable = n.isEditable,
            scrollable = n.isScrollable,
            checked = if (n.isCheckable) n.isChecked else null,
            selected = n.isSelected,
            focused = n.isFocused,
            enabled = n.isEnabled,
            secret = secret,
            visible = n.isVisibleToUser && area.touches(screen),
        )
        return Seen(raw, area, className, n.drawingOrder, if (n.isScrollable) goes(n, area) else emptySet(), isLoading(n, className, area, screen), n)
    }

    /**
     * A circle that turns, or the thin line under a browser's address. A bar somewhere on the page is not meant: it
     * shows how far a song or a download is, and can stay for hours.
     */
    private fun isLoading(n: AccessibilityNodeInfo, className: String, area: Area, screen: Area): Boolean {
        if (!className.endsWith("ProgressBar") && !className.endsWith("ProgressIndicator")) return false
        val range = n.rangeInfo
        val turning = range == null || Build.VERSION.SDK_INT >= 36 && range.type == AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INDETERMINATE
        val line = area.width * 10 > screen.width * 9 && area.height * 100 < screen.height && area.top * 4 < screen.height
        return turning || line
    }

    private fun goes(n: AccessibilityNodeInfo, area: Area): Set<Direction> {
        val offers = n.actionList
        val exact = SCROLLS.filterValues { it in offers }.keys
        if (exact.isNotEmpty()) return exact
        // Older lists only say "on" and "back".
        val upright = area.height >= area.width || (n.collectionInfo?.rowCount ?: 0) > 1
        return buildSet {
            if (AccessibilityAction.ACTION_SCROLL_FORWARD in offers) add(if (upright) Direction.Down else Direction.Right)
            if (AccessibilityAction.ACTION_SCROLL_BACKWARD in offers) add(if (upright) Direction.Up else Direction.Left)
        }
    }

    private fun hideCovered(tree: Tree, display: Display): Tree {
        val above = display.panes.associate { it.raw.id to display.above(it.raw.id) }
        return Tree(tree.nodes.map { n ->
            if (!n.raw.visible || tree.freePoint(n, display.area, above.getValue(n.raw.window)) != null) n
            else Seen(n.raw.copy(visible = false), n.area, n.className, n.order, n.goes, n.loading, n.info)
        })
    }

    private fun touched(w: AccessibilityWindowInfo, area: Area): List<Area> {
        if (Build.VERSION.SDK_INT < 33) return listOf(area)
        val region = Region().also(w::getRegionInScreen)
        val each = RegionIterator(region)
        val r = Rect()
        return buildList { while (each.next(r)) add(r.area()) }
    }

    companion object {
        const val MOST_NODES = 3000

        /**
         * Apps that scramble their nodes for services like this one: words and buttons are missing or belong to
         * something else. Only the picture can be trusted there, and only touches by coordinates.
         */
        val UNRELIABLE = setOf("com.tencent.mm")

        val SCROLLS = mapOf(
            Direction.Down to AccessibilityAction.ACTION_SCROLL_DOWN, Direction.Up to AccessibilityAction.ACTION_SCROLL_UP,
            Direction.Right to AccessibilityAction.ACTION_SCROLL_RIGHT, Direction.Left to AccessibilityAction.ACTION_SCROLL_LEFT,
        )
    }
}

internal fun Rect.area() = Area(left, top, right, bottom)
