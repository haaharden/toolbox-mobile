package com.self.toolbox

import com.self.phonetodo.data.*
import com.self.phonetodo.domain.PlanMove
import com.self.phonetodo.domain.ThoughtEngine
import com.self.phonetodo.domain.planColumn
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
            run(drive)
            assertTrue(status().success > 0L)
            exportDetails(drive)
            assertFalse(status().detailsPending)
        }
        fun <T> store(type: Class<T>): T = type.getDeclaredConstructor(File::class.java).newInstance(root)
        val reward = store(RewardRepository::class.java)
        val tasks = store(TodoRepository::class.java)
        val thoughts = store(ThoughtRepository::class.java)
        val journals = store(JournalRepository::class.java)
        val data = TodoStores(tasks, journals, thoughts, reward)
        val step = requireNotNull(System.getenv("TOOLBOX_TEST_STEP"))
        if (step == "reconnect") {
            val archive = LegacyDriveImport(File(root, "v1-test"))
            val docs = archive.documents(setOf("todo", "meals"), drive::legacyFiles)
            assertEquals(setOf("todo", "meals"), docs.values.map { it.jsonObject.str("scope") }.toSet())
            assertTrue(archive.imageFiles().keys.any { it.startsWith("meals/") })
        }
        if (step == "edit") {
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
        }
        val symptoms = com.self.phonetodo.data.SymptomRepository(File(root, "symptoms"))
        val symptomReplica = Replica(File(root, "cloud"), com.self.phonetodo.sync.SymptomCloud { symptoms })
        symptomReplica.syncAndExport()
        val records = symptoms.data.value.records
        if (step == "edit") {
            assertEquals(2, records.size)
            val first = records.single { it.note == "desk A" }
            val other = records.single { it.note == "desk B" }
            assertEquals(first.occurredAt, other.occurredAt)
            symptoms.edit(first.copy(note = "phone edit"))
            symptoms.edit(other, remove = true)
            symptoms.edit(com.self.phonetodo.model.Symptom.draft("2026-10-10").copy(labels = listOf("自定义")))
        } else if (step == "verify") {
            assertEquals(3, records.size)
            assertTrue(records.single { it.note == "phone edit" }.deletedAt != null)
            assertEquals("2026-10-11T07:30", records.single { it.deletedAt == null }.occurredAt)
        }
        if (step in listOf("edit", "reconnect", "verify")) {
            val phone = File(root, if (step != "verify") "source" else "replacement").apply { mkdirs() }
            fun <T> open(type: Class<T>, dir: String): T = type.getDeclaredConstructor(File::class.java)
                .newInstance(File(phone, dir).apply { mkdirs() })
            // Internal constructors let tests exercise the real storage without an Android Context.
            val meal = open(MealRepository::class.java, "photos")
            val mealScope = Class.forName("com.self.phonetodo.sync.MealCloud").constructors.single { it.parameterCount == 2 }
                .newInstance({ true }, { meal }) as CloudScope
            if (step == "edit") {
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
            if (step == "edit") assertNull(row.analysis) else {
                val analysis = requireNotNull(row.analysis)
                assertEquals("晚餐示例", analysis.summary)
                assertEquals(listOf("米饭"), analysis.foods)
                assertEquals("配料不确定", analysis.siboNotes)
                assertFalse(analysis.confirmed)
                assertEquals(64, analysis.inputVersion?.length)
            }
            assertArrayEquals(mealPhoto(17, 13), requireNotNull(fresh.imageFileFor(row)).readBytes())
            if (step == "verify") {
                val desktop = rows.single { it.mealType == MealType.LUNCH.key }
                assertEquals("桌面午餐", desktop.note)
                assertArrayEquals(mealPhoto(23, 19), requireNotNull(fresh.imageFileFor(desktop)).readBytes())
            }
        }
        val todo = Replica(File(root, "cloud"), TodoCloud({ data }, false, dotEnabled = { true }))
        val habits = Replica(File(root, "cloud"), TodoCloud({ data }, true, dotEnabled = { true }))
        todo.syncAndExport()
        // This inbox edit has not run through the Windows client. Its repeated
        // request must still produce one task and one linked idea after replay.
        val reservation = tasks.data.value.todos.single { it.text == "预约自习室" }
        assertEquals("dot-task:cloud-task", reservation.id)
        assertEquals("10:15", reservation.reminder?.time)
        assertFalse(tasks.data.value.todos.any { it.text == "无效日期" })
        val schedule = thoughts.data.value.thoughts.single { it.title == "读书安排" }
        assertEquals("dot-topic:cloud-note", schedule.id)
        val readingPlan = tasks.data.value.plans.single { it.id == "dot-plan:cloud-plan" }
        assertEquals(listOf(reservation.id), readingPlan.readings.first().links)
        assertEquals("每周去一次图书馆", readingPlan.readings.last().summary)
        if (step == "verify") {
            assertEquals("读完再写", schedule.readings.single().summary)
            assertEquals(2, readingPlan.readings.size)
            assertEquals("借书", readingPlan.readings.first().next)
        }
        val ideas = schedule.activeIdeas()
        assertEquals(if (step == "verify") 2 else 1, ideas.size)
        val linked = ideas.single { it.content == "每次读一章" }
        assertEquals("Dot", ThoughtEngine.source(linked.id))
        assertEquals(reservation.id, ThoughtEngine.ideaTask(schedule.id, linked.id).id)
        if (step == "verify") assertEquals("记下读后感", ideas.single { it.id == "dot:cloud-extra" }.content)
        val fromDot = tasks.data.value.todos.single { it.text == "归还借书" }
        assertEquals("09:00", fromDot.reminder?.time)
        val reading = thoughts.data.value.thoughts.single { it.title == "图书馆计划" }
        val idea = reading.activeIdeas().single()
        assertEquals("还完再借", idea.content)
        assertEquals("Dot", ThoughtEngine.source(idea.id))
        assertEquals(fromDot.id, ThoughtEngine.ideaTask(reading.id, idea.id).id)
        if (step == "edit") {
            assertTrue(tasks.data.value.habits.isEmpty())
            assertTrue(journals.data.value.entries.isEmpty())
            val item = tasks.data.value.todos.single { it.text == "桌面发起" }
            assertTrue(item.strongAlert)
            assertEquals(true, item.hideable)
            val plan = tasks.data.value.plans.single { it.title == "跨端规划" }
            assertEquals("personal", plan.planGroup)
            assertEquals("next", plan.stage)
            tasks.updatePlan(plan.copy(stage = "now"))
            val initial = tasks.data.value.plans
            val later = planColumn(initial, "later")
            val sub = later.single { it.title == "跨栏主题" }
            val future = later.single { it.title == "未来目标" }
            val leaf = later.single { it.title == "桌面节点" }
            assertEquals(later.single { it.title == "联合测试" }.id, sub.parentId)
            assertEquals(sub.id, leaf.parentId)
            assertEquals(setOf("联合测试", "跨端规划", "读完一本书"), planColumn(initial, "now").map { it.title }.toSet())
            assertNotNull(tasks.movePlan(PlanMove(sub.id, "later", "later", parentId = future.id)))
            assertNotNull(tasks.movePlan(PlanMove(leaf.id, "later", "later", parentId = future.id)))
            assertNotNull(tasks.addPlan("手机节点", parentId = sub.id, stage = "later"))
            assertEquals("08:30", item.reminder?.time)
            tasks.toggleTodoDone(item.id)
            val shared = thoughts.data.value.thoughts.single { it.title == "共同主题" }
            assertEquals("原稿", shared.content)
            assertEquals("旧想法", shared.ideas.single().content)
            assertTrue(thoughts.deleteIdea(shared.id, shared.ideas.single().id))
            assertNotNull(thoughts.saveIdea(shared.id, "手机离线记录"))
            thoughts.addThought("手机发起")
            habits.syncAndExport()
            tasks.toggleHabitCheck(tasks.data.value.habits.single { it.name == "晨读" }.id, "2026-12-01")
            // Go offline with durable local edits and no further network operations in this process.
        } else if (step == "reconnect") {
            todo.syncAndExport()
            habits.syncAndExport()
        } else {
            val synced = thoughts.data.value.thoughts
            assertEquals(4, synced.size)
            assertTrue(synced.any { it.title == "桌面回写" })
            val shared = synced.single { it.title == "共同主题" }
            assertEquals("修订稿", shared.content)
            assertEquals(listOf("手机离线记录", "电脑离线记录"), shared.activeIdeas().map { it.content }.sorted())
            assertNotNull(shared.ideas.single { it.content == "旧想法" }.deletedAt)
            val cleared = tasks.data.value.todos.single { it.text == "桌面发起" }
            assertTrue(cleared.done)
            assertEquals(false, cleared.hideable)
            assertEquals("company", tasks.data.value.plans.single { it.title == "跨端规划" }.planGroup)
            val saved = tasks.data.value.plans
            assertEquals(7, saved.size)
            val later = planColumn(saved, "later")
            val future = later.single { it.title == "未来目标" }
            assertEquals(listOf("桌面节点", "跨栏主题"), later.filter { it.parentId == future.id }.map { it.title })
            assertEquals("并发备注", later.single { it.title == "桌面节点" }.note)
            assertEquals(later.single { it.title == "跨栏主题" }.id, later.single { it.title == "手机节点" }.parentId)
            assertTrue(tasks.data.value.habits.single().completedDates.contains("2026-12-01"))
            habits.syncAndExport()
        }
        val reviews = journals.data.value.entries.filter { it.id.startsWith("dot:") }
        assertEquals(2, reviews.size)
        assertEquals("周末留出阅读时间", reviews.single { it.id == "dot:cloud-review" }.content)
        val review = reviews.single { it.id != "dot:cloud-review" }
        assertEquals("每天读两页就好", review.content)
        assertNull(review.topicId)
    }
}
