package com.fieldcapture.domain.voice

/** One utterance from the STT provider: its text and when it begins, in seconds from audio start. */
data class TranscriptUtterance(val text: String, val startSec: Double)

/** A capture to replay: the transcript to run through the pipeline, and when, in ms from stream start. */
data class TimedCapture(val atMs: Long, val transcript: String)

/** Render a parsed command back to its canonical grammar transcript (the pipeline's intent hint). */
fun VoiceCommand.canonicalTranscript(): String = when (this) {
    is VoiceCommand.CaptureNameplate -> "capture nameplate"
    is VoiceCommand.CaptureDamage -> buildString {
        append("capture damage")
        room?.let { append(", ").append(it) }
        surface?.let { append(", ").append(it) }
    }
    is VoiceCommand.Note -> "note: $text"
    is VoiceCommand.Unrecognized -> transcript
}

/**
 * Plans the hands-free captures to replay against the synced camera stream from a transcribed
 * walk-through. Two sources feed one plan, in spoken order:
 *
 *  - **Explicit command grammar** ("capture nameplate", "note: …") — parsed deterministically with
 *    [CommandParser] (the fast path, no model call), including the case where STT splits a
 *    "note: <body>" across two utterances.
 *  - **Ordinary narration** ("this sink needs cleaning") — handed to an external classifier via
 *    [narrationCandidates]; the ones it keeps (by index into that candidate list) are folded back
 *    in by [plan], each as a capture whose transcript is the spoken words themselves, so the VLM
 *    extractor gets the tech's own description as context and it is recorded as the note.
 *
 * Pure logic — no network, no Android. The classifier's LLM call lives in :app.
 */
class WalkthroughPlanner(private val parser: CommandParser = CommandParser()) {

    private sealed interface Step
    private data class Command(val atMs: Long, val transcript: String) : Step
    private data class Narration(val utterance: TranscriptUtterance) : Step

    /** Classify the utterance stream once into explicit commands and leftover narration. */
    private fun walk(utterances: List<TranscriptUtterance>): List<Step> {
        val out = mutableListOf<Step>()
        var i = 0
        while (i < utterances.size) {
            val u = utterances[i]
            val atMs = (u.startSec * 1000).toLong()
            when (val command = parser.parse(u.text)) {
                is VoiceCommand.Unrecognized -> out += Narration(u) // ordinary narration
                is VoiceCommand.Note -> {
                    if (command.text.isNotBlank()) {
                        out += Command(atMs, command.canonicalTranscript())
                    } else {
                        // STT split "note: <body>" across two utterances; the body is the next
                        // narration-looking utterance. Absorb it, keeping the note's own start time.
                        val next = utterances.getOrNull(i + 1)
                        if (next != null && parser.parse(next.text) is VoiceCommand.Unrecognized) {
                            out += Command(atMs, VoiceCommand.Note(next.text.trim()).canonicalTranscript())
                            i++ // consume the body utterance so it is not also offered as narration
                        }
                        // else: an empty note with nothing to complete it — drop.
                    }
                }
                else -> out += Command(atMs, command.canonicalTranscript())
            }
            i++
        }
        return out
    }

    /** The utterances that are ordinary narration (not explicit commands) — for the classifier. */
    fun narrationCandidates(utterances: List<TranscriptUtterance>): List<TranscriptUtterance> =
        walk(utterances).filterIsInstance<Narration>().map { it.utterance }

    /**
     * The timed plan, in spoken order: every explicit command, plus the narration the classifier
     * kept (indices into [narrationCandidates]). Each kept narration's transcript is its own words.
     */
    fun plan(utterances: List<TranscriptUtterance>, keptNarration: Set<Int>): List<TimedCapture> {
        val out = mutableListOf<TimedCapture>()
        var narrationIndex = 0
        for (step in walk(utterances)) {
            when (step) {
                is Command -> out += TimedCapture(step.atMs, step.transcript)
                is Narration -> {
                    if (narrationIndex in keptNarration) {
                        out += TimedCapture((step.utterance.startSec * 1000).toLong(), step.utterance.text.trim())
                    }
                    narrationIndex++
                }
            }
        }
        return out
    }
}
