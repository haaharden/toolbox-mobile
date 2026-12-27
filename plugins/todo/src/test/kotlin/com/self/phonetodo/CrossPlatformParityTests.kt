package com.self.phonetodo

import com.self.phonetodo.data.MealRepository
import com.self.phonetodo.domain.DietLibrary
import com.self.phonetodo.domain.LedgerDisplay
import com.self.phonetodo.domain.PointsRuleKeys
import com.self.phonetodo.domain.PointsRulesEngine
import com.self.phonetodo.domain.RewardEngine
import com.self.phonetodo.domain.WeeklyReportEngine
import com.self.phonetodo.domain.focus.ENTERTAINMENT_DAILY_QUOTA_MS
import com.self.phonetodo.domain.focus.FocusData
import com.self.phonetodo.domain.focus.Goals
import com.self.phonetodo.domain.focus.MINUTE
import com.self.phonetodo.domain.focus.Round
import com.self.phonetodo.domain.isReflectionCompleted
import com.self.phonetodo.model.DietGuideData
import com.self.phonetodo.model.DietItem
import com.self.phonetodo.model.DietRecipe
import com.self.phonetodo.model.JournalData
import com.self.phonetodo.model.JournalEntry
import com.self.phonetodo.model.MealType
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PlanStatus
import com.self.phonetodo.model.PointsRules
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.RewardLedgerEntry
import com.self.phonetodo.model.RewardLedgerKind
import com.self.phonetodo.model.Symptom
import com.self.phonetodo.sync.SymptomCloud
import com.self.phonetodo.ui.plan.ensureNamedPlansInLater
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime
import java.time.ZoneId

class CrossPlatformParityTests {
    @Test
    fun defaultCatalog_hasNoManualDailyLimits_noSedentaryRule_disabledPenalties_andNineRewards() {
        val rules = RewardEngine.defaultRules()
        assertTrue(rules.none { it.id == "rule_manual_stop_sedentary" })
        assertTrue(rules.filter { it.triggerKind == com.self.phonetodo.model.RewardTriggerKind.MANUAL_ACTION && it.points > 0 }.all { it.dailyLimit == null })
        assertFalse(rules.first { it.id == "rule_penalty_fingers" }.enabled)
        assertFalse(rules.first { it.id == "rule_penalty_posture" }.enabled)
        assertEquals(9, RewardEngine.defaultRewards().size)
    }

    @Test
    fun pointsRulesEngine_countsLegacyDesktopPrefixedRuleId() {
        val data = RewardData(
            pointsRules = PointsRules(
                autoSince = 1L,
                procrastinationStart5m = com.self.phonetodo.model.LimitedPointsRule(true, 5, 2, false),
            ),
            ledger = listOf(
                RewardLedgerEntry(
                    id = "legacy-1",
                    kind = RewardLedgerKind.EARN,
                    pointsDelta = 5,
                    title = "启动 5 分钟",
                    ruleId = "points-rule:procrastinationStart5m",
                    dayKey = "2026-12-21",
                    sourceKey = "focus-start-5m:t1:1",
                    createdAt = 1L,
                ),
            ),
        )
        val second = PointsRulesEngine.award(data, PointsRuleKeys.PROCRASTINATION_START_5M, "2026-12-21", "focus-start-5m:t2:2", "启动 5 分钟", nowMs = 2L)
        assertTrue(second.awarded)
        val third = PointsRulesEngine.award(second.data, PointsRuleKeys.PROCRASTINATION_START_5M, "2026-12-21", "focus-start-5m:t3:3", "启动 5 分钟", nowMs = 3L)
        assertFalse(third.awarded)
    }

    @Test
    fun symptomValidation_rejectsImpossibleCalendarDates() {
        val bad = Symptom(
            id = "00000000-0000-0000-0000-000000000001",
            occurredAt = "2026-02-30T12:00",
            labels = listOf("腹胀"),
            severity = "轻",
            note = "",
            createdAt = 1L,
            updatedAt = 1L,
            deletedAt = null,
        )
        assertThrows(IllegalArgumentException::class.java) { bad.validate() }
    }

    @Test
    fun isReflectionCompleted_ignoresDailyThoughtEntry() {
        val journals = JournalData(
            entries = listOf(
                JournalEntry(
                    id = "daily-thought:2026-12-21",
                    dateKey = "2026-12-21",
                    title = "推进思考",
                    content = "yes",
                    topicId = null,
                    createdAt = 1L,
                    updatedAt = 1L,
                ),
            ),
        )
        assertFalse(isReflectionCompleted(journals, "2026-12-21"))
    }

    @Test
    fun dietWarnings_matchesPrefixCaseInsensitively() {
        val guide = DietGuideData(
            recipes = listOf(DietRecipe(id = "r1", name = "Fry", ingredients = listOf("onion 50g"))),
            items = listOf(DietItem(id = "m1", kind = "minefield", name = "Onion", safety = "avoid")),
        )
        val lib = DietLibrary(guide)
        assertEquals(1, lib.warnings(guide.recipes.single()).size)
    }

    @Test
    fun ensureNamedPlansInLater_matchesRbCaseInsensitively_andSkipsCompleted() {
        val activeRb = Plan(id = "p1", title = "RB", stage = "now", status = PlanStatus.ACTIVE)
        val doneRb = Plan(id = "p2", title = "RB", stage = "now", done = true, status = PlanStatus.COMPLETED)
        val projected = ensureNamedPlansInLater(listOf(activeRb, doneRb)).associateBy { it.id }
        assertEquals("later", projected.getValue("p1").stage)
        assertEquals("now", projected.getValue("p2").stage)
    }

    @Test
    fun weeklyReport_catchesUpAfter2200_andCountsBothStartupPrefixes() {
        val sunday2215 = ZonedDateTime.of(2026, 12, 20, 22, 15, 0, 0, ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        assertTrue(WeeklyReportEngine.shouldGenerateAt(sunday2215, ZoneId.of("Asia/Shanghai")))
        val start = ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        val focus = FocusData(
            sessions = listOf(
                Round("focus-start-5m:t1:$start", "focus", start, 5, start + 300_000L, false, 1, "op1", start + 300_000L, start + 300_000L),
                Round("startup-focus:t2:$start", "focus", start + 600_000L, 5, start + 900_000L, false, 1, "op2", start + 900_000L, start + 900_000L),
            ),
        )
        val m = WeeklyReportEngine.metrics("2026-W51", JournalData(), focus, RewardData())
        assertEquals(2, m.formalFocusEntries)
    }

    @Test
    fun goalsPeaceEndedAt_isRecorded_andLedgerDisplayFormatsJson() {
        val ended = Goals(peaceUntil = 5000L).withPeaceEnded(2000L)
        assertEquals(0L, ended.peaceUntil)
        assertEquals(2000L, ended.peaceEndedAt)
        val day1 = "2026-12-18"
        val t0 = 1_797_559_200_000L // 2026-12-18 10:00 Asia/Shanghai
        val entered = Goals().withEntertainmentEntered(t0, day1)
        assertEquals(t0 + ENTERTAINMENT_DAILY_QUOTA_MS, entered.peaceUntil)
        assertEquals(t0, entered.entertainmentStartedAt)
        val exited = entered.withEntertainmentExited(t0 + 5 * MINUTE, day1)
        assertEquals(0L, exited.peaceUntil)
        assertEquals(5 * MINUTE, exited.entertainmentUsedMs)
        assertEquals(25 * MINUTE, exited.entertainmentQuota(t0 + 10 * MINUTE, day1).remainingMs)
        val resumed = exited.withEntertainmentEntered(t0 + 15 * MINUTE, day1)
        assertEquals(t0 + 40 * MINUTE, resumed.peaceUntil)
        val stacked = resumed.withPeaceExtended(t0 + 20 * MINUTE, 10, day1)
        assertEquals(10 * MINUTE, stacked.entertainmentBankMs)
        assertEquals(t0 + 50 * MINUTE, stacked.peaceUntil)
        // Consume 30m total (5m + 5m + 20m): remaining daily free = 0, bank = 10m
        val afterDailyUsed = stacked.withEntertainmentExited(t0 + 40 * MINUTE, day1)
        assertEquals(ENTERTAINMENT_DAILY_QUOTA_MS, afterDailyUsed.entertainmentUsedMs)
        assertEquals(10 * MINUTE, afterDailyUsed.entertainmentBankMs)
        // Next day: daily free resets to 30m, permanent bank persists at 10m
        val nextDay = afterDailyUsed.entertainmentQuota(t0 + 24 * 3600_000L, "2026-12-19")
        assertEquals(ENTERTAINMENT_DAILY_QUOTA_MS, nextDay.dailyRemainingMs)
        assertEquals(10 * MINUTE, nextDay.bankMs)
        assertEquals(ENTERTAINMENT_DAILY_QUOTA_MS + 10 * MINUTE, nextDay.remainingMs)
        // Expired session settles explicitly and bumps updatedAt
        val expiredSettled = stacked.withEntertainmentSettled(t0 + 60 * MINUTE, day1)
        assertEquals(0L, expiredSettled.peaceUntil)
        assertEquals(ENTERTAINMENT_DAILY_QUOTA_MS, expiredSettled.entertainmentUsedMs)
        assertEquals(0L, expiredSettled.entertainmentBankMs)
        assertTrue(expiredSettled.updatedAt > stacked.updatedAt)
        // Editable exchange rate ceiling math
        assertEquals(17, com.self.phonetodo.domain.focus.entertainmentRedeemCost(11, 10, 15))
        val text = LedgerDisplay.formatDetail("""{"content":"看电影","cost":30,"globalUnlock":true,"durationMinutes":20,"startedAt":1,"expiresAt":2,"redemptionId":"r","oneOff":true}""")
        assertTrue(text.contains("看电影"))
        assertTrue(text.contains("全局免打扰 20 分钟"))
        assertTrue(text.contains("一次性兑换"))
    }

    @Test
    fun replaceMealPhoto_andUpdateMeal_preserveRecordIdentityAndCleanOldLocalImage() {
        val dir = kotlin.io.path.createTempDirectory("meal-edit-test").toFile()
        try {
            val repo = MealRepository(dir)
            val created = repo.addCapturedMeal(MealType.LUNCH, byteArrayOf(1, 2, 3), capturedAt = 1_700_000_000_000L, note = "米饭")
            val oldFile = requireNotNull(repo.imageFileFor(created))
            val updated = requireNotNull(repo.updateMeal(created.id, MealType.DINNER, "米饭和鸡胸", capturedAt = 1_700_003_600_000L))
            assertEquals("dinner", updated.mealType)
            assertEquals("米饭和鸡胸", updated.note)
            assertEquals(1_700_003_600_000L, updated.capturedAt)
            val replaced = repo.replaceMealPhoto(created.id, byteArrayOf(9, 8, 7), now = 1_700_000_001_000L)
            assertEquals(created.id, replaced.id)
            assertEquals("dinner", replaced.mealType)
            assertEquals("米饭和鸡胸", replaced.note)
            assertEquals(1_700_003_600_000L, replaced.capturedAt)
            assertTrue(!oldFile.exists())
            assertTrue(requireNotNull(repo.imageFileFor(replaced)).readBytes().contentEquals(byteArrayOf(9, 8, 7)))
        } finally {
            dir.deleteRecursively()
        }
    }
}
