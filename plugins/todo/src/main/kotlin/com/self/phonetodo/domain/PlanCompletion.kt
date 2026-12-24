package com.self.phonetodo.domain

import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PlanStatus

internal data class PlanCompletion(val previous: Plan, val plans: List<Plan>, val parentTitle: String?)

// Compute the entire cascade before persistence. Keep input order for the repository's point events.
internal fun togglePlan(plans: List<Plan>, id: String, now: Long): PlanCompletion? {
    val active = plans.filter { it.deletedAt == null }
    val target = active.firstOrNull { it.id == id } ?: return null
    val done = !target.isCompleted()
    val personal = personalPlanIds(plans)
    val group = if (id in personal) "personal" else "company"
    val parents = planColumn(plans, target.stage?.planPeriod() ?: "now", group).associate { it.id to it.parentId }

    // A projected null is a root, not a missing entry. Legacy drafts count as siblings,
    // but a hidden branch cannot complete a parent or reveal its title.
    fun parentOf(row: Plan) = if (row.id in parents) parents[row.id]
        else row.parentId?.takeIf { (row.id in personal) == (it in personal) }
    val children = if (done) active.groupBy(::parentOf) else emptyMap()
    val below = if (done) descendantIds(setOf(id)) { key ->
        children[key].orEmpty().map(Plan::id)
    } else emptySet()

    val byId = mutableMapOf<String, Plan>()
    for (row in active) byId.putIfAbsent(row.id, row)
    val changed = mutableSetOf(id)
    var parent = parentOf(target)
    var parentTitle: String? = null
    while (parent != null && parent !in changed && parent !in below) {
        val row = byId[parent] ?: break
        if (row.isCompleted() == done) break
        if (done) {
            val siblings = children[parent].orEmpty()
            if (siblings.isEmpty() || siblings.any { !it.isCompleted() && it.id !in changed && it.id !in below }) break
            if (parentTitle == null) parentTitle = row.title
        }
        changed.add(parent)
        parent = parentOf(row)
    }
    val result = plans.map { p ->
        if (p.id !in changed && (p.id !in below || p.isCompleted())) p
        else p.copy(
            done = done, doneAt = if (done) now else null,
            status = if (done) PlanStatus.COMPLETED else PlanStatus.ACTIVE,
            updatedAt = monotonicTs(now, p.effectiveTs()),
        )
    }
    return PlanCompletion(target, result, parentTitle)
}
