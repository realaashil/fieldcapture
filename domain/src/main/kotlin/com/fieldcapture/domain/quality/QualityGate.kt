package com.fieldcapture.domain.quality

/** Hard pass/fail limits plus soft targets for the 0..1 sub-scores. */
data class QualityThresholds(
    val minBrightness: Double = 45.0,
    val maxBrightness: Double = 245.0,
    val minBlur: Double = 100.0,
    val minFraming: Double = 0.35,
    /** Laplacian variance at/above which sharpness scores a full 1.0. */
    val blurTarget: Double = 400.0,
    /** Coverage at/above which framing scores a full 1.0. */
    val framingTarget: Double = 0.70,
)

/** Result of grading one frame. [score] is a 0..1 composite used to rank frames. */
data class QualityReport(
    val brightness: Double,
    val blur: Double,
    val framing: Double,
    val score: Double,
    val passed: Boolean,
    val reason: String?,
)

/** Grades a frame against [thresholds]. */
class QualityGate(val thresholds: QualityThresholds = QualityThresholds()) {

    fun assess(frame: GrayFrame): QualityReport = evaluate(
        brightness = QualityMetrics.meanLuma(frame),
        blur = QualityMetrics.laplacianVariance(frame),
        framing = QualityMetrics.contentCoverage(frame),
    )

    fun evaluate(brightness: Double, blur: Double, framing: Double): QualityReport {
        val t = thresholds

        val brightnessScore = when {
            brightness < t.minBrightness -> (brightness / t.minBrightness).coerceIn(0.0, 1.0)
            brightness > t.maxBrightness ->
                ((255.0 - brightness) / (255.0 - t.maxBrightness)).coerceIn(0.0, 1.0)
            else -> 1.0
        }
        val blurScore = (blur / t.blurTarget).coerceIn(0.0, 1.0)
        val framingScore = (framing / t.framingTarget).coerceIn(0.0, 1.0)

        val score = 0.4 * blurScore + 0.3 * brightnessScore + 0.3 * framingScore

        val failures = buildList {
            if (brightness < t.minBrightness) add(brightnessScore to "too dark — add light")
            if (brightness > t.maxBrightness) add(brightnessScore to "too bright — reduce glare")
            if (blur < t.minBlur) add(blurScore to "too blurry — hold steady")
            if (framing < t.minFraming) {
                add(framingScore to "poorly framed — move closer to fill the frame")
            }
        }

        // Most severe failing check (lowest sub-score) becomes the retake cue.
        val reason = failures.minByOrNull { it.first }?.second
        return QualityReport(
            brightness = brightness,
            blur = blur,
            framing = framing,
            score = score,
            passed = failures.isEmpty(),
            reason = reason,
        )
    }
}
