package com.self.phonetodo.ui.focus

import com.self.phonetodo.coordinators.FocusPort

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.self.phonetodo.domain.focus.*
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.theme.warmStudioFilterChipBorder
import com.self.phonetodo.ui.theme.warmStudioFilterChipColors
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.delay

internal data class Span(val first: LocalDate, val last: LocalDate) {
    val count get() = ChronoUnit.DAYS.between(first, last).toInt() + 1
    val dates get() = List(count) { first.plusDays(it.toLong()) }
    fun before(n: Int = count) = Span(first.minusDays(n.toLong()), first.minusDays(1))
}

private fun List<PhoneDay>.sumKnown(value: (PhoneDay) -> Int?): Int? =
    mapNotNull(value).takeIf { it.isNotEmpty() }?.sum()

private fun Int?.time() = this?.let { duration(it * 1000L) } ?: "—"

internal fun List<PhoneDay>.peak(): String? {
    val hours = mapNotNull { it.hourlyFunSec }.ifEmpty { return null }
    val totals = List(24) { i -> hours.sumOf { it[i] } }
    val high = totals.max()
    if (high == 0) return null
    val h = totals.indexOf(high)
    return "$h:00–${h + 1}:00 · ${high.time()}"
}

internal fun compareUsage(all: List<PhoneDay>, span: Span, past: Span): String {
    val indexed = all.associateBy { it.day }
    fun daily(period: Span): Int? {
        val samples = period.dates.map { indexed[it.toString()]?.takeIf { row -> row.complete }?.funSec ?: return null }
        return samples.sum() / period.count
    }
    val diff = (daily(span) ?: return "数据未完整，暂不比较") -
        (daily(past) ?: return "前 ${past.count} 天数据不全")
    val change = when {
        diff == 0 -> "持平"
        diff > 0 -> "多 ${diff.time()}"
        else -> "少 ${(-diff).time()}"
    }
    return "娱乐较前 ${past.count} 天$change"
}

@Composable internal fun FocusSummary(repo: FocusPort, day: String, exerciseMinutes: Int = 0) {
    val book by repo.state.collectAsState()
    var expanded by remember(day) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Panel {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.studioColors.terracotta, modifier = Modifier.size(16.dp))
            Text("专注摘要", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(
                if (expanded) "收起" else "展开",
                style = MaterialTheme.typography.labelMedium,
                color = colors.primary,
            )
        }
        if (expanded) {
            val date = LocalDate.parse(day)
            val records = book.phoneDays()
            val row = records.firstOrNull { it.day == day }
            val segments = book.data.intervals(System.currentTimeMillis(), ZoneId.systemDefault())[date]
            if (segments == null && row == null) {
                Note("当日暂无专注与用机记录")
            } else {
                val x = row?.apps.orEmpty().filter { app ->
                    val name = app.name.trim().lowercase()
                    name == "x" || name.contains("twitter") || Regex("""\bx\b""").containsMatchIn(name)
                }
                val bilibili = row?.apps.orEmpty().filter { app ->
                    app.name.contains("哔哩") || app.name.contains("bilibili", ignoreCase = true) || app.name.contains("b站")
                }
                val xOpens = x.sumOf { it.opens }
                val xMinutes = x.sumOf { it.seconds } / 60
                val bilibiliOpens = bilibili.sumOf { it.opens }
                val bilibiliMinutes = bilibili.sumOf { it.seconds } / 60
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile("专注", segments?.let { duration(it.millis()) } ?: "0 分", Modifier.weight(1f), MaterialTheme.studioColors.terracotta)
                    MetricTile("娱乐", row?.funSec.time(), Modifier.weight(1f))
                    MetricTile("解锁", row?.unlocks?.let { "$it 次" } ?: "—", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile("运动", "$exerciseMinutes 分", Modifier.weight(1f), MaterialTheme.studioColors.success)
                    MetricTile("X", "$xOpens 次 · $xMinutes 分", Modifier.weight(1f))
                    MetricTile("哔哩", "$bilibiliOpens 次 · $bilibiliMinutes 分", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val total = (segments?.millis() ?: 0L) / 60_000L + (row?.funSec ?: 0) / 60L + exerciseMinutes
                    MetricTile("合计", "$total 分", Modifier.weight(1f))
                    Spacer(Modifier.weight(2f))
                }
                if (row != null) {
                    Note("${compareUsage(records, Span(date, date), Span(date, date).before(7))} · 高峰 ${listOf(row).peak() ?: "无"}")
                }
            }
            ReviewText(book.reviewsFor(date))
        }
    }
}

private fun FocusBook.reviewsFor(date: LocalDate): List<Pair<String, Review>> {
    val sunday = date.minusDays((date.dayOfWeek.value % 7).toLong())
    return listOf("daily:$date" to "每日总结", "weekly:$sunday" to "每周复盘 · $sunday").mapNotNull { (id, title) ->
        data.reviews.find { it.id == id }?.let { title to it }
    }
}

@Composable private fun ReviewText(reviews: List<Pair<String, Review>>) {
    reviews.forEach { (title, result) ->
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text(result.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            result.suggestions.forEach { Note("• $it") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun FocusPage(repo: FocusPort, embedded: Boolean = false, privacyPeek: Boolean = false, back: () -> Unit) {
    val book by repo.state.collectAsState()
    val perm by repo.permissions.collectAsState()
    var rules by remember(privacyPeek) { mutableStateOf(false) }
    var history by remember(privacyPeek) { mutableStateOf(false) }
    var expanded by remember(privacyPeek) { mutableStateOf(false) }
    var custom by remember(privacyPeek) { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val zone = ZoneId.systemDefault()
    val today = now.local(zone).toLocalDate()
    var span by remember(today) { mutableStateOf(Span(today, today)) }
    val reports = remember(book.measured, book.data.days) { book.phoneDays() }
    val sessions = remember(book.data.sessions, now / 15_000) { book.data.intervals(now, zone) }
    val rows = remember(reports, span) { reports.filter { it.day in span.first.toString()..span.last.toString() } }
    val selected = span.dates.flatMap { sessions[it].orEmpty() }
    val exit = { if (rules || history) { rules = false; history = false } else back() }
    BackHandler(enabled = !embedded || rules || history) { exit() }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, repo) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                now = System.currentTimeMillis()
                repo.refresh(true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(repo) {
        repo.refresh(true)
        while (true) {
            delay(5_000L)
            now = System.currentTimeMillis()
        }
    }
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(if (embedded) Modifier.fillMaxSize() else Modifier.fillMaxSize().safeDrawingPadding()) {
            if (!privacyPeek || !embedded) Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (!embedded || history || rules) {
                    IconButton(exit) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回") }
                }
                if (embedded && !history && !rules) Spacer(Modifier.weight(1f)) else Text(
                    text = when {
                        rules -> "专注设置"
                        history -> "专注历史"
                        else -> "专注"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (!privacyPeek && !rules && !history) {
                    HeaderPillAction(Icons.Rounded.History, "历史") { history = true }
                    HeaderPillAction(Icons.Rounded.Tune, "设置") { rules = true }
                }
            }

            if (rules) {
                Rules(repo, book, perm, now)
            } else if (history) {
                FocusHistoryList(book, sessions, zone, now)
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item { FocusCard(repo, repo.legacy, private = privacyPeek) }
                    if (privacyPeek) return@LazyColumn
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Note(repo.syncLabel(now), Modifier.weight(1f))
                            TextButton(onClick = { expanded = !expanded }) {
                                Text(if (expanded) "收起统计" else "统计与复盘")
                            }
                        }
                    }
                    if (!expanded) return@LazyColumn

                    if (book.prefs.collect && (!perm.usage || now - book.lastCheck > 20 * MINUTE)) {
                        item {
                            val local by repo.localOverview.collectAsState()
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = studio.warning.copy(alpha = if (studio.isDark) 0.14f else 0.08f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = when {
                                                !perm.usage -> "缺少使用情况访问权限"
                                                else -> "统计数据暂未更新"
                                            },
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Medium,
                                            color = studio.warning,
                                        )
                                        if (!perm.usage && span == Span(today, today) &&
                                            (local.todayUnlocks > 0 || local.todayScreenMillis > 0)
                                        ) {
                                            Note("监听到解锁 ${local.todayUnlocks} 次 · 亮屏 ${duration(local.todayScreenMillis)}")
                                        }
                                    }
                                    if (!perm.usage) {
                                        TextButton(onClick = { rules = true }) { Text("去设置") }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                val chipColors = warmStudioFilterChipColors()
                                listOf(1, 7, 30).forEach { n ->
                                    val selectedChip = span.count == n && span.last == today
                                    FilterChip(
                                        selected = selectedChip,
                                        onClick = { span = Span(today.minusDays(n - 1L), today) },
                                        label = { Text(if (n == 1) "今日" else "$n 天", maxLines = 1) },
                                        colors = chipColors,
                                        border = warmStudioFilterChipBorder(selectedChip),
                                    )
                                }
                                val isCustom = span.last != today || span.count !in listOf(1, 7, 30)
                                FilterChip(
                                    selected = isCustom,
                                    onClick = { custom = true },
                                    label = { Text("自定义", maxLines = 1) },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(isCustom),
                                )
                            }
                            if (span.last != today || span.count > 1) {
                                Note("${span.first} 至 ${span.last}", Modifier.padding(start = 4.dp))
                            }
                        }
                    }

                    item {
                        FocusMetricsCard(
                            selected = selected,
                            rows = rows,
                            allReports = reports,
                            span = span,
                            syncLabel = repo.syncLabel(now),
                            distractions = span.dates.sumOf { d ->
                                book.measured[d.toString()]?.apps?.values?.sumOf { it.distractions } ?: 0
                            },
                        )
                    }

                    if (selected.isNotEmpty() || rows.isNotEmpty()) item {
                        Panel("趋势分布") {
                            val byDate = rows.associateBy { it.day }
                            if (span.count > 1) {
                                val dates = span.dates
                                Bars(
                                    labels = dates.map { "${it.monthValue}/${it.dayOfMonth}" },
                                    focus = dates.map { sessions[it]?.millis() },
                                    funMs = dates.map { byDate[it.toString()]?.funSec?.times(1000L) },
                                )
                            }
                            val hours = LongArray(24)
                            selected.forEach { s -> sliceHours(s.from, s.until, zone) { hour, a, b -> hours[hour] += b - a } }
                            val funHours = rows.mapNotNull { it.hourlyFunSec }
                            Bars(
                                labels = (0..23).map { "$it" },
                                focus = hours.map { it.takeIf { selected.isNotEmpty() } },
                                funMs = List(24) { h -> if (funHours.isEmpty()) null else funHours.sumOf { it[h] } * 1000L },
                            )
                            rows.peak()?.let { peak ->
                                StatusPill("高峰 $peak", accent = studio.terracotta)
                            }
                        }
                    }

                    if (span.dates.any { book.measured[it.toString()]?.apps?.isNotEmpty() == true }) {
                        item { Ranking(repo, book, span) }
                    }
                    val reviews = book.reviewsFor(span.last)
                    if (reviews.isNotEmpty()) item { Panel("复盘") { ReviewText(reviews) } }
                    item { Spacer(Modifier.height(12.dp)) }
                }
            }
        }
    }
    if (custom) RangeDialog(span, today, { custom = false }) { span = it; custom = false }
}

@Composable private fun HeaderPillAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.studioColors.surfaceSubtle,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable private fun FocusHistoryList(
    book: FocusBook,
    sessions: Map<LocalDate, List<Segment>>,
    zone: ZoneId,
    now: Long,
) {
    val studio = MaterialTheme.studioColors
    val items = remember(book.data.sessions) { book.data.sessions.sortedByDescending { it.startedAt } }
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(shape = CircleShape, color = studio.surfaceSubtle, modifier = Modifier.size(56.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Timer, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(26.dp))
                    }
                }
                Text("暂无专注历史", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            }
        }
        return
    }
    val totals = remember(sessions) { sessions.millisBySession() }
    val latest = remember(book.data.sessions) { book.data.latest() }
    val currentId = latest?.currentIdAt(now)
    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(items, key = { it.id }) { r ->
            val start = r.startedAt.local(zone).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
            val total = r.historyMillis(now, totals)
            val current = currentId == r.id
            val statusLabel = when {
                current -> "进行中"
                r.countingUp && r.endedAt != null -> "已结束"
                r.endedAt != null && r.endedAt < r.endsAt -> "已结束"
                total < r.endsAt - r.startedAt -> "重叠已去重"
                else -> "已完成"
            }
            val accent = when {
                current -> studio.terracotta
                r.resting -> studio.success
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Panel {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "${if (r.resting) "休息" else "专注"} · ${duration(total)}",
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                        )
                        Note(start)
                    }
                    StatusPill(statusLabel, accent = accent)
                }
            }
        }
    }
}

@Composable private fun FocusMetricsCard(
    selected: List<Segment>,
    rows: List<PhoneDay>,
    allReports: List<PhoneDay>,
    span: Span,
    syncLabel: String,
    distractions: Int,
) {
    val studio = MaterialTheme.studioColors
    Panel {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "专注与用机",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            StatusPill(syncLabel)
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = if (selected.isEmpty()) "0 分" else duration(selected.millis()),
                style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = if (selected.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else studio.terracotta,
            )
            Text(
                text = if (selected.isEmpty()) "暂无专注记录" else "共 ${selected.count { it.first }} 次专注",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (rows.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = studio.surfaceSubtle,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Note("暂无手机用机记录", Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile("手机", rows.sumKnown { it.screenSec }.time(), Modifier.weight(1f))
                MetricTile("娱乐", rows.sumKnown { it.funSec }.time(), Modifier.weight(1f), studio.success)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile("解锁", rows.sumKnown { it.unlocks }?.let { "$it 次" } ?: "—", Modifier.weight(1f))
                MetricTile("返回桌面", rows.sumKnown { it.giveUps }?.let { "$it 次" } ?: "—", Modifier.weight(1f))
            }
            val meta = buildList {
                rows.mapNotNull { it.longestSec }.maxOrNull()?.let { add("最长 ${it.time()}") }
                rows.sumKnown { it.focusOpens }?.let { add("专注打开 $it") }
                if (distractions > 0) add("临时使用 $distractions 次")
            }.joinToString(" · ")
            if (meta.isNotEmpty()) Note(meta)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusPill(compareUsage(allReports, span, span.before()), accent = MaterialTheme.colorScheme.onSurfaceVariant)
                StatusPill("完整 ${rows.count { it.complete }} · 缺失 ${span.count - rows.size}")
                if (rows.any { it.funSec == null }) StatusPill("— 未采集")
            }
        }
    }
}

@Composable private fun Bars(labels: List<String>, focus: List<Long?>, funMs: List<Long?>) {
    val max = maxOf(1L, (focus + funMs).filterNotNull().maxOrNull() ?: 1)
    val studio = MaterialTheme.studioColors
    val warm = studio.terracotta
    val cool = studio.success
    var selected by remember(labels) {
        mutableIntStateOf(labels.indices.maxByOrNull { (focus[it] ?: 0) + (funMs[it] ?: 0) } ?: 0)
    }
    fun value(v: Long?) = v?.let(::duration) ?: "—"
    fun desc(i: Int) = "${labels[i]} · 专注 ${value(focus[i])} · 娱乐 ${value(funMs[i])}"
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(warm))
            Text("专注", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(cool))
            Text("娱乐", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.weight(1f))
        Text(
            text = if (focus[selected] == null && funMs[selected] == null) "暂无数据"
            else "${labels[selected]} · ${value(focus[selected])}/${value(funMs[selected])}",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    val hasAny = remember(focus, funMs) { focus.any { it != null } || funMs.any { it != null } }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = studio.surfaceSubtle,
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (!hasAny) {
            Note("暂无趋势数据", Modifier.padding(horizontal = 12.dp, vertical = 14.dp))
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 10.dp),
            ) {
                labels.forEachIndexed { i, label ->
                    val isSelected = i == selected
                    Column(
                        modifier = Modifier
                            .width(if (labels.size == 24) 32.dp else 48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) MaterialTheme.colorScheme.surface else Color.Transparent)
                            .semantics { contentDescription = desc(i) }
                            .clickable { selected = i }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.height(64.dp),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            listOf(focus[i] to warm, funMs[i] to cool).forEach { (v, color) ->
                                if (v == null) {
                                    Box(Modifier.width(7.dp).height(2.dp).background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(2.dp)))
                                } else {
                                    Box(
                                        Modifier
                                            .width(7.dp)
                                            .height((60f * v / max).coerceAtLeast(3f).dp)
                                            .background(color, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 2.dp, bottomEnd = 2.dp)),
                                    )
                                }
                            }
                        }
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun Ranking(repo: FocusPort, book: FocusBook, span: Span) {
    var order by remember { mutableIntStateOf(0) }
    var all by remember { mutableStateOf(false) }
    val rows = remember(book.measured, span) {
        span.dates.flatMap { book.measured[it.toString()]?.apps.orEmpty().entries }.groupBy { it.key }
            .map { (pkg, list) ->
                AppTotal(
                    repo.appLabel(pkg) ?: pkg.substringAfterLast('.'),
                    (list.sumOf { it.value.millis } / 1000).toInt(),
                    list.sumOf { it.value.opens },
                    list.sumOf { it.value.gives },
                )
            }
    }
    val sorted = remember(rows, order) {
        rows.sortedByDescending {
            when (order) {
                0 -> it.seconds
                1 -> it.opens
                else -> it.giveUps
            }
        }
    }
    val maxVal = maxOf(
        1,
        sorted.firstOrNull()?.let {
            when (order) {
                0 -> it.seconds
                1 -> it.opens
                else -> it.giveUps
            }
        } ?: 1,
    )
    val studio = MaterialTheme.studioColors
    Panel("应用排行") {
        Actions {
            val chipColors = warmStudioFilterChipColors()
            listOf("时长", "打开", "返回桌面").forEachIndexed { i, label ->
                FilterChip(
                    selected = order == i,
                    onClick = { order = i },
                    label = { Text(label) },
                    colors = chipColors,
                    border = warmStudioFilterChipBorder(order == i),
                )
            }
        }
        if (sorted.isEmpty()) {
            Note("暂无记录")
        } else {
            val shown = sorted.take(if (all) sorted.size else 5)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shown.forEachIndexed { index, item ->
                    val metricVal = when (order) {
                        0 -> item.seconds
                        1 -> item.opens
                        else -> item.giveUps
                    }
                    val fraction = (metricVal.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = if (index == 0) studio.terracotta.copy(alpha = if (studio.isDark) 0.22f else 0.14f) else studio.surfaceSubtle,
                                modifier = Modifier.size(22.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        "${index + 1}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (index == 0) studio.terracotta else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = when (order) {
                                    0 -> item.seconds.time()
                                    1 -> "${item.opens} 次"
                                    else -> "${item.giveUps} 次"
                                },
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 30.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fraction)
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (order == 0) studio.terracotta else studio.success),
                            )
                        }
                    }
                }
            }
            if (sorted.size > 5) {
                TextButton(onClick = { all = !all }) {
                    Text(if (all) "收起" else "展开全部 ${sorted.size} 项")
                }
            }
        }
    }
}

@Composable private fun RangeDialog(span: Span, today: LocalDate, close: () -> Unit, done: (Span) -> Unit) {
    var a by remember { mutableStateOf(span.first.toString()) }
    var b by remember { mutableStateOf(span.last.toString()) }
    val valid = runCatching { Span(LocalDate.parse(a), LocalDate.parse(b)) }.getOrNull()
        ?.takeIf { !it.last.isAfter(today) && it.count in 1..366 }
    WarmStudioAlertDialog(
        onDismissRequest = close,
        title = { Text("自定义范围") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    a, { a = it }, label = { Text("开始日期") }, singleLine = true,
                    colors = warmStudioTextFieldColors(), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    b, { b = it }, label = { Text("结束日期") }, singleLine = true,
                    colors = warmStudioTextFieldColors(), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(),
                )
                Note("YYYY-MM-DD，最多 366 天")
            }
        },
        confirmButton = { TextButton({ valid?.let(done) }, enabled = valid != null) { Text("查看") } },
        dismissButton = { TextButton(close) { Text("取消") } },
    )
}
