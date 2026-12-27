package com.self.phonetodo.ui.reward

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.self.phonetodo.model.RewardLedgerEntry
import com.self.phonetodo.ui.components.PointsField
import com.self.phonetodo.ui.components.parsePointsInput
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.studioColors
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RewardLedgerScreen(
    entries: List<RewardLedgerEntry>,
    todayKey: String,
    yesterdayKey: String,
    onAddCustomBonus: (title: String, points: Int, detail: String) -> Unit,
    canRecalculateUsage: Boolean,
    onRecalculateYesterdayUsage: () -> Unit,
    onRevokeEntry: (String) -> Unit,
    onBack: () -> Unit,
) {
    val studio = MaterialTheme.studioColors
    var showCustomDialog by remember { mutableStateOf(false) }
    var bonusTitle by remember { mutableStateOf("") }
    var bonusPoints by remember { mutableStateOf("20") }
    var bonusDetail by remember { mutableStateOf("") }

    val grouped = remember(entries) {
        entries.filter { it.revokedAt == null }.groupBy { it.dayKey }.entries.sortedByDescending { it.key }
    }
    val timeFormatter = remember { DateTimeFormatter.ofPattern("HH:mm") }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("积分明细", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (canRecalculateUsage) IconButton(onClick = onRecalculateYesterdayUsage) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "重算昨日用机积分")
                    }
                    TextButton(onClick = { showCustomDialog = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(2.dp))
                        Text("记一笔")
                    }
                },
            )
        },
    ) { innerPadding ->
        if (grouped.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "还没有积分记录",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                grouped.forEach { (dayKey, dayEntries) ->
                    item(key = "day_$dayKey") {
                        val dayNet = dayEntries.sumOf { it.pointsDelta }
                        val dayLabel = when (dayKey) {
                            todayKey -> "今天"
                            yesterdayKey -> "昨天"
                            else -> dayKey
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = dayLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = if (dayNet >= 0) "+$dayNet" else "$dayNet",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (dayNet >= 0) studio.success else studio.warning,
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column {
                                    dayEntries.forEachIndexed { idx, entry ->
                                        if (idx > 0) {
                                            HorizontalDivider(
                                                thickness = 0.5.dp,
                                                color = MaterialTheme.colorScheme.outlineVariant,
                                                modifier = Modifier.padding(horizontal = 14.dp),
                                            )
                                        }
                                        val timeStr = remember(entry.createdAt) {
                                            Instant.ofEpochMilli(entry.createdAt)
                                                .atZone(ZoneId.systemDefault())
                                                .format(timeFormatter)
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = entry.title,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                val formattedDetail = com.self.phonetodo.domain.LedgerDisplay.formatDetail(entry.detail)
                                                val sub = buildString {
                                                    append(timeStr)
                                                    if (formattedDetail.isNotBlank()) {
                                                        append(" · ")
                                                        append(formattedDetail)
                                                    }
                                                }
                                                Text(
                                                    text = sub,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = if (entry.pointsDelta >= 0) "+${entry.pointsDelta}" else "${entry.pointsDelta}",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = if (entry.pointsDelta >= 0) studio.success else studio.warning,
                                            )
                                            TextButton(
                                                onClick = { onRevokeEntry(entry.id) },
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                            ) {
                                                Text(
                                                    text = "撤销",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }

    if (showCustomDialog) {
        val pts = parsePointsInput(bonusPoints) ?: 0
        WarmStudioAlertDialog(
            onDismissRequest = { showCustomDialog = false },
            title = { Text("手动记分") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = bonusTitle,
                        onValueChange = { bonusTitle = it },
                        label = { Text("名称") },
                        placeholder = { Text("例如：一口气搞定难缠的文档") },
                        singleLine = true,
                        colors = warmStudioTextFieldColors(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    PointsField(
                        value = bonusPoints,
                        onChange = { bonusPoints = it },
                        label = "积分（可填负数扣分）",
                    )
                    OutlinedTextField(
                        value = bonusDetail,
                        onValueChange = { bonusDetail = it },
                        label = { Text("备注（可选）") },
                        singleLine = true,
                        colors = warmStudioTextFieldColors(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = bonusTitle.isNotBlank() && pts != 0,
                    onClick = {
                        onAddCustomBonus(bonusTitle.trim(), pts, bonusDetail.trim())
                        bonusTitle = ""
                        bonusDetail = ""
                        bonusPoints = "20"
                        showCustomDialog = false
                    },
                ) {
                    Text("保存", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomDialog = false }) {
                    Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )
    }
}
