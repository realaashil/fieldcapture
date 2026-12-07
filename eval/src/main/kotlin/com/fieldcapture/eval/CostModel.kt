package com.fieldcapture.eval

/** Measured token usage for one extraction call (from Gemini's usageMetadata). */
data class TokenUsage(val promptTokens: Int, val outputTokens: Int)

/** USD price per 1,000,000 tokens, standard tier. */
data class Pricing(val inputPerMillion: Double, val outputPerMillion: Double)

/**
 * Turns measured token usage into dollars. Prices are read from Google's AI Studio
 * pricing page (standard tier, prompts ≤ 200K tokens); image input is billed inside
 * promptTokens, so no separate per-image term is needed — we count the tokens Gemini
 * actually reports rather than estimating.
 */
object CostModel {
    // gemini-2.5-flash, standard tier (aistudio.google.com/docs/pricing, verified 2026-12).
    val GEMINI_2_5_FLASH = Pricing(inputPerMillion = 0.30, outputPerMillion = 2.50)

    fun costUsd(promptTokens: Int, outputTokens: Int, pricing: Pricing): Double =
        promptTokens / 1_000_000.0 * pricing.inputPerMillion +
            outputTokens / 1_000_000.0 * pricing.outputPerMillion

    fun jobCostUsd(usages: List<TokenUsage>, pricing: Pricing): Double =
        usages.sumOf { costUsd(it.promptTokens, it.outputTokens, pricing) }
}
