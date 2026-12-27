package com.self.phonetodo.ui.shell

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.self.phonetodo.model.ArticleData
import com.self.phonetodo.model.JournalData
import com.self.phonetodo.model.ThoughtData
import com.self.phonetodo.model.TodoData
import com.self.phonetodo.ui.theme.studioColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal enum class LibraryPanel { SEARCH, DOT }

@Composable
internal fun LibraryDialog(
    panel: LibraryPanel,
    todos: TodoData,
    thoughts: ThoughtData,
    journals: JournalData,
    articles: ArticleData,
    privacyPeek: Boolean,
    dotEnabled: Boolean,
    todoSync: Boolean,
    habitsSync: Boolean,
    mealsSync: Boolean,
    syncing: Boolean,
    lastSync: Long,
    onSync: () -> Unit,
    onDotEnabled: (Boolean) -> Unit,
    onOpenCloud: () -> Unit,
    dismiss: () -> Unit,
    onOpen: (LibraryHit, String) -> Unit,
) {
    val dot = panel == LibraryPanel.DOT
    val canSync = todoSync || habitsSync || mealsSync
    val library = remember(todos, thoughts, journals, articles, privacyPeek) {
        LibrarySearch(todos, thoughts, journals, articles, privacyPeek)
    }
    var input by rememberSaveable { mutableStateOf("") }
    val query = input.trim()
    var hits by remember(library, query) { mutableStateOf<List<LibraryHit>?>(null) }
    LaunchedEffect(library, query) {
        if (!dot && query.isNotEmpty()) delay(100)
        hits = withContext(Dispatchers.Default) { if (dot) library.recentDot() else library.find(query) }
    }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val colors = MaterialTheme.colorScheme
        val context = LocalContext.current
        Surface(Modifier.fillMaxSize(), color = colors.background) {
            Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().padding(end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = dismiss) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回")
                        }
                        Text(
                            if (dot) "Dot" else "全局搜索",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        if (dot && dotEnabled && canSync) {
                            TextButton(onClick = onSync, enabled = !syncing) {
                                Text(if (syncing) "同步中…" else "立即同步")
                            }
                        }
                    }
                    if (!dot && !privacyPeek) SearchField(input) { input = it }
                    val result = hits
                    LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                        if (dot) {
                            item {
                                DotInboxSettings(
                                    enabled = dotEnabled,
                                    todoSync = todoSync,
                                    habitsSync = habitsSync,
                                    mealsSync = mealsSync,
                                    lastSync = lastSync,
                                    onEnabled = onDotEnabled,
                                    onOpenCloud = { dismiss(); onOpenCloud() },
                                    copy = { copyDotInstructions(context) },
                                )
                            }
                            item { ListCaption("最近整理") }
                        }
                        when {
                            privacyPeek -> item { ListCaption("防窥简显已开启。回到待办，点眼睛图标恢复完整显示。") }
                            !dot && query.isEmpty() -> item { ListCaption("可搜索待办、规划、思考、回顾和文章。") }
                            result == null -> Unit
                            result.isEmpty() -> item {
                                ListCaption(if (dot) "暂无记录。Dot 整理的内容会在同步后显示。" else "没有匹配的内容，试试更短的关键词。")
                            }
                            else -> items(result) { hit -> HitRow(hit, query) { onOpen(hit, query) } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchField(input: String, onChange: (String) -> Unit) {
    val requester = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = input,
        onValueChange = onChange,
        singleLine = true,
        placeholder = { Text("输入标题或正文") },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = if (input.isEmpty()) null else {
            { IconButton({ onChange("") }) { Icon(Icons.Rounded.Close, "清空搜索") } }
        },
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).focusRequester(requester),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    )
    LaunchedEffect(Unit) { requester.requestFocus() }
}

@Composable
private fun ListCaption(text: String) {
    Text(
        text, style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
    )
}

@Composable
private fun HitRow(hit: LibraryHit, query: String, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val accent = MaterialTheme.studioColors.terracotta
    fun highlight(text: String) = buildAnnotatedString {
        append(text)
        if (query.isNotEmpty()) {
            val start = text.indexOf(query, ignoreCase = true)
            if (start >= 0) addStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold), start, start + query.length)
        }
    }
    Column(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(hit.label, style = MaterialTheme.typography.labelMedium, color = accent)
            if (hit.at > 0L) Text(shortDate(hit.at), style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant)
        }
        Text(highlight(hit.title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (hit.preview.isNotBlank()) {
            Text(highlight(hit.preview), style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = 20.dp), thickness = 0.5.dp, color = colors.outlineVariant)
}

private val dateTime = DateTimeFormatter.ofPattern("yyyy.MM.dd  HH:mm")
private fun shortDate(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(dateTime)

@Composable
private fun DotInboxSettings(
    enabled: Boolean,
    todoSync: Boolean,
    habitsSync: Boolean,
    mealsSync: Boolean,
    lastSync: Long,
    onEnabled: (Boolean) -> Unit,
    onOpenCloud: () -> Unit,
    copy: () -> Unit,
) {
    val selections = buildList {
        if (todoSync) add("待办、规划、思考")
        if (habitsSync) add("回顾")
        if (mealsSync) add("晚餐分析")
    }
    val canToggle = enabled || selections.isNotEmpty()
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(18.dp),
        color = colors.surface,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(enabled, enabled = canToggle, role = Role.Switch, onValueChange = onEnabled),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("在这台手机接收", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Switch(checked = enabled, onCheckedChange = null, enabled = canToggle)
            }
            val status = when {
                selections.isEmpty() -> "连接 Google Drive，选中「待办与规划」「习惯与回顾」或「饮食与照片」。"
                !enabled -> "开启后首次同步会创建 Google 文档「Toolbox Dot 收件箱」。把指令交给能编辑该文档的 Dot。"
                else -> "已选" + selections.joinToString("、")
            }
            Text(status, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            if (selections.isNotEmpty()) {
                Text(
                    if (mealsSync) "开启收件箱后，Dot 可将晚餐分析写回原餐次。自动分析需单独请 Dot 安排。"
                    else "如需回填晚餐分析，请同步「饮食与照片」，再单独请 Dot 安排自动分析。",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                )
            }
            if (enabled && lastSync > 0L) {
                Text("上次同步 " + shortDate(lastSync), style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = copy) { Text("复制给 Dot 的指令") }
                TextButton(onClick = onOpenCloud) { Text("云同步设置") }
            }
        }
    }
}

private fun copyDotInstructions(context: Context) {
    val message = runCatching {
        val instructions = context.assets.open("dot-preferences.txt").bufferedReader().use { it.readText() }
        require(instructions.isNotBlank())
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Dot 收件箱", instructions))
        "已复制，请粘贴给 Dot"
    }.getOrDefault("未能复制指令，请重试")
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
