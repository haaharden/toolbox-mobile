package com.self.toolbox

import java.io.File
import java.net.URI
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Launched by desktop tests/drive.test.ts with a synthetic local mock Drive server. */
class DriveInteropTest {
    @Test fun roundTrip() {
        val server = System.getenv("TOOLBOX_TEST_DRIVE")
        assumeTrue(!server.isNullOrEmpty())
        val endpoint = URI(server).also { require(it.host == "127.0.0.1" && it.port > 0) }
        val root = File(requireNotNull(System.getenv("TOOLBOX_TEST_PROFILE"))).apply { mkdirs() }
        val client = Drive.client().newBuilder().addInterceptor { chain ->
            val url = chain.request().url.newBuilder().scheme("http").host(endpoint.host).port(endpoint.port).build()
            chain.proceed(chain.request().newBuilder().url(url).build())
        }.build()
        val drive = Drive("synthetic", client) {}
        drive.identify()

        // Verify Android reads Desktop's v2 notes (with embedded image blob) and todos, edits both, and pushes back.
        for (scope in listOf("todos", "notes")) {
            val replica = WorkspaceReplica(scope, File(root, "workspace/$scope"))
            val open = { index: DriveIndex -> drive.collection("Toolbox-v2-$scope-", index) }
            val state = replica.pull(open).single().jsonObject
            val record = state.getValue(scope).jsonArray.single().jsonObject
            val changed = buildJsonObject {
                record.forEach { (key, value) -> put(key, value) }
                put("updated", 2)
                if (scope == "notes") {
                    assertEquals("<p>桌面初稿</p><img src=\"data:image/png;base64,aGVsbG8=\">", record.str("html"))
                    put("title", "手机改稿")
                } else {
                    assertEquals("跨端验证", record.str("text"))
                    put("done", true)
                }
            }
            replica.push(JsonObject(state + (scope to JsonArray(listOf(changed)))), open)
        }

        // Verify legacy v1 cloud import still works cleanly across platforms.
        val archive = LegacyDriveImport(File(root, "v1-test"))
        val docs = archive.documents(setOf("todo", "meals"), drive::legacyFiles)
        assertEquals(setOf("todo", "meals"), docs.values.map { it.jsonObject.str("scope") }.toSet())
        assertTrue(archive.imageFiles().keys.any { it.startsWith("meals/") })
    }
}
