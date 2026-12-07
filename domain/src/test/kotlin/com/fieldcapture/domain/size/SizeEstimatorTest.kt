package com.fieldcapture.domain.size

import kotlin.math.abs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SizeEstimatorTest {

    private val estimator = SizeEstimator()

    @Test
    fun `simple 90-degree FOV at 1m gives the hand-computed area`() {
        // fovH=fovV=90° -> tan(45°)=1 -> visible frame = (2*1*1) x (2*1*1) = 2m x 2m = 4 m^2.
        // coverage 0.5 -> 2 m^2 -> 2 * 10.7639 = 21.528 ft^2.
        val est = estimator.estimateAreaSqft(
            coverage = 0.5,
            distanceM = 1.0,
            fovHorizontalDeg = 90.0,
            fovVerticalDeg = 90.0,
        )
        assertEquals(21.528, est, 0.01)
    }

    @Test
    fun `area scales with the square of assumed distance`() {
        val near = estimator.estimateAreaSqft(0.3, 1.5, 82.0, 52.0)
        val far = estimator.estimateAreaSqft(0.3, 3.0, 82.0, 52.0)
        // doubling the assumed distance quadruples the estimated area
        assertEquals(4.0, far / near, 0.0001)
    }

    @Test
    fun `round trips a known subject back to its true area at the true distance`() {
        // A 1.2m x 0.8m stain (0.96 m^2) seen at 2.0m through an 82x52 deg camera.
        val d = 2.0
        val frameW = 2 * d * Math.tan(Math.toRadians(82.0 / 2))
        val frameH = 2 * d * Math.tan(Math.toRadians(52.0 / 2))
        val coverage = 0.96 / (frameW * frameH)
        val est = estimator.estimateAreaSqft(coverage, d, 82.0, 52.0)
        val expectedSqft = 0.96 * 10.7639
        assertTrue(abs(est - expectedSqft) < 0.01, "expected ~$expectedSqft ft^2, got $est")
    }

    @Test
    fun `distance error propagates quadratically as a reported sensitivity`() {
        // The dominant error of monocular sizing is the assumed working distance.
        // Tech is actually at 1.5m but the app assumes 1.8m -> overestimate by (1.8/1.5)^2 = 1.44x.
        val factor = estimator.distanceErrorFactor(assumedDistanceM = 1.8, actualDistanceM = 1.5)
        assertEquals(1.44, factor, 0.0001)
    }

    @Test
    fun `rejects non-physical inputs`() {
        val bad = estimator.estimateAreaSqft(coverage = 0.0, distanceM = 1.5, fovHorizontalDeg = 82.0, fovVerticalDeg = 52.0)
        assertEquals(0.0, bad, 0.0)
    }
}
