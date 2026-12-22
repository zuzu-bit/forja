package com.forja.app.feature.activities

import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forja.app.ForjaApp
import com.forja.app.core.data.db.ActivityEntity
import com.forja.app.core.data.db.ActivityMediaEntity
import com.forja.app.core.designsystem.*
import com.forja.app.core.designsystem.components.*
import com.forja.app.core.location.RunCameraCapture
import com.forja.app.core.location.RunCameraSelector
import com.forja.app.core.location.RunSongSplit
import com.forja.app.core.location.RunSoundtrackStore
import com.forja.app.core.location.RunSoundtrackTracker
import com.forja.app.core.map.ForjaMap
import com.forja.app.core.map.MapController
import com.forja.app.core.map.MapGeo
import com.forja.app.core.map.MapLayers
import com.forja.app.core.map.MapPrefs
import com.forja.app.core.util.Fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Detaliul unei activități: traseul desenat, cifrele, „Filmul turei”, Share (Strava-style) și galeria de momente. */
@Composable
fun ActivityDetailScreen(activityId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = remember { ForjaApp.from(context) }
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    var activity by remember { mutableStateOf<ActivityEntity?>(null) }
    var soundtrack by remember { mutableStateOf<List<RunSongSplit>>(emptyList()) }
    val media by app.db.activityMediaDao().observeForActivity(activityId).collectAsState(initial = emptyList())
    var shareOpen by remember { mutableStateOf(false) }
    var movieOpen by remember { mutableStateOf(false) }

    val galleryPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(10)
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val added = withContext(Dispatchers.IO) {
                importGalleryMoments(context, app, activityId, uris)
            }
            if (added > 0) {
                toast.show(if (added == 1) "1 moment adăugat din galerie." else "$added momente adăugate din galerie.")
            }
        }
    }

    LaunchedEffect(activityId) {
        activity = app.db.activityDao().byId(activityId)
        soundtrack = withContext(Dispatchers.IO) { RunSoundtrackStore.load(context, activityId) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Surface0)
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(bottom = 120.dp)
    ) {
        val a = activity
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (a != null) {
                    Icon(sportIcon(a.type), null, tint = Accent2, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(sportLabel(a.type), style = TitleModule.copy(fontSize = 22.sp))
                        Text(
                            java.time.Instant.ofEpochMilli(a.startAt)
                                .atZone(java.time.ZoneId.systemDefault())
                                .format(java.time.format.DateTimeFormatter.ofPattern("d MMM · HH:mm")),
                            style = monoLabel(9, 0.12f)
                        )
                    }
                }
            }
            SecondaryButton("Înapoi", onClick = onBack, padV = 8.dp)
        }

        if (a == null) {
            Text("Se încarcă…", style = Body, modifier = Modifier.padding(20.dp))
            return@Column
        }

        // Traseul pe hartă: aceeași ForjaMap ca harta mare, în mod static (doar pinch, 2D), traseul amber, încadrat cu 35 % margine.
        val points = remember(a.id) { MapGeo.parsePolyline(a.polyline) }
        if (points.size >= 2) {
            val reducedMotion = LocalReducedMotion.current
            val density = LocalDensity.current
            // Aceeași zi/noapte ca harta mare (Auto 21:00–06:00 / Pornit / Oprit), știută înainte de crearea MapView-ului.
            val mapPrefs = remember { MapPrefs(context) }
            val layers by mapPrefs.layers.collectAsState(initial = MapLayers())
            val controller = remember(a.id) {
                MapController(context, staticMode = true).also { c ->
                    c.reducedMotion = reducedMotion
                    c.setNight(layers.isNight())
                    c.onStyleReady = {
                        c.setStreets(MapGeo.route(points, "mine"))
                        c.fitBounds(points, with(density) { 24.dp.roundToPx() })
                    }
                }
            }
            LaunchedEffect(layers) { controller.setNight(layers.isNight()) }
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .height(260.dp)
                    .clip(RoundedCornerShape(Radii.card))
            ) {
                ForjaMap(controller = controller, modifier = Modifier.fillMaxSize(), bottomInsetDp = 6)
            }
            Spacer(Modifier.height(16.dp))
        }

        // Cifrele
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                SectionLabel("Distanță")
                Row(verticalAlignment = Alignment.Bottom) {
                    CountUpNumeral(target = (a.distanceM / 1000).toFloat(), size = 44, decimals = 2)
                    Text(" km", style = Body, modifier = Modifier.padding(bottom = 6.dp))
                }
            }
            Column {
                SectionLabel("Timp")
                Text(Fmt.durationMs(a.durationS), style = heroNumeral(44))
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                SectionLabel(if (a.type == "ride") "Viteză medie" else "Ritm mediu")
                Text(
                    if (a.type == "ride") {
                        val kmh = if (a.durationS > 0) a.distanceM / a.durationS * 3.6 else 0.0
                        "${Fmt.km(kmh * 1000, 1)} km/h"
                    } else {
                        "${Fmt.pace(if (a.distanceM >= 50) (a.durationS / (a.distanceM / 1000.0)).toLong() else 0)} /km"
                    },
                    style = heroNumeral(30)
                )
            }
            Column {
                SectionLabel("Calorii · estimat")
                Text("${a.kcal}", style = heroNumeral(30))
            }
            Column {
                SectionLabel("Puncte GPS")
                Text("${points.size}", style = heroNumeral(30))
            }
        }

        // Acțiuni principale: „Filmul turei” (Story 9:16 animat) + „Distribuie” (Card / Sticker transparent)
        Spacer(Modifier.height(20.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            PrimaryButton(
                text = "Filmul turei",
                onClick = { movieOpen = true },
                modifier = Modifier.weight(1.15f)
            )
            SecondaryButton(
                text = "Distribuie",
                onClick = { shareOpen = true },
                modifier = Modifier.weight(1f)
            )
        }

        if (soundtrack.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
            RunSoundtrackRecapSection(
                sport = a.type,
                splits = soundtrack,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            )
        }

        Spacer(Modifier.height(20.dp))
        ActivityMediaRecapSection(
            activity = a,
            media = media,
            onAddFromGallery = {
                galleryPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
            },
            onDeleteMoment = { item ->
                scope.launch {
                    withContext(Dispatchers.IO) {
                        app.db.activityMediaDao().delete(item.id)
                        try { File(item.file).delete() } catch (_: Exception) { }
                        if (item.thumb.isNotBlank()) try { File(item.thumb).delete() } catch (_: Exception) { }
                    }
                    toast.show("Captură ștearsă.")
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        )
    }

    val currentActivity = activity
    if (shareOpen && currentActivity != null) {
        RunShareSheet(
            activity = currentActivity,
            media = media,
            onClose = { shareOpen = false }
        )
    }
    if (movieOpen && currentActivity != null) {
        RunMovieDialog(
            activity = currentActivity,
            media = media,
            onShare = { shareOpen = true },
            onClose = { movieOpen = false }
        )
    }
}

private suspend fun importGalleryMoments(
    context: android.content.Context,
    app: ForjaApp,
    activityId: Long,
    uris: List<Uri>
): Int {
    val dir = File(context.filesDir, RunCameraSelector.DIR_NAME).apply { mkdirs() }
    val cr = context.contentResolver
    val inserted = mutableListOf<ActivityMediaEntity>()
    val baseNow = System.currentTimeMillis()
    uris.forEachIndexed { idx, uri ->
        try {
            val mime = cr.getType(uri).orEmpty()
            val isVideo = mime.startsWith("video/")
            val ts = baseNow + idx
            if (isVideo) {
                val mp4 = File(dir, "run_pick_${ts}.mp4")
                cr.openInputStream(uri)?.use { input -> mp4.outputStream().use { input.copyTo(it) } }
                if (!mp4.exists() || mp4.length() < 1024L) { mp4.delete(); return@forEachIndexed }
                val thumb = File(dir, "run_pick_${ts}_th.jpg")
                val hasThumb = RunCameraCapture.extractVideoThumb(mp4, thumb)
                val durS = try {
                    val mmr = MediaMetadataRetriever()
                    try {
                        mmr.setDataSource(mp4.absolutePath)
                        ((mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 5000L) / 1000L)
                            .toInt().coerceIn(1, 60)
                    } finally { mmr.release() }
                } catch (_: Exception) { 5 }
                inserted += ActivityMediaEntity(
                    activityId = activityId,
                    kind = "video",
                    camera = "gallery",
                    at = ts,
                    file = mp4.absolutePath,
                    thumb = if (hasThumb) thumb.absolutePath else "",
                    durationS = durS
                )
            } else {
                val tmp = File(context.cacheDir, "run_pick_tmp_${ts}.jpg")
                cr.openInputStream(uri)?.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                val dst = File(dir, "run_pick_${ts}.jpg")
                val ok = RunCameraCapture.saveNormalizedPhoto(tmp, dst, maxDim = 1600, quality = 88)
                tmp.delete()
                if (!ok || !dst.exists() || dst.length() == 0L) { dst.delete(); return@forEachIndexed }
                inserted += ActivityMediaEntity(
                    activityId = activityId,
                    kind = "photo",
                    camera = "gallery",
                    at = ts,
                    file = dst.absolutePath
                )
            }
        } catch (_: Exception) { }
    }
    if (inserted.isNotEmpty()) app.db.activityMediaDao().insertAll(inserted)
    return inserted.size
}

@Composable
private fun RunSoundtrackRecapSection(
    sport: String,
    splits: List<RunSongSplit>,
    modifier: Modifier = Modifier
) {
    val bestIdx = remember(splits) { RunSoundtrackTracker.bestSpeedIndex(splits) }
    val amber = Color(0xFFF3B952)
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SectionLabel("Coloana sonoră a cursei")
            Text(
                "${splits.size} ${if (splits.size == 1) "MELODIE" else "MELODII"}",
                style = monoLabel(9, 0.12f).copy(color = Accent2)
            )
        }
        Spacer(Modifier.height(10.dp))
        ForjaCard(Modifier.fillMaxWidth(), padding = 14.dp) {
            if (bestIdx in splits.indices) {
                val best = splits[bestIdx]
                val metric = if (sport == "ride") {
                    "${Fmt.km(best.avgSpeedMps * 3600.0, 1)} km/h"
                } else {
                    "${Fmt.pace(best.paceSecPerKm)} /km"
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(7.dp))
                        .background(amber.copy(alpha = 0.12f))
                        .border(1.dp, amber.copy(alpha = 0.4f), RoundedCornerShape(7.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "CEL MAI BUN RITM PE TRASEU",
                            style = monoLabel(8, 0.12f).copy(color = amber)
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            best.title,
                            style = BodyStrong.copy(fontSize = 14.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (best.artist.isNotBlank()) {
                            Text(
                                best.artist.uppercase(),
                                style = monoLabel(8, 0.08f).copy(color = TextSecondary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        metric,
                        style = BodyStrong.copy(fontSize = 15.sp, color = amber)
                    )
                }
                Spacer(Modifier.height(12.dp))
            }

            splits.forEachIndexed { idx, s ->
                val isBest = idx == bestIdx
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (isBest) amber.copy(alpha = 0.18f) else Surface2),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "${idx + 1}",
                            style = monoLabel(10, 0f).copy(color = if (isBest) amber else TextSecondary)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            s.title,
                            style = BodyStrong.copy(fontSize = 13.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val kmSpan = if (s.endDistanceM > 10.0) {
                            "km ${Fmt.km(s.startDistanceM, 2)}–${Fmt.km(s.endDistanceM, 2)}"
                        } else {
                            Fmt.durationMs(s.listenedSec)
                        }
                        val sub = listOfNotNull(
                            s.artist.takeIf { it.isNotBlank() }?.uppercase(),
                            kmSpan
                        ).joinToString(" · ")
                        Text(
                            sub,
                            style = monoLabel(8, 0.08f).copy(color = TextDim),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (s.avgSpeedMps > 0.25) {
                        Spacer(Modifier.width(8.dp))
                        val paceLabel = if (sport == "ride") {
                            "${Fmt.km(s.avgSpeedMps * 3600.0, 1)} km/h"
                        } else {
                            "${Fmt.pace(s.paceSecPerKm)} /km"
                        }
                        Text(
                            paceLabel,
                            style = monoLabel(9, 0.06f).copy(color = if (isBest) amber else TextSecondary)
                        )
                    }
                }
            }
        }
    }
}
