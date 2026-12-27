package com.self.phonetodo.ui.shell

import com.self.phonetodo.model.ArticleData
import com.self.phonetodo.model.JournalData
import com.self.phonetodo.model.MainTab
import com.self.phonetodo.model.PlanStatus
import com.self.phonetodo.model.ReadingRevision
import com.self.phonetodo.model.ThoughtData
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.model.currentReading
import com.self.phonetodo.model.latestReading
import com.self.phonetodo.model.readingVersion
import com.self.phonetodo.ui.thought.thoughtEntries

/** Routes use the same identifiers as the corresponding detail views, including legacy memos. */
internal data class LibraryHit(
    val tab: MainTab,
    val id: String,
    val title: String,
    val preview: String,
    val at: Long,
    val label: String = tab.label,
)

/** This is a transient, local projection. Never serialize the index or search deleted source rows. */
internal class LibrarySearch(
    private val todos: TodoData,
    private val thoughts: ThoughtData,
    private val journals: JournalData,
    private val articles: ArticleData,
    private val privacyPeek: Boolean,
) {
    private val byActivity = compareByDescending<LibraryHit> { it.at }
        .thenBy { it.tab.ordinal }.thenBy { it.id }

    fun find(input: String): List<LibraryHit> {
        val query = input.trim()
        if (privacyPeek || query.isEmpty()) return emptyList()
        val hits = mutableListOf<LibraryHit>()
        fun add(
            tab: MainTab,
            id: String,
            title: String,
            at: Long,
            sources: Sequence<String>,
            label: String = tab.label,
        ) {
            val inTitle = title.contains(query, ignoreCase = true)
            val body = if (inTitle) {
                sources.firstOrNull { it.isNotBlank() && it != title }
            } else {
                sources.firstOrNull { it.contains(query, ignoreCase = true) } ?: return
            }
            hits += LibraryHit(tab, id, title.fragment(query), body?.fragment(query).orEmpty(), at, label)
        }

        todos.activeTodos().forEach {
            add(MainTab.TODOS, it.id, it.text, it.updatedAt, sequenceOf(it.nextStep),
                if (it.done) "已完成待办" else "待办")
        }
        todos.activePlans().forEach { plan ->
            add(MainTab.PLANS, plan.id, plan.title, plan.readingVersion,
                plan.currentReading.fields() + sequenceOf(plan.note) + plan.milestones.asSequence().map { it.title },
                if (plan.status == PlanStatus.ARCHIVED) "已归档规划" else "规划")
        }
        thoughtEntries(thoughts.thoughts, todos.memos, query, includeArchived = true).forEach { entry ->
            val label = when {
                entry.memo?.archived == true -> "已归档短记"
                entry.memo != null -> "短记"
                else -> "思考"
            }
            hits += LibraryHit(MainTab.THOUGHTS, entry.key, entry.title.fragment(query),
                entry.preview.fragment(query), entry.at, label)
        }
        journals.activeEntries().forEach {
            add(MainTab.REFLECTIONS, it.dateKey, it.title.ifBlank { it.dateKey }, it.updatedAt,
                sequenceOf(it.content, it.tomorrowOneThing, it.dateKey))
        }
        articles.activeArticles().forEach {
            add(MainTab.ARTICLES, it.id, it.titleZh.ifBlank { it.title }, it.updatedAt,
                sequenceOf(it.title, it.source, it.contentMarkdownZh, it.contentMarkdown))
        }
        return hits.sortedWith(compareByDescending<LibraryHit> { it.title.contains(query, ignoreCase = true) }
            .then(byActivity))
    }

    /** One destination per row. A local correction must never be presented as a fresh Dot edit. */
    fun recentDot(): List<LibraryHit> {
        if (privacyPeek) return emptyList()
        val hits = mutableListOf<LibraryHit>()
        todos.activePlans().forEach { plan ->
            plan.readings.latestDot()?.let {
                hits += LibraryHit(MainTab.PLANS, plan.id, plan.title, it.activityText(), it.at)
            }
        }
        thoughts.activeThoughts().forEach { topic ->
            val reading = topic.readings.latestDot()
            val idea = topic.ideas.filter { it.deletedAt == null && it.id.startsWith("dot:") }
                .maxByOrNull { it.createdAt }
            val id = "thought:" + topic.id
            when {
                reading != null && (idea == null || reading.at >= idea.createdAt) ->
                    hits += LibraryHit(MainTab.THOUGHTS, id, topic.title, reading.activityText(), reading.at)
                idea != null && topic.readings.none { it.at >= idea.createdAt } ->
                    hits += LibraryHit(MainTab.THOUGHTS, id, topic.title, idea.content, idea.createdAt)
            }
        }
        val doneAt = todos.completions.filter { it.revokedAt == null && it.id.startsWith("dot-completion:") }
            .groupBy { it.todoId }.mapValues { (_, rows) -> rows.maxOf { it.time } }
        todos.activeTodos().forEach { task ->
            val done = doneAt[task.id]?.takeIf { task.done }
            if (done != null || task.id.startsWith("dot-task:")) {
                hits += LibraryHit(MainTab.TODOS, task.id, task.text, task.nextStep,
                    done ?: task.createdAt, if (done != null) "完成待办" else "新增待办")
            }
        }
        journals.activeEntries().filter { it.id.startsWith("dot:") }.forEach {
            hits += LibraryHit(MainTab.REFLECTIONS, it.dateKey, it.title.ifBlank { it.dateKey },
                it.content, it.createdAt)
        }
        return hits.sortedWith(byActivity).take(30)
    }
}

private fun List<ReadingRevision>.latestDot() = latestReading()?.takeUnless { it.id.startsWith("local-") }

private fun ReadingRevision.activityText() = when {
    summary.isBlank() && restoreOf != null -> "已恢复原文"
    restoreOf != null -> "已恢复历史版本 · $summary"
    else -> summary
}

private fun ReadingRevision?.fields(): Sequence<String> =
    if (this == null) emptySequence() else sequenceOf(summary, next, detail)

private fun String.fragment(query: String): String {
    val index = indexOf(query, ignoreCase = true)
    val start = (index - 22).coerceAtLeast(0)
    val end = minOf(length, start + 120)
    val text = substring(start, end).replace('\n', ' ').trim()
    return (if (start > 0) "…" else "") + text + (if (end < length) "…" else "")
}
