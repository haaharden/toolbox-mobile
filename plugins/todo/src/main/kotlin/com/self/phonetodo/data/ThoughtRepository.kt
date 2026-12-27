package com.self.phonetodo.data

import android.content.Context
import com.self.phonetodo.domain.appendReading
import com.self.phonetodo.domain.effectiveTs
import com.self.phonetodo.domain.monotonicTs
import com.self.phonetodo.domain.ThoughtEngine
import com.self.phonetodo.model.THOUGHT_DATA_VERSION
import com.self.phonetodo.model.Thought
import com.self.phonetodo.model.ThoughtData
import com.self.phonetodo.model.ThoughtIdea
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.Memo
import com.self.phonetodo.model.ReadingRevision
import com.self.phonetodo.model.readingVersion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

class ThoughtRepository internal constructor(private val dataDir: File) {

    constructor(context: Context) : this(File(context.filesDir, "phone-todo-data"))

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val lock = Any()
    private val dataFile = File(dataDir.apply { mkdirs() }, "thoughts.json")
    private val store = DurableJsonFile(dataFile, json, ThoughtData.serializer())

    private val _data = MutableStateFlow(loadInitial())
    val data: StateFlow<ThoughtData> = _data.asStateFlow()

    @Volatile
    var onDataMutated: ((ThoughtData, Boolean) -> Unit)? = null

    private fun loadInitial(): ThoughtData = store.load() ?: ThoughtData()

    private fun writeAtomically(next: ThoughtData) = store.write(next)

    private inline fun mutate(
        triggerSync: Boolean = true,
        transform: (ThoughtData) -> ThoughtData,
    ): ThoughtData {
        val next = synchronized(lock) {
            val current = _data.value
            val updated = transform(current).copy(version = THOUGHT_DATA_VERSION)
            if (updated == current) return current
            writeAtomically(updated)
            _data.value = updated
            updated
        }
        onDataMutated?.invoke(next, triggerSync)
        return next
    }

    fun addThought(
        title: String,
        content: String = "",
        pinned: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
        firstIdea: String = "",
    ): Thought? {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return null
        val created = Thought(
            id = newId(),
            title = cleanTitle,
            content = content.trimEnd(),
            pinned = pinned,
            createdAt = nowMs,
            updatedAt = nowMs,
            ideas = if (firstIdea.isBlank()) emptyList() else listOf(
                ThoughtIdea(UUID.randomUUID().toString(), firstIdea.trim(), nowMs),
            ),
        )
        mutate { cur ->
            cur.copy(thoughts = listOf(created) + cur.thoughts)
        }
        return created
    }

    fun updateThought(
        thoughtId: String,
        title: String,
        content: String,
        pinned: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): Thought? {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return null
        return updateThought(thoughtId, nowMs) {
            it.copy(title = cleanTitle, content = content.trimEnd(), pinned = pinned)
        }
    }

    internal fun updateThought(
        thoughtId: String,
        nowMs: Long = System.currentTimeMillis(),
        edit: (Thought) -> Thought,
    ): Thought? {
        var updatedItem: Thought? = null
        mutate { cur ->
            val nextList = cur.thoughts.map { existing ->
                if (existing.id != thoughtId || existing.deletedAt != null) return@map existing
                val draft = edit(existing)
                if (draft.title.isBlank() && draft.title != existing.title) return@map existing
                val updated = if (draft == existing) existing
                else draft.copy(
                    updatedAt = monotonicTs(nowMs, existing.effectiveTs()),
                    contentAt = if (draft.content == existing.content) existing.contentAt ?: existing.updatedAt else null,
                )
                updated.also { updatedItem = it }
            }
            cur.copy(thoughts = nextList)
        }
        return updatedItem
    }

    fun updateReading(id: String, expected: Long, reading: ReadingRevision): Boolean {
        var saved = false
        mutate { cur ->
            val topic = cur.thoughts.firstOrNull { it.id == id && it.deletedAt == null } ?: return@mutate cur
            if (topic.readingVersion != expected) return@mutate cur
            val revisions = topic.readings.appendReading(expected, reading) ?: return@mutate cur
            saved = true
            cur.copy(thoughts = cur.thoughts.map { if (it.id == id) topic.copy(readings = revisions) else it })
        }
        return saved
    }

    // Only the individual idea's clock advances. The draft may be changing on another device.
    private fun changeIdeas(thoughtId: String, edit: (List<ThoughtIdea>) -> List<ThoughtIdea>?): Thought? {
        var result: Thought? = null
        mutate { cur ->
            val topic = cur.thoughts.firstOrNull { it.id == thoughtId && it.deletedAt == null } ?: return@mutate cur
            val next = topic.copy(ideas = edit(topic.ideas) ?: return@mutate cur)
            result = next
            cur.copy(thoughts = cur.thoughts.map { if (it.id == thoughtId) next else it })
        }
        return result
    }

    fun saveIdea(
        thoughtId: String,
        content: String,
        ideaId: String? = null,
        nowMs: Long = System.currentTimeMillis(),
        expected: ThoughtIdea? = null,
    ): Thought? {
        val clean = content.trim()
        if (clean.isEmpty()) return null
        return changeIdeas(thoughtId) { ideas ->
            if (ideaId == null) return@changeIdeas listOf(ThoughtIdea(UUID.randomUUID().toString(), clean, nowMs)) + ideas
            val old = ideas.firstOrNull { it.id == ideaId && it.deletedAt == null } ?: return@changeIdeas null
            if (clean == old.content) return@changeIdeas ideas
            if (expected != null && old != expected) return@changeIdeas null
            val at = monotonicTs(nowMs, maxOf(old.createdAt, old.updatedAt))
            ideas.map { if (it.id == ideaId) it.copy(content = clean, updatedAt = at) else it }
        }
    }

    fun deleteIdea(thoughtId: String, ideaId: String, nowMs: Long = System.currentTimeMillis(), expected: ThoughtIdea? = null): Boolean =
        changeIdeas(thoughtId) { ideas ->
            val old = ideas.firstOrNull { it.id == ideaId && it.deletedAt == null } ?: return@changeIdeas null
            if (expected != null && old != expected) return@changeIdeas null
            val at = monotonicTs(nowMs, maxOf(old.createdAt, old.updatedAt))
            ideas.map { if (it.id == ideaId) it.copy(deletedAt = at, updatedAt = at) else it }
        } != null

    fun ideaToTodo(todos: TodoRepository, thoughtId: String, expected: ThoughtIdea, nowMs: Long = System.currentTimeMillis()): Todo? {
        val topic = data.value.thoughts.firstOrNull { it.id == thoughtId && it.deletedAt == null } ?: return null
        if (expected.deletedAt != null || expected !in topic.ideas) return null
        return todos.addIdeaTask(ThoughtEngine.ideaTask(thoughtId, expected.id), expected.content, nowMs)
    }

    /** Write first, archive second. Retrying the same memo revision after an interrupted archive is safe. */
    fun transferQuestion(todos: TodoRepository, question: Memo, thoughtId: String?, nowMs: Long = System.currentTimeMillis()): Thought? {
        if (question.archived || question.deletedAt != null || question.content.isBlank() ||
            todos.data.value.memos.none { it == question }) return null
        val source = "${question.id}:${question.updatedAt}"
        val idea = ThoughtIdea("idea:$source", question.content.trim(), nowMs)
        val id = thoughtId ?: "topic:$source"
        var result: Thought? = null
        mutate { cur ->
            val existing = cur.thoughts.firstOrNull { it.id == id }
            if (existing == null && thoughtId != null || existing?.deletedAt != null) return@mutate cur
            val topic = existing ?: Thought(id, idea.content.lineSequence().first(), createdAt = nowMs)
            val previous = topic.ideas.firstOrNull { it.id == idea.id }
            if (previous?.deletedAt != null) return@mutate cur
            val next = if (previous != null) topic else topic.copy(ideas = listOf(idea) + topic.ideas)
            result = next
            cur.copy(thoughts = if (existing == null) listOf(next) + cur.thoughts
                else cur.thoughts.map { if (it.id == id) next else it })
        }
        if (result == null || todos.archiveMemo(question.id, nowMs, expected = question) == null) return null
        return result
    }

    fun togglePinned(thoughtId: String, nowMs: Long = System.currentTimeMillis()): Thought? {
        var updatedItem: Thought? = null
        mutate { cur ->
            val nextList = cur.thoughts.map { existing ->
                if (existing.id == thoughtId && existing.deletedAt == null) {
                    existing.copy(
                        pinned = !existing.pinned,
                        contentAt = existing.contentAt ?: existing.updatedAt,
                        updatedAt = monotonicTs(nowMs, existing.effectiveTs()),
                    ).also { updatedItem = it }
                } else {
                    existing
                }
            }
            if (updatedItem == null) cur else cur.copy(thoughts = nextList)
        }
        return updatedItem
    }

    fun deleteThought(thoughtId: String, nowMs: Long = System.currentTimeMillis()): Thought? {
        var previous: Thought? = null
        mutate { cur ->
            val target = cur.thoughts.firstOrNull { it.id == thoughtId && it.deletedAt == null }
                ?: return@mutate cur
            val at = monotonicTs(nowMs, target.effectiveTs())
            previous = target
            cur.copy(
                thoughts = cur.thoughts.map { item ->
                    if (item.id == thoughtId) item.copy(deletedAt = at, updatedAt = at, contentAt = item.contentAt ?: item.updatedAt) else item
                },
            )
        }
        return previous
    }

    fun restoreThought(snapshot: Thought, nowMs: Long = System.currentTimeMillis()) {
        mutate { cur ->
            val previous = cur.thoughts.firstOrNull { it.id == snapshot.id }
            // A sync may already have restored and edited this topic while the undo banner was open.
            if (previous != null && previous.deletedAt == null) return@mutate cur
            val at = monotonicTs(nowMs, maxOf(snapshot.effectiveTs(), previous?.effectiveTs() ?: 0L))
            val latest = previous ?: snapshot
            val restored = latest.copy(deletedAt = null, updatedAt = at, contentAt = latest.contentAt ?: latest.updatedAt)
            cur.copy(
                thoughts = if (previous != null) {
                    cur.thoughts.map { if (it.id == snapshot.id) restored else it }
                } else {
                    listOf(restored) + cur.thoughts
                },
            )
        }
    }

    internal fun driveReplace(expected: ThoughtData, next: ThoughtData) {
        if (expected == next) return
        synchronized(lock) {
            check(_data.value == expected)
            writeAtomically(next)
            _data.value = next
        }
        onDataMutated?.invoke(next, false)
    }

    fun mergeFromSync(
        remoteMerged: ThoughtData,
        nowMs: Long = System.currentTimeMillis(),
    ): ThoughtData {
        var changed = false
        val merged = synchronized(lock) {
            val current = _data.value
            val result = ThoughtEngine.merge(current, remoteMerged, nowMs)
            if (!ThoughtEngine.isSemanticallyEqual(current, result)) {
                writeAtomically(result)
                _data.value = result
                changed = true
            }
            result
        }
        if (changed) {
            onDataMutated?.invoke(merged, false)
        }
        return merged
    }

    private fun newId(): String =
        "th_${UUID.randomUUID().toString().replace("-", "").take(10)}"
}
