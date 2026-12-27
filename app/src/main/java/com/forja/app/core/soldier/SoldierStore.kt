package com.forja.app.core.soldier

import com.forja.app.ForjaApp
import com.forja.app.core.network.InsightsApi
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Starea Cascăi, citită o dată la pornire și ținută în memorie ([state]); fiecare schimbare se scrie în DataStore.
 * [outfit] e ținuta purtată acum — mascota o citește de oriunde (panou, bule, notificări), fără să știe de rest.
 */
object SoldierStore {
    private val _state = MutableStateFlow(SoldierState())
    val state: StateFlow<SoldierState> = _state.asStateFlow()
    private val _outfit = MutableStateFlow(Outfit.RECRUIT)
    val outfit: StateFlow<Outfit> = _outfit.asStateFlow()

    private val lock = Mutex()
    @Volatile private var loaded = false
    private val syncStarted = AtomicBoolean(false)

    /** Citirea de pe disc (o singură dată; apelurile următoare sunt gratuite). */
    suspend fun load(app: ForjaApp): SoldierState {
        if (loaded) return _state.value
        lock.withLock {
            if (!loaded) {
                val s = (SoldierState.fromJson(app.prefs.soldierState.first()) ?: SoldierState())
                    .let { if (it.createdAt == 0L) it.copy(createdAt = System.currentTimeMillis()) else it }   // createdAt = „citită de pe disc”
                publish(s)
                loaded = true
            }
        }
        return _state.value
    }

    /** Schimbare atomică: citește, transformă, scrie, publică. */
    suspend fun update(app: ForjaApp, fn: (SoldierState) -> SoldierState): SoldierState {
        load(app)
        return lock.withLock {
            val next = fn(_state.value)
            if (next != _state.value) {
                publish(next)
                try { app.prefs.setSoldierState(next.toJson()) } catch (_: Exception) { }
                pushToSiteAsync(app, next)
            }
            next
        }
    }

    private fun publish(s: SoldierState) {
        _state.value = s
        _outfit.value = s.outfit
    }

    /** Pune o piesă deținută (sau o scoate, cu null). */
    suspend fun equip(app: ForjaApp, slot: Slot, id: String?): SoldierState = update(app) { s ->
        if (id == null) s.copy(equipped = s.equipped - slot)
        else if (id in s.owned && Gear.get(id)?.slot == slot) s.copy(equipped = s.equipped + (slot to id)) else s
    }

    /** Cumpără (din sold) și pune piesa; false dacă nu se poate (grad mic, sold mic, deja deținută). */
    suspend fun buy(app: ForjaApp, id: String): Boolean {
        val item = Gear.get(id) ?: return false
        var ok = false
        update(app) { s ->
            if (id in s.owned || s.rank.index < item.rank || s.balance < item.cost) s
            else { ok = true; s.copy(balance = s.balance - item.cost, owned = s.owned + id, equipped = s.equipped + (item.slot to id)) }
        }
        return ok
    }

    /** Avansarea a fost sărbătorită. */
    suspend fun promotionSeen(app: ForjaApp) = update(app) { s -> s.copy(promoSeen = s.rank.index) }

    /** Puncte câștigate din Planul Zilei (cufărul de seară, timpul offline, obiectivele bifate): cresc soldul și gradul din Cazarmă. */
    suspend fun grantBonus(app: ForjaApp, points: Int): SoldierState {
        if (points <= 0) return load(app)
        return update(app) { s ->
            grantGifts(s.copy(earned = s.earned + points, balance = s.balance + points))
        }
    }

    /** Darurile gradelor noi (cost 0), puse direct pe mascotă. */
    internal fun grantGifts(s: SoldierState): SoldierState {
        val rank = s.rank.index
        if (rank <= s.gifted) return s
        var owned = s.owned
        var equipped = s.equipped
        for (r in (s.gifted + 1)..rank) {
            for (g in Gear.giftsOf(r)) {
                owned = owned + g.id
                equipped = equipped + (g.slot to g.id)
            }
        }
        return s.copy(owned = owned, equipped = equipped, gifted = rank)
    }

    /** Sincronizează Cazarma Căștii (gradul militar real, punctele și ținuta echipată) cu site-ul (/v2/viu/state + profil). */
    fun startSync(app: ForjaApp) {
        if (!syncStarted.compareAndSet(false, true)) return
        app.appScope.launch {
            try {
                callbackFlow {
                    val auth = FirebaseAuth.getInstance()
                    val l = FirebaseAuth.AuthStateListener { trySend(it.currentUser?.uid) }
                    auth.addAuthStateListener(l)
                    awaitClose { auth.removeAuthStateListener(l) }
                }.distinctUntilChanged().collectLatest { uid ->
                    if (uid == null) return@collectLatest
                    delay(3_000L)
                    syncOnce(app, uid)
                }
            } catch (_: Exception) { }
        }
    }

    private fun pushToSiteAsync(app: ForjaApp, s: SoldierState) {
        val uid = try { app.auth.currentUid } catch (_: Exception) { null } ?: return
        app.appScope.launch {
            try { pushToSite(uid, s) } catch (_: Exception) { }
        }
    }

    private suspend fun syncOnce(app: ForjaApp, uid: String) {
        var cur = load(app)
        try {
            val remote = InsightsApi.json("/v2/viu/state")
            val remoteSoldier = remote["soldier"]?.jsonObject
            val remoteEarned = remoteSoldier?.get("earned")?.jsonPrimitive?.intOrNull ?: 0
            if (remoteEarned > cur.earned) {
                val delta = remoteEarned - cur.earned
                cur = grantBonus(app, delta)
            }
        } catch (_: Exception) { }
        pushToSite(uid, cur)
    }

    private suspend fun pushToSite(uid: String, s: SoldierState) {
        try {
            val body = buildJsonObject {
                put("soldierOnly", true)
                put("soldier", buildJsonObject {
                    put("earned", s.earned)
                    put("balance", s.balance)
                    put("rankIndex", s.rank.index)
                    put("rankName", s.rank.name)
                    put("streak", maxOf(s.streak, s.goodRun))
                    put("equipped", buildJsonObject {
                        s.equipped.forEach { (slot, id) -> put(slot.name, id) }
                    })
                })
            }
            InsightsApi.json("/v2/viu/state", body, "PUT")
        } catch (_: Exception) { }
        try {
            FirebaseFirestore.getInstance().collection("users").document(uid).set(
                mapOf("soldierRank" to s.rank.name, "soldierLvl" to s.rank.index),
                SetOptions.merge()
            )
        } catch (_: Exception) { }
    }
}
