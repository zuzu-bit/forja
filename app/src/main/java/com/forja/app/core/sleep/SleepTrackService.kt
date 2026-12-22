package com.forja.app.core.sleep

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.forja.app.ForjaApp
import com.forja.app.MainActivity
import com.forja.app.core.data.db.SleepEventEntity
import com.forja.app.core.data.db.SleepSessionEntity
import com.forja.app.core.focus.FocusContactShield
import com.forja.app.core.network.SleepApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Somn à la Sleep as Android:
 * · microfonul detectează sforăit/vorbit și salvează clipuri de 5s pe telefon (clasificate live pe server)
 * · toată noaptea se înregistrează în bucăți de 10 s (AAC) și urcă în timp real pe server, pe orice rețea,
 *   pentru cronologia „Noaptea, ascultată” ([SleepUpload])
 * · accelerometrul numără mișcările → stadii estimate ([SleepStaging]) → hipnogramă
 * · alarma deșteaptă: sună în fereastra de somn ușor, nu în mijlocul somnului profund
 */
class SleepTrackService : Service(), SensorEventListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Mișcare
    private var sensorManager: SensorManager? = null
    private var lastMagnitude = 9.8f
    private var movements = 0
    private var lastMovementAt = 0L
    private val movementTimes = mutableListOf<Long>()
    /** Micro-mișcări (delta > 0,35 m/s²) pe minut de la începutul sesiunii — intrare pentru [SleepStaging]. */
    private val microPerMinute = HashMap<Int, Int>()

    // Audio — 32 kHz pentru claritate; clipurile Whisper se reduc la 16 kHz.
    private var audioRecord: AudioRecord? = null
    private var audioJob: Job? = null
    private val sampleRate = 32000
    private val ringSeconds = 6
    private val ring = ShortArray(sampleRate * ringSeconds)
    private var ringPos = 0
    private var totalWritten = 0L
    /** Înregistrarea completă (AAC pe bucăți); scrisă de pe firul sesiunii, citită de pe firul audio. */
    @Volatile private var fullRecorder: AacRecorder? = null
    private var baseline = 250.0
    private var lastSnoreEventAt = 0L
    private var lastTalkEventAt = 0L
    private val peakTimes = ArrayDeque<Long>()
    private var burstStartAt = 0L
    private var burstCount = 0
    private var burstWindowStart = 0L
    // Caracteristici pentru a separa sforăitul de vorbit
    private var lpF = 0.0
    private var recentZcr = 0.04
    private var recentHigh = 0.30
    /** true cât timp sunetul de adormit era activ la eșantionul anterior — la oprire resetăm pragul camerei. */
    private var soundWasExcluded = false
    /** Ultima foșnire / voce ne-ritmică în cameră — ajută alarma circadiană și când telefonul stă pe noptieră. */
    @Volatile private var lastAcousticStirAt = 0L
    /** Modul audio ales de utilizator: true = analiză AI în cloud pe bucățile active; false = 100 % doar pe telefon. */
    @Volatile private var cloudAiAllowed = true

    private var sessionId: Long = 0
    private var sessionStartAt: Long = 0
    @Volatile private var alarmFired = false
    private var alarmJob: Job? = null
    private var uploadRetryJob: Job? = null
    /** Amânare: după „Încă 10 minute” alarma revine la această oră (0 = fără amânare). */
    @Volatile private var snoozeUntil = 0L
    // Pentru site (SleepNightDoc.Alarm / SoundUse): ce a făcut alarma și ce sunete au cântat în veghe.
    @Volatile private var alarmTarget = 0L
    @Volatile private var alarmWindowMin = 0
    @Volatile private var alarmFiredAt = 0L
    @Volatile private var alarmReason = ""
    @Volatile private var snoozes = 0
    private val soundMs = HashMap<String, Long>()
    /** Sunetul care cântă acum și de când (sub lacătul lui [soundMs]) — finalul adaugă și bucata în curs. */
    private var soundPlaying: String? = null
    private var soundSince = 0L
    private var soundJob: Job? = null
    private var wakeLock: android.os.PowerManager.WakeLock? = null

    // Promovarea în prim-plan: tipul se decide după permisiuni, niciodată 0 pe Android 14+.
    private var promoted = false
    /** true doar dacă am fost promovați cu tipul MICROPHONE — altfel nu pornim AudioRecord. */
    private var micType = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = ForjaApp.from(this)
        when (intent?.action) {
            ACTION_STOP -> {
                if (!running) {
                    // Cursă rară: comanda a venit prin startForegroundService fără sesiune vie.
                    // Onorăm contractul (promovăm), închidem sesiunea rămasă și ne oprim.
                    closeStaleSession(this)
                    cancelAlarmNotification()
                    leaveForegroundAndStop()
                    return START_NOT_STICKY
                }
                finishSession()
                return START_NOT_STICKY
            }
            ACTION_SNOOZE -> {
                if (!running) {
                    AlarmRinger.stop()
                    cancelAlarmNotification()
                    leaveForegroundAndStop()
                    return START_NOT_STICKY
                }
                snoozeAlarm(app)
                return START_STICKY
            }
            else -> {
                if (intent == null) {
                    // Repornire START_STICKY după moartea procesului: datele nopții s-au pierdut,
                    // închidem onest sesiunea rămasă deschisă și nu ne prefacem că veghem.
                    closeStaleSession(this)
                    leaveForegroundAndStop()
                    return START_NOT_STICKY
                }
                if (!promote()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startSession(app)
                return START_STICKY
            }
        }
    }

    private fun micGranted() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /**
     * Promovare în prim-plan cu tipul derivat din permisiuni:
     * · 34+: MICROPHONE dacă avem RECORD_AUDIO, altfel SPECIAL_USE (niciodată 0 → MissingForegroundServiceTypeException)
     * · 30–33: MICROPHONE sau MANIFEST
     * · <30: tipul e ignorat.
     * Întoarce false dacă nu am putut deveni prim-plan — apelantul trebuie să oprească serviciul.
     */
    private fun promote(): Boolean {
        if (promoted) return true
        val notif = buildNotification()
        val mic = micGranted()
        return try {
            when {
                Build.VERSION.SDK_INT >= 34 -> {
                    if (mic) {
                        try {
                            ServiceCompat.startForeground(this, NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                            micType = true
                        } catch (_: Exception) {
                            // SecurityException / ForegroundServiceStartNotAllowedException (pornire din fundal)
                            ServiceCompat.startForeground(this, NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                            micType = false
                        }
                    } else {
                        ServiceCompat.startForeground(this, NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                        micType = false
                    }
                }
                Build.VERSION.SDK_INT >= 30 -> {
                    ServiceCompat.startForeground(
                        this, NOTIF_ID, notif,
                        if (mic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST
                    )
                    micType = mic
                }
                else -> {
                    ServiceCompat.startForeground(this, NOTIF_ID, notif, 0)
                    micType = mic
                }
            }
            promoted = true
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Ieșire curată: notificarea de veghe dispare odată cu serviciul. */
    private fun leaveForegroundAndStop() {
        if (!promoted) promote()
        try { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) } catch (_: Exception) { }
        promoted = false
        stopSelf()
    }

    private fun cancelAlarmNotification() {
        try { NotificationManagerCompat.from(this).cancel(ALARM_NOTIF_ID) } catch (_: Exception) { }
    }

    private fun startSession(app: ForjaApp) {
        if (running) return
        running = true
        alarmTarget = 0L; alarmWindowMin = 0; alarmFiredAt = 0L; alarmReason = ""; snoozes = 0
        // WakeLock parțial: fără el, Doze amână bucla de veghe și alarma inteligentă
        // ar dormi odată cu tine. Limită de 12h ca plasă de siguranță pentru baterie.
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "forja:sleep").apply {
                setReferenceCounted(false)
                acquire(12 * 3600_000L)
            }
        } catch (_: Exception) { }
        app.presence.manualState = "sleep"
        app.auth.currentUid?.let { app.presence.publishState(it, "sleep") }
        sessionStartAt = System.currentTimeMillis()
        scope.launch {
            cloudAiAllowed = try { app.prefs.sleepCloudAiOn.first() } catch (_: Exception) { true }
            // Scutul „Nu deranja” peste noapte (cu contactele VIP permise și fără să oprească sunetele de adormit).
            try {
                if (app.prefs.sleepDndOn.first() && FocusContactShield.hasDndAccess(this@SleepTrackService)) {
                    FocusContactShield.syncFromPrefs(this@SleepTrackService, app.prefs)
                    FocusContactShield.activate(this@SleepTrackService, FocusContactShield.OWNER_SLEEP)
                }
            } catch (_: Exception) { }

            val existing = app.db.sleepDao().activeSessionOnce()
            sessionId = existing?.id ?: app.db.sleepDao().insert(
                SleepSessionEntity(startAt = sessionStartAt, ownerUid = app.auth.currentUid)
            )
            if (existing != null) sessionStartAt = existing.startAt
            // Site-ul (Somn, Azi): „Stingerea e activă de la …” cât ține veghea + plasa internă de alarmă.
            try {
                val on = app.prefs.alarmEnabled.first()
                val alarm = if (on) {
                    val win = app.prefs.alarmWindowMin.first().coerceIn(10, 90)
                    val dl = alarmDeadline(app.prefs.alarmHour.first(), app.prefs.alarmMinute.first(), sessionStartAt)
                    SleepAlarmClock.scheduleAt(this@SleepTrackService, dl)
                    SleepNightDoc.Alarm(true, dl, win)
                } else {
                    SleepAlarmClock.cancel(this@SleepTrackService)
                    null
                }
                SleepCloud.started(app.auth.currentUid, sessionId, sessionStartAt, alarm, SleepCloud.bedtime(app))
            } catch (_: Exception) { }
            // Înregistrarea completă a nopții (AAC, bucăți inteligente de 20 min cu VAD local — fără treziri radio la 10 s).
            try {
                val root = File(filesDir, "sleep_full").apply { mkdirs() }
                cleanupRecordings(root)
                // Clipurile de 5 s se păstrează 7 zile, apoi pleacă singure.
                File(filesDir, "sleep_clips").listFiles()?.forEach {
                    if (System.currentTimeMillis() - it.lastModified() > 7 * 24 * 3600_000L) it.delete()
                }
                if (micType) {
                    fullRecorder = AacRecorder(
                        sampleRate,
                        AacRecorder.sessionDir(filesDir, sessionId),
                        sessionId,
                        chunkMs = AacRecorder.SMART_CHUNK_MS
                    )
                }
            } catch (_: Exception) { }
        }
        // Mișcare
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
        // Microfon — doar dacă am fost promovați cu tipul MICROPHONE; altfel somn fără audio, onest
        // (pe Android 14+ înregistrarea sub SPECIAL_USE din fundal e refuzată de sistem).
        if (micType) startAudio()
        // Alarma deșteaptă
        startAlarmWatcher(app)
        // Sunetele de adormit: cât a cântat fiecare în timpul veghei (doar cheia și minutele).
        soundJob?.cancel()
        synchronized(soundMs) { soundMs.clear(); soundPlaying = null; soundSince = 0L }
        soundJob = scope.launch {
            SleepSounds.current.collect { now ->
                val t = System.currentTimeMillis()
                synchronized(soundMs) {
                    soundPlaying?.let { k -> soundMs[k] = (soundMs[k] ?: 0L) + (t - soundSince) }
                    soundPlaying = now; soundSince = t
                }
            }
        }
    }

    /** Ora-limită a alarmei (epoch ms): H:M azi sau, dacă a trecut de începutul veghei, mâine. */
    private fun alarmDeadline(h: Int, m: Int, startAt: Long): Long {
        val zone = ZoneId.systemDefault()
        var deadline = LocalDate.now().atTime(h, m).atZone(zone).toInstant().toEpochMilli()
        if (deadline <= startAt) deadline = LocalDate.now().plusDays(1).atTime(h, m).atZone(zone).toInstant().toEpochMilli()
        return deadline
    }

    /** Minutele fiecărui sunet de adormit, cu sunetul care încă mai cântă. */
    private fun soundUses(): List<SleepNightDoc.SoundUse> {
        val t = System.currentTimeMillis()
        val map = synchronized(soundMs) {
            HashMap(soundMs).also { m -> soundPlaying?.let { k -> m[k] = (m[k] ?: 0L) + (t - soundSince).coerceAtLeast(0L) } }
        }
        return map.map { (k, ms) -> SleepNightDoc.SoundUse(k, ((ms + 30_000L) / 60_000L).toInt()) }
    }

    /**
     * Curățenie locală în `sleep_full/`:
     * · fișierele vechi cu o singură înregistrare (`<id>.m4a`) dispar după 24 h, ca înainte;
     * · bucățile unei sesiuni dispar după 24 h dacă au urcat (serverul le ține 7 zile), altfel după 3 zile;
     * · `timeline.json` / `staging.json` / manifestul rămân 30 de zile (raportul se citește din ele).
     */
    private fun cleanupRecordings(root: File) {
        val now = System.currentTimeMillis()
        root.listFiles()?.forEach { f ->
            try {
                if (f.isFile) {
                    if (now - f.lastModified() > 24 * 3600_000L) f.delete()
                    return@forEach
                }
                if (!f.isDirectory) return@forEach
                val age = now - f.lastModified()
                if (age > 30L * 24 * 3600_000L) { f.deleteRecursively(); return@forEach }
                val progress = SleepUpload.loadProgress(f)
                f.listFiles()?.forEach { c ->
                    if (!c.name.endsWith(".m4a")) return@forEach
                    val idx = c.name.removePrefix("chunk_").removeSuffix(".m4a").toIntOrNull()
                    // „urcat” = bucata e în lista celor ajunse pe server; `done` singur poate însemna și „am renunțat”.
                    val uploaded = progress != null && idx != null && idx in progress.uploaded
                    val keepMs = if (uploaded) 24 * 3600_000L else 3L * 24 * 3600_000L
                    if (now - c.lastModified() > keepMs) c.delete()
                }
            } catch (_: Exception) { }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAudio() {
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) return
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return
        try {
            // Tampon de 2 s (16 bit mono): acoperă rotația bucăților AAC (encoder nou pe firul audio) fără să piardă mostre.
            val bufBytes = maxOf(minBuf, sampleRate * 4)
            // VOICE_RECOGNITION: reglat pentru voce, curat, fără procesări agresive de apel.
            var rec: AudioRecord? = null
            for (src in intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
                try {
                    val r = AudioRecord(src, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufBytes)
                    if (r.state == AudioRecord.STATE_INITIALIZED) { rec = r; break } else r.release()
                } catch (_: Exception) { }
            }
            if (rec == null) return
            val recorder = rec
            audioRecord = recorder
            recorder.startRecording()
            audioJob = scope.launch {
                val chunk = ShortArray(sampleRate / 10) // 100ms
                while (isActive) {
                    val n = try { recorder.read(chunk, 0, chunk.size) } catch (_: Exception) { -1 }
                    if (n <= 0) { delay(50); continue }
                    // scrie în ring
                    for (i in 0 until n) {
                        ring[ringPos] = chunk[i]
                        ringPos = (ringPos + 1) % ring.size
                    }
                    totalWritten += n
                    // înregistrarea completă (AAC)
                    fullRecorder?.feed(chunk, n)
                    processChunk(chunk, n)
                }
            }
        } catch (_: Exception) { }
    }

    /**
     * Caracteristici locale: energie (RMS), ritm (vârfuri), rata de treceri prin zero (ZCR)
     * și cât din energie e peste ~500 Hz. Sforăitul = jos, ritmic, ZCR mic; vorbirea = mai
     * sus în frecvență, ZCR mai mare, neregulată. Estimare, nu diagnostic.
     */
    private fun processChunk(chunk: ShortArray, n: Int) {
        val now = System.currentTimeMillis()
        // Excludere acustică: cât timp cântă sunetul de adormit (Ploaie/Furtună/Foc) pe difuzorul telefonului
        // + 10 s după fade-out, nu poluăm pragul camerei și nu declanșăm falsuri de sforăit sau vorbit.
        if (SleepSounds.isAudibleOrCoolingDown(now)) {
            soundWasExcluded = true
            peakTimes.clear()
            burstCount = 0
            burstStartAt = 0L
            return
        }
        if (soundWasExcluded) {
            soundWasExcluded = false
            baseline = 250.0
        }

        var sum = 0.0
        var lowSum = 0.0
        var crossings = 0
        for (i in 0 until n) {
            val x = chunk[i].toDouble()
            sum += x * x
            lpF += 0.09 * (x - lpF)              // trece-jos ~500 Hz
            lowSum += lpF * lpF
            if (i > 0 && (chunk[i] >= 0) != (chunk[i - 1] >= 0)) crossings++
        }
        val rms = sqrt(sum / n)
        val zcr = crossings.toDouble() / n
        val fullE = sum / n
        val highRatio = if (fullE > 1.0) (1.0 - (lowSum / n) / fullE).coerceIn(0.0, 1.0) else 0.0

        // baseline: urmărește lent zgomotul de fond
        if (rms < baseline * 1.5) baseline = baseline * 0.995 + rms * 0.005
        val threshold = maxOf(baseline * 2.5, 300.0)

        if (rms > threshold) {
            fullRecorder?.markActivity()
            recentZcr = recentZcr * 0.85 + zcr * 0.15
            recentHigh = recentHigh * 0.85 + highRatio * 0.15
            if (highRatio > 0.28 || zcr > 0.045) {
                lastAcousticStirAt = now
            }
            if (peakTimes.isEmpty() || now - peakTimes.last() > 300) {
                peakTimes.addLast(now)
                while (peakTimes.size > 8) peakTimes.removeFirst()
            }
            if (burstStartAt == 0L) burstStartAt = now
            if (now - burstWindowStart > 15000) { burstWindowStart = now; burstCount = 0 }
        } else {
            if (burstStartAt != 0L) {
                val burstDur = now - burstStartAt
                if (burstDur in 300..4000) burstCount++
                burstStartAt = 0L
            }
        }

        val soundsLikeSpeech = recentHigh > 0.34 && recentZcr > 0.05

        // Vorbit: rafale neregulate ȘI semnătură de vorbire → cerem serverului transcrierea REALĂ
        if (burstCount >= 3 && soundsLikeSpeech && now - lastTalkEventAt > 120_000 && now - lastSnoreEventAt > 20_000) {
            lastTalkEventAt = now
            burstCount = 0
            peakTimes.clear()
            saveTalk(now, intensityFor(rms / baseline))
            return
        }

        // Sforăit: ≥4 vârfuri ritmice ȘI NU sună a vorbire → salvăm direct, fără transcriere inventată
        if (peakTimes.size >= 4 && !soundsLikeSpeech && now - lastSnoreEventAt > 180_000) {
            val list = peakTimes.toList().takeLast(5)
            val intervals = list.zipWithNext { a, b -> b - a }
            val rhythmic = intervals.count { it in 1200..6000 }
            if (rhythmic >= 3) {
                lastSnoreEventAt = now
                saveSnore(now, (intervals.sum() / 1000).toInt().coerceAtLeast(4), intensityFor(rms / baseline))
                peakTimes.clear()
            }
        }
    }

    private fun intensityFor(ratio: Double): Int = when {
        ratio > 7 -> 3
        ratio > 4 -> 2
        else -> 1
    }

    /** Ultimele 5 s reale, la 16 kHz, normalizate ca volum — salvate LOCAL. Întoarce (bytes, cale). */
    private fun snapshotClip(): Pair<ByteArray?, String?> {
        val wantedFull = sampleRate * 5
        val copyLen = minOf(totalWritten, wantedFull.toLong()).toInt()
        if (copyLen < sampleRate) return null to null
        val full = ShortArray(copyLen)
        val start = ((ringPos - copyLen) % ring.size + ring.size) % ring.size
        for (i in 0 until copyLen) full[i] = ring[(start + i) % ring.size]
        val snap = ShortArray(copyLen / 2)                       // /2 → 16 kHz
        for (i in snap.indices) snap[i] = full[i * 2]
        var peak = 1
        for (s in snap) { val a = abs(s.toInt()); if (a > peak) peak = a }
        if (peak in 1 until 29000) {                             // ridică vorbirea slabă spre ~-1 dBFS
            val g = 29000.0 / peak
            for (i in snap.indices) snap[i] = (snap[i] * g).toInt().coerceIn(-32767, 32767).toShort()
        }
        return try {
            val dir = File(filesDir, "sleep_clips").apply { mkdirs() }
            val f = File(dir, "clip_${sessionId}_${System.currentTimeMillis()}.wav")
            writeWav(f, snap, 16000)
            f.readBytes() to f.absolutePath
        } catch (_: Exception) { null to null }
    }

    /** Sforăit — sigur pe telefon, fără server, fără transcriere. */
    private fun saveSnore(at: Long, durationS: Int, intensity: Int) {
        val app = ForjaApp.from(this)
        val (_, path) = snapshotClip()
        scope.launch {
            app.db.sleepDao().insertEvent(
                SleepEventEntity(
                    sessionId = sessionId, type = "snore", at = at,
                    durationS = durationS, intensity = intensity, clipPath = path, transcript = null
                )
            )
        }
    }

    /** Vorbit — în modul AI serverul confirmă vorbirea REALĂ; în modul „Doar pe telefon” rămâne 100 % local. */
    private fun saveTalk(at: Long, intensity: Int) {
        val app = ForjaApp.from(this)
        val (wavBytes, path) = snapshotClip()
        scope.launch {
            var type = "sound"
            var transcript: String? = null
            if (cloudAiAllowed && app.forjaApi.available && wavBytes != null) {
                val verdict = try { app.forjaApi.classifySleepAudio(wavBytes) } catch (_: Exception) { null }
                if (verdict != null && verdict.speech) {
                    type = "talk"
                    if (verdict.transcript.isNotBlank()) transcript = verdict.transcript
                }
            }
            app.db.sleepDao().insertEvent(
                SleepEventEntity(
                    sessionId = sessionId, type = type, at = at,
                    durationS = 5, intensity = intensity, clipPath = path, transcript = transcript
                )
            )
        }
    }

    /**
     * Alarma circadiană: „treaz cel târziu la H:M".
     * În fereastra aleasă (20/30/40 min înainte), te trezește DOAR dacă detectează semne reale de somn ușor
     * (mișcare recentă, micro-mișcări repetate sau foșnet/voce în cameră) — NICIODATĂ pe o formulă fixă de ceas
     * când ești nemișcat în somn profund. Altfel te lasă să dormi până la ora-limită.
     */
    private fun startAlarmWatcher(app: ForjaApp) {
        alarmJob?.cancel()
        alarmJob = scope.launch {
            while (isActive && !alarmFired) {
                delay(15_000)
                try {
                    val now = System.currentTimeMillis()
                    val gentle = try { app.prefs.alarmGentleOn.first() } catch (_: Exception) { true }
                    // Amânare activă: singura regulă e ora la care revine alarma.
                    if (snoozeUntil > 0) {
                        if (now >= snoozeUntil) {
                            snoozeUntil = 0L
                            alarmFired = true
                            SleepAlarmClock.cancel(this@SleepTrackService)
                            fireAlarm(gentle = gentle, reason = "snooze")
                        }
                        continue
                    }
                    val enabled = app.prefs.alarmEnabled.first()
                    if (!enabled) {
                        if (alarmTarget > 0L) {
                            alarmTarget = 0L
                            SleepAlarmClock.cancel(this@SleepTrackService)
                        }
                        continue
                    }
                    val h = app.prefs.alarmHour.first()
                    val m = app.prefs.alarmMinute.first()
                    val windowMs = app.prefs.alarmWindowMin.first().coerceIn(10, 90) * 60_000L
                    val deadline = alarmDeadline(h, m, sessionStartAt)
                    val windowStart = deadline - windowMs
                    if (alarmTarget != deadline) {
                        alarmTarget = deadline
                        SleepAlarmClock.scheduleAt(this@SleepTrackService, deadline)
                    }
                    alarmWindowMin = (windowMs / 60_000L).toInt()

                    val inWindow = now in windowStart until deadline
                    val curMin = ((now - sessionStartAt) / 60_000L).toInt()
                    val recentMicro = synchronized(microPerMinute) {
                        ((curMin - 2)..curMin).sumOf { microPerMinute[it] ?: 0 } >= 3
                    }
                    val recentMovement = synchronized(movementTimes) { movementTimes.any { now - it < 3 * 60_000 } } || recentMicro
                    val recentAcoustic = (now - lastAcousticStirAt) in 1 until (2 * 60_000L)

                    if (now >= deadline || (inWindow && (recentMovement || recentAcoustic))) {
                        alarmFired = true
                        alarmFiredAt = now
                        alarmReason = when {
                            now >= deadline -> "deadline"
                            recentMovement -> "movement"
                            else -> "acoustic"
                        }
                        SleepAlarmClock.cancel(this@SleepTrackService)
                        fireAlarm(gentle = gentle, reason = alarmReason)
                    }
                } catch (_: Exception) { }
            }
        }
    }

    /** „Încă 10 minute”: alarma tace și revine peste 10 minute, fără să oprească veghea. */
    private fun snoozeAlarm(app: ForjaApp) {
        AlarmRinger.stop()
        cancelAlarmNotification()
        alarmFired = false
        snoozes++
        snoozeUntil = System.currentTimeMillis() + SNOOZE_MS
        SleepAlarmClock.scheduleAt(this, snoozeUntil)
        startAlarmWatcher(app)
    }

    /**
     * Alarma nu tace niciodată: notificare cu full-screen intent + pornire directă a activității;
     * dacă notificările sunt oprite sau Android 14+ nu ne lasă alarma pe tot ecranul,
     * sună chiar serviciul. Dacă AlarmActivity nu apare în câteva secunde, tot serviciul sună.
     */
    @SuppressLint("MissingPermission")
    private fun fireAlarm(gentle: Boolean = true, reason: String = "movement") {
        val i = Intent(this, AlarmActivity::class.java).apply {
            putExtra(AlarmActivity.EXTRA_REASON, reason)
            putExtra(AlarmActivity.EXTRA_GENTLE, gentle)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val nmc = NotificationManagerCompat.from(this)
        val notificationsOn = try { nmc.areNotificationsEnabled() } catch (_: Exception) { false }
        val fullScreenOk = if (Build.VERSION.SDK_INT >= 34) {
            try { (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).canUseFullScreenIntent() } catch (_: Exception) { false }
        } else true
        try {
            val pi = PendingIntent.getActivity(this, 7, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val subtitle = if (reason == "deadline") "Am ajuns la ora-limită aleasă." else "E fereastra ta de trezire ușoară."
            val notif = NotificationCompat.Builder(this, "alarm")
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("Bună dimineața")
                .setContentText(subtitle)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setContentIntent(pi)
                .setFullScreenIntent(pi, true)
                .setOngoing(true)
                .setAutoCancel(true)
                .build()
            if (notificationsOn) nmc.notify(ALARM_NOTIF_ID, notif)
        } catch (_: Exception) { }
        try { startActivity(i) } catch (_: Exception) { }
        if (!notificationsOn || !fullScreenOk) AlarmRinger.start(this, gentle = gentle)
        scope.launch {
            delay(4_000)
            // Doar cât veghea e vie și alarma încă e „în așteptare”: după „M-am trezit” nu mai sunăm.
            if (running && alarmFired && !AlarmActivity.visible) AlarmRinger.start(this@SleepTrackService, gentle = gentle)
        }
    }

    /** Urcă o bucată tocmai închisă; echemanul vine de pe firul closer (nu blochează). */
    private fun uploadChunkRealtime(sessionId: Long, chunk: AacRecorder.Chunk, file: File) {
        if (!running) return
        scope.launch {
            try {
                val app = ForjaApp.from(this@SleepTrackService)
                val api = SleepApi.get(app.forjaApi)
                if (!api.available) return@launch
                val dir = AacRecorder.sessionDir(filesDir, sessionId)
                val p = SleepUpload.loadProgress(dir) ?: SleepUpload.Progress()
                if (chunk.index in p.uploaded || chunk.index in p.rejected) return@launch
                when (val r = api.uploadChunk(sessionId, chunk, file)) {
                    is SleepApi.Upload.Ok -> SleepUpload.saveProgress(dir, p.copy(uploaded = p.uploaded + chunk.index))
                    is SleepApi.Upload.Rejected -> SleepUpload.saveProgress(dir, p.copy(rejected = p.rejected + chunk.index))
                    is SleepApi.Upload.Retry -> { }
                }
            } catch (_: Exception) { }
        }
    }

    /** La 60 s: reia bucățile rămase (offline, retry) — rețeaua revine, urcarea continuă. */
    private fun startUploadRetry() {
        uploadRetryJob?.cancel()
        uploadRetryJob = scope.launch {
            while (isActive && running) {
                delay(60_000L)
                if (!running) break
                try {
                    val app = ForjaApp.from(this@SleepTrackService)
                    val api = SleepApi.get(app.forjaApi)
                    if (!api.available) continue
                    val dir = AacRecorder.sessionDir(filesDir, sessionId)
                    val manifest = AacRecorder.manifestFor(filesDir, sessionId, sessionStartAt) ?: continue
                    var p = SleepUpload.loadProgress(dir) ?: SleepUpload.Progress()
                    for (c in manifest.chunks) {
                        if (c.dur <= 0L) continue
                        if (c.index in p.uploaded || c.index in p.rejected) continue
                        val f = AacRecorder.chunkFile(filesDir, sessionId, c)
                        if (!f.exists() || f.length() <= 0L) continue
                        when (val r = api.uploadChunk(sessionId, c, f)) {
                            is SleepApi.Upload.Ok -> { p = p.copy(uploaded = p.uploaded + c.index); SleepUpload.saveProgress(dir, p) }
                            is SleepApi.Upload.Rejected -> { p = p.copy(rejected = p.rejected + c.index); SleepUpload.saveProgress(dir, p) }
                            is SleepApi.Upload.Retry -> break
                        }
                    }
                } catch (_: Exception) { }
            }
        }
    }

    private fun finishSession() {
        running = false
        finishing = true
        alarmFired = false
        snoozeUntil = 0L
        SleepAlarmClock.cancel(this)
        AlarmRinger.stop()
        cancelAlarmNotification()
        try { FocusContactShield.deactivate(this, FocusContactShield.OWNER_SLEEP) } catch (_: Exception) { }
        alarmJob?.cancel()
        uploadRetryJob?.cancel()
        val sounds = soundUses()
        soundJob?.cancel()
        val alarmOut = if (alarmTarget > 0L) SleepNightDoc.Alarm(true, alarmTarget, alarmWindowMin, alarmFiredAt, alarmReason, snoozes) else null
        try { wakeLock?.release() } catch (_: Exception) { }
        sensorManager?.unregisterListener(this)
        audioJob?.cancel()
        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (_: Exception) { }
        audioRecord = null
        val recorder = fullRecorder
        fullRecorder = null
        val app = ForjaApp.from(this)
        app.presence.manualState = null
        app.auth.currentUid?.let { app.presence.publishState(it, "idle") }
        val moves = movements
        val moveTimes = synchronized(movementTimes) { movementTimes.toList() }
        val micro = synchronized(microPerMinute) { HashMap(microPerMinute) }
        scope.launch {
            // Ultima bucată se închide aici (EOS, indexul MP4 — până la câteva secunde), nu pe firul principal,
            // și strict înainte de citirea manifestului de mai jos.
            try { recorder?.stop() } catch (_: Exception) { }
            val dao = app.db.sleepDao()
            dao.activeSessionOnce()?.let { s ->
                val end = System.currentTimeMillis()
                val totalMin = ((end - s.startAt) / 60000).toInt().coerceAtLeast(1)
                val events = dao.eventsForSessionOnce(s.id)
                val snoreCount = events.count { it.type == "snore" }
                val talkCount = events.count { it.type == "talk" }
                val snoreMinLocal = (events.filter { it.type == "snore" }.sumOf { it.durationS } / 60).coerceAtLeast(if (snoreCount > 0) 1 else 0)
                val acousticMin = events
                    .filter { it.type in setOf("snore", "talk", "sound") && it.intensity >= 2 }
                    .map { ((it.at - s.startAt) / 60_000L).toInt() }
                    .filter { it in 0 until totalMin }
                    .toSet()

                // Stadii estimate din mișcare (sau mod Noptieră automat când telefonul a stat pe masă fixă).
                val staging = SleepStaging.stage(
                    epochs = SleepStaging.epochs(s.startAt, totalMin, moveTimes, micro),
                    acousticDisturbancesMin = acousticMin
                )
                val phases = staging.phases
                val deep = staging.deepMin
                val light = staging.lightMin
                val rem = staging.remMin
                val score = staging.score
                try {
                    val dir = AacRecorder.sessionDir(filesDir, s.id).apply { mkdirs() }
                    File(dir, STAGING_FILE).writeText(SleepStaging.toJson(staging))
                } catch (_: Exception) { }

                var recordedUntil = 0L
                val manifest = AacRecorder.manifestFor(filesDir, s.id, s.startAt)
                val hasAudio = manifest != null && manifest.chunks.any { c ->
                    AacRecorder.chunkFile(filesDir, s.id, c).length() > 4000
                }
                if (hasAudio) recordedUntil = end + 24 * 3600_000L

                val allowCloud = try { app.prefs.sleepCloudAiOn.first() } catch (_: Exception) { cloudAiAllowed }
                val localFallback = SleepStaging.localSummary(
                    totalMin = totalMin,
                    score = score,
                    awakenings = staging.awakenings,
                    snoreCount = snoreCount,
                    talkCount = talkCount,
                    measurement = staging.measurement
                )
                val summary = if (allowCloud && app.forjaApi.available) {
                    try {
                        app.forjaApi.sleepSummary(totalMin, score, deep, rem, moves, snoreCount, talkCount)
                            ?.takeIf { it.isNotBlank() } ?: localFallback
                    } catch (_: Exception) { localFallback }
                } else localFallback

                val updated = s.copy(
                    endAt = end, movements = moves, score = score,
                    deepMin = deep, lightMin = light, remMin = rem, phases = phases,
                    summary = summary, recordedUntil = recordedUntil
                )
                dao.update(updated)
                if (hasAudio && allowCloud && app.forjaApi.available) {
                    try { SleepUpload.schedule(this@SleepTrackService, s.id) } catch (_: Exception) { }
                }
                try {
                    SleepCloud.sleep(
                        app.auth.currentUid, updated,
                        snoreCount = snoreCount,
                        talkCount = talkCount,
                        soundCount = events.count { it.type == "sound" },
                        snoreMin = snoreMinLocal,
                        coverageMin = 0,
                        measurement = staging.measurement,
                        extras = mapOf(
                            "state" to "done",
                            "alarm" to SleepNightDoc.alarmMap(alarmOut),
                            "sounds" to SleepNightDoc.soundsList(sounds),
                            "bedtime" to SleepCloud.bedtime(app)
                        ) + SleepNightDoc.stagingMap(staging)
                    )
                    SleepCloud.audio(app, s.id, recordedUntil, force = true)
                    SleepCloud.timeline(app, s.id)
                } catch (_: Exception) { }
            }
            try { ServiceCompat.stopForeground(this@SleepTrackService, ServiceCompat.STOP_FOREGROUND_REMOVE) } catch (_: Exception) { }
            promoted = false
            finishing = false
            stopSelf()
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val x = event.values[0]; val y = event.values[1]; val z = event.values[2]
        val magnitude = sqrt(x * x + y * y + z * z)
        val delta = abs(magnitude - lastMagnitude)
        lastMagnitude = magnitude
        val now = System.currentTimeMillis()
        // Micro-mișcări: sub pragul „relevant”, dar peste zgomotul senzorului — numărate pe minut.
        if (delta > 0.35f && delta <= 1.2f && sessionStartAt > 0) {
            val minute = ((now - sessionStartAt) / 60_000L).toInt()
            synchronized(microPerMinute) { microPerMinute[minute] = (microPerMinute[minute] ?: 0) + 1 }
        }
        if (delta > 1.2f && now - lastMovementAt > 20_000) {
            lastMovementAt = now
            movements++
            synchronized(movementTimes) {
                movementTimes.add(now)
                if (movementTimes.size > 2000) movementTimes.removeAt(0)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private var lastSleepNotifText: String? = null
    private fun buildNotification(): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val (title, text) = com.forja.app.core.sync.SoldierMessages.pickForService("sleep", lastSleepNotifText)
        lastSleepNotifText = text
        return NotificationCompat.Builder(this, "sleep")
            .setSmallIcon(com.forja.app.R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setGroup(com.forja.app.core.notify.Groups.NIGHT)
            .setContentIntent(pi)
            .build()
    }

    override fun onDestroy() {
        running = false
        finishing = false
        try { FocusContactShield.deactivate(this, FocusContactShield.OWNER_SLEEP) } catch (_: Exception) { }
        try { wakeLock?.release() } catch (_: Exception) { }
        sensorManager?.unregisterListener(this)
        audioJob?.cancel()
        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (_: Exception) { }
        uploadRetryJob?.cancel()
        // Plasă de siguranță (finishSession n-a apucat): închiderea durează secunde — nu pe firul principal.
        fullRecorder?.let { r -> fullRecorder = null; Thread({ try { r.stop() } catch (_: Exception) { } }, "forja-aac-stop").start() }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val NOTIF_ID = 31
        const val ALARM_NOTIF_ID = 34
        const val ACTION_STOP = "com.forja.app.sleep.STOP"
        const val ACTION_SNOOZE = "com.forja.app.sleep.SNOOZE"
        const val SNOOZE_MS = 10 * 60_000L
        /** Stadiile estimate ale nopții, scrise lângă înregistrare: `sleep_full/<id>/staging.json`. */
        const val STAGING_FILE = "staging.json"

        /** true cât timp o sesiune de somn e vie în ACEST proces. */
        @Volatile
        var running: Boolean = false
            private set

        /** true cât raportul nopții se scrie după STOP — al doilea „M-am trezit” nu mai închide sesiunea peste el. */
        @Volatile
        private var finishing: Boolean = false

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, SleepTrackService::class.java))
        }
        fun stop(context: Context) = send(context, ACTION_STOP)
        fun snooze(context: Context) = send(context, ACTION_SNOOZE)

        /**
         * STOP/SNOOZE sigure: dacă serviciul nu rulează (procesul a murit peste noapte),
         * nu-l mai pornim doar ca să-l oprim — închidem sesiunea direct în baza de date.
         */
        private fun send(context: Context, action: String) {
            val i = Intent(context, SleepTrackService::class.java).setAction(action)
            if (!running) {
                if (action == ACTION_STOP) {
                    SleepAlarmClock.cancel(context)
                    try { FocusContactShield.deactivate(context, FocusContactShield.OWNER_SLEEP) } catch (_: Exception) { }
                    if (!finishing) closeStaleSession(context)
                }
                AlarmRinger.stop()
                try { NotificationManagerCompat.from(context).cancel(ALARM_NOTIF_ID) } catch (_: Exception) { }
                return
            }
            try {
                context.startService(i)
            } catch (_: Exception) {
                // IllegalStateException din fundal: serviciul e deja prim-plan, deci e permis.
                try { ContextCompat.startForegroundService(context, i) } catch (_: Exception) { }
            }
        }

        /**
         * Închide sesiunea rămasă deschisă fără serviciu: scor 0, onest — mișcarea s-a pierdut. Bucățile de audio
         * deja închise (manifestul se scrie după fiecare) sunt bune: urcă și ele, ca la orice noapte.
         */
        fun closeStaleSession(context: Context) {
            SleepAlarmClock.cancel(context)
            try { FocusContactShield.deactivate(context, FocusContactShield.OWNER_SLEEP) } catch (_: Exception) { }
            val app = ForjaApp.from(context)
            app.appScope.launch {
                try {
                    val dao = app.db.sleepDao()
                    dao.activeSessionOnce()?.let { s ->
                        val end = System.currentTimeMillis()
                        val chunks = AacRecorder.manifestFor(context.filesDir, s.id, s.startAt)?.chunks?.filter { it.dur > 0L }.orEmpty()
                        val closed = s.copy(
                            endAt = end,
                            score = 0,
                            summary = "Veghea s-a întrerupt peste noapte — telefonul a oprit FORJA. Scoate-o de la optimizarea bateriei.",
                            recordedUntil = if (chunks.isNotEmpty()) end + 24 * 3600_000L else s.recordedUntil
                        )
                        dao.update(closed)
                        // Și noaptea întreruptă ajunge pe site („întreruptă”), nu doar cea încheiată cu „M-am trezit”.
                        try {
                            val events = dao.eventsForSessionOnce(s.id)
                            SleepCloud.sleep(
                                app.auth.currentUid, closed,
                                snoreCount = events.count { it.type == "snore" },
                                talkCount = events.count { it.type == "talk" },
                                soundCount = events.count { it.type == "sound" },
                                extras = mapOf("state" to "interrupted", "bedtime" to SleepCloud.bedtime(app))
                            )
                            SleepCloud.audio(app, s.id, closed.recordedUntil, force = true)
                            SleepCloud.timeline(app, s.id)
                        } catch (_: Exception) { }
                        // după ce rândul e închis (endAt) — lucrarea caută sesiunea printre cele încheiate
                        val allowCloud = try { app.prefs.sleepCloudAiOn.first() } catch (_: Exception) { true }
                        if (chunks.isNotEmpty() && allowCloud && app.forjaApi.available) {
                            try { SleepUpload.schedule(context, s.id) } catch (_: Exception) { }
                        }
                    }
                } catch (_: Exception) { }
                try {
                    app.presence.manualState = null
                    app.auth.currentUid?.let { app.presence.publishState(it, "idle") }
                } catch (_: Exception) { }
            }
        }

        /** WAV PCM16 mono — header standard de 44 de octeți. */
        fun writeWav(file: File, samples: ShortArray, sampleRate: Int) {
            val dataSize = samples.size * 2
            FileOutputStream(file).use { out ->
                fun le32(v: Int) = byteArrayOf(
                    (v and 0xff).toByte(), (v shr 8 and 0xff).toByte(),
                    (v shr 16 and 0xff).toByte(), (v shr 24 and 0xff).toByte()
                )
                fun le16(v: Int) = byteArrayOf((v and 0xff).toByte(), (v shr 8 and 0xff).toByte())
                out.write("RIFF".toByteArray())
                out.write(le32(36 + dataSize))
                out.write("WAVE".toByteArray())
                out.write("fmt ".toByteArray())
                out.write(le32(16))
                out.write(le16(1))
                out.write(le16(1))
                out.write(le32(sampleRate))
                out.write(le32(sampleRate * 2))
                out.write(le16(2))
                out.write(le16(16))
                out.write("data".toByteArray())
                out.write(le32(dataSize))
                val bytes = ByteArray(dataSize)
                for (i in samples.indices) {
                    bytes[i * 2] = (samples[i].toInt() and 0xff).toByte()
                    bytes[i * 2 + 1] = (samples[i].toInt() shr 8 and 0xff).toByte()
                }
                out.write(bytes)
            }
        }
    }
}
