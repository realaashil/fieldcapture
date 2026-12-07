package com.fieldcapture.domain.extract

import kotlinx.serialization.Serializable

/** A value extracted by the vision model, paired with a 0..1 confidence. */
@Serializable
data class Scored<out T>(val value: T?, val confidence: Double)

/**
 * One object the vision model identified in a capture — fully generic.
 *
 * There is no fixed object taxonomy: the model finds **any number** of objects,
 * **names** each itself ([name], e.g. "water heater", "north wall drywall",
 * "water-swollen cabinet toe-kick"), optionally assigns a free-form [category],
 * and returns an **open map** of named, scored [fields]. Nothing here is specific
 * to nameplates/damage/notes; the spoken command is only a soft intent hint to the
 * prompt. [FieldKeys] lists conventional keys the prompt asks for, but any key is allowed.
 */
@Serializable
data class CapturedObject(
    val name: Scored<String>,
    val category: Scored<String>? = null,
    val fields: Map<String, Scored<String>> = emptyMap(),
) {
    fun field(key: String): Scored<String>? = fields[key]
    fun text(key: String): String? = fields[key]?.value
    fun number(key: String): Double? = fields[key]?.value?.trim()?.toDoubleOrNull()
    fun has(key: String): Boolean = fields.containsKey(key)

    /** Name + category + all field values, lowercased — for generic keyword matching. */
    fun searchText(): String = buildString {
        append(name.value.orEmpty()).append(' ')
        append(category?.value.orEmpty()).append(' ')
        fields.values.forEach { append(it.value.orEmpty()).append(' ') }
    }.lowercase()
}

/** Conventional (not enforced) field keys the extraction prompt asks for when relevant. */
object FieldKeys {
    const val MAKE = "make"
    const val MODEL = "model"
    const val SERIAL = "serial"
    const val MANUFACTURE_DATE = "manufacture_date"
    const val ROOM = "room"
    const val SURFACE = "surface"
    const val DAMAGE_TYPE = "damage_type"
    const val ROUGH_SIZE_SQFT = "rough_size_sqft"
    const val TEXT = "text"
}
