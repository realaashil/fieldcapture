package com.fieldcapture.domain.job

import com.fieldcapture.domain.extract.CaptureKind
import com.fieldcapture.domain.extract.CapturedObject
import com.fieldcapture.domain.extract.Scored
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LineItemMapperTest {

    private val mapper = LineItemMapper()

    private fun damage(name: String, surface: String, type: String, area: Double) = CapturedObject(
        name = Scored(name, 0.9),
        kind = CaptureKind.DAMAGE,
        fields = mapOf(
            "room" to Scored("kitchen", 0.9),
            "surface" to Scored(surface, 0.9),
            "damage_type" to Scored(type, 0.9),
            "rough_size_sqft" to Scored(area.toString(), 0.8),
        ),
    )

    @Test
    fun `water-damaged drywall yields drywall R&R plus water mitigation`() {
        val items = mapper.map(listOf(damage("north wall", "drywall", "water", 32.0)))
        val codes = items.map { it.code }
        assertTrue(codes.contains("REMOVE_REPLACE_DRYWALL"), codes.toString())
        val dw = items.first { it.code == "REMOVE_REPLACE_DRYWALL" }
        assertEquals(32.0, dw.quantity)
        assertEquals("sqft", dw.unit)
        assertTrue(
            codes.containsAll(listOf("ANTIMICROBIAL_TREATMENT", "AIR_MOVER", "DEHUMIDIFIER")),
            codes.toString(),
        )
    }

    @Test
    fun `the same code is merged across any number of objects, summing quantity`() {
        val items = mapper.map(
            listOf(
                damage("north wall", "drywall", "water", 32.0),
                damage("east wall", "drywall", "water", 16.0),
            ),
        )
        assertEquals(48.0, items.first { it.code == "REMOVE_REPLACE_DRYWALL" }.quantity)
    }

    @Test
    fun `output never contains duplicate codes`() {
        val items = mapper.map(
            listOf(
                damage("north wall", "drywall", "water", 32.0),
                damage("ceiling", "ceiling", "water", 16.0),
                damage("floor", "subfloor", "water", 8.0),
            ),
        )
        assertEquals(items.map { it.code }.distinct().size, items.size)
    }

    @Test
    fun `mold damage adds a containment barrier`() {
        val items = mapper.map(listOf(damage("bathroom wall", "wall", "mold", 10.0)))
        assertTrue(items.any { it.code == "CONTAINMENT_BARRIER" }, items.map { it.code }.toString())
    }

    @Test
    fun `ceiling surface maps to ceiling drywall R&R`() {
        val items = mapper.map(listOf(damage("ceiling", "ceiling", "water", 20.0)))
        assertTrue(items.any { it.code == "REMOVE_REPLACE_CEILING_DRYWALL" })
    }

    @Test
    fun `the LLM-generated object name drives water-heater recognition`() {
        // No fixed "equipment" field — the model simply named the object "water heater".
        val np = CapturedObject(
            name = Scored("water heater", 0.9),
            kind = CaptureKind.NAMEPLATE,
            fields = mapOf(
                "make" to Scored("Rheem", 0.9),
                "model" to Scored("XE40", 0.8),
                "serial" to Scored("1609R123456", 0.7),
                "manufacture_date" to Scored("2016-09", 0.6),
            ),
        )
        val items = mapper.map(listOf(np))
        assertTrue(items.any { it.code == "REMOVE_REPLACE_WATER_HEATER" })
    }

    @Test
    fun `an arbitrary named object with an unknown surface still maps via general demolition`() {
        val odd = damage("water-swollen cabinet toe-kick", "cabinet", "water", 4.0)
        val items = mapper.map(listOf(odd))
        val codes = items.map { it.code }
        assertTrue(codes.contains("GENERAL_DEMOLITION"), codes.toString())
        assertTrue(codes.contains("ANTIMICROBIAL_TREATMENT"), codes.toString())
    }

    @Test
    fun `a note mentioning subfloor triggers a subfloor inspection item`() {
        val note = CapturedObject(
            name = Scored("subfloor note", 0.5),
            kind = CaptureKind.NOTE,
            fields = mapOf("text" to Scored("subfloor soft by the cabinet", 1.0)),
        )
        val items = mapper.map(listOf(note))
        assertTrue(items.any { it.code == "INSPECT_SUBFLOOR" })
    }

    @Test
    fun `every line item is drawn from the catalogue`() {
        val items = mapper.map(listOf(damage("north wall", "drywall", "water", 32.0)))
        assertTrue(items.all { it.code in LineItemCatalog.specs.keys })
    }
}
