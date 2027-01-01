package com.self.toolbox

import android.app.Application
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

class ToolboxApplication : Application() {
    internal val recovery by lazy {
        RecoverySession(filesDir, noBackupFilesDir, BuildConfig.VERSION_NAME) { root, _ ->
            WorkspaceStorage(root, noBackupFilesDir).validateRecovery()
        }
    }
    internal val recordings by lazy { RecordingStore(this) }
    internal val alarms by lazy { TodoAlarms(this) }
    internal val ringing by lazy { RingingSession(this) }
    @Volatile internal var appInForeground: Boolean = false
    internal val foregroundFlow = kotlinx.coroutines.flow.MutableStateFlow(false)
    internal fun setAppForeground(visible: Boolean) {
        appInForeground = visible
        foregroundFlow.value = visible
    }
    private val _externalStateChanged = MutableSharedFlow<Long>(extraBufferCapacity = 8)
    internal val externalStateChanged = _externalStateChanged.asSharedFlow()

    internal fun refreshAlarms(snooze: List<DueTodo> = emptyList()) {
        if (recovery.maintenance) return
        runCatching { alarms.update(storage.loadCompact(), force = true, snooze = snooze) }
            .onFailure { android.util.Log.w("ToolboxAlarms", "schedule unavailable") }
    }

    internal fun completeAlarmTodos(ids: Set<String>, dismissBatchToken: String? = null): List<CompletedTodoInfo> {
        if (recovery.maintenance || ids.isEmpty()) return emptyList()
        if (TEST_ALARM_ID in ids) {
            if (dismissBatchToken != null) ringing.take(dismissBatchToken)
            else ringing.removeIds(ids)
            return listOf(CompletedTodoInfo(TEST_ALARM_ID, "试响演示任务", recurring = true, nextDay = java.time.LocalDate.now().plusDays(1), time = "08:00"))
        }
        val state = runCatching { storage.loadCompact() }.getOrNull() ?: return emptyList()
        val outcome = completeTodosInState(state, ids, alarms.nativeActor())
        if (outcome.completed.isNotEmpty()) {
            storage.save(outcome.state)
            _externalStateChanged.tryEmit(storage.currentGeneration())
        }
        if (dismissBatchToken != null) {
            ringing.take(dismissBatchToken)
        } else {
            ringing.removeIds(ids)
        }
        runCatching { alarms.update(outcome.state, force = true, clearSnoozeIds = ids) }
            .onFailure { android.util.Log.w("ToolboxAlarms", "schedule unavailable") }
        return outcome.completed
    }

    internal val storage by lazy { WorkspaceStorage(filesDir, noBackupFilesDir) }
    internal val cloud by lazy { WorkspaceCloud(this) }
    internal val services = DefaultToolboxServiceRegistry { false }
    internal val settingsStore by lazy { ToolboxSettingsStore(this) }
    // Serialize local writes across rotation and Activity recreation. Alarm updates use the same writer.
    internal val localIo = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    override fun onCreate() {
        super.onCreate()
        if (getProcessName() != packageName) return
        if (!recovery.maintenance) localIo.launch { retireLegacyAlarms(this@ToolboxApplication) }
    }
}
