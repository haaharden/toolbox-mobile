package com.self.phonetodo.ui.journal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.self.phonetodo.coordinators.ReflectionActions
import com.self.phonetodo.domain.DailyCheckinDraftOverride
import com.self.phonetodo.domain.JournalEngine
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.model.JournalData
import com.self.phonetodo.model.JournalEntry
import com.self.phonetodo.model.ReflectionTopic
import com.self.phonetodo.ui.components.TodoPageLayout
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors
import kotlinx.coroutines.delay
import com.self.phonetodo.model.FitnessExerciseType
import com.self.phonetodo.model.FitnessGoalSettings
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.model.ThoughtData
import com.self.phonetodo.model.BreathSeverityLevel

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
    save: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val saved = entry?.content.orEmpty()
    val draftKey = "$day:${topic.id}"
    var draft by remember(draftKey) { mutableStateOf(drafts[draftKey] ?: saved) }
    LaunchedEffect(saved, draftKey) {
        if (draftKey !in drafts && saved != draft) draft = saved
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latestSave by rememberUpdatedState(save)
    var failed by remember(draftKey) { mutableStateOf(false) }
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

    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = draft,
            onValueChange = { value ->
                draft = value
                drafts[draftKey] = value
            },
            readOnly = readOnly,
            label = { Text(topic.name) },
            modifier = Modifier.fillMaxWidth().keepEditorVisible(),
            minLines = 2,
            maxLines = 10,
            colors = warmStudioTextFieldColors(),
            shape = RoundedCornerShape(14.dp),
        )
        if (failed) {
            TextButton(onClick = { flush() }) { Text("未能保存，点此重试", color = colors.error) }
        } else if (pending != null) {
            TextButton(onClick = { flush() }) { Text("保存修改") }
        }
    }
}

@Composable
internal fun ReflectionsScreen(
    actions: ReflectionActions,
    todayKey: String,
    requestedDay: String?,
    onDayConsumed: () -> Unit,
    onOpenHistory: () -> Unit,
    todoData: TodoData,
    thoughtData: ThoughtData,
    bottomPadding: Dp = 108.dp,
    drafts: MutableMap<String, String> = remember { androidx.compose.runtime.mutableStateMapOf() },
    checkinDrafts: MutableMap<String, CheckinDraft> = remember { androidx.compose.runtime.mutableStateMapOf() },
    focusSummary: @Composable (String) -> Unit = {},
    onSaveDailyCheckin: (String, Int?, Int?, Int?, String, Boolean?, Boolean) -> Unit,
    onOpenThoughts: (() -> Unit)? = null,
) {
    val data by actions.data.collectAsState()
    val rewards by actions.rewards.collectAsState()
    ReflectionsScreenContent(
        data = data,
        todayKey = todayKey,
        requestedDay = requestedDay,
        onDayConsumed = onDayConsumed,
        onOpenHistory = onOpenHistory,
        todoData = todoData,
        thoughtData = thoughtData,
        fitnessGoal = rewards.fitnessGoal,
        onSaveFitnessGoal = actions::saveFitnessGoalSettings,
        bottomPadding = bottomPadding,
        drafts = drafts,
        checkinDrafts = checkinDrafts,
        focusSummary = focusSummary,
        onSaveReflection = { topicId, day, content ->
            check(actions.saveReflection(topicId, day, content, markDraftCheckin = false))
        },
        onAddNote = actions::addNote,
        onUpdateNote = actions::updateNote,
        onSaveDailyCheckin = onSaveDailyCheckin,
        onOpenThoughts = onOpenThoughts,
    )
}

private data class JournalEdit(
    val initial: JournalEntry,
    val title: String = initial.title,
    val content: String = initial.content,
    val tomorrow: String = initial.tomorrowOneThing,
    val failure: String? = null,
)

@Composable
internal fun ReflectionsScreenContent(
    data: JournalData,
    todayKey: String,
    todoData: TodoData = TodoData(),
    thoughtData: ThoughtData = ThoughtData(),
    fitnessGoal: FitnessGoalSettings = FitnessGoalSettings(),
    onOpenThoughts: (() -> Unit)? = null,
    onOpenHistory: (() -> Unit)? = null,
    onSaveFitnessGoal: (FitnessExerciseType, Int, Int) -> Unit = { _, _, _ -> },
    initialDayKey: String = todayKey,
    requestedDay: String? = null,
    onDayConsumed: () -> Unit = {},
    bottomPadding: Dp = 108.dp,
    drafts: MutableMap<String, String> = remember { androidx.compose.runtime.mutableStateMapOf() },
    checkinDrafts: MutableMap<String, CheckinDraft> = remember { androidx.compose.runtime.mutableStateMapOf() },
    focusSummary: @Composable (String) -> Unit = {},
    onSaveReflection: (topicId: String, day: String, content: String) -> Unit,
    onAddNote: (day: String, content: String) -> Unit = { _, _ -> },
    onUpdateNote: (JournalEntry, String, String, String) -> Boolean = { _, _, _, _ -> false },
    onSaveDailyCheckin: (String, Int?, Int?, Int?, String, Boolean?, Boolean) -> Unit = { _, _, _, _, _, _, _ -> },
) {
    val colors = MaterialTheme.colorScheme
    val todayDate = remember(todayKey) { PlannerEngine.parseDayKey(todayKey) }
    val listState = rememberLazyListState()
    var dayKey by rememberSaveable { mutableStateOf(initialDayKey) }
    var lastObservedToday by remember { mutableStateOf(todayKey) }
    var showFitnessGoalDialog by remember { mutableStateOf(false) }
    var healthOpen by rememberSaveable(dayKey) { mutableStateOf(false) }
    var writingNote by rememberSaveable(dayKey) { mutableStateOf(false) }
    var topicsOpen by rememberSaveable(dayKey) { mutableStateOf(false) }
    val edits = remember { androidx.compose.runtime.mutableStateMapOf<String, JournalEdit>() }
    val daily = remember(todoData, thoughtData) { reviewActivity(todoData, thoughtData) }
    val activity = daily[dayKey]

    LaunchedEffect(todayKey) {
        if (dayKey == lastObservedToday || PlannerEngine.parseDayKey(dayKey).isAfter(todayDate)) dayKey = todayKey
        lastObservedToday = todayKey
    }
    LaunchedEffect(requestedDay) {
        if (requestedDay != null) {
            dayKey = PlannerEngine.parseDayKeyOrNull(requestedDay)?.coerceAtMost(todayDate)?.toString() ?: todayKey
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
    val records = selectedDay.records
        .filterNot { entry -> topicsOpen && visibleTopics.any { it.id == entry.topicId } }
        .sortedByDescending { it.id.startsWith("dot:") }
    val isFutureDay = PlannerEngine.parseDayKey(dayKey).isAfter(todayDate)
    val savedCheckin = remember(data, editingDay) { data.activeDailyCheckin(editingDay) }

    val healthLine = buildList {
        savedCheckin?.aerobicMinutes?.let { add("有氧 $it 分钟") }
        savedCheckin?.anaerobicMinutes?.let { add("无氧 $it 分钟") }
        if (savedCheckin?.anaerobicMinutes == null && savedCheckin?.strengthDone == true) add("力量训练")
        savedCheckin?.exerciseItems?.takeIf { it.isNotBlank() }?.let { add(it) }
        BreathSeverityLevel.fromValue(savedCheckin?.breathSeverity)?.let {
            add(if (it == BreathSeverityLevel.NONE) "口气无异常" else "口气 ${it.label}")
        }
    }.joinToString("，")
    val previous = remember(dayKey, daily, data) {
        (daily.keys.asSequence() + data.activeEntries().asSequence().filterNot { it.id.startsWith("daily-thought:") }.map { it.dateKey } +
            data.activeDailyCheckins().asSequence().map { it.dateKey }).filter { it < dayKey }.maxOrNull()
    }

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

    fun saveHealth() {
        try {
            onSaveDailyCheckin(editingDay, draftBreath, draftAerobic, draftAnaerobic, draftExerciseItems, draftStrength, false)
            checkinDrafts.remove(editingDay)
            submitError = null
            healthOpen = false
        } catch (_: Exception) {
            submitError = "记录未保存，草稿已保留。请重试。"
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
            ReflectionWeekOverview(week, dayKey, todayKey, daily.keys) { dayKey = it }
        }
        item(key = "selected:$editingDay") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val date = PlannerEngine.parseDayKey(editingDay)
                Text(
                    "${date.monthValue}月${date.dayOfMonth}日",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (!isFutureDay) {
                    TextButton(onClick = { writingNote = !writingNote }) {
                        Text(when {
                            writingNote -> "收起"
                            !drafts["note:$editingDay"].isNullOrBlank() -> "继续写随记"
                            else -> "写随记"
                        })
                    }
                }
            }
        }
        if (!isFutureDay && writingNote) {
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
                        placeholder = { Text("记下这天发生的事…") },
                        modifier = Modifier.fillMaxWidth().keepEditorVisible(),
                        minLines = 2,
                        maxLines = 7,
                        colors = warmStudioTextFieldColors(),
                        shape = RoundedCornerShape(14.dp),
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (failed) "保存失败，草稿已保留" else "",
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
                                    writingNote = false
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
        items(records, key = { "entry:" + it.id }) { entry ->
            JournalRecord(
                entry = entry,
                topic = topics.firstOrNull { it.id == entry.topicId },
                edit = edits[entry.id],
                onEdit = { if (it == null) edits.remove(entry.id) else edits[entry.id] = it },
                onSave = onUpdateNote,
            )
        }
        if (activity != null) {
            if (activity.completed.isNotEmpty()) item(key = "done:$editingDay") { ReviewLines("完成的事", activity.completed) }
            if (activity.plans.isNotEmpty()) item(key = "plans:$editingDay") { ReviewLines("规划进展", activity.plans) }
            if (activity.thoughts.isNotEmpty()) item(key = "ideas:$editingDay") { ReviewLines("想法", activity.thoughts, onOpenThoughts) }
        }
        if (healthLine.isNotBlank()) item(key = "summary:$editingDay") { ReviewLines("健康与运动", listOf(healthLine)) }
        if (selectedDay.records.isEmpty() && activity == null && healthLine.isBlank()) {
            item(key = "empty:$editingDay") {
                Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                    Text(
                        "这天还没有随记或进展。完成的待办和 Dot 整理的随记会显示在这里。",
                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                    )
                    if (previous != null) TextButton(onClick = { dayKey = previous }) { Text("查看上一次记录　$previous") }
                }
            }
        }
        item(key = "focus:$editingDay") { focusSummary(editingDay) }
        item(key = "health_editor:$editingDay") {
            TextButton(onClick = { healthOpen = !healthOpen }) {
                Text(when {
                    healthOpen -> "收起健康记录"
                    hasCheckinChanges -> "继续编辑健康记录"
                    else -> "记录健康与运动"
                })
            }
        }
        if (healthOpen) {
            item(key = "daily_checkin_card:$editingDay") {
                DailyReflectionCheckinCard(
                    isFutureDay = isFutureDay,
                    hasUnsavedChanges = hasCheckinChanges,
                    breathSeverity = draftBreath,
                    aerobicMinutes = draftAerobic,
                    aerobicText = draftAerobicText,
                    anaerobicMinutes = draftAnaerobic,
                    anaerobicText = draftAnaerobicText,
                    exerciseItems = draftExerciseItems,
                    weeklyPreview = weeklyPreview,
                    submitError = submitError,
                    onEditFitnessGoal = { showFitnessGoalDialog = true },
                    onSelectBreath = { checkinDrafts[editingDay] = form.copy(breath = it) },
                    onChangeAerobicMinutes = { minutes, text ->
                        checkinDrafts[editingDay] = form.copy(aerobic = minutes, aerobicText = text)
                    },
                    onChangeAnaerobicMinutes = { minutes, text ->
                        checkinDrafts[editingDay] = form.copy(anaerobic = minutes, anaerobicText = text,
                            strength = minutes?.let { it > 0 })
                    },
                    onExerciseItemsChange = { checkinDrafts[editingDay] = form.copy(exerciseItems = it) },
                    onSave = ::saveHealth,
                )
            }
        }
        if (visibleTopics.isNotEmpty()) {
            item(key = "topic_toggle:$editingDay") {
                TextButton(onClick = { topicsOpen = !topicsOpen }) {
                    Text(if (topicsOpen) "收起主题记录" else "编辑原有主题记录")
                }
            }
            if (topicsOpen) {
                items(visibleTopics, key = { "topic:$editingDay:${it.id}" }) { topic ->
                    ReflectionInput(
                        topic = topic,
                        day = editingDay,
                        entry = selectedDay.latest[topic.id],
                        drafts = drafts,
                        readOnly = isFutureDay,
                        save = { content -> onSaveReflection(topic.id, editingDay, content) },
                    )
                }
            }
        }
        if (onOpenHistory != null) item(key = "history") {
            TextButton(onClick = onOpenHistory) { Text("积分历史", color = colors.onSurfaceVariant) }
        }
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
private fun ReviewLines(title: String, lines: List<String>, onOpen: (() -> Unit)? = null) {
    var all by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (onOpen != null) TextButton(onClick = onOpen) { Text("打开思考") }
        }
        (if (all) lines else lines.take(4)).forEach { line ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("•", color = MaterialTheme.studioColors.terracotta)
                SelectionContainer { Text(line, style = MaterialTheme.typography.bodyLarge) }
            }
        }
        if (lines.size > 4) TextButton(onClick = { all = !all }) {
            Text(if (all) "收起" else "查看全部 ${lines.size} 项")
        }
    }
}

@Composable
private fun JournalRecord(
    entry: JournalEntry,
    topic: ReflectionTopic?,
    edit: JournalEdit?,
    onEdit: (JournalEdit?) -> Unit,
    onSave: (JournalEntry, String, String, String) -> Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val fromDot = entry.id.startsWith("dot:")
    val label = when {
        fromDot -> "Dot 整理"
        topic != null -> topic.name
        entry.topicId != null -> "历史记录"
        else -> "随记"
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (fromDot) MaterialTheme.studioColors.terracotta.copy(alpha = 0.08f) else colors.surface)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                color = if (fromDot) MaterialTheme.studioColors.terracotta else colors.onSurfaceVariant)
            if (edit == null && topic == null) TextButton(onClick = { onEdit(JournalEdit(entry)) }) {
                Text("编辑")
            }
        }
        if (edit == null) {
            if (entry.title.isNotBlank() && entry.title != label) {
                Text(entry.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            if (entry.content.isNotBlank()) {
                val body = remember(entry.content) { entry.content.lineSequence().joinToString("\n") { it.removePrefix("### ") } }
                SelectionContainer { Text(body, style = MaterialTheme.typography.bodyLarge) }
            }
            if (entry.tomorrowOneThing.isNotBlank()) Text("明天计划　${entry.tomorrowOneThing}", style = MaterialTheme.typography.bodyMedium)
        } else {
            OutlinedTextField(edit.title, { onEdit(edit.copy(title = it)) }, modifier = Modifier.fillMaxWidth().keepEditorVisible(),
                label = { Text("标题") }, colors = warmStudioTextFieldColors())
            OutlinedTextField(edit.content, { onEdit(edit.copy(content = it)) }, modifier = Modifier.fillMaxWidth().keepEditorVisible(),
                label = { Text("随记正文") }, minLines = 3, maxLines = 10, colors = warmStudioTextFieldColors())
            if (edit.initial.tomorrowOneThing.isNotBlank()) {
                OutlinedTextField(edit.tomorrow, { onEdit(edit.copy(tomorrow = it)) }, modifier = Modifier.fillMaxWidth().keepEditorVisible(),
                    label = { Text("明天计划") }, colors = warmStudioTextFieldColors())
            }
            edit.failure?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { onEdit(null) }) { Text("取消") }
                TextButton(
                    enabled = edit.content.isNotBlank() || edit.title.isNotBlank() || edit.tomorrow.isNotBlank() ||
                        entry.mood != null || entry.energyLevel != null,
                    onClick = {
                        val saved = runCatching { onSave(edit.initial, edit.title, edit.content, edit.tomorrow) }.getOrDefault(false)
                        onEdit(if (saved) null else edit.copy(failure = if (entry != edit.initial)
                            "原文已变化。请先复制你的修改，再取消编辑查看最新内容。" else "保存失败，草稿已保留。"))
                    },
                ) { Text("保存修改") }
            }
        }
        entry.mood?.let { Text("心情　${it.label}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
        entry.energyLevel?.let { Text("当时的精力　$it/5", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
    }
}
