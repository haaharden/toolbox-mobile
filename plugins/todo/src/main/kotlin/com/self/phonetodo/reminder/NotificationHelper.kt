package com.self.phonetodo.reminder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.self.phonetodo.model.MealType
import com.self.phonetodo.model.PhoneTodoComponentNames
import com.self.phonetodo.model.RepeatKind
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.domain.WeeklyReport
import com.self.phonetodo.permission.XiaomiPermissionHelper
import com.self.phonetodo.permission.XiaomiPermissionHelper.CHANNEL_REMINDER
import com.self.phonetodo.permission.XiaomiPermissionHelper.CHANNEL_STRONG_ALERT
import com.self.toolbox.pluginapi.HostComponentBridge
import com.self.toolbox.pluginapi.HostResourceIds
import com.self.toolbox.pluginapi.HostStrongAlertState

object NotificationHelper {

    const val CHANNEL_UNLOCK_FALLBACK = "phone_todo_unlock_fallback_v2"

    private const val LEGACY_NOTIFICATION_ID_FOREGROUND = 1001
    const val NOTIFICATION_ID_UNLOCK_FALLBACK = 1002
    internal const val REFLECTION_ID = 9993
    private const val REFLECTION_TEST_ID = 9994
    private const val REFLECTION_SNOOZE_REQ_CODE = 9995
    const val NOTIFICATION_ID_MEMO_TIDY = 1004
    private const val NOTIFICATION_ID_WEEKLY_REPORT = 1005
    internal const val NOTIFICATION_ID_STARTUP_CHOICE = 1006
    private const val NOTIFICATION_ID_MEAL_BASE = 1100
    private const val BRAND_COLOR = 0xFF0F6B5B.toInt()
    internal const val STRONG_ALERT_MAX_DELAY_MS = 30 * 60_000L

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // Remove all legacy persistent/unlock-fallback notifications & stale channels cleanly
        runCatching { nm.cancel(LEGACY_NOTIFICATION_ID_FOREGROUND) }
        runCatching { nm.cancel(NOTIFICATION_ID_UNLOCK_FALLBACK) }
        runCatching { nm.deleteNotificationChannel("phone_todo_persistent_v2") }
        runCatching { nm.deleteNotificationChannel("phone_todo_persistent_v3") }
        runCatching { nm.deleteNotificationChannel("phone_todo_strong_alert_v2") }
        runCatching { nm.deleteNotificationChannel(CHANNEL_UNLOCK_FALLBACK) }

        val reminder = NotificationChannel(
            CHANNEL_REMINDER,
            "普通提醒",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "待办、习惯、反思与饮食的一次性通知"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 250, 150, 250)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        // Retain the channel ID so Android preserves the user's sound and notification preferences.
        val chimeSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val strong = NotificationChannel(
            CHANNEL_STRONG_ALERT,
            "闹钟强提醒",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "待办到点按闹钟音量响铃并振动，允许时在锁屏上弹出"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 400, 200, 400)
            setSound(
                chimeSound,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setBypassDnd(true)
        }

        nm.createNotificationChannel(reminder)
        nm.createNotificationChannel(strong)
    }

    private fun smallIconRes(): Int =
        HostResourceIds.todoNotificationIconRes.takeIf { it != 0 }
            ?: android.R.drawable.ic_popup_reminder

    internal fun shouldTriggerStrongAlert(strongAlert: Boolean, delayMs: Long): Boolean =
        strongAlert && delayMs <= STRONG_ALERT_MAX_DELAY_MS

    /**
     * Always use CATEGORY_REMINDER (not CATEGORY_ALARM) and non-ongoing, non-local-only flags
     * so smartwatch companion bridges (Mi Fitness / Zepp / Wear OS / Garmin) reliably mirror
     * strong alerts to the wrist just like regular reminders.
     */
    internal fun notificationCategoryForReminder(): String = NotificationCompat.CATEGORY_REMINDER

    internal fun isStrongAlertNotificationOngoing(): Boolean = false

    fun showTodoReminder(
        context: Context,
        todo: Todo,
        delayMs: Long = 0L,
        test: Boolean = false,
    ): Boolean {
        val appCtx = context.applicationContext
        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as PowerManager
        val notifId = notificationIdFor(todo.id)
        val duringCall = Interruptions.inCall(appCtx)
        val triggerStrong = !duringCall && shouldTriggerStrongAlert(todo.strongAlert, delayMs)
        val late = delayMs > 90_000L
        val channel = if (triggerStrong) CHANNEL_STRONG_ALERT else CHANNEL_REMINDER
        if (!XiaomiPermissionHelper.hasNotificationPermission(appCtx) ||
            nm.getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE
        ) return false
        val allowFullScreen = triggerStrong && XiaomiPermissionHelper.hasFullScreenIntentPermission(appCtx)
        val wasScreenOn = pm.isInteractive

        val openAppIntent = PendingIntent.getActivity(
            appCtx,
            notifId,
            Intent().apply {
                setClassName(appCtx.packageName, PhoneTodoComponentNames.MAIN_ACTIVITY)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(PhoneTodoComponentNames.EXTRA_TODO_ID, todo.id)
            }.also { ReminderEntry.issue(appCtx, it, notifId) },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val bridge = HostComponentBridge.require()
        val doneIntent = PendingIntent.getBroadcast(
            appCtx,
            notifId + 1,
            bridge.reminderReceiverIntent(appCtx, ReminderIntentConstants.ACTION_MARK_DONE).apply {
                putExtra(ReminderIntentConstants.EXTRA_TODO_ID, todo.id)
                putExtra(ReminderIntentConstants.EXTRA_NOTIF_ID, notifId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val snoozeIntent = PendingIntent.getBroadcast(
            appCtx,
            notifId + 2,
            bridge.reminderReceiverIntent(appCtx, ReminderIntentConstants.ACTION_SNOOZE_10M).apply {
                putExtra(ReminderIntentConstants.EXTRA_TODO_ID, todo.id)
                putExtra(ReminderIntentConstants.EXTRA_NOTIF_ID, notifId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = when {
            triggerStrong && late -> "闹钟强提醒 · 延迟送达"
            triggerStrong -> "闹钟强提醒"
            todo.strongAlert -> "错过的闹钟 · 仅补发通知"
            late -> "普通提醒 · 延迟送达"
            else -> "普通提醒"
        }

        val isRecurring = todo.reminder != null && todo.reminder.repeat.kind != RepeatKind.NONE
        val doneActionLabel = if (isRecurring) "完成本次" else "标记完成"

        val builder = NotificationCompat.Builder(appCtx, channel)
            .setSmallIcon(if (triggerStrong) com.self.phonetodo.R.drawable.ic_stat_todo_alarm else smallIconRes())
            .setColor(if (triggerStrong) 0xFFB45309.toInt() else BRAND_COLOR)
            .setContentTitle(title)
            .setContentText(todo.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(todo.text))
            .setPriority(if (triggerStrong) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(notificationCategoryForReminder())
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setLocalOnly(false)
            .setOngoing(isStrongAlertNotificationOngoing())
            .apply { if (duringCall) setSilent(true) }
            .setAutoCancel(true)
            .setContentIntent(openAppIntent)
        if (!test) {
            builder.addAction(0, doneActionLabel, doneIntent)
                .addAction(0, "推迟 10 分钟", snoozeIntent)
        }

        var strongActivityIntent: Intent? = null
        if (triggerStrong) {
            StrongAlertAudioController.acquireCpuWakeLockBriefly(appCtx)

            val activityIntent = bridge.strongAlertActivityIntent(appCtx).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(ReminderIntentConstants.EXTRA_TODO_ID, todo.id)
                putExtra(ReminderIntentConstants.EXTRA_TODO_TEXT, todo.text)
                putExtra(ReminderIntentConstants.EXTRA_NOTIF_ID, notifId)
                putExtra(ReminderIntentConstants.EXTRA_IS_RECURRING, isRecurring)
            }
            strongActivityIntent = activityIntent

            val fullScreenIntent = PendingIntent.getActivity(
                appCtx,
                notifId + 3,
                activityIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val dismissAlarmIntent = PendingIntent.getBroadcast(
                appCtx,
                notifId + 4,
                bridge.reminderReceiverIntent(appCtx, ReminderIntentConstants.ACTION_DISMISS_ALARM).apply {
                    putExtra(ReminderIntentConstants.EXTRA_TODO_ID, todo.id)
                    putExtra(ReminderIntentConstants.EXTRA_NOTIF_ID, notifId)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            if (allowFullScreen) builder.setFullScreenIntent(fullScreenIntent, true)
            builder.setDeleteIntent(dismissAlarmIntent)
            builder.addAction(0, "关闭响铃", dismissAlarmIntent)
        }

        if (runCatching { nm.notify(notifId, builder.build()) }.isFailure) return false

        if (triggerStrong && strongActivityIntent != null) {
            StrongAlertAudioController.start(appCtx, todo.id)
            if (!allowFullScreen) return true
            val launchDelayMs = if (wasScreenOn) 0L else 250L
            val launchAction = {
                if (!Interruptions.inCall(appCtx) && StrongAlertAudioController.isActiveFor(todo.id)) {
                    StrongAlertAudioController.wakeScreenBriefly(appCtx)
                    runCatching { appCtx.startActivity(strongActivityIntent) }
                    mainHandler.postDelayed(
                        {
                            if (!Interruptions.inCall(appCtx) && !HostStrongAlertState.isVisibleFor(todo.id) &&
                                StrongAlertAudioController.isActiveFor(todo.id)
                            ) {
                                StrongAlertOverlayController.show(
                                    context = appCtx,
                                    todoId = todo.id,
                                    todoText = todo.text,
                                    notifId = notifId,
                                    isRecurring = isRecurring,
                                )
                            }
                        },
                        450L,
                    )
                }
            }
            if (launchDelayMs == 0L) {
                launchAction()
            } else {
                mainHandler.postDelayed(launchAction, launchDelayMs)
            }
        }
        return true
    }

    fun showMemoTidyNotification(context: Context, title: String, body: String, id: Int = NOTIFICATION_ID_MEMO_TIDY, tab: String = "memos"): Boolean =
        postDaily(context, title, body, id, tab)

    internal fun showReflection(context: Context, day: java.time.LocalDate, test: Boolean = false): Boolean =
        postDaily(
            context,
            if (test) "今日反思 · 测试" else "今日反思",
            "想记点什么吗？可以写一条随记，或看看最近的记录。",
            if (test) REFLECTION_TEST_ID else REFLECTION_ID,
            "reflections",
            day,
            addReflectionSnooze = !test,
        )

    /** Posts one Sunday report per ISO week. The preference is only a delivery
     * receipt, so no weeklyReport object is added to the shared contract. */
    internal fun showWeeklyReport(context: Context, report: WeeklyReport): Boolean {
        val appCtx = context.applicationContext
        val weekKey = report.current.weekKey
        val prefs = appCtx.getSharedPreferences("weekly-report-notifications", Context.MODE_PRIVATE)
        if (prefs.getBoolean(weekKey, false)) return false
        val current = report.current
        val delta = report.delta.change
        val body = buildString {
            append("专注 ${current.focusMinutes} 分钟/${current.focusSessions} 次 · ")
            append("反思 ${current.reflectionCount} 次 · 运动 ${current.exerciseMinutes} 分钟")
            append(" · 启动 ${current.procrastinationStarts} 次")
            append(" · 手机解锁 ${current.phoneUnlocks} 次")
            append(" · X ${current.xOpens} 次/${current.xMinutes} 分 · 哔哩 ${current.bilibiliOpens} 次/${current.bilibiliMinutes} 分")
            append(" · 跨端合计 ${current.crossDeviceMinutes} 分")
            append(" · 较上周专注 ${signed(delta.focusMinutes)} 分")
            append(" · 反思 ${signed(delta.reflectionCount)} 次")
            append(" · 运动 ${signed(delta.exerciseMinutes)} 分")
            append(" · 启动 ${signed(delta.procrastinationStarts)} 次")
            append(" · 手机解锁 ${signed(delta.phoneUnlocks)} 次")
            append(" · X ${signed(delta.xOpens)} 次/${signed(delta.xMinutes)} 分 · 哔哩 ${signed(delta.bilibiliOpens)} 次/${signed(delta.bilibiliMinutes)} 分")
            append(" · 跨端合计 ${signed(delta.crossDeviceMinutes)} 分")
        }
        val posted = postDaily(
            appCtx,
            "本周周报",
            body,
            NOTIFICATION_ID_WEEKLY_REPORT,
            "reflections",
        )
        if (posted) prefs.edit().putBoolean(weekKey, true).apply()
        return posted
    }

    private fun signed(value: Int): String = if (value >= 0) "+$value" else value.toString()

    internal fun showFiveMinuteStartupChoice(
        context: Context,
        todoId: String,
        startedAt: Long,
    ): Boolean {
        val appCtx = context.applicationContext
        val key = "$todoId:$startedAt"
        val prefs = appCtx.getSharedPreferences("startup-choice-notifications", Context.MODE_PRIVATE)
        if (prefs.getBoolean(key, false)) return false
        val posted = postDaily(
            appCtx,
            "5 分钟启动完成",
            "打开待办页，选择进入正式专注或先结束并保留启动记录",
            NOTIFICATION_ID_STARTUP_CHOICE,
            "today",
        )
        if (posted) prefs.edit().putBoolean(key, true).apply()
        return posted
    }

    internal fun cancelFiveMinuteStartupChoice(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID_STARTUP_CHOICE)
    }

    internal fun cancelReflection(context: Context, includeTest: Boolean = false) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancel(REFLECTION_ID)
        if (includeTest) manager.cancel(REFLECTION_TEST_ID)
        HostComponentBridge.getOrNull()?.let { bridge ->
            PendingIntent.getBroadcast(
                context, REFLECTION_SNOOZE_REQ_CODE,
                bridge.reminderReceiverIntent(context, ReminderIntentConstants.ACTION_SNOOZE_REFLECTION),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )?.cancel()
        }
    }

    private const val DIET_NOTICE_ID = 1110

    internal fun retireDietNotices(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val prefs = context.getSharedPreferences("diet-notices", Context.MODE_PRIVATE)
        val posted = prefs.getStringSet("posted", emptySet()).orEmpty()
        val tags = posted.mapNotNull { it.split('|').getOrNull(1)?.let { id -> "diet:$id" } }.toMutableSet()
        runCatching { manager.activeNotifications }.getOrNull()?.forEach {
            if (it.id == DIET_NOTICE_ID && it.tag?.startsWith("diet:") == true) tags += it.tag
        }
        tags.forEach { manager.cancel(it, DIET_NOTICE_ID) }
        prefs.edit().remove("posted").remove("sent").apply()
    }

    private fun postDaily(
        context: Context, title: String, body: String, id: Int, tab: String,
        reflectionDay: java.time.LocalDate? = null,
        addReflectionSnooze: Boolean = false,
    ): Boolean {
        val appCtx = context.applicationContext
        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!XiaomiPermissionHelper.reminderAccess(appCtx).allowed) return false
        val openIntent = PendingIntent.getActivity(
            appCtx,
            id,
            Intent().apply {
                setClassName(appCtx.packageName, PhoneTodoComponentNames.MAIN_ACTIVITY)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(PhoneTodoComponentNames.EXTRA_OPEN_TAB, tab)
                if (reflectionDay != null) {
                    // Separate days even if Android retains the previous PendingIntent.
                    data = android.net.Uri.parse("toolbox-todo://reflection/$reflectionDay")
                    putExtra(PhoneTodoComponentNames.EXTRA_REFLECTION_DAY, reflectionDay.toString())
                }
            }.also { ReminderEntry.issue(appCtx, it, id) },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(appCtx, CHANNEL_REMINDER)
            .apply { if (Interruptions.inCall(appCtx)) setSilent(true) }
            .setOnlyAlertOnce(true)
            .setSmallIcon(smallIconRes())
            .setColor(BRAND_COLOR)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(if (reflectionDay == null) NotificationCompat.VISIBILITY_PUBLIC else NotificationCompat.VISIBILITY_PRIVATE)
            .setLocalOnly(false)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
        if (reflectionDay != null) {
            val midnight = reflectionDay.plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            builder.setOnlyAlertOnce(true).setTimeoutAfter((midnight - System.currentTimeMillis()).coerceAtLeast(1L))
        }
        if (addReflectionSnooze) {
            HostComponentBridge.getOrNull()?.let { bridge ->
                val snoozeIntent = PendingIntent.getBroadcast(
                    appCtx,
                    REFLECTION_SNOOZE_REQ_CODE,
                    bridge.reminderReceiverIntent(appCtx, ReminderIntentConstants.ACTION_SNOOZE_REFLECTION)
                        .putExtra(PhoneTodoComponentNames.EXTRA_REFLECTION_DAY, reflectionDay.toString()),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                builder.addAction(0, "稍后提醒", snoozeIntent)
            }
        }
        return runCatching { nm.notify(id, builder.build()) }.isSuccess
    }

    internal fun showMealReminderNotification(context: Context, request: com.self.phonetodo.domain.MealRequest): Boolean {
        val appCtx = context.applicationContext
        val nm = appCtx.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled() ||
            nm.getNotificationChannel(CHANNEL_REMINDER)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        val mealType = request.slot.type
        val notifId = notificationIdForMeal(mealType)
        val openIntent = PendingIntent.getActivity(
            appCtx, notifId,
            ReminderEntry.issue(appCtx, ReminderEntry.capture(appCtx, request, false), notifId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = "${mealType.label}拍照提醒"
        val body = "轻触打开饮食记录"
        val builder = NotificationCompat.Builder(appCtx, CHANNEL_REMINDER)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setTimeoutAfter((request.slot.end - System.currentTimeMillis()).coerceAtLeast(1))
            .setSmallIcon(smallIconRes())
            .setColor(BRAND_COLOR)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setLocalOnly(false)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
        return runCatching { nm.notify(notifId, builder.build()) }.isSuccess
    }

    fun cancelMealReminderNotification(context: Context, mealType: MealType) {
        val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.cancel(notificationIdForMeal(mealType)) }
    }

    fun notificationIdForMeal(mealType: MealType): Int = NOTIFICATION_ID_MEAL_BASE + mealType.ordinal + 1

    fun sendTestNotification(context: Context, strong: Boolean): Boolean {
        val sample = Todo(
            id = "test_reminder_${System.currentTimeMillis()}",
            text = if (strong) "测试闹钟音量、持续振动和锁屏弹窗" else "测试普通提醒 · 只发送一次通知",
            strongAlert = strong,
        )
        return showTodoReminder(context, sample, test = true)
    }

    fun cancelOwnedNotifications(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channels = setOf(CHANNEL_REMINDER, CHANNEL_STRONG_ALERT, CHANNEL_UNLOCK_FALLBACK)
        manager.activeNotifications.filter { it.notification.channelId in channels }.forEach { manager.cancel(it.tag, it.id) }
    }

    fun cancelReminderNotification(context: Context, notifId: Int) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.cancel(notifId) }
    }

    fun cancelTodoNotification(context: Context, todoId: String) {
        StrongAlertAudioController.stop(todoId)
        StrongAlertOverlayController.dismiss(todoId)
        cancelReminderNotification(context, notificationIdFor(todoId))
    }

    /**
     * Dismisses already-posted status-bar reminder notifications (and any active strong-alert audio/overlay)
     * whose todo has been completed (including recurring "complete this cycle"), finished permanently,
     * deleted, snoozed, rescheduled, or cleared — whether locally or via cross-device Drive sync.
     */
    fun cancelStaleReminderNotifications(context: Context, data: TodoData, hidden: Set<String> = emptySet()) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val activeIds = runCatching { nm.activeNotifications.map { it.id }.toSet() }.getOrNull()
        val idsToCancel = computeNotificationIdsToCancel(data.todos, activeIds, hidden)
        for (id in idsToCancel) {
            runCatching { nm.cancel(id) }
        }
        val activeAlarmTodoId = StrongAlertAudioController.activeTodoIdOrNull()
        if (activeAlarmTodoId != null) {
            val matched = data.todos.firstOrNull { it.id == activeAlarmTodoId && it.id !in hidden }
            if (!activeAlarmTodoId.startsWith("test_reminder_") &&
                (matched == null || !matched.strongAlert || shouldClearTodoNotification(matched))
            ) {
                cancelReminderNotification(context, notificationIdFor(activeAlarmTodoId))
                StrongAlertAudioController.stop(activeAlarmTodoId)
                StrongAlertOverlayController.dismiss(activeAlarmTodoId)
            }
        }
    }

    internal fun shouldClearTodoNotification(todo: Todo): Boolean {
        if (todo.deletedAt != null || todo.done) return true
        val rem = todo.reminder ?: return true
        return rem.lastFiredAt == null
    }

    internal fun computeNotificationIdsToCancel(
        todos: List<Todo>,
        activeNotificationIds: Set<Int>?,
        hidden: Set<String> = emptySet(),
    ): Set<Int> {
        if (activeNotificationIds != null && activeNotificationIds.isEmpty()) return emptySet()
        val keepIds = todos
            .asSequence()
            .filter { it.id !in hidden && !shouldClearTodoNotification(it) }
            .map { notificationIdFor(it.id) }
            .toSet()
        val staleIds = todos
            .asSequence()
            .filter { it.id in hidden || shouldClearTodoNotification(it) }
            .map { notificationIdFor(it.id) }
            .filter { it !in keepIds }
            .toSet()
        return if (activeNotificationIds != null) {
            staleIds.intersect(activeNotificationIds)
        } else {
            staleIds
        }
    }

    fun notificationIdFor(todoId: String): Int {
        val id = (todoId.hashCode() and 0x0FFFFFFF) + 2000
        // Keep the two historical, untagged reflection IDs exclusive to reflections.
        return if (id == REFLECTION_ID || id == REFLECTION_TEST_ID) -id else id
    }
}
