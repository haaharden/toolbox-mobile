package com.self.phonetodo.focus

import android.app.*
import com.self.phonetodo.reminder.ReminderEntry
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.self.phonetodo.domain.focus.*
import com.self.phonetodo.domain.NotificationRoute
import com.self.phonetodo.domain.focusCompletionEventKey
import com.self.phonetodo.model.PhoneTodoComponentNames
import com.self.toolbox.pluginapi.findToolboxService
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*

internal class FocusAlarm(private val context: Context) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    private val alarm = PendingIntent.getBroadcast(context, 6301, Intent(context, FocusReceiver::class.java), flags)
    private val channel = "focus.clock"
    private val deliveryPrefs = context.getSharedPreferences("focus-notification-events", Context.MODE_PRIVATE)
    private val surfaceLock = Any()
    private val focusSurfaces = mutableMapOf<Long, Boolean>()
    private var nextSurfaceToken = 0L
    @Volatile private var activityVisible = false
    var initialized = false
        private set

    /** Registers a card that is currently composed and can host the terminal action. */
    fun registerFocusSurface(canAct: Boolean): () -> Unit {
        val token = synchronized(surfaceLock) {
            val id = ++nextSurfaceToken
            focusSurfaces[id] = canAct
            id
        }
        if (canAct) {
            // If a background fallback was already posted, the newly visible card becomes
            // the single operation surface. Keep the alarm scheduled, but remove the duplicate UI.
            runCatching { manager.cancel(6301) }
        }
        return {
            synchronized(surfaceLock) { focusSurfaces.remove(token) }
        }
    }

    fun setActivityVisible(visible: Boolean) {
        activityVisible = visible
    }

    fun clearFocusSurfaces() {
        synchronized(surfaceLock) { focusSurfaces.clear() }
        activityVisible = false
    }

    private fun appCanAct(): Boolean = activityVisible && synchronized(surfaceLock) {
        focusSurfaces.values.any { it }
    }

    private fun alreadyDelivered(eventKey: String): Boolean = deliveryPrefs.contains(eventKey)

    private fun markDelivered(eventKey: String) {
        // This gate must survive an immediate process restart after the alarm callback.
        deliveryPrefs.edit().putLong(eventKey, System.currentTimeMillis()).commit()
    }
    private fun notification(entryId: Int = 6302) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(com.self.phonetodo.R.drawable.ic_stat_todo_alarm).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setContentIntent(PendingIntent.getActivity(context, entryId, Intent().apply {
            setClassName(context.packageName, PhoneTodoComponentNames.MAIN_ACTIVITY)
            putExtra(PhoneTodoComponentNames.EXTRA_OPEN_TAB, "focus")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }.also { ReminderEntry.issue(context, it, entryId) }, flags)).setOnlyAlertOnce(true).setSilent(true)

    private fun post(id: Int, builder: NotificationCompat.Builder): Boolean {
        return runCatching {
            manager.createNotificationChannel(NotificationChannel(channel, "专注计时与轻提醒", NotificationManager.IMPORTANCE_LOW))
            if (!manager.areNotificationsEnabled()) return false
            manager.notify(id, builder.build())
            true
        }.getOrDefault(false)
    }

    fun cancel() {
        alarms.cancel(alarm)
        manager.cancel(6301)
        manager.cancel(6303)
    }

    fun dismissLight() = manager.cancel(6303)

    fun reminder(count: Int) = post(6303, notification(6303).setContentTitle("先想一想要做什么")
        .setContentText("近 10 分钟已解锁 $count 次，可以先放下手机。").setTimeoutAfter(30_000).setAutoCancel(true))

    fun update(round: Round?, book: FocusBook, closed: Boolean) {
        initialized = true
        cancel()
        if (round == null) {
            val r = book.data.latest() ?: return
            if (!closed || System.currentTimeMillis() - (r.endedAt ?: 0) > 300_000) return
            val eventKey = focusCompletionEventKey(r)
            val route = NotificationRoute(
                eventKey = eventKey,
                appVisible = activityVisible,
                appCanAct = appCanAct(),
                alreadyDelivered = alreadyDelivered(eventKey),
            )
            if (!route.useSystemNotification) {
                // The in-app completion card is the sole operation surface while it is usable.
                // Do not persist delivery here. If the user leaves the page before acting,
                // a later background callback still needs to provide the one system fallback.
                return
            }
            val message = if (r.resting) "已恢复仍有效的提醒" else
                "本次 ${duration((r.endedAt ?: r.endsAt) - r.startedAt)} · 今日 ${duration(book.today())} · 本次入账 +${book.finish?.points ?: 0}"
            if (post(6301, notification().setContentTitle(if (r.resting) "休息结束" else "专注结束")
                    .setContentText(message).setTimeoutAfter(120_000).setAutoCancel(true))
            ) markDelivered(eventKey)
            return
        }
        val now = System.currentTimeMillis()
        val up = round.countingUp
        val released = round.protectionElapsed(now) || round.id in book.released
        val exact = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
        if (!up || round.restrict && !released) runCatching {
            if (exact) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, round.endsAt, alarm)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, round.endsAt, alarm)
        }.onFailure { runCatching { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, round.endsAt, alarm) } }
        val end = round.endsAt.local(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
        val description = when {
            !up -> "$end 结束"
            !round.restrict -> "正计时 · 由你结束"
            released -> "本轮手机限制已解除 · 计时继续"
            else -> "$end 解除本轮手机限制 · 计时继续"
        }
        val title = when { round.resting -> "休息剩余"; up -> "专注已用"; else -> "专注剩余" }
        val stop = PendingIntent.getBroadcast(context, 6304, Intent(context, FocusReceiver::class.java)
            .setAction("stop").putExtra("id", round.id), flags)
        post(6301, notification().setContentTitle(title).setContentText(description)
            .setOngoing(true).setUsesChronometer(true).setChronometerCountDown(!up)
            .setWhen(if (up) round.startedAt else round.endsAt).setShowWhen(true)
            .apply { if (!up) setTimeoutAfter((round.endsAt - now).coerceAtLeast(1)) }
            .addAction(0, if (up) "结束专注" else "提前结束", stop))
    }
}

class FocusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val repo = context.findToolboxService<FocusRepository>() ?: return
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (intent.action == "stop") repo.end(intent.getStringExtra("id").orEmpty())
                else repo.tick()
            } finally { result.finish() }
        }
    }
}
