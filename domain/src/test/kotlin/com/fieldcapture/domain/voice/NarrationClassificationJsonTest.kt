package com.fieldcapture.domain.voice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Parses the classifier's JSON verdict (which narration utterances are worth a capture) into the
 * set of kept indices. Pure mapping of the wire shape — the LLM call itself lives in :app.
 */
class NarrationClassificationJsonTest {

    @Test
    fun `keeps only the indices the classifier marked capture-worthy`() {
        val json = """
            {"items":[
              {"index":0,"capture":true},
              {"index":1,"capture":false},
              {"index":2,"capture":true},
              {"index":3,"capture":false}
            ]}
        """.trimIndent()
        assertEquals(setOf(0, 2), NarrationClassificationJson.keptIndices(json))
    }

    @Test
    fun `ignores unknown fields the model adds`() {
        val json = """{"items":[{"index":0,"capture":true,"reason":"a sink with damage"}]}"""
        assertEquals(setOf(0), NarrationClassificationJson.keptIndices(json))
    }

    @Test
    fun `a malformed or empty body keeps nothing rather than throwing`() {
        assertEquals(emptySet<Int>(), NarrationClassificationJson.keptIndices("{}"))
        assertEquals(emptySet<Int>(), NarrationClassificationJson.keptIndices("not json at all"))
        assertEquals(emptySet<Int>(), NarrationClassificationJson.keptIndices(""))
    }
}
