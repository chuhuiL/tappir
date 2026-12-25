package dev.phoneagent.core.model

import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.BrainFailure.Kind
import dev.phoneagent.core.contract.Lang
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal fun Lang.say(zh: String, en: String) = if (this == Lang.Zh) zh else en

/** What was asked, as far as it helps to understand a refusal. */
internal class Asked(val host: String, val model: String, val key: String?, val picture: Boolean, val tool: Boolean, val lang: Lang)

/** The error inside an answer. Every vendor puts it somewhere else, and some send it with status 200. */
internal fun errorIn(root: JsonElement?): JsonObject? {
    // Google wraps errors in an array.
    val top = if (root is JsonArray) root.firstOrNull() else root
    return top.obj("error")
        ?: top.obj("response").obj("error")
        ?: top.list("choices").firstOrNull().obj("error")
        ?: (top as? JsonObject)?.takeIf { it.text("type") == "error" || it.text("error") != null }
}

private val OUT_OF_CREDIT = setOf(
    "insufficient_quota", "credit_balance_exhausted", "organization_spend_limit_exceeded", "project_spend_limit_exceeded",
    "api_key_spend_limit_exceeded", "organization_usage_limit_exceeded", "billing_error", "enforced_spend_limit_reached",
    "payment_required", "openrouter_key_limit", "openrouter_guardrail_budget", "openrouter_workspace_budget",
    "arrearage", "allocationquota.freetieronly", "isv.out_of_service",
)
private val DECLINED = setOf("content_policy_violation", "refusal", "content_filter", "datainspectionfailed", "data_inspection_failed")
private val TOO_LONG = setOf("context_length_exceeded", "request_too_large", "payload_too_large", "string_too_long", "image_too_large")
private val NO_MODEL = setOf("model_not_found", "modelnotfound")
private val PICTURES = Regex("\\b(image|picture|vision|multimodal)")
private val TOOLS = Regex("\\btools?\\b|\\bfunction call")

/**
 * Finds out what the owner has to fix. Codes come first; words are only looked at where a vendor has no code,
 * because words can change.
 */
internal fun explain(status: Int, body: String, retryAfterMs: Long?, asked: Asked): BrainFailure {
    val lang = asked.lang
    val root = parse(body)
    val error = errorIn(root) ?: root as? JsonObject
    val codes = listOf(
        error.text("code"), error.text("type"), error.obj("details").text("error_code"),
        error.obj("metadata").text("error_type"), error.obj("metadata").text("limit_source"),
    ).mapNotNull { it?.lowercase() }.toSet()
    val code = when {
        status != 200 -> status
        "invalid_request_error" in codes -> 400
        else -> error.int("code")?.takeIf { it in 300..599 } ?: 500
    }
    val words = (error.text("message") ?: (error?.get("error") as? JsonPrimitive)?.content).orEmpty()
    // Without the model's name: "llama3.2-vision not found" says nothing about pictures.
    val low = words.lowercase().replace(asked.model.trim().lowercase(), "")
    fun coded(set: Set<String>) = codes.any { it in set }
    fun said(vararg parts: String) = parts.any { it in low }
    fun failure(kind: Kind, zh: String, en: String, quote: Boolean = false): BrainFailure {
        val quoted = if (quote) withoutKey(words, asked.key).take(200) else ""
        val tail = if (quoted.isBlank()) "" else lang.say(" 服务的原话：$quoted", " The service says: $quoted")
        return BrainFailure(kind, lang.say(zh, en) + tail, retryAfterMs)
    }

    // Alibaba calls it "insufficient_quota" when too many tokens were sent in one minute.
    val onlyTooFast = "aliyuncs.com" in asked.host && code == 429 || "openrouter_in_flight_budget" in codes
    val busy = onlyTooFast || code == 408 || code == 409 || code == 429 || code >= 500
    return when {
        coded(DECLINED) || "invalid_prompt" in codes && said("policy", "flagged") -> declined(lang, words, asked.key)
        "unsupported_country_region_territory" in codes || said("location is not supported") -> failure(
            Kind.Other, "这个服务不能在你现在的地区使用，换一个服务。", "This service doesn't work in your region. Choose another one.",
        )
        !onlyTooFast && (code == 402 || coded(OUT_OF_CREDIT) || said("credit balance", "insufficient balance", "api usage limits")) -> failure(
            Kind.Credit, "账户余额不够，或者用到了上限。去服务商那里充值，或者把上限调高。",
            "The account is out of credit or has reached its limit. Top it up or raise the limit at the provider.",
        )
        code == 401 || "api_key_invalid" in body.lowercase() || said("api key not valid") -> failure(
            Kind.Key, "密钥不对，或者已经失效。重新复制一次再试。", "The key is wrong or no longer works. Copy it again and try once more.",
        )
        code == 403 -> failure(
            Kind.Key, "服务不接受这个密钥。它可能没有权限用这个模型，也可能不能从你现在的网络使用。",
            "The service won't accept this key. It may not be allowed to use this model, or not from your network.", quote = true,
        )
        code == 413 || coded(TOO_LONG) || said("prompt is too long", "maximum context length") ||
            "image" in low && said("too large", "exceeds") -> failure(
            Kind.TooLong, "这次要发的内容太长，服务不收。", "This was too much for the service to take at once.",
        )
        asked.picture && !busy && PICTURES in low -> failure(
            Kind.NoPictures, "这个模型看不了图。换一个模型，或者在设置里关掉图片。",
            "This model can't see pictures. Choose another model, or turn pictures off in the settings.",
        )
        asked.tool && !busy && TOOLS in low -> failure(
            Kind.Other, "这个模型不会用工具。换一个模型，或者把它设成小模型。",
            "This model can't use tools. Choose another model, or set it up as a small one.", quote = true,
        )
        coded(NO_MODEL) || code == 404 && errorIn(root) != null || "model" in low && said("not exist", "not found", "not a valid", "invalid model") -> failure(
            Kind.ModelName, "服务里找不到模型「${asked.model}」，检查一下模型名。",
            "The service has no model called \"${asked.model}\". Check the name.", quote = true,
        )
        code == 404 -> failure(
            Kind.Other, "这个地址上没有可用的服务，检查一下地址。", "There is no usable service at this address. Check it.",
        )
        code in 300..399 -> failure(
            Kind.Other, "这个地址会跳到别处。为了不把密钥发错地方，没有跟过去。检查一下地址。",
            "This address leads somewhere else. To keep your key safe, the app didn't follow. Check the address.",
        )
        busy -> failure(Kind.Busy, "服务现在太忙，等一会儿再试。", "The service is too busy right now. Try again in a moment.")
        else -> failure(Kind.Other, "服务没有接受这次请求（$code）。", "The service didn't accept the request ($code).", quote = true)
    }
}

internal fun declined(lang: Lang, words: String, key: String?): BrainFailure {
    val reason = withoutKey(words, key).take(200)
    return BrainFailure(
        Kind.Refused,
        lang.say("模型不肯做这件事。", "The model refused to do this.") + if (reason.isBlank()) "" else " $reason",
    )
}

private val KEY_LIKE = Regex("""\b[srp]k[-_][A-Za-z0-9*._-]{6,}|AIza[A-Za-z0-9*._-]{6,}|Bearer \S+""")

/** Vendors like to repeat part of a wrong key. Nothing that shares six characters with ours gets through. */
internal fun withoutKey(text: String, key: String?): String {
    val pieces = key.orEmpty().windowed(6).toSet()
    return text.replace(KEY_LIKE, "***").split(Regex("\\s+"))
        .joinToString(" ") { word -> if (word.windowed(6).any { it in pieces }) "***" else word }.trim()
}
