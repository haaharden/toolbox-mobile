package com.self.toolbox

import java.security.SecureRandom
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.*

internal data class CompletedTodoInfo(
    val id: String,
    val text: String,
    val recurring: Boolean,
    val nextDay: LocalDate?,
    val time: String?,
)

internal data class CompletionOutcome(
    val state: JsonObject,
    val completed: List<CompletedTodoInfo>,
)

private val hexRandom = SecureRandom()

internal fun randomHexId(): String {
    val bytes = ByteArray(16)
    hexRandom.nextBytes(bytes)
    return bytes.joinToString("") { "%02x".format(it) }
}

internal fun advanceRecurrence(day: LocalDate, cycle: JsonObject, from: LocalDate): LocalDate? = runCatching {
    val anchor = LocalDate.parse(cycle.getValue("anchor").jsonPrimitive.content)
    val interval = cycle.getValue("interval").jsonPrimitive.long.also { require(it in 1..999) }
    val kind = cycle.getValue("kind").jsonPrimitive.content
    val weekdays = cycle["weekdays"]?.jsonArray?.mapNotNull { it.jsonPrimitive.longOrNull }
        ?.filter { it in 0L..6L }
        ?.distinct()
        ?.ifEmpty { null }
        ?: listOf(anchor.dayOfWeek.value.toLong() % 7)
    val start = maxOf(day, anchor, from)

    fun aligned(base: LocalDate, step: Long): LocalDate {
        val diff = ChronoUnit.DAYS.between(base, start)
        return base.plusDays(maxOf(0L, (diff + step - 1) / step) * step)
    }

    when (kind) {
        "daily" -> aligned(anchor, interval)
        "weekly" -> {
            val mon = anchor.minusDays(anchor.dayOfWeek.value - 1L)
            weekdays.minOf { aligned(mon.plusDays((it + 6) % 7), interval * 7) }
        }
        "monthly", "yearly" -> {
            val stepMonths = interval * if (kind == "yearly") 12L else 1L
            val anchorIndex = anchor.year * 12L + (anchor.monthValue - 1)
            val startIndex = start.year * 12L + (start.monthValue - 1)
            val steps = maxOf(0L, (startIndex - anchorIndex) / stepMonths)
            val idx = anchorIndex + steps * stepMonths
            fun dateAt(monthIndex: Long): LocalDate {
                val y = (monthIndex / 12L).toInt()
                val m = (monthIndex % 12L).toInt() + 1
                val maxDay = YearMonth.of(y, m).lengthOfMonth()
                return LocalDate.of(y, m, minOf(anchor.dayOfMonth, maxDay))
            }
            val candidate = dateAt(idx)
            if (candidate < start) dateAt(idx + stepMonths) else candidate
        }
        else -> null
    }
}.getOrNull()

internal fun followingRecurrence(day: LocalDate, cycle: JsonObject, currentDay: LocalDate): LocalDate? =
    advanceRecurrence(day, cycle, currentDay.plusDays(1))

internal fun formatRepeatSummary(cycle: JsonObject?): String? {
    if (cycle == null) return null
    val kind = cycle["kind"]?.jsonPrimitive?.contentOrNull ?: return null
    val interval = cycle["interval"]?.jsonPrimitive?.longOrNull ?: 1L
    val unit = when (kind) {
        "daily" -> "天"
        "weekly" -> "周"
        "monthly" -> "月"
        "yearly" -> "年"
        else -> return null
    }
    val stem = "每" + (if (interval == 1L) "" else interval.toString()) + unit
    if (kind != "weekly") return stem
    val weekdays = cycle["weekdays"]?.jsonArray?.mapNotNull { it.jsonPrimitive.intOrNull }
        ?.filter { it in 0..6 }?.distinct()
        ?.sortedBy { (it + 6) % 7 }
        .orEmpty()
    if (weekdays.isEmpty()) return stem
    val joined = weekdays.joinToString("")
    if (interval == 1L && joined == "1234560") return "每天"
    if (interval == 1L && joined == "12345") return "周一至周五"
    if (interval == 1L && joined == "123456") return "周一至周六"
    val names = "日一二三四五六"
    return stem + (if (interval > 1L) "的周" else "") + weekdays.joinToString("、") { names[it].toString() }
}

internal fun formatNextScheduleLabel(nextDay: LocalDate, time: String?, today: LocalDate): String {
    val diff = ChronoUnit.DAYS.between(today, nextDay)
    val dayLabel = when {
        diff == 0L -> "今天"
        diff == 1L -> "明天"
        diff == 2L -> "后天"
        diff in 3L..6L -> "周" + "一二三四五六日"[nextDay.dayOfWeek.value - 1]
        nextDay.year == today.year -> "${nextDay.monthValue}月${nextDay.dayOfMonth}日"
        else -> "${nextDay.year}/${nextDay.monthValue}/${nextDay.dayOfMonth}"
    }
    return if (time.isNullOrBlank()) dayLabel else "$dayLabel $time"
}

private fun touchTodoJson(row: JsonObject, actor: String, now: Long): JsonObject {
    val prevUpdated = row["updated"]?.jsonPrimitive?.longOrNull ?: 0L
    val nextUpdated = maxOf(now, prevUpdated + 1L)
    val prevClock = (row["clock"] as? JsonObject).orEmpty()
    val nextCount = (prevClock[actor]?.jsonPrimitive?.longOrNull ?: 0L) + 1L
    val nextClock = buildJsonObject {
        for ((k, v) in prevClock) {
            if (k != actor) put(k, v)
        }
        put(actor, JsonPrimitive(nextCount))
    }
    return buildJsonObject {
        for ((k, v) in row) {
            if (k != "updated" && k != "clock") put(k, v)
        }
        put("updated", JsonPrimitive(nextUpdated))
        put("clock", nextClock)
    }
}

/**
 * Atomically completes the targeted active todos in workspace state using the exact same rules
 * as workspace.js (`toggle`) & model.js:
 * - Recurring todos create a completed snapshot for the current occurrence and advance `day`
 *   to the next occurrence while preserving `cycle.anchor`, `time`, and `strongAlert`.
 * - One-shot todos are marked `done = true` with `doneAt = now`.
 * - Vector clocks (`clock[actor]++`) and `updated` advance monotonically so Drive merge always
 *   converges without conflict.
 */
internal fun completeTodosInState(
    state: JsonObject,
    targetIds: Set<String>,
    actor: String,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): CompletionOutcome {
    if (targetIds.isEmpty()) return CompletionOutcome(state, emptyList())
    require(Regex("^[a-f0-9]{32}$").matches(actor)) { "Invalid actor id" }
    val todos = state["todos"] as? JsonArray ?: return CompletionOutcome(state, emptyList())
    val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val existingIds = todos.mapNotNull { (it as? JsonObject)?.get("id")?.jsonPrimitive?.contentOrNull }.toMutableSet()
    val completed = mutableListOf<CompletedTodoInfo>()
    val additions = mutableListOf<JsonObject>()

    val updatedTodos = buildJsonArray {
        for (element in todos) {
            val row = element as? JsonObject
            val id = row?.get("id")?.jsonPrimitive?.contentOrNull
            if (row == null || id == null || id !in targetIds ||
                row["deleted"] != JsonPrimitive(false) || row["done"] != JsonPrimitive(false)
            ) {
                add(element)
                continue
            }
            val text = row["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val time = row["time"]?.jsonPrimitive?.contentOrNull
            val dayStr = row["day"]?.jsonPrimitive?.contentOrNull
            val cycle = row["cycle"] as? JsonObject

            if (cycle != null && dayStr != null) {
                val baseDay = runCatching { LocalDate.parse(dayStr) }.getOrNull()
                val occDay = baseDay?.let { advanceRecurrence(it, cycle, today) }
                val nextDay = if (baseDay != null && occDay != null) followingRecurrence(baseDay, cycle, occDay) else null
                if (occDay != null && nextDay != null) {
                    var snapshotId = randomHexId()
                    while (snapshotId in existingIds) snapshotId = randomHexId()
                    existingIds.add(snapshotId)

                    val snapshot = buildJsonObject {
                        for ((k, v) in row) {
                            when (k) {
                                "id", "clock", "cycle", "done", "doneAt", "day", "updated" -> Unit
                                else -> put(k, v)
                            }
                        }
                        put("id", JsonPrimitive(snapshotId))
                        put("day", JsonPrimitive(occDay.toString()))
                        put("cycle", JsonNull)
                        put("done", JsonPrimitive(true))
                        put("doneAt", JsonPrimitive(now))
                        put("updated", JsonPrimitive(now))
                        put("clock", buildJsonObject { put(actor, JsonPrimitive(1L)) })
                    }
                    additions.add(snapshot)

                    val advanced = touchTodoJson(
                        buildJsonObject {
                            for ((k, v) in row) {
                                if (k != "day") put(k, v)
                            }
                            put("day", JsonPrimitive(nextDay.toString()))
                        },
                        actor,
                        now,
                    )
                    add(advanced)
                    completed.add(CompletedTodoInfo(id, text, recurring = true, nextDay = nextDay, time = time))
                    continue
                }
            }

            // One-shot todo (or malformed cycle fallback): mark done directly.
            val doneRow = touchTodoJson(
                buildJsonObject {
                    for ((k, v) in row) {
                        if (k != "done" && k != "doneAt") put(k, v)
                    }
                    put("done", JsonPrimitive(true))
                    put("doneAt", JsonPrimitive(now))
                },
                actor,
                now,
            )
            add(doneRow)
            completed.add(CompletedTodoInfo(id, text, recurring = false, nextDay = null, time = time))
        }
        for (snap in additions) add(snap)
    }

    if (completed.isEmpty()) return CompletionOutcome(state, emptyList())

    val nextCloud = (state["cloud"] as? JsonObject)?.let { cloud ->
        buildJsonObject {
            for ((k, v) in cloud) {
                if (k != "todosVerifiedAt") put(k, v)
            }
        }
    }

    val nextState = buildJsonObject {
        for ((k, v) in state) {
            when (k) {
                "todos" -> put("todos", updatedTodos)
                "cloud" -> if (nextCloud != null) put("cloud", nextCloud) else put(k, v)
                else -> put(k, v)
            }
        }
    }
    return CompletionOutcome(nextState, completed)
}

internal fun parseDueClockText(row: JsonObject): String? {
    val clock = row["time"]?.jsonPrimitive?.contentOrNull ?: return null
    if (clock.length != 5) return null
    return runCatching { LocalTime.parse(clock); clock }.getOrNull()
}
