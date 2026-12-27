package com.self.phonetodo.ui.journal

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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.self.phonetodo.ui.theme.studioColors

@Composable
internal fun DailyThoughtCard(
    summary: String,
    points: Int,
    progressed: Boolean,
    autoDetected: Boolean,
    enabled: Boolean,
    onConfirm: () -> Unit,
    onRevoke: () -> Unit,
    onOpenThoughts: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(0.5.dp, colors.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("思考栏推进", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (progressed) {
                    Text(
                        text = "已推进",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = studio.success,
                    )
                }
            }
            Text(
                text = if (progressed) summary else "今日暂未在思考栏更新内容",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onOpenThoughts != null) {
                    OutlinedButton(onClick = onOpenThoughts) { Text("去思考栏") }
                }
                if (progressed) {
                    if (!autoDetected) {
                        TextButton(onClick = onRevoke) { Text("撤销") }
                    }
                } else if (enabled) {
                    Button(onClick = onConfirm) {
                        Text(if (points > 0) "已推进 +$points 分" else "已推进")
                    }
                }
            }
        }
    }
}
