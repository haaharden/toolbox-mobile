package com.self.phonetodo

import com.self.phonetodo.domain.ExerciseRewardEngine
import com.self.phonetodo.model.FitnessGoalSettings
import com.self.phonetodo.model.PointsRules
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.RewardLedgerEntry
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExerciseScoringCasesTest {
    @Serializable
    private data class ExerciseCase(
        val id: String,
        val goal: FitnessGoalSettings,
        val ledger: List<RewardLedgerEntry>,
        val steps: List<Step>,
    )

    @Serializable
    private data class Step(
        val day: String,
        val nowMs: Long,
        val totalMinutes: Int,
        val anaerobicMinutes: Int,
        val added: Int,
        val active: Map<String, Int>,
    )

    @Test
    fun replayDailyExerciseCases() {
        val fixture = File("contract/golden/cases/exercise-scoring.json")
        val cases = Json.decodeFromString<List<ExerciseCase>>(fixture.readText())
        val expectedIds = listOf(
            "daily-boundaries", "anaerobic-boundary", "next-day", "custom-units",
            "rate-disabled", "anaerobic-disabled", "zero-points", "legacy-tier", "revoked-rate", "integer-extremes", "partial-units",
        )
        assertEquals(expectedIds.sorted(), cases.map { it.id }.sorted())

        for (case in cases) {
            assertTrue(case.id, case.steps.isNotEmpty())
            var data = RewardData(fitnessGoal = case.goal, ledger = case.ledger, pointsRules = PointsRules(autoSince = 1L))
            case.steps.forEachIndexed { index, step ->
                val label = "${case.id} step ${index + 1}"
                val result = ExerciseRewardEngine.settleDailyExercise(
                    data, step.day, step.totalMinutes, step.anaerobicMinutes, step.nowMs,
                )
                data = result.data
                val added = result.newEntries.sumOf { it.pointsDelta }
                val active = data.ledger.filter { it.revokedAt == null }
                    .map { it.sourceKey to it.pointsDelta }.sortedBy { it.first }
                assertEquals(label, step.added to step.active.toSortedMap().toList(), added to active)
            }
        }
        println("Exercise cases (${cases.size}): ${cases.joinToString { it.id }}")
    }
}
