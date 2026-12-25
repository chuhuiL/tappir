package app.tappir.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** A missing translation does not fail the build: the other language just shows up in the middle of a page. */
class StringsTest {
    private fun read(folder: String): Map<String, String> =
        Regex("""<(?:string|plurals) name="(\w+)">(.*?)</(?:string|plurals)>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(File("src/commonMain/composeResources/$folder/strings.xml").readText()).associate { it.groupValues[1] to it.groupValues[2] }

    private val english = read("values")
    private val chinese = read("values-zh")

    @Test
    fun bothLanguagesHaveEveryText() {
        assertEquals(emptySet(), english.keys - chinese.keys, "missing in Chinese")
        assertEquals(emptySet(), chinese.keys - english.keys, "missing in English")
    }

    @Test
    fun bothLanguagesFillInTheSameThings() {
        fun things(text: String) = Regex("""%\d[$][sd]""").findAll(text).map { it.value }.toSet()
        for ((key, text) in english) assertEquals(things(text), things(chinese.getValue(key)), key)
        // These have named blanks. The names are for the code and must not be translated.
        for (key in listOf("start_sentence", "details_sentence", "settings_brain", "settings_task", "settings_day", "settings_language", "settings_pill", "settings_glow", "brain_wire")) {
            assertEquals(slotNames(english.getValue(key)).toSet(), slotNames(chinese.getValue(key)).toSet(), key)
        }
    }
}
