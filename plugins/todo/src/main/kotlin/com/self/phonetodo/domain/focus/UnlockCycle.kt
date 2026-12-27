package com.self.phonetodo.domain.focus

internal enum class Occasion { UNLOCK, RETURN, FOREGROUND }
internal enum class Surface { NONE, APP, MEAL, BANNER }
internal data class Presentation(val surface: Surface, val meal: Boolean = false)

/** An unlock is consumed once, independently of notification delivery and of any app pass. */
internal class UnlockCycle(initiallyLocked: Boolean) {
    var awaiting = initiallyLocked
        private set
    var fresh = false
        private set
    var protected = false
        private set
    var entered = false
        private set
    var owed = false
        private set
    var lastUnlock = 0L
        private set
    var interrupted = false
        private set

    fun off(): Boolean {
        val changed = !awaiting
        awaiting = true
        fresh = false
        protected = false
        entered = false
        owed = false
        lastUnlock = 0
        interrupted = false
        return changed
    }

    fun unlock(now: Long, unlocked: Boolean, evidence: Boolean): Boolean {
        if (!awaiting || !unlocked || !evidence) return false
        awaiting = false
        lastUnlock = now
        fresh = !protected && !interrupted
        if (protected && !interrupted) owed = true
        return true
    }

    fun tap(now: Long, visibleGuard: Boolean, recentKeyguard: Boolean) {
        owed = !interrupted && (owed || fresh || visibleGuard || recentKeyguard ||
            lastUnlock > 0 && now - lastUnlock in 0..4_000)
        fresh = false
        protected = true
        entered = false
    }

    fun arrive() { if (protected) entered = true }

    fun leave(): Occasion? {
        if (!protected || !entered) return null
        protected = false
        entered = false
        val result = if (owed && !interrupted) Occasion.RETURN else Occasion.FOREGROUND
        owed = false
        return result
    }

    fun interrupt() {
        fresh = false
        interrupted = true
        owed = false
    }

    fun explicitUse() { interrupted = false }

    fun claim(reason: Occasion): Boolean {
        if (awaiting || protected || interrupted) return false
        if (reason == Occasion.UNLOCK && !fresh) return false
        if (fresh && reason != Occasion.UNLOCK) return false
        fresh = false
        return true
    }
}

internal fun choosePresentation(
    reason: Occasion, guarded: Boolean, appDue: Boolean,
    mealDue: Boolean, ready: Boolean, overlay: Boolean, safe: Boolean, banner: Boolean,
): Presentation {
    if (!safe || !overlay) return Presentation(Surface.NONE)
    val meal = mealDue && reason == Occasion.UNLOCK
    return when {
        ready && appDue -> Presentation(Surface.APP, meal)
        meal -> Presentation(Surface.MEAL, true)
        reason == Occasion.UNLOCK && !guarded && banner -> Presentation(Surface.BANNER)
        else -> Presentation(Surface.NONE)
    }
}

internal fun recentUnlock(events: List<Mark>, now: Long, since: Long = now - 4_000): Boolean {
    val mark = events.lastOrNull { it.signal in setOf(Signal.UNLOCK, Signal.OFF, Signal.LOCK, Signal.REBOOT) }
    return mark?.signal == Signal.UNLOCK && mark.at in since..now
}

internal fun isCallWindow(pkg: String, cls: String?): Boolean {
    val lower = pkg.lowercase()
    val window = cls.orEmpty().lowercase()
    if (listOf("dialer", "incall", "telecom", "com.android.phone").any(lower::contains)) return true
    if (listOf("incomingcall", "incallactivity", "callnotification", "callheads", "phonecall", "callui",
            "videocall", "voicecall", "voip", "multitalk", "callfloat", "callmini", "callscreen", "videoinvite")
            .any(window::contains)) return true
    return lower in CHAT_APP_PACKAGES && (window.substringAfterLast('.') in setOf("avactivity", "videoactivity") ||
        listOf("audiochat", "videochat", "avchat", "avcall", "avfloat", "qav", "voiceroom", "avinvite",
            "ringing", "floatingwindow", "floatwindow", "miniwnd", "smallwindow", "tinywindow", "videowindow",
            "floatball", "calling", "audiocall", "callactivity", "callview").any(window::contains))
}

internal fun unsafeWindow(pkg: String, cls: String?): Boolean {
    if (pkg.isBlank() || isCallWindow(pkg, cls)) return true
    if (pkg in CHAT_APP_PACKAGES && (cls.isNullOrBlank() || cls.startsWith("android."))) return true
    if (isPaymentOrSafetyClass(pkg, cls)) return true
    val name = cls.orEmpty().lowercase()
    return listOf("qrscan", "scanner", "scanui", "qrcode", "quickpay", "payment", "wallet", "cashier",
        "navigat", "routeplan", "emergency", "permission", "confirmcredential").any(name::contains)
}
