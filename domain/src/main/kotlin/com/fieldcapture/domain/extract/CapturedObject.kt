package com.fieldcapture.domain.extract

/** A value extracted by the vision model, paired with a 0..1 confidence. */
data class Scored<out T>(val value: T?, val confidence: Double)

/** Which spoken command produced a capture (the intent, not a fixed object type). */
enum class CaptureKind { NAMEPLATE, DAMAGE, NOTE }

/**
 * One object the vision model identified in a capture.
 *
 * The model is free to find **any number** of objects per capture and to **name**
 * each one itself ([name] is LLM-generated, e.g. "water heater", "north wall
 * drywall", "water-swollen cabinet toe-kick"). [fields] is an open map of named,
 * scored attributes — the model returns whatever applies, so nothing here is a
 * fixed schema. [FieldKeys] lists the conventional keys we prompt for, but the map
 * may hold others.
 */
data class CapturedObject(
    val name: Scored<String>,
    val kind: CaptureKind,
    val fields: Map<String, Scored<String>> = emptyMap(),
) {
    fun field(key: String): Scored<String>? = fields[key]
    fun text(key: String): String? = fields[key]?.value
    /** Parse a field as a number if it looks like one (e.g. rough size). */
    fun number(key: String): Double? = fields[key]?.value?.trim()?.toDoubleOrNull()
}

/** Conventional (not enforced) field keys the extraction prompt asks for. */
object FieldKeys {
    // nameplate
    const val MAKE = "make"
    const val MODEL = "model"
    const val SERIAL = "serial"
    const val MANUFACTURE_DATE = "manufacture_date"
    // damage
    const val ROOM = "room"
    const val SURFACE = "surface"
    const val DAMAGE_TYPE = "damage_type"
    const val ROUGH_SIZE_SQFT = "rough_size_sqft"
    // note
    const val TEXT = "text"
}
