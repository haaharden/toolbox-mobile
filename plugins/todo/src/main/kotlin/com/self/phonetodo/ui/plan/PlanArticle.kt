package com.self.phonetodo.ui.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.self.phonetodo.coordinators.PlanActions
import com.self.phonetodo.domain.PlanMove
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.matchingPlanStep
import com.self.phonetodo.domain.nextAction
import com.self.phonetodo.model.*
import com.self.phonetodo.ui.components.ReadingEditorDialog
import com.self.phonetodo.ui.components.ReadingHistory
import com.self.phonetodo.ui.components.byline
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.todo.maskTodoPreview

@Composable
internal fun PlanArticle(
    plan: Plan,
    featured: Boolean,
    revealed: Boolean,
    index: PlanReadingIndex,
    reveal: (Plan) -> Unit,
    todos: List<Todo>,
    actions: PlanActions?,
    privacyPeek: Boolean,
    openTodo: (Todo) -> Unit,
    edit: (Plan, String) -> Unit,
    delete: (Plan) -> Unit,
    send: (Plan, String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val studio = MaterialTheme.studioColors
    val reading = plan.currentReading
    val relatives = remember(plan, index) { index.relatives(plan) }
    val goal = reading?.summary ?: plan.note
    val progress = reading?.detail?.takeIf { it.isNotBlank() }
        ?: plan.milestones.lastOrNull { it.done }?.let { "已完成「${it.title}」" }
    val next = plan.nextAction
    val today = PlannerEngine.todayDayKey()
    val related = remember(plan, todos) {
        val ids = plan.readings.latestReading()?.links.orEmpty().toSet()
        todos.filter { it.planId == plan.id || it.id in ids }
    }
    val matching = remember(related, plan, next, today) {
        related.matchingPlanStep(plan.id, next, today, plan.readings.latestReading()?.links.orEmpty())
    }
    var editing by remember { mutableStateOf(false) }
    var source by remember(revealed) { mutableStateOf(revealed) }
    var links by remember(revealed) { mutableStateOf(revealed) }
    val save: (Long, ReadingRevision) -> Boolean = { expected, revision ->
        actions?.updateReading(plan.id, expected, revision) == true
    }

    Surface(Modifier.fillMaxWidth(), color = colors.surface, shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(when {
                    featured -> "重点规划"
                    plan.status == PlanStatus.ARCHIVED -> "已归档"
                    plan.isCompleted() -> "已完成"
                    plan.pinned -> "已置顶"
                    else -> plan.shelf.label
                }, color = studio.success, style = type.labelLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { editing = true }) {
                    Icon(Icons.Rounded.Edit, "修订整理", modifier = Modifier.size(19.dp), tint = colors.onSurfaceVariant)
                }
                PlanMenu(plan, actions, index.hasChildren(plan), edit, delete)
            }
            if (featured) Text(plan.title, style = type.headlineSmall, fontWeight = FontWeight.Bold, lineHeight = 34.sp,
                modifier = Modifier.padding(bottom = 10.dp))
            if (goal.isNotBlank()) {
                Text("目标", style = type.labelLarge, color = colors.onSurfaceVariant, modifier = Modifier.padding(bottom = 5.dp))
                SelectionContainer { Text(goal, style = type.bodyLarge, lineHeight = 27.sp, color = colors.onSurface) }
            }
            if (progress != null) {
                Spacer(Modifier.height(16.dp))
                Column(
                    Modifier.fillMaxWidth().background(studio.success.copy(alpha = .08f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text("进展", color = studio.success, style = type.labelLarge, fontWeight = FontWeight.Bold)
                    SelectionContainer { Text(progress, style = type.bodyMedium, lineHeight = 23.sp) }
                }
            }
            if (reading != null) Text(reading.byline() + if (plan.sourceVersion > reading.at) " · 原文有更新" else "",
                style = type.bodySmall, color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp))
            if (plan.shelf != PlanShelf.ENDED && next.isNotBlank()) {
                Spacer(Modifier.height(18.dp))
                HorizontalDivider(color = colors.outlineVariant)
                Text("下一步", style = type.labelLarge, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp))
                if (next != plan.title.trim()) {
                    Text(if (privacyPeek && matching != null) maskTodoPreview(next) else next,
                        style = type.titleMedium, lineHeight = 26.sp, modifier = Modifier.padding(top = 5.dp))
                }
                Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (matching == null) {
                        Button(onClick = { send(plan, next) }) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("放到今天")
                        }
                    } else {
                        OutlinedButton(onClick = { openTodo(matching) }) {
                            Text(if (matching.done) "今天已完成" else "查看待办")
                            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            val hasOriginal = relatives.isNotEmpty() || plan.readings.isNotEmpty() || plan.milestones.isNotEmpty() || plan.periodKey != null
            if (related.isNotEmpty() || hasOriginal) {
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(color = colors.outlineVariant)
            }
            if (related.isNotEmpty()) {
                Disclosure("关联待办 · ${related.size}", links) { links = !links }
                if (links) related.forEach { todo ->
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { openTodo(todo) }
                            .heightIn(min = 44.dp).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(if (todo.done) "✓  " else "○  ", color = studio.success)
                        Text(if (privacyPeek) maskTodoPreview(todo.text) else todo.text, style = type.bodyMedium, modifier = Modifier.weight(1f))
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = colors.onSurfaceVariant)
                    }
                }
            }
            if (hasOriginal) {
                Disclosure("查看原文与大纲", source) { source = !source }
                if (source) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (plan.note.isNotBlank()) SelectionContainer { Text(plan.note, style = type.bodyMedium, lineHeight = 23.sp) }
                    if (plan.periodKey != null) Text(plan.periodKey, style = type.labelLarge, color = colors.onSurfaceVariant)
                    plan.milestones.forEach { milestone ->
                        Text((if (milestone.done) "✓  " else "○  ") + milestone.title, style = type.bodyMedium)
                    }
                    relatives.forEach { relative ->
                        Row(
                            Modifier.fillMaxWidth().clickable(role = Role.Button) { reveal(relative) }.heightIn(min = 44.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(relative.title, style = type.bodyMedium, modifier = Modifier.weight(1f))
                            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "阅读关联规划", tint = colors.onSurfaceVariant)
                        }
                    }
                    TextButton(onClick = { edit(plan, plan.stage ?: "now") }) { Text("编辑原文") }
                }
            }
            ReadingHistory(plan.readings, plan.readingVersion, save, initiallyExpanded = revealed)
        }
    }
    if (editing) ReadingEditorDialog(plan.readings, plan.readingVersion, save, { editing = false }, forPlan = true)
}

@Composable
private fun Disclosure(label: String, expanded: Boolean, toggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = toggle).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f))
        Icon(if (expanded) Icons.Rounded.KeyboardArrowDown else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            if (expanded) "收起" else "展开", tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PlanMenu(
    plan: Plan,
    actions: PlanActions?,
    hasChildren: Boolean,
    edit: (Plan, String) -> Unit,
    delete: (Plan) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val ended = plan.shelf == PlanShelf.ENDED
    val stage = if (plan.stage == "next" || plan.stage == "later") "later" else "now"
    val destination = if (plan.shelf == PlanShelf.LATER) "now" else "later"
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreVert, "规划操作", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("编辑原文") }, onClick = { open = false; edit(plan, stage) })
            if (!ended) {
                DropdownMenuItem(text = { Text(if (plan.pinned) "取消置顶" else "置顶") }, onClick = {
                    open = false
                    actions?.updatePlan(plan.id) { it.copy(pinned = !it.pinned) }
                })
                if (!plan.isTheme && plan.nowPlacement == null && plan.laterPlacement == null && !hasChildren) {
                    DropdownMenuItem(text = { Text(if (destination == "now") "开始做" else "留到以后") }, onClick = {
                        open = false
                        if (plan.stage == null || stage == destination) {
                            actions?.updatePlan(plan.id) { it.copy(stage = destination, status = PlanStatus.ACTIVE) }
                        } else {
                            failed = actions?.movePlan(PlanMove(plan.id, stage, destination, keepPath = true)) == null
                            if (!failed && plan.status == PlanStatus.IDEA) {
                                actions?.updatePlan(plan.id) { it.copy(status = PlanStatus.ACTIVE) }
                            }
                        }
                    })
                }
                DropdownMenuItem(text = { Text("归档") }, onClick = {
                    open = false
                    actions?.updatePlan(plan.id) { it.copy(status = PlanStatus.ARCHIVED) }
                })
            }
            DropdownMenuItem(text = { Text(if (ended) "恢复规划" else "标记完成") }, onClick = {
                open = false
                when {
                    plan.status == PlanStatus.ARCHIVED -> actions?.updatePlan(plan.id) {
                        it.copy(status = if (it.done) PlanStatus.COMPLETED else PlanStatus.ACTIVE)
                    }
                    hasChildren && !ended -> confirm = true
                    else -> actions?.togglePlanDone(plan.id)
                }
            })
            DropdownMenuItem(text = { Text("删除", color = MaterialTheme.colorScheme.error) }, onClick = {
                open = false
                delete(plan)
            })
        }
    }
    if (confirm) WarmStudioAlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("完成这项规划？") },
        text = { Text("原有大纲中的下级规划也会按原规则一起完成。") },
        confirmButton = { TextButton(onClick = { confirm = false; actions?.togglePlanDone(plan.id) }) { Text("完成") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
    )
    if (failed) WarmStudioAlertDialog(
        onDismissRequest = { failed = false },
        title = { Text("未能移动规划") },
        text = { Text("原有大纲无法保留这条路径，规划仍在原处。") },
        confirmButton = { TextButton(onClick = { failed = false }) { Text("知道了") } },
    )
}
