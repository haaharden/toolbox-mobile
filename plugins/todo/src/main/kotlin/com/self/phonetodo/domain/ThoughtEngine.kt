package com.self.phonetodo.domain

import com.self.phonetodo.model.THOUGHT_DATA_VERSION
import com.self.phonetodo.model.Thought
import com.self.phonetodo.model.ThoughtData
import com.self.phonetodo.model.ThoughtIdea
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId

/**
 * Pure domain helpers and LWW tombstone merge engine for Thoughts ("思考").
 */
object ThoughtEngine {

    fun source(id: String): String = when {
        id.startsWith("dot:") -> "Dot"
        id.startsWith("idea:") -> "问题转入"
        else -> "手记"
    }

    fun matchesIdea(idea: ThoughtIdea, query: String): Boolean = idea.deletedAt == null &&
        (idea.content.contains(query, ignoreCase = true) || source(idea.id).contains(query, ignoreCase = true))

    fun draftIsCurrent(topic: Thought, latest: ThoughtIdea?): Boolean =
        topic.content.isNotBlank() &&
            (latest == null || (topic.contentAt ?: topic.updatedAt) > maxOf(latest.createdAt, latest.updatedAt))

    data class TaskLink(val id: String, val external: Boolean)

    // Match encodeURIComponent on desktop, including spaces and punctuation.
    private fun encodeId(id: String): String = URLEncoder.encode(id, "UTF-8")
        .replace("+", "%20").replace("%21", "!").replace("%27", "'")
        .replace("%28", "(").replace("%29", ")").replace("%7E", "~")

    fun ideaTask(thoughtId: String, ideaId: String): TaskLink {
        val parts = ideaId.split(':', limit = 3)
        if (parts.size == 3 && parts[0] == "dot" && parts[1].isNotEmpty() && parts[2].isNotEmpty()) {
            val id = runCatching { URLDecoder.decode(parts[2].replace("+", "%2B"), "UTF-8") }.getOrDefault("")
            return TaskLink(id, external = true)
        }
        return TaskLink("idea-task:${encodeId(thoughtId)}:${encodeId(ideaId)}", external = false)
    }

    const val TOMBSTONE_TTL_MS = SyncMerger.TOMBSTONE_TTL_MS
    private val recordOrder = syncRecordOrder(Thought.serializer(), Thought::deletedAt) {
        maxOf(it.createdAt, it.updatedAt, it.deletedAt ?: 0L)
    }

    private val ideaOrder = syncRecordOrder(ThoughtIdea.serializer(), ThoughtIdea::deletedAt) {
        maxOf(it.createdAt, it.updatedAt, it.deletedAt ?: 0L)
    }

    fun byActivity(thoughts: List<Thought>): List<Thought> =
        thoughts.sortedWith(compareByDescending<Thought> { it.pinned }.thenByDescending { it.lastActivity() }
            .thenByDescending { it.createdAt }.thenBy { it.id })

    private val DIVIDER_LINE_REGEX = Regex("""^[—\-=·\s]{2,}.*[—\-=·\s]{2,}$""")

    /** Pinned topics first, then most recently updated, then most recently created. */
    fun sortThoughts(thoughts: List<Thought>): List<Thought> =
        thoughts.sortedWith(
            compareByDescending<Thought> { it.pinned }
                .thenByDescending { it.updatedAt }
                .thenByDescending { it.createdAt }
                .thenBy { it.id },
        )

    /**
     * Extracts a clean single-line preview for collapsed cards.
     * Prefers the first substantive line (skipping pure date-divider lines when possible).
     */
    fun previewLine(content: String): String {
        val lines = content.lineSequence()
            .map { it.trim().replace(Regex("""\s+"""), " ") }
            .filter { it.isNotEmpty() }
            .toList()
        if (lines.isEmpty()) return ""
        return lines.firstOrNull { !DIVIDER_LINE_REGEX.matches(it) } ?: lines.first()
    }

    /** Formats a lightweight date divider such as "—— 12月1日 ——". */
    fun formatDateDivider(
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val date = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        return "—— ${date.monthValue}月${date.dayOfMonth}日 ——"
    }

    /**
     * Inserts a date divider cleanly at [cursorIndex] (clamped to [0, content.length])
     * and returns the updated text plus the recommended new cursor position right after the divider.
     */
    fun insertDateDivider(
        content: String,
        cursorIndex: Int = content.length,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Pair<String, Int> {
        val divider = formatDateDivider(nowMs, zoneId)
        val safeCursor = cursorIndex.coerceIn(0, content.length)
        val before = content.substring(0, safeCursor)
        val after = content.substring(safeCursor)

        val leadingBreak = when {
            before.isEmpty() -> ""
            before.endsWith("\n\n") -> ""
            before.endsWith("\n") -> "\n"
            else -> "\n\n"
        }
        val trailingBreak = when {
            after.startsWith("\n") -> ""
            else -> "\n"
        }
        val inserted = "$leadingBreak$divider$trailingBreak"
        val nextText = before + inserted + after
        val nextCursor = (before.length + inserted.length).coerceAtMost(nextText.length)
        return nextText to nextCursor
    }

    data class ThoughtSection(
        val title: String,
        val body: String,
        val level: Int = 2,
    )

    data class StructuredThought(
        val intro: String,
        val sections: List<ThoughtSection>,
    )

    private val SECTION_HEADING_REGEX = Regex("""^(#{2,3})\s+(.+?)\s*$""")

    fun parseStructuredThought(content: String): StructuredThought {
        val introLines = mutableListOf<String>()
        val rawSections = mutableListOf<Triple<Int, String, MutableList<String>>>()
        for (line in content.replace("\r\n", "\n").replace("\r", "\n").split('\n')) {
            val match = SECTION_HEADING_REGEX.matchEntire(line)
            if (match != null) {
                rawSections.add(Triple(match.groupValues[1].length, match.groupValues[2], mutableListOf()))
            } else if (rawSections.isNotEmpty()) {
                rawSections.last().third.add(line)
            } else {
                introLines.add(line)
            }
        }
        return StructuredThought(
            intro = introLines.joinToString("\n").trimEnd(),
            sections = rawSections.map { (level, title, bodyLines) ->
                ThoughtSection(
                    title = title,
                    body = bodyLines.joinToString("\n").trimStart('\n').trimEnd(),
                    level = level,
                )
            },
        )
    }

    fun serializeStructuredThought(intro: String, sections: List<ThoughtSection>): String {
        val chunks = mutableListOf<String>()
        val cleanIntro = intro.trimEnd()
        if (cleanIntro.isNotBlank()) chunks.add(cleanIntro)
        for (sec in sections) {
            val hashes = if (sec.level == 3) "###" else "##"
            val heading = sec.title.trim().ifEmpty { "未命名子主题" }
            val body = sec.body.trimEnd()
            chunks.add(if (body.isNotEmpty()) "$hashes $heading\n$body" else "$hashes $heading")
        }
        return chunks.joinToString("\n\n")
    }

    fun isSemanticallyEqual(a: ThoughtData, b: ThoughtData): Boolean = a == b

    /** Deterministic per-item LWW + deletedAt tombstone merge with 30-day pruning. */
    fun merge(
        local: ThoughtData,
        remote: ThoughtData,
        nowMs: Long = System.currentTimeMillis(),
    ): ThoughtData {
        val cutoff = nowMs - TOMBSTONE_TTL_MS
        // Resolve draft/metadata without letting a concurrent capture break a tie.
        val topics = (local.thoughts + remote.thoughts).groupBy { it.id }
        val merged = topics.values.mapNotNull { versions ->
            val topic = versions.map { it.copy(ideas = emptyList(), readings = emptyList()) }.maxWith(recordOrder)
            if (topic.deletedAt != null && topic.deletedAt < cutoff) return@mapNotNull null
            val ideas = mergeSyncRecords(
                versions.flatMap { it.ideas }, emptyList(), ThoughtIdea::id, ThoughtIdea::deletedAt, cutoff, ideaOrder,
            ).sortedWith(compareByDescending<ThoughtIdea> { it.createdAt }.thenBy { it.id })
            val merged = versions.mergeText(topic, Thought::content, Thought::contentAt, Thought::updatedAt) { content, at ->
                topic.copy(content = content, contentAt = at)
            }
            merged.copy(ideas = ideas, readings = mergeReadings(versions.flatMap { it.readings }))
        }
        return ThoughtData(version = THOUGHT_DATA_VERSION, thoughts = sortThoughts(merged))
    }
}
