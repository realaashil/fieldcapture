package com.fieldcapture.domain.capture

import com.fieldcapture.domain.quality.QualityReport

/**
 * One frame captured during a command window. [item] is the opaque frame payload
 * (the app supplies its own type), [timeUs] its presentation timestamp, [report]
 * its quality grade.
 */
data class FrameCandidate<T>(
    val item: T,
    val timeUs: Long,
    val report: QualityReport,
)

/** The frames kept for a capture, or a request to retake. */
data class Selection<T>(
    val chosen: List<FrameCandidate<T>>,
    val retakeNeeded: Boolean,
    val reason: String?,
)

/**
 * Collapses a capture window's worth of frames into at most [maxFrames] kept
 * frames, balancing quality with coverage across the window — a large object
 * (long nameplate, wide wall) can span several frames, so we don't just keep
 * the sharpest near-duplicates of one instant. If nothing passes the gate it
 * asks for a retake.
 */
class BestFrameSelector(private val maxFrames: Int = 3) {

    fun <T> select(candidates: List<FrameCandidate<T>>): Selection<T> {
        val passing = candidates.filter { it.report.passed }
        if (passing.isEmpty()) {
            val best = candidates.maxByOrNull { it.report.score }
            return Selection(emptyList(), retakeNeeded = true, reason = best?.report?.reason ?: "no usable frame — retake")
        }

        val chosen: List<FrameCandidate<T>> = if (passing.size <= maxFrames) {
            passing
        } else {
            coverageAwarePick(passing)
        }

        return Selection(chosen.sortedByDescending { it.report.score }, retakeNeeded = false, reason = null)
    }

    /**
     * Split the window into [maxFrames] equal time buckets and take the
     * highest-scoring passing frame from each; backfill any empty bucket with
     * the next-best unused frame. Gives temporal coverage first, quality within.
     */
    private fun <T> coverageAwarePick(passing: List<FrameCandidate<T>>): List<FrameCandidate<T>> {
        val minT = passing.minOf { it.timeUs }
        val maxT = passing.maxOf { it.timeUs }
        val span = (maxT - minT).coerceAtLeast(1)
        val used = BooleanArray(passing.size)
        val picked = mutableListOf<Int>()

        for (b in 0 until maxFrames) {
            val lo = minT + b * span / maxFrames
            val hi = minT + (b + 1) * span / maxFrames
            var bestIdx = -1
            var bestScore = Double.NEGATIVE_INFINITY
            for (i in passing.indices) {
                if (used[i]) continue
                val t = passing[i].timeUs
                val inBucket = if (b == maxFrames - 1) t in lo..hi else t in lo until hi
                if (inBucket && passing[i].report.score > bestScore) {
                    bestScore = passing[i].report.score
                    bestIdx = i
                }
            }
            if (bestIdx >= 0) {
                used[bestIdx] = true
                picked.add(bestIdx)
            }
        }

        if (picked.size < maxFrames) {
            passing.indices.asSequence()
                .filter { !used[it] }
                .sortedByDescending { passing[it].report.score }
                .take(maxFrames - picked.size)
                .forEach { picked.add(it) }
        }

        return picked.map { passing[it] }
    }
}
