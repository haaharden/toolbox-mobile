package com.self.phonetodo

import com.self.phonetodo.data.JournalRepository
import com.self.phonetodo.data.MealLifecycleEvent
import com.self.phonetodo.data.MealRepository
import com.self.phonetodo.data.LegacyRewardReplay
import com.self.phonetodo.domain.JournalEngine
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.RewardEngine
import com.self.phonetodo.model.DailyReflectionCheckin
import com.self.phonetodo.model.FitnessExerciseType
import com.self.phonetodo.model.FitnessGoalSettings
import com.self.phonetodo.model.MealData
import com.self.phonetodo.model.MealRewardSettings
import com.self.phonetodo.model.MealType
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.RewardLedgerKind
import com.self.phonetodo.model.dailyCheckinId
import com.self.phonetodo.sync.TodoCloud
import com.self.phonetodo.sync.decodeRemote
import com.self.phonetodo.sync.mergeProjection
import com.self.phonetodo.sync.preserveRemoteFields
import com.self.phonetodo.sync.todoCodec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

class MealAndFitnessPointsTests {
    @get:Rule val temp = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val json = Json
    private val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x00, 0xFF.toByte(), 0xD9.toByte())

    private fun at(date: String, hour: Int = 12, minute: Int = 0): Long =
        LocalDate.parse(date).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun goldenContractFixture_legacyMergeAndBoundaryClamps() {
        val fixture = json.parseToJsonElement(File("contract/golden/meal-fitness-points.json").readText()).jsonObject

        // 1. Legacy compatibility
        val legacy = fixture.getValue("legacyCompatibility").jsonObject
        val decodedLegacy = decodeRemote(legacy.getValue("input").jsonObject, RewardData.serializer(), RewardData())
        assertEquals(
            json.decodeFromString(MealRewardSettings.serializer(), legacy.getValue("expectedMealReward").toString()),
            decodedLegacy.mealReward,
        )
        assertEquals(
            json.decodeFromString(FitnessGoalSettings.serializer(), legacy.getValue("expectedFitnessGoal").toString()),
            decodedLegacy.fitnessGoal,
        )
        assertEquals(emptyList<String>(), decodedLegacy.settledFitnessWeeks)

        // 2. Commutative & idempotent merge + concurrent v1/v2 week dedup
        val now = fixture.getValue("nowMs").jsonPrimitive.long
        val mc = fixture.getValue("mergeCase").jsonObject
        val left = decodeRemote(mc.getValue("left").jsonObject, RewardData.serializer(), RewardData())
        val right = decodeRemote(mc.getValue("right").jsonObject, RewardData.serializer(), RewardData())
        val expected = decodeRemote(mc.getValue("expected").jsonObject, RewardData.serializer(), RewardData())
        val ab = RewardEngine.merge(left, right, now)
        val ba = RewardEngine.merge(right, left, now)
        assertEquals("left + right", expected, ab)
        assertEquals("right + left", expected, ba)
        assertEquals("idempotent", expected, RewardEngine.merge(expected, expected, now))
        assertEquals(mc.getValue("expectedBalance").jsonPrimitive.int, ab.availableBalance())

        // 3. Boundary clamps & malformed week filtering
        val bc = fixture.getValue("boundaryClampCase").jsonObject
        val clampedInput = decodeRemote(bc.getValue("input").jsonObject, RewardData.serializer(), RewardData())
        val clampedMerged = RewardEngine.merge(clampedInput, RewardData(), now)
        assertEquals(bc.getValue("expectedMealPoints").jsonPrimitive.int, clampedMerged.mealReward.points)
        assertEquals(
            json.decodeFromString(FitnessGoalSettings.serializer(), bc.getValue("expectedFitnessGoal").toString()),
            clampedMerged.fitnessGoal,
        )
        assertEquals(
            bc.getValue("expectedSettledFitnessWeeks").jsonArray.map { it.jsonPrimitive.content },
            clampedMerged.settledFitnessWeeks,
        )

        // 4. Unknown remote fields preserved on mergeProjection / preserveRemoteFields
        val remoteWithUnknown = json.parseToJsonElement(
            """{
                "version":1,
                "rules":[],
                "rewards":[],
                "ledger":[],
                "settledUsageDays":[],
                "mealReward":{"enabled":true,"points":7,"updatedAt":500,"desktopExt":"keep-me"},
                "fitnessGoal":{"version":2,"exerciseType":"aerobic","weeklyAerobicMinutes":120,"weeklyStrengthSessions":2,"weeklyAerobicIdealMinutes":180,"weeklyStrengthIdealSessions":3,"weeklyRewardEnabled":true,"weeklyRewardPoints":25,"rewardStartWeek":"2026-W50","updatedAt":500,"winNote":"keep"},
                "settledFitnessWeeks":["2026-W50@v1"]
            }""",
        ).jsonObject
        val mergedProj = preserveRemoteFields(
            todoCodec.encodeToJsonElement(RewardData.serializer(), clampedMerged),
            remoteWithUnknown,
        ).jsonObject
        assertEquals("keep-me", mergedProj.getValue("mealReward").jsonObject["desktopExt"]?.jsonPrimitive?.content)
        assertEquals("keep", mergedProj.getValue("fitnessGoal").jsonObject["winNote"]?.jsonPrimitive?.content)
    }

    @Test
    fun mealAutoPoints_persistenceIdempotencyPhotoAttachEditDeleteUndoAndSync() {
        val dir = temp.newFolder()
        val rewards = LegacyRewardReplay(dir)
        rewards.setAutoPointsEnabled(true, 1L)
        val meals = MealRepository(File(dir, "meals"))
        meals.onMealEvent = { event ->
            when (event) {
                is MealLifecycleEvent.Created -> rewards.awardForMealCreated(event.record, event.record.capturedAt)
                is MealLifecycleEvent.Deleted -> rewards.revokeForMealDeleted(event.record.id, event.record.deletedAt ?: event.record.updatedAt)
            }
        }

        // Legacy default is disabled -> no points awarded
        assertFalse(rewards.data.value.mealReward.enabled)
        meals.addCapturedMeal(MealType.BREAKFAST, fakeJpeg, capturedAt = at("2026-12-16", 8), note = "鸡蛋牛奶", idOverride = "meal_legacy")
        assertEquals(0, rewards.data.value.availableBalance())

        // Enable with 6 points and verify persistence across repository restart
        val savedCfg = rewards.saveMealRewardSettings(enabled = true, points = 6, nowMs = at("2026-12-16", 9))
        assertTrue(savedCfg.enabled)
        assertEquals(6, savedCfg.points)
        val reloadedRewards = LegacyRewardReplay(dir)
        assertEquals(savedCfg, reloadedRewards.data.value.mealReward)

        // New text card awards once with deterministic id & sourceKey, zero note leakage
        val t1 = at("2026-12-16", 12, 10)
        val lunch = meals.addCapturedMeal(
            MealType.LUNCH,
            fakeJpeg,
            capturedAt = t1,
            note = "私密饮食备注_鸡胸肉",
            zone = zone,
            idOverride = "meal_lunch_1",
            textCard = true,
        )
        assertEquals(6, rewards.data.value.availableBalance())
        val entry = rewards.data.value.activeLedger().single()
        assertEquals("meal-log:meal_lunch_1", entry.id)
        assertEquals("meal:meal_lunch_1:log", entry.sourceKey)
        assertEquals(RewardLedgerKind.EARN, entry.kind)
        assertEquals(6, entry.pointsDelta)
        assertEquals("", entry.detail)
        assertFalse(entry.title.contains("私密饮食备注"))

        // Duplicate save with same idOverride does NOT double award
        val retried = meals.addCapturedMeal(
            MealType.LUNCH, fakeJpeg, capturedAt = t1 + 1000, note = "重试", zone = zone, idOverride = "meal_lunch_1", textCard = true,
        )
        assertEquals(lunch.id, retried.id)
        assertEquals(6, rewards.data.value.availableBalance())
        assertEquals(1, rewards.data.value.ledger.size)

        // Attach real photo (补照) does NOT double award
        val attached = meals.attachCardPhoto(lunch.id, fakeJpeg, now = t1 + 2000)
        assertFalse(attached.isTextCard())
        assertEquals(6, rewards.data.value.availableBalance())

        // Edit note does NOT double award
        meals.updateNote(lunch.id, "更新后的备注", now = t1 + 3000)
        assertEquals(6, rewards.data.value.availableBalance())

        // Changing points value does NOT recalculate existing meal entry
        rewards.saveMealRewardSettings(enabled = true, points = 12, nowMs = t1 + 4000)
        assertEquals(6, rewards.data.value.availableBalance())

        // Simulated restart + sync replace does NOT double award
        val restartedRewards = LegacyRewardReplay(dir)
        val syncedMeal = attached.copy(uploaded = true, updatedAt = t1 + 5000)
        meals.driveReplace(meals.data.value, MealData(records = listOf(syncedMeal)))
        assertEquals(6, restartedRewards.data.value.availableBalance())

        // Turning off mealReward does NOT stop deleting a previously awarded meal from revoking its points
        rewards.saveMealRewardSettings(enabled = false, points = 12, nowMs = t1 + 6000)
        meals.deleteMeal(lunch.id, now = t1 + 7000)
        assertEquals(0, rewards.data.value.availableBalance())
        assertNotNull(rewards.data.value.ledger.single().revokedAt)

        // Re-enable and log dinner, then manually revoke ledger entry -> edit/photo/re-award never mints again
        rewards.saveMealRewardSettings(enabled = true, points = 8, nowMs = t1 + 8000)
        val dinner = meals.addCapturedMeal(MealType.DINNER, fakeJpeg, capturedAt = at("2026-12-16", 18, 30), zone = zone, idOverride = "meal_dinner_1", textCard = true)
        assertEquals(8, rewards.data.value.availableBalance())
        assertTrue(rewards.revokeEntry("meal-log:${dinner.id}", nowMs = at("2026-12-16", 18, 40)))
        assertEquals(0, rewards.data.value.availableBalance())
        meals.attachCardPhoto(dinner.id, fakeJpeg, now = at("2026-12-16", 18, 45))
        meals.updateNote(dinner.id, "补拍后改备注", now = at("2026-12-16", 18, 50))
        val directRetry = rewards.awardForMealCreated(dinner, nowMs = at("2026-12-16", 18, 55))
        assertFalse(directRetry.awarded)
        assertEquals(0, rewards.data.value.availableBalance())

        // Zero and negative values clamp to 0 and never award
        rewards.saveMealRewardSettings(enabled = true, points = -5, nowMs = at("2026-12-16", 19, 0))
        assertEquals(0, rewards.data.value.mealReward.points)
        meals.addCapturedMeal(MealType.SNACK, fakeJpeg, capturedAt = at("2026-12-16", 19, 5), zone = zone, idOverride = "meal_snack_zero")
        assertEquals(0, rewards.data.value.availableBalance())

        // Upper bound clamped to 1000
        rewards.saveMealRewardSettings(enabled = true, points = 5000, nowMs = at("2026-12-16", 19, 10))
        assertEquals(1000, rewards.data.value.mealReward.points)
    }

    @Test
    fun fitnessGoals_weeklySettlementCrossWeekVersionImmunityAndIsoYearRollover() {
        val dir = temp.newFolder()
        val rewards = LegacyRewardReplay(dir)
        rewards.setAutoPointsEnabled(true, 1L)
        val journals = JournalRepository(dir)

        // Enable weekly auto-reward during 2026-W50 (2026-12-07..2026-12-13), goal v1: aerobic 120m only, +40 pts
        val g1 = rewards.saveFitnessGoalSettings(
            exerciseType = FitnessExerciseType.AEROBIC,
            weeklyAerobicMinutes = 120,
            weeklyStrengthSessions = 2,
            weeklyRewardEnabled = true,
            weeklyRewardPoints = 40,
            todayKey = "2026-12-08", // W50 Tuesday
            nowMs = at("2026-12-08", 10),
        )
        assertEquals(2, g1.version) // default was 1 -> first edit bumps to 2
        assertEquals("2026-W50", g1.rewardStartWeek)

        // No-op save does NOT bump version
        val same = rewards.saveFitnessGoalSettings(
            exerciseType = FitnessExerciseType.AEROBIC,
            weeklyAerobicMinutes = 120,
            weeklyStrengthSessions = 2,
            weeklyRewardEnabled = true,
            weeklyRewardPoints = 40,
            todayKey = "2026-12-08",
            nowMs = at("2026-12-08", 11),
        )
        assertEquals(g1.version, same.version)

        // Verify persistence
        assertEquals(g1, LegacyRewardReplay(dir).data.value.fitnessGoal)

        // Add prior week W49 checkins (met 150m!) -> MUST NOT retroactively award because rewardStartWeek == W50
        journals.saveDailyCheckin("2026-12-05", breathSeverity = 0, aerobicMinutes = 150, strengthDone = true, markCompleted = true, now = at("2026-12-05", 20))
        // Add current week W50 checkins totaling 130m (meets aerobic-only 120m target, strength 0)
        journals.saveDailyCheckin("2026-12-08", breathSeverity = 0, aerobicMinutes = 70, strengthDone = false, markCompleted = true, now = at("2026-12-08", 20))
        journals.saveDailyCheckin("2026-12-10", breathSeverity = 1, aerobicMinutes = 60, strengthDone = false, markCompleted = true, now = at("2026-12-10", 20))

        // While still inside W50 (Sunday Dec 13), W50 is NOT settled yet
        val insideW50 = rewards.settleCompletedFitnessWeeks(journals.data.value.dailyCheckins, "2026-12-13", at("2026-12-13", 23), zone)
        assertTrue(insideW50.newEntries.isEmpty())
        assertEquals(0, rewards.data.value.availableBalance())

        // Cross week to Monday 2026-12-14 (W51) -> W50 settles ONCE (+40), W49 stays ignored!
        val settledW50 = rewards.settleCompletedFitnessWeeks(journals.data.value.dailyCheckins, "2026-12-14", at("2026-12-14", 8), zone)
        assertEquals(listOf("2026-W50"), settledW50.settledWeekKeys)
        assertEquals(40, rewards.data.value.availableBalance())
        val weekEntry = rewards.data.value.activeLedger().single()
        assertEquals("fitness-week:2026-W50:v2", weekEntry.id)
        assertEquals("fitness-week:2026-W50", weekEntry.sourceKey)
        assertEquals("2026-12-13", weekEntry.dayKey)
        assertFalse(weekEntry.detail.contains("breath"))
        assertTrue(rewards.data.value.settledFitnessWeeks.contains("2026-W50@v2"))

        // Repeated settlement / restart does NOT double-award
        val repeat = LegacyRewardReplay(dir).settleCompletedFitnessWeeks(journals.data.value.dailyCheckins, "2026-12-14", at("2026-12-14", 9), zone)
        assertTrue(repeat.newEntries.isEmpty())
        assertEquals(40, rewards.data.value.availableBalance())

        // Modify goal in W51 (lower aerobic to 60m, raise reward to 100 pts) -> W50 stays +40, NOT recalculated!
        val g2 = rewards.saveFitnessGoalSettings(
            exerciseType = FitnessExerciseType.AEROBIC,
            weeklyAerobicMinutes = 60,
            weeklyStrengthSessions = 1,
            weeklyRewardEnabled = true,
            weeklyRewardPoints = 100,
            todayKey = "2026-12-15",
            nowMs = at("2026-12-15", 10),
        )
        assertEquals(3, g2.version)
        val afterEdit = rewards.settleCompletedFitnessWeeks(journals.data.value.dailyCheckins, "2026-12-15", at("2026-12-15", 11), zone)
        assertTrue(afterEdit.newEntries.isEmpty())
        assertEquals(40, rewards.data.value.availableBalance())

        // Manually revoke W50 reward -> restart / re-run MUST NOT re-award W50!
        assertTrue(rewards.revokeEntry(weekEntry.id, at("2026-12-15", 12)))
        assertEquals(0, rewards.data.value.availableBalance())
        val afterRevoke = rewards.settleCompletedFitnessWeeks(journals.data.value.dailyCheckins, "2026-12-15", at("2026-12-15", 13), zone)
        assertTrue(afterRevoke.newEntries.isEmpty())
        assertEquals(0, rewards.data.value.availableBalance())

        // ISO year rollover boundary: W53 (2026-12-28..2027-01-03) -> 2027-W01 (2027-01-04..)
        assertEquals("2026-W53", PlannerEngine.weekKeyOfDay("2026-12-31"))
        assertEquals("2026-W53", PlannerEngine.weekKeyOfDay("2027-01-03"))
        assertEquals("2027-W01", PlannerEngine.weekKeyOfDay("2027-01-04"))
        journals.saveDailyCheckin("2026-12-30", breathSeverity = 0, aerobicMinutes = 80, strengthDone = true, markCompleted = true, now = at("2026-12-30", 20))
        val rollover = rewards.settleCompletedFitnessWeeks(journals.data.value.dailyCheckins, "2027-01-04", at("2027-01-04", 9), zone)
        assertEquals(listOf("2026-W53"), rollover.settledWeekKeys)
        assertEquals(100, rewards.data.value.availableBalance())
        assertEquals("2027-01-03", rollover.newEntries.single().dayKey)

        // Modifying goal in 2027-W02 must NOT retroactively award an unmet historical week (2027-W01 with 50m < 60m)
        journals.saveDailyCheckin("2027-01-06", breathSeverity = 0, aerobicMinutes = 50, strengthDone = false, markCompleted = true, now = at("2027-01-06", 20))
        rewards.saveFitnessGoalSettings(
            exerciseType = FitnessExerciseType.AEROBIC,
            weeklyAerobicMinutes = 30, // lowered in W02!
            weeklyStrengthSessions = 1,
            weeklyRewardEnabled = true,
            weeklyRewardPoints = 200,
            todayKey = "2027-01-12", // W02 Tuesday
            nowMs = at("2027-01-12", 9),
        )
        val noRetro = rewards.settleCompletedFitnessWeeks(journals.data.value.dailyCheckins, "2027-01-12", at("2027-01-12", 10), zone)
        assertTrue(noRetro.newEntries.isEmpty())
        assertEquals(100, rewards.data.value.availableBalance())
    }

    @Test
    fun fitnessProgress_adaptsToExerciseType() {
        val checkins = listOf(
            DailyReflectionCheckin(dailyCheckinId("2026-12-14"), "2026-12-14", aerobicMinutes = 100, strengthDone = false, updatedAt = 10),
            DailyReflectionCheckin(dailyCheckinId("2026-12-15"), "2026-12-15", aerobicMinutes = 0, strengthDone = true, updatedAt = 20),
        )
        val aeroOnly = FitnessGoalSettings(exerciseType = "aerobic", weeklyAerobicMinutes = 90, weeklyStrengthSessions = 3)
        val aeroProg = JournalEngine.weeklyExerciseProgress(checkins, "2026-12-16", aeroOnly)
        assertTrue(aeroProg.tracksAerobic)
        assertFalse(aeroProg.tracksStrength)
        assertTrue(aeroProg.goalMet)

        val strengthOnly = FitnessGoalSettings(exerciseType = "strength", weeklyAerobicMinutes = 300, weeklyStrengthSessions = 2)
        val strengthProg = JournalEngine.weeklyExerciseProgress(checkins, "2026-12-16", strengthOnly)
        assertFalse(strengthProg.tracksAerobic)
        assertTrue(strengthProg.tracksStrength)
        assertFalse(strengthProg.goalMet)

        val bothZeroTarget = FitnessGoalSettings(exerciseType = "aerobic", weeklyAerobicMinutes = 0, weeklyStrengthSessions = 0)
        assertFalse(bothZeroTarget.isWeekMet(100, 3))
    }

    @Test
    fun crossPlatformTodoProjection_mergesMealRewardAndFitnessGoalCleanly() {
        val localProj = buildJsonObject {
            put("todos", buildJsonObject { put("version", 6) })
            put("thoughts", buildJsonObject { put("version", 1) })
            put(
                "rewards",
                todoCodec.encodeToJsonElement(
                    RewardData.serializer(),
                    RewardData(
                        mealReward = MealRewardSettings(enabled = true, points = 5, updatedAt = 1000L),
                        fitnessGoal = FitnessGoalSettings(
                            version = 2,
                            exerciseType = "strength",
                            weeklyAerobicMinutes = 120,
                            weeklyStrengthSessions = 3,
                            weeklyRewardEnabled = true,
                            weeklyRewardPoints = 40,
                            rewardStartWeek = "2026-W50",
                            updatedAt = 2000L,
                        ),
                        settledFitnessWeeks = listOf("2026-W50@v2"),
                    ),
                ),
            )
        }
        val remoteProj = buildJsonObject {
            put("todos", buildJsonObject { put("version", 6) })
            put("thoughts", buildJsonObject { put("version", 1) })
            put(
                "rewards",
                todoCodec.encodeToJsonElement(
                    RewardData.serializer(),
                    RewardData(
                        mealReward = MealRewardSettings(enabled = true, points = 10, updatedAt = 3000L),
                        fitnessGoal = FitnessGoalSettings(
                            version = 1,
                            exerciseType = "both",
                            weeklyAerobicMinutes = 150,
                            weeklyStrengthSessions = 2,
                            weeklyRewardEnabled = false,
                            weeklyRewardPoints = 30,
                            updatedAt = 1000L,
                        ),
                        settledFitnessWeeks = listOf("2026-W50@v1", "2026-W51@v2"),
                    ),
                ),
            )
        }
        val mergedAB = mergeProjection(habits = false, local = localProj, heads = listOf(remoteProj), now = 5000L)
        val mergedBA = mergeProjection(habits = false, local = remoteProj, heads = listOf(localProj), now = 5000L)
        val decodedAB = decodeRemote(mergedAB.getValue("rewards").jsonObject, RewardData.serializer(), RewardData())
        val decodedBA = decodeRemote(mergedBA.getValue("rewards").jsonObject, RewardData.serializer(), RewardData())
        assertEquals(decodedAB, decodedBA)
        assertEquals(10, decodedAB.mealReward.points)
        assertEquals("strength", decodedAB.fitnessGoal.exerciseType)
        assertEquals(listOf("2026-W50@v1", "2026-W51@v2"), decodedAB.settledFitnessWeeks)

        val details = TodoCloud({ error("unused") }, habits = false).details(mergedAB)
        assertTrue(details.none { it.content.contains("breathSeverity") })
    }
}
