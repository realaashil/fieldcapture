package com.fieldcapture.domain.capture

import com.fieldcapture.domain.extract.CapturedObject
import com.fieldcapture.domain.extract.MockExtractor
import com.fieldcapture.domain.extract.Scored
import com.fieldcapture.domain.job.JobRecord
import com.fieldcapture.domain.job.JobRecordJson
import com.fieldcapture.domain.quality.GrayFrame
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * End-to-end tests for the FieldCapture core loop: frames -> quality gate -> best-frame
 * selection -> extraction -> line items -> job record. No Android, no network.
 */
class CapturePipelineTest {

    // A high-contrast checkerboard: sharp edges (high Laplacian variance), full coverage,
    // mid brightness -> passes the quality gate.
    private fun sharp(w: Int = 64, h: Int = 64, block: Int = 8): GrayFrame {
        val luma = ByteArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val on = ((x / block) + (y / block)) % 2 == 0
            (if (on) 255 else 0).toByte()
        }
        return GrayFrame(w, h, luma)
    }

    // A flat frame: no edges -> fails the blur check -> retake.
    private fun flat(w: Int = 64, h: Int = 64, v: Int = 127): GrayFrame =
        GrayFrame(w, h, ByteArray(w * h) { v.toByte() })

    private fun frames(gray: GrayFrame, n: Int = 4): List<RawFrame> =
        (0 until n).map { i -> RawFrame(id = "f$i", timeUs = i * 100_000L, gray = gray) }

    private val waterDrywall = CapturedObject(
        name = Scored("north wall drywall", 0.90),
        fields = mapOf(
            "surface" to Scored("drywall", 0.92),
            "damage_type" to Scored("water", 0.88),
            "rough_size_sqft" to Scored("32", 0.70),
        ),
    )

    @Test
    fun `a passing capture produces objects, best-frame evidence and draft line items`() = runTest {
        val pipeline = CapturePipeline(extractor = MockExtractor.returning(waterDrywall))

        val outcome = pipeline.run("capture damage kitchen north wall", frames(sharp()))

        assertTrue(outcome is CaptureOutcome.Captured, "expected a capture, got $outcome")
        val captured = outcome as CaptureOutcome.Captured
        assertEquals(1, captured.capture.objects.size)
        assertTrue(captured.capture.evidence.isNotEmpty(), "expected best-frame evidence")
        assertTrue(
            captured.lineItems.any { it.code == "REMOVE_REPLACE_DRYWALL" },
            captured.lineItems.map { it.code }.toString(),
        )
        assertTrue(
            captured.lineItems.any { it.code == "ANTIMICROBIAL_TREATMENT" },
            captured.lineItems.map { it.code }.toString(),
        )
    }

    @Test
    fun `the whole capture serializes into a JSON job record`() = runTest {
        val pipeline = CapturePipeline(extractor = MockExtractor.returning(waterDrywall))
        val captured = pipeline.run("capture damage kitchen north wall", frames(sharp())) as CaptureOutcome.Captured

        val record = JobRecord(
            jobId = "job-001",
            createdAt = "2026-12-07T10:00:00Z",
            captures = listOf(captured.capture),
            lineItems = captured.lineItems,
        )
        val json = JobRecordJson.encode(record)

        assertTrue(json.contains("north wall drywall"), json)
        assertTrue(json.contains("REMOVE_REPLACE_DRYWALL"), json)
        assertTrue(json.contains("\"confidence\""), json)
    }

    @Test
    fun `an all-blurry window still captures the best available, flagged below the quality bar`() = runTest {
        val pipeline = CapturePipeline(extractor = MockExtractor.returning(waterDrywall))

        val outcome = pipeline.run("capture nameplate", frames(flat()))

        assertTrue(outcome is CaptureOutcome.Captured, "best-available should still capture, got $outcome")
        val captured = outcome as CaptureOutcome.Captured
        assertTrue(captured.capture.belowQualityBar, "a below-bar window must be flagged, not silently trusted")
        assertTrue(!captured.capture.qualityNote.isNullOrBlank(), "the gate's cue should ride along on the record")
        assertTrue(captured.capture.evidence.isNotEmpty(), "the best-available frame is still kept as evidence")
    }

    @Test
    fun `an empty window with no frames asks for a retake`() = runTest {
        val pipeline = CapturePipeline(extractor = MockExtractor.returning(waterDrywall))

        val outcome = pipeline.run("capture nameplate", emptyList())

        assertTrue(outcome is CaptureOutcome.Retake, "nothing to capture, so retake; got $outcome")
        assertTrue((outcome as CaptureOutcome.Retake).reason.isNotBlank())
    }

    @Test
    fun `the frame chooser's pick becomes the evidence image index`() = runTest {
        val chooser = object : FrameChooser {
            override suspend fun choose(transcript: String?, images: List<ByteArray>): Int = 2
        }
        val pipeline = CapturePipeline(
            extractor = MockExtractor.returning(waterDrywall),
            frameChooser = chooser,
        )

        val captured = pipeline.run("capture nameplate", frames(sharp(), n = 4)) as CaptureOutcome.Captured

        assertEquals(2, captured.evidenceImageIndex, "the chooser's pick should drive which photo is shown")
        assertEquals(
            captured.capture.evidence.first().frameId,
            frames(sharp(), n = 4).let { BestFrameSelector().select(it.map { f -> FrameCandidate(f, f.timeUs, com.fieldcapture.domain.quality.QualityGate().assess(f.gray)) }).chosen[2].item.id },
            "persisted JobRecord evidence should lead with the chooser's primary frame",
        )
    }

    @Test
    fun `a throwing frame chooser falls back to the first frame without failing extraction`() = runTest {
        val failingChooser = object : FrameChooser {
            override suspend fun choose(transcript: String?, images: List<ByteArray>): Int =
                error("decisions API unreachable")
        }
        val pipeline = CapturePipeline(
            extractor = MockExtractor.returning(waterDrywall),
            frameChooser = failingChooser,
        )

        val captured = pipeline.run("capture nameplate", frames(sharp(), n = 4)) as CaptureOutcome.Captured

        assertEquals(0, captured.evidenceImageIndex)
        assertEquals(1, captured.capture.objects.size)
    }

    @Test
    fun `an out-of-range chooser pick is clamped to the kept images`() = runTest {
        val chooser = object : FrameChooser {
            override suspend fun choose(transcript: String?, images: List<ByteArray>): Int = 99
        }
        val pipeline = CapturePipeline(
            extractor = MockExtractor.returning(waterDrywall),
            frameChooser = chooser,
        )

        val captured = pipeline.run("capture nameplate", frames(sharp(), n = 4)) as CaptureOutcome.Captured

        assertTrue(
            captured.evidenceImageIndex in 0..captured.capture.evidence.lastIndex,
            "index ${captured.evidenceImageIndex} must be a real kept frame (0..${captured.capture.evidence.lastIndex})",
        )
    }

    @Test
    fun `with no chooser the first (best-quality) frame is the evidence image`() = runTest {
        val pipeline = CapturePipeline(extractor = MockExtractor.returning(waterDrywall))

        val captured = pipeline.run("capture nameplate", frames(sharp(), n = 4)) as CaptureOutcome.Captured

        assertEquals(0, captured.evidenceImageIndex)
    }

    @Test
    fun `the spoken command is recorded as the capture intent`() = runTest {
        val pipeline = CapturePipeline(extractor = MockExtractor.returning(waterDrywall))

        val captured = pipeline.run("note: subfloor soft by the cabinet", frames(sharp())) as CaptureOutcome.Captured

        assertTrue(captured.capture.intent!!.startsWith("note:"), captured.capture.intent)
    }
}
