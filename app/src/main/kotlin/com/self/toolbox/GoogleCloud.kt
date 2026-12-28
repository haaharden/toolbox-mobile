package com.self.toolbox

import android.accounts.Account
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import androidx.activity.result.IntentSenderRequest
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.self.toolbox.pluginapi.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal fun focusPollDelay(active: Boolean, visible: Boolean, running: Boolean, backoff: Long) =
    maxOf(backoff, if (active && (visible || running)) 5_000L else 30_000L)

internal fun focusRetryWait(interval: Long, retryPending: Boolean) =
    if (retryPending) minOf(interval, 1_500L) else interval

internal fun shouldAttemptFocusProbe(backoff: Long, nowMs: Long, lastAttemptMs: Long, minGapMs: Long = 2_000L) =
    backoff == 0L || nowMs - lastAttemptMs >= minGapMs

internal suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { if (cont.isActive) cont.resume(it) }
    addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
    addOnCanceledListener { if (cont.isActive) cont.resumeWithException(LoginRequired()) }
}
@Serializable internal data class Selection(
    val account: String? = null, val connected: Boolean = false, val enabled: Set<String> = emptySet(),
    val switching: Boolean = false, val hint: String? = null,
) {
    fun login(owner: String, sealedHint: String?) = Selection(
        account = owner, connected = true, hint = sealedHint,
        enabled = if (connected && account == owner) enabled else emptySet(),
        switching = switching || (account != null && account != owner),
    )
    fun select(ids: Set<String>) = copy(enabled = ids, switching = false)
    fun disconnect() = copy(connected = false, enabled = emptySet(), hint = null)
    fun validated(): Selection {
        verify(!connected || account != null)
        verify(account?.matches(Regex("[a-f0-9]{64}")) != false)
        return copy(enabled = if (connected) enabled.intersect(setOf("todo", "habits", "meals", "diet", "symptoms", "articles", "focus")) else emptySet())
    }
}
internal data class CloudRow(val id: String, val title: String, val enabled: Boolean,
    val success: Long = 0L, val history: List<Version> = emptyList(), val error: String? = null,
    val detailsPending: Boolean = false, val detailError: String? = null, val dotError: String? = null)
internal data class CloudState(val connected: Boolean = false, val accountTag: String? = null, val accountEmail: String? = null,
    val changes: Set<String> = emptySet(), val busy: String? = null, val error: String? = null, val needsLogin: Boolean = false,
    val exporting: String? = null, val review: Boolean = false, val switching: Boolean = false, val rows: List<CloudRow> = emptyList()) {
    val failed get() = rows.filter { it.enabled && it.error != null }
    val pendingExports get() = rows.filter { it.enabled && it.detailsPending && it.error == null }
    val dotPending get() = rows.any { it.enabled && it.dotError != null }
    val needsRetry get() = error != null || failed.isNotEmpty() || dotPending
    val focusNeedsRetry get() = error != null || rows.any { it.id == "focus" && it.enabled && it.error != null }
    val needsIdentity get() = connected && !needsLogin && accountEmail == null
    fun authorizationExpired() = copy(needsLogin = true, accountEmail = null, error = syncFailureHint(LoginRequired()))
    fun edited(scopes: Set<String>) = copy(changes = changes + rows.filter { it.enabled && it.id in scopes }.map { it.id })
    // An interrupted connection must not consume edits for groups it never reached.
    fun starting(id: String, title: String) = copy(busy = "正在同步$title", changes = changes - id)
}

/** Keep one queued pass, including while it waits for the current sync to finish. */
internal class CloudScheduler(
    private val worker: CoroutineScope,
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val sync: suspend () -> Unit,
) {
    private var queued: Job? = null
    private var due = 0L

    @Synchronized fun schedule(ms: Long) {
        val at = now() + ms
        if (queued?.isActive == true && due <= at) return
        queued?.cancel()
        due = at
        val task = worker.launch(start = CoroutineStart.LAZY) { delay(ms); sync() }
        queued = task
        task.start()
    }

    @Synchronized fun clear(caller: Job? = null) {
        if (queued !== caller) queued?.cancel()
        queued = null
    }
}

internal fun syncFailureHint(error: Exception, group: String? = null): String = when (error) {
    is LoginRequired -> "授权失效或账号有变，请重新连接原账号"
    is DriveIssue -> error.hint
    is CloudIssue -> error.hint
    is LocalEdit -> "同步期间本机有新改动，稍后自动重试"
    is java.net.SocketTimeoutException -> "连接超时，请检查网络后重试"
    is java.net.UnknownHostException, is java.net.SocketException, is javax.net.ssl.SSLException ->
        "无法连接同步服务，请检查网络后重试"
    is java.io.IOException -> if (group == null) "连接失败，联网后重试" else "同步读写中断，请检查网络和本机可用空间后重试"
    is CloudCorruption -> "同步文件或记录校验失败，已保留本机数据"
    is kotlinx.serialization.SerializationException -> "无法解析同步记录，请核对记录格式和应用版本"
    is SecurityException -> "没有读取同步资料的权限，请核对应用授权"
    else -> when (group) {
        null -> "未能连接同步服务，请重新登录后重试"
        else -> "未能合并同步记录，请核对本机资料后重试"
    }
}
