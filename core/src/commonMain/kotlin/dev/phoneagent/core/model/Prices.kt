package dev.phoneagent.core.model

import dev.phoneagent.core.contract.BrainSetup
import dev.phoneagent.core.contract.Usage

/** The bill for one call. */
internal fun BrainSetup.usage(tokens: Tokens?): Usage =
    if (tokens == null) Usage(calls = 1)
    else Usage(1, tokens.input, tokens.cached, tokens.output, tokens.charged ?: price(tokens))

/**
 * Millionths of a US dollar, rounded up so that a limit is reached a little early rather than late.
 * Null when the owner's model has no price: an unknown price must not look like a free one.
 */
internal fun BrainSetup.price(tokens: Tokens): Long? {
    val input = inputPrice ?: return null
    val output = outputPrice ?: return null
    val fresh = (tokens.input - tokens.cached - tokens.written).coerceAtLeast(0)
    val sum = fresh * input + tokens.cached * (cachedPrice ?: input) + tokens.written * input * 5 / 4 + tokens.output * output
    return (sum + 999_999) / 1_000_000
}
