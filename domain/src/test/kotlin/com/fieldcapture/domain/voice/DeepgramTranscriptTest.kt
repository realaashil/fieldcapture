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
        val commands = TimedCommandExtractor().fromUtterances(DeepgramTranscript.utterances(fixture()))
        assertEquals(
            listOf(
                TimedCommand(VoiceCommand.CaptureNameplate, 3_760L),
                TimedCommand(VoiceCommand.CaptureDamage(room = "kitchen", surface = "north wall"), 8_240L),
                TimedCommand(VoiceCommand.Note("subfloor is soft by the cabinet."), 11_280L),
            ),
            commands,
        )
    }

    @Test
    fun `an empty or malformed body yields no utterances rather than throwing`() {
        assertEquals(emptyList<TranscriptUtterance>(), DeepgramTranscript.utterances("{}"))
    }
}
