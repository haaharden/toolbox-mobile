package com.self.toolbox

import com.self.toolbox.pluginapi.CloudFiles
import com.self.toolbox.pluginapi.cloudHash
import java.io.File
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkspaceV2Test {
    @Test fun startupReadsValidatedOriginalTextAndCanRetryAfterAnError() {
        val files = temp.newFolder()
        val store = WorkspaceStorage(files, temp.newFolder())
        assertEquals("null", store.loadForPage { fail("unexpected initial data") })
        val file = File(files, "phone-todo-data/workspace-v2/state.json")
        file.parentFile!!.mkdirs()
        for (bad in listOf("broken", """{"schema":2}""")) {
            file.writeText(bad)
            assertTrue(runCatching { store.loadForPage {} }.isFailure)
            assertEquals(bad, file.readText())
        }
        val text = """{ "schema":2,"todos":[],"folders":[],"notes":[{"title":"测试"}],"cloud":{"account":"test","notes":true} }"""
        file.writeText(text)
        var count = 0
        assertEquals(text, store.loadForPage { count = it.getValue("notes").jsonArray.size })
        assertEquals(1, count)
        assertTrue(store.permits("test","notes"))
        file.writeText(text.replace("测试","第二次"))
        assertTrue(store.loadForPage {}.contains("第二次"))
    }

    @Test fun weeklySkipsSundayAndMonthlyKeepsItsAnchor() {
        fun dates(kind: String, day: String): List<String> {
            val doc = wire.parseToJsonElement("""{"todos":[{"id":"a","text":"t","day":"$day","time":"09:00","deleted":false,"done":false,"cycle":{"kind":"$kind","interval":1,"anchor":"$day","weekdays":[1,2,3,4,5,6]}}]}""").jsonObject
            return dueTodos(doc, java.time.ZoneOffset.UTC, 0).map { java.time.Instant.ofEpochMilli(it.at).toString().take(10) }
        }
        assertEquals(listOf("2026-12-26","2026-12-28","2026-12-29"), dates("weekly","2026-12-26"))
        assertEquals(listOf("2027-01-31","2027-02-28","2027-03-31"), dates("monthly","2027-01-31"))
    }
    @Test fun onlyPendingTimedTodosCanScheduleNotifications() {
        val active = """{"id":"t","text":"test","day":"2027-01-01","time":"08:10","done":false,"deleted":false}"""
        val rows = listOf(active, active.replace("false", "true"), active.replace("08:10", "25:00"),
            active.replace("08:10", ""), active.replace("2027-01-01", "2027-02-29"))
        val doc = buildJsonObject { put("todos", JsonArray(rows.map { wire.parseToJsonElement(it) })) }
        assertEquals(listOf(DueTodo("t","test",java.time.Instant.parse("2027-01-01T00:10:00Z").toEpochMilli(), clockText = "08:10")),
            dueTodos(doc, java.time.ZoneId.of("Asia/Shanghai")))
    }

    @get:Rule val temp = TemporaryFolder()
    private val photos = "data:image/png;base64,AQIDBA=="
    private fun state(text: String): JsonObject = buildJsonObject {
        put("schema", 2)
        put("scope", "notes")
        putJsonArray("folders") {}
        putJsonArray("notes") {
            addJsonObject {
                put("title", text)
                put("html", "<p>$text</p><img src=\"$photos\">")
                putJsonArray("attachments") { addJsonObject { put("data", photos) } }
            }
        }
    }

    private class FakeFiles : CloudFiles {
        val entries = linkedMapOf<String, ByteArray>()
        override fun checkActive() {}
        override fun names() = entries.keys
        override fun read(name: String): ByteArray = entries.getValue(name)
        override fun put(name: String, bytes: ByteArray) {
            assertEquals(name.substring(2), cloudHash(bytes))
            entries.putIfAbsent(name, bytes)
        }
    }

    @Test fun independentHeadsSurviveAndEveryBlobIsAuthenticated() {
        val files = FakeFiles()
        val a = WorkspaceReplica("notes", temp.newFolder())
        val b = WorkspaceReplica("notes", temp.newFolder())
        assertThrows(DriveIssue::class.java) { a.push(state("无父版本")) { files } }
        assertTrue(a.pull { files }.isEmpty())
        assertTrue(b.pull { files }.isEmpty())
        a.push(state("上午")) { files }
        b.push(state("下午")) { files }
        assertEquals(1, files.names().count { it.startsWith("b-") })
        val name = "b-" + cloudHash(photos.toByteArray())
        assertEquals(photos, files.entries.getValue(name).decodeToString())
        val head = json(files.entries.values.last())
        assertEquals(JsonPrimitive(2), head["version"])
        assertFalse(head.toString().contains("base64"))
        assertTrue(head.toString().contains("\$parts"))
        assertEquals(setOf(state("上午"), state("下午")), a.pull { files }.toSet())
        a.push(state("合并")) { files }
        assertEquals(2, json(files.entries.values.last()).getValue("parents").jsonArray.size)
        assertEquals(state("合并"), b.pull { files }.single())
        val count = files.entries.size
        b.push(state("合并")) { files }
        assertEquals(count, files.entries.size)
        files.entries[name] = "bad".toByteArray()
        val another = WorkspaceReplica("notes", temp.newFolder())
        assertThrows(CloudCorruption::class.java) { another.pull { files } }
        assertThrows(CloudCorruption::class.java) { WorkspaceReplica("todos", temp.newFolder()).pull { files } }
    }

    @Test fun compactCloudPhotosRoundTripAndFailClosedOnLocalCorruption() {
        val files = FakeFiles()
        val desktop = WorkspaceReplica("notes", temp.newFolder())
        val root = temp.newFolder()
        val store = WorkspaceStorage(root, temp.newFolder())
        val phone = WorkspaceReplica("notes", temp.newFolder(), store)
        val image = "data:image/jpeg;base64," + "QUJD".repeat(75000)
        val key = "b-" + cloudHash(image.toByteArray())
        val ref = "toolbox-local-blob://$key"
        fun doc(value: String, title: String) = JsonObject(state(title) + ("history" to buildJsonArray {
            add(value)
            add("<img src='$value'><img src='$photos'>")
        }))
        desktop.pull { files }
        desktop.push(doc(image, "first")) { files }
        val initial = files.entries.size
        val compact = phone.pull { files }.single().jsonObject
        assertEquals(doc(ref, "first"), compact)
        assertEquals(image, store.rehydrateText(ref))
        phone.push(compact) { files }
        assertEquals(initial, files.entries.size)
        phone.pull { files }
        phone.push(doc(ref, "changed")) { files }
        assertFalse(files.entries.values.last().decodeToString().contains("toolbox-local-blob"))
        assertEquals(doc(image, "changed"), desktop.pull { files }.single())

        phone.pull { files }
        val local = File(root, "phone-todo-data/workspace-v2/blobs/$key")
        local.writeText("corrupt")
        assertThrows(IllegalStateException::class.java) { phone.push(doc(ref, "bad")) { files } }
        assertEquals(initial + 1, files.entries.size)
        phone.pull { files }
        assertEquals(image, store.rehydrateText(ref))
        // Expanding a thousand historical mentions would exceed a 256 MiB phone heap.
        val history = JsonObject(compact + ("history" to JsonArray(List(1000) { JsonPrimitive(ref) })))
        phone.push(history) { files }
        assertEquals(history, phone.pull { files }.single())
        assertTrue(files.entries.values.last().size < 120000)
    }

    @Test fun mismatchedScopesAndMissingParentsCannotPublish() {
        val files = FakeFiles()
        val rep = WorkspaceReplica("notes", temp.newFolder())
        rep.pull { files }
        val bad = JsonObject(state("s") + ("todos" to JsonArray(emptyList())))
        assertThrows(CloudCorruption::class.java) { rep.push(bad) { files } }
        assertTrue(files.entries.isEmpty())
        rep.push(state("s")) { files }
        rep.pull { files }
        rep.push(state("t")) { files }
        files.entries.remove(files.names().first { it.startsWith("r-") })
        assertThrows(CloudCorruption::class.java) { WorkspaceReplica("notes", temp.newFolder()).pull { files } }
    }

    @Test fun driveDirectoryIsIsolatedFromSevenOldScopes() {
        val fake = DriveDirectoryTest.FakeDrive()
        val drive = fake.connect()
        for (scope in workspaceScopes) {
            assertTrue(drive.collection("Toolbox-v2-$scope-", DriveIndex()).names().isEmpty())
        }
        assertEquals(listOf("Toolbox", "_系统", "v2"), fake.folders.map { it.name })
        assertEquals(fake.folders[1].id, fake.folders.last().parent)
    }

    @Test fun saveRecoveryAndLegacyImportPreserveSeparateRecords() {
        val root = temp.newFolder()
        val noBackup = temp.newFolder()
        val storage = WorkspaceStorage(root, noBackup)
        val old = File(root, "phone-todo-data").apply { mkdirs() }
        val source = File(old, "data.json").apply { writeText("""{"version":1}""") }
        val transaction = File(old, "pending-commit.json")
        val post = """{"version":2}"""
        transaction.writeText(buildJsonObject { put("data.json", post); put("rewards.json", "{}") }.toString())
        File(old, "journals.json").writeText("invalid")
        assertEquals(JsonNull, storage.legacy()["journals.json"])
        assertEquals(post, storage.legacy()["data.json"].toString())
        assertEquals("""{"version":1}""", source.readText())
        assertNull(storage.load())
        val world = buildJsonObject {
            put("schema", 2)
            putJsonArray("todos") {}
            put("notes", state("笔记").getValue("notes"))
            putJsonArray("folders") {}
            putJsonObject("cloud") { put("account", "a"); put("notes", true) }
        }
        storage.save(world)
        assertTrue(storage.permits("a", "notes"))
        assertFalse(storage.permits("b", "notes"))
        assertFalse(storage.permits("a", "todos"))
        assertThrows(IllegalArgumentException::class.java) { storage.save(buildJsonObject {}) }
        assertEquals(world, WorkspaceStorage(root, noBackup).load())
        val recovery = LocalRecovery(root, noBackup, "dev") { dir, _ -> WorkspaceStorage(dir, noBackup).validateRecovery() }
        storage.protectBeforeRestore()
        assertEquals("before-restore", recovery.list().single().kind)
        val point = recovery.create()
        assertEquals(point, recovery.verify(point.id))
        assertTrue(transaction.isFile)
        transaction.writeText("""{"../evil":"{}"}""")
        assertThrows(IllegalArgumentException::class.java) { storage.legacy() }
    }

    @Test fun verifiedLegacyBackupSurvivesEarlyWorkspaceSaveAndRetries() {
        val root = temp.newFolder()
        val noBackup = temp.newFolder()
        val storage = WorkspaceStorage(root, noBackup)
        val world = """{"schema":2,"todos":[],"notes":[],"folders":[]}"""
        assertNull(storage.saveFromPage(world))
        assertNull(storage.protectLegacyTree())
        val dir = File(root, "phone-todo-data")
        val data = File(dir, "data.json").apply { writeText("""{"todos":[]}""") }
        val first = requireNotNull(storage.protectLegacyTree())
        assertEquals(first, storage.protectLegacyTree())
        val point = File(noBackup,"local-recovery/${first.id}/phone-todo-data/data.json")
        assertEquals(data.readText(), point.readText())
        point.writeText("corrupt")
        val repaired = requireNotNull(storage.protectLegacyTree())
        assertNotEquals(first.id, repaired.id)
        data.writeText("""{"todos":[{"text":"原文"}]}""")
        assertNotEquals(repaired.id, storage.protectLegacyTree()?.id)
        val committed = """{"schema":2,"todos":[{"text":"原文"}],"notes":[],"folders":[],"migration":{"reviewed":true,"manifest":[{"state":"mapped"}],"warnings":[]}}"""
        assertEquals("committed todos=1 notes=0 folders=0 mapped=1 warnings=0", storage.saveFromPage(committed))
        assertNull(storage.saveFromPage(committed))
        assertThrows(IllegalArgumentException::class.java) { storage.saveFromPage("{}") }
        assertEquals(wire.parseToJsonElement(committed), storage.load())
    }

    @Test fun corruptOrMissingPrimaryCanOnlyPreviewBakWithWarning() {
        val root = temp.newFolder()
        val old = File(root, "phone-todo-data").apply { mkdirs() }
        val storage = WorkspaceStorage(root, temp.newFolder())
        File(old, "data.json.bak").writeText("""{"todos":[]}""")
        assertEquals(JsonNull, storage.legacy()["data.json.bak"])
        File(old, "data.json").writeText("broken")
        assertEquals(JsonNull, storage.legacy()["data.json.bak"])
        assertEquals("""{"todos":[]}""", storage.legacy()["data.json"].toString())
        File(old, "data.json").writeText("""{"version":6}""")
        assertFalse(storage.legacy().containsKey("data.json.bak"))
    }

    @Test fun oldImagesCannotReadUnrelatedData() {
        val root = temp.newFolder()
        val storage = WorkspaceStorage(root, temp.newFolder())
        val bytes = byteArrayOf(1, 2, 3, 4)
        val hash = cloudHash(bytes)
        val old = File(root, "phone-todo-data")
        val dir = File(old, "meals/images").apply { mkdirs() }
        File(dir, "$hash.jpg").writeBytes(bytes)
        assertEquals("data:image/jpeg;base64,AQIDBA==", storage.legacyFile("meals/$hash.jpg"))
        assertThrows(IllegalArgumentException::class.java) { storage.legacyFile("meals/images/../../x.jpg") }
        File(dir, "$hash.jpg").writeBytes(byteArrayOf(7))
        assertThrows(IllegalStateException::class.java) { storage.legacyFile("meals/$hash.jpg") }
    }

    @Test fun optionalV1CloudLookupNeverCreatesDirectoriesOrAcceptsWrites() {
        val fake = DriveDirectoryTest.FakeDrive()
        val drive = fake.connect { request ->
            assertEquals("GET", request.method)
            null
        }
        for (scope in legacyScopes) {
            val files = drive.legacyFiles(scope)
            assertTrue(files.names().isEmpty())
            assertThrows(UnsupportedOperationException::class.java) { files.put("r-test", byteArrayOf()) }
        }
        assertTrue(fake.folders.isEmpty())
        assertThrows(CloudCorruption::class.java) { drive.legacyFiles("notes") }
    }

    @Test fun oldCloudImportKeepsOnlyCurrentEpochAndReferencedMedia() {
        val files = FakeFiles()
        val image = byteArrayOf(1, 2, 3, 4)
        val hash = cloudHash(image)
        val inactive = byteArrayOf(9)
        files.put("b-$hash", image)
        files.put("b-" + cloudHash(inactive), inactive)
        val epoch = "000000000001-" + "f".repeat(32)
        fun add(seq: String, id: String, parents: List<String>): String {
            val doc = buildJsonObject {
                put("v", 1); put("scope", "meals"); put("epoch", seq)
                put("parents", JsonArray(parents.map(::JsonPrimitive)))
                putJsonObject("data") { putJsonArray("records") {
                    addJsonObject { put("id", id); put("hash", hash) }
                } }
            }
            val bytes = doc.toString().toByteArray()
            val name = "r-" + cloudHash(bytes)
            files.put(name, bytes)
            return name
        }
        val first = add("", "first", emptyList())
        add("", "retired", listOf(first))
        val branchA = add(epoch, "current", listOf(first))
        val branchB = add(epoch, "concurrent", listOf(first))
        val archive = LegacyDriveImport(temp.newFolder())
        val data = archive.documents(setOf("meals")) { scope ->
            assertEquals("meals", scope)
            files
        }
        assertEquals(setOf("Toolbox-v1-meals-$branchA", "Toolbox-v1-meals-$branchB"), data.keys)
        assertEquals(setOf("meals/$hash"), archive.imageFiles().keys)
        val storage = WorkspaceStorage(temp.newFolder(), temp.newFolder())
        storage.legacyImages = archive.imageFiles()
        assertEquals("data:image/jpeg;base64,AQIDBA==", storage.legacyFile("meals/$hash.jpg"))
        assertThrows(IllegalArgumentException::class.java) { archive.documents(emptySet()) { files } }
        assertThrows(IllegalArgumentException::class.java) { archive.documents(setOf("../etc")) { files } }
        files.entries[branchA] = "damaged".toByteArray()
        assertThrows(CloudCorruption::class.java) {
            LegacyDriveImport(temp.newFolder()).documents(setOf("meals")) { files }
        }
    }

    @Test fun webViewOnlyServesPackagedAssets() {
        val url = "https://workspace.toolbox.invalid/"
        assertEquals("boot.js", workspaceAsset(url + "boot.js"))
        assertEquals("workspace.js", workspaceAsset(url + "workspace.js"))
        assertEquals("workbench.js", workspaceAsset(url + "workbench.js"))
        assertEquals("knowledge.js", workspaceAsset(url + "knowledge.js"))
        assertEquals("workbench.css", workspaceAsset(url + "workbench.css"))
        assertEquals("index.html", workspaceAsset(url + "index.html"))
        for (u in listOf("https://example.org/workspace.js", "file:///data/data.json",
            url + "../android.js", url + "index.html?debug", url + "notes.json")) {
            assertNull(workspaceAsset(u))
        }
    }

    @Test fun largeInlineImagesDehydrateToLocalBlobsAndRehydrateTransparently() {
        val root = temp.newFolder()
        val storage = WorkspaceStorage(root, temp.newFolder())
        val bigImage = "data:image/png;base64," + "A".repeat(24000)
        val payload = buildJsonObject {
            put("schema", 2)
            putJsonArray("todos") {}
            putJsonArray("folders") {}
            putJsonArray("notes") {
                addJsonObject {
                    put("id", "n1")
                    put("title", "图集")
                    put("html", "<figure><img src=\"$bigImage\" alt=\"shot\"></figure><figure><img src=\"$bigImage\" alt=\"dup\"></figure>")
                }
            }
        }
        storage.save(payload)
        val rawState = File(root, "phone-todo-data/workspace-v2/state.json").readText()
        assertTrue(rawState.contains("toolbox-local-blob://b-"))
        assertFalse(rawState.contains("A".repeat(2000)))
        assertEquals(payload, WorkspaceStorage(root, temp.newFolder()).load())

        val key = Regex("""toolbox-local-blob://(b-[0-9a-f]{64})""").find(rawState)!!.groupValues[1]
        // Compact page load keeps blob references tiny while binary reader & rehydrators serve verified image data
        val compact = WorkspaceStorage(root, temp.newFolder()).loadCompactForPage {}
        assertTrue(compact.contains("toolbox-local-blob://$key"))
        assertFalse(compact.contains("A".repeat(2000)))
        val bin = storage.readBlobBinary(key)
        assertNotNull(bin)
        assertEquals("image/png", bin!!.first)
        assertEquals("A".repeat(24000), java.util.Base64.getEncoder().encodeToString(bin.second))
        assertEquals("<img src=\"$bigImage\">", storage.rehydrateText("<img src=\"toolbox-local-blob://$key\">"))

        File(root, "phone-todo-data/workspace-v2/blobs/$key").writeText("corrupt")
        assertNull(storage.readBlobBinary(key))
        assertThrows(IllegalStateException::class.java) { WorkspaceStorage(root, temp.newFolder()).load() }
    }
}
