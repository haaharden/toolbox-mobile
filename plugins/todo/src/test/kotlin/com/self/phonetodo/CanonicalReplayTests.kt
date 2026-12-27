package com.self.phonetodo

import com.self.phonetodo.data.LegacyRewardReplay
import com.self.phonetodo.data.activeRewardEntitlementUntil
import com.self.phonetodo.domain.ExerciseRewardEngine
import com.self.phonetodo.domain.FiveMinuteStartupEngine
import com.self.phonetodo.domain.NotificationRoute
import com.self.phonetodo.domain.PointsRuleKeys
import com.self.phonetodo.domain.WeeklyReportEngine
import com.self.phonetodo.domain.focus.FocusData
import com.self.phonetodo.domain.focus.Goals
import com.self.phonetodo.domain.focus.PhoneDay
import com.self.phonetodo.domain.focus.AppTotal
import com.self.phonetodo.domain.focus.Round
import com.self.phonetodo.domain.focusCompletionEventKey
import com.self.phonetodo.model.DailyReflectionCheckin
import com.self.phonetodo.model.JournalData
import com.self.phonetodo.model.JournalEntry
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.PointsRules
import com.self.phonetodo.model.RewardItem
import com.self.phonetodo.model.RewardLedgerEntry
import com.self.phonetodo.model.RewardLedgerKind
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalReplayTests {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; prettyPrint = false }

    @Test
    fun windowsCanonicalFixture_isByteExactAndAllPointEventsReplayIdempotently() {
        val syncBytes = Files.readAllBytes(Path.of("contract/sync-contract.md"))
        assertEquals(
            "174A462BF69866323B9B4678D793AD449836862F4D680119AD4011F6F17E13C5",
            sha256(syncBytes),
        )
        assertFalse(syncBytes.contains(13.toByte()))
        assertFalse(syncBytes.take(3).toByteArray().contentEquals(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())))
        assertEquals(10.toByte(), syncBytes.last())
        val bytes = Files.readAllBytes(Path.of("contract/golden/points-rules-v2.json"))
        assertEquals(
            "360805800F7528977CB2B8ACAECE2ECDF47F932D283D99DE98A7C01AFB0DF977",
            sha256(bytes),
        )
        assertFalse(bytes.contains(13.toByte()))
        assertFalse(bytes.take(3).toByteArray().contentEquals(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())))
        val shape = json.parseToJsonElement(bytes.toString(StandardCharsets.UTF_8)).jsonObject
        assertEquals(
            listOf("reflection", "dailyThought", "sedentaryRecovery", "activeStopScrolling", "focusReturn",
                "procrastinationStart5m", "tomorrowPlan"),
            shape.keys.toList(),
        )

        val dir = Files.createTempDirectory("canonical-points-replay").toFile()
        val repo = LegacyRewardReplay(dir)
        repo.setAutoPointsEnabled(true, 1L)
        val day = "2026-12-20"
        assertEquals(0, repo.awardDailyThought(day, affirmed = false, nowMs = 1L).totalPoints)
        assertTrue(repo.awardDailyThought(day, affirmed = true, nowMs = 2L).awarded)
        assertFalse(repo.awardDailyThought(day, affirmed = true, nowMs = 3L).awarded)
        assertTrue(repo.awardReflection(day, nowMs = 4L).awarded)
        assertTrue(repo.awardSedentaryRecovery(100L, day, nowMs = 5L).awarded)
        assertFalse(repo.awardSedentaryRecovery(100L, day, nowMs = 6L).awarded)
        assertTrue(repo.awardActiveStopScrolling(day, nowMs = 7L).awarded)
        assertTrue(repo.awardFocusReturn(day, nowMs = 8L).awarded)
        assertTrue(repo.awardTomorrowPlan(day, nowMs = 9L).awarded)
        val sources = repo.data.value.activeLedger().mapNotNull { it.sourceKey }
        assertTrue(sources.contains(PointsRuleKeys.dailyThought(day)))
        assertTrue(sources.contains(PointsRuleKeys.sedentaryRest(100L)))
        assertEquals(sources.size, sources.toSet().size)
    }

    @Test
    fun windowsRewardAndEntitlementSamples_areByteExactAndConsumedBothDirections() {
        val rewardBytes = Files.readAllBytes(Path.of("contract/reward-item.sample.json"))
        assertEquals(
            "020B1E4D07887148E4934504D440524284B11A9A029064EEEA9D2FB89BBEB493",
            sha256(rewardBytes),
        )
        assertFalse(rewardBytes.contains(13.toByte()))
        assertFalse(rewardBytes.take(3).toByteArray().contentEquals(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())))
        assertFalse(rewardBytes.last() == 10.toByte())
        val rewardText = rewardBytes.toString(StandardCharsets.UTF_8)
        val reward = json.decodeFromString<RewardItem>(rewardText)
        val androidRewardBytes = json.encodeToString(RewardItem.serializer(), reward).toByteArray(StandardCharsets.UTF_8)
        assertTrue(androidRewardBytes.contentEquals(rewardBytes))

        val entitlementBytes = Files.readAllBytes(Path.of("contract/reward-entitlement.sample.json"))
        assertEquals(
            "311B5F2ADFB0B80FE7F93CC04C5EA7DE6F588CBE0F3C1D185C9651DAC3BAB21C",
            sha256(entitlementBytes),
        )
        assertFalse(entitlementBytes.contains(13.toByte()))
        assertFalse(entitlementBytes.take(3).toByteArray().contentEquals(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())))
        assertFalse(entitlementBytes.last() == 10.toByte())
        val entitlementText = entitlementBytes.toString(StandardCharsets.UTF_8)
        val entitlement = json.parseToJsonElement(entitlementText).jsonObject
        assertEquals(
            listOf("content", "cost", "globalUnlock", "durationMinutes", "startedAt", "expiresAt", "redemptionId", "oneOff"),
            entitlement.keys.toList(),
        )
        val windowsToAndroid = RewardData(
            ledger = listOf(
                RewardLedgerEntry(
                    id = "windows-redemption",
                    kind = RewardLedgerKind.REDEEM,
                    pointsDelta = -30,
                    title = reward.name,
                    detail = entitlementText,
                    rewardItemId = reward.id,
                    dayKey = "2026-12-20",
                    sourceKey = "reward-redeem:reward_short_video:req-phone-1",
                    createdAt = 100L,
                ),
            ),
        )
        assertEquals(1_200_100L, activeRewardEntitlementUntil(windowsToAndroid, 100L))
        assertEquals(0L, activeRewardEntitlementUntil(windowsToAndroid, 1_200_100L))
    }

    @Test
    fun startupFocusAndRestNotifications_keepOneStableOperationSurface() {
        val start = FiveMinuteStartupEngine.start("todo-1", 1_000L)
        val choice = FiveMinuteStartupEngine.tick(start, 301_000L)
        assertTrue(FiveMinuteStartupEngine.canAwardPoints(choice, 301_000L))
        assertTrue(FiveMinuteStartupEngine.chooseFormalFocus(choice, true).formalFocusCounted)

        val focus = Round.start(100L, 25, false).finish(200L)
        val rest = Round.start(100L, 5, false, rest = true).finish(200L)
        assertEquals("focus:focus-end:${focus.id}:200", focusCompletionEventKey(focus))
        assertEquals("focus:rest-resume:${rest.id}:200", focusCompletionEventKey(rest))
        assertEquals(focusCompletionEventKey(focus), focusCompletionEventKey(focus.copy(revision = 2, updatedAt = 300L)))
        assertFalse(NotificationRoute(focusCompletionEventKey(rest), true, true, false).useSystemNotification)
        assertTrue(NotificationRoute(focusCompletionEventKey(rest), false, false, false).useSystemNotification)
        assertFalse(NotificationRoute(focusCompletionEventKey(rest), false, false, true).useSystemNotification)
    }

    @Test
    fun redemptionFitnessAndWeeklyReport_replayWithStableKeys() {
        val dir = Files.createTempDirectory("canonical-reward-replay").toFile()
        val repo = LegacyRewardReplay(dir)
        repo.addCustomBonus("seed", 200, dayKey = "2026-12-20", nowMs = 1L)
        val first = repo.redeemCustomReward("一次性电影", 30, true, 20, "2026-12-20", "custom-1", 2L).getOrThrow()
        val retry = repo.redeemCustomReward("一次性电影", 30, true, 20, "2026-12-20", "custom-1", 3L).getOrThrow()
        assertEquals(first.id, retry.id)
        assertEquals(1, repo.data.value.activeLedger().count { it.sourceKey?.startsWith("custom-reward:2026-12-20:") == true })

        var rewards = RewardData(pointsRules = PointsRules(autoSince = 1L))
        rewards = ExerciseRewardEngine.settleDay(rewards, "2026-12-20", 15, 4L).data
        rewards = ExerciseRewardEngine.settleDay(rewards, "2026-12-20", 30, 5L).data
        rewards = ExerciseRewardEngine.settleDay(rewards, "2026-12-20", 60, 6L).data
        assertTrue(rewards.activeLedger().any { it.sourceKey == "exercise-day:2026-12-20:tier:15" })
        assertTrue(rewards.activeLedger().any { it.sourceKey == "exercise-day:2026-12-20:tier:30" })

        val zone = ZoneId.of("Asia/Shanghai")
        val sunday22 = LocalDateTime.of(2026, 12, 20, 22, 0).atZone(zone).toInstant().toEpochMilli()
        assertTrue(WeeklyReportEngine.shouldGenerateAt(sunday22, zone))
        val journal = JournalData(
            entries = listOf(JournalEntry("reflection:2026-12-20", "2026-12-20", content = "yes")),
            dailyCheckins = listOf(DailyReflectionCheckin("daily-checkin:2026-12-20", "2026-12-20", aerobicMinutes = 30, completedAt = 1L)),
        )
        val focus = FocusData(
            days = listOf(
                PhoneDay("2026-12-20", "Asia/Shanghai", 10L, true, 600, 0, 2, 0, 600, 1, null, null,
                    apps = listOf(AppTotal("X", 120, 2, 0), AppTotal("哔哩哔哩", 180, 3, 0))),
            ),
            settings = Goals(peaceUntil = sunday22 + 20 * 60_000L),
        )
        val report = WeeklyReportEngine.report("2026-W51", journal, focus, rewards, desktopMinutes = 12)
        assertEquals(1, report.current.reflectionCount)
        assertEquals(30, report.current.exerciseMinutes)
        assertEquals(2, report.current.xOpens)
        assertEquals(3, report.current.bilibiliOpens)
        assertEquals(47, report.current.crossDeviceMinutes)
    }

    @Test
    fun sharedRightsAudit_preservesWindowsCatalogFieldsAndFocusNames() {
        val windowsReward = json.parseToJsonElement(
            """{"id":"reward_short_video","name":"短时视频 / 安心玩","cost":30,"note":"","iconKey":"video","enabled":true,"globalUnlock":true,"durationMinutes":20,"oneOff":false,"content":""}""",
        ).jsonObject
        assertTrue(windowsReward.containsKey("globalUnlock"))
        assertTrue(windowsReward.containsKey("durationMinutes"))
        assertTrue(windowsReward.containsKey("oneOff"))
        assertTrue(windowsReward.containsKey("content"))
        val decoded = json.decodeFromString<RewardItem>(windowsReward.toString())
        val androidWire = json.encodeToString(RewardItem.serializer(), decoded.copy(createdAt = 1L, updatedAt = 1L))
        assertEquals(
            listOf("id", "name", "cost", "note", "iconKey", "globalUnlock", "durationMinutes", "enabled", "oneOff", "content", "createdAt", "updatedAt", "deletedAt"),
            json.parseToJsonElement(androidWire).jsonObject.keys.toList(),
        )
        assertTrue(androidWire.contains("globalUnlock"))
        assertTrue(androidWire.contains("durationMinutes"))
        assertTrue(androidWire.contains("oneOff"))
        assertTrue(androidWire.contains("content"))

        val phoneWire = FocusData(settings = Goals(guardEnabled = true, peaceUntil = 123_456L)).wire()
        val settings = phoneWire.getValue("settings").jsonObject
        assertEquals("true", settings.getValue("guardEnabled").toString())
        assertEquals("123456", settings.getValue("peaceUntil").toString())
        assertNotNull(phoneWire.getValue("days"))
    }

    @Test
    fun rewardEntitlementReplay_isStableAcrossRetriesAndMigratesLegacyRows() {
        val dir = Files.createTempDirectory("reward-entitlement-replay").toFile()
        val repo = LegacyRewardReplay(dir)
        repo.addCustomBonus("seed", 500, dayKey = "2026-12-20", nowMs = 1L)

        val catalog = repo.data.value.activeRewards().single { it.id == "reward_short_video" }
        assertEquals(true, catalog.globalUnlock)
        assertEquals(20, catalog.durationMinutes)
        assertEquals(false, catalog.oneOff)
        assertEquals("", catalog.content)
        val first = repo.redeemReward(
            rewardItemId = catalog.id,
            dayKey = "2026-12-20",
            nowMs = 100L,
            entitlementStartAt = 100L,
            entitlementExpiresAt = 1_200_100L,
            redemptionId = "req-phone-1",
        ).getOrThrow()
        val retry = repo.redeemReward(
            rewardItemId = catalog.id,
            dayKey = "2026-12-20",
            nowMs = 99_999L,
            entitlementStartAt = 99_999L,
            entitlementExpiresAt = 101_199_999L,
            redemptionId = "req-phone-1",
        ).getOrThrow()
        assertEquals(first.id, retry.id)
        assertEquals("reward-redeem:reward_short_video:req-phone-1", first.sourceKey)
        val entitlement = json.parseToJsonElement(first.detail).jsonObject
        assertEquals(
            listOf("content", "cost", "globalUnlock", "durationMinutes", "startedAt", "expiresAt", "redemptionId", "oneOff"),
            entitlement.keys.toList(),
        )
        assertEquals(true, entitlement.getValue("globalUnlock").jsonPrimitive.boolean)
        assertEquals(20, entitlement.getValue("durationMinutes").jsonPrimitive.int)
        assertEquals(100L, entitlement.getValue("startedAt").jsonPrimitive.long)
        assertEquals(1_200_100L, entitlement.getValue("expiresAt").jsonPrimitive.long)
        assertEquals(false, entitlement.getValue("oneOff").jsonPrimitive.boolean)

        val custom = repo.redeemCustomReward(
            title = "一次性观影",
            cost = 30,
            globalUnlock = true,
            durationMinutes = 20,
            dayKey = "2026-12-20",
            idempotencyKey = "old-request-id",
            nowMs = 200L,
            entitlementStartAt = 200L,
            entitlementExpiresAt = 1_200_200L,
        ).getOrThrow()
        val customRetry = repo.redeemCustomReward(
            title = "一次性观影",
            cost = 30,
            globalUnlock = true,
            durationMinutes = 20,
            dayKey = "2026-12-20",
            idempotencyKey = "different-retry-id",
            nowMs = 201L,
        ).getOrThrow()
        assertEquals(custom.id, customRetry.id)
        assertEquals(1, repo.data.value.activeLedger().count { it.sourceKey?.startsWith("custom-reward:2026-12-20:") == true })
        assertTrue(repo.data.value.activeRewards().none { it.content == "一次性观影" })

        val legacyDir = Files.createTempDirectory("legacy-reward-migration").toFile()
        val legacyJson = """
            {"version":1,"rewards":[{"id":"legacy","name":"旧奖励","cost":10,"note":"旧备注","iconKey":"gift","enabled":true,"createdAt":1,"updatedAt":1,"deletedAt":null}],"ledger":[]}
        """.trimIndent()
        Files.write(legacyDir.resolve("rewards.json").toPath(), legacyJson.toByteArray(StandardCharsets.UTF_8))
        val migrated = com.self.phonetodo.data.RewardRepository(legacyDir).data.value.activeRewards().single { it.id == "legacy" }
        assertFalse(migrated.globalUnlock)
        assertEquals(0, migrated.durationMinutes)
        assertFalse(migrated.oneOff)
        assertEquals("", migrated.content)
        val migratedWire = json.encodeToString(RewardItem.serializer(), migrated)
        assertTrue(migratedWire.contains("\"globalUnlock\":false"))
        assertTrue(migratedWire.contains("\"durationMinutes\":0"))
        assertTrue(migratedWire.contains("\"oneOff\":false"))
        assertTrue(migratedWire.contains("\"content\":\"\""))
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02X".format(it) }
}
