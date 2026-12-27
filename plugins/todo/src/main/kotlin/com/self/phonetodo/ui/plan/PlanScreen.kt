package com.self.phonetodo.ui.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.self.phonetodo.coordinators.PlanActions
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.Todo
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.model.currentReading
import com.self.phonetodo.ui.theme.studioColors

@Composable
internal fun PlanScreen(
    actions: PlanActions,
    data: TodoData,
    bottomPadding: Dp = 108.dp,
    privacyPeek: Boolean = false,
    openEntryId: String? = null,
    onEntryOpened: () -> Unit = {},
    openTodo: (Todo) -> Unit,
    onOpenPlanEditor: (Plan, String) -> Unit,
    onRequestDeletePlan: (Plan) -> Unit,
    send: (Plan, String) -> Unit,
) = PlanScreenContent(
    data, bottomPadding, actions, privacyPeek, openEntryId, onEntryOpened, openTodo, onOpenPlanEditor, onRequestDeletePlan, send,
)

@Composable
internal fun PlanScreenContent(
    data: TodoData,
    bottomPadding: Dp,
    actions: PlanActions? = null,
    privacyPeek: Boolean = false,
    openEntryId: String? = null,
    onEntryOpened: () -> Unit = {},
    openTodo: (Todo) -> Unit = {},
    onOpenPlanEditor: (Plan, String) -> Unit = { _, _ -> },
    onRequestDeletePlan: (Plan) -> Unit = {},
    send: (Plan, String) -> Unit = { _, _ -> },
) {
    val index = remember(data.plans) { PlanReadingIndex(data.plans) }
    val todos = remember(data.todos) { data.activeTodos() }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val studio = MaterialTheme.studioColors
    val scroll = rememberLazyListState()
    var shelf by rememberSaveable { mutableStateOf(PlanShelf.ACTIVE) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var revealed by rememberSaveable { mutableStateOf<String?>(null) }
    var showOutline by rememberSaveable { mutableStateOf(false) }
    var jump by remember { mutableStateOf<String?>(null) }
    val rows = remember(index, shelf, revealed) { index.items(shelf, revealed) }
    val focus = remember(data.stageFocus) {
        (listOf(data.stageFocus.text) + data.stageFocus.guardrails).filter(String::isNotBlank)
    }

    fun select(next: PlanShelf) {
        shelf = next
        expanded = null
        revealed = null
        showOutline = false
        jump = ""
    }

    fun reveal(plan: Plan) {
        shelf = plan.shelf
        expanded = plan.id
        revealed = plan.id
        jump = plan.id
    }

    LaunchedEffect(openEntryId) {
        if (openEntryId != null) {
            index.byId[openEntryId]?.let(::reveal)
            onEntryOpened()
        }
    }
    LaunchedEffect(jump, rows) {
        val target = jump ?: return@LaunchedEffect
        scroll.scrollToItem(rows.indexOfFirst { it.id == target }.coerceAtLeast(0))
        jump = null
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 10.dp).clip(RoundedCornerShape(16.dp))
                .background(studio.segmentTrack).padding(3.dp).selectableGroup(),
        ) {
            PlanShelf.entries.forEach { section ->
                val selected = shelf == section
                val count = index.items(section, revealed).size
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(13.dp))
                        .then(if (selected) Modifier.background(studio.segmentActive) else Modifier)
                        .selectable(selected, role = Role.Tab, onClick = { select(section) })
                        .heightIn(min = 44.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (count > 0) "${section.label}  $count" else section.label,
                        style = type.labelLarge, color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
        LazyColumn(
            state = scroll,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 4.dp, bottom = bottomPadding + 16.dp),
        ) {
            if (rows.isEmpty()) item("empty") {
                Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(when (shelf) {
                        PlanShelf.ACTIVE -> "这会儿没有正在推进的规划"
                        PlanShelf.LATER -> "暂时没有留到以后的事"
                        PlanShelf.ENDED -> "结束的规划会留在这里"
                    }, style = type.bodyLarge, color = colors.onSurfaceVariant)
                    if (shelf != PlanShelf.ENDED) TextButton(onClick = {
                        val stage = if (shelf == PlanShelf.ACTIVE) "now" else "later"
                        onOpenPlanEditor(Plan("", "", stage = stage, weight = "secondary"), stage)
                    }) {
                        Icon(Icons.Rounded.Add, null)
                        Text("新建规划")
                    }
                }
            }
            itemsIndexed(rows, key = { _, plan -> "plan/${plan.id}" }) { position, plan ->
                val featured = shelf == PlanShelf.ACTIVE && position == 0
                val open = featured || expanded == plan.id
                if (shelf == PlanShelf.ACTIVE && position == 1) {
                    Text("其他正在推进的事", style = type.labelLarge, color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, top = 26.dp, bottom = 6.dp))
                }
                if (!featured) {
                    if (position > 0) HorizontalDivider(color = colors.outlineVariant)
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) {
                            expanded = if (open) null else plan.id
                            if (!open) jump = plan.id
                        }.padding(horizontal = 4.dp, vertical = 17.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(plan.title, style = type.titleMedium, fontWeight = FontWeight.SemiBold)
                            if (!open) {
                                val preview = plan.currentReading?.summary ?: plan.note
                                if (preview.isNotBlank()) Text(preview, style = type.bodyMedium, color = colors.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Icon(if (open) Icons.Rounded.KeyboardArrowDown else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            if (open) "收起规划" else "阅读规划", tint = colors.onSurfaceVariant)
                    }
                }
                if (open) {
                    PlanArticle(
                        plan, featured, revealed == plan.id, index, ::reveal, todos, actions, privacyPeek,
                        openTodo, onOpenPlanEditor, onRequestDeletePlan, send,
                    )
                }
            }
            if (index.byId.isNotEmpty() || focus.isNotEmpty()) item("outline") {
                Spacer(Modifier.height(24.dp))
                HorizontalDivider(color = colors.outlineVariant)
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { showOutline = !showOutline }
                        .padding(horizontal = 4.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("原始大纲", style = type.labelLarge, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
                    Icon(if (showOutline) Icons.Rounded.KeyboardArrowDown else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        if (showOutline) "收起大纲" else "展开大纲", tint = colors.onSurfaceVariant)
                }
            }
            if (showOutline) {
                if (focus.isNotEmpty()) item("focus") {
                    Text(focus.joinToString("\n"), color = colors.onSurfaceVariant, style = type.bodyMedium,
                        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
                }
                index.outline.groupBy { it.section }.forEach { (label, entries) ->
                    item("section/$label") {
                        Text(label, color = studio.success, style = type.labelLarge,
                            modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 5.dp))
                    }
                    items(entries, key = { "source/$label/${it.plan.id}" }) { row ->
                        Row(
                            Modifier.fillMaxWidth().clickable(role = Role.Button) { reveal(row.plan) }
                                .padding(start = (4 + minOf(row.depth, 6) * 14).dp, top = 13.dp, bottom = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (row.plan.shelf == PlanShelf.ENDED) "✓  " else "·  ", color = studio.success)
                            Text(row.plan.title, style = type.bodyMedium, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}
