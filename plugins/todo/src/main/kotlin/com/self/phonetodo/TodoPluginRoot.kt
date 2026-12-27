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
import com.self.phonetodo.domain.textCards
import com.self.phonetodo.model.MainTab
import com.self.phonetodo.model.MealType
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PlanScope
import com.self.phonetodo.model.Thought
import com.self.phonetodo.model.ThoughtData
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.reminder.Interruptions
import com.self.phonetodo.reminder.NotificationHelper
import com.self.phonetodo.ui.article.ArticleScreen
import com.self.phonetodo.ui.components.EditorDraftFlushRegistry
import com.self.phonetodo.ui.components.LocalEditorDraftFlushRegistry
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.focus.FocusCard
import com.self.phonetodo.ui.focus.FocusPage
import com.self.phonetodo.ui.focus.FocusSummary
import com.self.phonetodo.ui.journal.ReflectionsScreen
import com.self.phonetodo.ui.meals.CaptureReview
import com.self.phonetodo.ui.meals.DietServices
import com.self.phonetodo.ui.meals.MealPage
import com.self.phonetodo.ui.meals.MealsScreenContent
import com.self.phonetodo.ui.meals.ReviewPhoto
import com.self.phonetodo.ui.plan.PlanScreen
import com.self.phonetodo.ui.shell.AppleFloatingDock
import com.self.phonetodo.ui.shell.LibraryPanel
import com.self.phonetodo.ui.shell.LibraryDialog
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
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
    var syncingDot by remember { mutableStateOf(false) }
    fun lastDotSync(): Long {
        if (drive == null) return 0L
        return listOf("todo", "habits", "meals").filter(drive::active).minOfOrNull(drive::lastSync) ?: 0L
    }
    fun syncDot() {
        if (drive == null || syncingDot) return
        val before = lastDotSync()
        syncingDot = true
        scope.launch {
            try {
                drive.sync()
                if (lastDotSync() <= before) {
                    Toast.makeText(activity, "暂未确认同步完成，可到云同步设置查看", Toast.LENGTH_SHORT).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(activity, "同步失败，请检查云同步设置", Toast.LENGTH_SHORT).show()
            } finally {
                syncingDot = false
            }
        }
    }

    val view = LocalView.current
    val editorFlushRegistry = remember { EditorDraftFlushRegistry() }
    var currentTab by rememberSaveable { mutableStateOf(MainTab.TODOS) }
    var articleReturnTab by rememberSaveable { mutableStateOf(MainTab.TODOS) }
    var libraryPanel by rememberSaveable { mutableStateOf<LibraryPanel?>(null) }
    var openEntryId by rememberSaveable { mutableStateOf<String?>(null) }
    var openEntryQuery by rememberSaveable { mutableStateOf("") }
    fun switchTab(next: MainTab, entryId: String? = null, query: String = "") {
        if (next == MainTab.ARTICLES && currentTab != next) articleReturnTab = currentTab
        currentTab = next
        openEntryId = entryId
        openEntryQuery = query
    }
    fun entryOpened() {
        openEntryId = null
        openEntryQuery = ""
    }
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
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var actionBanner by remember { mutableStateOf<ActionBannerState?>(null) }

    var showTodoEditor by remember { mutableStateOf(false) }
    var editingTodo by remember { mutableStateOf<Todo?>(null) }
    var returnToParentTodoId by remember { mutableStateOf<String?>(null) }
    var todoEditorDefaultPlanId by remember { mutableStateOf<String?>(null) }
    var reschedulingTodo by remember { mutableStateOf<Todo?>(null) }

    var showThoughtEditor by remember { mutableStateOf(false) }
    var editingThought by remember { mutableStateOf<Thought?>(null) }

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
            settingsRepository = plugin.settingsRepository,
            reminderScheduler = object : ReminderPort {
                override fun refreshDaily() = plugin.reminderScheduler.refreshDaily()
                override fun snoozeReflection(minutes: Long, nowMs: Long) =
                    plugin.reminderScheduler.snoozeReflection(minutes, nowMs)
                override fun syncAll(fireMissed: Boolean) = plugin.reminderScheduler.syncAll(fireMissed)
            },
        )
    }

    fun handleSendPlanToToday(plan: Plan, next: String) {
        Toast.makeText(activity, coordinator.sendPlanToToday(plan, nextStep = next), Toast.LENGTH_SHORT).show()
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
    }

    fun saveIdea(write: () -> Thought?): Boolean {
        val topic = runCatching(write).getOrNull()
        if (topic == null) {
            Toast.makeText(activity, "未能保存，请检查内容是否已变更后重试", Toast.LENGTH_SHORT).show()
            return false
        }
        return true
    }

    fun setReflectionTime(time: String?) {
        coordinator.setReflectionTime(time)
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
        libraryPanel = null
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

    fun openRewardHistory() {
        // Older ledger descriptions can include full task names and notes.
        if (privacyPeek) Toast.makeText(activity, "请先在待办恢复完整显示，再查看积分历史", Toast.LENGTH_SHORT).show()
        else overlayPage = OverlayPage.REWARD_LEDGER
    }

    LaunchedEffect(requestedOverlay) {
        if (requestedOverlay != null) {
            if (!flushAndDismissEditors()) return@LaunchedEffect
            when (requestedOverlay) {
                OverlayPage.HABITS -> openHabits()
                OverlayPage.FOCUS -> {
                    switchTab(MainTab.FOCUS)
                    overlayPage = OverlayPage.NONE
                }
                OverlayPage.REWARD_LEDGER -> openRewardHistory()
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

    val anyEditorOpen = showTodoEditor || showThoughtEditor || showMealSettingsSheet || showBotCommandSheet || editingPlanDraft != null
    BackHandler(enabled = overlayPage == OverlayPage.NONE && !anyEditorOpen && currentTab != MainTab.TODOS) {
        switchTab(if (currentTab == MainTab.ARTICLES) articleReturnTab else MainTab.TODOS)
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
                    TodoMainTopBar(
                        state = TopBarState(
                            currentTab = currentTab,
                            todayPendingCount = todayPendingCount,
                            thisWeekCount = thisWeekCount,
                            allPendingCount = allPendingCount,
                            todoPagerProgress = todoPagerProgress,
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
                            addingTodo = showTodoEditor && editingTodo == null,
                        ),
                        pluginMenu = { LocalToolboxPluginMenu.current.invoke() },
                        onOpenPluginSwitcher = { host.openPluginSwitcher() },
                        onSelectTodoRange = { todoRange = it },
                        onAddTodo = { newTodoForDay(todayKey) },
                        onAddPlan = {
                            editingPlanColumn = "now"
                            editingPlanDraft = Plan(id = "", title = "", stage = "now", weight = "secondary")
                        },
                        onOpenSearch = { libraryPanel = LibraryPanel.SEARCH },
                        onOpenArticles = { switchTab(MainTab.ARTICLES) },
                        onOpenDot = { libraryPanel = LibraryPanel.DOT },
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
                                        taskTitle = focusBook.currentTaskId(System.currentTimeMillis())?.let { todosByIdForBar[it]?.text },
                                        open = { switchTab(MainTab.FOCUS) },
                                    )
                                },
                                onAddTodoForDay = ::newTodoForDay,
                                startupSession = startupSession,
                                onStartFiveMinute = { todoId -> plugin.focus.startForTask(todoId) },
                                onTickFiveMinute = { plugin.fiveMinuteStartupRepository.tick(todayKey) },
                                onChooseFiveMinuteFormal = { enterFormal ->
                                    val startup = plugin.fiveMinuteStartupRepository.chooseFormalFocus(enterFormal)
                                    if (enterFormal && startup != null) {
                                        plugin.focus.recordStartupFocus(
                                            todoId = startup.todoId,
                                            startedAt = startup.startedAt,
                                            endedAt = startup.endsAt,
                                        )
                                    }
                                    NotificationHelper.cancelFiveMinuteStartupChoice(activity)
                                },
                                onStopFiveMinute = {
                                    plugin.fiveMinuteStartupRepository.cancel()
                                    NotificationHelper.cancelFiveMinuteStartupChoice(activity)
                                },
                            )

                            MainTab.PLANS -> PlanScreen(
                                actions = plugin.planCoordinator,
                                data = todoData,
                                privacyPeek = privacyPeek,
                                bottomPadding = pageBottomPadding,
                                openEntryId = openEntryId,
                                onEntryOpened = ::entryOpened,
                                openTodo = { editingTodo = it; returnToParentTodoId = null; showTodoEditor = true },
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
                                    onOpenHistory = { openRewardHistory() },
                                    todoData = if (privacyPeek) TodoData() else todoData,
                                    thoughtData = if (privacyPeek) ThoughtData() else thoughtData,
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
                                    onSaveDailyCheckin = { day, breath, aerobic, anaerobic, exerciseItems, strength, markCompleted ->
                                        plugin.reflectionCoordinator.saveDailyCheckin(
                                            day = day,
                                            breathSeverity = breath,
                                            aerobicMinutes = aerobic,
                                            anaerobicMinutes = anaerobic,
                                            exerciseItems = exerciseItems,
                                            strengthDone = strength,
                                            markCompleted = markCompleted,
                                        )
                                        Toast.makeText(activity, "已保存健康记录", Toast.LENGTH_SHORT).show()
                                    },
                                    onOpenThoughts = {
                                        switchTab(MainTab.THOUGHTS)
                                    },
                                )
                            }

                            MainTab.FOCUS -> Box(Modifier.fillMaxSize().padding(bottom = measuredDockHeightDp)) {
                                FocusPage(plugin.focus, embedded = true, privacyPeek = privacyPeek) { switchTab(MainTab.TODOS) }
                            }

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
                                    openEntryId = openEntryId,
                                    openEntryQuery = openEntryQuery,
                                    onEntryOpened = ::entryOpened,
                                    onSaveReading = plugin.thoughtRepository::updateReading,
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
                                            if (ok) Toast.makeText(activity, "已转为思考，短记已归档", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onTogglePin = { plugin.thoughtRepository.togglePinned(it.id) },
                                    onCreateNew = { editingThought = null; showThoughtEditor = true },
                                    pendingQuestions = todoData.activeMemos(),
                                    archivedQuestions = todoData.archivedMemos(),
                                    onAddQuestion = { plugin.todoRepository.addMemo(it) },
                                    onUpdateQuestion = { id, content -> plugin.todoRepository.updateMemo(id, content) },
                                    onArchiveQuestion = { plugin.todoRepository.archiveMemo(it) },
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
                                    openEntryId = openEntryId,
                                    onEntryOpened = ::entryOpened,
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
                        onSetOverlayPage = { overlayPage = it },
                        onOpenHabits = ::openHabits,
                        onToggleHabit = ::handleToggleHabit,
                        onSetReflectionTime = ::setReflectionTime,
                    )
                }

                libraryPanel?.let { panel ->
                    LibraryDialog(
                        panel = panel,
                        todos = todoData,
                        thoughts = thoughtData,
                        journals = journalData,
                        articles = articleData,
                        privacyPeek = privacyPeek,
                        dotEnabled = settings.dotInboxEnabled,
                        todoSync = drive?.active("todo") == true,
                        habitsSync = drive?.active("habits") == true,
                        mealsSync = drive?.active("meals") == true,
                        syncing = syncingDot,
                        lastSync = lastDotSync(),
                        onSync = ::syncDot,
                        onDotEnabled = { enabled ->
                            runCatching { plugin.settingsRepository.update { it.copy(dotInboxEnabled = enabled) } }
                                .onSuccess { if (enabled) syncDot() }
                                .onFailure { Toast.makeText(activity, "未能保存收件箱设置，请重试", Toast.LENGTH_SHORT).show() }
                        },
                        onOpenCloud = host::openToolboxSettings,
                        dismiss = { libraryPanel = null },
                        onOpen = { hit, query ->
                            if (flushAndDismissEditors()) {
                                when (hit.tab) {
                                    MainTab.TODOS -> {
                                        switchTab(MainTab.TODOS)
                                        val task = plugin.todoRepository.data.value.activeTodos().find { it.id == hit.id }
                                        if (task == null) {
                                            Toast.makeText(activity, "待办已不存在", Toast.LENGTH_SHORT).show()
                                        } else {
                                            editingTodo = task
                                            todoEditorDefaultPlanId = task.planId
                                            showTodoEditor = true
                                        }
                                    }
                                    MainTab.REFLECTIONS -> {
                                        localRequestedReflectionDay = hit.id
                                        switchTab(MainTab.REFLECTIONS)
                                    }
                                    else -> switchTab(hit.tab, hit.id, query)
                                }
                            }
                        },
                    )
                }

                TodoPluginBanner(
                    actionBanner = actionBanner,
                    anyEditorOpen = anyEditorOpen,
                    overlayVisible = overlayVisible,
                    measuredDockHeightDp = measuredDockHeightDp,
                    onActionTriggered = { active ->
                        active.onAction()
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
                    editingPlanDraft = editingPlanDraft,
                    editingPlanColumn = editingPlanColumn,
                    onDismissPlanEditor = { editingPlanDraft = null },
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
