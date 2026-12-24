package com.self.toolbox

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class RestorePoint(
    val id: String,
    val createdAt: Long,
    val version: String,
    val bytes: Long,
    val files: Int,
    val kind: String,
)

internal data class SqliteProbe(val records: Int?)

internal data class RecoveryPreview(
    val id: String, val origin: String?, val target: String,
    val added: Int, val changed: Int, val removed: Int, val sqlite: SqliteProbe? = null,
)

/** Blocking, single-writer maintenance operations. Run recovery before opening any plugins. */
internal class LocalRecovery(
    private val filesDir: File,
    private val noBackupFilesDir: File,
    private val version: String,
    private val validate: (File, ((Int?) -> Unit)?) -> Unit,
) {
    @Serializable private data class Tree(val bytes: Long, val files: Int, val digest: String)
    @Serializable private data class Manifest(val point: RestorePoint, val tree: Tree)
    @Serializable private data class Switch(val target: String, val previous: String?)

    private val data = "phone-todo-data"
    private val live = File(filesDir, data)
    private val store = File(noBackupFilesDir, "local-recovery")
    private val switching = File(filesDir, ".local-recovery-switch")
    private val old = File(switching, "old")
    private val idPattern = Regex("[0-9a-f]{32}")
    private val kinds = setOf("manual", "upgrade", "before-restore")

    var inaccessible = 0
        private set

    fun list(): List<RestorePoint> {
        inaccessible = 0
        prepareStore()
        return checkNotNull(store.list()).filter { idPattern.matches(it) }
            .mapNotNull { id ->
                // Inspect each entry inside the guard, including inaccessible directories.
                try { manifest(id).point } catch (_: Exception) { inaccessible++; null }
            }.sortedByDescending { it.createdAt }
    }

    fun create(kind: String = "manual"): RestorePoint {
        require(kind in kinds)
        reconcileSwitch()
        return save(kind).point
    }

    private fun save(kind: String): Manifest {
        prepareStore()
        val id = UUID.randomUUID().toString().replace("-", "")
        val temp = Files.createTempDirectory(store.toPath(), ".new-").toFile()
        try {
            val tree = scan(live)
            val staged = File(temp, data)
            copy(live, staged)
            check(scan(staged) == tree)
            if (kind != "before-restore") validatePayload(temp, tree)
            val point = RestorePoint(id, System.currentTimeMillis(), version, tree.bytes, tree.files, kind)
            val result = Manifest(point, tree)
            File(temp, "manifest").writeChecked(Json.encodeToString(result))
            check(scan(live) == tree) { "Live data changed during snapshot" }
            temp.publish(pointDir(id))
            return result
        } finally {
            temp.discard()
        }
    }

    fun verify(id: String): RestorePoint = verified(id).point

    private fun verified(id: String, report: ((Int?) -> Unit)? = null): Manifest {
        val saved = manifest(id)
        val root = pointDir(id)
        check(root.children().map { it.name }.toSet() == setOf(data, "manifest"))
        check(scan(File(root, data)) == saved.tree) { "Snapshot contents changed" }
        validatePayload(root, saved.tree, report)
        check(manifest(id) == saved)
        return saved
    }

    private fun validatePayload(root: File, tree: Tree, report: ((Int?) -> Unit)? = null) {
        check(tree.files > 0 && tree.bytes > 0) { "Empty snapshot" }
        validate(root, report)
        check(scan(File(root, data)) == tree) { "Payload changed during validation" }
    }

    fun preview(id: String): RecoveryPreview {
        var sqlite: SqliteProbe? = null
        val expected = verified(id) { sqlite = SqliteProbe(it) }.tree
        val current = mutableMapOf<String, String>()
        val origin = if (live.attributes() != null) scan(live, current).digest else null
        val target = mutableMapOf<String, String>()
        check(scan(File(pointDir(id), data), target) == expected)
        var added = 0
        var changed = 0
        for ((path, hash) in target) {
            val prior = current.remove(path)
            if (prior == null) added++ else if (prior != hash) changed++
        }
        return RecoveryPreview(id, origin, expected.digest, added, changed, current.size, sqlite)
    }

    fun restore(id: String, preview: RecoveryPreview? = null) {
        require(idPattern.matches(id))
        reconcileSwitch()
        val target = verified(id)
        val temp = Files.createTempDirectory(filesDir.toPath(), ".restore-").toFile()
        try {
            val staged = File(temp, data)
            val source = File(pointDir(id), data)
            copy(source, staged)
            check(scan(staged) == target.tree)
            validatePayload(temp, target.tree)
            val previous = if (live.attributes() != null) save("before-restore") else null
            if (preview != null) {
                check(preview.id == id && preview.target == target.tree.digest && preview.origin == previous?.tree?.digest)
            }
            val receipt = Switch(id, previous?.point?.id)
            File(temp, "switch").writeChecked(Json.encodeToString(receipt))
            check(manifest(id) == target && scan(source) == target.tree && scan(staged) == target.tree)
            check(live.attributes()?.let { scan(live) } == previous?.tree)
            temp.publish(switching)
            try {
                if (previous != null) live.publish(old)
                File(switching, data).publish(live)
            } finally {
                reconcileSwitch()
            }
        } finally {
            temp.discard()
        }
    }

    // Only RecoverySession's exclusive maintenance path may sweep abandoned copies.
    // Upgrade backups also call create/remove, but run alongside live repositories.
    fun recoverInterrupted() {
        reconcileSwitch()
        try {
            // Don't traverse live on every maintenance action if there are no candidates.
            val safeLive = lazy {
                live.checkTree()
                val primary = File(live, "data.json")
                primary.attributes()?.isRegularFile == true &&
                    Files.newInputStream(primary.toPath(), NOFOLLOW_LINKS).use { it.read() != -1 }
            }
            sweep(filesDir, "restore", "retired", "switch", safeLive)
            noBackupFilesDir.requireDirectory()
            if (store.attributes() != null) sweep(store, "new", "removed", "manifest", safeLive)
        } catch (_: Exception) {
            // Uncertain roots: leave copies alone, without blocking recovery.
        }
    }

    private fun sweep(root: File, staging: String, trash: String, receipt: String, safeLive: Lazy<Boolean>) {
        root.requireDirectory()
        val tempName = Regex("[.]$staging-[0-9]{1,20}")
        val trashName = Regex("[.]$trash-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
        for (name in checkNotNull(root.list())) {
            val discarded = trashName.matches(name)
            if (!discarded && !tempName.matches(name)) continue
            if (!safeLive.value) return
            val retired = discarded && root == filesDir
            val dir = File(root, name)
            try {
                dir.requireDirectory()
                // Interrupted copies and deletions can have any subset of these entries.
                for (child in dir.children()) {
                    when {
                        child.name == receipt -> check(child.attributes()?.isRegularFile == true)
                        child.name == data || (retired && child.name == "old") -> child.checkTree()
                        else -> error("Unexpected recovery entry")
                    }
                }
                dir.discard()
            } catch (_: Exception) {
                // Skip ambiguous, linked or inaccessible trees independently.
            }
        }
    }

    // Preflight the entire candidate before deleting even one sibling.
    private fun File.checkTree() {
        requireDirectory()
        for (child in children()) {
            val attrs = checkNotNull(child.attributes())
            if (attrs.isDirectory) child.checkTree() else check(attrs.isRegularFile)
        }
    }

    // The second rename commits. Until then the original directory wins, even if corrupt.
    private fun reconcileSwitch() {
        filesDir.requireDirectory()
        if (switching.attributes() == null) return
        switching.requireDirectory()
        val receipt = Json.decodeFromString<Switch>(File(switching, "switch").readChecked())
        require(idPattern.matches(receipt.target) && receipt.previous?.let { idPattern.matches(it) } != false)
        val staged = File(switching, data)
        check(switching.children().all { it.name in setOf("switch", "old", data) })
        val pending = staged.attributes() != null
        if (pending) staged.checkTree()
        val hasLive = live.attributes() != null
        if (hasLive) live.requireDirectory()
        if (old.attributes() != null) {
            old.requireDirectory()
            val prior = checkNotNull(receipt.previous)
            if (!hasLive) {
                check(pending)
                scan(old) // Reject links and unreadable entries, not invalid business JSON.
                old.publish(live)
            } else {
                check(!pending)
                val saved = manifest(prior)
                check(saved.point.kind == "before-restore" && scan(old) == saved.tree)
                check(scan(File(pointDir(prior), data)) == saved.tree)
                check(scan(live) == manifest(receipt.target).tree)
            }
        } else {
            check(if (receipt.previous != null) hasLive && pending else hasLive != pending)
            if (!pending) check(scan(live) == manifest(receipt.target).tree)
        }
        // Retire the journal atomically so interrupted deletion cannot look like a pending switch.
        val retired = File(filesDir, ".retired-${UUID.randomUUID()}")
        switching.publish(retired)
        retired.discard()
    }

    fun remove(id: String) {
        require(idPattern.matches(id))
        reconcileSwitch()
        val dir = pointDir(id)
        dir.requireDirectory()
        val trash = File(store, ".removed-${UUID.randomUUID()}")
        dir.publish(trash)
        trash.discard()
    }

    private fun prepareStore() {
        noBackupFilesDir.requireDirectory()
        if (store.attributes() == null) Files.createDirectory(store.toPath())
        store.requireDirectory()
    }

    private fun pointDir(id: String): File {
        require(idPattern.matches(id))
        prepareStore()
        return File(store, id)
    }

    private fun manifest(id: String): Manifest {
        val dir = pointDir(id)
        dir.requireDirectory()
        val saved = Json.decodeFromString<Manifest>(File(dir, "manifest").readChecked())
        val point = saved.point
        check(point.id == id && point.kind in kinds)
        check(point.files == saved.tree.files && point.bytes == saved.tree.bytes)
        return saved
    }

    // Hash a canonical traversal; never resolve paths supplied by a manifest.
    private fun scan(root: File, index: MutableMap<String, String>? = null): Tree {
        val hash = sha256()
        val buffer = ByteArray(64 * 1024)
        var bytes = 0L
        var files = 0
        fun visit(dir: File, prefix: String) {
            dir.requireDirectory()
            for (child in dir.children().sortedBy { it.name }) {
                val path = prefix + child.name
                val attrs = checkNotNull(child.attributes())
                if (attrs.isDirectory) {
                    hash.update("D$path\u0000".toByteArray())
                    visit(child, "$path/")
                } else {
                    check(attrs.isRegularFile)
                    val content = sha256()
                    var size = 0L
                    Files.newInputStream(child.toPath(), NOFOLLOW_LINKS).use { input ->
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            content.update(buffer, 0, n)
                            size += n
                        }
                    }
                    check(size == attrs.size())
                    hash.update("F$path\u0000$size\u0000".toByteArray())
                    val digest = content.digest()
                    hash.update(digest)
                    index?.put(path, java.util.Base64.getEncoder().encodeToString(digest))
                    bytes += size
                    files++
                }
            }
        }
        visit(root, "")
        return Tree(bytes, files, java.util.Base64.getEncoder().encodeToString(hash.digest()))
    }

    private fun copy(source: File, dest: File) {
        source.requireDirectory()
        Files.createDirectory(dest.toPath())
        for (child in source.children()) {
            val target = File(dest, child.name)
            val attrs = checkNotNull(child.attributes())
            if (attrs.isDirectory) copy(child, target) else {
                check(attrs.isRegularFile)
                Files.newInputStream(child.toPath(), NOFOLLOW_LINKS).use { input ->
                    target.outputStream().use { output ->
                        input.copyTo(output)
                        output.fd.sync()
                    }
                }
            }
        }
    }

    private fun sha256() = MessageDigest.getInstance("SHA-256")

    private fun File.writeChecked(json: String) {
        val body = json.toByteArray()
        check(createNewFile())
        outputStream().use { output ->
            output.write(sha256().digest(body) + body)
            output.fd.sync()
        }
        check(readChecked() == json)
    }

    private fun File.readChecked(): String {
        val attrs = checkNotNull(attributes())
        check(attrs.isRegularFile && attrs.size() in 33L..65536L)
        val raw = Files.newInputStream(toPath(), NOFOLLOW_LINKS).use { it.readBytes() }
        val body = raw.copyOfRange(32, raw.size)
        check(sha256().digest(body).contentEquals(raw.copyOf(32))) { "Damaged recovery metadata" }
        return body.decodeToString(throwOnInvalidSequence = true)
    }

    private fun File.attributes(): BasicFileAttributes? = try {
        Files.readAttributes(toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS).also {
            check(!it.isSymbolicLink) { "Symbolic link: $name" }
        }
    } catch (_: NoSuchFileException) {
        null
    }

    private fun File.requireDirectory() = check(attributes()?.isDirectory == true) { "Expected directory: $name" }

    private fun File.children() = checkNotNull(listFiles()).onEach {
        require(it.name !in setOf(".", "..") && '\\' !in it.name && '/' !in it.name)
    }

    private fun File.publish(dest: File) {
        check(dest.attributes() == null)
        Files.move(toPath(), dest.toPath(), ATOMIC_MOVE)
    }

    private fun File.discard() {
        val attrs = attributes() ?: return
        if (attrs.isDirectory) children().forEach { it.discard() }
        Files.delete(toPath())
    }
}
