package com.self.toolbox

import com.self.toolbox.pluginapi.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal val wire = Json { encodeDefaults = true; ignoreUnknownKeys = true }
internal fun File.atomic(text: String) {
    parentFile!!.mkdirs()
    val tmp = File(parentFile, "$name.${UUID.randomUUID()}")
    try {
        tmp.outputStream().use { it.write(text.toByteArray()); it.fd.sync() }
        Files.move(tmp.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally { tmp.delete() }
}
@Serializable internal data class Version(val time: Long, val digest: String, val detail: String, val json: String)
@Serializable private data class Node(val v: Int, val scope: String, val epoch: String, val parents: List<String>, val data: JsonObject)
@Serializable private data class Checkpoint(
    val index: DriveIndex = DriveIndex(), val nodes: MutableMap<String, Node> = mutableMapOf(),
    var epoch: String = "", var fingerprint: String = "", var success: Long = 0,
    var retired: Set<String> = emptySet(),
)
internal val CloudScope.namespace get() = prefix ?: "Toolbox-v1-$id-"
internal class Replica(private val root: File, private val scope: CloudScope) {
    private val checkpoint = File(root, "${scope.id}.json")
    private val versions = File(root, "${scope.id}-versions.json")
    private fun state() = if (checkpoint.exists()) wire.decodeFromString<Checkpoint>(checkpoint.readText()) else Checkpoint()
    private fun history(): List<Version> {
        if (!versions.exists()) return emptyList()
        return wire.decodeFromString<List<Version>>(versions.readText()).onEach { verify(cloudHash(it.json.toByteArray()) == it.digest) }
    }
    fun status() = state().success to history().map { it.copy(json = "") }
    private fun backup(data: JsonObject, label: String = "") {
        val saved = history()
        val text = data.toString()
        val digest = cloudHash(text.toByteArray())
        if (saved.firstOrNull()?.digest == digest) return
        val version = Version(System.currentTimeMillis(), digest, label + scope.describe(data), text)
        versions.atomic(wire.encodeToString((listOf(version) + saved).take(20)))
        verify(history().first().digest == digest)
    }
    fun protect() = backup(scope.snapshot())
    private fun preserve(source: String, name: String, bytes: ByteArray): File {
        verify(name.matches(Regex("[br]-[a-f0-9]{64}")) && cloudHash(bytes) == name.drop(2))
        val target = File(root, "${scope.id}-backup/$source/$name")
        target.parentFile!!.mkdirs()
        if (!target.exists()) {
            val tmp = File(target.parentFile,UUID.randomUUID().toString())
            try {
                tmp.outputStream().use { it.write(bytes); it.fd.sync() }
                Files.move(tmp.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE)
            } finally { tmp.delete() }
        }
        verify(cloudHash(target.readBytes()) == name.drop(2))
        return target
    }
    fun run(drive: Drive, restore: String? = null, mode: ImportMode = ImportMode.AUTO, hidden: Boolean = false) {
        val state = state()
        val first = state.success == 0L
        val previous = restore?.let { key -> Json.parseToJsonElement(history().first { it.digest == key }.json).jsonObject }
        val include = mode == ImportMode.INCLUDE && scope.optionalImport
        val destination = drive.collection(scope.namespace, state.index)
        if (!first && previous == null && scope.id == "reader") destination.handoff?.let(scope::receive)
        val local = scope.snapshot()
        if (first || include || previous != null) backup(local)
        val staging = first || include || previous != null
        val staged = mutableMapOf<String,File>()
        val inventory = sortedMapOf<String,Long>()
        fun retain(source: String, name: String, bytes: ByteArray): File {
            destination.checkActive()
            return preserve(source,name,bytes).also { inventory["$source/$name"] = it.length() }
        }
        fun archiveSource(source: String, data: JsonObject) {
            require(source in setOf("local","github","webdav","merged","device"))
            val bytes = data.toString().toByteArray()
            retain(source,"r-" + cloudHash(bytes),bytes)
            if (source == "github" || source == "webdav") backup(data, if (source == "github") "旧 GitHub · " else "旧 WebDAV · ")
        }
        if (staging) archiveSource("local",local)
        if (first && hidden) {
            val old = drive.collection(scope.namespace,DriveIndex(),true)
            val keys = old.names().sorted()
            // Enabling a group did not guarantee a legacy upload. In particular,
            // v1 could finish an empty reader sync without creating any files.
            val legacy = File(root.parentFile, "${scope.id}.json")
            if (legacy.isFile) {
                val prior = wire.decodeFromString<Checkpoint>(legacy.readText())
                if (!keys.toSet().containsAll(prior.index.files.values) ||
                    (keys.isEmpty() && prior.success > 0 && scope.prefix == null))
                    throw MigrationIssue("旧隐藏区缺少已同步的文件，请核对原账号和旧资料后重试")
            }
            keys.forEach { staged[it] = retain("hidden",it,old.read(it)) }
        }
        val files = object : CloudFiles by destination {
            override fun names() = destination.names() + staged.keys
            override fun read(name: String): ByteArray = (staged[name]?.readBytes() ?: destination.read(name)).also {
                verify(cloudHash(it) == name.drop(2))
            }
            override fun put(name: String, bytes: ByteArray) {
                if (staging) staged[name] = retain("local",name,bytes) else destination.put(name,bytes)
            }
            override fun archive(source: String, data: JsonObject) = archiveSource(source,data)
            override fun protect(name: String, bytes: ByteArray) { retain("source",name,bytes) }
            override fun recover(name: String): ByteArray? {
                verify(name.matches(Regex("b-[a-f0-9]{64}")))
                return listOf("local","hidden","source").map { File(root, "${scope.id}-backup/$it/$name") }
                    .firstOrNull { it.isFile }?.readBytes()?.also { verify(cloudHash(it) == name.drop(2)) }
            }
            override val importMode = mode
        }
        val names = files.names().filter { it.startsWith("r-") }
        val parents = state.retired.toMutableSet()
        var epoch = ""
        if (scope.prefix == null) {
            for (key in names) {
                if (key in state.retired) continue
                val node = state.nodes.getOrPut(key) { wire.decodeFromString<Node>(files.read(key).decodeToString(throwOnInvalidSequence = true)) }
                verify(node.v == 1 && node.scope == scope.id && (node.epoch.isEmpty() || node.epoch.matches(Regex("[0-9]{12}-[a-f0-9]{32}"))))
                node.parents.forEach { verify(it.matches(Regex("r-[a-f0-9]{64}"))); parents.add(it) }
                epoch = maxOf(node.epoch, epoch)
            }
            state.nodes.keys.forEach { verify(it in names || it in parents) }
        }
        val heads = if (scope.prefix != null) emptyList() else names.filterNot { it in parents }
        val remote = heads.map { state.nodes.getValue(it) }.filter { it.epoch == epoch }.map { it.data }
        verify(scope.prefix != null || names.isEmpty() || remote.isNotEmpty())
        files.checkActive()
        val reset = !first && epoch > state.epoch
        val result = scope.reconcile(if (reset) remote.first() else local, remote, first, files, previous)
        // The reader also returns device-only seen/removed lists for apply().
        // Compare the same portable projection that snapshot() returns.
        val merged = if (scope.prefix == null) result else JsonObject(result.filterKeys { it == "books" || it == "revisions" })
        if (staging) {
            archiveSource("merged",merged)
            backup(merged)
            val text = wire.encodeToString(inventory.toMap())
            val manifest = File(root, "${scope.id}-backup/manifest-" + cloudHash(text.toByteArray()) + ".json")
            if (!manifest.exists()) manifest.atomic(text)
            verify(manifest.readText() == text)
            val namesToPublish = staged.keys.sorted()
            namesToPublish.forEach { files.checkActive(); destination.put(it,files.read(it)) }
        }
        val changed = merged != local
        if (changed && !first && previous == null) backup(local)
        if (previous != null) {
            val seq = (epoch.take(12).toLongOrNull() ?: 0) + 1
            epoch = seq.toString().padStart(12, '0') + "-" + UUID.randomUUID().toString().replace("-", "")
        }
        val dirty = first || include || cloudHash(local.toString().toByteArray()) != state.fingerprint
        if (scope.prefix == null && (previous != null || ((!reset || include) && dirty && result !in remote))) {
            val node = Node(1, scope.id, epoch, heads, result)
            val bytes = wire.encodeToString(node).toByteArray()
            val key = "r-" + cloudHash(bytes)
            destination.put(key, bytes)
            state.nodes[key] = node
            parents.addAll(heads)
        }
        state.nodes.keys.removeAll(parents)
        state.retired = parents
        files.checkActive()
        // Stage both projections before the first repository write. A partial materialization
        // keeps its verified Drive head and never advances this device's cursor.
        if (changed && scope.prefix == null) backup(result)
        files.checkActive()
        val saved = scope.apply(local, result, files::checkActive)
        verify(saved == scope.snapshot())
        files.checkActive()
        if (first || dirty || changed || previous != null) (scope.details(saved) + scope.attachmentDetails(saved,state.index.files)).forEach {
            drive.detail(state.index,it.path,it.key,it.title,it.content)
        }
        state.fingerprint = cloudHash(saved.toString().toByteArray())
        state.epoch = epoch
        state.success = System.currentTimeMillis()
        if (first || changed || dirty) backup(saved)
        files.checkActive()
        checkpoint.atomic(wire.encodeToString(state))
        scope.committed()
        if (!first && previous == null) {
            scope.exchange(files)
            checkpoint.atomic(wire.encodeToString(state))
        }
    }
}
