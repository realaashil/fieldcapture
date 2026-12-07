package com.fieldcapture.domain.job

import com.fieldcapture.domain.extract.CaptureKind
import com.fieldcapture.domain.extract.CapturedObject

/**
 * Deterministic baseline mapper: turns any number of [CapturedObject]s into a
 * de-duplicated list of draft line items. It matches flexibly on the
 * **LLM-generated object name** plus open fields (surface / damage type / note
 * text) rather than a fixed object taxonomy, so unfamiliar objects still map.
 *
 * This is the offline/eval baseline and a fallback; the online path can instead
 * let the vision model propose items directly from [LineItemCatalog]. Identical
 * codes across objects merge, summing quantity.
 */
class LineItemMapper {

    fun map(objects: List<CapturedObject>): List<LineItem> {
        val acc = LinkedHashMap<String, LineItem>()

        fun add(code: String, quantity: Double, rationale: String) {
            val spec = LineItemCatalog.spec(code)
            val item = LineItem(code, spec.description, quantity, spec.unit, rationale)
            acc.merge(code, item) { a, b -> a.copy(quantity = a.quantity + b.quantity) }
        }

        for (obj in objects) {
            when (obj.kind) {
                CaptureKind.DAMAGE -> addDamage(obj, ::add)
                CaptureKind.NAMEPLATE -> addNameplate(obj, ::add)
                CaptureKind.NOTE -> addNote(obj, ::add)
            }
        }
        return acc.values.toList()
    }

    private inline fun addDamage(obj: CapturedObject, add: (String, Double, String) -> Unit) {
        val area = obj.number("rough_size_sqft") ?: 0.0
        // Match on the LLM-generated name + the surface/type fields together.
        val surfaceText = "${obj.name.value.orEmpty()} ${obj.text("surface").orEmpty()}".lowercase()
        val type = obj.text("damage_type")?.lowercase().orEmpty()
        val where = "${obj.name.value ?: "surface"} (${obj.text("damage_type") ?: "unknown"})"

        when {
            "ceiling" in surfaceText -> add("REMOVE_REPLACE_CEILING_DRYWALL", area, where)
            "subfloor" in surfaceText -> add("REPLACE_SUBFLOOR", area, where)
            "carpet" in surfaceText -> add("REMOVE_REPLACE_CARPET", area, where)
            "floor" in surfaceText -> add("REMOVE_REPLACE_FLOORING", area, where)
            "drywall" in surfaceText || "wall" in surfaceText -> add("REMOVE_REPLACE_DRYWALL", area, where)
            else -> add("GENERAL_DEMOLITION", area, where)
        }

        val waterLike = listOf("water", "stain", "moisture", "flood", "leak").any { it in type }
        if (waterLike || "mold" in type) {
            add("ANTIMICROBIAL_TREATMENT", area, "moisture/microbial risk ($type)")
            add("AIR_MOVER", DEFAULT_DRYING_DAYS, "structural drying")
            add("DEHUMIDIFIER", DEFAULT_DRYING_DAYS, "structural drying")
        }
        if ("mold" in type) {
            add("CONTAINMENT_BARRIER", 1.0, "contain mold during remediation")
        }
        add("DEBRIS_HAULING", 1.0, "dispose of removed material")
    }

    private inline fun addNameplate(obj: CapturedObject, add: (String, Double, String) -> Unit) {
        val name = obj.name.value?.lowercase().orEmpty()
        val label = obj.name.value ?: "appliance"
        when {
            name.isBlank() -> Unit
            "water heater" in name -> add("REMOVE_REPLACE_WATER_HEATER", 1.0, "captured $label nameplate")
            else -> add("DETACH_RESET_APPLIANCE", 1.0, "captured $label nameplate")
        }
    }

    private inline fun addNote(obj: CapturedObject, add: (String, Double, String) -> Unit) {
        val text = (obj.text("text") ?: obj.name.value).orEmpty().lowercase()
        if ("subfloor" in text) {
            add("INSPECT_SUBFLOOR", 1.0, "note: \"${obj.text("text") ?: obj.name.value}\"")
        }
    }

    private companion object {
        const val DEFAULT_DRYING_DAYS = 3.0
    }
}
