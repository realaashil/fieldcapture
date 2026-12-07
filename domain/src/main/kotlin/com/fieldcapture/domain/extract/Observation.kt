package com.fieldcapture.domain.extract

/** A value extracted by the vision model, paired with a 0..1 confidence. */
data class Scored<out T>(val value: T?, val confidence: Double)

/** One thing observed during a walk-through — the structured output of a capture. */
sealed interface Observation {

    /** From "capture nameplate". */
    data class Nameplate(
        val make: Scored<String>,
        val model: Scored<String>,
        val serial: Scored<String>,
        val manufactureDate: Scored<String>,
        /** What the equipment is, e.g. "water heater" — drives appliance line items. */
        val equipment: Scored<String>,
    ) : Observation

    /** From "capture damage [room] [surface]". */
    data class Damage(
        val room: Scored<String>,
        val surface: Scored<String>,
        val damageType: Scored<String>,
        val roughSizeSqFt: Scored<Double>,
    ) : Observation

    /** From "note: [free text]" — free text plus any structured fields pulled from it. */
    data class Note(
        val text: String,
        val fields: Map<String, Scored<String>> = emptyMap(),
    ) : Observation
}
