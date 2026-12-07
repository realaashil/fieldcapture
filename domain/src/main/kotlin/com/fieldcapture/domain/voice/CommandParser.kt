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
        val cleaned = raw.trimEnd('.', '!', '?', ' ').trim()
        val lower = cleaned.lowercase()

        return when {
            lower.startsWith(DAMAGE_PREFIX) -> {
                val rest = cleaned.substring(DAMAGE_PREFIX.length).trimStart(',', ' ').trim()
                parseDamage(rest)
            }
            lower == NAMEPLATE -> VoiceCommand.CaptureNameplate
            else -> VoiceCommand.Unrecognized(raw)
        }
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
        const val NAMEPLATE = "capture nameplate"
        const val DAMAGE_PREFIX = "capture damage"
        val NOTE_REGEX = Regex("""^note\b:?\s*(.*)$""", RegexOption.IGNORE_CASE)
        val WHITESPACE = Regex("""\s+""")
    }
}
