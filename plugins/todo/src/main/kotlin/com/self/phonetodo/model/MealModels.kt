package com.self.phonetodo.model

import kotlinx.serialization.Serializable

@Serializable
enum class MealType(
    val key: String,
    val label: String,
    val defaultTime: String?,
) {
    BREAKFAST("breakfast", "早餐", "08:00"),
    LUNCH("lunch", "午餐", "12:00"),
    DINNER("dinner", "晚餐", "18:30"),
    SNACK("snack", "加餐", null),
    ;

    companion object {
        val MAIN_MEALS: List<MealType> = listOf(BREAKFAST, LUNCH, DINNER)

        fun fromKey(raw: String?): MealType? {
            val cleaned = raw?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.key == cleaned }
        }
    }
}

@Serializable
data class MealAnalysis(
    val version: Int = 1,
    val mealId: String = "",
    val dateKey: String = "",
    val mealType: String = "",
    val analyzedAt: Long = 0L,
    val summary: String = "",
    val foods: List<String> = emptyList(),
    val riskLevel: String = "unknown",
    val siboNotes: String = "",
    val detailMarkdown: String = "",
    val confirmed: Boolean = false,
    val inputVersion: String? = null,
)

@Serializable
data class DotJob(
    val owner: String, val generation: String, val task: String = "", val version: String = "",
    val status: String = "待上传", val checked: Long = 0L, val sent: Long = 0L,
    val candidates: List<MealAnalysis> = emptyList(), val revoked: Boolean = false,
)

@Serializable
data class MealRecord(
    val id: String,
    val dateKey: String,
    val mealType: String,
    val capturedAt: Long,
    val fileStem: String,
    val localImageName: String = "",
    val zone: String = "未知",
    val note: String = "",
    val uploaded: Boolean = false,
    val analysis: MealAnalysis? = null,
    val updatedAt: Long = capturedAt,
    val deletedAt: Long? = null,
) {
    fun resolvedMealType(): MealType = MealType.fromKey(mealType) ?: MealType.SNACK
}

@Serializable
data class MealData(
    val version: Int = 1,
    val records: List<MealRecord> = emptyList(),
    val dotOwner: String? = null,
    val jobs: Map<String,DotJob> = emptyMap(),
    val handoff: List<String> = emptyList(),
) {
    fun activeRecords(): List<MealRecord> = records.filter { it.deletedAt == null }

    fun recordsForDate(dateKey: String): List<MealRecord> =
        activeRecords()
            .filter { it.dateKey == dateKey }
            .sortedByDescending { it.capturedAt }
}
