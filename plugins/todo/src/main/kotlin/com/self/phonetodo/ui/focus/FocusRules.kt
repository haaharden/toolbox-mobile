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
import com.self.phonetodo.ui.components.InfoHintButton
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
            val guardOn = b.data.settings.guardEnabled || p.guard
            Panel("统计与防沉迷", tooltip = "只用包名与时间，不读聊天、网址或截图；拒绝授权仍可计时。") {
                Toggle("本机应用统计", p.collect) { value ->
                    if (!value && guardOn) repo.setGlobalGuard(false)
                    repo.preferences { it.copy(collect = value, guard = value && it.guard) }
                }
                PermissionRow("使用情况访问", if (perm.usage) "已允许" else "未授权", perm.usage) {
                    system(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                }
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                Toggle("全局防沉迷", guardOn) { value -> repo.setGlobalGuard(value) }
                Toggle(
                    "覆盖所有非白名单应用",
                    p.guardAllApps,
                    subtitle = "通话与支付页自动放行",
                ) { value -> repo.preferences { it.copy(guardAllApps = value) } }
                PermissionRow("专注提醒服务", if (perm.connected) "已连接" else "未连接", perm.connected) {
                    system(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                }
                PermissionRow("显示在上层", if (perm.overlay) "已允许" else "未授权", perm.overlay) {
                    system(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true)
                }
                if (guardOn) {
                    val stateLabel = when {
                        b.data.settings.peaceActive(now) -> "娱乐中 ${peaceCountdown(b.data.settings.peaceUntil - now)}"
                        b.data.settings.entertainmentQuota(now).remainingMs <= 0L -> "今日额度已用完"
                        p.pausedUntil > now -> "暂停 ${duration(p.pausedUntil - now)}"
                        !perm.ready -> "缺权限"
                        !p.guardAllApps && p.rules.none { it.value.entertainment } -> "未选娱乐应用"
                        else -> b.status(now)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatusPill(
                            stateLabel,
                            accent = if (perm.ready && !b.data.settings.peaceActive(now) && p.pausedUntil <= now) studio.success else studio.warning,
                        )
                        Spacer(Modifier.weight(1f))
                        OutlinedButton(
                            onClick = { repo.preferences { it.copy(pausedUntil = if (p.pausedUntil > now) 0 else now + 30 * MINUTE) } },
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(if (p.pausedUntil > now) "恢复" else "暂停 30 分")
                        }
                    }
                }
            }
        }
        item {
            Panel("我的应用") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Note(
                        if (p.guardAllApps) "设为「必要」可免提醒" else "仅提醒高沉迷/易分心应用",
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
            Panel("频繁解锁提醒") {
                Toggle("静默提醒", p.remind) { value -> repo.preferences { it.copy(remind = value) } }
                if (p.remind) {
                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    Counter("10 分钟内解锁", p.threshold, 2..30) { n -> repo.preferences { it.copy(threshold = n) } }
                    Counter("1 分钟内解锁", p.rapid, 2..10) { n -> repo.preferences { it.copy(rapid = n) } }
                    Counter("短时未打开应用", p.brief, 2..10) { n -> repo.preferences { it.copy(brief = n) } }
                    Counter("冷却（分钟）", p.cooldownMin, 5..180, 5) { n -> repo.preferences { it.copy(cooldownMin = n) } }
                }
            }
        }
        item { GoalPanel(repo, b) }
        item {
            Panel("私人云同步", tooltip = "以下开关仅影响后续上传，已上传历史保留。") {
                Toggle("每日手机汇总", p.share) { value -> repo.preferences { it.copy(share = value, shareApps = value && it.shareApps) } }
                if (p.share) Toggle("包含应用名与排行", p.shareApps) { value -> repo.preferences { it.copy(shareApps = value) } }
                StatusPill(repo.syncLabel(now))
            }
        }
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
    TextButton(close, Modifier.padding(horizontal = 8.dp)) { Text("返回规则") }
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

@Composable private fun Counter(
    label: String,
    value: Int,
    range: IntRange,
    step: Int = 1,
    tooltip: String? = null,
    set: (Int) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            if (!tooltip.isNullOrBlank()) InfoHintButton(tooltip)
        }
        TextButton({ set(value - step) }, enabled = value - step in range) { Text("−") }
        Text(value.toString(), style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.Medium)
        TextButton({ set(value + step) }, enabled = value + step in range) { Text("＋") }
    }
}

@Composable private fun AppRuleDialog(name: String, initial: AppRule, eligible: Boolean, close: () -> Unit, done: (AppRule?) -> Unit) {
    var rule by remember { mutableStateOf(if (eligible) initial else initial.copy(group = Group.NECESSARY)) }
    var limit by remember { mutableStateOf(rule.limitMin?.toString().orEmpty()) }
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
                    Toggle("日常打开提醒", rule.daily) { rule = rule.copy(daily = it) }
                    Toggle("专注期加强提醒", rule.focus) { rule = rule.copy(focus = it) }
                    Note("每次等待 $GUARD_WAIT_SECONDS 秒，继续看放行 $GUARD_PASS_MINUTES 分钟")
                    NumberField("每日上限（留空不限）", limit, suffix = "分") { limit = it }
                }
                TextButton({ done(null) }) { Text("移除规则") }
            }
        },
        confirmButton = {
            TextButton(
                { done(rule.copy(limitMin = limit.toIntOrNull())) },
                enabled = !rule.entertainment || limit.isEmpty() || limit.toIntOrNull() in 1..1440,
            ) { Text("保存") }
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
