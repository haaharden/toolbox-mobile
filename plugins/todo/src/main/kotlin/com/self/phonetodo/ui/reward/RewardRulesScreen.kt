package com.self.phonetodo.ui.reward

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.self.phonetodo.model.Category
import com.self.phonetodo.model.ExerciseTier
import com.self.phonetodo.model.FitnessExerciseType
import com.self.phonetodo.model.FitnessGoalSettings
import com.self.phonetodo.model.Habit
import com.self.phonetodo.model.MealRewardSettings
import com.self.phonetodo.model.PhoneUsageMetric
import com.self.phonetodo.model.PointsRules
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PlanMatchScope
import com.self.phonetodo.model.RewardRule
import com.self.phonetodo.model.RewardTriggerKind
import com.self.phonetodo.model.TodoMatchScope
import com.self.phonetodo.ui.components.EditorSheetContainer
import com.self.phonetodo.ui.components.EditorSheetController
import com.self.phonetodo.ui.components.LocalEditorDraftFlushRegistry
import com.self.phonetodo.ui.components.PointsField
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.components.parsePointsInput
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.theme.warmStudioFilterChipBorder
import com.self.phonetodo.ui.theme.warmStudioFilterChipColors
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RewardRulesScreen(
    rules: List<RewardRule>,
    categories: List<Category>,
    plans: List<Plan>,
    habits: List<Habit>,
    mealReward: MealRewardSettings = MealRewardSettings(),
    fitnessGoal: FitnessGoalSettings = FitnessGoalSettings(),
    pointsRules: PointsRules = PointsRules(),
    focusUnlockGoal: Boolean = false,
    onSetAutoPointsEnabled: (Boolean) -> Unit,
    onSaveUnifiedRules: (
        exercise: UnifiedExerciseRulesUpdate?,
        meal: Pair<Boolean, Int>?,
        pointsRules: PointsRules?,
    ) -> Unit = { _, _, _ -> },
    onSaveUsageTiers: (upserts: List<Pair<RewardRule?, RewardRule>>, deleteIds: List<String>) -> Unit = { _, _ -> },
    initialCreateKind: RewardTriggerKind? = null,
    onInitialCreateConsumed: () -> Unit = {},
    onSaveRule: (initial: RewardRule?, draft: RewardRule, autoSaved: Boolean) -> Unit,
    onToggleRuleEnabled: (String, Boolean) -> Unit,
    onDeleteRule: (String) -> Unit,
    onBack: () -> Unit,
) {
    var showEditor by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<RewardRule?>(null) }
    var defaultNewKind by remember { mutableStateOf(RewardTriggerKind.MANUAL_ACTION) }

    LaunchedEffect(initialCreateKind) {
        if (initialCreateKind != null) {
            editingRule = null
            defaultNewKind = initialCreateKind
            showEditor = true
            onInitialCreateConsumed()
        }
    }

    val categoryNames = remember(categories) { categories.associate { it.id to it.name } }
    val planNames = remember(plans) { plans.associate { it.id to it.title } }
    val habitNames = remember(habits) { habits.associate { it.id to it.name } }

    val autoEnabled = pointsRules.autoSince > 0L
    val sections = remember(rules, autoEnabled) {
        val otherUsage = rules.filter {
            it.triggerKind == RewardTriggerKind.PHONE_USAGE && it.usageMetric == PhoneUsageMetric.BOTH_UNDER
        }
        buildList {
            add("快捷动作（手动一键）" to rules.filter { it.triggerKind == RewardTriggerKind.MANUAL_ACTION })
            if (autoEnabled && otherUsage.isNotEmpty()) {
                add("其他手机克制规则" to otherUsage)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                    title = { Text("积分规则", fontWeight = FontWeight.SemiBold) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        TextButton(
                            onClick = {
                                editingRule = null
                                defaultNewKind = RewardTriggerKind.MANUAL_ACTION
                                showEditor = true
                            },
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("新建规则")
                        }
                    },
                )
            },
        ) { innerPadding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
            item(key = "auto_points") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("自动加减分", style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (autoEnabled) "待办、习惯、专注和打卡等会按规则计分。"
                                else "仅手动记分。保留已有规则、余额和明细。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = autoEnabled, onCheckedChange = onSetAutoPointsEnabled)
                    }
                }
            }
            if (autoEnabled) {
                item(key = "auto_points_rules") {
                    UnifiedPointsRulesCard(
                        mealReward = mealReward,
                        fitnessGoal = fitnessGoal,
                        pointsRules = pointsRules,
                        rules = rules,
                        focusUnlockGoal = focusUnlockGoal,
                        onSave = onSaveUnifiedRules,
                        onSaveUsageTiers = onSaveUsageTiers,
                    )
                }
            }
            sections.forEach { (title, list) ->
                item(key = "sec_$title") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (list.isEmpty()) {
                                Text(
                                    text = "暂无此类规则",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(14.dp),
                                )
                            } else {
                                Column {
                                    list.forEachIndexed { idx, rule ->
                                        if (idx > 0) {
                                            HorizontalDivider(
                                                thickness = 0.5.dp,
                                                color = MaterialTheme.colorScheme.outlineVariant,
                                                modifier = Modifier.padding(horizontal = 14.dp),
                                            )
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    editingRule = rule
                                                    showEditor = true
                                                }
                                                .padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    Text(
                                                        text = rule.name,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    val badgeColor = if (rule.points > 0) MaterialTheme.studioColors.success else MaterialTheme.studioColors.danger
                                                    Surface(
                                                        shape = RoundedCornerShape(6.dp),
                                                        color = badgeColor.copy(alpha = if (MaterialTheme.studioColors.isDark) 0.18f else 0.12f),
                                                    ) {
                                                        Text(
                                                            text = if (rule.points > 0) "+${rule.points}" else rule.points.toString(),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.Bold,
                                                            color = badgeColor,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                                        )
                                                    }
                                                }
                                                Spacer(Modifier.height(2.dp))
                                                Text(
                                                    text = describeRule(rule, categoryNames, planNames, habitNames),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            Switch(
                                                checked = rule.enabled,
                                                onCheckedChange = { onToggleRuleEnabled(rule.id, it) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(20.dp)) }
        }
    }

        if (showEditor) {
            RewardRuleEditorSheet(
                editing = editingRule,
                defaultKind = defaultNewKind,
                autoEnabled = autoEnabled,
                categories = categories,
                plans = plans,
                habits = habits,
                onDismiss = { showEditor = false },
                onSave = onSaveRule,
                onDelete = editingRule?.let { target ->
                    {
                        onDeleteRule(target.id)
                        showEditor = false
                    }
                },
            )
        }
    }
}

private fun describeRule(
    rule: RewardRule,
    categoryNames: Map<String, String>,
    planNames: Map<String, String>,
    habitNames: Map<String, String>,
): String {
    val parts = mutableListOf<String>()
    when (rule.triggerKind) {
        RewardTriggerKind.MANUAL_ACTION -> parts += if (rule.points > 0) "手动一键加分" else "手动一键扣分"
        RewardTriggerKind.TODO_COMPLETE -> {
            parts += when (rule.todoScope) {
                TodoMatchScope.ANY -> "任意待办"
                TodoMatchScope.TOP_LEVEL_ONLY -> "仅主待办"
                TodoMatchScope.SUBTASK_ONLY -> "仅子任务"
                TodoMatchScope.PINNED_ONLY -> "仅置顶待办"
            }
            rule.categoryId?.let { cid -> categoryNames[cid]?.let { parts += "分类：$it" } }
            rule.planId?.let { pid -> planNames[pid]?.let { parts += "规划：$it" } }
            if (rule.keyword.isNotBlank()) parts += "关键词：${rule.keyword}"
        }
        RewardTriggerKind.HABIT_CHECKIN -> {
            val hName = rule.habitId?.let { habitNames[it] }
            parts += if (hName != null) "习惯：$hName" else "任意习惯打卡"
        }
        RewardTriggerKind.PLAN_COMPLETE -> {
            parts += when (rule.planScope) {
                PlanMatchScope.ANY -> "任意规划"
                PlanMatchScope.TOP_LEVEL_ONLY -> "仅主规划"
                PlanMatchScope.SUBPLAN_ONLY -> "仅子规划"
            }
            if (rule.keyword.isNotBlank()) parts += "关键词：${rule.keyword}"
        }
        RewardTriggerKind.PHONE_USAGE -> {
            parts += when (rule.usageMetric) {
                PhoneUsageMetric.UNLOCKS_UNDER -> "全天解锁 ≤ ${rule.maxUnlocks} 次"
                PhoneUsageMetric.SCREEN_MINUTES_UNDER -> "屏幕时长 ≤ ${formatMinutes(rule.maxScreenMinutes)}"
                PhoneUsageMetric.BOTH_UNDER -> "解锁 ≤ ${rule.maxUnlocks} 次且屏幕 ≤ ${formatMinutes(rule.maxScreenMinutes)}"
            }
            if (rule.tierGroup) parts += "同指标取最高档"
        }
    }
    return parts.joinToString(" · ")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RewardRuleEditorSheet(
    editing: RewardRule?,
    defaultKind: RewardTriggerKind,
    autoEnabled: Boolean,
    categories: List<Category>,
    plans: List<Plan>,
    habits: List<Habit>,
    onDismiss: () -> Unit,
    onSave: (initial: RewardRule?, draft: RewardRule, autoSaved: Boolean) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val view = LocalView.current
    val initial = remember(editing?.id, defaultKind) { editing }
    val chipColors = warmStudioFilterChipColors()
    var kind by remember(editing?.id, defaultKind) { mutableStateOf(editing?.triggerKind ?: defaultKind) }
    var name by remember(editing?.id) { mutableStateOf(editing?.name.orEmpty()) }
    var pointsText by remember(editing?.id) { mutableStateOf((editing?.points ?: 15).toString()) }
    var dailyLimitText by remember(editing?.id) { mutableStateOf(editing?.dailyLimit?.toString().orEmpty()) }
    var iconKey by remember(editing?.id) { mutableStateOf(editing?.iconKey ?: "bolt") }

    // Todo filters
    var todoScope by remember(editing?.id) { mutableStateOf(editing?.todoScope ?: TodoMatchScope.TOP_LEVEL_ONLY) }
    var categoryId by remember(editing?.id) { mutableStateOf(editing?.categoryId) }
    var planId by remember(editing?.id) { mutableStateOf(editing?.planId) }
    var keyword by remember(editing?.id) { mutableStateOf(editing?.keyword.orEmpty()) }

    // Habit / Plan filters
    var habitId by remember(editing?.id) { mutableStateOf(editing?.habitId) }
    var planScope by remember(editing?.id) { mutableStateOf(editing?.planScope ?: PlanMatchScope.ANY) }

    // Usage filters
    var usageMetric by remember(editing?.id) { mutableStateOf(editing?.usageMetric ?: PhoneUsageMetric.UNLOCKS_UNDER) }
    var maxUnlocksText by remember(editing?.id) { mutableStateOf((editing?.maxUnlocks ?: 25).toString()) }
    var maxScreenText by remember(editing?.id) { mutableStateOf((editing?.maxScreenMinutes ?: 120).toString()) }
    var tierGroup by remember(editing?.id) { mutableStateOf(editing?.tierGroup ?: true) }
    var draftResolved by remember(editing?.id, defaultKind) { mutableStateOf(false) }

    fun buildRuleOrNull(): RewardRule? {
        val trimmedName = name.trim()
        val parsedPoints = parsePointsInput(pointsText, allowNegative = kind != RewardTriggerKind.PHONE_USAGE) ?: 0
        if (trimmedName.isEmpty() || parsedPoints == 0) return null
        if (kind == RewardTriggerKind.PHONE_USAGE && parsedPoints <= 0) return null
        val base = initial ?: RewardRule(
            id = "",
            name = trimmedName,
            points = parsedPoints,
            triggerKind = kind,
        )
        return base.copy(
            name = trimmedName,
            points = parsedPoints,
            triggerKind = kind,
            dailyLimit = if (kind == RewardTriggerKind.PHONE_USAGE && kind != initial?.triggerKind) null else dailyLimitText.toIntOrNull(),
            iconKey = iconKey,
            todoScope = todoScope,
            categoryId = categoryId,
            planId = planId,
            keyword = keyword.trim(),
            habitId = habitId,
            planScope = planScope,
            usageMetric = usageMetric,
            maxUnlocks = (maxUnlocksText.toIntOrNull() ?: 25).coerceAtLeast(1),
            maxScreenMinutes = (maxScreenText.toIntOrNull() ?: 120).coerceAtLeast(5),
            tierGroup = tierGroup,
        )
    }

    fun hasChanges(): Boolean {
        val current = initial ?: return name.trim().isNotEmpty()
        return kind != current.triggerKind ||
            name.trim() != current.name.trim() ||
            (pointsText.toIntOrNull() ?: 0) != current.points ||
            dailyLimitText.toIntOrNull() != current.dailyLimit ||
            iconKey != current.iconKey ||
            todoScope != current.todoScope ||
            categoryId != current.categoryId ||
            planId != current.planId ||
            keyword.trim() != current.keyword.trim() ||
            habitId != current.habitId ||
            planScope != current.planScope ||
            usageMetric != current.usageMetric ||
            (maxUnlocksText.toIntOrNull() ?: 25).coerceAtLeast(1) != current.maxUnlocks ||
            (maxScreenText.toIntOrNull() ?: 120).coerceAtLeast(5) != current.maxScreenMinutes ||
            tierGroup != current.tierGroup
    }

    fun flushPendingDraft() {
        if (draftResolved) return
        val built = buildRuleOrNull()
        if (built != null && (initial == null || hasChanges())) {
            onSave(initial, built, true)
        }
        draftResolved = true
    }

    fun autoSaveAndClose(controller: EditorSheetController) {
        if (controller.isClosing) return
        flushPendingDraft()
        controller.closeWithAnimation(onDismiss)
    }

    val flushRegistry = LocalEditorDraftFlushRegistry.current
    val flushKey = remember(editing?.id, defaultKind) { Any() }
    val latestFlush by rememberUpdatedState(::flushPendingDraft)
    DisposableEffect(flushRegistry, flushKey) {
        flushRegistry?.register(flushKey) { latestFlush() }
        onDispose { flushRegistry?.unregister(flushKey) }
    }

    EditorSheetContainer(
        topInsetPadding = 56.dp,
        initialHeightDp = 620.dp,
        surfaceModifier = Modifier.imePadding(),
        onAutoSaveAndClose = { controller -> autoSaveAndClose(controller) },
        headerContent = { controller ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (editing == null) "新建积分规则" else "编辑积分规则",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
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
                            TodoHaptics.tap(view)
                            controller.closeWithAnimation(onDelete)
                        },
                    ) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
        },
        bodyContent = { _ ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Trigger kind picker
                if (autoEnabled) FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(
                        RewardTriggerKind.MANUAL_ACTION to "快捷动作",
                        RewardTriggerKind.PHONE_USAGE to "手机克制",
                    ).forEach { (k, label) ->
                        val selected = kind == k
                        FilterChip(
                            selected = selected,
                            onClick = { kind = k },
                            label = { Text(label) },
                            colors = chipColors,
                            border = warmStudioFilterChipBorder(selected),
                        )
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("规则名称") },
                    placeholder = {
                        Text(
                            when (kind) {
                                RewardTriggerKind.MANUAL_ACTION -> "例如：背 30 个单词"
                                RewardTriggerKind.TODO_COMPLETE -> "例如：完成英语学习待办"
                                RewardTriggerKind.HABIT_CHECKIN -> "例如：早起喝水打卡"
                                RewardTriggerKind.PLAN_COMPLETE -> "例如：完成阶段规划"
                                RewardTriggerKind.PHONE_USAGE -> "例如：全天解锁 ≤ 20 次"
                            },
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val isPhoneUsage = kind == RewardTriggerKind.PHONE_USAGE
                    PointsField(
                        value = pointsText,
                        onChange = { pointsText = it },
                        label = if (isPhoneUsage) "奖励积分（正整数）" else "积分（可填负数）",
                        allowNegative = !isPhoneUsage,
                        modifier = Modifier.weight(1f),
                    )
                }

                // Quick point presets (FlowRow prevents horizontal clipping on narrow widths)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(5, 10, 15, 20, 30, 50).forEach { preset ->
                        val selected = pointsText.toIntOrNull() == preset
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(
                                width = 0.5.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outlineVariant,
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    TodoHaptics.tick(view)
                                    pointsText = preset.toString()
                                },
                        ) {
                            Text(
                                text = "+$preset",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                // Context-specific dynamic rule controls
                when (kind) {
                    RewardTriggerKind.MANUAL_ACTION -> {
                        Text("按钮图标", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            listOf(
                                "study" to "学习",
                                "bolt" to "启动",
                                "fitness" to "运动",
                                "phone" to "放下手机",
                                "star" to "专注",
                                "spark" to "通用",
                            ).forEach { (k, label) ->
                                val selected = iconKey == k
                                FilterChip(
                                    selected = selected,
                                    onClick = { iconKey = k },
                                    label = { Text(label) },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(selected),
                                )
                            }
                        }
                    }

                    RewardTriggerKind.TODO_COMPLETE -> {
                        Text("适用待办范围", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            listOf(
                                TodoMatchScope.ANY to "任意待办",
                                TodoMatchScope.TOP_LEVEL_ONLY to "仅主待办",
                                TodoMatchScope.PINNED_ONLY to "仅置顶",
                                TodoMatchScope.SUBTASK_ONLY to "仅子任务",
                            ).forEach { (sc, label) ->
                                val selected = todoScope == sc
                                FilterChip(
                                    selected = selected,
                                    onClick = { todoScope = sc },
                                    label = { Text(label) },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(selected),
                                )
                            }
                        }

                        if (categories.isNotEmpty()) {
                            Text("限定分类（可选）", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                val noneSelected = categoryId == null
                                FilterChip(
                                    selected = noneSelected,
                                    onClick = { categoryId = null },
                                    label = { Text("不限分类") },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(noneSelected),
                                )
                                categories.forEach { cat ->
                                    val selected = categoryId == cat.id
                                    FilterChip(
                                        selected = selected,
                                        onClick = { categoryId = cat.id },
                                        label = { Text(cat.name) },
                                        colors = chipColors,
                                        border = warmStudioFilterChipBorder(selected),
                                    )
                                }
                            }
                        }

                        val topPlans = remember(plans) { plans.filter { it.parentId == null && !it.isCompleted() } }
                        if (topPlans.isNotEmpty()) {
                            Text("限定关联规划（可选）", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                val noneSelected = planId == null
                                FilterChip(
                                    selected = noneSelected,
                                    onClick = { planId = null },
                                    label = { Text("不限规划") },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(noneSelected),
                                )
                                topPlans.forEach { p ->
                                    val selected = planId == p.id
                                    FilterChip(
                                        selected = selected,
                                        onClick = { planId = p.id },
                                        label = { Text(p.title.take(12)) },
                                        colors = chipColors,
                                        border = warmStudioFilterChipBorder(selected),
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = keyword,
                            onValueChange = { keyword = it },
                            label = { Text("标题关键词（可选，逗号分隔）") },
                            placeholder = { Text("例如：学习,阅读,背单词") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    RewardTriggerKind.HABIT_CHECKIN -> {
                        Text("限定习惯（可选）", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            val noneSelected = habitId == null
                            FilterChip(
                                selected = noneSelected,
                                onClick = { habitId = null },
                                label = { Text("任意习惯") },
                                colors = chipColors,
                                border = warmStudioFilterChipBorder(noneSelected),
                            )
                            habits.filter { !it.archived }.forEach { h ->
                                val selected = habitId == h.id
                                FilterChip(
                                    selected = selected,
                                    onClick = { habitId = h.id },
                                    label = { Text(h.name.take(12)) },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(selected),
                                )
                            }
                        }
                    }

                    RewardTriggerKind.PLAN_COMPLETE -> {
                        Text("适用规划范围", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            listOf(
                                PlanMatchScope.ANY to "任意规划",
                                PlanMatchScope.TOP_LEVEL_ONLY to "仅主规划",
                                PlanMatchScope.SUBPLAN_ONLY to "仅子规划",
                            ).forEach { (sc, label) ->
                                val selected = planScope == sc
                                FilterChip(
                                    selected = selected,
                                    onClick = { planScope = sc },
                                    label = { Text(label) },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(selected),
                                )
                            }
                        }
                        OutlinedTextField(
                            value = keyword,
                            onValueChange = { keyword = it },
                            label = { Text("规划标题关键词（可选）") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    RewardTriggerKind.PHONE_USAGE -> {
                        Text("克制指标", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            listOf(
                                PhoneUsageMetric.UNLOCKS_UNDER to "解锁次数上限",
                                PhoneUsageMetric.SCREEN_MINUTES_UNDER to "屏幕时长上限",
                                PhoneUsageMetric.BOTH_UNDER to "双重达标",
                            ).forEach { (m, label) ->
                                val selected = usageMetric == m
                                FilterChip(
                                    selected = selected,
                                    onClick = { usageMetric = m },
                                    label = { Text(label) },
                                    colors = chipColors,
                                    border = warmStudioFilterChipBorder(selected),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (usageMetric != PhoneUsageMetric.SCREEN_MINUTES_UNDER) {
                                OutlinedTextField(
                                    value = maxUnlocksText,
                                    onValueChange = { s -> maxUnlocksText = s.filter { it.isDigit() }.take(3) },
                                    label = { Text("解锁 ≤ (次)") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (usageMetric != PhoneUsageMetric.UNLOCKS_UNDER) {
                                OutlinedTextField(
                                    value = maxScreenText,
                                    onValueChange = { s -> maxScreenText = s.filter { it.isDigit() }.take(4) },
                                    label = { Text("总时长 ≤ (分钟)") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("同指标阶梯只取最高档", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    "同时满足多档时只发最高档",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = tierGroup, onCheckedChange = { tierGroup = it })
                        }
                    }
                }
            }
        },
        footerContent = { controller ->
            val parsedPoints = parsePointsInput(pointsText, allowNegative = kind != RewardTriggerKind.PHONE_USAGE) ?: 0
            val pointsValid = if (kind == RewardTriggerKind.PHONE_USAGE) parsedPoints > 0 else parsedPoints != 0
            Button(
                enabled = name.isNotBlank() && pointsValid && !controller.isClosing,
                onClick = {
                    val built = buildRuleOrNull() ?: return@Button
                    draftResolved = true
                    TodoHaptics.confirm(view)
                    if (initial == null || hasChanges()) onSave(initial, built, false)
                    controller.closeWithAnimation(onDismiss)
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Text("保存规则", fontWeight = FontWeight.SemiBold)
            }
        },
    )
}
