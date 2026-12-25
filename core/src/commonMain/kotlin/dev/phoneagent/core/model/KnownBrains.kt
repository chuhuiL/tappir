package dev.phoneagent.core.model

import dev.phoneagent.core.contract.BrainSetup
import dev.phoneagent.core.contract.Coordinates
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Wire

/**
 * Ready-made choices. Names, addresses, fields and prices were read on 2026-12-25 on the vendors' own pages. No call
 * was made with a real key. What a vendor doesn't state is marked "unconfirmed".
 *
 * Pictures go to the vendor. Each entry therefore asks for as little storage as its vendor offers in the request.
 */
object KnownBrains {
    fun list(lang: Lang): List<BrainSetup> = listOf(
        // openrouter.ai/api/v1/models. One key for many models. "deny" leaves out providers that collect what is sent.
        openRouter("openrouter-sonnet", "Claude Sonnet 5.6", "anthropic/claude-sonnet-5.6", 2.0, 0.10, 10.0, Coordinates.Pixels, LOW),
        openRouter("openrouter-opus", "Claude Opus 5.6", "anthropic/claude-opus-5.6", 4.0, 0.20, 20.0, Coordinates.Pixels, LOW),
        openRouter("openrouter-haiku", "Claude Haiku 5.5", "anthropic/claude-haiku-5.5", 0.10, 0.01, 0.50, Coordinates.Pixels, LOW),
        openRouter("openrouter-terra", "GPT-6.1 Terra", "openai/gpt-6.1-terra", 1.0, 0.05, 5.0, Coordinates.Pixels, """"reasoning":{"effort":"none"},$ONLY_MARKED"""),

        // platform.claude.com/docs/en/about-claude/pricing. Haiku costs five times as much above 100,000 tokens; a step has about 5,000.
        anthropic("anthropic-sonnet", "Claude Sonnet 5.6", "claude-sonnet-5-6", 2.0, 0.10, 10.0),
        // Opus 5.6 needs an account that lets Anthropic keep requests for 30 days.
        anthropic("anthropic-opus", "Claude Opus 5.6", "claude-opus-5-6", 4.0, 0.20, 20.0),
        anthropic("anthropic-haiku", "Claude Haiku 5.5", "claude-haiku-5-5", 0.10, 0.01, 0.50),

        // developers.openai.com/api/docs/models. Tools need the Responses format on these models.
        gpt("gpt-terra", "GPT-6.1 Terra", "gpt-6.1-terra", "none", 1.0, 0.05, 5.0, lang),
        gpt("gpt-sol", "GPT-6.2 Sol", "gpt-6.2-sol", "low", 2.0, 0.10, 10.0, lang),

        // ai.google.dev/gemini-api/docs/pricing. Without billing the same key works, but then people at Google may read what is sent.
        chat("gemini-helium", "Gemini Helium · Google", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-helium",
            1.50, 0.075, 7.50, extra = """{"reasoning_effort":"low"}"""),

        // alibabacloud.com/help/en/model-studio/model-pricing. Keys belong to one region.
        // Unconfirmed: that qwen4-max counts from 0 to 999 like the Qwen 3 models, and the price of cached input.
        qwen("qwen-max-beijing", "Qwen4 Max", "qwen4-max", "https://dashscope.aliyuncs.com", lang.say("阿里云百炼（北京）", "Alibaba Cloud (Beijing)"), 1.413, 4.24),
        qwen("qwen-flash-beijing", "Qwen3.8 Flash", "qwen3.8-flash", "https://dashscope.aliyuncs.com", lang.say("阿里云百炼（北京）", "Alibaba Cloud (Beijing)"), 0.113, 0.382),
        qwen("qwen-max-singapore", "Qwen4 Max", "qwen4-max", "https://dashscope-intl.aliyuncs.com", lang.say("阿里云（新加坡）", "Alibaba Cloud (Singapore)"), 1.50, 4.50),
        qwen("qwen-flash-singapore", "Qwen3.8 Flash", "qwen3.8-flash", "https://dashscope-intl.aliyuncs.com", lang.say("阿里云（新加坡）", "Alibaba Cloud (Singapore)"), 0.15, 0.47),

        // api-docs.deepseek.com/quick_start/pricing. These are the prices of the busy hours; the rest of the day costs half.
        chat("deepseek-flash", "DeepSeek Flash · DeepSeek", "https://api.deepseek.com", "deepseek-flash",
            0.30, 0.006, 1.20, extra = """{"thinking":{"type":"disabled"}}"""),

        // docs.ollama.com/api/openai-compatibility. The owner puts in the address of the computer and the model that is installed.
        chat("ollama", lang.say("自己电脑上的模型 · Ollama", "A model on my computer · Ollama"), "http://192.168.1.2:11434/v1", "qwen3.5:9b",
            0.0, 0.0, 0.0, extra = """{"reasoning_effort":"none"}""").copy(strong = false, seesPictures = false, needsKey = false),

        BrainSetup("custom", lang.say("其他服务", "Another service"), Wire.ChatCompletions, baseUrl = "", model = ""),
    )

    private const val LOW = """"reasoning":{"effort":"low"}"""

    /** Newer GPT models charge extra for what they cache. This keeps it to the part that repeats. */
    private const val ONLY_MARKED = """"prompt_cache_options":{"mode":"explicit"}"""

    private fun dollars(perMillion: Double) = (perMillion * 1_000_000 + 0.5).toLong()

    private fun chat(
        id: String, name: String, url: String, model: String, input: Double, cached: Double?, output: Double,
        coordinates: Coordinates = Coordinates.Thousandths, extra: String,
    ) = BrainSetup(
        id, name, Wire.ChatCompletions, url, model, coordinates = coordinates,
        inputPrice = dollars(input), cachedPrice = cached?.let(::dollars), outputPrice = dollars(output), extra = parseObject(extra)!!,
    )

    private fun openRouter(
        id: String, name: String, model: String, input: Double, cached: Double, output: Double, coordinates: Coordinates, extra: String,
    ) = chat(id, "$name · OpenRouter", "https://openrouter.ai/api/v1", model, input, cached, output, coordinates,
        """{"provider":{"data_collection":"deny"},$extra}""")

    private fun anthropic(id: String, name: String, model: String, input: Double, cached: Double, output: Double) = BrainSetup(
        id, "$name · Anthropic", Wire.AnthropicMessages, "https://api.anthropic.com", model, coordinates = Coordinates.Pixels,
        inputPrice = dollars(input), cachedPrice = dollars(cached), outputPrice = dollars(output),
        extra = parseObject("""{"output_config":{"effort":"low"}}""")!!,
    )

    private fun gpt(id: String, name: String, model: String, effort: String, input: Double, cached: Double, output: Double, lang: Lang) = BrainSetup(
        id, name + lang.say(" · 官方接口", " · official API"), Wire.OpenAiResponses, "https://api.openai.com/v1", model, coordinates = Coordinates.Pixels,
        inputPrice = dollars(input), cachedPrice = dollars(cached), outputPrice = dollars(output),
        extra = parseObject("""{"reasoning":{"effort":"$effort"},$ONLY_MARKED}""")!!,
    )

    private fun qwen(id: String, name: String, model: String, host: String, place: String, input: Double, output: Double) = chat(
        id, "$name · $place", "$host/compatible-mode/v1", model, input, null, output, extra = """{"enable_thinking":false}""",
    )
}
