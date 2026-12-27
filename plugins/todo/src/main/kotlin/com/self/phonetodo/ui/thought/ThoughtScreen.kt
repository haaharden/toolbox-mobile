package com.self.phonetodo.ui.thought

import com.self.phonetodo.ui.components.PinGlyph
import com.self.phonetodo.ui.components.AddGlyph
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.graphics.SolidColor
import com.self.phonetodo.ui.theme.LocalStudioColors
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.self.phonetodo.domain.ThoughtEngine
import com.self.phonetodo.model.Memo
import com.self.phonetodo.model.Thought
import com.self.phonetodo.model.ThoughtIdea
import androidx.compose.material3.FilterChip
import com.self.phonetodo.ui.components.SubtaskCheckbox
import com.self.phonetodo.ui.components.TodoPageLayout
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.components.TodoMotion
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun ThoughtScreen(
    thoughts: List<Thought>,
    tasks: IdeaTasks,
    nowMillis: Long,
    expandByDefault: Boolean,
    bottomPadding: Dp = 108.dp,
    onEditThought: (Thought) -> Unit,
    onTogglePin: (Thought) -> Unit,
    onCreateNew: () -> Unit,
    onSaveIdea: (String, ThoughtIdea?, String) -> Boolean,
    onDeleteIdea: (String, ThoughtIdea) -> Boolean,
    onTransferQuestion: (Memo, String?) -> Boolean,
    pendingQuestions: List<Memo> = emptyList(),
    archivedQuestions: List<Memo> = emptyList(),
    onAddQuestion: (String) -> Unit = {},
    onUpdateQuestion: (String, String) -> Unit = { _, _ -> },
    onArchiveQuestion: (String) -> Unit = {},
    onUnarchiveQuestion: (String) -> Unit = {},
    onDeleteQuestion: (String) -> Unit = {},
    creating: Boolean = false,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = LocalStudioColors.current
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val sorted = remember(thoughts) { ThoughtEngine.byActivity(thoughts) }
    val filtered = remember(sorted, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) sorted
        else sorted.filter {
            it.title.contains(q, ignoreCase = true) || it.content.contains(q, ignoreCase = true) ||
                it.ideas.any { idea -> ThoughtEngine.matchesIdea(idea, q) }
        }
    }
    var toggledIds by remember(expandByDefault) { mutableStateOf(setOf<String>()) }

    fun isExpanded(id: String): Boolean = (id in toggledIds) xor expandByDefault

    fun toggleExpand(id: String) {
        TodoHaptics.tick(view)
        toggledIds = if (id in toggledIds) toggledIds - id else toggledIds + id
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = TodoPageLayout.padding(bottomPadding, top = TodoPageLayout.top),
            verticalArrangement = Arrangement.spacedBy(TodoPageLayout.gap),
        ) {
            if (sorted.isEmpty()) {
                item(key = "thought_empty") {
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
                                .padding(horizontal = 24.dp, vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = colors.primaryContainer,
                                modifier = Modifier.size(44.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Lightbulb,
                                        contentDescription = null,
                                        tint = colors.onPrimaryContainer,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = "还没有思考主题",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.onSurface,
                            )
                            Text(
                                text = "可以让 Dot 记下聊出的结论，也可以自己新建主题。",
                                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                            Spacer(Modifier.height(18.dp))
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = colors.primary,
                                contentColor = colors.onPrimary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(20.dp))
                                    .clickable {
                                        TodoHaptics.confirm(view)
                                        onCreateNew()
                                    },
                            ) {
                                Text(
                                    text = "新建第一个主题",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.onPrimary,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                                )
                            }
                        }
                    }
                }
            } else {
                item(key = "thought_search") {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(TodoPageLayout.toolbarHeight),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = studio.surfaceSubtle,
                            contentColor = colors.onSurface,
                            border = BorderStroke(0.5.dp, colors.outlineVariant),
                            modifier = Modifier.weight(1f),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = colors.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    if (searchQuery.isEmpty()) {
                                        Text(
                                            text = "搜索主题、正文或来源",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = colors.onSurfaceVariant.copy(alpha = 0.72f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    BasicTextField(
                                        value = searchQuery,
                                        onValueChange = { searchQuery = it },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                                        cursorBrush = SolidColor(colors.primary),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(
                                        onClick = { searchQuery = "" },
                                        modifier = Modifier.size(24.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "清除搜索",
                                            tint = colors.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = colors.primary,
                            contentColor = colors.onPrimary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    TodoHaptics.confirm(view)
                                    onCreateNew()
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                AddGlyph(creating, null, Modifier.size(17.dp), colors.onPrimary)
                                Text(
                                    text = "新建主题",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.onPrimary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                if (filtered.isEmpty()) {
                    item(key = "thought_no_match") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = colors.surface,
                            contentColor = colors.onSurface,
                            border = BorderStroke(0.5.dp, colors.outlineVariant),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "没有找到与「${searchQuery.trim()}」匹配的思考记录。",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(18.dp),
                            )
                        }
                    }
                } else {
                    items(items = filtered, key = { it.id }) { thought ->
                        ThoughtCard(
                            thought = thought,
                            query = searchQuery.trim(),
                            tasks = tasks,
                            expanded = isExpanded(thought.id),
                            nowMillis = nowMillis,
                            onSaveIdea = { idea, text -> onSaveIdea(thought.id, idea, text) },
                            onDeleteIdea = { idea -> onDeleteIdea(thought.id, idea) },
                            onToggleExpand = { toggleExpand(thought.id) },
                            onEdit = {
                                TodoHaptics.tap(view)
                                onEditThought(thought)
                            },
                            onTogglePin = {
                                TodoHaptics.tick(view)
                                onTogglePin(thought)
                            },
                        )
                    }
                }
            }

            // Bottom: Pending Questions Section (一条条分开，勾选即归档)
            item(key = "pending_questions_card") {
                PendingQuestionsCard(
                    topics = sorted,
                    onTransfer = onTransferQuestion,
                    pending = pendingQuestions,
                    archived = archivedQuestions,
                    onAdd = onAddQuestion,
                    onUpdate = onUpdateQuestion,
                    onArchive = onArchiveQuestion,
                    onUnarchive = onUnarchiveQuestion,
                    onDelete = onDeleteQuestion,
                )
            }
        }
    }
}

@Composable
private fun PendingQuestionsCard(
    topics: List<Thought>,
    onTransfer: (Memo, String?) -> Boolean,
    pending: List<Memo>,
    archived: List<Memo>,
    onAdd: (String) -> Unit,
    onUpdate: (String, String) -> Unit,
    onArchive: (String) -> Unit,
    onUnarchive: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = LocalStudioColors.current
    var draft by rememberSaveable { mutableStateOf("") }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    var editingQuestion by remember { mutableStateOf<Memo?>(null) }
    var moving by remember { mutableStateOf<Memo?>(null) }
    moving?.let { question ->
        TransferQuestionDialog(question, topics, close = { moving = null }) { id ->
            onTransfer(question, id)
        }
    }

    fun submit() {
        val clean = draft.trim()
        if (clean.isEmpty()) return
        TodoHaptics.confirm(view)
        onAdd(clean)
        draft = ""
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(0.5.dp, colors.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(studio.surfaceSubtle)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "待思考的问题",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
                Text(
                    text = "${pending.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "勾选即归档",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant.copy(alpha = 0.75f),
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)

            // Quick add row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = studio.surfaceSubtle,
                    border = BorderStroke(0.5.dp, colors.outlineVariant),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (draft.isEmpty()) {
                            Text(
                                text = "记下一个待思考的问题…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        }
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                            cursorBrush = SolidColor(colors.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { submit() }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (draft.isNotBlank()) colors.primary else colors.surfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = draft.isNotBlank(), onClick = ::submit),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "添加待思考问题",
                        tint = if (draft.isNotBlank()) colors.onPrimary else colors.onSurfaceVariant,
                        modifier = Modifier.padding(9.dp).size(18.dp),
                    )
                }
            }

            if (pending.isEmpty()) {
                Text(
                    text = "暂无待思考问题",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                )
            } else {
                pending.forEachIndexed { idx, item ->
                    if (idx > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            thickness = 0.5.dp,
                            color = colors.outlineVariant,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SubtaskCheckbox(
                            checked = false,
                            onToggle = {
                                TodoHaptics.confirm(view)
                                onArchive(item.id)
                            },
                        )
                        Text(
                            text = item.content,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurface,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    TodoHaptics.tap(view)
                                    editingQuestion = item
                                }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                        )
                        TextButton(onClick = { moving = item }) { Text("转入主题") }
                        IconButton(
                            onClick = {
                                TodoHaptics.tap(view)
                                editingQuestion = item
                            },
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = "编辑",
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                        IconButton(
                            onClick = {
                                TodoHaptics.tick(view)
                                onDelete(item.id)
                            },
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "删除",
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            if (archived.isNotEmpty()) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            TodoHaptics.tick(view)
                            showArchived = !showArchived
                        }
                        .background(studio.surfaceSubtle.copy(alpha = 0.6f))
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "已归档 (${archived.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer { rotationZ = if (showArchived) 180f else 0f },
                    )
                }
                if (showArchived) {
                    archived.forEachIndexed { idx, item ->
                        if (idx > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                thickness = 0.5.dp,
                                color = colors.outlineVariant,
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SubtaskCheckbox(
                                checked = true,
                                onToggle = {
                                    TodoHaptics.tick(view)
                                    onUnarchive(item.id)
                                },
                            )
                            Text(
                                text = item.content,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                textDecoration = TextDecoration.LineThrough,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        TodoHaptics.tap(view)
                                        editingQuestion = item
                                    }
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                            )
                            IconButton(
                                onClick = {
                                    TodoHaptics.tap(view)
                                    editingQuestion = item
                                },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = "编辑",
                                    tint = colors.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                            IconButton(
                                onClick = {
                                    TodoHaptics.tick(view)
                                    onDelete(item.id)
                                },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "删除",
                                    tint = colors.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    editingQuestion?.let { target ->
        var editText by remember(target.id) { mutableStateOf(target.content) }
        val trimmed = editText.trim()
        val canSave = trimmed.isNotEmpty()
        WarmStudioAlertDialog(
            onDismissRequest = { editingQuestion = null },
            title = {
                Text(
                    text = if (target.archived) "编辑已归档问题" else "编辑待思考的问题",
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            text = {
                OutlinedTextField(
                    value = editText,
                    onValueChange = { editText = it },
                    placeholder = { Text("输入问题内容…") },
                    minLines = 2,
                    maxLines = 6,
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = canSave,
                    onClick = {
                        TodoHaptics.confirm(view)
                        if (trimmed != target.content.trim()) {
                            onUpdate(target.id, trimmed)
                        }
                        editingQuestion = null
                    },
                ) {
                    Text(
                        text = "保存",
                        fontWeight = FontWeight.SemiBold,
                        color = if (canSave) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.4f),
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { editingQuestion = null }) {
                    Text("取消", color = colors.onSurfaceVariant)
                }
            },
        )
    }
}

@Composable
private fun ThoughtCard(
    thought: Thought,
    query: String,
    tasks: IdeaTasks,
    expanded: Boolean,
    nowMillis: Long,
    onToggleExpand: () -> Unit,
    onSaveIdea: (ThoughtIdea?, String) -> Boolean,
    onDeleteIdea: (ThoughtIdea) -> Boolean,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val ideas = remember(thought.ideas) { thought.activeIdeas() }
    val draftCurrent = ThoughtEngine.draftIsCurrent(thought, ideas.firstOrNull())
    val matches = remember(ideas, query) { if (query.isBlank()) emptyList() else ideas.filter { ThoughtEngine.matchesIdea(it, query) } }
    val draftMatch = query.isNotBlank() && thought.content.contains(query, ignoreCase = true)
    var showDraft by rememberSaveable(thought.id, query) { mutableStateOf(false) }
    var capture by rememberSaveable(thought.id) { mutableStateOf("") }
    var quickAdd by rememberSaveable(thought.id) { mutableStateOf(false) }

    fun saveCapture(): Boolean {
        if (!onSaveIdea(null, capture)) return false
        capture = ""
        quickAdd = false
        showDraft = false
        return true
    }

    if (quickAdd) {
        IdeaDialog(thought.title, capture, { capture = it }, { quickAdd = false }, { saveCapture() })
    }
    val parsed = remember(thought.content) { ThoughtEngine.parseStructuredThought(thought.content) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = TodoMotion.SpringSnappy,
        label = "thoughtChevronRotation",
    )

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(
            width = if (thought.pinned) 0.85.dp else 0.5.dp,
            color = if (thought.pinned) {
                colors.primary.copy(alpha = 0.38f)
            } else {
                colors.outlineVariant
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = TodoMotion.SpringSizeSmooth),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header zone with top Pin & Edit triggers so long notes never require scrolling to bottom
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = thought.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                        maxLines = if (expanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = onTogglePin,
                        modifier = Modifier.size(32.dp),
                    ) {
                        PinGlyph(
                            thought.pinned, if (thought.pinned) colors.primary else colors.onSurfaceVariant,
                            Modifier.size(16.dp).semantics {
                                contentDescription = if (thought.pinned) "取消置顶" else "置顶"
                            },
                        )
                    }
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "编辑主题与整理稿",
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Box(
                        modifier = Modifier.size(28.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ExpandMore,
                            contentDescription = if (expanded) "收起思考" else "展开思考",
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier
                                .size(20.dp)
                                .graphicsLayer { rotationZ = chevronRotation },
                        )
                    }
                }

                if (!expanded) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            val preview = when {
                                matches.isNotEmpty() -> matches.first().content
                                draftMatch || draftCurrent -> thought.content
                                else -> ideas.firstOrNull()?.content.orEmpty()
                            }
                            if (preview.isNotBlank()) Text(
                                text = ThoughtEngine.previewLine(preview),
                                style = MaterialTheme.typography.bodyMedium, color = colors.onSurface,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                            val summary = when {
                                matches.isNotEmpty() -> "匹配 ${matches.size} 条想法"
                                draftMatch -> "匹配整理稿"
                                draftCurrent -> "当前认识 · 整理稿"
                                ideas.isNotEmpty() -> "当前认识 · ${ThoughtEngine.source(ideas.first().id)}"
                                else -> "暂无想法"
                            }
                            Text(
                                text = "$summary · " + formatThoughtMeta(thought.lastActivity(), nowMillis),
                                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { quickAdd = true }) {
                            Icon(Icons.Rounded.Add, null, modifier = Modifier.size(17.dp))
                            Text(if (capture.isBlank()) "记想法" else "继续写")
                        }
                    }
                }
            }

            if (expanded) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    thickness = 0.5.dp,
                    color = colors.outlineVariant,
                )

                val studio = LocalStudioColors.current
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IdeaComposer(capture, { capture = it }, ::saveCapture)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = !showDraft, onClick = { showDraft = false },
                            label = { Text("想法历程 ${ideas.size}") },
                        )
                        FilterChip(
                            selected = showDraft, onClick = { showDraft = true },
                            label = { Text(if (thought.content.isBlank()) "整理稿" else "整理稿 · 有内容") },
                        )
                    }
                    if (!showDraft) {
                        if (draftCurrent || draftMatch) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val label = if (draftCurrent) "当前认识" else "整理稿"
                                Text(
                                    "$label · ${thoughtTime(thought.contentAt ?: thought.updatedAt)}",
                                    style = MaterialTheme.typography.labelMedium, color = colors.primary, modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { showDraft = true }) { Text("查看整理稿") }
                            }
                            Text(thought.content.trim(), maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                        }
                        if (matches.isNotEmpty()) Text("找到 ${matches.size} 条想法", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                        if (ideas.isNotEmpty() || !draftCurrent) IdeaStream(
                            ideas = matches.ifEmpty { ideas },
                            topicId = thought.id,
                            current = if (draftCurrent) null else ideas.firstOrNull(),
                            tasks = tasks,
                            onEdit = { idea, text -> onSaveIdea(idea, text) },
                            onDelete = onDeleteIdea,
                        )
                    } else if (parsed.sections.isNotEmpty()) {
                        if (parsed.intro.isNotBlank()) {
                            SelectionContainer {
                                Text(
                                    text = parsed.intro,
                                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                        parsed.sections.forEach { sec ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = studio.surfaceSubtle,
                                border = BorderStroke(0.5.dp, colors.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(if (sec.body.isNotBlank()) studio.terracotta else colors.outlineVariant),
                                        )
                                        Text(
                                            text = sec.title,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.onSurface,
                                        )
                                    }
                                    if (sec.body.isNotBlank()) {
                                        SelectionContainer {
                                            Text(
                                                text = sec.body,
                                                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 23.sp),
                                                color = colors.onSurface,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else if (thought.content.isNotBlank()) {
                        SelectionContainer {
                            Text(
                                text = thought.content,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    lineHeight = 25.sp,
                                ),
                                color = colors.onSurface,
                            )
                        }
                    } else {
                        Text(
                            text = "把成熟的观点整理到这里，原始想法会保留。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    if (showDraft) {
                        TextButton(onClick = onEdit) { Text("编辑整理稿") }
                    }
                }
            }
        }
    }
}

private fun formatThoughtMeta(updatedAt: Long, nowMillis: Long): String {
    val zone = ZoneId.systemDefault()
    val updatedZoned = Instant.ofEpochMilli(updatedAt).atZone(zone)
    val nowZoned = Instant.ofEpochMilli(nowMillis).atZone(zone)
    val datePart = when {
        updatedZoned.toLocalDate() == nowZoned.toLocalDate() ->
            "今天 ${updatedZoned.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))}"
        updatedZoned.year == nowZoned.year ->
            "${updatedZoned.monthValue}月${updatedZoned.dayOfMonth}日"
        else ->
            "${updatedZoned.year}年${updatedZoned.monthValue}月${updatedZoned.dayOfMonth}日"
    }
    return datePart
}
