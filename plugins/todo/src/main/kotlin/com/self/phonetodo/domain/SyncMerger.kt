package com.self.phonetodo.domain

import com.self.phonetodo.model.Category
import com.self.phonetodo.model.DATA_VERSION
import com.self.phonetodo.model.Habit
import com.self.phonetodo.model.Memo
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PlanPlacement
import com.self.phonetodo.model.RepeatKind
import com.self.phonetodo.model.StageFocus
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.TodoData
import kotlinx.serialization.Serializable

/** LWW document merge with per-date habit check-ins and support for pre-v6 plan links. */
object SyncMerger {
    const val TOMBSTONE_TTL_MS = 30L * 86_400_000L
    const val HABIT_LOG_TTL_MS = 90L * 86_400_000L
    private const val PLAN_SCHEMA_MIN_VERSION = 6

    private val categoryOrder = syncRecordOrder(Category.serializer(), Category::deletedAt) {
        maxOf(it.updatedAt, it.deletedAt ?: 0L)
    }
    private val todoOrder = compareBy<Todo> { it.effectiveTs() }
        .thenBy { it.deletedAt != null }
        .thenComparator(::compareReminderProgress)
        .thenComparator { a, b -> compareSyncPayload(a, b, Todo.serializer()) }

    private fun compareReminderProgress(a: Todo, b: Todo): Int {
        if (a.deletedAt != null || b.deletedAt != null) return 0
        val left = a.reminder ?: return 0
        val right = b.reminder ?: return 0
        if (a.copy(reminder = left.copy(lastFiredAt = null, nextAt = null)) !=
            b.copy(reminder = right.copy(lastFiredAt = null, nextAt = null))
        ) return 0

        val firedOrder = (left.lastFiredAt ?: -1L).compareTo(right.lastFiredAt ?: -1L)
        if (firedOrder != 0) return firedOrder
        return if (left.repeat.kind == RepeatKind.NONE) {
            (left.nextAt == null).compareTo(right.nextAt == null)
        } else {
            (left.nextAt ?: -1L).compareTo(right.nextAt ?: -1L)
        }
    }
    private val habitOrder = syncRecordOrder(Habit.serializer(), Habit::deletedAt) {
        maxOf(it.createdAt, it.updatedAt, it.deletedAt ?: 0L)
    }
    private val memoOrder = syncRecordOrder(Memo.serializer(), Memo::deletedAt) {
        maxOf(it.createdAt, it.updatedAt, it.archivedAt ?: 0L, it.deletedAt ?: 0L)
    }
    private val planOrder = syncRecordOrder(Plan.serializer(), Plan::deletedAt) {
        maxOf(it.createdAt, it.contentTs(), it.deletedAt ?: 0L)
    }
    private val placementOrder = compareBy(PlanPlacement::updatedAt)
        .thenComparator { a, b -> compareSyncPayload(a, b, PlanPlacement.serializer()) }

    // Include an explicit null sortOrder in the canonical tie break, even on a legacy item.
    @Serializable
    private data class ItemLocation(val parentId: String?, val stage: String?, val sortOrder: Int?)

    private fun Plan.location() = ItemLocation(parentId, stage, sortOrder)

    private val itemOrder = compareBy(Plan::movedAt)
        .thenComparator { a, b -> compareSyncPayload(a.location(), b.location(), ItemLocation.serializer()) }

    private fun mergePlan(records: List<Plan>): Plan {
        val readings = mergeReadings(records.flatMap { it.readings })
        if (records.size == 1) return records.single().copy(readings = readings)
        val content = records.map { it.copy(readings = emptyList()) }.maxWith(planOrder).copy(readings = readings)
        val now = records.mapNotNull(Plan::nowPlacement).maxWithOrNull(placementOrder)
        val later = records.mapNotNull(Plan::laterPlacement).maxWithOrNull(placementOrder)
        val item = records.filter { it.movedAt != null }.maxWithOrNull(itemOrder)
        if (now == null && later == null && item == null) return content
        val location = item ?: content
        return content.copy(
            nowPlacement = now, laterPlacement = later,
            parentId = location.parentId, stage = location.stage, sortOrder = location.sortOrder,
            movedAt = item?.movedAt, updatedAt = records.maxOf(Plan::updatedAt),
            contentAt = maxOf(content.createdAt, content.deletedAt ?: 0L, content.contentTs()),
        )
    }
    private val focusOrder = compareBy(StageFocus::updatedAt)
        .thenComparator { a, b -> compareSyncPayload(a, b, StageFocus.serializer()) }

    fun isSemanticallyEqual(a: TodoData, b: TodoData): Boolean =
        a.version == b.version && a.todos == b.todos && a.completions == b.completions &&
            a.habits == b.habits && a.memos == b.memos &&
            a.memoLastTidiedAt == b.memoLastTidiedAt && a.plans == b.plans && a.stageFocus == b.stageFocus &&
            a.categories.map { it.copy(collapsed = false) } == b.categories.map { it.copy(collapsed = false) }

    fun merge(local: TodoData, remote: TodoData, nowMs: Long = System.currentTimeMillis()): TodoData {
        val cutoff = nowMs - TOMBSTONE_TTL_MS
        val logCutoff = nowMs - HABIT_LOG_TTL_MS
        val left = withLegacyFields(local, remote)
        val right = withLegacyFields(remote, local)
        val collapsed = (left.categories.asSequence() + right.categories.asSequence())
            .filter { it.collapsed }.map { it.id }.toSet()
        val categories = mergeSyncRecords(
            left.categories.map { it.copy(collapsed = false) },
            right.categories.map { it.copy(collapsed = false) },
            Category::id, Category::deletedAt, cutoff, categoryOrder,
        ).map { it.copy(collapsed = it.id in collapsed) }.sortedBy { it.id }

        val habits = (left.habits + right.habits).groupBy { it.id }.values.map { mergeHabit(it, logCutoff) }
            .filter { (it.deletedAt ?: Long.MAX_VALUE) >= cutoff }
            .sortedWith(compareByDescending(Habit::createdAt).thenBy(Habit::id))

        return TodoData(
            version = DATA_VERSION,
            categories = categories,
            inboxCollapsed = left.inboxCollapsed || right.inboxCollapsed,
            todos = mergeSyncRecords(left.todos, right.todos, Todo::id, Todo::deletedAt, cutoff, todoOrder)
                .sortedWith(compareByDescending(Todo::createdAt).thenBy(Todo::id)),
            completions = (left.completions + right.completions).groupBy { it.id }.toSortedMap().values.map { entries ->
                entries.maxWith(compareBy({ it.revokedAt ?: 0 }, { it.time }, { it.zone }, { it.text }))
            },
            habits = habits,
            memos = (left.memos + right.memos).groupBy(Memo::id).values.map { versions ->
                val memo = versions.maxWith(memoOrder)
                versions.mergeText(memo, Memo::content, Memo::contentAt, Memo::updatedAt) { content, at ->
                    memo.copy(content = content, contentAt = at)
                }
            }.filter { (it.deletedAt ?: Long.MAX_VALUE) >= cutoff }
                .sortedWith(compareByDescending(Memo::createdAt).thenBy(Memo::id)),
            memoLastTidiedAt = listOfNotNull(left.memoLastTidiedAt, right.memoLastTidiedAt).maxOrNull(),
            plans = (left.plans + right.plans).groupBy(Plan::id).values.map(::mergePlan)
                .filter { (it.deletedAt ?: Long.MAX_VALUE) >= cutoff }
                .sortedWith(compareByDescending(Plan::createdAt).thenBy(Plan::id)),
            stageFocus = maxOf(left.stageFocus, right.stageFocus, focusOrder),
        )
    }

    private fun withLegacyFields(data: TodoData, other: TodoData): TodoData {
        val legacyLinks = data.version < PLAN_SCHEMA_MIN_VERSION && other.version >= PLAN_SCHEMA_MIN_VERSION
        val todos = other.todos.associateBy { it.id }
        val plans = other.plans.associateBy { it.id }
        val habits = if (legacyLinks) other.habits.associateBy { it.id } else emptyMap()
        return data.copy(
            todos = data.todos.map { row ->
                val peer = todos[row.id] ?: return@map row
                row.copy(
                    planId = if (legacyLinks && row.planId == null) peer.planId else row.planId,
                    hideable = row.hideable ?: peer.hideable,
                )
            },
            plans = data.plans.map { it.copy(planGroup = it.planGroup ?: plans[it.id]?.planGroup) },
            habits = if (!legacyLinks) data.habits else data.habits.map { it.copy(planId = it.planId ?: habits[it.id]?.planId) },
        )
    }

    private fun mergeHabit(records: List<Habit>, logCutoff: Long): Habit {
        val metadata = records.map { it.copy(completedDates = emptyList(), checkUpdatedAt = emptyMap()) }
            .maxWith(habitOrder)
        val completed = sortedSetOf<String>()
        val log = sortedMapOf<String, Long>()
        for (record in records) {
            val done = record.completedDates.toHashSet()
            // An unlogged completion is baseline state. Explicit ticks and unticks supersede it.
            completed.addAll(done.filterNot { it in log })
            for ((day, at) in record.checkUpdatedAt) {
                val previous = log[day]
                if (previous == null || at > previous || (at == previous && day in done)) {
                    log[day] = at
                    if (day in done) completed.add(day) else completed.remove(day)
                }
            }
        }
        return metadata.copy(completedDates = completed.toList(), checkUpdatedAt = log.filterValues { it >= logCutoff })
    }
}
