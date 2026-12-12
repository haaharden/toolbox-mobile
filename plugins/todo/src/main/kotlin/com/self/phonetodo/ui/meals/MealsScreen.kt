package com.self.phonetodo.ui.meals

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.WbTwilight
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.self.phonetodo.data.MealImageProcessor
import com.self.phonetodo.domain.MealEngine
import com.self.phonetodo.model.AppSettings
import com.self.phonetodo.model.MealAnalysis
import com.self.phonetodo.model.MealData
import com.self.phonetodo.model.MealRecord
import com.self.phonetodo.model.MealType
import com.self.phonetodo.ui.components.CompactTimePill
import com.self.phonetodo.ui.components.DaySelector
import com.self.phonetodo.ui.components.EditorSheetContainer
import com.self.phonetodo.ui.components.EditorSheetController
import com.self.phonetodo.ui.components.TodoPageLayout
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun MealsScreenContent(
    mealData: MealData,
    settings: AppSettings,
    todayKey: String,
    selectedDateKey: String,
    onSelectDateKey: (String) -> Unit,
    isSyncing: Boolean,
    driveEnabled: Boolean = false,
    bottomPadding: Dp = 104.dp,
    resolveImageFile: (MealRecord) -> File? = { null },
    onCaptureCamera: (MealType) -> Unit,
    onPickGallery: (MealType) -> Unit,
    onUpdateNote: (mealId: String, note: String) -> Unit,
    onDeleteMeal: (mealId: String) -> Unit,
    onSetMealReminder: (MealType, String?) -> Unit,
    onOpenSettings: () -> Unit,
    onSyncNow: (dateKey: String) -> Unit,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors

    val todayDate = remember(todayKey) { runCatching { LocalDate.parse(todayKey) }.getOrDefault(LocalDate.now()) }
    val selectedDate = remember(selectedDateKey, todayDate) {
        runCatching { LocalDate.parse(selectedDateKey) }.getOrDefault(todayDate)
    }
    val isToday = selectedDate == todayDate

    val dayRecords = remember(mealData, selectedDateKey) {
        mealData.recordsForDate(selectedDateKey)
    }
    val recordsByType = remember(dayRecords) {
        dayRecords.groupBy { it.resolvedMealType() }
    }
    val snacks = recordsByType[MealType.SNACK].orEmpty()

    var editingNoteRecord by remember { mutableStateOf<MealRecord?>(null) }
    var pendingDeleteRecord by remember { mutableStateOf<MealRecord?>(null) }
    var viewerFile by remember { mutableStateOf<File?>(null) }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            contentPadding = TodoPageLayout.padding(bottomPadding, top = TodoPageLayout.top),
            verticalArrangement = Arrangement.spacedBy(TodoPageLayout.gap),
        ) {
            // Compact toolbar: sync summary + "+ 加餐" + refresh + reminder/sync settings
            item(key = "meals_action_bar") {
                val spinAngle = if (isSyncing) {
                    val inf = rememberInfiniteTransition(label = "mealSyncSpin")
                    inf.animateFloat(
                        initialValue = 0f,
                        targetValue = 360f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(900, easing = LinearEasing),
                            repeatMode = RepeatMode.Restart,
                        ),
                        label = "mealSpinAngle",
                    ).value
                } else {
                    0f
                }

                val recordedMainCount = MealType.MAIN_MEALS.count { !recordsByType[it].isNullOrEmpty() }
                val summaryText = when {
                    isSyncing -> "正在同步饮食记录…"
                    driveEnabled -> "Google Drive · 三餐已记 $recordedMainCount/3"
                    else -> "仅本机 · 三餐已记 $recordedMainCount/3"
                }

                Row(
                    modifier = Modifier.fillMaxWidth().height(TodoPageLayout.toolbarHeight),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = studio.surfaceSubtle,
                        border = BorderStroke(0.5.dp, colors.outlineVariant),
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val dotColor = when {
                                driveEnabled -> colors.primary
                                else -> colors.onSurfaceVariant
                            }
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(dotColor),
                            )
                            Text(
                                text = summaryText,
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    // Quick "+ 加餐" capture button
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = studio.terracotta.copy(alpha = if (studio.isDark) 0.20f else 0.12f),
                        contentColor = studio.terracotta,
                        border = BorderStroke(0.5.dp, studio.terracotta.copy(alpha = 0.28f)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                TodoHaptics.confirm(view)
                                onCaptureCamera(MealType.SNACK)
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = studio.terracotta,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = "加餐",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = studio.terracotta,
                                maxLines = 1,
                            )
                        }
                    }

                    // Refresh / sync analyses
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.surface,
                        contentColor = colors.onSurfaceVariant,
                        border = BorderStroke(0.5.dp, colors.outlineVariant),
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = !isSyncing) {
                                TodoHaptics.tap(view)
                                onSyncNow(selectedDateKey)
                            },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "饮食同步",
                                tint = if (isSyncing) colors.primary else colors.onSurfaceVariant,
                                modifier = Modifier
                                    .size(17.dp)
                                    .graphicsLayer { rotationZ = spinAngle },
                            )
                        }
                    }

                    // Reminder & Sync settings button
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.surface,
                        contentColor = colors.onSurfaceVariant,
                        border = BorderStroke(0.5.dp, colors.outlineVariant),
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                TodoHaptics.tap(view)
                                onOpenSettings()
                            },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = "饮食提醒与同步设置",
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }

            // Date navigator
            item(key = "meals_day_selector") {
                DaySelector(
                    day = selectedDate,
                    onChange = { next ->
                        TodoHaptics.tick(view)
                        onSelectDateKey(next.toString())
                    },
                    maxDay = todayDate,
                    today = todayDate,
                )
            }

            // Three main meal cards: 早餐 / 午餐 / 晚餐
            MealType.MAIN_MEALS.forEach { mealType ->
                item(key = "meal_slot_${mealType.key}_$selectedDateKey") {
                    MealSlotCard(
                        mealType = mealType,
                        records = recordsByType[mealType].orEmpty(),
                        reminderTime = settings.mealReminderTime(mealType),
                        isToday = isToday,
                        resolveImageFile = resolveImageFile,
                        onSetReminderTime = { next -> onSetMealReminder(mealType, next) },
                        onCaptureCamera = { onCaptureCamera(mealType) },
                        onPickGallery = { onPickGallery(mealType) },
                        onRetrySync = { onSyncNow(selectedDateKey) },
                        onEditNote = { editingNoteRecord = it },
                        onDeleteRecord = { pendingDeleteRecord = it },
                        onOpenPhoto = { viewerFile = it },
                    )
                }
            }

            // Snacks card (if any recorded on selected date, or compact prompt when today)
            if (snacks.isNotEmpty()) {
                item(key = "meal_slot_snack_$selectedDateKey") {
                    MealSlotCard(
                        mealType = MealType.SNACK,
                        records = snacks,
                        reminderTime = null,
                        isToday = isToday,
                        resolveImageFile = resolveImageFile,
                        onSetReminderTime = {},
                        onCaptureCamera = { onCaptureCamera(MealType.SNACK) },
                        onPickGallery = { onPickGallery(MealType.SNACK) },
                        onRetrySync = { onSyncNow(selectedDateKey) },
                        onEditNote = { editingNoteRecord = it },
                        onDeleteRecord = { pendingDeleteRecord = it },
                        onOpenPhoto = { viewerFile = it },
                    )
                }
            }
        }
    }

    // Optional short note editor dialog
    editingNoteRecord?.let { target ->
        var noteText by remember(target.id) { mutableStateOf(target.note) }
        WarmStudioAlertDialog(
            onDismissRequest = { editingNoteRecord = null },
            title = { Text("${target.resolvedMealType().label}备注") },
            text = {
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { if (it.length <= 240 || it.length < noteText.length) noteText = it },
                    supportingText = {
                        Text(if (noteText.length > 240) "原备注超过 240 字，可逐步删减。" else "${noteText.length} / 240")
                    },
                    placeholder = { Text("例如：少油无蒜、加了一个水煮蛋…") },
                    minLines = 2,
                    maxLines = 4,
                    shape = RoundedCornerShape(14.dp),
                    colors = warmStudioTextFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        TodoHaptics.confirm(view)
                        onUpdateNote(target.id, noteText)
                        editingNoteRecord = null
                    },
                ) {
                    Text("保存", color = colors.primary, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingNoteRecord = null }) {
                    Text("取消", color = colors.onSurfaceVariant)
                }
            },
        )
    }

    // Delete confirmation dialog
    pendingDeleteRecord?.let { target ->
        WarmStudioAlertDialog(
            onDismissRequest = { pendingDeleteRecord = null },
            title = { Text("删除这条饮食记录？") },
            text = { Text("将从手机本地移除这条${target.resolvedMealType().label}记录与本地图片。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        TodoHaptics.confirm(view)
                        onDeleteMeal(target.id)
                        pendingDeleteRecord = null
                    },
                ) {
                    Text("删除", color = colors.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteRecord = null }) {
                    Text("取消", color = colors.onSurfaceVariant)
                }
            },
        )
    }

    // Full-screen photo preview dialog
    viewerFile?.let { file ->
        MealPhotoViewerDialog(
            file = file,
            onDismiss = { viewerFile = null },
        )
    }
}

@Composable
private fun MealSlotCard(
    mealType: MealType,
    records: List<MealRecord>,
    reminderTime: String?,
    isToday: Boolean,
    resolveImageFile: (MealRecord) -> File?,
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

    val (defaultH, defaultM) = when (mealType) {
        MealType.BREAKFAST -> 8 to 0
        MealType.LUNCH -> 12 to 0
        MealType.DINNER -> 18 to 30
        MealType.SNACK -> 15 to 30
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(0.5.dp, colors.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Card header: icon + meal title + reminder time pill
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
                        Icon(
                            imageVector = mealIcon(mealType),
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = mealType.label,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                        )
                        if (records.isNotEmpty()) {
                            Text(
                                text = formatCaptureClock(records.first().capturedAt),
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
                // Quick capture row: primary camera + subtle gallery
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isToday) colors.primary else studio.surfaceSubtle,
                        contentColor = if (isToday) colors.onPrimary else colors.onSurface,
                        border = if (isToday) null else BorderStroke(0.5.dp, colors.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                TodoHaptics.confirm(view)
                                onCaptureCamera()
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CameraAlt,
                                contentDescription = null,
                                tint = if (isToday) colors.onPrimary else colors.onSurface,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (isToday) "拍照记录" else "补拍记录",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isToday) colors.onPrimary else colors.onSurface,
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = studio.surfaceSubtle,
                        contentColor = colors.onSurface,
                        border = BorderStroke(0.5.dp, colors.outlineVariant),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                TodoHaptics.tap(view)
                                onPickGallery()
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PhotoLibrary,
                                contentDescription = null,
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "相册",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSurface,
                            )
                        }
                    }
                }
            } else {
                records.forEachIndexed { idx, record ->
                    if (idx > 0) {
                        HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
                    }
                    MealRecordBody(
                        record = record,
                        imageFile = resolveImageFile(record),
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

    val thumbnail by produceState<Bitmap?>(initialValue = null, key1 = imageFile?.absolutePath) {
        value = if (imageFile != null && imageFile.isFile) {
            withContext(Dispatchers.IO) { MealImageProcessor.decodeThumbnail(imageFile, 256) }
        } else {
            null
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // Rounded square photo thumbnail
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = studio.surfaceSubtle,
                border = BorderStroke(0.5.dp, colors.outlineVariant),
                modifier = Modifier
                    .size(82.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = imageFile != null && imageFile.isFile) {
                        imageFile?.let(onOpenPhoto)
                    },
            ) {
                if (thumbnail != null) {
                    Image(
                        bitmap = thumbnail!!.asImageBitmap(),
                        contentDescription = "${record.resolvedMealType().label}照片",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Image,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // Status pill + delete action
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    MealStatusBadge(
                        record = record,
                        onRetry = onRetrySync,
                    )
                    IconButton(
                        onClick = {
                            TodoHaptics.tick(view)
                            onDelete()
                        },
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "删除记录",
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }


                // Optional short note
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            TodoHaptics.tap(view)
                            onEditNote()
                        }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.EditNote,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = record.note.ifBlank { "补一句短备注（可选）" },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (record.note.isBlank()) colors.onSurfaceVariant.copy(alpha = 0.78f) else colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Quick retake / add second photo actions
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompactActionChip(
                        icon = Icons.Rounded.CameraAlt,
                        label = "补拍",
                        onClick = {
                            TodoHaptics.tap(view)
                            onCaptureMore()
                        },
                    )
                    CompactActionChip(
                        icon = Icons.Rounded.PhotoLibrary,
                        label = "相册",
                        onClick = {
                            TodoHaptics.tap(view)
                            onPickGallery()
                        },
                    )
                }
            }
        }

        LocalDot.current?.let { DotCard(it,record) }
        record.analysis?.let { analysis ->
            MealAnalysisCard(analysis = analysis)
        }
    }
}

@Composable
private fun MealStatusBadge(
    record: MealRecord,
    onRetry: () -> Unit,
) {
    val studio = MaterialTheme.studioColors
    val colors = MaterialTheme.colorScheme

    data class BadgeSpec(
        val icon: ImageVector,
        val label: String,
        val tint: Color,
        val clickable: Boolean = false,
    )

    val spec = when {
        !record.uploaded ->
            BadgeSpec(Icons.Rounded.CloudUpload, "已保存", colors.onSurfaceVariant, clickable = true)
        record.analysis != null ->
            BadgeSpec(Icons.Rounded.CheckCircleOutline, "已分析", studio.success)
        else ->
            BadgeSpec(Icons.Rounded.CloudDone, "已同步", colors.onSurfaceVariant)
    }

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = spec.tint.copy(alpha = if (studio.isDark) 0.18f else 0.11f),
        modifier = if (spec.clickable) {
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .clickable(onClick = onRetry)
        } else {
            Modifier
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = spec.icon,
                contentDescription = null,
                tint = spec.tint,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = spec.label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = spec.tint,
                maxLines = 1,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MealAnalysisCard(analysis: MealAnalysis) {
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    var detailExpanded by rememberSaveable(analysis.mealId, analysis.analyzedAt) { mutableStateOf(false) }

    val riskColor = when (analysis.riskLevel.trim().lowercase(Locale.ROOT)) {
        "high" -> studio.danger
        "medium", "moderate" -> studio.warning
        "low" -> studio.success
        else -> colors.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = studio.surfaceSubtle,
        contentColor = colors.onSurface,
        border = BorderStroke(0.5.dp, colors.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = studio.terracotta,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = if (analysis.confirmed) "本人确认 · 图片估计" else "健康分析",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = riskColor.copy(alpha = if (studio.isDark) 0.20f else 0.12f),
                ) {
                    Text(
                        text = MealEngine.riskLevelLabel(analysis.riskLevel),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = riskColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }

            if (analysis.summary.isNotBlank()) {
                Text(
                    text = analysis.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurface,
                )
            }

            if (analysis.foods.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    analysis.foods.forEach { food ->
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = colors.surface,
                            border = BorderStroke(0.5.dp, colors.outlineVariant),
                        ) {
                            Text(
                                text = food,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurface,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }

            if (analysis.siboNotes.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = riskColor.copy(alpha = if (studio.isDark) 0.14f else 0.08f),
                    border = BorderStroke(0.5.dp, riskColor.copy(alpha = 0.24f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.HealthAndSafety,
                            contentDescription = null,
                            tint = riskColor,
                            modifier = Modifier
                                .padding(top = 1.dp)
                                .size(14.dp),
                        )
                        Text(
                            text = analysis.siboNotes,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            if (analysis.detailMarkdown.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { detailExpanded = !detailExpanded }
                        .padding(vertical = 2.dp),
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
                    Text(
                        text = analysis.detailMarkdown,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactActionChip(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = studio.surfaceSubtle,
        border = BorderStroke(0.5.dp, colors.outlineVariant),
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
            )
        }
    }
}

@Composable
internal fun MealSettingsSheet(
    dotSettings: @Composable () -> Unit = {},
    settings: AppSettings,
    openCloud: () -> Unit,
    onSetMealReminder: (MealType, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors

    EditorSheetContainer(
        topInsetPadding = 48.dp,
        initialHeightDp = 520.dp,
        surfaceModifier = Modifier.imePadding(),
        onAutoSaveAndClose = { ctrl -> ctrl.closeWithAnimation(onDismiss) },
        headerContent = { ctrl ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "饮食提醒与同步设置",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { ctrl.closeWithAnimation(onDismiss) },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭",
                        tint = colors.onSurfaceVariant,
                    )
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
        },
        bodyContent = { ctrl ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = "三餐拍照提醒（当日已拍自动免打扰）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = studio.surfaceSubtle,
                    border = BorderStroke(0.5.dp, colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MealType.MAIN_MEALS.forEachIndexed { idx, mealType ->
                            if (idx > 0) {
                                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
                            }
                            val (h, m) = when (mealType) {
                                MealType.BREAKFAST -> 8 to 0
                                MealType.LUNCH -> 12 to 0
                                MealType.DINNER -> 18 to 30
                                MealType.SNACK -> 15 to 30
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "${mealType.label}提醒",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurface,
                                )
                                CompactTimePill(
                                    value = settings.mealReminderTime(mealType),
                                    onChange = { next -> onSetMealReminder(mealType, next) },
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

                Button(onClick = { ctrl.closeWithAnimation { onDismiss(); openCloud() } }) { Text("全局云同步 · Google Drive") }
                dotSettings()
            }
        },
        footerContent = {},
    )
}

@Composable
private fun MealPhotoViewerDialog(
    file: File,
    onDismiss: () -> Unit,
) {
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = file.absolutePath) {
        value = withContext(Dispatchers.IO) { MealImageProcessor.decodeFullPreview(file, 1280) }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.92f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap!!.asImageBitmap(),
                    contentDescription = "饮食照片预览",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "关闭预览",
                    tint = Color.White,
                )
            }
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

private fun formatCaptureClock(epochMs: Long): String = runCatching {
    Instant.ofEpochMilli(epochMs)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))
}.getOrDefault("")
