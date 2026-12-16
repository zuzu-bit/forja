package com.forja.app.feature.map

import android.Manifest
import android.content.pm.PackageManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.forja.app.core.designsystem.Accent
import com.forja.app.core.designsystem.Accent2
import com.forja.app.core.designsystem.BodySmall
import com.forja.app.core.designsystem.ChipShape
import com.forja.app.core.designsystem.Error
import com.forja.app.core.designsystem.LiveDot
import com.forja.app.core.designsystem.OnAccent
import com.forja.app.core.designsystem.Surface0
import com.forja.app.core.designsystem.Surface1
import com.forja.app.core.designsystem.TextPrimary
import com.forja.app.core.designsystem.TextSecondary
import com.forja.app.core.designsystem.components.pressable
import com.forja.app.core.designsystem.monoLabel
import com.forja.app.core.location.GoTrackService
import com.forja.app.core.location.RunCameraCapture
import com.forja.app.core.location.RunCameraSelector
import com.forja.app.core.util.Fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Cameră manuală rapidă din timpul alergării (ca pe Strava, direct din consola GO):
 *  - preview live CameraX;
 *  - comutare rapidă POZĂ / VIDEO (până la 15s) și SPATE / FAȚĂ;
 *  - atașează momentul direct la tura în curs ([GoTrackService.addManualMoment]) cu km-ul și GPS-ul exact.
 */
@Composable
internal fun RunLiveCameraDialog(
    distanceM: Double,
    lat: Double?,
    lng: Double?,
    onCaptured: (String) -> Unit,
    onClose: () -> Unit
) {
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var useFront by remember { mutableStateOf(false) }
    var videoMode by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var recordingSecs by remember { mutableIntStateOf(0) }
    var activeRecording by remember { mutableStateOf<Recording?>(null) }

    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }

    // Blochează captura automată din GoTrackService cât timp utilizatorul folosește camera manuală.
    DisposableEffect(Unit) {
        RunCameraCapture.manualCameraBusy = true
        onDispose {
            try { activeRecording?.stop() } catch (_: Exception) { }
            RunCameraCapture.manualCameraBusy = false
        }
    }

    LaunchedEffect(activeRecording) {
        if (activeRecording == null) {
            recordingSecs = 0
            return@LaunchedEffect
        }
        recordingSecs = 0
        while (activeRecording != null && recordingSecs < 15) {
            delay(1000)
            recordingSecs++
        }
        if (activeRecording != null && recordingSecs >= 15) {
            try { activeRecording?.stop() } catch (_: Exception) { }
        }
    }

    LaunchedEffect(previewView, useFront, videoMode) {
        val pv = previewView ?: return@LaunchedEffect
        try {
            val provider = withContext(Dispatchers.IO) {
                ProcessCameraProvider.getInstance(context).get()
            }
            val preview = Preview.Builder().build().also { it.surfaceProvider = pv.surfaceProvider }
            val selector = if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            provider.unbindAll()
            if (videoMode) {
                val recorder = Recorder.Builder()
                    .setQualitySelector(
                        QualitySelector.from(
                            Quality.HD,
                            FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
                        )
                    )
                    .build()
                val vc = VideoCapture.Builder(recorder).build()
                videoCapture = vc
                imageCapture = null
                provider.bindToLifecycle(lifecycleOwner, selector, preview, vc)
            } else {
                val ic = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .build()
                imageCapture = ic
                videoCapture = null
                provider.bindToLifecycle(lifecycleOwner, selector, preview, ic)
            }
        } catch (_: Exception) { }
    }

    fun takeManualPhoto() {
        val ic = imageCapture ?: return
        if (busy) return
        busy = true
        val now = System.currentTimeMillis()
        val camWire = if (useFront) "front" else "back"
        val rawFile = File(context.cacheDir, "run_manual_$now.jpg")
        val opts = ImageCapture.OutputFileOptions.Builder(rawFile).build()
        ic.takePicture(
            opts,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            val dir = File(context.filesDir, RunCameraSelector.DIR_NAME).apply { mkdirs() }
                            val dst = File(dir, "run_${now}_${camWire}_m.jpg")
                            val saved = RunCameraCapture.saveNormalizedPhoto(rawFile, dst, maxDim = 1600, quality = 88)
                            rawFile.delete()
                            if (saved && dst.exists() && dst.length() > 0L) dst else { dst.delete(); null }
                        }
                        busy = false
                        if (ok != null) {
                            GoTrackService.addManualMoment(
                                RunCameraCapture.DraftMoment(
                                    kind = "photo",
                                    camera = camWire,
                                    at = now,
                                    file = ok.absolutePath,
                                    thumb = "",
                                    durationS = 0,
                                    distanceM = distanceM,
                                    lat = lat,
                                    lng = lng
                                )
                            )
                            onCaptured("Poză adăugată la tură ✓")
                        }
                    }
                }
                override fun onError(exception: ImageCaptureException) {
                    rawFile.delete()
                    busy = false
                }
            }
        )
    }

    @Suppress("MissingPermission")
    fun toggleManualVideo() {
        val currentRec = activeRecording
        if (currentRec != null) {
            try { currentRec.stop() } catch (_: Exception) { }
            return
        }
        val vc = videoCapture ?: return
        if (busy) return
        busy = true
        val now = System.currentTimeMillis()
        val camWire = if (useFront) "front" else "back"
        val dir = File(context.filesDir, RunCameraSelector.DIR_NAME).apply { mkdirs() }
        val mp4File = File(dir, "run_${now}_${camWire}_m.mp4")
        val thumbFile = File(dir, "run_${now}_${camWire}_m_th.jpg")
        val hasAudio = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        var pending = vc.output.prepareRecording(context, FileOutputOptions.Builder(mp4File).build())
        if (hasAudio) pending = pending.withAudioEnabled()
        activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
            if (event is VideoRecordEvent.Finalize) {
                val secs = recordingSecs.coerceAtLeast(1)
                activeRecording = null
                scope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        if (event.error == VideoRecordEvent.Finalize.ERROR_NONE && mp4File.exists() && mp4File.length() > 1024L) {
                            val hasTh = RunCameraCapture.extractVideoThumb(mp4File, thumbFile)
                            if (hasTh) thumbFile.absolutePath else ""
                        } else {
                            mp4File.delete(); thumbFile.delete(); null
                        }
                    }
                    busy = false
                    if (saved != null) {
                        GoTrackService.addManualMoment(
                            RunCameraCapture.DraftMoment(
                                kind = "video",
                                camera = camWire,
                                at = now,
                                file = mp4File.absolutePath,
                                thumb = saved,
                                durationS = secs,
                                distanceM = distanceM,
                                lat = lat,
                                lng = lng
                            )
                        )
                        onCaptured("Clip ${secs}s adăugat la tură ✓")
                    }
                }
            }
        }
    }

    Dialog(
        onDismissRequest = { if (activeRecording == null) onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            // Bara de sus: închide + distanță / rec timer + schimbă camera
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Surface0)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Surface1)
                        .border(1.dp, Color(0x33FFFFFF), CircleShape)
                        .pressable({ if (activeRecording == null) onClose() }),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Close, "Închide", tint = TextPrimary, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.weight(1f))
                if (activeRecording != null) {
                    Row(
                        modifier = Modifier
                            .clip(ChipShape)
                            .background(Color(0x33FF4D3A))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(LiveDot))
                        Spacer(Modifier.width(6.dp))
                        Text(Fmt.durationMs(recordingSecs.toLong()), style = monoLabel(11, 0.10f).copy(color = TextPrimary))
                    }
                } else {
                    Text(
                        if (distanceM >= 50) "LA ${Fmt.km(distanceM, 2)} KM" else "MOMENT DIN TURĂ",
                        style = monoLabel(10, 0.12f).copy(color = Accent2)
                    )
                }
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Surface1)
                        .border(1.dp, Color(0x33FFFFFF), CircleShape)
                        .pressable({ if (activeRecording == null) useFront = !useFront }),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Cameraswitch, "Schimbă camera", tint = TextPrimary, modifier = Modifier.size(18.dp))
                }
            }

            // Preview live CameraX
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                AndroidView(
                    factory = { ctx ->
                        PreviewView(ctx).apply {
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            previewView = this
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Controale jos: comutator POZĂ / VIDEO + declanșator mare
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Surface0)
                    .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 16.dp + navBottom),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ModeChip("POZĂ", !videoMode) { if (activeRecording == null) videoMode = false }
                    ModeChip("VIDEO (max 15s)", videoMode) { if (activeRecording == null) videoMode = true }
                }
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .border(3.dp, Color.White, CircleShape)
                        .padding(5.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                activeRecording != null -> Error
                                videoMode -> Error.copy(alpha = 0.85f)
                                else -> Color.White
                            }
                        )
                        .pressable({
                            if (videoMode) toggleManualVideo() else takeManualPhoto()
                        }),
                    contentAlignment = Alignment.Center
                ) {
                    if (activeRecording != null) {
                        Icon(Icons.Rounded.Stop, "Oprește filmarea", tint = Color.White, modifier = Modifier.size(28.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (videoMode) "Atinge pentru a începe / opri filmarea" else "Se salvează direct în recap-ul turei",
                    style = BodySmall.copy(color = TextSecondary, fontSize = 11.sp)
                )
            }
        }
    }
}

@Composable
private fun ModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(ChipShape)
            .background(if (selected) Accent else Surface1)
            .border(1.dp, if (selected) Accent2 else Color(0x26FFFFFF), ChipShape)
            .pressable(onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            label,
            style = monoLabel(9, 0.10f).copy(color = if (selected) OnAccent else TextSecondary)
        )
    }
}
