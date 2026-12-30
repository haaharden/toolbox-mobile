package com.self.toolbox

import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
            fun send(action: String) {
                batch.action(this, action).send()
                finishAndRemoveTask()
            }
            BackHandler { send(STOP_RING) }
            val locked = getSystemService(KeyguardManager::class.java).isDeviceLocked
            ToolboxTheme(ToolboxThemeMode.DARK) {
                AlarmScreen(batch, locked, { send(STOP_RING) }, { send(SNOOZE_RING) })
            }
        }
    }
}

@Composable
private fun AlarmScreen(batch: RingBatch, locked: Boolean, stop: () -> Unit, snooze: () -> Unit) {
    val clock = remember(batch.token) { LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().wrapContentWidth().widthIn(max = 480.dp)
            .padding(horizontal = 28.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Outlined.Alarm, contentDescription = null, modifier = Modifier.size(32.dp))
                Spacer(Modifier.height(10.dp))
                Text(batch.title, style = MaterialTheme.typography.titleMedium)
                Text(clock, fontSize = 68.sp, lineHeight = 84.sp)
                Spacer(Modifier.height(24.dp))
                val titles = if (locked) listOf("解锁后查看待办内容") else batch.tasks.map { it.text }
                titles.forEach {
                    Text(it, style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 4.dp))
                }
                Spacer(Modifier.height(24.dp))
            }
            Button(onClick = stop, modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp)) {
                Text("停止响铃", style = MaterialTheme.typography.titleMedium)
            }
            TextButton(onClick = snooze, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text("推迟 10 分钟", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
