package com.self.phonetodo.ui.plan

import com.self.phonetodo.ui.components.CompletionTitle
import com.self.phonetodo.ui.components.AddGlyph
import com.self.phonetodo.ui.components.TodoMotion
import com.self.phonetodo.ui.components.PinDrawing
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.semantics.Role
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.self.phonetodo.domain.PlanMove
import com.self.phonetodo.domain.PlanMoveUndo
import com.self.phonetodo.domain.planMoveCount
import com.self.phonetodo.model.Plan
import com.self.phonetodo.ui.components.SubtaskCheckbox
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.theme.habitAccentColor
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.reward.LocalAutoPointsEnabled
import kotlinx.coroutines.delay


internal class PlanActions(
    val edit: (Plan, String) -> Unit,
    val delete: (Plan) -> Unit,
    val pin: (Plan, LaneId) -> Unit,
    val toggle: (String) -> Unit,
    val send: (Plan) -> Unit,
    val move: (PlanMove) -> PlanMoveUndo?,
    val undo: (PlanMoveUndo) -> Boolean,
)

@Composable
internal fun PlanBoard(
    plans: List<Plan>,
    lanes: Map<LaneId, PlanLane>,
    expandSubplans: Boolean,
    actions: PlanActions,
    header: @Composable () -> Unit,
    footer: @Composable () -> Unit,
) {
    val view = LocalView.current
    val scroll = rememberLazyListState()
    val drag = remember(scroll) { PlanDrag(scroll) }
    val originals = remember(plans) { plans.associateBy(Plan::id) }
    val collapse = remember(expandSubplans) { mutableStateMapOf<PlanRowId, Boolean>() }
    val visible by remember(lanes, collapse) {
        derivedStateOf {
            lanes.mapValues { (key, lane) ->
                lane.rows { collapse[PlanRowId(key, it.id)] ?: (!it.isTheme && !expandSubplans) }
            }
        }
    }
    val board = remember(visible) { BoardList(visible) }
    var menu by remember { mutableStateOf<PlanRowId?>(null) }
    var manager by remember { mutableStateOf<LaneId?>(null) }
    var reveal by remember { mutableStateOf<PlanRowId?>(null) }
    var highlight by remember { mutableStateOf<PlanRowId?>(null) }
    val landing = remember { Animatable(0f) }
    var undo by remember { mutableStateOf<PlanMoveUndo?>(null) }
    var feedback by remember { mutableStateOf("") }

    fun move(request: PlanMove) {
        val count = planMoveCount(plans, request)
        val result = if (count == 0) null else actions.move(request)
        if (result == null) {
            undo = null
            feedback = "位置已变化，请重新选择"
            menu = null
            return
        }
        val target = LaneId(request.to)
        menu = null
        undo = result
        feedback = "已移至${target.label} · $count 项"
        reveal = PlanRowId(target, request.id)
        TodoHaptics.confirm(view)
    }

    LaunchedEffect(undo, feedback) {
        if (feedback.isNotBlank()) {
            delay(if (undo == null) 2000 else 7000)
            feedback = ""
            undo = null
        }
    }
    LaunchedEffect(menu, lanes) {
        val row = menu ?: return@LaunchedEffect
        if (lanes[row.lane]?.byId?.containsKey(row.id) != true) menu = null
    }
    LaunchedEffect(reveal, lanes, board) {
        val row = reveal ?: return@LaunchedEffect
        val lane = lanes.getValue(row.lane)
        if (row.id !in lane.byId) return@LaunchedEffect
        for (parent in lane.ancestors(row.id)) collapse[PlanRowId(row.lane, parent.id)] = false
        collapse[row] = false
        val index = board.indexOf(row)
        if (index < 0) return@LaunchedEffect // Expansion will supply the next list.
        val info = scroll.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.key == board.cells[index].key }
        if (item == null || item.offset < 0 || item.offset + item.size > info.viewportEndOffset - item.size) {
            scroll.scrollToItem(index)
        }
        landing.snapTo(1f)
        highlight = row
        reveal = null
    }
    LaunchedEffect(highlight, reveal) {
        if (highlight != null && reveal == null) landing.animateTo(0f, TodoMotion.Settle)
    }
    LaunchedEffect(highlight) {
        if (highlight != null) { delay(1250); highlight = null }
    }

    Box(Modifier.fillMaxSize()) {
        DragViewport(drag, scroll, plans, lanes, board, { collapse[it] = false }, ::move, onInvalid = {
            undo = null
            feedback = "此处无法移动，请换个位置"
        }) {
            LazyColumn(Modifier.fillMaxSize(), state = scroll, userScrollEnabled = drag.source == null) {
                items(board.cells, key = { it.key }, contentType = { it.part }) { cell ->
                    val key = cell.lane
                    when {
                        cell.part == BoardPart.FOCUS -> Box(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) { header() }
                        cell.part == BoardPart.DRAFTS -> Column(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 56.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) { footer() }
                        key != null -> {
                            val lane = lanes.getValue(key)
                            PeriodCell(
                                cell, lane, lanes.getValue(key.opposite()), originals, drag, highlight, actions,
                                landing = { landing.value },
                                isCollapsed = { collapse[it] ?: (lane.byId[it.id]?.isTheme == false && !expandSubplans) },
                                toggle = { id, next -> collapse[id] = next },
                                moveMenu = { menu = it }, manage = { manager = key }, jump = { reveal = it },
                                add = { parent, theme ->
                                    parent?.let { collapse[PlanRowId(key, it.id)] = false }
                                    actions.edit(newChild(key, parent, theme), key.stage)
                                },
                            )
                        }
                    }
                }
            }
        }
        if (feedback.isNotEmpty() && drag.source == null) {
            Surface(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp), shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface) {
                Row(Modifier.padding(horizontal = 14.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(feedback, style = MaterialTheme.typography.labelLarge)
                    undo?.let { position ->
                        TextButton(onClick = {
                            feedback = if (actions.undo(position)) "已撤销移动" else "位置已变更，无法撤销"
                            undo = null
                        }) { Text("撤销", color = MaterialTheme.colorScheme.inversePrimary) }
                    }
                }
            }
        }
        manager?.let { key ->
            val lane = lanes.getValue(key)
            val themes = remember(lane) { lane.themeChoices(emptySet()) }
            BackHandler { manager = null }
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.padding(horizontal = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("管理主题 · ${key.label}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = {
                            manager = null
                            actions.edit(Plan(id = "", title = ""), key.stage)
                        }) { Text("新建主题") }
                        TextButton(onClick = { manager = null }) { Text("关闭") }
                    }
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        themes.rows { collapse[PlanRowId(key, it.id)] == true }.forEach { row ->
                            val plan = row.plan
                            val original = originals.getValue(plan.id)
                            val id = PlanRowId(key, plan.id)
                            val collapsed = collapse[id] == true
                            key(id) {
                                BoardRow(row, key, Modifier, shared = false, selected = false,
                                    collapsed = collapsed, childCount = themes.children[plan.id].orEmpty().size,
                                    onToggle = { collapse[id] = !collapsed },
                                    onEdit = { actions.edit(original, key.stage) }, onDone = {},
                                    onMove = { manager = null; menu = id }, onJump = {},
                                    onPin = { actions.pin(original, key) },
                                    onDelete = { actions.delete(original) }, onSend = {},
                                    onAdd = { theme ->
                                        collapse[id] = false
                                        actions.edit(newChild(key, plan, theme), key.stage)
                                    })
                            }
                        }
                        if (themes.plans.isEmpty()) Text("暂无主题", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        menu?.let { MovePlanMenu(it, lanes, plans, onDismiss = { menu = null }, onMove = ::move) }
    }
}

@Composable
private fun PeriodCell(
    cell: BoardCell,
    lane: PlanLane,
    other: PlanLane,
    originals: Map<String, Plan>,
    drag: PlanDrag,
    highlight: PlanRowId?,
    actions: PlanActions,
    landing: () -> Float,
    isCollapsed: (PlanRowId) -> Boolean,
    toggle: (PlanRowId, Boolean) -> Unit,
    moveMenu: (PlanRowId) -> Unit,
    manage: () -> Unit,
    jump: (PlanRowId) -> Unit,
    add: (Plan?, Boolean) -> Unit,
) {
    val key = lane.key
    val compact = key.stage == "later"
    val studio = MaterialTheme.studioColors
    val colors = MaterialTheme.colorScheme
    val drop = drag.target?.drop?.takeIf { it.move.to == key.stage }
    val active = drag.source != null
    val quiet = colors.onSurfaceVariant
    val tint = studio.terracotta.copy(alpha = .13f)
    val shape = when (cell.part) {
        BoardPart.PERIOD -> RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
        BoardPart.ROOT -> RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
        else -> RoundedCornerShape(0.dp)
    }
    val modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp)
        .background(if (compact) studio.surfaceSubtle else Color.Transparent, shape).padding(horizontal = 2.dp)
    when (cell.part) {
        BoardPart.PERIOD -> Row(modifier.heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
            val count = remember(lane) { lane.plans.count { !it.isTheme } }
            Text(key.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                color = if (compact && drop?.kind != DropKind.PERIOD) quiet else studio.terracotta,
                modifier = Modifier.background(if (drop?.kind == DropKind.PERIOD) tint else Color.Transparent,
                    RoundedCornerShape(6.dp)).padding(horizontal = 4.dp, vertical = 3.dp))
            Text("$count", style = MaterialTheme.typography.labelSmall, maxLines = 1,
                color = quiet, modifier = Modifier.weight(1f))
            if (active) {
                if (drag.source?.lane != key) Text("保留路径", style = MaterialTheme.typography.labelSmall, color = quiet)
                Box(Modifier.width(72.dp).padding(start = 4.dp).background(
                    if (drop?.kind == DropKind.ROOT) tint else Color.Transparent, RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center) {
                    Text("↳ 顶层", style = MaterialTheme.typography.labelSmall, color = studio.terracotta)
                }
            } else Box {
                var show by remember { mutableStateOf(false) }
                SmallAction(Icons.Rounded.Add, "添加${key.label}主题或规划", open = show) { show = true }
                DropdownMenu(expanded = show, onDismissRequest = { show = false }) {
                    DropdownMenuItem(text = { Text("新建主题") }, onClick = { show = false; add(null, true) })
                    DropdownMenuItem(text = { Text("新建自由规划") }, onClick = { show = false; add(null, false) })
                    DropdownMenuItem(text = { Text("管理主题") }, onClick = { show = false; manage() })
                }
            }
        }
        BoardPart.ROW -> {
            val row = requireNotNull(cell.row)
            val plan = row.plan
            val id = PlanRowId(key, plan.id)
            val original = originals.getValue(plan.id)
            val children = lane.children[plan.id].orEmpty()
            BoardRow(
                row = row, lane = key,
                modifier = if (highlight == id && !active) modifier.graphicsLayer {
                    translationY = -3.dp.toPx() * landing()
                } else modifier,
                shared = plan.isTheme && other.byId[plan.id]?.isTheme == true,
                selected = highlight == id || drag.source == id ||
                    (drop?.kind == DropKind.INTO && drop.move.parentId == plan.id),
                collapsed = isCollapsed(id), childCount = children.size,
                onToggle = { toggle(id, !isCollapsed(id)) },
                onEdit = { actions.edit(original, key.stage) },
                onDone = { actions.toggle(original.id) },
                onMove = { moveMenu(id) },
                onJump = { jump(PlanRowId(other.key, id.id)) },
                onPin = { actions.pin(original, key) },
                onDelete = { actions.delete(original) },
                onSend = { actions.send(original) },
                onAdd = { add(plan, it) },
            )
        }
        BoardPart.ROOT -> Box(modifier.height(if (lane.plans.isEmpty()) 34.dp else 8.dp),
            contentAlignment = Alignment.CenterStart) {
            if (active && lane.plans.isEmpty()) Text("↳ 顶层", style = MaterialTheme.typography.labelSmall,
                color = if (drop?.kind == DropKind.ROOT) studio.terracotta else quiet,
                modifier = Modifier.background(if (drop?.kind == DropKind.ROOT) tint else Color.Transparent,
                    RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 2.dp))
            else if (lane.plans.isEmpty()) Text("暂无规划", style = MaterialTheme.typography.labelSmall,
                color = quiet, modifier = Modifier.padding(start = 4.dp))
        }
        else -> Unit
    }
}

@Composable
private fun SmallAction(
    icon: ImageVector, label: String,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant, open: Boolean = false, onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    val color by animateColorAsState(if (hover) MaterialTheme.studioColors.terracotta else tint,
        tween(100), label = "hover")
    Box(Modifier.size(28.dp, 34.dp).clickable(interaction, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        if (icon == Icons.Rounded.Add) AddGlyph(open, label, Modifier.size(17.dp), color)
        else Icon(icon, label, Modifier.size(17.dp), color)
    }
}

@Composable
private fun BoardRow(
    row: PlanRow, lane: LaneId, modifier: Modifier, shared: Boolean, selected: Boolean,
    collapsed: Boolean, childCount: Int, onToggle: () -> Unit, onEdit: () -> Unit,
    onDone: () -> Unit, onMove: () -> Unit, onJump: () -> Unit, onPin: () -> Unit,
    onDelete: () -> Unit, onSend: () -> Unit, onAdd: (Boolean) -> Unit,
) {
    val plan = row.plan
    val studio = MaterialTheme.studioColors
    val colors = MaterialTheme.colorScheme
    val theme = plan.isTheme
    val compact = lane.stage == "later"
    val done = plan.isCompleted()
    val pinned = row.depth == 0 && plan.pinned
    val line = if (studio.isDark) Color(0xFF4C4942) else Color(0xFFD5D0C8)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val accent = habitAccentColor(plan.color, studio.isDark, studio.terracotta)
    val textColor by animateColorAsState(when {
        selected -> studio.terracotta
        done -> colors.onSurfaceVariant.copy(alpha = .66f)
        hovered || !theme -> colors.onSurface
        pinned -> accent
        else -> colors.onSurfaceVariant
    }, tween(150), label = "plan title")
    val showPoints = LocalAutoPointsEnabled.current
    val detail = buildList {
        if (plan.milestones.isNotEmpty()) add("里程碑 ${plan.milestones.count { it.done }}/${plan.milestones.size}")
        if (showPoints && plan.rewardPoints != 0) add("${plan.rewardPoints} 分")
    }.joinToString(" · ")
    val shift = lane.indent(row.depth)
    Row(modifier.fillMaxWidth().heightIn(min = 38.dp).hoverable(interaction)
        .drawBehind {
            if (row.depth == 0) return@drawBehind
            val step = lane.indent(1).dp.toPx()
            val x = shift.dp.toPx() - step / 2f
            val stroke = .8.dp.toPx()
            row.guides.forEachIndexed { i, through ->
                val guide = x - (row.guides.size - i) * step
                if (through && guide > 0) drawLine(line, Offset(guide, 0f), Offset(guide, size.height), stroke)
            }
            val mid = size.height / 2f
            drawLine(line, Offset(x, 0f), Offset(x, if (row.last) mid else size.height), stroke)
            drawLine(line, Offset(x, mid), Offset(x + step, mid), stroke)
        }.padding(start = shift.dp), verticalAlignment = Alignment.CenterVertically) {
        if (theme) {
            val rotation by animateFloatAsState(if (collapsed || childCount == 0) 0f else 90f, TodoMotion.Settle, label = "branch")
            Box(Modifier.size(if (compact) 21.dp else 28.dp, 36.dp)
                .clickable(enabled = childCount > 0, onClick = onToggle), contentAlignment = Alignment.Center) {
                Icon(if (childCount == 0) Icons.Rounded.FiberManualRecord else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    if (childCount == 0) "主题" else if (collapsed) "展开" else "折叠",
                    Modifier.size(if (childCount == 0) 7.dp else 18.dp).rotate(rotation),
                    tint = if (hovered) studio.terracotta else accent)
            }
        } else SubtaskCheckbox(done, onDone, Modifier.width(if (compact) 25.dp else 32.dp))
        Column(Modifier.weight(1f).clickable(remember { MutableInteractionSource() }, indication = null, onClick = onEdit)
            .padding(vertical = 5.dp)) {
            CompletionTitle(plan.title, done, color = textColor, style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                fontWeight = if (theme) FontWeight.SemiBold else FontWeight.Normal, maxLines = if (compact) 3 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.background(if (selected) studio.terracotta.copy(alpha = .12f) else Color.Transparent, RoundedCornerShape(5.dp)))
            if (!theme && plan.note.isNotBlank()) Text(plan.note, style = MaterialTheme.typography.labelSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            if (theme && row.depth == 0) {
                val pin = animateFloatAsState(if (pinned) 1f else 0f, TodoMotion.Settle, label = "theme pin")
                if (pinned) Row(verticalAlignment = Alignment.CenterVertically) {
                    PinDrawing({ pin.value }, studio.terracotta, Modifier.size(13.dp))
                    Text("已置顶", style = MaterialTheme.typography.labelSmall, color = studio.terracotta)
                }
            }
        }
        if (!theme && childCount > 0) Text("$childCount", Modifier.clickable(onClick = onToggle).padding(4.dp))
        if (shared) SmallAction(if (compact) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward,
            if (compact) "定位当前同一主题" else "定位未来同一主题", onClick = onJump)
        if (theme) SmallAction(Icons.Rounded.Add, "新增下级规划") { onAdd(false) }
        Box {
            var menu by remember { mutableStateOf(false) }
            SmallAction(Icons.Rounded.MoreHoriz, "更多操作") { menu = true }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                @Composable fun action(label: String, click: () -> Unit) {
                    DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; click() })
                }
                action("移动到…", onMove)
                if (theme) {
                    action("新增规划") { onAdd(false) }
                    action("新增子主题") { onAdd(true) }
                    if (row.depth == 0) action(if (pinned) "取消置顶" else "置顶", onPin)
                } else action("发送到今天", onSend)
                action("编辑", onEdit)
                action(if (theme) "删除主题，保留下级" else "删除", onDelete)
            }
        }
    }
}
