package com.fieldcapture.app.dat

// LumaDecoder - turns DAT's compressed HEVC frames into GrayFrames for the quality gate.
//
// A second [HevcDecoder] decodes to an ImageReader(YUV_420_888) surface instead of the screen;
// each decoded Image's Y plane is copied (respecting rowStride) into a GrayFrame and handed to
// [onFrame]. This is the bridge from the DAT camera stream to the pure-JVM :domain core loop.

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.fieldcapture.domain.quality.GrayFrame
import java.io.ByteArrayOutputStream

/**
 * [onFrame] receives the grayscale frame (for the quality gate) and a JPEG of the same frame
 * (the real image bytes sent to the cloud VLM), with its presentation timestamp.
 */
class LumaDecoder(private val onFrame: (GrayFrame, ByteArray, Long) -> Unit) {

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
            onFrame(toGrayFrame(image), toJpeg(image), lastPtsUs)
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to read luma image: ${e.message}", e)
        } finally {
            image?.close()
        }
    }

    /** YUV_420_888 -> NV21 -> JPEG, the real image bytes handed to the VLM. */
    private fun toJpeg(image: Image, quality: Int = 80): ByteArray {
        val w = image.width
        val h = image.height
        val nv21 = yuv420ToNv21(image, w, h)
        val out = ByteArrayOutputStream()
        YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), quality, out)
        return out.toByteArray()
    }

    private fun yuv420ToNv21(image: Image, w: Int, h: Int): ByteArray {
        val nv21 = ByteArray(w * h * 3 / 2)
        // Y plane.
        val yPlane = image.planes[0]
        val yBuf = yPlane.buffer
        val yRow = yPlane.rowStride
        if (yRow == w) {
            yBuf.get(nv21, 0, w * h)
        } else {
            for (row in 0 until h) {
                yBuf.position(row * yRow)
                yBuf.get(nv21, row * w, w)
            }
        }
        // Interleave V,U (NV21 ordering) from the chroma planes, honoring row/pixel strides.
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val uRow = uPlane.rowStride
        val vRow = vPlane.rowStride
        val uPix = uPlane.pixelStride
        val vPix = vPlane.pixelStride
        val cw = w / 2
        val ch = h / 2
        var o = w * h
        for (row in 0 until ch) {
            var uIdx = row * uRow
            var vIdx = row * vRow
            for (col in 0 until cw) {
                nv21[o++] = vBuf.get(vIdx)
                nv21[o++] = uBuf.get(uIdx)
                uIdx += uPix
                vIdx += vPix
            }
        }
        return nv21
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
