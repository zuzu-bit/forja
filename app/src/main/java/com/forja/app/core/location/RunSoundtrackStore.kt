package com.forja.app.core.location

import android.content.Context
import java.io.File
import java.util.Locale

/**
 * O melodie ascultată în timpul unei curse GO (alergare / mers / ciclism), cu intervalul de kilometri și
 * viteza medie atinsă pe durata ei — pentru secțiunea „Coloana sonoră a cursei” din recap.
 */
data class RunSongSplit(
    val title: String,
    val artist: String,
    val app: String,
    val listenedSec: Long,
    val startDistanceM: Double,
    val endDistanceM: Double
) {
    val deltaDistanceM: Double get() = (endDistanceM - startDistanceM).coerceAtLeast(0.0)
    val avgSpeedMps: Double get() = if (listenedSec >= 10L && deltaDistanceM >= 15.0) deltaDistanceM / listenedSec.toDouble() else 0.0
    /** Secunde pe kilometru (pentru alergare / mers), sau 0 dacă nu există deplasare măsurabilă. */
    val paceSecPerKm: Long get() = if (avgSpeedMps > 0.25) (1000.0 / avgSpeedMps).toLong() else 0L
}

/**
 * Colector pur (testabil pe JVM) al melodiilor cântate în timpul cursei: filtrează fragmentele sub 10 s
 * (skip-uri rapide) și calculează distanța parcursă pe fiecare piesă.
 */
class RunSoundtrackTracker {
    private class Active(
        val key: String,
        val title: String,
        val artist: String,
        val app: String,
        val startDistanceM: Double,
        var lastDistanceM: Double,
        var accumMs: Long = 0L,
        var playingSinceMs: Long = 0L
    )

    private val finished = ArrayList<RunSongSplit>()
    private var active: Active? = null

    @Synchronized
    fun onTick(
        title: String?,
        artist: String?,
        app: String?,
        playing: Boolean,
        distanceM: Double,
        nowMs: Long
    ) {
        val cleanTitle = title?.trim().orEmpty()
        val cleanArtist = artist?.trim().orEmpty()
        val cleanApp = app?.trim().orEmpty()
        val key = if (cleanTitle.isNotEmpty()) "${cleanTitle.lowercase()}|${cleanArtist.lowercase()}" else null

        val cur = active
        if (cur != null && key != cur.key) {
            closeActive(cur, distanceM, nowMs)
            active = null
        }

        if (key == null) return
        val current = active ?: if (playing) {
            Active(
                key = key,
                title = cleanTitle,
                artist = cleanArtist,
                app = cleanApp,
                startDistanceM = distanceM,
                lastDistanceM = distanceM,
                playingSinceMs = nowMs
            ).also { active = it }
        } else null

        if (current != null) {
            current.lastDistanceM = maxOf(current.lastDistanceM, distanceM)
            if (playing && current.playingSinceMs == 0L) {
                current.playingSinceMs = nowMs
            } else if (!playing && current.playingSinceMs != 0L) {
                current.accumMs += (nowMs - current.playingSinceMs).coerceAtLeast(0L)
                current.playingSinceMs = 0L
            }
        }
    }

    @Synchronized
    fun finish(finalDistanceM: Double, nowMs: Long): List<RunSongSplit> {
        active?.let { closeActive(it, finalDistanceM, nowMs) }
        active = null
        return finished.toList()
    }

    private fun closeActive(a: Active, distanceM: Double, nowMs: Long) {
        if (a.playingSinceMs != 0L) {
            a.accumMs += (nowMs - a.playingSinceMs).coerceAtLeast(0L)
            a.playingSinceMs = 0L
        }
        val endDist = maxOf(a.lastDistanceM, distanceM)
        val sec = a.accumMs / 1000L
        if (sec < MIN_LISTEN_SEC) return
        val prev = finished.lastOrNull()
        if (prev != null && prev.title.equals(a.title, ignoreCase = true) && prev.artist.equals(a.artist, ignoreCase = true)) {
            finished[finished.lastIndex] = prev.copy(
                listenedSec = prev.listenedSec + sec,
                endDistanceM = maxOf(prev.endDistanceM, endDist)
            )
        } else if (finished.size < MAX_TRACKS_PER_RUN) {
            finished += RunSongSplit(
                title = a.title,
                artist = a.artist,
                app = a.app,
                listenedSec = sec,
                startDistanceM = a.startDistanceM,
                endDistanceM = endDist
            )
        }
    }

    companion object {
        const val MIN_LISTEN_SEC = 10L
        const val MAX_TRACKS_PER_RUN = 40

        /** Indexul melodiei pe care utilizatorul a avut cea mai mare viteză medie (cel mai bun pace). */
        fun bestSpeedIndex(splits: List<RunSongSplit>): Int {
            var bestIdx = -1
            var bestSpeed = 0.0
            for ((i, s) in splits.withIndex()) {
                if (s.avgSpeedMps > bestSpeed && s.deltaDistanceM >= 25.0) {
                    bestSpeed = s.avgSpeedMps
                    bestIdx = i
                }
            }
            return bestIdx
        }
    }
}

/** Stocare locală ușoară (fără migrare Room) a coloanei sonore per activitate, păstrând ultimele 30 de curse. */
object RunSoundtrackStore {
    private const val DIR = "run_soundtracks"
    private const val KEEP = 30

    fun save(context: Context, activityId: Long, splits: List<RunSongSplit>) {
        if (activityId <= 0L || splits.isEmpty()) return
        try {
            val dir = File(context.filesDir, DIR).apply { mkdirs() }
            File(dir, "run_$activityId.json").writeText(encode(splits))
            val files = dir.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
            if (files.size > KEEP) {
                files.drop(KEEP).forEach { try { it.delete() } catch (_: Exception) { } }
            }
        } catch (_: Exception) { }
    }

    fun load(context: Context, activityId: Long): List<RunSongSplit> {
        if (activityId <= 0L) return emptyList()
        return try {
            val f = File(File(context.filesDir, DIR), "run_$activityId.json")
            if (!f.exists()) emptyList() else decode(f.readText())
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun clean(s: String, max: Int = 140): String =
        s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim().take(max)

    fun encode(splits: List<RunSongSplit>): String = splits.joinToString("\n") { s ->
        listOf(
            clean(s.title),
            clean(s.artist),
            clean(s.app, 60),
            s.listenedSec.toString(),
            String.format(Locale.US, "%.2f", s.startDistanceM),
            String.format(Locale.US, "%.2f", s.endDistanceM)
        ).joinToString("\t")
    }

    fun decode(raw: String?): List<RunSongSplit> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = ArrayList<RunSongSplit>()
        for (line in raw.lineSequence()) {
            val p = line.split('\t')
            if (p.size < 6) continue
            val title = p[0].trim()
            if (title.isEmpty()) continue
            out += RunSongSplit(
                title = title,
                artist = p[1].trim(),
                app = p[2].trim(),
                listenedSec = p[3].toLongOrNull() ?: 0L,
                startDistanceM = p[4].toDoubleOrNull() ?: 0.0,
                endDistanceM = p[5].toDoubleOrNull() ?: 0.0
            )
        }
        return out
    }
}
