package com.self.phonetodo.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.self.phonetodo.model.FitnessExerciseType
import com.self.phonetodo.model.ThemeMode
import com.self.phonetodo.permission.XiaomiPermissionHelper
import com.self.phonetodo.ui.journal.ReflectionReminderRow
import com.self.phonetodo.ui.reward.FitnessGoalEditorDialog
import com.self.phonetodo.ui.reward.LocalAutoPointsEnabled
import com.self.phonetodo.ui.reward.MealAutoRewardEditorContent
import com.self.phonetodo.ui.theme.studioColors
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    actions: SettingsActions,
    openCloud: () -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val studio = MaterialTheme.studioColors
    val settings = state.settings

    var checkList by remember { mutableStateOf(XiaomiPermissionHelper.getCheckList(context)) }
    var showFitnessDialog by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                checkList = XiaomiPermissionHelper.getCheckList(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                title = { Text("设置", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val autoPointsEnabled = LocalAutoPointsEnabled.current
            SettingsGroup(title = if (autoPointsEnabled) "饮食与运动积分" else "运动") {
                if (autoPointsEnabled) {
                    MealAutoRewardEditorContent(
                        mealReward = state.mealReward,
                        onSave = actions.onSaveMealReward,
                    )
                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                }
                val goal = state.fitnessGoal
                val goalSummary = "${goal.weeklyAerobicMinutes} 分钟 / 周"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("每周运动目标", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(goalSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { showFitnessDialog = true }) { Text("设置") }
                }
            }

            SettingsGroup(title = "每日提醒") {
                ReflectionReminderRow(state.reflectionReminderTime, actions.onSetReflectionTime)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "习惯打卡提醒",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = actions.onManageHabits) { Text("管理习惯") }
                }
            }

            // 0. Plan Display Preference
            SettingsGroup(title = "规划显示") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("子规划默认展开", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                    Switch(
                        checked = settings.plansExpandSubplansByDefault,
                        onCheckedChange = { enabled ->
                            actions.onUpdateSettings { it.copy(plansExpandSubplansByDefault = enabled) }
                        },
                        colors = sleekSwitchColors(),
                    )
                }
            }

            // 1. Xiaomi HyperOS Keep-alive & Permissions
            SettingsGroup(
                title = if (XiaomiPermissionHelper.isXiaomiDevice()) {
                    "小米设备保活与权限"
                } else {
                    "后台保活与权限"
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(if (state.isMonitorRunning) studio.success else MaterialTheme.colorScheme.secondary),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (state.isMonitorRunning) "后台解锁监听中" else "后台解锁监听已关闭",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Switch(
                        checked = settings.keepAliveServiceEnabled,
                        onCheckedChange = actions.onToggleKeepAlive,
                        colors = sleekSwitchColors(),
                    )
                }

                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

                checkList.forEachIndexed { idx, item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val icon = when (item.granted) {
                            true -> Icons.Rounded.CheckCircle
                            false -> Icons.Rounded.Warning
                            null -> Icons.Rounded.Info
                        }
                        val tint = when (item.granted) {
                            true -> studio.success
                            false -> MaterialTheme.colorScheme.secondary
                            null -> MaterialTheme.colorScheme.primary
                        }
                        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                item.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            onClick = { XiaomiPermissionHelper.openPermissionPage(context, item.id) },
                        ) {
                            Text(
                                when (item.granted) {
                                    true -> "已开启"
                                    false -> "去开启"
                                    null -> "去检查"
                                },
                            )
                        }
                    }
                    if (idx < checkList.lastIndex) {
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = { actions.onSendTestNotification(false) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("测试普通提醒")
                    }
                    OutlinedButton(
                        onClick = { actions.onSendTestNotification(true) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("测试闹钟强提醒")
                    }
                }

                OutlinedButton(
                    onClick = actions.onScheduleDelayedStrongTest,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("15 秒后测试闹钟强提醒")
                }
            }

            // 2. Top Unlock Banner settings
            SettingsGroup(title = "解锁顶部悬浮胶囊") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("解锁时弹出顶部胶囊", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                    Switch(
                        checked = settings.unlockBannerEnabled,
                        onCheckedChange = { enabled ->
                            actions.onUpdateSettings { it.copy(unlockBannerEnabled = enabled) }
                        },
                        colors = sleekSwitchColors(),
                    )
                }

                Button(
                    onClick = actions.onPreviewUnlockBanner,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("立即预览顶部胶囊")
                }

                Text(
                    text = if (settings.unlockBannerCooldownSeconds == 0) {
                        "弹出冷却：0 秒（每次解锁立即弹出）"
                    } else {
                        "弹出冷却：${settings.unlockBannerCooldownSeconds} 秒"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                Slider(
                    value = settings.unlockBannerCooldownSeconds.toFloat(),
                    onValueChange = { v ->
                        actions.onUpdateSettings { it.copy(unlockBannerCooldownSeconds = (v / 10f).roundToInt() * 10) }
                    },
                    valueRange = 0f..180f,
                )

                Text(
                    text = "自动收起：${settings.unlockBannerAutoDismissSeconds} 秒",
                    style = MaterialTheme.typography.bodySmall,
                )
                Slider(
                    value = settings.unlockBannerAutoDismissSeconds.toFloat(),
                    onValueChange = { v ->
                        actions.onUpdateSettings { it.copy(unlockBannerAutoDismissSeconds = v.roundToInt()) }
                    },
                    valueRange = 3f..12f,
                )

                Text(
                    text = "每日解锁警示阈值：${settings.dailyUnlockWarningThreshold} 次",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Slider(
                    value = settings.dailyUnlockWarningThreshold.toFloat(),
                    onValueChange = { v ->
                        actions.onUpdateSettings { it.copy(dailyUnlockWarningThreshold = (v / 5f).roundToInt() * 5) }
                    },
                    valueRange = 15f..120f,
                )
            }

            Button(onClick = openCloud) { Text("全局云同步 · Google Drive") }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showFitnessDialog) {
        FitnessGoalEditorDialog(
            goal = state.fitnessGoal,
            onSave = actions.onSaveFitnessGoal,
            onDismiss = { showFitnessDialog = false },
        )
    }
}
