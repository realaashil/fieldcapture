package com.fieldcapture.eval

import com.fieldcapture.domain.extract.CaptureExtraction
import com.fieldcapture.domain.extract.CapturedObject
import com.fieldcapture.domain.extract.ExtractionRequest
import com.fieldcapture.domain.extract.Extractor
import com.fieldcapture.domain.extract.Scored
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Real-extraction result plus the measurements the eval report needs. */
data class ExtractResult(
    val extraction: CaptureExtraction,
    val usage: TokenUsage,
    val latencyMs: Long,
    val rawResponse: String,
)

/**
 * The same real Gemini extractor as the app, but pure-JVM (java.net.http + kotlinx) so it
 * runs in the eval harness without Android. Mirrors the app prompt/schema so eval accuracy
 * reflects the shipped path. [extractTimed] also returns measured token usage + latency.
 */
class JvmGeminiExtractor(
    private val apiKey: String,
    private val model: String = "gemini-2.5-flash",
    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(15)).build(),
) : Extractor {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun extract(request: ExtractionRequest): CaptureExtraction = extractTimed(request).extraction

    fun extractTimed(request: ExtractionRequest): ExtractResult {
        require(apiKey.isNotBlank()) { "no Gemini API key" }
        require(request.images.isNotEmpty()) { "no frames to extract from" }

        val body = buildRequestBody(request).toString()
        val http = HttpRequest.newBuilder()
            .uri(URI.create("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"))
            .header("Content-Type", "application/json")
            .header("x-goog-api-key", apiKey)
            .timeout(Duration.ofSeconds(60))
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()

        val start = System.nanoTime()
        val resp = client.send(http, HttpResponse.BodyHandlers.ofString())
        val latencyMs = (System.nanoTime() - start) / 1_000_000
        val raw = resp.body().orEmpty()
        if (resp.statusCode() !in 200..299) error("Gemini ${resp.statusCode()}: ${errorMessage(raw)}")

        val root = json.parseToJsonElement(raw).jsonObject
        val objects = parseObjects(extractJsonText(root))
        return ExtractResult(CaptureExtraction(objects), usageOf(root), latencyMs, raw)
    }

    // ---- request ----

    private fun buildRequestBody(request: ExtractionRequest): JsonObject = buildJsonObject {
        putJsonArray("contents") {
            addJsonObject {
                putJsonArray("parts") {
                    addJsonObject { put("text", prompt(request)) }
                    for (image in request.images) {
                        addJsonObject {
                            putJsonObject("inline_data") {
                                put("mime_type", "image/jpeg")
                                put("data", Base64.getEncoder().encodeToString(image))
                            }
                        }
                    }
                }
            }
        }
        putJsonObject("generationConfig") {
            put("responseMimeType", "application/json")
            put("responseSchema", responseSchema())
            put("temperature", 0.0)
        }
    }

    private fun prompt(request: ExtractionRequest): String = buildString {
        append("You are a restoration-estimating field assistant. ")
        append("The attached ${request.images.size} image(s) are frames of the SAME subject, ")
        append("captured hands-free on smart glasses during a property walk-through. ")
        append("Identify every distinct object, equipment nameplate, surface, or area of damage that is visible. ")
        append("For each one: name it in plain words, give a short category, and extract any field that is ")
        append("readable or clearly inferable, each with a calibrated confidence in [0,1]. ")
        append("Prefer these field keys when they apply: make, model, serial, manufacture_date, room, surface, ")
        append("damage_type, rough_size_sqft, text; you may add other snake_case keys. ")
        append("Read text off nameplates exactly as printed. ")
        request.transcript?.takeIf { it.isNotBlank() }?.let {
            append("The technician said: \"").append(it).append("\" — treat it only as a hint for what matters. ")
        }
        append("Reconcile fields across the frames. If nothing is identifiable, return an empty objects array. ")
        append("Respond with ONLY the JSON described by the schema.")
    }

    private fun responseSchema(): JsonObject {
        fun str() = buildJsonObject { put("type", "STRING") }
        fun num() = buildJsonObject { put("type", "NUMBER") }
        val fieldItem = buildJsonObject {
            put("type", "OBJECT")
            putJsonObject("properties") {
                put("key", str()); put("value", str()); put("confidence", num())
            }
            putJsonArray("required") { add("key"); add("value"); add("confidence") }
        }
        val objectItem = buildJsonObject {
            put("type", "OBJECT")
            putJsonObject("properties") {
                put("name", str()); put("name_confidence", num())
                put("category", str()); put("category_confidence", num())
                putJsonObject("fields") { put("type", "ARRAY"); put("items", fieldItem) }
            }
            putJsonArray("required") { add("name"); add("name_confidence") }
        }
        return buildJsonObject {
            put("type", "OBJECT")
            putJsonObject("properties") {
                putJsonObject("objects") { put("type", "ARRAY"); put("items", objectItem) }
            }
            putJsonArray("required") { add("objects") }
        }
    }

    // ---- response ----

    private fun extractJsonText(root: JsonObject): String {
        val parts = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject?.get("parts")?.jsonArray ?: return "{}"
        val text = parts.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.content.orEmpty() }
        return cleanJson(text)
    }

    private fun cleanJson(text: String): String {
        val t = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = t.indexOf('{')
        val end = t.lastIndexOf('}')
        return if (start in 0 until end) t.substring(start, end + 1) else "{}"
    }

    private fun parseObjects(jsonText: String): List<CapturedObject> {
        val arr = runCatching { json.parseToJsonElement(jsonText).jsonObject["objects"]?.jsonArray }
            .getOrNull() ?: return emptyList()
        val out = ArrayList<CapturedObject>(arr.size)
        for (el in arr) {
            val o = el.jsonObject
            val name = o["name"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (name.isEmpty()) continue
            val nameConf = (o["name_confidence"]?.jsonPrimitive?.doubleOrNull ?: 0.0).coerceIn(0.0, 1.0)
            val category = o["category"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
            val catConf = (o["category_confidence"]?.jsonPrimitive?.doubleOrNull ?: nameConf).coerceIn(0.0, 1.0)

            val fields = LinkedHashMap<String, Scored<String>>()
            o["fields"]?.jsonArray?.forEach { fEl ->
                val f = fEl.jsonObject
                val key = f["key"]?.jsonPrimitive?.content?.trim()?.lowercase()?.replace(' ', '_').orEmpty()
                val value = f["value"]?.jsonPrimitive?.content?.trim().orEmpty()
                if (key.isNotEmpty() && value.isNotEmpty()) {
                    fields[key] = Scored(value, (f["confidence"]?.jsonPrimitive?.doubleOrNull ?: 0.5).coerceIn(0.0, 1.0))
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

    private fun usageOf(root: JsonObject): TokenUsage {
        val u = root["usageMetadata"]?.jsonObject ?: return TokenUsage(0, 0)
        val prompt = u["promptTokenCount"]?.jsonPrimitive?.int ?: 0
        val total = u["totalTokenCount"]?.jsonPrimitive?.int
        val candidates = u["candidatesTokenCount"]?.jsonPrimitive?.int ?: 0
        val output = if (total != null) (total - prompt).coerceAtLeast(candidates) else candidates
        return TokenUsage(prompt, output)
    }

    private fun errorMessage(body: String): String =
        runCatching { json.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content }
            .getOrNull() ?: body.take(200).ifBlank { "request failed" }
}
