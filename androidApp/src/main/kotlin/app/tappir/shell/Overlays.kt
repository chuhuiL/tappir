package app.tappir.shell

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityManager
import android.widget.EditText
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import app.tappir.R
import app.tappir.core.contract.Agent
import app.tappir.core.contract.AgentState
import app.tappir.core.contract.Box
import app.tappir.core.contract.BrainFailure
import app.tappir.core.contract.Hearing
import app.tappir.core.contract.Lang
import app.tappir.core.contract.OpenQuestion
import app.tappir.core.contract.Phase
import app.tappir.core.contract.Question
import app.tappir.core.contract.Reply
import app.tappir.core.contract.Settings
import app.tappir.core.contract.VoicePort
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Our windows over other apps: the pill, one card at the bottom, and the [Glow] at the edges. They hang on the accessibility service, so the
 * app needs no "display over other apps" permission. None of them covers the whole screen, ever: the owner's finger
 * must always reach the phone. Main thread only, where nothing else is said.
 */
class Overlays(
    private val app: Context,
    private val service: StateFlow<AccessibilityService?>,
    private val lang: StateFlow<Lang>,
    private val settings: StateFlow<Settings>,
    private val scope: CoroutineScope,
) {
    /** True while the app itself is in front. It shows the same things itself. */
    val ownScreen = MutableStateFlow(false)
    /** True while a [Sheet] is in front. It knows nothing of a running task, and any app can open the one for sharing. */
    val sheet = MutableStateFlow(false)

    private lateinit var agent: Agent
    private lateinit var starter: Starter
    private lateinit var lookAndDo: LookAndDo

    private val saved = app.getSharedPreferences("pill", Context.MODE_PRIVATE)
    private val home get() = Spot(saved.getBoolean("right", Spot.First.right), saved.getFloat("y", Spot.First.y.toFloat()).toDouble())
    private var spot = home

    private var pill: Window<PillView>? = null
    private var card: Window<FingerOnly>? = null
    @Volatile private var glow: Glow? = null
    private var shownCard: Card? = null

    /** A card the owner opened. Cards of the agent come first. */
    private val own = MutableStateFlow<Card?>(null)
    /** The owner is writing down what to do, here or in a sheet. */
    val typing: StateFlow<Boolean> = combine(own, sheet) { card, sheet -> card == Card.Ask || sheet }.stateIn(scope, SharingStarted.Eagerly, false)
    private var voice: VoicePort? = null
    private var hearing: HearingCard? = null
    private var reading: Job? = null
    private val headsUp = MutableStateFlow<HeadsUp?>(null)
    /** The result that was already read. */
    private var read: AgentState? = null
    /** The owner tapped the line to see more. */
    private var open = false
    private var dragFrom: Pair<Int, Int>? = null
    private var hideResult: Pair<AgentState, Job>? = null

    private sealed interface Card {
        data class Approve(val question: Question) : Card
        data class Answer(val question: OpenQuestion) : Card
        data object Ask : Card
        data object Hearing : Card
        data object Reading : Card
        data class Pages(val found: Found) : Card
        data class Failed(val why: String) : Card
    }

    private class HeadsUp(val name: String) { val go = CompletableDeferred<Boolean>() }

    private class Window<V : View>(val manager: WindowManager, val root: V, val place: LayoutParams) {
        fun add() = whileServiceLives { manager.addView(root, place) }
        fun update() = whileServiceLives { manager.updateViewLayout(root, place) }
        fun remove() = whileServiceLives { manager.removeViewImmediate(root) }

        /** The service may end at any moment; then its windows are gone and every call about them fails. */
        private inline fun whileServiceLives(call: () -> Unit) {
            try {
                call()
            } catch (e: RuntimeException) {
                if (e !is WindowManager.BadTokenException && e !is IllegalArgumentException && e !is IllegalStateException) throw e
            }
        }
    }

    fun connect(agent: Agent, starter: Starter, lookAndDo: LookAndDo, voice: VoicePort?) {
        this.voice = voice
        this.agent = agent
        this.starter = starter
        this.lookAndDo = lookAndDo
        scope.launch { merge(service, lang).collect { rebuild() } }
        // TalkBack must be able to read these windows from the moment it is switched on.
        app.getSystemService(AccessibilityManager::class.java).addTouchExplorationStateChangeListener { rebuild() }
        scope.launch { merge(agent.state, settings, ownScreen, sheet, own, headsUp).collect { render() } }
        if (voice != null) scope.launch { voice.hearing.collect(::showHearing) }
        val screen = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = render()
        }
        app.registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        })
    }

    val canShow: Boolean get() = service.value != null

    val locked: Boolean get() = app.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    /** The owner has a card open and may be typing. Nothing planned may start now. */
    val ownerIsBusy: Boolean get() = sheet.value || own.value != null

    fun openAsk() { if (!ownScreen.value && !sheet.value) own.value = Card.Ask }

    /** Says what is about to start and gives the owner a few seconds to stop it. False when they did. */
    suspend fun announce(name: String): Boolean {
        if (!canShow) return false
        if (ownScreen.value) {
            Toast.makeText(app, app.speaking(lang.value).getString(R.string.shell_starting_soon, name), Toast.LENGTH_LONG).show()
            delay(HEADS_UP_MS / 2)
            return true
        }
        val notice = HeadsUp(name)
        headsUp.value = notice
        try {
            return withTimeoutOrNull(HEADS_UP_MS) { notice.go.await() } ?: true
        } finally {
            headsUp.value = null
        }
    }

    /** For a new language, colour scheme, text size or display. */
    fun rebuild() {
        val typed = card?.root?.typed()
        val of = shownCard
        close()
        render()
        if (typed != null && shownCard == of) card?.root?.typeAgain(typed)
    }

    private fun close() {
        pill?.remove()
        card?.remove()
        glow?.close()
        pill = null
        card = null
        glow = null
        shownCard = null
        dragFrom = null
    }

    private fun render() {
        val host = service.value
        val state = agent.state.value
        if (state.phase.working || ownScreen.value || sheet.value) own.value = null
        // Somebody spoke in the app and went on to another one: the words, and the way to take them back, come along.
        else if (voice?.hearing?.value.let { it is Hearing.Listening || it is Hearing.Heard }) own.value = Card.Hearing
        // What the owner has seen in the app is not told a second time outside.
        if (ownScreen.value && state.phase == Phase.Finished) read = state
        // These windows would also be drawn over the lock screen.
        if (host == null || locked) return close()
        // While a task runs, Stop and its questions stay on top of a sheet.
        if (ownScreen.value || (sheet.value && !state.phase.working)) return close()
        showCard(host, state)
        showPill(host, state)
        val mood = if (headsUp.value != null) GlowMood.Waiting else glowOf(state, hearing = own.value == Card.Hearing)
        if (settings.value.glow) (glow ?: Glow(host).also { glow = it }).show(mood) else glow?.close()
    }

    // --- pill

    private fun showPill(host: AccessibilityService, state: AgentState) {
        val look = Look(host.speaking(lang.value))
        val finished = state.phase == Phase.Finished
        if (hideResult?.first != state) {
            hideResult?.second?.cancel()
            hideResult = null
        }
        if (!state.phase.working) {
            open = false
            spot = home
        }
        val notice = headsUp.value
        val face = when {
            notice != null -> Face(look.context.getString(R.string.shell_starting_soon, notice.name), null, listOf(FaceButton.NotNow), Tone.Waiting)
            finished && read == state -> null
            else -> faceOf(state, look::word)?.let { if (open && it.detail == null) it.copy(detail = story(state, look)) else it }
        }
        if (card != null || (face == null && !settings.value.pill)) {
            pill?.remove()
            pill = null
            return
        }
        if (finished && face != null && hideResult == null) {
            hideResult = state to scope.launch {
                delay(RESULT_MS + READ_MS_PER_LETTER * (face.detail?.length ?: 0))
                read = state
                render()
            }
        }
        val window = pill ?: newPill(host, look).also { pill = it }
        window.root.show(face)
        val awake = if (state.phase.working) LayoutParams.FLAG_KEEP_SCREEN_ON else 0
        if (window.place.flags and LayoutParams.FLAG_KEEP_SCREEN_ON != awake) {
            window.place.flags = window.place.flags and LayoutParams.FLAG_KEEP_SCREEN_ON.inv() or awake
            window.update()
        }
        settle()
    }

    private fun newPill(host: AccessibilityService, look: Look): Window<PillView> {
        val root = PillView(look).apply {
            prepare(look, 8)
            onButton = ::press
            onTap = ::tapped
            onRefused = { caught++ }
        }
        val place = params(LayoutParams.WRAP_CONTENT, LayoutParams.FLAG_NOT_FOCUSABLE, "pill")
        if (Build.VERSION.SDK_INT >= 34) place.setCanPlayMoveAnimation(false)
        val window = Window(host.getSystemService(WindowManager::class.java), root, place)
        root.onDrag = { dx, dy ->
            val (x, y) = dragFrom ?: (place.x to place.y).also { dragFrom = it }
            place.x = (x + if (spot.right) -dx.toInt() else dx.toInt()).coerceAtLeast(0)
            place.y = (y + dy.toInt()).coerceAtLeast(0)
            window.update()
        }
        root.onDrop = {
            dragFrom = null
            drop(window)
        }
        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) settle() }
        window.add()
        return window
    }

    private fun tapped() {
        if (!agent.state.value.phase.working) return openAsk()
        open = !open
        render()
    }

    private fun press(button: FaceButton) {
        pill?.root?.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        when (button) {
            FaceButton.Stop -> agent.stop()
            FaceButton.DidIt -> agent.reply(Reply.HandedBack(finished = true))
            FaceButton.Close -> agent.dismiss()
            FaceButton.Save -> starter.openApp()
            FaceButton.NotNow -> headsUp.value?.go?.complete(false)
        }
    }

    private fun story(state: AgentState, look: Look): String {
        val steps = state.steps.takeLast(3).map { "· " + it.did }
        return (listOf(look.context.getString(R.string.shell_you_said, state.said)) + steps).joinToString("\n")
    }

    /** Puts the pill where [spot] says. */
    @SuppressLint("RtlHardcoded") // The owner put it on that side of the glass, whatever way the language reads.
    private fun settle() {
        val window = pill?.takeIf { dragFrom == null } ?: return
        val room = room(window) ?: return
        val display = window.manager.maximumWindowMetrics.bounds
        val y = ((room.area.height - room.pillHeight).coerceAtLeast(0.0) * spot.y * display.height()).toInt()
        val gravity = Gravity.TOP or if (spot.right) Gravity.RIGHT else Gravity.LEFT
        if (window.place.gravity == gravity && window.place.x == 0 && window.place.y == y) return
        window.place.gravity = gravity
        window.place.x = 0
        window.place.y = y
        window.update()
    }

    private fun drop(window: Window<PillView>) {
        val room = room(window) ?: return
        val display = window.manager.maximumWindowMetrics.bounds
        val away = window.place.x.toDouble() / display.width() + room.pillWidth / 2
        val right = if (spot.right) away < room.area.width / 2 else away > room.area.width / 2
        val free = (room.area.height - room.pillHeight).coerceAtLeast(0.01)
        spot = Spot(right, (window.place.y.toDouble() / display.height() / free).coerceIn(0.0, 1.0))
        saved.edit().putBoolean("right", spot.right).putFloat("y", spot.y.toFloat()).apply()
        settle()
    }

    private fun room(window: Window<PillView>): Room? {
        if (window.root.width == 0) return null
        val metrics = window.manager.maximumWindowMetrics
        val bars = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val w = metrics.bounds.width().toDouble()
        val h = metrics.bounds.height().toDouble()
        return Room(Box(bars.left / w, bars.top / h, 1 - bars.right / w, 1 - bars.bottom / h), window.root.width / w, window.root.height / h)
    }

    // --- staying out of the way of the agent. These may be called from any thread.

    /** Touches that landed on the pill although no finger made them. They went no further. */
    @Volatile var caught = 0
        private set

    /** Moves the pill if it covers [region], and says whether it did. Stop stays where a finger can reach it. */
    suspend fun stepAside(region: Box?): Boolean {
        if (region == null) return false
        return withContext(NonCancellable + Dispatchers.Main) {
            val window = pill ?: return@withContext false
            val free = room(window)?.let { freeSpot(spot, region, it) }
            if (free == null || free == spot) return@withContext false
            spot = free
            settle()
            window.root.nextFrame()
            // Before Android 14 the system lets the window glide to its new place.
            delay(if (Build.VERSION.SDK_INT < 34) 300 else 50)
            true
        }
    }

    /** Where our windows are now, in display pixels. The light is not among them: it is in nobody's way. */
    fun areas(): List<Rect> = listOfNotNull(pill?.root, card?.root).filter { it.isAttachedToWindow }.map {
        val at = IntArray(2)
        it.getLocationOnScreen(at)
        Rect(at[0], at[1], at[0] + it.width, at[1] + it.height)
    }

    fun lights(): List<Rect> = glow?.areas().orEmpty()

    /**
     * Runs [act] while our windows neither show nor take touches: for a picture, or for a swipe that crosses the pill
     * wherever it stands. Never for long, because Stop is gone in the meantime.
     */
    suspend fun <T> outOfTheWay(act: suspend () -> T): T {
        // First the way back, then the hiding: a task that is stopped in between must not take Stop with it.
        val limit = scope.launch { delay(MOST_AWAY_MS); present(true) }
        try {
            withContext(NonCancellable + Dispatchers.Main) {
                present(false)
                (listOfNotNull(pill?.root, card?.root) + glow?.views.orEmpty()).map { launch { it.nextFrame() } }.joinAll()
            }
            return act()
        } finally {
            limit.cancel()
            withContext(NonCancellable + Dispatchers.Main) { present(true) }
        }
    }

    private fun present(on: Boolean) {
        for (window in listOfNotNull(pill, card)) {
            val flags = window.place.flags
            window.root.alpha = if (on) 1f else 0f
            window.place.flags = if (on) flags and LayoutParams.FLAG_NOT_TOUCHABLE.inv() else flags or LayoutParams.FLAG_NOT_TOUCHABLE
            if (window.place.flags != flags) window.update()
        }
        glow?.views?.forEach { it.alpha = if (on) 1f else 0f }
    }

    /**
     * Until the change is on the screen and the input system knows it. OpenPhoneUse (MIT) found that a fixed pause is
     * not enough on a busy phone: the touch still lands on the overlay and is lost.
     */
    private suspend fun View.nextFrame() {
        withTimeoutOrNull(400) {
            suspendCancellableCoroutine { done ->
                viewTreeObserver.registerFrameCommitCallback { if (done.isActive) done.resume(Unit) }
                invalidate()
            }
        }
        delay(32)
    }

    // --- card

    private fun showHearing(now: Hearing) {
        val on = now is Hearing.Listening || now is Hearing.Heard
        if (on && own.value != Card.Hearing) closeCard()
        if (on != (own.value == Card.Hearing)) own.value = if (on) Card.Hearing else null
        hearing?.show(now)
        glow?.level = (now as? Hearing.Listening)?.level ?: 0f
    }

    private fun showCard(host: AccessibilityService, state: AgentState) {
        val question = state.question
        val openQuestion = state.openQuestion
        val wanted = when {
            question != null -> Card.Approve(question)
            openQuestion != null -> Card.Answer(openQuestion)
            else -> own.value
        }
        if (wanted == shownCard && (wanted == null) == (card == null)) return
        card?.remove()
        card = null
        shownCard = wanted
        if (wanted == null) return

        val look = Look(host.speaking(lang.value))
        val typing = wanted is Card.Ask || wanted is Card.Answer
        val root = FingerOnly(look.context).apply {
            prepare(look, 12)
            addView(content(wanted, Cards(look)))
            if (wanted is Card.Approve || wanted is Card.Answer) {
                rest(READING_MS)
                onRefused = { findViewWithTag<View>(Cards.REFUSAL)?.visibility = View.VISIBLE }
            } else if (wanted != Card.Hearing) {
                // The keyboard is outside too: while it is open, a press beside the card may be a letter.
                onOutside = { if (rootWindowInsets?.isVisible(WindowInsets.Type.ime()) != true) closeCard() }
            }
        }
        val display = host.resources.displayMetrics
        val place = params(
            minOf(display.widthPixels, look.dp(560)),
            LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or LayoutParams.FLAG_KEEP_SCREEN_ON or if (typing) 0 else LayoutParams.FLAG_NOT_FOCUSABLE,
            "card",
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            // Keeps the card above the keyboard.
            @Suppress("DEPRECATION")
            softInputMode = LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                if (wanted is Card.Ask) LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE else LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED
        }
        card = Window(host.getSystemService(WindowManager::class.java), root, place).also {
            root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> it.clearOfNavigation() }
            // The keyboard closes and the card sinks to the edge without a new layout.
            root.setOnApplyWindowInsetsListener { _, insets -> insets.also { _ -> it.clearOfNavigation() } }
            it.add()
            if (wanted is Card.Ask) root.typeNow()
            if (wanted is Card.Hearing) root.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            if (typing) root.onBack(::closeCard)
        }
    }

    /** Our windows lie above the navigation bar, and Android 16 then no longer keeps them out of it. */
    private fun Window<FingerOnly>.clearOfNavigation() {
        root.postOnAnimation {
            val metrics = manager.maximumWindowMetrics
            val bar = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom
            val at = IntArray(2).also(root::getLocationOnScreen)
            val below = at[1] + root.height - (metrics.bounds.height() - bar)
            if (below > 0 && place.y == 0) {
                place.y = below
                update()
            }
        }
    }

    private fun content(card: Card, cards: Cards): View = when (card) {
        is Card.Approve -> cards.question(card.question, { yes -> agent.reply(Reply.Approve(card.question.id, yes)) }, agent::stop)
        is Card.Answer -> cards.openQuestion(card.question, { agent.reply(Reply.Say(it)) }, agent::stop)
        Card.Ask -> cards.ask(
            newest = starter.newest(),
            go = { closeCard(); starter.say(it) },
            run = { closeCard(); starter.run(it.id) },
            lookHere = { readScreen() },
            speak = voice?.let { voice -> { closeCard(); voice.listen() } },
            openApp = { closeCard(); starter.openApp() },
            close = ::closeCard,
        )
        Card.Hearing -> cards.hearing({ voice?.go() }, { voice?.cancel() }).also { hearing = it; voice?.hearing?.value?.let(it::show) }.view
        Card.Reading -> cards.wait(R.string.shell_reading)
        is Card.Pages -> cards.suggestions(card.found.pages, { page ->
            closeCard()
            scope.launch { lookAndDo.open(card.found, page)?.let { why -> own.value = Card.Failed(why) } }
        }, ::closeCard)
        is Card.Failed -> cards.failed(card.why, ::closeCard)
    }

    /** Only cards the owner opened. A question stays until it is answered. */
    private fun closeCard() {
        reading?.cancel()
        own.value = null
    }

    private fun readScreen() {
        // Our own card must be gone before the look, or it would be all the model sees.
        closeCard()
        reading = scope.launch {
            own.value = try {
                val found = lookAndDo.here(looked = { own.value = Card.Reading })
                Card.Pages(found)
            } catch (e: BrainFailure) {
                Card.Failed(e.message.orEmpty())
            }
        }
    }

    // --- shared

    private fun FingerOnly.prepare(look: Look, edge: Int) {
        val room = look.dp(edge)
        setPadding(room, room, room, room)
        clipToPadding = false
        clipChildren = false
        // The agent must not read its own words back, and other services have no business here.
        importantForAccessibility =
            if (app.assistedOwner()) View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private fun params(width: Int, flags: Int, name: String) = LayoutParams(
        width, LayoutParams.WRAP_CONTENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_TOUCH_MODAL or flags, PixelFormat.TRANSLUCENT,
    ).apply { title = "${app.packageName} $name" }

    private fun View.onBack(close: () -> Unit) {
        if (Build.VERSION.SDK_INT < 33) return
        val dispatcher = findOnBackInvokedDispatcher() ?: return
        dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, OnBackInvokedCallback(close))
    }

    private companion object {
        /** Long enough that a finger already on its way does not answer. */
        const val READING_MS = 600L
        const val HEADS_UP_MS = 5_000L
        const val RESULT_MS = 8_000L
        const val READ_MS_PER_LETTER = 80L
        const val MOST_AWAY_MS = 1_900L
    }
}

/** Puts the cursor into the first text field and opens the keyboard. */
fun View.typeNow() {
    val field = fields().firstOrNull() ?: return
    field.requestFocus()
    field.post { field.windowInsetsController?.show(WindowInsets.Type.ime()) }
}

/** What the owner has typed so far, field by field. */
fun View.typed(): List<String> = fields().map { it.text.toString() }

/** The same card was built again, for dark mode or because the phone was turned. */
fun View.typeAgain(typed: List<String>) {
    fields().zip(typed).forEach { (field, text) ->
        field.setText(text)
        field.setSelection(field.length())
    }
}

private fun View.fields(): List<EditText> = when (this) {
    is EditText -> listOf(this)
    is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).fields() }
    else -> emptyList()
}
