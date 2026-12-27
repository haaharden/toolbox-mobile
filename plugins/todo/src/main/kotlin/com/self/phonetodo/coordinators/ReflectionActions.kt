package com.self.phonetodo.coordinators

import com.self.phonetodo.model.FitnessExerciseType
import com.self.phonetodo.model.JournalData
import com.self.phonetodo.model.JournalEntry
import com.self.phonetodo.model.RewardData
import kotlinx.coroutines.flow.StateFlow

interface ReflectionActions {
    val data: StateFlow<JournalData>
    val rewards: StateFlow<RewardData>

    fun saveFitnessGoalSettings(
        exerciseType: FitnessExerciseType,
        weeklyAerobicMinutes: Int,
        weeklyStrengthSessions: Int,
    )

    fun saveReflection(topicId: String, day: String, content: String, markDraftCheckin: Boolean): Boolean

    fun addNote(day: String, content: String)

    fun updateNote(initial: JournalEntry, title: String, content: String, tomorrowOneThing: String): Boolean
}
