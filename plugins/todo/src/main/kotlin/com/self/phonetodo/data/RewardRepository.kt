package com.self.phonetodo.data

import android.content.Context
import com.self.phonetodo.domain.monotonicTs
import com.self.phonetodo.domain.RewardEngine
import com.self.phonetodo.model.FitnessExerciseType
import com.self.phonetodo.model.MAX_WEEKLY_AEROBIC_MINUTES
import com.self.phonetodo.model.MAX_WEEKLY_STRENGTH_SESSIONS
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.RewardItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Compatibility store for synced history. Legacy rule flags and balances are data only.
 * The weekly exercise goal shares this file and remains independently editable.
 */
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
        val known = loaded.rewards.mapTo(mutableSetOf(), RewardItem::id)
        val missing = RewardEngine.defaultRewards().filter { it.id !in known }
        val next = loaded.copy(
            rewards = loaded.rewards + missing,
            pointsRules = loaded.pointsRules.normalized(),
        )
        if (next == loaded) return loaded
        return next.also(store::write)
    }

    private fun writeAtomically(next: RewardData) = store.write(next)

    fun saveExerciseGoal(
        exerciseType: FitnessExerciseType,
        weeklyAerobicMinutes: Int,
        weeklyStrengthSessions: Int,
        now: Long = System.currentTimeMillis(),
    ) {
        val next = synchronized(lock) {
            val current = _data.value
            val goal = current.fitnessGoal
            val minutes = weeklyAerobicMinutes.coerceIn(0, MAX_WEEKLY_AEROBIC_MINUTES)
            val sessions = weeklyStrengthSessions.coerceIn(0, MAX_WEEKLY_STRENGTH_SESSIONS)
            val draft = goal.copy(
                exerciseType = exerciseType.key,
                weeklyAerobicMinutes = minutes,
                weeklyStrengthSessions = sessions,
                weeklyAerobicIdealMinutes = maxOf(minutes, goal.weeklyAerobicIdealMinutes),
                weeklyStrengthIdealSessions = maxOf(sessions, goal.weeklyStrengthIdealSessions),
            )
            if (draft == goal) return
            val updated = current.copy(
                fitnessGoal = draft.copy(version = goal.version + 1, updatedAt = monotonicTs(now, goal.updatedAt)),
            )
            writeAtomically(updated)
            _data.value = updated
            updated
        }
        onDataMutated?.invoke(next, true)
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
}
