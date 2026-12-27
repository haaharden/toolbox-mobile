package com.self.phonetodo.data

import android.content.Context
import com.self.phonetodo.model.Category
import com.self.phonetodo.model.DATA_VERSION
import com.self.phonetodo.model.Habit
import com.self.phonetodo.model.HabitFrequencyKind
import com.self.phonetodo.model.Memo
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.latestReading
import com.self.phonetodo.model.PlanHorizonType
import com.self.phonetodo.model.PlanMilestone
import com.self.phonetodo.model.PlanPlacement
import com.self.phonetodo.model.PlanScope
import com.self.phonetodo.model.PlanStatus
import com.self.phonetodo.model.ReadingRevision
import com.self.phonetodo.model.readingVersion
import com.self.phonetodo.model.Reminder
import com.self.phonetodo.model.RepeatKind
import com.self.phonetodo.model.DEFAULT_TODO_PRIORITY
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.matchingPlanStep
import com.self.phonetodo.domain.nextAction
import com.self.phonetodo.domain.ThoughtEngine
import com.self.phonetodo.domain.PlanMove
import com.self.phonetodo.domain.PlanMoveUndo
import com.self.phonetodo.domain.applyPlanMove
import com.self.phonetodo.domain.appendReading
import com.self.phonetodo.domain.mergeReadings
import com.self.phonetodo.domain.contentTs
import com.self.phonetodo.domain.planColumn
import com.self.phonetodo.domain.planPeriod
import com.self.phonetodo.domain.preparePlanMove
import com.self.phonetodo.domain.descendantIds
import com.self.phonetodo.domain.togglePlan
import com.self.phonetodo.domain.ReminderCalculator
import com.self.phonetodo.domain.SyncMerger
import com.self.phonetodo.domain.personalTodoIds
import com.self.phonetodo.domain.personalPlanIds
import com.self.phonetodo.domain.effectiveTs
import com.self.phonetodo.domain.monotonicTs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.UUID

data class TodoToggleResult(
    val previous: Todo,
    /** Non-null when checking a recurring todo advanced it to the next cycle instead of permanently finishing it. */
    val advancedNextAt: Long? = null,
    /** Snapshot of a parent completed or advanced by checking the last subtask. */
    val completedParent: Todo? = null,
    /** Non-null when completing this todo finished all pending linked todos of an ACTIVE personal Plan. */
    val allLinkedTodosDonePlan: Plan? = null,
    val advancedTodo: Todo? = null,
    internal val changes: List<Pair<Todo, Todo>> = emptyList(),
) {
    val autoCompletedParentTitle: String? = completedParent?.text
}

internal data class TodoChangeResult(val previous: Todo, val changes: List<Pair<Todo, Todo>>)

data class PlanToggleResult(
    val previous: Plan,
    /** Non-null when completing the last sub-plan auto-completed its parent plan. */
    val autoCompletedParentTitle: String? = null,
)

data class SendPlanToTodoResult(
    val todo: Todo?,
    val alreadyExists: Boolean = false,
    val reminderSummary: String? = null,
)

class TodoRepository internal constructor(private val dataDir: File) {

    constructor(context: Context) : this(File(context.filesDir, "phone-todo-data"))

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val lock = Any()
    private val dataFile = File(dataDir.apply { mkdirs() }, "data.json")
    private val store = DurableJsonFile(dataFile, json, TodoData.serializer())
    private val backupDir = File(dataDir, "backups").apply { mkdirs() }

    private val _recoveryNotice = MutableStateFlow<String?>(null)
    val recoveryNotice: StateFlow<String?> = _recoveryNotice.asStateFlow()

    private val _data = MutableStateFlow(loadInitial())
    val data: StateFlow<TodoData> = _data.asStateFlow()

    @Volatile
    var onDataMutated: ((TodoData, Boolean) -> Unit)? = null

    fun consumeRecoveryNotice() {
        _recoveryNotice.value = null
    }

    private fun parseTodoDataFile(file: File): TodoData {
        val raw = file.readText(Charsets.UTF_8)
        com.self.phonetodo.domain.validateJsonDocument(raw)
        val parsed = json.decodeFromString<TodoData>(raw)
        return normalizeLegacy(parsed)
    }

    private fun normalizeLegacy(parsed: TodoData): TodoData {
        // Backfill legacy Todo timestamps without assigning wall-clock time to synchronized records.
        val todos = if (parsed.version <= 2) {
            parsed.todos.map { t -> if (t.updatedAt == 0L) t.copy(updatedAt = t.doneAt ?: t.createdAt) else t }
        } else {
            parsed.todos
        }
        return parsed.copy(version = DATA_VERSION, todos = todos)
    }

    private fun loadInitial(): TodoData {
        val existed = dataFile.exists()
        val primary = store.load { recovered ->
            _recoveryNotice.value = "已从本地备份恢复 ${recovered.activeTodos().size} 条待办"
        }
        if (primary != null) {
            createRollingBackup()
            return normalizeLegacy(primary)
        }
        val backups = backupDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("data_") && it.name.endsWith(".json") }
            ?.sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
            .orEmpty()

        for (backup in backups) {
            val recovered = runCatching { parseTodoDataFile(backup) }.getOrNull() ?: continue
            writeAtomic(recovered)
            val label = formatBackupLabel(backup)
            val count = recovered.activeTodos().size
            _recoveryNotice.value = "检测到本地数据损坏，已自动从备份（$label）恢复 $count 条待办"
            return recovered
        }

        if (existed) _recoveryNotice.value = "检测到本地数据损坏且无可用备份，坏文件已保留"
        return TodoData(version = DATA_VERSION)
    }

    private fun formatBackupLabel(backup: File): String {
        val rawTs = backup.name.removePrefix("data_").removeSuffix(".json")
        return runCatching {
            val parsed = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).parse(rawTs)
            if (parsed != null) {
                SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(parsed)
            } else {
                SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(backup.lastModified()))
            }
        }.getOrElse {
            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(backup.lastModified()))
        }
    }

    private fun createRollingBackup() {
        runCatching {
            if (!dataFile.exists()) return
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            replaceDurably(File(backupDir, "data_$ts.json"), dataFile.readBytes())
            val files = backupDir.listFiles()
                ?.filter { it.isFile && it.name.startsWith("data_") && it.name.endsWith(".json") }
                ?.sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
                ?: return
            files.drop(10).forEach { it.delete() }
        }
    }

    private fun writeAtomic(normalized: TodoData) = store.write(normalized)

    /**
     * Atomically transforms & persists TodoData under [lock], then invokes [onDataMutated]
     * strictly AFTER releasing [lock] to prevent AB-BA deadlocks with ReminderScheduler.
     */
    fun updateData(triggerSync: Boolean = true, transform: (TodoData) -> TodoData): TodoData {
        val normalized = synchronized(lock) {
            val current = _data.value
            val updated = transform(current).copy(version = DATA_VERSION)
            if (updated == current) return current
            writeAtomic(updated)
            _data.value = updated
            updated
        }
        onDataMutated?.invoke(normalized, triggerSync)
        return normalized
    }

    /**
     * Atomically merges remote/sync data against the LATEST local snapshot under [lock],
     * preventing lost updates when the user adds or edits todos while a sync HTTP call is in flight.
     */
    internal fun driveReplace(expected: TodoData, next: TodoData) {
        if (expected == next) return
        synchronized(lock) {
            check(_data.value == expected)
            writeAtomic(next)
            _data.value = next
        }
        onDataMutated?.invoke(next, false)
    }

    fun mergeFromSync(incoming: TodoData, nowMs: Long = System.currentTimeMillis()): TodoData {
        var changed = false
        val merged = synchronized(lock) {
            val current = _data.value
            val localCategories = current.categories.associateBy { it.id }
            val synced = SyncMerger.merge(current, incoming, nowMs)
            val result = synced.copy(
                inboxCollapsed = current.inboxCollapsed,
                categories = synced.categories.map { it.copy(collapsed = localCategories[it.id]?.collapsed ?: false) },
            )
            if (!SyncMerger.isSemanticallyEqual(current, result)) {
                writeAtomic(result)
                _data.value = result
                changed = true
            }
            result
        }
        if (changed) {
            onDataMutated?.invoke(merged, false)
        }
        return merged
    }

    private fun leadingOrder(existing: List<Int>): Int? = existing.minOrNull()?.let {
        (it.toLong() - 1).coerceAtLeast(Int.MIN_VALUE.toLong()).toInt()
    }

    internal fun addIdeaTask(link: ThoughtEngine.TaskLink, text: String, nowMs: Long): Todo? {
        if (text.isBlank()) return null
        val saved = updateData { current ->
            // An explicit Dot link might arrive before its task. Never replace it or resurrect a tombstone.
            if (link.external || current.todos.any { it.id == link.id }) return@updateData current
            val task = Todo(
                id = link.id, text = text.trim(), createdAt = nowMs, hideable = true,
                planScope = PlanScope.DAY, planTarget = PlannerEngine.todayDayKey(nowMs),
                sortOrder = leadingOrder(current.activeTodos().filter { !it.done && it.parentId == null }.mapNotNull { it.sortOrder }),
            )
            current.copy(todos = listOf(task) + current.todos)
        }
        return saved.todos.firstOrNull { it.id == link.id && it.deletedAt == null }
    }

    fun addTodo(
        text: String,
        categoryId: String? = null,
        reminder: Reminder? = null,
        strongAlert: Boolean = false,
        pinned: Boolean = false,
        planScope: PlanScope? = null,
        planTarget: String? = null,
        parentId: String? = null,
        planId: String? = null,
        priority: String = DEFAULT_TODO_PRIORITY,
        nextStep: String = "",
        rewardPoints: Int = 0,
        hideable: Boolean? = null,
    ): Todo? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val now = System.currentTimeMillis()
        val resolvedReminder = reminder?.let { rem ->
            val next = rem.nextAt ?: ReminderCalculator.nextOccurrence(rem, now - 1)
            rem.copy(nextAt = next)
        }
        var created: Todo? = null
        updateData { current ->
            val resolvedParentId = parentId?.let { pid ->
                val p = current.activeTodos().firstOrNull { it.id == pid }
                p?.parentId ?: p?.id
            }
            val todo = Todo(
                id = UUID.randomUUID().toString(),
                text = trimmed,
                hideable = hideable ?: true.takeIf {
                    (planId != null && planId in personalPlanIds(current.plans)) ||
                        (resolvedParentId != null && resolvedParentId in personalTodoIds(current))
                },
                done = false,
                createdAt = now,
                doneAt = null,
                categoryId = categoryId,
                reminder = resolvedReminder,
                updatedAt = now,
                deletedAt = null,
                strongAlert = resolvedReminder != null && strongAlert,
                pinned = pinned,
                parentId = resolvedParentId,
                planScope = planScope,
                planTarget = if (planScope == PlanScope.BACKLOG) null else planTarget,
                planId = planId?.takeIf { it.isNotBlank() },
                rewardPoints = rewardPoints,
                sortOrder = if (resolvedReminder != null) null else leadingOrder(
                    current.activeTodos().filter { !it.done && it.parentId == resolvedParentId }.mapNotNull { it.sortOrder },
                ),
                priority = priority,
                nextStep = nextStep,
            )
            created = todo
            val nextTodos = if (resolvedParentId != null) {
                current.todos.map { existing ->
                    if (existing.id == resolvedParentId && existing.done) {
                        existing.copy(done = false, doneAt = null, updatedAt = monotonicTs(now, existing.effectiveTs()))
                    } else {
                        existing
                    }
                }
            } else {
                current.todos
            }
            current.copy(todos = listOf(todo) + nextTodos)
        }
        return created
    }

    fun addSubtask(
        parentId: String,
        text: String,
        planScope: PlanScope? = null,
        planTarget: String? = null,
        inheritParentPlan: Boolean = true,
    ): Todo? {
        val current = _data.value.activeTodos()
        val parent = current.firstOrNull { it.id == parentId } ?: return null
        val root = parent.parentId?.let { pid -> current.firstOrNull { it.id == pid } } ?: parent
        val shouldInherit = inheritParentPlan && root.planScope != PlanScope.DAY
        val scope = if (shouldInherit) root.planScope else planScope
        val target = if (shouldInherit) root.planTarget else planTarget
        return addTodo(
            text = text,
            categoryId = root.categoryId,
            reminder = null,
            strongAlert = false,
            pinned = false,
            planScope = scope,
            planTarget = target,
            parentId = root.id,
            planId = root.planId,
        )
    }

    private fun alignReminderForReschedule(todo: Todo, scope: PlanScope, target: String?, now: Long): Reminder? {
        val reminder = todo.reminder ?: return null
        if (todo.done) return reminder
        if (scope == PlanScope.BACKLOG) return null
        if (reminder.repeat.kind == RepeatKind.NONE && ReminderCalculator.isFiredOrOverdue(reminder, now)) return null
        if (scope == PlanScope.DAY && !target.isNullOrBlank()) {
            val nextAt = reminder.nextAt
            if (reminder.lastFiredAt == null && nextAt != null && nextAt > now &&
                PlannerEngine.localDayKeyOfMs(nextAt) == target
            ) return reminder
            return ReminderCalculator.reminderOnLocalDay(reminder, PlannerEngine.parseDayKey(target), now)
        }
        if (scope != PlanScope.DAY && ReminderCalculator.isPastCarryover(todo, now)) {
            val next = reminder.nextAt?.takeIf { it > now } ?: ReminderCalculator.nextOccurrence(reminder, now)
            return reminder.copy(nextAt = next, lastFiredAt = null)
        }
        return reminder
    }

    fun setTodoPlan(todoId: String, scope: PlanScope, target: String?, now: Long = System.currentTimeMillis()) {
        val finalTarget = if (scope == PlanScope.BACKLOG) null else target
        updateData { current ->
            current.copy(
                todos = current.todos.map { t ->
                    if (t.id == todoId && t.deletedAt == null) {
                        val updatedRem = alignReminderForReschedule(t, scope, finalTarget, now)
                        t.copy(planScope = scope, planTarget = finalTarget, reminder = updatedRem,
                            strongAlert = updatedRem != null && t.strongAlert, updatedAt = monotonicTs(now, t.effectiveTs()))
                    } else {
                        t
                    }
                },
            )
        }
    }

    fun batchSetPlan(todoIds: Set<String>, scope: PlanScope, target: String?): Int {
        if (todoIds.isEmpty()) return 0
        val now = System.currentTimeMillis()
        val finalTarget = if (scope == PlanScope.BACKLOG) null else target
        var count = 0
        updateData { current ->
            current.copy(
                todos = current.todos.map { t ->
                    if (t.deletedAt == null && t.id in todoIds) {
                        count++
                        val updatedRem = alignReminderForReschedule(t, scope, finalTarget, now)
                        t.copy(planScope = scope, planTarget = finalTarget, reminder = updatedRem,
                            strongAlert = updatedRem != null && t.strongAlert, updatedAt = monotonicTs(now, t.effectiveTs()))
                    } else {
                        t
                    }
                },
            )
        }
        return count
    }

    fun updateTodo(todo: Todo, nowMs: Long = System.currentTimeMillis()): Boolean =
        updateTodo(todo.id, nowMs) {
            todo.copy(planTarget = if (todo.planScope == PlanScope.BACKLOG) null else todo.planTarget)
        }

    internal fun updateTodo(todoId: String, nowMs: Long = System.currentTimeMillis(), edit: (Todo) -> Todo): Boolean {
        var saved = false
        updateData { current ->
            val index = current.todos.indexOfFirst { it.id == todoId && it.deletedAt == null }
            if (index < 0) return@updateData current
            val existing = current.todos[index]
            val draft = edit(existing)
            if (draft.deletedAt != null) return@updateData current
            saved = true
            val reminderChanged = draft.reminder?.date != existing.reminder?.date ||
                draft.reminder?.time != existing.reminder?.time ||
                (draft.reminder == null) != (existing.reminder == null)
            val relinked = existing.planId != draft.planId || existing.parentId != draft.parentId
            val normalized = draft.copy(
                hideable = if (existing.hideable == true || (relinked && existing.id in personalTodoIds(current)))
                    true else draft.hideable ?: existing.hideable,
                strongAlert = draft.reminder != null && draft.strongAlert,
                createdAt = existing.createdAt,
                updatedAt = existing.updatedAt,
                sortOrder = if (reminderChanged) null else draft.sortOrder,
            )
            if (normalized == existing) return@updateData current
            val todos = current.todos.toMutableList()
            todos[index] = normalized.copy(updatedAt = monotonicTs(nowMs, existing.effectiveTs()))
            current.copy(todos = todos)
        }
        return saved
    }

    /** Completes the current occurrence of a repeating todo or toggles its permanent done state. */
    fun toggleTodoDone(todoId: String, now: Long = System.currentTimeMillis()): TodoToggleResult? = toggleTodo(todoId, now, permanent = false)

    private fun toggleTodo(todoId: String, now: Long, permanent: Boolean): TodoToggleResult? {
        val (mutated, result) = synchronized(lock) {
            val current = _data.value
            val target = current.activeTodos().firstOrNull { it.id == todoId } ?: return null
            if (permanent && target.done) return null
            var advancedNext = if (target.done || permanent) null else target.reminder?.let {
                ReminderCalculator.nextOccurrenceAfterComplete(it, now)
            }
            var advancedTodo: Todo? = null
            var completedParent: Todo? = null
            var updatedTodos = current.todos
            if (advancedNext != null) {
                advancedTodo = target
                updatedTodos = completeRepeatingOccurrence(updatedTodos, target, advancedNext, now)
            } else {
                val reminder = target.reminder
                val finished = withDone(target, !target.done, now)
                val toggled = if (permanent && reminder != null && reminder.repeat.kind != RepeatKind.NONE) {
                    finished.copy(reminder = reminder.copy(nextAt = null, repeat = reminder.repeat.copy(kind = RepeatKind.NONE)))
                } else finished
                updatedTodos = updatedTodos.map { if (it.id == todoId) toggled else it }
                if (toggled.parentId == null && toggled.done) {
                    updatedTodos = updatedTodos.map { child ->
                        if (child.deletedAt == null && child.parentId == todoId && !child.done) {
                            withDone(child, true, now)
                        } else {
                            child
                        }
                    }
                } else if (toggled.parentId != null) {
                    val parent = current.activeTodos().firstOrNull { it.id == toggled.parentId }
                    if (parent != null) {
                        if (toggled.done && !parent.done && updatedTodos.none {
                                it.deletedAt == null && it.parentId == parent.id && !it.done
                            }) {
                            completedParent = parent
                            advancedNext = parent.reminder?.let { ReminderCalculator.nextOccurrenceAfterComplete(it, now) }
                            if (advancedNext != null) {
                                advancedTodo = parent
                                updatedTodos = completeRepeatingOccurrence(updatedTodos, parent, advancedNext, now, current.todos)
                            } else {
                                updatedTodos = updatedTodos.map { if (it.id == parent.id) withDone(parent, true, now) else it }
                            }
                        } else if (!toggled.done && parent.done) {
                            updatedTodos = updatedTodos.map { if (it.id == parent.id) withDone(parent, false, now) else it }
                        }
                    }
                }
            }

            val completedPlan = if (advancedNext == null && !target.done && target.planId != null) {
                current.activePlans().firstOrNull { it.id == target.planId && it.status == PlanStatus.ACTIVE }?.takeIf { plan ->
                    val linkedTop = updatedTodos.filter {
                        it.deletedAt == null && it.parentId == null && it.planId == plan.id
                    }
                    linkedTop.isNotEmpty() && linkedTop.all { it.done }
                }
            } else {
                null
            }
            val events = current.completions.toMutableList()
            for ((before, after) in current.todos.zip(updatedTodos)) {
                if (before == after) continue
                if (!before.done && (after.done || before.id == todoId || before == advancedTodo || before == completedParent)) {
                    events += com.self.phonetodo.model.Completion(before.id + ":" + after.updatedAt,before.id,before.text,now,
                        java.time.ZoneId.systemDefault().id,after.updatedAt)
                } else if (before.done && !after.done && target.done) {
                    val event = events.filter { it.todoId == before.id && it.revokedAt == null }.maxByOrNull { it.revision }
                    if (event != null) events[events.indexOf(event)] = event.copy(revokedAt = now)
                }
            }
            val nextData = current.copy(todos = updatedTodos, completions = events)
            val toggle = TodoToggleResult(
                previous = target,
                advancedNextAt = advancedNext,
                completedParent = completedParent,
                allLinkedTodosDonePlan = completedPlan,
                advancedTodo = advancedTodo,
                changes = current.todos.zip(updatedTodos).filter { (before, after) -> before != after },
            )
            commit(nextData)
            nextData to toggle
        }
        onDataMutated?.invoke(mutated, true)
        return result
    }

    private fun commit(next: TodoData) {
        store.write(next)
        _data.value = next
    }

    private fun withDone(todo: Todo, done: Boolean, now: Long): Todo {
        val reminder = todo.reminder?.let {
            when {
                done -> it.copy(lastFiredAt = null)
                it.nextAt == null && it.repeat.kind != RepeatKind.NONE ->
                    it.copy(nextAt = ReminderCalculator.nextOccurrence(it, now))
                else -> it
            }
        }
        return todo.copy(done = done, doneAt = if (done) now else null, reminder = reminder, updatedAt = monotonicTs(now, todo.effectiveTs()))
    }

    private fun completeRepeatingOccurrence(
        todos: List<Todo>,
        parent: Todo,
        nextAt: Long,
        now: Long,
        beforeToggle: List<Todo> = todos,
    ): List<Todo> {
        fun reopens(todo: Todo): Boolean = todo.deletedAt == null && todo.parentId == parent.id && todo.reminder == null
        val previousMax = beforeToggle.asSequence().zip(todos.asSequence())
            .filter { (before, after) -> before.id == parent.id || reopens(before) || before != after }
            .maxOf { (before, _) -> before.effectiveTs() }
        val at = monotonicTs(now, previousMax)
        val moveDay = parent.planScope == null || parent.planScope == PlanScope.DAY
        val advanced = parent.copy(
            done = false,
            doneAt = null,
            planScope = if (moveDay) PlanScope.DAY else parent.planScope,
            planTarget = if (moveDay) PlannerEngine.localDayKeyOfMs(nextAt) else parent.planTarget,
            reminder = requireNotNull(parent.reminder).copy(nextAt = nextAt, lastFiredAt = null),
            updatedAt = at,
        )
        return beforeToggle.zip(todos).map { (before, todo) ->
            when {
                todo.id == parent.id -> advanced
                !reopens(todo) -> if (before != todo) todo.copy(updatedAt = at) else todo
                todo.planScope == parent.planScope && todo.planTarget == parent.planTarget -> todo.copy(
                    done = false, doneAt = null, updatedAt = at,
                    planScope = advanced.planScope, planTarget = advanced.planTarget,
                )
                else -> todo.copy(done = false, doneAt = null, updatedAt = at)
            }
        }
    }

    fun undoTodoToggle(result: TodoToggleResult, now: Long = System.currentTimeMillis()): Boolean =
        undoTodoChanges(result.changes, now)

    internal fun undoTodoChange(result: TodoChangeResult, now: Long = System.currentTimeMillis()): Boolean =
        undoTodoChanges(result.changes, now)

    private fun undoTodoChanges(changed: List<Pair<Todo, Todo>>, now: Long): Boolean {
        val changes = changed.associateBy { (before, _) -> before.id }
        val mutated = synchronized(lock) {
            val current = _data.value
            val byId = current.todos.associateBy { it.id }
            if (changes.values.any { (_, after) -> byId[after.id] != after }) return false
            current.copy(completions = current.completions.map { event ->
                if (changes[event.todoId]?.second?.updatedAt == event.revision && event.revokedAt == null) event.copy(revokedAt = now) else event
            }, todos = current.todos.map { todo ->
                changes[todo.id]?.first?.copy(updatedAt = monotonicTs(now, todo.effectiveTs())) ?: todo
            }).also {
                commit(it)
            }
        }
        onDataMutated?.invoke(mutated, true)
        return true
    }

    /** Permanently marks a todo (including recurring todos) as done, ending future repeats. */
    internal fun finishTodoPermanently(todoId: String, now: Long = System.currentTimeMillis()): TodoChangeResult? =
        toggleTodo(todoId, now, permanent = true)?.let { result ->
            TodoChangeResult(result.previous, result.changes)
        }

    internal fun deleteTodo(todoId: String, now: Long = System.currentTimeMillis(), protectedIds: Set<String> = emptySet()): TodoChangeResult? =
        changeTodoWithUndo(todoId) { todo ->
            if (todo.deletedAt == null && todo.parentId == todoId && todo.id in protectedIds) {
                todo.copy(parentId = null, updatedAt = monotonicTs(now, todo.effectiveTs()))
            } else if (todo.deletedAt == null && (todo.id == todoId || todo.parentId == todoId)) {
                val at = monotonicTs(now, todo.effectiveTs())
                todo.copy(deletedAt = at, updatedAt = at)
            } else {
                todo
            }
        }

    private fun changeTodoWithUndo(todoId: String, transform: (Todo) -> Todo): TodoChangeResult? {
        val (mutated, result) = synchronized(lock) {
            val current = _data.value
            val target = current.todos.firstOrNull { it.id == todoId && it.deletedAt == null } ?: return null
            val todos = current.todos.map(transform)
            if (todos == current.todos) return null
            val nextData = current.copy(todos = todos)
            writeAtomic(nextData)
            _data.value = nextData
            nextData to TodoChangeResult(target, current.todos.zip(todos).filter { (before, after) -> before != after })
        }
        onDataMutated?.invoke(mutated, true)
        return result
    }

    // -------------------------------------------------------------------------
    // Habits CRUD & per-date check-in
    // -------------------------------------------------------------------------

    fun addHabit(
        name: String,
        frequencyKind: HabitFrequencyKind = HabitFrequencyKind.DAILY,
        weekdays: List<Int> = emptyList(),
        monthDays: List<Int> = emptyList(),
        weeklyTarget: Int = 3,
        section: String? = null,
        scopeKey: String? = null,
        reminderTime: String? = null,
        strongAlert: Boolean = false,
        color: String = "pine",
        rewardPoints: Int = 0,
    ): Habit? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        val now = System.currentTimeMillis()
        val habit = Habit(
            id = "hb_${UUID.randomUUID()}",
            name = trimmed,
            rewardPoints = rewardPoints,
            frequencyKind = frequencyKind,
            weekdays = if (frequencyKind == HabitFrequencyKind.WEEKDAYS) ReminderCalculator.normalizeWeekdays(weekdays) else emptyList(),
            monthDays = if (frequencyKind == HabitFrequencyKind.MONTHLY) PlannerEngine.normalizeMonthDays(monthDays) else emptyList(),
            weeklyTarget = weeklyTarget.coerceIn(1, 7),
            section = section,
            scopeKey = scopeKey,
            reminderTime = reminderTime?.takeIf { it.isNotBlank() },
            strongAlert = strongAlert,
            color = color.ifBlank { "pine" },
            completedDates = emptyList(),
            checkUpdatedAt = emptyMap(),
            archived = false,
            createdAt = now,
            updatedAt = now,
            deletedAt = null,
        )
        updateData { current ->
            current.copy(habits = current.habits + habit)
        }
        return habit
    }

    fun updateHabit(habit: Habit) {
        val now = System.currentTimeMillis()
        updateData { current ->
            current.copy(
                habits = current.habits.map { existing ->
                    if (existing.id == habit.id && existing.deletedAt == null) {
                        habit.copy(
                            name = habit.name.trim().ifEmpty { existing.name },
                            reminderTime = habit.reminderTime?.trim()?.takeIf { it.isNotEmpty() },
                            completedDates = existing.completedDates,
                            checkUpdatedAt = existing.checkUpdatedAt,
                            createdAt = existing.createdAt,
                            deletedAt = existing.deletedAt,
                            weekdays = if (habit.frequencyKind == HabitFrequencyKind.WEEKDAYS) {
                                ReminderCalculator.normalizeWeekdays(habit.weekdays)
                            } else {
                                emptyList()
                            },
                            monthDays = if (habit.frequencyKind == HabitFrequencyKind.MONTHLY) {
                                PlannerEngine.normalizeMonthDays(habit.monthDays)
                            } else {
                                emptyList()
                            },
                            weeklyTarget = habit.weeklyTarget.coerceIn(1, 7),
                            updatedAt = monotonicTs(now, existing.effectiveTs()),
                        )
                    } else {
                        existing
                    }
                },
            )
        }
    }

    fun toggleHabitCheck(habitId: String, dayKey: String, now: Long = System.currentTimeMillis(), allowAnyDay: Boolean = false): Boolean {
        val parsedDay = runCatching { LocalDate.parse(dayKey) }.getOrNull() ?: return false
        val (next, done) = synchronized(lock) {
            val current = _data.value
            val habit = current.activeHabits().firstOrNull { it.id == habitId } ?: return false
            val done = dayKey !in habit.completedDates
            if (done) {
                if (habit.archived) return false
                if (now >= REAL_EPOCH_THRESHOLD_MS) {
                    val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
                    if (parsedDay.isAfter(today)) return false
                }
                if (!allowAnyDay && !PlannerEngine.isHabitScheduledOnDay(habit, dayKey)) return false
            }
            val updated = habit.copy(
                completedDates = if (done) (habit.completedDates + dayKey).distinct().sorted() else habit.completedDates - dayKey,
                checkUpdatedAt = habit.checkUpdatedAt + (dayKey to monotonicTs(now, habit.checkUpdatedAt[dayKey] ?: 0L)),
            )
            val next = current.copy(habits = current.habits.map { if (it.id == habitId) updated else it })
            commit(next)
            next to done
        }
        onDataMutated?.invoke(next, true)
        return done
    }

    fun deleteHabit(habitId: String) {
        val now = System.currentTimeMillis()
        updateData { current ->
            current.copy(
                habits = current.habits.map { h ->
                    if (h.id == habitId && h.deletedAt == null) {
                        val at = monotonicTs(now, h.effectiveTs())
                        h.copy(deletedAt = at, updatedAt = at)
                    } else h
                },
            )
        }
    }

    // -------------------------------------------------------------------------
    // Memos (碎碎念) CRUD & single/batch tidy archiving
    // -------------------------------------------------------------------------

    fun addMemo(content: String): Memo? {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return null
        val now = System.currentTimeMillis()
        val memo = Memo(
            id = "mm_${UUID.randomUUID()}",
            content = trimmed,
            archived = false,
            archivedAt = null,
            createdAt = now,
            updatedAt = now,
            deletedAt = null,
        )
        updateData { current ->
            current.copy(memos = listOf(memo) + current.memos)
        }
        return memo
    }

    fun updateMemo(memoId: String, content: String, now: Long = System.currentTimeMillis()) {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) {
            deleteMemo(memoId)
            return
        }
        updateData { current ->
            val existing = current.memos.firstOrNull { it.id == memoId && it.deletedAt == null }
            if (existing == null || existing.content == trimmed) return@updateData current
            current.copy(
                memos = current.memos.map { m ->
                    if (m.id == memoId && m.deletedAt == null) m.copy(content = trimmed, contentAt = null, updatedAt = monotonicTs(now, m.effectiveTs())) else m
                },
            )
        }
    }

    private fun Memo.withArchiveState(archived: Boolean, now: Long) = copy(
        archived = archived, archivedAt = if (archived) now else null,
        contentAt = contentAt ?: updatedAt, updatedAt = monotonicTs(now, effectiveTs()),
    )

    /** Archives a single memo and advances memoLastTidiedAt (synced across devices). */
    fun archiveMemo(memoId: String, now: Long = System.currentTimeMillis(), expected: Memo? = null): Memo? {
        var previous: Memo? = null
        updateData { current ->
            val target = current.memos.firstOrNull { it.id == memoId && it.deletedAt == null && !it.archived }
                ?: return@updateData current
            if (expected != null && target != expected) return@updateData current
            previous = target
            current.copy(
                memos = current.memos.map { m ->
                    if (m.id == memoId) m.withArchiveState(true, now) else m
                },
                memoLastTidiedAt = maxOf(now, current.memoLastTidiedAt ?: 0L),
            )
        }
        return previous
    }

    fun unarchiveMemo(memoId: String) {
        val now = System.currentTimeMillis()
        updateData { current ->
            current.copy(
                memos = current.memos.map { m ->
                    if (m.id == memoId && m.deletedAt == null) {
                        m.withArchiveState(false, now)
                    } else {
                        m
                    }
                },
            )
        }
    }

    fun archiveAllActiveMemos(now: Long = System.currentTimeMillis()): Int {
        var count = 0
        updateData { current ->
            val updated = current.memos.map { m ->
                if (m.deletedAt == null && !m.archived) {
                    count++
                    m.withArchiveState(true, now)
                } else {
                    m
                }
            }
            if (count > 0) current.copy(memos = updated, memoLastTidiedAt = maxOf(now, current.memoLastTidiedAt ?: 0L))
            else current
        }
        return count
    }

    /** Converts a memo into a Backlog/planned Todo and archives the original memo. */
    fun convertMemoToTodo(
        memoId: String,
        scope: PlanScope = PlanScope.BACKLOG,
        target: String? = null,
    ): Todo? {
        val memo = _data.value.memos.firstOrNull { it.id == memoId && it.deletedAt == null } ?: return null
        val created = addTodo(
            text = memo.content,
            categoryId = null,
            reminder = null,
            strongAlert = false,
            pinned = false,
            planScope = scope,
            planTarget = target,
        )
        if (created != null && !memo.archived) {
            archiveMemo(memoId)
        }
        return created
    }

    fun deleteMemo(memoId: String): Memo? {
        var previous: Memo? = null
        val now = System.currentTimeMillis()
        updateData { current ->
            val target = current.memos.firstOrNull { it.id == memoId && it.deletedAt == null }
                ?: return@updateData current
            val at = monotonicTs(now, target.effectiveTs())
            previous = target
            current.copy(
                memos = current.memos.map { m ->
                    if (m.id == memoId) m.copy(deletedAt = at, updatedAt = at) else m
                },
            )
        }
        return previous
    }

    fun restoreMemo(snapshot: Memo) {
        val now = System.currentTimeMillis()
        updateData { current ->
            val previous = current.memos.firstOrNull { it.id == snapshot.id }
            val at = monotonicTs(now, maxOf(snapshot.effectiveTs(), previous?.effectiveTs() ?: 0L))
            val restored = snapshot.copy(deletedAt = null, updatedAt = at)
            current.copy(
                memos = if (previous != null) {
                    current.memos.map { if (it.id == snapshot.id) restored else it }
                } else {
                    listOf(restored) + current.memos
                },
            )
        }
    }

    fun clearArchivedMemos(): Int {
        val now = System.currentTimeMillis()
        var count = 0
        updateData { current ->
            val updated = current.memos.map { m ->
                if (m.deletedAt == null && m.archived) {
                    count++
                    val at = monotonicTs(now, m.effectiveTs())
                    m.copy(deletedAt = at, updatedAt = at)
                } else {
                    m
                }
            }
            if (count > 0) current.copy(memos = updated) else current
        }
        return count
    }

    fun advanceReminderAfterFired(todoId: String, firedAt: Long, nowMs: Long = System.currentTimeMillis()): Todo? {
        var fired: Todo? = null
        updateData { current ->
            current.copy(
                todos = current.todos.map { todo ->
                    if (todo.id != todoId || todo.deletedAt != null || todo.done) return@map todo
                    val rem = todo.reminder ?: return@map todo
                    if (rem.nextAt != firedAt) return@map todo
                    fired = todo
                    val next = if (rem.repeat.kind == RepeatKind.NONE) null
                    else ReminderCalculator.nextOccurrence(rem, maxOf(firedAt, nowMs))
                    todo.copy(reminder = rem.copy(nextAt = next, lastFiredAt = firedAt))
                },
            )
        }
        return fired
    }

    fun snoozeReminder(todoId: String, minutes: Long) {
        val now = System.currentTimeMillis()
        val snoozedAt = now + minutes * 60_000L
        updateData { current ->
            current.copy(
                todos = current.todos.map { todo ->
                    if (todo.id != todoId || todo.deletedAt != null || todo.done) return@map todo
                    val rem = todo.reminder ?: ReminderCalculator.quickReminderAfterMinutes(
                        minutes,
                        ReminderCalculator.systemTimeZone(),
                    )
                    val nextPlanTarget = if (todo.planScope == PlanScope.DAY) {
                        PlannerEngine.localDayKeyOfMs(snoozedAt)
                    } else {
                        todo.planTarget
                    }
                    todo.copy(
                        planTarget = nextPlanTarget,
                        reminder = rem.copy(nextAt = snoozedAt, lastFiredAt = null),
                        updatedAt = monotonicTs(now, todo.effectiveTs()),
                    )
                },
            )
        }
    }

    fun addCategory(name: String): Category? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        val now = System.currentTimeMillis()
        val cat = Category(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            collapsed = false,
            updatedAt = now,
            deletedAt = null,
        )
        updateData { current ->
            current.copy(categories = current.categories + cat)
        }
        return cat
    }

    fun renameCategory(categoryId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        val now = System.currentTimeMillis()
        updateData { current ->
            current.copy(
                categories = current.categories.map { c ->
                    if (c.id == categoryId && c.deletedAt == null) c.copy(name = trimmed, updatedAt = monotonicTs(now, c.effectiveTs())) else c
                },
            )
        }
    }

    fun toggleCategoryCollapsed(categoryId: String?) {
        updateData(triggerSync = false) { current ->
            if (categoryId == null) {
                current.copy(inboxCollapsed = !current.inboxCollapsed)
            } else {
                current.copy(
                    categories = current.categories.map { c ->
                        if (c.id == categoryId && c.deletedAt == null) c.copy(collapsed = !c.collapsed) else c
                    },
                )
            }
        }
    }

    fun deleteCategory(categoryId: String) {
        val now = System.currentTimeMillis()
        updateData { current ->
            if (current.categories.none { it.id == categoryId && it.deletedAt == null }) return@updateData current
            current.copy(
                categories = current.categories.map { c ->
                    if (c.id == categoryId && c.deletedAt == null) {
                        val at = monotonicTs(now, c.effectiveTs())
                        c.copy(deletedAt = at, updatedAt = at)
                    } else c
                },
                todos = current.todos.map { t ->
                    if (t.categoryId == categoryId && t.deletedAt == null) {
                        t.copy(categoryId = null, updatedAt = monotonicTs(now, t.effectiveTs()))
                    } else t
                },
            )
        }
    }

    fun topBannerTodos(maxCount: Int): List<Todo> {
        val now = System.currentTimeMillis()
        val active = _data.value.activeTodos().filter { !it.done }
        val focused = active.filter { ReminderCalculator.isTodayTodo(it, now) || it.pinned }
        return ReminderCalculator.sortPendingTodos(focused).take(maxCount.coerceAtLeast(1))
    }

    fun pendingCount(): Int = _data.value.activeTodos().count { !it.done }

    // -------------------------------------------------------------------------
    // Decoupled Personal Plans (v6): CRUD, milestones, linkage, stage focus & migration
    // -------------------------------------------------------------------------

    fun addPlan(
        title: String,
        note: String = "",
        status: PlanStatus = PlanStatus.ACTIVE,
        horizonType: PlanHorizonType = PlanHorizonType.OPEN,
        periodKey: String? = null,
        color: String = "pine",
        pinned: Boolean = false,
        rewardPoints: Int = 0,
        milestones: List<PlanMilestone> = emptyList(),
        parentId: String? = null,
        stage: String? = null,
        weight: String? = null,
        planGroup: String? = null,
        themeStage: String = "now",
    ): Plan? {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return null
        val now = System.currentTimeMillis()
        var created: Plan? = null
        updateData { current ->
            val resolvedParentId = parentId?.takeIf { id -> current.activePlans().any { it.id == id } }
            if (parentId != null && resolvedParentId == null) return@updateData current
            val group = when {
                resolvedParentId == null -> planGroup
                resolvedParentId in personalPlanIds(current.plans) -> "personal"
                else -> planGroup ?: current.plans.first { it.id == resolvedParentId }.planGroup
            }
            val period = stage?.planPeriod() ?: themeStage
            val siblings = planColumn(current.plans, period).filter { it.parentId == resolvedParentId }
            val sortOrder = leadingOrder(siblings.mapNotNull(Plan::sortOrder))
            val future = if (stage == null && weight == null && themeStage == "later") {
                PlanPlacement(resolvedParentId, sortOrder, updatedAt = now)
            } else null
            val plan = Plan(
                id = "pl_${UUID.randomUUID()}",
                title = trimmed,
                note = note.trim(),
                done = status == PlanStatus.COMPLETED,
                doneAt = if (status == PlanStatus.COMPLETED) now else null,
                parentId = resolvedParentId,
                status = status,
                horizonType = horizonType,
                periodKey = if (horizonType == PlanHorizonType.OPEN) null else periodKey?.takeIf { it.isNotBlank() },
                color = color.ifBlank { "pine" },
                pinned = pinned,
                manualProgress = null,
                milestones = milestones,
                stage = stage,
                planGroup = group,
                weight = weight,
                rewardPoints = rewardPoints,
                sortOrder = sortOrder,
                nowPlacement = future?.copy(active = false),
                laterPlacement = future,
                contentAt = future?.updatedAt,
                createdAt = now,
                updatedAt = now,
                deletedAt = null,
            )
            created = plan
            val nextPlans = if (resolvedParentId != null) {
                current.plans.map { existing ->
                    if (existing.id == resolvedParentId && existing.deletedAt == null && existing.isCompleted()) {
                        existing.copy(done = false, doneAt = null, status = PlanStatus.ACTIVE, updatedAt = monotonicTs(now, existing.effectiveTs()))
                    } else {
                        existing
                    }
                }
            } else {
                current.plans
            }
            current.copy(plans = listOf(plan) + nextPlans)
        }
        return created
    }

    fun addSubPlan(parentId: String, title: String): Plan? {
        val current = _data.value.activePlans()
        val parent = current.firstOrNull { it.id == parentId } ?: return null
        val root = parent.parentId?.let { pid -> current.firstOrNull { it.id == pid } } ?: parent
        return addPlan(
            title = title,
            note = "",
            status = PlanStatus.ACTIVE,
            horizonType = PlanHorizonType.OPEN,
            periodKey = null,
            color = root.color,
            pinned = false,
            parentId = root.id,
        )
    }

    fun togglePlanDone(planId: String, now: Long = System.currentTimeMillis()): PlanToggleResult? {
        val (nextData, result) = synchronized(lock) {
            val current = _data.value
            val change = togglePlan(current.plans, planId, now) ?: return null
            val next = current.copy(version = DATA_VERSION, plans = change.plans)
            commit(next)
            next to PlanToggleResult(previous = change.previous, autoCompletedParentTitle = change.parentTitle)
        }
        onDataMutated?.invoke(nextData, true)
        return result
    }

    /** Creates a top-level Plan along with any initial sub-plan titles atomically. */
    fun addPlanWithSubPlans(
        title: String,
        note: String = "",
        horizonType: PlanHorizonType = PlanHorizonType.OPEN,
        periodKey: String? = null,
        pinned: Boolean = false,
        subPlanTitles: List<String> = emptyList(),
    ): Plan? {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return null
        val now = System.currentTimeMillis()
        val parent = Plan(
            id = "pl_${UUID.randomUUID()}",
            title = trimmed,
            note = note.trim(),
            done = false,
            doneAt = null,
            parentId = null,
            status = PlanStatus.ACTIVE,
            horizonType = horizonType,
            periodKey = if (horizonType == PlanHorizonType.OPEN) null else periodKey?.takeIf { it.isNotBlank() },
            color = "pine",
            pinned = pinned,
            createdAt = now,
            updatedAt = now,
            deletedAt = null,
        )
        val cleanSubs = subPlanTitles.map { it.trim() }.filter { it.isNotEmpty() }.mapIndexed { idx, subTitle ->
            Plan(
                id = "pl_${UUID.randomUUID()}",
                title = subTitle,
                done = false,
                parentId = parent.id,
                status = PlanStatus.ACTIVE,
                createdAt = now + idx + 1L,
                updatedAt = now,
            )
        }
        updateData { current ->
            current.copy(plans = listOf(parent) + cleanSubs + current.plans)
        }
        return parent
    }

    /** Explicit next steps never claim existing tasks or create reminders. Keep legacy callers compatible. */
    fun sendPlanToTodayTodo(
        planId: String,
        todayKey: String,
        timeZone: String = ReminderCalculator.systemTimeZone(),
        nowMs: Long = System.currentTimeMillis(),
        nextStep: String? = null,
    ): SendPlanToTodoResult {
        val reminder = if (nextStep == null) ReminderCalculator.planToTodoDefaultReminder(timeZone, nowMs) else null
        var reused = false
        val (mutated, created) = synchronized(lock) {
            val current = _data.value
            val plan = current.plans.firstOrNull { it.id == planId && it.deletedAt == null }
                ?: return SendPlanToTodoResult(todo = null)
            val title = (nextStep ?: plan.title).trim()
            if (title.isEmpty()) return SendPlanToTodoResult(todo = null)
            if (nextStep != null) {
                if (plan.isCompleted() || plan.status == PlanStatus.ARCHIVED || title != plan.nextAction) {
                    return SendPlanToTodoResult(todo = null)
                }
                val match = current.todos.matchingPlanStep(planId, title, todayKey, plan.readings.latestReading()?.links.orEmpty())
                if (match != null) return SendPlanToTodoResult(todo = match, alreadyExists = true)
            }
            // Matching titles can only reuse a task with the same visibility.
            val privatePlans = personalPlanIds(current.plans)
            val hidden = personalTodoIds(current, privatePlans)
            val personal = planId in privatePlans
            val existing = if (nextStep != null) null else current.todos.firstOrNull { todo ->
                todo.deletedAt == null && !todo.done && (todo.id in hidden) == personal &&
                    todo.text.trim().equals(title, ignoreCase = true) &&
                    PlannerEngine.scheduledDay(todo)?.let { it <= todayKey } == true
            }
            reused = existing != null
            if (existing?.planId != null) return SendPlanToTodoResult(todo = existing, alreadyExists = true)
            val todo = existing?.copy(planId = plan.id, updatedAt = monotonicTs(nowMs, existing.effectiveTs())) ?: Todo(
                id = UUID.randomUUID().toString(), text = title, createdAt = nowMs, planId = plan.id, hideable = true.takeIf { personal },
                reminder = reminder, planScope = PlanScope.DAY, planTarget = todayKey,
                sortOrder = null,
            )
            val next = current.copy(todos = if (existing == null) listOf(todo) + current.todos else current.todos.map { if (it.id == todo.id) todo else it })
            writeAtomic(next)
            _data.value = next
            next to todo
        }
        onDataMutated?.invoke(mutated, true)
        return SendPlanToTodoResult(todo = created, alreadyExists = reused, reminderSummary = reminder?.let { ReminderCalculator.summary(it) })
    }

    fun movePlan(move: PlanMove): PlanMoveUndo? {
        var undo: PlanMoveUndo? = null
        updateData { current ->
            val prepared = preparePlanMove(current.plans, move) ?: return@updateData current
            val plans = applyPlanMove(current.plans, prepared) ?: return@updateData current
            undo = prepared
            current.copy(plans = plans)
        }
        return undo
    }

    fun undoPlanMove(undo: PlanMoveUndo): Boolean {
        var applied = false
        updateData { current ->
            val plans = applyPlanMove(current.plans, undo, reverse = true) ?: return@updateData current
            applied = true
            current.copy(plans = plans)
        }
        return applied
    }

    fun updateReading(id: String, expected: Long, reading: ReadingRevision): Boolean {
        var saved = false
        updateData { cur ->
            val plan = cur.plans.firstOrNull { it.id == id && it.deletedAt == null } ?: return@updateData cur
            if (plan.readingVersion != expected) return@updateData cur
            val revisions = plan.readings.appendReading(expected, reading) ?: return@updateData cur
            saved = true
            cur.copy(plans = cur.plans.map { if (it.id == id) plan.copy(readings = revisions) else it })
        }
        return saved
    }

    fun updatePlan(plan: Plan) = updatePlan(plan.id) { current ->
        plan.copy(
            title = plan.title.trim().ifEmpty { current.title },
            note = plan.note.trim(),
            periodKey = if (plan.horizonType == PlanHorizonType.OPEN) null else plan.periodKey?.takeIf { it.isNotBlank() },
            color = plan.color.ifBlank { "pine" },
            manualProgress = plan.manualProgress?.coerceIn(0, 100),
        )
    }

    internal fun updatePlan(planId: String, edit: (Plan) -> Plan) {
        val now = System.currentTimeMillis()
        updateData { current ->
            val byId = current.activePlans().associateBy { it.id }
            fun createsCycle(targetId: String, candidateParentId: String?): Boolean {
                var cur = candidateParentId
                val seen = mutableSetOf<String>()
                while (cur != null && seen.add(cur)) {
                    if (cur == targetId) return true
                    cur = byId[cur]?.parentId
                }
                return false
            }
            current.copy(
                plans = current.plans.map { existing ->
                    if (existing.id == planId && existing.deletedAt == null) {
                        val edited = edit(existing)
                        val changedParent = edited.parentId != existing.parentId
                        val personal = if (changedParent) personalPlanIds(current.plans) else emptySet()
                        val personalAfter = if (edited.planGroup != existing.planGroup && edited.planGroup != null) {
                            edited.planGroup == "personal"
                        } else existing.id in personal
                        val safeParentId = if (changedParent && edited.parentId != null &&
                            (edited.parentId !in byId || (edited.parentId in personal && !personalAfter) ||
                                createsCycle(existing.id, edited.parentId))
                        ) existing.parentId else edited.parentId
                        val normalized = edited.copy(
                            parentId = safeParentId,
                            planGroup = if (safeParentId != existing.parentId && personalAfter) "personal"
                                else edited.planGroup ?: existing.planGroup,
                            nowPlacement = existing.nowPlacement, laterPlacement = existing.laterPlacement,
                            movedAt = existing.movedAt, contentAt = existing.contentAt,
                            readings = existing.readings,
                            createdAt = existing.createdAt, updatedAt = existing.updatedAt, deletedAt = null,
                        )
                        if (normalized == existing) return@map existing
                        val at = monotonicTs(now, existing.effectiveTs())
                        val moved = normalized.parentId != existing.parentId || normalized.stage != existing.stage ||
                            normalized.sortOrder != existing.sortOrder
                        if (!moved) return@map normalized.copy(updatedAt = at)
                        val contentChanged = normalized.copy(
                            parentId = existing.parentId, stage = existing.stage, sortOrder = existing.sortOrder,
                            planGroup = if (existing.planGroup == null && edited.planGroup == null) null else normalized.planGroup,
                        ) != existing
                        normalized.copy(
                            updatedAt = at, movedAt = at, contentAt = if (contentChanged) at else existing.contentTs(),
                        )
                    } else {
                        existing
                    }
                },
            )
        }
    }

    internal fun movePlanUp(id: String, siblings: List<String>, now: Long = System.currentTimeMillis()) {
        val index = siblings.indexOf(id)
        if (index < 1) return
        updateData { current ->
            val plans = current.plans
            val row = plans.firstOrNull { it.id == id } ?: return@updateData current
            val period = row.stage?.planPeriod() ?: "now"
            val parent = planColumn(plans, period).firstOrNull { it.id == id }?.parentId
            val move = PlanMove(id, period, period, parentId = parent, beforeId = siblings[index - 1])
            val undo = preparePlanMove(plans, move) ?: return@updateData current
            current.copy(plans = applyPlanMove(plans, undo, now = now) ?: return@updateData current)
        }
    }

    fun setPlanStatus(planId: String, status: PlanStatus) {
        val now = System.currentTimeMillis()
        updateData { current ->
            current.copy(
                plans = current.plans.map { p ->
                    if (p.id == planId && p.deletedAt == null) p.copy(status = status, updatedAt = monotonicTs(now, p.effectiveTs())) else p
                },
            )
        }
    }

    fun setPlanNote(planId: String, note: String) {
        val now = System.currentTimeMillis()
        updateData { current ->
            current.copy(
                plans = current.plans.map { p ->
                    if (p.id == planId && p.deletedAt == null) p.copy(note = note.trim(), updatedAt = monotonicTs(now, p.effectiveTs())) else p
                },
            )
        }
    }

    fun setPlanManualProgress(planId: String, progress: Int) {
        val clamped = progress.coerceIn(0, 100)
        val now = System.currentTimeMillis()
        updateData { current ->
            current.copy(
                plans = current.plans.map { p ->
                    if (p.id == planId && p.deletedAt == null) p.copy(manualProgress = clamped, updatedAt = monotonicTs(now, p.effectiveTs())) else p
                },
            )
        }
    }

    fun addPlanMilestone(planId: String, title: String): PlanMilestone? {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return null
        val ms = PlanMilestone(id = "ms_${UUID.randomUUID()}", title = trimmed, done = false)
        val now = System.currentTimeMillis()
        updateData { current ->
            current.copy(
                plans = current.plans.map { p ->
                    if (p.id == planId && p.deletedAt == null) {
                        p.copy(milestones = p.milestones + ms, updatedAt = monotonicTs(now, p.effectiveTs()))
                    } else {
                        p
                    }
                },
            )
        }
        return ms
    }

    fun togglePlanMilestone(planId: String, milestoneId: String) {
        val now = System.currentTimeMillis()
        updateData { current ->
            current.copy(
                plans = current.plans.map { p ->
                    if (p.id == planId && p.deletedAt == null) {
                        p.copy(
                            milestones = p.milestones.map { m ->
                                if (m.id == milestoneId) m.copy(done = !m.done) else m
                            },
                            updatedAt = monotonicTs(now, p.effectiveTs()),
                        )
                    } else {
                        p
                    }
                },
            )
        }
    }

    fun deletePlanMilestone(planId: String, milestoneId: String) {
        val now = System.currentTimeMillis()
        updateData { current ->
            current.copy(
                plans = current.plans.map { p ->
                    if (p.id == planId && p.deletedAt == null) {
                        p.copy(
                            milestones = p.milestones.filterNot { it.id == milestoneId },
                            updatedAt = monotonicTs(now, p.effectiveTs()),
                        )
                    } else {
                        p
                    }
                },
            )
        }
    }

    fun updatePeriodFocus(stage: String, text: String) {
        val now = System.currentTimeMillis()
        val trimmed = text.trim()
        updateData { current ->
            val prev = current.stageFocus
            val nextFocus = if (stage == "now") {
                prev.copy(text = trimmed, updatedAt = monotonicTs(now, prev.updatedAt))
            } else {
                val prefix = "$stage:"
                val others = prev.guardrails.filterNot { it.startsWith(prefix) }
                val nextGuardrails = if (trimmed.isNotEmpty()) others + (prefix + trimmed) else others
                prev.copy(guardrails = nextGuardrails, updatedAt = monotonicTs(now, prev.updatedAt))
            }
            current.copy(stageFocus = nextFocus)
        }
    }

    fun deletePlan(planId: String, protectedIds: Set<String> = emptySet(), preserveChildren: Boolean = false): Plan? {
        var previous: Plan? = null
        val now = System.currentTimeMillis()
        updateData { current ->
            val target = current.activePlans().firstOrNull { it.id == planId } ?: return@updateData current
            if (planId in protectedIds) return@updateData current
            val personal = personalPlanIds(current.plans)
            previous = target
            val toDelete = if (preserveChildren) setOf(planId) else {
                // Deletion follows original links, not the current column's projected parents.
                val children = current.plans.asSequence().filter {
                    it.deletedAt == null && it.id !in protectedIds && (it.id in personal) == (planId in personal)
                }.groupBy(Plan::parentId, Plan::id)
                descendantIds(setOf(planId)) { children[it].orEmpty() }
            }
            current.copy(
                plans = current.plans.map { p ->
                    if (p.id in toDelete) {
                        val at = monotonicTs(now, p.effectiveTs())
                        p.copy(deletedAt = at, updatedAt = at)
                    } else if (p.deletedAt == null && (p.parentId in toDelete ||
                            p.nowPlacement?.parentId in toDelete || p.laterPlacement?.parentId in toDelete)
                    ) {
                        p.promotePastDeletedTheme(target, toDelete, personal, now)
                    } else {
                        p
                    }
                },
            )
        }
        return previous
    }

    private fun Plan.promotePastDeletedTheme(
        target: Plan, removed: Set<String>, personal: Set<String>, now: Long,
    ): Plan {
        val at = monotonicTs(now, effectiveTs())
        fun parent(placement: PlanPlacement?): String? {
            val ancestor = if (placement == null) target.parentId else placement.parentId
            return ancestor?.takeIf { it != id && it !in removed && (it in personal) == (id in personal) }
        }
        val group = if (id in personal) "personal" else planGroup
        if (stage != null) {
            val targetSlot = if (stage == "now") target.nowPlacement else target.laterPlacement
            return copy(parentId = parent(targetSlot), planGroup = group, movedAt = at, contentAt = contentTs(), updatedAt = at)
        }
        val legacyParent = if (parentId in removed) parent(null) else parentId
        fun promote(slot: PlanPlacement?, targetSlot: PlanPlacement?, active: Boolean): PlanPlacement? {
            if ((if (slot == null) parentId else slot.parentId) !in removed) return slot
            val promoted = parent(targetSlot)
            if (slot == null && promoted == legacyParent) return null
            return PlanPlacement(promoted, if (slot == null) sortOrder else slot.sortOrder, slot?.active ?: active, at)
        }
        return copy(
            parentId = legacyParent, planGroup = group, updatedAt = at,
            nowPlacement = promote(nowPlacement, target.nowPlacement, true),
            laterPlacement = promote(laterPlacement, target.laterPlacement, false),
            contentAt = if (legacyParent != parentId) at else contentTs(),
        )
    }

    fun restorePlan(snapshot: Plan) {
        val now = System.currentTimeMillis()
        updateData { current ->
            val previous = current.plans.firstOrNull { it.id == snapshot.id }
            val at = monotonicTs(now, maxOf(snapshot.effectiveTs(), previous?.effectiveTs() ?: 0L))
            val restored = snapshot.copy(deletedAt = null, updatedAt = at,
                readings = mergeReadings(snapshot.readings + previous?.readings.orEmpty()))
            current.copy(
                plans = if (previous != null) {
                    current.plans.map {
                        when {
                            it.id == snapshot.id -> restored
                            it.parentId == snapshot.id && it.deletedAt != null -> it.copy(deletedAt = null, updatedAt = monotonicTs(now, it.effectiveTs()))
                            else -> it
                        }
                    }
                } else {
                    listOf(restored) + current.plans
                },
            )
        }
    }

    fun linkTodoToPlan(todoId: String, planId: String?) {
        batchLinkTodosToPlan(setOf(todoId), planId)
    }

    fun batchLinkTodosToPlan(todoIds: Set<String>, planId: String?): Int {
        if (todoIds.isEmpty()) return 0
        val now = System.currentTimeMillis()
        val resolved = planId?.takeIf { it.isNotBlank() }
        var count = 0
        updateData { current ->
            val hidden = personalTodoIds(current)
            current.copy(
                todos = current.todos.map { t ->
                    if (t.deletedAt == null && (t.id in todoIds || t.parentId in todoIds)) {
                        if (t.id in todoIds) count++
                        t.copy(
                            planId = resolved,
                            hideable = if (t.planId != resolved && t.id in hidden) true else t.hideable,
                            updatedAt = monotonicTs(now, t.effectiveTs()),
                        )
                    } else {
                        t
                    }
                },
            )
        }
        return count
    }

    fun linkHabitToPlan(habitId: String, planId: String?) {
        val now = System.currentTimeMillis()
        val resolved = planId?.takeIf { it.isNotBlank() }
        updateData { current ->
            current.copy(
                habits = current.habits.map { h ->
                    if (h.deletedAt == null && h.id == habitId) {
                        h.copy(planId = resolved, updatedAt = monotonicTs(now, h.effectiveTs()))
                    } else {
                        h
                    }
                },
            )
        }
    }

    fun updateStageFocus(text: String) {
        val now = System.currentTimeMillis()
        updateData { current ->
            val clean = text.trim()
            if (clean == current.stageFocus.text) current
            else current.copy(stageFocus = current.stageFocus.copy(
                text = clean,
                updatedAt = monotonicTs(now, current.stageFocus.updatedAt),
            ))
        }
    }

    /** Promotes a memo into a new personal Plan and archives the memo. */
    fun convertMemoToPlan(memoId: String): Plan? {
        val memo = _data.value.memos.firstOrNull { it.id == memoId && it.deletedAt == null } ?: return null
        val lines = memo.content.trim().lines().filter { it.isNotBlank() }
        val title = lines.firstOrNull()?.take(40) ?: memo.content.trim().take(40)
        val note = if (lines.size > 1) lines.drop(1).joinToString("\n") else ""
        val created = addPlan(title = title, note = note, status = PlanStatus.ACTIVE)
        if (created != null && !memo.archived) {
            archiveMemo(memoId)
        }
        return created
    }

    /** Appends a memo's content into an existing Plan's note and archives the memo. */
    fun appendMemoToPlanNote(memoId: String, planId: String): Boolean {
        val data = _data.value
        val memo = data.memos.firstOrNull { it.id == memoId && it.deletedAt == null } ?: return false
        val plan = data.activePlans().firstOrNull { it.id == planId } ?: return false
        val nextNote = if (plan.note.isBlank()) memo.content.trim() else "${plan.note.trim()}\n• ${memo.content.trim()}"
        setPlanNote(planId, nextNote)
        if (!memo.archived) {
            archiveMemo(memoId)
        }
        return true
    }

    /**
     * Migrates a legacy Week/Month todo (and its subtasks, if any) into a Plan + sub-plans.
     */
    fun migrateLegacyTodoToPlan(todoId: String): Plan? {
        val snapshot = _data.value
        val legacy = snapshot.activeTodos().firstOrNull { it.id == todoId && it.parentId == null } ?: return null
        val legacySubs = snapshot.activeTodos().filter { it.parentId == legacy.id }
        val horizon = if (legacy.planScope == PlanScope.MONTH && !legacy.planTarget.isNullOrBlank()) {
            PlanHorizonType.MONTH
        } else {
            PlanHorizonType.OPEN
        }
        val periodKey = if (horizon == PlanHorizonType.MONTH) legacy.planTarget else null
        val privateIds = personalTodoIds(snapshot)
        val created = addPlan(
            title = legacy.text, planGroup = "personal".takeIf { legacy.id in privateIds },
            status = PlanStatus.ACTIVE,
            horizonType = horizon,
            periodKey = periodKey,
            pinned = legacy.pinned,
        ) ?: return null

        val now = System.currentTimeMillis()
        val migratedSubPlans = legacySubs.map { sub ->
            Plan(
                id = "pl_${UUID.randomUUID()}",
                title = sub.text, planGroup = "personal".takeIf { sub.id in privateIds },
                done = sub.done,
                doneAt = sub.doneAt,
                parentId = created.id,
                status = if (sub.done) PlanStatus.COMPLETED else PlanStatus.ACTIVE,
                createdAt = sub.createdAt,
                updatedAt = now,
            )
        }
        updateData { current ->
            current.copy(
                plans = migratedSubPlans + current.plans,
                todos = current.todos.map { t ->
                    if (t.id == legacy.id || (t.deletedAt == null && t.parentId == legacy.id)) {
                        val at = monotonicTs(now, t.effectiveTs())
                        t.copy(deletedAt = at, updatedAt = at)
                    } else {
                        t
                    }
                },
            )
        }
        return created
    }

    /** Converts legacy Week/Month todos into normal unscheduled Backlog todos. */
    fun clearLegacyWeekMonthScopes(todoIds: Set<String>): Int {
        if (todoIds.isEmpty()) return 0
        val now = System.currentTimeMillis()
        var count = 0
        updateData { current ->
            current.copy(
                todos = current.todos.map { t ->
                    if (t.deletedAt == null && t.id in todoIds && (t.planScope == PlanScope.WEEK || t.planScope == PlanScope.MONTH)) {
                        count++
                        t.copy(planScope = PlanScope.BACKLOG, planTarget = null, updatedAt = monotonicTs(now, t.effectiveTs()))
                    } else {
                        t
                    }
                },
            )
        }
        return count
    }

    companion object {
        private const val REAL_EPOCH_THRESHOLD_MS = 946_684_800_000L // 2000-01-01T00:00:00Z
    }
}
