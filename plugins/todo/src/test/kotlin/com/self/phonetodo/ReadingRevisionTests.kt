package com.self.phonetodo

import com.self.phonetodo.data.ThoughtRepository
import com.self.phonetodo.data.TodoRepository
import com.self.phonetodo.domain.SyncMerger
import com.self.phonetodo.domain.ThoughtEngine
import com.self.phonetodo.model.*
import com.self.phonetodo.sync.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReadingRevisionTests {
    @get:Rule val folder = TemporaryFolder()

    private val plan = Plan("p", "书单", "原文", createdAt = 2)
    private val topic = Thought("t", "主题", "手稿", createdAt = 3)
    private val first = ReadingRevision("edit-001", 10, "第一稿")

    @Test fun independentReadingsDoNotChangeSourceSelectionOrOverwriteIdeas() {
        val a = listOf(first.copy(at = 11), ReadingRevision("a", 12, "A"), ReadingRevision("b", 12, "Z"))
        val b = listOf(first, ReadingRevision("b", 12, "B"))
        val expected = listOf(b[1], a[1], first)
        val left = TodoData(plans = listOf(plan.copy(readings = a)))
        val right = TodoData(plans = listOf(plan.copy(note = "补充", updatedAt = 5, readings = b)))
        val merged = SyncMerger.merge(left, right, 100)
        assertEquals(merged, SyncMerger.merge(right, left, 100))
        assertEquals(merged, SyncMerger.merge(merged, merged, 100))
        assertEquals(right.plans.single().copy(readings = expected), merged.plans.single())
        val local = ThoughtData(thoughts = listOf(topic.copy(readings = a)))
        val remote = ThoughtData(thoughts = listOf(topic.copy(ideas = listOf(ThoughtIdea("n", "新想法", 13)), readings = b)))
        val result = ThoughtEngine.merge(local, remote, 100)
        assertEquals(result, ThoughtEngine.merge(remote, local, 100))
        assertEquals(result, ThoughtEngine.merge(result, result, 100))
        assertEquals(remote.thoughts.single().copy(readings = expected), result.thoughts.single())
        assertEquals(13L, result.thoughts.single().readingVersion)
        assertEquals(12L, merged.plans.single().readingVersion)
    }

    @Test fun emptyHistoryStaysOffWireAndUnknownFieldsSurviveBothMergeAndDotEdits() {
        val legacy = buildJsonObject {
            put("todos", splitTodos(TodoData(plans = listOf(plan)), false))
            put("thoughts", todoCodec.encodeToJsonElement(ThoughtData(thoughts = listOf(topic))))
            put("rewards", todoCodec.encodeToJsonElement(RewardData()))
        }
        assertFalse("readings" in legacy.toString())
        val remote = Json.parseToJsonElement(legacy.toString().replace("\"id\":\"p\"", """
            "id":"p","extraPlan":"keep","readings":[{"id":"edit-001","summary":"第一稿","at":10,"extraRevision":42}]
        """.trimIndent()).replace("\"id\":\"t\"", "\"id\":\"t\",\"readings\":[]")).jsonObject
        val merged = mergeProjection(false, legacy, listOf(remote), 50)
        assertFalse("readings" in merged.getValue("thoughts").toString())
        val result = applyDotInbox(merged, false,
            """{"requestId":"edit-002","action":"plan_update","id":"p","expected":10,"summary":"第二稿"}""",
            emptySet(), 20)
        val item = result.data.getValue("todos").jsonObject.getValue("plans").jsonArray.single().jsonObject
        assertEquals(JsonPrimitive("keep"), item["extraPlan"])
        assertEquals(JsonPrimitive(42), item.getValue("readings").jsonArray.last().jsonObject["extraRevision"])
        assertEquals(merged.getValue("thoughts"), result.data.getValue("thoughts"))
    }

    @Test fun localEditsCheckTheCurrentVersionAndUndoIsAppendOnlyAcrossRestarts() {
        val tasks = TodoRepository(folder.root)
        val notes = ThoughtRepository(folder.root)
        tasks.updateData { it.copy(plans = listOf(plan), todos = listOf(Todo("todo", "不变", createdAt = 1))) }
        val untouched = tasks.data.value.todos
        val note = requireNotNull(notes.addThought("思考", "原文", nowMs = 3))
        val edit = first.copy(id = "local-1")
        assertTrue(tasks.updateReading("p", 2, edit))
        assertFalse(tasks.updateReading("p", 2, edit.copy(id = "local-2")))
        assertTrue(notes.updateReading(note.id, 3, edit))
        assertNotNull(notes.saveIdea(note.id, "补充观点", nowMs = 12))
        val original = ReadingRevision("local-2", 7, "不应采用", restoreOf = "@original")
        assertFalse(notes.updateReading(note.id, 10, original))
        assertTrue(notes.updateReading(note.id, 12, original))
        assertNull(notes.data.value.thoughts.single().currentReading)
        assertTrue(notes.updateReading(note.id, 13, original.copy(id = "local-3", restoreOf = "local-1")))
        tasks.updatePlan(plan.copy(note = "更新原文"))
        val saved = TodoRepository(folder.root).data.value
        assertEquals(untouched, saved.todos)
        assertEquals(edit, saved.plans.single().currentReading)
        assertEquals("更新原文", saved.plans.single().note)
        val stored = ThoughtRepository(folder.root).data.value.thoughts.single()
        assertEquals("原文", stored.content)
        assertEquals(3L, stored.updatedAt)
        assertEquals("补充观点", stored.ideas.single().content)
        assertEquals(listOf(14L, 13L, 10L), stored.readings.map { it.at })
        assertEquals("第一稿", stored.currentReading?.summary)
    }
}
