package com.self.phonetodo.reminder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.self.phonetodo.data.UsageRepository
import com.self.phonetodo.model.MealType
import com.self.phonetodo.model.PhoneTodoComponentNames
import com.self.phonetodo.model.RepeatKind
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.TodoData
import com.self.toolbox.pluginapi.HostComponentBridge
import com.self.toolbox.pluginapi.HostResourceIds
import com.self.toolbox.pluginapi.HostStrongAlertState

object NotificationHelper {

    const val CHANNEL_REMINDER = "phone_todo_reminder_v2"
    const val CHANNEL_STRONG_ALERT = "phone_todo_strong_alert_v3"
    const val CHANNEL_UNLOCK_FALLBACK = "phone_todo_unlock_fallback_v2"

    private const val LEGACY_NOTIFICATION_ID_FOREGROUND = 1001
    const val NOTIFICATION_ID_UNLOCK_FALLBACK = 1002
    const val NOTIFICATION_ID_MEMO_TIDY = 1004
    private const val NOTIFICATION_ID_MEAL_BASE = 1100
    private const val BRAND_COLOR = 0xFF0F6B5B.toInt()
    internal const val STRONG_ALERT_MAX_DELAY_MS = 30 * 60_000L

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // Remove all legacy persistent service notifications & stale channels cleanly
        runCatching { nm.cancel(LEGACY_NOTIFICATION_ID_FOREGROUND) }
        runCatching { nm.deleteNotificationChannel("phone_todo_persistent_v2") }
        runCatching { nm.deleteNotificationChannel("phone_todo_persistent_v3") }
        runCatching { nm.deleteNotificationChannel("phone_todo_strong_alert_v2") }

        val unlockFallback = NotificationChannel(
            CHANNEL_UNLOCK_FALLBACK,
            "解锁顶部提醒（悬浮窗备用）",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "当未开启悬浮窗权限时，每次解锁以系统顶部横幅通知形式显示今日解锁与用机时长"
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val reminder = NotificationChannel(
            CHANNEL_REMINDER,
            "待办准点提醒",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "待办到期时的横幅与铃声通知"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 250, 150, 250)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        // Keep channel non-silent + IMPORTANCE_HIGH + BYPASS_DND so HyperOS never demotes heads-up/lockscreen alerts;
        // continuous looping USAGE_ALARM audio & vibration are driven directly by StrongAlertAudioController.
        val chimeSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val strong = NotificationChannel(
            CHANNEL_STRONG_ALERT,
            "重要待办强提醒（闹钟级）",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "锁屏亮屏与弹窗响铃强提醒，绝不错过重要事项"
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

        nm.createNotificationChannel(unlockFallback)
        nm.createNotificationChannel(reminder)
        nm.createNotificationChannel(strong)
    }

    private fun smallIconRes(): Int =
        HostResourceIds.todoNotificationIconRes.takeIf { it != 0 }
            ?: android.R.drawable.ic_popup_reminder

    fun showUnlockFallbackNotification(
        context: Context,
        unlocks: Int,
        screenMillis: Long,
        needsOverlayPermission: Boolean,
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val openIntent = PendingIntent.getActivity(
            context,
            1002,
            Intent().apply {
                setClassName(context.packageName, PhoneTodoComponentNames.MAIN_ACTIVITY)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(PhoneTodoComponentNames.EXTRA_OPEN_TAB, "stats")
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val timeStr = UsageRepository.formatDurationShort(screenMillis)
        val builder = NotificationCompat.Builder(context, CHANNEL_UNLOCK_FALLBACK)
            .setSmallIcon(smallIconRes())
            .setColor(BRAND_COLOR)
            .setContentTitle("今日第 $unlocks 次解锁 · 已用 $timeStr")
            .setContentText(if (needsOverlayPermission) "开启悬浮窗后将直接以顶部轻量胶囊弹出" else "点击查看今日用机统计")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setTimeoutAfter(4_500L)
            .setContentIntent(openIntent)

        if (needsOverlayPermission) {
            val grantIntent = PendingIntent.getActivity(
                context,
                1003,
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, "开启悬浮窗", grantIntent)
        }

        runCatching { nm.notify(NOTIFICATION_ID_UNLOCK_FALLBACK, builder.build()) }
    }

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
        late: Boolean = false,
        delayMs: Long = if (late) 91_000L else 0L,
    ) {
        val appCtx = context.applicationContext
        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as PowerManager
        val notifId = notificationIdFor(todo.id)
        val triggerStrong = shouldTriggerStrongAlert(todo.strongAlert, delayMs)
        val wasScreenOn = pm.isInteractive

        val openAppIntent = PendingIntent.getActivity(
            appCtx,
            notifId,
            Intent().apply {
                setClassName(appCtx.packageName, PhoneTodoComponentNames.MAIN_ACTIVITY)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra("todoId", todo.id)
            },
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

        val channel = if (triggerStrong) CHANNEL_STRONG_ALERT else CHANNEL_REMINDER
        val title = when {
            triggerStrong && late -> "重要待办强提醒（稍晚送达）"
            triggerStrong -> "重要待办强提醒"
            late -> "错过的待办提醒"
            else -> "待办提醒"
        }

        val isRecurring = todo.reminder != null && todo.reminder.repeat.kind != RepeatKind.NONE
        val doneActionLabel = if (isRecurring) "完成本次" else "标记完成"

        val builder = NotificationCompat.Builder(appCtx, channel)
            .setSmallIcon(smallIconRes())
            .setColor(BRAND_COLOR)
            .setContentTitle(title)
            .setContentText(todo.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(todo.text))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(notificationCategoryForReminder())
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setLocalOnly(false)
            .setOngoing(isStrongAlertNotificationOngoing())
            .setAutoCancel(true)
            .setContentIntent(openAppIntent)
            .addAction(0, doneActionLabel, doneIntent)
            .addAction(0, "推迟 10 分钟", snoozeIntent)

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
            builder.setFullScreenIntent(fullScreenIntent, true)
            builder.addAction(0, "关闭响铃", dismissAlarmIntent)
        }

        runCatching { nm.notify(notifId, builder.build()) }

        if (triggerStrong && strongActivityIntent != null) {
            StrongAlertAudioController.start(appCtx, todo.id)
            val launchDelayMs = if (wasScreenOn) 0L else 250L
            val launchAction = {
                if (StrongAlertAudioController.isActiveFor(todo.id)) {
                    StrongAlertAudioController.wakeScreenBriefly(appCtx)
                    runCatching { appCtx.startActivity(strongActivityIntent) }
                    mainHandler.postDelayed(
                        {
                            if (!HostStrongAlertState.isVisibleFor(todo.id) &&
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
    }

    fun showMemoTidyNotification(context: Context, title: String, body: String, id: Int = NOTIFICATION_ID_MEMO_TIDY, tab: String = "memos"): Boolean {
        val appCtx = context.applicationContext
        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.areNotificationsEnabled()) return false
        val channel = nm.getNotificationChannel(CHANNEL_REMINDER)
        if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) return false
        val openIntent = PendingIntent.getActivity(
            appCtx,
            id,
            Intent().apply {
                setClassName(appCtx.packageName, PhoneTodoComponentNames.MAIN_ACTIVITY)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(PhoneTodoComponentNames.EXTRA_OPEN_TAB, tab)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(appCtx, CHANNEL_REMINDER)
            .setSmallIcon(smallIconRes())
            .setColor(BRAND_COLOR)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setLocalOnly(false)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
        return runCatching { nm.notify(id, builder.build()) }.isSuccess
    }

    fun showMealReminderNotification(
        context: Context,
        mealType: MealType,
    ): Boolean {
        val appCtx = context.applicationContext
        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.areNotificationsEnabled()) return false
        val channel = nm.getNotificationChannel(CHANNEL_REMINDER)
        if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) return false

        val notifId = notificationIdForMeal(mealType)
        val openIntent = PendingIntent.getActivity(
            appCtx,
            notifId,
            Intent().apply {
                setClassName(appCtx.packageName, PhoneTodoComponentNames.MAIN_ACTIVITY)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra("toolbox_plugin", "todo")
                putExtra(PhoneTodoComponentNames.EXTRA_OPEN_TAB, "meals")
                putExtra(PhoneTodoComponentNames.EXTRA_MEAL_CAPTURE_TYPE, mealType.key)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = "${mealType.label}拍照提醒 · 点击直接拍照记录"
        val body = "拍一张${mealType.label}照片，自动压缩并同步至饮食记录"
        val builder = NotificationCompat.Builder(appCtx, CHANNEL_REMINDER)
            .setSmallIcon(smallIconRes())
            .setColor(BRAND_COLOR)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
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

    fun sendTestNotification(context: Context, strong: Boolean) {
        val sample = Todo(
            id = "test_reminder_${System.currentTimeMillis()}",
            text = if (strong) "重要待办强提醒测试：验证亮屏、响铃与强提醒弹窗" else "Phone ToDo 准点提醒通道正常",
            strongAlert = strong,
        )
        showTodoReminder(context, sample, late = false, delayMs = 0L)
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
    fun cancelStaleReminderNotifications(context: Context, data: TodoData) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val activeIds = runCatching { nm.activeNotifications.map { it.id }.toSet() }.getOrNull()
        val idsToCancel = computeNotificationIdsToCancel(data.todos, activeIds)
        for (id in idsToCancel) {
            runCatching { nm.cancel(id) }
        }
        val activeAlarmTodoId = StrongAlertAudioController.activeTodoIdOrNull()
        if (activeAlarmTodoId != null) {
            val matched = data.todos.firstOrNull { it.id == activeAlarmTodoId }
            if (matched != null && shouldClearTodoNotification(matched)) {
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
    ): Set<Int> {
        if (activeNotificationIds != null && activeNotificationIds.isEmpty()) return emptySet()
        val keepIds = todos
            .asSequence()
            .filter { !shouldClearTodoNotification(it) }
            .map { notificationIdFor(it.id) }
            .toSet()
        val staleIds = todos
            .asSequence()
            .filter { shouldClearTodoNotification(it) }
            .map { notificationIdFor(it.id) }
            .filter { it !in keepIds }
            .toSet()
        return if (activeNotificationIds != null) {
            staleIds.intersect(activeNotificationIds)
        } else {
            staleIds
        }
    }

    fun notificationIdFor(todoId: String): Int = (todoId.hashCode() and 0x0FFFFFFF) + 2000
}
