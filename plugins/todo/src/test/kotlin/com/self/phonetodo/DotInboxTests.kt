package com.self.phonetodo

import com.self.phonetodo.domain.ThoughtEngine
import com.self.phonetodo.model.*
import com.self.phonetodo.sync.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class DotInboxTests {
    private val now = Instant.parse("2026-12-27T16:05:00Z").toEpochMilli()
    private fun projection(vararg rows: Todo) = buildJsonObject {
        put("todos", splitTodos(TodoData(todos = rows.toList()), false))
        put("thoughts", todoCodec.encodeToJsonElement(ThoughtData()))
        put("rewards", todoCodec.encodeToJsonElement(RewardData()))
    }
    private fun read(data: JsonObject, input: String, known: Set<String> = emptySet()) =
        applyDotInbox(data, false, input, known, now)

    @Test fun disabledAndHiddenScopesIgnoreCommandsWithoutReadingLocalStores() {
        val input = """{"action":"todo_add","requestId":"add-0001","text":"今天"}"""
        val data = projection()
        for (cloud in listOf(
            TodoCloud({ error("unused") }, false),
            TodoCloud({ error("unused") }, false, dotEnabled = { true }, historyVisible = { false }),
        )) {
            assertFalse(cloud.dotEnabled())
            assertTrue(cloud.receiveDot(data, input, emptySet()).receipts.isEmpty())
        }
        val cloud = TodoCloud({ error("unused") }, false, dotEnabled = { true })
        assertTrue(cloud.dotEnabled())
        assertEquals("applied", cloud.receiveDot(data, input, emptySet()).receipts.single().status)
    }

    @Test fun planAndThoughtRevisionsLeaveTasksAndSourceTextUntouchedAndCanBeRestored() {
        val topic = Thought("t", "主题", "原稿", createdAt = 6, ideas = listOf(
            ThoughtIdea("first", "保留", 7), ThoughtIdea("old", "已删", 8, deletedAt = 10),
        ))
        val data = JsonObject(projection(Todo("task", "待办", createdAt = 1)) +
            ("thoughts" to todoCodec.encodeToJsonElement(ThoughtData(thoughts = listOf(topic)))))
        val commands = """
            {"action":"plan_create","requestId":"plan-001","title":"读书","summary":" 读三本 ","detail":"一\r\n二","next":"借书","links":["task"]}
            {"action":"plan_update","requestId":"plan-002","id":"dot-plan:plan-001","expected":$now,"summary":"读两本"}
            {"action":"reading_restore","requestId":"plan-003","kind":"plan","id":"dot-plan:plan-001","expected":${now + 1},"revision":"plan-001"}
            {"action":"thought_update","requestId":"note-001","id":"t","expected":8,"summary":"旧版本"}
            {"action":"thought_update","requestId":"note-002","id":"t","expected":10,"summary":"结论","links":["task"]}
            {"action":"reading_restore","requestId":"note-003","kind":"thought","id":"t","expected":$now,"revision":"@original"}
        """.trimIndent()
        val batch = read(data, commands)
        assertEquals(listOf(null, null, null, "conflict", null, null), batch.receipts.map { it.code })
        val tasks = batch.data.getValue("todos").jsonObject
        assertSame(data.getValue("todos").jsonObject["todos"], tasks["todos"])
        assertSame(data.getValue("todos").jsonObject["completions"], tasks["completions"])
        assertEquals(data["rewards"], batch.data["rewards"])
        val plan = todoCodec.decodeFromJsonElement<TodoData>(tasks).plans.single()
        assertEquals(Plan("dot-plan:plan-001", "读书", createdAt = now, stage = "now", planGroup = "personal"),
            plan.copy(readings = emptyList()))
        val first = ReadingRevision("plan-001", now, "读三本", "一\n二", "借书", listOf("task"))
        assertEquals(listOf(first.copy(id = "plan-003", at = now + 2, restoreOf = "plan-001"),
            ReadingRevision("plan-002", now + 1, "读两本", links = listOf("task")), first), plan.readings)
        val edited = todoCodec.decodeFromJsonElement<ThoughtData>(batch.data.getValue("thoughts")).thoughts.single()
        assertEquals(topic, edited.copy(readings = emptyList()))
        assertNull(edited.currentReading)
        assertEquals(now + 1, edited.readingVersion)
        assertEquals(listOf("task"), edited.readings.first().links)
        assertEquals("@original", edited.readings.first().restoreOf)
        assertSame(batch.data, read(batch.data, commands, batch.receipts.map { it.requestId }.toSet()).data)
        assertTrue(read(batch.data, commands).receipts.all { it.code == "conflict" })
        assertTrue(applyDotInbox(data, true, commands, emptySet(), now).receipts.isEmpty())

        val granted = TodoCloud({ error("unused") }, false, dotEnabled = { true })
        val details = granted.details(batch.data)
        fun row(key: String) = Json.parseToJsonElement(details.single { it.key == key }.content.lines()[1]).jsonObject
        assertEquals(JsonPrimitive(now + 2), row("todo.plans")["readingVersion"])
        assertEquals(JsonPrimitive(now + 1), row("todo.ideas")["readingVersion"])
        assertEquals(1, row("todo.ideas").getValue("ideas").jsonArray.size)
        assertEquals("规划.txt", details.single { it.key == "todo.plans" }.title)
        val ungranted = TodoCloud({ error("unused") }, false)
        assertTrue(ungranted.details(batch.data).none { it.key == "todo.plans" })
        val hidden = TodoCloud({ error("unused") }, false, dotEnabled = { true }, historyVisible = { false })
        assertTrue(hidden.details(batch.data).none { it.key in setOf("todo.ideas", "todo.plans") })
    }

    @Test fun invalidReadingsAreRejectedWithoutPartialWritesOrStaleLinks() {
        val data = projection(Todo("x", "旧", createdAt = 1, deletedAt = 2), Todo("y", "新", createdAt = 1))
        val commands = """
            {"action":"plan_create","requestId":"edit-001","title":"读书","summary":"摘要","links":["x"]}
            {"action":"plan_create","requestId":"edit-002","title":"读书","summary":"摘要","links":["y","y"]}
            {"action":"plan_create","requestId":"edit-003","title":"读书","summary":"摘要","links":[1]}
            {"action":"plan_create","requestId":"edit-004","title":"读书","summary":"摘要","detail":"${"z".repeat(12001)}"}
            {"action":"plan_create","requestId":"edit-005","title":"读书","summary":"摘要","next":null}
            {"action":"plan_create","requestId":"edit-006","title":"读书","summary":"摘要","note":"禁止"}
            {"action":"plan_create","requestId":"edit-007","title":"读书","summary":"摘要","links":["y"]}
            {"action":"reading_restore","requestId":"edit-008","kind":"plan","id":"dot-plan:edit-007","expected":$now,"revision":"missing"}
            {"action":"plan_update","requestId":"edit-009","id":"dot-plan:edit-007","expected":$now,"summary":"清空","links":[]}
            {"action":"plan_update","requestId":"edit-010","id":"dot-plan:edit-007","expected":$now,"summary":"已过期"}
        """.trimIndent()
        val batch = read(data, commands)
        assertEquals(listOf("conflict") + List(5) { "invalid" } + listOf(null, "conflict", null, "conflict"),
            batch.receipts.map { it.code })
        val plan = todoCodec.decodeFromJsonElement<TodoData>(batch.data.getValue("todos")).plans.single()
        assertEquals(listOf("edit-009", "edit-007"), plan.readings.map { it.id })
        assertEquals(emptyList<String>(), plan.currentReading!!.links)
    }

    @Test fun orderedCommandsLinkIdeasAndReplayWithoutRewritingTheDocument() {
        val data = projection(Todo("计划: A+B!~()", "手写", createdAt = 7))
        val commands = "\uFEFF" + """
            {"action":"todo_add","requestId":"add-0001","text":" 去散步 ","time":"00:10"}
            {"action":"todo_add","requestId":"add-0001","text":"不重复"}
            {"action":"thought_create","requestId":"new-0001","title":"晚上","content":"走走","todoId":"dot-task:add-0001"}
            {"action":"thought_append","requestId":"app-0001","id":"dot-topic:new-0001","content":"补充","todoId":"计划: A+B!~()"}
            {"action":"reflection_add","requestId":"ref-0001","content":"独立的反思"}
        """.trimIndent().replace("\n", "\r\n")
        val batch = read(data, commands)
        assertEquals(listOf("add-0001", "new-0001", "app-0001"), batch.receipts.map { it.requestId })
        assertTrue(batch.receipts.all { it.status == "applied" })
        val task = todoCodec.decodeFromJsonElement<TodoData>(batch.data.getValue("todos")).todos.single { it.id == "dot-task:add-0001" }
        assertTrue(task.hideable == true)
        assertEquals("去散步", task.text)
        assertEquals("2026-12-28", task.planTarget)
        assertEquals(now + 300_000, task.reminder!!.nextAt)
        val topic = todoCodec.decodeFromJsonElement<ThoughtData>(batch.data.getValue("thoughts")).thoughts.single()
        assertEquals("dot-topic:new-0001", topic.id)
        assertEquals("dot:app-0001:%E8%AE%A1%E5%88%92%3A%20A%2BB!~()", topic.ideas.first().id)
        assertEquals("计划: A+B!~()", ThoughtEngine.ideaTask(topic.id, topic.ideas.first().id).id)
        assertEquals("dot:new-0001:dot-task%3Aadd-0001", topic.ideas.last().id)
        val replay = read(batch.data, commands, batch.receipts.map { it.requestId }.toSet())
        assertTrue(replay.receipts.isEmpty())
        assertSame(batch.data, replay.data)
        assertTrue(read(batch.data, commands).receipts.all { it.code == "conflict" })
    }

    @Test fun oneShotCompletionAndReschedulePreserveUnrelatedFields() {
        val original = projection(Todo("finish", "买菜", createdAt = 7, rewardPoints = 70),
            Todo("move", "散步", createdAt = 8, reminder = Reminder("2026-12-28", "08:15", "Asia/Tokyo",
                lastFiredAt = 100L), sortOrder = 6))
        val data = todoCodec.parseToJsonElement(original.toString()
            .replace("\"08:15\"", "\"08:15\",\"futureField\":42")).jsonObject
        val result = read(data, """
            {"action":"todo_done","requestId":"end-0001","id":"finish","expected":7}
            {"action":"todo_reschedule","requestId":"mov-0001","id":"move","expected":8,"date":"2026-12-30"}
            {"action":"todo_done","requestId":"end-0002","id":"move","expected":8}
        """.trimIndent())
        assertEquals(listOf(null, null, "conflict"), result.receipts.map { it.code })
        val doc = result.data.getValue("todos").jsonObject
        val tasks = todoCodec.decodeFromJsonElement<TodoData>(doc)
        assertEquals(Completion("dot-completion:end-0001", "finish", "买菜", now, "Asia/Shanghai", now), tasks.completions.single())
        assertTrue(tasks.todos.single { it.id == "finish" }.done)
        assertFalse("habits" in doc)
        assertEquals(data["rewards"], result.data["rewards"])
        val moved = tasks.todos.single { it.id == "move" }
        assertEquals("2026-12-30", moved.planTarget)
        assertEquals(6, moved.sortOrder)
        val kept = requireNotNull(moved.reminder)
        assertEquals("Asia/Tokyo", kept.timeZone)
        assertNull(kept.lastFiredAt)
        assertEquals(Instant.parse("2026-12-29T23:15:00Z").toEpochMilli(), kept.nextAt)
        val reminder = doc.getValue("todos").jsonArray.single { it.jsonObject["id"] == JsonPrimitive("move") }.jsonObject
        assertEquals(JsonPrimitive(42), reminder.getValue("reminder").jsonObject["futureField"])
        val clear = read(result.data, """{"action":"todo_reschedule","requestId":"mov-0002","id":"move","expected":$now,"date":"2027-01-01","time":null}""")
        val row = todoCodec.decodeFromJsonElement<TodoData>(clear.data.getValue("todos")).todos.single { it.id == "move" }
        assertEquals(now + 1, row.updatedAt)
        assertNull(row.reminder)
    }

    @Test fun untrustedAndConflictingLinesAreIsolated() {
        val data = projection(Todo("parent", "父", createdAt = 1), Todo("child", "子", createdAt = 1, parentId = "parent"),
            Todo("repeat", "重复", createdAt = 1, reminder = Reminder("2026-12-29", "08:30", repeat = Repeat(RepeatKind.DAILY))),
            Todo("dot-task:old-0001", "墓碑", createdAt = 1, deletedAt = 3))
        val batch = read(data, """
            备注
            {broken
            {"requestId":"old-0001","action":"todo_delete","id":"parent"}
            {"requestId":"short","action":"todo_add","text":"忽略"}
            {"requestId":"old-0001","action":"todo_add","text":"不能复活"}
            {"requestId":"bad-0001","action":"todo_done","expected":1,"id":"parent"}
            {"requestId":"bad-0002","action":"todo_done","expected":1,"id":"child"}
            {"requestId":"bad-0003","action":"todo_done","expected":1,"id":"repeat"}
            {"requestId":"bad-0004","action":"thought_create","title":"找不到","content":"内容","todoId":"missing"}
            {"requestId":"bad-0005","action":"todo_done","expected":"1","id":"child"}
            {"requestId":"bad-0006","action":"todo_add","date":"2026-02-29","text":"过期"}
            {"requestId":"bad-0007","action":"todo_add","time":"00:04","text":"已过"}
            {"requestId":"bad-0008","action":"todo_add","rewardPoints":100,"text":"越权"}
            {"requestId":"bad-0009","action":"todo_add","text":false}
            {"requestId":"good-001","action":"todo_add","text":"继续处理"}
        """.trimIndent())
        assertEquals(List(5) { "conflict" } + List(5) { "invalid" } + listOf(null), batch.receipts.map { it.code })
        assertEquals("applied", batch.receipts.last().status)
        assertEquals(data["thoughts"], batch.data["thoughts"])
        assertEquals(5, batch.data.getValue("todos").jsonObject.getValue("todos").jsonArray.size)
    }

    @Test fun reflectionsAreIndependentOfCheckinsAndOnlyRunInTheHabitsProjection() {
        val data = buildJsonObject {
            put("todos", splitTodos(TodoData(), true))
            put("journals", todoCodec.encodeToJsonElement(JournalData()))
        }
        val commands = """
            {"action":"todo_add","requestId":"add-0001","text":"待办"}
            {"action":"reflection_add","requestId":"ref-0001","content":"今天的结论"}
        """.trimIndent()
        val batch = applyDotInbox(data, true, commands, emptySet(), now)
        assertEquals("dot:ref-0001", batch.receipts.single().id)
        assertEquals(data["todos"], batch.data["todos"])
        val journal = todoCodec.decodeFromJsonElement<JournalData>(batch.data.getValue("journals"))
        assertTrue(journal.dailyCheckins.isEmpty())
        assertEquals(JournalEntry("dot:ref-0001", "2026-12-28", "Dot 反思", "今天的结论", createdAt = now), journal.entries.single())
    }
}
