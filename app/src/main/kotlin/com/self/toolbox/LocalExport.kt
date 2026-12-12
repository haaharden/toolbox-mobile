package com.self.toolbox

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.time.LocalDate

@Composable
internal fun LocalExport(importContent: @Composable () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            message = "正在写入并回读校验，请留在此页"
            try {
                val count = withContext(Dispatchers.IO) {
                    val provider = context.contentResolver
                    val written = LocalArchive.export(context.filesDir, checkNotNull(provider.openOutputStream(uri, "wt")))
                    val actual = LocalArchive.read(checkNotNull(provider.openInputStream(uri)))
                    check(written == actual) { "写入后校验不一致" }
                    written.count { it == '\n' }
                }
                message = "已导出并校验 $count 个文件"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "备份未完成，请勿使用生成的文件。" + (e.message ?: "请核对本机原件与可用空间")
            } finally {
                busy = false
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("待办、习惯、积分、反思、想法、餐照和书架。请先下载全部正文。ZIP 未加密，请保存到私人位置。", style = MaterialTheme.typography.bodySmall)
        if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
        OutlinedButton(enabled = !busy, onClick = {
            scope.launch {
                busy = true
                message = "正在检查本机记录和附件"
                try {
                    withContext(Dispatchers.IO) { LocalArchive.checkExport(context.filesDir) }
                    message = ""
                    save.launch("Toolbox-${LocalDate.now()}.zip")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    message = "无法导出。" + (e.message ?: "请核对本机原件")
                } finally {
                    busy = false
                }
            }
        }) { Text("导出备份") }
        if (!busy) importContent()
    }
}
