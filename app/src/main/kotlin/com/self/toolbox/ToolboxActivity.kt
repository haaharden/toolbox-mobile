package com.self.toolbox

import android.accounts.AccountManager
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.ViewTreeObserver
import androidx.lifecycle.lifecycleScope
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.self.toolbox.editor.*
import com.self.toolbox.coreui.ToolboxTheme
import com.self.toolbox.pluginapi.ToolboxThemeMode
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

class ToolboxActivity : ComponentActivity() {
    private val app get() = application as ToolboxApplication
    private var taskEditor by mutableStateOf<TaskEditorSession?>(null)

    internal suspend fun editTask(fields: JsonObject): JsonElement = withContext(Dispatchers.Main) {
        check(taskEditor == null && !updates && !isFinishing)
        val session = TaskEditorSession(fields)
        web?.clearFocus()
        taskEditor = session
        try { session.result.await() } finally { taskEditor = null }
    }

    private var recordingPage by mutableStateOf(false)
    private val recorder by lazy {
        RecorderClient(this) { s ->
            if (!recordingPage) web?.evaluateJavascript("window.toolboxRecording?.(${JsonPrimitive(s.mode)},${s.level})",null)
        }
    }
    internal fun showRecorder() {
        if (app.recovery.maintenance || updates || taskEditor != null) return
        web?.clearFocus()
        recordingPage = true
        recorder.page(true)
    }
    private var updates by mutableStateOf(false)
    private var workspaceTheme by mutableStateOf(ToolboxThemeMode.SYSTEM)
    internal fun applyTheme(mode: String) {
        workspaceTheme = when (mode) {
            "light" -> ToolboxThemeMode.LIGHT
            "dark" -> ToolboxThemeMode.DARK
            else -> ToolboxThemeMode.SYSTEM
        }
    }
    private var newVersion = false
    private var waitingForFrame = true
    private var releaseLaunch: (() -> Unit)? = null

    // Keep Android's existing launch surface until WebView can draw actual content.
    // Page commit alone only means that the empty HTML shell has arrived.
    private fun holdLaunchSurface() {
        if (Build.VERSION.SDK_INT >= 31) {
            splashScreen.setOnExitAnimationListener { splash ->
                if (!waitingForFrame) splash.remove()
                else releaseLaunch = {
                    if (isDestroyed || isFinishing) splash.remove()
                    else splash.animate().alpha(0f).setDuration(100L).withEndAction { splash.remove() }.start()
                }
            }
        } else {
            val root = window.decorView
            val gate = ViewTreeObserver.OnPreDrawListener { !waitingForFrame }
            root.viewTreeObserver.addOnPreDrawListener(gate)
            releaseLaunch = {
                if (root.viewTreeObserver.isAlive) root.viewTreeObserver.removeOnPreDrawListener(gate)
                root.invalidate()
            }
        }
        // If the renderer fails before reporting ready, never trap the recovery UI.
        lifecycleScope.launch { delay(10000); revealWorkspace() }
    }

    private fun revealWorkspace() {
        if (!waitingForFrame) return
        waitingForFrame = false
        android.util.Log.i("ToolboxBoot", "launch surface released")
        releaseLaunch?.invoke()
        releaseLaunch = null
    }

    internal fun presentWorkspace(view: WebView) {
        if (!waitingForFrame || view !== web || isDestroyed) return
        workspaceReady = true
        recorder.render(recorder.state.value)
        flushPendingOpenTodo()
        // The page signals from requestAnimationFrame after restoring its content.
        // An opaque system splash can suppress WebView visual-state callbacks.
        // Hand over on the next window frame without waiting for an obscured draw.
        window.decorView.postOnAnimation {
            if (!isDestroyed && web === view) revealWorkspace()
        }
    }

    private fun captureOpenTodoIntent(intent: Intent?) {
        val todoId = intent?.getStringExtra(EXTRA_OPEN_TODO_ID)?.takeIf { it.isNotBlank() } ?: return
        pendingOpenTodoId = todoId
        if (workspaceReady) flushPendingOpenTodo()
    }

    private fun flushPendingOpenTodo() {
        val id = pendingOpenTodoId ?: return
        val page = web ?: return
        pendingOpenTodoId = null
        val encoded = JsonPrimitive(id).toString()
        page.evaluateJavascript("window.toolboxOpenTodo?.($encoded)", null)
    }

    internal fun sendBadge() = updateBadge(newVersion)
    internal fun updateBadge(visible: Boolean) {
        newVersion = visible
        web?.evaluateJavascript("window.toolboxUpdateAvailable?.($visible)", null)
    }
    private var web: WebView? = null
    private var workspaceReady = false
    private var pendingOpenTodoId: String? = null
    private var pendingIntentResult: CompletableDeferred<Intent?>? = null
    private var pendingFiles: ValueCallback<Array<Uri>>? = null
    private val documentPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data.takeIf { result.resultCode == Activity.RESULT_OK }
        val files = pendingFiles
        pendingFiles = null
        if (files != null) {
            val uris = buildList {
                data?.data?.let { add(it) }
                data?.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { add(it) } }
            }.filter { it.scheme == "content" }.distinct()
            files.onReceiveValue(uris.takeIf { it.isNotEmpty() }?.toTypedArray())
        } else pendingIntentResult?.complete(data)
    }
    private val authorization = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        pendingIntentResult?.complete(result.data.takeIf { result.resultCode == Activity.RESULT_OK })
    }

    private suspend fun prompt(launch: () -> Unit): Intent? = withContext(Dispatchers.Main) {
        check(pendingIntentResult == null && pendingFiles == null)
        val reply = CompletableDeferred<Intent?>()
        pendingIntentResult = reply
        try {
            launch()
            reply.await()
        } finally { pendingIntentResult = null }
    }

    internal suspend fun connect(): JsonObject {
        val chooser = AccountManager.newChooseAccountIntent(null, null, arrayOf("com.google"), null, null, null, null)
        val name = prompt { documentPicker.launch(chooser) }?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
            ?: throw DriveIssue("已取消登录")
        return app.cloud.login(name) { request: IntentSenderRequest -> prompt { authorization.launch(request) } }
    }

    internal fun chooseFiles(files: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        if (pendingIntentResult != null || pendingFiles != null) return false
        val images = params.acceptTypes.isNotEmpty() && params.acceptTypes.all { it.startsWith("image/") }
        pendingFiles = files
        try {
            documentPicker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = if (images) "image/*" else "*/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE)
            })
        } catch (_: Exception) {
            pendingFiles = null
            files.onReceiveValue(null)
        }
        return true
    }

    internal suspend fun exportDocument(name: String, text: String): JsonPrimitive {
        require(name.isNotBlank() && name.none { it == '/' || it == '\\' || it.isISOControl() })
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = when (name.substringAfterLast('.').lowercase()) {
                "html" -> "text/html"
                "json" -> "application/json"
                "md" -> "text/markdown"
                else -> "text/plain"
            }
            putExtra(Intent.EXTRA_TITLE, name)
        }
        val uri = prompt { documentPicker.launch(intent) }?.data ?: throw DriveIssue("已取消导出")
        require(uri.scheme == "content")
        checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(text.toByteArray()) }
        return JsonPrimitive(true)
    }

    internal suspend fun restoreDocument(): JsonElement {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        val uri = prompt { documentPicker.launch(intent) }?.data ?: return JsonNull
        require(uri.scheme == "content")
        val bytes = checkNotNull(contentResolver.openInputStream(uri)).use { it.readBytes() }
        // This returns a verified candidate. The shared UI must confirm and persist it separately.
        val candidate = json(bytes).checkedWorkspace()
        app.localIo.async { app.storage.protectBeforeRestore() }.await()
        return candidate
    }

    internal fun showUpdates() { updates = true }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == OPEN_RECORDINGS) showRecorder()
        captureOpenTodoIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        captureOpenTodoIntent(intent)
        if (app.recovery.maintenance) {
            setContent { ToolboxTheme(themeMode = ToolboxThemeMode.SYSTEM) { RecoveryScreen(this, app.recovery) } }
            return
        }
        lifecycle.addObserver(recorder)
        if (intent.action == OPEN_RECORDINGS) showRecorder()
        holdLaunchSurface()
        val workspace = createWorkspaceView(this, app).also { web = it }
        lifecycleScope.launch {
            app.externalStateChanged.collect {
                web?.evaluateJavascript("window.toolboxExternalSync?.()", null)
            }
        }
        setContent {
            val activeRing by app.ringing.state.collectAsState()
            ToolboxTheme(themeMode = workspaceTheme) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize().safeDrawingPadding().imePadding(),
                            factory = { workspace },
                        )
                        BackHandler(enabled = !updates && !recordingPage && taskEditor == null && activeRing == null) {
                            val page = web ?: return@BackHandler
                            page.evaluateJavascript("Boolean(window.toolboxBack && window.toolboxBack())") { handled ->
                                if (handled != "true" && !isFinishing) moveTaskToBack(true)
                            }
                        }
                        taskEditor?.let { session ->
                            key(session) {
                                PhoneToDoTheme(workspaceTheme == ToolboxThemeMode.DARK ||
                                    (workspaceTheme == ToolboxThemeMode.SYSTEM && androidx.compose.foundation.isSystemInDarkTheme())) {
                                    TaskEditor(session)
                                }
                            }
                        }
                        UpdateCenter(app, updates) { updates = false }
                        if (recordingPage) RecordingScreen(app,recorder) {
                            recordingPage = false
                            recorder.page(false)
                            recorder.render(recorder.state.value)
                        }
                        activeRing?.let { batch ->
                            InAppAlarmOverlay(
                                batch = batch,
                                onCompleteAll = { batch.action(this@ToolboxActivity, COMPLETE_RING).send() },
                                onCompleteSingle = { id -> batch.action(this@ToolboxActivity, COMPLETE_RING, id).send() },
                                onSnooze = { batch.action(this@ToolboxActivity, SNOOZE_RING).send() },
                                onStop = { batch.action(this@ToolboxActivity, STOP_RING).send() },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onPause() {
        app.setAppForeground(false)
        val draft = taskEditor?.snapshot?.invoke()
        if (draft != null) {
            web?.evaluateJavascript("window.toolboxTaskDraft?.($draft)", null)
        }
        web?.evaluateJavascript("window.dispatchEvent(new Event('toolbox-pausing'))", null)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        app.setAppForeground(true)
        web?.evaluateJavascript("window.dispatchEvent(new Event('toolbox-resumed'))", null)
    }

    override fun onDestroy() {
        revealWorkspace()
        pendingIntentResult?.cancel()
        pendingFiles?.onReceiveValue(null)
        pendingFiles = null
        web?.let { it.removeJavascriptInterface("NativeWorkspace"); it.destroy() }
        web = null
        super.onDestroy()
    }
}

@Composable private fun ToolboxActivity.UpdateCenter(app: ToolboxApplication, visible: Boolean, close: () -> Unit) {
    val settings by app.settingsStore.settings.collectAsState()
    val repo = settings.githubUpdateRepo
    var latest by remember(repo) { mutableStateOf<ToolboxReleaseInfo?>(null) }
    var error by remember(repo) { mutableStateOf<String?>(null) }
    var checking by remember(repo) { mutableStateOf(false) }
    var request by remember(repo) { mutableIntStateOf(0) }
    var checkedAt by remember(repo) { mutableLongStateOf(0L) }
    LaunchedEffect(repo, visible) {
        if (!visible) delay(4000)
        if (!checking && (System.currentTimeMillis() - checkedAt > 900_000L || (visible && error != null))) request++
    }
    LaunchedEffect(repo, request) {
        if (request == 0) { updateBadge(false); return@LaunchedEffect }
        checking = true
        error = null
        try {
            ToolboxUpdater.checkLatestRelease(repo).fold(
                onSuccess = { latest = it; updateBadge(it?.isNewer == true) },
                onFailure = { error = it.message ?: "无法检查更新" },
            )
            checkedAt = System.currentTimeMillis()
        } finally { checking = false }
    }
    if (!visible) return
    Surface(Modifier.fillMaxSize()) {
        ToolboxUpdateCenterScreen(
            services = app.services, repo = repo, release = latest, checking = checking, checkError = error,
            onCheck = { request++ },
            onSaveRepo = { next -> app.settingsStore.update { it.copy(githubUpdateRepo = next) } },
            onToast = { Toast.makeText(this, it, Toast.LENGTH_SHORT).show() },
            onBack = close,
        )
    }
}

@Composable
private fun InAppAlarmOverlay(
    batch: RingBatch,
    onCompleteAll: () -> Unit,
    onCompleteSingle: (String) -> Unit,
    onSnooze: () -> Unit,
    onStop: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f))
            .safeDrawingPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            tonalElevation = 8.dp,
            shadowElevation = 14.dp,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp),
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        Icons.Outlined.Alarm,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        batch.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (batch.tasks.size == 1) {
                    val item = batch.tasks.first()
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(item.text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        val meta = listOfNotNull(item.repeatLabel, item.clockText.takeIf { it.isNotBlank() }).joinToString(" · ")
                        if (meta.isNotBlank()) {
                            Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        batch.tasks.forEach { item ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(item.text, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                        val sub = if (item.recurring && item.nextLabel != null) {
                                            "${item.repeatLabel ?: "重复"} → 下次 ${item.nextLabel}"
                                        } else {
                                            item.clockText.ifBlank { "单次任务" }
                                        }
                                        Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    FilledTonalButton(
                                        onClick = { onCompleteSingle(item.id) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) {
                                        Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(3.dp))
                                        Text("完成")
                                    }
                                }
                            }
                        }
                    }
                }
                Button(
                    onClick = onCompleteAll,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(batch.primaryCompleteLabel, fontWeight = FontWeight.Bold)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = onSnooze,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                    ) {
                        Text(if (batch.tasks.size > 1) "其余推迟 10 分" else "推迟 10 分钟")
                    }
                    OutlinedButton(
                        onClick = onStop,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                    ) {
                        Text("仅停响")
                    }
                }
            }
        }
    }
}
