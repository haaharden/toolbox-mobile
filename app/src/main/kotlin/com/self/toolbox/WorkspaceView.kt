package com.self.toolbox

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.*
import androidx.lifecycle.lifecycleScope
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private const val ORIGIN = "https://workspace.toolbox.invalid/"
private const val BOOT = """
(() => {
  let counter = 0
  // A startup failure must be actionable even if a deferred script cannot run.
  window.addEventListener("DOMContentLoaded", () => {
    const retry = document.getElementById("retry")
    retry.onclick = () => location.reload()
    setTimeout(() => {
      if (!document.getElementById("startup").hidden) {
        retry.hidden = false
        const label = document.getElementById("loading")
        if (!label.textContent) label.textContent = "启动时间较长，可重新载入"
      }
    }, 15000)
  })
  const pending = new Map()
  function invoke(method, payload = {}) {
    return new Promise((resolve, reject) => {
      const id = ++counter
      pending.set(id, {resolve, reject})
      try { NativeWorkspace.invoke(id, method, JSON.stringify(method === "save" ? payload.state : payload)) }
      catch (error) { pending.delete(id); reject(error) }
    })
  }
  window.toolboxResult = (id, success) => {
    const callback = pending.get(id)
    if (!callback) return
    pending.delete(id)
    try {
      const value = JSON.parse(NativeWorkspace.take(id))
      if (success) callback.resolve(value)
      else callback.reject(new Error(value))
    } catch (error) { callback.reject(error) }
  }
  // Begin the bridge transfer while the deferred bundles are still loading.
  const initial = new Map(["load", "status"].map(method => {
    const request = invoke(method)
    request.catch(() => {})
    return [method, request]
  }))
  window.toolbox = Object.freeze({
    invoke(method, payload = {}) {
      const early = initial.get(method)
      if (!early) return invoke(method, payload)
      initial.delete(method)
      return early
    }
  })
})()
"""

private fun ToolboxApplication.loadWorkspacePage() = storage.loadCompactForPage { state ->
    runCatching { alarms.update(state, force = true) }
        .onFailure { android.util.Log.w("ToolboxAlarms", "schedule unavailable") }
}

/** Only IDs cross the JS evaluation boundary. Responses are data, never evaluated as code. */
private class WorkspaceBridge(
    private val app: ToolboxApplication, private val activity: ToolboxActivity, private val view: WebView,
    private var initial: Deferred<Result<String>>?,
) {
    private val responses = ConcurrentHashMap<Int, String>()

    @JavascriptInterface fun take(id: Int): String = responses.remove(id) ?: "null"

    @JavascriptInterface fun invoke(id: Int, method: String, payload: String) {
        if (id <= 0 || app.recovery.maintenance) return
        val local = method in setOf("load", "legacy", "legacyFile", "save", "beforeShare")
        val work: suspend CoroutineScope.() -> Unit = {
            val result = runCatching {
                if (method == "load") {
                    val request = initial
                    initial = null
                    request?.await()?.getOrThrow() ?: app.loadWorkspacePage()
                } else if (method == "save") {
                    app.storage.saveFromPage(payload) { value ->
                        runCatching { app.alarms.update(value) }
                            .onFailure { android.util.Log.w("ToolboxAlarms", "schedule unavailable") }
                    }?.let { android.util.Log.i("ToolboxMigration", it) }
                    "true"
                } else {
                    val args = wire.parseToJsonElement(payload).jsonObject
                    execute(method, args).toString()
                }
            }
            val reply = result.getOrElse { error ->
                if (method in setOf("legacy", "save", "load", "legacyFile"))
                    android.util.Log.w("ToolboxMigration", "failed stage=$method type=" + error.javaClass.simpleName +
                        " frames=" + error.stackTrace.take(5).joinToString { it.className + "." + it.methodName + ":" + it.lineNumber })
                if (method == "pull" || method == "push")
                    android.util.Log.w("ToolboxSync", "failed stage=$method type=" + error.javaClass.simpleName +
                        " frames=" + error.stackTrace.take(6).joinToString { it.className + "." + it.methodName + ":" + it.lineNumber })
                val message = when {
                    error is OutOfMemoryError && (method == "pull" || method == "push") -> "同步时内存不足，未完成同步"
                    error is DriveIssue -> error.hint
                    error is Exception && method in setOf("login", "logout", "pull", "push", "legacyCloud") -> syncFailureHint(error)
                    else -> when (method) {
                        "load" -> "无法读取本机数据，已停止载入，请检查恢复点"
                        "save" -> "本机保存失败，请检查可用空间"
                        "legacy" -> "无法核验旧版资料或创建备份，原文件保持不变"
                        "legacyFile" -> "附件缺失或未通过校验"
                        "restore" -> "备份格式不正确或无法读取"
                        "backup", "export" -> "导出失败，请核对目标文件权限和剩余空间"
                        else -> "未能完成操作，请重试"
                    }
                }
                JsonPrimitive(message).toString()
            }
            withContext(Dispatchers.Main) {
                if (!activity.isDestroyed && view.url == ORIGIN + "index.html") {
                    responses[id] = reply
                    view.evaluateJavascript("window.toolboxResult($id,${result.isSuccess})", null)
                }
            }
        }
        if (local) app.localIo.launch(block = work)
        else activity.lifecycleScope.launch(Dispatchers.IO, block = work)
    }

    private suspend fun execute(method: String, args: JsonObject): JsonElement = when (method) {
        "visitNoteLink" -> withContext(Dispatchers.Main) {
            val raw = args.str("url")
            val url = java.net.URI(raw)
            require(raw.length <= 4096 && url.scheme in setOf("https", "http") && !url.host.isNullOrBlank() && url.userInfo == null)
            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url.toASCIIString()))
                .addCategory(android.content.Intent.CATEGORY_BROWSABLE)
            activity.startActivity(intent)
            JsonPrimitive(true)
        }
        "editTask" -> activity.editTask(args)
        "alarmAccess" -> JsonPrimitive(app.alarms.access())
        "alarmDiagnostics" -> app.alarms.diagnostics()
        "alarmSettings" -> withContext(Dispatchers.Main) {
            app.alarms.settings(activity, args["target"]?.jsonPrimitive?.contentOrNull)
            JsonPrimitive(true)
        }
        "alarmPrefs" -> {
            args["lockScreenShowTitle"]?.jsonPrimitive?.booleanOrNull?.let { app.alarms.showTitleOnLockScreen = it }
            args["overlayEnabled"]?.jsonPrimitive?.booleanOrNull?.let { app.alarms.overlayPopupEnabled = it }
            app.alarms.diagnostics()
        }
        "alarmTest" -> {
            val delayMs = (args["delayMs"]?.jsonPrimitive?.longOrNull ?: 3_000L).coerceIn(500L, 15_000L)
            app.alarms.scheduleTestAlarm(delayMs)
            JsonPrimitive(true)
        }
        "loadDiskTodos" -> {
            val disk = app.localIo.async { app.storage.loadCompact() }.await()
            buildJsonObject {
                put("generation", JsonPrimitive(app.storage.currentGeneration()))
                put("todos", disk?.get("todos") ?: JsonArray(emptyList()))
            }
        }
        "startupError" -> withContext(Dispatchers.Main) { activity.presentWorkspace(view); JsonPrimitive(true) }
        "ready" -> {
            withContext(Dispatchers.Main) { activity.presentWorkspace(view); activity.sendBadge() }
            val height = args["height"]?.jsonPrimitive?.intOrNull
            val content = args["content"]?.jsonPrimitive?.intOrNull
            android.util.Log.i("ToolboxBoot", "ready height=$height content=$content")
            JsonPrimitive(true)
        }
        "beforeShare" -> {
            app.storage.protectBeforeRestore()
            JsonPrimitive(true)
        }
        "legacy" -> {
            val point = app.storage.prepareLegacy(app)
            android.util.Log.i("ToolboxMigration", "backup verified files=" + (point?.files ?: 0))
            app.storage.legacy().also { docs ->
                val data = docs["data.json"] as? JsonObject
                val todos = data?.get("todos") as? JsonArray
                val active = todos.orEmpty().count { ((it as? JsonObject)?.get("deletedAt") ?: JsonNull) == JsonNull }
                android.util.Log.i("ToolboxMigration", "sources files=" + docs.size + " todos=$active")
            }
        }
        "legacyFile" -> JsonPrimitive(app.storage.legacyFile(args.str("path")))
        "migrationReview" -> {
            val warnings = (args["warnings"] as? JsonPrimitive)?.intOrNull
            val records = (args["records"] as? JsonPrimitive)?.intOrNull
            android.util.Log.i("ToolboxMigration", "review records=$records warnings=$warnings")
            JsonPrimitive(true)
        }
        "backup" -> {
            val state = app.localIo.async { app.storage.load() }.await() ?: throw DriveIssue("还没有可备份的数据")
            activity.exportDocument("Toolbox-${java.time.LocalDate.now()}.json", state.toString())
        }
        "restore" -> activity.restoreDocument()
        "export" -> activity.exportDocument(args.str("name"), app.storage.rehydrateText(args.str("text")))
        "status" -> app.cloud.status()
        "legacyCloud" -> app.cloud.legacyCloud(args)
        "login" -> activity.connect()
        "logout" -> app.cloud.logout()
        "pull", "push" -> app.cloud.transfer(method, args)
        "theme" -> withContext(Dispatchers.Main) { activity.applyTheme(args.str("mode")); JsonPrimitive(true) }
        "recorder" -> withContext(Dispatchers.Main) { activity.showRecorder(); JsonPrimitive(true) }
        "updates" -> withContext(Dispatchers.Main) { activity.showUpdates(); JsonPrimitive(true) }
        else -> throw IllegalArgumentException()
    }
}

private val blobRoute = Regex("""^blobs/(b-[0-9a-f]{64})$""")

internal fun workspaceAsset(url: String): String? {
    if (!url.startsWith(ORIGIN)) return null
    return url.removePrefix(ORIGIN).takeIf { it == "index.html" || it.matches(Regex("""[a-zA-Z0-9_-]+\.(js|css)""")) }
}

@SuppressLint("SetJavaScriptEnabled")
internal fun createWorkspaceView(activity: ToolboxActivity, app: ToolboxApplication): WebView {
    val initial = app.localIo.async { runCatching { app.loadWorkspacePage() } }
    return buildWorkspaceView(activity, app, initial)
}

private fun buildWorkspaceView(activity: ToolboxActivity, app: ToolboxApplication, initial: Deferred<Result<String>>) = WebView(activity).apply {
    setBackgroundColor(android.graphics.Color.TRANSPARENT)
    layoutParams = android.view.ViewGroup.LayoutParams(
        android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT,
    )
    settings.apply {
        javaScriptEnabled = true
        javaScriptCanOpenWindowsAutomatically = false
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        // All URLs are resolved or rejected by the non-null interceptor below. A blanket
        // network block can reject our local HTTPS origin before interception on older WebViews.
        cacheMode = WebSettings.LOAD_NO_CACHE
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        setSupportMultipleWindows(false)
    }
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
            !request.isForMainFrame || request.url.toString() != ORIGIN + "index.html"
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            fun reject() = WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            if (request.method != "GET") return reject()
            val url = request.url.toString()
            if (url.startsWith(ORIGIN)) {
                val blobMatch = blobRoute.matchEntire(url.removePrefix(ORIGIN))
                if (blobMatch != null && !request.isForMainFrame) {
                    val binary = app.storage.readBlobBinary(blobMatch.groupValues[1]) ?: return reject()
                    val blobHeaders = mapOf(
                        "Cache-Control" to "public, max-age=31536000, immutable",
                        "X-Content-Type-Options" to "nosniff",
                    )
                    return WebResourceResponse(binary.first, null, 200, "OK", blobHeaders, ByteArrayInputStream(binary.second))
                }
            }
            val file = workspaceAsset(url) ?: return reject()
            if (request.isForMainFrame != (file == "index.html")) return reject()
            val mime = when (file.substringAfterLast('.')) {
                "html" -> "text/html"
                "css" -> "text/css"
                "js" -> "application/javascript"
                else -> return reject()
            }
            val stream = if (file == "android.js") BOOT.byteInputStream()
                else runCatching { app.assets.open("workspace-v2/$file") }.getOrNull() ?: return reject()
            val headers = mapOf("Cache-Control" to "no-store", "X-Content-Type-Options" to "nosniff",
                "Content-Security-Policy" to "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; " +
                    "img-src 'self' data: blob:; connect-src 'self' blob:; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
            return WebResourceResponse(mime, "utf-8", 200, "OK", headers, stream)
        }
    }
    webChromeClient = object : WebChromeClient() {
        override fun onConsoleMessage(message: ConsoleMessage): Boolean {
            if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                val asset = workspaceAsset(message.sourceId().orEmpty()) ?: "unknown"
                android.util.Log.w("ToolboxBoot", "script error at " + asset + ":" + message.lineNumber())
            }
            return true
        }
        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams) =
            activity.chooseFiles(callback, params)
    }
    addJavascriptInterface(WorkspaceBridge(app, activity, this, initial), "NativeWorkspace")
    loadUrl(ORIGIN + "index.html")
}
