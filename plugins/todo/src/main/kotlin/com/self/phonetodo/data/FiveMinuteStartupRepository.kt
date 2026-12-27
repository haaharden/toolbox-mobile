package com.self.phonetodo.data

import com.self.phonetodo.domain.FiveMinuteStartupEngine
import com.self.phonetodo.domain.FiveMinuteStartupSession
import com.self.phonetodo.domain.PointsRuleKeys
import com.self.phonetodo.model.RewardLedgerEntry
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/** Device-local startup timer. Only its earned ledger row is shared by sync. */
class FiveMinuteStartupRepository internal constructor(
    private val dataDir: File,
    private val rewards: RewardRepository,
) {
    constructor(context: android.content.Context, rewards: RewardRepository) : this(File(context.filesDir, "phone-todo-data"), rewards)

    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; prettyPrint = true }
    private val store = DurableJsonFile(File(dataDir.apply { mkdirs() }, "five-minute-startup.json"), json, FiveMinuteStartupSession.serializer())
    private val _session = MutableStateFlow(store.load())
    val session: StateFlow<FiveMinuteStartupSession?> = _session.asStateFlow()
    @Volatile private var appVisible = false
    @Volatile var onAwaitingChoice: ((FiveMinuteStartupSession) -> Unit)? = null

    fun setAppVisible(visible: Boolean) {
        appVisible = visible
    }

    @Synchronized
    fun start(todoId: String, startedAt: Long = System.currentTimeMillis()): FiveMinuteStartupSession {
        val current = _session.value
        if (current != null && current.status in setOf(
                com.self.phonetodo.domain.FiveMinuteStartupStatus.RUNNING,
                com.self.phonetodo.domain.FiveMinuteStartupStatus.CHOOSE_NEXT,
            )
        ) return current
        return FiveMinuteStartupEngine.start(todoId, startedAt).also(::save)
    }

    @Synchronized
    fun tick(dayKey: String, nowMs: Long = System.currentTimeMillis()): FiveMinuteStartupSession? {
        val current = _session.value ?: return null
        var next = FiveMinuteStartupEngine.tick(current, nowMs)
        if (current.status == com.self.phonetodo.domain.FiveMinuteStartupStatus.RUNNING &&
            next.status == com.self.phonetodo.domain.FiveMinuteStartupStatus.CHOOSE_NEXT && !appVisible
        ) {
            onAwaitingChoice?.invoke(next)
        }
        // An elapsed timer may be retried on every tick, including after an opt-in.
        if (FiveMinuteStartupEngine.canAwardPoints(next, nowMs) &&
            rewards.data.value.pointsRules.autoSince in 1L..next.startedAt
        ) {
            val result = rewards.awardPointsRule(
                ruleKey = PointsRuleKeys.PROCRASTINATION_START_5M,
                dayKey = dayKey,
                sourceKey = next.sourceKey,
                title = "拖延任务启动 5 分钟",
                detail = "待办：${next.todoId}",
                nowMs = nowMs,
            )
            if (result.awarded || rewards.data.value.activeLedger().any { it.sourceKey == next.sourceKey }) {
                next = FiveMinuteStartupEngine.markPointsAwarded(next)
            }
        }
        if (next != current) save(next)
        return next
    }

    @Synchronized
    fun chooseFormalFocus(enterFormalFocus: Boolean): FiveMinuteStartupSession? {
        val current = _session.value ?: return null
        if (current.status != com.self.phonetodo.domain.FiveMinuteStartupStatus.CHOOSE_NEXT) return current
        return FiveMinuteStartupEngine.chooseFormalFocus(current, enterFormalFocus).also(::save)
    }

    @Synchronized
    fun fail(): FiveMinuteStartupSession? = _session.value?.let { FiveMinuteStartupEngine.fail(it).also(::save) }

    @Synchronized
    fun cancel(): FiveMinuteStartupSession? = _session.value?.let { FiveMinuteStartupEngine.cancel(it).also(::save) }

    private fun save(next: FiveMinuteStartupSession) {
        store.write(next)
        _session.value = next
    }
}
