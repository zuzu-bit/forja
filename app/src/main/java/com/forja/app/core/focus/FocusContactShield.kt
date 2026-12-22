package com.forja.app.core.focus

import android.app.Notification
import android.app.NotificationManager
import android.app.Person
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.forja.app.core.sync.ForjaNotifListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import java.util.concurrent.ConcurrentHashMap

/** Stare live a scutului de contacte / Nu deranja (Focus, Antrenament, Alergare). */
data class ShieldStats(
    val active: Boolean = false,
    val silencedCount: Int = 0,
    val allowedCount: Int = 0,
    val lastAllowedNames: List<String> = emptyList(),
    val owners: Set<String> = emptySet()
)

/**
 * Scutul de contacte în Focus / Detox:
 *  1) Când e activ, pune telefonul în „Nu deranja — doar alarme” (INTERRUPTION_FILTER_ALARMS),
 *     astfel încât TOATE apelurile, SMS-urile, mesajele WhatsApp și notificările străine sunt 100% tăcute.
 *  2) Ascultă notificările prin [ForjaNotifListener]; când sună sau scrie un contact permis (X sau Y)
 *     pe apel telefonic, SMS sau WhatsApp, redă sunetul tare + vibrație pe canalul de alarmă (`USAGE_ALARM`),
 *     care trece curat prin „Nu deranja” pe Android 8–15.
 *  3) La încheierea sesiunii (sau la repornire), oprește orice sunet și restabilește exact starea inițială DND.
 */
object FocusContactShield {

    private const val TAG = "FocusContactShield"
    private const val PREF_FILE = "forja_focus_shield"
    private const val K_ACTIVE = "shield_active"
    private const val K_OWNERS = "shield_owners"
    private const val K_PREV_FILTER = "prev_filter"
    private const val K_PREV_POLICY_SAVED = "prev_policy_saved"
    private const val K_PREV_POLICY_CATS = "prev_policy_cats"
    private const val K_PREV_POLICY_CALLS = "prev_policy_calls"
    private const val K_PREV_POLICY_MSGS = "prev_policy_msgs"
    private const val K_PREV_POLICY_SUPP = "prev_policy_supp"
    private const val K_ENABLED = "enabled"

    const val OWNER_FOCUS = "focus"
    const val OWNER_WORKOUT = "workout"
    const val OWNER_RUNNING = "running"
    const val OWNER_SLEEP = "sleep"

    internal fun parseOwners(raw: String?, legacyActive: Boolean): Set<String> {
        val parsed = (raw ?: "").split("|").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        return if (parsed.isEmpty() && legacyActive) setOf(OWNER_FOCUS) else parsed
    }

    internal fun encodeOwners(owners: Set<String>): String =
        owners.map { it.trim() }.filter { it.isNotEmpty() }.sorted().joinToString("|")
    private const val K_ALLOWED_JSON = "allowed_json"
    private const val K_CALLS = "allow_calls"
    private const val K_MESSAGES = "allow_messages"
    private const val K_WHATSAPP = "include_whatsapp"
    private const val K_SILENCED = "silenced_count"
    private const val K_ALLOWED = "allowed_count"
    private const val K_LAST_NAMES = "last_names"

    private const val MSG_DEBOUNCE_MS = 2500L
    private const val CALL_MAX_RING_MS = 35_000L

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val lastMsgAlertAt = ConcurrentHashMap<String, Long>()
    private val silencedKeysSeen = ConcurrentHashMap<String, Long>()

    @Volatile private var activeRingtone: Ringtone? = null
    @Volatile private var activeCallKey: String? = null
    @Volatile private var activeCallWatcher: Runnable? = null
    @Volatile private var activeStopTimer: Runnable? = null
    @Volatile private var savedAlarmVol: Int = -1

    private val _stats = MutableStateFlow(ShieldStats())
    val stats: StateFlow<ShieldStats> = _stats.asStateFlow()

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)

    fun hasDndAccess(ctx: Context): Boolean = try {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.isNotificationPolicyAccessGranted == true
    } catch (_: Exception) { false }

    fun hasNotifListenerAccess(ctx: Context): Boolean = ForjaNotifListener.isRegistered(ctx)

    fun openDndSettings(ctx: Context) {
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) { }
    }

    fun openNotifListenerSettings(ctx: Context) {
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) { }
    }

    /** Sincronizează setările din DataStore în SharedPreferences (citire < 1 ms în NotificationListenerService). */
    fun syncConfig(
        ctx: Context,
        enabled: Boolean,
        allowedJson: String,
        allowCalls: Boolean,
        allowMessages: Boolean,
        includeWhatsApp: Boolean
    ) {
        sp(ctx).edit()
            .putBoolean(K_ENABLED, enabled)
            .putString(K_ALLOWED_JSON, allowedJson)
            .putBoolean(K_CALLS, allowCalls)
            .putBoolean(K_MESSAGES, allowMessages)
            .putBoolean(K_WHATSAPP, includeWhatsApp)
            .apply()
        refreshStats(ctx)
    }

    fun isActive(ctx: Context): Boolean = sp(ctx).getBoolean(K_ACTIVE, false)

    fun activeOwners(ctx: Context): Set<String> {
        val p = sp(ctx)
        return parseOwners(p.getString(K_OWNERS, ""), p.getBoolean(K_ACTIVE, false))
    }

    fun isOwnerActive(ctx: Context, owner: String): Boolean = owner in activeOwners(ctx)

    /** Sincronizează lista de contacte VIP din DataStore înainte de pornirea DND din Antrenament sau Alergare. */
    suspend fun syncFromPrefs(ctx: Context, prefs: com.forja.app.core.data.Prefs) {
        try {
            val allowedJson = prefs.focusAllowedContacts.firstOrNull() ?: "[]"
            val allowCalls = prefs.focusAllowCalls.firstOrNull() ?: true
            val allowMessages = prefs.focusAllowMessages.firstOrNull() ?: true
            val includeWhatsApp = prefs.focusIncludeWhatsApp.firstOrNull() ?: true
            sp(ctx).edit()
                .putString(K_ALLOWED_JSON, allowedJson)
                .putBoolean(K_CALLS, allowCalls)
                .putBoolean(K_MESSAGES, allowMessages)
                .putBoolean(K_WHATSAPP, includeWhatsApp)
                .apply()
            refreshStats(ctx)
        } catch (_: Exception) { }
    }

    fun refreshStats(ctx: Context) {
        val p = sp(ctx)
        val active = p.getBoolean(K_ACTIVE, false)
        val owners = if (active) parseOwners(p.getString(K_OWNERS, ""), true) else emptySet()
        val names = (p.getString(K_LAST_NAMES, "") ?: "")
            .split("|").map { it.trim() }.filter { it.isNotEmpty() }
        _stats.value = ShieldStats(
            active = active,
            silencedCount = p.getInt(K_SILENCED, 0),
            allowedCount = p.getInt(K_ALLOWED, 0),
            lastAllowedNames = names,
            owners = owners
        )
    }

    private fun applyFilterForOwners(nm: NotificationManager, owners: Set<String>) {
        val needsMedia = OWNER_WORKOUT in owners || OWNER_RUNNING in owners || OWNER_SLEEP in owners
        if (needsMedia && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val mediaPolicy = NotificationManager.Policy(
                    NotificationManager.Policy.PRIORITY_CATEGORY_MEDIA or NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS,
                    0,
                    0,
                    0
                )
                nm.notificationPolicy = mediaPolicy
                if (nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_PRIORITY) {
                    nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                }
                return
            } catch (e: Exception) {
                Log.w(TAG, "media policy fallback to ALARMS: ${e.message}")
            }
        }
        if (nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALARMS) {
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
        }
    }

    private fun restoreSavedPolicyIfAny(nm: NotificationManager, p: android.content.SharedPreferences) {
        if (!p.getBoolean(K_PREV_POLICY_SAVED, false)) return
        try {
            val prevPol = NotificationManager.Policy(
                p.getInt(K_PREV_POLICY_CATS, NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS),
                p.getInt(K_PREV_POLICY_CALLS, 0),
                p.getInt(K_PREV_POLICY_MSGS, 0),
                p.getInt(K_PREV_POLICY_SUPP, 0)
            )
            nm.notificationPolicy = prevPol
        } catch (e: Exception) {
            Log.w(TAG, "restore notificationPolicy failed: ${e.message}")
        }
    }

    /**
     * Activează „Nu deranja” pentru modulul [owner] (`focus`, `workout`, `running`):
     * - la prima activare salvează filtrul și politica DND anterioară;
     * - pentru `workout` și `running` păstrează sunetul media (Spotify / demonstrații) activ, blocând apelurile și notificările
     *   (cu excepția contactelor VIP permise, care trec prin canalul de alarmă).
     */
    fun activate(ctx: Context, owner: String = OWNER_FOCUS): Boolean {
        val appCtx = ctx.applicationContext
        if (!hasDndAccess(appCtx)) {
            Log.w(TAG, "DND access missing; cannot silence system for $owner")
            return false
        }
        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        val p = sp(appCtx)
        val wasActive = p.getBoolean(K_ACTIVE, false)
        val curOwners = if (wasActive) parseOwners(p.getString(K_OWNERS, ""), true) else emptySet()
        val nextOwners = curOwners + owner
        try {
            val ed = p.edit()
            if (!wasActive || curOwners.isEmpty()) {
                val prev = nm.currentInterruptionFilter
                val pol = try { nm.notificationPolicy } catch (_: Exception) { null }
                ed.putInt(K_PREV_FILTER, prev)
                    .putInt(K_SILENCED, 0)
                    .putInt(K_ALLOWED, 0)
                    .putString(K_LAST_NAMES, "")
                if (pol != null) {
                    ed.putBoolean(K_PREV_POLICY_SAVED, true)
                        .putInt(K_PREV_POLICY_CATS, pol.priorityCategories)
                        .putInt(K_PREV_POLICY_CALLS, pol.priorityCallSenders)
                        .putInt(K_PREV_POLICY_MSGS, pol.priorityMessageSenders)
                        .putInt(K_PREV_POLICY_SUPP, pol.suppressedVisualEffects)
                } else {
                    ed.putBoolean(K_PREV_POLICY_SAVED, false)
                }
                silencedKeysSeen.clear()
                lastMsgAlertAt.clear()
            }
            ed.putBoolean(K_ACTIVE, true)
                .putString(K_OWNERS, encodeOwners(nextOwners))
                .apply()
            applyFilterForOwners(nm, nextOwners)
            refreshStats(appCtx)
            if (owner !in curOwners) Log.i(TAG, "Shield activated for owner=$owner (owners=$nextOwners)")
            return true
        } catch (e: Exception) {
            Log.w(TAG, "activate failed: ${e.message}")
            return false
        }
    }

    /**
     * Eliberează „Nu deranja” pentru modulul [owner]; dacă niciun alt modul nu mai e activ,
     * restabilește exact politica și starea DND inițială a telefonului.
     */
    fun deactivate(ctx: Context, owner: String = OWNER_FOCUS) {
        val appCtx = ctx.applicationContext
        val p = sp(appCtx)
        if (!p.getBoolean(K_ACTIVE, false)) {
            stopVipRing(appCtx)
            refreshStats(appCtx)
            return
        }
        val curOwners = parseOwners(p.getString(K_OWNERS, ""), true)
        if (owner !in curOwners) {
            refreshStats(appCtx)
            return
        }
        val remaining = curOwners - owner
        if (remaining.isNotEmpty()) {
            p.edit().putString(K_OWNERS, encodeOwners(remaining)).apply()
            try {
                val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                if (nm != null && nm.isNotificationPolicyAccessGranted) {
                    applyFilterForOwners(nm, remaining)
                }
            } catch (_: Exception) { }
            Log.i(TAG, "Shield owner=$owner released; still active for $remaining")
            refreshStats(appCtx)
            return
        }
        stopVipRing(appCtx)
        val prev = p.getInt(K_PREV_FILTER, NotificationManager.INTERRUPTION_FILTER_ALL)
        try {
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (nm != null && nm.isNotificationPolicyAccessGranted) {
                restoreSavedPolicyIfAny(nm, p)
                val target = if (prev == NotificationManager.INTERRUPTION_FILTER_UNKNOWN) {
                    NotificationManager.INTERRUPTION_FILTER_ALL
                } else prev
                nm.setInterruptionFilter(target)
                Log.i(TAG, "Shield deactivated (last owner=$owner), restored DND filter=$target")
            }
        } catch (e: Exception) {
            Log.w(TAG, "deactivate restore failed: ${e.message}")
        }
        p.edit()
            .putBoolean(K_ACTIVE, false)
            .putString(K_OWNERS, "")
            .putBoolean(K_PREV_POLICY_SAVED, false)
            .apply()
        refreshStats(appCtx)
    }

    /** Apelat sincron din [ForjaNotifListener.onNotificationPosted]. */
    fun onNotificationPosted(ctx: Context, sbn: StatusBarNotification) {
        val appCtx = ctx.applicationContext
        if (sbn.packageName == appCtx.packageName) return
        val p = sp(appCtx)
        if (!p.getBoolean(K_ACTIVE, false)) return

        val notif = sbn.notification ?: return
        val extras = notif.extras
        val isCallStyle = Build.VERSION.SDK_INT >= 31 &&
            extras?.getString(Notification.EXTRA_TEMPLATE)?.contains("CallStyle") == true
        val kind = FocusContactFilter.classify(sbn.packageName, notif.category, isCallStyle)
        if (kind == IncomingKind.OTHER) return

        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val isGroup = extras?.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false) == true

        if (FocusContactFilter.shouldIgnore(kind, title, text, notif.flags, isGroup)) return

        val allowCalls = p.getBoolean(K_CALLS, true)
        val allowMessages = p.getBoolean(K_MESSAGES, true)
        val includeWhatsApp = p.getBoolean(K_WHATSAPP, true)

        if (!FocusContactFilter.isChannelAllowed(kind, allowCalls, allowMessages, includeWhatsApp)) {
            recordSilenced(appCtx, sbn.key)
            return
        }

        val allowed = FocusContactFilter.decodeAllowed(p.getString(K_ALLOWED_JSON, "[]"))
        val (personNames, personUris) = extractPeople(notif)
        val matched = FocusContactFilter.matchAllowed(title, text, personNames, personUris, allowed)

        if (matched == null) {
            recordSilenced(appCtx, sbn.key)
            Log.d(TAG, "Silenced $kind pkg=${sbn.packageName} title=${title?.take(24)}")
            return
        }

        // Contact VIP permis! Trecem prin „Nu deranja” cu sunet tare pe canalul de alarmă.
        val isCall = kind == IncomingKind.CALL || kind == IncomingKind.WHATSAPP_CALL
        if (isCall) {
            Log.i(TAG, "VIP CALL breakthrough: ${matched.name} (${sbn.packageName})")
            recordAllowed(appCtx, matched.name)
            startVipRing(appCtx, sbn.key)
        } else {
            val now = System.currentTimeMillis()
            val dedupKey = "${sbn.packageName}|${FocusContactFilter.normalizeName(matched.name)}"
            val prev = lastMsgAlertAt[dedupKey] ?: 0L
            if (now - prev < MSG_DEBOUNCE_MS) return
            lastMsgAlertAt[dedupKey] = now
            Log.i(TAG, "VIP MESSAGE breakthrough: ${matched.name} (${sbn.packageName})")
            recordAllowed(appCtx, matched.name)
            playVipMessageChime(appCtx)
        }
    }

    /** Apelat din [ForjaNotifListener.onNotificationRemoved]: oprește imediat soneria dacă apelul s-a închis/preluat. */
    fun onNotificationRemoved(ctx: Context, sbn: StatusBarNotification) {
        if (activeCallKey != null && sbn.key == activeCallKey) {
            Log.i(TAG, "VIP call notification removed -> stopVipRing")
            stopVipRing(ctx.applicationContext)
        }
    }

    /** Redă un scurt sunet de probă prin același canal `USAGE_ALARM`, ca utilizatorul să verifice volumul VIP. */
    fun testVipSound(ctx: Context) {
        playVipMessageChime(ctx.applicationContext)
    }

    private fun extractPeople(notif: Notification): Pair<List<String>, List<String>> {
        val names = ArrayList<String>()
        val uris = ArrayList<String>()
        val extras = notif.extras ?: return names to uris
        try {
            // 1. MessagingStyle (WhatsApp, Google Messages, Samsung Messages)
            val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notif)
            if (style != null) {
                style.conversationTitle?.toString()?.takeIf { it.isNotBlank() }?.let { names.add(it) }
                style.messages.lastOrNull()?.person?.let { person ->
                    person.name?.toString()?.takeIf { it.isNotBlank() }?.let { names.add(it) }
                    person.uri?.takeIf { it.isNotBlank() }?.let { uris.add(it) }
                }
            }
        } catch (_: Exception) { }
        try {
            // 2. EXTRA_PEOPLE_LIST (API 28+)
            if (Build.VERSION.SDK_INT >= 28) {
                @Suppress("DEPRECATION")
                val people = if (Build.VERSION.SDK_INT >= 33) {
                    extras.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST, Person::class.java)
                } else {
                    extras.getParcelableArrayList<Person>(Notification.EXTRA_PEOPLE_LIST)
                }
                people?.forEach { p ->
                    p.name?.toString()?.takeIf { it.isNotBlank() }?.let { names.add(it) }
                    p.uri?.takeIf { it.isNotBlank() }?.let { uris.add(it) }
                }
            }
        } catch (_: Exception) { }
        try {
            // 3. CallStyle caller person (API 31+)
            if (Build.VERSION.SDK_INT >= 31) {
                @Suppress("DEPRECATION")
                val caller = if (Build.VERSION.SDK_INT >= 33) {
                    extras.getParcelable(Notification.EXTRA_CALL_PERSON, Person::class.java)
                } else {
                    extras.getParcelable<Person>(Notification.EXTRA_CALL_PERSON)
                }
                caller?.name?.toString()?.takeIf { it.isNotBlank() }?.let { names.add(it) }
                caller?.uri?.takeIf { it.isNotBlank() }?.let { uris.add(it) }
            }
        } catch (_: Exception) { }
        return names to uris
    }

    private fun ensureAudibleAlarmVolume(ctx: Context) {
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val cur = am.getStreamVolume(AudioManager.STREAM_ALARM)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            if (max > 0 && cur < (max * 0.45f).toInt().coerceAtLeast(1)) {
                if (savedAlarmVol < 0) savedAlarmVol = cur
                am.setStreamVolume(AudioManager.STREAM_ALARM, (max * 0.72f).toInt().coerceAtLeast(1), 0)
            }
        } catch (_: Exception) { }
    }

    private fun restoreAlarmVolumeIfNeeded(ctx: Context) {
        val prev = savedAlarmVol
        if (prev < 0) return
        savedAlarmVol = -1
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            am.setStreamVolume(AudioManager.STREAM_ALARM, prev, 0)
        } catch (_: Exception) { }
    }

    private fun startVipRing(ctx: Context, notifKey: String) {
        mainHandler.post {
            stopVipRingInternal(ctx)
            activeCallKey = notifKey
            ensureAudibleAlarmVolume(ctx)
            try {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                val ring = RingtoneManager.getRingtone(ctx, uri)
                if (ring != null) {
                    ring.audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    if (Build.VERSION.SDK_INT >= 28) ring.isLooping = true
                    ring.play()
                    activeRingtone = ring
                }
            } catch (e: Exception) {
                Log.w(TAG, "VIP ringtone play failed: ${e.message}")
            }
            vibrate(ctx, longArrayOf(0, 650, 450), repeat = 0)

            // Oprește soneria imediat ce apelul este preluat (OFFHOOK / MODE_IN_CALL) sau închis.
            val watch = object : Runnable {
                override fun run() {
                    if (activeCallKey != notifKey) return
                    if (isCallAnsweredOrEnded(ctx)) {
                        stopVipRingInternal(ctx)
                        return
                    }
                    mainHandler.postDelayed(this, 350)
                }
            }
            activeCallWatcher = watch
            mainHandler.postDelayed(watch, 900)

            val safety = Runnable { stopVipRingInternal(ctx) }
            activeStopTimer = safety
            mainHandler.postDelayed(safety, CALL_MAX_RING_MS)
        }
    }

    private fun isCallAnsweredOrEnded(ctx: Context): Boolean {
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (am != null && (am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION)) {
                return true
            }
            val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            @Suppress("DEPRECATION")
            val cs = try { tm?.callState } catch (_: SecurityException) { null }
            cs == TelephonyManager.CALL_STATE_OFFHOOK
        } catch (_: Exception) { false }
    }

    fun stopVipRing(ctx: Context) {
        mainHandler.post { stopVipRingInternal(ctx) }
    }

    private fun stopVipRingInternal(ctx: Context) {
        activeCallKey = null
        activeCallWatcher?.let { mainHandler.removeCallbacks(it) }
        activeCallWatcher = null
        activeStopTimer?.let { mainHandler.removeCallbacks(it) }
        activeStopTimer = null
        try { activeRingtone?.stop() } catch (_: Exception) { }
        activeRingtone = null
        cancelVibration(ctx)
        restoreAlarmVolumeIfNeeded(ctx)
    }

    private fun playVipMessageChime(ctx: Context) {
        mainHandler.post {
            // Nu întrerupem un apel VIP care sună deja.
            if (activeCallKey != null) return@post
            ensureAudibleAlarmVolume(ctx)
            try {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                val ring = RingtoneManager.getRingtone(ctx, uri)
                if (ring != null) {
                    ring.audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    ring.play()
                    mainHandler.postDelayed({
                        try { ring.stop() } catch (_: Exception) { }
                        if (activeCallKey == null) restoreAlarmVolumeIfNeeded(ctx)
                    }, 2600)
                }
            } catch (e: Exception) {
                Log.w(TAG, "VIP message chime failed: ${e.message}")
            }
            vibrate(ctx, longArrayOf(0, 140, 85, 180), repeat = -1)
        }
    }

    private fun vibrator(ctx: Context): Vibrator? = try {
        if (Build.VERSION.SDK_INT >= 31) {
            (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    } catch (_: Exception) { null }

    private fun vibrate(ctx: Context, pattern: LongArray, repeat: Int) {
        try {
            val v = vibrator(ctx) ?: return
            val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
            if (Build.VERSION.SDK_INT >= 26) {
                @Suppress("DEPRECATION")
                v.vibrate(VibrationEffect.createWaveform(pattern, repeat), attrs)
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(pattern, repeat)
            }
        } catch (_: Exception) { }
    }

    private fun cancelVibration(ctx: Context) {
        try { vibrator(ctx)?.cancel() } catch (_: Exception) { }
    }

    private fun recordSilenced(ctx: Context, key: String) {
        val now = System.currentTimeMillis()
        val prev = silencedKeysSeen[key] ?: 0L
        if (now - prev < 1500L) return
        silencedKeysSeen[key] = now
        val p = sp(ctx)
        p.edit().putInt(K_SILENCED, p.getInt(K_SILENCED, 0) + 1).apply()
        refreshStats(ctx)
    }

    private fun recordAllowed(ctx: Context, name: String) {
        val p = sp(ctx)
        val cur = (p.getString(K_LAST_NAMES, "") ?: "")
            .split("|").map { it.trim() }.filter { it.isNotEmpty() }
            .toMutableList()
        if (name.isNotBlank() && name !in cur) {
            cur.add(0, name)
            while (cur.size > 4) cur.removeAt(cur.lastIndex)
        }
        p.edit()
            .putInt(K_ALLOWED, p.getInt(K_ALLOWED, 0) + 1)
            .putString(K_LAST_NAMES, cur.joinToString("|"))
            .apply()
        refreshStats(ctx)
    }
}
