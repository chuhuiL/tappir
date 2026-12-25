package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.Change
import dev.phoneagent.core.contract.Direction
import dev.phoneagent.core.contract.Element
import dev.phoneagent.core.contract.Ending
import dev.phoneagent.core.contract.LogLine
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.MoveGate
import dev.phoneagent.core.contract.PageMark
import dev.phoneagent.core.contract.Passage
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Route
import dev.phoneagent.core.contract.RouteStep
import dev.phoneagent.core.contract.RouteWalker
import dev.phoneagent.core.contract.Screen
import dev.phoneagent.core.contract.ScreenReader
import dev.phoneagent.core.contract.Selector
import dev.phoneagent.core.contract.Submitted
import dev.phoneagent.core.contract.TaskRecord
import dev.phoneagent.core.contract.Touch
import dev.phoneagent.core.contract.Trace
import dev.phoneagent.core.contract.Walk
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * Walks a saved route. The page must be the one from last time and exactly one element must fit. If not, it waits
 * a little, because pages load slowly, and then it is lost and the model goes on from there.
 *
 * - Every move goes through [MoveGate], so a saved "send" asks the owner on every run.
 * - A step that may have landed is never done twice. If its effect can't be seen, the walk ends there.
 * - A switch is tapped only when it is not yet in the wanted state.
 * - An app that comes back on the page where it was left is walked back to its first page.
 */
class SavedRouteWalker(
    private val reader: ScreenReader,
    /** The move that closes a harmless pop-up on this screen, or null. The word lists for that belong to the safety part. */
    private val closePopUp: (Screen) -> Move? = { null },
    /** How many looks a page gets before the walk is lost. */
    private val patience: Int = 12,
) : RouteWalker {

    override suspend fun walk(route: Route, task: TaskRecord, gate: MoveGate, onStep: (TaskRecord, String) -> Unit): Walk =
        Run(route.steps, task, gate, onStep).walk()

    private sealed interface Arrival {
        class At(val index: Int, val screen: Screen, val element: Element?) : Arrival
        class Nowhere(val why: String) : Arrival
        class Over(val walk: Walk) : Arrival
    }

    private sealed interface Fit {
        class Yes(val element: Element?) : Fit
        /** [samePage]: the page is right and only the element is missing. */
        class No(val why: String, val samePage: Boolean = false, val several: Boolean = false) : Fit
    }

    private sealed interface Done {
        data object Yes : Done
        /** Nothing was touched, so it may be tried again, but not more than [most] times. */
        class Missed(val why: String, val most: Int, val line: LogLine? = null) : Done
        class Over(val walk: Walk) : Done
    }

    /** A step that was sent without a visible effect: its place in the route and in the log. [before]: the screen it left as it was. */
    private class Doubt(val step: Int, val line: Int, val did: String, val before: Screen?)

    private inner class Run(val steps: List<RouteStep>, var task: TaskRecord, val gate: MoveGate, val onStep: (TaskRecord, String) -> Unit) {
        val say = Say(task.lang)
        var popUps = 0
        var doubt: Doubt? = null

        suspend fun walk(): Walk {
            if (task.log.isNotEmpty()) return lost(0, say.begun())
            for (template in steps.flatMap { it.templates() }) if (Blanks.fill(template, task.blanks) == null) {
                return lost(0, say.missing(Blanks.names(template).firstOrNull { it !in task.blanks } ?: Blanks.names(template).first()))
            }
            var i = 0
            var missed = 0
            while (i < steps.size) {
                val next = steps[i].move
                if (next == Move.ReadList) return lost(i, say.readFirst())
                if (next is Move.Wait) { delay(next.ms.coerceIn(0, 10_000)); i++; continue }
                val at = when (val a = arrive(i)) {
                    is Arrival.At -> a
                    is Arrival.Nowhere -> return lost(i, a.why)
                    is Arrival.Over -> return a.walk
                }
                i = at.index
                if (Detours.fromAnywhere(steps[i].move)) doubt = null
                else if (isDead(at.screen)) return lost(i, say.unsure(doubt!!.did))
                else settleDoubt(at.screen)
                when (val done = perform(at)) {
                    Done.Yes -> { missed = 0; steps[i++].then?.let { awaitEnd(it, i) }?.let { return it } }
                    is Done.Missed -> if (++missed > done.most) {
                        done.line?.let(::log)
                        return lost(i, done.why)
                    }
                    is Done.Over -> return done.walk
                }
            }
            return if (steps.lastOrNull()?.then != null || reachedByItself()) Walk.Finished(task) else lost(steps.size, say.endUnknown())
        }

        /** If the last step left no trace on the screen, that is where it stopped, not at the step after it. */
        fun lost(at: Int, why: String) = Walk.Lost(task, doubt?.step ?: at, why)

        /**
         * "Open the settings" needs no mark: it is enough that something came up. A page that was given values is only
         * filled in, and nobody has pressed its last button yet.
         */
        fun reachedByItself(): Boolean {
            val last = steps.lastOrNull()?.move ?: return false
            return Detours.fromAnywhere(last) && (last as? Move.OpenPage)?.values.isNullOrEmpty() && task.log.lastOrNull()?.worked == true
        }

        /** The next step is on the same page, and that page still looks as if the tap before had never happened. */
        fun isDead(screen: Screen): Boolean = doubt?.before?.fingerprint == screen.fingerprint

        /** The next page came, so the step before did land. */
        fun settleDoubt(screen: Screen) {
            val d = doubt ?: return
            doubt = null
            task = task.copy(log = task.log.mapIndexed { n, line ->
                if (n == d.line) line.copy(sure = true, worked = true, trace = line.trace?.copy(after = reader.mark(screen))) else line
            })
        }

        suspend fun see(): Screen {
            gate.awaitRest(QUIET_MS, REST_LIMIT_MS)
            return reader.read(gate.look(false), task.lang)
        }

        // Finding the page and the element

        /** Waits for step [first]. "Back" and scrolling are skipped when the thing they lead to is in sight already. */
        suspend fun arrive(first: Int): Arrival {
            var goal = first
            while (goal < steps.lastIndex && (steps[goal].move == Move.Back || steps[goal].move is Move.Scroll)) goal++
            var why = ""
            var scrolls = 0
            var backs = 0
            var last = ""
            var turn = -1
            while (++turn < patience) {
                val screen = see()
                if (screen.raw.locked) return Arrival.Nowhere(say.locked())
                for (j in goal downTo first) {
                    // Give a list one more look before scrolling it: the rows may only be late.
                    if (j < goal && steps[j].move is Move.Scroll && turn == 0) continue
                    // Going back is left out only where the page can be told from the one before it.
                    if (j > first && steps.subList(first, j).any { it.move == Move.Back && (steps[j].on.title.isEmpty() || it.on.title == steps[j].on.title) }) continue
                    val fit = fit(screen, steps[j]) as? Fit.Yes ?: continue
                    return if (needsTwinCheck(steps[j], screen)) withoutTwin(j, screen, fit.element!!) else Arrival.At(j, screen, fit.element)
                }
                val no = fit(screen, steps[goal]) as? Fit.No ?: Fit.No(say.otherPage("", screen.title))
                why = no.why
                if (popUpClosed(screen) { return Arrival.Over(it) }) continue
                // A list is longer on another day. Looking further down is harmless.
                if (no.samePage && !no.several && turn > 0 && screen.moreBelow && scrolls < MOST_SCROLLS && isRow(goal)) {
                    pass(Move.Scroll(), screen)?.let { return Arrival.Over(it) }
                    if (scrolls++ == 0) {
                        val mark = reader.mark(screen)
                        log(line(Move.Scroll(), say.lookedFor(filled(steps[goal].selector!!.text)), say.nowOn(screen.title), screen, trace = Trace(mark, after = mark)))
                    }
                    continue
                }
                // Loading pages change. One that stays the same is where the app was left last time.
                val app = (steps.getOrNull(first - 1)?.move as? Move.OpenApp)?.takeIf { turn > 2 && last == screen.fingerprint && backs < MOST_BACKS && !no.samePage }
                last = screen.fingerprint
                val out = screen.app != steps[goal].on.app
                if (app != null && canLeave(screen) && (!out || backs > 0)) {
                    pass(if (out) app else Move.Back, screen)?.let { return Arrival.Over(it) }
                    if (backs == 0) log(line(Move.Back, say.leftPage(app.name, screen.title), "", screen).copy(worked = false))
                    backs = if (out) MOST_BACKS else backs + 1
                    turn = 0
                    continue
                }
                delay(PAUSE_MS)
            }
            return Arrival.Nowhere(why)
        }

        /** Going back must not cost the owner a half-written text, and a page that is still loading is worth waiting for. */
        fun canLeave(screen: Screen) = !screen.blind && !screen.dialogOpen && screen.elements.isNotEmpty() && screen.elements.none { loading.containsMatchIn(it.text) } &&
            screen.elements.none { it.role == Role.Input && it.content.isNotBlank() && !Fields.isSearch("${it.text} ${it.viewId}") }

        /** Something to scroll for: a row the owner named, or a step that had to scroll last time too. */
        fun isRow(index: Int): Boolean {
            val s = steps[index].selector ?: return false
            return Blanks.names(s.text).isNotEmpty() || steps.getOrNull(index - 1)?.move is Move.Scroll
        }

        fun fit(screen: Screen, step: RouteStep): Fit {
            if (Detours.fromAnywhere(step.move)) return Fit.Yes(null)
            if (screen.blind || !isPage(screen, step.on)) return Fit.No(say.otherPage(filled(step.on.title), screen.title))
            if (step.move !is Move.Tap && step.move !is Move.Hold && step.move !is Move.Type && step.move !is Move.Drag) return Fit.Yes(null)
            val saved = step.selector ?: return Fit.No(say.readFirst())
            val s = saved.copy(text = filled(saved.text), near = filled(saved.near))
            val name = s.text.ifEmpty { s.near.ifEmpty { Say.role(s.role, task.lang) } }
            fun one(found: List<Element>, whose: String = name): Fit = when (found.size) {
                0 -> Fit.No(say.gone(whose), samePage = true)
                1 -> Fit.Yes(found[0])
                else -> Fit.No(say.several(whose, found.size), samePage = true, several = true)
            }
            if (Blanks.names(saved.near).isNotEmpty()) screen.elements.filter { isCalled(it.text, s.near) }.let { if (it.size > 1) return one(it, s.near) }
            // The reader may choose the first of several equal rows. For a person that would be a guess.
            if (Blanks.names(saved.text).isNotEmpty()) return one(rows(screen, saved))
            if (s.text.isEmpty() && s.viewId.isNotEmpty()) return one(screen.elements.filter { it.role == s.role && it.viewId == s.viewId })
            val same = screen.elements.count { it.number > 0 && it.role == s.role && (it.text == s.text || it.text.substringBefore(" · ") == s.text) }
            // The second field of a form is the same one next week, the second 删除 of a list is not.
            val inOrder = s.role == Role.Input || s.role == Role.Toggle || s.role == Role.Radio || s.role == Role.Slider || s.role == Role.Tab
            if (same < 2 || s.near.isNotEmpty() || inOrder) reader.find(screen, s)?.let { return Fit.Yes(it) }
            return if (same > 1) Fit.No(say.several(name, same), samePage = true, several = true) else Fit.No(say.gone(name), samePage = true)
        }

        fun rows(screen: Screen, saved: Selector): List<Element> {
            val name = filled(saved.text)
            val (kin, others) = screen.elements.filter { it.number > 0 && it.role != Role.Input && isCalled(it.text, name) }.partition { it.role == saved.role }
            // The same name on another kind of element is another thing, unless it is a part of the row, like the photo in it.
            return if (kin.isEmpty()) kin else kin + others.filter { o -> kin.none { o.box.center in it.box || it.box.center in o.box } }
        }

        fun isPage(screen: Screen, mark: PageMark): Boolean {
            if (mark.app != screen.app) return false
            val m = mark.mapTemplates(::filled)
            // A shared route may have lost a title that was not fit to share. The rest still has to match.
            if (!reader.matches(screen, if (m.title.isEmpty()) m.copy(title = reader.mark(screen).title) else m)) return false
            // The chat with 王强 must say 王强 somewhere, however kindly the reader compares titles.
            return Blanks.names(mark.title).all { n ->
                val value = task.blanks.getValue(n)
                places(screen.title, value).isNotEmpty() || screen.elements.any { places(it.text, value).isNotEmpty() }
            }
        }

        fun filled(template: String) = Blanks.fill(template, task.blanks).orEmpty()

        fun needsTwinCheck(step: RouteStep, screen: Screen): Boolean {
            val s = step.selector ?: return false
            return screen.moreBelow && s.role == Role.Item && Blanks.names(s.text).isNotEmpty() && filled(s.text).any { it.isLetter() }
        }

        /** Two people can have one name, and the second may be below the edge of the screen. Looks, then comes back. */
        suspend fun withoutTwin(index: Int, start: Screen, found: Element): Arrival {
            val saved = steps[index].selector!!
            val name = filled(saved.text)
            var screen = start
            var down = 0
            while (screen.moreBelow && down < TWIN_SCREENS) {
                pass(Move.Scroll(), screen)?.let { return Arrival.Over(it) }
                down++
                screen = see()
                val rows = rows(screen, saved)
                if (rows.size > 1 || rows.any { !sameRow(start, found, screen, it) }) return Arrival.Nowhere(say.several(name, 2))
            }
            log(line(Move.Scroll(), say.lookedForTwins(name), say.noTwins(), start).copy(worked = false))
            for (up in 0..down) {
                (fit(screen, steps[index]) as? Fit.Yes)?.let { return Arrival.At(index, screen, it.element) }
                pass(Move.Scroll(Direction.Up), screen)?.let { return Arrival.Over(it) }
                screen = see()
            }
            return when (val fit = fit(screen, steps[index])) {
                is Fit.Yes -> Arrival.At(index, screen, fit.element)
                is Fit.No -> Arrival.Nowhere(fit.why)
            }
        }

        /**
         * The same row seen again after scrolling: same words, no neighbour that says otherwise, and something that proves
         * it, a neighbour or a phone number. A page that ends with 王伟 may be followed by one that begins with another.
         */
        fun sameRow(a: Screen, x: Element, b: Screen, y: Element): Boolean {
            fun next(s: Screen, e: Element, step: Int) = s.elements.filter { it.number > 0 && it.role == e.role }.let { it.getOrNull(it.indexOf(e) + step)?.text }
            val beside = listOf(-1, 1).map { next(a, x, it) to next(b, y, it) }.filter { (p, q) -> p != null && q != null }
            return x.text == y.text && beside.all { (p, q) -> p == q } && (beside.isNotEmpty() || x.text.count { it.isDigit() } >= 4)
        }

        /** Waits for the page a step must lead to. Null when it came. */
        suspend fun awaitEnd(mark: PageMark, next: Int): Walk? {
            for (turn in 0 until patience) {
                val screen = see()
                // An error message over the right page is not the right page.
                if (isPage(screen, mark) && (!screen.dialogOpen || DIALOG in mark.landmarks) && !isDead(screen)) { settleDoubt(screen); return null }
                if (!popUpClosed(screen) { return it }) delay(PAUSE_MS)
            }
            return lost(next, say.endLooksDifferent())
        }

        /** True when there was one and it was dealt with. */
        suspend inline fun popUpClosed(screen: Screen, over: (Walk) -> Unit): Boolean {
            val move = (if (popUps < MOST_POP_UPS) closePopUp(screen) else null) ?: return false
            popUps++
            val before = reader.mark(screen)
            val selector = (move as? Move.Tap)?.let { screen.element(it.element) }?.let { reader.selector(screen, it) }
            pass(move, screen)?.let(over)
            val after = see()
            log(line(move, say.closedPopUp(), say.nowOn(after.title), screen, trace = Trace(before, selector, reader.mark(after))).copy(worked = after.fingerprint != screen.fingerprint))
            return true
        }

        // Moving

        suspend fun perform(at: Arrival.At): Done {
            val step = steps[at.index]
            val e = at.element
            if (step.move is Move.Drag) return slide(at)
            val move = when (val m = step.move) {
                is Move.Tap -> Move.Tap(e!!.number, target = e.text)
                is Move.Hold -> Move.Hold(e!!.number, target = e.text)
                is Move.Type -> Move.Type(e!!.number, filled(m.text), e.text)
                is Move.OpenPage -> m.copy(values = m.values.mapValues { filled(it.value) })
                else -> m
            }
            if (move is Move.Type && !fitsTheClock(at, move.text)) return Done.Over(lost(at.index, say.whichHalf()))
            val name = e?.let { it.text.ifBlank { it.hint }.ifBlank { Say.role(it.role, task.lang) } }.orEmpty()
            val did = say.did(move, name)
            val trace = Trace(reader.mark(at.screen), e?.let { reader.selector(at.screen, it) }, reader.mark(at.screen))
            if (step.move is Move.Tap && (e?.on != null || step.move.target.isNotEmpty())) {
                val wanted = when (step.move.target) { Say.ON -> true; Say.OFF -> false; else -> if (e?.role == Role.Radio) true else null }
                if (wanted == null || e?.on == null) return Done.Over(lost(at.index, say.unknownState(name)))
                if (e.on == wanted) {
                    log(line(move, say.checked(name), say.alreadySo(name, wanted), at.screen, trace = trace))
                    return Done.Yes
                }
            }
            // Written down before the phone is touched, so that a crash can't hide a step that landed.
            val pending = line(move, did, "", at.screen, trace = trace).copy(sure = false)
            onStep(task.copy(log = task.log + pending), say.doing(did))
            return when (val p = gate.pass(move, at.screen, task, task.lang)) {
                is Passage.Moved -> when (p.touch) {
                    Touch.Missed -> Done.Missed(say.missed(did), most = 2)
                    Touch.Refused -> Done.Over(lost(at.index, say.refused(did)))
                    Touch.Sent, Touch.Unsure -> settle(at, move, pending.copy(risk = p.risk), p.touch)
                }
                else -> stoppedBy(p, at, pending)
            }
        }

        /**
         * On a clock with 上午 and 下午 the digits alone are two different times, and the one that is chosen when the page
         * opens depends on the time of day. False when it isn't certain that the right half is chosen.
         */
        fun fitsTheClock(at: Arrival.At, text: String): Boolean {
            val part = pieces((steps[at.index].move as Move.Type).text).filterIsInstance<Piece.Hole>().firstOrNull()?.part ?: return true
            val halves = at.screen.elements.filter { isHalf(it.text) }
            if (halves.isEmpty() || part !in setOf("h", "hh", "h:mm", "hh:mm", "n")) return true
            val hour = text.substringBefore(':').toIntOrNull()?.takeIf { it in 1..12 } ?: return false
            val chosen = steps.filter { it.move is Move.Tap && isHalf(it.selector?.text.orEmpty()) }.map { it.selector!!.text }
                .ifEmpty { if (part == "n") return false else halves.filter { it.on == true || it.selected }.map { it.text } }
            return part == "n" || chosen.singleOrNull()?.let(::isMorning) == (hour < 12)
        }

        /** The gate didn't let it through. */
        suspend fun stoppedBy(p: Passage, at: Arrival.At, pending: LogLine): Done {
            val did = pending.did
            return when (p) {
                is Passage.Moved -> Done.Yes
                is Passage.Declined -> {
                    log(pending.copy(result = say.saidNo(), sure = true, worked = false, risk = p.question.risk))
                    Done.Over(Walk.Ended(task, Ending.NotDone(say.declined(did), partly = didSomething())))
                }
                is Passage.HandedBack -> if (p.finished) {
                    val after = see()
                    log(pending.copy(did = say.ownerDidIt(), result = say.nowOn(after.title), sure = true, risk = Risk.OwnerOnly, trace = pending.trace?.copy(after = reader.mark(after))))
                    Done.Yes
                } else Done.Over(Walk.Ended(task, Ending.NotDone(say.yours(did), partly = didSomething())))
                // Often the page only moved a little since the last look. Once more, but not a third question.
                is Passage.Refused -> Done.Missed(p.why, most = 1, pending.copy(result = p.why, sure = true, worked = false))
                Passage.Interrupted -> {
                    log(pending)
                    Done.Over(Walk.Ended(task, Ending.Stopped(say.stopped())))
                }
            }
        }

        /** Drags, reads the value and corrects. This may be done again: a slider has a place, not a number of times. */
        suspend fun slide(at: Arrival.At): Done {
            val step = steps[at.index]
            val wanted = Sliders.percent(step.move) ?: return Done.Over(lost(at.index, say.readFirst()))
            var screen = at.screen
            var slider = at.element!!
            val name = slider.text
            val before = Sliders.percent(slider.content) ?: return Done.Over(lost(at.index, say.noValue(name)))
            var now = before
            var goal = wanted / 100.0
            var reach = 1.0
            var risk = Risk.Look
            for (turn in 0 until MOST_DRAGS) {
                if (abs(now - wanted) <= CLOSE) break
                val move = Move.Drag(spot(slider, now / 100.0), spot(slider, goal), name)
                val pending = line(move, say.set(name, wanted), "", screen, Trace(reader.mark(screen), step.selector)).copy(sure = false)
                onStep(task.copy(log = task.log + pending), say.doing(pending.did))
                val p = gate.pass(move, screen, task, task.lang)
                if (p !is Passage.Moved) return stoppedBy(p, at, pending)
                risk = p.risk
                screen = see()
                val moved = (fit(screen, step) as? Fit.Yes)?.element
                val value = moved?.let { Sliders.percent(it.content) }
                if (value == null) {
                    val why = if (moved == null) say.gone(name) else say.noValue(name)
                    log(pending.copy(result = why, risk = risk))
                    return Done.Over(lost(at.index, why))
                }
                slider = moved
                val was = now
                now = value
                // The knob doesn't travel the whole width, so a try may land beside the mark. Past it: smaller steps.
                if (turn > 0 && (was < wanted) != (now < wanted)) reach /= 2
                goal = (goal + reach * (wanted - now) / 100.0).coerceIn(0.0, 1.0)
            }
            val there = abs(now - wanted) <= CLOSE
            log(line(Sliders.move(wanted), say.set(name, wanted), say.moved(name, before, now), screen, Trace(reader.mark(at.screen), step.selector, reader.mark(screen)))
                .copy(risk = risk, worked = there || now != before))
            return if (there) Done.Yes else Done.Over(lost(at.index, say.stuckAt(name, now)))
        }

        private fun spot(slider: Element, share: Double): Point {
            val b = slider.box
            return if (b.height > b.width) Point(b.center.x, b.bottom - b.height * share) else Point(b.left + b.width * share, b.center.y)
        }

        /** Looks at what the move did. It is never sent again, whatever the answer. */
        suspend fun settle(at: Arrival.At, move: Move, pending: LogLine, touch: Touch): Done {
            var after = see()
            var change = reader.compare(at.screen, after, move, task.typed, task.lang)
            var looks = 0
            while (change.nothing && move !is Move.Scroll && move !is Move.Wait && looks++ < MOST_LOOKS) {
                delay(PAUSE_MS)
                after = see()
                change = reader.compare(at.screen, after, move, task.typed, task.lang)
            }
            val seen = !change.nothing || (move is Move.Type && after.elements.any { it.content == move.text })
            // For these it is normal that nothing changes: the end of a list, an app that was in front already.
            val quiet = move is Move.Scroll || move is Move.Wait || Detours.fromAnywhere(move)
            val serious = pending.risk >= Risk.ReachOut && touch == Touch.Unsure && change.submitted == null && !change.pageChanged
            val sure = !serious && (seen || (quiet && touch == Touch.Sent))
            val held = (move as? Move.Type)?.let { t ->
                after.elements.firstOrNull { it.role == Role.Input && it.text == at.element?.text && it.viewId == at.element.viewId }?.content?.takeIf { isOther(it, t.text) }
            }
            keepTyped(at, move, held, change, pending.step)
            log(pending.copy(
                app = if (Detours.fromAnywhere(move)) after.app else pending.app,
                result = held?.let(say::holds) ?: change.line.ifBlank { if (seen) say.nowOn(after.title) else say.noChange() },
                sure = sure && touch == Touch.Sent, worked = seen,
                trace = pending.trace?.copy(after = reader.mark(after)),
            ))
            if (!sure || touch == Touch.Unsure) {
                // A field may have had the cursor already, and a tab may have been open. Anything else should have shown.
                val quietTap = move !is Move.Tap && move !is Move.Hold || at.element?.role == Role.Input || at.element?.selected == true
                doubt = Doubt(at.index, task.log.lastIndex, pending.did, at.screen.takeIf { change.nothing && !quietTap })
            }
            // The keyboard put something else there. Nobody should send that.
            if (held != null) return Done.Over(lost(at.index, say.holds(held)))
            if (serious || (!sure && pending.risk > Risk.Look)) return Done.Over(lost(at.index, say.unsure(pending.did)))
            if (change.pageChanged) task = task.copy(pages = task.pages + after.title)
            return Done.Yes
        }

        /** What was typed and what became of it, so that the model knows it when it takes over. */
        fun keepTyped(at: Arrival.At, move: Move, held: String?, change: Change, step: Int) {
            val field = at.element?.let { it.text.ifBlank { it.hint } }.orEmpty()
            val sent = change.submitted
            task = when {
                move is Move.Type && !Fields.isSearch("$field ${at.element!!.viewId}") -> task.copy(typed = task.typed + (field to (held ?: move.text)))
                sent != null -> task.copy(submitted = task.submitted + Submitted(step, at.screen.app, sent), typed = task.typed - sent.keys)
                // A name that found its person is done with. A message that is out of sight is not.
                change.pageChanged -> task.copy(typed = task.typed.filterKeys { !Fields.isRecipient(it) })
                else -> task
            }
        }

        /** For looking around. Null when the walk can go on. */
        suspend fun pass(move: Move, screen: Screen): Walk? = when (gate.pass(move, screen, task, task.lang)) {
            is Passage.Moved, is Passage.HandedBack, is Passage.Refused -> null
            is Passage.Declined -> Walk.Ended(task, Ending.NotDone(say.declined(say.did(move)), partly = didSomething()))
            Passage.Interrupted -> Walk.Ended(task, Ending.Stopped(say.stopped()))
        }

        fun line(move: Move, did: String, result: String, screen: Screen, trace: Trace? = null) =
            LogLine(task.log.size + 1, move, did, result, screen.app, trace = trace)

        fun log(line: LogLine) {
            task = task.copy(log = task.log + line)
            onStep(task, say.doing(line.did))
        }

        fun didSomething() = task.log.any { it.worked && it.risk > Risk.Look }
    }

    companion object {
        private const val QUIET_MS = 300L
        private const val REST_LIMIT_MS = 2_500L
        private const val PAUSE_MS = 400L
        private const val MOST_POP_UPS = 3
        private const val MOST_SCROLLS = 8
        private const val MOST_BACKS = 5
        private const val MOST_LOOKS = 3
        private const val MOST_DRAGS = 8
        /** Two percent beside the mark is as good as a finger gets. */
        private const val CLOSE = 2
        private const val TWIN_SCREENS = 3
        /** How the reader marks a page that has a dialog open. */
        private const val DIALOG = "dialog"

        /** Phones regroup numbers and trim spaces. Anything beyond that is another text. */
        private fun isOther(content: String, typed: String): Boolean {
            fun core(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()
            return content.isNotBlank() && core(content) != core(typed)
        }

        private val loading = Regex("加载中|载入中|正在加载|正在载入|请稍[候等]|\\b(?:loading|please wait)\\b", RegexOption.IGNORE_CASE)
        private val mornings = setOf("上午", "am", "a.m.")
        private val afternoons = setOf("下午", "pm", "p.m.")
        private fun isMorning(text: String) = text.trim().lowercase() in mornings
        private fun isHalf(text: String) = isMorning(text) || text.trim().lowercase() in afternoons

        /** "李娜" is the row "李娜，138…" but not "李娜娜", and Anna is not "Anna's mom" or "Anna-Lena". A number has to be the whole text. */
        internal fun isCalled(text: String, name: String): Boolean {
            val t = text.trim()
            if (name.isBlank() || !t.startsWith(name, ignoreCase = true)) return false
            if (t.length == name.length) return true
            val goesOn = t[name.length] in "'’-" && t.getOrNull(name.length + 1)?.let { it.isLetter() && it.code < 0x2E80 } == true
            return name.any { it.isLetter() } && !t[name.length].isLetterOrDigit() && !goesOn
        }
    }
}
