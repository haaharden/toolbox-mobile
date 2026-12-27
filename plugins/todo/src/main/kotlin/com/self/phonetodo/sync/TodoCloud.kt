package com.self.phonetodo.sync

import com.self.phonetodo.data.*
import com.self.phonetodo.domain.*
import com.self.phonetodo.model.*
import com.self.toolbox.pluginapi.CloudFiles
import com.self.toolbox.pluginapi.CloudScope
import com.self.toolbox.pluginapi.DotBatch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.*

internal fun splitTodos(data: TodoData, habits: Boolean): JsonObject {
    val portable = data.copy(inboxCollapsed = false, categories = data.categories.map { it.copy(collapsed = false) })
    return JsonObject(todoCodec.encodeToJsonElement(portable).jsonObject.filterKeys {
        if (habits) it == "version" || it == "habits" else it != "habits"
    })
}
internal fun mergeProjection(habits: Boolean, local: JsonObject, heads: List<JsonObject>, now: Long): JsonObject {
    fun <T> mergePart(key: String, serializer: KSerializer<T>, empty: T, merge: (T, T, Long) -> T): JsonObject {
        fun decode(doc: JsonObject) = decodeRemote(doc.getValue(key).jsonObject, serializer, empty)
        var data = decode(local)
        heads.forEachIndexed { idx, head ->
            val pruneAt = if (idx == heads.lastIndex) now else 0L
            data = merge(data, decode(head), pruneAt)
        }
        var encoded = todoCodec.encodeToJsonElement(serializer, data)
        for (doc in listOf(local) + heads) encoded = preserveRemoteFields(encoded, doc[key])
        return encoded.jsonObject
    }
    return buildJsonObject {
        val todos = mergePart("todos", TodoData.serializer(), TodoData(), SyncMerger::merge)
        put("todos", JsonObject(todos.filterKeys { if (habits) it in setOf("version", "habits") else it != "habits" }))
        if (habits) put("journals", mergePart("journals", JournalData.serializer(), JournalData(), JournalEngine::merge))
        else {
            put("thoughts", mergePart("thoughts", ThoughtData.serializer(), ThoughtData(), ThoughtEngine::merge))
            put("rewards", mergePart("rewards", RewardData.serializer(), RewardData(), RewardEngine::mergeForSync))
        }
    }
}

class TodoStores(val todoRepository: TodoRepository, val journalRepository: JournalRepository,
    val thoughtRepository: ThoughtRepository, val rewardRepository: RewardRepository)

class TodoCloud(
    stores: () -> TodoStores,
    private val habits: Boolean,
    private val dotEnabled: () -> Boolean = { false },
    private val historyVisible: () -> Boolean = { true },
) : CloudScope {
    override fun showHistoryDetail() = historyVisible()
    override fun dotEnabled() = historyVisible() && dotEnabled.invoke()
    override val dotDetailKeys = if (habits) emptySet() else setOf("todo.plans", "todo.ideas")
    override fun receiveDot(data: JsonObject, text: String, known: Set<String>) =
        if (dotEnabled()) applyDotInbox(data, habits, text, known, System.currentTimeMillis())
        else DotBatch(data, emptyList())
    private val plugin by lazy(stores)
    override val id = if (habits) "habits" else "todo"
    override val title = if (habits) "习惯与回顾" else "待办与规划"
    override fun snapshot() = buildJsonObject {
        put("todos", splitTodos(plugin.todoRepository.data.value, habits))
        if (habits) put("journals", todoCodec.encodeToJsonElement(plugin.journalRepository.data.value))
        else {
            put("thoughts", todoCodec.encodeToJsonElement(plugin.thoughtRepository.data.value))
            put("rewards", todoCodec.encodeToJsonElement(plugin.rewardRepository.data.value))
        }
    }
    override fun describe(data: JsonObject): String {
        fun count(key: String, name: String) = data.getValue(key).jsonObject.getValue(name).jsonArray.size
        return if (habits) "${count("todos", "habits")} 个习惯，${count("journals", "entries")} 篇日记"
            else "${count("todos", "todos")} 条待办，${count("todos", "plans")} 个规划，${count("rewards", "ledger")} 条流水"
    }
    override fun reconcile(local: JsonObject, heads: List<JsonObject>, first: Boolean, files: CloudFiles, restore: JsonObject?): JsonObject {
        for (head in heads) {
            val todo = head.getValue("todos").jsonObject
            require(if (habits) todo["habits"] is JsonArray else "habits" !in todo && todo["todos"] is JsonArray)
        }
        files.checkActive()
        return mergeProjection(habits, restore ?: local, if (restore != null) emptyList() else heads, System.currentTimeMillis())
    }
    override fun details(data: JsonObject): List<com.self.toolbox.pluginapi.CloudDetail> {
        fun canonical(v: JsonElement): String = when(v) {
            is JsonObject -> v.keys.sorted().joinToString(",","{","}") { JsonPrimitive(it).toString() + ":" + canonical(v.getValue(it)) }
            is JsonArray -> v.joinToString(",","[","]",transform=::canonical)
            else -> v.toString()
        }
        fun rows(key: String, field: String) = data.getValue(key).jsonObject.getValue(field).jsonArray.map { it.jsonObject }
            .filter { it["deletedAt"] == null || it["deletedAt"] == JsonNull }
        fun file(folder: String, key: String, title: String, entries: List<JsonObject>) = com.self.toolbox.pluginapi.CloudDetail(listOf(folder),key,"$title.txt",
            "仅含已同步的有效明细。旧记录可能缺少时区、撤销或历史，空缺不代表零。时间戳为 Unix 毫秒。\n" + entries.joinToString("\n",transform=::canonical) + "\n")
        if (!habits) return buildList {
            add(file("待办","todo.current","当前任务",rows("todos","todos")))
            add(file("待办","todo.events","逐次完成",rows("todos","completions")))
            if (historyVisible()) add(file("待办","todo.ideas","想法",rows("thoughts","thoughts").map { topic ->
                // The token covers all ideas, including the tombstones omitted from this human-readable file.
                val version = todoCodec.decodeFromJsonElement<Thought>(topic).readingVersion
                val ideas = topic["ideas"]?.jsonArray.orEmpty().filter { (it.jsonObject["deletedAt"] ?: JsonNull) == JsonNull }
                JsonObject(topic + ("ideas" to JsonArray(ideas)) + ("readingVersion" to JsonPrimitive(version)))
            }))
            add(file("待办","todo.points","积分流水",rows("rewards","ledger")))
            if (dotEnabled()) add(file("待办","todo.plans","规划",rows("todos","plans").map { plan ->
                val version = todoCodec.decodeFromJsonElement<Plan>(plan).readingVersion
                JsonObject(plan + ("readingVersion" to JsonPrimitive(version)))
            }))
        }
        val items = rows("todos","habits")
        val days = items.flatMap { h ->
            val done = h.getValue("completedDates").jsonArray.map { it.jsonPrimitive.content }.toSet()
            val stamps = h.getValue("checkUpdatedAt").jsonObject
            (done + stamps.keys).sorted().map { day -> buildJsonObject {
                put("id",h.getValue("id")); put("name",h.getValue("name")); put("day",day)
                put("done",day in done); put("updatedAt",stamps[day] ?: JsonNull)
            } }
        }
        return listOf(file("习惯","habit.current","习惯清单",items),file("习惯","habit.days","逐日打卡",days),
            file("反思","journal.entries","日记原文",rows("journals","entries")),file("反思","journal.topics","反思主题",rows("journals","reflectionTopics")))
    }
    override fun apply(before: JsonObject, result: JsonObject, checkActive: () -> Unit): JsonObject = with(plugin) {
        val todos = todoRepository.data.value
        val journal = journalRepository.data.value
        val thoughts = thoughtRepository.data.value
        val rewards = rewardRepository.data.value
        check(before == snapshot())
        val incoming = todoCodec.decodeFromJsonElement<TodoData>(result.getValue("todos"))
        val folded = todos.categories.associate { it.id to it.collapsed }
        val next = if (habits) todos.copy(habits = incoming.habits) else incoming.copy(habits = todos.habits,
            inboxCollapsed = todos.inboxCollapsed, categories = incoming.categories.map { it.copy(collapsed = folded[it.id] ?: false) })
        if (habits) {
            val value = todoCodec.decodeFromJsonElement<JournalData>(result.getValue("journals"))
            checkActive()
            todoRepository.driveReplace(todos, next)
            journalRepository.driveReplace(journal, value)
            buildJsonObject { put("todos", splitTodos(next, true)); put("journals", todoCodec.encodeToJsonElement(value)) }
        } else {
            val messages = todoCodec.decodeFromJsonElement<ThoughtData>(result.getValue("thoughts"))
            val balance = todoCodec.decodeFromJsonElement<RewardData>(result.getValue("rewards"))
            checkActive()
            todoRepository.driveReplace(todos, next)
            thoughtRepository.driveReplace(thoughts, messages)
            rewardRepository.driveReplace(rewards, balance)
            buildJsonObject {
                put("todos", splitTodos(next, false)); put("thoughts", todoCodec.encodeToJsonElement(messages)); put("rewards", todoCodec.encodeToJsonElement(balance))
            }
        }
    }
}
