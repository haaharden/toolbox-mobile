package com.self.toolbox

import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

internal const val CHANNEL = "workspace-todo-v2"
internal const val LEGACY_ALARM_CHANNEL = "workspace-todo-alarm-v2"
internal const val RING_CHANNEL = "workspace-todo-ring"
private const val NORMAL_ID = 8117
private const val ALARM_ID = 8118
private const val FIRE = "com.self.toolbox.TODO_DUE"

internal data class DueTodo(val id: String, val text: String, val at: Long, val strong: Boolean = false)

// Expand only the delivery window and the next occurrence. Never write a synthetic series to disk.
internal fun dueTodos(state: JsonObject, zone: ZoneId = ZoneId.systemDefault(), since: Long = System.currentTimeMillis()): List<DueTodo> =
    state.getValue("todos").jsonArray.flatMap { value ->
        val row = value as? JsonObject ?: return@flatMap emptyList()
        if (row["deleted"] != JsonPrimitive(false) || row["done"] != JsonPrimitive(false)) return@flatMap emptyList()
        runCatching {
            val day = LocalDate.parse(row.getValue("day").jsonPrimitive.content)
            val clock = row.getValue("time").jsonPrimitive.content
            require(clock.length == 5)
            val time = LocalTime.parse(clock)
            fun task(d: LocalDate) = DueTodo(row.getValue("id").jsonPrimitive.content,
                row.getValue("text").jsonPrimitive.content, d.atTime(time).atZone(zone).toInstant().toEpochMilli(),
                row["strongAlert"] == JsonPrimitive(true))
            val c = row["cycle"] as? JsonObject ?: return@runCatching listOf(task(day))
            val anchor = LocalDate.parse(c.getValue("anchor").jsonPrimitive.content)
            val interval = c.getValue("interval").jsonPrimitive.long.also { require(it in 1..999) }
            val kind = c.getValue("kind").jsonPrimitive.content
            val weekdays = c.getValue("weekdays").jsonArray.map { it.jsonPrimitive.long }
                .ifEmpty { listOf(anchor.dayOfWeek.value.toLong() % 7) }
            fun advance(from: LocalDate): LocalDate {
                val start = maxOf(day, anchor, from)
                fun aligned(base: LocalDate, step: Long): LocalDate {
                    val diff = start.toEpochDay() - base.toEpochDay()
                    return base.plusDays(maxOf(0L, (diff + step - 1) / step) * step)
                }
                return when (kind) {
                    "daily" -> aligned(anchor, interval)
                    "weekly" -> {
                        val mon = anchor.minusDays(anchor.dayOfWeek.value - 1L)
                        weekdays.minOf { aligned(mon.plusDays((it + 6) % 7), interval * 7) }
                    }
                    "monthly", "yearly" -> {
                        val months = interval * if (kind == "yearly") 12 else 1
                        val delta = (start.year - anchor.year) * 12L + start.monthValue - anchor.monthValue
                        val offset = delta / months * months
                        val d = anchor.plusMonths(offset)
                        if (d < start) anchor.plusMonths(offset + months) else d
                    }
                    else -> error("Invalid recurrence")
                }
            }
            val first = advance(Instant.ofEpochMilli(since).atZone(zone).toLocalDate())
            val second = advance(first.plusDays(1))
            listOf(task(first), task(second), task(advance(second.plusDays(1))))
        }.getOrElse { emptyList() }
    }

internal class TodoAlarms(private val app: ToolboxApplication) {
    private val alarms = app.getSystemService(AlarmManager::class.java)
    private val notices = app.getSystemService(NotificationManager::class.java)
    private val prefs = app.getSharedPreferences("workspace-alarms", Context.MODE_PRIVATE)
    private val packageUri = Uri.parse("package:" + app.packageName)
    private fun exact() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
    private val open by lazy {
        PendingIntent.getActivity(app, NORMAL_ID, Intent(app, ToolboxActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    // One-shot notifications keep their original channel. The foreground notification is
    // only a control surface: never play a second ringtone over the service's alarm audio.
    private val channels by lazy {
        notices.createNotificationChannel(NotificationChannel(CHANNEL, "待办提醒", NotificationManager.IMPORTANCE_HIGH))
        notices.createNotificationChannel(NotificationChannel(RING_CHANNEL, "闹钟强提醒", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "强提醒响铃时显示停止和推迟按钮，使用手机闹钟音量"
            setSound(null, null)
            enableVibration(false)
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

    fun access(): String {
        channels
        return when {
            !notices.areNotificationsEnabled() -> "notifications"
            blocked(CHANNEL) -> "ordinary"
            !exact() -> "exact"
            restrictedAlarmChannel() != null -> "strong"
            !fullScreenAllowed() -> "fullscreen"
            app.getSystemService(android.media.AudioManager::class.java)
                .getStreamVolume(android.media.AudioManager.STREAM_ALARM) == 0 -> "volume"
            else -> "ready"
        }
    }

    fun settings(activity: Activity) {
        val page = when (access()) {
            "ordinary", "strong" -> Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, if (blocked(CHANNEL)) CHANNEL else restrictedAlarmChannel())
            "exact" -> Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri)
            "fullscreen" -> if (Build.VERSION.SDK_INT >= 34)
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri) else Intent(Settings.ACTION_SETTINGS)
            "volume" -> Intent(Settings.ACTION_SOUND_SETTINGS)
            else -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
        }
        runCatching { activity.startActivity(page) }.onFailure {
            activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
        }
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
    fun update(state: JsonObject?, force: Boolean = false, snooze: List<DueTodo> = emptyList()) {
        if (app.recovery.maintenance || state == null) return
        val now = System.currentTimeMillis()
        val previous = prefs.getLong("next", 0L)
        val pending = readSnoozes(prefs.getString("snoozes", null)) +
            snooze.map { Snooze(it.id, it.at, now + SNOOZE_MS) }
        val since = minOf(now, previous.takeIf { it > 0 } ?: now,
            pending.minOfOrNull { it.at } ?: now, app.ringing.value?.tasks?.minOfOrNull { it.at } ?: now)
        val tasks = dueTodos(state, since = maxOf(now - DAY_MS, since))
        app.ringing.reconcile(tasks)
        val plan = alarmPlan(tasks, now, previous, pending)
        val regularChanged = prefs.getLong("regular", -1L) != plan.regular
        val strongChanged = prefs.getLong("strong", -1L) != plan.strong
        if (!force && !regularChanged && !strongChanged && plan.snoozes == pending && snooze.isEmpty()) return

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

    @SuppressLint("MissingPermission")
    fun notify(task: DueTodo, quiet: Boolean = false) {
        val notice = androidx.core.app.NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_todo)
            .setContentTitle(if (task.strong) "错过的强提醒" else "待办提醒").setContentText(task.text.take(240))
            .setContentIntent(open).setAutoCancel(true).setWhen(task.at)
            .setCategory(Notification.CATEGORY_REMINDER).setSilent(quiet).build()
        runCatching { notices.notify(task.id, NORMAL_ID, notice) }
    }
}

class TodoAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as ToolboxApplication
        val snooze = when (intent.action) {
            STOP_RING, SNOOZE_RING -> {
                val session = app.ringing.take(intent.dataString) ?: return
                if (intent.action == STOP_RING) return
                session.tasks
            }
            FIRE, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> emptyList()
            else -> return
        }
        // AlarmManager's wake lock only covers onReceive, not the asynchronous disk read.
        val wake = if (intent.action == FIRE) {
            app.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Toolbox:ReadAlarms").apply { acquire(10_000L) }
        } else null
        val pending = goAsync()
        app.localIo.launch {
            try {
                app.refreshAlarms(snooze)
            } finally {
                pending.finish()
                if (wake?.isHeld == true) wake.release()
            }
        }
    }
}
