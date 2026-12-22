package com.forja.app.core.sleep

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import com.forja.app.ForjaApp
import com.forja.app.core.data.db.SleepSessionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Auto-Somn pasiv: pentru nopțile în care utilizatorul adoarme fără să apese manual „Mă culc”.
 *
 * Folosește doar istoricul deja păstrat de Android în [UsageStatsManager] (aprinderi/stingeri de ecran
 * și aplicații folosite) — zero consum suplimentar de baterie peste noapte și zero microfon pornit pe ascuns.
 *
 * Dacă există deja o sesiune manuală în acea noapte, Auto-Somnul nu suprascrie și nu dublează nimic.
 */
object AutoSleepDetector {

    data class PassiveNight(
        val startAt: Long,
        val endAt: Long,
        val wakeRangesMin: List<IntRange>
    ) {
        val totalMin: Int get() = ((endAt - startAt) / 60_000L).toInt().coerceAtLeast(1)
    }

    private val IGNORED_BG_PACKAGES = setOf(
        "com.android.systemui",
        "com.samsung.android.app.aodservice",
        "com.samsung.android.app.cocktailbarservice",
        "com.sec.android.app.clockpackage"
    )

    private const val MIN_SEGMENT_MS = 75L * 60_000L
    private const val BRIEF_CHECK_MAX_MS = 12L * 60_000L
    private const val MIN_TOTAL_SLEEP_MS = 180L * 60_000L
    private const val MAX_TOTAL_SLEEP_MS = 780L * 60_000L

    /**
     * Funcție pură (testabilă pe JVM): primește intervalele în care telefonul a fost folosit activ
     * în fereastra serii/dimineții și găsește fereastra reală de somn a nopții încheiate în dimineața [morningDate].
     */
    fun detectNightWindow(
        morningDate: LocalDate,
        zone: ZoneId,
        activeIntervals: List<LongRange>,
        nowMs: Long
    ): PassiveNight? {
        val earliestMorningCheck = morningDate.atTime(5, 30).atZone(zone).toInstant().toEpochMilli()
        if (nowMs < earliestMorningCheck) return null

        val searchStart = morningDate.minusDays(1).atTime(20, 30).atZone(zone).toInstant().toEpochMilli()
        val searchEnd = minOf(nowMs, morningDate.atTime(13, 30).atZone(zone).toInstant().toEpochMilli())
        if (searchEnd - searchStart < MIN_TOTAL_SLEEP_MS) return null

        val latestBedStart = morningDate.atTime(4, 45).atZone(zone).toInstant().toEpochMilli()
        val earliestWakeEnd = morningDate.atTime(4, 30).atZone(zone).toInstant().toEpochMilli()

        // Normalizăm și unim intervalele active suprapuse sau lipite (< 60 s între ele).
        val sorted = activeIntervals
            .mapNotNull { r ->
                val s = r.first.coerceAtLeast(searchStart)
                val e = r.last.coerceAtMost(searchEnd)
                if (e > s) s..e else null
            }
            .sortedBy { it.first }
        if (sorted.isEmpty()) return null

        val mergedActive = ArrayList<LongRange>()
        for (r in sorted) {
            if (mergedActive.isEmpty()) {
                mergedActive += r
            } else {
                val last = mergedActive.last()
                if (r.first <= last.last + 60_000L) {
                    mergedActive[mergedActive.lastIndex] = last.first..maxOf(last.last, r.last)
                } else {
                    mergedActive += r
                }
            }
        }

        // Trebuie să existe cel puțin o interacțiune de dimineață după trezire (telefonul a fost deja atins azi),
        // ca să nu tăiem noaptea în timp ce omul încă doarme.
        val hasMorningTouch = mergedActive.any { it.first >= earliestWakeEnd }
        if (!hasMorningTouch) return null

        // Construim pauzele de inactivitate dintre momentele de utilizare.
        data class Gap(val start: Long, val end: Long) {
            val dur: Long get() = end - start
        }
        val gaps = ArrayList<Gap>()
        var cursor = searchStart
        for (act in mergedActive) {
            if (act.first > cursor) gaps += Gap(cursor, act.first)
            cursor = maxOf(cursor, act.last)
        }
        // Notă: nu adăugăm coada de după ultima atingere până la `nowMs` decât dacă are sub 20 min;
        // trezirea este prima folosire reală de dimineață, nu ora la care deschizi pagina Somn la prânz.

        val longGaps = gaps.filter { it.dur >= MIN_SEGMENT_MS }
        if (longGaps.isEmpty()) return null

        // Unim segmentele lungi de somn despărțite doar de o scurtă verificare nocturnă a telefonului (≤ 12 min).
        data class Candidate(val start: Long, val end: Long, val wakesMs: List<LongRange>)
        val candidates = ArrayList<Candidate>()
        var i = 0
        while (i < longGaps.size) {
            var curStart = longGaps[i].start
            var curEnd = longGaps[i].end
            val wakes = ArrayList<LongRange>()
            var j = i + 1
            while (j < longGaps.size) {
                val nextGap = longGaps[j]
                val breakDur = nextGap.start - curEnd
                val inNightHours = curEnd >= morningDate.minusDays(1).atTime(23, 0).atZone(zone).toInstant().toEpochMilli() &&
                    nextGap.start <= morningDate.atTime(7, 30).atZone(zone).toInstant().toEpochMilli()
                if (breakDur in 1..BRIEF_CHECK_MAX_MS && inNightHours && (nextGap.end - curStart) <= MAX_TOTAL_SLEEP_MS) {
                    wakes += curEnd..nextGap.start
                    curEnd = nextGap.end
                    j++
                } else {
                    break
                }
            }
            candidates += Candidate(curStart, curEnd, wakes)
            i = j
        }

        val best = candidates
            .filter { c ->
                val total = c.end - c.start
                val wakeSum = c.wakesMs.sumOf { it.last - it.first }
                c.start <= latestBedStart &&
                    c.end >= earliestWakeEnd &&
                    total in MIN_TOTAL_SLEEP_MS..MAX_TOTAL_SLEEP_MS &&
                    (total - wakeSum) >= MIN_TOTAL_SLEEP_MS
            }
            .maxByOrNull { c -> (c.end - c.start) - c.wakesMs.sumOf { it.last - it.first } }
            ?: return null

        val wakeRangesMin = best.wakesMs.mapNotNull { w ->
            val sMin = ((w.first - best.start) / 60_000L).toInt()
            val eMin = (((w.last - best.start) + 59_999L) / 60_000L).toInt().coerceAtLeast(sMin + 1)
            val totalMin = ((best.end - best.start) / 60_000L).toInt()
            if (sMin < totalMin) sMin..(eMin - 1).coerceAtMost(totalMin - 1) else null
        }
        return PassiveNight(best.start, best.end, wakeRangesMin)
    }

    /** Verifică dimineața (idempotent, o dată pe zi) dacă lipsește sesiunea de azi-noapte și o estimează pasiv. */
    suspend fun checkAndRecordIfNeeded(context: Context): Boolean = withContext(Dispatchers.IO) {
        try {
            val app = ForjaApp.from(context)
            if (!app.prefs.sleepAutoDetectOn.first()) return@withContext false
            if (SleepTrackService.running) return@withContext false

            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            val nowTime = Instant.ofEpochMilli(now).atZone(zone).toLocalTime()
            if (nowTime.isBefore(LocalTime.of(5, 30))) return@withContext false

            val todayEpoch = today.toEpochDay()
            if (app.prefs.sleepAutoLastDay.first() >= todayEpoch) return@withContext false

            val dao = app.db.sleepDao()
            if (dao.activeSessionOnce() != null) return@withContext false

            val yesterdayEvening = today.minusDays(1).atTime(19, 0).atZone(zone).toInstant().toEpochMilli()
            val todayEarlyMorning = today.atTime(3, 0).atZone(zone).toInstant().toEpochMilli()
            val recent = dao.recent(6).first()
            val alreadyRecorded = recent.any { s ->
                s.startAt >= yesterdayEvening || (s.endAt ?: 0L) >= todayEarlyMorning
            }
            if (alreadyRecorded) {
                app.prefs.setSleepAutoLastDay(todayEpoch)
                return@withContext false
            }

            val activeIntervals = collectScreenActiveIntervals(context, yesterdayEvening, now)
            if (activeIntervals.size < 2) return@withContext false

            val passive = detectNightWindow(today, zone, activeIntervals, now) ?: return@withContext false
            val staging = SleepStaging.stagePassiveAuto(passive.totalMin, passive.wakeRangesMin)
            val summary = SleepStaging.localSummary(
                totalMin = passive.totalMin,
                score = staging.score,
                awakenings = staging.awakenings,
                snoreCount = 0,
                talkCount = 0,
                measurement = "passive_auto"
            )

            val insertedId = dao.insert(
                SleepSessionEntity(
                    startAt = passive.startAt,
                    endAt = passive.endAt,
                    movements = 0,
                    score = staging.score,
                    deepMin = staging.deepMin,
                    lightMin = staging.lightMin,
                    remMin = staging.remMin,
                    phases = staging.phases,
                    summary = summary,
                    recordedUntil = 0L,
                    ownerUid = app.auth.currentUid
                )
            )
            val savedEntity = SleepSessionEntity(
                id = insertedId,
                startAt = passive.startAt,
                endAt = passive.endAt,
                movements = 0,
                score = staging.score,
                deepMin = staging.deepMin,
                lightMin = staging.lightMin,
                remMin = staging.remMin,
                phases = staging.phases,
                summary = summary,
                recordedUntil = 0L,
                ownerUid = app.auth.currentUid
            )
            try {
                val dir = AacRecorder.sessionDir(context.filesDir, insertedId).apply { mkdirs() }
                File(dir, SleepTrackService.STAGING_FILE).writeText(SleepStaging.toJson(staging))
            } catch (_: Exception) { }
            try {
                SleepCloud.sleep(
                    uid = app.auth.currentUid,
                    s = savedEntity,
                    snoreCount = 0,
                    talkCount = 0,
                    soundCount = 0,
                    measurement = "passive_auto",
                    extras = mapOf("state" to "done", "bedtime" to SleepCloud.bedtime(app)) + SleepNightDoc.stagingMap(staging)
                )
            } catch (_: Exception) { }

            app.prefs.setSleepAutoLastDay(todayEpoch)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun collectScreenActiveIntervals(context: Context, fromMs: Long, toMs: Long): List<LongRange> {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return emptyList()
        val events = try { usm.queryEvents(fromMs, toMs) } catch (_: Exception) { null } ?: return emptyList()
        val intervals = ArrayList<LongRange>()
        var screenOnAt = 0L
        var appResumeAt = 0L
        var activePkg: String? = null
        val ev = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(ev)
            val t = ev.timeStamp
            if (t <= 0L) continue
            when (ev.eventType) {
                UsageEvents.Event.SCREEN_INTERACTIVE,
                UsageEvents.Event.KEYGUARD_HIDDEN -> {
                    if (screenOnAt == 0L) screenOnAt = t
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                UsageEvents.Event.KEYGUARD_SHOWN -> {
                    if (screenOnAt > 0L && t >= screenOnAt) {
                        intervals += screenOnAt..maxOf(t, screenOnAt + 15_000L)
                        screenOnAt = 0L
                    }
                    if (appResumeAt > 0L && t >= appResumeAt) {
                        intervals += appResumeAt..maxOf(t, appResumeAt + 15_000L)
                        appResumeAt = 0L
                        activePkg = null
                    }
                }
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    val pkg = ev.packageName ?: ""
                    if (pkg.isNotEmpty() && pkg !in IGNORED_BG_PACKAGES) {
                        if (appResumeAt == 0L) {
                            appResumeAt = t
                            activePkg = pkg
                        }
                        // Fiecare deschidere de aplicație marchează minimum 30 s de activitate reală.
                        intervals += t..(t + 30_000L)
                    }
                }
                UsageEvents.Event.ACTIVITY_PAUSED,
                UsageEvents.Event.ACTIVITY_STOPPED -> {
                    val pkg = ev.packageName ?: ""
                    if (appResumeAt > 0L && pkg == activePkg && t >= appResumeAt) {
                        intervals += appResumeAt..maxOf(t, appResumeAt + 15_000L)
                        appResumeAt = 0L
                        activePkg = null
                    }
                }
            }
        }
        if (screenOnAt > 0L && toMs > screenOnAt) {
            intervals += screenOnAt..toMs
        }
        if (appResumeAt > 0L && toMs > appResumeAt) {
            intervals += appResumeAt..minOf(toMs, appResumeAt + 15 * 60_000L)
        }
        return intervals
    }
}
