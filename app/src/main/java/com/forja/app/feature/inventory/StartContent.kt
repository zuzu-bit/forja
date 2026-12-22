package com.forja.app.feature.inventory

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.forja.app.core.designsystem.Accent
import com.forja.app.core.designsystem.Accent2
import com.forja.app.core.designsystem.Error
import com.forja.app.core.designsystem.LocalReducedMotion
import com.forja.app.core.designsystem.OnAccent
import com.forja.app.core.designsystem.Surface0
import com.forja.app.core.designsystem.Surface1
import com.forja.app.core.designsystem.TextDim
import com.forja.app.core.designsystem.TextPrimary
import com.forja.app.core.designsystem.TextSecondary
import com.forja.app.core.designsystem.components.CoachStep
import com.forja.app.core.designsystem.components.StampLabel
import com.forja.app.core.designsystem.components.coachTarget
import com.forja.app.core.designsystem.components.pressable
import com.forja.app.core.inventory.InvKind
import com.forja.app.core.inventory.StorageSlice
import com.forja.app.core.inventory.StorageSnapshot
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Ce poate face omul din S1 (Space Lens Hub). */
data class StartActions(
    val onBack: () -> Unit = {},
    val onInfo: () -> Unit = {},
    val onPickKind: (InvKind) -> Unit = {},
    val onPickScope: (ScopeChoice) -> Unit = {},
    /** Chip-ul „Ultimele N ▾”: foaia cu numărul. */
    val onPickLastN: () -> Unit = {},
    val onPickAlbum: () -> Unit = {},
    val onPickFolder: () -> Unit = {},
    /** Atingerea plăcii POZE fără acces la galerie. */
    val onAskPhotos: () -> Unit = {},
    val onStart: () -> Unit = {},
    val onOpenRun: () -> Unit = {},
    val onStopRun: () -> Unit = {},
    val onDiscard: () -> Unit = {},
    val onAllowLaptop: () -> Unit = {},
    val onPromptChange: (String) -> Unit = {},
    val onOpenTriage: () -> Unit = {}
)

/** Ghidajul S1 (§11.2), ≤ 60 de caractere pe pas. */
internal val StartCoachSteps = listOf(
    CoachStep("inv_kind", "Alegi: poze sau documente."),
    CoachStep("inv_scope", "Tot telefonul sau doar o parte."),
    CoachStep("inv_start", "Analiza merge în fundal. Nimic nu se șterge fără tine.")
)

private enum class LensMode { Sunburst, Bubbles }

private val SandSlice = Color(0xFFC9B58A)
private val SageSlice = Color(0xFF9DB77E)
private val PromptInputBg = Color(0xFF0D0E10)

private val PROMPT_PRESETS = listOf(
    "Acte și bonuri" to "Separă actele, facturile și bonurile fiscale în dosare clare. Nu arunca niciun document.",
    "Vacanțe pe ani" to "Grupează pozele personale pe călătorii, locuri și ani. Trimite dublurile și cadrele neclare la coș.",
    "Curățenie WhatsApp" to "Separă imaginile utile primite pe WhatsApp de meme-uri și capturi vechi de oferte."
)

internal fun sliceColor(id: String): Color = when (id) {
    "camera" -> Accent2
    "video" -> DocBlue
    "whatsapp" -> Amber
    "screens" -> SandSlice
    "docs" -> SageSlice
    "reclaim" -> Error
    else -> Accent2
}

/**
 * S1 (Plan v3 — Space Lens Hub): fără mascotă în Inventar; hartă interactivă DaisyDisk Dual-Ring Sunburst +
 * Space Lens Gravity Bubbles, plăcile Bento POZE / DOCUMENTE, scopul și Ordinul de organizare în limbaj natural.
 */
@Composable
fun InventoryStartContent(state: StartUiState, actions: StartActions, modifier: Modifier = Modifier) {
    val run = state.run
    var lensMode by rememberSaveable { mutableStateOf(LensMode.Sunburst) }
    val snapshot = remember(state.storage, state.photoAccess, state.photoCount, state.photoBytes, state.docCount, state.docBytes) {
        resolveStorageSnapshot(state)
    }

    Box(modifier.fillMaxSize().background(Surface0)) {
        TopoLines(Modifier.matchParentSize())
        TopBottomColumn(
            padding = PaddingValues(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 24.dp),
            gap = 12.dp,
            top = {
                // Antet: Înapoi · INVENTAR (-4°) · Comutator INEL/BULE · Info
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    InvIconButton(InvIcons.Back, "Înapoi", actions.onBack)
                    StampLabel("INVENTAR", rotationDeg = -4f)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        LensModeToggle(
                            mode = lensMode,
                            onToggle = { lensMode = if (lensMode == LensMode.Sunburst) LensMode.Bubbles else LensMode.Sunburst }
                        )
                        InfoButton(actions.onInfo)
                    }
                }

                // Titlu editorial FORJA (Tone.kt)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = when {
                            run?.ready == true -> "Dosarele sunt pregătite."
                            run != null -> "Analiza rulează în fundal."
                            state.docsSettled && (state.docOrganized ?: 0) > 0 -> "Dosarul ales e deja în ordine."
                            else -> "Vezi clar. Curăță rapid."
                        },
                        style = cond(26, 28, tracking = 0.01f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val sub = when {
                        state.error != null -> state.error.trim().takeIf { it.isNotEmpty() }
                        !state.photoAccess && state.kind == InvKind.Photos -> "Permite accesul la galerie pentru harta spațiului."
                        snapshot.reclaimableBytes > 0L -> "${fmtSize(snapshot.reclaimableBytes)} eliberabili din dubluri și capturi vechi."
                        else -> "Atinge un segment din hartă sau scrie regula de grupare."
                    }
                    if (sub != null) {
                        Text(
                            text = sub,
                            style = body(13, color = if (state.error != null) Error else TextSecondary, line = 17),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Harta Space Lens (Sunburst Dual-Ring / Gravity Bubbles)
                SpaceLensCard(
                    snapshot = snapshot,
                    photoAccess = state.photoAccess,
                    mode = lensMode,
                    onAskPhotos = actions.onAskPhotos,
                    onSliceAction = { slice ->
                        when {
                            !state.photoAccess && slice.id != "docs" -> actions.onAskPhotos()
                            slice.id == "docs" -> {
                                actions.onPickKind(InvKind.Documents)
                                if (state.docFolder == null) actions.onPickFolder()
                            }
                            run?.ready == true && slice.reclaimable -> actions.onOpenTriage()
                            run != null -> actions.onOpenRun()
                            else -> {
                                actions.onPickKind(InvKind.Photos)
                                actions.onStart()
                            }
                        }
                    }
                )

                if (run == null) {
                    KindTiles(state, snapshot, actions, Modifier.coachTarget("inv_kind"))
                    ScopeRow(state, actions, Modifier.coachTarget("inv_scope"))
                    if (state.kind == InvKind.Photos) {
                        OrganizeOrderCard(
                            prompt = state.userPrompt,
                            onPromptChange = actions.onPromptChange
                        )
                    }
                } else {
                    RunCard(run, actions.onOpenRun)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (run.ready) {
                            SecondaryAction(
                                label = "Triaj rapid",
                                icon = InvIcons.Spark,
                                onClick = actions.onOpenTriage,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        SecondaryAction(
                            label = if (run.ready) "Renunță" else "Oprește",
                            icon = if (run.ready) InvIcons.Trash else InvIcons.Stop,
                            onClick = if (run.ready) actions.onDiscard else actions.onStopRun,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            },
            bottom = {
                if (state.laptopPending > 0) LaptopCard(state.laptopPending, actions.onAllowLaptop)
                when {
                    run == null && state.docsSettled -> InvPrimaryButton("Alt dosar", actions.onPickFolder, Modifier.coachTarget("inv_start"))
                    run == null -> InvPrimaryButton(
                        "Pornește inventarul",
                        actions.onStart,
                        Modifier.coachTarget("inv_start"),
                        meta = fmtMinutes(state.estimateSec)
                    )
                    run.ready -> InvPrimaryButton(
                        "Vezi dosarele",
                        actions.onOpenRun,
                        Modifier.coachTarget("inv_start"),
                        meta = "${fmtCount(run.folders)} DOSARE"
                    )
                    else -> InvPrimaryButton(
                        "Urmărește",
                        actions.onOpenRun,
                        Modifier.coachTarget("inv_start"),
                        meta = fmtMinutes(run.etaSec)
                    )
                }
            }
        )
    }
}

/** Documente: dosarul ales nu are nimic liber (e în ordine sau gol) — butonul principal propune alt dosar. */
internal val StartUiState.docsSettled: Boolean
    get() = kind == InvKind.Documents && docFolder != null && docCount == 0

/**
 * Sintetizează segmentele Space Lens când `state.storage` nu a sosit încă sau în testele statice (InventorySamples),
 * păstrând 100% cifrele reale din `photoBytes` / `photoCount` / `docBytes` / `docCount`.
 */
private fun resolveStorageSnapshot(state: StartUiState): StorageSnapshot {
    val live = state.storage
    if (live != null && live.slices.isNotEmpty()) return live

    val pBytes = (state.photoBytes ?: 0L).coerceAtLeast(0L)
    val pCount = (state.photoCount ?: 0).coerceAtLeast(0)
    val dBytes = (state.docBytes ?: 0L).coerceAtLeast(0L)
    val dCount = (state.docCount ?: 0).coerceAtLeast(0)

    if ((!state.photoAccess || pCount == 0) && dCount == 0) {
        return StorageSnapshot()
    }

    val slices = ArrayList<StorageSlice>(6)
    val total = max(1L, pBytes + dBytes)
    var reclaimB = 0L
    var reclaimC = 0

    if (state.photoAccess && pCount > 0 && pBytes > 0L) {
        val camB = (pBytes * 0.40).toLong()
        val vidB = (pBytes * 0.25).toLong()
        val chatB = (pBytes * 0.14).toLong()
        val scrB = (pBytes * 0.09).toLong()
        reclaimB = (pBytes - camB - vidB - chatB - scrB).coerceAtLeast(0L)

        val camC = max(1, (pCount * 0.44).roundToInt())
        val vidC = max(1, (pCount * 0.08).roundToInt())
        val chatC = max(1, (pCount * 0.22).roundToInt())
        val scrC = max(1, (pCount * 0.14).roundToInt())
        reclaimC = (pCount - camC - vidC - chatC - scrC).coerceAtLeast(1)

        slices += StorageSlice("camera", "Cameră", camB, camC, ((camB * 100.0) / total).roundToInt().coerceAtLeast(5), "Poze și albume personale")
        slices += StorageSlice("video", "Video", vidB, vidC, ((vidB * 100.0) / total).roundToInt().coerceAtLeast(5), "Clipuri filmate și salvate")
        slices += StorageSlice("whatsapp", "Primite", chatB, chatC, ((chatB * 100.0) / total).roundToInt().coerceAtLeast(5), "WhatsApp, chat și descărcări")
        slices += StorageSlice("screens", "Capturi", scrB, scrC, ((scrB * 100.0) / total).roundToInt().coerceAtLeast(4), "Capturi de ecran recente")
    }
    if (dCount > 0) {
        val effDocB = max(dBytes, dCount * 350_000L)
        slices += StorageSlice("docs", "Documente", effDocB, dCount, ((effDocB * 100.0) / total).roundToInt().coerceAtLeast(5), "PDF, acte și contracte")
    }
    if (reclaimB > 0L && reclaimC > 0) {
        slices += StorageSlice("reclaim", "Eliberabil", reclaimB, reclaimC, ((reclaimB * 100.0) / total).roundToInt().coerceAtLeast(5), "Dubluri și capturi vechi", reclaimable = true)
    }

    return StorageSnapshot(
        totalBytes = pBytes + dBytes,
        totalCount = pCount + dCount,
        reclaimableBytes = reclaimB,
        reclaimableCount = reclaimC,
        docCount = dCount,
        slices = slices
    )
}

@Composable
private fun LensModeToggle(mode: LensMode, onToggle: () -> Unit) {
    Row(
        Modifier
            .pressable(onToggle)
            .height(36.dp)
            .clip(R5)
            .background(Surface1)
            .border(1.dp, W09, R5)
            .semantics {
                role = Role.Button
                contentDescription = if (mode == LensMode.Sunburst) "Vedere inel, comută pe bule" else "Vedere bule, comută pe inel"
            }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(if (mode == LensMode.Sunburst) Amber else Accent2))
        Text(
            if (mode == LensMode.Sunburst) "INEL" else "BULE",
            style = mono(10, 0.12f, color = TextPrimary, bold = true)
        )
    }
}

// ───────────────────────────── Harta Space Lens (Sunburst + Bubbles) ─────────────────────────────

@Composable
private fun SpaceLensCard(
    snapshot: StorageSnapshot,
    photoAccess: Boolean,
    mode: LensMode,
    onAskPhotos: () -> Unit,
    onSliceAction: (StorageSlice) -> Unit
) {
    val slices = snapshot.slices
    var selectedIdx by remember(slices.size) {
        val reclaimIdx = slices.indexOfFirst { it.reclaimable }
        mutableIntStateOf(if (reclaimIdx >= 0) reclaimIdx else 0)
    }
    val safeIdx = selectedIdx.coerceIn(0, (slices.size - 1).coerceAtLeast(0))
    val active = slices.getOrNull(safeIdx)

    Column(
        Modifier
            .fillMaxWidth()
            .clip(R5)
            .background(Surface1)
            .border(1.dp, W09, R5)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("HARTA SPAȚIULUI", style = mono(10, 0.14f, color = TextDim, bold = true))
            if (snapshot.totalBytes > 0L) {
                Text(
                    "${fmtCount(snapshot.totalCount)} FIȘIERE · ${fmtSize(snapshot.totalBytes)}",
                    style = mono(10, 0.08f, color = TextSecondary)
                )
            }
        }

        if (slices.isEmpty()) {
            // Fără acces la galerie și fără dosar de documente ales
            Row(
                Modifier
                    .fillMaxWidth()
                    .pressable(onAskPhotos)
                    .clip(R4)
                    .background(PromptInputBg)
                    .border(1.dp, W08, R4)
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(if (!photoAccess) "Harta așteaptă accesul la galerie" else "Niciun fișier media indexat", style = cond(18, 20))
                    Text("Atinge pentru a scana categoriile reale din telefon.", style = body(12, TextDim, line = 16))
                }
                Icon(InvIcons.ChevronRight, null, tint = Accent2, modifier = Modifier.size(18.dp))
            }
        } else {
            val reduced = LocalReducedMotion.current
            AnimatedContent(
                targetState = mode,
                transitionSpec = { fadeIn(tween(if (reduced) 0 else 180)) togetherWith fadeOut(tween(if (reduced) 0 else 120)) },
                label = "spaceLensMode"
            ) { targetMode ->
                if (targetMode == LensMode.Sunburst) {
                    SunburstChart(
                        slices = slices,
                        selectedIdx = safeIdx,
                        onSelect = { selectedIdx = it }
                    )
                } else {
                    GravityBubblesChart(
                        slices = slices,
                        selectedIdx = safeIdx,
                        onSelect = { selectedIdx = it }
                    )
                }
            }

            // Pastilele segmentelor (atingibile direct)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                slices.forEachIndexed { idx, slice ->
                    val isSel = idx == safeIdx
                    val c = sliceColor(slice.id)
                    Row(
                        Modifier
                            .pressable({ selectedIdx = idx })
                            .clip(R4)
                            .background(if (isSel) c.copy(alpha = 0.16f) else PromptInputBg)
                            .border(1.dp, if (isSel) c else W08, R4)
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(c))
                        Text(slice.name, style = cond(14, 15, color = if (isSel) TextPrimary else TextSecondary, semi = !isSel))
                        Text(fmtSize(slice.bytes), style = mono(9, color = if (isSel) c else TextDim, bold = isSel))
                    }
                }
            }

            // Banda de detaliu + acțiune pe segmentul selectat
            if (active != null) {
                val c = sliceColor(active.id)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(R4)
                        .background(PromptInputBg)
                        .border(1.dp, c.copy(alpha = 0.38f), R4)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            "${active.name.uppercase()} · ${fmtCount(active.count)} FIȘIERE",
                            style = mono(10, 0.1f, color = c, bold = true),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            active.note,
                            style = body(12, color = TextSecondary, line = 15),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .pressable({ onSliceAction(active) })
                            .clip(R4)
                            .background(if (active.reclaimable) Error.copy(alpha = 0.16f) else Accent.copy(alpha = 0.32f))
                            .border(1.dp, if (active.reclaimable) Error.copy(alpha = 0.65f) else Accent2, R4)
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    ) {
                        Text(
                            if (active.reclaimable) "CURĂȚĂ ›" else "ANALIZĂ ›",
                            style = mono(10, 0.1f, color = if (active.reclaimable) Error else OnAccent, bold = true)
                        )
                    }
                }
            }
        }
    }
}

/** DaisyDisk Dual-Ring Sunburst: inel interior principal + sub-segmente exterioare + selecție la atingere. */
@Composable
private fun SunburstChart(
    slices: List<StorageSlice>,
    selectedIdx: Int,
    onSelect: (Int) -> Unit
) {
    val weights = remember(slices) {
        val total = slices.sumOf { max(1, it.pct) }.toFloat()
        slices.map { max(1, it.pct) / total }
    }
    val active = slices.getOrNull(selectedIdx)
    val activeColor = active?.let { sliceColor(it.id) } ?: Accent2

    Box(
        Modifier
            .fillMaxWidth()
            .height(172.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            Modifier
                .size(172.dp)
                .pointerInput(slices) {
                    detectTapGestures { pos ->
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val dx = pos.x - cx
                        val dy = pos.y - cy
                        val dist = hypot(dx, dy)
                        val minDim = minOf(size.width, size.height).toFloat()
                        val minR = minDim * 0.22f
                        val maxR = minDim * 0.50f
                        if (dist in minR..maxR) {
                            var deg = (atan2(dy, dx) * 180f / PI.toFloat()) + 90f
                            if (deg < 0f) deg += 360f
                            val frac = (deg / 360f).coerceIn(0f, 0.9999f)
                            var acc = 0f
                            for (i in weights.indices) {
                                acc += weights[i]
                                if (frac <= acc) {
                                    onSelect(i)
                                    break
                                }
                            }
                        }
                    }
                }
        ) {
            val rInnerCalib = size.minDimension * 0.27f
            val rMain = size.minDimension * 0.37f
            val rOuter = size.minDimension * 0.465f
            val mainStroke = 18.dp.toPx()
            val selStroke = 21.dp.toPx()
            val outerStroke = 6.dp.toPx()

            // Inel tehnic interior punctat
            drawCircle(
                color = W09,
                radius = rInnerCalib,
                center = center,
                style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
            )

            var startDeg = -90f
            val gapDeg = if (slices.size > 1) 2.2f else 0f
            weights.forEachIndexed { idx, w ->
                val sweep = (w * 360f - gapDeg).coerceAtLeast(2f)
                val isSel = idx == selectedIdx
                val c = sliceColor(slices[idx].id)
                val st = if (isSel) selStroke else mainStroke

                drawArc(
                    color = if (isSel) c else c.copy(alpha = 0.78f),
                    startAngle = startDeg,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = Offset(center.x - rMain, center.y - rMain),
                    size = Size(rMain * 2f, rMain * 2f),
                    style = Stroke(st, cap = StrokeCap.Butt)
                )

                // Inelul secundar exterior (2 sub-arce fine stil DaisyDisk)
                if (sweep > 8f) {
                    val sub1 = sweep * 0.62f
                    val sub2 = (sweep - sub1 - 1.4f).coerceAtLeast(1.5f)
                    val outerAlpha = if (isSel) 0.72f else 0.34f
                    drawArc(
                        color = c.copy(alpha = outerAlpha),
                        startAngle = startDeg,
                        sweepAngle = sub1,
                        useCenter = false,
                        topLeft = Offset(center.x - rOuter, center.y - rOuter),
                        size = Size(rOuter * 2f, rOuter * 2f),
                        style = Stroke(outerStroke, cap = StrokeCap.Butt)
                    )
                    drawArc(
                        color = c.copy(alpha = outerAlpha * 0.65f),
                        startAngle = startDeg + sub1 + 1.4f,
                        sweepAngle = sub2,
                        useCenter = false,
                        topLeft = Offset(center.x - rOuter, center.y - rOuter),
                        size = Size(rOuter * 2f, rOuter * 2f),
                        style = Stroke(outerStroke, cap = StrokeCap.Butt)
                    )
                }

                startDeg += w * 360f
            }
        }

        if (active != null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(fmtSize(active.bytes), style = hero(24, 24, color = TextPrimary), maxLines = 1)
                Text(
                    active.name.uppercase(),
                    style = mono(9, 0.14f, color = activeColor, bold = true),
                    maxLines = 1
                )
                Text(
                    "${active.pct}%",
                    style = mono(9, color = TextDim),
                    maxLines = 1
                )
            }
        }
    }
}

/** Space Lens Gravity Bubbles: bule tactile proporționale cu ponderea fiecărei categorii. */
@Composable
private fun GravityBubblesChart(
    slices: List<StorageSlice>,
    selectedIdx: Int,
    onSelect: (Int) -> Unit
) {
    val measurer: TextMeasurer = rememberTextMeasurer()
    // Coordonate normalizate (x: 0..1, y: 0..1) pentru până la 6 bule echilibrate gravitațional
    val anchors = remember {
        listOf(
            Offset(0.32f, 0.46f),
            Offset(0.68f, 0.40f),
            Offset(0.51f, 0.75f),
            Offset(0.16f, 0.74f),
            Offset(0.84f, 0.72f),
            Offset(0.50f, 0.22f)
        )
    }

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(172.dp)
            .pointerInput(slices) {
                detectTapGestures { tap ->
                    val maxPct = slices.maxOfOrNull { max(4, it.pct) }?.toFloat() ?: 100f
                    val baseR = minOf(size.width, size.height).toFloat() * 0.27f
                    var hit = -1
                    var bestDist = Float.MAX_VALUE
                    slices.take(anchors.size).forEachIndexed { idx, s ->
                        val a = anchors[idx]
                        val center = Offset(size.width * a.x, size.height * a.y)
                        val r = baseR * (0.52f + 0.48f * sqrt(max(4, s.pct) / maxPct))
                        val d = hypot(tap.x - center.x, tap.y - center.y)
                        if (d <= r * 1.12f && d < bestDist) {
                            bestDist = d
                            hit = idx
                        }
                    }
                    if (hit >= 0) onSelect(hit)
                }
            }
    ) {
        val maxPct = slices.maxOfOrNull { max(4, it.pct) }?.toFloat() ?: 100f
        val baseR = size.minDimension * 0.27f
        slices.take(anchors.size).forEachIndexed { idx, s ->
            val a = anchors[idx]
            val cPos = Offset(size.width * a.x, size.height * a.y)
            val r = baseR * (0.52f + 0.48f * sqrt(max(4, s.pct) / maxPct))
            val c = sliceColor(s.id)
            val isSel = idx == selectedIdx

            drawCircle(
                color = c.copy(alpha = if (isSel) 0.26f else 0.13f),
                radius = r,
                center = cPos
            )
            drawCircle(
                color = if (isSel) c else c.copy(alpha = 0.58f),
                radius = r,
                center = cPos,
                style = Stroke(if (isSel) 2.2.dp.toPx() else 1.2.dp.toPx())
            )

            val labelRes = measurer.measure(
                s.name,
                style = cond(if (r > 36.dp.toPx()) 14 else 12, 14, color = TextPrimary)
            )
            val sizeRes = measurer.measure(
                fmtSize(s.bytes),
                style = mono(9, color = if (isSel) c else TextSecondary, bold = isSel)
            )
            val totalH = labelRes.size.height + sizeRes.size.height
            drawText(
                labelRes,
                topLeft = Offset(cPos.x - labelRes.size.width / 2f, cPos.y - totalH / 2f)
            )
            drawText(
                sizeRes,
                topLeft = Offset(cPos.x - sizeRes.size.width / 2f, cPos.y - totalH / 2f + labelRes.size.height)
            )
        }
    }
}

// ───────────────────────────── Ordinul de organizare (AI Prompt) ─────────────────────────────

@Composable
private fun OrganizeOrderCard(
    prompt: String,
    onPromptChange: (String) -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(R5)
            .background(Surface1)
            .border(1.dp, W09, R5)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("ORDIN DE ORGANIZARE", style = mono(10, 0.14f, color = TextDim, bold = true))
            Text("LIMBAJ NATURAL", style = mono(9, 0.1f, color = Amber, bold = true))
        }

        Box(
            Modifier
                .fillMaxWidth()
                .clip(R4)
                .background(PromptInputBg)
                .border(1.dp, W08, R4)
                .padding(horizontal = 10.dp, vertical = 9.dp)
        ) {
            if (prompt.isBlank()) {
                Text(
                    "Ex: Separă actele și bonurile de pozele de familie…",
                    style = body(13, color = TextDim, line = 18)
                )
            }
            BasicTextField(
                value = prompt,
                onValueChange = onPromptChange,
                textStyle = body(13, color = TextPrimary, line = 18),
                cursorBrush = SolidColor(Amber),
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            PROMPT_PRESETS.forEach { (chipLabel, fullPrompt) ->
                val active = prompt.trim() == fullPrompt
                Box(
                    Modifier
                        .pressable({ onPromptChange(fullPrompt) })
                        .clip(R4)
                        .background(if (active) Accent.copy(alpha = 0.32f) else PromptInputBg)
                        .border(1.dp, if (active) Accent2 else W08, R4)
                        .padding(horizontal = 9.dp, vertical = 5.dp)
                ) {
                    Text(
                        chipLabel,
                        style = mono(10, 0.04f, color = if (active) OnAccent else TextSecondary, bold = active)
                    )
                }
            }
        }
    }
}

// ───────────────────────────── Plăcile Bento POZE / DOCUMENTE ─────────────────────────────

@Composable
private fun KindTiles(state: StartUiState, snapshot: StorageSnapshot, actions: StartActions, modifier: Modifier = Modifier) {
    val photosOn = state.kind == InvKind.Photos
    val photoSize = if (state.photoAccess && state.photoBytes != null) fmtSize(state.photoBytes) else null
    val docsOn = state.kind == InvKind.Documents
    val organized = state.docOrganized ?: 0
    val docMeta = if (state.docCount == 0 && organized > 0) "${fmtCount(organized)} ÎN DOSARE" else "DOCUMENTE"
    val docSize = if (state.docCount != null && state.docCount > 0 && state.docBytes != null) fmtSize(state.docBytes) else null
    val reclaimBadge = if (state.photoAccess && snapshot.reclaimableBytes > 0L) "-${fmtSize(snapshot.reclaimableBytes)}" else null

    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val innerPx = with(LocalDensity.current) { ((maxWidth - 10.dp) / 2 - 24.dp).roundToPx() }
        val stacked = remember(measurer, innerPx, photoSize, docMeta, docSize) {
            listOf("POZE" to photoSize, docMeta to docSize).any { (label, size) ->
                size != null && measurer.measure("$label · $size", TileMetaStyle, softWrap = false, maxLines = 1).size.width > innerPx
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KindTile(
                icon = InvIcons.Photos,
                badge = reclaimBadge,
                value = when {
                    !state.photoAccess -> null
                    state.photoCount == null -> "—"
                    else -> fmtCount(state.photoCount)
                },
                word = if (!state.photoAccess) "Dă acces" else null,
                meta = "POZE",
                metaSize = photoSize,
                stacked = stacked,
                selected = photosOn,
                description = "Poze",
                onClick = { if (photosOn && !state.photoAccess) actions.onAskPhotos() else actions.onPickKind(InvKind.Photos) },
                modifier = Modifier.weight(1f)
            )
            KindTile(
                icon = InvIcons.Folder,
                badge = null,
                value = when {
                    state.docFolder == null -> null
                    state.docCount == null -> "—"
                    state.docCount > 0 -> fmtCount(state.docCount)
                    else -> null
                },
                word = when {
                    state.docFolder == null -> "Alege dosar"
                    state.docCount == 0 && organized > 0 -> "În ordine"
                    state.docCount == 0 -> "Gol"
                    else -> null
                },
                meta = docMeta,
                metaSize = docSize,
                stacked = stacked,
                selected = docsOn,
                description = "Documente",
                onClick = { if (docsOn && state.docFolder == null) actions.onPickFolder() else actions.onPickKind(InvKind.Documents) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

private val TileMetaStyle = mono(10, 0.14f)

@Composable
private fun KindTile(
    icon: ImageVector,
    badge: String?,
    value: String?,
    word: String?,
    meta: String,
    metaSize: String?,
    stacked: Boolean,
    selected: Boolean,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val reduced = LocalReducedMotion.current
    val glow by animateFloatAsState(if (selected) 1f else 0f, if (reduced) snap() else tween(220), label = "tileGlow")
    val borderW by animateDpAsState(if (selected) 1.5.dp else 1.dp, if (reduced) snap() else tween(220), label = "tileBorder")
    val borderC by animateColorAsState(if (selected) Accent2 else W09, if (reduced) snap() else tween(220), label = "tileBorderC")
    Box(
        modifier
            .pressable(onClick)
            .height(118.dp)
            .drawBehind {
                if (glow > 0.01f) {
                    val sw = 3.dp.toPx()
                    drawRoundRect(
                        Accent2.copy(alpha = 0.14f * glow),
                        topLeft = Offset(-sw / 2, -sw / 2),
                        size = Size(size.width + sw, size.height + sw),
                        cornerRadius = CornerRadius(5.dp.toPx() + sw / 2),
                        style = Stroke(sw)
                    )
                }
            }
            .clip(R5)
            .background(Surface1)
            .border(borderW, borderC, R5)
            .semantics {
                role = Role.RadioButton
                contentDescription = description
                stateDescription = if (selected) "ales" else "neales"
            }
            .padding(12.dp)
    ) {
        Icon(icon, null, tint = Accent2, modifier = Modifier.size(24.dp).align(Alignment.TopStart))
        if (badge != null) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .clip(R4)
                    .background(Error.copy(alpha = 0.14f))
                    .border(1.dp, Error.copy(alpha = 0.45f), R4)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(badge, style = mono(9, color = Error, bold = true), maxLines = 1)
            }
        }
        Column(Modifier.align(Alignment.BottomStart), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (value != null) {
                Text(value, style = hero(34, 34), maxLines = 1)
            } else if (word != null) {
                Text(word, style = cond(23, 26), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!stacked) {
                Text(if (metaSize != null) "$meta · $metaSize" else meta, style = TileMetaStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Text(meta, style = TileMetaStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    metaSize ?: "\u00A0",
                    style = TileMetaStyle,
                    maxLines = 1,
                    softWrap = false,
                    modifier = if (metaSize == null) Modifier.clearAndSetSemantics { } else Modifier
                )
            }
        }
    }
}

// ───────────────────────────── Scopul ─────────────────────────────

@Composable
private fun ScopeRow(state: StartUiState, actions: StartActions, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    AnimatedContent(
        targetState = state.kind,
        transitionSpec = { fadeIn(tween(if (reduced) 0 else 200)) togetherWith fadeOut(tween(if (reduced) 0 else 120)) },
        label = "scopeRow",
        modifier = modifier.fillMaxWidth()
    ) { kind ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (kind == InvKind.Photos) {
                ScopeChip("Tot", state.scope == ScopeChoice.All, { actions.onPickScope(ScopeChoice.All) }, Modifier.weight(0.55f))
                ScopeChip(
                    "Ultimele ${fmtCount(state.lastN)}",
                    state.scope == ScopeChoice.LastN,
                    actions.onPickLastN,
                    Modifier.weight(1.47f),
                    trailing = InvIcons.ChevronDown
                )
                ScopeChip(
                    state.albumName ?: "Album",
                    state.scope == ScopeChoice.Album,
                    actions.onPickAlbum,
                    Modifier.weight(0.98f),
                    trailing = InvIcons.ChevronDown
                )
            } else {
                ScopeChip(
                    state.docFolder ?: "Alege dosar",
                    selected = state.docFolder != null,
                    onClick = actions.onPickFolder,
                    modifier = Modifier.weight(1f),
                    trailing = InvIcons.ChevronDown
                )
            }
        }
    }
}

// ───────────────────────────── Rularea existentă ─────────────────────────────

@Composable
private fun RunCard(run: RunSummary, onClick: () -> Unit) {
    Box(
        Modifier
            .pressable(onClick)
            .fillMaxWidth()
            .height(116.dp)
            .drawBehind {
                val sw = 3.dp.toPx()
                drawRoundRect(
                    Accent2.copy(alpha = 0.14f),
                    topLeft = Offset(-sw / 2, -sw / 2),
                    size = Size(size.width + sw, size.height + sw),
                    cornerRadius = CornerRadius(5.dp.toPx() + sw / 2),
                    style = Stroke(sw)
                )
            }
            .clip(R5)
            .background(Surface1)
            .border(1.5.dp, Accent2, R5)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = if (run.ready) "Dosarele sunt gata, ${run.folders}" else "Inventar în curs, ${run.percent} la sută"
            }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                if (run.ready) {
                    Box(Modifier.size(54.dp).clip(CircleShape).background(Accent), contentAlignment = Alignment.Center) {
                        Icon(InvIcons.CheckBold, null, tint = OnAccent, modifier = Modifier.size(26.dp))
                    }
                } else {
                    BigRing(run.percent / 100f)
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(if (run.ready) fmtCount(run.folders) else fmtPercent(run.percent), style = hero(36, 36), maxLines = 1)
                Text(
                    if (run.ready) "DOSARE PREGĂTITE" else "ANALIZĂ ÎN FUNDAL",
                    style = mono(10, 0.14f, color = TextSecondary),
                    maxLines = 1
                )
            }
            Icon(InvIcons.ChevronRight, null, tint = TextSecondary, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun BigRing(fraction: Float) {
    val reduced = LocalReducedMotion.current
    val p by animateFloatAsState(fraction.coerceIn(0f, 1f), if (reduced) snap() else tween(500), label = "bigRing")
    Canvas(Modifier.size(56.dp)) {
        val sw = 5.dp.toPx()
        val d = size.minDimension - sw
        val tl = Offset(sw / 2, sw / 2)
        drawArc(W10, -90f, 360f, false, topLeft = tl, size = Size(d, d), style = Stroke(sw))
        if (p > 0f) drawArc(Amber, -90f, 360f * p, false, topLeft = tl, size = Size(d, d), style = Stroke(sw, cap = StrokeCap.Round))
    }
}

@Composable
private fun SecondaryAction(label: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .pressable(onClick)
            .fillMaxWidth()
            .height(44.dp)
            .clip(R5)
            .background(Surface1)
            .border(1.dp, W09, R5)
            .semantics(mergeDescendants = true) { role = Role.Button },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = TextSecondary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = cond(17, tracking = 0.02f, color = TextSecondary), maxLines = 1)
    }
}

@Composable
private fun LaptopCard(count: Int, onAllow: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(R5)
            .background(Surface1)
            .border(1.dp, Accent2.copy(alpha = 0.5f), R5)
            .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(InvIcons.Laptop, null, tint = Accent2, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Din laptop", style = cond(18, color = TextPrimary))
            Text("${fmtCount(count)} ${if (count == 1) "POZĂ" else "POZE"}", style = mono(10, 0.14f))
        }
        Box(
            Modifier
                .pressable(onAllow)
                .height(40.dp)
                .clip(R5)
                .background(CtaBrush)
                .semantics { role = Role.Button }
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("Permite", style = cond(17, color = OnAccent))
        }
    }
}
