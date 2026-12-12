package com.self.toolbox

import com.self.toolbox.pluginapi.*
import kotlinx.coroutines.CancellationException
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
internal data class ReplicaStatus(val success: Long = 0L, val history: List<Version> = emptyList(), val detailsPending: Boolean = false)
internal class LocalEdit : Exception()
internal fun Exception.stopsExportBatch() = this is LoginRequired || this is java.io.IOException ||
    (this is DriveIssue && serviceUnavailable)
@Serializable private data class Node(val v: Int, val scope: String, val epoch: String, val parents: List<String>, val data: JsonObject)
@Serializable private data class Checkpoint(
    val index: DriveIndex = DriveIndex(), val nodes: MutableMap<String, Node> = mutableMapOf(),
    var epoch: String = "", var fingerprint: String = "", var success: Long = 0,
    var retired: Set<String> = emptySet(),
    // null queues the entire current projection. After a partial export, only failed keys remain.
    var pendingDetails: Set<String>? = emptySet(),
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
    fun status(): ReplicaStatus {
        val state = state()
        return ReplicaStatus(state.success, history().map { it.copy(json = "") }, state.pendingDetails?.isEmpty() != true)
    }
    private fun backup(data: JsonObject) {
        val saved = history()
        val text = data.toString()
        val digest = cloudHash(text.toByteArray())
        if (saved.firstOrNull()?.digest == digest) return
        val version = Version(System.currentTimeMillis(), digest, scope.describe(data), text)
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
    /** Return any optional handoff warning separately from a failed primary sync. */
    fun run(drive: Drive, restore: String? = null): String? {
        val state = state()
        val first = state.success == 0L
        val previous = restore?.let { key -> Json.parseToJsonElement(history().first { it.digest == key }.json).jsonObject }
        val destination = drive.collection(scope.namespace, state.index)
        var handoffWarning: String? = null
        fun handoff(action: () -> Unit) {
            try {
                action()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                destination.checkActive()
                handoffWarning = when {
                    e is CloudIssue -> e.hint
                    scope.id == "reader" -> "阅读收件未完成，请检查收件表内容和授权。"
                    else -> "交接未完成，请检查表格和授权。"
                }
            }
        }
        if (!first && previous == null && scope.id == "reader") handoff { destination.handoff?.let(scope::receive) }
        val local = scope.snapshot()
        val staging = first || previous != null
        if (staging) backup(local)
        val staged = mutableMapOf<String,File>()
        val inventory = sortedMapOf<String,Long>()
        fun retain(source: String, name: String, bytes: ByteArray): File {
            destination.checkActive()
            return preserve(source,name,bytes).also { inventory["$source/$name"] = it.length() }
        }
        fun archiveSource(source: String, data: JsonObject) {
            require(source in setOf("local","merged","device"))
            val bytes = data.toString().toByteArray()
            retain(source,"r-" + cloudHash(bytes),bytes)
        }
        if (staging) archiveSource("local",local)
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
                return listOf("local","source").map { File(root, "${scope.id}-backup/$it/$name") }
                    .firstOrNull { it.isFile }?.readBytes()?.also { verify(cloudHash(it) == name.drop(2)) }
            }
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
        val dirty = first || cloudHash(local.toString().toByteArray()) != state.fingerprint
        if (scope.prefix == null && (previous != null || (!reset && dirty && result !in remote))) {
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
        if (saved != scope.snapshot()) throw LocalEdit()
        files.checkActive()
        if (dirty || changed || previous != null) state.pendingDetails = null
        state.fingerprint = cloudHash(saved.toString().toByteArray())
        state.epoch = epoch
        state.success = System.currentTimeMillis()
        if (first || changed || dirty) backup(saved)
        files.checkActive()
        checkpoint.atomic(wire.encodeToString(state))
        if (!first && previous == null) handoff {
            val pins = state.index.pins.toMap()
            scope.exchange(files)
            files.checkActive()
            if (pins != state.index.pins) checkpoint.atomic(wire.encodeToString(state))
        }
        return handoffWarning
    }

    /** Run only after the primary checkpoints are durable. A retry never reapplies business data. */
    fun exportDetails(drive: Drive, hasEdits: () -> Boolean = { false }) {
        val state = state()
        val pending = state.pendingDetails
        if (pending?.isEmpty() == true) return
        val saved = scope.snapshot()
        if (cloudHash(saved.toString().toByteArray()) != state.fingerprint) throw LocalEdit()
        val docs = (scope.details(saved) + scope.attachmentDetails(saved, state.index.files))
            .filter { pending == null || it.key in pending }
        val remaining = docs.mapTo(mutableSetOf()) { it.key }
        verify(remaining.size == docs.size)
        var failure: Exception? = null
        for (doc in docs) {
            if (hasEdits()) throw LocalEdit()
            try {
                drive.detail(state.index, doc.path, doc.key, doc.title, doc.content)
                remaining.remove(doc.key)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // A conflict affects one file. Connection and authorization failures affect the whole batch.
                if (e.stopsExportBatch()) {
                    failure = e
                    break
                }
                if (failure == null || e is DriveIssue && e.retryable) failure = e
            }
        }
        state.pendingDetails = remaining
        checkpoint.atomic(wire.encodeToString(state))
        failure?.let { throw it }
    }
}
