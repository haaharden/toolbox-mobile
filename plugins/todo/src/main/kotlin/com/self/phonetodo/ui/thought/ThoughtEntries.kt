package com.self.phonetodo.ui.thought

import com.self.phonetodo.domain.ThoughtEngine
import com.self.phonetodo.model.Memo
import com.self.phonetodo.model.ReadingRevision
import com.self.phonetodo.model.Thought
import com.self.phonetodo.model.ThoughtIdea
import com.self.phonetodo.model.currentReading
import com.self.phonetodo.model.newestReading

/** A presentation-only index. Old memos and ideas retain their own IDs and clocks. */
internal data class ThoughtEntry(
    val key: String,
    val title: String,
    val preview: String,
    val at: Long,
    val byline: String,
    val thought: Thought? = null,
    val memo: Memo? = null,
)

private val ReadingRevision.author: String
    get() = when {
        restoreOf != null -> "已还原"
        id.startsWith("local-") -> "手动整理"
        else -> "Dot 整理"
    }

internal fun Thought.leadingIdea(ideas: List<ThoughtIdea>): ThoughtIdea? {
    val latest = ideas.maxByOrNull { maxOf(it.createdAt, it.updatedAt) }
    return latest?.takeUnless { ThoughtEngine.draftIsCurrent(this, latest) }
}

internal fun ThoughtIdea.sourceLabel(): String = if (id.startsWith("idea:")) "短记转入" else ThoughtEngine.source(id)

private val heading = Regex("""^#{2,3}\s+""")

private fun String.excerpt(query: String): String {
    if (query.isEmpty()) return ThoughtEngine.previewLine(this).replaceFirst(heading, "")
    val index = indexOf(query, ignoreCase = true)
    if (index < 0) return ""
    val start = maxOf(0, index - 12)
    val sample = substring(start, minOf(length, index + query.length + 100)).replace('\n', ' ').trim()
    return if (start > 0) "…$sample" else sample.replaceFirst(heading, "")
}

internal fun thoughtEntries(
    thoughts: List<Thought>,
    memos: List<Memo>,
    query: String = "",
    includeArchived: Boolean = false,
): List<ThoughtEntry> {
    val q = query.trim()
    return buildList<ThoughtEntry> {
        for (thought in thoughts) {
            if (thought.deletedAt != null) continue
            val reading = thought.currentReading
            val ideas = thought.activeIdeas()
            val lead = thought.leadingIdea(ideas)
            val source = reading?.author ?: lead?.sourceLabel() ?: "手记"
            val body = reading?.summary ?: lead?.content ?: thought.content
            val title = thought.title.trim().ifBlank { body.excerpt("").ifBlank { "未命名思考" } }
            val preview = when {
                q.isEmpty() || title.contains(q, true) -> body.excerpt("")
                else -> {
                    val hit = thought.readings.sortedWith(newestReading).asSequence().flatMap { sequenceOf(it.summary, it.detail, it.next) }
                        .plus(thought.content).firstOrNull { it.contains(q, true) }
                    val idea = ideas.firstOrNull { ThoughtEngine.matchesIdea(it, q) }
                    when {
                        hit != null -> hit.excerpt(q)
                        idea != null -> idea.content.excerpt(q).ifBlank { idea.content.excerpt("") }
                        source.contains(q, true) -> body.excerpt("")
                        else -> continue
                    }
                }
            }
            add(ThoughtEntry("thought:" + thought.id, title, preview.takeUnless { it == title }.orEmpty(),
                thought.lastActivity(), source, thought = thought))
        }
        for (memo in memos) {
            if (memo.deletedAt != null || (memo.archived && !includeArchived)) continue
            val content = memo.content.trim()
            if (!content.contains(q, true)) continue
            val title = content.lineSequence().first()
            val rest = content.removePrefix(title).trimStart()
            val preview = if (q.isNotEmpty() && !title.contains(q, true)) rest.excerpt(q) else rest.excerpt("")
            add(ThoughtEntry("memo:" + memo.id, title, preview, memo.updatedAt,
                if (memo.archived) "已归档" else "短记", memo = memo))
        }
    }.sortedWith(compareByDescending<ThoughtEntry> { it.thought?.pinned == true }
        .thenByDescending { it.at }.thenBy { it.key })
}
