package com.self.phonetodo.ui.todo

import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import com.self.toolbox.coreui.drawTick
import com.self.toolbox.coreui.GlyphCanvas
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.ReminderCalculator
import com.self.phonetodo.model.Habit
import com.self.phonetodo.model.HabitFrequencyKind
import com.self.phonetodo.ui.components.PointsField
import com.self.phonetodo.ui.components.ReminderTimeField
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.components.parsePointsInput
import com.self.phonetodo.ui.reward.LocalAutoPointsEnabled
import com.self.phonetodo.ui.theme.HABIT_COLOR_KEYS
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.contrastForegroundOn
import com.self.phonetodo.ui.theme.habitAccentColor
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.theme.warmStudioFilterChipBorder
import com.self.phonetodo.ui.theme.warmStudioFilterChipColors
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors
import kotlinx.coroutines.launch

private val WEEKDAY_ORDER = listOf(1, 2, 3, 4, 5, 6, 0)
private val WEEKDAY_SHORT = mapOf(1 to "一", 2 to "二", 3 to "三", 4 to "四", 5 to "五", 6 to "六", 0 to "日")
private val MONTH_DAY_CHOICES = listOf(1, 5, 10, 15, 20, 25, -1)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HabitManagerScreen(
    habits: List<Habit>,
    todayKey: String,
    onAddHabit: (
        name: String,
        freq: HabitFrequencyKind,
        weekdays: List<Int>,
        monthDays: List<Int>,
        weeklyTarget: Int,
        color: String,
        reminderTime: String?,
        strongAlert: Boolean,
        points: Int,
    ) -> Unit,
    onUpdateHabit: (Habit) -> Unit,
    onToggleHabitCheck: (String, String) -> Unit,
    onDeleteHabit: (String) -> Unit,
    onBack: () -> Unit,
) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors

    var editingHabit by remember { mutableStateOf<Habit?>(null) }
    var pendingDeleteHabit by remember { mutableStateOf<Habit?>(null) }
    var name by remember { mutableStateOf("") }
    var freqKind by remember { mutableStateOf(HabitFrequencyKind.DAILY) }
    var weekdays by remember { mutableStateOf(listOf(1, 2, 3, 4, 5)) }
    var monthDays by remember { mutableStateOf(listOf(1)) }
    var weeklyTarget by remember { mutableIntStateOf(3) }
    var points by remember { mutableStateOf("0") }
    var time by remember { mutableStateOf<String?>(null) }
    var strongAlert by remember { mutableStateOf(false) }
    var archived by remember { mutableStateOf(false) }
    var colorKey by remember { mutableStateOf("pine") }

    fun resetForm() {
        editingHabit = null
        name = ""
        freqKind = HabitFrequencyKind.DAILY
        weekdays = listOf(1, 2, 3, 4, 5)
        monthDays = listOf(1)
        weeklyTarget = 3
        points = "0"
        time = null
        strongAlert = false
        archived = false
        colorKey = "pine"
    }

    BackHandler {
        if (editingHabit != null) {
            resetForm()
        } else {
            onBack()
        }
    }

    val weekDays = remember(todayKey) { PlannerEngine.daysOfWeek(PlannerEngine.weekKeyOfDay(todayKey)) }
    val todayDate = remember(todayKey) { PlannerEngine.parseDayKey(todayKey) }
    val dayLetters = remember { listOf("一", "二", "三", "四", "五", "六", "日") }
    val chipColors = warmStudioFilterChipColors()
    val parsedPoints = parsePointsInput(points)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = colors.background,
        contentColor = colors.onBackground,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = colors.onBackground,
                    )
                }
                Text(
                    text = "每日习惯",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onBackground,
                    modifier = Modifier.weight(1f),
                )
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Create / Edit Habit Form Card
                item(key = "habit_form") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = colors.surface,
                        contentColor = colors.onSurface,
                        border = BorderStroke(0.5.dp, colors.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (freqKind == HabitFrequencyKind.MONTHLY) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    MONTH_DAY_CHOICES.forEach { day ->
                                        val selected = day in monthDays
                                        FilterChip(
                                            selected = selected,
                                            onClick = {
                                                TodoHaptics.tick(view)
                                                monthDays = if (selected) {
                                                    if (monthDays.size > 1) monthDays - day else monthDays
                                                } else {
                                                    (monthDays + day).sorted()
                                                }
                                            },
                                            label = { Text(if (day == -1) "月末" else "${day}日") },
                                            colors = chipColors,
                                            border = warmStudioFilterChipBorder(selected),
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (editingHabit == null) "新建习惯" else "编辑习惯",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                if (editingHabit != null) {
                                    TextButton(onClick = ::resetForm) {
                                        Text("取消编辑", color = colors.onSurfaceVariant)
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it },
                                placeholder = { Text("例如：背单词、运动、早睡…") },
                                singleLine = true,
                                colors = warmStudioTextFieldColors(),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )

                            if (LocalAutoPointsEnabled.current) PointsField(points, { points = it })
                            ReminderTimeField("打卡提醒", time, {
                                time = it
                                if (it == null) strongAlert = false
                            })
                            if (time != null || editingHabit != null) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (time != null) {
                                        FilterChip(
                                            selected = strongAlert,
                                            onClick = { TodoHaptics.tick(view); strongAlert = !strongAlert },
                                            label = { Text("闹钟级强提醒") },
                                            colors = chipColors,
                                            border = warmStudioFilterChipBorder(strongAlert),
                                        )
                                    }
                                    if (editingHabit != null) {
                                        FilterChip(
                                            selected = archived,
                                            onClick = { TodoHaptics.tick(view); archived = !archived },
                                            label = { Text("归档习惯") },
                                            colors = chipColors,
                                            border = warmStudioFilterChipBorder(archived),
                                        )
                                    }
                                }
                            }

                            // Frequency selector
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(
                                    HabitFrequencyKind.DAILY to "每天",
                                    HabitFrequencyKind.WEEKDAYS to "指定星期",
                                    HabitFrequencyKind.WEEKLY_COUNT to "每周 N 次",
                                    HabitFrequencyKind.MONTHLY to "每月指定日",
                                ).forEach { (kind, label) ->
                                    val selected = freqKind == kind
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            TodoHaptics.tick(view)
                                            freqKind = kind
                                        },
                                        label = { Text(label) },
                                        colors = chipColors,
                                        border = warmStudioFilterChipBorder(selected),
                                    )
                                }
                            }

                            if (freqKind == HabitFrequencyKind.WEEKDAYS) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    WEEKDAY_ORDER.forEach { wd ->
                                        val selected = wd in weekdays
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(34.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(
                                                    if (selected) colors.primary
                                                    else studio.surfaceSubtle,
                                                )
                                                .border(
                                                    width = 0.5.dp,
                                                    color = if (selected) colors.primary else colors.outlineVariant,
                                                    shape = RoundedCornerShape(10.dp),
                                                )
                                                .clickable {
                                                    TodoHaptics.tick(view)
                                                    weekdays = ReminderCalculator.toggleWeekday(weekdays, wd)
                                                },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = WEEKDAY_SHORT[wd].orEmpty(),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }

                            if (freqKind == HabitFrequencyKind.WEEKLY_COUNT) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        text = "每周目标",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.onSurfaceVariant,
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = studio.surfaceSubtle,
                                        contentColor = colors.onSurface,
                                        border = BorderStroke(0.5.dp, colors.outlineVariant),
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            IconButton(
                                                onClick = {
                                                    TodoHaptics.tick(view)
                                                    weeklyTarget = (weeklyTarget - 1).coerceAtLeast(1)
                                                },
                                                modifier = Modifier.size(34.dp),
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Remove,
                                                    contentDescription = "减少",
                                                    tint = colors.onSurface,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                            Text(
                                                text = "$weeklyTarget 次/周",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.onSurface,
                                                modifier = Modifier.padding(horizontal = 8.dp),
                                            )
                                            IconButton(
                                                onClick = {
                                                    TodoHaptics.tick(view)
                                                    weeklyTarget = (weeklyTarget + 1).coerceAtMost(7)
                                                },
                                                modifier = Modifier.size(34.dp),
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Add,
                                                    contentDescription = "增加",
                                                    tint = colors.onSurface,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (freqKind == HabitFrequencyKind.MONTHLY) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    MONTH_DAY_CHOICES.forEach { day ->
                                        val selected = day in monthDays
                                        FilterChip(
                                            selected = selected,
                                            onClick = {
                                                TodoHaptics.tick(view)
                                                monthDays = if (selected) {
                                                    if (monthDays.size > 1) monthDays - day else monthDays
                                                } else {
                                                    (monthDays + day).sorted()
                                                }
                                            },
                                            label = { Text(if (day == -1) "月末" else "${day}日") },
                                            colors = chipColors,
                                            border = warmStudioFilterChipBorder(selected),
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    HABIT_COLOR_KEYS.forEach { key ->
                                        val col = habitAccentColor(key, studio.isDark, colors.primary)
                                        val selected = colorKey == key
                                        Box(
                                            modifier = Modifier
                                                .size(26.dp)
                                                .clip(CircleShape)
                                                .background(col)
                                                .then(
                                                    if (selected) Modifier.border(2.5.dp, colors.onSurface, CircleShape)
                                                    else Modifier,
                                                )
                                                .clickable {
                                                    TodoHaptics.tick(view)
                                                    colorKey = key
                                                },
                                        )
                                    }
                                }

                                Button(
                                    onClick = {
                                        val trimmed = name.trim()
                                        val pts = parsePointsInput(points) ?: return@Button
                                        if (trimmed.isEmpty()) return@Button
                                        TodoHaptics.confirm(view)
                                        val cur = editingHabit
                                        val resolvedWeekdays = if (freqKind == HabitFrequencyKind.WEEKDAYS) weekdays else emptyList()
                                        val resolvedMonthDays = if (freqKind == HabitFrequencyKind.MONTHLY) monthDays else emptyList()
                                        val resolvedStrongAlert = time != null && strongAlert
                                        if (cur == null) {
                                            onAddHabit(
                                                trimmed,
                                                freqKind,
                                                resolvedWeekdays,
                                                resolvedMonthDays,
                                                weeklyTarget,
                                                colorKey,
                                                time,
                                                resolvedStrongAlert,
                                                pts,
                                            )
                                        } else {
                                            onUpdateHabit(
                                                cur.copy(
                                                    name = trimmed,
                                                    frequencyKind = freqKind,
                                                    weekdays = resolvedWeekdays,
                                                    monthDays = resolvedMonthDays,
                                                    weeklyTarget = weeklyTarget,
                                                    color = colorKey,
                                                    reminderTime = time,
                                                    strongAlert = resolvedStrongAlert,
                                                    archived = archived,
                                                    rewardPoints = pts,
                                                ),
                                            )
                                        }
                                        resetForm()
                                    },
                                    enabled = name.isNotBlank() && parsedPoints != null,
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Text(if (editingHabit == null) "添加习惯" else "保存")
                                }
                            }
                        }
                    }
                }

                if (habits.isEmpty()) {
                    item(key = "habits_empty") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = colors.surface,
                            contentColor = colors.onSurface,
                            border = BorderStroke(0.5.dp, colors.outlineVariant),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(22.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text("还没有每日习惯", style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
                                Text(
                                    "每日、指定星期或每周 N 次打卡。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    items(habits, key = { it.id }) { habit ->
                        val accent = habitAccentColor(habit.color, studio.isDark, colors.primary)
                        val chip = PlannerEngine.habitStatusChip(habit, todayKey)
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = colors.surface,
                            contentColor = colors.onSurface,
                            border = BorderStroke(0.5.dp, colors.outlineVariant),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(9.dp)
                                            .clip(CircleShape)
                                            .background(accent),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = habit.name + if (habit.archived) "（已归档）" else "",
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.Medium,
                                                color = colors.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            if (LocalAutoPointsEnabled.current && habit.rewardPoints != 0) {
                                                val ptColor = if (habit.rewardPoints > 0) studio.success else studio.danger
                                                Text(
                                                    text = (if (habit.rewardPoints > 0) "+" else "") + "${habit.rewardPoints}分",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = ptColor,
                                                )
                                            }
                                        }
                                        val sub = buildString {
                                            val frequency = PlannerEngine.describeHabitFrequency(habit)
                                            append(frequency)
                                            if (chip.text != frequency) append("  ·  ${chip.text}")
                                            habit.reminderTime?.let { append("  ·  $it") }
                                        }
                                        Text(
                                            text = sub,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (chip.met) accent else colors.onSurfaceVariant,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            editingHabit = habit
                                            name = habit.name
                                            freqKind = habit.frequencyKind
                                            weekdays = habit.weekdays.ifEmpty { listOf(1, 2, 3, 4, 5) }
                                            monthDays = habit.monthDays.ifEmpty { listOf(1) }
                                            weeklyTarget = habit.weeklyTarget
                                            time = habit.reminderTime
                                            strongAlert = habit.strongAlert
                                            archived = habit.archived
                                            points = habit.rewardPoints.toString()
                                            colorKey = habit.color
                                            scope.launch { listState.animateScrollToItem(0) }
                                        },
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(
                                            Icons.Rounded.Edit,
                                            contentDescription = "编辑",
                                            tint = colors.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            TodoHaptics.tick(view)
                                            pendingDeleteHabit = habit
                                        },
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = "删除",
                                            tint = colors.error,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }

                                // Mon..Sun interactive check-in / backfill strip (future, unscheduled, and archived disabled)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    weekDays.forEachIndexed { idx, dk ->
                                        val done = PlannerEngine.isHabitDoneOnDay(habit, dk)
                                        val isToday = dk == todayKey
                                        val isFuture = PlannerEngine.parseDayKey(dk).isAfter(todayDate)
                                        val isScheduled = PlannerEngine.isHabitScheduledOnDay(habit, dk)
                                        val canTap = done || (!habit.archived && !isFuture && isScheduled)
                                        val progress by animateFloatAsState(if (done) 1f else 0f, tween(210), label = "habit")
                                        val ink = contrastForegroundOn(accent)
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(32.dp)
                                                .alpha(if (canTap) 1f else 0.36f)
                                                .clip(RoundedCornerShape(9.dp))
                                                .background(lerp(studio.surfaceSubtle, accent, progress))
                                                .then(
                                                    if (isToday && !done && canTap) {
                                                        Modifier.border(1.dp, accent.copy(alpha = 0.75f), RoundedCornerShape(9.dp))
                                                    } else if (!done) {
                                                        Modifier.border(0.5.dp, colors.outlineVariant, RoundedCornerShape(9.dp))
                                                    } else {
                                                        Modifier
                                                    },
                                                )
                                                .semantics { contentDescription = dk }
                                                .toggleable(value = done, enabled = canTap, role = Role.Checkbox) {
                                                    TodoHaptics.tick(view)
                                                    onToggleHabitCheck(habit.id, dk)
                                                },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = dayLetters[idx],
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = if (done || isToday) FontWeight.SemiBold else FontWeight.Normal,
                                                color = lerp(colors.onSurfaceVariant, ink, progress),
                                                modifier = Modifier.graphicsLayer {
                                                    scaleX = 1f - .32f * progress * (1f - progress)
                                                    scaleY = scaleX
                                                },
                                            )
                                            GlyphCanvas(Modifier.align(Alignment.TopEnd).size(10.dp)) {
                                                drawTick(progress, ink)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val deleteTarget = pendingDeleteHabit
    if (deleteTarget != null) {
        WarmStudioAlertDialog(
            onDismissRequest = { pendingDeleteHabit = null },
            title = { Text("删除习惯") },
            text = { Text("确定删除「${deleteTarget.name}」吗？删除后将不再出现在每日习惯列表中。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        TodoHaptics.confirm(view)
                        if (editingHabit?.id == deleteTarget.id) {
                            resetForm()
                        }
                        onDeleteHabit(deleteTarget.id)
                        pendingDeleteHabit = null
                    },
                ) {
                    Text("删除", color = colors.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteHabit = null }) {
                    Text("取消", color = colors.onSurfaceVariant)
                }
            },
        )
    }
}
