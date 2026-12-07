package com.fieldcapture.eval

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ThresholdCalibratorTest {

    @Test
    fun `finds a blur threshold that separates usable from unusable`() {
        val samples =
            List(3) { LabeledMetric(brightness = 120.0, blur = 500.0, framing = 0.8, usable = true) } +
                List(3) { LabeledMetric(brightness = 120.0, blur = 50.0, framing = 0.8, usable = false) }

        val cal = ThresholdCalibrator.calibrate(samples)

        assertEquals(1.0, cal.balancedAccuracy, 1e-9)
        assertTrue(cal.thresholds.minBlur > 50.0 && cal.thresholds.minBlur <= 500.0) {
            "minBlur ${cal.thresholds.minBlur} should sit between the two clusters"
        }
    }

    @Test
    fun `finds a brightness floor that rejects dark frames`() {
        val samples =
            List(4) { LabeledMetric(brightness = 130.0, blur = 400.0, framing = 0.8, usable = true) } +
                List(4) { LabeledMetric(brightness = 15.0, blur = 400.0, framing = 0.8, usable = false) }

        val cal = ThresholdCalibrator.calibrate(samples)

        assertEquals(1.0, cal.balancedAccuracy, 1e-9)
        assertTrue(cal.thresholds.minBrightness > 15.0 && cal.thresholds.minBrightness <= 130.0)
    }

    @Test
    fun `reports pass rates for each class`() {
        val samples =
            List(2) { LabeledMetric(120.0, 500.0, 0.8, usable = true) } +
                List(2) { LabeledMetric(120.0, 50.0, 0.8, usable = false) }
        val cal = ThresholdCalibrator.calibrate(samples)
        assertEquals(1.0, cal.passRateUsable, 1e-9)
        assertEquals(0.0, cal.passRateUnusable, 1e-9)
    }
}
