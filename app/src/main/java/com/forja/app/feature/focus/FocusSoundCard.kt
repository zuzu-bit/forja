package com.forja.app.feature.focus

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forja.app.core.designsystem.*
import com.forja.app.core.designsystem.components.ForjaCard
import com.forja.app.core.designsystem.components.pressable
import com.forja.app.core.focus.FocusSoundEngine
import com.forja.app.core.focus.FocusSoundLevel
import com.forja.app.core.focus.FocusSoundPreset

@Composable
fun FocusSoundCard(
    cardFill: Color,
    cardStroke: Color,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val state by FocusSoundEngine.state.collectAsState()
    val presets = FocusSoundPreset.entries

    ForjaCard(modifier = modifier.fillMaxWidth(), fill = cardFill, stroke = cardStroke) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (state.playing) Accent.copy(alpha = 0.45f) else Surface2)
                    .border(1.dp, if (state.playing) Accent2 else StrokeCardStrong, CircleShape)
                    .pressable({ FocusSoundEngine.toggle(context) })
                    .semantics {
                        role = Role.Button
                        contentDescription = if (state.playing) "Oprește sunetul Focus" else "Pornește sunetul Focus"
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.size(16.dp)) {
                    val barW = size.width / 5f
                    val heights = if (state.playing) floatArrayOf(0.55f, 0.95f, 0.70f) else floatArrayOf(0.35f, 0.55f, 0.35f)
                    val tint = if (state.playing) OnAccent else TextSecondary
                    for (i in 0..2) {
                        val h = size.height * heights[i]
                        drawRoundRect(
                            color = tint,
                            topLeft = Offset(i * barW * 2f, (size.height - h) / 2f),
                            size = Size(barW, h),
                            cornerRadius = CornerRadius(barW / 2f)
                        )
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Sunete Focus · offline", style = BodyStrong.copy(fontSize = 15.sp))
                Text(
                    if (state.playing) "ACTIV · ${state.preset.title.uppercase()} · FĂRĂ INTERNET"
                    else "FĂRĂ RECLAME · MERGE PESTE NU DERANJA",
                    style = monoLabel(8, 0.10f).copy(color = if (state.playing) Positive else TextSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (state.playing) AccentGradient else androidx.compose.ui.graphics.Brush.linearGradient(listOf(Surface2, Surface2)))
                    .border(1.dp, if (state.playing) Accent2 else StrokeCardStrong, RoundedCornerShape(8.dp))
                    .pressable({ FocusSoundEngine.toggle(context) })
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (state.playing) "Oprește" else "Pornește",
                    style = BodyStrong.copy(fontSize = 13.sp, color = if (state.playing) OnAccent else TextPrimary)
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // Grilă 2×2 compactă: încape curat pe 360dp (S23) fără trunchiere.
        presets.chunked(2).forEachIndexed { rowIdx, pair ->
            if (rowIdx > 0) Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { preset ->
                    val selected = state.preset == preset
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (selected && state.playing) Accent.copy(alpha = 0.35f)
                                else if (selected) Surface2
                                else Color(0x66121214)
                            )
                            .border(
                                1.dp,
                                if (selected) Accent2 else StrokeCardStrong,
                                RoundedCornerShape(8.dp)
                            )
                            .pressable({ FocusSoundEngine.setPreset(context, preset) })
                            .padding(horizontal = 10.dp, vertical = 9.dp)
                    ) {
                        Text(
                            preset.title,
                            style = BodyStrong.copy(
                                fontSize = 13.sp,
                                color = if (selected) OnAccent else TextPrimary
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            preset.subtitle,
                            style = BodyTiny.copy(color = TextSecondary, fontSize = 11.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("INTENSITATE", style = monoLabel(8, 0.12f).copy(color = TextDim))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FocusSoundLevel.entries.forEach { lv ->
                    val active = state.level == lv
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (active) Accent.copy(alpha = 0.42f) else Surface2)
                            .border(1.dp, if (active) Accent2 else StrokeCardStrong, RoundedCornerShape(6.dp))
                            .pressable({ FocusSoundEngine.setLevel(lv) })
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            lv.label,
                            style = BodyStrong.copy(fontSize = 12.sp, color = if (active) OnAccent else TextSecondary)
                        )
                    }
                }
            }
        }
    }
}
