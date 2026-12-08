package com.fieldcapture.domain.voice

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Parses the narration classifier's JSON verdict into the set of utterance indices worth a capture.
 *
 * The classifier (a VLM/LLM in :app) is asked, for each ordinary-narration utterance, whether it
 * describes an object or condition a field tech would photograph. It replies with
 * `{"items":[{"index":0,"capture":true}, …]}`. This maps that reply to the kept indices. Pure —
 * no network, no Android; a malformed or empty body keeps nothing rather than throwing, so a flaky
 * model response can never crash the walk-through replay.
 */
object NarrationClassificationJson {

    @Serializable
    private data class Response(val items: List<Item> = emptyList())

    @Serializable
    private data class Item(val index: Int, val capture: Boolean = false)

    private val json = Json { ignoreUnknownKeys = true }

    fun keptIndices(responseJson: String): Set<Int> =
        runCatching {
            json.decodeFromString<Response>(responseJson)
                .items
                .filter { it.capture }
                .map { it.index }
                .toSet()
        }.getOrDefault(emptySet())
}
