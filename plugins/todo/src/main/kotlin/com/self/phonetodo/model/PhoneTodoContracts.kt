package com.self.phonetodo.model

/**
 * Pure domain contracts and manifest component identifiers shared across `phone-todo` layers
 * so `reminder`, `overlay`, `service`, `widget`, `data`, and `ui` never create circular dependencies.
 */
object PhoneTodoComponentNames {
    const val MAIN_ACTIVITY = "com.self.toolbox.ToolboxActivity"
    const val EXTRA_REFLECTION_DAY = "reflection_day"
    const val EXTRA_OPEN_TAB = "open_tab"
    const val EXTRA_TODO_ID = "todo_id"
    const val EXTRA_MEAL_CAPTURE_TYPE = "meal_capture_type"
}

/**
 * Application runtime host contract implemented by `PhoneTodoApp`.
 * Receivers, Services, Activities, and Widgets interact with this interface instead of importing root `PhoneTodoApp`.
 */
interface PhoneTodoRuntimeHost {
    fun isTodoActive(): Boolean
    fun findActiveTodo(todoId: String): Todo?
    fun toggleTodoDone(todoId: String)
    fun snoozeReminder(todoId: String, minutes: Long)
    fun snoozeReflectionReminder(minutes: Long = 30L)
    fun advanceReminderAfterFired(todoId: String, firedAt: Long): Todo?
    fun syncReminders(fireMissed: Boolean = false)
    fun isKeepAliveServiceEnabled(): Boolean
    fun onScreenOff()
    fun onPhoneUnlocked(nowMs: Long)
    fun ensureUsageActiveIfInteractive(interactiveAndUnlocked: Boolean)
    fun refreshDailyReminders()
    fun onDailyAlarm()
    fun onPeriodicTick()
    fun refreshUsageOverview(nowMs: Long): UsageOverview
    fun activePendingTodos(): List<Todo>
}
