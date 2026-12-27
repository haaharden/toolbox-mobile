package com.self.phonetodo

import com.self.phonetodo.model.Memo
import com.self.phonetodo.model.ReadingRevision
import com.self.phonetodo.model.Thought
import com.self.phonetodo.model.ThoughtIdea
import com.self.phonetodo.ui.thought.thoughtEntries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ThoughtEntriesTest {
    private val draft = "原文\n\n## 纸张\n考虑哑光纸\n### 装订\n先试样书"
    private val thought = Thought(
        id = "photo", title = "做一本相册", content = draft, createdAt = 1L,
        ideas = listOf(ThoughtIdea("dot:a", "一页一张", 2L), ThoughtIdea("x", "已删除想法", 3L, deletedAt = 4L)),
        readings = listOf(
            ReadingRevision("b", 8L, "保留二十四张", "每张都值得单独一页", "是否按时间排序"),
            ReadingRevision("a", 8L, "先挑三十张"),
        ),
    )

    @Test fun mixedIndex_onlyProjectsActiveEntries_andKeepsSourceRecords() {
        val pinned = Thought("p", "置顶", pinned = true, createdAt = 1L)
        val notes = listOf(
            Memo("photo", "旧问题\n选什么相纸", createdAt = 7L),
            Memo("old", "旧问题归档", archived = true, createdAt = 20L),
            Memo("deleted", "已删短记", deletedAt = 2L),
        )
        val entries = thoughtEntries(listOf(thought, pinned, thought.copy(id = "d", deletedAt = 10L)), notes)
        assertEquals(listOf("thought:p", "thought:photo", "memo:photo"), entries.map { it.key })
        assertEquals("保留二十四张", entries[1].preview)
        assertEquals("选什么相纸", entries[2].preview)
        assertSame(thought, entries[1].thought)
        assertSame(notes.first(), entries[2].memo)
        assertTrue(thoughtEntries(emptyList(), notes, "问题归档").isEmpty())
        assertEquals("memo:old", thoughtEntries(emptyList(), notes, "问题归档", includeArchived = true).single().key)
    }

    @Test fun search_reachesEveryReadingField_legacySectionsAndIdeas_withoutDeletedIdeas() {
        for (query in listOf("二十四张", "值得", "排序", "三十张", "哑光纸", "装订", "一页一张")) {
            val result = thoughtEntries(listOf(thought), emptyList(), query).single()
            assertEquals("thought:photo", result.key)
            assertTrue(result.preview.contains(query))
        }
        assertTrue(thoughtEntries(listOf(thought), emptyList(), "已删除想法").isEmpty())
    }

    @Test fun restoredOriginal_displaysLatestSource_andKeepsPreviousVersionsSearchable() {
        val restored = thought.copy(readings = thought.readings + ReadingRevision("local-r", 9L, "", restoreOf = "@original"))
        val entry = thoughtEntries(listOf(restored), emptyList()).single()
        assertEquals("一页一张", entry.preview)
        assertEquals(draft, entry.thought?.content)
        assertEquals("保留二十四张", thoughtEntries(listOf(restored), emptyList(), "二十四").single().preview)
        val edit = restored.copy(updatedAt = 12L, content = "## 封面\n使用布纹装帧")
        assertEquals("封面", thoughtEntries(listOf(edit), emptyList()).single().preview)
        val pin = restored.copy(pinned = true, updatedAt = 12L, contentAt = 1L)
        assertEquals("一页一张", thoughtEntries(listOf(pin), emptyList()).single().preview)
    }
}
