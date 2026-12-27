package com.self.toolbox

import com.self.toolbox.pluginapi.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.SortedMap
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
internal class DotInboxIssue(val failure: Exception) : Exception(failure)
internal fun Exception.stopsExportBatch() = this is LoginRequired || this is java.io.IOException ||
    (this is DriveIssue && serviceUnavailable)
@OptIn(ExperimentalSerializationApi::class)
@Serializable private data class Node(
    val v: Int, val scope: String, val epoch: String, val parents: List<String>, val data: JsonObject,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val dot: List<DotCloudReceipt> = emptyList(),
)
@Serializable private data class Checkpoint(
    val index: DriveIndex = DriveIndex(), val nodes: MutableMap<String, Node> = mutableMapOf(),
    var epoch: String = "", var fingerprint: String = "", var success: Long = 0,
    var retired: Set<String> = emptySet(),
    // null queues the entire current projection. After a partial export, only failed keys remain.
    var pendingDetails: Set<String>? = emptySet(),
    var dot: List<DotCloudReceipt> = emptyList(),
    // null means disabled. First enable publishes an empty acknowledgement file if needed.
    var dotPending: Boolean? = null,
    // Persist the previous grant's projection so upgrades also refresh clean replicas once.
    var dotDetailKeys: Set<String> = emptySet(),
)

internal fun DotCloudReceipt.line() = JsonObject(wire.encodeToJsonElement(this).jsonObject.toSortedMap()).toString()
private val requestKey = Regex("[a-zA-Z0-9_-]{8,64}")
internal fun DotCloudReceipt.valid() = requestId.matches(requestKey) && (status == "applied" || status == "rejected")
internal val receiptOrder = compareBy<DotCloudReceipt> { it.status != "applied" }.thenBy { it.line() }

/** Remember even retired and pre-restore requests. An old inbox line must never undo a restore. */
private fun Checkpoint.knownReceipts(): SortedMap<String, DotCloudReceipt> {
    val known = sortedMapOf<String, DotCloudReceipt>()
    fun include(receipt: DotCloudReceipt) {
        verify(receipt.valid())
        val old = known[receipt.requestId]
        if (old == null || (receipt != old && receiptOrder.compare(receipt, old) < 0)) known[receipt.requestId] = receipt
    }
    dot.forEach(::include)
    nodes.values.forEach { it.dot.forEach(::include) }
    return known
}

internal class Replica(private val root: File, private val scope: CloudScope) {
    private val dotKey = "dot.receipts.${scope.id}"
    private val checkpoint = File(root, "${scope.id}.json")
    private val versions = File(root, "${scope.id}-versions.json")
    private fun state() = if (checkpoint.exists()) wire.decodeFromString<Checkpoint>(checkpoint.readText()) else Checkpoint()
    private fun history(): List<Version> {
        if (!versions.exists()) return emptyList()
        return wire.decodeFromString<List<Version>>(versions.readText()).onEach { verify(cloudHash(it.json.toByteArray()) == it.digest) }
    }
    fun cursor() = state().index.cursor
    fun status(): ReplicaStatus {
        val state = state()
        val pending = state.pendingDetails?.isEmpty() != true || state.dotPending == true
        return ReplicaStatus(state.success, history().map { it.copy(json = "") }, pending)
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
    fun run(drive: Drive, restore: String? = null) {
        val state = state()
        val first = state.success == 0L
        val previous = restore?.let { key -> Json.parseToJsonElement(history().first { it.digest == key }.json).jsonObject }
        val destination = drive.collection("Toolbox-v1-${scope.id}-", state.index)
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
        for (key in names) {
            if (key in state.retired) continue
            val node = state.nodes.getOrPut(key) { wire.decodeFromString<Node>(files.read(key).decodeToString(throwOnInvalidSequence = true)) }
            verify(node.v == 1 && node.scope == scope.id && (node.epoch.isEmpty() || node.epoch.matches(Regex("[0-9]{12}-[a-f0-9]{32}"))))
            node.parents.forEach { verify(it.matches(Regex("r-[a-f0-9]{64}"))); parents.add(it) }
            epoch = maxOf(node.epoch, epoch)
        }
        state.nodes.keys.forEach { verify(it in names || it in parents) }
        val heads = names.filterNot { it in parents }
        val remote = heads.map { state.nodes.getValue(it) }.filter { it.epoch == epoch }.map { it.data }
        verify(names.isEmpty() || remote.isNotEmpty())
        files.checkActive()
        val reset = !first && epoch > state.epoch
        val merged = scope.reconcile(if (reset) remote.first() else local, remote, first, files, previous)
        val receipts = state.knownReceipts()
        val dotEnabled = scope.dotEnabled()
        var inboxIssue: DotInboxIssue? = null
        val batch = if (dotEnabled && !reset && previous == null) try {
            val text = drive.dotInbox(state.index)
            if (!scope.dotEnabled()) null else scope.receiveDot(merged, text, receipts.keys).also {
                verify(it.data == merged || it.receipts.isNotEmpty())
                verify(it.receipts.all { receipt -> receipt.valid() && receipt.requestId !in receipts })
                verify(it.receipts.distinctBy { receipt -> receipt.requestId }.size == it.receipts.size)
            }
        } catch (e: Exception) {
            if (e is CancellationException || e is LoginRequired) throw e
            // Keep the verified normal merge, including user edits, when only the inbox is unavailable.
            inboxIssue = DotInboxIssue(e)
            null
        } else null
        val result = batch?.data ?: merged
        val received = batch?.receipts.orEmpty()
        fun checkActive() {
            files.checkActive()
            if (received.isNotEmpty() && !scope.dotEnabled()) throw LocalEdit()
        }
        received.associateByTo(receipts) { it.requestId }
        val dot = receipts.values.toList()
        if (staging) {
            archiveSource("merged",result)
            backup(result)
            val text = wire.encodeToString(inventory.toMap())
            val manifest = File(root, "${scope.id}-backup/manifest-" + cloudHash(text.toByteArray()) + ".json")
            if (!manifest.exists()) manifest.atomic(text)
            verify(manifest.readText() == text)
            val namesToPublish = staged.keys.sorted()
            namesToPublish.forEach { files.checkActive(); destination.put(it,files.read(it)) }
        }
        val changed = result != local
        if (changed && !first && previous == null) backup(local)
        if (previous != null) {
            val seq = (epoch.take(12).toLongOrNull() ?: 0) + 1
            epoch = seq.toString().padStart(12, '0') + "-" + UUID.randomUUID().toString().replace("-", "")
        }
        val dirty = first || cloudHash(local.toString().toByteArray()) != state.fingerprint
        // Rejections also need a durable receipt, even when the projection did not change.
        if (previous != null || received.isNotEmpty() || (!reset && dirty && result !in remote)) {
            val node = Node(1, scope.id, epoch, heads, result, dot)
            val bytes = wire.encodeToString(node).toByteArray()
            val key = "r-" + cloudHash(bytes)
            checkActive()
            destination.put(key, bytes)
            state.nodes[key] = node
            parents.addAll(heads)
        }
        state.nodes.keys.removeAll(parents)
        state.retired = parents
        files.checkActive()
        // Stage both projections before the first repository write. A partial materialization
        // keeps its verified Drive head and never advances this device's cursor.
        if (changed && !staging) backup(result)
        checkActive()
        val saved = scope.apply(local, result, ::checkActive)
        if (saved != scope.snapshot()) throw LocalEdit()
        files.checkActive()
        val dotActive = dotEnabled && scope.dotEnabled()
        if (dirty || changed || previous != null) state.pendingDetails = null
        if (!dotActive) state.dotDetailKeys = emptySet()
        else state.pendingDetails = state.pendingDetails?.plus(scope.dotDetailKeys - state.dotDetailKeys)
        state.dotPending = if (dotActive) state.dotPending != false || state.dot != dot else null
        state.dot = dot
        state.fingerprint = cloudHash(saved.toString().toByteArray())
        state.epoch = epoch
        state.success = System.currentTimeMillis()
        if (first || changed || dirty) backup(saved)
        files.checkActive()
        checkpoint.atomic(wire.encodeToString(state))
        scope.afterSync()
        inboxIssue?.let { throw it }
    }

    /** Run only after the primary checkpoints are durable. A retry never reapplies business data. */
    fun exportDetails(drive: Drive, hasEdits: () -> Boolean = { false }) {
        val state = state()
        val pending = state.pendingDetails
        if (pending?.isEmpty() == true && state.dotPending != true) return
        val saved = scope.snapshot()
        if (cloudHash(saved.toString().toByteArray()) != state.fingerprint) throw LocalEdit()
        val historyVisible = scope.showHistoryDetail()
        val docs = buildList {
            if (state.dotPending == true) {
                val content = state.dot.joinToString("") { it.line() + "\n" }
                add(CloudDetail(listOf("Dot"), dotKey, "Toolbox Dot 回执-${scope.id}.txt", content))
            }
            if (pending?.isEmpty() != true) addAll(scope.details(saved).filter { pending == null || it.key in pending })
        }
        val remaining = docs.mapTo(mutableSetOf()) { it.key }
        verify(remaining.size == docs.size)
        var failure: Exception? = null
        for (doc in docs) {
            if (hasEdits() || scope.showHistoryDetail() != historyVisible) throw LocalEdit()
            try {
                val dotDetail = doc.key in scope.dotDetailKeys
                if (!scope.dotEnabled() && (doc.key == dotKey || dotDetail && scope.details(saved).none { it.key == doc.key })) {
                    state.dotPending = null
                    remaining.remove(doc.key)
                    continue
                }
                drive.detail(state.index, doc.path, doc.key, doc.title, doc.content)
                remaining.remove(doc.key)
                if (doc.key == dotKey) state.dotPending = false
                if (dotDetail && scope.dotEnabled()) state.dotDetailKeys += doc.key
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
        state.pendingDetails = remaining - dotKey
        if (!scope.dotEnabled()) state.dotDetailKeys = emptySet()
        checkpoint.atomic(wire.encodeToString(state))
        failure?.let { throw it }
    }
}
