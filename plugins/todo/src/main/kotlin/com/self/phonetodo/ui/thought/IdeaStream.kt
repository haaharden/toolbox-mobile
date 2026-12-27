package com.self.phonetodo.ui.thought

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.self.phonetodo.model.Memo
import com.self.phonetodo.model.Thought
import com.self.phonetodo.model.ThoughtIdea
import com.self.phonetodo.model.Todo
import com.self.phonetodo.domain.ThoughtEngine
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val ideaTime = DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm")
internal fun thoughtTime(at: Long): String = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(ideaTime)

internal class IdeaTasks(
    val byId: Map<String, Todo>,
    val privacyPeek: Boolean,
    val open: (Todo) -> Unit,
    val create: (String, ThoughtIdea) -> Unit,
)

@Composable
internal fun IdeaDialog(
    title: String,
    text: String,
    change: (String) -> Unit,
    close: () -> Unit,
    save: () -> Unit,
    editing: Boolean = false,
    stale: Boolean = false,
) {
    val focus = remember { FocusRequester() }
    WarmStudioAlertDialog(
        onDismissRequest = close,
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text, onValueChange = change,
                    placeholder = { Text("写下新想法…") },
                    isError = stale,
                    minLines = 3, maxLines = 8,
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                if (stale) Text("内容已更新，请复制草稿后重新打开。", color = MaterialTheme.colorScheme.error)
            }
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank() && !stale, onClick = save) { Text(if (editing) "保存" else "记下") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}

@Composable
internal fun IdeaStream(
    ideas: List<ThoughtIdea>,
    topicId: String,
    tasks: IdeaTasks,
    onEdit: (ThoughtIdea, String) -> Boolean,
    onDelete: (ThoughtIdea) -> Boolean,
) {
    val colors = MaterialTheme.colorScheme
    var limit by rememberSaveable { mutableIntStateOf(6) }
    ideas.take(limit).forEach { idea ->
        key(idea.id) {
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
            val source = idea.sourceLabel()
            val time = thoughtTime(idea.createdAt)
            Text(
                text = "$source · $time" + if (idea.updatedAt > idea.createdAt) " · 已编辑" else "",
                modifier = Modifier.padding(top = 14.dp, bottom = 6.dp),
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium,
            )
            SelectionContainer {
                Text(idea.content, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp), color = colors.onSurface)
            }
            IdeaActions(topicId, idea, tasks, onEdit, onDelete)
        }
    }
    if (ideas.size > limit) TextButton(onClick = { limit += 6 }) { Text("显示更早的想法") }
}

@Composable
internal fun IdeaActions(
    topicId: String,
    idea: ThoughtIdea,
    tasks: IdeaTasks,
    onEdit: (ThoughtIdea, String) -> Boolean,
    onDelete: (ThoughtIdea) -> Boolean,
) {
    val colors = MaterialTheme.colorScheme
    var edit by rememberSaveable { mutableStateOf<String?>(null) }
    var original by rememberSaveable { mutableStateOf("") }
    var revision by rememberSaveable { mutableStateOf(0L) }
    var deleting by rememberSaveable(idea) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { IdeaTask(topicId, idea, tasks) }
        IconButton(onClick = { original = idea.content; revision = idea.updatedAt; edit = idea.content }) {
            Icon(Icons.Rounded.Edit, "编辑想法", Modifier.size(17.dp), colors.onSurfaceVariant)
        }
        IconButton(onClick = { deleting = true }) {
            Icon(Icons.Rounded.DeleteOutline, "删除想法", Modifier.size(19.dp), colors.onSurfaceVariant)
        }
    }
    edit?.let { text ->
        IdeaDialog("编辑想法", text, { edit = it }, { edit = null }, {
            if (onEdit(idea.copy(updatedAt = revision, content = original), text)) edit = null
        }, editing = true, stale = idea.updatedAt != revision || idea.content != original)
    }
    if (deleting) WarmStudioAlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("删除这条想法？") },
        text = { Text("其他想法、整理历史和关联待办都会保留。") },
        confirmButton = {
            TextButton(onClick = { if (onDelete(idea)) deleting = false }) { Text("删除", color = colors.error) }
        },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("取消") } },
    )
}

@Composable
internal fun TransferQuestionDialog(question: Memo, topics: List<Thought>, close: () -> Unit, transfer: (String?) -> Boolean) {
    fun choose(id: String?) { if (transfer(id)) close() }
    WarmStudioAlertDialog(
        onDismissRequest = close,
        title = { Text("转为思考") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(question.content, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text("原文会保留在思考中，这条短记会自动归档。", style = MaterialTheme.typography.bodySmall)
                Button(onClick = { choose(null) }, modifier = Modifier.fillMaxWidth()) { Text("新建思考") }
                if (topics.isNotEmpty()) {
                    Text("补充到已有思考", style = MaterialTheme.typography.labelMedium)
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                        items(topics, key = { it.id }) { topic ->
                            TextButton(onClick = { choose(topic.id) }, modifier = Modifier.fillMaxWidth()) {
                                Text(topic.title, modifier = Modifier.fillMaxWidth(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("取消") } },
    )
}

@Composable
private fun IdeaTask(topicId: String, idea: ThoughtIdea, tasks: IdeaTasks) {
    val link = ThoughtEngine.ideaTask(topicId, idea.id)
    if (link.external || link.id in tasks.byId) {
        TaskLink(link.id, tasks)
    } else {
        TextButton(onClick = { tasks.create(topicId, idea) }) { Text("转为今日待办") }
    }
}

@Composable
internal fun TaskLink(id: String, tasks: IdeaTasks) {
    val task = tasks.byId[id]
    if (task == null || task.deletedAt != null) {
        Text(
            if (task != null) "关联待办已删除" else "关联待办尚未同步或已删除",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        TextButton(onClick = { tasks.open(task) }) {
            val title = if (tasks.privacyPeek) "查看关联待办" else task.text
            Text((if (task.done) "已完成" else "待办") + " · " + title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
