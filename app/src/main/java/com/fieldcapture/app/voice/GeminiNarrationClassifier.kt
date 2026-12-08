package com.fieldcapture.app.voice

// GeminiNarrationClassifier - decides which lines of natural walk-through narration are worth a
// capture. A real field tech narrates plainly ("this sink needs some cleaning", "windows are
// fine") rather than in a rigid command grammar; this hands those lines to Gemini once and gets
// back, per line, whether it describes an object or condition a tech would photograph. The verdict
// is parsed by the pure :domain NarrationClassificationJson; the kept lines become timed captures
// whose own words are the extractor's context. Text-only generateContent (no images), so it is a
// cheap single call. Uses OkHttp + org.json, already on the Android classpath.

import com.fieldcapture.domain.voice.NarrationClassificationJson
import com.fieldcapture.domain.voice.TranscriptUtterance
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class GeminiNarrationClassifier(
    private val apiKey: String,
    private val model: String = "gemini-2.5-flash",
    private val client: OkHttpClient = defaultClient(),
) {

    val available: Boolean get() = apiKey.isNotBlank()

    /**
     * Returns the indices (into [candidates]) the model judged capture-worthy. On any failure it
     * throws [IOException]; the caller decides the fallback (replay the explicit commands only).
     */
    suspend fun keptIndices(candidates: List<TranscriptUtterance>): Set<Int> =
        withContext(Dispatchers.IO) {
            require(apiKey.isNotBlank()) {
                "No Gemini API key — add gemini_api_key=<key> to local.properties and rebuild."
            }
            if (candidates.isEmpty()) return@withContext emptySet()

            val http = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .addHeader("x-goog-api-key", apiKey)
                .post(buildRequestBody(candidates).toString().toRequestBody(JSON))
                .build()

            client.newCall(http).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("Gemini ${resp.code}: ${errorMessage(raw)}")
                NarrationClassificationJson.keptIndices(extractJsonText(raw))
            }
        }

    private fun buildRequestBody(candidates: List<TranscriptUtterance>): JSONObject {
        val parts = JSONArray().put(JSONObject().put("text", prompt(candidates)))
        val generationConfig = JSONObject()
            .put("responseMimeType", "application/json")
            .put("responseSchema", responseSchema())
            .put("temperature", 0.0)
        return JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            .put("generationConfig", generationConfig)
    }

    private fun prompt(candidates: List<TranscriptUtterance>): String = buildString {
        append("You are triaging a restoration field technician's spoken walk-through of a property. ")
        append("Below are numbered lines they said aloud while looking around. ")
        append("For EACH line decide whether it draws attention to a specific object, fixture, appliance, ")
        append("piece of furniture, or surface worth a photo for the record (capture=true) — whether the ")
        append("tech is flagging a problem OR just noting its condition (new, fine, dirty, loose, damaged). ")
        append("Names may be regional or non-English: e.g. \"almari\"/\"almirah\" = wardrobe, \"nal\" = tap. ")
        append("Only mark capture=false for lines that name no object at all: greetings, navigation, or ")
        append("filler. Examples: \"this sink needs some cleaning\" -> true; \"a hanger needs a screw\" -> true; ")
        append("\"this almari is brand new\" -> true; \"windows are fine\" -> true (documents the windows); ")
        append("\"brand new\" -> false (no object); \"okay let's head upstairs\" -> false. ")
        append("Return one item per line, echoing its index. Respond with ONLY the JSON in the schema.\n\n")
        candidates.forEachIndexed { i, u -> append(i).append(": ").append(u.text.trim()).append('\n') }
    }

    /** { items: [ { index: INTEGER, capture: BOOLEAN } ] } */
    private fun responseSchema(): JSONObject {
        val item = JSONObject()
            .put("type", "OBJECT")
            .put(
                "properties",
                JSONObject()
                    .put("index", JSONObject().put("type", "INTEGER"))
                    .put("capture", JSONObject().put("type", "BOOLEAN")),
            )
            .put("required", JSONArray().put("index").put("capture"))
        return JSONObject()
            .put("type", "OBJECT")
            .put("properties", JSONObject().put("items", JSONObject().put("type", "ARRAY").put("items", item)))
            .put("required", JSONArray().put("items"))
    }

    private fun extractJsonText(responseBody: String): String {
        val candidates = runCatching { JSONObject(responseBody).optJSONArray("candidates") }.getOrNull()
            ?: return "{}"
        if (candidates.length() == 0) return "{}"
        val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts") ?: return "{}"
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.optJSONObject(i)?.optString("text").orEmpty())
        val t = sb.toString().trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = t.indexOf('{')
        val end = t.lastIndexOf('}')
        return if (start in 0 until end) t.substring(start, end + 1) else "{}"
    }

    private fun errorMessage(body: String): String =
        runCatching { JSONObject(body).getJSONObject("error").getString("message") }
            .getOrElse { body.take(200).ifBlank { "request failed" } }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
