package com.self.phonetodo.sync

import com.self.phonetodo.core.canonicalJson
import com.self.phonetodo.data.MealRepository
import com.self.phonetodo.domain.MealEngine
import com.self.phonetodo.model.*
import com.self.toolbox.pluginapi.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

private val photoCodec = Json { encodeDefaults = true }
private val photoHash = Regex("[a-f0-9]{64}")
@Serializable internal data class Photo(
    val id: String, val dateKey: String, val mealType: String, val capturedAt: Long, val fileStem: String,
    val hash: String?, val note: String, val analysis: MealAnalysis?, val updatedAt: Long, val deletedAt: Long?, val zone: String = "未知",
) {
    fun record(): MealRecord {
        require(MealEngine.sanitizeId(id) == id && fileStem.matches(Regex("[a-zA-Z0-9_-]+")))
        require(dateKey.length == 10 && java.time.LocalDate.parse(dateKey).toString() == dateKey && MealType.fromKey(mealType)?.key == mealType)
        require(analysis == null || (analysis.version == 1 && (analysis.mealId.isEmpty() || analysis.mealId == id)))
        require(if (hash == null) deletedAt != null else hash.matches(photoHash))
        return MealRecord(id, dateKey, mealType, capturedAt, fileStem,
            if (deletedAt == null) "$hash.jpg" else "", zone, note, true, analysis, updatedAt, deletedAt)
    }
}
private fun ByteArray.isJpeg() = size in 4..24 * 1024 * 1024 && this[0] == (-1).toByte() && this[1] == (-40).toByte() &&
    this[lastIndex - 1] == (-1).toByte() && last() == (-39).toByte()

private fun MealRepository.keep(bytes: ByteArray): String {
    require(bytes.isJpeg())
    val key = cloudHash(bytes)
    if (!cached(key).isFile || cloudHash(cached(key).readBytes()) != key) cache(key, bytes)
    return key
}
internal class MealCloud(
    private val acceptsDot: () -> Boolean = { false },
    store: () -> MealRepository,
) : CloudScope {
    private val repo by lazy(store)
    override val id = "meals"
    override val title = "饮食与照片"
    override fun dotEnabled() = showHistoryDetail() && acceptsDot()
    override fun receiveDot(data: JsonObject, text: String, known: Set<String>) =
        if (dotEnabled()) applyMealDotInbox(data, text, known, System.currentTimeMillis())
        else DotBatch(data, emptyList())

    private fun encode(rows: List<Photo>) = buildJsonObject {
        put("version", 1); put("records", photoCodec.encodeToJsonElement(rows.sortedBy { it.id }))
    }
    private fun decode(doc: JsonObject): List<Photo> {
        require(doc["version"] == JsonPrimitive(1))
        return photoCodec.decodeFromJsonElement(doc.getValue("records"))
    }
    override fun snapshot(): JsonObject {
        return encode(repo.data.value.records.map { r ->
            // A synced filename is the expected digest, even if its cache is missing or damaged.
            // Only newly captured images need to derive their identity from local bytes.
            val hash = when {
                r.deletedAt != null -> null
                r.localImageName.endsWith(".jpg") && r.localImageName.dropLast(4).matches(photoHash) -> r.localImageName.dropLast(4)
                else -> repo.imageFileFor(r)?.let { repo.keep(it.readBytes()) }
            }
            Photo(r.id, r.dateKey, r.mealType, r.capturedAt, r.fileStem, hash, r.note, r.analysis, r.updatedAt, r.deletedAt,r.zone)
        })
    }
    override fun details(data: JsonObject) = decode(data).groupBy { it.dateKey }.map { (day,rows) ->
        CloudDetail(listOf("饮食",day.take(7)),"meal.$day","$day.txt",
            "按餐次 ID 读取，未记录不等于未进餐。旧资料可能缺少时区。\n" + rows.filter { it.deletedAt == null }
                .joinToString("\n") { photoCodec.encodeToJsonElement(it).toString() })
    }
    override fun describe(data: JsonObject) = "${decode(data).count { it.deletedAt == null }} 条饮食记录与照片"
    private fun transfer(local: List<Photo>, merged: List<Photo>, protect: Boolean, files: CloudFiles) {
        val names = files.names()
        val needed = merged.mapNotNull { it.hash }.toSet()
        val originals = if (protect) local.filter { it.deletedAt == null }.mapNotNull { it.hash } else emptyList()
        for (key in (originals + needed).distinct()) {
            files.checkActive()
            val name = "b-$key"
            val cached = repo.cached(key)
            val existing = cached.takeIf { it.isFile }?.readBytes()?.takeIf { it.isJpeg() && cloudHash(it) == key }
            val archived = if (existing == null) files.recover(name) else null
            val bytes = existing ?: archived ?: files.read(name)
            if (existing == null) {
                if (!bytes.isJpeg() || cloudHash(bytes) != key) throw CloudIssue("餐照校验失败，请核对原图后重试。")
                files.checkActive()
                repo.cache(key, bytes)
            }
            if (protect) {
                if (name in names && (existing != null || archived != null) && cloudHash(files.read(name)) != key)
                    throw CloudIssue("云端餐照校验失败，请核对原图后重试。")
                files.protect(name, bytes)
            }
            if (key in needed && name !in names) files.put(name, bytes)
        }
    }
    override fun reconcile(local: JsonObject, heads: List<JsonObject>, first: Boolean, files: CloudFiles, restore: JsonObject?): JsonObject {
        val localRows = decode(local)
        val rows = if (restore != null) decode(restore) else localRows + heads.flatMap(::decode)
        val merged = rows.groupBy { it.id }.values.map { versions ->
            val latest = versions.maxWith(compareBy<Photo>(
                { it.updatedAt },
                { it.deletedAt != null },
                { canonicalJson(photoCodec.encodeToJsonElement(Photo.serializer(), it)) },
            ))
            val best = latest.copy(analysis = versions.filter { it.note == latest.note && it.hash == latest.hash }.mapNotNull { it.analysis }
                .maxWithOrNull(compareBy(
                    { it.confirmed },
                    { it.analyzedAt },
                    { canonicalJson(photoCodec.encodeToJsonElement(MealAnalysis.serializer(), it)) },
                )),
                hash = if (latest.deletedAt != null) null else latest.hash)
            if (best.deletedAt == null && best.hash == null) throw CloudIssue("本机照片缺失。请找回原图，或在保有原图的设备上同步后重试。")
            best.record()
            best
        }
        transfer(localRows, merged, first || restore != null, files)
        return encode(merged)
    }
    override fun apply(before: JsonObject, result: JsonObject, checkActive: () -> Unit): JsonObject {
        val current = repo.data.value
        check(before == snapshot())
        val next = current.copy(records = decode(result).map { it.record() })
        checkActive()
        repo.driveReplace(current, next)
        return result
    }
}
