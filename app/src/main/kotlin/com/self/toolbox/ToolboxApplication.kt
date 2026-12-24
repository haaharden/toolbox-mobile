package com.self.toolbox

import android.app.Application
import com.self.toolbox.pluginapi.PluginActionBus
import com.self.toolbox.pluginapi.PluginStorageSandbox
import com.self.toolbox.pluginapi.ToolboxHostApp
import com.self.toolbox.pluginapi.ToolboxPlugin
import com.self.toolbox.pluginapi.ToolboxServiceRegistry
import com.self.toolbox.shellcomponents.ToolboxShellComponents
import java.util.ServiceLoader
import java.util.concurrent.ConcurrentHashMap

/** Registers the built-in plugins without starting their heavy runtimes. */
class ToolboxApplication : Application(), ToolboxHostApp, com.self.toolbox.pluginapi.CloudOwner {
    internal val recovery by lazy {
        RecoverySession(filesDir, noBackupFilesDir, BuildConfig.VERSION_NAME) { dir, report ->
            plugins.single { it.id == "todo" }.validateLocalBackup(dir, report)
        }
    }
    internal val drive by lazy { GoogleCloud(this) }
    override val cloud: com.self.toolbox.pluginapi.CloudAccess get() = drive

    lateinit var settingsStore: ToolboxSettingsStore
        private set

    var plugins: List<ToolboxPlugin> = emptyList()
        private set

    private val sandboxes = ConcurrentHashMap<String, PluginStorageSandbox>()

    override val services: ToolboxServiceRegistry by lazy {
        DefaultToolboxServiceRegistry(
            isPluginEnabled = { pluginId -> settingsStore.settings.value.isPluginEnabled(pluginId) },
        )
    }

    override val actionBus: PluginActionBus by lazy {
        DefaultPluginActionBus(
            appProvider = { this },
            pluginsProvider = { plugins },
            isPluginEnabled = { pluginId -> settingsStore.settings.value.isPluginEnabled(pluginId) },
        )
    }

    override fun onCreate() {
        super.onCreate()
        // Long-press recovery must be able to set the cold-start marker even
        // if plugin registration or replay of a pending commit crashes.
        if (getProcessName() == "$packageName:recoveryEntry") return
        settingsStore = ToolboxSettingsStore(this)
        ToolboxShellComponents.init(this, services)
        plugins = discoverBuiltInPlugins(classLoader)
        if (recovery.maintenance) return
        settingsStore.update { it.withInstalledPlugins(plugins.map { plugin -> plugin.id }) }
        val enabled = enabledPlugins()
        enabled.forEach { it.onRegisterServices(this, services) }
        DynamicShortcutSync.publish(this, enabled)
        if (!recovery.paused) drive.start()
    }

    override fun refreshShortcuts() = DynamicShortcutSync.publish(this, enabledPlugins())

    fun enabledPlugins(): List<ToolboxPlugin> {
        val settings = settingsStore.settings.value
        return if (recovery.maintenance) emptyList() else plugins.filter { settings.isPluginEnabled(it.id) }
    }

    fun setPluginEnabled(pluginId: String, enabled: Boolean) {
        val plugin = plugins.firstOrNull { it.id == pluginId } ?: return
        settingsStore.update { cur ->
            val disabled = if (enabled) cur.disabledPluginIds - pluginId else cur.disabledPluginIds + pluginId
            cur.copy(disabledPluginIds = disabled)
        }
        plugin.onEnabledChanged(this, enabled, services)
        drive.pluginsChanged()
        DynamicShortcutSync.publish(this, enabledPlugins())
    }

    override fun storageFor(pluginId: String): PluginStorageSandbox =
        sandboxes.getOrPut(pluginId) { DefaultPluginStorageSandbox(this, pluginId) }
}

internal fun discoverBuiltInPlugins(loader: ClassLoader): List<ToolboxPlugin> =
    ServiceLoader.load(ToolboxPlugin::class.java, loader)
        .toList()
        .distinctBy { it.id }
        .sortedWith(compareBy<ToolboxPlugin> { it.order }.thenBy { it.id })
