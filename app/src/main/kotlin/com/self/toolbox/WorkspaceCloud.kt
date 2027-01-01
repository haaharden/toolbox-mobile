package com.self.toolbox

import android.accounts.Account
import android.content.Intent
import androidx.activity.result.IntentSenderRequest
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

/** OAuth credentials remain in Play services. Only the account digest crosses the WebView bridge. */
internal class WorkspaceCloud(private val app: ToolboxApplication) {
    private val root = File(app.noBackupFilesDir, "workspace-v2-drive")
    private val binding = File(root, "binding.json")
    private val lock = Mutex()
    private val client by lazy { Identity.getAuthorizationClient(app) }
    private val http = Drive.client()
    private val replicas = mutableMapOf<String, WorkspaceReplica>()

    // Migrate the login only. Neither the old group selection nor its scheduler is ever used.
    private fun selection(): Selection {
        val file = if (binding.exists()) binding else File(app.noBackupFilesDir, "drive/settings.json")
        return if (!file.isFile) Selection() else wire.decodeFromString<Selection>(file.readText())
            .validated().copy(enabled = emptySet())
    }

    private fun statusOf(owner: String?): JsonObject = buildJsonObject {
        put("version", BuildConfig.VERSION_NAME)
        put("platform", "android")
        put("account", JsonPrimitive(owner))
    }

    fun status(): JsonObject {
        if (app.recovery.paused) return statusOf(null)
        // A damaged legacy login preference must not prevent offline editing.
        val current = runCatching { selection() }.getOrNull() ?: return statusOf(null)
        return statusOf(current.account.takeIf { current.connected })
    }

    private suspend fun session(account: Account?, owner: String?, consent: (suspend (IntentSenderRequest) -> Intent?)? = null,
                                guard: () -> Unit = {}): Pair<String, Drive> {
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.file")))
        if (account != null) request.setAccount(account)
        var result = client.authorize(request.build()).awaitResult()
        if (result.hasResolution()) {
            val prompt = consent ?: throw LoginRequired()
            val intent = IntentSenderRequest.Builder(requireNotNull(result.pendingIntent).intentSender).build()
            result = client.getAuthorizationResultFromIntent(prompt(intent) ?: throw LoginRequired())
        }
        val job = currentCoroutineContext().job
        val drive = Drive(result.accessToken ?: throw LoginRequired(), http) { job.ensureActive(); guard() }
        return drive.identify(owner) to drive
    }

    suspend fun login(name: String, prompt: suspend (IntentSenderRequest) -> Intent?): JsonObject = lock.withLock {
        val account = Account(name, "com.google")
        val (owner, _) = session(account, null, prompt)
        if (runCatching { selection().account }.getOrNull() != owner) RecordingBackup.disable(app)
        binding.atomic(wire.encodeToString(Selection().login(owner, AccountHint.seal(account))))
        replicas.clear()
        app.storage.legacyImages = emptyMap()
        if (app.recovery.paused) {
            app.recovery.request(resume = true)
            // The recovery session is a cold-start barrier; never resume a transfer in this process.
            throw DriveIssue("本机恢复后已重新连接，请关闭应用并重新启动后再同步")
        }
        statusOf(owner)
    }

    suspend fun logout(): JsonObject {
        http.dispatcher.cancelAll()
        return lock.withLock {
            RecordingBackup.disable(app)
            binding.atomic(wire.encodeToString(Selection()))
            replicas.clear()
            app.storage.legacyImages = emptyMap()
            statusOf(null)
        }
    }

    suspend fun legacyCloud(args: JsonObject): JsonObject = lock.withLock {
        val bound = selection()
        val owner = args.str("account")
        if (app.recovery.paused || !bound.connected || bound.account != owner) throw LoginRequired()
        val scopes = args.getValue("scopes").jsonArray.map { it.jsonPrimitive.content }.toSet()
        require(scopes.isNotEmpty() && legacyScopes.containsAll(scopes))
        app.storage.legacyImages = emptyMap()
        val chosen = bound.hint?.let { runCatching { AccountHint.open(it) }.getOrElse { throw LoginRequired() } }
        val (_, drive) = session(chosen, owner)
        val archive = LegacyDriveImport(File(root, "$owner/import-v1"))
        val docs = archive.documents(scopes, drive::legacyFiles)
        app.storage.legacyImages = archive.imageFiles()
        docs
    }

    // Authorize outside the transfer loop. Never hold the interactive workspace lock while uploading.
    suspend fun recordingDrive(owner: String, permitted: () -> Boolean): Drive {
        val bound = lock.withLock { selection() }
        val guard = {
            if (app.recovery.paused || !bound.connected || owner != bound.account || !permitted() || selection() != bound)
                throw LoginRequired()
        }
        guard()
        val account = AccountHint.open(bound.hint ?: throw LoginRequired())
        return session(account,owner,guard=guard).second
    }

    suspend fun transfer(method: String, args: JsonObject): JsonElement = lock.withLock {
        val owner = args.str("account")
        val scope = args.str("scope")
        val bound = selection()
        if (app.recovery.paused || !bound.connected || bound.account != owner) throw LoginRequired()
        require(scope in workspaceScopes)
        val authorized = {
            if (!app.storage.permits(owner, scope)) throw DriveIssue("尚未允许此分组同步")
        }
        authorized()
        val chosen = bound.hint?.let { runCatching { AccountHint.open(it) }.getOrElse { throw LoginRequired() } }
        val (_, drive) = session(chosen, owner, guard = authorized)
        val replica = replicas.getOrPut("$owner/$scope") { WorkspaceReplica(scope, File(root, "$owner/$scope")) }
        val open = { index: DriveIndex -> drive.collection("Toolbox-v2-$scope-", index) }
        when (method) {
            "pull" -> replica.pull(open)
            "push" -> {
                val rawState = args.getValue("state").jsonObject
                val payload = if (scope == "notes") app.storage.rehydrateJson(rawState) else rawState
                replica.push(payload, open)
                JsonPrimitive(true)
            }
            else -> throw IllegalArgumentException()
        }
    }
}
