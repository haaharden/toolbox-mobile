package com.self.phonetodo.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.self.phonetodo.model.AppSettings
import com.self.phonetodo.model.TodoData

/** Immutable UI state contract for [SettingsScreen]. */
data class SettingsUiState(
    val settings: AppSettings,
    val todoData: TodoData,
    val isMonitorRunning: Boolean,
    val reflectionReminderTime: String?,
)

/** Explicit action contract for [SettingsScreen] — keeps `ui` completely decoupled from `reminder`. */
data class SettingsActions(
    val onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    val onToggleKeepAlive: (Boolean) -> Unit,
    val onSetReflectionTime: (String?) -> Unit,
    val onManageHabits: () -> Unit,
    val onPreviewUnlockBanner: () -> Unit,
    val onSendTestNotification: (strong: Boolean) -> Unit,
    val onScheduleDelayedStrongTest: () -> Unit,
    val onBack: () -> Unit,
)

@Composable
internal fun sleekSwitchColors(): SwitchColors {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return SwitchDefaults.colors(
        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
        checkedTrackColor = MaterialTheme.colorScheme.primary,
        checkedBorderColor = Color.Transparent,
        uncheckedThumbColor = if (isDark) Color(0xFFD6D3CC) else Color.White,
        uncheckedTrackColor = if (isDark) Color(0xFF34332F) else Color(0xFFE2DFD7),
        uncheckedBorderColor = Color.Transparent,
    )
}

@Composable
internal fun SettingsGroup(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 0.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                content()
            }
        }
    }
}
