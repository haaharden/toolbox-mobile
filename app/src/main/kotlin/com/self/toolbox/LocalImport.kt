package com.self.toolbox

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import java.io.File
import java.util.UUID

private fun ToolboxApplication.checkTransferTarget() {
    check(!File(noBackupFilesDir, "drive/settings.json").exists() &&
        plugins.none { it.id == "todo" && it.isActivated }) {
        "请在新安装后，首次进入待办和连接云同步前导入"
    }
    LocalArchive.checkEmpty(filesDir)
}

@Composable
internal fun LocalImport() {
    val app = LocalContext.current.applicationContext as ToolboxApplication
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<File?>(null) }
    val select = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            val stage = File(app.filesDir, ".staging-${UUID.randomUUID()}")
            message = "正在校验备份，请留在此页"
            try {
                app.checkTransferTarget()
                message = withContext(Dispatchers.IO) {
                    check(stage.mkdir())
                    val manifest = LocalArchive.read(checkNotNull(app.contentResolver.openInputStream(uri)), stage)
                    app.plugins.forEach { it.validateLocalBackup(stage) }
                    val count = manifest.count { it == '\n' }
                    val skipped = LocalArchive.skippedFiles(manifest)
                    if (skipped == 0) "已校验 $count 个文件"
                    else "已校验 $count 个文件，将导入 ${count - skipped} 个文件，跳过 $skipped 个不支持的插件文件"
                }
                confirm = stage
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "无法导入。" + (e.message ?: "请核对备份和本机可用空间")
            } finally {
                busy = false
                if (confirm == null) withContext(NonCancellable + Dispatchers.IO) { stage.deleteRecursively() }
            }
        }
    }
    Text("仅限空白安装。请在首次使用待办或云同步之前导入。不会迁入账号和授权。", style = MaterialTheme.typography.bodySmall)
    OutlinedButton(enabled = !busy && confirm == null, onClick = {
        select.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
    }) { Text("导入备份") }
    if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
    confirm?.let { stage ->
        DisposableEffect(stage) {
            onDispose { stage.deleteRecursively() }
        }
        val cancel = { confirm = null; message = "已取消导入" }
        AlertDialog(
            onDismissRequest = cancel,
            title = { Text("导入本机备份？") },
            text = { Text("$message。请确认备份来自自己的设备。导入后不会自动开启云同步。") },
            dismissButton = { TextButton(onClick = cancel) { Text("取消") } },
            confirmButton = { TextButton(onClick = {
                message = try {
                    app.checkTransferTarget()
                    LocalArchive.install(app.filesDir, stage)
                    "导入成功。请核对待办与积分、习惯与反思、饮食与照片，再按需连接云同步。"
                } catch (e: Exception) {
                    "导入未完成。" + (e.message ?: "请核对本机数据")
                }
                confirm = null
            }) { Text("确认导入") } },
        )
    }
}
