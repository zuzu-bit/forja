package com.forja.app.core.focus

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.forja.app.core.music.Music
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

enum class FocusSoundPreset(
    val code: String,
    val title: String,
    val subtitle: String
) {
    FORGE_FIRE("fire", "Foc în forjă", "Jar cald și trosnet rar de lemn"),
    NIGHT_RAIN("rain", "Ploaie pe geam", "Picături catifelate, fără fâșâit dur"),
    BROWN_NOISE("brown", "Brown Noise", "Val profund pentru concentrare"),
    BINAURAL_40HZ("binaural", "Binaural 40 Hz", "Undă Gamma (200 / 240 Hz) studiu");

    companion object {
        fun of(code: String?): FocusSoundPreset = entries.firstOrNull { it.code == code } ?: FORGE_FIRE
    }
}

enum class FocusSoundLevel(
    val code: String,
    val label: String,
    val gain: Float
) {
    SOFT("soft", "Încet", 0.25f),
    MEDIUM("medium", "Mediu", 0.52f),
    DEEP("deep", "Intens", 0.82f);

    companion object {
        fun of(code: String?): FocusSoundLevel = entries.firstOrNull { it.code == code } ?: MEDIUM
    }
}

data class FocusSoundState(
    val playing: Boolean = false,
    val preset: FocusSoundPreset = FocusSoundPreset.FORGE_FIRE,
    val level: FocusSoundLevel = FocusSoundLevel.MEDIUM,
    val stopWithSession: Boolean = true
)

/**
 * Sintetizator procedural stereo 16-bit PCM (0 MB internet, 0 reclame, testabil pe JVM).
 * Generează texturi acustice calde, filtrate low-pass ca să nu obosească urechea.
 */
class FocusSoundSynthesizer(
    private val sampleRate: Int = SAMPLE_RATE,
    seed: Int = 0x464F524A
) {
    private val rng = Random(seed)
    private var brownL = 0f
    private var brownR = 0f
    private var lpL = 0f
    private var lpR = 0f
    private var pink0 = 0f
    private var pink1 = 0f
    private var pink2 = 0f
    private var rainLpL = 0f
    private var rainLpR = 0f
    private var crackleEnv = 0f
    private var crackleFreq = 900f
    private var cracklePhase = 0.0
    private var phaseL = 0.0
    private var phaseR = 0.0
    private var phaseSub = 0.0
    private var lfoPhase = 0.0
    private var fade = 0f

    /** Umple [out] cu [frames] cadre stereo intercalate (L, R), adică `frames * 2` eșantioane Short. */
    fun renderStereo(
        out: ShortArray,
        frames: Int,
        preset: FocusSoundPreset,
        gain: Float,
        fadingOut: Boolean = false
    ) {
        val dt = 1.0 / sampleRate
        val fadeStep = 1f / (0.25f * sampleRate)
        val clampedGain = gain.coerceIn(0.02f, 1f)
        for (i in 0 until frames) {
            fade = if (fadingOut) (fade - fadeStep).coerceAtLeast(0f) else (fade + fadeStep).coerceAtMost(1f)
            var left: Float
            var right: Float
            when (preset) {
                FocusSoundPreset.BROWN_NOISE -> {
                    val wL = rng.nextFloat() * 2f - 1f
                    val wR = rng.nextFloat() * 2f - 1f
                    brownL = (brownL + 0.018f * wL) * 0.985f
                    brownR = (brownR + 0.018f * wR) * 0.985f
                    lpL += 0.12f * (brownL - lpL)
                    lpR += 0.12f * (brownR - lpR)
                    left = lpL * 2.4f
                    right = lpR * 2.4f
                }
                FocusSoundPreset.NIGHT_RAIN -> {
                    val w = rng.nextFloat() * 2f - 1f
                    pink0 = 0.99765f * pink0 + w * 0.0990460f
                    pink1 = 0.96300f * pink1 + w * 0.2965164f
                    pink2 = 0.57000f * pink2 + w * 1.0526913f
                    val pink = (pink0 + pink1 + pink2 + w * 0.1848f) * 0.14f
                    val stereoJitter = (rng.nextFloat() * 2f - 1f) * 0.06f
                    rainLpL += 0.22f * ((pink + stereoJitter) - rainLpL)
                    rainLpR += 0.22f * ((pink - stereoJitter) - rainLpR)
                    if (crackleEnv < 0.002f && rng.nextFloat() < 0.0012f) {
                        crackleEnv = 0.10f + rng.nextFloat() * 0.14f
                        crackleFreq = 1100f + rng.nextFloat() * 900f
                    }
                    var drop = 0f
                    if (crackleEnv > 0.0005f) {
                        cracklePhase += 2.0 * PI * crackleFreq * dt
                        drop = (sin(cracklePhase).toFloat()) * crackleEnv
                        crackleEnv *= 0.988f
                    }
                    left = rainLpL + drop * 0.6f
                    right = rainLpR + drop * 0.4f
                }
                FocusSoundPreset.FORGE_FIRE -> {
                    val wL = rng.nextFloat() * 2f - 1f
                    val wR = rng.nextFloat() * 2f - 1f
                    brownL = (brownL + 0.020f * wL) * 0.982f
                    brownR = (brownR + 0.020f * wR) * 0.982f
                    lpL += 0.07f * (brownL - lpL)
                    lpR += 0.07f * (brownR - lpR)
                    lfoPhase += 2.0 * PI * 0.16 * dt
                    if (lfoPhase > 2.0 * PI) lfoPhase -= 2.0 * PI
                    val breath = 0.84f + 0.16f * sin(lfoPhase).toFloat()
                    if (crackleEnv < 0.002f && rng.nextFloat() < 0.00065f) {
                        crackleEnv = 0.18f + rng.nextFloat() * 0.26f
                        crackleFreq = 520f + rng.nextFloat() * 780f
                    }
                    var ember = 0f
                    if (crackleEnv > 0.0005f) {
                        cracklePhase += 2.0 * PI * crackleFreq * dt
                        ember = (sin(cracklePhase).toFloat() * 0.65f + (rng.nextFloat() * 2f - 1f) * 0.35f) * crackleEnv
                        crackleEnv *= 0.982f
                    }
                    left = lpL * 2.5f * breath + ember * 0.48f
                    right = lpR * 2.5f * breath + ember * 0.42f
                }
                FocusSoundPreset.BINAURAL_40HZ -> {
                    phaseL += 2.0 * PI * 200.0 * dt
                    phaseR += 2.0 * PI * 240.0 * dt
                    phaseSub += 2.0 * PI * 100.0 * dt
                    if (phaseL > 2.0 * PI) phaseL -= 2.0 * PI
                    if (phaseR > 2.0 * PI) phaseR -= 2.0 * PI
                    if (phaseSub > 2.0 * PI) phaseSub -= 2.0 * PI
                    val w = rng.nextFloat() * 2f - 1f
                    brownL = (brownL + 0.012f * w) * 0.988f
                    val sub = sin(phaseSub).toFloat() * 0.14f + brownL * 0.45f
                    left = sin(phaseL).toFloat() * 0.34f + sub
                    right = sin(phaseR).toFloat() * 0.34f + sub
                }
            }
            val env = fade * clampedGain
            val sL = softClip(left * env)
            val sR = softClip(right * env)
            out[i * 2] = (sL * 30_000f).toInt().coerceIn(-32767, 32767).toShort()
            out[i * 2 + 1] = (sR * 30_000f).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun softClip(x: Float): Float {
        val c = x.coerceIn(-1.5f, 1.5f)
        return c - (c * c * c) / 6.75f
    }

    companion object {
        const val SAMPLE_RATE = 24_000
    }
}

/**
 * Motorul audio local pentru Focus: rulează fără internet și trece prin „Nu deranja” (USAGE_MEDIA),
 * fără a păcăli detectorul de muzică externă din [Music].
 */
object FocusSoundEngine {
    private const val CHUNK_FRAMES = 1_200 // 50 ms la 24 kHz

    private val _state = MutableStateFlow(FocusSoundState())
    val state: StateFlow<FocusSoundState> = _state.asStateFlow()

    @Volatile private var worker: Thread? = null
    @Volatile private var running = false
    @Volatile private var appCtx: Context? = null

    fun toggle(context: Context) {
        if (_state.value.playing) stop(context) else start(context)
    }

    fun setPreset(context: Context, preset: FocusSoundPreset) {
        _state.value = _state.value.copy(preset = preset)
        if (!_state.value.playing) start(context)
    }

    fun setLevel(level: FocusSoundLevel) {
        _state.value = _state.value.copy(level = level)
    }

    fun setStopWithSession(on: Boolean) {
        _state.value = _state.value.copy(stopWithSession = on)
    }

    fun onSessionEnded(context: Context) {
        if (_state.value.playing && _state.value.stopWithSession) {
            stop(context)
        }
    }

    @Synchronized
    fun start(context: Context) {
        val app = context.applicationContext
        appCtx = app
        if (running) return
        running = true
        _state.value = _state.value.copy(playing = true)
        Music.ownVideo(app, true)
        val t = Thread({
            streamLoop(app)
        }, "ForjaFocusSound").apply { isDaemon = true }
        worker = t
        t.start()
    }

    @Synchronized
    fun stop(context: Context? = appCtx) {
        if (!running) {
            _state.value = _state.value.copy(playing = false)
            return
        }
        running = false
        _state.value = _state.value.copy(playing = false)
        worker = null
        context?.applicationContext?.let { Music.ownVideo(it, false) }
    }

    private fun streamLoop(app: Context) {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_UNKNOWN)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(FocusSoundSynthesizer.SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()
        val minBuf = AudioTrack.getMinBufferSize(
            FocusSoundSynthesizer.SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(CHUNK_FRAMES * 4)
        var track: AudioTrack? = null
        try {
            val at = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track = at
            val synth = FocusSoundSynthesizer()
            val pcm = ShortArray(CHUNK_FRAMES * 2)
            at.play()
            while (running) {
                val snap = _state.value
                synth.renderStereo(pcm, CHUNK_FRAMES, snap.preset, snap.level.gain, fadingOut = false)
                val written = at.write(pcm, 0, pcm.size)
                if (written < 0) break
            }
            // Stingere lină 250 ms fără pocnet la oprire.
            val snap = _state.value
            repeat(5) {
                synth.renderStereo(pcm, CHUNK_FRAMES, snap.preset, snap.level.gain, fadingOut = true)
                at.write(pcm, 0, pcm.size)
            }
        } catch (_: Exception) {
            running = false
            _state.value = _state.value.copy(playing = false)
            Music.ownVideo(app, false)
        } finally {
            try { track?.stop() } catch (_: Exception) { }
            try { track?.release() } catch (_: Exception) { }
        }
    }
}
