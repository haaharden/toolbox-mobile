package com.self.phonetodo

import com.self.phonetodo.data.*
import com.self.phonetodo.domain.*
import com.self.phonetodo.model.*
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ParityAndDurabilityTests {
    @get:Rule val temp = TemporaryFolder()

    private fun <R> recovery(
        name: String,
        open: (File) -> R,
        set: (R, String) -> Unit,
        get: (R) -> String,
    ) {
        val dir = temp.newFolder()
        val first = open(dir)
        set(first, "first")
        set(first, "second")
        val primary = File(dir, name)
        val backup = File(dir, "$name.bak")
        val good = backup.readBytes()
        primary.writeText("{truncated")
        val recovered = open(dir)
        assertEquals("first", get(recovered))
        assertTrue(
            dir.listFiles()!!.any {
                it.name.startsWith("$name.corrupt_") && it.readText() == "{truncated"
            }
        )
        set(recovered, "third")
        assertArrayEquals(good, backup.readBytes())
        assertEquals("third", get(open(dir)))
    }

    @Test
    fun allJsonStoresRecoverWithoutRotatingCorruption() {
        recovery(
            "thoughts.json",
            ::ThoughtRepository,
            { r, title -> r.addThought(title) },
            { it.data.value.thoughts.first().title },
        )
        recovery(
            "journals.json",
            ::JournalRepository,
            { r, title -> r.addEntry("2026-12-05", title) },
            { it.data.value.entries.first().title },
        )
        recovery(
            "rewards.json",
            ::LegacyRewardReplay,
            { r, title ->
                r.saveRule(RewardRule("test", title, 1, RewardTriggerKind.MANUAL_ACTION))
            },
            { r -> r.data.value.rules.first { it.id == "test" }.name },
        )
        recovery(
            "data.json",
            { TodoRepository(it) },
            { r, text -> r.addTodo(text) },
            { it.data.value.todos.first().text },
        )
        recovery(
            "settings.json",
            ::SettingsRepository,
            { r, text -> r.update { it.copy(memoLastRemindedDay = text) } },
            { it.settings.value.memoLastRemindedDay },
        )
    }

    @Test
    fun failedBackupBeforePairedCommitLeavesBothRepositoriesUntouched() {
        val dir = temp.newFolder()
        val rewards = LegacyRewardReplay(dir)
        rewards.setAutoPointsEnabled(true, 1L)
        val tasks = TodoRepository(dir)
        val task = tasks.addTodo("Task", rewardPoints = 5)!!
        val blocked =
            File(dir, "rewards.json.bak").apply {
                delete()
                mkdir()
                resolve("keep").writeText("occupied")
            }
        val todoFile = DurableJsonFile(File(dir, "data.json"), tasks.json, TodoData.serializer())
        val rewardFile = DurableJsonFile(File(dir, "rewards.json"), tasks.json, RewardData.serializer())
        val finished = tasks.data.value.copy(todos = listOf(task.copy(done = true)))
        val earned = rewards.data.value.copy(ledger = listOf(
            RewardLedgerEntry("old", RewardLedgerKind.EARN, 5, "Task", dayKey = "2026-12-05", createdAt = 5),
        ))
        assertTrue(runCatching { todoFile.writePair(finished, rewardFile, earned) }.isFailure)
        assertFalse(tasks.data.value.todos.single().done)
        assertFalse(TodoRepository(dir).data.value.todos.single().done)
        assertTrue(RewardRepository(dir).data.value.ledger.isEmpty())
        // The current version can finish work even if the retired ledger backup is unavailable.
        tasks.toggleTodoDone(task.id)
        assertTrue(TodoRepository(dir).data.value.todos.single().done)
        assertEquals(0, RewardRepository(dir).data.value.availableBalance())
        blocked.deleteRecursively()
        todoFile.writePair(finished, rewardFile, earned)
        assertTrue(TodoRepository(dir).data.value.todos.single().done)
        assertEquals(5, RewardRepository(dir).data.value.availableBalance())
    }

    @Test
    fun restartReplaysPairedCommitAfterOnlyOnePrimaryWasReplaced() {
        val dir = temp.newFolder()
        val doc = TodoData(todos = listOf(Todo("a", "Finished", done = true, createdAt = 1)))
        val points =
            RewardData(
                ledger =
                    listOf(
                        RewardLedgerEntry(
                            "b",
                            RewardLedgerKind.EARN,
                            3,
                            "Finished",
                            dayKey = "2026-12-05",
                            createdAt = 1,
                        )
                    )
            )
        val documents =
            mapOf(
                "data.json" to Json.encodeToString(doc),
                "rewards.json" to Json.encodeToString(points),
            )
        File(dir, "pending-commit.json").writeText(Json.encodeToString(documents))
        File(dir, "data.json").writeText(documents.getValue("data.json"))
        assertEquals(points, RewardRepository(dir).data.value)
        assertEquals(doc, TodoRepository(dir).data.value)
        assertFalse(File(dir, "pending-commit.json").exists())
    }

    @Test
    fun importedRewardsDoNotReseedRemovedOrDisabledRules() {
        val dir = temp.newFolder()
        val existing = RewardEngine.defaultRewardData().let { data ->
            data.copy(rules = data.rules.filterNot { it.id == "rule_penalty_fingers" }
                .map { if (it.id == "rule_penalty_posture") it.copy(enabled = false) else it })
        }
        File(dir, "rewards.json").writeText(Json.encodeToString(existing))
        assertEquals(existing, RewardRepository(dir).data.value)
    }

    @Test
    fun defaultsAndSignedPointsAcrossParentsChildrenAndHabits() {
        val dir = temp.newFolder()
        val rewards = LegacyRewardReplay(dir)
        val expected = rewards.data.value
        assertEquals(expected, RewardRepository(dir).data.value)
        assertTrue(
            expected.enabledRules().all {
                it.triggerKind in
                    setOf(RewardTriggerKind.MANUAL_ACTION, RewardTriggerKind.PHONE_USAGE)
            }
        )
        for (id in listOf("rule_penalty_fingers", "rule_penalty_posture")) {
            assertFalse(expected.rules.first { it.id == id }.enabled)
            rewards.toggleRuleEnabled(id, true)
            val entry = rewards.triggerManualRule(id, "2026-12-05").getOrThrow()
            assertEquals(-5, entry.pointsDelta)
            assertEquals(RewardLedgerKind.ADJUST, entry.kind)
        }
        val tasks = TodoRepository(dir)
        rewards.setAutoPointsEnabled(true, 1L)
        val zero = tasks.addTodo("Zero")!!
        tasks.toggleTodoDone(zero.id)
        assertTrue(rewards.data.value.ledger.none { it.sourceKey?.contains(zero.id) == true })
        val plan = tasks.addPlan("Parent", rewardPoints = 4)!!
        val sub = tasks.addPlan("Sub", parentId = plan.id, rewardPoints = -2)!!
        val habit = tasks.addHabit("Read", rewardPoints = 3)!!
        tasks.togglePlanDone(sub.id)
        tasks.toggleHabitCheck(habit.id, "2026-12-05")
        assertTrue(RewardRepository(dir).data.value.activeLedger().none { it.sourceKey != null })
        // Replay the equivalent old client events explicitly to verify historical keys.
        rewards.awardForPlanCompleted(plan, "2026-12-05")
        rewards.awardForPlanCompleted(sub, "2026-12-05")
        rewards.awardForHabitChecked(habit, "2026-12-05")
        val keys = rewards.data.value.activeLedger().mapNotNull { it.sourceKey }.toSet()
        assertEquals(
            setOf(
                "plan:${plan.id}:custom",
                "plan:${sub.id}:custom",
                "habit:${habit.id}:2026-12-05:custom",
            ),
            keys,
        )
        assertTrue(
            rewards.data.value
                .activeLedger()
                .filter { it.sourceKey in keys }
                .all { it.ruleId == null }
        )
        tasks.togglePlanDone(sub.id)
        tasks.toggleHabitCheck(habit.id, "2026-12-05")
        assertEquals(keys, RewardRepository(dir).data.value.activeLedger().mapNotNull { it.sourceKey }.toSet())
        rewards.revokeForPlanUncompleted(plan.id)
        rewards.revokeForPlanUncompleted(sub.id)
        rewards.revokeForHabitUnchecked(habit.id, "2026-12-05")
        assertTrue(rewards.data.value.activeLedger().none { it.sourceKey in keys })
        assertEquals(
            3,
            rewards.data.value.ledger.count { it.sourceKey in keys && it.revokedAt != null },
        )
    }

    @Test
    fun sendingPlanReusesUnlinkedOverdueTasksAndRetainsPriorOwnership() {
        val dir = temp.newFolder()
        val tasks = TodoRepository(dir)
        val plan = tasks.addPlan(" Study ")!!
        val second = tasks.addPlan("study")!!
        val unlinked =
            Todo(
                "a",
                "STUDY",
                planScope = PlanScope.DAY,
                planTarget = "2026-12-04",
                bucket = "radar",
                createdAt = 10,
                sortOrder = 7,
            )
        tasks.updateData { it.copy(todos = listOf(unlinked)) }
        val first = tasks.sendPlanToTodayTodo(plan.id, "2026-12-05", "UTC", 100)
        assertTrue(first.alreadyExists)
        assertEquals(plan.id, first.todo!!.planId)
        assertEquals(7, first.todo.sortOrder)
        assertEquals(
            first.todo,
            tasks.sendPlanToTodayTodo(second.id, "2026-12-05", "UTC", 101).todo,
        )
    }

    @Test
    fun undoCoupledCompletionNeverRevokesHistoricalEntries() {
        val dir = temp.newFolder()
        val rewards = LegacyRewardReplay(dir)
        rewards.setAutoPointsEnabled(true, 1L)
        val tasks = TodoRepository(dir)
        val parent = tasks.addTodo("parent", rewardPoints = 4)!!
        val child = tasks.addTodo("child", parentId = parent.id, rewardPoints = -2)!!
        val earlier = rewards.awardForTodoCompleted(parent, "2026-12-01", 1)
        val now = Instant.parse("2026-12-05T12:00:00Z").toEpochMilli()
        val result = tasks.toggleTodoDone(child.id, now)!!
        assertEquals(earlier.entries, RewardRepository(dir).data.value.activeLedger())
        assertEquals(2, result.changes.size)
        assertTrue(tasks.undoTodoToggle(result, now + 1))
        assertEquals(earlier.entries, RewardRepository(dir).data.value.activeLedger())
        assertTrue(TodoRepository(dir).data.value.activeTodos().none { it.done })
    }

    @Test
    fun reflectionsKeepStableIdsAndRespectManualRevoke() {
        val dir = temp.newFolder()
        val journals = JournalRepository(dir)
        val rewards = LegacyRewardReplay(dir)
        rewards.setAutoPointsEnabled(true, 1L)
        val day = "2026-12-05"
        val topic = ReflectionTopic("topic", "Review", points = -3)
        journals.saveTopic(topic, 1)
        rewards.awardReflection(day, 1)
        journals.saveReflection(topic.id, day, "First", 2)
        journals.saveReflection(topic.id, day, "Second", 3)
        val entry = rewards.data.value.activeLedger().single()
        assertEquals("reflection:$day", entry.sourceKey)
        assertEquals(15, entry.pointsDelta)
        rewards.revokeEntry(entry.id, 4)
        journals.saveReflection(topic.id, day, "Third", 5)
        assertTrue(RewardRepository(dir).data.value.activeLedger().isEmpty())
        journals.saveReflection(topic.id, day, " ", 6)
        journals.saveReflection(topic.id, day, "Again", 7)
        assertEquals(rewards.data.value, RewardRepository(dir).data.value)
        journals.saveReflection(topic.id, day, "", 8)
        assertTrue(RewardRepository(dir).data.value.activeLedger().isEmpty())
        assertEquals("reflection:topic:$day", JournalRepository(dir).data.value.entries.single().id)
    }

    @Test
    fun focusCrossesLocalMidnightSettlesOnceAndResetsMonth() {
        val zone = ZoneId.of("Asia/Shanghai")
        val start = Instant.parse("2026-12-31T15:58:30Z").toEpochMilli()
        val end = start + 150_000
        val initial = FocusTracker("2026-12-31", 40, "2026-12", 500, start, 3)
        val awards = mutableListOf<Pair<String, Int>>()
        val next =
            FocusClock.rollover(initial, end, zone) { day, points -> awards += day to points }
        assertEquals(listOf("2026-12-31" to 6), awards)
        val stopped = FocusClock.stop(next, end)
        assertEquals(60L, stopped.todaySeconds)
        assertEquals(60L, stopped.monthSeconds)
        assertEquals("2027-01", stopped.monthKey)
        assertNull(stopped.runningStartedAt)
        assertEquals(
            stopped,
            FocusClock.rollover(stopped, end, zone) { _, _ -> fail("duplicate settlement") },
        )
    }

    @Test
    fun reminderReschedulingHonorsCheckinsWeekQuotaAndTopicCompletion() {
        val day = LocalDate.parse("2026-12-05")
        val zone = ZoneId.of("UTC")
        val habit = Habit("h", "Read", reminderTime = "12:00")
        val journal = JournalData(reflectionTopics = listOf(ReflectionTopic("t", "Topic")))
        val settings =
            AppSettings(
                reflectionReminderTime = "20:00",
                habitRemindedOn = mapOf("h" to "2026-12-05@12:00"),
            )
        fun reminders(h: Habit, j: JournalData = journal): List<DailyReminder> {
            val data = TodoData(habits = listOf(h))
            return dailyReminders(
                data,
                j,
                rearmHabits(data, settings, day.atTime(13, 0).atZone(zone)),
                day,
                zone,
            )
        }
        assertEquals(1, reminders(habit).size)
        assertEquals(2, reminders(habit.copy(reminderTime = "14:00")).size)
        assertEquals(
            1,
            reminders(habit.copy(reminderTime = "14:00", completedDates = listOf(day.toString())))
                .size,
        )
        assertEquals(
            1,
            reminders(
                    habit.copy(
                        reminderTime = "14:00",
                        frequencyKind = HabitFrequencyKind.WEEKLY_COUNT,
                        weeklyTarget = 1,
                        completedDates = listOf("2026-12-01"),
                    )
                )
                .size,
        )
        assertTrue(
            reminders(
                    habit,
                    journal.copy(
                        entries =
                            listOf(
                                JournalEntry("j", day.toString(), content = "done", topicId = "t")
                            )
                    ),
                )
                .isEmpty()
        )
        val prefs = SettingsRepository(temp.newFolder())
        prefs.update { it.copy(reflectionReminderTime = "18:00") }
        prefs.update { it.copy(reflectionRemindedOn = day.toString()) }
        prefs.setReflectionReminder("20:00", day.atTime(19, 0).atZone(zone))
        assertNull(prefs.settings.value.reflectionRemindedOn)
    }

    @Test
    fun disableCancelsActiveSyncAndRemindersAndBlocksFutureTriggersUntilEnabled() = runBlocking {
        val gate = TodoRuntimeGate()
        val alarms =
            mutableSetOf(
                "old",
                "current",
                com.self.phonetodo.reminder.ReminderIntentConstants.ACTION_DAILY,
                com.self.phonetodo.reminder.ReminderIntentConstants.ACTION_TEST_STRONG_ALERT,
            )
        var syncs = 0
        gate.activate()
        val entered = CompletableDeferred<Unit>()
        val active = launch {
            gate.runSync {
                syncs++
                entered.complete(Unit)
                awaitCancellation()
            }
        }
        entered.await()
        gate.disable(
            cancelNetwork = {},
            cancelReminders = {
                com.self.phonetodo.reminder.ReminderScheduler.cancelOwnedAlarms(
                    setOf("old"),
                    TodoData(todos = listOf(Todo("current", "Task"))),
                    { alarms.remove(it) },
                    { _, action -> alarms.remove(action) },
                )
            },
        )
        active.join()
        assertTrue(active.isCancelled)
        assertTrue(alarms.isEmpty())
        assertTrue(
            runCatching { gate.runSync { syncs++ } }.exceptionOrNull() is CancellationException
        )
        assertEquals(1, syncs)
        gate.enable()
        gate.runSync { syncs++ }
        assertEquals(2, syncs)
    }
}
