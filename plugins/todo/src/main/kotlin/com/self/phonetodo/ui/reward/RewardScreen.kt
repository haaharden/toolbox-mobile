package com.self.phonetodo.ui.reward

import com.self.phonetodo.ui.components.AddGlyph
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Fastfood
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.ReportProblem
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.RewardItem
import com.self.phonetodo.model.RewardRule
import com.self.phonetodo.ui.components.EditorSheetContainer
import com.self.phonetodo.ui.components.EditorSheetController
import com.self.phonetodo.ui.components.LocalEditorDraftFlushRegistry
import com.self.phonetodo.ui.components.PointsField
import com.self.phonetodo.ui.components.TodoPageLayout
import com.self.phonetodo.ui.components.applePress
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.components.parsePointsInput
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.theme.warmStudioFilterChipBorder
import com.self.phonetodo.ui.theme.warmStudioFilterChipColors
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RewardScreen(
    rewardData: RewardData,
    todayKey: String,
    bottomPadding: Dp = 108.dp,
    onRevoke: (String) -> Unit,
    onAddCustomEntry: (title: String, points: Int, detail: String) -> Unit,
    onTriggerManualRule: (RewardRule) -> Unit,
    onRedeemReward: (RewardItem, redemptionId: String) -> Unit = { _, _ -> },
    onRedeemCustomReward: (title: String, cost: Int, globalUnlock: Boolean, durationMinutes: Int, idempotencyKey: String) -> Unit = { _, _, _, _, _ -> },
    onOpenRewardEditor: (RewardItem?) -> Unit = {},
    onOpenRules: () -> Unit,
    onOpenAddManualRule: () -> Unit,
    onOpenLedger: () -> Unit,
    dailyRemainingMs: Long = 30 * 60_000L,
    bankMs: Long = 0L,
    remainingMs: Long = dailyRemainingMs + bankMs,
    entertainmentActive: Boolean = false,
    entertainmentUnitMinutes: Int = 10,
    entertainmentPricePoints: Int = 10,
    onToggleEntertainment: () -> Unit = {},
    onRedeemEntertainment: (minutes: Int) -> Unit = {},
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val balance = remember(rewardData) { rewardData.availableBalance() }
    val todayNet = remember(rewardData, todayKey) {
        rewardData.netPointsOn(todayKey)
    }
    val manualRules = remember(rewardData.rules) { rewardData.enabledManualRules() }
    val earnRules = remember(manualRules) { manualRules.filter { it.points > 0 } }
    val penaltyRules = remember(manualRules) { manualRules.filter { it.points < 0 } }
    val recentLedger = remember(rewardData) { rewardData.activeLedger().take(15) }

    var showQuickEntryDialog by remember { mutableStateOf(false) }
    var redeemMinutesText by rememberSaveable { mutableStateOf("10") }
    val safeUnit = entertainmentUnitMinutes.coerceIn(1, 1440)
    val safePrice = entertainmentPricePoints.coerceIn(1, 10000)
    val parsedRedeemMinutes = redeemMinutesText.toIntOrNull()?.takeIf { it in 10..1440 }
    val redeemCost = parsedRedeemMinutes?.let { ((it.toLong() * safePrice + safeUnit - 1L) / safeUnit).toInt() } ?: 0
    fun fmtMs(ms: Long): String {
        val sec = ((ms.coerceAtLeast(0L) + 999L) / 1000L)
        return "%02d:%02d".format(sec / 60L, sec % 60L)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        contentPadding = TodoPageLayout.padding(bottomPadding, top = TodoPageLayout.top),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Hero Balance Card
        item(key = "hero_balance") {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colors.surface,
                contentColor = colors.onSurface,
                border = BorderStroke(0.5.dp, colors.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "可用积分",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(2.dp))
                            RollingPoints(
                                value = balance,
                                style = MaterialTheme.typography.headlineLarge,
                                color = colors.onSurface,
                            )
                        }

                        val todayColor = when {
                            todayNet > 0 -> studio.success
                            todayNet < 0 -> studio.danger
                            else -> colors.onSurfaceVariant
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (todayNet == 0) studio.surfaceSubtle else todayColor.copy(alpha = if (studio.isDark) 0.18f else 0.11f),
                            contentColor = todayColor,
                        ) {
                            RollingPoints(
                                value = todayNet, prefix = "今日 ", signed = true,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = todayColor,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        HeroActionChip(
                            icon = Icons.Rounded.Add,
                            label = "记一笔",
                            adding = showQuickEntryDialog,
                            primary = true,
                            onClick = {
                                TodoHaptics.tap(view)
                                showQuickEntryDialog = true
                            },
                            modifier = Modifier.weight(1f),
                        )
                        HeroActionChip(
                            icon = Icons.Rounded.Tune,
                            label = "规则",
                            primary = false,
                            onClick = {
                                TodoHaptics.tap(view)
                                onOpenRules()
                            },
                            modifier = Modifier.weight(1f),
                        )
                        HeroActionChip(
                            icon = Icons.AutoMirrored.Rounded.ReceiptLong,
                            label = "明细",
                            primary = false,
                            onClick = {
                                TodoHaptics.tap(view)
                                onOpenLedger()
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // 2. Manual Actions Card (Earn vs Penalty clearly differentiated)
        item(key = "manual_actions") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "快捷记分",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            TodoHaptics.tap(view)
                            onOpenAddManualRule()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text("添加动作", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.surface,
                    contentColor = colors.onSurface,
                    border = BorderStroke(0.5.dp, colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (manualRules.isEmpty()) {
                        Text(
                            text = "暂无快捷动作",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    } else {
                        val ordered = earnRules + penaltyRules
                        Column(modifier = Modifier.fillMaxWidth()) {
                            ordered.forEachIndexed { idx, rule ->
                                if (idx > 0) {
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = colors.outlineVariant,
                                        modifier = Modifier.padding(start = 54.dp, end = 14.dp),
                                    )
                                }
                                ManualRuleRow(rule, rewardData, todayKey, onTriggerManualRule)
                            }
                        }
                    }
                }
            }
        }

        // 3. Entertainment Time Redemption Card (minimum 10 min, editable rate in rules)
        item(key = "entertainment_redeem") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "娱乐时间兑换",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            TodoHaptics.tap(view)
                            onOpenRules()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            "${safeUnit}分=${safePrice}积分",
                            style = MaterialTheme.typography.labelLarge,
                            color = studio.warning,
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.surface,
                    contentColor = colors.onSurface,
                    border = BorderStroke(0.5.dp, colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = studio.surfaceSubtle,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "今日免费 ${fmtMs(dailyRemainingMs)}",
                                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.Medium,
                                        color = colors.onSurface,
                                    )
                                    Text(
                                        text = "永久余额 ${fmtMs(bankMs)}（不过期）",
                                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                        color = studio.success,
                                    )
                                }
                                Button(
                                    onClick = {
                                        TodoHaptics.confirm(view)
                                        onToggleEntertainment()
                                    },
                                    enabled = entertainmentActive || remainingMs > 0L,
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        when {
                                            entertainmentActive -> "退出 ${fmtMs(remainingMs)}"
                                            remainingMs > 0L -> "进入娱乐"
                                            else -> "额度用完"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(10, 20, 30, 60).forEach { minutes ->
                                val chipCost = ((minutes.toLong() * safePrice + safeUnit - 1L) / safeUnit).toInt()
                                val selected = parsedRedeemMinutes == minutes
                                FilterChip(
                                    selected = selected,
                                    onClick = { redeemMinutesText = minutes.toString() },
                                    label = { Text("${minutes}分 · ${chipCost}分") },
                                    colors = warmStudioFilterChipColors(),
                                    border = warmStudioFilterChipBorder(selected),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = redeemMinutesText,
                                onValueChange = { redeemMinutesText = it.filter(Char::isDigit).take(4) },
                                label = { Text("自定义时长（≥10）") },
                                suffix = { Text("分钟") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = warmStudioTextFieldColors(),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                onClick = {
                                    val minutes = parsedRedeemMinutes ?: return@Button
                                    TodoHaptics.confirm(view)
                                    onRedeemEntertainment(minutes)
                                },
                                enabled = parsedRedeemMinutes != null && balance >= redeemCost,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                            ) {
                                Text(
                                    when {
                                        parsedRedeemMinutes == null -> "最低10分"
                                        balance < redeemCost -> "差${redeemCost - balance}分"
                                        else -> "兑换 -${redeemCost}"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }

                        Text(
                            text = "优先消耗今日免费额度，兑换时间不随每天过期；价格可在右上角「规则」中修改。",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // 4. Recent Ledger Card (instant one-tap revoke, no confirm dialog)
        item(key = "recent_ledger") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "最近明细",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            TodoHaptics.tap(view)
                            onOpenLedger()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text("查看全部", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.surface,
                    contentColor = colors.onSurface,
                    border = BorderStroke(0.5.dp, colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (recentLedger.isEmpty()) {
                        Text(
                            text = "暂无积分记录",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    } else {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            recentLedger.forEachIndexed { idx, entry ->
                                if (idx > 0) {
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = colors.outlineVariant,
                                        modifier = Modifier.padding(horizontal = 14.dp),
                                    )
                                }
                                val pos = entry.pointsDelta >= 0
                                val deltaColor = if (pos) studio.success else studio.danger
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = if (entry.dayKey == todayKey) "今天" else entry.dayKey,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                    Text(
                                        text = if (pos) "+${entry.pointsDelta}" else "${entry.pointsDelta}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = deltaColor,
                                    )
                                    TextButton(
                                        onClick = {
                                            TodoHaptics.tick(view)
                                            onRevoke(entry.id)
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    ) {
                                        Text(
                                            text = "撤销",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showQuickEntryDialog) {
        ManualRewardDialog(onAddCustomEntry, onDismiss = { showQuickEntryDialog = false })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ManualRewardDialog(
    onAddCustomEntry: (String, Int, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var entryTitle by rememberSaveable { mutableStateOf("") }
    var entryPoints by rememberSaveable { mutableStateOf("10") }
    var entryDetail by rememberSaveable { mutableStateOf("") }
    val parsed = parsePointsInput(entryPoints)
    WarmStudioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("手动记一笔", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PointsField(
                    value = entryPoints,
                    onChange = { entryPoints = it },
                    label = "积分变动",
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (points in listOf(-10, -5, 5, 10)) {
                        val selected = parsed == points
                        FilterChip(
                            selected = selected,
                            onClick = { entryPoints = points.toString() },
                            label = { Text(if (points > 0) "+$points" else points.toString()) },
                            colors = warmStudioFilterChipColors(),
                            border = warmStudioFilterChipBorder(selected),
                        )
                    }
                }
                OutlinedTextField(
                    value = entryTitle,
                    onValueChange = { entryTitle = it },
                    label = { Text("事由（可选）") },
                    placeholder = { Text("例如：专注阅读 1 小时 / 熬夜扣分") },
                    singleLine = true,
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = entryDetail,
                    onValueChange = { entryDetail = it },
                    label = { Text("备注（可选）") },
                    singleLine = true,
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = parsed != null && parsed != 0,
                onClick = {
                    val pts = parsed ?: return@TextButton
                    val title = entryTitle.trim().ifEmpty { if (pts > 0) "自定义加分" else "自定义扣分" }
                    onAddCustomEntry(title, pts, entryDetail.trim())
                    onDismiss()
                },
            ) {
                Text("确认入账", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = colors.onSurfaceVariant)
            }
        },
    )
}

@Composable
internal fun ManualRuleRow(
    rule: RewardRule,
    rewardData: RewardData,
    todayKey: String,
    onTrigger: (RewardRule) -> Unit,
) {
    val studio = MaterialTheme.studioColors
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    val isPositive = rule.points > 0
    val accent = if (isPositive) studio.success else studio.danger

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .applePress(enabled = true, hapticTick = false) {
                TodoHaptics.confirm(view)
                onTrigger(rule)
            }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(accent.copy(alpha = if (studio.isDark) 0.18f else 0.11f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = rewardIconFor(rule.iconKey),
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(17.dp),
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = rule.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (isPositive) "加分动作" else "扣分提醒",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = accent.copy(alpha = if (studio.isDark) 0.22f else 0.13f),
            contentColor = accent,
            border = BorderStroke(
                width = 0.5.dp,
                color = accent.copy(alpha = 0.32f),
            ),
        ) {
            Text(
                text = if (isPositive) "+${rule.points} 分" else "${rule.points} 分",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = accent,
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun HeroActionChip(
    icon: ImageVector,
    label: String,
    primary: Boolean,
    adding: Boolean? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    Surface(
        shape = RoundedCornerShape(11.dp),
        color = if (primary) colors.primary else studio.surfaceSubtle,
        contentColor = if (primary) colors.onPrimary else colors.onSurface,
        border = if (primary) null else BorderStroke(0.5.dp, colors.outlineVariant),
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (adding != null) AddGlyph(adding, null, Modifier.size(16.dp))
            else Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (primary) colors.onPrimary else colors.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (primary) colors.onPrimary else colors.onSurface,
                maxLines = 1,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RewardItemEditorSheet(
    editing: RewardItem?,
    onDismiss: () -> Unit,
    onSave: (initial: RewardItem?, draft: RewardItem, autoSaved: Boolean) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val initial = remember(editing?.id) { editing }
    var name by remember(editing?.id) { mutableStateOf(editing?.name.orEmpty()) }
    var costText by remember(editing?.id) { mutableStateOf((editing?.cost ?: 50).toString()) }
    var note by remember(editing?.id) { mutableStateOf(editing?.note.orEmpty()) }
    var iconKey by remember(editing?.id) { mutableStateOf(editing?.iconKey ?: "gift") }
    var globalUnlock by remember(editing?.id) { mutableStateOf(editing?.globalUnlock ?: false) }
    var durationText by remember(editing?.id) { mutableStateOf((editing?.durationMinutes ?: 0).toString()) }
    var content by remember(editing?.id) { mutableStateOf(editing?.content.orEmpty()) }
    var draftResolved by remember(editing?.id) { mutableStateOf(false) }

    val iconChoices = remember {
        listOf(
            "gift" to "礼物",
            "video" to "视频",
            "coffee" to "饮品",
            "food" to "美食",
            "game" to "游戏",
            "star" to "特别",
        )
    }

    fun buildItemOrNull(): RewardItem? {
        val trimmedName = name.trim()
        val parsedCost = costText.toIntOrNull() ?: 0
        if (trimmedName.isEmpty() || parsedCost <= 0) return null
        val base = initial ?: RewardItem(id = "", name = trimmedName, cost = parsedCost)
        return base.copy(
            name = trimmedName,
            cost = parsedCost,
            note = note.trim(),
            iconKey = iconKey,
            globalUnlock = globalUnlock,
            durationMinutes = (durationText.toIntOrNull() ?: 0).coerceAtLeast(0),
            content = content.trim(),
        )
    }

    fun hasChanges(): Boolean {
        val current = initial ?: return name.trim().isNotEmpty()
        return name.trim() != current.name.trim() ||
            (costText.toIntOrNull() ?: 0) != current.cost ||
            note.trim() != current.note.trim() ||
            iconKey != current.iconKey ||
            globalUnlock != current.globalUnlock ||
            (durationText.toIntOrNull() ?: 0) != current.durationMinutes ||
            content.trim() != current.content.trim()
    }

    fun flushPendingDraft() {
        if (draftResolved) return
        val item = buildItemOrNull()
        if (item != null && (editing == null || hasChanges())) {
            onSave(initial, item, true)
        }
        draftResolved = true
    }

    fun autoSaveAndClose(controller: EditorSheetController) {
        if (controller.isClosing) return
        flushPendingDraft()
        controller.closeWithAnimation(onDismiss)
    }

    val flushRegistry = LocalEditorDraftFlushRegistry.current
    val flushKey = remember(editing?.id) { Any() }
    val latestFlush by rememberUpdatedState(::flushPendingDraft)
    DisposableEffect(flushRegistry, flushKey) {
        flushRegistry?.register(flushKey) { latestFlush() }
        onDispose { flushRegistry?.unregister(flushKey) }
    }

    EditorSheetContainer(
        topInsetPadding = 64.dp,
        initialHeightDp = 500.dp,
        surfaceModifier = Modifier.imePadding(),
        onAutoSaveAndClose = { controller -> autoSaveAndClose(controller) },
        headerContent = { controller ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (editing == null) "新建奖励项" else "编辑奖励项",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        draftResolved = true
                        controller.closeWithAnimation(onDismiss)
                    },
                ) {
                    Text("取消", color = colors.onSurfaceVariant)
                }
                if (onDelete != null) {
                    TextButton(
                        onClick = {
                            draftResolved = true
                            TodoHaptics.tap(view)
                            controller.closeWithAnimation(onDelete)
                        },
                    ) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            tint = colors.error,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("删除", color = colors.error)
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
        },
        bodyContent = { _ ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("奖励名称") },
                    placeholder = { Text("例如：心安理得看一集剧") },
                    singleLine = true,
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = costText,
                    onValueChange = { s -> costText = s.filter { it.isDigit() }.take(5) },
                    label = { Text("所需积分") },
                    singleLine = true,
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(20, 30, 50, 80, 120, 200).forEach { preset ->
                        val selected = costText.toIntOrNull() == preset
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) colors.primaryContainer else studio.surfaceSubtle,
                            contentColor = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                            border = BorderStroke(
                                width = 0.5.dp,
                                color = if (selected) colors.primary.copy(alpha = 0.35f) else colors.outlineVariant,
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    TodoHaptics.tick(view)
                                    costText = preset.toString()
                                },
                        ) {
                            Text(
                                text = "$preset",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（可选）") },
                    placeholder = { Text("例如：不带愧疚感地享受") },
                    singleLine = true,
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("兑换后全局解除防沉迷", style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                        Text("任一端兑换后共享 peaceUntil，到期自动恢复", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Switch(checked = globalUnlock, onCheckedChange = { globalUnlock = it })
                }

                OutlinedTextField(
                    value = durationText,
                    onValueChange = { s -> durationText = s.filter { it.isDigit() }.take(5) },
                    label = { Text("全局解除时长（分钟）") },
                    singleLine = true,
                    enabled = globalUnlock,
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("奖励内容（可选）") },
                    singleLine = true,
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    iconChoices.forEach { (key, label) ->
                        val selected = iconKey == key
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) colors.primaryContainer else studio.surfaceSubtle,
                            contentColor = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                            border = if (selected) BorderStroke(1.dp, colors.primary.copy(alpha = 0.5f)) else BorderStroke(0.5.dp, colors.outlineVariant),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    TodoHaptics.tick(view)
                                    iconKey = key
                                },
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 7.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Icon(
                                    imageVector = rewardIconFor(key),
                                    contentDescription = label,
                                    tint = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        footerContent = { controller ->
            val parsedCost = costText.toIntOrNull() ?: 0
            Button(
                enabled = name.isNotBlank() && parsedCost > 0 && !controller.isClosing,
                onClick = {
                    val item = buildItemOrNull() ?: return@Button
                    draftResolved = true
                    TodoHaptics.confirm(view)
                    if (initial == null || hasChanges()) onSave(initial, item, false)
                    controller.closeWithAnimation(onDismiss)
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Text(if (editing == null) "添加奖励" else "保存", fontWeight = FontWeight.SemiBold)
            }
        },
    )
}

internal fun rewardIconFor(key: String): ImageVector = when (key.trim().lowercase()) {
    "study", "book" -> Icons.AutoMirrored.Rounded.MenuBook
    "fitness", "sport" -> Icons.Rounded.FitnessCenter
    "phone" -> Icons.Rounded.PhoneAndroid
    "timer" -> Icons.Rounded.Timer
    "check" -> Icons.Rounded.CheckCircle
    "star" -> Icons.Rounded.Star
    "flame", "habit" -> Icons.Rounded.LocalFireDepartment
    "flag" -> Icons.Rounded.Flag
    "trophy" -> Icons.Rounded.EmojiEvents
    "video" -> Icons.Rounded.PlayCircleOutline
    "coffee" -> Icons.Rounded.Coffee
    "food" -> Icons.Rounded.Fastfood
    "game" -> Icons.Rounded.SportsEsports
    "spark" -> Icons.Rounded.AutoAwesome
    "alert" -> Icons.Rounded.ReportProblem
    "gift" -> Icons.Rounded.CardGiftcard
    else -> Icons.Rounded.Bolt
}

internal fun formatMinutes(minutes: Int): String {
    val safe = minutes.coerceAtLeast(0)
    val h = safe / 60
    val m = safe % 60
    return when {
        h == 0 -> "${m}分"
        m == 0 -> "${h}小时"
        else -> "${h}h${m}m"
    }
}
