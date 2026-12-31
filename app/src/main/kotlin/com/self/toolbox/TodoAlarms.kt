package com.self.toolbox

import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

internal const val CHANNEL = "workspace-todo-v2"
internal const val LEGACY_ALARM_CHANNEL = "workspace-todo-alarm-v2"
internal const val LEGACY_RING_CHANNEL = "workspace-todo-ring"
internal const val RING_CHANNEL = "workspace-todo-ring-v2"
internal const val COMPLETE_RING = "com.self.toolbox.COMPLETE_RING"
internal const val COMPLETE_MISSED = "com.self.toolbox.COMPLETE_MISSED"
internal const val SNOOZE_MISSED = "com.self.toolbox.SNOOZE_MISSED"
internal const val EXTRA_TODO_ID = "todoId"
internal const val EXTRA_OPEN_TODO_ID = "openTodoId"
internal const val EXTRA_TASK_AT = "taskAt"
internal const val TEST_ALARM_ID = "__toolbox_test_alarm__"

private const val NORMAL_ID = 8117
private const val ALARM_ID = 8118
private const val TEST_ID = 8120
private const val FIRE = "com.self.toolbox.TODO_DUE"
private const val FIRE_TEST = "com.self.toolbox.TODO_TEST_ALARM"

internal data class DueTodo(
    val id: String,
    val text: String,
    val at: Long,
    val strong: Boolean = false,
    val clockText: String = "",
    val recurring: Boolean = false,
    val repeatLabel: String? = null,
    val nextLabel: String? = null,
    val isTest: Boolean = false,
)

// Expand only the delivery window and the next occurrence. Never write a synthetic series to disk.
internal fun dueTodos(state: JsonObject, zone: ZoneId = ZoneId.systemDefault(), since: Long = System.currentTimeMillis()): List<DueTodo> {
    val today = Instant.ofEpochMilli(since).atZone(zone).toLocalDate()
    return state.getValue("todos").jsonArray.flatMap { value ->
        val row = value as? JsonObject ?: return@flatMap emptyList()
        if (row["deleted"] != JsonPrimitive(false) || row["done"] != JsonPrimitive(false)) return@flatMap emptyList()
        runCatching {
            val day = LocalDate.parse(row.getValue("day").jsonPrimitive.content)
            val clock = row.getValue("time").jsonPrimitive.content
            require(clock.length == 5)
            val time = LocalTime.parse(clock)
            val id = row.getValue("id").jsonPrimitive.content
            val text = row.getValue("text").jsonPrimitive.content
            val strong = row["strongAlert"] == JsonPrimitive(true)
            val c = row["cycle"] as? JsonObject
            val repeatLabel = formatRepeatSummary(c)

            fun task(d: LocalDate, next: LocalDate? = null) = DueTodo(
                id = id,
                text = text,
                at = d.atTime(time).atZone(zone).toInstant().toEpochMilli(),
                strong = strong,
                clockText = clock,
                recurring = c != null,
                repeatLabel = repeatLabel,
                nextLabel = next?.let { formatNextScheduleLabel(it, clock, d) },
            )

            if (c == null) return@runCatching listOf(task(day))
            val first = advanceRecurrence(day, c, today) ?: return@runCatching emptyList()
            val second = followingRecurrence(day, c, first) ?: return@runCatching listOf(task(first))
            val third = followingRecurrence(day, c, second)
            buildList {
                add(task(first, second))
                add(task(second, third))
                if (third != null) add(task(third, followingRecurrence(day, c, third)))
            }
        }.getOrElse { emptyList() }
    }
}

internal class TodoAlarms(private val app: ToolboxApplication) {
    private val alarms = app.getSystemService(AlarmManager::class.java)
    private val notices = app.getSystemService(NotificationManager::class.java)
    private val prefs = app.getSharedPreferences("workspace-alarms", Context.MODE_PRIVATE)
    private val packageUri = Uri.parse("package:" + app.packageName)
    private fun exact() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()

    private fun openIntent(todoId: String? = null, reqCode: Int = NORMAL_ID): PendingIntent {
        val intent = Intent(app, ToolboxActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (!todoId.isNullOrBlank()) {
                putExtra(EXTRA_OPEN_TODO_ID, todoId)
                data = Uri.parse("toolbox-open://todo/$todoId")
            }
        }
        return PendingIntent.getActivity(app, reqCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private val open by lazy { openIntent() }

    // Stable 32-char lowercase hex actor ID for native completion vector clocks (matches model.js).
    fun nativeActor(): String {
        val existing = prefs.getString("native_actor", null)
        if (existing != null && Regex("^[a-f0-9]{32}$").matches(existing)) return existing
        val created = randomHexId()
        prefs.edit().putString("native_actor", created).commit()
        return created
    }

    var showTitleOnLockScreen: Boolean
        get() = prefs.getBoolean("lock_screen_show_title", true)
        set(value) { prefs.edit().putBoolean("lock_screen_show_title", value).apply() }

    var overlayPopupEnabled: Boolean
        get() = prefs.getBoolean("overlay_popup_enabled", true)
        set(value) { prefs.edit().putBoolean("overlay_popup_enabled", value).apply() }

    fun overlayAllowed(): Boolean = Settings.canDrawOverlays(app)

    // RING_CHANNEL v2 uses a 100ms silent WAV cue so Android 10-15 / OEM ROMs classify it as
    // interruptive and ALWAYS show the floating Heads-Up banner when the screen is unlocked,
    // without playing any audible sound over StrongAlarmService's real USAGE_ALARM ringtone.
    private val channels by lazy {
        runCatching { notices.deleteNotificationChannel(LEGACY_RING_CHANNEL) }
        notices.createNotificationChannel(NotificationChannel(CHANNEL, "待办提醒", NotificationManager.IMPORTANCE_HIGH))
        val cueUri = Uri.parse("android.resource://${app.packageName}/${R.raw.alarm_heads_up_cue}")
        val cueAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        notices.createNotificationChannel(NotificationChannel(RING_CHANNEL, "闹钟强提醒", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "强提醒响铃时在顶部弹出横幅并提供一键完成、推迟与停响按钮"
            setSound(cueUri, cueAttrs)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setBypassDnd(true)
        })
    }

    private fun blocked(id: String) = notices.getNotificationChannel(id)?.importance == NotificationManager.IMPORTANCE_NONE

    private fun restrictedAlarmChannel(): String? {
        val old = notices.getNotificationChannel(LEGACY_ALARM_CHANNEL)
        if (old != null && (old.importance < NotificationManager.IMPORTANCE_DEFAULT || old.sound == null))
            return LEGACY_ALARM_CHANNEL
        val channel = notices.getNotificationChannel(RING_CHANNEL)
        return RING_CHANNEL.takeIf { channel == null || channel.importance < NotificationManager.IMPORTANCE_HIGH }
    }

    fun fullScreenAllowed() = Build.VERSION.SDK_INT < 34 || notices.canUseFullScreenIntent()

    fun alarmVolume(): Int = app.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_ALARM)

    fun access(): String {
        channels
        return when {
            !notices.areNotificationsEnabled() -> "notifications"
            blocked(CHANNEL) -> "ordinary"
            !exact() -> "exact"
            restrictedAlarmChannel() != null -> "strong"
            !fullScreenAllowed() -> "fullscreen"
            alarmVolume() == 0 -> "volume"
            else -> "ready"
        }
    }

    fun diagnostics(): JsonObject {
        channels
        val summary = access()
        return buildJsonObject {
            put("summary", JsonPrimitive(summary))
            put("notifications", JsonPrimitive(notices.areNotificationsEnabled()))
            put("ordinary", JsonPrimitive(!blocked(CHANNEL)))
            put("exact", JsonPrimitive(exact()))
            put("strong", JsonPrimitive(restrictedAlarmChannel() == null))
            put("fullscreen", JsonPrimitive(fullScreenAllowed()))
            put("overlayGranted", JsonPrimitive(overlayAllowed()))
            put("overlayEnabled", JsonPrimitive(overlayPopupEnabled))
            put("lockScreenShowTitle", JsonPrimitive(showTitleOnLockScreen))
            put("volumeOk", JsonPrimitive(alarmVolume() > 0))
            put("alarmVolume", JsonPrimitive(alarmVolume()))
        }
    }

    fun settings(activity: Activity, target: String? = null) {
        val key = target?.takeIf { it.isNotBlank() } ?: access()
        val page = when (key) {
            "ordinary" -> Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL)
            "strong" -> Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, restrictedAlarmChannel() ?: RING_CHANNEL)
            "exact" -> Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri)
            "fullscreen" -> if (Build.VERSION.SDK_INT >= 34)
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri) else Intent(Settings.ACTION_SETTINGS)
            "overlay" -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri)
            "volume" -> Intent(Settings.ACTION_SOUND_SETTINGS)
            else -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
        }
        runCatching { activity.startActivity(page) }.onFailure {
            activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
        }
    }

    @SuppressLint("ScheduleExactAlarm")
    fun scheduleTestAlarm(delayMs: Long = 3_000L) {
        channels
        val at = System.currentTimeMillis() + delayMs
        val pending = PendingIntent.getBroadcast(
            app, TEST_ID, Intent(app, TodoAlarmReceiver::class.java).setAction(FIRE_TEST),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (exact() && runCatching {
            alarms.setAlarmClock(AlarmManager.AlarmClockInfo(at, open), pending)
        }.isSuccess) return
        if (exact() && runCatching {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }.isSuccess) return
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
    }

    fun startTestRingNow() {
        channels
        val now = System.currentTimeMillis()
        val clock = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        val demo = DueTodo(
            id = TEST_ALARM_ID,
            text = "强提醒自测（点击完成不会修改真实待办）",
            at = now,
            strong = true,
            clockText = clock,
            recurring = true,
            repeatLabel = "试响演示",
            nextLabel = "明天 $clock",
            isTest = true,
        )
        app.ringing.start(listOf(demo))
    }

    // Separate tokens: an earlier ordinary reminder must never hide the phone's next alarm.
    @SuppressLint("ScheduleExactAlarm")
    private fun schedule(at: Long, strong: Boolean) {
        val pending = PendingIntent.getBroadcast(app, if (strong) ALARM_ID else NORMAL_ID,
            Intent(app, TodoAlarmReceiver::class.java).setAction(FIRE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (at == 0L) return alarms.cancel(pending)
        if (exact()) {
            if (strong && runCatching {
                alarms.setAlarmClock(AlarmManager.AlarmClockInfo(at, open), pending)
            }.isSuccess) return
            if (runCatching {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            }.isSuccess) return
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
    }

    // Serialized with saves, refresh broadcasts and snooze actions. Persist only occurrence
    // keys, not titles; revalidate against the current workspace even after a cold start.
    fun update(
        state: JsonObject?,
        force: Boolean = false,
        snooze: List<DueTodo> = emptyList(),
        clearSnoozeIds: Set<String> = emptySet(),
    ) {
        if (app.recovery.maintenance || state == null) return
        val now = System.currentTimeMillis()
        val previous = prefs.getLong("next", 0L)
        val priorSnoozes = readSnoozes(prefs.getString("snoozes", null))
            .filterNot { it.id in clearSnoozeIds }
        val pending = priorSnoozes + snooze.filterNot { it.isTest }.map { Snooze(it.id, it.at, now + SNOOZE_MS) }
        val since = minOf(now, previous.takeIf { it > 0 } ?: now,
            pending.minOfOrNull { it.at } ?: now, app.ringing.value?.tasks?.filterNot { it.isTest }?.minOfOrNull { it.at } ?: now)
        val tasks = dueTodos(state, since = maxOf(now - DAY_MS, since))
        app.ringing.reconcile(tasks)
        val plan = alarmPlan(tasks, now, previous, pending)
        val regularChanged = prefs.getLong("regular", -1L) != plan.regular
        val strongChanged = prefs.getLong("strong", -1L) != plan.strong
        if (!force && !regularChanged && !strongChanged && plan.snoozes == priorSnoozes && snooze.isEmpty() && clearSnoozeIds.isEmpty()) return

        if (force || regularChanged) schedule(plan.regular, false)
        if (force || strongChanged) schedule(plan.strong, true)
        prefs.edit().putLong("regular", plan.regular).putLong("strong", plan.strong)
            .putLong("next", plan.next).putString("snoozes", writeSnoozes(plan.snoozes)).commit()

        if (!notices.areNotificationsEnabled()) return
        channels
        plan.notifications.forEach { notify(it, quiet = it.strong && app.inCall()) }
        if (plan.ring.isNotEmpty()) {
            val quiet = restrictedAlarmChannel() != null || app.inCall()
            if (quiet || !app.ringing.start(plan.ring)) plan.ring.forEach { notify(it, quiet) }
        }
    }

    fun cancelMissedNotification(todoId: String) {
        runCatching { notices.cancel(todoId, NORMAL_ID) }
    }

    @SuppressLint("MissingPermission")
    fun notify(task: DueTodo, quiet: Boolean = false) {
        if (task.isTest) return
        val reqSeed = task.id.hashCode() and 0x7fff
        val completeIntent = PendingIntent.getBroadcast(
            app, reqSeed * 3 + 1,
            Intent(app, TodoAlarmReceiver::class.java).setAction(COMPLETE_MISSED)
                .setData(Uri.parse("toolbox-missed://${task.id}"))
                .putExtra(EXTRA_TODO_ID, task.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val snoozeIntent = PendingIntent.getBroadcast(
            app, reqSeed * 3 + 2,
            Intent(app, TodoAlarmReceiver::class.java).setAction(SNOOZE_MISSED)
                .setData(Uri.parse("toolbox-missed-snz://${task.id}"))
                .putExtra(EXTRA_TODO_ID, task.id)
                .putExtra(EXTRA_TASK_AT, task.at),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val completeLabel = if (task.recurring && task.nextLabel != null) "✓ 完成 (下次 ${task.nextLabel})" else "✓ 完成"
        val notice = androidx.core.app.NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_todo)
            .setContentTitle(if (task.strong) "错过的强提醒" else "待办提醒")
            .setContentText(task.text.take(240))
            .setContentIntent(openIntent(task.id, reqSeed * 3))
            .setAutoCancel(true).setWhen(task.at)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(if (showTitleOnLockScreen) androidx.core.app.NotificationCompat.VISIBILITY_PUBLIC else androidx.core.app.NotificationCompat.VISIBILITY_PRIVATE)
            .setSilent(quiet)
            .addAction(0, completeLabel, completeIntent)
            .apply {
                if (task.strong) addAction(0, "推迟 10 分", snoozeIntent)
            }
            .build()
        runCatching { notices.notify(task.id, NORMAL_ID, notice) }
    }
}

internal fun formatCompletionToast(completed: List<CompletedTodoInfo>): String? {
    if (completed.isEmpty()) return null
    val today = LocalDate.now()
    if (completed.size == 1) {
        val item = completed.first()
        if (item.id == TEST_ALARM_ID) return "试响完成 ✓（演示任务未修改实际待办）"
        val nextText = item.nextDay?.let { formatNextScheduleLabel(it, item.time, today) }
        return if (item.recurring && nextText != null) {
            "已完成「${item.text.take(18)}」，下次 $nextText"
        } else {
            "已完成「${item.text.take(24)}」"
        }
    }
    val recurCount = completed.count { it.recurring }
    return if (recurCount > 0) "已完成 ${completed.size} 项待办（$recurCount 项已自动排到下次）"
    else "已完成 ${completed.size} 项待办"
}

class TodoAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as ToolboxApplication
        val action = intent.action ?: return

        if (action == FIRE_TEST) {
            app.alarms.startTestRingNow()
            return
        }

        if (action == COMPLETE_RING) {
            val singleId = intent.getStringExtra(EXTRA_TODO_ID)
            val batch = if (singleId.isNullOrBlank()) {
                app.ringing.take(intent.dataString) ?: return
            } else {
                app.ringing.value?.takeIf { it.token == intent.dataString } ?: return
            }
            val ids = if (singleId.isNullOrBlank()) batch.tasks.map { it.id }.toSet() else setOf(singleId)
            val pending = goAsync()
            app.localIo.launch {
                try {
                    val done = app.completeAlarmTodos(ids, dismissBatchToken = if (singleId.isNullOrBlank()) batch.token else null)
                    formatCompletionToast(done)?.let { msg ->
                        Handler(Looper.getMainLooper()).post { Toast.makeText(app, msg, Toast.LENGTH_SHORT).show() }
                    }
                } finally {
                    pending.finish()
                }
            }
            return
        }

        if (action == COMPLETE_MISSED) {
            val todoId = intent.getStringExtra(EXTRA_TODO_ID) ?: return
            app.alarms.cancelMissedNotification(todoId)
            val pending = goAsync()
            app.localIo.launch {
                try {
                    val done = app.completeAlarmTodos(setOf(todoId))
                    formatCompletionToast(done)?.let { msg ->
                        Handler(Looper.getMainLooper()).post { Toast.makeText(app, msg, Toast.LENGTH_SHORT).show() }
                    }
                } finally {
                    pending.finish()
                }
            }
            return
        }

        if (action == SNOOZE_MISSED) {
            val todoId = intent.getStringExtra(EXTRA_TODO_ID) ?: return
            val taskAt = intent.getLongExtra(EXTRA_TASK_AT, 0L)
            app.alarms.cancelMissedNotification(todoId)
            if (taskAt <= 0L) return
            val pending = goAsync()
            app.localIo.launch {
                try {
                    app.refreshAlarms(listOf(DueTodo(todoId, "", taskAt, strong = true)))
                    Handler(Looper.getMainLooper()).post { Toast.makeText(app, "已推迟 10 分钟强提醒", Toast.LENGTH_SHORT).show() }
                } finally {
                    pending.finish()
                }
            }
            return
        }

        val snooze = when (action) {
            STOP_RING, SNOOZE_RING -> {
                val session = app.ringing.take(intent.dataString) ?: return
                if (action == STOP_RING) return
                session.tasks
            }
            FIRE, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> emptyList()
            else -> return
        }
        // AlarmManager's wake lock only covers onReceive, not the asynchronous disk read.
        val wake = if (action == FIRE) {
            app.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Toolbox:ReadAlarms").apply { acquire(10_000L) }
        } else null
        val pending = goAsync()
        app.localIo.launch {
            try {
                app.refreshAlarms(snooze)
                if (action == SNOOZE_RING && snooze.isNotEmpty()) {
                    Handler(Looper.getMainLooper()).post { Toast.makeText(app, "已推迟 10 分钟强提醒", Toast.LENGTH_SHORT).show() }
                }
            } finally {
                pending.finish()
                if (wake?.isHeld == true) wake.release()
            }
        }
    }
}
