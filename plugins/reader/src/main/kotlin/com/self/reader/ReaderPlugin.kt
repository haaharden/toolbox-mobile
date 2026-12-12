package com.self.reader

import android.content.Context
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.view.WindowCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import com.self.toolbox.coreui.ToolboxSwitcherButton
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import com.self.toolbox.pluginapi.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.io.InputStream

private const val ORIGIN = "https://reader.toolbox.invalid/"
private class ReaderBridge(private val storage: ReaderStorage, private val cloud: CloudAccess, private val settings: () -> Unit,
    private val scope: CoroutineScope, private val view: WebView,
    private val showSwitcher: (Boolean) -> Unit, private val setBackEnabled: (Boolean) -> Unit,
    private val setPaper: (String) -> Unit) {
    private val network = ReaderNetwork()
    @JavascriptInterface fun call(id: Int, method: String, payload: String) {
        scope.launch {
            // Apply navigation state in delivery order, even while a book is being decoded.
            val result = runCatching {
                when (method) {
                    "showSwitcher" -> showSwitcher(payload == "true").let { JSONObject.NULL }
                    "backEnabled" -> setBackEnabled(payload == "true").let { JSONObject.NULL }
                    "paper" -> setPaper(JSONTokener(payload).nextValue() as String).let { JSONObject.NULL }
                    else -> withContext(Dispatchers.IO) { handle(method, JSONTokener(payload).nextValue()) }
                }
            }
            val value = result.getOrNull() ?: result.exceptionOrNull()?.localizedMessage ?: "操作失败，请重试"
            val json = jsonValue(value)
            // Split large offline books before crossing the WebView process boundary.
            if (json.length < 100_000) view.evaluateJavascript("window.readerResult($id,${result.isSuccess},$json)", null)
            else {
                view.evaluateJavascript("window.readerChunks$id=[]",null)
                json.chunked(64000).forEach { chunk -> view.evaluateJavascript("window.readerChunks$id.push(${JSONObject.quote(chunk)})",null) }
                view.evaluateJavascript("window.readerResult($id,${result.isSuccess},JSON.parse(window.readerChunks$id.join('')));delete window.readerChunks$id",null)
            }
        }
    }
    private suspend fun handle(method: String, value: Any): Any {
        val p = value as? JSONObject ?: JSONObject()
        when(method) {
            "read" -> return if (value == "shelf") storage.openShelf() else storage.read(value as String)
            "write" -> if (p.getString("key") == "shelf") {
                if (storage.saveShelf(p.getString("data"), p.optJSONObject("change"))) cloud.edited("reader")
            } else storage.write(p.getString("key"),p.getString("data"))
            "inbox" -> {
                storage.inboxOwner = if (value == true) requireNotNull(cloud.owner("reader")) { "请先完成阅读同步" } else ""
                if (value == true) cloud.syncReader()
                return storage.inboxId
            }
            "cloudSync" -> cloud.syncReader()
            "cloudBook" -> return encode(cloud.book(value as String))
            "config" -> {
                if (cloud.active("reader")) return JSONObject().put("provider", "drive").put("managed", true)
                return JSONObject().put("provider", "local")
            }
            "configure" -> {
                require(p.getString("provider") == "drive")
                withContext(Dispatchers.Main) { settings() }
            }
            "request" -> {
                val r = p.getJSONObject("request")
                if (p.getString("channel") == "article") return network.article(r.getString("url"))
                error("不支持的请求")
            }
            else -> error("未知操作")
        }
        return JSONObject.NULL
    }
}
private fun jsonValue(value: Any): String = org.json.JSONArray().put(value).toString().let { it.substring(1,it.length-1) }

// Apply the app theme before the parser sees any CSS. onPageFinished can be
// several frames too late, especially on a cold WebView.
internal fun readerIndex(asset: InputStream, dark: Boolean): InputStream =
    asset.bufferedReader().use { it.readText() }
        .replace("{{theme}}", if (dark) "dark" else "light").byteInputStream()

private class OfflineClient(private val context: Context, private val theme: () -> String): WebViewClient() {
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
        val name = request.url.toString().removePrefix(ORIGIN)
        val type = mapOf("index.html" to "text/html", "reader.js" to "text/javascript", "theme.css" to "text/css", "reader.css" to "text/css")[name]
        if(request.method != "GET" || !request.url.toString().startsWith(ORIGIN) || type == null) return WebResourceResponse("text/plain","utf-8",403,"Forbidden",emptyMap(),ByteArrayInputStream(byteArrayOf()))
        val asset = context.assets.open("reader/$name")
        return WebResourceResponse(type, "utf-8", if (name == "index.html") readerIndex(asset, theme() == "dark") else asset)
    }
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
    override fun onPageFinished(view: WebView, url: String) { if(url == ORIGIN+"index.html") view.evaluateJavascript("document.documentElement.className='${theme()}'",null) }
}
class ReaderPlugin: ToolboxPlugin {
    override fun validateLocalBackup(root: java.io.File) {
        val shelf = java.io.File(root, "plugins/reader/shelf")
        if (shelf.isFile) validateBackupShelf(shelf.readText())
    }
    private var store: ReaderStorage? = null
    @Synchronized private fun library(storage: PluginStorageSandbox) = store ?: ReaderStorage(storage).also { store = it }
    override fun cloudScopes(app: android.app.Application, storage: PluginStorageSandbox): List<CloudScope> = listOf(ReaderCloud(library(storage)))
    override val id = "reader"
    override val displayName = "阅读"
    override val subtitle = "书架、网页收藏与离线阅读"
    override val icon = Icons.Rounded.MenuBook
    override val accentColor = Color(0xFF446D8B)
    override val order = 40
    override val versionName = BuildConfig.VERSION_NAME
    override var isActivated = false
        private set
    override fun onActivate(app: android.app.Application) { isActivated = true }
    override fun onEnabledChanged(app: android.app.Application, enabled: Boolean, registry: ToolboxServiceRegistry) { if (!enabled) isActivated = false }
    @Composable override fun Content(host: ToolboxHostContext, activity: ComponentActivity) {
        val scope = rememberCoroutineScope()
        val cloud = (host.application as CloudOwner).cloud
        var choose by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> choose?.onReceiveValue(uri?.let { arrayOf(it) }); choose=null }
        val mode by host.themeMode.collectAsState()
        val dark = mode == ToolboxThemeMode.DARK || mode == ToolboxThemeMode.AMOLED || (mode == ToolboxThemeMode.SYSTEM && isSystemInDarkTheme())
        val theme by rememberUpdatedState(if(dark)"dark" else "light")
        var paper by remember { mutableStateOf("auto") }
        val paperColor = when (paper) {
            "dark" -> Color(0xFF191919)
            "light" -> Color.White
            "sepia" -> Color(0xFFF3EAD7)
            else -> if (dark) Color(0xFF181818) else Color(0xFFF8F7F3)
        }
        DisposableEffect(activity, paper, dark) {
            val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            fun applyIcons(light: Boolean) {
                bars.isAppearanceLightStatusBars = light
                bars.isAppearanceLightNavigationBars = light
            }
            applyIcons(if (paper == "auto") !dark else paper != "dark")
            onDispose { applyIcons(!dark) }
        }
        var webView by remember { mutableStateOf<WebView?>(null) }
        var showSwitcher by remember { mutableStateOf(true) }
        var backEnabled by remember { mutableStateOf(false) }
        val fontScale = LocalDensity.current.fontScale
        BackHandler(enabled = backEnabled) {
            webView?.evaluateJavascript("window.dispatchEvent(new Event('readerback'))", null)
        }
        Box(Modifier.fillMaxSize().background(paperColor).safeDrawingPadding()) {
            // The switcher shares the shelf header so the reading viewport can use all safe insets.
            AndroidView(modifier=Modifier.fillMaxSize(),factory={ context -> WebView(context).apply {
                setBackgroundColor(paperColor.toArgb())
                settings.javaScriptEnabled=true; settings.allowFileAccess=false; settings.allowContentAccess=false
                settings.javaScriptCanOpenWindowsAutomatically=false; settings.setSupportMultipleWindows(false)
                webViewClient=OfflineClient(context) { theme }
                webChromeClient=object: WebChromeClient() {
                    override fun onShowFileChooser(webView: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                        choose?.onReceiveValue(null); choose=callback; picker.launch(arrayOf("application/epub+zip","text/plain","text/markdown","application/octet-stream")); return true
                    }
                }
                webView = this
                addJavascriptInterface(ReaderBridge(library(host.storageFor(this@ReaderPlugin.id)), cloud, host::openToolboxSettings, scope,
                    this, { showSwitcher = it }, { backEnabled = it }, { paper = it }), "ReaderHost")
                loadUrl(ORIGIN+"index.html")
            } }, update={
                it.setBackgroundColor(paperColor.toArgb())
                it.settings.textZoom = (fontScale * 100).toInt()
                it.evaluateJavascript("if (document.documentElement) document.documentElement.className='$theme'", null)
            }, onRelease={
                choose?.onReceiveValue(null)
                choose = null
                webView = null
                it.removeJavascriptInterface("ReaderHost")
                it.stopLoading()
                it.destroy()
            })
            if (showSwitcher) ToolboxSwitcherButton(host::openPluginSwitcher, Modifier.padding(start = 14.dp, top = 14.dp))
        }
    }
}
