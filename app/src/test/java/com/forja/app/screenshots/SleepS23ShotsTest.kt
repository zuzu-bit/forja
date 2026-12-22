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
import com.forja.app.core.designsystem.SleepBg
import com.forja.app.feature.sleep.SleepCircadianAlarmCard
import com.forja.app.feature.sleep.SleepVigilSettingsCard
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h1200dp-xxhdpi", application = Application::class)
class SleepS23ShotsTest {

    @Test
    fun sleepCardsS23() = shot("sleep_cards_s23", fullScreen = false) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(SleepBg)
                .padding(vertical = 16.dp)
        ) {
            SleepVigilSettingsCard(
                sleepDndOn = true,
                hasDndAccess = true,
                onToggleDnd = {},
                sleepCloudAiOn = true,
                onSelectCloudAi = {},
                sleepAutoDetectOn = true,
                onToggleAutoDetect = {}
            )
            Spacer(Modifier.height(16.dp))
            SleepCircadianAlarmCard(
                alarmEnabled = true,
                alarmHour = 7,
                alarmMinute = 10,
                alarmWindow = 30,
                alarmGentleOn = true,
                showExactAlarmButton = false,
                onOpenTimePicker = {},
                onToggleEnabled = {},
                onSelectTime = { _, _ -> },
                onSelectWindow = {},
                onToggleGentle = {},
                onRequestExactAlarm = {},
                modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth()
            )
        }
    }
}
