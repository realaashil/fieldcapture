package com.fieldcapture.domain.voice

/** One utterance from the STT provider: its text and when it begins, in seconds from audio start. */
data class TranscriptUtterance(val text: String, val startSec: Double)

/** A parsed command paired with the moment it was spoken, in milliseconds from audio/stream start. */
data class TimedCommand(val command: VoiceCommand, val atMs: Long)

/**
 * Turns a transcribed walk-through (a list of [TranscriptUtterance], e.g. Deepgram's
 * `results.utterances[]`) into the hands-free [TimedCommand]s to replay against the synced camera
 * stream. Each utterance is parsed with the same [CommandParser] the live mic uses; utterances that
 * parse to no command (ordinary narration) are dropped. Pure logic — no network, no Android.
 */
class TimedCommandExtractor(private val parser: CommandParser = CommandParser()) {

    fun fromUtterances(utterances: List<TranscriptUtterance>): List<TimedCommand> {
        val out = mutableListOf<TimedCommand>()
        var i = 0
        while (i < utterances.size) {
            val u = utterances[i]
            val atMs = (u.startSec * 1000).toLong()
            when (val command = parser.parse(u.text)) {
                is VoiceCommand.Unrecognized -> {} // narration — drop
                is VoiceCommand.Note -> {
                    if (command.text.isNotBlank()) {
                        out += TimedCommand(command, atMs)
                    } else {
                        // STT split "note: <body>" across two utterances; the body is the next
                        // narration-looking utterance. Absorb it, keeping the note's own start time.
                        val next = utterances.getOrNull(i + 1)
                        if (next != null && parser.parse(next.text) is VoiceCommand.Unrecognized) {
                            out += TimedCommand(VoiceCommand.Note(next.text.trim()), atMs)
                            i++ // consume the body utterance
                        }
                        // else: an empty note with nothing to complete it — drop.
                    }
                }
                else -> out += TimedCommand(command, atMs)
            }
            i++
        }
        return out
    }
}
