package com.forja.app.feature.inventory

import android.net.Uri
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forja.app.core.designsystem.Accent
import com.forja.app.core.designsystem.Accent2
import com.forja.app.core.designsystem.EmberWarm
import com.forja.app.core.designsystem.Error
import com.forja.app.core.designsystem.LocalReducedMotion
import com.forja.app.core.designsystem.OnAccent
import com.forja.app.core.designsystem.Surface0
import com.forja.app.core.designsystem.Surface1
import com.forja.app.core.designsystem.Surface2
import com.forja.app.core.designsystem.TextDim
import com.forja.app.core.designsystem.TextDim2
import com.forja.app.core.designsystem.TextPrimary
import com.forja.app.core.designsystem.TextSecondary
import com.forja.app.core.designsystem.components.CoachStep
import com.forja.app.core.designsystem.components.ProgressBar
import com.forja.app.core.designsystem.components.StampLabel
import com.forja.app.core.designsystem.components.coachTarget
import com.forja.app.core.inventory.BinTick
import com.forja.app.core.inventory.InvKind
import com.forja.app.core.inventory.InvStage
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Ce poate face omul din S2 (păstrăm parametrii impliciți pentru compatibilitate cu apelurile existente). */
data class RunActions(
    val onClose: () -> Unit = {},
    val onZid: () -> Unit = {},
    val onAsalt: () -> Unit = {},
    val onMusic: () -> Unit = {},
    val onOpenFolders: () -> Unit = {}
)

// ═════════════════════════════ S2 · Analiză Forge Orbital Radar ═════════════════════════════

/** Pașii ghidajului din S2 (≤ 60 de caractere): radarul și descoperirile în timp real. */
internal fun runCoachSteps(kind: InvKind): List<CoachStep> = listOf(
    CoachStep("inv_belt", if (kind == InvKind.Photos) "Analizăm claritatea și grupăm pozele în paralel." else "Citirea și gruparea fișierelor merg în paralel."),
    CoachStep("inv_discoveries", "Dosarele apar pe măsură ce sunt descoperite.")
)

/**
 * S2 (Plan v3 — Forge Orbital Radar + Progressive Discoveries):
 * Zero mascotă, zero jocuri de așteptare în Inventar. Afișează radarul orbital cu fascicul rotativ,
 * pașii tactici, fluxul de miniaturi reale scanate, dosarele descoperite progresiv și bara Collector.
 */
@Composable
fun InventoryRunContent(state: RunUiState, actions: RunActions, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize().background(Surface0)) {
        TopoLines(Modifier.matchParentSize())
        val compact = maxHeight < 750.dp
        TopBottomColumn(
            modifier = Modifier.fillMaxSize(),
            padding = PaddingValues(
                start = 20.dp,
                top = if (compact) 12.dp else 18.dp,
                end = 20.dp,
                bottom = if (compact) 16.dp else 22.dp
            ),
            gap = if (compact) 10.dp else 14.dp,
            top = {
                // Antet: INVENTAR (-4°) · Status · Închide
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StampLabel("INVENTAR", rotationDeg = -4f, appear = false)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            Modifier
                                .clip(R4)
                                .background(if (state.ready) Accent.copy(alpha = 0.28f) else Amber.copy(alpha = 0.14f))
                                .border(1.dp, if (state.ready) Accent2 else Amber.copy(alpha = 0.45f), R4)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                if (state.ready) "GATA DE REVIZIE" else "ANALIZĂ ACTIVĂ",
                                style = mono(9, 0.12f, color = if (state.ready) OnAccent else Amber, bold = true)
                            )
                        }
                        InvIconButton(InvIcons.Close, "Închide", actions.onClose, iconSize = 18.dp)
                    }
                }

                // Forge Orbital Radar
                OrbitalRadarCard(
                    state = state,
                    compact = compact,
                    modifier = Modifier.coachTarget("inv_belt")
                )

                // Stepper 4 pași
                Stepper(stageIndex(state.stage), done = state.ready)

                // Flux miniaturi recente + Dosare descoperite progresiv
                ProgressiveDiscoveries(
                    state = state,
                    compact = compact,
                    modifier = Modifier.coachTarget("inv_discoveries")
                )
            },
            bottom = {
                if (state.ready) {
                    InvPrimaryButton(
                        "Vezi dosarele",
                        actions.onOpenFolders,
                        meta = if (state.folders > 0) "${fmtCount(state.folders)} DOSARE" else null
                    )
                } else {
                    CollectorBar(etaSec = state.etaSec, kind = state.kind)
                }
            }
        )
    }
}

private fun stageIndex(stage: InvStage): Int = when (stage) {
    InvStage.Scanning -> 0
    InvStage.Grouping -> 1
    InvStage.Naming -> 2
    else -> 3
}

private fun stageCaption(stage: InvStage, kind: InvKind): String = when (stage) {
    InvStage.Scanning -> if (kind == InvKind.Photos) "CITIRE PARALELĂ · CLARITATE ȘI METADATE" else "CITIRE DOCUMENTE DIN DOSAR"
    InvStage.Grouping -> "DETECTARE DUBLURI ȘI RAFALE SIMILARE"
    InvStage.Naming -> "STRUCTURARE COLECȚII ȘI DOSARE"
    InvStage.Ready -> "PLANUL ESTE PREGĂTIT"
    else -> "ANALIZĂ ÎN CURS"
}

@Composable
private fun OrbitalRadarCard(state: RunUiState, compact: Boolean, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val shownPct by animateIntAsState(
        state.percent.coerceIn(0, 100),
        if (reduced) snap() else tween(500, easing = FastOutSlowInEasing),
        label = "radarPct"
    )
    val fraction = if (state.ready) 1f else (state.done / state.total.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    val animFrac by animateFloatAsState(fraction, if (reduced) snap() else tween(450), label = "radarFrac")
    val sweepAngle = if (!reduced && !state.ready) {
        rememberInfiniteTransition(label = "radarSweep").animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing)),
            label = "radarDeg"
        )
    } else null

    val radarDiameter = if (compact) 172.dp else 196.dp

    Column(
        modifier
            .fillMaxWidth()
            .clip(R5)
            .background(Surface1)
            .border(1.dp, W09, R5)
            .padding(vertical = if (compact) 12.dp else 16.dp, horizontal = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(Modifier.size(radarDiameter), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val rOuter = size.minDimension * 0.46f
                val rMid = size.minDimension * 0.34f
                val rInner = size.minDimension * 0.22f

                // Inelele orbitale
                drawCircle(W08, rOuter, center, style = Stroke(1.dp.toPx()))
                drawCircle(
                    Accent2.copy(alpha = 0.22f),
                    rMid,
                    center,
                    style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
                )
                drawCircle(W06, rInner, center, style = Stroke(1.dp.toPx()))

                // Axe fine de calibrare (N/S/E/V)
                drawLine(W06, Offset(center.x, center.y - rOuter), Offset(center.x, center.y - rInner), 1.dp.toPx())
                drawLine(W06, Offset(center.x, center.y + rInner), Offset(center.x, center.y + rOuter), 1.dp.toPx())
                drawLine(W06, Offset(center.x - rOuter, center.y), Offset(center.x - rInner, center.y), 1.dp.toPx())
                drawLine(W06, Offset(center.x + rInner, center.y), Offset(center.x + rOuter, center.y), 1.dp.toPx())

                // Fasciculul radar rotativ (oprit în LocalReducedMotion / ready)
                if (sweepAngle != null) {
                    rotate(sweepAngle.value, pivot = center) {
                        drawArc(
                            brush = Brush.sweepGradient(
                                0f to Color.Transparent,
                                0.82f to Color.Transparent,
                                0.96f to Amber.copy(alpha = 0.14f),
                                1f to Amber.copy(alpha = 0.28f),
                                center = center
                            ),
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = true,
                            topLeft = Offset(center.x - rOuter, center.y - rOuter),
                            size = Size(rOuter * 2f, rOuter * 2f)
                        )
                        drawLine(
                            color = Amber.copy(alpha = 0.72f),
                            start = center,
                            end = Offset(center.x + rOuter, center.y),
                            strokeWidth = 1.5.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }

                // Arcul de progres pe orbita exterioară
                val ringColor = if (state.ready) Accent2 else Amber
                val arcSw = 5.dp.toPx()
                drawArc(
                    color = W10,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(center.x - rOuter, center.y - rOuter),
                    size = Size(rOuter * 2f, rOuter * 2f),
                    style = Stroke(arcSw)
                )
                if (animFrac > 0f) {
                    drawArc(
                        color = ringColor,
                        startAngle = -90f,
                        sweepAngle = 360f * animFrac,
                        useCenter = false,
                        topLeft = Offset(center.x - rOuter, center.y - rOuter),
                        size = Size(rOuter * 2f, rOuter * 2f),
                        style = Stroke(arcSw, cap = StrokeCap.Round)
                    )
                }

                // Repere orbitale pentru dosarele descoperite
                val blipAngles = floatArrayOf(-42f, 28f, 118f, 205f, 265f)
                val blipRadii = floatArrayOf(rMid, rMid * 0.82f, rMid, rMid * 0.76f, rMid * 0.92f)
                val activeBlips = if (state.ready) 5 else (state.bins.size.coerceAtLeast(if (state.done > 0) 2 else 0)).coerceAtMost(5)
                for (i in 0 until activeBlips) {
                    val rad = blipAngles[i] * (PI.toFloat() / 180f)
                    val rr = blipRadii[i]
                    val pt = Offset(center.x + rr * cos(rad), center.y + rr * sin(rad))
                    val c = if (i == 2) Error else if (i % 2 == 0) Accent2 else Amber
                    drawCircle(c.copy(alpha = 0.25f), 6.dp.toPx(), pt)
                    drawCircle(c, 3.dp.toPx(), pt)
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    fmtPercent(shownPct),
                    style = hero(if (compact) 40 else 44, if (compact) 38 else 42),
                    modifier = Modifier.semantics { contentDescription = "${state.percent} la sută" }
                )
                if (state.total > 1) {
                    Text(
                        "${fmtCount(state.done.coerceAtMost(state.total))} / ${fmtCount(state.total)}",
                        style = mono(10, 0.08f, color = TextSecondary)
                    )
                }
            }
        }

        Text(
            stageCaption(state.stage, state.kind),
            style = mono(10, 0.12f, color = if (state.ready) Accent2 else Amber, bold = true),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ProgressiveDiscoveries(state: RunUiState, compact: Boolean, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Banda de cadre scanate recent (când avem URI-uri reale)
        if (state.recent.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                state.recent.take(6).forEach { uri ->
                    Box(
                        Modifier
                            .weight(1f)
                            .height(if (compact) 38.dp else 44.dp)
                            .clip(R4)
                            .background(MediaBg)
                            .border(1.dp, W08, R4)
                    ) {
                        InvThumb(uri, "image/*", Modifier.fillMaxSize(), px = 140)
                    }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("DOSARE DESCOPERITE", style = mono(10, 0.14f, color = TextDim, bold = true))
            val totalBins = if (state.folders > 0) state.folders else state.bins.count { it.name != null }
            if (totalBins > 0) {
                Text("${fmtCount(totalBins)} ACTIVE", style = mono(10, 0.1f, color = Accent2, bold = true))
            }
        }

        val namedBins = state.bins.filter { !it.name.isNullOrBlank() }.take(if (compact) 3 else 4)
        if (namedBins.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                namedBins.forEachIndexed { idx, bin ->
                    DiscoveryRow(
                        name = bin.name ?: "Colecție",
                        count = bin.count,
                        accent = if (idx == 0) Accent2 else if (idx == 1) Amber else DocBlue
                    )
                }
            }
        } else {
            // În primele secunde de scanare, înainte de numirea dosarelor
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(R5)
                    .background(Surface1)
                    .border(1.dp, W09, R5)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(InvIcons.Search, null, tint = Amber, modifier = Modifier.size(18.dp))
                    Text(
                        if (state.kind == InvKind.Photos) "Indexăm cadrele și amprentele vizuale…" else "Indexăm documentele din dosar…",
                        style = body(13, color = TextSecondary, line = 17)
                    )
                }
                Text("${fmtCount(state.done)}", style = mono(11, color = TextPrimary, bold = true))
            }
        }
    }
}

@Composable
private fun DiscoveryRow(name: String, count: Int, accent: Color) {
    val reduced = LocalReducedMotion.current
    val shown by animateIntAsState(count.coerceAtLeast(0), if (reduced) snap() else tween(450), label = "discCount")
    Row(
        Modifier
            .fillMaxWidth()
            .clip(R5)
            .background(Surface1)
            .border(1.dp, W09, R5)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                Modifier
                    .size(26.dp)
                    .clip(R4)
                    .background(accent.copy(alpha = 0.16f))
                    .border(1.dp, accent.copy(alpha = 0.45f), R4),
                contentAlignment = Alignment.Center
            ) {
                Icon(InvIcons.Folder, null, tint = accent, modifier = Modifier.size(14.dp))
            }
            Text(name, style = cond(18, 20, color = TextPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (count >= 0) {
            Text(
                "${fmtCount(shown)} FIȘIERE",
                style = mono(10, 0.08f, color = TextSecondary, bold = true)
            )
        }
    }
}

@Composable
private fun CollectorBar(etaSec: Int?, kind: InvKind) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(R5)
            .background(Surface1)
            .border(1.dp, Accent2.copy(alpha = 0.4f), R5)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "CONTINUĂ ÎN FUNDAL",
                style = mono(10, 0.12f, color = Accent2, bold = true)
            )
            Text(
                if (kind == InvKind.Photos) "Poți folosi telefonul normal · nimic nu se șterge automat."
                else "Poți închide ecranul · te anunțăm când dosarele sunt gata.",
                style = body(12, color = TextSecondary, line = 16),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        val eta = fmtMinutes(etaSec)
        if (eta != null) {
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier
                    .clip(R4)
                    .background(Accent.copy(alpha = 0.28f))
                    .border(1.dp, Accent2, R4)
                    .padding(horizontal = 8.dp, vertical = 5.dp)
            ) {
                Text(eta, style = mono(10, 0.08f, color = OnAccent, bold = true))
            }
        }
    }
}

/** Procentul mare + inel tactic (fără mascotă în Inventar) + bara subțire pentru pagina de aplicare. */
@Composable
internal fun PercentRow(percent: Int, fraction: Float, meta: String?, sealed: Boolean = false, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val shown by animateIntAsState(percent.coerceIn(0, 100), if (reduced) snap() else tween(600, easing = FastOutSlowInEasing), label = "pct")
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(56.dp)
                .clip(R5)
                .background(if (sealed) Accent else Surface1)
                .border(1.5.dp, if (sealed) Accent2 else Amber.copy(alpha = 0.55f), R5),
            contentAlignment = Alignment.Center
        ) {
            if (sealed) {
                Icon(InvIcons.CheckBold, null, tint = OnAccent, modifier = Modifier.size(26.dp))
            } else {
                MiniRing(fraction, Modifier.size(34.dp), color = Amber, track = W12)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row {
                Text(fmtPercent(shown), style = hero(52, 48), modifier = Modifier.alignByBaseline().semantics { contentDescription = "$percent la sută" })
                if (meta != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(meta, style = mono(11), modifier = Modifier.alignByBaseline(), maxLines = 1)
                }
            }
            ProgressBar(fraction, height = 6.dp, track = Surface2)
        }
    }
}

// ───────────────────────────── Pașii ─────────────────────────────

private val StepIcons: List<ImageVector> get() = listOf(InvIcons.Search, InvIcons.Layers, InvIcons.Spark, InvIcons.Check)
private val StepLabels = listOf("SCANEZ", "GRUPEZ", "DOSARE", "GATA")

@Composable
internal fun Stepper(active: Int, done: Boolean, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val pulse = if (!reduced && !done) {
        rememberInfiniteTransition(label = "stepPulse").animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "stepPulseT")
    } else null
    val icons = StepIcons
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (i in 0 until 4) {
            val isDone = done || i < active
            val isActive = !done && i == active
            val color = when {
                isActive -> Amber
                isDone -> Accent2
                else -> TextDim2
            }
            Column(
                Modifier.weight(1f).semantics(mergeDescendants = true) {
                    contentDescription = StepLabels[i] + if (isActive) ", în lucru" else if (isDone) ", gata" else ""
                },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    Modifier
                        .size(34.dp)
                        .pulseRing(isActive && pulse != null, { pulse?.value ?: 0f }, radius = 17.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                isActive -> Amber.copy(alpha = 0.14f)
                                isDone -> Accent.copy(alpha = 0.35f)
                                else -> Color.Transparent
                            }
                        )
                        .border(1.dp, if (isActive) Amber else if (isDone) Accent2 else Rule, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icons[i], null, tint = color, modifier = Modifier.size(17.dp))
                }
                Text(StepLabels[i], style = mono(9, 0.14f, color = color, bold = true), maxLines = 1)
            }
        }
    }
}

// ═════════════════════════════ Banda de sortare (Aplicare) ═════════════════════════════

private const val PERIOD_MS = 5400L
private const val SLOTS = 6
private const val STAGGER_MS = PERIOD_MS / SLOTS
private val BeltEase = CubicBezierEasing(0.45f, 0.05f, 0.35f, 1f)
private val SlotBin = intArrayOf(0, 1, 2, 0, 3, 1)

private const val BELT_H = 232f
private const val LINE_Y = 52f
private const val THUMB = 56f
private const val BIN_ICON_W = 58f
private const val BIN_ICON_H = 44f
private const val BIN_NAME_SP = 14
private const val BIN_NAME_H = 34f
private const val BIN_COUNT_H = 12f
private const val BIN_PAD = 10f
private const val BIN_GAP = 8f
private const val BIN_BOTTOM = 12f
private val PARKED = floatArrayOf(0.2f, 0.5f, 0.8f)

private const val FOLDER_PATH = "M2 8a3 3 0 0 1 3-3h14l4 4h30a3 3 0 0 1 3 3v27a3 3 0 0 1-3 3H5a3 3 0 0 1-3-3z"

@Composable
internal fun SortingBelt(
    recent: List<Uri>,
    bins: List<BinTick>,
    modifier: Modifier = Modifier,
    animate: Boolean = true,
    sealed: Boolean = false
) {
    val reduced = LocalReducedMotion.current
    val moving = animate && !reduced
    val shown = remember(bins) {
        val top = bins.take(4)
        if (top.isEmpty()) List(4) { BinTick(null, -1) } else top
    }
    val clock = remember { mutableLongStateOf(0L) }
    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        val t0 = withFrameMillis { it } - clock.longValue
        while (true) withFrameMillis { clock.longValue = it - t0 }
    }
    val density = LocalDensity.current
    val nameH = with(density) { maxOf(BIN_NAME_H.dp, BIN_NAME_SP.sp.toDp() * (BIN_NAME_H / BIN_NAME_SP)) }
    val countH = with(density) { maxOf(BIN_COUNT_H.dp, 12.sp.toDp()) }
    val iconCenterY = BELT_H - BIN_BOTTOM - (BIN_ICON_H + 4f + nameH.value + 4f + countH.value) + BIN_ICON_H / 2f
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(BELT_H.dp)
            .clip(R5)
            .background(Surface1)
            .border(1.dp, W06, R5)
            .semantics { contentDescription = "Banda de sortare" }
    ) {
        val w = maxWidth.value
        val binW = (w - 2 * BIN_PAD - 3 * BIN_GAP) / 4f
        val binCount = shown.size
        fun binCenter(b: Int): Float {
            val offset = (4 - binCount) * (binW + BIN_GAP) / 2f
            return BIN_PAD + offset + b * (binW + BIN_GAP) + binW / 2f
        }
        Canvas(Modifier.fillMaxWidth().height(1.dp).offset(y = LINE_Y.dp)) {
            drawLine(
                Accent2.copy(alpha = 0.35f), Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
            )
        }
        if (moving) {
            for (slot in 0 until SLOTS) {
                val target = SlotBin[slot].coerceAtMost(binCount - 1)
                val cycle by remember(slot) {
                    derivedStateOf {
                        val t = clock.longValue - slot * STAGGER_MS
                        if (t < 0) -1L else t / PERIOD_MS
                    }
                }
                val uri = if (recent.isEmpty() || cycle < 0) null else recent[((cycle * SLOTS + slot) % recent.size).toInt()]
                val endX = binCenter(target) - THUMB / 2f
                Box(
                    Modifier
                        .size(THUMB.dp)
                        .graphicsLayer {
                            val t = clock.longValue - slot * STAGGER_MS
                            if (t < 0) {
                                alpha = 0f
                                return@graphicsLayer
                            }
                            val p = (t % PERIOD_MS) / PERIOD_MS.toFloat()
                            val f = beltFrame(p)
                            val startX = -60f
                            translationX = (startX + (endX - startX) * f.x).dp.toPx()
                            translationY = (24f + (iconCenterY - LINE_Y) * f.fall + 8f * f.sink).dp.toPx()
                            scaleX = f.scale
                            scaleY = f.scale
                            alpha = f.alpha
                        }
                        .clip(R4)
                ) { BeltThumb(uri) }
            }
        } else if (animate) {
            PARKED.forEachIndexed { i, f ->
                Box(
                    Modifier
                        .offset(x = (w * f - THUMB / 2f).dp, y = 24.dp)
                        .size(THUMB.dp)
                        .graphicsLayer { alpha = if (i == 0) 0.55f else 1f }
                        .clip(R4)
                ) { BeltThumb(if (recent.isEmpty()) null else recent[i % recent.size]) }
            }
        }
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(start = BIN_PAD.dp, end = BIN_PAD.dp, bottom = BIN_BOTTOM.dp),
            horizontalArrangement = Arrangement.spacedBy(BIN_GAP.dp)
        ) {
            shown.forEachIndexed { b, bin ->
                Bin(
                    bin = bin,
                    width = binW.dp,
                    nameH = nameH,
                    countH = countH,
                    sealed = sealed,
                    sealDelay = b * 90,
                    bump = { if (moving) binBump(clock.longValue, b, binCount) else 0f }
                )
            }
        }
    }
}

@Composable
private fun BeltThumb(uri: Uri?) {
    if (uri != null) {
        InvThumb(uri, "image/*", Modifier.fillMaxSize(), px = 160)
    } else {
        Box(Modifier.fillMaxSize().background(Surface2), contentAlignment = Alignment.Center) {
            Icon(InvIcons.Image, null, tint = TextDim2, modifier = Modifier.size(20.dp))
        }
    }
}

private class BeltFrame(val x: Float, val fall: Float, val sink: Float, val scale: Float, val alpha: Float)

private fun beltFrame(p: Float): BeltFrame {
    fun seg(from: Float, to: Float) = BeltEase.transform(((p - from) / (to - from)).coerceIn(0f, 1f))
    val x = seg(0f, 0.55f)
    val fall = if (p < 0.55f) 0f else seg(0.55f, 0.82f)
    val sink = if (p < 0.82f) 0f else seg(0.82f, 1f)
    val scale = when {
        p < 0.55f -> 1f
        p < 0.82f -> 1f - 0.58f * fall
        else -> 0.42f - 0.12f * sink
    }
    val alpha = when {
        p < 0.08f -> seg(0f, 0.08f)
        p < 0.82f -> 1f
        else -> 1f - sink
    }
    return BeltFrame(x, fall, sink, scale, alpha)
}

private fun binBump(clock: Long, b: Int, binCount: Int): Float {
    var best = 0f
    for (slot in 0 until SLOTS) {
        if (SlotBin[slot].coerceAtMost(binCount - 1) != b) continue
        val t = clock - slot * STAGGER_MS
        if (t < 0) continue
        val p = (t % PERIOD_MS) / PERIOD_MS.toFloat()
        val d = p - 0.8f
        if (d in 0f..0.12f) best = maxOf(best, sin(PI.toFloat() * d / 0.12f))
    }
    return best
}

@Composable
private fun Bin(bin: BinTick, width: Dp, nameH: Dp, countH: Dp, sealed: Boolean, sealDelay: Int, bump: () -> Float) {
    val named = bin.name != null
    val reduced = LocalReducedMotion.current
    val count by animateIntAsState(bin.count.coerceAtLeast(0), if (reduced) snap() else tween(600), label = "binCount")
    Column(
        Modifier
            .width(width)
            .semantics(mergeDescendants = true) {
                contentDescription = (bin.name ?: "Dosar fără nume") + if (bin.count >= 0) ", ${bin.count}" else ""
            },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .size(width = BIN_ICON_W.dp, height = BIN_ICON_H.dp)
                .graphicsLayer {
                    val s = 1f + 0.07f * bump()
                    scaleX = s; scaleY = s
                }
                .drawWithCache {
                    val m = Matrix().apply { scale(size.width / BIN_ICON_W, size.height / BIN_ICON_H) }
                    val path = PathParser().parsePathString(FOLDER_PATH).toPath().apply { transform(m) }
                    val stroke = if (named) Stroke(1.5.dp.toPx())
                    else Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
                    onDrawBehind {
                        if (named) drawPath(path, Accent.copy(alpha = 0.35f))
                        drawPath(path, if (named) Accent2 else TextDim2, style = stroke)
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            SealBadge(sealed, sealDelay)
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(nameH), contentAlignment = Alignment.TopCenter) {
            Text(
                bin.name?.let(::binLabel) ?: "…",
                style = cond(BIN_NAME_SP, BIN_NAME_SP + 1),
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.height(countH), contentAlignment = Alignment.Center) {
            if (bin.count >= 0) Text(fmtCount(count), style = mono(10), maxLines = 1)
        }
    }
}

internal fun binLabel(name: String): String {
    val i = name.indexOf(" · ")
    return if (i <= 0 || i + 3 >= name.length) name else name.substring(0, i) + "\n" + name.substring(i + 3)
}

@Composable
private fun SealBadge(sealed: Boolean, delayMs: Int) {
    com.forja.app.core.designsystem.components.PopIn(visible = sealed, delayMs = delayMs.toLong()) {
        if (sealed) {
            Box(Modifier.padding(top = 6.dp).size(18.dp).clip(CircleShape).background(Accent2), contentAlignment = Alignment.Center) {
                Icon(InvIcons.CheckBold, null, tint = Surface0, modifier = Modifier.size(11.dp))
            }
        }
    }
}

// ═════════════════════════════ Aplicarea (progres) ═════════════════════════════

@Composable
fun InventoryApplyContent(
    state: ApplyUiState,
    modifier: Modifier = Modifier,
    sealed: Boolean = false,
    onRetry: () -> Unit = {},
    onBack: () -> Unit = {}
) {
    val stuck = state.waiting && state.stuck && !sealed
    TopBottomColumn(
        modifier = modifier.fillMaxSize().background(Surface0),
        padding = PaddingValues(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 24.dp),
        top = {
            Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                StampLabel("INVENTAR", rotationDeg = -4f, appear = false)
            }
            SortingBelt(recent = state.recent, bins = state.bins, animate = !sealed && !state.waiting, sealed = sealed)
            PercentRow(
                percent = if (sealed) 100 else state.percent,
                fraction = if (sealed) 1f else state.done / state.total.coerceAtLeast(1).toFloat(),
                meta = if (state.total > 0) "${fmtCount(state.done)} / ${fmtCount(state.total)}" else null,
                sealed = sealed
            )
        },
        bottom = {
            Text(
                when {
                    stuck -> ApplyCopy.NOT_SHOWN
                    state.waiting -> ApplyCopy.WAITING
                    state.kind == InvKind.Photos -> "MUT POZELE ÎN DOSARE"
                    else -> "MUT FIȘIERELE ÎN DOSARE"
                },
                style = mono(11, 0.08f, color = TextDim),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            if (stuck) {
                InvPrimaryButton(ApplyCopy.RETRY, onRetry)
                InvOutlineButton(ApplyCopy.BACK, onBack)
            }
        }
    )
}
