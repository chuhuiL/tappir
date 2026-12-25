package app.tappir.core.fake

import app.tappir.core.contract.AppInfo
import app.tappir.core.contract.Approved
import app.tappir.core.contract.Box
import app.tappir.core.contract.Clock
import app.tappir.core.contract.Move
import app.tappir.core.contract.NodeKind
import app.tappir.core.contract.PageInfo
import app.tappir.core.contract.PhoneDriver
import app.tappir.core.contract.PhoneListener
import app.tappir.core.contract.Platform
import app.tappir.core.contract.RawNode
import app.tappir.core.contract.RawScreen
import app.tappir.core.contract.TextFiles
import app.tappir.core.contract.Touch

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
