package com.self.phonetodo.ui.journal

import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.model.ReadingRevision
import com.self.phonetodo.model.ThoughtData
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.model.latestReading

internal class ReviewActivity {
    val completed = mutableListOf<String>()
    val plans = mutableListOf<String>()
    val thoughts = mutableListOf<String>()
}

/** A date index over visible items. No retrospective entries are written to the journal. */
internal fun reviewActivity(todos: TodoData, thoughts: ThoughtData): Map<String, ReviewActivity> {
    val result = mutableMapOf<String, ReviewActivity>()
    fun at(date: String) = result.getOrPut(date, ::ReviewActivity)
    val active = todos.activeTodos().associateBy { it.id }
    val events = mutableSetOf<Pair<String, String>>()
    for (event in todos.completions) {
        if (event.todoId !in active || event.time <= 0) continue
        val day = PlannerEngine.localDayKeyOfMs(event.time)
        events.add(event.todoId to day)
        if (event.revokedAt == null) at(day).completed.add(event.text)
    }
    // Historical imports can lack the event log. Never count a revoked event again.
    for (task in active.values) {
        val time = task.doneAt?.takeIf { task.done && it > 0 } ?: continue
        val day = PlannerEngine.localDayKeyOfMs(time)
        if ((task.id to day) !in events) at(day).completed.add(task.text)
    }
    fun record(
        title: String,
        times: List<Long?>,
        revisions: List<ReadingRevision> = emptyList(),
        section: (ReviewActivity) -> MutableList<String>,
    ) {
        val dates = times.filterNotNull().filter { it > 0 }.mapTo(linkedSetOf(), PlannerEngine::localDayKeyOfMs)
        val daily = revisions.groupBy { PlannerEngine.localDayKeyOfMs(it.at) }
            .mapValues { (_, records) -> records.latestReading()?.summary.orEmpty().trim() }
        dates.addAll(daily.filterValues { it.isNotEmpty() }.keys)
        for (date in dates) {
            val summary = daily[date].orEmpty()
            section(at(date)).add(if (summary.isBlank()) title else "$title。$summary")
        }
    }
    for (plan in todos.activePlans()) {
        record(plan.title, listOf(plan.createdAt, plan.contentAt ?: plan.updatedAt, plan.doneAt.takeIf { plan.isCompleted() }),
            plan.readings, ReviewActivity::plans)
    }
    for (topic in thoughts.activeThoughts()) {
        record(topic.title, listOf(topic.createdAt, topic.contentAt ?: topic.updatedAt) +
            topic.activeIdeas().flatMap { listOf(it.createdAt, it.updatedAt) }, topic.readings, ReviewActivity::thoughts)
    }
    for (memo in todos.memos.filter { it.deletedAt == null }) {
        val text = memo.content.trim().lineSequence().first()
        if (text.isNotBlank()) record(text, listOf(memo.contentAt ?: memo.updatedAt), section = ReviewActivity::thoughts)
    }
    return result
}
