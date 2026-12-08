package com.fieldcapture.domain.voice

/**
 * Turns a raw speech-to-text transcript into a structured [VoiceCommand].
 *
 * Grammar (case-insensitive, tolerant of extra whitespace and trailing punctuation):
 *  - `capture nameplate`
 *  - `capture damage [room] [surface]` — room/surface separated by commas, or by spaces
 *    (first token = room, the rest = surface); either may be absent.
 *  - `note: [free text]` — the body is kept verbatim (only trimmed).
 * Anything else becomes [VoiceCommand.Unrecognized].
 */
class CommandParser {

    fun parse(transcript: String): VoiceCommand {
        val raw = transcript.trim()

        // Note: keep the body verbatim, so match on the original (not a cleaned) string.
        NOTE_REGEX.find(raw)?.let { match ->
            return VoiceCommand.Note(match.groupValues[1].trim())
        }

        // Capture commands: tolerate a trailing sentence punctuation mark from STT.
        val cleaned = raw.trimEnd('.', '!', '?', ',', ' ').trim()
        val lower = cleaned.lowercase()

        // Must be the word "capture", not just a prefix ("capturing…").
        if (lower != CAPTURE && !lower.startsWith("$CAPTURE ")) return VoiceCommand.Unrecognized(raw)
        val after = cleaned.substring(CAPTURE.length).trimStart(',', ':', ' ').trim()
        val afterLower = after.lowercase()

        // "damage", and the shapes STT actually returns for it: "damaged", "damages".
        DAMAGE_WORD.find(after)?.let { m ->
            val rest = after.substring(m.range.last + 1).trimStart(',', ':', ' ').trim()
            return parseDamage(rest)
        }
        // "nameplate", or "name plate" when STT splits it into two words.
        if (afterLower == "nameplate" || afterLower == "name plate") return VoiceCommand.CaptureNameplate

        return VoiceCommand.Unrecognized(raw)
    }

    private fun parseDamage(rest: String): VoiceCommand.CaptureDamage {
        if (rest.isEmpty()) return VoiceCommand.CaptureDamage(room = null, surface = null)

        val parts: List<String> = if (rest.contains(',')) {
            rest.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            rest.split(WHITESPACE).filter { it.isNotEmpty() }
        }

        val room = parts.firstOrNull()
        val surface = if (parts.size > 1) {
            // Space-split surfaces rejoin with a space; comma-split with a comma.
            val sep = if (rest.contains(',')) ", " else " "
            parts.drop(1).joinToString(sep)
        } else {
            null
        }
        return VoiceCommand.CaptureDamage(room = room, surface = surface)
    }

    private companion object {
        const val CAPTURE = "capture"
        // "note" with the separator STT puts after it (":" or the smart-formatted ",") consumed.
        val NOTE_REGEX = Regex("""^note\b[:,]?\s*(.*)$""", RegexOption.IGNORE_CASE)
        // The damage trigger word as STT variously hears it, anchored at the start.
        val DAMAGE_WORD = Regex("""^damage[ds]?\b""", RegexOption.IGNORE_CASE)
        val WHITESPACE = Regex("""\s+""")
    }
}
