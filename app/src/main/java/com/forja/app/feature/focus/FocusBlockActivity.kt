package com.forja.app.feature.focus

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forja.app.core.designsystem.*
import com.forja.app.core.designsystem.components.ForjaCard
import com.forja.app.core.designsystem.components.PrimaryButton
import com.forja.app.core.designsystem.components.StampLabel
import com.forja.app.core.detox.ForjaGuardService
import com.forja.app.core.focus.FocusCoach
import com.forja.app.core.focus.ReturnToForja
import java.util.Calendar
import kotlinx.coroutines.delay

/**
 * Ecranul care apare peste aplicația consemnată în timpul Focus / Detox:
 * - afișează mesajul contextual (ex: „Ai deschis Instagram în timpul sesiunii de focus. Mai ai 25 de minute.”);
 * - oferă o recomandare personalizată în funcție de frecvența întreruperilor și contextul detectat;
 * - după 3 secunde trimite automat utilizatorul pe Ecranul principal (`ForjaGuardService.performGuardAction("home")`),
 *   sau îl duce imediat în FORJA la apăsarea pe „La copac”.
 */
class FocusBlockActivity : ComponentActivity() {

    private data class BlockPayload(
        val label: String,
        val appLabel: String,
        val kind: String,
        val until: String,
        val remainingMin: Int,
        val attemptNum: Int,
        val totalHits: Int,
        val contextCode: String,
        val generation: Int
    )

    private var payloadState by mutableStateOf(
        BlockPayload(
            label = "Aplicația",
            appLabel = "Aplicația",
            kind = "focus",
            until = "18:00",
            remainingMin = 25,
            attemptNum = 1,
            totalHits = 1,
            contextCode = "app",
            generation = 0
        )
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        payloadState = parsePayload(intent, generation = 1)
        setContent {
            val payload = payloadState
            val copy = remember(payload) {
                FocusCoach.buildInterruptionCopy(
                    appLabel = payload.appLabel,
                    kind = payload.kind,
                    remainingMin = payload.remainingMin,
                    attemptNum = payload.attemptNum,
                    totalInterruptions = payload.totalHits,
                    contextCode = payload.contextCode
                )
            }
            var secondsLeft by remember(payload.generation) { mutableIntStateOf(FocusCoach.AUTO_HOME_SECONDS) }
            var cancelled by remember(payload.generation) { mutableStateOf(false) }

            LaunchedEffect(payload.generation, cancelled) {
                if (cancelled) return@LaunchedEffect
                for (s in FocusCoach.AUTO_HOME_SECONDS downTo 1) {
                    secondsLeft = s
                    delay(1_000L)
                    if (cancelled) return@LaunchedEffect
                }
                secondsLeft = 0
                if (!cancelled) {
                    sendToHomeScreen()
                }
            }

            ForjaTheme {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Surface0),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                    ) {
                        StampLabel("POST DE PAZĂ")
                        Spacer(Modifier.height(12.dp))

                        // Chip cu frecvența întreruperii și contextul ferestrei (fără text personal salvat)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .clip(ChipShape)
                                    .background(Color(0x26E0762E))
                                    .border(1.dp, Color(0x59E0762E), ChipShape)
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    "OPRIREA #${payload.attemptNum} · PÂNĂ LA ${payload.until}",
                                    style = monoLabel(8, 0.12f).copy(color = EmberHot)
                                )
                            }
                            if (copy.contextCode != "app") {
                                Box(
                                    Modifier
                                        .clip(ChipShape)
                                        .background(Surface1)
                                        .border(1.dp, Color(0x26FFFFFF), ChipShape)
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        copy.contextLabel.uppercase(),
                                        style = monoLabel(8, 0.10f).copy(color = TextSecondary)
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(18.dp))
                        val reduced = LocalReducedMotion.current
                        val sway = if (reduced) 0f else {
                            val infinite = rememberInfiniteTransition(label = "wind")
                            val v by infinite.animateFloat(
                                initialValue = -1f, targetValue = 1f,
                                animationSpec = infiniteRepeatable(tween(3600), RepeatMode.Reverse),
                                label = "sway"
                            )
                            v
                        }
                        GuardTree(sway)

                        Spacer(Modifier.height(20.dp))
                        Text(
                            text = copy.headline,
                            style = TitleModule.copy(fontSize = 22.sp, lineHeight = 27.sp),
                            textAlign = TextAlign.Center
                        )

                        Spacer(Modifier.height(12.dp))
                        ForjaCard(
                            modifier = Modifier.fillMaxWidth(),
                            fill = Color(0xE6121610),
                            stroke = Color(0x3890A873),
                            padding = 13.dp
                        ) {
                            Text(
                                "SFAT PERSONALIZAT · CONSILIER FOCUS",
                                style = monoLabel(8, 0.14f).copy(color = Accent2)
                            )
                            Spacer(Modifier.height(5.dp))
                            Text(
                                text = copy.recommendation,
                                style = BodySmall.copy(color = TextPrimary, fontSize = 13.5.sp, lineHeight = 18.sp)
                            )
                        }

                        Spacer(Modifier.height(16.dp))

                        // Cronometru vizibil pentru Auto-Home în 3 secunde (performGuardAction("home"))
                        val progressTarget = (secondsLeft.toFloat() / FocusCoach.AUTO_HOME_SECONDS.toFloat()).coerceIn(0f, 1f)
                        val animatedProgress by animateFloatAsState(
                            targetValue = progressTarget,
                            animationSpec = tween(durationMillis = 350),
                            label = "homeCountdown"
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(ChipShape)
                                .background(Surface1)
                                .border(1.dp, Color(0x22FFFFFF), ChipShape)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = if (secondsLeft > 0) {
                                    "Te trimitem pe Ecranul principal în ${secondsLeft}s…"
                                } else {
                                    "Ieșire pe Ecranul principal…"
                                },
                                style = monoLabel(9, 0.10f).copy(color = TextSecondary)
                            )
                            Spacer(Modifier.height(7.dp))
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(Color(0x1FFFFFFF))
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(animatedProgress)
                                        .fillMaxHeight()
                                        .clip(CircleShape)
                                        .background(AccentGradient)
                                )
                            }
                        }

                        Spacer(Modifier.height(18.dp))
                        PrimaryButton(
                            text = "La copac",
                            onClick = {
                                cancelled = true
                                ReturnToForja.go(this@FocusBlockActivity)
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        payloadState = parsePayload(intent, generation = payloadState.generation + 1)
    }

    private fun parsePayload(src: Intent?, generation: Int): BlockPayload {
        val rawLabel = src?.getStringExtra("label")?.takeIf { it.isNotBlank() } ?: "Aplicația"
        val appLabel = src?.getStringExtra("app_label")?.takeIf { it.isNotBlank() }
            ?: rawLabel.removePrefix("Detox:").trim().ifBlank { "Aplicația" }
        val kind = src?.getStringExtra("kind")?.takeIf { it == "detox" || it == "focus" }
            ?: if (rawLabel.startsWith("Detox", ignoreCase = true)) "detox" else "focus"
        val until = src?.getStringExtra("until")?.takeIf { it.isNotBlank() } ?: "18:00"
        val explicitRem = src?.getIntExtra("remaining_min", -1) ?: -1
        val remainingMin = if (explicitRem > 0) explicitRem else estimateRemainingFromClock(until)
        val attemptNum = (src?.getIntExtra("attempt_num", 1) ?: 1).coerceAtLeast(1)
        val totalHits = (src?.getIntExtra("total_hits", attemptNum) ?: attemptNum).coerceAtLeast(attemptNum)
        val contextCode = src?.getStringExtra("context_code")
            ?.takeIf { it in FocusCoach.ALL_CONTEXT_CODES } ?: "app"
        return BlockPayload(
            label = rawLabel,
            appLabel = appLabel,
            kind = kind,
            until = until,
            remainingMin = remainingMin,
            attemptNum = attemptNum,
            totalHits = totalHits,
            contextCode = contextCode,
            generation = generation
        )
    }

    private fun estimateRemainingFromClock(until: String): Int {
        val parts = until.split(':')
        if (parts.size != 2) return 15
        val h = parts[0].toIntOrNull() ?: return 15
        val m = parts[1].toIntOrNull() ?: return 15
        val cal = Calendar.getInstance()
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val targetMin = h * 60 + m
        val diff = if (targetMin >= nowMin) targetMin - nowMin else (targetMin + 24 * 60) - nowMin
        return diff.coerceAtLeast(1)
    }

    private fun sendToHomeScreen() {
        val movedByGuard = ForjaGuardService.performGuardAction("home")
        if (!movedByGuard) {
            try {
                startActivity(
                    Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) { }
        }
        finishAndRemoveTask()
    }
}

/** Copacul de la post: trunchi, trei coroane care se leagănă ușor în vânt, umbră la sol. */
@Composable
private fun GuardTree(sway: Float) {
    Canvas(Modifier.size(132.dp)) {
        val w = size.width
        val h = size.height
        drawOval(Color(0x33000000), topLeft = Offset(w * 0.22f, h * 0.87f), size = Size(w * 0.56f, h * 0.08f))
        drawRect(Color(0xFF5B4632), topLeft = Offset(w * 0.46f, h * 0.62f), size = Size(w * 0.08f, h * 0.28f))
        for (i in 0..2) {
            val top = h * (0.08f + i * 0.17f)
            val half = w * (0.17f + i * 0.09f)
            val base = top + h * 0.27f
            val dx = sway * (3 - i) * 2.2f
            val p = Path().apply {
                moveTo(w / 2f + dx, top)
                lineTo(w / 2f - half, base)
                lineTo(w / 2f + half, base)
                close()
            }
            drawPath(p, if (i % 2 == 0) Color(0xFF4A5D3A) else Color(0xFF6F855A))
        }
    }
}
