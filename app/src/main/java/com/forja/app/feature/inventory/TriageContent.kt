package com.forja.app.feature.inventory

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.forja.app.core.designsystem.Accent
import com.forja.app.core.designsystem.Accent2
import com.forja.app.core.designsystem.Error
import com.forja.app.core.designsystem.OnAccent
import com.forja.app.core.designsystem.Springs
import com.forja.app.core.designsystem.Surface0
import com.forja.app.core.designsystem.Surface1
import com.forja.app.core.designsystem.TextDim
import com.forja.app.core.designsystem.TextPrimary
import com.forja.app.core.designsystem.TextSecondary
import com.forja.app.core.designsystem.components.StampLabel
import com.forja.app.core.designsystem.components.pressable
import com.forja.app.core.designsystem.components.topoBackground
import com.forja.app.core.inventory.DeleteReason
import com.forja.app.core.inventory.InvKind
import kotlin.math.abs

data class TriageActions(
    val onBack: () -> Unit = {},
    val onKeepItem: (String) -> Unit = {},
    val onTrashItem: (String) -> Unit = {},
    val onOpenGrid: () -> Unit = {},
    val onDone: () -> Unit = {}
)

private enum class TriageTab { Swipe, Burst }
private data class SwipeRecord(val itemId: String, val kept: Boolean)

/**
 * Ecranul 4 (Plan v3) — Triaj 3D Drag-to-Swipe cu ștampile FORJA (`LA COȘ` / `PĂSTREAZĂ`) și
 * Split-Lens `Rafală · Best Shot` cu Lupă 2× și reticul central bokeh-safe.
 */
@Composable
fun InventoryTriageContent(
    state: TriageUiState,
    actions: TriageActions,
    modifier: Modifier = Modifier
) {
    var tab by rememberSaveable { mutableStateOf(TriageTab.Swipe) }
    val dismissed = remember(state.cards.size) { mutableStateListOf<String>() }
    val history = remember(state.cards.size) { mutableStateListOf<SwipeRecord>() }
    var burstIdx by rememberSaveable { mutableIntStateOf(0) }
    var loupe by rememberSaveable { mutableStateOf(false) }
    var keepFirstInBurst by remember { mutableStateOf(true) }

    val activeCards = remember(state.cards, dismissed.size) {
        state.cards.filter { it.id !in dismissed }
    }

    Column(
        modifier
            .fillMaxSize()
            .topoBackground(decor = false)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Antet: Înapoi · Colector · Undo ultimul swipe / Grilă
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            InvIconButton(InvIcons.Back, "Înapoi", actions.onBack)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("DE ARUNCAT · TRIAJ", style = mono(10, 0.14f, color = Error, bold = true))
                Text(
                    "${fmtSize(state.trashBytes)} în colector",
                    style = cond(19, 21, color = TextPrimary)
                )
            }
            if (history.isNotEmpty()) {
                InvIconButton(
                    icon = InvIcons.Restore,
                    description = "Anulează ultima alegere",
                    tint = Amber,
                    onClick = {
                        val last = history.removeLastOrNull() ?: return@InvIconButton
                        dismissed.remove(last.itemId)
                        if (last.kept) actions.onTrashItem(last.itemId)
                    }
                )
            } else {
                Box(
                    Modifier
                        .pressable(actions.onOpenGrid)
                        .height(44.dp)
                        .clip(R8)
                        .background(Raised)
                        .border(1.dp, W06, R8)
                        .padding(horizontal = 12.dp)
                        .semantics { role = Role.Button },
                    contentAlignment = Alignment.Center
                ) {
                    Text("GRILĂ", style = mono(10, 0.12f, color = TextSecondary, bold = true))
                }
            }
        }

        // Selector mod: Carduri Swipe vs Rafală · Best Shot (5dp sharp FORJA card)
        Row(
            Modifier
                .fillMaxWidth()
                .clip(R5)
                .background(Surface1)
                .border(1.dp, W09, R5)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            TriageModeButton(
                label = "Carduri Swipe (${activeCards.size})",
                selected = tab == TriageTab.Swipe,
                onClick = { tab = TriageTab.Swipe },
                modifier = Modifier.weight(1f)
            )
            TriageModeButton(
                label = "Rafală · Best Shot",
                selected = tab == TriageTab.Burst,
                onClick = { tab = TriageTab.Burst },
                modifier = Modifier.weight(1f)
            )
        }

        if (tab == TriageTab.Swipe) {
            val current = activeCards.firstOrNull()
            val next = activeCards.getOrNull(1)

            fun commit(keep: Boolean) {
                val c = current ?: return
                dismissed += c.id
                history += SwipeRecord(c.id, kept = keep)
                if (keep) actions.onKeepItem(c.id)
            }

            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                if (next != null) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .graphicsLayer {
                                scaleX = 0.94f
                                scaleY = 0.94f
                                translationY = 14.dp.toPx()
                                alpha = 0.45f
                            }
                            .clip(R6)
                            .background(Surface1)
                            .border(1.dp, W10, R6)
                    ) {
                        TriageMediaSurface(next, state.kind)
                    }
                }

                if (current != null) {
                    var dragX by remember(current.id) { mutableFloatStateOf(0f) }
                    val animX by animateFloatAsState(dragX, Springs.natural(), label = "swipeX")

                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                translationX = animX
                                rotationZ = (animX / 24f).coerceIn(-12f, 12f)
                            }
                            .pointerInput(current.id) {
                                detectDragGestures(
                                    onDragEnd = {
                                        when {
                                            dragX < -180f -> { dragX = 0f; commit(keep = false) }
                                            dragX > 180f -> { dragX = 0f; commit(keep = true) }
                                            else -> dragX = 0f
                                        }
                                    },
                                    onDragCancel = { dragX = 0f },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        dragX += amount.x
                                    }
                                )
                            }
                            .clip(R6)
                            .background(Surface1)
                            .border(1.dp, W14, R6)
                    ) {
                        TriageMediaSurface(current, state.kind)

                        // Gradient lizibilitate FORJA jos
                        Box(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(150.dp)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color.Transparent, Surface0.copy(alpha = 0.85f), Surface0)
                                    )
                                )
                        )

                        // Ecusoane sus (motiv + mărime)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val tone = when (current.reason) {
                                DeleteReason.Duplicate, DeleteReason.Similar -> Amber
                                else -> Error
                            }
                            Box(
                                Modifier
                                    .clip(R4)
                                    .background(Surface0.copy(alpha = 0.82f))
                                    .border(1.dp, W10, R4)
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(current.tag, style = mono(9, 0.1f, color = tone, bold = true))
                            }
                            Box(
                                Modifier
                                    .clip(R4)
                                    .background(Surface0.copy(alpha = 0.82f))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(fmtSize(current.bytes), style = mono(10, color = TextPrimary, bold = true))
                            }
                        }

                        // Ștampile FORJA la glisare (LA COȘ / PĂSTREAZĂ)
                        val trashAlpha = ((-animX - 40f) / 140f).coerceIn(0f, 1f)
                        val keepAlpha = ((animX - 40f) / 140f).coerceIn(0f, 1f)
                        if (trashAlpha > 0.02f) {
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 48.dp, end = 18.dp)
                                    .rotate(6f)
                                    .graphicsLayer { alpha = trashAlpha }
                                    .clip(R4)
                                    .background(Surface0.copy(alpha = 0.88f))
                                    .border(2.dp, Error, R4)
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("LA COȘ · +${fmtSize(current.bytes)}", style = mono(11, 0.12f, color = Error, bold = true))
                            }
                        }
                        if (keepAlpha > 0.02f) {
                            Box(
                                Modifier
                                    .align(Alignment.TopStart)
                                    .padding(top = 48.dp, start = 18.dp)
                                    .rotate(-6f)
                                    .graphicsLayer { alpha = keepAlpha }
                                    .clip(R4)
                                    .background(Surface0.copy(alpha = 0.88f))
                                    .border(2.dp, Accent2, R4)
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("PĂSTREAZĂ", style = mono(11, 0.12f, color = OnAccent, bold = true))
                            }
                        }

                        // Titlu și motiv jos
                        Column(
                            Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(current.name, style = cond(21, 23, color = TextPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${current.sourceLabel} · ${fmtSize(current.bytes)}", style = mono(10, 0.06f, color = TextSecondary))
                            Text(current.why, style = body(12, color = Amber, line = 17), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                } else {
                    // Stiva parcursă complet
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(R5)
                            .background(Surface1)
                            .border(1.dp, W09, R5)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        StampLabel("GATA DE APLICARE", rotationDeg = -4f, appear = false)
                        Text("Triaj încheiat", style = cond(26, 28, color = TextPrimary))
                        Text(
                            "${fmtSize(state.trashBytes)} pregătiți pentru coșul cu păstrare 30 de zile.",
                            style = body(13, color = TextSecondary),
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(4.dp))
                        InvPrimaryButton("Înapoi la dosare", actions.onDone, height = 50.dp)
                    }
                }
            }

            if (current != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier
                            .weight(1f)
                            .pressable({ commit(keep = false) })
                            .height(52.dp)
                            .clip(R5)
                            .background(Error.copy(alpha = 0.08f))
                            .border(1.dp, Error.copy(alpha = 0.45f), R5)
                            .semantics { role = Role.Button },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(InvIcons.Trash, contentDescription = null, tint = Error, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("← La coș", style = cond(18, color = Error))
                    }
                    InvPrimaryButton(
                        label = "Păstrează →",
                        onClick = { commit(keep = true) },
                        modifier = Modifier.weight(1f),
                        height = 52.dp
                    )
                }
            }
        } else {
            // ── Split-Lens Best Shot cu Lupă 2× și reticul central bokeh-safe ──
            val pair = state.bursts.getOrNull(burstIdx.coerceIn(0, (state.bursts.size - 1).coerceAtLeast(0)))
            if (pair == null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(R5)
                        .background(Surface1)
                        .border(1.dp, W09, R5)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Nicio rafală similară în coș", style = cond(22, 24, color = TextPrimary))
                        Text(
                            "Toate cadrele propuse sunt capturi sau fișiere individuale. Verifică-le în Carduri Swipe.",
                            style = body(13, color = TextSecondary),
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                val scale by animateFloatAsState(if (loupe) 1.75f else 1f, Springs.natural(), label = "loupeScale")
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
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
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${pair.title} (${burstIdx + 1}/${state.bursts.size})",
                                style = cond(19, 21, color = TextPrimary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text("CLARITATE CENTRALĂ · PROTEJEAZĂ PORTRETELE", style = mono(9, 0.08f, color = TextDim))
                        }
                        Box(
                            Modifier
                                .pressable({ loupe = !loupe })
                                .clip(R4)
                                .background(Surface0)
                                .border(1.dp, if (loupe) Amber else W10, R4)
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .semantics { role = Role.Button }
                        ) {
                            Text("2× LUPĂ", style = mono(10, 0.1f, color = if (loupe) Amber else TextSecondary, bold = true))
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        BurstCandidateTile(
                            card = pair.keeper,
                            kind = state.kind,
                            selected = keepFirstInBurst,
                            recommended = true,
                            zoom = scale,
                            onClick = { keepFirstInBurst = true },
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                        BurstCandidateTile(
                            card = pair.secondary,
                            kind = state.kind,
                            selected = !keepFirstInBurst,
                            recommended = false,
                            zoom = scale,
                            onClick = { keepFirstInBurst = false },
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                    }

                    InvPrimaryButton(
                        label = if (keepFirstInBurst) "Păstrează cadrul clar · +${fmtSize(pair.secondary.bytes)}"
                        else "Păstrează cadrul al doilea",
                        height = 48.dp,
                        onClick = {
                            if (!keepFirstInBurst) {
                                actions.onKeepItem(pair.secondary.id)
                                actions.onTrashItem(pair.keeper.id)
                            }
                            keepFirstInBurst = true
                            if (burstIdx + 1 < state.bursts.size) burstIdx++ else tab = TriageTab.Swipe
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun TriageModeButton(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .pressable(onClick)
            .height(36.dp)
            .clip(R4)
            .background(if (selected) Accent else Color.Transparent)
            .semantics { role = Role.Tab },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            style = cond(15, 17, color = if (selected) OnAccent else TextSecondary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TriageMediaSurface(card: TriageCardUi, kind: InvKind) {
    if (kind == InvKind.Documents) {
        Box(Modifier.fillMaxSize().background(MediaBg), contentAlignment = Alignment.Center) {
            DocSheet(card.name.substringAfterLast('.', "PDF").uppercase(), Modifier.size(140.dp, 180.dp))
        }
    } else {
        InvThumb(card.uri, card.mime, Modifier.fillMaxSize(), px = 720, name = card.name)
    }
}

@Composable
private fun BurstCandidateTile(
    card: TriageCardUi,
    kind: InvKind,
    selected: Boolean,
    recommended: Boolean,
    zoom: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = when {
        selected -> Accent2
        recommended -> W12
        else -> Error.copy(alpha = 0.45f)
    }
    Column(
        modifier
            .pressable(onClick)
            .clip(R4)
            .background(Surface0)
            .border(if (selected) 2.dp else 1.dp, borderColor, R4)
    ) {
        Box(Modifier.fillMaxWidth().weight(1f).clip(R4)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                    }
            ) {
                TriageMediaSurface(card, kind)
            }
            // Reticul central bokeh-safe
            Canvas(Modifier.size(56.dp).align(Alignment.Center)) {
                val stroke = if (selected) {
                    Stroke(width = 1.5.dp.toPx())
                } else {
                    Stroke(width = 1.2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
                }
                drawRect(
                    color = if (selected) Accent2 else Error,
                    topLeft = Offset.Zero,
                    size = Size(size.width, size.height),
                    style = stroke
                )
            }
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(R4)
                    .background(if (selected) Accent else Error)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    if (selected) "RĂMÂNE" else "LA COȘ",
                    style = mono(9, 0.08f, color = if (selected) OnAccent else Surface0, bold = true)
                )
            }
        }
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (recommended) "Cadru clar · focalizat" else card.tag.lowercase().replaceFirstChar { it.uppercase() },
                style = body(12, color = if (selected) OnAccent else Error),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "${fmtSize(card.bytes)} · ${if (selected) "PĂSTRAT" else "ELIBERABIL"}",
                style = mono(9, 0.06f, color = if (selected) Accent2 else TextDim)
            )
        }
    }
}
