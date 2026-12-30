package com.self.toolbox

import android.app.*
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal const val STOP_RING = "com.self.toolbox.STOP_RING"
internal const val SNOOZE_RING = "com.self.toolbox.SNOOZE_RING"
private const val RING_ID = 8119
private const val RING_MS = 60_000L

internal fun Context.inCall() = getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL

internal data class RingBatch(val token: String, val tasks: List<DueTodo>) {
    val title get() = if (tasks.size == 1) "闹钟强提醒" else "闹钟强提醒 · ${tasks.size} 项待办"

    fun retainScheduled(tasks: List<DueTodo>): RingBatch? {
        val current = tasks.filter { it.strong }.associateBy { it.id to it.at }
        val remaining = this.tasks.mapNotNull { current[it.id to it.at] }
        return if (remaining.isEmpty()) null else copy(tasks = remaining)
    }

    fun action(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, TodoAlarmReceiver::class.java).setAction(action).setData(Uri.parse(token)),
        PendingIntent.FLAG_IMMUTABLE,
    )
}

// Never send todo text through a system intent. Stale buttons (including a previous
// occurrence of the same todo) cannot silence or postpone a newer batch.
internal class RingingSession(private val app: ToolboxApplication) {
    private val active = MutableStateFlow<RingBatch?>(null)
    val state = active.asStateFlow()
    val value get() = active.value

    @Synchronized fun start(tasks: List<DueTodo>): Boolean {
        val prior = value
        val batch = RingBatch("toolbox-alarm:" + UUID.randomUUID(),
            (tasks + prior?.tasks.orEmpty()).distinctBy { it.id to it.at })
        active.value = batch
        return runCatching {
            checkNotNull(app.startForegroundService(Intent(app, StrongAlarmService::class.java)))
        }.onFailure { active.value = prior }.isSuccess
    }

    @Synchronized fun take(token: String?): RingBatch? {
        val batch = value?.takeIf { it.token == token } ?: return null
        active.value = null
        return batch
    }

    @Synchronized fun reconcile(tasks: List<DueTodo>) {
        active.value = value?.retainScheduled(tasks)
    }
}

/** One bounded, user-visible alarm, independent of whether Android opens the lock screen UI. */
class StrongAlarmService : Service() {
    private val app get() = application as ToolboxApplication
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null
    private var timeout: Job? = null
    private var current: RingBatch? = null
    private var lock: PowerManager.WakeLock? = null
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val batch = app.ringing.value
        if (batch == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        watcher?.cancel()
        current = batch
        try {
            startForeground(RING_ID, notification(batch))
            if (inCall() || app.recovery.maintenance) {
                finishRing(missed = true)
                return START_NOT_STICKY
            }
            startAudio()
            timeout?.cancel()
            timeout = scope.launch {
                val end = SystemClock.elapsedRealtime() + RING_MS
                while (!inCall() && SystemClock.elapsedRealtime() < end) delay(500)
                finishRing(missed = true)
            }
            watcher = scope.launch {
                app.ringing.state.collect { live ->
                    when {
                        live == null -> finishRing()
                        live.token != batch.token -> Unit // next start command owns this batch
                        live != current -> {
                            current = live
                            runCatching { startForeground(RING_ID, notification(live)) }
                        }
                    }
                }
            }
        } catch (_: RuntimeException) {
            finishRing(missed = true)
        }
        return START_NOT_STICKY
    }

    private fun notification(batch: RingBatch): Notification {
        val screen = PendingIntent.getActivity(this, 0,
            Intent(this, StrongAlarmActivity::class.java).setData(Uri.parse(batch.token))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        val stop = batch.action(this, STOP_RING)
        val snooze = batch.action(this, SNOOZE_RING)
        val text = batch.tasks.take(4).joinToString(" · ") { it.text.take(120) }
        return Notification.Builder(this, RING_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_todo)
            .setContentTitle(batch.title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(screen).setDeleteIntent(stop)
            .addAction(Notification.Action.Builder(null, "停止响铃", stop).build())
            .addAction(Notification.Action.Builder(null, "推迟 10 分钟", snooze).build())
            .apply {
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                if (app.alarms.fullScreenAllowed()) setFullScreenIntent(screen, true)
            }.build()
    }

    @Suppress("DEPRECATION")
    private fun startAudio() {
        stopAudio()
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        lock = getSystemService(PowerManager::class.java).newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "Toolbox:TodoAlarm")
        lock?.acquire(RING_MS + 5_000L)
        val legacy = getSystemService(NotificationManager::class.java).getNotificationChannel(LEGACY_ALARM_CHANNEL)
        // Preserve any ringtone/vibration choices made on the previous strong channel.
        val sound = legacy?.sound ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        // Use the system alarm ringtone, not a media player gated by audio focus.
        // Some Android 15 builds deny focus even to a foreground alarm service.
        runCatching {
            ringtone = RingtoneManager.getRingtone(this, sound)
            ringtone?.apply {
                audioAttributes = attrs
                isLooping = true
                play()
            }
        }
        if (legacy?.shouldVibrate() != false) runCatching {
            vibrator = if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java).defaultVibrator
                else getSystemService(Vibrator::class.java)
            val wave = VibrationEffect.createWaveform(longArrayOf(0, 450, 300, 450, 800), 0)
            vibrator?.vibrate(wave, attrs)
        }
    }

    private fun stopAudio() {
        runCatching { ringtone?.stop() }
        ringtone = null
        runCatching { vibrator?.cancel() }
        vibrator = null
        lock?.let { if (it.isHeld) it.release() }
        lock = null
    }

    private fun finishRing(missed: Boolean = false) {
        watcher?.cancel()
        timeout?.cancel()
        val batch = app.ringing.take(current?.token)
        current = null
        stopAudio()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        if (missed) batch?.tasks?.forEach { app.alarms.notify(it, quiet = true) }
    }

    override fun onTimeout(startId: Int) = finishRing(missed = true)
    override fun onTimeout(startId: Int, fgsType: Int) = finishRing(missed = true)

    override fun onDestroy() {
        scope.cancel()
        app.ringing.take(current?.token)
        stopAudio()
        super.onDestroy()
    }
}
