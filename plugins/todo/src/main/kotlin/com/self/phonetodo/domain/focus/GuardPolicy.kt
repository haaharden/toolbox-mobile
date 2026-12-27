package com.self.phonetodo.domain.focus

import java.time.ZonedDateTime
import kotlinx.serialization.Serializable

@Serializable internal enum class Group(val label: String) {
    HOOKED("高沉迷"), DISTRACTING("易分心"), NECESSARY("必要"), OTHER("其他")
}
@Serializable internal data class AppRule(
    val group: Group = Group.OTHER, val waitSec: Int = 5, val limitMin: Int? = null,
    val daily: Boolean = true, val focus: Boolean = true,
) {
    val entertainment get() = group == Group.HOOKED || group == Group.DISTRACTING
}

@Serializable internal data class Protection(
    val name: String, val start: Int, val end: Int,
    val weekdays: Set<Int> = (1..7).toSet(), val enabled: Boolean = false,
) {
    fun nextChange(at: ZonedDateTime): Long? {
        if (!enabled || weekdays.isEmpty() || start == end) return null
        return (-1L..7L).flatMap { offset ->
            val day = at.toLocalDate().plusDays(offset)
            if (day.dayOfWeek.value !in weekdays) return@flatMap emptyList()
            val until = if (end < start) day.plusDays(1) else day
            listOf(day.atTime(start / 60, start % 60), until.atTime(end / 60, end % 60))
        }.map { it.atZone(at.zone).toInstant().toEpochMilli() }
            .filter { it > at.toInstant().toEpochMilli() }.minOrNull()
    }
    fun matches(at: ZonedDateTime): Boolean {
        if (!enabled || start == end) return false
        val minute = at.hour * 60 + at.minute
        val today = at.dayOfWeek.value
        val yesterday = at.minusDays(1).dayOfWeek.value
        return if (start < end) today in weekdays && minute in start until end
        else today in weekdays && minute >= start || yesterday in weekdays && minute < end
    }
}

@Serializable internal data class Preferences(
    val minutes: Int? = 25, val restrict: Boolean = false, val collect: Boolean = false,
    val share: Boolean = false, val shareApps: Boolean = false,
    val guard: Boolean = false, val pausedUntil: Long = 0,
    val guardAllApps: Boolean = true,
    val rules: Map<String, AppRule> = emptyMap(),
    val periods: List<Protection> = listOf(
        Protection("晨间", 420, 480), Protection("上午", 540, 690),
        Protection("下午", 840, 1050), Protection("睡前", 1380, 420),
    ),
    val remind: Boolean = false, val threshold: Int = 5, val cooldownMin: Int = 30,
    val rapid: Int = 3, val brief: Int = 3,
) {
    fun protected(now: ZonedDateTime) = periods.any { it.matches(now) }
    fun entertainment(pkg: String) = rules[pkg]?.entertainment == true
    fun shouldGuardApp(pkg: String): Boolean {
        if (sensitive(pkg)) return false
        val rule = rules[pkg]
        if (rule?.group == Group.NECESSARY) return false
        return if (guardAllApps) true else rule?.entertainment == true
    }
}

internal const val GUARD_PASS_MINUTES = 2
internal const val GUARD_PASS_MS = GUARD_PASS_MINUTES * MINUTE

@Serializable internal data class Pass(val until: Long, val mode: String, val renewals: Int)
internal data class Gate(val mode: String, val renewals: Int) {
    fun grant(now: Long) = Pass(now + GUARD_PASS_MS, mode, renewals)
}

// These launchable browsers are frequently shipped in the system image. Use exact package
// names: a "chrome" substring or a generic VIEW handler is not a safe system-app exception.
private val PREINSTALLED_BROWSERS = setOf(
    "com.android.chrome", "com.android.browser", "com.miui.browser", "com.mi.globalbrowser",
    "com.sec.android.app.sbrowser", "com.huawei.browser", "com.heytap.browser", "com.vivo.browser",
)
private val protectedLabel = Regex("银行|钱包|支付|地图|导航|相机|电话|急救|设置|权限|桌面|输入法|密码|认证|金融|安全中心")

internal fun eligibleGuardApp(
    pkg: String, label: String, system: Boolean, protectedHandler: Boolean, launchable: Boolean,
): Boolean = launchable && !protectedHandler && !sensitive(pkg) &&
    (!system || pkg in PREINSTALLED_BROWSERS) && !protectedLabel.containsMatchIn(label)

internal fun sensitive(pkg: String): Boolean {
    val lower = pkg.lowercase()
    return lower.isBlank() || lower == "android" || lower == "com.self.toolbox" ||
        (lower.startsWith("com.android.") || lower.startsWith("com.miui.")) && pkg !in PREINSTALLED_BROWSERS ||
        listOf("permission", "installer", "security", "launcher", "settings", "camera", "emergency",
            "dialer", "phone", "incall", "telecom", "contacts", "sms", "messaging", "bank", "unionpay",
            "alipay", "wallet", "payment", ".pay", "financial", "autonavi", "map", "navigation",
            "keyboard", "inputmethod", "authenticator", "password", "systemui", "keyguard",
            "safety", "health", "taxi", "didi", "accessibility").any(lower::contains)
}

internal val CHAT_APP_PACKAGES = setOf("com.tencent.mm", "com.tencent.mobileqq")
private val PAYMENT_OR_SAFETY_CLASS_TOKENS = listOf(
    "wallet", "pay", "offline", "remittance", "luckymoney",
    ".collect.", "collectmainui", "collectcreateqrcode",
    "scanner", "scanui", "basescanui", "scantorch", "qrcode",
    "voip", "multitalk", "videoinvite",
    ".mall.", "mallindex", "mallui", "tenpay", "bankcard", "transit",
)
private val PAYMENT_OR_SAFETY_SIMPLE_NAMES = setOf(
    "videoactivity",
    "avactivity",
)

/**
 * Pure Activity/Window class name check (never inspects screen text or node trees).
 * Allows WeChat/QQ payment, scan, red-packet, transfer, and voice/video call screens to pass through
 * while normal pages (LauncherUI, Moments, Channels, WebView, etc.) remain guarded.
 */
internal fun isPaymentOrSafetyClass(pkg: String, className: String?): Boolean {
    if (pkg.trim().lowercase() !in CHAT_APP_PACKAGES) return false
    if (isCallWindow(pkg, className)) return true
    val cls = className?.trim()?.lowercase().orEmpty()
    if (cls.isBlank()) return false
    val simpleName = cls.substringAfterLast('.').substringAfterLast('$')
    return simpleName in PAYMENT_OR_SAFETY_SIMPLE_NAMES || PAYMENT_OR_SAFETY_CLASS_TOKENS.any(cls::contains)
}

internal fun isHardSafetyForeground(pkg: String, className: String? = null): Boolean {
    if (isPaymentOrSafetyClass(pkg, className)) return true
    val lower = pkg.lowercase()
    if (lower.isBlank()) return false
    if (lower == "com.self.toolbox") return true
    return listOf(
        "dialer", "phone", "incall", "telecom", "emergency",
        "bank", "unionpay", "alipay", "wallet", "payment", ".pay", "financial",
        "camera", "autonavi", "map", "navigation", "taxi", "didi",
        "settings", "permission", "installer", "keyguard", "authenticator", "password",
    ).any(lower::contains)
}

internal const val UNLOCK_KEYGUARD_GRACE_MS = 1_000L
internal const val UNLOCK_SELF_GRACE_MS = 1_500L

private val TRANSIENT_SYSTEM_PACKAGES = setOf(
    "com.android.systemui",
    "android",
    "com.miui.systemui",
    "com.miui.touchassistant",
    "com.miui.freeform",
    "com.miui.contentextension",
    "com.miui.voiceassist",
    "com.miui.notification",
    "com.miui.screenshot",
    "com.xiaomi.xmsf",
    "com.samsung.android.app.cocktailbarservice",
    "com.coloros.floatassistant",
    "com.oplus.floatassistant",
    "com.vivo.floatingball",
)

private val TRANSIENT_SYSTEM_TOKENS = listOf(
    "systemui",
    "inputmethod",
    "keyboard",
    "latinime",
    "gboard",
    "sogou.input",
    "baidu.input",
    "iflytek.input",
    "wetype",
    "touchassistant",
    "floatingball",
    "floatassistant",
    "edgepanel",
    "cocktailbar",
)

private val TRANSIENT_OVERLAY_CLASS_TOKENS = listOf(
    "statusbar", "notificationshade", "volumedialog", "inputmethod",
    "softinput", "toast", "popupwindow", "navigationbar", "keyguard",
)

internal fun isKeyguardTransient(pkg: String, className: String?): Boolean {
    val lowerPkg = pkg.trim().lowercase()
    val lowerCls = className?.trim()?.lowercase().orEmpty()
    return lowerPkg == "com.android.systemui" ||
        lowerPkg == "com.miui.systemui" ||
        lowerPkg.contains("keyguard") ||
        lowerCls.contains("keyguard")
}

internal fun isTransientSystemWindow(
    pkg: String,
    className: String? = null,
    inputMethodPackages: Set<String> = emptySet(),
    hasLaunchIntent: Boolean? = null,
): Boolean {
    val lower = pkg.trim().lowercase()
    if (lower.isBlank()) return true
    if (lower in TRANSIENT_SYSTEM_PACKAGES) return true
    if (pkg in inputMethodPackages || inputMethodPackages.any { it.equals(lower, ignoreCase = true) }) return true
    if (TRANSIENT_SYSTEM_TOKENS.any(lower::contains)) return true
    val cls = className?.trim()?.lowercase().orEmpty()
    if (cls.isNotBlank() && TRANSIENT_OVERLAY_CLASS_TOKENS.any(cls::contains)) return true
    if (hasLaunchIntent == false &&
        !isHardSafetyForeground(lower, className) &&
        !lower.contains("launcher") &&
        !lower.contains("home")
    ) {
        return true
    }
    return false
}

internal enum class PromptWindowAction {
    KEEP_PROMPT,
    VERIFY_SELF_SWITCH,
    VERIFY_TRANSIENT,
    DISMISS,
    SWITCH_AND_EVALUATE,
}

internal fun resolveWindowWhilePromptVisible(
    promptIsUnlock: Boolean,
    currentForeground: String,
    eventPkg: String,
    eventClass: String?,
    promptAgeMs: Long,
    selfPkg: String,
    shouldGuardEventPkg: Boolean,
    inputMethodPackages: Set<String> = emptySet(),
    eventHasLaunchIntent: Boolean? = null,
): PromptWindowAction {
    if (eventPkg.isBlank()) return PromptWindowAction.KEEP_PROMPT
    if (eventPkg == selfPkg) {
        return if (promptIsUnlock && promptAgeMs < UNLOCK_SELF_GRACE_MS) {
            PromptWindowAction.KEEP_PROMPT
        } else {
            PromptWindowAction.VERIFY_SELF_SWITCH
        }
    }
    if (isPaymentOrSafetyClass(eventPkg, eventClass)) {
        return PromptWindowAction.DISMISS
    }
    if (promptIsUnlock) {
        if (isKeyguardTransient(eventPkg, eventClass) && promptAgeMs < UNLOCK_KEYGUARD_GRACE_MS) {
            return PromptWindowAction.KEEP_PROMPT
        }
        if (isTransientSystemWindow(eventPkg, eventClass, inputMethodPackages, eventHasLaunchIntent)) {
            return PromptWindowAction.KEEP_PROMPT
        }
        if (isHardSafetyForeground(eventPkg, eventClass)) {
            return PromptWindowAction.DISMISS
        }
        return if (shouldGuardEventPkg) {
            PromptWindowAction.SWITCH_AND_EVALUATE
        } else {
            PromptWindowAction.KEEP_PROMPT
        }
    }
    if (eventPkg == currentForeground) {
        return PromptWindowAction.KEEP_PROMPT
    }
    if (isHardSafetyForeground(eventPkg, eventClass)) {
        return PromptWindowAction.DISMISS
    }
    if (isTransientSystemWindow(eventPkg, eventClass, inputMethodPackages, eventHasLaunchIntent)) {
        return PromptWindowAction.VERIFY_TRANSIENT
    }
    return if (shouldGuardEventPkg) {
        PromptWindowAction.SWITCH_AND_EVALUATE
    } else {
        PromptWindowAction.DISMISS
    }
}

internal fun appRuleStatusLabel(rule: AppRule?, guardAllApps: Boolean, eligible: Boolean): String {
    if (!eligible) return "系统豁免"
    return when (rule?.group) {
        Group.HOOKED -> Group.HOOKED.label
        Group.DISTRACTING -> Group.DISTRACTING.label
        Group.NECESSARY -> "免打扰（必要）"
        Group.OTHER, null -> if (guardAllApps) "专注时限制" else "仅统计"
    }
}

// Protection is attached to a requested round or an enabled local period. Former daily
// limits, shared unlock passes and synced desktop preferences are historical data only.
internal fun Preferences.gate(
    pkg: String, at: ZonedDateTime, round: Round?, executingId: String?, pass: Pass?,
): Gate? {
    val now = at.toInstant().toEpochMilli()
    if (now < pausedUntil || !shouldGuardApp(pkg)) return null
    val active = round?.takeIf { it.active(now) }
    if (active?.resting == true) return null
    val rule = rules[pkg]
    val mode = when {
        active?.restrict == true && !active.protectionElapsed(now) && active.id == executingId &&
            (rule?.entertainment != true || rule.focus) -> active.id
        rule?.entertainment == true && protected(at) -> "schedule"
        else -> return null
    }
    val matched = pass?.takeIf { it.mode == mode && it.until >= at.toLocalDate().start(at.zone) }
    if (matched != null && matched.until > now) return null
    return Gate(mode, (matched?.renewals ?: -1) + 1)
}

internal fun executionId(round: Round?, currentId: String?, now: Long, capable: Boolean): String? {
    if (round == null || !round.restrict || !round.active(now) || round.protectionElapsed(now) || !capable) return null
    return round.id.takeIf { it == currentId || now - round.updatedAt in 0..120_000 }
}
