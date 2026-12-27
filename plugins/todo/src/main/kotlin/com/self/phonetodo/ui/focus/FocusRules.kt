package com.self.phonetodo.ui.focus

import com.self.phonetodo.coordinators.FocusPort

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.self.phonetodo.domain.focus.*
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.theme.warmStudioFilterChipBorder
import com.self.phonetodo.ui.theme.warmStudioFilterChipColors
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable internal fun Rules(repo: FocusPort, b: FocusBook, perm: Permissions, now: Long) {
    val app = repo.app
    val rewards by repo.rewardData.collectAsState()
    val p = b.prefs
    val studio = MaterialTheme.studioColors
    var picker by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<String?>(null) }
    var period by remember { mutableIntStateOf(-1) }
    fun system(action: String, pkg: Boolean = false) {
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (pkg) intent.data = Uri.parse("package:${app.packageName}")
        runCatching { app.startActivity(intent) }.onFailure {
            Toast.makeText(app, "请从系统设置手动打开此权限", Toast.LENGTH_LONG).show()
        }
    }
    if (picker) {
        BackHandlerForPicker { picker = false }
        AppPicker(repo, p) { target = it }
    } else LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Panel("应用保护", tooltip = "开启应用保护需要以下三项权限。只核对应用、窗口类型和时间，不读取聊天或截图。") {
                Note("平时自由使用。只有主动限制应用的专注轮和你开启的时段会暂停应用。通话和支付页始终放行。")
                if (p.pausedUntil > now || b.current(now)?.restrict == true || p.periods.any { it.enabled }) {
                    Actions {
                        val paused = p.pausedUntil > now
                        val stateLabel = when {
                            paused -> "暂停中 · ${duration(p.pausedUntil - now)}"
                            !perm.ready -> "需要授权"
                            b.current(now)?.restrict == true -> b.status(now)
                            p.rules.none { it.value.entertainment } -> "请先选择应用"
                            p.protected(now.local(java.time.ZoneId.systemDefault())) -> "定时保护中"
                            else -> "等待保护时段"
                        }
                        StatusPill(stateLabel, accent = if (perm.ready && !paused) studio.success else studio.warning)
                        OutlinedButton(onClick = {
                            repo.preferences {
                                it.copy(pausedUntil = if (paused) 0L else System.currentTimeMillis() + 30 * MINUTE)
                            }
                        }) { Text(if (paused) "恢复保护" else "暂停 30 分钟") }
                    }
                }
                PermissionRow("使用情况访问", if (perm.usage) "已允许" else "未授权", perm.usage) {
                    system(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                }
                PermissionRow("专注提醒服务", if (perm.connected) "已连接" else "未连接", perm.connected) {
                    system(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                }
                PermissionRow("显示在上层", if (perm.overlay) "已允许" else "未授权", perm.overlay) {
                    system(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true)
                }
            }
        }
        item {
            Panel("保护范围") {
                Toggle("专注时限制所有非必要应用", p.guardAllApps) { value ->
                    repo.preferences { it.copy(guardAllApps = value) }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Note(
                        if (p.guardAllApps) "设为「必要」可放行" else "专注时只限制所选的高沉迷和易分心应用",
                        Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = { picker = true },
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) { Text("管理应用") }
                }
                if (p.rules.isNotEmpty()) {
                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    p.rules.entries.forEachIndexed { idx, (pkg, rule) ->
                        if (idx > 0) HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        val status = appRuleStatusLabel(rule, p.guardAllApps, repo.eligible(pkg))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { target = pkg }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                repo.appLabel(pkg) ?: "未安装",
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            StatusPill(status)
                        }
                    }
                }
            }
        }
        item {
            Panel("定时保护") {
                Note("仅限制高沉迷和易分心应用，休息时自动放行。点时段可编辑时间和星期。")
                p.periods.forEachIndexed { i, rule ->
                    if (i > 0) HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { period = i }
                                .padding(vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text("${rule.name} · ${hhmm(rule.start)}–${hhmm(rule.end)}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Note(rule.weekdays.sorted().joinToString(" ") { "一二三四五六日"[it - 1].toString() })
                        }
                        Switch(rule.enabled, { value ->
                            repo.preferences { prefs ->
                                prefs.copy(periods = prefs.periods.mapIndexed { n, v -> if (n == i) v.copy(enabled = value) else v })
                            }
                        })
                    }
                }
            }
        }
        item {
            Panel("使用统计", tooltip = "仅影响后续采集和上传，已保存的历史记录会保留。") {
                Toggle("本机应用统计", p.collect) { value -> repo.preferences { it.copy(collect = value) } }
                Toggle("每日手机汇总", p.share) { value -> repo.preferences { it.copy(share = value, shareApps = value && it.shareApps) } }
                if (p.share) Toggle("包含应用名与排行", p.shareApps) { value -> repo.preferences { it.copy(shareApps = value) } }
                StatusPill(repo.syncLabel(now))
            }
        }
        if (rewards.autoPointsEnabled) item { GoalPanel(repo, b) }
        item { Spacer(Modifier.height(12.dp)) }
    }
    target?.let { pkg ->
        AppRuleDialog(
            repo.appLabel(pkg) ?: "应用", p.rules[pkg] ?: AppRule(), repo.eligible(pkg),
            close = { target = null },
        ) { value ->
            repo.preferences { it.copy(rules = if (value == null) it.rules - pkg else it.rules + (pkg to value)) }
            target = null
        }
    }
    if (period >= 0) PeriodDialog(p.periods[period], { period = -1 }) { value ->
        repo.preferences { it.copy(periods = it.periods.mapIndexed { i, rule -> if (i == period) value else rule }) }
        period = -1
    }
}

@Composable private fun PermissionRow(
    title: String,
    status: String,
    granted: Boolean,
    onClick: () -> Unit,
) {
    val studio = MaterialTheme.studioColors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        StatusPill(status, accent = if (granted) studio.success else studio.warning)
    }
}

@Composable private fun BackHandlerForPicker(close: () -> Unit) {
    androidx.activity.compose.BackHandler { close() }
    TextButton(close, Modifier.padding(horizontal = 8.dp)) { Text("返回专注设置") }
}

@Composable private fun AppPicker(repo: FocusPort, prefs: Preferences, select: (String) -> Unit) {
    val app = repo.app
    var query by remember { mutableStateOf("") }
    val apps by produceState<List<Triple<String, String, Boolean>>?>(null) {
        value = withContext(Dispatchers.IO) {
            val protected = repo.protectedHandlers()
            @Suppress("DEPRECATION")
            app.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.packageName to it.loadLabel(app.packageManager).toString() }
                .distinctBy { it.first }
                .sortedBy { it.second }
                .map { (pkg, name) -> Triple(pkg, name, repo.eligible(pkg, protected)) }
        }
    }
    OutlinedTextField(
        query, { query = it },
        modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
        singleLine = true,
        label = { Text("搜索应用") },
        colors = warmStudioTextFieldColors(),
        shape = RoundedCornerShape(14.dp),
    )
    LazyColumn(contentPadding = PaddingValues(16.dp)) {
        if (apps == null) item { Note("正在读取应用…") }
        items(apps.orEmpty().filter { it.second.contains(query, true) }, key = { it.first }) { (pkg, name, isEligible) ->
            Row(
                Modifier.fillMaxWidth().clickable { select(pkg) }.heightIn(min = 52.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                StatusPill(appRuleStatusLabel(prefs.rules[pkg], prefs.guardAllApps, isEligible))
            }
        }
    }
}

@Composable private fun AppRuleDialog(name: String, initial: AppRule, eligible: Boolean, close: () -> Unit, done: (AppRule?) -> Unit) {
    var rule by remember { mutableStateOf(if (eligible) initial else initial.copy(group = Group.NECESSARY)) }
    val chipColors = warmStudioFilterChipColors()
    WarmStudioAlertDialog(
        onDismissRequest = close,
        title = { Text(name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!eligible) Note("系统或敏感应用始终放行。")
                Actions {
                    Group.entries.forEach { group ->
                        val selected = rule.group == group
                        FilterChip(
                            selected = selected,
                            onClick = { rule = rule.copy(group = group) },
                            label = { Text(group.label) },
                            enabled = eligible || group == Group.OTHER || group == Group.NECESSARY,
                            colors = chipColors,
                            border = warmStudioFilterChipBorder(selected),
                        )
                    }
                }
                if (rule.entertainment) {
                    Toggle("专注时限制", rule.focus) { rule = rule.copy(focus = it) }
                    Note("开启定时保护后，这个应用也会在所选时段内暂停。")
                }
                TextButton({ done(null) }) { Text("移除规则") }
            }
        },
        confirmButton = {
            TextButton({ done(rule) }) { Text("保存") }
        },
        dismissButton = { TextButton(close) { Text("取消") } },
    )
}

private fun hhmm(min: Int) = LocalTime.of(min / 60, min % 60).toString()
private fun inputTime(v: String) = runCatching { LocalTime.parse(v).toSecondOfDay() / 60 }.getOrNull()

@Composable private fun PeriodDialog(initial: Protection, close: () -> Unit, done: (Protection) -> Unit) {
    var days by remember { mutableStateOf(initial.weekdays) }
    var start by remember { mutableStateOf(hhmm(initial.start)) }
    var end by remember { mutableStateOf(hhmm(initial.end)) }
    val from = inputTime(start)
    val to = inputTime(end)
    val chipColors = warmStudioFilterChipColors()
    WarmStudioAlertDialog(
        onDismissRequest = close,
        title = { Text(initial.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Actions {
                    (1..7).forEach { n ->
                        val selected = n in days
                        FilterChip(
                            selected = selected,
                            onClick = { days = if (selected) days - n else days + n },
                            label = { Text("一二三四五六日"[n - 1].toString()) },
                            colors = chipColors,
                            border = warmStudioFilterChipBorder(selected),
                        )
                    }
                }
                OutlinedTextField(start, { start = it }, label = { Text("开始 HH:mm") }, singleLine = true, colors = warmStudioTextFieldColors(), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(end, { end = it }, label = { Text("结束 HH:mm") }, singleLine = true, colors = warmStudioTextFieldColors(), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                Note("至少选一天，起止时间不能相同。")
            }
        },
        confirmButton = {
            TextButton(
                { done(initial.copy(weekdays = days, start = from!!, end = to!!)) },
                enabled = days.isNotEmpty() && from != null && to != null && from != to,
            ) { Text("保存") }
        },
        dismissButton = { TextButton(close) { Text("取消") } },
    )
}

@Composable private fun GoalPanel(repo: FocusPort, book: FocusBook) {
    val goals = book.data.settings
    val days = book.phoneDays()
        .filter { it.closed(System.currentTimeMillis()) && it.unlocks != null && it.funSec != null }
        .sortedBy { it.day }
        .takeLast(7)
    var cap by remember(goals.cap) { mutableStateOf(goals.cap.toString()) }
    var unlock by remember(goals.unlockGoal) { mutableStateOf(goals.unlockGoal?.toString().orEmpty()) }
    var funMin by remember(goals.funGoalMin) { mutableStateOf(goals.funGoalMin?.toString().orEmpty()) }
    Panel("积分与目标") {
        Toggle(
            "启用专注积分",
            goals.enabled,
            tooltip = "每 25 分钟 +3，满 2 小时 +5、4 小时 +10；各目标 +5。",
        ) { value -> repo.goals { it.copy(enabled = value) } }
        NumberField("每日上限 (0–500)", cap, suffix = "分") { cap = it }
        if (days.size < 7) {
            StatusPill("观察基准 ${days.size}/7 天")
        } else {
            val baseU = days.sumOf { it.unlocks!! } / 7
            val baseF = days.sumOf { it.funSec!! } / 420
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Note("日均解锁 $baseU 次 · 娱乐 $baseF 分", Modifier.weight(1f))
                TextButton({ unlock = (baseU * 9 / 10).toString(); funMin = (baseF * 9 / 10).toString() }) { Text("减 10%") }
            }
            NumberField(
                "解锁目标（次）",
                unlock,
                tooltip = "启用后不再叠加原两档默认解锁奖。",
            ) { unlock = it }
            NumberField("娱乐目标（分钟）", funMin) { funMin = it }
            Toggle("睡前保护达标奖", goals.bedtimeGoal) { value -> repo.goals { it.copy(bedtimeGoal = value) } }
        }
        val valid = cap.toIntOrNull() in 0..500 &&
            (funMin.isEmpty() || funMin.toIntOrNull() in 0..1440)
        Button(
            onClick = {
                repo.goals {
                    it.copy(
                        cap = cap.toInt(),
                        unlockGoal = unlock.toIntOrNull(),
                        funGoalMin = funMin.toIntOrNull(),
                    )
                }
            },
            enabled = valid && (
                cap.toIntOrNull() != goals.cap ||
                    unlock.toIntOrNull() != goals.unlockGoal ||
                    funMin.toIntOrNull() != goals.funGoalMin
                ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("保存设置")
        }
    }
}
