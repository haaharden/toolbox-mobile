package com.self.phonetodo.ui.todo

import androidx.compose.runtime.key
import com.self.phonetodo.ui.components.CompletionTitle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.compactTime
import com.self.phonetodo.model.Habit
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.domain.FiveMinuteStartupSession
import com.self.phonetodo.domain.FiveMinuteStartupStatus
import com.self.phonetodo.domain.focus.FocusBook
import com.self.phonetodo.ui.components.AnimatedTodoCheckbox
import com.self.phonetodo.ui.components.CompactTimePill
import com.self.phonetodo.ui.components.SubtaskCheckbox
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.components.TodoMotion
import com.self.phonetodo.ui.components.applePress
import com.self.phonetodo.ui.components.firstLineOpticalOffsets
import com.self.phonetodo.ui.components.TodoPageLayout
import com.self.phonetodo.ui.theme.contrastForegroundOn
import com.self.phonetodo.ui.theme.habitAccentColor
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.reward.LocalAutoPointsEnabled
import kotlinx.coroutines.flow.distinctUntilChanged
import java.time.LocalDate
import java.time.temporal.ChronoUnit

private val WEEKDAY_CN = arrayOf("日", "一", "二", "三", "四", "五", "六")
private val WEEKDAY_MON_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

internal fun FocusBook.showTodayFocusCard(now: Long, privacyPeek: Boolean): Boolean {
    val round = data.latest() ?: return false
    // The card settles expired timers and owns the completion actions while the app is open.
    if (round.endedAt == null) return true
    val completion = finish ?: return false
    return !privacyPeek && completion.id == round.id && now - completion.at < 300_000L
}

internal fun groupAllPendingTodoSections(
    pendingTodos: List<Todo>,
    today: String,
    byId: Map<String, Todo>,
): List<Pair<String, List<Todo>>> {
    val map = LinkedHashMap<String, MutableList<Todo>>()
    val sorted = PlannerEngine.sortPendingTodosForView(pendingTodos, byId)
    val tomorrowKey = PlannerEngine.shiftDayKey(today, 1)
    val weekEndKey = PlannerEngine.shiftDayKey(today, 7)
    val thisMonthPrefix = today.take(7)
    for (task in sorted) {
        val dateStr = PlannerEngine.effectiveTodoDay(task, byId)
        val parsed = PlannerEngine.parseDayKeyOrNull(dateStr)
        val label = when {
            parsed == null || dateStr == null -> "未定日期"
            dateStr < today -> "往日"
            dateStr == today -> "今天 · ${parsed.monthValue}月${parsed.dayOfMonth}日"
            dateStr == tomorrowKey -> "明天 · ${parsed.monthValue}月${parsed.dayOfMonth}日"
            dateStr <= weekEndKey -> "近七日"
            dateStr.startsWith(thisMonthPrefix) -> "本月"
            else -> "更远 · ${dateStr.take(7)}"
        }
        map.getOrPut(label) { mutableListOf() }.add(task)
    }
    return map.entries.map { it.key to it.value.toList() }
}

private fun todoOccursOnDay(task: Todo, dayKey: String, byId: Map<String, Todo>): Boolean {
    return PlannerEngine.effectiveTodoDay(task, byId) == dayKey
}

private fun maskTodoPreview(text: String, keepChars: Int = 4): String {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return ""
    val cps = trimmed.codePoints().toArray()
    if (cps.size <= 2) return trimmed
    val keep = if (cps.size in 3..4) minOf(keepChars, 2) else keepChars
    if (cps.size <= keep) return trimmed
    return String(cps, 0, keep) + "···"
}

@Composable
internal fun TodoScreen(
    data: TodoData,
    onOpenPlans: () -> Unit,
    today: String,
    range: Int,
    onRangeChange: (Int) -> Unit,
    privacyPeek: Boolean = false,
    onPrivacy: () -> Unit = {},
    onPagerProgress: (Float) -> Unit = {},
    bottomPadding: Dp = 108.dp,
    edit: (Todo) -> Unit,
    toggle: (String) -> Unit,
    reschedule: (Todo) -> Unit,
    postponeIds: (Set<String>) -> Unit,
    deleteTodo: (Todo) -> Unit,
    manageHabits: () -> Unit,
    checkHabit: (String, String) -> Unit,
    updateHabitReminder: (Habit, String?) -> Unit,
    showFocusCard: Boolean,
    focusContent: @Composable () -> Unit,
    onAddTodoForDay: (String) -> Unit,
    startupSession: FiveMinuteStartupSession? = null,
    onStartFiveMinute: (String) -> Unit,
    onTickFiveMinute: () -> Unit = {},
    onChooseFiveMinuteFormal: (Boolean) -> Unit = {},
    onStopFiveMinute: () -> Unit = {},
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    var doneExpanded by rememberSaveable { mutableStateOf(false) }
    val activeStartup = startupSession?.takeIf { it.needsStartupCard() }
    var startupNow by remember(activeStartup?.startedAt) { mutableLongStateOf(System.currentTimeMillis()) }

    var weekOffset by rememberSaveable { mutableStateOf(0) }

    val clampedRange = range.coerceIn(0, 2)
    val pagerState = rememberPagerState(initialPage = clampedRange, pageCount = { 3 })
    val todayListState = rememberLazyListState()
    val weekListState = rememberLazyListState()
    val allListState = rememberLazyListState()

    val latestTick by rememberUpdatedState(onTickFiveMinute)
    LaunchedEffect(activeStartup?.todoId, activeStartup?.startedAt, activeStartup?.status) {
        while (activeStartup?.status == FiveMinuteStartupStatus.RUNNING) {
            startupNow = System.currentTimeMillis()
            latestTick()
            kotlinx.coroutines.delay(1000L)
        }
    }

    val latestRange by rememberUpdatedState(clampedRange)
    val latestOnRangeChange by rememberUpdatedState(onRangeChange)
    val latestOnPagerProgress by rememberUpdatedState(onPagerProgress)
    // Report continuous finger-tracking swipe progress directly to top bar segmented pill
    LaunchedEffect(pagerState) {
        snapshotFlow { (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, 2f) }
            .collect { progress -> latestOnPagerProgress(progress) }
    }
    // Sync user swipe -> external range state (immediate currentPage tracking)
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                if (page != latestRange) {
                    latestOnRangeChange(page)
                }
            }
    }

    // Sync external range updates (e.g., deep link to Today, or tapping "所有 N") -> pager
    LaunchedEffect(clampedRange) {
        if (pagerState.currentPage != clampedRange) {
            pagerState.scrollToPage(clampedRange)
        }
    }

    LaunchedEffect(activeStartup?.startedAt) {
        if (activeStartup != null) todayListState.scrollToItem(0)
    }

    val activeTodos = remember(data) { data.activeTodos() }
    val byId = remember(activeTodos) { activeTodos.associateBy { it.id } }
    val planTitles = remember(data) { data.activePlans().associate { it.id to it.title } }
    val todayDate = remember(today) { PlannerEngine.parseDayKey(today) }

    val groupedPending = remember(activeTodos, today) {
        val todayList = mutableListOf<Todo>()
        val allList = mutableListOf<Todo>()
        for (task in activeTodos) {
            if (!task.done) {
                allList.add(task)
                if (PlannerEngine.todoRangeIndex(task, today, byId) == 0) {
                    todayList.add(task)
                }
            }
        }
        listOf(
            PlannerEngine.sortPendingTodosForView(todayList, byId),
            PlannerEngine.sortPendingTodosForView(allList, byId),
        )
    }

    val todayPending = groupedPending[0]
    val allPending = groupedPending[1]

    val viewedWeekKey = remember(today, weekOffset) {
        PlannerEngine.shiftWeekKey(PlannerEngine.weekKeyOfDay(today), weekOffset.toLong())
    }
    val viewedWeekDays = remember(viewedWeekKey) { PlannerEngine.daysOfWeek(viewedWeekKey) }
    val weekTasksByDay = remember(activeTodos, viewedWeekDays, byId) {
        viewedWeekDays.mapIndexed { idx, dk ->
            val tasks = PlannerEngine.sortPendingTodosForView(
                activeTodos.filter { !it.done && todoOccursOnDay(it, dk, byId) },
                byId,
            )
            Triple(dk, WEEKDAY_MON_NAMES[idx], tasks)
        }
    }
    val viewedWeekCount = remember(weekTasksByDay) { weekTasksByDay.sumOf { it.third.size } }

    val overdueTodos = remember(todayPending, todayDate, byId) {
        todayPending.filter { task ->
            val d = PlannerEngine.parseDayKeyOrNull(PlannerEngine.effectiveTodoDay(task, byId))
            d != null && d.isBefore(todayDate)
        }
    }

    val todayCompleted = remember(activeTodos, today, byId) {
        activeTodos
            .filter { PlannerEngine.isCompletedOnDay(it, today, byId) }
            .sortedByDescending { it.doneAt ?: it.updatedAt }
    }

    val allSections = remember(allPending, today, byId) {
        groupAllPendingTodoSections(allPending, today, byId)
    }

    @Composable
    fun CompactUtilityButtons() {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(9.dp),
                color = if (privacyPeek) studio.terracotta.copy(alpha = if (studio.isDark) 0.22f else 0.14f) else studio.surfaceSubtle,
                contentColor = if (privacyPeek) studio.terracotta else colors.onSurfaceVariant,
                border = BorderStroke(0.5.dp, if (privacyPeek) studio.terracotta.copy(alpha = 0.5f) else colors.outlineVariant),
                modifier = Modifier
                    .size(28.dp)
                    .applePress(
                        scaleDown = 0.92f,
                        hapticTick = false,
                        onClick = {
                            TodoHaptics.tick(view)
                            onPrivacy()
                        },
                    ),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (privacyPeek) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = if (privacyPeek) "恢复完整显示" else "防窥简显（只看前4字）",
                        tint = if (privacyPeek) studio.terracotta else colors.onSurfaceVariant,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val pageListState = when (page) {
                0 -> todayListState
                1 -> weekListState
                else -> allListState
            }
            LazyColumn(
                state = pageListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = TodoPageLayout.padding(bottomPadding, top = TodoPageLayout.top),
                verticalArrangement = Arrangement.spacedBy(TodoPageLayout.gap),
            ) {
                if (page == 0) {
                    item(key = "today_compact_bar") {
                        val wd = WEEKDAY_CN[todayDate.dayOfWeek.value % 7]
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${todayDate.monthValue}月${todayDate.dayOfMonth}日 周$wd",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                TodoHaptics.tick(view)
                                onOpenPlans()
                            }) { Text("规划") }
                            CompactUtilityButtons()
                        }
                    }

                    if (showFocusCard) {
                        item(key = "focus_card") { focusContent() }
                    }

                    activeStartup?.let { session ->
                        item(key = "five_minute_startup:${session.todoId}:${session.startedAt}") {
                            val title = byId[session.todoId]?.text.orEmpty()
                            FiveMinuteStartupCard(
                                session = session,
                                now = startupNow,
                                todoTitle = if (privacyPeek) maskTodoPreview(title) else title,
                                onEnterFormalFocus = { onChooseFiveMinuteFormal(true) },
                                onFinishOnly = { onChooseFiveMinuteFormal(false) },
                                onStop = onStopFiveMinute,
                            )
                        }
                    }

                    if (overdueTodos.isNotEmpty()) {
                        item(key = "overdue_banner") {
                            OverdueBanner(
                                count = overdueTodos.size,
                                onPostponeAll = {
                                    TodoHaptics.confirm(view)
                                    postponeIds(overdueTodos.map { it.id }.toSet())
                                },
                            )
                        }
                    }

                    item(key = "today_todos_card") {
                        if (todayPending.isEmpty()) {
                            EmptyTodoCard(
                                doneCount = todayCompleted.size,
                                allCount = allPending.size,
                                onGoAll = {
                                    onRangeChange(2)
                                },
                            )
                        } else {
                            TodoGroupPaperCard(
                                tasks = todayPending,
                                byId = byId,
                                planTitles = planTitles,
                                todayKey = today,
                                todayDate = todayDate,
                                range = 0,
                                privacyPeek = privacyPeek,
                                onStartFiveMinute = onStartFiveMinute.takeUnless { privacyPeek || showFocusCard || activeStartup != null },
                                onEdit = edit,
                                onToggle = toggle,
                                onReschedule = reschedule,
                                onDelete = null,
                            )
                        }
                    }

                    if (todayCompleted.isNotEmpty()) {
                        item(key = "today_completed") {
                            CollapsibleCompletedCard(
                                completed = todayCompleted,
                                expanded = doneExpanded,
                                onToggleExpand = {
                                    TodoHaptics.tick(view)
                                    doneExpanded = !doneExpanded
                                },
                                byId = byId,
                                planTitles = planTitles,
                                todayKey = today,
                                todayDate = todayDate,
                                privacyPeek = privacyPeek,
                                onEdit = edit,
                                onToggle = toggle,
                                onReschedule = reschedule,
                            )
                        }
                    }

                    item(key = "habits_section") {
                        val summary = remember(data.habits, today) {
                            PlannerEngine.habitDaySummary(data.activeHabits(), today)
                        }
                        DailyHabitsCard(
                            habits = summary.scheduled,
                            completedCount = summary.completedCount,
                            totalCount = summary.totalCount,
                            todayKey = today,
                            privacyPeek = privacyPeek,
                            onManageHabits = manageHabits,
                            onToggleHabit = checkHabit,
                            onUpdateHabitReminder = updateHabitReminder,
                        )
                    }
                } else if (page == 1) {
                    // Week Switcher Card: 上一周 / 本周 / 下一周
                    item(key = "week_switcher_bar") {
                        val monDate = PlannerEngine.parseDayKey(viewedWeekDays.first())
                        val sunDate = PlannerEngine.parseDayKey(viewedWeekDays.last())
                        val weekTitle = when {
                            weekOffset == 0 -> "本周"
                            weekOffset == 1 -> "下周"
                            weekOffset == -1 -> "上周"
                            weekOffset > 1 -> "${weekOffset}周后"
                            else -> "${-weekOffset}周前"
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.surface,
                            border = BorderStroke(0.5.dp, colors.outlineVariant),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                IconButton(
                                    onClick = { TodoHaptics.tick(view); weekOffset -= 1 },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(Icons.Rounded.ChevronLeft, contentDescription = "上一周", tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                }
                                Row(
                                    modifier = Modifier.weight(1f),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "$weekTitle · ${monDate.monthValue}/${monDate.dayOfMonth}–${sunDate.monthValue}/${sunDate.dayOfMonth}",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onSurface,
                                    )
                                    if (weekOffset != 0) {
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "回本周",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = studio.terracotta,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable { TodoHaptics.tick(view); weekOffset = 0 }
                                                .padding(horizontal = 4.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { TodoHaptics.tick(view); weekOffset += 1 },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(Icons.Rounded.ChevronRight, contentDescription = "下一周", tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                }
                                CompactUtilityButtons()
                            }
                        }
                    }

                    // The header and its rows share one clipped surface, including empty days.
                    weekTasksByDay.forEach { (dk, wdName, dayTasks) ->
                        item(key = "week_day_$dk") {
                            val d = PlannerEngine.parseDayKey(dk)
                            val isTodayDay = dk == today
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = colors.surface,
                                contentColor = colors.onSurface,
                                border = BorderStroke(
                                    0.5.dp,
                                    if (isTodayDay) studio.terracotta.copy(alpha = 0.45f) else colors.outlineVariant,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                if (dayTasks.isEmpty()) {
                                    // Compact single-line row for empty days
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 13.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    ) {
                                        Text(
                                            text = wdName,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isTodayDay) studio.terracotta else colors.onSurface,
                                        )
                                        Text(
                                            text = "${d.monthValue}/${d.dayOfMonth}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.onSurfaceVariant,
                                        )
                                        if (isTodayDay) {
                                            Surface(shape = RoundedCornerShape(999.dp), color = studio.terracotta) {
                                                Text(
                                                    text = "今天",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.onPrimary,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                                )
                                            }
                                        }
                                        Text(
                                            text = "暂无安排",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.onSurfaceVariant.copy(alpha = 0.6f),
                                            modifier = Modifier.weight(1f),
                                        )
                                        IconButton(
                                            onClick = {
                                                TodoHaptics.tap(view)
                                                onAddTodoForDay(dk)
                                            },
                                            modifier = Modifier.size(28.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Add,
                                                contentDescription = "在${wdName}添加待办",
                                                tint = colors.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                } else {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 13.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                                        ) {
                                            Text(
                                                text = wdName,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (isTodayDay) studio.terracotta else colors.onSurface,
                                            )
                                            Text(
                                                text = "${d.monthValue}/${d.dayOfMonth}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.onSurfaceVariant,
                                            )
                                            if (isTodayDay) {
                                                Surface(shape = RoundedCornerShape(999.dp), color = studio.terracotta) {
                                                    Text(
                                                        text = "今天",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = colors.onPrimary,
                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.weight(1f))
                                            Text(
                                                text = "${dayTasks.size} 项",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.onSurfaceVariant,
                                            )
                                            IconButton(
                                                onClick = {
                                                    TodoHaptics.tap(view)
                                                    onAddTodoForDay(dk)
                                                },
                                                modifier = Modifier.size(28.dp),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Add,
                                                    contentDescription = "在${wdName}添加待办",
                                                    tint = colors.onSurfaceVariant,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        }

                                        TodoGroupPaperCard(
                                            tasks = dayTasks,
                                            sectionLabel = null,
                                            byId = byId,
                                            planTitles = planTitles,
                                            todayKey = today,
                                            todayDate = todayDate,
                                            range = 1,
                                            privacyPeek = privacyPeek,
                                            embedded = true,
                                            onEdit = edit,
                                            onToggle = toggle,
                                            onReschedule = reschedule,
                                            onDelete = deleteTodo,
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    item(key = "all_compact_bar") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "所有待办 · ${allPending.size} 项",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            CompactUtilityButtons()
                        }
                    }
                    if (allSections.isEmpty()) {
                        item(key = "range_empty_all") {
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
                                        .padding(horizontal = 20.dp, vertical = 24.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = "暂无待办",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onSurface,
                                    )
                                    Text(
                                        text = "点击上方「+」即可快速安排新任务。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    } else {
                        allSections.forEach { (sectionLabel, sectionTasks) ->
                            item(key = "sec_all_$sectionLabel") {
                                TodoGroupPaperCard(
                                    tasks = sectionTasks,
                                    sectionLabel = sectionLabel,
                                    byId = byId,
                                    planTitles = planTitles,
                                    todayKey = today,
                                    todayDate = todayDate,
                                    range = 1,
                                    privacyPeek = privacyPeek,
                                    onEdit = edit,
                                    onToggle = toggle,
                                    onReschedule = reschedule,
                                    onDelete = deleteTodo,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OverdueBanner(
    count: Int,
    onPostponeAll: () -> Unit,
) {
    val studio = MaterialTheme.studioColors
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = studio.danger.copy(alpha = if (studio.isDark) 0.16f else 0.08f),
        contentColor = studio.danger,
        border = BorderStroke(0.5.dp, studio.danger.copy(alpha = 0.28f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = studio.danger,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "$count 项往日待办待顺延",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = studio.danger,
                modifier = Modifier.weight(1f),
            )
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colors.surface,
                contentColor = studio.danger,
                border = BorderStroke(0.5.dp, studio.danger.copy(alpha = 0.35f)),
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onPostponeAll),
            ) {
                Text(
                    text = "顺延今日",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = studio.danger,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun EmptyTodoCard(
    doneCount: Int,
    allCount: Int,
    onGoAll: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(0.5.dp, colors.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (doneCount > 0) studio.success.copy(alpha = 0.14f) else studio.surfaceSubtle,
                modifier = Modifier.size(38.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (doneCount > 0) Icons.Rounded.Check else Icons.Rounded.CalendarMonth,
                        contentDescription = null,
                        tint = if (doneCount > 0) studio.success else colors.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (doneCount > 0) "今日待办已清空" else "今日暂无待办",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
                if (doneCount > 0) {
                    Text(
                        text = "已完成 $doneCount 项",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            if (allCount > 0) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = studio.surfaceSubtle,
                    contentColor = colors.onSurface,
                    border = BorderStroke(0.5.dp, colors.outlineVariant),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onGoAll),
                ) {
                    Text(
                        text = "所有 $allCount",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TodoGroupPaperCard(
    tasks: List<Todo>,
    sectionLabel: String? = null,
    byId: Map<String, Todo>,
    planTitles: Map<String, String>,
    todayKey: String,
    todayDate: LocalDate,
    range: Int,
    privacyPeek: Boolean = false,
    embedded: Boolean = false,
    onEdit: (Todo) -> Unit,
    onToggle: (String) -> Unit,
    onReschedule: (Todo) -> Unit,
    onDelete: ((Todo) -> Unit)?,
    onStartFiveMinute: ((String) -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val inScopeIds = remember(tasks) { tasks.map { it.id }.toSet() }
    val childrenByParent = remember(tasks, inScopeIds) {
        val map = LinkedHashMap<String, MutableList<Todo>>()
        for (t in tasks) {
            val pid = t.parentId
            if (pid != null && pid in inScopeIds) {
                map.getOrPut(pid) { mutableListOf() }.add(t)
            }
        }
        map
    }
    val topItems = remember(tasks, inScopeIds) {
        tasks.filter { t -> t.parentId == null || t.parentId !in inScopeIds }
    }

    @Composable
    fun RowsContent() {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (sectionLabel != null) {
                Text(
                    "$sectionLabel · ${tasks.size}",
                    modifier = Modifier.padding(start = 14.dp, top = 10.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant,
                )
            }
            topItems.forEachIndexed { idx, task ->
                key(task.id) {
                    if (idx > 0) {
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = colors.outlineVariant,
                            modifier = Modifier.padding(start = 52.dp, end = 14.dp),
                        )
                    }
                    val children = childrenByParent[task.id].orEmpty()
                    val surfacedParentTitle = task.parentId?.takeIf { it !in inScopeIds }?.let { byId[it]?.text }
                    TodoPaperRow(
                        task = task,
                        isSubtaskRow = false,
                        surfacedParentTitle = surfacedParentTitle,
                        effectiveDay = PlannerEngine.effectiveTodoDay(task, byId),
                        planTitle = task.planId?.let { planTitles[it] },
                        todayKey = todayKey,
                        todayDate = todayDate,
                        range = range,
                        privacyPeek = privacyPeek,
                        onEdit = { onEdit(task) },
                        onToggle = { onToggle(task.id) },
                        onReschedule = { onReschedule(task) },
                        onDelete = onDelete?.let { cb -> { cb(task) } },
                        onStartFiveMinute = onStartFiveMinute,
                    )
                    children.forEach { child ->
                        key(child.id) {
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = colors.outlineVariant.copy(alpha = 0.75f),
                                modifier = Modifier.padding(start = 70.dp, end = 14.dp),
                            )
                            TodoPaperRow(
                                task = child,
                                isSubtaskRow = true,
                                surfacedParentTitle = null,
                                effectiveDay = PlannerEngine.effectiveTodoDay(child, byId),
                                planTitle = null,
                                todayKey = todayKey,
                                todayDate = todayDate,
                                range = range,
                                privacyPeek = privacyPeek,
                                onEdit = { onEdit(child) },
                                onToggle = { onToggle(child.id) },
                                onReschedule = { onReschedule(child) },
                                onDelete = onDelete?.let { cb -> { cb(child) } },
                                onStartFiveMinute = onStartFiveMinute,
                            )
                        }
                    }
                }
            }
        }
    }

    if (embedded) {
        RowsContent()
    } else {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.surface,
            contentColor = colors.onSurface,
            border = BorderStroke(0.5.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            RowsContent()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TodoPaperRow(
    task: Todo,
    isSubtaskRow: Boolean,
    surfacedParentTitle: String?,
    effectiveDay: String?,
    planTitle: String?,
    todayKey: String,
    todayDate: LocalDate,
    range: Int,
    privacyPeek: Boolean = false,
    onEdit: () -> Unit,
    onToggle: () -> Unit,
    onReschedule: () -> Unit,
    onDelete: (() -> Unit)?,
    onStartFiveMinute: ((String) -> Unit)? = null,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val titleStyle = if (isSubtaskRow) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge
    val checkboxSize = if (isSubtaskRow) 36.dp else 40.dp
    val (boxTop, textTop) = firstLineOpticalOffsets(titleStyle.lineHeight, checkboxSize, minTextTopPadding = 8.dp)
    val textBottom = maxOf(textTop, 10.dp)

    val effectiveLocalDate = remember(effectiveDay) { PlannerEngine.parseDayKeyOrNull(effectiveDay) }
    val isOverdueDay = !task.done && effectiveLocalDate != null && effectiveLocalDate.isBefore(todayDate)
    val overdueText = remember(isOverdueDay, effectiveLocalDate, todayDate) {
        if (!isOverdueDay) null
        else {
            val days = ChronoUnit.DAYS.between(effectiveLocalDate, todayDate)
            when {
                days == 1L -> "昨天"
                days in 2L..7L -> "${days}天前"
                else -> "${effectiveLocalDate.monthValue}/${effectiveLocalDate.dayOfMonth}"
            }
        }
    }

    val reminderInfo = remember(task.reminder, effectiveDay, todayKey, range) {
        task.reminder?.compactTime(todayDate, includeToday = range != 0 || (effectiveDay != null && effectiveDay != todayKey))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit)
            .padding(
                start = if (isSubtaskRow) 30.dp else 8.dp,
                end = 10.dp,
                top = 2.dp,
                bottom = 2.dp,
            ),
        verticalAlignment = Alignment.Top,
    ) {
        if (isSubtaskRow) {
            SubtaskCheckbox(
                checked = task.done,
                onToggle = onToggle,
                modifier = Modifier.padding(top = boxTop),
            )
        } else {
            AnimatedTodoCheckbox(
                checked = task.done,
                checkedFillColor = studio.success,
                checkmarkColor = contrastForegroundOn(studio.success),
                uncheckedBorderColor = if (isOverdueDay) studio.danger else colors.outline,
                onToggle = onToggle,
                modifier = Modifier.padding(top = boxTop),
            )
        }

        Spacer(Modifier.width(4.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(top = textTop, bottom = textBottom),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            val displayTaskText = if (privacyPeek) maskTodoPreview(task.text) else task.text
            CompletionTitle(
                text = displayTaskText,
                style = titleStyle,
                color = if (task.done) colors.onSurfaceVariant.copy(alpha = 0.60f) else colors.onSurface,
                done = task.done,
            )

            if (!surfacedParentTitle.isNullOrBlank()) {
                val displayParent = if (privacyPeek) maskTodoPreview(surfacedParentTitle) else surfacedParentTitle
                Text(
                    text = "隶属于：$displayParent",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            val visiblePlanTitle = if (privacyPeek) null else planTitle
            val showTaskPoints = LocalAutoPointsEnabled.current && task.rewardPoints != 0
            val hasMeta = overdueText != null ||
                reminderInfo != null ||
                showTaskPoints ||
                !visiblePlanTitle.isNullOrBlank()

            if (hasMeta) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (overdueText != null) {
                        MetaPill(
                            text = overdueText,
                            fgColor = studio.danger,
                            bgColor = studio.danger.copy(alpha = if (studio.isDark) 0.18f else 0.10f),
                            onClick = onReschedule,
                        )
                    }
                    if (reminderInfo != null) {
                        ReminderBadge(task, reminderInfo, onClick = onReschedule)
                    }
                    if (showTaskPoints) {
                        val pos = task.rewardPoints > 0
                        val accent = if (pos) studio.success else studio.danger
                        MetaPill(
                            text = (if (pos) "+" else "") + "${task.rewardPoints} 分",
                            fgColor = accent,
                            bgColor = accent.copy(alpha = if (studio.isDark) 0.18f else 0.10f),
                        )
                    }
                    if (!visiblePlanTitle.isNullOrBlank()) {
                        MetaPill(
                            text = visiblePlanTitle,
                            fgColor = colors.onSurfaceVariant,
                            bgColor = studio.surfaceSubtle,
                        )
                    }
                }
            }
        }

        if (!task.done) {
            Row(
                modifier = Modifier.padding(top = (textTop - 4.dp).coerceAtLeast(2.dp)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (onStartFiveMinute != null) {
                    IconButton(
                        onClick = { TodoHaptics.confirm(view); onStartFiveMinute(task.id) },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            Icons.Rounded.PlayArrow,
                            contentDescription = "开始 5 分钟专注",
                            tint = colors.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (reminderInfo == null) {
                    IconButton(
                        onClick = onReschedule,
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CalendarMonth,
                            contentDescription = "安排日期",
                            tint = colors.onSurfaceVariant.copy(alpha = 0.72f),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                if (onDelete != null) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "删除待办",
                            tint = colors.onSurfaceVariant.copy(alpha = 0.72f),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetaPill(
    text: String,
    fgColor: androidx.compose.ui.graphics.Color,
    bgColor: androidx.compose.ui.graphics.Color,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: (() -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bgColor,
        contentColor = fgColor,
        modifier = if (onClick != null) {
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .clickable(onClick = onClick)
        } else {
            Modifier
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = fgColor,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = fgColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CollapsibleCompletedCard(
    completed: List<Todo>,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    byId: Map<String, Todo>,
    planTitles: Map<String, String>,
    todayKey: String,
    todayDate: LocalDate,
    privacyPeek: Boolean = false,
    onEdit: (Todo) -> Unit,
    onToggle: (String) -> Unit,
    onReschedule: (Todo) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = TodoMotion.SpringSnappy,
        label = "completedChevron",
    )

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = studio.surfaceSubtle,
        contentColor = colors.onSurface,
        border = BorderStroke(0.5.dp, colors.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = if (expanded) "收起今日已完成" else "展开今日已完成",
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = chevronRot },
                )
                Text(
                    text = "今日已完成",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurfaceVariant,
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.surface,
                    contentColor = colors.onSurfaceVariant,
                ) {
                    Text(
                        text = "${completed.size}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
                    completed.forEachIndexed { idx, task ->
                        key(task.id) {
                            if (idx > 0) {
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = colors.outlineVariant,
                                    modifier = Modifier.padding(start = 52.dp, end = 14.dp),
                                )
                            }
                            TodoPaperRow(
                                task = task,
                                isSubtaskRow = false,
                                surfacedParentTitle = task.parentId?.let { byId[it]?.text },
                                effectiveDay = PlannerEngine.effectiveTodoDay(task, byId),
                                planTitle = task.planId?.let { planTitles[it] },
                                todayKey = todayKey,
                                todayDate = todayDate,
                                range = 0,
                                privacyPeek = privacyPeek,
                                onEdit = { onEdit(task) },
                                onToggle = { onToggle(task.id) },
                                onReschedule = { onReschedule(task) },
                                onDelete = null,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DailyHabitsCard(
    habits: List<Habit>,
    completedCount: Int,
    totalCount: Int,
    todayKey: String,
    privacyPeek: Boolean,
    onManageHabits: () -> Unit,
    onToggleHabit: (String, String) -> Unit,
    onUpdateHabitReminder: (Habit, String?) -> Unit,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val (boxTop, textTop) = firstLineOpticalOffsets(MaterialTheme.typography.bodyLarge.lineHeight, 40.dp, minTextTopPadding = 8.dp)
    val textBottom = maxOf(textTop, 10.dp)
    var expanded by rememberSaveable(todayKey) { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = TodoMotion.SpringSnappy,
        label = "habitChevron",
    )

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(studio.surfaceSubtle)
                .clickable {
                    TodoHaptics.tick(view)
                    expanded = !expanded
                }
                .padding(start = 14.dp, end = 8.dp, top = 11.dp, bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = if (expanded) "收起每日习惯" else "展开每日习惯",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = chevronRotation },
            )
            Text(
                text = "每日习惯",
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurfaceVariant,
            )
            if (totalCount > 0) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (completedCount == totalCount) {
                        studio.success.copy(alpha = if (studio.isDark) 0.20f else 0.12f)
                    } else {
                        studio.surfaceSubtle
                    },
                ) {
                    Text(
                        text = "$completedCount/$totalCount",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (completedCount == totalCount) studio.success else colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (expanded) {
                Text(
                    text = "管理",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.primary,
                    modifier = Modifier.clickable { onManageHabits() }.padding(horizontal = 8.dp),
                )
            }
        }

        if (!expanded) return@Column
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.surface,
            contentColor = colors.onSurface,
            border = BorderStroke(0.5.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (habits.isEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onManageHabits() }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "暂无习惯",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    habits.forEachIndexed { idx, habit ->
                        key(habit.id, todayKey) {
                            if (idx > 0) {
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = colors.outlineVariant,
                                    modifier = Modifier.padding(start = 52.dp, end = 14.dp),
                                )
                            }
                            val checked = PlannerEngine.isHabitDoneOnDay(habit, todayKey)
                            val accent = habitAccentColor(habit.color, studio.isDark, colors.primary)
                            val streak = remember(habit, todayKey) { PlannerEngine.habitStreak(habit, todayKey) }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (!checked) TodoHaptics.confirm(view) else TodoHaptics.tick(view)
                                        onToggleHabit(habit.id, todayKey)
                                    }
                                    .padding(start = 8.dp, end = 12.dp, top = 2.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                AnimatedTodoCheckbox(
                                    checked = checked,
                                    checkedFillColor = accent,
                                    checkmarkColor = contrastForegroundOn(accent),
                                    uncheckedBorderColor = accent.copy(alpha = 0.72f),
                                    onToggle = { onToggleHabit(habit.id, todayKey) },
                                    modifier = Modifier.padding(top = boxTop),
                                )
                                Spacer(Modifier.width(4.dp))
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(top = textTop, bottom = textBottom),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    CompletionTitle(
                                        text = if (privacyPeek) maskTodoPreview(habit.name) else habit.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = if (checked) colors.onSurfaceVariant.copy(alpha = 0.60f) else colors.onSurface,
                                        done = checked,
                                    )
                                    val showHabitPoints = LocalAutoPointsEnabled.current && habit.rewardPoints != 0
                                    val hasBadges = streak > 0 || showHabitPoints || habit.frequencyKind == com.self.phonetodo.model.HabitFrequencyKind.WEEKLY_COUNT
                                    if (hasBadges) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            if (habit.frequencyKind == com.self.phonetodo.model.HabitFrequencyKind.WEEKLY_COUNT) {
                                                val chip = PlannerEngine.habitStatusChip(habit, todayKey)
                                                MetaPill(
                                                    text = chip.text,
                                                    fgColor = if (chip.met) studio.success else colors.onSurfaceVariant,
                                                    bgColor = if (chip.met) studio.success.copy(alpha = 0.14f) else studio.surfaceSubtle,
                                                )
                                            } else if (streak > 0) {
                                                MetaPill(
                                                    text = "连打 ${streak}天",
                                                    fgColor = studio.terracotta,
                                                    bgColor = studio.terracotta.copy(alpha = if (studio.isDark) 0.18f else 0.10f),
                                                    leadingIcon = Icons.Rounded.LocalFireDepartment,
                                                )
                                            }
                                            if (showHabitPoints) {
                                                val pos = habit.rewardPoints > 0
                                                val ptColor = if (pos) studio.success else studio.danger
                                                MetaPill(
                                                    text = (if (pos) "+" else "") + "${habit.rewardPoints} 分",
                                                    fgColor = ptColor,
                                                    bgColor = ptColor.copy(alpha = if (studio.isDark) 0.18f else 0.10f),
                                                )
                                            }
                                        }
                                    }
                                }
                                Box(modifier = Modifier.padding(top = (textTop - 3.dp).coerceAtLeast(4.dp))) {
                                    CompactTimePill(
                                        value = habit.reminderTime,
                                        onChange = { next -> onUpdateHabitReminder(habit, next) },
                                        emptyLabel = "设提醒",
                                        dialogTitle = if (privacyPeek) "打卡提醒" else "${habit.name} 提醒时间",
                                        defaultHour = 9,
                                        defaultMinute = 0,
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
