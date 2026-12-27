package com.forja.app.feature.dashboard

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.DirectionsRun
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.forja.app.ForjaApp
import com.forja.app.core.data.Friend
import com.forja.app.core.designsystem.*
import com.forja.app.core.designsystem.components.*
import com.forja.app.core.util.Fmt
import com.forja.app.navigation.Route
import kotlinx.coroutines.flow.first

private data class ModuleCard(
    val title: String, val subtitle: String, val image: String, val route: String,
    /** Progresul viu (0..1) desenat ca bară subțire pe placă; null = fără bară. */
    val progress: Float? = null
)

/** Ghidajul primei vizite (≤ 90 de caractere pe pas): ce e pe panou, spus o dată; apoi panoul arată doar cifre. */
private val PANOU_STEPS = listOf(
    CoachStep("panou.profil", "Profilul tău: setări, codul de invitație și ghidajul."),
    CoachStep("panou.miscare", "Kilometrii de azi. Dedesubt, săptămâna: atinge-o pentru toate turele."),
    CoachStep("panou.cifre", "Ziua în cifre: mese, km, antrenamente, somn, focus. Glisează."),
    CoachStep("panou.prieteni", "Camarazii tăi, live. Le dai codul din Profil și vă vedeți pe hartă.", MascotState.Happy)
)

/** Dashboard „Ziua ta" — date reale: km din activități, mese din jurnal, somn din sesiuni. */
@Composable
fun DashboardScreen(
    onOpenModule: (String) -> Unit,
    onOpenProfile: () -> Unit,
    onOpenMap: () -> Unit,
    onOpenActivities: () -> Unit = {},
    onOpenSoldier: () -> Unit = {}
) {
    val context = LocalContext.current
    val app = remember { ForjaApp.from(context) }

    val weekDistance by app.db.activityDao().distanceSince(Fmt.startOfWeekMillis()).collectAsState(initial = 0.0)
    val yesterdayStart = Fmt.startOfDayMillis(1)
    val todayStart = Fmt.startOfDayMillis(0)
    val activitiesToday by app.db.activityDao().since(todayStart).collectAsState(initial = emptyList())
    val lastSleep by app.db.sleepDao().lastFinished().collectAsState(initial = null)
    val kcalToday by app.db.mealDao().kcalForDay(Fmt.epochDay()).collectAsState(initial = 0)
    val lastWorkout by app.db.workoutDao().lastSession().collectAsState(initial = null)
    val mealsToday by app.db.mealDao().mealsForDay(Fmt.epochDay()).collectAsState(initial = emptyList())
    val workoutsWeek by app.db.workoutDao().sessionCountSince(Fmt.startOfWeekMillis()).collectAsState(initial = 0)
    val forest by app.prefs.focusForest.collectAsState(initial = Triple(0, 0, 0))
    val cellCount by app.db.exploreDao().countCells().collectAsState(initial = 0)
    val placesList by app.db.exploreDao().places().collectAsState(initial = emptyList())
    val placeCount = placesList.size
    val inventory by com.forja.app.core.inventory.Inventory.progress.collectAsState()

    var name by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { name = app.prefs.cachedName.first().ifBlank { "Sportiv" } }

    var friends by remember { mutableStateOf<List<Friend>>(emptyList()) }
    LaunchedEffect(Unit) {
        val uid = app.auth.currentUid ?: return@LaunchedEffect
        app.friends.friendsFlow(uid).collect { friends = it }
    }

    val todayKm = activitiesToday.sumOf { it.distanceM } / 1000.0
    val focusMin = forest.first * 15 + forest.third / 60

    val modules = listOf(
        ModuleCard(
            "Antrenament",
            lastWorkout?.let { "ultima: ${it.planName.lowercase()}" } ?: "începe primul plan",
            "https://t4.ftcdn.net/jpg/06/22/38/57/500_F_622385753_VgquhCDAoHqLCGy3w8Q9zUEpxDLGfX54.jpg",
            Route.WORKOUT
        ),
        ModuleCard(
            "Nutriție",
            if (kcalToday > 0) "$kcalToday kcal azi" else "scanează prima masă",
            "https://t3.ftcdn.net/jpg/03/30/19/86/500_F_330198627_aQsy9t5HhOn7TIsd6FEB0FJvKz4IqdhH.jpg",
            Route.NUTRITION
        ),
        ModuleCard(
            "Somn",
            lastSleep?.let {
                val min = (((it.endAt ?: it.startAt) - it.startAt) / 60000).toInt()
                Fmt.durationHm(min) + " aseară"
            } ?: "pornește diseară",
            "https://t3.ftcdn.net/jpg/05/62/79/66/500_F_562796663_NJKtdLr9EatSHwup53J47QNnYOCr0ZZ8.jpg",
            Route.SLEEP
        ),
        ModuleCard(
            "Focus",
            if (focusMin > 0) "$focusMin min azi" else "timpul tău, apărat",
            "https://t3.ftcdn.net/jpg/10/16/02/48/500_F_1016024842_sVPfKb4a4gZkZ7XjEjnGtdkeYz1eF2Gz.jpg",
            Route.FOCUS
        ),
        // v4.0 — Explorarea: zonele deblocate la plimbare și locurile unde ai stat.
        ModuleCard(
            "Explorare",
            if (cellCount > 0) "$cellCount zone · $placeCount ${if (placeCount == 1) "loc" else "locuri"}"
            else "prima plimbare",
            com.forja.app.core.media.Media.mediaUrl("354016637.jpg")
                ?: "https://t4.ftcdn.net/jpg/04/30/39/81/500_F_430398119_8X2LMR6p3pWYrpsvH3DYgYUz32PfnxXl.jpg",
            Route.MAP
        ),
        // v4.3 — Inventarul (înlocuiește Curățenia): procentul viu cât analiza merge în fundal.
        inventoryTile(inventory)
    )

    CoachMarks(screen = "panou", steps = PANOU_STEPS) {
        Column(
            Modifier
                .fillMaxSize()
                .topoBackground(decor = false)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 120.dp)
        ) {
            // Antet compact pe fundal topografic — fără hero-video
            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("${Fmt.greeting()}, ${name.split(' ').firstOrNull() ?: ""}".trim(), style = BodyStrong.copy(fontSize = 16.sp))
                    Spacer(Modifier.height(6.dp))
                    // Ștampila postului — numele postului, nu ora; momentul zilei îl duce salutul de deasupra.
                    // Fără animație, fila revine des în ecran.
                    StampLabel("RAPORT DE ZI", rotationDeg = -4f, appear = false)
                }
                Box(Modifier.coachTarget("panou.profil").pressable(onOpenProfile)) {
                    Avatar(name = name, size = 40.dp, ring = true)
                }
            }

            // Casca: dacă ai venit dintr-un mesaj, te așteaptă aici în aceeași poză, cu aceeași replică (o singură dată).
            com.forja.app.core.notify.NudgeEcho(Modifier.padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 12.dp))
            Spacer(Modifier.height(4.dp))

            // Casca în uniformă (5.0): gradul, drumul spre următorul și misiunile de azi — o atingere deschide Cazarma.
            com.forja.app.feature.soldier.SoldierCard(Modifier.padding(horizontal = 20.dp), onOpen = onOpenSoldier)
            Spacer(Modifier.height(12.dp))

            // Planul zilei cu Casca (5.7): ținuta operațională a zilei, obiectivele scurte și acțiunea cu 1 atingere.
            OpOrderCard(Modifier.padding(horizontal = 20.dp), onOpenModule = onOpenModule)
            Spacer(Modifier.height(12.dp))

            // Motivația zilei — imagine + citat, cu ghidul care „dansează"
            MotivationCard()
            Spacer(Modifier.height(12.dp))

            // Mișcarea — video cu alergarea, într-un card, cu km-ii de azi peste el
            Box(
                Modifier
                    .padding(horizontal = 20.dp)
                    .coachTarget("panou.miscare")
                    .fillMaxWidth()
                    .height(190.dp)
                    .clip(RoundedCornerShape(Radii.card))
                    .border(1.dp, StrokeCard, RoundedCornerShape(Radii.card))
            ) {
                VideoSurface(
                    url = "https://v.ftcdn.net/10/70/20/79/700_F_1070207993_vIfgD2rf5RWK9Sz68WonFo6D78QWfBWy_ST.mp4",
                    posterUrl = "https://t4.ftcdn.net/jpg/04/30/39/81/500_F_430398119_8X2LMR6p3pWYrpsvH3DYgYUz32PfnxXl.jpg",
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    Modifier.fillMaxSize().background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            0f to Color(0x1A0A0A0B), 0.55f to Color(0x8C0A0A0B), 1f to Color(0xF20A0A0B)
                        )
                    )
                )
                Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        CountUpNumeral(target = todayKm.toFloat(), size = 40, decimals = 1)
                        Spacer(Modifier.width(8.dp))
                        Text("km azi", style = Body.copy(color = TextSecondary), modifier = Modifier.padding(bottom = 6.dp))
                    }
                    Text(
                        if (todayKm > 0 || weekDistance > 0) "săptămâna · ${Fmt.km(weekDistance)} km ›" else "prima tură ›",
                        style = BodySmall.copy(color = TextSecondary),
                        modifier = Modifier.pressable(if (todayKm > 0 || weekDistance > 0) onOpenActivities else onOpenMap)
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            SectionLabel("Progresul de azi", Modifier.padding(horizontal = 20.dp))
            Spacer(Modifier.height(10.dp))
            val sleepStat = lastSleep?.let {
                Fmt.durationHm((((it.endAt ?: it.startAt) - it.startAt) / 60000).toInt())
            } ?: "—"
            Row(
                Modifier.coachTarget("panou.cifre").fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp)
            ) {
                StatCard(Icons.Outlined.Restaurant, "${mealsToday.size}", "mese azi")
                Spacer(Modifier.width(10.dp))
                StatCard(Icons.Outlined.DirectionsRun, Fmt.km(todayKm), "km azi")
                Spacer(Modifier.width(10.dp))
                StatCard(Icons.Outlined.FitnessCenter, "$workoutsWeek", "antren. săpt.")
                Spacer(Modifier.width(10.dp))
                StatCard(Icons.Outlined.Bedtime, sleepStat, "somn aseară")
                Spacer(Modifier.width(10.dp))
                StatCard(Icons.Outlined.CenterFocusStrong, "${focusMin}m", "focus azi")
            }

            Spacer(Modifier.height(22.dp))

            // Prietenii — reali, cu stare live onestă
            Column(Modifier.coachTarget("panou.prieteni")) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionLabel("Prieteni acum")
                    Text(
                        "Harta ›", style = BodySmall.copy(color = Accent2),
                        modifier = Modifier.pressable(onOpenMap)
                    )
                }
                Spacer(Modifier.height(10.dp))
                if (friends.isEmpty()) {
                    ForjaCard(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Niciun camarad încă.", style = BodyStrong, modifier = Modifier.weight(1f))
                            Text(
                                "Codul tău ›", style = BodySmall.copy(color = Accent2),
                                modifier = Modifier.pressable(onOpenProfile)
                            )
                        }
                    }
                } else {
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp)) {
                        items(friends, key = { it.uid }) { f ->
                            Column(
                                Modifier
                                    .padding(end = 14.dp)
                                    .pressable(onOpenMap),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                val active = f.state in setOf("walk", "run", "ride", "gym") &&
                                        System.currentTimeMillis() - f.locUpdatedAt < 15 * 60_000
                                Avatar(name = f.name, size = 52.dp, ring = true, live = active)
                                Spacer(Modifier.height(6.dp))
                                Text(f.name.split(' ').first(), style = BodySmall.copy(color = TextPrimary))
                                Text(
                                    when {
                                        f.ghost -> "fantomă"
                                        f.state == "run" -> "aleargă"
                                        f.state == "ride" -> "pe roți"
                                        f.state == "walk" -> "se plimbă"
                                        f.state == "sleep" -> "doarme"
                                        else -> Fmt.freshness(f.locUpdatedAt)
                                    },
                                    style = BodyTiny.copy(color = if (active) Accent2 else TextDim)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(22.dp))
            SectionLabel("Modulele tale", Modifier.padding(horizontal = 20.dp))
            Spacer(Modifier.height(10.dp))

            // Grid 2×2 module cu foto reale
            Column(Modifier.padding(horizontal = 20.dp)) {
                for (row in modules.chunked(2)) {
                    Row(Modifier.fillMaxWidth()) {
                        for ((i, m) in row.withIndex()) {
                            ModuleTile(
                                m,
                                Modifier
                                    .weight(1f)
                                    .padding(end = if (i == 0) 10.dp else 0.dp),
                                onClick = { onOpenModule(m.route) }
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}

/** Motivația zilei: o singură carte curată — imagine în fundal și citatul zilei, cu ghidul care „dansează". Salutul stă în antet. */
@Composable
private fun MotivationCard() {
    // Fundalurile rămân; citatul vine din fondul comun (Tone.general) și e același toată ziua, altul mâine.
    // Imaginea urmează indexul citatului (modulo lista de imagini), deci e și ea stabilă pe zi.
    val images = listOf(
        "https://t4.ftcdn.net/jpg/06/22/38/57/500_F_622385753_VgquhCDAoHqLCGy3w8Q9zUEpxDLGfX54.jpg",
        "https://t4.ftcdn.net/jpg/04/30/39/81/500_F_430398119_8X2LMR6p3pWYrpsvH3DYgYUz32PfnxXl.jpg",
        "https://t3.ftcdn.net/jpg/03/30/19/86/500_F_330198627_aQsy9t5HhOn7TIsd6FEB0FJvKz4IqdhH.jpg",
        "https://t3.ftcdn.net/jpg/05/62/79/66/500_F_562796663_NJKtdLr9EatSHwup53J47QNnYOCr0ZZ8.jpg"
    )
    val quote = remember { Tone.ofDay(Tone.general) }
    val image = remember(quote) { images[Math.floorMod(Tone.general.indexOf(quote), images.size)] }
    val mascot = remember { com.forja.app.core.media.Media.mediaUrl("guide.jpg") }
    val infinite = rememberInfiniteTransition(label = "dance")
    val rot by infinite.animateFloat(-7f, 7f, infiniteRepeatable(tween(1300), RepeatMode.Reverse), label = "rot")
    val sc by infinite.animateFloat(0.96f, 1.06f, infiniteRepeatable(tween(1000), RepeatMode.Reverse), label = "sc")
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(160.dp)
            .clip(RoundedCornerShape(Radii.card)).border(1.dp, StrokeCard, RoundedCornerShape(Radii.card))
    ) {
        AsyncImage(model = image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(
            Modifier.fillMaxSize().background(
                androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0x40000000), Color(0xF20A0A0B)))
            )
        )
        Box(
            Modifier.align(Alignment.TopEnd).padding(12.dp).size(46.dp)
                .graphicsLayer { rotationZ = rot; scaleX = sc; scaleY = sc }
                .clip(CircleShape).background(Color(0x1F6F855A)).border(1.dp, Color(0x4D6F855A), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (mascot != null) {
                AsyncImage(model = mascot, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(CircleShape))
            }
        }
        Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
            // Singurul citat cald al ecranului.
            WarmQuote(quote)
        }
    }
}

@Composable
private fun StatCard(icon: ImageVector, value: String, label: String) {
    Column(
        Modifier.width(98.dp).clip(RoundedCornerShape(Radii.card)).background(Surface1)
            .border(1.dp, StrokeCard, RoundedCornerShape(Radii.card)).padding(vertical = 14.dp, horizontal = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = label, tint = Accent2, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(6.dp))
        Text(value, style = BodyStrong.copy(fontSize = 17.sp), maxLines = 1)
        Text(label, style = BodyTiny.copy(color = TextSecondary), textAlign = TextAlign.Center, maxLines = 1)
    }
}

// Culorile barei de progres a Inventarului (prototipul 4.3: amber #F3B952 pe pistă albă la 16 %).
private val InventoryBarFill = Color(0xFFF3B952)
private val InventoryBarTrack = Color(0x29FFFFFF)

/** Placa Inventarului: procentul viu cât rularea e activă, „dosarele sunt gata” la final. */
private fun inventoryTile(p: com.forja.app.core.inventory.InvProgress?): ModuleCard {
    val stage = p?.stage
    val running = stage == com.forja.app.core.inventory.InvStage.Scanning ||
        stage == com.forja.app.core.inventory.InvStage.Grouping ||
        stage == com.forja.app.core.inventory.InvStage.Naming ||
        stage == com.forja.app.core.inventory.InvStage.Applying
    val pct = if (p != null && p.total > 0) ((p.done.toLong() * 100) / p.total).toInt().coerceIn(0, 100) else 0
    return ModuleCard(
        "Inventar",
        when {
            running && stage == com.forja.app.core.inventory.InvStage.Applying -> "aplic · $pct\u00A0%"
            running -> "în curs · $pct\u00A0%"
            stage == com.forja.app.core.inventory.InvStage.Ready -> "dosarele sunt gata"
            else -> "ce curățăm azi?"   // textul Lanei, păstrat
        },
        com.forja.app.core.media.Media.mediaUrl("snd_noise.jpg")
            ?: "https://t3.ftcdn.net/jpg/05/62/79/66/500_F_562796663_NJKtdLr9EatSHwup53J47QNnYOCr0ZZ8.jpg",
        Route.CLEANUP,
        progress = if (running) pct / 100f else null
    )
}

@Composable
private fun ModuleTile(m: ModuleCard, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Radii.card)
    Box(
        modifier
            .height(118.dp)
            .clip(shape)
            .background(Surface1)
            .border(1.dp, StrokeCard, shape)
            .pressable(onClick)
    ) {
        AsyncImage(
            model = m.image,
            contentDescription = m.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        0f to Color(0x330A0A0B), 0.55f to Color(0xB30A0A0B), 1f to Color(0xF20A0A0B)
                    )
                )
        )
        Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
            Text(m.title, style = BodyStrong.copy(fontSize = 15.sp))
            Text(m.subtitle, style = BodyTiny.copy(color = TextSecondary))
        }
        // Progresul viu (Inventarul): bară amber de 3 dp pe marginea de jos.
        m.progress?.let { f ->
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(InventoryBarTrack)) {
                Box(Modifier.fillMaxWidth(f.coerceIn(0f, 1f)).fillMaxHeight().background(InventoryBarFill))
            }
        }
    }
}
