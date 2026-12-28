package com.self.toolbox

import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

private const val CHANNEL = "workspace-todo-v2"
private const val STRONG_CHANNEL = "workspace-todo-alarm-v2"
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
    private fun exact() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
    private fun noticesAllowed() = notices.areNotificationsEnabled() &&
        notices.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    fun access(): String = when {
        !noticesAllowed() -> "notifications"
        !exact() -> "exact"
        else -> "ready"
    }

    fun settings(activity: Activity) {
        val page = if (!noticesAllowed())
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
        else Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + app.packageName))
        runCatching { activity.startActivity(page) }.onFailure {
            activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + app.packageName)))
        }
    }

    private fun token(at: Long) = PendingIntent.getBroadcast(app, 8117,
        Intent(app, TodoAlarmReceiver::class.java).setAction(FIRE).putExtra("at", at),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    // Called on localIo only. One alarm wakes the app for the next minute with any due tasks.
    // Keep titles in the library; no user text goes into the alarm or log.
    @SuppressLint("ScheduleExactAlarm", "MissingPermission")
    fun update(state: JsonObject?, force: Boolean = false) {
        if (app.recovery.maintenance || state == null) return
        val now = System.currentTimeMillis()
        val previous = prefs.getLong("next", 0L)
        val tasks = dueTodos(state, since = if (previous in 1..now) maxOf(previous, now - 86400000L) else now)
        val next = tasks.filter { it.at > now }.minOfOrNull { it.at } ?: 0L
        if (!force && next == previous && (previous == 0L || previous > now)) return
        if (previous in 1..now && notices.areNotificationsEnabled()) {
            val due = tasks.filter { it.at in maxOf(previous, now - 86400000L)..now }
            if (due.isNotEmpty()) {
                notices.createNotificationChannel(NotificationChannel(CHANNEL, "待办提醒", NotificationManager.IMPORTANCE_HIGH))
                if (due.any { it.strong }) {
                    notices.createNotificationChannel(NotificationChannel(STRONG_CHANNEL, "待办强提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                        setSound(Settings.System.DEFAULT_ALARM_ALERT_URI, android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                        enableVibration(true)
                    })
                }
                val open = PendingIntent.getActivity(app, 8117, Intent(app, ToolboxActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                for (task in due) {
                    val notice = Notification.Builder(app, if (task.strong) STRONG_CHANNEL else CHANNEL)
                        .setSmallIcon(R.drawable.ic_stat_todo)
                        .setContentTitle("待办提醒").setContentText(task.text.take(240))
                        .setContentIntent(open).setAutoCancel(true).setWhen(task.at)
                        .setCategory(if (task.strong) Notification.CATEGORY_ALARM else Notification.CATEGORY_REMINDER).build()
                    notices.notify(task.id, 8117, notice)
                }
            }
        }
        val pending = token(next)
        if (next == 0L) alarms.cancel(pending)
        else if (!exact() || runCatching {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pending)
        }.isFailure) alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pending)
        prefs.edit().putLong("next", next).commit()
        android.util.Log.i("ToolboxAlarms", "scheduled=" + (next != 0L) + " access=" + access())
    }
}

class TodoAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in setOf(FIRE, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED,
                AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)) return
        val app = context.applicationContext as ToolboxApplication
        val pending = goAsync()
        app.localIo.launch {
            try { app.refreshAlarms() } finally { pending.finish() }
        }
    }
}
