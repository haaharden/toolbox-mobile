package com.self.phonetodo.domain

import com.self.phonetodo.model.DailyReflectionCheckin
import com.self.phonetodo.model.FitnessExerciseType
import com.self.phonetodo.model.FitnessGoalSettings
import com.self.phonetodo.model.Habit
import com.self.phonetodo.model.MealRewardSettings
import com.self.phonetodo.model.PhoneUsageMetric
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PlanMatchScope
import com.self.phonetodo.model.PointsRules
import com.self.phonetodo.model.REWARD_DATA_VERSION
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.RewardItem
import com.self.phonetodo.model.RewardLedgerEntry
import com.self.phonetodo.model.RewardLedgerKind
import com.self.phonetodo.model.RewardRule
import com.self.phonetodo.model.RewardTriggerKind
import com.self.phonetodo.model.TodayUsageRewardPreview
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.TodoMatchScope
import com.self.phonetodo.model.UsageMetricProgress
import java.time.Instant
import java.time.ZoneId

data class FitnessSettlementResult(
    val nextData: RewardData,
    val newEntries: List<RewardLedgerEntry>,
    val settledWeekKeys: List<String>,
)

/**
 * Pure, deterministic ADHD-friendly reward rule evaluator & sync merger.
 * Depends strictly on `com.self.phonetodo.model` (enforced by ArchitectureGuardTest).
 */
object RewardEngine {

    private const val LEDGER_MAX_ENTRIES = 600
    private const val SETTLED_FITNESS_WEEKS_MAX = 104
    private val SETTLED_WEEK_REGEX = Regex("""^\d{4}-W\d{2}(@v\d+)?$""")
    private val mealRewardOrder = compareBy(MealRewardSettings::updatedAt).thenComparator { a, b ->
        compareSyncPayload(a.normalized(), b.normalized(), MealRewardSettings.serializer())
    }
    private val fitnessGoalOrder = compareBy(FitnessGoalSettings::updatedAt).thenComparator { a, b ->
        compareSyncPayload(a.normalized(), b.normalized(), FitnessGoalSettings.serializer())
    }
    private val pointsRulesOrder = compareBy(PointsRules::updatedAt).thenComparator { a, b ->
        compareSyncPayload(a.normalized(), b.normalized(), PointsRules.serializer())
    }
    private val ruleOutputOrder = compareBy(RewardRule::createdAt).thenBy(RewardRule::id)
    private val ruleOrder = syncRecordOrder(RewardRule.serializer(), RewardRule::deletedAt) {
        maxOf(it.createdAt, it.updatedAt, it.deletedAt ?: 0L)
    }
    private val rewardOrder = syncRecordOrder(RewardItem.serializer(), RewardItem::deletedAt) {
        maxOf(it.createdAt, it.updatedAt, it.deletedAt ?: 0L)
    }
    private val ledgerOrder = compareBy(RewardLedgerEntry::createdAt).thenBy(RewardLedgerEntry::id)
    private val ledgerOutputOrder = compareByDescending(RewardLedgerEntry::createdAt).thenBy(RewardLedgerEntry::id)
    private val ledgerPayloadOrder = compareBy(RewardLedgerEntry::createdAt).thenComparator { a, b ->
        compareSyncPayload(a.copy(revokedAt = null), b.copy(revokedAt = null), RewardLedgerEntry.serializer())
    }

    fun disableLegacyAutoRules(data: RewardData, now: Long): RewardData = data.copy(rules = data.rules.map { rule ->
        if (rule.deletedAt == null && rule.enabled && (
                rule.triggerKind in setOf(RewardTriggerKind.TODO_COMPLETE, RewardTriggerKind.HABIT_CHECKIN, RewardTriggerKind.PLAN_COMPLETE) ||
                    rule.id in setOf("rule_penalty_fingers", "rule_penalty_posture")
                )
        ) {
            rule.copy(enabled = false, updatedAt = monotonicTs(now, rule.effectiveTs()))
        } else rule
    })

    /**
     * Upgrade helper for a caller that explicitly opts into the new behavior.
     * It disables only the two legacy negative rules and adds positive repair
     * actions. Existing ledger rows are copied unchanged.
     */
    fun migrateLegacyPenaltyRules(data: RewardData, now: Long): RewardData {
        val replacements = listOf(
            RewardRule("rule_repair_fingers", "发现并停下咬手指", 5, RewardTriggerKind.MANUAL_ACTION, dailyLimit = 2, iconKey = "check", createdAt = 5L),
            RewardRule("rule_repair_posture", "完成姿势修正", 5, RewardTriggerKind.MANUAL_ACTION, dailyLimit = 2, iconKey = "check", createdAt = 6L),
        )
        val ids = data.rules.mapTo(mutableSetOf(), RewardRule::id)
        val updated = data.rules.map { rule ->
            if (rule.id in setOf("rule_penalty_fingers", "rule_penalty_posture") && rule.deletedAt == null) {
                val at = monotonicTs(now, rule.effectiveTs())
                rule.copy(enabled = false, updatedAt = at)
            } else rule
        } + replacements.filter { it.id !in ids }
        return data.copy(rules = updated.sortedWith(ruleOutputOrder))
    }

    fun mergeForSync(local: RewardData, remote: RewardData, now: Long): RewardData =
        disableLegacyAutoRules(merge(local, remote, now), now)

    fun defaultRewardData(): RewardData = RewardData(
        version = REWARD_DATA_VERSION,
        rules = defaultRules(),
        rewards = defaultRewards(),
        ledger = emptyList(),
        settledUsageDays = emptyList(),
    )

    // Match desktop's stable timestamps and merge order from the very first save.
    fun defaultRules(): List<RewardRule> = (listOf(
        // 1. One-tap Manual Actions (ADHD-friendly: reward starting & studying!)
        RewardRule(
            id = "rule_manual_study",
            name = "今日学习 25 分钟",
            points = 20,
            triggerKind = RewardTriggerKind.MANUAL_ACTION,
            dailyLimit = null,
            iconKey = "study",
            createdAt = 1L,
        ),
        RewardRule(
            id = "rule_manual_start",
            name = "克服拖延启动 5 分钟",
            points = 10,
            triggerKind = RewardTriggerKind.MANUAL_ACTION,
            dailyLimit = null,
            iconKey = "bolt",
            createdAt = 2L,
        ),
        RewardRule(
            id = "rule_manual_exercise",
            name = "运动 / 活动身体",
            points = 20,
            triggerKind = RewardTriggerKind.MANUAL_ACTION,
            dailyLimit = null,
            iconKey = "fitness",
            createdAt = 3L,
        ),
        RewardRule(
            id = "rule_manual_putdown",
            name = "按时放下手机",
            points = 15,
            triggerKind = RewardTriggerKind.MANUAL_ACTION,
            dailyLimit = null,
            iconKey = "phone",
            createdAt = 4L,
        ),
        RewardRule("rule_penalty_fingers", "咬手指", -5, RewardTriggerKind.MANUAL_ACTION, enabled = false, iconKey = "alert", createdAt = 1L),
        RewardRule("rule_penalty_posture", "二郎腿", -5, RewardTriggerKind.MANUAL_ACTION, enabled = false, iconKey = "alert", createdAt = 1L),
    ) + defaultPhoneUsageRules()).sortedWith(ruleOutputOrder)

    fun defaultRewards(): List<RewardItem> = defaultCatalogItems()

    fun parseKeywords(raw: String): List<String> = raw
        .split(",", "，", "/", "|", "、", "\n", " ")
        .map { it.trim() }
        .filter { it.isNotEmpty() }

    fun matchTodoRules(
        todo: Todo,
        data: RewardData,
        dayKey: String,
    ): List<RewardRule> {
        val activeLedger = data.activeLedger()
        return data.enabledRules()
            .filter { it.triggerKind == RewardTriggerKind.TODO_COMPLETE && it.points > 0 }
            .filter { rule ->
                val scopeOk = when (rule.todoScope) {
                    TodoMatchScope.ANY -> true
                    TodoMatchScope.TOP_LEVEL_ONLY -> todo.parentId == null
                    TodoMatchScope.SUBTASK_ONLY -> todo.parentId != null
                    TodoMatchScope.PINNED_ONLY -> todo.pinned
                }
                if (!scopeOk) return@filter false
                if (!rule.categoryId.isNullOrBlank() && todo.categoryId != rule.categoryId) return@filter false
                if (!rule.planId.isNullOrBlank() && todo.planId != rule.planId) return@filter false
                val kws = parseKeywords(rule.keyword)
                if (kws.isNotEmpty() && kws.none { kw -> todo.text.contains(kw, ignoreCase = true) }) {
                    return@filter false
                }
                val limit = rule.dailyLimit
                if (limit != null && limit > 0) {
                    val used = activeLedger.count { it.dayKey == dayKey && it.ruleId == rule.id && it.pointsDelta > 0 }
                    if (used >= limit) return@filter false
                }
                true
            }
    }

    fun matchHabitRules(
        habit: Habit,
        data: RewardData,
        dayKey: String,
    ): List<RewardRule> {
        val activeLedger = data.activeLedger()
        return data.enabledRules()
            .filter { it.triggerKind == RewardTriggerKind.HABIT_CHECKIN && it.points > 0 }
            .filter { rule ->
                if (!rule.habitId.isNullOrBlank() && rule.habitId != habit.id) return@filter false
                val limit = rule.dailyLimit
                if (limit != null && limit > 0) {
                    val used = activeLedger.count { it.dayKey == dayKey && it.ruleId == rule.id && it.pointsDelta > 0 }
                    if (used >= limit) return@filter false
                }
                true
            }
    }

    fun matchPlanRules(
        plan: Plan,
        data: RewardData,
        dayKey: String,
    ): List<RewardRule> {
        val activeLedger = data.activeLedger()
        return data.enabledRules()
            .filter { it.triggerKind == RewardTriggerKind.PLAN_COMPLETE && it.points > 0 }
            .filter { rule ->
                val scopeOk = when (rule.planScope) {
                    PlanMatchScope.ANY -> true
                    PlanMatchScope.TOP_LEVEL_ONLY -> plan.parentId == null
                    PlanMatchScope.SUBPLAN_ONLY -> plan.parentId != null
                }
                if (!scopeOk) return@filter false
                val kws = parseKeywords(rule.keyword)
                if (kws.isNotEmpty() && kws.none { kw -> plan.title.contains(kw, ignoreCase = true) }) {
                    return@filter false
                }
                val limit = rule.dailyLimit
                if (limit != null && limit > 0) {
                    val used = activeLedger.count { it.dayKey == dayKey && it.ruleId == rule.id && it.pointsDelta > 0 }
                    if (used >= limit) return@filter false
                }
                true
            }
    }

    fun ruleSatisfiesUsage(rule: RewardRule, unlocks: Int, screenMinutes: Int): Boolean = when (rule.usageMetric) {
        PhoneUsageMetric.UNLOCKS_UNDER -> unlocks <= rule.maxUnlocks
        PhoneUsageMetric.SCREEN_MINUTES_UNDER -> screenMinutes <= rule.maxScreenMinutes
        PhoneUsageMetric.BOTH_UNDER -> unlocks <= rule.maxUnlocks && screenMinutes <= rule.maxScreenMinutes
    }

    /**
     * Evaluates all enabled [RewardTriggerKind.PHONE_USAGE] rules for a completed day.
     * Rules with `tierGroup == true` compete within the same [PhoneUsageMetric] and only the
     * highest-point satisfied tier is awarded (preventing double-counting while still offering a
     * softer fallback tier for ADHD users).
     */
    fun evaluatePhoneUsageRules(
        unlocks: Int,
        screenMinutes: Int,
        rules: List<RewardRule>,
    ): List<RewardRule> {
        val candidates = rules.filter {
            it.deletedAt == null &&
                it.enabled &&
                it.triggerKind == RewardTriggerKind.PHONE_USAGE &&
                it.points > 0 &&
                ruleSatisfiesUsage(it, unlocks, screenMinutes)
        }
        val tiered = candidates.filter { it.tierGroup }
        val stacked = candidates.filter { !it.tierGroup }

        val bestPerMetric = tiered
            .groupBy { it.usageMetric }
            .values
            .mapNotNull { group ->
                group.maxWithOrNull(
                    compareBy<RewardRule> { it.points }
                        .thenByDescending { -it.maxUnlocks }
                        .thenByDescending { -it.maxScreenMinutes },
                )
            }

        return (bestPerMetric + stacked).sortedBy { it.createdAt }
    }

    private val defaultUnlockIds = usageTierDefaults.getValue(PhoneUsageMetric.UNLOCKS_UNDER).tiers.map { it.id }.toSet()

    fun phoneRules(rules: List<RewardRule>, focusUnlockGoal: Boolean): List<RewardRule> =
        if (!focusUnlockGoal) rules else rules.filterNot { it.id in defaultUnlockIds }

    fun buildTodayUsagePreview(
        unlocks: Int,
        screenMillis: Long,
        rules: List<RewardRule>,
    ): TodayUsageRewardPreview {
        val screenMinutes = (screenMillis / 60_000L).toInt().coerceAtLeast(0)
        val usageRules = rules.filter {
            it.deletedAt == null &&
                it.enabled &&
                it.triggerKind == RewardTriggerKind.PHONE_USAGE &&
                it.points > 0
        }
        if (usageRules.isEmpty()) {
            return TodayUsageRewardPreview(
                unlocks = unlocks,
                screenMinutes = screenMinutes,
                metricProgresses = emptyList(),
                projectedPoints = 0,
                hasActiveRules = false,
            )
        }

        val winning = evaluatePhoneUsageRules(unlocks, screenMinutes, usageRules)
        val winningByMetric = winning.groupBy { it.usageMetric }

        val progresses = listOf(
            PhoneUsageMetric.UNLOCKS_UNDER,
            PhoneUsageMetric.SCREEN_MINUTES_UNDER,
            PhoneUsageMetric.BOTH_UNDER,
        ).mapNotNull { metric ->
            val group = usageRules.filter { it.usageMetric == metric }
            if (group.isEmpty()) return@mapNotNull null
            val activeBest = winningByMetric[metric]?.maxByOrNull { it.points }
            val strictest = when (metric) {
                PhoneUsageMetric.UNLOCKS_UNDER -> group.minByOrNull { it.maxUnlocks }
                PhoneUsageMetric.SCREEN_MINUTES_UNDER -> group.minByOrNull { it.maxScreenMinutes }
                PhoneUsageMetric.BOTH_UNDER -> group.maxByOrNull { it.points }
            }
            UsageMetricProgress(
                metric = metric,
                currentUnlocks = unlocks,
                currentScreenMinutes = screenMinutes,
                activeBestRule = activeBest,
                strictestRule = strictest,
            )
        }

        return TodayUsageRewardPreview(
            unlocks = unlocks,
            screenMinutes = screenMinutes,
            metricProgresses = progresses,
            projectedPoints = winning.sumOf { it.points },
            hasActiveRules = true,
        )
    }

    fun isSemanticallyEqual(a: RewardData, b: RewardData): Boolean = a == b

    fun mergeSettledFitnessWeeks(local: List<String>, remote: List<String>): List<String> =
        (local + remote)
            .filter { SETTLED_WEEK_REGEX.matches(it) }
            .groupBy { it.substringBefore('@') }
            .values
            .map { entries ->
                entries.minWith(
                    compareBy<String>(
                        { entry -> entry.substringAfter("@v", "").toIntOrNull() ?: Int.MAX_VALUE },
                        { it },
                    ),
                )
            }
            .sortedBy { it.substringBefore('@') }
            .takeLast(SETTLED_FITNESS_WEEKS_MAX)

    fun isFitnessWeekSettled(data: RewardData, weekKey: String): Boolean {
        if (data.settledFitnessWeeks.any { it.substringBefore('@') == weekKey }) return true
        val sk = fitnessWeekSourceKey(weekKey)
        val idPrefix = "fitness-week:$weekKey:"
        return data.ledger.any {
            it.sourceKey == sk || it.sourceKey?.startsWith("$sk:") == true || it.id.startsWith(idPrefix)
        }
    }

    /**
     * Settles completed ISO weeks (Monday–Sunday) strictly before [todayKey] starting at
     * `fitnessGoal.rewardStartWeek`. Idempotent by weekKey and goal version; never recalculates
     * weeks already settled or completed before the latest goal modification week.
     */
    fun settleCompletedFitnessWeeks(
        checkins: List<DailyReflectionCheckin>,
        rewardData: RewardData,
        todayKey: String,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): FitnessSettlementResult {
        val goal = rewardData.fitnessGoal.normalized()
        val autoSince = rewardData.pointsRules.autoSince
        if (autoSince !in 1L..nowMs || !goal.weeklyRewardEnabled || goal.weeklyRewardPoints <= 0) {
            return FitnessSettlementResult(rewardData, emptyList(), emptyList())
        }
        val startWeek = goal.rewardStartWeek
            ?: return FitnessSettlementResult(rewardData, emptyList(), emptyList())
        val currentWeek = PlannerEngine.weekKeyOfDay(todayKey)
        if (startWeek >= currentWeek) {
            return FitnessSettlementResult(rewardData, emptyList(), emptyList())
        }
        val goalWeek = PlannerEngine.weekKeyOfDay(
            Instant.ofEpochMilli(maxOf(autoSince, goal.updatedAt)).atZone(zone).toLocalDate().toString(),
        )

        val candidateWeeks = checkins
            .asSequence()
            .filter { it.deletedAt == null }
            .mapNotNull { runCatching { PlannerEngine.weekKeyOfDay(it.dateKey) }.getOrNull() }
            .filter { it >= startWeek && it < currentWeek }
            .distinct()
            .sorted()
            .toList()
            .takeLast(SETTLED_FITNESS_WEEKS_MAX)

        val newEntries = mutableListOf<RewardLedgerEntry>()
        val newMarkers = mutableListOf<String>()
        val settledWeeks = mutableListOf<String>()
        for (weekKey in candidateWeeks) {
            if (isFitnessWeekSettled(rewardData, weekKey)) continue
            if (goalWeek > weekKey) continue
            val range = PlannerEngine.weekDateRange(weekKey)
            val progress = JournalEngine.weeklyExerciseProgress(checkins, range.startDay, goal)
            if (!progress.goalMet) continue
            val summary = when (goal.resolvedExerciseType()) {
                FitnessExerciseType.BOTH -> "有氧 ${progress.aerobicMinutes} 分钟 · 力量 ${progress.strengthSessions} 次"
                FitnessExerciseType.AEROBIC -> "有氧 ${progress.aerobicMinutes} 分钟"
                FitnessExerciseType.STRENGTH -> "力量 ${progress.strengthSessions} 次"
            }
            newEntries += RewardLedgerEntry(
                id = fitnessWeekEntryId(weekKey, goal.version),
                kind = RewardLedgerKind.EARN,
                pointsDelta = goal.weeklyRewardPoints,
                title = "每周运动目标 · $weekKey",
                detail = "${progress.weekStartDay} 至 ${progress.weekEndDay} · $summary · 目标 v${goal.version}",
                ruleId = null,
                rewardItemId = null,
                dayKey = progress.weekEndDay,
                sourceKey = fitnessWeekSourceKey(weekKey),
                createdAt = nowMs,
                revokedAt = null,
            )
            newMarkers += "$weekKey@v${goal.version}"
            settledWeeks += weekKey
        }
        if (newEntries.isEmpty()) {
            return FitnessSettlementResult(rewardData, emptyList(), emptyList())
        }
        val next = rewardData.copy(
            ledger = normalizeLedger(newEntries + rewardData.ledger),
            settledFitnessWeeks = mergeSettledFitnessWeeks(rewardData.settledFitnessWeeks, newMarkers),
        )
        return FitnessSettlementResult(next, newEntries, settledWeeks)
    }

    fun merge(local: RewardData, remote: RewardData, nowMs: Long = System.currentTimeMillis()): RewardData {
        val cutoff = nowMs - SyncMerger.TOMBSTONE_TTL_MS
        val mergedMealReward = maxOf(local.mealReward.normalized(), remote.mealReward.normalized(), mealRewardOrder)
        val mergedFitnessGoal = maxOf(local.fitnessGoal.normalized(), remote.fitnessGoal.normalized(), fitnessGoalOrder)
        val mergedPointsRules = maxOf(local.pointsRules.normalized(), remote.pointsRules.normalized(), pointsRulesOrder)
        return RewardData(
            version = REWARD_DATA_VERSION,
            rules = mergeSyncRecords(local.rules, remote.rules, RewardRule::id, RewardRule::deletedAt, cutoff, ruleOrder)
                .sortedWith(ruleOutputOrder),
            rewards = mergeSyncRecords(local.rewards, remote.rewards, RewardItem::id, RewardItem::deletedAt, cutoff, rewardOrder)
                .sortedWith(compareBy(RewardItem::createdAt).thenBy(RewardItem::id)),
            ledger = normalizeLedger(local.ledger + remote.ledger),
            settledUsageDays = (local.settledUsageDays + remote.settledUsageDays).distinct().sorted().takeLast(180),
            mealReward = mergedMealReward,
            fitnessGoal = mergedFitnessGoal,
            settledFitnessWeeks = mergeSettledFitnessWeeks(local.settledFitnessWeeks, remote.settledFitnessWeeks),
            pointsRules = mergedPointsRules,
        )
    }

    fun normalizeLedger(entries: List<RewardLedgerEntry>): List<RewardLedgerEntry> {
        val byId = entries.groupBy { it.id }.values.map { versions ->
            val winner = versions.maxWith(ledgerPayloadOrder)
            val revokedAt = versions.mapNotNull { entry ->
                entry.revokedAt?.takeIf { entry.sourceKey == null || it != entry.createdAt }
            }.maxOrNull()
            winner.copy(revokedAt = revokedAt)
        }
        val undoBySource = mutableMapOf<String, Long>()
        for (entry in byId) {
            val source = entry.sourceKey ?: continue
            val revokedAt = entry.revokedAt ?: continue
            // Only a revocation later than creation can propagate to other IDs.
            if (revokedAt > entry.createdAt) undoBySource.merge(source, revokedAt, ::maxOf)
        }
        val retained = byId.sortedWith(ledgerOutputOrder).take(LEDGER_MAX_ENTRIES)
        val activeSources = mutableSetOf<String>()
        return retained.sortedWith(ledgerOrder).map { entry ->
            val source = entry.sourceKey
            if (source == null) return@map entry
            val undo = undoBySource[source]
            val revokedAt = entry.revokedAt
            when {
                undo != null && entry.createdAt < undo -> entry.copy(revokedAt = undo)
                revokedAt != null && revokedAt != entry.createdAt -> entry
                activeSources.add(source) -> entry.copy(revokedAt = null)
                else -> entry.copy(revokedAt = entry.createdAt)
            }
        }.sortedWith(ledgerOutputOrder)
    }

    fun todoSourceKey(todoId: String, dayKey: String, ruleId: String): String =
        "todo:$todoId:$dayKey:$ruleId"

    fun habitSourceKey(habitId: String, dayKey: String, ruleId: String): String =
        "habit:$habitId:$dayKey:$ruleId"

    fun planSourceKey(planId: String, ruleId: String): String =
        "plan:$planId:$ruleId"

    fun usageSourceKey(dayKey: String, ruleId: String): String =
        "usage:$dayKey:$ruleId"

    fun mealLogSourceKey(mealId: String): String = "meal:$mealId:log"

    fun mealLogEntryId(mealId: String): String = "meal-log:$mealId"

    fun fitnessWeekSourceKey(weekKey: String): String = "fitness-week:$weekKey"

    fun fitnessWeekEntryId(weekKey: String, goalVersion: Int): String = "fitness-week:$weekKey:v$goalVersion"
}
