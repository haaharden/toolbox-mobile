package com.self.phonetodo.ui.thought

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.self.phonetodo.model.Memo
import com.self.phonetodo.model.ReadingRevision
import com.self.phonetodo.model.Thought
import com.self.phonetodo.model.ThoughtIdea
import com.self.phonetodo.model.currentReading
import com.self.phonetodo.ui.components.AddGlyph
import com.self.phonetodo.ui.components.PinGlyph
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.components.TodoPageLayout
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.studioColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ThoughtScreen(
    thoughts: List<Thought>,
    tasks: IdeaTasks,
    bottomPadding: Dp = 108.dp,
    onEditThought: (Thought) -> Unit,
    onTogglePin: (Thought) -> Unit,
    onCreateNew: () -> Unit,
    onSaveIdea: (String, ThoughtIdea?, String) -> Boolean,
    onDeleteIdea: (String, ThoughtIdea) -> Boolean,
    onSaveReading: (String, Long, ReadingRevision) -> Boolean,
    onTransferQuestion: (Memo, String?) -> Boolean,
    pendingQuestions: List<Memo> = emptyList(),
    archivedQuestions: List<Memo> = emptyList(),
    onAddQuestion: (String) -> Unit = {},
    onUpdateQuestion: (String, String) -> Unit = { _, _ -> },
    onArchiveQuestion: (String) -> Unit = {},
    onUnarchiveQuestion: (String) -> Unit = {},
    onDeleteQuestion: (String) -> Unit = {},
    openEntryId: String? = null,
    openEntryQuery: String = "",
    onEntryOpened: () -> Unit = {},
) {
    val entries = remember(thoughts, pendingQuestions, archivedQuestions) {
        thoughtEntries(thoughts, pendingQuestions + archivedQuestions, includeArchived = true)
    }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var archive by rememberSaveable { mutableStateOf(false) }
    var capture by rememberSaveable { mutableStateOf<String?>(null) }
    val reading = entries.firstOrNull { it.key == selected }
    val listState = rememberLazyListState()
    val archiveState = rememberLazyListState()
    val view = LocalView.current

    fun closeReader() {
        selected = null
        query = ""
    }

    LaunchedEffect(openEntryId) {
        if (openEntryId != null) {
            selected = openEntryId
            query = openEntryQuery.trim()
            archive = entries.firstOrNull { it.key == openEntryId }?.memo?.archived == true
            onEntryOpened()
        }
    }
    BackHandler(enabled = reading != null || archive) {
        if (reading != null) closeReader() else archive = false
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxWidth()) {
            val thought = reading?.thought
            val memo = reading?.memo
            when {
                thought != null -> key(thought.id, query) {
                    ThoughtReader(
                        thought = thought,
                        query = query,
                        tasks = tasks,
                        bottomPadding = bottomPadding,
                        back = ::closeReader,
                        pin = { onTogglePin(thought) },
                        edit = { onEditThought(thought) },
                        saveIdea = { idea, text -> onSaveIdea(thought.id, idea, text) },
                        deleteIdea = { onDeleteIdea(thought.id, it) },
                        saveReading = { expected, revision -> onSaveReading(thought.id, expected, revision) },
                    )
                }
                memo != null -> key(memo.id) {
                    NoteReader(
                        note = memo,
                        topics = entries.mapNotNull { it.thought },
                        bottomPadding = bottomPadding,
                        back = ::closeReader,
                        update = { onUpdateQuestion(memo.id, it) },
                        archive = {
                            if (memo.archived) onUnarchiveQuestion(memo.id) else onArchiveQuestion(memo.id)
                            closeReader()
                        },
                        delete = { onDeleteQuestion(memo.id); closeReader() },
                        transfer = { topicId ->
                            val ok = onTransferQuestion(memo, topicId)
                            if (ok) {
                                val id = topicId ?: "topic:" + memo.id + ":" + memo.updatedAt
                                selected = "thought:" + id
                                query = ""
                                archive = false
                            }
                            ok
                        },
                    )
                }
                else -> {
                    val visible = remember(entries, archive) { entries.filter { (it.memo?.archived == true) == archive } }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (archive) {
                            TextButton(onClick = { archive = false }) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, Modifier.size(19.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("返回思考")
                            }
                            Spacer(Modifier.weight(1f))
                            Text("已归档", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(end = 8.dp))
                        } else {
                            if (archivedQuestions.isNotEmpty()) {
                                TextButton(onClick = { archive = true }) {
                                    Text("已归档", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { capture = "" }) { Text("记一笔") }
                            Spacer(Modifier.width(6.dp))
                            Button(onClick = onCreateNew) {
                                AddGlyph(false, null)
                                Spacer(Modifier.width(5.dp))
                                Text("写思考")
                            }
                        }
                    }
                    LazyColumn(
                        state = if (archive) archiveState else listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = TodoPageLayout.padding(bottomPadding),
                    ) {
                        if (visible.isEmpty()) {
                            item {
                                Column(Modifier.padding(horizontal = 10.dp, vertical = 30.dp)) {
                                    Text(
                                        if (archive) "没有已归档的短记" else "从一个想法开始",
                                        style = MaterialTheme.typography.headlineSmall,
                                    )
                                    if (!archive) Text(
                                        "和 Dot 聊完，让它把结论记在这里。还没想定的事也可以先记一笔。",
                                        modifier = Modifier.padding(top = 10.dp),
                                        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        itemsIndexed(visible, key = { _, entry -> entry.key }) { index, entry ->
                            EntryRow(entry, featured = index == 0 && entry.thought != null) {
                                TodoHaptics.tick(view)
                                query = ""
                                selected = entry.key
                            }
                        }
                    }
                }
            }
        }
    }
    capture?.let { text ->
        IdeaDialog("记一笔", text, { capture = it }, { capture = null }, {
            onAddQuestion(text)
            capture = null
        })
    }
}

private val entryDate = DateTimeFormatter.ofPattern("yyyy年M月d日")

@Composable
private fun EntryRow(entry: ThoughtEntry, featured: Boolean, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val accent = MaterialTheme.studioColors.success
    val date = remember(entry.at) { entryDate.format(Instant.ofEpochMilli(entry.at).atZone(ZoneId.systemDefault())) }
    Column(Modifier.fillMaxWidth().clickable(onClick = open).padding(horizontal = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(top = 15.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (entry.thought?.pinned == true) {
                PinGlyph(true, accent, Modifier.size(15.dp).semantics { contentDescription = "已置顶" })
                Spacer(Modifier.width(6.dp))
            }
            Text(
                entry.byline,
                style = type.labelLarge,
                color = if (entry.thought?.currentReading == null) colors.onSurfaceVariant else accent,
            )
            Spacer(Modifier.weight(1f))
            Text(date, style = type.bodySmall, color = colors.onSurfaceVariant)
        }
        val titleStyle = when {
            featured -> type.headlineSmall.copy(fontWeight = FontWeight.SemiBold, lineHeight = 32.sp)
            entry.memo != null -> type.bodyLarge.copy(fontSize = 17.sp, lineHeight = 26.sp)
            else -> type.titleLarge.copy(lineHeight = 28.sp)
        }
        Text(entry.title, style = titleStyle, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (entry.preview.isNotBlank()) Text(
            text = entry.preview, style = type.bodyLarge.copy(lineHeight = 25.sp),
            color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 5.dp),
            maxLines = if (featured) 3 else 2, overflow = TextOverflow.Ellipsis,
        )
        HorizontalDivider(Modifier.padding(top = 17.dp), thickness = 0.5.dp)
    }
}

@Composable
private fun NoteReader(
    note: Memo,
    topics: List<Thought>,
    bottomPadding: Dp,
    back: () -> Unit,
    update: (String) -> Unit,
    archive: () -> Unit,
    delete: () -> Unit,
    transfer: (String?) -> Boolean,
) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var editVersion by rememberSaveable { mutableStateOf(0L) }
    var deleting by rememberSaveable(note.updatedAt) { mutableStateOf(false) }
    var moving by rememberSaveable(note.updatedAt) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回思考") }
        Text(if (note.archived) "已归档" else "短记", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.weight(1f))
        IconButton(onClick = { editVersion = note.updatedAt; editing = note.content }) {
            Icon(Icons.Rounded.Edit, "编辑短记", Modifier.size(19.dp))
        }
        IconButton(onClick = { deleting = true }) { Icon(Icons.Rounded.DeleteOutline, "删除短记", Modifier.size(21.dp)) }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
        contentPadding = TodoPageLayout.padding(bottomPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                thoughtTime(note.contentAt ?: note.updatedAt), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            SelectionContainer {
                Text(
                    note.content, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 31.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!note.archived) Button(onClick = { moving = true }) { Text("转为思考") }
                TextButton(onClick = archive) { Text(if (note.archived) "移回思考列表" else "归档") }
            }
        }
    }
    editing?.let { text ->
        IdeaDialog("编辑短记", text, { editing = it }, { editing = null }, {
            update(text)
            editing = null
        }, editing = true, stale = note.updatedAt != editVersion)
    }
    if (moving) TransferQuestionDialog(note, topics, { moving = false }, transfer)
    if (deleting) WarmStudioAlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("删除这条短记？") },
        text = { Text(note.content, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        confirmButton = { TextButton(onClick = delete) { Text("删除", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("取消") } },
    )
}
