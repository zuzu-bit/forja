package com.forja.app.core.sleep

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.forja.app.ForjaApp
import com.forja.app.MainActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Plasa internă de siguranță a alarmei FORJA:
 * · folosește [AlarmManager.setAlarmClock] (când permisiunea de alarme exacte e activă) sau `setWindow` (`RTC_WAKEUP`),
 *   fără să mai creeze alarme duplicate în aplicația Ceas a telefonului;
 * · când veghea te trezește mai devreme în somn ușor sau când apeși „M-am trezit”, alarma de rezervă se anulează pe loc,
 *   ca să nu mai sune a doua oară peste 20 de minute.
 */
object SleepAlarmClock {

    const val ACTION_BACKUP_ALARM = "com.forja.app.sleep.BACKUP_ALARM"
    private const val REQ_TRIGGER = 3401
    private const val REQ_SHOW = 3402

    private fun triggerPending(context: Context): PendingIntent {
        val intent = Intent(context, SleepAlarmReceiver::class.java).setAction(ACTION_BACKUP_ALARM)
        return PendingIntent.getBroadcast(
            context,
            REQ_TRIGGER,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun showPending(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra("voice_route", "sleep")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            REQ_SHOW,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    fun canScheduleExact(context: Context): Boolean {
        val am = context.getSystemService(AlarmManager::class.java) ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try { am.canScheduleExactAlarms() } catch (_: Exception) { false }
        } else true
    }

    /** Programează alarma internă la [triggerAtMs]; întoarce `true` dacă a folosit ceasul exact de sistem. */
    fun scheduleAt(context: Context, triggerAtMs: Long): Boolean {
        val am = context.getSystemService(AlarmManager::class.java) ?: return false
        val pi = triggerPending(context)
        val now = System.currentTimeMillis()
        val safeAt = maxOf(triggerAtMs, now + 2_000L)
        if (canScheduleExact(context)) {
            try {
                am.setAlarmClock(AlarmManager.AlarmClockInfo(safeAt, showPending(context)), pi)
                return true
            } catch (_: SecurityException) {
                // Cădem grațios pe setWindow mai jos.
            } catch (_: Exception) { }
        }
        try {
            val winStart = maxOf(now + 1_000L, safeAt - 30_000L)
            am.setWindow(AlarmManager.RTC_WAKEUP, winStart, 45_000L, pi)
        } catch (_: Exception) { }
        return false
    }

    /** Anulează orice alarmă internă de rezervă (la trezirea circadiană devreme sau la „M-am trezit”). */
    fun cancel(context: Context) {
        try {
            val am = context.getSystemService(AlarmManager::class.java) ?: return
            am.cancel(triggerPending(context))
        } catch (_: Exception) { }
    }
}

/** Declanșat de [AlarmManager] la ora-limită dacă serviciul de veghe a fost oprit de sistem peste noapte. */
class SleepAlarmReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != SleepAlarmClock.ACTION_BACKUP_ALARM) return
        // Dacă AlarmActivity e deja pe ecran și sună, nu dublăm nimic.
        if (AlarmActivity.visible || AlarmRinger.ringing) return

        val app = try { ForjaApp.from(context) } catch (_: Exception) { null }
        val gentle = try {
            if (app != null) runBlocking { app.prefs.alarmGentleOn.first() } else true
        } catch (_: Exception) { true }

        val actIntent = Intent(context, AlarmActivity::class.java)
            .putExtra(AlarmActivity.EXTRA_REASON, "deadline")
            .putExtra(AlarmActivity.EXTRA_GENTLE, gentle)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        val nmc = NotificationManagerCompat.from(context)
        val notificationsOn = try { nmc.areNotificationsEnabled() } catch (_: Exception) { false }
        val fullScreenOk = if (Build.VERSION.SDK_INT >= 34) {
            try { context.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() ?: false } catch (_: Exception) { false }
        } else true

        try {
            val pi = PendingIntent.getActivity(
                context,
                7,
                actIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notif = NotificationCompat.Builder(context, "alarm")
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("Bună dimineața")
                .setContentText("Am ajuns la ora-limită aleasă.")
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setContentIntent(pi)
                .setFullScreenIntent(pi, true)
                .setOngoing(true)
                .setAutoCancel(true)
                .build()
            if (notificationsOn) nmc.notify(SleepTrackService.ALARM_NOTIF_ID, notif)
        } catch (_: Exception) { }

        try { context.startActivity(actIntent) } catch (_: Exception) { }
        if (!notificationsOn || !fullScreenOk) {
            SleepSounds.stop()
            AlarmRinger.start(context, gentle = gentle)
        }
    }
}
