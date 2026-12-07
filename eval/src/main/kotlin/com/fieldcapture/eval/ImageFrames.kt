package com.fieldcapture.eval

import com.fieldcapture.domain.quality.GrayFrame
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Decodes fixture image files into the same [GrayFrame] (luma plane) the on-device
 * quality gate grades, so the eval harness scores frames with the exact production
 * metrics. Pure JVM (javax.imageio) — no Android.
 */
object ImageFrames {

    /** Load an image file and return its luma plane. */
    fun load(file: File): GrayFrame {
        val img = ImageIO.read(file) ?: error("cannot decode image: ${file.path}")
        return toGray(img)
    }

    /** Rec.601 luma of each pixel, 0..255, row-major. */
    fun toGray(img: BufferedImage): GrayFrame {
        val w = img.width
        val h = img.height
        val luma = ByteArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val rgb = img.getRGB(x, y)
                val r = (rgb ushr 16) and 0xFF
                val g = (rgb ushr 8) and 0xFF
                val b = rgb and 0xFF
                val yv = (0.299 * r + 0.587 * g + 0.114 * b).toInt().coerceIn(0, 255)
                luma[y * w + x] = yv.toByte()
            }
        }
        return GrayFrame(w, h, luma)
    }

    /** Raw bytes of an image file (sent to the VLM as-is). */
    fun bytes(file: File): ByteArray = file.readBytes()
}
