package com.self.phonetodo

import com.self.phonetodo.data.JournalRepository
import com.self.phonetodo.data.LegacyRewardReplay
import com.self.phonetodo.data.TodoRepository
import com.self.phonetodo.domain.FocusClock
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.ReminderCalculator
import com.self.phonetodo.domain.dailyReminders
import com.self.phonetodo.model.AppSettings
import com.self.phonetodo.model.FocusTracker
import com.self.phonetodo.model.Habit
import com.self.phonetodo.model.HabitFrequencyKind
import com.self.phonetodo.model.JournalData
import com.self.phonetodo.model.PlanScope
import com.self.phonetodo.model.ReflectionTopic
import com.self.phonetodo.model.Reminder
import com.self.phonetodo.model.RewardRule
import com.self.phonetodo.model.RewardTriggerKind
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.ui.components.parsePointsInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class TodoV246RegressionTests {

    @Test
    fun completedTodayUsesDoneAtAndNeverLeaksPastYearOrFutureItems() {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.of(2026, 6, 10)
        val todayKey = today.toString()
        val todayNoon = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val yesterdayNoon = today.minusDays(1).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val tomorrowNoon = today.plusDays(1).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

        val doneToday = Todo(
            id = "t1",
            text = "Done today",
            done = true,
            doneAt = todayNoon,
            planScope = PlanScope.DAY,
            planTarget = today.plusDays(3).toString(),
        )
        val doneYesterday = Todo(
            id = "t2",
            text = "Done yesterday",
            done = true,
            doneAt = yesterdayNoon,
            planScope = PlanScope.DAY,
            planTarget = todayKey,
        )
        val doneTomorrow = Todo(
            id = "t3",
            text = "Done tomorrow",
            done = true,
            doneAt = tomorrowNoon,
            planScope = PlanScope.DAY,
            planTarget = todayKey,
        )
        val legacyNoDoneAtToday = Todo(
            id = "t4",
            text = "Legacy done without doneAt",
            done = true,
            doneAt = null,
            planScope = PlanScope.DAY,
            planTarget = todayKey,
        )
        val legacyNoDoneAtFuture = Todo(
            id = "t5",
            text = "Legacy done future",
            done = true,
            doneAt = null,
            planScope = PlanScope.DAY,
            planTarget = today.plusDays(5).toString(),
        )

        val all = listOf(doneToday, doneYesterday, doneTomorrow, legacyNoDoneAtToday, legacyNoDoneAtFuture)
        val byId = all.associateBy { it.id }

        assertTrue(PlannerEngine.isCompletedOnDay(doneToday, todayKey, byId))
        assertFalse(PlannerEngine.isCompletedOnDay(doneYesterday, todayKey, byId))
        assertFalse(PlannerEngine.isCompletedOnDay(doneTomorrow, todayKey, byId))
        assertTrue(PlannerEngine.isCompletedOnDay(legacyNoDoneAtToday, todayKey, byId))
        assertFalse(PlannerEngine.isCompletedOnDay(legacyNoDoneAtFuture, todayKey, byId))
    }

    @Test
    fun malformedReminderDateReturnsNullAndDoesNotLeakIntoToday() {
        val badReminder = Reminder(date = "not-a-date", time = "09:00", timeZone = "UTC", nextAt = null)
        val badTodo = Todo(id = "bad", text = "Bad anchor", reminder = badReminder)
        val today = LocalDate.of(2026, 6, 10)
        val nowMs = today.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        assertNull(ReminderCalculator.anchorEpochMsOrNull(badReminder))
        assertNull(ReminderCalculator.displayEpochMsOrNull(badReminder))
        assertNull(ReminderCalculator.nextOccurrence(badReminder, nowMs))
        assertNull(PlannerEngine.scheduledDay(badTodo))
        assertFalse(PlannerEngine.isTodayPendingTodo(badTodo, today.toString(), mapOf(badTodo.id to badTodo)))
        assertEquals(2, PlannerEngine.todoRangeIndex(badTodo, today.toString(), mapOf(badTodo.id to badTodo)))
    }

    @Test
    fun subtaskInheritsParentDayInsteadOfCopyingDayScope() {
        val dir = Files.createTempDirectory("subtask_inherit").toFile()
        try {
            val repo = TodoRepository(dir)
            val today = LocalDate.of(2026, 6, 10).toString()
            val nextWeek = LocalDate.of(2026, 6, 17).toString()
            val parent = repo.addTodo(
                text = "Parent task",
                planScope = PlanScope.DAY,
                planTarget = today,
            )!!
            val child = repo.addSubtask(parent.id, "Child task")!!

            assertNull(child.planScope)
            assertNull(child.planTarget)

            // Both parent and child appear in Today before rescheduling
            val beforeMap = repo.data.value.activeTodos().associateBy { it.id }
            assertEquals(0, PlannerEngine.todoRangeIndex(beforeMap[parent.id]!!, today, beforeMap))
            assertEquals(0, PlannerEngine.todoRangeIndex(beforeMap[child.id]!!, today, beforeMap))

            // Postponing parent to next week moves the child out of Today automatically
            repo.setTodoPlan(parent.id, PlanScope.DAY, nextWeek)
            val afterMap = repo.data.value.activeTodos().associateBy { it.id }
            assertEquals(1, PlannerEngine.todoRangeIndex(afterMap[parent.id]!!, today, afterMap))
            assertEquals(1, PlannerEngine.todoRangeIndex(afterMap[child.id]!!, today, afterMap))
            assertFalse(PlannerEngine.isTodayPendingTodo(afterMap[child.id]!!, today, afterMap))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun movingTodoToBacklogClearsActiveReminderSoItLeavesToday() {
        val dir = Files.createTempDirectory("backlog_clear_rem").toFile()
        try {
            val repo = TodoRepository(dir)
            val today = LocalDate.of(2026, 6, 10).toString()
            val reminder = Reminder(date = today, time = "14:00", timeZone = ZoneId.systemDefault().id)
            val todo = repo.addTodo(
                text = "Task with reminder",
                reminder = reminder,
                planScope = PlanScope.DAY,
                planTarget = today,
            )!!
            assertNotNull(todo.reminder)

            repo.setTodoPlan(todo.id, PlanScope.BACKLOG, null)
            val updated = repo.data.value.todos.first { it.id == todo.id }
            assertEquals(PlanScope.BACKLOG, updated.planScope)
            assertNull(updated.planTarget)
            assertNull(updated.reminder)
            assertEquals(2, PlannerEngine.todoRangeIndex(updated, today, mapOf(updated.id to updated)))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun habitCheckBlocksFutureUnscheduledAndArchivedHabitsAndEmptyWeekdaysMeansDaily() {
        val dir = Files.createTempDirectory("habit_guard").toFile()
        try {
            val repo = TodoRepository(dir)
            val zone = ZoneId.systemDefault()
            // 2026-06-10 is Wednesday (dayOfWeek = 3)
            val today = LocalDate.of(2026, 6, 10)
            val now = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

            val monOnly = repo.addHabit(
                name = "Monday habit",
                frequencyKind = HabitFrequencyKind.WEEKDAYS,
                weekdays = listOf(1),
            )!!
            val emptyWeekdays = repo.addHabit(
                name = "Empty weekdays habit",
                frequencyKind = HabitFrequencyKind.WEEKDAYS,
                weekdays = emptyList(),
                reminderTime = "09:00",
            )!!
            val archived = repo.addHabit(name = "Archived habit")!!
            repo.updateHabit(archived.copy(archived = true))

            // Future date blocked
            repo.toggleHabitCheck(emptyWeekdays.id, today.plusDays(1).toString(), now = now + 2)
            assertFalse(today.plusDays(1).toString() in repo.data.value.habits.first { it.id == emptyWeekdays.id }.completedDates)

            // Unscheduled weekday blocked (Wednesday for a Monday-only habit)
            repo.toggleHabitCheck(monOnly.id, today.toString(), now = now + 3)
            assertFalse(today.toString() in repo.data.value.habits.first { it.id == monOnly.id }.completedDates)

            // Archived habit blocked
            repo.toggleHabitCheck(archived.id, today.toString(), now = now + 4)
            assertFalse(today.toString() in repo.data.value.habits.first { it.id == archived.id }.completedDates)

            // Empty weekdays list is scheduled every day in both PlannerEngine and dailyReminders
            assertTrue(PlannerEngine.isHabitScheduledOnDay(emptyWeekdays, today.toString()))
            val triggers = dailyReminders(
                data = TodoData(habits = listOf(emptyWeekdays)),
                journals = JournalData(reflectionReminderUpdatedAt = 1L), // reflection explicitly off
                settings = AppSettings(),
                day = today,
                zone = zone,
            )
            assertEquals(1, triggers.size)
            assertEquals(emptyWeekdays.id, triggers.first().habitId)

            // Valid today check succeeds
            assertTrue(repo.toggleHabitCheck(emptyWeekdays.id, today.toString(), now = now + 5))
            assertTrue(today.toString() in repo.data.value.habits.first { it.id == emptyWeekdays.id }.completedDates)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun focusClockFloorsSubMinuteSecondsWithoutRoundingUp() {
        val start = 1_700_000_000_000L
        val tracker = FocusTracker(
            dayKey = "2026-06-10",
            monthKey = "2026-06",
            todaySeconds = 0,
            monthSeconds = 0,
            runningStartedAt = start,
            pointsPerMinute = 1,
        )
        // 59.9 seconds must floor to 59s, never round up to 60s
        assertEquals(59L, FocusClock.elapsed(tracker, start + 59_900L))
        val stopped = FocusClock.stop(tracker, start + 59_900L)
        assertEquals(59L, stopped.todaySeconds)
        assertEquals(59L, stopped.monthSeconds)
        assertNull(stopped.runningStartedAt)
    }

    @Test
    fun reflectionBlocksFutureDatesAndTopicUpdatePatchesFieldsAndSoftDeletePreservesHistory() {
        val dir = Files.createTempDirectory("reflection_v246").toFile()
        try {
            val journals = JournalRepository(dir)
            val rewards = LegacyRewardReplay(dir)
            rewards.setAutoPointsEnabled(true, 1L)
            val zone = ZoneId.systemDefault()
            val today = LocalDate.of(2026, 6, 10)
            val now = today.atTime(21, 0).atZone(zone).toInstant().toEpochMilli()

            val topic = ReflectionTopic(
                id = "topic_1",
                name = "今日收获",
                prompt = "最值得记住的瞬间",
                points = 5,
                order = 0,
                createdAt = now,
                updatedAt = now,
            )
            journals.saveTopic(topic, now)

            // Future date is rejected
            assertFalse(journals.saveReflection("topic_1", today.plusDays(1).toString(), "未来内容", now + 1))
            assertTrue(journals.data.value.entries.isEmpty())

            // Today succeeds without paying out, even with legacy points enabled.
            assertTrue(journals.saveReflection("topic_1", today.toString(), "今天专注完成了任务", now + 2))
            assertEquals(1, journals.data.value.activeEntries().size)

            assertTrue(rewards.data.value.ledger.isEmpty())

            // Field-patching update preserves prompt when only renaming
            assertTrue(journals.updateTopic("topic_1", now + 3) { it.copy(name = "每日复盘") })
            val patched = journals.data.value.reflectionTopics.first { it.id == "topic_1" }
            assertEquals("每日复盘", patched.name)
            assertEquals("最值得记住的瞬间", patched.prompt)

            // Soft-deleting topic sets tombstone while preserving historical entry
            assertNotNull(journals.deleteTopic("topic_1", now + 4))
            val deleted = journals.data.value.reflectionTopics.first { it.id == "topic_1" }
            assertNotNull(deleted.deletedAt)
            assertEquals(1, journals.data.value.activeEntries().size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun phoneUsageSettlementSkipsWhenNoDataAndRejectsNonPositiveUsageRules() {
        val dir = Files.createTempDirectory("reward_v246").toFile()
        try {
            val rewards = LegacyRewardReplay(dir)
            rewards.setAutoPointsEnabled(true, 1L)
            val yesterday = "2026-06-09"
            val now = Instant.parse("2026-06-10T08:00:00Z").toEpochMilli()

            // Fresh install with no collected usage data must NOT award phantom points even when force = true
            val emptyResult = rewards.settlePhoneUsageForDay(
                targetDayKey = yesterday,
                unlocks = 0,
                screenMillis = 0L,
                force = true,
                nowMs = now,
                hasData = false,
            )
            assertEquals(0, emptyResult.totalPoints)
            assertTrue(rewards.data.value.activeLedger().isEmpty())

            // Reject non-positive PHONE_USAGE rules
            val invalidRule = RewardRule(
                id = "bad_usage_rule",
                name = "无效手机规则",
                points = -5,
                triggerKind = RewardTriggerKind.PHONE_USAGE,
            )
            assertNull(rewards.saveRule(null, invalidRule))
            assertTrue(rewards.data.value.rules.none { it.id == "bad_usage_rule" })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun parsePointsInputRejectsStandaloneMinusAndDisallowedNegatives() {
        assertEquals(0, parsePointsInput("", allowNegative = true))
        assertEquals(12, parsePointsInput("12", allowNegative = false))
        assertEquals(-5, parsePointsInput("-5", allowNegative = true))
        assertNull(parsePointsInput("-", allowNegative = true))
        assertNull(parsePointsInput("-5", allowNegative = false))
        assertNull(parsePointsInput("12a", allowNegative = true))
    }
}
