package com.self.phonetodo.domain.focus

import java.time.ZoneId
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@SerialName("com.self.phonetodo.focus.Finish")
@Serializable internal data class Finish(val id: String, val points: Int, val at: Long)

@SerialName("com.self.phonetodo.focus.FocusBook")
@Serializable internal data class FocusBook(
    val data: FocusData = FocusData(), val prefs: Preferences = Preferences(),
    val measured: Map<String, Measured> = emptyMap(), val paid: Map<String, Int> = emptyMap(),
    val passes: Map<String, Pass> = emptyMap(), val executing: String? = null,
    val released: Set<String> = emptySet(),
    val observedSince: Long = 0, val lastCheck: Long = 0, val lastReminder: Long = 0,
    val unlockPassUntil: Long = 0, val lastUnlockPromptAt: Long = 0,
    val finish: Finish? = null, val migrated: Boolean = false,
    val dailyGuardRetired: Boolean = false,
    // A local association only. The shared focus projection never includes the task ID or title.
    val taskRoundId: String? = null, val taskId: String? = null,
) {
    fun current(now: Long) = data.latest()?.takeIf { it.active(now) }
    fun currentTaskId(now: Long) = taskId?.takeIf { taskRoundId != null && taskRoundId == current(now)?.id }

    fun startForTask(todoId: String, now: Long): FocusBook {
        if (todoId.isBlank() || current(now) != null || (data.latest()?.startedAt ?: 0L) >= now) return this
        val round = Round.start(now, 5, restrict = false)
        return copy(data = data.expire(now).update(round), finish = null, taskRoundId = round.id, taskId = todoId)
    }

    fun phoneDays(): List<PhoneDay> = (data.days.associateBy { it.day } +
        measured.mapValues { it.value.phone() }).values.sortedBy { it.day }
    fun localData() = data.copy(days = phoneDays())
    fun projection() = data.copy(days = if (!prefs.share) emptyList()
        else if (prefs.shareApps) data.days else data.days.map { it.copy(apps = emptyList()) })
    // The old global guard suppressed the statistics banner even when its switch
    // retained the default "on". Retiring the guard must not silently expose it.
    fun hadSuppressedBanner() = !dailyGuardRetired && (prefs.guard || data.settings.guardEnabled)

    fun retireDailyGuard(): FocusBook = if (dailyGuardRetired) this else clearedForScreenOff().copy(
        dailyGuardRetired = true,
        passes = passes.filterValues { it.mode != "daily" },
    )

    fun clearedForScreenOff(): FocusBook =
        if (unlockPassUntil == 0L && lastUnlockPromptAt == 0L) this
        else copy(unlockPassUntil = 0L, lastUnlockPromptAt = 0L)
}

internal data class Permissions(val usage: Boolean, val overlay: Boolean, val connected: Boolean) {
    val ready get() = usage && overlay && connected
}

internal fun duration(ms: Long): String {
    val minutes = ms.coerceAtLeast(0) / MINUTE
    return when {
        minutes >= 60 -> "${minutes / 60}时${minutes % 60}分"
        minutes > 0 -> "${minutes}分钟"
        else -> "${ms.coerceAtLeast(0) / 1000}秒"
    }
}

internal fun FocusBook.today(now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()) =
    data.intervals(now, zone)[now.local(zone).toLocalDate()].orEmpty().millis()
