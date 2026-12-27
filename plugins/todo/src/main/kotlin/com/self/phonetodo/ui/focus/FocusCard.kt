package com.self.phonetodo.ui.focus

import com.self.phonetodo.coordinators.FocusPort

import android.app.NotificationManager
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.self.phonetodo.domain.focus.*
import com.self.phonetodo.model.FocusTracker
import com.self.phonetodo.ui.components.FocusGlyph
import com.self.phonetodo.ui.components.InfoHintButton
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.theme.warmStudioFilterChipBorder
import com.self.phonetodo.ui.theme.warmStudioFilterChipColors
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.delay

@Composable internal fun Note(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

@Composable internal fun Panel(
    title: String = "",
    tooltip: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (title.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (!tooltip.isNullOrBlank()) {
                        InfoHintButton(tooltip)
                    }
                }
            }
            content()
        }
    }
}

@Composable internal fun StatusPill(
    text: String,
    accent: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    filled: Boolean = true,
) {
    val studio = MaterialTheme.studioColors
    val bg = if (filled) accent.copy(alpha = if (studio.isDark) 0.18f else 0.11f) else studio.surfaceSubtle
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg,
        contentColor = accent,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

@Composable internal fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    accent: Color = MaterialTheme.colorScheme.onSurface,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.studioColors.surfaceSubtle,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable internal fun Toggle(
    label: String,
    checked: Boolean,
    subtitle: String? = null,
    tooltip: String? = null,
    change: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .toggleable(checked, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (!tooltip.isNullOrBlank()) {
                    InfoHintButton(tooltip)
                }
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable internal fun NumberField(
    label: String,
    value: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    suffix: String? = null,
    tooltip: String? = null,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) onChange(it) },
        modifier = modifier,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        suffix = suffix?.let { { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
        trailingIcon = tooltip?.takeIf { it.isNotBlank() }?.let { { InfoHintButton(it) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        colors = warmStudioTextFieldColors(),
        shape = RoundedCornerShape(14.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun Actions(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

internal fun countdown(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}

internal fun FocusBook.status(now: Long): String {
    val r = current(now) ?: return "日常"
    if (r.resting) return "休息中"
    if (!r.restrict) return "未限应用"
    if (r.protectionElapsed(now) || r.id in released) return "本轮手机限制已解除"
    val ack = data.ack?.takeIf {
        it.sessionId == r.id && it.opId == r.opId &&
            it.at in r.updatedAt..now && now - it.at <= 90_000
    }
    return when (ack?.status) {
        "applied" -> if (executing == r.id) "手机限制已生效" else "未确认"
        "permission" -> "缺权限"
        "disabled" -> "未开启或已暂停"
        else -> "未确认"
    }
}

private fun elapsedLabel(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1_000L
    return if (seconds < 3600) String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
    else String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun FocusCard(
    repo: FocusPort,
    legacy: FocusTracker?,
    private: Boolean = false,
    open: (() -> Unit)? = null,
    taskTitle: String? = null,
) {
    val b by repo.state.collectAsState()
    val permissions by repo.permissions.collectAsState()
    val view = LocalView.current
    val studio = MaterialTheme.studioColors
    val colors = MaterialTheme.colorScheme
    val latest = b.data.latest()
    var now by remember(latest) { mutableLongStateOf(System.currentTimeMillis()) }
    val r = b.current(now)
    val today = now.local(ZoneId.systemDefault()).toLocalDate().toString()
    val total = b.today(now) + if (legacy?.dayKey == today) legacy.todaySeconds * 1000 else 0
    val done = b.finish?.takeIf { !private && r == null && latest?.id == it.id && now - it.at < 300_000 }
    val title = if (r?.resting == true) "休息中" else "专注中"
    val accent = if (r?.resting == true) studio.success else studio.terracotta
    val timer = r?.let { elapsedLabel(if (it.countingUp) now - it.startedAt else it.endsAt - now + 999) }
    val summary = if (done != null && latest != null) {
        "本次 " + duration((latest.endedAt ?: latest.endsAt) - latest.startedAt)
    } else null
    DisposableEffect(repo, private) {
        val unregister = repo.registerFocusSurface(canAct = !private)
        onDispose { unregister() }
    }
    LaunchedEffect(latest, b.released, b.finish) {
        do {
            now = System.currentTimeMillis()
            if (latest != null && latest.endedAt == null && latest.endsAt <= now &&
                (!latest.countingUp || latest.id !in b.released)
            ) repo.tick()
            delay(if (latest?.active(now) == true) 1_000L else 30_000L)
        } while (true)
    }

    // Keep the task list usable during a round. The task title never reaches another device.
    if (open != null) {
        if (r == null && summary == null) return
        Panel {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f).clickable(enabled = !private, role = Role.Button) { open() },
                ) {
                    Text(
                        text = if (timer != null) "$title · $timer" else summary.orEmpty(),
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        color = accent,
                    )
                    if (r != null && !private && !taskTitle.isNullOrBlank()) {
                        Text(taskTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (r != null) {
                    OutlinedButton(onClick = { repo.end(r.id) }) { Text("结束") }
                } else {
                    TextButton(onClick = { repo.start(5, false, true) }) { Text("休息 5 分钟") }
                    TextButton(onClick = { repo.dismiss() }) { Text("收起") }
                }
            }
        }
        return
    }

    var restrict by remember(b.prefs.restrict) { mutableStateOf(b.prefs.restrict) }
    var choice by remember(b.prefs.minutes) {
        mutableStateOf(when (b.prefs.minutes) { 5 -> 5; 25 -> 25; null -> 0; else -> -1 })
    }
    var custom by remember(b.prefs.minutes) {
        mutableStateOf(b.prefs.minutes?.takeUnless { it == 5 || it == 25 }?.toString().orEmpty())
    }
    val length = when (choice) { -1 -> custom.toIntOrNull(); 0 -> null; else -> choice }
    val valid = choice == 0 || length in 1..720
    Panel {
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(if (r?.resting == true) Icons.Rounded.Coffee else Icons.Rounded.Timer, null, Modifier.size(17.dp), tint = accent)
                Text(
                    when {
                        r != null -> title
                        choice == 0 -> "正向计时"
                        else -> "倒计时"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant,
                )
            }
            val time = timer ?: if (valid) elapsedLabel((length ?: 0) * MINUTE) else "––:––"
            Text(
                time,
                style = MaterialTheme.typography.displayMedium.copy(
                    fontFeatureSettings = "tnum", fontSize = if (time.length > 5) 36.sp else 52.sp,
                ),
                fontWeight = FontWeight.Medium,
                color = if (r != null) accent else colors.onSurface,
            )
            if (r == null) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                ) {
                    val chipColors = warmStudioFilterChipColors()
                    listOf(5 to "5 分钟", 25 to "25 分钟", 0 to "不限时", -1 to "自定义").forEach { (value, label) ->
                        FilterChip(
                            selected = choice == value,
                            onClick = { choice = value },
                            label = { Text(label) },
                            colors = chipColors,
                            border = warmStudioFilterChipBorder(choice == value),
                        )
                    }
                }
                if (choice == -1) {
                    NumberField("自定义 1–720 分钟", custom, suffix = "分") { custom = it }
                    if (custom.isNotEmpty() && !valid) Note("请输入 1 至 720 的整数分钟")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { TodoHaptics.confirm(view); repo.start(length, restrict) },
                        enabled = valid,
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        FocusGlyph(false, LocalContentColor.current, size = 15.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("开始专注")
                    }
                    TextButton(onClick = { repo.start(5, false, true) }) { Text("休息 5 分钟") }
                }
            } else {
                if (!r.countingUp) {
                    LinearProgressIndicator(
                        progress = { ((now - r.startedAt).toFloat() / (r.endsAt - r.startedAt).coerceAtLeast(1)).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = accent,
                    )
                }
                if (r.restrict) {
                    Note(b.status(now))
                    if (r.countingUp && !r.protectionElapsed(now) && r.id !in b.released) {
                        Note("手机保护剩余 " + countdown(r.endsAt - now + 999))
                    }
                }
                if (!r.resting && !r.countingUp) {
                    Actions {
                        listOf(5, 15, 30).forEach { extra ->
                            OutlinedButton(
                                onClick = { repo.extend(r.id, r.opId, extra) },
                                enabled = r.endsAt + extra * MINUTE <= r.startedAt + LIMIT,
                                contentPadding = PaddingValues(horizontal = 12.dp),
                            ) { Text("+$extra 分") }
                        }
                    }
                }
                Button(
                    onClick = { repo.end(r.id) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(if (r.resting) "结束休息" else "结束专注") }
            }
            if (!private) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Note(listOfNotNull(summary, "今日 " + duration(total)).joinToString(" · "))
                    if (done != null) TextButton(onClick = { repo.dismiss() }) { Text("收起") }
                }
            }
        }
        if (r == null) {
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
            Toggle(
                label = if (b.prefs.guardAllApps) "专注时限制非必要应用" else "专注时限制所选应用",
                checked = restrict,
                tooltip = "只在专注期间生效。正计时满 12 小时自动解除。通话和支付页始终放行。",
            ) { restrict = it }
            if (restrict) {
                val hint = when {
                    now < b.prefs.pausedUntil -> "应用保护已暂停，还剩 " + duration(b.prefs.pausedUntil - now) + "。"
                    !permissions.ready -> "可先计时。要限制应用，请在专注设置里授权。"
                    !b.prefs.guardAllApps && b.prefs.rules.none { it.value.entertainment && it.value.focus } ->
                        "可先计时。要限制应用，请在专注设置里选择应用。"
                    else -> null
                }
                if (hint != null) Note(hint)
            }
        }
        if (!repo.app.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            TextButton(onClick = {
                runCatching {
                    repo.app.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, repo.app.packageName)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }) { Text("通知未授权 · 去开启") }
        }
    }
}
