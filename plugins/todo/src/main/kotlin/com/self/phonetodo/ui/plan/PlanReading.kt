package com.self.phonetodo.ui.plan

import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PlanStatus
import com.self.phonetodo.model.readingVersion

internal enum class PlanShelf(val label: String) {
    ACTIVE("在做"), LATER("以后"), ENDED("已结束"),
}

internal val Plan.shelf: PlanShelf
    get() = when {
        isCompleted() || status == PlanStatus.ARCHIVED -> PlanShelf.ENDED
        status == PlanStatus.IDEA || stage == "later" || stage == "next" -> PlanShelf.LATER
        stage == null && laterPlacement?.active == true && nowPlacement?.active != true -> PlanShelf.LATER
        stage == null && weight != null && nowPlacement == null && laterPlacement == null && parentId == null -> PlanShelf.LATER
        else -> PlanShelf.ACTIVE
    }

internal data class OutlineEntry(val plan: Plan, val depth: Int, val section: String)

/** A read-only view over original IDs. A legacy container may have distinct parents in each period. */
internal class PlanReadingIndex(plans: List<Plan>) {
    private val active = plans.filter { it.deletedAt == null }
    val byId = active.associateBy(Plan::id)
    private val children = mutableMapOf<String, MutableSet<String>>()
    private val parents = mutableMapOf<String, MutableSet<String>>()
    private val lanes = listOf("now", "later").map { laneOf(active, LaneId(it)) }

    init {
        fun link(plan: Plan) {
            val parent = plan.parentId?.takeIf { it != plan.id && it in byId } ?: return
            parents.getOrPut(plan.id) { linkedSetOf() }.add(parent)
            children.getOrPut(parent) { linkedSetOf() }.add(plan.id)
        }
        for (lane in lanes) lane.plans.forEach(::link)
        for (plan in active) if (plan.id !in parents) link(plan)
    }

    private val independent = active.filter {
        it.stage != null || !hasChildren(it) || it.status != PlanStatus.ACTIVE || it.isCompleted() ||
            it.note.isNotBlank() || it.readings.isNotEmpty() || it.milestones.isNotEmpty()
    }.sortedWith(compareByDescending<Plan> { it.pinned }
        .thenByDescending { it.readingVersion }.thenByDescending { it.createdAt }.thenBy { it.id })
        .groupBy(Plan::shelf)

    fun items(shelf: PlanShelf, revealId: String? = null): List<Plan> {
        val rows = independent[shelf].orEmpty()
        val target = byId[revealId]
        // Searching for an old heading makes it readable without turning it into a new project.
        return if (target != null && target.shelf == shelf && rows.none { it.id == revealId }) listOf(target) + rows else rows
    }

    fun hasChildren(plan: Plan) = plan.id in children

    fun relatives(plan: Plan): List<Plan> =
        (parents[plan.id].orEmpty() + children[plan.id].orEmpty()).mapNotNull(byId::get)

    val outline: List<OutlineEntry> by lazy {
        buildList {
            val included = mutableSetOf<String>()
            for (lane in lanes) {
                val label = if (lane.key.stage == "now") "在做" else "以后"
                for (row in lane.rows { false }) {
                    included += row.plan.id
                    // Only the depth comes from projected rows. Open and edit the original.
                    add(OutlineEntry(byId.getValue(row.plan.id), row.depth, label))
                }
            }
            active.filterNot { it.id in included }.forEach { add(OutlineEntry(it, 0, "其他记录")) }
        }
    }
}
