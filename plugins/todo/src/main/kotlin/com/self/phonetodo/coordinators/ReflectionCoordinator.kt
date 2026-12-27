package com.self.phonetodo.coordinators

import com.self.phonetodo.data.JournalRepository
import com.self.phonetodo.data.RewardRepository
import com.self.phonetodo.domain.isReflectionCompleted
import com.self.phonetodo.model.DailyReflectionCheckin
import com.self.phonetodo.model.FitnessExerciseType
import com.self.phonetodo.model.JournalData
import com.self.phonetodo.model.ReflectionTopic
import com.self.phonetodo.model.RewardData
import kotlinx.coroutines.flow.StateFlow

data class ReflectionCheckinOutcome(
    val wasCompleted: Boolean,
    val saved: DailyReflectionCheckin,
)

class ReflectionCoordinator(
    private val journalRepository: JournalRepository,
    private val rewardRepository: RewardRepository,
) : ReflectionActions {
    override val data: StateFlow<JournalData>
        get() = journalRepository.data

    override val rewards: StateFlow<RewardData>
        get() = rewardRepository.data

    override fun saveDailyCheckinWithExercise(
        day: String,
        breathSeverity: Int?,
        aerobicMinutes: Int?,
        anaerobicMinutes: Int?,
        exerciseItems: String,
        strengthDone: Boolean?,
        markCompleted: Boolean,
    ) {
        journalRepository.saveDailyCheckinWithExercise(
            day,
            breathSeverity,
            aerobicMinutes,
            anaerobicMinutes,
            exerciseItems,
            strengthDone,
            markCompleted,
        )
    }

    fun saveDailyCheckinAndSettle(
        day: String,
        breathSeverity: Int?,
        aerobicMinutes: Int?,
        anaerobicMinutes: Int?,
        exerciseItems: String,
        strengthDone: Boolean?,
        markCompleted: Boolean,
    ): ReflectionCheckinOutcome {
        val wasCompleted = isReflectionCompleted(journalRepository.data.value, day)
        val inferredStrength = strengthDone ?: if (anaerobicMinutes != null) anaerobicMinutes > 0 else null
        val saved = checkNotNull(
            journalRepository.saveDailyCheckinWithExercise(
                dateKey = day,
                breathSeverity = breathSeverity,
                aerobicMinutes = aerobicMinutes,
                anaerobicMinutes = anaerobicMinutes,
                exerciseItems = exerciseItems,
                strengthDone = inferredStrength,
                markCompleted = markCompleted,
            ),
        )
        if (markCompleted) rewardRepository.awardReflection(day)
        val exerciseMinutes = (aerobicMinutes ?: 0) + (anaerobicMinutes ?: 0)
        if (exerciseMinutes > 0 || (anaerobicMinutes ?: 0) > 0) {
            rewardRepository.settleDailyExercise(day, exerciseMinutes, anaerobicMinutes ?: 0)
        }
        return ReflectionCheckinOutcome(wasCompleted = wasCompleted, saved = saved)
    }

    override fun saveDailyThought(day: String, question: String, answer: String) {
        journalRepository.saveDailyThought(
            day = day,
            question = question,
            answer = answer,
            rewards = rewardRepository,
        )
    }

    override fun saveFitnessGoalSettings(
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
        rewardRepository.settleCompletedFitnessWeeks(journalRepository.data.value.dailyCheckins, todayKey)
    }

    override fun saveReflection(topicId: String, day: String, content: String, markDraftCheckin: Boolean): Boolean =
        journalRepository.saveReflection(
            topicId = topicId,
            day = day,
            content = content,
            rewards = rewardRepository,
            markDraftCheckin = markDraftCheckin,
        )

    override fun addNote(day: String, content: String) {
        checkNotNull(journalRepository.addEntry(dateKey = day, content = content.trim()))
    }

    override fun saveTomorrowPlan(day: String, text: String) {
        journalRepository.saveTomorrowPlan(day, text, rewardRepository)
    }

    override fun saveTopic(draft: ReflectionTopic) {
        journalRepository.saveTopic(draft)
    }

    override fun updateTopic(topicId: String, transform: (ReflectionTopic) -> ReflectionTopic) {
        journalRepository.updateTopic(topicId, edit = transform)
    }

    override fun deleteTopic(topicId: String) {
        journalRepository.deleteTopic(topicId)
    }

    override fun orderTopics(ids: List<String>) {
        journalRepository.orderTopics(ids)
    }
}
