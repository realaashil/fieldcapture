package com.fieldcapture.app.dat

// HEVC NAL-unit parsing + parameter-set accumulation.
//
// Sample-derived: lifted from the DAT CameraAccess sample's VideoCaptureHandler.kt
// (Copyright (c) Meta Platforms, Inc.; licensed under the sample's LICENSE). The DAT
// SDK delivers compressed HEVC access units on Stream.videoStream; these helpers find the
// VPS/SPS/PPS so a decoder started at stream start is primed with a complete codec config.

internal const val HEVC_NAL_VPS = 32
internal const val HEVC_NAL_SPS = 33
internal const val HEVC_NAL_PPS = 34
internal const val HEVC_NAL_IRAP_FIRST = 16
internal const val HEVC_NAL_IRAP_LAST = 21

internal fun isHevcKeyFrame(data: ByteArray): Boolean {
    forEachNalUnit(data) { _, nalType, _ ->
        if (nalType in HEVC_NAL_IRAP_FIRST..HEVC_NAL_IRAP_LAST) return true
    }
    return false
}

private fun startsWithStartCode(data: ByteArray, offset: Int): Boolean {
    if (offset + 2 >= data.size) return false
    if (data[offset] != 0.toByte() || data[offset + 1] != 0.toByte()) return false
    if (data[offset + 2] == 1.toByte()) return true
    return offset + 3 < data.size && data[offset + 2] == 0.toByte() && data[offset + 3] == 1.toByte()
}

internal inline fun forEachNalUnit(
    data: ByteArray,
    action: (startCodeOffset: Int, nalType: Int, nextNalOffset: Int) -> Unit,
) {
    val nalStarts = mutableListOf<Pair<Int, Int>>()
    var i = 0
    while (i < data.size - 3) {
        if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) {
            val startCodeLen: Int
            if (data[i + 2] == 1.toByte()) {
                startCodeLen = 3
            } else if (i + 3 < data.size && data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()) {
                startCodeLen = 4
            } else {
                i++
                continue
            }
            val nalHeaderOffset = i + startCodeLen
            if (nalHeaderOffset < data.size && !startsWithStartCode(data, nalHeaderOffset)) {
                val nalType = (data[nalHeaderOffset].toInt() and 0x7E) shr 1
                nalStarts.add(i to nalType)
            }
            i = nalHeaderOffset
        } else {
            i++
        }
    }

    for (idx in nalStarts.indices) {
        val (offset, nalType) = nalStarts[idx]
        val nextOffset = if (idx + 1 < nalStarts.size) nalStarts[idx + 1].first else data.size
        action(offset, nalType, nextOffset)
    }
}

/**
 * Accumulates the HEVC parameter sets (VPS/SPS/PPS) seen across a stream so a decoder started
 * mid-stream still gets a complete codec-specific-data set. Sample-derived
 * (DAT CameraAccess sample). Thread-safe.
 */
class HevcParameterSetCollector {
    private val lock = Any()
    private val parameterSets = linkedMapOf<Int, ByteArray>()

    fun offer(frame: ByteArray) {
        synchronized(lock) {
            forEachNalUnit(frame) { startCodeOffset, nalType, nextOffset ->
                if (nalType == HEVC_NAL_VPS || nalType == HEVC_NAL_SPS || nalType == HEVC_NAL_PPS) {
                    parameterSets[nalType] = frame.copyOfRange(startCodeOffset, nextOffset)
                }
            }
        }
    }

    fun complete(): ByteArray? {
        synchronized(lock) {
            val vps = parameterSets[HEVC_NAL_VPS] ?: return null
            val sps = parameterSets[HEVC_NAL_SPS] ?: return null
            val pps = parameterSets[HEVC_NAL_PPS] ?: return null
            return vps + sps + pps
        }
    }

    fun reset() {
        synchronized(lock) { parameterSets.clear() }
    }
}
