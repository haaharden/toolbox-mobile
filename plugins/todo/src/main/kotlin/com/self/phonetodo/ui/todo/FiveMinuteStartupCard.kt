package com.self.phonetodo.ui.todo

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.self.phonetodo.domain.FiveMinuteStartupSession
import com.self.phonetodo.domain.FiveMinuteStartupStatus
import com.self.phonetodo.ui.focus.countdown

internal fun FiveMinuteStartupSession.needsStartupCard(): Boolean =
    status == FiveMinuteStartupStatus.RUNNING || status == FiveMinuteStartupStatus.CHOOSE_NEXT

@Composable
internal fun FiveMinuteStartupCard(
    session: FiveMinuteStartupSession,
    now: Long,
    todoTitle: String = "",
    onEnterFormalFocus: () -> Unit,
    onFinishOnly: () -> Unit,
    onStop: () -> Unit,
) {
    if (!session.needsStartupCard()) return
    val colors = MaterialTheme.colorScheme
    val displayTitle = todoTitle.trim().ifEmpty { "当前任务" }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.primaryContainer.copy(alpha = 0.45f),
        border = BorderStroke(0.5.dp, colors.outlineVariant),
    ) {
        val running = session.status == FiveMinuteStartupStatus.RUNNING
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (running) "专注中 · ${countdown(session.endsAt - now + 999)}" else "已专注 5 分钟",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!running) {
                    Button(onClick = onEnterFormalFocus) { Text("记入历史") }
                }
            }
            OutlinedButton(onClick = if (running) onStop else onFinishOnly) { Text(if (running) "结束" else "跳过") }
        }
    }
}
