package com.self.toolbox

import com.self.toolbox.pluginapi.*
import java.io.File
import java.net.SocketTimeoutException
import kotlinx.serialization.json.*
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DriveDirectoryTest {
    @get:Rule val folder = TemporaryFolder()
    private data class Folder(val id: String, val name: String, val key: String, val parent: String, val shared: Boolean = false) {
        fun metadata(hideRoot: Boolean) = buildJsonObject {
            put("id", id); put("name", name); put("mimeType", "application/vnd.google-apps.folder")
            put("ownedByMe", true); put("shared", shared); put("trashed", false)
            putJsonObject("capabilities") { put("canEdit", true) }
            putJsonObject("appProperties") { put("tb", key) }
            if (parent != "root" || !hideRoot) putJsonArray("parents") { add(if (parent == "root") "real-root-id" else parent) }
        }
    }

    private class FakeDrive(val hideRoot: Boolean = false, var delayFirstList: Boolean = false) {
        val folders = mutableListOf<Folder>()
        var rootReads = 0
        var revision: JsonObject? = null
            private set
        private fun create(request: Request): JsonObject {
            val meta = json(Buffer().apply { request.body!!.writeTo(this) }.readByteArray())
            assertEquals("application/vnd.google-apps.folder", meta.str("mimeType"))
            val parent = meta["parents"]?.jsonArray?.single()?.jsonPrimitive?.content ?: "root"
            val folder = Folder("item-${folders.size}", meta.str("name"), meta.getValue("appProperties").jsonObject.str("tb"), parent)
            folders.add(folder)
            return buildJsonObject { put("id", folder.id) }
        }

        private fun list(q: String) = buildJsonObject {
            val key = Regex("""value\s*=\s*'([^']+)'""").find(q)?.groupValues?.get(1)
            val name = Regex("""name\s*=\s*'([^']+)'""").find(q)?.groupValues?.get(1)
            val parent = Regex("""'([^']+)'\s+in\s+parents""").find(q)?.groupValues?.get(1)
            putJsonArray("files") {
                if (delayFirstList && folders.isNotEmpty()) {
                    delayFirstList = false
                    return@putJsonArray
                }
                for (folder in folders) {
                    val inParent = parent == null || folder.parent == parent
                    val match = if (" or " in q) folder.key == key || (inParent && folder.name == name)
                        else inParent && (key == null || folder.key == key) && (name == null || folder.name == name)
                    if (match) add(folder.metadata(hideRoot))
                }
            }
        }

        fun connect(intercept: (Request) -> Response? = { null }): Drive {
            val http = Drive.client().newBuilder().addInterceptor { chain ->
                val request = chain.request()
                intercept(request)?.let { return@addInterceptor it }
                var status = 200
                val body = when (val path = request.url.encodedPath) {
                    "/drive/v3/about" -> buildJsonObject { putJsonObject("user") { put("permissionId", "synthetic") } }
                    "/drive/v3/files/root" -> { rootReads++; status = 404; buildJsonObject {} }
                    "/drive/v3/files" -> when {
                        request.method == "POST" -> create(request)
                        else -> {
                            assertEquals("drive", request.url.queryParameter("spaces"))
                            list(request.url.queryParameter("q")!!)
                        }
                    }
                    "/drive/v3/changes/startPageToken" -> buildJsonObject { put("startPageToken", "1") }
                    "/drive/v3/changes" -> buildJsonObject { put("newStartPageToken", "2"); putJsonArray("changes") {} }
                    "/upload/drive/v3/files" -> {
                        assertNull("Unchanged data must not create another revision", revision)
                        val payload = Buffer().apply { request.body!!.writeTo(this) }.readUtf8()
                        val bytes = payload.substringAfter("Content-Type: application/octet-stream\r\n\r\n")
                            .substringBefore("\r\n--").toByteArray()
                        revision = json(bytes)
                        assertTrue(payload.contains("Toolbox-v1-${revision!!.str("scope")}-r-${cloudHash(bytes)}"))
                        buildJsonObject { put("id", "revision") }
                    }
                    "/drive/v3/files/revision" -> requireNotNull(revision)
                    else -> throw AssertionError("Unexpected Drive request: $path")
                }
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("Test")
                    .body(body.toString().toResponseBody()).build()
            }.build()
            return Drive("synthetic", http) {}.also { assertEquals(cloudHash("synthetic".toByteArray()), it.identify()) }
        }
    }

    private class DetailDrive {
        private val cloud = FakeDrive()
        private val checksum = cloudHash("旧内容".toByteArray())
        var etag: String? = "\"file-rev-1\""
        var visibility = "PRIVATE"
        var stale = false
        var conflict = false
        var downloaded = "新内容"
        val calls = mutableListOf<String>()

        val listed = mutableListOf<String>()
        private fun metadata(v2: Boolean, key: String = "todo.list") = buildJsonObject {
            val parent = cloud.folders.last().id
            put("id", if (key == "todo.list") "detail" else "other"); put("mimeType", "text/plain")
            put("ownedByMe", true); put("shared", false)
            putJsonObject("capabilities") { put("canEdit", true) }
            put("sha256Checksum", if (v2 && stale) "a".repeat(64) else checksum)
            if (v2) {
                etag?.let { put("etag", it) }
                putJsonObject("labels") { put("trashed", false) }
                putJsonArray("parents") { addJsonObject { put("id", parent) } }
                putJsonArray("properties") {
                    addJsonObject { put("key", "tb"); put("value", "todo.list"); put("visibility", visibility) }
                    addJsonObject { put("key", "digest"); put("value", checksum); put("visibility", "PRIVATE") }
                }
            } else {
                put("trashed", false)
                putJsonArray("parents") { add(parent) }
                putJsonObject("appProperties") { put("tb", key); put("digest", checksum) }
            }
        }

        val drive = cloud.connect { request ->
            val url = request.url
            var status = 200
            val body = when (url.encodedPath) {
                "/drive/v3/files" -> {
                    val query = url.queryParameter("q") ?: return@connect null
                    val key = listOf("todo.list", "todo.other").firstOrNull { "'$it'" in query } ?: return@connect null
                    listed.add(key)
                    buildJsonObject { putJsonArray("files") { add(metadata(false, key)) } }.toString()
                }
                "/drive/v2/files/detail" -> {
                    calls.add("metadata")
                    assertTrue("etag" in requireNotNull(url.queryParameter("fields")).split(","))
                    metadata(true).toString()
                }
                "/upload/drive/v2/files/detail" -> {
                    calls.add("upload")
                    assertEquals("PUT", request.method)
                    assertEquals("multipart", url.queryParameter("uploadType"))
                    assertEquals("\"file-rev-1\"", request.header("If-Match"))
                    val payload = Buffer().apply { request.body!!.writeTo(this) }.readUtf8()
                    val meta = Json.parseToJsonElement(payload.substringAfter("\r\n\r\n").substringBefore("\r\n--")).jsonObject
                    assertEquals("text/plain", meta.str("mimeType"))
                    val props = meta.getValue("properties").jsonArray.map { it.jsonObject }
                    assertTrue(props.all { it.str("visibility") == "PRIVATE" })
                    assertEquals(mapOf("tb" to "todo.list", "digest" to cloudHash("新内容".toByteArray())),
                        props.associate { it.str("key") to it.str("value") })
                    assertTrue("Content-Type: text/plain\r\n\r\n新内容\r\n--" in payload)
                    if (conflict) status = 412
                    """{"id":"detail"}"""
                }
                "/drive/v3/files/detail" -> {
                    calls.add("download")
                    assertEquals("media", url.queryParameter("alt"))
                    downloaded
                }
                else -> return@connect null
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("Test")
                .body(body.toResponseBody()).build()
        }
        fun write(content: String = "新内容") = drive.detail(DriveIndex(), listOf("待办"), "todo.list", "任务", content)
    }

    @Test fun updateUsesV2FileEtagWithoutResponseHeaderAndChecksWrittenContent() {
        val cloud = DetailDrive()
        cloud.write("旧内容")
        assertTrue(cloud.calls.isEmpty())
        cloud.write()
        assertEquals(listOf("metadata", "upload", "download"), cloud.calls)
        cloud.downloaded = "损坏"
        assertThrows(CloudCorruption::class.java) { cloud.write() }
    }

    @Test fun rejectsUnusableEtagAndChangedMetadataBeforeWriting() {
        val cloud = DetailDrive()
        for (tag in listOf(null, "*", "W/\"weak\"", "\"one\", \"two\"", "unquoted")) {
            cloud.etag = tag
            val error = assertThrows(DriveIssue::class.java) { cloud.write() }
            assertTrue(error.hint.contains("版本标识"))
        }
        cloud.etag = "\"file-rev-1\""
        cloud.visibility = "PUBLIC"
        assertThrows(CloudCorruption::class.java) { cloud.write() }
        cloud.visibility = "PRIVATE"
        cloud.stale = true
        assertTrue(assertThrows(DriveIssue::class.java) { cloud.write() }.retryable)
        assertTrue(cloud.calls.all { it == "metadata" })
    }

    @Test fun preconditionFailureNeverFallsBackToAnUnconditionalWrite() {
        val cloud = DetailDrive()
        cloud.conflict = true
        assertTrue(assertThrows(DriveIssue::class.java) { cloud.write() }.retryable)
        assertEquals(listOf("metadata", "upload"), cloud.calls)
    }

    private open class SampleScope(private val docs: List<CloudDetail> = emptyList(), override val id: String = "todo") : CloudScope {
        override val title = if (id == "meals") "饮食" else "待办"
        var detailChecks = 0
        override fun snapshot() = buildJsonObject { putJsonArray("records") {} }
        override fun describe(data: JsonObject) = title
        override fun reconcile(local: JsonObject, heads: List<JsonObject>, first: Boolean, files: CloudFiles, restore: JsonObject?) = local
        override fun apply(before: JsonObject, result: JsonObject, checkActive: () -> Unit): JsonObject {
            checkActive()
            return result
        }
        override fun details(data: JsonObject): List<CloudDetail> {
            detailChecks++
            return docs
        }
    }

    @Test fun unchangedDataDoesNotRepublishRevisionsOrDetails() {
        val scope = SampleScope()
        val replica = Replica(folder.root, scope)
        val cloud = FakeDrive()
        repeat(2) {
            val drive = cloud.connect()
            replica.run(drive)
            replica.exportDetails(drive)
            assertTrue(replica.status().success > 0)
        }
        assertEquals("todo", cloud.revision?.str("scope"))
        assertEquals(1, scope.detailChecks)
    }

    @Test fun failedDetailDoesNotBlockCommitOrOtherDetailsAndOnlyFailedKeysRetryAfterRestart() {
        val cloud = DetailDrive().apply { etag = null }
        val scope = SampleScope(listOf(
            CloudDetail(listOf("待办"), "todo.list", "清单", "新内容"),
            CloudDetail(listOf("待办"), "todo.other", "其他", "旧内容")
        ))
        val replica = Replica(folder.root, scope)
        replica.run(cloud.drive)
        val committed = replica.status()
        assertTrue(committed.success > 0)
        assertTrue(committed.detailsPending)
        assertEquals(0, scope.detailChecks)
        assertThrows(DriveIssue::class.java) { replica.exportDetails(cloud.drive) }
        assertEquals(listOf("todo.list", "todo.other"), cloud.listed)
        val restarted = Replica(folder.root, scope)
        assertEquals(committed, restarted.status())
        cloud.etag = "\"file-rev-1\""
        restarted.exportDetails(cloud.drive)
        assertEquals(committed.copy(detailsPending = false), restarted.status())
        assertEquals(listOf("todo.list", "todo.other", "todo.list"), cloud.listed)
        assertEquals(listOf("metadata", "metadata", "upload", "download"), cloud.calls)
    }

    @Test fun editDuringExportLeavesNewDataForTheNextPrimarySync() {
        val cloud = DetailDrive()
        val scope = SampleScope(listOf(
            CloudDetail(listOf("待办"), "todo.other", "其他", "旧内容"),
            CloudDetail(listOf("待办"), "todo.list", "清单", "新内容")
        ))
        val replica = Replica(folder.root, scope)
        replica.run(cloud.drive)
        val committed = replica.status()
        assertThrows(LocalEdit::class.java) {
            replica.exportDetails(cloud.drive) { cloud.listed.isNotEmpty() }
        }
        assertEquals(listOf("todo.other"), cloud.listed)
        assertEquals(committed, replica.status())
        assertTrue(cloud.calls.isEmpty())
    }

    @Test fun handoffFailuresLeavePrimarySyncAndPendingExportsIntact() {
        val meals = object : SampleScope(id = "meals") {
            var hasHint = false
            override fun exchange(files: CloudFiles) {
                if (hasHint) throw CloudIssue("餐照交接未完成")
                throw IllegalArgumentException("raw provider message")
            }
        }
        val replica = Replica(folder.root, meals)
        val drive = FakeDrive().connect()
        assertNull(replica.run(drive))
        assertEquals("交接未完成，请检查表格和授权。", replica.run(drive))
        meals.hasHint = true
        assertEquals("餐照交接未完成", replica.run(drive))
        assertTrue(replica.status().success > 0)
        assertTrue(replica.status().detailsPending)
        replica.exportDetails(drive)
        assertFalse(replica.status().detailsPending)
    }

    @Test fun httpFailuresUseTheSameHintAcrossGroups() {
        for ((code, reason, expected) in listOf(Triple(403, "storageQuotaExceeded", "云端空间"),
            Triple(403, "forbidden", "授权"), Triple(404, "notFound", "404"))) {
            val client = Drive.client().newBuilder().addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("Test")
                    .body("""{"error":{"message":"private","errors":[{"reason":"$reason"}]}}""".toResponseBody()).build()
            }.build()
            val error = assertThrows(DriveIssue::class.java) { Drive("synthetic", client) {}.identify() }
            val hint = syncFailureHint(error, "meals")
            assertTrue(hint.contains(expected))
            assertFalse(hint.contains("private"))
            assertEquals(hint, syncFailureHint(error, "todo"))
        }
        assertTrue(syncFailureHint(SocketTimeoutException(), "meals").contains("超时"))
        assertTrue(syncFailureHint(CloudCorruption(), "meals").contains("校验"))
    }

    @Test fun rootAliasWorksWithOpaqueOrMissingParentAndDelayedVisibility() {
        for (hideRoot in listOf(false, true)) {
            val cloud = FakeDrive(hideRoot, delayFirstList = true)
            val index = DriveIndex()
            val drive = cloud.connect()
            val id = drive.directory(index, "_系统")
            assertEquals(id, drive.directory(index, "_系统"))
            assertEquals(listOf("Toolbox", "_系统"), cloud.folders.map { it.name })
            assertEquals("root", cloud.folders.first().parent)
            assertEquals(cloud.folders.first().id, cloud.folders.last().parent)
            assertEquals(cloud.folders.last().id, id)
            cloud.folders[0] = cloud.folders[0].copy(name = "已改名")
            assertEquals(id, cloud.connect().directory(DriveIndex(), "_系统"))
            assertEquals(2, cloud.folders.size)
            assertEquals(0, cloud.rootReads)
        }
    }

    @Test fun rejectsImpostorsDuplicatesMovesAndSharingWithoutCreatingReplacements() {
        val cloud = FakeDrive(hideRoot = true)
        val index = DriveIndex()
        cloud.connect().directory(index, "_系统")
        val (root, child) = cloud.folders
        fun reject(vararg folders: Folder, saved: DriveIndex = DriveIndex()) {
            cloud.folders.clear()
            cloud.folders.addAll(folders)
            val drive = cloud.connect()
            assertThrows(Exception::class.java) { drive.directory(saved, "_系统") }
            assertEquals(folders.toList(), cloud.folders)
        }
        reject(root.copy(key = "unrelated"), child)
        reject(root, root.copy(id = "same-name", key = "unrelated"), child)
        reject(root, root.copy(id = "duplicate"), child)
        reject(root.copy(parent = "elsewhere"), child)
        reject(root.copy(shared = true), child)
        reject(root, child.copy(parent = "elsewhere"))
        reject(root.copy(id = "replacement"), child.copy(parent = "replacement"), saved = index)
    }
}
