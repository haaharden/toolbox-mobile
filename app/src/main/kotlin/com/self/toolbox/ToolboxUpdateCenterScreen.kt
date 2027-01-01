package com.self.toolbox

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.self.toolbox.coreui.ToolboxHeaderIconButton
import com.self.toolbox.coreui.ToolboxSettingsGroup
import com.self.toolbox.coreui.ToolboxTheme
import com.self.toolbox.pluginapi.HostShellBridge
import com.self.toolbox.pluginapi.ToolboxServiceRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ToolboxUpdateCenterScreen(
    services: ToolboxServiceRegistry,
    repo: String,
    release: ToolboxReleaseInfo?,
    checking: Boolean,
    checkError: String?,
    onCheck: () -> Unit,
    onSaveRepo: (String) -> Unit,
    onToast: (String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val ext = ToolboxTheme.colors
    val type = MaterialTheme.typography
    val newer = release?.takeIf { it.isNewer }
    val downloadUrl = newer?.apkDownloadUrl
    val manifestUrl = newer?.manifestUrl
    var downloaded by remember(downloadUrl, manifestUrl) { mutableStateOf<File?>(null) }
    var verifiedManifest by remember(downloadUrl, manifestUrl) { mutableStateOf<ApkManifest?>(null) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var installing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var installError by remember(repo, downloadUrl, manifestUrl) { mutableStateOf<String?>(null) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable(repo) { mutableStateOf(repo) }
    val normalizedRepo = ToolboxUpdater.normalizeUpdateRepo(draft)

    BackHandler { if (!busy) onBack() else onToast("更新正在进行，请稍候") }
    Surface(color = colors.background, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    ToolboxHeaderIconButton(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        onClick = { if (!busy) onBack() else onToast("更新正在进行，请稍候") },
                    )
                    Text(
                        text = "应用更新",
                        style = type.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onBackground,
                    )
                }

                HorizontalDivider(thickness = 0.5.dp, color = ext.border)

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    ToolboxSettingsGroup(title = "当前版本") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "${context.getString(R.string.app_name)} v${BuildConfig.VERSION_NAME}",
                                    style = type.headlineMedium,
                                    color = colors.onSurface,
                                )
                                Text(
                                    text = when {
                                        checking -> "正在检查更新…"
                                        newer != null -> "发现新版本 v${newer.versionName}"
                                        checkError != null -> "未能检查更新"
                                        release != null -> "已是最新版本"
                                        else -> "更新源暂无本系列正式版本"
                                    },
                                    style = type.bodyMedium,
                                    fontWeight = if (newer != null) FontWeight.Medium else FontWeight.Normal,
                                    color = when {
                                        newer != null -> ext.warm
                                        release != null && checkError == null && !checking -> ext.success
                                        else -> colors.onSurfaceVariant
                                    },
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                )
                                Text(
                                    text = "安装前将校验安装包并备份本机资料",
                                    style = type.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }

                            if (newer != null && newer.releaseNotes.isNotBlank()) {
                                HorizontalDivider(thickness = 0.5.dp, color = ext.border)
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("版本说明", style = type.titleSmall, color = colors.onSurface)
                                    Text(
                                        text = newer.releaseNotes.replace(Regex("(?m)^#{1,6} +"), "").replace("**", "").take(4_000),
                                        style = type.bodyMedium,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 10,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    TextButton(
                                        onClick = { uriHandler.openUri(newer.htmlUrl) },
                                        colors = ButtonDefaults.textButtonColors(contentColor = ext.warm),
                                    ) {
                                        Text("查看完整说明")
                                    }
                                }
                            }

                            if (newer != null && downloadUrl != null) {
                                Button(
                                    enabled = !busy && !checking,
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.primary,
                                        contentColor = colors.onPrimary,
                                    ),
                                    onClick = {
                                        if (busy) return@Button
                                        busy = true
                                        progress = null
                                        installError = null
                                        scope.launch {
                                            try {
                                                val cachedFile = downloaded?.takeIf { it.isFile }
                                                val cachedManifest = verifiedManifest
                                                val reusableFile = if (cachedFile != null && (manifestUrl == null || cachedManifest != null)) {
                                                    val digestOk = cachedManifest == null || withContext(Dispatchers.IO) {
                                                        runCatching { ToolboxUpdater.verifyFileDigest(cachedFile, cachedManifest) }.isSuccess
                                                    }
                                                    if (digestOk) cachedFile else {
                                                        cachedFile.delete()
                                                        downloaded = null
                                                        null
                                                    }
                                                } else {
                                                    null
                                                }
                                                val file = if (reusableFile != null) {
                                                    reusableFile
                                                } else {
                                                    val manifest = if (manifestUrl != null) {
                                                        ToolboxUpdater.downloadManifest(
                                                            url = manifestUrl,
                                                            expectedVersionName = newer.versionName,
                                                            expectedApkName = newer.apkFileName ?: ToolboxUpdater.DEFAULT_APK_FILE_NAME,
                                                        ).getOrElse {
                                                            installError = it.message ?: "获取更新校验清单失败，请重试"
                                                            return@launch
                                                        }.also { verifiedManifest = it }
                                                    } else {
                                                        null
                                                    }
                                                    ToolboxUpdater.downloadApk(
                                                        context = context,
                                                        url = downloadUrl,
                                                        onProgress = { progress = it },
                                                        manifest = manifest,
                                                    ).getOrElse {
                                                        installError = it.message ?: "下载失败，请重试"
                                                        return@launch
                                                    }.also { downloaded = it }
                                                }
                                                installing = true
                                                ToolboxUpdater.installApkSmart(context, services, file) {
                                                    check(!recordingMarker(context).exists()) { "录音尚未结束，请先到录音页停止录音或恢复未完成的片段。" }
                                                    saving = true
                                                    val saved = withContext(Dispatchers.IO) {
                                                        runCatching {
                                                            (context.applicationContext as ToolboxApplication).recovery.beforeInstall()
                                                        }.isSuccess
                                                    }
                                                    saving = false
                                                    check(saved) { "未完成升级前备份，已停止安装。请暂停编辑、检查可用空间和本机数据，再重试。" }
                                                    verifiedManifest?.let { manifest ->
                                                        withContext(Dispatchers.IO) { ToolboxUpdater.verifyFileDigest(file, manifest) }
                                                    }
                                                }.onSuccess { outcome ->
                                                    when (outcome) {
                                                        ToolboxUpdater.ApkInstallOutcome.SHIZUKU_SILENT_SUCCESS -> onToast("更新已安装")
                                                        ToolboxUpdater.ApkInstallOutcome.SYSTEM_INSTALLER_LAUNCHED -> Unit
                                                        ToolboxUpdater.ApkInstallOutcome.PERMISSION_REQUIRED ->
                                                            installError = "允许安装未知应用后，返回此页再次点击安装。"
                                                    }
                                                }.onFailure { installError = it.message ?: "安装失败，请重试" }
                                            } finally {
                                                saving = false
                                                installing = false
                                                busy = false
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("安装 v${newer.versionName}")
                                }
                            } else if (newer != null) {
                                Text(
                                    text = "该版本尚未提供 APK。",
                                    color = colors.onSurfaceVariant,
                                    style = type.bodyMedium,
                                )
                            }

                            if (busy) {
                                val pct = progress
                                if (pct == null || installing || saving) {
                                    LinearProgressIndicator(
                                        modifier = Modifier.fillMaxWidth(),
                                        color = ext.warm,
                                        trackColor = ext.segmentTrack,
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        progress = { pct },
                                        modifier = Modifier.fillMaxWidth(),
                                        color = ext.warm,
                                        trackColor = ext.segmentTrack,
                                    )
                                }
                                Text(
                                    text = if (saving) "正在备份并核验本机数据…" else if (installing) {
                                        "正在安装…"
                                    } else {
                                        pct?.let { "正在下载 ${(it * 100).toInt()}%" } ?: "正在下载…"
                                    },
                                    style = type.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }

                            (installError ?: checkError)?.let {
                                Text(it, color = ext.danger, style = type.bodyMedium)
                            }

                            OutlinedButton(
                                onClick = onCheck,
                                enabled = !checking && !busy,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, ext.borderStrong),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = colors.onSurface,
                                ),
                            ) {
                                Text("检查更新")
                            }
                            ShizukuUpdateOption(services, busy, onToast)
                        }
                    }

                    ToolboxSettingsGroup(title = "更新源设置") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { expanded = !expanded }
                                .padding(horizontal = 14.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "GitHub 仓库",
                                    style = type.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.onSurface,
                                )
                                Text(
                                    text = repo,
                                    style = type.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                            Icon(
                                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = if (expanded) "收起更新源设置" else "展开更新源设置",
                                tint = colors.onSurfaceVariant,
                            )
                        }
                        if (expanded) {
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = ext.border,
                                modifier = Modifier.padding(horizontal = 14.dp),
                            )
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                OutlinedTextField(
                                    value = draft,
                                    onValueChange = { draft = it },
                                    enabled = !busy,
                                    label = { Text("GitHub 仓库") },
                                    placeholder = { Text("owner/repo") },
                                    supportingText = { Text("默认 ${ToolboxSettings.DEFAULT_UPDATE_REPO}") },
                                    singleLine = true,
                                    isError = draft.isNotBlank() && normalizedRepo == null,
                                    shape = RoundedCornerShape(10.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = colors.primary,
                                        unfocusedBorderColor = ext.borderStrong,
                                        focusedLabelColor = colors.primary,
                                        unfocusedLabelColor = colors.onSurfaceVariant,
                                        cursorColor = ext.warm,
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedButton(
                                    onClick = { normalizedRepo?.let(onSaveRepo) },
                                    enabled = normalizedRepo != null && normalizedRepo != repo && !busy,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, ext.borderStrong),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = colors.onSurface,
                                    ),
                                ) {
                                    Text("保存更新源")
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun ShizukuUpdateOption(services: ToolboxServiceRegistry, busy: Boolean, onToast: (String) -> Unit) {
    val shell = remember(services) { services.find(HostShellBridge::class.java) } ?: return
    val status by shell.status.collectAsState()
    LifecycleResumeEffect(shell) {
        shell.refreshStatus()
        onPauseOrDispose {}
    }
    if (!status.binderAlive || status.permissionGranted) return

    Text(
        "可选：授权 Shizuku 后可静默安装更新。不授权时仍可使用系统安装器。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton(
        enabled = !busy,
        onClick = {
            // Register the permission callback only on explicit opt-in, never on page load.
            shell.register()
            if (!shell.requestPermission()) onToast("请检查 Shizuku 服务和授权设置")
        },
    ) { Text("申请 Shizuku 授权") }
}
