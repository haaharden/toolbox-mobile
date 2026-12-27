package com.self.phonetodo.focus

import com.self.phonetodo.domain.focus.*
import kotlinx.coroutines.delay

// Passes also carry renewal counts for the rest of the day, so a nonzero timestamp
// alone isn't evidence of a pending check. Allow a short grace period after expiry.
internal fun FocusBook.hasRecentPass(now: Long): Boolean {
    val window = (now - MINUTE)..(now + GUARD_PASS_MS)
    return passes.values.any { it.mode != "daily" && it.until in window }
}

internal fun waitForWindowChange(pkg: String, lastWindow: String, windowAgeMs: Long): Boolean =
    lastWindow.isNotBlank() && lastWindow != pkg && windowAgeMs in 0..<1_500L

/**
 * Usage events can briefly lag a window switch. Never guess a foreground app from a
 * stale window callback. A pending guard pass keeps its check alive, at low frequency
 * after the initial probes. The coordinator cancels this job on lock or interruption.
 */
internal suspend fun <T : Any> readGuardForeground(
    passPending: () -> Boolean,
    probe: suspend () -> T?,
): T? {
    repeat(2) {
        probe()?.let { return it }
        delay(180)
    }
    var retryMs = 1_000L
    while (true) {
        probe()?.let { return it }
        if (!passPending()) return null
        delay(retryMs)
        if (!passPending()) return null
        retryMs = (retryMs * 2).coerceAtMost(15_000L)
    }
}
