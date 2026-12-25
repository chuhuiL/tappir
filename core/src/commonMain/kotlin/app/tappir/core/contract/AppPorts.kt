package app.tappir.core.contract

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
enum class Wire { ChatCompletions, AnthropicMessages, OpenAiResponses }

/** How a model counts x and y in its answers. */
@Serializable
enum class Coordinates { Pixels, Thousandths }

/** One model the owner can choose. Address, model name and headers can all be edited. Never holds the key. */
@Serializable
data class BrainSetup(
    val id: String,
    val name: String,
    val wire: Wire,
    val baseUrl: String,
    val model: String,
    val headers: Map<String, String> = emptyMap(),
    val seesPictures: Boolean = true,
    val strong: Boolean = true,
    val coordinates: Coordinates = Coordinates.Thousandths,
    /** Longest side of the picture in pixels. */
    val pictureSide: Int = 1024,
    /** Millionths of a US dollar for a million tokens; null when unknown. */
    val inputPrice: Long? = null,
    val cachedPrice: Long? = null,
    val outputPrice: Long? = null,
    /** Extra fields for the request body, such as a reasoning setting. */
    val extra: JsonObject = JsonObject(emptyMap()),
    val needsKey: Boolean = true,
)

@Serializable
data class Settings(
    /** Null: follow the phone. */
    val lang: Lang? = null,
    val brainId: String? = null,
    val brains: List<BrainSetup> = emptyList(),
    /** Millionths of a US dollar for one task; asks before going on. */
    val taskLimit: Long? = 500_000,
    val dayLimit: Long? = 3_000_000,
    val pill: Boolean = true,
    /** The light around the screen while it has the phone. Android only. */
    val glow: Boolean = true,
    val setupDone: Boolean = false,
    val wake: Wake = Wake.Off,
)

interface SettingsStore {
    val settings: StateFlow<Settings>

    suspend fun update(change: (Settings) -> Settings)

    /** Null removes it. The key goes to the phone's key store and is never read back by the UI. */
    suspend fun setKey(brainId: String, key: String?)

    fun hasKey(brainId: String): Boolean
}

enum class SetupStepId { Control, Notifications, Background, Brain, Pairing }

data class SetupStep(val id: SetupStepId, val done: Boolean, val needed: Boolean = true)

/** Everything the shared screens need from the app around them. */
interface AppPorts {
    val platform: Platform
    val lang: StateFlow<Lang>
    val agent: Agent
    val shortcuts: ShortcutStore
    val details: DetailsStore
    val settings: SettingsStore
    val setup: StateFlow<List<SetupStep>>
    /** Null where the app can't listen: on the iPhone, and in a build without the voice models. */
    val voice: VoicePort? get() = null

    /** Opens the place where the owner can do this step. */
    fun openSetup(step: SetupStepId)

    /** From the task that just finished. */
    fun draft(): SaveDraft?

    fun share(shortcut: Shortcut)

    /** Lets the owner pick a file, then checks it. */
    suspend fun pickImport(): ImportCheck?

    /** Asks the launcher for a home screen icon. False when the phone can't. */
    fun pin(shortcut: Shortcut): Boolean

    /** Ready-made choices, without keys. */
    fun knownBrains(): List<BrainSetup>

    /** Sends one small request. Null means it works. */
    suspend fun testBrain(setup: BrainSetup, key: String?): BrainFailure?
}
