@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.self.phonetodo.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

const val DATA_VERSION = 6
internal const val DEFAULT_TODO_PRIORITY = "p2"
internal val TODO_PRIORITIES = listOf("p0", "p1", DEFAULT_TODO_PRIORITY, "p3")

@Serializable
data class Memo(
    val id: String,
    val content: String,
    val archived: Boolean = false,
    val archivedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val deletedAt: Long? = null,
    val contentAt: Long? = null,
)

@Serializable
enum class PlanScope {
    @SerialName("backlog") BACKLOG,
    @SerialName("day") DAY,
    @SerialName("week") WEEK,
    @SerialName("month") MONTH,
}

@Serializable
enum class PlanStatus {
    @SerialName("idea") IDEA,
    @SerialName("active") ACTIVE,
    @SerialName("completed") COMPLETED,
    @SerialName("archived") ARCHIVED,
}

@Serializable
enum class PlanHorizonType {
    @SerialName("open") OPEN,
    @SerialName("month") MONTH,
    @SerialName("quarter") QUARTER,
    @SerialName("year") YEAR,
    @SerialName("custom") CUSTOM,
}

@Serializable
data class PlanMilestone(
    val id: String,
    val title: String,
    val done: Boolean = false,
)

/** A theme can occupy a different path and sibling order in each period. */
@Serializable
data class PlanPlacement(
    val parentId: String? = null,
    val sortOrder: Int? = null,
    val active: Boolean = true,
    val updatedAt: Long,
)

@Serializable
data class Plan(
    val id: String,
    val title: String,
    val note: String = "",
    val done: Boolean = false,
    val doneAt: Long? = null,
    /** Item location, or the legacy path and group inheritance for a theme. */
    val parentId: String? = null,
    val status: PlanStatus = PlanStatus.ACTIVE,
    val horizonType: PlanHorizonType = PlanHorizonType.OPEN,
    /** Period/target marker: "YYYY-MM" (MONTH), "YYYY-Q1".."YYYY-Q4" (QUARTER), "YYYY" (YEAR), "YYYY-MM-DD" (CUSTOM), null (OPEN) */
    val periodKey: String? = null,
    val color: String = "pine",
    val pinned: Boolean = false,
    /** Legacy v1.2.0 fields retained with defaults for wire compatibility */
    val manualProgress: Int? = null,
    val milestones: List<PlanMilestone> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val deletedAt: Long? = null,
    val stage: String? = null,
    val weight: String? = null,
    val rewardPoints: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val sortOrder: Int? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val planGroup: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val nowPlacement: PlanPlacement? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val laterPlacement: PlanPlacement? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val movedAt: Long? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val contentAt: Long? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val readings: List<ReadingRevision> = emptyList(),
) {
    init {
        require(planGroup == null || planGroup == "company" || planGroup == "personal")
        require(stage == null || stage == "now" || stage == "next" || stage == "later")
        require(weight == null || weight == "primary" || weight == "secondary" || weight == "maintenance")
    }

    fun isCompleted(): Boolean = done || status == PlanStatus.COMPLETED
}

/** Lightweight stage focus banner shown at the top of the Plans screen. */
@Serializable
data class StageFocus(
    val text: String = "",
    val updatedAt: Long = 0L,
    val guardrails: List<String> = emptyList(),
)

@Serializable
enum class HabitFrequencyKind {
    @SerialName("daily") DAILY,
    @SerialName("weekdays") WEEKDAYS,
    @SerialName("weeklyCount") WEEKLY_COUNT,
    @SerialName("monthly") MONTHLY,
}

@Serializable
data class Habit(
    val id: String,
    val name: String,
    val frequencyKind: HabitFrequencyKind = HabitFrequencyKind.DAILY,
    /** 0 = Sunday, 1 = Monday ... 6 = Saturday */
    val weekdays: List<Int> = emptyList(),
    /** 1..31 for day of month, or -1 for last day of month (when frequencyKind == MONTHLY) */
    val monthDays: List<Int> = emptyList(),
    /** Target count per week (1..7) when frequencyKind == WEEKLY_COUNT */
    val weeklyTarget: Int = 3,
    /** Plan rhythm bucket: "habit" | "week" | "month" (null = infer from frequencyKind) */
    val section: String? = null,
    /** One-shot period key ("YYYY-Www" or "YYYY-MM"), or null for repeating */
    val scopeKey: String? = null,
    /** Optional daily/periodic reminder time "HH:MM" */
    val reminderTime: String? = null,
    val strongAlert: Boolean = false,
    val color: String = "pine",
    /** Sorted unique "YYYY-MM-DD" dates when completed */
    val completedDates: List<String> = emptyList(),
    /** Per-date last mutation timestamp for conflict-free cross-device check-in merge */
    val checkUpdatedAt: Map<String, Long> = emptyMap(),
    val rewardPoints: Int = 0,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val sortOrder: Int? = null,
    val archived: Boolean = false,
    /** Optional link to a personal Plan (v6; ignored safely by DeskTodo v5) */
    val planId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val deletedAt: Long? = null,
)

@Serializable
enum class RepeatKind {
    @SerialName("none") NONE,
    @SerialName("daily") DAILY,
    @SerialName("weekly") WEEKLY,
    @SerialName("monthly") MONTHLY,
    @SerialName("yearly") YEARLY,
}

@Serializable
data class Repeat(
    val kind: RepeatKind = RepeatKind.NONE,
    val interval: Int = 1,
    /** 0 = Sunday, 1 = Monday ... 6 = Saturday (matches DeskTodo exactly) */
    val weekdays: List<Int> = emptyList(),
)

@Serializable
data class Reminder(
    /** "YYYY-MM-DD" in [timeZone] */
    val date: String,
    /** "HH:MM" in [timeZone] */
    val time: String,
    /** IANA timezone ID, e.g. "Asia/Shanghai" */
    val timeZone: String = "Asia/Shanghai",
    val repeat: Repeat = Repeat(),
    /** Next trigger time in Unix epoch millis; null if one-time reminder already fired */
    val nextAt: Long? = null,
    /** Set when a reminder fires so the todo stays in place with a red timestamp until checked off */
    val lastFiredAt: Long? = null,
)

@Serializable
data class Category(
    val id: String,
    val name: String,
    val collapsed: Boolean = false,
    val updatedAt: Long = 0L,
    val deletedAt: Long? = null,
)

@Serializable
data class Todo(
    val id: String,
    val text: String,
    val done: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val doneAt: Long? = null,
    val categoryId: String? = null,
    val reminder: Reminder? = null,
    val updatedAt: Long = createdAt,
    val deletedAt: Long? = null,
    /** Mobile strong full-screen alarm toggle; preserved harmlessly by DeskTodo */
    val strongAlert: Boolean = false,
    /** Pin to top of unlock banner & list */
    val pinned: Boolean = false,
    /** Parent todo ID for 2-level subtasks (null = top-level task) */
    val parentId: String? = null,
    /** Execution date scope kept wire-compatible with DeskTodo v5: DAY ("YYYY-MM-DD") or BACKLOG (unscheduled) */
    val planScope: PlanScope? = null,
    /** Execution date "YYYY-MM-DD" when planScope == DAY, null when BACKLOG */
    val planTarget: String? = null,
    /** Optional link to a personal Plan (v6; decoupled from execution date & safely preserved across v5 sync) */
    val planId: String? = null,
    val priority: String = DEFAULT_TODO_PRIORITY,
    val energy: String? = null,
    val timeSlot: String? = null,
    val nextStep: String = "",
    @Serializable(with = TodoFocusOrderSerializer::class)
    val focusOrder: Int? = null,
    val bucket: String? = null,
    val rewardPoints: Int = 0,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val sortOrder: Int? = null,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val hideable: Boolean? = null,
) {
    init {
        require(priority in TODO_PRIORITIES)
        require(energy == null || energy == "deep" || energy == "steady" || energy == "quick")
        require(timeSlot == null || timeSlot == "morning" || timeSlot == "afternoon" || timeSlot == "evening" || timeSlot == "any")
        require(focusOrder == null || focusOrder in 1..3)
        require(bucket == null || bucket == "active" || bucket == "radar")
    }
}

private object TodoFocusOrderSerializer : NullableIntegralIntSerializer() {
    override fun normalize(value: Long): Int {
        require(value in 1L..3L)
        return value.toInt()
    }
}

@Serializable
data class Completion(val id: String, val todoId: String, val text: String, val time: Long,
    val zone: String, val revision: Long, val revokedAt: Long? = null)

@Serializable
data class TodoData(
    val version: Int = DATA_VERSION,
    val categories: List<Category> = emptyList(),
    val inboxCollapsed: Boolean = false,
    val todos: List<Todo> = emptyList(),
    val completions: List<Completion> = emptyList(),
    val habits: List<Habit> = emptyList(),
    val memos: List<Memo> = emptyList(),
    val memoLastTidiedAt: Long? = null,
    val plans: List<Plan> = emptyList(),
    val stageFocus: StageFocus = StageFocus(),
) {
    fun activeCategories(): List<Category> = categories.filter { it.deletedAt == null }
    fun activeTodos(): List<Todo> = todos.filter { it.deletedAt == null }
    fun activeHabits(): List<Habit> = habits.filter { it.deletedAt == null }
    fun activeMemos(): List<Memo> = memos.filter { it.deletedAt == null && !it.archived }
    fun archivedMemos(): List<Memo> = memos.filter { it.deletedAt == null && it.archived }
    fun activePlans(): List<Plan> = plans.filter { it.deletedAt == null }
}
