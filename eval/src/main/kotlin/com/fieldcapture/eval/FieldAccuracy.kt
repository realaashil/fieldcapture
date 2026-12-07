package com.fieldcapture.eval

import com.fieldcapture.domain.extract.CapturedObject

/** How one expected field fared against what the extractor returned. */
data class FieldOutcome(
    val key: String,
    val expected: String,
    val got: String?,
    val confidence: Double,
    val correct: Boolean,
)

/** Per-field outcomes for one labelled scene. */
data class SceneAccuracy(
    val sceneId: String,
    val outcomes: List<FieldOutcome>,
) {
    val total: Int get() = outcomes.size
    val correct: Int get() = outcomes.count { it.correct }
    val accuracy: Double get() = if (total == 0) 1.0 else correct.toDouble() / total
    val misses: List<FieldOutcome> get() = outcomes.filterNot { it.correct }
}

/** Correct / total for one field key across many scenes. */
data class FieldStat(val correct: Int, val total: Int) {
    val accuracy: Double get() = if (total == 0) 1.0 else correct.toDouble() / total
}

/**
 * Compares a scene's ground-truth fields to what an [Extractor] returned, with
 * field-aware matching (IDs ignore spacing/case, free text allows containment,
 * numbers allow a tolerance, dates match on year-month). Pure and deterministic —
 * the single place "did the model get this field right?" is decided.
 */
object FieldAccuracy {

    private const val NUMERIC_REL_TOL = 0.20
    private val ID_KEYS = setOf("serial", "model", "serial_number", "model_number")
    private val NUMERIC_KEYS = setOf("rough_size_sqft", "size", "area", "quantity", "count")
    private val YEAR = Regex("""\d{4}""")
    private val YEAR_MONTH = Regex("""(\d{4})[-/.](\d{1,2})""")
    private val NUMBER = Regex("""-?\d+(\.\d+)?""")
    private val WS = Regex("""\s+""")

    /** Score one scene: for each expected field, search every object for a matching value. */
    fun score(sceneId: String, expected: Map<String, String>, objects: List<CapturedObject>): SceneAccuracy {
        val outcomes = expected.map { (key, exp) ->
            val candidates = objects.mapNotNull { it.field(key)?.takeIf { s -> s.value != null } }
            val hit = candidates.firstOrNull { matches(key, exp, it.value!!) }
            if (hit != null) {
                FieldOutcome(key, exp, hit.value, hit.confidence, correct = true)
            } else {
                val best = candidates.maxByOrNull { it.confidence }
                FieldOutcome(key, exp, best?.value, best?.confidence ?: 0.0, correct = false)
            }
        }
        return SceneAccuracy(sceneId, outcomes)
    }

    /** Correct/total per field key, aggregated across scenes. */
    fun perFieldAccuracy(scenes: List<SceneAccuracy>): Map<String, FieldStat> =
        scenes.flatMap { it.outcomes }
            .groupBy { it.key }
            .mapValues { (_, os) -> FieldStat(os.count { it.correct }, os.size) }

    /** Field-aware equality between an expected and an extracted value. */
    fun matches(key: String, expected: String, got: String): Boolean {
        val e = expected.trim()
        val g = got.trim()
        if (e.isEmpty()) return g.isEmpty()
        if (g.isEmpty()) return false
        return when {
            isDateKey(key) -> dateMatch(e, g)
            key.lowercase() in ID_KEYS -> idNorm(e) == idNorm(g)
            isNumeric(key, e, g) -> numericMatch(e, g)
            else -> textMatch(e, g)
        }
    }

    private fun isDateKey(key: String): Boolean = "date" in key.lowercase()

    private fun idNorm(v: String): String = v.lowercase().filter { it.isLetterOrDigit() }

    private fun normGeneral(v: String): String = v.trim().lowercase().replace(WS, " ")

    private fun isNumeric(key: String, e: String, g: String): Boolean =
        key.lowercase() in NUMERIC_KEYS || (number(e) != null && number(g) != null)

    private fun number(v: String): Double? = NUMBER.find(v)?.value?.toDoubleOrNull()

    private fun numericMatch(e: String, g: String): Boolean {
        val a = number(e) ?: return false
        val b = number(g) ?: return false
        val denom = maxOf(kotlin.math.abs(a), 1e-9)
        return kotlin.math.abs(a - b) / denom <= NUMERIC_REL_TOL
    }

    private fun textMatch(e: String, g: String): Boolean {
        val en = normGeneral(e)
        val gn = normGeneral(g)
        if (en == gn) return true
        val shorter = if (en.length <= gn.length) en else gn
        val longer = if (en.length <= gn.length) gn else en
        return shorter.length >= 3 && longer.contains(shorter)
    }

    private fun dateMatch(e: String, g: String): Boolean {
        val ey = YEAR.find(e)?.value ?: return false
        val gy = YEAR.find(g)?.value ?: return false
        if (ey != gy) return false
        val em = YEAR_MONTH.find(e)?.groupValues?.get(2)?.toIntOrNull()
        val gm = YEAR_MONTH.find(g)?.groupValues?.get(2)?.toIntOrNull()
        return em == null || gm == null || em == gm
    }
}
