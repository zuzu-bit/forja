package com.forja.app.core.soldier

import android.app.Application
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class OpOrderTest {

    @Test
    fun jsonRoundtripPreservesPostureObjectivesAndEvent() {
        val original = DailyOpOrder(
            opDate = "2026-12-28",
            sentDate = "2026-12-27",
            posture = OpPosture.LEAVE_DIPLOMATIC,
            burnoutProtected = false,
            eventText = "19:30 · Cină în oraș",
            note = "seară liberă",
            vulnerableHour = 15,
            objectives = listOf(OpObjective("o1", "Termină proiectul până la 17:30", done = true)),
            actionDone = true,
            updatedAt = 1798380000000L
        )
        val parsed = DailyOpOrder.fromJson(original.toJson())
        assertNotNull(parsed)
        assertEquals(OpPosture.LEAVE_DIPLOMATIC, parsed!!.posture)
        assertEquals("19:30 · Cină în oraș", parsed.eventText)
        assertEquals(15, parsed.vulnerableHour)
        assertTrue(parsed.actionDone)
        assertEquals(1, parsed.objectives.size)
        assertTrue(parsed.objectives[0].done)
    }

    @Test
    fun effectiveForDateFallsBackToGarrisonSteadyOnlyAfterPlannedDatePasses() {
        val order = DailyOpOrder(
            opDate = "2026-12-28",
            sentDate = "2026-12-27",
            posture = OpPosture.LEAVE_DIPLOMATIC,
            eventText = "19:00 · Întâlnire"
        )
        // Active immediately on evening sent (27th) AND on planned day (28th)
        assertEquals(OpPosture.LEAVE_DIPLOMATIC, order.effectiveForDate("2026-12-27").posture)
        assertEquals(OpPosture.LEAVE_DIPLOMATIC, order.effectiveForDate("2026-12-28").posture)

        // Day after (29th) with no new evening order -> auto-resets to GARRISON_STEADY
        val fallback = order.effectiveForDate("2026-12-29")
        assertEquals(OpPosture.GARRISON_STEADY, fallback.posture)
        assertEquals("2026-12-29", fallback.opDate)
        assertFalse(fallback.actionDone)
    }

    @Test
    fun allFourPostureOutfitsReferenceValidCatalogGearItems() {
        for (p in OpPosture.entries) {
            val o = p.outfit
            for (slot in Slot.entries) {
                val itemId = o.of(slot) ?: continue
                assertNotNull("Missing gear item '$itemId' for posture ${p.id}", Gear.get(itemId))
            }
        }
    }

    @Test
    fun fromApiJsonParsesServerPayloadCleanly() {
        val raw = """
            {
              "opDate": "2026-12-28",
              "sentDate": "2026-12-27",
              "mode": "BIVOUAC_RECOVERY",
              "burnoutProtected": true,
              "vulnerableHour": 14,
              "objectives": [
                {"id": "o1", "text": "1 minut de respirație calmă", "done": false},
                {"id": "o2", "text": "Cel mai important lucru", "done": true}
              ],
              "actionDone": false,
              "updatedAt": 123456
            }
        """.trimIndent()
        val obj = Json.parseToJsonElement(raw).jsonObject
        val parsed = DailyOpOrder.fromApiJson(obj)
        assertEquals(OpPosture.BIVOUAC_RECOVERY, parsed.posture)
        assertTrue(parsed.burnoutProtected)
        assertEquals(2, parsed.objectives.size)
        assertTrue(parsed.objectives[1].done)
    }
}
