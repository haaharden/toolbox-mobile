package com.self.toolbox

import android.app.KeyguardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.self.toolbox.coreui.ToolboxTheme
import com.self.toolbox.pluginapi.ToolboxThemeMode
import java.time.LocalTime
import java.time.format.DateTimeFormatter

class StrongAlarmActivity : ComponentActivity() {
    private var token by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        token = intent.dataString
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        token = intent.dataString
        val app = application as ToolboxApplication
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        window.isNavigationBarContrastEnforced = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            val active by app.ringing.state.collectAsState()
            val batch = active?.takeIf { it.token == token }
            if (batch == null) {
                LaunchedEffect(token) { finishAndRemoveTask() }
                return@setContent
            }
            fun send(action: String, todoId: String? = null, closeNow: Boolean = true) {
                batch.action(this, action, todoId).send()
                if (closeNow) finishAndRemoveTask()
            }
            fun openInApp(todoId: String?) {
                batch.action(this, STOP_RING).send()
                val intent = Intent(this, ToolboxActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    if (!todoId.isNullOrBlank() && todoId != TEST_ALARM_ID) {
                        putExtra(EXTRA_OPEN_TODO_ID, todoId)
                        data = Uri.parse("toolbox-open://todo/$todoId")
                    }
                }
                runCatching { startActivity(intent) }
                finishAndRemoveTask()
            }
            BackHandler { send(STOP_RING) }
            val locked = getSystemService(KeyguardManager::class.java).isDeviceLocked
            val hideTitles = locked && !app.alarms.showTitleOnLockScreen
            ToolboxTheme(ToolboxThemeMode.DARK) {
                AlarmScreen(
                    batch = batch,
                    hideTitles = hideTitles,
                    onCompleteAll = { send(COMPLETE_RING) },
                    onCompleteSingle = { id -> send(COMPLETE_RING, todoId = id, closeNow = batch.tasks.size <= 1) },
                    onSnooze = { send(SNOOZE_RING) },
                    onStop = { send(STOP_RING) },
                    onOpenApp = { openInApp(batch.tasks.firstOrNull()?.id) },
                )
            }
        }
    }
}

@Composable
private fun AlarmScreen(
    batch: RingBatch,
    hideTitles: Boolean,
    onCompleteAll: () -> Unit,
    onCompleteSingle: (String) -> Unit,
    onSnooze: () -> Unit,
    onStop: () -> Unit,
    onOpenApp: () -> Unit,
) {
    val clock = remember(batch.token) { LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .safeDrawingPadding()
                .fillMaxSize()
                .wrapContentWidth()
                .widthIn(max = 480.dp)
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    Icons.Outlined.Alarm,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(34.dp),
                )
                Spacer(Modifier.height(8.dp))
                Text(batch.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Text(clock, fontSize = 68.sp, lineHeight = 82.sp, fontWeight = FontWeight.Light)
                Spacer(Modifier.height(20.dp))

                if (hideTitles) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "已开启锁屏隐私隐藏，解锁后查看内容",
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                } else if (batch.tasks.size == 1) {
                    val item = batch.tasks.first()
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val badge = listOfNotNull(
                                item.repeatLabel,
                                item.clockText.takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                            if (badge.isNotBlank()) {
                                Text(
                                    badge,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.height(6.dp))
                            }
                            Text(
                                item.text,
                                style = MaterialTheme.typography.headlineSmall,
                                textAlign = TextAlign.Center,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                } else {
                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        batch.tasks.forEach { item ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            item.text,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        val sub = when {
                                            item.recurring && item.nextLabel != null ->
                                                "${item.repeatLabel ?: "重复"} → 下次 ${item.nextLabel}"
                                            item.clockText.isNotBlank() -> "单次 · ${item.clockText}"
                                            else -> "单次任务"
                                        }
                                        Text(
                                            sub,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    FilledTonalButton(
                                        onClick = { onCompleteSingle(item.id) },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    ) {
                                        Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("完成")
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }

            Button(
                onClick = onCompleteAll,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp),
            ) {
                Text(batch.primaryCompleteLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    onClick = onSnooze,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                ) {
                    Text(if (batch.tasks.size > 1) "其余推迟 10 分" else "推迟 10 分钟")
                }
                OutlinedButton(
                    onClick = onStop,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                ) {
                    Text("仅停响")
                }
            }
            if (!hideTitles && batch.tasks.none { it.isTest }) {
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = onOpenApp, modifier = Modifier.heightIn(min = 40.dp)) {
                    Text("查看待办详情", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
