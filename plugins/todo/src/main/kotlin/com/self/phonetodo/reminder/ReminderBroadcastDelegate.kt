package com.self.phonetodo.reminder

import android.content.Context
import android.content.Intent
import com.self.phonetodo.model.PhoneTodoRuntimeHost
import com.self.toolbox.pluginapi.TodoReminderBroadcastHandler
import com.self.toolbox.pluginapi.findToolboxService

object ReminderIntentConstants {
    const val ACTION_DAILY = "com.self.phonetodo.ACTION_DAILY"
    const val ACTION_SNOOZE_REFLECTION = "com.self.phonetodo.ACTION_SNOOZE_REFLECTION"
    const val ACTION_FIRE_REMINDER = "com.self.phonetodo.ACTION_FIRE_REMINDER"
    const val ACTION_MARK_DONE = "com.self.phonetodo.ACTION_MARK_DONE"
    const val ACTION_SNOOZE_10M = "com.self.phonetodo.ACTION_SNOOZE_10M"
    const val ACTION_DISMISS_ALARM = "com.self.phonetodo.ACTION_DISMISS_ALARM"
    const val ACTION_TEST_STRONG_ALERT = "com.self.phonetodo.ACTION_TEST_STRONG_ALERT"
    const val ACTION_WEEKLY_REPORT = "com.self.phonetodo.ACTION_WEEKLY_REPORT"

    const val EXTRA_TODO_ID = "extra_todo_id"
    const val EXTRA_TODO_TEXT = "extra_todo_text"
    const val EXTRA_FIRED_AT = "extra_fired_at"
    const val EXTRA_NOTIF_ID = "extra_notif_id"
    const val EXTRA_IS_RECURRING = "extra_is_recurring"
}

class ReminderBroadcastDelegate : TodoReminderBroadcastHandler {

    override fun onReceive(context: Context, intent: Intent) {
        val host = context.findToolboxService<PhoneTodoRuntimeHost>() ?: return
        if (!host.isTodoActive()) return
        when (intent.action) {
            ReminderIntentConstants.ACTION_DAILY -> {
                StrongAlertAudioController.acquireCpuWakeLockBriefly(context)
                host.onDailyAlarm()
                return
            }
            ReminderIntentConstants.ACTION_SNOOZE_REFLECTION -> {
                val day = intent.getStringExtra(com.self.phonetodo.model.PhoneTodoComponentNames.EXTRA_REFLECTION_DAY)
                if (day == java.time.LocalDate.now().toString()) host.snoozeReflectionReminder()
                return
            }
            ReminderIntentConstants.ACTION_TEST_STRONG_ALERT -> {
                StrongAlertAudioController.acquireCpuWakeLockBriefly(context)
                NotificationHelper.sendTestNotification(context, strong = true)
                return
            }
            ReminderIntentConstants.ACTION_WEEKLY_REPORT -> return // Retired alarms from earlier versions.
        }

        val todoId = intent.getStringExtra(ReminderIntentConstants.EXTRA_TODO_ID) ?: return
        val notifId = intent.getIntExtra(
            ReminderIntentConstants.EXTRA_NOTIF_ID,
            NotificationHelper.notificationIdFor(todoId),
        )

        when (intent.action) {
            ReminderIntentConstants.ACTION_FIRE_REMINDER -> {
                val firedAt = intent.getLongExtra(ReminderIntentConstants.EXTRA_FIRED_AT, Long.MIN_VALUE)
                val todo = host.advanceReminderAfterFired(todoId, firedAt) ?: return
                if (todo.strongAlert) {
                    StrongAlertAudioController.acquireCpuWakeLockBriefly(context)
                }
                NotificationHelper.showTodoReminder(context, todo, delayMs = (System.currentTimeMillis() - firedAt).coerceAtLeast(0L))
            }

            ReminderIntentConstants.ACTION_MARK_DONE -> {
                StrongAlertAudioController.stop(todoId)
                StrongAlertOverlayController.dismiss(todoId)
                val todo = host.findActiveTodo(todoId)
                if (todo != null && !todo.done) {
                    host.toggleTodoDone(todoId)
                }
                NotificationHelper.cancelReminderNotification(context, notifId)
            }

            ReminderIntentConstants.ACTION_SNOOZE_10M -> {
                StrongAlertAudioController.stop(todoId)
                StrongAlertOverlayController.dismiss(todoId)
                host.snoozeReminder(todoId, 10L)
                NotificationHelper.cancelReminderNotification(context, notifId)
            }

            ReminderIntentConstants.ACTION_DISMISS_ALARM -> {
                StrongAlertAudioController.stop(todoId)
                StrongAlertOverlayController.dismiss(todoId)
                NotificationHelper.cancelReminderNotification(context, notifId)
            }
        }
    }
}
