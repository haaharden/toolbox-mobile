package com.self.toolbox

import com.google.android.gms.tasks.Task
import com.self.toolbox.pluginapi.CloudIssue
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { if (cont.isActive) cont.resume(it) }
    addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
    addOnCanceledListener { if (cont.isActive) cont.resumeWithException(LoginRequired()) }
}

@Serializable
internal data class Selection(
    val account: String? = null,
    val connected: Boolean = false,
    val enabled: Set<String> = emptySet(),
    val switching: Boolean = false,
    val hint: String? = null,
) {
    fun login(owner: String, sealedHint: String?) = Selection(
        account = owner,
        connected = true,
        hint = sealedHint,
        enabled = if (connected && account == owner) enabled else emptySet(),
        switching = switching || (account != null && account != owner),
    )

    fun select(ids: Set<String>) = copy(enabled = ids, switching = false)
    fun disconnect() = copy(connected = false, enabled = emptySet(), hint = null)
    fun validated(): Selection {
        verify(!connected || account != null)
        verify(account?.matches(Regex("[a-f0-9]{64}")) != false)
        return copy(
            enabled = if (connected) enabled.intersect(setOf("todo", "habits", "meals", "diet", "symptoms", "articles", "focus")) else emptySet(),
        )
    }
}

internal fun syncFailureHint(error: Exception, group: String? = null): String = when (error) {
    is LoginRequired -> "授权失效或账号有变，请重新连接原账号"
    is DriveIssue -> error.hint
    is CloudIssue -> error.hint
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
