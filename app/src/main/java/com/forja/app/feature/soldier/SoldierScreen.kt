package com.forja.app.feature.soldier

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DirectionsRun
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.SelfImprovement
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.forja.app.ForjaApp
import com.forja.app.core.designsystem.*
import com.forja.app.core.designsystem.components.*
import com.forja.app.core.soldier.Gear
import com.forja.app.core.soldier.GearItem
import com.forja.app.core.soldier.MissionStatus
import com.forja.app.core.soldier.Missions
import com.forja.app.core.soldier.Rank
import com.forja.app.core.soldier.Ranks
import com.forja.app.core.soldier.Slot
import com.forja.app.core.soldier.SoldierState
import com.forja.app.core.soldier.SoldierStore
import com.forja.app.core.util.Fmt
import kotlinx.coroutines.launch

private const val DETAILS =
    "Casca avansează în grad cu ce faci tu zilnic în FORJA. Nu bifezi nimic de mână: misiunile se citesc direct din jurnale — " +
        "ordinea în telefon (Inventar), o masă în jurnal, o tură de un kilometru, un antrenament încheiat, noaptea înregistrată, " +
        "cincisprezece minute de focus, un minut de respirație, paznicul Detox ținut, un loc nou pe hartă, un joc câștigat, " +
        "o comandă „Hei FORJA”, prezența și energia trimisă unui prieten. Fiecare misiune dă puncte o singură dată pe zi.\n\n" +
        "Punctele câștigate vreodată dau gradul (Recrut → Soldat → Fruntaș → Caporal → Sergent → … → General) și nu scad. " +
        "Soldul se cheltuie în garderobă: fiecare piesă are un grad de la care se poate purta și un preț. Fiecare grad nou vine " +
        "cu o piesă în dar, pusă direct pe Casca.\n\n" +
        "Seria: trei misiuni într-o zi fac o zi bună; șapte zile bune la rând aduc un bonus de 50 de puncte.\n\n" +
        "Ținuta se vede peste tot unde apare Casca: pe panou, în ghidaje și în notificări. Totul rămâne pe telefon."

private enum class CazarmaTab { Misiuni, Garderoba, Grade }

private val HearthOliveBg = Color(0xFF0E130B)
private val HearthAnvilDark = Color(0xFF161A13)

/**
 * „Cazarma” (Plan v3 — Vatra reactivă a Forjei + Casca autentică în uniformă + sub-taburi Misiuni | Garderobă | Grade):
 * Jarul vetrei și miezul Cascăi cresc în intensitate pe măsură ce bifezi misiunile reale ale zilei.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoldierScreen(onBack: () -> Unit, onOpenRoute: (String) -> Unit) {
    val context = LocalContext.current
    val app = remember { ForjaApp.from(context) }
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    val haptics = LocalHapticFeedback.current

    val state by SoldierStore.state.collectAsState()
    var today by remember { mutableStateOf<List<MissionStatus>>(emptyList()) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) scope.launch {
                try { today = Missions.sync(app, foreground = true).today } catch (_: Exception) { }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    SoldierPointsToast(state) { pts, names ->
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        toast.show("+$pts puncte: $names")
    }

    val rank = state.rank
    val next = Ranks.next(rank)
    val progress = Ranks.progress(state.earned)
    val day = Fmt.epochDay()
    val todayPoints = Missions.pointsOn(state, day)
    val doneToday = Missions.countMissions(state.doneOn(day))
    val heat = (doneToday.toFloat() / 6f).coerceIn(0.20f, 1f)

    var activeTab by rememberSaveable { mutableStateOf(CazarmaTab.Misiuni) }
    var slot by remember { mutableStateOf(Slot.HEAD) }
    var buying by remember { mutableStateOf<GearItem?>(null) }
    var celebrate by remember { mutableStateOf(false) }
    LaunchedEffect(state.promotionPending) { if (state.promotionPending) celebrate = true }

    val missions = remember(today, state, day) {
        if (today.isNotEmpty()) today else Missions.all.map { m ->
            val isDone = m.id in state.doneOn(day)
            MissionStatus(m, isDone, progress = if (isDone) 1f else 0f, detail = if (isDone) "Îndeplinită azi" else "În așteptare")
        }
    }

    Box(Modifier.fillMaxSize().topoBackground(decor = false)) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 40.dp)
        ) {
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ModuleHeader(
                    stamp = "CAZARMA",
                    title = "Casca, ${rank.name}",
                    modifier = Modifier.weight(1f),
                    titleStyle = TitleModule.copy(fontSize = 26.sp),
                    reveal = false
                )
                Spacer(Modifier.width(12.dp))
                SecondaryButton("Închide", onClick = onBack, modifier = Modifier.semantics { role = Role.Button }, padV = 8.dp)
            }

            Spacer(Modifier.height(12.dp))

            // ── Scena Vetrei Forjei: Casca autentică în uniformă pe jar reactiv la misiunile zilei ──
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(294.dp)
                    .clip(CardShape)
                    .background(HearthOliveBg)
                    .border(
                        1.dp,
                        if (doneToday >= Missions.GOOD_DAY) Color(0x6690A873) else StrokeCardStrong,
                        CardShape
                    )
            ) {
                // Vatra desenată sub tălpile Cascăi: halou de cărbune aprins + linia nicovalei
                Canvas(Modifier.fillMaxSize()) {
                    val hearthCenter = Offset(size.width * 0.5f, size.height * 0.64f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to EmberWarm.copy(alpha = 0.14f + 0.20f * heat),
                            0.52f to Accent.copy(alpha = 0.16f + 0.12f * heat),
                            1f to Color.Transparent,
                            center = hearthCenter,
                            radius = size.width * 0.62f
                        ),
                        radius = size.width * 0.62f,
                        center = hearthCenter
                    )
                    // Piedestalul / vatra de sub tălpi
                    val pedW = size.width * 0.48f
                    val pedH = 10.dp.toPx()
                    val pedTop = size.height * 0.66f
                    drawRoundRect(
                        color = HearthAnvilDark,
                        topLeft = Offset((size.width - pedW) / 2f, pedTop),
                        size = Size(pedW, pedH),
                        cornerRadius = CornerRadius(3.dp.toPx())
                    )
                    val emberW = pedW * (0.45f + 0.55f * heat)
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            listOf(Color.Transparent, EmberHot.copy(alpha = 0.45f + 0.45f * heat), Color.Transparent)
                        ),
                        topLeft = Offset((size.width - emberW) / 2f, pedTop),
                        size = Size(emberW, 2.dp.toPx()),
                        cornerRadius = CornerRadius(1.dp.toPx())
                    )
                }

                EmberField(
                    Modifier.fillMaxSize(),
                    count = (16 + doneToday * 4).coerceAtMost(44),
                    alpha = (0.35f + 0.45f * heat).coerceIn(0.3f, 0.85f),
                    speed = 0.55f + 0.50f * heat
                )

                Mascot(
                    state = when {
                        celebrate -> MascotState.Happy
                        doneToday >= Missions.GOOD_DAY -> MascotState.Happy
                        else -> MascotState.Idle
                    },
                    size = 182.dp,
                    emberHeat = heat,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 18.dp),
                    onTap = { toast.show(mascotLine(state, doneToday)) },
                    description = "Casca în uniformă. Atinge pentru raportul zilei."
                )

                StampLabel(
                    rank.name.uppercase(),
                    modifier = Modifier.align(Alignment.TopStart).padding(14.dp),
                    rotationDeg = -4f,
                    fontSize = if (rank.name.length > 13) 10 else 11,
                    appear = false
                )
                PointsChip(state.balance, Modifier.align(Alignment.TopEnd).padding(12.dp))

                Column(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Surface0.copy(alpha = 0.82f), Surface0.copy(alpha = 0.94f))
                            )
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Text(
                        mascotLine(state, doneToday),
                        style = BodySmall.copy(color = TextPrimary, fontSize = 12.sp, lineHeight = 16.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${state.earned} PUNCTE CÂȘTIGATE", style = monoLabel(9, 0.12f).copy(color = TextSecondary), maxLines = 1)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (next != null) "ÎNCĂ ${next.minPoints - state.earned} · ${next.name.uppercase()}" else "GRADUL CEL MAI ÎNALT",
                            style = monoLabel(9, 0.12f).copy(color = Accent2),
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                    ProgressBar(progress, Modifier.fillMaxWidth(), height = 5.dp)
                }
            }

            Spacer(Modifier.height(14.dp))

            // ── Sub-taburi Cazarmă: Misiuni | Garderobă | Grade ──
            CazarmaTabs(
                active = activeTab,
                missionsMeta = "$doneToday/${Missions.all.size}",
                gearMeta = "${state.owned.size}/${Gear.all.size}",
                rankMeta = "${rank.index + 1}/${Ranks.all.size}",
                onSelect = { activeTab = it }
            )

            Spacer(Modifier.height(16.dp))

            when (activeTab) {
                CazarmaTab.Misiuni -> {
                    MissionsBriefingSection(
                        missions = missions,
                        state = state,
                        todayPoints = todayPoints,
                        doneToday = doneToday,
                        onMissionClick = { m ->
                            val r = m.mission.route
                            if (m.done) toast.show("${m.mission.title}: îndeplinită azi (+${m.mission.points} puncte).")
                            else if (r != null) onOpenRoute(r)
                            else toast.show("Se bifează automat când deschizi FORJA.")
                        }
                    )
                }

                CazarmaTab.Garderoba -> {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        SectionLabel("Garderoba Cascăi")
                        Spacer(Modifier.weight(1f))
                        Text("${state.owned.size} DIN ${Gear.all.size} PIESE", style = monoLabel(9, 0.12f).copy(color = TextDim))
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        Slot.entries.forEach { s ->
                            SlotChip(s.label, s == slot, worn = state.equipped[s] != null) { slot = s }
                            Spacer(Modifier.width(6.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    val items = Gear.inSlot(slot)
                    items.chunked(3).forEach { row ->
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max)) {
                            row.forEachIndexed { i, item ->
                                GearTile(item, state, Modifier.weight(1f).fillMaxHeight().padding(end = if (i < 2) 8.dp else 0.dp)) {
                                    val equipped = state.equipped[item.slot] == item.id
                                    when {
                                        equipped -> scope.launch { SoldierStore.equip(app, item.slot, null); toast.show("Jos: ${item.name}.") }
                                        item.id in state.owned -> scope.launch {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            SoldierStore.equip(app, item.slot, item.id); toast.show("Pe Casca: ${item.name}.")
                                        }
                                        state.rank.index < item.rank -> toast.show("${item.name} se deblochează la gradul de ${Ranks.byIndex(item.rank).name}.")
                                        else -> buying = item
                                    }
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f).padding(end = 8.dp)) }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }

                CazarmaTab.Grade -> {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        SectionLabel("Scara gradelor")
                        Spacer(Modifier.weight(1f))
                        Text("${state.earned} PUNCTE TOTALE", style = monoLabel(9, 0.12f).copy(color = Accent2))
                    }
                    Spacer(Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Ranks.all.forEach { r ->
                            RankLadderRow(r, state)
                        }
                    }
                }
            }
        }
    }

    buying?.let { item ->
        BuySheet(item, state, onBuy = {
            scope.launch {
                val ok = SoldierStore.buy(app, item.id)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                toast.show(if (ok) "Gata: ${item.name} e deja pe Casca." else "Nu s-a putut cumpăra.")
                buying = null
            }
        }, onClose = { buying = null })
    }
    if (celebrate) {
        PromotionSheet(state.rank, onClose = {
            celebrate = false
            scope.launch { SoldierStore.promotionSeen(app) }
        })
    }
}

/** Vorba Cascăi în vocea FORJA (Tone.kt — fără semne de exclamare, camarad calm). */
private fun mascotLine(s: SoldierState, done: Int): String = when {
    done == 0 -> "Vatra așteaptă prima scânteie. O masă, o tură sau ordine în telefon."
    done < Missions.GOOD_DAY -> "Focul s-a aprins: $done ${if (done == 1) "misiune" else "misiuni"}. Încă ${Missions.GOOD_DAY - done} pentru o zi bună."
    done < 6 -> "Zi bună în forjă: $done misiuni încheiate. Seria ține ritmul."
    else -> "Jar puternic de ${s.rank.name}: $done misiuni duse la capăt azi."
}

@Composable
private fun CazarmaTabs(
    active: CazarmaTab,
    missionsMeta: String,
    gearMeta: String,
    rankMeta: String,
    onSelect: (CazarmaTab) -> Unit
) {
    val entries = listOf(
        Triple(CazarmaTab.Misiuni, "MISIUNI", missionsMeta),
        Triple(CazarmaTab.Garderoba, "GARDEROBĂ", gearMeta),
        Triple(CazarmaTab.Grade, "GRADE", rankMeta)
    )
    Row(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(Surface1)
            .border(1.dp, StrokeCard, CardShape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        entries.forEach { (tab, label, meta) ->
            val selected = tab == active
            Row(
                Modifier
                    .weight(1f)
                    .clip(ChipShape)
                    .background(if (selected) TabPillActive else Color.Transparent)
                    .border(1.dp, if (selected) Color(0x806F855A) else Color.Transparent, ChipShape)
                    .semantics { role = Role.Tab; contentDescription = "$label $meta" }
                    .pressable({ onSelect(tab) })
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    label,
                    style = monoLabel(10, 0.08f).copy(color = if (selected) OnAccent else TextSecondary),
                    maxLines = 1
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    meta,
                    style = monoLabel(8, 0.04f).copy(color = if (selected) Accent2 else TextDim),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun MissionsBriefingSection(
    missions: List<MissionStatus>,
    state: SoldierState,
    todayPoints: Int,
    doneToday: Int,
    onMissionClick: (MissionStatus) -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SectionLabel("Misiunile de azi")
        Spacer(Modifier.weight(1f))
        Text(
            "+$todayPoints AZI · $doneToday DIN ${Missions.all.size}",
            style = monoLabel(9, 0.12f).copy(color = if (doneToday > 0) Accent2 else TextDim)
        )
        Spacer(Modifier.width(8.dp))
        InfoDot(text = DETAILS, title = "Casca în uniformă", size = 20)
    }

    Spacer(Modifier.height(10.dp))

    // Cardul seriei de 7 zile bune (+50 puncte bonus)
    val streakCycle = state.streak % 7
    val todayGood = doneToday >= Missions.GOOD_DAY
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(Surface1)
            .border(1.dp, StrokeCard, CardShape)
            .padding(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (state.streak > 0) "Seria activă: ${state.streak} ${if (state.streak == 1) "zi bună" else "zile bune"}"
                else "Zi bună: cel puțin ${Missions.GOOD_DAY} misiuni",
                style = BodyStrong.copy(fontSize = 13.sp, color = TextPrimary)
            )
            Text(
                "+${Missions.STREAK_BONUS} LA 7 ZILE",
                style = monoLabel(8, 0.12f).copy(color = EmberHot)
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            repeat(7) { idx ->
                val filled = idx < streakCycle || (state.streak > 0 && streakCycle == 0 && todayGood)
                Box(
                    Modifier
                        .weight(1f)
                        .height(5.dp)
                        .clip(ChipShape)
                        .background(if (filled) Accent2 else Surface2)
                )
            }
        }
    }

    Spacer(Modifier.height(12.dp))

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        missions.forEach { m ->
            MissionBriefRow(m = m, onClick = { onMissionClick(m) })
        }
    }
}

@Composable
private fun MissionBriefRow(m: MissionStatus, onClick: () -> Unit) {
    val done = m.done
    val frac = m.progress.coerceIn(0f, 1f)
    val hasPartial = !done && frac > 0.01f
    val featuredCleanup = m.mission.id == "cleanup" && !done

    Row(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(
                when {
                    done -> Color(0x1C6F855A)
                    featuredCleanup -> HearthOliveBg
                    else -> Surface1
                }
            )
            .border(
                1.dp,
                when {
                    done -> Color(0x526F855A)
                    featuredCleanup -> Color(0x4590A873)
                    else -> StrokeCard
                },
                CardShape
            )
            .semantics {
                role = Role.Button
                contentDescription = "${m.mission.title}, ${m.mission.points} puncte, ${if (done) "bifată" else "nebifată"}"
            }
            .pressable(onClick, scaleDown = 0.985f)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(ChipShape)
                .background(if (done) Positive.copy(alpha = 0.20f) else Surface2)
                .border(1.dp, if (done) Positive.copy(alpha = 0.65f) else StrokeCardStrong, ChipShape),
            contentAlignment = Alignment.Center
        ) {
            if (done) {
                Icon(Icons.Filled.Check, contentDescription = null, tint = Positive, modifier = Modifier.size(16.dp))
            } else {
                Icon(
                    missionIcon(m.mission.id),
                    contentDescription = null,
                    tint = if (featuredCleanup || hasPartial) EmberHot else Accent2,
                    modifier = Modifier.size(17.dp)
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(Modifier.weight(1f)) {
            Text(
                m.mission.title,
                style = BodyStrong.copy(fontSize = 14.sp, color = if (done) TextPrimary else TextPrimary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (m.detail.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    m.detail,
                    style = monoLabel(9, 0.06f).copy(
                        color = when {
                            done -> Accent2
                            hasPartial -> EmberHot
                            else -> TextDim
                        }
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (hasPartial || done) {
                Spacer(Modifier.height(6.dp))
                ProgressBar(
                    progress = if (done) 1f else frac,
                    modifier = Modifier.fillMaxWidth(),
                    height = 3.dp,
                    track = Surface2
                )
            }
        }

        Spacer(Modifier.width(10.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .clip(ChipShape)
                    .background(if (done) Color(0x266F855A) else Surface2)
                    .border(1.dp, if (done) Color(0x596F855A) else StrokeCardStrong, ChipShape)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    "+${m.mission.points}",
                    style = monoLabel(10, 0.08f).copy(color = if (done) Accent2 else EmberHot)
                )
            }
            if (!done && m.mission.route != null) {
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = TextDim, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun RankLadderRow(r: Rank, state: SoldierState) {
    val current = r.index == state.rank.index
    val reached = r.index <= state.rank.index
    val gifts = remember(r.index) { Gear.giftsOf(r.index) }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(if (current) Color(0x1F6F855A) else Surface1)
            .border(1.dp, if (current) Color(0x996F855A) else StrokeCard, CardShape)
            .alpha(if (reached) 1f else 0.65f)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RankBadge(r.index, size = 42.dp, highlight = current)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(r.name, style = BodyStrong.copy(fontSize = 15.sp, color = TextPrimary))
            val giftLine = if (gifts.isNotEmpty()) "Dar: ${gifts.joinToString(", ") { it.name }}" else "Insignă de grad pe uniformă"
            Text(giftLine, style = BodyTiny.copy(color = TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            when {
                current -> "GRAD ACTIV"
                reached -> "ATINS"
                else -> "${r.minPoints} PCT"
            },
            style = monoLabel(9, 0.12f).copy(color = if (current) Accent2 else if (reached) Positive else TextDim)
        )
    }
}

@Composable
private fun PointsChip(balance: Int, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(ChipShape)
            .background(Color(0xCC0D1207))
            .border(1.dp, Color(0x5990A873), ChipShape)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .semantics { contentDescription = "Sold: $balance puncte de cheltuit în garderobă" },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.Star, contentDescription = null, tint = EmberHot, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text("$balance", style = BodyStrong.copy(fontSize = 15.sp, color = TextPrimary))
        Spacer(Modifier.width(4.dp))
        Text("SOLD", style = monoLabel(8, 0.14f).copy(color = TextSecondary))
    }
}

private fun missionIcon(id: String): ImageVector = when (id) {
    "cleanup" -> Icons.Outlined.Folder
    "meal", "meals3" -> Icons.Outlined.Restaurant
    "move", "move5" -> Icons.Outlined.DirectionsRun
    "workout" -> Icons.Outlined.FitnessCenter
    "sleep" -> Icons.Outlined.Bedtime
    "focus" -> Icons.Outlined.SelfImprovement
    "breath" -> Icons.Outlined.Air
    "detox" -> Icons.Outlined.Shield
    "place" -> Icons.Outlined.Place
    "game" -> Icons.Outlined.SportsEsports
    "voice" -> Icons.Outlined.Mic
    "energy" -> Icons.Outlined.Bolt
    else -> Icons.Outlined.Flag
}

@Composable
private fun SlotChip(label: String, selected: Boolean, worn: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(ChipShape)
            .background(if (selected) TabPillActive else Surface2)
            .border(1.dp, if (selected) Color(0x996F855A) else StrokeCardStrong, ChipShape)
            .semantics { role = Role.Button; contentDescription = label + if (selected) ", selectat" else "" }
            .pressable(onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (worn) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(Accent2))
            Spacer(Modifier.width(6.dp))
        }
        Text(label.uppercase(), style = monoLabel(10, 0.10f).copy(color = if (selected) Accent2 else TextSecondary))
    }
}

@Composable
private fun GearTile(item: GearItem, state: SoldierState, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val equipped = state.equipped[item.slot] == item.id
    val owned = item.id in state.owned
    val locked = !owned && state.rank.index < item.rank
    val status = when {
        equipped -> "PE CASCA"
        owned -> "ÎN DOTARE"
        locked -> Ranks.byIndex(item.rank).name.uppercase()
        else -> "${item.cost} PUNCTE"
    }
    val statusColor = when {
        equipped -> Positive
        owned -> TextSecondary
        locked -> TextDim
        else -> EmberHot
    }
    Column(
        modifier
            .clip(CardShape)
            .background(Surface1)
            .border(1.dp, if (equipped) Color(0x996F855A) else StrokeCard, CardShape)
            .semantics { role = Role.Button; contentDescription = "${item.name}, " + if (locked) "de la gradul de ${Ranks.byIndex(item.rank).name}" else status.lowercase() }
            .pressable(onClick, scaleDown = 0.97f)
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            MascotStill(outfit = state.outfit.with(item.slot, item.id), size = 74.dp, modifier = Modifier.alpha(if (locked) 0.45f else 1f))
            if (locked) Icon(Icons.Outlined.Lock, contentDescription = null, tint = TextSecondary, modifier = Modifier.align(Alignment.TopEnd).size(14.dp))
            if (equipped) Box(Modifier.align(Alignment.TopEnd).size(18.dp).clip(CircleShape).background(Positive), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(11.dp))
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(item.name, style = BodyStrong.copy(fontSize = 11.sp, lineHeight = 14.sp), maxLines = 3, textAlign = TextAlign.Center)
        Spacer(Modifier.height(2.dp))
        Text(status, style = monoLabel(8, 0.06f).copy(color = statusColor), maxLines = 3, textAlign = TextAlign.Center)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BuySheet(item: GearItem, state: SoldierState, onBuy: () -> Unit, onClose: () -> Unit) {
    val canPay = state.balance >= item.cost
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Surface1, shape = SheetShape) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(item.slot.label.uppercase(), style = monoLabel(9, 0.14f).copy(color = Accent2))
            Spacer(Modifier.height(4.dp))
            Text(item.name, style = TitleModule.copy(fontSize = 24.sp))
            Spacer(Modifier.height(8.dp))
            MascotStill(outfit = state.outfit.with(item.slot, item.id), size = 150.dp)
            Spacer(Modifier.height(8.dp))
            Text(
                if (canPay) "${item.cost} puncte din ${state.balance}. Rămân ${state.balance - item.cost}."
                else "Costă ${item.cost} puncte; ai ${state.balance}. Mai ai nevoie de ${item.cost - state.balance}.",
                style = Body.copy(color = TextSecondary), textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            PrimaryButton(if (canPay) "Cumpără și pune" else "Nu ajung punctele", onClick = onBuy, enabled = canPay, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            SecondaryButton("Nu acum", onClick = onClose, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** „Avansat în grad”: Casca fericită pe jar, gradul nou și darul lui. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromotionSheet(rank: Rank, onClose: () -> Unit) {
    val gifts = remember(rank) { Gear.giftsOf(rank.index) }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(Unit) { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Surface1, shape = SheetShape) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                EmberField(Modifier.fillMaxSize(), count = 40, alpha = 0.8f, speed = 1.3f)
                PopIn { Mascot(state = MascotState.Happy, size = 176.dp, emberHeat = 1f) }
            }
            StampLabel("AVANSAT ÎN GRAD", rotationDeg = -4f, fontSize = 12)
            Spacer(Modifier.height(8.dp))
            Text(rank.name, style = TitleModule.copy(fontSize = 30.sp))
            Spacer(Modifier.height(8.dp))
            Text(
                if (gifts.isEmpty()) "Ai ajuns la gradul de ${rank.name}. Insigna nouă e pe piept."
                else "Ai ajuns la gradul de ${rank.name}. În dar: ${gifts.joinToString(" și ") { it.name.lowercase() }} — deja pe Casca.",
                style = Body.copy(color = TextSecondary), textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(18.dp))
            PrimaryButton("La post", onClick = onClose, modifier = Modifier.fillMaxWidth())
        }
    }
}
