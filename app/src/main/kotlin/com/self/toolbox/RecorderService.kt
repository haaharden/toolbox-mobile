package com.self.toolbox

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.*
import androidx.core.app.NotificationCompat
import java.io.IOException
import java.time.ZonedDateTime
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.max

internal const val REC_START = "rec.start"
internal const val REC_STOP = "rec.stop"
internal const val REC_MARK = "rec.mark"
internal const val REC_PIN = "rec.pin"
internal const val REC_PAUSE = "rec.pause"
internal const val REC_EXTEND = "rec.extend"
internal const val REC_RESUME = "rec.resume"

/** No WebView, OAuth, ASR or network work in this process. The Binder is read-only. */
class RecorderService : Service() {
    private val store get() = (application as ToolboxApplication).recordings
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val actions = Executors.newSingleThreadExecutor()
    private var latestStart = 0
    @Volatile private var running = false
    @Volatile private var closing = false
    @Volatile private var stop = false
    @Volatile private var stopAt = 0L
    @Volatile private var pauseUntil = 0L
    @Volatile private var started = 0L
    @Volatile private var lastBeat = 0L
    @Volatile private var peak = 0
    @Volatile private var mode = "busy"
    @Volatile private var message = "检查录音库"
    @Volatile private var failure = ""
    @Volatile private var session = ""
    private val messenger by lazy { Messenger(Handler(Looper.getMainLooper()) { query ->
        val answer = Message.obtain().apply { data = Bundle().apply {
            putBoolean("running",running); putLong("started",started); putLong("stopAt",stopAt)
            putLong("pause",pauseUntil); putString("session",session)
            putString("mode",mode); putString("message",message); putInt("peak",peak); putLong("beat",lastBeat)
        } }
        runCatching { query.replyTo?.send(answer) }
        true
    }) }
    override fun onBind(intent: Intent): IBinder = messenger.binder
    override fun onCreate() {
        super.onCreate()
        recordingNotifications()
        io.execute {
            try {
                val marker = recordingMarker(this)
                val interrupted = marker.exists()
                RecordingSealer(store).use { it.recover() }
                if (interrupted) {
                    store.log("interrupted", "上次录音异常结束，请检查时间轴")
                    store.set("fault", "上次录音中断，已检查残片")
                    marker.delete()
                }
                val error = store.get("repair").ifBlank { store.get("fault") }
                if (!running) status(if(error.isBlank()) "idle" else "error",error.ifBlank { "未录音" })
            } catch (_: Exception) { status("error","无法检查录音目录，请检查存储空间") }
        }
    }
    private fun notice(): Notification {
        fun action(key: String, title: String): NotificationCompat.Action {
            val command = Intent(this,RecorderService::class.java).setAction(key).putExtra("session",session)
            val pi = PendingIntent.getService(this,key.hashCode(),command,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            return NotificationCompat.Action.Builder(R.drawable.ic_stat_record,title,pi).build()
        }
        return recordNotice(MIC_CHANNEL,"Toolbox · $message",if(mode=="live") "正在使用麦克风 · 点此查看录音" else "点此查看录音状态")
            .setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(action(REC_MARK,"标记")).addAction(action(REC_PIN,"保护前 30 分钟"))
            .addAction(action(REC_STOP,"停止")).build()
    }
    private fun status(next: String, text: String) {
        if (mode == next && message == text) return
        mode = next; message = text
        if (next != "live") peak = 0
        if (running) main.post { if (running) getSystemService(NotificationManager::class.java).notify(RECORD_NOTIFICATION,notice()) }
    }
    private val watchdog = object : Runnable {
        override fun run() {
            if (!running) return
            if (!closing && !stop && SystemClock.elapsedRealtime()-lastBeat > 10_000) {
                failure = "录音长时间没有进展，已请求停止，请检查录音页"
                stop = true
                status("error",failure); recordWarning(failure)
            }
            main.postDelayed(this,2000)
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStart = startId
        if (!running && intent?.action == REC_START) {
            try {
                check(canRecord() && canNotifyRecording())
                session = UUID.randomUUID().toString()
                stop = false; closing = false; failure = ""; started = System.currentTimeMillis()
                lastBeat = SystemClock.elapsedRealtime(); pauseUntil = 0L; stopAt = 0L
                status("busy","准备录音")
                startForeground(RECORD_NOTIFICATION,notice(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                running = true
                getSystemService(NotificationManager::class.java).cancel(ALERT_NOTIFICATION)
                main.postDelayed(watchdog,2000)
                io.execute { record() }
            } catch (_: Exception) {
                status("error","未能启动，请检查麦克风和通知权限后在前台重试")
                stopSelf(startId)
            }
        } else if (!running) stopSelf(startId)
        else if (!closing && intent?.getStringExtra("session") == session) {
            val time = System.currentTimeMillis()
            when(intent.action) {
                REC_STOP -> stop = true
                REC_EXTEND -> stopAt = max(stopAt,time) + 1800000L
                REC_PAUSE -> pauseUntil = time + intent.getIntExtra("minutes",15).coerceIn(1,60)*60000L
                REC_RESUME -> pauseUntil = 0L
                REC_PIN, REC_MARK -> {
                    val pin = intent.action == REC_PIN
                    actions.execute {
                        val ok = runCatching { if(pin) store.protectAround(time) else store.log("bookmark","手动标记",time) }.isSuccess
                        main.post { android.widget.Toast.makeText(this,when {
                            !ok -> "操作失败，请检查录音库"
                            pin -> "已保护前 30 分钟与后 15 分钟"
                            else -> "已标记当前时刻"
                        },android.widget.Toast.LENGTH_SHORT).show() }
                    }
                }
            }
        }
        return START_NOT_STICKY
    }
    private fun command(): String? = when {
        stop -> "stop"
        stopAt > 0 && System.currentTimeMillis() >= stopAt -> "schedule"
        pauseUntil > System.currentTimeMillis() -> "pause"
        else -> null
    }
    private fun record() {
        val marker = recordingMarker(this)
        try {
            stopAt = store.plan.stopAt(ZonedDateTime.now())
            if (marker.exists()) RecordingSealer(store).use { it.recover() }
            marker.atomic(session)
            store.set("fault","")
            store.log("start",session)
            RecordingSealer(store).use { sealer ->
                val am = getSystemService(AudioManager::class.java)
                var failures = 0
                var waiting = false
                var quotaCheck = 0L
                var retryFrom = 0L
                fun storage() {
                    val now = SystemClock.elapsedRealtime()
                    if (now < quotaCheck) return
                    quotaCheck = now + 60000
                    if (store.root.usableSpace < RESERVE || store.stats("").size >= CACHE_LIMIT)
                        throw RecordingFailure("录音空间不足，未删除孤本。请先备份并释放空间")
                }
                while (!stop && command() != "schedule") {
                    lastBeat = SystemClock.elapsedRealtime()
                    storage()
                    if (!canRecord()) throw RecordingFailure("麦克风权限不可用")
                    val paused = command()=="pause"
                    val busy = am.inCall() || am.isMicrophoneMute
                    if (busy || paused || lastBeat < retryFrom) {
                        if (!waiting) store.log("gap", if(paused) "手动暂停" else "麦克风不可用")
                        waiting = true
                        status("wait",when { paused -> "已暂停"; busy -> "麦克风被占用或静音"; else -> "等待麦克风恢复" })
                        if (busy) retryFrom = lastBeat + 1500
                        Thread.sleep(500)
                        continue
                    }
                    status("busy","检查音频输入")
                    var healthySince = 0L
                    val reason = try {
                        capture(this,store,sealer,session, { storage(); command() }) { level ->
                            peak = level; lastBeat = SystemClock.elapsedRealtime()
                            if (healthySince == 0L) healthySince = lastBeat
                            if (lastBeat - healthySince >= 15000) failures = 0
                            if (waiting) { store.log("resume","采集恢复"); waiting = false }
                            if (!stop) status("live","正在录音")
                        }
                    } catch (e: RecordingInterrupted) { e.why }
                    catch (e: RecordingFailure) { throw e }
                    catch (e: SecurityException) { throw e }
                    catch (e: IOException) { throw e }
                    catch (_: Exception) { "device_error" }
                    when(reason) {
                        "stop", "schedule" -> break
                        "full" -> throw RecordingFailure("存储空间不足，已停止")
                        "clock" -> store.log("clock","日期、时区或系统时间改变，重新对时")
                        "pause" -> Unit
                        "occupied" -> retryFrom = SystemClock.elapsedRealtime()+3000
                        else -> {
                            failures++
                            if (failures >= 4) throw RecordingFailure("采集连续失败，请检查麦克风后重新开始")
                            retryFrom = SystemClock.elapsedRealtime()+1500*failures
                        }
                    }
                    if (!waiting) store.log("gap",when(reason) {
                        "pause" -> "手动暂停"; "occupied" -> "麦克风被占用"; else -> "录音中断：$reason"
                    })
                    waiting = true
                }
                closing = true
                if (failure.isBlank()) status("busy","正在保存")
            }
            store.log("stop",if(command()=="schedule") "时段结束" else "结束录音")
            marker.delete()
        } catch (e: Exception) {
            failure = when(e) {
                is RecordingFailure -> e.hint
                is SecurityException -> "麦克风权限变化，录音已停止"
                else -> "录音异常停止，已保留残片，请重新打开录音页检查"
            }
        } finally {
            closing = true
            if (failure.isNotBlank()) runCatching { store.set("fault",failure); store.log("error",failure) }
            main.post {
                main.removeCallbacks(watchdog)
                running = false
                status(if(failure.isBlank()) "idle" else "error",failure.ifBlank { "已保存" })
                stopForeground(STOP_FOREGROUND_REMOVE)
                if (failure.isNotBlank()) recordWarning(failure)
                stopSelf(latestStart)
            }
        }
    }
    override fun onDestroy() {
        stop = true; main.removeCallbacks(watchdog)
        io.shutdown(); actions.shutdown()
        super.onDestroy()
    }
}
