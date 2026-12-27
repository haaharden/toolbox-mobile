package com.self.phonetodo.domain

import com.self.phonetodo.model.DEFAULT_EXERCISE_TIERS
import com.self.phonetodo.model.ExerciseTier
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.RewardLedgerEntry
import com.self.phonetodo.model.RewardLedgerKind
import com.self.phonetodo.model.normalizeExerciseTiers

data class ExerciseRewardSettlement(
    val data: RewardData,
    val newEntries: List<RewardLedgerEntry>,
)

/** Daily cumulative-minute tiers (unified across Windows & Android). A later tier only contributes its difference. */
object ExerciseRewardEngine {
    val defaultTiers: List<Pair<Int, Int>> = DEFAULT_EXERCISE_TIERS.map { it.minutes to it.points }

    fun settleDay(
        data: RewardData,
        dayKey: String,
        totalMinutes: Int,
        nowMs: Long,
        tiers: List<Pair<Int, Int>> = data.fitnessGoal.effectiveDailyTiers().map { it.minutes to it.points },
    ): ExerciseRewardSettlement {
        if (!PointsRulesEngine.canAutoScore(data.pointsRules, dayKey, nowMs)) {
            return ExerciseRewardSettlement(data, emptyList())
        }
        val clean = totalMinutes.coerceAtLeast(0)
        val ordered = normalizeExerciseTiers(tiers.map { ExerciseTier(it.first, it.second) })
        if (ordered.isEmpty() || clean <= 0) return ExerciseRewardSettlement(data, emptyList())
        val already = data.ledger
            .filter {
                it.revokedAt == null &&
                    it.sourceKey?.startsWith("exercise-day:$dayKey:") == true &&
                    it.sourceKey != "exercise-day:$dayKey:anaerobic"
            }
            .sumOf { it.pointsDelta }
        val tier = ordered.lastOrNull { clean >= it.minutes } ?: return ExerciseRewardSettlement(data, emptyList())
        val delta = (tier.points - already).coerceAtLeast(0)
        if (delta <= 0) return ExerciseRewardSettlement(data, emptyList())
        val source = "exercise-day:$dayKey:tier:${tier.minutes}"
        if (data.ledger.any { it.sourceKey == source && it.revokedAt == null }) {
            return ExerciseRewardSettlement(data, emptyList())
        }
        val entry = RewardLedgerEntry(
            id = "points:$source",
            kind = RewardLedgerKind.EARN,
            pointsDelta = delta,
            title = "运动分钟奖励",
            detail = "$dayKey：累计运动 $clean 分钟",
            dayKey = dayKey,
            sourceKey = source,
            createdAt = nowMs.coerceAtLeast(0L),
        )
        return ExerciseRewardSettlement(
            data.copy(ledger = RewardEngine.normalizeLedger(data.ledger + entry)),
            listOf(entry),
        )
    }

    /**
     * Unified daily exercise scoring (Windows & Android):
     * 1) Daily rate: +dailyUnitPoints per dailyUnitMinutes of total movement (cumulative diff per day).
     * 2) Anaerobic bonus: +anaerobicPoints once per day when anaerobicMinutes >= anaerobicMinMinutes.
     */
    fun settleDailyExercise(
        data: RewardData,
        dayKey: String,
        totalMinutes: Int,
        anaerobicMinutes: Int,
        nowMs: Long,
    ): ExerciseRewardSettlement {
        if (!PointsRulesEngine.canAutoScore(data.pointsRules, dayKey, nowMs)) {
            return ExerciseRewardSettlement(data, emptyList())
        }
        val goal = data.fitnessGoal.normalized()
        val cleanTotal = totalMinutes.coerceAtLeast(0)
        val cleanAnaerobic = anaerobicMinutes.coerceAtLeast(0)
        val created = mutableListOf<RewardLedgerEntry>()
        var ledger = data.ledger

        val prefix = "exercise-day:$dayKey:"
        val bonusKey = "${prefix}anaerobic"
        val award = exerciseAward(cleanTotal, cleanAnaerobic, goal) {
            ledger.filter {
                it.revokedAt == null && it.sourceKey?.startsWith(prefix) == true && it.sourceKey != bonusKey
            }.sumOf { it.pointsDelta }
        }

        fun grant(points: Int, source: String, title: String, detail: String) {
            if (points <= 0 || ledger.any { it.sourceKey == source && it.revokedAt == null }) return
            val entry = RewardLedgerEntry(
                id = "points:$source",
                kind = RewardLedgerKind.EARN,
                pointsDelta = points,
                title = title,
                detail = detail,
                dayKey = dayKey,
                sourceKey = source,
                createdAt = nowMs.coerceAtLeast(0L),
            )
            created += entry
            ledger = RewardEngine.normalizeLedger(ledger + entry)
        }
        grant(award.ratePoints, "${prefix}rate:${award.rateMinutes}", "每日运动", "$dayKey：累计运动 $cleanTotal 分钟")
        grant(award.bonusPoints, bonusKey, "无氧运动", "$dayKey：无氧 $cleanAnaerobic 分钟")

        if (created.isEmpty()) return ExerciseRewardSettlement(data, emptyList())
        return ExerciseRewardSettlement(data.copy(ledger = ledger), created)
    }
}
