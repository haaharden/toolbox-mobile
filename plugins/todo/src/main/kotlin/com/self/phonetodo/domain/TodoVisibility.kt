package com.self.phonetodo.domain

import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.TodoData

private fun <T> branchIds(rows: List<T>, id: (T) -> String, parent: (T) -> String?, match: (T) -> Boolean): Set<String> {
    val children = rows.groupBy(parent, id)
    return descendantIds(rows.filter(match).map(id)) { children[it].orEmpty() }
}

internal inline fun descendantIds(roots: Collection<String>, children: (String) -> List<String>): Set<String> {
    val ids = roots.toMutableSet()
    val queue = ArrayDeque(ids)
    while (queue.isNotEmpty()) {
        for (child in children(queue.removeFirst())) if (ids.add(child)) queue.addLast(child)
    }
    return ids
}

internal fun personalPlanIds(plans: List<Plan>) =
    branchIds(plans, Plan::id, Plan::parentId) { it.planGroup == "personal" }

// Only for preserving desktop privacy on writes. The phone displays the complete document.
internal fun personalTodoIds(data: TodoData, personal: Set<String> = personalPlanIds(data.plans)) =
    branchIds(data.todos, { it.id }, { it.parentId }) { it.hideable == true || it.planId in personal }
