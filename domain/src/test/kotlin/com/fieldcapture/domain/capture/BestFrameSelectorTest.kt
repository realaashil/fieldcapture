package com.fieldcapture.domain.capture

import com.fieldcapture.domain.quality.QualityReport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BestFrameSelectorTest {

    private val selector = BestFrameSelector(maxFrames = 3)

    private fun candidate(id: String, timeUs: Long, score: Double, passed: Boolean = true) =
        FrameCandidate(
            item = id,
            timeUs = timeUs,
            report = QualityReport(
                brightness = 130.0, blur = 500.0, framing = 0.8,
                score = score, passed = passed, reason = if (passed) null else "too blurry",
            ),
        )

    @Test
    fun `returns all passing frames when there are fewer than the max`() {
        val sel = selector.select(listOf(candidate("a", 0, 0.9), candidate("b", 10, 0.8)))
        assertFalse(sel.retakeNeeded)
        assertEquals(setOf("a", "b"), sel.chosen.map { it.item }.toSet())
    }

    @Test
    fun `captures the best available frame, flagged below the quality bar, when none pass`() {
        // The tech's only evidence must not be thrown away: keep the best of a bad window,
        // but mark it belowBar + carry the gate's cue so the record is honest.
        val sel = selector.select(
            listOf(
                candidate("a", 0, 0.3, passed = false),
                candidate("b", 10, 0.2, passed = false),
            ),
        )
        assertFalse(sel.retakeNeeded, "a non-empty window should still yield a capture")
        assertTrue(sel.belowBar, "a window with no passing frame is below the quality bar")
        assertEquals(listOf("a", "b"), sel.chosen.map { it.item }, "keeps the best-available frames, best score first")
        assertTrue(sel.reason!!.contains("blur", ignoreCase = true))
    }

    @Test
    fun `asks for a retake only when there are no frames at all`() {
        val sel = selector.select(emptyList<FrameCandidate<String>>())
        assertTrue(sel.retakeNeeded)
        assertTrue(sel.chosen.isEmpty())
        assertFalse(sel.belowBar)
    }

    @Test
    fun `passing frames are not flagged below the bar`() {
        val sel = selector.select(listOf(candidate("a", 0, 0.9), candidate("b", 10, 0.8)))
        assertFalse(sel.belowBar)
    }

    @Test
    fun `never returns more than the max number of frames`() {
        val many = (0 until 10).map { candidate("f$it", it * 10L, 0.5 + it * 0.01) }
        assertEquals(3, selector.select(many).chosen.size)
    }

    @Test
    fun `spreads picks across the capture window instead of taking only the sharpest cluster`() {
        // Three high-score frames clustered at the start, one lower-score frame at the end.
        // Pure top-3-by-score would miss the late frame; coverage selection must include it,
        // because a large object can span the window.
        val candidates = listOf(
            candidate("early1", 0, 0.95),
            candidate("early2", 1, 0.94),
            candidate("early3", 2, 0.93),
            candidate("late", 100, 0.60),
        )
        val chosen = selector.select(candidates).chosen.map { it.item }
        assertTrue("late" in chosen, "coverage selection should include the late frame: $chosen")
    }

    @Test
    fun `within a region prefers the higher-scoring frame`() {
        val candidates = listOf(
            candidate("lowEarly", 0, 0.70),
            candidate("highEarly", 1, 0.95),
            candidate("mid", 50, 0.80),
            candidate("late", 100, 0.75),
        )
        val chosen = selector.select(candidates).chosen.map { it.item }
        assertTrue("highEarly" in chosen && "lowEarly" !in chosen, "chosen=$chosen")
    }

    @Test
    fun `chosen frames are ordered best score first`() {
        val sel = selector.select(
            listOf(candidate("a", 0, 0.7), candidate("b", 50, 0.95), candidate("c", 100, 0.8)),
        )
        assertEquals(listOf("b", "c", "a"), sel.chosen.map { it.item })
    }
}
