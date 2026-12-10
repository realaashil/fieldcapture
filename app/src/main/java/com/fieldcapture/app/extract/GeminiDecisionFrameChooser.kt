package com.fieldcapture.app.extract

// GeminiDecisionFrameChooser — the "which photo?" decision model.
//
// Picks which of the kept candidate frames best shows the object the tech named, using Google's
// Gemini Decisions API (model `gemini-decision-1`): a purpose-built, calibrated decision model that
// scores a bounded choice over multimodal input in a single prefill pass with ZERO output tokens.
// We send the candidate frames (labelled Frame 0..N-1) as one shared input and ask a single
// `choice` question; the API returns the top frame plus a calibrated probability for every frame.
//
// Why a separate model from extraction: Gemini Decision 1 does no text generation (it can't name
// objects), and the general VLM, asked to also return a "best frame index", tends to anchor on the
// sharpest/dominant frame rather than the one that actually shows the subject. This keeps the two
// judgements — "what is it?" (GeminiExtractor) and "which frame shows it?" — on the right tool.
//
// Same host + API key as GeminiExtractor (generativelanguage.googleapis.com), so no new secret.

import android.util.Base64
import com.fieldcapture.domain.capture.FrameChooser
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class GeminiDecisionFrameChooser(
    private val apiKey: String,
    private val model: String = DEFAULT_MODEL,
    private val client: OkHttpClient = defaultClient(),
) : FrameChooser {

    val available: Boolean get() = apiKey.isNotBlank()

    /**
     * Returns the index of the frame that most clearly shows the spoken subject, or 0 when the
     * decision can't be made (no key, one frame, or any failure) — the caller then shows the
     * first (highest-quality) frame. Never throws: a frame always gets shown.
     */
    override suspend fun choose(transcript: String?, images: List<ByteArray>): Int =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank() || images.size <= 1) return@withContext 0
            try {
                val http = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/decisions")
                    .addHeader("x-goog-api-key", apiKey)
                    .post(buildRequestBody(transcript, images).toString().toRequestBody(JSON))
                    .build()
                client.newCall(http).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) throw IOException("Decisions ${resp.code}")
                    parseChosenIndex(raw, images.size)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                0
            }.coerceIn(0, images.lastIndex)
        }

    // ---- request ----

    private fun buildRequestBody(transcript: String?, images: List<ByteArray>): JSONObject {
        val subject = transcript?.takeIf { it.isNotBlank() } ?: "the object the technician is pointing out"
        val input = JSONArray()
        input.put(
            textBlock(
                "These are candidate photo frames captured by smart glasses at the moment a technician " +
                    "said: \"$subject\". They are labelled Frame 0 to Frame ${images.lastIndex}, in order.\n",
            ),
        )
        val criteria = JSONObject()
        images.forEachIndexed { i, bytes ->
            input.put(textBlock("\nFrame $i:\n"))
            input.put(imageBlock(bytes))
            criteria.put("frame_$i", "The photo labelled Frame $i.")
        }

        val question = JSONObject()
            .put("type", "choice")
            .put(
                "instructions",
                "Which single frame most clearly and completely shows \"$subject\"? Pick the frame where " +
                    "that specific object is actually in view, in focus, and well framed — it may be small, " +
                    "off-centre or partly hidden, so do NOT just pick the sharpest frame if it shows something else.",
            )
            .put("criteria", criteria)

        return JSONObject()
            .put("model", model)
            .put("input", input)
            .put("questions", JSONObject().put(QUESTION_KEY, question))
    }

    private fun textBlock(text: String): JSONObject =
        JSONObject().put("type", "text").put("text", text)

    private fun imageBlock(bytes: ByteArray): JSONObject =
        JSONObject()
            .put("type", "image")
            .put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
            .put("mime_type", "image/jpeg")
            .put("resolution", "high")

    // ---- response ----

    /** Parse answers.<key>.choice ("frame_2") into an index, bounded to the frames we sent. */
    private fun parseChosenIndex(body: String, count: Int): Int {
        val choice = JSONObject(body)
            .optJSONObject("answers")
            ?.optJSONObject(QUESTION_KEY)
            ?.optString("choice")
            .orEmpty()
        val idx = choice.removePrefix("frame_").toIntOrNull() ?: return 0
        return idx.coerceIn(0, (count - 1).coerceAtLeast(0))
    }

    companion object {
        const val DEFAULT_MODEL = "gemini-decision-1"
        private const val QUESTION_KEY = "best_frame"
        private val JSON = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
