package com.fieldcapture.app.capture

/**
 * The contract between the DAT/core-loop layer (which produces it) and the Compose UI
 * (which renders it). Stable: both sides depend on these shapes — do not change field
 * names/types without updating both layers.
 */

/** Where the DAT session/stream is in its lifecycle. */
enum class SessionPhase { IDLE, STARTING, STARTED, STREAMING, PAUSED, STOPPED, DISCONNECTED }

/** Mock-glasses state, mirrored for the status row. */
data class DeviceUiState(
    val mockEnabled: Boolean = false,
    val paired: Boolean = false,
    val poweredOn: Boolean = false,
    val donned: Boolean = false,
    val unfolded: Boolean = false,
)

/** One extracted field: key, value, and the model's confidence (0..1). */
data class FieldUi(val key: String, val value: String, val confidence: Double)

/** One object the model named in a capture. */
data class CapturedObjectUi(
    val name: String,
    val confidence: Double,
    val category: String?,
    val fields: List<FieldUi>,
)

/** One draft estimate line item. */
data class LineItemUi(
    val code: String,
    val description: String,
    val quantity: Double,
    val unit: String,
    val rationale: String,
)

/** One completed capture, shown as a card. */
data class CaptureCardUi(
    val intent: String,
    val objects: List<CapturedObjectUi>,
    val evidenceCount: Int,
    val lineItems: List<LineItemUi>,
    /** JPEG bytes of the best evidence frame, shown as the card's photo; null if none kept. */
    val image: ByteArray? = null,
    /** True when the best available frame was below the quality gate — shown as a caution, not dropped. */
    val belowQualityBar: Boolean = false,
    /** The gate's cue for a below-bar capture, e.g. "too blurry — hold steady". */
    val qualityNote: String? = null,
)

/** The whole screen state. */
data class CaptureUiState(
    val session: SessionPhase = SessionPhase.IDLE,
    val device: DeviceUiState = DeviceUiState(),
    val statusLine: String = "Idle",
    /** Last retake cue from the quality gate, e.g. "too dark — add light"; null when none. */
    val retakeHint: String? = null,
    val captures: List<CaptureCardUi> = emptyList(),
    /** Pretty JSON of the accumulated JobRecord. */
    val jobJson: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    /** Effective connectivity: true when system network is up and manual offline mode is off. */
    val online: Boolean = true,
    /** User-toggled offline simulation for demoing queue + reconnect drain on emulator. */
    val manualOffline: Boolean = false,
    /** Captures recorded while offline and awaiting extraction — drained on reconnect. */
    val queuedCount: Int = 0,
    /** Whether phone-mic STT is available on this device (false on a bare emulator). */
    val voiceAvailable: Boolean = false,
    /** True while the mic is listening for a command. */
    val listening: Boolean = false,
    /** Live partial transcript shown while listening; null when idle. */
    val partialTranscript: String? = null,
    /** Whether a Deepgram key is configured, enabling audio-track → commands. */
    val deepgramAvailable: Boolean = false,
    /** True while the walk-through audio is being transcribed by Deepgram. */
    val transcribing: Boolean = false,
    /** True while replaying the walk-through's transcriptions into the DAT Speech session. */
    val audioReplaying: Boolean = false,
    /** True while a picked video is being imported/transcoded before the walk-through starts. */
    val preparingVideo: Boolean = false,
    /** True when streaming the phone's live camera through Mock Device Kit. */
    val liveCamera: Boolean = false,
)
