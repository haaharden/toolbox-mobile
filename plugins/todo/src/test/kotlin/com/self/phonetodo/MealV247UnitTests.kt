package com.self.phonetodo

import com.self.phonetodo.data.JournalRepository
import com.self.phonetodo.data.MealRepository
import com.self.phonetodo.data.SettingsRepository
import com.self.phonetodo.data.TodoRepository
import com.self.phonetodo.domain.JournalEngine
import com.self.phonetodo.domain.MealEngine
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.dailyReminders
import com.self.phonetodo.domain.mealDailyReminders
import com.self.phonetodo.domain.rearmMeals
import com.self.phonetodo.model.AppSettings
import com.self.phonetodo.model.Habit
import com.self.phonetodo.model.JournalData
import com.self.phonetodo.model.JournalEntry
import com.self.phonetodo.model.MealAnalysis
import com.self.phonetodo.model.MealType
import com.self.phonetodo.model.PlanScope
import com.self.phonetodo.model.Reminder
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.TodoData
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId

class MealV247UnitTests {

    @Test
    fun existingSettingsKeepRemindersAndIgnoreRetiredFields() {
        val dir = Files.createTempDirectory("settings_meals").toFile()
        try {
            File(dir, "settings.json").writeText(
                """{"version":2,"showDone":true,"removedSetting":"ignored"}""",
                Charsets.UTF_8,
            )
            val repo = SettingsRepository(dir)
            val s = repo.settings.value
            assertTrue(s.showDone)
            assertEquals("08:00", s.mealBreakfastTime)
            assertEquals("12:00", s.mealLunchTime)
            assertEquals("18:30", s.mealDinnerTime)
            assertTrue(s.mealRemindedOn.isEmpty())
            repo.update { it.copy(mealLunchTime = "12:30") }
            assertFalse(File(dir, "settings.json").readText().contains("removedSetting"))
            assertTrue(SettingsRepository(dir).settings.value.showDone)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun mealRemindersHonorDisabledRecordedSuppressedAndLaterTimeRearm() {
        val dir = Files.createTempDirectory("meal_reminders").toFile()
        try {
            val prefs = SettingsRepository(dir)
            val meals = MealRepository(File(dir, "meals"))
            val zone = ZoneId.of("UTC")
            val day = LocalDate.of(2026, 12, 10)
            val dayKey = day.toString()

            // Default settings schedule all 3 main meals
            val initial = mealDailyReminders(meals.data.value, prefs.settings.value, day, zone)
            assertEquals(listOf(MealType.BREAKFAST, MealType.LUNCH, MealType.DINNER), initial.map { it.mealType })

            // Turning off lunch removes only lunch
            prefs.setMealReminder(MealType.LUNCH, null, day.atTime(7, 0).atZone(zone))
            val withoutLunch = mealDailyReminders(meals.data.value, prefs.settings.value, day, zone)
            assertEquals(listOf(MealType.BREAKFAST, MealType.DINNER), withoutLunch.map { it.mealType })

            // Capturing breakfast silently suppresses breakfast reminder for today
            val bfAt = day.atTime(7, 50).atZone(zone).toInstant().toEpochMilli()
            meals.addCapturedMeal(MealType.BREAKFAST, byteArrayOf(1, 2, 3), capturedAt = bfAt, zone = zone)
            val afterBreakfast = mealDailyReminders(meals.data.value, prefs.settings.value, day, zone)
            assertEquals(listOf(MealType.DINNER), afterBreakfast.map { it.mealType })

            // Once dinner is reminded today, it is suppressed
            prefs.update { it.copy(mealRemindedOn = mapOf("dinner" to dayKey)) }
            assertTrue(mealDailyReminders(meals.data.value, prefs.settings.value, day, zone).isEmpty())

            // Moving dinner to a later still-future time on the same day automatically rearms it
            prefs.setMealReminder(MealType.DINNER, "19:30", day.atTime(18, 45).atZone(zone))
            assertFalse("dinner" in prefs.settings.value.mealRemindedOn)
            val rearmed = mealDailyReminders(meals.data.value, prefs.settings.value, day, zone)
            assertEquals(1, rearmed.size)
            assertEquals(MealType.DINNER, rearmed.first().mealType)
            assertEquals("19:30", rearmed.first().time)

            // Changing to a past time does NOT rearm
            prefs.update { it.copy(mealRemindedOn = mapOf("dinner" to dayKey)) }
            prefs.setMealReminder(MealType.DINNER, "18:00", day.atTime(18, 45).atZone(zone))
            assertEquals(dayKey, prefs.settings.value.mealRemindedOn["dinner"])

            // Next day prunes yesterday's marker via rearmMeals
            val nextDayRearmed = rearmMeals(prefs.settings.value, day.plusDays(1).atTime(6, 0).atZone(zone))
            assertTrue(nextDayRearmed.mealRemindedOn.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun mealRepositoryDurabilityQueueNoteRequeueAndCrashRecovery() {
        val dir = Files.createTempDirectory("meal_repo_durable").toFile()
        try {
            val zone = ZoneId.of("UTC")
            val day = LocalDate.of(2026, 12, 10)
            val capturedAt = day.atTime(8, 12).atZone(zone).toInstant().toEpochMilli()

            val repo = MealRepository(dir)
            val record = repo.addCapturedMeal(
                mealType = MealType.BREAKFAST,
                jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x42),
                capturedAt = capturedAt,
                note = "温热少油",
                zone = zone,
                idOverride = "abc123",
            )
            assertEquals("2026-12-10", record.dateKey)
            assertEquals("breakfast-0812-abc123", record.fileStem)
            assertNotNull(repo.imageFileFor(record))
            repo.updateNote(record.id, "加了一个鸡蛋")
            val updated = repo.data.value.activeRecords().first()
            assertEquals("加了一个鸡蛋", updated.note)

            // Simulate reload after process restart
            val reloaded = MealRepository(dir)
            assertEquals(1, reloaded.data.value.activeRecords().size)
            assertEquals("加了一个鸡蛋", reloaded.data.value.activeRecords().first().note)
            assertNotNull(reloaded.imageFileFor(reloaded.data.value.activeRecords().first()))

            // Soft delete removes local image file and active record
            reloaded.deleteMeal(record.id)
            assertTrue(reloaded.data.value.activeRecords().isEmpty())
            assertNull(reloaded.imageFileFor(record))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun analysisDefaultsAndPhotoScaling() {
        val analysis = Json.decodeFromString(
            MealAnalysis.serializer(),
            """{"version":1,"mealId":"m1","foods":["白粥","蒸蛋"],"riskLevel":"low"}""",
        )
        assertFalse(analysis.confirmed)
        assertNull(analysis.inputVersion)
        assertEquals(listOf("白粥", "蒸蛋"), analysis.foods)
        assertEquals("低风险", MealEngine.riskLevelLabel(analysis.riskLevel))

        assertEquals(1280 to 960, MealEngine.computeScaledDimensions(4000, 3000, 1280))
        assertEquals(960 to 1280, MealEngine.computeScaledDimensions(3000, 4000, 1280))
        assertEquals(800 to 600, MealEngine.computeScaledDimensions(800, 600, 1280))
        assertEquals(2, MealEngine.computeInSampleSize(4000, 3000, 1280))
    }

    @Test
    fun reflectionReminderFiresWhenNoTopicsExistAndSkipsOnceTodayEntryWritten() {
        val day = LocalDate.of(2026, 12, 10)
        val zone = ZoneId.of("UTC")
        val settings = AppSettings(reflectionReminderTime = "21:30")

        // No reflection topics, no entries today -> still fires generic "今晚反思"
        val pending = dailyReminders(
            data = TodoData(),
            journals = JournalData(reflectionTopics = emptyList(), entries = emptyList()),
            settings = settings,
            day = day,
            zone = zone,
        )
        assertEquals(1, pending.size)
        assertEquals("今晚反思", pending.first().title)
        assertNull(pending.first().habitId)

        // Writing any non-blank reflection entry today silences the reminder
        val done = dailyReminders(
            data = TodoData(),
            journals = JournalData(
                reflectionTopics = emptyList(),
                entries = listOf(JournalEntry(id = "e1", dateKey = day.toString(), content = "今天很踏实")),
            ),
            settings = settings,
            day = day,
            zone = zone,
        )
        assertTrue(done.isEmpty())
    }

    @Test
    fun sameDayTodosSortByReminderTimeAscendingTimedBeforeUntimedAndClearSortOrderOnTimeEdit() {
        val day = "2026-12-10"
        val tz = "Asia/Shanghai"
        val t0830 = Todo(
            id = "t_0830",
            text = "早会 08:30",
            planScope = PlanScope.DAY,
            planTarget = day,
            reminder = Reminder(date = day, time = "08:30", timeZone = tz),
            createdAt = 100L,
        )
        val t0840 = Todo(
            id = "t_0840",
            text = "站会 08:40",
            planScope = PlanScope.DAY,
            planTarget = day,
            reminder = Reminder(date = day, time = "08:40", timeZone = tz),
            createdAt = 300L, // Created later than 08:30, must still sort AFTER 08:30
        )
        val tUntimed = Todo(
            id = "t_untimed",
            text = "无提醒待办",
            planScope = PlanScope.DAY,
            planTarget = day,
            reminder = null,
            createdAt = 500L, // Created latest, must still sort AFTER timed todos
        )
        val tYesterday = Todo(
            id = "t_yesterday",
            text = "昨日遗留",
            planScope = PlanScope.DAY,
            planTarget = "2026-12-09",
            reminder = Reminder(date = "2026-12-09", time = "20:00", timeZone = tz),
            createdAt = 50L,
        )

        val list = listOf(tUntimed, t0840, t0830, tYesterday)
        val sorted = PlannerEngine.sortPendingTodosForView(list, list.associateBy { it.id })
        assertEquals(listOf("t_yesterday", "t_0830", "t_0840", "t_untimed"), sorted.map { it.id })

        // Two items with explicit manual sortOrder still respect sortOrder
        val manualFirst = t0840.copy(id = "m_1", sortOrder = 0)
        val manualSecond = t0830.copy(id = "m_2", sortOrder = 1)
        val manualSorted = PlannerEngine.sortPendingTodosForView(
            listOf(manualSecond, manualFirst),
            mapOf(manualFirst.id to manualFirst, manualSecond.id to manualSecond),
        )
        assertEquals(listOf("m_1", "m_2"), manualSorted.map { it.id })

        // Editing a todo's reminder time in TodoRepository clears stale sortOrder so it returns to time order
        val dir = Files.createTempDirectory("todo_sort_edit").toFile()
        try {
            val repo = TodoRepository(dir)
            val saved = repo.addTodo(
                text = "改时间测试",
                planScope = PlanScope.DAY,
                planTarget = day,
                reminder = Reminder(date = day, time = "09:00", timeZone = tz),
            )!!
            repo.updateTodo(saved.copy(sortOrder = 0))
            assertEquals(0, repo.data.value.todos.first { it.id == saved.id }.sortOrder)

            repo.updateTodo(saved.copy(sortOrder = 0, reminder = Reminder(date = day, time = "08:30", timeZone = tz)))
            assertNull(repo.data.value.todos.first { it.id == saved.id }.sortOrder)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun reflectionTopicPromptFormatsMultilineHorizontallyWithMiddleDot() {
        assertEquals("饮食 · 运动 · 久坐", JournalEngine.formatPromptInline("饮食\n运动\n\n  久坐  "))
        assertEquals("饮食 · 运动", JournalEngine.formatPromptInline("饮食\r\n  \r\n运动"))
        assertEquals("单行提示词", JournalEngine.formatPromptInline("  单行提示词  "))
        assertEquals("", JournalEngine.formatPromptInline("  \n \r\n "))
    }
}
