package app.tappir.voice

/**
 * Notices the end of a sentence. The idea of measuring against both the quiet of the room and the loudest voice so far
 * is from Codync's PauseDetector; the code is our own.
 */
class Pause(private val room: Room) {
    private var loudest = QUIETEST
    /** In blocks: how long there was a voice in all, how long it has been quiet, how long no new word came. */
    private var voiced = 0
    private var quiet = 0
    private var still = 0
    private var before = ""

    /** [words] is null while nobody writes yet; then the loudness alone decides. */
    fun hear(db: Float, words: String?): Turn {
        val voice = db > room.level + 6 && db > room.level + 0.4f * (loudest - room.level)
        if (voice) {
            loudest = maxOf(loudest, db)
            voiced++
            quiet = 0
        } else quiet++
        still = if (words != null && words != before) 0 else still + 1
        before = words.orEmpty()

        val said = if (words == null) voiced >= 4 else words.isNotEmpty()
        val wait = if (goesOn(before)) LONG else SHORT
        return when {
            said && quiet >= wait -> Turn.Over
            // Music or a fan: it never gets quiet, but no word has come for a while.
            said && words != null && still >= wait + 10 -> Turn.Over
            !said && quiet >= PATIENCE -> Turn.Nobody
            !said && words != null && still >= PATIENCE + 20 -> Turn.Nobody
            else -> Turn.Going
        }
    }

    enum class Turn { Going, Over, Nobody }

    private companion object {
        const val SHORT = 9
        const val LONG = 18
        const val PATIENCE = 60
    }
}

/** Words after which a sentence is not finished, however long the speaker thinks. */
private val open = Regex(
    "(然后|接着|还有|并且|而且|以及|或者|如果|因为|再|给|跟|和|把|说|叫|让|在|到|从|用|的|去|向|对|嗯|呃|那个|就是)$|" +
        "\\b(and|then|to|the|a|an|for|with|that|or|at|on|in|of|my|if|from|say|saying|tell|um|uh)$",
    RegexOption.IGNORE_CASE,
)

fun goesOn(text: String): Boolean = open.containsMatchIn(text.trimEnd { !it.isLetterOrDigit() })
