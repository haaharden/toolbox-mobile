package com.self.toolbox

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import kotlin.system.exitProcess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RecoveryEntryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme { RecoveryGate(this, resume = false) { finish() } }
        }
    }
}

// Opening the shortcut is never consent to stop the app, write a marker or restore data.
@Composable
internal fun RecoveryGate(activity: ComponentActivity, resume: Boolean, dismiss: () -> Unit) {
    val session = (activity.application as ToolboxApplication).recovery
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!working) dismiss() },
        title = { Text(if (resume) "继续云同步？" else "进入本机恢复中心？") },
        text = {
            Text((if (resume) "下次冷启动将按原分组合并，云端较新内容可能再次出现。请先确认本机数据无误。"
                else "请先保存编辑。下次冷启动将暂停插件、专注守护、提醒和云同步，只打开本机恢复中心。") +
                "\n\n确认后在系统应用信息中点「强行停止」，再从桌面打开 Toolbox。不要卸载或清除数据。")
        },
        confirmButton = {
            TextButton(enabled = !working, onClick = {
                working = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            if (!session.maintenance || resume) session.request(resume)
                        }
                        dismiss()
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + activity.packageName))
                        runCatching { activity.startActivity(intent) }.onFailure {
                            Toast.makeText(activity, "请在系统应用信息中强行停止本应用，再从桌面打开", Toast.LENGTH_LONG).show()
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { Toast.makeText(activity, "操作未完成，请稍后重试", Toast.LENGTH_LONG).show() }
                    finally { working = false }
                }
            }) { Text("确认并打开应用信息") }
        },
        dismissButton = { TextButton(enabled = !working, onClick = dismiss) { Text("取消") } },
    )
}

@Composable
internal fun RecoveryScreen(activity: ComponentActivity, session: RecoverySession) {
    val scope = rememberCoroutineScope()
    var points by remember { mutableStateOf(emptyList<RestorePoint>()) }
    var verified by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<RecoveryPreview?>(null) }
    var inaccessible by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Pair<LocalAction, RestorePoint>?>(null) }
    val date = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM) }
    fun run(action: LocalAction, id: String = "") {
        if (busy) return
        busy = true
        verified = ""
        confirm = null
        notice = "正在核验文件，请勿关闭应用…"
        scope.launch {
            try {
                points = withContext(Dispatchers.IO) { session.execute(action, id) }
                preview = session.preview
                inaccessible = session.inaccessible
                notice = when (action) {
                    LocalAction.LIST -> if (points.isEmpty() && inaccessible == 0) "暂无可用的本机恢复点。" else ""
                    LocalAction.CREATE -> "已备份并核验本机数据。"
                    LocalAction.VERIFY -> { verified = id; "核验通过，可以恢复。" }
                    LocalAction.RESTORE -> "已恢复。重新打开后请先核对本机数据，在全局设置中继续同步。"
                    LocalAction.REMOVE -> "已删除恢复点。"
                    LocalAction.LEAVE -> {
                        // Only this cold maintenance process is closed; no plugin or Drive is running.
                        activity.finishAndRemoveTask()
                        exitProcess(0)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                notice = if (action == LocalAction.VERIFY) "核验未通过，请换一个恢复点。"
                    else "操作未完成。请检查可用空间与文件完整性，再刷新重试。不要清除应用数据。"
            } finally { busy = false }
        }
    }
    BackHandler(enabled = busy) {}
    LaunchedEffect(Unit) { run(LocalAction.LIST) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("本机恢复中心", style = MaterialTheme.typography.headlineSmall)
            Text("安全模式 · 插件和云同步已暂停。恢复点包含待办插件数据目录及已有附件，不含用量统计库、独立专注状态、全局设置、账号或云端历史。")
            Text("恢复后云同步保持暂停。结束维护请点下方按钮，再从桌面打开应用。", color = MaterialTheme.colorScheme.primary)
            OutlinedButton(enabled = !busy, onClick = { run(LocalAction.LEAVE) }) { Text("结束维护并关闭应用") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy, onClick = { run(LocalAction.CREATE) }) { Text("立即备份") }
                TextButton(enabled = !busy, onClick = { run(LocalAction.LIST) }) { Text("刷新") }
            }
            if (notice.isNotEmpty()) Text(notice, style = MaterialTheme.typography.bodyMedium)
            if (inaccessible > 0) Text("有 ${inaccessible} 个恢复点无法读取，已跳过，未删除。", color = MaterialTheme.colorScheme.error)
            points.forEach { point ->
                val label = when (point.kind) { "upgrade" -> "升级前"; "manual" -> "手动备份"; else -> "恢复前" }
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(date.format(Date(point.createdAt)), style = MaterialTheme.typography.titleMedium)
                        Text("$label · v${point.version} · ${point.files} 个文件 · ${(point.bytes + 1023) / 1024} KB",
                            style = MaterialTheme.typography.bodySmall)
                        preview?.takeIf { verified == point.id && it.id == point.id }?.let {
                            Text("恢复后文件变化：新增 ${it.added}，替换 ${it.changed}，移出 ${it.removed}。按文件计，不是记录条数。")
                            it.sqlite?.let { probe ->
                                Text(if (probe.records == null) "症状记录的 SQLite 试验未完成，不影响原文件恢复。"
                                else "症状记录：${probe.records} 条（含删除标记）通过 SQLite 读写比对。仅在内存试验，未迁移。")
                            }
                        }
                        Row {
                            TextButton(enabled = !busy, onClick = { run(LocalAction.VERIFY, point.id) }) {
                                Text(if (verified == point.id) "已核验" else "核验")
                            }
                            TextButton(enabled = !busy && verified == point.id, onClick = { confirm = LocalAction.RESTORE to point }) { Text("恢复") }
                            TextButton(enabled = !busy, onClick = { confirm = LocalAction.REMOVE to point }) { Text("删除") }
                        }
                    }
                }
            }
            Text("恢复点不会自动删除。请定期核验并清理旧副本。仅保存在本机，清除应用数据会一并删除。")
        }
    }
    confirm?.let { (action, point) ->
        val restore = action == LocalAction.RESTORE
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text(if (restore) "恢复到此时间？" else "永久删除恢复点？") },
            text = { Text(date.format(Date(point.createdAt)) + "\n" + if (restore)
                "当前目录会先独立保存，再替换为这份备份。新改动不会自动合并，云端不会同时回退。请预留足够空间。"
                else "只删除此本机副本，不影响正在使用的数据。") },
            confirmButton = { TextButton(onClick = { run(action, point.id) }) { Text(if (restore) "确认恢复到本机" else "永久删除") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } })
    }
}
