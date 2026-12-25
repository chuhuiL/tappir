package dev.phoneagent.core.fake

import dev.phoneagent.core.contract.AppInfo
import dev.phoneagent.core.contract.Approved
import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.Clock
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.NodeKind
import dev.phoneagent.core.contract.PageInfo
import dev.phoneagent.core.contract.PhoneDriver
import dev.phoneagent.core.contract.PhoneListener
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.RawNode
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.TextFiles
import dev.phoneagent.core.contract.Touch

/** A page of the fake phone. [onMove] changes the phone's own state and may call [FakePhone.show]. */
class FakePage(val app: String, val appName: String, val title: String, val nodes: () -> List<RawNode>, val onMove: (Move, RawNode?) -> Unit = { _, _ -> })

/** A scripted phone. It counts every move and never decides anything by itself. */
class FakePhone(private var page: FakePage, private val clock: () -> Long = { 0 }) : PhoneDriver {
    val moves = mutableListOf<Move>()
    var listener: PhoneListener? = null
    var stops = 0
    /** Overrides the result of the next acts, first in first out. A result other than Sent changes nothing on the page. */
    val nextTouches = ArrayDeque<Touch>()
    var installed = listOf<AppInfo>()
    var direct = listOf<PageInfo>()
    private var looks = 0L

    fun show(next: FakePage) { page = next }

    override val platform = Platform.Android
    override suspend fun look(withPicture: Boolean) =
        RawScreen(++looks, clock(), page.app, page.appName, page.title, nodes = page.nodes())

    override suspend fun act(approved: Approved): Touch {
        val touch = nextTouches.removeFirstOrNull() ?: Touch.Sent
        moves += approved.move
        if (touch == Touch.Sent) page.onMove(approved.move, approved.element?.let { e -> page.nodes().firstOrNull { it.ref == e.ref } })
        return touch
    }

    override suspend fun awaitRest(quietMs: Long, limitMs: Long) = true
    override fun stop() { stops++ }
    override fun apps() = installed
    override fun pages() = direct
    override fun listen(listener: PhoneListener?) { this.listener = listener }
}

/** Rows from top to bottom, each 5 % high. */
fun row(ref: Int, text: String, kind: NodeKind = NodeKind.Item, tappable: Boolean = kind != NodeKind.Text && kind != NodeKind.Title, checked: Boolean? = null, editable: Boolean = kind == NodeKind.Input, hint: String = "", viewId: String = "") =
    RawNode(ref, text = text, kind = kind, tappable = tappable, checked = checked, editable = editable, hint = hint, viewId = viewId, box = Box(0.05, 0.05 + ref * 0.05, 0.95, 0.095 + ref * 0.05))

class FakeClock(var ms: Long = 1_798_200_000_000) : Clock { override fun nowMs() = ms }

class FakeFiles(val files: MutableMap<String, String> = mutableMapOf()) : TextFiles {
    override suspend fun read(name: String) = files[name]
    override suspend fun write(name: String, text: String) { files[name] = text }
    override suspend fun delete(name: String) { files.remove(name) }
    override suspend fun names(folder: String) = files.keys.filter { it.startsWith("$folder/") }.map { it.removePrefix("$folder/") }
}
