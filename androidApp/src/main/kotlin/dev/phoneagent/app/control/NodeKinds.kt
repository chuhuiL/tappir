package dev.phoneagent.app.control

import android.text.InputType
import dev.phoneagent.core.contract.NodeKind

/** What a node is, from the class name the app reports. Apps that draw everything themselves only say "View". */
internal fun nodeKind(
    className: String,
    roleName: String = "",
    editable: Boolean = false,
    checkable: Boolean = false,
    tappable: Boolean = false,
    heading: Boolean = false,
    isList: Boolean = false,
    inList: Boolean = false,
    hasWords: Boolean = false,
): NodeKind {
    val name = className.substringAfterLast('.').substringAfterLast('$')
    fun ends(vararg s: String) = s.any { name.endsWith(it) }
    return when {
        editable -> NodeKind.Input
        name == "WebView" -> NodeKind.Web
        ends("RadioButton") -> NodeKind.Radio
        checkable || ends("Switch", "SwitchCompat", "CheckBox", "ToggleButton") -> NodeKind.Toggle
        ends("SeekBar", "Slider", "RatingBar") -> NodeKind.Slider
        name == "Tab" || ends("TabView") || roleName.lowercase() in TAB_NAMES -> NodeKind.Tab
        isList || ends("RecyclerView", "ListView", "GridView") -> NodeKind.List
        ends("Button") -> NodeKind.Button
        ends("ImageView", "Image") -> NodeKind.Image
        heading -> NodeKind.Title
        tappable && inList -> NodeKind.Item
        tappable && name == "TextView" -> NodeKind.Button
        tappable -> NodeKind.Item
        hasWords -> NodeKind.Text
        else -> NodeKind.Other
    }
}

private val TAB_NAMES = setOf("tab", "标签", "标签页", "选项卡")

/**
 * A field whose content is nobody's business. When the owner lets an app show a password, the system stops calling it
 * one, so a "visible password" field counts too if anything about it says password.
 */
internal fun isSecret(password: Boolean, inputType: Int, vararg about: String): Boolean {
    if (password) return true
    val kind = inputType and InputType.TYPE_MASK_CLASS
    val variation = inputType and InputType.TYPE_MASK_VARIATION
    return when (kind) {
        InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        InputType.TYPE_CLASS_TEXT -> when (variation) {
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD -> true
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD -> about.any { SECRET_WORDS.containsMatchIn(it) }
            else -> false
        }
        else -> false
    }
}

private val SECRET_WORDS = Regex("""passw|pwd|passcode|\bpin\b|密码|口令""", RegexOption.IGNORE_CASE)
