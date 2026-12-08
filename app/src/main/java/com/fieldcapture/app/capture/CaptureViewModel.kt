package com.fieldcapture.app.capture

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fieldcapture.app.BuildConfig
import com.fieldcapture.app.dat.DatController
import com.fieldcapture.app.extract.GeminiDecisionFrameChooser
import com.fieldcapture.app.extract.GeminiExtractor
import com.fieldcapture.app.voice.AudioTrackExtractor
import com.fieldcapture.app.voice.DeepgramClient
import com.fieldcapture.app.voice.GeminiNarrationClassifier
import com.fieldcapture.app.video.HevcVideoTranscoder
import com.fieldcapture.app.voice.VoiceInput
import com.fieldcapture.domain.capture.CaptureOutcome
import com.fieldcapture.domain.capture.CapturePipeline
import com.fieldcapture.domain.capture.RawFrame
import com.fieldcapture.domain.capture.SelectResult
import com.fieldcapture.domain.extract.CapturedObject
import com.fieldcapture.domain.job.Capture
import com.fieldcapture.domain.job.JobRecord
import com.fieldcapture.domain.job.JobRecordJson
import com.fieldcapture.domain.job.LineItem
import com.fieldcapture.domain.queue.FileCaptureQueue
import com.fieldcapture.domain.queue.QueueProcessor
import com.fieldcapture.domain.voice.WalkthroughPlanner
import java.io.File
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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

    // The "which photo?" decision model: Gemini Decision 1 scores each candidate frame against the
    // spoken note and returns the one that best shows the named object (calibrated, zero output
    // tokens). Same Gemini key/host; on failure or no key the pipeline falls back to the first frame.
    private val frameChooser = GeminiDecisionFrameChooser(apiKey = BuildConfig.GEMINI_API_KEY)
    private val pipeline = CapturePipeline(extractor = extractor, frameChooser = frameChooser)

    // Durable offline queue: captures taken while "offline" are persisted here (frames + evidence)
    // and extracted on reconnect, so nothing is lost across a signal drop or a process restart.
    private val queue = FileCaptureQueue(File(application.filesDir, "capture-queue"))

    // Phone-mic STT for the three hands-free commands (falls back to typed/tapped commands where
    // no recognizer exists, e.g. a bare emulator).
    private val voiceInput = VoiceInput(application)

    // Cloud STT for the walk-through's own audio track: transcribe once, then replay the parsed
    // commands in sync with the streamed video. Key from local.properties via BuildConfig.
    private val deepgram = DeepgramClient(BuildConfig.DEEPGRAM_API_KEY)

    // Plans the timed captures from a transcript: the explicit command grammar (fast path) plus
    // natural narration that the classifier below keeps. Pure :domain logic.
    private val planner = WalkthroughPlanner()

    // True while a walk-through replay is driving captures by timestamp; suppresses the live-mic
    // collector so a note isn't captured twice (once drifting-live, once at its true moment).
    @Volatile private var replayActive = false

    // Decides which lines of natural narration ("this sink needs cleaning") are worth a capture,
    // so a plainly-spoken walk-through works without the rigid "capture …" grammar. Same Gemini
    // key as extraction; when absent, the audio path falls back to explicit commands only.
    private val narrationClassifier = GeminiNarrationClassifier(
        apiKey = BuildConfig.GEMINI_API_KEY,
        model = BuildConfig.GEMINI_MODEL,
    )

    // The accumulating job record across captures — the app's primary deliverable.
    private val jobId = "job-${System.currentTimeMillis()}"
    private val createdAt = Instant.now().toString()
    private val captures = mutableListOf<Capture>()
    private val lineItems = mutableListOf<LineItem>()

    init {
        // Surface any captures left queued from a previous run (process-death durability) and,
        // if we're online, drain that backlog now — a relaunch with connectivity back uploads
        // everything that was captured offline, without re-capturing.
        _uiState.update {
            it.copy(
                queuedCount = queue.size(),
                voiceAvailable = voiceInput.available,
                deepgramAvailable = deepgram.available,
            )
        }
        if (_uiState.value.online && queue.size() > 0) drainQueue()

        // Transcriptions arriving through the real DAT Speech session drive a capture — exactly as
        // the glasses mic would on real hardware. On the mock these are the clip's Deepgram
        // transcriptions, injected by captureFromWalkthroughAudio and delivered via DAT Speech.
        viewModelScope.launch {
            // Live-mic path: a transcription drives a capture on the current frames. During a
            // walk-through replay this is suppressed — the replay captures by the note's timestamp
            // (runCaptureAt), so the DAT Speech callback must not also fire a live, drifting capture.
            controller.transcriptions.collect { transcript -> if (!replayActive) capture(transcript) }
        }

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

    /**
     * One-tap demo bring-up: enable mock, pair, power on + don, set the bundled video feed, start
     * session + stream. If a Deepgram key is present, also kick the walk-through audio pipeline
     * right away — transcription runs in parallel with bring-up, so the plan is ready by the time
     * the clip reaches the first spoken moment and the captures land on the frames the tech framed.
     */
    fun runDemo() {
        controller.runDemo()
        if (deepgram.available && !_uiState.value.transcribing && !_uiState.value.audioReplaying) {
            captureFromWalkthroughAudio()
        }
    }

    /**
     * Import a user-picked walk-through video and run the full loop on it. Copies the content URI
     * into app storage, hands it to the DAT mock as the camera feed, then runs the walk-through.
     * (Transcode-to-HEVC is added here if the mock rejects the picked codec.)
     */
    fun onVideoPicked(uri: Uri) {
        if (_uiState.value.preparingVideo) return
        viewModelScope.launch {
            resetFindings()
            _uiState.update { it.copy(preparingVideo = true, statusLine = "Preparing your video…") }
            val app = getApplication<Application>()
            val raw = File(app.filesDir, "picked_raw.mp4")
            val hevc = File(app.filesDir, "picked_walkthrough.mp4")

            val copied = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.openInputStream(uri)?.use { input ->
                        raw.outputStream().use { output -> input.copyTo(output) }
                    } ?: error("could not open the selected video")
                }.isSuccess
            }
            if (!copied || raw.length() == 0L) {
                _uiState.update { it.copy(preparingVideo = false, error = "Couldn't read that video.") }
                return@launch
            }

            // The DAT mock streams HEVC on Android; transcode the pick (usually H.264) first.
            val result = withContext(Dispatchers.Default) { HevcVideoTranscoder.transcode(raw, hevc) }
            raw.delete()
            if (!result.ok) {
                _uiState.update { it.copy(preparingVideo = false, error = "Couldn't prepare that video: ${result.reason}") }
                return@launch
            }

            controller.setWalkthroughVideo(hevc)
            _uiState.update { it.copy(preparingVideo = false) }
            runDemo()
        }
    }

    /** Clear the previous walk-through's findings so a new pick starts fresh. */
    private fun resetFindings() {
        captures.clear()
        lineItems.clear()
        _uiState.update { it.copy(captures = emptyList(), jobJson = "", retakeHint = null) }
    }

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
        if (_uiState.value.busy || _uiState.value.transcribing) return
        _uiState.update { it.copy(busy = true, retakeHint = null) }
        viewModelScope.launch {
            try {
                runCapture(transcript)
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    /**
     * The core loop for one command, without the busy-guard/launch wrapper, so it can be driven
     * both by a single [capture] and sequentially by the audio replay. The gate + best-frame
     * selection run on-device; only extraction needs the VLM, and an offline capture is queued.
     */
    private suspend fun runCapture(transcript: String) = runCaptureWith(transcript, controller.snapshotFrames())

    /**
     * Capture keyed to a note's own video timestamp: select the buffered frames around [atMs] (the
     * moment the words were spoken) instead of whatever is live when the note is delivered. This is
     * what makes the walk-through deterministic — the same clip yields the same evidence every run,
     * and a capture lands on the object the tech was looking at, not one the camera has panned to.
     */
    private suspend fun runCaptureAt(transcript: String, atMs: Long) =
        runCaptureWith(transcript, controller.snapshotFramesAround(atMs * 1_000L, CAPTURE_HALF_WINDOW_US))

    private suspend fun runCaptureWith(transcript: String, frames: List<RawFrame>) {
        when (val selected = withContext(Dispatchers.Default) { pipeline.gateAndSelect(transcript, frames) }) {
            is SelectResult.Retake ->
                _uiState.update { it.copy(retakeHint = selected.reason) }

            is SelectResult.Ready -> {
                if (!_uiState.value.online) {
                    queue.enqueue(
                        selected.transcript, selected.intent, selected.images, selected.evidence,
                        selected.belowQualityBar, selected.qualityNote,
                    )
                    _uiState.update { it.copy(retakeHint = null, queuedCount = queue.size()) }
                    return
                }
                val captured = try {
                    pipeline.finish(
                        selected.intent, selected.transcript, selected.images, selected.evidence,
                        selected.belowQualityBar, selected.qualityNote,
                    )
                } catch (e: Exception) {
                    _uiState.update { it.copy(error = "Extraction failed: ${e.message}") }
                    return
                }
                // Show the frame the decision model chose as the best view of the named object,
                // not simply the sharpest (which can be a neighbour the camera panned to).
                val evidenceImage = selected.images.getOrNull(captured.evidenceImageIndex)
                    ?: selected.images.firstOrNull()
                addCaptured(captured, evidenceImage)
                _uiState.update { it.copy(retakeHint = null) }
            }
        }
    }

    /**
     * Audio-driven hands-free capture: transcribe the walk-through clip's own audio track with
     * Deepgram, turn it into timed captures, then replay each in sync with the streamed video. One
     * clip drives the whole loop. This is the cloud-STT adapter the design anticipated; it is NOT
     * the glasses mic (DAT's mock has no audio path).
     *
     * A clip may be narrated two ways, and both work: the explicit command grammar ("capture
     * nameplate", "note: …"), parsed deterministically; and ordinary natural speech ("this sink
     * needs cleaning"), which Gemini triages line-by-line into the ones worth a capture (each kept
     * line's own words become the extractor's context + the recorded note). Alignment is a wall
     * clock anchored at replay start, so for content-accurate capture trigger this right as the
     * walk-through begins streaming.
     */
    fun captureFromWalkthroughAudio() {
        if (_uiState.value.transcribing || _uiState.value.audioReplaying) return
        if (!deepgram.available) {
            _uiState.update { it.copy(error = "No Deepgram key — add deepgram_api_key to local.properties and rebuild.") }
            return
        }
        _uiState.update {
            it.copy(transcribing = true, retakeHint = null, statusLine = "Transcribing walk-through audio (Deepgram)…")
        }
        viewModelScope.launch {
            val plan = try {
                val m4a = withContext(Dispatchers.IO) {
                    AudioTrackExtractor.extractM4a(controller.walkthroughFile(), getApplication<Application>().cacheDir)
                }
                if (m4a == null) {
                    _uiState.update {
                        it.copy(
                            transcribing = false,
                            error = "The walk-through clip has no audio track — load a narrated clip, or use the mic / quick-command chips.",
                        )
                    }
                    return@launch
                }
                val utterances = deepgram.transcribe(m4a.readBytes(), AudioTrackExtractor.CONTENT_TYPE)
                m4a.delete()

                // Explicit commands are kept as-is; natural narration is triaged by Gemini. If the
                // classifier is unavailable or errors, fall back to the explicit commands only.
                val candidates = planner.narrationCandidates(utterances)
                val kept = if (candidates.isNotEmpty() && narrationClassifier.available) {
                    _uiState.update { it.copy(statusLine = "Classifying ${candidates.size} spoken observation(s) (Gemini)…") }
                    try {
                        narrationClassifier.keptIndices(candidates)
                    } catch (e: Exception) {
                        emptySet()
                    }
                } else {
                    emptySet()
                }
                planner.plan(utterances, kept)
            } catch (e: Exception) {
                _uiState.update { it.copy(transcribing = false, error = "Transcription failed: ${e.message}") }
                return@launch
            }

            if (plan.isEmpty()) {
                _uiState.update { it.copy(transcribing = false, statusLine = "No capture-worthy speech in the walk-through audio.") }
                return@launch
            }

            _uiState.update {
                it.copy(transcribing = false, audioReplaying = true, statusLine = "Heard ${plan.size} transcription(s) — replaying through DAT Speech…")
            }
            replayActive = true
            try {
                awaitStreaming() // bring-up may still be finishing; the pts clock starts with the stream
                for ((i, tc) in plan.withIndex()) {
                    // Wait until the far edge of the note's window has streamed, so the frames around
                    // the spoken moment are all in the buffer, then select them by timestamp.
                    awaitVideoTime(tc.atMs + CAPTURE_HALF_WINDOW_MS)
                    _uiState.update { it.copy(busy = true, statusLine = "Capturing ${i + 1}/${plan.size}: ${tc.transcript}") }
                    // Deliver the note through the real DAT Speech session (the glasses ASR surface);
                    // the capture itself is keyed to the note's own timestamp, not the live frame.
                    controller.injectTranscription(tc.transcript)
                    try {
                        runCaptureAt(tc.transcript, tc.atMs)
                    } finally {
                        _uiState.update { it.copy(busy = false) }
                    }
                }
                _uiState.update { it.copy(statusLine = "Walk-through audio complete — ${captures.size} capture(s).") }
            } finally {
                replayActive = false
                _uiState.update { it.copy(audioReplaying = false) }
            }
        }
    }

    /** Wait (bounded) until the camera stream is live, so the pts clock and Speech session are ready. */
    private suspend fun awaitStreaming(timeoutMs: Long = 20_000L) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (_uiState.value.session != SessionPhase.STREAMING && SystemClock.elapsedRealtime() < deadline) {
            delay(SYNC_POLL_MS)
        }
    }

    /**
     * Wait until the streamed video's own presentation clock reaches [atMs] (bounded), so a capture
     * lands on the frame that was on screen when the words were spoken — keyed to the clip's
     * timeline, not drifting with transcription/network latency. If the clip has already passed that
     * moment (replay started late), fire immediately; never block longer than [MAX_SYNC_WAIT_MS].
     */
    private suspend fun awaitVideoTime(atMs: Long) {
        val targetUs = atMs * 1_000L
        val deadline = SystemClock.elapsedRealtime() + MAX_SYNC_WAIT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            val pts = controller.latestFrameTimeUs()
            if (pts < 0 || pts >= targetUs) return
            delay(SYNC_POLL_MS)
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
    private fun addCaptured(outcome: CaptureOutcome.Captured, image: ByteArray? = null) {
        captures += outcome.capture
        lineItems += outcome.lineItems
        val card = CaptureCardUi(
            intent = outcome.capture.intent ?: outcome.capture.transcript ?: "capture",
            objects = outcome.capture.objects.map { it.toUi() },
            evidenceCount = outcome.capture.evidence.size,
            lineItems = outcome.lineItems.map { it.toUi() },
            belowQualityBar = outcome.capture.belowQualityBar,
            qualityNote = outcome.capture.qualityNote,
            image = image,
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

    private companion object {
        // Replay alignment: poll the video's presentation clock this often, and never wait longer
        // than this for a spoken moment to arrive (so a short/stalled clip can't hang the replay).
        const val SYNC_POLL_MS = 50L
        const val MAX_SYNC_WAIT_MS = 30_000L

        // A note selects the frames within ±1.5s of when it was spoken. This is wider than the
        // spoken instant on purpose: a tech often names a thing a beat after panning to (or before
        // panning away from) it, so the clearest view can sit a second either side. The gate keeps a
        // few coverage-spread candidates from this window and the decision model (Gemini Decision 1)
        // picks the one that actually shows the named object.
        const val CAPTURE_HALF_WINDOW_US = 1_500_000L
        const val CAPTURE_HALF_WINDOW_MS = CAPTURE_HALF_WINDOW_US / 1_000L
    }
}
