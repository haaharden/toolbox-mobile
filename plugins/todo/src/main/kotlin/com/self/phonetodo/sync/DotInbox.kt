package com.self.phonetodo.sync

import com.self.phonetodo.domain.ReminderCalculator
import com.self.phonetodo.domain.effectiveTs
import com.self.phonetodo.domain.monotonicTs
import com.self.phonetodo.model.*
import com.self.toolbox.pluginapi.DotBatch
import com.self.toolbox.pluginapi.DotCloudReceipt
import kotlinx.serialization.json.*
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private const val ZONE = "Asia/Shanghai"
private const val MAX_SAFE = 9_007_199_254_740_991L
private val requestKey = Regex("[A-Za-z0-9_-]{8,64}")
private val clockTime = Regex("([01][0-9]|2[0-3]):[0-5][0-9]")
private val fields = mapOf(
    "todo_add" to setOf("text", "date", "time"),
    "todo_done" to setOf("id", "expected"),
    "todo_reschedule" to setOf("id", "expected", "date", "time"),
    "thought_create" to setOf("title", "content", "todoId"),
    "thought_append" to setOf("id", "content", "todoId"),
    "reflection_add" to setOf("title", "content", "date"),
)

private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.text(key: String, limit: Int = 500): String {
    val value = requireNotNull(string(key))
    require(value.length <= limit && '\u0000' !in value)
    return value.replace("\r\n", "\n").replace('\r', '\n')
        .trim { it.isWhitespace() || it == '\uFEFF' }.also { require(it.isNotEmpty()) }
}
private fun JsonObject.date(default: String? = null): String {
    val date = requireNotNull(if ("date" in this) string("date") else default)
    require(date.length == 10 && LocalDate.parse(date).year in 1000..9999)
    return date
}
private fun JsonObject.reminder(date: String, old: Todo?, now: Long): Reminder? {
    if (old != null && this["time"] == JsonNull) return null
    val prior = old?.reminder
    val time = if ("time" in this) requireNotNull(string("time")) else prior?.time ?: return null
    require(clockTime.matches(time))
    val zone = if ("time" in this) ZONE else prior?.timeZone ?: ZONE
    val next = ReminderCalculator.wallToEpochMs(LocalDate.parse(date), LocalTime.parse(time), ZoneId.of(zone))
    require(next > now)
    return Reminder(date, time, zone, prior?.repeat ?: Repeat(), nextAt = next)
}
private fun encodeId(id: String) = URLEncoder.encode(id, "UTF-8")
    .replace("+", "%20").replace("%21", "!").replace("%27", "'")
    .replace("%28", "(").replace("%29", ")").replace("%7E", "~")

/** The projection is already merged. Keep business data and idempotency receipts in one revision. */
internal fun applyDotInbox(
    data: JsonObject, habits: Boolean, text: String, known: Set<String>, now: Long,
): DotBatch {
    val seen = known.toMutableSet()
    val receipts = mutableListOf<DotCloudReceipt>()
    val draft = DotDraft(data, now)
    for (raw in text.lineSequence()) {
        val line = raw.trim { it.isWhitespace() || it == '\uFEFF' }
        if (!line.startsWith('{')) continue
        val p = runCatching { todoCodec.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: continue
        val key = p.string("requestId")?.takeIf(requestKey::matches) ?: continue
        val action = p.string("action") ?: continue
        val allowed = fields[action] ?: continue
        if (habits != (action == "reflection_add") || !seen.add(key)) continue
        val receipt = try {
            require(p.keys.all { it == "action" || it == "requestId" || it in allowed })
            draft.execute(key, action, p)
        } catch (_: IllegalArgumentException) {
            DotCloudReceipt(key, action, "rejected", code = "invalid")
        } catch (_: java.time.DateTimeException) {
            DotCloudReceipt(key, action, "rejected", code = "invalid")
        }
        receipts.add(receipt)
    }
    return DotBatch(draft.result(), receipts)
}

private class DotDraft(private val data: JsonObject, private val now: Long) {
    // Index in reverse so new entries come first, as on Windows, without repeatedly copying the list.
    private fun <T> List<T>.index(id: (T) -> String) = asReversed().associateByTo(linkedMapOf<String, T>(), id)
    private fun <T> Map<String, T>.rows() = values.toList().asReversed()
    private val today = Instant.ofEpochMilli(now).atZone(ZoneId.of(ZONE)).toLocalDate().toString()
    private val tasks by lazy { todoCodec.decodeFromJsonElement<TodoData>(data.getValue("todos")) }
    private val todos by lazy { tasks.todos.index(Todo::id) }
    private val parents by lazy { tasks.todos.filter { it.deletedAt == null }.mapNotNull(Todo::parentId).toSet() }
    private val events by lazy { tasks.completions.associateByTo(linkedMapOf<String, Completion>(), Completion::id) }
    private val topics by lazy { todoCodec.decodeFromJsonElement<ThoughtData>(data.getValue("thoughts")) }
    private val thoughts by lazy { topics.thoughts.index(Thought::id) }
    private val ideaKeys by lazy {
        topics.thoughts.asSequence().flatMap { it.ideas }.map { it.id }.filter { it.startsWith("dot:") }
            .map { it.substringAfter(':').substringBefore(':') }.toMutableSet()
    }
    private val journal by lazy { todoCodec.decodeFromJsonElement<JournalData>(data.getValue("journals")) }
    private val entries by lazy { journal.entries.index(JournalEntry::id) }
    private val changed = mutableSetOf<String>()

    // Input validation and conflict checks precede each mutation. A bad line never rolls back other lines.
    fun execute(key: String, action: String, p: JsonObject): DotCloudReceipt {
        fun conflict() = DotCloudReceipt(key, action, "rejected", code = "conflict")
        fun applied(id: String, ideaId: String? = null) = DotCloudReceipt(key, action, "applied", id, ideaId)
        when (action) {
            "todo_add" -> {
                val id = "dot-task:$key"
                if (id in todos) return conflict()
                val date = p.date(today)
                todos[id] = Todo(id, p.text("text", 1000), createdAt = now, reminder = p.reminder(date, null, now),
                    planScope = PlanScope.DAY, planTarget = date, hideable = true)
                changed.add("todos")
                return applied(id)
            }
            "todo_done", "todo_reschedule" -> {
                val id = p.text("id")
                val revision = requireNotNull((p["expected"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull)
                val expected = revision.toLong()
                require(expected in 0L until MAX_SAFE && revision == expected.toDouble())
                val task = todos[id] ?: return conflict()
                if (task.deletedAt != null || task.done || task.updatedAt != expected || task.effectiveTs() >= MAX_SAFE ||
                    task.parentId != null || id in parents || (task.reminder?.repeat?.kind ?: RepeatKind.NONE) != RepeatKind.NONE
                ) return conflict()
                val stamp = monotonicTs(now, task.effectiveTs())
                if (action == "todo_done") {
                    val eventId = "dot-completion:$key"
                    if (eventId in events) return conflict()
                    events[eventId] = Completion(eventId, id, task.text, now, ZONE, stamp)
                    todos[id] = task.copy(done = true, doneAt = stamp, updatedAt = stamp)
                } else {
                    val date = p.date()
                    todos[id] = task.copy(planScope = PlanScope.DAY, planTarget = date,
                        reminder = p.reminder(date, task, now), updatedAt = stamp)
                }
                changed.add("todos")
                return applied(id)
            }
            "thought_create", "thought_append" -> {
                val create = action == "thought_create"
                val id = if (create) "dot-topic:$key" else p.text("id")
                if (key in ideaKeys || create && id in thoughts) return conflict()
                val topic = if (create) Thought(id, p.text("title", 200), createdAt = now)
                    else thoughts[id]?.takeIf { it.deletedAt == null } ?: return conflict()
                val link = if ("todoId" in p) {
                    val task = todos[p.text("todoId")]?.takeIf { it.deletedAt == null } ?: return conflict()
                    ":" + encodeId(task.id)
                } else ""
                val idea = ThoughtIdea("dot:$key$link", p.text("content", 12_000), createdAt = now)
                thoughts[id] = topic.copy(ideas = listOf(idea) + topic.ideas)
                ideaKeys.add(key)
                changed.add("thoughts")
                return applied(id, idea.id)
            }
            "reflection_add" -> {
                val id = "dot:$key"
                if (id in entries) return conflict()
                val title = if ("title" in p) p.text("title", 200) else "Dot 反思"
                entries[id] = JournalEntry(id, p.date(today), title, p.text("content", 12_000), createdAt = now)
                changed.add("journals")
                return applied(id)
            }
            else -> error("Unknown Dot command")
        }
    }

    fun result(): JsonObject {
        if (changed.isEmpty()) return data
        return JsonObject(data + changed.associateWith { key ->
            val encoded = when (key) {
                "todos" -> splitTodos(tasks.copy(todos = todos.rows(), completions = events.values.toList()), false)
                "thoughts" -> todoCodec.encodeToJsonElement(topics.copy(thoughts = thoughts.rows()))
                "journals" -> todoCodec.encodeToJsonElement(journal.copy(entries = entries.rows()))
                else -> error("Unknown Dot projection")
            }
            preserveRemoteFields(encoded, data[key])
        })
    }
}
