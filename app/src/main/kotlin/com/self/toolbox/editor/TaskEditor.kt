package com.self.toolbox.editor

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.key
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDateTime
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.*

internal class TaskEditorSession(val fields: JsonObject) {
    val result = CompletableDeferred<JsonElement>()
    var snapshot: (() -> JsonObject?)? = null
}

// The original Android editor surface, with workspace v2 as the only writer.
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun TaskEditor(session: TaskEditorSession) {
    val args = session.fields
    val creating = args.getValue("creating").jsonPrimitive.boolean
    val initialText = args.getValue("text").jsonPrimitive.content
    val initialDay = args["day"]?.jsonPrimitive?.contentOrNull
    val initialTime = args["time"]?.jsonPrimitive?.contentOrNull
    val editingKey = session
    val isSubtask = args["child"]?.jsonPrimitive?.booleanOrNull == true
    val children = remember {
        mutableStateListOf<JsonObject>().apply {
            (args["children"] as? JsonArray)?.forEach { add(it.jsonObject) }
        }
    }
    var childCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val initialRepeat = remember { Repeat.read(args["cycle"] as? JsonObject) }
    val defaultTime = remember { LocalDateTime.now().plusHours(1).withMinute(0).withSecond(0).withNano(0) }
    var dated by remember { mutableStateOf(initialDay != null) }
    var reminderEnabled by remember { mutableStateOf(initialTime != null) }
    var pickedDate by remember { mutableStateOf(initialDay?.let(LocalDate::parse) ?: defaultTime.toLocalDate()) }
    val startTime = remember { initialTime?.let(LocalTime::parse) ?: defaultTime.toLocalTime() }
    var pickedHour by remember { mutableStateOf(startTime.hour) }
    var pickedMinute by remember { mutableStateOf(startTime.minute) }
    var repeat by remember { mutableStateOf(initialRepeat) }
    var customRepeatOpen by remember { mutableStateOf(repeat.interval > 1 || repeat.weekdays.size > 1) }
    var pinned by remember { mutableStateOf(args["pinned"]?.jsonPrimitive?.booleanOrNull == true) }
    var strong by remember { mutableStateOf(args["strongAlert"]?.jsonPrimitive?.booleanOrNull == true) }
    var detailsExpanded by remember { mutableStateOf(true) }
    val textFieldState = remember { TextFieldState(initialText, TextRange(initialText.length)) }
    val titleFocusRequester = remember { FocusRequester() }
    val formScrollState = remember { ScrollState(0) }
    var sheetRootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var textFieldCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    LaunchedEffect(session) { if (creating) titleFocusRequester.requestFocus() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val rootView = LocalView.current

    fun hideKeyboard() {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        val imm = rootView.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(rootView.windowToken, 0)
    }

    fun applyQuickPreset(at: LocalDateTime) {
        hideKeyboard()
        dated = true
        reminderEnabled = true
        pickedDate = at.toLocalDate()
        pickedHour = at.hour
        pickedMinute = at.minute
    }
    fun value(): JsonObject? {
        val text = textFieldState.text.toString().trim()
        if (text.isEmpty()) return null
        return buildJsonObject {
            put("text", text)
            put("children", JsonArray(children.toList()))
            put("pinned", pinned)
            put("strongAlert", dated && reminderEnabled && strong)
            if (dated) put("day", pickedDate.toString())
            if (dated && reminderEnabled) put("time", LocalTime.of(pickedHour, pickedMinute).toString())
            if (dated && repeat.kind != RepeatKind.NONE) put("cycle", repeat.encode())
        }
    }
    fun finish(controller: EditorSheetController, result: JsonElement?) {
        if (controller.isClosing) return
        session.snapshot = null
        controller.closeWithAnimation { session.result.complete(result ?: JsonNull) }
    }
    SideEffect { session.snapshot = ::value }
    val latestSheetRootCoords by rememberUpdatedState(sheetRootCoords)
    val latestTextFieldCoords by rememberUpdatedState(textFieldCoords)
    val latestChildCoords by rememberUpdatedState(childCoords)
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
                        subtaskField = latestChildCoords,
                        subtaskFieldActive = true,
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

    val canSave = textFieldState.text.isNotBlank()
    EditorSheetContainer(
        topInsetPadding = 84.dp, initialHeightDp = 640.dp,
        surfaceModifier = keyboardDismissSurfaceModifier,
        onAutoSaveAndClose = { finish(it, value()) },
        headerContent = { controller ->
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (creating) "新建待办" else if (isSubtask) "编辑子任务" else "编辑待办",
                    Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { finish(controller, null) }) {
                    Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!creating) TextButton(onClick = { finish(controller, buildJsonObject { put("delete", true) }) }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
                TextButton(enabled = canSave, onClick = { finish(controller, value()) }) {
                    Text(if (creating) "添加" else "保存", fontWeight = FontWeight.SemiBold)
                }
            }
        },
        bodyContent = { controller ->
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


                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (!dated) "不限日期" else if (reminderEnabled)
                            "$pickedDate · ${LocalTime.of(pickedHour, pickedMinute)}" else "$pickedDate · 不提醒",
                            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { hideKeyboard(); detailsExpanded = !detailsExpanded }) {
                            Text(if (detailsExpanded) "收起详情" else "展开详情")
                        }
                    }
                    if (detailsExpanded) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("不限日期", "不提醒", "提醒", "强提醒").forEachIndexed { index, label ->
                                val selected = index == if (!dated) 0 else if (!reminderEnabled) 1 else if (strong) 3 else 2
                                FilterChip(selected, onClick = {
                                    hideKeyboard()
                                    dated = index != 0
                                    reminderEnabled = index >= 2
                                    strong = index == 3
                                }, label = { Text(label) }, colors = chipColors, border = warmStudioFilterChipBorder(selected))
                            }
                        }
                        if (strong && dated && reminderEnabled) {
                            Text("到点按闹钟音量响铃并振动，最长 1 分钟。可在锁屏或通知中停止或推迟 10 分钟。", style = MaterialTheme.typography.bodySmall)
                        }
                        if (dated && !reminderEnabled) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("今天" to LocalDate.now(), "明天" to LocalDate.now().plusDays(1)).forEach { (title, date) ->
                                    FilterChip(pickedDate == date, { pickedDate = date }, { Text(title) })
                                }
                                TextButton(onClick = { pickedDate = pickedDate.minusDays(1) }) { Text("前一天") }
                                TextButton(onClick = { pickedDate = pickedDate.plusDays(1) }) { Text("后一天") }
                            }
                        }

                        // Inline dual-mode wheel + quick presets + repeat
                        AnimatedVisibility(visible = reminderEnabled) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    FilterChip(
                                        selected = false,
                                        onClick = { applyQuickPreset(LocalDateTime.now().plusMinutes(10)) },
                                        label = { Text("+10分") },
                                        colors = chipColors,
                                        border = warmStudioFilterChipBorder(false),
                                    )
                                    FilterChip(
                                        selected = false,
                                        onClick = { applyQuickPreset(LocalDateTime.now().plusMinutes(60)) },
                                        label = { Text("+1小时") },
                                        colors = chipColors,
                                        border = warmStudioFilterChipBorder(false),
                                    )
                                    FilterChip(
                                        selected = false,
                                        onClick = { applyQuickPreset(LocalDate.now().atTime(20, 0).let { if (it.isAfter(LocalDateTime.now())) it else it.plusDays(1) }) },
                                        label = { Text("20:00") },
                                        colors = chipColors,
                                        border = warmStudioFilterChipBorder(false),
                                    )
                                    FilterChip(
                                        selected = false,
                                        onClick = {
                                            applyQuickPreset(
                                                LocalDate.now().plusDays(1).atTime(9, 0),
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
                                    onDateChanged = { pickedDate = it },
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
                    }
                    if (!isSubtask) {
                        Column(Modifier.fillMaxWidth().onGloballyPositioned { childCoords = it },
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (children.isNotEmpty()) Text("子任务", style = MaterialTheme.typography.labelLarge)
                            children.forEachIndexed { index, item ->
                                if (item["deleted"] == JsonPrimitive(true)) return@forEachIndexed
                                key(index) {
                                    fun patch(name: String, value: JsonPrimitive) {
                                        children[index] = JsonObject(children[index] + (name to value))
                                    }
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(item["done"] == JsonPrimitive(true), { patch("done", JsonPrimitive(it)) })
                                        OutlinedTextField(
                                            value = item.getValue("text").jsonPrimitive.content,
                                            onValueChange = { patch("text", JsonPrimitive(it)) },
                                            modifier = Modifier.weight(1f), placeholder = { Text("输入子任务…") },
                                            colors = warmStudioTextFieldColors(), shape = RoundedCornerShape(14.dp),
                                        )
                                        TextButton(onClick = { patch("deleted", JsonPrimitive(true)) }) { Text("移除") }
                                    }
                                }
                            }
                            TextButton(onClick = { children.add(buildJsonObject { put("text", ""); put("done", false) }) }) {
                                Text("＋ 添加子任务")
                            }
                        }
                    }
                    FilterChip(pinned, { pinned = !pinned }, { Text("置顶") },
                        colors = chipColors, border = warmStudioFilterChipBorder(pinned))
                    Button(onClick = { finish(controller, value()) }, enabled = canSave,
                        modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) {
                        Text(if (creating) "添加待办" else "保存", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        },
    )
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
        if (subtaskFieldActive) boundsOf(subtaskField) else null,
    )
}
