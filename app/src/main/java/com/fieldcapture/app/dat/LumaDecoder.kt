package com.fieldcapture.app.dat

// LumaDecoder - turns DAT's compressed HEVC frames into GrayFrames for the quality gate.
//
// A second [HevcDecoder] decodes to an ImageReader(YUV_420_888) surface instead of the screen;
// each decoded Image's Y plane is copied (respecting rowStride) into a GrayFrame and handed to
// [onFrame]. This is the bridge from the DAT camera stream to the pure-JVM :domain core loop.

import android.graphics.ImageFormat
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.fieldcapture.domain.quality.GrayFrame

class LumaDecoder(private val onFrame: (GrayFrame, Long) -> Unit) {

    companion object {
        private const val TAG = "LumaDecoder"
        private const val MAX_IMAGES = 4
    }

    private var imageReader: ImageReader? = null
    private var decoder: HevcDecoder? = null
    private var readerThread: HandlerThread? = null
    @Volatile private var width = 0
    @Volatile private var height = 0
    @Volatile private var lastPtsUs = 0L

    /** Feed one compressed HEVC access unit. Lazily builds the decoder once dimensions are known. */
    fun decodeFrame(data: ByteArray, width: Int, height: Int, presentationTimeUs: Long) {
        if (decoder == null && width > 0 && height > 0) {
            startDecoder(width, height)
        }
        lastPtsUs = presentationTimeUs
        decoder?.decodeFrame(data, presentationTimeUs)
    }

    private fun startDecoder(w: Int, h: Int) {
        width = w
        height = h
        val thread = HandlerThread("LumaImageReader").apply { start() }
        readerThread = thread
        val handler = Handler(thread.looper)
        val reader = ImageReader.newInstance(w, h, ImageFormat.YUV_420_888, MAX_IMAGES)
        reader.setOnImageAvailableListener({ r -> drain(r) }, handler)
        imageReader = reader
        decoder = HevcDecoder().also { it.start(w, h, reader.surface) }
        Log.d(TAG, "Luma decoder started at ${w}x$h")
    }

    private fun drain(reader: ImageReader) {
        var image: Image? = null
        try {
            image = reader.acquireLatestImage() ?: return
            onFrame(toGrayFrame(image), lastPtsUs)
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to read luma image: ${e.message}", e)
        } finally {
            image?.close()
        }
    }

    private fun toGrayFrame(image: Image): GrayFrame {
        val w = image.width
        val h = image.height
        val yPlane = image.planes[0]
        val rowStride = yPlane.rowStride
        val buffer = yPlane.buffer
        val luma = ByteArray(w * h)
        if (rowStride == w) {
            buffer.get(luma, 0, w * h)
        } else {
            for (row in 0 until h) {
                buffer.position(row * rowStride)
                buffer.get(luma, row * w, w)
            }
        }
        return GrayFrame(w, h, luma)
    }

    fun stop() {
        try {
            decoder?.stop()
        } catch (_: Throwable) {}
        decoder = null
        try {
            imageReader?.close()
        } catch (_: Throwable) {}
        imageReader = null
        readerThread?.quitSafely()
        readerThread = null
    }
}
