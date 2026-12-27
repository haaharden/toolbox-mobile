package com.self.phonetodo

import com.self.phonetodo.data.JournalRepository
import com.self.phonetodo.data.LegacyRewardReplay
import com.self.phonetodo.data.ThoughtRepository
import com.self.phonetodo.data.TodoRepository
import com.self.phonetodo.domain.JournalEngine
import com.self.phonetodo.domain.RewardEngine
import com.self.phonetodo.domain.SyncMerger
import com.self.phonetodo.domain.ThoughtEngine
import com.self.phonetodo.model.Category
import com.self.phonetodo.model.Habit
import com.self.phonetodo.model.JournalData
import com.self.phonetodo.model.JournalEntry
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.StageFocus
import com.self.phonetodo.model.PlanScope
import com.self.phonetodo.model.Reminder
import com.self.phonetodo.model.Repeat
import com.self.phonetodo.model.RepeatKind
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.RewardLedgerEntry
import com.self.phonetodo.model.RewardLedgerKind
import com.self.phonetodo.model.ThoughtData
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.sync.decodeRemote
import com.self.phonetodo.sync.preserveRemoteFields
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.TimeZone

class SyncContractGoldenTests {
    @Rule @JvmField val directory = TemporaryFolder()

    private val json = Json

    @Test fun lwwTieBreak() = checkTodoMerge("lww-tie-break")

    @Test fun reminderFireVsEdit() = checkTodoMerge("reminder-fire-vs-edit")

    @Test fun stableOrdering() = checkTodoMerge("stable-ordering")

    @Test fun habitCrdt() = checkTodoMerge("habit-crdt")

    @Test fun thoughtJournalMerge() {
        val fixture = fixture("thought-journal-merge")
        val now = fixture.timestamp("nowMs")
        val thoughts = fixture.document<JsonObject>("thoughts")
        checkMerge<ThoughtData>(thoughts, now, ThoughtEngine::merge)
        val journals = fixture.document<JsonObject>("journals")
        checkMerge<JournalData>(journals, now, JournalEngine::merge)
    }

    @Test fun ergonomicFieldsMerge() {
        val fixture = fixture("ergonomic-fields-merge")
        val now = fixture.timestamp("nowMs")
        checkCloudMerge(fixture.document("todos"), now, TodoData.serializer(), TodoData(), SyncMerger::merge)
        checkCloudMerge(fixture.document("journals"), now, JournalData.serializer(), JournalData(), JournalEngine::merge)
    }

    @Test fun customPointsAndReflectionsMerge() {
        val fixture = fixture("custom-points-reflections")
        val now = fixture.timestamp("nowMs")
        checkCloudMerge(fixture.document("todos"), now, TodoData.serializer(), TodoData(), SyncMerger::merge)
        checkCloudMerge(fixture.document("journals"), now, JournalData.serializer(), JournalData(), JournalEngine::merge)
        val reminderCases = fixture.getValue("reflectionReminderCases").jsonArray
        assertTrue("Expected reflectionReminderCases in golden fixture", reminderCases.isNotEmpty())
        for (caseEl in reminderCases) {
            val caseObj = caseEl.jsonObject
            checkCloudMerge(caseObj, now, JournalData.serializer(), JournalData(), JournalEngine::merge)
        }
    }

    @Test fun dailyReflectionCheckinsMerge() {
        val fixture = fixture("daily-reflection-checkins")
        val now = fixture.timestamp("nowMs")
        checkCloudMerge(fixture.document("journals"), now, JournalData.serializer(), JournalData(), JournalEngine::merge)
        val cases = fixture.getValue("cases").jsonArray
        assertTrue("Expected cases in daily-reflection-checkins golden fixture", cases.isNotEmpty())
        for (caseEl in cases) {
            checkCloudMerge(caseEl.jsonObject, now, JournalData.serializer(), JournalData(), JournalEngine::merge)
        }
    }

    @Test fun ergonomicFieldsParticipateInCanonicalTies() {
        val first = TodoData(
            todos = listOf(Todo("t", "Todo", createdAt = 1, priority = "p0")),
            plans = listOf(Plan("p", "Plan", createdAt = 1, stage = "later")),
            stageFocus = StageFocus("Focus", 1, listOf("A", "Z")),
        )
        val second = first.copy(
            todos = first.todos.map { it.copy(priority = "p3") },
            plans = first.plans.map { it.copy(stage = "now") },
            stageFocus = first.stageFocus.copy(guardrails = listOf("Z", "A")),
        )
        checkMerge(first, second, second, 1, SyncMerger::merge)

        val low = JournalEntry("j", "2026-12-05", createdAt = 1, energyLevel = -1)
        val high = low.copy(energyLevel = 8)
        checkMerge(
            JournalData(entries = listOf(low)), JournalData(entries = listOf(high)),
            JournalData(entries = listOf(high.copy(energyLevel = 5))), 1, JournalEngine::merge,
        )
    }

    @Test fun rewardLedgerCap() {
        val fixture = fixture("reward-ledger-cap")
        val series = fixture.document<JsonObject>("ledgerSeries")
        val prefix = series.getValue("idPrefix").jsonPrimitive.content
        val digits = series.getValue("idDigits").jsonPrimitive.int
        val entry = series.document<JsonObject>("entry")
        fun expand(side: String): RewardData {
            val input = fixture.document<RewardData>(side)
            val bounds = series.getValue(side).jsonArray.map { it.jsonPrimitive.int }
            val generated = (bounds[0]..bounds[1]).map { index ->
                val id = prefix + index.toString().padStart(digits, '0')
                json.decodeFromJsonElement(RewardLedgerEntry.serializer(), JsonObject(entry + ("id" to JsonPrimitive(id))))
            }
            return input.copy(ledger = input.ledger + generated)
        }
        val now = fixture.timestamp("nowMs")
        val expected = expand("expected")
        checkMerge(expand("left"), expand("right"), expected, now, RewardEngine::merge)
        assertEquals(600, expected.ledger.size)
        assertEquals(fixture.getValue("expectedBalance").jsonPrimitive.int, expected.availableBalance())
    }

    @Test fun laterRewardSurvivesWhetherItArrivesBeforeOrAfterUndo() {
        val fixture = fixture("reward-ledger-cap")
        val now = fixture.timestamp("nowMs")
        val delivery = fixture.document<JsonObject>("deliveryOrder")
        val earlier = delivery.document<RewardData>("earlier")
        val later = delivery.document<RewardData>("later")
        val undo = delivery.document<RewardData>("undo")
        val expected = delivery.document<RewardData>("expected")
        val beforeUndo = RewardEngine.merge(earlier, later, now)
        assertEquals(200L, beforeUndo.ledger.single { it.id == "b" }.revokedAt)
        val outcomes = listOf(
            RewardEngine.merge(beforeUndo, undo, now),
            RewardEngine.merge(undo, beforeUndo, now),
            RewardEngine.merge(RewardEngine.merge(earlier, undo, now), later, now),
            RewardEngine.merge(earlier, RewardEngine.merge(later, undo, now), now),
        )
        for (outcome in outcomes) {
            assertEquals(expected, outcome)
            assertEquals(delivery.getValue("expectedBalance").jsonPrimitive.int, outcome.availableBalance())
            assertEquals(outcome, RewardEngine.merge(outcome, outcome, now))
        }
    }

    @Test fun ledgerCapRecomputesDeduplicationWhenItDropsTheEarliestAward() {
        val fixture = fixture("reward-ledger-cap")
        val now = fixture.timestamp("nowMs")
        val delivery = fixture.document<JsonObject>("deliveryOrder")
        val earlier = delivery.document<RewardData>("earlier")
        val later = delivery.document<RewardData>("later")
        val entry = earlier.ledger.single()
        val filler = (1..599).map { entry.copy(id = "filler-$it", pointsDelta = 1, sourceKey = null, createdAt = 300) }
        val marked = RewardEngine.merge(earlier, later, now)
        val capped = RewardEngine.merge(marked, RewardData(ledger = filler), now)

        assertEquals(600, capped.ledger.size)
        assertEquals(later.ledger.single(), capped.ledger.last())
        assertEquals(capped, RewardEngine.merge(capped, capped, now))
    }

    @Test fun legacyRevocationBeforeCreationStaysRevokedWithoutPropagating() {
        val legacy = RewardLedgerEntry(
            id = "legacy", kind = RewardLedgerKind.EARN, pointsDelta = 5, title = "Check",
            dayKey = "2026-12-05", sourceKey = "source", createdAt = 1000, revokedAt = 900,
        )
        val earlier = legacy.copy(id = "earlier", createdAt = 800, revokedAt = null)
        val merged = RewardEngine.normalizeLedger(listOf(legacy.copy(revokedAt = null), legacy, earlier))

        assertEquals(listOf(legacy, earlier), merged)
        assertEquals(listOf(earlier), RewardData(ledger = merged).activeLedger())
    }

    @Test fun undoingDeduplicatedLocalAwardRevokesTheActiveRemoteAward() {
        for (batch in listOf(false, true)) {
            val rewards = LegacyRewardReplay(directory.newFolder())
            rewards.setAutoPointsEnabled(true, 1L)
            val todo = Todo("todo", "Task", rewardPoints = 5)
            val at = 1000L
            val local = rewards.awardForTodoCompleted(todo, "2026-12-05", at).entries.single()
            val earlier = local.copy(id = "remote-award", createdAt = at - 100)
            val merged = rewards.mergeFromSync(RewardData(ledger = listOf(earlier)), at)
            assertEquals(at, merged.ledger.single { it.id == local.id }.revokedAt)
            assertEquals(listOf(earlier), merged.activeLedger())
            assertEquals(5, merged.availableBalance())

            if (batch) assertEquals(1, rewards.revokeEntries(listOf(local.id), at + 1))
            else assertTrue(rewards.revokeEntry(local.id, at + 1))

            val undone = rewards.data.value
            assertEquals(listOf(at + 1, at + 1), undone.ledger.map { it.revokedAt })
            assertEquals(0, undone.availableBalance())
            assertEquals(undone, RewardEngine.merge(RewardData(ledger = listOf(earlier)), undone, at + 2))
        }
    }

    @Test fun sameMillisecondRewardUndoPropagatesAndAllowsReaward() {
        val rewards = LegacyRewardReplay(directory.newFolder())
        rewards.setAutoPointsEnabled(true, 1L)
        val todo = Todo("todo", "Task", rewardPoints = 5)
        val day = "2026-12-05"
        val at = 1000L
        val awarded = rewards.awardForTodoCompleted(todo, day, at).entries.single()
        assertTrue(rewards.revokeEntry(awarded.id, at))
        val mirrored = awarded.copy(id = "remote-copy")
        val replacement = rewards.awardForTodoCompleted(todo, day, at).entries.single()
        val merged = rewards.mergeFromSync(RewardData(ledger = listOf(mirrored)), at)

        assertEquals(at + 1, merged.ledger.single { it.id == mirrored.id }.revokedAt)
        assertEquals(listOf(replacement), merged.activeLedger())
    }

    @Test fun repeatingParentSubtasks() {
        val fixture = fixture("repeating-parent-subtasks")
        val now = fixture.timestamp("nowMs")
        val initial = fixture.document<TodoData>("initial")
        val expected = fixture.document<TodoData>("expected")
        withTimeZone(fixture.getValue("localTimeZone").jsonPrimitive.content) {
            for (entry in listOf("manualToggleId", "lastChildToggleId")) {
                val todoRepo = TodoRepository(directory.newFolder())
                todoRepo.updateData { initial }
                val result = todoRepo.toggleTodoDone(fixture.getValue(entry).jsonPrimitive.content, now)!!
                assertEquals(entry, fixture.timestamp("expectedNextAt"), result.advancedNextAt)
                assertEquals(entry, "parent", result.advancedTodo?.id)
                assertEquals(entry, expected, todoRepo.data.value.copy(completions = emptyList()))
                assertTrue(todoRepo.data.value.completions.any { it.todoId == "parent" && it.revokedAt == null })
                assertTrue(todoRepo.undoTodoToggle(result, now + 1))
                val restored = todoRepo.data.value.todos.zip(initial.todos).map { (actual, prior) ->
                    actual.copy(updatedAt = prior.updatedAt)
                }
                assertEquals(initial.todos, restored)
            }
        }
    }

    @Test fun completingLastChildCreditsBothTasksAndUndoRevokesBothAwards() = withTimeZone("UTC") {
        val day = "2026-12-05"
        val now = Instant.parse("2026-12-05T09:00:00Z").toEpochMilli()
        val daily = Reminder(day, "10:00", "UTC", Repeat(RepeatKind.DAILY), nextAt = now + 3_600_000L)
        for (reminder in listOf(null, daily)) {
            val local = directory.newFolder()
            val todoRepo = TodoRepository(local)
            val rewards = LegacyRewardReplay(local)
            rewards.setAutoPointsEnabled(true, 1L)
            val parent = Todo("parent", "Routine", createdAt = 10, reminder = reminder, rewardPoints = 5)
            val child = Todo("child", "Step", createdAt = 20, parentId = parent.id, rewardPoints = 2)
            todoRepo.updateData { it.copy(todos = listOf(parent, child)) }

            val result = todoRepo.toggleTodoDone(child.id, now)!!
            val award = rewards.applyTodoToggle(result, day, now)
            assertEquals(parent, result.completedParent)
            assertEquals(reminder == null, result.advancedNextAt == null)
            assertEquals(7, award.totalPoints)
            assertEquals(mapOf("todo:parent:$day:custom" to 5, "todo:child:$day:custom" to 2),
                award.entries.associate { it.sourceKey to it.pointsDelta })
            assertEquals(7, rewards.data.value.availableBalance())

            assertTrue(todoRepo.undoTodoToggle(result, now + 1))
            assertEquals(2, rewards.revokeEntries(award.entries.map { it.id }, now + 1))
            assertEquals(0, rewards.data.value.availableBalance())
            assertEquals(listOf(parent.id, child.id), todoRepo.data.value.activeTodos().filter { !it.done }.map { it.id })
        }
    }

    @Test fun undoFinishAndParentDeletePreserveIndependentlyDeletedChild() {
        val todoRepo = TodoRepository(directory.newFolder())
        val parent = Todo("parent", "Routine", createdAt = 10,
            reminder = Reminder("2026-12-05", "09:00", "UTC", Repeat(RepeatKind.DAILY)))
        val live = Todo("live", "Live child", createdAt = 12, parentId = parent.id)
        val deleted = Todo("deleted", "Deleted child", createdAt = 13, parentId = parent.id, updatedAt = 20, deletedAt = 20)
        todoRepo.updateData { it.copy(todos = listOf(parent, live, deleted)) }

        val finish = todoRepo.finishTodoPermanently(parent.id, now = 30)!!
        assertTrue(todoRepo.undoTodoChange(finish, now = 31))
        assertEquals(listOf(parent.copy(updatedAt = 31), live.copy(updatedAt = 31), deleted), todoRepo.data.value.todos)

        val deletion = todoRepo.deleteTodo(parent.id, now = 40)!!
        assertTrue(todoRepo.data.value.activeTodos().isEmpty())
        assertTrue(todoRepo.undoTodoChange(deletion, now = 41))
        assertEquals(listOf(parent.copy(updatedAt = 41), live.copy(updatedAt = 41), deleted), todoRepo.data.value.todos)
    }

    @Test fun staleEditorCannotRestoreRemoteTombstone() {
        val local = directory.newFolder()
        val todoRepo = TodoRepository(local)
        val todo = Todo("todo", "Original", createdAt = 10)
        val deleted = todo.copy(deletedAt = 20, updatedAt = 20)
        todoRepo.updateData { it.copy(todos = listOf(todo)) }
        todoRepo.mergeFromSync(TodoData(todos = listOf(deleted)), nowMs = 30)
        var callbacks = 0
        todoRepo.onDataMutated = { _, _ -> callbacks++ }

        assertFalse(todoRepo.updateTodo(todo.copy(text = "Stale edit")))
        assertEquals(listOf(deleted), todoRepo.data.value.todos)
        assertEquals(listOf(deleted), TodoRepository(local).data.value.todos)
        assertEquals(0, callbacks)
    }

    @Test fun categoryCollapseRefreshesLocalUiWithoutChangingSyncVersion() {
        val local = directory.newFolder()
        val todoRepo = TodoRepository(local)
        val category = Category("cat", "Original", updatedAt = 0)
        todoRepo.updateData { it.copy(categories = listOf(category)) }
        val syncFlags = mutableListOf<Boolean>()
        todoRepo.onDataMutated = { _, triggerSync -> syncFlags.add(triggerSync) }
        todoRepo.toggleCategoryCollapsed(category.id)
        todoRepo.toggleCategoryCollapsed(null)

        assertEquals(category.copy(collapsed = true), todoRepo.data.value.categories.single())
        assertEquals(listOf(false, false), syncFlags)
        assertEquals(category.copy(collapsed = true), TodoRepository(local).data.value.categories.single())
        val remoteRename = category.copy(name = "Remote rename", updatedAt = 21)
        todoRepo.mergeFromSync(TodoData(categories = listOf(remoteRename)), nowMs = 30)
        assertEquals(remoteRename.copy(collapsed = true), todoRepo.data.value.categories.single())
        assertTrue(todoRepo.data.value.inboxCollapsed)
    }

    @Test fun onlyTodoDocumentCollapseFieldsUseRemoteValuesOnUpload() {
        val merged = json.parseToJsonElement("""{
            "inboxCollapsed":true,
            "categories":[{"id":"c","collapsed":true},{"id":"new","collapsed":true}],
            "todos":[{"id":"t","reminder":{"collapsed":true,"inboxCollapsed":true}}],
            "habits":[{"id":"h","checkUpdatedAt":{"2026-12-05":20}}]
        }""")
        val remote = json.parseToJsonElement("""{
            "inboxCollapsed":false,
            "categories":[{"id":"c","collapsed":true,"desktop":1}],
            "todos":[{"id":"t","reminder":{"collapsed":false,"inboxCollapsed":false,"desktop":2}}],
            "habits":[{"id":"h","checkUpdatedAt":{"2026-12-04":10}}]
        }""")
        val expected = json.parseToJsonElement("""{
            "inboxCollapsed":false,
            "categories":[{"id":"c","collapsed":true,"desktop":1},{"id":"new","collapsed":false}],
            "todos":[{"id":"t","reminder":{"collapsed":true,"inboxCollapsed":true,"desktop":2}}],
            "habits":[{"id":"h","checkUpdatedAt":{"2026-12-05":20}}]
        }""")
        assertEquals(expected, preserveRemoteFields(merged, remote))
    }

    @Test fun movingToTodayClearsOverdueOneTimeReminderAndMovesFutureReminder() = withTimeZone("UTC") {
        val todoRepo = TodoRepository(directory.newFolder())
        val today = "2026-12-05"
        val now = Instant.parse("2026-12-05T10:00:00Z").toEpochMilli()
        val old = Todo("old", "Overdue", reminder = Reminder("2026-12-04", "10:00", "UTC", nextAt = now - 86_400_000L))
        val future = Todo("future", "Future", reminder = Reminder("2026-12-06", "12:00", "UTC", nextAt = now + 93_600_000L))
        todoRepo.updateData { it.copy(todos = listOf(old, future)) }

        todoRepo.setTodoPlan(old.id, PlanScope.DAY, today, now)
        todoRepo.setTodoPlan(future.id, PlanScope.DAY, today, now)
        assertNull(todoRepo.data.value.todos.first().reminder)
        assertEquals(Reminder(today, "12:00", "UTC", nextAt = now + 7_200_000L), todoRepo.data.value.todos.last().reminder)
    }

    @Test fun movingFiredRepeatingReminderToTodayClearsFiredState() = withTimeZone("UTC") {
        val today = "2026-12-05"
        val firedAt = Instant.parse("2026-12-05T09:00:00Z").toEpochMilli()
        val now = firedAt + 3_600_000L
        val reminder = Reminder(today, "09:00", "UTC", Repeat(RepeatKind.DAILY),
            nextAt = firedAt + 86_400_000L, lastFiredAt = firedAt)
        val todoRepo = TodoRepository(directory.newFolder())
        val todo = Todo("recurring", "Recurring", reminder = reminder)
        val upcoming = Todo("upcoming", "Upcoming", reminder = reminder.copy(nextAt = now + 3_600_000L, lastFiredAt = null))
        todoRepo.updateData { it.copy(todos = listOf(todo, upcoming)) }

        todoRepo.setTodoPlan(todo.id, PlanScope.DAY, today, now)
        todoRepo.setTodoPlan(upcoming.id, PlanScope.DAY, today, now)
        assertEquals(reminder.copy(nextAt = firedAt, lastFiredAt = null), todoRepo.data.value.todos.first().reminder)
        assertEquals(upcoming.reminder, todoRepo.data.value.todos.last().reminder)
    }

    @Test fun sendingPlanDeduplicatesWhenDefaultReminderCrossesMidnight() = withTimeZone("UTC") {
        val todoRepo = TodoRepository(directory.newFolder())
        val plan = Plan("plan", "Plan title")
        todoRepo.updateData { it.copy(plans = listOf(plan)) }
        val now = Instant.parse("2026-12-05T23:45:01Z").toEpochMilli()
        val created = todoRepo.sendPlanToTodayTodo(plan.id, "2026-12-05", "UTC", now).todo!!
        val second = todoRepo.sendPlanToTodayTodo(plan.id, "2026-12-05", "UTC", now)

        assertTrue(second.alreadyExists)
        assertEquals(created, second.todo)
        assertEquals(plan.id, created.planId)
        assertNull(created.parentId)
        assertEquals("2026-12-05", created.planTarget)
        assertEquals("00:16", created.reminder?.time)
        assertEquals(listOf(created), todoRepo.data.value.todos)
    }

    private fun checkTodoMerge(name: String) {
        val fixture = fixture(name)
        checkMerge<TodoData>(fixture, fixture.timestamp("nowMs"), SyncMerger::merge)
    }

    private fun <T> checkCloudMerge(
        input: JsonObject, now: Long, serializer: KSerializer<T>, empty: T, merge: (T, T, Long) -> T,
    ) {
        fun decode(side: String) = decodeRemote(input.getValue(side).jsonObject, serializer, empty)
        checkMerge(decode("left"), decode("right"), decode("expected"), now, merge)
    }

    private inline fun <reified T> checkMerge(input: JsonObject, now: Long, noinline merge: (T, T, Long) -> T) =
        checkMerge(input.document<T>("left"), input.document<T>("right"), input.document<T>("expected"), now, merge)

    private fun <T> checkMerge(left: T, right: T, expected: T, now: Long, merge: (T, T, Long) -> T) {
        assertEquals("left + right", expected, merge(left, right, now))
        assertEquals("right + left", expected, merge(right, left, now))
        assertEquals("canonical result + itself", expected, merge(expected, expected, now))
    }

    private fun fixture(name: String): JsonObject =
        json.parseToJsonElement(File("contract/golden/$name.json").readText()).jsonObject

    private fun JsonObject.timestamp(key: String): Long = getValue(key).jsonPrimitive.long

    private inline fun <reified T> JsonObject.document(key: String): T = json.decodeFromString(getValue(key).toString())

    private fun withTimeZone(id: String, test: () -> Unit) {
        val previous = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone(id))
            test()
        } finally {
            TimeZone.setDefault(previous)
        }
    }

}
