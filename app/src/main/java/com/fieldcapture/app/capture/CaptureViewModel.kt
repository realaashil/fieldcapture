package com.fieldcapture.app.capture

import android.app.Application
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fieldcapture.app.BuildConfig
import com.fieldcapture.app.dat.DatController
import com.fieldcapture.app.extract.GeminiExtractor
import com.fieldcapture.app.voice.VoiceInput
import com.fieldcapture.domain.capture.CaptureOutcome
import com.fieldcapture.domain.capture.CapturePipeline
import com.fieldcapture.domain.capture.SelectResult
import com.fieldcapture.domain.extract.CapturedObject
import com.fieldcapture.domain.job.Capture
import com.fieldcapture.domain.job.JobRecord
import com.fieldcapture.domain.job.JobRecordJson
import com.fieldcapture.domain.job.LineItem
import com.fieldcapture.domain.queue.FileCaptureQueue
import com.fieldcapture.domain.queue.QueueProcessor
import java.io.File
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Drives the FieldCapture demo: brings up the DAT mock (streaming the bundled
 * walk-through video), feeds frames into the :domain [CapturePipeline], and exposes
 * [CaptureUiState] for the Compose UI.
 *
 * The device/session/stream lifecycle lives in [DatController]; this view model owns the
 * accumulated [JobRecord] and runs the core loop on each spoken [capture].
 */
class CaptureViewModel(application: Application) : AndroidViewModel(application) {

    protected val _uiState = MutableStateFlow(CaptureUiState(extractorLabel = "gemini"))
    val uiState: StateFlow<CaptureUiState> = _uiState.asStateFlow()

    private val controller = DatController(application, viewModelScope)

    // Real cloud VLM. Generic/open extraction — one extractor for every command; the transcript is
    // passed through as an intent hint. Key + model come from local.properties via BuildConfig.
    private val extractor = GeminiExtractor(
        apiKey = BuildConfig.GEMINI_API_KEY,
        model = BuildConfig.GEMINI_MODEL,
    )
    private val pipeline = CapturePipeline(extractor = extractor)

    // Durable offline queue: captures taken while "offline" are persisted here (frames + evidence)
    // and extracted on reconnect, so nothing is lost across a signal drop or a process restart.
    private val queue = FileCaptureQueue(File(application.filesDir, "capture-queue"))

    // Phone-mic STT for the three hands-free commands (falls back to typed/tapped commands where
    // no recognizer exists, e.g. a bare emulator).
    private val voiceInput = VoiceInput(application)

    // The accumulating job record across captures — the app's primary deliverable.
    private val jobId = "job-${System.currentTimeMillis()}"
    private val createdAt = Instant.now().toString()
    private val captures = mutableListOf<Capture>()
    private val lineItems = mutableListOf<LineItem>()

    init {
        // Surface any captures left queued from a previous run (process-death durability) and,
        // if we're online, drain that backlog now — a relaunch with connectivity back uploads
        // everything that was captured offline, without re-capturing.
        _uiState.update { it.copy(queuedCount = queue.size(), voiceAvailable = voiceInput.available) }
        if (_uiState.value.online && queue.size() > 0) drainQueue()

        // Mirror the DAT lifecycle (session/device/status/error) into the screen state, keeping the
        // view-model-owned capture results intact.
        viewModelScope.launch {
            controller.status.collect { s ->
                _uiState.update {
                    it.copy(
                        session = s.session,
                        device = s.device,
                        statusLine = s.statusLine,
                        error = s.error,
                    )
                }
            }
        }
    }

    /** One-tap demo bring-up: enable mock, pair, power on + don, set the bundled video feed, start session + stream. */
    fun runDemo() = controller.runDemo()

    /** Create + start a DAT session against the paired mock device. */
    fun startSession() = controller.startSession()

    /** Stop the session and release the stream. */
    fun endSession() = controller.endSession()

    /** Live-preview surface from the UI's SurfaceView (null on destroy). */
    fun setSurface(surface: Surface?) = controller.setSurface(surface)

    /** Demo the disconnect -> recovery path (stops the mock mid-stream; the app rebuilds the session). */
    fun simulateDisconnect() = controller.simulateDisconnect()

    /** Dismiss the current error. */
    fun clearError() { _uiState.update { it.copy(error = null) } }

    /**
     * Run the core loop over the current frame window. The gate + best-frame selection run
     * on-device (no network); only extraction needs the VLM. When "offline", a usable capture
     * is persisted to the durable queue and extracted later on reconnect — nothing is lost.
     */
    fun capture(transcript: String) {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, retakeHint = null) }
        viewModelScope.launch {
            val frames = controller.snapshotFrames()
            when (val selected = withContext(Dispatchers.Default) { pipeline.gateAndSelect(transcript, frames) }) {
                is SelectResult.Retake ->
                    _uiState.update { it.copy(busy = false, retakeHint = selected.reason) }

                is SelectResult.Ready -> {
                    if (!_uiState.value.online) {
                        queue.enqueue(selected.transcript, selected.intent, selected.images, selected.evidence)
                        _uiState.update {
                            it.copy(busy = false, retakeHint = null, queuedCount = queue.size())
                        }
                        return@launch
                    }
                    val captured = try {
                        pipeline.finish(selected.intent, selected.transcript, selected.images, selected.evidence)
                    } catch (e: Exception) {
                        _uiState.update { it.copy(busy = false, error = "Extraction failed: ${e.message}") }
                        return@launch
                    }
                    addCaptured(captured)
                    _uiState.update { it.copy(busy = false, retakeHint = null) }
                }
            }
        }
    }

    /** Start phone-mic STT; the recognized transcript is parsed + captured just like a typed one. */
    fun startListening() {
        if (!voiceInput.available) {
            _uiState.update { it.copy(error = "Voice input isn't available on this device — type or tap a command.") }
            return
        }
        _uiState.update { it.copy(listening = true, partialTranscript = "") }
        try {
            voiceInput.start(
                onPartial = { partial -> _uiState.update { it.copy(partialTranscript = partial) } },
                onFinal = { transcript ->
                    _uiState.update { it.copy(listening = false, partialTranscript = null) }
                    capture(transcript)
                },
                onError = { message ->
                    _uiState.update { it.copy(listening = false, partialTranscript = null, error = message) }
                },
            )
        } catch (e: Exception) {
            // A flaky recognizer must never take the UI down.
            _uiState.update { it.copy(listening = false, partialTranscript = null, error = "Couldn't start voice: ${e.message}") }
        }
    }

    /** Stop listening without capturing. */
    fun stopListening() {
        voiceInput.stop()
        _uiState.update { it.copy(listening = false, partialTranscript = null) }
    }

    /** Toggle simulated connectivity. Going back online drains the offline queue. */
    fun setOnline(online: Boolean) {
        _uiState.update { it.copy(online = online) }
        if (online) drainQueue()
    }

    /** Extract every queued capture (oldest first) and fold it into the job record. */
    private fun drainQueue() {
        if (queue.size() == 0 || _uiState.value.busy) return
        _uiState.update { it.copy(busy = true, statusLine = "Draining ${queue.size()} queued capture(s)…") }
        viewModelScope.launch {
            val processed = try {
                QueueProcessor(queue, pipeline).drain { captured -> addCaptured(captured) }
            } catch (e: Exception) {
                _uiState.update { it.copy(busy = false, error = "Queue drain failed: ${e.message}", queuedCount = queue.size()) }
                return@launch
            }
            _uiState.update {
                it.copy(
                    busy = false,
                    queuedCount = queue.size(),
                    statusLine = if (processed.isEmpty()) it.statusLine else "Uploaded ${processed.size} queued capture(s)",
                )
            }
        }
    }

    /** Fold one finished capture into the accumulating job record + UI. */
    private fun addCaptured(outcome: CaptureOutcome.Captured) {
        captures += outcome.capture
        lineItems += outcome.lineItems
        val card = CaptureCardUi(
            intent = outcome.capture.intent ?: outcome.capture.transcript ?: "capture",
            objects = outcome.capture.objects.map { it.toUi() },
            evidenceCount = outcome.capture.evidence.size,
            lineItems = outcome.lineItems.map { it.toUi() },
        )
        _uiState.update { it.copy(captures = it.captures + card, jobJson = encodeJob()) }
    }

    private fun encodeJob(): String =
        JobRecordJson.encode(
            JobRecord(
                jobId = jobId,
                createdAt = createdAt,
                captures = captures.toList(),
                lineItems = lineItems.toList(),
            ),
        )

    private fun CapturedObject.toUi(): CapturedObjectUi =
        CapturedObjectUi(
            name = name.value ?: "object",
            confidence = name.confidence,
            category = category?.value,
            fields = fields.entries.map { (k, v) -> FieldUi(k, v.value ?: "", v.confidence) },
        )

    private fun LineItem.toUi(): LineItemUi =
        LineItemUi(code = code, description = description, quantity = quantity, unit = unit, rationale = rationale)

    override fun onCleared() {
        super.onCleared()
        voiceInput.stop()
        controller.dispose()
    }
}
