package com.fieldcapture.domain.extract

/**
 * Input to the vision extractor: the kept best frames (encoded image bytes, e.g. JPEG)
 * plus the spoken intent/transcript as a soft hint. Generic — nothing nameplate-specific.
 */
data class ExtractionRequest(
    val images: List<ByteArray>,
    val intent: String? = null,
    val transcript: String? = null,
)

/** What the extractor returns: the objects it named, with open scored fields. */
data class CaptureExtraction(
    val objects: List<CapturedObject>,
)

/**
 * Pluggable vision extractor. The production implementation calls a cloud VLM
 * (Gemini Flash by default) with the best frames and a prompt that asks it to name
 * any number of objects and fill open scored fields. [MockExtractor] is the offline
 * test/demo double so the whole core loop runs without a network or API key.
 */
interface Extractor {
    suspend fun extract(request: ExtractionRequest): CaptureExtraction
}

/** Deterministic, offline extractor for tests and the no-network demo path. */
class MockExtractor(
    private val respond: (ExtractionRequest) -> CaptureExtraction,
) : Extractor {
    override suspend fun extract(request: ExtractionRequest): CaptureExtraction = respond(request)

    companion object {
        /** Always returns the given objects, regardless of the frames. */
        fun returning(vararg objects: CapturedObject): MockExtractor =
            MockExtractor { CaptureExtraction(objects.toList()) }
    }
}
