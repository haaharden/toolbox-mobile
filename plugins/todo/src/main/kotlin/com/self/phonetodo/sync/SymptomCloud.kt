package com.self.phonetodo.sync

import com.self.phonetodo.core.mergeAllHeads
import com.self.phonetodo.data.SymptomRepository
import com.self.phonetodo.model.Symptom
import com.self.phonetodo.model.SymptomData
import com.self.toolbox.pluginapi.CloudFiles
import com.self.toolbox.pluginapi.CloudScope
import kotlinx.serialization.json.*

private val symptomCodec = Json { encodeDefaults = true; ignoreUnknownKeys = true }

class SymptomCloud(store: () -> SymptomRepository) : CloudScope {
    private val repo by lazy(store)
    override val id = "symptoms"
    override val title = "SIBO 症状"
    override fun describe(data: JsonObject) = "独立记录"
    private fun encode(data: SymptomData) = symptomCodec.encodeToJsonElement(data).jsonObject
    private fun decode(data: JsonObject): SymptomData {
        require(data["version"] == JsonPrimitive(1))
        return symptomCodec.decodeFromJsonElement<SymptomData>(data)
    }
    override fun snapshot() = encode(repo.data.value)

    override fun reconcile(
        local: JsonObject, heads: List<JsonObject>, first: Boolean, files: CloudFiles, restore: JsonObject?,
    ): JsonObject {
        val docs = if (restore != null) listOf(decode(restore)) else listOf(decode(local)) + heads.map(::decode)
        val rows = mergeAllHeads(
            lists = docs.map { it.records },
            keyOf = { it.id },
            comparator = compareBy<Symptom>({ it.updatedAt }, { it.deletedAt != null }),
            // v1 ties compare compact JSON in Symptom declaration order, not alphabetical key order.
            canonicalOf = { symptomCodec.encodeToString(Symptom.serializer(), it) },
        )
        return encode(SymptomData(1, rows))
    }

    override fun apply(before: JsonObject, result: JsonObject, checkActive: () -> Unit): JsonObject {
        val next = decode(result)
        checkActive()
        repo.replace(decode(before), next)
        return result
    }
}
