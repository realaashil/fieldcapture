package com.fieldcapture.domain.queue

import com.fieldcapture.domain.capture.CaptureOutcome
import com.fieldcapture.domain.capture.CapturePipeline
import com.fieldcapture.domain.job.FrameEvidence

/**
 * Drains a [CaptureQueue] through the network half of the [CapturePipeline]. Each queued
 * capture is extracted and removed **only after** extraction succeeds, so a failure (still
 * offline, API error) leaves it — and everything after it — safely in the queue to retry.
 * This is what makes the offline path lose nothing.
 */
class QueueProcessor(
    private val queue: CaptureQueue,
    private val pipeline: CapturePipeline,
) {
    /** Process queued captures oldest-first until one fails. Returns the ones that succeeded. */
    suspend fun drain(onEach: (CaptureOutcome.Captured, ByteArray?) -> Unit = { _, _ -> }): List<CaptureOutcome.Captured> {
        val done = mutableListOf<CaptureOutcome.Captured>()
        for (p in queue.pending()) {
            val images = queue.frames(p)
            val evidence = p.evidence.ifEmpty {
                p.frameFiles.indices.map { FrameEvidence("f$it", 0L, 0.0) }
            }
            val captured = try {
                pipeline.finish(p.intent ?: p.transcript, p.transcript, images, evidence, p.belowQualityBar, p.qualityNote)
            } catch (e: Exception) {
                break // keep this and the rest queued; caller retries later
            }
            queue.remove(p.id)
            done += captured
            val primaryImage = images.getOrNull(captured.evidenceImageIndex) ?: images.firstOrNull()
            onEach(captured, primaryImage)
        }
        return done
    }
}
