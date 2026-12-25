package dev.phoneagent.core.contract

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class Direction { Down, Up, Left, Right }

/**
 * Everything the agent can do, as a closed list. Model answers and shared shortcuts are parsed into this
 * and nothing else, so neither can smuggle in a command, a URL to run or an arbitrary intent.
 */
@Serializable
sealed interface Move {
    /** What it touches, as a person would say it. Empty for moves that touch nothing. */
    val target: String get() = ""

    /**
     * [element] is a number from [Screen.elements]; 0 means "use [at]". [commits] is the model's own warning that this
     * touch sends, orders, deletes or can't be taken back. It can only raise the class of the move, never lower it.
     */
    @Serializable @SerialName("tap")
    data class Tap(val element: Int = 0, val at: Point? = null, override val target: String = "", val commits: Boolean = false) : Move

    @Serializable @SerialName("press_and_hold")
    data class Hold(val element: Int = 0, val at: Point? = null, override val target: String = "", val commits: Boolean = false) : Move

    /** Replaces the whole content of the field. */
    @Serializable @SerialName("type_text")
    data class Type(val element: Int = 0, val text: String, override val target: String = "") : Move

    @Serializable @SerialName("scroll")
    data class Scroll(val direction: Direction = Direction.Down, val element: Int = 0) : Move

    @Serializable @SerialName("drag")
    data class Drag(val from: Point, val to: Point, override val target: String = "") : Move

    @Serializable @SerialName("open_app")
    data class OpenApp(val name: String) : Move

    @Serializable @SerialName("open_page")
    data class OpenPage(val name: String, val values: Map<String, String> = emptyMap()) : Move

    @Serializable @SerialName("back") data object Back : Move

    @Serializable @SerialName("home") data object Home : Move

    /** The keyboard's search, send or return key. */
    @Serializable @SerialName("enter") data object Enter : Move

    @Serializable @SerialName("wait") data class Wait(val ms: Long = 1000) : Move

    /** Code scrolls the list to its end and returns every row as text. */
    @Serializable @SerialName("read_list") data object ReadList : Move

    @Serializable @SerialName("ask")
    data class Ask(val question: String, val choices: List<String> = emptyList()) : Move

    @Serializable @SerialName("hand_over") data class HandOver(val reason: String) : Move

    @Serializable @SerialName("done") data class Done(val answer: String) : Move

    @Serializable @SerialName("give_up") data class GiveUp(val reason: String) : Move
}

enum class MoveKind(val wire: String) {
    Tap("tap"), Hold("press_and_hold"), Type("type_text"), Scroll("scroll"), Drag("drag"),
    OpenApp("open_app"), OpenPage("open_page"), Back("back"), Home("home"), Enter("enter"),
    Wait("wait"), ReadList("read_list"), Ask("ask"), HandOver("hand_over"), Done("done"), GiveUp("give_up"),
}

val Move.kind: MoveKind
    get() = when (this) {
        is Move.Tap -> MoveKind.Tap
        is Move.Hold -> MoveKind.Hold
        is Move.Type -> MoveKind.Type
        is Move.Scroll -> MoveKind.Scroll
        is Move.Drag -> MoveKind.Drag
        is Move.OpenApp -> MoveKind.OpenApp
        is Move.OpenPage -> MoveKind.OpenPage
        Move.Back -> MoveKind.Back
        Move.Home -> MoveKind.Home
        Move.Enter -> MoveKind.Enter
        is Move.Wait -> MoveKind.Wait
        Move.ReadList -> MoveKind.ReadList
        is Move.Ask -> MoveKind.Ask
        is Move.HandOver -> MoveKind.HandOver
        is Move.Done -> MoveKind.Done
        is Move.GiveUp -> MoveKind.GiveUp
    }
