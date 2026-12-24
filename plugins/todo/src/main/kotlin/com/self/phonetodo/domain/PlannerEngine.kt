package com.self.phonetodo.domain

import com.self.phonetodo.model.Habit
import com.self.phonetodo.model.HabitFrequencyKind
import com.self.phonetodo.model.Memo
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PlanHorizonType
import com.self.phonetodo.model.PlanScope
import com.self.phonetodo.model.PlanStatus
import com.self.phonetodo.model.Todo
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.IsoFields
import java.util.Locale

data class PeriodHeaderText(
    val title: String,
    val subtitle: String,
)

data class WeekDateRange(
    val startDay: String,
    val endDay: String,
    val thursdayDay: String,
)

data class ViewRows(
    val topLevel: List<Todo>,
    val childrenByParent: Map<String, List<Todo>>,
    val parentById: Map<String, Todo>,
)

data class HabitStatusChip(
    val text: String,
    val met: Boolean,
)

data class HabitDaySummary(
    val scheduled: List<Habit>,
    val completedCount: Int,
    val totalCount: Int,
)

data class MemoTidyStatus(
    val activeCount: Int,
    val threshold: Int,
    val maxDays: Int,
    val elapsedDays: Int,
    val overThreshold: Boolean,
    val overDays: Boolean,
    val needsTidy: Boolean,
    val snoozedToday: Boolean,
    val bannerTitle: String,
    val bannerSubtitle: String,
)

data class PlanProgress(
    val done: Int,
    val total: Int,
    val percent: Int,
    val sourceLabel: String,
    val isManual: Boolean,
)

data class PlanViewRows(
    val pendingTop: List<Plan>,
    val doneTop: List<Plan>,
    val childrenByParent: Map<String, List<Plan>>,
)

/**
 * Pure domain engine for 4-horizon planning (Backlog / Month / Week / Day),
 * 2-level subtask roll-up & deduplication, and daily / weekday / flexible-weekly habits.
 * Mirrors DeskTodo's `planner.ts` 1:1.
 */
object PlannerEngine {

    private val WEEKDAY_NAMES = arrayOf("日", "一", "二", "三", "四", "五", "六")

    // -------------------------------------------------------------------------
    // Day / ISO Week / Month period keys & navigation
    // -------------------------------------------------------------------------

    fun formatDayKey(date: LocalDate): String = date.toString()

    fun todayDayKey(nowMs: Long = System.currentTimeMillis()): String =
        formatDayKey(Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault()).toLocalDate())

    fun localDayKeyOfMs(epochMs: Long): String =
        formatDayKey(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate())

    fun parseDayKeyOrNull(dayKey: String?): LocalDate? =
        dayKey?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    fun scheduledDay(todo: Todo): String? {
        if (todo.planScope == PlanScope.DAY) {
            val parsed = parseDayKeyOrNull(todo.planTarget)
            if (parsed != null) return parsed.toString()
        }
        return todo.reminder?.let { ReminderCalculator.displayEpochMsOrNull(it)?.let(::localDayKeyOfMs) }
    }

    /** Mirrors DeskTodo `taskDay`: unscheduled subtasks inherit their parent's scheduled day. */
    fun effectiveTodoDay(task: Todo, byId: Map<String, Todo>): String? {
        val direct = scheduledDay(task)
        if (direct != null || task.planScope != null) return direct
        val parent = task.parentId?.let { byId[it] } ?: return null
        return scheduledDay(parent)
    }

    /**
     * Classifies a todo into one of the three primary ranges using [LocalDate] comparison:
     * `0` = 今日 (including overdue), `1` = 本周 (tomorrow..today+7), `2` = 未来 (> today+7 or unscheduled).
     */
    fun todoRangeIndex(task: Todo, todayKey: String, byId: Map<String, Todo>): Int {
        val today = parseDayKey(todayKey)
        val endOfWeek = today.plusDays(7)
        val date = parseDayKeyOrNull(effectiveTodoDay(task, byId))
        return when {
            date == null || date.isAfter(endOfWeek) -> 2
            date.isAfter(today) -> 1
            else -> 0
        }
    }

    /** True when a completed todo belongs to [targetDay]'s completed section (prefers local `doneAt`). */
    fun isCompletedOnDay(task: Todo, targetDay: String, byId: Map<String, Todo>): Boolean {
        if (!task.done || task.deletedAt != null) return false
        val doneDay = task.doneAt?.let(::localDayKeyOfMs) ?: effectiveTodoDay(task, byId)
        return doneDay == targetDay
    }

    /** Shared predicate for Today's pending items (used by both TodoScreen and host PluginSummary). */
    fun isTodayPendingTodo(task: Todo, todayKey: String, byId: Map<String, Todo>): Boolean =
        task.deletedAt == null && !task.done && todoRangeIndex(task, todayKey, byId) == 0

    /**
     * Chronological sort key for a todo's reminder within a day (`Long.MAX_VALUE` if untimed so
     * timed reminders always precede untimed tasks, and `08:30` always precedes `08:40`).
     */
    fun reminderSortEpoch(task: Todo): Long {
        val rem = task.reminder ?: return Long.MAX_VALUE
        return ReminderCalculator.displayEpochMsOrNull(rem) ?: Long.MAX_VALUE
    }

    /**
     * Strictly transitive ordering for pending todos across Today / Week / Future views:
     * 1. Effective date ascending (overdue -> today -> tomorrow -> later -> unscheduled)
     * 2. Explicit manual `sortOrder` ascending when present (untouched items default to time order)
     * 3. Reminder time ascending (`08:30` before `08:40`, timed before untimed)
     * 4. Creation time descending, then ID ascending
     */
    fun sortPendingTodosForView(tasks: List<Todo>, byId: Map<String, Todo>): List<Todo> =
        tasks.sortedWith(
            compareBy<Todo> { effectiveTodoDay(it, byId) ?: "9999-99-99" }
                .thenBy { if (it.sortOrder != null) 0 else 1 }
                .thenBy { it.sortOrder ?: Int.MAX_VALUE }
                .thenBy { reminderSortEpoch(it) }
                .thenByDescending { it.createdAt }
                .thenBy { it.id },
        )

    fun parseDayKey(dayKey: String): LocalDate =
        parseDayKeyOrNull(dayKey) ?: LocalDate.now()

    fun shiftDayKey(dayKey: String, deltaDays: Long): String =
        formatDayKey(parseDayKey(dayKey).plusDays(deltaDays))

    fun weekdayOfDayKey(dayKey: String): Int =
        ReminderCalculator.toDeskWeekday(parseDayKey(dayKey).dayOfWeek)

    fun weekKeyOfDay(dayKey: String): String {
        val date = parseDayKey(dayKey)
        val isoYear = date.get(IsoFields.WEEK_BASED_YEAR)
        val isoWeek = date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
        return String.format(Locale.ROOT, "%04d-W%02d", isoYear, isoWeek)
    }

    fun weekDateRange(weekKey: String): WeekDateRange {
        val m = Regex("""^(\d{4})-W(\d{2})$""").matchEntire(weekKey)
        if (m == null) return weekDateRange(weekKeyOfDay(todayDayKey()))
        val isoYear = m.groupValues[1].toInt()
        val weekNo = m.groupValues[2].toInt()
        val jan4 = LocalDate.of(isoYear, 1, 4)
        val week1Mon = jan4.minusDays((jan4.dayOfWeek.value - 1).toLong())
        val mon = week1Mon.plusWeeks((weekNo - 1).toLong())
        val thu = mon.plusDays(3)
        val sun = mon.plusDays(6)
        return WeekDateRange(
            startDay = formatDayKey(mon),
            endDay = formatDayKey(sun),
            thursdayDay = formatDayKey(thu),
        )
    }

    fun shiftWeekKey(weekKey: String, deltaWeeks: Long): String {
        val range = weekDateRange(weekKey)
        return weekKeyOfDay(shiftDayKey(range.startDay, deltaWeeks * 7L))
    }

    fun monthKeyOfDay(dayKey: String): String =
        if (dayKey.length >= 7) dayKey.substring(0, 7) else todayDayKey().substring(0, 7)

    /** ISO week belongs uniquely to the month containing its Thursday (≥4 days in that month). */
    fun monthKeyOfWeek(weekKey: String): String = monthKeyOfDay(weekDateRange(weekKey).thursdayDay)

    fun shiftMonthKey(monthKey: String, deltaMonths: Long): String {
        val ym = runCatching { YearMonth.parse(monthKey) }.getOrElse { YearMonth.now() }
        val next = ym.plusMonths(deltaMonths)
        return String.format(Locale.ROOT, "%04d-%02d", next.year, next.monthValue)
    }

    fun daysOfWeek(weekKey: String): List<String> {
        val mon = parseDayKey(weekDateRange(weekKey).startDay)
        return (0L..6L).map { formatDayKey(mon.plusDays(it)) }
    }

    // -------------------------------------------------------------------------
    // Headers & badges
    // -------------------------------------------------------------------------

    fun formatDayHeader(dayKey: String, todayKey: String): PeriodHeaderText {
        val date = parseDayKey(dayKey)
        val today = parseDayKey(todayKey)
        val wd = WEEKDAY_NAMES[ReminderCalculator.toDeskWeekday(date.dayOfWeek)]
        val full = "${date.monthValue}月${date.dayOfMonth}日  周$wd"
        val diff = ChronoUnit.DAYS.between(today, date)
        return when (diff) {
            0L -> PeriodHeaderText("今天", full)
            1L -> PeriodHeaderText("明天", full)
            2L -> PeriodHeaderText("后天", full)
            -1L -> PeriodHeaderText("昨天", full)
            else -> {
                val yr = if (date.year != today.year) "${date.year}年" else ""
                PeriodHeaderText("$yr${date.monthValue}月${date.dayOfMonth}日", "周$wd")
            }
        }
    }

    fun formatWeekHeader(weekKey: String, todayKey: String): PeriodHeaderText {
        val curW = weekKeyOfDay(todayKey)
        val nextW = shiftWeekKey(curW, 1)
        val prevW = shiftWeekKey(curW, -1)
        val range = weekDateRange(weekKey)
        val s = parseDayKey(range.startDay)
        val e = parseDayKey(range.endDay)
        val rangeLabel = "${s.monthValue}/${s.dayOfMonth} – ${e.monthValue}/${e.dayOfMonth}"
        val weekNo = weekKey.substringAfter("-W").toIntOrNull() ?: 1
        return when (weekKey) {
            curW -> PeriodHeaderText("本周", rangeLabel)
            nextW -> PeriodHeaderText("下周", rangeLabel)
            prevW -> PeriodHeaderText("上周", rangeLabel)
            else -> PeriodHeaderText("第 $weekNo 周", rangeLabel)
        }
    }

    fun formatMonthHeader(monthKey: String, todayKey: String): PeriodHeaderText {
        val curM = monthKeyOfDay(todayKey)
        val nextM = shiftMonthKey(curM, 1)
        val prevM = shiftMonthKey(curM, -1)
        val ym = runCatching { YearMonth.parse(monthKey) }.getOrElse { YearMonth.now() }
        val full = "${ym.year}年${ym.monthValue}月"
        return when (monthKey) {
            curM -> PeriodHeaderText("本月", full)
            nextM -> PeriodHeaderText("下月", full)
            prevM -> PeriodHeaderText("上月", full)
            else -> PeriodHeaderText("${ym.monthValue}月", "${ym.year}年")
        }
    }

    fun planBadgeLabel(todo: Todo, todayKey: String): String? {
        val scope = todo.planScope ?: return null
        val target = todo.planTarget
        return when (scope) {
            PlanScope.BACKLOG -> null
            PlanScope.DAY -> {
                if (target.isNullOrBlank()) return null
                val d = parseDayKey(target)
                val t = parseDayKey(todayKey)
                val diff = ChronoUnit.DAYS.between(t, d)
                when {
                    diff == 0L -> "今天"
                    diff == 1L -> "明天"
                    diff == -1L -> "昨天"
                    weekKeyOfDay(target) == weekKeyOfDay(todayKey) -> "周${WEEKDAY_NAMES[weekdayOfDayKey(target)]}"
                    else -> "${d.monthValue}/${d.dayOfMonth}"
                }
            }
            PlanScope.WEEK -> {
                if (target.isNullOrBlank()) return null
                val curW = weekKeyOfDay(todayKey)
                when (target) {
                    curW -> "本周"
                    shiftWeekKey(curW, 1) -> "下周"
                    shiftWeekKey(curW, -1) -> "上周"
                    else -> "第${target.substringAfter("-W").toIntOrNull() ?: 1}周"
                }
            }
            PlanScope.MONTH -> {
                if (target.isNullOrBlank()) return null
                val curM = monthKeyOfDay(todayKey)
                when (target) {
                    curM -> "本月"
                    shiftMonthKey(curM, 1) -> "下月"
                    shiftMonthKey(curM, -1) -> "上月"
                    else -> "${target.substringAfter("-").toIntOrNull() ?: 1}月"
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // View matching (roll-up overview enabled!) & rollover queries
    // -------------------------------------------------------------------------

    fun matchesDayView(todo: Todo, targetDay: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (todo.deletedAt != null) return false
        val today = todayDayKey(nowMs)
        if (targetDay == today && !todo.done && ReminderCalculator.isPastCarryover(todo, nowMs)) return false

        val rem = todo.reminder
        if (rem != null) {
            val epoch = ReminderCalculator.displayEpochMsOrNull(rem) ?: return false
            val remDay = localDayKeyOfMs(epoch)
            if (remDay == targetDay) return true
            if (targetDay == today && !todo.done && ReminderCalculator.isFiredOrOverdue(rem, nowMs)) return true
            if (todo.done && todo.doneAt != null && localDayKeyOfMs(todo.doneAt) == targetDay) return true
            // When a todo has an active timed reminder (e.g. tomorrow 08:20), do NOT let a stale
            // planTarget leak it into another day's list.
            return false
        }
        if (todo.planScope == PlanScope.DAY && todo.planTarget == targetDay) return true
        if (targetDay == today && !todo.done && todo.pinned && todo.planScope == null) return true
        if (todo.planScope == null && localDayKeyOfMs(todo.createdAt) == targetDay) return true
        return false
    }

    fun matchesWeekView(todo: Todo, targetWeek: String): Boolean {
        if (todo.deletedAt != null) return false
        if (todo.planScope == PlanScope.WEEK && todo.planTarget == targetWeek) return true
        val rem = todo.reminder
        if (rem != null) {
            val epoch = ReminderCalculator.displayEpochMsOrNull(rem) ?: return false
            return weekKeyOfDay(localDayKeyOfMs(epoch)) == targetWeek
        }
        if (todo.planScope == PlanScope.DAY && !todo.planTarget.isNullOrBlank() && weekKeyOfDay(todo.planTarget) == targetWeek) return true
        if (todo.planScope == null && weekKeyOfDay(localDayKeyOfMs(todo.createdAt)) == targetWeek) return true
        return false
    }

    fun matchesMonthView(todo: Todo, targetMonth: String): Boolean {
        if (todo.deletedAt != null) return false
        if (todo.planScope == PlanScope.MONTH && todo.planTarget == targetMonth) return true
        if (todo.planScope == PlanScope.WEEK && !todo.planTarget.isNullOrBlank() && monthKeyOfWeek(todo.planTarget) == targetMonth) return true
        val rem = todo.reminder
        if (rem != null) {
            val epoch = ReminderCalculator.displayEpochMsOrNull(rem) ?: return false
            return monthKeyOfDay(localDayKeyOfMs(epoch)) == targetMonth
        }
        if (todo.planScope == PlanScope.DAY && !todo.planTarget.isNullOrBlank() && monthKeyOfDay(todo.planTarget) == targetMonth) return true
        if (todo.planScope == null && monthKeyOfDay(localDayKeyOfMs(todo.createdAt)) == targetMonth) return true
        return false
    }

    fun pastWeekRollovers(todos: List<Todo>, currentWeek: String): List<Todo> =
        ReminderCalculator.sortPendingTodos(
            todos.filter {
                it.deletedAt == null && !it.done && it.planScope == PlanScope.WEEK &&
                    !it.planTarget.isNullOrBlank() && it.planTarget < currentWeek
            },
        )

    fun pastMonthRollovers(todos: List<Todo>, currentMonth: String): List<Todo> =
        ReminderCalculator.sortPendingTodos(
            todos.filter {
                it.deletedAt == null && !it.done && it.planScope == PlanScope.MONTH &&
                    !it.planTarget.isNullOrBlank() && it.planTarget < currentMonth
            },
        )

    fun buildViewRows(
        allActiveTodos: List<Todo>,
        matchedTodos: List<Todo>,
        todayFocusFirst: Boolean = false,
    ): ViewRows {
        val parentById = LinkedHashMap<String, Todo>()
        val childrenByParent = LinkedHashMap<String, MutableList<Todo>>()

        for (t in allActiveTodos) {
            val pid = t.parentId
            if (pid == null) {
                parentById[t.id] = t
            } else {
                childrenByParent.getOrPut(pid) { mutableListOf() }.add(t)
            }
        }
        val sortedChildren = childrenByParent.mapValues { (_, list) ->
            list.sortedWith(compareBy<Todo> { it.done }.thenBy { it.createdAt })
        }

        val matchedTopIds = matchedTodos.asSequence().filter { it.parentId == null }.map { it.id }.toHashSet()
        val topLevelRaw = matchedTodos.filter { t ->
            t.parentId == null || t.parentId !in matchedTopIds
        }

        val pendingTop = ReminderCalculator.sortPendingTodos(topLevelRaw.filter { !it.done }, todayFocusFirst)
        val doneTop = topLevelRaw.filter { it.done }.sortedByDescending { it.doneAt ?: it.updatedAt }
        return ViewRows(
            topLevel = pendingTop + doneTop,
            childrenByParent = sortedChildren,
            parentById = parentById,
        )
    }

    // -------------------------------------------------------------------------
    // Habits (Daily / Specific Weekdays / Flexible Weekly Count)
    // -------------------------------------------------------------------------

    fun normalizeMonthDays(days: List<Int>): List<Int> {
        val valid = days.filter { it == -1 || it in 1..31 }.distinct()
        val normals = valid.filter { it > 0 }.sorted()
        return if (-1 in valid) normals + (-1) else normals
    }

    fun isMonthDayDue(monthDays: List<Int>, dayKey: String): Boolean {
        val date = parseDayKeyOrNull(dayKey) ?: return false
        val lastDay = date.lengthOfMonth()
        val d = date.dayOfMonth
        val targets = if (monthDays.isEmpty()) listOf(1) else monthDays
        return targets.any { target -> target == d || (d == lastDay && (target == -1 || target > lastDay)) }
    }

    fun isHabitCompletedInMonth(habit: Habit, monthKey: String): Boolean =
        habit.completedDates.any { it.startsWith(monthKey) }

    fun isHabitScheduledOnDay(habit: Habit, dayKey: String): Boolean {
        if (habit.deletedAt != null || habit.archived) return false
        val scope = habit.scopeKey
        if (scope != null && scope != dayKey.take(7) && scope != weekKeyOfDay(dayKey)) return false
        return when (habit.frequencyKind) {
            HabitFrequencyKind.DAILY -> true
            HabitFrequencyKind.WEEKDAYS -> {
                if (habit.weekdays.isEmpty()) true else weekdayOfDayKey(dayKey) in habit.weekdays
            }
            HabitFrequencyKind.WEEKLY_COUNT -> true
            HabitFrequencyKind.MONTHLY -> isMonthDayDue(habit.monthDays, dayKey)
        }
    }

    fun isHabitDoneOnDay(habit: Habit, dayKey: String): Boolean = dayKey in habit.completedDates

    fun habitWeeklyCompletedCount(habit: Habit, weekKey: String): Int {
        val weekDays = daysOfWeek(weekKey).toHashSet()
        return habit.completedDates.count { it in weekDays }
    }

    fun habitMonthlyStreak(habit: Habit, referenceDayKey: String): Int {
        val ref = parseDayKeyOrNull(referenceDayKey) ?: return 0
        var ym = java.time.YearMonth.from(ref)
        var streak = 0
        if (isHabitCompletedInMonth(habit, ym.toString())) {
            streak = 1
        }
        ym = ym.minusMonths(1)
        repeat(24) {
            if (isHabitCompletedInMonth(habit, ym.toString())) {
                streak++
                ym = ym.minusMonths(1)
            } else {
                return streak
            }
        }
        return streak
    }

    fun habitStreak(habit: Habit, referenceDayKey: String): Int {
        if (habit.frequencyKind == HabitFrequencyKind.WEEKLY_COUNT) {
            return habitWeeklyStreak(habit, weekKeyOfDay(referenceDayKey))
        }
        if (habit.frequencyKind == HabitFrequencyKind.MONTHLY) {
            return habitMonthlyStreak(habit, referenceDayKey)
        }
        val doneSet = habit.completedDates.toHashSet()
        var cursor = referenceDayKey
        var streak = 0
        if (cursor in doneSet) {
            streak = 1
            cursor = shiftDayKey(cursor, -1)
        } else {
            cursor = shiftDayKey(cursor, -1)
        }
        repeat(365) {
            if (!isHabitScheduledOnDay(habit, cursor)) {
                cursor = shiftDayKey(cursor, -1)
                return@repeat
            }
            if (cursor in doneSet) {
                streak++
                cursor = shiftDayKey(cursor, -1)
            } else {
                return streak
            }
        }
        return streak
    }

    fun habitWeeklyStreak(habit: Habit, referenceWeekKey: String): Int {
        val target = habit.weeklyTarget.coerceAtLeast(1)
        var cursor = referenceWeekKey
        var streak = 0
        if (habitWeeklyCompletedCount(habit, cursor) >= target) {
            streak = 1
            cursor = shiftWeekKey(cursor, -1)
        } else {
            cursor = shiftWeekKey(cursor, -1)
        }
        repeat(52) {
            if (habitWeeklyCompletedCount(habit, cursor) >= target) {
                streak++
                cursor = shiftWeekKey(cursor, -1)
            } else {
                return streak
            }
        }
        return streak
    }

    fun describeHabitFrequency(habit: Habit): String = when (habit.frequencyKind) {
        HabitFrequencyKind.DAILY -> "每天"
        HabitFrequencyKind.WEEKDAYS -> {
            val sorted = ReminderCalculator.normalizeWeekdays(habit.weekdays)
            when {
                sorted.isEmpty() || sorted.size == 7 -> "每天"
                sorted == listOf(1, 2, 3, 4, 5) -> "工作日"
                sorted == listOf(6, 0) -> "周末"
                else -> "每周${sorted.joinToString("、") { WEEKDAY_NAMES[it] }}"
            }
        }
        HabitFrequencyKind.WEEKLY_COUNT -> "每周 ${habit.weeklyTarget.coerceAtLeast(1)} 次"
        HabitFrequencyKind.MONTHLY -> {
            val normalized = normalizeMonthDays(habit.monthDays)
            if (normalized.isEmpty()) "每月 1 日"
            else "每月 " + normalized.joinToString("、") { if (it == -1) "月末" else "${it}日" }
        }
    }

    fun habitStatusChip(habit: Habit, dayKey: String): HabitStatusChip {
        val doneToday = isHabitDoneOnDay(habit, dayKey)
        if (habit.frequencyKind == HabitFrequencyKind.WEEKLY_COUNT) {
            val done = habitWeeklyCompletedCount(habit, weekKeyOfDay(dayKey))
            val target = habit.weeklyTarget.coerceAtLeast(1)
            return HabitStatusChip(text = "本周 $done/$target", met = done >= target)
        }
        if (habit.frequencyKind == HabitFrequencyKind.MONTHLY) {
            val doneMonth = isHabitCompletedInMonth(habit, dayKey.take(7))
            return HabitStatusChip(text = if (doneMonth) "本月已完成" else describeHabitFrequency(habit), met = doneMonth)
        }
        val streak = habitStreak(habit, dayKey)
        return if (streak > 0) {
            HabitStatusChip(text = "连打 ${streak}天", met = doneToday)
        } else {
            HabitStatusChip(text = describeHabitFrequency(habit), met = doneToday)
        }
    }

    fun habitDaySummary(habits: List<Habit>, dayKey: String): HabitDaySummary {
        val wk = weekKeyOfDay(dayKey)
        val mk = dayKey.take(7)
        val scheduled = habits.filter { isHabitScheduledOnDay(it, dayKey) }
            .sortedWith(compareBy<Habit> { it.sortOrder ?: Int.MAX_VALUE }.thenBy { it.createdAt })
        val completed = scheduled.count { h ->
            when (h.frequencyKind) {
                HabitFrequencyKind.WEEKLY_COUNT -> isHabitDoneOnDay(h, dayKey) || habitWeeklyCompletedCount(h, wk) >= h.weeklyTarget.coerceAtLeast(1)
                HabitFrequencyKind.MONTHLY -> isHabitCompletedInMonth(h, mk)
                else -> isHabitDoneOnDay(h, dayKey)
            }
        }
        return HabitDaySummary(
            scheduled = scheduled,
            completedCount = completed,
            totalCount = scheduled.size,
        )
    }

    fun planTargetForScope(scope: PlanScope, todayKey: String): String? = when (scope) {
        PlanScope.BACKLOG -> null
        PlanScope.DAY -> todayKey
        PlanScope.WEEK -> weekKeyOfDay(todayKey)
        PlanScope.MONTH -> monthKeyOfDay(todayKey)
    }

    // -------------------------------------------------------------------------
    // Memo tidy evaluation & friendly relative timestamps
    // -------------------------------------------------------------------------

    fun evaluateMemoTidy(
        activeMemos: List<Memo>,
        memoLastTidiedAt: Long?,
        enabled: Boolean,
        threshold: Int,
        maxDays: Int,
        lastRemindedDay: String,
        nowMs: Long = System.currentTimeMillis(),
    ): MemoTidyStatus {
        val safeThreshold = threshold.coerceIn(5, 100)
        val safeMaxDays = maxDays.coerceIn(0, 60)
        val count = activeMemos.size
        val today = todayDayKey(nowMs)
        val snoozedToday = lastRemindedDay == today

        if (!enabled || count == 0) {
            return MemoTidyStatus(
                activeCount = count,
                threshold = safeThreshold,
                maxDays = safeMaxDays,
                elapsedDays = 0,
                overThreshold = false,
                overDays = false,
                needsTidy = false,
                snoozedToday = snoozedToday,
                bannerTitle = "",
                bannerSubtitle = "",
            )
        }

        val oldest = activeMemos.minOfOrNull { it.createdAt } ?: nowMs
        val baseline = memoLastTidiedAt ?: oldest
        val elapsedDays = ((nowMs - baseline).coerceAtLeast(0L) / 86_400_000L).toInt()
        val overThreshold = count >= safeThreshold
        val overDays = safeMaxDays > 0 && elapsedDays >= safeMaxDays
        val needsTidy = overThreshold || overDays

        val (title, subtitle) = when {
            overThreshold -> "未收纳碎碎念已达 $count 条" to
                "已超过你设置的 $safeThreshold 条上限，逐条收纳归档或转成待办吧"
            overDays -> "已有 $elapsedDays 天未收纳碎碎念" to
                "当前有 $count 条未收纳记录（最长每 $safeMaxDays 天提醒一次）"
            else -> "" to ""
        }

        return MemoTidyStatus(
            activeCount = count,
            threshold = safeThreshold,
            maxDays = safeMaxDays,
            elapsedDays = elapsedDays,
            overThreshold = overThreshold,
            overDays = overDays,
            needsTidy = needsTidy,
            snoozedToday = snoozedToday,
            bannerTitle = title,
            bannerSubtitle = subtitle,
        )
    }

    fun formatMemoTime(epochMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val diffMs = (nowMs - epochMs).coerceAtLeast(0L)
        val mins = diffMs / 60_000L
        if (mins < 1L) return "刚刚"
        if (mins < 60L) return "${mins}分钟前"
        val zone = ZoneId.systemDefault()
        val zdt = Instant.ofEpochMilli(epochMs).atZone(zone)
        val nowZdt = Instant.ofEpochMilli(nowMs).atZone(zone)
        val hm = String.format(Locale.ROOT, "%02d:%02d", zdt.hour, zdt.minute)
        val targetDay = formatDayKey(zdt.toLocalDate())
        val today = formatDayKey(nowZdt.toLocalDate())
        return when {
            targetDay == today -> "今天 $hm"
            targetDay == shiftDayKey(today, -1) -> "昨天 $hm"
            zdt.year == nowZdt.year -> "${zdt.monthValue}月${zdt.dayOfMonth}日 $hm"
            else -> "${zdt.year}/${zdt.monthValue}/${zdt.dayOfMonth} $hm"
        }
    }

    // -------------------------------------------------------------------------
    // Decoupled Personal Plans (v6): progress, horizon formatting & legacy migration
    // -------------------------------------------------------------------------

    fun nextMondayDayKey(todayKey: String): String {
        val today = parseDayKey(todayKey)
        val daysUntilNextMonday = ((8 - today.dayOfWeek.value) % 7).let { if (it == 0) 7 else it }
        return formatDayKey(today.plusDays(daysUntilNextMonday.toLong()))
    }

    fun quarterKeyOfDay(dayKey: String): String {
        val d = parseDayKey(dayKey)
        val q = ((d.monthValue - 1) / 3) + 1
        return String.format(Locale.ROOT, "%04d-Q%d", d.year, q)
    }

    fun shiftQuarterKey(quarterKey: String, deltaQuarters: Int): String {
        val m = Regex("""^(\d{4})-Q([1-4])$""").matchEntire(quarterKey)
        val baseYear = m?.groupValues?.get(1)?.toIntOrNull() ?: LocalDate.now().year
        val baseQ = m?.groupValues?.get(2)?.toIntOrNull() ?: (((LocalDate.now().monthValue - 1) / 3) + 1)
        val idx = (baseYear * 4 + (baseQ - 1)) + deltaQuarters
        val y = Math.floorDiv(idx, 4)
        val q = Math.floorMod(idx, 4) + 1
        return String.format(Locale.ROOT, "%04d-Q%d", y, q)
    }

    fun defaultPeriodKeyForHorizon(horizonType: PlanHorizonType, todayKey: String): String? = when (horizonType) {
        PlanHorizonType.OPEN -> null
        PlanHorizonType.MONTH -> monthKeyOfDay(todayKey)
        PlanHorizonType.QUARTER -> quarterKeyOfDay(todayKey)
        PlanHorizonType.YEAR -> parseDayKey(todayKey).year.toString()
        PlanHorizonType.CUSTOM -> shiftDayKey(todayKey, 30)
    }

    fun shiftPlanPeriodKey(horizonType: PlanHorizonType, currentKey: String?, delta: Int, todayKey: String): String? {
        val key = currentKey?.takeIf { it.isNotBlank() } ?: defaultPeriodKeyForHorizon(horizonType, todayKey)
        return when (horizonType) {
            PlanHorizonType.OPEN -> null
            PlanHorizonType.MONTH -> shiftMonthKey(key ?: monthKeyOfDay(todayKey), delta.toLong())
            PlanHorizonType.QUARTER -> shiftQuarterKey(key ?: quarterKeyOfDay(todayKey), delta)
            PlanHorizonType.YEAR -> {
                val yr = key?.toIntOrNull() ?: parseDayKey(todayKey).year
                (yr + delta).coerceIn(2000, 2100).toString()
            }
            PlanHorizonType.CUSTOM -> shiftDayKey(key ?: shiftDayKey(todayKey, 30), delta.toLong() * 7L)
        }
    }

    fun formatPlanHorizonBadge(plan: Plan, todayKey: String): String =
        formatPlanPeriodLabel(plan.horizonType, plan.periodKey, todayKey, isFinished = plan.isCompleted() || plan.status == PlanStatus.ARCHIVED)

    /** Concise optional period tag for Plan rows (returns null for OPEN so rows stay clean). */
    fun planPeriodTag(plan: Plan, todayKey: String): String? {
        if (plan.horizonType == PlanHorizonType.OPEN) return null
        return formatPlanHorizonBadge(plan, todayKey)
    }

    fun buildPlanViewRows(allActivePlans: List<Plan>): PlanViewRows {
        val childrenMap = LinkedHashMap<String, MutableList<Plan>>()
        val topPlans = ArrayList<Plan>()
        for (p in allActivePlans) {
            val pid = p.parentId
            if (pid == null) {
                topPlans.add(p)
            } else {
                childrenMap.getOrPut(pid) { mutableListOf() }.add(p)
            }
        }
        val sortedChildren = childrenMap.mapValues { (_, list) ->
            list.sortedWith(compareBy<Plan> { it.isCompleted() }.thenBy { it.createdAt })
        }
        val pendingTop = sortPlans(topPlans.filter { !it.isCompleted() })
        val doneTop = topPlans.filter { it.isCompleted() }.sortedByDescending { it.doneAt ?: it.updatedAt }
        return PlanViewRows(
            pendingTop = pendingTop,
            doneTop = doneTop,
            childrenByParent = sortedChildren,
        )
    }

    fun formatPlanPeriodLabel(
        horizonType: PlanHorizonType,
        periodKey: String?,
        todayKey: String,
        isFinished: Boolean = false,
    ): String = when (horizonType) {
        PlanHorizonType.OPEN -> "长期"
        PlanHorizonType.MONTH -> {
            val pk = periodKey?.takeIf { it.isNotBlank() } ?: monthKeyOfDay(todayKey)
            val curM = monthKeyOfDay(todayKey)
            val ym = runCatching { YearMonth.parse(pk) }.getOrNull()
            when {
                pk == curM -> "本月"
                pk == shiftMonthKey(curM, 1) -> "下月"
                ym != null && ym.year == parseDayKey(todayKey).year -> "${ym.monthValue}月"
                ym != null -> "${ym.year}年${ym.monthValue}月"
                else -> pk
            }
        }
        PlanHorizonType.QUARTER -> {
            val pk = periodKey?.takeIf { it.isNotBlank() } ?: quarterKeyOfDay(todayKey)
            val curQ = quarterKeyOfDay(todayKey)
            when {
                pk == curQ -> "本季度 · ${pk.substringAfter("-")}"
                pk.startsWith("${parseDayKey(todayKey).year}-") -> pk.substringAfter("-")
                else -> pk.replace("-", " ")
            }
        }
        PlanHorizonType.YEAR -> {
            val yr = periodKey?.toIntOrNull() ?: parseDayKey(todayKey).year
            if (yr == parseDayKey(todayKey).year) "${yr}年度" else "${yr}年"
        }
        PlanHorizonType.CUSTOM -> {
            val pk = periodKey?.takeIf { it.isNotBlank() } ?: return "自定义截止"
            val target = parseDayKey(pk)
            val today = parseDayKey(todayKey)
            if (isFinished) {
                if (target.year == today.year) "截止 ${target.monthValue}/${target.dayOfMonth}"
                else "截止 ${target.year}/${target.monthValue}/${target.dayOfMonth}"
            } else {
                val diff = ChronoUnit.DAYS.between(today, target)
                when {
                    diff == 0L -> "今日截止"
                    diff > 0L && diff <= 60L -> "剩 ${diff} 天"
                    diff > 60L -> "${target.monthValue}/${target.dayOfMonth} 截止"
                    else -> "超期 ${-diff} 天"
                }
            }
        }
    }

    internal fun linkedTodosByPlan(activeTodos: List<Todo>) = activeTodos.asSequence()
        .filter { it.parentId == null && it.planId != null }
        .groupBy { it.planId }

    fun computePlanProgress(plan: Plan, linkedTodos: List<Todo>): PlanProgress {
        val topLinked = linkedTodos.filter { it.deletedAt == null && it.parentId == null }
        val totalT = topLinked.size
        val doneT = topLinked.count { it.done }
        val totalM = plan.milestones.size
        val doneM = plan.milestones.count { it.done }

        if (plan.status == PlanStatus.COMPLETED) {
            val total = totalT + totalM
            val label = when {
                totalT > 0 && totalM > 0 -> "已完成 · 待办 $doneT/$totalT · 里程碑 $doneM/$totalM"
                totalT > 0 -> "已完成 · 待办 $doneT/$totalT"
                totalM > 0 -> "已完成 · 里程碑 $doneM/$totalM"
                else -> "已完成"
            }
            return PlanProgress(done = total, total = total, percent = 100, sourceLabel = label, isManual = total == 0)
        }

        return when {
            totalT > 0 && totalM > 0 -> {
                val done = doneT + doneM
                val total = totalT + totalM
                val pct = ((done * 100f) / total).toInt().coerceIn(0, 100)
                PlanProgress(done, total, pct, "待办 $doneT/$totalT · 里程碑 $doneM/$totalM", isManual = false)
            }
            totalT > 0 -> {
                val pct = ((doneT * 100f) / totalT).toInt().coerceIn(0, 100)
                PlanProgress(doneT, totalT, pct, "待办 $doneT/$totalT", isManual = false)
            }
            totalM > 0 -> {
                val pct = ((doneM * 100f) / totalM).toInt().coerceIn(0, 100)
                PlanProgress(doneM, totalM, pct, "里程碑 $doneM/$totalM", isManual = false)
            }
            else -> {
                val pct = (plan.manualProgress ?: 0).coerceIn(0, 100)
                PlanProgress(pct, 100, pct, if (pct > 0) "手动进度 $pct%" else "尚未拆解步骤", isManual = true)
            }
        }
    }

    fun sortPlans(plans: List<Plan>): List<Plan> =
        plans.sortedWith(
            compareByDescending<Plan> { it.pinned }
                .thenByDescending { it.createdAt },
        )

    /** Pending legacy Week/Month items that can be promoted to first-class Plans or converted to plain todos. */
    fun legacyWeekMonthTodos(todos: List<Todo>): List<Todo> =
        todos.filter {
            it.deletedAt == null &&
                !it.done &&
                it.parentId == null &&
                it.planId == null &&
                (it.planScope == PlanScope.WEEK || it.planScope == PlanScope.MONTH)
        }
}
