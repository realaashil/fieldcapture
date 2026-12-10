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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** A frame delivered during a capture window: luma for quality + optional encoded image for the VLM. */
data class RawFrame(
    val id: String,
    val timeUs: Long,
    val gray: GrayFrame,
    val image: ByteArray = ByteArray(0),
)

/** Result of running one capture window through the core loop. */
sealed interface CaptureOutcome {
    /**
     * Frames passed the gate; [capture] holds the extracted objects + evidence, [lineItems] the
     * draft estimate. [evidenceImageIndex] is which of the kept images (same order as the Ready
     * images) best shows the subject — the one to display — as chosen by the [FrameChooser].
     */
    data class Captured(
        val capture: Capture,
        val lineItems: List<LineItem>,
        val evidenceImageIndex: Int = 0,
    ) : CaptureOutcome

    /** No frame was good enough; [reason] is the cue to show the tech (e.g. "too dark — add light"). */
    data class Retake(val reason: String) : CaptureOutcome
}

/**
 * Output of the on-device half of the loop (gate + best-frame selection), which needs no
 * network. [Ready] carries exactly what the deferred extraction step needs, so a capture
 * taken offline can be queued now and extracted on reconnect.
 */
sealed interface SelectResult {
    data class Ready(
        val intent: String,
        val transcript: String,
        val images: List<ByteArray>,
        val evidence: List<FrameEvidence>,
        val belowQualityBar: Boolean = false,
        val qualityNote: String? = null,
    ) : SelectResult

    data class Retake(val reason: String) : SelectResult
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
    private val frameChooser: FrameChooser? = null,
) {
    /** Full loop: gate + select, then (if usable frames) extract + map. Used on the online path. */
    suspend fun run(transcript: String, frames: List<RawFrame>): CaptureOutcome =
        when (val selected = gateAndSelect(transcript, frames)) {
            is SelectResult.Retake -> CaptureOutcome.Retake(selected.reason)
            is SelectResult.Ready -> finish(
                selected.intent, selected.transcript, selected.images, selected.evidence,
                selected.belowQualityBar, selected.qualityNote,
            )
        }

    /**
     * On-device half: parse the command, grade frames, and pick the best-frame evidence set.
     * No network — so an offline capture can run this now and defer [finish] until reconnect.
     */
    fun gateAndSelect(transcript: String, frames: List<RawFrame>): SelectResult {
        val intent = intentLabel(parser.parse(transcript))
        val candidates = frames.map { f ->
            FrameCandidate(item = f, timeUs = f.timeUs, report = qualityGate.assess(f.gray))
        }
        val selection = selector.select(candidates)
        if (selection.retakeNeeded) {
            return SelectResult.Retake(selection.reason ?: "retake needed")
        }
        return SelectResult.Ready(
            intent = intent,
            transcript = transcript,
            images = selection.chosen.map { it.item.image },
            evidence = selection.chosen.map { FrameEvidence(it.item.id, it.timeUs, it.report.score) },
            belowQualityBar = selection.belowBar,
            qualityNote = selection.reason,
        )
    }

    /** Network half: run the VLM on the chosen frames and map to draft line items. */
    suspend fun finish(
        intent: String,
        transcript: String,
        images: List<ByteArray>,
        evidence: List<FrameEvidence>,
        belowQualityBar: Boolean = false,
        qualityNote: String? = null,
    ): CaptureOutcome.Captured = coroutineScope {
        // Extraction (what is it?) and frame choice (which photo shows it best?) are independent
        // network calls — run them together so the chooser adds no serial latency.
        val extractionDeferred = async {
            extractor.extract(ExtractionRequest(images = images, intent = intent, transcript = transcript))
        }
        val indexDeferred = async { chooseEvidenceIndex(transcript, images) }

        val extraction = extractionDeferred.await()
        val chosenIndex = indexDeferred.await()
        // Put the chooser's primary frame first in persisted evidence so JSON JobRecord matches UI.
        val orderedEvidence = if (chosenIndex in evidence.indices && chosenIndex != 0) {
            listOf(evidence[chosenIndex]) + evidence.filterIndexed { i, _ -> i != chosenIndex }
        } else {
            evidence
        }
        val capture = Capture(
            intent = intent,
            transcript = transcript,
            objects = extraction.objects,
            evidence = orderedEvidence,
            belowQualityBar = belowQualityBar,
            qualityNote = qualityNote,
        )
        CaptureOutcome.Captured(capture, mapper.map(extraction.objects), chosenIndex)
    }

    /** Ask the [FrameChooser] which kept frame to show; default to the first (best-quality) one. */
    private suspend fun chooseEvidenceIndex(transcript: String, images: List<ByteArray>): Int {
        val chooser = frameChooser
        if (chooser == null || images.size <= 1) return 0
        return try {
            chooser.choose(transcript, images).coerceIn(0, images.lastIndex)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            0
        }
    }

    /** A short, generic hint passed to the VLM and stored on the capture. */
    private fun intentLabel(command: VoiceCommand): String = when (command) {
        is VoiceCommand.CaptureNameplate -> "nameplate"
        is VoiceCommand.CaptureDamage -> listOfNotNull("damage", command.room, command.surface).joinToString(" ")
        is VoiceCommand.Note -> "note: ${command.text}"
        is VoiceCommand.Unrecognized -> command.transcript
    }
}
