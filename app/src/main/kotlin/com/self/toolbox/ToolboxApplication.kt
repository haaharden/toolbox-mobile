package com.self.toolbox

import android.app.Application
import kotlinx.coroutines.*

class ToolboxApplication : Application() {
    internal val recovery by lazy {
        RecoverySession(filesDir, noBackupFilesDir, BuildConfig.VERSION_NAME) { root, _ ->
            WorkspaceStorage(root, noBackupFilesDir).validateRecovery()
        }
    }
    internal val alarms by lazy { TodoAlarms(this) }
    internal val ringing by lazy { RingingSession(this) }
    internal fun refreshAlarms(snooze: List<DueTodo> = emptyList()) {
        if (recovery.maintenance) return
        runCatching { alarms.update(storage.load(), force = true, snooze = snooze) }
            .onFailure { android.util.Log.w("ToolboxAlarms", "schedule unavailable") }
    }
    internal val storage by lazy { WorkspaceStorage(filesDir, noBackupFilesDir) }
    internal val cloud by lazy { WorkspaceCloud(this) }
    internal val services = DefaultToolboxServiceRegistry { false }
    internal val settingsStore by lazy { ToolboxSettingsStore(this) }
    // Serialize local writes across rotation and Activity recreation. Alarm updates use the same writer.
    internal val localIo = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    override fun onCreate() {
        super.onCreate()
        if (getProcessName() == "$packageName:recoveryEntry") return
        if (!recovery.maintenance) localIo.launch { retireLegacyAlarms(this@ToolboxApplication) }
    }
}
