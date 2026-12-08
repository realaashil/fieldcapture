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
import android.net.Uri
import android.util.Log
import android.view.Surface
import com.fieldcapture.app.capture.DeviceUiState
import com.fieldcapture.app.capture.SessionPhase
import com.fieldcapture.domain.capture.RawFrame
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
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
        private const val BUFFER_CAPACITY = 12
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

    private var sessionStateJob: Job? = null
    private var sessionErrorJob: Job? = null
    private var streamStateJob: Job? = null
    private var videoJob: Job? = null

    // Terminal-session handling: distinguishes a user stop from an external disconnect.
    @Volatile private var userStopping = false
    private val recovering = AtomicBoolean(false)
    @Volatile private var hasFirstFrame = false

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

    private val videoUri: Uri by lazy { copyAssetToFiles() }

    // ---- public API (called by CaptureViewModel on the main thread) ----

    fun runDemo() {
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

    fun endSession() {
        userStopping = true
        clearStream()
        _status.update { it.copy(statusLine = "Stopping session…") }
        session?.stop()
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

    /** The on-disk walk-through clip currently feeding the mock camera (its audio track is the STT source). */
    fun walkthroughFile(): File = File(app.filesDir, ASSET).also { if (!it.exists()) copyAssetToFiles() }

    /** Presentation time (µs) of the most recent buffered frame, for aligning audio commands to video. */
    fun latestFrameTimeUs(): Long = synchronized(bufferLock) { frameBuffer.lastOrNull()?.timeUs ?: -1L }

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

        val device = mockDeviceKit.pairGlasses(GlassesModel.RAYBAN_META).getOrNull()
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
        _status.update {
            it.copy(
                device = it.device.copy(donned = true, unfolded = true),
                statusLine = "Setting walk-through video feed…",
            )
        }
        device.services.camera.setCameraFeed(videoUri)

        awaitRegistered()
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
                _status.update { it.copy(session = SessionPhase.STARTED, statusLine = "Session started — opening camera…") }
                beginStream(session)
            }
            DeviceSessionState.STOPPED -> {
                if (userStopping) {
                    cleanupSession()
                    _status.update { it.copy(session = SessionPhase.STOPPED, statusLine = "Session stopped") }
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

        if (!frame.isCodecConfig && !hasFirstFrame) {
            hasFirstFrame = true
            _status.update { it.copy(session = SessionPhase.STREAMING, statusLine = "Streaming walk-through…") }
        }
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
                    runCatching { device.services.camera.setCameraFeed(videoUri) }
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
        synchronized(decoderLock) {
            previewDecoder?.stop()
            previewDecoder = null
        }
        lumaDecoder?.stop(); lumaDecoder = null
        csdCollector.reset()
        hasFirstFrame = false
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

    private fun copyAssetToFiles(): Uri {
        val out = File(app.filesDir, ASSET)
        if (!out.exists() || out.length() == 0L) {
            app.assets.open(ASSET).use { input ->
                out.outputStream().use { output -> input.copyTo(output) }
            }
        }
        return Uri.fromFile(out)
    }
}
