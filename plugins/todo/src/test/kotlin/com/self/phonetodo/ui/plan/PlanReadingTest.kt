package com.self.phonetodo.ui.plan

import com.self.phonetodo.data.TodoRepository
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.nextAction
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PlanMilestone
import com.self.phonetodo.model.PlanPlacement
import com.self.phonetodo.model.PlanScope
import com.self.phonetodo.model.PlanStatus
import com.self.phonetodo.model.ReadingRevision
import com.self.phonetodo.model.Todo
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlanReadingTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun periodsAreProjectionsAndDoNotMergeTitlesOrHideArchives() {
        val root = Plan("group", "Heading", nowPlacement = PlanPlacement(updatedAt = 1), laterPlacement = PlanPlacement(updatedAt = 1))
        val first = Plan("first", "A", parentId = root.id, stage = "now", planGroup = "company", createdAt = 10)
        val second = first.copy(id = "second", pinned = true, planGroup = "personal", createdAt = 9, updatedAt = 9)
        val later = first.copy(id = "later", stage = "next")
        val draft = Plan("draft", "B", weight = "secondary")
        val archived = later.copy(id = "archive", status = PlanStatus.ARCHIVED)
        val done = first.copy(id = "done", done = true)
        val plans = listOf(root, first, second, later, draft, archived, done, done.copy(id = "gone", deletedAt = 12))
        val index = PlanReadingIndex(plans)
        assertEquals(listOf(second, first), index.items(PlanShelf.ACTIVE))
        assertEquals(setOf(later, draft), index.items(PlanShelf.LATER).toSet())
        assertEquals(setOf(archived, done), index.items(PlanShelf.ENDED).toSet())
        assertEquals(root, index.items(PlanShelf.ACTIVE, root.id).first())
        assertEquals(2, index.outline.count { it.plan.id == root.id })
        assertEquals(plans.dropLast(1).toSet(), index.outline.map { it.plan }.toSet())
        assertEquals("next", later.stage)
    }

    @Test fun originalAndMilestonesStillWorkAfterReadingIsRolledBack() {
        val action = Plan("x", "Title", note = "Original", stage = "now",
            milestones = listOf(PlanMilestone("m1", "Done", true), PlanMilestone("m2", "Next")))
        val first = ReadingRevision("a", 100, "Target", next = "A")
        val second = first.copy(id = "b", next = "B")
        val edited = action.copy(readings = listOf(first, second))
        assertEquals("B", edited.nextAction)
        val restored = edited.copy(readings = edited.readings + ReadingRevision("local-1", 101, "", restoreOf = "@original"))
        assertEquals("Next", restored.nextAction)
        assertEquals(action.note, restored.note)
    }

    @Test fun nextStepsAreIdempotentAndLeaveEvenOverdueOrFutureTasksUntouched() {
        val store = TodoRepository(temp.newFolder())
        val a = store.addPlan("step", stage = "now")!!
        val b = store.addPlan("step", stage = "now")!!
        val now = 1_801_234_567_890L
        val day = PlannerEngine.todayDayKey(now)
        val existing = Todo("unlinked", "STEP", planScope = PlanScope.DAY, planTarget = PlannerEngine.shiftDayKey(day, -1))
        val future = existing.copy(id = "later", planId = a.id, planTarget = PlannerEngine.shiftDayKey(day, 10))
        store.updateData { it.copy(todos = listOf(existing, future)) }
        fun send(plan: Plan, text: String = " step ") = store.sendPlanToTodayTodo(plan.id, day, "UTC", now, nextStep = text)
        assertEquals(future, send(a).todo)
        val added = send(b).todo!!
        assertEquals("step", added.text)
        assertEquals(b.id, added.planId)
        assertNull(added.reminder)
        assertEquals(day, added.planTarget)
        assertTrue(send(b).alreadyExists)
        assertEquals(listOf(added, existing, future), store.data.value.todos)
        val c = store.addPlan("Other", stage = "now")!!
        val link = ReadingRevision("linked", c.updatedAt + 1, "Goal", next = "step", links = listOf(existing.id))
        assertTrue(store.updateReading(c.id, c.updatedAt, link))
        assertNull(send(c, c.title).todo)
        assertEquals(existing, send(c).todo)
        assertEquals(listOf(added, existing, future), store.data.value.todos)
        store.updateData { state ->
            state.copy(todos = state.todos.map { if (it.id == added.id) it.copy(done = true, doneAt = now) else it })
        }
        assertTrue(send(b).alreadyExists)
        assertFalse(store.sendPlanToTodayTodo(b.id, PlannerEngine.shiftDayKey(day, 1), "UTC", now + 86_400_000, nextStep = "step").alreadyExists)
        assertNull(send(a, " ").todo)
        store.setPlanStatus(a.id, PlanStatus.ARCHIVED)
        assertNull(send(a).todo)
    }
}
