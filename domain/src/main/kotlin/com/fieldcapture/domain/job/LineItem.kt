package com.fieldcapture.domain.job

import kotlinx.serialization.Serializable

/** A single draft estimate line item mapped from what was observed. */
@Serializable
data class LineItem(
    val code: String,
    val description: String,
    val quantity: Double,
    val unit: String,
    val rationale: String,
)

/**
 * Our own estimate line-item catalogue (restoration domain). 15 codes — within the
 * brief's "10 to 15". description + unit are fixed per code; quantity is computed
 * from the observation (area in sq ft, equipment count, or crew-days).
 */
object LineItemCatalog {
    data class Spec(val description: String, val unit: String)

    val specs: Map<String, Spec> = mapOf(
        "REMOVE_REPLACE_DRYWALL" to Spec("Remove and replace drywall", "sqft"),
        "REMOVE_REPLACE_CEILING_DRYWALL" to Spec("Remove and replace ceiling drywall", "sqft"),
        "REPLACE_SUBFLOOR" to Spec("Remove and replace subfloor", "sqft"),
        "REMOVE_REPLACE_CARPET" to Spec("Remove and replace carpet", "sqft"),
        "REMOVE_REPLACE_FLOORING" to Spec("Remove and replace flooring", "sqft"),
        "GENERAL_DEMOLITION" to Spec("General demolition of affected surface", "sqft"),
        "ANTIMICROBIAL_TREATMENT" to Spec("Apply antimicrobial treatment", "sqft"),
        "AIR_MOVER" to Spec("Air mover (per unit per day)", "day"),
        "DEHUMIDIFIER" to Spec("Dehumidifier (per unit per day)", "day"),
        "CONTAINMENT_BARRIER" to Spec("Erect containment barrier", "each"),
        "DEBRIS_HAULING" to Spec("Haul away debris", "each"),
        "CLEANING" to Spec("Clean affected surface or fixture", "each"),
        "REMOVE_REPLACE_WATER_HEATER" to Spec("Remove and replace water heater", "each"),
        "DETACH_RESET_APPLIANCE" to Spec("Detach and reset appliance", "each"),
        "INSPECT_SUBFLOOR" to Spec("Inspect subfloor for hidden damage", "each"),
    )

    fun spec(code: String): Spec =
        specs[code] ?: error("unknown line-item code: $code")
}
