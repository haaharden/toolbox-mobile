package com.self.zai

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import com.self.toolbox.pluginapi.PluginActivityDelegate
import com.self.toolbox.pluginapi.PluginShortcut
import com.self.toolbox.pluginapi.PluginSummary
import com.self.toolbox.pluginapi.ToolboxHostContext
import com.self.toolbox.pluginapi.ToolboxPlugin
import com.self.toolbox.pluginapi.ToolboxServiceRegistry
import com.self.toolbox.pluginapi.ToolboxThemeMode
import com.self.toolbox.pluginapi.ZaiAgentServiceDelegate
import com.self.toolbox.pluginapi.ZaiAssistActivityDelegateFactory
import com.self.toolbox.pluginapi.ZaiBootBroadcastHandler
import com.self.toolbox.pluginapi.ZaiTileHandler
import com.self.toolbox.pluginapi.ZaiVoiceAssistantHandler
import com.self.zai.assistant.ZaiAssistActivityDelegate
import com.self.zai.assistant.ZaiBootBroadcastDelegate
import com.self.zai.assistant.ZaiTileDelegate
import com.self.zai.assistant.ZaiVoiceAssistantDelegate
import com.self.zai.di.AppContainer
import com.self.zai.di.ZaiContainerProvider
import com.self.zai.model.AgentStopHandler
import com.self.zai.model.ThemeMode
import com.self.zai.model.VoiceListenState
import com.self.zai.model.ZaiComponentNames
import com.self.zai.phone.ZaiAccessibilityDriver
import com.self.zai.service.ZaiAgentServiceController
import com.self.zai.ui.capabilities.McpServersScreen
import com.self.zai.ui.capabilities.SkillsScreen
import com.self.zai.ui.chat.ChatActions
import com.self.zai.ui.chat.ChatScreen
import com.self.zai.ui.chat.ChatUiState
import com.self.zai.ui.components.ZaiMotion
import com.self.zai.ui.models.ModelsAndAuthScreen
import com.self.zai.ui.settings.SettingsActions
import com.self.zai.ui.settings.SettingsScreen
import com.self.zai.ui.settings.SettingsUiState
import com.self.zai.ui.theme.ZaiTheme
import kotlinx.coroutines.flow.MutableStateFlow

private enum class ZaiOverlayRoute { NONE, MODELS, SETTINGS, SKILLS, MCP }

/**
 * Decoupled Toolbox plugin encapsulating the complete Zai AI assistant & phone automation engine.
 */
class ZaiPlugin internal constructor(
    private val createContainer: (Application) -> AppContainer,
) : ToolboxPlugin, ZaiContainerProvider, AgentStopHandler {
    constructor() : this({ AppContainer(it) })

    override val id: String = PLUGIN_ID
    override val displayName: String = "Zai 助手"
    override val shortLabel: String = "Zai"
    override val subtitle: String = "个人 AI 对话与手机自动化操控"
    override val icon = Icons.Rounded.AutoAwesome
    override val accentColor: Color = Color(0xFFC4613C)
    override val versionName: String = BuildConfig.VERSION_NAME
    override val order: Int = 10

    override val shortcuts: List<PluginShortcut> = listOf(
        PluginShortcut(
            id = "open_zai",
            shortLabel = "Zai 助手",
            longLabel = "打开 Zai 个人助手",
            extras = mapOf("toolbox_plugin" to PLUGIN_ID),
        ),
    )

    private val appContainer = MutableStateFlow<AppContainer?>(null)
    @Volatile private var enabled = false
    private var inputHost: MainComposerInputHost? = null
    private var pendingShareIntent: Intent? = null

    override val isActivated: Boolean
        get() = container != null

    override val container: AppContainer?
        get() = appContainer.value

    @Synchronized
    override fun onRegisterServices(app: Application, registry: ToolboxServiceRegistry) {
        enabled = true
        registry.registerLazy(ZaiContainerProvider::class.java, id) {
            onActivate(app)
            this
        }
        registry.registerLazy(AgentStopHandler::class.java, id) {
            this
        }
        registry.registerLazy(ZaiAssistActivityDelegateFactory::class.java, id) {
            onActivate(app)
            object : ZaiAssistActivityDelegateFactory {
                override fun create(): PluginActivityDelegate = ZaiAssistActivityDelegate()
            }
        }
        registry.registerLazy(ZaiVoiceAssistantHandler::class.java, id) {
            onActivate(app)
            ZaiVoiceAssistantDelegate()
        }
        registry.registerLazy(ZaiTileHandler::class.java, id) {
            onActivate(app)
            ZaiTileDelegate()
        }
        registry.registerLazy(ZaiBootBroadcastHandler::class.java, id) {
            onActivate(app)
            ZaiBootBroadcastDelegate()
        }
        registry.registerLazy(ZaiAgentServiceDelegate::class.java, id) {
            onActivate(app)
            ZaiAgentServiceController()
        }
    }

    @Synchronized
    override fun onActivate(app: Application) {
        if (!enabled || isActivated) return
        val runtime = createContainer(app)
        try {
            runtime.startRuntime()
            appContainer.value = runtime
        } catch (e: Throwable) {
            runtime.shutdownRuntime()
            throw e
        }
    }

    @Synchronized
    override fun onEnabledChanged(app: Application, enabled: Boolean, registry: ToolboxServiceRegistry) {
        if (enabled) {
            onRegisterServices(app, registry)
        } else {
            this.enabled = false
            registry.unregisterOwnedBy(id)
            val runtime = container
            appContainer.value = null
            pendingShareIntent = null
            inputHost?.release()
            inputHost = null
            runtime?.shutdownRuntime()
        }
    }

    override fun stopActiveRun() {
        container?.agentCoordinator?.stopActiveRun()
    }

    override fun onActivityResume(activity: ComponentActivity) {
        val runtime = container ?: return
        runtime.agentCoordinator.isAppInForeground = true
        runtime.deviceHealthCoordinator.ensureHealthyOnForeground(refreshShizuku = true)
    }

    override fun onActivityPause(activity: ComponentActivity) {
        inputHost?.cancelChatVoiceInput()
        container?.agentCoordinator?.isAppInForeground = false
    }

    override fun onActivityDestroy(activity: ComponentActivity) {
        inputHost?.release()
        inputHost = null
    }

    override fun handleIntent(app: Application, intent: Intent): Boolean {
        if (!enabled) return false
        val action = intent.action
        if (action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE) {
            onActivate(app)
            val currentHost = inputHost
            if (currentHost != null) {
                currentHost.handleShareIntent(intent)
            } else {
                pendingShareIntent = Intent(intent)
            }
            return true
        }
        if (intent.getBooleanExtra(ZaiComponentNames.EXTRA_FROM_ASSISTANT, false)) {
            onActivate(app)
            return true
        }
        if (intent.getStringExtra("toolbox_plugin") == id) {
            onActivate(app)
            return true
        }
        return false
    }

    @Composable
    override fun rememberSummary(): PluginSummary {
        val runtime = appContainer.collectAsState().value ?: return PluginSummary(subtitle)
        val isRunning by runtime.agentCoordinator.isRunning.collectAsState()
        val sessions by runtime.sessionRepository.sessions.collectAsState()
        val piReady by runtime.agentRuntime.isReady.collectAsState()
        val text = when {
            isRunning -> "任务运行中 · 点击查看实时步骤"
            !piReady -> "正在准备本地引擎…"
            sessions.isNotEmpty() -> "${sessions.size} 段会话 · 随时提问或语音唤起"
            else -> subtitle
        }
        return PluginSummary(statusText = text, hasAlertDot = isRunning)
    }

    @Composable
    override fun Content(host: ToolboxHostContext, activity: ComponentActivity) {
        onActivate(activity.application)
        val runtime = appContainer.collectAsState().value ?: return

        val hostTheme by host.themeMode.collectAsState()
        val mappedTheme = when (hostTheme) {
            ToolboxThemeMode.SYSTEM -> ThemeMode.SYSTEM
            ToolboxThemeMode.LIGHT -> ThemeMode.LIGHT
            ToolboxThemeMode.DARK -> ThemeMode.DARK
            ToolboxThemeMode.AMOLED -> ThemeMode.AMOLED
        }
        val activeInputHost = remember(activity, runtime) {
            inputHost ?: MainComposerInputHost(activity).also { inputHost = it }
        }
        LaunchedEffect(activeInputHost, pendingShareIntent) {
            val queued = pendingShareIntent ?: return@LaunchedEffect
            pendingShareIntent = null
            activeInputHost.handleShareIntent(queued)
        }

        ZaiTheme(themeMode = mappedTheme) {
            ZaiPluginRoot(
                container = runtime,
                inputHost = activeInputHost,
                onOpenToolboxSwitcher = host::openPluginSwitcher,
                onOpenBrowserUrl = { url -> openAuthUrl(activity, url) },
                onShowToast = host::showToast,
            )
        }
    }

    private fun openAuthUrl(activity: ComponentActivity, url: String) {
        val uri = Uri.parse(url)
        val launchedCustomTab = runCatching {
            CustomTabsIntent.Builder().build().launchUrl(activity, uri)
            true
        }.getOrDefault(false)
        if (!launchedCustomTab) {
            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
        }
    }

    companion object {
        const val PLUGIN_ID = "zai"
    }
}

@Composable
private fun ZaiPluginRoot(
    container: AppContainer,
    inputHost: MainComposerInputHost,
    onOpenToolboxSwitcher: () -> Unit,
    onOpenBrowserUrl: (String) -> Unit,
    onShowToast: (String) -> Unit,
) {
    val settings by container.sessionRepository.settings.collectAsState()
    var route by remember { mutableStateOf(ZaiOverlayRoute.NONE) }
    var lastActiveOverlay by remember { mutableStateOf(ZaiOverlayRoute.SETTINGS) }

    if (route != ZaiOverlayRoute.NONE) {
        lastActiveOverlay = route
    }

    val hasOverlay = route != ZaiOverlayRoute.NONE
    val underlyingScale by animateFloatAsState(
        targetValue = if (hasOverlay) 0.955f else 1f,
        animationSpec = ZaiMotion.SpringSmooth,
        label = "zaiChatBackdropScale",
    )
    val scrimAlpha by animateFloatAsState(
        targetValue = if (hasOverlay) 0.22f else 0f,
        animationSpec = tween(220),
        label = "zaiChatBackdropScrim",
    )

    LaunchedEffect(Unit) {
        container.agentCoordinator.compactionNotices.collect(onShowToast)
    }

    BackHandler(enabled = hasOverlay) {
        route = when (route) {
            ZaiOverlayRoute.SKILLS, ZaiOverlayRoute.MCP -> ZaiOverlayRoute.SETTINGS
            else -> ZaiOverlayRoute.NONE
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = underlyingScale
                    scaleY = underlyingScale
                },
        ) {
            ZaiChatRoute(
                container = container,
                inputHost = inputHost,
                onOpenToolboxSwitcher = onOpenToolboxSwitcher,
                onOpenModels = { route = ZaiOverlayRoute.MODELS },
                onOpenSettings = { route = ZaiOverlayRoute.SETTINGS },
                onShowToast = onShowToast,
            )
            if (scrimAlpha > 0.005f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.scrim.copy(alpha = scrimAlpha)),
                )
            }
        }

        AnimatedVisibility(
            visible = hasOverlay,
            enter = slideInHorizontally(animationSpec = ZaiMotion.SpringOffsetPage) { it } + fadeIn(tween(180)),
            exit = slideOutHorizontally(animationSpec = ZaiMotion.SpringOffsetPage) { it } + fadeOut(tween(150)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) {
                when (if (hasOverlay) route else lastActiveOverlay) {
                    ZaiOverlayRoute.MODELS -> ZaiModelsRoute(
                        container = container,
                        onOpenBrowserUrl = onOpenBrowserUrl,
                        onShowToast = onShowToast,
                        onBack = { route = ZaiOverlayRoute.NONE },
                    )

                    ZaiOverlayRoute.SETTINGS -> ZaiSettingsRoute(
                        container = container,
                        onNavigate = { route = it },
                        onShowToast = onShowToast,
                    )

                    ZaiOverlayRoute.SKILLS -> SkillsScreen(
                        skills = settings.skills,
                        onSaveSkill = { existingId, name, desc, body, enabled ->
                            container.capabilitiesManager.saveSkill(existingId, name, desc, body, enabled)
                            onShowToast("已保存技能")
                        },
                        onToggleSkill = { id, enabled -> container.capabilitiesManager.toggleSkill(id, enabled) },
                        onDeleteSkill = { id ->
                            container.capabilitiesManager.deleteSkill(id)
                            onShowToast("已删除技能")
                        },
                        onBack = { route = ZaiOverlayRoute.SETTINGS },
                    )

                    ZaiOverlayRoute.MCP -> McpServersScreen(
                        servers = settings.mcpServers,
                        onDiscoverTools = { url, token -> container.capabilitiesManager.discoverMcpTools(url, token) },
                        onSaveServer = { existingId, name, url, token, tools, enabled ->
                            container.capabilitiesManager.saveMcpServer(existingId, name, url, token, tools, enabled)
                            onShowToast("已保存 MCP 服务")
                        },
                        onToggleServer = { id, enabled -> container.capabilitiesManager.toggleMcpServer(id, enabled) },
                        onDeleteServer = { id ->
                            container.capabilitiesManager.deleteMcpServer(id)
                            onShowToast("已删除 MCP 服务")
                        },
                        onGetAuthToken = { id -> container.capabilitiesManager.getMcpAuthToken(id) },
                        onBack = { route = ZaiOverlayRoute.SETTINGS },
                    )

                    ZaiOverlayRoute.NONE -> Unit
                }
            }
        }
    }
}

@Composable
private fun ZaiChatRoute(
    container: AppContainer,
    inputHost: MainComposerInputHost,
    onOpenToolboxSwitcher: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenSettings: () -> Unit,
    onShowToast: (String) -> Unit,
) {
    val coordinator = container.agentCoordinator
    val modelSelection = container.modelSelectionManager
    val runtime = container.agentRuntime
    val repository = container.sessionRepository

    val settings by repository.settings.collectAsState()
    val sessions by repository.sessions.collectAsState()
    val storageBytes by repository.storageBytes.collectAsState()
    val activeSessionId by coordinator.activeSessionId.collectAsState()
    val runningSessionId by coordinator.runningSessionId.collectAsState()
    val providers by runtime.providers.collectAsState()
    val providerQuotas by runtime.providerQuotas.collectAsState()
    val piReady by runtime.isReady.collectAsState()
    val isRunning by coordinator.isRunning.collectAsState()
    val liveStepLabel by coordinator.liveStepLabel.collectAsState()
    val sessionContextUsages by coordinator.sessionContextUsages.collectAsState()
    val shizukuStatus by container.shizukuBridge.status.collectAsState()
    val accessibilityConnected by ZaiAccessibilityDriver.isConnected.collectAsState()
    val pendingConfirmation by coordinator.phoneController.pendingConfirmation.collectAsState()
    val liveVoiceState = inputHost.voiceControllerState.value?.listenState?.collectAsState()?.value
        ?: VoiceListenState.IDLE
    val liveVoiceRmsDb = inputHost.voiceControllerState.value?.rmsDb?.collectAsState()?.value ?: 0f

    val activeSession = remember(sessions, activeSessionId) {
        sessions.firstOrNull { it.id == activeSessionId } ?: coordinator.currentSession()
    }
    val visibleProviders = remember(providers, settings.enabledSubscriptionModels) {
        modelSelection.visibleProviders(providers)
    }
    val defaultModel = remember(visibleProviders, settings.activeProviderId, settings.activeModelId) {
        modelSelection.defaultModelOption()
    }
    val sessionModel = remember(visibleProviders, activeSession.providerId, activeSession.modelId, defaultModel) {
        modelSelection.sessionModelOption(activeSession)
    }
    val sessionThinkingLevel = remember(sessionModel, activeSession.thinkingLevel, settings.thinkingLevel) {
        modelSelection.sessionThinkingLevel(activeSession, sessionModel)
    }
    val enabledSkills = remember(settings.skills) { settings.skills.filter { it.enabled } }

    ChatScreen(
        state = ChatUiState(
            session = activeSession,
            allSessions = sessions,
            storageBytes = storageBytes,
            providers = visibleProviders,
            providerQuotas = providerQuotas,
            enabledSkills = enabledSkills,
            sessionModel = sessionModel,
            sessionThinkingLevel = sessionThinkingLevel,
            contextUsage = sessionContextUsages[activeSession.id],
            piReady = piReady,
            isRunning = isRunning,
            runningSessionId = runningSessionId,
            liveStepLabel = liveStepLabel,
            shizukuStatus = shizukuStatus,
            accessibilityConnected = accessibilityConnected,
            pendingConfirmation = pendingConfirmation,
            inputText = inputHost.chatInputText.value,
            pendingAttachments = inputHost.pendingAttachments.value,
            importingAttachments = inputHost.importingAttachments.value,
            voiceListenState = liveVoiceState,
            voiceRmsDb = liveVoiceRmsDb,
        ),
        actions = ChatActions(
            onInputTextChange = { inputHost.chatInputText.value = it },
            onPickImages = inputHost::launchImagePicker,
            onTakePhoto = inputHost::launchCameraCapture,
            onPickFiles = inputHost::launchFilePicker,
            onPasteClipboardImage = inputHost::pasteClipboardImage,
            onRemoveAttachment = inputHost::removePendingAttachment,
            onToggleVoiceInput = inputHost::toggleChatVoiceInput,
            onCancelVoiceInput = inputHost::cancelChatVoiceInput,
            onRefreshQuota = { pid, force -> runtime.refreshProviderQuota(pid, force) },
            onCompactSession = {
                coordinator.compactActiveSession().onFailure { err ->
                    onShowToast(err.message ?: "暂时无法压缩")
                }
            },
            onSendMessage = { text, attachments ->
                val res = coordinator.sendUserMessage(text, attachments = attachments)
                res.onSuccess {
                    inputHost.clearPendingAttachments()
                }.onFailure { err ->
                    onShowToast(err.message ?: "无法发送消息")
                }
                res.isSuccess
            },
            onStopRun = coordinator::stopActiveRun,
            onFocusRunningSession = coordinator::focusRunningSession,
            onSelectSession = coordinator::selectSession,
            onNewSession = { coordinator.startNewSession() },
            onDeleteSession = coordinator::deleteSession,
            onSelectSessionModel = { pid, mid -> modelSelection.selectSessionModel(coordinator.currentSession(), pid, mid) },
            onSelectSessionThinking = { lvl -> modelSelection.selectSessionThinkingLevel(coordinator.currentSession(), lvl) },
            onOpenModels = onOpenModels,
            onOpenSettings = onOpenSettings,
            onOpenToolboxSwitcher = onOpenToolboxSwitcher,
            onRepairAccessibility = { container.deviceHealthCoordinator.repairAccessibility() },
            onResolveConfirmation = { callId, allow ->
                coordinator.phoneController.resolveConfirmation(callId, allow)
            },
        ),
    )
}

@Composable
private fun ZaiModelsRoute(
    container: AppContainer,
    onOpenBrowserUrl: (String) -> Unit,
    onShowToast: (String) -> Unit,
    onBack: () -> Unit,
) {
    val runtime = container.agentRuntime
    val modelSelection = container.modelSelectionManager
    val coordinator = container.agentCoordinator
    val settings by container.sessionRepository.settings.collectAsState()
    val providers by runtime.providers.collectAsState()
    val providerQuotas by runtime.providerQuotas.collectAsState()
    val authState by runtime.authState.collectAsState()
    val visibleProviders = remember(providers, settings.enabledSubscriptionModels) {
        modelSelection.visibleProviders(providers)
    }
    val defaultModel = remember(visibleProviders, settings.activeProviderId, settings.activeModelId) {
        modelSelection.defaultModelOption()
    }

    ModelsAndAuthScreen(
        settings = settings,
        providers = providers,
        providerQuotas = providerQuotas,
        activeModel = defaultModel,
        authState = authState,
        onRefreshQuota = { pid, force -> runtime.refreshProviderQuota(pid, force) },
        onConsumeResetCredit = { pid, cid -> runtime.consumeResetCredit(pid, cid) },
        onUpdateSubscriptionModels = { pid, ids -> modelSelection.updateSubscriptionEnabledModels(pid, ids) },
        onSelectModel = { pid, mid -> modelSelection.selectDefaultModel(pid, mid, coordinator.currentSession()) },
        onStartChatGptLogin = { method -> runtime.startChatGptLogin(method) },
        onCancelLogin = { runtime.cancelLogin() },
        onSubmitAuthPrompt = { id, value -> runtime.submitAuthPrompt(id, value) },
        onLogoutChatGpt = { runtime.logoutProvider("openai-codex") },
        onOpenBrowserUrl = onOpenBrowserUrl,
        onLookupCatalogMetadata = { ids, cb -> runtime.lookupModels(ids, cb) },
        onSaveCustomProvider = { existingId, name, baseUrl, apiKey, models, defaultImages ->
            modelSelection.saveCustomProvider(existingId, name, baseUrl, apiKey, models, defaultImages)
            onShowToast("已保存渠道")
        },
        onDeleteCustomProvider = { id ->
            modelSelection.deleteCustomProvider(id)
            onShowToast("已删除渠道")
        },
        onGetSavedApiKey = { id -> container.credentialVault.getProviderApiKey(id) },
        onBack = onBack,
    )
}

@Composable
private fun ZaiSettingsRoute(
    container: AppContainer,
    onNavigate: (ZaiOverlayRoute) -> Unit,
    onShowToast: (String) -> Unit,
) {
    val runtime = container.agentRuntime
    val coordinator = container.agentCoordinator
    val modelSelection = container.modelSelectionManager
    val capabilities = container.capabilitiesManager
    val repository = container.sessionRepository

    val settings by repository.settings.collectAsState()
    val providers by runtime.providers.collectAsState()
    val providerQuotas by runtime.providerQuotas.collectAsState()
    val piReady by runtime.isReady.collectAsState()
    val shizukuStatus by container.shizukuBridge.status.collectAsState()
    val accessibilityConnected by ZaiAccessibilityDriver.isConnected.collectAsState()

    var configuredWebSearchProviders by remember { mutableStateOf(capabilities.configuredWebSearchProviders()) }
    val visibleProviders = remember(providers, settings.enabledSubscriptionModels) {
        modelSelection.visibleProviders(providers)
    }
    val defaultModel = remember(visibleProviders, settings.activeProviderId, settings.activeModelId) {
        modelSelection.defaultModelOption()
    }
    val defaultThinkingLevel = remember(defaultModel, settings.thinkingLevel) {
        modelSelection.defaultThinkingLevel()
    }

    SettingsScreen(
        state = SettingsUiState(
            settings = settings,
            providers = visibleProviders,
            providerQuotas = providerQuotas,
            defaultModel = defaultModel,
            defaultThinkingLevel = defaultThinkingLevel,
            piReady = piReady,
            shizukuStatus = shizukuStatus,
            accessibilityConnected = accessibilityConnected,
            configuredWebSearchProviders = configuredWebSearchProviders,
        ),
        actions = SettingsActions(
            onUpdateSettings = { repository.updateSettings(it) },
            onUpdateCompaction = { mode, threshold -> capabilities.updateCompactionSettings(mode, threshold) },
            onRefreshQuota = { pid, force -> runtime.refreshProviderQuota(pid, force) },
            onSelectDefaultModel = { pid, mid -> modelSelection.selectDefaultModel(pid, mid, coordinator.currentSession()) },
            onSelectDefaultThinking = { lvl -> modelSelection.selectDefaultThinkingLevel(lvl, coordinator.currentSession()) },
            onUpdateUserPrompt = { prompt ->
                capabilities.updateUserSystemPrompt(prompt)
                onShowToast("已更新用户提示词")
            },
            onOpenSkills = { onNavigate(ZaiOverlayRoute.SKILLS) },
            onOpenMcpServers = { onNavigate(ZaiOverlayRoute.MCP) },
            onOpenModels = { onNavigate(ZaiOverlayRoute.MODELS) },
            onUpdateWebSearchEnabled = capabilities::updateWebSearchEnabled,
            onUpdateWebSearchPriority = capabilities::updateWebSearchPriority,
            onGetWebSearchApiKey = capabilities::getWebSearchApiKey,
            onSaveWebSearchApiKey = { provider, apiKey ->
                capabilities.saveWebSearchApiKey(provider, apiKey)
                configuredWebSearchProviders = capabilities.configuredWebSearchProviders()
            },
            onTestWebSearch = { capabilities.testWebSearch() },
            onRequestShizuku = {
                if (!container.shizukuBridge.requestPermission()) {
                    onShowToast("请先打开 Shizuku 并启动服务")
                }
            },
            onTestShizuku = { container.shizukuBridge.exec("id", 4_000) },
            onRepairAccessibility = { container.deviceHealthCoordinator.repairAccessibility() },
            onGrantWriteSecureViaShizuku = { container.shizukuBridge.grantWriteSecureSettings() },
            onRunSelfCheckPrompt = { prompt ->
                onNavigate(ZaiOverlayRoute.NONE)
                if (!coordinator.isRunning.value) {
                    coordinator.startNewSession()
                }
                coordinator.sendUserMessage(prompt).onFailure { err ->
                    onShowToast(err.message ?: "无法发起试跑任务")
                }
            },
            onBack = { onNavigate(ZaiOverlayRoute.NONE) },
        ),
    )
}
