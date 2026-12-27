package com.self.phonetodo.ui.journal

import com.self.phonetodo.ui.components.ReminderGlyph
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SwitchDefaults
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.self.phonetodo.domain.AlarmDelivery
import com.self.phonetodo.domain.DEFAULT_REFLECTION_TIME
import com.self.phonetodo.permission.ReminderAccess
import com.self.phonetodo.permission.XiaomiPermissionHelper
import com.self.phonetodo.ui.components.CompactTimePill

@Composable
internal fun ReflectionReminderRow(
    time: String?,
    setTime: (String?) -> Unit,
    schedule: AlarmDelivery? = null,
    retrySchedule: () -> Unit = {},
    testReminder: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    // Only a local switch gesture may ring. A synced change just updates the symbol.
    var ring by remember { mutableStateOf(false) }
    LaunchedEffect(time != null) { if (time == null) ring = false }
    var lastTime by rememberSaveable { mutableStateOf(time ?: DEFAULT_REFLECTION_TIME) }
    LaunchedEffect(time) { if (time != null) lastTime = time }
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "每日回顾提醒",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            if (time != null) {
                CompactTimePill(
                    value = time, onChange = setTime, dialogTitle = "每日回顾提醒",
                    defaultMinute = 0, showClear = false,
                )
            } else {
                Text("已关闭", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
            Switch(
                checked = time != null,
                thumbContent = {
                    ReminderGlyph(time != null,
                        if (time != null) colors.primary else colors.surface,
                        Modifier.size(SwitchDefaults.IconSize), ring = ring)
                },
                onCheckedChange = {
                    ring = it
                    setTime(if (it) lastTime else null)
                },
                modifier = Modifier.semantics { contentDescription = "每日回顾提醒" },
            )
        }
        if (time == null || testReminder == null) return@Column

        var access by remember { mutableStateOf(XiaomiPermissionHelper.reminderAccess(context)) }
        LifecycleResumeEffect(context) {
            access = XiaomiPermissionHelper.reminderAccess(context)
            onPauseOrDispose {}
        }
        val failed = schedule == AlarmDelivery.FAILED
        val status = when {
            !access.allowed -> access.message
            failed -> "系统未能安排提醒"
            access == ReminderAccess.QUIET -> access.message
            schedule == AlarmDelivery.APPROXIMATE -> "非精确定时，可能延迟"
            else -> "每天提醒一次"
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                status, modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = if (!access.allowed || failed) colors.error else colors.onSurfaceVariant,
            )
            val settingsId = access.settingsId
            if (settingsId != null) {
                ReminderAction("去设置") { XiaomiPermissionHelper.openPermissionPage(context, settingsId) }
            }
            if (failed && access.allowed) ReminderAction("重试", retrySchedule)
            if (access.allowed) ReminderAction("测试提醒") {
                access = XiaomiPermissionHelper.reminderAccess(context)
                if (access.allowed) testReminder()
            }
        }
    }
}

@Composable
private fun ReminderAction(label: String, action: () -> Unit) {
    Text(
        label, color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.clickable(onClick = action).padding(horizontal = 8.dp, vertical = 7.dp),
    )
}
