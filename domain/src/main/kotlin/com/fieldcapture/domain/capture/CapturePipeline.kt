package com.fieldcapture.domain.capture

import com.fieldcapture.domain.extract.ExtractionRequest
import com.fieldcapture.domain.extract.Extractor
import com.fieldcapture.domain.job.Capture
import com.fieldcapture.domain.job.FrameEvidence
import com.fieldcapture.domain.job.LineItem
import com.fieldcapture.domain.job.LineItemMapper
import com.fieldcapture.domain.quality.GrayFrame
import com.fieldcapture.domain.quality.QualityGate
import com.fieldcapture.domain.voice.CommandParser
import com.fieldcapture.domain.voice.VoiceCommand

/** A frame delivered during a capture window: luma for quality + optional encoded image for the VLM. */
data class RawFrame(
    val id: String,
    val timeUs: Long,
    val gray: GrayFrame,
    val image: ByteArray = ByteArray(0),
)

/** Result of running one capture window through the core loop. */
sealed interface CaptureOutcome {
    /** Frames passed the gate; [capture] holds the extracted objects + evidence, [lineItems] the draft estimate. */
    data class Captured(val capture: Capture, val lineItems: List<LineItem>) : CaptureOutcome

    /** No frame was good enough; [reason] is the cue to show the tech (e.g. "too dark — add light"). */
    data class Retake(val reason: String) : CaptureOutcome
}

/**
 * The FieldCapture **core loop**, independent of Android/DAT and fully unit-testable:
 *
 *   spoken command + a window of frames
 *     -> quality-gated, coverage-aware best-frame selection
 *     -> generic VLM extraction (the model names any number of objects)
 *     -> draft line items
 *     -> one [Capture] with best-frame evidence (or a [CaptureOutcome.Retake]).
 *
 * The Android layer feeds it frames from the DAT camera stream and an [Extractor]; the eval
 * harness feeds it labelled fixtures. Same loop both places.
 */
class CapturePipeline(
    private val extractor: Extractor,
    private val qualityGate: QualityGate = QualityGate(),
    private val selector: BestFrameSelector = BestFrameSelector(),
    private val mapper: LineItemMapper = LineItemMapper(),
    private val parser: CommandParser = CommandParser(),
) {
    suspend fun run(transcript: String, frames: List<RawFrame>): CaptureOutcome {
        val command = parser.parse(transcript)
        val intent = intentLabel(command)

        val candidates = frames.map { f ->
            FrameCandidate(item = f, timeUs = f.timeUs, report = qualityGate.assess(f.gray))
        }
        val selection = selector.select(candidates)
        if (selection.retakeNeeded) {
            return CaptureOutcome.Retake(selection.reason ?: "retake needed")
        }

        val extraction = extractor.extract(
            ExtractionRequest(
                images = selection.chosen.map { it.item.image },
                intent = intent,
                transcript = transcript,
            ),
        )
        val lineItems = mapper.map(extraction.objects)
        val evidence = selection.chosen.map { FrameEvidence(it.item.id, it.timeUs, it.report.score) }
        val capture = Capture(
            intent = intent,
            transcript = transcript,
            objects = extraction.objects,
            evidence = evidence,
        )
        return CaptureOutcome.Captured(capture, lineItems)
    }

    /** A short, generic hint passed to the VLM and stored on the capture. */
    private fun intentLabel(command: VoiceCommand): String = when (command) {
        is VoiceCommand.CaptureNameplate -> "nameplate"
        is VoiceCommand.CaptureDamage -> listOfNotNull("damage", command.room, command.surface).joinToString(" ")
        is VoiceCommand.Note -> "note: ${command.text}"
        is VoiceCommand.Unrecognized -> command.transcript
    }
}
