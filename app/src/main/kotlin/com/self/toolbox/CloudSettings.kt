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
    }, cancel = cloud::cancel, choose = cloud::choose, disconnect = { cloud.choose(null) },
        retry = cloud::retry, retryDetails = cloud::retryDetails)
}

private fun date(at: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(at))
internal fun CloudState.syncSummary(): String = when {
    error != null -> "同步暂停"
    failed.isNotEmpty() -> failed.joinToString("、") { it.title } + "同步未完成"
    changes.isNotEmpty() -> "有更改待同步"
    rows.none { it.enabled } -> "已连接，尚未开启同步"
    rows.any { it.enabled && it.success == 0L } -> "等待首次同步"
    pendingExports.isNotEmpty() -> "数据已同步，云盘明细待更新"
    rows.any { it.enabled && it.handoffWarning != null } -> "数据已同步，交接未完成"
    else -> "已连接，自动同步已开启"
}

@Composable internal fun CloudPanel(state: CloudState, login: (Boolean) -> Unit, cancel: () -> Unit,
    choose: (Set<String>) -> Unit, disconnect: () -> Unit, retry: (String?, String?) -> Unit,
    retryDetails: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val enabled = state.rows.filter { it.enabled }.map { it.id }.toSet()
    var review by remember(state.review, state.connected, state.accountTag) { mutableStateOf(state.review) }
    val defaults = if (state.switching) emptySet() else enabled
    var selected by remember(state.review, state.connected, state.switching, state.accountTag) { mutableStateOf(defaults) }
    val tasks = state.rows.filter { it.id == "todo" || it.id == "habits" }
    val taskFailure = tasks.any { it.enabled && it.error != null }
    val taskDetails = tasks.any { it.enabled && it.detailsPending }
    var tasksOpen by remember(state.accountTag, taskFailure, taskDetails) { mutableStateOf(taskFailure || taskDetails) }
    var history by remember { mutableStateOf(false) }
    var preview by remember(state.accountTag) { mutableStateOf<Pair<CloudRow, Version>?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Google Drive", style = type.titleMedium, fontWeight = FontWeight.SemiBold)
        if (state.connected) Text("账号标识  " + (state.accountTag ?: "联网后核对"), style = type.labelLarge)
        Text(state.busy ?: when {
            !state.connected -> "在手机和电脑间同步待办、习惯与反思、饮食与照片、阅读。"
            review -> "选择同步内容，确认后开始合并"
            else -> state.syncSummary()
        }, style = type.bodyMedium, color = colors.onSurfaceVariant)
        state.error?.let { Text(it, style = type.bodyMedium, color = colors.error) }
        state.exporting?.let { Text(it, style = type.bodySmall, color = colors.onSurfaceVariant) }
        if (state.busy == "正在登录") TextButton(onClick = cancel) { Text("取消登录") }
        else if (!state.connected) Button(onClick = { login(false) }) { Text("连接 Google Drive") }
        else {
            if (review) Text((if (state.switching) "账号已变更。本机可能有上个账号的数据。" else "") +
                "确认后会先备份本机内容，再与账号 ${state.accountTag} 的 Toolbox 目录合并并自动同步所选数据。请留出与原件相当的空间。云盘内的文件未做端到端加密，其他获授权的应用也可能读取。",
                style = type.bodyMedium, color = colors.onSurfaceVariant)
            val count = tasks.count { it.id in (if (review) selected else enabled) }
            if (tasks.isNotEmpty()) {
                HorizontalDivider()
                TextButton(onClick = { tasksOpen = !tasksOpen }) {
                    val status = when {
                        taskFailure -> "需要重试"
                        taskDetails -> "明细待更新"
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
                            row.success > 0 -> "上次成功 ${date(row.success)}"
                            else -> "待首次同步"
                        }, style = type.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Switch(enabled = state.busy == null, checked = if (review) row.id in selected else row.enabled, onCheckedChange = { on ->
                        if (review) selected = if (on) selected + row.id else selected - row.id
                        else if (on) { selected = enabled + row.id; review = true }
                        else choose(enabled - row.id)
                    })
                }
                if (row.enabled && !review && row.error != null) {
                    Text(row.error, style = type.bodySmall, color = colors.error)
                    if (!state.needsLogin) TextButton(enabled = state.busy == null, onClick = { retry(row.id, null) }) { Text("重试${row.title}") }
                }
                if (row.enabled && !review && row.error == null && row.detailsPending && row.detailError != null) {
                    Text("数据已同步，云盘明细待更新。" + row.detailError, style = type.bodySmall, color = colors.onSurfaceVariant)
                    if (!state.needsLogin) TextButton(enabled = state.busy == null && state.exporting == null,
                        onClick = { retryDetails(row.id) }) { Text("重试明细") }
                }
                if (row.enabled && !review && row.handoffWarning != null) {
                    Text(row.handoffWarning, style = type.bodySmall, color = colors.onSurfaceVariant)
                    if (!state.needsLogin) TextButton(enabled = state.busy == null, onClick = { retry(row.id, null) }) { Text("重试交接") }
                }
            }
            if (review) {
                Button(enabled = selected.isNotEmpty() && state.busy == null, onClick = { choose(selected); review = false }) { Text("同意并同步") }
                TextButton(onClick = { review = false }) { Text("暂不开启") }
            } else {
                if (enabled.isEmpty()) Button(onClick = { selected = defaults; review = true }) { Text("选择同步内容") }
                else if (!state.needsLogin) Button(enabled = state.busy == null, onClick = { retry(null, null) }) { Text(if (state.needsRetry) "重试" else "立即同步") }
                TextButton(onClick = { history = !history }) { Text(if (history) "收起历史" else "历史与恢复") }
                if (history) {
                    Text("本机每项保留最近 20 份备份。首次同步成功后可恢复。", style = type.bodySmall)
                    state.rows.filter { it.enabled && it.success > 0 }.forEach { row -> row.history.forEach { version ->
                        TextButton(onClick = { preview = row to version }) { Text("预览${row.title} · ${date(version.time)}") }
                    } }
                }
                TextButton(onClick = { login(true) }) { Text("重新登录或换号") }
                TextButton(onClick = disconnect) { Text("断开连接，保留本机内容") }
            }
        }
    }
    preview?.let { (row, version) ->
        AlertDialog(onDismissRequest = { preview = null }, title = { Text("恢复${row.title}") },
            text = { Text("${date(version.time)}\n${version.detail}\n恢复前会再次备份，并更新已连接设备上这一项的内容。") },
            confirmButton = { TextButton(enabled = state.busy == null, onClick = { retry(row.id, version.digest); preview = null }) { Text("确认恢复") } },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("取消") } })
    }
}
