package com.self.phonetodo

import com.self.phonetodo.data.JournalRepository
import com.self.phonetodo.domain.JournalEngine
import com.self.phonetodo.domain.JournalTemplate
import com.self.phonetodo.model.JournalData
import com.self.phonetodo.model.JournalEntry
import com.self.phonetodo.model.JournalMood
import com.self.phonetodo.model.ReflectionTopic
import com.self.phonetodo.ui.journal.ReflectionDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class JournalUnitTests {

    @Test
    fun reflectionDayUsesLatestRevisionAndKeepsHistoricalTopicsVisible() {
        val topics = listOf(
            ReflectionTopic("a", "收获"), ReflectionTopic("b", "计划"),
            ReflectionTopic("c", "旧主题", archived = true), ReflectionTopic("d", "未记录旧主题", archived = true),
        )
        fun entry(id: String, topic: String?, body: String, time: Long) =
            JournalEntry(id, "2026-12-08", topicId = topic, content = body, updatedAt = time)
        val day = ReflectionDay(topics, listOf(
            entry("a2", "a", " 最新一行\n第二行", 3), entry("a1", "a", "旧版", 1),
            entry("c1", "c", "保留", 2), entry("missing", "deleted", "只读", 1),
            entry("legacy", null, "日记", 1), entry("dot:one", null, "整理", 2),
            entry("daily-thought:2026-12-08", null, "yes", 4),
        ))
        assertEquals(listOf("a", "b", "c"), day.visibleTopics.map { it.id })
        assertEquals(3, day.visibleTopics.size)
        assertEquals(setOf("a2", "c1", "missing", "legacy", "dot:one"), day.records.map { it.id }.toSet())
        assertEquals(listOf("missing", "legacy", "dot:one"), day.history.map { it.id })
        assertEquals("a2", day.latest["a"]?.id)
    }

    @Test
    fun journalEngine_groupByMonthOrdersReverseChronologically() {
        val entries = listOf(
            JournalEntry(id = "a", dateKey = "2026-11-28", content = "nov", createdAt = 100L),
            JournalEntry(id = "b", dateKey = "2026-12-01", content = "dec1-old", createdAt = 200L),
            JournalEntry(id = "c", dateKey = "2026-12-01", content = "dec1-new", createdAt = 300L),
            JournalEntry(id = "d", dateKey = "2026-12-03", content = "dec3", createdAt = 150L),
        )
        val groups = JournalEngine.groupByMonth(entries)
        assertEquals(listOf("2026-12", "2026-11"), groups.map { it.monthKey })
        assertEquals("2026年12月", groups[0].headerLabel)
        assertEquals(listOf("d", "c", "b"), groups[0].entries.map { it.id })
        assertEquals(listOf("a"), groups[1].entries.map { it.id })
    }

    @Test
    fun journalEngine_insertTemplatePlacesCursorUnderFirstHeading() {
        val (text, cursor) = JournalEngine.insertTemplate(
            content = "",
            cursorIndex = 0,
            template = JournalTemplate.DAILY_REFLECTION,
        )
        assertTrue(text.startsWith("【今天做得好的】\n"))
        assertEquals("【今天做得好的】\n".length, cursor)

        val (appended, appendedCursor) = JournalEngine.insertTemplate(
            content = "开头一句话",
            cursorIndex = 5,
            template = JournalTemplate.STAGE_REVIEW,
        )
        assertTrue(appended.startsWith("开头一句话\n\n【近期状态】\n"))
        assertEquals("开头一句话\n\n【近期状态】\n".length, appendedCursor)
    }

    @Test
    fun journalEngine_formatDateBadgeHandlesRelativeAndCrossYear() {
        assertEquals("12月1日 周二 · 今天", JournalEngine.formatDateBadge("2026-12-01", "2026-12-01"))
        assertEquals("11月30日 周一 · 昨天", JournalEngine.formatDateBadge("2026-11-30", "2026-12-01"))
        assertEquals("2025年12月31日 周三", JournalEngine.formatDateBadge("2025-12-31", "2026-12-01"))
    }

    @Test
    fun journalEngine_mergeResolvesLwwAndPrunesOldTombstones() {
        val now = 100L * 86_400_000L
        val oldDeleted = now - JournalEngine.TOMBSTONE_TTL_MS - 1_000L
        val recentDeleted = now - 1_000L

        val local = JournalData(
            entries = listOf(
                JournalEntry(id = "j1", dateKey = "2026-12-01", content = "old", createdAt = 100L, updatedAt = 1_000L),
                JournalEntry(id = "j2", dateKey = "2026-11-30", content = "x", createdAt = 100L, updatedAt = recentDeleted, deletedAt = recentDeleted),
                JournalEntry(id = "j3", dateKey = "2026-10-01", content = "y", createdAt = 100L, updatedAt = oldDeleted, deletedAt = oldDeleted),
            ),
        )
        val remote = JournalData(
            entries = listOf(
                JournalEntry(id = "j1", dateKey = "2026-12-01", content = "new", mood = JournalMood.FULFILLED, createdAt = 100L, updatedAt = 2_000L),
                JournalEntry(id = "j2", dateKey = "2026-11-30", content = "x", createdAt = 100L, updatedAt = recentDeleted - 5_000L),
                JournalEntry(id = "j4", dateKey = "2026-12-02", content = "remote-only", mood = JournalMood.CALM, createdAt = 100L, updatedAt = 3_000L),
            ),
        )

        val merged = JournalEngine.merge(local, remote, nowMs = now)
        val byId = merged.entries.associateBy { it.id }

        assertEquals(3, merged.entries.size)
        assertEquals("new", byId["j1"]?.content)
        assertEquals(JournalMood.FULFILLED, byId["j1"]?.mood)
        assertNotNull(byId["j2"]?.deletedAt)
        assertNull(byId["j3"])
        assertEquals("remote-only", byId["j4"]?.content)
        assertEquals(2, merged.activeEntries().size)
    }

    @Test
    fun journalRepository_crudRestoreAndPersistenceRoundTrip() {
        val dir = Files.createTempDirectory("journal-repo-test").toFile()
        try {
            val repo = JournalRepository(dir)
            assertTrue(repo.data.value.activeEntries().isEmpty())

            val created = repo.addEntry(
                dateKey = "2026-12-01",
                title = "慢下来的一天",
                content = "把节奏放慢反而更专注了。",
                mood = JournalMood.CALM,
                nowMs = 1_000L,
            )
            assertNotNull(created)

            val updated = repo.updateEntry(
                entryId = created!!.id,
                dateKey = "2026-11-30",
                title = "补记昨天",
                content = "昨天其实推进得比想象中顺。",
                mood = JournalMood.FULFILLED,
                nowMs = 2_000L,
            )
            assertNotNull(updated)
            assertEquals("2026-11-30", updated!!.dateKey)
            assertEquals(JournalMood.FULFILLED, updated.mood)

            val deleted = repo.deleteEntry(created.id, nowMs = 3_000L)
            assertNotNull(deleted)
            assertTrue(repo.data.value.activeEntries().isEmpty())

            repo.restoreEntry(deleted!!, nowMs = 4_000L)
            assertEquals(1, repo.data.value.activeEntries().size)

            val reloaded = JournalRepository(dir)
            val persisted = reloaded.data.value.activeEntries().single()
            assertEquals("补记昨天", persisted.title)
            assertEquals(JournalMood.FULFILLED, persisted.mood)
        } finally {
            dir.deleteRecursively()
        }
    }
}
