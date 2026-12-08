package com.fieldcapture.domain.capture

/**
 * The frames whose presentation time lands within `halfWindowUs` of `centerUs`
 * (boundaries inclusive), preserving input order.
 *
 * This is how a time-stamped note ("this sink needs cleaning" at 11.7s) is turned into evidence:
 * instead of grabbing whatever is on screen when the note is delivered — which drifts with ASR and
 * replay latency and lands on the wrong frame on a moving camera — select the buffered frames around
 * the moment the words were actually spoken, then let the quality gate pick the best of them.
 */
fun framesWithin(frames: List<RawFrame>, centerUs: Long, halfWindowUs: Long): List<RawFrame> {
    val lo = centerUs - halfWindowUs
    val hi = centerUs + halfWindowUs
    return frames.filter { it.timeUs in lo..hi }
}
