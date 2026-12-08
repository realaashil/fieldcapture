package com.fieldcapture.app.voice

// DeepgramClient — cloud speech-to-text for the walk-through audio track.
//
// POSTs the clip's audio to Deepgram's pre-recorded /v1/listen with utterances=true, then hands the
// raw body to the pure-domain DeepgramTranscript parser (tested against a real captured response).
// This is the "cloud STT adapter" the design left room for; it transcribes the video's audio track,
// which is NOT the glasses microphone (DAT's mock has no audio path) — see the research memo.

import com.fieldcapture.domain.voice.DeepgramTranscript
import com.fieldcapture.domain.voice.TranscriptUtterance
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class DeepgramClient(
    private val apiKey: String,
    private val model: String = DEFAULT_MODEL,
    private val client: OkHttpClient = defaultClient(),
) {
    val available: Boolean get() = apiKey.isNotBlank()

    /**
     * Transcribe [audio] (raw bytes of an audio/video file) into ordered utterances with start
     * times. [contentType] is the file's MIME type (e.g. "audio/mp4"). Runs off the main thread.
     */
    suspend fun transcribe(audio: ByteArray, contentType: String): List<TranscriptUtterance> =
        withContext(Dispatchers.IO) {
            require(apiKey.isNotBlank()) {
                "No Deepgram API key — add deepgram_api_key=<key> to local.properties and rebuild."
            }
            require(audio.isNotEmpty()) { "No audio to transcribe." }

            val url = "https://api.deepgram.com/v1/listen" +
                "?model=$model&smart_format=true&punctuate=true&utterances=true" +
                "&keyterm=nameplate&keyterm=damage&keyterm=capture&keyterm=note"
            val http = Request.Builder()
                .url(url)
                .addHeader("Authorization", "Token $apiKey")
                .post(audio.toRequestBody(contentType.toMediaType()))
                .build()

            client.newCall(http).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("Deepgram ${resp.code}: ${raw.take(300)}")
                DeepgramTranscript.utterances(raw)
            }
        }

    companion object {
        const val DEFAULT_MODEL = "nova-3"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .build()
    }
}
