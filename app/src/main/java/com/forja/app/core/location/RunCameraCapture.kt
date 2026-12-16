package com.forja.app.core.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.os.PowerManager
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.forja.app.core.location.RunCameraSelector.Facing
import com.forja.app.core.location.RunCameraSelector.MediaKind
import com.forja.app.core.location.RunCameraSelector.SceneMetrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Motor CameraX pentru momentele automate din timpul alergării / turei:
 *  1. Sondează camera preferată (implicit spate); analizează cadrul real ([RunCameraSelector.analyzeArgb]).
 *  2. Dacă e neagră sau acoperită (palmă / buzunar / masă), încearcă automat cealaltă cameră.
 *  3. Dacă ambele sunt acoperite → nu salvează nimic (zero cadre negre în Recap).
 *  4. Pentru `PHOTO`, folosește direct cadrul validat (redimensionat curat cu orientarea EXIF);
 *     pentru `VIDEO`, înregistrează un clip scurt MP4 H.264 (~5s) cu camera validată + miniatură JPEG.
 */
object RunCameraCapture {
    private const val TAG = "RunCamera"
    private val lock = Mutex()
    /** Cât timp utilizatorul are deschisă camera manuală în timpul turei, captura automată așteaptă (fără conflict CameraX). */
    @Volatile var manualCameraBusy = false

    data class DraftMoment(
        val kind: String,
        val camera: String,
        val at: Long,
        val file: String,
        val thumb: String,
        val durationS: Int,
        val distanceM: Double,
        val lat: Double?,
        val lng: Double?
    )

    sealed class Outcome {
        data class Saved(val moment: DraftMoment, val usedFacing: Facing) : Outcome()
        data class Obstructed(val preferred: SceneMetrics?, val other: SceneMetrics?) : Outcome()
        data class Skipped(val reason: String) : Outcome()
    }

    suspend fun captureMoment(
        context: Context,
        preferred: Facing,
        kind: MediaKind,
        distanceM: Double,
        lat: Double?,
        lng: Double?
    ): Outcome = lock.withLock {
        if (manualCameraBusy) {
            return@withLock Outcome.Skipped("manual_camera_open")
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            return@withLock Outcome.Skipped("no_camera_permission")
        }
        val appCtx = context.applicationContext
        val dir = File(appCtx.filesDir, RunCameraSelector.DIR_NAME).apply { mkdirs() }
        val now = System.currentTimeMillis()
        val probe1 = File(appCtx.cacheDir, "run_probe_${now}_1.jpg")
        val probe2 = File(appCtx.cacheDir, "run_probe_${now}_2.jpg")

        var wl: PowerManager.WakeLock? = null
        try {
            val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
            wl = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "forja:runmedia")?.apply {
                setReferenceCounted(false)
                acquire(35_000L)
            }
        } catch (_: Exception) { }

        try {
            val provider = withContext(Dispatchers.IO) {
                ProcessCameraProvider.getInstance(appCtx).get(10, TimeUnit.SECONDS)
            }

            // 1. Sondează camera preferată
            val err1 = takePhotoRaw(appCtx, provider, preferred, probe1)
            val m1 = if (err1 == null) withContext(Dispatchers.IO) { analyzeFile(probe1) } else null
            if (m1 != null) logProbe(preferred, m1)
            else Log.w(TAG, "probe ${preferred.wire} failed: $err1")

            var chosenFacing: Facing? = null
            var winningProbe: File? = null
            var m2: SceneMetrics? = null

            if (m1?.usable == true) {
                chosenFacing = preferred
                winningProbe = probe1
            } else {
                withContext(Dispatchers.IO) { probe1.delete() }
                // 2. Camera preferată e neagră / acoperită → încercăm automat cealaltă cameră
                val other = preferred.opposite()
                val err2 = takePhotoRaw(appCtx, provider, other, probe2)
                m2 = if (err2 == null) withContext(Dispatchers.IO) { analyzeFile(probe2) } else null
                if (m2 != null) logProbe(other, m2)
                else Log.w(TAG, "probe ${other.wire} failed: $err2")

                if (m2?.usable == true) {
                    chosenFacing = other
                    winningProbe = probe2
                } else {
                    withContext(Dispatchers.IO) { probe2.delete() }
                }
            }

            if (chosenFacing == null || winningProbe == null) {
                Log.i(TAG, "both cameras obstructed (pref=${preferred.wire}:${m1?.verdict} other:${m2?.verdict}) — skipped")
                return@withLock Outcome.Obstructed(m1, m2)
            }

            // 3. Producem asset-ul final (poză sau video scurt 5s)
            return@withLock when (kind) {
                MediaKind.PHOTO -> {
                    val outFile = File(dir, "run_${now}_${chosenFacing.wire}.jpg")
                    val ok = withContext(Dispatchers.IO) {
                        saveNormalizedPhoto(winningProbe, outFile, maxDim = 1600, quality = 86).also {
                            winningProbe.delete()
                        }
                    }
                    if (!ok || !outFile.exists() || outFile.length() == 0L) {
                        withContext(Dispatchers.IO) { outFile.delete() }
                        Outcome.Skipped("photo_encode_failed")
                    } else {
                        Log.i(TAG, "saved PHOTO cam=${chosenFacing.wire} bytes=${outFile.length()} file=${outFile.name}")
                        Outcome.Saved(
                            DraftMoment(
                                kind = MediaKind.PHOTO.wire,
                                camera = chosenFacing.wire,
                                at = now,
                                file = outFile.absolutePath,
                                thumb = "",
                                durationS = 0,
                                distanceM = distanceM,
                                lat = lat,
                                lng = lng
                            ),
                            usedFacing = chosenFacing
                        )
                    }
                }
                MediaKind.VIDEO -> {
                    withContext(Dispatchers.IO) { winningProbe.delete() }
                    val mp4File = File(dir, "run_${now}_${chosenFacing.wire}.mp4")
                    val thumbFile = File(dir, "run_${now}_${chosenFacing.wire}_th.jpg")
                    val audioOk = ContextCompat.checkSelfPermission(appCtx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    val secs = RunCameraSelector.VIDEO_DURATION_S
                    val recErr = recordVideoRaw(appCtx, provider, chosenFacing, mp4File, secs, withAudio = audioOk)
                    if (recErr != null || !mp4File.exists() || mp4File.length() < 1024L) {
                        Log.w(TAG, "video failed cam=${chosenFacing.wire}: $recErr")
                        withContext(Dispatchers.IO) { mp4File.delete(); thumbFile.delete() }
                        Outcome.Skipped("video_failed: $recErr")
                    } else {
                        val hasThumb = withContext(Dispatchers.IO) { extractVideoThumb(mp4File, thumbFile) }
                        Log.i(TAG, "saved VIDEO cam=${chosenFacing.wire} secs=$secs bytes=${mp4File.length()} thumb=$hasThumb file=${mp4File.name}")
                        Outcome.Saved(
                            DraftMoment(
                                kind = MediaKind.VIDEO.wire,
                                camera = chosenFacing.wire,
                                at = now,
                                file = mp4File.absolutePath,
                                thumb = if (hasThumb) thumbFile.absolutePath else "",
                                durationS = secs,
                                distanceM = distanceM,
                                lat = lat,
                                lng = lng
                            ),
                            usedFacing = chosenFacing
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "captureMoment error: ${e.javaClass.simpleName}: ${e.message}")
            withContext(Dispatchers.IO) { probe1.delete(); probe2.delete() }
            Outcome.Skipped(e.message ?: e.javaClass.simpleName)
        } finally {
            withContext(Dispatchers.IO) { probe1.delete(); probe2.delete() }
            try { wl?.release() } catch (_: Exception) { }
        }
    }

    private fun logProbe(facing: Facing, m: SceneMetrics) {
        Log.i(
            TAG,
            "probe ${facing.wire}: verdict=${m.verdict} luma=${"%.1f".format(m.meanLuma)} " +
                "std=${"%.1f".format(m.stdDev)} dr=${m.dynamicRange} edge=${"%.1f".format(m.edgeEnergy)} " +
                "sharp=${"%.1f".format(m.sharpness)} dark=${"%.2f".format(m.darkRatio)} " +
                "red=${"%.1f".format(m.redDominance)} score=${"%.1f".format(m.score)}"
        )
    }

    private fun selectorFor(facing: Facing): CameraSelector =
        if (facing == Facing.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA
        else CameraSelector.DEFAULT_BACK_CAMERA

    private suspend fun takePhotoRaw(
        context: Context,
        provider: ProcessCameraProvider,
        facing: Facing,
        outFile: File
    ): String? = withContext(Dispatchers.Main) {
        val owner = TransientLifecycleOwner()
        try {
            val imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .build()
            provider.unbindAll()
            provider.bindToLifecycle(owner, selectorFor(facing), imageCapture)
            // Preîncălzire scurtă ca expunerea automată (AE/AWB) să convergă și să nu iasă cadru negru fals.
            delay(1300)
            val opts = ImageCapture.OutputFileOptions.Builder(outFile).build()
            val latch = CountDownLatch(1)
            var err: String? = null
            imageCapture.takePicture(
                opts,
                ContextCompat.getMainExecutor(context),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                        latch.countDown()
                    }
                    override fun onError(exception: ImageCaptureException) {
                        err = exception.message ?: "image_capture_error"
                        latch.countDown()
                    }
                }
            )
            val ok = withContext(Dispatchers.IO) { latch.await(12, TimeUnit.SECONDS) }
            if (!ok) "timeout" else err
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        } finally {
            try { provider.unbindAll() } catch (_: Exception) { }
            owner.destroy()
        }
    }

    @Suppress("MissingPermission")
    private suspend fun recordVideoRaw(
        context: Context,
        provider: ProcessCameraProvider,
        facing: Facing,
        outFile: File,
        secs: Int,
        withAudio: Boolean
    ): String? = withContext(Dispatchers.Main) {
        val owner = TransientLifecycleOwner()
        try {
            val recorder = Recorder.Builder()
                .setQualitySelector(
                    QualitySelector.from(
                        Quality.HD,
                        FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
                    )
                )
                .build()
            val videoCapture = VideoCapture.Builder(recorder).build()
            provider.unbindAll()
            provider.bindToLifecycle(owner, selectorFor(facing), videoCapture)
            delay(900)
            var pending = recorder.prepareRecording(context, FileOutputOptions.Builder(outFile).build())
            if (withAudio) pending = pending.withAudioEnabled()
            val finalized = CountDownLatch(1)
            var finalizeErr: String? = null
            val recording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
                if (event is VideoRecordEvent.Finalize) {
                    if (event.error != VideoRecordEvent.Finalize.ERROR_NONE) {
                        finalizeErr = "finalize_error_${event.error}"
                    }
                    finalized.countDown()
                }
            }
            try {
                delay(secs * 1000L)
            } finally {
                try { recording.stop() } catch (_: Exception) { }
                withContext(NonCancellable + Dispatchers.IO) { finalized.await(12, TimeUnit.SECONDS) }
            }
            finalizeErr
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        } finally {
            try { provider.unbindAll() } catch (_: Exception) { }
            owner.destroy()
        }
    }

    /** Decodează rapid JPEG-ul sondă la ~48×48 și rulează [RunCameraSelector.analyzeArgb]. */
    private fun analyzeFile(file: File): SceneMetrics? {
        if (!file.exists() || file.length() == 0L) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > 192 && bounds.outHeight / sample > 192) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val rough = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val grid = 48
        val small = Bitmap.createScaledBitmap(rough, grid, grid, true)
        if (small !== rough) rough.recycle()
        return try {
            val pixels = IntArray(grid * grid)
            small.getPixels(pixels, 0, grid, 0, 0, grid, grid)
            RunCameraSelector.analyzeArgb(pixels, grid, grid)
        } finally {
            small.recycle()
        }
    }

    /** Redimensionează poza la cel mult `maxDim` px, aplică rotația EXIF și scrie JPEG optimizat. */
    internal fun saveNormalizedPhoto(src: File, dst: File, maxDim: Int, quality: Int): Boolean {
        return try {
            val deg = exifDegrees(src)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(src.absolutePath, bounds)
            val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (longEdge / (sample * 2) >= maxDim) sample *= 2
            val bmp = BitmapFactory.decodeFile(
                src.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return false

            val scale = if (maxOf(bmp.width, bmp.height) > maxDim) {
                maxDim.toFloat() / maxOf(bmp.width, bmp.height)
            } else 1f
            val finalBmp = if (deg != 0 || scale < 1f) {
                val m = Matrix().apply {
                    if (scale < 1f) postScale(scale, scale)
                    if (deg != 0) postRotate(deg.toFloat())
                }
                Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).also {
                    if (it !== bmp) bmp.recycle()
                }
            } else bmp

            try {
                FileOutputStream(dst).use { out ->
                    finalBmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
                }
                true
            } finally {
                finalBmp.recycle()
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun exifDegrees(file: File): Int = try {
        when (ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (_: Exception) { 0 }

    /** Extrage o miniatură JPEG din primul cadru reprezentativ al clipului MP4. */
    internal fun extractVideoThumb(mp4: File, dst: File): Boolean {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(mp4.absolutePath)
            val frame = mmr.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: mmr.getFrameAtTime(0L)
                ?: return false
            val maxDim = 720
            val scale = if (maxOf(frame.width, frame.height) > maxDim) {
                maxDim.toFloat() / maxOf(frame.width, frame.height)
            } else 1f
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    frame,
                    (frame.width * scale).toInt().coerceAtLeast(1),
                    (frame.height * scale).toInt().coerceAtLeast(1),
                    true
                ).also { frame.recycle() }
            } else frame
            try {
                FileOutputStream(dst).use { out -> scaled.compress(Bitmap.CompressFormat.JPEG, 82, out) }
                dst.exists() && dst.length() > 0L
            } finally {
                scaled.recycle()
            }
        } catch (_: Exception) {
            false
        } finally {
            try { mmr.release() } catch (_: Exception) { }
        }
    }

    private class TransientLifecycleOwner : LifecycleOwner {
        private val reg = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = reg
        init { reg.currentState = Lifecycle.State.STARTED }
        fun destroy() {
            try { reg.currentState = Lifecycle.State.DESTROYED } catch (_: Exception) { }
        }
    }
}
