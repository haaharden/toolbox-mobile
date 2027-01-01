package com.self.toolbox

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.media.MediaPlayer
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val recRed = Color(0xffd54251)
internal fun recordingTime(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm:ss"))
internal fun durationText(ms: Long): String {
    val seconds = ms.coerceAtLeast(0)/1000
    return String.format(Locale.ROOT,"%02d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60)
}
internal fun recordingBytes(bytes: Long) = if (bytes>=1_000_000_000) "%.2f GB".format(bytes/1e9) else "%.1f MB".format(bytes/1e6)
internal fun Context.recordToast(text: String) = Toast.makeText(this,text,Toast.LENGTH_LONG).show()

@Composable internal fun RecIcon(image: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick=onClick) { Icon(image,label,Modifier.size(22.dp)) }
}
@Composable internal fun Hint(text: String) = Text(text,style=MaterialTheme.typography.bodySmall,
    color=MaterialTheme.colorScheme.onSurfaceVariant,lineHeight=19.sp)

private data class Timeline(val rows: List<RecordingRow> = emptyList(), val events: List<RecordingEvent> = emptyList(),
    val plan: RecordingPlan = RecordingPlan(), val owner: String = "", val repair: String = "")

@Composable internal fun RecordingScreen(app: ToolboxApplication, client: RecorderClient, close: () -> Unit) {
    val store = app.recordings
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val mic by client.state.collectAsState()
    var day by remember { mutableStateOf(LocalDate.now()) }
    var panel by remember { mutableStateOf(0) }
    var version by remember { mutableIntStateOf(0) }
    var timeline by remember(day) { mutableStateOf(Timeline()) }
    var playing by remember(day) { mutableStateOf<Pair<RecordingRow,Long>?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var toExport by remember { mutableStateOf<List<RecordingRow>>(emptyList()) }
    var exporting by remember { mutableStateOf(false) }
    fun back() { if (panel!=0) panel=0 else close() }
    BackHandler { back() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { playing=null }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { version++ }
    LaunchedEffect(day,version,mic.mode,panel) {
        while (isActive && panel == 0) {
            try {
                timeline = withContext(Dispatchers.IO) {
                    Timeline(store.clips(day.toString()),store.dayEvents(day),store.plan,store.get("cloud"),store.get("repair"))
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { ctx.recordToast("录音索引读取失败，已保留原件"); break }
            delay(if (mic.running) 2500 else 8000)
        }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (app.canNotifyRecording() && app.canRecord()) ctx.recordToast("权限已就绪，请点开始录音")
        else { ctx.recordToast("需要麦克风和通知权限，请在设置中允许"); panel=1 }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val list = toExport
        toExport = emptyList()
        if (uri!=null && uri.scheme=="content" && list.isNotEmpty()) scope.launch {
            exporting = true
            try {
                withContext(Dispatchers.IO) {
                    val entries = list.sortedBy { it.start }.map(store::entry)
                    checkNotNull(app.contentResolver.openOutputStream(uri,"wt")).use { exportRecordings(it,entries,store::audio) }
                }
                ctx.recordToast("原始音频、时间索引和签名已导出")
            } catch (_: Exception) { ctx.recordToast("未能完整导出，请丢弃本次文件并重试") }
            finally { exporting = false }
        }
    }
    fun export(rows: List<RecordingRow>) {
        if (exporting) return
        toExport = rows
        save.launch("Toolbox-${rows.singleOrNull()?.id ?: day}.zip")
    }
    fun start() {
        playing=null
        if (!app.canNotifyRecording() || !app.canRecord()) {
            permissions.launch(buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT>=33) add(Manifest.permission.POST_NOTIFICATIONS)
            }.toTypedArray())
        } else {
            day=LocalDate.now()
            client.command(REC_START)
        }
    }
    if (confirm) AlertDialog(onDismissRequest={confirm=false},title={Text("开启工作录音？")}, text={Text(
        "仅在允许录音的场合使用，并按要求告知参与者。录音会持续使用麦克风，锁屏后仍有通知。原件仅存本机，云备份需另行开启。卸载或清空应用会删除本机原件。")},
        confirmButton={TextButton(onClick={confirm=false; scope.launch {
            withContext(Dispatchers.IO) { store.set("consent","1") }; start()
        }}) { Text("同意并继续") }},dismissButton={TextButton(onClick={confirm=false}) { Text("取消") }})
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().height(54.dp),verticalAlignment=Alignment.CenterVertically) {
                RecIcon(Icons.AutoMirrored.Outlined.ArrowBack,"返回",::back)
                Text(listOf("录音","工作时段","存储与备份")[panel],Modifier.weight(1f),fontSize=19.sp,fontWeight=FontWeight.SemiBold)
                if (panel==0) {
                    RecIcon(Icons.Outlined.Schedule,"工作时段") { playing=null; panel=1 }
                    RecIcon(Icons.Outlined.CloudQueue,"存储与备份") { playing=null; panel=2 }
                }
            }
            when (panel) {
                1 -> RecordingScheduleScreen(app,mic.running) { version++; panel=0 }
                2 -> RecordingCloudScreen(app,day)
                else -> {
                    val listState = rememberLazyListState()
                    LaunchedEffect(day) { listState.scrollToItem(0) }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=listState,contentPadding=PaddingValues(bottom=24.dp)) {
                        item {
                            Monitor(mic,timeline.plan,client) {
                                scope.launch {
                                    if (withContext(Dispatchers.IO) { store.get("consent") }=="1") start() else confirm=true
                                }
                            }
                            if (timeline.repair.isNotBlank()) Text(timeline.repair,Modifier.padding(18.dp),color=MaterialTheme.colorScheme.error)
                            HorizontalDivider()
                            Row(Modifier.fillMaxWidth().padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically) {
                                RecIcon(Icons.Outlined.ChevronLeft,"前一天") { day=day.minusDays(1) }
                                Text(day.format(DateTimeFormatter.ofPattern("M月d日 E",Locale.CHINA)), Modifier.clickable {
                                    DatePickerDialog(ctx,{ _,y,m,d -> day=LocalDate.of(y,m+1,d) },day.year,day.monthValue-1,day.dayOfMonth).show()
                                }.padding(vertical=14.dp),fontWeight=FontWeight.SemiBold)
                                RecIcon(Icons.Outlined.ChevronRight,"后一天") { day=day.plusDays(1) }
                                if(day!=LocalDate.now()) TextButton(onClick={day=LocalDate.now()}) { Text("今天") }
                                Spacer(Modifier.weight(1f))
                                if(timeline.rows.isNotEmpty()) RecIcon(Icons.Outlined.FileDownload,"导出当天全部原件") { export(timeline.rows) }
                            }
                            if (exporting) LinearProgressIndicator(Modifier.fillMaxWidth())
                            if (timeline.rows.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal=18.dp),verticalAlignment=Alignment.CenterVertically) {
                                Hint("${timeline.rows.size} 段 · ${durationText(timeline.rows.sumOf { it.length })}")
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick={TimePickerDialog(ctx,{ _,h,m ->
                                    val at = day.atTime(h,m).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                                    val index = timeline.rows.indexOfFirst { at in it.start until it.start+it.length || it.start in at until at+60000 }
                                    if (index<0) ctx.recordToast("这一分钟没有已保存录音") else {
                                        val row = timeline.rows[index]
                                        scope.launch { listState.animateScrollToItem(index+1) }
                                        if (!mic.running) playing=row to (at-row.start).coerceAtLeast(0)
                                    }
                                },9,0,true).show()}) { Text("定位时间") }
                            }
                            if (timeline.rows.isEmpty()) Column(Modifier.padding(24.dp,20.dp)) {
                                Text(if(mic.running && day==LocalDate.now()) "正在写入当前片段" else "这天还没有录音",fontWeight=FontWeight.Medium)
                                Hint("每 10 分钟自动保存一段。暂停、麦克风被占用或停止时也会保存。")
                            }
                        }
                        items(timeline.rows,key={it.id}) { row ->
                            val marks = timeline.events.filter { it.type=="bookmark" && it.atMs in row.start until row.start+row.length }
                            RecordingLine(row,marks,playing?.first?.id==row.id,timeline.owner.isNotBlank() && row.remote.isEmpty(),
                                play={ offset -> if (mic.running) ctx.recordToast("请先结束录音，避免录入回放声音") else playing=row to offset },
                                pin={scope.launch { withContext(Dispatchers.IO) { store.lock(row.id,!row.locked) }; version++ }},
                                upload={scope.launch { withContext(Dispatchers.IO) { RecordingBackup.now(app,clip=row.id) }; ctx.recordToast("已加入 Wi-Fi 备份队列") }},
                                export={export(listOf(row))})
                        }
                        val events = timeline.events.filterNot { it.type in listOf("route","start","offload","trash") }
                        if (events.isNotEmpty()) item { Text("时间记录",Modifier.padding(18.dp),fontWeight=FontWeight.SemiBold) }
                        items(events.reversed()) { event ->
                            Row(Modifier.padding(18.dp,5.dp)) { Hint("${recordingTime(event.atMs)}   ${event.detail}") }
                        }
                    }
                    playing?.let { (row,offset) -> key(row.id,offset) { ClipPlayer(store,row,offset) { playing=null } } }
                }
            }
        }
    }
}

@Composable private fun Monitor(mic: MicState, plan: RecordingPlan, client: RecorderClient, start: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(mic.running) { while (mic.running) { now=System.currentTimeMillis(); delay(500) } }
    val base = MaterialTheme.colorScheme.onSurfaceVariant
    val tint = when(mic.mode) { "live","error" -> recRed; "wait" -> Color(0xffba7719); else -> base }
    Column(Modifier.fillMaxWidth().padding(18.dp,12.dp),horizontalAlignment=Alignment.CenterHorizontally) {
        Text(mic.message,color=tint,fontWeight=FontWeight.SemiBold)
        Text(durationText(if(mic.running && mic.started>0) now-mic.started else 0),
            fontSize=43.sp,lineHeight=56.sp,style=MaterialTheme.typography.displaySmall.copy(fontFeatureSettings="tnum"))
        Canvas(Modifier.fillMaxWidth().height(60.dp).padding(horizontal=4.dp)) {
            val stride = size.width/80
            repeat(80) { i ->
                val value = mic.samples.getOrNull(i+mic.samples.size-80)
                val height = if (value!=null) 2.dp.toPx()+value*size.height*.43f else if (i%10==0) 5.dp.toPx() else 1.dp.toPx()
                val x = (i+0.5f)*stride
                drawLine(if(value==null) base.copy(alpha=.26f) else tint,Offset(x,center.y-height),Offset(x,center.y+height),stride*.48f,StrokeCap.Round)
            }
        }
        Hint(when {
            mic.running && mic.pause>now -> "暂停至 ${recordingTime(mic.pause)}"
            mic.running && mic.deadline>0 -> "${recordingTime(mic.deadline)} 自动结束"
            mic.running -> "持续录音 · 手动结束"
            plan.enabled -> "工作时段提醒已开 · 时段内开始将定时结束"
            else -> "连续录音 · 每 10 分钟分段"
        })
        Spacer(Modifier.height(14.dp))
        if (!mic.running) {
            Button(onClick=start,enabled=mic.mode!="busy",modifier=Modifier.widthIn(min=186.dp).heightIn(min=50.dp),
                colors=ButtonDefaults.buttonColors(containerColor=recRed,contentColor=Color.White)) {
                Icon(Icons.Outlined.FiberManualRecord,null,Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("开始录音",fontSize=16.sp)
            }
        } else {
            var expanded by remember { mutableStateOf(false) }
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                RecIcon(Icons.Outlined.BookmarkAdd,"标记此刻") { client.command(REC_MARK) }
                RecIcon(Icons.Outlined.Lock,"保护前 30 分钟和后 15 分钟") { client.command(REC_PIN) }
                Button(onClick={client.command(REC_STOP)},colors=ButtonDefaults.buttonColors(containerColor=recRed,contentColor=Color.White)) {
                    Icon(Icons.Outlined.Stop,null); Text("结束")
                }
                Box {
                    RecIcon(if(mic.pause>now) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,"暂停或继续") {
                        if(mic.pause>now) client.command(REC_RESUME) else expanded=true
                    }
                    DropdownMenu(expanded,{expanded=false}) {
                        listOf(15,30,60).forEach { min -> DropdownMenuItem(text={Text("暂停 $min 分钟")},onClick={expanded=false;client.command(REC_PAUSE,min)}) }
                    }
                }
                RecIcon(Icons.Outlined.MoreTime,"延长 30 分钟") { client.command(REC_EXTEND) }
            }
            Hint("标记　保护前 30 分钟　　　　暂停　延时")
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable private fun RecordingLine(row: RecordingRow, marks: List<RecordingEvent>, active: Boolean, uploadable: Boolean,
                                      play: (Long)->Unit, pin: ()->Unit, upload: ()->Unit, export: ()->Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { play(0) }.padding(10.dp,6.dp),verticalAlignment=Alignment.CenterVertically) {
        Surface(shape=CircleShape,color=if(active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant) {
            Icon(Icons.Outlined.PlayArrow,"播放",Modifier.padding(9.dp).size(20.dp))
        }
        Column(Modifier.weight(1f).padding(start=10.dp)) {
            Text("${recordingTime(row.start)} – ${recordingTime(row.start+row.length)}",fontWeight=FontWeight.Medium,fontSize=15.sp)
            Hint(listOfNotNull(durationText(row.length), if(row.remote!="") "已备份" else "本机",
                if(row.reason=="recovered") "中断恢复" else null,if(marks.isNotEmpty()) "${marks.size} 标记" else null).joinToString(" · "))
        }
        RecIcon(if(row.locked) Icons.Outlined.Lock else Icons.Outlined.LockOpen,if(row.locked) "解除保护" else "保护原件",pin)
        Box {
            RecIcon(Icons.Outlined.MoreVert,"更多") { menu=true }
            DropdownMenu(menu,{menu=false}) {
                marks.forEach { event -> DropdownMenuItem(text={Text("从标记 ${recordingTime(event.atMs)} 播放")},onClick={menu=false;play(event.atMs-row.start)}) }
                DropdownMenuItem(text={Text("导出原件与签名")},onClick={menu=false;export()})
                if (uploadable) DropdownMenuItem(text={Text("立即备份此段")},onClick={menu=false;upload()})
            }
        }
    }
}

@Composable private fun ClipPlayer(store: RecordingStore, row: RecordingRow, offset: Long, close: () -> Unit) {
    val ctx = LocalContext.current
    val player = remember { MediaPlayer() }
    var ready by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableFloatStateOf(offset.toFloat()) }
    var drag by remember { mutableStateOf(false) }
    var rate by remember { mutableFloatStateOf(1f) }
    DisposableEffect(player) {
        fun fail() { ctx.recordToast("无法播放此段录音"); close() }
        runCatching {
            player.setDataSource(store.audio(row.id).path)
            player.setOnPreparedListener { ready=true; it.seekTo(offset,MediaPlayer.SEEK_CLOSEST); it.start(); playing=true }
            player.setOnCompletionListener { playing=false; position=0f; it.seekTo(0) }
            player.setOnErrorListener { _,_,_ -> fail(); true }
            player.prepareAsync()
        }.onFailure { fail() }
        onDispose { player.release() }
    }
    LaunchedEffect(playing) { while (playing) { if (!drag) position=player.currentPosition.toFloat(); delay(300) } }
    Surface(color=MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.fillMaxWidth().padding(horizontal=14.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                RecIcon(if(playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,"暂停或播放") {
                    if(ready) { if(playing) player.pause() else player.start(); playing=!playing }
                }
                Text(recordingTime(row.start+position.toLong()),Modifier.weight(1f))
                TextButton(onClick={ if (ready && playing) {
                    rate=if(rate>=2f) 1f else rate+.5f
                    runCatching { player.playbackParams=player.playbackParams.setSpeed(rate) }
                } }) { Text("$rate×") }
                RecIcon(Icons.Outlined.Close,"关闭回放",close)
            }
            Slider(position.coerceIn(0f,row.length.toFloat()),{drag=true;position=it},enabled=ready,valueRange=0f..row.length.toFloat(),
                onValueChangeFinished={player.seekTo(position.toLong(),MediaPlayer.SEEK_CLOSEST);drag=false})
        }
    }
}
