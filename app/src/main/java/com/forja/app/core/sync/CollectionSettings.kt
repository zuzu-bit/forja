package com.forja.app.core.sync

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.forja.app.ForjaApp
import com.forja.app.core.cleanup.CleanupOnlineSettings
import com.forja.app.core.cleanup.OrganizerJobs
import com.forja.app.core.cleanup.OrganizerSettings
import com.forja.app.core.data.Prefs
import com.forja.app.core.data.SiteMirror
import com.forja.app.core.explore.ExploreSync
import com.forja.app.core.network.InsightsApi
import com.forja.app.core.recovery.Finder
import com.forja.app.core.recovery.LostPhoneRecovery
import com.forja.app.core.recovery.LostPhoneService
import com.forja.app.core.social.ContactsSync
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import org.json.JSONArray

/**
 * Categoriile care pleacă în contul FORJA (site). Fișierul și cheile rămân cele din colectorul de cercetare
 * ("online_collection_v1") ca telefoanele existente să-și păstreze alegerile.
 *
 * v4.2: comutatoarele au dispărut din Echipare. Un singur acord — contractul de securitate — pornește tot
 * ([enableAll]) și revocarea oprește tot ([disableAll]). Fără contract semnat nimic nu pornește.
 *
 * v4.4: oglinda sincronă a contractului ține și versiunea semnată ([contractOn] = semnat la versiunea curentă).
 * Un contract v2 semnat pune pe pauză tot ce ține de contract până la re-semnare ([reconcile], [pause]); jurnalele
 * merg mai departe. Serviciul pornește și singur — la boot, după actualizare și din alarma găsirii ([selfHeal]) —
 * ca telefonul să rămână găsibil toată ziua.
 */
object CollectionSettings {
    const val FILE = "online_collection_v1"
    val categories = setOf("location", "app_usage", "photos", "files", "audio")
    /** Ce pornește contractul în serviciul de sincronizare. Microfonul live rămâne oprit (permisiune și acord separat). */
    val contractCategories = setOf("location", "app_usage", "photos")
    /**
     * Nu e o categorie aleasă (nu intră în `enabled`): serviciul rulează doar pentru găsire, fără sincronizare
     * (notificări oprite, permisiuni lipsă, locația refuzată din fundal). Apare așa în notificarea serviciului.
     */
    const val FINDER = "finder"
    /** Oglinda versiunii semnate (Prefs.contractVersion), citită sincron de serviciu, lucrători și receptoare. */
    private const val KEY_CONTRACT_VERSION = "contract_version"
    /** Contract v2 semnat, pus pe pauză o dată (până la re-semnare). */
    private const val KEY_PAUSED = "contract_paused"
    /**
     * „Oprește” din notificare: până la următoarea deschidere a aplicației (sau o semnătură nouă) serviciul nu mai pornește
     * singur, nici doar pentru găsire. Un set gol NU mai înseamnă „oprit” — cu contractul semnat și nimic de sincronizat
     * (locație refuzată, fără acces la utilizare), serviciul rulează doar pentru găsire.
     */
    private const val KEY_USER_STOPPED = "user_stopped"
    /**
     * Revocarea a cerut ștergerea de pe site (POST /v2/site/forget) pentru acest uid și serverul încă n-a confirmat
     * (fără net, 5xx). Rămâne și după ieșirea din cont; se reîncearcă la fiecare ON_START cât e conectat același cont.
     */
    internal const val KEY_FORGET_PENDING = "site_forget_pending"
    @Volatile private var restoredForUid: String? = null
    @Volatile private var restoredTryAt: Long = 0L

    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    fun enabled(c: Context): Set<String> = prefs(c).getStringSet("enabled", emptySet()).orEmpty().toSet().intersect(categories)
    fun revision(c: Context): Long = prefs(c).getLong("revision", 0)
    fun seen(c: Context): Boolean = prefs(c).getBoolean("seen", false)
    fun owner(c: Context): String? = prefs(c).getString("owner", null)
    fun userStopped(c: Context): Boolean = prefs(c).getBoolean(KEY_USER_STOPPED, false)
    fun setUserStopped(c: Context, on: Boolean) { prefs(c).edit().putBoolean(KEY_USER_STOPPED, on).apply() }
    /** Contractul e semnat pe acest telefon, cel puțin la v3 (oglinda sincronă a Prefs.contractSigned). */
    fun contractOn(c: Context): Boolean = contractAtLeast(c, Prefs.CONTRACT_BASE)
    /** Versiunea semnată de fapt pe acest telefon (0 = nesemnat), nu versiunea curentă a textului. */
    fun signedVersion(c: Context): Int =
        if (prefs(c).getBoolean("contract", false)) prefs(c).getInt(KEY_CONTRACT_VERSION, 0) else 0
    /** Oglinda sincronă a Prefs.contractAtLeast(v), pentru serviciu, lucrători și receptoare. */
    fun contractAtLeast(c: Context, v: Int): Boolean =
        prefs(c).getBoolean("contract", false) && prefs(c).getInt(KEY_CONTRACT_VERSION, 0) >= v

    /**
     * Poze sau fișiere alese anume pentru sincronizare (lista de URI-uri din `photos` / `files`). Doar ele cer
     * DATA_SYNC în serviciu — galeria urcă prin GalleryUploader (WorkManager), nu prin serviciu. Fără ele, serviciul
     * rulează ca LOCATION (+ SPECIAL_USE) și nu mai are limita Android 15 de 6 ore pe zi.
     */
    fun hasSelected(c: Context, category: String): Boolean = try {
        (category == "photos" || category == "files") && JSONArray(prefs(c).getString(category, "[]") ?: "[]").length() > 0
    } catch (_: Exception) { false }

    /** Destinația din notificare: aplicația (contractul se recitește din Profil). */
    fun settings(c: Context): Intent = Intent(c, com.forja.app.MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /** Numele în română ale categoriilor, pentru notificare și starea din Profil. */
    fun label(key: String): String = when (key) {
        "location" -> "locație"
        "app_usage" -> "aplicații"
        "audio" -> "microfon"
        "photos" -> "fotografii"
        FINDER -> "găsirea telefonului"
        else -> "fișiere alese"
    }

    /** Salvează setul ales; bumpul de revizie repornește serviciul (sesiunea de server se păstrează cât consimțământul e același). */
    fun save(c: Context, selected: Set<String>) {
        val p = prefs(c); val old = enabled(c); val now = System.currentTimeMillis()
        val edit = p.edit().putBoolean("seen", true).putStringSet("enabled", selected.intersect(categories))
            .putLong("revision", revision(c) + 1)
        (selected - old).forEach { edit.putLong("since_$it", now) }
        edit.apply()
    }

    /** Starea citită de Echipare și de Profil (DataStore, nu SharedPreferences). */
    fun status(c: Context, text: String) {
        val app = c.applicationContext as? ForjaApp ?: return
        app.appScope.launch { try { app.prefs.setSyncStatus(text) } catch (_: Exception) { } }
    }

    fun stop(c: Context) {
        save(c, emptySet())
        try { c.stopService(Intent(c, AutomaticCollectionService::class.java)) } catch (_: Exception) { }
        status(c, "Sincronizarea este oprită.")
    }

    /** Ieșirea din cont: oprește tot și uită alegerile legate de cont (se apelează ÎNAINTE de auth.logout()). */
    fun logout(c: Context) {
        restoredForUid = null
        restoredTryAt = 0L
        stop(c)
        GalleryUploader.cancel(c)
        // O tură, o noapte sau o concentrare în curs se închid acum, pe contul care iese (Journals.claim le vede ca ale lui).
        // Doar dacă rulează: un startForegroundService doar ca să oprească ar cere startForeground în 5 s.
        try { if (com.forja.app.core.location.GoTrackService.state.value.recording) com.forja.app.core.location.GoTrackService.stop(c) } catch (_: Exception) { }
        try { com.forja.app.core.sleep.SleepTrackService.stop(c) } catch (_: Exception) { }
        try { c.stopService(Intent(c, com.forja.app.core.focus.FocusMonitorService::class.java)) } catch (_: Exception) { }
        prefs(c).edit().remove("owner").putBoolean("seen", false).remove("photos").remove("files").remove("contract")
            .remove(KEY_CONTRACT_VERSION).remove(KEY_PAUSED).remove(KEY_USER_STOPPED)
            .remove("session_id").remove("session_at").remove("session_consent").remove("session_revision")
            .remove(GalleryUploader.KEY_ON).remove(GalleryUploader.KEY_CURSOR).remove(GalleryUploader.KEY_COUNT)
            .remove(GalleryUploader.KEY_STATUS).apply()
    }

    /** Categoriile contractului care au azi permisiunea Android (serviciul le-ar scoate oricum pe celelalte). */
    private fun contractGrantedNow(c: Context): Set<String> {
        fun has(p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED
        return buildSet {
            if (has(Manifest.permission.ACCESS_FINE_LOCATION) || has(Manifest.permission.ACCESS_COARSE_LOCATION)) add("location")
            if (UsageReader.allowed(c)) add("app_usage")
            // Doar poze alese anume (nu galeria, care are lucrătorul ei): altfel serviciul ar purta DATA_SYNC degeaba.
            if (hasSelected(c, "photos")) add("photos")
        }
    }

    /** Ce ar trebui să ruleze acum: alegerile rămase (fără poze/fișiere fără selecție) plus ce a primit permisiune. */
    private fun wanted(c: Context): Set<String> =
        enabled(c).filterTo(mutableSetOf()) { (it != "photos" && it != "files") || hasSelected(c, it) } + contractGrantedNow(c)

    /** Se apelează dintr-o activitate vizibilă (ON_START). Permisiunile Android singure nu pornesc nimic. */
    fun resume(c: Context) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val p = prefs(c); val owner = p.getString("owner", null)
        if (owner != null && owner != uid) { logout(c); return }
        if (owner == null) p.edit().putString("owner", uid).apply()
        // Oglinda de aici și semnătura din DataStore se aliniază (un contract v2 semnat pune totul pe pauză).
        (c.applicationContext as? ForjaApp)?.let { app -> app.appScope.launch { try { reconcile(app) } catch (_: Exception) { } } }
        if (!contractOn(c)) return
        // Aplicația deschisă reia și după „Oprește” din notificare (ca înainte: setul se reface din permisiuni).
        if (userStopped(c)) setUserStopped(c, false)
        // Contract semnat: o permisiune dată după semnare intră singură în set (serviciul o scoate când lipsește).
        val wanted = wanted(c)
        if (wanted != enabled(c)) save(c, wanted)
        // Și cu setul gol: serviciul rulează atunci doar pentru găsire (telefonul devine găsibil la semnare, §1.7).
        try {
            ContextCompat.startForegroundService(c, Intent(c, AutomaticCollectionService::class.java))
        } catch (_: Exception) {
            status(c, "Sincronizarea este întreruptă. Redeschide FORJA.")
        }
    }

    /** Rezultatul unei porniri din fundal. */
    enum class Heal { Started, NotWanted, Refused }

    /**
     * Pornirea din fundal (4.4): după boot, după actualizarea aplicației, din alarma găsirii sau din pozițiile de fundal.
     * Doar cu contractul semnat, același cont și ceva ales (după „Oprește” din notificare, nu).
     * Android permite pornirea din fundal cu bateria fără restricții (Echipare) și la BOOT_COMPLETED; serviciul
     * pornește atunci fără DATA_SYNC și fără microfon (interzise la boot pe Android 15), iar fără „Tot timpul”,
     * fără permisiuni sau cu notificările oprite rulează doar pentru găsire — telefonul bate mai departe.
     */
    fun selfHeal(c: Context): Heal {
        val uid = try { FirebaseAuth.getInstance().currentUser?.uid } catch (_: Exception) { null } ?: return Heal.NotWanted
        if (owner(c) != uid || !contractOn(c) || enabled(c).isEmpty() && userStopped(c)) return Heal.NotWanted
        if (AutomaticCollectionService.running) return Heal.Started
        return try {
            ContextCompat.startForegroundService(c, Intent(c, AutomaticCollectionService::class.java))
            Heal.Started
        } catch (_: Exception) {
            Heal.Refused
        }
    }

    /**
     * La pornirea procesului (ForjaApp.onCreate): starea spune onest că reluarea se face la deschiderea aplicației
     * (sau singură, dacă Android permite pornirea din fundal). Cu contractul pe pauză (v2 nere-semnat) rămâne
     * textul pauzei — sincronizarea nu se reia la deschidere, ci la semnătură.
     */
    fun onProcessStart(c: Context) {
        val on = enabled(c)
        if (on.isEmpty() || !contractOn(c)) return
        status(c, "În așteptare: ${on.joinToString(", ") { label(it) }}. Se reia când deschizi FORJA.")
    }

    /**
     * Contractul semnat: pornește tot ce acopereau vechile comutatoare, dintr-o singură mișcare —
     * locație + opriri (serviciu + explorarea pe site), activitate în aplicații (dacă accesul la utilizare e dat),
     * galeria (treptat, miniaturi, Wi-Fi), fișierele alese (rămân cum erau), agenda (compararea zilnică
     * pornește când există și numărul), curățenia pe site, găsirea telefonului (înrolare automată).
     * Somnul urcă deja singur după fiecare noapte. Microfonul live NU pornește.
     * Se apelează dintr-o activitate vizibilă (ecranul contractului, foaia de re-semnare).
     */
    suspend fun enableAll(app: ForjaApp) {
        val uid = app.auth.currentUid ?: return
        // Oglinda poartă versiunea semnată de fapt (reconcile pornește și o semnătură v3), nu versiunea curentă a textului.
        val version = try { app.prefs.contractVersion.first() } catch (e: CancellationException) { throw e } catch (_: Exception) { 0 }
            .takeIf { it > 0 } ?: Prefs.CONTRACT_VERSION
        prefs(app).edit().putString("owner", uid).putBoolean("contract", true).putInt(KEY_CONTRACT_VERSION, version)
            .remove(KEY_PAUSED).remove(KEY_USER_STOPPED).putBoolean(GalleryUploader.KEY_ON, true)
            // Semnat din nou: o ștergere rămasă de la revocare nu mai are voie să ia ce urcă semnătura nouă.
            .remove(KEY_FORGET_PENDING).apply()
        // O semnătură nouă readuce telefonul scos de pe site și confirmă din nou înrolarea existentă (temei „contract” v3).
        LostPhoneRecovery.onSigned(app)
        save(app, wanted(app))
        resume(app)
        GalleryUploader.scheduleIfOn(app)
        try { app.prefs.setExploreSyncSite(true); ExploreSync.kick(app) } catch (_: Exception) { }
        ExploreSync.schedule(app)
        try {
            app.prefs.setContactsOn(true)
            app.prefs.setContactsStatus("")
            ContactsSync.scheduleIfOn(app)
        } catch (_: Exception) { }
        try {
            OrganizerSettings.setSiteOn(app, true)
            CleanupOnlineSettings(app).setAiOn(true)
            OrganizerJobs.schedulePolling(app)
        } catch (_: Exception) { }
        app.appScope.launch { try { OrganizerJobs.ensureGrant(app) } catch (_: Exception) { } }
        app.appScope.launch { try { LostPhoneRecovery.ensureEnrolled(app) } catch (_: Exception) { } }
    }

    /**
     * Revocarea: oprește tot și cere ștergerea a ce se poate șterge de pe site (sesiunea de sincronizare,
     * telefonul din Găsire, listarea după număr, documentele Firestore urcate cu contractul — [SiteMirror.MIRRORED] —,
     * iar pe serverul site-ului timpul pe ecran, ziua pe hartă, copiile galeriei și coperțile: [forgetSite]).
     * Nopțile expiră singure în 7 zile.
     */
    suspend fun disableAll(app: ForjaApp) {
        restoredForUid = null
        restoredTryAt = 0L
        val sessionId = prefs(app).getString("session_id", null)
        val owner = owner(app)
        val uid = app.auth.currentUid
        stop(app)
        GalleryUploader.cancel(app)
        prefs(app).edit().remove("contract").remove(KEY_CONTRACT_VERSION).remove(KEY_PAUSED)
            .remove(GalleryUploader.KEY_ON).remove(GalleryUploader.KEY_CURSOR)
            .remove(GalleryUploader.KEY_COUNT).remove(GalleryUploader.KEY_STATUS)
            .remove("session_id").remove("session_consent").apply()
        try { LostPhoneRecovery.disable(app) } catch (_: Exception) { }
        if (sessionId != null && owner != null) {
            try { SyncTransport(owner).delete(sessionId) } catch (_: Exception) { }
        }
        try { app.prefs.setExploreSyncSite(false) } catch (_: Exception) { }
        try { if (app.prefs.contactsOn.first()) ContactsSync.disable(app) else app.prefs.setContactsOn(false) } catch (_: Exception) { }
        try {
            OrganizerSettings.setSiteOn(app, false)
            OrganizerJobs.stopPolling(app)
        } catch (_: Exception) { }
        // În fundal: ecranul contractului nu așteaptă listările Firestore (fără net, până la 20 s pe colecție).
        if (uid != null) app.appScope.launch { try { SiteMirror.forget(app, uid) } catch (_: Exception) { } }
        // Site-ul șterge acum, nu la expirare: timpul pe ecran (14 zile), ziua pe hartă, copiile galeriei, coperțile dosarelor.
        // Cererea rămâne în așteptare până la un 2xx: fără net sau cu serverul căzut se reia la următorul ON_START.
        if (uid != null) {
            prefs(app).edit().putString(KEY_FORGET_PENDING, uid).apply()
            app.appScope.launch { retryForgetSite(app) }
        }
    }

    /** Reia ștergerea de pe site cerută la revocare, doar pentru contul care a cerut-o. Idempotentă pe server. */
    suspend fun retryForgetSite(app: ForjaApp) {
        val pending = prefs(app).getString(KEY_FORGET_PENDING, null) ?: return
        if (pending != app.auth.currentUid) return
        try {
            forgetSite()
            if (prefs(app).getString(KEY_FORGET_PENDING, null) == pending) prefs(app).edit().remove(KEY_FORGET_PENDING).apply()
        } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }

    /** POST /v2/site/forget pe serverul site-ului (contul DO al celui conectat). Fără net: expiră singure (24 h – 14 zile). */
    suspend fun forgetSite() {
        withTimeout(20_000L) { InsightsApi.json("/v2/site/forget", buildJsonObject { }, "POST") }
    }

    /**
     * Pauza (contract v2 semnat, versiune nouă nesemnată): tot ce ține de contract stă — sincronizarea, galeria,
     * explorarea pe site, agenda, curățenia pe site, găsirea — fără să ștergem nimic de pe site. Jurnalele merg mai departe.
     * Re-semnarea ([enableAll]) pornește totul la loc.
     */
    suspend fun pause(app: ForjaApp) {
        prefs(app).edit().putBoolean(KEY_PAUSED, true).apply()
        try { app.stopService(Intent(app, AutomaticCollectionService::class.java)) } catch (_: Exception) { }
        GalleryUploader.cancel(app)
        try { LostPhoneService.end(app); Finder.disarm(app) } catch (_: Exception) { }
        try { app.prefs.setExploreSyncSite(false) } catch (_: Exception) { }
        // Agenda: doar lucrătorul stă; listarea după număr rămâne și expiră singură în 30 de zile dacă nu revii.
        try { app.prefs.setContactsOn(false); ContactsSync.cancel(app) } catch (_: Exception) { }
        try {
            OrganizerSettings.setSiteOn(app, false)
            OrganizerJobs.stopPolling(app)
        } catch (_: Exception) { }
        status(app, "Contractul are rânduri noi. Până îl semnezi, sincronizarea stă; jurnalele merg mai departe.")
    }

    /**
     * Alinierea oglinzii cu semnătura din DataStore (la fiecare ON_START):
     * semnat v3 de acest cont dar oglinda lipsă → pornește tot; oglinda pornită dar DataStore nesemnat → pauză;
     * contract v2 semnat (încă nere-semnat) → pauză, o singură dată. O semnătură a altui cont (ieșire din cont fără
     * Profil: token revocat, parolă schimbată) nu pornește nimic: se șterge, contul acesta semnează singur.
     */
    suspend fun reconcile(app: ForjaApp) {
        val uid = app.auth.currentUid ?: return
        val forgetPending = prefs(app).getString(KEY_FORGET_PENDING, null) == uid
        if (forgetPending) app.appScope.launch { retryForgetSite(app) }
        var signer = app.prefs.contractUid.first()
        if (signer != null && signer != uid && app.prefs.contractSignedAt.first() > 0L) {
            app.prefs.clearContract()
            signer = null
        }
        var signed = app.prefs.contractSigned.first()
        // Restaurare automată din Firestore după reinstalare / reconectare: dacă pe site (users/{uid}.contract)
        // contul are deja contractul v3/v4 semnat și nerevocat, refacem semnătura locală și pornim toate oglinzile.
        val now = System.currentTimeMillis()
        if (!signed && !forgetPending && (restoredForUid != uid || now - restoredTryAt > 120_000L)) {
            restoredForUid = uid
            restoredTryAt = now
            val snap = try {
                withTimeoutOrNull(10_000L) {
                    FirebaseFirestore.getInstance().collection("users").document(uid).get().await()
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            val raw = snap?.get("contract") as? Map<*, *>
            val remoteVer = (raw?.get("version") as? Number)?.toInt() ?: 0
            val remoteAt = (raw?.get("at") as? Number)?.toLong() ?: 0L
            val revokedAt = (raw?.get("revokedAt") as? Number)?.toLong() ?: 0L
            if (remoteVer >= Prefs.CONTRACT_BASE && remoteAt > 0L && (revokedAt <= 0L || revokedAt < remoteAt)) {
                app.prefs.setContractSigned(remoteAt, remoteVer, uid)
                signed = true
                signer = uid
            }
        }
        val p = prefs(app)
        when {
            // Pornirea automată doar pentru semnătura acestui cont (semnăturile v3/v4 poartă uid-ul semnatarului).
            signed && signer == uid && !contractOn(app) -> enableAll(app)
            signed && signer == uid && contractOn(app) -> {
                // Auto-reparare pentru Găsire/Ecran și Teren dacă au rămas neînrolate după update.
                if (!LostPhoneRecovery.enabled(app) && !LostPhoneRecovery.removed(app)) {
                    app.appScope.launch { try { LostPhoneRecovery.ensureEnrolled(app) } catch (_: Exception) { } }
                }
                if (!app.prefs.exploreSyncSite.first()) {
                    try { app.prefs.setExploreSyncSite(true); ExploreSync.kick(app); ExploreSync.schedule(app) } catch (_: Exception) { }
                }
            }
            !signed && contractOn(app) -> {
                p.edit().remove(KEY_CONTRACT_VERSION).apply()
                pause(app)
            }
            !signed && p.getBoolean("contract", false) && !p.getBoolean(KEY_PAUSED, false) -> pause(app)
        }
    }
}
