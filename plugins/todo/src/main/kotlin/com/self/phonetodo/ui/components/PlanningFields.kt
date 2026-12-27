package com.self.phonetodo.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.self.phonetodo.ui.theme.WarmStudioDialogShape
import com.self.phonetodo.ui.theme.studioColors
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun parsePointsInput(raw: String, allowNegative: Boolean = true): Int? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return 0
    if (trimmed == "-" || trimmed == "+") return null
    val parsed = trimmed.toIntOrNull() ?: return null
    return if (!allowNegative && parsed < 0) null else parsed
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WarmStudioTimePickerDialog(
    initialTime: LocalTime,
    title: String = "选择提醒时间",
    onConfirm: (LocalTime) -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberTimePickerState(
        initialHour = initialTime.hour,
        initialMinute = initialTime.minute,
        is24Hour = true,
    )
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = true),
    ) {
        Surface(
            shape = WarmStudioDialogShape,
            color = colors.surface,
            contentColor = colors.onSurface,
            border = BorderStroke(0.5.dp, studio.hairlineStrong),
            tonalElevation = 0.dp,
            shadowElevation = if (studio.isDark) 0.dp else 10.dp,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp),
                )
                TimePicker(
                    state = state,
                    colors = TimePickerDefaults.colors(
                        clockDialColor = studio.surfaceSubtle,
                        selectorColor = colors.primary,
                        containerColor = colors.surface,
                        periodSelectorBorderColor = colors.outlineVariant,
                        clockDialSelectedContentColor = colors.onPrimary,
                        clockDialUnselectedContentColor = colors.onSurface,
                        timeSelectorSelectedContainerColor = colors.primaryContainer,
                        timeSelectorUnselectedContainerColor = studio.surfaceSubtle,
                        timeSelectorSelectedContentColor = colors.onPrimaryContainer,
                        timeSelectorUnselectedContentColor = colors.onSurface,
                    ),
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("取消", color = colors.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(4.dp))
                    TextButton(
                        onClick = {
                            onConfirm(LocalTime.of(state.hour, state.minute))
                        },
                    ) {
                        Text("确定", color = colors.primary, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WarmStudioDatePickerDialog(
    initialDate: LocalDate,
    maxDate: LocalDate? = null,
    onConfirm: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val initialUtcMs = remember(initialDate) {
        initialDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    }
    val maxUtcMs = remember(maxDate) {
        maxDate?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
    }
    val selectableDates = remember(maxUtcMs) {
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                maxUtcMs == null || utcTimeMillis <= maxUtcMs

            override fun isSelectableYear(year: Int): Boolean =
                maxDate == null || year <= maxDate.year
        }
    }
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initialUtcMs,
        selectableDates = selectableDates,
    )
    val colors = MaterialTheme.colorScheme
    DatePickerDialog(
        onDismissRequest = onDismiss,
        shape = WarmStudioDialogShape,
        tonalElevation = 0.dp,
        colors = DatePickerDefaults.colors(
            containerColor = colors.surface,
        ),
        confirmButton = {
            TextButton(
                onClick = {
                    val millis = state.selectedDateMillis
                    val picked = if (millis != null) {
                        Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                    } else {
                        initialDate
                    }
                    val clamped = if (maxDate != null && picked.isAfter(maxDate)) maxDate else picked
                    onConfirm(clamped)
                },
            ) {
                Text("确定", color = colors.primary, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = colors.onSurfaceVariant)
            }
        },
    ) {
        DatePicker(
            state = state,
            colors = DatePickerDefaults.colors(
                containerColor = colors.surface,
                titleContentColor = colors.onSurfaceVariant,
                headlineContentColor = colors.onSurface,
                weekdayContentColor = colors.onSurfaceVariant,
                subheadContentColor = colors.onSurfaceVariant,
                navigationContentColor = colors.onSurface,
                yearContentColor = colors.onSurface,
                currentYearContentColor = colors.primary,
                selectedYearContentColor = colors.onPrimary,
                selectedYearContainerColor = colors.primary,
                dayContentColor = colors.onSurface,
                disabledDayContentColor = colors.onSurfaceVariant.copy(alpha = 0.35f),
                selectedDayContentColor = colors.onPrimary,
                selectedDayContainerColor = colors.primary,
                todayContentColor = colors.primary,
                todayDateBorderColor = colors.primary,
            ),
        )
    }
}

@Composable
internal fun CompactTimePill(
    value: String?,
    onChange: (String?) -> Unit,
    emptyLabel: String = "设提醒",
    dialogTitle: String = "选择提醒时间",
    defaultHour: Int = 21,
    defaultMinute: Int = 30,
    modifier: Modifier = Modifier,
    showClear: Boolean = true,
) {
    var picking by remember { mutableStateOf(false) }
    val studio = MaterialTheme.studioColors
    val colors = MaterialTheme.colorScheme
    val active = !value.isNullOrBlank()

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (active) studio.surfaceSubtle else colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(
            width = 0.5.dp,
            color = if (active) studio.hairlineStrong else colors.outlineVariant,
        ),
        modifier = modifier,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 9.dp, end = if (active && showClear) 4.dp else 9.dp, top = 4.dp, bottom = 4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { picking = true },
            ) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = if (active) studio.terracotta else colors.onSurfaceVariant,
                    modifier = Modifier.size(13.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = value ?: emptyLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    color = if (active) colors.onSurface else colors.onSurfaceVariant,
                )
            }
            if (active && showClear) {
                Spacer(Modifier.width(2.dp))
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { onChange(null) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭提醒",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
    }

    if (picking) {
        val initial = runCatching { LocalTime.parse(value) }.getOrDefault(LocalTime.of(defaultHour, defaultMinute))
        WarmStudioTimePickerDialog(
            initialTime = initial,
            title = dialogTitle,
            onConfirm = { t ->
                onChange(t.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)))
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

@Composable
internal fun ReminderTimeField(
    label: String,
    value: String?,
    onChange: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
        CompactTimePill(
            value = value,
            onChange = onChange,
            emptyLabel = "设置时间",
            dialogTitle = label,
            defaultHour = 20,
            defaultMinute = 0,
        )
    }
}

@Composable
internal fun DaySelector(
    day: LocalDate,
    onChange: (LocalDate) -> Unit,
    maxDay: LocalDate? = null,
    today: LocalDate = LocalDate.now(),
    modifier: Modifier = Modifier,
) {
    var picking by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val canGoNext = maxDay == null || day.isBefore(maxDay)
    val isToday = day == today
    val dateLabel = remember(day, today) {
        val wd = when (day.dayOfWeek) {
            java.time.DayOfWeek.MONDAY -> "周一"
            java.time.DayOfWeek.TUESDAY -> "周二"
            java.time.DayOfWeek.WEDNESDAY -> "周三"
            java.time.DayOfWeek.THURSDAY -> "周四"
            java.time.DayOfWeek.FRIDAY -> "周五"
            java.time.DayOfWeek.SATURDAY -> "周六"
            java.time.DayOfWeek.SUNDAY -> "周日"
        }
        val prefix = when (day) {
            today -> "今天 · "
            today.minusDays(1) -> "昨天 · "
            else -> ""
        }
        val yr = if (day.year != today.year) "${day.year}年" else ""
        "$prefix$yr${day.monthValue}月${day.dayOfMonth}日 $wd"
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(0.5.dp, colors.outlineVariant),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { onChange(day.minusDays(1)) },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ChevronLeft,
                    contentDescription = "前一天",
                    tint = colors.onSurface,
                    modifier = Modifier.size(20.dp),
                )
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { picking = true }
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.CalendarToday,
                    contentDescription = null,
                    tint = if (isToday) studio.terracotta else colors.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = dateLabel,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
            }

            if (!isToday && (maxDay == null || !today.isAfter(maxDay))) {
                TextButton(
                    onClick = { onChange(today) },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "回今天",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = studio.terracotta,
                    )
                }
            }

            IconButton(
                onClick = { if (canGoNext) onChange(day.plusDays(1)) },
                enabled = canGoNext,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "后一天",
                    tint = if (canGoNext) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.32f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }

    if (picking) {
        WarmStudioDatePickerDialog(
            initialDate = day,
            maxDate = maxDay,
            onConfirm = { picked ->
                onChange(picked)
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}
