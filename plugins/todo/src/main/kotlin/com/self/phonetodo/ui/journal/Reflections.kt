package com.self.phonetodo.ui.journal

import com.self.phonetodo.ui.components.AddGlyph
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Unarchive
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.self.phonetodo.coordinators.ReflectionActions
import com.self.phonetodo.domain.AlarmDelivery
import com.self.phonetodo.domain.DailyCheckinDraftOverride
import com.self.phonetodo.domain.effectiveReflectionReminderTime
import com.self.phonetodo.domain.isReflectionCompleted
import com.self.phonetodo.domain.JournalEngine
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.editedField
import com.self.phonetodo.model.JournalData
import com.self.phonetodo.model.JournalEntry
import com.self.phonetodo.model.ReflectionTopic
import com.self.phonetodo.model.PointsRules
import com.self.phonetodo.ui.components.TodoPageLayout
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors
import kotlinx.coroutines.delay
import java.util.UUID

/** Keep growing fields above the keyboard without scrolling on a repository acknowledgement. */
@Composable
private fun Modifier.keepEditorVisible(): Modifier {
    val requester = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    var height by remember { mutableStateOf(0) }
    val ime = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(focused, height, ime) {
        if (focused && ime > 0) {
            androidx.compose.runtime.withFrameNanos { }
            requester.bringIntoView()
        }
    }
    return this.bringIntoViewRequester(requester)
        .onFocusChanged { focused = it.isFocused }.onSizeChanged { height = it.height }
}

@Composable
internal fun ReflectionInput(
    topic: ReflectionTopic,
    day: String,
    entry: JournalEntry?,
    drafts: MutableMap<String, String> = remember { androidx.compose.runtime.mutableStateMapOf() },
    readOnly: Boolean = false,
    reflectionPoints: Int? = null,
    save: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val saved = entry?.content.orEmpty()
    val draftKey = "$day:${topic.id}"
    val subTopics = remember(topic.prompt) { JournalEngine.parseReflectionSubTopics(topic.prompt) }
    var draft by remember(draftKey) {
        mutableStateOf(drafts[draftKey] ?: saved)
    }
    var structured by remember(draftKey, subTopics) {
        mutableStateOf(
            if (subTopics.isNotEmpty()) JournalEngine.parseStructuredReflection(drafts[draftKey] ?: saved, subTopics)
            else JournalEngine.StructuredReflection(emptyMap(), emptyList(), ""),
        )
    }

    LaunchedEffect(saved, draftKey, subTopics) {
        if (draftKey !in drafts && saved != draft) {
            draft = saved
            if (subTopics.isNotEmpty()) {
                structured = JournalEngine.parseStructuredReflection(saved, subTopics)
            }
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latestSave by rememberUpdatedState(save)
    var failed by remember(draftKey) { mutableStateOf(false) }
    var showFreeText by remember(draftKey) { mutableStateOf(structured.freeText.isNotBlank()) }
    fun flush(value: String? = drafts[draftKey]) {
        if (!readOnly) failed = !flushReflectionDraft(drafts, draftKey, value, latestSave)
    }
    DisposableEffect(draftKey, readOnly, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) flush() }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            flush()
        }
    }
    // Only user input schedules writes. A remote update must never schedule a stale write back.
    val pending = drafts[draftKey]
    LaunchedEffect(draftKey, pending, readOnly) {
        if (!readOnly && pending != null) {
            delay(900L)
            if (drafts[draftKey] == pending) flush(pending)
        } else if (pending == null) {
            failed = false
        }
    }
    LaunchedEffect(structured.freeText.isNotBlank()) {
        if (structured.freeText.isNotBlank()) showFreeText = true
    }

    val allSubSections = remember(subTopics, structured.extraOrder) { subTopics + structured.extraOrder }
    val filledSubCount = remember(allSubSections, structured.sections) {
        allSubSections.count { !structured.sections[it].isNullOrBlank() }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(
            width = 0.5.dp,
            color = if (failed) colors.error else colors.outlineVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = topic.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                if (subTopics.isNotEmpty()) {
                    Text(
                        text = "$filledSubCount/${allSubSections.size}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = if (filledSubCount == allSubSections.size && allSubSections.isNotEmpty()) studio.success else colors.onSurfaceVariant,
                    )
                }

                val configuredPoints = reflectionPoints ?: topic.points
                if (configuredPoints != 0 && !failed) {
                    Text(
                        text = (if (configuredPoints > 0) "+" else "") + "$configuredPoints 分",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (configuredPoints > 0) studio.success else studio.danger,
                        maxLines = 1,
                    )
                }
                if (!readOnly) {
                    androidx.compose.material3.TextButton(
                        onClick = { flush() },
                        modifier = Modifier.width(if (failed) 104.dp else 56.dp).height(40.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                    ) {
                        Text(
                            if (failed) "未保存 · 重试" else "保存",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (failed) colors.error else colors.primary,
                            maxLines = 1,
                        )
                    }
                }
            }

            if (subTopics.isEmpty()) {
                val inlinePrompt = remember(topic.prompt) { JournalEngine.formatPromptInline(topic.prompt) }
                if (inlinePrompt.isNotEmpty()) {
                    Text(
                        text = inlinePrompt,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }

                OutlinedTextField(
                    value = draft,
                    onValueChange = { next ->
                        draft = next
                        if (next == saved) drafts.remove(draftKey) else drafts[draftKey] = next
                    },
                    readOnly = readOnly,
                    placeholder = { Text("写下今天的思考与复盘…") },
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().keepEditorVisible(),
                    minLines = 2,
                    maxLines = 6,
                )
            } else {
                fun commitStructured(next: JournalEngine.StructuredReflection) {
                    structured = next
                    val serialized = JournalEngine.serializeStructuredReflection(
                        subTopics = subTopics,
                        extraOrder = next.extraOrder,
                        sections = next.sections,
                        freeText = next.freeText,
                    )
                    draft = serialized
                    if (serialized == saved) drafts.remove(draftKey) else drafts[draftKey] = serialized
                }

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (showFreeText) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "原有记录（未分栏）",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = structured.freeText,
                                onValueChange = { nextFree ->
                                    commitStructured(structured.copy(freeText = nextFree))
                                },
                                readOnly = readOnly,
                                placeholder = { Text("历史未分栏记录…") },
                                colors = warmStudioTextFieldColors(),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth().keepEditorVisible(),
                                minLines = 1,
                                maxLines = 4,
                            )
                        }
                        if (allSubSections.isNotEmpty()) {
                            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
                        }
                    }

                    allSubSections.forEachIndexed { idx, heading ->
                        if (idx > 0) {
                            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
                        }
                        val sectionValue = structured.sections[heading].orEmpty()
                        val filled = sectionValue.isNotBlank()
                        val isLegacySection = heading !in subTopics
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(if (filled) studio.success else colors.outlineVariant),
                                )
                                Text(
                                    text = heading,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                if (isLegacySection) {
                                    Text(
                                        text = "历史子主题",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = sectionValue,
                                onValueChange = { nextVal ->
                                    val nextMap = structured.sections.toMutableMap().apply { put(heading, nextVal) }
                                    commitStructured(structured.copy(sections = nextMap))
                                },
                                readOnly = readOnly,
                                placeholder = { Text("写下关于「$heading」的复盘…") },
                                colors = warmStudioTextFieldColors(),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth().keepEditorVisible(),
                                minLines = 1,
                                maxLines = 5,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReflectionsScreen(
    actions: ReflectionActions,
    todayKey: String,
    requestedDay: String?,
    onDayConsumed: () -> Unit,
    schedule: AlarmDelivery?,
    retrySchedule: () -> Unit,
    testReminder: () -> Unit,
    bottomPadding: Dp = 108.dp,
    drafts: MutableMap<String, String> = remember { androidx.compose.runtime.mutableStateMapOf() },
    checkinDrafts: MutableMap<String, CheckinDraft> = remember { androidx.compose.runtime.mutableStateMapOf() },
    focusSummary: @Composable (String) -> Unit = {},
    setTime: (String?) -> Unit,
    onSaveDailyCheckin: (day: String, breathSeverity: Int?, aerobicMinutes: Int?, anaerobicMinutes: Int?, exerciseItems: String, strengthDone: Boolean?, markCompleted: Boolean) -> Unit = { day, breath, aerobic, anaerobic, items, strength, markCompleted ->
        actions.saveDailyCheckinWithExercise(day, breath, aerobic, anaerobic, items, strength, markCompleted)
    },
    onSnoozeReminder: () -> Unit = {},
    thoughtProgressedToday: Boolean = false,
    thoughtProgressSummary: String = "推进思考栏内容",
    onOpenThoughts: (() -> Unit)? = null,
) {
    val data by actions.data.collectAsState()
    val rewardState by actions.rewards.collectAsState()
    val dailyThoughtEntry = data.activeEntries().firstOrNull { it.id == "daily-thought:$todayKey" }
    ReflectionsScreenContent(
        data = data,
        fitnessGoal = rewardState.fitnessGoal,
        pointsRules = rewardState.pointsRules,
        dailyThoughtAnswer = dailyThoughtEntry?.content,
        thoughtProgressedToday = thoughtProgressedToday,
        thoughtProgressSummary = if (thoughtProgressedToday) thoughtProgressSummary else dailyThoughtEntry?.title.orEmpty().ifBlank { "推进思考栏内容" },
        onOpenThoughts = onOpenThoughts,
        onSaveDailyThought = { answer ->
            actions.saveDailyThought(
                day = todayKey,
                question = if (thoughtProgressedToday) thoughtProgressSummary else dailyThoughtEntry?.title.orEmpty().ifBlank { "推进思考栏内容" },
                answer = answer,
            )
        },
        onSaveFitnessGoal = { type, aero, strength, rewardEnabled, rewardPoints ->
            actions.saveFitnessGoalSettings(
                exerciseType = type,
                weeklyAerobicMinutes = aero,
                weeklyStrengthSessions = strength,
                weeklyRewardEnabled = rewardEnabled,
                weeklyRewardPoints = rewardPoints,
                todayKey = todayKey,
            )
        },
        todayKey = todayKey,
        requestedDay = requestedDay,
        onDayConsumed = onDayConsumed,
        schedule = schedule,
        retrySchedule = retrySchedule,
        testReminder = testReminder,
        bottomPadding = bottomPadding,
        drafts = drafts,
        checkinDrafts = checkinDrafts,
        setTime = setTime,
        focusSummary = focusSummary,
        onSaveReflection = { topicId, day, content ->
            check(actions.saveReflection(
                topicId = topicId,
                day = day,
                content = content,
                markDraftCheckin = day == todayKey,
            ))
        },
        onAddNote = actions::addNote,
        onSaveTomorrowPlan = { day, text -> actions.saveTomorrowPlan(day, text) },
        onSaveDailyCheckin = onSaveDailyCheckin,
        onSnoozeReminder = onSnoozeReminder,
        onAddTopic = { draft -> actions.saveTopic(draft) },
        onUpdateTopic = { initial, name, prompt, points ->
            actions.updateTopic(initial.id) { current ->
                current.copy(
                    name = editedField(initial.name, name.trim(), current.name),
                    prompt = editedField(initial.prompt, prompt.trim(), current.prompt),
                    points = editedField(initial.points, points, current.points),
                )
            }
        },
        onToggleArchiveTopic = { topic ->
            actions.updateTopic(topic.id) { current -> current.copy(archived = !topic.archived) }
        },
        onDeleteTopic = { topicId -> actions.deleteTopic(topicId) },
        onOrderTopics = { ids -> actions.orderTopics(ids) },
    )
}

@Composable
internal fun ReflectionsScreenContent(
    data: JournalData,
    todayKey: String,
    fitnessGoal: com.self.phonetodo.model.FitnessGoalSettings = com.self.phonetodo.model.FitnessGoalSettings(),
    pointsRules: PointsRules = PointsRules(),
    dailyThoughtAnswer: String? = null,
    thoughtProgressedToday: Boolean = false,
    thoughtProgressSummary: String = "推进思考栏内容",
    onOpenThoughts: (() -> Unit)? = null,
    onSaveDailyThought: (String) -> Unit = {},
    onSaveFitnessGoal: (
        exerciseType: com.self.phonetodo.model.FitnessExerciseType,
        weeklyAerobicMinutes: Int,
        weeklyStrengthSessions: Int,
        weeklyRewardEnabled: Boolean,
        weeklyRewardPoints: Int,
    ) -> Unit = { _, _, _, _, _ -> },
    initialDayKey: String = todayKey,
    requestedDay: String? = null,
    onDayConsumed: () -> Unit = {},
    schedule: AlarmDelivery? = null,
    retrySchedule: () -> Unit = {},
    testReminder: (() -> Unit)? = null,
    bottomPadding: Dp = 108.dp,
    drafts: MutableMap<String, String> = remember { androidx.compose.runtime.mutableStateMapOf() },
    checkinDrafts: MutableMap<String, CheckinDraft> = remember { androidx.compose.runtime.mutableStateMapOf() },
    focusSummary: @Composable (String) -> Unit = {},
    setTime: (String?) -> Unit,
    onSaveReflection: (topicId: String, day: String, content: String) -> Unit,
    onAddNote: (day: String, content: String) -> Unit = { _, _ -> },
    onSaveTomorrowPlan: (day: String, text: String) -> Unit = { _, _ -> },
    onSaveDailyCheckin: (day: String, breathSeverity: Int?, aerobicMinutes: Int?, anaerobicMinutes: Int?, exerciseItems: String, strengthDone: Boolean?, markCompleted: Boolean) -> Unit = { _, _, _, _, _, _, _ -> },
    onSnoozeReminder: () -> Unit = {},
    onAddTopic: (ReflectionTopic) -> Unit,
    onUpdateTopic: (initial: ReflectionTopic, name: String, prompt: String, points: Int) -> Unit,
    onToggleArchiveTopic: (ReflectionTopic) -> Unit,
    onDeleteTopic: (String) -> Unit,
    onOrderTopics: (List<String>) -> Unit,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val todayDate = remember(todayKey) { PlannerEngine.parseDayKey(todayKey) }

    val listState = rememberLazyListState()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var dayKey by rememberSaveable { mutableStateOf(initialDayKey) }
    var lastObservedToday by remember { mutableStateOf(todayKey) }
    var managing by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ReflectionTopic?>(null) }
    var pendingDeleteTopic by remember { mutableStateOf<ReflectionTopic?>(null) }
    var showFitnessGoalDialog by remember { mutableStateOf(false) }

    // Auto-follow midnight rollover when user was viewing today, and clamp future dates
    LaunchedEffect(todayKey) {
        if (dayKey == lastObservedToday || PlannerEngine.parseDayKey(dayKey).isAfter(todayDate)) {
            dayKey = todayKey
        }
        lastObservedToday = todayKey
    }
    LaunchedEffect(requestedDay) {
        if (requestedDay != null) {
            dayKey = requestedDay
            managing = false
            editing = null
            pendingDeleteTopic = null
            expanded = false
            listState.requestScrollToItem(0)
            onDayConsumed()
        }
    }

    val topics = remember(data) {
        data.reflectionTopics
            .filter { it.deletedAt == null }
            .sortedWith(
                compareBy(ReflectionTopic::order, ReflectionTopic::createdAt, ReflectionTopic::id),
            )
    }
    val weekKey = remember(dayKey) { PlannerEngine.weekKeyOfDay(dayKey) }
    val week = remember(data, topics, weekKey) {
        val days = PlannerEngine.daysOfWeek(weekKey)
        val entries = data.activeEntries().filter { it.dateKey in days }.groupBy { it.dateKey }
        val checkins = data.activeDailyCheckins().filter { it.dateKey in days }.associateBy { it.dateKey }
        days.associateWith { ReflectionDay(topics, entries[it].orEmpty(), checkins[it]) }
    }
    val editingDay = dayKey
    val selectedDay = week.getValue(editingDay)
    val visibleTopics = selectedDay.visibleTopics
    val records = if (expanded) selectedDay.history else selectedDay.records
    val isFutureDay = PlannerEngine.parseDayKey(dayKey).isAfter(todayDate)
    val isToday = editingDay == todayKey
    val savedCheckin = remember(data, editingDay) { data.activeDailyCheckin(editingDay) }
    val savedTomorrowPlan = remember(data, editingDay) {
        data.activeEntries()
            .filter { it.dateKey == editingDay && it.topicId == null && !it.id.startsWith("daily-thought:") && !it.id.startsWith("dot:") && it.tomorrowOneThing.isNotBlank() }
            .maxByOrNull { it.updatedAt }
    }
    var tomorrowPlanDraft by remember(editingDay) { mutableStateOf(savedTomorrowPlan?.tomorrowOneThing.orEmpty()) }
    LaunchedEffect(savedTomorrowPlan?.updatedAt, editingDay) {
        if (savedTomorrowPlan?.tomorrowOneThing != tomorrowPlanDraft) {
            tomorrowPlanDraft = savedTomorrowPlan?.tomorrowOneThing.orEmpty()
        }
    }
    val isDayCompleted = remember(data, editingDay) { isReflectionCompleted(data, editingDay) }
    val reminderEnabled = remember(data) { effectiveReflectionReminderTime(data) != null }

    // Unsubmitted check-in values stay with their date, even across tabs and a remote completion.
    val form = checkinDrafts[editingDay] ?: CheckinDraft(
        savedCheckin?.breathSeverity, savedCheckin?.aerobicMinutes,
        savedCheckin?.aerobicMinutes?.toString().orEmpty(), savedCheckin?.strengthDone,
        savedCheckin?.anaerobicMinutes, savedCheckin?.anaerobicMinutes?.toString().orEmpty(),
        savedCheckin?.exerciseItems.orEmpty(),
    )
    val (draftBreath, draftAerobic, draftAerobicText, draftStrength, draftAnaerobic, draftAnaerobicText, draftExerciseItems) = form
    var submitError by remember(editingDay) { mutableStateOf<String?>(null) }

    val hasCheckinChanges = draftBreath != savedCheckin?.breathSeverity ||
        draftAerobic != savedCheckin?.aerobicMinutes ||
        draftAnaerobic != savedCheckin?.anaerobicMinutes ||
        draftExerciseItems != savedCheckin?.exerciseItems.orEmpty() ||
        draftStrength != savedCheckin?.strengthDone

    val weeklyPreview = remember(data.dailyCheckins, editingDay, fitnessGoal, draftAerobic, draftAnaerobic, draftStrength, isFutureDay) {
        JournalEngine.weeklyExerciseProgress(
            checkins = data.dailyCheckins,
            referenceDayKey = editingDay,
            goal = fitnessGoal,
            draftOverride = if (isFutureDay) null else DailyCheckinDraftOverride(
                dateKey = editingDay,
                aerobicMinutes = draftAerobic,
                strengthDone = draftStrength,
                anaerobicMinutes = draftAnaerobic,
            ),
        )
    }

    fun submit(complete: Boolean) {
        val prefix = "$editingDay:"
        for (key in drafts.keys.filter { it.startsWith(prefix) }) {
            val saved = flushReflectionDraft(drafts, key) { onSaveReflection(key.removePrefix(prefix), editingDay, it) }
            if (!saved || key in drafts) {
                submitError = "反思未保存，草稿已保留。请重试。"
                return
            }
        }
        try {
            onSaveDailyCheckin(editingDay, draftBreath, draftAerobic, draftAnaerobic, draftExerciseItems, draftStrength, complete)
            checkinDrafts.remove(editingDay)
            submitError = null
        } catch (_: Exception) {
            submitError = "当日记录未保存，草稿已保留。请重试。"
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        contentPadding = TodoPageLayout.padding(bottomPadding, top = TodoPageLayout.top),
        verticalArrangement = Arrangement.spacedBy(TodoPageLayout.gap),
    ) {
        item(key = "week_selector") {
            ReflectionWeekNavigation(PlannerEngine.parseDayKey(dayKey), todayDate) { dayKey = it.toString() }
        }
        item(key = "week_overview") {
            ReflectionWeekOverview(week, dayKey, todayKey) { dayKey = it }
        }
        if (!isFutureDay) {
            item(key = "note:$editingDay") {
                // Topic drafts use "$editingDay:…". Check-in submission must never flush a personal note.
                val noteKey = "note:$editingDay"
                val content = drafts[noteKey].orEmpty()
                var failed by remember(editingDay) { mutableStateOf(false) }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = content,
                        onValueChange = { drafts[noteKey] = it },
                        label = { Text("写随记") },
                        placeholder = { Text("有什么想记下来的？") },
                        modifier = Modifier.fillMaxWidth().keepEditorVisible(),
                        minLines = 2,
                        maxLines = 7,
                        colors = warmStudioTextFieldColors(),
                        shape = RoundedCornerShape(14.dp),
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (failed) "保存失败，草稿已保留" else "随记和 Dot 整理的内容都会保存在这里。",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (failed) colors.error else colors.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            enabled = content.isNotBlank(),
                            onClick = {
                                try {
                                    onAddNote(editingDay, content)
                                    drafts.remove(noteKey)
                                    failed = false
                                } catch (_: Exception) {
                                    failed = true
                                }
                            },
                        ) { Text("保存随记") }
                    }
                }
            }
        }
        items(records, key = { "entry:" + it.id }) { entry -> JournalRecord(entry) }
        item(key = "options") {
            TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (expanded) "收起主题、打卡与提醒" else "展开主题、打卡与提醒")
            }
        }
        if (!expanded) return@LazyColumn

        item(key = "reflection_reminder") {
            ReflectionReminderRow(
                effectiveReflectionReminderTime(data), setTime, schedule, retrySchedule, testReminder,
            )
        }
        if (isToday) {
            item(key = "daily_thought:$todayKey") {
                val progressed = thoughtProgressedToday || dailyThoughtAnswer == "yes"
                DailyThoughtCard(
                    summary = thoughtProgressSummary,
                    points = if (pointsRules.autoSince > 0L) pointsRules.dailyThought.points else 0,
                    progressed = progressed,
                    autoDetected = thoughtProgressedToday,
                    enabled = pointsRules.dailyThought.enabled,
                    onConfirm = { onSaveDailyThought("yes") },
                    onRevoke = { onSaveDailyThought("no") },
                    onOpenThoughts = onOpenThoughts,
                )
            }
        }
        if (!isFutureDay) {
            item(key = "tomorrow-plan:$editingDay") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = studio.surfaceSubtle,
                    border = BorderStroke(0.5.dp, colors.outlineVariant),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("明天计划", style = MaterialTheme.typography.titleSmall)
                        OutlinedTextField(
                            value = tomorrowPlanDraft,
                            onValueChange = { tomorrowPlanDraft = it },
                            readOnly = !isToday,
                            placeholder = { Text("写下明天最重要的一件事…") },
                            colors = warmStudioTextFieldColors(),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().keepEditorVisible().onFocusChanged {
                                if (!it.isFocused && isToday && tomorrowPlanDraft.isNotBlank() &&
                                    tomorrowPlanDraft.trim() != savedTomorrowPlan?.tomorrowOneThing) {
                                    onSaveTomorrowPlan(editingDay, tomorrowPlanDraft)
                                }
                            },
                            minLines = 1,
                            maxLines = 3,
                        )
                        if (pointsRules.autoSince > 0L && pointsRules.tomorrowPlan.enabled) {
                            Text("填写后按积分规则记入一次明日计划奖励", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        item(key = "controls_row") {
            if (!isFutureDay) focusSummary(editingDay)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val badge = JournalEngine.formatDateBadge(dayKey, todayKey)
                Column(Modifier.weight(1f).padding(start = 2.dp)) {
                    Text(badge.substringBefore(" · "), style = MaterialTheme.typography.titleMedium)
                    badge.substringAfter(" · ", "").takeIf { it.isNotEmpty() }?.let { relativeDay ->
                        Text(relativeDay, style = MaterialTheme.typography.labelSmall, color = studio.terracotta)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (managing) colors.primaryContainer else studio.surfaceSubtle,
                    contentColor = if (managing) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    border = BorderStroke(0.5.dp, if (managing) colors.primary.copy(alpha = 0.35f) else colors.outlineVariant),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable {
                            TodoHaptics.tick(view)
                            if (topics.isEmpty()) {
                                onAddTopic(ReflectionTopic(UUID.randomUUID().toString(), "每日反思"))
                            } else {
                                managing = !managing
                            }
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = if (managing) colors.onPrimaryContainer else colors.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = when {
                                topics.isEmpty() -> "开始记录"
                                managing -> "完成管理"
                                else -> "管理主题"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = if (managing) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.primary,
                    contentColor = colors.onPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable {
                            TodoHaptics.tap(view)
                            editing = ReflectionTopic(
                                id = "",
                                name = "",
                                order = (topics.maxOfOrNull { it.order } ?: -1) + 1,
                            )
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        AddGlyph(editing?.id == "", null, Modifier.size(14.dp), colors.onPrimary)
                        Text(
                            text = "主题",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onPrimary,
                        )
                    }
                }
            }
        }

        if (managing) {
            item(key = "manage_topics_card") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.surface,
                    contentColor = colors.onSurface,
                    border = BorderStroke(0.5.dp, colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (topics.isEmpty()) {
                        Text(
                            text = "暂无反思主题",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    } else {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            topics.forEachIndexed { index, topic ->
                                if (index > 0) {
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = colors.outlineVariant,
                                        modifier = Modifier.padding(horizontal = 14.dp),
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            TodoHaptics.tap(view)
                                            editing = topic
                                        }
                                        .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = topic.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = if (topic.archived) colors.onSurfaceVariant else colors.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            if (topic.archived) {
                                                Text(
                                                    text = "已归档",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.onSurfaceVariant,
                                                )
                                            }
                                            if (pointsRules.autoSince > 0L && topic.points != 0) {
                                                val ptColor = if (topic.points > 0) studio.success else studio.danger
                                                Text(
                                                    text = (if (topic.points > 0) "+" else "") + "${topic.points}分",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = ptColor,
                                                )
                                            }
                                        }
                                        val inlinePrompt = remember(topic.prompt) { JournalEngine.formatPromptInline(topic.prompt) }
                                        if (inlinePrompt.isNotEmpty()) {
                                            Text(
                                                text = inlinePrompt,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    if (index > 0) {
                                        IconButton(
                                            onClick = {
                                                TodoHaptics.tick(view)
                                                onOrderTopics(
                                                    topics.map { it.id }.toMutableList().apply {
                                                        add(index - 1, removeAt(index))
                                                    },
                                                )
                                            },
                                            modifier = Modifier.size(32.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.ArrowUpward,
                                                contentDescription = "上移",
                                                tint = colors.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = {
                                            TodoHaptics.tick(view)
                                            onToggleArchiveTopic(topic)
                                        },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            imageVector = if (topic.archived) Icons.Rounded.Unarchive else Icons.Rounded.Archive,
                                            contentDescription = if (topic.archived) "恢复主题" else "归档主题",
                                            tint = colors.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            TodoHaptics.tick(view)
                                            pendingDeleteTopic = topic
                                        },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "删除主题",
                                            tint = colors.error,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "daily_checkin_card:$editingDay") {
            DailyReflectionCheckinCard(
                isToday = isToday,
                isFutureDay = isFutureDay,
                isCompleted = isDayCompleted,
                hasUnsavedChanges = hasCheckinChanges,
                reminderEnabled = reminderEnabled,
                breathSeverity = draftBreath,
                aerobicMinutes = draftAerobic,
                aerobicText = draftAerobicText,
                anaerobicMinutes = draftAnaerobic,
                anaerobicText = draftAnaerobicText,
                exerciseItems = draftExerciseItems,
                strengthDone = draftStrength,
                weeklyPreview = weeklyPreview,
                submitError = submitError,
                onEditFitnessGoal = { showFitnessGoalDialog = true },
                onSelectBreath = { checkinDrafts[editingDay] = form.copy(breath = it) },
                onChangeAerobicMinutes = { nextMinutes, nextText ->
                    checkinDrafts[editingDay] = form.copy(aerobic = nextMinutes, aerobicText = nextText)
                },
                onChangeAnaerobicMinutes = { nextMinutes, nextText ->
                    checkinDrafts[editingDay] = form.copy(anaerobic = nextMinutes, anaerobicText = nextText)
                },
                onExerciseItemsChange = { next ->
                    checkinDrafts[editingDay] = form.copy(exerciseItems = next)
                },
                onSelectStrength = { checkinDrafts[editingDay] = form.copy(strength = it) },
                onCompleteOrSave = { submit(isToday) },
                onSnoozeReminder = onSnoozeReminder,
            )
        }

        items(visibleTopics, key = { "topic:$editingDay:${it.id}" }) { topic ->
            ReflectionInput(
                topic = topic,
                day = editingDay,
                entry = selectedDay.latest[topic.id],
                drafts = drafts,
                readOnly = isFutureDay,
                reflectionPoints = if (pointsRules.autoSince > 0L && pointsRules.reflection.enabled) pointsRules.reflection.points else 0,
                save = { content -> onSaveReflection(topic.id, editingDay, content) },
            )
        }
    }

    editing?.let { topic ->
        val isNew = topic.id.isEmpty()
        var name by remember(topic.id) { mutableStateOf(topic.name) }
        var prompt by remember(topic.id) { mutableStateOf(topic.prompt) }
        WarmStudioAlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (isNew) "新建反思主题" else "编辑反思主题", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("主题名称") },
                        placeholder = { Text("例如：今日复盘") },
                        singleLine = true,
                        colors = warmStudioTextFieldColors(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        label = { Text("子主题（每行一个）") },
                        placeholder = { Text("例如：\n饮食\n运动\n久坐") },
                        minLines = 3,
                        colors = warmStudioTextFieldColors(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (pointsRules.autoSince > 0L) {
                        Text(
                            "反思积分可以在「积分规则」中设置",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        if (isNew) {
                            onAddTopic(
                                topic.copy(
                                    id = UUID.randomUUID().toString(),
                                    name = name.trim(),
                                    prompt = prompt.trim(),
                                    points = 0,
                                ),
                            )
                        } else {
                            onUpdateTopic(topic, name, prompt, topic.points)
                        }
                        editing = null
                    },
                ) {
                    Text("保存", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editing = null }) {
                    Text("取消", color = colors.onSurfaceVariant)
                }
            },
        )
    }

    pendingDeleteTopic?.let { target ->
        WarmStudioAlertDialog(
            onDismissRequest = { pendingDeleteTopic = null },
            title = { Text("删除反思主题") },
            text = { Text("确定删除「${target.name}」吗？该主题过往的反思记录仍会以只读形式保留。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        TodoHaptics.confirm(view)
                        onDeleteTopic(target.id)
                        pendingDeleteTopic = null
                    },
                ) {
                    Text("删除", color = colors.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteTopic = null }) {
                    Text("取消", color = colors.onSurfaceVariant)
                }
            },
        )
    }

    if (showFitnessGoalDialog) {
        com.self.phonetodo.ui.reward.FitnessGoalEditorDialog(
            goal = fitnessGoal,
            onSave = onSaveFitnessGoal,
            onDismiss = { showFitnessGoalDialog = false },
        )
    }
}

@Composable
private fun JournalRecord(entry: JournalEntry) {
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val fromDot = entry.id.startsWith("dot:")
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        border = BorderStroke(0.5.dp, colors.outlineVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                when {
                    fromDot -> "Dot 整理"
                    entry.topicId != null -> "主题记录"
                    else -> "随记"
                },
                style = MaterialTheme.typography.labelMedium,
                color = if (fromDot) studio.terracotta else colors.onSurfaceVariant,
            )
            if (entry.title.isNotBlank()) Text(entry.title, style = MaterialTheme.typography.titleSmall)
            if (entry.content.isNotBlank()) {
                SelectionContainer { Text(entry.content, style = MaterialTheme.typography.bodyMedium) }
            }
            if (entry.tomorrowOneThing.isNotBlank()) {
                Text("明天计划 · ${entry.tomorrowOneThing}", style = MaterialTheme.typography.bodyMedium)
            }
            entry.mood?.let { Text("心情 · ${it.label}", style = MaterialTheme.typography.bodySmall) }
            entry.energyLevel?.let { Text("精力 · $it/5", style = MaterialTheme.typography.bodySmall) }
        }
    }
}
