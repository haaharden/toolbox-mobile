package com.self.phonetodo.ui.todo

import com.self.phonetodo.ui.components.AddGlyph
import androidx.compose.runtime.key
import com.self.phonetodo.ui.components.CompletionTitle
import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.editedField
import com.self.phonetodo.domain.ReminderCalculator
import com.self.phonetodo.model.Category
import com.self.phonetodo.domain.ReminderMode
import com.self.phonetodo.domain.compactTime
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PlanScope
import com.self.phonetodo.model.Reminder
import com.self.phonetodo.model.Repeat
import com.self.phonetodo.model.RepeatKind
import com.self.phonetodo.model.Todo
import com.self.phonetodo.ui.components.EditorSheetContainer
import com.self.phonetodo.ui.components.EditorSheetController
import com.self.phonetodo.ui.components.LocalEditorDraftFlushRegistry
import com.self.phonetodo.ui.components.SubtaskCheckbox
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.components.WarmStudioDatePickerDialog
import com.self.phonetodo.ui.components.WheelDateTimePicker
import com.self.phonetodo.ui.components.firstLineOpticalOffsets
import com.self.phonetodo.ui.components.parsePointsInput
import com.self.phonetodo.ui.reward.LocalAutoPointsEnabled
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.theme.warmStudioFilterChipBorder
import com.self.phonetodo.ui.theme.warmStudioFilterChipColors
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors
import java.time.Instant
import java.util.Locale

/**
 * Single-screen in-window overlay bottom sheet for creating/editing a todo (or subtask).
 *
 * - The main multiline `OutlinedTextField` expands without an internal line cap and scrolls
 *   smoothly inside the outer form `Column`, with a selection-aware `BringIntoViewSpec` that
 *   caps per-step auto-scroll speed only while a text selection is active.
 * - Uses proper `.imePadding()` and tracks bounds of BOTH the main input AND the subtask input
 *   so tapping/typing in subtasks never prematurely dismisses the keyboard or hides behind IME.
 * - Tapping outside, swiping down, or pressing Back auto-saves non-blank edits; "取消" discards.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun TodoEditorSheet(
    editingTodo: Todo?,
    categories: List<Category>,
    plans: List<Plan> = emptyList(),
    defaultCategoryId: String?,
    defaultPlanId: String? = null,
    defaultTimeZone: String,
    defaultPlanScope: PlanScope = PlanScope.DAY,
    defaultPlanTarget: String? = PlannerEngine.todayDayKey(),
    parentTodoTitle: String? = null,
    onBackToParent: (() -> Unit)? = null,
    subtasks: List<Todo> = emptyList(),
    onToggleSubtask: ((String) -> Unit)? = null,
    onAddSubtask: ((String) -> Unit)? = null,
    onEditSubtask: ((Todo) -> Unit)? = null,
    onDeleteSubtask: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
    onSave: (
        text: String,
        categoryId: String?,
        reminder: Reminder?,
        strongAlert: Boolean,
        pinned: Boolean,
        planScope: PlanScope,
        planTarget: String?,
        planId: String?,
        rewardPoints: Int,
        autoSaved: Boolean,
    ) -> Unit,
    onEdit: (todoId: String, autoSaved: Boolean, edit: (Todo) -> Todo) -> Unit,
    onDelete: (() -> Unit)? = null,
    onFinishPermanently: (() -> Unit)? = null,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val rootView = LocalView.current

    fun hideKeyboard() {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        val imm = rootView.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(rootView.windowToken, 0)
    }

    val editingKey = editingTodo?.id
    val isSubtask = editingTodo?.parentId != null
    val effectiveTimeZone = remember(editingKey, defaultTimeZone) {
        editingTodo?.reminder?.timeZone ?: defaultTimeZone
    }
    val todayKey = remember { PlannerEngine.todayDayKey() }
    val defaultZdt = remember(effectiveTimeZone) {
        ReminderCalculator.defaultNewReminderDateTime(effectiveTimeZone)
    }

    val initialTodo = remember(editingKey) { editingTodo }
    val initialText = remember(editingKey) { initialTodo?.text.orEmpty() }
    val initialCatId = remember(editingKey) { initialTodo?.categoryId ?: defaultCategoryId }
    val initialPlanId = remember(editingKey) { initialTodo?.planId ?: defaultPlanId }
    val initialPlanScope = remember(editingKey) {
        when (initialTodo?.planScope) {
            PlanScope.DAY -> PlanScope.DAY
            PlanScope.BACKLOG, PlanScope.WEEK, PlanScope.MONTH -> PlanScope.BACKLOG
            null -> if (initialTodo != null) {
                if (initialTodo.reminder != null) PlanScope.DAY else PlanScope.BACKLOG
            } else {
                if (defaultPlanScope == PlanScope.DAY) PlanScope.DAY else PlanScope.BACKLOG
            }
        }
    }
    val initialPlanTarget = remember(editingKey) {
        if (initialPlanScope != PlanScope.DAY) {
            null
        } else {
            initialTodo?.planTarget?.takeIf { initialTodo.planScope == PlanScope.DAY && it.isNotBlank() }
                ?: initialTodo?.reminder?.let { rem ->
                    ReminderCalculator.displayEpochMsOrNull(rem)?.let(PlannerEngine::localDayKeyOfMs)
                }
                ?: defaultPlanTarget
                ?: todayKey
        }
    }
    val initialReminderEnabled = initialTodo?.reminder != null
    val initialDate = remember(editingKey) {
        initialTodo?.reminder?.let { rem ->
            ReminderCalculator.displayEpochMsOrNull(rem)?.let { epoch ->
                Instant.ofEpochMilli(epoch)
                    .atZone(ReminderCalculator.safeZone(rem.timeZone))
                    .toLocalDate()
            }
        } ?: if (initialTodo == null && defaultPlanTarget == todayKey) defaultZdt.toLocalDate() else if (initialPlanScope == PlanScope.DAY && !initialPlanTarget.isNullOrBlank()) {
            PlannerEngine.parseDayKey(initialPlanTarget)
        } else {
            defaultZdt.toLocalDate()
        }
    }
    val initialTime = remember(editingKey) {
        initialTodo?.reminder?.let { rem ->
            ReminderCalculator.displayEpochMsOrNull(rem)?.let { epoch ->
                Instant.ofEpochMilli(epoch)
                    .atZone(ReminderCalculator.safeZone(rem.timeZone))
                    .toLocalTime()
            }
        } ?: defaultZdt.toLocalTime()
    }
    val initialRepeat = remember(editingKey) { initialTodo?.reminder?.repeat ?: Repeat() }
    val initialStrongAlert = remember(editingKey) { initialReminderEnabled && initialTodo?.strongAlert == true }
    val initialPinned = remember(editingKey) { initialTodo?.pinned ?: false }
    val initialPoints = initialTodo?.rewardPoints ?: 0

    val textFieldState = remember(editingKey) {
        TextFieldState(
            initialText = initialText,
            initialSelection = TextRange(initialText.length),
        )
    }
    val titleFocusRequester = remember(editingKey) { FocusRequester() }
    LaunchedEffect(editingKey) {
        if (initialTodo == null) {
            runCatching { titleFocusRequester.requestFocus() }
        }
    }
    // Reset outer form scroll state cleanly whenever switching between todos/subtasks
    val formScrollState = remember(editingKey) { ScrollState(0) }

    var categoryId by remember(editingKey) { mutableStateOf(initialCatId) }
    var linkedPlanId by remember(editingKey) { mutableStateOf(initialPlanId) }
    var planScope by remember(editingKey) { mutableStateOf(initialPlanScope) }
    var planTarget by remember(editingKey) { mutableStateOf(initialPlanTarget) }
    var detailsExpanded by remember(editingKey) { mutableStateOf(initialTodo != null) }
    var planDayTouched by remember(editingKey) { mutableStateOf(initialTodo != null || (defaultPlanTarget != null && defaultPlanTarget != todayKey)) }
    var showExecDatePicker by remember(editingKey) { mutableStateOf(false) }
    var showPlanPicker by remember(editingKey) { mutableStateOf(false) }
    var addingSubtask by remember(editingKey) { mutableStateOf(false) }
    var newSubtaskDraft by remember(editingKey) { mutableStateOf("") }
    var draftResolved by remember(editingKey) { mutableStateOf(false) }
    val subtaskFocusRequester = remember { FocusRequester() }

    var sheetRootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var textFieldCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var pointsFieldCoords by remember(editingKey) { mutableStateOf<LayoutCoordinates?>(null) }
    var subtaskFieldCoords by remember(editingKey) { mutableStateOf<LayoutCoordinates?>(null) }

    LaunchedEffect(editingKey, addingSubtask) {
        if (!addingSubtask) {
            subtaskFieldCoords = null
        } else {
            runCatching { subtaskFocusRequester.requestFocus() }
        }
    }

    var reminderEnabled by remember(editingKey) { mutableStateOf(initialReminderEnabled) }
    var pickedDate by remember(editingKey) { mutableStateOf(initialDate) }
    var pickedHour by remember(editingKey) { mutableIntStateOf(initialTime.hour) }
    var pickedMinute by remember(editingKey) { mutableIntStateOf(initialTime.minute) }
    var repeat by remember(editingKey) { mutableStateOf(initialRepeat) }
    var customRepeatOpen by remember(editingKey) {
        mutableStateOf(ReminderCalculator.isCustomRepeat(initialRepeat))
    }
    var strongAlert by remember(editingKey) { mutableStateOf(initialStrongAlert) }
    var pinned by remember(editingKey) { mutableStateOf(initialPinned) }
    var points by remember(editingKey) { mutableStateOf(initialPoints.toString()) }

    val initialReminderDraft = ReminderEditorDraft(
        initialReminderEnabled, initialDate.atTime(initialTime.hour, initialTime.minute), initialRepeat,
    )
    fun reminderDraft() = ReminderEditorDraft(reminderEnabled, pickedDate.atTime(pickedHour, pickedMinute), repeat)

    val parsedPoints = parsePointsInput(points)

    fun computeHasChanges(trimmedText: String): Boolean = trimmedText != initialText.trim() ||
        categoryId != initialCatId ||
        linkedPlanId != initialPlanId ||
        planScope != initialPlanScope ||
        planTarget != initialPlanTarget ||
        reminderDraft().differsFrom(initialReminderDraft) ||
        strongAlert != initialStrongAlert ||
        pinned != initialPinned || (parsedPoints ?: initialPoints) != initialPoints

    fun buildFinalReminder(current: Reminder?, nowMs: Long = System.currentTimeMillis()): Reminder? {
        if (initialTodo != null && planScope == initialPlanScope && !reminderDraft().differsFrom(initialReminderDraft)) return current
        if (planScope == PlanScope.BACKLOG) return null
        return reminderDraft().resolve(
            initial = initialReminderDraft.takeIf { initialTodo != null },
            current = current,
            fallbackZone = effectiveTimeZone,
            nowMs = nowMs,
        )
    }

    fun saveDraft(text: String, autoSaved: Boolean) {
        val safePoints = parsePointsInput(points) ?: initialPoints
        val submitNow = System.currentTimeMillis()
        val initial = initialTodo
        if (initial == null) {
            val finalReminder = buildFinalReminder(null, nowMs = submitNow)
            val finalScope = planScope
            val finalTarget = when {
                finalScope != PlanScope.DAY -> null
                !planDayTouched && finalReminder != null ->
                    ReminderCalculator.displayEpochMsOrNull(finalReminder)?.let(PlannerEngine::localDayKeyOfMs)
                        ?: PlannerEngine.todayDayKey(submitNow)
                !planDayTouched -> PlannerEngine.todayDayKey(submitNow)
                else -> planTarget
            }
            onSave(
                text, categoryId, finalReminder, finalReminder != null && strongAlert, pinned,
                finalScope, finalTarget, linkedPlanId, safePoints, autoSaved,
            )
            return
        }
        if (!computeHasChanges(text)) return
        val scheduleChanged = planScope != initialPlanScope || planTarget != initialPlanTarget
        onEdit(initial.id, autoSaved) { current ->
            val finalReminder = buildFinalReminder(current.reminder, nowMs = submitNow)
            current.copy(
                text = editedField(initialText.trim(), text, current.text),
                categoryId = editedField(initialCatId, categoryId, current.categoryId),
                reminder = finalReminder,
                strongAlert = finalReminder != null && if (initialReminderEnabled != reminderEnabled) strongAlert
                    else editedField(initialStrongAlert, strongAlert, current.strongAlert),
                pinned = editedField(initialPinned, pinned, current.pinned),
                planScope = if (scheduleChanged) planScope else current.planScope,
                planTarget = if (scheduleChanged) planTarget else current.planTarget,
                planId = editedField(initialPlanId, linkedPlanId, current.planId),
                rewardPoints = editedField(initialPoints, safePoints, current.rewardPoints),
            )
        }
    }

    fun selectExecutionDay(dayKey: String) {
        planDayTouched = true
        planScope = PlanScope.DAY
        planTarget = dayKey
        pickedDate = PlannerEngine.parseDayKey(dayKey)
    }

    fun applyQuickPreset(rem: Reminder) {
        hideKeyboard()
        planDayTouched = true
        reminderEnabled = true
        pickedDate = ReminderCalculator.parseDate(rem.date)
        val t = ReminderCalculator.parseTime(rem.time)
        pickedHour = t.hour
        pickedMinute = t.minute
        planScope = PlanScope.DAY
        planTarget = rem.date
    }

    fun commitSubtaskDraftIfAny(): Boolean {
        val cleanSub = newSubtaskDraft.trim()
        if (cleanSub.isNotEmpty() && editingTodo != null) {
            onAddSubtask?.invoke(cleanSub)
            newSubtaskDraft = ""
            return true
        }
        return false
    }

    fun saveInPlaceIfChanged() {
        commitSubtaskDraftIfAny()
        val trimmed = textFieldState.text.toString().trim()
        if (initialTodo != null && trimmed.isNotEmpty()) saveDraft(trimmed, autoSaved = false)
    }

    fun flushPendingDraft() {
        if (draftResolved) return
        commitSubtaskDraftIfAny()
        val trimmed = textFieldState.text.toString().trim()
        if (trimmed.isNotEmpty()) saveDraft(trimmed, autoSaved = true)
        draftResolved = true
    }

    fun autoSaveAndClose(controller: EditorSheetController) {
        if (controller.isClosing) return
        flushPendingDraft()
        controller.closeWithAnimation(onDismiss)
    }

    val flushRegistry = LocalEditorDraftFlushRegistry.current
    val flushKey = remember(editingKey) { editingKey ?: Any() }
    val latestFlush by rememberUpdatedState(::flushPendingDraft)
    DisposableEffect(flushRegistry, flushKey) {
        flushRegistry?.register(flushKey) { latestFlush() }
        onDispose { flushRegistry?.unregister(flushKey) }
    }

    val latestSheetRootCoords by rememberUpdatedState(sheetRootCoords)
    val latestTextFieldCoords by rememberUpdatedState(textFieldCoords)
    val latestPointsFieldCoords by rememberUpdatedState(pointsFieldCoords)
    val latestSubtaskFieldCoords by rememberUpdatedState(subtaskFieldCoords)
    val latestAddingSubtask by rememberUpdatedState(addingSubtask)
    val latestHideKeyboard by rememberUpdatedState(::hideKeyboard)

    val keyboardDismissSurfaceModifier = Modifier
        .imePadding()
        .onGloballyPositioned { coords ->
            sheetRootCoords = coords
        }
        .pointerInput(editingKey) {
            val touchSlop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(
                    requireUnconsumed = false,
                    pass = PointerEventPass.Initial,
                )
                if (isPointerInsideExemptInput(
                        root = latestSheetRootCoords,
                        position = down.position,
                        mainField = latestTextFieldCoords,
                        pointsField = latestPointsFieldCoords,
                        subtaskField = latestSubtaskFieldCoords,
                        subtaskFieldActive = latestAddingSubtask,
                    )
                ) {
                    return@awaitEachGesture
                }

                var movedBeyondSlop = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        if (!movedBeyondSlop) {
                            latestHideKeyboard()
                        }
                        break
                    }
                    if (!movedBeyondSlop && (change.position - down.position).getDistance() > touchSlop) {
                        movedBeyondSlop = true
                        latestHideKeyboard()
                    }
                }
            }
        }

    val chipColors = warmStudioFilterChipColors()

    EditorSheetContainer(
        topInsetPadding = 84.dp,
        initialHeightDp = 640.dp,
        surfaceModifier = keyboardDismissSurfaceModifier,
        onBack = onBackToParent?.let { backToParent ->
            {
                hideKeyboard()
                saveInPlaceIfChanged()
                backToParent()
            }
        },
        onAutoSaveAndClose = { controller -> autoSaveAndClose(controller) },
        headerContent = { controller ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = if (onBackToParent != null) 8.dp else 20.dp, end = 12.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBackToParent != null) {
                    IconButton(
                        onClick = {
                            TodoHaptics.tick(rootView)
                            hideKeyboard()
                            saveInPlaceIfChanged()
                            onBackToParent()
                        },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回父待办",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            editingTodo == null -> "新建待办"
                            isSubtask -> "编辑子任务"
                            else -> "编辑待办"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (isSubtask && !parentTodoTitle.isNullOrBlank()) {
                        Text(
                            text = parentTodoTitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                TextButton(
                    onClick = {
                        draftResolved = true
                        controller.closeWithAnimation(onDismiss)
                    },
                ) {
                    Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (onDelete != null) {
                    TextButton(
                        onClick = {
                            draftResolved = true
                            if (onBackToParent != null) {
                                hideKeyboard()
                                onDelete()
                            } else {
                                controller.closeWithAnimation(onDelete)
                            }
                        },
                    ) {
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
                val canHeaderSubmit = textFieldState.text.toString().isNotBlank() && parsedPoints != null && !controller.isClosing
                TextButton(
                    enabled = canHeaderSubmit,
                    onClick = {
                        commitSubtaskDraftIfAny()
                        val trimmed = textFieldState.text.toString().trim()
                        if (trimmed.isNotEmpty() && parsePointsInput(points) != null) {
                            draftResolved = true
                            if (onBackToParent != null) hideKeyboard()
                            saveDraft(trimmed, autoSaved = false)
                            if (onBackToParent != null) onBackToParent()
                            else controller.closeWithAnimation(onDismiss)
                        }
                    },
                ) {
                    Text(
                        text = if (editingTodo == null) "添加" else "保存",
                        fontWeight = FontWeight.SemiBold,
                        color = if (canHeaderSubmit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    )
                }
            }
        },
        bodyContent = { controller ->
            val currentText = textFieldState.text.toString()
            val studio = MaterialTheme.studioColors
            val parentBringIntoViewSpec = LocalBringIntoViewSpec.current
            val maxSelectionStepPx = with(LocalDensity.current) {
                SELECTION_BRING_INTO_VIEW_MAX_STEP_DP.dp.toPx()
            }
            val bringIntoViewSpec = remember(parentBringIntoViewSpec, textFieldState, maxSelectionStepPx) {
                selectionAwareBringIntoViewSpec(
                    delegate = parentBringIntoViewSpec,
                    maxStepPx = maxSelectionStepPx,
                    isSelectionActive = { !textFieldState.selection.collapsed },
                )
            }
            CompositionLocalProvider(LocalBringIntoViewSpec provides bringIntoViewSpec) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(formScrollState)
                        .padding(horizontal = 20.dp)
                        .navigationBarsPadding()
                        .padding(top = 4.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) form@{
                    // Content input expands without an internal line cap so outer form scrolling owns long todos
                    OutlinedTextField(
                        state = textFieldState,
                        placeholder = { Text(if (isSubtask) "写下子任务…" else "写下要做的事…") },
                        colors = warmStudioTextFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(titleFocusRequester)
                            .onGloballyPositioned { coords ->
                                textFieldCoords = coords
                            },
                        shape = RoundedCornerShape(14.dp),
                        lineLimits = TextFieldLineLimits.MultiLine(
                            minHeightInLines = 2,
                        ),
                    )

                    if (!detailsExpanded) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val day = initialPlanTarget?.let { PlannerEngine.formatDayHeader(it, todayKey).title } ?: "不限日期"
                            Text(
                                text = "$day · 不提醒",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                hideKeyboard()
                                TodoHaptics.tick(rootView)
                                detailsExpanded = true
                            }) {
                                Text("展开详情")
                                Icon(Icons.Rounded.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                        return@form
                    }

                    ReminderModeChooser(
                        mode = ReminderMode.of(reminderEnabled, strongAlert),
                        preview = buildFinalReminder(editingTodo?.reminder),
                        done = editingTodo?.done == true,
                        onSelect = { mode ->
                            hideKeyboard()
                            TodoHaptics.tick(rootView)
                            if (!reminderEnabled && mode != ReminderMode.OFF) {
                                if (planScope == PlanScope.BACKLOG) {
                                    planScope = PlanScope.DAY
                                    planTarget = PlannerEngine.formatDayKey(pickedDate)
                                }
                            }
                            reminderEnabled = mode != ReminderMode.OFF
                            strongAlert = mode == ReminderMode.ALARM
                        },
                    )

                    // Inline dual-mode wheel + quick presets + repeat
                    AnimatedVisibility(visible = reminderEnabled) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                FilterChip(
                                    selected = false,
                                    onClick = { applyQuickPreset(ReminderCalculator.quickReminderAfterMinutes(10, effectiveTimeZone)) },
                                    label = { Text("+10分") },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(false),
                                )
                                FilterChip(
                                    selected = false,
                                    onClick = { applyQuickPreset(ReminderCalculator.quickReminderAfterMinutes(60, effectiveTimeZone)) },
                                    label = { Text("+1小时") },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(false),
                                )
                                FilterChip(
                                    selected = false,
                                    onClick = { applyQuickPreset(ReminderCalculator.quickReminderTodayOrTomorrowAt(20, 0, effectiveTimeZone)) },
                                    label = { Text("20:00") },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(false),
                                )
                                FilterChip(
                                    selected = false,
                                    onClick = {
                                        applyQuickPreset(
                                            ReminderCalculator.quickReminderTodayOrTomorrowAt(9, 0, effectiveTimeZone, forceTomorrow = true),
                                        )
                                    },
                                    label = { Text("明早09:00") },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(false),
                                )
                            }

                            WheelDateTimePicker(
                                selectedDate = pickedDate,
                                selectedHour = pickedHour,
                                selectedMinute = pickedMinute,
                                onDateChanged = { newDate ->
                                    planDayTouched = true
                                    pickedDate = newDate
                                    if (planScope == PlanScope.BACKLOG || planScope == PlanScope.DAY) {
                                        planScope = PlanScope.DAY
                                        planTarget = PlannerEngine.formatDayKey(newDate)
                                    }
                                },
                                onHourChanged = { pickedHour = it },
                                onMinuteChanged = { pickedMinute = it },
                                onInteract = ::hideKeyboard,
                            )

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                listOf(
                                    RepeatKind.NONE to "不重复",
                                    RepeatKind.DAILY to "每天",
                                    RepeatKind.WEEKLY to "每周",
                                    RepeatKind.MONTHLY to "每月",
                                    RepeatKind.YEARLY to "每年",
                                ).forEach { (kind, label) ->
                                    val selected = !customRepeatOpen && repeat.kind == kind
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            hideKeyboard()
                                            customRepeatOpen = false
                                            repeat = Repeat(kind = kind, interval = 1, weekdays = emptyList())
                                        },
                                        label = { Text(label) },
                                        colors = chipColors,
                                        border = warmStudioFilterChipBorder(selected),
                                    )
                                }
                                FilterChip(
                                    selected = customRepeatOpen,
                                    onClick = {
                                        hideKeyboard()
                                        customRepeatOpen = true
                                        val anchorDay = ReminderCalculator.toDeskWeekday(pickedDate.dayOfWeek)
                                        repeat = when {
                                            repeat.kind == RepeatKind.NONE -> Repeat(
                                                kind = RepeatKind.WEEKLY,
                                                interval = 1,
                                                weekdays = listOf(anchorDay),
                                            )
                                            repeat.kind == RepeatKind.WEEKLY && repeat.weekdays.isEmpty() -> repeat.copy(
                                                weekdays = listOf(anchorDay),
                                            )
                                            else -> repeat
                                        }
                                    },
                                    label = { Text("自定义") },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(customRepeatOpen),
                                )
                            }

                            AnimatedVisibility(visible = customRepeatOpen) {
                                CustomRepeatPanel(
                                    repeat = repeat,
                                    anchorDate = pickedDate.toString(),
                                    anchorWeekday = ReminderCalculator.toDeskWeekday(pickedDate.dayOfWeek),
                                    onRepeatChanged = { next ->
                                        hideKeyboard()
                                        repeat = next
                                    },
                                )
                            }
                        }
                    }

                    if (LocalAutoPointsEnabled.current) {
                        com.self.phonetodo.ui.components.PointsField(points, { points = it }, modifier = Modifier.onGloballyPositioned { pointsFieldCoords = it })
                    }

                    // Execution Date Card (Decoupled from personal Plans: either unscheduled or a specific day)
                    val tomorrowKey = remember(todayKey) { PlannerEngine.shiftDayKey(todayKey, 1) }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = studio.surfaceSubtle,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "执行日期",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                val backlogSelected = planScope == PlanScope.BACKLOG
                                FilterChip(
                                    selected = backlogSelected,
                                    onClick = {
                                        hideKeyboard()
                                        planDayTouched = true
                                        planScope = PlanScope.BACKLOG
                                        planTarget = null
                                        reminderEnabled = false
                                        strongAlert = false
                                    },
                                    label = { Text("不限日期") },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(backlogSelected),
                                )
                                val todaySelected = planScope == PlanScope.DAY && planTarget == todayKey
                                FilterChip(
                                    selected = todaySelected,
                                    onClick = {
                                        hideKeyboard()
                                        selectExecutionDay(todayKey)
                                    },
                                    label = { Text("今天") },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(todaySelected),
                                )
                                val tomorrowSelected = planScope == PlanScope.DAY && planTarget == tomorrowKey
                                FilterChip(
                                    selected = tomorrowSelected,
                                    onClick = {
                                        hideKeyboard()
                                        selectExecutionDay(tomorrowKey)
                                    },
                                    label = { Text("明天") },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(tomorrowSelected),
                                )
                                val customDaySelected = planScope == PlanScope.DAY && planTarget != todayKey && planTarget != tomorrowKey
                                FilterChip(
                                    selected = customDaySelected,
                                    onClick = {
                                        hideKeyboard()
                                        showExecDatePicker = true
                                    },
                                    label = { Text("指定日期") },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(customDaySelected),
                                )
                            }

                            if (planScope == PlanScope.DAY) {
                                val targetStr = planTarget ?: todayKey
                                val h = PlannerEngine.formatDayHeader(targetStr, todayKey)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    IconButton(
                                        onClick = {
                                            hideKeyboard()
                                            selectExecutionDay(PlannerEngine.shiftDayKey(targetStr, -1))
                                        },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(Icons.Rounded.ChevronLeft, contentDescription = "前一天", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                                    }
                                    Text(
                                        text = "${h.title} · ${h.subtitle}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                hideKeyboard()
                                                showExecDatePicker = true
                                            }
                                            .padding(vertical = 4.dp),
                                    )
                                    IconButton(
                                        onClick = {
                                            hideKeyboard()
                                            selectExecutionDay(PlannerEngine.shiftDayKey(targetStr, 1))
                                        },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(Icons.Rounded.ChevronRight, contentDescription = "后一天", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }

                    // 2-Level Subtasks Card (when editing an existing top-level todo)
                    if (editingTodo != null && editingTodo.parentId == null && onAddSubtask != null) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = studio.surfaceSubtle,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = "子任务",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (subtasks.isNotEmpty()) {
                                        Text(
                                            text = "${subtasks.count { it.done }}/${subtasks.size}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .clickable {
                                                TodoHaptics.tick(rootView)
                                                if (addingSubtask && newSubtaskDraft.isNotBlank()) {
                                                    commitSubtaskDraftIfAny()
                                                } else {
                                                    addingSubtask = !addingSubtask
                                                }
                                            },
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            val close = addingSubtask && newSubtaskDraft.isBlank()
                                            AddGlyph(
                                                close, if (close) "收起子任务输入框" else "添加子任务",
                                                Modifier.size(16.dp), MaterialTheme.colorScheme.onPrimaryContainer,
                                            )
                                        }
                                    }
                                }

                                subtasks.forEach { sub ->
                                    key(sub.id) {
                                        val (subBoxTop, subTextTop) = firstLineOpticalOffsets(MaterialTheme.typography.bodySmall.lineHeight, 36.dp, minTextTopPadding = 6.dp)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable(enabled = onEditSubtask != null) {
                                                    hideKeyboard()
                                                    saveInPlaceIfChanged()
                                                    addingSubtask = false
                                                    newSubtaskDraft = ""
                                                    subtaskFieldCoords = null
                                                    onEditSubtask?.invoke(sub)
                                                },
                                            verticalAlignment = Alignment.Top,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            SubtaskCheckbox(
                                                checked = sub.done,
                                                onToggle = { onToggleSubtask?.invoke(sub.id) },
                                                modifier = Modifier.padding(top = subBoxTop),
                                            )
                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(top = subTextTop, bottom = subTextTop),
                                                verticalArrangement = Arrangement.spacedBy(3.dp),
                                            ) {
                                                CompletionTitle(
                                                    text = sub.text,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    done = sub.done,
                                                    color = if (sub.done) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f) else MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                sub.reminder?.compactTime(PlannerEngine.parseDayKey(todayKey))?.let { ReminderBadge(sub, it) }
                                            }
                                            if (onDeleteSubtask != null) {
                                                IconButton(
                                                    onClick = { onDeleteSubtask(sub.id) },
                                                    modifier = Modifier.size(28.dp),
                                                ) {
                                                    Icon(Icons.Rounded.Close, contentDescription = "删除子任务", modifier = Modifier.size(14.dp))
                                                }
                                            }
                                        }
                                    }
                                }

                                AnimatedVisibility(visible = addingSubtask) {
                                    DisposableEffect(editingKey) {
                                        onDispose { subtaskFieldCoords = null }
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .onGloballyPositioned { coords ->
                                                subtaskFieldCoords = coords
                                            },
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        OutlinedTextField(
                                            value = newSubtaskDraft,
                                            onValueChange = { newSubtaskDraft = it },
                                            placeholder = { Text("输入子任务…") },
                                            singleLine = true,
                                            colors = warmStudioTextFieldColors(),
                                            shape = RoundedCornerShape(10.dp),
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                            keyboardActions = KeyboardActions(
                                                onDone = {
                                                    if (commitSubtaskDraftIfAny()) {
                                                        TodoHaptics.confirm(rootView)
                                                    } else {
                                                        addingSubtask = false
                                                        hideKeyboard()
                                                    }
                                                },
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .focusRequester(subtaskFocusRequester),
                                        )
                                        TextButton(
                                            onClick = {
                                                if (commitSubtaskDraftIfAny()) {
                                                    TodoHaptics.confirm(rootView)
                                                }
                                            },
                                            enabled = newSubtaskDraft.isNotBlank(),
                                        ) {
                                            Text("添加")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Categories
                    if (categories.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            val inboxSelected = categoryId == null
                            FilterChip(
                                selected = inboxSelected,
                                onClick = {
                                    hideKeyboard()
                                    categoryId = null
                                },
                                label = { Text("收集箱") },
                                colors = chipColors,
                                border = warmStudioFilterChipBorder(inboxSelected),
                            )
                            categories.forEach { cat ->
                                val selected = categoryId == cat.id
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        hideKeyboard()
                                        categoryId = cat.id
                                    },
                                    label = { Text(cat.name) },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(selected),
                                )
                            }
                        }
                    }

                    // Linked Plan
                    if (plans.isNotEmpty() || linkedPlanId != null) {
                        val linkedPlanTitle = linkedPlanId?.let { id ->
                            plans.firstOrNull { it.id == id }?.title ?: "原规划已删除"
                        } ?: "不关联规划"
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    hideKeyboard()
                                    TodoHaptics.tick(rootView)
                                    showPlanPicker = true
                                }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "关联规划",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = linkedPlanTitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (linkedPlanId != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                Icons.Rounded.ChevronRight,
                                contentDescription = "选择关联规划",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilterChip(
                            selected = pinned,
                            onClick = {
                                hideKeyboard()
                                pinned = !pinned
                            },
                            label = { Text("置顶") },
                            colors = chipColors,
                            border = warmStudioFilterChipBorder(pinned),
                        )
                    }

                    Spacer(Modifier.height(2.dp))

                    val showEndRepeat = onFinishPermanently != null &&
                        editingTodo != null &&
                        !editingTodo.done &&
                        editingTodo.reminder?.repeat?.kind != null &&
                        editingTodo.reminder.repeat.kind != RepeatKind.NONE

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (showEndRepeat) {
                            OutlinedButton(
                                onClick = {
                                    draftResolved = true
                                    controller.closeWithAnimation { onFinishPermanently.invoke() }
                                },
                                enabled = !controller.isClosing,
                                modifier = Modifier.height(50.dp),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Text("结束重复")
                            }
                        }
                        Button(
                            onClick = {
                                if (controller.isClosing) return@Button
                                commitSubtaskDraftIfAny()
                                val trimmed = textFieldState.text.toString().trim()
                                if (trimmed.isNotEmpty()) {
                                    draftResolved = true
                                    if (onBackToParent != null) hideKeyboard()
                                    saveDraft(trimmed, autoSaved = false)
                                    if (onBackToParent != null) onBackToParent()
                                    else controller.closeWithAnimation(onDismiss)
                                }
                            },
                            enabled = currentText.isNotBlank() && parsedPoints != null && !controller.isClosing,
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Text(
                                text = when {
                                    editingTodo == null -> "添加待办"
                                    onBackToParent != null -> "保存并返回"
                                    else -> "保存"
                                },
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        },
    )

    if (showExecDatePicker) {
        val initialPicked = planTarget?.let { PlannerEngine.parseDayKeyOrNull(it) } ?: PlannerEngine.parseDayKey(todayKey)
        WarmStudioDatePickerDialog(
            initialDate = initialPicked,
            onConfirm = { picked ->
                selectExecutionDay(picked.toString())
                showExecDatePicker = false
            },
            onDismiss = { showExecDatePicker = false },
        )
    }

    if (showPlanPicker) {
        val selectablePlans = remember(plans) { plans.filter { it.deletedAt == null } }
        WarmStudioAlertDialog(
            onDismissRequest = { showPlanPicker = false },
            title = { Text("关联规划") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(
                        onClick = {
                            TodoHaptics.tick(rootView)
                            linkedPlanId = null
                            showPlanPicker = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (linkedPlanId == null) "✓ 不关联规划" else "不关联规划",
                            modifier = Modifier.fillMaxWidth(),
                            color = if (linkedPlanId == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    selectablePlans.forEach { plan ->
                        val selected = linkedPlanId == plan.id
                        TextButton(
                            onClick = {
                                TodoHaptics.tick(rootView)
                                linkedPlanId = plan.id
                                showPlanPicker = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = if (selected) "✓ ${plan.title}" else plan.title,
                                modifier = Modifier.fillMaxWidth(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPlanPicker = false }) { Text("关闭") }
            },
        )
    }
}

internal const val SELECTION_BRING_INTO_VIEW_MAX_STEP_DP = 26f

internal fun clampSelectionBringIntoViewDistance(
    rawDistance: Float,
    selectionActive: Boolean,
    maxStepPx: Float,
): Float {
    if (!selectionActive) return rawDistance
    if (rawDistance == 0f || rawDistance.isNaN()) return 0f
    if (maxStepPx.isNaN() || maxStepPx <= 0f) return 0f
    if (!maxStepPx.isFinite()) return rawDistance
    return rawDistance.coerceIn(-maxStepPx, maxStepPx)
}

internal fun selectionAwareBringIntoViewSpec(
    delegate: BringIntoViewSpec,
    maxStepPx: Float,
    isSelectionActive: () -> Boolean,
): BringIntoViewSpec = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val rawDistance = delegate.calculateScrollDistance(offset, size, containerSize)
        return clampSelectionBringIntoViewDistance(
            rawDistance = rawDistance,
            selectionActive = isSelectionActive(),
            maxStepPx = maxStepPx,
        )
    }
}

internal fun isPointInsideAnyRect(point: Offset, vararg rects: Rect?): Boolean =
    rects.any { rect -> rect != null && !rect.isEmpty && rect.contains(point) }

private fun isPointerInsideExemptInput(
    root: LayoutCoordinates?,
    position: Offset,
    mainField: LayoutCoordinates?,
    pointsField: LayoutCoordinates?,
    subtaskField: LayoutCoordinates?,
    subtaskFieldActive: Boolean,
): Boolean {
    if (root == null || !root.isAttached) return false
    fun boundsOf(target: LayoutCoordinates?): Rect? {
        if (target == null || !target.isAttached) return null
        return runCatching { root.localBoundingBoxOf(target, clipBounds = true) }.getOrNull()
    }
    return isPointInsideAnyRect(
        position,
        boundsOf(mainField),
        boundsOf(pointsField),
        if (subtaskFieldActive) boundsOf(subtaskField) else null,
    )
}
