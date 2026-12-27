package com.self.phonetodo

import com.self.phonetodo.data.LegacyRewardReplay
import com.self.phonetodo.data.TodoRepository
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.RewardEngine
import com.self.phonetodo.model.Category
import com.self.phonetodo.model.Habit
import com.self.phonetodo.model.HabitFrequencyKind
import com.self.phonetodo.model.Memo
import com.self.phonetodo.model.PhoneUsageMetric
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PlanHorizonType
import com.self.phonetodo.model.PlanMilestone
import com.self.phonetodo.model.PlanScope
import com.self.phonetodo.model.PlanStatus
import com.self.phonetodo.model.Reminder
import com.self.phonetodo.model.Repeat
import com.self.phonetodo.model.RepeatKind
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.RewardRule
import com.self.phonetodo.model.RewardTriggerKind
import com.self.phonetodo.model.StageFocus
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.model.TodoMatchScope
import com.self.phonetodo.reminder.NotificationHelper
import com.self.phonetodo.domain.ReminderCalculator
import com.self.phonetodo.domain.SyncMerger
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.self.phonetodo.ui.components.CIRCULAR_LOOP_REPEATS
import com.self.phonetodo.ui.components.EditorDraftFlushRegistry
import com.self.phonetodo.ui.components.circularInitialIndex
import com.self.phonetodo.ui.components.nearestCircularTargetIndex
import com.self.phonetodo.ui.components.virtualToLogicalIndex
import com.self.phonetodo.ui.todo.ReminderEditorDraft
import com.self.phonetodo.ui.todo.isPointInsideAnyRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZonedDateTime

class PhoneTodoUnitTests {

    @Test
    fun todayFocusOrderPrecedesPinnedWithoutChangingOtherViews() {
        val unpinned = Todo("unpinned", "Unpinned", createdAt = 10)
        val pinned = Todo("pinned", "Pinned", createdAt = 1, pinned = true)
        val focusOne = Todo("one", "First", createdAt = 2, focusOrder = 1)
        val focusTwo = Todo("two", "Second", createdAt = 3, pinned = true, focusOrder = 2)
        val focusThree = Todo("three", "Third", createdAt = 4, focusOrder = 3)
        val todos = listOf(pinned, focusTwo, unpinned, focusThree, focusOne)

        assertEquals(listOf(focusOne, focusTwo, focusThree, pinned, unpinned),
            PlannerEngine.buildViewRows(todos, todos, todayFocusFirst = true).topLevel)
        assertEquals(listOf(focusTwo, pinned, unpinned, focusThree, focusOne),
            PlannerEngine.buildViewRows(todos, todos).topLevel)
    }

    @Test
    fun stageFocusTextEditPreservesSyncedGuardrails() {
        val local = Files.createTempDirectory("stage_focus").toFile()
        try {
            val repo = TodoRepository(local)
            val focus = StageFocus("Before", System.currentTimeMillis(), listOf("One", "Two"))
            repo.updateData { it.copy(stageFocus = focus) }
            repo.updateStageFocus("After")

            val saved = TodoRepository(local).data.value.stageFocus
            assertEquals("After", saved.text)
            assertEquals(focus.guardrails, saved.guardrails)
            assertTrue(saved.updatedAt > focus.updatedAt)
        } finally {
            local.deleteRecursively()
        }
    }

    @Test
    fun foregroundCooldownRequiresFreshPullWheneverAnActiveReminderIsDue() {
        val now = 50_000L
        val due = Todo("due", "Due", reminder = Reminder("2026-12-05", "09:00", "UTC", nextAt = now))
        fun shouldPull(todos: List<Todo>, lastSync: Long = now - 1_000L, cooldown: Long = 10_000L, onlyIfMissed: Boolean = false) =
            ReminderCalculator.needsPullBeforeMissedReminders(todos, now, lastSync, cooldown, onlyIfMissed)

        assertFalse(shouldPull(listOf(
            due.copy(done = true),
            due.copy(deletedAt = now),
            due.copy(reminder = due.reminder!!.copy(nextAt = now + 1)),
        )))
        assertTrue(shouldPull(listOf(due)))
        assertTrue(shouldPull(listOf(due), onlyIfMissed = true))
        assertTrue(shouldPull(emptyList(), lastSync = now - 10_000L))
        assertTrue(shouldPull(emptyList(), cooldown = 0L))
        assertFalse(shouldPull(emptyList(), lastSync = 0L, onlyIfMissed = true))
    }

    @Test
    fun editingOnlyTheMinuteOfASnoozedReminderKeepsTheDisplayedHourAndDay() {
        val snoozedAt = Instant.parse("2026-12-06T00:05:00Z").toEpochMilli()
        val original = Reminder("2026-12-05", "23:55", "UTC", nextAt = snoozedAt)
        val displayed = LocalDateTime.ofInstant(
            Instant.ofEpochMilli(ReminderCalculator.displayEpochMs(original)), ReminderCalculator.safeZone(original.timeZone),
        )
        assertEquals(LocalDateTime.parse("2026-12-06T00:05"), displayed)
        val initial = ReminderEditorDraft(true, displayed, original.repeat)
        val draft = initial.copy(dateTime = displayed.withMinute(6))
        val now = snoozedAt - 60_000L

        val updated = draft.resolve(initial, original, "UTC", now)!!
        assertEquals("2026-12-06", updated.date)
        assertEquals("00:06", updated.time)
        assertEquals(snoozedAt + 60_000L, updated.nextAt)
        assertEquals(original.repeat, updated.repeat)
        assertEquals(original, initial.resolve(initial, original, "UTC", now))
        assertNull(initial.resolve(initial, null, "UTC", now))
    }

    @Test
    fun reminderFireChangesOnlyProgressAndRejectsStaleAlarms() {
        val folder = Files.createTempDirectory("todo-reminder-fire").toFile()
        try {
            val repo = TodoRepository(folder)
            val firedAt = 10_000L
            val reminder = Reminder("2026-12-05", "09:00", "UTC", nextAt = firedAt)
            val pending = Todo("pending", "Task", createdAt = 10L, updatedAt = 500L, reminder = reminder)
            val done = pending.copy(id = "done", done = true)
            val deleted = pending.copy(id = "deleted", deletedAt = 800L)
            val moved = pending.copy(id = "moved", reminder = reminder.copy(nextAt = firedAt + 1L))
            repo.updateData { it.copy(todos = listOf(pending, done, deleted, moved)) }
            var mutations = 0
            repo.onDataMutated = { _, _ -> mutations++ }

            assertEquals(pending, repo.advanceReminderAfterFired(pending.id, firedAt, nowMs = firedAt))
            for (todo in listOf(done, deleted, moved, pending)) {
                assertNull(repo.advanceReminderAfterFired(todo.id, firedAt, nowMs = firedAt))
            }
            assertEquals(1, mutations)
            assertEquals(listOf(pending.copy(reminder = reminder.copy(nextAt = null, lastFiredAt = firedAt)), done, deleted, moved),
                repo.data.value.todos)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun todoAndHabitMutationsUseMonotonicClocksAfterRemoteWrites() {
        val folder = Files.createTempDirectory("todo-sync-clock").toFile()
        try {
            val repo = TodoRepository(folder)
            val day = "2026-12-05"
            val todo = Todo("todo", "Original", createdAt = 101L, updatedAt = 200L, done = true, doneAt = 300L)
            val habit = Habit("habit", "Habit", createdAt = 101L, updatedAt = 200L,
                completedDates = listOf(day), checkUpdatedAt = mapOf(day to 400L))
            val remote = TodoData(todos = listOf(todo), habits = listOf(habit))
            repo.mergeFromSync(remote, nowMs = 500L)
            assertTrue(repo.updateTodo(todo.copy(text = "Edited"), nowMs = 100L))
            assertEquals(301L, repo.data.value.todos.single().updatedAt)
            assertFalse(repo.toggleHabitCheck(habit.id, day, now = 100L))
            assertEquals(401L, repo.data.value.habits.single().checkUpdatedAt[day])
            assertEquals(200L, repo.data.value.habits.single().updatedAt)
            assertEquals(repo.data.value, repo.mergeFromSync(remote, nowMs = 500L))
            repo.deleteTodo(todo.id, now = 90L)
            assertEquals(302L, repo.data.value.todos.single().deletedAt)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun settledPhoneRewardsAreAWriteFreeNoOpAndSeedsYieldToRemoteRecords() {
        val folder = Files.createTempDirectory("reward-sync-defaults").toFile()
        try {
            val repo = LegacyRewardReplay(folder)
            val defaults = repo.data.value
            val defaultRuleTimestamps = listOf(1L, 1L, 1L, 2L, 3L, 4L, 31L, 32L, 33L, 34L)
            assertEquals(listOf(
                "rule_manual_study", "rule_penalty_fingers", "rule_penalty_posture",
                "rule_manual_start", "rule_manual_exercise", "rule_manual_putdown",
                "rule_usage_unlocks_25", "rule_usage_unlocks_40", "rule_usage_screen_120", "rule_usage_screen_210",
            ), defaults.rules.map { it.id })
            assertEquals(defaultRuleTimestamps, defaults.rules.map { it.createdAt })
            assertEquals(defaultRuleTimestamps, defaults.rules.map { it.updatedAt })
            for ((index, item) in defaults.rewards.withIndex()) {
                assertEquals(index + 1L, item.createdAt)
                assertEquals(item.createdAt, item.updatedAt)
            }
            assertTrue(defaults === repo.mergeFromSync(defaults, nowMs = 200L))
            val changed = defaults.rules.single { it.id == "rule_manual_study" }.copy(name = "Customized", updatedAt = 120L)
            val originalRule = defaults.rules.single { it.id == "rule_manual_start" }
            val deletedRule = originalRule.copy(updatedAt = 121L, deletedAt = 121L)
            val deleted = defaults.rewards[0].copy(updatedAt = 122L, deletedAt = 122L)
            val initialItem = defaults.rewards[1]
            val changedItem = initialItem.copy(note = "Remote note", updatedAt = 123L)
            val merged = repo.mergeFromSync(
                RewardData(rules = listOf(changed, deletedRule), rewards = listOf(deleted, changedItem)), nowMs = 200L,
            )
            assertEquals(changed, merged.rules.single { it.id == changed.id })
            assertEquals(deleted, merged.rewards.first())
            repo.saveRewardItem(defaults.rewards.first().copy(name = "Stale draft"), nowMs = 1_000L)
            repo.saveRule(originalRule.copy(name = "Stale rule"), nowMs = 1_000L)
            repo.toggleRuleEnabled(deletedRule.id, !deletedRule.enabled, nowMs = 2_000L)
            assertEquals(deleted, repo.data.value.rewards.first())
            assertEquals(deletedRule, repo.data.value.rules.single { it.id == deletedRule.id })
            val saved = repo.saveRewardItem(initialItem, initialItem.copy(name = "Local name"))!!
            assertEquals("Local name", saved.name)
            assertEquals("Remote note", saved.note)

            val day = "2026-12-05"
            repo.setAutoPointsEnabled(true, 1L)
            repo.settlePhoneUsageForDay(day, unlocks = 100, screenMillis = 100_000L, nowMs = 200L)
            val primary = File(folder, "rewards.json")
            val backup = File(folder, "rewards.json.bak")
            assertTrue(backup.delete())
            val modifiedAt = primary.lastModified()
            var mutations = 0
            repo.onDataMutated = { _, _ -> mutations++ }
            assertTrue(repo.settlePhoneUsageForDay(day, unlocks = 100, screenMillis = 100_000L, nowMs = 300L).alreadySettled)
            assertEquals(0, mutations)
            assertFalse(backup.exists())
            assertEquals(modifiedAt, primary.lastModified())
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun todoUncheckRevokesLatestDayAndNormalizesDuplicateAwards() {
        val folder = Files.createTempDirectory("todo-reward-uncheck").toFile()
        try {
            val repo = LegacyRewardReplay(folder)
            repo.setAutoPointsEnabled(true, 1L)
            val todo = Todo("todo", "Task", rewardPoints = 5)
            val earlier = repo.awardForTodoCompleted(todo, "2026-12-04", 100L).entries.single()
            val latest = repo.awardForTodoCompleted(todo, "2026-12-05", 200L).entries.single()
            val duplicate = latest.copy(id = "synced", createdAt = 190L)
            repo.mergeFromSync(RewardData(ledger = listOf(duplicate)), nowMs = 210L)
            assertEquals(5, repo.revokeForTodoUncompleted(todo.id, nowMs = 220L))
            assertEquals(listOf(earlier), repo.data.value.activeLedger())
            assertEquals(220L, repo.data.value.ledger.single { it.id == latest.id }.revokedAt)
        } finally {
            folder.deleteRecursively()
        }
    }


    @Test
    fun reminderCalculator_monthlyClampsMonthEnd() {
        val rem = Reminder(
            date = "2026-01-31",
            time = "09:00",
            timeZone = "Asia/Shanghai",
            repeat = Repeat(RepeatKind.MONTHLY, interval = 1),
        )
        val after = ZonedDateTime.parse("2026-01-31T09:00:00+08:00").toInstant().toEpochMilli()
        val next = ReminderCalculator.nextOccurrence(rem, after)
        assertNotNull(next)
        val expected = ZonedDateTime.parse("2026-02-28T09:00:00+08:00").toInstant().toEpochMilli()
        assertEquals(expected, next)
    }

    @Test
    fun syncMerger_resolvesLwwAndTombstoneDeletion() {
        val local = TodoData(
            version = 3,
            categories = listOf(Category("c1", "工作", updatedAt = 100L)),
            todos = listOf(
                Todo("t1", "本地旧版", done = false, createdAt = 10L, updatedAt = 100L),
                Todo("t2", "本地已删", done = false, createdAt = 10L, updatedAt = 300L, deletedAt = 300L),
            ),
        )
        val remote = TodoData(
            version = 3,
            categories = listOf(Category("c1", "工作与项目", updatedAt = 200L)),
            todos = listOf(
                Todo("t1", "云端新版", done = true, createdAt = 10L, doneAt = 250L, updatedAt = 250L),
                Todo("t2", "云端未删", done = false, createdAt = 10L, updatedAt = 150L),
                Todo("t3", "电脑新建", done = false, createdAt = 50L, updatedAt = 200L),
            ),
        )

        val merged = SyncMerger.merge(local, remote, nowMs = 1_000L)
        assertEquals("工作与项目", merged.categories.first { it.id == "c1" }.name)
        assertEquals("云端新版", merged.todos.first { it.id == "t1" }.text)
        assertTrue(merged.todos.first { it.id == "t1" }.done)
        assertNotNull(merged.todos.first { it.id == "t2" }.deletedAt)
        assertEquals(2, merged.activeTodos().size)
        assertNull(merged.activeTodos().firstOrNull { it.id == "t2" })

        // Tombstones older than 30 days are pruned cleanly
        val mergedAfter31Days = SyncMerger.merge(
            local,
            remote,
            nowMs = 300L + SyncMerger.TOMBSTONE_TTL_MS + 86_400_000L,
        )
        assertNull(mergedAfter31Days.todos.firstOrNull { it.id == "t2" })
    }

    @Test
    fun firedReminder_staysInPlaceAndFlagsRedUntilCompleted() {
        val t10 = ZonedDateTime.parse("2026-11-24T10:00:00+08:00").toInstant().toEpochMilli()
        val t15 = ZonedDateTime.parse("2026-11-24T15:00:00+08:00").toInstant().toEpochMilli()
        val now = ZonedDateTime.parse("2026-11-24T12:00:00+08:00").toInstant().toEpochMilli()

        val firedTodo = Todo(
            id = "fired",
            text = "十点开会",
            reminder = Reminder("2026-11-24", "10:00", "Asia/Shanghai", Repeat(), nextAt = null, lastFiredAt = t10),
        )
        val futureTodo = Todo(
            id = "future",
            text = "三点交稿",
            reminder = Reminder("2026-11-24", "15:00", "Asia/Shanghai", Repeat(), nextAt = t15),
        )
        val unscheduled = Todo(id = "none", text = "买咖啡", reminder = null)

        val sorted = ReminderCalculator.sortPendingTodos(listOf(unscheduled, futureTodo, firedTodo))
        assertEquals(listOf("fired", "future", "none"), sorted.map { it.id })
        assertTrue(ReminderCalculator.isFiredOrOverdue(firedTodo.reminder!!, now))
        assertFalse(ReminderCalculator.isFiredOrOverdue(futureTodo.reminder!!, now))
        assertTrue(ReminderCalculator.isTodayTodo(firedTodo, now))
        assertTrue(ReminderCalculator.isTodayTodo(futureTodo, now))
        assertFalse(ReminderCalculator.isPastCarryover(firedTodo, now))
    }

    @Test
    fun pastCarryover_separatesYesterdayItemsFromToday() {
        val now = ZonedDateTime.parse("2026-11-24T12:00:00+08:00").toInstant().toEpochMilli()
        val yesterdayRemMs = ZonedDateTime.parse("2026-11-23T18:00:00+08:00").toInstant().toEpochMilli()
        val threeDaysAgoMs = ZonedDateTime.parse("2026-11-21T10:00:00+08:00").toInstant().toEpochMilli()
        val tomorrowRemMs = ZonedDateTime.parse("2026-11-25T09:00:00+08:00").toInstant().toEpochMilli()

        val pastWithRem = Todo(
            id = "p1",
            text = "昨天报销",
            createdAt = yesterdayRemMs,
            reminder = Reminder("2026-11-23", "18:00", "Asia/Shanghai", Repeat(), nextAt = null, lastFiredAt = yesterdayRemMs),
        )
        val pastNoRem = Todo(
            id = "p2",
            text = "三天前未设提醒",
            createdAt = threeDaysAgoMs,
            reminder = null,
        )
        val tomorrowTodo = Todo(
            id = "f1",
            text = "明天交周报",
            createdAt = now,
            reminder = Reminder("2026-11-25", "09:00", "Asia/Shanghai", Repeat(), nextAt = tomorrowRemMs),
        )

        assertTrue(ReminderCalculator.isPastCarryover(pastWithRem, now))
        assertTrue(ReminderCalculator.isPastCarryover(pastNoRem, now))
        assertFalse(ReminderCalculator.isTodayOnlyTodo(pastWithRem, now))
        assertFalse(ReminderCalculator.isTodayOnlyTodo(pastNoRem, now))
        assertTrue(ReminderCalculator.isTodayTodo(pastWithRem, now))
        assertTrue(ReminderCalculator.isTodayTodo(pastNoRem, now))
        assertEquals("3天前", ReminderCalculator.pastUnscheduledLabel(pastNoRem, now))
        assertFalse(ReminderCalculator.isTodayTodo(tomorrowTodo, now))
    }

    @Test
    fun semanticEqualityIgnoresDeviceLocalCollapseState() {
        val a = TodoData(
            version = 3,
            categories = listOf(Category("c1", "工作", collapsed = true, updatedAt = 100L)),
            inboxCollapsed = true,
            todos = listOf(Todo("t1", "买咖啡", createdAt = 10L, updatedAt = 100L)),
        )
        val b = a.copy(
            categories = listOf(Category("c1", "工作", collapsed = false, updatedAt = 100L)),
            inboxCollapsed = false,
        )
        assertTrue(SyncMerger.isSemanticallyEqual(a, b))
    }

    @Test
    fun reminderCalculator_defaultsToThirtyMinutesAndFormatsFutureYear() {
        val now = ZonedDateTime.parse("2026-12-05T23:45:08+08:00")
        val dt = ReminderCalculator.defaultNewReminderDateTime("Asia/Shanghai", now.toInstant().toEpochMilli())
        assertEquals("2026-12-06T00:15", dt.toLocalDateTime().toString())
        assertEquals(0, dt.second)

        val futureYearMs = ZonedDateTime.parse("2030-06-15T09:30:00+08:00").toInstant().toEpochMilli()
        val formatted = ReminderCalculator.formatIn(futureYearMs, "Asia/Shanghai")
        assertTrue("Expected year prefix in '$formatted'", formatted.startsWith("2030/6/15 "))
        assertTrue(formatted.endsWith("09:30"))
    }

    @Test
    fun todoRepository_recoversFromCorruptedPrimaryUsingLatestBackup() {
        val tempDir = Files.createTempDirectory("phonetodo_corrupt_recover").toFile()
        try {
            val repo1 = TodoRepository(tempDir)
            repo1.addTodo("重要待办不可丢")

            // Write a valid backup explicitly and corrupt primary data.json
            val backupDir = File(tempDir, "backups").apply { mkdirs() }
            val primary = File(tempDir, "data.json")
            primary.copyTo(File(backupDir, "data_20261125_130000.json"), overwrite = true)
            primary.writeText("{ truncated corrupted json", Charsets.UTF_8)

            val repo2 = TodoRepository(tempDir)
            val restoredTexts = repo2.data.value.activeTodos().map { it.text }
            assertEquals(listOf("重要待办不可丢"), restoredTexts)
            assertNotNull(repo2.recoveryNotice.value)
            assertTrue(repo2.recoveryNotice.value!!.contains("已自动从备份"))
            val corruptPreserved = tempDir.listFiles()?.any { it.name.startsWith("data.json.corrupt_") } == true
            assertTrue("Corrupted original file must be preserved", corruptPreserved)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun todoRepository_recurringCompleteOnceAdvancesAndFinishPermanentlyEnds() {
        val tempDir = Files.createTempDirectory("phonetodo_recurring").toFile()
        try {
            val repo = TodoRepository(tempDir)
            val today9am = ZonedDateTime.parse("2026-11-25T09:00:00+08:00").toInstant().toEpochMilli()
            val tomorrow9am = ZonedDateTime.parse("2026-11-26T09:00:00+08:00").toInstant().toEpochMilli()
            val dayAfter9am = ZonedDateTime.parse("2026-11-27T09:00:00+08:00").toInstant().toEpochMilli()
            val earlyNow = ZonedDateTime.parse("2026-11-25T08:30:00+08:00").toInstant().toEpochMilli()

            val created = repo.addTodo(
                text = "每天吃药",
                reminder = Reminder(
                    date = "2026-11-25",
                    time = "09:00",
                    timeZone = "Asia/Shanghai",
                    repeat = Repeat(RepeatKind.DAILY, interval = 1),
                    nextAt = today9am,
                    lastFiredAt = null,
                ),
            )!!

            // 1. Complete early before 09:00 -> advances cleanly to tomorrow 09:00 and stays active
            val resEarly = repo.toggleTodoDone(created.id, now = earlyNow)!!
            assertEquals(tomorrow9am, resEarly.advancedNextAt)
            val afterEarly = repo.data.value.activeTodos().first { it.id == created.id }
            assertFalse(afterEarly.done)
            assertEquals(tomorrow9am, afterEarly.reminder?.nextAt)
            assertNull(afterEarly.reminder?.lastFiredAt)

            // 2. Undo restores exact previous state
            assertTrue(repo.undoTodoToggle(resEarly))
            val afterUndo = repo.data.value.activeTodos().first { it.id == created.id }
            assertEquals(today9am, afterUndo.reminder?.nextAt)

            // 3. Advance again after undo, then fire the occurrence actually scheduled for tomorrow.
            assertEquals(tomorrow9am, repo.toggleTodoDone(created.id, now = earlyNow)?.advancedNextAt)
            assertNotNull(repo.advanceReminderAfterFired(created.id, tomorrow9am, nowMs = tomorrow9am))
            val afterFired = repo.data.value.activeTodos().first { it.id == created.id }
            assertEquals(tomorrow9am, afterFired.reminder?.lastFiredAt)
            val resAfterFire = repo.toggleTodoDone(
                created.id,
                now = ZonedDateTime.parse("2026-11-26T09:15:00+08:00").toInstant().toEpochMilli(),
            )!!
            assertEquals(dayAfter9am, resAfterFire.advancedNextAt)
            assertNull(repo.data.value.activeTodos().first { it.id == created.id }.reminder?.lastFiredAt)

            // 4. Permanently finishing ends the series, even if the todo is later reopened.
            repo.finishTodoPermanently(created.id)
            val finished = repo.data.value.activeTodos().first { it.id == created.id }
            assertTrue(finished.done)
            assertEquals(RepeatKind.NONE, finished.reminder?.repeat?.kind)
            assertNull(finished.reminder?.nextAt)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun wheelPicker_circularWrappingMapsBoundariesAndShortestJump() {
        val minuteCount = 60
        val minuteTotal = minuteCount * CIRCULAR_LOOP_REPEATS
        val startAtZeroMinute = circularInitialIndex(0, minuteCount)
        // Above 00 wraps back to 59, below 00 is 01
        assertEquals(0, virtualToLogicalIndex(startAtZeroMinute, minuteCount, circular = true))
        assertEquals(59, virtualToLogicalIndex(startAtZeroMinute - 1, minuteCount, circular = true))
        assertEquals(1, virtualToLogicalIndex(startAtZeroMinute + 1, minuteCount, circular = true))

        // Shortest-path target across 00 <-> 59 boundary
        assertEquals(
            startAtZeroMinute - 1,
            nearestCircularTargetIndex(startAtZeroMinute, 59, minuteCount, minuteTotal),
        )
        assertEquals(
            startAtZeroMinute,
            nearestCircularTargetIndex(startAtZeroMinute - 1, 0, minuteCount, minuteTotal),
        )
        // Preset +10min from 58 -> 08 moves forward by +10 rather than jumping backward -50
        val atMinute58 = circularInitialIndex(58, minuteCount)
        assertEquals(
            atMinute58 + 10,
            nearestCircularTargetIndex(atMinute58, 8, minuteCount, minuteTotal),
        )

        val hourCount = 24
        val hourTotal = hourCount * CIRCULAR_LOOP_REPEATS
        val startAtZeroHour = circularInitialIndex(0, hourCount)
        // Above 00 wraps back to 23, below 23 wraps to 00
        assertEquals(23, virtualToLogicalIndex(startAtZeroHour - 1, hourCount, circular = true))
        assertEquals(
            startAtZeroHour - 1,
            nearestCircularTargetIndex(startAtZeroHour, 23, hourCount, hourTotal),
        )
        assertEquals(
            startAtZeroHour,
            nearestCircularTargetIndex(startAtZeroHour - 1, 0, hourCount, hourTotal),
        )

        // Non-circular mode keeps indices clamped
        assertEquals(0, virtualToLogicalIndex(-1, 90, circular = false))
        assertEquals(89, virtualToLogicalIndex(120, 90, circular = false))
    }

    @Test
    fun customRepeat_monToSatSkipsSundayAndFormatsNaturally() {
        val monToSat = Repeat(
            kind = RepeatKind.WEEKLY,
            interval = 1,
            weekdays = listOf(1, 2, 3, 4, 5, 6),
        )
        assertTrue(ReminderCalculator.isCustomRepeat(monToSat))
        assertFalse(ReminderCalculator.isCustomRepeat(Repeat(RepeatKind.DAILY, 1)))
        assertFalse(ReminderCalculator.isCustomRepeat(Repeat(RepeatKind.WEEKLY, 1)))
        assertTrue(ReminderCalculator.isCustomRepeat(Repeat(RepeatKind.DAILY, 2)))

        // Saturday 09:00 fires -> next must skip Sunday (2026-11-29) and land on Monday (2026-11-30) 09:00
        val rem = Reminder(
            date = "2026-11-28",
            time = "09:00",
            timeZone = "Asia/Shanghai",
            repeat = monToSat,
        )
        val sat9am = ZonedDateTime.parse("2026-11-28T09:00:00+08:00").toInstant().toEpochMilli()
        val mon9am = ZonedDateTime.parse("2026-11-30T09:00:00+08:00").toInstant().toEpochMilli()
        assertEquals(mon9am, ReminderCalculator.nextOccurrence(rem, sat9am))

        // Created on Sunday -> first occurrence skips Sunday and lands on Monday
        val sundayRem = rem.copy(date = "2026-11-29")
        val sun8am = ZonedDateTime.parse("2026-11-29T08:00:00+08:00").toInstant().toEpochMilli()
        assertEquals(mon9am, ReminderCalculator.nextOccurrence(sundayRem, sun8am))

        // Every 2 weeks on Mon/Wed/Fri skips the alternating week
        val biweeklyMwf = Reminder(
            date = "2026-11-23", // Monday
            time = "09:00",
            timeZone = "Asia/Shanghai",
            repeat = Repeat(RepeatKind.WEEKLY, interval = 2, weekdays = listOf(1, 3, 5)),
        )
        val friNov27 = ZonedDateTime.parse("2026-11-27T09:00:00+08:00").toInstant().toEpochMilli()
        val monDec07 = ZonedDateTime.parse("2026-12-07T09:00:00+08:00").toInstant().toEpochMilli()
        assertEquals(monDec07, ReminderCalculator.nextOccurrence(biweeklyMwf, friNov27))

        // Toggle weekday normalizes order and never removes the last selected day
        assertEquals(listOf(1, 2, 3, 4, 5, 6), ReminderCalculator.toggleWeekday(listOf(1, 2, 3, 4, 5, 6, 0), 0))
        assertEquals(listOf(1), ReminderCalculator.toggleWeekday(listOf(1), 1))

        // Clean Chinese descriptions
        assertEquals("每周一至周六", ReminderCalculator.describeRepeat(monToSat, "2026-11-28"))
        assertEquals("每周一至周五", ReminderCalculator.describeRepeat(Repeat(RepeatKind.WEEKLY, 1, listOf(1, 2, 3, 4, 5)), "2026-11-28"))
        assertEquals("每周末", ReminderCalculator.describeRepeat(Repeat(RepeatKind.WEEKLY, 1, listOf(6, 0)), "2026-11-28"))
        assertEquals("每周一", ReminderCalculator.describeRepeat(Repeat(RepeatKind.WEEKLY, 1, listOf(1)), "2026-11-28"))
        assertEquals("每天", ReminderCalculator.describeRepeat(Repeat(RepeatKind.WEEKLY, 1, listOf(1, 2, 3, 4, 5, 6, 0)), "2026-11-28"))
        assertEquals("每 2 周 周一、三、五", ReminderCalculator.describeRepeat(biweeklyMwf.repeat, "2026-11-23"))
        assertEquals("每 2 天", ReminderCalculator.describeRepeat(Repeat(RepeatKind.DAILY, 2), "2026-11-28"))
    }

    @Test
    fun notificationCleanup_clearsCompletedRecurringDeletedAndKeepsPendingFired() {
        val firedAt = ZonedDateTime.parse("2026-11-27T09:00:00+08:00").toInstant().toEpochMilli()
        val tomorrow = ZonedDateTime.parse("2026-11-28T09:00:00+08:00").toInstant().toEpochMilli()

        val pendingFired = Todo(
            id = "pending_fired",
            text = "待处理已响铃",
            done = false,
            reminder = Reminder("2026-11-27", "09:00", "Asia/Shanghai", Repeat(), nextAt = null, lastFiredAt = firedAt),
        )
        val completedOneOff = Todo(
            id = "done_oneoff",
            text = "已完成一次性任务",
            done = true,
            doneAt = firedAt + 60_000L,
            reminder = Reminder("2026-11-27", "09:00", "Asia/Shanghai", Repeat(), nextAt = null, lastFiredAt = null),
        )
        val completedRecurringCycle = Todo(
            id = "done_recurring_cycle",
            text = "已完成本次的重复任务",
            done = false,
            reminder = Reminder(
                "2026-11-27",
                "09:00",
                "Asia/Shanghai",
                Repeat(RepeatKind.DAILY, 1),
                nextAt = tomorrow,
                lastFiredAt = null,
            ),
        )
        val deletedTodo = Todo(
            id = "deleted_todo",
            text = "已删除任务",
            deletedAt = firedAt + 60_000L,
            reminder = Reminder("2026-11-27", "09:00", "Asia/Shanghai", Repeat(), nextAt = null, lastFiredAt = firedAt),
        )
        val clearedReminder = Todo(
            id = "cleared_rem",
            text = "已关闭提醒",
            done = false,
            reminder = null,
        )

        val todos = listOf(pendingFired, completedOneOff, completedRecurringCycle, deletedTodo, clearedReminder)
        val testNotifId = NotificationHelper.notificationIdFor("test_reminder_12345")
        val activeIds = setOf(
            NotificationHelper.NOTIFICATION_ID_UNLOCK_FALLBACK,
            testNotifId,
            NotificationHelper.notificationIdFor(pendingFired.id),
            NotificationHelper.notificationIdFor(completedOneOff.id),
            NotificationHelper.notificationIdFor(completedRecurringCycle.id),
            NotificationHelper.notificationIdFor(deletedTodo.id),
            NotificationHelper.notificationIdFor(clearedReminder.id),
        )

        val toCancel = NotificationHelper.computeNotificationIdsToCancel(todos, activeIds)
        assertEquals(
            setOf(
                NotificationHelper.notificationIdFor(completedOneOff.id),
                NotificationHelper.notificationIdFor(completedRecurringCycle.id),
                NotificationHelper.notificationIdFor(deletedTodo.id),
                NotificationHelper.notificationIdFor(clearedReminder.id),
            ),
            toCancel,
        )
        assertFalse(NotificationHelper.notificationIdFor(pendingFired.id) in toCancel)
        assertFalse(NotificationHelper.NOTIFICATION_ID_UNLOCK_FALLBACK in toCancel)
        assertFalse(testNotifId in toCancel)

        // Short-circuits cleanly when no status-bar notifications are active
        assertTrue(NotificationHelper.computeNotificationIdsToCancel(todos, emptySet()).isEmpty())
    }

    @Test
    fun strongAlertPolicy_survivesShortDozeDelaysAndSkipsHoursOldBacklog() {
        assertFalse(NotificationHelper.shouldTriggerStrongAlert(strongAlert = false, delayMs = 0L))
        assertTrue(NotificationHelper.shouldTriggerStrongAlert(strongAlert = true, delayMs = 0L))
        // Previously > 90s delay silently downgraded strong alert; must stay strong within 30 min window
        assertTrue(NotificationHelper.shouldTriggerStrongAlert(strongAlert = true, delayMs = 2 * 60_000L))
        assertTrue(NotificationHelper.shouldTriggerStrongAlert(strongAlert = true, delayMs = NotificationHelper.STRONG_ALERT_MAX_DELAY_MS))
        // Multi-hour backlog (e.g. phone powered off overnight) downgrades cleanly to normal missed notification
        assertFalse(NotificationHelper.shouldTriggerStrongAlert(strongAlert = true, delayMs = NotificationHelper.STRONG_ALERT_MAX_DELAY_MS + 1L))

        // Watch companion compatibility: never ongoing and always uses CATEGORY_REMINDER
        assertFalse(NotificationHelper.isStrongAlertNotificationOngoing())
        assertEquals("reminder", NotificationHelper.notificationCategoryForReminder())
    }

    @Test
    fun plannerEngine_fourHorizonRollUpAndBacklogIsolation() {
        val now = ZonedDateTime.parse("2026-11-29T12:00:00+08:00").toInstant().toEpochMilli()
        val threeDaysAgo = ZonedDateTime.parse("2026-11-26T10:00:00+08:00").toInstant().toEpochMilli()
        val today = "2026-11-29"
        val curWeek = PlannerEngine.weekKeyOfDay(today) // 2026-W48 (Nov 23 - Nov 29)
        val nextWeek = PlannerEngine.shiftWeekKey(curWeek, 1) // 2026-W49 (Nov 30 - Dec 6)
        val curMonth = "2026-11"
        val nextMonth = "2026-12"

        val backlogItem = Todo(
            id = "b1",
            text = "以后想读的书",
            createdAt = threeDaysAgo,
            planScope = PlanScope.BACKLOG,
            planTarget = null,
        )
        val todayItem = Todo(
            id = "d1",
            text = "今日发布",
            createdAt = now,
            planScope = PlanScope.DAY,
            planTarget = today,
        )
        val pastDayItem = Todo(
            id = "d_old",
            text = "昨天没写完的周报",
            createdAt = threeDaysAgo,
            planScope = PlanScope.DAY,
            planTarget = "2026-11-28",
        )
        val weekItem = Todo(
            id = "w1",
            text = "本周验收",
            createdAt = now,
            planScope = PlanScope.WEEK,
            planTarget = curWeek,
        )
        val lastWeekItem = Todo(
            id = "w_old",
            text = "上周遗留重构",
            createdAt = threeDaysAgo,
            planScope = PlanScope.WEEK,
            planTarget = PlannerEngine.shiftWeekKey(curWeek, -1),
        )
        val nextWeekItem = Todo(
            id = "w_next",
            text = "下周评审",
            createdAt = now,
            planScope = PlanScope.WEEK,
            planTarget = nextWeek,
        )

        // Backlog NEVER enters today or past carryover!
        assertFalse(ReminderCalculator.isPastCarryover(backlogItem, now))
        assertFalse(ReminderCalculator.isTodayTodo(backlogItem, now))
        assertFalse(PlannerEngine.matchesDayView(backlogItem, today, now))

        // Past day plan enters carryover
        assertTrue(ReminderCalculator.isPastCarryover(pastDayItem, now))

        // Roll-up ("继续显示"): todayItem appears in Day, Week (curWeek), AND Month (curMonth)
        assertTrue(PlannerEngine.matchesDayView(todayItem, today, now))
        assertTrue(PlannerEngine.matchesWeekView(todayItem, curWeek))
        assertTrue(PlannerEngine.matchesMonthView(todayItem, curMonth))

        // weekItem appears in curWeek and curMonth, NOT in today
        assertFalse(PlannerEngine.matchesDayView(weekItem, today, now))
        assertTrue(PlannerEngine.matchesWeekView(weekItem, curWeek))
        assertTrue(PlannerEngine.matchesMonthView(weekItem, curMonth))

        // Next week (Nov 30 - Dec 6, Thursday Dec 3) belongs uniquely to Dec (2026-12), not Nov
        assertEquals(nextMonth, PlannerEngine.monthKeyOfWeek(nextWeek))
        assertTrue(PlannerEngine.matchesMonthView(nextWeekItem, nextMonth))
        assertFalse(PlannerEngine.matchesMonthView(nextWeekItem, curMonth))

        // Past week rollover detection
        val rollovers = PlannerEngine.pastWeekRollovers(listOf(weekItem, lastWeekItem, nextWeekItem), curWeek)
        assertEquals(listOf("w_old"), rollovers.map { it.id })
    }

    @Test
    fun subtasks_deduplicateInParentViewSurfaceInDayAndCascadeCompletion() {
        val tempDir = Files.createTempDirectory("phonetodo_subtasks").toFile()
        try {
            val repo = TodoRepository(tempDir)
            val parent = repo.addTodo(
                text = "上线规划功能",
                planScope = PlanScope.MONTH,
                planTarget = "2026-11",
            )!!
            val sub1 = repo.addSubtask(parent.id, "改数据模型")!!
            val sub2 = repo.addSubtask(parent.id, "画界面")!!
            // Promote sub1 to Today
            repo.setTodoPlan(sub1.id, PlanScope.DAY, "2026-11-29")

            val allActive = repo.data.value.activeTodos()
            // In Month view: parent & both subtasks match, so subtasks render ONLY inside parent (not duplicated top-level)
            val monthRows = PlannerEngine.buildViewRows(allActive, allActive.filter { PlannerEngine.matchesMonthView(it, "2026-11") })
            assertEquals(listOf(parent.id), monthRows.topLevel.map { it.id })
            assertEquals(2, monthRows.childrenByParent[parent.id]?.size)

            // In Today view: parent is NOT in Today, so sub1 surfaces cleanly as top-level with parent reference
            val now = ZonedDateTime.parse("2026-11-29T12:00:00+08:00").toInstant().toEpochMilli()
            val dayRows = PlannerEngine.buildViewRows(allActive, allActive.filter { PlannerEngine.matchesDayView(it, "2026-11-29", now) })
            assertEquals(listOf(sub1.id), dayRows.topLevel.map { it.id })
            assertEquals(parent.text, dayRows.parentById[sub1.parentId]?.text)

            // Completing all subtasks auto-completes parent
            repo.toggleTodoDone(sub1.id)
            assertFalse(repo.data.value.activeTodos().first { it.id == parent.id }.done)
            val secondRes = repo.toggleTodoDone(sub2.id)!!
            assertEquals(parent.text, secondRes.autoCompletedParentTitle)
            assertTrue(repo.data.value.activeTodos().first { it.id == parent.id }.done)

            // Unchecking a subtask automatically reopens parent
            repo.toggleTodoDone(sub2.id)
            assertFalse(repo.data.value.activeTodos().first { it.id == parent.id }.done)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun habits_flexibleWeeklyFrequencyAndCrdtSyncMerge() {
        val h = Habit(
            id = "hb_run",
            name = "跑步",
            frequencyKind = HabitFrequencyKind.WEEKLY_COUNT,
            weeklyTarget = 3,
            completedDates = listOf("2026-11-23", "2026-11-25", "2026-11-28"),
        )
        val wk = PlannerEngine.weekKeyOfDay("2026-11-29")
        assertEquals(3, PlannerEngine.habitWeeklyCompletedCount(h, wk))
        val chip = PlannerEngine.habitStatusChip(h, "2026-11-29")
        assertEquals("本周 3/3", chip.text)
        assertTrue(chip.met)

        // CRDT per-date merge: local checked 11-23 & 11-24, remote unchecked 11-24 later & checked 11-25
        val localData = TodoData(
            habits = listOf(
                Habit(
                    id = "hb1",
                    name = "背单词",
                    frequencyKind = HabitFrequencyKind.DAILY,
                    completedDates = listOf("2026-11-23", "2026-11-24"),
                    checkUpdatedAt = mapOf("2026-11-23" to 1_000L, "2026-11-24" to 2_000L),
                    createdAt = 100L,
                    updatedAt = 2_000L,
                ),
            ),
        )
        val remoteData = TodoData(
            habits = listOf(
                Habit(
                    id = "hb1",
                    name = "每日背单词",
                    frequencyKind = HabitFrequencyKind.DAILY,
                    completedDates = listOf("2026-11-25"),
                    checkUpdatedAt = mapOf("2026-11-24" to 3_000L, "2026-11-25" to 3_500L),
                    createdAt = 100L,
                    updatedAt = 3_500L,
                ),
            ),
        )
        val merged = SyncMerger.merge(localData, remoteData, nowMs = 10_000L)
        assertEquals(1, merged.habits.size)
        assertEquals("每日背单词", merged.habits.first().name)
        assertEquals(listOf("2026-11-23", "2026-11-25"), merged.habits.first().completedDates)
    }

    @Test
    fun memos_tidyTriggerThresholdAndMaxDaysAndSingleArchiveSync() {
        val now = ZonedDateTime.parse("2026-11-29T18:00:00+08:00").toInstant().toEpochMilli()
        val eightDaysAgo = now - 8L * 86_400_000L

        // 1. Threshold trigger (>= 20)
        val twentyMemos = (1..20).map { i -> Memo(id = "m$i", content = "碎碎念 $i", createdAt = now - i * 1000L) }
        val overCount = PlannerEngine.evaluateMemoTidy(
            activeMemos = twentyMemos,
            memoLastTidiedAt = now,
            enabled = true,
            threshold = 20,
            maxDays = 7,
            lastRemindedDay = "",
            nowMs = now,
        )
        assertTrue(overCount.needsTidy)
        assertTrue(overCount.overThreshold)
        assertFalse(overCount.overDays)

        // 2. Max-days trigger (< 20 memos, but 8 days since last tidy >= 7 days)
        val fewOldMemos = listOf(Memo(id = "old1", content = "早前的灵感", createdAt = eightDaysAgo))
        val overDays = PlannerEngine.evaluateMemoTidy(
            activeMemos = fewOldMemos,
            memoLastTidiedAt = eightDaysAgo,
            enabled = true,
            threshold = 20,
            maxDays = 7,
            lastRemindedDay = "",
            nowMs = now,
        )
        assertTrue(overDays.needsTidy)
        assertFalse(overDays.overThreshold)
        assertTrue(overDays.overDays)
        assertEquals(8, overDays.elapsedDays)

        // 3. Snoozed today suppresses banner/notification
        val snoozed = PlannerEngine.evaluateMemoTidy(
            activeMemos = twentyMemos,
            memoLastTidiedAt = null,
            enabled = true,
            threshold = 20,
            maxDays = 7,
            lastRemindedDay = PlannerEngine.todayDayKey(now),
            nowMs = now,
        )
        assertTrue(snoozed.needsTidy)
        assertTrue(snoozed.snoozedToday)

        // 4. Repository single archive + convert to todo + SyncMerger max(memoLastTidiedAt)
        val tempDir = Files.createTempDirectory("phonetodo_memos").toFile()
        try {
            val repo = TodoRepository(tempDir)
            val m1 = repo.addMemo("记得买降噪耳塞")!!
            val m2 = repo.addMemo("无用的牢骚")!!
            assertEquals(2, repo.data.value.activeMemos().size)

            repo.archiveMemo(m2.id, now = 5_000L)
            assertEquals(1, repo.data.value.activeMemos().size)
            assertEquals(1, repo.data.value.archivedMemos().size)
            assertEquals(5_000L, repo.data.value.memoLastTidiedAt)

            val converted = repo.convertMemoToTodo(m1.id, PlanScope.BACKLOG, null)
            assertNotNull(converted)
            assertEquals("记得买降噪耳塞", converted!!.text)
            assertEquals(0, repo.data.value.activeMemos().size)
            assertEquals(2, repo.data.value.archivedMemos().size)

            val merged = SyncMerger.merge(
                local = TodoData(memoLastTidiedAt = 5_000L),
                remote = TodoData(memoLastTidiedAt = 9_000L),
                nowMs = 10_000L,
            )
            assertEquals(9_000L, merged.memoLastTidiedAt)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun updateMemoAdvancesUpdatedAtShortCircuitsUnchangedAndDeletesBlank() {
        val tempDir = Files.createTempDirectory("phonetodo_memo_edit").toFile()
        try {
            val repo = TodoRepository(tempDir)
            var mutations = 0
            repo.onDataMutated = { _, _ -> mutations++ }

            val created = repo.addMemo("如何规划下季度重点？")!!
            assertEquals(1, mutations)
            val createdTs = created.updatedAt

            // 1. Unchanged content (including surrounding whitespace) short-circuits without advancing updatedAt or triggering sync
            repo.updateMemo(created.id, "  如何规划下季度重点？  ", now = createdTs + 10_000L)
            val afterNoOp = repo.data.value.memos.first { it.id == created.id }
            assertEquals("如何规划下季度重点？", afterNoOp.content)
            assertEquals(createdTs, afterNoOp.updatedAt)
            assertEquals(1, mutations)

            // 2. Real edit trims content and monotonically advances updatedAt even if wall clock <= previous updatedAt
            repo.updateMemo(created.id, "  如何拆解下季度 3 个核心方向？\n先聚焦最重要的一项  ", now = createdTs)
            val afterEdit = repo.data.value.memos.first { it.id == created.id }
            assertEquals("如何拆解下季度 3 个核心方向？\n先聚焦最重要的一项", afterEdit.content)
            assertEquals(createdTs + 1L, afterEdit.updatedAt)
            assertEquals(2, mutations)

            // 3. Archived memo can also be updated and updatedAt moves past archivedAt
            val archiveAt = createdTs + 5_000L
            repo.archiveMemo(created.id, now = archiveAt)
            val archivedMutations = mutations
            repo.updateMemo(created.id, "归档后补充的问题表述", now = archiveAt)
            val afterArchivedEdit = repo.data.value.memos.first { it.id == created.id }
            assertTrue(afterArchivedEdit.archived)
            assertEquals("归档后补充的问题表述", afterArchivedEdit.content)
            assertEquals(archiveAt + 1L, afterArchivedEdit.updatedAt)
            assertEquals(archivedMutations + 1, mutations)

            // 4. Blank update still soft-deletes as repository fallback contract
            repo.updateMemo(created.id, "   ")
            val deleted = repo.data.value.memos.first { it.id == created.id }
            assertNotNull(deleted.deletedAt)
            assertTrue(repo.data.value.activeMemos().isEmpty())
            assertTrue(repo.data.value.archivedMemos().isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun tomorrowPlannedAndPinnedTodoDoesNotLeakIntoToday() {
        val nowMs = ZonedDateTime.parse("2026-11-29T10:00:00+08:00").toInstant().toEpochMilli()
        val todayKey = PlannerEngine.todayDayKey(nowMs)
        val tomorrowKey = PlannerEngine.shiftDayKey(todayKey, 1)

        val tomorrowPinned = Todo(
            id = "t_tom_pin",
            text = "明天交材料",
            pinned = true,
            planScope = PlanScope.DAY,
            planTarget = tomorrowKey,
            createdAt = nowMs,
        )
        assertFalse(PlannerEngine.matchesDayView(tomorrowPinned, todayKey, nowMs))
        assertTrue(PlannerEngine.matchesDayView(tomorrowPinned, tomorrowKey, nowMs))
        assertFalse(ReminderCalculator.isTodayOnlyTodo(tomorrowPinned, nowMs))

        val weekPinned = Todo(
            id = "t_wk_pin",
            text = "本周重要目标",
            pinned = true,
            planScope = PlanScope.WEEK,
            planTarget = PlannerEngine.weekKeyOfDay(todayKey),
            createdAt = nowMs,
        )
        assertFalse(PlannerEngine.matchesDayView(weekPinned, todayKey, nowMs))
        assertFalse(ReminderCalculator.isTodayOnlyTodo(weekPinned, nowMs))

        // Exact regression for a todo with stale planTarget=today (Sun W48) whose active reminder is tomorrow 08:20 (Mon W49)
        val tomorrowRemMs = ZonedDateTime.parse("2026-11-30T08:20:00+08:00").toInstant().toEpochMilli()
        val tomorrowRem = Reminder(
            date = "2026-11-30",
            time = "08:20",
            timeZone = "Asia/Shanghai",
            repeat = Repeat(RepeatKind.DAILY, 1),
            nextAt = tomorrowRemMs,
            lastFiredAt = null,
        )
        val stalePlanTomorrowRem = Todo(
            id = "t_stale_rem",
            text = "规划好事情和时间",
            planScope = PlanScope.DAY,
            planTarget = todayKey,
            reminder = tomorrowRem,
            createdAt = nowMs,
        )
        assertFalse(PlannerEngine.matchesDayView(stalePlanTomorrowRem, todayKey, nowMs))
        assertTrue(PlannerEngine.matchesDayView(stalePlanTomorrowRem, tomorrowKey, nowMs))
        assertFalse(PlannerEngine.matchesWeekView(stalePlanTomorrowRem, PlannerEngine.weekKeyOfDay(todayKey)))
        assertTrue(PlannerEngine.matchesWeekView(stalePlanTomorrowRem, PlannerEngine.weekKeyOfDay(tomorrowKey)))
    }

    @Test
    fun plans_subPlansCascadeSendToTodayMemoPromotionAndLegacyMigration() {
        val tempDir = Files.createTempDirectory("phonetodo_plans").toFile()
        try {
            val repo = TodoRepository(tempDir)
            val plan = repo.addPlan(
                title = "Toolbox 规划重构",
                note = "简洁直观",
                horizonType = PlanHorizonType.QUARTER,
                periodKey = "2026-Q4",
            )!!

            // 1. Sub-plans cascade completion & reopen just like Todos
            val sub1 = repo.addSubPlan(plan.id, "重构规划页")!!
            val sub2 = repo.addSubPlan(plan.id, "精简文案")!!
            val r1 = repo.togglePlanDone(sub1.id)!!
            assertNull(r1.autoCompletedParentTitle)
            assertFalse(repo.data.value.activePlans().first { it.id == plan.id }.isCompleted())

            val r2 = repo.togglePlanDone(sub2.id)!!
            assertEquals(plan.title, r2.autoCompletedParentTitle)
            assertTrue(repo.data.value.activePlans().first { it.id == plan.id }.isCompleted())

            // Unchecking a sub-plan automatically reopens parent
            repo.togglePlanDone(sub2.id)
            assertFalse(repo.data.value.activePlans().first { it.id == plan.id }.isCompleted())

            // 2. One-tap send Plan/Sub-plan to Today Todo with 19:00 / +30m default reminder & duplicate prevention
            val at1400 = ZonedDateTime.parse("2026-11-30T14:00:00+08:00").toInstant().toEpochMilli()
            val sendRes = repo.sendPlanToTodayTodo(sub2.id, "2026-11-30", "Asia/Shanghai", nowMs = at1400)
            assertFalse(sendRes.alreadyExists)
            val sent = sendRes.todo!!
            assertEquals("精简文案", sent.text)
            assertEquals(PlanScope.DAY, sent.planScope)
            assertEquals("2026-11-30", sent.planTarget)
            assertEquals("19:00", sent.reminder?.time)
            assertEquals(sub2.id, sent.planId)

            // Sending again on the same day prevents duplicate creation
            val dupRes = repo.sendPlanToTodayTodo(sub2.id, "2026-11-30", "Asia/Shanghai", nowMs = at1400)
            assertTrue(dupRes.alreadyExists)
            assertEquals(sent.id, dupRes.todo?.id)

            // 19:00 vs +30min boundary tests
            val at1830 = ZonedDateTime.parse("2026-11-30T18:30:00+08:00").toInstant().toEpochMilli()
            val rem1830 = ReminderCalculator.planToTodoDefaultReminder("Asia/Shanghai", at1830)
            assertEquals("2026-11-30", rem1830.date)
            assertEquals("19:00", rem1830.time)

            val at1831 = ZonedDateTime.parse("2026-11-30T18:31:00+08:00").toInstant().toEpochMilli()
            val rem1831 = ReminderCalculator.planToTodoDefaultReminder("Asia/Shanghai", at1831)
            assertEquals("2026-11-30", rem1831.date)
            assertEquals("19:01", rem1831.time)

            val at2345 = ZonedDateTime.parse("2026-11-30T23:45:00+08:00").toInstant().toEpochMilli()
            val rem2345 = ReminderCalculator.planToTodoDefaultReminder("Asia/Shanghai", at2345)
            assertEquals("2026-12-01", rem2345.date)
            assertEquals("00:15", rem2345.time)

            // Atomic creation of a new Plan together with initial sub-plans
            val batchPlan = repo.addPlanWithSubPlans(
                title = "新规划带子项",
                subPlanTitles = listOf("第一步", "第二步"),
            )!!
            assertEquals(
                listOf("第一步", "第二步"),
                repo.data.value.activePlans().filter { it.parentId == batchPlan.id }.sortedBy { it.createdAt }.map { it.title },
            )

            // Stable sortPlans keeps createdAt order even when an older plan is edited (higher updatedAt)
            val older = Plan(id = "p_old", title = "旧规划", createdAt = 100L, updatedAt = 9_999L)
            val newer = Plan(id = "p_new", title = "新规划", createdAt = 500L, updatedAt = 500L)
            assertEquals(listOf("p_new", "p_old"), PlannerEngine.sortPlans(listOf(older, newer)).map { it.id })

            // 3. Memo -> Plan promotion
            val m1 = repo.addMemo("读完《深入理解计算机系统》\n每周至少精读一章")!!
            val promoted = repo.convertMemoToPlan(m1.id)!!
            assertEquals("读完《深入理解计算机系统》", promoted.title)
            assertEquals("每周至少精读一章", promoted.note)

            // 4. Legacy Week/Month parent + subtasks migrate into a Plan + sub-plans
            val legacyParent = repo.addTodo(text = "12月发布大版本", planScope = PlanScope.MONTH, planTarget = "2026-12")!!
            repo.addSubtask(legacyParent.id, "打包 APK")!!
            assertEquals(1, PlannerEngine.legacyWeekMonthTodos(repo.data.value.activeTodos()).size)

            val migratedPlan = repo.migrateLegacyTodoToPlan(legacyParent.id)!!
            assertEquals("12月发布大版本", migratedPlan.title)
            assertEquals(PlanHorizonType.MONTH, migratedPlan.horizonType)
            assertEquals("2026-12", migratedPlan.periodKey)
            assertNull(repo.data.value.activeTodos().firstOrNull { it.id == legacyParent.id })
            val migratedSubPlans = repo.data.value.activePlans().filter { it.parentId == migratedPlan.id }
            assertEquals(listOf("打包 APK"), migratedSubPlans.map { it.title })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun syncMerger_v6PreservesPlansAndPlanIdWhenSyncingWithLegacyV5Desktop() {
        val localV6 = TodoData(
            version = 6,
            plans = listOf(
                Plan(
                    id = "pl_1",
                    title = "减脂到 65kg",
                    note = "少油少糖",
                    milestones = listOf(PlanMilestone("ms_1", "降到 68kg", done = true)),
                    createdAt = 100L,
                    updatedAt = 200L,
                ),
            ),
            stageFocus = StageFocus(text = "12月保持规律作息", updatedAt = 300L),
            todos = listOf(
                Todo(
                    id = "t_1",
                    text = "买体脂秤",
                    planScope = PlanScope.DAY,
                    planTarget = "2026-11-30",
                    planId = "pl_1",
                    createdAt = 100L,
                    updatedAt = 200L,
                ),
            ),
            habits = listOf(
                Habit(
                    id = "hb_1",
                    name = "跑步",
                    planId = "pl_1",
                    createdAt = 100L,
                    updatedAt = 200L,
                ),
            ),
        )

        // Simulate DeskTodo v5 editing the todo text and habit name without knowing about plans / planId / stageFocus
        val remoteV5 = TodoData(
            version = 5,
            plans = emptyList(),
            stageFocus = StageFocus(),
            todos = listOf(
                Todo(
                    id = "t_1",
                    text = "买小米体脂秤",
                    planScope = PlanScope.DAY,
                    planTarget = "2026-11-30",
                    planId = null,
                    createdAt = 100L,
                    updatedAt = 500L,
                ),
            ),
            habits = listOf(
                Habit(
                    id = "hb_1",
                    name = "夜跑 5km",
                    planId = null,
                    createdAt = 100L,
                    updatedAt = 500L,
                ),
            ),
        )

        val merged = SyncMerger.merge(localV6, remoteV5, nowMs = 1_000L)
        // Remote edits are adopted...
        assertEquals("买小米体脂秤", merged.todos.first { it.id == "t_1" }.text)
        assertEquals("夜跑 5km", merged.habits.first { it.id == "hb_1" }.name)
        // ...while v6 plans, stageFocus, and planId links are completely preserved!
        assertEquals(1, merged.plans.size)
        assertEquals("减脂到 65kg", merged.plans.first().title)
        assertEquals("12月保持规律作息", merged.stageFocus.text)
        assertEquals("pl_1", merged.todos.first { it.id == "t_1" }.planId)
        assertEquals("pl_1", merged.habits.first { it.id == "hb_1" }.planId)
        // The extra v6 fields must still participate in the next sync.
        assertFalse(SyncMerger.isSemanticallyEqual(merged, remoteV5))
    }

    @Test
    fun rewards_dynamicRulesLinkedAwardsPhoneTiersRedemptionAndSyncMerge() {
        val tempDir = Files.createTempDirectory("phonetodo_rewards").toFile()
        try {
            val repo = LegacyRewardReplay(tempDir)
            repo.setAutoPointsEnabled(true, 1L)
            val today = "2026-12-01"
            val yesterday = "2026-11-30"

            // 1. Default rules & rewards are seeded automatically
            assertTrue(repo.data.value.activeRules().isNotEmpty())
            assertTrue(repo.data.value.activeRewards().isNotEmpty())
            assertEquals(0, repo.data.value.availableBalance())

            // 2. A pinned study task only earns its explicitly configured points.
            val studyTodo = Todo(id = "t_study", text = "复习英语背单词", pinned = true, rewardPoints = 25)
            val todoAward = repo.awardForTodoCompleted(studyTodo, today)
            assertEquals(25, todoAward.totalPoints)
            assertEquals(25, repo.data.value.availableBalance())

            // Dedup: calling again on the same todo + day awards 0
            assertEquals(0, repo.awardForTodoCompleted(studyTodo, today).totalPoints)

            // Unchecking revokes all 25 points cleanly
            assertEquals(25, repo.revokeForTodoUncompleted(studyTodo.id, today))
            assertEquals(0, repo.data.value.availableBalance())

            // 3. Habit check-in (+10) & Plan completion (+80) + revoke
            val habit = Habit(id = "hb_read", name = "每天阅读", rewardPoints = 10)
            assertEquals(10, repo.awardForHabitChecked(habit, today).totalPoints)
            assertEquals(10, repo.revokeForHabitUnchecked(habit.id, today))

            val plan = Plan(id = "pl_1", title = "阶段目标", parentId = null, rewardPoints = 80)
            assertEquals(80, repo.awardForPlanCompleted(plan, today).totalPoints)
            assertEquals(80, repo.data.value.availableBalance())
            assertEquals(80, repo.revokeForPlanUncompleted(plan.id))
            assertEquals(0, repo.data.value.availableBalance())

            // 4. Phone discipline tiered evaluation:
            // unlocks=20 (<=25 -> +30, does NOT also add <=40 +15) + screen=150m (<=210 -> +15) = +45
            val settle1 = repo.settlePhoneUsageForDay(
                targetDayKey = yesterday,
                unlocks = 20,
                screenMillis = 150L * 60_000L,
            )
            assertFalse(settle1.alreadySettled)
            assertEquals(45, settle1.totalPoints)
            assertEquals(45, repo.data.value.availableBalance())

            // Calling again without force is a no-op
            val settleDup = repo.settlePhoneUsageForDay(yesterday, unlocks = 10, screenMillis = 60L * 60_000L)
            assertTrue(settleDup.alreadySettled)
            assertEquals(45, repo.data.value.availableBalance())

            // Force recalculating with stricter performance (15 unlocks & 90m -> +30 + +30 = +60) replaces old entries
            val settleForce = repo.settlePhoneUsageForDay(
                targetDayKey = yesterday,
                unlocks = 15,
                screenMillis = 90L * 60_000L,
                force = true,
            )
            assertEquals(60, settleForce.totalPoints)
            assertEquals(60, repo.data.value.availableBalance())

            // 5. Dynamic user-created manual rule with dailyLimit = 1
            val customRule = repo.saveRule(
                RewardRule(
                    id = "",
                    name = "早起不摸手机",
                    points = 25,
                    triggerKind = RewardTriggerKind.MANUAL_ACTION,
                    dailyLimit = 1,
                ),
            )
            assertTrue(repo.triggerManualRule(customRule.id, today).isSuccess)
            assertTrue(repo.triggerManualRule(customRule.id, today).isSuccess) // manual rules have no daily limit
            assertEquals(110, repo.data.value.availableBalance())

            // 6. Redemption & refund
            val coffee = repo.data.value.activeRewards().first { it.id == "reward_coffee" } // cost 80
            val redeemed = repo.redeemReward(coffee.id, today).getOrThrow()
            assertEquals(30, repo.data.value.availableBalance())
            assertTrue(repo.redeemReward(coffee.id, today).isFailure) // insufficient balance
            assertTrue(repo.revokeEntry(redeemed.id))
            assertEquals(110, repo.data.value.availableBalance())

            // 7. Dynamic custom TODO rule matching specific planId + RewardEngine.merge preserves both sides
            val planRule = repo.saveRule(
                RewardRule(
                    id = "rule_custom_plan",
                    name = "雅思专属加成",
                    points = 18,
                    triggerKind = RewardTriggerKind.TODO_COMPLETE,
                    todoScope = TodoMatchScope.ANY,
                    planId = "pl_ielts",
                    usageMetric = PhoneUsageMetric.UNLOCKS_UNDER,
                ),
            )
            val ieltsTodo = Todo(id = "t_ielts", text = "刷一套真题", planId = "pl_ielts")
            val matched = RewardEngine.matchTodoRules(ieltsTodo, repo.data.value, today)
            assertTrue(matched.any { it.id == planRule.id })

            val remoteCopy = repo.data.value.copy(
                rules = repo.data.value.rules.map {
                    if (it.id == planRule.id) it.copy(points = 22, updatedAt = it.updatedAt + 1_000L) else it
                },
            )
            val merged = RewardEngine.merge(repo.data.value, remoteCopy)
            assertEquals(22, merged.rules.first { it.id == planRule.id }.points)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun editorDraftFlushRegistry_flushesActiveEditorsHonorsExcludeAndReentrancy() {
        val registry = EditorDraftFlushRegistry()
        val flushed = mutableListOf<String>()

        registry.register("reward_rule") {
            flushed += "reward_rule"
            registry.unregister("reward_rule")
        }
        registry.register("reward_item") {
            flushed += "reward_item"
        }
        registry.register("todo_42") {
            flushed += "todo_42"
        }

        // Excluding the already-open target todo flushes other editors without disturbing it
        registry.flushAll(excludeKey = "todo_42")
        assertEquals(listOf("reward_rule", "reward_item"), flushed)

        // Already-flushed entries are consumed once; excluded mounted editor remains registered
        flushed.clear()
        registry.flushAll()
        assertEquals(listOf("todo_42"), flushed)

        // Subsequent flushAll is a no-op once every registered editor has been flushed
        flushed.clear()
        registry.flushAll()
        assertTrue(flushed.isEmpty())
    }

    @Test
    fun editorDraftFlushRegistry_flushMatchingPreservesUnmatchedMountedEditors() {
        val registry = EditorDraftFlushRegistry()
        val flushed = mutableListOf<String>()

        registry.register("overlay_rule") { flushed += "overlay_rule" }
        registry.register("root_todo") { flushed += "root_todo" }

        registry.flushMatching { it == "overlay_rule" }
        assertEquals(listOf("overlay_rule"), flushed)

        // Mounted root_todo was NOT flushed and still flushes cleanly later
        flushed.clear()
        registry.flushAll()
        assertEquals(listOf("root_todo"), flushed)
    }

    @Test
    fun todoEditor_exemptInputHitTestRespectsActiveMainAndSubtaskBounds() {
        val mainRect = Rect(left = 20f, top = 40f, right = 300f, bottom = 140f)
        val subtaskRect = Rect(left = 20f, top = 260f, right = 300f, bottom = 320f)

        assertTrue(isPointInsideAnyRect(Offset(100f, 80f), mainRect, subtaskRect))
        assertTrue(isPointInsideAnyRect(Offset(120f, 290f), mainRect, subtaskRect))
        // When subtask field is inactive (null), touches in its former area are NOT exempt
        assertFalse(isPointInsideAnyRect(Offset(120f, 290f), mainRect, null))
        assertFalse(isPointInsideAnyRect(Offset(120f, 200f), mainRect, subtaskRect))
        assertFalse(isPointInsideAnyRect(Offset(10f, 10f), null, Rect.Zero))
    }

    @Test
    fun plans_supportArbitraryNestedSubThemesAndRejectCycles() {
        val tempDir = Files.createTempDirectory("phonetodo_nested_subthemes").toFile()
        try {
            val repo = TodoRepository(tempDir)
            val theme = repo.addPlan(title = "产品进化", parentId = null, stage = null, weight = null)!!
            val sub1 = repo.addPlan(title = "规划模块", parentId = theme.id, pinned = true, stage = null, weight = null)!!
            val sub2 = repo.addPlan(title = "圆角折线树", parentId = sub1.id, pinned = true, stage = null, weight = null)!!
            val sub3 = repo.addPlan(title = "移动端适配", parentId = sub2.id, pinned = true, stage = null, weight = null)!!
            val leaf = repo.addPlan(title = "递归渲染子主题", parentId = sub3.id, stage = "now", weight = "secondary")!!

            assertEquals(theme.id, sub1.parentId)
            assertEquals(sub1.id, sub2.parentId)
            assertEquals(sub2.id, sub3.parentId)
            assertEquals(sub3.id, leaf.parentId)

            // Attempting to reparent an ancestor under its own descendant is ignored safely
            repo.updatePlan(sub1.id) { it.copy(parentId = sub3.id) }
            val reloadedSub1 = repo.data.value.activePlans().first { it.id == sub1.id }
            assertEquals(theme.id, reloadedSub1.parentId)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
