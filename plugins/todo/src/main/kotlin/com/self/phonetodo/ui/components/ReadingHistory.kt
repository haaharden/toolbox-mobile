package com.self.phonetodo.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.self.phonetodo.model.ReadingRevision
import com.self.phonetodo.model.latestReading
import com.self.phonetodo.model.newestReading
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

private val timestamp = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日 · HH:mm")

internal fun ReadingRevision.byline(): String {
    val author = when {
        restoreOf != null -> "已还原"
        id.startsWith("local-") -> "手动整理"
        else -> "Dot 整理"
    }
    return "$author  ·  " + timestamp.format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))
}

private fun revision(
    expected: Long,
    links: List<String>,
    summary: String = "",
    detail: String = "",
    next: String = "",
    restoreOf: String? = null,
) = ReadingRevision(
    id = "local-${UUID.randomUUID()}",
    at = maxOf(System.currentTimeMillis(), expected + 1),
    summary = summary.trim(),
    detail = detail.trim(),
    next = next.trim(),
    links = links,
    restoreOf = restoreOf,
)

@Composable
internal fun ReadingHistory(
    readings: List<ReadingRevision>,
    expected: Long,
    onSave: (Long, ReadingRevision) -> Boolean,
    initiallyExpanded: Boolean = false,
) {
    if (readings.isEmpty()) return
    val sorted = remember(readings) { readings.sortedWith(newestReading) }
    val latest = sorted.first()
    var expanded by remember(initiallyExpanded) { mutableStateOf(initiallyExpanded) }
    var failed by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography

    fun restore(id: String) {
        failed = !onSave(expected, revision(expected, latest.links, restoreOf = id))
        if (!failed) expanded = false
    }

    Row(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { expanded = !expanded }.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("整理历史 · ${sorted.size}", style = type.labelLarge, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
        Icon(if (expanded) Icons.Rounded.KeyboardArrowDown else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = if (expanded) "收起" else "展开", tint = colors.onSurfaceVariant)
    }
    if (!expanded) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (failed) Text("内容已更新或保存失败，请重新查看后再试。", color = colors.error, style = type.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (latest.summary.isBlank()) "当前显示原文" else "原文和历次整理均会保留",
                style = type.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
            if (latest.summary.isNotBlank()) TextButton(onClick = { restore("@original") }) { Text("还原原文") }
        }
        sorted.forEachIndexed { index, item ->
            HorizontalDivider(color = colors.outlineVariant)
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(item.byline(), style = type.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
                if (index == 0) Text("当前", style = type.labelMedium, color = colors.primary)
                else if (item.summary.isNotBlank()) TextButton(onClick = { restore(item.id) }) { Text("还原此版") }
            }
            Text(item.summary.ifBlank { "显示原文" }, style = type.bodyMedium)
            if (item.detail.isNotBlank()) Text(item.detail, style = type.bodyMedium, color = colors.onSurfaceVariant)
            if (item.next.isNotBlank()) Text(item.next, style = type.bodyMedium, color = colors.primary)
        }
    }
}

@Composable
internal fun ReadingEditorDialog(
    readings: List<ReadingRevision>,
    expected: Long,
    onSave: (Long, ReadingRevision) -> Boolean,
    onDismiss: () -> Unit,
    forPlan: Boolean = false,
) {
    // Keep the opened snapshot: an incoming sync must never overwrite an in-progress edit.
    val original = remember { readings.latestReading() }
    val version = remember { expected }
    var summary by remember { mutableStateOf(original?.summary.orEmpty()) }
    var detail by remember { mutableStateOf(original?.detail.orEmpty()) }
    var next by remember { mutableStateOf(original?.next.orEmpty()) }
    var failed by remember { mutableStateOf(false) }
    val changed = original == null || summary.trim() != original.summary || detail.trim() != original.detail || next.trim() != original.next
    val tooLong = summary.trim().length > 1000 || detail.trim().length > 12000 || next.trim().length > 1000
    val stale = expected != version
    WarmStudioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (original?.summary.isNullOrBlank()) "添加整理" else "修订整理") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(summary, { summary = it }, label = { Text(if (forPlan) "目标" else "结论") },
                    minLines = 2, maxLines = 6, colors = warmStudioTextFieldColors())
                OutlinedTextField(detail, { detail = it }, label = { Text(if (forPlan) "进展" else "理由") },
                    minLines = 2, maxLines = 8, colors = warmStudioTextFieldColors())
                OutlinedTextField(next, { next = it }, label = { Text(if (forPlan) "下一步" else "还没想定的事") },
                    maxLines = 4, colors = warmStudioTextFieldColors())
                if (failed || stale) {
                    Text(if (stale) "内容已更新，请复制草稿后重新打开。" else "保存失败，草稿已保留。",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                } else if (tooLong) {
                    Text("首项和末项各限 1000 字，正文限 12000 字。",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                } else Text("保存为新版本，保留原文和历史。", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                enabled = summary.isNotBlank() && changed && !stale && !tooLong,
                onClick = {
                    val item = revision(version, original?.links.orEmpty(), summary, detail, next)
                    failed = !onSave(version, item)
                    if (!failed) onDismiss()
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
