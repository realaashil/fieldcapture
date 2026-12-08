package com.fieldcapture.app.video

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.File

/**
 * Transcodes a user-picked video (typically H.264) to **HEVC/mp4**, which is the format the DAT
 * Mock Device Kit's video-file camera source streams on Android. The audio track is copied through
 * unchanged (the walk-through narration the STT reads).
 *
 * Buffer-mode: the device's software HEVC encoder (`c2.android.hevc.encoder`) takes YUV420 buffers,
 * not a Surface, so we decode to [Image]s and copy them plane-by-plane (respecting row/pixel
 * strides, which handles planar vs semi-planar) into the encoder's input [Image]s. No GL, no
 * Surface — slower, but correct on the emulator where no Surface-input HEVC encoder exists.
 *
 * Pure framework code; runs off the main thread.
 */
object HevcVideoTranscoder {
    private const val TAG = "HevcTranscoder"
    private const val OUT_MIME = "video/hevc"
    private const val TIMEOUT_US = 10_000L

    // We re-sample to a CONSTANT frame rate with uniform presentation timestamps. This matters for
    // playback alignment: the DAT mock plays the file's frames at a fixed rate, so if the output
    // were variable-rate (or under-populated), one loop of the clip would span less wall-time than
    // the audio, and notes spoken late in the walk-through would be captured against frames from the
    // NEXT loop (wrong object). A true CFR output at TARGET_FPS makes streamed-pts == content-time,
    // so a note's audio timestamp lands on the frame the tech was actually looking at. Keeping it
    // modest also roughly halves the (software) transcode time vs the source rate.
    private const val TARGET_FPS = 24
    private const val FRAME_INTERVAL_US = 1_000_000L / TARGET_FPS

    data class Result(val ok: Boolean, val reason: String? = null)

    /** True if this device can encode HEVC at all (false on a stripped emulator image). */
    fun hasHevcEncoder(): Boolean = runCatching {
        MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.any { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(OUT_MIME, ignoreCase = true) }
        }
    }.getOrDefault(false)

    fun transcode(input: File, output: File): Result {
        if (!hasHevcEncoder()) return Result(false, "This device has no HEVC encoder.")
        if (output.exists()) output.delete()

        var extractor: MediaExtractor? = null
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        try {
            extractor = MediaExtractor().apply { setDataSource(input.absolutePath) }
            val videoTrack = findTrack(extractor, "video/")
                ?: return Result(false, "No video track in the selected file.")
            val audioTrack = findTrack(extractor, "audio/")

            val inFormat = extractor.getTrackFormat(videoTrack)
            val inMime = inFormat.getString(MediaFormat.KEY_MIME)!!
            val width = inFormat.getInteger(MediaFormat.KEY_WIDTH)
            val height = inFormat.getInteger(MediaFormat.KEY_HEIGHT)
            extractor.selectTrack(videoTrack)

            val outFormat = MediaFormat.createVideoFormat(OUT_MIME, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, (width.toLong() * height * TARGET_FPS / 8).toInt().coerceIn(2_000_000, 12_000_000))
                setInteger(MediaFormat.KEY_FRAME_RATE, TARGET_FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            encoder = MediaCodec.createEncoderByType(OUT_MIME).apply {
                configure(outFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            decoder = MediaCodec.createDecoderByType(inMime).apply {
                inFormat.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                configure(inFormat, null, null, 0)
                start()
            }

            muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            // Audio copied through unchanged, on its own extractor so its reads don't disturb video.
            var audioExtractor: MediaExtractor? = null
            var audioInFormat: MediaFormat? = null
            if (audioTrack != null) {
                audioExtractor = MediaExtractor().apply { setDataSource(input.absolutePath); selectTrack(audioTrack) }
                audioInFormat = extractor.getTrackFormat(audioTrack)
            }

            val info = MediaCodec.BufferInfo()
            var muxVideo = -1
            var muxAudio = -1
            var muxerStarted = false
            var extractorDone = false
            var decoderDone = false
            var encoderDone = false
            var frames = 0
            // Next uniform output slot (CFR). Each decoded frame fills every slot up to its pts.
            var nextOutUs = 0L

            while (!encoderDone) {
                // 1) Feed decoder from the extractor.
                if (!extractorDone) {
                    val inIndex = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        val buf = decoder.getInputBuffer(inIndex)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            extractorDone = true
                        } else {
                            decoder.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                // 2) Drain a decoded frame and hand it to the encoder (never dropping one).
                if (!decoderDone) {
                    val outIndex = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
                    if (outIndex >= 0) {
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        val pts = info.presentationTimeUs
                        // CFR re-sample: emit THIS frame at every uniform slot up to its pts, so the
                        // output has one frame per 1/TARGET_FPS with pts == content time. Frames that
                        // don't reach the next slot are dropped; gaps longer than a slot repeat a frame.
                        if (info.size > 0 && pts >= nextOutUs) {
                            val src = decoder.getOutputImage(outIndex)
                            if (src != null) {
                                while (nextOutUs <= pts) {
                                    feedEncoderImage(encoder, src, nextOutUs) { drainEncoder(encoder!!, muxer!!, info, muxVideo, muxerStarted) }
                                    nextOutUs += FRAME_INTERVAL_US
                                }
                            }
                        }
                        decoder.releaseOutputBuffer(outIndex, false)
                        if (eos) {
                            decoderDone = true
                            signalEncoderEos(encoder, pts) { drainEncoder(encoder!!, muxer!!, info, muxVideo, muxerStarted) }
                        }
                    }
                }

                // 3) Drain encoder output to the muxer.
                val encOut = encoder.dequeueOutputBuffer(info, TIMEOUT_US)
                if (encOut == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    muxVideo = muxer.addTrack(encoder.outputFormat)
                    if (audioInFormat != null) muxAudio = muxer.addTrack(audioInFormat)
                    muxer.start()
                    muxerStarted = true
                } else if (encOut >= 0) {
                    val encBuf = encoder.getOutputBuffer(encOut)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && muxerStarted) {
                        encBuf.position(info.offset)
                        encBuf.limit(info.offset + info.size)
                        muxer.writeSampleData(muxVideo, encBuf, info)
                        frames++
                    }
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    encoder.releaseOutputBuffer(encOut, false)
                    if (eos) encoderDone = true
                }
            }

            // Copy the audio track verbatim now that the muxer is running.
            if (audioExtractor != null && muxAudio >= 0 && muxerStarted) {
                copyAudio(audioExtractor, muxer, muxAudio, audioInFormat!!)
            }
            audioExtractor?.release()

            muxer.stop()
            Log.d(TAG, "transcoded ${input.name} -> ${output.name}: $frames HEVC frames, ${output.length()} bytes")
            return if (frames > 0) Result(true) else Result(false, "Produced no video frames.")
        } catch (e: Exception) {
            Log.w(TAG, "transcode failed: ${e.message}", e)
            return Result(false, e.message ?: "transcode error")
        } finally {
            runCatching { decoder?.stop() }; runCatching { decoder?.release() }
            runCatching { encoder?.stop() }; runCatching { encoder?.release() }
            runCatching { muxer?.release() }
            runCatching { extractor?.release() }
        }
    }

    private fun findTrack(extractor: MediaExtractor, prefix: String): Int? =
        (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(prefix) == true
        }

    /** Get an encoder input buffer (draining encoder output while we wait), copy [src] in, queue it. */
    private inline fun feedEncoderImage(encoder: MediaCodec, src: Image, ptsUs: Long, drain: () -> Unit) {
        var encIn = encoder.dequeueInputBuffer(TIMEOUT_US)
        var guard = 0
        while (encIn < 0 && guard++ < 200) {
            drain()
            encIn = encoder.dequeueInputBuffer(TIMEOUT_US)
        }
        if (encIn < 0) return
        val dst = encoder.getInputImage(encIn)
        if (dst == null) {
            encoder.queueInputBuffer(encIn, 0, 0, ptsUs, 0)
            return
        }
        copyImage(src, dst)
        val w = minOf(src.width, dst.width)
        val h = minOf(src.height, dst.height)
        encoder.queueInputBuffer(encIn, 0, w * h * 3 / 2, ptsUs, 0)
    }

    private inline fun signalEncoderEos(encoder: MediaCodec, ptsUs: Long, drain: () -> Unit) {
        var encIn = encoder.dequeueInputBuffer(TIMEOUT_US)
        var guard = 0
        while (encIn < 0 && guard++ < 200) {
            drain()
            encIn = encoder.dequeueInputBuffer(TIMEOUT_US)
        }
        if (encIn >= 0) encoder.queueInputBuffer(encIn, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
    }

    /** Non-blocking single drain of encoder output into the muxer (best-effort while waiting). */
    private fun drainEncoder(encoder: MediaCodec, muxer: MediaMuxer, info: MediaCodec.BufferInfo, muxVideo: Int, started: Boolean) {
        if (!started || muxVideo < 0) return
        val idx = encoder.dequeueOutputBuffer(info, 0)
        if (idx >= 0) {
            val buf = encoder.getOutputBuffer(idx)!!
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
            if (info.size > 0) {
                buf.position(info.offset); buf.limit(info.offset + info.size)
                muxer.writeSampleData(muxVideo, buf, info)
            }
            encoder.releaseOutputBuffer(idx, false)
        }
    }

    /**
     * Copy YUV420 [src] → [dst]. Fast path (the common case: decoder and encoder are both
     * `c2.android.*` with identical layout) bulk-copies each plane. Otherwise a per-row copy
     * (planar) or per-pixel copy (mismatched semi-planar) keeps it correct if slower.
     */
    private fun copyImage(src: Image, dst: Image) {
        val w = minOf(src.width, dst.width)
        val h = minOf(src.height, dst.height)
        for (p in 0 until 3) {
            val sp = src.planes[p]
            val dp = dst.planes[p]
            val sBuf = sp.buffer.duplicate()
            val dBuf = dp.buffer.duplicate()
            val sRow = sp.rowStride
            val dRow = dp.rowStride
            val sPix = sp.pixelStride
            val dPix = dp.pixelStride
            val planeW = if (p == 0) w else w / 2
            val planeH = if (p == 0) h else h / 2
            if (sRow == dRow && sPix == dPix) {
                // Identical layout — one bulk transfer (padding bytes copied too; harmless).
                sBuf.rewind(); dBuf.rewind()
                val n = minOf(sBuf.remaining(), dBuf.remaining())
                val tmp = ByteArray(n)
                sBuf.get(tmp, 0, n)
                dBuf.put(tmp, 0, n)
            } else if (sPix == 1 && dPix == 1) {
                val row = ByteArray(planeW)
                for (y in 0 until planeH) {
                    sBuf.position(y * sRow)
                    sBuf.get(row, 0, planeW)
                    dBuf.position(y * dRow)
                    dBuf.put(row, 0, planeW)
                }
            } else {
                for (y in 0 until planeH) {
                    var s = y * sRow
                    var d = y * dRow
                    for (x in 0 until planeW) {
                        sBuf.position(s)
                        dBuf.position(d)
                        dBuf.put(sBuf.get())
                        s += sPix
                        d += dPix
                    }
                }
            }
        }
    }

    private fun copyAudio(extractor: MediaExtractor, muxer: MediaMuxer, track: Int, format: MediaFormat) {
        val maxInput = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
            format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
        } else 256 * 1024
        val buffer = java.nio.ByteBuffer.allocate(maxInput)
        val info = MediaCodec.BufferInfo()
        while (true) {
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            info.offset = 0
            info.size = size
            info.presentationTimeUs = extractor.sampleTime
            info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            muxer.writeSampleData(track, buffer, info)
            extractor.advance()
        }
    }
}
