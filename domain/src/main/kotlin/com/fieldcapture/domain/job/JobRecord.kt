package com.fieldcapture.domain.job

import com.fieldcapture.domain.extract.CapturedObject
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One kept frame that backs a capture — the best-frame evidence trail. */
@Serializable
data class FrameEvidence(
    val frameId: String,
    val timeUs: Long,
    val qualityScore: Double,
)

/**
 * One voice-command capture: the raw intent/transcript, the objects the VLM found, and the frames
 * kept as evidence. [belowQualityBar] flags a capture whose best available frame did not clear the
 * quality gate — kept rather than dropped, but honestly marked so the back office treats it with
 * caution; [qualityNote] carries the gate's cue (e.g. "too blurry — hold steady").
 */
@Serializable
data class Capture(
    val intent: String? = null,
    val transcript: String? = null,
    val objects: List<CapturedObject> = emptyList(),
    val evidence: List<FrameEvidence> = emptyList(),
    val belowQualityBar: Boolean = false,
    val qualityNote: String? = null,
)

/**
 * The single JSON job record produced by one walk-through: best-frame evidence,
 * extracted fields (each with a confidence score via [CapturedObject]), and the
 * draft estimate line items. This is the app's primary deliverable artifact.
 */
@Serializable
data class JobRecord(
    val jobId: String,
    val createdAt: String,
    val site: String? = null,
    val captures: List<Capture> = emptyList(),
    val lineItems: List<LineItem> = emptyList(),
)

/** Canonical JSON encoding for job records: pretty, stable, tolerant of schema growth. */
object JobRecordJson {
    val format: Json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun encode(record: JobRecord): String = format.encodeToString(JobRecord.serializer(), record)
    fun decode(text: String): JobRecord = format.decodeFromString(JobRecord.serializer(), text)
}
