package com.fieldcapture.app.extract

// GeminiExtractor - the real cloud VLM path.
//
// Sends the best captured JPEG frames to Google's Gemini Flash (generateContent, structured
// JSON output) and maps the response into generic :domain CapturedObjects. Open extraction: the
// model names each object itself and fills whatever scored fields it can read off the frames, so
// there is no fixed nameplate/damage/note schema. Uses OkHttp + org.json (both already on the
// Android classpath) so no serialization plugin is needed in :app.

import android.util.Base64
import com.fieldcapture.domain.extract.CaptureExtraction
import com.fieldcapture.domain.extract.CapturedObject
import com.fieldcapture.domain.extract.ExtractionRequest
import com.fieldcapture.domain.extract.Extractor
import com.fieldcapture.domain.extract.Scored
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

class GeminiExtractor(
    private val apiKey: String,
    private val model: String = DEFAULT_MODEL,
    private val client: OkHttpClient = defaultClient(),
) : Extractor {

    override suspend fun extract(request: ExtractionRequest): CaptureExtraction =
        withContext(Dispatchers.IO) {
            require(apiKey.isNotBlank()) {
                "No Gemini API key — add gemini_api_key=<key> to local.properties and rebuild."
            }
            require(request.images.isNotEmpty()) { "No frames to extract from." }

            val http = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .addHeader("x-goog-api-key", apiKey)
                .post(buildRequestBody(request).toString().toRequestBody(JSON))
                .build()

            client.newCall(http).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("Gemini ${resp.code}: ${errorMessage(raw)}")
                CaptureExtraction(parseObjects(extractJsonText(raw)))
            }
        }

    // ---- request ----

    private fun buildRequestBody(request: ExtractionRequest): JSONObject {
        val parts = JSONArray().put(JSONObject().put("text", prompt(request)))
        for (image in request.images) {
            parts.put(
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", "image/jpeg")
                        .put("data", Base64.encodeToString(image, Base64.NO_WRAP)),
                ),
            )
        }
        val generationConfig = JSONObject()
            .put("responseMimeType", "application/json")
            .put("responseSchema", responseSchema())
            .put("temperature", 0.0)
        return JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            .put("generationConfig", generationConfig)
    }

    private fun prompt(request: ExtractionRequest): String = buildString {
        append("You are a restoration-estimating field assistant. ")
        append("The attached ${request.images.size} image(s) are frames of the SAME subject, ")
        append("captured hands-free on smart glasses during a property walk-through. ")
        val spoken = request.transcript?.takeIf { it.isNotBlank() }
        if (spoken != null) {
            append("At this moment the technician is pointing out: \"").append(spoken).append("\". ")
            append("That is the subject of this capture. Return it as the FIRST object, and name it to ")
            append("match what they said — look carefully for it: it may be small, off-centre, partially ")
            append("visible, or not the largest thing in the frame (e.g. a hanger in front of a window is ")
            append("the hanger, not the window). ")
            append("Only add another object if it is clearly part of the same finding; do NOT catalogue ")
            append("unrelated background items that the technician did not mention. ")
        } else {
            append("Identify every distinct object, equipment nameplate, surface, or area of damage that is visible. ")
        }
        append("For each object: name it in plain words, give a short category, and extract any field that is ")
        append("readable or clearly inferable, each with a calibrated confidence in [0,1]. ")
        append("Prefer these field keys when they apply: make, model, serial, manufacture_date, room, surface, ")
        append("damage_type, rough_size_sqft, text; you may add other snake_case keys. ")
        append("Read text off nameplates exactly as printed. ")
        append("Reconcile fields across the frames. If nothing is identifiable, return an empty objects array. ")
        append("Respond with ONLY the JSON described by the schema.")
    }

    /** OpenAPI-subset schema: { objects: [ { name, name_confidence, category?, fields: [ {key,value,confidence} ] } ] }. */
    private fun responseSchema(): JSONObject {
        fun str() = JSONObject().put("type", "STRING")
        fun num() = JSONObject().put("type", "NUMBER")
        val fieldItem = JSONObject()
            .put("type", "OBJECT")
            .put(
                "properties",
                JSONObject()
                    .put("key", str())
                    .put("value", str())
                    .put("confidence", num()),
            )
            .put("required", JSONArray().put("key").put("value").put("confidence"))
        val objectItem = JSONObject()
            .put("type", "OBJECT")
            .put(
                "properties",
                JSONObject()
                    .put("name", str())
                    .put("name_confidence", num())
                    .put("category", str())
                    .put("category_confidence", num())
                    .put("fields", JSONObject().put("type", "ARRAY").put("items", fieldItem)),
            )
            .put("required", JSONArray().put("name").put("name_confidence"))
        return JSONObject()
            .put("type", "OBJECT")
            .put(
                "properties",
                JSONObject().put("objects", JSONObject().put("type", "ARRAY").put("items", objectItem)),
            )
            .put("required", JSONArray().put("objects"))
    }

    // ---- response ----

    private fun extractJsonText(responseBody: String): String {
        val candidates = runCatching { JSONObject(responseBody).optJSONArray("candidates") }.getOrNull()
            ?: return "{}"
        if (candidates.length() == 0) return "{}"
        val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts")
            ?: return "{}"
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.optJSONObject(i)?.optString("text").orEmpty())
        return cleanJson(sb.toString())
    }

    /** Strip accidental ```json fences and anything outside the outermost JSON object. */
    private fun cleanJson(text: String): String {
        val t = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = t.indexOf('{')
        val end = t.lastIndexOf('}')
        return if (start in 0 until end) t.substring(start, end + 1) else "{}"
    }

    private fun parseObjects(json: String): List<CapturedObject> {
        val arr = runCatching { JSONObject(json).optJSONArray("objects") }.getOrNull() ?: return emptyList()
        val out = ArrayList<CapturedObject>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name").trim()
            if (name.isEmpty()) continue
            val nameConf = o.optDouble("name_confidence", 0.0).coerceIn(0.0, 1.0)
            val category = o.optString("category").trim().takeIf { it.isNotEmpty() }
            val catConf = o.optDouble("category_confidence", nameConf).coerceIn(0.0, 1.0)

            val fields = LinkedHashMap<String, Scored<String>>()
            o.optJSONArray("fields")?.let { fa ->
                for (j in 0 until fa.length()) {
                    val f = fa.optJSONObject(j) ?: continue
                    val key = f.optString("key").trim().lowercase().replace(' ', '_')
                    val value = f.optString("value").trim()
                    if (key.isEmpty() || value.isEmpty()) continue
                    fields[key] = Scored(value, f.optDouble("confidence", 0.5).coerceIn(0.0, 1.0))
                }
            }
            out += CapturedObject(
                name = Scored(name, nameConf),
                category = category?.let { Scored(it, catConf) },
                fields = fields,
            )
        }
        return out
    }

    private fun errorMessage(body: String): String =
        runCatching { JSONObject(body).getJSONObject("error").getString("message") }
            .getOrElse { body.take(200).ifBlank { "request failed" } }

    companion object {
        const val DEFAULT_MODEL = "gemini-2.5-flash"
        private val JSON = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
