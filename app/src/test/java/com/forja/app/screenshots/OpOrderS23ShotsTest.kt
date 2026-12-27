package com.forja.app.screenshots

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.forja.app.core.designsystem.Surface0
import com.forja.app.core.soldier.DailyOpOrder
import com.forja.app.core.soldier.OpObjective
import com.forja.app.core.soldier.OpPosture
import com.forja.app.feature.dashboard.OpOrderCardContent
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h1600dp-xxhdpi", application = Application::class)
class OpOrderS23ShotsTest {

    @Test
    fun opOrderAllPosturesS23() = shot("op_order_cards_s23", fullScreen = false) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Surface0)
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            OpOrderCardContent(
                order = DailyOpOrder(
                    opDate = "2026-12-28",
                    posture = OpPosture.ASSAULT_FOCUS,
                    objectives = listOf(
                        OpObjective("o1", "Termină proiectul la mate", done = true),
                        OpObjective("o2", "Rezolvă 2 subiecte de examen", done = false)
                    )
                ),
                soldierRankIndex = 4,
                onToggleObjective = { _, _ -> },
                onPrimaryAction = {},
                onSwitchPosture = {}
            )
            Spacer(Modifier.height(12.dp))
            OpOrderCardContent(
                order = DailyOpOrder(
                    opDate = "2026-12-28",
                    posture = OpPosture.GARRISON_STEADY,
                    vulnerableHour = 14
                ),
                soldierRankIndex = 4,
                onToggleObjective = { _, _ -> },
                onPrimaryAction = {},
                onSwitchPosture = {}
            )
            Spacer(Modifier.height(12.dp))
            OpOrderCardContent(
                order = DailyOpOrder(
                    opDate = "2026-12-28",
                    posture = OpPosture.BIVOUAC_RECOVERY,
                    burnoutProtected = true
                ),
                soldierRankIndex = 4,
                onToggleObjective = { _, _ -> },
                onPrimaryAction = {},
                onSwitchPosture = {}
            )
            Spacer(Modifier.height(12.dp))
            OpOrderCardContent(
                order = DailyOpOrder(
                    opDate = "2026-12-28",
                    posture = OpPosture.LEAVE_DIPLOMATIC,
                    eventText = "19:00 · Întâlnire în oraș",
                    actionDone = true
                ),
                soldierRankIndex = 4,
                onToggleObjective = { _, _ -> },
                onPrimaryAction = {},
                onSwitchPosture = {}
            )
        }
    }
}
