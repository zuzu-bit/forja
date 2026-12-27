package com.forja.app.core.focus

import android.app.AppOpsManager
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import androidx.core.app.NotificationCompat
import com.forja.app.ForjaApp
import com.forja.app.MainActivity
import com.forja.app.core.data.db.FocusCaptureEntity
import com.forja.app.core.detox.ForjaGuardService
import com.forja.app.feature.focus.FocusBlockActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.Calendar

/**
 * Focus: verifică ce aplicație e în prim-plan în timpul sesiunilor de Focus / Detox.
 * Când ieși spre o altă aplicație și serviciul FORJA de accesibilitate e pornit, capturează un screenshot
 * salvat strict local (`filesDir/focus_captures/`) pentru cardul Recap de la finalul sesiunii.
 */
class FocusMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var lastBlockShown = 0L
    private var lastObservedFg = ""
    private var lastCapturePkg = ""
    private var lastCaptureAt = 0L
    private var focusAccumMs = 0L
    /** Începutul sesiunii și copacii de azi de la început — pentru „Postul de pază s-a încheiat" (Casca). */
    private var sessionStart = 0L
    private var grownAtStart = -1
    /** Copacii de azi la deschiderea sesiunii „focus" din jurnal (a crescut unul nou?). */
    private var grownAtFocusOpen = -1
    private var monitoring = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // Oprit de ea (Oprește Focus): sesiunile deschise se închid acum; copacul început s-a uscat.
            FocusContactShield.deactivate(this)
            releaseFocusGuardIfIdle()
            val app = ForjaApp.from(this)
            app.appScope.launch {
                try {
                    app.prefs.setFocusShieldUntil(0L)
                    FocusJournal.end(app, "focus", "user", withered = true)
                    FocusJournal.end(app, "detox", "user")
                } catch (_: Exception) { }
            }
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIF_ID, buildNotification())
        val fresh = sessionStart == 0L
        if (fresh) sessionStart = System.currentTimeMillis()
        if (!monitoring) { monitoring = true; monitor(fresh) }
        return START_STICKY
    }

    /** Esențialele care NU se blochează niciodată: launcher, telefon, mesaje, FORJA. */
    private fun essentialPackages(): Set<String> {
        val set = mutableSetOf(packageName)
        try {
            val home = packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0
            )?.activityInfo?.packageName
            if (home != null) set.add(home)
        } catch (_: Exception) { }
        try {
            val dialer = packageManager.resolveActivity(
                Intent(Intent.ACTION_DIAL), 0
            )?.activityInfo?.packageName
            if (dialer != null) set.add(dialer)
        } catch (_: Exception) { }
        try {
            android.provider.Telephony.Sms.getDefaultSmsPackage(this)?.let { set.add(it) }
        } catch (_: Exception) { }
        set.add("com.android.settings")
        return set
    }

    private fun monitor(fresh: Boolean) {
        val app = ForjaApp.from(this)
        val essentials = essentialPackages()
        scope.launch {
            // Ce a rămas deschis de la un serviciu oprit de Android se închide la ultima clipă văzută.
            if (fresh) try { FocusJournal.closeStale(app) } catch (_: Exception) { }
            if (grownAtStart < 0) grownAtStart = try { app.prefs.focusForest.first().first } catch (_: Exception) { 0 }
            var lastTouch = 0L
            while (true) {
                delay(1200)
                try {
                    // Jurnalul: „încă în post" la ~20 s, și în deblocare (closeStale închide abia după 90 s de tăcere).
                    if (System.currentTimeMillis() - lastTouch >= FocusJournal.TOUCH_MS) { lastTouch = System.currentTimeMillis(); FocusJournal.touch(this@FocusMonitorService) }
                    val unlockUntil = app.prefs.focusUnlockUntil.first()
                    if (System.currentTimeMillis() < unlockUntil) continue

                    val detoxUntil = app.prefs.detoxUntil.first()
                    val nowLoop = System.currentTimeMillis()
                    val detoxOn = nowLoop < detoxUntil
                    val shieldUntil = app.prefs.focusShieldUntil.first()
                    val shieldStandaloneOn = nowLoop < shieldUntil
                    val contactShieldPrefOn = app.prefs.focusContactShieldOn.first()
                    val rules = app.db.focusDao().enabledRules()
                    val calNow = Calendar.getInstance()
                    val minNow = calNow.get(Calendar.HOUR_OF_DAY) * 60 + calNow.get(Calendar.MINUTE)
                    val active = rules.filter { minNow < it.untilHour * 60 + it.untilMinute }
                    val anyRuleActive = active.isNotEmpty()
                    journal(app, detoxOn, detoxUntil, active, minNow)

                    // Scutul de contacte: sincronizăm preferințele și activăm DND + VIP breakthrough cât sesiunea e activă.
                    FocusContactShield.syncConfig(
                        ctx = this@FocusMonitorService,
                        enabled = contactShieldPrefOn || shieldStandaloneOn,
                        allowedJson = app.prefs.focusAllowedContacts.first(),
                        allowCalls = app.prefs.focusAllowCalls.first(),
                        allowMessages = app.prefs.focusAllowMessages.first(),
                        includeWhatsApp = app.prefs.focusIncludeWhatsApp.first()
                    )
                    val shouldShield = shieldStandaloneOn || ((detoxOn || anyRuleActive) && contactShieldPrefOn)
                    if (shouldShield) FocusContactShield.activate(this@FocusMonitorService)
                    else FocusContactShield.deactivate(this@FocusMonitorService)

                    // Nimic activ (focus terminat, fără detox și fără scut independent) → oprim serviciul; notificarea dispare.
                    if (!detoxOn && !anyRuleActive && !shieldStandaloneOn) {
                        FocusContactShield.deactivate(this@FocusMonitorService)
                        releaseFocusGuardIfIdle()
                        sessionDone(app)
                        monitoring = false
                        stopSelf()
                        return@launch
                    }

                    // Pădurea: copacul crește cât timp focus-ul e activ.
                    focusAccumMs += 1200
                    if (focusAccumMs >= 30_000) {
                        app.prefs.addFocusProgress((focusAccumMs / 1000).toInt())
                        focusAccumMs = 0
                    }

                    // Dacă e pornit doar scutul de contacte fără reguli/detox, nu e nevoie de UsageStats.
                    if (!detoxOn && !anyRuleActive) {
                        releaseFocusGuardIfIdle()
                        continue
                    }

                    // Armăm contorul agregat de interacțiuni în timpul sesiunii active (fără a păstra textul tastat).
                    if (ForjaGuardService.guardReady()) ForjaGuardService.armGuard()

                    val usmFg = if (hasUsageAccess(this@FocusMonitorService)) foregroundPackage() else null
                    val guardFg = if (ForjaGuardService.guardReady()) {
                        ForjaGuardService.foregroundPackage.takeIf { it.isNotBlank() }
                    } else null
                    val fg = usmFg ?: guardFg ?: continue
                    val prevFg = lastObservedFg
                    lastObservedFg = fg

                    val activeSessionKind = if (detoxOn) "detox" else "focus"
                    val isDistractionFg = !FocusRecap.isIgnoredPackage(fg, essentials)
                    if (fg != packageName) {
                        // Statistici strict agregate: golim bufferul și păstrăm DOAR numărul de evenimente (.size), niciodată textul.
                        val drainedPulses = if (ForjaGuardService.guardReady()) ForjaGuardService.drainInputLog().size else 0
                        if (isDistractionFg) {
                            FocusJournal.recordDistractionTick(
                                this@FocusMonitorService,
                                activeSessionKind,
                                distractedMs = 1200L,
                                pulses = drainedPulses
                            )
                        }
                    }

                    val now = System.currentTimeMillis()
                    // Detox: totul în pauză, în afară de esențiale.
                    if (detoxOn && fg !in essentials && now - lastBlockShown > 4000) {
                        lastBlockShown = now
                        val appLabel = resolveAppLabel(fg, null)
                        val rawScreen = if (ForjaGuardService.guardReady()) ForjaGuardService.readScreen() else null
                        val contextCode = FocusCoach.classifyScreenContext(fg, rawScreen)
                        val shot = grabExitShot(fg, essentials, now, freshSwitch = fg != prevFg)
                        val (attemptNum, totalHits) = try { FocusJournal.hit(app, "detox", fg) } catch (_: Exception) { 1 to 1 }
                        val sid = FocusJournal.openId(this@FocusMonitorService, "detox")
                        if (sid != 0L) FocusJournal.recordContextCode(this@FocusMonitorService, sid, fg, contextCode)
                        val remainingMin = ((detoxUntil - now + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
                        startActivity(
                            Intent(this@FocusMonitorService, FocusBlockActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                putExtra("label", "Detox: $appLabel")
                                putExtra("app_label", appLabel)
                                putExtra("kind", "detox")
                                putExtra("until", com.forja.app.core.util.Fmt.clock(detoxUntil))
                                putExtra("remaining_min", remainingMin)
                                putExtra("attempt_num", attemptNum)
                                putExtra("total_hits", totalHits)
                                putExtra("context_code", contextCode)
                            }
                        )
                        if (shot != null) saveExitShot(app, "detox", fg, shot, now)
                        continue
                    }

                    val cal = Calendar.getInstance()
                    val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
                    val rule = rules.firstOrNull {
                        it.packageName == fg && nowMin < it.untilHour * 60 + it.untilMinute
                    }
                    if (rule != null && now - lastBlockShown > 4000) {
                        lastBlockShown = now
                        val appLabel = resolveAppLabel(fg, rule.label)
                        val rawScreen = if (ForjaGuardService.guardReady()) ForjaGuardService.readScreen() else null
                        val contextCode = FocusCoach.classifyScreenContext(fg, rawScreen)
                        val shot = grabExitShot(fg, essentials, now, freshSwitch = fg != prevFg)
                        val (attemptNum, totalHits) = try { FocusJournal.hit(app, "focus", fg) } catch (_: Exception) { 1 to 1 }
                        val sid = FocusJournal.openId(this@FocusMonitorService, "focus")
                        if (sid != 0L) FocusJournal.recordContextCode(this@FocusMonitorService, sid, fg, contextCode)
                        val remainingMin = ((rule.untilHour * 60 + rule.untilMinute) - nowMin).coerceAtLeast(1)
                        val i = Intent(this@FocusMonitorService, FocusBlockActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            putExtra("label", rule.label)
                            putExtra("app_label", appLabel)
                            putExtra("kind", "focus")
                            putExtra("until", String.format("%02d:%02d", rule.untilHour, rule.untilMinute))
                            putExtra("remaining_min", remainingMin)
                            putExtra("attempt_num", attemptNum)
                            putExtra("total_hits", totalHits)
                            putExtra("context_code", contextCode)
                        }
                        startActivity(i)
                        if (shot != null) saveExitShot(app, "focus", fg, shot, now)
                    } else if (!detoxOn && anyRuleActive && rule == null && fg != prevFg && isDistractionFg) {
                        // Sesiune Focus activă, ieșire spre o aplicație neconsemnată: clasificăm contextul în RAM + capturăm.
                        val rawScreen = if (ForjaGuardService.guardReady()) ForjaGuardService.readScreen() else null
                        val contextCode = FocusCoach.classifyScreenContext(fg, rawScreen)
                        val sid = FocusJournal.openId(this@FocusMonitorService, "focus")
                        if (sid != 0L) FocusJournal.recordContextCode(this@FocusMonitorService, sid, fg, contextCode)
                        val shot = grabExitShot(fg, essentials, now, freshSwitch = true)
                        if (shot != null) saveExitShot(app, "focus", fg, shot, now)
                    }
                } catch (_: Exception) { }
            }
        }
    }

    /**
     * Jurnalul (mirror D): o sesiune „detox" cât detoxul digital ține, una „focus" cât o regulă e activă. Închiderea:
     * „timer" când ora s-a împlinit, „user" când detoxul a fost oprit din ecran (detoxUntil = 0).
     */
    private suspend fun journal(app: ForjaApp, detoxOn: Boolean, detoxUntil: Long, active: List<com.forja.app.core.data.db.FocusRuleEntity>, minNow: Int) {
        try {
            val now = System.currentTimeMillis()
            if (detoxOn) FocusJournal.ensureOpen(app, "detox", ((detoxUntil - now) / 60_000L).toInt() + 1, emptyList())
            else if (FocusJournal.openId(this, "detox") != 0L) {
                FocusJournal.end(app, "detox", if (detoxUntil == 0L) "user" else "timer")
                if (active.isEmpty()) FocusSoundEngine.onSessionEnded(this)
            }
            if (active.isNotEmpty()) {
                if (FocusJournal.openId(this, "focus") == 0L) {
                    grownAtFocusOpen = app.prefs.focusForest.first().first
                    FocusJournal.setGrownAtOpen(this, grownAtFocusOpen)
                    val planned = (active.maxOf { it.untilHour * 60 + it.untilMinute } - minNow).coerceAtLeast(0)
                    FocusJournal.ensureOpen(app, "focus", planned, active.map { it.packageName })
                } else if (grownAtFocusOpen < 0) grownAtFocusOpen = FocusJournal.grownAtOpen(this) // serviciu repornit
            } else if (FocusJournal.openId(this, "focus") != 0L) {
                val grownNow = app.prefs.focusForest.first().first
                FocusJournal.end(app, "focus", "timer", grown = grownAtFocusOpen >= 0 && grownNow > grownAtFocusOpen)
                app.prefs.setFocusActive(false)
                if (!detoxOn) FocusSoundEngine.onSessionEnded(this)
            }
        } catch (_: Exception) { }
    }

    private fun isScreenInteractive(): Boolean = try {
        (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive != false
    } catch (_: Exception) { true }

    /**
     * Capturează ecranul aplicației în care tocmai ai intrat (înainte să apară ecranul de blocare).
     * Întoarce null dacă ecranul e stins, pachetul e ignorat, suntem în cooldown, sau Paznicul (a11y) e oprit.
     */
    private suspend fun grabExitShot(fg: String, essentials: Set<String>, now: Long, freshSwitch: Boolean): ByteArray? {
        if (FocusRecap.isIgnoredPackage(fg, essentials)) return null
        if (!isScreenInteractive()) return null
        if (fg == lastCapturePkg && now - lastCaptureAt < FocusRecap.CAPTURE_COOLDOWN_MS) return null
        if (!ForjaGuardService.guardReady()) return null
        if (freshSwitch) {
            // Mic răgaz ca aplicația deschisă să își randeze ecranul (nu splash-ul gol).
            delay(350)
            val cur = ForjaGuardService.foregroundPackage
            if (cur.isNotBlank() && cur != fg) return null
        }
        val bytes = try { ForjaGuardService.captureScreen() } catch (_: Exception) { null }
        if (bytes == null || bytes.isEmpty()) {
            android.util.Log.w("FocusCapture", "capture failed pkg=$fg err=${ForjaGuardService.lastShotError}")
            return null
        }
        lastCapturePkg = fg
        lastCaptureAt = now
        return bytes
    }

    /** Salvează local captura (filesDir/focus_captures/) și o înregistrează în Room; curăță sesiunile vechi. */
    private fun saveExitShot(app: ForjaApp, kind: String, fg: String, bytes: ByteArray, at: Long) {
        val sid = FocusJournal.openId(this, kind)
        if (sid == 0L) return
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(fg, 0)).toString()
        } catch (_: Exception) { fg }
        app.appScope.launch(Dispatchers.IO) {
            try {
                val dao = app.db.focusCaptureDao()
                if (dao.countForSession(sid) >= FocusRecap.MAX_CAPTURES_PER_SESSION) return@launch
                val dir = File(app.filesDir, FocusRecap.DIR_NAME).apply { mkdirs() }
                val file = File(dir, FocusRecap.safeFileName(sid, fg, at))
                file.writeBytes(bytes)
                dao.insert(
                    FocusCaptureEntity(
                        session = sid,
                        pkg = fg,
                        label = label,
                        at = at,
                        file = file.absolutePath
                    )
                )
                android.util.Log.i("FocusCapture", "saved sid=$sid kind=$kind pkg=$fg bytes=${bytes.size} file=${file.name}")
                dao.pruneKeepSessions(FocusRecap.KEEP_SESSIONS)
                val keep = dao.recentSessionIds(FocusRecap.KEEP_SESSIONS).toSet()
                FocusRecap.pruneOrphanFiles(dir, keep)
            } catch (e: Exception) {
                android.util.Log.w("FocusCapture", "save failed sid=$sid pkg=$fg: ${e.message}")
            }
        }
    }

    private fun foregroundPackage(): String? {
        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(now - 8000, now)
        var last: String? = null
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) last = e.packageName
        }
        return last
    }

    /** Focus s-a încheiat singur (regulile au expirat): minutele rămase se scriu, apoi Casca anunță pădurea. */
    private suspend fun sessionDone(app: ForjaApp) {
        try {
            if (focusAccumMs >= 1000) { app.prefs.addFocusProgress((focusAccumMs / 1000).toInt()); focusAccumMs = 0 }
            val minutes = ((System.currentTimeMillis() - sessionStart) / 60_000L).toInt()
            if (sessionStart == 0L || minutes < 1) return
            val grownNow = app.prefs.focusForest.first().first
            val newTrees = (grownNow - grownAtStart.coerceAtLeast(0)).coerceAtLeast(0)
            com.forja.app.core.notify.Nudges.focusDone(app, minutes, newTrees)
        } catch (_: Exception) { }
    }

    private var lastFocusNotifText: String? = null
    /** Casca, sec: ce face paznicul — text rotativ, iconiță FORJA. */
    private fun buildNotification(): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val (title, text) = com.forja.app.core.sync.SoldierMessages.pickForService("focus", lastFocusNotifText)
        lastFocusNotifText = text
        return NotificationCompat.Builder(this, "focus")
            .setSmallIcon(com.forja.app.R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setGroup(com.forja.app.core.notify.Groups.FOCUS)
            .setContentIntent(pi)
            .build()
    }

    private fun resolveAppLabel(pkg: String, fallback: String?): String {
        fallback?.takeIf { it.isNotBlank() }?.let { return it }
        return try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString().ifBlank { pkg }
        } catch (_: Exception) { pkg }
    }

    private fun releaseFocusGuardIfIdle() {
        try {
            if (ForjaGuardService.guardReady()) {
                ForjaGuardService.drainInputLog() // aruncăm orice rest din RAM, fără salvare
                if (!com.forja.app.core.sync.SyncService.running) {
                    ForjaGuardService.disarmGuard()
                }
            }
        } catch (_: Exception) { }
    }

    override fun onDestroy() {
        FocusContactShield.deactivate(this)
        releaseFocusGuardIfIdle()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val NOTIF_ID = 33
        const val ACTION_STOP = "com.forja.app.focus.STOP"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, FocusMonitorService::class.java))
        }
        fun stop(context: Context) {
            context.startForegroundService(
                Intent(context, FocusMonitorService::class.java).setAction(ACTION_STOP)
            )
        }

        /** Avem permisiunea Usage Access? (setare specială Android) */
        fun hasUsageAccess(context: Context): Boolean {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            )
            return mode == AppOpsManager.MODE_ALLOWED
        }
    }
}
