package dev.phoneagent.app.control

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import dev.phoneagent.core.contract.AppInfo
import dev.phoneagent.core.contract.Approved
import dev.phoneagent.core.contract.Box
import dev.phoneagent.core.contract.Direction
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.MoveKind
import dev.phoneagent.core.contract.PageInfo
import dev.phoneagent.core.contract.PhoneDriver
import dev.phoneagent.core.contract.PhoneListener
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.RawScreen
import dev.phoneagent.core.contract.Touch
import dev.phoneagent.core.contract.WindowKind
import dev.phoneagent.core.contract.kind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** Sees and moves the phone through the accessibility service. One move at a time. */
internal class AndroidPhone(private val service: AccessibilityService) : PhoneDriver {
    override val platform = Platform.Android

    val rest = RestWatch(SystemClock::uptimeMillis)
    private val installed = InstalledApps(service)
    @Volatile var listener: PhoneListener? = null
        private set
    val fingers = Fingers(service) { listener?.ownerTouched() }

    private val reader = TreeReader(service)
    private val shots = Shots(service)
    private val typist = Typist(service)
    @Volatile private var pages: DirectPages? = null
    private val generations = Generations()
    private val turn = Mutex()

    /** What the driver has to remember of a look, to touch something in it later. */
    private class Look(val number: Long, val app: String, val tree: Tree, val outline: Outline?, val wholePage: Boolean) {
        private val at = SystemClock.uptimeMillis()
        val secondsAgo: Int get() = ((SystemClock.uptimeMillis() - at) / 1000).toInt() + 1
    }

    private val looks = ArrayDeque<Look>()

    /** The last thing pressed through its node, and how much had changed on the screen until then. */
    private var pressed: Pair<Seen, Long>? = null

    /** Window and time of the newest page that shows nothing. */
    @Volatile private var closedSince: Pair<Int, Long>? = null

    // Seeing

    override suspend fun look(withPicture: Boolean): RawScreen = withContext(Dispatchers.Default) {
        if (locked()) return@withContext RawScreen(numbers.incrementAndGet(), System.currentTimeMillis(), app = "", appName = "", locked = true)
        // One page has gone and the next one isn't there yet.
        if (!arrived(reader.display()) && connected) awaitRest(100, 2000)
        var shot: Shot?
        var display: Display
        var tree: Tree
        var tries = 0
        while (true) {
            fresh()
            val before = rest.changes
            display = reader.display()
            tree = reader.tree(display)
            // Our own app shows the owner's details and settings. They are no business of a model.
            val picture = if (withPicture && display.app != service.packageName && !secretBehind(display)) shots.take(display) else null
            // Android reports a change up to a sixth of a second late, too late to rely on here. So the list is read
            // before and after the picture. A ticking clock doesn't matter, but if the page has moved, list and
            // picture show two different moments.
            val same = coroutineScope {
                val coded = picture?.let { async { shots.encode(it, secrets(tree)) } }
                val same = if (picture == null && rest.changes == before) true else {
                    fresh()
                    reader.tree(reader.display()).sameAs(tree)
                }
                shot = coded?.await()
                same
            }
            if (same || ++tries == LOOK_TRIES) break
            awaitRest(150, 600)
        }
        // A black picture of a page that has something on it would only confuse the model. Better none.
        val seen = shot?.takeUnless { it.outline.black && display.front?.let { page -> shots.isForbidden(page.raw.id) } == true }
        val look = numbers.incrementAndGet()
        synchronized(looks) {
            looks.addFirst(Look(look, display.app, tree, seen?.outline, display.hasWholePage))
            while (looks.size > LOOKS_KEPT) looks.removeLast()
        }
        RawScreen(
            look = look,
            takenAtMs = System.currentTimeMillis(),
            app = display.app,
            appName = installed.name(display.app),
            page = display.front?.raw?.title.orEmpty(),
            windows = display.panes.map { it.raw },
            nodes = tree.nodes.map { it.raw },
            picture = seen?.picture,
        )
    }

    private fun secrets(tree: Tree) = tree.nodes.filter { it.raw.secret && it.raw.visible }.map { it.area }

    /**
     * Android doesn't list the page behind a dialog, but a picture still shows it. If that page has a password field,
     * nobody can tell any more what to paint over.
     */
    private fun secretBehind(display: Display): Boolean = !display.hasWholePage &&
        synchronized(looks) { looks.firstOrNull { it.wholePage } }?.tree?.nodes?.any { it.raw.secret } == true

    private fun remembered(look: Long): Look? = synchronized(looks) { looks.firstOrNull { it.number == look } }

    /** Android keeps copies of nodes, and an app that forgets to report a change leaves an old one in there. */
    private fun fresh() {
        if (Build.VERSION.SDK_INT >= 33) service.clearCache()
    }

    /** False for good once the owner has switched the service off. */
    private val connected: Boolean get() = PhoneControl.instance === service

    fun locked(): Boolean = service.getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
        !service.getSystemService(PowerManager::class.java).isInteractive

    override suspend fun awaitRest(quietMs: Long, limitMs: Long): Boolean {
        val end = SystemClock.uptimeMillis() + limitMs
        while (true) {
            val left = end - SystemClock.uptimeMillis()
            val wait = rest.untilQuiet(quietMs)
            if (wait <= 0 && settled()) return true
            if (left <= 0) return false
            delay(wait.coerceIn(20, 100).coerceAtMost(left))
        }
    }

    /** Quiet alone is not rest: between two pages there is no window for a moment, and a slow page just shows a circle. */
    private suspend fun settled(): Boolean = withContext(Dispatchers.Default) {
        val display = reader.display()
        arrived(display) && !reader.tree(display, only = display.front?.raw?.id, limitMs = 1000).loading
    }

    /** False between two pages. A page that stays closed for longer than any app takes to start will never open up. */
    private fun arrived(display: Display): Boolean {
        val front = display.front ?: return false
        if (!display.closed) return true
        val now = SystemClock.uptimeMillis()
        val since = closedSince?.takeIf { it.first == front.raw.id } ?: (front.raw.id to now).also { closedSince = it }
        return now - since.second > 1500
    }

    // Moving

    override suspend fun act(approved: Approved): Touch {
        val generation = approved.generation
        if (!generations.enter(generation)) return Touch.Refused
        val go = { connected && generations.alive(generation) }
        return turn.withLock {
            withContext(Dispatchers.Default) {
                if (!go() || locked()) return@withContext Touch.Refused
                try {
                    // The agent has no business in its own app, least of all where it asks for permission.
                    if (approved.screen.app == service.packageName && approved.move.kind in TOUCHES) Touch.Refused
                    else carryOut(approved, go)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RuntimeException) {
                    // The app or the service went away in the middle of it.
                    Log.w("PhoneControl", "${approved.move::class.simpleName} broke off: ${e::class.simpleName}")
                    Touch.Unsure
                }
            }
        }
    }

    private suspend fun carryOut(a: Approved, go: () -> Boolean): Touch = when (val move = a.move) {
        is Move.Tap -> press(a, long = false, go)
        is Move.Hold -> press(a, long = true, go)
        is Move.Type -> type(a, move.text, go)
        is Move.Scroll -> scroll(a, move.direction, go)
        is Move.Drag -> drag(a, move, go)
        is Move.OpenApp -> openApp(move.name, go)
        is Move.OpenPage -> openPage(move, go)
        Move.Back -> if (stillIn(a)) key(AccessibilityService.GLOBAL_ACTION_BACK, go) else Touch.Missed
        Move.Home -> key(AccessibilityService.GLOBAL_ACTION_HOME, go)
        Move.Enter -> if (stillIn(a)) typist.enter(a.screen.app, go).also { rest.moved() } else Touch.Missed
        is Move.Wait -> {
            val end = SystemClock.uptimeMillis() + move.ms.coerceIn(0, 30_000)
            while (go() && SystemClock.uptimeMillis() < end) delay(50)
            Touch.Sent
        }
        // These are for the loop and the owner. The phone has no part in them.
        Move.ReadList, is Move.Ask, is Move.HandOver, is Move.Done, is Move.GiveUp -> Touch.Refused
    }

    /** Another app may have come to the front since: a call, an alarm, the owner. */
    private fun stillIn(a: Approved): Boolean = reader.display().app == a.screen.app

    /** An element of an earlier look, found again on the screen of now. */
    private class Found(val node: Seen, val tree: Tree, val display: Display, val above: List<Area>) {
        val info: AccessibilityNodeInfo get() = checkNotNull(node.info)
        fun point(avoid: List<Area> = emptyList()) = tree.freePoint(node, display.area, above + avoid)
    }

    private fun find(a: Approved, ref: Int): Found? {
        val look = remembered(a.screen.look) ?: return null
        val before = look.tree.nodes.getOrNull(ref) ?: return null
        fresh()
        val display = reader.display()
        if (display.app != look.app) return null
        val tree = reader.tree(display, only = before.raw.window)
        // Covered nodes are not visible ones, so this also answers whether something lies on top.
        val node = tree.again(before, look.secondsAgo) { it.info == before.info }
            ?.takeIf { tree.sameRow(before, look.tree, it, look.secondsAgo) } ?: return null
        return Found(node, tree, display, display.above(before.raw.window))
    }

    private suspend fun press(a: Approved, long: Boolean, go: () -> Boolean): Touch {
        val ref = a.element?.ref ?: return pressPoint(a, a.point ?: return Touch.Refused, long, go)
        val found = find(a, ref) ?: return Touch.Missed
        val node = found.node
        val line = listOf(node) + found.tree.ancestors(node).take(3)
        val target = line.firstOrNull { if (long) it.raw.holdable else it.raw.tappable }
        if (!(target ?: node).raw.enabled) return Touch.Refused
        // Pressed a moment ago, and nothing happened: the app doesn't listen to this. Use a finger now.
        val deaf = pressed?.let { (before, changes) -> changes == rest.changes && before.info == node.info } == true
        if (target != null && !deaf) {
            val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
            if (!go()) return Touch.Refused
            val changes = rest.changes
            rest.moved()
            if (checkNotNull(target.info).performAction(action)) {
                pressed = node to changes
                return Touch.Sent
            }
        }
        pressed = null
        val (x, y) = found.point(avoid = if (PhoneControl.ownWindows == null) found.display.ours else emptyList()) ?: return Touch.Missed
        return finger(Stroke(x, y, x, y), if (long) Fingers.HOLD_MS else Fingers.TAP_MS, found.display, go)
    }

    /** Without a node there is only the picture to go by, so the place must still look the way it did. */
    private suspend fun pressPoint(a: Approved, at: Point, long: Boolean, go: () -> Boolean): Touch {
        if (at !in EVERYWHERE) return Touch.Refused
        val display = reader.display()
        if (!looksTheSame(a, at, display)) return Touch.Missed
        val x = (at.x * display.area.width).toInt().coerceIn(0, display.area.width - 1)
        val y = (at.y * display.area.height).toInt().coerceIn(0, display.area.height - 1)
        return finger(Stroke(x, y, x, y), if (long) Fingers.HOLD_MS else Fingers.TAP_MS, display, go)
    }

    /**
     * The gate looks again without a picture just before a move. Then what stood there must still stand there. Where the
     * list says nothing about the place, as in WeChat or on a map, it must look as it did on the last picture before.
     */
    private suspend fun looksTheSame(a: Approved, at: Point, display: Display): Boolean {
        val look = remembered(a.screen.look) ?: return false
        if (display.app != look.app) return false
        val there = look.tree.nodes.filter { it.raw.visible && at in it.raw.box }.minByOrNull { it.area.size }
        val named = there != null && there.area.size * 10 < display.area.size
        val before = look.outline ?: if (named) null else synchronized(looks) {
            looks.firstOrNull { it.number < look.number && it.outline != null }?.takeIf { it.app == look.app }?.outline
        }
        if (before == null) return there != null && find(a, there.raw.ref) != null
        val now = shots.take(display) ?: return false
        return shots.encode(now, secrets(look.tree)).outline.sameAround(before, at.x, at.y)
    }

    private suspend fun finger(stroke: Stroke, ms: Long, display: Display, go: () -> Boolean): Touch {
        val aside = PhoneControl.ownWindows
        val inTheWay = (display.ours + aside?.areas().orEmpty().map { it.area() }).any { it.size > 1 && it.has(stroke.x1, stroke.y1) }
        if (display.app == service.packageName || display.closed) return Touch.Refused
        rest.moved()
        val touch = when {
            !inTheWay -> fingers.play(stroke, ms, go)
            aside == null -> Touch.Refused
            else -> aside.outOfTheWay { fingers.play(stroke, ms, go) }
        }
        rest.moved()
        return touch
    }

    private suspend fun type(a: Approved, text: String, go: () -> Boolean): Touch {
        val ref = a.element?.ref
        if (ref == null) {
            if (!stillIn(a)) return Touch.Missed
            return typist.type(null, a.screen.app, text, open = { false }, go).also { rest.moved() }
        }
        val found = find(a, ref) ?: return Touch.Missed
        if (!found.node.raw.editable) return Touch.Refused
        val open: suspend () -> Boolean = {
            find(a, ref)?.point()?.let { (x, y) -> finger(Stroke(x, y, x, y), Fingers.TAP_MS, found.display, go) == Touch.Sent } == true
        }
        rest.moved()
        return typist.type(found.info, a.screen.app, text, open, go).also { rest.moved() }
    }

    private suspend fun scroll(a: Approved, way: Direction, go: () -> Boolean): Touch {
        val from = a.element?.let { find(a, it.ref) ?: return Touch.Missed }
        val display = from?.display ?: reader.display()
        if (display.app != a.screen.app) return Touch.Missed
        val tree = from?.tree ?: reader.tree(display, only = display.front?.raw?.id)
        val list = tree.list(way, from?.node)
        if (list != null && way in list.goes) {
            val exact = TreeReader.SCROLLS.getValue(way)
            val info = checkNotNull(list.info)
            val action = when {
                exact in info.actionList -> exact.id
                way == Direction.Down || way == Direction.Right -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                else -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            if (!go()) return Touch.Refused
            rest.moved()
            if (info.performAction(action)) return Touch.Sent
        }
        // No list, or one that says it is at its end. A swipe shows the truth, and some pages load more only then.
        val keyboard = display.panes.filter { it.raw.kind == WindowKind.Keyboard }.flatMap { it.touched }
            .filter { it.width * 2 > display.area.width }.minOfOrNull { it.top } ?: display.area.bottom
        val page = (list?.area ?: display.front?.area ?: display.area).cutTo(display.area.copy(bottom = keyboard))
        if (page.isEmpty) return Touch.Refused
        return finger(swipe(page, way).offEdges(display.area, inner(display.area)), Fingers.SWIPE_MS, display, go)
    }

    /** The finger goes the other way: to see what is further down, it moves up. */
    private fun swipe(page: Area, way: Direction): Stroke {
        val dx = page.width * 3 / 10
        val dy = page.height * 3 / 10
        val (x, y) = page.centerX to page.centerY
        return when (way) {
            Direction.Down -> Stroke(x, y + dy, x, y - dy)
            Direction.Up -> Stroke(x, y - dy, x, y + dy)
            Direction.Right -> Stroke(x + dx, y, x - dx, y)
            Direction.Left -> Stroke(x - dx, y, x + dx, y)
        }
    }

    /** The display without the strips that belong to Android's own gestures. */
    private fun inner(screen: Area): Area {
        val strips = service.getSystemService(WindowManager::class.java).currentWindowMetrics.windowInsets
            .getInsets(WindowInsets.Type.systemGestures())
        val least = (24 * service.resources.displayMetrics.density).toInt()
        return Area(
            screen.left + maxOf(strips.left, least), screen.top + maxOf(strips.top, least),
            screen.right - maxOf(strips.right, least), screen.bottom - maxOf(strips.bottom, least),
        )
    }

    private suspend fun drag(a: Approved, move: Move.Drag, go: () -> Boolean): Touch {
        if (move.from !in EVERYWHERE || move.to !in EVERYWHERE) return Touch.Refused
        val display = reader.display()
        if (!looksTheSame(a, move.from, display)) return Touch.Missed
        fun x(p: Point) = (p.x * display.area.width).toInt()
        fun y(p: Point) = (p.y * display.area.height).toInt()
        val stroke = Stroke(x(move.from), y(move.from), x(move.to), y(move.to)).offEdges(display.area, inner(display.area))
        return finger(stroke, Fingers.DRAG_MS, display, go)
    }

    private fun key(action: Int, go: () -> Boolean): Touch {
        if (!go()) return Touch.Refused
        rest.moved()
        return if (service.performGlobalAction(action)) Touch.Sent else Touch.Refused
    }

    private suspend fun openApp(name: String, go: () -> Boolean): Touch {
        val app = installed.find(name) ?: return Touch.Refused
        val intent = installed.open(app, name) ?: return Touch.Refused
        return start(intent, app.id, go)
    }

    private suspend fun openPage(move: Move.OpenPage, go: () -> Boolean): Touch {
        val pages = directPages()
        if (pages.isCopy(move.name)) return if (go() && pages.copy(move.values)) Touch.Sent else Touch.Refused
        pages.panel(move.name)?.let { return key(it, go) }
        val intent = pages.intent(move.name, move.values) ?: return Touch.Refused
        val app = pages.appOf(intent)
        // Without a name of its own, Android takes the page for the one that is still open from last time, and brings
        // that one back with what was filled in then.
        return start(intent.setIdentifier(UUID.randomUUID().toString()), app, go)
    }

    /** Some phones quietly drop an app that is started from the background, so this waits to see it. */
    private suspend fun start(intent: Intent, app: String?, go: () -> Boolean): Touch {
        val front = reader.display().app
        if (!go()) return Touch.Refused
        rest.moved()
        val before = rest.changes
        try {
            service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            return Touch.Refused
        } catch (_: SecurityException) {
            return Touch.Refused
        }
        val begin = SystemClock.uptimeMillis()
        while (go() && SystemClock.uptimeMillis() < begin + START_MS) {
            val changed = rest.changes != before
            val waited = SystemClock.uptimeMillis() - begin
            val now = reader.display()
            val there = when {
                app == null -> changed
                // It may have been in front already, showing this very page. Then nothing will change.
                now.app == app -> changed || waited > 1000
                // Many apps begin with a question from somebody else: may it send notifications, open with what?
                else -> now.front != null && now.app != front && waited > 1500
            }
            if (there) {
                rest.moved()
                return Touch.Sent
            }
            delay(60)
        }
        return Touch.Unsure
    }

    // The rest

    override fun stop() {
        generations.stop()
        fingers.lift()
    }

    override fun apps(): List<AppInfo> = installed.all()

    override fun pages(): List<PageInfo> = directPages().infos

    private fun directPages(): DirectPages = pages ?: DirectPages(service).also { pages = it }

    /** Apps come and go, and with them the pages they offer. Takes a while. */
    fun refresh() {
        installed.refresh()
        pages = DirectPages(service)
    }

    override fun listen(listener: PhoneListener?) {
        this.listener = listener
    }

    private companion object {
        /** Shared by all instances: after a restart of the service, an old number must not mean a new screen. */
        val numbers = AtomicLong()
        /** Points are fractions. A model that answers in pixels must not end up pressing the bottom right corner. */
        val EVERYWHERE = Box(0.0, 0.0, 1.0, 1.0)
        val TOUCHES = setOf(MoveKind.Tap, MoveKind.Hold, MoveKind.Type, MoveKind.Scroll, MoveKind.Drag, MoveKind.Enter)
        const val LOOK_TRIES = 3
        const val LOOKS_KEPT = 6
        const val START_MS = 8000L
    }
}
