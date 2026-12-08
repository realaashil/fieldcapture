package com.fieldcapture.domain.capture

import com.fieldcapture.domain.quality.GrayFrame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FrameWindowTest {

    private fun frame(id: String, timeUs: Long) =
        RawFrame(id = id, timeUs = timeUs, gray = GrayFrame(1, 1, ByteArray(1)))

    @Test
    fun `keeps only frames whose pts is within the window, boundaries inclusive`() {
        val frames = listOf(
            frame("a", 8_000_000),  // 8.0s  — out (below)
            frame("b", 9_000_000),  // 9.0s  — edge, in
            frame("c", 10_000_000), // 10.0s — center, in
            frame("d", 11_000_000), // 11.0s — edge, in
            frame("e", 11_500_000), // 11.5s — out (above)
        )
        val within = framesWithin(frames, centerUs = 10_000_000, halfWindowUs = 1_000_000)
        assertEquals(listOf("b", "c", "d"), within.map { it.id })
    }

    @Test
    fun `returns empty when no frame falls in the window`() {
        val frames = listOf(frame("a", 0), frame("b", 1_000_000))
        assertEquals(emptyList<String>(), framesWithin(frames, centerUs = 20_000_000, halfWindowUs = 500_000).map { it.id })
    }
}
