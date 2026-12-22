package com.forja.app.feature.inventory

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.forja.app.core.designsystem.Accent
import com.forja.app.core.designsystem.Accent2
import com.forja.app.core.designsystem.EmberWarm
import com.forja.app.core.designsystem.Error
import com.forja.app.core.designsystem.LocalReducedMotion
import com.forja.app.core.designsystem.OnAccent
import com.forja.app.core.designsystem.Surface0
import com.forja.app.core.designsystem.Surface1
import com.forja.app.core.designsystem.TextDim
import com.forja.app.core.designsystem.TextPrimary
import com.forja.app.core.designsystem.TextSecondary
import com.forja.app.core.designsystem.components.StampLabel
import com.forja.app.core.designsystem.components.pressable
import com.forja.app.core.inventory.InvKind
import com.forja.app.core.inventory.TreePaths
import androidx.compose.ui.graphics.StrokeCap

// ═════════════════════════════ S6 · Raport & Time-Machine Undo (Plan v3) ═════════════════════════════

/**
 * `onGallery` = butonul principal („Deschide în Galerie” / „Deschide în Fișiere”), `onPlace` = eticheta cu calea,
 * `onSite` = „Pe site” (/insights#inventar), `onClose` = „Închide”, `onUndo` = „Anulează tot” (Time-Machine Undo).
 * Pagina de rezultat (4.4.2): `onFix` = acțiunea ei („Permite accesul” / „Încearcă din nou”), `onFolders` = „Înapoi la dosare”.
 */
data class DoneActions(
    val onGallery: () -> Unit = {},
    val onClose: () -> Unit = {},
    val onPlace: () -> Unit = {},
    val onSite: () -> Unit = {},
    val onFix: () -> Unit = {},
    val onFolders: () -> Unit = {},
    val onUndo: () -> Unit = {}
)

private val InEase = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
private val ReportOliveBg = Color(0xFF0E130B)
private val ReportInnerBg = Color(0xFF0D0E10)

/**
 * Finalul S6 (Plan v3):
 * - Când `!state.result` (`state.fix == null`): Raport FORJA fără mascotă — inel radial de spațiu eliberat, cifre erou,
 *   Jurnalul mutărilor pe dosare, citatul FORJA („Ordinea în lucruri face loc ordinii în cap.”) și butonul Time-Machine
 *   `Anulează tot` când există jurnal de mutări reversibile (`state.canUndo`).
 * - Când `state.result` (`state.fix != null`, 4.4.2): pagina de rezultat parțial cu motivul nemutatelor și acțiunea directă.
 */
@Composable
fun InventoryDoneContent(state: DoneUiState, actions: DoneActions, modifier: Modifier = Modifier) {
    if (state.result) {
        PartialResultContent(state, actions, modifier)
        return
    }

    val reduced = LocalReducedMotion.current
    val enter = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { if (!reduced) enter.animateTo(1f, tween(680, easing = LinearEasing)) }
    val prog = { InEase.transform(enter.value.coerceIn(0f, 1f)) }
    val photos = state.kind == InvKind.Photos
    val place = state.place?.target
    val rootLabel = place?.label?.let { TreePaths.tail(it) } ?: if (photos) "Pictures/FORJA" else "Documente/Organizate"

    Box(modifier.fillMaxSize().background(Surface0)) {
        TopoLines(Modifier.matchParentSize())
        Column(
            Modifier
                .fillMaxSize()
                .padding(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 20.dp)
        ) {
            // Antet fix: RAPORT (-4°) · Insignă siguranță 30 zile + opțional muzică oprită
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StampLabel("RAPORT", rotationDeg = -4f, appear = false)
                    if (state.musicStopped) EqualizerFlat()
                }
                Box(
                    Modifier
                        .clip(R4)
                        .background(Accent.copy(alpha = 0.26f))
                        .border(1.dp, Accent2.copy(alpha = 0.6f), R4)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        if (photos) "RECUPERABIL 30 ZILE" else "NIMIC ȘTERS",
                        style = mono(9, 0.1f, color = OnAccent, bold = true)
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // Conținut central derulabil pe ecrane mici
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Cardul erou olive (#0E130B) cu inelul radial de spațiu eliberat
                Column(
                    Modifier
                        .fillMaxWidth()
                        .riseIn(prog)
                        .clip(R5)
                        .background(ReportOliveBg)
                        .border(1.dp, Accent2.copy(alpha = 0.48f), R5)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        ReclaimedRing(progress = prog)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            val k = prog()
                            if (photos && state.freedBytes > 0L) {
                                Text(
                                    fmtSize((state.freedBytes * k).toLong()),
                                    style = hero(36, 36, color = Amber),
                                    maxLines = 1
                                )
                                Text("SPAȚIU ELIBERAT", style = mono(10, 0.14f, color = OnAccent, bold = true))
                            } else {
                                Text(
                                    fmtCount((state.items * k).toInt()),
                                    style = hero(36, 36, color = OnAccent),
                                    maxLines = 1
                                )
                                Text("FIȘIERE AȘEZATE ÎN ORDINE", style = mono(10, 0.12f, color = Accent2, bold = true))
                            }
                            val movedCount = if (photos) state.moved else state.items
                            Text(
                                "${fmtCount(state.folders)} ${if (state.folders == 1) "DOSAR" else "DOSARE"} · ${fmtCount(movedCount)} MUTATE",
                                style = mono(10, 0.08f, color = TextSecondary)
                            )
                        }
                    }

                    if (place != null) {
                        PlaceChip(place.label, actions.onPlace, Modifier.fillMaxWidth())
                    }

                    if (state.failed > 0) {
                        val reason = state.reason?.let { AccessCopy.reason(it, state.ownerApp, state.ownerApps) }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(R4)
                                .background(Error.copy(alpha = 0.10f))
                                .border(1.dp, Error.copy(alpha = 0.4f), R4)
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                reason ?: "Unele elemente nu mai erau pe loc la mutare.",
                                style = body(12, color = TextSecondary, line = 15),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("${fmtCount(state.failed)} OMlSE".replace('l', 'I'), style = mono(9, 0.1f, color = Error, bold = true))
                        }
                    }
                }

                // Confirmare Time-Machine Undo dacă tocmai s-a rulat
                val undone = state.undoneCount
                if (undone != null && undone > 0) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(R5)
                            .background(Accent.copy(alpha = 0.24f))
                            .border(1.dp, Accent2, R5)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(InvIcons.Restore, null, tint = OnAccent, modifier = Modifier.size(18.dp))
                        Text(
                            "Am readus ${fmtCount(undone)} fișiere la căile lor inițiale.",
                            style = body(13, color = OnAccent, line = 17)
                        )
                    }
                }

                // Jurnalul mutărilor (auditul dosarelor create)
                MoveAuditSection(state = state, rootLabel = rootLabel)

                // Vocea FORJA (Tone.kt)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(R5)
                        .background(Surface1)
                        .border(1.dp, W08, R5)
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(Modifier.width(3.dp).height(26.dp).clip(R4).background(Accent2))
                    Text(
                        "Ordinea în lucruri face loc ordinii în cap.",
                        style = body(13, color = TextSecondary, line = 18)
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // Acțiuni fixe jos: Galerie/Fișiere + Time-Machine Undo + Pe site / Închide
            InvPrimaryButton(
                if (photos) "Deschide în Galerie" else "Deschide în Fișiere",
                actions.onGallery
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.canUndo) {
                    UndoButton(actions.onUndo, Modifier.weight(1.1f))
                }
                if (state.showSite && !state.canUndo) {
                    SiteButton(actions.onSite, Modifier.weight(1f))
                } else if (state.showSite) {
                    InvIconButton(InvIcons.Globe, "Pe site", actions.onSite, tint = Accent2, modifier = Modifier.size(52.dp))
                }
                InvOutlineButton("Închide", actions.onClose, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ReclaimedRing(progress: () -> Float) {
    Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val p = progress().coerceIn(0f, 1f)
            val sw = 6.dp.toPx()
            val r = (size.minDimension - sw) / 2f
            drawCircle(W10, r, center, style = Stroke(sw))
            if (p > 0f) {
                drawArc(
                    color = Amber,
                    startAngle = -90f,
                    sweepAngle = 310f * p,
                    useCenter = false,
                    topLeft = Offset(center.x - r, center.y - r),
                    size = Size(r * 2f, r * 2f),
                    style = Stroke(sw, cap = StrokeCap.Round)
                )
            }
        }
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(Accent.copy(alpha = 0.42f))
                .border(1.dp, Accent2, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(InvIcons.CheckBold, null, tint = OnAccent, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun MoveAuditSection(state: DoneUiState, rootLabel: String) {
    val audit = state.auditFolders
    val fallbackNames = remember(state.place) { state.place?.segments?.take(4).orEmpty() }
    if (audit.isEmpty() && fallbackNames.isEmpty()) return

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
            Text("JURNALUL MUTĂRILOR", style = mono(10, 0.14f, color = TextDim, bold = true))
            Text("${fmtCount(state.folders)} DOSARE", style = mono(9, 0.1f, color = Accent2, bold = true))
        }

        if (audit.isNotEmpty()) {
            audit.take(4).forEach { f ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(R4)
                        .background(ReportInnerBg)
                        .border(1.dp, W08, R4)
                        .padding(horizontal = 9.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(Modifier.size(34.dp).clip(R4).background(MediaBg)) {
                        if (state.kind == InvKind.Documents) {
                            DocSheet(f.ext ?: "PDF", Modifier.fillMaxSize())
                        } else {
                            InvThumb(f.cover?.uri, f.cover?.mime ?: "image/*", Modifier.fillMaxSize(), px = 128, name = f.cover?.name ?: "")
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(f.name, style = cond(16, 18, color = TextPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("$rootLabel/${f.name}", style = mono(8, color = TextDim), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(fmtCount(f.count), style = mono(10, color = Accent2, bold = true))
                }
            }
        } else {
            fallbackNames.forEach { segName ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(R4)
                        .background(ReportInnerBg)
                        .border(1.dp, W08, R4)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(InvIcons.Folder, null, tint = Accent2, modifier = Modifier.size(15.dp))
                        Text(segName, style = cond(16, 18, color = TextPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text("$rootLabel/$segName", style = mono(8, color = TextDim), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun UndoButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .pressable(onClick)
            .fillMaxWidth()
            .height(52.dp)
            .clip(R8)
            .background(Surface1)
            .border(1.dp, Amber.copy(alpha = 0.55f), R8)
            .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = "Anulează tot și readu fișierele la locul inițial" },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(InvIcons.Restore, null, tint = Amber, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(7.dp))
        Text("Anulează tot", style = cond(18, color = Amber), maxLines = 1)
    }
}

/**
 * Pagina de rezultat parțial (4.4.2, când `state.fix != null`): zero mascotă în Inventar,
 * afișează ce s-a mutat, câte au rămas, motivul exact și singura acțiune de rezolvare.
 */
@Composable
private fun PartialResultContent(state: DoneUiState, actions: DoneActions, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val enter = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { if (!reduced) enter.animateTo(1f, tween(520, easing = LinearEasing)) }
    fun inAt(delayMs: Int): () -> Float = { InEase.transform(((enter.value * 520f - delayMs) / 380f).coerceIn(0f, 1f)) }

    val photos = state.kind == InvKind.Photos
    val restore = !photos || state.trashed > 0
    val reason = state.reason?.let { AccessCopy.reason(it, state.ownerApp, state.ownerApps) }

    BoxWithConstraints(modifier.fillMaxSize().background(Surface0)) {
        TopoLines(Modifier.matchParentSize())
        val compact = maxHeight < 720.dp
        val titleSize = if (compact) 48 else 56

        Column(Modifier.fillMaxSize().padding(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 20.dp)) {
            Row(
                Modifier.fillMaxWidth().height(40.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StampLabel("REZULTAT", rotationDeg = -4f, appear = false)
                if (state.musicStopped) EqualizerFlat()
            }

            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    Modifier
                        .size(if (compact) 76.dp else 88.dp)
                        .clip(CircleShape)
                        .background(Amber.copy(alpha = 0.12f))
                        .border(1.5.dp, Amber.copy(alpha = 0.6f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (state.fix == DoneFix.Access) InvIcons.Unlock else InvIcons.Restore,
                        contentDescription = null,
                        tint = Amber,
                        modifier = Modifier.size(if (compact) 32.dp else 36.dp)
                    )
                }

                Text(
                    if (state.items > 0) AccessCopy.PARTIAL else AccessCopy.NOTHING,
                    style = cond(titleSize, titleSize - 4, tracking = 0.01f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp).riseIn(inAt(0))
                )

                StatsRow(state, inAt(100), Modifier.fillMaxWidth().padding(top = 14.dp).height(62.dp).riseIn(inAt(100)))

                if (restore) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 12.dp).riseIn(inAt(180)),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(if (photos) InvIcons.Restore else InvIcons.Check, null, tint = TextSecondary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (photos) "Recuperezi 30 de zile" else "Nimic nu s-a șters", style = body(14))
                    }
                }

                val place = state.place?.target
                if (place != null) {
                    PlaceChip(place.label, actions.onPlace, Modifier.padding(top = 4.dp).riseIn(inAt(240)))
                }

                if (state.failed > 0) {
                    Text(
                        "${fmtCount(state.failed)} NEMUTATE",
                        style = mono(10, 0.16f, color = Error, bold = true),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = if (place != null) 4.dp else 12.dp)
                    )
                }
                if (reason != null) {
                    Text(
                        reason,
                        style = body(14, color = TextSecondary),
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, top = 6.dp, end = 8.dp).riseIn(inAt(280))
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            val fix = state.fix
            val label = fix?.let { AccessCopy.fix(it) }
            if (label != null) {
                InvPrimaryButton(label, actions.onFix)
                Spacer(Modifier.height(10.dp))
            }
            InvOutlineButton(AccessCopy.BACK, actions.onFolders)
        }
    }
}

@Composable
private fun PlaceChip(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val path = TreePaths.tail(label).uppercase()
    Box(
        modifier
            .heightIn(min = 44.dp)
            .pressable(onClick)
            .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = "Deschide locația $label" },
        contentAlignment = Alignment.Center
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clip(R5)
                .background(Surface1)
                .border(1.dp, W09, R5)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(InvIcons.Folder, null, tint = Accent2, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(path, style = mono(10, 0.08f, color = TextPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(6.dp))
            Icon(InvIcons.ChevronRight, null, tint = TextDim, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun SiteButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .pressable(onClick)
            .fillMaxWidth()
            .height(52.dp)
            .clip(R8)
            .border(1.dp, W12, R8)
            .semantics(mergeDescendants = true) { role = Role.Button },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(InvIcons.Globe, null, tint = Accent2, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Pe site", style = cond(19, color = TextSecondary), maxLines = 1)
    }
}

@Composable
private fun StatsRow(state: DoneUiState, progress: () -> Float, modifier: Modifier) {
    val k = progress()
    val photos = state.kind == InvKind.Photos
    Row(modifier, horizontalArrangement = Arrangement.Center) {
        Stat(fmtCount((state.folders * k).toInt()), if (state.folders == 1) "DOSAR" else "DOSARE", TextPrimary)
        Spacer(Modifier.width(22.dp))
        Box(Modifier.width(1.dp).fillMaxHeight().background(W10))
        Spacer(Modifier.width(22.dp))
        if (photos && state.freedBytes > 0 && !state.result) Stat(fmtSize((state.freedBytes * k).toLong()), "ELIBERAȚI", Amber)
        else Stat(fmtCount(((if (photos) state.moved else state.items) * k).toInt()), "MUTATE", Amber)
    }
}

@Composable
private fun Stat(value: String, label: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(value, style = hero(38, 38, color = color))
        Text(label, style = mono(10, 0.16f, color = TextDim))
    }
}

private fun Modifier.riseIn(p: () -> Float): Modifier = graphicsLayer {
    val v = p()
    alpha = v
    translationY = (1f - v) * 12.dp.toPx()
}

// ═════════════════════════════ Previzualizarea ═════════════════════════════

/**
 * Previzualizarea pe tot ecranul: pager peste elementele dosarului (filtrul curent), zoom cu două degete și dublă
 * atingere; jos: data · mărimea, motivul (în „De aruncat”) și o singură acțiune — „Păstrează” sau „La gunoi”.
 * Video / documente: miniatura mare + „Deschide” (aplicația telefonului).
 */
@Composable
internal fun InvPreview(
    cells: List<CellUi>,
    startId: String,
    special: Boolean,
    onClose: () -> Unit,
    onAction: (CellUi) -> Unit,
    onOpenExternal: (CellUi) -> Unit
) {
    BackHandler(onBack = onClose)
    if (cells.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val start = cells.indexOfFirst { it.id == startId }.coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = start) { cells.size }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { cells[it].id }) { page ->
            val cell = cells[page]
            PreviewPage(cell, onOpenExternal)
        }
        val current = cells.getOrNull(pager.currentPage.coerceIn(0, cells.size - 1)) ?: return@Box
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            InvIconButton(InvIcons.Close, "Închide previzualizarea", onClose, iconSize = 18.dp)
            Text("${fmtCount(pager.currentPage + 1)} / ${fmtCount(cells.size)}", style = mono(12, color = TextPrimary, bold = true))
        }
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                .navigationBarsPadding()
                .padding(start = 20.dp, top = 40.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val r = current.reason
                if (special && r != null) {
                    Icon(r.icon(), null, tint = TextPrimary, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(r.tip(), style = cond(17))
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    listOf(fmtDay(current.takenAt).uppercase(), if (current.bytes > 0) fmtSize(current.bytes) else "").filter { it.isNotBlank() }.joinToString(" · "),
                    style = mono(10, 0.12f)
                )
            }
            if (special) InvPrimaryButton("Păstrează", { onAction(current) })
            else {
                Box(
                    Modifier
                        .pressable({ onAction(current) })
                        .fillMaxWidth()
                        .height(58.dp)
                        .clip(R8)
                        .background(Raised)
                        .border(1.5.dp, Error.copy(alpha = 0.7f), R8)
                        .semantics { role = Role.Button },
                    contentAlignment = Alignment.Center
                ) {
                    Text("La gunoi", style = cond(21, tracking = 0.03f, color = Error))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PreviewPage(cell: CellUi, onOpenExternal: (CellUi) -> Unit) {
    val visual = cell.mime.startsWith("image/") || cell.mime.startsWith("video/") || isPdf(cell.mime, cell.uri)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (!visual) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                DocSheet(extOf(cell.name, cell.mime), Modifier.size(width = 240.dp, height = 208.dp))
                Text(cell.name, style = cond(20), textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
                OpenButton { onOpenExternal(cell) }
            }
            return@Box
        }
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        val transform = rememberTransformableState { zoom, pan, _ ->
            scale = (scale * zoom).coerceIn(1f, 5f)
            offset = if (scale > 1f) offset + pan else Offset.Zero
        }
        AsyncImage(
            model = rememberPreviewModel(cell.uri, cell.mime),
            contentDescription = cell.name.ifBlank { null },
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(cell.id) {
                    detectTapGestures(onDoubleTap = {
                        if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                    })
                }
                .transformable(transform, canPan = { scale > 1f })
                .graphicsLayer {
                    scaleX = scale; scaleY = scale
                    translationX = offset.x; translationY = offset.y
                }
        )
        if (cell.mime.startsWith("video/") || isPdf(cell.mime, cell.uri)) {
            Box(
                Modifier
                    .pressable({ onOpenExternal(cell) })
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(Surface0.copy(alpha = 0.72f))
                    .semantics { contentDescription = "Deschide"; role = Role.Button },
                contentAlignment = Alignment.Center
            ) {
                Icon(if (cell.mime.startsWith("video/")) InvIcons.Play else InvIcons.ChevronRight, null, tint = TextPrimary, modifier = Modifier.size(26.dp))
            }
        }
    }
}

@Composable
private fun OpenButton(onClick: () -> Unit) {
    Box(
        Modifier
            .pressable(onClick)
            .height(48.dp)
            .clip(R8)
            .background(CtaBrush)
            .semantics { role = Role.Button }
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Text("Deschide", style = cond(19, color = OnAccent))
    }
}
