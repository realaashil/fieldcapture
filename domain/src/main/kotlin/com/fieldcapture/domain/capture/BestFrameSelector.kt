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

/**
 * The frames kept for a capture.
 * - [retakeNeeded] is true only when there was nothing to capture at all (an empty window).
 * - [belowBar] is true when frames existed but none cleared the quality gate: we still keep the
 *   best available (field reality — you can't always re-shoot), but the record must say so.
 * - [reason] carries the gate's cue (e.g. "too blurry — hold steady") whenever [belowBar] or
 *   [retakeNeeded]; null on a clean capture.
 */
data class Selection<T>(
    val chosen: List<FrameCandidate<T>>,
    val retakeNeeded: Boolean,
    val reason: String?,
    val belowBar: Boolean = false,
)

/**
 * Collapses a capture window's worth of frames into at most [maxFrames] kept frames, balancing
 * quality with coverage across the window — a large object (long nameplate, wide wall) can span
 * several frames, so we don't just keep the sharpest near-duplicates of one instant.
 *
 * It never discards the tech's only evidence: if frames exist it always returns the best available,
 * preferring gate-passing frames but falling back to the best below-bar frames (flagged [belowBar])
 * when none pass. Only a truly empty window asks for a retake.
 */
class BestFrameSelector(private val maxFrames: Int = 3) {

    fun <T> select(candidates: List<FrameCandidate<T>>): Selection<T> {
        if (candidates.isEmpty()) {
            return Selection(emptyList(), retakeNeeded = true, reason = "no frames captured — retake", belowBar = false)
        }

        val passing = candidates.filter { it.report.passed }
        val belowBar = passing.isEmpty()
        val pool = if (belowBar) candidates else passing

        val chosen: List<FrameCandidate<T>> = if (pool.size <= maxFrames) {
            pool
        } else {
            coverageAwarePick(pool)
        }

        val reason = if (belowBar) {
            candidates.maxByOrNull { it.report.score }?.report?.reason ?: "low-quality frame — best available"
        } else {
            null
        }

        return Selection(chosen.sortedByDescending { it.report.score }, retakeNeeded = false, reason = reason, belowBar = belowBar)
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
