package com.self.phonetodo.domain

import com.self.phonetodo.model.FocusTracker
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

object FocusClock {
    fun elapsed(tracker: FocusTracker, now: Long): Long =
        tracker.runningStartedAt?.let { (now - it).coerceAtLeast(0L) / 1000L } ?: 0L

    fun stop(tracker: FocusTracker, now: Long): FocusTracker {
        val seconds = elapsed(tracker, now)
        return tracker.copy(
            todaySeconds = tracker.todaySeconds + seconds,
            monthSeconds = tracker.monthSeconds + seconds,
            runningStartedAt = null,
        )
    }

    fun rollover(
        initial: FocusTracker,
        now: Long,
        zone: ZoneId,
        settle: ((String, Int) -> Unit)? = null,
    ): FocusTracker {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        var tracker = initial
        fun setDay(date: LocalDate) {
            val month = date.toString().take(7)
            tracker =
                tracker.copy(
                    dayKey = date.toString(),
                    todaySeconds = 0,
                    monthKey = month,
                    monthSeconds = if (month == tracker.monthKey) tracker.monthSeconds else 0,
                )
        }
        var day = runCatching { LocalDate.parse(tracker.dayKey) }.getOrNull()
        if (day == null || day > today) {
            setDay(today)
            return tracker.copy(runningStartedAt = tracker.runningStartedAt?.let { now })
        }
        while (day!! < today) {
            val start = tracker.runningStartedAt
            val next = if (start == null) today else day.plusDays(1)
            if (start != null) {
                val boundary = next.atStartOfDay(zone).toInstant().toEpochMilli()
                tracker = stop(tracker, boundary).copy(runningStartedAt = maxOf(boundary, start))
            }
            val key = day.toString()
            if (settle != null && key !in tracker.settledDays && tracker.pointsPerMinute > 0) {
                val points =
                    (tracker.todaySeconds / 60).coerceAtMost(Int.MAX_VALUE.toLong()) *
                        tracker.pointsPerMinute
                settle(key, points.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                tracker = tracker.copy(settledDays = (tracker.settledDays + key).takeLast(90))
            }
            setDay(next)
            day = next
        }
        val month = today.toString().take(7)
        return if (tracker.monthKey == month) tracker
        else tracker.copy(monthKey = month, monthSeconds = 0)
    }
}
