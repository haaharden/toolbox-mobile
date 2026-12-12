package com.self.reader

import android.util.Base64
import android.util.AtomicFile
import com.self.toolbox.pluginapi.PluginStorageSandbox
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.util.concurrent.TimeUnit

private const val LIMIT = 25 * 1024 * 1024
internal fun encode(data: ByteArray): String = Base64.encodeToString(data, Base64.NO_WRAP)
internal fun decode(value: String): ByteArray = Base64.decode(value, Base64.DEFAULT)
internal class ReaderStorage(private val space: PluginStorageSandbox) {
    val deletion = ReaderDeletion(space.filesDir)
    private val prefs = space.preferences("reader-connection-v1")
    var inboxOwner: String
        get() = prefs.getString("inbox-owner", null).orEmpty()
        set(value) { check(prefs.edit().putString("inbox-owner",value).remove("inbox-id").commit()) }
    var inboxId: String
        get() = prefs.getString("inbox-id", null).orEmpty()
        set(value) { check(prefs.edit().putString("inbox-id",value).commit()) }
    private fun file(key: String): AtomicFile {
        require(key == "shelf" || key.matches(Regex("[bm]-[0-9a-f]{64}"))) { "无效的书库文件" }
        return AtomicFile(File(space.filesDir, key))
    }
    @Synchronized fun read(key: String): Any = try { encode(file(key).readFully()) } catch (_: java.io.FileNotFoundException) { JSONObject.NULL }
    @Synchronized fun write(key: String, data: String) {
        require(data.length <= LIMIT * 4L / 3 + 4) { "文件过大" }
        val file = file(key); val output = file.startWrite()
        val bytes = decode(data)
        try { output.write(bytes); file.finishWrite(output) } catch (e: Exception) { file.failWrite(output); throw e }
        if (key == "shelf") check(file.readFully().contentEquals(bytes)) { "书架未保存，请检查可用空间" }
    }
}
internal class ReaderNetwork {
    private fun publicAddress(a: InetAddress): Boolean {
        if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return false
        val bytes = a.address.map { it.toInt() and 255 }
        return if (bytes.size == 16) bytes[0] in 32..63 else bytes[0] !in listOf(0,127) && bytes[0] < 224 && !(bytes[0] == 100 && bytes[1] in 64..127)
    }
    private val publicClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(30, TimeUnit.SECONDS).dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = Dns.SYSTEM.lookup(hostname).also {
                require(it.isNotEmpty() && it.all(::publicAddress)) { "请使用公开文章地址" }
            }
        }).build()
    fun article(address: String): JSONObject {
        var url = address.toHttpUrl()
        repeat(6) {
            require(url.username.isEmpty() && url.password.isEmpty()) { "链接不能含凭据" }
            // OkHttp skips DNS lookup for numeric IP literals.
            if (url.host.contains(':') || url.host.matches(Regex("[0-9.]+"))) require(publicAddress(InetAddress.getByName(url.host))) { "请使用公开文章地址" }
            val result = call(Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Toolbox Reader)").build())
            if (result.getInt("status") !in listOf(301,302,303,307,308) || !result.has("location")) return result
            url = requireNotNull(url.resolve(result.getString("location")))
        }
        error("文章重定向过多")
    }
    private fun call(req: Request): JSONObject = publicClient.newCall(req).execute().use { response ->
        val bytes = ByteArrayOutputStream()
        response.body?.byteStream()?.use { input -> val buf = ByteArray(16384); while (true) { val count = input.read(buf); if (count < 0) break; require(bytes.size() + count <= LIMIT) { "文件过大" }; bytes.write(buf,0,count) } }
        JSONObject().put("status",response.code).put("type",response.header("Content-Type") ?: "").put("url",req.url.toString()).put("body",encode(bytes.toByteArray())).put("location",response.header("Location"))
    }
}
