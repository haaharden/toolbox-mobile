package com.self.toolbox

import com.self.toolbox.coreui.SyncGlyph
import android.accounts.AccountManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.self.toolbox.coreui.ToolboxTheme
import com.self.toolbox.coreui.toolboxSwitchColors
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
        retry = cloud::retry, retryDetails = cloud::retryDetails, refreshIdentity = cloud::refreshIdentity, showHistoryDetail = cloud::showHistoryDetail)
}

private fun date(at: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(at))
internal fun CloudState.syncSummary(): String = when {
    error != null -> "同步暂停"
    failed.isNotEmpty() -> failed.joinToString("、") { it.title } + "同步未完成"
    changes.isNotEmpty() -> "有更改待同步"
    rows.none { it.enabled } -> "已连接，尚未开启同步"
    rows.any { it.enabled && it.success == 0L } -> "等待首次同步"
    dotPending -> "数据已同步，Dot 收件箱待重试"
    pendingExports.isNotEmpty() -> "数据已同步，云盘明细待更新"
    else -> "已连接，自动同步已开启"
}

internal fun CloudState.accountCaption(): String? = when {
    !connected || needsLogin -> null
    else -> accountEmail ?: "邮箱暂不可用"
}

internal fun CloudState.shortStatus(): String = when {
    busy != null -> if (busy == "正在登录") "登录中" else "同步中"
    needsLogin -> "需登录"
    needsRetry -> "需重试"
    !connected -> "未连接"
    switching || review -> "待确认"
    rows.none { it.enabled } -> "未开启"
    changes.isNotEmpty() || rows.any { it.enabled && it.success == 0L } -> "待同步"
    pendingExports.isNotEmpty() -> "待处理"
    else -> "已同步"
}

@Composable
internal fun DriveAccountRow(state: CloudState, onClick: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val ext = ToolboxTheme.colors
    val link = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Row(
        link.fillMaxWidth().heightIn(min = 74.dp).padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).background(ext.warmSurface, CircleShape), contentAlignment = Alignment.Center) {
            val busy = (state.busy != null && state.busy != "正在登录") || state.exporting != null
            val failed = state.needsRetry || state.needsLogin || state.pendingExports.any { it.detailError != null }
            val success = state.shortStatus() == "已同步"
            SyncGlyph(
                busy = busy, cloud = true, success = success, failed = failed,
                tint = when {
                    busy -> ext.warm
                    failed -> colors.error
                    success -> ext.success
                    else -> ext.warm
                },
                modifier = Modifier.size(23.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Google Drive", style = type.titleMedium, fontWeight = FontWeight.SemiBold)
            state.accountCaption()?.let {
                Text(it, style = type.bodySmall, color = colors.onSurfaceVariant)
            }
            if (onClick == null && state.connected && !state.needsLogin && !state.review && !state.switching) {
                Text(state.busy ?: state.syncSummary(), style = type.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(8.dp))
        if (onClick != null) {
            val status = state.shortStatus()
            Text(status, style = type.labelMedium, color = when {
                state.needsLogin || state.needsRetry -> colors.error
                status == "已同步" -> ext.success
                else -> colors.onSurfaceVariant
            })
            Spacer(Modifier.width(4.dp))
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(19.dp), tint = colors.onSurfaceVariant)
        } else actions()
    }
}

@Composable
private fun AccountActions(state: CloudState, switch: () -> Unit, disconnect: () -> Unit, refresh: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreHoriz, "账号选项") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = RoundedCornerShape(14.dp)) {
            state.accountTag?.let {
                Text("跨端核对码  $it", Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider()
            }
            if (state.needsIdentity) DropdownMenuItem(text = { Text("刷新邮箱") }, onClick = { open = false; refresh() })
            DropdownMenuItem(text = { Text("切换账号") }, onClick = { open = false; switch() })
            DropdownMenuItem(text = { Text("断开连接", color = MaterialTheme.colorScheme.error) },
                onClick = { open = false; confirm = true })
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("断开 Google Drive？") },
        text = { Text("停止同步并保留本机和云端数据。") },
        confirmButton = { TextButton(onClick = { confirm = false; disconnect() }) { Text("断开") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
    )
}

@Composable
internal fun CloudPanel(
    state: CloudState, login: (Boolean) -> Unit, cancel: () -> Unit, choose: (Set<String>) -> Unit,
    disconnect: () -> Unit, retry: (String?, String?) -> Unit, retryDetails: (String) -> Unit,
    refreshIdentity: () -> Unit,
    showHistoryDetail: (String) -> Boolean = { true },
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val enabled = state.rows.filter { it.enabled }.map { it.id }.toSet()
    val canEdit = state.busy == null && !state.needsLogin
    var review by remember(state.review, state.connected, state.accountTag) { mutableStateOf(state.review) }
    var selected by remember(state.review, state.connected, state.switching, state.accountTag) {
        mutableStateOf(if (state.switching) emptySet() else enabled)
    }
    var history by remember(state.accountTag) { mutableStateOf(false) }
    var preview by remember(state.accountTag) { mutableStateOf<Pair<CloudRow, Version>?>(null) }
    val loggingIn = state.busy == "正在登录"
    SettingsBlock {
        DriveAccountRow(state) {
            if (state.connected && !loggingIn) key(state.accountTag) {
                AccountActions(state, switch = { login(true) }, disconnect = disconnect, refresh = refreshIdentity)
            }
        }
        state.error?.let {
            Text(it, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), style = type.bodySmall, color = colors.error)
        }
        state.exporting?.let {
            Text(it, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), style = type.bodySmall, color = colors.onSurfaceVariant)
        }
        if (loggingIn || !state.connected || state.needsLogin) {
            Button(
                onClick = { if (loggingIn) cancel() else login(state.connected) },
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).fillMaxWidth(),
            ) {
                Text(when {
                    loggingIn -> "取消登录"
                    state.needsLogin -> "重新登录"
                    else -> "连接 Google Drive"
                })
            }
        }
    }
    if (loggingIn || !state.connected) return
    if (state.rows.isEmpty()) {
        Text("请先在全局设置中启用待办插件。", style = type.bodyMedium, color = colors.onSurfaceVariant)
        return
    }
    SettingsBlock {
        state.rows.forEachIndexed { index, row ->
            if (index > 0) SettingsDivider(16)
            val checked = if (review) row.id in selected else row.enabled
            Row(
                Modifier.fillMaxWidth().toggleable(value = checked, enabled = canEdit, role = Role.Switch) { on ->
                    if (review) selected = if (on) selected + row.id else selected - row.id
                    else if (on) { selected = enabled + row.id; review = true }
                    else choose(enabled - row.id)
                }.heightIn(min = 58.dp).padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(row.title, style = type.bodyLarge)
                    val detail = when {
                        review -> when (row.id) {
                            "todo" -> "含分类、备忘、规划、思考和流水"
                            "habits" -> "含打卡、日记、主题与提醒"
                            "symptoms" -> "独立记录，仅同步数据，不导出可读明细"
                            "meals" -> "含餐照和已有分析"
                            "diet" -> "含菜谱、食材、调料、雷区与注意事项"
                            "articles" -> "含正文、译文、配图、阅读进度与指令"
                            "focus" -> "会话、执行回执、目标与复盘。手机统计在专注页单独授权"
                            else -> null
                        }
                        !row.enabled -> null
                        row.success > 0L -> date(row.success)
                        else -> "等待首次同步"
                    }
                    if (detail != null) Text(detail, style = type.bodySmall, color = colors.onSurfaceVariant)
                }
                Switch(checked = checked, onCheckedChange = null, enabled = canEdit, colors = toolboxSwitchColors())
            }
            if (row.enabled && !review) {
                row.dotError?.let { CloudWarning(it, true, canEdit, "重试收件箱") { retry(row.id, null) } }
                val problem = row.error ?: if (row.detailsPending) row.detailError else null
                if (problem != null) CloudWarning(problem, row.error == null, canEdit && (row.error != null || state.exporting == null),
                    if (row.error != null) "重试" else "重试明细") {
                    if (row.error != null) retry(row.id, null) else retryDetails(row.id)
                }
            }
        }
    }
    if (review && !state.needsLogin) {
        if (state.switching) Text("已切换账号，请核对邮箱。本机可能仍有上个账号的数据。", style = type.bodyMedium, color = colors.error)
        Text("先备份本机，再合并所选数据并开启自动同步。请预留备份空间。云端文件未做端到端加密，其他获授权的应用也可能读取。",
            style = type.bodySmall, color = colors.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { review = false }, modifier = Modifier.weight(1f)) { Text("取消") }
            Button(enabled = selected.isNotEmpty() && canEdit, onClick = { choose(selected); review = false },
                modifier = Modifier.weight(1f)) { Text("确认合并") }
        }
    } else if (!state.needsLogin && enabled.isNotEmpty()) {
        Button(onClick = { retry(null, null) }, enabled = canEdit, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.needsRetry) "重试同步" else "立即同步")
        }
    }
    if (!review && enabled.isNotEmpty()) SettingsBlock {
        SettingsLink(Icons.Rounded.History, if (history) "收起历史" else "历史与恢复") { history = !history }
        if (history) {
            val versions = state.rows.filter { it.enabled && it.success > 0 }.flatMap { row -> row.history.map { row to it } }
            if (versions.isEmpty()) Text("暂无可恢复的版本", Modifier.padding(16.dp), style = type.bodySmall)
            versions.sortedByDescending { it.second.time }.forEach { (row, version) ->
                SettingsDivider(16)
                TextButton(onClick = { preview = row to version }, modifier = Modifier.fillMaxWidth()) {
                    Text(row.title)
                    Spacer(Modifier.width(10.dp))
                    Text(date(version.time), style = type.bodySmall)
                }
            }
        }
    }
    preview?.let { (row, version) ->
        val detail = if (showHistoryDetail(row.id)) "${version.detail}\n" else ""
        AlertDialog(onDismissRequest = { preview = null }, title = { Text("恢复${row.title}") },
            text = { Text("${date(version.time)}\n${detail}恢复前会再次备份，并更新已连接设备上这一项的内容。") },
            confirmButton = { TextButton(enabled = canEdit, onClick = { retry(row.id, version.digest); preview = null }) { Text("确认恢复") } },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("取消") } })
    }
}

@Composable
private fun CloudWarning(message: String, secondary: Boolean, enabled: Boolean, action: String, retry: () -> Unit) {
    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            color = if (secondary) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
        TextButton(enabled = enabled, onClick = retry) { Text(action) }
    }
}
