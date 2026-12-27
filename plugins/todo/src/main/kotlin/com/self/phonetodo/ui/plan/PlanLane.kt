package com.self.phonetodo.ui.plan

import com.self.phonetodo.domain.PlanMove
import com.self.phonetodo.domain.planColumn
import com.self.phonetodo.model.Plan

internal data class LaneId(val stage: String) {
    val label get() = if (stage == "now") "当前" else "未来"
    fun opposite() = copy(stage = if (stage == "now") "later" else "now")
}

internal data class PlanRowId(val lane: LaneId, val id: String)

internal fun newChild(lane: LaneId, parent: Plan?, theme: Boolean) = Plan(
    id = "", title = "", parentId = parent?.id, planGroup = parent?.planGroup,
    stage = lane.stage.takeUnless { theme }, weight = "secondary".takeUnless { theme },
    color = parent?.color ?: "pine",
)

internal data class PlanRow(
    val plan: Plan,
    val depth: Int,
    val last: Boolean,
    val guides: List<Boolean>,
)

internal val Plan.isTheme get() = stage == null && weight == null

/** All ordering and membership here come from one column projection. Never persist these rows. */
internal class PlanLane(val key: LaneId, val plans: List<Plan>) {
    val byId = plans.associateBy(Plan::id)
    val children = plans.groupBy(Plan::parentId)
    val roots get() = children[null].orEmpty()

    fun ancestors(id: String?): List<Plan> {
        val path = mutableListOf<Plan>()
        val seen = mutableSetOf<String>()
        var parent = byId[id]?.parentId
        while (parent != null && seen.add(parent)) {
            val plan = byId[parent] ?: break
            path.add(plan)
            parent = plan.parentId
        }
        return path.asReversed()
    }

    fun rows(collapsed: (Plan) -> Boolean): List<PlanRow> = buildList {
        val seen = mutableSetOf<String>()
        val pending = ArrayDeque<PlanRow>()
        fun enqueue(items: List<Plan>, depth: Int, guides: List<Boolean>) {
            for (i in items.indices.reversed()) pending.addLast(PlanRow(items[i], depth, i == items.lastIndex, guides))
        }
        enqueue(roots, 0, emptyList())
        while (pending.isNotEmpty()) {
            val row = pending.removeLast()
            if (!seen.add(row.plan.id)) continue
            add(row)
            if (!collapsed(row.plan)) children[row.plan.id]?.let {
                val guides = if (row.depth == 0) emptyList() else (row.guides + !row.last).takeLast(8)
                enqueue(it, row.depth + 1, guides)
            }
        }
    }

    fun branch(id: String): Set<String> {
        val seen = mutableSetOf<String>()
        val pending = ArrayDeque(listOf(id))
        while (pending.isNotEmpty()) {
            val node = pending.removeLast()
            if (seen.add(node)) children[node].orEmpty().forEach { pending.add(it.id) }
        }
        return seen
    }

    fun path(id: String?): String? = byId[id]?.let { p ->
        (ancestors(p.id) + p).joinToString(" / ") { it.title }
    }

    fun pickerRows(query: String, expanded: Set<String>): List<PlanRow> {
        val text = query.trim()
        return rows { text.isEmpty() && it.id !in expanded }
            .filter { text.isEmpty() || path(it.plan.id).orEmpty().contains(text, ignoreCase = true) }
    }
}

internal fun laneOf(plans: List<Plan>, lane: LaneId) =
    PlanLane(lane, planColumn(plans, lane.stage))

/**
 * The two legacy plans must remain discoverable in the future column.  This is
 * a view projection only.  It does not write a stage, delete a tombstone, or
 * touch any other plan record.
 */
internal fun ensureNamedPlansInLater(plans: List<Plan>): List<Plan> {
    val names = setOf("勃勃的项目", "lx 的课程", "rb")
    return plans.map { plan ->
        val matches = !plan.isCompleted() && plan.title.trim().lowercase() in names
        if (matches && plan.stage != "later") plan.copy(stage = "later", parentId = null) else plan
    }
}

internal fun PlanLane.themeChoices(exclude: Set<String>): PlanLane {
    val ids = plans.filter { it.isTheme && it.id !in exclude }.mapTo(hashSetOf(), Plan::id)
    return PlanLane(key, plans.filter { it.id in ids }.map {
        if (it.parentId == null || it.parentId in ids) it else it.copy(parentId = null)
    })
}

internal enum class BoardPart { FOCUS, PERIOD, ROW, ROOT, DRAFTS }

internal data class BoardCell(
    val part: BoardPart,
    val lane: LaneId? = null,
    val index: Int = -1,
    val row: PlanRow? = null,
) {
    val rowId = if (row != null && lane != null) PlanRowId(lane, row.plan.id) else null
    val key = "${part.name}/${lane?.stage}/${row?.plan?.id.orEmpty()}"
}

/** Layout, jump targets and hit testing share one stable order, including off-screen rows. */
internal class BoardList(val visible: Map<LaneId, List<PlanRow>>) {
    val cells = buildList {
        add(BoardCell(BoardPart.FOCUS))
        for (lane in listOf(LaneId("now"), LaneId("later"))) {
            add(BoardCell(BoardPart.PERIOD, lane))
            visible.getValue(lane).forEachIndexed { index, row ->
                add(BoardCell(BoardPart.ROW, lane, index, row))
            }
            add(BoardCell(BoardPart.ROOT, lane))
        }
        add(BoardCell(BoardPart.DRAFTS))
    }

    fun indexOf(id: PlanRowId) = cells.indexOfFirst { it.rowId == id }

    // After expansion or a sync, ignore any previous frame still measured at this index.
    fun measured(index: Int, key: Any) = cells.getOrNull(index)?.takeIf { it.key == key }
}

internal enum class DropKind { GAP, INTO, ROOT, PERIOD }
internal data class PlanDrop(val move: PlanMove, val kind: DropKind, val depth: Int = 0)

/** Header/blank preserves the path. The separate end strip is always an explicit root. */
internal fun PlanRowId.backgroundDrop(target: LaneId, root: Boolean): PlanDrop? {
    if (!root && target == lane) return null
    return PlanDrop(
        PlanMove(id, lane.stage, target.stage, keepPath = !root),
        if (root) DropKind.ROOT else DropKind.PERIOD,
    )
}

/**
 * A boundary can close several branches. At the left edge insert beside an ancestor,
 * farther right append to the still-open branch. Never split a visible subtree.
 */
internal fun PlanLane.rowDrop(
    source: PlanRowId,
    rows: List<PlanRow>,
    index: Int,
    fraction: Float,
    desiredDepth: Int,
): PlanDrop? {
    val row = rows.getOrNull(index) ?: return null
    val move = PlanMove(source.id, source.lane.stage, key.stage)
    if (row.plan.isTheme && fraction in 0.25f..0.75f) {
        if (source.id == row.plan.id) return null
        return PlanDrop(move.copy(parentId = row.plan.id), DropKind.INTO, row.depth)
    }
    val gap = if (fraction < 0.5f) index else index + 1
    val next = rows.getOrNull(gap)
    val prev = rows.getOrNull(gap - 1)
    val minDepth = next?.depth ?: 0
    val depth = desiredDepth.coerceIn(minDepth, maxOf(minDepth, prev?.depth ?: 0))
    val before = next?.takeIf { it.depth == depth }?.plan
    val parent = when {
        depth == 0 -> null
        before != null -> before.parentId
        prev != null -> ancestors(prev.plan.id).getOrNull(depth - 1)?.id ?: return null
        else -> return null
    }
    if (parent != null && byId[parent]?.isTheme != true) return null
    if (parent == source.id || before?.id == source.id) return null
    return PlanDrop(move.copy(parentId = parent, beforeId = before?.id), DropKind.GAP, depth)
}

private fun period(stage: String?) = if (stage == "next") "later" else stage

/** Legacy callers can still query a complete tree or a single ordered column. */
internal class PlanTreeHelper(private val plans: List<Plan>) {
    private val children = plans.groupBy(Plan::parentId)

    fun currentPeriod() = PlanTreeHelper(laneOf(plans, LaneId("now")).plans)

    fun directSubThemes(parentId: String) = children[parentId].orEmpty().filter { it.isTheme }

    fun directTasks(parentId: String, stage: String?) = children[parentId].orEmpty().filter {
        !it.isTheme && (stage == null || period(it.stage) == stage)
    }

    fun subtreeTasks(parentId: String, stage: String?): List<Plan> {
        val descendants = collectDescendantIds(parentId)
        return plans.filter { it.id in descendants && !it.isTheme && (stage == null || period(it.stage) == stage) }
    }

    fun collectDescendantIds(parentId: String): Set<String> {
        val seen = mutableSetOf(parentId)
        val pending = ArrayDeque(listOf(parentId))
        while (pending.isNotEmpty()) {
            for (child in children[pending.removeLast()].orEmpty()) if (seen.add(child.id)) pending.add(child.id)
        }
        return seen - parentId
    }
}

internal fun edgeScroll(x: Float, y: Float, width: Int, height: Int, density: Float): Float {
    if (x !in 0f..width.toFloat() || y !in 0f..height.toFloat()) return 0f
    val edge = minOf(48 * density, height / 4f)
    return when {
        y < edge -> y - edge
        y > height - edge -> y - height + edge
        else -> 0f
    } * .16f
}
