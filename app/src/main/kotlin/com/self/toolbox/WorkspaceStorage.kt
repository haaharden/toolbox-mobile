package com.self.toolbox

import com.self.toolbox.pluginapi.cloudHash
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.Base64
import kotlinx.serialization.json.*

internal fun JsonObject.checkedWorkspace(): JsonObject = apply {
    require(this["schema"] == JsonPrimitive(2))
    for (key in listOf("todos", "folders", "notes")) require(this[key] is JsonArray)
}

private val legacyDocuments = listOf(
    "data.json", "rewards.json", "thoughts.json", "journals.json", "diet/diet-guide.json",
    "articles/articles.json", "meals/meals.json", "symptoms/symptoms.json",
)
private val articleImage = Regex("""articles/([0-9a-f]{64})\.(jpeg|jpg|webp|gif|png)""")
private val mealImage = Regex("""meals/images/[a-zA-Z0-9_-]+\.jpg""")
private const val LOCAL_BLOB_MIN_LENGTH = 16384
private val inlineDataImage = Regex("""data:image/(?:png|jpe?g|webp|gif);base64,[A-Za-z0-9+/]+=*""", RegexOption.IGNORE_CASE)
private val singleDataImage = Regex("""^data:(image/(?:png|jpe?g|webp|gif));base64,([A-Za-z0-9+/]+=*)$""", RegexOption.IGNORE_CASE)
private val localBlobRef = Regex("""toolbox-local-blob://(b-[0-9a-f]{64})""")
private val blobKeyPattern = Regex("""^b-[0-9a-f]{64}$""")

/**
 * No repository from v1 is instantiated. The v2 subtree is included in the transactional
 * recovery directory, and never shares a writable filename with v1.
 */
internal class WorkspaceStorage(private val files: File, private val privateDir: File) {
    // Android can alias the app directory (/data/user/0 and /data/data).
    // Resolve only the OS-provided parent. The legacy tree itself must never be a link.
    private val legacyRoot = File(files.canonicalFile, "phone-todo-data")
    private val state = File(legacyRoot, "workspace-v2/state.json")
    private val blobsDir = File(legacyRoot, "workspace-v2/blobs")
    private val knownBlobs = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val generation = java.util.concurrent.atomic.AtomicLong(1L)
    fun currentGeneration(): Long = generation.get()
    private fun regular(file: File): Boolean {
        check(!Files.isSymbolicLink(file.toPath()))
        if (!file.exists()) return false
        check(file.isFile)
        return true
    }

    @Volatile private var choice: JsonObject? = null

    private fun dehydrateBlobs(text: String): String {
        if (!text.contains("data:image/")) return text
        var changed = false
        val compact = inlineDataImage.replace(text) { m ->
            val uri = m.value
            if (uri.length < LOCAL_BLOB_MIN_LENGTH) uri
            else {
                val bytes = uri.toByteArray(Charsets.UTF_8)
                val key = "b-" + cloudHash(bytes)
                if (key !in knownBlobs) storeBlob(key, bytes)
                changed = true
                "toolbox-local-blob://$key"
            }
        }
        if (!changed) return text
        return compact
    }

    private fun storeBlob(key: String, bytes: ByteArray) {
        require(blobKeyPattern.matches(key))
        blobsDir.mkdirs()
        val file = File(blobsDir, key)
        if (!regular(file) || cloudHash(file.readBytes()) != key.substring(2)) {
            val stage = Files.createTempFile(blobsDir.toPath(), ".blob-", ".tmp")
            try {
                stage.toFile().outputStream().use { it.write(bytes); it.fd.sync() }
                Files.move(stage, file.toPath(), ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } finally { Files.deleteIfExists(stage) }
        }
        knownBlobs.add(key)
    }

    // Replica has already authenticated these exact UTF-8 bytes against the Drive blob key.
    fun compactCloudImage(key: String, bytes: ByteArray, uri: String): String {
        if (uri.length < LOCAL_BLOB_MIN_LENGTH || !singleDataImage.matches(uri)) return uri
        storeBlob(key, bytes)
        return "toolbox-local-blob://$key"
    }

    fun readVerifiedBlobBytes(key: String): ByteArray = verifiedBlob(key).first

    private fun verifiedBlob(key: String): Pair<ByteArray, String> {
        require(blobKeyPattern.matches(key))
        val file = File(blobsDir, key)
        check(regular(file))
        val bytes = file.readBytes()
        check(cloudHash(bytes) == key.substring(2))
        val uri = bytes.decodeToString(throwOnInvalidSequence = true)
        check(singleDataImage.matches(uri))
        knownBlobs.add(key)
        return bytes to uri
    }

    fun readBlobBinary(key: String): Pair<String, ByteArray>? {
        if (!blobKeyPattern.matches(key)) return null
        return runCatching {
            val uri = verifiedBlob(key).second
            val m = singleDataImage.matchEntire(uri) ?: return null
            val rawMime = m.groupValues[1].lowercase()
            val mime = if (rawMime == "image/jpg") "image/jpeg" else rawMime
            mime to Base64.getDecoder().decode(m.groupValues[2])
        }.getOrNull()
    }

    fun rehydrateText(text: String): String = rehydrateBlobs(text)

    private fun rehydrateBlobs(text: String): String {
        if (!text.contains("toolbox-local-blob://b-")) return text
        val cache = hashMapOf<String, String>()
        return localBlobRef.replace(text) { m ->
            val key = m.groupValues[1]
            cache.getOrPut(key) { verifiedBlob(key).second }
        }
    }

    private fun readWorkspace(): Pair<String, JsonObject>? {
        if (!regular(state)) {
            choice = null
            return null
        }
        val rawText = state.readBytes().decodeToString(throwOnInvalidSequence = true)
        val text = rehydrateBlobs(rawText)
        val data = Json.parseToJsonElement(text).jsonObject.checkedWorkspace()
        choice = data["cloud"] as? JsonObject
        return text to data
    }

    fun load(): JsonObject? = readWorkspace()?.second

    // Fast compact read without rehydrating inline note photo blobs (ideal for background alarm updates).
    fun loadCompact(): JsonObject? {
        if (!regular(state)) {
            choice = null
            return null
        }
        val rawText = state.readBytes().decodeToString(throwOnInvalidSequence = true)
        val data = Json.parseToJsonElement(rawText).jsonObject.checkedWorkspace()
        choice = data["cloud"] as? JsonObject
        return data
    }

    // Forward the validated UTF-8 document without serializing the images a second time.
    fun loadForPage(onLoaded: (JsonObject) -> Unit): String {
        val (text, data) = readWorkspace() ?: return "null"
        onLoaded(data)
        return text
    }

    // Compact page load: keeps toolbox-local-blob:// refs small so WebView loads images lazily via /blobs/<key>.
    fun loadCompactForPage(onLoaded: (JsonObject) -> Unit): String {
        if (!regular(state)) {
            choice = null
            return "null"
        }
        val rawText = state.readBytes().decodeToString(throwOnInvalidSequence = true)
        val data = Json.parseToJsonElement(rawText).jsonObject.checkedWorkspace()
        if (rawText.contains("toolbox-local-blob://b-")) {
            val keys = localBlobRef.findAll(rawText).map { it.groupValues[1] }.toSet()
            for (key in keys) {
                check(regular(File(blobsDir, key)))
                knownBlobs.add(key)
            }
        }
        choice = data["cloud"] as? JsonObject
        onLoaded(data)
        return rawText
    }

    fun permits(account: String, scope: String): Boolean {
        val current = choice ?: return false
        return current["account"] == JsonPrimitive(account) && current[scope] == JsonPrimitive(true)
    }

    private var reported = false

    fun save(value: JsonObject) = persist(value, value.toString())

    // The original UTF-8 JSON contains inline photographs. Never duplicate the entire
    // library to re-encode it or check its length. Validate before replacing the file.
    fun saveFromPage(text: String, onSaved: (JsonObject) -> Unit = {}): String? {
        val value = wire.parseToJsonElement(text).jsonObject
        return persist(value, text).also { onSaved(value) }
    }

    private fun persist(value: JsonObject, text: String): String? {
        value.checkedWorkspace()
        val migration = value["migration"] as? JsonObject
        val manifest = migration?.get("manifest") as? JsonArray
        val verifyImport = !reported && !manifest.isNullOrEmpty() && migration["reviewed"] == JsonPrimitive(true)
        val compact = dehydrateBlobs(text)
        state.parentFile!!.mkdirs()
        val draft = Files.createTempFile(state.parentFile!!.toPath(), "workspace-", ".new")
        try {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            draft.toFile().outputStream().use { output ->
                val writer = java.security.DigestOutputStream(output, digest).bufferedWriter()
                writer.write(compact)
                writer.flush()
                output.fd.sync()
            }
            Files.move(draft, state.toPath(), ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            if (verifyImport) check(state.sha256() == digest.digest().joinToString("") { "%02x".format(it) })
            generation.incrementAndGet()
        } finally { Files.deleteIfExists(draft) }
        choice = value["cloud"] as? JsonObject
        if (!verifyImport) return null
        reported = true
        val mapped = manifest.orEmpty().count { (it as? JsonObject)?.get("state") == JsonPrimitive("mapped") }
        val warnings = (migration["warnings"] as? JsonArray).orEmpty().size
        return "committed todos=" + value.getValue("todos").jsonArray.size +
            " notes=" + value.getValue("notes").jsonArray.size + " folders=" + value.getValue("folders").jsonArray.size +
            " mapped=$mapped warnings=$warnings"
    }

    fun validateRecovery() {
        if (load() == null) check(legacy(includeFocus = false).values.any { it is JsonObject })
    }

    /** Restoring a portable backup is an explicit overwrite. Keep a verified local fallback. */
    fun protectBeforeRestore() {
        if (!state.isFile) return
        val archive = LocalRecovery(files, privateDir, BuildConfig.VERSION_NAME) { root, _ ->
            WorkspaceStorage(root, privateDir).validateRecovery()
        }
        archive.verify(archive.create("before-restore").id)
    }

    // A blank new workspace can exist after an interrupted launch. Its presence is
    // never proof of a backup. Reuse only a verified point for this exact v1 tree.
    internal fun protectLegacyTree(): RestorePoint? {
        if (!legacyRoot.isDirectory) return null
        require(legacyRoot.canonicalFile == legacyRoot.absoluteFile)
        val signature = java.security.MessageDigest.getInstance("SHA-256")
        var hasData = false
        legacyRoot.walkTopDown().onEnter { dir ->
            require(!Files.isSymbolicLink(dir.toPath()))
            dir != state.parentFile
        }.onFail { _, error -> throw error }.filter { !it.isDirectory }.sortedBy { it.path }.forEach { file ->
            check(regular(file))
            signature.update(file.relativeTo(legacyRoot).invariantSeparatorsPath.toByteArray())
            signature.update(file.sha256().toByteArray())
            if (file.length() > 0) hasData = true
        }
        if (!hasData) return null
        val key = signature.digest().joinToString("") { "%02x".format(it) }
        val marker = File(privateDir, "workspace-v2-sources/point-$key")
        val archive = LocalRecovery(files, privateDir, BuildConfig.VERSION_NAME) { _, _ -> }
        if (regular(marker)) {
            val existing = runCatching { archive.verify(marker.readText()) }.getOrNull()
            if (existing != null) return existing
        }
        val point = archive.verify(archive.create("upgrade").id)
        marker.atomic(point.id)
        return point
    }

    fun prepareLegacy(app: ToolboxApplication): RestorePoint? {
        val point = protectLegacyTree()
        // v1 kept focus and usage data outside the plugin tree. Preserve those files as inert
        // local sources, never as executable settings or as part of a sync payload.
        val database = app.getDatabasePath("phone_todo_usage.db")
        val extra = listOf(File(privateDir, "focus.json"), File(privateDir, "focus.json.bak"), database, File("$database-wal"),
            File("$database-shm"), File("$database-journal"))
        for (file in extra) if (regular(file)) {
            val dir = File(privateDir, "workspace-v2-sources").apply { mkdirs() }
            val digest = file.sha256()
            val snapshot = File(dir, "$digest-${file.name}")
            if (!regular(snapshot)) {
                val stage = Files.createTempFile(dir.toPath(), ".source-", ".tmp")
                try {
                    file.inputStream().use { input -> stage.toFile().outputStream().use { input.copyTo(it); it.fd.sync() } }
                    check(stage.toFile().sha256() == digest)
                    Files.move(stage, snapshot.toPath(), ATOMIC_MOVE)
                } finally { Files.deleteIfExists(stage) }
            }
            check(snapshot.sha256() == digest)
        }
        return point
    }

    private fun File.sha256(): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        inputStream().buffered().use { input ->
            val buffer = ByteArray(32768)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    // A paired write is committed as of the journal rename. Validate the known pair, then apply
    // only to this in-memory view, including if one individual file has not yet been created.
    fun legacy(includeFocus: Boolean = true): JsonObject {
        val pairs = mutableMapOf<String, JsonObject>()
        for (prefix in listOf("", "diet/")) {
            val file = File(legacyRoot, prefix + "pending-commit.json")
            if (!regular(file)) continue
            val values = json(file.readBytes())
            val allowed = if (prefix.isEmpty()) listOf(setOf("data.json", "rewards.json"),
                setOf("journals.json", "rewards.json")) else listOf(setOf("diet-guide.json", "undo.json"))
            require(values.keys in allowed)
            for ((key, value) in values) {
                require(value is JsonPrimitive && value.isString)
                pairs[prefix + key] = wire.parseToJsonElement(value.content).jsonObject
            }
        }
        return buildJsonObject {
            for (name in legacyDocuments + if (includeFocus) listOf("focus.json") else emptyList()) {
                val file = File(if (name == "focus.json") privateDir else legacyRoot, name)
                val pending = pairs[name]
                if (pending != null) put(name, pending)
                else {
                    val backup = File(file.path + ".bak")
                    val primary = if (regular(file)) runCatching { json(file.readBytes()) }.getOrNull() else null
                    if (primary != null) put(name, primary)
                    else if (regular(backup)) {
                        // Older copies may precede a deletion. Never import them silently.
                        put(name, runCatching { json(backup.readBytes()) }.getOrNull() ?: JsonNull)
                        put("$name.bak", JsonNull)
                    } else if (file.exists()) put(name, JsonNull)
                }
            }
        }
    }

    @Volatile var legacyImages: Map<String, File> = emptyMap()

    fun legacyFile(path: String): String {
        val name = if (path.matches(Regex("""meals/[0-9a-f]{64}\.jpg""")))
            "meals/images/" + path.substringAfter('/') else path
        val article = articleImage.matchEntire(name)
        require(article != null || mealImage.matches(name))
        val local = File(legacyRoot, name)
        val digest = article?.groupValues?.get(1) ?: local.nameWithoutExtension.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
        val archived = digest?.let { legacyImages[name.substringBefore('/') + "/" + it] }
        val file = archived ?: local
        require(file.canonicalFile == file.absoluteFile && regular(file) && file.length() in 1..(24L shl 20))
        val bytes = file.readBytes()
        if (digest != null) check(cloudHash(bytes) == digest)
        val format = if (local.extension == "jpg") "jpeg" else local.extension
        return "data:image/$format;base64," + Base64.getEncoder().encodeToString(bytes)
    }
}
