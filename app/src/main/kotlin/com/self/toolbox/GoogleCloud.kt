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

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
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

private fun Exception.canRetry() = this is LocalEdit || this is java.io.IOException || (this is DriveIssue && retryable)

internal class GoogleCloud(private val app: ToolboxApplication) : CloudAccess {
    private val root = File(app.noBackupFilesDir, "drive")
    private val prefs = File(root, "settings.json")
    val recoveryPaused = app.recovery.paused
    private val initial = runCatching { if (!recoveryPaused && prefs.exists()) wire.decodeFromString<Selection>(prefs.readText()) else Selection() }
    @Volatile private var selection = initial.mapCatching { it.validated() }.getOrDefault(Selection())
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val http = Drive.client()
    private val client by lazy { Identity.getAuthorizationClient(app) }
    @Volatile private var selected: Account? = null
    private val scheduler = CloudScheduler(worker) { sync() }
    private val detailScheduler = CloudScheduler(worker) { exportDetails(null, currentCoroutineContext().job) }
    private var loginJob: Job? = null
    @Volatile private var identityJob: Job? = null
    @Volatile private var generation = 0L
    @Volatile private var expired = false
    val state = MutableStateFlow(CloudState())
    var result: CompletableDeferred<Intent?>? = null
    private fun adapters() = app.enabledPlugins().flatMap { it.cloudScopes(app, app.storageFor(it.id)) }
    fun showHistoryDetail(id: String) = adapters().firstOrNull { it.id == id }?.showHistoryDetail() == true
    private fun save(next: Selection) {
        check(!recoveryPaused)
        prefs.atomic(wire.encodeToString(next))
        selection = next
    }
    private fun replica(scope: CloudScope): Replica {
        val account = requireNotNull(selection.account)
        verify(account.matches(Regex("[0-9a-f]{64}")) && scope.id.matches(Regex("[a-z]+")))
        return Replica(File(root, "$account/v2"), scope)
    }
    private fun refresh(email: String? = state.value.accountEmail) {
        val rows = adapters().map { a ->
            val result = runCatching { if (active(a.id)) replica(a).status() else ReplicaStatus() }
            val status = result.getOrDefault(ReplicaStatus())
            CloudRow(a.id, a.title, active(a.id), success = status.success, history = status.history,
                detailsPending = status.detailsPending, error = if (result.isFailure) "同步记录损坏，已保留本机内容" else null)
        }
        state.value = CloudState(selection.connected, switching = selection.switching, rows = rows,
            accountTag = selection.account?.takeIf { selection.connected }?.take(10),
            accountEmail = email?.takeIf { selection.connected && !expired },
            needsLogin = expired && selection.connected,
            error = if (expired && selection.connected) syncFailureHint(LoginRequired()) else null)
    }
    @Volatile private var checkedFocus = 0L
    private val checkSoon = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    override fun checkFocus() { if (active("focus")) checkSoon.trySend(Unit) }
    @Volatile var visible = false
        set(value) {
            field = value
            if (value) checkFocus()
        }
    @Volatile private var focusRunning = false
    override fun watchFocus(active: Boolean) {
        if (active != focusRunning) {
            focusRunning = active
            if (active) checkFocus()
        }
    }
    override fun pending(scope: String) = scope in state.value.changes || state.value.busy?.contains("专注") == true
    override fun lastSync(scope: String) = state.value.rows.firstOrNull {
        it.id == scope && it.enabled && it.error == null && !expired && state.value.error == null
    }?.let { if (scope == "focus") maxOf(checkedFocus, it.success) else it.success } ?: 0L
    private val focusScheduler = CloudScheduler(worker) {
        focusNow(currentCoroutineContext().job)
    }
    private suspend fun focusNow(job: Job) {
        focusScheduler.clear(job)
        run("focus", null, job)
    }

    private suspend fun watchChanges() {
        var probe: Drive? = null
        var expires = 0L
        var version = -1L
        var backoff = 0L
        var lastAttempt = 0L
        var retryPending = false
        val power = app.getSystemService(android.os.PowerManager::class.java)
        while (currentCoroutineContext().isActive) {
            val active = active("focus") && !expired && power.isInteractive
            val interval = focusRetryWait(focusPollDelay(active, visible, focusRunning, backoff), retryPending)
            val woken = withTimeoutOrNull(interval) { checkSoon.receive(); true } ?: false
            if (!active("focus") || expired || !power.isInteractive) {
                retryPending = false
                continue
            }
            if (mutex.isLocked) {
                retryPending = retryPending || woken
                continue
            }
            val now = android.os.SystemClock.elapsedRealtime()
            if (!shouldAttemptFocusProbe(backoff, now, lastAttempt)) {
                retryPending = true
                continue
            }
            retryPending = false
            lastAttempt = now
            try {
                val scope = adapters().firstOrNull { it.id == "focus" } ?: continue
                if (version != generation || now >= expires || probe == null) {
                    version = generation
                    probe = session(version)
                    expires = now + 60_000
                }
                val cursor = replica(scope).cursor()
                if (cursor == null || pending("focus") || probe.focusChanged(cursor)) {
                    run("focus", null)
                } else if (version == generation) checkedFocus = System.currentTimeMillis()
                backoff = if (state.value.focusNeedsRetry) 30_000 else 0
            } catch (_: Exception) {
                probe = null
                backoff = maxOf(10_000, backoff * 2).coerceAtMost(300_000)
            }
        }
    }
    fun start() {
        worker.launch { watchChanges() }
        worker.launch {
            runCatching {
                mutex.withLock {
                    val previous = initial.getOrThrow()
                    val supported = previous.validated()
                    val removed = previous != supported && selection == supported
                    if (removed) save(supported)
                    refresh()
                    if (removed && supported.connected && supported.enabled.isEmpty()) state.update { it.copy(review = true) }
                }
                checkFocus()
                sync()
            }.onFailure { state.update { it.copy(error = "读取同步设置失败，已暂停") } }
        }
        app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (selection.enabled.isNotEmpty()) schedule(1500)
                else if (identityJob != null && state.value.needsIdentity) refreshIdentity()
            }
        })
    }
    override fun owner(id: String) = selection.account?.takeIf {
        active(id) && state.value.rows.any { row -> row.id == id && row.enabled && row.success > 0 }
    }
    override fun active(scope: String) = selection.connected && scope in selection.enabled
    override fun edited(vararg scopes: String) {
        if (scopes.none(::active)) return
        state.update { it.edited(scopes.toSet()) }
        if ("focus" in scopes && active("focus")) focusScheduler.schedule(0)
        if (scopes.any { it != "focus" && active(it) }) schedule(2500)
    }
    fun schedule(ms: Long = 0) { if (!recoveryPaused) scheduler.schedule(ms) }
    private fun invalidate() {
        checkedFocus = 0L
        generation++
        identityJob?.cancel()
        http.dispatcher.cancelAll()
        scheduler.clear()
        detailScheduler.clear()
        focusScheduler.clear()
    }
    fun pluginsChanged() {
        if (recoveryPaused) return
        invalidate()
        worker.launch { mutex.withLock { refresh() }; sync() }
    }
    private suspend fun token(prompt: ((IntentSenderRequest) -> Unit)? = null, account: Account? = selected): String {
        val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.file")))
        if (account != null) request.setAccount(account)
        var auth = client.authorize(request.build()).awaitResult()
        if (auth.hasResolution()) {
            if (prompt == null) throw LoginRequired()
            val reply = CompletableDeferred<Intent?>()
            result = reply
            try {
                withContext(Dispatchers.Main) { prompt(IntentSenderRequest.Builder(requireNotNull(auth.pendingIntent).intentSender).build()) }
                auth = client.getAuthorizationResultFromIntent(reply.await() ?: throw LoginRequired())
            } finally { result = null }
        }
        return auth.accessToken ?: throw LoginRequired()
    }
    private fun drive(access: String, version: Long) = Drive(access, http) {
        if (generation != version) throw CancellationException()
    }
    fun login(name: String?, prompt: (IntentSenderRequest) -> Unit) {
        if (recoveryPaused) return
        invalidate()
        val version = generation
        loginJob = worker.launch {
            mutex.withLock {
                state.update { it.copy(busy = "正在登录", error = null, accountEmail = null) }
                try {
                    val account = name?.let { Account(it, "com.google") }
                    val drive = drive(token(prompt, account), version)
                    val owner = drive.identify()
                    ensureActive()
                    if (generation != version) return@withLock
                    val hint = account?.let(AccountHint::seal)
                    if (generation != version) throw CancellationException()
                    save(selection.login(owner, hint))
                    selected = account
                    expired = false
                    refresh(drive.accountEmail)
                    state.update { it.copy(review = selection.enabled.isEmpty()) }
                    checkFocus()
                    if (selection.enabled.isNotEmpty()) schedule()
                } catch (_: Exception) { state.update { it.copy(busy = null, error = "未完成登录，可重新连接") } }
            }
        }
    }
    fun cancel() { loginJob?.cancel(); invalidate() }
    fun choose(enabled: Set<String>?) {
        if (recoveryPaused) return
        invalidate()
        val version = generation
        worker.launch {
            try { mutex.withLock {
                if (version != generation) return@launch
                if (enabled == null) {
                    save(selection.disconnect())
                    selected = null
                } else if (selection.connected) {
                    require(adapters().map { it.id }.containsAll(enabled))
                    save(selection.select(enabled))
                }
                refresh()
                checkFocus()
            } } catch (_: Exception) {
                state.update { it.copy(error = "设置未保存，请重试") }
                return@launch
            }
            sync()
        }
    }
    private suspend fun session(version: Long): Drive {
        val hint = selection.hint
        val chosen = selected ?: hint?.let { runCatching { AccountHint.open(it) }.getOrElse { throw LoginRequired() } }
        val d = drive(token(account = chosen), version)
        d.identify(requireNotNull(selection.account))
        if (generation != version) throw CancellationException()
        state.update { it.copy(accountEmail = d.accountEmail) }
        return d
    }
    // Settings may open without any enabled groups. Reuse a running sync's
    // verification, or silently check only the saved grant, without touching replicas.
    @Synchronized fun refreshIdentity() {
        if (!selection.connected || expired || state.value.accountEmail != null || identityJob?.isActive == true) return
        val version = generation
        identityJob = worker.launch {
            mutex.withLock {
                if (version != generation || !selection.connected || expired || state.value.accountEmail != null) return@withLock
                try {
                    session(version)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: LoginRequired) {
                    if (version == generation) {
                        expired = true
                        state.update { it.authorizationExpired() }
                    }
                } catch (_: Exception) {
                    // Offline or unavailable: the optional label must not mark business data as failed.
                }
            }
        }
    }
    override suspend fun sync() = run(null, null, currentCoroutineContext().job)
    fun retry(id: String? = null, restore: String? = null) {
        if (id == null && restore == null && selection.enabled.isEmpty()) refreshIdentity()
        else worker.launch { run(id, restore) }
    }
    private suspend fun run(only: String?, restore: String?, caller: Job? = null): Unit = withContext(Dispatchers.IO) {
        val version = generation
        if (expired || selection.enabled.isEmpty()) return@withContext
        mutex.withLock {
            if (version != generation || expired || !selection.connected) return@withLock
            if (restore != null && (only == null || owner(only) == null)) return@withLock
            if (only == null) scheduler.clear(caller)
            state.update { it.copy(busy = "正在连接", error = null) }
            var retryable = false
            try {
                val groups = adapters().filter { active(it.id) && (only == null || only == it.id) }
                val blocked = mutableSetOf<String>()
                for (a in groups) {
                    if (owner(a.id) != null) continue
                    try { replica(a).protect() } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        val hint = when (e) {
                            is CloudIssue -> e.hint
                            is CloudCorruption, is kotlinx.serialization.SerializationException -> "本机备份校验失败，请保留原文件并检查备份后重试"
                            is java.io.IOException -> "本机备份读写失败，请检查可用空间和文件权限后重试"
                            else -> "本机数据读取失败，请检查原文件后重试"
                        }
                        blocked.add(a.id)
                        state.update { s -> s.copy(rows = s.rows.map { if (it.id == a.id)
                            it.copy(error = hint) else it }) }
                    }
                }
                if (groups.all { it.id in blocked }) return@withLock
                val drive = session(version)
                for (a in groups) {
                    if (a.id in blocked) continue
                    state.update { it.starting(a.id, a.title) }
                    val store = replica(a)
                    var dotError: String? = null
                    val error = try {
                        store.run(drive, restore)
                        null
                    } catch (e: DotInboxIssue) {
                        if (e.failure.canRetry()) retryable = true
                        dotError = "Dot 收件箱读取失败。${syncFailureHint(e.failure, a.id)}"
                        null
                    } catch (e: Exception) {
                        if (e is LoginRequired || e is CancellationException) throw e
                        if (e.canRetry()) retryable = true
                        syncFailureHint(e, a.id)
                    }
                    if (generation != version) return@withLock
                    val status = runCatching { store.status() }.getOrDefault(ReplicaStatus())
                    state.update { s -> s.copy(rows = s.rows.map {
                        if (it.id == a.id) it.copy(success = status.success, history = status.history, error = error,
                            detailsPending = status.detailsPending, detailError = null, dotError = dotError) else it
                    }) }
                }
                if (state.value.pendingExports.isNotEmpty()) detailScheduler.schedule(0)
            } catch (e: Exception) {
                if (version == generation) {
                    retryable = e.canRetry()
                    expired = e is LoginRequired
                    state.update { if (expired) it.authorizationExpired() else it.copy(error = syncFailureHint(e)) }
                }
            } finally {
                state.update { it.copy(busy = null) }
                if (retryable && !expired && version == generation && state.value.needsRetry) schedule(30000)
            }
        }
    }
    fun retryDetails(id: String) { worker.launch { exportDetails(id) } }

    // Detail retries never consume edits or advance the business cursor.
    private suspend fun exportDetails(only: String?, caller: Job? = null) {
        val version = generation
        mutex.withLock {
            if (caller != null) detailScheduler.clear(caller)
            if (generation != version || expired || !selection.connected || state.value.error != null) return@withLock
            val ids = state.value.pendingExports.map { it.id }.filter { only == null || only == it }.toSet()
            if (ids.isEmpty()) return@withLock
            var retryable = false
            fun warn(id: String, e: Exception) {
                val message = when (e) {
                    is DriveIssue, is java.io.IOException -> syncFailureHint(e, id)
                    else -> "云端明细生成或校验失败，请核对文件后重试"
                }
                if (e.canRetry()) retryable = true
                state.update { s -> s.copy(rows = s.rows.map { if (it.id == id) it.copy(detailError = message) else it }) }
            }
            try {
                state.update { it.copy(exporting = "正在连接云盘以更新明细") }
                val drive = session(version)
                for (scope in adapters().filter { it.id in ids && active(it.id) }) {
                    if (generation != version) return@withLock
                    state.update { it.copy(exporting = "正在更新${scope.title}明细") }
                    try {
                        replica(scope).exportDetails(drive) { scope.id in state.value.changes }
                        if (generation != version) return@withLock
                        state.update { s -> s.copy(rows = s.rows.map {
                            if (it.id == scope.id) it.copy(detailsPending = false, detailError = null) else it
                        }) }
                    } catch (e: Exception) {
                        if (generation != version || e is CancellationException) return@withLock
                        if (e is LoginRequired) throw e
                        if (e is LocalEdit) {
                            edited(scope.id)
                            continue
                        }
                        if (e.stopsExportBatch()) {
                            state.value.pendingExports.filter { it.id in ids }.forEach { warn(it.id, e) }
                            break
                        }
                        warn(scope.id, e)
                    }
                }
            } catch (e: Exception) {
                if (generation == version && e !is CancellationException) {
                    if (e is LoginRequired) {
                        expired = true
                        state.update { it.authorizationExpired() }
                    } else ids.forEach { warn(it, e) }
                }
            } finally {
                state.update { it.copy(exporting = null) }
                if (retryable && !expired && generation == version) detailScheduler.schedule(30_000)
            }
        }
    }
}
