package com.fieldcapture.app.dat

// DatController - drives Meta's Device Access Toolkit against the Mock Device Kit.
//
// Owns the whole device/session/stream lifecycle for the FieldCapture demo and feeds decoded
// GrayFrames into a rolling window the core loop (:domain CapturePipeline) reads on each capture.
//
// Bring-up order is load-bearing: a DAT session refuses to start unless the mock device is DONNED
// (START/DEVICE_UNAVAILABLE, log "Device not worn - donned=false"), so we
// enable -> pair -> powerOn -> don -> setCameraFeed(video) -> createSession -> start -> addCamera ->
// stream.start. The bundled walk-through clip is streamed through the mock's "video file" feed, so
// the entire pipeline runs on the emulator with no physical glasses.

import android.app.Application
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import android.view.Surface
import com.fieldcapture.app.capture.DeviceUiState
import com.fieldcapture.app.capture.SessionPhase
import com.fieldcapture.domain.capture.RawFrame
import com.fieldcapture.domain.capture.framesWithin
import com.fieldcapture.domain.quality.GrayFrame
import com.meta.wearable.dat.camera.Camera
import com.meta.wearable.dat.camera.Stream
import com.meta.wearable.dat.camera.addCamera
import com.meta.wearable.dat.camera.types.StreamConfiguration
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.camera.types.VideoFrame
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.AutoDeviceSelector
import com.meta.wearable.dat.core.selectors.DeviceSelector
import com.meta.wearable.dat.core.session.DeviceSession
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.core.types.DeviceSessionError
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.core.types.RegistrationState
import com.meta.wearable.dat.mockdevice.MockDeviceKit
import com.meta.wearable.dat.mockdevice.api.GlassesModel
import com.meta.wearable.dat.mockdevice.api.MockDeviceKitConfig
import com.meta.wearable.dat.mockdevice.api.MockGlasses
import com.meta.wearable.dat.mockdevice.api.camera.CameraFacing
import com.meta.wearable.dat.mockdevice.api.speech.MockSpeechSource
import com.meta.wearable.dat.speech.Speech
import com.meta.wearable.dat.speech.SpeechConfiguration
import com.meta.wearable.dat.speech.addSpeech
import com.meta.wearable.dat.speech.types.SpeechState
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class DatController(
    private val app: Application,
    private val scope: CoroutineScope,
) {
    companion object {
        private const val TAG = "DatController"
        private const val ASSET = "walkthrough.mp4"
        private const val FRAME_RATE = 24
        // A sliding window of recent frames, kept large enough that a time-stamped note can select
        // ±1.5s around when it was spoken (3s total span) with comfortable headroom at 24fps.
        private const val BUFFER_CAPACITY = 144
        private const val REGISTRATION_TIMEOUT_MS = 4_000L
    }

    data class Status(
        val session: SessionPhase = SessionPhase.IDLE,
        val device: DeviceUiState = DeviceUiState(),
        val statusLine: String = "Idle",
        val error: String? = null,
    )

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    // Lazy: AutoDeviceSelector()/MockDeviceKit touch Wearables, which must be initialized first
    // (ensureInitialized() runs before either is dereferenced). Eager init crashes at construction.
    private val deviceSelector: DeviceSelector by lazy { AutoDeviceSelector() }
    private val mockDeviceKit by lazy { MockDeviceKit.getInstance(app.applicationContext) }

    private var initialized = false
    private var mockDevice: MockGlasses? = null
    private var session: DeviceSession? = null
    private var camera: Camera? = null
    private var stream: Stream? = null
    private var speech: Speech? = null

    private var sessionStateJob: Job? = null
    private var sessionErrorJob: Job? = null
    private var streamStateJob: Job? = null
    private var videoJob: Job? = null
    private var speechStateJob: Job? = null
    private var transcriptionJob: Job? = null

    // Final transcriptions the app receives through the real DAT Speech session. On the mock these
    // are injected (via services.speech) from the clip's Deepgram transcription; on real glasses the
    // same flow would carry the on-device mic ASR. The view model drives a capture off each.
    private val _transcriptions = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val transcriptions: SharedFlow<String> = _transcriptions.asSharedFlow()

    // Emits once per stream pass when the mock video reaches its duration or wraps back to frame 0,
    // so the app can stop cleanly instead of looping the video forever.
    private val _videoEnded = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val videoEnded: SharedFlow<Unit> = _videoEnded.asSharedFlow()

    // Terminal-session handling: distinguishes a user stop from an external disconnect.
    @Volatile private var userStopping = false
    @Volatile private var stopStatusLine = "Session stopped"
    private val recovering = AtomicBoolean(false)
    @Volatile private var hasFirstFrame = false
    @Volatile private var clipDurationUs = 0L
    @Volatile private var maxPtsUs = -1L
    @Volatile private var clipEndSignaled = false

    // Preview decode mirrors the sample: lazily bound to the SurfaceView surface.
    private val decoderLock = Any()
    @Volatile private var previewDecoder: HevcDecoder? = null
    @Volatile private var previewSurface: Surface? = null

    // Luma decode -> GrayFrame for the quality gate / core loop.
    private var lumaDecoder: LumaDecoder? = null
    private val csdCollector = HevcParameterSetCollector()

    // Rolling frame window, read on capture().
    private val bufferLock = Any()
    private val frameBuffer = ArrayDeque<RawFrame>()
    private var frameCounter = 0L

    // Feed mode: either a recorded walk-through clip (bundled or user-picked) or the phone's live camera.
    private sealed interface FeedSource {
        data object Video : FeedSource
        data class Camera(val facing: CameraFacing) : FeedSource
    }

    @Volatile private var feedSource: FeedSource = FeedSource.Video
    @Volatile private var pickedVideo: File? = null
    private fun currentVideoFile(): File = pickedVideo ?: copyAssetToFiles()

    /** Swap in a user-picked walk-through clip (already written to app storage). */
    fun setWalkthroughVideo(file: File) {
        pickedVideo = file
        feedSource = FeedSource.Video
    }

    // ---- public API (called by CaptureViewModel on the main thread) ----

    fun runDemo() {
        feedSource = FeedSource.Video
        scope.launch {
            try {
                ensureInitialized()
                bringUpDevice()
                startSessionInternal()
            } catch (e: Exception) {
                fail("Demo bring-up failed: ${e.message}")
            }
        }
    }

    /** Stream the phone's live camera through the DAT mock glasses session. */
    fun startLiveCamera(facing: CameraFacing = CameraFacing.BACK) {
        feedSource = FeedSource.Camera(facing)
        scope.launch {
            try {
                ensureInitialized()
                bringUpDevice()
                startSessionInternal()
            } catch (e: Exception) {
                fail("Live camera bring-up failed: ${e.message}")
            }
        }
    }

    fun startSession() {
        scope.launch {
            try {
                ensureInitialized()
                if (mockDevice == null) bringUpDevice()
                startSessionInternal()
            } catch (e: Exception) {
                fail("Start session failed: ${e.message}")
            }
        }
    }

    fun pauseSession() {
        if (session == null) return
        _status.update { it.copy(statusLine = "Pausing session…") }
        session?.pause()
    }

    fun resumeSession() {
        if (session == null) return
        _status.update { it.copy(statusLine = "Resuming session…") }
        session?.resume()
    }

    fun endSession(statusLine: String = "Session stopped") {
        userStopping = true
        stopStatusLine = statusLine
        clearStream()
        _status.update { it.copy(statusLine = "Stopping session…") }
        val active = session
        session = null
        active?.stop()
    }

    fun setSurface(surface: Surface?) {
        synchronized(decoderLock) {
            previewSurface = surface
            if (surface == null) {
                previewDecoder?.stop()
                previewDecoder = null
            }
        }
    }

    /** Drops the mock device mid-stream to exercise the auto-recovery path. */
    fun simulateDisconnect() {
        val device = mockDevice ?: return
        if (session == null) return
        _status.update { it.copy(statusLine = "Simulating device disconnect…") }
        scope.launch {
            try {
                device.powerOff() // no longer worn -> the live session errors + stops
            } catch (e: Exception) {
                Log.e(TAG, "simulateDisconnect failed", e)
            }
        }
    }

    fun snapshotFrames(): List<RawFrame> = synchronized(bufferLock) { frameBuffer.toList() }

    /**
     * The buffered frames around a note's video timestamp ([centerUs] ± [halfWindowUs]) — the honest
     * evidence for "the words were spoken here". Falls back to the whole buffer if the window hasn't
     * been retained (e.g. the note's moment already scrolled out), so a capture is never empty-handed.
     */
    fun snapshotFramesAround(centerUs: Long, halfWindowUs: Long): List<RawFrame> {
        val all = synchronized(bufferLock) { frameBuffer.toList() }
        return framesWithin(all, centerUs, halfWindowUs).ifEmpty { all }
    }

    /** The on-disk walk-through clip currently feeding the mock camera (its audio track is the STT source). */
    fun walkthroughFile(): File = currentVideoFile()

    /** Presentation time (µs) of the most recent buffered frame, for aligning audio commands to video. */
    fun latestFrameTimeUs(): Long = synchronized(bufferLock) { frameBuffer.lastOrNull()?.timeUs ?: -1L }

    /** Duration of the active walk-through clip in milliseconds, or 0 if unknown. */
    fun clipDurationMs(): Long = clipDurationUs / 1_000L

    /** True once the current stream pass has reached the end of the clip. */
    fun hasClipEnded(): Boolean = clipEndSignaled

    // ---- bring-up ----

    private fun ensureInitialized() {
        if (initialized) return
        Wearables.initialize(app.applicationContext)
            .onFailure { t -> Log.w(TAG, "Wearables.initialize: ${t?.message}") }
        initialized = true
    }

    private suspend fun bringUpDevice() {
        _status.update { it.copy(statusLine = "Enabling mock device kit…") }
        // Dev-mode mock, pre-registered and permissions granted, so no Meta-AI redirect is needed.
        mockDeviceKit.enable(
            MockDeviceKitConfig(
                initiallyRegistered = true,
                initialPermissionsGranted = true,
                isDevMode = true,
            ),
        )
        runCatching { mockDeviceKit.permissions.set(Permission.CAMERA, PermissionStatus.Granted) }
        _status.update {
            it.copy(device = it.device.copy(mockEnabled = true), statusLine = "Pairing Ray-Ban Meta…")
        }

        val device = mockDevice ?: mockDeviceKit.pairGlasses(GlassesModel.RAYBAN_META).getOrNull()
            ?: throw IllegalStateException("pairGlasses returned no device")
        mockDevice = device
        _status.update {
            it.copy(device = it.device.copy(paired = true), statusLine = "Powering on…")
        }

        device.powerOn()
        _status.update {
            it.copy(device = it.device.copy(poweredOn = true), statusLine = "Donning (required to stream)…")
        }
        device.don() // dons AND unfolds
        applyCameraFeed(device)

        awaitRegistered()
    }

    private fun applyCameraFeed(device: MockGlasses) {
        when (val source = feedSource) {
            is FeedSource.Video -> {
                val clip = currentVideoFile()
                clipDurationUs = readClipDurationUs(clip)
                _status.update {
                    it.copy(
                        device = it.device.copy(donned = true, unfolded = true),
                        statusLine = "Setting walk-through video feed…",
                    )
                }
                device.services.camera.setCameraFeed(Uri.fromFile(clip))
            }
            is FeedSource.Camera -> {
                clipDurationUs = 0L
                _status.update {
                    it.copy(
                        device = it.device.copy(donned = true, unfolded = true),
                        statusLine = "Opening live camera feed…",
                    )
                }
                device.services.camera.setCameraFeed(source.facing)
            }
        }
    }

    private suspend fun awaitRegistered() {
        _status.update { it.copy(statusLine = "Registering app (dev mode)…") }
        val registered = withTimeoutOrNull(REGISTRATION_TIMEOUT_MS) {
            Wearables.registrationState.first { it == RegistrationState.REGISTERED }
        }
        if (registered == null) {
            runCatching { mockDeviceKit.setRegistrationResult(true) }
            withTimeoutOrNull(REGISTRATION_TIMEOUT_MS) {
                Wearables.registrationState.first { it == RegistrationState.REGISTERED }
            }
        }
    }

    // ---- session + stream ----

    private fun startSessionInternal() {
        if (session != null) return
        userStopping = false
        _status.update { it.copy(session = SessionPhase.STARTING, statusLine = "Creating session…", error = null) }
        Wearables.createSession(deviceSelector)
            .onSuccess { created ->
                session = created
                observeSession(created)
                created.start()
            }
            .onFailure { error, _ ->
                fail("createSession: ${error.getLocalizedDescription(app)}")
            }
    }

    private fun observeSession(session: DeviceSession) {
        sessionStateJob?.cancel()
        sessionStateJob = scope.launch {
            session.state.collect { state ->
                onSessionState(session, state)
            }
        }
        sessionErrorJob?.cancel()
        sessionErrorJob = scope.launch {
            session.errors.collect { error ->
                Log.e(TAG, "Session error: ${error.description}")
                if (error == DeviceSessionError.DEVICE_DISCONNECTED ||
                    error == DeviceSessionError.SESSION_ENDED_BY_DEVICE
                ) {
                    triggerRecovery("Device disconnected — reconnecting…")
                } else {
                    _status.update { it.copy(error = error.getLocalizedDescription(app)) }
                }
            }
        }
    }

    private fun onSessionState(session: DeviceSession, state: DeviceSessionState) {
        when (state) {
            DeviceSessionState.STARTING ->
                _status.update { it.copy(session = SessionPhase.STARTING) }
            DeviceSessionState.STARTED -> {
                val nextPhase = if (hasFirstFrame) SessionPhase.STREAMING else SessionPhase.STARTED
                val line = if (hasFirstFrame) "Streaming walk-through…" else "Session started — opening camera…"
                _status.update { it.copy(session = nextPhase, statusLine = line) }
                beginStream(session)
                beginSpeech(session)
            }
            DeviceSessionState.PAUSED ->
                _status.update { it.copy(session = SessionPhase.PAUSED, statusLine = "Session paused") }
            DeviceSessionState.STOPPED -> {
                if (userStopping) {
                    cleanupSession()
                    this.session = null
                    _status.update { it.copy(session = SessionPhase.STOPPED, statusLine = stopStatusLine) }
                } else {
                    triggerRecovery("Session ended unexpectedly — reconnecting…")
                }
            }
            else -> Unit
        }
    }

    private fun beginStream(session: DeviceSession) {
        if (stream != null) return
        session.addCamera(
            StreamConfiguration(
                videoQuality = VideoQuality.MEDIUM,
                frameRate = FRAME_RATE,
                compressVideo = true,
            ),
        ).onSuccess { addedCamera ->
            camera = addedCamera
            val added = addedCamera.stream
            stream = added
            setupStreamListeners(added)
            added.start().onFailure { error, _ ->
                fail("stream.start: ${error.description}")
            }
        }.onFailure { error, _ ->
            fail("addCamera: ${error.getLocalizedDescription(app)}")
        }
    }

    private fun setupStreamListeners(stream: Stream) {
        hasFirstFrame = false
        maxPtsUs = -1L
        clipEndSignaled = false
        videoJob?.cancel()
        videoJob = scope.launch(frameDispatcher) {
            stream.videoStream.collect { handleVideoFrame(it) }
        }
        streamStateJob?.cancel()
        streamStateJob = scope.launch {
            stream.state.collect { s ->
                if (s == StreamState.STREAMING && !hasFirstFrame) {
                    _status.update { it.copy(statusLine = "Streaming walk-through…") }
                }
            }
        }
    }

    // ---- speech (the app's DAT voice surface) ----

    /**
     * Open a real DAT [Speech] session on the mock and keep it listening, so transcriptions can
     * reach the app exactly as they would from the glasses mic. The mock's audio comes from
     * injection (services.speech), which the clip's Deepgram transcription drives; on real glasses
     * the identical flow carries on-device ASR. Speech is a beta capability (opt-in).
     */
    private fun beginSpeech(session: DeviceSession) {
        if (speech != null) return
        session.addSpeech(SpeechConfiguration()).onSuccess { added ->
            speech = added
            // Deliver only what we inject (the clip's real transcription); not the host mic.
            runCatching { mockDevice?.services?.speech?.setTranscriptionSource(MockSpeechSource.INJECTED) }

            transcriptionJob?.cancel()
            transcriptionJob = scope.launch {
                added.transcriptions.collect { result ->
                    if (result != null && result.isFinal && result.text.isNotBlank()) {
                        _transcriptions.emit(result.text.trim())
                    }
                }
            }
            speechStateJob?.cancel()
            speechStateJob = scope.launch {
                added.state.collect { s -> if (s == SpeechState.STOPPED) Log.d(TAG, "Speech session stopped") }
            }
            added.start().onFailure { error, _ -> Log.w(TAG, "speech.start: ${error.description}") }
        }.onFailure { error, _ ->
            Log.w(TAG, "addSpeech: ${error.getLocalizedDescription(app)}")
        }
    }

    /**
     * Deliver one transcription into the live DAT Speech session, as the glasses mic+ASR would.
     * No-op if the Speech session isn't listening yet.
     */
    fun injectTranscription(text: String) {
        runCatching { mockDevice?.services?.speech?.simulateTranscription(text, true, 1.0f) }
            .onFailure { Log.w(TAG, "simulateTranscription failed: ${it.message}") }
    }

    private val frameDispatcher = Dispatchers.Default.limitedParallelism(1)

    private fun handleVideoFrame(frame: VideoFrame) {
        if (!frame.isCompressed) return
        val buffer = frame.buffer
        val width = frame.width
        val height = frame.height
        val pts = frame.presentationTimeUs

        val bytes = ByteArray(buffer.remaining())
        val pos = buffer.position()
        buffer.get(bytes)
        buffer.position(pos)
        csdCollector.offer(bytes)

        if (!frame.isCodecConfig) {
            if (!hasFirstFrame) {
                hasFirstFrame = true
                val label = if (feedSource is FeedSource.Camera) "Streaming live camera…" else "Streaming walk-through…"
                _status.update { it.copy(session = SessionPhase.STREAMING, statusLine = label) }
            }
            if (feedSource is FeedSource.Video) {
                val duration = clipDurationUs
                val wrapped = maxPtsUs > 1_000_000L && pts + 500_000L < maxPtsUs
                val reachedEnd = duration > 0L && pts >= duration
                if (pts > maxPtsUs) maxPtsUs = pts
                if (!clipEndSignaled && (wrapped || reachedEnd)) {
                    clipEndSignaled = true
                    _videoEnded.tryEmit(Unit)
                    return
                }
                if (clipEndSignaled) return
            }
        }

        // Preview: render to the SurfaceView surface (lazily, once the surface is attached).
        synchronized(decoderLock) {
            val surface = previewSurface
            if (previewDecoder == null && surface != null) {
                previewDecoder = HevcDecoder().also { d ->
                    d.start(width, height, surface)
                    csdCollector.complete()?.let { d.decodeFrame(it, 0) }
                }
            }
            previewDecoder?.decodeFrame(bytes, pts)
        }

        // Luma: decode to a GrayFrame for the quality gate / core loop.
        var luma = lumaDecoder
        if (luma == null) {
            luma = LumaDecoder(::onGrayFrame)
            lumaDecoder = luma
        }
        luma.decodeFrame(bytes, width, height, pts)
    }

    private fun onGrayFrame(gray: GrayFrame, jpeg: ByteArray, timeUs: Long) {
        val id = synchronized(bufferLock) { frameCounter++ }
        val raw = RawFrame(id = "f$id", timeUs = timeUs, gray = gray, image = jpeg)
        synchronized(bufferLock) {
            frameBuffer.addLast(raw)
            while (frameBuffer.size > BUFFER_CAPACITY) frameBuffer.removeFirst()
        }
    }

    // ---- recovery ----

    private fun triggerRecovery(message: String) {
        if (!recovering.compareAndSet(false, true)) return
        _status.update { it.copy(session = SessionPhase.DISCONNECTED, statusLine = message) }
        scope.launch {
            try {
                clearStream()
                cleanupSession()
                session?.stop()
                session = null

                val device = mockDevice
                if (device != null) {
                    runCatching { device.powerOn() }
                    runCatching { device.don() }
                    runCatching { applyCameraFeed(device) }
                    _status.update {
                        it.copy(device = it.device.copy(poweredOn = true, donned = true, unfolded = true))
                    }
                }
                awaitRegistered()
                delay(250)
                userStopping = false
                startSessionInternal()
            } catch (e: Exception) {
                fail("Recovery failed: ${e.message}")
            } finally {
                recovering.set(false)
            }
        }
    }

    // ---- teardown helpers ----

    private fun clearStream() {
        videoJob?.cancel(); videoJob = null
        streamStateJob?.cancel(); streamStateJob = null
        transcriptionJob?.cancel(); transcriptionJob = null
        speechStateJob?.cancel(); speechStateJob = null
        runCatching { speech?.stop() }
        speech = null
        synchronized(decoderLock) {
            previewDecoder?.stop()
            previewDecoder = null
        }
        lumaDecoder?.stop(); lumaDecoder = null
        csdCollector.reset()
        hasFirstFrame = false
        maxPtsUs = -1L
        clipEndSignaled = false
        synchronized(bufferLock) { frameBuffer.clear() }
        runCatching { camera?.close() }
        camera = null
        stream = null
    }

    private fun cleanupSession() {
        sessionStateJob?.cancel(); sessionStateJob = null
        sessionErrorJob?.cancel(); sessionErrorJob = null
    }

    private fun fail(message: String) {
        Log.e(TAG, message)
        _status.update { it.copy(error = message) }
    }

    fun dispose() {
        clearStream()
        cleanupSession()
        runCatching { session?.stop() }
        session = null
    }

    private fun readClipDurationUs(file: File): Long = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1_000L
        } finally {
            retriever.release()
        }
    }.getOrDefault(0L)

    private fun copyAssetToFiles(): File {
        val out = File(app.filesDir, ASSET)
        if (!out.exists() || out.length() == 0L) {
            app.assets.open(ASSET).use { input ->
                out.outputStream().use { output -> input.copyTo(output) }
            }
        }
        return out
    }
}
