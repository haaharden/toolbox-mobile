package com.self.phonetodo.domain

import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.currentReading

internal val Plan.nextAction: String
    get() = currentReading?.next?.trim()?.takeIf(String::isNotEmpty)
        ?: milestones.firstOrNull { !it.done && it.title.isNotBlank() }?.title?.trim()
        ?: title.trim()

/** A later day, a renamed parent or an unrelated task with the same text does not change ownership. */
internal fun List<Todo>.matchingPlanStep(planId: String, text: String, today: String, links: List<String> = emptyList()): Todo? {
    val step = text.trim()
    return firstOrNull { todo ->
        (todo.planId == planId || todo.id in links) && todo.deletedAt == null && todo.text.trim().equals(step, ignoreCase = true) &&
            (!todo.done || (todo.doneAt?.let(PlannerEngine::localDayKeyOfMs) ?: PlannerEngine.scheduledDay(todo)) == today)
    }
}
