package com.self.phonetodo

import com.self.phonetodo.coordinators.ReflectionCoordinator
import com.self.phonetodo.data.FiveMinuteStartupRepository
import com.self.phonetodo.data.JournalRepository
import com.self.phonetodo.data.LegacyRewardReplay
import com.self.phonetodo.data.RewardRepository
import com.self.phonetodo.data.SettingsRepository
import com.self.phonetodo.data.ThoughtRepository
import com.self.phonetodo.data.TodoRepository
import com.self.phonetodo.model.FitnessExerciseType
import com.self.phonetodo.model.FocusTracker
import com.self.phonetodo.model.JournalMood
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RewardRetirementTests {
    @get:Rule val temp = TemporaryFolder()
    private val day = "2026-12-21"
    private val now = LocalDate.parse(day).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test
    fun historicalFlagsCannotRestartScoringAndHistoryRemainsByteExact() {
        val dir = temp.newFolder()
        val legacy = LegacyRewardReplay(dir)
        legacy.setAutoPointsEnabled(true, 1L)
        legacy.addCustomBonus("历史", 80, dayKey = day, nowMs = now).getOrThrow()
        legacy.toggleRuleEnabled("rule_penalty_fingers", true, now)
        legacy.triggerManualRule("rule_penalty_fingers", day, nowMs = now).getOrThrow()
        legacy.saveMealRewardSettings(true, 5, now)
        legacy.saveFitnessGoalSettings(
            FitnessExerciseType.AEROBIC, 60, 1, weeklyRewardEnabled = true,
            weeklyRewardPoints = 15, todayKey = day, nowMs = now,
        )
        val file = File(dir, "rewards.json")
        val before = file.readBytes()
        val archive = RewardRepository(dir)
        assertTrue(archive.data.value.autoPointsEnabled)
        assertEquals(legacy.data.value, archive.data.value)
        val todos = TodoRepository(dir)
        val task = todos.addTodo("Task", rewardPoints = -8)!!
        val habit = todos.addHabit("Habit", rewardPoints = 7, reminderTime = "09:00")!!
        val plan = todos.addPlan("Plan", rewardPoints = 6)!!
        val done = todos.toggleTodoDone(task.id, now)!!
        assertTrue(todos.undoTodoToggle(done, now + 1))
        assertTrue(todos.toggleHabitCheck(habit.id, day, now))
        assertNotNull(todos.togglePlanDone(plan.id, now))
        assertEquals(-8, TodoRepository(dir).data.value.todos.single().rewardPoints)
        assertEquals("09:00", TodoRepository(dir).data.value.habits.single().reminderTime)

        val journals = JournalRepository(dir)
        journals.setReflectionReminder("20:10", now)
        val review = ReflectionCoordinator(journals, archive)
        review.saveDailyCheckin(LocalDate.now().toString(), 1, 50, 20, "walking", true, true)
        journals.saveDailyThought(day, "question", "yes", now)
        journals.saveTomorrowPlan(day, "plan", now)
        assertEquals("20:10", JournalRepository(dir).data.value.reflectionReminderTime)
        val journalBefore = journals.data.value
        val ideas = ThoughtRepository(dir)
        val idea = ideas.addThought("idea", nowMs = now)!!
        ideas.updateThought(idea.id, "changed", "new", false, now + 1)
        assertEquals(journalBefore, JournalRepository(dir).data.value)

        val settings = SettingsRepository(dir)
        val old = FocusTracker("2026-12-20", todaySeconds = 1800, pointsPerMinute = 2, settledDays = listOf("2026-12-19"))
        settings.update { it.copy(focusTracker = old) }
        settings.updateFocus(now)
        assertEquals(day, settings.settings.value.focusTracker.dayKey)
        assertEquals(old.settledDays, settings.settings.value.focusTracker.settledDays)
        val timer = FiveMinuteStartupRepository(dir)
        timer.start(task.id, now - 360_000)
        timer.tick(day, now)
        assertEquals(legacy.data.value, RewardRepository(dir).data.value)
        assertArrayEquals(before, file.readBytes())
    }

    @Test
    fun weeklyExerciseGoalCanStillChangeWithoutTouchingLegacyRewardsOrLedger() {
        val dir = temp.newFolder()
        val legacy = LegacyRewardReplay(dir)
        legacy.setAutoPointsEnabled(true, 1L)
        legacy.awardReflection(day, now)
        val archive = RewardRepository(dir)
        val before = archive.data.value
        val goal = before.fitnessGoal
        val next = goal.copy(
            weeklyAerobicMinutes = 100,
            updatedAt = now + 1,
            version = goal.version + 1,
        )
        var syncs = 0
        archive.onDataMutated = { _, sync -> if (sync) syncs++ }
        repeat(2) {
            archive.saveExerciseGoal(goal.resolvedExerciseType(), 100, goal.weeklyStrengthSessions, now + 1)
        }
        assertEquals(before.copy(fitnessGoal = next), RewardRepository(dir).data.value)
        assertEquals(1, syncs)
    }

    @Test
    fun editReviewKeepsOtherFieldsAndRejectsStaleOrDeletedNotes() {
        val dir = temp.newFolder()
        val journals = JournalRepository(dir)
        val review = ReflectionCoordinator(journals, RewardRepository(dir))
        val initial = journals.addEntry(day, "title", "body", JournalMood.CALM, now)!!
        assertTrue(review.updateNote(initial, "changed", "new", "tomorrow"))
        val saved = journals.data.value.entries.single()
        assertEquals(initial.copy(title = "changed", content = "new", tomorrowOneThing = "tomorrow", updatedAt = saved.updatedAt), saved)
        assertTrue(saved.updatedAt > initial.updatedAt)
        assertFalse(review.updateNote(initial, "stale", "stale", ""))
        assertEquals(saved, journals.data.value.entries.single())
        journals.deleteEntry(saved.id)
        assertFalse(review.updateNote(saved, "stale", "stale", ""))
        assertTrue(JournalRepository(dir).data.value.activeEntries().isEmpty())
    }
}
