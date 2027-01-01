package com.self.toolbox

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import java.time.ZonedDateTime
import kotlinx.coroutines.*

internal const val MIC_CHANNEL = "recorder.status"
internal const val REMINDER_CHANNEL = "recorder.attention"
internal const val RECORD_NOTIFICATION = 64021
internal const val ALERT_NOTIFICATION = 64022
internal const val OPEN_RECORDINGS = "com.self.toolbox.OPEN_RECORDINGS"
internal fun Context.recordingNotifications(): NotificationManager = getSystemService(NotificationManager::class.java).apply {
    createNotificationChannel(NotificationChannel(MIC_CHANNEL,"正在录音",NotificationManager.IMPORTANCE_LOW))
    createNotificationChannel(NotificationChannel(REMINDER_CHANNEL,"录音时段与异常",NotificationManager.IMPORTANCE_HIGH))
}
internal fun Context.canNotifyRecording(): Boolean {
    val notifications = recordingNotifications()
    return notifications.areNotificationsEnabled() && listOf(MIC_CHANNEL,REMINDER_CHANNEL).all {
        notifications.getNotificationChannel(it).importance != NotificationManager.IMPORTANCE_NONE
    }
}
internal fun Context.canRecord() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
internal fun Context.recordNotice(channel: String, title: String, text: String): NotificationCompat.Builder {
    val open = PendingIntent.getActivity(this,RECORD_NOTIFICATION,Intent(this,ToolboxActivity::class.java).setAction(OPEN_RECORDINGS),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    return NotificationCompat.Builder(this,channel).setSmallIcon(R.drawable.ic_stat_record)
        .setContentTitle(title).setContentText(text).setContentIntent(open)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setShowWhen(false)
}
internal fun Context.recordWarning(text: String) {
    recordingNotifications().notify(ALERT_NOTIFICATION,recordNotice(REMINDER_CHANNEL,"Toolbox · 录音提醒",text)
        .setAutoCancel(true).build())
}

/** No receiver ever starts a microphone. Notification opens the foreground consent surface. */
class RecordingReminder : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as ToolboxApplication
        if (!recordingRoot(app).exists()) return
        val result = goAsync()
        app.localIo.launch {
            try {
                if (app.recovery.maintenance) return@launch
                val store = app.recordings
                val plan = store.plan
                val now = ZonedDateTime.now()
                if (intent.action == REMIND && plan.stopAt(now)>0 && !recordingMarker(app).exists()) {
                    app.recordWarning("已到工作时段，点此打开录音页开始录制")
                } else if ((intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) && recordingMarker(app).exists()) {
                    app.recordWarning("上次录音中断，点此检查残片并重新开始")
                }
                schedule(app,plan,now)
            } finally { result.finish() }
        }
    }
    companion object {
        private const val REMIND = "com.self.toolbox.RECORDING_REMINDER"
        internal fun schedule(ctx: Context, plan: RecordingPlan, now: ZonedDateTime = ZonedDateTime.now()) {
            val alarm = ctx.getSystemService(AlarmManager::class.java)
            val action = PendingIntent.getBroadcast(ctx,ALERT_NOTIFICATION,Intent(ctx,RecordingReminder::class.java).setAction(REMIND),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            alarm.cancel(action)
            val time = plan.intervals(now).firstOrNull { it.first > now.toInstant().toEpochMilli() }?.first ?: return
            if (Build.VERSION.SDK_INT<31 || alarm.canScheduleExactAlarms()) {
                try { alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,time,action); return } catch (_: SecurityException) { }
            }
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,time,action)
        }
    }
}
