package com.forja.app.feature.workout

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.forja.app.core.designsystem.*
import com.forja.app.core.designsystem.components.*
import com.forja.app.core.music.Music
import com.forja.app.core.music.MusicSource
import com.forja.app.core.music.MusicStarter
import com.forja.app.core.util.Fmt
import kotlinx.coroutines.delay

/** Sesiunea live: video demo, unghi frontal/lateral, serii mari, inel pauză 90s, auto-avans. */
@Composable
fun WorkoutLiveScreen(onExit: () -> Unit) {
    val activity = LocalContext.current as ComponentActivity
    val vm: WorkoutViewModel = viewModel(viewModelStoreOwner = activity)
    val live by vm.live.collectAsState()
    val toast = LocalToast.current

    LaunchedEffect(live.toastKey) {
        if (live.toast.isNotEmpty()) toast.show(live.toast)
    }
    LaunchedEffect(live.finished) {
        if (live.finished) {
            delay(700)
            onExit()
        }
    }
    // Înapoi = „Încheie”: hubul nu are „continuă sesiunea”, deci muzica FORJA (coada, împrumutul) se încheie odată cu ea.
    // Afară de Înapoi-ul ei pentru ecranul Spotify, ajuns chiar după ce FORJA l-a închis singură: sesiunea continuă.
    BackHandler {
        if (MusicStarter.swallowBack()) return@BackHandler
        if (!live.finished) vm.endEarly()
        onExit()
    }

    // Cronometru sesiune
    var elapsed by remember { mutableStateOf(0L) }
    LaunchedEffect(live.startedAt, live.paused, live.pausedMs) {
        while (true) {
            elapsed = live.elapsedSec()
            delay(1000)
        }
    }

    // Ecranul rămâne aprins cât ține sesiunea: între serii te uiți la demonstrație, iar coada muzicii merge sigur.
    val view = LocalView.current
    DisposableEffect(view) {
        val before = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = before }
    }

    // Muzica: discul de pe video (cât faci seria) și banda de sub inelul pauzei.
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) vm.refreshDnd() }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    // Demonstrația (mută) nu trebuie luată drept muzică de verificarea fără acces.
    DisposableEffect(Unit) {
        Music.ownVideo(context, true)
        onDispose { Music.ownVideo(context, false) }
    }
    val music by vm.music.collectAsState()
    val track by Music.nowPlaying.collectAsState()
    val audible by Music.audible.collectAsState()
    val start by MusicStarter.state.collectAsState()
    val origin by MusicStarter.origin.collectAsState()
    val queue by MusicStarter.queue.collectAsState()
    var anchor by remember { mutableStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(track) { anchor = android.os.SystemClock.elapsedRealtime() }
    val clock by produceState(android.os.SystemClock.elapsedRealtime(), track?.playing) {
        while (track?.playing == true) {
            value = android.os.SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }
    val art = track?.art
    val artBitmap = remember(art) { art?.asImageBitmap() }
    val position = track?.let { it.positionMs + if (it.playing) (clock - anchor).coerceAtLeast(0L) else 0L } ?: 0L
    val disc = discUi(start, origin == MusicSource.WORKOUT, track, artBitmap, position, queue != null, audible = !music.access && audible)
    val showMusic = music.on || track != null || disc.phase != DiscPhase.IDLE
    // „Nu a pornit.” fără nimic de deschis: atingerea încearcă din nou (nu mai deschide un player care nu există).
    val retry = disc.phase == DiscPhase.FAILED && disc.action == null
    val onDisc: () -> Unit = {
        when (disc.phase) {
            DiscPhase.NEEDS_TAP -> MusicStarter.tap(context)
            DiscPhase.FAILED -> if (retry) vm.startMusicNow() else MusicStarter.tap(context)
            DiscPhase.IDLE -> vm.startMusicNow()
            DiscPhase.STARTING -> Unit
            DiscPhase.PLAYING, DiscPhase.PAUSED -> MusicStarter.toggle(context, MusicSource.WORKOUT) { vm.startMusicNow() }
        }
    }
    // Spotify n-a primit piesele cerute azi: un singur rând pe antrenament, când ecranul chiar se vede.
    val notice by MusicStarter.notice.collectAsStateWithLifecycle()
    LaunchedEffect(notice) {
        notice?.let {
            toast.show(it)
            MusicStarter.noticeShown()
        }
    }

    WorkoutLiveContent(
        live = live,
        elapsedSec = elapsed,
        disc = disc,
        showMusic = showMusic,
        actions = LiveActions(
            onEnd = { vm.endEarly(); onExit() },
            onPause = { vm.pause() },
            onResume = { vm.resume() },
            onToggleAngle = { vm.toggleAngle() },
            onFinishSet = { vm.finishSet() },
            onAddRest = { vm.addRest() },
            onSkipRest = { vm.skipRest() },
            onDisc = onDisc,
            onOpenPlayer = { MusicStarter.openPlayer(context) },
            onNext = { MusicStarter.next(context) },
            onPrevious = { MusicStarter.previous(context) },
            onOpen = { if (retry) vm.startMusicNow() else MusicStarter.tap(context) },
            onToggleDnd = { vm.toggleLiveDnd() },
            onPowerSong = { vm.triggerPowerSong() }
        )
    )
}

/** Acțiunile sesiunii live (seria, pauza, muzica). */
data class LiveActions(
    val onEnd: () -> Unit = {},
    val onPause: () -> Unit = {},
    val onResume: () -> Unit = {},
    val onToggleAngle: () -> Unit = {},
    val onFinishSet: () -> Unit = {},
    val onAddRest: () -> Unit = {},
    val onSkipRest: () -> Unit = {},
    val onDisc: () -> Unit = {},
    val onOpenPlayer: () -> Unit = {},
    val onNext: () -> Unit = {},
    val onPrevious: () -> Unit = {},
    val onOpen: () -> Unit = {},
    val onToggleDnd: () -> Unit = {},
    val onPowerSong: (() -> Unit)? = null
)

/** Sesiunea live, fără ViewModel (și pentru capturi): video, serii / pauză, discul și banda muzicii, „Urmează”. */
@Composable
fun WorkoutLiveContent(live: LiveState, elapsedSec: Long, disc: DiscUi, showMusic: Boolean, actions: LiveActions) {
    val ex = live.current
    if (ex == null) {
        Box(Modifier.fillMaxSize().background(Surface0), contentAlignment = Alignment.Center) {
            Text("Nicio sesiune pornită. Alege un plan.", style = Body)
        }
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Surface0)
            .verticalScroll(rememberScrollState())
    ) {
        // Video demo 392dp + unghi comutabil
        Box(Modifier.fillMaxWidth().height(392.dp)) {
            VideoSurface(
                url = if (live.angleFront) ex.videoFront else ex.videoSide,
                posterUrl = ex.thumb,
                modifier = Modifier.fillMaxSize()
            )
            BoxScopeBottomScrim()
            TopScrim()

            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (live.paused) "ÎN PAUZĂ · ${Fmt.durationMs(elapsedSec)}" else "SESIUNE LIVE · ${Fmt.durationMs(elapsedSec)}",
                    style = monoLabel(9, 0.14f).copy(color = if (live.paused) EmberHot else Accent2),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(end = 8.dp)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OverVideoDndButton(active = live.dndOn, onClick = actions.onToggleDnd)
                    Spacer(Modifier.width(6.dp))
                    // Pauza cerută de om (și cu vocea: „pauză” / „continuă”): cronometrul stă, muzica FORJA tace.
                    OverVideoButton(
                        text = if (live.paused) "Continuă" else "Pauză",
                        onClick = if (live.paused) actions.onResume else actions.onPause,
                        padV = 10.dp,
                        padH = 12.dp
                    )
                    Spacer(Modifier.width(6.dp))
                    OverVideoButton(
                        text = "Încheie",
                        onClick = actions.onEnd,
                        padV = 10.dp,
                        padH = 12.dp
                    )
                }
            }

            Column(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(16.dp)
            ) {
                Text(
                    "EXERCIȚIUL ${live.exPos + 1} / ${live.exercises.size}",
                    style = monoLabel(9, 0.14f).copy(color = TextSecondary)
                )
                Spacer(Modifier.height(4.dp))
                Text(ex.name, style = TitleModule.copy(fontSize = 24.sp, lineHeight = 27.sp))
                Spacer(Modifier.height(10.dp))
                MonoButton(
                    text = if (live.angleFront) "UNGHI: FRONTAL · atinge" else "UNGHI: LATERAL · atinge",
                    onClick = actions.onToggleAngle
                )
            }
        }

        if (showMusic && !live.resting) {
            Spacer(Modifier.height(10.dp))
            LiveSetMusicStrip(
                ui = disc,
                onPrevious = actions.onPrevious,
                onToggle = actions.onDisc,
                onNext = actions.onNext,
                onOpen = actions.onOpen,
                onPowerSong = actions.onPowerSong,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
            Spacer(Modifier.height(12.dp))
        } else {
            Spacer(Modifier.height(18.dp))
        }

        if (!live.resting) {
            // Numerale mari: SERIA n/total · REPETĂRI · SARCINĂ — pe un singur rând, fără rupere. Etichetele stau pe un
            // rând, cifrele pe aceeași linie de bază: sarcina lungă („62,5”, 26 sp) nu mai coboară eticheta KG.
            val spokenLoad = if (ex.load.equals(ex.loadLabel, ignoreCase = true)) ex.load else "${ex.load} ${ex.loadLabel.lowercase()}"
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .clearAndSetSemantics { contentDescription = "Seria ${live.setNo} din ${ex.sets}, ${ex.reps} repetări, $spokenLoad" }
            ) {
                Row(Modifier.fillMaxWidth()) {
                    SectionLabel("Seria", Modifier.weight(1f))
                    SectionLabel("Repetări", Modifier.weight(1f))
                    SectionLabel(ex.loadLabel, Modifier.weight(1.15f))
                }
                Row(Modifier.fillMaxWidth()) {
                    Row(Modifier.weight(1f).alignByBaseline()) {
                        Text("${live.setNo}", style = heroNumeral(42), maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline())
                        Text("/${ex.sets}", style = heroNumeral(20).copy(color = TextDim), maxLines = 1, modifier = Modifier.alignByBaseline())
                    }
                    Text("${ex.reps}", style = heroNumeral(42), maxLines = 1, softWrap = false, modifier = Modifier.weight(1f).alignByBaseline())
                    Text(
                        ex.load,
                        style = heroNumeral(if (ex.load.length > 3) 26 else 42),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier.weight(1.15f).alignByBaseline()
                    )
                }
            }

            Spacer(Modifier.height(22.dp))
        } else {
            // Inel pauză 90s (echivalentul dashoffset 339 din prototip)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val progress by animateFloatAsState(
                        targetValue = live.restLeft / 90f.coerceAtLeast(1f),
                        animationSpec = tween(1000), label = "rest"
                    )
                    Box(contentAlignment = Alignment.Center) {
                        Canvas(Modifier.size(124.dp)) {
                            val sw = 8.dp.toPx()
                            val arc = Size(size.width - sw, size.height - sw)
                            val tl = Offset(sw / 2, sw / 2)
                            drawArc(Color(0x1AFFFFFF), -90f, 360f, false, topLeft = tl, size = arc, style = Stroke(sw, cap = StrokeCap.Round))
                            drawArc(
                                brush = AccentGradient, startAngle = -90f,
                                sweepAngle = 360f * progress.coerceIn(0f, 1f),
                                useCenter = false, topLeft = tl, size = arc,
                                style = Stroke(sw, cap = StrokeCap.Round)
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("${live.restLeft}", style = heroNumeral(46))
                            Text("PAUZĂ — 90 S", style = monoLabel(8, 0.14f))
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row {
                        SecondaryButton("+15 s", onClick = actions.onAddRest)
                        Spacer(Modifier.width(10.dp))
                        SecondaryButton("Sari pauza", onClick = actions.onSkipRest)
                    }
                }
            }
            if (showMusic) {
                Spacer(Modifier.height(16.dp))
                RestMusicStrip(
                    ui = disc,
                    onPrevious = actions.onPrevious,
                    onToggle = actions.onDisc,
                    onNext = actions.onNext,
                    onOpen = actions.onOpen,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
            }
            Spacer(Modifier.height(22.dp))
        }

        AnimatedVisibility(visible = !live.resting || live.paused, enter = fadeIn(), exit = fadeOut()) {
            PrimaryButton(
                text = if (live.paused) "Continuă antrenamentul" else "Termină seria",
                onClick = if (live.paused) actions.onResume else actions.onFinishSet,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            )
        }

        Spacer(Modifier.height(20.dp))

        // Strip URMEAZĂ
        SectionLabel("Urmează", Modifier.padding(horizontal = 20.dp))
        Spacer(Modifier.height(8.dp))
        ForjaCard(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            padding = 10.dp
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(
                    model = live.next?.thumb
                        ?: "https://t3.ftcdn.net/jpg/10/16/02/48/500_F_1016024842_sVPfKb4a4gZkZ7XjEjnGtdkeYz1eF2Gz.jpg",
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 44.dp, height = 54.dp)
                        .clip(ThumbShape)
                )
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        live.next?.name ?: "Stretching și respirație · 5 min",
                        style = BodyStrong.copy(fontSize = 14.sp)
                    )
                    live.next?.let {
                        Text(
                            "${it.sets} ${if (it.sets == 1) "SERIE" else "SERII"} × ${it.reps} REP",
                            style = monoLabel(9, 0.10f).copy(color = TextSecondary)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(40.dp))
    }
}

/** Buton circular compact Nu deranja (⊝) peste video — nu rupe bara de sus pe ecrane înguste (360dp / S23). */
@Composable
private fun OverVideoDndButton(active: Boolean, onClick: () -> Unit) {
    val borderTint = if (active) Positive.copy(alpha = 0.85f) else Color(0x24FFFFFF)
    val fillTint = if (active) Color(0x382FBE71) else OverVideoFill
    val iconTint = if (active) Positive else TextSecondary
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(fillTint)
            .border(1.dp, borderTint, CircleShape)
            .clearAndSetSemantics { contentDescription = if (active) "Nu deranja activ" else "Nu deranja oprit" }
            .pressable(onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(16.dp)) {
            val r = size.minDimension * 0.44f
            drawCircle(color = iconTint, radius = r, style = Stroke(width = 1.7.dp.toPx()))
            drawLine(
                color = iconTint,
                start = Offset(center.x - r * 0.48f, center.y),
                end = Offset(center.x + r * 0.48f, center.y),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}
