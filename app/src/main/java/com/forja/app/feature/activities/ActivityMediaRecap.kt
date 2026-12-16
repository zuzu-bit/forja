package com.forja.app.feature.activities

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.forja.app.core.data.db.ActivityEntity
import com.forja.app.core.data.db.ActivityMediaEntity
import com.forja.app.core.designsystem.Accent2
import com.forja.app.core.designsystem.BodySmall
import com.forja.app.core.designsystem.BodyStrong
import com.forja.app.core.designsystem.BodyTiny
import com.forja.app.core.designsystem.ChipShape
import com.forja.app.core.designsystem.EmberHot
import com.forja.app.core.designsystem.Error
import com.forja.app.core.designsystem.Surface0
import com.forja.app.core.designsystem.Surface1
import com.forja.app.core.designsystem.Surface2
import com.forja.app.core.designsystem.TextDim
import com.forja.app.core.designsystem.TextPrimary
import com.forja.app.core.designsystem.TextSecondary
import com.forja.app.core.designsystem.TitleModule
import com.forja.app.core.designsystem.components.ForjaCard
import com.forja.app.core.designsystem.components.pressable
import com.forja.app.core.designsystem.monoLabel
import com.forja.app.core.util.Fmt
import kotlinx.coroutines.delay
import java.io.File

private val MomentTileShape = RoundedCornerShape(8.dp)

/**
 * Secțiunea „Recap Momente” din detaliul unei activități: bandă cronologică de poze și clipuri video scurte
 * surprinse automat pe traseu + viewer full-screen cu zoom pentru poze și redare Media3 ExoPlayer pentru video.
 */
@Composable
internal fun ActivityMediaRecapSection(
    activity: ActivityEntity,
    media: List<ActivityMediaEntity>,
    onAddFromGallery: () -> Unit,
    onDeleteMoment: (ActivityMediaEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val existing = remember(media) {
        media.filter { it.file.isNotBlank() && File(it.file).exists() }
    }

    val photos = remember(existing) { existing.count { it.kind == "photo" } }
    val videos = remember(existing) { existing.count { it.kind == "video" } }
    var viewerStart by remember(activity.id) { mutableStateOf<Int?>(null) }

    val badgeParts = buildList {
        if (photos > 0) add(if (photos == 1) "1 POZĂ" else "$photos POZE")
        if (videos > 0) add(if (videos == 1) "1 VIDEO" else "$videos VIDEO")
    }.joinToString(" · ")

    ForjaCard(
        modifier = modifier,
        fill = Surface1,
        stroke = Color(0x4D6F855A),
        padding = 14.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("RECAP MOMENTE", style = monoLabel(9, 0.16f).copy(color = Accent2))
            if (badgeParts.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(ChipShape)
                        .background(Color(0x266F855A))
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(badgeParts, style = monoLabel(8, 0.12f).copy(color = TextPrimary))
                }
            }
            Spacer(Modifier.weight(1f))
            Row(
                modifier = Modifier
                    .clip(ChipShape)
                    .background(Surface2)
                    .border(1.dp, Color(0x456F855A), ChipShape)
                    .pressable(onAddFromGallery)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.AddPhotoAlternate, "Adaugă din galerie", tint = Accent2, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("ADAUGĂ", style = monoLabel(8, 0.10f).copy(color = TextPrimary))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (existing.isEmpty()) "Adaugă poze din tură" else "Surprinse pe traseu",
            style = TitleModule.copy(fontSize = 21.sp, lineHeight = 24.sp)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            if (existing.isEmpty()) "Încarcă poze sau clipuri din galerie ca să apară în recap și în filmul turei."
            else "Camera liberă aleasă automat + pozele tale · atinge pentru zoom, redare sau ștergere.",
            style = BodySmall.copy(color = TextSecondary)
        )

        if (existing.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                existing.forEachIndexed { idx, item ->
                    MomentTile(
                        item = item,
                        index = idx + 1,
                        onClick = { viewerStart = idx }
                    )
                }
            }
        }
    }

    val start = viewerStart
    if (start != null && existing.isNotEmpty()) {
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        RunMediaViewerDialog(
            activity = activity,
            items = existing,
            startIndex = start.coerceIn(0, existing.lastIndex),
            bottomInset = navBottom,
            onDelete = { doomed ->
                onDeleteMoment(doomed)
                if (existing.size <= 1) viewerStart = null
            },
            onClose = { viewerStart = null }
        )
    }
}

@Composable
private fun MomentTile(
    item: ActivityMediaEntity,
    index: Int,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val isVideo = item.kind == "video"
    val previewFile = remember(item.file, item.thumb) {
        if (isVideo && item.thumb.isNotBlank() && File(item.thumb).exists()) File(item.thumb)
        else if (!isVideo) File(item.file)
        else null
    }
    val request = remember(previewFile) {
        previewFile?.let {
            ImageRequest.Builder(context)
                .data(it)
                .size(360, 580)
                .crossfade(true)
                .build()
        }
    }
    val camTag = when (item.camera) {
        "front" -> "FAȚĂ"
        "gallery" -> "GALERIE"
        else -> "SPATE"
    }

    Box(
        modifier = Modifier
            .width(120.dp)
            .height(188.dp)
            .clip(MomentTileShape)
            .background(Surface2)
            .border(1.dp, if (isVideo) Color(0x55FFB35C) else Color(0x456F855A), MomentTileShape)
            .pressable(onClick)
    ) {
        if (request != null) {
            AsyncImage(
                model = request,
                contentDescription = "${if (isVideo) "Video" else "Poză"} #$index · ${Fmt.clock(item.at)}",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Videocam, null, tint = TextDim, modifier = Modifier.size(32.dp))
            }
        }

        // Badge sus-stânga: index sau durată video
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(6.dp)
                .clip(ChipShape)
                .background(Color(0xE00A0A0B))
                .border(1.dp, if (isVideo) Color(0x55FFB35C) else Color(0x406F855A), ChipShape)
                .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            Text(
                if (isVideo) "VIDEO ${item.durationS}s" else "#$index",
                style = monoLabel(8, 0.08f).copy(color = if (isVideo) EmberHot else Accent2)
            )
        }

        // Badge sus-dreapta: camera folosită
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .clip(ChipShape)
                .background(Color(0xBF0A0A0B))
                .padding(horizontal = 5.dp, vertical = 2.dp)
        ) {
            Text(camTag, style = monoLabel(7, 0.08f).copy(color = TextSecondary))
        }

        // Iconiță Play pe mijloc pentru clipuri video
        if (isVideo) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color(0xBF0A0A0B))
                    .border(1.5.dp, Color(0xCCFFFFFF), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Redă video",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        // Gradient jos + oră și km
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xEB0A0A0B))))
                .padding(start = 8.dp, end = 8.dp, top = 22.dp, bottom = 7.dp)
        ) {
            Text(
                Fmt.clock(item.at),
                style = BodyStrong.copy(fontSize = 12.sp, lineHeight = 14.sp)
            )
            Text(
                if (item.distanceM >= 50) "la ${Fmt.km(item.distanceM, 2)} km" else if (isVideo) "clip ${item.durationS}s" else "foto",
                style = monoLabel(8, 0.08f).copy(color = TextSecondary)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RunMediaViewerDialog(
    activity: ActivityEntity,
    items: List<ActivityMediaEntity>,
    startIndex: Int,
    bottomInset: Dp,
    onDelete: (ActivityMediaEntity) -> Unit,
    onClose: () -> Unit
) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = true)
    ) {
        val pager = rememberPagerState(initialPage = startIndex) { items.size }
        val current = items[pager.currentPage.coerceIn(0, items.lastIndex)]
        val isVideo = current.kind == "video"
        val camLabel = when (current.camera) {
            "front" -> "CAMERA FAȚĂ"
            "gallery" -> "DIN GALERIE"
            else -> "CAMERA SPATE"
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            // Bara de sus: închide + camera folosită + contor + ștergere rapidă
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
                        .pressable(onClose),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Close, "Închide", tint = TextPrimary, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .clip(ChipShape)
                        .background(Surface1)
                        .border(1.dp, Color(0x26FFFFFF), ChipShape)
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                ) {
                    Text(camLabel, style = monoLabel(9, 0.10f).copy(color = Accent2))
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(ChipShape)
                        .background(Surface1)
                        .border(1.dp, Color(0x26FFFFFF), ChipShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        "${pager.currentPage + 1} / ${items.size}",
                        style = monoLabel(11, 0.10f).copy(color = TextPrimary)
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Surface1)
                        .border(1.dp, Color(0x40FF6B57), CircleShape)
                        .pressable({ onDelete(current) }),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.DeleteOutline, "Șterge captura", tint = Error, modifier = Modifier.size(18.dp))
                }
            }

            // Conținut: foto cu zoom sau video ExoPlayer
            HorizontalPager(
                state = pager,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                beyondViewportPageCount = 1,
                key = { items[it].id }
            ) { page ->
                val item = items[page]
                if (item.kind == "video") {
                    RunVideoPage(item = item, active = pager.currentPage == page)
                } else {
                    RunPhotoPage(item = item)
                }
            }

            // Bara de jos: separată curat de imagine și de bara de navigare a telefonului
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Surface0)
                    .border(1.dp, Color(0x1AFFFFFF))
                    .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 14.dp + bottomInset)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (isVideo) "Video ${current.durationS}s · ${sportLabel(activity.type)}"
                        else "Poză · ${sportLabel(activity.type)}",
                        style = TitleModule.copy(fontSize = 20.sp)
                    )
                    Spacer(Modifier.weight(1f))
                    val distPart = if (current.distanceM >= 50) " · ${Fmt.km(current.distanceM, 2)} km" else ""
                    Text(
                        "${Fmt.clock(current.at)}$distPart",
                        style = monoLabel(10, 0.08f).copy(color = if (isVideo) EmberHot else Accent2)
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (isVideo) "Atinge clipul pentru pauză/redare · glisează pentru alte momente"
                    else "Ciupire sau dublă atingere pentru zoom · glisează pentru alte momente",
                    style = BodyTiny.copy(color = TextSecondary)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RunPhotoPage(item: ActivityMediaEntity) {
    var scale by remember(item.id) { mutableFloatStateOf(1f) }
    var offset by remember(item.id) { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 5f)
        offset = if (scale > 1f) offset + pan else Offset.Zero
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AsyncImage(
            model = File(item.file),
            contentDescription = "Poză din tură",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(item.id) {
                    detectTapGestures(onDoubleTap = {
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                        }
                    })
                }
                .transformable(transform, canPan = { scale > 1f })
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
        )
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun RunVideoPage(item: ActivityMediaEntity, active: Boolean) {
    val context = LocalContext.current
    var muted by remember(item.id) { mutableStateOf(false) }
    var pausedByUser by remember(item.id) { mutableStateOf(false) }
    var progress by remember(item.id) { mutableFloatStateOf(0f) }

    val player = remember(item.file) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(File(item.file))))
            repeatMode = Player.REPEAT_MODE_ONE
            volume = 1f
            playWhenReady = active
            prepare()
        }
    }

    LaunchedEffect(active, pausedByUser) {
        if (active && !pausedByUser) player.play() else player.pause()
    }
    LaunchedEffect(muted) {
        player.volume = if (muted) 0f else 1f
    }
    LaunchedEffect(active) {
        while (active) {
            val dur = player.duration.coerceAtLeast(1L)
            progress = (player.currentPosition.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            delay(100)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, player) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) player.pause()
            else if (event == Lifecycle.Event.ON_RESUME && active && !pausedByUser) player.play()
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(obs)
            player.release()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable { pausedByUser = !pausedByUser },
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    this.player = player
                }
            },
            update = { pv ->
                if (pv.player !== player) pv.player = player
            },
            modifier = Modifier.fillMaxSize()
        )

        if (pausedByUser) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(CircleShape)
                    .background(Color(0xBF0A0A0B))
                    .border(1.5.dp, Color(0xCCFFFFFF), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.PlayArrow, "Redă", tint = Color.White, modifier = Modifier.size(34.dp))
            }
        }

        // Buton sunet dreapta-jos
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 18.dp)
                .size(38.dp)
                .clip(CircleShape)
                .background(Color(0xBF0A0A0B))
                .border(1.dp, Color(0x40FFFFFF), CircleShape)
                .pressable({ muted = !muted }),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                contentDescription = if (muted) "Sunet oprit" else "Sunet pornit",
                tint = TextPrimary,
                modifier = Modifier.size(18.dp)
            )
        }

        // Bară fină de progres jos
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(3.dp)
                .background(Color(0x33FFFFFF))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .fillMaxHeight()
                    .background(EmberHot)
            )
        }
    }
}
