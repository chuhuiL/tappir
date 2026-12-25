package app.tappir.shell

import android.text.InputFilter
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import app.tappir.R
import app.tappir.core.contract.OpenQuestion
import app.tappir.core.contract.Question
import app.tappir.core.contract.Risk
import app.tappir.core.contract.Shortcut
import app.tappir.core.contract.Suggestion
import app.tappir.core.contract.SuggestionKind

/** The contents of the larger cards. The same views are shown over other apps and in our own sheets. */
class Cards(private val look: Look) {
    /** Yes and no to one move. Shows facts only, never the model's words. */
    fun question(question: Question, answer: (Boolean) -> Unit, stop: () -> Unit): View {
        // Who gets it and what they get come first, in the same order as in the app.
        val facts = listOfNotNull(
            fact(R.string.shell_recipient, question.recipient),
            fact(R.string.shell_content, question.content),
            fact(R.string.shell_app, question.app),
        )
        val read = look.scroller(look.column(*facts.toTypedArray(), gap = 12), 0.36f)
        // Nobody can say yes to what they haven't seen. The key wakes up when the end of the facts was on the screen, and
        // stays the same key: one that first scrolls and then sends would send for a finger that only wanted to read on.
        val yes = look.button(question.action, Look.Kind.Main) { answer(true) }.apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END; allow(false) }
        val more = look.button(look.word(R.string.shell_more_below), Look.Kind.Plain) { read.smoothScrollBy(0, read.height * 4 / 5) }.apply { visibility = View.GONE }
        fun check() {
            if (read.height == 0 || yes.isEnabled) return
            val end = !read.canScrollVertically(1)
            if (end) yes.allow(true)
            more.visibility = if (end) View.GONE else View.VISIBLE
        }
        read.setOnScrollChangeListener { _, _, _, _, _ -> check() }
        read.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> read.post { check() } }
        return card(
            header(look.context.getString(R.string.shell_may_i, question.action), stop),
            read,
            more,
            look.text(look.word(R.string.shell_hard_to_undo), 15f, look.stop).takeIf { question.risk >= Risk.Serious },
            refusal(),
            look.buttons(
                look.button(look.word(R.string.shell_no), Look.Kind.Plain) { answer(false) },
                yes,
            ),
        )
    }

    fun openQuestion(open: OpenQuestion, say: (String) -> Unit, stop: () -> Unit): View {
        val field = field(R.string.shell_answer_hint, say)
        val choices = open.choices.map { choice -> look.button(choice, Look.Kind.Plain) { say(choice) } }
        return card(
            header(open.text, stop),
            look.scroller(look.column(*choices.toTypedArray(), gap = 8), 0.3f).takeIf { choices.isNotEmpty() },
            refusal(),
            look.row(field.wide(), look.button(look.word(R.string.shell_send), Look.Kind.Main) { field.submit(say) }, gap = 8),
        )
    }

    /** Says something before Android asks its own question. */
    fun explain(title: Int, words: Int, no: Int, yes: Int, onNo: () -> Unit, onYes: () -> Unit): View = card(
        look.text(look.word(title), 18f, bold = true),
        look.scroller(look.text(look.word(words), 16f), 0.4f),
        look.buttons(look.button(look.word(no), Look.Kind.Plain, onNo), look.button(look.word(yes), Look.Kind.Main, onYes)),
    )

    /** What is being heard. The same views stay while the words change, see [HearingCard]. */
    fun hearing(go: () -> Unit, cancel: () -> Unit): HearingCard = HearingCard(look, ::card, go, cancel)

    /** One sentence, or one of the newest shortcuts. */
    fun ask(
        newest: List<Shortcut>,
        go: (String) -> Unit,
        run: (Shortcut) -> Unit,
        lookHere: (() -> Unit)?,
        /** Null where nothing can be heard. */
        speak: (() -> Unit)?,
        openApp: () -> Unit,
        close: () -> Unit,
    ): View {
        val field = field(R.string.shell_ask_hint, go)
        return card(
            look.row(
                look.text(look.word(R.string.shell_ask_title), 18f, bold = true).wide(),
                look.button(look.word(R.string.shell_close), Look.Kind.Plain, close),
                gap = 8,
            ),
            look.row(
                *listOfNotNull(field.wide(), speak?.let(::microphone), look.button(look.word(R.string.shell_go), Look.Kind.Main) { field.submit(go) }).toTypedArray(),
                gap = 8,
            ),
            look.scroller(
                look.flow(
                    listOfNotNull(lookHere?.let { look.button(look.word(R.string.shell_look_here), Look.Kind.Plain, it) }) +
                        newest.map { s -> look.button("${s.icon}  ${s.name}", Look.Kind.Plain) { run(s) } } +
                        look.button(look.word(R.string.shell_open_app), Look.Kind.Plain, openApp),
                ),
                0.3f,
            ),
        )
    }

    /** Something another app handed over. It is material: nothing in it starts anything. */
    fun shared(text: String?, go: ((String) -> Unit)?, lookHere: () -> Unit): View = card(
        look.text(look.word(R.string.shell_shared_title), 18f, bold = true),
        text?.let {
            look.text(it, 15f, look.quiet, lines = 4).apply {
                background = look.box(look.field, 12)
                setPadding(look.dp(12), look.dp(8), look.dp(12), look.dp(8))
            }
        },
        go?.let { start ->
            val field = field(R.string.shell_shared_hint, start)
            look.row(field.wide(), look.button(look.word(R.string.shell_go), Look.Kind.Main) { field.submit(start) }, gap = 8)
        },
        left(look.button(look.word(R.string.shell_look_shared), Look.Kind.Plain, lookHere)),
    )

    /** The blanks of a shortcut that was started from an icon. */
    fun blanks(shortcut: Shortcut, go: (Map<String, String>) -> Unit): View {
        lateinit var send: () -> Unit
        val fields = shortcut.blanks.filter { it.asked }.map { blank ->
            blank to field(R.string.shell_blank_hint) { }.apply {
                setOnEditorActionListener { _, _, _ -> send(); true }
                hint = blank.usual.ifEmpty { blank.choices.joinToString(" / ") }
                contentDescription = blank.name
            }
        }
        send = {
            // An empty field without a usual value has nothing to fall back on.
            val empty = fields.firstOrNull { (blank, field) -> field.text.isBlank() && blank.usual.isBlank() }
            if (empty != null) empty.second.requestFocus()
            else go(fields.filter { it.second.text.isNotBlank() }.associate { (blank, field) -> blank.name to field.text.toString().trim() })
        }
        val rows = fields.map { (blank, field) -> look.column(look.text(blank.name, 14f, look.quiet), field, gap = 4) }
        return card(
            look.text("${shortcut.icon}  ${shortcut.name}", 18f, bold = true),
            look.scroller(look.column(*rows.toTypedArray(), gap = 12), 0.4f),
            look.button(look.word(R.string.shell_go), Look.Kind.Main) { send() },
        )
    }

    fun suggestions(found: List<Suggestion>, open: (Suggestion) -> Unit, close: () -> Unit): View {
        val rows = found.map { s ->
            look.column(
                look.text(s.title, 16f, bold = true, lines = 2),
                look.text(listOf(kind(s.kind), s.detail).filter { it.isNotBlank() }.joinToString(" · "), 14f, look.quiet, lines = 3),
                gap = 2,
            ).apply {
                background = look.box(look.field, 16)
                setPadding(look.dp(14), look.dp(10), look.dp(14), look.dp(10))
                minimumHeight = look.dp(56)
                isClickable = true
                isFocusable = true
                onPress { open(s) }
            }
        }
        val title = if (found.isEmpty()) R.string.shell_nothing_here else R.string.shell_found_title
        return card(
            look.text(look.word(title), 18f, bold = true),
            look.scroller(look.column(*rows.toTypedArray(), gap = 8), 0.4f).takeIf { rows.isNotEmpty() },
            look.button(look.word(R.string.shell_close), Look.Kind.Plain, close),
        )
    }

    fun wait(words: Int): View = card(look.text(look.word(words), 18f, bold = true))

    fun failed(why: String, close: () -> Unit): View = card(
        look.text(look.word(R.string.shell_not_done), 18f, bold = true),
        look.scroller(look.text(why, 16f), 0.3f).takeIf { why.isNotBlank() },
        look.button(look.word(R.string.shell_close), Look.Kind.Plain, close),
    )

    private fun kind(kind: SuggestionKind) = look.word(
        when (kind) {
            SuggestionKind.Event -> R.string.shell_kind_event
            SuggestionKind.Alarm -> R.string.shell_kind_alarm
            SuggestionKind.Contact -> R.string.shell_kind_contact
            SuggestionKind.Call -> R.string.shell_kind_call
            SuggestionKind.Map -> R.string.shell_kind_map
            SuggestionKind.Message -> R.string.shell_kind_message
            SuggestionKind.Copy -> R.string.shell_kind_copy
            SuggestionKind.Web -> R.string.shell_kind_web
        },
    )

    private fun card(vararg parts: View?): View = look.column(*parts.filterNotNull().toTypedArray(), gap = 14).apply {
        background = look.glass(28)
        setPadding(look.dp(20), look.dp(18), look.dp(20), look.dp(20))
        elevation = look.dp(6).toFloat()
    }

    private fun header(title: String, stop: () -> Unit) = look.row(
        look.scroller(look.text(title, 19f, bold = true), 0.2f).wide(),
        look.stopButton(stop),
        gap = 12,
    )

    /** Shown only after a touch that no finger made. A toast would be hidden behind the card. */
    private fun refusal() = look.text(look.word(R.string.shell_finger_only), 15f, look.accent).apply {
        tag = REFUSAL
        visibility = View.GONE
    }

    private fun fact(label: Int, value: String): View? = value.ifBlank { null }?.let {
        val name = look.text(look.word(label), 14f, look.quiet)
        val fact = look.text(it, 17f)
        if (look.largeText) look.column(name, fact, gap = 1)
        else look.row(name.apply { minWidth = look.dp(56) }, fact.wide(), gap = 8).apply { gravity = Gravity.TOP }
    }

    private fun microphone(speak: () -> Unit) = ImageButton(look.context, null, 0, 0).apply {
        setImageResource(R.drawable.voice_ic_mic)
        setColorFilter(look.ink)
        scaleType = ImageView.ScaleType.CENTER
        background = look.box(look.field, 24)
        contentDescription = look.word(R.string.voice_speak)
        layoutParams = LinearLayout.LayoutParams(look.dp(48), look.dp(48))
        isFocusable = true
        onPress(speak)
    }

    /** A press that began while a view was off does nothing, also when the view wakes up under the finger. */
    private fun View.allow(on: Boolean) {
        isEnabled = on
        alpha = if (on) 1f else 0.4f
    }

    private fun left(view: View) = LinearLayout(look.context).apply { addView(view) }

    private fun field(hint: Int, send: (String) -> Unit) = EditText(look.context, null, 0, 0).apply {
        this.hint = look.word(hint)
        textSize = 17f
        setTextColor(look.ink)
        setHintTextColor(look.quiet)
        background = look.box(look.field, 14)
        minHeight = look.dp(48)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(look.dp(14), look.dp(10), look.dp(14), look.dp(10))
        isFocusableInTouchMode = true
        filters = arrayOf(InputFilter.LengthFilter(2000))
        // Long sentences wrap, yet the keyboard's main key starts the task instead of adding a line.
        inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES
        setHorizontallyScrolling(false)
        maxLines = 4
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setOnEditorActionListener { _, _, _ -> submit(send); true }
    }

    private fun EditText.submit(to: (String) -> Unit) {
        val said = text.toString().trim()
        if (said.isEmpty()) requestFocus() else to(said)
    }

    companion object {
        const val REFUSAL = "refusal"
    }
}
