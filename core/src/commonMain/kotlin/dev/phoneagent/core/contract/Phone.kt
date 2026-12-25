package dev.phoneagent.core.contract

import kotlinx.serialization.Serializable

@Serializable
enum class Platform { Android, IPhone }

/** Fractions of the whole display: 0.0 is left or top, 1.0 is right or bottom. */
@Serializable
data class Point(val x: Double, val y: Double)

@Serializable
data class Box(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val width: Double get() = right - left
    val height: Double get() = bottom - top
    val center: Point get() = Point((left + right) / 2, (top + bottom) / 2)
    operator fun contains(p: Point): Boolean = p.x in left..right && p.y in top..bottom
}

enum class NodeKind { Button, Item, Toggle, Radio, Input, Tab, Slider, Image, Title, Text, List, Web, Other }

/** One node exactly as the system reported it. Nothing is cleaned up here; [ScreenReader] does that. */
data class RawNode(
    /** The driver finds the node again by this number. Valid for one look only. */
    val ref: Int,
    val parent: Int = -1,
    val window: Int = 0,
    val kind: NodeKind = NodeKind.Other,
    val text: String = "",
    val description: String = "",
    /** The grey text of an empty input. Never typed text. */
    val hint: String = "",
    val state: String = "",
    val viewId: String = "",
    val box: Box,
    val tappable: Boolean = false,
    val holdable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checked: Boolean? = null,
    val selected: Boolean = false,
    val focused: Boolean = false,
    val enabled: Boolean = true,
    /** A password field. Its text must be left empty. */
    val secret: Boolean = false,
    val visible: Boolean = true,
)

enum class WindowKind { App, Dialog, Keyboard, System, Ours }

data class RawWindow(val id: Int, val kind: WindowKind, val app: String, val title: String = "")

/** A JPEG. Width and height are those of the encoded picture, not of the display. */
class Picture(val jpeg: ByteArray, val width: Int, val height: Int)

/** Nodes and picture of the same moment. */
class RawScreen(
    /** Grows with every look. */
    val look: Long,
    val takenAtMs: Long,
    /** Package name or bundle id of the app in front. */
    val app: String,
    val appName: String,
    /** Activity, page or window title. May be empty. */
    val page: String = "",
    val windows: List<RawWindow> = emptyList(),
    val nodes: List<RawNode> = emptyList(),
    val picture: Picture? = null,
    val locked: Boolean = false,
)

@Serializable
data class AppInfo(val id: String, val name: String, val otherNames: List<String> = emptyList())

/** A page the phone can open directly, without walking there. [name] is what the model sees, such as 设置/蓝牙. */
@Serializable
data class PageInfo(val name: String, val values: List<String> = emptyList(), val risk: Risk = Risk.Look)

enum class Touch {
    /** The phone accepted it. Whether it had an effect is for the next look to say. */
    Sent,
    /** The target was gone or had moved. Nothing was touched. */
    Missed,
    /** It may or may not have landed. Never repeat it blindly. */
    Unsure,
    /** The phone or the driver refused it. Nothing was touched. */
    Refused,
}

/**
 * The only thing the shared core knows about a phone. Android implements it over an
 * AccessibilityService, the iPhone app implements it in Swift, tests use a fake.
 */
interface PhoneDriver {
    val platform: Platform

    suspend fun look(withPicture: Boolean): RawScreen

    /** Carries out one approved move. An ordinary miss is a return value, never an exception. */
    suspend fun act(approved: Approved): Touch

    /** Waits until nothing has changed for [quietMs], at most [limitMs]. True when it came to rest. */
    suspend fun awaitRest(quietMs: Long, limitMs: Long): Boolean

    /** From any thread and at once: lifts the finger and drops everything queued. */
    fun stop()

    fun apps(): List<AppInfo>

    fun pages(): List<PageInfo>

    /** One listener at a time; null removes it. */
    fun listen(listener: PhoneListener?)
}

interface PhoneListener {
    fun ownerTouched()

    fun phoneLocked()

    /** The permission is gone, the service died or the connection broke. [reason] is for the owner. */
    fun controlLost(reason: String)
}
