package com.self.toolbox

import com.self.toolbox.pluginapi.CloudFiles
import com.self.toolbox.pluginapi.cloudHash
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

private val recordName = Regex("r-[0-9a-f]{64}")
private val blobName = Regex("b-[0-9a-f]{64}")
private val imageData = Regex("""data:image/[a-zA-Z0-9.+-]+;base64,[a-zA-Z0-9+/]+={0,2}""")
private const val LOCAL = "toolbox-local-blob://"
private val imageOrRef = Regex(imageData.pattern + "|" + LOCAL + blobName.pattern)
private const val IMAGE = "\$image"
private const val PARTS = "\$parts"

private fun JsonObject.projection(scope: String): JsonObject = apply {
    verify(this["schema"] == JsonPrimitive(2) && this["scope"] == JsonPrimitive(scope))
    if (scope == "todos") verify(this["todos"] is JsonArray && "notes" !in this && "folders" !in this)
    else verify(scope == "notes" && this["notes"] is JsonArray && this["folders"] is JsonArray && "todos" !in this)
}

@Serializable
internal data class WorkspaceIndex(
    val files: DriveIndex = DriveIndex(),
    val parents: MutableMap<String, List<String>> = mutableMapOf(),
)

/** One immutable graph per account and per v2 scope. Only acknowledged pull heads may become
 * parents of a new publication. Concurrent heads unseen when editing remain live on Drive. */
internal class WorkspaceReplica(
    private val scope: String,
    private val dir: File,
    private val storage: WorkspaceStorage? = null,
) {
    init { require(scope in workspaceScopes) }
    private val checkpoint = File(dir, "index.json")
    private var lastPull: List<String>? = null

    private fun readIndex(): WorkspaceIndex =
        if (checkpoint.isFile) wire.decodeFromString<WorkspaceIndex>(checkpoint.readText()) else WorkspaceIndex()

    private fun read(files: CloudFiles, key: String): ByteArray {
        verify(key in files.names() && (recordName.matches(key) || blobName.matches(key)))
        val file = File(dir, key)
        if (file.isFile) {
            val cached = file.readBytes()
            if (cloudHash(cached) == key.substring(2)) return cached
        }
        val bytes = files.read(key)
        verify(cloudHash(bytes) == key.substring(2))
        file.atomic(bytes.decodeToString(throwOnInvalidSequence = true))
        return bytes
    }

    private fun node(data: JsonObject): List<String> {
        verify(data["version"] == JsonPrimitive(2) && data["scope"] == JsonPrimitive(scope))
        data.getValue("state").jsonObject.projection(scope)
        val parents = data.getValue("parents").jsonArray.map { it.jsonPrimitive.content }
        verify(parents.distinct().size == parents.size && parents.all(recordName::matches))
        return parents
    }

    private fun restoreImages(src: JsonElement, files: CloudFiles, refs: MutableMap<String, String>): JsonElement = when (src) {
        is JsonObject -> when (src.keys) {
            setOf(IMAGE) -> {
                val key = src.str(IMAGE)
                verify(blobName.matches(key))
                JsonPrimitive(refs[key] ?: run {
                    val bytes = read(files, key)
                    val value = bytes.decodeToString(throwOnInvalidSequence = true)
                    verify(imageData.matches(value))
                    val result = storage?.compactCloudImage(key, bytes, value) ?: value
                    if (result.startsWith(LOCAL)) refs[key] = result
                    result
                })
            }
            setOf(PARTS) -> JsonPrimitive(src.getValue(PARTS).jsonArray.joinToString("") { part ->
                if (part is JsonPrimitive && part.isString) part.content
                else {
                    verify(part is JsonObject && part.keys == setOf(IMAGE))
                    restoreImages(part, files, refs).jsonPrimitive.content
                }
            })
            else -> JsonObject(src.mapValues { restoreImages(it.value, files, refs) })
        }
        is JsonArray -> JsonArray(src.map { restoreImages(it, files, refs) })
        else -> src
    }

    private fun saveImages(src: JsonElement, files: CloudFiles, sent: MutableSet<String>): JsonElement = when (src) {
        is JsonObject -> {
            verify(src.keys != setOf(IMAGE) && src.keys != setOf(PARTS))
            JsonObject(src.mapValues { saveImages(it.value, files, sent) })
        }
        is JsonArray -> JsonArray(src.map { saveImages(it, files, sent) })
        is JsonPrimitive -> if (src.isString && (src.content.contains("data:image/") || src.content.contains(LOCAL))) {
            val str = src.content
            val pieces = mutableListOf<JsonElement>()
            var cursor = 0
            for (part in imageOrRef.findAll(str)) {
                if (part.range.first > cursor) pieces.add(JsonPrimitive(str.substring(cursor, part.range.first)))
                val value = part.value
                val key = if (value.startsWith(LOCAL)) {
                    val name = value.removePrefix(LOCAL)
                    if (sent.add(name)) files.put(name, checkNotNull(storage).readVerifiedBlobBytes(name))
                    name
                } else {
                    val bytes = value.toByteArray()
                    val name = "b-" + cloudHash(bytes)
                    if (sent.add(name)) files.put(name, bytes)
                    name
                }
                pieces.add(buildJsonObject { put(IMAGE, key) })
                cursor = part.range.last + 1
            }
            if (cursor < str.length) pieces.add(JsonPrimitive(str.substring(cursor)))
            pieces.singleOrNull() ?: buildJsonObject { put(PARTS, JsonArray(pieces)) }
        } else src
    }

    fun pull(open: (DriveIndex) -> CloudFiles): JsonArray {
        lastPull = null
        val index = readIndex()
        val files = open(index.files)
        val records = files.names().filter(recordName::matches).toSet()
        verify(records.containsAll(index.parents.keys))
        for (name in records - index.parents.keys) index.parents[name] = node(json(read(files, name)))
        val referenced = index.parents.values.flatten().toSet()
        verify(records.containsAll(referenced))
        val heads = (records - referenced).sorted()
        verify(heads.isNotEmpty() || records.isEmpty())
        // Share references across concurrent heads and history, never keep a library of data URIs.
        val refs = mutableMapOf<String, String>()
        val states = heads.map { key ->
            val doc = json(read(files, key))
            verify(index.parents[key] == node(doc))
            val value = doc.getValue("state")
            if (scope == "notes") restoreImages(value, files, refs) else value
        }
        files.checkActive()
        checkpoint.atomic(wire.encodeToString(index))
        lastPull = heads
        return JsonArray(states)
    }

    fun push(state: JsonObject, open: (DriveIndex) -> CloudFiles) {
        val parents = lastPull ?: throw DriveIssue("请先读取云端最新版本")
        val index = readIndex()
        val files = open(index.files)
        verify(files.names().containsAll(parents))
        val data = state.projection(scope)
        val body = if (scope == "notes") saveImages(data, files, mutableSetOf()) else data
        val record = buildJsonObject {
            put("version", 2)
            put("scope", scope)
            put("parents", JsonArray(parents.map(::JsonPrimitive)))
            put("state", body)
        }
        if (parents.size == 1 && json(read(files, parents.single()))["state"] == body) {
            lastPull = null
            return
        }
        val bytes = record.toString().toByteArray()
        val name = "r-" + cloudHash(bytes)
        files.put(name, bytes)
        files.checkActive()
        index.parents[name] = parents
        checkpoint.atomic(wire.encodeToString(index))
        lastPull = null
    }
}
