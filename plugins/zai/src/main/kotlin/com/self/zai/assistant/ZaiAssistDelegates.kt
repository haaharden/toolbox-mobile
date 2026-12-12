package com.self.zai.assistant

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import com.self.toolbox.pluginapi.HostComponentBridge
import com.self.toolbox.pluginapi.ZaiBootBroadcastHandler
import com.self.toolbox.pluginapi.ZaiTileHandler
import com.self.toolbox.pluginapi.ZaiVoiceAssistantHandler
import com.self.toolbox.pluginapi.findToolboxService
import com.self.zai.agent.AssistantSessionBridge
import com.self.zai.di.ZaiContainerProvider
import com.self.zai.model.CapturedScreenContext
import com.self.zai.model.ZaiComponentNames
import com.self.zai.phone.ZaiAccessibilityDriver

class ZaiVoiceAssistantDelegate : ZaiVoiceAssistantHandler {

    override fun onShow(context: Context, showFlags: Int, launchFallback: (Intent) -> Unit) {
        val container = context.findToolboxService<ZaiContainerProvider>()?.container
        val bridge = container?.assistantSessionBridge
        if (bridge?.shouldToggleDismissOnReinvoke() == true) {
            bridge.requestDismissOverlay()
            return
        }
        bridge?.clearScreenContext()
        val locked = (context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked == true
        if (!locked && container != null) {
            captureForegroundViaAccessibility(context, container)
        }

        val intent = HostComponentBridge.require().zaiAssistActivityIntent(context).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS,
            )
            putExtra(ZaiComponentNames.EXTRA_FROM_ASSISTANT, true)
            putExtra(ZaiComponentNames.EXTRA_SHOW_FLAGS, showFlags)
        }
        val launched = runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        if (!launched) {
            launchFallback(intent)
        }
    }

    override fun onHandleAssist(context: Context, assistStructure: AssistStructure?) {
        val locked = (context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked == true
        if (locked) return
        val container = context.findToolboxService<ZaiContainerProvider>()?.container ?: return
        val bridge = container.assistantSessionBridge
        if (bridge.currentValidScreenContext() != null) return
        val extracted = AssistantSessionBridge.extractAssistStructureSummary(assistStructure, context.packageName) ?: return
        val resolvedLabel = container.appDirectory.resolveAppLabel(extracted.packageName)
            .takeIf { it.isNotBlank() }
            ?: extracted.appLabel
        bridge.updateScreenContext(extracted.copy(appLabel = resolvedLabel))
    }

    private fun captureForegroundViaAccessibility(context: Context, container: com.self.zai.di.AppContainer) {
        val metrics = context.resources.displayMetrics
        val snap = runCatching {
            ZaiAccessibilityDriver.captureScreenTree(metrics.widthPixels, metrics.heightPixels)
        }.getOrNull() ?: return
        if (snap.packageName.isBlank() || snap.packageName == context.packageName) return
        val label = container.appDirectory.resolveAppLabel(snap.packageName)
            .takeIf { it.isNotBlank() }
            ?: snap.packageName.substringAfterLast('.')
        container.assistantSessionBridge.updateScreenContext(
            CapturedScreenContext(
                packageName = snap.packageName,
                appLabel = label,
                summary = snap.formatForModel(label).take(3_600),
            ),
        )
    }
}

class ZaiTileDelegate : ZaiTileHandler {

    override fun onClick(tileService: TileService) {
        val container = tileService.findToolboxService<ZaiContainerProvider>()?.container
        val bridge = container?.assistantSessionBridge
        if (bridge?.shouldToggleDismissOnReinvoke() == true) {
            bridge.requestDismissOverlay()
            return
        }
        bridge?.clearScreenContext()
        val isLocked = (tileService.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked == true
        if (!isLocked && container != null) {
            val dm = tileService.resources.displayMetrics
            val snap = runCatching {
                ZaiAccessibilityDriver.captureScreenTree(dm.widthPixels, dm.heightPixels)
            }.getOrNull()
            if (snap != null && snap.packageName.isNotBlank() && snap.packageName != tileService.packageName) {
                val label = container.appDirectory.resolveAppLabel(snap.packageName)
                    .takeIf { it.isNotBlank() } ?: snap.packageName.substringAfterLast('.')
                bridge?.updateScreenContext(
                    CapturedScreenContext(
                        packageName = snap.packageName,
                        appLabel = label,
                        summary = snap.formatForModel(label).take(3_600),
                    ),
                )
            }
        }

        val intent = HostComponentBridge.require().zaiAssistActivityIntent(tileService).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS,
            )
            putExtra(ZaiComponentNames.EXTRA_FROM_ASSISTANT, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                tileService,
                3021,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            tileService.startActivityAndCollapse(pi)
        } else {
            startActivityAndCollapseLegacy(tileService, intent)
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun startActivityAndCollapseLegacy(tileService: TileService, intent: Intent) {
        tileService.startActivityAndCollapse(intent)
    }
}

class ZaiBootBroadcastDelegate : ZaiBootBroadcastHandler {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != Intent.ACTION_BOOT_COMPLETED &&
            action != "android.intent.action.QUICKBOOT_POWERON"
        ) {
            return
        }
        val host = context.findToolboxService<ZaiContainerProvider>() ?: return
        host.container?.deviceHealthCoordinator?.onBootOrUpgrade()
    }
}
