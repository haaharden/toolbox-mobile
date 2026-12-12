package com.self.phonetodo.sync

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.*

internal val todoCodec = Json { encodeDefaults = true; ignoreUnknownKeys = true }
private val timestampedCollections = setOf("todos", "habits", "memos", "plans", "thoughts", "entries", "reflectionTopics", "rules", "rewards", "ledger")

@OptIn(ExperimentalSerializationApi::class)
private fun checkKnownTypes(value: JsonElement, schema: SerialDescriptor) {
    if (value == JsonNull) {
        require(schema.isNullable)
        return
    }
    when (schema.kind) {
        PrimitiveKind.STRING, PrimitiveKind.CHAR, SerialKind.ENUM -> require(value.jsonPrimitive.isString)
        is PrimitiveKind -> require(!value.jsonPrimitive.isString)
        StructureKind.CLASS, StructureKind.OBJECT -> value.jsonObject.forEach { (name, child) ->
            val index = schema.getElementIndex(name)
            if (index >= 0) checkKnownTypes(child, schema.getElementDescriptor(index))
        }
        StructureKind.LIST -> value.jsonArray.forEach { checkKnownTypes(it, schema.getElementDescriptor(0)) }
        StructureKind.MAP -> value.jsonObject.values.forEach { checkKnownTypes(it, schema.getElementDescriptor(1)) }
        else -> error("Unsupported cloud schema ${schema.kind}")
    }
}

internal fun <T> decodeRemote(raw: JsonObject, serializer: KSerializer<T>, empty: T): T {
    checkKnownTypes(raw, serializer.descriptor)
    val maxVersion = todoCodec.encodeToJsonElement(serializer, empty).jsonObject.getValue("version").jsonPrimitive.intOrNull!!
    raw["version"]?.let {
        val version = it.jsonPrimitive
        require(!version.isString && (version.intOrNull ?: 0) in 1..maxVersion) { "Unsupported document version" }
    }
    // Older writers can omit createdAt. Never assign the current time during a cloud read.
    val normalized = raw.mapValues { (key, value) ->
        if (key !in timestampedCollections || value !is JsonArray) return@mapValues value
        JsonArray(value.map { entry ->
            if (entry is JsonObject && "createdAt" !in entry) JsonObject(entry + ("createdAt" to JsonPrimitive(0)))
            else entry
        })
    }
    return todoCodec.decodeFromJsonElement(serializer, JsonObject(normalized))
}

internal fun preserveRemoteFields(
    encoded: JsonElement,
    remote: JsonElement?,
    path: List<String> = emptyList(),
): JsonElement = when (encoded) {
    is JsonObject -> {
        val fields = (remote as? JsonObject).orEmpty()
        val orderedRecord = path.size == 2 && path[1] == "[]" && path[0] in setOf("todos", "habits", "plans")
        val original = if (orderedRecord && "sortOrder" !in encoded) fields - "sortOrder" else fields
        JsonObject(original + encoded.mapValues { (key, value) ->
            when {
                path == listOf("habits", "[]") && key == "checkUpdatedAt" -> value
                path.isEmpty() && key == "inboxCollapsed" -> original[key] ?: JsonPrimitive(false)
                path == listOf("categories", "[]") && key == "collapsed" -> original[key] ?: JsonPrimitive(false)
                else -> preserveRemoteFields(value, original[key], path + key)
            }
        })
    }
    is JsonArray -> {
        val byId = (remote as? JsonArray).orEmpty().filterIsInstance<JsonObject>().associateBy { it["id"] }
        JsonArray(encoded.map { item ->
            if (item is JsonObject) preserveRemoteFields(item, byId[item["id"]], path + "[]") else item
        })
    }
    else -> encoded
}
