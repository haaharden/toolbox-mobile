package com.self.phonetodo.ui.focus

import com.self.phonetodo.coordinators.FocusPort

import android.app.NotificationManager
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.self.phonetodo.domain.focus.*
import com.self.phonetodo.model.FocusTracker
import com.self.phonetodo.ui.components.FocusGlyph
import com.self.phonetodo.ui.components.InfoHintButton
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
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

internal fun peaceCountdown(ms: Long): String {
    val seconds = ((ms.coerceAtLeast(0) + 999) / 1000)
    return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun FocusCard(
    repo: FocusPort,
    legacy: FocusTracker?,
    private: Boolean = false,
    open: (() -> Unit)? = null,
    startFiveMinute: (() -> Unit)? = null,
) {
    val b by repo.state.collectAsState()
    DisposableEffect(repo, private) {
        val unregister = repo.registerFocusSurface(canAct = !private)
        onDispose { unregister() }
    }
    var dialog by remember { mutableStateOf(false) }
    var redeemDialog by remember { mutableStateOf(false) }
    val rewardData by repo.rewardData.collectAsState()
    val view = LocalView.current
    val latest = b.data.latest()
    var now by remember(latest) { mutableLongStateOf(System.currentTimeMillis()) }
    val r = b.current(now)
    val today = now.local(ZoneId.systemDefault()).toLocalDate().toString()
    LaunchedEffect(latest, dialog, b.data.settings.peaceUntil) {
        do {
            now = System.currentTimeMillis()
            if (latest != null && latest.endedAt == null && latest.endsAt <= now &&
                (!latest.countingUp || latest.id !in b.released)
            ) repo.tick()
            delay(if (r == null && !b.data.settings.peaceActive(now)) 5_000 else 1_000)
        } while (dialog || latest?.active(now) == true || b.data.settings.peaceActive(now))
    }
    val quota = b.data.settings.entertainmentQuota(now)
    val total = b.today(now) + if (legacy?.dayKey == today) legacy.todaySeconds * 1000 else 0
    val month = remember(latest, today, now / MINUTE) {
        b.data.intervals(now, ZoneId.systemDefault()).filterKeys { it.toString().startsWith(today.take(7)) }
            .values.sumOf { it.millis() } + if (legacy?.monthKey == today.take(7)) legacy.monthSeconds * 1000 else 0
    }
    val title = when {
        r == null -> "专注"
        r.resting -> "休息中"
        else -> "专注中"
    }
    val canOpen = open != null && !private
    val studio = MaterialTheme.studioColors
    val colors = MaterialTheme.colorScheme
    val isFocusing = r != null && !r.resting
    val isResting = r?.resting == true
    val accent = when {
        isResting -> studio.success
        isFocusing -> studio.terracotta
        else -> colors.onSurfaceVariant
    }
    val cardBorder = when {
        isResting -> studio.success.copy(alpha = if (studio.isDark) 0.42f else 0.30f)
        isFocusing -> studio.terracotta.copy(alpha = if (studio.isDark) 0.42f else 0.30f)
        else -> colors.outlineVariant
    }
    val badgeBg = when {
        isResting -> studio.success.copy(alpha = if (studio.isDark) 0.18f else 0.11f)
        isFocusing -> studio.terracotta.copy(alpha = if (studio.isDark) 0.18f else 0.11f)
        else -> studio.surfaceSubtle
    }
    val actionBg = when {
        isResting -> studio.success
        isFocusing -> if (studio.isDark) studio.terracotta else lerp(studio.terracotta, colors.onSurface, 0.15f)
        else -> studio.terracotta.copy(alpha = if (studio.isDark) 0.16f else 0.11f)
    }
    val actionFg = when {
        r != null -> if (studio.isDark) Color(0xFF171715) else Color.White
        else -> lerp(studio.terracotta, colors.onSurface, if (studio.isDark) 0.28f else 0.24f)
    }
    val actionBorder = if (r == null) {
        BorderStroke(0.5.dp, studio.terracotta.copy(alpha = if (studio.isDark) 0.34f else 0.28f))
    } else null
    val statusText = when {
        isResting -> if (total > 0) "今日 ${duration(total)}" else "未限应用"
        r != null -> b.status(now)
        total > 0 -> "今日 ${duration(total)}"
        else -> "未开始"
    }
    val statusIsWarning = r != null && statusText in setOf("缺权限", "未开启或已暂停")
    val progress = if (r != null && !r.countingUp && r.endsAt > r.startedAt) {
        ((now - r.startedAt).toFloat() / (r.endsAt - r.startedAt).toFloat()).coerceIn(0f, 1f)
    } else null

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(0.5.dp, cardBorder),
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = canOpen, role = Role.Button, onClickLabel = "查看专注统计") { open?.invoke() },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(badgeBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isResting) Icons.Rounded.Coffee else Icons.Rounded.Timer,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (r != null) accent else colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!private) {
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = when {
                                    statusIsWarning -> studio.warning
                                    r != null -> colors.onSurfaceVariant
                                    total > 0 -> colors.onSurfaceVariant
                                    else -> colors.onSurfaceVariant.copy(alpha = 0.85f)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (canOpen) {
                        Icon(
                            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = "专注统计与规则",
                            tint = colors.onSurfaceVariant.copy(alpha = 0.72f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                if (canOpen) {
                    Box(
                        modifier = Modifier
                            .width(0.5.dp)
                            .height(22.dp)
                            .background(colors.outlineVariant),
                    )
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = actionBg,
                    contentColor = actionFg,
                    border = actionBorder,
                    modifier = Modifier
                        .heightIn(min = 34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button) { TodoHaptics.confirm(view); dialog = true },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        FocusGlyph(r != null, actionFg, size = 13.dp)
                        Text(
                            text = if (r == null) "开始" else countdown(if (r.minutes == null) now - r.startedAt else r.endsAt - now + 999),
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            color = actionFg,
                            maxLines = 1,
                        )
                    }
                }
            }

            if (progress != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .background(accent.copy(alpha = if (studio.isDark) 0.16f else 0.12f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress)
                            .height(2.5.dp)
                            .background(accent),
                    )
                }
            }

            if (!private && r == null) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("今日", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    Text(
                        if (total > 0) duration(total) else "0分钟",
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                    )
                    Box(
                        modifier = Modifier
                            .width(0.5.dp)
                            .height(16.dp)
                            .background(colors.outlineVariant),
                    )
                    Text("本月", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    Text(
                        if (month > 0) duration(month) else "0分钟",
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                    Spacer(Modifier.weight(1f))
                    val entertainmentLabel = when {
                        quota.active -> "娱乐中 ${peaceCountdown(quota.remainingMs)}"
                        quota.remainingMs > 0L -> "娱乐 ${peaceCountdown(quota.remainingMs)}"
                        else -> "额度用完"
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (quota.active) {
                            studio.success.copy(alpha = if (studio.isDark) 0.22f else 0.14f)
                        } else {
                            studio.surfaceSubtle
                        },
                        border = BorderStroke(
                            0.5.dp,
                            if (quota.active) studio.success.copy(alpha = 0.5f) else colors.outlineVariant,
                        ),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = entertainmentLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.Medium,
                                color = if (quota.active) studio.success else colors.onSurfaceVariant,
                                modifier = Modifier
                                    .clickable(role = Role.Button) {
                                        TodoHaptics.confirm(view)
                                        when {
                                            quota.active -> repo.exitEntertainmentMode()
                                            quota.remainingMs > 0L -> repo.enterEntertainmentMode()
                                            else -> redeemDialog = true
                                        }
                                    }
                                    .padding(start = 9.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            )
                            Box(
                                modifier = Modifier
                                    .width(0.5.dp)
                                    .height(12.dp)
                                    .background(if (quota.active) studio.success.copy(alpha = 0.35f) else colors.outlineVariant),
                            )
                            Text(
                                text = "兑换",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (quota.active) studio.success else studio.warning,
                                modifier = Modifier
                                    .clickable(role = Role.Button) {
                                        TodoHaptics.tap(view)
                                        redeemDialog = true
                                    }
                                    .padding(start = 6.dp, end = 9.dp, top = 4.dp, bottom = 4.dp),
                            )
                        }
                    }
                    if (startFiveMinute != null) {
                        TextButton(onClick = { TodoHaptics.confirm(view); startFiveMinute.invoke() }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                            Text("启动 5 分", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            val done = b.finish
            AnimatedVisibility(!private && r == null && done != null && latest?.id == done.id) {
                if (done != null && latest != null) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "本次 ${duration((latest.endedAt ?: latest.endsAt) - latest.startedAt)}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.Medium,
                                    color = colors.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                if (done.points > 0) {
                                    StatusPill("+${done.points} 分", accent = studio.success)
                                }
                            }
                            Actions {
                                FocusActionChip("休息 5 分", tonal = true) { repo.start(5, false, true) }
                                FocusActionChip("再来一轮", tonal = true) { repo.start(b.prefs.minutes, b.prefs.restrict) }
                                FocusActionChip("收起", tonal = false) { repo.dismiss() }
                            }
                        }
                    }
                }
            }
        }
    }

    if (redeemDialog) {
        val balance = rewardData.availableBalance()
        var minutesText by remember { mutableStateOf(maxOf(ENTERTAINMENT_MIN_MINUTES, quota.unitMinutes).toString()) }
        var errorMsg by remember { mutableStateOf<String?>(null) }
        val minutes = minutesText.toIntOrNull()?.takeIf { it in ENTERTAINMENT_MIN_MINUTES..ENTERTAINMENT_MAX_MINUTES }
        val cost = minutes?.let { entertainmentRedeemCost(it, quota.unitMinutes, quota.pricePoints) } ?: 0
        WarmStudioAlertDialog(
            onDismissRequest = { redeemDialog = false },
            title = { Text("兑换娱乐时间", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile("今日免费", peaceCountdown(quota.dailyRemainingMs), Modifier.weight(1f))
                        MetricTile("永久余额", peaceCountdown(quota.bankMs), Modifier.weight(1f), studio.success)
                    }
                    Note("当前价格：${quota.unitMinutes} 分钟 = ${quota.pricePoints} 积分 · 可用 $balance 积分")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PEACE_REDEMPTION_MINUTES.forEach { preset ->
                            val presetCost = entertainmentRedeemCost(preset, quota.unitMinutes, quota.pricePoints)
                            val selected = minutes == preset
                            FilterChip(
                                selected = selected,
                                onClick = { minutesText = preset.toString(); errorMsg = null },
                                label = { Text("+${preset}分 · $presetCost") },
                                colors = warmStudioFilterChipColors(),
                                border = warmStudioFilterChipBorder(selected),
                            )
                        }
                    }
                    NumberField("自定义 (≥10 分钟)", minutesText, suffix = "分") {
                        minutesText = it
                        errorMsg = null
                    }
                    Text(
                        text = if (minutes != null) "需消耗 $cost 积分（${if (quota.active) "直接延长当前娱乐时间" else "永久有效，随时启用"}）" else "最低兑换 10 分钟",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (minutes != null && balance >= cost) studio.warning else studio.danger,
                    )
                    errorMsg?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = colors.error) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = minutes != null && balance >= cost,
                    onClick = {
                        val m = minutes ?: return@TextButton
                        repo.redeemPeacePlay(m, enterImmediately = false).onSuccess {
                            redeemDialog = false
                            android.widget.Toast.makeText(
                                repo.app,
                                if (quota.active) "已兑换 $m 分钟并延长当前娱乐时间" else "已兑换 $m 分钟，永久有效",
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        }.onFailure { err -> errorMsg = err.message ?: "兑换失败" }
                    },
                ) { Text("确认兑换") }
            },
            dismissButton = { TextButton({ redeemDialog = false }) { Text("取消") } },
        )
    }

    if (!dialog) return
    var restrict by remember { mutableStateOf(b.prefs.restrict) }
    var custom by remember { mutableStateOf(b.prefs.minutes?.toString().orEmpty()) }
    fun start(length: Int?) {
        dialog = false
        repo.start(length, restrict)
    }

    WarmStudioAlertDialog(
        onDismissRequest = { dialog = false },
        title = { Text(if (r == null) "开始专注" else title, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (r == null) {
                    if (!private && (total > 0 || month > 0)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricTile("今日", duration(total), Modifier.weight(1f))
                            MetricTile("本月", duration(month), Modifier.weight(1f))
                        }
                    }
                    Toggle(
                        "同时限制娱乐应用",
                        restrict,
                        tooltip = "正计时满 12 小时自动解除本轮手机限制。",
                    ) { restrict = it }
                    val needsSetup = restrict && (
                        !b.prefs.guardActive(b.data.settings, now) ||
                            !repo.permissions.value.ready ||
                            (!b.prefs.guardAllApps && b.prefs.rules.none { it.value.entertainment && it.value.focus })
                        )
                    if (needsSetup) {
                        StatusPill("未授权或未设规则，仍可先计时", accent = studio.warning)
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val chipColors = warmStudioFilterChipColors()
                        listOf(10, 25, 45, 60).forEach { min ->
                            val lastPicked = b.prefs.minutes == min
                            FilterChip(
                                selected = lastPicked,
                                onClick = { start(min) },
                                label = { Text("$min 分", maxLines = 1) },
                                colors = chipColors,
                                border = warmStudioFilterChipBorder(lastPicked),
                            )
                        }
                        FilterChip(
                            selected = b.prefs.minutes == null,
                            onClick = { start(null) },
                            label = { Text("不限时", maxLines = 1) },
                            colors = chipColors,
                            border = warmStudioFilterChipBorder(b.prefs.minutes == null),
                        )
                    }
                    val min = custom.toIntOrNull()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        NumberField("自定义 (1–720)", custom, Modifier.weight(1f), suffix = "分") { custom = it }
                        Button(
                            onClick = { start(min) },
                            enabled = min in 1..720,
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("开始") }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = studio.surfaceSubtle,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 14.dp, horizontal = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = countdown(now - r.startedAt),
                                style = MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold,
                                color = if (r.resting) studio.success else studio.terracotta,
                            )
                            val meta = when {
                                !r.countingUp -> "剩余 ${countdown(r.endsAt - now + 999)}"
                                r.restrict && !r.protectionElapsed(now) && r.id !in b.released ->
                                    "限制剩余 ${countdown(r.endsAt - now + 999)}"
                                else -> "正计时进行中"
                            }
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusPill(b.status(now), accent = if (r.resting) studio.success else studio.terracotta)
                        StatusPill(repo.syncLabel(now))
                    }
                    if (!r.resting && r.minutes != null) {
                        Actions {
                            listOf(5, 15, 30).forEach {
                                OutlinedButton(
                                    onClick = { repo.extend(r.id, r.opId, it) },
                                    enabled = r.endsAt + it * MINUTE <= r.startedAt + LIMIT,
                                    shape = RoundedCornerShape(999.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                ) { Text("+$it 分") }
                            }
                        }
                    }
                    Button(
                        onClick = { dialog = false; repo.end(r.id) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (r.countingUp) "结束专注" else "提前结束") }
                }
                if (!repo.app.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
                    TextButton(
                        onClick = {
                            runCatching {
                                repo.app.startActivity(
                                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, repo.app.packageName)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                    ) { Text("通知未授权 · 去开启") }
                }
            }
        },
        confirmButton = { TextButton({ dialog = false }) { Text("收起") } },
        dismissButton = { if (canOpen) TextButton({ dialog = false; open() }) { Text("统计与规则") } },
    )
}

@Composable private fun FocusActionChip(
    label: String,
    tonal: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = if (tonal) studio.surfaceSubtle else Color.Transparent,
        contentColor = if (tonal) colors.onSurface else colors.onSurfaceVariant,
        border = if (tonal) BorderStroke(0.5.dp, colors.outlineVariant) else null,
        modifier = Modifier
            .heightIn(min = 32.dp)
            .clip(RoundedCornerShape(9.dp))
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (tonal) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
            )
        }
    }
}
