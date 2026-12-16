package com.forja.app.core.location

import com.forja.app.core.location.RunCameraSelector.Facing
import com.forja.app.core.location.RunCameraSelector.MediaKind
import com.forja.app.core.location.RunCameraSelector.SceneVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RunCameraSelectorTest {
    private val w = 48
    private val h = 48

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun solid(r: Int, g: Int, b: Int, noise: Int = 0): IntArray =
        IntArray(w * h) { i ->
            val d = if (noise > 0) ((i * 37) % (noise * 2 + 1)) - noise else 0
            argb((r + d).coerceIn(0, 255), (g + d).coerceIn(0, 255), (b + d).coerceIn(0, 255))
        }

    @Test fun pitchBlackFrameIsDetectedAsBlack() {
        val m = RunCameraSelector.analyzeArgb(solid(4, 4, 5, noise = 2), w, h)
        assertEquals(SceneVerdict.BLACK, m.verdict)
        assertFalse(m.usable)
        assertEquals(0f, m.score, 0.001f)
    }

    @Test fun flatUniformCoverIsDetectedAsCovered() {
        // Material textil / palmă lipită de lentilă în umbră (lumină medie mică, fără detalii/muchii)
        val m = RunCameraSelector.analyzeArgb(solid(38, 36, 35, noise = 2), w, h)
        assertEquals(SceneVerdict.COVERED, m.verdict)
        assertFalse(m.usable)
    }

    @Test fun backlitRedFingerOverLensIsDetectedAsCovered() {
        // Deget/palmă lipită de lentilă în soare: lumină roșiatică difuză, fără muchii clare
        val px = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val grad = ((x + y) / 6).coerceIn(0, 16)
            argb(120 + grad, 28 + grad / 3, 20 + grad / 4)
        }
        val m = RunCameraSelector.analyzeArgb(px, w, h)
        assertEquals(SceneVerdict.COVERED, m.verdict)
        assertFalse(m.usable)
    }

    @Test fun smoothBlurryWallGradientIsRejectedAsBlurry() {
        // Exact cazul peretelui/luminii difuze: contrast global mare (20 -> 220), dar fără detalii/muchii (Laplacian ~0)
        val px = IntArray(w * h) { idx ->
            val x = idx % w
            val v = (20 + (x * 200) / (w - 1)).coerceIn(0, 255)
            argb(v, v, v)
        }
        val m = RunCameraSelector.analyzeArgb(px, w, h)
        assertEquals(SceneVerdict.BLURRY, m.verdict)
        assertFalse(m.usable)
    }

    @Test fun nightStreetSceneWithLightsIsUsable() {
        // Alergare noaptea: cer/asfalt întunecat + felinare și contururi de clădiri
        val px = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            when {
                // Felinare luminoase
                (x in 8..11 && y in 6..10) || (x in 34..37 && y in 8..12) -> argb(245, 220, 150)
                // Ferestre / trotuar luminat
                y in 18..28 && (x % 6 < 3) -> argb(72, 66, 58)
                // Asfalt cu marcaj
                y > 32 && x in 22..25 -> argb(140, 140, 130)
                else -> argb(14, 16, 22)
            }
        }
        val m = RunCameraSelector.analyzeArgb(px, w, h)
        assertEquals(SceneVerdict.USABLE, m.verdict)
        assertTrue(m.usable)
        assertTrue(m.score > 10f)
    }

    @Test fun daytimeOutdoorSceneIsUsable() {
        val px = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            when {
                y < 16 -> argb(120, 175, 235) // cer
                y < 30 -> if ((x + y) % 3 == 0) argb(35, 95, 42) else argb(75, 135, 65) // copaci
                else -> if (x in 18..29) argb(110, 110, 112) else argb(65, 110, 55) // alee + iarbă
            }
        }
        val m = RunCameraSelector.analyzeArgb(px, w, h)
        assertEquals(SceneVerdict.USABLE, m.verdict)
        assertTrue(m.usable)
        assertTrue(m.score > 40f)
    }

    @Test fun pickFacingChoosesPreferredFlipsOrSkipsWhenBothBlocked() {
        val black = RunCameraSelector.analyzeArgb(solid(3, 3, 3), w, h)
        val covered = RunCameraSelector.analyzeArgb(solid(40, 39, 38, noise = 1), w, h)
        val scene = RunCameraSelector.analyzeArgb(
            IntArray(w * h) { i -> if ((i % w) < w / 2) argb(180, 190, 210) else argb(40, 90, 45) },
            w, h
        )

        assertEquals(Facing.BACK, RunCameraSelector.pickFacing(Facing.BACK, scene, null))
        assertEquals(Facing.FRONT, RunCameraSelector.pickFacing(Facing.BACK, black, scene))
        assertEquals(Facing.BACK, RunCameraSelector.pickFacing(Facing.FRONT, covered, scene))
        assertNull(RunCameraSelector.pickFacing(Facing.BACK, black, covered))
    }

    @Test fun cadenceAlternatesPhotosAndVideosAndDelaysProgress() {
        assertEquals(MediaKind.PHOTO, RunCameraSelector.nextKind(0))
        assertEquals(MediaKind.VIDEO, RunCameraSelector.nextKind(1))
        assertEquals(MediaKind.PHOTO, RunCameraSelector.nextKind(2))
        assertEquals(MediaKind.PHOTO, RunCameraSelector.nextKind(3))
        assertEquals(MediaKind.VIDEO, RunCameraSelector.nextKind(4))

        assertEquals(12_000L, RunCameraSelector.delayBeforeNextMs(0))
        assertEquals(25_000L, RunCameraSelector.delayBeforeNextMs(1))
        assertEquals(50_000L, RunCameraSelector.delayBeforeNextMs(2))
    }

    @Test fun pruneOrphanFilesRemovesOnlyUnkeptMedia() {
        val dir = Files.createTempDirectory("forja-runmedia-test").toFile()
        try {
            val keepPhoto = File(dir, "run_100_back.jpg").apply { writeText("p") }
            val keepVideo = File(dir, "run_200_front.mp4").apply { writeText("v") }
            val keepThumb = File(dir, "run_200_front_th.jpg").apply { writeText("t") }
            val oldVideo = File(dir, "run_10_back.mp4").apply { writeText("old") }
            val unrelated = File(dir, "readme.txt").apply { writeText("x") }

            val removed = RunCameraSelector.pruneOrphanFiles(
                dir,
                setOf(keepPhoto.absolutePath, keepVideo.absolutePath, keepThumb.absolutePath)
            )
            assertEquals(1, removed)
            assertTrue(keepPhoto.exists())
            assertTrue(keepVideo.exists())
            assertTrue(keepThumb.exists())
            assertFalse(oldVideo.exists())
            assertTrue(unrelated.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
