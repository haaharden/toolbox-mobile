package com.self.toolbox

import com.self.toolbox.pluginapi.CloudFiles
import com.self.toolbox.pluginapi.DotCloudReceipt
import com.self.toolbox.pluginapi.cloudHash
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.nio.charset.CharacterCodingException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.random.Random

internal class LoginRequired : Exception()
internal class CloudCorruption : Exception()
internal class DriveIssue(val hint: String, val retryable: Boolean = false, val serviceUnavailable: Boolean = false) : Exception(hint)

private fun httpIssue(code: Int, error: ByteArray): DriveIssue {
    val service = "Google Drive"
    val reason = runCatching {
        json(error).getValue("error").jsonObject.getValue("errors").jsonArray.first().jsonObject.str("reason")
    }.getOrNull()
    return when {
        code == 429 || reason in setOf("rateLimitExceeded", "userRateLimitExceeded") ->
            DriveIssue("$service 请求过于频繁（$code），稍后自动重试", true, serviceUnavailable = true)
        code >= 500 -> DriveIssue("$service 暂时不可用（$code），稍后自动重试", true, serviceUnavailable = true)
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
    private var identity: String? = null
    var accountEmail: String? = null
        private set
    private val valid = Regex("[br]-[0-9a-f]{64}")
    private val validId = Regex("[A-Za-z0-9_-]+")
    fun identify(expected: String? = null): String {
        identity = null
        accountEmail = null
        val user = json(send("drive/v3/about", mapOf("fields" to "user(permissionId,emailAddress)")))["user"] as? JsonObject
            ?: throw LoginRequired()
        val id = (user["permissionId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { it.isNotBlank() } ?: throw LoginRequired()
        val owner = cloudHash(id.toByteArray())
        if (expected != null && expected != owner) throw LoginRequired()
        identity = owner
        // The address is only a display label. Replica ownership always uses the permission ID.
        accountEmail = (user["emailAddress"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { it.length <= 320 }?.trim()?.takeIf { it.matches(emailPattern) }
        return owner
    }
    private fun send(
        path: String, params: Map<String, String> = emptyMap(), body: okhttp3.RequestBody? = null, etag: String? = null,
        readBody: (ResponseBody) -> ByteArray = { it.bytes() },
    ): ByteArray {
        val url = "https://www.googleapis.com/$path".toHttpUrl().newBuilder().apply {
            params.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").apply {
            if (etag != null) {
                header("If-Match", etag)
                put(requireNotNull(body))
            } else if (body != null) post(body)
        }.build()
        for (n in 0..2) {
            guard()
            http.newCall(request).execute().use { response ->
                guard()
                if (response.isSuccessful) return readBody(requireNotNull(response.body)).also { guard() }
                if (response.code == 401) throw LoginRequired()
                if (body != null || n == 2 || (response.code != 429 && response.code < 500))
                    throw httpIssue(response.code, response.peekBody(8192).bytes())
                Thread.sleep((response.header("Retry-After")?.toLongOrNull()?.times(1000) ?: (500L shl n)).coerceIn(500, 30000))
            }
        }
        error("Drive")
    }
    private val fields = "id,name,mimeType,parents,ownedByMe,shared,trashed,capabilities(canEdit),appProperties,sha256Checksum"
    private fun JsonObject.property(key: String) = get("appProperties")?.jsonObject?.get(key)?.jsonPrimitive?.content
    private fun checkPrivate(file: JsonObject, parent: String, v2: Boolean = false) {
        verify(file.str("id").matches(validId))
        val trashed = if (v2) file["labels"]?.jsonObject?.get("trashed") else file["trashed"]
        if (file["shared"] != JsonPrimitive(false) || file["ownedByMe"] != JsonPrimitive(true) ||
            trashed != JsonPrimitive(false) || file["capabilities"]?.jsonObject?.get("canEdit") != JsonPrimitive(true))
            throw DriveIssue("云端同步目录或文件不再是本人可编辑的私人资料，请核对共享和权限")
        // drive.file may hide root metadata. A scoped query proves membership even
        // when the API returns an opaque parent ID or omits parents altogether.
        if (parent == "root") {
            val key = file.property("tb") ?: throw CloudCorruption()
            verify(key.matches(Regex("[a-zA-Z0-9._-]+")))
            val atRoot = listFiles("trashed = false and 'root' in parents and appProperties has { key='tb' and value='$key' }")
            if (atRoot.singleOrNull()?.str("id") != file.str("id"))
                throw DriveIssue("无法确认 Toolbox 位于我的云端硬盘根目录，请核对位置后重试")
        } else {
            val entry = file["parents"]?.jsonArray?.singleOrNull()
            val parentId = if (v2) entry?.jsonObject?.get("id") else entry
            if (parentId != JsonPrimitive(parent)) throw DriveIssue("云端同步目录或文件的位置已变，请核对原目录后重试")
        }
    }
    private fun listFiles(q: String): List<JsonObject> = buildList {
        var page: String? = null
        val seen = mutableSetOf<String>()
        do {
            val params = mutableMapOf("spaces" to "drive", "pageSize" to "1000", "q" to q,
                "fields" to "incompleteSearch,nextPageToken,files($fields)")
            page?.let { verify(seen.add(it)); params["pageToken"] = it }
            val data = json(send("drive/v3/files",params))
            verify(data["incompleteSearch"]?.jsonPrimitive?.boolean != true)
            data.getValue("files").jsonArray.forEach { add(it.jsonObject) }
            page = data["nextPageToken"]?.jsonPrimitive?.content
        } while (!page.isNullOrEmpty())
    }
    private fun multipart(meta: JsonObject, bytes: ByteArray, mediaType: String): okhttp3.RequestBody {
        val boundary = UUID.randomUUID().toString()
        val before = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$boundary\r\nContent-Type: $mediaType\r\n\r\n"
        val payload = before.toByteArray() + bytes + "\r\n--$boundary--\r\n".toByteArray()
        return payload.toRequestBody("multipart/related; boundary=$boundary".toMediaType())
    }
    private fun upload(meta: JsonObject, bytes: ByteArray): String {
        return json(send("upload/drive/v3/files", mapOf("uploadType" to "multipart", "fields" to "id"),
            multipart(meta, bytes, "application/octet-stream"))).str("id").also { verify(it.matches(validId)) }
    }
    @Synchronized
    private fun resolve(index: DriveIndex, parent: String, key: String, name: String, mime: String, bytes: ByteArray? = null): JsonObject {
        verify(identity != null && parent.matches(validId) && key.matches(Regex("[a-zA-Z0-9._-]+")) && !name.contains("'"))
        val query = "trashed = false and (appProperties has { key='tb' and value='$key' } or ('$parent' in parents and name = '$name'))"
        var matches = listFiles(query)
        var expected = index.pins[key]
        // Stagger the first creation with Windows. Drive allows duplicate names,
        // so still reject multiple matches after creation and never delete copies.
        if (expected == null && matches.isEmpty() && (name == "Dot" || key.startsWith("dot."))) {
            guard()
            Thread.sleep(Random.nextLong(200, 501))
            matches = listFiles(query)
        }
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
    fun dotInbox(index: DriveIndex): String {
        val parent = directory(index, "Dot")
        val id = resolve(index, parent, "dot.inbox.v1", "Toolbox Dot 收件箱", "application/vnd.google-apps.document").str("id")
        val bytes = send("drive/v3/files/$id/export", mapOf("mimeType" to "text/plain")) { body ->
            // Export can be chunked or gzip-encoded. Bound the decompressed stream, including a possible BOM.
            val limit = 1024L * 1024
            if (body.contentLength() > limit || body.source().request(limit + 1))
                throw DriveIssue("Dot 收件箱超过 1 MiB，请整理后重试")
            body.bytes()
        }
        return try {
            bytes.decodeToString(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            throw DriveIssue("Dot 收件箱不是有效的 UTF-8 文本，请检查文档后重试")
        }
    }
    // Drive v3 metadata may have no ETag header. Obtain the tag and check the
    // same file snapshot in v2, then use v2 for the conditional update too.
    private fun detailEtag(id: String, parent: String, key: String, checksum: String): String {
        val fields = "id,etag,sha256Checksum,mimeType,parents(id),ownedByMe,shared,labels(trashed),capabilities(canEdit),properties(key,value,visibility)"
        val current = json(send("drive/v2/files/$id", mapOf("fields" to fields)))
        verify(current["id"] == JsonPrimitive(id) && current["mimeType"] == JsonPrimitive("text/plain"))
        checkPrivate(current, parent, v2 = true)
        if (current["sha256Checksum"] != JsonPrimitive(checksum))
            throw DriveIssue("云端明细在同步期间发生变化，稍后自动重试", true)
        val properties = current["properties"]?.jsonArray?.map { it.jsonObject } ?: throw CloudCorruption()
        fun privateValue(name: String) = properties.singleOrNull {
            it["visibility"] == JsonPrimitive("PRIVATE") && it["key"] == JsonPrimitive(name)
        }?.get("value")
        verify(privateValue("tb") == JsonPrimitive(key) && privateValue("digest") == JsonPrimitive(checksum))
        val tag = (current["etag"] as? JsonPrimitive)?.content
        if (tag == null || !tag.matches(Regex("\"[!#-~]+\"")))
            throw DriveIssue("未取得云端明细的版本标识，已暂停覆盖，稍后自动重试", true)
        return tag
    }
    private fun checkReceiptProgress(id: String, checksum: String, content: String) {
        val previous = download(id)
        if (cloudHash(previous) != checksum)
            throw DriveIssue("Dot 回执在同步期间发生变化，稍后自动重试", true)
        fun invalid(): Nothing = throw DriveIssue("Dot 回执格式异常，已暂停覆盖")
        fun parse(text: String): Map<String, DotCloudReceipt> {
            if (text.isEmpty()) return emptyMap()
            val rows = mutableMapOf<String, DotCloudReceipt>()
            for (line in text.removeSuffix("\n").splitToSequence('\n')) {
                val row = try {
                    wire.decodeFromString<DotCloudReceipt>(line)
                } catch (_: IllegalArgumentException) { invalid() }
                if (!row.valid() || row.line() != line || rows.put(row.requestId, row) != null) invalid()
            }
            return rows
        }
        val current = try {
            parse(previous.decodeToString(throwOnInvalidSequence = true))
        } catch (_: CharacterCodingException) { invalid() }
        val next = parse(content)
        for ((requestId, old) in current) {
            // Another device published a newer snapshot before our ETag read.
            // A full sync must merge its immutable records before retrying this export.
            val replacement = next[requestId] ?: throw LocalEdit()
            if (receiptOrder.compare(replacement, old) > 0) throw LocalEdit()
        }
    }
    fun detail(index: DriveIndex, path: List<String>, key: String, title: String, content: String) {
        val parent = directory(index,*path.toTypedArray())
        val bytes = content.toByteArray()
        val digest = cloudHash(bytes)
        val file = resolve(index,parent,key,title,"text/plain",bytes)
        val id = file.str("id")
        val checksum = file["sha256Checksum"]?.jsonPrimitive?.contentOrNull
        if (checksum == null || !checksum.matches(Regex("[a-f0-9]{64}")) || checksum != file.property("digest"))
            throw DriveIssue("云端明细「$title」与上次写入不一致，已暂停覆盖")
        if (checksum != digest) {
            if (key.startsWith("dot.receipts.") && checksum != cloudHash(byteArrayOf()))
                checkReceiptProgress(id, checksum, content)
            val tag = detailEtag(id, parent, key, checksum)
            val meta = buildJsonObject {
                put("mimeType", "text/plain")
                putJsonArray("properties") {
                    for ((name, value) in mapOf("tb" to key, "digest" to digest)) addJsonObject {
                        put("key", name); put("value", value); put("visibility", "PRIVATE")
                    }
                }
            }
            val result = json(send("upload/drive/v2/files/$id", mapOf("uploadType" to "multipart", "fields" to "id"),
                multipart(meta, bytes, "text/plain"), tag))
            verify(result["id"] == JsonPrimitive(id))
            verify(cloudHash(download(id)) == digest)
        }
    }
    private fun download(id: String): ByteArray {
        verify(id.matches(validId))
        return send("drive/v3/files/$id",mapOf("alt" to "media"))
    }
    // A probe never advances the durable cursor. The normal verified replica performs every read/write.
    fun focusChanged(cursor: String): Boolean {
        verify(identity != null)
        val page = json(send("drive/v3/changes", mapOf("spaces" to "drive", "pageToken" to cursor,
            "fields" to "nextPageToken,changes(removed,file(appProperties))")))
        return page.containsKey("nextPageToken") || page.getValue("changes").jsonArray.any {
            val change = it.jsonObject
            change["removed"] == JsonPrimitive(true) ||
                (change["file"] as? JsonObject)?.property("tb")?.startsWith("Toolbox-v1-focus-") == true
        }
    }

    /** Read-only v1 migration. Never call directory(), resolve(), put() or any v1 runtime.
     * A folder missing from the original account means no available files, not permission
     * to recreate it. Use the same private-folder and ownership checks as the live transport. */
    fun legacyFiles(scope: String): CloudFiles {
        verify(identity != null && scope in legacyScopes)
        fun lookup(vararg parts: String): String? {
            var parent = "root"
            var key = "v2"
            for (part in listOf("Toolbox") + parts) {
                key += "." + cloudHash(part.toByteArray()).take(12)
                val rows = listFiles("trashed = false and (appProperties has { key='tb' and value='$key' } or ('$parent' in parents and name = '$part'))")
                if (rows.isEmpty()) return null
                val folder = rows.singleOrNull() ?: throw DriveIssue("旧版云目录重复，请核对后重试")
                verify(folder.property("tb") == key && folder.str("mimeType") == "application/vnd.google-apps.folder")
                checkPrivate(folder, parent)
                parent = folder.str("id")
            }
            return parent
        }
        val prefix = "Toolbox-v1-$scope-"
        val ids = mutableMapOf<String, String>()
        fun collect(parent: String, kind: String) {
            for (file in listFiles("trashed = false and '$parent' in parents")) {
                val property = file.property("tb") ?: continue
                if (!property.startsWith(prefix)) continue
                val name = property.removePrefix(prefix)
                verify(name.matches(valid) && name.startsWith(kind))
                checkPrivate(file, parent)
                file["sha256Checksum"]?.let { verify(it.jsonPrimitive.content == name.drop(2)) }
                ids[name] = file.str("id")
            }
        }
        lookup("_系统")?.let { collect(it, "r-") }
        if (ids.isNotEmpty()) when (scope) {
            "meals" -> lookup("饮食", "照片")?.let { collect(it, "b-") }
            "articles" -> lookup("文章", "配图")?.let { collect(it, "b-") }
        }
        return object : CloudFiles {
            override fun checkActive() = guard()
            override fun names() = ids.keys.toSet()
            override fun read(name: String): ByteArray {
                val bytes = download(ids[name] ?: throw CloudCorruption())
                verify(cloudHash(bytes) == name.drop(2))
                return bytes
            }
            override fun put(name: String, bytes: ByteArray): Nothing = throw UnsupportedOperationException("旧版云端资料只读")
        }
    }

    fun collection(prefix: String, index: DriveIndex): CloudFiles {
        verify(identity != null && prefix.matches(Regex("[A-Za-z0-9-]+-")))
        val workspace = prefix == "Toolbox-v2-todos-" || prefix == "Toolbox-v2-notes-"
        val parent = if (workspace) directory(index, "_系统", "v2") else directory(index, "_系统")
        val blobs = when (prefix) {
            "Toolbox-v2-notes-" -> parent
            "Toolbox-v1-meals-" -> directory(index, "饮食", "照片")
            "Toolbox-v1-articles-" -> directory(index, "文章", "配图")
            else -> null
        }
        fun parentFor(name: String) = if (name.startsWith("b-")) blobs ?: throw CloudCorruption() else parent
        fun add(f: JsonObject) {
            val key = f.property("tb") ?: return
            if (!key.startsWith(prefix)) return
            val name = key.removePrefix(prefix)
            checkPrivate(f,parentFor(name))
            verify(name.matches(valid) && f.str("id").matches(validId))
            f["sha256Checksum"]?.let { verify(it.jsonPrimitive.content == name.drop(2)) }
            index.files[f.str("id")] = name
        }
        var page = index.cursor
        if (page == null) {
            index.files.clear()
            index.cursor = json(send("drive/v3/changes/startPageToken")).str("startPageToken")
            val files = listOfNotNull(parent,blobs).distinct().flatMap { listFiles("trashed = false and '$it' in parents") }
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
        verify(!index.cursor.isNullOrBlank())
        return object : CloudFiles {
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
                verify(name.matches(valid) && cloudHash(bytes) == name.drop(2))
                if (name in index.files.values) return
                val meta = buildJsonObject {
                    if (!workspace && name.startsWith("b-")) {
                        if (prefix == "Toolbox-v1-meals-") {
                            put("mimeType", "image/jpeg")
                            put("name", "餐照 " + name.substring(2, 14) + ".jpg")
                        } else {
                            put("mimeType", "application/octet-stream")
                            put("name", "配图 " + name.substring(2, 14) + ".bin")
                        }
                    } else put("name",prefix + name)
                    putJsonArray("parents") { add(parentFor(name)) }
                    putJsonObject("appProperties") { put("tb",prefix+name) }
                }
                index.files[upload(meta,bytes)] = name
                read(name)
            }
        }
    }
    companion object {
        private val emailPattern = Regex("""[^\s@<>\p{C}\p{Z}]+@[^\s@<>\p{C}\p{Z}]+""")
        fun client() = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .callTimeout(65, TimeUnit.SECONDS).build()
    }
}
