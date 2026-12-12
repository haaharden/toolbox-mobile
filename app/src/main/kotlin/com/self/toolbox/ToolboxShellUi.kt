package com.self.toolbox

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.self.toolbox.coreui.ToolboxHeaderIconButton
import com.self.toolbox.coreui.ToolboxSegmentedBar
import com.self.toolbox.coreui.ToolboxSettingsGroup
import com.self.toolbox.coreui.ToolboxTheme
import com.self.toolbox.coreui.toolboxSwitchColors
import com.self.toolbox.pluginapi.ToolboxPlugin
import com.self.toolbox.pluginapi.ToolboxStartDestination
import com.self.toolbox.pluginapi.ToolboxThemeMode

/**
 * Fallback screen shown only when zero plugins are currently enabled (or explicitly chosen as HUB).
 */
@Composable
fun ToolboxHubScreen(
    enabledPlugins: List<ToolboxPlugin>,
    hasAnyUpdate: Boolean,
    onOpenPlugin: (String) -> Unit,
    onOpenUpdateCenter: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val ext = ToolboxTheme.colors
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = colors.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (enabledPlugins.isEmpty()) {
                Text(
                    text = "Toolbox",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onBackground,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "当前没有启用的插件",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onOpenSettings,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                        ),
                    ) {
                        Text("插件管理")
                    }
                    OutlinedButton(
                        onClick = onOpenUpdateCenter,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, ext.borderStrong),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = colors.onSurface,
                        ),
                    ) {
                        Text("检查更新")
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Toolbox",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onBackground,
                            modifier = Modifier.weight(1f),
                        )
                        ToolboxHeaderIconButton(
                            icon = Icons.Rounded.SystemUpdateAlt,
                            contentDescription = "更新中心",
                            showDot = hasAnyUpdate,
                            onClick = onOpenUpdateCenter,
                        )
                        ToolboxHeaderIconButton(
                            icon = Icons.Rounded.Tune,
                            contentDescription = "全局设置",
                            onClick = onOpenSettings,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    enabledPlugins.forEach { plugin ->
                        val summary = plugin.rememberSummary()
                        val cardShape = RoundedCornerShape(14.dp)
                        Surface(
                            shape = cardShape,
                            color = colors.surface,
                            border = BorderStroke(0.5.dp, ext.border),
                            shadowElevation = 0.dp,
                            tonalElevation = 0.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(cardShape)
                                .clickable { onOpenPlugin(plugin.id) },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(plugin.accentColor.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = plugin.icon,
                                        contentDescription = null,
                                        tint = plugin.accentColor,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = plugin.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.onSurface,
                                    )
                                    if (summary.statusText.isNotBlank()) {
                                        Text(
                                            text = summary.statusText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Sleek left-edge vertical plugin rail triggered by the top-left button in any plugin.
 * Top: enabled plugins for 1-tap switching.
 * Bottom: pinned Update Center & Global Settings entries.
 */
@Composable
fun PluginVerticalRail(
    visible: Boolean,
    enabledPlugins: List<ToolboxPlugin>,
    activePluginId: String?,
    hasAnyUpdate: Boolean,
    onDismiss: () -> Unit,
    onSelectPlugin: (String) -> Unit,
    onOpenUpdateCenter: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val ext = ToolboxTheme.colors
    BackHandler(enabled = visible, onBack = onDismiss)

    Box(modifier = Modifier.fillMaxSize()) {
        // Dim scrim to dismiss on outside tap
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(170)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ext.overlay)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
        }

        // Left vertical rail strip
        AnimatedVisibility(
            visible = visible,
            enter = slideInHorizontally(tween(200)) { -it } + fadeIn(tween(150)),
            exit = slideOutHorizontally(tween(160)) { -it } + fadeOut(tween(120)),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight(),
        ) {
            Surface(
                shape = RoundedCornerShape(topEnd = 20.dp, bottomEnd = 20.dp),
                color = ext.rail,
                border = BorderStroke(0.5.dp, ext.border),
                shadowElevation = 4.dp,
                tonalElevation = 0.dp,
                modifier = Modifier
                    .width(78.dp)
                    .fillMaxHeight(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Scrollable plugin stack
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        enabledPlugins.forEach { plugin ->
                            val isActive = plugin.id == activePluginId
                            val summary = plugin.rememberSummary()
                            RailPluginItem(
                                plugin = plugin,
                                isActive = isActive,
                                badgeCount = summary.badgeCount,
                                hasAlertDot = summary.hasAlertDot,
                                onClick = {
                                    onDismiss()
                                    if (!isActive) {
                                        onSelectPlugin(plugin.id)
                                    }
                                },
                            )
                        }
                    }

                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = ext.border,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )

                    // Bottom global utilities: Update Center + Global Settings
                    RailUtilityItem(
                        icon = Icons.Rounded.SystemUpdateAlt,
                        label = "更新",
                        showDot = hasAnyUpdate,
                        onClick = {
                            onDismiss()
                            onOpenUpdateCenter()
                        },
                    )
                    Spacer(Modifier.height(6.dp))
                    RailUtilityItem(
                        icon = Icons.Rounded.Tune,
                        label = "设置",
                        showDot = false,
                        onClick = {
                            onDismiss()
                            onOpenSettings()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun RailPluginItem(
    plugin: ToolboxPlugin,
    isActive: Boolean,
    badgeCount: Int,
    hasAlertDot: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val ext = ToolboxTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (isActive) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(3.dp)
                    .height(16.dp)
                    .clip(RoundedCornerShape(topEnd = 3.dp, bottomEnd = 3.dp))
                    .background(ext.warm),
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 6.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isActive) ext.segmentActive else Color.Transparent,
                    border = if (isActive) BorderStroke(0.5.dp, ext.controlBorder) else null,
                    shadowElevation = 0.dp,
                    tonalElevation = 0.dp,
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = plugin.icon,
                            contentDescription = plugin.displayName,
                            tint = if (isActive) colors.onSurface else colors.onSurfaceVariant,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }

                if (badgeCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 4.dp, y = (-4).dp)
                            .clip(CircleShape)
                            .background(colors.primary)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                            color = colors.onPrimary,
                            fontSize = 9.sp,
                            lineHeight = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else if (hasAlertDot) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 1.dp, y = (-1).dp)
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(ext.warm),
                    )
                }
            }

            Text(
                text = plugin.shortLabel,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isActive) colors.onSurface else colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun RailUtilityItem(
    icon: ImageVector,
    label: String,
    showDot: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val ext = ToolboxTheme.colors
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = ext.surfaceSubtle,
            border = BorderStroke(0.5.dp, ext.border),
            shadowElevation = 0.dp,
            tonalElevation = 0.dp,
            modifier = Modifier.size(40.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(19.dp),
                )
                if (showDot) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = (-6).dp, y = 6.dp)
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(ext.warm),
                    )
                }
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/**
 * Pure global Toolbox settings:
 * - Plugin enable/disable manager (built-in + dynamic)
 * - Startup behavior
 * - Unified Appearance (single source of truth for all plugins)
 * - Shortcut link to Update Center
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolboxSettingsScreen(
    settings: ToolboxSettings,
    allPlugins: List<ToolboxPlugin>,
    hasAnyUpdate: Boolean,
    onTogglePlugin: (String, Boolean) -> Unit,
    onUpdateSettings: ((ToolboxSettings) -> ToolboxSettings) -> Unit,
    onOpenUpdateCenter: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val ext = ToolboxTheme.colors
    BackHandler(onBack = onBack)

    val enabledPlugins = remember(allPlugins, settings.disabledPluginIds) {
        allPlugins.filter { settings.isPluginEnabled(it.id) }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = colors.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ToolboxHeaderIconButton(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回",
                    onClick = onBack,
                )
                Text(
                    text = "全局设置",
                    style = MaterialTheme.typography.titleLarge,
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
                ToolboxSettingsGroup(title = "本机迁移") {
                    LocalExport { LocalImport() }
                }
                ToolboxSettingsGroup(title = "云同步") {
                    CloudSettings((androidx.compose.ui.platform.LocalContext.current.applicationContext as ToolboxApplication).drive)
                }
                // ── 1. Plugin Manager ────────────────────────────────────
                ToolboxSettingsGroup(title = "插件管理") {
                    allPlugins.forEachIndexed { idx, plugin ->
                        if (idx > 0) {
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = ext.border,
                                modifier = Modifier.padding(horizontal = 14.dp),
                            )
                        }
                        val enabled = settings.isPluginEnabled(plugin.id)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (enabled) plugin.accentColor.copy(alpha = 0.14f)
                                        else ext.surfaceSubtle,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = plugin.icon,
                                    contentDescription = null,
                                    tint = if (enabled) plugin.accentColor else colors.onSurfaceVariant,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = plugin.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.onSurface,
                                    )
                                    if (plugin.versionName.isNotBlank()) {
                                        Text(
                                            text = "v${plugin.versionName}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                }
                                Text(
                                    text = plugin.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Switch(
                                checked = enabled,
                                onCheckedChange = { onTogglePlugin(plugin.id, it) },
                                colors = toolboxSwitchColors(),
                            )
                        }
                    }
                }

                // ── 2. Launch Preference ─────────────────────────────────
                ToolboxSettingsGroup(title = "启动方式") {
                    val launchOptions = listOf(
                        ToolboxStartDestination.LAST_PLUGIN to "上次使用的插件",
                        ToolboxStartDestination.FIXED_PLUGIN to "固定启动插件",
                    )
                    launchOptions.forEachIndexed { idx, (dest, label) ->
                        if (idx > 0) {
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = ext.border,
                                modifier = Modifier.padding(horizontal = 14.dp),
                            )
                        }
                        val selected = settings.startDestination == dest ||
                            (settings.startDestination == ToolboxStartDestination.HUB && dest == ToolboxStartDestination.LAST_PLUGIN)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onUpdateSettings { it.copy(startDestination = dest) } }
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                color = colors.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = colors.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    if (settings.startDestination == ToolboxStartDestination.FIXED_PLUGIN && enabledPlugins.isNotEmpty()) {
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = ext.border,
                            modifier = Modifier.padding(horizontal = 14.dp),
                        )
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            enabledPlugins.forEach { plugin ->
                                val isFixed = settings.fixedStartPluginId == plugin.id
                                val pillShape = RoundedCornerShape(999.dp)
                                Surface(
                                    shape = pillShape,
                                    color = if (isFixed) colors.primary else ext.surfaceSubtle,
                                    border = if (isFixed) null else BorderStroke(0.5.dp, ext.border),
                                    shadowElevation = 0.dp,
                                    tonalElevation = 0.dp,
                                    modifier = Modifier
                                        .clip(pillShape)
                                        .clickable {
                                            onUpdateSettings { it.copy(fixedStartPluginId = plugin.id) }
                                        },
                                ) {
                                    Text(
                                        text = plugin.shortLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (isFixed) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (isFixed) colors.onPrimary else colors.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // ── 3. Unified Appearance ────────────────────────────────
                ToolboxSettingsGroup(title = "统一外观") {
                    val modes = remember {
                        listOf(
                            ToolboxThemeMode.SYSTEM to "系统",
                            ToolboxThemeMode.LIGHT to "浅色",
                            ToolboxThemeMode.DARK to "深色",
                            ToolboxThemeMode.AMOLED to "纯黑",
                        )
                    }
                    val selectedIndex = modes.indexOfFirst { it.first == settings.themeMode }.coerceAtLeast(0)
                    ToolboxSegmentedBar(
                        items = modes.map { it.second },
                        selectedIndex = selectedIndex,
                        onSelect = { idx ->
                            onUpdateSettings { it.copy(themeMode = modes[idx].first) }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                    )
                }

                // ── 4. Quick link to Update Center ───────────────────────
                ToolboxSettingsGroup(title = "版本与更新") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenUpdateCenter)
                            .padding(horizontal = 14.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "更新中心",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSurface,
                            )
                            Text(
                                text = "${androidx.compose.ui.res.stringResource(R.string.app_name)} v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · 含全部内置插件",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        if (hasAnyUpdate) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(ext.warm),
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
