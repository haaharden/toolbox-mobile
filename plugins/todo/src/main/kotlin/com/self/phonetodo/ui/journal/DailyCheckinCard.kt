package com.self.phonetodo.ui.journal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.self.phonetodo.domain.WeeklyExerciseProgress
import com.self.phonetodo.model.BreathSeverityLevel
import com.self.phonetodo.model.JournalEntry
import com.self.phonetodo.model.ReflectionTopic
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors

internal const val MAX_DAILY_AEROBIC_MINUTES = 1440

internal fun formatAerobicProgressLine(progress: WeeklyExerciseProgress): String = when {
    !progress.aerobicTargetMet ->
        "有氧 ${progress.aerobicMinutes}/${progress.aerobicTargetMinutes} 分钟 · 还差 ${progress.aerobicRemainingToTarget} 分钟"
    !progress.aerobicIdealMet ->
        "有氧 ${progress.aerobicMinutes} 分钟 · 已达标（可选提升至 ${progress.aerobicIdealMinutes}，还差 ${progress.aerobicRemainingToIdeal} 分钟）"
    else ->
        "有氧 ${progress.aerobicMinutes} 分钟 · 已达理想 ${progress.aerobicIdealMinutes} 分钟"
}

internal fun formatStrengthProgressLine(progress: WeeklyExerciseProgress): String = when {
    !progress.strengthTargetMet ->
        "力量 ${progress.strengthSessions}/${progress.strengthTargetSessions} 次 · 还差 ${progress.strengthRemainingToTarget} 次"
    !progress.strengthIdealMet ->
        "力量 ${progress.strengthSessions} 次 · 已达标（可选提升至 ${progress.strengthIdealSessions} 次，还差 ${progress.strengthRemainingToIdeal} 次）"
    else ->
        "力量 ${progress.strengthSessions} 次 · 已达理想 ${progress.strengthIdealSessions} 次"
}

internal fun formatHomeAerobicChip(progress: WeeklyExerciseProgress): String = when {
    !progress.aerobicTargetMet ->
        "有氧 ${progress.aerobicMinutes}/${progress.aerobicTargetMinutes}分 · 差${progress.aerobicRemainingToTarget}分"
    !progress.aerobicIdealMet ->
        "有氧 ${progress.aerobicMinutes}分 · 已达标（理想${progress.aerobicIdealMinutes}）"
    else ->
        "有氧 ${progress.aerobicMinutes}分 · 已达理想"
}

internal fun formatHomeStrengthChip(progress: WeeklyExerciseProgress): String = when {
    !progress.strengthTargetMet ->
        "力量 ${progress.strengthSessions}/${progress.strengthTargetSessions}次 · 差${progress.strengthRemainingToTarget}次"
    !progress.strengthIdealMet ->
        "力量 ${progress.strengthSessions}次 · 已达标（理想${progress.strengthIdealSessions}）"
    else ->
        "力量 ${progress.strengthSessions}次 · 已达理想"
}

internal fun parseAerobicMinutesInput(raw: String): Int? {
    val clean = raw.trim()
    if (clean.isEmpty()) return null
    val parsed = clean.toIntOrNull() ?: return null
    return parsed.coerceIn(0, MAX_DAILY_AEROBIC_MINUTES)
}

/**
 * Checks whether today's reflection may be explicitly marked completed.
 * - If no active (non-archived, non-deleted) fixed topics exist, never blocks completion.
 * - If at least one active fixed topic exists, at least one active topic must have non-blank
 *   content (considering both already-saved entries and in-flight unfocused drafts).
 * - Does not require answering every topic and imposes no minimum character count.
 */
internal fun hasRequiredFixedTopicAnswer(
    topics: List<ReflectionTopic>,
    dayKey: String,
    savedByTopicId: Map<String?, JournalEntry>,
    drafts: Map<String, String>,
): Boolean {
    val activeTopics = topics.filter { !it.archived && it.deletedAt == null }
    if (activeTopics.isEmpty()) return true
    return activeTopics.any { topic ->
        val draftKey = "$dayKey:${topic.id}"
        val effective = if (draftKey in drafts) drafts[draftKey].orEmpty() else savedByTopicId[topic.id]?.content.orEmpty()
        effective.isNotBlank()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DailyReflectionCheckinCard(
    isToday: Boolean,
    isFutureDay: Boolean,
    isCompleted: Boolean,
    hasUnsavedChanges: Boolean,
    reminderEnabled: Boolean,
    breathSeverity: Int?,
    aerobicMinutes: Int?,
    aerobicText: String,
    anaerobicMinutes: Int? = null,
    anaerobicText: String = "",
    exerciseItems: String = "",
    strengthDone: Boolean?,
    weeklyPreview: WeeklyExerciseProgress,
    missingTopicNotice: String? = null,
    onJumpToTopics: (() -> Unit)? = null,
    onSkipTopicsComplete: (() -> Unit)? = null,
    onEditFitnessGoal: (() -> Unit)? = null,
    onSelectBreath: (Int?) -> Unit,
    onChangeAerobicMinutes: (Int?, String) -> Unit,
    onChangeAnaerobicMinutes: (Int?, String) -> Unit = { _, _ -> },
    onExerciseItemsChange: (String) -> Unit = {},
    onSelectStrength: (Boolean?) -> Unit,
    onCompleteOrSave: () -> Unit,
    onSnoozeReminder: () -> Unit,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val readOnly = isFutureDay

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(
            width = 0.5.dp,
            color = if (hasUnsavedChanges && !readOnly) colors.primary.copy(alpha = 0.45f) else colors.outlineVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header + completion status pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (isToday) "今日状态与运动" else "当日状态与运动",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val badgeBg = when {
                    isCompleted -> studio.success.copy(alpha = if (studio.isDark) 0.18f else 0.11f)
                    isToday -> studio.terracotta.copy(alpha = if (studio.isDark) 0.20f else 0.12f)
                    else -> studio.surfaceSubtle
                }
                val badgeFg = when {
                    isCompleted -> studio.success
                    isToday -> studio.terracotta
                    else -> colors.onSurfaceVariant
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = badgeBg,
                    contentColor = badgeFg,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        if (isCompleted) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = badgeFg,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                        Text(
                            text = when {
                                isCompleted && isToday -> "今日已完成"
                                isCompleted -> "已完成"
                                isToday -> "待完成"
                                else -> "未提交"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = badgeFg,
                        )
                    }
                }
            }

            // 1. Symptom: single question for breath severity (null = unanswered vs 0 = none)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "今天的口气严重程度？",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = BreathSeverityLevel.fromValue(breathSeverity)?.label ?: "未填",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = if (breathSeverity == null) colors.onSurfaceVariant else colors.primary,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (level in BreathSeverityLevel.entries) {
                        val selectedChip = breathSeverity == level.value
                        SelectablePillChip(
                            label = level.label,
                            selected = selectedChip,
                            enabled = !readOnly,
                            onClick = {
                                TodoHaptics.tick(view)
                                onSelectBreath(if (selectedChip) null else level.value)
                            },
                        )
                    }
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)

            // 2. Aerobic exercise (minutes, quick +/- & exact input, allows 0, distinguishes null)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "当天有氧分钟",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = aerobicMinutes?.let { "${it} 分钟" } ?: "未填",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = if (aerobicMinutes == null) colors.onSurfaceVariant else colors.primary,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SelectablePillChip(
                        label = "0分",
                        selected = aerobicMinutes == 0,
                        enabled = !readOnly,
                        onClick = {
                            TodoHaptics.tick(view)
                            if (aerobicMinutes == 0) onChangeAerobicMinutes(null, "")
                            else onChangeAerobicMinutes(0, "0")
                        },
                    )
                    QuickStepChip(
                        label = "-15",
                        enabled = !readOnly && (aerobicMinutes ?: 0) > 0,
                        onClick = {
                            TodoHaptics.tick(view)
                            val next = ((aerobicMinutes ?: 0) - 15).coerceAtLeast(0)
                            onChangeAerobicMinutes(next, next.toString())
                        },
                    )
                    QuickStepChip(
                        label = "+15",
                        enabled = !readOnly,
                        onClick = {
                            TodoHaptics.tick(view)
                            val next = ((aerobicMinutes ?: 0) + 15).coerceAtMost(MAX_DAILY_AEROBIC_MINUTES)
                            onChangeAerobicMinutes(next, next.toString())
                        },
                    )
                    QuickStepChip(
                        label = "+30",
                        enabled = !readOnly,
                        onClick = {
                            TodoHaptics.tick(view)
                            val next = ((aerobicMinutes ?: 0) + 30).coerceAtMost(MAX_DAILY_AEROBIC_MINUTES)
                            onChangeAerobicMinutes(next, next.toString())
                        },
                    )
                    QuickStepChip(
                        label = "+60",
                        enabled = !readOnly,
                        onClick = {
                            TodoHaptics.tick(view)
                            val next = ((aerobicMinutes ?: 0) + 60).coerceAtMost(MAX_DAILY_AEROBIC_MINUTES)
                            onChangeAerobicMinutes(next, next.toString())
                        },
                    )
                    if (aerobicMinutes != null && !readOnly) {
                        QuickStepChip(
                            label = "清空",
                            enabled = true,
                            onClick = {
                                TodoHaptics.tick(view)
                                onChangeAerobicMinutes(null, "")
                            },
                        )
                    }
                }
                OutlinedTextField(
                    value = aerobicText,
                    onValueChange = { raw ->
                        val digitsOnly = raw.filter { it.isDigit() }.take(4)
                        val parsed = parseAerobicMinutesInput(digitsOnly)
                        onChangeAerobicMinutes(parsed, digitsOnly)
                    },
                    readOnly = readOnly,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    placeholder = { Text("输入 0 或准确分钟") },
                    suffix = { Text("分钟", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant) },
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // 3. Anaerobic exercise (direct numeric entry, allows 0 and distinguishes null)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "当天无氧分钟",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = anaerobicMinutes?.let { "$it 分钟" } ?: "未填",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = if (anaerobicMinutes == null) colors.onSurfaceVariant else colors.primary,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SelectablePillChip(
                        label = "0分",
                        selected = anaerobicMinutes == 0,
                        enabled = !readOnly,
                        onClick = {
                            TodoHaptics.tick(view)
                            if (anaerobicMinutes == 0) onChangeAnaerobicMinutes(null, "")
                            else onChangeAnaerobicMinutes(0, "0")
                        },
                    )
                    QuickStepChip(
                        label = "-15",
                        enabled = !readOnly && (anaerobicMinutes ?: 0) > 0,
                        onClick = {
                            TodoHaptics.tick(view)
                            val next = ((anaerobicMinutes ?: 0) - 15).coerceAtLeast(0)
                            onChangeAnaerobicMinutes(next, next.toString())
                        },
                    )
                    QuickStepChip(
                        label = "+15",
                        enabled = !readOnly,
                        onClick = {
                            TodoHaptics.tick(view)
                            val next = ((anaerobicMinutes ?: 0) + 15).coerceAtMost(MAX_DAILY_AEROBIC_MINUTES)
                            onChangeAnaerobicMinutes(next, next.toString())
                        },
                    )
                    QuickStepChip(
                        label = "+30",
                        enabled = !readOnly,
                        onClick = {
                            TodoHaptics.tick(view)
                            val next = ((anaerobicMinutes ?: 0) + 30).coerceAtMost(MAX_DAILY_AEROBIC_MINUTES)
                            onChangeAnaerobicMinutes(next, next.toString())
                        },
                    )
                    if (anaerobicMinutes != null && !readOnly) {
                        QuickStepChip(
                            label = "清空",
                            enabled = true,
                            onClick = {
                                TodoHaptics.tick(view)
                                onChangeAnaerobicMinutes(null, "")
                            },
                        )
                    }
                }
                OutlinedTextField(
                    value = anaerobicText,
                    onValueChange = { raw ->
                        val digitsOnly = raw.filter { it.isDigit() }.take(4)
                        val parsed = parseAerobicMinutesInput(digitsOnly)
                        onChangeAnaerobicMinutes(parsed, digitsOnly)
                    },
                    readOnly = readOnly,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    placeholder = { Text("直接填无氧分钟") },
                    suffix = { Text("分钟", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant) },
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // 4. Today's exercise items
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "今天练的项目",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                )
                OutlinedTextField(
                    value = exerciseItems,
                    onValueChange = { onExerciseItemsChange(it) },
                    readOnly = readOnly,
                    singleLine = true,
                    placeholder = { Text("例如：深蹲、俯卧撑、篮球…") },
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // 4. Live Weekly Progress Preview (replaces current day's old value without double-counting)
            WeeklyExerciseProgressBox(
                progress = weeklyPreview,
                isLivePreview = hasUnsavedChanges && !readOnly,
                onEditGoal = if (!readOnly) onEditFitnessGoal else null,
            )

            if (!readOnly && !missingTopicNotice.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = studio.terracotta.copy(alpha = if (studio.isDark) 0.16f else 0.09f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = missingTopicNotice,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        if (onSkipTopicsComplete != null) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = studio.surfaceSubtle,
                                contentColor = colors.onSurface,
                                border = BorderStroke(0.5.dp, colors.outlineVariant),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        TodoHaptics.confirm(view)
                                        onSkipTopicsComplete()
                                    },
                            ) {
                                Text(
                                    text = "跳过并完成",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                        if (onJumpToTopics != null) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = studio.terracotta,
                                contentColor = colors.onPrimary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        TodoHaptics.tick(view)
                                        onJumpToTopics()
                                    },
                            ) {
                                Text(
                                    text = "去写反思",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.onPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
            }

            // 5. Submit / Save / Snooze Actions
            if (!readOnly) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isToday && !isCompleted && reminderEnabled) {
                        OutlinedButton(
                            onClick = {
                                TodoHaptics.tick(view)
                                onSnoozeReminder()
                            },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(0.5.dp, colors.outlineVariant),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = "稍后提醒",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Button(
                        onClick = {
                            TodoHaptics.confirm(view)
                            onCompleteOrSave()
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                        ),
                        modifier = Modifier.weight(if (isToday && !isCompleted && reminderEnabled) 1.35f else 1f),
                    ) {
                        Text(
                            text = when {
                                isToday && !isCompleted -> "完成今日反思"
                                isToday -> "保存修改"
                                else -> "保存当日记录"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun WeeklyExerciseProgressBox(
    progress: WeeklyExerciseProgress,
    isLivePreview: Boolean = false,
    onEditGoal: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val totalTarget = progress.aerobicTargetMinutes.coerceAtLeast(1)
    val totalMet = progress.totalMinutes >= totalTarget

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = studio.surfaceSubtle,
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
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.FitnessCenter,
                    contentDescription = null,
                    tint = if (totalMet) studio.success else colors.primary,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = "本周运动目标",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isLivePreview) {
                    Text(
                        text = "实时预览",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = studio.terracotta,
                    )
                } else if (totalMet) {
                    Text(
                        text = "已达标",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = studio.success,
                    )
                }
                if (onEditGoal != null) {
                    Text(
                        text = "调整",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onEditGoal)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (totalMet) "运动 ${progress.totalMinutes} 分钟 · 已达标"
                    else "运动 ${progress.totalMinutes}/$totalTarget 分钟 · 还差 ${totalTarget - progress.totalMinutes} 分钟",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (totalMet) studio.success else colors.onSurface,
                )
                val fraction = (progress.totalMinutes.toFloat() / totalTarget.toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
                    color = if (totalMet) studio.success else colors.primary,
                    trackColor = colors.outlineVariant.copy(alpha = 0.5f),
                    strokeCap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
private fun SelectablePillChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    emphasizeSuccess: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val bg = when {
        selected && emphasizeSuccess -> studio.success.copy(alpha = if (studio.isDark) 0.24f else 0.14f)
        selected -> colors.primaryContainer
        else -> studio.surfaceSubtle
    }
    val fg = when {
        selected && emphasizeSuccess -> studio.success
        selected -> colors.onPrimaryContainer
        else -> colors.onSurfaceVariant
    }
    val border = when {
        selected && emphasizeSuccess -> studio.success.copy(alpha = 0.55f)
        selected -> colors.primary.copy(alpha = 0.5f)
        else -> colors.outlineVariant
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg,
        contentColor = fg,
        border = BorderStroke(if (selected) 1.dp else 0.5.dp, border),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .semantics { this.selected = selected }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun QuickStepChip(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = studio.surfaceSubtle,
        contentColor = if (enabled) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(0.5.dp, colors.outlineVariant),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}
