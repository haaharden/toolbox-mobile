package com.self.phonetodo.ui.reward

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.self.phonetodo.model.FitnessExerciseType
import com.self.phonetodo.model.FitnessGoalSettings
import com.self.phonetodo.model.MAX_WEEKLY_AEROBIC_MINUTES
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors

@Composable
internal fun FitnessGoalEditorDialog(
    goal: FitnessGoalSettings,
    onSave: (
        exerciseType: FitnessExerciseType,
        weeklyAerobicMinutes: Int,
        weeklyStrengthSessions: Int,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var aeroText by remember(goal.version, goal.updatedAt) { mutableStateOf(goal.weeklyAerobicMinutes.toString()) }
    val aeroParsed = aeroText.trim().toIntOrNull()
    val aeroValid = aeroParsed != null && aeroParsed in 1..MAX_WEEKLY_AEROBIC_MINUTES
    val allValid = aeroValid

    WarmStudioAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("每周运动目标", style = MaterialTheme.typography.titleMedium)
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = aeroText,
                    onValueChange = { raw -> aeroText = raw.filter { it.isDigit() }.take(5) },
                    label = { Text("每周运动分钟目标") },
                    suffix = { Text("分钟", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant) },
                    isError = !aeroValid,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!aeroValid) Text("运动目标需为 1–$MAX_WEEKLY_AEROBIC_MINUTES 分钟", style = MaterialTheme.typography.labelSmall, color = colors.error)
            }
        },
        confirmButton = {
            TextButton(
                enabled = allValid,
                onClick = {
                    onSave(
                        goal.resolvedExerciseType(),
                        aeroParsed ?: goal.weeklyAerobicMinutes,
                        goal.weeklyStrengthSessions,
                    )
                    onDismiss()
                },
            ) { Text("保存", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = colors.onSurfaceVariant) }
        },
    )
}
