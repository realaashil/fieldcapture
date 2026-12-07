package com.fieldcapture.eval

import com.fieldcapture.domain.quality.QualityThresholds

/** One labelled frame's measured metrics plus the human "is this frame usable?" label. */
data class LabeledMetric(
    val brightness: Double,
    val blur: Double,
    val framing: Double,
    val usable: Boolean,
)

/** The thresholds a sweep chose, and how well they separate the labelled set. */
data class Calibration(
    val thresholds: QualityThresholds,
    val balancedAccuracy: Double,
    val passRateUsable: Double,
    val passRateUnusable: Double,
)

/**
 * Chooses quality-gate thresholds from labelled frames instead of hand-tuning them.
 * Grid-searches the three minimum thresholds (brightness floor, blur floor, framing
 * floor) over candidate cut-points drawn from the data and keeps the combination with
 * the best balanced accuracy (mean of usable-pass rate and unusable-reject rate).
 * maxBrightness is held fixed — glare is rare in this set and better left as a constant.
 */
object ThresholdCalibrator {

    fun calibrate(
        samples: List<LabeledMetric>,
        maxBrightness: Double = QualityThresholds().maxBrightness,
    ): Calibration {
        require(samples.isNotEmpty()) { "need at least one labelled frame" }

        val brightCuts = cutPoints(samples.map { it.brightness })
        val blurCuts = cutPoints(samples.map { it.blur })
        val framingCuts = cutPoints(samples.map { it.framing })

        val usable = samples.filter { it.usable }
        val unusable = samples.filterNot { it.usable }

        var best: Calibration? = null
        for (mb in brightCuts) for (bl in blurCuts) for (fr in framingCuts) {
            fun pass(s: LabeledMetric) =
                s.brightness >= mb && s.brightness <= maxBrightness && s.blur >= bl && s.framing >= fr

            val tpr = if (usable.isEmpty()) 1.0 else usable.count { pass(it) }.toDouble() / usable.size
            val tnr = if (unusable.isEmpty()) 1.0 else unusable.count { !pass(it) }.toDouble() / unusable.size
            val balAcc = 0.5 * (tpr + tnr)

            // Prefer higher balanced accuracy; break ties toward looser (lower) thresholds.
            val better = best == null ||
                balAcc > best!!.balancedAccuracy + 1e-12 ||
                (kotlin.math.abs(balAcc - best!!.balancedAccuracy) <= 1e-12 &&
                    looseness(mb, bl, fr, samples) > looseness(best!!, samples))
            if (better) {
                best = Calibration(
                    thresholds = QualityThresholds(minBrightness = mb, maxBrightness = maxBrightness, minBlur = bl, minFraming = fr),
                    balancedAccuracy = balAcc,
                    passRateUsable = tpr,
                    passRateUnusable = if (unusable.isEmpty()) 0.0 else unusable.count { pass(it) }.toDouble() / unusable.size,
                )
            }
        }
        return best!!
    }

    /** Candidate cut-points: midpoints between sorted unique values, plus below-min and above-max sentinels. */
    private fun cutPoints(values: List<Double>): List<Double> {
        val sorted = values.distinct().sorted()
        if (sorted.isEmpty()) return listOf(0.0)
        val mids = sorted.zipWithNext { a, b -> (a + b) / 2.0 }
        return (listOf(sorted.first() - 1.0) + mids + listOf(sorted.last() + 1.0)).distinct()
    }

    // Looseness = how many samples the thresholds admit (prefer the most permissive gate among ties).
    private fun looseness(mb: Double, bl: Double, fr: Double, samples: List<LabeledMetric>): Int =
        samples.count { it.brightness >= mb && it.blur >= bl && it.framing >= fr }

    private fun looseness(c: Calibration, samples: List<LabeledMetric>): Int =
        looseness(c.thresholds.minBrightness, c.thresholds.minBlur, c.thresholds.minFraming, samples)
}
