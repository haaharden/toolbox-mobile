package com.self.phonetodo

import com.self.phonetodo.data.ThoughtRepository
import com.self.phonetodo.data.TodoRepository
import com.self.phonetodo.domain.ThoughtEngine
import com.self.phonetodo.model.Thought
import com.self.phonetodo.model.ThoughtData
import com.self.phonetodo.model.ThoughtIdea
import com.self.phonetodo.model.PlanScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.ZoneId
import java.time.ZonedDateTime

class ThoughtUnitTests {

    @Test
    fun thoughtEngine_sortPlacesPinnedFirstThenRecentUpdate() {
        val list = listOf(
            Thought(id = "a", title = "普通旧", updatedAt = 100L, pinned = false),
            Thought(id = "b", title = "普通新", updatedAt = 300L, pinned = false),
            Thought(id = "c", title = "置顶旧", updatedAt = 50L, pinned = true),
            Thought(id = "d", title = "置顶新", updatedAt = 200L, pinned = true),
        )
        val sorted = ThoughtEngine.sortThoughts(list)
        assertEquals(listOf("d", "c", "b", "a"), sorted.map { it.id })
    }

    @Test
    fun thoughtEngine_previewLineSkipsLeadingDividerAndNormalizesWhitespace() {
        val content = "\n—— 12月1日 ——\n   第一段   真正的思考内容  \n第二段内容"
        assertEquals("第一段 真正的思考内容", ThoughtEngine.previewLine(content))

        val onlyDivider = "—— 12月1日 ——"
        assertEquals("—— 12月1日 ——", ThoughtEngine.previewLine(onlyDivider))

        assertEquals("", ThoughtEngine.previewLine("   \n  \n "))
    }

    @Test
    fun thoughtEngine_insertDateDividerFormatsAndPositionsCursor() {
        val zone = ZoneId.of("Asia/Shanghai")
        val nowMs = ZonedDateTime.parse("2026-12-01T14:30:00+08:00").toInstant().toEpochMilli()

        val (emptyNext, emptyCursor) = ThoughtEngine.insertDateDivider("", 0, nowMs, zone)
        assertEquals("—— 12月1日 ——\n", emptyNext)
        assertEquals(emptyNext.length, emptyCursor)

        val (appendNext, appendCursor) = ThoughtEngine.insertDateDivider("第一段思考", 5, nowMs, zone)
        assertEquals("第一段思考\n\n—— 12月1日 ——\n", appendNext)
        assertEquals(appendNext.length, appendCursor)

        val (midNext, midCursor) = ThoughtEngine.insertDateDivider("前半段\n后半段", 4, nowMs, zone)
        assertEquals("前半段\n\n—— 12月1日 ——\n后半段", midNext)
        assertEquals("前半段\n\n—— 12月1日 ——\n".length, midCursor)
    }

    @Test
    fun thoughtEngine_mergeResolvesLwwAndPrunesOldTombstones() {
        val now = 100L * 86_400_000L
        val oldDeleted = now - ThoughtEngine.TOMBSTONE_TTL_MS - 1_000L
        val recentDeleted = now - 1_000L

        val local = ThoughtData(
            thoughts = listOf(
                Thought(id = "t1", title = "本地旧版", content = "old", createdAt = 100L, updatedAt = 1_000L),
                Thought(id = "t2", title = "本地删除", content = "x", createdAt = 100L, updatedAt = recentDeleted, deletedAt = recentDeleted),
                Thought(id = "t3", title = "过期墓碑", content = "y", createdAt = 100L, updatedAt = oldDeleted, deletedAt = oldDeleted),
            ),
        )
        val remote = ThoughtData(
            thoughts = listOf(
                Thought(id = "t1", title = "云端新版", content = "new", pinned = true, createdAt = 100L, updatedAt = 2_000L),
                Thought(id = "t2", title = "云端未删", content = "x", createdAt = 100L, updatedAt = recentDeleted - 5_000L),
                Thought(id = "t4", title = "仅云端新增", content = "hello", createdAt = 100L, updatedAt = 3_000L),
            ),
        )

        val merged = ThoughtEngine.merge(local, remote, nowMs = now)
        val byId = merged.thoughts.associateBy { it.id }

        assertEquals(3, merged.thoughts.size)
        assertEquals("云端新版", byId["t1"]?.title)
        assertTrue(byId["t1"]?.pinned == true)
        assertNotNull(byId["t2"]?.deletedAt)
        assertNull(byId["t3"])
        assertEquals("仅云端新增", byId["t4"]?.title)
        assertEquals(2, merged.activeThoughts().size)
    }

    @Test
    fun ideasPersistIndependentlyOfDraftAndRejectStaleEdits() {
        val dir = Files.createTempDirectory("thought-ideas").toFile()
        try {
            val repo = ThoughtRepository(dir)
            val topic = repo.addThought("主题", "## 子主题", nowMs = 100L, firstIdea = "起点")!!
            assertNull(repo.saveIdea(topic.id, "  "))
            val captured = repo.saveIdea(topic.id, "  随记  ", nowMs = 200L)!!
            val idea = captured.activeIdeas().first()
            assertEquals("随记", idea.content)
            assertEquals(topic.updatedAt, captured.updatedAt)
            assertEquals(200L, captured.lastActivity())
            val updated = repo.saveIdea(topic.id, "修改", idea.id, 150L, idea)!!.activeIdeas().first()
            assertEquals(201L, updated.updatedAt)
            assertNull(repo.saveIdea(topic.id, "过期编辑", idea.id, 300L, idea))
            assertFalse(repo.deleteIdea(topic.id, idea.id, 300L, idea))
            assertTrue(repo.deleteIdea(topic.id, idea.id, 150L, updated))
            assertNull(repo.saveIdea(topic.id, "恢复", idea.id))
            val snapshot = repo.deleteThought(topic.id, 250L)!!
            assertNull(repo.saveIdea(topic.id, "已删除"))
            repo.restoreThought(snapshot, 300L)
            repo.updateThought(topic.id, "主题", "## 新稿", false, 350L)
            repo.restoreThought(snapshot, 400L)
            val persisted = ThoughtRepository(dir).data.value.activeThoughts().single()
            assertEquals("## 新稿", persisted.content)
            assertEquals(202L, persisted.ideas.single { it.id == idea.id }.deletedAt)
            assertEquals("起点", persisted.activeIdeas().single().content)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun linkedIdeasKeepSourceAndRespectDraftClock() {
        val idea = ThoughtIdea("dot:a:task%3A%2B%20b", "结论", 100L)
        val topic = Thought("t", "主题", "原稿", createdAt = 80L, updatedAt = 105L, contentAt = 80L)
        assertEquals("Dot", ThoughtEngine.source(idea.id))
        assertTrue(ThoughtEngine.matchesIdea(idea, "dot"))
        assertFalse(ThoughtEngine.matchesIdea(idea.copy(deletedAt = 110L), "结论"))
        assertFalse(ThoughtEngine.draftIsCurrent(topic, idea))
        assertTrue(ThoughtEngine.draftIsCurrent(topic.copy(contentAt = null), idea))
        assertEquals(ThoughtEngine.TaskLink("task:+ b", true), ThoughtEngine.ideaTask(topic.id, idea.id))
        assertEquals("idea-task:t%3A%20%2B~!:dot%3Aa", ThoughtEngine.ideaTask("t: +~!", "dot:a").id)
    }

    @Test
    fun ideaCreatesOnlyOnePrivateTodoWithoutChangingHistory() {
        val dir = Files.createTempDirectory("thought-tasks").toFile()
        try {
            val repo = ThoughtRepository(dir)
            val todos = TodoRepository(dir)
            val topic = repo.addThought("主题", "原稿", firstIdea = "写周报")!!
            val idea = topic.activeIdeas().single()
            assertNull(repo.ideaToTodo(todos, topic.id, idea.copy(content = "旧想法")))
            val task = repo.ideaToTodo(todos, topic.id, idea)!!
            assertEquals(true, task.hideable)
            assertEquals(PlanScope.DAY, task.planScope)
            assertEquals("写周报", task.text)
            assertEquals(task, repo.ideaToTodo(todos, topic.id, idea))
            assertEquals(task, TodoRepository(dir).data.value.activeTodos().single())
            todos.deleteTodo(task.id)
            assertNull(repo.ideaToTodo(todos, topic.id, idea))
            assertEquals(topic, repo.data.value.activeThoughts().single())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun transferArchivesOnlyTheSavedQuestionRevision() {
        val dir = Files.createTempDirectory("thought-transfer").toFile()
        try {
            val repo = ThoughtRepository(dir)
            val todos = TodoRepository(dir)
            val initial = todos.addMemo("原问题")!!
            todos.updateMemo(initial.id, "第一个问题\n详情")
            assertNull(repo.transferQuestion(todos, initial, null))
            val question = todos.data.value.memos.single()
            assertNull(repo.transferQuestion(todos, question, "missing"))
            assertFalse(todos.data.value.memos.single().archived)
            val topic = repo.transferQuestion(todos, question, null)!!
            assertEquals("第一个问题", topic.title)
            assertEquals("", topic.content)
            assertEquals(question.content, topic.activeIdeas().single().content)
            assertEquals("idea:${question.id}:${question.updatedAt}", topic.ideas.single().id)
            assertNull(repo.transferQuestion(todos, question, null))
            val second = todos.addMemo("补充问题")!!
            assertEquals(2, repo.transferQuestion(todos, second, topic.id)!!.activeIdeas().size)
            assertTrue(TodoRepository(dir).data.value.memos.all { it.archived })
            assertEquals(2, ThoughtRepository(dir).data.value.activeThoughts().single().activeIdeas().size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun thoughtRepository_crudRestoreAndPersistenceRoundTrip() {
        val dir = Files.createTempDirectory("thought-repo-test").toFile()
        try {
            val repo = ThoughtRepository(dir)
            assertTrue(repo.data.value.activeThoughts().isEmpty())

            val created = repo.addThought(
                title = "关于精力管理",
                content = "早起两小时做最难的事。",
                pinned = false,
                nowMs = 1_000L,
            )
            assertNotNull(created)
            assertEquals(1, repo.data.value.activeThoughts().size)

            val updated = repo.updateThought(
                thoughtId = created!!.id,
                title = "关于精力管理 v2",
                content = "早起两小时做最难的事。\n\n—— 12月1日 ——\n下午少刷手机。",
                pinned = true,
                nowMs = 2_000L,
            )
            assertNotNull(updated)
            assertTrue(updated!!.pinned)

            val toggled = repo.togglePinned(created.id, nowMs = 3_000L)
            assertFalse(toggled!!.pinned)

            val deleted = repo.deleteThought(created.id, nowMs = 4_000L)
            assertNotNull(deleted)
            assertTrue(repo.data.value.activeThoughts().isEmpty())

            repo.restoreThought(deleted!!, nowMs = 5_000L)
            assertEquals(1, repo.data.value.activeThoughts().size)

            // Reload from disk to verify atomic persistence
            val reloaded = ThoughtRepository(dir)
            val persisted = reloaded.data.value.activeThoughts().single()
            assertEquals("关于精力管理 v2", persisted.title)
            assertTrue(persisted.content.contains("下午少刷手机"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
