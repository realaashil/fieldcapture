package com.fieldcapture.domain.voice

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Maps a Deepgram `/v1/listen?utterances=true` JSON response to [TranscriptUtterance]s.
 *
 * Pure (no network, no Android): the app and the eval harness both call Deepgram over HTTP and then
 * hand the raw body here, so the wire-format mapping is defined and tested in exactly one place.
 * Unknown fields are ignored, and a body without utterances yields an empty list rather than
 * throwing, so a malformed or empty response degrades to "no commands" instead of a crash.
 */
object DeepgramTranscript {

    private val json = Json { ignoreUnknownKeys = true }

    fun utterances(responseBody: String): List<TranscriptUtterance> =
        runCatching {
            json.decodeFromString<Response>(responseBody).results?.utterances.orEmpty()
                .map { TranscriptUtterance(text = it.transcript, startSec = it.start) }
        }.getOrDefault(emptyList())

    @Serializable
    private data class Response(val results: Results? = null)

    @Serializable
    private data class Results(val utterances: List<Utterance>? = null)

    @Serializable
    private data class Utterance(
        @SerialName("start") val start: Double = 0.0,
        @SerialName("transcript") val transcript: String = "",
    )
}
