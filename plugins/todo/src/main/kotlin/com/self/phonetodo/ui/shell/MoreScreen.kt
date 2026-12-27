package com.self.phonetodo.ui.shell

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Fastfood
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.self.phonetodo.model.MainTab
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.components.TodoPageLayout
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog

@Composable
internal fun MoreScreen(
    bottomPadding: Dp,
    dotEnabled: Boolean,
    todoSync: Boolean,
    habitsSync: Boolean,
    onDotEnabled: (Boolean) -> Unit,
    onOpenCloud: () -> Unit,
    onOpenTab: (MainTab) -> Unit,
    onOpenFocus: () -> Unit,
    onOpenHabits: () -> Unit,
    onOpenStats: () -> Unit,
) {
    var showDot by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(TodoPageLayout.padding(bottomPadding)),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ToolGroup("日常") {
            ToolLink("Dot", Icons.Rounded.AutoAwesome) { showDot = true }
            ToolLink("规划", Icons.Rounded.Flag) { onOpenTab(MainTab.PLANS) }
            ToolLink("专注计时", Icons.Rounded.Timer, onClick = onOpenFocus)
            ToolLink("习惯", Icons.Rounded.CheckCircle, onClick = onOpenHabits)
            ToolLink("饮食与症状", Icons.Rounded.Fastfood, last = true) { onOpenTab(MainTab.MEALS) }
        }
        ToolGroup("记录与回顾") {
            ToolLink("文章", Icons.Rounded.AutoStories) { onOpenTab(MainTab.ARTICLES) }
            ToolLink("反思", Icons.Rounded.History) { onOpenTab(MainTab.REFLECTIONS) }
            ToolLink("用机统计", Icons.Rounded.BarChart, onClick = onOpenStats)
            ToolLink("积分与奖励", Icons.Rounded.EmojiEvents, last = true) { onOpenTab(MainTab.REWARDS) }
        }
    }
    if (showDot) DotInboxDialog(dotEnabled, todoSync, habitsSync, onDotEnabled, onOpenCloud) { showDot = false }
}

@Composable
private fun DotInboxDialog(
    enabled: Boolean,
    todoSync: Boolean,
    habitsSync: Boolean,
    onEnabled: (Boolean) -> Unit,
    onOpenCloud: () -> Unit,
    dismiss: () -> Unit,
) {
    val context = LocalContext.current
    val canToggle = enabled || todoSync || habitsSync
    WarmStudioAlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Dot 收件箱") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(enabled, enabled = canToggle, role = Role.Switch, onValueChange = onEnabled),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("本机同步时接收", modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
                    Switch(checked = enabled, onCheckedChange = null, enabled = canToggle)
                }
                Text("沿用 Toolbox 的 Google Drive 连接。待办和思考选「待办与积分」，反思选「习惯与反思」。")
                Text(
                    when {
                        todoSync && habitsSync -> "已选待办、思考和反思"
                        todoSync -> "已选待办和思考"
                        habitsSync -> "已选反思"
                        else -> "请先连接 Google Drive 并勾选至少一组"
                    },
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge,
                )
                Text("开启后首次同步会在 Drive 创建 Google 文档「Toolbox/Dot/Toolbox Dot 收件箱」。")
                Text("把指令发给 Dot，并确保它能编辑同一账号的文档。聊天中确认的内容会在手机同步后显示，电脑无需开机。")
                TextButton(onClick = { dismiss(); onOpenCloud() }) { Text("云同步设置") }
            }
        },
        confirmButton = { TextButton(onClick = { copyDotInstructions(context) }) { Text("复制给 Dot 的指令") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("完成") } },
    )
}

private fun copyDotInstructions(context: Context) {
    val message = runCatching {
        val instructions = context.assets.open("dot-preferences.txt").bufferedReader().use { it.readText() }
        require(instructions.isNotBlank())
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Dot 收件箱", instructions))
        "已复制，请粘贴给 Dot"
    }.getOrDefault("未能复制指令，请重试")
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

@Composable
private fun ToolGroup(title: String, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(TodoPageLayout.gap)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.surface,
            border = BorderStroke(0.5.dp, colors.outlineVariant),
        ) {
            Column { content() }
        }
    }
}

@Composable
private fun ToolLink(label: String, icon: ImageVector, last: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    Row(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) {
            TodoHaptics.tap(view)
            onClick()
        }.padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
    }
    if (!last) HorizontalDivider(Modifier.padding(start = 48.dp), thickness = 0.5.dp, color = colors.outlineVariant)
}
