package com.self.toolbox

import android.app.Application
import com.self.toolbox.pluginapi.ToolboxPlugin
import java.util.ServiceLoader
import kotlinx.coroutines.*

class ToolboxApplication : Application() {
    internal val recovery by lazy {
        RecoverySession(filesDir, noBackupFilesDir, BuildConfig.VERSION_NAME) { root, _ ->
            WorkspaceStorage(root, noBackupFilesDir).validateRecovery()
        }
    }
    internal val storage by lazy { WorkspaceStorage(filesDir, noBackupFilesDir) }
    internal val cloud by lazy { WorkspaceCloud(this) }
    internal val services = DefaultToolboxServiceRegistry { false }
    internal val settingsStore by lazy { ToolboxSettingsStore(this) }
    // Serialize local writes across rotation and Activity recreation. No service or work scheduled.
    internal val localIo = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    override fun onCreate() {
        super.onCreate()
        if (getProcessName() == "$packageName:recoveryEntry") return
        if (!recovery.maintenance) localIo.launch { retireLegacyAlarms(this@ToolboxApplication) }
    }
}

// Only v1 interoperability tests supply a ServiceLoader descriptor.
internal fun discoverBuiltInPlugins(loader: ClassLoader): List<ToolboxPlugin> =
    ServiceLoader.load(ToolboxPlugin::class.java, loader).toList().distinctBy { it.id }
        .sortedWith(compareBy<ToolboxPlugin> { it.order }.thenBy { it.id })
