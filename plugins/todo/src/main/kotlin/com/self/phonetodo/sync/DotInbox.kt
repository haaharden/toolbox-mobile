package com.self.phonetodo.sync

import com.self.phonetodo.core.computeMealInputDigest
import com.self.phonetodo.domain.MealEngine
import com.self.phonetodo.domain.ReminderCalculator
import com.self.phonetodo.domain.appendReading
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
private val readingFields = setOf("summary", "detail", "next", "links")
private val todoFields = mapOf(
    "todo_add" to setOf("text", "date", "time"),
    "todo_done" to setOf("id", "expected"),
    "todo_reschedule" to setOf("id", "expected", "date", "time"),
    "thought_create" to setOf("title", "content", "todoId"),
    "thought_append" to setOf("id", "content", "todoId"),
    "plan_create" to readingFields + "title",
    "plan_update" to readingFields + setOf("id", "expected"),
    "thought_update" to readingFields + setOf("id", "expected"),
    "reading_restore" to setOf("id", "kind", "expected", "revision"),
)
private val habitFields = mapOf(
    "reflection_add" to setOf("title", "content", "date"),
)
private val mealFields = mapOf(
    "meal_analysis" to setOf("id", "expected", "hash", "summary", "foods", "riskLevel", "siboNotes", "detailMarkdown"),
)
private val mealHash = Regex("[a-f0-9]{64}")
private val riskLevels = setOf("low", "medium", "high", "unknown")

private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun clean(value: String, limit: Int, allowEmpty: Boolean = false): String {
    require(value.length <= limit && '\u0000' !in value)
    return value.replace("\r\n", "\n").replace('\r', '\n')
        .trim { it.isWhitespace() || it == '\uFEFF' }.also { require(allowEmpty || it.isNotEmpty()) }
}
private fun JsonObject.text(key: String, limit: Int = 500) = clean(requireNotNull(string(key)), limit)
private fun JsonObject.optionalText(key: String, limit: Int): String =
    if (key !in this || string(key) == "") "" else text(key, limit)
private fun JsonObject.expected(maximum: Long = MAX_SAFE - 1): Long {
    val revision = requireNotNull((this["expected"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull)
    val expected = revision.toLong()
    require(expected in 0L..maximum && revision == expected.toDouble())
    return expected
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
    val draft = DotDraft(data, now)
    val receipts = consumeCommands(text, known, if (habits) habitFields else todoFields, draft::execute)
    return DotBatch(draft.result(), receipts)
}

private fun consumeCommands(
    text: String, known: Set<String>, fields: Map<String, Set<String>>,
    execute: (String, String, JsonObject) -> DotCloudReceipt,
): List<DotCloudReceipt> {
    val seen = known.toMutableSet()
    val receipts = mutableListOf<DotCloudReceipt>()
    for (raw in text.lineSequence()) {
        val line = raw.trim { it.isWhitespace() || it == '\uFEFF' }
        if (!line.startsWith('{')) continue
        val p = runCatching { todoCodec.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: continue
        val key = p.string("requestId")?.takeIf(requestKey::matches) ?: continue
        val action = p.string("action") ?: continue
        val allowed = fields[action] ?: continue
        if (!seen.add(key)) continue
        val receipt = try {
            require(p.keys.all { it == "action" || it == "requestId" || it in allowed })
            execute(key, action, p)
        } catch (_: IllegalArgumentException) {
            DotCloudReceipt(key, action, "rejected", code = "invalid")
        } catch (_: java.time.DateTimeException) {
            DotCloudReceipt(key, action, "rejected", code = "invalid")
        }
        receipts.add(receipt)
    }
    return receipts
}

private fun JsonObject.mealNotes(key: String, limit: Int) =
    if (key in this) clean(requireNotNull(string(key)), limit, allowEmpty = true) else ""

/** The reconciled projection has unique IDs and verified image hashes. Only patch analysis. */
internal fun applyMealDotInbox(data: JsonObject, text: String, known: Set<String>, now: Long): DotBatch {
    val rows by lazy {
        data.getValue("records").jsonArray.associateByTo(linkedMapOf<String, JsonElement>()) {
            it.jsonObject.getValue("id").jsonPrimitive.content
        }
    }
    val receipts = consumeCommands(text, known, mealFields) { key, action, p ->
        val id = requireNotNull(p.string("id"))
        require(MealEngine.sanitizeId(id) == id)
        val expected = p.expected(MAX_SAFE)
        val hash = requireNotNull(p.string("hash")?.takeIf(mealHash::matches))
        val summary = p.text("summary")
        val items = requireNotNull(p["foods"] as? JsonArray)
        require(items.size in 1..30)
        val foods = items.map { clean(requireNotNull((it as? JsonPrimitive)?.takeIf { it.isString }?.content), 100) }
        val risk = requireNotNull(p.string("riskLevel")?.takeIf { it in riskLevels })
        val notes = p.mealNotes("siboNotes", 1000)
        val detail = p.mealNotes("detailMarkdown", 4000)

        val row = rows[id]?.let { todoCodec.decodeFromJsonElement<Photo>(it) }
        if (row == null || row.deletedAt != null || row.fileStem.startsWith(MEAL_CARD_PREFIX) ||
            row.mealType != MealType.DINNER.key || row.analysis != null || row.updatedAt != expected || row.hash != hash
        ) {
            DotCloudReceipt(key, action, "rejected", code = "conflict")
        } else {
            val analysis = MealAnalysis(
                mealId = row.id, dateKey = row.dateKey, mealType = row.mealType, analyzedAt = now,
                summary = summary, foods = foods, riskLevel = risk, siboNotes = notes, detailMarkdown = detail,
                confirmed = false, inputVersion = computeMealInputDigest(hash, row.note),
            )
            rows[id] = JsonObject(rows.getValue(id).jsonObject + ("analysis" to todoCodec.encodeToJsonElement(analysis)))
            DotCloudReceipt(key, action, "applied", id)
        }
    }
    if (receipts.none { it.status == "applied" }) return DotBatch(data, receipts)
    return DotBatch(JsonObject(data + ("records" to JsonArray(rows.values.toList()))), receipts)
}

private class DotDraft(private val data: JsonObject, private val now: Long) {
    // Index in reverse so new entries come first, as on Windows, without repeatedly copying the list.
    private fun <T> List<T>.index(id: (T) -> String) = asReversed().associateByTo(linkedMapOf<String, T>(), id)
    private fun <T> Map<String, T>.rows() = values.toList().asReversed()
    private val today = Instant.ofEpochMilli(now).atZone(ZoneId.of(ZONE)).toLocalDate().toString()
    private val tasks by lazy { todoCodec.decodeFromJsonElement<TodoData>(data.getValue("todos")) }
    private val todos by lazy { tasks.todos.index(Todo::id) }
    private val plans by lazy { tasks.plans.index(Plan::id) }
    private val parents by lazy { tasks.todos.filter { it.deletedAt == null }.mapNotNull(Todo::parentId).toSet() }
    private val events by lazy { tasks.completions.associateByTo(linkedMapOf<String, Completion>(), Completion::id) }
    private val topics by lazy { todoCodec.decodeFromJsonElement<ThoughtData>(data.getValue("thoughts")) }
    private val thoughts by lazy { topics.thoughts.index(Thought::id) }
    private val readingKeys by lazy {
        (tasks.plans.asSequence().flatMap { it.readings } + topics.thoughts.asSequence().flatMap { it.readings })
            .map { it.id }.toMutableSet()
    }
    private val ideaKeys by lazy {
        topics.thoughts.asSequence().flatMap { it.ideas }.map { it.id }.filter { it.startsWith("dot:") }
            .map { it.substringAfter(':').substringBefore(':') }.toMutableSet()
    }
    private val journal by lazy { todoCodec.decodeFromJsonElement<JournalData>(data.getValue("journals")) }
    private val entries by lazy { journal.entries.index(JournalEntry::id) }
    private val changed = mutableSetOf<String>()

    private fun revision(p: JsonObject, key: String, readings: List<ReadingRevision>): ReadingRevision? {
        val links = if ("links" in p) {
            val refs = requireNotNull(p["links"] as? JsonArray)
            require(refs.size <= 30)
            val ids = refs.map { value ->
                clean(requireNotNull((value as? JsonPrimitive)?.takeIf { it.isString }?.content), 500)
            }
            require(ids.distinct().size == ids.size)
            if (ids.any { id -> todos[id]?.let { it.deletedAt == null } != true }) return null
            ids
        } else readings.latestReading()?.links.orEmpty()
        return ReadingRevision(key, now, p.text("summary", 1000),
            p.optionalText("detail", 12_000), p.optionalText("next", 1000), links)
    }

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
                val expected = p.expected()
                val task = todos[id] ?: return conflict()
                if (task.deletedAt != null || task.done || task.updatedAt != expected || task.effectiveTs() >= MAX_SAFE ||
                    task.parentId != null || id in parents || (task.reminder?.repeat?.kind ?: RepeatKind.NONE) != RepeatKind.NONE
                ) return conflict()
                val stamp = monotonicTs(now, task.effectiveTs())
                if (action == "todo_done") {
                    val eventId = "dot-completion:$key"
                    if (eventId in events) return conflict()
                    events[eventId] = Completion(eventId, id, task.text, now, ZONE, stamp)
                    changed.add("completions")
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
            "plan_create" -> {
                val id = "dot-plan:$key"
                if (key in readingKeys || id in plans) return conflict()
                val title = p.text("title", 200)
                val reading = revision(p, key, emptyList()) ?: return conflict()
                plans[id] = Plan(id, title, createdAt = now, stage = "now", planGroup = "personal",
                    readings = listOf(reading))
                readingKeys.add(key)
                changed.add("plans")
                return applied(id)
            }
            "plan_update", "thought_update", "reading_restore" -> {
                val kind = if (action == "reading_restore") p.string("kind") else action.substringBefore('_')
                require(kind == "plan" || kind == "thought")
                val id = p.text("id")
                val plan = if (kind == "plan") plans[id]?.takeIf { it.deletedAt == null } else null
                val thought = if (kind == "thought") thoughts[id]?.takeIf { it.deletedAt == null } else null
                if (key in readingKeys || (plan == null && thought == null)) return conflict()
                val expected = p.expected()
                if (expected != (plan?.readingVersion ?: thought?.readingVersion)) return conflict()
                val readings = plan?.readings ?: requireNotNull(thought).readings
                val draft = if (action == "reading_restore") ReadingRevision(key, now, "", restoreOf = p.text("revision"))
                    else revision(p, key, readings) ?: return conflict()
                val updated = readings.appendReading(expected, draft) ?: return conflict()
                if (plan != null) {
                    plans[id] = plan.copy(readings = updated)
                    changed.add("plans")
                } else {
                    thoughts[id] = requireNotNull(thought).copy(readings = updated)
                    changed.add("thoughts")
                }
                readingKeys.add(key)
                return applied(id)
            }
            "reflection_add" -> {
                val id = "dot:$key"
                if (id in entries) return conflict()
                val title = if ("title" in p) p.text("title", 200) else "Dot 反思"
                entries[id] = JournalEntry(id, p.date(today), title, p.text("content", 12_000), createdAt = now)
                changed.add("entries")
                return applied(id)
            }
            else -> error("Unknown Dot command")
        }
    }

    fun result(): JsonObject {
        if (changed.isEmpty()) return data
        // Plans share a file with tasks. Replace only the changed arrays, including their extension fields.
        val result = data.toMutableMap()
        for (field in changed) {
            val document = when (field) {
                "thoughts" -> "thoughts"
                "entries" -> "journals"
                else -> "todos"
            }
            val original = result.getValue(document).jsonObject
            val encoded = when (field) {
                "todos" -> todoCodec.encodeToJsonElement(todos.rows())
                "completions" -> todoCodec.encodeToJsonElement(events.values.toList())
                "plans" -> todoCodec.encodeToJsonElement(plans.rows())
                "thoughts" -> todoCodec.encodeToJsonElement(thoughts.rows())
                "entries" -> todoCodec.encodeToJsonElement(entries.rows())
                else -> error("Unknown Dot collection")
            }
            val rows = preserveRemoteFields(encoded, original[field], listOf(field))
            result[document] = JsonObject(original + (field to rows))
        }
        return JsonObject(result)
    }
}
