package com.self.phonetodo.ui.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.self.phonetodo.model.Plan
import com.self.phonetodo.ui.components.EditorSheetContainer
import com.self.phonetodo.ui.components.LocalEditorDraftFlushRegistry
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.warmStudioFilterChipColors
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors

internal data class PlanEditorResult(
    val initial: Plan,
    val title: String,
    val note: String,
    val stage: String,
    val pinned: Boolean,
)

@Composable
internal fun PlanDeleteConfirmDialog(
    target: Plan,
    plans: List<Plan>,
    onConfirmDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val view = LocalView.current
    val descendants = remember(plans, target.id) { PlanTreeHelper(plans).collectDescendantIds(target.id).size }
    val keep = target.stage == null && (target.weight == null || target.nowPlacement != null || target.laterPlacement != null)
    val detail = when {
        keep -> "下级内容会保留。"
        descendants > 0 -> "下级的 $descendants 项内容也会一并删除。"
        else -> ""
    }
    WarmStudioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除规划") },
        text = { Text("确定删除「${target.title}」吗？$detail") },
        confirmButton = {
            TextButton(onClick = {
                TodoHaptics.confirm(view)
                onConfirmDelete(target.id)
                onDismiss()
            }) { Text("删除", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** This edits only explicit source fields. Reading revisions live in the independent revision editor. */
@Composable
internal fun PlanEditorSheet(
    draft: Plan,
    themeStage: String = "now",
    onDismiss: () -> Unit,
    onSave: (PlanEditorResult) -> Boolean,
    onRequestDelete: (() -> Unit)?,
) {
    val initial = remember(draft.id) { draft }
    val creating = initial.id.isEmpty()
    var title by remember(initial) { mutableStateOf(initial.title) }
    var note by remember(initial) { mutableStateOf(initial.note) }
    var pinned by remember(initial) { mutableStateOf(initial.pinned) }
    var stage by remember(initial) { mutableStateOf(initial.stage ?: themeStage) }
    var closed by remember(initial) { mutableStateOf(false) }
    var error by remember(initial) { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme

    fun save(): Boolean {
        if (closed) return true
        val empty = creating && title.isBlank() && note.isBlank()
        val changed = title != initial.title || note != initial.note || pinned != initial.pinned
        if (!empty && title.isBlank()) {
            error = "请填写标题，或取消编辑。"
            return false
        }
        if (!empty && (creating || changed)) {
            val result = PlanEditorResult(initial, title.trim(), note.trim(), stage, pinned)
            if (!onSave(result)) {
                error = "保存失败，草稿已保留。"
                return false
            }
        }
        closed = true
        return true
    }

    val registry = LocalEditorDraftFlushRegistry.current
    val key = remember(initial) { Any() }
    val flush by rememberUpdatedState(::save)
    DisposableEffect(registry, key) {
        registry?.register(key) { check(flush()) }
        onDispose { registry?.unregister(key) }
    }
    EditorSheetContainer(
        topInsetPadding = 64.dp,
        surfaceModifier = Modifier.imePadding(),
        onAutoSaveAndClose = { controller ->
            if (!controller.isClosing && save()) controller.closeWithAnimation(onDismiss)
        },
        headerContent = { controller ->
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (creating) "新建规划" else "编辑原文", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    closed = true
                    controller.closeWithAnimation(onDismiss)
                }) { Text("取消", color = colors.onSurfaceVariant) }
            }
        },
        bodyContent = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    title, { title = it; error = null }, label = { Text("规划名称") },
                    modifier = Modifier.fillMaxWidth(), maxLines = 3, colors = warmStudioTextFieldColors(),
                )
                OutlinedTextField(
                    note, { note = it }, label = { Text("目标或备注") },
                    modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 10, colors = warmStudioTextFieldColors(),
                )
                if (creating) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("now" to "在做", "later" to "以后").forEach { (id, label) ->
                        FilterChip(stage == id, { stage = id }, { Text(label) }, colors = warmStudioFilterChipColors())
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("置顶", modifier = Modifier.weight(1f))
                    Switch(pinned, { pinned = it })
                }
                if (initial.readings.isNotEmpty()) Text(
                    "修改原文会保留已有整理。", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                )
                error?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        footerContent = { controller ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (onRequestDelete != null) TextButton(onClick = {
                    closed = true
                    controller.closeWithAnimation(onRequestDelete)
                }) { Text("删除", color = colors.error) }
                Button(modifier = Modifier.weight(1f), enabled = title.isNotBlank(), onClick = {
                    if (!controller.isClosing && save()) controller.closeWithAnimation(onDismiss)
                }) { Text("保存") }
            }
        },
    )
}
