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
import androidx.compose.ui.platform.LocalFocusManager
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
internal fun IdeaComposer(text: String, change: (String) -> Unit, save: () -> Boolean) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = text,
        onValueChange = change,
        placeholder = { Text("关于这个主题，你有什么新想法？", style = MaterialTheme.typography.bodyMedium) },
        maxLines = 6,
        colors = warmStudioTextFieldColors(),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
        trailingIcon = {
            Button(
                enabled = text.isNotBlank(),
                onClick = { if (save()) focus.clearFocus() },
                modifier = Modifier.padding(end = 8.dp),
            ) { Text("记下") }
        },
    )
}

@Composable
internal fun IdeaDialog(title: String, text: String, change: (String) -> Unit, close: () -> Unit, save: () -> Unit, editing: Boolean = false) {
    val focus = remember { FocusRequester() }
    WarmStudioAlertDialog(
        onDismissRequest = close,
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            OutlinedTextField(
                value = text, onValueChange = change,
                placeholder = { Text("写下新想法…") },
                minLines = 3, maxLines = 8,
                colors = warmStudioTextFieldColors(),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = save) { Text(if (editing) "保存" else "记下") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}

@Composable
internal fun IdeaStream(
    ideas: List<ThoughtIdea>,
    topicId: String,
    current: ThoughtIdea?,
    tasks: IdeaTasks,
    onEdit: (ThoughtIdea, String) -> Boolean,
    onDelete: (ThoughtIdea) -> Boolean,
) {
    val colors = MaterialTheme.colorScheme
    var limit by rememberSaveable { mutableIntStateOf(6) }
    if (ideas.isEmpty()) {
        Text("可以手写想法，也可以让 Dot 把结论记到这个主题。", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
    ideas.take(limit).forEach { idea ->
        key(idea.id) {
            var edit by rememberSaveable { mutableStateOf<String?>(null) }
            var original by rememberSaveable { mutableStateOf(idea.content) }
            var revision by rememberSaveable { mutableStateOf(idea.updatedAt) }
            var deleting by rememberSaveable(idea) { mutableStateOf(false) }
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val time = thoughtTime(idea.createdAt)
                    val source = ThoughtEngine.source(idea.id)
                    if (idea == current) {
                        Text("当前认识", style = MaterialTheme.typography.labelLarge, color = colors.primary, modifier = Modifier.padding(end = 8.dp))
                    }
                    Text(
                        text = "$source · $time" + if (idea.updatedAt > idea.createdAt) " · 已编辑" else "",
                        modifier = Modifier.weight(1f), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium,
                    )
                    IconButton(onClick = { original = idea.content; revision = idea.updatedAt; edit = idea.content }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.Edit, "编辑想法", Modifier.size(16.dp), colors.onSurfaceVariant)
                    }
                    IconButton(onClick = { deleting = true }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.DeleteOutline, "删除想法", Modifier.size(17.dp), colors.onSurfaceVariant)
                    }
                }
                SelectionContainer {
                    Text(idea.content, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp), color = colors.onSurface)
                }
                val link = ThoughtEngine.ideaTask(topicId, idea.id)
                val task = tasks.byId[link.id]
                when {
                    task?.deletedAt != null || (task == null && link.external) ->
                        Text(
                            if (task != null) "关联待办已删除" else "关联待办尚未同步或已删除",
                            style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant,
                        )
                    task != null -> TextButton(onClick = { tasks.open(task) }) {
                        val title = if (tasks.privacyPeek) "查看关联待办" else task.text
                        Text((if (task.done) "已完成" else "待办") + " · " + title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    else -> TextButton(onClick = { tasks.create(topicId, idea) }) { Text("转为今日待办") }
                }
            }
            edit?.let { text ->
                IdeaDialog("编辑想法", text, { edit = it }, { edit = null }, {
                    if (onEdit(idea.copy(updatedAt = revision, content = original), text)) edit = null
                }, editing = true)
            }
            if (deleting) WarmStudioAlertDialog(
                onDismissRequest = { deleting = false },
                title = { Text("删除这条想法？") },
                text = { Text("整理稿、其他想法和关联待办都会保留。") },
                confirmButton = {
                    TextButton(onClick = { if (onDelete(idea)) deleting = false }) { Text("删除", color = colors.error) }
                },
                dismissButton = { TextButton(onClick = { deleting = false }) { Text("取消") } },
            )
        }
    }
    if (ideas.size > limit) TextButton(onClick = { limit += 6 }) { Text("显示更早的想法") }
}

@Composable
internal fun TransferQuestionDialog(question: Memo, topics: List<Thought>, close: () -> Unit, transfer: (String?) -> Boolean) {
    fun choose(id: String?) { if (transfer(id)) close() }
    WarmStudioAlertDialog(
        onDismissRequest = close,
        title = { Text("转入主题") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(question.content, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text("转入后会作为一条想法保存，原问题自动归档。", style = MaterialTheme.typography.bodySmall)
                Button(onClick = { choose(null) }, modifier = Modifier.fillMaxWidth()) { Text("转为新主题") }
                if (topics.isNotEmpty()) {
                    Text("归入已有主题", style = MaterialTheme.typography.labelMedium)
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
