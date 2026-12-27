package com.forja.app.core.soldier

import com.forja.app.ForjaApp
import com.forja.app.core.network.InsightsApi
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * FORJA 5.7 — Cele 4 Posturi / Moduri ale Zilei în care Casca își adaptează ținuta și panoul „Azi” fără a modifica
 * garderoba personală din Cazarmă ([SoldierStore]).
 */
enum class OpPosture(
    val id: String,
    val shortChip: String,
    val badgeTitle: String,
    val outfitLabel: String,
    val calmLine: String,
    val outfit: Outfit
) {
    ASSAULT_FOCUS(
        id = "ASSAULT_FOCUS",
        shortChip = "💪 Tare",
        badgeTitle = "💪 AZI TRAGEM TARE",
        outfitLabel = "Cască & vestă tactică",
        calmLine = "Ținem doar lucrurile esențiale pe ecran și blocăm distragerile.",
        outfit = Outfit(head = "helmet", eyes = "tactical_glasses", torso = "tactical_vest", belt = "tactical_belt", feet = "combat_boots")
    ),
    GARRISON_STEADY(
        id = "GARRISON_STEADY",
        shortChip = "⚖️ Normal",
        badgeTitle = "⚖️ ZI ECHILIBRATĂ",
        outfitLabel = "Capelă & geacă de teren",
        calmLine = "Mergem constant: treabă dimineața, mișcare ușoară și pază la ora de scroll.",
        outfit = Outfit(head = "patrol_cap", torso = "field_jacket", belt = "web_belt", feet = "combat_boots")
    ),
    BIVOUAC_RECOVERY(
        id = "BIVOUAC_RECOVERY",
        shortChip = "🧘‍♀️ Ușor",
        badgeTitle = "🧘‍♀️ ZI UȘOARĂ DE REFACERE",
        outfitLabel = "Hanorac comod, fără cască",
        calmLine = "Azi protejăm energia. Fără presiune — începe cu 1 minut de respirație.",
        outfit = Outfit(head = null, torso = "hoodie", feet = "sneakers")
    ),
    LEAVE_DIPLOMATIC(
        id = "LEAVE_DIPLOMATIC",
        shortChip = "✨ Oraș",
        badgeTitle = "✨ SEARĂ LIBERĂ ÎN ORAȘ",
        outfitLabel = "Uniformă elegantă de oraș",
        calmLine = "Oprim alertele de sarcini diseară ca să te bucuri liniștită de ieșire.",
        outfit = Outfit(head = "officer_cap", torso = "dress_jacket", feet = "parade_shoes")
    );

    companion object {
        fun fromId(id: String?): OpPosture = entries.firstOrNull { it.id == id } ?: GARRISON_STEADY
    }
}

data class OpObjective(
    val id: String,
    val text: String,
    val done: Boolean = false
)

data class DailyOpOrder(
    val opDate: String,
    val sentDate: String = opDate,
    val posture: OpPosture = OpPosture.GARRISON_STEADY,
    val burnoutProtected: Boolean = false,
    val eventText: String = "19:00 · Întâlnire în oraș",
    val note: String = "",
    val vulnerableHour: Int = 14,
    val objectives: List<OpObjective> = defaultObjectives(posture, burnoutProtected),
    val actionDone: Boolean = false,
    val updatedAt: Long = 0L
) {
    /**
     * Regula de revenire automată (fallback_posture = GARRISON_STEADY):
     * dacă utilizatorul nu a mai intrat pe site aseară și data planificată [opDate] a trecut deja ([todayIso] > [opDate]),
     * telefonul trece singur pe „Zi echilibrată” ca să nu rămână blocat în Permisie sau Zi grea.
     */
    fun effectiveForDate(todayIso: String): DailyOpOrder =
        if (opDate.isNotBlank() && todayIso > opDate) fallback(todayIso) else this

    fun toJson(): String {
        val o = JSONObject()
        o.put("v", 1)
        o.put("opDate", opDate)
        o.put("sentDate", sentDate)
        o.put("mode", posture.id)
        o.put("burnoutProtected", burnoutProtected)
        o.put("eventText", eventText)
        o.put("note", note)
        o.put("vulnerableHour", vulnerableHour)
        o.put("actionDone", actionDone)
        o.put("updatedAt", updatedAt)
        val arr = JSONArray()
        for (item in objectives) {
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("text", item.text)
                put("done", item.done)
            })
        }
        o.put("objectives", arr)
        return o.toString()
    }

    companion object {
        fun todayIso(): String = LocalDate.now().toString()

        fun defaultObjectives(posture: OpPosture, burnoutProtected: Boolean = false): List<OpObjective> = when (posture) {
            OpPosture.ASSAULT_FOCUS -> if (burnoutProtected) listOf(
                OpObjective("o1", "1 minut de respirație calmă dimineața"),
                OpObjective("o2", "Cel mai important lucru (fără grabă)")
            ) else listOf(
                OpObjective("o1", "Termină obiectivul principal nr. 1"),
                OpObjective("o2", "Rezolvă partea practică / exercițiile"),
                OpObjective("o3", "Recapitulare scurtă fără telefon")
            )
            OpPosture.BIVOUAC_RECOVERY -> listOf(
                OpObjective("o1", "1 minut de respirație ghidată"),
                OpObjective("o2", "Stingerea mai devreme diseară")
            )
            OpPosture.LEAVE_DIPLOMATIC -> listOf(
                OpObjective("o1", "Închide treaba cu 90 min înainte de ieșire")
            )
            OpPosture.GARRISON_STEADY -> listOf(
                OpObjective("o1", "Blocul principal de dimineață"),
                OpObjective("o2", "20 min mișcare sau plimbare")
            )
        }

        fun fallback(todayIso: String = todayIso()): DailyOpOrder = DailyOpOrder(
            opDate = todayIso,
            sentDate = todayIso,
            posture = OpPosture.GARRISON_STEADY,
            objectives = defaultObjectives(OpPosture.GARRISON_STEADY)
        )

        fun fromJson(raw: String?): DailyOpOrder? {
            if (raw.isNullOrBlank()) return null
            return try {
                val o = JSONObject(raw)
                val posture = OpPosture.fromId(o.optString("mode", OpPosture.GARRISON_STEADY.id))
                val burnout = o.optBoolean("burnoutProtected", false)
                val objs = mutableListOf<OpObjective>()
                o.optJSONArray("objectives")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val it = arr.optJSONObject(i) ?: continue
                        val txt = it.optString("text", "").trim()
                        if (txt.isNotEmpty()) {
                            objs += OpObjective(
                                id = it.optString("id", "o${i + 1}").ifBlank { "o${i + 1}" },
                                text = txt,
                                done = it.optBoolean("done", false)
                            )
                        }
                    }
                }
                val opDate = o.optString("opDate", todayIso()).ifBlank { todayIso() }
                DailyOpOrder(
                    opDate = opDate,
                    sentDate = o.optString("sentDate", opDate).ifBlank { opDate },
                    posture = posture,
                    burnoutProtected = burnout,
                    eventText = o.optString("eventText", "19:00 · Întâlnire în oraș").ifBlank { "19:00 · Întâlnire în oraș" },
                    note = o.optString("note", ""),
                    vulnerableHour = o.optInt("vulnerableHour", 14).coerceIn(0, 23),
                    objectives = objs.ifEmpty { defaultObjectives(posture, burnout) },
                    actionDone = o.optBoolean("actionDone", false),
                    updatedAt = o.optLong("updatedAt", 0L)
                )
            } catch (_: Exception) {
                null
            }
        }

        fun fromApiJson(obj: JsonObject): DailyOpOrder {
            val posture = OpPosture.fromId(obj["mode"]?.jsonPrimitive?.contentOrNull)
            val burnout = obj["burnoutProtected"]?.jsonPrimitive?.booleanOrNull ?: false
            val opDate = obj["opDate"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: todayIso()
            val sentDate = obj["sentDate"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: opDate
            val objs = (obj["objectives"] as? JsonArray)?.mapIndexedNotNull { i, el ->
                val item = el as? JsonObject ?: return@mapIndexedNotNull null
                val txt = item["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (txt.isEmpty()) null else OpObjective(
                    id = item["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "o${i + 1}",
                    text = txt,
                    done = item["done"]?.jsonPrimitive?.booleanOrNull ?: false
                )
            }.orEmpty()
            return DailyOpOrder(
                opDate = opDate,
                sentDate = sentDate,
                posture = posture,
                burnoutProtected = burnout,
                eventText = obj["eventText"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "19:00 · Întâlnire în oraș",
                note = obj["note"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                vulnerableHour = (obj["vulnerableHour"]?.jsonPrimitive?.intOrNull ?: 14).coerceIn(0, 23),
                objectives = objs.ifEmpty { defaultObjectives(posture, burnout) },
                actionDone = obj["actionDone"]?.jsonPrimitive?.booleanOrNull ?: false,
                updatedAt = obj["updatedAt"]?.jsonPrimitive?.longOrNull ?: 0L
            )
        }
    }
}

/**
 * Sincronizează Planul Zilei ([DailyOpOrder]) între site (`/v2/op-order`) și telefon, și creditează în [SoldierStore]
 * punctele câștigate pe site (cufărul de seară +50..+90 pct și timpul offline +20 pct) fără dubluri.
 */
object OpOrderSync {
    private val _state = MutableStateFlow(DailyOpOrder.fallback())
    val state: StateFlow<DailyOpOrder> = _state.asStateFlow()
    private val lock = Mutex()
    @Volatile private var loaded = false

    suspend fun loadLocal(app: ForjaApp): DailyOpOrder {
        val today = DailyOpOrder.todayIso()
        lock.withLock {
            if (!loaded) {
                val stored = DailyOpOrder.fromJson(app.prefs.opOrderJson.first())
                _state.value = (stored ?: DailyOpOrder.fallback(today)).effectiveForDate(today)
                loaded = true
            } else {
                _state.value = _state.value.effectiveForDate(today)
            }
        }
        return _state.value
    }

    /** Citește planul de pe site și creditează eventualele cufere noi în Cazarmă. Întoarce punctele noi adăugate. */
    suspend fun sync(app: ForjaApp): Int {
        loadLocal(app)
        if (app.auth.currentUid == null) return 0
        val resp = try {
            InsightsApi.json("/v2/op-order")
        } catch (_: Exception) {
            return 0
        }
        val today = DailyOpOrder.todayIso()
        var creditedPts = 0
        lock.withLock {
            val remoteOrderObj = resp["order"] as? JsonObject
            if (remoteOrderObj != null) {
                val remote = DailyOpOrder.fromApiJson(remoteOrderObj)
                val localRaw = DailyOpOrder.fromJson(app.prefs.opOrderJson.first())
                if (localRaw == null || remote.updatedAt >= localRaw.updatedAt) {
                    app.prefs.setOpOrderJson(remote.toJson())
                    _state.value = remote.effectiveForDate(today)
                }
            }
            val alreadyClaimed = app.prefs.opOrderClaimedIds.first()
            val newIds = LinkedHashSet<String>()
            val rewards = (resp["rewards"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            for (rw in rewards) {
                val id = rw["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
                val pts = (rw["pts"]?.jsonPrimitive?.intOrNull ?: 0).coerceIn(0, 200)
                if (pts > 0 && id !in alreadyClaimed && newIds.add(id)) {
                    creditedPts += pts
                }
            }
            (resp["lastReward"] as? JsonObject)?.let { rw ->
                val id = rw["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                val pts = (rw["pts"]?.jsonPrimitive?.intOrNull ?: 0).coerceIn(0, 200)
                if (id != null && pts > 0 && id !in alreadyClaimed && newIds.add(id)) {
                    creditedPts += pts
                }
            }
            if (newIds.isNotEmpty()) {
                app.prefs.addOpOrderClaimedIds(newIds)
            }
        }
        if (creditedPts > 0) {
            SoldierStore.grantBonus(app, creditedPts)
        }
        app.auth.currentUid?.let { uid ->
            try {
                FirebaseFirestore.getInstance().collection("users").document(uid)
                    .set(mapOf("posture" to _state.value.posture.id), SetOptions.merge())
            } catch (_: Exception) { }
        }
        return creditedPts
    }

    /** Bifează un obiectiv pe telefon (+15 puncte o singură dată) și sincronizează cu site-ul. */
    suspend fun toggleObjective(app: ForjaApp, objectiveId: String, done: Boolean): Int {
        loadLocal(app)
        var pts = 0
        val opDate: String
        lock.withLock {
            val cur = _state.value
            opDate = cur.opDate
            val next = cur.copy(
                objectives = cur.objectives.map { if (it.id == objectiveId) it.copy(done = done) else it },
                updatedAt = System.currentTimeMillis()
            )
            _state.value = next
            app.prefs.setOpOrderJson(next.toJson())
            val cid = "obj:$opDate:$objectiveId"
            val claimed = app.prefs.opOrderClaimedIds.first()
            if (done && cid !in claimed) {
                app.prefs.addOpOrderClaimedIds(setOf(cid))
                pts = 15
            }
        }
        if (pts > 0) SoldierStore.grantBonus(app, pts)
        try {
            InsightsApi.json(
                "/v2/op-order/progress",
                buildJsonObject {
                    put("objectiveId", objectiveId)
                    put("done", done)
                },
                method = "PATCH"
            )
        } catch (_: Exception) { }
        return pts
    }

    /** Confirmă acțiunea principală a posturii de pe telefon (+25 puncte o singură dată pe zi). */
    suspend fun completeAction(app: ForjaApp): Int {
        loadLocal(app)
        var pts = 0
        lock.withLock {
            val cur = _state.value
            val next = cur.copy(actionDone = true, updatedAt = System.currentTimeMillis())
            _state.value = next
            app.prefs.setOpOrderJson(next.toJson())
            val cid = "act:${cur.opDate}"
            val claimed = app.prefs.opOrderClaimedIds.first()
            if (cid !in claimed) {
                app.prefs.addOpOrderClaimedIds(setOf(cid))
                pts = 25
            }
        }
        if (pts > 0) SoldierStore.grantBonus(app, pts)
        try {
            InsightsApi.json(
                "/v2/op-order/progress",
                buildJsonObject { put("actionDone", true) },
                method = "PATCH"
            )
        } catch (_: Exception) { }
        return pts
    }

    /** Permite schimbarea rapidă a modului zilei direct de pe telefon (1 atingere). */
    suspend fun switchPosture(app: ForjaApp, posture: OpPosture): DailyOpOrder {
        loadLocal(app)
        val today = DailyOpOrder.todayIso()
        val next = lock.withLock {
            val updated = _state.value.copy(
                opDate = today,
                sentDate = today,
                posture = posture,
                burnoutProtected = false,
                objectives = DailyOpOrder.defaultObjectives(posture),
                actionDone = false,
                updatedAt = System.currentTimeMillis()
            )
            _state.value = updated
            app.prefs.setOpOrderJson(updated.toJson())
            updated
        }
        try {
            InsightsApi.json(
                "/v2/op-order/progress",
                buildJsonObject {
                    put("mode", posture.id)
                    put("opDate", today)
                    put("resetObjectives", true)
                },
                method = "PATCH"
            )
        } catch (_: Exception) { }
        return next
    }
}
