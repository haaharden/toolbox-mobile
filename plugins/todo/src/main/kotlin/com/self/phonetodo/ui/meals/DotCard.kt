package com.self.phonetodo.ui.meals

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.self.phonetodo.data.MealRepository
import com.self.phonetodo.model.MealRecord
import com.self.phonetodo.sync.DotProtocol
import java.text.DateFormat
import java.util.Date

internal val LocalDot = compositionLocalOf<MealRepository?> { null }

@Composable internal fun DotSettings(repo: MealRepository, owner: String?, refresh: () -> Unit) {
    val data by repo.data.collectAsState()
    val active = owner != null && data.dotOwner == owner
    Text("Dot 餐照分析",style=MaterialTheme.typography.titleMedium)
    Text(if (owner == null) "请先在全局设置中开启“饮食与照片”，完成首次同步。" else
        "仅投递本机开启后新记的餐。所连接的 AI 将读取照片和备注。需另行设置 Dot 任务，可能需要你批准写回。关闭后联网撤回，已读取的内容无法收回。",
        style=MaterialTheme.typography.bodySmall)
    Button(enabled=owner != null,onClick={ repo.consent(if (active) null else owner); refresh() }) {
        Text(if (active) "关闭并撤回待处理项" else "同意交给 Dot 处理新餐")
    }
    if (active) SelectionContainer {
        Column { data.handoff.forEachIndexed { i,id ->
            Text((if (i == 0) "待分析" else "分析结果") + "\nhttps://docs.google.com/spreadsheets/d/$id/edit",style=MaterialTheme.typography.bodySmall)
        } }
    }
}

@Composable internal fun DotCard(repo: MealRepository, meal: MealRecord) {
    val data by repo.data.collectAsState()
    val job = data.jobs[meal.id] ?: return
    if (job.owner != repo.activeOwner()) return
    var message by remember(job.task) { mutableStateOf("") }
    fun act(block: () -> Unit) {
        message = try {
            block()
            repo.onDataMutated?.invoke(meal,true)
            ""
        } catch (_:Exception) { "未保存，请核对账号、版本和回执格式" }
    }
    Text("Dot　" + job.status + if (job.checked > 0) "　上次检查 " + DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(job.checked)) else "",
        style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
    if (job.revoked) {
        if (meal.analysis?.confirmed != true && data.dotOwner == job.owner) {
            TextButton(onClick={ act { repo.decide(meal.id,"retry") } }) { Text("重新投递") }
        }
        return
    }
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        for (candidate in job.candidates) {
            var correction by remember(candidate) { mutableStateOf(candidate.summary) }
            Text(candidate.detailMarkdown,style=MaterialTheme.typography.bodySmall)
            OutlinedTextField(value=correction,onValueChange={ correction=it.take(500) },label={Text("食物与更正")})
            Button(onClick={ act { repo.decide(meal.id,"confirm",candidate,correction) } }) { Text("确认这份结果") }
        }
        Row {
            TextButton(onClick={ act { repo.decide(meal.id,"cancel") } }) { Text("撤回") }
            TextButton(onClick={ act { repo.decide(meal.id,"retry") } }) { Text("重试") }
            if (job.task.isNotBlank() && job.status != "待上传") {
                var manual by remember(job.task) { mutableStateOf(false) }
                TextButton(onClick={ manual=true }) { Text("导入回执") }
                if (manual) {
                    var raw by remember { mutableStateOf("") }
                    AlertDialog(onDismissRequest={ manual=false },title={ Text("交给 Dot 的任务标识") },text={ Column {
                        SelectionContainer { Text(listOf(job.task,job.version,meal.id,DotProtocol.digest(job.owner,job.task)).joinToString("\n"),style=MaterialTheme.typography.bodySmall) }
                        OutlinedTextField(value=raw,onValueChange={raw=it.take(16001)},label={ Text("粘贴 13 列 JSON 数组") },maxLines=4)
                    } },confirmButton={ TextButton(onClick={ manual=false; act { repo.importResult(meal.id,raw) } }) { Text("核对") } })
                }
            }
        }
        if (message.isNotBlank()) Text(message,color=MaterialTheme.colorScheme.error)
    }
}
