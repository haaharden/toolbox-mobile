package com.self.phonetodo.coordinators

import com.self.phonetodo.data.JournalRepository
import com.self.phonetodo.data.RewardRepository
import com.self.phonetodo.data.SettingsRepository
import com.self.phonetodo.data.UsageRepository
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.PointsRulesEngine
import com.self.phonetodo.model.FitnessExerciseType
import com.self.phonetodo.model.PointsRules
import com.self.phonetodo.model.RewardItem
import com.self.phonetodo.model.RewardLedgerEntry
import com.self.phonetodo.model.RewardRule

class RewardCoordinator(
    private val rewardRepository: RewardRepository,
    private val journalRepository: JournalRepository,
    private val usageRepository: UsageRepository,
    private val settingsRepository: SettingsRepository,
    private val focusUnlockGoalEnabled: () -> Boolean,
) {
    @Volatile
    private var settlingFitness = false

    fun settleCompletedFitnessWeeks(nowMs: Long = System.currentTimeMillis()): Int {
        if (settlingFitness || !rewardRepository.data.value.autoPointsEnabled) return 0
        settlingFitness = true
        return try {
            val todayKey = PlannerEngine.todayDayKey(nowMs)
            val result = rewardRepository.settleCompletedFitnessWeeks(
                checkins = journalRepository.data.value.dailyCheckins,
                todayKey = todayKey,
                nowMs = nowMs,
            )
            result.newEntries.sumOf { it.pointsDelta }
        } finally {
            settlingFitness = false
        }
    }

    fun settleYesterdayPhoneRewards(force: Boolean = false, nowMs: Long = System.currentTimeMillis()): Int {
        settingsRepository.updateFocus(rewardRepository, nowMs)
        val todayKey = PlannerEngine.todayDayKey(nowMs)
        val yesterdayKey = PlannerEngine.shiftDayKey(todayKey, -1L)
        if (!PointsRulesEngine.canAutoScore(rewardRepository.data.value.pointsRules, yesterdayKey, nowMs)) return 0
        val overview = usageRepository.refresh(nowMs)
        val result = rewardRepository.settlePhoneUsageForDay(
            targetDayKey = yesterdayKey,
            unlocks = overview.yesterdayUnlocks,
            screenMillis = overview.yesterdayScreenMillis,
            force = force,
            nowMs = nowMs,
            hasData = overview.hasYesterdayData,
            focusUnlockGoal = focusUnlockGoalEnabled(),
        )
        return result.totalPoints
    }

    fun saveUnifiedExerciseRules(
        weeklyAerobicMinutes: Int,
        dailyRateEnabled: Boolean,
        dailyUnitMinutes: Int,
        dailyUnitPoints: Int,
        anaerobicEnabled: Boolean,
        anaerobicMinMinutes: Int,
        anaerobicPoints: Int,
        todayKey: String,
    ) {
        settleCompletedFitnessWeeks()
        rewardRepository.saveFitnessGoalSettings(
            exerciseType = FitnessExerciseType.AEROBIC,
            weeklyAerobicMinutes = weeklyAerobicMinutes,
            weeklyStrengthSessions = 0,
            weeklyAerobicIdealMinutes = weeklyAerobicMinutes,
            weeklyStrengthIdealSessions = 0,
            weeklyRewardEnabled = false,
            weeklyRewardPoints = 0,
            dailyRateEnabled = dailyRateEnabled,
            dailyUnitMinutes = dailyUnitMinutes,
            dailyUnitPoints = dailyUnitPoints,
            anaerobicEnabled = anaerobicEnabled,
            anaerobicMinMinutes = anaerobicMinMinutes,
            anaerobicPoints = anaerobicPoints,
            todayKey = todayKey,
        )
    }

    fun saveFitnessGoalSettings(
        exerciseType: FitnessExerciseType,
        weeklyAerobicMinutes: Int,
        weeklyStrengthSessions: Int,
        weeklyRewardEnabled: Boolean,
        weeklyRewardPoints: Int,
        todayKey: String,
    ) {
        rewardRepository.saveFitnessGoalSettings(
            exerciseType = exerciseType,
            weeklyAerobicMinutes = weeklyAerobicMinutes,
            weeklyStrengthSessions = weeklyStrengthSessions,
            weeklyRewardEnabled = weeklyRewardEnabled,
            weeklyRewardPoints = weeklyRewardPoints,
            todayKey = todayKey,
        )
        settleCompletedFitnessWeeks()
    }

    fun saveMealRewardSettings(enabled: Boolean, points: Int) {
        rewardRepository.saveMealRewardSettings(enabled, points)
    }

    fun setAutoPointsEnabled(enabled: Boolean) {
        rewardRepository.setAutoPointsEnabled(enabled)
    }

    fun savePointsRules(rules: PointsRules) {
        rewardRepository.savePointsRules(rules)
    }

    fun saveRule(initial: RewardRule?, rule: RewardRule): RewardRule? = rewardRepository.saveRule(initial, rule)

    fun toggleRuleEnabled(id: String, enabled: Boolean) {
        rewardRepository.toggleRuleEnabled(id, enabled)
    }

    fun deleteRule(id: String) {
        rewardRepository.deleteRule(id)
    }

    fun saveRewardItem(initial: RewardItem?, draft: RewardItem): RewardItem? =
        rewardRepository.saveRewardItem(initial, draft)

    fun deleteRewardItem(id: String) {
        rewardRepository.deleteRewardItem(id)
    }

    fun addCustomBonus(title: String, points: Int, detail: String, todayKey: String): Result<RewardLedgerEntry> =
        rewardRepository.addCustomBonus(title, points, detail, todayKey)

    fun revokeEntry(entryId: String): Boolean = rewardRepository.revokeEntry(entryId)
}
