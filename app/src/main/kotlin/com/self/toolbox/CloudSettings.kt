package com.self.toolbox

import android.accounts.AccountManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.self.toolbox.pluginapi.ImportMode
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.Date

@Composable internal fun CloudSettings(cloud: GoogleCloud) {
    val state by cloud.state.collectAsState()
    val authorization = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        cloud.result?.complete(it.data.takeIf { _ -> it.resultCode == android.app.Activity.RESULT_OK })
    }
    val account = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { reply ->
        reply.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)?.let { name -> cloud.login(name) { authorization.launch(it) } }
    }
    CloudPanel(state, login = { switch ->
        if (switch) account.launch(AccountManager.newChooseAccountIntent(null, null, arrayOf("com.google"), null, null, null, null))
        else cloud.login(null) { authorization.launch(it) }
    }, cancel = cloud::cancel, choose = { ids, imports -> cloud.choose(ids, requested = imports) }, disconnect = { cloud.choose(null, true) }, retry = cloud::retry,
        importSource = { id, mode -> cloud.choose(null, source = id to mode) })
}

private fun date(at: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(at))
internal fun CloudState.syncSummary(): String = when {
    error != null -> "同步暂停"
    failed.isNotEmpty() -> failed.joinToString("、") { it.title } + "同步未完成"
    changes.isNotEmpty() -> "有更改待同步"
    rows.none { it.enabled } -> "已连接，尚未开启同步"
    rows.any { it.enabled && it.success == 0L } -> "等待首次同步"
    else -> "已连接，自动同步已开启"
}

@Composable internal fun CloudPanel(state: CloudState, login: (Boolean) -> Unit, cancel: () -> Unit,
    choose: (Set<String>, Set<String>) -> Unit, disconnect: () -> Unit, retry: (String?, String?) -> Unit,
    importSource: (String, ImportMode) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val enabled = state.rows.filter { it.enabled }.map { it.id }.toSet()
    var review by remember(state.review, state.connected, state.accountTag) { mutableStateOf(state.review) }
    val defaults = when {
        state.switching -> emptySet()
        state.legacy -> enabled
        else -> enabled
    }
    var selected by remember(state.review, state.connected, state.switching, state.accountTag) { mutableStateOf(defaults) }
    val tasks = state.rows.filter { it.id == "todo" || it.id == "habits" }
    val taskFailure = tasks.any { it.enabled && it.error != null }
    var tasksOpen by remember(state.accountTag, taskFailure) { mutableStateOf(taskFailure) }
    var history by remember { mutableStateOf(false) }
    var imports by remember(state.accountTag, review) { mutableStateOf(emptySet<String>()) }
    var preview by remember(state.accountTag) { mutableStateOf<Pair<CloudRow, Version>?>(null) }
    var stopping by remember(state.accountTag) { mutableStateOf<CloudRow?>(null) }
    var source by remember(state.accountTag) { mutableStateOf<Pair<CloudRow, ImportMode>?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Google Drive", style = type.titleMedium, fontWeight = FontWeight.SemiBold)
        if (state.connected) Text("账号标识  " + (state.accountTag ?: "联网后核对"), style = type.labelLarge)
        Text(state.busy ?: when {
            !state.connected -> "同步待办、习惯与书架。饮食与照片仅在手机间同步。"
            review -> "选择同步内容，确认后开始合并"
            state.legacy && !state.needsRetry -> "旧隐藏资料等待核对，确认范围后迁入"
            else -> state.syncSummary()
        }, style = type.bodyMedium, color = colors.onSurfaceVariant)
        state.error?.let { Text(it, style = type.bodyMedium, color = colors.error) }
        if (state.busy == "正在登录") TextButton(onClick = cancel) { Text("取消登录") }
        else if (!state.connected) Button(onClick = { login(false) }) { Text("连接 Google Drive") }
        else {
            if (review) Text((if (state.switching) "账号已变更。本机可能有上个账号的数据。" else "") +
                "同意后会备份本机内容，核对对应隐藏区及勾选的旧来源，再与账号 ${state.accountTag} 合并并自动上传所选数据。普通私人目录可被其他已授权应用读取，未加密。备份需留出与原件相当的空间，旧资料只读保留。",
                style = type.bodyMedium, color = colors.onSurfaceVariant)
            val count = tasks.count { it.id in (if (review) selected else enabled) }
            if (tasks.isNotEmpty()) {
                HorizontalDivider()
                TextButton(onClick = { tasksOpen = !tasksOpen }) {
                    val status = when {
                        taskFailure -> "需要重试"
                        count == 0 -> "未开启"
                        count < tasks.size -> "部分开启"
                        else -> "已开启"
                    }
                    Text("待办　$status　" + if (tasksOpen) "收起" else "管理范围")
                }
            }
            state.rows.forEach { row ->
                if (row in tasks && !tasksOpen) return@forEach
                HorizontalDivider(color = colors.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(row.title, style = type.bodyLarge, fontWeight = FontWeight.Medium)
                        val scope = when (row.id) {
                            "todo" -> "分类、备忘、规划、想法和流水"
                            "habits" -> "打卡、日记、主题与提醒时间"
                            "meals" -> "记录、照片与已有分析"
                            "reader" -> "书架和进度，打开时下载正文"
                            else -> row.title
                        }
                        Text(when {
                            review || !row.enabled -> scope
                            row.migrating && (row.error != null || state.error != null) -> "迁移暂停，已保留本机内容"
                            row.migrating && state.busy != null -> "正在迁移，尚未切换"
                            row.success > 0 -> "上次成功 ${date(row.success)}"
                            else -> "待首次同步"
                        }, style = type.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Switch(enabled = state.busy == null, checked = if (review) row.id in selected else row.enabled, onCheckedChange = { on ->
                        if (review) selected = if (on) selected + row.id else selected - row.id
                        else if (on) { selected = enabled + row.id; review = true }
                        else if (row.migrating) stopping = row
                        else choose(enabled - row.id, emptySet())
                    })
                }
                if (review && row.id in selected && !row.enabled && row.mode != ImportMode.DONE) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(checked = row.id in imports, onCheckedChange = {
                            imports = if (it) imports + row.id else imports - row.id
                        })
                        Text(if (row.id == "reader") "另从原 WebDAV 只读迁入" else "另从原 GitHub 私库只读迁入", style = type.bodySmall)
                    }
                }
                if (row.enabled && !review && row.migrating) {
                    TextButton(onClick = { stopping = row }) { Text("取消迁移") }
                }
                if (row.enabled && !review && row.error != null) {
                    Text(row.error, style = type.bodySmall, color = colors.error)
                    if (!state.needsLogin) TextButton(enabled = state.busy == null, onClick = { retry(row.id, null) }) { Text("重试${row.title}") }
                }
                if (row.enabled && !review && row.optionalImport) {
                    if (row.mode == ImportMode.LOCAL) Text("旧饮食库未读，原库独有的照片与分析未合并。", style = type.bodySmall)
                    if (row.mode == ImportMode.INCLUDE) Text("旧饮食库待补导入", style = type.bodySmall)
                    if (row.mode != ImportMode.INCLUDE) TextButton(enabled = state.busy == null,
                        onClick = { source = row to ImportMode.INCLUDE }) { Text("补导入旧饮食库") }
                    if (row.mode != ImportMode.LOCAL && (row.migrating || row.mode == ImportMode.INCLUDE))
                        TextButton(onClick = { source = row to ImportMode.LOCAL }) { Text("仅合并本机与 Drive") }
                }
            }
            if (review) {
                Button(enabled = selected.isNotEmpty() && state.busy == null, onClick = { choose(selected, imports.intersect(selected)); review = false }) { Text("同意并同步") }
                TextButton(onClick = { review = false }) { Text("暂不开启") }
            } else {
                if (enabled.isEmpty() || state.legacy) Button(onClick = { selected = defaults; review = true }) { Text("选择同步内容") }
                else if (!state.needsLogin) Button(enabled = state.busy == null, onClick = { retry(null, null) }) { Text(if (state.needsRetry) "重试" else "立即同步") }
                TextButton(onClick = { history = !history }) { Text(if (history) "收起历史" else "历史与恢复") }
                if (history) {
                    Text("本机每项保留最近 20 份备份。迁移或补导入完成后可恢复。", style = type.bodySmall)
                    state.rows.filter { it.enabled && !it.migrating && it.mode != ImportMode.INCLUDE }.forEach { row -> row.history.forEach { version ->
                        TextButton(onClick = { preview = row to version }) { Text("预览${row.title} · ${date(version.time)}") }
                    } }
                }
                TextButton(onClick = { login(true) }) { Text("重新登录或换号") }
                TextButton(onClick = disconnect) { Text("断开连接，保留本机内容") }
            }
        }
    }
    stopping?.takeIf { row -> state.rows.any { it.id == row.id && it.migrating } }?.let { row ->
        AlertDialog(onDismissRequest = { stopping = null }, title = { Text("取消${row.title}迁移？") },
            text = { Text("保留本机、已上传的数据和旧来源配置。其他组仍在使用的旧文件会继续暂停。") },
            confirmButton = { TextButton(onClick = { stopping = null; choose(enabled - row.id, emptySet()) }) { Text("确认取消迁移") } },
            dismissButton = { TextButton(onClick = { stopping = null }) { Text("继续迁移") } })
    }
    source?.let { (row, mode) ->
        val local = mode == ImportMode.LOCAL
        AlertDialog(onDismissRequest = { source = null }, title = { Text(if (local) "仅合并本机与 Drive？" else "读取旧饮食库？") },
            text = { Text(if (local) "原仓库未读完，独有的照片与分析不会合并。原配置和文件会保留，稍后仍可补导入。"
                else "仅使用旧版保留的授权和仓库地址读取饮食资料。不会写入旧库或调用分析服务。") },
            confirmButton = { TextButton(onClick = { source = null; importSource(row.id, mode) }) {
                Text(if (local) "确认仅合并" else "确认读取") } },
            dismissButton = { TextButton(onClick = { source = null }) { Text("返回") } })
    }
    preview?.let { (row, version) ->
        AlertDialog(onDismissRequest = { preview = null }, title = { Text("恢复${row.title}") },
            text = { Text("${date(version.time)}\n${version.detail}\n恢复前会再次备份，并更新已连接设备上这一项的内容。") },
            confirmButton = { TextButton(enabled = state.busy == null, onClick = { retry(row.id, version.digest); preview = null }) { Text("确认恢复") } },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("取消") } })
    }
}
