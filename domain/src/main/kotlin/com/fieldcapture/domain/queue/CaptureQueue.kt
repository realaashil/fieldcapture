package com.fieldcapture.domain.queue

import com.fieldcapture.domain.job.FrameEvidence
import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A capture that has been recorded but not yet processed (e.g. taken while offline).
 * Holds the spoken transcript/intent, the names of the best-frame files kept on disk, and
 * the on-device [evidence] trail (gate scores) — enough to run extraction later and emit a
 * complete job record, losing nothing.
 */
@Serializable
data class PendingCapture(
    val id: String,
    val createdAtMillis: Long,
    val seqNanos: Long,
    val transcript: String,
    val intent: String? = null,
    val frameFiles: List<String> = emptyList(),
    val evidence: List<FrameEvidence> = emptyList(),
    val belowQualityBar: Boolean = false,
    val qualityNote: String? = null,
)

/** Durable FIFO queue of captures awaiting processing. */
interface CaptureQueue {
    fun enqueue(
        transcript: String,
        intent: String?,
        frames: List<ByteArray>,
        evidence: List<FrameEvidence> = emptyList(),
        belowQualityBar: Boolean = false,
        qualityNote: String? = null,
    ): PendingCapture
    fun pending(): List<PendingCapture>
    fun frames(capture: PendingCapture): List<ByteArray>
    fun remove(id: String)
    fun size(): Int
}

/**
 * File-backed [CaptureQueue] — the "lose nothing" store. Each capture is a metadata
 * `<id>.json` plus its `<id>-f<n>` frame files in [dir]. Frames are written **before**
 * the metadata, so any capture that `pending()` lists is guaranteed to have its frames
 * on disk; a crash mid-enqueue leaves at worst orphan frame files, never a dangling
 * entry. Reads come straight from the directory, so the queue survives process death —
 * a fresh instance over the same [dir] sees everything previously enqueued.
 *
 * Pure JVM (java.io): runs in the Android app against filesDir and in unit tests against
 * a temp dir, identically.
 */
class FileCaptureQueue(private val dir: File) : CaptureQueue {

    init {
        dir.mkdirs()
    }

    override fun enqueue(
        transcript: String,
        intent: String?,
        frames: List<ByteArray>,
        evidence: List<FrameEvidence>,
        belowQualityBar: Boolean,
        qualityNote: String?,
    ): PendingCapture {
        val id = "%013d-%s".format(System.currentTimeMillis(), UUID.randomUUID().toString().take(8))
        val frameNames = frames.mapIndexed { i, bytes ->
            val name = "$id-f$i"
            File(dir, name).writeBytes(bytes) // frames first
            name
        }
        val capture = PendingCapture(
            id = id,
            createdAtMillis = System.currentTimeMillis(),
            seqNanos = System.nanoTime(),
            transcript = transcript,
            intent = intent,
            frameFiles = frameNames,
            evidence = evidence,
            belowQualityBar = belowQualityBar,
            qualityNote = qualityNote,
        )
        // Metadata last + atomic rename, so the entry only becomes visible once complete.
        val tmp = File(dir, "$id.json.tmp")
        tmp.writeText(JSON.encodeToString(PendingCapture.serializer(), capture))
        tmp.renameTo(File(dir, "$id.json"))
        return capture
    }

    override fun pending(): List<PendingCapture> =
        (dir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
            .mapNotNull { runCatching { JSON.decodeFromString(PendingCapture.serializer(), it.readText()) }.getOrNull() }
            .sortedWith(compareBy({ it.createdAtMillis }, { it.seqNanos }))

    override fun frames(capture: PendingCapture): List<ByteArray> =
        capture.frameFiles.map { File(dir, it).readBytes() }

    override fun remove(id: String) {
        (dir.listFiles { f -> f.name == "$id.json" || f.name.startsWith("$id-f") } ?: emptyArray())
            .forEach { it.delete() }
    }

    override fun size(): Int = dir.listFiles { f -> f.name.endsWith(".json") }?.size ?: 0

    private companion object {
        val JSON = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    }
}
