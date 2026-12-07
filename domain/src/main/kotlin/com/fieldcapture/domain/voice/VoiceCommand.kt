package com.fieldcapture.domain.voice

/** A recognized hands-free command spoken by the tech. */
sealed interface VoiceCommand {
    /** "capture nameplate" — capture an appliance/equipment nameplate. */
    data object CaptureNameplate : VoiceCommand

    /** "capture damage [room] [surface]" — room/surface optional if not spoken. */
    data class CaptureDamage(val room: String?, val surface: String?) : VoiceCommand

    /** "note: [free text]" — a free-text spoken note; [text] is the body verbatim (trimmed). */
    data class Note(val text: String) : VoiceCommand

    /** Transcript matched no known command; carries the original text for logging/fallback. */
    data class Unrecognized(val transcript: String) : VoiceCommand
}
