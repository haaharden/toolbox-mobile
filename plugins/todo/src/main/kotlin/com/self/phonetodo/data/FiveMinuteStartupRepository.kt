package com.self.phonetodo.data

import com.self.phonetodo.domain.FiveMinuteStartupEngine
import com.self.phonetodo.domain.FiveMinuteStartupSession
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/** Retained for timers that were still running or awaiting a decision at upgrade. */
class FiveMinuteStartupRepository internal constructor(dataDir: File) {
    constructor(context: android.content.Context) : this(File(context.filesDir, "phone-todo-data"))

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
    fun tick(@Suppress("UNUSED_PARAMETER") dayKey: String, nowMs: Long = System.currentTimeMillis()): FiveMinuteStartupSession? {
        val current = _session.value ?: return null
        val next = FiveMinuteStartupEngine.tick(current, nowMs)
        if (current.status == com.self.phonetodo.domain.FiveMinuteStartupStatus.RUNNING &&
            next.status == com.self.phonetodo.domain.FiveMinuteStartupStatus.CHOOSE_NEXT && !appVisible
        ) {
            onAwaitingChoice?.invoke(next)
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
