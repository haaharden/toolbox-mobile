package com.self.phonetodo.data

import com.self.phonetodo.domain.FiveMinuteStartupSession
import com.self.phonetodo.domain.validateJsonDocument
import com.self.phonetodo.model.*
import com.self.toolbox.pluginapi.cloudHash
import java.io.File
import java.nio.file.Files
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private val backupCodec = Json { ignoreUnknownKeys = true }
private val imageName = Regex("[a-zA-Z0-9_-]+[.]jpg")
private val cachedPhoto = Regex("[a-f0-9]{64}[.]jpg")

private val durableDocuments = setOf(
    "data.json", "rewards.json", "thoughts.json", "journals.json", "settings.json",
    "five-minute-startup.json", "diet/diet-guide.json", "diet/undo.json",
    "articles/articles.json", "meals/meals.json", "symptoms/symptoms.json",
)
private val writerTemp = Regex("""(.+)\.[0-9]+\.tmp""")
private val historyName = Regex("""backups/data_[0-9]{8}_[0-9]{6}\.json""")

// replaceDurably commits by rename. Its scratch file is never a recovery source.
private fun isWriterTemp(relative: String): Boolean {
    val target = writerTemp.matchEntire(relative)?.groupValues?.get(1) ?: return false
    return target.removeSuffix(".bak") in durableDocuments ||
        target == "pending-commit.json" || target == "diet/pending-commit.json" ||
        historyName.matches(target) ||
        (target.startsWith("articles/") && isValidArticleAssetName(target.removePrefix("articles/"))) ||
        (target.startsWith("meals/images/") && imageName.matches(target.removePrefix("meals/images/")))
}

// DietGuideRepository's queue wrapper is private; use its actual row serializer.
@Serializable
private data class BackupDeleteQueue(val rows: List<PendingDietDelete>)

/** Never open repositories here: even loading can replay a commit, quarantine or seed files. */
internal fun validateTodoBackup(root: File, reportSqlite: ((Int?) -> Unit)? = null) {
    val dir = File(root, "phone-todo-data")
    require(dir.isDirectory) { "缺少待办备份目录" }
    // A paired write commits at the journal rename, not the later individual renames.
    // Validate the post-replay view in memory and preserve exact journal bytes so
    // the regular repository can still detect its recovery path on next launch.
    val committed = mutableMapOf<String, String>()
    Files.walk(dir.toPath()).use { paths ->
        paths.forEach { path ->
            val name = path.fileName.toString()
            require(!Files.isSymbolicLink(path)) { "备份中包含符号链接" }
            if (name == "pending-commit.json") {
                val file = path.toFile()
                require(file.isFile)
                val text = file.readBytes().decodeToString(throwOnInvalidSequence = true)
                validateJsonDocument(text)
                val pair = Json.decodeFromString<Map<String, String>>(text)
                val prefix = when (file.parentFile) {
                    dir -> {
                        require(pair.keys == setOf("data.json", "rewards.json") ||
                            pair.keys == setOf("journals.json", "rewards.json"))
                        ""
                    }
                    File(dir, "diet") -> {
                        require(pair.keys == setOf("diet-guide.json", "undo.json"))
                        "diet/"
                    }
                    else -> throw IllegalArgumentException("未识别的事务目录")
                }
                for ((target, document) in pair) committed[prefix + target] = document
            }
            if (name.endsWith(".tmp")) {
                require(Files.isRegularFile(path) && isWriterTemp(path.toFile().relativeTo(dir).invariantSeparatorsPath)) {
                    "备份中存在未知临时文件"
                }
            }
        }
    }
    for (name in listOf("articles", "meals", "meals/images", "diet", "symptoms", "backups")) {
        val folder = File(dir, name)
        require(!folder.exists() || folder.isDirectory) { "备份目录无效：$name" }
    }

    var hasBusinessData = false
    fun <T> read(
        name: String,
        serializer: KSerializer<T>,
        maxVersion: Int? = null,
        vararg payload: String,
        codec: Json = backupCodec,
    ): T? {
        val file = File(dir, name)
        val overlay = committed[name]
        if (overlay == null && !file.exists()) {
            // DurableJsonFile would silently promote the previous revision on first load.
            require(!File(dir, "$name.bak").exists()) { "备份缺少主文件：$name" }
            return null
        }
        require(file.isFile || (overlay != null && !file.exists())) { "备份文件无效：$name" }
        val text = overlay ?: file.readBytes().decodeToString(throwOnInvalidSequence = true)
        validateJsonDocument(text)
        if (maxVersion != null) {
            // Check presence before deserialization supplies empty collections and a default version.
            val document = codec.parseToJsonElement(text).jsonObject
            require(payload.any { it in document }) { "备份缺少业务字段：$name" }
            document["version"]?.let {
                require((it.jsonPrimitive.intOrNull ?: 0) in 1..maxVersion) { "备份版本不支持：$name" }
            }
            hasBusinessData = true
        }
        return codec.decodeFromString(serializer, text)
    }

    val todo = read(
        "data.json", TodoData.serializer(), DATA_VERSION,
        "categories", "todos", "completions", "habits", "memos", "plans",
    )
    if (todo == null) {
        require(File(dir, "backups").listFiles().orEmpty().none {
            it.isFile && it.name.startsWith("data_") && it.name.endsWith(".json")
        }) { "备份仅包含待办历史副本" }
    }
    read(
        "rewards.json", RewardData.serializer(), REWARD_DATA_VERSION,
        "rules", "rewards", "ledger", "settledUsageDays", "settledFitnessWeeks",
    )
    read("thoughts.json", ThoughtData.serializer(), THOUGHT_DATA_VERSION, "thoughts")
    read(
        "journals.json", JournalData.serializer(), JOURNAL_DATA_VERSION,
        "entries", "reflectionTopics", "dailyCheckins",
    )
    val symptoms = read("symptoms/symptoms.json", SymptomData.serializer(), 1, "records", codec = Json)
    read(
        "diet/diet-guide.json", DietGuideData.serializer(), DIET_GUIDE_VERSION,
        "recipes", "items", "notices", "checks", "manuals",
    )
    read("diet/undo.json", BackupDeleteQueue.serializer())
    read("settings.json", AppSettings.serializer())
    read("five-minute-startup.json", FiveMinuteStartupSession.serializer())

    val checked = mutableSetOf<File>()
    fun checkImage(file: File, hash: String?) {
        if (!checked.add(file)) return
        // Content-addressed caches can be fetched again; captures have no other identity.
        if (hash != null && !file.exists()) return
        require(file.isFile && file.length() > 0) { "备份缺少有效图片：${file.name}" }
        if (hash != null) {
            require(file.length() <= 24L * 1024 * 1024 && cloudHash(file.readBytes()) == hash) {
                "备份图片校验失败：${file.name}"
            }
        }
    }
    read(
        "articles/articles.json", ArticleData.serializer(), ARTICLE_DATA_VERSION,
        "articles", "commands", "progresses", "links",
    )?.articles?.forEach { article ->
        if (article.deletedAt == null) for (name in article.assets) {
            require(isValidArticleAssetName(name)) { "文章配图文件名无效" }
            checkImage(File(dir, "articles/$name"), articleAssetHash(name))
        }
    }
    read("meals/meals.json", MealData.serializer(), 1, "records")?.activeRecords()?.forEach { meal ->
        val name = meal.localImageName
        if (name.isBlank() && meal.uploaded) return@forEach
        require(imageName.matches(name)) { "餐照文件名无效" }
        // Editing a synced note resets uploaded without changing the photo's digest.
        val hash = if (cachedPhoto.matches(name)) name.removeSuffix(".jpg") else null
        checkImage(File(dir, "meals/images/$name"), hash)
    }
    require(hasBusinessData) { "备份中没有待办业务数据" }
    // Never run experimental queries during installation or an actual restore.
    if (reportSqlite != null && symptoms != null) {
        val count = try {
            if (symptoms.records.size <= 5000 && File(dir, "symptoms/symptoms.json").length() <= 1_000_000L) {
                checkSymptomSqlite(symptoms)
            } else null
        } catch (_: Exception) { null }
        reportSqlite(count)
    }
}
