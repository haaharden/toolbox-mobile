package com.self.reader

import com.self.toolbox.pluginapi.*
import kotlinx.serialization.json.*
import java.util.UUID
import org.json.JSONObject

private fun JsonObject.value(key: String) = getValue(key).jsonPrimitive.content
private fun ReaderStorage.shelf(): JsonObject {
    val saved = read("shelf") as? String ?: return buildJsonObject {
        put("v", 1); put("device", UUID.randomUUID().toString()); put("font", 19); put("width", 36)
        putJsonObject("books") {}; putJsonObject("revisions") {}; putJsonArray("seen") {}; putJsonArray("cached") {}
    }
    return Json.parseToJsonElement(decode(saved).decodeToString(throwOnInvalidSequence = true)).jsonObject.also {
        require(it.getValue("v").jsonPrimitive.int == 1)
    }
}
private fun JsonObject.removed() = get("removed")?.jsonArray.orEmpty().map { it.jsonPrimitive.content }.toSet()
internal fun ReaderStorage.openShelf(): Any = synchronized(this) {
    deletion.recover(shelf().removed())
    read("shelf")
}
internal fun JsonObject.project() = JsonObject(filterKeys { it == "books" || it == "revisions" })
internal fun validateBackupShelf(raw: String) {
    val doc = Json.parseToJsonElement(raw).jsonObject
    val books = doc.getValue("books").jsonObject
    val revisions = doc.getValue("revisions").jsonObject
    val validated = Shelf(buildJsonObject { putJsonObject("books") {}; putJsonObject("revisions") {} })
    for ((id, book) in books) {
        val digest = revisions.getValue(id).jsonPrimitive.content
        require(digest.matches(Regex("[0-9a-f]{64}")) && book.jsonObject.value("id") == id)
        book.jsonObject.getValue("stamp").jsonPrimitive.long
        validated.accept(book.jsonObject, digest)
    }
}

private class Shelf(doc: JsonObject) {
    val books = doc.getValue("books").jsonObject.toMutableMap()
    val revisions = doc.getValue("revisions").jsonObject.toMutableMap()
    fun accept(book: JsonObject, hash: String) {
        val id = book.value("id")
        require(book.getValue("v").jsonPrimitive.int == 1 && id.matches(Regex("[0-9a-f]{64}")))
        require(book.value("kind") in listOf("epub", "txt", "article", "md"))
        for (key in listOf("title", "source", "device")) require(book.getValue(key).jsonPrimitive.isString)
        book["tags"]?.jsonArray?.let { tags -> require(tags.size <= 12 && tags.all { it.jsonPrimitive.isString && it.jsonPrimitive.content.length <= 32 }) }
        book["category"]?.let { require(it.jsonPrimitive.content in listOf("书籍","小说","文章")) }
        book["documentId"]?.let { require(it.jsonPrimitive.content.matches(Regex("[a-zA-Z0-9_-]{1,96}"))) }
        book["edition"]?.let { require(it.jsonPrimitive.long in 1..9007199254740991L) }
        val position = book.getValue("position")
        if (position != JsonNull) {
            for (k in listOf("spine", "anchor")) require(position.jsonObject.getValue(k).jsonPrimitive.isString)
            for (k in listOf("paragraph", "offset")) require(position.jsonObject.getValue(k).jsonPrimitive.int >= 0)
        }
        val old = books[id]?.jsonObject
        val winner = compareBy<JsonObject>({ it.getValue("stamp").jsonPrimitive.long }, { it.value("device") })
        val cmp = if (old == null) 1 else winner.compare(book, old)
        if (cmp > 0 || (cmp == 0 && hash > revisions.getValue(id).jsonPrimitive.content)) {
            books[id] = book
            revisions[id] = JsonPrimitive(hash)
        }
    }
    fun data() = buildJsonObject { put("books", JsonObject(books)); put("revisions", JsonObject(revisions)) }
}
internal fun ReaderStorage.saveShelf(encoded: String, change: JSONObject?): Boolean = synchronized(this) {
    val incoming = Json.parseToJsonElement(decode(encoded).decodeToString()).jsonObject
    val disk = shelf()
    val current = Shelf(disk)
    val updated = Shelf(incoming)
    val before = change?.let { Json.parseToJsonElement(it.toString()).jsonObject.getValue("before").jsonArray.map { v -> v.jsonPrimitive.content }.toSet() }
    check((before ?: incoming.removed()) == disk.removed()) { "书架已更新，请同步后重试" }
    val remove = change?.optString("remove")?.takeIf { it.isNotEmpty() }
    if (remove != null) check(remove in incoming.removed() && remove !in updated.books && remove in current.books &&
        current.revisions.getValue(remove).jsonPrimitive.content == change.getString("revision")) { "书架已更新，请同步后重试" }
    current.books.forEach { (key, book) -> if (key != remove) updated.accept(book.jsonObject, current.revisions.getValue(key).jsonPrimitive.content) }
    val portable = updated.data()
    val save = { write("shelf", encode(JsonObject(incoming + portable).toString().toByteArray())) }
    if (remove != null) deletion.remove(remove, disk.removed(), save) else save()
    portable != disk.project() || incoming.removed() != disk.removed()
}
internal class ReaderCloud(private val storage: ReaderStorage) : CloudScope {
    override val id = "reader"
    override val title = "阅读"
    override val prefix = "ToolboxReader-v1-"
    override fun attachmentDetails(data: JsonObject, files: Map<String,String>) = data.getValue("books").jsonObject.map { (hash, value) ->
        val book = value.jsonObject
        val category = book["category"]?.jsonPrimitive?.content ?: if (book.value("kind") == "article") "文章" else "书籍"
        val code = listOf("书籍","小说","文章").indexOf(category)
        require(code >= 0)
        val file = requireNotNull(files.filterValues { it == "b-$hash" }.keys.minOrNull())
        val content = listOf(book.value("title"), "版本 " + (book["edition"]?.jsonPrimitive?.content ?: "1"), book.value("source"),
            "https://drive.google.com/file/d/$file/view").joinToString("\n")
        CloudDetail(listOf("阅读",category),"reader.$code.$hash","来源 " + hash.take(12) + ".txt",content)
    }
    override fun receive(api: Handoff) {
        if (storage.inboxOwner != api.owner || api.owner.isEmpty()) return
        val id = api.sheet("reader.inbox", "阅读收件")
        val docs = deliveries(api.readRows(id))
        synchronized(storage) {
            if (storage.inboxOwner != api.owner) return
            storage.inboxId = id
            val disk = storage.shelf()
            val shelf = Shelf(disk)
            val cached = disk.getValue("cached").jsonArray.toMutableSet()
            for (doc in docs) {
                val bytes = doc.text.toByteArray()
                require(bytes.size <= 24*1024*1024)
                val hash = cloudHash(bytes)
                if (hash in disk.removed() || hash in shelf.books) continue
                val prev = shelf.books.values.map { it.jsonObject }.filter { (it["documentId"]?.jsonPrimitive?.content ?: it.value("id")) == doc.documentId }
                    .maxByOrNull { it["edition"]?.jsonPrimitive?.long ?: 1L }
                val previousEdition = prev?.let { it["edition"]?.jsonPrimitive?.long ?: 1L }
                if (previousEdition != null && previousEdition > doc.edition) continue
                require(previousEdition != doc.edition) { "同版正文冲突" }
                val entry = buildJsonObject {
                    put("v",1); put("id",hash); put("kind","md"); put("device",disk.value("device"))
                    put("documentId",doc.documentId); put("edition",doc.edition); put("category",doc.category)
                    put("title",doc.title); put("source",doc.source); put("stamp",System.currentTimeMillis())
                    put("position",prev?.get("position") ?: JsonNull); put("relocated",prev != null && prev["position"] != JsonNull)
                }
                storage.write("b-$hash",encode(bytes))
                check(cloudHash(decode(storage.read("b-$hash") as String)) == hash)
                shelf.accept(entry,cloudHash(entry.toString().toByteArray()))
                cached.add(JsonPrimitive(hash))
            }
            if (shelf.data() != disk.project()) storage.write("shelf",encode(JsonObject(disk + shelf.data() + ("cached" to JsonArray(cached.toList()))).toString().toByteArray()))
        }
    }
    override fun snapshot() = storage.shelf().project()
    override fun describe(data: JsonObject) = "${data.getValue("books").jsonObject.size} 本书与阅读位置"
    override fun reconcile(local: JsonObject, heads: List<JsonObject>, first: Boolean, files: CloudFiles, restore: JsonObject?): JsonObject {
        val shelf = Shelf(local)
        val names = files.names()
        val disk = storage.shelf()
        if (first || restore != null) files.archive("device",JsonObject(disk.filterKeys { it in setOf("removed","cached","seen") }))
        val seen = if (first) emptySet() else disk.getValue("seen").jsonArray.map { it.jsonPrimitive.content }.toSet()
        for (name in names) if (name.startsWith("r-") && name !in seen) {
            val book = Json.parseToJsonElement(files.read(name).decodeToString(throwOnInvalidSequence = true)).jsonObject
            shelf.accept(book, name.drop(2))
        }
        if (restore != null) Shelf(restore).books.forEach { (key, entry) ->
            val stamp = maxOf(System.currentTimeMillis(), (shelf.books[key]?.jsonObject?.value("stamp")?.toLong() ?: 0) + 1)
            val next = JsonObject(entry.jsonObject + ("stamp" to JsonPrimitive(stamp)) + ("device" to JsonPrimitive(UUID.randomUUID().toString())))
            shelf.accept(next, cloudHash(next.toString().toByteArray()))
        }
        for (id in disk.removed()) {
            shelf.books.remove(id)
            shelf.revisions.remove(id)
        }
        fun publish(id: String, key: String, bytes: ByteArray) {
            check(id !in storage.shelf().removed()) { "书架已更新，请重试" }
            files.put(key, bytes)
        }
        for ((id, book) in shelf.books) {
            val body = "b-$id"
            if (body !in names) {
                val bytes = (storage.read(body) as? String)?.let(::decode) ?: files.recover(body)
                    ?: throw CloudIssue("书架缺少正文（${id.take(12)}），请在保有原书的设备上同步或重新导入原书")
                publish(id, body, bytes)
            }
            else if (restore != null || first && id in local.getValue("books").jsonObject) files.protect(body, files.read(body))
            if ("r-" + shelf.revisions.getValue(id).jsonPrimitive.content !in names) {
                val raw = book.toString().toByteArray()
                val rev = cloudHash(raw)
                publish(id, "r-$rev", raw)
                shelf.revisions[id] = JsonPrimitive(rev)
            }
        }
        return JsonObject(shelf.data() + disk.filterKeys { it == "removed" } + ("seen" to JsonArray((names.filter { it.startsWith("r-") } + shelf.revisions.values.map { "r-" + it.jsonPrimitive.content }).distinct().map(::JsonPrimitive))))
    }
    override fun apply(before: JsonObject, result: JsonObject, checkActive: () -> Unit): JsonObject = synchronized(storage) {
        val current = storage.shelf()
        check(current.project() == before && current.removed() == result.removed())
        val updated = JsonObject(current + result + ("synced" to JsonPrimitive(System.currentTimeMillis())))
        checkActive()
        storage.write("shelf", encode(updated.toString().toByteArray()))
        updated.project()
    }
}
