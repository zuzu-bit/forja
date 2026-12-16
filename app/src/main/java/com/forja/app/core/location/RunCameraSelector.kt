package com.forja.app.core.location

import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Logică pură (testabilă pe JVM) pentru capturile automate din timpul alergărilor / turelor:
 *  - analizează un cadru micșorat (ex. 48×48 ARGB) și decide dacă camera vede o scenă reală ([SceneVerdict.USABLE])
 *    sau este obturată / în întuneric complet ([SceneVerdict.BLACK] / [SceneVerdict.COVERED] — ex. palmă pe lentilă,
 *    telefon în buzunar, pus cu fața pe masă);
 *  - alege automat între camera de spate și camera de față (sau sare captura dacă ambele sunt acoperite);
 *  - planifică alternarea foto / video scurt și curățarea fișierelor vechi.
 */
object RunCameraSelector {
    const val DIR_NAME = "run_media"
    const val MAX_ITEMS_PER_RUN = 24
    const val KEEP_ACTIVITIES = 20
    const val VIDEO_DURATION_S = 5

    enum class Facing(val wire: String) {
        BACK("back"),
        FRONT("front");

        fun opposite(): Facing = if (this == BACK) FRONT else BACK

        companion object {
            fun fromWire(s: String?): Facing = if (s == "front") FRONT else BACK
        }
    }

    enum class MediaKind(val wire: String) {
        PHOTO("photo"),
        VIDEO("video")
    }

    enum class SceneVerdict {
        USABLE,
        BLACK,
        COVERED,
        BLURRY
    }

    data class SceneMetrics(
        val meanLuma: Float,
        val stdDev: Float,
        val p5: Int,
        val p95: Int,
        val darkRatio: Float,
        val edgeEnergy: Float,
        val sharpness: Float,
        val redDominance: Float,
        val verdict: SceneVerdict,
        val score: Float
    ) {
        val dynamicRange: Int get() = (p95 - p5).coerceAtLeast(0)
        val usable: Boolean get() = verdict == SceneVerdict.USABLE
    }

    /**
     * Analizează un grid ARGB (recomandat ~48×48):
     *  - `BLACK`: lentilă în întuneric complet (buzunar, palmă la umbră, pus pe masă);
     *  - `COVERED`: suprafață uniformă/neclară lipită de lentilă (material textil, palmă/deget în lumină puternică
     *    care lasă o pată roșiatică fără detalii/muchii);
     *  - `BLURRY`: gradient lin fără detalii clare (perete gol, podea blurată în mișcare, lumină difuză — Laplacian mic);
     *  - `USABLE`: scenă reală cu detalii (zi sau noapte cu felinare).
     */
    fun analyzeArgb(pixels: IntArray, width: Int, height: Int): SceneMetrics {
        val n = width * height
        if (n <= 0 || pixels.size < n) {
            return SceneMetrics(0f, 0f, 0, 0, 1f, 0f, 0f, 0f, SceneVerdict.BLACK, 0f)
        }
        val luma = IntArray(n)
        val hist = IntArray(256)
        var sumLuma = 0L
        var darkCount = 0
        var redSum = 0L
        var redSamples = 0

        for (i in 0 until n) {
            val px = pixels[i]
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            val y = ((77 * r + 150 * g + 29 * b) shr 8).coerceIn(0, 255)
            luma[i] = y
            hist[y]++
            sumLuma += y
            if (y < 18) darkCount++
            if (r > 45) {
                redSum += (r - max(g, b))
                redSamples++
            }
        }

        val mean = sumLuma.toFloat() / n
        var varSum = 0.0
        for (i in 0 until n) {
            val d = luma[i] - mean
            varSum += d * d
        }
        val stdDev = sqrt(varSum / n).toFloat()
        val p5 = percentile(hist, n, 0.05)
        val p95 = percentile(hist, n, 0.95)
        val dynamicRange = (p95 - p5).coerceAtLeast(0)
        val darkRatio = darkCount.toFloat() / n
        val redDominance = if (redSamples > 0) redSum.toFloat() / redSamples else 0f

        var edgeSum = 0L
        var edgeCount = 0
        for (y in 0 until height - 1) {
            val row = y * width
            val nextRow = (y + 1) * width
            for (x in 0 until width - 1) {
                val c = luma[row + x]
                edgeSum += abs(c - luma[row + x + 1]) + abs(c - luma[nextRow + x])
                edgeCount += 2
            }
        }
        val edgeEnergy = if (edgeCount > 0) edgeSum.toFloat() / edgeCount else 0f

        // Derivata a 2-a (Laplacian): un gradient lin (perete gol / blur de mișcare) are Laplacian ~0 chiar dacă stdDev e mare.
        var lapSum = 0L
        var lapCount = 0
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                val lap = 4 * luma[row + x] - luma[row + x - 1] - luma[row + x + 1] - luma[row - width + x] - luma[row + width + x]
                lapSum += abs(lap)
                lapCount++
            }
        }
        val sharpness = if (lapCount > 0) lapSum.toFloat() / lapCount else 0f

        val verdict = when {
            (mean < 16f && p95 < 30) || (darkRatio > 0.94f && edgeEnergy < 3.0f) -> SceneVerdict.BLACK
            (edgeEnergy < 3.2f && dynamicRange < 28) || (redDominance > 36f && edgeEnergy < 5.5f && stdDev < 24f) -> SceneVerdict.COVERED
            sharpness < 3.5f && edgeEnergy < 6.0f -> SceneVerdict.BLURRY
            else -> SceneVerdict.USABLE
        }
        val score = if (verdict == SceneVerdict.USABLE) {
            sharpness * 1.8f + edgeEnergy * 2.0f + dynamicRange * 0.35f + stdDev * 0.5f + mean.coerceAtMost(150f) * 0.2f
        } else 0f

        return SceneMetrics(
            meanLuma = mean,
            stdDev = stdDev,
            p5 = p5,
            p95 = p95,
            darkRatio = darkRatio,
            edgeEnergy = edgeEnergy,
            sharpness = sharpness,
            redDominance = redDominance,
            verdict = verdict,
            score = score
        )
    }

    private fun percentile(hist: IntArray, total: Int, frac: Double): Int {
        val target = (total * frac).toInt().coerceIn(0, total - 1)
        var acc = 0
        for (v in 0..255) {
            acc += hist[v]
            if (acc > target) return v
        }
        return 255
    }

    /** Alege camera câștigătoare: preferata dacă vede o scenă reală, altfel cealaltă, altfel null (ambele obturate). */
    fun pickFacing(preferred: Facing, preferredMetrics: SceneMetrics, otherMetrics: SceneMetrics?): Facing? = when {
        preferredMetrics.usable -> preferred
        otherMetrics?.usable == true -> preferred.opposite()
        else -> null
    }

    /** Alternare naturală: #0 = poză, #1 = video 5s, apoi câte 2 poze la 1 video. */
    fun nextKind(capturedCount: Int): MediaKind = when {
        capturedCount <= 0 -> MediaKind.PHOTO
        capturedCount % 3 == 1 -> MediaKind.VIDEO
        else -> MediaKind.PHOTO
    }

    /** Intervalul până la următoarea tentativă de captură (prima rapid la 12s, a doua la 25s, apoi la 50s). */
    fun delayBeforeNextMs(attemptIndex: Int): Long = when {
        attemptIndex <= 0 -> 12_000L
        attemptIndex == 1 -> 25_000L
        else -> 50_000L
    }

    /** Șterge fișierele `.jpg` / `.mp4` din `dir` care nu mai sunt referite în baza de date. */
    fun pruneOrphanFiles(dir: File, keepAbsolutePaths: Set<String>): Int {
        val files = dir.listFiles() ?: return 0
        var deleted = 0
        for (f in files) {
            if (!f.isFile) continue
            val low = f.name.lowercase()
            if (!low.endsWith(".jpg") && !low.endsWith(".mp4")) continue
            if (f.absolutePath !in keepAbsolutePaths) {
                if (f.delete()) deleted++
            }
        }
        return deleted
    }
}
