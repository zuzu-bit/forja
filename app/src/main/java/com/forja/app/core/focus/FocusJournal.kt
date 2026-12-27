package com.forja.app.core.focus

import android.content.Context
import com.forja.app.ForjaApp
import com.forja.app.core.data.db.FocusSessionEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Jurnalul sesiunilor de concentrare (Room `focus_sessions`): câte una deschisă pe fel — „focus” (aplicații consemnate)
 * și „detox” (detoxul digital, tot telefonul în pauză). [FocusMonitorService] le deschide, numără încercările de a deschide
 * o aplicație oprită și le închide (timer · user · system). Id-urile deschise și metadatele agregate (secunde de distragere,
 * număr agregat de interacțiuni din `drainInputLog` FĂRĂ text salvat, coduri fixe de categorie din `readScreen` FĂRĂ text)
 * stau în SharedPreferences, curățate automat la ultimele 25 de sesiuni.
 */
object FocusJournal {
    private const val FILE = "forja_focus_journal"
    /** Serviciul atinge jurnalul la ~20 s ([TOUCH_MS]); după 90 s fără atingere sesiunea e a unui serviciu oprit. */
    const val STALE_MS = 90_000L
    const val TOUCH_MS = 20_000L
    private const val KEEP_META_SESSIONS = 25
    private val lock = Mutex()

    private val _liveRevision = MutableStateFlow(0L)
    /** Emite de fiecare dată când contoarele sesiunii active se schimbă, pentru actualizare live în `FocusScreen`. */
    val liveRevision: StateFlow<Long> = _liveRevision.asStateFlow()

    data class SessionMeta(
        val distractedSec: Int = 0,
        val aggregatePulses: Int = 0,
        val contextsByPkg: Map<String, String> = emptyMap()
    )

    data class LiveStats(
        val sessionId: Long,
        val kind: String,
        val startAt: Long,
        val plannedMin: Int,
        val elapsedSec: Int,
        val effectiveSec: Int,
        val efficiencyPct: Int,
        val blockedAttempts: Int,
        val aggregatePulses: Int,
        val lastBlockedPkg: String = "",
        val lastContextCode: String = ""
    )

    private fun bumpLive() {
        _liveRevision.value = _liveRevision.value + 1L
    }

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun key(kind: String) = "open_$kind"

    fun openId(c: Context, kind: String): Long = prefs(c).getLong(key(kind), 0L)

    /** Deschide sesiunea `kind` dacă nu e deja una deschisă. Întoarce id-ul. */
    suspend fun ensureOpen(app: ForjaApp, kind: String, plannedMin: Int, rules: List<String>): Long = lock.withLock {
        val cur = openId(app, kind)
        if (cur != 0L) return@withLock cur
        val now = System.currentTimeMillis()
        val id = app.db.focusSessionDao().insert(
            FocusSessionEntity(startAt = now, kind = kind, plannedMin = plannedMin.coerceAtLeast(0), rules = MindDocs.rulesJson(rules))
        )
        prefs(app).edit()
            .putLong(key(kind), id)
            .putLong("seen_$kind", now)
            .putLong("start_$id", now)
            .putInt("plan_$id", plannedMin.coerceAtLeast(0))
            .putInt("hits_total_$id", 0)
            .apply()
        pruneOldMeta(app, id)
        bumpLive()
        id
    }

    /**
     * O încercare de a deschide `pkg` cât sesiunea `kind` e deschisă.
     * Întoarce perechea `(încercări pe această aplicație, total încercări în sesiune)`.
     */
    suspend fun hit(app: ForjaApp, kind: String, pkg: String): Pair<Int, Int> = lock.withLock {
        val id = openId(app, kind)
        if (id == 0L) return@withLock (1 to 1)
        val s = app.db.focusSessionDao().byId(id) ?: return@withLock (1 to 1)
        val updatedHitsJson = MindDocs.addHit(s.blockHits, pkg)
        app.db.focusSessionDao().update(s.copy(blockHits = updatedHitsJson))
        val parsed = MindDocs.parseHits(updatedHitsJson)
        val appCount = (parsed[pkg] ?: 1).coerceAtLeast(1)
        val total = parsed.values.sum().coerceAtLeast(appCount)
        prefs(app).edit()
            .putInt("hits_total_$id", total)
            .putString("last_pkg_$id", pkg.take(160))
            .apply()
        bumpLive()
        appCount to total
    }

    /**
     * Înregistrează timp petrecut în afara FORJA și numărul agregat de evenimente de input (din `drainInputLog().size`),
     * FĂRĂ a primi sau salva vreodată textul tastat.
     */
    fun recordDistractionTick(c: Context, kind: String, distractedMs: Long, pulses: Int) {
        val id = openId(c, kind)
        if (id == 0L) return
        val p = prefs(c)
        val prevMs = p.getLong("dist_ms_$id", 0L)
        val prevPulses = p.getInt("pulses_$id", 0)
        val nextMs = prevMs + distractedMs.coerceAtLeast(0L)
        val nextPulses = prevPulses + pulses.coerceAtLeast(0)
        p.edit()
            .putLong("dist_ms_$id", nextMs)
            .putInt("pulses_$id", nextPulses)
            .apply()
        if (pulses > 0 || (nextMs / 1000L) != (prevMs / 1000L)) bumpLive()
    }

    /**
     * Salvează DOAR codul fix de categorie din [FocusCoach.ALL_CONTEXT_CODES] (ex: "reels", "chat", "feed") pentru `(sessionId, pkg)`.
     * Orice valoare care nu e în lista fixă e ignorată.
     */
    fun recordContextCode(c: Context, sessionId: Long, pkg: String, contextCode: String) {
        if (sessionId <= 0L || pkg.isBlank() || contextCode !in FocusCoach.ALL_CONTEXT_CODES) return
        val safePkg = pkg.trim().take(160)
        if (!safePkg.all { it.isLetterOrDigit() || it == '.' || it == '_' }) return
        val p = prefs(c)
        val current = decodeContexts(p.getString("ctx_$sessionId", null)).toMutableMap()
        // Păstrăm categoria cea mai specifică dacă deja aveam una mai bogată decât "app".
        if (contextCode != "app" || current[safePkg] == null) {
            current[safePkg] = contextCode
        }
        p.edit()
            .putString("ctx_$sessionId", encodeContexts(current))
            .putString("last_ctx_$sessionId", contextCode)
            .apply()
        bumpLive()
    }

    fun sessionMeta(c: Context, sessionId: Long): SessionMeta {
        if (sessionId <= 0L) return SessionMeta()
        val p = prefs(c)
        val distSec = (p.getLong("dist_ms_$sessionId", 0L) / 1000L).toInt().coerceAtLeast(0)
        val pulses = p.getInt("pulses_$sessionId", 0).coerceAtLeast(0)
        val ctx = decodeContexts(p.getString("ctx_$sessionId", null))
        return SessionMeta(distractedSec = distSec, aggregatePulses = pulses, contextsByPkg = ctx)
    }

    fun distractedMapFor(c: Context, sessionIds: Iterable<Long>): Map<Long, Int> {
        val p = prefs(c)
        val out = HashMap<Long, Int>()
        for (sid in sessionIds) {
            val sec = (p.getLong("dist_ms_$sid", 0L) / 1000L).toInt()
            if (sec > 0) out[sid] = sec
        }
        return out
    }

    /** Citește instantaneul live al sesiunii active (Focus sau Detox) pentru afișare în timp real pe `FocusScreen`. */
    fun liveStats(c: Context, nowMs: Long = System.currentTimeMillis()): LiveStats? {
        val p = prefs(c)
        val focusId = openId(c, "focus")
        val detoxId = openId(c, "detox")
        val (kind, sid) = when {
            focusId != 0L -> "focus" to focusId
            detoxId != 0L -> "detox" to detoxId
            else -> return null
        }
        val startAt = p.getLong("start_$sid", 0L).takeIf { it > 0L } ?: nowMs
        val plannedMin = p.getInt("plan_$sid", 0).coerceAtLeast(0)
        val elapsedSec = (((nowMs - startAt).coerceAtLeast(0L)) / 1000L).toInt()
        val hits = p.getInt("hits_total_$sid", 0).coerceAtLeast(0)
        val distSec = (p.getLong("dist_ms_$sid", 0L) / 1000L).toInt().coerceAtLeast(0)
        val pulses = p.getInt("pulses_$sid", 0).coerceAtLeast(0)
        val effSec = FocusCoach.computeEffectiveFocusSec(elapsedSec, distSec, hits)
        val effPct = if (elapsedSec <= 0) 100 else ((effSec * 100) / elapsedSec).coerceIn(0, 100)
        return LiveStats(
            sessionId = sid,
            kind = kind,
            startAt = startAt,
            plannedMin = plannedMin,
            elapsedSec = elapsedSec,
            effectiveSec = effSec,
            efficiencyPct = effPct,
            blockedAttempts = hits,
            aggregatePulses = pulses,
            lastBlockedPkg = p.getString("last_pkg_$sid", "").orEmpty(),
            lastContextCode = p.getString("last_ctx_$sid", "").orEmpty()
        )
    }

    internal fun encodeContexts(map: Map<String, String>): String =
        map.entries
            .filter { it.key.isNotBlank() && it.value in FocusCoach.ALL_CONTEXT_CODES }
            .take(30)
            .joinToString(";") { "${it.key}=${it.value}" }

    internal fun decodeContexts(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split(';').mapNotNull { entry ->
            val idx = entry.indexOf('=')
            if (idx <= 0 || idx >= entry.lastIndex) return@mapNotNull null
            val pkg = entry.substring(0, idx).trim()
            val code = entry.substring(idx + 1).trim()
            if (pkg.isNotEmpty() && code in FocusCoach.ALL_CONTEXT_CODES) pkg to code else null
        }.toMap()
    }

    private fun pruneOldMeta(c: Context, latestId: Long) {
        val minKeep = (latestId - KEEP_META_SESSIONS).coerceAtLeast(1L)
        val p = prefs(c)
        val prefixes = listOf("start_", "plan_", "hits_total_", "dist_ms_", "pulses_", "ctx_", "last_pkg_", "last_ctx_")
        val toRemove = p.all.keys.filter { k ->
            val pref = prefixes.firstOrNull { k.startsWith(it) } ?: return@filter false
            val sid = k.removePrefix(pref).toLongOrNull() ?: return@filter false
            sid < minKeep
        }
        if (toRemove.isNotEmpty()) {
            p.edit().apply { toRemove.forEach { remove(it) } }.apply()
        }
    }

    /** Ultima clipă văzută a sesiunii `kind` deschise (0 = niciuna). */
    fun seen(c: Context, kind: String): Long = prefs(c).getLong("seen_$kind", 0L)

    /** Copacii crescuți când s-a deschis sesiunea focus (supraviețuiește repornirii serviciului), -1 = necunoscut. */
    fun grownAtOpen(c: Context): Int = prefs(c).getInt("grown_focus", -1)
    fun setGrownAtOpen(c: Context, v: Int) { prefs(c).edit().putInt("grown_focus", v).apply() }

    /** Serviciul e încă în post: ultima clipă văzută (pentru închiderea „system” după o oprire bruscă). */
    fun touch(c: Context) {
        val now = System.currentTimeMillis()
        prefs(c).edit().apply { for (k in listOf("focus", "detox")) if (openId(c, k) != 0L) putLong("seen_$k", now) }.apply()
    }

    /** Închide sesiunea `kind`, dacă e deschisă. */
    suspend fun end(app: ForjaApp, kind: String, endedBy: String, grown: Boolean = false, withered: Boolean = false, at: Long = System.currentTimeMillis()) = lock.withLock {
        val id = openId(app, kind); if (id == 0L) return@withLock
        prefs(app).edit().remove(key(kind)).apply()
        val s = app.db.focusSessionDao().byId(id) ?: return@withLock
        app.db.focusSessionDao().update(s.copy(endAt = at.coerceAtLeast(s.startAt), endedBy = endedBy, grown = grown, withered = withered))
        bumpLive()
    }

    /** La pornirea serviciului: ce a rămas deschis de la un serviciu oprit de Android se închide la ultima clipă văzută. */
    suspend fun closeStale(app: ForjaApp) {
        val now = System.currentTimeMillis()
        for (k in listOf("focus", "detox")) {
            if (openId(app, k) == 0L) continue
            val seen = prefs(app).getLong("seen_$k", 0L)
            if (now - seen > STALE_MS) end(app, k, "system", at = if (seen > 0) seen else now)
        }
    }
}
