package com.forja.app.feature.dashboard

import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.forja.app.ForjaApp
import com.forja.app.core.designsystem.*
import com.forja.app.core.designsystem.components.*
import com.forja.app.core.focus.FocusMonitorService
import com.forja.app.core.soldier.DailyOpOrder
import com.forja.app.core.soldier.OpOrderSync
import com.forja.app.core.soldier.OpPosture
import com.forja.app.core.soldier.SoldierStore
import com.forja.app.core.util.Fmt
import com.forja.app.navigation.Route
import kotlinx.coroutines.launch

/**
 * FORJA 5.7 — Cardul „Planul de azi cu Casca”, montat aditiv chiar sub [com.forja.app.feature.soldier.SoldierCard]
 * pe panoul „Azi”. Randează ținuta operațională a zilei (fără a modifica garderoba personală din Cazarmă),
 * obiectivele scurte bifabile (+15 pct) și butonul semi-automat cu 1 atingere.
 */
@Composable
fun OpOrderCard(
    modifier: Modifier = Modifier,
    onOpenModule: (String) -> Unit
) {
    val context = LocalContext.current
    val app = remember { ForjaApp.from(context) }
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current

    val order by OpOrderSync.state.collectAsState()
    val soldierState by SoldierStore.state.collectAsState()

    LaunchedEffect(Unit) {
        try { OpOrderSync.loadLocal(app) } catch (_: Exception) { }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    val pts = try { OpOrderSync.sync(app) } catch (_: Exception) { 0 }
                    if (pts > 0) toast.show("Casca: +$pts puncte din Planul Zilei.")
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    OpOrderCardContent(
        order = order,
        soldierRankIndex = soldierState.rank.index,
        modifier = modifier,
        onToggleObjective = { objId, nextDone ->
            scope.launch {
                val pts = OpOrderSync.toggleObjective(app, objId, nextDone)
                if (pts > 0) toast.show("Casca: +$pts puncte (obiectiv bifat).")
            }
        },
        onSwitchPosture = { newPosture ->
            scope.launch {
                OpOrderSync.switchPosture(app, newPosture)
                if (newPosture != OpPosture.LEAVE_DIPLOMATIC) {
                    try { app.prefs.setOpOrderQuietUntil(0L) } catch (_: Exception) { }
                }
            }
        },
        onPrimaryAction = {
            scope.launch {
                val pts = OpOrderSync.completeAction(app)
                when (order.posture) {
                    OpPosture.ASSAULT_FOCUS -> {
                        val ready = FocusMonitorService.hasUsageAccess(context) && Settings.canDrawOverlays(context)
                        if (ready) {
                            app.prefs.setFocusActive(true)
                            FocusMonitorService.start(context)
                            toast.show(if (pts > 0) "Scutul Focus e activ (+$pts puncte)." else "Scutul Focus e activ.")
                        } else {
                            if (pts > 0) toast.show("Casca: +$pts puncte.")
                            onOpenModule(Route.FOCUS)
                        }
                    }
                    OpPosture.GARRISON_STEADY -> {
                        if (pts > 0) toast.show("Casca: +$pts puncte.")
                        onOpenModule(Route.FOCUS)
                    }
                    OpPosture.BIVOUAC_RECOVERY -> {
                        if (pts > 0) toast.show("Casca: +$pts puncte (respirație).")
                        onOpenModule(Route.BREATH)
                    }
                    OpPosture.LEAVE_DIPLOMATIC -> {
                        val tomorrowMorning = Fmt.startOfDayMillis(0) + 32L * 3_600_000L // până mâine la 08:00
                        app.prefs.setOpOrderQuietUntil(tomorrowMorning)
                        toast.show(
                            if (pts > 0) "Seara este protejată, fără alerte (+$pts puncte)."
                            else "Seara este protejată, fără alerte de sarcini."
                        )
                    }
                }
            }
        }
    )
}

@Composable
internal fun OpOrderCardContent(
    order: DailyOpOrder,
    soldierRankIndex: Int,
    onToggleObjective: (String, Boolean) -> Unit,
    onPrimaryAction: () -> Unit,
    onSwitchPosture: (OpPosture) -> Unit,
    modifier: Modifier = Modifier
) {
    var pickerOpen by remember { mutableStateOf(false) }

    val accent = when (order.posture) {
        OpPosture.ASSAULT_FOCUS -> Color(0xFFFF6B57)
        OpPosture.GARRISON_STEADY -> Accent2
        OpPosture.BIVOUAC_RECOVERY -> Color(0xFF9DBFE8)
        OpPosture.LEAVE_DIPLOMATIC -> Color(0xFFF3B952)
    }
    val cardBg = when (order.posture) {
        OpPosture.ASSAULT_FOCUS -> Color(0xFF191213)
        OpPosture.GARRISON_STEADY -> Surface1
        OpPosture.BIVOUAC_RECOVERY -> Color(0xFF101620)
        OpPosture.LEAVE_DIPLOMATIC -> Color(0xFF19160F)
    }
    val mascotPose = when (order.posture) {
        OpPosture.LEAVE_DIPLOMATIC -> MascotState.Happy
        OpPosture.BIVOUAC_RECOVERY -> MascotState.Idle
        OpPosture.ASSAULT_FOCUS -> MascotState.Idle
        OpPosture.GARRISON_STEADY -> MascotState.Idle
    }

    Column(
        modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(cardBg)
            .border(1.dp, accent.copy(alpha = 0.48f), CardShape)
            .padding(14.dp)
    ) {
        // Antet: Casca în ținuta modului + titlu clar + buton discret „Schimbă”
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MascotStill(
                outfit = order.posture.outfit.copy(rank = soldierRankIndex),
                state = mascotPose,
                size = 54.dp
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    order.posture.badgeTitle,
                    style = monoLabel(9, 0.10f).copy(color = accent),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    order.posture.outfitLabel,
                    style = BodySmall.copy(color = TextPrimary, fontSize = 12.5.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0x1FFFFFFF))
                    .border(1.dp, StrokeCard, RoundedCornerShape(8.dp))
                    .pressable({ pickerOpen = !pickerOpen })
                    .padding(horizontal = 9.dp, vertical = 5.dp)
            ) {
                Text(
                    if (pickerOpen) "Închide" else "Schimbă",
                    style = BodyTiny.copy(color = TextSecondary)
                )
            }
        }

        if (pickerOpen) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (p in OpPosture.entries) {
                    val selected = p == order.posture
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) accent.copy(alpha = 0.22f) else Color(0x14FFFFFF))
                            .border(
                                1.dp,
                                if (selected) accent else StrokeCard,
                                RoundedCornerShape(8.dp)
                            )
                            .pressable({
                                pickerOpen = false
                                if (!selected) onSwitchPosture(p)
                            })
                            .padding(vertical = 7.dp, horizontal = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            p.shortChip,
                            style = BodyTiny.copy(color = if (selected) TextPrimary else TextSecondary, fontSize = 11.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (order.burnoutProtected) {
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0x26FF6B57))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "🛡️ Protecție somn scurt: azi menajăm energia",
                    style = BodyTiny.copy(color = Color(0xFFFFB3A6)),
                    maxLines = 2
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        Text(
            order.posture.calmLine,
            style = BodySmall.copy(color = TextSecondary, fontSize = 12.5.sp)
        )

        if (order.posture == OpPosture.LEAVE_DIPLOMATIC) {
            Spacer(Modifier.height(9.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color(0xFF11100C))
                    .border(1.dp, StrokeCard, RoundedCornerShape(9.dp))
                    .padding(horizontal = 11.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    order.eventText,
                    style = BodyStrong.copy(fontSize = 13.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text("DISEARĂ", style = monoLabel(8, 0.10f).copy(color = accent))
            }
        }

        if (order.objectives.isNotEmpty()) {
            Spacer(Modifier.height(9.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (obj in order.objectives) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color(0x16FFFFFF))
                            .pressable({ onToggleObjective(obj.id, !obj.done) })
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(if (obj.done) Color(0xFF2FBE71) else Color.Transparent)
                                .border(1.5.dp, if (obj.done) Color(0xFF2FBE71) else TextDim, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            if (obj.done) {
                                Text("✓", style = BodyTiny.copy(color = Color(0xFF0A0A0B), fontSize = 11.sp))
                            }
                        }
                        Spacer(Modifier.width(9.dp))
                        Text(
                            obj.text,
                            style = BodySmall.copy(
                                color = if (obj.done) TextDim else TextPrimary,
                                fontSize = 12.5.sp,
                                textDecoration = if (obj.done) TextDecoration.LineThrough else TextDecoration.None
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (obj.done) "✓" else "+15 pct",
                            style = monoLabel(8, 0.06f).copy(color = if (obj.done) Color(0xFF2FBE71) else Color(0xFFF3B952))
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        val padHour = "%02d:00".format(order.vulnerableHour)
        val actionLabel = when (order.posture) {
            OpPosture.ASSAULT_FOCUS ->
                if (order.actionDone) "✓ Scutul pe distrageri este activ" else "🛡️ Blochează aplicațiile distractive"
            OpPosture.GARRISON_STEADY ->
                if (order.actionDone) "✓ Paza de la $padHour e pregătită" else "🛡️ Pregătește paza pentru ora $padHour"
            OpPosture.BIVOUAC_RECOVERY ->
                if (order.actionDone) "✓ Respirație finalizată · Mai respiră 1 min" else "🌬️ Începe 1 minut de respirație (+25 pct)"
            OpPosture.LEAVE_DIPLOMATIC ->
                if (order.actionDone) "✓ Seara este protejată (0 alerte)" else "✨ Oprește alertele pe diseară (+25 pct)"
        }
        val btnFill = if (order.actionDone) Color(0xFF1B2B1E) else when (order.posture) {
            OpPosture.ASSAULT_FOCUS -> Color(0xFFFF6B57)
            OpPosture.GARRISON_STEADY -> Color(0xFF4A5D3A)
            OpPosture.BIVOUAC_RECOVERY -> Color(0xFF24374E)
            OpPosture.LEAVE_DIPLOMATIC -> Color(0xFFF3B952)
        }
        val btnContentColor = if (order.actionDone) Color(0xFF2FBE71) else when (order.posture) {
            OpPosture.ASSAULT_FOCUS, OpPosture.LEAVE_DIPLOMATIC -> Color(0xFF0A0A0B)
            OpPosture.GARRISON_STEADY, OpPosture.BIVOUAC_RECOVERY -> Color(0xFFF4F2EE)
        }

        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(btnFill)
                .then(
                    if (order.actionDone) Modifier.border(1.dp, Color(0x662FBE71), RoundedCornerShape(10.dp))
                    else Modifier
                )
                .pressable(onPrimaryAction)
                .padding(vertical = 10.dp, horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                actionLabel,
                style = BodyStrong.copy(color = btnContentColor, fontSize = 12.5.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
