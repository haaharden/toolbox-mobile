package com.self.phonetodo.ui.todo

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Stop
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.self.phonetodo.domain.FocusClock
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.ReminderCalculator
import com.self.phonetodo.model.AppSettings
import com.self.phonetodo.model.FocusTracker
import com.self.phonetodo.model.Habit
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.RewardRule
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.ui.components.AnimatedTodoCheckbox
import com.self.phonetodo.ui.components.CompactTimePill
import com.self.phonetodo.ui.components.PointsField
import com.self.phonetodo.ui.components.StudioSlidingSegmentedBar
import com.self.phonetodo.ui.components.SubtaskCheckbox
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.components.TodoMotion
import com.self.phonetodo.ui.components.applePress
import com.self.phonetodo.ui.components.firstLineOpticalOffsets
import com.self.phonetodo.ui.components.parsePointsInput
import com.self.phonetodo.ui.components.TodoPageLayout
import com.self.phonetodo.ui.reward.ManualRewardDialog
import com.self.phonetodo.ui.reward.QuickScoreSection
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.contrastForegroundOn
import com.self.phonetodo.ui.theme.habitAccentColor
import com.self.phonetodo.ui.theme.studioColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val WEEKDAY_CN = arrayOf("日", "一", "二", "三", "四", "五", "六")

@Composable
internal fun TodoScreen(
    data: TodoData,
    rewardData: RewardData,
    settings: AppSettings,
    today: String,
    range: Int,
    onRangeChange: (Int) -> Unit,
    bottomPadding: Dp = 108.dp,
    edit: (Todo) -> Unit,
    toggle: (String) -> Unit,
    reschedule: (Todo) -> Unit,
    postponeIds: (Set<String>) -> Unit,
    deleteTodo: (Todo) -> Unit,
    manageHabits: () -> Unit,
    checkHabit: (String, String) -> Unit,
    updateHabitReminder: (Habit, String?) -> Unit,
    toggleFocus: (stoppedSeconds: Long?) -> Unit,
    setRate: (Int) -> Unit,
    onAddCustomEntry: (String, Int, String) -> Unit,
    onTriggerManualRule: (RewardRule) -> Unit,
    onOpenRewards: () -> Unit,
    selectDay: (String) -> Unit,
    onAddTodo: () -> Unit = {},
) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var showManualEntry by rememberSaveable { mutableStateOf(false) }
    var doneExpanded by rememberSaveable { mutableStateOf(false) }

    val clampedRange = range.coerceIn(0, 2)
    val pagerState = rememberPagerState(initialPage = clampedRange, pageCount = { 3 })
    val todayListState = rememberLazyListState()
    val weekListState = rememberLazyListState()
    val futureListState = rememberLazyListState()

    // Sync user swipe -> external range state
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                if (page != clampedRange) {
                    onRangeChange(page)
                }
            }
    }

    // Sync external range updates (e.g., deep link to Today, or tapping "本周 N") -> pager
    LaunchedEffect(clampedRange) {
        if (pagerState.currentPage != clampedRange && !pagerState.isScrollInProgress) {
            pagerState.animateScrollToPage(clampedRange)
        }
    }

    LaunchedEffect(pagerState.currentPage, today) {
        selectDay(PlannerEngine.shiftDayKey(today, listOf(0L, 1L, 15L)[pagerState.currentPage.coerceIn(0, 2)]))
    }

    val activeTodos = remember(data) { data.activeTodos() }
    val byId = remember(activeTodos) { activeTodos.associateBy { it.id } }
    val planTitles = remember(data) { data.activePlans().associate { it.id to it.title } }
    val todayDate = remember(today) { PlannerEngine.parseDayKey(today) }

    val groupedPending = remember(activeTodos, today) {
        val buckets = Array(3) { mutableListOf<Todo>() }
        for (task in activeTodos) {
            if (!task.done) {
                val idx = PlannerEngine.todoRangeIndex(task, today, byId)
                buckets[idx].add(task)
            }
        }
        buckets.map { list ->
            PlannerEngine.sortPendingTodosForView(list, byId)
        }
    }

    val todayPending = groupedPending[0]
    val weekPending = groupedPending[1]
    val futurePending = groupedPending[2]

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

    fun buildSectionsForRange(targetRange: Int, source: List<Todo>): List<Pair<String, List<Todo>>> {
        val map = LinkedHashMap<String, MutableList<Todo>>()
        val sorted = PlannerEngine.sortPendingTodosForView(source, byId)
        val tomorrowKey = PlannerEngine.shiftDayKey(today, 1)
        val thisMonthPrefix = today.take(7)
        for (task in sorted) {
            val dateStr = PlannerEngine.effectiveTodoDay(task, byId)
            val parsed = PlannerEngine.parseDayKeyOrNull(dateStr)
            val label = when {
                parsed == null || dateStr == null -> "未定日期"
                targetRange == 1 -> if (dateStr == tomorrowKey) {
                    "明天 · ${parsed.monthValue}月${parsed.dayOfMonth}日"
                } else {
                    "周${WEEKDAY_CN[ReminderCalculator.toDeskWeekday(parsed.dayOfWeek)]} · ${parsed.monthValue}月${parsed.dayOfMonth}日"
                }
                else -> if (dateStr.startsWith(thisMonthPrefix)) {
                    "本月"
                } else {
                    "更远 · ${dateStr.take(7)}"
                }
            }
            map.getOrPut(label) { mutableListOf() }.add(task)
        }
        return map.entries.map { it.key to it.value.toList() }
    }

    val weekSections = remember(weekPending, today, todayDate, byId) {
        buildSectionsForRange(1, weekPending)
    }
    val futureSections = remember(futurePending, today, todayDate, byId) {
        buildSectionsForRange(2, futurePending)
    }

    val scheduledHabits = remember(data, today) {
        data.activeHabits()
            .filter { PlannerEngine.isHabitScheduledOnDay(it, today) }
            .sortedWith(compareBy<Habit> { it.sortOrder ?: Int.MAX_VALUE }.thenBy { it.createdAt })
    }
    val habitSummary = remember(scheduledHabits, today) {
        PlannerEngine.habitDaySummary(scheduledHabits, today)
    }

    val liveSegmentProgress = (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, 2f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp).padding(top = TodoPageLayout.top)
                .height(TodoPageLayout.toolbarHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StudioSlidingSegmentedBar(
                progress = liveSegmentProgress,
                tabs = listOf(
                    "今日" to todayPending.size,
                    "本周" to weekPending.size,
                    "未来" to futurePending.size,
                ),
                onSelectTab = { idx ->
                    TodoHaptics.tick(view)
                    onRangeChange(idx)
                    scope.launch { pagerState.animateScrollToPage(idx) }
                },
                modifier = Modifier.weight(1f),
            )

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colors.primary,
                contentColor = colors.onPrimary,
                shadowElevation = 0.dp,
                modifier = Modifier
                    .size(42.dp)
                    .applePress(
                        scaleDown = 0.92f,
                        hapticTick = false,
                        onClick = {
                            TodoHaptics.confirm(view)
                            onAddTodo()
                        },
                    ),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "新建待办",
                        tint = colors.onPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val pageListState = when (page) {
                0 -> todayListState
                1 -> weekListState
                else -> futureListState
            }
            LazyColumn(
                state = pageListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = TodoPageLayout.padding(bottomPadding, top = TodoPageLayout.gap),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (page == 0) {
                    item(key = "focus_card") {
                        FocusControlCard(
                            tracker = settings.focusTracker,
                            onToggle = toggleFocus,
                            onSetRate = setRate,
                        )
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
                                weekCount = weekPending.size,
                                onGoWeek = {
                                    onRangeChange(1)
                                    scope.launch { pagerState.animateScrollToPage(1) }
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
                                onEdit = edit,
                                onToggle = toggle,
                                onReschedule = reschedule,
                                onMoveToToday = null,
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
                                onEdit = edit,
                                onToggle = toggle,
                                onReschedule = reschedule,
                            )
                        }
                    }

                    // Daily Habits section
                    item(key = "habits_section") {
                        DailyHabitsCard(
                            habits = scheduledHabits,
                            completedCount = habitSummary.completedCount,
                            totalCount = habitSummary.totalCount,
                            todayKey = today,
                            onManageHabits = manageHabits,
                            onToggleHabit = checkHabit,
                            onUpdateHabitReminder = updateHabitReminder,
                        )
                    }
                    item(key = "quick_score") {
                        QuickScoreSection(
                            data = rewardData,
                            today = today,
                            onManual = { showManualEntry = true },
                            onTrigger = onTriggerManualRule,
                            onOpenRewards = onOpenRewards,
                        )
                    }
                } else {
                    val pageSections = if (page == 1) weekSections else futureSections
                    if (pageSections.isEmpty()) {
                        item(key = "range_empty_$page") {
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
                                        text = if (page == 1) "本周暂无待办安排" else "未来暂无待办安排",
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
                        pageSections.forEach { (sectionLabel, sectionTasks) ->
                            item(key = "sec_${page}_$sectionLabel") {
                                TodoGroupPaperCard(
                                    tasks = sectionTasks,
                                    sectionLabel = sectionLabel,
                                    byId = byId,
                                    planTitles = planTitles,
                                    todayKey = today,
                                    todayDate = todayDate,
                                    range = page,
                                    onEdit = edit,
                                    onToggle = toggle,
                                    onReschedule = reschedule,
                                    onMoveToToday = { task, childIds ->
                                        TodoHaptics.confirm(view)
                                        postponeIds(setOf(task.id) + childIds)
                                    },
                                    onDelete = deleteTodo,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    if (showManualEntry) {
        ManualRewardDialog(onAddCustomEntry, onDismiss = { showManualEntry = false })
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
    weekCount: Int,
    onGoWeek: () -> Unit,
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
                Text(
                    text = if (doneCount > 0) {
                        "已完成 $doneCount 项，点上方 + 随时补充"
                    } else {
                        "点上方 + 记一件，或右滑从本周安排里挑几项"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            if (weekCount > 0) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = studio.surfaceSubtle,
                    contentColor = colors.onSurface,
                    border = BorderStroke(0.5.dp, colors.outlineVariant),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onGoWeek),
                ) {
                    Text(
                        text = "本周 $weekCount",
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
    onEdit: (Todo) -> Unit,
    onToggle: (String) -> Unit,
    onReschedule: (Todo) -> Unit,
    onMoveToToday: ((Todo, List<String>) -> Unit)?,
    onDelete: ((Todo) -> Unit)?,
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

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(0.5.dp, colors.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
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
                    onEdit = { onEdit(task) },
                    onToggle = { onToggle(task.id) },
                    onReschedule = { onReschedule(task) },
                    onMoveToToday = onMoveToToday?.let { cb ->
                        { cb(task, children.filter { !it.done }.map { it.id }) }
                    },
                    onDelete = onDelete?.let { cb -> { cb(task) } },
                )
                children.forEach { child ->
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
                        onEdit = { onEdit(child) },
                        onToggle = { onToggle(child.id) },
                        onReschedule = { onReschedule(child) },
                        onMoveToToday = onMoveToToday?.let { cb -> { cb(child, emptyList()) } },
                        onDelete = onDelete?.let { cb -> { cb(child) } },
                    )
                }
            }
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
    onEdit: () -> Unit,
    onToggle: () -> Unit,
    onReschedule: () -> Unit,
    onMoveToToday: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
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

    val reminderInfo = remember(task.reminder, effectiveDay, todayKey, range, task.done) {
        val rem = task.reminder ?: return@remember null
        val epoch = ReminderCalculator.displayEpochMsOrNull(rem) ?: return@remember null
        val zdt = Instant.ofEpochMilli(epoch).atZone(ZoneId.systemDefault())
        val remDate = zdt.toLocalDate()
        val remDayKey = remDate.toString()
        val showDate = range != 0 || remDayKey != todayKey || (effectiveDay != null && remDayKey != effectiveDay)
        val timeText = zdt.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))
        val text = if (!showDate) {
            timeText
        } else {
            val dayPrefix = when (remDate) {
                todayDate -> "今天"
                todayDate.plusDays(1) -> "明天"
                todayDate.minusDays(1) -> "昨天"
                else -> "${remDate.monthValue}/${remDate.dayOfMonth}"
            }
            "$dayPrefix $timeText"
        }
        val overdue = !task.done && ReminderCalculator.isFiredOrOverdue(rem)
        text to overdue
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
            Text(
                text = task.text,
                style = titleStyle,
                color = if (task.done) colors.onSurfaceVariant.copy(alpha = 0.60f) else colors.onSurface,
                textDecoration = if (task.done) TextDecoration.LineThrough else TextDecoration.None,
            )

            if (!surfacedParentTitle.isNullOrBlank()) {
                Text(
                    text = "隶属于：$surfacedParentTitle",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            val hasMeta = overdueText != null ||
                reminderInfo != null ||
                task.rewardPoints != 0 ||
                !planTitle.isNullOrBlank()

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
                        val (remLabel, remOverdue) = reminderInfo
                        MetaPill(
                            text = remLabel,
                            fgColor = if (remOverdue) studio.danger else colors.onSurfaceVariant,
                            bgColor = if (remOverdue) {
                                studio.danger.copy(alpha = if (studio.isDark) 0.18f else 0.10f)
                            } else {
                                studio.surfaceSubtle
                            },
                            leadingIcon = Icons.Rounded.Schedule,
                            onClick = onReschedule,
                        )
                    }
                    if (task.rewardPoints != 0) {
                        val pos = task.rewardPoints > 0
                        val accent = if (pos) studio.success else studio.danger
                        MetaPill(
                            text = (if (pos) "+" else "") + "${task.rewardPoints} 分",
                            fgColor = accent,
                            bgColor = accent.copy(alpha = if (studio.isDark) 0.18f else 0.10f),
                        )
                    }
                    if (!planTitle.isNullOrBlank()) {
                        MetaPill(
                            text = planTitle,
                            fgColor = colors.onSurfaceVariant,
                            bgColor = studio.surfaceSubtle,
                        )
                    }
                }
            }
        }

        // Compact trailing controls aligned cleanly with first line
        if (!task.done) {
            Row(
                modifier = Modifier.padding(top = (textTop - 4.dp).coerceAtLeast(2.dp)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (onMoveToToday != null) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = studio.terracotta.copy(alpha = if (studio.isDark) 0.18f else 0.11f),
                        contentColor = studio.terracotta,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onMoveToToday),
                    ) {
                        Text(
                            text = "今日",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = studio.terracotta,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                } else if (reminderInfo == null) {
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
                    modifier = Modifier.size(11.dp),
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
                            onEdit = { onEdit(task) },
                            onToggle = { onToggle(task.id) },
                            onReschedule = { onReschedule(task) },
                            onMoveToToday = null,
                            onDelete = null,
                        )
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
    onManageHabits: () -> Unit,
    onToggleHabit: (String, String) -> Unit,
    onUpdateHabitReminder: (Habit, String?) -> Unit,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val (boxTop, textTop) = firstLineOpticalOffsets(MaterialTheme.typography.bodyLarge.lineHeight, 40.dp, minTextTopPadding = 8.dp)
    val textBottom = maxOf(textTop, 10.dp)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "每日习惯",
                style = MaterialTheme.typography.titleMedium,
                color = colors.onBackground,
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
            TextButton(
                onClick = {
                    TodoHaptics.tap(view)
                    onManageHabits()
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "管理",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant,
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
            if (habits.isEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onManageHabits() }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "添加每天想坚持的小事，打卡会自动累计连胜。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    habits.forEachIndexed { idx, habit ->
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
                                Text(
                                    text = habit.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (checked) colors.onSurfaceVariant.copy(alpha = 0.60f) else colors.onSurface,
                                    textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None,
                                )
                                val hasBadges = streak > 0 || habit.rewardPoints != 0 || habit.frequencyKind == com.self.phonetodo.model.HabitFrequencyKind.WEEKLY_COUNT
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
                                        if (habit.rewardPoints != 0) {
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
                            if (habit.reminderTime != null) {
                                Box(modifier = Modifier.padding(top = (textTop - 3.dp).coerceAtLeast(4.dp))) {
                                    CompactTimePill(
                                        value = habit.reminderTime,
                                        onChange = { next -> onUpdateHabitReminder(habit, next) },
                                        emptyLabel = "设提醒",
                                        dialogTitle = "${habit.name} 提醒时间",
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

@Composable
private fun FocusControlCard(
    tracker: FocusTracker,
    onToggle: (stoppedSeconds: Long?) -> Unit,
    onSetRate: (Int) -> Unit,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var adjusting by remember { mutableStateOf(false) }
    val running = tracker.runningStartedAt != null

    LaunchedEffect(tracker.runningStartedAt) {
        while (tracker.runningStartedAt != null) {
            now = System.currentTimeMillis()
            delay(350)
        }
    }

    val seconds = FocusClock.elapsed(tracker, now)
    val todayTotal = tracker.todaySeconds + seconds
    val monthTotal = tracker.monthSeconds + seconds
    val projectedPoints = (todayTotal / 60L) * tracker.pointsPerMinute

    val pulseAlpha = if (running) {
        val transition = rememberInfiniteTransition(label = "focusPulse")
        transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(850),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "focusDotAlpha",
        ).value
    } else {
        1f
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(
            width = if (running) 1.dp else 0.5.dp,
            color = if (running) studio.terracotta.copy(alpha = 0.55f) else colors.outlineVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    if (running) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .alpha(pulseAlpha)
                                .clip(CircleShape)
                                .background(studio.terracotta),
                        )
                    }
                    Text(
                        text = if (running) "专注进行中" else "专注计时",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (running) studio.terracotta else colors.onSurface,
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = studio.surfaceSubtle,
                        contentColor = colors.onSurfaceVariant,
                        border = BorderStroke(0.5.dp, colors.outlineVariant),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable {
                                TodoHaptics.tick(view)
                                adjusting = true
                            },
                    ) {
                        Text(
                            text = "${tracker.pointsPerMinute} 分/分",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }

                val summaryText = buildString {
                    append("今日 ${formatFocusDuration(todayTotal)} · 本月 ${formatFocusDuration(monthTotal)}")
                    if (projectedPoints > 0) append(" · 预计 +${projectedPoints}分")
                }
                Text(
                    text = summaryText,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            val btnBg = if (running) studio.terracotta else colors.primary
            val btnFg = if (running) contrastForegroundOn(studio.terracotta) else colors.onPrimary
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = btnBg,
                contentColor = btnFg,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable {
                        TodoHaptics.confirm(view)
                        onToggle(if (running) seconds else null)
                    },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = if (running) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = btnFg,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (running) {
                            String.format(Locale.ROOT, "%d:%02d", seconds / 60L, seconds % 60L)
                        } else {
                            "开始专注"
                        },
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = btnFg,
                    )
                }
            }
        }
    }

    if (adjusting) {
        var value by remember(tracker.pointsPerMinute) { mutableStateOf(tracker.pointsPerMinute.toString()) }
        val parsed = parsePointsInput(value, allowNegative = false)
        WarmStudioAlertDialog(
            onDismissRequest = { adjusting = false },
            title = { Text("专注积分费率", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "明日自动按每满 1 分钟结算积分，月末累计清零。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    PointsField(
                        value = value,
                        onChange = { value = it },
                        label = "每分钟积分",
                        allowNegative = false,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = parsed != null && parsed >= 0,
                    onClick = {
                        if (parsed != null) {
                            onSetRate(parsed)
                            adjusting = false
                        }
                    },
                ) {
                    Text("保存", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { adjusting = false }) {
                    Text("取消", color = colors.onSurfaceVariant)
                }
            },
        )
    }
}

private fun formatFocusDuration(totalSeconds: Long): String {
    val mins = (totalSeconds / 60L).coerceAtLeast(0L)
    return if (mins >= 60L) "${mins / 60L}h ${mins % 60L}m" else "${mins}m"
}
