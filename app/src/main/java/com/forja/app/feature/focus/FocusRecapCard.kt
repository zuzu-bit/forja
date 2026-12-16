package com.forja.app.feature.focus

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.forja.app.core.data.db.FocusCaptureEntity
import com.forja.app.core.data.db.FocusSessionEntity
import com.forja.app.core.designsystem.BodySmall
import com.forja.app.core.designsystem.BodyStrong
import com.forja.app.core.designsystem.BodyTiny
import com.forja.app.core.designsystem.ChipShape
import com.forja.app.core.designsystem.EmberHot
import com.forja.app.core.designsystem.Positive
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
import com.forja.app.core.focus.FocusRecap
import com.forja.app.core.focus.MindDocs
import com.forja.app.core.util.Fmt
import java.io.File

private val RecapGuiltFill = Color(0xEC16110D)
private val RecapGuiltStroke = Color(0x52E0762E)
private val RecapCleanFill = Color(0xE60E150C)
private val RecapCleanStroke = Color(0x592FBE71)
private val ShotShape = RoundedCornerShape(8.dp)

/**
 * Cardul „Recap” de pe pagina Focus: apare după ce se încheie o sesiune de Focus sau Detox și arată
 * toate aplicațiile în care ai ieșit, numărul de tentative și fiecare screenshot făcut la ieșire.
 */
@Composable
internal fun FocusRecapCard(
    session: FocusSessionEntity,
    captures: List<FocusCaptureEntity>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val resolvedLabels = remember(session.id, session.blockHits, captures) {
        val pm = context.packageManager
        val pkgs = (MindDocs.parseHits(session.blockHits).keys + captures.map { it.pkg }).toSet()
        pkgs.associateWith { pkg ->
            try {
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            } catch (_: Exception) { pkg }
        }
    }
    val summary = remember(session, captures, resolvedLabels) {
        FocusRecap.buildSummary(session, captures, resolvedLabels)
    }
    val existingTimeline = remember(summary.timeline) {
        summary.timeline.filter { it.file.isNotBlank() && File(it.file).exists() }
    }
    var viewerStartIndex by remember(session.id) { mutableStateOf<Int?>(null) }

    val hasExits = summary.totalExits > 0
    val accentColor = if (hasExits) EmberHot else Positive
    val kindLabel = if (summary.kind == "detox") "DETOX" else "FOCUS"
    val durText = if (summary.durationMin >= 1) Fmt.durationHm(summary.durationMin).uppercase() else "< 1 MIN"

    ForjaCard(
        modifier = modifier,
        fill = if (hasExits) RecapGuiltFill else RecapCleanFill,
        stroke = if (hasExits) RecapGuiltStroke else RecapCleanStroke,
        padding = 14.dp
    ) {
        // Antet: ștampila RECAP + durata + butonul ✕
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "RECAP",
                style = monoLabel(9, 0.16f).copy(color = accentColor)
            )
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .clip(ChipShape)
                    .background(Color(0x26FFFFFF))
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Text(
                    "$kindLabel · $durText",
                    style = monoLabel(8, 0.12f).copy(color = TextSecondary)
                )
            }
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(0x1AFFFFFF))
                    .pressable(onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Închide recap",
                    tint = TextSecondary,
                    modifier = Modifier.size(15.dp)
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // Titlu sincer + metadate
        Text(
            text = when (summary.totalExits) {
                0 -> "Nicio distragere"
                1 -> "Ai cedat o dată"
                else -> "Ai cedat de ${summary.totalExits} ori"
            },
            style = TitleModule.copy(fontSize = 22.sp, lineHeight = 25.sp)
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = if (!hasExits) {
                "Sesiune curată · s-a încheiat ${Fmt.freshness(summary.endedAt)}. Ai rămas la post."
            } else {
                val appWord = if (summary.apps.size == 1) "aplicație" else "aplicații"
                val shotPart = if (existingTimeline.isNotEmpty()) {
                    val w = if (existingTimeline.size == 1) "captură" else "capturi"
                    " · ${existingTimeline.size} $w"
                } else ""
                "S-a încheiat ${Fmt.freshness(summary.endedAt)} · ${summary.apps.size} $appWord$shotPart"
            },
            style = BodySmall.copy(color = TextSecondary)
        )

        if (summary.apps.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            // Sumar pe aplicații (iconiță + nume + ×N) — tap sare la prima captură a aplicației
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                summary.apps.forEach { group ->
                    val firstShotIdx = existingTimeline.indexOfFirst { it.pkg == group.pkg }
                    Row(
                        modifier = Modifier
                            .clip(ChipShape)
                            .background(Color(0x26000000))
                            .border(1.dp, Color(0x2EFFFFFF), ChipShape)
                            .then(
                                if (firstShotIdx >= 0) Modifier.pressable({ viewerStartIndex = firstShotIdx })
                                else Modifier
                            )
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppMiniIcon(pkg = group.pkg, size = 18.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            group.label,
                            style = BodyStrong.copy(fontSize = 12.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "×${group.exits}",
                            style = monoLabel(10, 0.06f).copy(color = EmberHot)
                        )
                    }
                }
            }
        }

        if (existingTimeline.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(
                "CAPTURILE SESIUNII · ATINGE PENTRU ZOOM",
                style = monoLabel(8, 0.14f).copy(color = TextDim)
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                existingTimeline.forEachIndexed { idx, shot ->
                    val label = shot.label.ifBlank { resolvedLabels[shot.pkg] ?: shot.pkg }
                    ScreenshotThumbTile(
                        shot = shot,
                        index = idx + 1,
                        label = label,
                        onClick = { viewerStartIndex = idx }
                    )
                }
            }
        } else if (hasExits) {
            Spacer(Modifier.height(10.dp))
            Text(
                "Fără screenshot-uri (serviciul FORJA din Accesibilitate era oprit) — doar aplicațiile încercate.",
                style = BodyTiny.copy(color = TextDim)
            )
        }
    }

    val startIdx = viewerStartIndex
    if (startIdx != null && existingTimeline.isNotEmpty()) {
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        FocusRecapViewerDialog(
            shots = existingTimeline,
            summary = summary,
            resolvedLabels = resolvedLabels,
            startIndex = startIdx.coerceIn(0, existingTimeline.lastIndex),
            bottomInset = navBottom,
            onClose = { viewerStartIndex = null }
        )
    }
}

@Composable
private fun ScreenshotThumbTile(
    shot: FocusCaptureEntity,
    index: Int,
    label: String,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val request = remember(shot.file) {
        ImageRequest.Builder(context)
            .data(File(shot.file))
            .size(320, 540)
            .crossfade(true)
            .build()
    }
    Box(
        modifier = Modifier
            .width(108.dp)
            .height(180.dp)
            .clip(ShotShape)
            .background(Surface2)
            .border(1.dp, Color(0x40FFB35C), ShotShape)
            .pressable(onClick)
    ) {
        AsyncImage(
            model = request,
            contentDescription = "$label · ${Fmt.clock(shot.at)}",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        // Badge index sus-stânga (#1, #2, …)
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(6.dp)
                .clip(ChipShape)
                .background(Color(0xE00A0A0B))
                .border(1.dp, Color(0x40FFB35C), ChipShape)
                .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            Text("#$index", style = monoLabel(8, 0.08f).copy(color = EmberHot))
        }
        // Gradient jos + aplicație + oră exactă
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xEB0A0A0B))))
                .padding(start = 7.dp, end = 7.dp, top = 22.dp, bottom = 7.dp)
        ) {
            Text(
                label,
                style = BodyStrong.copy(fontSize = 11.sp, lineHeight = 13.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                Fmt.clock(shot.at),
                style = monoLabel(9, 0.08f).copy(color = TextSecondary)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FocusRecapViewerDialog(
    shots: List<FocusCaptureEntity>,
    summary: FocusRecap.Summary,
    resolvedLabels: Map<String, String>,
    startIndex: Int,
    bottomInset: Dp,
    onClose: () -> Unit
) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = true)
    ) {
        val pager = rememberPagerState(initialPage = startIndex) { shots.size }
        val current = shots[pager.currentPage.coerceIn(0, shots.lastIndex)]
        val currentLabel = current.label.ifBlank { resolvedLabels[current.pkg] ?: current.pkg }
        val group = summary.apps.firstOrNull { it.pkg == current.pkg }
        val ordInApp = (group?.captures?.indexOfFirst { it.id == current.id } ?: -1) + 1
        val totalForApp = group?.exits ?: 1

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            // Bara de sus: închide + contor (separată de imagine, nu acoperă captura)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Surface0)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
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
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Închide",
                        tint = TextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(ChipShape)
                        .background(Surface1)
                        .border(1.dp, Color(0x26FFFFFF), ChipShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        "${pager.currentPage + 1} / ${shots.size}",
                        style = monoLabel(11, 0.10f).copy(color = TextPrimary)
                    )
                }
            }

            // Captura pe tot spațiul rămas, cu swipe și zoom
            HorizontalPager(
                state = pager,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                beyondViewportPageCount = 1,
                key = { shots[it].id }
            ) { page ->
                ZoomableShotPage(shots[page])
            }

            // Bara de jos: separată curat de imagine și de bara de navigare a sistemului
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Surface0)
                    .border(1.dp, Color(0x1AFFFFFF))
                    .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 14.dp + bottomInset)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppMiniIcon(pkg = current.pkg, size = 24.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        currentLabel,
                        style = TitleModule.copy(fontSize = 20.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${Fmt.clock(current.at)} · #$ordInApp/$totalForApp",
                        style = monoLabel(10, 0.08f).copy(color = EmberHot)
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Ieșirea #$ordInApp din $totalForApp · ciupire sau dublă atingere pentru zoom",
                    style = BodyTiny.copy(color = TextSecondary)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ZoomableShotPage(shot: FocusCaptureEntity) {
    var scale by remember(shot.id) { mutableFloatStateOf(1f) }
    var offset by remember(shot.id) { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 5f)
        offset = if (scale > 1f) offset + pan else Offset.Zero
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AsyncImage(
            model = File(shot.file),
            contentDescription = shot.label.ifBlank { shot.pkg },
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(shot.id) {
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

@Composable
private fun AppMiniIcon(pkg: String, size: Dp) {
    val context = LocalContext.current
    val bmp: ImageBitmap? = remember(pkg) {
        try {
            context.packageManager.getApplicationIcon(pkg).toBitmap(width = 72, height = 72).asImageBitmap()
        } catch (_: Exception) { null }
    }
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = null,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(4.dp))
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(4.dp))
                .background(Surface2)
        )
    }
}
