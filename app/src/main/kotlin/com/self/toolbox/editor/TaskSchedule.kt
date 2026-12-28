package com.self.toolbox.editor

import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.serialization.json.*

internal enum class RepeatKind { NONE, DAILY, WEEKLY, MONTHLY, YEARLY }

internal data class Repeat(
    val kind: RepeatKind = RepeatKind.NONE,
    val interval: Int = 1,
    val weekdays: List<Int> = emptyList(),
) {
    companion object {
        fun read(raw: JsonObject?): Repeat {
            if (raw == null) return Repeat()
            return Repeat(
                RepeatKind.valueOf(raw.getValue("kind").jsonPrimitive.content.uppercase()),
                raw["interval"]?.jsonPrimitive?.intOrNull ?: 1,
                raw["weekdays"]?.jsonArray?.map { it.jsonPrimitive.int }.orEmpty(),
            )
        }
    }

    fun encode() = buildJsonObject {
        put("kind", kind.name.lowercase())
        put("interval", interval)
        put("weekdays", JsonArray(weekdays.map(::JsonPrimitive)))
    }
}

internal object ReminderCalculator {
    fun toDeskWeekday(dayOfWeek: DayOfWeek): Int = if (dayOfWeek == DayOfWeek.SUNDAY) 0 else dayOfWeek.value

    fun normalizeWeekdays(days: Collection<Int>): List<Int> =
        days.filter { it in 0..6 }.distinct().sortedBy { (it + 6) % 7 }

    fun toggleWeekday(current: List<Int>, day: Int): List<Int> {
        if (day !in 0..6) return normalizeWeekdays(current)
        val normalized = normalizeWeekdays(current)
        return if (day in normalized) {
            if (normalized.size <= 1) normalized else normalized - day
        } else {
            normalizeWeekdays(normalized + day)
        }
    }

    fun describeRepeat(repeat: Repeat, anchorDate: String): String {
        val n = repeat.interval
        val unit = when (repeat.kind) {
            RepeatKind.NONE -> return "不重复"
            RepeatKind.DAILY -> "天"
            RepeatKind.WEEKLY -> "周"
            RepeatKind.MONTHLY -> "月"
            RepeatKind.YEARLY -> "年"
        }
        val label = if (n == 1) "每$unit" else "每 $n $unit"
        if (repeat.kind != RepeatKind.WEEKLY) return label
        val days = repeat.weekdays.ifEmpty { listOf(toDeskWeekday(LocalDate.parse(anchorDate).dayOfWeek)) }
        return label + days.joinToString("、") { "日一二三四五六"[it].toString() }
    }
}
