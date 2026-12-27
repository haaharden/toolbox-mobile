package com.self.phonetodo.ui.journal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.model.DailyReflectionCheckin
import com.self.phonetodo.model.JournalEntry
import com.self.phonetodo.model.ReflectionTopic
import com.self.phonetodo.ui.components.TodoPageLayout
import com.self.phonetodo.ui.components.WarmStudioDatePickerDialog
import com.self.phonetodo.ui.components.applePress
import com.self.phonetodo.ui.theme.studioColors
import java.time.LocalDate

internal class ReflectionDay(
    topics: List<ReflectionTopic>,
    entries: List<JournalEntry>,
    val checkin: DailyReflectionCheckin? = null,
) {
    val latest = entries.filter { it.topicId != null }.groupBy { it.topicId }
        .mapValues { (_, revisions) -> revisions.maxBy { it.updatedAt } }
    val visibleTopics = topics.filter { !it.archived || it.id in latest }
    val history = entries.filter { entry ->
        !entry.id.startsWith("daily-thought:") && topics.none { it.id == entry.topicId } &&
            (entry.content.isNotBlank() || entry.title.isNotBlank() || entry.tomorrowOneThing.isNotBlank() ||
                entry.mood != null || entry.energyLevel != null)
    }
    val records = (history + visibleTopics.mapNotNull { latest[it.id]?.takeIf { row -> row.content.isNotBlank() } })
        .sortedWith(compareByDescending<JournalEntry> { it.createdAt }.thenByDescending { it.updatedAt }.thenBy { it.id })
}

@Composable
internal fun ReflectionWeekNavigation(day: LocalDate, today: LocalDate, onSelect: (LocalDate) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val week = PlannerEngine.weekKeyOfDay(day.toString())
    val header = PlannerEngine.formatWeekHeader(week, today.toString())
    val canAdvance = week != PlannerEngine.weekKeyOfDay(today.toString())
    Row(Modifier.fillMaxWidth().height(TodoPageLayout.toolbarHeight), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onSelect(day.minusWeeks(1)) }) { Icon(Icons.Rounded.ChevronLeft, "前一周") }
        Column(
            Modifier.weight(1f).applePress { picking = true },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(header.title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.studioColors.terracotta)
            Text(header.subtitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        if (day != today) TextButton(onClick = { onSelect(today) }) { Text("回今天") }
        IconButton(enabled = canAdvance, onClick = { onSelect(minOf(day.plusWeeks(1), today)) }) {
            Icon(Icons.Rounded.ChevronRight, "后一周")
        }
    }
    if (picking) WarmStudioDatePickerDialog(
        initialDate = day, maxDate = today,
        onConfirm = { date ->
            onSelect(date)
            picking = false
        },
        onDismiss = { picking = false },
    )
}

@Composable
internal fun ReflectionWeekOverview(days: Map<String, ReflectionDay>, selectedDay: String, today: String, activityDays: Set<String> = emptySet(), onSelect: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    Surface(shape = RoundedCornerShape(16.dp), color = colors.surface, border = BorderStroke(0.5.dp, colors.outlineVariant)) {
        Row(Modifier.fillMaxWidth().padding(4.dp)) {
            days.entries.forEachIndexed { index, (key, day) ->
                val isSelected = key == selectedDay
                val isFuture = key > today
                val recorded = day.records.isNotEmpty() || day.checkin != null || key in activityDays
                Column(
                    Modifier.weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isSelected) colors.primaryContainer else colors.surface)
                        .applePress(enabled = !isFuture, scaleDown = 0.99f) { onSelect(key) }
                        .semantics {
                            selected = isSelected
                            if (recorded) stateDescription = "有记录"
                        }
                        .heightIn(min = 48.dp).alpha(if (isFuture) 0.45f else 1f)
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        if (key == today) "今天" else "周" + "一二三四五六日"[index],
                        style = MaterialTheme.typography.labelSmall,
                        color = if (key == today) studio.terracotta else colors.onSurfaceVariant,
                    )
                    Text(key.takeLast(2).toInt().toString(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Box(Modifier.size(4.dp).background(if (recorded) studio.terracotta else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(50)))
                }
            }
        }
    }
}
