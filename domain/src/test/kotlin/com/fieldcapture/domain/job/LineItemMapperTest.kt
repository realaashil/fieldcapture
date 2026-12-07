package com.fieldcapture.domain.job

import com.fieldcapture.domain.extract.Observation
import com.fieldcapture.domain.extract.Scored
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LineItemMapperTest {

    private val mapper = LineItemMapper()

    private fun damage(surface: String, type: String, area: Double) = Observation.Damage(
        room = Scored("kitchen", 0.9),
        surface = Scored(surface, 0.9),
        damageType = Scored(type, 0.9),
        roughSizeSqFt = Scored(area, 0.8),
    )

    @Test
    fun `water-damaged drywall yields drywall R&R plus water mitigation`() {
        val items = mapper.map(listOf(damage("drywall", "water", 32.0)))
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
    fun `the same code is merged across observations, summing quantity`() {
        val items = mapper.map(listOf(damage("drywall", "water", 32.0), damage("drywall", "water", 16.0)))
        assertEquals(48.0, items.first { it.code == "REMOVE_REPLACE_DRYWALL" }.quantity)
    }

    @Test
    fun `output never contains duplicate codes`() {
        val items = mapper.map(listOf(damage("drywall", "water", 32.0), damage("wall", "water", 16.0)))
        assertEquals(items.map { it.code }.distinct().size, items.size)
    }

    @Test
    fun `mold damage adds a containment barrier`() {
        val items = mapper.map(listOf(damage("wall", "mold", 10.0)))
        assertTrue(items.any { it.code == "CONTAINMENT_BARRIER" }, items.map { it.code }.toString())
    }

    @Test
    fun `ceiling surface maps to ceiling drywall R&R`() {
        val items = mapper.map(listOf(damage("ceiling", "water", 20.0)))
        assertTrue(items.any { it.code == "REMOVE_REPLACE_CEILING_DRYWALL" })
    }

    @Test
    fun `a water heater nameplate adds appliance R&R`() {
        val np = Observation.Nameplate(
            make = Scored("Rheem", 0.9),
            model = Scored("XE40", 0.8),
            serial = Scored("1609R123456", 0.7),
            manufactureDate = Scored("2016-09", 0.6),
            equipment = Scored("water heater", 0.9),
        )
        val items = mapper.map(listOf(np))
        assertTrue(items.any { it.code == "REMOVE_REPLACE_WATER_HEATER" })
    }

    @Test
    fun `a note mentioning subfloor triggers a subfloor inspection item`() {
        val note = Observation.Note(text = "subfloor soft by the cabinet")
        val items = mapper.map(listOf(note))
        assertTrue(items.any { it.code == "INSPECT_SUBFLOOR" })
    }

    @Test
    fun `every line item is drawn from the catalogue`() {
        val items = mapper.map(listOf(damage("drywall", "water", 32.0)))
        assertTrue(items.all { it.code in LineItemCatalog.specs.keys })
    }
}
