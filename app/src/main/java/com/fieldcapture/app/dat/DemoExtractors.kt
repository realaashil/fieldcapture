package com.fieldcapture.app.dat

// DemoExtractors - offline, deterministic stand-ins for the cloud VLM.
//
// FieldCapture's extraction is pluggable (see :domain Extractor). The live demo has no network/API
// key, so it feeds the core loop a [MockExtractor] whose output matches the bundled walk-through
// clip's two scenes. CaptureUiState.extractorLabel = "mock" keeps this honest in the UI. The real
// GeminiExtractor is a drop-in replacement; nothing here lives in :domain.

import com.fieldcapture.domain.extract.CapturedObject
import com.fieldcapture.domain.extract.Extractor
import com.fieldcapture.domain.extract.FieldKeys
import com.fieldcapture.domain.extract.MockExtractor
import com.fieldcapture.domain.extract.Scored

object DemoExtractors {

    const val LABEL = "mock"

    /** Pick a demo extractor from the spoken transcript (a soft intent hint, nothing enforced). */
    fun forTranscript(transcript: String): Extractor {
        val t = transcript.lowercase()
        return when {
            listOf("nameplate", "heater", "model", "serial", "appliance", "equipment").any { it in t } ->
                MockExtractor.returning(nameplate())
            "note" in t ->
                MockExtractor.returning(note(transcript))
            listOf("damage", "wall", "water", "mold", "leak", "stain", "drywall").any { it in t } ->
                MockExtractor.returning(damage())
            else ->
                MockExtractor.returning(nameplate())
        }
    }

    private fun nameplate() = CapturedObject(
        name = Scored("water heater", 0.96),
        category = Scored("appliance", 0.90),
        fields = mapOf(
            FieldKeys.MAKE to Scored("RHEEM", 0.95),
            FieldKeys.MODEL to Scored("XE40M06ST45U1", 0.86),
            FieldKeys.SERIAL to Scored("1609R123456", 0.80),
            FieldKeys.MANUFACTURE_DATE to Scored("2016-09", 0.78),
        ),
    )

    private fun damage() = CapturedObject(
        name = Scored("north wall drywall", 0.90),
        category = Scored("surface", 0.85),
        fields = mapOf(
            FieldKeys.ROOM to Scored("kitchen", 0.90),
            FieldKeys.SURFACE to Scored("drywall", 0.92),
            FieldKeys.DAMAGE_TYPE to Scored("water", 0.88),
            FieldKeys.ROUGH_SIZE_SQFT to Scored("6", 0.70),
        ),
    )

    private fun note(transcript: String): CapturedObject {
        val body = transcript.substringAfter("note", "")
            .trim()
            .removePrefix(":")
            .trim()
            .ifEmpty { transcript.trim() }
        return CapturedObject(
            name = Scored("note", 0.90),
            fields = mapOf(FieldKeys.TEXT to Scored(body, 0.90)),
        )
    }
}
