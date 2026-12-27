package com.self.phonetodo.ui.meals

import com.self.phonetodo.ui.components.AddGlyph
import com.self.toolbox.coreui.SyncGlyph
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.self.phonetodo.coordinators.DietGuideActions
import com.self.phonetodo.coordinators.MealActions
import com.self.phonetodo.coordinators.MealMediaPort
import com.self.phonetodo.domain.MealEngine
import com.self.phonetodo.domain.mealAt
import com.self.phonetodo.model.*
import com.self.phonetodo.ui.components.CompactTimePill
import com.self.phonetodo.ui.components.DaySelector
import com.self.phonetodo.ui.components.EditorSheetContainer
import com.self.phonetodo.ui.components.StudioSlidingSegmentedBar
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.components.TodoPageLayout
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal class DietServices(
    val repo: DietGuideActions,
    val meals: MealActions,
    val mediaPort: MealMediaPort,
    val capturedAt: (String) -> Long,
    val capture: (MealType, Boolean) -> Unit,
    val media: (Boolean?) -> Unit,
)

private data class TimelineItem(val clock: String, val stamp: Long, val meal: MealRecord? = null, val symptom: Symptom? = null)

@Composable
internal fun MealsScreenContent(
    symptomData: SymptomData = SymptomData(1, emptyList()),
    onSaveSymptom: (Symptom, Boolean) -> Unit = { _, _ -> },
    mealData: MealData,
    dietGuideData: DietGuideData = DietGuideData(),
    activeTab: Int = 0,
    onActiveTabChange: (Int) -> Unit = {},
    onPagerProgress: (Float) -> Unit = {},
    settings: AppSettings,
    todayKey: String,
    selectedDateKey: String,
    onSelectDateKey: (String) -> Unit,
    isSyncing: Boolean,
    bottomPadding: Dp = 104.dp,
    resolveImageFile: (MealRecord) -> File? = { null },
    onCaptureCamera: (MealType) -> Unit,
    onPickGallery: (MealType) -> Unit,
    onAttachCardPhoto: (record: MealRecord, camera: Boolean) -> Unit = { _, _ -> },
    onUpdateNote: (mealId: String, note: String) -> Unit,
    onUpdateMeal: ((mealId: String, mealType: MealType, note: String, capturedAt: Long?) -> Unit)? = null,
    onDeleteMeal: (mealId: String) -> Unit,
    onSetMealReminder: (MealType, String?) -> Unit,
    onOpenSettings: () -> Unit,
    onSyncNow: (dateKey: String) -> Unit,
    onCopyDietMenu: (String) -> Unit = {},
    onQuickAddMinefield: (name: String, reaction: String, severity: String) -> Unit = { _, _, _ -> },
    services: DietServices? = null, // Preview frames are read-only.
    nowMillis: Long = System.currentTimeMillis(),
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors

    val routes = rememberSaveable { mutableStateOf(listOf<String>()) }
    val now = Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault())
    val ui = services?.let { rememberDietWorkspace(dietGuideData, it.repo, it.mediaPort, now, routes, onCopyDietMenu, it.media) }
    var minefieldSeverity by rememberSaveable { mutableStateOf("all") }
    var minefieldQuery by rememberSaveable { mutableStateOf("") }

    val todayDate = remember(todayKey) { runCatching { LocalDate.parse(todayKey) }.getOrDefault(LocalDate.now()) }
    val selectedDate = remember(selectedDateKey, todayDate) {
        runCatching { LocalDate.parse(selectedDateKey) }.getOrDefault(todayDate)
    }
    val isToday = selectedDate == todayDate
    var kind by rememberSaveable { mutableStateOf("全部") }
    var choosingMeal by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val timeline = remember(mealData, symptomData, selectedDateKey, kind) {
        val meals = if (kind == "症状") emptyList() else mealData.recordsForDate(selectedDateKey)
        val symptoms = if (kind == "饮食") emptyList() else symptomData.records.filter {
            it.deletedAt == null && it.occurredAt.take(10) == selectedDateKey
        }
        (meals.map { TimelineItem(formatCaptureClock(it), it.capturedAt, meal = it) } +
            symptoms.map { TimelineItem(it.occurredAt.takeLast(5), it.createdAt, symptom = it) })
            .sortedWith(compareBy({ it.clock }, { it.stamp }))
    }
    fun edit(row: Symptom) { editing = kotlinx.serialization.json.Json.encodeToString(Symptom.serializer(), row) }

    var editingNoteRecord by remember { mutableStateOf<MealRecord?>(null) }
    var pendingDeleteRecord by remember { mutableStateOf<MealRecord?>(null) }
    var viewerFile by remember { mutableStateOf<File?>(null) }

    val clampedTab = activeTab.coerceIn(MealPage.entries.indices)
    val pagerState = rememberPagerState(initialPage = clampedTab, pageCount = { MealPage.entries.size })
    val latestTab by rememberUpdatedState(clampedTab)
    val latestOnTabChange by rememberUpdatedState(onActiveTabChange)
    val latestOnPagerProgress by rememberUpdatedState(onPagerProgress)

    LaunchedEffect(pagerState) {
        snapshotFlow { (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, MealPage.entries.lastIndex.toFloat()) }
            .collect { progress -> latestOnPagerProgress(progress) }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                if (page != latestTab) latestOnTabChange(page)
            }
    }
    LaunchedEffect(clampedTab) {
        if (pagerState.currentPage != clampedTab) {
            pagerState.scrollToPage(clampedTab)
        }
    }

    Box(Modifier.fillMaxSize()) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val destination = MealPage.entries[page]
            if (destination != MealPage.RECORDS && destination != MealPage.RISKS) {
                if (ui != null) DietCollection(destination, ui, bottomPadding)
                return@HorizontalPager
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize().imePadding(),
                contentPadding = TodoPageLayout.padding(bottomPadding, top = TodoPageLayout.top),
                verticalArrangement = Arrangement.spacedBy(TodoPageLayout.gap),
            ) {
                when (destination) {
                    MealPage.RISKS -> dietMinefieldItems(
                        guide = dietGuideData,
                        severityFilter = minefieldSeverity,
                        onSeverityFilterChange = { minefieldSeverity = it },
                        query = minefieldQuery,
                        onQueryChange = { minefieldQuery = it },
                        onQuickAdd = onQuickAddMinefield,
                        onOpenItemEditor = { item, kind -> ui?.edit(item, kind) },
                    )

                    else -> {
                        item(key = "meals_day_selector") {
                            DaySelector(
                                day = selectedDate,
                                onChange = { TodoHaptics.tick(view); onSelectDateKey(it.toString()) },
                                maxDay = todayDate,
                                today = todayDate,
                            )
                        }

                        item(key = "meals_action_bar") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                MealChip(
                                    label = "记饮食",
                                    icon = Icons.Rounded.Add,
                                    adding = choosingMeal,
                                    containerColor = studio.terracotta.copy(alpha = if (studio.isDark) 0.20f else 0.12f),
                                    contentColor = studio.terracotta,
                                    borderColor = studio.terracotta.copy(alpha = 0.28f),
                                    corner = 12.dp,
                                    horizontalPadding = 10.dp,
                                    verticalPadding = 7.dp,
                                    bold = true,
                                    onClick = { TodoHaptics.confirm(view); choosingMeal = true },
                                )
                                MealChip(
                                    label = "记症状",
                                    icon = Icons.Rounded.MonitorHeart,
                                    containerColor = colors.primary,
                                    contentColor = colors.onPrimary,
                                    borderColor = null,
                                    corner = 12.dp,
                                    horizontalPadding = 10.dp,
                                    verticalPadding = 7.dp,
                                    bold = true,
                                    onClick = { TodoHaptics.confirm(view); edit(Symptom.draft(if (isToday) LocalDate.now().toString() else selectedDateKey)) },
                                )
                                Spacer(Modifier.weight(1f))
                                MealIconButton(
                                    icon = Icons.Rounded.Refresh,
                                    contentDescription = "同步已开启的分组",
                                    tint = if (isSyncing) colors.primary else colors.onSurfaceVariant,
                                    enabled = !isSyncing,
                                    syncing = isSyncing,
                                    onClick = { TodoHaptics.tap(view); onSyncNow(selectedDateKey) },
                                )
                                MealIconButton(
                                    icon = Icons.Rounded.Tune,
                                    contentDescription = "饮食提醒与同步设置",
                                    tint = colors.onSurfaceVariant,
                                    onClick = { TodoHaptics.tap(view); onOpenSettings() },
                                )
                            }
                        }

                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                listOf("全部", "饮食", "症状").forEach { v ->
                                    FilterChip(kind == v, { kind = v }, { Text(v) })
                                }
                                if (!isToday) TextButton(onClick = { onSelectDateKey(todayKey) }) { Text("今天") }
                            }
                        }
                        if (timeline.isEmpty()) item { Text("当天还没有记录", color = colors.onSurfaceVariant) }
                        timeline.forEach { event ->
                            val row = event.symptom
                            if (row != null) {
                                item(key = "symptom_" + row.id) { SymptomRow(row) { edit(row) } }
                                return@forEach
                            }
                            val record = requireNotNull(event.meal)
                            val mealType = record.resolvedMealType()
                            item(key = "meal_" + record.id) {
                                MealSlotCard(
                                    mealType = mealType,
                                    records = listOf(record),
                                    reminderTime = if (mealType == MealType.SNACK) null else settings.mealReminderTime(mealType),
                                    isToday = isToday,
                                    resolveImageFile = resolveImageFile,
                                    mediaPort = services?.mediaPort,
                                    onSetReminderTime = { onSetMealReminder(mealType, it) },
                                    onCaptureCamera = {
                                        if (record.isTextCard()) onAttachCardPhoto(record, true) else onCaptureCamera(mealType)
                                    },
                                    onPickGallery = {
                                        if (record.isTextCard()) onAttachCardPhoto(record, false) else onPickGallery(mealType)
                                    },
                                    onRetrySync = { onSyncNow(selectedDateKey) },
                                    onEditNote = { editingNoteRecord = it },
                                    onDeleteRecord = { pendingDeleteRecord = it },
                                    onOpenPhoto = { viewerFile = it },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    editing?.let { encoded ->
        val draft = remember(encoded) { kotlinx.serialization.json.Json.decodeFromString(Symptom.serializer(), encoded) }
        SymptomEditor(draft, save = { row, remove ->
            onSaveSymptom(row, remove)
            onSelectDateKey((if (remove) draft else row).occurredAt.take(10))
            kind = "全部"
            editing = null
        }, close = { editing = null })
    }
    if (ui != null) DietOverlays(ui, routes, services.meals, selectedDateKey, services.capturedAt) { day ->
        kind = "全部"
        onSelectDateKey(day)
        onActiveTabChange(MealPage.RECORDS.ordinal)
    }
    if (choosingMeal && ui != null) {
        var selected by rememberSaveable { mutableStateOf(mealAt(now.toLocalTime())) }
        DietSheet("记饮食 · $selectedDateKey", { choosingMeal = false }, scroll = false) {
            MealTypeChoices(selected) { selected = it }
            Checklist(ui.data.activeNotices().map { it.text }, Modifier.weight(1f, fill = false))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button({ choosingMeal = false; kind = "全部"; services.capture(selected, true) }, Modifier.weight(1f)) { Text("拍照") }
                OutlinedButton({ choosingMeal = false; kind = "全部"; services.capture(selected, false) }, Modifier.weight(1f)) { Text("相册") }
            }
            TextButton({ choosingMeal = false; onActiveTabChange(MealPage.RECIPES.ordinal) }) { Text("从食谱记录") }
        }
    }

    editingNoteRecord?.let { target ->
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val zone = remember(target.id, target.zone) { runCatching { ZoneId.of(target.zone) }.getOrElse { ZoneId.systemDefault() } }
        val initialZdt = remember(target.id, target.capturedAt, zone) { Instant.ofEpochMilli(target.capturedAt).atZone(zone) }
        var noteText by remember(target.id) { mutableStateOf(target.note) }
        var mealType by remember(target.id) { mutableStateOf(target.resolvedMealType()) }
        var pickedHour by remember(target.id) { mutableIntStateOf(initialZdt.hour) }
        var pickedMinute by remember(target.id) { mutableIntStateOf(initialZdt.minute) }
        var timeChanged by remember(target.id) { mutableStateOf(false) }
        WarmStudioAlertDialog(
            onDismissRequest = { editingNoteRecord = null },
            title = { Text("编辑饮食记录") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (onUpdateMeal != null) {
                        MealTypeChoices(mealType) { mealType = it }
                        OutlinedButton(
                            onClick = {
                                android.app.TimePickerDialog(
                                    ctx,
                                    { _, h, m -> pickedHour = h; pickedMinute = m; timeChanged = true },
                                    pickedHour,
                                    pickedMinute,
                                    true,
                                ).show()
                            },
                        ) {
                            Text(String.format(Locale.ROOT, "用餐时间 %02d:%02d", pickedHour, pickedMinute))
                        }
                    }
                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { noteText = it },
                        supportingText = {
                            Text("${noteText.length} 字")
                        },
                        placeholder = { Text("例如：少油无蒜、加了一个水煮蛋…") },
                        minLines = 2,
                        maxLines = 4,
                        shape = RoundedCornerShape(14.dp),
                        colors = warmStudioTextFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    DietStrip {
                        OutlinedButton(onClick = { editingNoteRecord = null; onAttachCardPhoto(target, true) }) {
                            Text(if (target.isTextCard()) "拍照补图" else "重拍替换")
                        }
                        OutlinedButton(onClick = { editingNoteRecord = null; onAttachCardPhoto(target, false) }) {
                            Text(if (target.isTextCard()) "相册补图" else "相册替换")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    TodoHaptics.confirm(view)
                    if (onUpdateMeal != null) {
                        val nextCapturedAt = if (timeChanged) {
                            initialZdt.toLocalDate().atTime(pickedHour, pickedMinute).atZone(zone).toInstant().toEpochMilli()
                        } else null
                        onUpdateMeal(target.id, mealType, noteText, nextCapturedAt)
                    } else onUpdateNote(target.id, noteText)
                    editingNoteRecord = null
                }) {
                    Text("保存", color = colors.primary, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingNoteRecord = null }) { Text("取消", color = colors.onSurfaceVariant) }
            },
        )
    }

    pendingDeleteRecord?.let { target ->
        WarmStudioAlertDialog(
            onDismissRequest = { pendingDeleteRecord = null },
            title = { Text("删除这条饮食记录？") },
            text = { Text("将从手机本地移除这条${target.resolvedMealType().label}记录与本地图片。") },
            confirmButton = {
                TextButton(onClick = { TodoHaptics.confirm(view); onDeleteMeal(target.id); pendingDeleteRecord = null }) {
                    Text("删除", color = colors.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteRecord = null }) { Text("取消", color = colors.onSurfaceVariant) }
            },
        )
    }

    viewerFile?.let { MealPhotoViewerDialog(file = it, mediaPort = services?.mediaPort, onDismiss = { viewerFile = null }) }
}

@Composable
private fun MealSlotCard(
    mealType: MealType,
    records: List<MealRecord>,
    reminderTime: String?,
    isToday: Boolean,
    resolveImageFile: (MealRecord) -> File?,
    mediaPort: MealMediaPort?,
    onSetReminderTime: (String?) -> Unit,
    onCaptureCamera: () -> Unit,
    onPickGallery: () -> Unit,
    onRetrySync: () -> Unit,
    onEditNote: (MealRecord) -> Unit,
    onDeleteRecord: (MealRecord) -> Unit,
    onOpenPhoto: (File) -> Unit,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val accent = mealAccentColor(mealType)
    val (defaultH, defaultM) = mealType.defaultHourMinute()

    MealCardSurface(corner = 16.dp, color = colors.surface) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(11.dp),
                    color = accent.copy(alpha = if (studio.isDark) 0.18f else 0.11f),
                    modifier = Modifier.size(34.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(mealIcon(mealType), contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                    }
                }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(mealType.label, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
                        if (records.size == 1) {
                            Text(
                                text = formatCaptureClock(records.first()),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                    if (records.isEmpty()) {
                        Text(
                            text = if (isToday) "轻点拍照，自动压缩保存" else "当天未记录",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                if (mealType != MealType.SNACK) {
                    CompactTimePill(
                        value = reminderTime,
                        onChange = onSetReminderTime,
                        emptyLabel = "已关闭",
                        dialogTitle = "${mealType.label}拍照提醒",
                        defaultHour = defaultH,
                        defaultMinute = defaultM,
                    )
                }
            }

            if (records.isEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MealChip(
                        label = if (isToday) "拍照记录" else "补拍记录",
                        icon = Icons.Rounded.CameraAlt,
                        containerColor = if (isToday) colors.primary else studio.surfaceSubtle,
                        contentColor = if (isToday) colors.onPrimary else colors.onSurface,
                        borderColor = if (isToday) null else colors.outlineVariant,
                        corner = 12.dp,
                        horizontalPadding = 14.dp,
                        verticalPadding = 10.dp,
                        iconSize = 16.dp,
                        bold = true,
                        modifier = Modifier.weight(1f),
                        onClick = { TodoHaptics.confirm(view); onCaptureCamera() },
                    )
                    MealChip(
                        label = "相册",
                        icon = Icons.Rounded.PhotoLibrary,
                        containerColor = studio.surfaceSubtle,
                        contentColor = colors.onSurface,
                        iconTint = colors.onSurfaceVariant,
                        borderColor = colors.outlineVariant,
                        corner = 12.dp,
                        horizontalPadding = 13.dp,
                        verticalPadding = 10.dp,
                        iconSize = 16.dp,
                        onClick = { TodoHaptics.tap(view); onPickGallery() },
                    )
                }
            } else {
                records.forEachIndexed { idx, record ->
                    if (idx > 0) HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
                    MealRecordBody(
                        record = record,
                        imageFile = resolveImageFile(record),
                        mediaPort = mediaPort,
                        showTime = records.size > 1,
                        showAddActions = idx == records.lastIndex,
                        onCaptureMore = onCaptureCamera,
                        onPickGallery = onPickGallery,
                        onRetrySync = onRetrySync,
                        onEditNote = { onEditNote(record) },
                        onDelete = { onDeleteRecord(record) },
                        onOpenPhoto = onOpenPhoto,
                    )
                }
            }
        }
    }
}

@Composable
private fun MealRecordBody(
    record: MealRecord,
    imageFile: File?,
    mediaPort: MealMediaPort?,
    showTime: Boolean,
    showAddActions: Boolean,
    onCaptureMore: () -> Unit,
    onPickGallery: () -> Unit,
    onRetrySync: () -> Unit,
    onEditNote: () -> Unit,
    onDelete: () -> Unit,
    onOpenPhoto: (File) -> Unit,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val thumbnail by produceState<Bitmap?>(null, imageFile?.absolutePath, imageFile?.lastModified(), mediaPort) {
        value = imageFile?.takeIf { it.isFile }?.let { file ->
            mediaPort?.let { port -> withContext(Dispatchers.IO) { port.decodeThumbnail(file, 256) } }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = studio.surfaceSubtle,
                border = BorderStroke(0.5.dp, colors.outlineVariant),
                modifier = Modifier
                    .size(82.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = imageFile?.isFile == true) { imageFile?.let(onOpenPhoto) },
            ) {
                if (thumbnail != null) {
                    Image(
                        bitmap = thumbnail!!.asImageBitmap(),
                        contentDescription = if (record.isTextCard()) "文字记餐，未附餐照" else "${record.resolvedMealType().label}照片",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Image, null, tint = colors.onSurfaceVariant.copy(alpha = 0.55f), modifier = Modifier.size(26.dp))
                    }
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MealStatusBadge(record = record, onRetry = onRetrySync)
                        if (showTime) {
                            Text(formatCaptureClock(record), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        }
                    }
                    IconButton(
                        onClick = { TodoHaptics.tick(view); onDelete() },
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, "删除记录", tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { TodoHaptics.tap(view); onEditNote() }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(Icons.Rounded.EditNote, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(15.dp))
                    Text(
                        text = record.note.ifBlank { "补一句短备注（可选）" },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (record.note.isBlank()) colors.onSurfaceVariant.copy(alpha = 0.78f) else colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (showAddActions) {
                    if (record.isTextCard()) DietHint("补照将更新这条记录")
                    DietStrip {
                        MealChip(
                            label = "补拍",
                            icon = Icons.Rounded.CameraAlt,
                            onClick = { TodoHaptics.tap(view); onCaptureMore() },
                        )
                        MealChip(
                            label = "相册",
                            icon = Icons.Rounded.PhotoLibrary,
                            onClick = { TodoHaptics.tap(view); onPickGallery() },
                        )
                    }
                }
            }
        }

        record.analysis?.let { MealAnalysisCard(it) }
    }
}

@Composable
private fun MealStatusBadge(record: MealRecord, onRetry: () -> Unit) {
    val studio = MaterialTheme.studioColors
    val colors = MaterialTheme.colorScheme
    val (icon, label, tint) = when {
        !record.uploaded -> Triple(Icons.Rounded.CloudUpload, "已保存", colors.onSurfaceVariant)
        record.analysis != null -> Triple(Icons.Rounded.CheckCircleOutline, "已分析", studio.success)
        record.isTextCard() -> Triple(Icons.Rounded.CloudDone, "已同步", colors.onSurfaceVariant)
        else -> Triple(Icons.Rounded.CloudDone, "待 Dot 分析", colors.onSurfaceVariant)
    }
    MealChip(
        label = label,
        icon = icon,
        containerColor = tint.copy(alpha = if (studio.isDark) 0.18f else 0.11f),
        contentColor = tint,
        borderColor = null,
        corner = 999.dp,
        bold = true,
        onClick = if (!record.uploaded) onRetry else null,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MealAnalysisCard(analysis: MealAnalysis) {
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    var detailExpanded by rememberSaveable(analysis.mealId, analysis.analyzedAt) { mutableStateOf(false) }

    val riskKey = analysis.riskLevel.trim().lowercase(Locale.ROOT)
    val knownRisk = riskKey in setOf("high", "medium", "moderate", "low")
    val riskColor = when (riskKey) {
        "high" -> studio.danger
        "medium", "moderate" -> studio.warning
        "low" -> studio.success
        else -> colors.onSurfaceVariant
    }

    MealCardSurface(corner = 12.dp, color = studio.surfaceSubtle) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Icons.Rounded.AutoAwesome, null, tint = studio.terracotta, modifier = Modifier.size(14.dp))
                    Text(
                        text = "健康分析",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                }
                if (knownRisk) {
                    MealChip(
                        label = MealEngine.riskLevelLabel(analysis.riskLevel),
                        containerColor = riskColor.copy(alpha = if (studio.isDark) 0.20f else 0.12f),
                        contentColor = riskColor,
                        borderColor = null,
                        corner = 999.dp,
                        verticalPadding = 2.dp,
                        bold = true,
                    )
                }
            }

            if (analysis.summary.isNotBlank()) {
                Text(analysis.summary, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
            }

            if (analysis.foods.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    analysis.foods.forEach { food ->
                        MealChip(
                            label = food,
                            containerColor = colors.surface,
                            contentColor = colors.onSurface,
                            borderColor = colors.outlineVariant,
                            corner = 999.dp,
                            verticalPadding = 3.dp,
                        )
                    }
                }
            }

            if (analysis.siboNotes.isNotBlank()) {
                MealCardSurface(
                    corner = 10.dp,
                    color = riskColor.copy(alpha = if (studio.isDark) 0.14f else 0.08f),
                    borderColor = riskColor.copy(alpha = 0.24f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.HealthAndSafety, null, tint = riskColor, modifier = Modifier.padding(top = 1.dp).size(14.dp))
                        Text(analysis.siboNotes, style = MaterialTheme.typography.bodySmall, color = colors.onSurface, modifier = Modifier.weight(1f))
                    }
                }
            }

            if (analysis.detailMarkdown.isNotBlank()) {
                Row(
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { detailExpanded = !detailExpanded }.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = if (detailExpanded) "收起详细建议" else "查看详细建议",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = studio.terracotta,
                    )
                    Icon(
                        imageVector = if (detailExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = studio.terracotta,
                        modifier = Modifier.size(15.dp),
                    )
                }
                AnimatedVisibility(visible = detailExpanded) {
                    Text(analysis.detailMarkdown, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
internal fun MealSettingsSheet(
    settings: AppSettings,
    mealReward: MealRewardSettings = MealRewardSettings(),
    onSaveMealReward: (enabled: Boolean, points: Int) -> Unit = { _, _ -> },
    openCloud: () -> Unit,
    onSetMealReminder: (MealType, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors

    EditorSheetContainer(
        topInsetPadding = 48.dp,
        initialHeightDp = 620.dp,
        surfaceModifier = Modifier.imePadding(),
        onAutoSaveAndClose = { it.closeWithAnimation(onDismiss) },
        headerContent = { ctrl ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "饮食设置",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { ctrl.closeWithAnimation(onDismiss) }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Close, "关闭", tint = colors.onSurfaceVariant)
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
        },
        bodyContent = { ctrl ->
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (com.self.phonetodo.ui.reward.LocalAutoPointsEnabled.current) {
                    MealCardSurface(corner = 14.dp, color = studio.surfaceSubtle) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                            com.self.phonetodo.ui.reward.MealAutoRewardEditorContent(
                                mealReward = mealReward,
                                onSave = onSaveMealReward,
                            )
                        }
                    }
                }
                Text("三餐拍照提醒", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                MealCardSurface(corner = 14.dp, color = studio.surfaceSubtle) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MealType.MAIN_MEALS.forEachIndexed { idx, mealType ->
                            if (idx > 0) HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
                            val (h, m) = mealType.defaultHourMinute()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("${mealType.label}提醒", style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                                CompactTimePill(
                                    value = settings.mealReminderTime(mealType),
                                    onChange = { onSetMealReminder(mealType, it) },
                                    emptyLabel = "已关闭",
                                    dialogTitle = "${mealType.label}拍照提醒",
                                    defaultHour = h,
                                    defaultMinute = m,
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
                Text(
                    text = "餐照同步到电脑后，可以让已连接电脑的 Dot 分析。文字餐卡补照后才会加入队列。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                Button(onClick = { ctrl.closeWithAnimation { onDismiss(); openCloud() } }) { Text("全局云同步 · Google Drive") }
            }
        },
        footerContent = {},
    )
}

@Composable
private fun MealPhotoViewerDialog(file: File, mediaPort: MealMediaPort?, onDismiss: () -> Unit) {
    val bitmap by produceState<Bitmap?>(null, file.absolutePath, file.lastModified(), mediaPort) {
        value = mediaPort?.let { port -> withContext(Dispatchers.IO) { port.decodeFullPreview(file, 1280) } }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.92f)).clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            bitmap?.let {
                Image(it.asImageBitmap(), "饮食照片预览", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().padding(16.dp))
            }
            IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).padding(16.dp)) {
                Icon(Icons.Rounded.Close, "关闭预览", tint = Color.White)
            }
        }
    }
}

@Composable
internal fun MealCardSurface(
    corner: Dp,
    color: Color,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(corner),
        color = color,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(0.5.dp, borderColor),
        modifier = modifier.fillMaxWidth(),
        content = content,
    )
}

@Composable
internal fun MealChip(
    label: String,
    icon: ImageVector? = null,
    containerColor: Color = MaterialTheme.studioColors.surfaceSubtle,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    iconTint: Color = contentColor,
    borderColor: Color? = MaterialTheme.colorScheme.outlineVariant,
    corner: Dp = 9.dp,
    horizontalPadding: Dp = 8.dp,
    verticalPadding: Dp = 4.dp,
    iconSize: Dp = 13.dp,
    adding: Boolean? = null,
    bold: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(corner)
    Surface(
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        border = borderColor?.let { BorderStroke(0.5.dp, it) },
        modifier = modifier.let { if (onClick != null) it.clip(shape).clickable(onClick = onClick) else it },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = horizontalPadding, vertical = verticalPadding),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (adding != null) AddGlyph(adding, null, Modifier.size(iconSize), iconTint)
            else icon?.let { Icon(it, null, tint = iconTint, modifier = Modifier.size(iconSize)) }
            Text(
                text = label,
                style = if (verticalPadding >= 7.dp) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelSmall,
                fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MealIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    enabled: Boolean = true,
    syncing: Boolean? = null,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.size(34.dp).clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (syncing != null) {
                SyncGlyph(syncing, tint, Modifier.size(17.dp).semantics {
                    this.contentDescription = if (syncing) "同步中" else contentDescription
                })
            } else Icon(icon, contentDescription, tint = tint, modifier = Modifier.size(17.dp))
        }
    }
}

@Composable
private fun mealAccentColor(type: MealType): Color {
    val studio = MaterialTheme.studioColors
    return when (type) {
        MealType.BREAKFAST -> studio.terracotta
        MealType.LUNCH -> studio.warning
        MealType.DINNER -> studio.success
        MealType.SNACK -> MaterialTheme.colorScheme.primary
    }
}

private fun mealIcon(type: MealType): ImageVector = when (type) {
    MealType.BREAKFAST -> Icons.Rounded.WbTwilight
    MealType.LUNCH -> Icons.Rounded.WbSunny
    MealType.DINNER -> Icons.Rounded.NightsStay
    MealType.SNACK -> Icons.Rounded.LocalCafe
}

private fun MealType.defaultHourMinute(): Pair<Int, Int> {
    val parts = (defaultTime ?: "15:30").split(':')
    return (parts.getOrNull(0)?.toIntOrNull() ?: 15) to (parts.getOrNull(1)?.toIntOrNull() ?: 30)
}

private fun formatCaptureClock(record: MealRecord): String = runCatching {
    val zone = runCatching { ZoneId.of(record.zone) }.getOrDefault(ZoneId.systemDefault())
    Instant.ofEpochMilli(record.capturedAt).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))
}.getOrDefault("")
