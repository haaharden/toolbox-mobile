package com.self.phonetodo

import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.focus.*
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PlanMilestone
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.TodoData
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset

class HistoryAndOverviewIndexTest {
    @Test fun historyMatchesLegacyAcrossMidnightOverlapAndLiveTicks() {
        val minute = 60_000L
        fun round(id: String, start: Long) = Round(
            id, "focus", start, 5, start + 5 * minute, false, 1, id, start, null,
        )
        val midnight = 1440 * minute
        val last = round("z", midnight + 6 * minute)
        val data = FocusData(sessions = listOf(
            round("split", midnight - minute),
            round("stopped", midnight + minute).copy(endedAt = midnight + 2 * minute),
            round("rest", midnight + 3 * minute).copy(kind = "break", endedAt = midnight + 4 * minute),
            last, last.copy(id = "a"),
        ))
        for (live in listOf(last, last.copy(minutes = null), last.copy(kind = "break"))) {
            val book = FocusBook(data = data.update(live))
            val latest = book.data.latest()
            val intervals = book.data.intervals(last.startedAt + minute, ZoneOffset.UTC)
            val totals = intervals.millisBySession()
            for (now in listOf(last.startedAt + minute + 1, last.endsAt)) {
                val currentId = latest?.currentIdAt(now)
                for (r in book.data.sessions) {
                    val legacy = if (r.resting) minOf(now, r.endedAt ?: r.endsAt) - r.startedAt
                    else intervals.values.flatten().filter { it.id == r.id }.millis()
                    assertEquals(r.id, legacy, r.historyMillis(now, totals))
                    assertEquals(book.current(now)?.id == r.id, currentId == r.id)
                }
            }
        }
    }

    @Test fun overviewMatchesLegacyForAllDatesAndProgressSources() {
        val plans = List(300) { i ->
            Plan("p$i", "Plan", manualProgress = 37, createdAt = 1L,
                milestones = if (i % 2 == 0) listOf(PlanMilestone("m", "Step", done = true)) else emptyList())
        }
        val data = TodoData(todos = List(10_000) { i ->
            Todo("t$i", "Task", createdAt = 1L, done = i % 3 == 0,
                planId = if (i % 7 == 0) null else "p${i % 298}",
                parentId = if (i % 5 == 0) "parent" else null,
                deletedAt = if (i % 11 == 0) 2L else null,
                planTarget = if (i % 2 == 0) "2024-01-01" else null)
        })
        val linked = PlannerEngine.linkedTodosByPlan(data.activeTodos())
        assertEquals(null, linked[null])
        for (plan in plans) {
            val legacy = data.activeTodos().filter { it.parentId == null && it.planId == plan.id }
            val indexed = linked[plan.id].orEmpty()
            assertEquals(legacy, indexed)
            assertEquals(PlannerEngine.computePlanProgress(plan, legacy), PlannerEngine.computePlanProgress(plan, indexed))
        }
    }
}
