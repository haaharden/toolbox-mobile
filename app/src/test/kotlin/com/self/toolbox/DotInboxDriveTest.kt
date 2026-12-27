package com.self.toolbox

import com.self.toolbox.DriveDirectoryTest.FakeDrive
import com.self.toolbox.DriveDirectoryTest.Folder
import com.self.toolbox.pluginapi.cloudHash
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class DotInboxDriveTest {
    private val name = "Toolbox Dot 收件箱"
    private val key = "dot.inbox.v1"
    private val mime = "application/vnd.google-apps.document"

    private fun Request.export(id: String, body: ResponseBody): Response {
        assertEquals("GET", method)
        assertEquals("/drive/v3/files/$id/export", url.encodedPath)
        assertEquals("text/plain", url.queryParameter("mimeType"))
        return Response.Builder().request(this).protocol(Protocol.HTTP_1_1)
            .code(200).message("Test").body(body).build()
    }

    @Test fun createsAndReusesNativeDocumentPreservingRawText() {
        val cloud = FakeDrive(hideRoot = true)
        var text = ""
        val drive = cloud.connect { request ->
            if (!request.url.encodedPath.endsWith("/export")) return@connect null
            request.export(cloud.folders.single { it.key == key }.id, text.toResponseBody())
        }
        val index = DriveIndex()
        assertEquals("", drive.dotInbox(index))
        val root = cloud.folders.single { it.name == "Toolbox" }
        val dot = cloud.folders.single { it.name == "Dot" }
        assertEquals(root.id, dot.parent)
        val inbox = cloud.folders.single { it.name == name }
        assertEquals(Folder(inbox.id, name, key, dot.id, mimeType = mime), inbox)
        assertEquals(inbox.id, index.pins[key])
        text = "\uFEFF待办\r\n第二行\r\n"
        assertEquals(text, drive.dotInbox(index))
        assertEquals(text, drive.dotInbox(DriveIndex()))
        assertEquals(3, cloud.folders.size)
    }

    @Test fun rechecksBeforeCreatingAndRejectsChangesInOwnershipOrIdentity() {
        val cloud = FakeDrive()
        var queries = 0
        var exports = 0
        val drive = cloud.connect { request ->
            if (request.url.queryParameter("q")?.contains(key) == true && ++queries == 2) {
                val parent = cloud.folders.single { it.name == "Dot" }.id
                cloud.folders.add(Folder("other-device", name, key, parent, mimeType = mime))
            }
            if (!request.url.encodedPath.endsWith("/export")) return@connect null
            exports++
            request.export("other-device", "ok".toResponseBody())
        }
        val index = DriveIndex()
        assertEquals("ok", drive.dotInbox(index))
        assertEquals("other-device", index.pins[key])
        val original = cloud.folders.removeAt(cloud.folders.lastIndex)
        for (changed in listOf(
            original.copy(shared = true), original.copy(parent = "moved"), original.copy(id = "replacement"),
            original.copy(key = "foreign"), original.copy(mimeType = "text/plain"),
        )) {
            cloud.folders.add(changed)
            assertThrows(DriveIssue::class.java) { drive.dotInbox(index) }
            cloud.folders.remove(changed)
        }
        cloud.folders.addAll(listOf(original, original.copy(id = "duplicate")))
        assertThrows(DriveIssue::class.java) { drive.dotInbox(index) }
        assertEquals(4, cloud.folders.size)
        assertEquals(1, exports)
        assertEquals("other-device", index.pins[key])
    }

    @Test fun limitsExportByBytesEvenWithoutContentLengthAndRejectsInvalidUtf8() {
        val cloud = FakeDrive()
        val limit = 1024 * 1024
        val exact = "\uFEFF" + "x".repeat(limit - 3)
        var body = exact.toResponseBody()
        val drive = cloud.connect { request ->
            if (!request.url.encodedPath.endsWith("/export")) return@connect null
            request.export(cloud.folders.single { it.key == key }.id, body)
        }
        val index = DriveIndex()
        assertEquals(exact, drive.dotInbox(index))
        val large = (exact + "x").toByteArray()
        for (overLimit in listOf(large.toResponseBody(), Buffer().write(large).asResponseBody())) {
            body = overLimit
            assertTrue(assertThrows(DriveIssue::class.java) { drive.dotInbox(index) }.hint.contains("1 MiB"))
        }
        body = byteArrayOf(0xc3.toByte(), 0x28).toResponseBody()
        assertTrue(assertThrows(DriveIssue::class.java) { drive.dotInbox(index) }.hint.contains("UTF-8"))
    }

    @Test fun staleReceiptExportsCannotRemoveOrDowngradeAnotherDevicesRows() {
        val cloud = FakeDrive()
        val receiptKey = "dot.receipts.todo"
        val title = "Toolbox Dot 回执-todo.txt"
        val rejected = """{"action":"todo_add","code":"invalid","requestId":"request1","status":"rejected"}""" + "\n"
        val applied = """{"action":"todo_add","id":"b","requestId":"request1","status":"applied"}""" + "\n"
        val other = applied.replace("request1", "request2")
        var remote = applied
        var corrupt = false
        var writes = 0
        val drive = cloud.connect { request ->
            val url = request.url
            val hash = cloudHash(remote.toByteArray())
            val parent = cloud.folders.lastOrNull()?.id
            val body = when (url.encodedPath) {
                "/drive/v3/files" -> {
                    if (url.queryParameter("q")?.contains(receiptKey) != true) return@connect null
                    """{"files":[{"id":"receipts","name":"$title","parents":["$parent"],"mimeType":"text/plain",
                       "ownedByMe":true,"shared":false,"trashed":false,"capabilities":{"canEdit":true},
                       "appProperties":{"tb":"$receiptKey","digest":"$hash"},"sha256Checksum":"$hash"}]}"""
                }
                "/drive/v3/files/receipts" -> {
                    assertEquals("media", url.queryParameter("alt"))
                    if (corrupt) "other bytes" else remote
                }
                "/drive/v2/files/receipts" ->
                    """{"id":"receipts","parents":[{"id":"$parent"}],"etag":"\"rev\"","mimeType":"text/plain",
                       "ownedByMe":true,"shared":false,"labels":{"trashed":false},"capabilities":{"canEdit":true},
                       "sha256Checksum":"$hash","properties":[{"key":"tb","value":"$receiptKey","visibility":"PRIVATE"},
                       {"key":"digest","value":"$hash","visibility":"PRIVATE"}]}"""
                "/upload/drive/v2/files/receipts" -> {
                    assertEquals("PUT", request.method)
                    assertEquals("\"rev\"", request.header("If-Match"))
                    writes++
                    remote = Buffer().apply { request.body!!.writeTo(this) }.readUtf8()
                        .substringAfter("Content-Type: text/plain\r\n\r\n").substringBefore("\r\n--")
                    """{"id":"receipts"}"""
                }
                else -> return@connect null
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Test")
                .body(body.toResponseBody()).build()
        }
        val index = DriveIndex()
        fun write(value: String) = drive.detail(index, listOf("Dot"), receiptKey, title, value)
        for (stale in listOf("", other, rejected + other, applied.replace("\"b\"", "\"c\"")))
            assertThrows(LocalEdit::class.java) { write(stale) }
        assertThrows(DriveIssue::class.java) { write(applied + applied) }
        corrupt = true
        assertTrue(assertThrows(DriveIssue::class.java) { write(applied + other) }.retryable)
        assertEquals(0, writes)
        corrupt = false
        remote = rejected
        write(applied)
        assertEquals(applied, remote)
        val winning = applied.replace("\"b\"", "\"a\"") + other
        write(winning)
        assertEquals(winning, remote)
        write(winning)
        assertEquals(2, writes)
    }
}
