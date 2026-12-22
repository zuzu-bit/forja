package com.forja.app.core.location

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.forja.app.ForjaApp
import com.forja.app.MainActivity
import com.forja.app.core.data.db.ActivityEntity
import com.forja.app.core.data.db.ActivityMediaEntity
import com.forja.app.core.focus.FocusContactShield
import com.forja.app.core.music.Music
import com.forja.app.core.music.MusicStarter
import com.forja.app.core.util.Fmt
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.Collections
import kotlin.math.roundToInt

data class GoState(
    val recording: Boolean = false,
    val sport: String = "run",           // run · walk · ride
    val startedAt: Long = 0L,
    val distanceM: Double = 0.0,
    val points: List<Pair<Double, Double>> = emptyList(),
    val lastSpeedMps: Double = 0.0,
    val autoMediaOn: Boolean = false,
    val mediaCount: Int = 0,
    val activeCamera: String = "",       // "" · "back" · "front"
    val dndOn: Boolean = false
)

/**
 * Înregistrare traseu (GO) à la Strava: alergare / mers / ciclism.
 * Serviciu foreground (tip LOCATION) cu FusedLocation la 1s — polilinie live + consolă.
 * Respectă fantoma pentru users/{uid}; familia primește poziția mereu; fixurile hrănesc Explorarea.
 */
class GoTrackService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var callback: LocationCallback? = null
    private var mediaJob: Job? = null
    private var soundtrackJob: Job? = null
    private val soundtrackTracker = RunSoundtrackTracker()
    private val capturedDrafts = Collections.synchronizedList(mutableListOf<RunCameraCapture.DraftMoment>())
    private var lastFirestorePush = 0L
    private var lastLivePush = 0L
    private var liveUid: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            // Repornit de sistem după moartea procesului: nu pornim o înregistrare-fantomă.
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_STOP -> finish()
            ACTION_SET_DND -> applyDnd(intent.getBooleanExtra(EXTRA_DND, false))
            else -> begin(
                sport = intent.getStringExtra(EXTRA_SPORT) ?: "run",
                autoMedia = intent.getBooleanExtra(EXTRA_AUTO_MEDIA, true),
                wantDnd = intent.getBooleanExtra(EXTRA_DND, false)
            )
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun begin(sport: String, autoMedia: Boolean, wantDnd: Boolean = false) {
        if (state.value.recording) return
        // Fără permisiune de locație nu avem ce înregistra — și Android 14+ ar refuza startForeground.
        if (!(BgLocation.hasFine(this) || BgLocation.hasCoarse(this))) {
            stopSelf()
            return
        }
        val hasCam = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        var mediaActive = autoMedia && hasCam
        try {
            var type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
            if (Build.VERSION.SDK_INT >= 30 && mediaActive) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                if (hasMic) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(sport), type)
        } catch (_: Exception) {
            // Fallback curat doar pe locație (ex. pornire din fundal unde Android 14+ restricționează FGS camera).
            mediaActive = false
            try {
                val locType = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
                ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(sport), locType)
            } catch (_: Exception) {
                stopSelf()
                return
            }
        }
        capturedDrafts.clear()
        activeInstance = this
        val app = ForjaApp.from(this)
        val dndActive = wantDnd && FocusContactShield.hasDndAccess(this)
        state.value = GoState(
            recording = true,
            sport = sport,
            startedAt = System.currentTimeMillis(),
            autoMediaOn = mediaActive,
            dndOn = dndActive
        )
        if (dndActive) {
            FocusContactShield.activate(this, FocusContactShield.OWNER_RUNNING)
            scope.launch { FocusContactShield.syncFromPrefs(this@GoTrackService, app.prefs) }
        }
        Music.ensureStarted(this)
        MusicStarter.runBegan()
        startSoundtrackLoop()
        if (mediaActive) startMediaLoop()
        val client = LocationServices.getFusedLocationProviderClient(this)
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateDistanceMeters(2f)
            .build()
        callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                val s = state.value
                if (!s.recording) return
                try { app.explore.onLocation(loc, "go") } catch (_: Exception) { }
                val pts = s.points
                var dist = s.distanceM
                if (pts.isNotEmpty()) {
                    val (plat, plng) = pts.last()
                    val res = FloatArray(1)
                    android.location.Location.distanceBetween(plat, plng, loc.latitude, loc.longitude, res)
                    if (res[0] < 300) dist += res[0]   // ignoră salturi GPS
                }
                val speed = if (loc.hasSpeed()) loc.speed.toDouble() else 0.0
                state.value = s.copy(
                    distanceM = dist,
                    points = pts + (loc.latitude to loc.longitude),
                    lastSpeedMps = speed
                )
                // Publică live către prieteni — max la 5s; fantoma oprește users/{uid}, nu și familia.
                val now = System.currentTimeMillis()
                if (now - lastFirestorePush > 5000) {
                    lastFirestorePush = now
                    val uid = app.auth.currentUid ?: return
                    val sportNow = state.value.sport
                    if (!app.presence.isGhostNow()) {
                        FirebaseFirestore.getInstance().collection("users").document(uid).set(
                            mapOf(
                                "lat" to loc.latitude, "lng" to loc.longitude,
                                "speedMps" to speed,
                                "state" to sportNow,
                                "locUpdatedAt" to now
                            ), SetOptions.merge()
                        )
                    }
                    if (now - lastLivePush >= LIVE_EVERY_MS) {
                        lastLivePush = now
                        publishLive(uid, state.value, now)
                    }
                    scope.launch {
                        try {
                            val fam = app.prefs.familyUids.first()
                            if (fam.isNotEmpty()) {
                                app.friends.writeFamilyLoc(uid, loc.latitude, loc.longitude, speed, sportNow, fam, now)
                            }
                        } catch (_: Exception) { }
                    }
                }
            }
        }
        try {
            client.requestLocationUpdates(request, callback!!, Looper.getMainLooper())
        } catch (_: SecurityException) {
            FocusContactShield.deactivate(this, FocusContactShield.OWNER_RUNNING)
            MusicStarter.endRun(this, stopMusic = false)
            soundtrackJob?.cancel()
            soundtrackJob = null
            state.value = GoState(sport = sport)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /**
     * Tura în desfășurare pentru site (Teren: linia punctată și „ALEARGĂ ACUM · 3,2 km”): users/{uid}/live/go, doar al tău
     * (regula users/{uid}/{sub}/{doc}; prietenii văd mai departe doar pinul, și nici pe el în fantomă). La 30 s, linia
     * subțiată la cel mult 500 de puncte. Doar cu contractul semnat; se șterge la final, oricum s-ar termina tura.
     */
    private fun publishLive(uid: String, s: GoState, now: Long) {
        if (!com.forja.app.core.sync.CollectionSettings.contractAtLeast(this, 3)) return
        liveUid = uid
        try {
            FirebaseFirestore.getInstance().collection("users").document(uid).collection("live").document("go").set(
                mapOf(
                    "sport" to s.sport,
                    "startedAt" to s.startedAt,
                    "distanceM" to s.distanceM,
                    "polyline" to livePolyline(s.points),
                    "updatedAt" to now
                )
            )
        } catch (_: Exception) { }
    }

    private fun clearLive() {
        val uid = liveUid ?: return
        liveUid = null
        try { FirebaseFirestore.getInstance().collection("users").document(uid).collection("live").document("go").delete() } catch (_: Exception) { }
    }

    /** Înregistrează melodiile ascultate în timpul cursei + distanța parcursă pe fiecare piesă (pentru Recap). */
    private fun startSoundtrackLoop() {
        soundtrackJob?.cancel()
        soundtrackJob = scope.launch {
            while (state.value.recording) {
                val track = Music.nowPlaying.value
                soundtrackTracker.onTick(
                    title = track?.title,
                    artist = track?.artist,
                    app = track?.app,
                    playing = track?.playing == true,
                    distanceM = state.value.distanceM,
                    nowMs = System.currentTimeMillis()
                )
                delay(2_000L)
            }
        }
    }

    /** Bucla de captură automată (foto + video scurt 5s) cu detecție inteligentă spate vs față. */
    private fun startMediaLoop() {
        mediaJob?.cancel()
        mediaJob = scope.launch {
            var preferred = RunCameraSelector.Facing.BACK
            var attempt = 0
            while (state.value.recording && capturedDrafts.size < RunCameraSelector.MAX_ITEMS_PER_RUN) {
                delay(RunCameraSelector.delayBeforeNextMs(attempt))
                attempt++
                val snap = state.value
                if (!snap.recording) break
                val kind = RunCameraSelector.nextKind(capturedDrafts.size)
                val lastPt = snap.points.lastOrNull()
                when (val outcome = RunCameraCapture.captureMoment(
                    context = this@GoTrackService,
                    preferred = preferred,
                    kind = kind,
                    distanceM = snap.distanceM,
                    lat = lastPt?.first,
                    lng = lastPt?.second
                )) {
                    is RunCameraCapture.Outcome.Saved -> {
                        preferred = outcome.usedFacing
                        capturedDrafts.add(outcome.moment)
                        state.value = state.value.copy(
                            mediaCount = capturedDrafts.size,
                            activeCamera = outcome.usedFacing.wire
                        )
                    }
                    is RunCameraCapture.Outcome.Obstructed -> Unit
                    is RunCameraCapture.Outcome.Skipped -> Unit
                }
            }
        }
    }

    internal fun attachManual(moment: RunCameraCapture.DraftMoment) {
        if (!state.value.recording) return
        capturedDrafts.add(moment)
        state.value = state.value.copy(
            mediaCount = capturedDrafts.size,
            activeCamera = moment.camera
        )
    }

    private fun deleteDraftFiles(drafts: List<RunCameraCapture.DraftMoment>) {
        for (d in drafts) {
            try { File(d.file).delete() } catch (_: Exception) { }
            if (d.thumb.isNotBlank()) try { File(d.thumb).delete() } catch (_: Exception) { }
        }
    }

    internal fun applyDnd(enable: Boolean): Boolean {
        if (!state.value.recording) return false
        if (enable) {
            if (!FocusContactShield.hasDndAccess(this)) return false
            val ok = FocusContactShield.activate(this, FocusContactShield.OWNER_RUNNING)
            state.value = state.value.copy(dndOn = ok)
            if (ok) {
                val app = ForjaApp.from(this)
                scope.launch { FocusContactShield.syncFromPrefs(this@GoTrackService, app.prefs) }
            }
            return ok
        } else {
            FocusContactShield.deactivate(this, FocusContactShield.OWNER_RUNNING)
            state.value = state.value.copy(dndOn = false)
            return true
        }
    }

    private fun finish() {
        FocusContactShield.deactivate(this, FocusContactShield.OWNER_RUNNING)
        MusicStarter.endRun(this, stopMusic = false)
        soundtrackJob?.cancel()
        soundtrackJob = null
        mediaJob?.cancel()
        mediaJob = null
        callback?.let {
            LocationServices.getFusedLocationProviderClient(this).removeLocationUpdates(it)
        }
        callback = null
        clearLive()
        val s = state.value
        val app = ForjaApp.from(this)
        val drafts = synchronized(capturedDrafts) { capturedDrafts.toList().also { capturedDrafts.clear() } }
        val end = System.currentTimeMillis()
        val splits = soundtrackTracker.finish(s.distanceM, end)
        val durS = ((end - s.startedAt) / 1000L).coerceAtLeast(0L)
        val shouldSave = s.recording && (s.distanceM > 30 || (drafts.isNotEmpty() && durS >= 10L))
        if (shouldSave) {
            scope.launch {
                val activity = ActivityEntity(
                    startAt = s.startedAt, endAt = end,
                    distanceM = s.distanceM, durationS = durS,
                    kcal = kcalFor(s.sport, s.distanceM),
                    polyline = s.points.joinToString(";") { "${it.first},${it.second}" },
                    type = s.sport
                )
                val newId = app.db.activityDao().insert(activity)
                if (splits.isNotEmpty()) {
                    RunSoundtrackStore.save(app, newId, splits)
                }
                if (drafts.isNotEmpty()) {
                    try {
                        val mediaDao = app.db.activityMediaDao()
                        mediaDao.insertAll(
                            drafts.map { d ->
                                ActivityMediaEntity(
                                    activityId = newId,
                                    kind = d.kind,
                                    camera = d.camera,
                                    at = d.at,
                                    file = d.file,
                                    thumb = d.thumb,
                                    durationS = d.durationS,
                                    distanceM = d.distanceM,
                                    lat = d.lat,
                                    lng = d.lng
                                )
                            }
                        )
                        mediaDao.pruneKeepActivities(RunCameraSelector.KEEP_ACTIVITIES)
                        val keepIds = mediaDao.recentActivityIds(RunCameraSelector.KEEP_ACTIVITIES)
                        val keepPaths = mutableSetOf<String>()
                        for (aid in keepIds) {
                            for (m in mediaDao.forActivity(aid)) {
                                keepPaths.add(m.file)
                                if (m.thumb.isNotBlank()) keepPaths.add(m.thumb)
                            }
                        }
                        val dir = File(app.filesDir, RunCameraSelector.DIR_NAME)
                        RunCameraSelector.pruneOrphanFiles(dir, keepPaths)
                    } catch (_: Exception) { }
                }
                com.forja.app.core.data.CloudSync.activity(app.auth.currentUid, activity.copy(id = newId))
                // Publică rezumatul către prieteni: km-ii reali ai săptămânii + ultima activitate.
                app.auth.currentUid?.let { uid ->
                    try {
                        val weekM = app.db.activityDao().distanceSinceOnce(Fmt.startOfWeekMillis())
                        FirebaseFirestore.getInstance().collection("users").document(uid).set(
                            mapOf(
                                "weekKm" to weekM / 1000.0,
                                "state" to "idle",
                                "lastActivityType" to s.sport,
                                "lastActivityKm" to s.distanceM / 1000.0,
                                "lastActivityDurS" to durS,
                                "lastActivityAt" to end
                            ), SetOptions.merge()
                        )
                    } catch (_: Exception) { }
                }
                state.value = GoState(sport = s.sport)
                finishedActivity.tryEmit(newId)
                ServiceCompat.stopForeground(this@GoTrackService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        } else {
            if (drafts.isNotEmpty()) scope.launch(Dispatchers.IO) { deleteDraftFiles(drafts) }
            state.value = GoState(sport = s.sport)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun buildNotification(sport: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        // Casca (core/notify/ServiceCopy): titlul rămâne informație, textul spune ce se înregistrează și cum oprești.
        val copy = com.forja.app.core.notify.ServiceCopy
        return NotificationCompat.Builder(this, "go")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(copy.goTitle(sport))
            .setContentText(copy.GO_TEXT)
            .setStyle(NotificationCompat.BigTextStyle().bigText(copy.GO_TEXT))
            .setOngoing(true)
            .setSilent(true)
            .setGroup(com.forja.app.core.notify.Groups.GO)
            .setContentIntent(pi)
            .build()
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        FocusContactShield.deactivate(this, FocusContactShield.OWNER_RUNNING)
        MusicStarter.endRun(this, stopMusic = false)
        soundtrackJob?.cancel()
        soundtrackJob = null
        mediaJob?.cancel()
        mediaJob = null
        val leftover = synchronized(capturedDrafts) { capturedDrafts.toList().also { capturedDrafts.clear() } }
        if (leftover.isNotEmpty()) deleteDraftFiles(leftover)
        clearLive()
        callback?.let {
            LocationServices.getFusedLocationProviderClient(this).removeLocationUpdates(it)
        }
        callback = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val NOTIF_ID = 32
        const val ACTION_STOP = "com.forja.app.go.STOP"
        const val ACTION_SET_DND = "com.forja.app.go.SET_DND"
        const val EXTRA_SPORT = "sport"
        const val EXTRA_AUTO_MEDIA = "auto_media"
        const val EXTRA_DND = "dnd"
        const val LIVE_EVERY_MS = 30_000L
        const val LIVE_MAX_POINTS = 500

        /** Emis când o tură tocmai a fost salvată — MapScreen deschide automat Recap-ul (ActivityDetailScreen). */
        val finishedActivity = MutableSharedFlow<Long>(extraBufferCapacity = 1)

        @Volatile private var activeInstance: GoTrackService? = null

        /** Atașează o poză sau un clip filmat manual de utilizator în timpul turei curente. */
        fun addManualMoment(moment: RunCameraCapture.DraftMoment): Boolean {
            val svc = activeInstance ?: return false
            svc.attachManual(moment)
            return true
        }

        /** Linia live: la cel mult [LIVE_MAX_POINTS] puncte, uniform, cu primul și ultimul păstrate. */
        fun livePolyline(points: List<Pair<Double, Double>>, max: Int = LIVE_MAX_POINTS): String {
            if (points.isEmpty()) return ""
            val pick = if (points.size <= max) points else {
                val step = (points.size - 1).toDouble() / (max - 1)
                List(max) { i -> points[Math.round(i * step).toInt()] }
            }
            return pick.joinToString(";") { "%.5f,%.5f".format(java.util.Locale.US, it.first, it.second) }
        }
        val state = MutableStateFlow(GoState())

        fun kcalFor(sport: String, distanceM: Double): Int {
            val perKm = when (sport) {
                "walk" -> 50
                "ride" -> 25
                else -> 62
            }
            return (distanceM / 1000.0 * perKm).roundToInt()
        }

        fun start(context: Context, sport: String = "run", autoMedia: Boolean = true, dnd: Boolean = false) {
            try {
                context.startForegroundService(
                    Intent(context, GoTrackService::class.java)
                        .putExtra(EXTRA_SPORT, sport)
                        .putExtra(EXTRA_AUTO_MEDIA, autoMedia)
                        .putExtra(EXTRA_DND, dnd)
                )
            } catch (_: Exception) { }
        }

        /** Comută „Nu deranja” în timpul unei alergări active (din consola live de pe hartă). */
        fun setDnd(context: Context, enable: Boolean): Boolean {
            val svc = activeInstance
            if (svc != null) return svc.applyDnd(enable)
            return try {
                context.startService(
                    Intent(context, GoTrackService::class.java)
                        .setAction(ACTION_SET_DND)
                        .putExtra(EXTRA_DND, enable)
                )
                true
            } catch (_: Exception) { false }
        }
        fun stop(context: Context) {
            try {
                context.startForegroundService(
                    Intent(context, GoTrackService::class.java).setAction(ACTION_STOP)
                )
            } catch (_: Exception) { }
        }
    }
}
