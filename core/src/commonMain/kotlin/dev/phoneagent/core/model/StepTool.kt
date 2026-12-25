package dev.phoneagent.core.model

import dev.phoneagent.core.contract.Coordinates
import dev.phoneagent.core.contract.Direction
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.MoveKind
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.StepAnswer
import dev.phoneagent.core.contract.StepInput
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One tool for every vendor. Its text never changes, so it is cached together with the rules. */
internal val STEP = Tool(
    "step", "Your answer for this screen: what you see, what you want to remember, and your next moves.",
    parseObject(
        """
        {"type":"object","required":["saw","note","proven","moves"],"properties":{
          "saw":{"type":"string","description":"One short sentence: what the last move did and what is on the screen now."},
          "goals":{"type":"array","items":{"type":"string"},"description":"Only in your first answer: one to four states that must be true at the end."},
          "note":{"type":"string","description":"A fact needed on a later screen, or empty."},
          "proven":{"type":"array","items":{"type":"integer"},"description":"Numbers of the goals that this screen proves."},
          "moves":{"type":"array","description":"One to four moves.","items":{"type":"object","required":["do"],"properties":{
            "do":{"type":"string","enum":["tap","press_and_hold","type_text","scroll","drag","open_app","open_page","back","home","enter","wait","read_list","ask","hand_over","done","give_up"]},
            "id":{"type":"integer","description":"Element number. Leave it out if the thing is not in the list."},
            "x":{"type":"integer"},"y":{"type":"integer"},"to_x":{"type":"integer"},"to_y":{"type":"integer"},
            "target":{"type":"string","description":"What you are touching, as a person would say it."},
            "commits":{"type":"boolean","description":"For tap and press_and_hold: true when this very touch sends, posts, calls, orders, pays, deletes, cancels, shares or gives something to somebody else, or can't be undone. False for opening, choosing, switching a setting, and saving on this phone."},
            "text":{"type":"string","description":"For type_text, ask, hand_over, done and give_up."},
            "choices":{"type":"array","items":{"type":"string"},"description":"For ask: the possible answers."},
            "direction":{"type":"string","enum":["down","up","left","right"]},
            "name":{"type":"string","description":"For open_app and open_page: the name from the list."},
            "values":{"type":"array","items":{"type":"string"},"description":"For open_page: what to fill in, each as name=content."}
          }}}
        }}
        """,
    )!!,
)

/** The model answered, but nothing can be done with it. [why] is told to the model in a second try, then to the owner. */
internal class Unusable(val why: String, val outOfRoom: Boolean = false) : Exception(why)

/** Turns a model's answer into moves. Whatever does not fit the screen is refused here, before anything touches the phone. */
internal class StepReader(
    private val input: StepInput,
    private val strong: Boolean,
    private val picture: SentPicture? = null,
    private val coordinates: Coordinates = Coordinates.Thousandths,
) {
    private val lang: Lang = input.task.lang

    fun read(reply: Reply): StepAnswer {
        endedWell(reply, lang)
        val answer = if (strong) {
            val call = reply.calls.firstOrNull { it.name == STEP.name }
            // Some models write the call as text. Broken JSON is not repaired: half a text must never be typed.
            (if (call != null) objectIn(call.arguments) else objectIn(reply.text)?.unwrapped())?.takeIf { "moves" in it }
                ?: bad(if (call != null) "step 的内容不是完整的 JSON，或者没有 moves。" else "没有调用 step。", if (call != null) "The arguments of step were not complete JSON, or had no moves." else "step was not called.")
        } else {
            objectIn(reply.text)?.takeIf { "action" in it } ?: bad("回答不是要求的 JSON，或者前后还有别的话。", "The answer was not the JSON that was asked for, or there were other words around it.")
        }
        val goals = if (input.task.goals.isNotEmpty()) emptyList() else
            answer.list("goals").mapNotNull { it.string()?.let(Briefing::oneLine)?.ifBlank { null } }.take(4)
        val known = input.task.goals.map { it.number }.ifEmpty { goals.indices.map { it + 1 } }
        return StepAnswer(
            saw = answer.text("saw").orEmpty(),
            goals = goals,
            note = answer.text("note").orEmpty(),
            proven = answer.list("proven").mapNotNull { it.string()?.toIntOrNull() }.filter { it in known }.distinct(),
            moves = moves(answer),
        )
    }

    private fun moves(answer: JsonObject): List<Move> {
        val wanted = if (!strong) listOf(answer) else when (val moves = answer["moves"]) {
            is JsonArray -> moves
            is JsonObject -> listOf(moves)
            else -> (moves.string()?.let(::parse) as? JsonArray).orEmpty()
        }
        val moves = mutableListOf<Move>()
        for (one in wanted.take(4)) {
            val move = try {
                move(one as? JsonObject ?: bad("有一个动作不是对象。", "One of the moves is not an object."))
            } catch (e: Unusable) {
                // The moves before it are still good, and the next look shows where they led.
                if (moves.isEmpty()) throw e
                break
            }
            // Done is a statement about a screen that the model has seen, not about one it expects.
            if (moves.isNotEmpty() && (move is Move.Done || move is Move.GiveUp)) break
            moves += move
            if (move !is Move.Tap && move !is Move.Hold && move !is Move.Type && move !is Move.Drag) break
        }
        if (moves.isEmpty()) bad("没有给出动作。", "There was no move.")
        return moves
    }

    private fun move(o: JsonObject): Move {
        val name = o.text(if (strong) "do" else "action").orEmpty()
        val kind = SmallStep.NAMES[name] ?: MoveKind.entries.firstOrNull { it.wire == name }
            ?: bad("没有「$name」这个动作。", "There is no move called \"$name\".")
        if (kind !in input.allowed) bad("现在不能用 $name。", "$name can't be used now.")
        val id = number(o)
        val target = o.text("target").orEmpty()
        val text = o.text("text")
        val commits = o.text("commits") == "true"
        fun needed() = text?.ifBlank { null } ?: bad("$name 缺少 text。", "$name needs text.")
        return when (kind) {
            MoveKind.Tap -> if (id != 0) Move.Tap(element(id), target = target, commits = commits) else Move.Tap(at = point(o, "x", "y"), target = target, commits = commits)
            MoveKind.Hold -> if (id != 0) Move.Hold(element(id), target = target, commits = commits) else Move.Hold(at = point(o, "x", "y"), target = target, commits = commits)
            MoveKind.Type -> Move.Type(field(id), text ?: bad("$name 缺少 text。", "$name needs text."), target)
            MoveKind.Scroll -> Move.Scroll(direction(name, o), if (id != 0) element(id) else 0)
            MoveKind.Drag -> Move.Drag(
                if (id != 0 && "x" !in o) input.screen.element(element(id))!!.box.center else point(o, "x", "y"), point(o, "to_x", "to_y"), target,
            )
            MoveKind.OpenApp -> open(o.text(if (strong) "name" else "app").orEmpty(), o)
            MoveKind.OpenPage -> page(o.text(if (strong) "name" else "app").orEmpty(), o)
            MoveKind.Back -> Move.Back
            MoveKind.Home -> Move.Home
            MoveKind.Enter -> Move.Enter
            MoveKind.Wait -> Move.Wait()
            MoveKind.ReadList -> Move.ReadList
            MoveKind.Ask -> Move.Ask(needed(), o.list("choices").mapNotNull { it.string()?.ifBlank { null } })
            MoveKind.HandOver -> Move.HandOver(needed())
            MoveKind.Done -> Move.Done(needed())
            MoveKind.GiveUp -> Move.GiveUp(needed())
        }
    }

    /** 0 when there is none. Something unreadable is not the same: the text would go into whatever field has the cursor. */
    private fun number(o: JsonObject): Int {
        val given = o["id"]
        if (given == null || given is JsonNull || given.string()?.isBlank() == true) return 0
        val short = given.toString().take(40)
        return o.int("id") ?: bad("id 要写一个编号，不能是 $short。", "id must be one number, not $short.")
    }

    private fun element(id: Int): Int {
        if (input.screen.element(id) == null) bad("这一屏没有 $id 号元素。", "There is no element $id on this screen.")
        if (!strong && id in input.dead) bad("$id 号试过了，没有反应。", "Element $id was tried and did nothing.")
        return id
    }

    /** Without a number the text goes where the cursor is. A small model only gets that when the cursor is on the list. */
    private fun field(id: Int): Int {
        if (id == 0) return input.screen.elements.firstOrNull { it.focused && it.canType }?.number
            ?: if (strong) 0 else bad("type 要写输入框的编号。", "type needs the number of the field.")
        val field = input.screen.element(element(id))!!
        if (!field.canType && field.role != Role.Input) bad("$id 号不是输入框。", "Element $id is not an input field.")
        return id
    }

    private fun direction(name: String, o: JsonObject): Direction = when (o.text("direction")?.lowercase() ?: name) {
        "down", "scroll_down", MoveKind.Scroll.wire -> Direction.Down
        "up", "scroll_up" -> Direction.Up
        "left" -> Direction.Left
        "right" -> Direction.Right
        else -> bad("direction 只能是 down、up、left、right。", "direction can only be down, up, left or right.")
    }

    private fun point(o: JsonObject, xName: String, yName: String): Point {
        val x = o.number(xName)
        val y = o.number(yName)
        if (x == null || y == null) bad("要写元素的编号 id，或者 $xName 和 $yName。", "Give the element's id, or $xName and $yName.")
        if (picture == null) bad("这一步没有截图，只能用编号。", "There is no picture this time, only numbers can be used.")
        val pixels = coordinates == Coordinates.Pixels
        val width = if (pixels) picture.width.toDouble() else 1000.0
        val height = if (pixels) picture.height.toDouble() else 1000.0
        // Fractions such as 0.45 mean that the model counts differently. Read as they are, they would hit the corner.
        val fractions = x in 0.0..1.0 && y in 0.0..1.0 && (x % 1.0 != 0.0 || y % 1.0 != 0.0)
        if (x !in 0.0..width || y !in 0.0..height || fractions) {
            bad("($x, $y) 不在图上。x 是 0 到 ${width.toInt()}，y 是 0 到 ${height.toInt()}。", "($x, $y) is not on the picture. x goes from 0 to ${width.toInt()}, y from 0 to ${height.toInt()}.")
        }
        return Point((x / width).coerceAtMost(0.999), (y / height).coerceAtMost(0.999))
    }

    private fun open(name: String, o: JsonObject): Move {
        // Compared as the model read them: some names begin with an invisible mark, and long ones are cut.
        val wanted = Briefing.appName(name)
        if (wanted.isEmpty()) bad("没有写应用的名字。", "The name of the app is missing.")
        val app = input.apps.firstOrNull { app -> (app.otherNames + app.name + app.id).any { Briefing.appName(it).equals(wanted, ignoreCase = true) } }
        if (app != null) return Move.OpenApp(app.name)
        // Pages stand in the same list for a small model, and big ones mix the two up as well.
        if (input.pages.any { it.name == name } && MoveKind.OpenPage in input.allowed) return page(name, o)
        if (!strong && input.apps.isNotEmpty()) bad("手机上没有「$name」。", "There is no \"$name\" on this phone.")
        return Move.OpenApp(name)
    }

    private fun page(name: String, o: JsonObject): Move {
        val page = input.pages.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: bad("没有可以直接打开的页面「$name」。", "There is no page \"$name\" that can be opened directly.")
        val pairs = o.obj("values")?.map { (key, value) -> key to value.string().orEmpty() }
            ?: (if (strong) o.list("values").mapNotNull { it.string() } else o.text("text").orEmpty().split(';', '；'))
                .filter { it.isNotBlank() }.map { it.substringBefore('=').trim() to it.substringAfter('=', "").trim() }
        for ((key, _) in pairs) if (key !in page.values) {
            val list = page.values.joinToString(lang.say("、", ", "))
            bad("「$name」没有「$key」可以填，只有：$list。", "\"$name\" has no \"$key\" to fill in, only: $list.")
        }
        return Move.OpenPage(page.name, pairs.toMap())
    }

    private fun bad(zh: String, en: String): Nothing = throw Unusable(lang.say(zh, en))
}

internal fun endedWell(reply: Reply, lang: Lang) {
    if (reply.end == End.OutOfRoom) throw Unusable(lang.say("回答太长，没有写完。", "The answer was too long and was cut off."), outOfRoom = true)
    if (reply.end == End.Broken) throw Unusable(lang.say("回答中途出错了。", "The answer broke off with an error."))
}

private val WRAPPING = Regex("```[A-Za-z]*|</?[A-Za-z_|]+>")

private fun String.isWrapping() = replace(WRAPPING, "").isBlank()

/**
 * The JSON object that is the answer in a text. Code fences, tags and the model's thinking around it don't matter,
 * other words do: a page can show an order in our own format, and a model that quotes it only to say that it won't
 * obey must not set it off. With [loose], for answers that move nothing, words on other lines are allowed.
 */
internal fun objectIn(text: String, loose: Boolean = false): JsonObject? {
    parseObject(text)?.let { return it }
    // Some servers send only the closing mark. A thought without an end means that the answer never came.
    val said = text.substringAfterLast("</think>").substringBefore("<think>")
    val found = mutableSetOf<JsonObject>()
    var next = 0
    while (true) {
        val start = said.indexOf('{', next)
        if (start < 0) break
        val end = closing(said, start)
        // An object that never closes was cut off. What is inside it would be only a part of the answer.
        if (end < 0) return null
        val before = said.substring(if (loose) said.lastIndexOf('\n', start) + 1 else next, start)
        val after = said.substring(end + 1).substringBefore('\n')
        if (before.isWrapping() && after.isWrapping()) parseObject(said.substring(start, end + 1))?.let(found::add)
        else if (!loose) return null
        next = end + 1
    }
    return if (loose || said.substring(next).isWrapping()) found.singleOrNull() else null
}

private fun closing(text: String, start: Int): Int {
    var depth = 0
    var quoted = false
    var i = start
    while (i < text.length) {
        when (text[i]) {
            '\\' -> if (quoted) i++
            '"' -> quoted = !quoted
            '{' -> if (!quoted) depth++
            '}' -> if (!quoted && --depth == 0) return i
        }
        i++
    }
    return -1
}

/** {"name":"step","arguments":{…}} as text, with the arguments as an object or as a string. */
private fun JsonObject.unwrapped(): JsonObject? {
    if (text("name") != STEP.name) return this
    val inner = this["arguments"] ?: this["parameters"] ?: return this
    return inner as? JsonObject ?: inner.string()?.let(::parseObject)
}

private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.contentOrNull
