package com.self.phonetodo

import com.self.phonetodo.data.JournalRepository
import com.self.phonetodo.data.RewardRepository
import com.self.phonetodo.data.SettingsRepository
import com.self.phonetodo.domain.DailyCheckinDraftOverride
import com.self.phonetodo.domain.JournalEngine
import com.self.phonetodo.domain.WeeklyExerciseProgress
import com.self.phonetodo.domain.computeReflectionSnoozeUntil
import com.self.phonetodo.domain.dailyReminders
import com.self.phonetodo.domain.isReflectionCompleted
import com.self.phonetodo.domain.isReflectionPromptDueNow
import com.self.phonetodo.domain.reflectionPending
import com.self.phonetodo.model.AppSettings
import com.self.phonetodo.model.DailyReflectionCheckin
import com.self.phonetodo.model.JournalData
import com.self.phonetodo.model.JournalEntry
import com.self.phonetodo.model.ReflectionTopic
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.model.dailyCheckinId
import com.self.phonetodo.sync.TodoCloud
import com.self.phonetodo.sync.decodeRemote
import com.self.phonetodo.sync.mergeProjection
import com.self.phonetodo.sync.preserveRemoteFields
import com.self.phonetodo.sync.todoCodec
import com.self.phonetodo.ui.journal.formatAerobicProgressLine
import com.self.phonetodo.ui.journal.formatHomeAerobicChip
import com.self.phonetodo.ui.journal.formatHomeStrengthChip
import com.self.phonetodo.ui.journal.formatStrengthProgressLine
import com.self.phonetodo.ui.journal.parseAerobicMinutesInput
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

class DailyReflectionCheckinTests {
    @get:Rule val temp = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.parse("2026-12-16") // Wednesday
    private val key = day.toString()

    private fun at(date: LocalDate, hour: Int, minute: Int): Long =
        date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun distinguishesUnansweredNullFromExplicitZeroAndFalseAcrossRestart() {
        val dir = temp.newFolder()
        val repo = JournalRepository(dir)

        // Day 1: explicit 0 breath ("无"), 0 aerobic minutes, false strength ("未进行"), completed
        val zeroSaved = repo.saveDailyCheckin(
            dateKey = "2026-12-15",
            breathSeverity = 0,
            aerobicMinutes = 0,
            strengthDone = false,
            markCompleted = true,
            now = at(day, 21, 5),
        )
        assertNotNull(zeroSaved)

        // Day 2: explicitly submitted with unanswered null fields (never converted to 0/false)
        val nullSaved = repo.saveDailyCheckin(
            dateKey = "2026-12-16",
            breathSeverity = null,
            aerobicMinutes = null,
            strengthDone = null,
            markCompleted = true,
            now = at(day, 21, 10),
        )
        assertNotNull(nullSaved)

        // Reload from disk to verify persistence and JSON fidelity
        val reloaded = JournalRepository(dir).data.value
        val d15 = reloaded.activeDailyCheckin("2026-12-15")!!
        assertEquals("daily-checkin:2026-12-15", d15.id)
        assertEquals(0, d15.breathSeverity)
        assertEquals(0, d15.aerobicMinutes)
        assertEquals(false, d15.strengthDone)
        assertNotNull(d15.completedAt)

        val d16 = reloaded.activeDailyCheckin("2026-12-16")!!
        assertEquals("daily-checkin:2026-12-16", d16.id)
        assertNull(d16.breathSeverity)
        assertNull(d16.aerobicMinutes)
        assertNull(d16.strengthDone)
        assertNotNull(d16.completedAt)

        // Verify raw JSON explicitly encodes 0/false vs null
        val raw = Json.parseToJsonElement(File(dir, "journals.json").readText()).jsonObject
        val checkins = raw.getValue("dailyCheckins").jsonArray
        val raw15 = checkins.single { it.jsonObject["dateKey"]?.jsonPrimitive?.content == "2026-12-15" }.jsonObject
        assertEquals("0", raw15["breathSeverity"]?.jsonPrimitive?.content)
        assertEquals("0", raw15["aerobicMinutes"]?.jsonPrimitive?.content)
        assertEquals("false", raw15["strengthDone"]?.jsonPrimitive?.content)
        val raw16 = checkins.single { it.jsonObject["dateKey"]?.jsonPrimitive?.content == "2026-12-16" }.jsonObject
        assertEquals(JsonNull, raw16["breathSeverity"])
        assertEquals(JsonNull, raw16["aerobicMinutes"])
        assertEquals(JsonNull, raw16["strengthDone"])
    }

    @Test
    fun savesAnaerobicMinutesAndExerciseItemsWithoutLosingThemOnLegacyEdits() {
        val dir = temp.newFolder()
        val repo = JournalRepository(dir)
        repo.saveDailyCheckinWithExercise(
            dateKey = key,
            breathSeverity = 0,
            aerobicMinutes = 30,
            anaerobicMinutes = 45,
            exerciseItems = "深蹲\r\n篮球",
            strengthDone = null,
            markCompleted = false,
            now = at(day, 20, 0),
        )
        val saved = repo.data.value.activeDailyCheckin(key)!!
        assertEquals(45, saved.anaerobicMinutes)
        assertEquals("深蹲\n篮球", saved.exerciseItems)
        assertEquals(1, JournalEngine.weeklyExerciseProgress(repo.data.value.dailyCheckins, key).strengthSessions)

        repo.saveDailyCheckin(key, breathSeverity = 1, aerobicMinutes = 60, strengthDone = null, now = at(day, 20, 5))
        val edited = repo.data.value.activeDailyCheckin(key)!!
        assertEquals(45, edited.anaerobicMinutes)
        assertEquals("深蹲\n篮球", edited.exerciseItems)
    }

    @Test
    fun draftingTopicOnTodayDoesNotCompleteUntilExplicitSubmitAndDoesNotDoubleAwardPoints() {
        val dir = temp.newFolder()
        val rewards = RewardRepository(dir)
        rewards.setAutoPointsEnabled(true, 1L)
        val journals = JournalRepository(dir)
        journals.saveTopic(ReflectionTopic("t1", "每日复盘", points = 10), now = at(day, 9, 0))

        // Auto-save topic text from new UI (markDraftCheckin = true) -> awards unified reflection points once, stays pending!
        assertTrue(journals.saveReflection("t1", key, "完成了核心工作", rewards, now = at(day, 20, 30), markDraftCheckin = true))
        assertEquals(15, rewards.data.value.availableBalance())
        assertTrue(reflectionPending(journals.data.value, key))
        assertFalse(isReflectionCompleted(journals.data.value, key))

        // Explicit completion sets completedAt without re-awarding points
        val completed = journals.saveDailyCheckin(
            dateKey = key,
            breathSeverity = 1,
            aerobicMinutes = 40,
            strengthDone = true,
            markCompleted = true,
            now = at(day, 21, 5),
        )!!
        assertNotNull(completed.completedAt)
        assertFalse(reflectionPending(journals.data.value, key))
        assertTrue(isReflectionCompleted(journals.data.value, key))
        assertEquals(15, rewards.data.value.availableBalance())

        // Reopen & edit after completion keeps completedAt and monotonically bumps updatedAt
        val edited = journals.saveDailyCheckin(
            dateKey = key,
            breathSeverity = 0,
            aerobicMinutes = 55,
            strengthDone = true,
            markCompleted = true,
            now = at(day, 21, 5), // same timestamp -> monotonicTs bumps +1
        )!!
        assertEquals(completed.completedAt, edited.completedAt)
        assertTrue(edited.updatedAt > completed.updatedAt)
        assertEquals(0, edited.breathSeverity)
        assertEquals(55, edited.aerobicMinutes)
        assertEquals(15, rewards.data.value.availableBalance())
    }

    @Test
    fun weeklyExerciseProgressBoundariesLivePreviewHistoryEditAndWeekRollover() {
        val checkins = listOf(
            // Previous week Sunday (2026-12-13) - must NOT count in 2026-12-14..2026-12-20
            DailyReflectionCheckin(dailyCheckinId("2026-12-13"), "2026-12-13", aerobicMinutes = 90, strengthDone = true, updatedAt = 10),
            // Current week Monday (2026-12-14)
            DailyReflectionCheckin(dailyCheckinId("2026-12-14"), "2026-12-14", aerobicMinutes = 60, strengthDone = true, updatedAt = 20),
            // Current week Tuesday (2026-12-15)
            DailyReflectionCheckin(dailyCheckinId("2026-12-15"), "2026-12-15", aerobicMinutes = 50, strengthDone = false, updatedAt = 30),
            // Deleted record in current week - must be excluded
            DailyReflectionCheckin(dailyCheckinId("2026-12-16"), "2026-12-16", aerobicMinutes = 100, strengthDone = true, updatedAt = 40, deletedAt = 40),
        )

        // Prompt example: 110 min and 1 strength -> remaining 40 min and 1 strength
        val midWeek = JournalEngine.weeklyExerciseProgress(checkins, "2026-12-16")
        assertEquals("2026-12-14", midWeek.weekStartDay)
        assertEquals("2026-12-20", midWeek.weekEndDay)
        assertEquals(110, midWeek.aerobicMinutes)
        assertEquals(40, midWeek.aerobicRemainingToTarget)
        assertEquals(70, midWeek.aerobicRemainingToIdeal)
        assertFalse(midWeek.aerobicTargetMet)
        assertEquals(1, midWeek.strengthSessions)
        assertEquals(1, midWeek.strengthRemainingToTarget)
        assertFalse(midWeek.strengthTargetMet)
        assertTrue(formatAerobicProgressLine(midWeek).contains("还差 40 分钟"))
        assertTrue(formatStrengthProgressLine(midWeek).contains("还差 1 次"))

        // Live preview replacing Monday (60 -> 100, strength true -> true) must NOT double-count 60+100!
        val previewReplaceMonday = JournalEngine.weeklyExerciseProgress(
            checkins = checkins,
            referenceDayKey = "2026-12-14",
            draftOverride = DailyCheckinDraftOverride("2026-12-14", aerobicMinutes = 100, strengthDone = true),
        )
        assertEquals(150, previewReplaceMonday.aerobicMinutes)
        assertEquals(0, previewReplaceMonday.aerobicRemainingToTarget)
        assertTrue(previewReplaceMonday.aerobicTargetMet)
        assertFalse(previewReplaceMonday.aerobicIdealMet)
        assertEquals(30, previewReplaceMonday.aerobicRemainingToIdeal)
        assertEquals(1, previewReplaceMonday.strengthSessions)

        // Exact target met: 150 min + 2 strength -> shows 已达标 & optional lift, NO deficit!
        val previewMet = JournalEngine.weeklyExerciseProgress(
            checkins = checkins,
            referenceDayKey = "2026-12-16",
            draftOverride = DailyCheckinDraftOverride("2026-12-16", aerobicMinutes = 40, strengthDone = true),
        )
        assertEquals(150, previewMet.aerobicMinutes)
        assertEquals(2, previewMet.strengthSessions)
        assertTrue(previewMet.bothTargetsMet)
        assertFalse(previewMet.bothIdealsMet)
        val aerobicMetLine = formatAerobicProgressLine(previewMet)
        val strengthMetLine = formatStrengthProgressLine(previewMet)
        assertTrue(aerobicMetLine.contains("已达标"))
        assertTrue(aerobicMetLine.contains("180"))
        assertTrue(strengthMetLine.contains("已达标"))
        assertTrue(strengthMetLine.contains("3"))
        assertFalse(formatHomeAerobicChip(previewMet).contains("差"))
        assertFalse(formatHomeStrengthChip(previewMet).contains("差"))

        // Exceeding ideal: 210 min + 4 strength -> NO negative numbers!
        val exceeded = WeeklyExerciseProgress(
            weekKey = "2026-W51",
            weekStartDay = "2026-12-14",
            weekEndDay = "2026-12-20",
            aerobicMinutes = 210,
            strengthSessions = 4,
        )
        assertEquals(0, exceeded.aerobicRemainingToTarget)
        assertEquals(0, exceeded.aerobicRemainingToIdeal)
        assertEquals(0, exceeded.strengthRemainingToTarget)
        assertEquals(0, exceeded.strengthRemainingToIdeal)
        assertTrue(exceeded.bothIdealsMet)
        assertFalse(formatAerobicProgressLine(exceeded).contains("-"))
        assertFalse(formatStrengthProgressLine(exceeded).contains("-"))

        // Next week Monday (2026-12-21) starts fresh at 0/0
        val nextWeek = JournalEngine.weeklyExerciseProgress(checkins, "2026-12-21")
        assertEquals("2026-12-21", nextWeek.weekStartDay)
        assertEquals(0, nextWeek.aerobicMinutes)
        assertEquals(0, nextWeek.strengthSessions)
    }

    @Test
    fun snoozeDedupExplicitOffSyncedCompletionAndNoCrossDayChase() {
        val dir = temp.newFolder()
        val settingsRepo = SettingsRepository(dir)
        val journals = JournalRepository(dir)

        assertFalse(isReflectionPromptDueNow(journals.data.value, settingsRepo.settings.value, at(day, 21, 0), zone))
        journals.setReflectionReminder("21:00", now = at(day, 20, 58))
        assertFalse(isReflectionPromptDueNow(journals.data.value, settingsRepo.settings.value, at(day, 20, 59), zone))
        assertTrue(isReflectionPromptDueNow(journals.data.value, settingsRepo.settings.value, at(day, 21, 0), zone))

        // Snooze 30 min at 21:00 -> still pending, suppressed until 21:30, survives restart
        settingsRepo.snoozeReflectionReminder(minutes = 30L, nowMs = at(day, 21, 0), zone = zone)
        val reloadedSettings = SettingsRepository(dir).settings.value
        assertTrue(reflectionPending(journals.data.value, key))
        assertFalse(isReflectionPromptDueNow(journals.data.value, reloadedSettings, at(day, 21, 15), zone))
        assertTrue(isReflectionPromptDueNow(journals.data.value, reloadedSettings, at(day, 21, 30), zone))
        val scheduledSnooze = dailyReminders(TodoData(), journals.data.value, reloadedSettings, day, zone).single()
        assertEquals(at(day, 21, 30), scheduledSnooze.at)

        // Synced completion from remote device suppresses both foreground prompt and OS reminder
        journals.mergeFromSync(
            JournalData(
                dailyCheckins = listOf(
                    DailyReflectionCheckin(
                        id = dailyCheckinId(key),
                        dateKey = key,
                        breathSeverity = 0,
                        aerobicMinutes = 30,
                        strengthDone = false,
                        completedAt = at(day, 21, 10),
                        createdAt = at(day, 21, 10),
                        updatedAt = at(day, 21, 10),
                    ),
                ),
            ),
            nowMs = at(day, 21, 12),
        )
        assertFalse(isReflectionPromptDueNow(journals.data.value, reloadedSettings, at(day, 21, 30), zone))
        assertTrue(dailyReminders(TodoData(), journals.data.value, reloadedSettings, day, zone).isEmpty())

        // Tomorrow (2026-12-17): late-night snooze at 23:45 clamps to midnight and never chases into 2026-12-18
        val tomorrow = day.plusDays(1)
        val endOfTomorrow = tomorrow.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        assertEquals(endOfTomorrow, computeReflectionSnoozeUntil(at(tomorrow, 23, 45), 30L, zone))
        settingsRepo.snoozeReflectionReminder(minutes = 30L, nowMs = at(tomorrow, 23, 45), zone = zone)
        assertTrue(dailyReminders(TodoData(), journals.data.value, settingsRepo.settings.value, tomorrow, zone).isEmpty())
        assertFalse(isReflectionPromptDueNow(journals.data.value, settingsRepo.settings.value, at(tomorrow, 23, 55), zone))
        // Day after tomorrow starts clean at 21:00
        val dayAfter = tomorrow.plusDays(1)
        val freshTrigger = dailyReminders(TodoData(), journals.data.value, settingsRepo.settings.value, dayAfter, zone).single()
        assertEquals(at(dayAfter, 21, 0), freshTrigger.at)

        // Explicit OFF suppresses even when snooze existed
        journals.setReflectionReminder(null, now = at(dayAfter, 20, 0))
        assertFalse(isReflectionPromptDueNow(journals.data.value, settingsRepo.settings.value, at(dayAfter, 21, 0), zone))
        assertTrue(dailyReminders(TodoData(), journals.data.value, settingsRepo.settings.value, dayAfter, zone).isEmpty())
    }

    @Test
    fun legacySyncCompatExtensionPreservationAndPrivacyBoundary() {
        // Legacy journals.json without dailyCheckins decodes cleanly
        val legacyRaw = Json.parseToJsonElement(
            """{"version":1,"entries":[{"id":"reflection:t1:2026-12-16","dateKey":"2026-12-16","title":"复盘","content":"旧端完成","topicId":"t1","createdAt":100,"updatedAt":100}],"reflectionTopics":[{"id":"t1","name":"复盘","order":0,"createdAt":100}]}"""
        ).jsonObject
        val legacyDecoded = decodeRemote(legacyRaw, JournalData.serializer(), JournalData())
        assertTrue(legacyDecoded.dailyCheckins.isEmpty())
        assertTrue(isReflectionCompleted(legacyDecoded, "2026-12-16"))

        // Unknown fields on dailyCheckins survive preserveRemoteFields and mergeProjection
        val localProj = buildJsonObject {
            put("todos", buildJsonObject { put("version", 6); put("habits", Json.parseToJsonElement("[]")) })
            put("journals", todoCodec.encodeToJsonElement(JournalData.serializer(), legacyDecoded))
        }
        val remoteProj = buildJsonObject {
            put("todos", buildJsonObject { put("version", 6); put("habits", Json.parseToJsonElement("[]")) })
            put(
                "journals",
                Json.parseToJsonElement(
                    """{
                        "version":1,
                        "entries":[],
                        "reflectionTopics":[],
                        "dailyCheckins":[{
                            "id":"daily-checkin:2026-12-16",
                            "dateKey":"2026-12-16",
                            "breathSeverity":2,
                            "aerobicMinutes":45,
                            "strengthDone":true,
                            "completedAt":2000,
                            "createdAt":1500,
                            "updatedAt":2000,
                            "deletedAt":null,
                            "extensionV1":"保留"
                        }],
                        "reflectionReminderTime":"21:00",
                        "reflectionReminderUpdatedAt":2000
                    }"""
                ),
            )
        }
        val mergedProj = mergeProjection(habits = true, local = localProj, heads = listOf(remoteProj), now = 3000L)
        val mergedCheckins = mergedProj.getValue("journals").jsonObject.getValue("dailyCheckins").jsonArray
        assertEquals(1, mergedCheckins.size)
        val item = mergedCheckins.single().jsonObject
        assertEquals("保留", item["extensionV1"]?.jsonPrimitive?.content)
        assertEquals(2, item["breathSeverity"]?.jsonPrimitive?.int)
        assertEquals(45, item["aerobicMinutes"]?.jsonPrimitive?.int)

        // Plaintext Drive details MUST NOT leak breathSeverity or dailyCheckins
        val cloud = TodoCloud({ error("unused") }, habits = true)
        val details = cloud.details(mergedProj)
        assertTrue(details.none { it.key.contains("checkin", ignoreCase = true) || it.content.contains("breathSeverity") })

        // Verify exact input parser helper
        assertNull(parseAerobicMinutesInput(""))
        assertEquals(0, parseAerobicMinutesInput("0"))
        assertEquals(45, parseAerobicMinutesInput("45"))
        assertEquals(1440, parseAerobicMinutesInput("9999"))
    }

    @Test
    fun dotNotesStayIndependentAndTopicsAreOptionalWhenCheckingIn() {
        val dir = temp.newFolder()
        val journals = JournalRepository(dir)
        val now = at(day, 20, 0)
        val rewards = RewardRepository(dir)
        val dot = JournalEntry("dot:one", key, title = "Dot 整理", content = "整理的内容", createdAt = now)
        journals.mergeFromSync(JournalData(entries = listOf(dot)), nowMs = now)
        assertFalse(isReflectionCompleted(journals.data.value, key))
        val plan = checkNotNull(journals.saveTomorrowPlan(key, "整理行李", rewards, now = now + 1))
        assertEquals(dot, journals.data.value.activeEntries().single { it.id == dot.id })
        val note = checkNotNull(journals.addEntry(dateKey = key, content = "随记", nowMs = now + 2))
        assertEquals("随记", note.content)
        assertNull(note.topicId)
        assertEquals(plan.id, journals.saveTomorrowPlan(key, "整理书桌", rewards, now = now + 3)?.id)
        assertEquals(note, journals.data.value.activeEntries().single { it.id == note.id })
        assertTrue(journals.data.value.dailyCheckins.isEmpty())
        journals.saveTopic(ReflectionTopic("a", "复盘 A"), now = now + 4)
        journals.saveDailyCheckin(key, null, null, null, markCompleted = true, now = now + 5)
        assertTrue(isReflectionCompleted(journals.data.value, key))
    }

    @Test
    fun completedMobileCheckinAndDesktopReplayThroughHabitsProjection() {
        val date = LocalDate.parse("2026-12-19")
        val now = at(date, 21, 12)
        fun stores(): com.self.phonetodo.sync.TodoStores {
            val dir = temp.newFolder()
            val rewards = RewardRepository(dir)
            return com.self.phonetodo.sync.TodoStores(
                com.self.phonetodo.data.TodoRepository(dir, rewards), JournalRepository(dir),
                com.self.phonetodo.data.ThoughtRepository(dir), rewards,
            )
        }
        val source = stores()
        source.journalRepository.saveDailyCheckin(date.toString(), 0, 0, false, markCompleted = true, now = now)
        val local = TodoCloud({ source }, habits = true).snapshot()
        val bridge = File("build/quick-diet").apply { mkdirs() }
        File(bridge, "mobile-reflection.json").writeText(local.toString())
        val desktop = File(bridge, "desktop-reflection.json")
        val incoming = if (desktop.isFile) Json.parseToJsonElement(desktop.readText()).jsonObject else local
        val target = stores()
        val journal = target.journalRepository
        journal.saveDailyCheckin(date.toString(), null, null, null, markCompleted = false, now = at(date, 19, 30))
        assertTrue(reflectionPending(journal.data.value, date.toString()))
        val cloud = TodoCloud({ target }, habits = true)
        val offline = cloud.snapshot()
        repeat(2) {
            val before = cloud.snapshot()
            cloud.apply(before, mergeProjection(true, before, listOf(incoming, offline), now + it)) {}
            val checkin = journal.data.value.dailyCheckins.single()
            assertEquals(0, checkin.breathSeverity)
            assertEquals(if (desktop.isFile) 30 else 0, checkin.aerobicMinutes)
            assertEquals(false, checkin.strengthDone)
            assertEquals(if (desktop.isFile) 1797714060000L else now, checkin.completedAt)
            assertTrue(isReflectionCompleted(journal.data.value, date.toString()))
            val snoozed = AppSettings(reflectionReminderTime = "20:00", reflectionSnoozedDay = date.toString(),
                reflectionSnoozedUntilMs = now - 1)
            assertTrue(dailyReminders(TodoData(), journal.data.value, snoozed, date, zone).isEmpty())
        }
        File(bridge, "reflection-readback.json").writeText(cloud.snapshot().toString())
    }

    @Test
    fun productionSerializerRoundTripAndOptionalBridgeExport() {
        val dir = temp.newFolder()
        val rewards = RewardRepository(dir)
        val todos = com.self.phonetodo.data.TodoRepository(dir, rewards)
        val thoughts = com.self.phonetodo.data.ThoughtRepository(dir)
        val journals = JournalRepository(dir)

        todos.addHabit(name = "晨读")
        val habitId = todos.data.value.habits.single().id
        todos.toggleHabitCheck(habitId, "2026-12-16", now = at(LocalDate.parse("2026-12-16"), 8, 10), allowAnyDay = true)

        journals.saveTopic(
            ReflectionTopic(id = "topic-daily", name = "今日复盘", prompt = "做得好的\n可微调的", points = 5, order = 0),
            now = at(LocalDate.parse("2026-12-14"), 20, 0),
        )
        journals.setReflectionReminder("21:00", now = at(LocalDate.parse("2026-12-14"), 20, 5))
        journals.saveReflection("topic-daily", "2026-12-15", "稳步推进", rewards, now = at(LocalDate.parse("2026-12-15"), 21, 0), markDraftCheckin = true)
        journals.saveDailyCheckin("2026-12-15", breathSeverity = 0, aerobicMinutes = 0, strengthDone = false, markCompleted = true, now = at(LocalDate.parse("2026-12-15"), 21, 5))
        journals.saveReflection("topic-daily", "2026-12-16", "完成有氧与力量", rewards, now = at(LocalDate.parse("2026-12-16"), 21, 0), markDraftCheckin = true)
        journals.saveDailyCheckin("2026-12-16", breathSeverity = 1, aerobicMinutes = 110, strengthDone = true, markCompleted = true, now = at(LocalDate.parse("2026-12-16"), 21, 5))
        journals.saveDailyCheckin("2026-12-17", breathSeverity = null, aerobicMinutes = null, strengthDone = null, markCompleted = false, now = at(LocalDate.parse("2026-12-17"), 20, 30))

        val cloud = TodoCloud({ com.self.phonetodo.sync.TodoStores(todos, journals, thoughts, rewards) }, habits = true)
        val snapshot = cloud.snapshot()
        val envelope = buildJsonObject {
            put("v", 1)
            put("scope", "habits")
            put("epoch", "")
            put("parents", Json.parseToJsonElement("[]"))
            put("data", snapshot)
        }
        val wireText = envelope.toString() + "\n"
        val decoded = decodeRemote(snapshot.getValue("journals").jsonObject, JournalData.serializer(), JournalData())
        assertEquals(3, decoded.dailyCheckins.size)
        assertEquals(listOf("2026-12-17", "2026-12-16", "2026-12-15"), decoded.dailyCheckins.map { it.dateKey })
        val weekly = JournalEngine.weeklyExerciseProgress(decoded.dailyCheckins, "2026-12-16")
        assertEquals(110, weekly.aerobicMinutes)
        assertEquals(40, weekly.aerobicRemainingToTarget)
        assertEquals(1, weekly.strengthSessions)
        assertEquals(1, weekly.strengthRemainingToTarget)

        val exportPath = System.getenv("TOOLBOX_EXPORT_ANDROID_SAMPLE")?.takeIf { it.isNotBlank() }
        if (exportPath != null) {
            val out = File(exportPath)
            out.parentFile?.mkdirs()
            out.writeBytes(wireText.toByteArray(Charsets.UTF_8))
        }

        val winSamplePaths = System.getenv("TOOLBOX_VERIFY_WINDOWS_SAMPLE")
            ?.split(';')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        for (winSamplePath in winSamplePaths) {
            val winFile = File(winSamplePath)
            assertTrue("Windows sample missing: $winSamplePath", winFile.isFile)
            val winBytes = winFile.readBytes()
            val winDigest = java.security.MessageDigest.getInstance("SHA-256").digest(winBytes)
                .joinToString("") { "%02x".format(it) }
            assertEquals("203a185e677d8d50bb7ba9488beedb1652f6731367e07845e87722eccb56c9b9", winDigest)
            val winEnvelope = Json.parseToJsonElement(winBytes.toString(Charsets.UTF_8)).jsonObject
            assertEquals(1, winEnvelope.getValue("v").jsonPrimitive.int)
            assertEquals("habits", winEnvelope.getValue("scope").jsonPrimitive.content)
            val winData = winEnvelope.getValue("data").jsonObject
            val winJournals = decodeRemote(winData.getValue("journals").jsonObject, JournalData.serializer(), JournalData())
            assertEquals(6, winJournals.dailyCheckins.size)
            assertEquals(listOf("2026-12-20", "2026-12-19", "2026-12-18", "2026-12-17", "2026-12-16", "2026-12-15"), winJournals.dailyCheckins.map { it.dateKey })
            val d18 = winJournals.activeDailyCheckin("2026-12-18")!!
            assertEquals(0, d18.breathSeverity)
            assertEquals(0, d18.aerobicMinutes)
            assertEquals(false, d18.strengthDone)
            assertFalse(reflectionPending(winJournals, "2026-12-18"))
            val d19 = winJournals.activeDailyCheckin("2026-12-19")!!
            assertNull(d19.breathSeverity)
            assertNull(d19.aerobicMinutes)
            assertNull(d19.strengthDone)
            assertNull(d19.completedAt)
            assertTrue(reflectionPending(winJournals, "2026-12-19"))
            assertFalse(reflectionPending(winJournals, "2026-12-20"))
            val winWeekly = JournalEngine.weeklyExerciseProgress(winJournals.dailyCheckins, "2026-12-16")
            assertEquals(210, winWeekly.aerobicMinutes)
            assertEquals(3, winWeekly.strengthSessions)
            assertTrue(winWeekly.bothIdealsMet)
            assertEquals(0, winWeekly.aerobicRemainingToTarget)
            assertEquals(0, winWeekly.strengthRemainingToTarget)

            // Commutative & idempotent merge between Android production snapshot and Windows production sample
            val mergedAW = mergeProjection(habits = true, local = snapshot, heads = listOf(winData), now = 1_770_000_500_000L)
            val mergedWA = mergeProjection(habits = true, local = winData, heads = listOf(snapshot), now = 1_770_000_500_000L)
            val decodedAW = decodeRemote(mergedAW.getValue("journals").jsonObject, JournalData.serializer(), JournalData())
            val decodedWA = decodeRemote(mergedWA.getValue("journals").jsonObject, JournalData.serializer(), JournalData())
            assertEquals(decodedAW, decodedWA)
            val replayed = mergeProjection(habits = true, local = mergedAW, heads = listOf(mergedAW), now = 1_770_000_500_000L)
            assertEquals(decodedAW, decodeRemote(replayed.getValue("journals").jsonObject, JournalData.serializer(), JournalData()))
            val d17Wire = mergedAW.getValue("journals").jsonObject.getValue("dailyCheckins").jsonArray
                .single { it.jsonObject.getValue("dateKey").jsonPrimitive.content == "2026-12-17" }.jsonObject
            assertEquals("保留", d17Wire["extensionV1"]?.jsonPrimitive?.content)
            val details = cloud.details(mergedAW)
            assertTrue(details.none { it.key.contains("checkin", ignoreCase = true) || it.content.contains("breathSeverity") })
        }
    }
}
