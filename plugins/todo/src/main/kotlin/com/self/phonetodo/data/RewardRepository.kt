package com.self.phonetodo.data

import android.content.Context
import com.self.phonetodo.domain.editedField
import com.self.phonetodo.domain.effectiveTs
import com.self.phonetodo.domain.monotonicTs
import com.self.phonetodo.domain.FitnessSettlementResult
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.PointsRulesEngine
import com.self.phonetodo.domain.ExerciseRewardEngine
import com.self.phonetodo.domain.RewardEngine
import com.self.phonetodo.model.DailyReflectionCheckin
import com.self.phonetodo.model.ExerciseScoringDefaults
import com.self.phonetodo.model.ExerciseTier
import com.self.phonetodo.model.FitnessExerciseType
import com.self.phonetodo.model.FitnessGoalSettings
import com.self.phonetodo.model.Habit
import com.self.phonetodo.model.MAX_MEAL_REWARD_POINTS
import com.self.phonetodo.model.MAX_WEEKLY_AEROBIC_MINUTES
import com.self.phonetodo.model.MAX_WEEKLY_FITNESS_REWARD_POINTS
import com.self.phonetodo.model.MAX_WEEKLY_STRENGTH_SESSIONS
import com.self.phonetodo.model.MealRecord
import com.self.phonetodo.model.MealRewardSettings
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PointsRules
import com.self.phonetodo.model.REWARD_DATA_VERSION
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.RewardItem
import com.self.phonetodo.model.RewardLedgerEntry
import com.self.phonetodo.model.RewardLedgerKind
import com.self.phonetodo.model.RewardRule
import com.self.phonetodo.model.RewardTriggerKind
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.normalizeExerciseTiers
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Stable catalog redemption keys for the cross-device ledger replay. */
internal fun catalogRewardSourceKey(rewardItemId: String, redemptionId: String): String {
    val id = redemptionId.trim().ifBlank { "legacy" }
    return "reward-redeem:${rewardItemId.trim()}:$id"
}

/** Compatibility overload for callers from the pre-entitlement Android build. */
internal fun catalogRewardSourceKey(rewardItemId: String, startedAt: Long): String =
    catalogRewardSourceKey(rewardItemId, startedAt.toString())

internal fun customRewardSourceKey(content: String, dayKey: String): String {
    val encoded = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(content.trim().toByteArray(Charsets.UTF_8))
        .take(160)
    return "custom-reward:$dayKey:$encoded"
}

private fun rewardEntitlementDetail(
    content: String,
    cost: Int,
    globalUnlock: Boolean,
    durationMinutes: Int,
    startedAt: Long,
    redemptionId: String,
    oneOff: Boolean,
    expiresAtOverride: Long? = null,
): String {
    val expiresAt = expiresAtOverride ?: if (globalUnlock && durationMinutes > 0) {
        startedAt + durationMinutes.toLong() * 60_000L
    } else {
        0L
    }
    return buildJsonObject {
        put("content", content.trim())
        put("cost", cost)
        put("globalUnlock", globalUnlock)
        put("durationMinutes", durationMinutes)
        put("startedAt", startedAt)
        put("expiresAt", expiresAt)
        put("redemptionId", redemptionId)
        put("oneOff", oneOff)
    }.toString()
}

/**
 * Returns the latest still-active shared unlock represented by the reward
 * ledger. Windows and Android both persist the entitlement payload in detail,
 * so a reward sync can restore the focus peace window without replaying a
 * redemption or changing the historical ledger.
 */
internal fun activeRewardEntitlementUntil(data: RewardData, nowMs: Long, endedAt: Long = 0L): Long =
    data.activeLedger().asSequence().mapNotNull { row ->
        runCatching {
            val detail = Json.parseToJsonElement(row.detail).jsonObject
            if (detail["globalUnlock"]?.jsonPrimitive?.booleanOrNull != true) return@runCatching null
            val startedAt = detail["startedAt"]?.jsonPrimitive?.longOrNull ?: row.createdAt
            if (endedAt > 0L && startedAt <= endedAt) return@runCatching null
            detail["expiresAt"]?.jsonPrimitive?.longOrNull
        }.getOrNull()
    }.filter { it > nowMs }.maxOrNull() ?: 0L

internal data class PointEvent(
    val prefix: String,
    val day: String,
    val title: String,
    val points: Int,
    val complete: Boolean,
    val latestDayOnly: Boolean = false,
    val source: String = prefix + "custom",
    val onceIncludingRevoked: Boolean = false,
    val stableId: String? = null,
) {
    companion object {
        fun todo(item: Todo, day: String, complete: Boolean) =
            PointEvent(
                if (complete) "todo:${item.id}:$day:" else "todo:${item.id}:",
                day,
                item.text,
                item.rewardPoints,
                complete,
                latestDayOnly = !complete,
            )

        fun plan(item: Plan, day: String, complete: Boolean) =
            PointEvent("plan:${item.id}:", day, item.title, item.rewardPoints, complete)

        fun habit(item: Habit, day: String, complete: Boolean) =
            PointEvent("habit:${item.id}:$day:", day, item.name, item.rewardPoints, complete)
    }
}

data class RewardGrantResult(
    val totalPoints: Int,
    val entries: List<RewardLedgerEntry>,
) {
    val awarded: Boolean get() = entries.isNotEmpty()
}

data class UsageSettlementResult(
    val dayKey: String,
    val alreadySettled: Boolean,
    val totalPoints: Int,
    val matchedRuleNames: List<String>,
)

class RewardRepository internal constructor(private val dataDir: File) {

    constructor(context: Context) : this(File(context.filesDir, "phone-todo-data"))

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val lock = Any()
    private val dataFile = File(dataDir.apply { mkdirs() }, "rewards.json")
    private val store = DurableJsonFile(dataFile, json, RewardData.serializer())

    private val _data = MutableStateFlow(loadInitial())
    val data: StateFlow<RewardData> = _data.asStateFlow()

    @Volatile
    var onDataMutated: ((RewardData, Boolean) -> Unit)? = null

    private fun loadInitial(): RewardData {
        // A paired commit journal is authoritative during restart recovery. Keep the
        // recovered document byte-for-byte equivalent to the committed value and do
        // catalog migration only on ordinary loads. This preserves transaction replay
        // semantics for older or imported reward snapshots.
        val recoveringPairedCommit = File(dataDir, "pending-commit.json").isFile
        val loaded = store.load()
        if (loaded == null) return RewardEngine.defaultRewardData().also(store::write)
        if (recoveringPairedCommit) return loaded
        val hasHistoricalPenalty = loaded.ledger.any {
            it.ruleId in setOf("rule_penalty_fingers", "rule_penalty_posture") ||
                it.pointsDelta < 0 && it.title in setOf("咬手指", "二郎腿")
        }
        val migrated = if (hasHistoricalPenalty) {
            RewardEngine.migrateLegacyPenaltyRules(loaded, System.currentTimeMillis())
        } else loaded
        val known = migrated.rewards.mapTo(mutableSetOf(), RewardItem::id)
        val missing = RewardEngine.defaultRewards().filter { it.id !in known }
        val next = migrated.copy(
            rewards = migrated.rewards + missing,
            pointsRules = migrated.pointsRules.normalized(),
        )
        if (next == loaded) return loaded
        return next.also(store::write)
    }

    private fun writeAtomically(next: RewardData) = store.write(next)

    private inline fun mutate(
        triggerSync: Boolean = true,
        transform: (RewardData) -> RewardData,
    ): RewardData {
        val next = synchronized(lock) {
            val current = _data.value
            val updated = transform(current).copy(version = REWARD_DATA_VERSION)
            if (updated == current) return current
            writeAtomically(updated)
            _data.value = updated
            updated
        }
        onDataMutated?.invoke(next, triggerSync)
        return next
    }

    // ─── Linked Auto-Awards (Todo / Habit / Plan) ────────────────────────────

    internal fun <T> commitWith(
        file: DurableJsonFile<T>,
        value: T,
        events: List<PointEvent>,
        now: Long,
        revokeIds: Set<String> = emptySet(),
    ): RewardGrantResult =
        applyEvents(events, now, revokeIds) { current, next ->
            if (next == current) file.write(value) else file.writePair(value, store, next)
        }

    internal fun applyEvents(
        events: List<PointEvent>,
        now: Long,
        revokeIds: Set<String> = emptySet(),
        commit: ((RewardData, RewardData) -> Unit)? = null,
    ): RewardGrantResult {
        val created = mutableListOf<RewardLedgerEntry>()
        var changed = false
        val next =
            synchronized(lock) {
                val current = _data.value
                var ledger =
                    if (revokeIds.isEmpty()) current.ledger
                    else
                        RewardEngine.normalizeLedger(
                            current.ledger.map { row ->
                                if (
                                    row.id in revokeIds &&
                                        (row.revokedAt == null || row.revokedAt == row.createdAt)
                                )
                                    row.revoke(now)
                                else row
                            }
                        )
                for (event in events) {
                    // Keep paired edits (and an explicit undo by ID) working without
                    // touching historical points while automatic scoring is paused.
                    if (!PointsRulesEngine.canAutoScore(current.pointsRules, event.day, now)) continue
                    if (event.complete) {
                        if (
                            event.points == 0 ||
                                ledger.any {
                                    (it.sourceKey == event.source ||
                                        (event.stableId != null && it.id == event.stableId)) &&
                                        (event.onceIncludingRevoked || it.revokedAt == null)
                                }
                        )
                            continue
                        val entry =
                            RewardLedgerEntry(
                                id = event.stableId ?: newId("led"),
                                kind =
                                    if (event.points > 0) RewardLedgerKind.EARN
                                    else RewardLedgerKind.ADJUST,
                                pointsDelta = event.points,
                                title = event.title,
                                sourceKey = event.source,
                                dayKey = event.day,
                                createdAt = ledger.nextAwardTimestamp(event.source, now),
                            )
                        created += entry
                        ledger = RewardEngine.normalizeLedger(ledger + entry)
                    } else {
                        val day =
                            if (event.latestDayOnly)
                                ledger
                                    .filter {
                                        it.revokedAt == null &&
                                            it.sourceKey?.startsWith(event.prefix) == true
                                    }
                                    .maxOfOrNull { it.dayKey } ?: continue
                            else null
                        ledger =
                            RewardEngine.normalizeLedger(
                                ledger.map { row ->
                                    if (
                                        (row.revokedAt == null || row.revokedAt == row.createdAt) &&
                                            row.sourceKey?.startsWith(event.prefix) == true &&
                                            // Deleted meals are replayed at startup and after sync.
                                            (!event.prefix.startsWith("meal:") || row.createdAt >= current.pointsRules.autoSince) &&
                                            (day == null || row.dayKey == day)
                                    )
                                        row.revoke(now)
                                    else row
                                }
                            )
                    }
                }
                val updated = current.copy(ledger = ledger)
                changed = updated != current
                if (commit != null) commit(current, updated) else if (changed) store.write(updated)
                _data.value = updated
                updated
            }
        if (changed && commit == null) onDataMutated?.invoke(next, true)
        return RewardGrantResult(created.sumOf { it.pointsDelta }, created)
    }

    fun applyTodoToggle(
        result: TodoToggleResult,
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = applyEvents(result.pointEvents(dayKey), nowMs)

    fun awardForTodoCompleted(
        todo: Todo,
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = applyEvents(listOf(PointEvent.todo(todo, dayKey, true)), nowMs)

    fun revokeForTodoUncompleted(
        todoId: String,
        dayKey: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): Int =
        revokePrefix(
            if (dayKey == null) "todo:$todoId:" else "todo:$todoId:$dayKey:",
            nowMs,
            dayKey == null,
        )

    fun awardForHabitChecked(
        habit: Habit,
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = applyEvents(listOf(PointEvent.habit(habit, dayKey, true)), nowMs)

    fun revokeForHabitUnchecked(
        habitId: String,
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = revokePrefix("habit:$habitId:$dayKey:", nowMs)

    fun awardForPlanCompleted(
        plan: Plan,
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = applyEvents(listOf(PointEvent.plan(plan, dayKey, true)), nowMs)

    fun revokeForPlanUncompleted(planId: String, nowMs: Long = System.currentTimeMillis()) =
        revokePrefix("plan:$planId:", nowMs)

    // ─── Meal Auto-Points & Weekly Fitness Goal Settlement ───────────────────

    fun saveMealRewardSettings(
        enabled: Boolean,
        points: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): MealRewardSettings {
        val cleanPoints = points.coerceIn(0, MAX_MEAL_REWARD_POINTS)
        var saved = MealRewardSettings(enabled = enabled, points = cleanPoints)
        mutate { cur ->
            val current = cur.mealReward.normalized()
            if (current.enabled == enabled && current.points == cleanPoints) {
                saved = current
                return@mutate cur
            }
            val updated = MealRewardSettings(
                enabled = enabled,
                points = cleanPoints,
                updatedAt = monotonicTs(nowMs, current.updatedAt),
            )
            saved = updated
            cur.copy(mealReward = updated)
        }
        return saved
    }

    fun awardForMealCreated(
        record: MealRecord,
        nowMs: Long = System.currentTimeMillis(),
    ): RewardGrantResult {
        val cfg = _data.value.mealReward.normalized()
        if (!cfg.enabled || cfg.points <= 0 || record.deletedAt != null) {
            return RewardGrantResult(0, emptyList())
        }
        val source = RewardEngine.mealLogSourceKey(record.id)
        val stableId = RewardEngine.mealLogEntryId(record.id)
        return applyEvents(
            events = listOf(
                PointEvent(
                    prefix = "meal:${record.id}:",
                    day = record.dateKey,
                    title = "记录饮食 · ${record.resolvedMealType().label}",
                    points = cfg.points,
                    complete = true,
                    source = source,
                    onceIncludingRevoked = true,
                    stableId = stableId,
                ),
            ),
            now = nowMs,
        )
    }

    fun revokeForMealDeleted(
        mealId: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Int = revokePrefix("meal:$mealId:", nowMs)

    fun saveFitnessGoalSettings(
        exerciseType: FitnessExerciseType,
        weeklyAerobicMinutes: Int,
        weeklyStrengthSessions: Int,
        weeklyAerobicIdealMinutes: Int = maxOf(weeklyAerobicMinutes, 180),
        weeklyStrengthIdealSessions: Int = maxOf(weeklyStrengthSessions, 3),
        weeklyRewardEnabled: Boolean,
        weeklyRewardPoints: Int,
        dailyTiers: List<ExerciseTier>? = null,
        dailyRateEnabled: Boolean? = null,
        dailyUnitMinutes: Int? = null,
        dailyUnitPoints: Int? = null,
        anaerobicEnabled: Boolean? = null,
        anaerobicMinMinutes: Int? = null,
        anaerobicPoints: Int? = null,
        todayKey: String = PlannerEngine.todayDayKey(System.currentTimeMillis()),
        nowMs: Long = System.currentTimeMillis(),
    ): FitnessGoalSettings {
        val aeroTarget = weeklyAerobicMinutes.coerceIn(0, MAX_WEEKLY_AEROBIC_MINUTES)
        val strengthTarget = weeklyStrengthSessions.coerceIn(0, MAX_WEEKLY_STRENGTH_SESSIONS)
        val aeroIdeal = weeklyAerobicIdealMinutes.coerceIn(aeroTarget, MAX_WEEKLY_AEROBIC_MINUTES)
        val strengthIdeal = weeklyStrengthIdealSessions.coerceIn(strengthTarget, MAX_WEEKLY_STRENGTH_SESSIONS)
        val rewardPts = weeklyRewardPoints.coerceIn(0, MAX_WEEKLY_FITNESS_REWARD_POINTS)
        val cleanTiers = dailyTiers?.let(::normalizeExerciseTiers)?.takeIf { it.isNotEmpty() }
        val currentWeek = PlannerEngine.weekKeyOfDay(todayKey)
        var saved = FitnessGoalSettings()
        mutate { cur ->
            val current = cur.fitnessGoal.normalized()
            val resolvedTiers = cleanTiers ?: current.dailyTiers
            val nextDailyRateEnabled = dailyRateEnabled ?: current.dailyRateEnabled
            val nextDailyUnitMinutes = dailyUnitMinutes?.coerceIn(ExerciseScoringDefaults.dailyUnitMinutes.range) ?: current.dailyUnitMinutes
            val nextDailyUnitPoints = dailyUnitPoints?.coerceIn(ExerciseScoringDefaults.dailyUnitPoints.range) ?: current.dailyUnitPoints
            val nextAnaerobicEnabled = anaerobicEnabled ?: current.anaerobicEnabled
            val nextAnaerobicMinMinutes = anaerobicMinMinutes?.coerceIn(ExerciseScoringDefaults.anaerobicMinMinutes.range) ?: current.anaerobicMinMinutes
            val nextAnaerobicPoints = anaerobicPoints?.coerceIn(ExerciseScoringDefaults.anaerobicPoints.range) ?: current.anaerobicPoints
            val nextStartWeek = when {
                !weeklyRewardEnabled -> current.rewardStartWeek
                !current.weeklyRewardEnabled || current.rewardStartWeek == null -> currentWeek
                else -> current.rewardStartWeek
            }
            val sameConfig =
                current.exerciseType == exerciseType.key &&
                    current.weeklyAerobicMinutes == aeroTarget &&
                    current.weeklyStrengthSessions == strengthTarget &&
                    current.weeklyAerobicIdealMinutes == aeroIdeal &&
                    current.weeklyStrengthIdealSessions == strengthIdeal &&
                    current.weeklyRewardEnabled == weeklyRewardEnabled &&
                    current.weeklyRewardPoints == rewardPts &&
                    current.rewardStartWeek == nextStartWeek &&
                    current.dailyTiers == resolvedTiers &&
                    current.dailyRateEnabled == nextDailyRateEnabled &&
                    current.dailyUnitMinutes == nextDailyUnitMinutes &&
                    current.dailyUnitPoints == nextDailyUnitPoints &&
                    current.anaerobicEnabled == nextAnaerobicEnabled &&
                    current.anaerobicMinMinutes == nextAnaerobicMinMinutes &&
                    current.anaerobicPoints == nextAnaerobicPoints
            if (sameConfig) {
                saved = current
                return@mutate cur
            }
            val updated = FitnessGoalSettings(
                version = current.version + 1,
                exerciseType = exerciseType.key,
                weeklyAerobicMinutes = aeroTarget,
                weeklyStrengthSessions = strengthTarget,
                weeklyAerobicIdealMinutes = aeroIdeal,
                weeklyStrengthIdealSessions = strengthIdeal,
                weeklyRewardEnabled = weeklyRewardEnabled,
                weeklyRewardPoints = rewardPts,
                rewardStartWeek = nextStartWeek,
                updatedAt = monotonicTs(nowMs, current.updatedAt),
                dailyTiers = resolvedTiers,
                dailyRateEnabled = nextDailyRateEnabled,
                dailyUnitMinutes = nextDailyUnitMinutes,
                dailyUnitPoints = nextDailyUnitPoints,
                anaerobicEnabled = nextAnaerobicEnabled,
                anaerobicMinMinutes = nextAnaerobicMinMinutes,
                anaerobicPoints = nextAnaerobicPoints,
            )
            saved = updated
            cur.copy(fitnessGoal = updated)
        }
        return saved
    }

    fun settleCompletedFitnessWeeks(
        checkins: List<DailyReflectionCheckin>,
        todayKey: String = PlannerEngine.todayDayKey(System.currentTimeMillis()),
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): FitnessSettlementResult {
        var result = FitnessSettlementResult(_data.value, emptyList(), emptyList())
        mutate { cur ->
            val settled = RewardEngine.settleCompletedFitnessWeeks(
                checkins = checkins,
                rewardData = cur,
                todayKey = todayKey,
                nowMs = nowMs,
                zone = zone,
            )
            result = settled
            settled.nextData
        }
        return result
    }

    fun setAutoPointsEnabled(enabled: Boolean, nowMs: Long = System.currentTimeMillis()) {
        mutate { cur ->
            if (enabled == cur.autoPointsEnabled) return@mutate cur
            cur.copy(
                pointsRules = cur.pointsRules.copy(
                    autoSince = if (enabled) nowMs.coerceAtLeast(1L) else 0L,
                    updatedAt = monotonicTs(nowMs, cur.pointsRules.updatedAt),
                ).normalized(),
            )
        }
    }

    fun savePointsRules(
        pointsRules: PointsRules,
        nowMs: Long = System.currentTimeMillis(),
    ): PointsRules {
        var saved = pointsRules.normalized()
        mutate { cur ->
            val current = cur.pointsRules.normalized()
            // A stale rule editor must not restore an earlier opt-in after a sync.
            val candidate = pointsRules.normalized().copy(updatedAt = current.updatedAt, autoSince = current.autoSince)
            if (current == candidate) {
                saved = current
                cur
            } else {
                val updated = candidate.copy(updatedAt = monotonicTs(nowMs, current.updatedAt))
                saved = updated
                cur.copy(pointsRules = updated)
            }
        }
        return saved
    }

    fun settleDailyExercise(
        dayKey: String,
        totalMinutes: Int,
        anaerobicMinutes: Int = 0,
        nowMs: Long = System.currentTimeMillis(),
    ): RewardGrantResult {
        var created = emptyList<RewardLedgerEntry>()
        mutate { cur ->
            if (cur.fitnessGoal.weeklyRewardEnabled) return@mutate cur
            val result = ExerciseRewardEngine.settleDailyExercise(cur, dayKey, totalMinutes, anaerobicMinutes, nowMs)
            created = result.newEntries
            result.data
        }
        return RewardGrantResult(created.sumOf { it.pointsDelta }, created)
    }

    private fun revokePrefix(prefix: String, now: Long, latestDayOnly: Boolean = false): Int {
        val before = data.value.activeLedger()
        applyEvents(listOf(PointEvent(prefix, "", "", 0, false, latestDayOnly)), now)
        val activeIds = data.value.activeLedger().map { it.id }.toSet()
        return before.filter { it.id !in activeIds }.sumOf { it.pointsDelta }
    }

    // ─── Phone Discipline Auto-Settlement ────────────────────────────────────

    fun settlePhoneUsageForDay(
        targetDayKey: String,
        unlocks: Int,
        screenMillis: Long,
        force: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
        hasData: Boolean = unlocks > 0 || screenMillis > 0L,
        focusUnlockGoal: Boolean = false,
    ): UsageSettlementResult {
        // Distinguish "no collected usage data" (e.g. fresh install) from a real measured 0-unlock day
        if (!hasData) {
            return UsageSettlementResult(targetDayKey, alreadySettled = true, totalPoints = 0, matchedRuleNames = emptyList())
        }
        var alreadySettled = false
        var awardedTotal = 0
        var ruleNames = emptyList<String>()

        mutate { cur ->
            if (!PointsRulesEngine.canAutoScore(cur.pointsRules, targetDayKey, nowMs) ||
                (!force && targetDayKey in cur.settledUsageDays)
            ) {
                alreadySettled = true
                return@mutate cur
            }
            val screenMinutes = (screenMillis / 60_000L).toInt().coerceAtLeast(0)
            val usagePrefix = "usage:$targetDayKey:"
            val cleanedLedger = if (force) {
                cur.ledger.map { e ->
                    if (e.revokedAt == null && e.sourceKey?.startsWith(usagePrefix) == true) {
                        e.revoke(nowMs)
                    } else {
                        e
                    }
                }
            } else {
                cur.ledger
            }
            val activeKeys = cleanedLedger.filter { it.revokedAt == null }.mapNotNull { it.sourceKey }.toSet()
            val matched = RewardEngine.evaluatePhoneUsageRules(unlocks, screenMinutes,
                RewardEngine.phoneRules(cur.rules, focusUnlockGoal))
            val newEntries = matched.mapNotNull { rule ->
                val sk = RewardEngine.usageSourceKey(targetDayKey, rule.id)
                if (sk in activeKeys) return@mapNotNull null
                RewardLedgerEntry(
                    id = newId("led"),
                    kind = RewardLedgerKind.EARN,
                    pointsDelta = rule.points,
                    title = "手机克制 · ${rule.name}",
                    detail = "$targetDayKey：解锁 $unlocks 次 · 屏幕 ${screenMinutes} 分钟",
                    ruleId = rule.id,
                    dayKey = targetDayKey,
                    sourceKey = sk,
                    createdAt = cleanedLedger.nextAwardTimestamp(sk, nowMs),
                )
            }
            awardedTotal = newEntries.sumOf { it.pointsDelta }
            ruleNames = matched.map { it.name }
            val nextSettled = (cur.settledUsageDays + targetDayKey).distinct().sorted().takeLast(180)
            cur.copy(
                ledger = RewardEngine.normalizeLedger(newEntries + cleanedLedger),
                settledUsageDays = nextSettled,
            )
        }
        return UsageSettlementResult(
            dayKey = targetDayKey,
            alreadySettled = alreadySettled,
            totalPoints = awardedTotal,
            matchedRuleNames = ruleNames,
        )
    }

    // ─── Manual Actions, Custom Bonus & Redemptions ──────────────────────────

    fun triggerManualRule(
        ruleId: String,
        dayKey: String,
        detail: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): Result<RewardLedgerEntry> {
        var entry: RewardLedgerEntry? = null
        mutate { cur ->
            val rule =
                cur.enabledRules().firstOrNull {
                    it.id == ruleId &&
                        it.triggerKind == RewardTriggerKind.MANUAL_ACTION &&
                        it.points != 0
                } ?: return Result.failure(IllegalArgumentException("未找到可用的快捷记分规则"))
            val created =
                RewardLedgerEntry(
                    id = newId("led"),
                    kind = if (rule.points > 0) RewardLedgerKind.EARN else RewardLedgerKind.ADJUST,
                    pointsDelta = rule.points,
                    title = rule.name,
                    detail = detail.trim(),
                    ruleId = rule.id,
                    dayKey = dayKey,
                    createdAt = nowMs,
                )
            entry = created
            cur.copy(ledger = RewardEngine.normalizeLedger(cur.ledger + created))
        }
        return Result.success(requireNotNull(entry))
    }

    /**
     * Award one of the shared pointsRules entries.  The source key is the
     * cross-device idempotency key and is deliberately supplied by the event
     * owner so retries, restart recovery and sync cannot create a second row.
     */
    fun awardPointsRule(
        ruleKey: String,
        dayKey: String,
        sourceKey: String,
        title: String,
        detail: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): RewardGrantResult {
        var created: RewardLedgerEntry? = null
        mutate { cur ->
            val result = PointsRulesEngine.award(
                data = cur,
                ruleKey = ruleKey,
                dayKey = dayKey,
                sourceKey = sourceKey,
                title = title,
                detail = detail,
                nowMs = nowMs,
            )
            created = result.entry
            result.data
        }
        return RewardGrantResult(
            totalPoints = created?.pointsDelta ?: 0,
            entries = created?.let(::listOf).orEmpty(),
        )
    }

    fun awardDailyThought(
        dayKey: String,
        affirmed: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): RewardGrantResult = if (!affirmed) {
        revokePointsSource(com.self.phonetodo.domain.PointsRuleKeys.dailyThought(dayKey), nowMs)
        RewardGrantResult(0, emptyList())
    } else {
        awardPointsRule(
            ruleKey = com.self.phonetodo.domain.PointsRuleKeys.DAILY_THOUGHT,
            dayKey = dayKey,
            sourceKey = com.self.phonetodo.domain.PointsRuleKeys.dailyThought(dayKey),
            title = "每日思考完成",
            detail = "$dayKey：确认已思考今日问题",
            nowMs = nowMs,
        )
    }

    /** Revoke a single stable behavior source while keeping its history. */
    fun revokePointsSource(sourceKey: String, nowMs: Long = System.currentTimeMillis()): Int =
        revokeMatching(nowMs) { cur, row ->
            row.sourceKey == sourceKey && row.revokedAt == null &&
                PointsRulesEngine.canAutoScore(cur.pointsRules, row.dayKey, nowMs)
        }

    fun awardReflection(
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = awardPointsRule(
        ruleKey = com.self.phonetodo.domain.PointsRuleKeys.REFLECTION,
        dayKey = dayKey,
        sourceKey = com.self.phonetodo.domain.PointsRuleKeys.reflection(dayKey),
        title = "反思完成",
        detail = "$dayKey：完成反思",
        nowMs = nowMs,
    )

    fun awardSedentaryRecovery(
        restStartedAt: Long,
        dayKey: String = PlannerEngine.todayDayKey(restStartedAt),
        nowMs: Long = System.currentTimeMillis(),
    ) = awardPointsRule(
        ruleKey = com.self.phonetodo.domain.PointsRuleKeys.SEDENTARY_RECOVERY,
        dayKey = dayKey,
        sourceKey = com.self.phonetodo.domain.PointsRuleKeys.sedentaryRest(restStartedAt),
        title = "久坐恢复",
        detail = "$dayKey：完成有效走动或休息",
        nowMs = nowMs,
    )

    fun awardActiveStopScrolling(
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = awardPointsRule(
        ruleKey = com.self.phonetodo.domain.PointsRuleKeys.ACTIVE_STOP_SCROLLING,
        dayKey = dayKey,
        sourceKey = com.self.phonetodo.domain.PointsRuleKeys.activeStopScrolling(dayKey),
        title = "主动结束刷屏",
        detail = "$dayKey：主动结束刷屏并离开应用",
        nowMs = nowMs,
    )

    fun awardFocusReturn(
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = awardPointsRule(
        ruleKey = com.self.phonetodo.domain.PointsRuleKeys.FOCUS_RETURN,
        dayKey = dayKey,
        sourceKey = com.self.phonetodo.domain.PointsRuleKeys.focusReturn(dayKey),
        title = "分心后回到任务",
        detail = "$dayKey：回到绑定任务",
        nowMs = nowMs,
    )

    fun awardTomorrowPlan(
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = awardPointsRule(
        ruleKey = com.self.phonetodo.domain.PointsRuleKeys.TOMORROW_PLAN,
        dayKey = dayKey,
        sourceKey = com.self.phonetodo.domain.PointsRuleKeys.tomorrowPlan(dayKey),
        title = "做出明天计划",
        detail = "$dayKey：完成明天计划",
        nowMs = nowMs,
    )

    fun addCustomBonus(
        title: String,
        points: Int,
        detail: String = "",
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Result<RewardLedgerEntry> {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return Result.failure(IllegalArgumentException("名称不能为空"))
        if (points == 0) return Result.failure(IllegalArgumentException("积分不能为零"))
        val entry = RewardLedgerEntry(
            id = newId("led"),
            kind = if (points > 0) RewardLedgerKind.EARN else RewardLedgerKind.ADJUST,
            pointsDelta = points,
            title = cleanTitle,
            detail = detail.trim(),
            dayKey = dayKey,
            createdAt = nowMs,
        )
        mutate { c -> c.copy(ledger = RewardEngine.normalizeLedger(listOf(entry) + c.ledger)) }
        return Result.success(entry)
    }

    fun redeemReward(
        rewardItemId: String,
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
        entitlementStartAt: Long = nowMs,
        entitlementExpiresAt: Long? = null,
        redemptionId: String? = null,
    ): Result<RewardLedgerEntry> {
        val stableRedemptionId = redemptionId?.trim().takeUnless { it.isNullOrBlank() } ?: nowMs.toString()
        val sourceKey = catalogRewardSourceKey(rewardItemId, stableRedemptionId)
        var entry: RewardLedgerEntry? = null
        mutate { cur ->
            val item =
                cur.activeRewards().firstOrNull { it.id == rewardItemId && it.cost > 0 }
                    ?: return Result.failure(IllegalArgumentException("未找到可用奖励"))
            cur.activeLedger().firstOrNull { it.sourceKey == sourceKey }?.let {
                entry = it
                return@mutate cur
            }
            if (cur.availableBalance() < item.cost)
                return Result.failure(IllegalStateException("积分不足"))
            val created =
                RewardLedgerEntry(
                    id = newId("led"),
                    kind = RewardLedgerKind.REDEEM,
                    pointsDelta = -item.cost,
                    title = item.name,
                    detail = if (item.globalUnlock || item.oneOff || item.content.isNotBlank()) {
                        rewardEntitlementDetail(
                            content = item.content,
                            cost = item.cost,
                            globalUnlock = item.globalUnlock,
                            durationMinutes = item.durationMinutes.coerceAtLeast(0),
                            startedAt = entitlementStartAt,
                            redemptionId = sourceKey,
                            oneOff = item.oneOff,
                            expiresAtOverride = entitlementExpiresAt,
                        )
                    } else item.note,
                    rewardItemId = item.id,
                    dayKey = dayKey,
                    sourceKey = sourceKey,
                    createdAt = nowMs,
                )
            entry = created
            cur.copy(ledger = RewardEngine.normalizeLedger(cur.ledger + created))
        }
        return Result.success(requireNotNull(entry))
    }

    fun redeemPoints(
        cost: Int,
        title: String,
        detail: String = "",
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
        sourceKey: String? = null,
    ): Result<RewardLedgerEntry> {
        if (cost <= 0) return Result.failure(IllegalArgumentException("兑换积分必须大于 0"))
        var entry: RewardLedgerEntry? = null
        mutate { cur ->
            if (sourceKey != null) {
                val existing = cur.activeLedger().firstOrNull { it.sourceKey == sourceKey }
                if (existing != null) {
                    entry = existing
                    return@mutate cur
                }
            }
            if (cur.availableBalance() < cost) {
                return Result.failure(IllegalStateException("积分不足"))
            }
            val created =
                RewardLedgerEntry(
                    id = newId("led"),
                    kind = RewardLedgerKind.REDEEM,
                    pointsDelta = -cost,
                    title = title.trim(),
                    detail = detail.trim(),
                    ruleId = null,
                    rewardItemId = null,
                    sourceKey = sourceKey,
                    dayKey = dayKey,
                    createdAt = nowMs,
                )
            entry = created
            cur.copy(ledger = RewardEngine.normalizeLedger(cur.ledger + created))
        }
        return Result.success(requireNotNull(entry))
    }

    /** One-time reward request. It is consumed from the ledger and never added to the catalog. */
    fun redeemCustomReward(
        title: String,
        cost: Int,
        globalUnlock: Boolean,
        durationMinutes: Int,
        dayKey: String,
        idempotencyKey: String,
        nowMs: Long = System.currentTimeMillis(),
        entitlementStartAt: Long = nowMs,
        entitlementExpiresAt: Long? = null,
    ): Result<RewardLedgerEntry> {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return Result.failure(IllegalArgumentException("奖励内容不能为空"))
        val duration = durationMinutes.coerceIn(0, 24 * 60)
        if (globalUnlock && duration <= 0) {
            return Result.failure(IllegalArgumentException("全局解除时长需大于 0"))
        }
        val sourceKey = customRewardSourceKey(cleanTitle, dayKey)
        // Legacy Android builds keyed custom rewards by a caller UUID. Preserve
        // their same-day/content idempotency when migrating to the Windows key.
        data.value.activeLedger().firstOrNull {
            it.kind == RewardLedgerKind.REDEEM && it.dayKey == dayKey && it.title == cleanTitle &&
                it.sourceKey?.startsWith("custom-reward:") == true
        }?.let { return Result.success(it) }
        return redeemPoints(
            cost = cost,
            title = cleanTitle,
            detail = rewardEntitlementDetail(
                content = cleanTitle,
                cost = cost,
                globalUnlock = globalUnlock,
                durationMinutes = duration,
                startedAt = entitlementStartAt,
                redemptionId = sourceKey,
                oneOff = true,
                expiresAtOverride = entitlementExpiresAt,
            ),
            dayKey = dayKey,
            nowMs = nowMs,
            sourceKey = sourceKey,
        )
    }

    fun revokeEntry(entryId: String, nowMs: Long = System.currentTimeMillis()): Boolean =
        revokeMatching(nowMs) { _, row -> row.id == entryId } > 0

    fun revokeEntries(entryIds: Collection<String>, nowMs: Long = System.currentTimeMillis()): Int {
        if (entryIds.isEmpty()) return 0
        val idSet = entryIds.toSet()
        return revokeMatching(nowMs) { _, row -> row.id in idSet }
    }

    private fun revokeMatching(nowMs: Long, matches: (RewardData, RewardLedgerEntry) -> Boolean): Int {
        var count = 0
        mutate { cur ->
            val next = cur.ledger.map { e ->
                if (matches(cur, e) && (e.revokedAt == null || (e.sourceKey != null && e.revokedAt == e.createdAt))) {
                    count++
                    e.revoke(nowMs)
                } else {
                    e
                }
            }
            if (count == 0) cur else cur.copy(ledger = RewardEngine.normalizeLedger(next))
        }
        return count
    }

    // ─── Dynamic Rule & Reward Pool CRUD ─────────────────────────────────────

    fun saveRule(rule: RewardRule, nowMs: Long = System.currentTimeMillis()): RewardRule =
        persistRule(rule, null, nowMs) ?: rule

    internal fun saveRule(initial: RewardRule?, draft: RewardRule): RewardRule? =
        persistRule(draft, initial, System.currentTimeMillis())

    private fun persistRule(rule: RewardRule, initial: RewardRule?, nowMs: Long): RewardRule? {
        if (rule.name.isBlank()) return null
        if (rule.points == 0) return null
        if (rule.triggerKind == RewardTriggerKind.PHONE_USAGE && rule.points <= 0) return null
        val clean = rule.copy(
            id = rule.id.ifBlank { newId("rule") },
            name = rule.name.trim(),
            points = rule.points,
            dailyLimit = rule.dailyLimit?.takeIf { it > 0 },
            maxUnlocks = rule.maxUnlocks.coerceIn(1, 500),
            maxScreenMinutes = rule.maxScreenMinutes.coerceIn(5, 1440),
        )
        var saved: RewardRule? = null
        mutate { cur ->
            val current = cur.rules.firstOrNull { it.id == clean.id }
            if (current?.deletedAt != null) return@mutate cur
            if (current == null) {
                if (initial != null) return@mutate cur
                val created = clean.copy(createdAt = nowMs, updatedAt = nowMs, deletedAt = null)
                saved = created
                return@mutate cur.copy(rules = cur.rules + created)
            }
            val draft = if (initial == null) clean else {
                current.copy(
                    name = editedField(initial.name.trim(), clean.name, current.name),
                    points = editedField(initial.points, clean.points, current.points),
                    triggerKind = editedField(initial.triggerKind, clean.triggerKind, current.triggerKind),
                    dailyLimit = editedField(initial.dailyLimit?.takeIf { it > 0 }, clean.dailyLimit, current.dailyLimit),
                    iconKey = editedField(initial.iconKey, clean.iconKey, current.iconKey),
                    todoScope = editedField(initial.todoScope, clean.todoScope, current.todoScope),
                    categoryId = editedField(initial.categoryId, clean.categoryId, current.categoryId),
                    planId = editedField(initial.planId, clean.planId, current.planId),
                    keyword = editedField(initial.keyword.trim(), clean.keyword, current.keyword),
                    habitId = editedField(initial.habitId, clean.habitId, current.habitId),
                    planScope = editedField(initial.planScope, clean.planScope, current.planScope),
                    usageMetric = editedField(initial.usageMetric, clean.usageMetric, current.usageMetric),
                    maxUnlocks = editedField(initial.maxUnlocks.coerceIn(1, 500), clean.maxUnlocks, current.maxUnlocks),
                    maxScreenMinutes = editedField(initial.maxScreenMinutes.coerceIn(5, 1440), clean.maxScreenMinutes, current.maxScreenMinutes),
                    tierGroup = editedField(initial.tierGroup, clean.tierGroup, current.tierGroup),
                )
            }
            val normalized = draft.copy(createdAt = current.createdAt, updatedAt = current.updatedAt, deletedAt = null)
            if (normalized == current) {
                saved = current
                return@mutate cur
            }
            val updated = normalized.copy(updatedAt = monotonicTs(nowMs, current.effectiveTs()))
            saved = updated
            cur.copy(rules = cur.rules.map { if (it.id == current.id) updated else it })
        }
        return saved
    }

    fun toggleRuleEnabled(ruleId: String, enabled: Boolean, nowMs: Long = System.currentTimeMillis()) {
        mutate { cur ->
            cur.copy(
                rules = cur.rules.map { r ->
                    if (r.id == ruleId && r.deletedAt == null && r.enabled != enabled) {
                        r.copy(enabled = enabled, updatedAt = monotonicTs(nowMs, r.effectiveTs()))
                    } else r
                },
            )
        }
    }

    fun deleteRule(ruleId: String, nowMs: Long = System.currentTimeMillis()) {
        mutate { cur ->
            cur.copy(
                rules = cur.rules.map { r ->
                    if (r.id == ruleId && r.deletedAt == null) {
                        val at = monotonicTs(nowMs, r.effectiveTs())
                        r.copy(deletedAt = at, updatedAt = at)
                    } else r
                },
            )
        }
    }

    fun saveRewardItem(item: RewardItem, nowMs: Long = System.currentTimeMillis()): RewardItem =
        persistRewardItem(item, null, nowMs) ?: item

    internal fun saveRewardItem(initial: RewardItem?, draft: RewardItem): RewardItem? =
        persistRewardItem(draft, initial, System.currentTimeMillis())

    private fun persistRewardItem(item: RewardItem, initial: RewardItem?, nowMs: Long): RewardItem? {
        val clean = item.copy(
            id = item.id.ifBlank { newId("rew") },
            name = item.name.trim(),
            cost = item.cost.coerceIn(1, 99999),
            note = item.note.trim(),
            durationMinutes = item.durationMinutes.coerceAtLeast(0),
            content = item.content.trim(),
        )
        var saved: RewardItem? = null
        mutate { cur ->
            val current = cur.rewards.firstOrNull { it.id == clean.id }
            if (current?.deletedAt != null) return@mutate cur
            if (current == null) {
                if (initial != null) return@mutate cur
                val created = clean.copy(createdAt = nowMs, updatedAt = nowMs, deletedAt = null)
                saved = created
                return@mutate cur.copy(rewards = cur.rewards + created)
            }
            val draft = if (initial == null) clean else {
                current.copy(
                    name = editedField(initial.name.trim(), clean.name, current.name),
                    cost = editedField(initial.cost.coerceIn(1, 99999), clean.cost, current.cost),
                    note = editedField(initial.note.trim(), clean.note, current.note),
                    iconKey = editedField(initial.iconKey, clean.iconKey, current.iconKey),
                    enabled = editedField(initial.enabled, clean.enabled, current.enabled),
                    globalUnlock = editedField(initial.globalUnlock, clean.globalUnlock, current.globalUnlock),
                    durationMinutes = editedField(initial.durationMinutes, clean.durationMinutes, current.durationMinutes),
                    oneOff = editedField(initial.oneOff, clean.oneOff, current.oneOff),
                    content = editedField(initial.content.trim(), clean.content, current.content),
                )
            }
            val normalized = draft.copy(createdAt = current.createdAt, updatedAt = current.updatedAt, deletedAt = null)
            if (normalized == current) {
                saved = current
                return@mutate cur
            }
            val updated = normalized.copy(updatedAt = monotonicTs(nowMs, current.effectiveTs()))
            saved = updated
            cur.copy(rewards = cur.rewards.map { if (it.id == current.id) updated else it })
        }
        return saved
    }

    fun deleteRewardItem(itemId: String, nowMs: Long = System.currentTimeMillis()) {
        mutate { cur ->
            cur.copy(
                rewards = cur.rewards.map { item ->
                    if (item.id == itemId && item.deletedAt == null) {
                        val at = monotonicTs(nowMs, item.effectiveTs())
                        item.copy(deletedAt = at, updatedAt = at)
                    } else item
                },
            )
        }
    }

    internal fun driveReplace(expected: RewardData, next: RewardData) {
        if (expected == next) return
        synchronized(lock) {
            check(_data.value == expected)
            writeAtomically(next)
            _data.value = next
        }
        onDataMutated?.invoke(next, false)
    }

    fun mergeFromSync(incoming: RewardData, nowMs: Long = System.currentTimeMillis()): RewardData {
        val result = synchronized(lock) {
            val current = _data.value
            val merged = RewardEngine.mergeForSync(current, incoming, nowMs)
            if (RewardEngine.isSemanticallyEqual(current, merged)) return current
            writeAtomically(merged)
            _data.value = merged
            merged
        }
        onDataMutated?.invoke(result, false)
        return result
    }

    // Reserve revokedAt == createdAt for deduplication markers on source-linked entries.
    private fun RewardLedgerEntry.revoke(nowMs: Long): RewardLedgerEntry =
        copy(revokedAt = if (sourceKey == null || nowMs > createdAt) nowMs else createdAt + 1)

    private fun List<RewardLedgerEntry>.nextAwardTimestamp(source: String, nowMs: Long): Long =
        maxOf(nowMs, asSequence().filter { it.sourceKey == source && (it.revokedAt ?: 0L) > it.createdAt }.mapNotNull { it.revokedAt }.maxOrNull() ?: nowMs)

    private fun newId(prefix: String): String =
        "${prefix}_${UUID.randomUUID().toString().replace("-", "").take(10)}"
}
