package com.forja.app.feature.focus

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forja.app.ForjaApp
import com.forja.app.core.data.db.FocusRuleEntity
import com.forja.app.core.data.db.FocusSessionEntity
import com.forja.app.core.designsystem.*
import com.forja.app.core.designsystem.components.*
import com.forja.app.core.focus.FocusCoach
import com.forja.app.core.focus.FocusJournal
import com.forja.app.core.focus.FocusMonitorService
import com.forja.app.core.focus.FocusRecap
import com.forja.app.core.util.Fmt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

// Carduri „sticlă verde": lasă fundalul natural să respire, dar textul rămâne lizibil.
private val FocusCardFill = Color(0xE60E130B)
private val FocusCardStroke = Color(0x2E90A873)

/** Ghidajul primei vizite (≤ 90 de caractere pe pas): ordinul de sub titlu și subtitlurile stau aici, nu pe ecran. */
private val FOCUS_STEPS = listOf(
    CoachStep("focus.copac", "Copacul crește cât ții Focus pornit. Dacă renunți, se ofilește."),
    CoachStep("focus.detox", "Detox digital: totul în pauză, în afară de telefon, mesaje și FORJA."),
    CoachStep("focus.porneste", "Aici pornești paza. Prima dată, Android îți cere două accese.", MascotState.Thinking),
    CoachStep("focus.consemnate", "Consemnezi o aplicație până la o oră. Paznicul o oprește până atunci.", MascotState.Happy)
)

/** Focus: respirație 4,6s, blocare onestă cu UsageStats, timp de ecran real. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusScreen(onOpenCleanup: () -> Unit = {}) {
    val context = LocalContext.current
    val app = remember { ForjaApp.from(context) }
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current

    val rules by app.db.focusDao().rules().collectAsState(initial = emptyList())
    var hasUsage by remember { mutableStateOf(FocusMonitorService.hasUsageAccess(context)) }
    var hasOverlay by remember { mutableStateOf(android.provider.Settings.canDrawOverlays(context)) }
    var hasGuard by remember { mutableStateOf(com.forja.app.core.detox.ForjaGuardService.isEnabled(context)) }
    var hasDnd by remember { mutableStateOf(com.forja.app.core.focus.FocusContactShield.hasDndAccess(context)) }
    var hasNotifAccess by remember { mutableStateOf(com.forja.app.core.focus.FocusContactShield.hasNotifListenerAccess(context)) }
    var guardWizardStep by remember { mutableStateOf(0) }
    var overlayOpen by remember { mutableStateOf(false) }
    var focusActive by remember { mutableStateOf(false) }
    var permOpen by remember { mutableStateOf(false) }
    var pickerOpen by remember { mutableStateOf(false) }
    var screenTimeMin by remember { mutableStateOf(-1) }
    var opensToday by remember { mutableStateOf(-1) }
    var topApps by remember { mutableStateOf<List<Triple<String, Int, Float>>>(emptyList()) }
    var weekMinutes by remember { mutableStateOf<List<Int>>(emptyList()) }
    val detoxUntil by app.prefs.detoxUntil.collectAsState(initial = 0L)
    val lastEndedSession by app.db.focusSessionDao().lastEnded().collectAsState(initial = null)
    val recapDismissed by app.prefs.focusRecapDismissed.collectAsState(initial = 0L)
    val recapCaptures by remember(lastEndedSession?.id) {
        val sid = lastEndedSession?.id
        if (sid != null) app.db.focusCaptureDao().observeForSession(sid) else flowOf(emptyList())
    }.collectAsState(initial = emptyList())
    val recentFocusSessions by remember {
        app.db.focusSessionDao().since(System.currentTimeMillis() - 8L * 86_400_000L)
    }.collectAsState(initial = emptyList())
    val liveRevision by FocusJournal.liveRevision.collectAsState()

    var tick by remember { mutableStateOf(0L) }
    var liveTick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        focusActive = app.prefs.focusActive.first()
        while (true) { kotlinx.coroutines.delay(30_000); tick++ }
    }
    LaunchedEffect(focusActive, detoxUntil) {
        if (focusActive || detoxUntil > System.currentTimeMillis()) {
            while (true) {
                kotlinx.coroutines.delay(2_000)
                liveTick++
            }
        }
    }
    // Pornit / oprit din altă parte („Hei FORJA, pornește focusul"): ecranul se ține după preferință.
    val focusActivePref by app.prefs.focusActive.collectAsState(initial = false)
    LaunchedEffect(focusActivePref) { focusActive = focusActivePref }
    // Raportul de utilizare — azi + săptămâna, per aplicație (à la Digital Detox).
    LaunchedEffect(hasUsage, tick) {
        if (hasUsage) {
            try {
                val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
                val pm = context.packageManager
                val start = Fmt.startOfDayMillis()
                val now = System.currentTimeMillis()
                val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, now)
                val perApp = HashMap<String, Long>()
                stats.filter { it.lastTimeUsed >= start }.forEach {
                    perApp[it.packageName] = (perApp[it.packageName] ?: 0L) + it.totalTimeInForeground
                }
                perApp.remove(context.packageName)
                val total = perApp.values.sum()
                screenTimeMin = (total / 60000).toInt()
                val top = perApp.entries
                    .filter { it.value >= 60_000 }
                    .sortedByDescending { it.value }
                    .take(6)
                val maxV = top.firstOrNull()?.value?.coerceAtLeast(1) ?: 1
                topApps = top.mapNotNull { e ->
                    val label = try {
                        pm.getApplicationLabel(pm.getApplicationInfo(e.key, 0)).toString()
                    } catch (_: Exception) { return@mapNotNull null }
                    Triple(label, (e.value / 60000).toInt(), e.value.toFloat() / maxV)
                }
                // Deschideri azi
                var opens = 0
                val events = usm.queryEvents(start, now)
                val ev = android.app.usage.UsageEvents.Event()
                var lastPkg = ""
                while (events.hasNextEvent()) {
                    events.getNextEvent(ev)
                    if (ev.eventType == android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED && ev.packageName != lastPkg) {
                        opens++; lastPkg = ev.packageName
                    }
                }
                opensToday = opens
                // Săptămâna: 7 zile de total
                weekMinutes = (6 downTo 0).map { ago ->
                    val ds = Fmt.startOfDayMillis(ago.toLong())
                    val de = ds + 24 * 3600_000
                    val dayStats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, ds, minOf(de, now))
                    val m = HashMap<String, Long>()
                    dayStats.filter { it.lastTimeUsed in ds until de }.forEach {
                        m[it.packageName] = maxOf(m[it.packageName] ?: 0L, it.totalTimeInForeground)
                    }
                    m.remove(context.packageName)
                    (m.values.sum() / 60000).toInt()
                }
            } catch (_: Exception) { screenTimeMin = -1 }
        }
    }

    // Reîmprospătează permisiunile la fiecare revenire pe ecran.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                hasUsage = FocusMonitorService.hasUsageAccess(context)
                hasOverlay = android.provider.Settings.canDrawOverlays(context)
                hasGuard = com.forja.app.core.detox.ForjaGuardService.isEnabled(context)
                hasDnd = com.forja.app.core.focus.FocusContactShield.hasDndAccess(context)
                hasNotifAccess = com.forja.app.core.focus.FocusContactShield.hasNotifListenerAccess(context)
                com.forja.app.core.focus.FocusContactShield.refreshStats(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    fun ensureBlockingPermissions(onReady: () -> Unit) {
        when {
            !hasUsage -> permOpen = true
            !hasOverlay -> overlayOpen = true
            !hasGuard -> guardWizardStep = 1
            else -> onReady()
        }
    }

    CoachMarks(screen = "focus", steps = FOCUS_STEPS) {
        Box(Modifier.fillMaxSize().background(Surface0)) {
            VideoSurface(
                url = "",
                posterUrl = com.forja.app.core.media.Media.mediaUrl("snd_stream.jpg")
                    ?: "https://t3.ftcdn.net/jpg/10/16/02/48/500_F_1016024842_sVPfKb4a4gZkZ7XjEjnGtdkeYz1eF2Gz.jpg",
                modifier = Modifier.fillMaxSize()
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x8C0A0A0B))
            )

            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 130.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(8.dp))
                // Antetul postului: ștampila și numele filei; ordinul de odinioară stă acum în ghidaj.
                ModuleHeader(
                    stamp = "POST DE PAZĂ",
                    title = "Focus",
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(20.dp))

                // Recap de la finalul ultimei sesiuni (Focus sau Detox): aplicații + capturi locale de ecran.
                val detoxOn = detoxUntil > System.currentTimeMillis()
                val activeKindRunning = when (lastEndedSession?.kind) {
                    "detox" -> detoxOn
                    "focus" -> focusActive
                    else -> false
                }
                val showRecap = remember(lastEndedSession, recapDismissed, recapCaptures.size, activeKindRunning, tick) {
                    FocusRecap.shouldShow(
                        session = lastEndedSession,
                        dismissedId = recapDismissed,
                        capturesCount = recapCaptures.size,
                        now = System.currentTimeMillis(),
                        activeKindRunning = activeKindRunning
                    )
                }
                if (showRecap && lastEndedSession != null) {
                    FocusRecapCard(
                        session = lastEndedSession!!,
                        captures = recapCaptures,
                        onDismiss = {
                            val sid = lastEndedSession!!.id
                            scope.launch { app.prefs.setFocusRecapDismissed(sid) }
                        },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp)
                    )
                }

                // Paznicul Detox: serviciul de accesibilitate care protejează sesiunea de Focus.
                if (!hasGuard) {
                    ForjaCard(Modifier.fillMaxWidth().padding(bottom = 16.dp), fill = Color(0x266F855A), stroke = Color(0x596F855A)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            MascotStill(
                                outfit = com.forja.app.core.soldier.Outfit.NONE,
                                state = MascotState.Thinking,
                                size = 56.dp
                            )
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Paznicul Detox se pregătește de serviciu",
                                    style = BodyStrong.copy(fontSize = 14.sp)
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    "Activează serviciul FORJA pentru a porni funcțiile de protecție ale sesiunii tale de Focus.",
                                    style = BodySmall.copy(color = TextSecondary, fontSize = 13.sp, lineHeight = 17.sp)
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Necesită serviciul: blocarea aplicațiilor consemnate · ecranul de pauză · paza cuvintelor de adicție",
                            style = BodyTiny.copy(color = TextDim, lineHeight = 15.sp)
                        )
                        Spacer(Modifier.height(10.dp))
                        PrimaryButton("Pornește serviciul (3 pași)", small = true, onClick = { guardWizardStep = 1 }, modifier = Modifier.fillMaxWidth())
                    }
                }

                // Pădurea de azi — copaci care cresc cât te ții de focus, se ofilesc la renunțare
                val forest by app.prefs.focusForest.collectAsState(initial = Triple(0, 0, 0))
                Box(Modifier.coachTarget("focus.copac")) {
                    FocusForest(grown = forest.first, withered = forest.second, partialSecs = forest.third)
                }

                // Contor LIVE în timpul sesiunii active (încercări blocate, focus efectiv, Auto-Home 3s)
                val liveStats = remember(focusActive, detoxOn, liveRevision, liveTick) {
                    if (focusActive || detoxOn) FocusJournal.liveStats(context) else null
                }
                if (focusActive || detoxOn) {
                    Spacer(Modifier.height(16.dp))
                    FocusLiveSessionCard(
                        live = liveStats,
                        detoxOn = detoxOn,
                        detoxUntil = detoxUntil,
                        activeRules = rules.filter { it.enabled },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(Modifier.height(22.dp))
                val activeRule = rules.firstOrNull { it.enabled }
                if (activeRule != null) {
                    Text(
                        "${activeRule.label} e consemnat până la ${"%02d:%02d".format(activeRule.untilHour, activeRule.untilMinute)}.",
                        style = Body.copy(fontSize = 15.sp, color = TextPrimary),
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Text(
                    if (screenTimeMin >= 0)
                        "Ecran azi · ${Fmt.durationHm(screenTimeMin)}" +
                            (if (opensToday >= 0) " · $opensToday deschideri" else "")
                    else "Ecran azi · fără acces",
                    style = monoLabel(9, 0.12f).copy(color = Accent2)
                )

                // Un singur citat cald pe ecran — același toată ziua, altul mâine.
                Spacer(Modifier.height(18.dp))
                WarmQuote(Tone.ofDay(Tone.focus), Modifier.fillMaxWidth())

                Spacer(Modifier.height(20.dp))

                // Detox digital: totul în pauză, în afară de esențiale (telefon, mesaje, FORJA).
                ForjaCard(Modifier.coachTarget("focus.detox").fillMaxWidth(), fill = FocusCardFill, stroke = FocusCardStroke) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Detox digital", style = BodyStrong.copy(fontSize = 15.sp), modifier = Modifier.weight(1f))
                        if (detoxOn) {
                            val left = ((detoxUntil - System.currentTimeMillis()) / 60000).toInt() + tick.toInt() * 0
                            Text(
                                "mai sunt ${Fmt.durationHm(left.coerceAtLeast(1))}".uppercase(),
                                style = monoLabel(9, 0.12f).copy(color = Accent2)
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (detoxOn) {
                        SecondaryButton("Oprește detoxul", onClick = {
                            scope.launch {
                                app.prefs.setDetoxUntil(0L)
                                app.prefs.witherFocusTree()
                                try { FocusJournal.end(app, "detox", "user") } catch (_: Exception) { }
                                com.forja.app.core.focus.FocusSoundEngine.onSessionEnded(context)
                                toast.show("Detox oprit. Cât ai rezistat, contează.")
                            }
                        }, modifier = Modifier.fillMaxWidth())
                    } else {
                        Row {
                            listOf(30, 60, 120).forEach { min ->
                                SecondaryButton(
                                    if (min < 120) "$min min" else "2 ore",
                                    onClick = {
                                        ensureBlockingPermissions {
                                            scope.launch {
                                                app.prefs.setDetoxUntil(System.currentTimeMillis() + min * 60_000L)
                                                FocusMonitorService.start(context)
                                                toast.show("Detox pornit. Schimbul a început. Ne vedem peste ${Fmt.durationHm(min)}.")
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f).padding(end = if (min < 120) 8.dp else 0.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // Sunete Focus generate local (0 internet, 0 reclame): Foc în forjă, Ploaie, Brown Noise, Binaural 40 Hz.
                FocusSoundCard(
                    cardFill = FocusCardFill,
                    cardStroke = FocusCardStroke
                )

                Spacer(Modifier.height(16.dp))

                // Scut contacte: blochează apelurile și mesajele (SMS + WhatsApp) în afara contactelor X și Y alese.
                FocusContactShieldCard(
                    app = app,
                    hasDnd = hasDnd,
                    hasNotifAccess = hasNotifAccess,
                    focusOrDetoxRunning = focusActive || detoxOn,
                    tick = tick
                )

                Spacer(Modifier.height(20.dp))

                // Istoric zilnic și săptămânal (7 zile) pentru urmărirea progresului Focus
                val progressHistory = remember(recentFocusSessions, liveRevision, tick) {
                    val distMap = FocusJournal.distractedMapFor(context, recentFocusSessions.map { it.id })
                    FocusCoach.buildProgressHistory(
                        sessions = recentFocusSessions,
                        distractedSecBySession = distMap,
                        nowMs = System.currentTimeMillis()
                    )
                }
                FocusProgressHistoryCard(
                    history = progressHistory,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp)
                )

                // Raportul de azi — pe aplicații
                if (hasUsage && topApps.isNotEmpty()) {
                    NatureSectionHeader("Raportul de azi")
                    Spacer(Modifier.height(8.dp))
                    ForjaCard(Modifier.fillMaxWidth(), fill = FocusCardFill, stroke = FocusCardStroke) {
                        topApps.forEachIndexed { i, (label, min, frac) ->
                            Column(Modifier.padding(bottom = if (i < topApps.size - 1) 10.dp else 0.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(label, style = BodyStrong.copy(fontSize = 13.sp), maxLines = 1, modifier = Modifier.weight(1f))
                                    Text(Fmt.durationHm(min), style = BodySmall.copy(color = TextSecondary))
                                }
                                Spacer(Modifier.height(4.dp))
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
                                        .clip(CircleShape)
                                        .background(SwitchOff)
                                ) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth(frac.coerceIn(0.03f, 1f))
                                            .fillMaxHeight()
                                            .clip(CircleShape)
                                            .background(AccentGradient)
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    // Săptămâna ta de ecran
                    if (weekMinutes.size == 7) {
                        NatureSectionHeader("Raportul săptămânii")
                        Spacer(Modifier.height(8.dp))
                        ForjaCard(Modifier.fillMaxWidth(), fill = FocusCardFill, stroke = FocusCardStroke) {
                            val maxW = (weekMinutes.maxOrNull() ?: 0).coerceAtLeast(60)
                            Row(
                                Modifier.fillMaxWidth().height(70.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Bottom
                            ) {
                                weekMinutes.forEachIndexed { i, min ->
                                    val isToday = i == 6
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Box(
                                            Modifier
                                                .width(20.dp)
                                                .fillMaxHeight((min.toFloat() / maxW).coerceIn(0.05f, 1f))
                                                .clip(CircleShape)
                                                .background(if (isToday) AccentGradient else androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF34343C), Color(0xFF23232A))))
                                        )
                                        Spacer(Modifier.height(5.dp))
                                        val dayIdx = (java.time.LocalDate.now().dayOfWeek.value - 1 - (6 - i) + 7) % 7
                                        Text(
                                            if (isToday) "azi" else Fmt.dayLetters[dayIdx],
                                            style = monoLabel(8, 0.08f).copy(color = if (isToday) Accent2 else TextDim)
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            val avg = weekMinutes.filter { it > 0 }.let { if (it.isEmpty()) 0 else it.sum() / it.size }
                            Text(
                                if (avg > 0) "media ${Fmt.durationHm(avg)} pe zi" else "încă fără date",
                                style = monoLabel(8, 0.10f).copy(color = TextDim)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))

                if (!hasUsage) {
                    PrimaryButton("Permite accesul", onClick = { permOpen = true }, modifier = Modifier.coachTarget("focus.porneste").fillMaxWidth())
                } else if (!hasOverlay) {
                    PrimaryButton("Permite blocarea", onClick = { overlayOpen = true }, modifier = Modifier.coachTarget("focus.porneste").fillMaxWidth())
                } else if (!focusActive) {
                    PrimaryButton(
                        "Pornește Focus",
                        onClick = {
                            if (rules.none { it.enabled }) {
                                pickerOpen = true
                            } else {
                                ensureBlockingPermissions {
                                    FocusMonitorService.start(context)
                                    focusActive = true
                                    scope.launch { app.prefs.setFocusActive(true) }
                                    toast.show("Focus pornit. Respiră.")
                                }
                            }
                        },
                        modifier = Modifier.coachTarget("focus.porneste").fillMaxWidth()
                    )
                } else {
                    SecondaryButton(
                        "Oprește Focus",
                        onClick = {
                            FocusMonitorService.stop(context)
                            focusActive = false
                            scope.launch {
                                app.prefs.setFocusActive(false)
                                app.prefs.witherFocusTree()
                            }
                            toast.show("Focus oprit. Copacul început s-a ofilit. Data viitoare pornești de la zero.")
                        },
                        modifier = Modifier.coachTarget("focus.porneste").fillMaxWidth()
                    )
                }

                Spacer(Modifier.height(20.dp))

                // Lista de aplicații blocate
                NatureSectionHeader("Aplicații consemnate")
                Spacer(Modifier.height(8.dp))
                if (rules.isEmpty()) {
                    Text(
                        "Niciuna încă.",
                        style = BodySmall.copy(color = TextSecondary),
                        modifier = Modifier.align(Alignment.Start)
                    )
                }
                rules.forEach { r ->
                    ForjaCard(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        fill = FocusCardFill, stroke = FocusCardStroke, padding = 12.dp
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(r.label, style = BodyStrong.copy(fontSize = 14.sp))
                                Text(
                                    "până la ${"%02d:%02d".format(r.untilHour, r.untilMinute)}",
                                    style = BodyTiny.copy(color = TextSecondary)
                                )
                            }
                            ForjaSwitch(checked = r.enabled, onCheckedChange = { on ->
                                scope.launch { app.db.focusDao().upsert(r.copy(enabled = on)) }
                            })
                            Spacer(Modifier.width(10.dp))
                            Text(
                                "șterge",
                                style = BodyTiny.copy(color = TextDim),
                                modifier = Modifier.pressable({
                                    scope.launch { app.db.focusDao().delete(r.packageName) }
                                })
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                SecondaryButton("+ Adaugă aplicație", onClick = { pickerOpen = true }, modifier = Modifier.coachTarget("focus.consemnate").fillMaxWidth())

                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Confidențialitate", style = BodyTiny.copy(color = TextDim))
                    Spacer(Modifier.width(8.dp))
                    InfoDot(
                        title = "Confidențialitate",
                        text = "FORJA vede ce aplicație deschizi în timpul sesiunii, numără strict agregat întreruperile (fără colectarea textului tastat sau a datelor personale) și salvează capturile de recap exclusiv local pe telefon."
                    )
                }

                Spacer(Modifier.height(24.dp))

                // Inventarul — Space Lens & ordine în telefon (fără jocuri de așteptare sau mascotă).
                val lensSnap by produceState<com.forja.app.core.inventory.StorageSnapshot?>(initialValue = null, context) {
                    value = try { com.forja.app.core.inventory.StorageLens.snapshot(context) } catch (_: Exception) { null }
                }
                NatureSectionHeader("Inventar")
                Spacer(Modifier.height(8.dp))
                ForjaCard(
                    Modifier.fillMaxWidth().pressable(onOpenCleanup),
                    fill = FocusCardFill, stroke = FocusCardStroke
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.Canvas(Modifier.size(46.dp)) {
                            val sw = 5.dp.toPx()
                            val r = (size.minDimension - sw) / 2f
                            val tl = androidx.compose.ui.geometry.Offset(center.x - r, center.y - r)
                            val arcSize = androidx.compose.ui.geometry.Size(r * 2f, r * 2f)
                            val slices = lensSnap?.slices.orEmpty()
                            if (slices.isEmpty()) {
                                val weights = floatArrayOf(0.42f, 0.24f, 0.18f, 0.16f)
                                val cols = listOf(Accent2, Color(0xFF7FA3C7), Color(0xFFF3B952), Error)
                                var deg = -90f
                                weights.forEachIndexed { idx, w ->
                                    val sweep = w * 360f - 4f
                                    drawArc(
                                        color = cols[idx],
                                        startAngle = deg,
                                        sweepAngle = sweep,
                                        useCenter = false,
                                        topLeft = tl,
                                        size = arcSize,
                                        style = androidx.compose.ui.graphics.drawscope.Stroke(sw)
                                    )
                                    deg += w * 360f
                                }
                            } else {
                                val totalPct = slices.sumOf { kotlin.math.max(1, it.pct) }.toFloat()
                                var deg = -90f
                                slices.forEach { s ->
                                    val w = kotlin.math.max(1, s.pct) / totalPct
                                    val sweep = (w * 360f - 3f).coerceAtLeast(2f)
                                    val col = when (s.id) {
                                        "video" -> Color(0xFF7FA3C7)
                                        "whatsapp" -> Color(0xFFF3B952)
                                        "screens" -> Color(0xFFC9B58A)
                                        "reclaim" -> Error
                                        else -> Accent2
                                    }
                                    drawArc(
                                        color = col,
                                        startAngle = deg,
                                        sweepAngle = sweep,
                                        useCenter = false,
                                        topLeft = tl,
                                        size = arcSize,
                                        style = androidx.compose.ui.graphics.drawscope.Stroke(sw)
                                    )
                                    deg += w * 360f
                                }
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Ordine în telefon", style = BodyStrong.copy(fontSize = 15.sp), modifier = Modifier.weight(1f))
                                Text("+15 CAZARMĂ", style = monoLabel(8, 0.12f).copy(color = EmberHot))
                            }
                            Spacer(Modifier.height(3.dp))
                            val snap = lensSnap
                            val subtitle = when {
                                snap != null && snap.reclaimableBytes > 0L -> {
                                    val gb = snap.reclaimableBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
                                    val mb = snap.reclaimableBytes.toDouble() / (1024.0 * 1024.0)
                                    val sizeLabel = if (gb >= 1.0) String.format(java.util.Locale("ro", "RO"), "%.1f GB", gb)
                                    else "${mb.toLong().coerceAtLeast(1)} MB"
                                    "$sizeLabel eliberabili din dubluri și capturi vechi · analiză paralelă în fundal."
                                }
                                snap != null && snap.totalCount > 0 -> "${snap.totalCount} fișiere indexate · colecții inteligente și triaj rapid."
                                else -> "Harta spațiului, colecții grupate semantic și triaj rapid cu păstrare 30 de zile."
                            }
                            Text(
                                subtitle,
                                style = BodySmall.copy(color = TextSecondary, fontSize = 13.sp, lineHeight = 17.sp)
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Deschide Inventarul ›", style = BodySmall.copy(color = Accent2))
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // Sheet-ul „peste alte aplicații" — fără el, Android nu ne lasă să afișăm ecranul de blocare (ca la Forest).
    if (overlayOpen) {
        ModalBottomSheet(
            onDismissRequest = { overlayOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Surface1, shape = SheetShape
        ) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                Text("Afișare peste alte aplicații", style = TitleModule.copy(fontSize = 20.sp))
                Spacer(Modifier.height(8.dp))
                Text(
                    "Ca ecranul de blocare să apară peste aplicația consemnată. Nimic altceva.",
                    style = Body
                )
                Spacer(Modifier.height(18.dp))
                Row {
                    SecondaryButton("Nu acum", onClick = { overlayOpen = false }, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(10.dp))
                    PrimaryButton(
                        "Permite",
                        onClick = {
                            overlayOpen = false
                            try {
                                context.startActivity(
                                    Intent(
                                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        android.net.Uri.parse("package:${context.packageName}")
                                    )
                                )
                            } catch (_: Exception) {
                                toast.show("Deschide Setări → Aplicații → FORJA → Afișare peste alte aplicații.")
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

    // Permission sheet — refuz vizibil, copy onest.
    if (permOpen) {
        ModalBottomSheet(
            onDismissRequest = { permOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Surface1, shape = SheetShape
        ) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                Text("Acces la utilizare", style = TitleModule.copy(fontSize = 20.sp))
                Spacer(Modifier.height(8.dp))
                Text(
                    "Ca să oprească aplicațiile consemnate. Vede doar ce aplicație e deschisă, nu ce scrii.",
                    style = Body
                )
                Spacer(Modifier.height(18.dp))
                Row {
                    SecondaryButton("Nu acum", onClick = { permOpen = false }, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(10.dp))
                    PrimaryButton(
                        "Permite",
                        onClick = {
                            permOpen = false
                            try {
                                context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                            } catch (_: Exception) {
                                toast.show("Deschide Setări → Acces special → Acces la date de utilizare.")
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

    if (pickerOpen) {
        AppPickerSheet(
            onClose = { pickerOpen = false },
            onPick = { pkg, label, hour ->
                scope.launch {
                    app.db.focusDao().upsert(FocusRuleEntity(pkg, label, hour, 0, true))
                    toast.show("$label e consemnat până la %02d:00.".format(hour))
                }
                pickerOpen = false
            }
        )
    }

    if (guardWizardStep > 0) {
        com.forja.app.core.detox.GuardSetupWizard(
            step = guardWizardStep,
            contextLabel = "paznicul Detox",
            onOpenApps = {
                val tries = listOf(
                    Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS),
                    Intent(Settings.ACTION_APPLICATION_SETTINGS),
                    Intent(Settings.ACTION_SETTINGS)
                )
                var ok = false
                for (i in tries) {
                    try { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); context.startActivity(i); ok = true; break } catch (_: Exception) { }
                }
                if (!ok) toast.show("Deschide Setări → Aplicații și caută FORJA.")
            },
            onNext = { guardWizardStep = (guardWizardStep + 1).coerceAtMost(3) },
            onOpenAccess = {
                if (!com.forja.app.core.detox.AccessibilityLink.open(context)) {
                    toast.show("Deschide Setări → Accesibilitate → Aplicații instalate → FORJA.")
                }
            },
            onClose = {
                guardWizardStep = 0
                hasGuard = com.forja.app.core.detox.ForjaGuardService.isEnabled(context)
                if (hasGuard) toast.show("Serviciul e pornit. Focusul e complet echipat.")
            }
        )
    }
}

/** Detox de adicție — accountability tool, totul pe telefon, întâmpinare blândă. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetoxAddictionSection() {
    val context = LocalContext.current
    val app = remember { ForjaApp.from(context) }
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current

    val detoxOn by app.prefs.detoxOn.collectAsState(initial = false)
    val letter by app.prefs.detoxLetter.collectAsState(initial = "")
    val words by app.prefs.detoxWords.collectAsState(initial = "")
    val wordsOnSite by app.prefs.detoxWordsOnSite.collectAsState(initial = false)
    val contractV4 by app.prefs.contractAtLeast(4).collectAsState(initial = false)
    val streakStart by app.prefs.detoxStreakStart.collectAsState(initial = 0L)
    val slips by app.prefs.detoxSlips.collectAsState(initial = 0)

    var guardOn by remember { mutableStateOf(com.forja.app.core.detox.ForjaGuardService.isEnabled(context)) }
    var letterOpen by remember { mutableStateOf(false) }
    var wordsOpen by remember { mutableStateOf(false) }
    var guardStep by remember { mutableStateOf(0) }        // 0 închis · 1 pasul 1 · 2 pasul 2
    var mascotLine by remember { mutableStateOf<String?>(null) }
    val guardianLines = listOf(
        "Sunt aici cu tine. Respiră — momentul trece.",
        "Ți-ai scris de ce vrei asta. Recitește scrisoarea acum, cu mine.",
        "Ești mai puternic decât impulsul de acum.",
        "Un pas mic acum, mândrie mare mâine.",
        "Nu ești singur în asta. Eu stau de pază, tu ții de tine."
    )
    val mascotUrl = remember { com.forja.app.core.media.Media.mediaUrl("paznic.jpg") }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                guardOn = com.forja.app.core.detox.ForjaGuardService.isEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    Column(Modifier.fillMaxWidth()) {
        NatureSectionHeader("Detox de adicție", trailing = {
            InfoDot(
                title = "Paznicul tău",
                text = "Un paznic care stă în post pentru tine, nu împotriva ta. Ce e pe ecran și ce tastezi rămân pe telefon. Cu contractul v4, pe site ajunge doar câte opriri a făcut, pe pachete. Cuvintele și scrisoarea, doar dacă pornești Arată pe site.\n\nAtinge-l pentru o vorbă bună. Scrisoarea ți-o arată fix în momentul greu."
            )
        })
        Spacer(Modifier.height(12.dp))

        if (detoxOn) {
            // Paznicul — mascota, status și o vorbă bună la atingere
            ForjaCard(Modifier.fillMaxWidth().padding(bottom = 10.dp), fill = FocusCardFill, stroke = FocusCardStroke) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(64.dp).clip(CircleShape)
                            .background(Color(0x1F6F855A)).border(1.dp, Color(0x4D6F855A), CircleShape)
                            .pressable({ mascotLine = guardianLines.random() }),
                        contentAlignment = Alignment.Center
                    ) {
                        if (mascotUrl != null) {
                            coil.compose.AsyncImage(
                                model = mascotUrl, contentDescription = "Paznicul",
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                modifier = Modifier.fillMaxSize().clip(CircleShape)
                            )
                        } else Text("PAZĂ", style = monoLabel(9, 0.14f).copy(color = Accent2))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Paznicul", style = BodyStrong.copy(fontSize = 15.sp))
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (guardOn) "ÎN POST" else "UN PAS LIPSĂ",
                            style = monoLabel(9, 0.12f).copy(color = if (guardOn) Positive else Accent2)
                        )
                        if (streakStart > 0L) {
                            val days = ((System.currentTimeMillis() - streakStart) / 86_400_000L).toInt().coerceAtLeast(0)
                            Text(
                                "SERIA · $days ${if (days == 1) "ZI" else "ZILE"}" + (if (slips > 0) " · $slips ${if (slips == 1) "REVENIRE" else "REVENIRI"}" else ""),
                                style = monoLabel(9, 0.12f).copy(color = TextDim)
                            )
                        }
                    }
                    ForjaSwitch(checked = detoxOn, onCheckedChange = { on ->
                        scope.launch {
                            app.prefs.setDetoxOn(on)
                            if (!on) toast.show("Detox oprit. Poți reveni oricând, fără rușine.")
                        }
                    })
                }
                if (mascotLine != null) {
                    Spacer(Modifier.height(12.dp))
                    Column(Modifier.fillMaxWidth().clip(CardShape).background(Surface2).padding(12.dp)) {
                        Text("„$mascotLine”", style = Body.copy(fontSize = 14.sp, lineHeight = 20.sp))
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Scrisoarea ›",
                            style = BodySmall.copy(color = Accent2),
                            modifier = Modifier.pressable({ letterOpen = true })
                        )
                    }
                }
            }

            if (!guardOn) {
                ForjaCard(Modifier.fillMaxWidth().padding(bottom = 10.dp), fill = FocusCardFill, stroke = Color(0x666F855A)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Mai e un pas", style = BodyStrong.copy(fontSize = 14.sp), modifier = Modifier.weight(1f))
                        Text("3 PAȘI", style = monoLabel(9, 0.12f).copy(color = Accent2))
                    }
                    Spacer(Modifier.height(10.dp))
                    PrimaryButton("Pornește paznicul", small = true, onClick = { guardStep = 1 }, modifier = Modifier.fillMaxWidth())
                }
            }

            SecondaryButton(
                if (letter.isBlank()) "Scrie scrisoarea" else "Schimbă scrisoarea",
                onClick = { letterOpen = true },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            SecondaryButton(
                if (words.isBlank()) "Alege cuvintele" else "Schimbă cuvintele",
                onClick = { wordsOpen = true },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            // „Am alunecat": seria o ia de la capăt, fără rușine; revenirile se păstrează.
            SecondaryButton(
                "Am alunecat",
                onClick = { scope.launch { app.prefs.detoxSlip(); toast.show("Seria o ia de la capăt. Contează că revii.") } },
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            PrimaryButton(
                "Începe detoxul",
                onClick = {
                    scope.launch {
                        app.prefs.setDetoxOn(true)
                        toast.show("Detox pornit. Mai jos: scrie-ți scrisoarea și alege cuvintele.")
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (guardStep > 0) {
        com.forja.app.core.detox.GuardSetupWizard(
            step = guardStep,
            contextLabel = "paznicul Detox",
            onOpenApps = {
                val tries = listOf(
                    Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS),
                    Intent(Settings.ACTION_APPLICATION_SETTINGS),
                    Intent(Settings.ACTION_SETTINGS)
                )
                var ok = false
                for (i in tries) {
                    try { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); context.startActivity(i); ok = true; break } catch (_: Exception) { }
                }
                if (!ok) toast.show("Deschide Setări → Aplicații și caută FORJA.")
            },
            onNext = { guardStep = (guardStep + 1).coerceAtMost(3) },
            onOpenAccess = {
                if (!com.forja.app.core.detox.AccessibilityLink.open(context)) {
                    toast.show("Deschide Setări → Accesibilitate → Aplicații instalate → FORJA.")
                }
            },
            onClose = { guardStep = 0 }
        )
    }

    if (letterOpen) {
        DetoxTextSheet(
            title = "Scrisoarea către tine",
            hint = "Scrie din inimă. O citești în momentul greu.",
            placeholder = "De ce vreau să scap. Cine vreau să devin. Ce pierd dacă alunec…",
            initial = letter,
            singleLine = false,
            onSave = { scope.launch { app.prefs.setDetoxLetter(it); letterOpen = false; toast.show("Salvat. Cuvintele tale te așteaptă acolo.") } },
            onClose = { letterOpen = false }
        )
    }
    if (wordsOpen) {
        DetoxWordsSheet(
            initial = words,
            onSite = wordsOnSite,
            canSite = contractV4,
            onSiteChange = { on ->
                if (!contractV4) toast.show("Semnează contractul v4 întâi.")
                else scope.launch {
                    app.prefs.setDetoxWordsOnSite(on)
                    toast.show(if (on) "Cuvintele și scrisoarea se văd pe site, doar de tine." else "Cuvintele pleacă de pe site. Rămân pe telefon.")
                }
            },
            onSave = { scope.launch { app.prefs.setDetoxWords(it); wordsOpen = false; toast.show(if (wordsOnSite && contractV4) "Salvate. Le vezi și pe site." else "Salvate, pe telefonul tău.") } },
            onClose = { wordsOpen = false }
        )
    }
}

/** Pădurea de Focus: un copac crește în etape cât te ții de focus; se ofilește când renunți. */
@Composable
private fun FocusForest(grown: Int, withered: Int, partialSecs: Int) {
    // Progresul spre următorul copac (15 min) — inelul ESTE timpul: jumătate de timp = jumătate de cerc.
    val progress = (partialSecs / 900f).coerceIn(0f, 1f)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(190.dp), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val sw = 7.dp.toPx()
                val inset = sw / 2 + 2.dp.toPx()
                val d = size.minDimension - inset * 2
                drawArc(
                    color = Color(0x1FFFFFFF), startAngle = -90f, sweepAngle = 360f, useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                    size = androidx.compose.ui.geometry.Size(d, d),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                )
                if (progress > 0.008f) drawArc(
                    brush = AccentGradient, startAngle = -90f, sweepAngle = 360f * progress, useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                    size = androidx.compose.ui.geometry.Size(d, d),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                )
            }
            // Bradul — crește CONTINUU cu timpul, desenat de mână (două tonuri, umbră, asimetrii mici)
            androidx.compose.foundation.Canvas(Modifier.size(126.dp)) { drawPine(progress, alive = true) }
        }
        if (grown > 0 || withered > 0) {
            Spacer(Modifier.height(10.dp))
            // Pădurea de azi — brazi mici desenați, cei ofiliți în gri, aplecați
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.Bottom
            ) {
                repeat(grown.coerceAtMost(18)) {
                    androidx.compose.foundation.Canvas(Modifier.size(26.dp).padding(horizontal = 2.dp)) {
                        drawPine(1f, alive = true)
                    }
                }
                repeat(withered.coerceAtMost(18)) {
                    androidx.compose.foundation.Canvas(Modifier.size(26.dp).padding(horizontal = 2.dp)) {
                        rotate(12f) { drawPine(0.8f, alive = false) }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "$grown ${if (grown == 1) "copac crescut" else "copaci crescuți"} azi" +
                (if (withered > 0) " · $withered ofiliți" else ""),
            style = BodyTiny.copy(color = TextSecondary), textAlign = TextAlign.Center
        )
    }
}

/**
 * Brad „militar", desenat de mână: trunchi, 4 rânduri de coroană cu două tonuri
 * (umbră + lumină), contururi ușor asimetrice. Crește continuu cu [p] (0..1):
 * întâi vlăstar cu două frunze, apoi rândurile coroanei apar unul câte unul.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPine(p: Float, alive: Boolean) {
    val w = size.width
    val h = size.height
    val cx = w / 2f
    val baseY = h * 0.90f
    val dark = if (alive) Color(0xFF3E4F31) else Color(0xFF4A4A44)
    val mid = if (alive) Color(0xFF55693F) else Color(0xFF5C5C54)
    val light = if (alive) Color(0xFF83a066) else Color(0xFF73736A)
    val trunk = if (alive) Color(0xFF6A5940) else Color(0xFF5C5248)

    // umbra de la sol — crește cu copacul
    drawOval(
        Color(0x33000000),
        topLeft = androidx.compose.ui.geometry.Offset(cx - w * 0.20f * (0.4f + 0.6f * p), baseY - h * 0.018f),
        size = androidx.compose.ui.geometry.Size(w * 0.40f * (0.4f + 0.6f * p), h * 0.05f)
    )

    if (p < 0.16f) {
        // vlăstar: tulpină + două frunze
        val g = (p / 0.16f).coerceIn(0.25f, 1f)
        val stemH = h * 0.22f * g
        drawLine(mid, androidx.compose.ui.geometry.Offset(cx, baseY), androidx.compose.ui.geometry.Offset(cx, baseY - stemH), strokeWidth = w * 0.028f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        val leaf = androidx.compose.ui.graphics.Path()
        leaf.moveTo(cx, baseY - stemH)
        leaf.cubicTo(cx - w * 0.16f * g, baseY - stemH - h * 0.10f * g, cx - w * 0.05f, baseY - stemH - h * 0.16f * g, cx, baseY - stemH - h * 0.02f)
        drawPath(leaf, light)
        val leaf2 = androidx.compose.ui.graphics.Path()
        leaf2.moveTo(cx, baseY - stemH * 0.7f)
        leaf2.cubicTo(cx + w * 0.15f * g, baseY - stemH * 0.7f - h * 0.09f * g, cx + w * 0.05f, baseY - stemH * 0.7f - h * 0.14f * g, cx, baseY - stemH * 0.7f - h * 0.015f)
        drawPath(leaf2, mid)
        return
    }

    // creșterea de la vlăstar la brad matur
    val g = ((p - 0.16f) / 0.84f).coerceIn(0f, 1f)
    val treeH = h * (0.36f + 0.50f * g)
    val topY = baseY - treeH

    // trunchiul
    drawRoundRect(
        trunk,
        topLeft = androidx.compose.ui.geometry.Offset(cx - w * 0.035f, baseY - treeH * 0.22f),
        size = androidx.compose.ui.geometry.Size(w * 0.07f, treeH * 0.24f),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.02f)
    )

    // rândurile coroanei, de jos în sus; fiecare apare pe măsură ce g crește
    val tiers = 4
    for (i in 0 until tiers) {
        val show = ((g - i * 0.22f) / 0.22f).coerceIn(0f, 1f)
        if (show <= 0f) continue
        val f0 = i / tiers.toFloat()
        val f1 = (i + 1.15f) / tiers
        val yBot = baseY - treeH * (0.16f + 0.70f * f0)
        val yTop = baseY - treeH * (0.16f + 0.74f * f1.coerceAtMost(1f))
        val half = w * (0.34f - 0.066f * i) * show
        val wob = w * 0.014f * (if (i % 2 == 0) 1 else -1)   // asimetrie „de mână"
        // tonul închis — toată pana
        val body = androidx.compose.ui.graphics.Path()
        body.moveTo(cx + wob, yTop)
        body.lineTo(cx - half, yBot)
        body.quadraticBezierTo(cx - half * 0.35f, yBot + h * 0.012f, cx, yBot - h * 0.004f)
        body.quadraticBezierTo(cx + half * 0.4f, yBot + h * 0.010f, cx + half * 0.96f, yBot - h * 0.002f)
        body.close()
        drawPath(body, if (i == 0) dark else mid)
        // lumina — jumătatea stângă, ușor mai mică (efect 3D fără plastic)
        val lit = androidx.compose.ui.graphics.Path()
        lit.moveTo(cx + wob * 0.4f, yTop + (yBot - yTop) * 0.10f)
        lit.lineTo(cx - half * 0.82f, yBot - (yBot - yTop) * 0.03f)
        lit.quadraticBezierTo(cx - half * 0.3f, yBot + h * 0.006f, cx - w * 0.006f, yBot - h * 0.006f)
        lit.close()
        drawPath(lit, light.copy(alpha = 0.85f))
    }
    // vârful — o mică flamă verde
    if (g > 0.9f) {
        drawCircle(light, radius = w * 0.022f, center = androidx.compose.ui.geometry.Offset(cx, topY - h * 0.012f))
    }
}

/**
 * Titlu de secțiune „din natură": o crenguță desenată de mână, eticheta pe o plăcuță
 * discretă de sticlă verde (lizibilă pe orice fundal) și o liană subțire care se
 * stinge spre dreapta. Separă secțiunile cu gust, fără linii reci.
 */
@Composable
private fun NatureSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .clip(ChipShape)
                .background(Color(0xB80D1207))
                .border(1.dp, Color(0x4D90A873), ChipShape)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.foundation.Canvas(Modifier.size(11.dp)) { drawSprig(Color(0xFF9DB77E)) }
            Spacer(Modifier.width(7.dp))
            Text(title.uppercase(), style = monoLabel(9, 0.14f).copy(color = Color(0xFFE2EBD3)))
        }
        Spacer(Modifier.width(10.dp))
        androidx.compose.foundation.Canvas(Modifier.weight(1f).height(16.dp)) { drawVine(seed = title.length) }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

/** Crenguță cu două frunze — mică, desenată de mână, ușor asimetrică. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSprig(color: Color) {
    val w = size.width
    val h = size.height
    drawLine(
        color.copy(alpha = 0.9f),
        androidx.compose.ui.geometry.Offset(w * 0.5f, h),
        androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.25f),
        strokeWidth = w * 0.09f,
        cap = androidx.compose.ui.graphics.StrokeCap.Round
    )
    val l = androidx.compose.ui.graphics.Path()
    l.moveTo(w * 0.5f, h * 0.62f)
    l.quadraticBezierTo(w * 0.05f, h * 0.52f, w * 0.08f, h * 0.16f)
    l.quadraticBezierTo(w * 0.42f, h * 0.30f, w * 0.5f, h * 0.62f)
    drawPath(l, color.copy(alpha = 0.95f))
    val r = androidx.compose.ui.graphics.Path()
    r.moveTo(w * 0.5f, h * 0.45f)
    r.quadraticBezierTo(w * 0.95f, h * 0.38f, w * 0.90f, h * 0.04f)
    r.quadraticBezierTo(w * 0.56f, h * 0.16f, w * 0.5f, h * 0.45f)
    drawPath(r, color)
}

/** Liană subțire, ușor unduită, cu două frunzulițe — se stinge spre dreapta. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawVine(seed: Int) {
    val w = size.width
    val h = size.height
    if (w <= 0f) return
    val midY = h * 0.5f
    val amp = h * 0.22f * (if (seed % 2 == 0) 1f else -1f)
    val p = androidx.compose.ui.graphics.Path()
    p.moveTo(0f, midY)
    p.quadraticBezierTo(w * 0.20f, midY - amp, w * 0.42f, midY)
    p.quadraticBezierTo(w * 0.66f, midY + amp, w * 0.90f, midY - amp * 0.4f)
    drawPath(
        p,
        brush = androidx.compose.ui.graphics.Brush.horizontalGradient(
            0f to Color(0xB395AF78), 0.75f to Color(0x4D95AF78), 1f to Color(0x0095AF78)
        ),
        style = androidx.compose.ui.graphics.drawscope.Stroke(
            width = h * 0.10f,
            cap = androidx.compose.ui.graphics.StrokeCap.Round
        )
    )
    fun leaf(cx: Float, up: Boolean, s: Float) {
        val dir = if (up) -1f else 1f
        val lp = androidx.compose.ui.graphics.Path()
        lp.moveTo(cx, midY)
        lp.quadraticBezierTo(cx + s * 0.35f, midY + dir * s * 0.9f, cx + s, midY + dir * s * 0.28f)
        lp.quadraticBezierTo(cx + s * 0.5f, midY + dir * s * 0.18f, cx, midY)
        drawPath(lp, Color(0x9995AF78))
    }
    leaf(w * 0.30f, up = amp > 0, s = h * 0.55f)
    leaf(w * 0.62f, up = amp < 0, s = h * 0.48f)
}

/** Cuvinte de blocat: pachete după tipul de adicție + cuvintele tale. Totul rămâne pe telefon. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetoxWordsSheet(
    initial: String, onSite: Boolean, canSite: Boolean, onSiteChange: (Boolean) -> Unit,
    onSave: (String) -> Unit, onClose: () -> Unit
) {
    var text by remember { mutableStateOf(initial) }
    val packs = com.forja.app.core.detox.DetoxPacks.PACKS.map { Triple(it.code, it.name, it.words) }
    fun addPack(pack: List<String>) {
        val cur = text.split("\n").map { it.trim() }.filter { it.isNotBlank() }
        text = (cur + pack).distinctBy { it.lowercase() }.joinToString("\n")
    }
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Surface1, shape = SheetShape
    ) {
        Column(
            Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)
                .fillMaxHeight(0.9f).verticalScroll(rememberScrollState()).imePadding()
        ) {
            Text("Cuvinte de blocat", style = TitleModule.copy(fontSize = 20.sp))
            Spacer(Modifier.height(6.dp))
            Text(
                if (onSite && canSite) "Le tastezi oriunde, paznicul te oprește. Se văd și pe site, doar de tine." else "Le tastezi oriunde, paznicul te oprește. Rămân pe telefon.",
                style = BodySmall.copy(color = TextSecondary)
            )
            Spacer(Modifier.height(14.dp))
            SectionLabel("Pachete")
            Spacer(Modifier.height(8.dp))
            packs.forEach { (tag, name, pack) ->
                ForjaCard(Modifier.fillMaxWidth().padding(bottom = 8.dp), fill = Surface2, padding = 12.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tag, style = monoLabel(10, 0.14f).copy(color = Accent2))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(name, style = BodyStrong.copy(fontSize = 14.sp))
                            Text("${pack.size} cuvinte", style = BodyTiny.copy(color = TextDim))
                        }
                        SecondaryButton("Adaugă", padV = 8.dp, onClick = { addPack(pack) })
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            SectionLabel("Cuvintele tale")
            Spacer(Modifier.height(8.dp))
            androidx.compose.material3.TextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text("un cuvânt pe fiecare rând", style = BodySmall) },
                textStyle = Body.copy(color = TextPrimary, fontSize = 15.sp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp).clip(SecondaryShape),
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = Surface2, unfocusedContainerColor = Surface2,
                    focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary,
                    cursorColor = Accent2,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                )
            )
            Spacer(Modifier.height(12.dp))
            // Acordul separat (oprit implicit): cuvintele și scrisoarea pe site. Doar cu contractul v4.
            ForjaCard(Modifier.fillMaxWidth(), fill = Surface2, padding = 12.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Arată pe site", style = BodyStrong.copy(fontSize = 14.sp))
                        Text(
                            if (canSite) "Cuvintele și scrisoarea, doar pentru tine." else "Cere contractul v4.",
                            style = BodyTiny.copy(color = TextDim)
                        )
                    }
                    ForjaSwitch(checked = onSite && canSite, onCheckedChange = { onSiteChange(it) })
                }
            }
            Spacer(Modifier.height(14.dp))
            PrimaryButton("Salvează", onClick = { onSave(text.trim()) }, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** Migrated to [com.forja.app.core.detox.GuardSetupWizard] — shared with the voice assistant. */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetoxTextSheet(
    title: String,
    hint: String,
    placeholder: String,
    initial: String,
    singleLine: Boolean,
    onSave: (String) -> Unit,
    onClose: () -> Unit
) {
    var text by remember { mutableStateOf(initial) }
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Surface1, shape = SheetShape
    ) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).imePadding()) {
            Text(title, style = TitleModule.copy(fontSize = 20.sp))
            Spacer(Modifier.height(6.dp))
            Text(hint, style = BodySmall.copy(color = TextSecondary))
            Spacer(Modifier.height(12.dp))
            androidx.compose.material3.TextField(
                value = text,
                onValueChange = { text = it },
                singleLine = singleLine,
                placeholder = { Text(placeholder, style = BodySmall) },
                textStyle = Body.copy(color = TextPrimary, fontSize = 15.sp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp).clip(SecondaryShape),
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = Surface2, unfocusedContainerColor = Surface2,
                    focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary,
                    cursorColor = Accent2,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                )
            )
            Spacer(Modifier.height(14.dp))
            PrimaryButton("Salvează", onClick = { onSave(text.trim()) }, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** Alege aplicația + ora până la care e blocată. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppPickerSheet(onClose: () -> Unit, onPick: (pkg: String, label: String, untilHour: Int) -> Unit) {
    val context = LocalContext.current
    var hour by remember { mutableStateOf(18) }
    val apps = remember {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(intent, 0)
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                pkg to (ri.loadLabel(pm)?.toString() ?: pkg)
            }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
    }
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Surface1, shape = SheetShape
    ) {
        Column(
            Modifier
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .fillMaxHeight(0.85f)
        ) {
            Text("Ce aplicație oprești?", style = TitleModule.copy(fontSize = 20.sp))
            Spacer(Modifier.height(12.dp))
            SectionLabel("Până la ora")
            Spacer(Modifier.height(8.dp))
            Row {
                listOf(12, 15, 18, 20, 22).forEach { h ->
                    Box(
                        Modifier
                            .padding(end = 8.dp)
                            .clip(ChipShape)
                            .background(if (h == hour) TabPillActive else Surface2)
                            .pressable({ hour = h })
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text("%02d:00".format(h), style = BodyStrong.copy(color = if (h == hour) Accent2 else TextSecondary))
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Column(Modifier.verticalScroll(rememberScrollState())) {
                apps.forEach { (pkg, label) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .pressable({ onPick(pkg, label, hour) })
                            .padding(vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(label, style = BodyStrong.copy(fontSize = 14.sp), modifier = Modifier.weight(1f))
                        Text("alege", style = BodyTiny.copy(color = Accent2))
                    }
                }
            }
        }
    }
}

/**
 * Cardul LIVE afișat cât o sesiune de Focus sau Detox rulează:
 * contor live al încercărilor de a deschide aplicațiile blocate, timp efectiv de focus,
 * durata sesiunii și confirmarea că Auto-Home 3s e activ.
 */
@Composable
private fun FocusLiveSessionCard(
    live: FocusJournal.LiveStats?,
    detoxOn: Boolean,
    detoxUntil: Long,
    activeRules: List<FocusRuleEntity>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val now = System.currentTimeMillis()
    val elapsedSec = live?.elapsedSec ?: 0
    val effectiveSec = live?.effectiveSec ?: elapsedSec
    val effPct = live?.efficiencyPct ?: 100
    val blocked = live?.blockedAttempts ?: 0
    val remainingMin = remember(detoxOn, detoxUntil, activeRules, elapsedSec) {
        if (detoxOn) {
            ((detoxUntil - now + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
        } else {
            val cal = java.util.Calendar.getInstance()
            val nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
            val maxUntil = activeRules.maxOfOrNull { it.untilHour * 60 + it.untilMinute } ?: (nowMin + 25)
            (maxUntil - nowMin).coerceAtLeast(1)
        }
    }
    val lastBlockedLabel = remember(live?.lastBlockedPkg) {
        val pkg = live?.lastBlockedPkg.orEmpty()
        if (pkg.isBlank()) "" else try {
            context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) { pkg }
    }

    fun fmtClockSec(sec: Int): String {
        val m = sec / 60
        val s = sec % 60
        return if (m >= 60) Fmt.durationHm(m) else "%02d:%02d".format(m, s)
    }

    ForjaCard(
        modifier = modifier,
        fill = Color(0xEC10180D),
        stroke = if (blocked > 0) Color(0x52E0762E) else Color(0x522FBE71),
        padding = 14.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (blocked > 0) EmberHot else Positive)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (detoxOn) "DETOX LIVE · AUTO-HOME 3S" else "FOCUS LIVE · AUTO-HOME 3S",
                style = monoLabel(9, 0.14f).copy(color = if (blocked > 0) EmberHot else Positive)
            )
            Spacer(Modifier.weight(1f))
            Text(
                "MAI AI ${FocusCoach.formatRemainingMinutes(remainingMin).uppercase()}",
                style = monoLabel(8, 0.10f).copy(color = Accent2)
            )
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LiveStatPill(
                label = "ÎNCERCĂRI BLOCATE",
                value = "×$blocked",
                sub = if (blocked == 0) "perimetru curat" else "oprite automat",
                color = if (blocked == 0) Positive else EmberHot,
                modifier = Modifier.weight(1f)
            )
            LiveStatPill(
                label = "FOCUS EFECTIV",
                value = fmtClockSec(effectiveSec),
                sub = "$effPct% puritate",
                color = if (effPct >= 85) Positive else TextPrimary,
                modifier = Modifier.weight(1f)
            )
            LiveStatPill(
                label = "DURATA SCURSĂ",
                value = fmtClockSec(elapsedSec),
                sub = if ((live?.aggregatePulses ?: 0) > 0) "${live?.aggregatePulses} impulsuri" else "0 text salvat",
                color = TextPrimary,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(10.dp))
        Text(
            text = when {
                blocked == 0 ->
                    "Orice aplicație blocată deschisă acum te avertizează contextual și te întoarce pe Home după 3 secunde."
                lastBlockedLabel.isNotBlank() && blocked >= 3 ->
                    "Ai încercat de $blocked ori (ultima dată: $lastBlockedLabel). Sfat: pornește jocul „Ascunde Telefonul” din Găsire pe laptop."
                lastBlockedLabel.isNotBlank() ->
                    "Ultima întrerupere oprită: $lastBlockedLabel (${FocusCoach.contextLabel(live?.lastContextCode.orEmpty())}). Rămâi în ritm."
                else ->
                    "Scutul a oprit $blocked întreruperi în această sesiune. Statistici agregate, fără colectarea textului tastat."
            },
            style = BodyTiny.copy(color = TextSecondary, fontSize = 12.sp, lineHeight = 16.sp)
        )
    }
}

@Composable
private fun LiveStatPill(
    label: String,
    value: String,
    sub: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(ChipShape)
            .background(Color(0x2E000000))
            .border(1.dp, Color(0x22FFFFFF), ChipShape)
            .padding(horizontal = 9.dp, vertical = 8.dp)
    ) {
        Text(label, style = monoLabel(7, 0.08f).copy(color = TextDim), maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Text(value, style = TitleModule.copy(fontSize = 19.sp, lineHeight = 21.sp, color = color), maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(sub, style = BodyTiny.copy(color = TextSecondary, fontSize = 10.5.sp), maxLines = 1)
    }
}

/**
 * Istoric zilnic și săptămânal (7 zile) al sesiunilor de Focus / Detox:
 * timp efectiv de focus, număr de întreruperi oprite și evoluția pe săptămână.
 */
@Composable
private fun FocusProgressHistoryCard(
    history: FocusCoach.ProgressHistory,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        NatureSectionHeader("Progres Focus · Azi și 7 zile")
        Spacer(Modifier.height(8.dp))
        ForjaCard(Modifier.fillMaxWidth(), fill = FocusCardFill, stroke = FocusCardStroke) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "AZI · ${Fmt.durationHm(history.todayEffectiveMin).uppercase()} EFECTIV",
                    style = monoLabel(9, 0.12f).copy(color = Accent2)
                )
                Text(
                    "${history.weekEfficiencyPct}% EFICIENȚĂ 7Z",
                    style = monoLabel(8, 0.10f).copy(color = if (history.weekEfficiencyPct >= 85) Positive else TextSecondary)
                )
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LiveStatPill(
                    label = "FOCUS AZI",
                    value = Fmt.durationHm(history.todayEffectiveMin),
                    sub = "${history.todaySessions} sesiuni",
                    color = TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                LiveStatPill(
                    label = "OPRIRI AZI",
                    value = "×${history.todayInterruptions}",
                    sub = if (history.todayInterruptions == 0) "fără abateri" else "blocate",
                    color = if (history.todayInterruptions == 0) Positive else EmberHot,
                    modifier = Modifier.weight(1f)
                )
                LiveStatPill(
                    label = "FOCUS 7 ZILE",
                    value = Fmt.durationHm(history.weekEffectiveMin),
                    sub = "×${history.weekInterruptions} opriri",
                    color = Accent2,
                    modifier = Modifier.weight(1f)
                )
            }

            if (history.days.size == 7) {
                Spacer(Modifier.height(14.dp))
                val maxMin = (history.days.maxOfOrNull { it.effectiveMin } ?: 0).coerceAtLeast(30)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(74.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    history.days.forEachIndexed { idx, bucket ->
                        val isToday = idx == history.days.lastIndex
                        val dayIdx = ((java.time.LocalDate.ofEpochDay(bucket.epochDay).dayOfWeek.value - 1) + 7) % 7
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (bucket.interruptions > 0) {
                                Text(
                                    "×${bucket.interruptions}",
                                    style = monoLabel(7, 0.04f).copy(color = EmberHot)
                                )
                                Spacer(Modifier.height(2.dp))
                            }
                            Box(
                                Modifier
                                    .width(20.dp)
                                    .weight(1f, fill = false)
                                    .height(((bucket.effectiveMin.toFloat() / maxMin) * 44f).coerceIn(4f, 44f).dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isToday) AccentGradient
                                        else if (bucket.effectiveMin > 0) androidx.compose.ui.graphics.Brush.verticalGradient(
                                            listOf(Color(0xFF536942), Color(0xFF344229))
                                        )
                                        else androidx.compose.ui.graphics.Brush.verticalGradient(
                                            listOf(Color(0xFF2E2E36), Color(0xFF202026))
                                        )
                                    )
                            )
                            Spacer(Modifier.height(5.dp))
                            Text(
                                if (isToday) "azi" else Fmt.dayLetters[dayIdx],
                                style = monoLabel(8, 0.08f).copy(color = if (isToday) Accent2 else TextDim)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                history.trendNote,
                style = BodySmall.copy(color = TextSecondary, fontSize = 12.5.sp, lineHeight = 17.sp)
            )
        }
    }
}
