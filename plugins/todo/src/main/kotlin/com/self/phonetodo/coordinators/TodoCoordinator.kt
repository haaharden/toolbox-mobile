package com.self.phonetodo.coordinators

import com.self.phonetodo.data.JournalRepository
import com.self.phonetodo.data.SettingsRepository
import com.self.phonetodo.data.TodoRepository
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.nextAction
import com.self.phonetodo.model.MealType
import com.self.phonetodo.model.Plan
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

interface ReminderPort {
    fun refreshDaily()
    fun snoozeReflection(minutes: Long, nowMs: Long)
    fun syncAll(fireMissed: Boolean)
}

data class BannerOutcome(
    val message: String,
    val actionLabel: String,
    val onAction: () -> Unit,
)

/**
 * Cross-domain coordinator keeping Compose UI decoupled from multi-repository orchestration
 * (todo <-> reminders <-> journals <-> settings).
 */
class TodoCoordinator(
    private val todoRepository: TodoRepository,
    private val journalRepository: JournalRepository,
    private val settingsRepository: SettingsRepository,
    private val reminderScheduler: ReminderPort,
) {
    fun sendPlanToToday(plan: Plan, now: Long = System.currentTimeMillis(), nextStep: String = plan.nextAction): String {
        val timeZone = settingsRepository.settings.value.defaultTimeZone
        val res = todoRepository.sendPlanToTodayTodo(
            planId = plan.id,
            todayKey = PlannerEngine.todayDayKey(now),
            timeZone = timeZone,
            nowMs = now,
            nextStep = nextStep,
        )
        return when {
            res.alreadyExists -> "已有关联待办"
            res.todo != null -> "已放到今天"
            else -> "规划已变化，请重新打开"
        }
    }

    fun toggleTodo(id: String): BannerOutcome? {
        val result = todoRepository.toggleTodoDone(id) ?: return null
        if (result.previous.done) return null
        return BannerOutcome(
            message = "已完成「${result.previous.text.take(20)}」",
            actionLabel = "撤销",
            onAction = { todoRepository.undoTodoToggle(result) },
        )
    }

    fun toggleHabit(id: String, day: String) {
        todoRepository.toggleHabitCheck(id, day)
    }

    fun setReflectionTime(time: String?) {
        // The journal mutation callback rearms locally edited and synced times alike.
        journalRepository.setReflectionReminder(time)
        reminderScheduler.refreshDaily()
    }

    fun snoozeReflectionReminder(
        minutes: Long = com.self.phonetodo.domain.REFLECTION_SNOOZE_MINUTES,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        reminderScheduler.snoozeReflection(minutes, nowMs)
    }

    fun setMealReminderTime(mealType: MealType, time: String?) {
        settingsRepository.setMealReminder(mealType, time)
        reminderScheduler.syncAll(fireMissed = false)
    }

    fun resolveMealCapturedAt(targetDateKey: String, now: Long = System.currentTimeMillis()): Long {
        val today = PlannerEngine.todayDayKey(now)
        if (targetDateKey == today) return now
        val parsed = runCatching { LocalDate.parse(targetDateKey) }.getOrNull() ?: return now
        val zone = ZoneId.systemDefault()
        val nowTime = Instant.ofEpochMilli(now).atZone(zone).toLocalTime()
        return parsed.atTime(nowTime).atZone(zone).toInstant().toEpochMilli()
    }
}
