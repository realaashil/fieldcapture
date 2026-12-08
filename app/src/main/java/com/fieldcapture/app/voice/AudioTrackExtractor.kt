package com.fieldcapture.app.voice

// AudioTrackExtractor — isolates the audio track of the walk-through clip on-device.
//
// The mock camera is fed a video file; to transcribe what the tech said we need just its audio.
// MediaExtractor + MediaMuxer remux the first audio track into a small .m4a without re-encoding,
// which Deepgram accepts directly (audio/mp4). Returns null when the clip has no audio track, so the
// caller can report that honestly instead of posting silence to the STT service.

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

object AudioTrackExtractor {

    const val CONTENT_TYPE = "audio/mp4"

    /** Remux the first audio track of [input] into an .m4a under [outDir]; null if there is none. */
    fun extractM4a(input: File, outDir: File): File? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(input.absolutePath)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            if (trackIndex < 0 || format == null) return null

            extractor.selectTrack(trackIndex)
            val out = File(outDir, "walkthrough-audio.m4a")
            val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val dstTrack = muxer.addTrack(format)
            muxer.start()

            val maxInput = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(64 * 1024)
            } else {
                1 shl 20
            }
            val buffer = ByteBuffer.allocate(maxInput)
            val info = MediaCodec.BufferInfo()
            try {
                while (true) {
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = extractor.sampleTime
                    info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    muxer.writeSampleData(dstTrack, buffer, info)
                    extractor.advance()
                }
            } finally {
                muxer.stop()
                muxer.release()
            }
            return if (out.length() > 0L) out else null
        } finally {
            extractor.release()
        }
    }
}
