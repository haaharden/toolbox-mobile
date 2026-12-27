package com.self.phonetodo

import com.self.phonetodo.model.Article
import com.self.phonetodo.model.ArticleData
import com.self.phonetodo.model.Completion
import com.self.phonetodo.model.JournalData
import com.self.phonetodo.model.JournalEntry
import com.self.phonetodo.model.MainTab
import com.self.phonetodo.model.Memo
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PlanStatus
import com.self.phonetodo.model.ReadingRevision
import com.self.phonetodo.model.Thought
import com.self.phonetodo.model.ThoughtData
import com.self.phonetodo.model.ThoughtIdea
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.ui.shell.LibrarySearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySearchTest {
    private val plan = Plan("p", "原规划", status = PlanStatus.ARCHIVED, createdAt = 1,
        readings = listOf(ReadingRevision("request", 30, "整理", next = "读 Signal")))
    private val topic = Thought("shared", "想法", createdAt = 2, ideas = listOf(
        ThoughtIdea("dot:a", "signal", 7), ThoughtIdea("dot:b", "deleted", 20, deletedAt = 25),
    ))
    private val task = Todo("dot-task:x", "Signal", done = true, createdAt = 1)
    private val data = TodoData(
        todos = listOf(task, Todo("hidden", "deleted", deletedAt = 10)),
        completions = listOf(
            Completion("dot-completion:1", task.id, task.text, 11, "Asia/Shanghai", 11),
            Completion("dot-completion:2", task.id, task.text, 12, "Asia/Shanghai", 12, revokedAt = 13),
        ),
        memos = listOf(Memo("shared", "旧记录\nsignal", archived = true), Memo("none", "deleted", deletedAt = 2)),
        plans = listOf(plan, plan.copy(id = "gone", title = "deleted", deletedAt = 31)),
    )

    private fun library(privacy: Boolean = false) = LibrarySearch(
        data, ThoughtData(thoughts = listOf(topic, topic.copy(id = "removed", title = "deleted", deletedAt = 22))),
        JournalData(entries = listOf(JournalEntry("dot:day", "2026-12-01", content = "signal", createdAt = 3))),
        ArticleData(articles = listOf(Article("book", "阅读", contentMarkdown = "前".repeat(450) + "Signal"))),
        privacy,
    )

    @Test fun searchesSourceAndReadingWithoutConflatingMemoAndTopicIds() {
        val results = library().find("  signal  ")
        assertEquals(MainTab.TODOS, results.first().tab)
        assertEquals(setOf("dot-task:x", "p", "memo:shared", "thought:shared", "2026-12-01", "book"),
            results.map { it.id }.toSet())
        assertTrue(results.single { it.tab == MainTab.ARTICLES }.preview.contains("Signal"))
        assertTrue(library().find("deleted").isEmpty())
        assertTrue(library().find("  ").isEmpty())
        assertTrue(library(true).find("signal").isEmpty())
        assertTrue(library(true).recentDot().isEmpty())
    }

    @Test fun dotActivityUsesSourceClocksAndExcludesTombstonesAndRevokedCompletions() {
        val hits = library().recentDot()
        assertEquals(listOf("p", "dot-task:x", "thought:shared", "2026-12-01"), hits.map { it.id })
        assertEquals(listOf(30L, 11L, 7L, 3L), hits.map { it.at })
    }

    @Test fun restoringSourceIsVisibleWithoutReintroducingTheSupersededSummary() {
        val original = ReadingRevision("request-restore", 90, "", restoreOf = "@original")
        val search = LibrarySearch(
            TodoData(plans = listOf(plan.copy(readings = plan.readings + original))),
            ThoughtData(thoughts = listOf(topic.copy(readings = listOf(original.copy(id = "idea-restore"))))),
            JournalData(), ArticleData(), false,
        )
        assertEquals(listOf("已恢复原文", "已恢复原文"), search.recentDot().map { it.preview })
    }

    @Test fun laterManualCorrectionsDoNotShowAsFreshDotEdits() {
        val local = ReadingRevision("local-correction", 40, "自行纠正")
        val edited = topic.copy(readings = listOf(local, ReadingRevision("request", 39, "已更正")))
        val search = LibrarySearch(
            TodoData(plans = listOf(plan.copy(readings = plan.readings + local))),
            ThoughtData(thoughts = listOf(edited)),
            JournalData(), ArticleData(), false,
        )
        assertTrue(search.recentDot().isEmpty())
        assertEquals(2, search.find("自行纠正").size)
    }
}
