package com.self.phonetodo

import com.self.phonetodo.data.FiveMinuteStartupRepository
import com.self.phonetodo.data.PointEvent
import com.self.phonetodo.data.LegacyRewardReplay
import com.self.phonetodo.data.TodoRepository
import com.self.phonetodo.domain.RewardEngine
import com.self.phonetodo.model.DailyReflectionCheckin
import com.self.phonetodo.model.FitnessExerciseType
import com.self.phonetodo.model.Habit
import com.self.phonetodo.model.MealRecord
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PointsRules
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.RewardItem
import com.self.phonetodo.sync.preserveRemoteFields
import com.self.phonetodo.sync.todoCodec
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AutoPointsTests {
    @get:Rule val temp = TemporaryFolder()
    private val day = "2026-12-21"
    private val now = LocalDate.parse(day).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test
    fun historicalDefaultsAllowOnlyManualChangesDuringReplay() {
        val dir = temp.newFolder()
        val rewards = LegacyRewardReplay(dir)
        val todos = TodoRepository(dir)
        rewards.saveMealRewardSettings(true, 7, now)
        assertFalse(rewards.data.value.autoPointsEnabled)
        val task = todos.addTodo("task", rewardPoints = -5)!!
        assertFalse(rewards.applyTodoToggle(todos.toggleTodoDone(task.id, now)!!, day, now).awarded)
        assertTrue(TodoRepository(dir).data.value.todos.single().done)
        assertFalse(rewards.awardForHabitChecked(Habit("h", "habit", rewardPoints = 3), day, now).awarded)
        assertFalse(rewards.awardForPlanCompleted(Plan("p", "plan", rewardPoints = -5), day, now).awarded)
        assertFalse(rewards.awardForMealCreated(MealRecord("m", day, "lunch", now, "meal"), now).awarded)
        assertFalse(rewards.awardDailyThought(day, true, now).awarded)
        assertFalse(rewards.awardTomorrowPlan(day, now).awarded)
        assertFalse(rewards.awardReflection(day, now).awarded)
        assertFalse(rewards.awardFocusReturn(day, now).awarded)
        assertFalse(rewards.settleDailyExercise(day, 45, 25, now).awarded)
        rewards.settlePhoneUsageForDay(day, 1, 60_000L, force = true, nowMs = now)
        assertTrue(rewards.data.value.settledUsageDays.isEmpty())
        assertTrue(rewards.data.value.ledger.isEmpty())
        val manual = rewards.triggerManualRule("rule_manual_study", day, nowMs = now).getOrThrow()
        rewards.addCustomBonus("adjust", -1, dayKey = day, nowMs = now + 1).getOrThrow()
        assertEquals(manual.pointsDelta - 1, rewards.data.value.availableBalance())
        assertTrue(rewards.revokeEntry(manual.id, now + 2))
        assertEquals(1, rewards.data.value.activeLedger().size)
    }

    @Test
    fun reactivationSkipsPriorDaysWeeksAndExpiredTimers() {
        val dir = temp.newFolder()
        val rewards = LegacyRewardReplay(dir)
        val old = "2026-12-20"
        rewards.setAutoPointsEnabled(true, now - 172_800_000L)
        rewards.setAutoPointsEnabled(false, now - 86_400_000L)
        rewards.saveFitnessGoalSettings(
            exerciseType = FitnessExerciseType.AEROBIC, weeklyAerobicMinutes = 30, weeklyStrengthSessions = 0,
            weeklyRewardEnabled = true, weeklyRewardPoints = 25, todayKey = old, nowMs = now - 86_400_000L,
        )
        val checkins = listOf(DailyReflectionCheckin("old", old, aerobicMinutes = 90, completedAt = now - 86_400_000L))
        assertTrue(rewards.settleCompletedFitnessWeeks(checkins, day, now).newEntries.isEmpty())
        val timer = FiveMinuteStartupRepository(dir)
        timer.start("a", now - 600_000L)
        timer.tick(day, now - 1)
        rewards.setAutoPointsEnabled(true, now)
        timer.tick(day, now + 1)
        assertTrue(rewards.settleCompletedFitnessWeeks(checkins, day, now + 1).newEntries.isEmpty())
        assertTrue(rewards.data.value.settledFitnessWeeks.isEmpty())
        rewards.settlePhoneUsageForDay(old, 1, 60_000L, force = true, nowMs = now + 1)
        assertTrue(rewards.data.value.settledUsageDays.isEmpty())
        rewards.applyEvents(listOf(PointEvent("", old, "focus", 9, true, source = "focus-daily:$old")), now + 1)
        assertFalse(rewards.awardReflection(old, now + 1).awarded)
        assertTrue(rewards.data.value.ledger.isEmpty())
        assertTrue(rewards.awardDailyThought(day, true, now + 1).awarded)
        val history = rewards.data.value.ledger
        rewards.setAutoPointsEnabled(false, now + 2)
        rewards.awardDailyThought(day, false, now + 3)
        assertEquals(history, LegacyRewardReplay(dir).data.value.ledger)
    }

    @Test
    fun oldMealDeletesAndPastDayEditsDoNotRevokeOrGrantAfterReactivation() {
        val rewards = LegacyRewardReplay(temp.newFolder())
        val previousDay = "2026-12-20"
        val previousTime = now - 86_400_000L
        rewards.saveMealRewardSettings(true, 8, previousTime)
        rewards.setAutoPointsEnabled(true, previousTime)
        val meal = MealRecord("m", previousDay, "lunch", previousTime, "meal")
        assertTrue(rewards.awardForMealCreated(meal, previousTime).awarded)
        assertTrue(rewards.awardDailyThought(previousDay, true, previousTime).awarded)
        val prior = rewards.data.value.ledger
        rewards.setAutoPointsEnabled(false, previousTime + 1)
        rewards.revokeForMealDeleted(meal.id, previousTime + 2)
        rewards.setAutoPointsEnabled(true, now)
        rewards.revokeForMealDeleted(meal.id, now + 1)
        rewards.awardDailyThought(previousDay, false, now + 1)
        assertFalse(rewards.settleDailyExercise(previousDay, 60, 30, now + 1).awarded)
        assertEquals(prior, rewards.data.value.ledger)
        assertTrue(rewards.settleDailyExercise(day, 60, 30, now + 1).awarded)
    }

    @Test
    fun disablingSurvivesSyncAndKeepsCustomSettingsAndCatalog() {
        val rewards = LegacyRewardReplay(temp.newFolder())
        val initial = rewards.data.value.pointsRules
        rewards.savePointsRules(initial.copy(reflection = initial.reflection.copy(points = 27)), now)
        rewards.setAutoPointsEnabled(true, now)
        val enabled = rewards.data.value
        assertEquals(now, enabled.pointsRules.autoSince)
        rewards.setAutoPointsEnabled(false, now)
        val paused = rewards.data.value
        rewards.savePointsRules(enabled.pointsRules, now + 1)
        assertEquals(paused, rewards.data.value)
        assertTrue(paused.pointsRules.updatedAt > enabled.pointsRules.updatedAt)
        assertEquals(27, paused.pointsRules.reflection.points)
        assertEquals(0L, PointsRules(autoSince = -1).normalized().autoSince)
        assertEquals(253_402_300_799_999L, PointsRules(autoSince = Long.MAX_VALUE).normalized().autoSince)
        assertFalse(RewardEngine.merge(enabled, paused, now).autoPointsEnabled)
        assertFalse(RewardEngine.merge(paused, enabled, now).autoPointsEnabled)
        val remote = todoCodec.parseToJsonElement("""{"pointsRules":{"autoSince":$now,"unknown":"keep"}}""")
        val projected = preserveRemoteFields(todoCodec.encodeToJsonElement(RewardData.serializer(), paused), remote)
        val rules = projected.jsonObject.getValue("pointsRules").jsonObject
        assertFalse("autoSince" in rules)
        assertEquals("keep", rules.getValue("unknown").jsonPrimitive.content)
        val personal = rewards.saveRewardItem(RewardItem("mine", "电影票", 40), now)
        assertTrue(personal in rewards.data.value.redeemableRewards())
        assertTrue(rewards.data.value.activeRewards().any { it.id == "reward_short_video" })
        assertFalse(rewards.data.value.redeemableRewards().any { it.id == "reward_short_video" || it.globalUnlock })
    }
}
