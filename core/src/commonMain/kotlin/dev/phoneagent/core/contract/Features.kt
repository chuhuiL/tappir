package dev.phoneagent.core.contract

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

@Serializable
enum class SuggestionKind { Event, Alarm, Contact, Call, Map, Message, Copy, Web }

/** "Do it with this screen": one thing the page offers. [open] shows it filled in; the owner saves it. */
data class Suggestion(val kind: SuggestionKind, val title: String, val detail: String, val open: Move.OpenPage)

interface ScreenActions {
    suspend fun suggest(screen: Screen, brain: Brain, lang: Lang): List<Suggestion>
}

/** The owner's own details for forms: 发票抬头, 税号, address. They stay on the phone and never reach a model. */
@Serializable
data class Detail(val id: String, val label: String, val value: String, val group: String = "")

interface DetailsStore {
    val all: StateFlow<List<Detail>>

    suspend fun save(detail: Detail)

    suspend fun delete(id: String)
}
