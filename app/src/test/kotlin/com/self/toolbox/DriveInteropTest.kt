package com.self.toolbox

import com.self.phonetodo.data.*
import com.self.phonetodo.sync.TodoCloud
import com.self.phonetodo.sync.TodoStores
import com.self.toolbox.pluginapi.CloudFiles
import com.self.toolbox.pluginapi.CloudScope
import com.self.phonetodo.model.MealType
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.URI
import java.util.Base64
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

/** Launched by desktop tests/drive.test.ts, with separate processes and one synthetic profile. */
class DriveInteropTest {
    private fun mealPhoto(width: Int, height: Int) = ByteArrayOutputStream().apply {
        check(ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "jpg", this))
    }.toByteArray()

    // The direct JUnit runner uses stdin/stdout when loopback sockets are unavailable.
    // Only synthetic payloads and If-Match cross the pipe. Never serialize request headers.
    private val replies by lazy { System.`in`.bufferedReader(Charsets.UTF_8) }
    private fun fixtureResponse(request: Request): Response {
        require(request.header("Authorization") == "Bearer synthetic" && request.header("Cookie") == null)
        val url = request.url
        require(url.host in setOf("www.googleapis.com", "sheets.googleapis.com"))
        require(url.queryParameterNames.none { it in setOf("access_token", "key", "oauth_token") })
        val packet = buildJsonObject {
            put("path", url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: ""))
            put("method", request.method)
            request.header("If-Match")?.let { put("ifMatch", it) }
            val body = Buffer().apply { request.body?.writeTo(this) }.readByteArray()
            put("body", Base64.getEncoder().encodeToString(body))
        }
        // JUnit's progress dots have no trailing newline.
        println("\nDRIVE_REQUEST $packet")
        System.out.flush()
        val reply = Json.parseToJsonElement(checkNotNull(replies.readLine()) { "Fixture pipe closed" }).jsonObject
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(reply.getValue("status").jsonPrimitive.int).message("Fixture")
            .body(Base64.getDecoder().decode(reply.str("body")).toResponseBody()).build()
    }

    @Test fun sharedSamplesPreserveExtensionsAndScopeBoundaries() {
        val folder = File("../plugins/todo/contract/drive")
        val files = object : CloudFiles {
            override fun checkActive() {}
            override fun names() = emptySet<String>()
            override fun read(name: String): ByteArray = error("read")
            override fun put(name: String, bytes: ByteArray) = error("write")
        }
        for (key in listOf("todo", "habits")) {
            val node = json(File(folder, "$key.json").readBytes())
            assertEquals(key, node.str("scope"))
            val data = node.getValue("data").jsonObject
            val adapter = TodoCloud({ error("projection must be pure") }, key == "habits")
            val merged = adapter.reconcile(data, listOf(data), false, files, null)
            val todo = merged.getValue("todos").jsonObject
            if (key == "todo") {
                assertFalse("habits" in todo)
                assertEquals("保留", todo.getValue("todos").jsonArray.single().jsonObject.str("extensionV1"))
            } else {
                assertFalse("todos" in todo)
                assertEquals("早读", todo.getValue("habits").jsonArray.single().jsonObject.str("name"))
                assertEquals("20:15", merged.getValue("journals").jsonObject.str("reflectionReminderTime"))
            }
        }
    }
    @Test fun roundTrip() {
        val server = System.getenv("TOOLBOX_TEST_DRIVE")
        assumeTrue(!server.isNullOrEmpty())
        val pipe = server == "fixture-pipe" && !System.getenv("TOOLBOX_INTEROP_CLASSPATH").isNullOrEmpty()
        val endpoint = if (pipe) null else URI(server).also { require(it.host == "127.0.0.1" && it.port > 0) }
        val root = File(requireNotNull(System.getenv("TOOLBOX_TEST_PROFILE"))).apply { mkdirs() }
        val client = Drive.client().newBuilder().addInterceptor { chain ->
            if (endpoint == null) return@addInterceptor fixtureResponse(chain.request())
            val url = chain.request().url.newBuilder().scheme("http").host(endpoint.host).port(endpoint.port).build()
            chain.proceed(chain.request().newBuilder().url(url).build())
        }.build()
        val drive = Drive("synthetic", client) {}
        val owner = drive.identify()
        fun Replica.syncAndExport() {
            assertNull(run(drive))
            exportDetails(drive)
            assertFalse(status().detailsPending)
        }
        fun <T> store(type: Class<T>): T = type.getDeclaredConstructor(File::class.java).newInstance(root)
        val reward = store(RewardRepository::class.java)
        val tasks = TodoRepository::class.java.getDeclaredConstructor(File::class.java, RewardRepository::class.java).newInstance(root, reward)
        val thoughts = store(ThoughtRepository::class.java)
        val data = TodoStores(tasks, store(JournalRepository::class.java), thoughts, reward)
        val step = requireNotNull(System.getenv("TOOLBOX_TEST_STEP"))
        if (step == "edit") {
            val reader = drive.collection("ToolboxReader-v1-",DriveIndex())
            val record = json(reader.read(reader.names().single { it.startsWith("r-") }))
            val body = reader.read("b-" + record.str("id")).decodeToString()
            assertTrue(body.contains("const tide=3"))
            val image = java.util.Base64.getDecoder().decode(body.substringAfter("base64,").substringBefore(")"))
            assertEquals(64, ImageIO.read(image.inputStream()).width)
            val next = JsonObject(record + mapOf("device" to JsonPrimitive("android-test"),
                "stamp" to JsonPrimitive(record.str("stamp").toLong()+1), "position" to buildJsonObject {
                    put("paragraph",2); put("offset",1); put("spine","潮位"); put("anchor","pre-1")
                })).toString().toByteArray()
            reader.put("r-" + com.self.toolbox.pluginapi.cloudHash(next),next)
            val handoff = requireNotNull(reader.handoff)
            val cells = handoff.readRows(handoff.sheet("reader.inbox","阅读收件"))
            assertEquals(2,cells.size)
            assertEquals("观察潮位",cells[0].jsonArray.last().jsonPrimitive.content)
        }
        if (step in listOf("edit", "reconnect", "verify")) {
            val phone = File(root, if (step != "verify") "source" else "replacement").apply { mkdirs() }
            fun <T> open(type: Class<T>, dir: String): T = type.getDeclaredConstructor(File::class.java)
                .newInstance(File(phone, dir).apply { mkdirs() })
            // Internal constructors let tests exercise the real storage without an Android Context.
            val meal = open(MealRepository::class.java, "photos")
            meal.activeOwner = { owner }
            val mealScope = Class.forName("com.self.phonetodo.sync.MealCloud").constructors.single().newInstance({ meal }) as CloudScope
            if (step == "edit") {
                meal.consent(owner)
                meal.addCapturedMeal(MealType.DINNER, mealPhoto(17, 13), note = "换机晚餐")
                // Supply the desktop RPC with a distinct JPEG outside both Android stores.
                File(root, "desktop-photo.jpg").writeBytes(mealPhoto(23, 19))
            } else if (step == "verify") {
                assertTrue(meal.data.value.records.isEmpty())
            }
            val replica = Replica(File(phone, "cloud"), mealScope)
            replica.protect()
            replica.syncAndExport()
            replica.syncAndExport()
            val archive = File(phone,"cloud/meals-backup")
            val manifest = requireNotNull(archive.listFiles()?.single { it.name.startsWith("manifest-") })
            assertEquals("manifest-" + com.self.toolbox.pluginapi.cloudHash(manifest.readBytes()) + ".json",manifest.name)
            val entries = json(manifest.readBytes())
            assertTrue(entries.keys.any { it.startsWith("source/b-") })
            entries.forEach { (key,size) ->
                val stored = File(archive,key).readBytes()
                assertEquals(size.jsonPrimitive.int,stored.size)
                assertEquals(key.takeLast(64), com.self.toolbox.pluginapi.cloudHash(stored))
            }
            val fresh = open(MealRepository::class.java, "photos")
            val rows = fresh.data.value.records
            assertEquals(if (step == "verify") 2 else 1, rows.size)
            val row = rows.single { it.mealType == MealType.DINNER.key }
            assertEquals("换机晚餐", row.note)
            assertArrayEquals(mealPhoto(17, 13), requireNotNull(fresh.imageFileFor(row)).readBytes())
            if (step == "reconnect") {
                val job = fresh.data.value.jobs.getValue(row.id)
                assertEquals("待确认", job.status)
                assertEquals("样例餐", job.candidates.single().summary)
            }
            if (step == "verify") {
                val desktop = rows.single { it.mealType == MealType.LUNCH.key }
                assertEquals("桌面午餐", desktop.note)
                assertArrayEquals(mealPhoto(23, 19), requireNotNull(fresh.imageFileFor(desktop)).readBytes())
                assertTrue(fresh.data.value.jobs.isEmpty())
            }
        }
        val todo = Replica(File(root, "cloud"), TodoCloud({ data }, false))
        val habits = Replica(File(root, "cloud"), TodoCloud({ data }, true))
        todo.syncAndExport()
        if (step == "edit") {
            assertTrue(tasks.data.value.habits.isEmpty())
            val item = tasks.data.value.todos.single { it.text == "桌面发起" }
            tasks.toggleTodoDone(item.id)
            thoughts.addThought("手机发起")
            habits.syncAndExport()
            tasks.toggleHabitCheck(tasks.data.value.habits.single { it.name == "晨读" }.id, "2026-12-01")
            // Go offline with durable local edits and no further network operations in this process.
        } else if (step == "reconnect") {
            todo.syncAndExport()
            habits.syncAndExport()
        } else {
            assertEquals("桌面回写", thoughts.data.value.thoughts.single().title)
            assertTrue(tasks.data.value.todos.single { it.text == "桌面发起" }.done)
            assertTrue(tasks.data.value.habits.single().completedDates.contains("2026-12-01"))
            habits.syncAndExport()
        }
    }
}
