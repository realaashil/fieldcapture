package com.fieldcapture.domain.voice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TimedCommandExtractorTest {

    private val extractor = TimedCommandExtractor()

    @Test
    fun `turns recognized utterances into timed commands at their spoken start`() {
        val utterances = listOf(
            TranscriptUtterance("okay let's take a look at the water heater", 0.5),
            TranscriptUtterance("capture nameplate", 3.2),
            TranscriptUtterance("now over here in the kitchen", 6.0),
            TranscriptUtterance("capture damage kitchen north wall", 8.4),
            TranscriptUtterance("note subfloor is soft by the cabinet", 12.75),
        )

        val timed = extractor.fromUtterances(utterances)

        assertEquals(
            listOf(
                TimedCommand(VoiceCommand.CaptureNameplate, 3_200L),
                TimedCommand(VoiceCommand.CaptureDamage(room = "kitchen", surface = "north wall"), 8_400L),
                TimedCommand(VoiceCommand.Note("subfloor is soft by the cabinet"), 12_750L),
            ),
            timed,
        )
    }

    @Test
    fun `drops chatter that parses to no command`() {
        val utterances = listOf(
            TranscriptUtterance("so let me walk you through the basement", 1.0),
            TranscriptUtterance("yeah it's pretty bad down here", 4.0),
        )
        assertEquals(emptyList<TimedCommand>(), extractor.fromUtterances(utterances))
    }

    @Test
    fun `empty transcript yields no commands`() {
        assertEquals(emptyList<TimedCommand>(), extractor.fromUtterances(emptyList()))
    }

    @Test
    fun `merges a note that STT split into an empty-body note plus the following narration`() {
        // Deepgram really does split "Note: subfloor is soft by the cabinet" like this.
        val utterances = listOf(
            TranscriptUtterance("Note,", 11.28),
            TranscriptUtterance("subfloor is soft by the cabinet.", 12.08),
        )
        assertEquals(
            listOf(TimedCommand(VoiceCommand.Note("subfloor is soft by the cabinet."), 11_280L)),
            extractor.fromUtterances(utterances),
        )
    }

    @Test
    fun `drops an empty-body note when nothing follows to complete it`() {
        assertEquals(
            emptyList<TimedCommand>(),
            extractor.fromUtterances(listOf(TranscriptUtterance("note", 5.0))),
        )
    }

    @Test
    fun `preserves spoken order even if timestamps are out of order`() {
        val utterances = listOf(
            TranscriptUtterance("capture nameplate", 2.0),
            TranscriptUtterance("capture damage", 1.0),
        )
        val timed = extractor.fromUtterances(utterances)
        assertEquals(
            listOf(
                TimedCommand(VoiceCommand.CaptureNameplate, 2_000L),
                TimedCommand(VoiceCommand.CaptureDamage(room = null, surface = null), 1_000L),
            ),
            timed,
        )
    }
}
