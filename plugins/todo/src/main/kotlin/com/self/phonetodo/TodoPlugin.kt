package com.self.phonetodo

import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.self.phonetodo.coordinators.ArticleCoordinator
import com.self.phonetodo.coordinators.HealthCoordinator
import com.self.phonetodo.coordinators.PlanCoordinator
import com.self.phonetodo.coordinators.ReflectionCoordinator
import com.self.phonetodo.coordinators.RewardCoordinator
import com.self.phonetodo.data.ArticleRepository
import com.self.phonetodo.data.DietGuideRepository
import com.self.phonetodo.data.FiveMinuteStartupRepository
import com.self.phonetodo.data.JournalRepository
import com.self.phonetodo.data.MealLifecycleEvent
import com.self.phonetodo.data.MealRepository
import com.self.phonetodo.data.RewardRepository
import com.self.phonetodo.data.SettingsRepository
import com.self.phonetodo.data.SymptomRepository
import com.self.phonetodo.data.ThoughtRepository
import com.self.phonetodo.data.TodoRepository
import com.self.phonetodo.data.UsageRepository
import com.self.phonetodo.data.validateTodoBackup
import com.self.phonetodo.domain.MealRequest
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.ReminderCalculator
import com.self.phonetodo.domain.TodoRuntimeGate
import com.self.phonetodo.domain.WeeklyReportEngine
import com.self.phonetodo.domain.effectiveReflectionReminderTime
import com.self.phonetodo.domain.reflectionPending
import com.self.phonetodo.focus.*
import com.self.phonetodo.model.MainTab
import com.self.phonetodo.model.MealType
import com.self.phonetodo.model.PhoneTodoComponentNames
import com.self.phonetodo.model.PhoneTodoRuntimeHost
import com.self.phonetodo.model.PlanStatus
import com.self.phonetodo.model.ThemeMode
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.UsageOverview
import com.self.phonetodo.overlay.UnlockBannerController
import com.self.phonetodo.permission.XiaomiPermissionHelper
import com.self.phonetodo.reminder.NotificationHelper
import com.self.phonetodo.reminder.ReminderBroadcastDelegate
import com.self.phonetodo.reminder.ReminderEntry
import com.self.phonetodo.reminder.ReminderIntentConstants
import com.self.phonetodo.reminder.ReminderScheduler
import com.self.phonetodo.reminder.StrongAlertAudioController
import com.self.phonetodo.reminder.StrongAlertOverlayController
import com.self.phonetodo.service.TodoBackgroundServiceController
import com.self.phonetodo.service.TodoBootBroadcastDelegate
import com.self.phonetodo.sync.ArticleCloud
import com.self.phonetodo.sync.DietGuideCloud
import com.self.phonetodo.sync.MealCloud
import com.self.phonetodo.sync.SymptomCloud
import com.self.phonetodo.sync.TodoCloud
import com.self.phonetodo.sync.TodoStores
import com.self.phonetodo.ui.journal.CheckinDraft
import com.self.phonetodo.ui.theme.PhoneToDoTheme
import com.self.phonetodo.widget.TodoWidgetDataProvider
import com.self.toolbox.pluginapi.CloudOwner
import com.self.toolbox.pluginapi.HostComponentBridge
import com.self.toolbox.pluginapi.PluginAction
import com.self.toolbox.pluginapi.PluginActivityDelegate
import com.self.toolbox.pluginapi.PluginShortcut
import com.self.toolbox.pluginapi.PluginStorageSandbox
import com.self.toolbox.pluginapi.PluginSummary
import com.self.toolbox.pluginapi.TodoBackgroundServiceDelegate
import com.self.toolbox.pluginapi.TodoBootBroadcastHandler
import com.self.toolbox.pluginapi.TodoReminderBroadcastHandler
import com.self.toolbox.pluginapi.TodoStrongAlertDelegateFactory
import com.self.toolbox.pluginapi.TodoWidgetSnapshotProvider
import com.self.toolbox.pluginapi.ToolboxHostContext
import com.self.toolbox.pluginapi.ToolboxPlugin
import com.self.toolbox.pluginapi.ToolboxServiceRegistry
import com.self.toolbox.pluginapi.ToolboxThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class TodoPlugin : ToolboxPlugin, PhoneTodoRuntimeHost {
    override fun validateLocalBackup(root: File, reportSqlite: ((Int?) -> Unit)?) = validateTodoBackup(root, reportSqlite)

    private val cloud get() = (appRef as? CloudOwner)?.cloud
    private val driveTodo get() = cloud?.active("todo") == true || cloud?.active("habits") == true
    private fun dotEnabled(scope: String) =
        enabledFlag && ::settingsRepository.isInitialized && settingsRepository.settings.value.dotInboxEnabled &&
            cloud?.active(scope) == true

    override fun cloudScopes(app: Application, storage: PluginStorageSandbox) = listOf(
        FocusCloud { onActivate(app); focus },
        TodoCloud(::stores, habits = false, dotEnabled = { dotEnabled("todo") }),
        TodoCloud(::stores, habits = true, dotEnabled = { dotEnabled("habits") }),
        SymptomCloud {
            onActivate(app)
            symptomRepository
        },
        MealCloud {
            onActivate(app)
            mealRepository
        },
        DietGuideCloud {
            onActivate(app)
            dietGuideRepository
        },
        ArticleCloud {
            onActivate(app)
            articleRepository
        },
    )

    private fun stores() = TodoStores(
        requireTodoRepository(),
        journalRepository,
        thoughtRepository,
        rewardRepository,
    )

    override val id: String = PLUGIN_ID
    override val displayName: String = "待办与规划"
    override val shortLabel: String = "待办"
    override val subtitle: String = "待办与规划"
    override val icon = Icons.Rounded.CheckCircleOutline
    override val accentColor: Color = Color(0xFF227854)
    override val versionName: String = BuildConfig.VERSION_NAME
    override val order: Int = 20

    override val shortcuts: List<PluginShortcut> get() = listOf(
        PluginShortcut(
            id = "open_todo_today",
            shortLabel = "今日待办",
            longLabel = "查看今日待办与习惯",
            extras = mapOf(
                "toolbox_plugin" to PLUGIN_ID,
                PhoneTodoComponentNames.EXTRA_OPEN_TAB to "today",
            ),
        ),
        PluginShortcut(
            id = "open_todo_plans",
            shortLabel = "我的规划",
            longLabel = "查看规划与进度",
            extras = mapOf(
                "toolbox_plugin" to PLUGIN_ID,
                PhoneTodoComponentNames.EXTRA_OPEN_TAB to "plans",
            ),
        ),
        PluginShortcut(
            id = "open_todo_meals",
            shortLabel = "SIBO",
            longLabel = "拍照记录三餐与查看分析",
            extras = mapOf(
                "toolbox_plugin" to PLUGIN_ID,
                PhoneTodoComponentNames.EXTRA_OPEN_TAB to "meals",
            ),
        ),
        PluginShortcut(
            id = "open_todo_thoughts",
            shortLabel = "我的思考",
            longLabel = "查看与记录主题思考",
            extras = mapOf(
                "toolbox_plugin" to PLUGIN_ID,
                PhoneTodoComponentNames.EXTRA_OPEN_TAB to "thoughts",
            ),
        ),
        PluginShortcut(
            id = "open_todo_journals",
            shortLabel = "每日反思",
            longLabel = "查看和填写每日反思",
            extras = mapOf(
                "toolbox_plugin" to PLUGIN_ID,
                PhoneTodoComponentNames.EXTRA_OPEN_TAB to "journals",
            ),
        ),
        PluginShortcut(
            id = "open_todo_rewards",
            shortLabel = "我的积分",
            longLabel = "查看积分、快捷加分与兑换",
            extras = mapOf(
                "toolbox_plugin" to PLUGIN_ID,
                PhoneTodoComponentNames.EXTRA_OPEN_TAB to "rewards",
            ),
        ),
    )

    override val actions: List<PluginAction> by lazy { createTodoPluginActions(this) }

    private var deleteJob: Job? = null
    private val pluginScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var appRef: Application? = null

    private val runtime = TodoRuntimeGate()
    private val activatedFlag get() = runtime.activated
    private val enabledFlag get() = runtime.enabled

    override val isActivated: Boolean
        get() = runtime.active

    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var todoRepository: TodoRepository
        private set
    lateinit var rewardRepository: RewardRepository
        private set
    lateinit var thoughtRepository: ThoughtRepository
        private set
    lateinit var journalRepository: JournalRepository
        private set
    lateinit var symptomRepository: SymptomRepository
        private set
    lateinit var mealRepository: MealRepository
        private set
    lateinit var articleRepository: ArticleRepository
    lateinit var dietGuideRepository: DietGuideRepository
        private set
    internal lateinit var focus: FocusRepository
        private set
    lateinit var usageRepository: UsageRepository
        private set
    lateinit var fiveMinuteStartupRepository: FiveMinuteStartupRepository
        private set
    lateinit var reminderScheduler: ReminderScheduler
        private set
    lateinit var unlockBannerController: UnlockBannerController
        private set

    internal val planCoordinator: PlanCoordinator by lazy {
        PlanCoordinator(todoRepository)
    }

    internal val reflectionCoordinator: ReflectionCoordinator by lazy {
        ReflectionCoordinator(journalRepository, rewardRepository)
    }

    internal val healthCoordinator: HealthCoordinator by lazy {
        HealthCoordinator(dietGuideRepository, mealRepository, symptomRepository, pluginScope)
    }

    internal val rewardCoordinator: RewardCoordinator by lazy {
        RewardCoordinator(
            rewardRepository = rewardRepository,
            journalRepository = journalRepository,
            usageRepository = usageRepository,
            settingsRepository = settingsRepository,
            focusUnlockGoalEnabled = {
                this@TodoPlugin::focus.isInitialized && focus.state.value.data.settings.let { it.enabled && it.unlockGoal != null }
            },
        )
    }

    internal val articleCoordinator: ArticleCoordinator by lazy {
        ArticleCoordinator(articleRepository)
    }

    private var reminderSyncJob: Job? = null
    private var lastReminderPullAt: Long? = null

    private var hasOverlayPermState by mutableStateOf(false)
    internal val reflectionDrafts = mutableStateMapOf<String, String>()
    internal val checkinDrafts = mutableStateMapOf<String, CheckinDraft>()
    private var requestedReflectionDay by mutableStateOf<String?>(null)
    private var requestedNotices by mutableStateOf(false)
    private var requestedTabState by mutableStateOf<MainTab?>(null)
    private var requestedOverlayState by mutableStateOf<OverlayPage?>(null)
    private var requestedTodoIdState by mutableStateOf<String?>(null)
    private var requestedMealCaptureState by mutableStateOf<Pair<MealRequest, Boolean>?>(null)
    private var resumeTickState by mutableIntStateOf(0)

    internal fun requireTodoRepository(): TodoRepository {
        val app = appRef ?: error("TodoPlugin has no Application bound")
        onActivate(app)
        return todoRepository
    }

    internal fun requireRewardRepository(): RewardRepository {
        val app = appRef ?: error("TodoPlugin has no Application bound")
        onActivate(app)
        return rewardRepository
    }

    internal fun requireFocusRepository(): FocusRepository {
        val app = appRef ?: error("TodoPlugin has no Application bound")
        onActivate(app)
        return focus
    }

    internal fun requireThoughtRepository(): ThoughtRepository {
        val app = appRef ?: error("TodoPlugin has no Application bound")
        onActivate(app)
        return thoughtRepository
    }

    internal fun requireJournalRepository(): JournalRepository {
        val app = appRef ?: error("TodoPlugin has no Application bound")
        onActivate(app)
        return journalRepository
    }

    internal fun requireUsageRepository(): UsageRepository {
        val app = appRef ?: error("TodoPlugin has no Application bound")
        onActivate(app)
        return usageRepository
    }

    internal fun requireSettingsRepository(): SettingsRepository {
        val app = appRef ?: error("TodoPlugin has no Application bound")
        onActivate(app)
        return settingsRepository
    }

    override fun onRegisterServices(app: Application, registry: ToolboxServiceRegistry) {
        appRef = app
        runtime.enable()
        if (!::settingsRepository.isInitialized) settingsRepository = SettingsRepository(app)
        registry.registerLazy(FocusRepository::class.java, id) { onActivate(app); focus }
        registry.registerLazy(PhoneTodoRuntimeHost::class.java, id) {
            onActivate(app)
            this
        }
        registry.registerLazy(TodoReminderBroadcastHandler::class.java, id) {
            onActivate(app)
            ReminderBroadcastDelegate()
        }
        registry.registerLazy(TodoBootBroadcastHandler::class.java, id) {
            onActivate(app)
            TodoBootBroadcastDelegate()
        }
        registry.registerLazy(TodoStrongAlertDelegateFactory::class.java, id) {
            onActivate(app)
            object : TodoStrongAlertDelegateFactory {
                override fun create(): PluginActivityDelegate = StrongAlertActivityDelegate()
            }
        }
        registry.registerLazy(TodoBackgroundServiceDelegate::class.java, id) {
            onActivate(app)
            TodoBackgroundServiceController()
        }
        registry.registerLazy(TodoWidgetSnapshotProvider::class.java, id) {
            TodoWidgetDataProvider {
                onActivate(app)
                this
            }
        }
    }

    @Synchronized
    override fun onActivate(app: Application) {
        appRef = app
        if (activatedFlag || !enabledFlag) return
        NotificationHelper.ensureChannels(app)

        if (!::settingsRepository.isInitialized) settingsRepository = SettingsRepository(app)
        rewardRepository = RewardRepository(app)
        fiveMinuteStartupRepository = FiveMinuteStartupRepository(app, rewardRepository)
        fiveMinuteStartupRepository.onAwaitingChoice = { session ->
            NotificationHelper.showFiveMinuteStartupChoice(app, session.todoId, session.startedAt)
        }
        todoRepository = TodoRepository(app, rewardRepository)
        thoughtRepository = ThoughtRepository(app)
        journalRepository = JournalRepository(app)
        symptomRepository = SymptomRepository(File(app.filesDir, "phone-todo-data/symptoms")).also {
            it.edited = { if (runtime.active) cloud?.edited("symptoms") }
        }
        mealRepository = MealRepository(app)
        articleRepository = ArticleRepository(app)
        dietGuideRepository = DietGuideRepository(app)
        usageRepository = UsageRepository(app)
        focus = FocusRepository(app, rewardRepository, usageRepository, settingsRepository)
        reminderScheduler = ReminderScheduler(
            app,
            todoRepository,
            journalRepository,
            settingsRepository,
            mealRepository,
            dietGuideRepository,
        ) { runtime.active }
        unlockBannerController = UnlockBannerController(
            context = app,
            usageRepository = usageRepository,
            settingsRepository = settingsRepository,
        )

        todoRepository.onDataMutated = changed@{ _, triggerSync ->
            if (!runtime.active) return@changed
            reminderScheduler.syncAll(fireMissed = false)
            refreshWidgetAsync()
            if (triggerSync) cloud?.edited("todo", "habits")
        }
        rewardRepository.onDataMutated = changed@{ _, triggerSync ->
            if (!runtime.active) return@changed
            if (triggerSync) cloud?.edited("todo")
        }
        thoughtRepository.onDataMutated = changed@{ _, triggerSync ->
            if (!runtime.active) return@changed
            if (triggerSync) cloud?.edited("todo")
        }
        var lastKnownReflectionTime = effectiveReflectionReminderTime(journalRepository.data.value, settingsRepository.settings.value)
        var lastPendingDay: Pair<String, Boolean>? = null
        var lastCheckinsSnapshot = journalRepository.data.value.dailyCheckins
        journalRepository.onDataMutated = changed@{ updatedJournal, triggerSync ->
            if (!runtime.active) return@changed
            val prevReflectionTime = lastKnownReflectionTime
            lastKnownReflectionTime = effectiveReflectionReminderTime(updatedJournal, settingsRepository.settings.value)
            if (prevReflectionTime != lastKnownReflectionTime) {
                settingsRepository.rearmReflectionIfFuture(prevReflectionTime, lastKnownReflectionTime)
            }
            val day = LocalDate.now().toString()
            val pending = reflectionPending(updatedJournal, day)
            if (!triggerSync || !pending || lastPendingDay != (day to pending) || prevReflectionTime != lastKnownReflectionTime) {
                reminderScheduler.rescheduleDaily()
            }
            lastPendingDay = day to pending
            if (updatedJournal.dailyCheckins != lastCheckinsSnapshot) {
                lastCheckinsSnapshot = updatedJournal.dailyCheckins
                settleCompletedFitnessWeeks()
            }
            if (triggerSync) cloud?.edited("habits")
        }
        mealRepository.onDataMutated = changed@{ record, _ ->
            if (record != null) cloud?.edited("meals")
            if (!runtime.active) return@changed
            reminderScheduler.syncAll(fireMissed = false)
        }
        mealRepository.onMealEvent = event@{ event ->
            if (!runtime.active) return@event
            when (event) {
                is MealLifecycleEvent.Created -> {
                    val grant = rewardRepository.awardForMealCreated(event.record)
                    if (grant.awarded && grant.totalPoints > 0) {
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            Toast.makeText(app, "已记餐 +${grant.totalPoints} 分", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                is MealLifecycleEvent.Deleted -> {
                    rewardRepository.revokeForMealDeleted(event.record.id)
                }
            }
        }
        mealRepository.onMealsSynced = synced@{ records ->
            if (!runtime.active) return@synced
            records.filter { it.deletedAt != null }.forEach { deleted ->
                rewardRepository.revokeForMealDeleted(deleted.id)
            }
        }
        articleRepository.onDataMutated = changed@{ triggerSync ->
            if (!runtime.active) return@changed
            if (triggerSync) cloud?.edited("articles")
        }
        dietGuideRepository.onDataMutated = changed@{ triggerSync ->
            if (!runtime.active) return@changed
            reminderScheduler.rescheduleDaily()
            if (triggerSync) cloud?.edited("diet")
        }

        usageRepository.refresh()
        runtime.activate()
        NotificationHelper.retireDietNotices(app)
        deleteJob = pluginScope.launch(Dispatchers.IO) { dietGuideRepository.runDeleteQueue() }
        val legacyReflectionTime = settingsRepository.settings.value.reflectionReminderTime
        if (journalRepository.data.value.reflectionReminderUpdatedAt == 0L && legacyReflectionTime != null) {
            journalRepository.migrateLegacyReflectionReminder(legacyReflectionTime)
            val migrated = settingsRepository.update { it.copy(reflectionReminderTime = null) }
            lastKnownReflectionTime = effectiveReflectionReminderTime(journalRepository.data.value, migrated)
        }
        focus.reminders = ReminderCoordinator(focus, settingsRepository, reminderScheduler, unlockBannerController, this).also { it.start() }
        focus.activate()
        syncIfStale(minIntervalMs = 0L)
        settleYesterdayPhoneRewards(force = false)
        settleCompletedFitnessWeeks()
    }

    @Synchronized
    override fun onEnabledChanged(app: Application, enabled: Boolean, registry: ToolboxServiceRegistry) {
        appRef = app
        if (enabled) {
            onRegisterServices(app, registry)
            onActivate(app)
            syncIfStale(minIntervalMs = 0L)
            if (settingsRepository.settings.value.keepAliveServiceEnabled) {
                HostComponentBridge.getOrNull()?.startTodoService(app)
            }
        } else {
            if (::focus.isInitialized) focus.disable()
            runtime.disable(
                cancelNetwork = {
                    deleteJob?.cancel()
                    reminderSyncJob?.cancel()
                    reminderSyncJob = null
                },
                cancelReminders = {
                    try {
                        val scheduler = if (::reminderScheduler.isInitialized) reminderScheduler else {
                            ReminderScheduler(app, TodoRepository(app), JournalRepository(app), SettingsRepository(app), MealRepository(app)) { false }
                        }
                        scheduler.cancelAll()
                        NotificationHelper.cancelOwnedNotifications(app)
                        StrongAlertAudioController.stop()
                        StrongAlertOverlayController.dismiss()
                        if (::unlockBannerController.isInitialized) unlockBannerController.dismissAnimated()
                    } finally {
                        try {
                            HostComponentBridge.getOrNull()?.stopTodoService(app)
                        } finally {
                            registry.unregisterOwnedBy(id)
                        }
                    }
                },
            )
        }
    }

    override fun onActivityPause(activity: ComponentActivity) {
        if (runtime.active) {
            fiveMinuteStartupRepository.setAppVisible(false)
            focus.setActivityVisible(false)
            focus.reminders?.activity(false)
        }
    }

    override fun onActivityResume(activity: ComponentActivity) {
        if (!activatedFlag || !enabledFlag) return
        fiveMinuteStartupRepository.setAppVisible(true)
        NotificationHelper.cancelFiveMinuteStartupChoice(activity)
        focus.setActivityVisible(true)
        focus.reminders?.activity(true)
        hasOverlayPermState = XiaomiPermissionHelper.hasOverlayPermission(activity)
        resumeTickState++
        focus.refresh(true)
        fiveMinuteStartupRepository.tick(LocalDate.now().toString())
        usageRepository.refresh()
        syncIfStale(minIntervalMs = 10_000L)
        settleYesterdayPhoneRewards(force = false)
        ensureMonitorServiceRunning(activity)
    }

    private fun ensureMonitorServiceRunning(activity: ComponentActivity) {
        if (!activatedFlag || !enabledFlag) return
        if (settingsRepository.settings.value.keepAliveServiceEnabled) {
            HostComponentBridge.getOrNull()?.startTodoService(activity)
        }
    }

    override fun handleIntent(app: Application, intent: Intent): Boolean {
        val fromReminder = ReminderEntry.consume(app, intent)
        if (fromReminder) {
            onActivate(app)
            focus.reminders?.entry()
            requestedOverlayState = null
            requestedTabState = null
            requestedTodoIdState = null
            requestedMealCaptureState = null
        }
        var matched = false
        val tabExtra = intent.getStringExtra(PhoneTodoComponentNames.EXTRA_OPEN_TAB)
            ?: intent.getStringExtra(LEGACY_EXTRA_OPEN_TAB)
        when (tabExtra) {
            "focus" -> {
                requestedOverlayState = OverlayPage.FOCUS
                matched = true
            }
            "stats" -> {
                requestedOverlayState = OverlayPage.STATS
                matched = true
            }
            "habits" -> {
                requestedOverlayState = OverlayPage.HABITS
                matched = true
            }
            "plans" -> {
                requestedTabState = MainTab.PLANS
                matched = true
            }
            "meals", "diet", "dietNotices" -> {
                requestedNotices = tabExtra == "dietNotices"
                requestedTabState = MainTab.MEALS
                matched = true
            }
            "thoughts", "memos" -> {
                requestedTabState = MainTab.THOUGHTS
                matched = true
            }
            "reflections", "journals", "diary" -> {
                val date = PlannerEngine.parseDayKeyOrNull(intent.getStringExtra(PhoneTodoComponentNames.EXTRA_REFLECTION_DAY))
                val today = LocalDate.now()
                requestedReflectionDay = (date?.takeIf { it.year >= 1900 && it <= today } ?: today).toString()
                requestedTabState = MainTab.REFLECTIONS
                matched = true
            }
            "rewards" -> {
                requestedTabState = MainTab.REWARDS
                matched = true
            }
            "today", "todos" -> {
                requestedTabState = MainTab.TODOS
                matched = true
            }
        }
        val mealCaptureType = MealType.fromKey(
            intent.getStringExtra(PhoneTodoComponentNames.EXTRA_MEAL_CAPTURE_TYPE),
        )
        if (mealCaptureType != null) {
            requestedTabState = MainTab.MEALS
            if (fromReminder) {
                val request = reminderScheduler.mealRequest(System.currentTimeMillis(), automatic = false)
                if (request != null && request.slot.key == intent.getStringExtra(ReminderEntry.SLOT) &&
                    request.slot.type == mealCaptureType
                ) {
                    requestedMealCaptureState = request to intent.getBooleanExtra(ReminderEntry.PREVIEWED, false)
                }
            }
            intent.removeExtra(PhoneTodoComponentNames.EXTRA_MEAL_CAPTURE_TYPE)
            matched = true
        }
        val todoId = intent.getStringExtra(PhoneTodoComponentNames.EXTRA_TODO_ID)
            ?: intent.getStringExtra(LEGACY_EXTRA_TODO_ID)
            ?: intent.getStringExtra(ReminderIntentConstants.EXTRA_TODO_ID)
        if (!todoId.isNullOrBlank()) {
            if (StrongAlertAudioController.isActiveFor(todoId)) {
                NotificationHelper.cancelTodoNotification(app, todoId)
            }
            requestedTodoIdState = todoId
            matched = true
        }
        if (intent.getStringExtra("toolbox_plugin") == id) {
            matched = true
        }
        if (matched) {
            onActivate(app)
        }
        return matched
    }

    override fun isTodoActive() = runtime.active

    override fun findActiveTodo(todoId: String): Todo? =
        if (runtime.active) requireTodoRepository().data.value.activeTodos().firstOrNull { it.id == todoId } else null

    override fun toggleTodoDone(todoId: String) {
        if (findActiveTodo(todoId) != null) todoRepository.toggleTodoDone(todoId)
    }

    override fun snoozeReminder(todoId: String, minutes: Long) {
        if (findActiveTodo(todoId) != null) todoRepository.snoozeReminder(todoId, minutes)
    }

    override fun snoozeReflectionReminder(minutes: Long) {
        if (!runtime.active) return
        reminderScheduler.snoozeReflection(minutes)
    }

    override fun advanceReminderAfterFired(todoId: String, firedAt: Long): Todo? =
        if (runtime.active) todoRepository.advanceReminderAfterFired(todoId, firedAt) else null

    override fun syncReminders(fireMissed: Boolean) {
        if (!activatedFlag || !enabledFlag) return
        if (fireMissed) syncIfStale(minIntervalMs = 10_000L, onlyIfMissed = true)
        else reminderScheduler.syncAll(fireMissed = false)
    }

    override fun isKeepAliveServiceEnabled(): Boolean =
        activatedFlag && enabledFlag && settingsRepository.settings.value.keepAliveServiceEnabled

    override fun onScreenOff() {
        if (!activatedFlag || !enabledFlag) return
        focus.screenOff()
        usageRepository.recordScreenOff()
        refreshWidgetAsync()
    }

    override fun onPhoneUnlocked(nowMs: Long) {
        if (!activatedFlag || !enabledFlag) return
        usageRepository.recordUnlock(nowMs)
        focus.unlock()
        refreshWidgetAsync()
    }

    override fun ensureUsageActiveIfInteractive(interactiveAndUnlocked: Boolean) {
        if (activatedFlag && enabledFlag) {
            usageRepository.ensureActiveSessionIfInteractive(interactiveAndUnlocked)
        }
    }

    override fun refreshDailyReminders() {
        if (runtime.active) reminderScheduler.refreshDaily()
    }

    override fun onDailyAlarm() {
        if (!runtime.active) return
        focus.refresh(true)
        settingsRepository.updateFocus(rewardRepository)
        settleCompletedFitnessWeeks()
        reminderScheduler.syncAll(fireMissed = true)
        if (driveTodo) syncIfStale(minIntervalMs = 10_000L)
    }

    override fun onWeeklyReportAlarm() {
        if (!runtime.active) return
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        if (!WeeklyReportEngine.shouldGenerateAt(now, zone)) return
        val weekKey = PlannerEngine.weekKeyOfDay(Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString())
        val report = WeeklyReportEngine.report(
            currentWeekKey = weekKey,
            journal = journalRepository.data.value,
            focus = focus.state.value.data,
            rewards = rewardRepository.data.value,
        )
        NotificationHelper.showWeeklyReport(appRef ?: return, report)
    }

    override fun onPeriodicTick() {
        if (!activatedFlag || !enabledFlag) return
        focus.refresh(System.currentTimeMillis() - focus.state.value.lastCheck > 15 * 60_000)
        usageRepository.refresh()
        syncReminders(fireMissed = true)
        settleYesterdayPhoneRewards(force = false)
        settleCompletedFitnessWeeks()
    }

    fun settleCompletedFitnessWeeks(nowMs: Long = System.currentTimeMillis()): Int {
        if (!activatedFlag || !enabledFlag) return 0
        return rewardCoordinator.settleCompletedFitnessWeeks(nowMs)
    }

    fun settleYesterdayPhoneRewards(force: Boolean = false, nowMs: Long = System.currentTimeMillis()): Int {
        if (!activatedFlag || !enabledFlag) return 0
        return rewardCoordinator.settleYesterdayPhoneRewards(force = force, nowMs = nowMs)
    }

    override fun refreshUsageOverview(nowMs: Long): UsageOverview =
        if (runtime.active) usageRepository.refresh(nowMs) else UsageOverview()

    override fun activePendingTodos(): List<Todo> =
        if (runtime.active) requireTodoRepository().data.value.activeTodos().filter { !it.done } else emptyList()

    @Synchronized
    private fun syncIfStale(minIntervalMs: Long, onlyIfMissed: Boolean = false) {
        if (!activatedFlag || !enabledFlag) return
        val now = System.currentTimeMillis()
        if (driveTodo && ReminderCalculator.needsPullBeforeMissedReminders(
                todoRepository.data.value.todos,
                now,
                lastReminderPullAt,
                minIntervalMs,
                onlyIfMissed,
            )
        ) {
            if (reminderSyncJob?.isActive == true) {
                refreshDailyReminders()
                return
            }
            lastReminderPullAt = now
            refreshDailyReminders()
            reminderScheduler.syncAll(fireMissed = false)
            reminderSyncJob = pluginScope.launch {
                try {
                    cloud?.sync()
                } finally {
                    if (runtime.active) reminderScheduler.syncAll(fireMissed = true)
                }
            }
            return
        }
        reminderScheduler.syncAll(fireMissed = true)
    }

    fun refreshWidgetAsync() {
        val app = appRef ?: return
        pluginScope.launch {
            HostComponentBridge.getOrNull()?.updateTodoWidgets(app)
        }
    }

    @Composable
    override fun rememberSummary(): PluginSummary {
        if (!activatedFlag) return PluginSummary(statusText = subtitle)
        val data by todoRepository.data.collectAsState()
        val rewardData by rewardRepository.data.collectAsState()
        val nowMs = System.currentTimeMillis()
        val todayKey = PlannerEngine.todayDayKey(nowMs)
        val todayPending = remember(data, todayKey) {
            val active = data.activeTodos()
            val byId = active.associateBy { it.id }
            active.count { todo -> PlannerEngine.isTodayPendingTodo(todo, todayKey, byId) }
        }
        val activePlansCount = remember(data) {
            data.activePlans().count { it.parentId == null && it.status != PlanStatus.ARCHIVED && !it.isCompleted() }
        }
        val balance = remember(rewardData) { rewardData.availableBalance() }
        val statusText = when {
            todayPending > 0 -> "今日 $todayPending 项待办 · 可用 $balance 积分"
            activePlansCount > 0 -> "今日待办已清零 · 可用 $balance 积分"
            else -> "可用 $balance 积分 · 轻松状态"
        }
        return PluginSummary(
            statusText = statusText,
            badgeCount = todayPending,
            hasAlertDot = false,
        )
    }

    @Composable
    override fun Content(host: ToolboxHostContext, activity: ComponentActivity) {
        onActivate(activity.application)

        val notifPermLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission(),
        ) {
            if (enabledFlag) {
                refreshDailyReminders()
                ensureMonitorServiceRunning(activity)
            }
        }

        LaunchedEffect(Unit) {
            hasOverlayPermState = XiaomiPermissionHelper.hasOverlayPermission(activity)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !XiaomiPermissionHelper.hasNotificationPermission(activity) &&
                !activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
            ) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (enabledFlag) {
                ensureMonitorServiceRunning(activity)
            }
        }

        val hostTheme by host.themeMode.collectAsState()
        val mappedTheme = remember(hostTheme) {
            when (hostTheme) {
                ToolboxThemeMode.SYSTEM -> ThemeMode.SYSTEM
                ToolboxThemeMode.LIGHT -> ThemeMode.LIGHT
                ToolboxThemeMode.DARK -> ThemeMode.DARK
                ToolboxThemeMode.AMOLED -> ThemeMode.AMOLED
            }
        }

        PhoneToDoTheme(themeMode = mappedTheme) {
            TodoPluginRoot(
                plugin = this,
                host = host,
                activity = activity,
                hasOverlayPermission = hasOverlayPermState,
                resumeTick = resumeTickState,
                requestedTab = requestedTabState,
                requestedReflectionDay = requestedReflectionDay,
                onReflectionDayConsumed = { day -> if (requestedReflectionDay == day) requestedReflectionDay = null },
                requestedNotices = requestedNotices,
                onRequestedTabConsumed = {
                    requestedTabState = null
                    requestedNotices = false
                },
                requestedOverlay = requestedOverlayState,
                onRequestedOverlayConsumed = { requestedOverlayState = null },
                requestedTodoId = requestedTodoIdState,
                onRequestedTodoIdConsumed = { requestedTodoIdState = null },
                requestedMealCapture = requestedMealCaptureState,
                onRequestedMealCaptureConsumed = { requestedMealCaptureState = null },
            )
        }
    }

    companion object {
        const val PLUGIN_ID = "todo"
        private const val LEGACY_EXTRA_OPEN_TAB = "extra_open_tab"
        private const val LEGACY_EXTRA_TODO_ID = "todoId"
    }
}
