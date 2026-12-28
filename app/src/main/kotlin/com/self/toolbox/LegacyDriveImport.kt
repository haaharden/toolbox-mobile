package com.self.toolbox

import com.self.toolbox.pluginapi.CloudFiles
import com.self.toolbox.pluginapi.cloudHash
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import kotlinx.serialization.json.*

internal val legacyScopes = setOf("todo", "habits", "meals", "articles", "symptoms", "diet", "focus")
private val epochPattern = Regex("[0-9]{12}-[a-f0-9]{32}")
private val oldHash = Regex("[0-9a-f]{64}")
private val oldRecord = Regex("r-[0-9a-f]{64}")
private val assetRef = Regex("""article-asset://([a-f0-9]{64})\.(jpg|jpeg|gif|png|webp)\b""")

/** Immutable v1 head snapshots only. Neither drive settings nor local workspace state is modified. */
internal class LegacyDriveImport(private val archive: File) {
    private val images = mutableMapOf<String, File>()

    private fun read(files: CloudFiles, scope: String, name: String): ByteArray {
        files.checkActive()
        verify(name.matches(Regex("[rb]-[0-9a-f]{64}")) && scope in legacyScopes)
        val dir = File(archive, scope).apply { mkdirs() }
        val file = File(dir, name)
        if (file.isFile) {
            val bytes = file.readBytes()
            if (cloudHash(bytes) == name.drop(2)) return bytes
        }
        val bytes = files.read(name)
        verify(cloudHash(bytes) == name.drop(2))
        val temp = Files.createTempFile(dir.toPath(), ".import-", ".tmp")
        try {
            temp.toFile().outputStream().use { out -> out.write(bytes); out.fd.sync() }
            Files.move(temp, file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally { Files.deleteIfExists(temp) }
        return bytes
    }

    private fun assets(scope: String, data: JsonObject, files: CloudFiles, names: Set<String>) {
        if (scope !in setOf("meals", "articles")) return
        val field = if (scope == "meals") "records" else "articles"
        val needed = mutableSetOf<String>()
        for (item in (data[field] as? JsonArray).orEmpty()) {
            val record = item as? JsonObject ?: continue
            if ((record["deletedAt"] ?: JsonNull) != JsonNull) continue
            if (scope == "meals") (record["hash"] as? JsonPrimitive)?.contentOrNull?.let(needed::add)
            else {
                (record["assets"] as? JsonArray)?.forEach { asset ->
                    (asset as? JsonPrimitive)?.contentOrNull?.substringBefore('.')?.let(needed::add)
                }
                for (key in listOf("contentMarkdown", "contentMarkdownZh")) {
                    val text = (record[key] as? JsonPrimitive)?.contentOrNull ?: continue
                    assetRef.findAll(text).forEach { needed.add(it.groupValues[1]) }
                }
            }
        }
        for (hash in needed) {
            if (!oldHash.matches(hash) || "b-$hash" !in names) continue // importer reports missing images
            read(files, scope, "b-$hash")
            images["$scope/$hash"] = File(archive, "$scope/b-$hash")
        }
    }

    fun documents(scopes: Set<String>, open: (String) -> CloudFiles): JsonObject = buildJsonObject {
        require(scopes.isNotEmpty() && legacyScopes.containsAll(scopes))
        images.clear()
        for (scope in scopes.sorted()) {
            val files = open(scope)
            val names = files.names()
            val records = names.filter(oldRecord::matches)
            val epochs = mutableMapOf<String, String>()
            val retired = mutableSetOf<String>()
            for (name in records) {
                val record = json(read(files, scope, name))
                verify(record["v"] == JsonPrimitive(1) && record["scope"] == JsonPrimitive(scope))
                val epoch = record.str("epoch")
                verify(epoch.isEmpty() || epochPattern.matches(epoch))
                epochs[name] = epoch
                for (value in record.getValue("parents").jsonArray) {
                    val key = value.jsonPrimitive.content
                    verify(oldRecord.matches(key) && key != name && key in names)
                    retired.add(key)
                }
            }
            val epoch = epochs.values.maxOrNull() ?: continue
            val heads = records.filter { it !in retired && epochs[it] == epoch }
            verify(heads.isNotEmpty())
            for (name in heads.sorted()) {
                val doc = json(read(files, scope, name))
                assets(scope, doc.getValue("data").jsonObject, files, names)
                put("Toolbox-v1-$scope-$name", doc)
            }
            files.checkActive()
        }
    }

    fun imageFiles() = images.toMap()
}
