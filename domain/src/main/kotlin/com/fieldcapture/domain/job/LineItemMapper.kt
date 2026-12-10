package com.fieldcapture.domain.job

import com.fieldcapture.domain.extract.CapturedObject
import com.fieldcapture.domain.extract.FieldKeys

/**
 * Deterministic, **generic** fallback mapper: turns any number of [CapturedObject]s
 * into a de-duplicated list of draft line items. Every object is treated the same
 * way — there is no nameplate/damage/note branching. It reads the LLM-generated
 * name/category and open fields and applies uniform keyword rules.
 *
 * This is the offline/eval baseline; the online path lets the vision model propose
 * items directly from [LineItemCatalog]. Identical codes merge, summing quantity.
 */
class LineItemMapper {

    fun map(objects: List<CapturedObject>): List<LineItem> {
        val acc = LinkedHashMap<String, LineItem>()

        fun add(code: String, quantity: Double, rationale: String) {
            val spec = LineItemCatalog.spec(code)
            acc.merge(code, LineItem(code, spec.description, quantity, spec.unit, rationale)) { a, b ->
                a.copy(quantity = a.quantity + b.quantity)
            }
        }

        for (obj in objects) {
            val nameCat = "${obj.name.value.orEmpty()} ${obj.category?.value.orEmpty()}".lowercase()
            val material = (obj.text(FieldKeys.SURFACE) ?: obj.name.value).orEmpty().lowercase()
            val condition = "${obj.text(FieldKeys.DAMAGE_TYPE).orEmpty()} ${obj.text("condition").orEmpty()}".lowercase()
            val area = obj.number(FieldKeys.ROUGH_SIZE_SQFT) ?: 0.0

            // Equipment is recognised purely from the object's own name/category.
            val equipment = when {
                "water heater" in nameCat -> "REMOVE_REPLACE_WATER_HEATER"
                APPLIANCE_WORDS.any { it in nameCat } -> "DETACH_RESET_APPLIANCE"
                else -> null
            }
            equipment?.let { add(it, 1.0, "object: ${obj.name.value}") }

            val water = WATER_WORDS.any { it in condition }
            val mold = "mold" in condition || "mildew" in condition
            val cleaning = CLEAN_WORDS.any { it in condition }
            // Demolition/replacement is for genuine damage, not for merely having a surface or a
            // benign condition ("fine", "new", "none"). A documented-but-undamaged object and an
            // all-clear ("windows are fine") produce no work; a cleaning note produces a cleaning item.
            val damaged = water || mold || DAMAGE_WORDS.any { it in condition }

            if (cleaning && !damaged) add("CLEANING", 1.0, "surface/fixture cleaning")

            val rr = if (!damaged) null else when {
                "ceiling" in material -> "REMOVE_REPLACE_CEILING_DRYWALL"
                "subfloor" in material -> "REPLACE_SUBFLOOR"
                "carpet" in material -> "REMOVE_REPLACE_CARPET"
                "floor" in material -> "REMOVE_REPLACE_FLOORING"
                "drywall" in material || "wall" in material -> "REMOVE_REPLACE_DRYWALL"
                else -> "GENERAL_DEMOLITION"
            }
            rr?.let { add(it, area, "material: ${obj.text(FieldKeys.SURFACE) ?: obj.name.value}") }

            if (water || mold) {
                add("ANTIMICROBIAL_TREATMENT", area, "moisture/microbial risk")
                add("AIR_MOVER", DEFAULT_DRYING_DAYS, "structural drying")
                add("DEHUMIDIFIER", DEFAULT_DRYING_DAYS, "structural drying")
            }
            if (mold) add("CONTAINMENT_BARRIER", 1.0, "contain mold during remediation")
            if (rr != null) add("DEBRIS_HAULING", 1.0, "dispose of removed material")
        }
        return acc.values.toList()
    }

    private companion object {
        const val DEFAULT_DRYING_DAYS = 3.0
        val WATER_WORDS = listOf("water", "stain", "moist", "flood", "leak", "wet", "damp")
        val CLEAN_WORDS = listOf("clean", "dirty", "soil", "grime", "grimy", "dust")
        val DAMAGE_WORDS = listOf(
            "crack", "hole", "broken", "break", "rot", "missing", "damage",
            "burn", "dent", "warp", "gap", "collapse", "tear", "torn",
            "swollen", "swell", "bulge", "soft", "sag", "buckle",
        )
        val APPLIANCE_WORDS = listOf(
            "furnace", "hvac", "dishwasher", "washer", "dryer", "refrigerator",
            "fridge", "boiler", "appliance", "unit",
        )
    }
}
