package com.fieldcapture.domain.size

import kotlin.math.tan

/**
 * Size-without-depth (stretch): estimate the real-world area of a damaged region from a **single**
 * camera frame, using the pinhole model — no depth sensor, no second view.
 *
 * At working distance `d`, a camera with horizontal/vertical fields of view `fovH`/`fovV` sees a
 * rectangle of world size `(2·d·tan(fovH/2)) × (2·d·tan(fovV/2))`. A subject that fills fraction
 * `coverage` of the frame therefore spans `coverage` of that area. We report square feet.
 *
 * **This is deliberately approximate, and we report it that way.** The dominant error source is the
 * *assumed* working distance: area scales with distance **squared** ([distanceErrorFactor]), so a
 * 20% distance error is a ~44% area error. On real glasses the honest fixes are a depth/IMU hint or
 * a reference object of known size in frame; until then this is a cross-check on the VLM's
 * `rough_size`, not a tape measure.
 */
class SizeEstimator(
    /** Default working distance (m) assumed when the tech doesn't provide one. */
    val defaultDistanceM: Double = 1.5,
    /** Default camera fields of view (deg) — placeholder until confirmed on real glasses. */
    val defaultFovHorizontalDeg: Double = 82.0,
    val defaultFovVerticalDeg: Double = 52.0,
) {
    private val sqftPerSqm = 10.7639

    /**
     * Estimated subject area in square feet. [coverage] is the subject's share of the frame area
     * (0..1), typically from the quality gate's framing/coverage metric on the best frame.
     * Returns 0 for non-physical inputs.
     */
    fun estimateAreaSqft(
        coverage: Double,
        distanceM: Double = defaultDistanceM,
        fovHorizontalDeg: Double = defaultFovHorizontalDeg,
        fovVerticalDeg: Double = defaultFovVerticalDeg,
    ): Double {
        if (coverage <= 0.0 || distanceM <= 0.0 || fovHorizontalDeg <= 0.0 || fovVerticalDeg <= 0.0) return 0.0
        val frameWidthM = 2 * distanceM * tan(Math.toRadians(fovHorizontalDeg / 2))
        val frameHeightM = 2 * distanceM * tan(Math.toRadians(fovVerticalDeg / 2))
        val subjectSqm = coverage.coerceIn(0.0, 1.0) * frameWidthM * frameHeightM
        return subjectSqm * sqftPerSqm
    }

    /**
     * How far off the area estimate is when the assumed distance is wrong: `(assumed/actual)^2`.
     * 1.0 is exact; >1 overestimates. Surfaced so the error is stated, not hidden.
     */
    fun distanceErrorFactor(assumedDistanceM: Double, actualDistanceM: Double): Double {
        if (actualDistanceM <= 0.0) return Double.NaN
        val r = assumedDistanceM / actualDistanceM
        return r * r
    }
}
