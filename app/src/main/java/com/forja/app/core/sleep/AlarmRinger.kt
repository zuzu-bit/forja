package com.forja.app.core.sleep

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Soneria alarmei — un singur player pentru tot procesul, ca să nu sune de două ori
 * când serviciul și AlarmActivity pornesc amândouă. USAGE_ALARM: sună pe canalul de
 * alarmă, nu pe cel de muzică, deci nu contează volumul media lăsat pe zero.
 *
 * Cu `gentle = true`, volumul urcă lin în 60 s de la 5 % la 100 %, iar vibrația intră
 * blând abia după 20 s, ca să nu te sperie brusc din somn.
 */
object AlarmRinger {

    const val FADE_IN_MS = 60_000L
    private const val SOFT_VIB_AFTER_MS = 20_000L
    private const val FULL_VIB_AFTER_MS = 45_000L

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var rampRunnable: Runnable? = null

    @Volatile
    var ringing: Boolean = false
        private set

    /** Calculează volumul progresiv (0.05..1.0) pe o curbă pătratică blândă în primele 60 s. */
    internal fun gentleVolumeFor(elapsedMs: Long, totalMs: Long = FADE_IN_MS): Float {
        if (totalMs <= 0L) return 1f
        val p = (elapsedMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
        return (0.05f + 0.95f * p * p).coerceIn(0.05f, 1f)
    }

    @Synchronized
    fun start(context: Context, gentle: Boolean = true) {
        if (ringing) return
        ringing = true
        val app = context.applicationContext
        val startedAt = System.currentTimeMillis()
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setDataSource(app, uri)
            mp.isLooping = true
            mp.prepare()
            val initVol = if (gentle) gentleVolumeFor(0L) else 1f
            mp.setVolume(initVol, initVol)
            mp.start()
            player = mp
        } catch (_: Exception) {
            player = null
        }

        if (!gentle) {
            startVibration(app, soft = false)
            return
        }

        var softVibStarted = false
        var fullVibStarted = false
        val r = object : Runnable {
            override fun run() {
                if (!ringing) return
                val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
                val vol = gentleVolumeFor(elapsed)
                synchronized(this@AlarmRinger) {
                    try { player?.setVolume(vol, vol) } catch (_: Exception) { }
                    if (!softVibStarted && elapsed >= SOFT_VIB_AFTER_MS) {
                        softVibStarted = true
                        startVibration(app, soft = true)
                    }
                    if (!fullVibStarted && elapsed >= FULL_VIB_AFTER_MS) {
                        fullVibStarted = true
                        startVibration(app, soft = false)
                    }
                }
                if (elapsed < FADE_IN_MS + 2_000L) {
                    mainHandler.postDelayed(this, 1_000L)
                }
            }
        }
        rampRunnable = r
        mainHandler.postDelayed(r, 1_000L)
    }

    private fun startVibration(app: Context, soft: Boolean) {
        try {
            try { vibrator?.cancel() } catch (_: Exception) { }
            vibrator = if (Build.VERSION.SDK_INT >= 31) {
                (app.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                app.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val pattern = if (soft) longArrayOf(0, 220, 1200) else longArrayOf(0, 600, 500)
            @Suppress("DEPRECATION")
            vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0), attrs)
        } catch (_: Exception) {
            vibrator = null
        }
    }

    @Synchronized
    fun stop() {
        ringing = false
        rampRunnable?.let { mainHandler.removeCallbacks(it) }
        rampRunnable = null
        try { player?.stop() } catch (_: Exception) { }
        try { player?.release() } catch (_: Exception) { }
        player = null
        try { vibrator?.cancel() } catch (_: Exception) { }
        vibrator = null
    }
}
