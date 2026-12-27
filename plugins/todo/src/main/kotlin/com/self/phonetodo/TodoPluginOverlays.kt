package com.self.phonetodo

import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.self.phonetodo.domain.AlarmDelivery
import com.self.phonetodo.domain.effectiveReflectionReminderTime
import com.self.phonetodo.domain.editedField
import com.self.phonetodo.model.AppSettings
import com.self.phonetodo.model.BotCommand
import com.self.phonetodo.model.MealType
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PlanScope
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.Thought
import com.self.phonetodo.model.ThoughtData
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.model.UsageOverview
import com.self.phonetodo.permission.XiaomiPermissionHelper
import com.self.phonetodo.reminder.NotificationHelper
import com.self.phonetodo.ui.article.BotCommandSheet
import com.self.phonetodo.ui.focus.FocusPage
import com.self.phonetodo.ui.meals.MealSettingsSheet
import com.self.phonetodo.ui.plan.PlanDeleteConfirmDialog
import com.self.phonetodo.ui.plan.PlanEditorSheet
import com.self.phonetodo.ui.reward.RewardLedgerScreen
import com.self.phonetodo.ui.settings.SettingsActions
import com.self.phonetodo.ui.settings.SettingsScreen
import com.self.phonetodo.ui.settings.SettingsUiState
import com.self.phonetodo.ui.stats.StatsScreen
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.thought.ThoughtEditorSheet
import com.self.phonetodo.ui.todo.HabitManagerScreen
import com.self.phonetodo.ui.todo.QuickPlanDialog
import com.self.phonetodo.ui.todo.TodoEditorSheet
import com.self.toolbox.coreui.GlyphCanvas
import com.self.toolbox.coreui.drawTick
import com.self.toolbox.pluginapi.HostComponentBridge
import com.self.toolbox.pluginapi.ToolboxHostContext

internal enum class OverlayPage { NONE, FOCUS, STATS, SETTINGS, HABITS, REWARD_LEDGER }

internal data class ActionBannerState(
    val id: Long,
    val message: String,
    val actionLabel: String = "撤销",
    val onAction: () -> Unit,
    val completion: Boolean = false,
)

@Composable
internal fun TodoPluginOverlays(
    plugin: TodoPlugin,
    host: ToolboxHostContext,
    activity: ComponentActivity,
    overlayPage: OverlayPage,
    habitsReturnPage: OverlayPage,
    todoData: TodoData,
    rewardData: RewardData,
    usageOverview: UsageOverview,
    settings: AppSettings,
    isMonitorRunning: Boolean,
    todayKey: String,
    yesterdayKey: String,
    todayFormatted: String,
    onSetOverlayPage: (OverlayPage) -> Unit,
    onOpenHabits: (OverlayPage) -> Unit,
    onToggleHabit: (String, String) -> Unit,
    onSetReflectionTime: (String?) -> Unit,
) {
    val journalData by plugin.journalRepository.data.collectAsState()
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Box(Modifier.fillMaxSize()) {
            when (overlayPage) {
                OverlayPage.FOCUS -> FocusPage(plugin.focus) { onSetOverlayPage(OverlayPage.NONE) }
                OverlayPage.STATS -> StatsScreen(
                    overview = usageOverview,
                    settings = settings,
                    subtitle = todayFormatted,
                    onRequestUsagePermission = {
                        XiaomiPermissionHelper.openPermissionPage(activity, "usage_stats")
                    },
                    onBack = { onSetOverlayPage(OverlayPage.NONE) },
                )

                OverlayPage.HABITS -> HabitManagerScreen(
                    habits = todoData.activeHabits(),
                    todayKey = todayKey,
                    onAddHabit = { hName, freq, wds, mDays, wTarget, col, time, strong ->
                        plugin.todoRepository.addHabit(
                            name = hName,
                            frequencyKind = freq,
                            weekdays = wds,
                            monthDays = mDays,
                            weeklyTarget = wTarget,
                            color = col,
                            reminderTime = time,
                            strongAlert = strong,
                        )
                    },
                    onUpdateHabit = { plugin.todoRepository.updateHabit(it) },
                    onToggleHabitCheck = onToggleHabit,
                    onDeleteHabit = { plugin.todoRepository.deleteHabit(it) },
                    onBack = { onSetOverlayPage(habitsReturnPage) },
                )

                OverlayPage.REWARD_LEDGER -> RewardLedgerScreen(
                    entries = rewardData.activeLedger(),
                    todayKey = todayKey,
                    yesterdayKey = yesterdayKey,
                    onBack = { onSetOverlayPage(OverlayPage.NONE) },
                )

                OverlayPage.SETTINGS, OverlayPage.NONE -> SettingsScreen(
                    openCloud = host::openToolboxSettings,
                    state = SettingsUiState(
                        settings = settings,
                        todoData = todoData,
                        isMonitorRunning = isMonitorRunning,
                        reflectionReminderTime = effectiveReflectionReminderTime(journalData, settings),
                    ),
                    actions = SettingsActions(
                        onSetReflectionTime = onSetReflectionTime,
                        onManageHabits = { onOpenHabits(OverlayPage.SETTINGS) },
                        onUpdateSettings = { transform -> plugin.settingsRepository.update(transform) },
                        onToggleKeepAlive = { enabled ->
                            plugin.settingsRepository.update { it.copy(keepAliveServiceEnabled = enabled) }
                            if (enabled) HostComponentBridge.getOrNull()?.startTodoService(activity)
                            else HostComponentBridge.getOrNull()?.stopTodoService(activity)
                        },
                        onPreviewUnlockBanner = {
                            if (!XiaomiPermissionHelper.hasOverlayPermission(activity)) {
                                Toast.makeText(activity, "请先开启「显示悬浮窗」权限", Toast.LENGTH_SHORT).show()
                                XiaomiPermissionHelper.openPermissionPage(activity, "overlay")
                            } else {
                                plugin.unlockBannerController.onPhoneUnlocked(forcePreview = true)
                            }
                        },
                        onSendTestNotification = { strong ->
                            if (!NotificationHelper.sendTestNotification(activity, strong)) {
                                Toast.makeText(activity, "测试通知未送达，请检查通知权限和对应的通知类别", Toast.LENGTH_LONG).show()
                            }
                        },
                        onScheduleDelayedStrongTest = {
                            val message = when (plugin.reminderScheduler.scheduleDelayedTestStrongAlert(15L)) {
                                AlarmDelivery.ALARM_CLOCK -> "闹钟强提醒已安排在 15 秒后，请锁屏测试"
                                AlarmDelivery.EXACT -> "已改用精确定时，15 秒后测试强提醒"
                                AlarmDelivery.APPROXIMATE -> "暂不能精确定时，测试可能晚于 15 秒"
                                AlarmDelivery.FAILED -> "未能安排测试，请检查系统闹钟权限"
                            }
                            Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
                        },
                        onBack = { onSetOverlayPage(OverlayPage.NONE) },
                    ),
                )
            }
        }
    }
}

@Composable
internal fun TodoPluginBanner(
    actionBanner: ActionBannerState?,
    anyEditorOpen: Boolean,
    overlayVisible: Boolean,
    measuredDockHeightDp: Dp,
    onActionTriggered: (ActionBannerState) -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = actionBanner != null && !anyEditorOpen,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 24.dp)
            .padding(bottom = if (overlayVisible) 24.dp else measuredDockHeightDp + 4.dp),
    ) {
        if (actionBanner != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = if (MaterialTheme.studioColors.isDark) 0.dp else 6.dp,
            ) {
                Row(
                    modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (actionBanner.completion) {
                        val trace = remember(actionBanner.id) { Animatable(0f) }
                        LaunchedEffect(trace) { trace.animateTo(1f, tween(210)) }
                        val ink = MaterialTheme.colorScheme.inverseOnSurface
                        GlyphCanvas(Modifier.size(16.dp)) { drawTick(trace.value, ink) }
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = actionBanner.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = { onActionTriggered(actionBanner) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = actionBanner.actionLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.inversePrimary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TodoPluginDialogs(
    plugin: TodoPlugin,
    host: ToolboxHostContext,
    activity: ComponentActivity,
    todoData: TodoData,
    thoughtData: ThoughtData,
    settings: AppSettings,
    activePlans: List<Plan>,
    activeBotCommands: List<BotCommand>,
    todayKey: String,
    activeViewedDay: String,
    showTodoEditor: Boolean,
    editingTodo: Todo?,
    returnToParentTodoId: String?,
    todoEditorDefaultPlanId: String?,
    onUpdateTodoEditor: (show: Boolean, editing: Todo?, returnParent: String?, defaultPlanId: String?) -> Unit,
    onToggleTodo: (String) -> Unit,
    showThoughtEditor: Boolean,
    editingThought: Thought?,
    onUpdateThoughtEditor: (show: Boolean, editing: Thought?) -> Unit,
    editingPlanDraft: Plan?,
    editingPlanColumn: String,
    onDismissPlanEditor: () -> Unit,
    onRequestDeletePlan: (Plan) -> Unit,
    pendingDeletePlan: Plan?,
    onDismissDeletePlan: () -> Unit,
    showMealSettingsSheet: Boolean,
    onDismissMealSettings: () -> Unit,
    onSetMealReminder: (MealType, String?) -> Unit,
    showBotCommandSheet: Boolean,
    onDismissBotCommands: () -> Unit,
    reschedulingTodo: Todo?,
    onDismissReschedule: () -> Unit,
    onActionBanner: (ActionBannerState) -> Unit,
) {
    if (showTodoEditor) {
        val liveEditing = editingTodo?.let { ed ->
            todoData.activeTodos().firstOrNull { it.id == ed.id } ?: ed
        }
        val liveSubtasks = liveEditing?.let { parent ->
            todoData.activeTodos()
                .filter { it.parentId == parent.id }
                .sortedWith(compareBy<Todo> { it.done }.thenBy { it.createdAt })
        }.orEmpty()
        val parentTodoObj = liveEditing?.parentId?.let { pid ->
            todoData.activeTodos().firstOrNull { it.id == pid }
        }
        TodoEditorSheet(
            editingTodo = liveEditing,
            categories = todoData.activeCategories(),
            plans = activePlans,
            defaultCategoryId = null,
            defaultPlanId = todoEditorDefaultPlanId,
            defaultTimeZone = settings.defaultTimeZone,
            defaultPlanScope = PlanScope.DAY,
            defaultPlanTarget = activeViewedDay,
            parentTodoTitle = parentTodoObj?.text,
            onBackToParent = returnToParentTodoId?.let { pid ->
                {
                    val parent = todoData.activeTodos().firstOrNull { it.id == pid }
                    if (parent != null) {
                        onUpdateTodoEditor(true, parent, null, parent.planId)
                    } else {
                        onUpdateTodoEditor(false, editingTodo, null, todoEditorDefaultPlanId)
                    }
                }
            },
            subtasks = liveSubtasks,
            onToggleSubtask = onToggleTodo,
            onAddSubtask = liveEditing?.let { parent ->
                { subText -> plugin.todoRepository.addSubtask(parent.id, subText) }
            },
            onEditSubtask = liveEditing?.takeIf { it.parentId == null }?.let { parent ->
                { sub ->
                    onUpdateTodoEditor(true, sub, parent.id, sub.planId)
                }
            },
            onDeleteSubtask = { subId -> plugin.todoRepository.deleteTodo(subId) },
            onDismiss = {
                onUpdateTodoEditor(false, editingTodo, null, todoEditorDefaultPlanId)
            },
            onSave = { text, catId, reminder, strongAlert, pinned, pScope, pTarget, pId, _ ->
                plugin.todoRepository.addTodo(
                    text = text,
                    categoryId = catId,
                    reminder = reminder,
                    strongAlert = strongAlert,
                    pinned = pinned,
                    planScope = pScope,
                    planTarget = pTarget,
                    planId = pId,
                )
            },
            onEdit = { todoId, _, edit ->
                val saved = plugin.todoRepository.updateTodo(todoId, edit = edit)
                if (!saved) {
                    Toast.makeText(activity, "该待办已删除", Toast.LENGTH_SHORT).show()
                }
            },
            onDelete = liveEditing?.let { target ->
                {
                    val deleted = plugin.todoRepository.deleteTodo(target.id)
                    if (returnToParentTodoId != null) {
                        val parent = todoData.activeTodos().firstOrNull { it.id == returnToParentTodoId }
                        if (parent != null) {
                            onUpdateTodoEditor(true, parent, null, parent.planId)
                        } else {
                            onUpdateTodoEditor(false, editingTodo, null, todoEditorDefaultPlanId)
                        }
                    } else {
                        onUpdateTodoEditor(false, editingTodo, null, todoEditorDefaultPlanId)
                    }
                    if (deleted != null) {
                        val text = deleted.previous.text
                        val label = text.take(14) + if (text.length > 14) "…" else ""
                        onActionBanner(
                            ActionBannerState(
                                id = System.nanoTime(),
                                message = "已删除「$label」",
                                actionLabel = "撤销",
                                onAction = { plugin.todoRepository.undoTodoChange(deleted) },
                            ),
                        )
                    }
                }
            },
            onFinishPermanently = liveEditing?.let { target ->
                {
                    val finished = plugin.todoRepository.finishTodoPermanently(target.id)
                    onUpdateTodoEditor(false, editingTodo, null, todoEditorDefaultPlanId)
                    if (finished != null) {
                        val text = finished.previous.text
                        val label = text.take(14) + if (text.length > 14) "…" else ""
                        onActionBanner(
                            ActionBannerState(
                                id = System.nanoTime(),
                                message = "已结束重复「$label」",
                                actionLabel = "撤销",
                                onAction = { plugin.todoRepository.undoTodoChange(finished) },
                            ),
                        )
                    }
                }
            },
        )
    }

    if (showThoughtEditor) {
        val liveThought = editingThought?.let { et ->
            thoughtData.activeThoughts().firstOrNull { it.id == et.id } ?: et
        }
        ThoughtEditorSheet(
            editingThought = editingThought,
            onDelete = liveThought?.let { target ->
                {
                    val deleted = plugin.thoughtRepository.deleteThought(target.id)
                    onUpdateThoughtEditor(false, null)
                    if (deleted != null) {
                        val label = deleted.title.take(14) + if (deleted.title.length > 14) "…" else ""
                        onActionBanner(
                            ActionBannerState(
                                id = System.nanoTime(),
                                message = "已删除思考「$label」",
                                actionLabel = "撤销",
                                onAction = { plugin.thoughtRepository.restoreThought(deleted) },
                            ),
                        )
                    }
                }
            },
            onDismiss = { onUpdateThoughtEditor(false, null) },
            onSave = { title, content, pinned, _, closeSheet ->
                val initial = editingThought
                var savedAsNew = false
                if (initial == null) {
                    plugin.thoughtRepository.addThought(
                        title = title,
                        firstIdea = content,
                        pinned = pinned,
                    )
                } else {
                    val updated = plugin.thoughtRepository.updateThought(initial.id) { current ->
                        current.copy(
                            title = editedField(initial.title.trim(), title, current.title),
                            content = editedField(initial.content.trimEnd(), content, current.content),
                            pinned = editedField(initial.pinned, pinned, current.pinned),
                        )
                    }
                    if (updated == null) {
                        plugin.thoughtRepository.addThought(
                            title = title,
                            content = content,
                            pinned = pinned,
                        )
                        savedAsNew = true
                    }
                }
                if (closeSheet) onUpdateThoughtEditor(false, null)
                if (savedAsNew) {
                    Toast.makeText(activity, "原思考已被其他设备删除，已另存为新思考", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    if (editingPlanDraft != null) {
        val liveDraft = if (editingPlanDraft.id.isNotEmpty()) {
            activePlans.firstOrNull { it.id == editingPlanDraft.id } ?: editingPlanDraft
        } else {
            editingPlanDraft
        }
        PlanEditorSheet(
            draft = liveDraft,
            themeStage = editingPlanColumn,
            onDismiss = onDismissPlanEditor,
            onSave = savePlan@{ result ->
                if (liveDraft.id.isEmpty()) {
                    val created = plugin.planCoordinator.addPlanDetailed(
                        title = result.title,
                        note = result.note,
                        pinned = result.pinned,
                        stage = result.stage,
                    )
                    if (created == null) return@savePlan false
                } else {
                    if (activePlans.none { it.id == liveDraft.id }) return@savePlan false
                    plugin.planCoordinator.updatePlan(liveDraft.id) { current ->
                        current.copy(
                            title = editedField(result.initial.title, result.title, current.title),
                            note = editedField(result.initial.note, result.note, current.note),
                            pinned = editedField(result.initial.pinned, result.pinned, current.pinned),
                        )
                    }
                }
                true
            },
            onRequestDelete = if (liveDraft.id.isNotEmpty()) {
                {
                    onDismissPlanEditor()
                    onRequestDeletePlan(liveDraft)
                }
            } else {
                null
            },
        )
    }

    if (showMealSettingsSheet) {
        MealSettingsSheet(
            settings = settings,
            openCloud = host::openToolboxSettings,
            onSetMealReminder = onSetMealReminder,
            onDismiss = onDismissMealSettings,
        )
    }

    if (showBotCommandSheet) {
        BotCommandSheet(
            commands = activeBotCommands,
            onSubmit = { instruction, url ->
                runCatching {
                    plugin.articleCoordinator.submitCommand(instruction = instruction, url = url)
                }.onSuccess {
                    Toast.makeText(activity, "已加入 Dot 的文章队列", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(activity, err.message ?: "发送失败", Toast.LENGTH_SHORT).show()
                }
            },
            onDelete = { plugin.articleCoordinator.deleteCommand(it) },
            onDismiss = onDismissBotCommands,
        )
    }

    if (pendingDeletePlan != null) {
        PlanDeleteConfirmDialog(
            target = pendingDeletePlan,
            plans = activePlans,
            onConfirmDelete = {
                val keep = pendingDeletePlan.stage == null && (pendingDeletePlan.weight == null ||
                    pendingDeletePlan.nowPlacement != null || pendingDeletePlan.laterPlacement != null)
                plugin.planCoordinator.deletePlan(it, preserveChildren = keep)
            },
            onDismiss = onDismissDeletePlan,
        )
    }

    if (reschedulingTodo != null) {
        QuickPlanDialog(
            todo = reschedulingTodo,
            todayKey = todayKey,
            onEditReminder = {
                onUpdateTodoEditor(true, reschedulingTodo, null, todoEditorDefaultPlanId)
            },
            onSelectPlan = { sc, tgt ->
                plugin.todoRepository.setTodoPlan(reschedulingTodo.id, sc, tgt)
            },
            onDismiss = onDismissReschedule,
        )
    }
}
