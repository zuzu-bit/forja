package com.forja.app.core.sleep

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.forja.app.R
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Sunete de adormit — fișiere reale, redate în buclă din aplicație (merg și fără internet).
 * Sursă: freesound.org — inchadney, felix.blume (CC0); D W, Corsica_S, mystiscool, RHumphries (CC BY).
 */
object SleepSounds {
    /** Ce sună acum (null = nimic) — pentru UI. */
    val current = MutableStateFlow<String?>(null)
    /** Temporizatorul ales, în minute (0 = fără oprire). */
    val timerMinutes = MutableStateFlow(30)

    private val rawFor = mapOf(
        "rain" to R.raw.snd_rain,
        "storm" to R.raw.snd_storm,
        "wind" to R.raw.snd_wind,
        "stream" to R.raw.snd_stream,
        "fire" to R.raw.snd_fire,
        "forest" to R.raw.snd_forest
    )

    private val main = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private var stopRunnable: Runnable? = null
    private var fadeRunnable: Runnable? = null

    /** Momentul ultimei opriri a unui sunet de adormit (pentru excluderea ecoului din microfonul de veghe). */
    @Volatile
    var lastStoppedAtMs: Long = 0L
        private set

    /** true cât timp un sunet de adormit cântă pe difuzor sau în primele [cooldownMs] după oprire. */
    fun isAudibleOrCoolingDown(
        nowMs: Long = System.currentTimeMillis(),
        cooldownMs: Long = 10_000L
    ): Boolean {
        if (current.value != null) return true
        val stopped = lastStoppedAtMs
        return stopped > 0L && nowMs >= stopped && (nowMs - stopped) <= cooldownMs
    }

    fun toggle(context: Context, type: String, minutes: Int = timerMinutes.value) {
        if (current.value == type) stop() else start(context, type, minutes)
    }

    fun start(context: Context, type: String, minutes: Int = timerMinutes.value) {
        val res = rawFor[type] ?: return
        val appCtx = context.applicationContext
        main.post {
            stopInternal()
            val p = ExoPlayer.Builder(appCtx).build().apply {
                setMediaItem(MediaItem.fromUri(Uri.parse("android.resource://${appCtx.packageName}/$res")))
                repeatMode = Player.REPEAT_MODE_ONE
                volume = 1f
                setWakeMode(C.WAKE_MODE_LOCAL)   // continuă cu ecranul stins
                playWhenReady = true
                prepare()
            }
            player = p
            current.value = type
            scheduleTimer(minutes)
        }
    }

    /** Schimbă temporizatorul; dacă un sunet cântă deja, reprogramează oprirea. */
    fun setTimer(minutes: Int) {
        timerMinutes.value = minutes
        if (current.value != null) main.post { scheduleTimer(minutes) }
    }

    fun stop() {
        main.post { stopInternal() }
    }

    private fun scheduleTimer(minutes: Int) {
        stopRunnable?.let { main.removeCallbacks(it) }
        stopRunnable = null
        fadeRunnable?.let { main.removeCallbacks(it) }
        fadeRunnable = null
        player?.volume = 1f
        if (minutes > 0) {
            val totalMs = minutes * 60_000L
            val fadeDurMs = minOf(60_000L, totalMs / 3).coerceAtLeast(4_000L)
            val stopAt = System.currentTimeMillis() + totalMs
            val fadeStartDelay = (totalMs - fadeDurMs).coerceAtLeast(0L)
            val f = object : Runnable {
                override fun run() {
                    val p = player ?: return
                    val rem = (stopAt - System.currentTimeMillis()).coerceAtLeast(0L)
                    val ratio = (rem.toFloat() / fadeDurMs.toFloat()).coerceIn(0.03f, 1f)
                    try { p.volume = ratio * ratio } catch (_: Exception) { }
                    if (rem > 1_000L) main.postDelayed(this, 1_500L)
                }
            }
            fadeRunnable = f
            main.postDelayed(f, fadeStartDelay)
            val r = Runnable { stopInternal() }
            stopRunnable = r
            main.postDelayed(r, totalMs)
        }
    }

    private fun stopInternal() {
        stopRunnable?.let { main.removeCallbacks(it) }
        stopRunnable = null
        fadeRunnable?.let { main.removeCallbacks(it) }
        fadeRunnable = null
        val wasPlaying = current.value != null || player != null
        try { player?.release() } catch (_: Exception) { }
        player = null
        current.value = null
        if (wasPlaying) lastStoppedAtMs = System.currentTimeMillis()
    }
}
