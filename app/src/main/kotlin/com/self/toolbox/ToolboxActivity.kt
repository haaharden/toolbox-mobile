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
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
        // The page signals from requestAnimationFrame after restoring its content.
        // An opaque system splash can suppress WebView visual-state callbacks.
        // Hand over on the next window frame without waiting for an obscured draw.
        window.decorView.postOnAnimation {
            if (!isDestroyed && web === view) revealWorkspace()
        }
    }

    internal fun sendBadge() = updateBadge(newVersion)
    internal fun updateBadge(visible: Boolean) {
        newVersion = visible
        web?.evaluateJavascript("window.toolboxUpdateAvailable?.($visible)", null)
    }
    private var web: WebView? = null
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        if (app.recovery.maintenance) {
            setContent { ToolboxTheme(themeMode = ToolboxThemeMode.SYSTEM) { RecoveryScreen(this, app.recovery) } }
            return
        }
        holdLaunchSurface()
        val workspace = createWorkspaceView(this, app).also { web = it }
        setContent {
            ToolboxTheme(themeMode = workspaceTheme) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize().safeDrawingPadding().imePadding(),
                            factory = { workspace },
                        )
                        BackHandler(enabled = !updates && taskEditor == null) {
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
                    }
                }
            }
        }
    }

    override fun onPause() {
        val draft = taskEditor?.snapshot?.invoke()
        if (draft != null) {
            web?.evaluateJavascript("window.toolboxTaskDraft?.($draft)", null)
        }
        web?.evaluateJavascript("window.dispatchEvent(new Event('toolbox-pausing'))", null)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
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
