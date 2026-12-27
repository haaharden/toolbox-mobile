package com.self.phonetodo

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.self.phonetodo.coordinators.ReminderPort
import com.self.phonetodo.coordinators.TodoCoordinator
import com.self.phonetodo.domain.MealRequest
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.computeReflectionSnoozeUntil
import com.self.phonetodo.domain.textCards
import com.self.phonetodo.model.MainTab
import com.self.phonetodo.model.MealType
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PlanScope
import com.self.phonetodo.model.PlanStatus
import com.self.phonetodo.model.RewardItem
import com.self.phonetodo.model.RewardRule
import com.self.phonetodo.model.RewardTriggerKind
import com.self.phonetodo.model.Thought
import com.self.phonetodo.model.Todo
import com.self.phonetodo.reminder.Interruptions
import com.self.phonetodo.reminder.NotificationHelper
import com.self.phonetodo.ui.article.ArticleScreen
import com.self.phonetodo.ui.components.EditorDraftFlushRegistry
import com.self.phonetodo.ui.components.LocalEditorDraftFlushRegistry
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.focus.FocusCard
import com.self.phonetodo.ui.focus.FocusSummary
import com.self.phonetodo.ui.journal.ReflectionsScreen
import com.self.phonetodo.ui.meals.CaptureReview
import com.self.phonetodo.ui.meals.DietServices
import com.self.phonetodo.ui.meals.MealPage
import com.self.phonetodo.ui.meals.MealsScreenContent
import com.self.phonetodo.ui.meals.ReviewPhoto
import com.self.phonetodo.ui.plan.PlanScreen
import com.self.phonetodo.ui.reward.LocalAutoPointsEnabled
import com.self.phonetodo.ui.reward.LocalScoreMotion
import com.self.phonetodo.ui.reward.RewardScreen
import com.self.phonetodo.ui.shell.AppleFloatingDock
import com.self.phonetodo.ui.shell.MoreScreen
import com.self.phonetodo.ui.shell.TodoMainTopBar
import com.self.phonetodo.ui.shell.TopBarState
import com.self.phonetodo.ui.thought.ThoughtScreen
import com.self.phonetodo.ui.thought.IdeaTasks
import com.self.phonetodo.ui.todo.TodoScreen
import com.self.phonetodo.ui.todo.showTodayFocusCard
import com.self.toolbox.coreui.LocalToolboxPluginMenu
import com.self.toolbox.pluginapi.CloudOwner
import com.self.toolbox.pluginapi.HostComponentBridge
import com.self.toolbox.pluginapi.ToolboxHostContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.WeakReference
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun TodoPluginRoot(
    plugin: TodoPlugin,
    host: ToolboxHostContext,
    activity: ComponentActivity,
    hasOverlayPermission: Boolean,
    resumeTick: Int,
    requestedTab: MainTab?,
    requestedReflectionDay: String?,
    onReflectionDayConsumed: (String) -> Unit,
    requestedNotices: Boolean,
    onRequestedTabConsumed: () -> Unit,
    requestedOverlay: OverlayPage?,
    onRequestedOverlayConsumed: () -> Unit,
    requestedTodoId: String?,
    onRequestedTodoIdConsumed: () -> Unit,
    requestedMealCapture: Pair<MealRequest, Boolean>?,
    onRequestedMealCaptureConsumed: () -> Unit,
) {
    val todoData by plugin.todoRepository.data.collectAsState()
    val journalData by plugin.journalRepository.data.collectAsState()
    val rewardData by plugin.rewardRepository.data.collectAsState()
    val startupSession by plugin.fiveMinuteStartupRepository.session.collectAsState()
    val focusBook by plugin.focus.state.collectAsState()
    var localScore by remember { mutableStateOf(WeakReference(rewardData)) }
    fun noteScoreChange() {
        localScore = WeakReference(plugin.rewardRepository.data.value)
    }
    val thoughtData by plugin.thoughtRepository.data.collectAsState()
    val drive = (host.application as? CloudOwner)?.cloud
    val mealData by plugin.mealRepository.data.collectAsState()
    val articleData by plugin.articleRepository.data.collectAsState()
    val symptomData by plugin.symptomRepository.data.collectAsState()
    val dietGuideData by plugin.dietGuideRepository.data.collectAsState()
    val recoveryNotice by plugin.todoRepository.recoveryNotice.collectAsState()
    val usageOverview by plugin.usageRepository.overview.collectAsState()
    val settings by plugin.settingsRepository.settings.collectAsState()
    var isMealSyncing by remember { mutableStateOf(false) }
    val isMonitorRunning = HostComponentBridge.getOrNull()?.todoServiceRunning?.collectAsState()?.value ?: false
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    val view = LocalView.current
    val editorFlushRegistry = remember { EditorDraftFlushRegistry() }
    var currentTab by rememberSaveable { mutableStateOf(MainTab.TODOS) }
    var returnToMore by rememberSaveable { mutableStateOf(false) }
    fun switchTab(next: MainTab, fromMore: Boolean = false) {
        currentTab = next
        returnToMore = fromMore
    }
    val quickDraft = remember { mutableStateOf("") }
    var privacyPeek by rememberSaveable { mutableStateOf(false) }
    var todoRange by rememberSaveable { mutableIntStateOf(0) }
    var todoPagerProgress by remember { mutableFloatStateOf(todoRange.toFloat()) }
    var mealsActiveTab by rememberSaveable { mutableIntStateOf(0) }
    var mealsPagerProgress by remember { mutableFloatStateOf(mealsActiveTab.toFloat()) }
    var selectedMealDate by rememberSaveable { mutableStateOf(PlannerEngine.todayDayKey()) }
    var lastObservedMealToday by remember { mutableStateOf(PlannerEngine.todayDayKey()) }
    var review by remember { mutableStateOf<CaptureReview?>(null) }
    var pendingCaptureCardId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCaptureMealKey by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCaptureFilePath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCaptureDateKey by rememberSaveable { mutableStateOf<String?>(null) }
    var measuredDockHeightDp by remember { mutableStateOf(80.dp) }
    var overlayPage by remember { mutableStateOf(OverlayPage.NONE) }
    var habitsReturnPage by remember { mutableStateOf(OverlayPage.NONE) }
    var pendingRuleCreateKind by remember { mutableStateOf<RewardTriggerKind?>(null) }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var actionBanner by remember { mutableStateOf<ActionBannerState?>(null) }

    var showTodoEditor by remember { mutableStateOf(false) }
    var editingTodo by remember { mutableStateOf<Todo?>(null) }
    var returnToParentTodoId by remember { mutableStateOf<String?>(null) }
    var todoEditorDefaultPlanId by remember { mutableStateOf<String?>(null) }
    var reschedulingTodo by remember { mutableStateOf<Todo?>(null) }

    var showThoughtEditor by remember { mutableStateOf(false) }
    var editingThought by remember { mutableStateOf<Thought?>(null) }

    var showRewardEditor by remember { mutableStateOf(false) }
    var editingRewardItem by remember { mutableStateOf<RewardItem?>(null) }

    var selectedPlanCategoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedPlanColumn by rememberSaveable { mutableStateOf("now") }
    var editingPlanDraft by remember { mutableStateOf<Plan?>(null) }
    var editingPlanColumn by remember { mutableStateOf("now") }
    var pendingDeletePlan by remember { mutableStateOf<Plan?>(null) }

    var showMealSettingsSheet by remember { mutableStateOf(false) }
    var showBotCommandSheet by remember { mutableStateOf(false) }

    var activeViewedDay by remember { mutableStateOf(PlannerEngine.todayDayKey()) }
    fun newTodoForDay(day: String) {
        activeViewedDay = day
        returnToParentTodoId = null
        editingTodo = null
        todoEditorDefaultPlanId = null
        showTodoEditor = true
    }
    var localRequestedReflectionDay by remember { mutableStateOf<String?>(null) }

    val todayKey = remember(nowMillis) { PlannerEngine.todayDayKey(nowMillis) }
    val yesterdayKey = remember(todayKey) { PlannerEngine.shiftDayKey(todayKey, -1L) }

    val coordinator = remember(plugin) {
        TodoCoordinator(
            todoRepository = plugin.todoRepository,
            journalRepository = plugin.journalRepository,
            rewardRepository = plugin.rewardRepository,
            settingsRepository = plugin.settingsRepository,
            reminderScheduler = object : ReminderPort {
                override fun refreshDaily() = plugin.reminderScheduler.refreshDaily()
                override fun snoozeReflection(minutes: Long, nowMs: Long) =
                    plugin.reminderScheduler.snoozeReflection(minutes, nowMs)
                override fun syncAll(fireMissed: Boolean) = plugin.reminderScheduler.syncAll(fireMissed)
            },
        )
    }

    fun handleSendPlanToToday(plan: Plan) {
        Toast.makeText(activity, coordinator.sendPlanToToday(plan), Toast.LENGTH_SHORT).show()
    }

    fun openHabits(from: OverlayPage = OverlayPage.NONE) {
        habitsReturnPage = from
        overlayPage = OverlayPage.HABITS
    }

    fun openStatsOverlay() {
        plugin.usageRepository.refresh()
        overlayPage = OverlayPage.STATS
    }

    fun handleToggleTodo(id: String) {
        val outcome = coordinator.toggleTodo(id)
        noteScoreChange()
        if (outcome == null) return
        actionBanner = ActionBannerState(
            id = System.nanoTime(),
            message = outcome.message,
            actionLabel = outcome.actionLabel,
            onAction = outcome.onAction,
            completion = true,
        )
    }

    fun handleToggleHabit(id: String, day: String) {
        coordinator.toggleHabit(id, day)
        noteScoreChange()
    }

    fun addCustomEntry(title: String, pts: Int, detail: String) {
        coordinator.addCustomBonus(title, pts, detail, todayKey).onSuccess { outcome ->
            noteScoreChange()
            actionBanner = ActionBannerState(
                id = System.nanoTime(),
                message = outcome.message,
                actionLabel = outcome.actionLabel,
                onAction = outcome.onAction,
            )
        }.onFailure { err ->
            Toast.makeText(activity, err.message ?: "记录失败", Toast.LENGTH_SHORT).show()
        }
    }

    fun saveIdea(write: () -> Thought?): Boolean {
        val topic = runCatching(write).getOrNull()
        if (topic == null) {
            Toast.makeText(activity, "未能保存，请检查内容是否已变更后重试", Toast.LENGTH_SHORT).show()
            return false
        }
        // Once the idea is durable, a separate points write must not ask the user to submit it again.
        runCatching {
            plugin.reflectionCoordinator.saveDailyThought(todayKey, "推进《${topic.title.trim().take(24)}》", "yes")
            noteScoreChange()
        }.onFailure { Toast.makeText(activity, "想法已保存，暂时无法记分", Toast.LENGTH_SHORT).show() }
        return true
    }

    fun triggerManualRule(rule: RewardRule) {
        coordinator.triggerManualRule(rule, todayKey).onSuccess { outcome ->
            noteScoreChange()
            actionBanner = ActionBannerState(
                id = System.nanoTime(),
                message = outcome.message,
                actionLabel = outcome.actionLabel,
                onAction = outcome.onAction,
            )
        }.onFailure { err ->
            Toast.makeText(activity, err.message ?: "暂时无法记分", Toast.LENGTH_SHORT).show()
        }
    }

    fun setReflectionTime(time: String?) {
        coordinator.setReflectionTime(time)
    }

    fun handleSnoozeReflection() {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val endOfDay = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val target = computeReflectionSnoozeUntil(now, zone = zone)
        coordinator.snoozeReflectionReminder(nowMs = now)
        val msg = if (target < endOfDay) "已延后 30 分钟提醒" else "今晚不再提醒"
        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
    }

    fun setMealReminderTime(mealType: MealType, time: String?) {
        coordinator.setMealReminderTime(mealType, time)
    }

    fun resolveMealCapturedAt(targetDateKey: String): Long = coordinator.resolveMealCapturedAt(targetDateKey)

    fun saveMealCapture(
        type: MealType,
        targetDate: String,
        fallbackError: String,
        cardId: String?,
        onSavedCleanup: (() -> Unit)? = null,
        compress: () -> Result<ByteArray>,
    ) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                compress().mapCatching { bytes ->
                    plugin.healthCoordinator.saveCapturedPhoto(
                        mealType = type,
                        jpegBytes = bytes,
                        capturedAt = resolveMealCapturedAt(targetDate),
                        cardId = cardId,
                    )
                }
            }
            result.onSuccess {
                onSavedCleanup?.invoke()
                Toast.makeText(activity, "已保存", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(activity, fallbackError, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val mealCameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { success ->
        plugin.focus.reminders?.returned()
        val path = pendingCaptureFilePath
        val type = MealType.fromKey(pendingCaptureMealKey) ?: MealType.SNACK
        val targetDate = pendingCaptureDateKey ?: todayKey
        val cardId = pendingCaptureCardId
        pendingCaptureCardId = null
        pendingCaptureFilePath = null
        pendingCaptureMealKey = null
        pendingCaptureDateKey = null
        val file = path?.let(::File)
        if (success && file != null && file.isFile) {
            saveMealCapture(
                type = type,
                targetDate = targetDate,
                fallbackError = if (cardId == null) "处理照片失败" else "补照失败，请检查原记录后重试",
                cardId = cardId,
                onSavedCleanup = { runCatching { file.delete() } },
            ) {
                plugin.healthCoordinator.compressFile(file)
            }
        } else {
            file?.let { runCatching { it.delete() } }
        }
    }

    val mealGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        plugin.focus.reminders?.returned()
        val type = MealType.fromKey(pendingCaptureMealKey) ?: MealType.SNACK
        val targetDate = pendingCaptureDateKey ?: todayKey
        val cardId = pendingCaptureCardId
        pendingCaptureCardId = null
        pendingCaptureMealKey = null
        pendingCaptureDateKey = null
        if (uri != null) {
            saveMealCapture(type, targetDate, if (cardId == null) "读取相册照片失败" else "补照失败，请检查原记录后重试", cardId) {
                plugin.healthCoordinator.compressUri(activity, uri)
            }
        }
    }

    fun launchMealCamera(mealType: MealType, targetDateKey: String = selectedMealDate, cardId: String? = null) {
        val dir = File(activity.cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, "meal_${mealType.key}_${System.currentTimeMillis()}.jpg")
        val uri = runCatching {
            FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
        }.getOrNull()
        if (uri == null) {
            Toast.makeText(activity, "无法初始化相机缓存路径，请改用相册选择", Toast.LENGTH_SHORT).show()
            return
        }
        pendingCaptureCardId = cardId
        pendingCaptureMealKey = mealType.key
        pendingCaptureFilePath = file.absolutePath
        pendingCaptureDateKey = targetDateKey
        runCatching {
            plugin.focus.reminders?.media(true)
            mealCameraLauncher.launch(uri)
        }.onFailure {
            plugin.focus.reminders?.returned()
            pendingCaptureMealKey = null
            pendingCaptureCardId = null
            pendingCaptureFilePath = null
            pendingCaptureDateKey = null
            runCatching { file.delete() }
            Toast.makeText(activity, "无法打开系统相机，请改用相册选择", Toast.LENGTH_SHORT).show()
        }
    }

    fun launchMealGallery(mealType: MealType, targetDateKey: String = selectedMealDate, cardId: String? = null) {
        pendingCaptureCardId = cardId
        pendingCaptureMealKey = mealType.key
        pendingCaptureDateKey = targetDateKey
        runCatching {
            plugin.focus.reminders?.media(false)
            mealGalleryLauncher.launch("image/*")
        }.onFailure {
            plugin.focus.reminders?.returned()
            pendingCaptureMealKey = null
            pendingCaptureCardId = null
            pendingCaptureDateKey = null
            Toast.makeText(activity, "无法打开系统相册", Toast.LENGTH_SHORT).show()
        }
    }

    fun take(type: MealType, day: String, camera: Boolean, id: String?) {
        if (Interruptions.inCall(activity)) return
        if (camera) launchMealCamera(type, day, id) else launchMealGallery(type, day, id)
    }

    fun reviewPhoto(
        type: MealType, day: String, camera: Boolean, previewed: Boolean,
        explicit: String? = null, request: MealRequest? = null,
    ) {
        if (Interruptions.inCall(activity)) return
        val cards = (request?.cards ?: plugin.mealRepository.data.value.textCards(day, type))
            .filter { explicit == null || explicit == it.id }
        if (explicit != null && cards.isEmpty()) return
        val notes = if (previewed) emptyList() else plugin.dietGuideRepository.data.value.activeNotices().map { it.text }
        if (notes.isEmpty() && cards.size <= 1) {
            if (request != null) plugin.reminderScheduler.markMeal(request)
            take(type, day, camera, cards.singleOrNull()?.id)
        } else review = CaptureReview(type, day, camera, cards, notes, request)
    }

    LaunchedEffect(todayKey) {
        if (selectedMealDate == lastObservedMealToday || selectedMealDate > todayKey) {
            selectedMealDate = todayKey
        }
        lastObservedMealToday = todayKey
    }
    LaunchedEffect(resumeTick) {
        nowMillis = System.currentTimeMillis()
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowMillis = System.currentTimeMillis()
        }
    }
    LaunchedEffect(actionBanner?.id) {
        if (actionBanner != null) {
            delay(5_000L)
            actionBanner = null
        }
    }

    fun flushAndDismissEditors(keepTodoId: String? = null): Boolean {
        val keepActiveTodo = keepTodoId != null && showTodoEditor && editingTodo?.id == keepTodoId
        try {
            editorFlushRegistry.flushAll(excludeKey = if (keepActiveTodo) keepTodoId else null)
        } catch (_: Exception) {
            Toast.makeText(activity, "未保存，草稿已保留，请重试", Toast.LENGTH_LONG).show()
            return false
        }
        review = null
        showThoughtEditor = false
        editingThought = null
        showRewardEditor = false
        editingRewardItem = null
        editingPlanDraft = null
        pendingDeletePlan = null
        showMealSettingsSheet = false
        showBotCommandSheet = false
        reschedulingTodo = null
        if (!keepActiveTodo) {
            showTodoEditor = false
            editingTodo = null
            returnToParentTodoId = null
        }
        return true
    }

    LaunchedEffect(requestedTab) {
        if (requestedTab != null) {
            if (!flushAndDismissEditors()) return@LaunchedEffect
            switchTab(requestedTab)
            if (requestedTab == MainTab.MEALS) mealsActiveTab = if (requestedNotices) MealPage.NOTICES.ordinal else 0
            overlayPage = OverlayPage.NONE
            if (requestedTab == MainTab.TODOS) {
                todoRange = 0
            } else if (requestedTab == MainTab.REFLECTIONS) {
                nowMillis = System.currentTimeMillis()
            }
            onRequestedTabConsumed()
        }
    }

    LaunchedEffect(requestedMealCapture) {
        if (requestedMealCapture != null) {
            if (!flushAndDismissEditors()) return@LaunchedEffect
            switchTab(MainTab.MEALS)
            overlayPage = OverlayPage.NONE
            mealsActiveTab = 0
            val (request, previewed) = requestedMealCapture
            selectedMealDate = request.slot.day
            onRequestedMealCaptureConsumed()
            if (plugin.reminderScheduler.mealRequest(System.currentTimeMillis(), false) == request) {
                reviewPhoto(request.slot.type, request.slot.day, true, previewed, request = request)
            }
        }
    }

    review?.let { capture ->
        fun valid(): Boolean = !Interruptions.inCall(activity) && (capture.request == null ||
            plugin.reminderScheduler.mealRequest(System.currentTimeMillis(), false) == capture.request)
        LaunchedEffect(capture) {
            if (valid()) capture.request?.let { plugin.reminderScheduler.markMeal(it) }
            while (valid()) delay(250)
            if (review == capture) review = null
        }
        ReviewPhoto(capture, close = {
            review = null
            capture.request?.let { plugin.reminderScheduler.markMeal(it, skipped = true) }
        }) { id ->
            review = null
            if (valid()) take(capture.type, capture.day, capture.camera, id)
        }
    }

    LaunchedEffect(requestedOverlay) {
        if (requestedOverlay != null) {
            if (!flushAndDismissEditors()) return@LaunchedEffect
            when (requestedOverlay) {
                OverlayPage.HABITS -> openHabits()
                OverlayPage.FOCUS -> overlayPage = OverlayPage.FOCUS
                else -> openStatsOverlay()
            }
            onRequestedOverlayConsumed()
        }
    }

    LaunchedEffect(requestedTodoId, todoData) {
        if (requestedTodoId != null) {
            val alreadyEditingTarget = showTodoEditor && editingTodo?.id == requestedTodoId
            if (!flushAndDismissEditors(keepTodoId = if (alreadyEditingTarget) requestedTodoId else null)) return@LaunchedEffect
            val latestTodos = plugin.requireTodoRepository().data.value.activeTodos()
            val target = latestTodos.firstOrNull { it.id == requestedTodoId }
                ?: todoData.activeTodos().firstOrNull { it.id == requestedTodoId }
            switchTab(MainTab.TODOS)
            overlayPage = OverlayPage.NONE
            if (!alreadyEditingTarget && target != null) {
                editingTodo = target
                todoEditorDefaultPlanId = target.planId
                showTodoEditor = true
            }
            onRequestedTodoIdConsumed()
        }
    }

    LaunchedEffect(recoveryNotice) {
        val msg = recoveryNotice
        if (!msg.isNullOrBlank()) {
            Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
            plugin.todoRepository.consumeRecoveryNotice()
        }
    }

    val anyEditorOpen = showTodoEditor || showThoughtEditor || showRewardEditor || showMealSettingsSheet || showBotCommandSheet || editingPlanDraft != null
    BackHandler(enabled = overlayPage == OverlayPage.NONE && !anyEditorOpen && currentTab != MainTab.TODOS) {
        switchTab(if (returnToMore) MainTab.MORE else MainTab.TODOS)
    }

    val currentLocalDate = remember(nowMillis) {
        Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault()).toLocalDate()
    }
    val todayFormatted = remember(currentLocalDate) {
        val wd = when (currentLocalDate.dayOfWeek) {
            DayOfWeek.MONDAY -> "星期一"
            DayOfWeek.TUESDAY -> "星期二"
            DayOfWeek.WEDNESDAY -> "星期三"
            DayOfWeek.THURSDAY -> "星期四"
            DayOfWeek.FRIDAY -> "星期五"
            DayOfWeek.SATURDAY -> "星期六"
            DayOfWeek.SUNDAY -> "星期日"
        }
        "${currentLocalDate.monthValue}月${currentLocalDate.dayOfMonth}日  $wd"
    }

    val activePlans = remember(todoData) { todoData.activePlans() }
    val activeThoughts = remember(thoughtData) { thoughtData.activeThoughts() }
    val activeArticles = remember(articleData) { articleData.activeArticles() }
    val activeBotCommands = remember(articleData) { articleData.activeCommands() }
    val pendingBotCommandCount = remember(activeBotCommands) { activeBotCommands.count { it.status == "pending" } }
    val overlayVisible = overlayPage != OverlayPage.NONE

    CompositionLocalProvider(
        LocalEditorDraftFlushRegistry provides editorFlushRegistry,
        LocalAutoPointsEnabled provides rewardData.autoPointsEnabled,
        LocalScoreMotion provides (localScore.get() === rewardData),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding(),
                ) {
                    val activeTodosForBar = remember(todoData) { todoData.activeTodos() }
                    val todosByIdForBar = remember(activeTodosForBar) { activeTodosForBar.associateBy { it.id } }
                    val todayPendingCount = remember(activeTodosForBar, todayKey, todosByIdForBar) {
                        activeTodosForBar.count { !it.done && PlannerEngine.todoRangeIndex(it, todayKey, todosByIdForBar) == 0 }
                    }
                    val allPendingCount = remember(activeTodosForBar) { activeTodosForBar.count { !it.done } }
                    val thisWeekDays = remember(todayKey) { PlannerEngine.daysOfWeek(PlannerEngine.weekKeyOfDay(todayKey)) }
                    val thisWeekCount = remember(activeTodosForBar, thisWeekDays, todosByIdForBar) {
                        val weekSet = thisWeekDays.toSet()
                        activeTodosForBar.count { task ->
                            if (task.done) return@count false
                            val direct = PlannerEngine.effectiveTodoDay(task, todosByIdForBar)
                            direct != null && direct in weekSet
                        }
                    }
                    val selectedDayMealCount = remember(mealData, symptomData, selectedMealDate) {
                        mealData.recordsForDate(selectedMealDate).size +
                            symptomData.records.count { it.deletedAt == null && it.occurredAt.take(10) == selectedMealDate }
                    }
                    val leafPlanCount = remember(activePlans) {
                        activePlans.count {
                            it.status != PlanStatus.ARCHIVED && (it.stage != null || it.weight != null && !it.pinned)
                        }
                    }
                    val rewardBalance = remember(rewardData) { rewardData.availableBalance() }

                    TodoMainTopBar(
                        state = TopBarState(
                            currentTab = currentTab,
                            todayPendingCount = todayPendingCount,
                            thisWeekCount = thisWeekCount,
                            allPendingCount = allPendingCount,
                            todoPagerProgress = todoPagerProgress,
                            leafPlanCount = leafPlanCount,
                            canAddPlanLeaf = true,
                            mealCounts = remember(dietGuideData, selectedDayMealCount) {
                                with(dietGuideData) {
                                    listOf(
                                        selectedDayMealCount,
                                        activeIngredients().size,
                                        activeSeasonings().size,
                                        activeRecipes().size,
                                        activeNotices().size,
                                        activeMinefields().size,
                                    )
                                }
                            },
                            mealsPagerProgress = mealsPagerProgress,
                            todayFormatted = todayFormatted,
                            rewardBalance = rewardBalance,
                            addingTodo = showTodoEditor && editingTodo == null,
                        ),
                        pluginMenu = { LocalToolboxPluginMenu.current.invoke() },
                        onOpenPluginSwitcher = { host.openPluginSwitcher() },
                        onSelectTodoRange = { todoRange = it },
                        onAddTodo = { newTodoForDay(todayKey) },
                        onAddTheme = {
                            editingPlanColumn = "now"
                            editingPlanDraft = Plan(id = "", title = "", parentId = null, color = "pine")
                        },
                        onAddPlan = {
                            val targetParent = selectedPlanCategoryId?.takeIf { id ->
                                activePlans.any { it.id == id && it.status != PlanStatus.ARCHIVED }
                            }
                            editingPlanColumn = if (targetParent == null) "now" else selectedPlanColumn
                            editingPlanDraft = Plan(id = "", title = "", parentId = targetParent, stage = editingPlanColumn, weight = "secondary")
                        },
                        onSelectMealsTab = { mealsActiveTab = it },
                        onOpenStats = ::openStatsOverlay,
                        onOpenSettings = { overlayPage = OverlayPage.SETTINGS },
                    )

                    val pageBottomPadding = measuredDockHeightDp + 16.dp
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (currentTab) {
                            MainTab.TODOS -> TodoScreen(
                                data = todoData,
                                onOpenPlans = { switchTab(MainTab.PLANS) },
                                today = todayKey,
                                range = todoRange,
                                onRangeChange = { todoRange = it },
                                privacyPeek = privacyPeek,
                                onPrivacy = { privacyPeek = !privacyPeek },
                                onPagerProgress = { todoPagerProgress = it },
                                bottomPadding = pageBottomPadding,
                                edit = { editingTodo = it; returnToParentTodoId = null; showTodoEditor = true },
                                toggle = ::handleToggleTodo,
                                reschedule = { reschedulingTodo = it },
                                postponeIds = { ids ->
                                    val count = plugin.todoRepository.batchSetPlan(ids, PlanScope.DAY, todayKey)
                                    if (count > 0) Toast.makeText(activity, "已顺延 $count 项到今日", Toast.LENGTH_SHORT).show()
                                },
                                deleteTodo = { target ->
                                    val deleted = plugin.todoRepository.deleteTodo(target.id)
                                    if (deleted != null) {
                                        val label = deleted.previous.text.take(14) + if (deleted.previous.text.length > 14) "…" else ""
                                        actionBanner = ActionBannerState(
                                            id = System.nanoTime(),
                                            message = "已删除「$label」",
                                            actionLabel = "撤销",
                                            onAction = { plugin.todoRepository.undoTodoChange(deleted) },
                                        )
                                    }
                                },
                                manageHabits = { openHabits() },
                                checkHabit = ::handleToggleHabit,
                                updateHabitReminder = { habit, nextTime ->
                                    plugin.todoRepository.updateHabit(habit.copy(reminderTime = nextTime))
                                },
                                showFocusCard = focusBook.showTodayFocusCard(nowMillis, privacyPeek),
                                focusContent = {
                                    FocusCard(
                                        plugin.focus,
                                        settings.focusTracker,
                                        privacyPeek,
                                        open = { overlayPage = OverlayPage.FOCUS },
                                    )
                                },
                                onAddTodoForDay = ::newTodoForDay,
                                startupSession = startupSession,
                                onStartFiveMinute = { todoId -> plugin.fiveMinuteStartupRepository.start(todoId) },
                                onTickFiveMinute = { plugin.fiveMinuteStartupRepository.tick(todayKey) },
                                onChooseFiveMinuteFormal = { enterFormal ->
                                    val startup = plugin.fiveMinuteStartupRepository.chooseFormalFocus(enterFormal)
                                    if (enterFormal && startup != null) {
                                        plugin.focus.recordStartupFocus(
                                            todoId = startup.todoId,
                                            startedAt = startup.startedAt,
                                            endedAt = startup.endsAt,
                                        )
                                        val minutes = plugin.focus.state.value.prefs.minutes ?: 25
                                        plugin.focus.start(minutes, plugin.focus.state.value.prefs.restrict)
                                        overlayPage = OverlayPage.FOCUS
                                    }
                                },
                                onStopFiveMinute = {
                                    plugin.fiveMinuteStartupRepository.cancel()
                                    NotificationHelper.cancelFiveMinuteStartupChoice(activity)
                                },
                            )

                            MainTab.PLANS -> PlanScreen(
                                actions = plugin.planCoordinator,
                                data = todoData,
                                quickDraft = quickDraft,
                                expandSubplansByDefault = settings.plansExpandSubplansByDefault,
                                openCreateTrigger = 0,
                                bottomPadding = pageBottomPadding,
                                selectedCategoryId = selectedPlanCategoryId,
                                onSelectCategory = { selectedPlanCategoryId = it },
                                onOpenPlanEditor = { plan, column ->
                                    editingPlanColumn = column
                                    editingPlanDraft = plan
                                },
                                onRequestDeletePlan = { pendingDeletePlan = it },
                                send = ::handleSendPlanToToday,
                            )

                            MainTab.MEALS -> MealsScreenContent(
                                symptomData = symptomData,
                                onSaveSymptom = plugin.healthCoordinator::saveSymptom,
                                mealData = mealData,
                                dietGuideData = dietGuideData,
                                activeTab = mealsActiveTab,
                                onActiveTabChange = { mealsActiveTab = it },
                                onPagerProgress = { mealsPagerProgress = it },
                                settings = settings,
                                todayKey = todayKey,
                                selectedDateKey = selectedMealDate,
                                onSelectDateKey = { selectedMealDate = it },
                                isSyncing = isMealSyncing,
                                bottomPadding = pageBottomPadding,
                                resolveImageFile = plugin.healthCoordinator::imageFileFor,
                                onCaptureCamera = { mealType -> reviewPhoto(mealType, selectedMealDate, true, previewed = false) },
                                onPickGallery = { mealType -> reviewPhoto(mealType, selectedMealDate, false, previewed = false) },
                                onAttachCardPhoto = { record, camera ->
                                    reviewPhoto(record.resolvedMealType(), record.dateKey, camera, false, record.id)
                                },
                                onUpdateNote = plugin.healthCoordinator::updateNote,
                                onUpdateMeal = plugin.healthCoordinator::updateMeal,
                                onDeleteMeal = plugin.healthCoordinator::deleteMeal,
                                onSetMealReminder = ::setMealReminderTime,
                                onOpenSettings = { showMealSettingsSheet = true },
                                onSyncNow = {
                                    if (listOf("meals", "diet", "symptoms").none { drive?.active(it) == true }) host.openToolboxSettings()
                                    else if (!isMealSyncing && drive != null) scope.launch {
                                        isMealSyncing = true
                                        try { drive.sync() } finally { isMealSyncing = false }
                                    }
                                },
                                onCopyDietMenu = { text ->
                                    val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("饮食清单", text))
                                    Toast.makeText(activity, "已复制", Toast.LENGTH_SHORT).show()
                                },
                                onQuickAddMinefield = { name, reaction, severity ->
                                    plugin.healthCoordinator.quickAddMinefield(name, reaction, severity)
                                    Toast.makeText(activity, "已保存", Toast.LENGTH_SHORT).show()
                                },
                                services = remember(plugin, coordinator, selectedMealDate) {
                                    DietServices(
                                        plugin.healthCoordinator,
                                        plugin.healthCoordinator,
                                        plugin.healthCoordinator,
                                        { date -> coordinator.resolveMealCapturedAt(date) },
                                        { type, camera -> reviewPhoto(type, selectedMealDate, camera, true) },
                                        { camera -> if (camera == null) plugin.focus.reminders?.returned() else plugin.focus.reminders?.media(camera) },
                                    )
                                },
                                nowMillis = nowMillis,
                            )

                            MainTab.REFLECTIONS -> {
                                val todayThoughtTitles = remember(activeThoughts, todoData.memos, todayKey) {
                                    val fromThoughts = activeThoughts.filter {
                                        PlannerEngine.todayDayKey(it.updatedAt) == todayKey ||
                                            PlannerEngine.todayDayKey(it.createdAt) == todayKey ||
                                            it.ideas.any { idea ->
                                                idea.deletedAt == null && (PlannerEngine.todayDayKey(idea.createdAt) == todayKey ||
                                                    PlannerEngine.todayDayKey(idea.updatedAt) == todayKey)
                                            }
                                    }.mapNotNull { it.title.trim().takeIf(String::isNotEmpty) }
                                    val fromMemos = todoData.memos.filter { memo ->
                                        memo.deletedAt == null && (
                                            PlannerEngine.todayDayKey(memo.updatedAt) == todayKey ||
                                                PlannerEngine.todayDayKey(memo.createdAt) == todayKey ||
                                                (memo.archivedAt != null && PlannerEngine.todayDayKey(memo.archivedAt) == todayKey)
                                            )
                                    }.mapNotNull { it.content.trim().lineSequence().firstOrNull()?.take(24)?.takeIf(String::isNotEmpty) }
                                    (fromThoughts + fromMemos).distinct()
                                }
                                val todayThoughtSummary = when (todayThoughtTitles.size) {
                                    0 -> "推进思考栏内容"
                                    1 -> "推进《${todayThoughtTitles.first()}》"
                                    else -> "推进《${todayThoughtTitles.first()}》等 ${todayThoughtTitles.size} 项"
                                }
                                ReflectionsScreen(
                                    actions = plugin.reflectionCoordinator,
                                    todayKey = todayKey,
                                    requestedDay = localRequestedReflectionDay ?: requestedReflectionDay,
                                    onDayConsumed = {
                                        if (localRequestedReflectionDay != null) {
                                            localRequestedReflectionDay = null
                                        } else {
                                            requestedReflectionDay?.let(onReflectionDayConsumed)
                                        }
                                    },
                                    schedule = plugin.reminderScheduler.dailySchedule.collectAsState().value,
                                    retrySchedule = plugin.reminderScheduler::refreshDaily,
                                    testReminder = {
                                        val posted = NotificationHelper.showReflection(activity, LocalDate.now(), test = true)
                                        host.showToast(if (posted) "已提交通知，请查看通知栏" else "未能提交通知，请检查通知设置")
                                    },
                                    bottomPadding = pageBottomPadding,
                                    drafts = plugin.reflectionDrafts,
                                    checkinDrafts = plugin.checkinDrafts,
                                    focusSummary = { day ->
                                        if (!privacyPeek) {
                                            val checkin = journalData.activeDailyCheckin(day)
                                            FocusSummary(
                                                plugin.focus,
                                                day,
                                                (checkin?.aerobicMinutes ?: 0) + (checkin?.anaerobicMinutes ?: 0),
                                            )
                                        }
                                    },
                                    setTime = ::setReflectionTime,
                                    onSaveDailyCheckin = { day, breath, aerobic, anaerobic, exerciseItems, strength, markCompleted ->
                                        val outcome = plugin.reflectionCoordinator.saveDailyCheckinAndSettle(
                                            day = day,
                                            breathSeverity = breath,
                                            aerobicMinutes = aerobic,
                                            anaerobicMinutes = anaerobic,
                                            exerciseItems = exerciseItems,
                                            strengthDone = strength,
                                            markCompleted = markCompleted,
                                        )
                                        val msg = when {
                                            markCompleted && !outcome.wasCompleted -> "已完成今日反思"
                                            markCompleted -> "已更新今日反思"
                                            day == todayKey -> "已保存状态与运动记录"
                                            else -> "已保存当日记录"
                                        }
                                        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                                    },
                                    onSnoozeReminder = ::handleSnoozeReflection,
                                    thoughtProgressedToday = todayThoughtTitles.isNotEmpty(),
                                    thoughtProgressSummary = todayThoughtSummary,
                                    onOpenThoughts = {
                                        switchTab(MainTab.THOUGHTS)
                                    },
                                )
                            }

                            MainTab.MORE -> MoreScreen(
                                bottomPadding = pageBottomPadding,
                                dotEnabled = settings.dotInboxEnabled,
                                todoSync = drive?.active("todo") == true,
                                habitsSync = drive?.active("habits") == true,
                                onDotEnabled = { enabled ->
                                    runCatching { plugin.settingsRepository.update { it.copy(dotInboxEnabled = enabled) } }
                                        .onSuccess { if (enabled && drive != null) scope.launch { drive.sync() } }
                                        .onFailure { Toast.makeText(activity, "未能保存收件箱设置，请重试", Toast.LENGTH_SHORT).show() }
                                },
                                onOpenCloud = host::openToolboxSettings,
                                onOpenTab = { switchTab(it, fromMore = true) },
                                onOpenFocus = { overlayPage = OverlayPage.FOCUS },
                                onOpenHabits = { openHabits() },
                                onOpenStats = ::openStatsOverlay,
                            )

                            MainTab.THOUGHTS -> {
                                ThoughtScreen(
                                    thoughts = activeThoughts,
                                    tasks = IdeaTasks(
                                        byId = remember(todoData.todos) { todoData.todos.associateBy { it.id } },
                                        privacyPeek = privacyPeek,
                                        open = { editingTodo = it; returnToParentTodoId = null; showTodoEditor = true },
                                        create = { topicId, idea ->
                                            val task = runCatching {
                                                plugin.thoughtRepository.ideaToTodo(plugin.todoRepository, topicId, idea)
                                            }.getOrNull()
                                            val message = if (task != null) "已关联今日待办" else "未能转为待办，请检查想法或关联待办是否已变更"
                                            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
                                        },
                                    ),
                                    creating = showThoughtEditor && editingThought == null,
                                    nowMillis = nowMillis,
                                    expandByDefault = settings.thoughtsExpandByDefault,
                                    bottomPadding = pageBottomPadding,
                                    onEditThought = { editingThought = it; showThoughtEditor = true },
                                    onSaveIdea = { topicId, idea, content ->
                                        saveIdea { plugin.thoughtRepository.saveIdea(topicId, content, idea?.id, expected = idea) }
                                    },
                                    onDeleteIdea = { topicId, idea ->
                                        runCatching {
                                            plugin.thoughtRepository.deleteIdea(topicId, idea.id, expected = idea)
                                        }.getOrDefault(false).also { ok ->
                                            if (!ok) Toast.makeText(activity, "删除失败，请检查想法是否已变更", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onTransferQuestion = { question, topicId ->
                                        saveIdea {
                                            plugin.thoughtRepository.transferQuestion(plugin.todoRepository, question, topicId)
                                        }.also { ok ->
                                            if (ok) Toast.makeText(activity, "已转入主题，原问题已归档", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onTogglePin = { item ->
                                        plugin.thoughtRepository.togglePinned(item.id)
                                        plugin.reflectionCoordinator.saveDailyThought(
                                            todayKey,
                                            "推进《${item.title.trim().ifEmpty { "思考主题" }.take(24)}》",
                                            "yes",
                                        )
                                    },
                                    onCreateNew = { editingThought = null; showThoughtEditor = true },
                                    pendingQuestions = todoData.activeMemos(),
                                    archivedQuestions = todoData.archivedMemos(),
                                    onAddQuestion = { content ->
                                        plugin.todoRepository.addMemo(content)?.let {
                                            plugin.reflectionCoordinator.saveDailyThought(todayKey, "推进《${content.trim().take(24)}》", "yes")
                                        }
                                    },
                                    onUpdateQuestion = { id, content ->
                                        plugin.todoRepository.updateMemo(id, content)
                                        plugin.reflectionCoordinator.saveDailyThought(todayKey, "推进《${content.trim().take(24)}》", "yes")
                                    },
                                    onArchiveQuestion = { id ->
                                        val title = todoData.activeMemos().firstOrNull { it.id == id }?.content?.trim()?.take(24)
                                            ?.takeIf { it.isNotEmpty() }?.let { "推进《$it》" } ?: "推进思考栏内容"
                                        plugin.todoRepository.archiveMemo(id)
                                        plugin.reflectionCoordinator.saveDailyThought(todayKey, title, "yes")
                                    },
                                    onUnarchiveQuestion = { plugin.todoRepository.unarchiveMemo(it) },
                                    onDeleteQuestion = { plugin.todoRepository.deleteMemo(it) },
                                )
                            }

                            MainTab.ARTICLES -> {
                                val articleProgressMap = remember(articleData.progresses) {
                                    articleData.progresses.associateBy { it.articleId }
                                }
                                ArticleScreen(
                                    articles = activeArticles,
                                    progresses = articleProgressMap,
                                    pendingCommandCount = pendingBotCommandCount,
                                    bottomPadding = pageBottomPadding,
                                    resolveAssetFile = plugin.articleCoordinator::assetFile,
                                    onToggleRead = { plugin.articleCoordinator.setRead(it.id, !it.read) },
                                    onSaveReadProgress = { art, p -> plugin.articleCoordinator.setReadProgress(art.id, p) },
                                    onDeleteArticle = { plugin.articleCoordinator.deleteArticle(it.id) },
                                    onCreateArticle = plugin.articleCoordinator::addArticle,
                                    onOpenBotCommandSheet = { showBotCommandSheet = true },
                                )
                            }

                            MainTab.REWARDS -> {
                                RewardScreen(
                                    rewardData = rewardData,
                                    legacyEntertainmentBankMs = focusBook.data.settings.entertainmentBankMs ?: 0L,
                                    todayKey = todayKey,
                                    bottomPadding = pageBottomPadding,
                                    onRevoke = { entryId ->
                                        if (plugin.rewardCoordinator.revokeEntry(entryId)) {
                                            noteScoreChange()
                                            actionBanner = ActionBannerState(
                                                id = System.nanoTime(),
                                                message = "已撤销该笔积分记录",
                                                actionLabel = "知道了",
                                                onAction = {},
                                            )
                                        }
                                    },
                                    onAddCustomEntry = ::addCustomEntry,
                                    onTriggerManualRule = ::triggerManualRule,
                                    onOpenRules = {
                                        pendingRuleCreateKind = null
                                        overlayPage = OverlayPage.REWARD_RULES
                                    },
                                    onOpenAddManualRule = {
                                        pendingRuleCreateKind = RewardTriggerKind.MANUAL_ACTION
                                        overlayPage = OverlayPage.REWARD_RULES
                                    },
                                    onOpenLedger = { overlayPage = OverlayPage.REWARD_LEDGER },
                                )
                            }
                        }
                    }
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .onSizeChanged { size ->
                            if (size.height > 0) {
                                measuredDockHeightDp = with(density) { size.height.toDp() }
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .fillMaxWidth(),
                ) {
                    val targetDockWidth = maxWidth.coerceIn(280.dp, 384.dp)
                    AppleFloatingDock(
                        currentTab = currentTab,
                        onSelectTab = { next ->
                            if (next != currentTab || (next == MainTab.TODOS && todoRange != 0)) {
                                TodoHaptics.tick(view)
                                if (next == MainTab.TODOS) todoRange = 0
                                switchTab(next)
                            }
                        },
                        dockWidth = targetDockWidth,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                if (overlayVisible) {
                    BackHandler {
                        overlayPage = when (overlayPage) {
                            OverlayPage.HABITS -> habitsReturnPage
                            else -> OverlayPage.NONE
                        }
                    }
                    TodoPluginOverlays(
                        plugin = plugin,
                        host = host,
                        activity = activity,
                        overlayPage = overlayPage,
                        habitsReturnPage = habitsReturnPage,
                        todoData = todoData,
                        rewardData = rewardData,
                        usageOverview = usageOverview,
                        settings = settings,
                        isMonitorRunning = isMonitorRunning,
                        todayKey = todayKey,
                        yesterdayKey = yesterdayKey,
                        todayFormatted = todayFormatted,
                        activePlans = activePlans,
                        pendingRuleCreateKind = pendingRuleCreateKind,
                        onPendingRuleCreateConsumed = { pendingRuleCreateKind = null },
                        onSetOverlayPage = { overlayPage = it },
                        onOpenHabits = ::openHabits,
                        onToggleHabit = ::handleToggleHabit,
                        onSetReflectionTime = ::setReflectionTime,
                        onActionBanner = { actionBanner = it },
                    )
                }

                TodoPluginBanner(
                    actionBanner = actionBanner,
                    anyEditorOpen = anyEditorOpen,
                    overlayVisible = overlayVisible,
                    measuredDockHeightDp = measuredDockHeightDp,
                    onActionTriggered = { active ->
                        active.onAction()
                        noteScoreChange()
                        actionBanner = null
                    },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )

                TodoPluginDialogs(
                    plugin = plugin,
                    host = host,
                    activity = activity,
                    todoData = todoData,
                    thoughtData = thoughtData,
                    rewardData = rewardData,
                    settings = settings,
                    activePlans = activePlans,
                    activeBotCommands = activeBotCommands,
                    todayKey = todayKey,
                    activeViewedDay = activeViewedDay,
                    showTodoEditor = showTodoEditor,
                    editingTodo = editingTodo,
                    returnToParentTodoId = returnToParentTodoId,
                    todoEditorDefaultPlanId = todoEditorDefaultPlanId,
                    onUpdateTodoEditor = { show, editing, returnParent, defaultPlanId ->
                        showTodoEditor = show
                        editingTodo = editing
                        returnToParentTodoId = returnParent
                        todoEditorDefaultPlanId = defaultPlanId
                    },
                    onToggleTodo = ::handleToggleTodo,
                    showThoughtEditor = showThoughtEditor,
                    editingThought = editingThought,
                    onUpdateThoughtEditor = { show, editing ->
                        showThoughtEditor = show
                        editingThought = editing
                    },
                    showRewardEditor = showRewardEditor,
                    editingRewardItem = editingRewardItem,
                    onUpdateRewardEditor = { show, editing ->
                        showRewardEditor = show
                        editingRewardItem = editing
                    },
                    editingPlanDraft = editingPlanDraft,
                    editingPlanColumn = editingPlanColumn,
                    onDismissPlanEditor = { editingPlanDraft = null },
                    onPlanCreatedRoot = { id, stage ->
                        selectedPlanCategoryId = id
                        selectedPlanColumn = stage
                    },
                    onRequestDeletePlan = { pendingDeletePlan = it },
                    pendingDeletePlan = pendingDeletePlan,
                    onDismissDeletePlan = { pendingDeletePlan = null },
                    showMealSettingsSheet = showMealSettingsSheet,
                    onDismissMealSettings = { showMealSettingsSheet = false },
                    onSetMealReminder = ::setMealReminderTime,
                    showBotCommandSheet = showBotCommandSheet,
                    onDismissBotCommands = { showBotCommandSheet = false },
                    reschedulingTodo = reschedulingTodo,
                    onDismissReschedule = { reschedulingTodo = null },
                    onActionBanner = { actionBanner = it },
                )
            }
        }
    }
}
