package com.self.toolbox

import kotlinx.serialization.json.*

internal const val DAY_MS = 86_400_000L
internal const val SNOOZE_MS = 10 * 60_000L
internal const val MAX_ALARM_DELAY_MS = 30 * 60_000L

internal data class Snooze(val id: String, val at: Long, val until: Long)
internal data class AlarmPlan(
    val regular: Long,
    val strong: Long,
    val snoozes: List<Snooze>,
    val notifications: List<DueTodo>,
    val ring: List<DueTodo>,
) {
    val next = listOf(regular, strong).filter { it > 0 }.minOrNull() ?: 0L
}

internal fun writeSnoozes(items: List<Snooze>) = buildJsonArray {
    items.forEach { item -> addJsonObject {
        put("id", item.id)
        put("at", item.at)
        put("until", item.until)
    } }
}.toString()

internal fun readSnoozes(value: String?): List<Snooze> {
    if (value.isNullOrEmpty()) return emptyList()
    return runCatching {
        Json.parseToJsonElement(value).jsonArray.map {
            val row = it.jsonObject
            Snooze(row.getValue("id").jsonPrimitive.content,
                row.getValue("at").jsonPrimitive.long, row.getValue("until").jsonPrimitive.long)
        }
    }.getOrDefault(emptyList())
}

// One cursor across both wakeups. Simultaneous broadcasts see the advanced cursor and
// cannot deliver the same minute twice. A missing cursor never replays historical tasks.
internal fun alarmPlan(tasks: List<DueTodo>, now: Long, previous: Long, pending: List<Snooze>): AlarmPlan {
    val window = maxOf(previous, now - DAY_MS)..now
    val strong = tasks.filter { it.strong }.associateBy { it.id to it.at }
    val snoozes = pending.associateBy { it.id to it.at }.filter { (key, item) ->
        key in strong && item.at <= now && item.until > item.at
    }
    val notifications = mutableListOf<DueTodo>()
    val ring = mutableListOf<DueTodo>()
    var nextStrong = 0L
    var nextRegular = 0L
    for (task in tasks) {
        val at = snoozes[task.id to task.at]?.until ?: task.at
        when {
            at > now -> if (task.strong) {
                if (nextStrong == 0L || at < nextStrong) nextStrong = at
            } else if (nextRegular == 0L || at < nextRegular) nextRegular = at
            previous <= 0 || at !in window -> continue
            task.strong && now - at <= MAX_ALARM_DELAY_MS -> ring.add(task)
            else -> notifications.add(task)
        }
    }
    return AlarmPlan(nextRegular, nextStrong, snoozes.values.filter { it.until > now }, notifications, ring)
}
