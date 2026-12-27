package com.self.phonetodo.coordinators

import com.self.phonetodo.model.FitnessExerciseType
import com.self.phonetodo.model.JournalData
import com.self.phonetodo.model.ReflectionTopic
import com.self.phonetodo.model.RewardData
import kotlinx.coroutines.flow.StateFlow

interface ReflectionActions {
    val data: StateFlow<JournalData>
    val rewards: StateFlow<RewardData>

    fun saveDailyCheckinWithExercise(
        day: String,
        breathSeverity: Int?,
        aerobicMinutes: Int?,
        anaerobicMinutes: Int?,
        exerciseItems: String,
        strengthDone: Boolean?,
        markCompleted: Boolean,
    )

    fun saveDailyThought(day: String, question: String, answer: String)

    fun saveFitnessGoalSettings(
        exerciseType: FitnessExerciseType,
        weeklyAerobicMinutes: Int,
        weeklyStrengthSessions: Int,
        weeklyRewardEnabled: Boolean,
        weeklyRewardPoints: Int,
        todayKey: String,
    )

    fun saveReflection(topicId: String, day: String, content: String, markDraftCheckin: Boolean): Boolean

    fun addNote(day: String, content: String)

    fun saveTomorrowPlan(day: String, text: String)

    fun saveTopic(draft: ReflectionTopic)

    fun updateTopic(topicId: String, transform: (ReflectionTopic) -> ReflectionTopic)

    fun deleteTopic(topicId: String)

    fun orderTopics(ids: List<String>)
}
