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

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { if (cont.isActive) cont.resume(it) }
    addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
    addOnCanceledListener { if (cont.isActive) cont.resumeWithException(LoginRequired()) }
}
@Serializable internal data class Selection(
    val account: String? = null, val connected: Boolean = false, val legacy: Boolean = false,
    val enabled: Set<String> = emptySet(), val owned: Set<String> = emptySet(),
    val switching: Boolean = false, val hint: String? = null,
    val format: Int = 1, val hidden: Set<String> = emptySet(),
    val verifiedOwnership: Boolean = false, val imports: Map<String, ImportMode> = emptyMap(),
) {
    fun login(owner: String, sealedHint: String?): Selection {
        val same = connected && account == owner
        return copy(account = owner, connected = true, legacy = same && legacy,
            enabled = if (same) enabled else emptySet(), hint = sealedHint,
            switching = switching || (account != null && account != owner) || (legacy && account == null),
            hidden = if (account == null || account == owner) hidden else emptySet(),
            owned = if (format == 2 && account != owner) emptySet() else owned,
            imports = if (account == owner) imports else emptyMap())
    }
    fun select(ids: Set<String>) = copy(enabled = ids, verifiedOwnership = true, legacy = false, switching = false,
        imports = imports.filter { (id, mode) -> id in ids || (id in owned && mode != ImportMode.INCLUDE) })
    fun completed(id: String) = copy(hidden = hidden - id, owned = owned + id, verifiedOwnership = true,
        imports = if (imports[id] == ImportMode.INCLUDE) imports + (id to ImportMode.DONE) else imports)
    val sharedCommitted get() = "todo" in owned || "habits" in owned
    fun paused(id: String) = id in owned || id in enabled
    fun recover(root: File): Selection {
        val confirmed = if (verifiedOwnership) owned else if (legacy) setOf("reader") else emptySet()
        val candidates = (owned + enabled - confirmed).filter { it.matches(Regex("[a-z]+")) }
        if (candidates.isEmpty()) return this
        val accounts = if (format == 2) listOfNotNull(account?.let { File(root, "$it/v2") }) else requireNotNull(root.listFiles()).filter { it.name.matches(Regex("[0-9a-f]{64}")) }
        val saved = candidates.filter { id -> accounts.any { directory ->
            val file = File(directory, "$id.json")
            file.isFile && json(file.readBytes()).str("success").toLong() > 0L
        } }
        return copy(verifiedOwnership = true, owned = confirmed + saved)
    }
}
internal data class CloudRow(val id: String, val title: String, val enabled: Boolean,
    val migrating: Boolean = false, val optionalImport: Boolean = false, val mode: ImportMode = ImportMode.AUTO,
    val success: Long = 0L, val history: List<Version> = emptyList(), val error: String? = null)
internal data class CloudState(val connected: Boolean = false, val legacy: Boolean = false,
    val accountTag: String? = null, val sharedPaused: Boolean = false, val sharedCommitted: Boolean = false,
    val changes: Set<String> = emptySet(), val busy: String? = null, val error: String? = null, val needsLogin: Boolean = false,
    val review: Boolean = false, val switching: Boolean = false, val rows: List<CloudRow> = emptyList()) {
    val failed get() = rows.filter { it.enabled && it.error != null }
    val needsRetry get() = error != null || failed.isNotEmpty()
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
    is MigrationIssue -> error.hint
    is java.net.SocketTimeoutException -> "连接超时，请检查网络后重试"
    is java.net.UnknownHostException, is java.net.SocketException, is javax.net.ssl.SSLException ->
        "无法连接同步服务，请检查网络后重试"
    is java.io.IOException -> if (group == null) "连接失败，联网后重试" else "同步读写中断，请检查网络和本机可用空间后重试"
    is CloudCorruption -> "同步文件或记录校验失败，已保留本机数据"
    is kotlinx.serialization.SerializationException -> "无法解析同步记录，请核对记录格式和应用版本"
    is SecurityException -> "没有读取同步资料的权限，请核对应用授权"
    else -> when (group) {
        "reader" -> "未能合并书架，请核对阅读记录和收件内容后重试"
        null -> "未能连接同步服务，请重新登录后重试"
        else -> "未能合并同步记录，请核对本机资料后重试"
    }
}

private fun Exception.canRetry() = this is java.io.IOException || (this is DriveIssue && retryable)

internal class GoogleCloud(private val app: ToolboxApplication) : CloudAccess {
    private val root = File(app.noBackupFilesDir, "drive")
    private val prefs = File(root, "settings.json")
    private val initial = runCatching { if (prefs.exists()) wire.decodeFromString<Selection>(prefs.readText()) else Selection() }
    @Volatile private var selection = initial.getOrDefault(Selection())
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val http = Drive.client()
    private val client by lazy { Identity.getAuthorizationClient(app) }
    @Volatile private var selected: Account? = null
    private val scheduler = CloudScheduler(worker) { sync() }
    private var loginJob: Job? = null
    @Volatile private var generation = 0L
    @Volatile private var expired = false
    val state = MutableStateFlow(CloudState())
    var result: CompletableDeferred<Intent?>? = null
    private fun adapters() = app.enabledPlugins().flatMap { it.cloudScopes(app, app.storageFor(it.id)) }
    private fun save(next: Selection) {
        prefs.atomic(wire.encodeToString(next))
        selection = next
    }
    private fun recoverOwnership() {
        verify(selection.account?.matches(Regex("[a-f0-9]{64}")) != false)
        val ids = setOf("todo", "habits", "meals", "reader")
        val recovered = selection.copy(enabled = selection.enabled.intersect(ids), owned = selection.owned.intersect(ids),
            imports = selection.imports.filterKeys { it in ids }).recover(root)
        if (recovered != selection) save(recovered)
    }
    private fun replica(scope: CloudScope): Replica {
        val account = requireNotNull(selection.account)
        verify(account.matches(Regex("[0-9a-f]{64}")) && scope.id.matches(Regex("[a-z]+")))
        return Replica(File(root, "$account/v2"), scope)
    }
    private fun refresh() {
        val rows = adapters().map { a ->
            val status = runCatching { if (selection.account != null && active(a.id)) replica(a).status() else 0L to emptyList() }
            val (time, history) = status.getOrDefault(0L to emptyList())
            val source = runCatching { a.selectionChanged(owns(a.id)) }
            CloudRow(a.id, a.title, active(a.id), migrating = active(a.id) && a.id !in selection.owned,
                optionalImport = a.optionalImport, mode = selection.imports[a.id] ?: ImportMode.AUTO,
                success = time, history = history, error = when {
                    status.isFailure -> "同步记录损坏，已保留本机内容"
                    source.isFailure -> "旧来源设置读取失败，请核对原配置后重试"
                    else -> null
                })
        }
        state.value = CloudState(selection.connected, selection.legacy, switching = selection.switching, rows = rows,
            accountTag = selection.account?.takeIf { selection.connected }?.take(10),
            sharedPaused = owns("todo") || owns("habits"), sharedCommitted = selection.sharedCommitted,
            needsLogin = expired && selection.connected,
            error = if (expired && selection.connected) syncFailureHint(LoginRequired()) else null)
    }
    fun start() {
        worker.launch {
            runCatching {
                mutex.withLock {
                    initial.getOrThrow()
                    if (selection.format != 2) {
                        val previous = adapters().filter { it.legacyAuthorized() }.map { it.id }.toSet()
                        val hidden = (selection.owned + selection.enabled + previous).intersect(setOf("todo","habits","meals","reader"))
                        save(selection.copy(format = 2, hidden = hidden, legacy = hidden.isNotEmpty(), connected = false,
                            enabled = emptySet(), owned = emptySet(), imports = emptyMap()))
                    }
                    recoverOwnership()
                    refresh()
                }
                sync()
            }.onFailure { state.update { it.copy(error = "读取同步设置失败，已暂停") } }
        }
        app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { schedule(1500) }
        })
    }
    override fun owns(scope: String) = initial.isFailure || selection.paused(scope)
    override fun owner(id: String) = selection.account?.takeIf { active(id) && id in selection.owned }
    override fun active(scope: String) = selection.connected && scope in selection.enabled
    override fun edited(vararg scopes: String) {
        if (scopes.none(::active)) return
        state.update { it.edited(scopes.toSet()) }
        schedule(2500)
    }
    fun schedule(ms: Long = 0) = scheduler.schedule(ms)
    private fun invalidate() {
        generation++
        http.dispatcher.cancelAll()
        scheduler.clear()
    }
    fun pluginsChanged() {
        invalidate()
        worker.launch { mutex.withLock { refresh() }; sync() }
    }
    private suspend fun token(prompt: ((IntentSenderRequest) -> Unit)? = null, account: Account? = selected): String {
        val request = AuthorizationRequest.builder().setRequestedScopes(buildList {
            add(Scope("https://www.googleapis.com/auth/drive.file"))
            if (selection.hidden.isNotEmpty()) add(Scope("https://www.googleapis.com/auth/drive.appdata"))
        })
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
        invalidate()
        val version = generation
        loginJob = worker.launch {
            mutex.withLock {
                state.update { it.copy(busy = "正在登录", error = null) }
                try {
                    val account = name?.let { Account(it, "com.google") }
                    val owner = drive(token(prompt, account), version).identify()
                    ensureActive()
                    if (generation != version) return@withLock
                    recoverOwnership()
                    val hint = account?.let(AccountHint::seal)
                    if (generation != version) throw CancellationException()
                    save(selection.login(owner, hint))
                    selected = account
                    expired = false
                    refresh()
                    state.update { it.copy(review = selection.enabled.isEmpty()) }
                    if (selection.enabled.isNotEmpty()) schedule()
                } catch (_: Exception) { state.update { it.copy(busy = null, error = "未完成登录，可重新连接") } }
            }
        }
    }
    fun cancel() { loginJob?.cancel(); invalidate() }
    fun choose(enabled: Set<String>?, disconnect: Boolean = false, source: Pair<String, ImportMode>? = null, requested: Set<String> = emptySet()) {
        invalidate()
        val version = generation
        worker.launch {
            try { mutex.withLock {
                if (version != generation) return@launch
                recoverOwnership()
                val next = selection
                if (disconnect) {
                    save(next.select(emptySet()).copy(connected = false, switching = next.switching, hint = null))
                    selected = null
                } else if (source != null) {
                    require(active(source.first) && adapters().any { it.id == source.first && it.optionalImport })
                    require(source.second == ImportMode.INCLUDE || source.second == ImportMode.LOCAL)
                    save(next.copy(imports = next.imports + source))
                } else if (enabled != null && next.connected) {
                    require(adapters().map { it.id }.containsAll(enabled))
                    require(enabled.containsAll(requested))
                    val choice = next.select(enabled)
                    val toStart = (enabled - next.enabled - next.owned).associateWith { id ->
                        if (id in requested) ImportMode.INCLUDE else ImportMode.LOCAL
                    }
                    save(choice.copy(imports = choice.imports + toStart))
                }
                refresh()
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
        val account = d.identify(selection.account)
        if (generation != version) throw CancellationException()
        if (selection.account == null) {
            save(selection.copy(account = account))
            state.update { it.copy(accountTag = account.take(10)) }
        }
        return d
    }
    override suspend fun book(key: String): ByteArray = withContext(Dispatchers.IO) {
        require(active("reader") && key.matches(Regex("b-[0-9a-f]{64}")))
        val scope = adapters().first { it.id == "reader" }
        session(generation).collection(scope.namespace, DriveIndex()).read(key)
    }
    override suspend fun sync() = run(null, null, currentCoroutineContext().job)
    override suspend fun syncReader() {
        val version = generation
        check(active("reader") && !expired) { "请在全局云同步中重新连接阅读" }
        run("reader", null)
        val result = state.value
        val row = result.rows.firstOrNull { it.id == "reader" && it.enabled }
        check(version == generation && result.error == null && row != null && row.error == null && row.success > 0) {
            result.error ?: row?.error ?: "书架同步未完成，请重试"
        }
    }
    fun retry(id: String? = null, restore: String? = null) { worker.launch { run(id, restore) } }
    private suspend fun run(only: String?, restore: String?, caller: Job? = null): Unit = withContext(Dispatchers.IO) {
        val version = generation
        if (expired || selection.enabled.isEmpty()) return@withContext
        mutex.withLock {
            if (version != generation || expired || !selection.connected) return@withLock
            if (restore != null && (only !in selection.owned || selection.imports[only] == ImportMode.INCLUDE)) return@withLock
            if (only == null) scheduler.clear(caller)
            state.update { it.copy(busy = "正在连接", error = null) }
            var retryable = false
            try {
                val groups = adapters().filter { active(it.id) && (only == null || only == it.id) }
                val blocked = mutableSetOf<String>()
                if (selection.account != null) for (a in groups) {
                    if (a.id in selection.owned) continue
                    try { replica(a).protect() } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        val hint = when (e) {
                            is MigrationIssue -> e.hint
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
                    val error = try {
                        store.run(drive, restore, selection.imports[a.id] ?: ImportMode.LOCAL, a.id in selection.hidden)
                        val next = selection.completed(a.id)
                        if (next != selection) save(next)
                        null
                    } catch (e: Exception) {
                        if (e is LoginRequired || e is CancellationException) throw e
                        if (e.canRetry()) retryable = true
                        syncFailureHint(e, a.id)
                    }
                    if (generation != version) return@withLock
                    val (success, history) = runCatching { store.status() }.getOrDefault(0L to emptyList())
                    state.update { s -> s.copy(sharedCommitted = selection.sharedCommitted, rows = s.rows.map {
                        if (it.id == a.id) it.copy(success = success, history = history, error = error,
                            migrating = a.id !in selection.owned, mode = selection.imports[a.id] ?: ImportMode.AUTO) else it
                    }) }
                }
            } catch (e: Exception) {
                if (version == generation) {
                    retryable = e.canRetry()
                    expired = e is LoginRequired
                    state.update { it.copy(error = syncFailureHint(e), needsLogin = expired) }
                }
            } finally {
                state.update { it.copy(busy = null) }
                if (retryable && !expired && version == generation && state.value.needsRetry) schedule(30000)
            }
        }
    }
}
