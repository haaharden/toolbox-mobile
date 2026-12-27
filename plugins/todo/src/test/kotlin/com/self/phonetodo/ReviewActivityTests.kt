package com.self.phonetodo

import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.model.Completion
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.ReadingRevision
import com.self.phonetodo.model.Thought
import com.self.phonetodo.model.ThoughtData
import com.self.phonetodo.model.ThoughtIdea
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.ui.journal.reviewActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ReviewActivityTests {
    private val time = LocalDate.of(2026, 12, 10).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val day = PlannerEngine.localDayKeyOfMs(time)

    @Test
    fun recurringAndImportedCompletionsAreKeptWithoutRevivingRevokedOrHiddenEvents() {
        val tasks = listOf("a", "b", "c", "d").map {
            Todo(it, it, done = true, doneAt = time, deletedAt = if (it == "d") time else null)
        }
        val events = listOf("a", "a", "c", "d", "hidden").mapIndexed { i, id ->
            Completion("e$i", id, "event$i", time, "Asia/Shanghai", time + i, if (id == "c") time else null)
        }
        val result = reviewActivity(TodoData(todos = tasks, completions = events), ThoughtData())
        assertEquals(listOf("event0", "event1", "b"), result.getValue(day).completed)
    }

    @Test
    fun dailyDotSummaryUsesLatestRevisionWithoutRevivingARestoredSummary() {
        val later = time + 86_400_000L
        val readings = listOf(
            ReadingRevision("a", time, "早期"),
            ReadingRevision("b", time, "当天结论"),
            ReadingRevision("c", later, "次日草稿"),
            ReadingRevision("d", later + 1, "", restoreOf = "@original"),
        )
        val plan = Plan("p", "记录", createdAt = time, readings = readings)
        val thought = Thought("t", "记录", createdAt = time, readings = readings,
            ideas = listOf(ThoughtIdea("i", "另一个想法", createdAt = later)))
        val result = reviewActivity(TodoData(plans = listOf(plan)), ThoughtData(thoughts = listOf(thought)))
        assertEquals(listOf("记录。当天结论"), result.getValue(day).plans)
        assertEquals(listOf("记录。当天结论"), result.getValue(day).thoughts)
        val second = result.getValue(PlannerEngine.localDayKeyOfMs(later))
        assertEquals(emptyList<String>(), second.plans)
        assertEquals(listOf("记录"), second.thoughts)
    }
}
