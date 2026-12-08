package com.fieldcapture.domain.capture

/**
 * Picks which of the kept best frames to show as the primary evidence photo for a capture.
 *
 * The best-frame *selector* (on-device, quality + coverage) decides WHICH frames survive; this
 * decides which of those survivors best depicts the thing the tech actually named — a different
 * judgement, because the sharpest frame in the window isn't always the one that shows the subject
 * (the tech may name an object a beat after panning to it). The production implementation is a
 * calibrated decision model (Gemini Decision 1) that scores each candidate against the spoken note;
 * a no-op/default simply keeps the first (highest-quality) frame.
 *
 * Pure interface so the core loop stays testable and network-free; the Android layer supplies the
 * cloud-backed implementation.
 */
interface FrameChooser {
    /**
     * Return the index into [images] of the frame that best shows the subject described by
     * [transcript]. Must be in `0..images.lastIndex`; implementations that can't decide return 0.
     */
    suspend fun choose(transcript: String?, images: List<ByteArray>): Int
}
