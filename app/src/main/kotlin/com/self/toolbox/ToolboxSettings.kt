package com.self.toolbox

import android.content.Context
import com.self.toolbox.pluginapi.ToolboxStartDestination
import com.self.toolbox.pluginapi.ToolboxThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class ToolboxSettings(
    val themeMode: ToolboxThemeMode = ToolboxThemeMode.SYSTEM,
    val startDestination: ToolboxStartDestination = ToolboxStartDestination.LAST_PLUGIN,
    val fixedStartPluginId: String = "zai",
    val lastPluginId: String = "zai",
    val disabledPluginIds: Set<String> = emptySet(),
    val githubUpdateRepo: String = DEFAULT_UPDATE_REPO,
) {
    fun isPluginEnabled(pluginId: String): Boolean = pluginId !in disabledPluginIds

    companion object {
        const val DEFAULT_UPDATE_REPO = "haaharden/toolbox-mobile"
    }
}

sealed interface ResolvedRoute {
    data object Hub : ResolvedRoute
    data class Plugin(val pluginId: String) : ResolvedRoute
}

/**
 * Pure routing policy: determines which plugin (or Hub) Toolbox opens on cold launch.
 */
object ToolboxRouter {
    fun resolveInitialRoute(
        settings: ToolboxSettings,
        enabledPluginIds: List<String>,
        claimedPluginId: String? = null,
    ): ResolvedRoute {
        if (claimedPluginId != null && claimedPluginId in enabledPluginIds) {
            return ResolvedRoute.Plugin(claimedPluginId)
        }
        if (enabledPluginIds.isEmpty()) {
            return ResolvedRoute.Hub
        }
        return when (settings.startDestination) {
            ToolboxStartDestination.HUB -> ResolvedRoute.Hub
            ToolboxStartDestination.FIXED_PLUGIN -> {
                val target = settings.fixedStartPluginId.takeIf { it in enabledPluginIds }
                    ?: enabledPluginIds.first()
                ResolvedRoute.Plugin(target)
            }
            ToolboxStartDestination.LAST_PLUGIN -> {
                val target = settings.lastPluginId.takeIf { it in enabledPluginIds }
                    ?: enabledPluginIds.first()
                ResolvedRoute.Plugin(target)
            }
        }
    }
}

private val settingsJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

internal fun decodeToolboxSettings(raw: String): ToolboxSettings = settingsJson.decodeFromString(raw)

class ToolboxSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<ToolboxSettings> = _settings.asStateFlow()

    private val _themeMode = MutableStateFlow(_settings.value.themeMode)
    val themeMode: StateFlow<ToolboxThemeMode> = _themeMode.asStateFlow()

    private fun load(): ToolboxSettings {
        val raw = prefs.getString(KEY_SETTINGS_JSON, null) ?: return ToolboxSettings()
        return runCatching { decodeToolboxSettings(raw) }.getOrDefault(ToolboxSettings())
    }

    fun update(transform: (ToolboxSettings) -> ToolboxSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        _themeMode.value = next.themeMode
        persist(next)
    }

    private fun persist(settings: ToolboxSettings) {
        prefs.edit().putString(KEY_SETTINGS_JSON, settingsJson.encodeToString(settings)).apply()
    }

    fun recordLastPlugin(pluginId: String) {
        if (_settings.value.lastPluginId == pluginId) return
        update { it.copy(lastPluginId = pluginId) }
    }

    companion object {
        private const val PREFS_NAME = "toolbox_host_prefs"
        private const val KEY_SETTINGS_JSON = "toolbox_settings_v1"
    }
}
