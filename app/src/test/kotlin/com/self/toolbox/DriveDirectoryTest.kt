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
    internal data class Folder(
        val id: String, val name: String, val key: String, val parent: String, val shared: Boolean = false,
        val mimeType: String = "application/vnd.google-apps.folder",
    ) {
        fun metadata(hideRoot: Boolean) = buildJsonObject {
            put("id", id); put("name", name); put("mimeType", mimeType)
            put("ownedByMe", true); put("shared", shared); put("trashed", false)
            putJsonObject("capabilities") { put("canEdit", true) }
            putJsonObject("appProperties") { put("tb", key) }
            if (parent != "root" || !hideRoot) putJsonArray("parents") { add(if (parent == "root") "real-root-id" else parent) }
        }
    }

    internal class FakeDrive(
        val hideRoot: Boolean = false, var delayFirstList: Boolean = false, val allowRevisions: Boolean = false,
    ) {
        val folders = mutableListOf<Folder>()
        var rootReads = 0
        val revisions = mutableMapOf<String, JsonObject>()
        val revision get() = revisions.values.lastOrNull()
        private fun create(request: Request): JsonObject {
            val meta = json(Buffer().apply { request.body!!.writeTo(this) }.readByteArray())
            val mimeType = meta.str("mimeType")
            assertTrue(mimeType in setOf("application/vnd.google-apps.folder", "application/vnd.google-apps.document"))
            val parent = meta["parents"]?.jsonArray?.single()?.jsonPrimitive?.content ?: "root"
            val folder = Folder("item-${folders.size}", meta.str("name"), meta.getValue("appProperties").jsonObject.str("tb"), parent, mimeType = mimeType)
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
                        if (!allowRevisions) assertNull("Unchanged data must not create another revision", revision)
                        val payload = Buffer().apply { request.body!!.writeTo(this) }.readUtf8()
                        val bytes = payload.substringAfter("Content-Type: application/octet-stream\r\n\r\n")
                            .substringBefore("\r\n--").toByteArray()
                        val id = "revision-${revisions.size}"
                        revisions[id] = json(bytes)
                        assertTrue(payload.contains("Toolbox-v1-${revision!!.str("scope")}-r-${cloudHash(bytes)}"))
                        buildJsonObject { put("id", id) }
                    }
                    else -> revisions[path.removePrefix("/drive/v3/files/")] ?: throw AssertionError("Unexpected Drive request: $path")
                }
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("Test")
                    .body(body.toString().toResponseBody()).build()
            }.build()
            return Drive("synthetic", http) {}.also { assertEquals(cloudHash("synthetic".toByteArray()), it.identify()) }
        }
    }

    @Test fun focusProbeSeparatesScopesAndBacksOff() {
        var scope = "todo"
        val drive = FakeDrive().connect { request ->
            if (request.url.encodedPath != "/drive/v3/changes") return@connect null
            assertEquals("verified", request.url.queryParameter("pageToken"))
            val page = buildJsonObject {
                putJsonArray("changes") {
                    addJsonObject {
                        put("removed", false)
                        putJsonObject("file") { putJsonObject("appProperties") { put("tb", "Toolbox-v1-$scope-r-record") } }
                    }
                }
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Synthetic")
                .body(page.toString().toResponseBody()).build()
        }
        assertFalse(drive.focusChanged("verified"))
        assertEquals(5_000L, focusPollDelay(true, false, true, 0))
        assertEquals(30_000L, focusPollDelay(true, false, false, 0))
        assertEquals(60_000L, focusPollDelay(true, true, true, 60_000))
        assertEquals(1_500L, focusRetryWait(30_000L, true))
        assertEquals(30_000L, focusRetryWait(30_000L, false))
        assertTrue(shouldAttemptFocusProbe(0L, 1_000L, 900L))
        assertFalse(shouldAttemptFocusProbe(30_000L, 1_500L, 1_000L))
        assertTrue(shouldAttemptFocusProbe(30_000L, 3_000L, 1_000L))
        val todoOnlyError = CloudState(rows = listOf(
            CloudRow("todo", "待办", enabled = true, error = "临时错误"),
            CloudRow("focus", "专注", enabled = true, error = null),
        ))
        assertTrue(todoOnlyError.needsRetry)
        assertFalse(todoOnlyError.focusNeedsRetry)
        assertTrue(todoOnlyError.copy(rows = todoOnlyError.rows.map {
            if (it.id == "focus") it.copy(error = "专注错误") else it
        }).focusNeedsRetry)
        assertTrue(todoOnlyError.copy(error = "全局错误").focusNeedsRetry)
        scope = "focus"
        val start = System.nanoTime()
        if (System.getenv("TOOLBOX_MEASURE_FOCUS") == "1")
            Thread.sleep(focusPollDelay(true, true, false, 0))
        assertTrue(drive.focusChanged("verified"))
        println("Isolated focus probe elapsed ms=" + (System.nanoTime() - start) / 1_000_000)
    }

    @Test fun aboutUsesOnlyVerifiedOwnerAndNeverKeepsAnOlderAddress() {
        var id: JsonElement = JsonPrimitive("synthetic")
        var email: JsonElement? = JsonPrimitive("  Test+drive@example.org ")
        val drive = FakeDrive().connect { request ->
            assertEquals("/drive/v3/about", request.url.encodedPath)
            assertEquals("user(permissionId,emailAddress)", request.url.queryParameter("fields"))
            val result = buildJsonObject {
                putJsonObject("user") {
                    put("permissionId", id)
                    email?.let { put("emailAddress", it) }
                }
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Test")
                .body(result.toString().toResponseBody()).build()
        }
        val owner = cloudHash("synthetic".toByteArray())
        assertEquals("Test+drive@example.org", drive.accountEmail)
        for (bad in listOf(null, JsonNull, JsonPrimitive(123), buildJsonObject {}, JsonPrimitive("bad@a@b"),
            JsonPrimitive("name\n@example.org"), JsonPrimitive("a\u202E@example.org"), JsonPrimitive("a".repeat(320) + "@b"))) {
            email = bad
            assertEquals(owner, drive.identify(owner))
            assertNull(drive.accountEmail)
        }
        email = JsonPrimitive("updated@example.org")
        assertEquals(owner, drive.identify(owner))
        assertEquals("updated@example.org", drive.accountEmail)
        for (invalid in listOf(JsonPrimitive("another-owner"), JsonPrimitive("  "), JsonNull, JsonPrimitive(123))) {
            id = invalid
            assertThrows(LoginRequired::class.java) { drive.identify(owner) }
            assertNull(drive.accountEmail)
        }
        assertThrows(LoginRequired::class.java) { drive.identify() }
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

    @Test fun focusScopeUsesRealReplicaWithoutBlobsOrReadableDetails() {
        val cloud = FakeDrive()
        var current = json(File("../plugins/todo/contract/drive/focus.json").readBytes()).getValue("data").jsonObject
        val adapter = Class.forName("com.self.phonetodo.focus.FocusCloud").constructors.single()
            .newInstance({ error("Only the real merge codec runs in this fixture") }) as CloudScope
        var afterSyncCalls = 0
        val scope = object : CloudScope by adapter {
            override fun snapshot() = current
            override fun apply(before: JsonObject, result: JsonObject, checkActive: () -> Unit): JsonObject {
                checkActive()
                assertEquals(current, before)
                current = result
                return result
            }
            override fun afterSync() {
                assertTrue(File(folder.root, "focus.json").isFile)
                afterSyncCalls++
            }
        }
        repeat(2) {
            val repo = Replica(folder.root, scope)
            val drive = cloud.connect()
            repo.run(drive)
            repo.exportDetails(drive)
            assertFalse(repo.status().detailsPending)
            assertNotNull(repo.cursor())
        }
        assertEquals(2, afterSyncCalls)
        assertEquals("focus", cloud.revision?.str("scope"))
        assertEquals(current, cloud.revision?.get("data"))
        assertEquals(listOf("Toolbox", "_系统"), cloud.folders.map { it.name })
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
        assertFalse(cloud.revision!!.containsKey("dot"))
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
