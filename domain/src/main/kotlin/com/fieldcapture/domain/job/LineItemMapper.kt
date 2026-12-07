package com.fieldcapture.domain.job

import com.fieldcapture.domain.extract.Observation

/**
 * Maps observations from a walk-through to a de-duplicated list of draft line items.
 * Rules are intentionally simple and explainable (every item carries a [LineItem.rationale]);
 * identical codes across observations merge, summing quantity.
 */
class LineItemMapper {

    fun map(observations: List<Observation>): List<LineItem> {
        val acc = LinkedHashMap<String, LineItem>()

        fun add(code: String, quantity: Double, rationale: String) {
            val spec = LineItemCatalog.spec(code)
            val item = LineItem(code, spec.description, quantity, spec.unit, rationale)
            acc.merge(code, item) { a, b -> a.copy(quantity = a.quantity + b.quantity) }
        }

        for (obs in observations) {
            when (obs) {
                is Observation.Damage -> addDamage(obs, ::add)
                is Observation.Nameplate -> addNameplate(obs, ::add)
                is Observation.Note -> addNote(obs, ::add)
            }
        }
        return acc.values.toList()
    }

    private inline fun addDamage(d: Observation.Damage, add: (String, Double, String) -> Unit) {
        val area = d.roughSizeSqFt.value ?: 0.0
        val surface = d.surface.value?.lowercase().orEmpty()
        val type = d.damageType.value?.lowercase().orEmpty()
        val where = "${d.surface.value ?: "surface"} damage (${d.damageType.value ?: "unknown"})"

        when {
            "ceiling" in surface -> add("REMOVE_REPLACE_CEILING_DRYWALL", area, where)
            "subfloor" in surface -> add("REPLACE_SUBFLOOR", area, where)
            "carpet" in surface -> add("REMOVE_REPLACE_CARPET", area, where)
            "floor" in surface -> add("REMOVE_REPLACE_FLOORING", area, where)
            "drywall" in surface || "wall" in surface -> add("REMOVE_REPLACE_DRYWALL", area, where)
            else -> add("GENERAL_DEMOLITION", area, where)
        }

        val waterLike = listOf("water", "stain", "moisture", "flood", "leak").any { it in type }
        if (waterLike || "mold" in type) {
            add("ANTIMICROBIAL_TREATMENT", area, "moisture/microbial risk from $type")
            add("AIR_MOVER", DEFAULT_DRYING_DAYS, "structural drying")
            add("DEHUMIDIFIER", DEFAULT_DRYING_DAYS, "structural drying")
        }
        if ("mold" in type) {
            add("CONTAINMENT_BARRIER", 1.0, "contain mold during remediation")
        }
        add("DEBRIS_HAULING", 1.0, "dispose of removed material")
    }

    private inline fun addNameplate(n: Observation.Nameplate, add: (String, Double, String) -> Unit) {
        val equipment = n.equipment.value?.lowercase().orEmpty()
        val label = n.equipment.value ?: "appliance"
        when {
            equipment.isEmpty() -> Unit
            "water heater" in equipment -> add("REMOVE_REPLACE_WATER_HEATER", 1.0, "captured $label nameplate")
            else -> add("DETACH_RESET_APPLIANCE", 1.0, "captured $label nameplate")
        }
    }

    private inline fun addNote(note: Observation.Note, add: (String, Double, String) -> Unit) {
        if ("subfloor" in note.text.lowercase()) {
            add("INSPECT_SUBFLOOR", 1.0, "note: \"${note.text}\"")
        }
    }

    private companion object {
        const val DEFAULT_DRYING_DAYS = 3.0
    }
}
