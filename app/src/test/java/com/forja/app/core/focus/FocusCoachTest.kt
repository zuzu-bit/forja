package com.forja.app.core.focus

import com.forja.app.core.data.db.FocusSessionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class FocusCoachTest {

    @Test fun classifyScreenContextReturnsOnlyFixedPrivacySafeCodes() {
        val secretTypedText = "ParolaMeaSecreta12345 mesaj privat cu Ana la 0722000000"
        val chatCode = FocusCoach.classifyScreenContext(
            "com.instagram.android",
            "Scrie un mesaj... $secretTypedText"
        )
        assertEquals("chat", chatCode)
        assertTrue(chatCode in FocusCoach.ALL_CONTEXT_CODES)
        assertFalse(chatCode.contains("ParolaMeaSecreta"))

        assertEquals("reels", FocusCoach.classifyScreenContext("com.zhiliaoapp.musically", null))
        assertEquals("reels", FocusCoach.classifyScreenContext("com.instagram.android", "Reels · Pentru tine"))
        assertEquals("feed", FocusCoach.classifyScreenContext("com.instagram.android", "124 aprecieri · comentarii"))
        assertEquals("video", FocusCoach.classifyScreenContext("com.google.android.youtube", "Abonamente"))
        assertEquals("reels", FocusCoach.classifyScreenContext("com.google.android.youtube", "YouTube Shorts"))
        assertEquals("shop", FocusCoach.classifyScreenContext("ro.emag.android", "Adaugă în coș"))
        assertEquals("news", FocusCoach.classifyScreenContext("com.android.chrome", "Articol nou"))
        assertEquals("app", FocusCoach.classifyScreenContext("com.unknown.utility", null))
    }

    @Test fun buildInterruptionCopyMatchesExactContextualFormatAndAdaptsToFrequency() {
        val copy1 = FocusCoach.buildInterruptionCopy(
            appLabel = "Instagram",
            kind = "focus",
            remainingMin = 25,
            attemptNum = 1,
            totalInterruptions = 1,
            contextCode = "reels"
        )
        assertEquals(
            "Ai deschis Instagram în timpul sesiunii de focus. Mai ai 25 de minute.",
            copy1.headline
        )
        assertEquals("reels", copy1.contextCode)
        assertTrue(copy1.recommendation.contains("3 secunde"))

        val copyRepeat = FocusCoach.buildInterruptionCopy(
            appLabel = "Detox: TikTok",
            kind = "detox",
            remainingMin = 15,
            attemptNum = 4,
            totalInterruptions = 5,
            contextCode = "reels"
        )
        assertEquals(
            "Ai deschis TikTok în timpul sesiunii de detox. Mai ai 15 minute.",
            copyRepeat.headline
        )
        assertTrue(copyRepeat.recommendation.contains("Ascunde Telefonul"))
    }

    @Test fun buildSessionReportComputesEffectiveFocusRankedSourcesAndRecommendations() {
        val start = 1_790_000_000_000L
        val session = FocusSessionEntity(
            id = 12L,
            startAt = start,
            endAt = start + 30 * 60_000L, // 30 min = 1800 s
            kind = "focus",
            plannedMin = 30,
            blockHits = "{\"com.instagram.android\":3,\"com.whatsapp\":1}",
            grown = true,
            endedBy = "timer"
        )
        val report = FocusCoach.buildSessionReport(
            session = session,
            resolvedLabels = mapOf(
                "com.instagram.android" to "Instagram",
                "com.whatsapp" to "WhatsApp"
            ),
            distractedSec = 180, // 3 min pierdute în încercări
            aggregatePulses = 9,
            contextsByPkg = mapOf(
                "com.instagram.android" to "reels",
                "com.whatsapp" to "chat"
            ),
            nowMs = start + 30 * 60_000L
        )

        assertEquals(30, report.durationMin)
        assertEquals(27, report.effectiveMin)
        assertEquals(90, report.efficiencyPct)
        assertEquals(4, report.interruptions)
        assertEquals(9, report.aggregatePulses)
        assertEquals(2, report.sources.size)
        assertEquals("Instagram", report.sources[0].label)
        assertEquals(75, report.sources[0].sharePct)
        assertEquals("Video scurt (Reels / Shorts)", report.sources[0].contextLabel)
        assertEquals("WhatsApp", report.sources[1].label)
        assertEquals(25, report.sources[1].sharePct)
        assertTrue(report.recommendations.isNotEmpty())
        assertTrue(report.recommendations.any { it.contains("Ascunde Telefonul") })
    }

    @Test fun buildProgressHistoryAggregatesTodayAndSevenDays() {
        val zone = ZoneId.of("Europe/Bucharest")
        val todayNoon = LocalDate.of(2026, 12, 27).atTime(14, 0).atZone(zone).toInstant().toEpochMilli()
        val sToday = FocusSessionEntity(
            id = 1L,
            startAt = todayNoon - 45 * 60_000L,
            endAt = todayNoon,
            kind = "focus",
            plannedMin = 45,
            blockHits = "{\"com.instagram.android\":2}",
            grown = true,
            endedBy = "timer"
        )
        val twoDaysAgo = todayNoon - 2 * 86_400_000L
        val sPrev = FocusSessionEntity(
            id = 2L,
            startAt = twoDaysAgo - 30 * 60_000L,
            endAt = twoDaysAgo,
            kind = "detox",
            plannedMin = 30,
            blockHits = "{}",
            grown = true,
            endedBy = "timer"
        )

        val history = FocusCoach.buildProgressHistory(
            sessions = listOf(sPrev, sToday),
            distractedSecBySession = mapOf(1L to 120),
            nowMs = todayNoon + 60_000L,
            zone = zone
        )

        assertEquals(7, history.days.size)
        assertEquals(45, history.todayTotalMin)
        assertEquals(43, history.todayEffectiveMin)
        assertEquals(2, history.todayInterruptions)
        assertEquals(1, history.todaySessions)
        assertEquals(75, history.weekTotalMin)
        assertEquals(73, history.weekEffectiveMin)
        assertEquals(2, history.weekInterruptions)
        assertTrue(history.weekEfficiencyPct >= 95)
    }

    @Test fun contextEncodingRejectsArbitraryStrings() {
        val encoded = FocusJournal.encodeContexts(
            mapOf(
                "com.instagram.android" to "reels",
                "com.whatsapp" to "TEXT PRIVAT INTERZIS"
            )
        )
        val decoded = FocusJournal.decodeContexts("$encoded;com.evil=parola123")
        assertEquals(mapOf("com.instagram.android" to "reels"), decoded)
    }
}
