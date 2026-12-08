package com.fieldcapture.domain.voice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Parses a REAL Deepgram `/v1/listen?utterances=true` response (captured from a spoken
 * walk-through and checked in at resources/deepgram/narration-response.json) — not a hand-written
 * approximation — so the wire-format mapping is tested against what the service actually returns.
 */
class DeepgramTranscriptTest {

    private fun fixture(): String =
        requireNotNull(javaClass.getResourceAsStream("/deepgram/narration-response.json")) {
            "missing test fixture"
        }.bufferedReader().readText()

    @Test
    fun `maps results-utterances to ordered transcript utterances with start times`() {
        val utterances = DeepgramTranscript.utterances(fixture())
        assertEquals(6, utterances.size)
        assertEquals("Capture nameplate.", utterances[1].text)
        assertEquals(3.76, utterances[1].startSec, 0.0001)
        assertEquals("Capture damaged kitchen north wall.", utterances[3].text)
    }

    @Test
    fun `the real response drives exactly the three spoken commands`() {
        // Explicit command grammar only (no narration kept) — the deterministic fast path.
        val plan = WalkthroughPlanner().plan(
            DeepgramTranscript.utterances(fixture()),
            keptNarration = emptySet(),
        )
        assertEquals(
            listOf(
                TimedCapture(3_760L, "capture nameplate"),
                TimedCapture(8_240L, "capture damage, kitchen, north wall"),
                TimedCapture(11_280L, "note: subfloor is soft by the cabinet."),
            ),
            plan,
        )
    }

    @Test
    fun `an empty or malformed body yields no utterances rather than throwing`() {
        assertEquals(emptyList<TranscriptUtterance>(), DeepgramTranscript.utterances("{}"))
    }
}
