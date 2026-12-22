package com.forja.app.core.soldier

import com.forja.app.ForjaApp
import com.forja.app.core.util.Fmt
import com.forja.app.navigation.Route
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** O misiune zilnică: ce bifezi în FORJA ca să câștigi puncte. [route] = unde se face (null = se face singură). */
data class Mission(val id: String, val title: String, val short: String, val points: Int, val route: String?)

/** Starea unei misiuni azi, cu progres real citit din jurnale pentru micro-barele din Cazarmă. */
data class MissionStatus(
    val mission: Mission,
    val done: Boolean,
    val progress: Float = if (done) 1f else 0f,
    val detail: String = ""
)

/**
 * Misiunile de azi, calculate din ce e deja în jurnalele FORJA (fără nicio bifă manuală): o masă în jurnal, o tură,
 * un antrenament încheiat, somnul înregistrat, focusul, respirația, detoxul ținut, ordinea în telefon (Inventar),
 * un loc nou, un joc câștigat, o comandă „Hei FORJA”, prezența, energia trimisă unui prieten.
 */
object Missions {
    /** Câte misiuni fac o „zi bună” (seria). */
    const val GOOD_DAY = 3
    /** Zilele păstrate în stare. */
    private const val KEEP_DAYS = 10L
    private const val DAY_MS = 24 * 3_600_000L
    /** Bonusul seriei: la fiecare 7 zile bune la rând. */
    const val STREAK_BONUS = 50
    const val STREAK_ID = "streak7"

    val all: List<Mission> = listOf(
        Mission("present", "Prezent la apel", "Prezent", 5, null),
        Mission("cleanup", "Ordine în telefon", "Inventar", 15, Route.CLEANUP),
        Mission("meal", "O masă în jurnal", "Masă", 10, Route.NUTRITION),
        Mission("meals3", "Rație completă: trei mese", "3 mese", 10, Route.NUTRITION),
        Mission("move", "O tură de cel puțin un kilometru", "1 km", 15, Route.MAP),
        Mission("move5", "Cinci kilometri într-o zi", "5 km", 10, Route.MAP),
        Mission("workout", "Un antrenament încheiat", "Antrenament", 20, Route.WORKOUT),
        Mission("sleep", "Noaptea înregistrată", "Somn", 15, Route.SLEEP),
        Mission("focus", "Cincisprezece minute de focus", "Focus", 10, Route.FOCUS),
        Mission("breath", "Un minut de respirație", "Respiră", 5, Route.BREATH),
        Mission("detox", "Paznicul Detox ținut", "Detox", 5, Route.FOCUS),
        Mission("place", "Un loc nou pe hartă", "Loc nou", 10, Route.MAP),
        Mission("game", "Un joc câștigat", "Joc", 5, Route.WAIT_ZID),
        Mission("voice", "O comandă „Hei FORJA”", "Voce", 5, Route.VOICE),
        Mission("energy", "Energie trimisă unui prieten", "Energie", 5, Route.MAP)
    )
    val byId: Map<String, Mission> = all.associateBy { it.id }
    val maxPerDay: Int = all.sumOf { it.points }

    /** Ziua (epochDay) a clipei [now], după fusul telefonului. */
    fun dayOf(now: Long): Long = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
    private fun dayStartMillis(day: Long): Long = LocalDate.ofEpochDay(day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** Ce e bifat în ziua lui [now], din jurnale. [foreground] = FORJA e pe ecran acum (prezența). */
    suspend fun evaluate(app: ForjaApp, now: Long = System.currentTimeMillis(), foreground: Boolean = false): List<MissionStatus> {
        val day = dayOf(now)
        val dayStart = dayStartMillis(day)
        val dayEnd = dayStartMillis(day + 1)
        fun inDay(t: Long?) = t != null && t >= dayStart && t < dayEnd
        val db = app.db
        val prefs = app.prefs
        suspend fun <T> safe(default: T, block: suspend () -> T): T = try { withTimeoutOrNull(4000) { block() } ?: default } catch (_: Exception) { default }

        val meals = safe(0) { db.mealDao().mealsForDay(day).first().size }
        val km = safe(0.0) { db.activityDao().since(dayStart - DAY_MS).first().filter { inDay(it.startAt) || inDay(it.endAt) }.sumOf { it.distanceM } / 1000.0 }
        val workout = safe(false) { db.workoutDao().lastSession().first()?.let { it.endedAt != null && (inDay(it.startedAt) || inDay(it.endedAt)) } ?: false }
        val sleep = safe(false) { db.sleepDao().lastFinished().first()?.let { inDay(it.endAt) } ?: false }
        val focusMin = safe(0) { prefs.focusForest.first().let { it.first * 15 + it.third / 60 } }
        val breathSec = safe(0) { db.breathSessionDao().since(dayStart).first().filter { it.startAt < dayEnd }.maxOfOrNull { it.durationS } ?: 0 }
        val breath = breathSec >= 60
        val detox = safe(false) { prefs.detoxOn.first() }
        val cleanup = safe(false) {
            if (prefs.inventoryDoneDay.first() == day) true
            else {
                val rid = db.inventoryUndoDao().latestRunId()
                rid != null && db.inventoryUndoDao().forRun(rid).any { inDay(it.appliedAt) }
            }
        }
        val placeThresholdMs = safe(300L) { prefs.placeThresholdMin.first().coerceAtLeast(1).toLong() } * 60_000L
        val place = safe(false) { db.exploreDao().places().first().any { inDay(it.firstAt) || (it.firstAt < dayStart && inDay(it.firstAt + placeThresholdMs)) } }
        val game = safe(false) { db.gamePlayDao().since(dayStart).first().any { it.outcome == "won" && it.at < dayEnd } }
        val voice = safe(false) { prefs.voiceUsedDay.first() == day }
        val present = foreground || safe(false) { prefs.presentDay.first() == day }
        val energy = safe(false) { prefs.energySentDay.first() == day }

        val ro = Locale("ro", "RO")
        fun fmtKm(v: Double): String = String.format(ro, "%.1f", v.coerceAtLeast(0.0))

        val done = mapOf(
            "present" to present,
            "cleanup" to cleanup,
            "meal" to (meals >= 1),
            "meals3" to (meals >= 3),
            "move" to (km >= 1.0),
            "move5" to (km >= 5.0),
            "workout" to workout,
            "sleep" to sleep,
            "focus" to (focusMin >= 15),
            "breath" to breath,
            "detox" to detox,
            "place" to place,
            "game" to game,
            "voice" to voice,
            "energy" to energy
        )

        val progressMap = mapOf(
            "present" to if (present) 1f else 0f,
            "cleanup" to if (cleanup) 1f else 0f,
            "meal" to (meals / 1f).coerceIn(0f, 1f),
            "meals3" to (meals / 3f).coerceIn(0f, 1f),
            "move" to (km / 1.0).toFloat().coerceIn(0f, 1f),
            "move5" to (km / 5.0).toFloat().coerceIn(0f, 1f),
            "workout" to if (workout) 1f else 0f,
            "sleep" to if (sleep) 1f else 0f,
            "focus" to (focusMin / 15f).coerceIn(0f, 1f),
            "breath" to (breathSec / 60f).coerceIn(0f, 1f),
            "detox" to if (detox) 1f else 0f,
            "place" to if (place) 1f else 0f,
            "game" to if (game) 1f else 0f,
            "voice" to if (voice) 1f else 0f,
            "energy" to if (energy) 1f else 0f
        )

        val detailMap = mapOf(
            "present" to if (present) "Prezent azi" else "La deschidere",
            "cleanup" to if (cleanup) "Plan aplicat azi" else "Curăță dosarele și dublurile",
            "meal" to "${meals.coerceAtMost(1)} / 1 masă înregistrată",
            "meals3" to "${meals.coerceAtMost(3)} / 3 mese în jurnal",
            "move" to "${fmtKm(km.coerceAtMost(1.0))} / 1,0 km parcurși",
            "move5" to "${fmtKm(km.coerceAtMost(5.0))} / 5,0 km parcurși",
            "workout" to if (workout) "Sesiune încheiată" else "0 / 1 antrenament",
            "sleep" to if (sleep) "Noapte salvată" else "În așteptare",
            "focus" to "${focusMin.coerceAtMost(15)} / 15 min fără întreruperi",
            "breath" to "${breathSec.coerceAtMost(60)} / 60 sec respirație",
            "detox" to if (detox) "Scut activ" else "Paznic oprit",
            "place" to if (place) "Loc nou marcat" else "0 / 1 loc explorat",
            "game" to if (game) "Nivel câștigat" else "0 / 1 nivel câștigat",
            "voice" to if (voice) "Comandă executată" else "Rostește o comandă",
            "energy" to if (energy) "Semnal trimis" else "Trimite unui camarad"
        )

        return all.map { m ->
            val isDone = done[m.id] == true
            MissionStatus(
                mission = m,
                done = isDone,
                progress = if (isDone) 1f else (progressMap[m.id] ?: 0f),
                detail = detailMap[m.id].orEmpty()
            )
        }
    }

    data class Sync(val state: SoldierState, val today: List<MissionStatus>, val newPoints: Int, val newlyDone: List<Mission>, val promoted: Rank?, val streakBonus: Boolean)

    suspend fun sync(app: ForjaApp, now: Long = System.currentTimeMillis(), foreground: Boolean = false): Sync {
        SoldierStore.load(app)
        val today = evaluate(app, now, foreground)
        val day = dayOf(now)
        var adv: Advance? = null
        val next = SoldierStore.update(app) { s -> advance(s, day, today).also { adv = it }.state }
        val a = adv ?: return Sync(next, today, 0, emptyList(), null, false)
        return Sync(next, today, a.newPoints, a.newly, a.promoted, a.bonus)
    }

    class Advance(val state: SoldierState, val newPoints: Int, val newly: List<Mission>, val promoted: Rank?, val bonus: Boolean)

    fun advance(s0: SoldierState, day: Long, today: List<MissionStatus>): Advance {
        val bogus = s0.days.keys.filter { it > day + 1 }
        val s = if (bogus.isEmpty()) s0 else s0.copy(
            days = s0.days - bogus.toSet(),
            goodRun = if (s0.goodRunDay > day + 1) 0 else s0.goodRun,
            goodRunDay = if (s0.goodRunDay > day + 1) 0L else s0.goodRunDay
        )
        val before = s.rank
        val already = s.doneOn(day)
        val newly = today.filter { it.done && it.mission.id !in already }.map { it.mission }
        val newPoints = newly.sumOf { it.points }
        var todaySet = already + newly.map { it.id }
        var earned = s.earned + newPoints
        var balance = s.balance + newPoints
        var run = s.goodRun
        var runDay = s.goodRunDay
        if (runDay == 0L && s.streak > 0) {
            val lastGood = listOf(day, day - 1).firstOrNull { d -> countMissions(s.days[d] ?: emptySet()) >= GOOD_DAY }
            if (lastGood != null) { run = s.streak; runDay = lastGood }
        }
        var bonus = false
        val todayGood = countMissions(todaySet) >= GOOD_DAY
        if (todayGood && runDay < day) {
            run = (if (runDay == day - 1) run else 0) + 1
            runDay = day
            if (run % 7 == 0 && STREAK_ID !in todaySet) {
                bonus = true
                todaySet = todaySet + STREAK_ID
                earned += STREAK_BONUS; balance += STREAK_BONUS
            }
        }
        val streak = if (runDay in (day - 1)..(day + 1)) run else 0
        val days = (s.days + (day to todaySet)).filterKeys { it >= day - KEEP_DAYS }
        val withDays = s.copy(earned = earned, balance = balance, days = days, streak = streak, goodRun = run, goodRunDay = runDay)
        val gifted = SoldierStore.grantGifts(withDays)
        return Advance(gifted, newPoints, newly, if (gifted.rank.index > before.index) gifted.rank else null, bonus)
    }

    /** Câte misiuni adevărate (fără bonusuri) are o zi. */
    fun countMissions(ids: Set<String>): Int = ids.count { it in byId }

    /** Punctele bifate într-o zi (cu bonusul seriei, dacă s-a dat atunci). */
    fun pointsOn(s: SoldierState, day: Long = Fmt.epochDay()): Int = s.doneOn(day).sumOf { byId[it]?.points ?: if (it == STREAK_ID) STREAK_BONUS else 0 }
}
