package com.self.phonetodo

import com.self.phonetodo.data.RewardRepository
import com.self.phonetodo.domain.ExerciseRewardEngine
import com.self.phonetodo.domain.FiveMinuteStartupEngine
import com.self.phonetodo.domain.FiveMinuteStartupStatus
import com.self.phonetodo.domain.PointsRuleKeys
import com.self.phonetodo.domain.PointsRulesEngine
import com.self.phonetodo.domain.RewardEngine
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.PointsRules
import java.nio.file.Files
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpgradeFeatureTests {
    private val json = Json { encodeDefaults = true; prettyPrint = false; ignoreUnknownKeys = true }

    @Test
    fun pointsRules_haveFrozenDefaultsAndStableJsonShape() {
        val data = RewardData()
        val obj = json.encodeToString(RewardData.serializer(), data)
        assertTrue(obj.contains("\"pointsRules\""))
        assertFalse(obj.contains("\"autoSince\""))
        assertFalse(data.autoPointsEnabled)
        assertEquals(20, data.pointsRules.dailyThought.points)
        assertEquals(2, data.pointsRules.sedentaryRecovery.dailyLimit)
        assertTrue(obj.indexOf("reflection") < obj.indexOf("dailyThought"))
        assertTrue(obj.indexOf("dailyThought") < obj.indexOf("sedentaryRecovery"))
    }

    @Test
    fun pointsRuleAward_isIdempotentAndHonorsDailyLimit() {
        var data = RewardData(pointsRules = PointsRules(autoSince = 1L))
        val first = PointsRulesEngine.award(
            data, PointsRuleKeys.DAILY_THOUGHT, "2026-12-20", PointsRuleKeys.dailyThought("2026-12-20"), "每日思考完成", nowMs = 10L,
        )
        data = first.data
        assertTrue(first.awarded)
        val retry = PointsRulesEngine.award(
            data, PointsRuleKeys.DAILY_THOUGHT, "2026-12-20", PointsRuleKeys.dailyThought("2026-12-20"), "每日思考完成", nowMs = 11L,
        )
        assertFalse(retry.awarded)
        assertEquals(1, retry.data.activeLedger().size)
    }

    @Test
    fun fiveMinuteStartup_requiresExplicitChoiceAndStableSourceKey() {
        val session = FiveMinuteStartupEngine.start("todo-1", 1_000L)
        assertEquals(FiveMinuteStartupStatus.RUNNING, session.status)
        val completed = FiveMinuteStartupEngine.tick(session, 301_000L)
        assertEquals(FiveMinuteStartupStatus.CHOOSE_NEXT, completed.status)
        assertTrue(FiveMinuteStartupEngine.canAwardPoints(completed, 301_000L))
        val formal = FiveMinuteStartupEngine.chooseFormalFocus(completed, true)
        assertEquals(FiveMinuteStartupStatus.FORMAL_FOCUS, formal.status)
        assertTrue(formal.formalFocusCounted)
        assertEquals("focus-start-5m:todo-1:1000", formal.sourceKey)
    }

    @Test
    fun exerciseTiers_onlySupplementTheHighestDailyTier() {
        var data = RewardData(pointsRules = PointsRules(autoSince = 1L))
        val first = ExerciseRewardEngine.settleDay(data, "2026-12-20", 15, 1L)
        data = first.data
        assertEquals(5, first.newEntries.single().pointsDelta)
        val second = ExerciseRewardEngine.settleDay(data, "2026-12-20", 30, 2L)
        assertEquals(5, second.newEntries.single().pointsDelta)
        val retry = ExerciseRewardEngine.settleDay(second.data, "2026-12-20", 30, 3L)
        assertTrue(retry.newEntries.isEmpty())
    }

    @Test
    fun repositoryCatalogUpsert_doesNotDuplicateDefaults() {
        val dir = Files.createTempDirectory("reward-upsert").toFile()
        val first = RewardRepository(dir)
        val size = first.data.value.activeRewards().size
        val second = RewardRepository(dir)
        assertEquals(size, second.data.value.activeRewards().size)
        val canonical = second.data.value.activeRewards().associateBy { it.id }
        assertEquals(true, canonical.getValue("reward_short_video").globalUnlock)
        assertEquals(20, canonical.getValue("reward_short_video").durationMinutes)
        assertEquals(true, canonical.getValue("reward_interest_time").globalUnlock)
        assertEquals(30, canonical.getValue("reward_interest_time").durationMinutes)
        assertEquals(false, canonical.getValue("reward_project_materials").globalUnlock)
        assertEquals(0, canonical.getValue("reward_project_materials").durationMinutes)
        assertTrue(canonical.values.all { !it.oneOff })
        assertNotNull(canonical["reward_interest_time"])
    }

    @Test
    fun pointsRulesLww_andCustomExerciseTiersWorkAcrossSync() {
        val older = RewardData(
            pointsRules = com.self.phonetodo.model.PointsRules(
                reflection = com.self.phonetodo.model.ReflectionPointsRule(enabled = true, points = 25),
                updatedAt = 100L,
            ),
        )
        val newer = RewardData(
            pointsRules = com.self.phonetodo.model.PointsRules(
                reflection = com.self.phonetodo.model.ReflectionPointsRule(enabled = false, points = 10),
                updatedAt = 200L,
            ),
        )
        val merged = RewardEngine.merge(older, newer, nowMs = 300L)
        assertFalse(merged.pointsRules.reflection.enabled)
        assertEquals(10, merged.pointsRules.reflection.points)

        val customGoal = com.self.phonetodo.model.FitnessGoalSettings(
            dailyTiers = listOf(
                com.self.phonetodo.model.ExerciseTier(45, 18),
                com.self.phonetodo.model.ExerciseTier(20, 8),
            ),
        )
        val settled = ExerciseRewardEngine.settleDay(RewardData(fitnessGoal = customGoal, pointsRules = PointsRules(autoSince = 1L)), "2026-12-20", 45, 10L)
        assertEquals(18, settled.newEntries.single().pointsDelta)
    }

    @Test
    fun dailyExerciseRateAndAnaerobicBonus_areEditableAndIdempotent() {
        var data = RewardData(pointsRules = PointsRules(autoSince = 1L))
        val first = ExerciseRewardEngine.settleDailyExercise(data, "2026-12-21", totalMinutes = 25, anaerobicMinutes = 20, nowMs = 100L)
        assertEquals(20, first.newEntries.sumOf { it.pointsDelta })
        data = first.data

        val retry = ExerciseRewardEngine.settleDailyExercise(data, "2026-12-21", totalMinutes = 25, anaerobicMinutes = 20, nowMs = 101L)
        assertTrue(retry.newEntries.isEmpty())

        val more = ExerciseRewardEngine.settleDailyExercise(data, "2026-12-21", totalMinutes = 35, anaerobicMinutes = 30, nowMs = 102L)
        assertEquals(5, more.newEntries.single().pointsDelta)
        assertEquals(1, more.data.activeLedger().count { it.sourceKey == "exercise-day:2026-12-21:anaerobic" })

        val customGoal = com.self.phonetodo.model.FitnessGoalSettings(
            dailyRateEnabled = true,
            dailyUnitMinutes = 15,
            dailyUnitPoints = 8,
            anaerobicEnabled = true,
            anaerobicMinMinutes = 30,
            anaerobicPoints = 12,
        )
        val c1 = ExerciseRewardEngine.settleDailyExercise(RewardData(fitnessGoal = customGoal, pointsRules = PointsRules(autoSince = 1L)), "2026-12-22", 30, 25, 200L)
        assertEquals(16, c1.newEntries.sumOf { it.pointsDelta })
        val c2 = ExerciseRewardEngine.settleDailyExercise(c1.data, "2026-12-22", 45, 30, 201L)
        assertEquals(20, c2.newEntries.sumOf { it.pointsDelta })
    }
}
