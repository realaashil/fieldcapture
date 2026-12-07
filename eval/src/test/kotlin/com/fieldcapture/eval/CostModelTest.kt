package com.fieldcapture.eval

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CostModelTest {

    @Test
    fun `cost combines input and output token prices`() {
        // 1000 input + 500 output at $0.30 / $2.50 per 1M tokens.
        val cost = CostModel.costUsd(promptTokens = 1000, outputTokens = 500, pricing = CostModel.GEMINI_2_5_FLASH)
        assertEquals(0.00155, cost, 1e-9)
    }

    @Test
    fun `zero tokens cost nothing`() {
        assertEquals(0.0, CostModel.costUsd(0, 0, CostModel.GEMINI_2_5_FLASH), 1e-12)
    }

    @Test
    fun `job cost sums capture costs`() {
        val usages = listOf(
            TokenUsage(promptTokens = 1000, outputTokens = 500),
            TokenUsage(promptTokens = 2000, outputTokens = 100),
        )
        val perJob = CostModel.jobCostUsd(usages, CostModel.GEMINI_2_5_FLASH)
        // (0.0003 + 0.00125) + (0.0006 + 0.00025) = 0.0024
        assertEquals(0.0024, perJob, 1e-9)
    }
}
