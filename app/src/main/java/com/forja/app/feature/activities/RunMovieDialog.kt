package com.forja.app.feature.activities

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.forja.app.core.data.db.ActivityEntity
import com.forja.app.core.data.db.ActivityMediaEntity
import com.forja.app.core.designsystem.Accent2
import com.forja.app.core.designsystem.BodySmall
import com.forja.app.core.designsystem.ChipShape
import com.forja.app.core.designsystem.EmberHot
import com.forja.app.core.designsystem.Positive
import com.forja.app.core.designsystem.Surface0
import com.forja.app.core.designsystem.Surface1
import com.forja.app.core.designsystem.TextPrimary
import com.forja.app.core.designsystem.TextSecondary
import com.forja.app.core.designsystem.TitleModule
import com.forja.app.core.designsystem.components.PrimaryButton
import com.forja.app.core.designsystem.components.SecondaryButton
import com.forja.app.core.designsystem.components.pressable
import com.forja.app.core.designsystem.heroNumeral
import com.forja.app.core.designsystem.monoLabel
import com.forja.app.core.map.MapGeo
import com.forja.app.core.util.Fmt
import kotlinx.coroutines.delay
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Model pur pentru storyboard-ul „Filmul alergării tale” (Intro animat → Momente → Outro). */
sealed class MovieSlide(val durationMs: Long) {
    data object Intro : MovieSlide(3600L)
    data class Photo(val item: ActivityMediaEntity, val index: Int) : MovieSlide(3200L)
    data class Video(val item: ActivityMediaEntity, val index: Int) : MovieSlide((item.durationS.coerceIn(3, 15)) * 1000L)
    data object Outro : MovieSlide(4500L)
}

internal fun buildMovieSlides(media: List<ActivityMediaEntity>): List<MovieSlide> = buildList {
    add(MovieSlide.Intro)
    media.forEachIndexed { i, m ->
        if (m.file.isNotBlank() && File(m.file).exists()) {
            if (m.kind == "video") add(MovieSlide.Video(m, i + 1)) else add(MovieSlide.Photo(m, i + 1))
        }
    }
    add(MovieSlide.Outro)
}

/**
 * 🎬 „Filmul alergării tale” — poveste verticală 9:16 tip Story/Reel:
 *  1. Intro animat: traseul GPS se desenează progresiv + cifrele urcă;
 *  2. Montaj cronologic cu pozele (zoom lent Ken Burns) și videoclipurile reale din tură;
 *  3. Card final cu statisticile turei + Reia / Share.
 */
@Composable
internal fun RunMovieDialog(
    activity: ActivityEntity,
    media: List<ActivityMediaEntity>,
    onShare: () -> Unit,
    onClose: () -> Unit
) {
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val slides = remember(activity.id, media) { buildMovieSlides(media) }
    val routePoints = remember(activity.id) { MapGeo.parsePolyline(activity.polyline) }

    var slideIdx by remember { mutableIntStateOf(0) }
    var progress by remember { mutableFloatStateOf(0f) }
    var paused by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(false) }
    var runKey by remember { mutableIntStateOf(0) }

    val current = slides[slideIdx.coerceIn(0, slides.lastIndex)]
    val isLast = slideIdx == slides.lastIndex

    // Avansare automată tip Story
    LaunchedEffect(slideIdx, paused, runKey) {
        if (paused) return@LaunchedEffect
        val total = current.durationMs.coerceAtLeast(1000L)
        val step = 33L
        var elapsed = (progress * total).toLong()
        while (elapsed < total) {
            delay(step)
            elapsed += step
            progress = (elapsed.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        }
        if (slideIdx < slides.lastIndex) {
            progress = 0f
            slideIdx++
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            // Barele de progres tip Story + antet (închide / sunet)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Surface0)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    slides.forEachIndexed { idx, _ ->
                        val frac = when {
                            idx < slideIdx -> 1f
                            idx == slideIdx -> progress
                            else -> 0f
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(3.dp)
                                .clip(CircleShape)
                                .background(Color(0x33FFFFFF))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(frac)
                                    .fillMaxHeight()
                                    .background(EmberHot)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("FILMUL TUREI", style = monoLabel(9, 0.16f).copy(color = Accent2))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "${slideIdx + 1} / ${slides.size}",
                        style = monoLabel(9, 0.10f).copy(color = TextSecondary)
                    )
                    Spacer(Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Surface1)
                            .border(1.dp, Color(0x33FFFFFF), CircleShape)
                            .pressable({ muted = !muted }),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                            if (muted) "Sunet oprit" else "Sunet pornit",
                            tint = TextPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Surface1)
                            .border(1.dp, Color(0x33FFFFFF), CircleShape)
                            .pressable(onClose),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Close, "Închide filmul", tint = TextPrimary, modifier = Modifier.size(17.dp))
                    }
                }
            }

            // Scena principală 9:16 cu tap stânga/dreapta/pauză
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(slides.size) {
                        detectTapGestures { offset ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            when {
                                offset.x < w * 0.28f -> {
                                    progress = 0f
                                    slideIdx = (slideIdx - 1).coerceAtLeast(0)
                                    paused = false
                                }
                                offset.x > w * 0.72f -> {
                                    if (slideIdx < slides.lastIndex) {
                                        progress = 0f
                                        slideIdx++
                                        paused = false
                                    }
                                }
                                else -> paused = !paused
                            }
                        }
                    }
            ) {
                when (current) {
                    is MovieSlide.Intro -> MovieIntroScene(activity, routePoints, progress)
                    is MovieSlide.Photo -> MoviePhotoScene(current.item, progress)
                    is MovieSlide.Video -> MovieVideoScene(current.item, playing = !paused, muted = muted)
                    is MovieSlide.Outro -> MovieOutroScene(
                        activity = activity,
                        routePoints = routePoints,
                        momentsCount = slides.size - 2,
                        onReplay = {
                            progress = 0f
                            slideIdx = 0
                            paused = false
                            runKey++
                        },
                        onShare = {
                            onClose()
                            onShare()
                        }
                    )
                }

                if (paused && !isLast) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 14.dp)
                            .clip(ChipShape)
                            .background(Color(0xBF0A0A0B))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("PAUZĂ · ATINGE PENTRU A CONTINUA", style = monoLabel(8, 0.12f).copy(color = TextPrimary))
                    }
                }
            }

            // Bară discretă jos (păstrează inset-ul real peste butoanele de navigare)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Surface0)
                    .border(1.dp, Color(0x1AFFFFFF))
                    .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 10.dp + navBottom),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "${sportLabel(activity.type)} · ${Fmt.km(activity.distanceM, 2)} km · ${Fmt.durationMs(activity.durationS)}",
                    style = monoLabel(9, 0.10f).copy(color = TextSecondary)
                )
                Spacer(Modifier.weight(1f))
                Text("‹ Înapoi · Pauză · Următor ›", style = monoLabel(8, 0.08f).copy(color = Accent2))
            }
        }
    }
}

@Composable
private fun MovieIntroScene(
    activity: ActivityEntity,
    points: List<Pair<Double, Double>>,
    progress: Float
) {
    val dateStr = remember(activity.startAt) {
        Instant.ofEpochMilli(activity.startAt)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("d MMM · HH:mm"))
            .uppercase()
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF141B11), Surface0, Color.Black)))
            .padding(24.dp)
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text("FORJA · ${sportLabel(activity.type).uppercase()}", style = monoLabel(10, 0.16f).copy(color = Accent2))
                Spacer(Modifier.height(6.dp))
                Text("Filmul turei tale", style = TitleModule.copy(fontSize = 34.sp, lineHeight = 36.sp))
                Text(dateStr, style = BodySmall.copy(color = TextSecondary))
            }

            AnimatedRouteCanvas(
                points = points,
                fraction = progress.coerceIn(0.02f, 1f),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 24.dp)
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("DISTANȚĂ", style = monoLabel(9, 0.12f))
                    Text("${Fmt.km(activity.distanceM * progress, 2)} km", style = heroNumeral(36))
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("TIMP", style = monoLabel(9, 0.12f))
                    Text(Fmt.durationMs((activity.durationS * progress).toLong()), style = heroNumeral(36))
                }
            }
        }
    }
}

@Composable
private fun MoviePhotoScene(item: ActivityMediaEntity, progress: Float) {
    val zoom = 1f + 0.11f * progress
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AsyncImage(
            model = File(item.file),
            contentDescription = "Moment din film",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { scaleX = zoom; scaleY = zoom }
        )
        MomentStoryOverlay(item, Modifier.align(Alignment.BottomStart))
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun MovieVideoScene(item: ActivityMediaEntity, playing: Boolean, muted: Boolean) {
    val context = LocalContext.current
    val player = remember(item.file) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(File(item.file))))
            repeatMode = Player.REPEAT_MODE_ONE
            volume = if (muted) 0f else 1f
            playWhenReady = playing
            prepare()
        }
    }
    LaunchedEffect(playing) { if (playing) player.play() else player.pause() }
    LaunchedEffect(muted) { player.volume = if (muted) 0f else 1f }
    DisposableEffect(player) { onDispose { player.release() } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    this.player = player
                }
            },
            update = { pv -> if (pv.player !== player) pv.player = player },
            modifier = Modifier.fillMaxSize()
        )
        MomentStoryOverlay(item, Modifier.align(Alignment.BottomStart))
    }
}

@Composable
private fun MomentStoryOverlay(item: ActivityMediaEntity, modifier: Modifier = Modifier) {
    val camTag = if (item.camera == "front") "FAȚĂ" else "SPATE"
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD90A0A0B))))
            .padding(horizontal = 20.dp, vertical = 22.dp)
    ) {
        Text(
            if (item.kind == "video") "VIDEO ${item.durationS}s · $camTag" else "MOMENT · $camTag",
            style = monoLabel(9, 0.14f).copy(color = if (item.kind == "video") EmberHot else Accent2)
        )
        Spacer(Modifier.height(4.dp))
        Text(
            buildString {
                append(Fmt.clock(item.at))
                if (item.distanceM >= 50) append(" · la ${Fmt.km(item.distanceM, 2)} km")
            },
            style = TitleModule.copy(fontSize = 24.sp)
        )
    }
}

@Composable
private fun MovieOutroScene(
    activity: ActivityEntity,
    routePoints: List<Pair<Double, Double>>,
    momentsCount: Int,
    onReplay: () -> Unit,
    onShare: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF141B11), Surface0, Color.Black)))
            .padding(24.dp)
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text("TURĂ ÎNCHEIATĂ", style = monoLabel(10, 0.16f).copy(color = Positive))
                Spacer(Modifier.height(6.dp))
                Text("${sportLabel(activity.type)} completă", style = TitleModule.copy(fontSize = 32.sp))
                if (momentsCount > 0) {
                    Text(
                        "$momentsCount ${if (momentsCount == 1) "moment surprins" else "momente surprinse"} pe traseu",
                        style = BodySmall.copy(color = TextSecondary)
                    )
                }
            }

            AnimatedRouteCanvas(
                points = routePoints,
                fraction = 1f,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 18.dp)
            )

            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("DISTANȚĂ", style = monoLabel(9, 0.12f))
                        Text("${Fmt.km(activity.distanceM, 2)} km", style = heroNumeral(32))
                    }
                    Column {
                        Text("TIMP", style = monoLabel(9, 0.12f))
                        Text(Fmt.durationMs(activity.durationS), style = heroNumeral(32))
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("KCAL", style = monoLabel(9, 0.12f))
                        Text("${activity.kcal}", style = heroNumeral(32))
                    }
                }
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Reia", onClick = onReplay, modifier = Modifier.weight(1f))
                    PrimaryButton("Distribuie", onClick = onShare, modifier = Modifier.weight(1.3f))
                }
            }
        }
    }
}

@Composable
private fun AnimatedRouteCanvas(
    points: List<Pair<Double, Double>>,
    fraction: Float,
    modifier: Modifier = Modifier
) {
    Canvas(modifier) {
        if (points.size < 2) return@Canvas
        val pad = 28.dp.toPx()
        val norm = RunShareRenderer.normalizeRoute(points, pad, pad, size.width - pad, size.height - pad)
        if (norm.size < 2) return@Canvas
        val segs = norm.size - 1
        val pos = fraction.coerceIn(0f, 1f) * segs
        val full = pos.toInt().coerceAtMost(segs)
        val rem = pos - full

        val path = Path().apply {
            moveTo(norm[0].x, norm[0].y)
            for (i in 1..full) lineTo(norm[i].x, norm[i].y)
            if (full < segs && rem > 0f) {
                val a = norm[full]
                val b = norm[full + 1]
                lineTo(a.x + (b.x - a.x) * rem, a.y + (b.y - a.y) * rem)
            }
        }
        drawPath(
            path = path,
            color = EmberHot.copy(alpha = 0.30f),
            style = Stroke(width = 16.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawPath(
            path = path,
            color = EmberHot,
            style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawCircle(Positive, radius = 7.dp.toPx(), center = Offset(norm.first().x, norm.first().y))
        val head = if (full < segs) {
            val a = norm[full]; val b = norm[full + 1]
            Offset(a.x + (b.x - a.x) * rem, a.y + (b.y - a.y) * rem)
        } else Offset(norm.last().x, norm.last().y)
        drawCircle(Color.White, radius = 6.dp.toPx(), center = head)
    }
}
