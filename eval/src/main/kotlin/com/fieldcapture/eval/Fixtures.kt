package com.fieldcapture.eval

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One labelled frame: an image file plus whether a human considers it usable (for gate calibration). */
@Serializable
data class FixtureFrame(val file: String, val usable: Boolean = true)

/**
 * One labelled scene — a single subject under one lighting condition. [expected] holds the
 * ground-truth field values the VLM should recover; [lighting] ("normal"/"low") lets the
 * harness report low-light accuracy separately.
 */
@Serializable
data class FixtureScene(
    val id: String,
    val intent: String? = null,
    val transcript: String? = null,
    val lighting: String = "normal",
    val expected: Map<String, String> = emptyMap(),
    val frames: List<FixtureFrame> = emptyList(),
)

@Serializable
data class FixtureManifest(val scenes: List<FixtureScene> = emptyList())

/** Loads the labelled fixture set from `<dir>/manifest.json`. */
object Fixtures {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(dir: File): FixtureManifest {
        val manifest = File(dir, "manifest.json")
        require(manifest.exists()) { "no fixture manifest at ${manifest.path}" }
        return json.decodeFromString(FixtureManifest.serializer(), manifest.readText())
    }
}
