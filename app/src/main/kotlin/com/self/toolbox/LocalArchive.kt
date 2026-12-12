package com.self.toolbox

import kotlinx.serialization.json.*
import java.io.*
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Portable business data only. No preferences, connection settings, Drive indexes or secrets. */
internal object LocalArchive {
    private const val TODO = "phone-todo-data"
    private const val READER = "plugins/reader"
    private const val MEALS = "$TODO/meals/meals.json"
    private const val PHOTOS = "$TODO/meals/images/"
    private const val SHELF = "$READER/shelf"
    private const val MANIFEST = "toolbox-backup-v1.sha256"
    private const val MAX_FILES = 20_000
    private const val MAX_BYTES = 8L * 1024 * 1024 * 1024
    private val documents = mapOf(
        "$TODO/data.json" to "todos", "$TODO/rewards.json" to "ledger",
        "$TODO/journals.json" to "entries", "$TODO/thoughts.json" to "thoughts", MEALS to "records",
    )
    private val fields = mapOf(
        "$TODO/data.json" to setOf("version", "categories", "inboxCollapsed", "todos", "completions",
            "habits", "memos", "memoLastTidiedAt", "plans", "stageFocus"),
        "$TODO/rewards.json" to setOf("version", "rules", "rewards", "ledger", "settledUsageDays"),
        "$TODO/journals.json" to setOf("version", "entries", "reflectionTopics", "reflectionReminderTime",
            "reflectionReminderUpdatedAt"),
        "$TODO/thoughts.json" to setOf("version", "thoughts"),
    )
    private val photo = Regex("[A-Za-z0-9_-]{1,180}\\.jpg")
    private val hash = Regex("[a-f0-9]{64}")
    private val shelfKeys = setOf("v", "device", "books", "revisions", "seen", "cached", "last", "archived",
        "removed", "sort", "font", "width", "spacing", "margin", "paper", "face")
    private val roots = listOf(TODO, READER)
    private const val PENDING = ".toolbox-install"
    private val temporary = Regex("""\.(?:staging|aborted)-[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}""")

    private fun limit(name: String): Int = when {
        name == MANIFEST -> 8 * 1024 * 1024
        name in documents || name == SHELF -> 32 * 1024 * 1024
        name.startsWith(PHOTOS) && photo.matches(name.removePrefix(PHOTOS)) -> 24 * 1024 * 1024
        name.startsWith("$READER/b-") && hash.matches(name.removePrefix("$READER/b-")) -> 25 * 1024 * 1024
        else -> error("备份包含不支持的路径")
    }

    private fun file(root: File, name: String): File {
        limit(name)
        val child = File(root, name)
        check(child.canonicalFile == File(root.canonicalFile, name)) { "备份文件路径异常" }
        return child
    }

    private fun copy(input: InputStream, output: OutputStream, name: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val max = limit(name)
        val buffer = ByteArray(64 * 1024)
        var size = 0
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            size += n
            check(size <= max) { "备份中的单个文件过大" }
            output.write(buffer, 0, n)
            digest.update(buffer, 0, n)
        }
        val sha = digest.digest().toHexString()
        check(size > 0) { "发现空文件，已停止迁移" }
        if (name.startsWith("$READER/b-") || name.startsWith(PHOTOS) && hash.matches(name.substringAfterLast('/').removeSuffix(".jpg"))) {
            check(name.endsWith("b-$sha") || name.endsWith("/$sha.jpg")) { "书籍或照片的内容摘要不匹配" }
        }
        return "$sha $size $name\n"
    }

    private class Snapshot(val docs: Map<String, ByteArray>, val attachments: Set<String>) {
        val names get() = docs.keys + attachments
    }

    private fun snapshot(root: File, newDevice: String? = null): Snapshot {
        check(!File(root, "$TODO/pending-commit.json").exists()) { "待办有未完成的写入，请先重新打开待办" }
        val docs = linkedMapOf<String, ByteArray>()
        val attachments = linkedSetOf<String>()
        for (name in documents.keys + SHELF) {
            val source = file(root, name)
            val previous = File(root, "$name.bak")
            if (!source.exists()) {
                check(!previous.exists()) { "主文件缺失，请先在原应用中恢复" }
                continue
            }
            check(source.isFile && source.length() in 1L..limit(name).toLong()) { "本机记录大小异常" }
            val doc = Json.parseToJsonElement(source.readBytes().decodeToString(throwOnInvalidSequence = true)).jsonObject
            if (name != SHELF) {
                check(doc.getValue("version").jsonPrimitive.int in 1..(if (name == "$TODO/data.json") 6 else 1))
                doc.getValue(documents.getValue(name)).jsonArray
            }
            val portable = when (name) {
                SHELF -> {
                    check(doc.getValue("v").jsonPrimitive.int == 1)
                    val books = doc.getValue("books").jsonObject
                    check(books.keys == doc.getValue("revisions").jsonObject.keys)
                    for ((id, entry) in books) {
                        check(hash.matches(id) && entry.jsonObject.getValue("id").jsonPrimitive.content == id)
                        val body = "$READER/b-$id"
                        val sourceFile = file(root, body)
                        check(sourceFile.isFile && sourceFile.length() in 1L..limit(body).toLong()) {
                            "有未下载或大小异常的书籍，请先在原应用打开并下载全部正文"
                        }
                        attachments += body
                    }
                    val clean = doc.filterKeys { it in shelfKeys }.toMutableMap()
                    clean["seen"] = JsonArray(emptyList())
                    clean["cached"] = JsonArray(books.keys.map { JsonPrimitive(it) })
                    if (newDevice != null) clean["device"] = JsonPrimitive(newDevice)
                    JsonObject(clean)
                }
                MEALS -> {
                    for (record in doc.getValue("records").jsonArray) {
                        val item = record.jsonObject
                        val image = item["localImageName"]?.jsonPrimitive?.content.orEmpty()
                        check(image.isEmpty() || photo.matches(image)) { "餐照文件名异常" }
                        if (item["deletedAt"] == null || item["deletedAt"] == JsonNull) {
                            check(image.isNotEmpty()) { "餐照记录中缺少照片" }
                            attachments += PHOTOS + image
                        }
                    }
                    JsonObject(doc.filterKeys { it == "version" || it == "records" })
                }
                else -> {
                    check(fields.getValue(name).containsAll(doc.keys)) { "记录中存在无法识别的字段，请先核对版本" }
                    doc
                }
            }
            if (newDevice == null) check(portable == doc) { "备份包含不应迁入的设置" }
            docs[name] = portable.toString().toByteArray()
        }
        check(docs.isNotEmpty()) { "本机没有可迁移的记录" }
        check(docs.size + attachments.size <= MAX_FILES) { "备份文件数量过多" }
        for (path in attachments.filter { it.startsWith(PHOTOS) }) {
            val image = file(root, path)
            check(image.isFile && image.length() in 4L..limit(path).toLong()) { "餐照缺失或大小异常，请先找回原图" }
            RandomAccessFile(image, "r").use {
                check(it.readUnsignedShort() == 0xffd8) { "餐照格式不正确" }
                it.seek(it.length() - 2)
                check(it.readUnsignedShort() == 0xffd9) { "餐照不完整" }
            }
        }
        return Snapshot(docs, attachments)
    }

    // Check the source before the document picker creates a visible, potentially empty ZIP.
    // Export still takes a fresh snapshot in case the user edits while the picker is open.
    fun checkExport(root: File) {
        snapshot(root, UUID.randomUUID().toString())
    }

    fun export(root: File, output: OutputStream): String {
        val newDevice = UUID.randomUUID().toString()
        val manifest = StringBuilder()
        var total = 0L
        ZipOutputStream(output.buffered()).use { zip ->
            val initial = snapshot(root, newDevice)
            for (name in initial.names) {
                val bytes = initial.docs[name]
                val source = file(root, name)
                check(bytes != null || source.isFile) {
                    if (name.startsWith(PHOTOS)) "餐照缺失，请先找回原图" else "有未下载的书籍，请先在原应用打开并下载全部正文"
                }
                total += bytes?.size?.toLong() ?: source.length()
                check(total <= MAX_BYTES) { "备份超过 8 GiB" }
                zip.putNextEntry(ZipEntry(name))
                manifest.append((bytes?.inputStream() ?: source.inputStream()).use { copy(it, zip, name) })
                zip.closeEntry()
            }
            val current = snapshot(root, newDevice)
            check(initial.names == current.names && initial.docs.all { (key, bytes) ->
                bytes.contentEquals(current.docs.getValue(key))
            }) { "导出期间有数据更新，请重试" }
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(manifest.toString().toByteArray())
            zip.closeEntry()
        }
        return manifest.toString()
    }

    /** A null stage is a verification pass on the provider's saved bytes. */
    fun read(input: InputStream, stage: File? = null): String {
        val names = mutableSetOf<String>()
        val manifest = StringBuilder()
        var total = 0L
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val name = zip.nextEntry?.name ?: error("备份不完整，缺少校验清单")
                if (name == MANIFEST) {
                    val data = ByteArrayOutputStream()
                    copy(zip, data, MANIFEST)
                    check(names.isNotEmpty() && manifest.toString() == data.toString("UTF-8") && zip.nextEntry == null) {
                        "备份内容与校验清单不匹配"
                    }
                    break
                }
                limit(name)
                check(names.size < MAX_FILES && names.add(name)) { "备份文件重复或过多" }
                val line = if (stage == null) {
                    copy(zip, object : OutputStream() {
                        override fun write(b: Int) {}
                        override fun write(b: ByteArray, off: Int, len: Int) {}
                    }, name)
                } else {
                    val target = file(stage, name)
                    target.parentFile!!.mkdirs()
                    check(target.createNewFile())
                    target.outputStream().use { out -> copy(zip, out, name).also { out.fd.sync() } }
                }
                total += line.substringAfter(' ').substringBefore(' ').toLong()
                check(total <= MAX_BYTES) { "备份超过 8 GiB" }
                manifest.append(line)
            }
        }
        if (stage != null) check(snapshot(stage).names == names) { "附件缺失或包含无关文件" }
        return manifest.toString()
    }

    private fun target(root: File, name: String) = File(root, name).also {
        check(it.canonicalFile == File(root.canonicalFile, name)) { "本机目录异常" }
    }

    fun checkEmpty(root: File) {
        for (name in roots) {
            val destination = target(root, name)
            check(!destination.exists() || destination.list()?.isEmpty() == true) { "本机已有业务数据，无法覆盖" }
        }
    }

    // The application calls recover before activating any plugins. A crash between directory
    // moves rolls back only directories bearing this transaction's marker.
    fun recover(root: File) {
        // Called on cold start before any picker or plugin can have a live staging directory.
        root.listFiles()?.filter { temporary.matches(it.name) && !Files.isSymbolicLink(it.toPath()) }
            ?.forEach { it.deleteRecursively() }
        rollback(root)
    }

    private fun rollback(root: File) {
        val pending = File(root, PENDING)
        if (!pending.isDirectory) return
        val id = File(pending, "id").readText()
        check(UUID.fromString(id).toString() == id)
        for (name in roots) {
            val destination = target(root, name)
            if (File(destination, ".$id").isFile) {
                Files.move(destination.toPath(), File(pending, name).toPath())
            }
        }
        val abandoned = File(root, ".aborted-$id")
        Files.move(pending.toPath(), abandoned.toPath())
        abandoned.deleteRecursively()
    }

    fun install(root: File, stage: File) {
        checkEmpty(root)
        val id = UUID.randomUUID().toString()
        val pending = File(root, PENDING)
        val names = roots.filter { File(stage, it).isDirectory }
        check(names.isNotEmpty())
        File(stage, "id").outputStream().use { it.write(id.toByteArray()); it.fd.sync() }
        for (name in names) check(File(stage, "$name/.$id").createNewFile())
        Files.move(stage.toPath(), pending.toPath())
        try {
            for (name in names) {
                val destination = target(root, name)
                destination.parentFile!!.mkdirs()
                if (destination.exists()) check(destination.isDirectory && destination.delete()) { "本机已有业务数据" }
                Files.move(File(pending, name).toPath(), destination.toPath())
            }
            Files.move(pending.toPath(), stage.toPath())
        } catch (error: Exception) {
            rollback(root)
            throw error
        }
        for (name in names) File(root, "$name/.$id").delete()
    }
}
