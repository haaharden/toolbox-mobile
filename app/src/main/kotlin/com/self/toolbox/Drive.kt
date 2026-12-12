package com.self.toolbox

import com.self.toolbox.pluginapi.CloudFiles
import com.self.toolbox.pluginapi.cloudHash
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.UUID
import java.util.concurrent.TimeUnit

internal class LoginRequired : Exception()
internal class CloudCorruption : Exception()
internal class DriveIssue(val hint: String, val retryable: Boolean = false) : Exception(hint)

private fun httpIssue(code: Int, sheets: Boolean, error: ByteArray): DriveIssue {
    val service = if (sheets) "Google 表格" else "Google Drive"
    val reason = runCatching {
        json(error).getValue("error").jsonObject.getValue("errors").jsonArray.first().jsonObject.str("reason")
    }.getOrNull()
    return when {
        code == 429 || reason in setOf("rateLimitExceeded", "userRateLimitExceeded") ->
            DriveIssue("$service 请求过于频繁（$code），稍后自动重试", true)
        code >= 500 -> DriveIssue("$service 暂时不可用（$code），稍后自动重试", true)
        reason == "storageQuotaExceeded" -> DriveIssue("Google Drive 空间不足，请释放云端空间后重试")
        reason == "accessNotConfigured" -> DriveIssue("$service 接口未启用（$code），请联系应用维护者")
        code == 403 -> DriveIssue("$service 拒绝访问（403），请核对账号和应用授权")
        code == 404 -> DriveIssue("$service 找不到文件或无权读取（404），请核对原账号、文件和授权")
        code == 412 -> DriveIssue("云端明细在同步期间发生变化，稍后自动重试", true)
        else -> DriveIssue("$service 请求失败（$code），请重试")
    }
}
internal fun verify(value: Boolean) { if (!value) throw CloudCorruption() }
internal fun json(bytes: ByteArray) = Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)).jsonObject
internal fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content
@Serializable internal data class DriveIndex(var cursor: String? = null, val pins: MutableMap<String,String> = mutableMapOf(), val files: MutableMap<String, String> = mutableMapOf())

internal class Drive(
    private val token: String,
    private val http: OkHttpClient,
    private val guard: () -> Unit,
) {
    private var identified = false
    private lateinit var identity: String
    private val valid = Regex("[br]-[0-9a-f]{64}")
    private val validId = Regex("[A-Za-z0-9_-]+")
    fun identify(expected: String? = null): String {
        val id = json(send("drive/v3/about", mapOf("fields" to "user(permissionId)"))).getValue("user").jsonObject.str("permissionId")
        val owner = cloudHash(id.toByteArray())
        if (id.isBlank() || (expected != null && expected != owner)) throw LoginRequired()
        identity = owner
        identified = true
        return owner
    }
    private fun send(path: String, params: Map<String, String> = emptyMap(), body: okhttp3.RequestBody? = null, etag: String? = null, capture: ((String?) -> Unit)? = null): ByteArray {
        val url = (if (path.startsWith("sheets/")) "https://sheets.googleapis.com/" + path.removePrefix("sheets/") else "https://www.googleapis.com/$path").toHttpUrl().newBuilder().apply {
            params.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").apply { if (etag != null) { header("If-Match",etag); patch(requireNotNull(body)) } else if (body != null) post(body) }.build()
        for (n in 0..2) {
            guard()
            http.newCall(request).execute().use { response ->
                guard()
                capture?.invoke(response.header("ETag"))
                if (response.isSuccessful) return requireNotNull(response.body).bytes().also { guard() }
                if (response.code == 401) throw LoginRequired()
                if (body != null || n == 2 || (response.code != 429 && response.code < 500))
                    throw httpIssue(response.code, path.startsWith("sheets/"), response.peekBody(8192).bytes())
                Thread.sleep((response.header("Retry-After")?.toLongOrNull()?.times(1000) ?: (500L shl n)).coerceIn(500, 30000))
            }
        }
        error("Drive")
    }
    private val fields = "id,name,mimeType,parents,ownedByMe,shared,trashed,capabilities(canEdit),appProperties,sha256Checksum"
    private fun JsonObject.property(key: String) = get("appProperties")?.jsonObject?.get(key)?.jsonPrimitive?.content
    private fun checkPrivate(file: JsonObject, parent: String) {
        verify(file.str("id").matches(validId))
        if (file["shared"] != JsonPrimitive(false) || file["ownedByMe"] != JsonPrimitive(true) ||
            file["trashed"] != JsonPrimitive(false) || file["capabilities"]?.jsonObject?.get("canEdit") != JsonPrimitive(true))
            throw DriveIssue("云端同步目录或文件不再是本人可编辑的私人资料，请核对共享和权限")
        // drive.file may hide root metadata. A scoped query proves membership even
        // when the API returns an opaque parent ID or omits parents altogether.
        if (parent == "root") {
            val key = file.property("tb") ?: throw CloudCorruption()
            verify(key.matches(Regex("[a-zA-Z0-9._-]+")))
            val atRoot = listFiles("trashed = false and 'root' in parents and appProperties has { key='tb' and value='$key' }")
            if (atRoot.singleOrNull()?.str("id") != file.str("id"))
                throw DriveIssue("无法确认 Toolbox 位于我的云端硬盘根目录，请核对位置后重试")
        } else if (file["parents"]?.jsonArray?.singleOrNull()?.jsonPrimitive?.content != parent)
            throw DriveIssue("云端同步目录或文件的位置已变，请核对原目录后重试")
    }
    private fun listFiles(q: String, space: String = "drive"): List<JsonObject> = buildList {
        var page: String? = null
        val seen = mutableSetOf<String>()
        do {
            val params = mutableMapOf("spaces" to space, "pageSize" to "1000", "q" to q,
                "fields" to "incompleteSearch,nextPageToken,files($fields)")
            page?.let { verify(seen.add(it)); params["pageToken"] = it }
            val data = json(send("drive/v3/files",params))
            verify(data["incompleteSearch"]?.jsonPrimitive?.boolean != true)
            data.getValue("files").jsonArray.forEach { add(it.jsonObject) }
            page = data["nextPageToken"]?.jsonPrimitive?.content
        } while (!page.isNullOrEmpty())
    }
    private fun upload(meta: JsonObject, bytes: ByteArray, suffix: String = "", etag: String? = null): String {
        val boundary = UUID.randomUUID().toString()
        val before = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$boundary\r\nContent-Type: application/octet-stream\r\n\r\n"
        val payload = before.toByteArray() + bytes + "\r\n--$boundary--\r\n".toByteArray()
        return json(send("upload/drive/v3/files$suffix", mapOf("uploadType" to "multipart", "fields" to "id"),
            payload.toRequestBody("multipart/related; boundary=$boundary".toMediaType()),etag)).str("id").also { verify(it.matches(validId)) }
    }
    private fun resolve(index: DriveIndex, parent: String, key: String, name: String, mime: String, bytes: ByteArray? = null): JsonObject {
        verify(identified && parent.matches(validId) && key.matches(Regex("[a-zA-Z0-9._-]+")) && !name.contains("'"))
        val query = "trashed = false and (appProperties has { key='tb' and value='$key' } or ('$parent' in parents and name = '$name'))"
        var matches = listFiles(query)
        var expected = index.pins[key]
        if (expected == null && matches.isEmpty()) {
            val meta = buildJsonObject {
                put("name",name); put("mimeType",mime); putJsonArray("parents") { add(parent) }
                putJsonObject("appProperties") { put("tb",key); if (bytes != null) put("digest",cloudHash(bytes)) }
            }
            expected = if (bytes != null) upload(meta,bytes) else json(send("drive/v3/files",mapOf("fields" to "id"),
                meta.toString().toRequestBody("application/json".toMediaType()))).str("id")
            matches = listFiles(query)
        }
        // The search index can lag behind a successful create. Retry only the
        // lookup and never issue a second create for a known ID.
        for (delay in listOf(250L, 750L, 1500L)) {
            if (matches.isNotEmpty()) break
            guard()
            Thread.sleep(delay)
            matches = listFiles(query)
        }
        if (matches.isEmpty()) throw DriveIssue("暂时找不到云端的「$name」，请核对文件位置和授权后重试", true)
        val file = matches.singleOrNull() ?: throw DriveIssue("云端有多个「$name」或重复的同步标识，请核对后重试")
        if ((expected != null && expected != file.str("id")) || file.property("tb") != key || file.str("mimeType") != mime)
            throw DriveIssue("云端的「$name」与原同步文件不匹配，请核对同名文件和账号")
        checkPrivate(file,parent)
        index.pins[key] = file.str("id")
        return file
    }
    fun directory(index: DriveIndex, vararg parts: String): String {
        var parent = "root"
        var key = "v2"
        for (name in listOf("Toolbox") + parts) {
            key += "." + cloudHash(name.toByteArray()).take(12)
            parent = resolve(index,parent,key,name,"application/vnd.google-apps.folder").str("id")
        }
        return parent
    }
    fun detail(index: DriveIndex, path: List<String>, key: String, title: String, content: String) {
        val parent = directory(index,*path.toTypedArray())
        val bytes = content.toByteArray()
        val digest = cloudHash(bytes)
        val file = resolve(index,parent,key,title,"text/plain",bytes)
        val id = file.str("id")
        if (file["sha256Checksum"] == null || file.str("sha256Checksum") != file.property("digest"))
            throw DriveIssue("云端明细「$title」与上次写入不一致，已暂停覆盖")
        if (file.str("sha256Checksum") != digest) {
            var tag: String? = null
            val current = json(send("drive/v3/files/$id",mapOf("fields" to fields),capture = { tag = it }))
            checkPrivate(current,parent)
            if (current.str("sha256Checksum") != file.str("sha256Checksum"))
                throw DriveIssue("云端明细在同步期间发生变化，稍后自动重试", true)
            verify(current.property("tb") == key && current.property("digest") == current.str("sha256Checksum"))
            val etag = tag ?: throw DriveIssue("未取得云端明细的版本标识，已暂停覆盖，稍后自动重试", true)
            upload(buildJsonObject { putJsonObject("appProperties") { put("tb",key); put("digest",digest) } },bytes,"/$id",etag)
            verify(cloudHash(download(id)) == digest)
        }
    }
    fun sheet(index: DriveIndex, key: String, name: String) = resolve(index,directory(index,"交接"),key,name,"application/vnd.google-apps.spreadsheet").str("id")
    fun rows(id: String): JsonArray {
        verify(id.matches(validId))
        return json(send("sheets/v4/spreadsheets/$id/values/A1:Z10001",mapOf("valueRenderOption" to "FORMULA")))["values"]?.jsonArray ?: JsonArray(emptyList())
    }
    fun append(id: String, row: JsonArray) {
        verify(id.matches(validId))
        val body = buildJsonObject { putJsonArray("values") { add(row) } }
        send("sheets/v4/spreadsheets/$id/values/A:Z:append",mapOf("valueInputOption" to "RAW","insertDataOption" to "INSERT_ROWS"),
            body.toString().toRequestBody("application/json".toMediaType()))
    }
    private fun download(id: String): ByteArray {
        verify(id.matches(validId))
        return send("drive/v3/files/$id",mapOf("alt" to "media"))
    }
    fun collection(prefix: String, index: DriveIndex, hidden: Boolean = false): CloudFiles {
        verify(identified && prefix.matches(Regex("[A-Za-z0-9-]+-")))
        val parent = if (hidden) "appDataFolder" else directory(index,"_系统")
        val bodies = when {
            hidden -> parent
            prefix == "ToolboxReader-v1-" -> directory(index,"阅读","正文")
            prefix == "Toolbox-v1-meals-" -> directory(index,"饮食","照片")
            else -> parent
        }
        fun add(f: JsonObject) {
            val key = if (hidden) f.str("name") else f.property("tb") ?: return
            if (!key.startsWith(prefix)) return
            if (!hidden) checkPrivate(f,if (key.startsWith(prefix+"b-")) bodies else parent)
            val name = key.removePrefix(prefix)
            verify(name.matches(valid) && f.str("id").matches(validId))
            f["sha256Checksum"]?.let { verify(it.jsonPrimitive.content == name.drop(2)) }
            index.files[f.str("id")] = name
        }
        var page = index.cursor
        if (page == null || hidden) {
            index.files.clear()
            if (!hidden) index.cursor = json(send("drive/v3/changes/startPageToken")).str("startPageToken")
            val files = if (hidden) listFiles("trashed = false and name contains '$prefix'","appDataFolder")
                else setOf(parent,bodies).flatMap { listFiles("trashed = false and '$it' in parents") }
            files.forEach(::add)
        } else {
            val seen = mutableSetOf<String>()
            do {
                val token = requireNotNull(page)
                verify(seen.add(token))
                val result = json(send("drive/v3/changes",mapOf("spaces" to "drive","pageToken" to token,
                    "fields" to "nextPageToken,newStartPageToken,changes(removed,fileId,file($fields))")))
                for (entry in result.getValue("changes").jsonArray) {
                    val change = entry.jsonObject
                    val removed = change["removed"]?.jsonPrimitive?.boolean == true
                    index.files[change.str("fileId")]?.let { verify(!removed && change.getValue("file").jsonObject.property("tb") == prefix + it) }
                    if (!removed) add(change.getValue("file").jsonObject)
                }
                index.cursor = result["newStartPageToken"]?.jsonPrimitive?.content
                page = result["nextPageToken"]?.jsonPrimitive?.content
            } while (!page.isNullOrEmpty())
        }
        verify(hidden || !index.cursor.isNullOrBlank())
        return object : CloudFiles {
            override val handoff = if (hidden) null else object : com.self.toolbox.pluginapi.Handoff {
                override val owner = identity
                override fun sheet(key: String, name: String) = this@Drive.sheet(index,key,name)
                override fun readRows(id: String) = rows(id)
                override fun append(id: String, row: JsonArray) = this@Drive.append(id,row)
                override fun photoLink(hash: String): String {
                    verify(prefix == "Toolbox-v1-meals-")
                    val id = index.files.entries.first { it.value == "b-$hash" }.key
                    verify(id.matches(validId))
                    val file = json(send("drive/v3/files/$id",mapOf("fields" to fields)))
                    checkPrivate(file,bodies)
                    verify(file.str("sha256Checksum") == hash && file.str("mimeType") == "image/jpeg")
                    return "https://drive.google.com/file/d/$id/view"
                }
            }
            override fun checkActive() = guard()
            override fun names() = index.files.values.toSortedSet()
            override fun read(name: String): ByteArray {
                verify(name.matches(valid))
                for ((id, file) in index.files) if (name == file) {
                    val bytes = download(id)
                    if (cloudHash(bytes) == name.drop(2)) return bytes
                }
                throw CloudCorruption()
            }
            override fun put(name: String, bytes: ByteArray) {
                verify(!hidden && name.matches(valid) && cloudHash(bytes) == name.drop(2))
                if (name in index.files.values) return
                val meta = buildJsonObject {
                    val body = name.startsWith("b-") && bodies != parent
                    val jpeg = prefix == "Toolbox-v1-meals-"
                    val epub = bytes.size > 1 && bytes[0].toInt() == 80 && bytes[1].toInt() == 75
                    if (body) {
                        put("mimeType", if (jpeg) "image/jpeg" else if (epub) "application/epub+zip" else "text/plain")
                        put("name",(if (jpeg) "餐照 " else "正文 ") + name.substring(2,14) + if (jpeg) ".jpg" else if (epub) ".epub" else ".txt")
                    } else put("name",prefix + name)
                    putJsonArray("parents") { add(if (body) bodies else parent) }
                    putJsonObject("appProperties") { put("tb",prefix+name) }
                }
                index.files[upload(meta,bytes)] = name
                read(name)
            }
        }
    }
    companion object {
        fun client() = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .callTimeout(65, TimeUnit.SECONDS).build()
    }
}
