package com.fieldcapture.domain.job

import com.fieldcapture.domain.extract.CapturedObject
import com.fieldcapture.domain.extract.Scored
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class JobRecordTest {

    private val sample = JobRecord(
        jobId = "job-001",
        createdAt = "2026-12-07T10:00:00Z",
        site = "123 Main St",
        captures = listOf(
            Capture(
                intent = "nameplate",
                transcript = "capture nameplate",
                objects = listOf(
                    CapturedObject(
                        name = Scored("water heater", 0.95),
                        category = Scored("appliance", 0.90),
                        fields = mapOf(
                            "make" to Scored("Rheem", 0.92),
                            "serial" to Scored("1609R123456", 0.78),
                        ),
                    ),
                ),
                evidence = listOf(FrameEvidence("f-12", 1_200_000, 0.81)),
            ),
        ),
        lineItems = listOf(
            LineItem("REMOVE_REPLACE_WATER_HEATER", "Remove and replace water heater", 1.0, "each", "object: water heater"),
        ),
    )

    @Test
    fun `round-trips losslessly through JSON`() {
        val encoded = JobRecordJson.encode(sample)
        val decoded = JobRecordJson.decode(encoded)
        assertEquals(sample, decoded)
    }

    @Test
    fun `preserves per-field confidence in the serialized JSON`() {
        val encoded = JobRecordJson.encode(sample)
        assertTrue(encoded.contains("\"confidence\""), encoded)
        assertTrue(encoded.contains("0.78"), encoded)
    }

    @Test
    fun `serializes line items with code, unit and quantity`() {
        val encoded = JobRecordJson.encode(sample)
        assertTrue(encoded.contains("REMOVE_REPLACE_WATER_HEATER"), encoded)
        assertTrue(encoded.contains("\"unit\""), encoded)
        assertTrue(encoded.contains("\"quantity\""), encoded)
    }

    @Test
    fun `produces human-readable indented JSON`() {
        val encoded = JobRecordJson.encode(sample)
        assertTrue(encoded.contains("\n"), "expected pretty-printed JSON")
    }
}
