package com.forja.app.core.focus

import com.forja.app.core.data.db.FocusCaptureEntity
import com.forja.app.core.data.db.FocusSessionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FocusRecapTest {

    @Test fun ignoredPackagesExcludeSystemAndEssentials() {
        val essentials = setOf("com.forja.app.research", "com.sec.android.app.launcher", "com.android.settings")
        assertTrue(FocusRecap.isIgnoredPackage("", essentials))
        assertTrue(FocusRecap.isIgnoredPackage("com.forja.app.research", essentials))
        assertTrue(FocusRecap.isIgnoredPackage("com.sec.android.app.launcher", essentials))
        assertTrue(FocusRecap.isIgnoredPackage("com.android.systemui", essentials))
        assertTrue(FocusRecap.isIgnoredPackage("android", essentials))
        assertTrue(FocusRecap.isIgnoredPackage("com.google.android.inputmethod.latin", essentials))
        assertTrue(FocusRecap.isIgnoredPackage("com.samsung.android.honeyboard", essentials))
        assertTrue(FocusRecap.isIgnoredPackage("com.google.android.permissioncontroller", essentials))

        assertFalse(FocusRecap.isIgnoredPackage("com.zhiliaoapp.musically", essentials))
        assertFalse(FocusRecap.isIgnoredPackage("com.instagram.android", essentials))
    }

    @Test fun safeFileNameIsUniquePerTimestampAndParsable() {
        val f1 = FocusRecap.safeFileName(42L, "com.zhiliaoapp.musically", 1700000001000L)
        val f2 = FocusRecap.safeFileName(42L, "com.zhiliaoapp.musically", 1700000009000L)
        assertEquals("42_com_zhiliaoapp_musically_1700000001000.jpg", f1)
        assertTrue(f1 != f2)
        assertEquals(42L, FocusRecap.sessionIdFromFileName(f1))
        assertNull(FocusRecap.sessionIdFromFileName("random.png"))
        assertNull(FocusRecap.sessionIdFromFileName("abc_test.jpg"))
    }

    @Test fun pruneOrphanFilesDeletesOnlyUnkeptSessions() {
        val dir = Files.createTempDirectory("forja-recap-test").toFile()
        try {
            val keep1 = File(dir, "10_com_tiktok_1000.jpg").apply { writeText("a") }
            val keep2 = File(dir, "11_com_ig_2000.jpg").apply { writeText("b") }
            val drop1 = File(dir, "3_com_tiktok_500.jpg").apply { writeText("c") }
            val unrelated = File(dir, "notes.txt").apply { writeText("d") }

            val removed = FocusRecap.pruneOrphanFiles(dir, setOf(10L, 11L))
            assertEquals(1, removed)
            assertTrue(keep1.exists())
            assertTrue(keep2.exists())
            assertFalse(drop1.exists())
            assertTrue(unrelated.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun shouldShowRespectsWindowDismissAndActiveState() {
        val now = 10_000_000L
        val ended = FocusSessionEntity(
            id = 7L,
            startAt = now - 25 * 60_000L,
            endAt = now - 60_000L,
            kind = "focus",
            blockHits = "{\"com.instagram.android\":2}",
            endedBy = "timer"
        )
        assertTrue(FocusRecap.shouldShow(ended, dismissedId = 0L, capturesCount = 2, now = now, activeKindRunning = false))
        assertFalse(FocusRecap.shouldShow(ended, dismissedId = 7L, capturesCount = 2, now = now, activeKindRunning = false))
        assertFalse(FocusRecap.shouldShow(ended, dismissedId = 0L, capturesCount = 2, now = now, activeKindRunning = true))
        assertFalse(FocusRecap.shouldShow(ended.copy(endAt = null), dismissedId = 0L, capturesCount = 2, now = now, activeKindRunning = false))
        assertFalse(FocusRecap.shouldShow(ended.copy(endAt = now - FocusRecap.SHOW_WINDOW_MS - 1L), dismissedId = 0L, capturesCount = 2, now = now, activeKindRunning = false))

        // Oprire imediată (< 1 min) fără ieșiri → nu arată card gol; cu cel puțin 1 captură → arată (util și la teste scurte).
        val shortEmpty = FocusSessionEntity(id = 8L, startAt = now - 15_000L, endAt = now - 5_000L, kind = "detox", blockHits = "{}", endedBy = "user")
        assertFalse(FocusRecap.shouldShow(shortEmpty, dismissedId = 0L, capturesCount = 0, now = now, activeKindRunning = false))
        assertTrue(FocusRecap.shouldShow(shortEmpty, dismissedId = 0L, capturesCount = 1, now = now, activeKindRunning = false))

        // Sesiune curată de 15 min fără ieșiri → arată recap pozitiv.
        val clean = FocusSessionEntity(id = 9L, startAt = now - 15 * 60_000L, endAt = now - 5_000L, kind = "focus", blockHits = "{}", endedBy = "timer")
        assertTrue(FocusRecap.shouldShow(clean, dismissedId = 0L, capturesCount = 0, now = now, activeKindRunning = false))
    }

    @Test fun buildSummaryMergesMultipleCapturesAndBlockHits() {
        val session = FocusSessionEntity(
            id = 5L,
            startAt = 1_000_000L,
            endAt = 2_500_000L, // 25 min
            kind = "focus",
            blockHits = "{\"com.zhiliaoapp.musically\":3,\"com.google.android.youtube\":2}",
            endedBy = "timer"
        )
        val captures = listOf(
            FocusCaptureEntity(id = 1, session = 5L, pkg = "com.zhiliaoapp.musically", label = "TikTok", at = 1_400_000L, file = "/s/2.jpg"),
            FocusCaptureEntity(id = 2, session = 5L, pkg = "com.instagram.android", label = "Instagram", at = 1_200_000L, file = "/s/1.jpg"),
            FocusCaptureEntity(id = 3, session = 5L, pkg = "com.zhiliaoapp.musically", label = "TikTok", at = 1_900_000L, file = "/s/3.jpg"),
            FocusCaptureEntity(id = 4, session = 5L, pkg = "com.instagram.android", label = "Instagram", at = 2_100_000L, file = "/s/4.jpg")
        )
        val summary = FocusRecap.buildSummary(
            session = session,
            captures = captures,
            resolvedLabels = mapOf("com.google.android.youtube" to "YouTube")
        )

        assertEquals(5L, summary.sessionId)
        assertEquals(25, summary.durationMin)
        assertEquals(7, summary.totalExits) // TikTok 3 + Instagram 2 + YouTube 2
        assertEquals(4, summary.totalShots)
        // Cronologic în timeline
        assertEquals(listOf(2L, 1L, 3L, 4L), summary.timeline.map { it.id })
        // Aplicațiile ordonate descrescător după ieșiri (TikTok=3, apoi Instagram=2 cu captură mai recentă, apoi YouTube=2 fără capturi)
        assertEquals(listOf("TikTok", "Instagram", "YouTube"), summary.apps.map { it.label })
        assertEquals(listOf(3, 2, 2), summary.apps.map { it.exits })
        assertEquals(2, summary.apps[0].captures.size)
        assertEquals(2, summary.apps[1].captures.size)
        assertEquals(0, summary.apps[2].captures.size)
    }
}
