package com.forja.app.core.focus

import com.forja.app.core.data.db.FocusCaptureEntity
import com.forja.app.core.data.db.FocusSessionEntity
import java.io.File

/**
 * Datele și regulile pure (testabile pe JVM) pentru Recap-ul sesiunii de Focus / Detox:
 * - filtrarea pachetelor de sistem care nu sunt distrageri reale;
 * - denumirea și curățarea fișierelor locale de captură (`filesDir/focus_captures/`);
 * - îmbinarea încercărilor din `focus_sessions.blockHits` cu capturile din `focus_captures`;
 * - decizia dacă cardul Recap se afișează pentru ultima sesiune încheiată.
 */
object FocusRecap {
    const val DIR_NAME = "focus_captures"
    const val MAX_CAPTURES_PER_SESSION = 30
    const val KEEP_SESSIONS = 15
    const val CAPTURE_COOLDOWN_MS = 4_000L
    const val SHOW_WINDOW_MS = 72L * 3_600_000L

    data class AppGroup(
        val pkg: String,
        val label: String,
        val exits: Int,
        val captures: List<FocusCaptureEntity>
    )

    data class Summary(
        val sessionId: Long,
        val kind: String,
        val durationMin: Int,
        val endedAt: Long,
        val totalExits: Int,
        val totalShots: Int,
        val apps: List<AppGroup>,
        val timeline: List<FocusCaptureEntity>
    )

    /** Pachetele de sistem / tastatură / esențiale care NU reprezintă ieșiri spre o aplicație de distragere. */
    fun isIgnoredPackage(pkg: String, essentials: Set<String>): Boolean {
        if (pkg.isBlank() || pkg in essentials) return true
        val low = pkg.lowercase()
        return low == "android" ||
            low == "com.android.systemui" ||
            low.contains("inputmethod") ||
            low.contains("keyboard") ||
            low == "com.google.android.permissioncontroller" ||
            low == "com.android.permissioncontroller" ||
            low == "com.samsung.android.honeyboard"
    }

    /** Nume unic de fișier pentru fiecare ieșire (permite mai multe capturi ale aceleiași aplicații într-o sesiune). */
    fun safeFileName(sessionId: Long, pkg: String, at: Long): String {
        val safe = pkg.replace(Regex("[^A-Za-z0-9_]"), "_").take(80).ifEmpty { "app" }
        return "${sessionId}_${safe}_${at}.jpg"
    }

    /** Extrage sessionId din numele fișierului `<sid>_<pkg>_<at>.jpg`, sau null dacă nu se potrivește. */
    fun sessionIdFromFileName(name: String): Long? {
        if (!name.endsWith(".jpg")) return null
        val sep = name.indexOf('_')
        if (sep <= 0) return null
        return name.substring(0, sep).toLongOrNull()
    }

    /** Șterge fișierele `.jpg` ale sesiunilor care nu mai sunt în lista de păstrat. */
    fun pruneOrphanFiles(dir: File, keepSessionIds: Set<Long>): Int {
        val files = dir.listFiles() ?: return 0
        var deleted = 0
        for (f in files) {
            if (!f.isFile) continue
            val sid = sessionIdFromFileName(f.name) ?: continue
            if (sid !in keepSessionIds) {
                if (f.delete()) deleted++
            }
        }
        return deleted
    }

    /**
     * Decide dacă se afișează cardul Recap pentru `session`:
     * - sesiunea e încheiată (`endAt != null`) și nu a fost închisă cu ✕ (`dismissedId`);
     * - nu rulează chiar acum o sesiune activă de același tip (`activeKindRunning`);
     * - s-a încheiat în ultimele 72h;
     * - are fie capturi, fie încercări blocate, fie a durat cel puțin 1 minut (evită oprirea accidentală în câteva secunde).
     */
    fun shouldShow(
        session: FocusSessionEntity?,
        dismissedId: Long,
        capturesCount: Int,
        now: Long,
        activeKindRunning: Boolean
    ): Boolean {
        val s = session ?: return false
        val endAt = s.endAt ?: return false
        if (s.id == dismissedId) return false
        if (activeKindRunning) return false
        if (now - endAt > SHOW_WINDOW_MS) return false
        val durationMin = ((endAt - s.startAt).coerceAtLeast(0L) / 60_000L).toInt()
        val hasHits = MindDocs.parseHits(s.blockHits).isNotEmpty()
        return capturesCount > 0 || hasHits || durationMin >= 1
    }

    /** Construiește rezumatul Recap combinând `blockHits` (numărători de blocare) cu toate capturile sesiunii. */
    fun buildSummary(
        session: FocusSessionEntity,
        captures: List<FocusCaptureEntity>,
        resolvedLabels: Map<String, String> = emptyMap()
    ): Summary {
        val endAt = session.endAt ?: session.startAt
        val durationMin = ((endAt - session.startAt).coerceAtLeast(0L) / 60_000L).toInt()
        val hits = MindDocs.parseHits(session.blockHits)
        val sortedTimeline = captures.sortedBy { it.at }
        val byPkg = sortedTimeline.groupBy { it.pkg }
        val allPkgs = (hits.keys + byPkg.keys).toSet()

        val apps = allPkgs.map { pkg ->
            val pkgShots = byPkg[pkg].orEmpty()
            val label = pkgShots.firstOrNull { it.label.isNotBlank() }?.label
                ?: resolvedLabels[pkg]?.takeIf { it.isNotBlank() }
                ?: pkg
            val exits = maxOf(hits[pkg] ?: 0, pkgShots.size)
            AppGroup(pkg = pkg, label = label, exits = exits, captures = pkgShots)
        }.sortedWith(
            compareByDescending<AppGroup> { it.exits }
                .thenByDescending { it.captures.lastOrNull()?.at ?: 0L }
                .thenBy { it.label.lowercase() }
        )

        return Summary(
            sessionId = session.id,
            kind = session.kind,
            durationMin = durationMin,
            endedAt = endAt,
            totalExits = apps.sumOf { it.exits },
            totalShots = sortedTimeline.size,
            apps = apps,
            timeline = sortedTimeline
        )
    }
}
