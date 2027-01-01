package com.self.toolbox

import android.content.*
import android.os.*
import androidx.lifecycle.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.sqrt

internal data class MicState(
    val running: Boolean = false, val mode: String = "idle", val message: String = "未录音",
    val level: Float = 0f, val started: Long = 0L, val deadline: Long = 0L, val pause: Long = 0L,
    val session: String = "", val samples: List<Float> = emptyList(),
)

/** Poll only while the host is visible and a recorder session or its screen is open. */
internal class RecorderClient(private val host: ToolboxActivity, val render: (MicState) -> Unit) : DefaultLifecycleObserver, ServiceConnection {
    val state = MutableStateFlow(MicState())
    private var browserVisible = false
    private var page = false
    private var bound = false
    private var service: Messenger? = null
    private var request: Job? = null
    private var lastReply = 0L
    private fun update(next: MicState) {
        state.value = next
        render(next)
    }
    private val client = Messenger(Handler(Looper.getMainLooper()) { response ->
        val b = response.data
        lastReply = SystemClock.elapsedRealtime()
        val stale = b.getString("mode")=="live" && lastReply-b.getLong("beat") > 2200
        val level = if (stale) 0f else sqrt(b.getInt("peak")/32768f).coerceIn(0f,1f)
        val live = b.getBoolean("running")
        update(MicState(live, if(stale) "error" else b.getString("mode","idle"),
            if(stale) "音频写入停滞" else b.getString("message","未录音"),level,b.getLong("started"),
            b.getLong("stopAt"),b.getLong("pause"),b.getString("session",""),
            if (live && page) state.value.samples.takeLast(79)+level else emptyList()))
        if (!live && !page && state.value.mode!="busy") unbind()
        true
    })
    override fun onStart(owner: LifecycleOwner) {
        browserVisible = true
        if (page || state.value.running || recordingMarker(host).exists()) bind()
        else render(state.value)
    }
    override fun onStop(owner: LifecycleOwner) { browserVisible = false; unbind() }
    fun page(open: Boolean) {
        page = open
        if (open && browserVisible) bind() else if (!state.value.running) unbind()
    }
    private fun bind() {
        if (bound) return
        bound = host.bindService(Intent(host,RecorderService::class.java),this,Context.BIND_AUTO_CREATE)
        lastReply = SystemClock.elapsedRealtime()
        request = host.lifecycleScope.launch {
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                if (now-lastReply>3500 && state.value.mode!="error") update(state.value.copy(mode="error",message="无法确认录音状态",level=0f))
                runCatching { service?.send(Message.obtain().also { it.replyTo = client }) }
                delay(if (state.value.running || state.value.mode=="busy") 220 else 850)
            }
        }
    }
    private fun unbind() {
        request?.cancel(); request = null
        if (bound) host.unbindService(this)
        bound = false; service = null
    }
    override fun onServiceConnected(name: ComponentName, binder: IBinder) { service = Messenger(binder) }
    override fun onServiceDisconnected(name: ComponentName) {
        service = null
        update(MicState(mode="error", message="录音服务中断，请检查时间轴"))
    }
    fun command(key: String, minutes: Int = 0) {
        val intent = Intent(host,RecorderService::class.java).setAction(key)
            .putExtra("session",state.value.session).putExtra("minutes",minutes)
        try {
            if (key == REC_START) {
                check(host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
                bind()
                host.startForegroundService(intent)
                update(MicState(true,"busy","正在启动"))
            } else host.startService(intent)
        } catch (_: Exception) { update(state.value.copy(mode="error", message="未能执行操作，请返回前台重试")) }
    }
}
