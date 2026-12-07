package com.fieldcapture.domain.quality

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QualityGateTest {

    private val gate = QualityGate(
        QualityThresholds(
            minBrightness = 45.0,
            maxBrightness = 245.0,
            minBlur = 100.0,
            minFraming = 0.35,
        ),
    )

    @Test
    fun `a bright, sharp, well-framed frame passes with no reason`() {
        val r = gate.evaluate(brightness = 130.0, blur = 500.0, framing = 0.8)
        assertTrue(r.passed)
        assertNull(r.reason)
        assertTrue(r.score > 0.8, "score was ${r.score}")
    }

    @Test
    fun `a dark frame fails and the reason mentions darkness`() {
        val r = gate.evaluate(brightness = 10.0, blur = 500.0, framing = 0.8)
        assertFalse(r.passed)
        assertTrue(r.reason!!.contains("dark", ignoreCase = true), "reason was ${r.reason}")
    }

    @Test
    fun `an overexposed frame fails and the reason mentions brightness`() {
        val r = gate.evaluate(brightness = 252.0, blur = 500.0, framing = 0.8)
        assertFalse(r.passed)
        assertTrue(r.reason!!.contains("bright", ignoreCase = true), "reason was ${r.reason}")
    }

    @Test
    fun `a blurry frame fails and the reason mentions blur`() {
        val r = gate.evaluate(brightness = 130.0, blur = 10.0, framing = 0.8)
        assertFalse(r.passed)
        assertTrue(r.reason!!.contains("blur", ignoreCase = true), "reason was ${r.reason}")
    }

    @Test
    fun `a poorly framed frame fails and the reason mentions framing`() {
        val r = gate.evaluate(brightness = 130.0, blur = 500.0, framing = 0.1)
        assertFalse(r.passed)
        assertTrue(r.reason!!.contains("frame", ignoreCase = true), "reason was ${r.reason}")
    }

    @Test
    fun `when several checks fail the reason is the most severe one`() {
        // blur sub-score 0 (far below), framing only mildly below min -> blur is worst
        val r = gate.evaluate(brightness = 130.0, blur = 0.0, framing = 0.30)
        assertFalse(r.passed)
        assertTrue(r.reason!!.contains("blur", ignoreCase = true), "reason was ${r.reason}")
    }

    @Test
    fun `composite score increases as sharpness improves`() {
        val worse = gate.evaluate(brightness = 130.0, blur = 150.0, framing = 0.8)
        val better = gate.evaluate(brightness = 130.0, blur = 400.0, framing = 0.8)
        assertTrue(better.score > worse.score, "expected ${better.score} > ${worse.score}")
    }

    @Test
    fun `assess flags an all-black frame as too dark`() {
        val black = GrayFrame(16, 16, ByteArray(16 * 16) { 0 })
        val r = gate.assess(black)
        assertFalse(r.passed)
        assertTrue(r.reason!!.contains("dark", ignoreCase = true), "reason was ${r.reason}")
    }
}
