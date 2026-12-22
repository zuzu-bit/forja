package com.forja.app.core.sleep

import com.forja.app.core.focus.FocusContactShield
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SleepImprovementsTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }

    @Test
    fun `manifest chunks serialize VAD active flag and stay backward compatible with legacy chunks`() {
        val legacyJson = """{"session":42,"startedAt":1000,"sampleRate":32000,"chunks":[{"index":0,"file":"chunk_0.m4a","from":0,"dur":1200000}],"closed":true}"""
        val decodedLegacy = json.decodeFromString(AacRecorder.Manifest.serializer(), legacyJson)
        assertEquals(1, decodedLegacy.chunks.size)
        assertTrue("legacy chunks default to active=true", decodedLegacy.chunks[0].active)

        val smart = AacRecorder.Manifest(
            session = 43,
            startedAt = 2000L,
            sampleRate = 32000,
            chunks = listOf(
                AacRecorder.Chunk(0, "chunk_0.m4a", 0L, AacRecorder.SMART_CHUNK_MS, active = false),
                AacRecorder.Chunk(1, "chunk_1.m4a", AacRecorder.SMART_CHUNK_MS, AacRecorder.SMART_CHUNK_MS, active = true)
            ),
            closed = true
        )
        val encoded = json.encodeToString(AacRecorder.Manifest.serializer(), smart)
        val roundtrip = json.decodeFromString(AacRecorder.Manifest.serializer(), encoded)
        assertFalse(roundtrip.chunks[0].active)
        assertTrue(roundtrip.chunks[1].active)
        assertEquals(20L * 60_000L, AacRecorder.SMART_CHUNK_MS)
    }

    @Test
    fun `nightstand mode triggers on motionless 7h table session and avoids fake 90+ mattress score`() {
        val motionlessEpochs = List(450) { i -> SleepStaging.Epoch(i, movements = 0, micro = 0) }
        assertTrue(SleepStaging.isNightstand(motionlessEpochs))

        val res = SleepStaging.stage(motionlessEpochs, acousticDisturbancesMin = setOf(120, 121, 310, 311))
        assertEquals("nightstand", res.measurement)
        assertTrue("nightstand caps score conservatively <= 88, got ${res.score}", res.score <= 88)
        assertEquals(15, res.latencyMin)
        assertEquals(2, res.awakenings)
        assertTrue(res.lines.any { it.reason.contains("noptieră") })
    }

    @Test
    fun `mattress mode stays active when micro movements exist`() {
        val mattressEpochs = List(420) { i ->
            val micro = if (i % 14 == 0) 2 else 0
            val move = if (i == 95 || i == 215 || i == 340) 1 else 0
            SleepStaging.Epoch(i, movements = move, micro = micro)
        }
        assertFalse(SleepStaging.isNightstand(mattressEpochs))
        val res = SleepStaging.stage(mattressEpochs)
        assertEquals("estimated", res.measurement)
        assertTrue(res.deepMin > 0)
    }

    @Test
    fun `passive auto sleep merges brief 4 min 3am phone check into single night with 1 awakening`() {
        val zone = ZoneId.of("Europe/Bucharest")
        val morning = LocalDate.of(2026, 12, 22)
        fun ms(dayOffset: Long, h: Int, m: Int): Long =
            morning.plusDays(dayOffset).atTime(h, m).atZone(zone).toInstant().toEpochMilli()

        val active = listOf(
            ms(-1, 21, 10)..ms(-1, 23, 35), // folosire seară până la 23:35
            ms(0, 3, 15)..ms(0, 3, 19),     // verificare scurtă de 4 min la 03:15
            ms(0, 7, 20)..ms(0, 7, 35)      // trezirea de dimineață la 07:20
        )
        val detected = AutoSleepDetector.detectNightWindow(
            morningDate = morning,
            zone = zone,
            activeIntervals = active,
            nowMs = ms(0, 8, 10)
        )
        assertNotNull(detected)
        assertEquals(ms(-1, 23, 35), detected!!.startAt)
        assertEquals(ms(0, 7, 20), detected.endAt)
        assertEquals(465, detected.totalMin)
        assertEquals(1, detected.wakeRangesMin.size)

        val staged = SleepStaging.stagePassiveAuto(detected.totalMin, detected.wakeRangesMin)
        assertEquals("passive_auto", staged.measurement)
        assertEquals(1, staged.awakenings)
        assertTrue(staged.score in 70..86)
    }

    @Test
    fun `passive auto sleep does not cut night at 4am before morning touch`() {
        val zone = ZoneId.of("Europe/Bucharest")
        val morning = LocalDate.of(2026, 12, 22)
        fun ms(dayOffset: Long, h: Int, m: Int): Long =
            morning.plusDays(dayOffset).atTime(h, m).atZone(zone).toInstant().toEpochMilli()

        val active = listOf(ms(-1, 22, 0)..ms(-1, 23, 30))
        assertNull(
            AutoSleepDetector.detectNightWindow(
                morningDate = morning,
                zone = zone,
                activeIntervals = active,
                nowMs = ms(0, 4, 10)
            )
        )
    }

    @Test
    fun `gentle alarm volume ramps monotonically from 5 percent to 100 percent in 60s`() {
        val v0 = AlarmRinger.gentleVolumeFor(0L)
        val v15 = AlarmRinger.gentleVolumeFor(15_000L)
        val v30 = AlarmRinger.gentleVolumeFor(30_000L)
        val v60 = AlarmRinger.gentleVolumeFor(60_000L)
        assertEquals(0.05f, v0, 0.001f)
        assertTrue(v15 in 0.08f..0.15f)
        assertTrue(v30 in 0.25f..0.33f)
        assertEquals(1.0f, v60, 0.001f)
    }

    @Test
    fun `sleep DND owner roundtrips cleanly with other module owners`() {
        val encoded = FocusContactShield.encodeOwners(
            setOf(FocusContactShield.OWNER_SLEEP, FocusContactShield.OWNER_FOCUS)
        )
        assertEquals("focus|sleep", encoded)
        val parsed = FocusContactShield.parseOwners(encoded, legacyActive = false)
        assertTrue(FocusContactShield.OWNER_SLEEP in parsed)
        assertTrue(FocusContactShield.OWNER_FOCUS in parsed)
    }
}
