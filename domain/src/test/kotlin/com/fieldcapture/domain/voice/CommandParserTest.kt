package com.fieldcapture.domain.voice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The parser turns raw STT transcripts into structured [VoiceCommand]s.
 * Transcripts are messy: mixed case, extra whitespace, trailing punctuation,
 * and commas used as field separators by the speaker.
 */
class CommandParserTest {

    private val parser = CommandParser()

    @Test
    fun `recognizes capture nameplate`() {
        assertEquals(VoiceCommand.CaptureNameplate, parser.parse("capture nameplate"))
    }

    @Test
    fun `recognizes note with free text`() {
        assertEquals(
            VoiceCommand.Note("subfloor soft by the cabinet"),
            parser.parse("note: subfloor soft by the cabinet"),
        )
    }

    @Test
    fun `note preserves inner punctuation and casing of the body`() {
        assertEquals(
            VoiceCommand.Note("Subfloor soft, by the cabinet."),
            parser.parse("Note: Subfloor soft, by the cabinet."),
        )
    }

    @Test
    fun `recognizes capture damage with comma separated room and surface`() {
        assertEquals(
            VoiceCommand.CaptureDamage(room = "kitchen", surface = "north wall"),
            parser.parse("capture damage, kitchen, north wall"),
        )
    }

    @Test
    fun `recognizes capture damage with space separated room and surface`() {
        assertEquals(
            VoiceCommand.CaptureDamage(room = "kitchen", surface = "north wall"),
            parser.parse("capture damage kitchen north wall"),
        )
    }

    @Test
    fun `capture damage without room or surface yields nulls`() {
        assertEquals(
            VoiceCommand.CaptureDamage(room = null, surface = null),
            parser.parse("capture damage"),
        )
    }

    @Test
    fun `capture damage with only a room leaves surface null`() {
        assertEquals(
            VoiceCommand.CaptureDamage(room = "kitchen", surface = null),
            parser.parse("capture damage, kitchen"),
        )
    }

    @Test
    fun `command keywords are case insensitive`() {
        assertEquals(VoiceCommand.CaptureNameplate, parser.parse("Capture Nameplate"))
    }

    @Test
    fun `ignores trailing punctuation and surrounding whitespace`() {
        assertEquals(VoiceCommand.CaptureNameplate, parser.parse("  capture nameplate.  "))
    }

    @Test
    fun `tolerates the STT variant where capture damage is heard as capture damaged`() {
        // Real Deepgram output on a spoken "capture damage, kitchen, north wall".
        assertEquals(
            VoiceCommand.CaptureDamage(room = "kitchen", surface = "north wall"),
            parser.parse("Capture damaged kitchen north wall."),
        )
    }

    @Test
    fun `tolerates nameplate heard as two words`() {
        assertEquals(VoiceCommand.CaptureNameplate, parser.parse("capture name plate"))
    }

    @Test
    fun `strips a leading comma STT inserts right after note`() {
        // Deepgram smart-formats "note:" to "note," and often splits it off as its own utterance.
        assertEquals(VoiceCommand.Note(""), parser.parse("Note,"))
    }

    @Test
    fun `unrecognized transcript is returned verbatim`() {
        assertEquals(
            VoiceCommand.Unrecognized("turn on the lights"),
            parser.parse("turn on the lights"),
        )
    }
}
