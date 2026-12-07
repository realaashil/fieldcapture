package com.fieldcapture.eval

import com.fieldcapture.domain.extract.CapturedObject
import com.fieldcapture.domain.extract.Scored
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FieldAccuracyTest {

    private fun obj(name: String, vararg fields: Pair<String, String>): CapturedObject =
        CapturedObject(
            name = Scored(name, 0.9),
            fields = fields.associate { (k, v) -> k to Scored(v, 0.9) },
        )

    @Test
    fun `exact field value is correct`() {
        val scene = FieldAccuracy.score(
            sceneId = "s1",
            expected = mapOf("make" to "Rheem"),
            objects = listOf(obj("water heater", "make" to "Rheem")),
        )
        assertEquals(1, scene.correct)
        assertEquals(1.0, scene.accuracy)
        assertTrue(scene.outcomes.single().correct)
    }

    @Test
    fun `serial matches ignoring spaces, dashes and case`() {
        assertTrue(FieldAccuracy.matches("serial", "1609R123456", "1609 r123456"))
        assertTrue(FieldAccuracy.matches("model", "XE40M06ST45U1", "xe40m06st45u1"))
        assertTrue(FieldAccuracy.matches("serial", "AB-12-34", "ab1234"))
    }

    @Test
    fun `wrong id value is incorrect`() {
        assertFalse(FieldAccuracy.matches("serial", "1609R123456", "9999X000000"))
    }

    @Test
    fun `free-text field matches when one contains the other`() {
        assertTrue(FieldAccuracy.matches("surface", "north wall", "north wall drywall"))
        assertTrue(FieldAccuracy.matches("damage_type", "water staining", "water stain"))
        assertFalse(FieldAccuracy.matches("surface", "north wall", "south ceiling"))
    }

    @Test
    fun `numeric field matches within tolerance`() {
        assertTrue(FieldAccuracy.matches("rough_size_sqft", "6", "7"))      // within 20%
        assertFalse(FieldAccuracy.matches("rough_size_sqft", "6", "20"))
    }

    @Test
    fun `date matches on year-month and tolerates year-only`() {
        assertTrue(FieldAccuracy.matches("manufacture_date", "2016-09", "2016-09"))
        assertTrue(FieldAccuracy.matches("manufacture_date", "2016-09", "2016"))
        assertFalse(FieldAccuracy.matches("manufacture_date", "2016-09", "2019-01"))
    }

    @Test
    fun `field is searched across all objects`() {
        val scene = FieldAccuracy.score(
            sceneId = "s1",
            expected = mapOf("make" to "Rheem", "room" to "kitchen"),
            objects = listOf(
                obj("water heater", "make" to "Rheem"),
                obj("north wall", "room" to "kitchen"),
            ),
        )
        assertEquals(2, scene.correct)
    }

    @Test
    fun `missing field counts as incorrect with null got`() {
        val scene = FieldAccuracy.score(
            sceneId = "s1",
            expected = mapOf("serial" to "1609R123456"),
            objects = listOf(obj("water heater", "make" to "Rheem")),
        )
        assertEquals(0, scene.correct)
        val outcome = scene.outcomes.single()
        assertFalse(outcome.correct)
        assertNull(outcome.got)
    }

    @Test
    fun `aggregate over scenes computes per-field accuracy`() {
        val scenes = listOf(
            FieldAccuracy.score("s1", mapOf("make" to "Rheem", "serial" to "A1"), listOf(obj("x", "make" to "Rheem", "serial" to "A1"))),
            FieldAccuracy.score("s2", mapOf("make" to "Rheem", "serial" to "B2"), listOf(obj("x", "make" to "Rheem"))), // serial missing
        )
        val perField = FieldAccuracy.perFieldAccuracy(scenes)
        assertEquals(1.0, perField.getValue("make").accuracy)
        assertEquals(0.5, perField.getValue("serial").accuracy)
    }
}
