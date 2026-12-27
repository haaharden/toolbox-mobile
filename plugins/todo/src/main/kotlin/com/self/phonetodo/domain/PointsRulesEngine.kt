package com.self.phonetodo.domain

import com.self.phonetodo.model.LimitedPointsRule
import com.self.phonetodo.model.PointsRules
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.RewardLedgerEntry
import com.self.phonetodo.model.RewardLedgerKind

/** Stable identifiers and source-key constructors for the points upgrade. */
object PointsRuleKeys {
    const val REFLECTION = "reflection"
    const val DAILY_THOUGHT = "dailyThought"
    const val SEDENTARY_RECOVERY = "sedentaryRecovery"
    const val ACTIVE_STOP_SCROLLING = "activeStopScrolling"
    const val FOCUS_RETURN = "focusReturn"
    const val PROCRASTINATION_START_5M = "procrastinationStart5m"
    const val TOMORROW_PLAN = "tomorrowPlan"

    fun reflection(dayKey: String) = "reflection:$dayKey"
    fun dailyThought(dayKey: String) = "daily-thought:$dayKey"
    fun sedentaryRest(restStartedAt: Long) = "sedentary-rest:$restStartedAt"
    fun focusStart5m(todoId: String, startedAt: Long) = "focus-start-5m:$todoId:$startedAt"
    fun activeStopScrolling(dayKey: String) = "behavior:active-stop-scrolling:$dayKey"
    fun focusReturn(dayKey: String) = "behavior:focus-return:$dayKey"
    fun tomorrowPlan(dayKey: String) = "tomorrow-plan:$dayKey"
}

data class PointsRuleAward(
    val data: RewardData,
    val entry: RewardLedgerEntry?,
) {
    val awarded: Boolean get() = entry != null
}

/** Pure idempotent evaluator used by both UI callbacks and background retries. */
object PointsRulesEngine {
    fun canAutoScore(settings: PointsRules, dayKey: String, nowMs: Long): Boolean =
        settings.autoSince in 1L..nowMs && (dayKey.isEmpty() || dayKey >= PlannerEngine.todayDayKey(settings.autoSince))

    fun rule(pointsRules: PointsRules, key: String): LimitedPointsRule? = when (key) {
        PointsRuleKeys.SEDENTARY_RECOVERY -> pointsRules.sedentaryRecovery
        PointsRuleKeys.ACTIVE_STOP_SCROLLING -> pointsRules.activeStopScrolling
        PointsRuleKeys.FOCUS_RETURN -> pointsRules.focusReturn
        PointsRuleKeys.PROCRASTINATION_START_5M -> pointsRules.procrastinationStart5m
        PointsRuleKeys.TOMORROW_PLAN -> pointsRules.tomorrowPlan
        else -> null
    }

    fun enabled(pointsRules: PointsRules, key: String): Boolean = pointsRules.autoSince > 0L && when (key) {
        PointsRuleKeys.REFLECTION -> pointsRules.reflection.enabled
        PointsRuleKeys.DAILY_THOUGHT -> pointsRules.dailyThought.enabled
        else -> rule(pointsRules, key)?.enabled == true
    }

    fun points(pointsRules: PointsRules, key: String): Int = when (key) {
        PointsRuleKeys.REFLECTION -> pointsRules.reflection.points
        PointsRuleKeys.DAILY_THOUGHT -> pointsRules.dailyThought.points
        else -> rule(pointsRules, key)?.points ?: 0
    }

    fun dailyLimit(pointsRules: PointsRules, key: String): Int? = rule(pointsRules, key)?.dailyLimit

    fun award(
        data: RewardData,
        ruleKey: String,
        dayKey: String,
        sourceKey: String,
        title: String,
        detail: String = "",
        nowMs: Long,
    ): PointsRuleAward {
        val settings = data.pointsRules.normalized()
        if (!canAutoScore(settings, dayKey, nowMs) || !enabled(settings, ruleKey)) {
            return PointsRuleAward(data.copy(pointsRules = settings), null)
        }
        val points = points(settings, ruleKey)
        if (points <= 0 || sourceKey.isBlank()) return PointsRuleAward(data.copy(pointsRules = settings), null)
        if (data.ledger.any { it.sourceKey == sourceKey && it.revokedAt == null }) {
            return PointsRuleAward(data.copy(pointsRules = settings), null)
        }
        val limit = dailyLimit(settings, ruleKey)
        if (limit != null && limit > 0) {
            val prefix = when {
                sourceKey.startsWith("behavior:") -> sourceKey.substringBeforeLast(':') + ':'
                ruleKey == PointsRuleKeys.PROCRASTINATION_START_5M -> "focus-start-5m:"
                ruleKey == PointsRuleKeys.SEDENTARY_RECOVERY -> "sedentary-rest:"
                else -> null
            }
            val used = data.ledger.count { entry ->
                entry.revokedAt == null && entry.dayKey == dayKey && (
                    entry.ruleId == ruleKey ||
                        entry.ruleId == "points-rule:$ruleKey" ||
                        (prefix != null && entry.sourceKey?.startsWith(prefix) == true) ||
                        entry.sourceKey == sourceKey
                    )
            }
            if (used >= limit) {
                return PointsRuleAward(data.copy(pointsRules = settings), null)
            }
        }
        val priorRevokedMax = data.ledger
            .filter { it.sourceKey == sourceKey && it.revokedAt != null }
            .maxOfOrNull { it.revokedAt!! }
        val effectiveCreatedAt = maxOf(nowMs.coerceAtLeast(0L), (priorRevokedMax ?: -1L) + 1L)
        val entryId = if (priorRevokedMax == null) "points:$sourceKey" else "points:$sourceKey:$effectiveCreatedAt"
        val entry = RewardLedgerEntry(
            id = entryId,
            kind = RewardLedgerKind.EARN,
            pointsDelta = points,
            title = title.trim().ifEmpty { ruleKey },
            detail = detail.trim(),
            ruleId = ruleKey,
            dayKey = dayKey,
            sourceKey = sourceKey,
            createdAt = effectiveCreatedAt,
        )
        return PointsRuleAward(
            data = data.copy(
                pointsRules = settings,
                ledger = RewardEngine.normalizeLedger(data.ledger + entry),
            ),
            entry = entry,
        )
    }
}
