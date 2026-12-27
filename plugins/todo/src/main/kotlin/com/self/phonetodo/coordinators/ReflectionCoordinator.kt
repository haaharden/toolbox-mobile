package com.self.phonetodo.coordinators

import com.self.phonetodo.data.JournalRepository
import com.self.phonetodo.data.RewardRepository
import com.self.phonetodo.domain.isReflectionCompleted
import com.self.phonetodo.model.DailyReflectionCheckin
import com.self.phonetodo.model.FitnessExerciseType
import com.self.phonetodo.model.JournalData
import com.self.phonetodo.model.JournalEntry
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

    fun saveDailyCheckin(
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
        return ReflectionCheckinOutcome(wasCompleted = wasCompleted, saved = saved)
    }

    override fun saveFitnessGoalSettings(
        exerciseType: FitnessExerciseType,
        weeklyAerobicMinutes: Int,
        weeklyStrengthSessions: Int,
    ) {
        rewardRepository.saveExerciseGoal(exerciseType, weeklyAerobicMinutes, weeklyStrengthSessions)
    }

    override fun saveReflection(topicId: String, day: String, content: String, markDraftCheckin: Boolean): Boolean =
        journalRepository.saveReflection(
            topicId = topicId,
            day = day,
            content = content,
            markDraftCheckin = markDraftCheckin,
        )

    override fun addNote(day: String, content: String) {
        checkNotNull(journalRepository.addEntry(dateKey = day, content = content.trim()))
    }

    override fun updateNote(initial: JournalEntry, title: String, content: String, tomorrowOneThing: String): Boolean {
        return journalRepository.updateEntry(initial.id, expected = initial) { current ->
            current.copy(title = title.trim(), content = content.trimEnd(), tomorrowOneThing = tomorrowOneThing.trim())
        } != null
    }
}
