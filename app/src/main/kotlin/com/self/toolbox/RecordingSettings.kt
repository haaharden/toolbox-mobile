package com.self.toolbox

import android.app.*
import android.content.Intent
import android.net.Uri
import android.os.*
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.time.LocalDate

private fun hm(min: Int) = "%02d:%02d".format(min/60,min%60)
@Composable private fun Option(title: String, on: Boolean, toggle: (Boolean)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text(title,Modifier.weight(1f),fontWeight=FontWeight.Medium)
        Switch(on,toggle)
    }
}
@Composable internal fun RecordingScheduleScreen(app: ToolboxApplication, running: Boolean, saved: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var plan by remember { mutableStateOf<RecordingPlan?>(null) }
    LaunchedEffect(Unit) { plan=withContext(Dispatchers.IO) { app.recordings.plan } }
    val p = plan ?: return
    var enabled by remember { mutableStateOf(p.enabled) }
    var days by remember { mutableStateOf(p.days) }
    var ranges by remember { mutableStateOf(p.windows.map { it.start to it.end }) }
    var skip by remember { mutableStateOf(p.skip==LocalDate.now().toString()) }
    var info by remember { mutableStateOf("") }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val exact = Build.VERSION.SDK_INT<31 || app.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        val power = app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName)
        info="麦克风：${if(app.canRecord()) "已授权" else "未授权"}　通知：${if(app.canNotifyRecording()) "可用" else "未开启"}\n"+
            "闹钟：${if(exact) "精准" else "可能延迟"}　电池优化：${if(power) "已豁免" else "系统管理"}"
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Option("工作时段提醒",enabled) { enabled=it }
        Hint("到点提醒你打开录音页，不会静默打开麦克风。时段内手动开始会在该段末尾停止，其他时间需要手动结束。")
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            "一二三四五六日".forEachIndexed { i, label ->
                val day = i+1
                FilledIconToggleButton(day in days,{ on -> days=if(on) days+day else days-day }, Modifier.weight(1f)) { Text(label.toString()) }
            }
        }
        ranges.forEachIndexed { i,pair ->
            fun picker(begin: Boolean) {
                val minutes = if(begin) pair.first else pair.second%1440
                TimePickerDialog(ctx,{ _,h,m ->
                    val value=h*60+m
                    ranges=ranges.toMutableList().apply { set(i, if(begin) value to pair.second else pair.first to (if(value==0) 1440 else value)) }
                },minutes/60,minutes%60,true).show()
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                OutlinedButton({picker(true)},Modifier.weight(1f)) { Text(hm(pair.first)) }
                Text("至")
                OutlinedButton({picker(false)},Modifier.weight(1f)) { Text(hm(pair.second)) }
                if(ranges.size>1) RecIcon(Icons.Outlined.RemoveCircleOutline,"移除时段") { ranges=ranges.filterIndexed { index,_ -> index!=i } }
            }
        }
        if(ranges.size<6) TextButton({ranges=ranges+(1110 to 1200)}) { Text("＋ 添加时段") }
        Option("今天不再提醒",skip) { skip=it }
        if (running) Hint("当前录音的结束时间不变。新设置从下一次开始录音时生效。")
        Button(onClick={
            val next = runCatching { RecordingPlan(enabled,days,ranges.sortedBy { it.first }.map { RecordingWindow(it.first,it.second) },
                if(skip) LocalDate.now().toString() else "") }.getOrNull()
            if(next==null) ctx.recordToast("请至少选一天；时段须在同一天，不能重叠")
            else scope.launch {
                withContext(Dispatchers.IO) { app.recordings.plan=next; RecordingReminder.schedule(app,next) }
                saved()
            }
        },modifier=Modifier.fillMaxWidth()) { Text("保存时段") }
        HorizontalDivider()
        Text("后台运行检查",fontWeight=FontWeight.SemiBold)
        Text(info)
        Hint("小米 / HyperOS：在应用信息中允许通知和后台运行，省电策略选择无限制。强制停止或重启后请主动检查。")
        Row {
            TextButton(onClick={ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${ctx.packageName}")))}) { Text("应用信息") }
            if(Build.VERSION.SDK_INT>=31) TextButton(onClick={runCatching {
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:${ctx.packageName}")))
            }}) { Text("闹钟权限") }
        }
    }
}

private data class BackupInfo(val owner: String, val connected: String, val stats: RecordingStats, val message: String,
    val usage: Long, val speed: Int, val rotate: Boolean, val space: Long)

@Composable internal fun RecordingCloudScreen(app: ToolboxApplication, day: LocalDate) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = app.recordings
    var info by remember { mutableStateOf<BackupInfo?>(null) }
    var confirm by remember { mutableStateOf("") }
    var version by remember { mutableIntStateOf(0) }
    LaunchedEffect(version) {
        while (isActive) {
            info = withContext(Dispatchers.IO) {
                val owner = store.get("cloud")
                val account = app.cloud.status()["account"]?.jsonPrimitive?.contentOrNull.orEmpty()
                BackupInfo(owner,account,store.stats(owner),store.get("backupState"),store.get("archiveUsage").toLongOrNull() ?: 0,
                    store.get("speed").toIntOrNull() ?: 256,owner.isNotBlank() && owner==store.get("rotate"),store.root.usableSpace)
            }
            delay(2500)
        }
    }
    val data = info ?: return
    fun execute(block: () -> Unit) { scope.launch {
        try { withContext(Dispatchers.IO) { block() }; version++ } catch (_: Exception) { ctx.recordToast("操作未完成，请检查账号和存储") }
    } }
    val enabled = data.owner.isNotBlank()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text("本机 · ${data.stats.count} 段",fontWeight=FontWeight.SemiBold)
        Text("${recordingBytes(data.stats.size)} / 50 GB",style=MaterialTheme.typography.headlineSmall)
        LinearProgressIndicator({(data.stats.size.toFloat()/CACHE_LIMIT).coerceIn(0f,1f)},Modifier.fillMaxWidth())
        Text("未备份 ${durationText(data.stats.pendingMs)} · ${recordingBytes(data.stats.pendingBytes)}")
        Hint("手机剩余 ${recordingBytes(data.space)}。接近上限时，只清理重新核验过云端副本的旧录音，跳过保护项。空间不足会停止录音。录音不包含在待办和笔记备份中。")
        HorizontalDivider()
        Option("Google Drive 录音归档",enabled) { on ->
            if (!on) execute { RecordingBackup.disable(app) }
            else if(data.connected.isBlank()) ctx.recordToast("请先在 Toolbox 设置 → 云同步中连接 Google 账号")
            else confirm=data.connected
        }
        if(data.connected.isBlank()) Hint("请先返回工作区，在设置中连接 Google Drive。")
        else Hint("当前账号核对码 ${data.connected.take(10)} · 与工作区同步开关独立")
        if(enabled) {
            Text("${recordingBytes(maxOf(data.usage,data.stats.archived))} / 1 TB",style=MaterialTheme.typography.titleLarge)
            Hint("本机归档账本估算，受账号实际可用空间限制。21:00 至 07:00，充电且连接非计费 Wi-Fi 时自动传输。手动任务不限制时段和充电。")
            Text(data.message,color=MaterialTheme.colorScheme.primary)
            Text("上传限速 · KB/s")
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf(128,256,512,1024).forEach { n -> FilterChip(data.speed==n,{ execute { store.set("speed",n.toString()) } },{Text(n.toString())}) }
            }
            Option("归档达到 95% 时循环清理",data.rotate) { on ->
                if (on) confirm="rotate" else execute { store.cancelExpiry() }
            }
            Hint("只将本机已移出、未保护的最早归档移入云盘回收站，提前 7 天登记。不会清空回收站。关闭后到上限暂停上传。")
            Button(onClick={execute { RecordingBackup.now(app) }},modifier=Modifier.fillMaxWidth()) { Text("现在备份 · 仅 Wi-Fi") }
            OutlinedButton(onClick={execute { RecordingBackup.now(app,day=day.toString()) }},modifier=Modifier.fillMaxWidth()) { Text("从云端恢复 $day") }
            Hint("先在录音页选择日期再恢复。恢复到本机的原件自动保护，不覆盖不同内容的文件。")
        }
        HorizontalDivider()
        Text("交给 Dot",fontWeight=FontWeight.SemiBold)
        Hint("在录音页导出一天或单段 ZIP。内含原声、签名、时间和标记。可用电脑端本地转写工具生成候选清单，只将选中的内容交给 Dot。不会自动向 AI 发送录音。")
    }
    if(confirm!="") AlertDialog(onDismissRequest={confirm=""},title={Text(if(confirm=="rotate") "开启云端循环清理？" else "允许上传全部未备份录音？")},
        text={Text(if(confirm=="rotate") "超过保留范围后，最早的未保护录音可能只剩云端一份。移入回收站后 Google 可能永久删除，请先保护重要原件。"
        else "包括以往和今后的原声与时间索引。将上传至账号 ${confirm.take(10)} 的私人 Toolbox/录音 目录，ZIP 无额外密码。请确认拥有录音和上传权限。")},
        confirmButton={TextButton(onClick={
            val target=confirm;confirm=""
            execute {
                if (target=="rotate") store.set("rotate",data.owner)
                else { check(app.cloud.status()["account"]==JsonPrimitive(target)); RecordingBackup.enable(app,target) }
            }
        }) { Text("确认开启") }},dismissButton={TextButton(onClick={confirm=""}) { Text("取消") }})
}
