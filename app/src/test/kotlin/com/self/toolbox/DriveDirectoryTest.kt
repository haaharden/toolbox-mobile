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

        fun connect(): Drive {
            val http = Drive.client().newBuilder().addInterceptor { chain ->
                val request = chain.request()
                var status = 200
                val body = when (val path = request.url.encodedPath) {
                    "/drive/v3/about" -> buildJsonObject { putJsonObject("user") { put("permissionId", "synthetic") } }
                    "/drive/v3/files/root" -> { rootReads++; status = 404; buildJsonObject {} }
                    "/drive/v3/files" -> when {
                        request.method == "POST" -> create(request)
                        request.url.queryParameter("spaces") == "appDataFolder" -> buildJsonObject { putJsonArray("files") {} }
                        else -> list(request.url.queryParameter("q")!!)
                    }
                    "/drive/v3/changes/startPageToken" -> buildJsonObject { put("startPageToken", "1") }
                    "/drive/v3/changes" -> buildJsonObject { put("newStartPageToken", "2"); putJsonArray("changes") {} }
                    else -> throw AssertionError("Unexpected Drive request: $path")
                }
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("Test")
                    .body(body.toString().toResponseBody()).build()
            }.build()
            return Drive("synthetic", http) {}.also { assertEquals(cloudHash("synthetic".toByteArray()), it.identify()) }
        }
    }

    private class EmptyReader : CloudScope {
        override val id = "reader"
        override val title = "阅读"
        override val prefix = "ToolboxReader-v1-"
        var detailChecks = 0
        override fun snapshot() = buildJsonObject { putJsonObject("books") {}; putJsonObject("revisions") {} }
        override fun describe(data: JsonObject) = "空书架"
        override fun reconcile(local: JsonObject, heads: List<JsonObject>, first: Boolean, files: CloudFiles, restore: JsonObject?) =
            JsonObject(local + ("seen" to JsonArray(emptyList())))
        override fun apply(before: JsonObject, result: JsonObject, checkActive: () -> Unit): JsonObject {
            assertTrue("seen" in result)
            return snapshot()
        }
        override fun details(data: JsonObject): List<CloudDetail> {
            detailChecks++
            return emptyList()
        }
    }

    @Test fun emptyLegacyReaderCanMigrateAndDeviceOnlyFieldsDoNotRepublishDetails() {
        for (hasCheckpoint in listOf(false, true)) {
            val account = folder.newFolder()
            if (hasCheckpoint) File(account, "reader.json").atomic("""{"success":10,"index":{"files":{}}}""")
            val reader = EmptyReader()
            val replica = Replica(File(account, "v2"), reader)
            val cloud = FakeDrive()
            replica.run(cloud.connect(), hidden = true)
            assertTrue(replica.status().first > 0)
            replica.run(cloud.connect())
            assertEquals(1, reader.detailChecks)
        }
    }

    @Test fun missingPreviouslyIndexedHiddenFilesBlockMigration() {
        val oldName = "r-" + "a".repeat(64)
        File(folder.root, "reader.json").atomic("""{"success":10,"index":{"files":{"id":"$oldName"}}}""")
        val replica = Replica(File(folder.root, "v2"), EmptyReader())
        assertThrows(MigrationIssue::class.java) { replica.run(FakeDrive().connect(), hidden = true) }
        assertEquals(0L, replica.status().first)
    }

    @Test fun httpFailuresAreNotReportedAsDamagedBooksOrLocalStorage() {
        for ((code, reason, expected) in listOf(Triple(403, "storageQuotaExceeded", "云端空间"),
            Triple(403, "forbidden", "授权"), Triple(404, "notFound", "404"))) {
            val client = Drive.client().newBuilder().addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("Test")
                    .body("""{"error":{"message":"private","errors":[{"reason":"$reason"}]}}""".toResponseBody()).build()
            }.build()
            val error = assertThrows(DriveIssue::class.java) { Drive("synthetic", client) {}.identify() }
            val hint = syncFailureHint(error, "reader")
            assertTrue(hint.contains(expected))
            assertFalse(hint.contains("private"))
            assertEquals(hint, syncFailureHint(error, "todo"))
        }
        assertTrue(syncFailureHint(SocketTimeoutException(), "reader").contains("超时"))
        assertTrue(syncFailureHint(CloudCorruption(), "reader").contains("校验"))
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
