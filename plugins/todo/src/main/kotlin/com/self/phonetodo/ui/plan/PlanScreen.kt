package com.self.phonetodo.ui.plan

import com.self.phonetodo.ui.components.CompletionTitle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.self.phonetodo.coordinators.PlanActions
import com.self.phonetodo.domain.PlanMove
import com.self.phonetodo.domain.PlanMoveUndo
import com.self.phonetodo.domain.personalPlanIds
import com.self.phonetodo.domain.planMoveCount
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PlanMilestone
import com.self.phonetodo.model.PlanStatus
import com.self.phonetodo.model.StageFocus
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.ui.components.AnimatedTodoCheckbox
import com.self.phonetodo.ui.components.EditorSheetContainer
import com.self.phonetodo.ui.components.LocalEditorDraftFlushRegistry
import com.self.phonetodo.ui.components.PointsField
import com.self.phonetodo.ui.reward.LocalAutoPointsEnabled
import com.self.phonetodo.ui.components.SubtaskCheckbox
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.components.firstLineOpticalOffsets
import com.self.phonetodo.ui.components.parsePointsInput
import com.self.phonetodo.ui.theme.HABIT_COLOR_KEYS
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.contrastForegroundOn
import com.self.phonetodo.ui.theme.habitAccentColor
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.theme.warmStudioFilterChipBorder
import com.self.phonetodo.ui.theme.warmStudioFilterChipColors
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors
import java.util.UUID

internal data class PlanEditorResult(
    val title: String,
    val note: String,
    val rewardPoints: Int,
    val milestones: List<PlanMilestone>,
    val parentId: String?,
    val stage: String?,
    val weight: String?,
    val color: String,
    val pinned: Boolean,
    val themeStage: String,
    val move: PlanMove? = null,
)

private data class PeriodStageMeta(
    val key: String,
    val label: String,
)

private val PERIOD_STAGES = listOf(
    PeriodStageMeta("now", "当前"),
    PeriodStageMeta("later", "未来"),
)

private fun period(stage: String?) = if (stage == "next") "later" else stage

/** Legacy callers can still query a complete tree or a single ordered column. */
internal class PlanTreeHelper(private val plans: List<Plan>) {
    private val children = plans.groupBy(Plan::parentId)

    fun currentPeriod() = PlanTreeHelper(laneOf(plans, LaneId("now")).plans)

    fun directSubThemes(parentId: String) = children[parentId].orEmpty().filter { it.isTheme }

    fun directTasks(parentId: String, stage: String?) = children[parentId].orEmpty().filter {
        !it.isTheme && (stage == null || period(it.stage) == stage)
    }

    fun subtreeTasks(parentId: String, stage: String?): List<Plan> {
        val descendants = collectDescendantIds(parentId)
        return plans.filter { it.id in descendants && !it.isTheme && (stage == null || period(it.stage) == stage) }
    }

    fun collectDescendantIds(parentId: String): Set<String> {
        val seen = mutableSetOf(parentId)
        val pending = ArrayDeque(listOf(parentId))
        while (pending.isNotEmpty()) {
            for (child in children[pending.removeLast()].orEmpty()) if (seen.add(child.id)) pending.add(child.id)
        }
        return seen - parentId
    }
}

private fun periodFocusForStage(stageFocus: StageFocus, stageKey: String): String {
    if (stageKey == "now") return stageFocus.text.trim()
    val prefix = "$stageKey:"
    return stageFocus.guardrails
        .firstOrNull { it.startsWith(prefix) }
        ?.removePrefix(prefix)
        ?.trim()
        .orEmpty()
}

@Composable
internal fun PlanScreen(
    actions: PlanActions,
    data: TodoData,
    quickDraft: androidx.compose.runtime.MutableState<String> = remember { mutableStateOf("") },
    expandSubplansByDefault: Boolean = false,
    openCreateTrigger: Int = 0,
    bottomPadding: Dp = 108.dp,
    selectedCategoryId: String?,
    onSelectCategory: (String?) -> Unit,
    onOpenPlanEditor: (Plan, String) -> Unit,
    onRequestDeletePlan: (Plan) -> Unit,
    send: (Plan) -> Unit,
) {

    val visiblePlans = remember(data) { data.activePlans().filter { it.status != PlanStatus.ARCHIVED } }
    PlanScreenContent(
        plans = visiblePlans,
        quickDraft = quickDraft,
        stageFocus = data.stageFocus,
        expandSubplansByDefault = expandSubplansByDefault,
        openCreateTrigger = openCreateTrigger,
        bottomPadding = bottomPadding,
        selectedCategoryId = selectedCategoryId,
        onToggleDone = actions::togglePlanDone,
        onSendToToday = send,
        onMove = actions::movePlan,
        onUndo = actions::undoPlanMove,
        onOpenPlanEditor = onOpenPlanEditor,
        onRequestDeletePlan = onRequestDeletePlan,
        onSavePeriodFocus = { stage, text -> actions.updatePeriodFocus(stage, text) },
        onPinTheme = { theme, key ->
            val roots = laneOf(visiblePlans, key).roots
            if (!theme.pinned) {
                roots.filter { it.isTheme && it.pinned }.forEach { old ->
                    actions.updatePlan(old.id) { it.copy(pinned = false) }
                }
                val first = roots.firstOrNull()?.id
                if (first != null && first != theme.id) {
                    actions.movePlan(PlanMove(theme.id, key.stage, key.stage, beforeId = first))
                }
            }
            actions.updatePlan(theme.id) { it.copy(pinned = !theme.pinned) }
        },
        onDeleteThemeSafely = { theme ->
            // Protect everything except the chosen theme, including hidden and independently placed branches.
            actions.deletePlan(theme.id, preserveChildren = true)
            if (selectedCategoryId == theme.id) onSelectCategory(null)
        },
        onMountPlan = { planId, stage, weight ->
            actions.updatePlan(planId) { it.copy(stage = stage, weight = weight ?: it.weight ?: "secondary") }
        },
        onQuickAddDraft = { title, parentId ->
            actions.addPlan(
                title = title, parentId = parentId, stage = null, weight = "secondary",
            )
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlanScreenContent(
    plans: List<Plan>,
    quickDraft: androidx.compose.runtime.MutableState<String> = remember { mutableStateOf("") },
    stageFocus: StageFocus = StageFocus(),
    expandSubplansByDefault: Boolean,
    openCreateTrigger: Int,
    bottomPadding: Dp,
    selectedCategoryId: String? = null,
    onToggleDone: (String) -> Unit,
    onSendToToday: (Plan) -> Unit,
    onMove: (PlanMove) -> PlanMoveUndo? = { null },
    onUndo: (PlanMoveUndo) -> Boolean = { false },
    onOpenPlanEditor: (Plan, String) -> Unit,
    onRequestDeletePlan: (Plan) -> Unit,
    onSavePeriodFocus: (stage: String, text: String) -> Unit = { _, _ -> },
    onPinTheme: (theme: Plan, key: LaneId) -> Unit = { _, _ -> },
    onDeleteThemeSafely: (Plan) -> Unit = {},
    onMountPlan: (planId: String, stage: String?, weight: String?) -> Unit = { _, _, _ -> },
    onQuickAddDraft: (title: String, parentId: String?) -> Unit = { _, _ -> },
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val chipColors = warmStudioFilterChipColors()
    val visible = remember(plans) {
        ensureNamedPlansInLater(plans.filter { it.deletedAt == null && it.status != PlanStatus.ARCHIVED })
    }
    val byId = remember(visible) { visible.associateBy(Plan::id) }
    val lanes = remember(visible) {
        listOf(LaneId("now"), LaneId("later")).associateWith { laneOf(visible, it) }
    }
    val draftPool = remember(lanes, visible) {
        val placed = lanes.values.flatMap { it.byId.keys }.toSet()
        visible.filter { it.id !in placed && !it.isTheme && it.stage == null &&
            it.nowPlacement == null && it.laterPlacement == null }
    }
    var editingFocusStage by remember { mutableStateOf<PeriodStageMeta?>(null) }
    var mountingPlan by remember { mutableStateOf<Plan?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    var quickDraftText by quickDraft
    var showDraftPool by remember(draftPool.isEmpty()) { mutableStateOf(draftPool.isNotEmpty()) }
    var handledCreateTrigger by remember { mutableStateOf(openCreateTrigger) }
    LaunchedEffect(openCreateTrigger) {
        if (openCreateTrigger > handledCreateTrigger) {
            handledCreateTrigger = openCreateTrigger
            onOpenPlanEditor(Plan(id = "", title = "", parentId = byId[selectedCategoryId]?.id, stage = "now", weight = "secondary"), "now")
        }
    }
    Box(Modifier.fillMaxSize().imePadding().padding(bottom = bottomPadding)) {
        PlanBoard(
            plans = visible,
            lanes = lanes,
            expandSubplans = expandSubplansByDefault,
            actions = PlanActions(
                edit = onOpenPlanEditor,
                delete = { target ->
                    if (lanes.values.any { it.byId[target.id]?.isTheme == true }) deleting = target.id
                    else onRequestDeletePlan(target)
                },
                pin = onPinTheme, toggle = onToggleDone, send = onSendToToday, move = onMove, undo = onUndo,
            ),
            header = {
                val focus = periodFocusForStage(stageFocus, "now")
                val current = visible.filter { it.stage == "now" }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colors.surface,
                    border = BorderStroke(1.dp, studio.terracotta.copy(alpha = 0.28f)),
                    modifier = Modifier.fillMaxWidth().clickable {
                        TodoHaptics.tap(view)
                        editingFocusStage = PERIOD_STAGES.first { it.key == "now" }
                    },
                ) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("当前主线", style = MaterialTheme.typography.labelMedium, color = studio.terracotta)
                            Spacer(Modifier.weight(1f))
                            if (current.isNotEmpty()) Text(
                                "已完成 ${current.count { it.isCompleted() }}/${current.size}",
                                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                            )
                            Icon(Icons.Rounded.Edit, "编辑当前主线", tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        }
                        Text(
                            text = focus.substringBefore(" —— ").ifBlank { "写下现在最重要的一件事…" },
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (focus.isBlank()) FontWeight.Normal else FontWeight.SemiBold,
                            color = if (focus.isBlank()) colors.onSurfaceVariant else colors.onSurface,
                        )
                        val detail = focus.substringAfter(" —— ", "")
                        if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        val activeNowCount = current.count { !it.isCompleted() }
                        if (activeNowCount > 5) {
                            Text(
                                text = "当前主线进行中 $activeNowCount 项，建议聚焦 3–5 项",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.error,
                            )
                        }
                    }
                }
            },
            footer = {
                for (stage in listOf("next", "later")) {
                    val focus = periodFocusForStage(stageFocus, stage)
                    if (focus.isNotBlank() || stage == "later") {
                        Text(if (focus.isBlank()) "＋ 未来重点" else "未来重点 · $focus",
                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.clickable { editingFocusStage = PERIOD_STAGES.last().copy(key = stage) }.padding(6.dp))
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                TodoHaptics.tick(view)
                                showDraftPool = !showDraftPool
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = if (showDraftPool) Icons.Rounded.KeyboardArrowDown else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "草稿池 · ${draftPool.size}",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    if (showDraftPool) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = quickDraftText,
                                onValueChange = { quickDraftText = it },
                                placeholder = { Text("先记一条想法，稍后再挂上…") },
                                singleLine = true,
                                colors = warmStudioTextFieldColors(),
                                shape = RoundedCornerShape(12.dp),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        val clean = quickDraftText.trim()
                                        if (clean.isNotEmpty()) {
                                            TodoHaptics.confirm(view)
                                            onQuickAddDraft(clean, null)
                                            quickDraftText = ""
                                        }
                                    },
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (quickDraftText.isNotBlank()) colors.primary else studio.surfaceSubtle,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(enabled = quickDraftText.isNotBlank()) {
                                        val clean = quickDraftText.trim()
                                        if (clean.isNotEmpty()) {
                                            TodoHaptics.confirm(view)
                                            onQuickAddDraft(clean, null)
                                            quickDraftText = ""
                                        }
                                    },
                            ) {
                                Text(
                                    text = "记入",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (quickDraftText.isNotBlank()) colors.onPrimary else colors.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                )
                            }
                        }

                        if (draftPool.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                draftPool.forEach { draft ->
                                    key(draft.id) {
                                        val done = draft.isCompleted()
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    TodoHaptics.tap(view)
                                                    onOpenPlanEditor(draft, "now")
                                                }
                                                .padding(horizontal = 2.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            AnimatedTodoCheckbox(
                                                checked = done,
                                                checkedFillColor = studio.success,
                                                checkmarkColor = contrastForegroundOn(studio.success),
                                                uncheckedBorderColor = colors.outline,
                                                onToggle = { onToggleDone(draft.id) },
                                            )
                                            CompletionTitle(
                                                text = draft.title,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = if (done) colors.onSurfaceVariant.copy(alpha = 0.6f) else colors.onSurface,
                                                done = done,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(horizontal = 4.dp),
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = studio.terracotta.copy(alpha = if (studio.isDark) 0.18f else 0.11f),
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .clickable {
                                                        TodoHaptics.tap(view)
                                                        mountingPlan = draft
                                                    },
                                            ) {
                                                Text(
                                                    text = "挂入",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = studio.terracotta,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
        )
    }

    // Period Focus Editor Dialog
    editingFocusStage?.let { targetStage ->
        var text by remember(targetStage.key) { mutableStateOf(periodFocusForStage(stageFocus, targetStage.key)) }
        WarmStudioAlertDialog(
            onDismissRequest = { editingFocusStage = null },
            title = { Text(if (targetStage.key == "now") "当前主线" else "${targetStage.label} · 本期重点", style = MaterialTheme.typography.titleMedium) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("用一句话标出这一时期最核心的重点…") },
                    minLines = 2,
                    maxLines = 4,
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        TodoHaptics.confirm(view)
                        onSavePeriodFocus(targetStage.key, text.trim())
                        editingFocusStage = null
                    },
                ) {
                    Text("保存", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingFocusStage = null }) {
                    Text("取消", color = colors.onSurfaceVariant)
                }
            },
        )
    }

    // Quick Mount / Move Period Dialog
    mountingPlan?.takeIf { it.id in byId }?.let { target ->
        var chosenStage by remember(target.id) { mutableStateOf(target.stage ?: "now") }
        WarmStudioAlertDialog(
            onDismissRequest = { mountingPlan = null },
            title = { Text("挂上时期树", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = target.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("所属时期", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            PERIOD_STAGES.forEach { st ->
                                val sel = period(chosenStage) == st.key
                                FilterChip(
                                    selected = sel,
                                    onClick = { if (!sel) chosenStage = st.key },
                                    label = { Text(st.label) },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(sel),
                                )
                            }
                            if (target.stage != null) {
                                FilterChip(
                                    selected = chosenStage == "",
                                    onClick = { chosenStage = "" },
                                    label = { Text("退回草稿池") },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(chosenStage == ""),
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        TodoHaptics.confirm(view)
                        onMountPlan(
                            target.id,
                            chosenStage.takeIf { it.isNotEmpty() },
                            null,
                        )
                        mountingPlan = null
                    },
                ) {
                    Text("确定", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { mountingPlan = null }) {
                    Text("取消", color = colors.onSurfaceVariant)
                }
            },
        )
    }


    byId[deleting]?.let { target ->
        WarmStudioAlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除主题") },
            text = { Text("确定删除「${target.title}」吗？下级主题和规划会保留。") },
            confirmButton = {
                TextButton(onClick = { onDeleteThemeSafely(target); deleting = null }) {
                    Text("删除", color = colors.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
        )
    }
}

@Composable
internal fun PlanDeleteConfirmDialog(
    target: Plan,
    plans: List<Plan>,
    onConfirmDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val tree = remember(plans) { PlanTreeHelper(plans) }
    val totalDescendants = tree.collectDescendantIds(target.id).size
    val theme = target.isTheme || target.nowPlacement != null || target.laterPlacement != null
    val titleText = if (theme) "删除主题" else "删除规划"
    val bodyText = if (theme) {
        "确定删除「${target.title}」吗？下级主题和规划会保留。"
    } else if (totalDescendants > 0) {
        "「${target.title}」下还有 $totalDescendants 项子内容，删除后将一并移除，确定继续吗？"
    } else {
        "确定删除「${target.title}」吗？"
    }
    WarmStudioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(titleText) },
        text = { Text(bodyText) },
        confirmButton = {
            TextButton(
                onClick = {
                    TodoHaptics.confirm(view)
                    onConfirmDelete(target.id)
                    onDismiss()
                },
            ) {
                Text("删除", color = colors.error, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = colors.onSurfaceVariant)
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlanEditorSheet(
    draft: Plan,
    isCategory: Boolean,
    themeStage: String = "now",
    allPlans: List<Plan> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (PlanEditorResult) -> Boolean,
    onRequestDelete: (() -> Unit)?,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val chipColors = warmStudioFilterChipColors()

    val activeAllPlans = remember(allPlans) { allPlans.filter { it.deletedAt == null && it.status != PlanStatus.ARCHIVED } }
    val personalIds = remember(allPlans) { personalPlanIds(allPlans) }
    val initial = remember(draft.id, themeStage) { draft }
    val originKey = LaneId(period(initial.stage) ?: themeStage)
    val origin = remember(activeAllPlans, originKey) { laneOf(activeAllPlans, originKey) }
    val originalRow = origin.byId[initial.id]
    val originalParent = if (originalRow != null) originalRow.parentId else initial.parentId
    val container = originalRow?.isTheme ?: (isCategory || initial.isTheme)
    val rootTheme = container && originalParent == null
    val isSubTheme = container && !rootTheme

    var title by remember(initial) { mutableStateOf(initial.title) }
    var note by remember(initial) { mutableStateOf(initial.note) }
    var points by remember(initial) { mutableStateOf(initial.rewardPoints.toString()) }
    var milestones by remember(initial) { mutableStateOf(initial.milestones) }
    var parentId by remember(initial) { mutableStateOf(originalParent) }
    var stage by remember(initial) { mutableStateOf(initial.stage) }
    var creationStage by remember(initial) { mutableStateOf(themeStage) }
    val destination = LaneId(period(stage) ?: creationStage)
    val choices = remember(origin, destination, initial.id, activeAllPlans) {
        val lane = if (destination == origin.key) origin else laneOf(activeAllPlans, destination)
        val excluded = lane.branch(initial.id) + origin.branch(initial.id)
        // Period changes keep the original path, even before it exists in the target column.
        val path = if (originalParent != null && originalParent !in lane.byId) {
            (origin.ancestors(originalParent) + listOfNotNull(origin.byId[originalParent])).filter { it.id !in lane.byId }
        } else emptyList()
        PlanLane(destination, lane.plans + path).themeChoices(excluded)
    }
    var color by remember(initial) { mutableStateOf(if (rootTheme) initial.color.ifBlank { "pine" } else initial.color) }
    var newMilestoneTitle by remember(initial) { mutableStateOf("") }
    var savedOrCancelled by remember(initial) { mutableStateOf(false) }

    val parsedPoints = parsePointsInput(points)
    val move = if (originalRow != null && (container || stage != null) &&
        (destination != originKey || originalParent != parentId)) {
        val keep = destination != originKey && originalParent == parentId
        PlanMove(initial.id, originKey.stage, destination.stage, keepPath = keep,
            parentId = parentId.takeUnless { keep })
    } else null
    val validPosition = remember(activeAllPlans, move, parentId, originalParent) {
        when {
            move != null -> planMoveCount(activeAllPlans, move) > 0
            parentId == null || parentId == originalParent -> true
            parentId !in choices.byId -> false
            else -> initial.id.isEmpty() || initial.id in personalIds || parentId !in personalIds
        }
    }
    val canSave = title.isNotBlank() && parsedPoints != null && validPosition

    fun collectMilestonesWithDraft(): List<PlanMilestone> {
        val clean = newMilestoneTitle.trim()
        return if (clean.isNotEmpty()) {
            val updated = milestones + PlanMilestone(id = "ms_${UUID.randomUUID()}", title = clean, done = false)
            milestones = updated
            newMilestoneTitle = ""
            updated
        } else {
            milestones
        }
    }

    fun buildResult(finalMilestones: List<PlanMilestone>, pts: Int): PlanEditorResult {
        val resolvedStage = if (container) null else stage
        val resolvedWeight = if (container || initial.weight == null && initial.stage != null && stage != null) initial.weight else initial.weight ?: "secondary"
        return PlanEditorResult(
            title = title.trim(),
            note = note.trim(),
            rewardPoints = pts,
            milestones = finalMilestones,
            parentId = if (move != null || originalParent == parentId) initial.parentId else parentId,
            stage = if (move != null) initial.stage else resolvedStage,
            themeStage = creationStage,
            move = move,
            weight = resolvedWeight,
            color = if (rootTheme) color.ifBlank { "pine" } else color,
            pinned = initial.pinned,
        )
    }

    fun hasChanges(): Boolean {
        if (initial.id.isEmpty()) {
            return title.trim().isNotEmpty() || note.trim().isNotEmpty() || milestones.isNotEmpty() || newMilestoneTitle.trim().isNotEmpty()
        }
        return title.trim() != initial.title.trim() ||
            note.trim() != initial.note.trim() ||
            parsePointsInput(points) != initial.rewardPoints ||
            milestones != initial.milestones ||
            parentId != originalParent ||
            stage != initial.stage ||
            color != initial.color ||
            newMilestoneTitle.trim().isNotEmpty()
    }

    fun submit(result: PlanEditorResult): Boolean {
        if (onSave(result)) {
            savedOrCancelled = true
            return true
        }
        android.widget.Toast.makeText(view.context, "规划或位置已变化，请重新选择", android.widget.Toast.LENGTH_SHORT).show()
        return false
    }

    fun flushPendingDraft(): Boolean {
        if (savedOrCancelled) return true
        if (!validPosition) {
            android.widget.Toast.makeText(view.context, "请先选择可用的上级主题，或取消编辑", android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        val finalMilestones = collectMilestonesWithDraft()
        val pts = parsePointsInput(points)
        if (canSave && pts != null && (draft.id.isEmpty() || hasChanges())) {
            return submit(buildResult(finalMilestones, pts))
        }
        savedOrCancelled = true
        return true
    }

    val flushRegistry = LocalEditorDraftFlushRegistry.current
    val flushKey = remember(initial) { Any() }
    val latestFlush by rememberUpdatedState(::flushPendingDraft)
    DisposableEffect(flushRegistry, flushKey) {
        flushRegistry?.register(flushKey) { check(latestFlush()) }
        onDispose { flushRegistry?.unregister(flushKey) }
    }

    EditorSheetContainer(
        topInsetPadding = 64.dp,
        initialHeightDp = 580.dp,
        surfaceModifier = Modifier.imePadding(),
        onAutoSaveAndClose = { controller ->
            if (!controller.isClosing && flushPendingDraft()) {
                controller.closeWithAnimation(onDismiss)
            }
        },
        headerContent = { controller ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when {
                        draft.id.isEmpty() && rootTheme -> "新建主题"
                        draft.id.isEmpty() && isSubTheme -> "新建子主题"
                        draft.id.isEmpty() -> "新建规划"
                        rootTheme -> "编辑主题"
                        isSubTheme -> "编辑子主题"
                        else -> "编辑规划"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        savedOrCancelled = true
                        controller.closeWithAnimation(onDismiss)
                    },
                ) {
                    Text("取消", color = colors.onSurfaceVariant)
                }
                if (onRequestDelete != null) {
                    TextButton(
                        onClick = {
                            savedOrCancelled = true
                            controller.closeWithAnimation(onRequestDelete)
                        },
                    ) {
                        Text("删除", color = colors.error)
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
        },
        bodyContent = { _ ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = {
                        Text(
                            when {
                                rootTheme -> "主题名称"
                                isSubTheme -> "子主题名称"
                                else -> "规划标题"
                            },
                        )
                    },
                    placeholder = {
                        Text(
                            when {
                                rootTheme -> "例如：学习、工作、健康"
                                isSubTheme -> "例如：后端架构、体能恢复"
                                else -> "写下阶段目标或关键步骤…"
                            },
                        )
                    },
                    singleLine = true,
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（可选）") },
                    minLines = 2,
                    maxLines = 4,
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("框颜色", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!rootTheme) {
                            val inheritSelected = color.isBlank()
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (inheritSelected) colors.primaryContainer else studio.surfaceSubtle,
                                border = BorderStroke(if (inheritSelected) 1.5.dp else 0.5.dp, if (inheritSelected) colors.primary else colors.outlineVariant),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        TodoHaptics.tick(view)
                                        color = ""
                                    },
                            ) {
                                Text(
                                    text = "默认",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (inheritSelected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                        HABIT_COLOR_KEYS.forEach { key ->
                            val swatch = habitAccentColor(key, studio.isDark, studio.terracotta)
                            val selected = color == key
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(swatch)
                                    .then(
                                        if (selected) Modifier.border(2.dp, colors.onSurface, CircleShape)
                                        else Modifier,
                                    )
                                    .clickable {
                                        TodoHaptics.tick(view)
                                        color = key
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = contrastForegroundOn(swatch),
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                if (container && initial.id.isEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PERIOD_STAGES.forEach { option ->
                            val selected = creationStage == option.key
                            FilterChip(selected = selected, onClick = { creationStage = option.key },
                                label = { Text(option.label) }, colors = chipColors,
                                border = warmStudioFilterChipBorder(selected))
                        }
                    }
                }
                Text("上级主题 · ${destination.label}",
                    style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                PlanThemePicker(choices, parentId, if (container) "顶层主题" else "自由规划") { parentId = it }
                if (!validPosition) Text("此处无法保留原有可见范围或路径，请选其他主题或顶层", color = colors.error,
                    style = MaterialTheme.typography.labelMedium)

                // Period and milestones belong to individual plans.
                if (!container) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("所属时期", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val unmountedSelected = stage == null
                            FilterChip(
                                selected = unmountedSelected,
                                onClick = { stage = null },
                                label = { Text("未挂树") },
                                colors = chipColors,
                                border = warmStudioFilterChipBorder(unmountedSelected),
                            )
                            PERIOD_STAGES.forEach { st ->
                                val sel = period(stage) == st.key
                                FilterChip(
                                    selected = sel,
                                    onClick = { if (!sel) stage = st.key },
                                    label = { Text(st.label) },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(sel),
                                )
                            }
                        }
                    }

                    if (LocalAutoPointsEnabled.current) PointsField(points, { points = it })

                    // Milestones editor card
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = studio.surfaceSubtle,
                        contentColor = colors.onSurface,
                        border = BorderStroke(0.5.dp, colors.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "里程碑",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                if (milestones.isNotEmpty()) {
                                    Text(
                                        text = "${milestones.count { it.done }}/${milestones.size}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = studio.success,
                                    )
                                }
                            }

                            milestones.forEach { ms ->
                                key(ms.id) {
                                    val (msBoxTop, msTextTop) = firstLineOpticalOffsets(MaterialTheme.typography.bodySmall.lineHeight, 36.dp, minTextTopPadding = 6.dp)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        SubtaskCheckbox(
                                            checked = ms.done,
                                            onToggle = {
                                                milestones = milestones.map {
                                                    if (it.id == ms.id) it.copy(done = !it.done) else it
                                                }
                                            },
                                            modifier = Modifier.padding(top = msBoxTop),
                                        )
                                        CompletionTitle(
                                            text = ms.title,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (ms.done) colors.onSurfaceVariant.copy(alpha = 0.6f) else colors.onSurface,
                                            done = ms.done,
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(top = msTextTop, bottom = msTextTop),
                                        )
                                        IconButton(
                                            onClick = { milestones = milestones.filterNot { it.id == ms.id } },
                                            modifier = Modifier.size(28.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.Close,
                                                contentDescription = "删除里程碑",
                                                tint = colors.onSurfaceVariant,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = newMilestoneTitle,
                                    onValueChange = { newMilestoneTitle = it },
                                    placeholder = { Text("添加里程碑…") },
                                    singleLine = true,
                                    colors = warmStudioTextFieldColors(),
                                    shape = RoundedCornerShape(10.dp),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { collectMilestonesWithDraft() }),
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    enabled = newMilestoneTitle.isNotBlank(),
                                    onClick = {
                                        TodoHaptics.tick(view)
                                        collectMilestonesWithDraft()
                                    },
                                ) {
                                    Text("添加")
                                }
                            }
                        }
                    }
                }
            }
        },
        footerContent = { controller ->
            Button(
                enabled = canSave && !controller.isClosing,
                onClick = {
                    val finalMilestones = collectMilestonesWithDraft()
                    val pts = parsePointsInput(points) ?: return@Button
                    if (submit(buildResult(finalMilestones, pts))) {
                        TodoHaptics.confirm(view)
                        controller.closeWithAnimation(onDismiss)
                    }
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Text(if (draft.id.isEmpty()) "添加" else "保存", fontWeight = FontWeight.SemiBold)
            }
        },
    )
}
