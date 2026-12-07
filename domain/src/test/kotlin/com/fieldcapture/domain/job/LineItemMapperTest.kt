package com.fieldcapture.domain.job

import com.fieldcapture.domain.extract.CapturedObject
import com.fieldcapture.domain.extract.Scored
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The deterministic fallback mapper is generic: it treats every [CapturedObject]
 * uniformly, reading the LLM-generated name/category and open fields — no per-type
 * (nameplate/damage/note) code paths. The online path lets the VLM propose items
 * from the catalogue instead.
 */
class LineItemMapperTest {

    private val mapper = LineItemMapper()

    private fun obj(
        name: String,
        surface: String? = null,
        damageType: String? = null,
        area: Double? = null,
        extra: Map<String, String> = emptyMap(),
    ): CapturedObject {
        val fields = buildMap {
            surface?.let { put("surface", Scored(it, 0.9)) }
            damageType?.let { put("damage_type", Scored(it, 0.9)) }
            area?.let { put("rough_size_sqft", Scored(it.toString(), 0.8)) }
            extra.forEach { (k, v) -> put(k, Scored(v, 0.8)) }
        }
        return CapturedObject(name = Scored(name, 0.9), fields = fields)
    }

    @Test
    fun `a water-stained drywall object yields drywall R&R plus water mitigation`() {
        val items = mapper.map(listOf(obj("north wall", surface = "drywall", damageType = "water", area = 32.0)))
        val codes = items.map { it.code }
        assertTrue(codes.contains("REMOVE_REPLACE_DRYWALL"), codes.toString())
        val dw = items.first { it.code == "REMOVE_REPLACE_DRYWALL" }
        assertEquals(32.0, dw.quantity)
        assertTrue(codes.containsAll(listOf("ANTIMICROBIAL_TREATMENT", "AIR_MOVER", "DEHUMIDIFIER")), codes.toString())
    }

    @Test
    fun `the same code merges across any number of objects, summing quantity`() {
        val items = mapper.map(
            listOf(
                obj("north wall", surface = "drywall", damageType = "water", area = 32.0),
                obj("east wall", surface = "drywall", damageType = "water", area = 16.0),
            ),
        )
        assertEquals(48.0, items.first { it.code == "REMOVE_REPLACE_DRYWALL" }.quantity)
    }

    @Test
    fun `output never contains duplicate codes`() {
        val items = mapper.map(
            listOf(
                obj("north wall", surface = "drywall", damageType = "water", area = 32.0),
                obj("ceiling", surface = "ceiling", damageType = "water", area = 16.0),
            ),
        )
        assertEquals(items.map { it.code }.distinct().size, items.size)
    }

    @Test
    fun `mold condition adds a containment barrier`() {
        val items = mapper.map(listOf(obj("bathroom wall", surface = "wall", damageType = "mold", area = 10.0)))
        assertTrue(items.any { it.code == "CONTAINMENT_BARRIER" }, items.map { it.code }.toString())
    }

    @Test
    fun `a ceiling surface maps to ceiling drywall R&R`() {
        val items = mapper.map(listOf(obj("ceiling", surface = "ceiling", damageType = "water", area = 20.0)))
        assertTrue(items.any { it.code == "REMOVE_REPLACE_CEILING_DRYWALL" })
    }

    @Test
    fun `an unknown surface still maps via general demolition`() {
        val items = mapper.map(listOf(obj("swollen cabinet toe-kick", surface = "cabinet", damageType = "water", area = 4.0)))
        val codes = items.map { it.code }
        assertTrue(codes.contains("GENERAL_DEMOLITION"), codes.toString())
        assertTrue(codes.contains("ANTIMICROBIAL_TREATMENT"), codes.toString())
    }

    @Test
    fun `the LLM-generated object name alone can map equipment, without a damage context`() {
        val items = mapper.map(listOf(obj("water heater", extra = mapOf("make" to "Rheem", "serial" to "1609R123456"))))
        val codes = items.map { it.code }
        assertTrue(codes.contains("REMOVE_REPLACE_WATER_HEATER"), codes.toString())
        // No surface or damage field -> no false-positive mitigation/demolition.
        assertFalse(codes.contains("ANTIMICROBIAL_TREATMENT"), codes.toString())
        assertFalse(codes.contains("GENERAL_DEMOLITION"), codes.toString())
    }

    @Test
    fun `every line item is drawn from the catalogue`() {
        val items = mapper.map(listOf(obj("north wall", surface = "drywall", damageType = "water", area = 32.0)))
        assertTrue(items.all { it.code in LineItemCatalog.specs.keys })
    }
}
