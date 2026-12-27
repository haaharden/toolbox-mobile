package com.self.phonetodo

import com.self.phonetodo.data.JournalRepository
import com.self.phonetodo.data.SettingsRepository
import com.self.phonetodo.domain.*
import com.self.phonetodo.model.*
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DailyReminderRecoveryTests {
    @get:Rule val temp = TemporaryFolder()
    private val day = LocalDate.parse("2026-12-16")
    private val zone = ZoneId.of("Asia/Shanghai")
    private val key = day.toString()
    private fun at(hour: Int, minute: Int) =
        day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun unsetStaysOffAndYieldsToEditedTimeOrExplicitOff() {
        for (mode in listOf("tasksFolded", "lifeOnly")) {
            val dir = temp.newFolder()
            File(dir, "settings.json").writeText("""{"$mode":true}""")
            val settings = SettingsRepository(dir).settings.value
            val journals = JournalRepository(dir)
            assertTrue(dailyReminders(TodoData(), journals.data.value, settings, day, zone).isEmpty())
            assertEquals(JournalData(), journals.data.value)
            journals.mergeFromSync(JournalData(reflectionReminderTime = "20:25", reflectionReminderUpdatedAt = 1))
            assertEquals("20:25", effectiveReflectionReminderTime(journals.data.value, settings))
            journals.setReflectionReminder(null, now = 2)
            assertNull(effectiveReflectionReminderTime(JournalRepository(dir).data.value, settings))
            assertTrue(dailyReminders(TodoData(), journals.data.value, settings, day.plusDays(1), zone).isEmpty())
        }
    }

    @Test
    fun existingClockWithoutTimestampIsNotOverwrittenByLegacyPhoneTime() {
        val dir = temp.newFolder()
        File(dir, "journals.json").writeText("""{"reflectionReminderTime":"18:45"}""")
        val journals = JournalRepository(dir)
        assertFalse(journals.migrateLegacyReflectionReminder("21:30"))
        assertEquals("18:45", effectiveReflectionReminderTime(journals.data.value))
    }

    @Test
    fun savedEditsAndHistorySurviveRestartAndOnlySuppressTheirOwnDay() {
        val dir = temp.newFolder()
        val rewards = com.self.phonetodo.data.RewardRepository(dir)
        val journals = JournalRepository(dir)
        journals.setReflectionReminder("21:00", now = 1L)
        journals.saveTopic(ReflectionTopic("topic", "Daily"), now = 1L)
        val prev = day.minusDays(1).toString()
        assertTrue(journals.saveReflection("topic", prev, "previous", rewards, now = at(10, 0)))
        assertTrue(journals.saveReflection("topic", key, "today", rewards, now = at(10, 1)))
        assertTrue(journals.saveReflection("topic", key, "edited", rewards, now = at(10, 2)))
        val reloaded = JournalRepository(dir).data.value
        assertEquals(mapOf(prev to "previous", key to "edited"), reloaded.activeEntries().associate { it.dateKey to it.content })
        assertEquals(2, reloaded.activeEntries().size)
        assertTrue(dailyReminders(TodoData(), reloaded, AppSettings(), day, zone).isEmpty())
        val tomorrow = day.plusDays(1)
        val dstZone = ZoneId.of("America/New_York")
        for (localZone in listOf(zone, dstZone)) {
            val trigger = dailyReminders(TodoData(), reloaded, AppSettings(reflectionRemindedOn = key), tomorrow, localZone).single()
            assertEquals(tomorrow.atTime(21, 0).atZone(localZone).toInstant().toEpochMilli(), trigger.at)
        }
    }

    @Test
    fun oldPreferencesMigrateOnceAndSyncedClearsSurviveRestart() {
        for (mode in listOf("tasksFolded", "lifeOnly")) {
            val dir = temp.newFolder()
            File(dir, "settings.json").writeText(
                """{"$mode":true,"reflectionReminderTime":"21:30","keepAliveServiceEnabled":false}"""
            )
            val settings = SettingsRepository(dir)
            val journals = JournalRepository(dir)
            val legacy = settings.settings.value.reflectionReminderTime
            assertEquals("21:30", effectiveReflectionReminderTime(journals.data.value, settings.settings.value))
            assertTrue(journals.migrateLegacyReflectionReminder(legacy, now = 1000))
            settings.update { it.copy(reflectionReminderTime = null) }
            val restart = JournalRepository(dir)
            val prefs = SettingsRepository(dir).settings.value
            assertFalse(prefs.keepAliveServiceEnabled)
            assertEquals(at(21, 30), dailyReminders(TodoData(), restart.data.value, prefs, day, zone).single().at)
            restart.mergeFromSync(JournalData(reflectionReminderUpdatedAt = 1100), nowMs = 1200)
            val cleared = JournalRepository(dir)
            assertFalse(cleared.migrateLegacyReflectionReminder(legacy))
            assertNull(effectiveReflectionReminderTime(cleared.data.value, prefs.copy(reflectionReminderTime = legacy)))
            assertTrue(dailyReminders(TodoData(), cleared.data.value, prefs, day, zone).isEmpty())
        }
    }

    @Test
    fun backgroundRefreshAtDeadlineKeepsWakeUpUntilDeliveryPass() {
        val meal = DailyReminder(null, "Dinner", "18:30", at(18, 30), mealType = MealType.DINNER)
        val reflection = DailyReminder(null, "Review", "21:30", at(21, 30))
        val due = listOf(reflection, meal)
        val midnight = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        assertEquals(meal.at, nextDailyTrigger(due, at(18, 29), midnight, false))
        assertEquals(meal.at, nextDailyTrigger(due, meal.at, midnight, false))
        assertEquals(reflection.at, nextDailyTrigger(due, meal.at, midnight, true))
        val delayed = reflection.at + 5_000L
        assertEquals(delayed, nextDailyTrigger(listOf(reflection), delayed, midnight, false))
        assertEquals(midnight, nextDailyTrigger(listOf(reflection), delayed, midnight, true))
        assertEquals(midnight, nextDailyTrigger(emptyList(), delayed, midnight, false))
    }

    @Test
    fun reflectionOnlyRearmsForNewFutureTimeWithUnfinishedTopics() {
        val prefs = SettingsRepository(temp.newFolder())
        val now = day.atTime(21, 35).atZone(zone)
        val partial = JournalData(
            reflectionTopics = listOf(ReflectionTopic("a", "One"), ReflectionTopic("b", "Two")),
            entries = listOf(JournalEntry("ja", key, content = "Done", topicId = "a")),
            reflectionReminderTime = "22:00",
            reflectionReminderUpdatedAt = 400,
        )
        fun pending(data: JournalData) = dailyReminders(TodoData(), data, prefs.settings.value, day, zone)
        prefs.update { it.copy(reflectionRemindedOn = key) }
        prefs.rearmReflectionIfFuture("21:30", "21:32", now)
        assertTrue(pending(partial).isEmpty())
        prefs.rearmReflectionIfFuture("21:32", "22:00", now)
        assertEquals(at(22, 0), pending(partial).single().at)
        val done = partial.copy(entries = partial.entries + JournalEntry("jb", key, content = "Done", topicId = "b"))
        assertTrue(pending(done).isEmpty())
    }

    @Test
    fun todayIncludesOnlyScheduledHabitsAndKeepsOriginalOrderAndCheckIns() {
        val base = Habit("one", "Read", reminderTime = "08:10")
        val habits = listOf(
            base,
            base.copy(id = "month", scopeKey = "2026-11"),
            base.copy(id = "week", scopeKey = PlannerEngine.weekKeyOfDay("2026-12-09")),
            base.copy(id = "current", scopeKey = PlannerEngine.weekKeyOfDay(key), sortOrder = 1, completedDates = listOf(key)),
            base.copy(id = "wrongDay", frequencyKind = HabitFrequencyKind.WEEKDAYS, weekdays = listOf(1)),
            base.copy(id = "deleted", deletedAt = 123),
            base.copy(id = "archived", archived = true),
        )
        val summary = PlannerEngine.habitDaySummary(habits, key)
        assertEquals(listOf("current", "one"), summary.scheduled.map { it.id })
        assertEquals(1, summary.completedCount)
        val due = dailyReminders(TodoData(habits = habits), JournalData(reflectionReminderUpdatedAt = 1L), AppSettings(), day, zone)
        assertEquals("one", due.single().habitId)
    }
}
