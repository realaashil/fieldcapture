package com.fieldcapture.domain.quality

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Pure metrics over a single-channel (luma) frame. These are the signals the
 * on-device capture-quality gate uses: brightness, underexposure, sharpness,
 * and whether content sits in the centre of the frame.
 */
class QualityMetricsTest {

    private fun frame(w: Int, h: Int, fill: Int) =
        GrayFrame(w, h, ByteArray(w * h) { fill.toByte() })

    @Test
    fun `mean luma of an all-black frame is zero`() {
        assertEquals(0.0, QualityMetrics.meanLuma(frame(4, 4, 0)), 1e-9)
    }

    @Test
    fun `mean luma of an all-white frame is 255`() {
        assertEquals(255.0, QualityMetrics.meanLuma(frame(4, 4, 255)), 1e-9)
    }

    @Test
    fun `a flat frame has zero Laplacian variance (maximally blurry)`() {
        assertEquals(0.0, QualityMetrics.laplacianVariance(frame(8, 8, 128)), 1e-9)
    }

    @Test
    fun `a high-frequency checkerboard has large Laplacian variance (sharp)`() {
        val w = 8
        val h = 8
        val checker = GrayFrame(w, h, ByteArray(w * h) { i ->
            val x = i % w
            val y = i / w
            (if ((x + y) % 2 == 0) 0 else 255).toByte()
        })
        assertTrue(
            QualityMetrics.laplacianVariance(checker) > 1000.0,
            "checkerboard should be far sharper than a flat frame",
        )
    }

    @Test
    fun `content coverage of a flat frame is zero`() {
        assertEquals(0.0, QualityMetrics.contentCoverage(frame(16, 16, 128)), 1e-9)
    }

    @Test
    fun `content coverage of a fully textured frame is one`() {
        val w = 16
        val h = 16
        val checker = GrayFrame(w, h, ByteArray(w * h) { i ->
            val x = i % w
            val y = i / w
            (if ((x + y) % 2 == 0) 0 else 255).toByte()
        })
        assertEquals(1.0, QualityMetrics.contentCoverage(checker), 1e-9)
    }

    @Test
    fun `a small subject on an empty background has low but nonzero coverage`() {
        val w = 16
        val h = 16
        // black frame with a 4x4 white square near the centre
        val luma = ByteArray(w * h) { 0 }
        for (y in 6..9) for (x in 6..9) luma[y * w + x] = 255.toByte()
        val coverage = QualityMetrics.contentCoverage(GrayFrame(w, h, luma))
        assertTrue(coverage > 0.0 && coverage < 0.5, "small subject coverage was $coverage")
    }
}
