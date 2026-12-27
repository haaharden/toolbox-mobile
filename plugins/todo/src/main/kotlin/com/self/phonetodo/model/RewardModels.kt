package com.self.phonetodo.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive

const val REWARD_DATA_VERSION = 1
const val MAX_MEAL_REWARD_POINTS = 1000
const val MAX_WEEKLY_AEROBIC_MINUTES = 10080
const val MAX_WEEKLY_STRENGTH_SESSIONS = 7
const val MAX_WEEKLY_FITNESS_REWARD_POINTS = 10000
const val MAX_POINTS_RULE_POINTS = 10000
const val MAX_POINTS_RULE_DAILY_LIMIT = 1000

private abstract class IntegralIntSerializer : KSerializer<Int> {
    private val wire = Long.serializer()
    final override val descriptor = wire.descriptor

    final override fun deserialize(decoder: Decoder): Int {
        val value = if (decoder is JsonDecoder) {
            val literal = decoder.decodeJsonElement().jsonPrimitive
            require(!literal.isString && JSON_NUMBER.matches(literal.content))
            val number = literal.doubleOrNull
            require(number != null && number % 1.0 == 0.0)
            number.toLong()
        } else {
            wire.deserialize(decoder)
        }
        require(value in -MAX_SAFE_JSON_INTEGER..MAX_SAFE_JSON_INTEGER)
        return normalize(value)
    }

    final override fun serialize(encoder: Encoder, value: Int) =
        wire.serialize(encoder, normalize(value.toLong()).toLong())

    protected abstract fun normalize(value: Long): Int

    private companion object {
        const val MAX_SAFE_JSON_INTEGER = 9_007_199_254_740_991L
        val JSON_NUMBER = Regex("""-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?""")
    }
}

private object MealRewardPointsSerializer : IntegralIntSerializer() {
    override fun normalize(value: Long): Int = value.coerceIn(0L, MAX_MEAL_REWARD_POINTS.toLong()).toInt()
}

private object FitnessGoalVersionSerializer : IntegralIntSerializer() {
    override fun normalize(value: Long): Int = value.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
}

private object WeeklyAerobicMinutesSerializer : IntegralIntSerializer() {
    override fun normalize(value: Long): Int = value.coerceIn(0L, MAX_WEEKLY_AEROBIC_MINUTES.toLong()).toInt()
}

private object WeeklyStrengthSessionsSerializer : IntegralIntSerializer() {
    override fun normalize(value: Long): Int = value.coerceIn(0L, MAX_WEEKLY_STRENGTH_SESSIONS.toLong()).toInt()
}

private object WeeklyFitnessRewardPointsSerializer : IntegralIntSerializer() {
    override fun normalize(value: Long): Int = value.coerceIn(0L, MAX_WEEKLY_FITNESS_REWARD_POINTS.toLong()).toInt()
}

enum class FitnessExerciseType(val key: String, val label: String) {
    BOTH("both", "有氧 + 力量"),
    AEROBIC("aerobic", "仅有氧"),
    STRENGTH("strength", "仅力量"),
    ;

    companion object {
        fun fromKey(raw: String?): FitnessExerciseType =
            entries.firstOrNull { it.key == raw?.trim()?.lowercase() } ?: BOTH
    }
}

@Serializable
data class MealRewardSettings(
    val enabled: Boolean = false,
    @Serializable(with = MealRewardPointsSerializer::class)
    val points: Int = 5,
    val updatedAt: Long = 0L,
) {
    fun normalized(): MealRewardSettings = copy(
        points = points.coerceIn(0, MAX_MEAL_REWARD_POINTS),
        updatedAt = updatedAt.coerceAtLeast(0L),
    )
}

@Serializable
data class ExerciseTier(
    val minutes: Int,
    val points: Int,
)

val DEFAULT_EXERCISE_TIERS: List<ExerciseTier> = listOf(
    ExerciseTier(15, 5),
    ExerciseTier(30, 10),
    ExerciseTier(60, 20),
    ExerciseTier(120, 30),
)

internal class ExerciseSetting(val default: Int, val range: IntRange) {
    fun resolve(value: Int?) = (value ?: default).coerceIn(range)
    val label: String get() = "${range.first}–${range.last}"
}

fun normalizeExerciseTiers(tiers: List<ExerciseTier>): List<ExerciseTier> {
    val byMin = linkedMapOf<Int, Int>()
    for (row in tiers) {
        val m = row.minutes.coerceIn(1, 1440)
        val p = row.points.coerceIn(1, MAX_POINTS_RULE_POINTS)
        byMin[m] = p
    }
    return byMin.entries.sortedBy { it.key }.take(12).map { ExerciseTier(it.key, it.value) }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class FitnessGoalSettings(
    @Serializable(with = FitnessGoalVersionSerializer::class)
    val version: Int = 1,
    val exerciseType: String = FitnessExerciseType.BOTH.key,
    @Serializable(with = WeeklyAerobicMinutesSerializer::class)
    val weeklyAerobicMinutes: Int = 150,
    @Serializable(with = WeeklyStrengthSessionsSerializer::class)
    val weeklyStrengthSessions: Int = 2,
    @Serializable(with = WeeklyAerobicMinutesSerializer::class)
    val weeklyAerobicIdealMinutes: Int = 180,
    @Serializable(with = WeeklyStrengthSessionsSerializer::class)
    val weeklyStrengthIdealSessions: Int = 3,
    val weeklyRewardEnabled: Boolean = false,
    @Serializable(with = WeeklyFitnessRewardPointsSerializer::class)
    val weeklyRewardPoints: Int = 30,
    val rewardStartWeek: String? = null,
    val updatedAt: Long = 0L,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val dailyTiers: List<ExerciseTier>? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val dailyRateEnabled: Boolean? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val dailyUnitMinutes: Int? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val dailyUnitPoints: Int? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val anaerobicEnabled: Boolean? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val anaerobicMinMinutes: Int? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val anaerobicPoints: Int? = null,
) {
    fun resolvedExerciseType(): FitnessExerciseType = FitnessExerciseType.fromKey(exerciseType)

    fun effectiveDailyTiers(): List<ExerciseTier> {
        val clean = dailyTiers?.let(::normalizeExerciseTiers).orEmpty()
        return clean.ifEmpty { DEFAULT_EXERCISE_TIERS }
    }

    fun effectiveDailyRateEnabled(): Boolean = dailyRateEnabled ?: ExerciseScoringDefaults.dailyRateEnabled
    fun effectiveDailyUnitMinutes(): Int = ExerciseScoringDefaults.dailyUnitMinutes.resolve(dailyUnitMinutes)
    fun effectiveDailyUnitPoints(): Int = ExerciseScoringDefaults.dailyUnitPoints.resolve(dailyUnitPoints)
    fun effectiveAnaerobicEnabled(): Boolean = anaerobicEnabled ?: ExerciseScoringDefaults.anaerobicEnabled
    fun effectiveAnaerobicMinMinutes(): Int = ExerciseScoringDefaults.anaerobicMinMinutes.resolve(anaerobicMinMinutes)
    fun effectiveAnaerobicPoints(): Int = ExerciseScoringDefaults.anaerobicPoints.resolve(anaerobicPoints)

    fun normalized(): FitnessGoalSettings {
        val aeroTarget = weeklyAerobicMinutes.coerceIn(0, MAX_WEEKLY_AEROBIC_MINUTES)
        val strengthTarget = weeklyStrengthSessions.coerceIn(0, MAX_WEEKLY_STRENGTH_SESSIONS)
        val cleanTiers = dailyTiers?.let(::normalizeExerciseTiers)?.takeIf { it.isNotEmpty() }
        return copy(
            version = version.coerceAtLeast(1),
            exerciseType = resolvedExerciseType().key,
            weeklyAerobicMinutes = aeroTarget,
            weeklyStrengthSessions = strengthTarget,
            weeklyAerobicIdealMinutes = weeklyAerobicIdealMinutes.coerceIn(aeroTarget, MAX_WEEKLY_AEROBIC_MINUTES),
            weeklyStrengthIdealSessions = weeklyStrengthIdealSessions.coerceIn(strengthTarget, MAX_WEEKLY_STRENGTH_SESSIONS),
            weeklyRewardPoints = weeklyRewardPoints.coerceIn(0, MAX_WEEKLY_FITNESS_REWARD_POINTS),
            rewardStartWeek = rewardStartWeek?.takeIf { Regex("""^\d{4}-W(0[1-9]|[1-4]\d|5[0-3])$""").matches(it) },
            updatedAt = updatedAt.coerceAtLeast(0L),
            dailyTiers = cleanTiers,
            dailyRateEnabled = dailyRateEnabled,
            dailyUnitMinutes = dailyUnitMinutes?.coerceIn(ExerciseScoringDefaults.dailyUnitMinutes.range),
            dailyUnitPoints = dailyUnitPoints?.coerceIn(ExerciseScoringDefaults.dailyUnitPoints.range),
            anaerobicEnabled = anaerobicEnabled,
            anaerobicMinMinutes = anaerobicMinMinutes?.coerceIn(ExerciseScoringDefaults.anaerobicMinMinutes.range),
            anaerobicPoints = anaerobicPoints?.coerceIn(ExerciseScoringDefaults.anaerobicPoints.range),
        )
    }

    fun isWeekMet(aerobicMinutes: Int, strengthSessions: Int): Boolean {
        val aerobicMet = weeklyAerobicMinutes > 0 && aerobicMinutes >= weeklyAerobicMinutes
        val strengthMet = weeklyStrengthSessions > 0 && strengthSessions >= weeklyStrengthSessions
        return when (resolvedExerciseType()) {
            FitnessExerciseType.AEROBIC -> aerobicMet
            FitnessExerciseType.STRENGTH -> strengthMet
            FitnessExerciseType.BOTH -> aerobicMet && strengthMet
        }
    }
}

/**
 * User-controlled point settings shared by the phone and desktop clients.
 *
 * Keep the property order in these records stable.  The sync contract uses
 * canonical JSON and the same ordering is used by the desktop sample.
 */
@Serializable
data class ReflectionPointsRule(
    val enabled: Boolean = true,
    val points: Int = 15,
    val showInReflection: Boolean = false,
) {
    fun normalized() = copy(points = points.coerceIn(0, MAX_POINTS_RULE_POINTS))
}

@Serializable
data class DailyThoughtPointsRule(
    val enabled: Boolean = true,
    val points: Int = 20,
    val showInReflection: Boolean = true,
) {
    fun normalized() = copy(points = points.coerceIn(0, MAX_POINTS_RULE_POINTS))
}

@Serializable
data class LimitedPointsRule(
    val enabled: Boolean = true,
    val points: Int,
    val dailyLimit: Int,
    val showInReflection: Boolean,
) {
    fun normalized() = copy(
        points = points.coerceIn(0, MAX_POINTS_RULE_POINTS),
        dailyLimit = dailyLimit.coerceIn(0, MAX_POINTS_RULE_DAILY_LIMIT),
    )
}

/** The only new top-level object in rewards.json for the points upgrade. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PointsRules(
    val reflection: ReflectionPointsRule = ReflectionPointsRule(),
    val dailyThought: DailyThoughtPointsRule = DailyThoughtPointsRule(),
    val sedentaryRecovery: LimitedPointsRule = LimitedPointsRule(true, 5, 2, false),
    val activeStopScrolling: LimitedPointsRule = LimitedPointsRule(true, 5, 1, true),
    val focusReturn: LimitedPointsRule = LimitedPointsRule(true, 5, 1, true),
    val procrastinationStart5m: LimitedPointsRule = LimitedPointsRule(true, 5, 3, false),
    val tomorrowPlan: LimitedPointsRule = LimitedPointsRule(true, 3, 1, true),
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val updatedAt: Long = 0L,
    /** Local activation time in Unix milliseconds. Missing in older documents means opt-out. */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val autoSince: Long = 0L,
) {
    fun normalized() = copy(
        reflection = reflection.normalized(),
        dailyThought = dailyThought.normalized(),
        sedentaryRecovery = sedentaryRecovery.normalized(),
        activeStopScrolling = activeStopScrolling.normalized(),
        focusReturn = focusReturn.normalized(),
        procrastinationStart5m = procrastinationStart5m.normalized(),
        tomorrowPlan = tomorrowPlan.normalized(),
        updatedAt = updatedAt.coerceAtLeast(0L),
        autoSince = autoSince.coerceIn(0L, 253_402_300_799_999L),
    )
}

@Serializable
enum class RewardTriggerKind {
    @SerialName("manual_action") MANUAL_ACTION,
    @SerialName("todo_complete") TODO_COMPLETE,
    @SerialName("habit_checkin") HABIT_CHECKIN,
    @SerialName("plan_complete") PLAN_COMPLETE,
    @SerialName("phone_usage") PHONE_USAGE,
}

@Serializable
enum class TodoMatchScope {
    @SerialName("any") ANY,
    @SerialName("top_level") TOP_LEVEL_ONLY,
    @SerialName("subtask") SUBTASK_ONLY,
    @SerialName("pinned") PINNED_ONLY,
}

@Serializable
enum class PlanMatchScope {
    @SerialName("any") ANY,
    @SerialName("top_level") TOP_LEVEL_ONLY,
    @SerialName("subplan") SUBPLAN_ONLY,
}

@Serializable
enum class PhoneUsageMetric {
    @SerialName("unlocks_under") UNLOCKS_UNDER,
    @SerialName("screen_minutes_under") SCREEN_MINUTES_UNDER,
    @SerialName("both_under") BOTH_UNDER,
}

@Serializable
data class RewardRule(
    val id: String,
    val name: String,
    val points: Int,
    val triggerKind: RewardTriggerKind,
    val enabled: Boolean = true,
    /** Max times this rule can award per day (null = unlimited). */
    val dailyLimit: Int? = null,
    val iconKey: String = "bolt",
    // TODO_COMPLETE filters
    val todoScope: TodoMatchScope = TodoMatchScope.ANY,
    val categoryId: String? = null,
    val planId: String? = null,
    /** Comma/space/slash-separated keywords; empty = match any text. */
    val keyword: String = "",
    // HABIT_CHECKIN filter (null = any habit)
    val habitId: String? = null,
    // PLAN_COMPLETE filter
    val planScope: PlanMatchScope = PlanMatchScope.ANY,
    // PHONE_USAGE thresholds
    val usageMetric: PhoneUsageMetric = PhoneUsageMetric.UNLOCKS_UNDER,
    val maxUnlocks: Int = 25,
    val maxScreenMinutes: Int = 120,
    /** When true, only the highest-point matching tier for the same metric is awarded per day. */
    val tierGroup: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val deletedAt: Long? = null,
)

/**
 * Keep this declaration order equal to Windows `rewardItem` JSON. Legacy
 * snapshots may omit the four entitlement fields and use the defaults below.
 */
@Serializable
data class RewardItem(
    val id: String,
    val name: String,
    val cost: Int,
    val note: String = "",
    val iconKey: String = "gift",
    /** Windows-compatible catalog entitlement flag. */
    val globalUnlock: Boolean = false,
    /** Minutes granted to the shared focus peace window. */
    val durationMinutes: Int = 0,
    val enabled: Boolean = true,
    /** One-time item marker. One-off custom redemptions never enter the catalog. */
    val oneOff: Boolean = false,
    /** User-entered content for a one-off reward. */
    val content: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val deletedAt: Long? = null,
)

@Serializable
enum class RewardLedgerKind {
    @SerialName("earn") EARN,
    @SerialName("redeem") REDEEM,
    @SerialName("adjust") ADJUST,
}

@Serializable
data class RewardLedgerEntry(
    val id: String,
    val kind: RewardLedgerKind,
    /** Positive for earned points, negative for redemptions. */
    val pointsDelta: Int,
    val title: String,
    val detail: String = "",
    val ruleId: String? = null,
    val rewardItemId: String? = null,
    /** "YYYY-MM-DD" in local timezone. */
    val dayKey: String,
    /** Deterministic dedup key for linked completions & daily usage settlement. */
    val sourceKey: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val revokedAt: Long? = null,
)

// Kept in storage for old clients and ledger history, but no longer sold.
private val retiredTimeRewards = setOf(
    "reward_video_20m", "reward_game", "reward_short_video",
    "reward_interest_time", "reward_movie_break", "reward_half_day_fun",
)

@Serializable
data class RewardData(
    val version: Int = REWARD_DATA_VERSION,
    val rules: List<RewardRule> = emptyList(),
    val rewards: List<RewardItem> = emptyList(),
    val ledger: List<RewardLedgerEntry> = emptyList(),
    /** Day keys ("YYYY-MM-DD") whose phone-discipline rules have already been settled. */
    val settledUsageDays: List<String> = emptyList(),
    val mealReward: MealRewardSettings = MealRewardSettings(),
    val fitnessGoal: FitnessGoalSettings = FitnessGoalSettings(),
    /** Settled ISO weeks formatted as "YYYY-Www@v<goalVersion>" (keeps last 104). */
    val settledFitnessWeeks: List<String> = emptyList(),
    val pointsRules: PointsRules = PointsRules(),
) {
    val autoPointsEnabled: Boolean get() = pointsRules.autoSince > 0L

    fun activeRules(): List<RewardRule> = rules.filter { it.deletedAt == null }
    fun enabledRules(): List<RewardRule> = rules.filter { it.deletedAt == null && it.enabled }
    fun enabledManualRules(): List<RewardRule> = enabledRules().filter { it.triggerKind == RewardTriggerKind.MANUAL_ACTION }
    fun activeRewards(): List<RewardItem> = rewards.filter { it.deletedAt == null && it.enabled }
    fun redeemableRewards(): List<RewardItem> = activeRewards().filterNot { it.globalUnlock || it.id in retiredTimeRewards }
    fun activeLedger(): List<RewardLedgerEntry> = ledger.filter { it.revokedAt == null }

    fun availableBalance(): Int = activeLedger().sumOf { it.pointsDelta.toLong() }.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

    fun netPointsOn(dayKey: String): Int = activeLedger().filter { it.dayKey == dayKey }.sumOf { it.pointsDelta }

    fun todayEarned(dayKey: String): Int = activeLedger()
        .filter { it.dayKey == dayKey && it.pointsDelta > 0 }
        .sumOf { it.pointsDelta }

    fun todaySpent(dayKey: String): Int = activeLedger()
        .filter { it.dayKey == dayKey && it.pointsDelta < 0 }
        .sumOf { -it.pointsDelta }

    fun todayTriggerCount(ruleId: String, dayKey: String): Int = activeLedger()
        .count { it.dayKey == dayKey && it.ruleId == ruleId }
}

data class UsageMetricProgress(
    val metric: PhoneUsageMetric,
    val currentUnlocks: Int,
    val currentScreenMinutes: Int,
    /** Highest-point rule still satisfied right now, or null if all tiers exceeded. */
    val activeBestRule: RewardRule?,
    /** Next stricter target rule (if any) for reference. */
    val strictestRule: RewardRule?,
)

data class TodayUsageRewardPreview(
    val unlocks: Int,
    val screenMinutes: Int,
    val metricProgresses: List<UsageMetricProgress>,
    val projectedPoints: Int,
    val hasActiveRules: Boolean,
)
