package com.fieldcapture.domain.quality

/**
 * A single-channel 8-bit frame (the luma / Y plane of a YUV [VideoFrame]).
 * [luma] is row-major, length [width] * [height]; each byte is an unsigned 0..255 value.
 */
class GrayFrame(
    val width: Int,
    val height: Int,
    val luma: ByteArray,
) {
    init {
        require(width > 0 && height > 0) { "frame must be non-empty" }
        require(luma.size == width * height) {
            "luma size ${luma.size} != width*height ${width * height}"
        }
    }

    /** Unsigned luma value (0..255) at (x, y). */
    fun at(x: Int, y: Int): Int = luma[y * width + x].toInt() and 0xFF
}
